package com.aussie.tv.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Token custody for the signed-in layer. The refresh token lives in the
 * app-private `aussie_tube` prefs (same store as other tube prefs), encrypted
 * at rest with an Android Keystore key when available. The short-lived Google
 * access token (~3600s) is cached in memory and re-minted through [TubeAuth] a
 * few minutes before it lapses, so a stale token never pins a 401 on InnerTube calls.
 */
object TubeSession {

    private const val PREFS = "aussie_tube"
    private const val KEY_REFRESH = "refresh_token"
    private const val KEY_REFRESH_ENC = "refresh_token_enc"
    private const val REFRESH_MARGIN_MS = 5L * 60_000L
    private const val FAILURE_BACKOFF_MS = 30_000L

    private data class CachedAccess(val token: String, val refreshAtMs: Long, val gen: Long)

    private val refreshLock = Mutex()
    private val generation = java.util.concurrent.atomic.AtomicLong(0L)

    fun currentGeneration(): Long = generation.get()

    @Volatile private var cached: CachedAccess? = null
    @Volatile private var retryAfterMs = 0L

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun refreshToken(context: Context): String {
        val p = prefs(context)
        val enc = p.getString(KEY_REFRESH_ENC, null)
        if (!enc.isNullOrBlank()) {
            val decrypted = com.aussie.tv.data.SecurePrefs.decrypt(enc)
            if (!decrypted.isNullOrBlank()) return decrypted
            // Purge only when the keystore provably works and the blob still fails:
            // that is a re-issued key, and the ciphertext can never come back. A
            // transient provider error must not destroy the stored refresh token,
            // so the blob stays and the next attempt retries it.
            if (com.aussie.tv.data.SecurePrefs.healthy()) {
                p.edit().remove(KEY_REFRESH_ENC).apply()
            }
        }
        val legacy = p.getString(KEY_REFRESH, "").orEmpty()
        if (legacy.isNotBlank()) {
            // Migrate legacy plain token to encrypted storage.
            val migrated = com.aussie.tv.data.SecurePrefs.encrypt(legacy)
            if (migrated != null) {
                p.edit().putString(KEY_REFRESH_ENC, migrated).remove(KEY_REFRESH).apply()
            }
            return legacy
        }
        return ""
    }

    /** Fast check without triggering Keystore decryption on the UI thread. */
    fun signedIn(context: Context): Boolean {
        val p = prefs(context)
        return !p.getString(KEY_REFRESH_ENC, null).isNullOrBlank() ||
            !p.getString(KEY_REFRESH, null).isNullOrBlank()
    }

    private fun freshToken(): String? {
        val snap = cached ?: return null
        if (snap.gen != generation.get()) return null
        return snap.token.takeIf { it.isNotBlank() && System.currentTimeMillis() < snap.refreshAtMs }
    }

    /** A valid access token, refreshing if missing or near expiry; null when signed out or offline. */
    suspend fun bearer(context: Context): String? {
        freshToken()?.let { return it }
        return refreshLock.withLock {
            freshToken()?.let { return@withLock it }
            val genBefore = generation.get()
            val refresh = refreshToken(context)
            if (refresh.isBlank()) return@withLock null
            if (System.currentTimeMillis() < retryAfterMs) return@withLock null
            val granted = try {
                TubeAuth.accessToken(refresh)
            } catch (e: TubeAuth.OAuthRejectedException) {
                if (generation.get() == genBefore) signOut(context)
                return@withLock null
            }
            // Account changed or signed out while refreshing: never resurrect the stale token.
            if (generation.get() != genBefore) return@withLock null
            if (granted != null) {
                val ttlMs = granted.second * 1000L
                val margin = minOf(REFRESH_MARGIN_MS, ttlMs / 2)
                cached = CachedAccess(granted.first, System.currentTimeMillis() + ttlMs - margin, genBefore)
                retryAfterMs = 0L
                granted.first
            } else {
                retryAfterMs = System.currentTimeMillis() + FAILURE_BACKOFF_MS
                null
            }
        }
    }

    /** Clears the cached access token after a 401 so the next call re-mints it. */
    fun invalidate() {
        cached = null
    }

    /** Stores the refresh token from a successful [TubeAuth.LoginPoll.Granted]. */
    suspend fun granted(context: Context, refreshToken: String): Boolean = withContext(Dispatchers.IO) {
        val enc = com.aussie.tv.data.SecurePrefs.encrypt(refreshToken)
        val edit = prefs(context).edit().remove(KEY_REFRESH).remove(KEY_REFRESH_ENC)
        if (enc != null) edit.putString(KEY_REFRESH_ENC, enc) else edit.putString(KEY_REFRESH, refreshToken)
        edit.apply()
        generation.incrementAndGet()
        retryAfterMs = 0L
        invalidate()
        TubeSubs.invalidateCache()
        signedIn(context)
    }

    private val revokeScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + Dispatchers.IO,
    )

    fun signOut(context: Context) {
        val app = context.applicationContext
        val p = prefs(app)
        val enc = p.getString(KEY_REFRESH_ENC, null)
        val legacy = p.getString(KEY_REFRESH, null)
        p.edit().remove(KEY_REFRESH).remove(KEY_REFRESH_ENC).apply()
        generation.incrementAndGet()
        retryAfterMs = 0L
        invalidate()
        TubeAccount.clearSession()
        TubeSubs.invalidateCache()
        // Best effort on IO: decrypt and ask Google to retire the refresh token.
        revokeScope.launch {
            val refresh = com.aussie.tv.data.SecurePrefs.decrypt(enc)?.takeIf { it.isNotBlank() } ?: legacy.orEmpty()
            if (refresh.isNotBlank()) attempt { TubeAuth.revoke(refresh) }
        }
    }
}

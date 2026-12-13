package com.aussie.tv.data

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Trakt rejected the refresh token too: the viewer must pair again. */
class TraktExpiredException : java.io.IOException("Trakt sign-in expired. Pair again in Options.")

/**
 * Keeps a Trakt sign-in alive.
 *
 * Trakt access tokens last seven days (they lasted 24 hours until 2025), so
 * every Trakt call goes through [call]: on a 401 it trades the refresh token
 * for a new pair, saves it, and retries once. Refresh tokens are single-use, so concurrent
 * 401s (watchlist + recommendations + calendar load together) share one
 * refresh under a lock instead of racing and burning the token.
 */
object TraktSession {

    private val lock = Mutex()

    @Volatile private var save: (TraktTokens) -> Unit = {}
    @Volatile private var clear: () -> Unit = {}

    /** The access token a refresh replaced, and what replaced it. */
    @Volatile private var replaced: String? = null
    @Volatile private var latest: TraktTokens? = null

    /** Called once by the UI with the settings store's writers. */
    fun install(save: (TraktTokens) -> Unit, clear: () -> Unit) {
        this.save = save
        this.clear = clear
    }

    /**
     * Prefs with the newest tokens. A caller that captured prefs before a
     * refresh would otherwise keep sending the dead token. A fresh pairing
     * (a token this session did not replace) is left alone.
     */
    fun upgrade(prefs: Prefs): Prefs {
        val fresh = latest ?: return prefs
        return if (prefs.traktAccessToken == replaced) {
            prefs.copy(traktAccessToken = fresh.access, traktRefreshToken = fresh.refresh)
        } else prefs
    }

    suspend fun <T> call(
        prefs: Prefs,
        refresher: suspend (Prefs) -> TraktTokens? = TraktAuth::refresh,
        block: suspend (Prefs) -> T,
    ): T {
        val used = upgrade(prefs)
        try {
            return block(used)
        } catch (error: HttpStatusException) {
            if (error.code != 401) throw error
        }
        val fresh = lock.withLock {
            val known = latest
            if (known != null && replaced == used.traktAccessToken) {
                known // another call already refreshed this token
            } else {
                val next = refresher(used)
                if (next == null) {
                    replaced = null
                    latest = null
                    clear()
                    throw TraktExpiredException()
                }
                replaced = used.traktAccessToken
                latest = next
                save(next)
                next
            }
        }
        return block(used.copy(traktAccessToken = fresh.access, traktRefreshToken = fresh.refresh))
    }

    /** For tests. */
    internal fun reset() {
        replaced = null
        latest = null
        save = {}
        clear = {}
    }
}

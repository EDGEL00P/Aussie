package com.aussie.tv.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Small Keystore-backed string encryption for sensitive tokens stored in prefs.
 * Falls back to null on failure (caller keeps/uses the plain value only for migration).
 */
object SecurePrefs {
    private const val ALIAS = "aussie_tube_tokens"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORM = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val PREFIX = "v1:"

    @Volatile private var cachedKey: SecretKey? = null

    private fun key(create: Boolean): SecretKey? {
        cachedKey?.let { return it }
        synchronized(this) {
            cachedKey?.let { return it }
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
            if (existing != null) {
                cachedKey = existing
                return existing
            }
            if (!create) return null
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            gen.init(
                KeyGenParameterSpec.Builder(
                    ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            return gen.generateKey().also { cachedKey = it }
        }
    }

    private fun encryptOnce(plain: String): String? {
        val k = key(create = true) ?: return null
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, k)
        val iv = cipher.iv
        if (iv == null || iv.size != IV_BYTES) return null
        val enc = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val packed = ByteArray(IV_BYTES + enc.size)
        System.arraycopy(iv, 0, packed, 0, IV_BYTES)
        System.arraycopy(enc, 0, packed, IV_BYTES, enc.size)
        return PREFIX + Base64.encodeToString(packed, Base64.NO_WRAP)
    }

    fun encrypt(plain: String): String? {
        if (plain.isBlank()) return null
        val first = runCatching { encryptOnce(plain) }
        if (first.isSuccess) return first.getOrNull()
        // A transient keystore/provider error must not delete the alias: deleting it would make
        // existing v1: secrets undecryptable. Return null and let the caller keep the prior value.
        return synchronized(this) {
            cachedKey = null
            runCatching { encryptOnce(plain) }.onFailure { cachedKey = null }.getOrNull()
        }
    }

    fun decrypt(value: String?): String? {
        if (value.isNullOrBlank()) return null
        if (!value.startsWith(PREFIX)) return value // legacy plain token (migration)
        return runCatching {
            val k = key(create = false) ?: return null
            val packed = Base64.decode(value.removePrefix(PREFIX), Base64.NO_WRAP)
            if (packed.size <= IV_BYTES) return null
            val iv = packed.copyOfRange(0, IV_BYTES)
            val enc = packed.copyOfRange(IV_BYTES, packed.size)
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(TAG_BITS, iv))
            String(cipher.doFinal(enc), Charsets.UTF_8)
        }.onFailure { cachedKey = null }.getOrNull()
    }

    /** True when the keystore encrypts right now: a probe round-trips through it. */
    fun healthy(): Boolean = runCatching { encryptOnce("aussie-probe") != null }.getOrDefault(false)
}

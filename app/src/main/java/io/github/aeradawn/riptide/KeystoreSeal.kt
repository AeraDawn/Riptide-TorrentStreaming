package io.github.aeradawn.riptide

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts small private files with an AES-256-GCM key kept in the Android Keystore: the app can
 * use it but it can't be read out, and on most phones it lives in secure hardware. Used for
 * [Platform.seal] / [Platform.open].
 *
 * Sealed layout: version (1), IV length, IV, then the ciphertext with GCM's tag.
 */
internal object KeystoreSeal {
    private const val STORE = "AndroidKeyStore"
    private const val ALIAS = "riptide-local-data"
    private const val VERSION: Byte = 1
    private const val TAG_BITS = 128
    private const val TRANSFORM = "AES/GCM/NoPadding"

    @Synchronized fun seal(plain: ByteArray): ByteArray? {
        // A key the Keystore can no longer use (it happens after some OS updates) is replaced.
        val cipher = runCatching { encryptor(key(create = true)) }.getOrNull()
            ?: runCatching { forget(); encryptor(key(create = true)) }.getOrNull()
            ?: return null
        return runCatching {
            val iv = cipher.iv
            byteArrayOf(VERSION, iv.size.toByte()) + iv + cipher.doFinal(plain)
        }.getOrNull()
    }

    @Synchronized fun open(sealed: ByteArray): ByteArray? = runCatching {
        if (sealed.size < 2 || sealed[0] != VERSION) return null
        val ivLen = sealed[1].toInt() and 0xFF
        if (ivLen == 0 || sealed.size < 2 + ivLen) return null
        val key = key(create = false) ?: return null
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed, 2, ivLen))
        c.doFinal(sealed, 2 + ivLen, sealed.size - 2 - ivLen)
    }.getOrNull()

    /** The Keystore picks a fresh random IV for each encryption. */
    private fun encryptor(key: SecretKey?): Cipher =
        Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key ?: error("no key")) }

    private fun key(create: Boolean): SecretKey? {
        val ks = KeyStore.getInstance(STORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) return null
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun forget() {
        runCatching { KeyStore.getInstance(STORE).apply { load(null) }.deleteEntry(ALIAS) }
    }
}

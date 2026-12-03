package io.github.aeradawn.riptide

/**
 * Encrypts small private files kept on this device, with a key the system holds for the app:
 * the Android Keystore on Android, Windows' DPAPI (tied to the Windows account) on Windows.
 * The key never sits next to the file, so a copied file can't be read.
 */
interface LocalSeal {
    /** [plain] encrypted, or null if this device can't encrypt (then don't write it out). */
    fun seal(plain: ByteArray): ByteArray?

    /** What [seal] made, decrypted; null if it can't be (other device, key gone, damaged). */
    fun open(sealed: ByteArray): ByteArray?
}

/** The platform's own key store (see each platform's `Platform.seal` / `Platform.open`). */
object PlatformSeal : LocalSeal {
    override fun seal(plain: ByteArray): ByteArray? = runCatching { Platform.seal(plain) }.getOrNull()
    override fun open(sealed: ByteArray): ByteArray? = runCatching { Platform.open(sealed) }.getOrNull()
}

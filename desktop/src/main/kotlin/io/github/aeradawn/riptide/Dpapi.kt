package io.github.aeradawn.riptide

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString

/**
 * Windows' Data Protection API: encrypts with a key Windows keeps for the signed-in account, so
 * only this Windows user on this PC can decrypt. Used for [Platform.seal] / [Platform.open].
 * Not available elsewhere (a Linux or macOS dev run): then [protect] and [unprotect] give null.
 */
internal object Dpapi {
    /** CRYPTPROTECT_UI_FORBIDDEN: never show a prompt. */
    private const val UI_FORBIDDEN = 0x1

    /** Mixed into the key, so other programs calling DPAPI for this user can't open our files. */
    private val ENTROPY = "Riptide local data v1".toByteArray()

    /** DATA_BLOB: a length and a pointer to the bytes. */
    class Blob() : Structure() {
        @JvmField var cbData: Int = 0
        @JvmField var pbData: Pointer? = null
        override fun getFieldOrder() = listOf("cbData", "pbData")

        /** Keeps the bytes' native copy alive while the blob is in use. */
        private var held: Memory? = null

        constructor(bytes: ByteArray) : this() {
            val m = Memory(maxOf(1, bytes.size).toLong())
            if (bytes.isNotEmpty()) m.write(0, bytes, 0, bytes.size)
            held = m
            cbData = bytes.size
            pbData = m
        }
    }

    @Suppress("FunctionName")
    private interface Crypt32 : Library {
        fun CryptProtectData(dataIn: Blob, description: WString?, entropy: Blob?, reserved: Pointer?, prompt: Pointer?, flags: Int, dataOut: Blob): Boolean
        fun CryptUnprotectData(dataIn: Blob, description: Pointer?, entropy: Blob?, reserved: Pointer?, prompt: Pointer?, flags: Int, dataOut: Blob): Boolean
    }

    @Suppress("FunctionName")
    private interface Kernel32 : Library {
        fun LocalFree(mem: Pointer?): Pointer?
    }

    private val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows")
    private val crypt32: Crypt32? by lazy { if (!isWindows) null else runCatching { Native.load("crypt32", Crypt32::class.java) }.getOrNull() }
    private val kernel32: Kernel32? by lazy { if (!isWindows) null else runCatching { Native.load("kernel32", Kernel32::class.java) }.getOrNull() }

    fun protect(plain: ByteArray): ByteArray? {
        val c = crypt32 ?: return null
        val out = Blob()
        if (!c.CryptProtectData(Blob(plain), null, Blob(ENTROPY), null, null, UI_FORBIDDEN, out)) return null
        return take(out)
    }

    fun unprotect(sealed: ByteArray): ByteArray? {
        val c = crypt32 ?: return null
        val out = Blob()
        if (!c.CryptUnprotectData(Blob(sealed), null, Blob(ENTROPY), null, null, UI_FORBIDDEN, out)) return null
        return take(out)
    }

    /** Copies out what Windows returned and frees its buffer. */
    private fun take(out: Blob): ByteArray? {
        val p = out.pbData ?: return null
        return try { p.getByteArray(0, out.cbData) } finally { kernel32?.LocalFree(p) }
    }
}

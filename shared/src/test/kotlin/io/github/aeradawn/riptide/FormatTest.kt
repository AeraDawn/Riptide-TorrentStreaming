package io.github.aeradawn.riptide

import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class FormatTest {
    private val saved = Locale.getDefault()
    @BeforeTest fun english() = Locale.setDefault(Locale.US)
    @AfterTest fun restore() = Locale.setDefault(saved)

    @Test fun bytes() {
        assertEquals("0 B", formatBytes(0))
        assertEquals("1023 B", formatBytes(1023))
        assertEquals("1.0 KB", formatBytes(1024))
        assertEquals("1.5 MB", formatBytes(1536L * 1024))
        assertEquals("2.0 GB", formatBytes(2L shl 30))
        assertEquals("1024.0 TB", formatBytes(1L shl 50))
    }

    @Test fun durations() {
        assertEquals("0:00", formatDuration(0))
        assertEquals("1:23", formatDuration(83_000))
        assertEquals("1:02:03", formatDuration(3_723_000))
        assertEquals("0:00", formatDuration(-5_000))
    }
}

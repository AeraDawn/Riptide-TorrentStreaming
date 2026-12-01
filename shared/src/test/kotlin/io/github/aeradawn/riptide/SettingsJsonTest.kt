package io.github.aeradawn.riptide

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals

class SettingsJsonTest {
    @Test fun roundTrip() {
        val s = AppSettings(themeMode = "NORD", brightness = "BLACK", barebones = true, skipSeconds = 15, verboseLog = true, accent = "OCEAN")
        assertEquals(s, AppSettings.fromJson(s.toJson()))
    }

    @Test fun defaultsSurviveRoundTrip() {
        assertEquals(AppSettings(), AppSettings.fromJson(AppSettings().toJson()))
    }

    @Test fun missingKeysUseDefaults() {
        // Saved settings predate first-run setup, so they count as set up.
        assertEquals(AppSettings(setupDone = true), AppSettings.fromJson("{}"))
    }

    @Test fun oldThemeModesMigrate() {
        fun theme(json: String) = AppSettings.fromJson(json).let { it.themeMode to it.brightness }
        assertEquals("DEFAULT" to "BLACK", theme("""{"themeMode":"BLACK"}"""))
        assertEquals("AERO" to "DARK", theme("""{"themeMode":"AERO_DARK"}"""))
        assertEquals("SAKURA" to "LIGHT", theme("""{"themeMode":"SAKURA"}"""))
        assertEquals("NORD" to "DARK", theme("""{"themeMode":"NORD"}"""))
        // Synced from a new device: brightness already separate, keep it.
        assertEquals("AERO" to "BLACK", theme("""{"themeMode":"AERO","brightness":"BLACK"}"""))
        // An old key next to a new brightness (mixed versions): fix the key, keep the brightness.
        assertEquals("DEFAULT" to "LIGHT", theme("""{"themeMode":"DARK","brightness":"LIGHT"}"""))
    }

    @Test fun jsonHasEveryField() {
        val keys = JSONObject(AppSettings().toJson()).keySet()
        val fields = AppSettings::class.java.declaredFields.map { it.name }.filter { !it.startsWith("$") && it != "Companion" }
        val missing = fields - keys
        assertEquals(emptyList(), missing, "fields not saved to JSON")
    }
}

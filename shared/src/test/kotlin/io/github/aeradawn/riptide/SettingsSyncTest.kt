package io.github.aeradawn.riptide

import io.github.aeradawn.riptide.sync.SettingsSync
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals

class SettingsSyncTest {
    @Test fun appearanceOnlyFromOwnPlatform() {
        val mine = JSONObject().put("themeMode", "DARK").put("accent", "OCEAN").put("autoPlayNext", false).put("storageLimitGb", 50)
        // Shared options come across; appearance in the shared part (older apps sent it) and
        // per-device options don't.
        val theirs = JSONObject().put("themeMode", "LIGHT").put("autoPlayNext", true).put("storageLimitGb", 5)
        val look = JSONObject().put("accent", "SUNSET")
        val out = SettingsSync.combine(JSONObject(mine.toString()), theirs, look)
        assertEquals("DARK", out.getString("themeMode"))
        assertEquals("SUNSET", out.getString("accent"))
        assertEquals(true, out.getBoolean("autoPlayNext"))
        assertEquals(50, out.getInt("storageLimitGb"))
        // No appearance for this platform yet: keep our own look.
        val none = SettingsSync.combine(JSONObject(mine.toString()), theirs, null)
        assertEquals("OCEAN", none.getString("accent"))
    }
}

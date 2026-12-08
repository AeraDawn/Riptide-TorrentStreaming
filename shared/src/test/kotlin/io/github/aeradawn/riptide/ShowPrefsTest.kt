package io.github.aeradawn.riptide

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShowPrefsTest {
    private val base = AppSettings.Languages("en", "en", false)

    @Test fun emptyFollowsSettings() = assertEquals(base, ShowPrefs().languages(base))

    @Test fun showOverridesLanguagesAndSubtitles() =
        assertEquals(AppSettings.Languages("ja", "en", true), ShowPrefs(audioLanguage = "ja", subtitles = "ON").languages(base))

    @Test fun jsonRoundTrip() {
        val p = ShowPrefs(speed = 1.25f, resize = "ZOOM", audioLanguage = "", subtitleLanguage = "es", subtitles = "OFF", skipIntro = "AUTO")
        assertEquals(p, ShowPrefs.fromJson(JSONObject(p.toJson().toString())))
        assertTrue(ShowPrefs.fromJson(JSONObject()).isEmpty)
    }

    @Test fun badValuesAreDropped() =
        assertTrue(ShowPrefs.fromJson(JSONObject().put("resize", "HUGE").put("subs", "MAYBE").put("intro", "x")).isEmpty)

    @Test fun keyPrefersImdb() {
        assertEquals("tt0944947", ShowPrefs.key(5, "tt0944947", 1399))
        assertEquals("tmdb:1399", ShowPrefs.key(5, null, 1399))
        assertEquals("id:5", ShowPrefs.key(5, " ", null))
    }

    @Test fun animeIntroMode() {
        val s = AppSettings(skipIntro = "BUTTON", animeSkipIntro = "AUTO")
        assertEquals("AUTO", s.introModeFor(true))
        assertEquals("BUTTON", s.introModeFor(false))
        assertEquals("BUTTON", s.copy(animeSkipIntro = "SAME").introModeFor(true))
    }

    @Test fun videoChoicesLayering() {
        val s = AppSettings(subtitlesOn = true, animeSubtitles = "OFF", skipIntro = "BUTTON", animeSkipIntro = "AUTO")
        val anime = VideoChoices.of(s, true, ShowPrefs())
        assertTrue(anime.subtitlesOff); assertFalse(anime.languages.subtitlesOn); assertEquals("AUTO", anime.introMode)
        val show = VideoChoices.of(s, true, ShowPrefs(subtitles = "ON", skipIntro = "OFF"))
        assertFalse(show.subtitlesOff); assertTrue(show.languages.subtitlesOn); assertEquals("OFF", show.introMode)
        assertFalse(VideoChoices.of(s, false, ShowPrefs()).subtitlesOff)
    }

    @Test fun localAddressesSkipTheProxy() {
        listOf("localhost", "127.0.0.1", "192.168.1.20", "10.0.0.2", "172.20.1.1", "[::1]", "tv.local").forEach { assertTrue(WebProxy.isLocal(it), it) }
        listOf("api.themoviedb.org", "172.32.0.1", "8.8.8.8").forEach { assertFalse(WebProxy.isLocal(it), it) }
    }

    @Test fun proxySettingsLoad() {
        val s = AppSettings(proxyType = "SOCKS5", proxyHost = "p.example", proxyPort = 1080, proxyUser = "u", proxyPassword = "pw", proxyWeb = true)
        val back = AppSettings.fromJson(s.toJson())
        assertEquals(s.proxyHost, back.proxyHost); assertEquals(1080, back.proxyPort); assertTrue(back.proxyOn && back.proxyWeb)
        assertFalse(AppSettings.fromJson("{}").proxyOn)
    }
}

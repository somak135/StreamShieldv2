package com.example.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.engine.AdBlockShieldEngine
import com.example.ui.screens.DiagnosticItem
import com.example.ui.screens.diagnosticItems
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Settings → Playback → Video quality: Wi-Fi and mobile data choices (December 2026). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VideoQualityTest {

    @Test
    fun `networks Android marks unmetered are Wi-Fi, metered ones mobile data`() {
        fun kind(notMetered: Boolean = false, wifi: Boolean = false, cellular: Boolean = false, ethernet: Boolean = false, vpn: Boolean = false) =
            NetworkKind.classify(notMetered, wifi, cellular, ethernet, vpn)
        assertEquals(NetworkKind.WIFI, kind(notMetered = true, wifi = true))
        assertEquals(NetworkKind.WIFI, kind(notMetered = true, ethernet = true))
        assertEquals(NetworkKind.MOBILE, kind(cellular = true))
        // A plan the carrier marks unmetered: Android's word goes.
        assertEquals(NetworkKind.WIFI, kind(notMetered = true, cellular = true))
        // A phone's hotspot, or Wi-Fi set as metered: it costs data.
        assertEquals(NetworkKind.MOBILE, kind(wifi = true))
        // A VPN over home Wi-Fi (Android 10+ marks VPNs metered unless the VPN app says not).
        assertEquals(NetworkKind.WIFI, kind(wifi = true, vpn = true))
        assertEquals(NetworkKind.WIFI, kind(ethernet = true, vpn = true))
        assertEquals(NetworkKind.MOBILE, kind(cellular = true, vpn = true))
        assertEquals(NetworkKind.MOBILE, kind(vpn = true))
        assertEquals(NetworkKind.MOBILE, kind())
    }

    @Test
    fun `each choice has YouTube's name, and the network picks one of the two`() {
        assertEquals(listOf("auto", "hd1080", "hd720", "large", "medium"), VideoQuality.WIFI_CHOICES.map { it.level })
        assertEquals(listOf("auto", "hd1080", "hd720", "large", "medium", "tiny"), VideoQuality.MOBILE_CHOICES.map { it.level })
        assertEquals(VideoQuality.P720, VideoQuality.forNetwork(VideoQuality.P720, VideoQuality.P360, NetworkKind.WIFI))
        assertEquals(VideoQuality.P360, VideoQuality.forNetwork(VideoQuality.P720, VideoQuality.P360, NetworkKind.MOBILE))
        assertEquals(VideoQuality.AUTO, VideoQuality.of("bogus"))
        assertEquals(VideoQuality.AUTO, VideoQuality.ofWifi("144p"))
        assertEquals(VideoQuality.P144, VideoQuality.ofMobile("144p"))
    }

    @Test
    fun `the Settings row says both choices in a few words`() {
        assertEquals("Auto on Wi-Fi and mobile data", VideoQuality.settingText(VideoQuality.AUTO, VideoQuality.AUTO))
        assertEquals("Auto on Wi-Fi · 480p on mobile data", VideoQuality.settingText(VideoQuality.AUTO, VideoQuality.P480))
        assertEquals("1080p on Wi-Fi · 144p on mobile data", VideoQuality.settingText(VideoQuality.P1080, VideoQuality.P144))
        assertEquals("720p on Wi-Fi and mobile data", VideoQuality.settingText(VideoQuality.P720, VideoQuality.P720))
    }

    @Test
    fun `only the player page gets the quality`() {
        val prefs = ShieldPreferencesState()
        assertEquals("large", JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = false, quality = "large")).getString("quality"))
        assertEquals("auto", JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = false)).getString("quality"))
        for (role in listOf("browse", "shorts")) {
            assertEquals(role, "auto", JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = false, role = role, quality = "large")).getString("quality"))
        }
    }

    @Test
    fun `both choices are Auto until set, stored and kept in a backup`() = runBlocking {
        val repo = UserPreferencesRepository(ApplicationProvider.getApplicationContext<Context>())
        val first = repo.preferencesFlow.first()
        assertEquals(VideoQuality.AUTO, first.qualityWifi)
        assertEquals(VideoQuality.AUTO, first.qualityMobile)
        repo.setVideoQuality(wifi = true, quality = VideoQuality.P1080)
        repo.setVideoQuality(wifi = false, quality = VideoQuality.P144)
        var p = repo.preferencesFlow.first()
        assertEquals(VideoQuality.P1080, p.qualityWifi)
        assertEquals(VideoQuality.P144, p.qualityMobile)
        // 144p is not offered on Wi-Fi.
        repo.setVideoQuality(wifi = true, quality = VideoQuality.P144)
        assertEquals(VideoQuality.AUTO, repo.preferencesFlow.first().qualityWifi)

        repo.setVideoQuality(wifi = true, quality = VideoQuality.P720)
        val backup = repo.toBackupJson(repo.preferencesFlow.first())
        assertEquals("720p", backup.getString("qualityWifi"))
        assertEquals("144p", backup.getString("qualityMobile"))
        repo.setVideoQuality(wifi = true, quality = VideoQuality.AUTO)
        repo.setVideoQuality(wifi = false, quality = VideoQuality.AUTO)
        repo.restoreFromBackup(backup)
        p = repo.preferencesFlow.first()
        assertEquals(VideoQuality.P720, p.qualityWifi)
        assertEquals(VideoQuality.P144, p.qualityMobile)
        // A backup from before the setting leaves it; one edited by hand becomes Auto.
        repo.restoreFromBackup(JSONObject().put("autoplayEnabled", true))
        assertEquals(VideoQuality.P720, repo.preferencesFlow.first().qualityWifi)
        repo.restoreFromBackup(JSONObject().put("qualityWifi", "4k").put("qualityMobile", "144p"))
        p = repo.preferencesFlow.first()
        assertEquals(VideoQuality.AUTO, p.qualityWifi)
        assertEquals(VideoQuality.P144, p.qualityMobile)
    }

    @Test
    fun `Diagnostics says what was asked, what YouTube fetches and the picture`() {
        assertEquals(
            "asked 480p on mobile data · YouTube 480p · picture 360p",
            VideoQuality.diagnosticsLine("large", low = false, youtube = "large", width = 640, height = 360, kind = NetworkKind.MOBILE)
        )
        assertEquals(
            "asked Auto on Wi-Fi · YouTube 1080p · picture 1080p",
            VideoQuality.diagnosticsLine("", low = false, youtube = "hd1080", width = 1920, height = 1080, kind = NetworkKind.WIFI)
        )
        // A tall video: the shorter side names it, as YouTube does.
        assertEquals(
            "asked lowest (only the sound plays) · YouTube 144p · picture 144p · waited for data after the switch",
            VideoQuality.diagnosticsLine("tiny", low = true, youtube = "tiny", width = 144, height = 256, kind = NetworkKind.WIFI, lowStalls = 1)
        )
        assertEquals(
            "asked Auto on Wi-Fi · YouTube Auto",
            VideoQuality.diagnosticsLine("", low = false, youtube = "auto", width = 0, height = 0, kind = NetworkKind.WIFI)
        )
        // The connection did not keep up with the choice: YouTube chooses (lower).
        assertEquals(
            "asked 720p on mobile data · YouTube 240p · picture 240p · slow connection: YouTube chooses",
            VideoQuality.diagnosticsLine("hd720", low = false, youtube = "small", width = 426, height = 240,
                kind = NetworkKind.MOBILE, released = true)
        )
        // The last time only the sound played stays readable once the app (Settings) is open.
        assertEquals(
            "asked 480p on Wi-Fi · YouTube 480p · picture 480p · last sound only: 144p for 12 min",
            VideoQuality.diagnosticsLine("large", low = false, youtube = "large", width = 854, height = 480,
                kind = NetworkKind.WIFI, lastLow = "tiny", lastLowMs = 12 * 60_000L + 5_000L)
        )
        assertEquals(
            "asked Auto on Wi-Fi · YouTube 360p · last sound only: 240p for 40 s",
            VideoQuality.diagnosticsLine("", low = false, youtube = "medium", width = 0, height = 0,
                kind = NetworkKind.WIFI, lastLow = "small", lastLowMs = 40_000L)
        )
        assertEquals(
            "asked Auto on Wi-Fi · YouTube 360p · last sound only: 144p for 2 h 5 min",
            VideoQuality.diagnosticsLine("", low = false, youtube = "medium", width = 0, height = 0,
                kind = NetworkKind.WIFI, lastLow = "tiny", lastLowMs = (2 * 3600 + 5 * 60) * 1000L)
        )
        // A song or a Short: the page reports no quality, and there is no line.
        assertNull(VideoQuality.diagnosticsLine("", low = false, youtube = "", width = 640, height = 360, kind = NetworkKind.WIFI))
        val items = diagnosticItems(lastStart = null, quality = "asked 480p on mobile data · YouTube 480p · picture 480p")
        assertTrue(items.any { it is DiagnosticItem.Value && it.label == "Playback quality" && it.value.startsWith("asked 480p") })
        assertTrue(diagnosticItems(lastStart = null).none { it is DiagnosticItem.Value && it.label == "Playback quality" })
    }

    @Test
    fun `the page's report is read`() {
        val state = com.example.browser.BrowserController.parseState(
            JSONObject(
                """{"videoId":"abc","qAsk":"tiny","qLow":true,"qNow":"tiny","qStall":2,"width":256,"height":144,""" +
                    """"qRel":true,"qLowQ":"small","qLowMs":725000,"qLowAt":1766600000000}"""
            )
        )!!
        assertEquals("tiny", state.qualityAsked)
        assertTrue(state.qualityLow)
        assertEquals("tiny", state.qualityNow)
        assertEquals(2, state.qualityLowStalls)
        assertTrue(state.qualityReleased)
        assertEquals("small", state.lastLowQuality)
        assertEquals(725_000L, state.lastLowMs)
        val old = com.example.browser.BrowserController.parseState(JSONObject("""{"videoId":"abc"}"""))!!
        assertEquals("", old.qualityNow)
        assertEquals("", old.lastLowQuality)
        assertEquals(false, old.qualityReleased)
    }
}

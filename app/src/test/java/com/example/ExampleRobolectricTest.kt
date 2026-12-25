package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.browser.BrowserController
import com.example.data.ShieldPreferencesState
import com.example.data.SleepRule
import com.example.data.UserPreferencesRepository
import com.example.data.durationLabel
import com.example.data.extractYouTubeVideoId
import com.example.data.formatCount
import com.example.data.formatSpeedBadge
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import com.example.engine.AdBlockShieldEngine
import com.example.engine.BlockKind
import com.example.engine.RequestFilter
import com.example.engine.SponsorBlockClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ExampleRobolectricTest {

    @Test
    fun `app name resolves`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("StreamShield", context.getString(R.string.app_name))
    }

    @Test
    fun `request filter blocks youtube ad endpoints and ad networks`() {
        assertEquals(BlockKind.AD, RequestFilter.evaluate("https://m.youtube.com/api/stats/ads?ver=2&ns=1", true))
        assertEquals(BlockKind.AD, RequestFilter.evaluate("https://www.youtube.com/pagead/adview?ai=1", true))
        assertEquals(BlockKind.AD, RequestFilter.evaluate("https://www.youtube.com/ptracking?pltype=adhost", true))
        assertEquals(BlockKind.AD, RequestFilter.evaluate("https://www.google.com/pagead/lvz?evtid=1", true))
        assertEquals(BlockKind.AD, RequestFilter.evaluate("https://securepubads.g.doubleclick.net/gampad/ads", true))
        assertEquals(BlockKind.AD, RequestFilter.evaluate("https://static.doubleclick.net/instream/ad_status.js", true))
        assertEquals(BlockKind.TRACKER, RequestFilter.evaluate("https://www.google-analytics.com/collect?v=1", true))
    }

    @Test
    fun `request filter leaves playback and page requests alone`() {
        assertNull(RequestFilter.evaluate("https://m.youtube.com/watch?v=MnCf88b1hG0", true))
        assertNull(RequestFilter.evaluate("https://m.youtube.com/youtubei/v1/player?key=x", true))
        assertNull(RequestFilter.evaluate("https://m.youtube.com/api/stats/watchtime?docid=x", true))
        assertNull(RequestFilter.evaluate("https://rr3---sn-abc.googlevideo.com/videoplayback?expire=1", true))
        assertNull(RequestFilter.evaluate("https://i.ytimg.com/vi/abc/hqdefault.jpg", true))
        // Look-alike hosts must not match by suffix.
        assertNull(RequestFilter.evaluate("https://notdoubleclick.net/x", true))
        assertNull(RequestFilter.evaluate("https://example.com/pagead/x", true))
        // Query strings are not paths.
        assertNull(RequestFilter.evaluate("https://m.youtube.com/results?search_query=/pagead/", true))
    }

    @Test
    fun `ad blocker check script gets a stand-in instead of being blocked`() {
        val url = "https://static.doubleclick.net/instream/ad_status.js"
        assertEquals("window.google_ad_status = 1;", RequestFilter.surrogateFor(url, true))
        assertNull(RequestFilter.surrogateFor(url, false))
        assertNull(RequestFilter.surrogateFor("https://static.doubleclick.net/other.js", true))
    }

    @Test
    fun `request filter is off when ad block is disabled`() {
        assertNull(RequestFilter.evaluate("https://m.youtube.com/api/stats/ads", false))
        assertNull(RequestFilter.evaluate("https://ad.doubleclick.net/x", false))
    }

    @Test
    fun `host and path parsing`() {
        assertEquals("m.youtube.com", RequestFilter.hostOf("https://user@M.YouTube.com:443/watch?v=1"))
        assertEquals("/watch", RequestFilter.pathOf("https://m.youtube.com/watch?v=1#t=3"))
        assertEquals("/", RequestFilter.pathOf("https://m.youtube.com"))
        assertNull(RequestFilter.hostOf("not a url"))
    }

    @Test
    fun `sponsorblock segments are parsed and filtered`() {
        // A hashed answer (engine/SponsorBlockTest has the rest): this video's parts only.
        val json = """
            [{"videoID":"abc123def45","segments":[
              {"category":"sponsor","actionType":"skip","segment":[30.5,75.0],"UUID":"a"},
              {"category":"selfpromo","actionType":"mute","segment":[100,110],"UUID":"b"},
              {"category":"interaction","actionType":"skip","segment":[10,10.4],"UUID":"c"},
              {"category":"selfpromo","segment":[5,9],"UUID":"d"}
            ]}]
        """.trimIndent()
        val segments = SponsorBlockClient.parseLookup(json, "abc123def45", listOf("sponsor", "selfpromo", "interaction")).segments
        assertEquals(listOf(5.0 to 9.0, 30.5 to 75.0, 100.0 to 110.0), segments.map { it.start to it.end })
        assertEquals(listOf("skip", "skip", "mute"), segments.map { it.action })
        assertTrue(SponsorBlockClient.parseLookup("Not Found", "abc123def45", listOf("sponsor")).failed)
        assertTrue(SponsorBlockClient.parseLookup("[]", "abc123def45", listOf("sponsor")).segments.isEmpty())
    }

    @Test
    fun `page config json carries live preferences`() {
        val prefs = ShieldPreferencesState(adBlockEnabled = false, backgroundPlayEnabled = true, playbackSpeed = 1.5f)
        val json = JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = true, appVisible = false))
        assertFalse(json.getBoolean("appVisible"))
        assertTrue(json.getBoolean("autoplay"))
        assertFalse(json.getBoolean("adBlock"))
        assertTrue(json.getBoolean("bgPlay"))
        assertTrue(json.getBoolean("pip"))
        assertEquals(1.5, json.getDouble("speed"), 0.001)
    }

    @Test
    fun `shield script ships in assets`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val script = AdBlockShieldEngine.shieldScript(context)
        assertTrue(script.contains("window.__streamShield"))
        assertTrue(script.contains("StreamShieldBridge"))
    }

    @Test
    fun `video ids are extracted from youtube urls`() {
        assertEquals("dQw4w9WgXcQ", extractYouTubeVideoId("https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=10"))
        assertEquals("dQw4w9WgXcQ", extractYouTubeVideoId("https://youtu.be/dQw4w9WgXcQ"))
        assertEquals("abcdefghijk", extractYouTubeVideoId("https://www.youtube.com/shorts/abcdefghijk"))
        assertNull(extractYouTubeVideoId("https://m.youtube.com/feed/subscriptions"))
    }

    @Test
    fun `speed and count formatting`() {
        assertEquals("1.0x", formatSpeedBadge(1.0f))
        assertEquals("1.1x", formatSpeedBadge(1.1f))
        assertEquals("1.25x", formatSpeedBadge(1.25f))
        assertEquals("999", formatCount(999))
        assertEquals("1.2k", formatCount(1_234))
        assertEquals("45k", formatCount(45_000))
    }

    @Test
    fun `setting times read as youtube writes them`() {
        assertEquals("Off", durationLabel(0))
        assertEquals("Off", durationLabel(-1, long = true))
        assertEquals("30 min", durationLabel(30))
        assertEquals("45 min", durationLabel(45))
        assertEquals("1 hr", durationLabel(60))
        assertEquals("1 hr 30 min", durationLabel(90))
        assertEquals("2 hr", durationLabel(120))
        assertEquals("50 min", durationLabel(50))
        assertEquals("30 minutes", durationLabel(30, long = true))
        assertEquals("45 minutes", durationLabel(45, long = true))
        assertEquals("1 hour", durationLabel(60, long = true))
        assertEquals("1 hour 30 minutes", durationLabel(90, long = true))
        assertEquals("2 hours", durationLabel(120, long = true))
        assertEquals("1 hour 1 minute", durationLabel(61, long = true))
        // Every choice in the sheet has its own label.
        val labels = SleepRule.STILL_WATCHING_CHOICES.map { durationLabel(it, long = true) }
        assertEquals(labels.size, labels.toSet().size)
    }

    @Test
    fun `Ask's language is English at first and survives a backup`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = UserPreferencesRepository(context)
        assertEquals("English", repo.preferencesFlow.first().askLanguage)
        repo.setAskLanguage("Bengali")
        assertEquals("Bengali", repo.preferencesFlow.first().askLanguage)
        val backup = repo.toBackupJson(repo.preferencesFlow.first())
        assertEquals("Bengali", backup.getString("askLanguage"))
        repo.setAskLanguage("English")
        repo.restoreFromBackup(backup)
        assertEquals("Bengali", repo.preferencesFlow.first().askLanguage)
        // A hand-edited file with an unknown language: English.
        repo.restoreFromBackup(JSONObject().put("askLanguage", "Klingon"))
        assertEquals("English", repo.preferencesFlow.first().askLanguage)
    }

    @Test
    fun `update checks are on at first and their switch survives a backup`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = UserPreferencesRepository(context)
        assertTrue(repo.preferencesFlow.first().updateChecks)
        repo.setUpdateChecks(false)
        val backup = repo.toBackupJson(repo.preferencesFlow.first())
        assertFalse(backup.getBoolean("updateChecks"))
        repo.setUpdateChecks(true)
        repo.restoreFromBackup(backup)
        assertFalse(repo.preferencesFlow.first().updateChecks)
    }

    @Test
    fun `still watching time survives a backup and odd restored times are clamped`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = UserPreferencesRepository(context)
        assertEquals(SleepRule.STILL_WATCHING_DEFAULT_MIN, repo.preferencesFlow.first().stillWatchingMinutes)
        val backup = repo.toBackupJson(ShieldPreferencesState(stillWatchingMinutes = 90))
        assertEquals(90, backup.getInt("stillWatchingMinutes"))
        repo.restoreFromBackup(backup)
        assertEquals(90, repo.preferencesFlow.first().stillWatchingMinutes)
        repo.restoreFromBackup(JSONObject().put("stillWatchingMinutes", 5))
        assertEquals(15, repo.preferencesFlow.first().stillWatchingMinutes)
        repo.restoreFromBackup(JSONObject().put("stillWatchingMinutes", -3))
        assertEquals(0, repo.preferencesFlow.first().stillWatchingMinutes)
        // A backup without the key leaves the setting alone.
        repo.setStillWatching(60)
        repo.restoreFromBackup(JSONObject().put("autoplayEnabled", true))
        assertEquals(60, repo.preferencesFlow.first().stillWatchingMinutes)
    }

    @Test
    fun `webview user agent is presented as chrome`() {
        val ua = "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/AP2A.240805.005; wv) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Version/4.0 Chrome/130.0.6723.107 Mobile Safari/537.36"
        assertEquals(
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/130.0.6723.107 Mobile Safari/537.36",
            BrowserController.chromeUserAgent(ua)
        )
        assertTrue(BrowserController.isYouTubeUrl("https://m.youtube.com/watch?v=1"))
        assertFalse(BrowserController.isYouTubeUrl("https://evil-youtube.com/"))
    }

    @Test
    fun `pip aspect ratio is clamped to what android accepts`() {
        assertEquals(16f / 9f, MainActivity.pipAspectRatio(1920, 1080).toFloat(), 0.001f)
        assertEquals(2.39f, MainActivity.pipAspectRatio(4000, 1000).toFloat(), 0.001f)
        assertEquals(1f / 2.39f, MainActivity.pipAspectRatio(100, 1000).toFloat(), 0.001f)
        assertEquals(16f / 9f, MainActivity.pipAspectRatio(0, 0).toFloat(), 0.001f)
    }
}

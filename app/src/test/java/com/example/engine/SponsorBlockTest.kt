package com.example.engine

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.ShieldPreferencesState
import com.example.data.UserPreferencesRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.security.MessageDigest

/**
 * SponsorBlock (December 2026): hashed lookups that never name the video, the categories' modes and
 * defaults the owner chose, their storage and backup, the page config, and the page's reports.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SponsorBlockTest {

    private val videoId = "kJQP7kiw5Fk"
    private val all = SponsorCategories.ALL.map { it.key }

    /** An OkHttp client that answers every request with [code] and [body], and keeps the requests. */
    private class FakeServer(var code: Int = 200, var body: String = "[]", var fail: Boolean = false) {
        val requests = mutableListOf<Request>()
        val client: OkHttpClient = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            requests += chain.request()
            if (fail) throw IOException("offline")
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message(if (code == 200) "OK" else "Not Found")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }).build()
    }

    private fun sha256Hex(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    /** A hashed answer: this video's parts among two other videos'. */
    private fun answer(): String = JSONArray()
        .put(JSONObject().put("videoID", "otherVideo1").put("segments", JSONArray().put(segment("sponsor", "skip", 1.0, 30.0, "x1"))))
        .put(
            JSONObject().put("videoID", videoId).put(
                "segments", JSONArray()
                    .put(segment("music_offtopic", "skip", 249.38, 281.521, "e0cfc56a57262c78afc34f978318be4cd46dae70d758fdd6b25c3a529367dae96"))
                    .put(segment("music_offtopic", "skip", 0.0, 21.808434, "728cbf1743f4b5230ee4a9c7b254e316aa90720ec35297b17aaf6d23907c1a83"))
                    .put(segment("poi_highlight", "poi", 21.808, 21.808, "bcf6e75825bca74f"))
                    .put(segment("sponsor", "mute", 100.0, 110.0, "mute1"))
                    .put(segment("selfpromo", "full", 0.0, 0.0, "full1"))
                    .put(segment("interaction", "skip", 10.0, 10.4, "tooShort"))
                    .put(segment("exclusive_access", "full", 0.0, 0.0, "unknownCategory"))
                    .put(segment("sponsor", "chapter", 5.0, 9.0, "unknownAction"))
            )
        )
        .put(JSONObject().put("videoID", "otherVideo2").put("segments", JSONArray()))
        .toString()

    private fun segment(category: String, action: String, start: Double, end: Double, uuid: String) = JSONObject()
        .put("category", category).put("actionType", action).put("segment", JSONArray().put(start).put(end))
        .put("UUID", uuid).put("videoDuration", 281.521).put("locked", 1).put("votes", 4)

    @Test
    fun `the lookup names only a 4-character prefix of the id's SHA-256`() {
        val server = FakeServer(body = answer())
        SponsorBlockClient(server.client).lookup(videoId, all)
        val url = server.requests.single().url
        assertEquals("f1d9", SponsorBlockClient.hashPrefix(videoId))
        assertEquals(sha256Hex(videoId).take(4), SponsorBlockClient.hashPrefix(videoId))
        assertEquals("sponsor.ajay.app", url.host)
        assertEquals("/api/skipSegments/f1d9", url.encodedPath)
        // The plain id is nowhere in the request.
        assertFalse(url.toString().contains(videoId))
        assertNull(url.queryParameter("videoID"))
        assertEquals(all, JSONArray(url.queryParameter("categories")).let { a -> (0 until a.length()).map(a::getString) })
        assertEquals(listOf("skip", "mute", "poi", "full"), JSONArray(url.queryParameter("actionTypes")).let { a -> (0 until a.length()).map(a::getString) })
    }

    @Test
    fun `only this video's parts are kept, sorted, in known categories and actions`() {
        val lookup = SponsorBlockClient(FakeServer(body = answer()).client).lookup(videoId, all)
        assertFalse(lookup.failed)
        assertEquals(
            listOf("music_offtopic/skip@0.0", "poi_highlight/poi@21.808", "sponsor/mute@100.0", "music_offtopic/skip@249.38", "selfpromo/full@0.0")
                .sortedBy { it.substringAfter('@').toDouble() },
            lookup.segments.map { "${it.category}/${it.action}@${it.start}" }
        )
        val intro = lookup.segments.first { it.category == "music_offtopic" }
        assertEquals(21.808434, intro.end, 1e-9)
        assertEquals("728cbf1743f4b523", intro.id)
        val highlight = lookup.segments.first { it.action == "poi" }
        assertEquals(highlight.start, highlight.end, 0.0)
        // For the page: compact objects.
        val json = JSONArray(SponsorBlockClient.segmentsToJson(lookup.segments)).getJSONObject(0)
        assertEquals(setOf("s", "e", "c", "a", "id"), json.keys().asSequence().toSet())
    }

    @Test
    fun `categories turned off are neither asked for nor kept`() {
        val server = FakeServer(body = answer())
        val lookup = SponsorBlockClient(server.client).lookup(videoId, listOf("sponsor", "selfpromo"))
        assertEquals("""["sponsor","selfpromo"]""", server.requests.single().url.queryParameter("categories"))
        assertTrue(lookup.segments.none { it.category == "music_offtopic" || it.category == "poi_highlight" })
        assertEquals(listOf("selfpromo", "sponsor"), lookup.segments.map { it.category })
    }

    @Test
    fun `404 means none, other failures are quiet and not cached`() {
        val server = FakeServer(code = 404, body = "Not Found")
        val client = SponsorBlockClient(server.client)
        val none = client.lookup(videoId, all)
        assertTrue(none.segments.isEmpty())
        assertFalse(none.failed)

        server.code = 500
        val other = SponsorBlockClient(server.client)
        assertTrue(other.lookup(videoId, all).failed)
        server.code = 200
        server.body = "<html>"
        assertTrue(other.lookup(videoId, all).failed)
        server.fail = true
        val offline = other.lookup(videoId, all)
        assertTrue(offline.failed)
        assertTrue(offline.segments.isEmpty())
        // A video not in the answer: none.
        server.fail = false
        server.body = "[]"
        assertFalse(other.lookup(videoId, all).failed)
        // A bad id or no categories: nothing is sent.
        val before = server.requests.size
        assertTrue(other.lookup("not an id", all).segments.isEmpty())
        assertTrue(other.lookup(videoId, emptyList()).segments.isEmpty())
        assertEquals(before, server.requests.size)
    }

    @Test
    fun `an answer is kept an hour for the same categories`() {
        var now = 1_000_000L
        val server = FakeServer(body = answer())
        val client = SponsorBlockClient(server.client, now = { now })
        client.lookup(videoId, all)
        client.lookup(videoId, all)
        assertEquals(1, server.requests.size)
        client.lookup(videoId, listOf("sponsor"))
        assertEquals(2, server.requests.size)
        client.lookup(videoId, listOf("sponsor"))
        now += 61 * 60 * 1000L
        client.lookup(videoId, listOf("sponsor"))
        assertEquals(3, server.requests.size)
    }

    @Test
    fun `the defaults are the owner's choices`() {
        val modes = ShieldPreferencesState().sponsorModes
        assertEquals(SponsorMode.SKIP, modes["sponsor"])
        assertEquals(SponsorMode.SKIP, modes["selfpromo"])
        assertEquals(SponsorMode.SKIP, modes["interaction"])
        assertEquals(SponsorMode.SKIP, modes["music_offtopic"])
        assertEquals(SponsorMode.BUTTON, modes["intro"])
        assertEquals(SponsorMode.BUTTON, modes["outro"])
        assertEquals(SponsorMode.BUTTON, modes["preview"])
        assertEquals(SponsorMode.OFF, modes["filler"])
        assertEquals(SponsorMode.MARK, modes["poi_highlight"])
        assertEquals(9, modes.size)
        // Filler is off by default, so it is not asked for.
        assertEquals(all - "filler", SponsorCategories.lookedUp(modes))
    }

    @Test
    fun `choices are stored as chosen and read back with the defaults`() {
        val choices = SponsorCategories.parse("sponsor=button,intro=off,poi_highlight=button,bogus=skip,filler=nonsense,outro=skip")
        // The highlight cannot have a button; unknown categories and modes are dropped.
        assertEquals(mapOf("sponsor" to SponsorMode.BUTTON, "intro" to SponsorMode.OFF, "outro" to SponsorMode.SKIP), choices)
        assertEquals("sponsor=button,intro=off,outro=skip", SponsorCategories.encode(choices))
        val modes = SponsorCategories.modes(choices)
        assertEquals(SponsorMode.BUTTON, modes["sponsor"])
        assertEquals(SponsorMode.SKIP, modes["selfpromo"])
        assertEquals(SponsorMode.MARK, modes["poi_highlight"])
        assertEquals(choices, SponsorCategories.with(choices, "poi_highlight", SponsorMode.SKIP))
        assertEquals(SponsorMode.SKIP, SponsorCategories.with(choices, "filler", SponsorMode.SKIP)["filler"])
        assertTrue(SponsorCategories.parse(null).isEmpty())
    }

    @Test
    fun `a chosen mode is stored and survives a backup, only the categories chosen`() = runBlocking {
        val repo = UserPreferencesRepository(ApplicationProvider.getApplicationContext<Context>())
        assertTrue(repo.preferencesFlow.first().sponsorChoices.isEmpty())
        repo.setSponsorMode("intro", SponsorMode.SKIP)
        repo.setSponsorMode("filler", SponsorMode.BUTTON)
        repo.setSponsorMode("poi_highlight", SponsorMode.BUTTON) // not a choice for the highlight: ignored
        val prefs = repo.preferencesFlow.first()
        assertEquals(mapOf("intro" to SponsorMode.SKIP, "filler" to SponsorMode.BUTTON), prefs.sponsorChoices)
        assertEquals(SponsorMode.BUTTON, prefs.sponsorModes["filler"])

        val backup = repo.toBackupJson(prefs)
        assertEquals("skip", backup.getJSONObject("sponsorCategories").getString("intro"))
        assertEquals(2, backup.getJSONObject("sponsorCategories").length())
        repo.setSponsorMode("intro", SponsorMode.OFF)
        repo.setSponsorMode("filler", SponsorMode.OFF)
        repo.restoreFromBackup(backup)
        assertEquals(mapOf("intro" to SponsorMode.SKIP, "filler" to SponsorMode.BUTTON), repo.preferencesFlow.first().sponsorChoices)

        // A hand-edited file: unknown categories and modes are dropped; an older backup leaves the choices alone.
        repo.restoreFromBackup(JSONObject().put("sponsorCategories", JSONObject().put("sponsor", "button").put("x", "skip").put("intro", "loud")))
        assertEquals(mapOf("sponsor" to SponsorMode.BUTTON), repo.preferencesFlow.first().sponsorChoices)
        repo.restoreFromBackup(JSONObject().put("autoplayEnabled", true))
        assertEquals(mapOf("sponsor" to SponsorMode.BUTTON), repo.preferencesFlow.first().sponsorChoices)
    }

    @Test
    fun `the page config carries every category's mode and whether the page is shown full size`() {
        val prefs = ShieldPreferencesState(sponsorChoices = mapOf("intro" to SponsorMode.OFF))
        val json = JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = false))
        val modes = json.getJSONObject("sponsorModes")
        assertEquals("off", modes.getString("intro"))
        assertEquals("skip", modes.getString("music_offtopic"))
        assertEquals("mark", modes.getString("poi_highlight"))
        assertTrue(json.getBoolean("pageFull"))
        assertFalse(JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = false, pageFull = false)).getBoolean("pageFull"))
        assertFalse(JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = true)).getBoolean("pageFull"))
        assertFalse(JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = false, pageShown = false)).getBoolean("pageFull"))
        // The Shorts tab never skips.
        assertFalse(JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = false, role = "shorts")).getBoolean("sponsorSkip"))
    }

    @Test
    fun `the page's names, colours and defaults match the app's`() {
        val script = AdBlockShieldEngine.shieldScript(ApplicationProvider.getApplicationContext())
        fun table(name: String): Map<String, String> {
            val body = Regex("var $name = \\{([^}]*)\\}").find(script)?.groupValues?.get(1)
            assertNotNull(name, body)
            return Regex("(\\w+): '([^']*)'").findAll(body!!).associate { it.groupValues[1] to it.groupValues[2] }
        }
        val names = table("SPONSOR_NAMES")
        val colors = table("SPONSOR_COLORS")
        val defaults = table("SPONSOR_DEFAULT_MODES")
        SponsorCategories.ALL.forEach { c ->
            assertEquals(c.key, c.chipName, names[c.key])
            assertEquals(c.key, "#%06x".format(c.color and 0xFFFFFF), colors[c.key])
            assertEquals(c.key, c.default.key, defaults[c.key])
        }
        assertEquals(SponsorCategories.ALL.size, names.size)
    }

    @Test
    fun `the page's reports are read, anything else is not`() {
        val event = SponsorEvent.parse("""{"kind":"auto","v":"kJQP7kiw5Fk","c":"music_offtopic","id":"728cbf1743f4b523","len":22,"chip":false}""")
        assertNotNull(event)
        assertEquals("auto", event!!.kind)
        assertEquals("music_offtopic", event.category)
        assertEquals(22, event.seconds)
        assertFalse(event.chip)
        assertNull(SponsorEvent.parse("35"))
        assertNull(SponsorEvent.parse("""{"kind":"explode"}"""))
        assertNull(SponsorEvent.parse(null))
        assertEquals("non-music part", SponsorCategories.chipName("music_offtopic"))
    }

    @Test
    fun `Diagnostics sums up the last video`() {
        val lookup = SponsorBlockClient.parseLookup(answer(), videoId, all)
        val d = SponsorDiagnostics.of(videoId, lookup)
        assertEquals(3, d.found)
        assertTrue(d.highlight)
        assertEquals("3 parts (non-music part 2, sponsor 1), a highlight · 0 skipped", d.summary())
        assertEquals(
            "3 parts (non-music part 2, sponsor 1), a highlight · 2 skipped · 1 by button · 1 undone",
            d.copy(skipped = 2, buttons = 1, undone = 1).summary()
        )
        assertEquals("nothing marked", SponsorDiagnostics.of(videoId, SponsorLookup.NONE).summary())
        assertEquals("no answer from SponsorBlock", SponsorDiagnostics.of(videoId, SponsorLookup.FAILED).summary())
    }

    private fun event(kind: String, chip: Boolean = false, v: String = videoId, c: String = "sponsor", len: Int = 12) =
        SponsorEvent(kind = kind, videoId = v, category = c, id = "seg1", seconds = len, chip = chip)

    @Test
    fun `the banner offers Undo only for a skip or mute the page showed no chip for, with the app on screen`() {
        // The page could not show its chip (floating card, mini-player, minimized YouTube Music).
        assertTrue(event("auto").offersBannerUndo(appVisible = true, pip = false))
        assertTrue(event("mute").offersBannerUndo(appVisible = true, pip = false))
        // The page showed its own Undo chip: no banner.
        assertFalse(event("auto", chip = true).offersBannerUndo(appVisible = true, pip = false))
        assertFalse(event("mute", chip = true).offersBannerUndo(appVisible = true, pip = false))
        // Hidden (screen off) or in PiP: nobody to tap it.
        assertFalse(event("auto").offersBannerUndo(appVisible = false, pip = false))
        assertFalse(event("auto").offersBannerUndo(appVisible = true, pip = true))
        // A Skip button tap or an Undo is not offered again.
        assertFalse(event("button").offersBannerUndo(appVisible = true, pip = false))
        assertFalse(event("undo").offersBannerUndo(appVisible = true, pip = false))
        // An Undo ends the banner's Undo; nothing else does.
        assertTrue(event("undo").endsBannerUndo)
        assertFalse(event("auto").endsBannerUndo)
        assertFalse(event("button").endsBannerUndo)
        assertEquals("Skipped sponsor (12 s)", event("auto").bannerText())
        assertEquals("Muted non-music part", event("mute", c = "music_offtopic", len = 0).bannerText())
    }

    @Test
    fun `Diagnostics counts the page's skips, button taps and undos for its own video only`() {
        var d = SponsorDiagnostics(videoId, found = 2, categories = "sponsor 2")
        d = d.after(event("auto")).after(event("mute")).after(event("button")).after(event("undo"))
        assertEquals(2, d.skipped)
        assertEquals(1, d.buttons)
        assertEquals(1, d.undone)
        // Another video's report (the lookup of the next video already arrived) is not counted.
        assertEquals(d, d.after(event("auto", v = "otherVideo1")))
    }

    @Test
    fun `only turning a category on that was not looked up needs a new lookup`() {
        val lookedUp = SponsorCategories.lookedUp(SponsorCategories.DEFAULT_MODES)
        assertFalse("filler is off by default", "filler" in lookedUp)
        assertTrue(SponsorCategories.needsLookup("filler", SponsorMode.SKIP, lookedUp))
        assertTrue(SponsorCategories.needsLookup("filler", SponsorMode.BUTTON, lookedUp))
        // Skip <-> Button changes only the page's config; turning off needs nothing.
        assertFalse(SponsorCategories.needsLookup("intro", SponsorMode.SKIP, lookedUp))
        assertFalse(SponsorCategories.needsLookup("sponsor", SponsorMode.BUTTON, lookedUp))
        assertFalse(SponsorCategories.needsLookup("sponsor", SponsorMode.OFF, lookedUp))
        assertFalse(SponsorCategories.needsLookup("filler", SponsorMode.OFF, lookedUp))
        // The lookup made then asks for the category (the new modes, not the old preferences).
        val modes = SponsorCategories.modes(SponsorCategories.with(emptyMap(), "filler", SponsorMode.SKIP))
        assertTrue("filler" in SponsorCategories.lookedUp(modes))
    }
}

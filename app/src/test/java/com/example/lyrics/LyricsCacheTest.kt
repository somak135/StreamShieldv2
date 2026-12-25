package com.example.lyrics

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The phone's copy of lyrics (one file per song, 600 at most, misses looked up again after a
 * week, downloads' lyrics kept until the download goes), the service in front of it (lookups
 * only when needed; failures not remembered) and the sheet's state (it follows the song, the
 * page's line reports, nothing looked up while hidden).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LyricsCacheTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private var clock = 1_000_000_000L
    private val day = 24 * 60 * 60 * 1000L
    private val synced = Lyrics(listOf(LyricLine(0L, ""), LyricLine(6_540L, "Line 1")), synced = true, source = "LRCLIB", credit = "Lyrics from LRCLIB")
    private val id = "FXovf5dsRTw"

    private fun cache(cap: Int = LyricsCache.CAP) = LyricsCache(File(tmp.root, "lyrics"), now = { clock }, cap = cap)

    @Test
    fun `lyrics are saved and read back as they were`() {
        val cache = cache()
        cache.write(id, synced)
        assertEquals(LyricsCache.Entry.Hit(synced), cache.read(id))
        val instrumental = Lyrics.instrumental("LRCLIB", "Lyrics from LRCLIB")
        cache.write("kJQP7kiw5Fk", instrumental)
        assertEquals(instrumental, cache.lyrics("kJQP7kiw5Fk"))
        assertTrue(File(tmp.root, "lyrics/$id.json").isFile)
    }

    @Test
    fun `a miss is remembered for a week, then looked up again`() {
        val cache = cache()
        cache.writeMiss(id)
        clock += 6 * day
        assertEquals(LyricsCache.Entry.Miss(clock - 6 * day), cache.read(id))
        clock += day
        assertNull(cache.read(id))
    }

    @Test
    fun `at most the cap, the least recently read go first`() {
        val cache = cache(cap = 3)
        listOf("aaaaaaaaaaa", "bbbbbbbbbbb", "ccccccccccc").forEach { clock += 1_000; cache.write(it, synced) }
        clock += 1_000
        cache.read("aaaaaaaaaaa")   // read again: now the newest
        clock += 1_000
        cache.write("ddddddddddd", synced)
        assertEquals(3, cache.size())
        assertNull(cache.read("bbbbbbbbbbb"))
        assertTrue(cache.read("aaaaaaaaaaa") is LyricsCache.Entry.Hit)
        assertTrue(cache.read("ddddddddddd") is LyricsCache.Entry.Hit)
    }

    @Test
    fun `a download's lyrics are kept apart, never evicted, and go with the download`() {
        val cache = cache(cap = 1)
        cache.keep(id, synced)
        assertTrue(cache.isKept(id))
        clock += 1_000
        cache.write("bbbbbbbbbbb", synced)
        clock += 1_000
        cache.write("ccccccccccc", synced)
        assertEquals(synced, cache.lyrics(id))
        assertEquals(1, cache.size())
        cache.dropKept(id)
        assertFalse(cache.isKept(id))
        assertNull(cache.read(id))
    }

    @Test
    fun `bad ids and broken files are ignored`() {
        val cache = cache()
        cache.write("../../evil", synced)
        assertNull(cache.read("../../evil"))
        File(tmp.root, "lyrics").mkdirs()
        File(tmp.root, "lyrics/$id.json").writeText("{not json")
        assertNull(cache.read(id))
        assertFalse(File(tmp.root, "lyrics/$id.json").exists())
    }

    @Test
    fun `the cache lives out of backups`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(File(context.noBackupFilesDir, "lyrics"), LyricsCache.dirOf(context.noBackupFilesDir))
    }

    // ---- The service ----

    private val http = FakeLyricsHttp()
    private var online = true
    private fun service(cache: LyricsCache = cache()) = LyricsService(
        cache = cache,
        finder = LyricsFinder(http, "StreamShield/test (x)", { "1.0" }, now = { clock }, sleep = { clock += it }),
        online = { online }
    )
    private val song = LyricsSong(id, "Despacito", "Luis Fonsi", 229)
    private val syncedRecord = """{"trackName":"Despacito","artistName":"Luis Fonsi","duration":229,"instrumental":false,
        "plainLyrics":"A","syncedLyrics":"[00:06.54] Line 1"}"""

    @Test
    fun `saved lyrics need no request, a miss neither until Try again`() = runBlocking {
        val cache = cache()
        val service = service(cache)
        http.lrclibGet = HttpAnswer(200, syncedRecord)
        assertTrue(service.load(song) is LyricsResult.Found)
        assertTrue(service.load(song) is LyricsResult.Found)
        assertEquals(1, http.calls.size)
        assertTrue(service.lastLookup.startsWith("synced from LRCLIB in "))

        http.calls.clear()
        http.lrclibGet = HttpAnswer(404)
        http.ytNext = HttpAnswer(200, javaClass.classLoader!!.getResource("lyrics/ytm_next_no_lyrics.json")!!.readText())
        val other = song.copy(videoId = "kJQP7kiw5Fk")
        assertEquals(LyricsResult.NotFound, service.load(other))
        val asked = http.calls.size
        assertEquals(LyricsResult.NotFound, service.load(other))
        assertEquals("a remembered miss asks nobody", asked, http.calls.size)
        service.load(other, force = true)
        assertTrue("Try again asks again", http.calls.size > asked)
    }

    @Test
    fun `without a connection nothing is asked, and failures are not remembered`() = runBlocking {
        val service = service()
        online = false
        assertEquals(LyricsResult.NoConnection, service.load(song))
        assertTrue(http.calls.isEmpty())
        online = true
        http.lrclibGet = HttpAnswer(503)
        http.ytNext = HttpAnswer(500)
        assertEquals(LyricsResult.Failed(), service.load(song))
        http.lrclibGet = HttpAnswer(200, syncedRecord)
        assertTrue(service.load(song) is LyricsResult.Found)
    }

    @Test
    fun `a finished download keeps its lyrics, from the phone's copy when there is one`() = runBlocking {
        val cache = cache()
        val service = service(cache)
        cache.write(id, synced)
        service.forDownload(song)
        assertTrue(http.calls.isEmpty())
        assertTrue(cache.isKept(id))
        service.dropDownload(id)
        assertFalse(cache.isKept(id))

        http.lrclibGet = HttpAnswer(200, syncedRecord)
        val other = song.copy(videoId = "kJQP7kiw5Fk")
        service.forDownload(other)
        assertEquals(1, http.calls.size)
        assertTrue(cache.isKept("kJQP7kiw5Fk"))
    }

    // ---- The sheet's state ----

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() = scope.cancel()

    private fun controller(service: LyricsService) = LyricsController(scope) { service }

    private fun settled(c: LyricsController) = runBlocking { withTimeout(5_000) { c.state.first { it.status != LyricsStatus.LOADING } } }

    @Test
    fun `the sheet shows the song's lyrics and hands the page their times`() {
        http.lrclibGet = HttpAnswer(200, syncedRecord)
        val c = controller(service())
        assertEquals(null, c.pageTimes.value)
        c.open(song, LyricsPlayer.WEB)
        val state = settled(c)
        assertEquals(LyricsStatus.FOUND, state.status)
        assertEquals(PageLyricTimes(id, "[6540]"), runBlocking { withTimeout(5_000) { c.pageTimes.first { it != null } } })
        c.onLine(id, 0)
        assertEquals(0, c.line.value)
        c.onLine("kJQP7kiw5Fk", 0)
        c.onLine(id, 5)
        assertEquals("another song's line, or one out of range, is not shown", -1, c.line.value)
        c.close()
        runBlocking { withTimeout(5_000) { c.pageTimes.first { it == null } } }
        assertFalse(runBlocking { withTimeout(5_000) { c.open.first { !it } } })
    }

    @Test
    fun `downloads compute their line themselves and the page gets no times`() {
        http.lrclibGet = HttpAnswer(200, syncedRecord)
        val c = controller(service())
        c.open(song, LyricsPlayer.OFFLINE)
        assertEquals(LyricsStatus.FOUND, settled(c).status)
        assertEquals(null, c.pageTimes.value)
    }

    @Test
    fun `the next song is looked up while open, but not while the app is hidden`() {
        http.lrclibGet = HttpAnswer(200, syncedRecord)
        val c = controller(service())
        c.open(song, LyricsPlayer.WEB)
        settled(c)
        val next = song.copy(videoId = "kJQP7kiw5Fk", title = "Another")
        c.onVisible(false)
        c.onSong(next, LyricsPlayer.WEB)
        assertEquals(id, c.state.value.videoId)
        assertEquals(1, http.calls.size)
        c.onVisible(true)
        assertEquals("kJQP7kiw5Fk", settled(c).videoId)
        assertEquals(2, http.calls.size)
    }

    @Test
    fun `nothing is looked up while the sheet is closed, and the page's details are used`() {
        val c = controller(service())
        c.onSong(song, LyricsPlayer.WEB)
        assertTrue(http.calls.isEmpty())
        c.onHint("""{"videoId":"$id","title":"Despacito","artist":"Luis Fonsi & Daddy Yankee","dur":229,"lyricsId":"MPLYt_78js9pEDBUZ-1","hasLyrics":true}""")
        http.lrclibGet = HttpAnswer(200, syncedRecord)
        c.open(song, LyricsPlayer.WEB)
        settled(c)
        assertEquals("Luis Fonsi & Daddy Yankee", c.state.value.artist)
        assertTrue(http.calls.first().url.contains("Daddy%20Yankee"))
    }
}

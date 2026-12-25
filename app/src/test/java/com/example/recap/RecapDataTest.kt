package com.example.recap

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.PlayEventEntity
import com.example.data.StreamShieldDatabase
import com.example.data.VideoEntity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random

/**
 * Music Recap on the database: the range query, the controller's reading (songs without a
 * library row, more songs than one query takes), the card and the picker, and the test plays.
 * (Short test names: Robolectric's database files on Windows.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecapDataTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: StreamShieldDatabase
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val zone = ZoneId.of("America/Los_Angeles")
    private var now = at("2026-12-03T12:00")
    private var stored = ""
    private val banners = ArrayList<String>()

    private fun at(time: String): Long = LocalDateTime.parse(time).atZone(zone).toInstant().toEpochMilli()

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java).allowMainThreadQueries().build()
        RecapTestSeed.pretendCardDate(null)
    }

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
    }

    /** On [scope]; [main] runs [RecapController.playsChanged]'s work (here at once, on the caller's thread). */
    private fun controller(
        scope: CoroutineScope = this.scope,
        main: CoroutineDispatcher = Dispatchers.Unconfined,
        dismissed: suspend () -> String = { stored }
    ) = RecapController(
        context = context,
        offline = db.offlineDao(),
        library = db.libraryDao(),
        scope = scope,
        dismissed = dismissed,
        saveDismissed = { stored = it },
        showBanner = { banners += it },
        main = main,
        clock = { now },
        zone = { zone }
    )

    private fun play(id: String, at: Long, sec: Int, music: Boolean = true, flags: Int = 0) =
        PlayEventEntity(videoId = id, startedAt = at, listenedSec = sec, durationSec = 240, completed = false, isMusic = music, flags = flags)

    private fun video(id: String, title: String = "Song $id", channel: String = "Artist") =
        VideoEntity(id, title, "UC$channel", channel, 240, 0L, true, 0L)

    @Test
    fun `dao range`() = runBlocking {
        val dao = db.offlineDao()
        val (from, to) = RecapPeriod.month(2026, 11).range(zone)
        dao.insertPlay(play("before", from - 1, 100))
        dao.insertPlay(play("first", from, 100))
        dao.insertPlay(play("last", to - 1, 100, flags = 2))
        dao.insertPlay(play("after", to, 100))
        dao.insertPlay(play("video", from + 1000, 100, music = false))
        val rows = dao.musicPlaysBetween(from, to)
        assertEquals(setOf("first", "last"), rows.map { it.videoId }.toSet())
        assertEquals(2, rows.first { it.videoId == "last" }.flags)
        assertEquals(100, rows.first { it.videoId == "first" }.listenedSec)
        assertEquals(from - 1, dao.firstMusicPlayAt())
        dao.clearPlays()
        assertNull(dao.firstMusicPlayAt())
    }

    @Test
    fun `reads many songs`() = runBlocking {
        val dao = db.offlineDao()
        val t = at("2026-11-10T12:00")
        // 1200 songs (more than one query takes), one of them without a library row.
        val ids = (0 until 1200).map { "s${it.toString().padStart(5, '0')}" }
        db.libraryDao().upsertVideos(ids.drop(1).map { video(it) })
        ids.forEachIndexed { i, id -> dao.insertPlay(play(id, t + i, if (i == 0) 600 else 40)) }
        val recap = controller().read(RecapPeriod.month(2026, 11), zone)
        assertEquals(1200, recap.plays)
        assertEquals(1200, recap.songs)
        assertEquals(600L + 1199 * 40, recap.seconds)
        // The song without a row is not listed (it has the most seconds).
        assertFalse(recap.topSongs.any { it.videoId == ids[0] })
        assertEquals(5, recap.topSongs.size)
        assertEquals(1, recap.artists)
        assertEquals(1199 * 40L, recap.topArtists.single().seconds)
    }

    private suspend fun seedNovember(plays: Int = 12) {
        db.libraryDao().upsertVideos(listOf(video("a"), video("b", channel = "Other")))
        repeat(plays) { db.offlineDao().insertPlay(play(if (it % 3 == 0) "b" else "a", at("2026-11-0${1 + it % 9}T20:00") + it, 200)) }
    }

    @Test
    fun `card shows`() = runBlocking {
        seedNovember()
        val c = controller()
        c.checkCard()
        val card = withTimeout(5000) { c.card.first { it != null } }!!
        assertEquals(RecapPeriod.month(2026, 11), card.period)
        assertEquals("Your November Recap is here", card.title)
        assertEquals("40 minutes and 2 songs on this phone", card.detail)
        // Opening it from the card counts as done: stored, and gone.
        c.open(card.period)
        assertNull(c.card.value)
        withTimeout(5000) { while (stored.isEmpty()) kotlinx.coroutines.delay(10) }
        assertEquals("2026-11", stored)
        val shown = withTimeout(5000) { c.screen.first { it?.recap != null } }!!
        assertEquals(RecapPeriod.month(2026, 11), shown.period)
        assertEquals(12, shown.recap!!.plays)
        // Looked at again: stays away.
        val again = controller()
        again.checkCard()
        assertNull(again.card.value)
    }

    @Test
    fun `card waits`() = runBlocking {
        // Too little in November: 9 plays, 9 minutes.
        db.libraryDao().upsertVideos(listOf(video("a")))
        repeat(9) { db.offlineDao().insertPlay(play("a", at("2026-11-05T10:00") + it, 60)) }
        val c = controller()
        c.checkCard()
        kotlinx.coroutines.delay(300)
        assertNull(c.card.value)
        // After the month's first week: no card, no reading.
        now = at("2026-12-08T09:00")
        val late = controller()
        late.checkCard()
        assertNull(late.card.value)
        // Dismissed: no card.
        db.offlineDao().clearPlays()
        seedNovember()
        now = at("2026-12-02T09:00")
        val d = controller()
        d.checkCard()
        withTimeout(5000) { d.card.first { it != null } }
        d.dismissCard()
        assertNull(d.card.value)
        withTimeout(5000) { while (stored.isEmpty()) kotlinx.coroutines.delay(10) }
        assertEquals("2026-11", stored)
    }

    @Test
    fun `picker steps`() = runBlocking {
        db.libraryDao().upsertVideos(listOf(video("a")))
        db.offlineDao().insertPlay(play("a", at("2026-10-15T10:00"), 300))
        now = at("2026-12-20T12:00")
        val c = controller()
        c.open()
        var s = withTimeout(5000) { c.screen.first { it?.recap != null } }!!
        assertEquals(RecapPeriod.month(2026, 12), s.period)
        assertEquals(RecapPeriod.month(2026, 10), s.first)
        assertTrue(s.canGoBack)
        assertFalse(s.canGoForward)
        assertFalse(s.recap!!.enough)
        c.step(-1)
        c.step(-1)
        s = withTimeout(5000) { c.screen.first { it?.recap != null && it.period == RecapPeriod.month(2026, 10) } }!!
        assertFalse(s.canGoBack)
        assertEquals(5, s.recap!!.minutes.toInt())
        // Nothing before October.
        c.step(-1)
        assertEquals(RecapPeriod.month(2026, 10), c.screen.value!!.period)
        // Years: this one, and back to its latest month.
        c.showYears(true)
        s = withTimeout(5000) { c.screen.first { it?.recap != null && it.period.isYear } }!!
        assertEquals(RecapPeriod.year(2026), s.period)
        assertFalse(s.canGoBack)
        assertFalse(s.canGoForward)
        c.showYears(false)
        assertEquals(RecapPeriod.month(2026, 12), c.screen.value!!.period)
        c.close()
        assertNull(c.screen.value)
    }

    @Test
    fun `test plays`() = runBlocking {
        val store = File(context.noBackupFilesDir, "recap_test_plays_test.txt").apply { delete() }
        val done = RecapTestSeed.seed(db, store, count = 300, days = 40, now = now, random = Random(7))
        assertTrue(done, done.contains("added 300 plays over 40 days (0 songs from the library, 24 made up)"))
        val plays = db.offlineDao().musicPlaysBetween(0, Long.MAX_VALUE)
        assertEquals(300, plays.size)
        assertTrue(plays.all { it.startedAt in (now - 40L * 86_400_000)..now })
        assertTrue(plays.all { it.videoId.startsWith(RecapTestSeed.MADE_UP_PREFIX) })
        assertNotNull(db.libraryDao().getVideo("rcpTest0003"))
        // Some count, some are skips or interrupted.
        assertTrue(plays.count { MusicRecapRule.counts(it) } in 200..290)
        val recap = controller().read(RecapPeriod.month(2026, 11), zone)
        assertEquals(5, recap.topSongs.size)
        // "Test Artist 3" and its Topic channel are one artist.
        assertTrue(recap.topArtists.count { it.name == "Test Artist 3" } <= 1)
        // A real play stays when the test plays go.
        db.offlineDao().insertPlay(play("real", now - 1000, 100))
        RecapTestSeed.clear(db, store)
        val left = db.offlineDao().musicPlaysBetween(0, Long.MAX_VALUE)
        assertEquals(listOf("real"), left.map { it.videoId })
        assertNull(db.libraryDao().getVideo("rcpTest0003"))
        assertFalse(store.exists())
    }

    @Test
    fun `test plays use the library`() = runBlocking {
        val store = File(context.noBackupFilesDir, "recap_test_plays_lib.txt").apply { delete() }
        db.libraryDao().upsertVideos((1..10).map { video("lib$it", channel = "Band $it") })
        val done = RecapTestSeed.seed(db, store, count = 50, days = 10, now = now, random = Random(3))
        assertTrue(done, done.contains("(10 songs from the library, 0 made up)"))
        val plays = db.offlineDao().musicPlaysBetween(0, Long.MAX_VALUE)
        assertEquals(50, plays.size)
        assertTrue(plays.all { it.videoId.startsWith("lib") })
        RecapTestSeed.clear(db, store)
        assertTrue(db.offlineDao().musicPlaysBetween(0, Long.MAX_VALUE).isEmpty())
        // The library's songs stay.
        assertNotNull(db.libraryDao().getVideo("lib1"))
    }

    /** The controller's main thread, run step by step: the tests choose what runs first. */
    private class StepDispatcher : CoroutineDispatcher() {
        private val tasks = LinkedBlockingQueue<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            tasks.add(block)
        }

        /** The next task (waits for one coming back from the IO threads). */
        fun next(): Runnable = tasks.poll(5, TimeUnit.SECONDS) ?: error("nothing to run")

        /** Runs everything, including what comes back from the IO threads meanwhile. */
        fun drain() {
            while (true) (tasks.poll(300, TimeUnit.MILLISECONDS) ?: return).run()
        }
    }

    @Test
    fun `clear during check`() = runBlocking {
        // The history is cleared (on an IO thread) while the card's reading is under way: the
        // card never shows the old numbers, whichever of the two the main thread runs first.
        for (clearFirst in listOf(false, true)) {
            db.offlineDao().clearPlays()
            seedNovember()
            val main = StepDispatcher()
            val mainScope = CoroutineScope(SupervisorJob() + main)
            val c = controller(scope = mainScope, main = main)
            c.checkCard()
            main.next().run()
            // The reading is done; its answer waits for the main thread.
            val answer = main.next()
            db.offlineDao().clearPlays()
            c.playsChanged()
            if (clearFirst) {
                main.next().run()
                answer.run()
            } else {
                answer.run()
            }
            main.drain()
            assertNull("clear first: $clearFirst", c.card.value)
            mainScope.cancel()
        }
    }

    @Test
    fun `clear rereads`() = runBlocking {
        seedNovember()
        val c = controller()
        c.open(RecapPeriod.month(2026, 11))
        assertEquals(12, withTimeout(5000) { c.screen.first { it?.recap != null } }!!.recap!!.plays)
        db.offlineDao().clearPlays()
        c.playsChanged()
        val s = withTimeout(5000) { c.screen.first { it?.recap?.plays == 0 } }!!
        assertFalse(s.recap!!.enough)
        assertEquals(RecapPeriod.month(2026, 11), s.period)
    }

    @Test
    fun `january cards`() = runBlocking {
        db.libraryDao().upsertVideos(listOf(video("a")))
        repeat(12) { db.offlineDao().insertPlay(play("a", at("2026-12-1${it % 9}T20:00") + it, 200)) }
        now = at("2027-01-03T12:00")
        val c = controller()
        c.checkCard()
        var card = withTimeout(5000) { c.card.first { it != null } }!!
        assertEquals(RecapPeriod.year(2026), card.period)
        assertEquals("Your 2026 Recap is here", card.title)
        // The icon opens the year while its card shows, which counts as opening the card.
        c.open()
        assertEquals(RecapPeriod.year(2026), c.screen.value!!.period)
        assertNull(c.card.value)
        withTimeout(5000) { while (stored != "2026") delay(10) }
        c.close()
        // The next look offers December's own card.
        c.checkCard()
        card = withTimeout(5000) { c.card.first { it != null } }!!
        assertEquals(RecapPeriod.month(2026, 12), card.period)
        assertEquals("Your December Recap is here", card.title)
        c.dismissCard()
        withTimeout(5000) { while (stored != "2026-12") delay(10) }
        // Then none, also after a restart.
        val again = controller()
        again.checkCard()
        delay(300)
        assertNull(again.card.value)
    }

    @Test
    fun `icon opens`() = runBlocking {
        // A new listener on 3 December: no card; the icon opens December so far, not November.
        db.libraryDao().upsertVideos(listOf(video("a")))
        db.offlineDao().insertPlay(play("a", at("2026-12-02T10:00"), 200))
        val c = controller()
        c.checkCard()
        delay(300)
        assertNull(c.card.value)
        c.open()
        var s = withTimeout(5000) { c.screen.first { it?.recap != null } }!!
        assertEquals(RecapPeriod.month(2026, 12), s.period)
        assertEquals(RecapPeriod.month(2026, 12), s.first)
        assertFalse(s.canGoBack)
        c.close()
        // November's card dismissed earlier: also this month.
        seedNovember()
        stored = "2026-11"
        val d = controller()
        d.checkCard()
        delay(300)
        assertNull(d.card.value)
        d.open()
        s = withTimeout(5000) { d.screen.first { it?.recap != null } }!!
        assertEquals(RecapPeriod.month(2026, 12), s.period)
        assertTrue(s.canGoBack)
    }

    @Test
    fun `slow settings`() = runBlocking {
        // A card dismissed before the app started again: the look waits for the stored value.
        seedNovember()
        val loaded = CompletableDeferred<Unit>()
        stored = "2026-11"
        val c = controller(dismissed = { loaded.await(); stored })
        c.checkCard()
        delay(300)
        assertNull(c.card.value)
        loaded.complete(Unit)
        delay(500)
        assertNull(c.card.value)
        // Not dismissed: it shows once the settings are read.
        stored = ""
        val d = controller(dismissed = { loaded.await(); stored })
        d.checkCard()
        withTimeout(5000) { d.card.first { it != null } }
        Unit
    }

    @Test
    fun `card goes on day 8`() = runBlocking {
        seedNovember()
        val c = controller()
        c.checkCard()
        withTimeout(5000) { c.card.first { it != null } }
        // The app comes back on the 8th: the card goes.
        now = at("2026-12-08T09:00")
        c.checkCard()
        assertNull(c.card.value)
    }
}

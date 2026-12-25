package com.example.data

import android.app.NotificationManager
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/**
 * New upload alerts (step 4): the rule (silent first look, dedupe, caps), one check with a fake
 * feed and Android's notifications, the hourly job and the test trigger's preparation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UploadAlertsTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val hour = 60 * 60_000L
    private var clock = 1_000_000_000_000L
    private lateinit var db: StreamShieldDatabase
    private lateinit var library: LibraryRepository
    private val chan = "UCaaaaaaaaaaaaaaaaaaaaaa"
    private val other = "UCbbbbbbbbbbbbbbbbbbbbbb"

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        db = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java).allowMainThreadQueries().build()
        library = LibraryRepository(db.libraryDao()) { clock }
    }

    @After
    fun tearDown() = db.close()

    private fun upload(id: String, at: Long, short: Boolean = false, channel: String = chan, name: String = "Chan") =
        FeedItemEntity(id.padEnd(11, '0'), channel, name, "Title $id", at, 0, isShort = short)

    // ---- the rule ------------------------------------------------------------------------------

    @Test
    fun `a channel without a baseline is only recorded`() {
        val d = UploadAlertRule.select(listOf(upload("a", clock - hour), upload("b", clock - 2 * hour)), null, clock, emptySet(), emptySet())
        assertTrue(d.alerts.isEmpty())
        assertEquals(clock - hour, d.baseline)
        // An empty feed starts from now.
        assertEquals(clock, UploadAlertRule.select(emptyList(), null, clock, emptySet(), emptySet()).baseline)
    }

    @Test
    fun `new uploads after the baseline are announced, oldest first, except Shorts, old, sent or watched ones`() {
        val baseline = clock - 10 * hour
        val entries = listOf(
            upload("new2", clock - 1 * hour),
            upload("short", clock - 2 * hour, short = true),
            upload("new1", clock - 3 * hour),
            upload("sent", clock - 4 * hour),
            upload("watched", clock - 5 * hour),
            upload("before", clock - 11 * hour)
        )
        val d = UploadAlertRule.select(entries, baseline, clock, watched = setOf("watched".padEnd(11, '0')), notified = setOf("sent".padEnd(11, '0')))
        assertEquals(listOf("new1", "new2").map { it.padEnd(11, '0') }, d.alerts.map { it.videoId })
        assertEquals(clock - 1 * hour, d.baseline)
    }

    @Test
    fun `nothing older than 48 hours is announced after a long time offline`() {
        val d = UploadAlertRule.select(
            listOf(upload("recent", clock - 47 * hour), upload("old", clock - 49 * hour)), clock - 100 * hour, clock, emptySet(), emptySet()
        )
        assertEquals(listOf("recent".padEnd(11, '0')), d.alerts.map { it.videoId })
    }

    @Test
    fun `the baseline never goes back`() {
        val d = UploadAlertRule.select(listOf(upload("a", clock - 5 * hour)), clock - hour, clock, emptySet(), emptySet())
        assertTrue(d.alerts.isEmpty())
        assertEquals(clock - hour, d.baseline)
    }

    @Test
    fun `more than three alerts become one summary`() {
        val four = (1..4).map { upload("v$it", clock - it * hour, channel = if (it % 2 == 0) chan else other) }
        assertTrue(UploadAlertRule.summarize(four))
        assertFalse(UploadAlertRule.summarize(four.take(3)))
        assertEquals("4 new videos from 2 channels", UploadAlertRule.summaryTitle(four))
        assertEquals("2 new videos from Chan", UploadAlertRule.summaryTitle(four.filter { it.channelId == chan }))
    }

    // ---- one check -------------------------------------------------------------------------

    private class Feeds(val byChannel: MutableMap<String, FeedResult>) : FeedSource {
        val asked = ArrayList<String>()
        override suspend fun channel(channelId: String) = (byChannel[channelId] ?: FeedResult.Transient).also { asked += channelId }
        override suspend fun uploads(channelId: String): FeedResult = error("alerts read the channel feed only")
        override suspend fun live(channelId: String): FeedResult = error("alerts read the channel feed only")
    }

    private fun ok(channel: String, name: String, vararg items: FeedItemEntity) =
        FeedResult.Ok(ChannelFeed(channel, name, items.toList()))

    private var prefs = ShieldPreferencesState(uploadAlertsEnabled = true, starredChannels = setOf("UCaaaaaaaaaaaaaaaaaaaaaa"))
    private var allowed = true

    private fun check(feeds: FeedSource, sent: MutableList<List<FeedItemEntity>>? = null) = UploadAlertCheck(
        context, library, { prefs }, feeds,
        notificationsAllowed = { allowed },
        notify = { alerts -> if (sent != null) sent += alerts else UploadNotifications.post(context, alerts) },
        now = { clock }
    )

    private fun notifications() = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications

    @Test
    fun `the first check is silent, later uploads are announced once`() = runBlocking {
        library.subscribe(chan, "Chan")
        val feeds = Feeds(mutableMapOf(chan to ok(chan, "Chan", upload("old", clock - 2 * hour))))
        val first = check(feeds).run()
        assertEquals(1, first.channels)
        assertEquals(0, first.sent)
        assertTrue(notifications().isEmpty())

        clock += hour
        feeds.byChannel[chan] = ok(chan, "Chan", upload("new", clock - 10 * 60_000L), upload("old", clock - 3 * hour))
        assertEquals(1, check(feeds).run().sent)
        val posted = notifications().single()
        assertEquals("Chan", posted.extras.getCharSequence("android.title").toString())
        assertEquals("Title new", posted.extras.getCharSequence("android.text").toString())
        assertEquals(UploadNotifications.CHANNEL_ID, posted.channelId)
        // The "New uploads" channel was made for it.
        assertEquals("New uploads", context.getSystemService(NotificationManager::class.java).getNotificationChannel(UploadNotifications.CHANNEL_ID).name)

        // Again (the same feed, or the baseline lost): not announced twice.
        clock += hour
        assertEquals(0, check(feeds).run().sent)
        db.libraryDao().clearBaselines()
        check(feeds).run()   // silent again
        // A baseline put back before the new upload: it was sent already, so not again.
        db.libraryDao().upsertBaselines(listOf(UploadBaselineEntity(chan, clock - 4 * hour)))
        assertEquals(0, check(feeds).run().sent)
        assertEquals(1, notifications().size)
        assertEquals(UploadAlertStatus(clock, channels = 1, sent = 0, failed = 0), UploadAlertStatus.read(context))
    }

    @Test
    fun `watched videos, Shorts and channels that are not starred, subscribed or still on YouTube are left out`() = runBlocking {
        library.subscribe(chan, "Chan")
        library.subscribe(other, "Other")
        val gone = "UCcccccccccccccccccccccc"
        library.subscribe(gone, "Gone")
        library.setChannelHealth(gone, GoneRule.Health(gone = true))
        prefs = prefs.copy(starredChannels = setOf(chan, gone, "UCdddddddddddddddddddddd"))
        library.saveAlertBaselines(mapOf(chan to clock - 5 * hour, gone to clock - 5 * hour))
        library.recordProgress("watched".padEnd(11, '0'), 30, 600, false, newSession = true)
        val feeds = Feeds(
            mutableMapOf(
                chan to ok(chan, "Chan", upload("watched", clock - hour), upload("short", clock - hour, short = true), upload("fresh", clock - hour)),
                other to ok(other, "Other", upload("unstarred", clock - hour, channel = other))
            )
        )
        val sent = ArrayList<List<FeedItemEntity>>()
        val status = check(feeds, sent).run()
        assertEquals(listOf(chan), feeds.asked)
        assertEquals(listOf("fresh".padEnd(11, '0')), sent.single().map { it.videoId })
        assertEquals(1, status.channels)
    }

    @Test
    fun `alerts turned on start silently, also over baselines a backup brought back`() = runBlocking {
        library.subscribe(chan, "Chan")
        // Android restored the library from the old phone: its baseline is 30 hours old.
        library.saveAlertBaselines(mapOf(chan to clock - 30 * hour))
        val feeds = Feeds(mutableMapOf(chan to ok(chan, "Chan", upload("a", clock - 2 * hour), upload("b", clock - 20 * hour))))
        val sent = ArrayList<List<FeedItemEntity>>()
        val repo = UserPreferencesRepository(context)
        repo.setStarred(chan, true)
        UploadAlertSwitch.set(library, repo, enabled = true)
        val check = UploadAlertCheck(
            context, library, { repo.preferencesFlow.first() }, feeds,
            notificationsAllowed = { true }, notify = { sent += it }, now = { clock }
        )
        assertEquals(0, check.run().sent)
        assertTrue(sent.isEmpty())
        assertEquals(mapOf(chan to clock - 2 * hour), library.alertBaselines())
        // Off forgets them too.
        UploadAlertSwitch.set(library, repo, enabled = false)
        assertTrue(library.alertBaselines().isEmpty())
        assertEquals("off", check.run().skipped)
        repo.setStarred(chan, false)
    }

    @Test
    fun `nothing is fetched while alerts are off, notifications are blocked or nothing is starred`() = runBlocking {
        library.subscribe(chan, "Chan")
        val feeds = Feeds(mutableMapOf(chan to ok(chan, "Chan", upload("a", clock))))
        allowed = false
        assertEquals("blocked", check(feeds).run().skipped)
        allowed = true
        prefs = prefs.copy(uploadAlertsEnabled = false)
        assertEquals("off", check(feeds).run().skipped)
        prefs = prefs.copy(uploadAlertsEnabled = true, starredChannels = emptySet())
        assertEquals("no starred channels", check(feeds).run().skipped)
        assertTrue(feeds.asked.isEmpty())
    }

    @Test
    fun `a feed that does not answer changes nothing for its channel`() = runBlocking {
        library.subscribe(chan, "Chan")
        library.saveAlertBaselines(mapOf(chan to clock - 5 * hour))
        val status = check(Feeds(mutableMapOf(chan to FeedResult.NotFound))).run()
        assertEquals(1, status.failed)
        assertEquals(clock - 5 * hour, library.alertBaselines()[chan])
    }

    @Test
    fun `more than three new uploads in one check post one summary`() = runBlocking {
        library.subscribe(chan, "Chan")
        library.saveAlertBaselines(mapOf(chan to clock - 10 * hour))
        val items = (1..5).map { upload("v$it", clock - it * hour) }.toTypedArray()
        assertEquals(5, check(Feeds(mutableMapOf(chan to ok(chan, "Chan", *items)))).run().sent)
        val posted = notifications().single()
        assertEquals("5 new videos from Chan", posted.extras.getCharSequence("android.title").toString())
        assertEquals(UploadNotifications.ACTION_OPEN_SUBSCRIPTIONS, shadowOf(posted.contentIntent).savedIntent.action)
        // Each was recorded: none comes again.
        assertEquals(5, library.notifiedAmong(items.map { it.videoId }).size)
    }

    @Test
    fun `an alert opens its video in the app`() = runBlocking {
        library.subscribe(chan, "Chan")
        library.saveAlertBaselines(mapOf(chan to clock - 10 * hour))
        check(Feeds(mutableMapOf(chan to ok(chan, "Chan", upload("tapme", clock - hour))))).run()
        val intent = shadowOf(notifications().single().contentIntent).savedIntent
        assertEquals("https://www.youtube.com/watch?v=tapme000000", intent.dataString)
        assertEquals("com.example.MainActivity", intent.component?.className)
    }

    @Test
    fun `alerts sent are forgotten after 30 days, unstarred or unsubscribed channels lose their baseline`() = runBlocking {
        library.subscribe(chan, "Chan")
        library.recordNotified(listOf("old00000000"))
        clock += 31L * 24 * hour
        library.saveAlertBaselines(mapOf(chan to clock - hour))
        check(Feeds(mutableMapOf(chan to ok(chan, "Chan")))).run()
        assertTrue(library.notifiedAmong(listOf("old00000000")).isEmpty())
        library.forgetAlertBaseline(chan)
        assertTrue(library.alertBaselines().isEmpty())
        library.saveAlertBaselines(mapOf(chan to clock))
        library.unsubscribe(chan)
        assertTrue(library.alertBaselines().isEmpty())
    }

    @Test
    fun `a refresh shown in the app moves the baselines up to what it brought`() = runBlocking {
        library.subscribe(chan, "Chan")
        library.saveAlertBaselines(mapOf(chan to clock - 10 * hour, other to clock - 10 * hour))
        library.saveChannelFeed(chan, "Chan", listOf(upload("seen", clock - hour)))
        library.advanceAlertBaselines()
        assertEquals(mapOf(chan to clock - hour, other to clock - 10 * hour), library.alertBaselines())
    }

    // ---- the job ---------------------------------------------------------------------------

    private fun infos(name: String): List<WorkInfo> = WorkManager.getInstance(context).getWorkInfosForUniqueWork(name).get()

    @Test
    fun `an hourly job with a network and leeway while alerts can work, none otherwise`() {
        UploadAlertWorker.schedule(context, true)
        val job = infos(UploadAlertWorker.WORK_NAME).single()
        assertEquals(NetworkType.CONNECTED, job.constraints.requiredNetworkType)
        assertEquals(TimeUnit.HOURS.toMillis(1), job.periodicityInfo?.repeatIntervalMillis)
        assertEquals(TimeUnit.MINUTES.toMillis(15), job.periodicityInfo?.flexIntervalMillis)
        UploadAlertWorker.schedule(context, true)
        assertEquals(job.id, infos(UploadAlertWorker.WORK_NAME).single { !it.state.isFinished }.id)
        UploadAlertWorker.schedule(context, false)
        assertTrue(infos(UploadAlertWorker.WORK_NAME).all { it.state == WorkInfo.State.CANCELLED })
    }

    @Test
    fun `the worker runs one check and always succeeds`() = runBlocking {
        library.subscribe(chan, "Chan")
        library.saveAlertBaselines(mapOf(chan to clock - 10 * hour))
        val sent = ArrayList<List<FeedItemEntity>>()
        val checkNow = check(Feeds(mutableMapOf(chan to ok(chan, "Chan", upload("w", clock - hour)))), sent)
        val worker = TestListenableWorkerBuilder<UploadAlertWorker>(context)
            .setWorkerFactory(object : WorkerFactory() {
                override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters) =
                    UploadAlertWorker(appContext, workerParameters, checkNow)
            })
            .build()
        assertEquals(ListenableWorker.Result.success(), worker.doWork())
        assertEquals(1, sent.single().size)
    }

    @Test
    fun `turning alerts on runs the silent first check soon, with a network`() {
        UploadAlertWorker.runSoon(context)
        val job = infos(UploadAlertWorker.NOW_WORK_NAME).single()
        assertEquals(NetworkType.CONNECTED, job.constraints.requiredNetworkType)
        // The test trigger's check runs now, network or not.
        UploadAlertWorker.runSoon(context, needNetwork = false)
        assertEquals(NetworkType.NOT_REQUIRED, infos(UploadAlertWorker.NOW_WORK_NAME).single { !it.state.isFinished }.constraints.requiredNetworkType)
    }

    @Test
    fun `the test trigger sets the starred channels' baselines back and can forget what was sent`() = runBlocking {
        library.subscribe(chan, "Chan")
        library.subscribe(other, "Other")
        library.recordNotified(listOf("sent0000000"))
        UploadAlertWorker.prepareTest(library, starred = setOf(chan), rewindHours = 24, forget = false, now = clock)
        assertEquals(mapOf(chan to clock - 24 * hour), library.alertBaselines())
        assertEquals(1, library.notifiedAmong(listOf("sent0000000")).size)
        UploadAlertWorker.prepareTest(library, starred = setOf(chan), rewindHours = 0, forget = true, now = clock)
        assertTrue(library.notifiedAmong(listOf("sent0000000")).isEmpty())
        assertEquals(mapOf(chan to clock - 24 * hour), library.alertBaselines())
    }
}

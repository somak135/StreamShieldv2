package com.example.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.TimeUnit

/**
 * New upload alerts for starred channels (Settings → Subscriptions → New upload alerts; off by
 * default, the owner's decisions of 25 Dec 2026: starred channels only, about hourly, per device).
 * YouTube's push (WebSub) needs a public server, which the app must not have, so a background
 * check reads each starred channel's own feed ([UploadAlertCheck]); this rule picks what to
 * announce from what it read:
 * - a channel with no baseline yet (newly starred, alerts just turned on, a new install or a
 *   restored backup) is only recorded: alerts start from its newest upload then;
 * - after that, an upload newer than the baseline is announced unless it is a Short, older than
 *   [MAX_AGE_MS] (after a long time offline), already announced (kept [NOTIFIED_KEEP_MS]) or
 *   already watched (opened here or, through sync, elsewhere); oldest first;
 * - the baseline moves up to the newest upload seen. A feed that did not answer changes nothing.
 * More than [SUMMARY_OVER] alerts from one check become one summary notification.
 */
object UploadAlertRule {
    const val MAX_AGE_MS = 48 * 60 * 60_000L
    const val SUMMARY_OVER = 3
    const val NOTIFIED_KEEP_MS = 30L * 24 * 60 * 60_000L

    /** What one channel's check decided: the uploads to announce and the channel's new baseline. */
    data class Decision(val alerts: List<FeedItemEntity>, val baseline: Long)

    fun select(
        entries: List<FeedItemEntity>,
        baseline: Long?,
        now: Long,
        watched: Set<String>,
        notified: Set<String>
    ): Decision {
        val newest = entries.maxOfOrNull { it.publishedAt }
        if (baseline == null) return Decision(emptyList(), newest ?: now)
        val alerts = entries
            .filter { e ->
                !e.isShort && e.publishedAt > baseline && now - e.publishedAt <= MAX_AGE_MS &&
                    e.videoId !in notified && e.videoId !in watched
            }
            .distinctBy { it.videoId }
            .sortedBy { it.publishedAt }
        return Decision(alerts, maxOf(baseline, newest ?: baseline))
    }

    /** One notification per upload, or a summary when there are more than [SUMMARY_OVER]. */
    fun summarize(alerts: List<FeedItemEntity>): Boolean = alerts.size > SUMMARY_OVER

    /**
     * One upload's notification, in YouTube's words: "Kurzgesagt uploaded: The Last Star" (the
     * owner's choice, 25 Dec 2026), one line that is the notification's title.
     */
    fun alertLine(alert: FeedItemEntity): String {
        val who = alert.channelName.trim().ifBlank { "A channel" }
        val what = alert.title.trim()
        return if (what.isEmpty()) "$who uploaded a video" else "$who uploaded: $what"
    }

    /** The summary's title: "5 new videos from 3 channels". */
    fun summaryTitle(alerts: List<FeedItemEntity>): String {
        val channels = alerts.map { it.channelId }.distinct().size
        val videos = if (alerts.size == 1) "1 new video" else "${alerts.size} new videos"
        return if (channels == 1) "$videos from ${alerts.first().channelName.ifBlank { "a channel" }}"
        else "$videos from $channels channels"
    }
}

/**
 * The switch (Settings → Subscriptions → New upload alerts), once Android allows notifications.
 * Either way the baselines are forgotten first, so the first check after turning alerts on is
 * silent, also over baselines that Android's backup or a device transfer brought back with the
 * library (they could announce two days of uploads at once). The setting itself never comes back
 * on from a backup ([UserPreferencesRepository.setUploadAlerts]).
 */
object UploadAlertSwitch {
    suspend fun set(library: LibraryRepository, preferences: UserPreferencesRepository, enabled: Boolean) {
        library.forgetAlertBaselines()
        preferences.setUploadAlerts(enabled)
    }
}

/** What the last check did (Settings → Diagnostics), kept in its own small preferences file. */
data class UploadAlertStatus(
    val lastCheckAt: Long = 0L,
    val channels: Int = 0,
    val sent: Int = 0,
    val failed: Int = 0,
    /** Why the last check did nothing: "off", "blocked", "no starred channels"; "" when it ran. */
    val skipped: String = "",
    /** Channels read from their Videos playlist page because their feed did not answer ([FeedFallbackRule]). */
    val fromPages: Int = 0
) {
    companion object {
        private const val PREFS = "upload_alerts"

        fun read(context: Context): UploadAlertStatus {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return UploadAlertStatus(
                p.getLong("at", 0L), p.getInt("channels", 0), p.getInt("sent", 0), p.getInt("failed", 0), p.getString("skipped", "").orEmpty(),
                p.getInt("pages", 0)
            )
        }

        fun write(context: Context, s: UploadAlertStatus) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putLong("at", s.lastCheckAt).putInt("channels", s.channels).putInt("sent", s.sent)
                .putInt("failed", s.failed).putString("skipped", s.skipped).putInt("pages", s.fromPages).apply()
        }
    }
}

/**
 * One check: each starred channel that is a subscription and not gone, its own feed only (one
 * request; Shorts are known by their /shorts/ link), at most [CONCURRENCY] at a time, asked once
 * with an 8 s limit. Does nothing (and fetches nothing) while alerts are off, notifications are
 * blocked or no channel is starred. Runs one at a time ([lock]).
 *
 * While YouTube's feeds are down ([pages]): the starred channels whose feed did not answer (not a
 * 404) are read from their Videos playlist page instead, at most every [FeedFallbackRule.AUTO_GAP_MS]
 * and [FeedFallbackRule.MAX_CHANNELS] channels ([fallbackStore] keeps when). A page gives each
 * upload's time only in words ("2 hours ago"), so an upload counts from the earliest time the
 * words allow ([RelativeTime.earliest]): one the baseline already covers is never taken for new
 * (an upload just after it may be missed instead). Every upload a page lists is decided once:
 * announced or not, it is recorded with the alerts sent, and a later reading never announces it.
 */
class UploadAlertCheck(
    private val context: Context,
    private val library: LibraryRepository,
    private val preferences: suspend () -> ShieldPreferencesState,
    private val feeds: FeedSource,
    private val notificationsAllowed: () -> Boolean = { UploadNotifications.allowed(context) },
    private val notify: (List<FeedItemEntity>) -> Unit = { UploadNotifications.post(context, it) },
    private val now: () -> Long = System::currentTimeMillis,
    private val pages: UploadsPageSource? = null,
    private val fallbackStore: FeedFallbackStore = FeedFallbackStore.Memory()
) {
    suspend fun run(): UploadAlertStatus = lock.withLock {
        val prefs = preferences()
        val status = when {
            !prefs.uploadAlertsEnabled -> UploadAlertStatus(now(), skipped = "off")
            !notificationsAllowed() -> UploadAlertStatus(now(), skipped = "blocked")
            else -> check(prefs.starredChannels)
        }
        UploadAlertStatus.write(context, status)
        Log.i(
            "StreamShield",
            if (status.skipped.isNotEmpty()) "Upload alerts: nothing checked (${status.skipped})"
            else "Upload alerts: ${status.channels} channels, ${status.sent} sent, ${status.failed} failed, ${status.fromPages} read from pages"
        )
        status
    }

    private suspend fun check(starred: Set<String>): UploadAlertStatus = coroutineScope {
        val channels = library.allSubscriptions().filter { it.channelId in starred && !it.isGone }
        if (channels.isEmpty()) return@coroutineScope UploadAlertStatus(now(), skipped = "no starred channels")
        val permits = Semaphore(CONCURRENCY)
        val results = channels.map { sub ->
            async { sub to permits.withPermit { feeds.channel(sub.channelId) } }
        }.awaitAll()
        val time = now()
        val baselines = library.alertBaselines()
        val read = results.mapNotNull { (sub, result) -> (result as? FeedResult.Ok)?.feed?.let { sub to it } }
        val fromPages = readPages(results.filter { it.second.failedForNow }.map { it.first }, time, permits)
        val pageIds = fromPages.flatMapTo(HashSet()) { (_, feed) -> feed.items.map { it.videoId } }
        val ids = (read + fromPages).flatMap { (_, feed) -> feed.items.map { it.videoId } }
        val watched = library.watchedAmong(ids)
        val notified = library.notifiedAmong(ids)
        val alerts = ArrayList<FeedItemEntity>()
        val newBaselines = HashMap<String, Long>()
        for ((sub, feed) in read + fromPages) {
            val items = feed.items.map { it.copy(channelName = feed.channelName.ifBlank { sub.name }) }
            val decision = UploadAlertRule.select(items, baselines[sub.channelId], time, watched, notified)
            alerts += decision.alerts
            if (decision.baseline != baselines[sub.channelId]) newBaselines[sub.channelId] = decision.baseline
        }
        alerts.sortBy { it.publishedAt }
        // Turned off while the feeds were read: nothing sent, nothing kept (on again starts silently).
        if (!preferences().uploadAlertsEnabled) return@coroutineScope UploadAlertStatus(time, skipped = "off")
        if (alerts.isNotEmpty()) notify(alerts)
        library.recordNotified(alerts.map { it.videoId })
        // Read from pages: decided once (see the class comment).
        library.recordNotified(pageIds - notified - alerts.mapTo(HashSet()) { it.videoId })
        library.saveAlertBaselines(newBaselines)
        library.pruneNotified(time - UploadAlertRule.NOTIFIED_KEEP_MS)
        UploadAlertStatus(
            time, channels = channels.size, sent = alerts.size,
            failed = results.count { it.second !is FeedResult.Ok } - fromPages.size, fromPages = fromPages.size
        )
    }

    /** The fallback for channels whose feed did not answer: their Videos playlist page, as feed items. */
    private suspend fun readPages(transient: List<SubscriptionEntity>, time: Long, permits: Semaphore): List<Pair<SubscriptionEntity, ChannelFeed>> =
        coroutineScope {
            val source = pages ?: return@coroutineScope emptyList()
            if (transient.isEmpty() || !FeedFallbackRule.autoAllowed(time, fallbackStore.read().alertAt)) return@coroutineScope emptyList()
            val played = library.channelPlaySecondsSince(time - FeedFallbackRule.PLAYED_DAYS * 24L * 60 * 60_000L)
            val picked = FeedFallbackRule.pick(transient, emptySet(), played, emptyMap(), time)
            val answers = picked.map { sub -> async { sub to permits.withPermit { source.videos(sub.channelId) } } }.awaitAll()
            val out = answers.mapNotNull { (sub, answer) ->
                val entries = answer.entries?.takeIf(FeedFallbackRule::understood) ?: return@mapNotNull null
                val name = answer.channelName.ifBlank { sub.name }
                // The Videos playlist has no Shorts; an upcoming stream has no time yet.
                val items = entries.filter { !it.upcoming }.mapNotNull { e ->
                    val at = RelativeTime.earliest(e.age, time) ?: return@mapNotNull null
                    FeedItemEntity(e.videoId, sub.channelId, name, e.title, at, e.views)
                }
                sub to ChannelFeed(sub.channelId, name, items)
            }
            // No page got any answer (no connection): not a try, the next check may read them.
            if (answers.any { it.second.answered }) fallbackStore.saveAlert(time, picked.size, out.size, answers.sumOf { it.second.bytes })
            out
        }

    companion object {
        const val CONCURRENCY = 3
        private val lock = Mutex()

        /** The check as the worker runs it: the app's database, live settings and an 8 s limit per feed. */
        fun create(context: Context): UploadAlertCheck {
            val app = context.applicationContext
            val db = StreamShieldDatabase.getInstance(app)
            val prefs = UserPreferencesRepository(app)
            val client = SubscriptionFeedClient.sharedClient.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()
            return UploadAlertCheck(
                app,
                // Writes only its own tables (baselines, alerts sent): nothing for sync.
                LibraryRepository(db.libraryDao()),
                { prefs.preferencesFlow.first() },
                SubscriptionFeedClient(client, tries = 1),
                pages = UploadsPageClient(),
                fallbackStore = FeedFallbackStore.Prefs(app)
            )
        }
    }
}

/**
 * The hourly check in the background (WorkManager: on an unmetered network such as Wi-Fi, the
 * owner's decision of 25 Dec 2026, with 15 minutes of leeway so Android can batch it with other
 * work; no exact alarms, wake locks or foreground service).
 * Android decides when it runs: a rarely used app is checked less often, and checks wait while
 * the phone dozes. A failure waits for the next hour. WorkManager's own R8 rules keep this class.
 */
class UploadAlertWorker internal constructor(
    context: Context,
    params: WorkerParameters,
    private val injected: UploadAlertCheck?
) : CoroutineWorker(context, params) {

    constructor(context: Context, params: WorkerParameters) : this(context, params, null)

    override suspend fun doWork(): Result {
        try {
            (injected ?: UploadAlertCheck.create(applicationContext)).run()
        } catch (e: Exception) {
            Log.w("StreamShield", "Upload alerts: check failed: ${e.javaClass.simpleName}")
        }
        return Result.success()
    }

    companion object {
        const val WORK_NAME = "upload_alerts"
        const val NOW_WORK_NAME = "upload_alerts_now"

        /**
         * Test builds only (debug, or made with -PwebviewDebug=true): one check now, by
         * `adb shell am broadcast -a com.example.subscriptions.TEST_UPLOAD_ALERTS`, optionally with
         * `--ei rewind_hours N` (every starred channel's baseline set N hours back first, so its
         * recent uploads count as new) and `--ez forget true` (alerts already sent forgotten).
         */
        const val TEST_ACTION = "com.example.subscriptions.TEST_UPLOAD_ALERTS"

        /** Checks and the first pass wait for Wi-Fi (or another unmetered network). */
        private val ON_WIFI = Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build()

        /**
         * About hourly on Wi-Fi while alerts can work ([enabled]); otherwise no job. An existing
         * job keeps its timing and takes this request's constraints (UPDATE: a job an older
         * version made for any network becomes Wi-Fi only).
         */
        fun schedule(context: Context, enabled: Boolean) {
            val work = WorkManager.getInstance(context)
            if (!enabled) {
                work.cancelUniqueWork(WORK_NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<UploadAlertWorker>(1, TimeUnit.HOURS, 15, TimeUnit.MINUTES)
                .setConstraints(ON_WIFI)
                .build()
            work.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        /** One check as soon as there is Wi-Fi (alerts just turned on: the silent first pass). */
        fun runSoon(context: Context, needNetwork: Boolean = true) {
            val request = OneTimeWorkRequestBuilder<UploadAlertWorker>()
                .apply { if (needNetwork) setConstraints(ON_WIFI) }
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NOW_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
        }

        /**
         * The test triggers ([TEST_ACTION], [FeedTestSwitch.ACTION]): registered only in test
         * builds. Only senders holding DUMP (adb's shell; apps cannot get it) reach them.
         */
        fun registerTestTrigger(context: Context) {
            val app = context.applicationContext
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context?, intent: Intent?) {
                    val rewindHours = intent?.getIntExtra("rewind_hours", 0) ?: 0
                    val forget = intent?.getBooleanExtra("forget", false) ?: false
                    val pending = goAsync()
                    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                        try {
                            prepareTest(
                                LibraryRepository(StreamShieldDatabase.getInstance(app).libraryDao()),
                                UserPreferencesRepository(app).preferencesFlow.first().starredChannels,
                                rewindHours, forget
                            )
                            Log.i("StreamShield", "Upload alerts: test check requested (rewind $rewindHours h, forget $forget)")
                            runSoon(app, needNetwork = false)
                        } finally {
                            pending.finish()
                        }
                    }
                }
            }
            ContextCompat.registerReceiver(
                app, receiver, IntentFilter(TEST_ACTION), Manifest.permission.DUMP, null, ContextCompat.RECEIVER_EXPORTED
            )
            // YouTube's feed server "down" on request ([FeedTestSwitch]), to try the Subscriptions
            // fallback and this check's while the real feeds answer.
            val feedsDown = object : BroadcastReceiver() {
                override fun onReceive(c: Context?, intent: Intent?) {
                    FeedTestSwitch.feedsDown = intent?.getBooleanExtra("down", true) ?: true
                    Log.i("StreamShield", "Subscriptions: test switch, feeds down ${FeedTestSwitch.feedsDown}")
                }
            }
            ContextCompat.registerReceiver(
                app, feedsDown, IntentFilter(FeedTestSwitch.ACTION), Manifest.permission.DUMP, null, ContextCompat.RECEIVER_EXPORTED
            )
        }

        /** Test trigger: starred channels' baselines [rewindHours] back; [forget]: the sent alerts forgotten. */
        internal suspend fun prepareTest(
            library: LibraryRepository,
            starred: Set<String>,
            rewindHours: Int,
            forget: Boolean,
            now: Long = System.currentTimeMillis()
        ) {
            if (forget) library.forgetNotified()
            if (rewindHours > 0) {
                val at = now - rewindHours * 60 * 60_000L
                library.saveAlertBaselines(library.allSubscriptions().filter { it.channelId in starred }.associate { it.channelId to at })
            }
        }
    }
}

/**
 * The alerts' notifications: a "New uploads" channel (made when alerts are first turned on, so
 * people who never use them never see it in Android's settings), one notification per upload
 * that opens the video, or one summary that opens the Subscriptions tab.
 */
object UploadNotifications {
    const val CHANNEL_ID = "upload_alerts"
    private const val SUMMARY_ID = 0x5ab5
    /** The summary's tap: MainActivity opens the Subscriptions tab. */
    const val ACTION_OPEN_SUBSCRIPTIONS = "com.example.action.OPEN_SUBSCRIPTIONS"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "New uploads", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "New videos from your starred channels"
            }
        )
    }

    /**
     * True when the app's notifications can show (Android 13+: the permission granted; any
     * version: not turned off in Android's settings) and the "New uploads" channel, if made, is
     * not blocked.
     */
    fun allowed(context: Context): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = context.getSystemService(NotificationManager::class.java)?.getNotificationChannel(CHANNEL_ID)
            if (channel != null && channel.importance == NotificationManager.IMPORTANCE_NONE) return false
        }
        return true
    }

    /** Android's notification settings for this app (where blocked notifications are turned on). */
    fun settingsIntent(context: Context): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
        }

    fun post(context: Context, alerts: List<FeedItemEntity>) {
        if (alerts.isEmpty()) return
        ensureChannel(context)
        val manager = NotificationManagerCompat.from(context)
        try {
            if (UploadAlertRule.summarize(alerts)) {
                val open = PendingIntent.getActivity(
                    context, SUMMARY_ID,
                    Intent(context, MainActivity::class.java).setAction(ACTION_OPEN_SUBSCRIPTIONS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val style = NotificationCompat.InboxStyle()
                alerts.asReversed().take(6).forEach { style.addLine("${it.channelName}: ${it.title}") }
                manager.notify(
                    SUMMARY_ID,
                    base(context)
                        .setContentTitle(UploadAlertRule.summaryTitle(alerts))
                        .setContentText(alerts.last().title)
                        .setStyle(style)
                        .setContentIntent(open)
                        .build()
                )
            } else {
                for (alert in alerts) {
                    val open = PendingIntent.getActivity(
                        context, alert.videoId.hashCode(),
                        Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=${alert.videoId}"))
                            .setClass(context, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    // One line, the title: "<Channel> uploaded: <Title>", cut to one line when
                    // collapsed. Expanded, BigTextStyle shows the whole line instead (its title
                    // is set empty, so the line is not shown twice); there is no text line.
                    val line = UploadAlertRule.alertLine(alert)
                    manager.notify(
                        alert.videoId.hashCode(),
                        base(context)
                            .setContentTitle(line)
                            .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle("").bigText(line))
                            .setWhen(alert.publishedAt.takeIf { it > 0 } ?: System.currentTimeMillis())
                            .setShowWhen(true)
                            .setContentIntent(open)
                            .build()
                    )
                }
            }
        } catch (_: SecurityException) {
            // Notifications were turned off between the check and now.
        }
    }

    private fun base(context: Context) = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_stat_new_upload)
        .setOnlyAlertOnce(true)
        .setAutoCancel(true)
}

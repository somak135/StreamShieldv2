package com.example.recap

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.data.PlayEventEntity
import com.example.data.StreamShieldDatabase
import com.example.data.VideoEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.random.Random

/**
 * Test builds only (debug, or made with -PwebviewDebug=true; registered by
 * StreamShieldApplication): music plays for trying the Recap without listening for a month.
 *
 * `adb shell am broadcast -a com.example.recap.TEST_SEED_PLAYS --ei count 300 --ei days 40`
 * adds [count] plays started at random times in the last [days] days, of songs the library
 * already knows (`videos` marked as music, the 60 seen last), or of made-up songs when it knows
 * fewer than [MIN_LIBRARY_SONGS] ([MADE_UP_PREFIX] ids, "[Test]" titles; one artist also as
 * "- Topic", a long, a Japanese and an Arabic title). Some songs are played far more than others;
 * about 12 % of the plays are skips under 30 s and 5 % interrupted at 31-59 s (neither counts as a
 * play). `--ez clear true` removes every play this hook added (their ids are kept in
 * `noBackupFilesDir/recap_test_plays.txt`) and the made-up songs. `--es card_date 2026-12-01`
 * makes the Music tab's card behave as on that day (in memory, until `--es card_date ""` or
 * the app restarts).
 *
 * The plays are ordinary rows of the listening log: until cleared they also count for smart
 * downloads and the recommendations on that test phone. **Not for a phone that syncs with a real
 * post box** (a test post box is fine): it would send the plays' totals as this device's
 * listening, and the made-up songs are written straight to `videos` and removed from it, past
 * [com.example.data.LibraryRepository] and sync's recorder (no synced record names them unless
 * they are liked, watched or saved meanwhile). The receiver requires DUMP, which adb's shell holds
 * and apps cannot get.
 */
object RecapTestSeed {
    const val ACTION = "com.example.recap.TEST_SEED_PLAYS"
    const val MADE_UP_PREFIX = "rcpTest"
    const val MIN_LIBRARY_SONGS = 8
    private const val STORE = "recap_test_plays.txt"
    private const val DAY_MS = 24L * 60 * 60_000L

    private val _changes = MutableStateFlow(0)
    /** Counts the hook's changes (plays added or removed, the card's day); the Recap reads again. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    /** The day the card pretends it is (`card_date`); null: today. */
    @Volatile private var cardDate: LocalDate? = null

    /** Noon of the pretended day in [zone], or null. */
    fun cardNow(zone: ZoneId): Long? = cardDate?.atTime(LocalTime.NOON)?.atZone(zone)?.toInstant()?.toEpochMilli()

    /** `card_date`: the card behaves as on [date] (null: today); the Recap looks again. */
    internal fun pretendCardDate(date: LocalDate?) {
        cardDate = date
        _changes.update { it + 1 }
    }

    /** The made-up songs: 24 songs by 8 artists ("Test Artist 3" also as its "- Topic" channel). */
    internal fun madeUpSongs(now: Long): List<VideoEntity> = (1..24).map { n ->
        val artist = (n - 1) % 8 + 1
        val topic = artist == 3 && n > 8
        val title = when (n) {
            5 -> "[Test] A very long song title that goes on and on so the picture has to shorten it somewhere"
            6 -> "[Test] テストの歌"
            7 -> "[Test] أغنية تجريبية"
            else -> "[Test] Song $n"
        }
        VideoEntity(
            videoId = MADE_UP_PREFIX + n.toString().padStart(4, '0'),
            title = title,
            channelId = "UCrecapTest${artist}${if (topic) "topic" else ""}",
            channelName = "Test Artist $artist" + if (topic) " - Topic" else "",
            durationSec = 150 + n * 7,
            viewCount = 0L,
            isMusic = true,
            updatedAt = now
        )
    }

    internal val madeUpIds: List<String> get() = (1..24).map { MADE_UP_PREFIX + it.toString().padStart(4, '0') }

    /** Adds [count] plays over the last [days] days; returns what was done (for the log). */
    internal suspend fun seed(db: StreamShieldDatabase, store: File, count: Int, days: Int, now: Long, random: Random): String {
        val library = db.libraryDao()
        val offline = db.offlineDao()
        var songs = library.recentMusicVideos(60).filter { !it.videoId.startsWith(MADE_UP_PREFIX) }
        var madeUp = 0
        if (songs.size < MIN_LIBRARY_SONGS) {
            val made = madeUpSongs(now)
            library.upsertVideos(made)
            songs = songs + made
            madeUp = made.size
        }
        // Song i is picked about 1 / (i + 1) as often as the first: a clear top 5.
        val weights = songs.indices.map { 1.0 / (it + 1) }
        val total = weights.sum()
        val plays = count.coerceIn(0, 5000)
        val ids = ArrayList<Long>(plays)
        repeat(plays) {
            var r = random.nextDouble() * total
            var i = 0
            while (i < songs.size - 1 && r >= weights[i]) {
                r -= weights[i]
                i++
            }
            val song = songs[i]
            val duration = song.durationSec.takeIf { it in 60..900 } ?: random.nextInt(150, 330)
            val at = now - random.nextLong(1L, days.coerceAtLeast(1) * DAY_MS)
            val roll = random.nextDouble()
            val (listened, flags) = when {
                roll < 0.12 -> random.nextInt(3, 29) to 0
                roll < 0.17 -> random.nextInt(31, 59) to MusicRecapRule.INTERRUPTED
                roll < 0.30 -> random.nextInt(30, (duration * 0.8).toInt().coerceAtLeast(31)) to 0
                else -> duration to 0
            }
            ids += offline.insertPlay(
                PlayEventEntity(
                    videoId = song.videoId,
                    startedAt = at,
                    listenedSec = listened,
                    durationSec = duration,
                    completed = listened >= 0.8 * duration,
                    isMusic = true,
                    flags = flags
                )
            )
        }
        store.parentFile?.mkdirs()
        store.appendText(ids.joinToString("") { "$it\n" })
        _changes.update { it + 1 }
        return "added ${ids.size} plays over $days days (${songs.size - madeUp} songs from the library, $madeUp made up)"
    }

    /** Removes the hook's plays and made-up songs; returns what was done. */
    internal suspend fun clear(db: StreamShieldDatabase, store: File): String {
        val offline = db.offlineDao()
        val ids = if (store.exists()) store.readLines().mapNotNull { it.trim().toLongOrNull() } else emptyList()
        for (chunk in ids.chunked(500)) offline.deletePlays(chunk)
        offline.deletePlaysOf(madeUpIds)
        db.libraryDao().deleteVideos(madeUpIds)
        store.delete()
        _changes.update { it + 1 }
        return "removed ${ids.size} test plays and the made-up songs"
    }

    fun register(context: Context) {
        val app = context.applicationContext
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                val pending = goAsync()
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        val db = StreamShieldDatabase.getInstance(app)
                        val store = File(app.noBackupFilesDir, STORE)
                        if (intent?.hasExtra("card_date") == true) {
                            pretendCardDate(
                                intent.getStringExtra("card_date")?.takeIf { it.isNotBlank() }
                                    ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                            )
                            Log.i("StreamShield", "Recap: test card date ${cardDate ?: "today"}")
                        }
                        val done = when {
                            intent?.getBooleanExtra("clear", false) == true -> clear(db, store)
                            intent?.hasExtra("count") == true || intent?.hasExtra("days") == true -> seed(
                                db, store,
                                count = intent.getIntExtra("count", 300),
                                days = intent.getIntExtra("days", 40),
                                now = System.currentTimeMillis(),
                                random = Random(System.currentTimeMillis())
                            )
                            intent?.hasExtra("card_date") == true -> null
                            else -> seed(db, store, 300, 40, System.currentTimeMillis(), Random(System.currentTimeMillis()))
                        }
                        if (done != null) Log.i("StreamShield", "Recap: test plays $done")
                    } catch (e: Exception) {
                        Log.w("StreamShield", "Recap: test plays failed: ${e.javaClass.simpleName}: ${e.message?.take(200)}")
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
        ContextCompat.registerReceiver(
            app, receiver, IntentFilter(ACTION), Manifest.permission.DUMP, null, ContextCompat.RECEIVER_EXPORTED
        )
    }
}

package com.example.recap

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.example.data.LibraryDao
import com.example.data.OfflineDao
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.ZoneId

/** The Music tab's Recap card: [period]'s Recap is ready ([MusicRecapRule.cardPeriod]). */
data class RecapCardState(val period: RecapPeriod, val title: String, val detail: String)

/** The Recap screen (over the Music tab). */
data class RecapScreenState(
    val period: RecapPeriod,
    /** Null while it is being read. */
    val recap: MusicRecap? = null,
    /** The earliest month the picker offers (the first music play's), and the latest (this month). */
    val first: RecapPeriod = period,
    val latest: RecapPeriod = period,
    /** The picture is being made (Share / Save to Pictures). */
    val working: Boolean = false
) {
    val loading: Boolean get() = recap == null
    val canGoBack: Boolean get() = if (period.isYear) period.year > first.year else period.index > first.index
    val canGoForward: Boolean get() = if (period.isYear) period.year < latest.year else period.index < latest.index
}

/**
 * Music Recap ([MusicRecapRule]): the screen over the Music tab with its month/year picker, the
 * card at the start of a month (or year), and the picture to share or save. Everything is read
 * when asked for: one indexed read of the period's music plays and the library rows of the songs
 * in it (on [io]); nothing runs in the background and nothing is kept on disk but the picture's
 * cache file and the card's dismissal ([dismissed] / [saveDismissed], a preference).
 *
 * Its state (the jobs, the card's bookkeeping) belongs to the main thread: call it from there,
 * except [playsChanged], which may come from any thread and moves itself to [main].
 */
class RecapController(
    private val context: Context,
    private val offline: OfflineDao,
    private val library: LibraryDao,
    /** Runs on the main thread (the ViewModel's scope). */
    private val scope: CoroutineScope,
    /**
     * The card dismissed or opened last, as stored: it waits for the stored settings (at a cold
     * start on the Music tab the settings' StateFlow still holds the default "", and a card already
     * dismissed would come back).
     */
    private val dismissed: suspend () -> String,
    private val saveDismissed: suspend (String) -> Unit,
    private val showBanner: (String) -> Unit,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val main: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    /** The shared file's address for other apps (the app's FileProvider). */
    private val uriFor: (File) -> Uri = { RecapShare.uriFor(context, it) }
) {
    private val _screen = MutableStateFlow<RecapScreenState?>(null)
    /** The Recap screen, or null when it is closed. */
    val screen: StateFlow<RecapScreenState?> = _screen.asStateFlow()

    private val _card = MutableStateFlow<RecapCardState?>(null)
    val card: StateFlow<RecapCardState?> = _card.asStateFlow()

    private val _shareRequests = MutableSharedFlow<Intent>(extraBufferCapacity = 1)
    /** Android's share sheet for the picture, for the activity to start. */
    val shareRequests: SharedFlow<Intent> = _shareRequests.asSharedFlow()

    /** The card dismissed or opened in this run (the stored preference may not have it yet). */
    private var dismissedNow: String? = null
    /** The card period last looked at, with [generation]; the card is looked for once per period. */
    private var cardChecked = ""
    /** Changes when the plays change in a way the app knows of (history cleared, test plays). */
    private var generation = 0
    private var loadJob: Job? = null
    private var cardJob: Job? = null

    /** "Now" for the card; a test build can pretend another day ([RecapTestSeed]). */
    private fun cardNow(): Long = RecapTestSeed.cardNow(zone()) ?: clock()

    /** The key of the card dismissed or opened last. */
    private suspend fun done(): String = dismissedNow ?: dismissed()

    /**
     * The Music tab is shown (or the app comes to the front on it): in a month's first days, look
     * once per period whether last month's (in January last year's, then December's) Recap has
     * enough for the card; on other days the card goes.
     */
    fun checkCard() {
        if (MusicRecapRule.cardPeriods(cardNow(), zone()).isEmpty()) {
            _card.value = null
            return
        }
        if (cardJob?.isActive == true) return
        val gen = generation
        cardJob = scope.launch {
            val zone = zone()
            val period = MusicRecapRule.cardPeriod(cardNow(), zone, done())
            if (period == null) {
                _card.value = null
                return@launch
            }
            val key = "${period.key}#$gen"
            if (gen != generation || cardChecked == key) return@launch
            cardChecked = key
            _card.value = null
            val recap = try {
                withContext(io) { read(period, zone) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("StreamShield", "Recap: reading the card's plays failed: ${e.javaClass.simpleName}")
                null
            }
            // Plays cleared, or the card dismissed or opened, meanwhile: no card from this reading.
            if (gen != generation || MusicRecapRule.cardPeriod(cardNow(), zone, done()) != period) return@launch
            _card.value = if (recap != null && recap.enough) {
                RecapCardState(period, MusicRecapRule.cardTitle(period), MusicRecapRule.cardDetail(recap))
            } else null
        }
    }

    /** The card's ✕. */
    fun dismissCard() {
        val card = _card.value ?: return
        markCardDone(card.period)
    }

    private fun markCardDone(period: RecapPeriod) {
        dismissedNow = period.key
        _card.value = null
        scope.launch { runCatching { saveDismissed(period.key) } }
    }

    /**
     * Opens the Recap on [period] (the card's), else on [MusicRecapRule.defaultPeriod]: the card's
     * period while a card shows, otherwise this month so far.
     */
    fun open(period: RecapPeriod? = null) {
        val card = _card.value
        if (card != null && (period == null || period == card.period)) markCardDone(card.period)
        val now = clock()
        val zone = zone()
        val shown = period ?: MusicRecapRule.defaultPeriod(card?.period, now, zone)
        val latest = RecapPeriod.containing(now, zone)
        _screen.value = RecapScreenState(shown, first = latest, latest = latest)
        load(shown)
    }

    fun close() {
        loadJob?.cancel()
        _screen.value = null
    }

    val isOpen: Boolean get() = _screen.value != null

    /** Month or year (the picker's chips): the same year, or the month of it the picker shows last. */
    fun showYears(years: Boolean) {
        val state = _screen.value ?: return
        if (state.period.isYear == years) return
        val period = if (years) {
            RecapPeriod.year(state.period.year)
        } else if (state.period.year >= state.latest.year) {
            state.latest
        } else {
            RecapPeriod.month(state.period.year, 12)
        }
        select(period)
    }

    /** The picker's arrows: the period before (-1) or after (+1). */
    fun step(delta: Int) {
        val state = _screen.value ?: return
        val period = if (delta < 0) {
            if (!state.canGoBack) return
            state.period.previous()
        } else {
            if (!state.canGoForward) return
            state.period.next()
        }
        select(period)
    }

    fun select(period: RecapPeriod) {
        val state = _screen.value ?: return
        _screen.value = state.copy(period = period, recap = null)
        load(period)
    }

    /** Reads the shown period again (pull down on the screen). */
    fun reload() {
        val state = _screen.value ?: return
        load(state.period)
    }

    private fun load(period: RecapPeriod) {
        loadJob?.cancel()
        val zone = zone()
        loadJob = scope.launch {
            try {
                val (recap, first) = withContext(io) {
                    val recap = read(period, zone)
                    val firstAt = offline.firstMusicPlayAt()
                    recap to firstAt?.let { RecapPeriod.containing(it, zone) }
                }
                _screen.update { s ->
                    if (s == null || s.period != period) {
                        s
                    } else {
                        val latest = RecapPeriod.containing(clock(), zone)
                        s.copy(recap = recap, first = first?.takeIf { it.index < latest.index } ?: latest, latest = latest)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("StreamShield", "Recap: reading the plays failed: ${e.javaClass.simpleName}")
                _screen.update { s -> if (s?.period == period) s.copy(recap = emptyRecap(period, zone)) else s }
            }
        }
    }

    private fun emptyRecap(period: RecapPeriod, zone: ZoneId) = MusicRecapRule.build(emptyList(), emptyMap(), period, zone, clock())

    /** [period]'s Recap from the database (IO thread). */
    internal suspend fun read(period: RecapPeriod, zone: ZoneId): MusicRecap {
        val (from, to) = period.range(zone)
        val plays = offline.musicPlaysBetween(from, to)
        val ids = plays.mapTo(LinkedHashSet()) { it.videoId }.toList()
        val songs = HashMap<String, RecapSongInfo>(ids.size * 2)
        // SQLite takes at most 999 values in one query.
        for (chunk in ids.chunked(500)) {
            for (v in library.videosFor(chunk)) songs[v.videoId] = RecapSongInfo(v.videoId, v.title, v.channelId, v.channelName)
        }
        return MusicRecapRule.build(plays, songs, period, zone, clock())
    }

    /** Share: the picture, then Android's share sheet ([shareRequests]). */
    fun share() = makePicture { recap, bitmap ->
        val file = RecapShare.writeCacheFile(context, bitmap, recap.period)
        _shareRequests.tryEmit(RecapShare.shareIntent(uriFor(file)))
    }

    /** Save to Pictures (Android 10+). */
    fun saveToPictures() = makePicture { recap, bitmap ->
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) return@makePicture
        RecapShare.saveToPictures(context, bitmap, recap.period)
        showBanner("Saved to Pictures/${RecapShare.FOLDER}")
    }

    private fun makePicture(use: (MusicRecap, android.graphics.Bitmap) -> Unit) {
        val state = _screen.value ?: return
        val recap = state.recap?.takeIf { it.enough } ?: return
        if (state.working) return
        _screen.update { it?.copy(working = true) }
        scope.launch {
            try {
                withContext(io) {
                    val cover = RecapPicture.coverFor(context, recap.topSongs.firstOrNull()?.videoId.orEmpty())
                    val bitmap = RecapPicture.draw(recap, cover, RecapPicture.logo(context))
                    try {
                        use(recap, bitmap)
                    } finally {
                        bitmap.recycle()
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("StreamShield", "Recap: the picture failed: ${e.javaClass.simpleName}")
                showBanner("Could not make the picture")
            } finally {
                _screen.update { it?.copy(working = false) }
            }
        }
    }

    /**
     * The plays changed (the history was cleared, here or on another device, or test plays came
     * or went): a card from the old plays goes (looked for again if one was showing) and an open
     * Recap is read again. May be called from any thread (the clears run on IO); the work is done
     * on the main thread, where a card being looked for is stopped before it can show old numbers.
     */
    fun playsChanged() {
        scope.launch(main) { forgetPlays(lookAgain = false) }
    }

    /** [playsChanged]'s work (main thread); [lookAgain]: look for the card even if none showed. */
    private fun forgetPlays(lookAgain: Boolean) {
        generation++
        cardChecked = ""
        cardJob?.cancel()
        cardJob = null
        val hadCard = _card.value != null
        _card.value = null
        if (_screen.value != null) reload()
        if (hadCard || lookAgain) checkCard()
    }

    /** Test builds: the test hook's plays and card day ([RecapTestSeed]) show at once. */
    fun watchTestChanges() {
        scope.launch {
            RecapTestSeed.changes.drop(1).collect { forgetPlays(lookAgain = true) }
        }
    }

    /** At start: pictures shared in an earlier run are removed (IO). */
    fun cleanUp() {
        scope.launch(io) { runCatching { RecapShare.cleanUp(context) } }
    }
}

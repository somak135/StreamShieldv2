package com.example.offline

import android.content.Context
import com.example.data.OfflineItemEntity
import com.example.data.OfflineStatus
import com.example.download.ExpiredUrlException
import com.example.download.NewPipeSupport
import com.example.download.OfflineStorage
import com.example.download.RangeFetcher
import com.example.download.StreamChoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** A song of YouTube Music's queue (from the page). */
data class QueueSong(
    val videoId: String,
    val title: String,
    val artist: String,
    val channelId: String,
    val durationSec: Int
)

/**
 * The up-next cache: the next [WINDOW] songs of YouTube Music's queue, downloaded (audio: Opus as
 * the page plays it when there is one, [StreamChoice.cachePlan]) while music plays, so they can
 * play when the connection is gone, or in the app's own player while it is hidden ("Play saved
 * songs in the background", [BackgroundSongsRule]; it keeps topping up then). Separate from smart
 * downloads: a folder in the app's cache, not listed under Downloads, emptied when the app is
 * swiped away and whenever the app starts.
 *
 * Kept: the song playing, the next [WINDOW] and the last [RECENT] played (Previous works without a
 * connection); everything else is deleted at once, and the folder never holds more than
 * [CAP_BYTES]. Songs already downloaded (own or smart) are not fetched again. One song at a time,
 * written under a temporary name and renamed when complete. Nothing is fetched while less than
 * [MIN_FREE_BYTES] are free. While downloaded songs play instead of YouTube Music ([frozen])
 * nothing is deleted or fetched. When it fetches, and how many ahead (3 on mobile data, the
 * owner's "music data saver"), is [UpNextRule]'s; the caller passes it as `download` and `ahead`.
 * A song that can never be saved (longer than [MAX_SONG_SEC], by the queue's own length or
 * YouTube's; unavailable, private, age-restricted: [lastsForSession]) is not looked up again while
 * this cache lives; other failures are tried again after [RETRY_AFTER_MS].
 */
class UpNextCache internal constructor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val source: SongSource
) {
    constructor(context: Context, scope: CoroutineScope) : this(context, scope, NewPipeSongSource)

    /**
     * Where saved songs come from: NewPipe's lookup, a ranged download and the loudness request
     * ([NewPipeSongSource]; tests use their own).
     */
    internal interface SongSource {
        /** The song's length (s), YouTube's title and channel, and the audio to save (null: none). Throws when it fails. */
        fun lookup(videoId: String): Found

        /**
         * Downloads [url] into [part]; throws CancellationException once [stop] is true, and
         * [ExpiredUrlException] when the address has expired.
         */
        fun download(url: String, part: File, stop: () -> Boolean)

        /** The song's loudness from a request of our own (null: not known). */
        fun loudness(videoId: String): SongLoudness.Reading?

        data class Found(val durationSec: Long, val title: String?, val channel: String?, val plan: com.example.download.DownloadPlan?)
    }

    internal object NewPipeSongSource : SongSource {
        override fun lookup(videoId: String): SongSource.Found {
            val info = NewPipeSupport.streamInfo(videoId)
            return SongSource.Found(info.duration, info.name, info.uploaderName, StreamChoice.cachePlan(NewPipeSupport.audioCandidates(info)))
        }

        override fun download(url: String, part: File, stop: () -> Boolean) {
            RangeFetcher.fetch(url, part, stop) { _, _ -> }
        }

        override fun loudness(videoId: String): SongLoudness.Reading? = SongLoudness.fetchOwn(NewPipeSupport.http, videoId)
    }

    /**
     * A cached song; [queueNamed]: YouTube Music's queue gave both its title and artist ([named]);
     * [loudnessDb]: how much louder than YouTube Music's target the saved file is ([SongLoudness];
     * null: not known, it plays at volume 1). Lives as long as the entry, nowhere else.
     */
    data class Entry(
        val song: QueueSong,
        val file: File,
        val bytes: Long,
        val mimeType: String,
        val addedAt: Long,
        val queueNamed: Boolean,
        val loudnessDb: Double? = null
    )

    /**
     * [lowSpace]: the last fetch was not started because the phone had under [MIN_FREE_BYTES] free.
     * [queueMissSince]: since when (ms) YouTube Music plays a song its upcoming list does not hold,
     * so the ViewModel asks nothing ([noteQueueMiss]; 0: not so).
     */
    data class Stats(
        val songs: Int = 0,
        val bytes: Long = 0L,
        val fetched: Int = 0,
        val failed: Int = 0,
        val lowSpace: Boolean = false,
        val queueMissSince: Long = 0L
    )

    private val dir: File get() = dirOf(context)
    private val entries = ConcurrentHashMap<String, Entry>()
    /** Songs that could not be fetched, and when (tried again after [RETRY_AFTER_MS]). */
    private val failures = ConcurrentHashMap<String, Long>()
    /** Songs that can never be saved ([lastsForSession]): not looked up again while this cache lives. */
    private val never: MutableSet<String> = ConcurrentHashMap.newKeySet()
    /** Numbers each fetch's temporary file ([partName]). */
    private val partSeq = AtomicLong()
    private val _stats = MutableStateFlow(Stats())
    val stats: StateFlow<Stats> = _stats.asStateFlow()

    @Volatile private var window: List<QueueSong> = emptyList()
    @Volatile private var keep: Set<String> = emptySet()
    @Volatile private var skip: (String) -> Boolean = { false }
    @Volatile var frozen: Boolean = false
    /** Another song may be started (false: only the one being fetched finishes; [update]). */
    @Volatile private var startNew = true
    private var worker: Job? = null
    /**
     * Guards the worker's decision to stop against [start]: a worker about to stop (nothing to
     * start, or [startNew] false) marks itself [workerLeaving] under this lock, so a [start] at
     * that moment (the 30 s tick) launches a new worker instead of returning because the old one
     * is still active (the songs would otherwise wait for the next 15 s refresh).
     */
    private val startLock = Any()
    private var workerLeaving = false
    private var fetched = 0
    private var failed = 0
    /**
     * The phone's free space (bytes; tests set their own). Under [MIN_FREE_BYTES] nothing is
     * fetched; that stop was silent (no attempt, no failure, nothing in Diagnostics), so a phone
     * near 1 GB free looked like a cache that never ran (final check of 28 Dec 2026, 5b: a new
     * radio saved nothing for 4 minutes, fine again after a restart, which empties this folder).
     */
    internal var freeBytes: () -> Long = { dir.apply { mkdirs() }.usableSpace }
    @Volatile private var lowSpace = false
    @Volatile private var queueMissSince = 0L

    /**
     * The ViewModel saw YouTube Music play a song its upcoming list does not hold ([at]: now, ms),
     * or no longer does (0). Shown in Diagnostics only; the first time of a run is kept.
     */
    fun noteQueueMiss(at: Long) {
        val next = if (at <= 0L) 0L else if (queueMissSince > 0L) queueMissSince else at
        if (next == queueMissSince) return
        queueMissSince = next
        publish()
    }

    fun has(videoId: String): Boolean = entries[videoId]?.file?.exists() == true

    /** [videoId] can never be saved (it is not looked up again while this cache lives). */
    internal fun neverSaved(videoId: String): Boolean = videoId in never

    /**
     * The saved [videoId]'s loudness above YouTube Music's target and the volume the app's player
     * plays it at, as YouTube Music's page would ([SongLoudness.volumeFor]); null when the song is
     * not saved or its loudness is not known (volume 1). Any thread.
     */
    fun levelling(videoId: String): Pair<Double, Float>? =
        entries[videoId]?.loudnessDb?.let { it to SongLoudness.volumeFor(it) }

    /** Cached songs, as songs that play without a connection. */
    fun localSongs(): List<LocalSong> = entries.values.filter { it.file.exists() }.map {
        LocalSong(it.song.videoId, it.song.title, it.song.artist, it.song.channelId, it.song.durationSec, cached = true)
    }

    /** A cached song as the offline player takes it. */
    fun item(videoId: String): OfflineItemEntity? {
        val e = entries[videoId]?.takeIf { it.file.exists() } ?: return null
        return OfflineItemEntity(
            id = "upnext:" + e.song.videoId,
            videoId = e.song.videoId,
            title = e.song.title,
            channelId = e.song.channelId,
            channelName = e.song.artist,
            durationSec = e.song.durationSec,
            isMusic = true,
            audioOnly = true,
            targetHeight = 0,
            qualityLabel = "",
            origin = ORIGIN,
            status = OfflineStatus.DONE.name,
            totalBytes = e.bytes,
            downloadedBytes = e.bytes,
            location = e.file.absolutePath,
            mimeType = e.mimeType,
            error = "",
            createdAt = e.addedAt,
            completedAt = e.addedAt,
            smartSection = "",
            smartRank = 0,
            // Named by YouTube Music's queue: a download asked for while it stands in keeps those
            // names (OfflineDownloader.keptNames). A song named partly from YouTube ([named]) is
            // not marked: its download takes YouTube's names whole, not half of each.
            fromMusicTab = e.queueNamed
        )
    }

    /**
     * YouTube Music plays [current]; [upcoming] are its next songs in order, [recent] the songs
     * played before (newest first). [download]: fetching is allowed now (setting on, online,
     * music playing, the song played 30 s: [UpNextRule]); [ahead]: how many of the next songs are
     * fetched ([UpNextRule.ahead]: fewer on mobile data; songs saved up to [WINDOW] ahead are kept
     * all the same, and a song past [ahead] still being fetched stops with its bytes kept
     * ([keptName]; its next fetch goes on from them); [finishRunning]: with [download] false, a song being fetched that is still
     * wanted is finished, but no other starts (the 30 s wait at each new song must not throw away
     * the next song's half-fetched file); [alreadyDownloaded]: an own or smart download exists.
     */
    fun update(
        current: String,
        upcoming: List<QueueSong>,
        recent: List<String>,
        download: Boolean,
        ahead: Int = WINDOW,
        finishRunning: Boolean = false,
        alreadyDownloaded: (String) -> Boolean
    ) {
        if (frozen) return
        val next = upcoming.filter { it.videoId != current }.take(WINDOW)
        window = next.take(ahead.coerceIn(0, WINDOW))
        skip = alreadyDownloaded
        keep = (listOf(current) + next.map { it.videoId } + recent.take(RECENT)).toSet()
        evict { it !in keep }
        dropKeptBytes()
        startNew = download
        when {
            download -> start()
            finishRunning -> Unit
            else -> stopFetching()
        }
    }

    /** Stops fetching (e.g. the setting was turned off, or music stopped). */
    fun stopFetching() {
        worker?.cancel()
        worker = null
    }

    /** Deletes everything (setting turned off, or the app was swiped away). */
    fun clear() {
        stopFetching()
        window = emptyList()
        keep = emptySet()
        entries.clear()
        clearDir(context)
        publish()
    }

    private fun start(): Unit = synchronized(startLock) {
        if (worker?.isActive == true && !workerLeaving) return
        workerLeaving = false
        lateinit var job: Job
        job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            while (isActive) {
                val song = synchronized(startLock) {
                    val next = if (!startNew) null else pick(window, System.currentTimeMillis(), ::has, skip, failures, never)
                    if (next == null && worker === job) workerLeaving = true
                    next
                } ?: break
                if (freeBytes() < MIN_FREE_BYTES) {
                    if (!lowSpace) {
                        lowSpace = true
                        android.util.Log.i("StreamShield", "Up next: not saving, under 1 GB free on the phone")
                        publish()
                    }
                    break
                }
                if (lowSpace) {
                    lowSpace = false
                    publish()
                }
                try {
                    if (!fetch(song) { isActive }) failures[song.videoId] = System.currentTimeMillis()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    // Cancelled; or the song left the window (go on with the next) or downloaded
                    // songs started playing (stop).
                    if (!isActive || frozen) throw e
                }
            }
        }
        worker = job
        job.start()
    }

    /**
     * Downloads one song; false if it failed (tried again later). Stops (CancellationException)
     * when the song left the window, downloaded songs started playing, or [active] turned false.
     */
    private fun fetch(song: QueueSong, active: () -> Boolean): Boolean {
        val id = song.videoId
        val stop = { !active() || frozen || window.none { it.videoId == id } }
        var temp: File? = null
        // Where this song's bytes are kept if the fetch stops on a move to mobile data ([keptName]).
        var kept: File? = null
        // Its loudness comes with NewPipe's own player answer (SongLoudness.Capture).
        var reading: SongLoudness.Reading? = null
        SongLoudness.Capture.watch(id)
        return try {
            var found = source.lookup(id)
            reading = SongLoudness.Capture.take(id)
            if (found.durationSec > MAX_SONG_SEC) {
                never.add(id)
                return false
            }
            var plan = found.plan ?: return false
            val estimate = plan.estimatedBytes(found.durationSec)
            if (!makeRoom(estimate)) return false
            val ext = OfflineStorage.extension(plan.container, audioOnly = true)
            kept = File(dir, keptName(id, SongLoudness.itagOf(plan.audio?.url)))
            // A file of this fetch's own: a worker stopped a moment ago may still be inside its
            // download of the same song, and its clean-up deletes only its own file (with one
            // name for both, it deleted this one's, and the finished song could not be renamed).
            val part = File(dir.apply { mkdirs() }, partName(id, partSeq.incrementAndGet())).also { temp = it }
            part.delete()
            // The bytes of a fetch of this song that stopped on a move to mobile data: it goes on
            // from them (RangeFetcher resumes from what the file holds).
            kept?.renameTo(part)
            var attempt = 0
            while (true) {
                try {
                    source.download(plan.audio!!.url, part, stop)
                    break
                } catch (e: ExpiredUrlException) {
                    if (++attempt > 1) throw e
                    SongLoudness.Capture.watch(id)
                    found = source.lookup(id)
                    reading = SongLoudness.Capture.take(id) ?: reading
                    part.delete()
                    plan = found.plan ?: return false
                    kept = File(dir, keptName(id, SongLoudness.itagOf(plan.audio?.url)))
                }
            }
            val target = File(dir, "$id.$ext")
            if (!part.renameTo(target)) {
                part.delete()
                return false
            }
            val now = System.currentTimeMillis()
            val durationSec = if (found.durationSec > 0) found.durationSec.toInt() else song.durationSec
            val (named, queueNamed) = named(song, found.title, found.channel)
            val itag = SongLoudness.itagOf(plan.audio?.url)
            entries[id] = Entry(
                named.copy(durationSec = durationSec),
                target,
                target.length(),
                OfflineStorage.mimeType(plan.container, audioOnly = true),
                now,
                queueNamed,
                reading?.loudnessDb(itag)
            )
            fetched++
            // Over the cap after all (estimates are rough): drop what is not needed.
            if (totalBytes() > CAP_BYTES) evict { it !in keep }
            publish()
            learnLoudness(id, target, reading, itag)
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Stopped only because the song left the fetch window while it is still kept (a move
            // from Wi-Fi to mobile data: 3 ahead instead of 4): its bytes stay for its next fetch,
            // which goes on from them, so no byte is fetched twice. Any other stop deletes them.
            val part = temp
            val keptFile = kept
            if (part != null && keptFile != null && active() && !frozen && id in keep && part.exists()) {
                if (!part.renameTo(keptFile)) part.delete()
            } else {
                part?.delete()
            }
            throw e
        } catch (e: Exception) {
            temp?.delete()
            if (lastsForSession(e)) never.add(id)
            failed++
            publish()
            false
        } finally {
            SongLoudness.Capture.take(id)
        }
    }

    /**
     * The saved song's loudness when NewPipe's answer had none ([reading] null): one player
     * request of our own, once per saved song, after the song is already playable (it plays at
     * volume 1 until this ends; a failure leaves it so; the player looks the value up each time a
     * song starts, so a song already on its list takes it). Logs one line, never the title.
     */
    private fun learnLoudness(id: String, file: File, reading: SongLoudness.Reading?, itag: Int?) {
        var db = reading?.loudnessDb(itag)
        if (reading == null) {
            db = source.loudness(id)?.loudnessDb(itag)
            if (db != null) entries.computeIfPresent(id) { _, e -> if (e.file == file) e.copy(loudnessDb = db) else e }
        }
        try {
            val from = if (reading != null) "NewPipe's answer" else "own request"
            val text = if (db == null) "unknown ($from) -> volume 1"
            else "%.2f dB (%s) -> volume %.3f".format(java.util.Locale.ROOT, db, from, SongLoudness.volumeFor(db))
            android.util.Log.i("StreamShield", "Volume: $id loudness $text")
        } catch (_: Throwable) {
        }
    }

    /** Frees space for [bytes] by deleting songs that are not kept; false if it does not fit. */
    private fun makeRoom(bytes: Long): Boolean {
        if (totalBytes() + bytes <= CAP_BYTES) return true
        entries.values.filter { it.song.videoId !in keep }.sortedBy { it.addedAt }.forEach { e ->
            if (totalBytes() + bytes <= CAP_BYTES) return true
            remove(e.song.videoId)
        }
        return totalBytes() + bytes <= CAP_BYTES
    }

    /** Tests: [song] saved as [file], as a finished fetch leaves it. */
    internal fun putForTests(song: QueueSong, file: File, mimeType: String = "audio/webm", loudnessDb: Double? = null) {
        entries[song.videoId] = Entry(song, file, file.length(), mimeType, System.currentTimeMillis(), queueNamed = true, loudnessDb = loudnessDb)
        publish()
    }

    /** Kept bytes ([keptName]) of songs no longer kept are deleted. */
    private fun dropKeptBytes() {
        try {
            dir.listFiles { f -> f.name.endsWith(KEPT_SUFFIX) && f.name.substringBefore('.') !in keep }?.forEach { it.delete() }
        } catch (_: Exception) {
        }
    }

    private fun evict(drop: (String) -> Boolean) {
        entries.keys.filter(drop).forEach { remove(it) }
        publish()
    }

    private fun remove(videoId: String) {
        entries.remove(videoId)?.file?.delete()
    }

    private fun totalBytes(): Long = entries.values.sumOf { it.bytes }

    private fun publish() {
        _stats.value = Stats(entries.size, totalBytes(), fetched, failed, lowSpace, queueMissSince)
    }

    companion object {
        const val WINDOW = 4
        const val RECENT = 2
        const val CAP_BYTES = 60L * 1024 * 1024
        const val MIN_FREE_BYTES = 1024L * 1024 * 1024
        const val MAX_SONG_SEC = 20 * 60L
        const val RETRY_AFTER_MS = 10 * 60_000L
        /** [OfflineItemEntity.origin] of cached songs (never stored in the database). */
        const val ORIGIN = "UP_NEXT"
        private const val DIR = "upnext"

        fun dirOf(context: Context): File = File(context.cacheDir, DIR)

        /** A fetch's temporary file name: [id] and the fetch's own number [n]. */
        internal fun partName(id: String, n: Long): String = "$id.$n.part"

        /**
         * Where a fetch of [id] stopped on a move to mobile data keeps its bytes: by audio format
         * ([itag]), so only a fetch of the same format goes on from them.
         */
        internal fun keptName(id: String, itag: Int?): String = "$id.${itag ?: 0}$KEPT_SUFFIX"
        private const val KEPT_SUFFIX = ".kept"

        /**
         * The song to fetch next in [window]: not saved ([saved]) or downloaded ([skip]), not one
         * that can never be saved ([never], or longer than [MAX_SONG_SEC] by the queue's own
         * length: no lookup is needed to know), and not one that failed in the last
         * [RETRY_AFTER_MS] ([failures], at [now]).
         */
        internal fun pick(
            window: List<QueueSong>,
            now: Long,
            saved: (String) -> Boolean,
            skip: (String) -> Boolean,
            failures: Map<String, Long>,
            never: Set<String>
        ): QueueSong? = window.firstOrNull { s ->
            s.videoId !in never && s.durationSec <= MAX_SONG_SEC && !saved(s.videoId) && !skip(s.videoId) &&
                (failures[s.videoId]?.let { now - it > RETRY_AFTER_MS } ?: true)
        }

        /**
         * A failed lookup that will fail the same way all session: YouTube says the song is not
         * available (removed, private, age-restricted, blocked in the country, paid). A bot check,
         * a network error or an answer NewPipe could not read may pass, so they are tried again.
         */
        internal fun lastsForSession(e: Throwable): Boolean = e is ContentNotAvailableException

        /**
         * [song] as it is cached, its blank title or artist filled from YouTube's ([youTubeTitle],
         * [youTubeChannel], as NewPipe reads them), and whether YouTube Music's queue gave both
         * names (the cached song's [OfflineItemEntity.fromMusicTab]). A music video's YouTube names
         * ("Artist - Song (Official Video)", a label's channel) are not a song's title and artist,
         * so a song named partly from them is not marked.
         */
        internal fun named(song: QueueSong, youTubeTitle: String?, youTubeChannel: String?): Pair<QueueSong, Boolean> {
            val fromQueue = song.title.isNotBlank() && song.artist.isNotBlank()
            val named = song.copy(
                title = song.title.ifBlank { youTubeTitle.orEmpty() },
                artist = song.artist.ifBlank { youTubeChannel.orEmpty() }
            )
            return named to fromQueue
        }

        /** Removes the folder (app start, swipe-away). */
        fun clearDir(context: Context) {
            try {
                dirOf(context).deleteRecursively()
            } catch (_: Exception) {
            }
        }
    }
}

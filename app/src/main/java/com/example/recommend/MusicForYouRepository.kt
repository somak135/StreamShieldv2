package com.example.recommend

import android.content.Context
import com.example.data.BuiltInPlaylist
import com.example.data.FeedbackType
import com.example.data.StreamShieldDatabase
import com.example.data.SubscriptionFeedClient
import com.example.download.NewPipeSupport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.File
import kotlin.random.Random

/**
 * Builds the Music tab's "For you" list with [MusicForYouRule]: reads the songs played in the
 * app, keeps YouTube Music's queues as the page reports them ([addQueue], no requests), fetches a
 * few radios ([YouTubeMusicHome.radio], one light request each; NewPipe's related list if that
 * fails) and the followed artists' uploads (RSS) per refresh, and
 * keeps the result, the lists and what was shown in a file, so the tab shows the last list at once.
 * Works like [ForYouRepository] (Home): pages and places go to the log, the file is written only
 * when something in it changed. Only taps in Quick picks itself are its openings for learning
 * (the other shelves log their own surface).
 */
class MusicForYouRepository(private val context: Context) {

    /** A listed song's page (0 = the refresh, 1.. = each "load more") and its place then. */
    private data class Place(val page: Int, val place: Int)

    data class State(
        val items: List<MusicSong> = emptyList(),
        val refreshedAt: Long = 0L,
        /** Increases with every new list (the tab starts again at the top). */
        val generation: Int = 0,
        val refreshing: Boolean = false,
        /** Loading more at the end of the list. */
        val extending: Boolean = false,
        /** Nothing more to add until the next refresh. */
        val endReached: Boolean = false,
        /** A short note when part of the list could not be loaded. */
        val note: String = ""
    )

    private data class Cached(val at: Long, val items: List<MusicSong>)

    private class Inputs(
        val signals: MusicSignals,
        val pool: List<Pair<SongPlay, Double>>,
        val follow: List<String>,
        /** Artists that are not new: listened to, followed, hidden, 2 or more songs disliked (keys and channel ids). */
        val knownArtists: Set<String>
    )

    private class Tally {
        var attempted = 0
        var failed = 0
        var captcha = false
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val mutex = Mutex()
    /**
     * The saved state: written only when something in it changed ([SavedFile.changed]: queues
     * added, songs seen ...).
     */
    private val saved = SavedFile(context.filesDir, FILE_NAME)
    private val file: File get() = saved.file
    private val feeds = SubscriptionFeedClient()

    // Guarded by `this`.
    private val upNext = HashMap<String, Cached>()
    private val related = HashMap<String, Cached>()
    private val artists = HashMap<String, Cached>()
    /** Seed -> its "Related" page's browse id (from its radio). */
    private val relatedPages = HashMap<String, String>()
    /** Seed -> its Related page's songs ("You might also like" first). */
    private val alsoLike = HashMap<String, Cached>()
    /** Seed -> its Related page's artists (channel id, name), and when they were read. */
    private val similar = HashMap<String, Pair<Long, List<Pair<String, String>>>>()
    private val impressions = HashMap<String, Impression>()
    /** Songs on screen in the current list. */
    private val seen = HashSet<String>()
    /** The current list's songs: what their scores were made of (for the log). */
    private val itemFeatures = HashMap<String, Map<String, Double>>()
    /** Songs of the current list already logged as shown. */
    private val logged = HashSet<String>()
    /**
     * Songs of the current list opened from the music home: not counted as shown again when the
     * home reports them on screen once more (it reports everything again each time it comes back).
     */
    private val openedInList = HashSet<String>()
    /** The current list's songs: their page and place when listed (for the log). */
    private val places = HashMap<String, Place>()
    /** The current list's last page. */
    private var page = 0
    private val log = RecLog(context, RecLog.MUSIC_FILE)
    private val learner = RecLearner(context, RecRanker.music(), RecLearner.MUSIC_FILE, music = true)

    @Volatile
    private var loaded = false

    /** YouTube Music's own home songs (signed out), for a new listener's first seeds. */
    @Volatile
    var homeSongs: () -> List<MusicSong> = { emptyList() }

    /** YouTube Music's own home playlists (ids, in order): their songs when the home has few. */
    @Volatile
    var homePlaylists: () -> List<String> = { emptyList() }

    /** Songs of the home's first playlists, for a new listener (kept a day). */
    @Volatile
    private var starterSongs: Cached? = null

    /** How dislikes acted on the last list made (Settings; kept in the file); null before one. */
    @Volatile
    internal var dislikes: DislikeCounts? = null
        private set

    /** Reads the saved state (once). */
    suspend fun load() = withContext(Dispatchers.IO) {
        if (loaded) return@withContext
        synchronized(this@MusicForYouRepository) {
            if (loaded) return@withContext
            loaded = true
        }
        try {
            if (!file.exists()) return@withContext
            val text = file.readText()
            val root = JSONObject(text)
            val items = songsFrom(root.optJSONArray("items"))
            saved.read(text)
            synchronized(this@MusicForYouRepository) {
                readPlaces(root, items.map { it.videoId })
                readCache(root.optJSONObject("upNext"), upNext)
                readCache(root.optJSONObject("related"), related)
                readCache(root.optJSONObject("artists"), artists)
                readCache(root.optJSONObject("alsoLike"), alsoLike)
                root.optJSONObject("relatedPages")?.let { o -> o.keys().forEach { k -> relatedPages.putIfAbsent(k, o.optString(k)) } }
                root.optJSONObject("similar")?.let { o ->
                    o.keys().forEach { k ->
                        val e = o.optJSONObject(k) ?: return@forEach
                        val a = e.optJSONArray("a") ?: return@forEach
                        val list = (0 until a.length()).mapNotNull { i -> a.optJSONArray(i)?.let { it.optString(0) to it.optString(1) } }
                        if (!similar.containsKey(k)) similar[k] = e.optLong("at") to list
                    }
                }
                root.optJSONObject("impressions")?.let { o ->
                    o.keys().forEach { id ->
                        val a = o.optJSONArray(id) ?: return@forEach
                        impressions[id] = Impression(a.optInt(0), a.optLong(1))
                    }
                }
                root.optJSONArray("seen")?.let { a -> for (i in 0 until a.length()) seen.add(a.optString(i)) }
                root.optJSONArray("logged")?.let { a -> for (i in 0 until a.length()) logged.add(a.optString(i)) }
                root.optJSONArray("opened")?.let { a -> for (i in 0 until a.length()) openedInList.add(a.optString(i)) }
                dislikes = DislikeCounts.fromJson(root.optJSONArray("dislikes"))
                root.optJSONObject("features")?.let { o ->
                    o.keys().forEach { id ->
                        val f = o.optJSONObject(id) ?: return@forEach
                        itemFeatures[id] = f.keys().asSequence().associateWith { f.optDouble(it) }
                    }
                }
            }
            _state.update {
                it.copy(
                    items = items,
                    refreshedAt = root.optLong("at"),
                    generation = root.optInt("gen")
                )
            }
        } catch (_: Exception) {
            // A damaged file only means starting from an empty list.
        }
    }

    /** The places of the saved list ("places"; a file from before them: page 0, in order). Under `this`. */
    private fun readPlaces(root: JSONObject, ids: List<String>) {
        val o = root.optJSONObject("places")
        if (o == null) {
            ids.forEachIndexed { i, id -> places[id] = Place(0, i) }
            return
        }
        page = root.optInt("page")
        o.keys().forEach { id ->
            val a = o.optJSONArray(id) ?: return@forEach
            places[id] = Place(a.optInt(0), a.optInt(1))
        }
    }

    fun isStale(now: Long = System.currentTimeMillis()): Boolean =
        now - _state.value.refreshedAt > REFRESH_AFTER_MS

    /** YouTube Music's queue after [seed], as the page reported it (used by the next lists). */
    fun addQueue(seed: String, items: List<MusicSong>) {
        if (seed.isBlank() || items.isEmpty()) return
        synchronized(this) {
            upNext[seed] = Cached(System.currentTimeMillis(), items.take(MAX_QUEUE))
            if (upNext.size > MAX_QUEUES) {
                upNext.entries.sortedBy { it.value.at }.take(upNext.size - MAX_QUEUES).map { it.key }.forEach { upNext.remove(it) }
            }
            saved.changed()
        }
    }

    /**
     * Songs YouTube lists with [videoId]: its Up next and related lists, and the other Up next
     * lists it is in (for downloaded songs to play when the connection is gone).
     */
    fun listedWith(videoId: String): Set<String> = synchronized(this) {
        if (videoId.isBlank()) return emptySet()
        val out = HashSet<String>()
        upNext[videoId]?.items?.mapTo(out) { it.videoId }
        related[videoId]?.items?.mapTo(out) { it.videoId }
        upNext.values.filter { c -> c.items.any { it.videoId == videoId } }.forEach { c -> c.items.mapTo(out) { it.videoId } }
        out.remove(videoId)
        out
    }

    /** Makes a new list ([force]: even if the current one is recent). */
    suspend fun refresh(force: Boolean) = withContext(Dispatchers.IO) {
        load()
        val now = System.currentTimeMillis()
        if (!force && !due(now) && _state.value.items.isNotEmpty()) return@withContext
        if (!mutex.tryLock()) return@withContext
        try {
            _state.update { it.copy(refreshing = true) }
            commitImpressions(now)
            val inputs = readInputs(now)
            val random = Random(now)
            val tally = Tally()
            val seeds = MusicForYouRule.seedsToFetch(inputs.pool, { fresh(related, it, now, LIST_TTL_MS) }, MusicForYouRule.RELATED_FETCHES_PER_REFRESH, random)
            fetchInto(related, seeds.map { it.videoId }, now, tally) { id -> relatedOf(id) }
            fetchRelatedPages(inputs, now)
            val similarIds = similarOf(inputs, now)
            fetchInto(artists, (inputs.follow + similarIds).filter { !fresh(artists, it, now, ARTIST_TTL_MS) }, now, null) { id -> uploadsOf(id) }
            val ranked = MusicForYouRule.rank(candidates(inputs, now, similarIds), inputs.signals, inputs.pool, now)
            val items = MusicForYouRule.order(learned(ranked.songs, now, random), random, shares = ranked.shares)
            rememberFeatures(ranked.songs, items, fresh = true)
            rememberPlaces(items, fresh = true, from = 0)
            val byId = ranked.songs.associateBy { it.song.videoId }
            val first = items.take(32).mapNotNull { byId[it.videoId] }
            // Counts only (no titles or names): artists a dislike lowers, and those left out of C and S.
            val disliked = inputs.signals.dislikedArtists
            val counts = DislikeCounts(disliked.size, MusicForYouRule.leftOutByDislikes(disliked).size)
            dislikes = counts
            android.util.Log.i(
                "StreamShield",
                "Quick picks: ${items.size} songs of ${ranked.songs.size}; interests ${ranked.shares.size}; similar artists ${similarIds.size}; " +
                    "disliked artists ${counts.lowered} lowered, ${counts.leftOut} left out; " +
                    "first 32: ${first.count { it.newArtist }} new artist, by source " + first.groupingBy { it.song.source.name.lowercase() }.eachCount()
            )
            prune(inputs, now)
            _state.value = State(
                items = items,
                refreshedAt = now,
                generation = _state.value.generation + 1,
                note = noteFor(tally, items.isEmpty())
            )
            saved.changed()
            save()
        } catch (_: Exception) {
            _state.update { it.copy(refreshing = false, note = "Could not update this list. Pull down to try again.") }
        } finally {
            _state.update { it.copy(refreshing = false) }
            mutex.unlock()
        }
    }

    /** End of the list reached: fetch a few more related lists and add the songs not yet listed. */
    suspend fun extend() = withContext(Dispatchers.IO) {
        load()
        val current = _state.value
        if (current.items.isEmpty() || current.endReached || current.refreshing) return@withContext
        if (!mutex.tryLock()) return@withContext
        try {
            _state.update { it.copy(extending = true) }
            val now = System.currentTimeMillis()
            val inputs = readInputs(now)
            val random = Random(now)
            val seeds = MusicForYouRule.seedsToFetch(inputs.pool, { fresh(related, it, now, LIST_TTL_MS) }, MusicForYouRule.RELATED_FETCHES_PER_EXTEND, random)
            fetchInto(related, seeds.map { it.videoId }, now, null) { id -> relatedOf(id) }
            val listed = _state.value.items
            val ranked = MusicForYouRule.rank(candidates(inputs, now, similarOf(inputs, now)), inputs.signals, inputs.pool, now)
            val more = MusicForYouRule.order(learned(ranked.songs, now, random), random, listed = listed, max = EXTEND_MAX, shares = ranked.shares)
            rememberFeatures(ranked.songs, more, fresh = false)
            rememberPlaces(more, fresh = false, from = listed.size)
            prune(inputs, now)
            _state.update { it.copy(items = listed + more, endReached = more.isEmpty()) }
            saved.changed()
            save()
        } catch (_: Exception) {
            _state.update { it.copy(endReached = true) }
        } finally {
            _state.update { it.copy(extending = false) }
            mutex.unlock()
        }
    }

    /**
     * Songs that were on screen (counted as shown when the next list is made, except songs opened
     * from this list).
     */
    fun markSeen(videoIds: Collection<String>) {
        val now = System.currentTimeMillis()
        val state = _state.value
        synchronized(this) {
            if (seen.addAll(videoIds.filter { it !in openedInList })) saved.changed()
            for (id in videoIds) {
                if (!logged.add(id)) continue
                saved.changed()
                val index = state.items.indexOfFirst { it.videoId == id }
                if (index < 0) continue
                val s = state.items[index]
                // Its place when its page was made, not where it is now (removals move it).
                val p = places[id]
                log.shown(
                    id, now, state.generation, p?.place ?: index, itemFeatures[id].orEmpty(), s.title, s.artist,
                    page = p?.page ?: -1, channelKey = s.artistKey
                )
            }
        }
    }

    /**
     * A song opened from the music home ([surface]: Quick picks, [RecLog.SURFACE_QUICK_PICKS], or
     * another shelf): it was not skipped. A song of the list is logged with its list, page, place
     * and the shelf it was tapped on.
     */
    fun opened(videoId: String, surface: String = RecLog.SURFACE_QUICK_PICKS) {
        val state = _state.value
        val fromList = state.items.any { it.videoId == videoId }
        val p = synchronized(this) {
            seen.remove(videoId)
            if (fromList) openedInList.add(videoId)
            impressions.remove(videoId)
            saved.changed()
            places[videoId]
        }
        if (fromList) log.opened(videoId, System.currentTimeMillis(), state.generation, p?.page ?: -1, p?.place ?: -1, surface)
    }

    /** What Quick picks showed and what was opened (for learning and Settings' numbers). */
    fun readLog(since: Long): Pair<List<RecLog.Shown>, List<RecLog.Opened>> = log.read(since)

    /**
     * With the watch history: the log of what was shown and opened (and its titles,
     * [RecTitleLog]), and what was learned, go too.
     */
    fun clearLog() {
        log.clear()
        learner.clear()
    }

    /**
     * Another device cleared the history before [time] (ms): the log from before it goes, and
     * what was learned is fitted again from what is left (IO thread).
     */
    fun clearLogBefore(time: Long) {
        log.clearBefore(time)
        learner.clear()
    }

    /**
     * The last week of Quick picks, what its ranking learned and how dislikes acted on the last
     * list, for Settings (IO thread).
     */
    suspend fun stats(now: Long = System.currentTimeMillis()): RecStats = withContext(Dispatchers.IO) {
        load()
        learner.stats(log, now).copy(dislikes = dislikes)
    }

    /** The learned ranking's scores once it has learned enough (see [ForYouRepository]); else the rule's. */
    private suspend fun learned(scored: List<ScoredSong>, now: Long, random: Random): List<ScoredSong> {
        val model = learner.current(log, now)
        val scores = learner.scores(model, scored.associate { it.song.videoId to it.features }, random) ?: return scored
        return scored.map { s -> s.copy(score = scores[s.song.videoId] ?: s.score) }
    }

    private fun rememberFeatures(scored: List<ScoredSong>, listed: List<MusicSong>, fresh: Boolean) {
        val ids = listed.mapTo(HashSet()) { it.videoId }
        synchronized(this) {
            if (fresh) {
                itemFeatures.clear()
                logged.clear()
                openedInList.clear()
            }
            scored.forEach { if (it.song.videoId in ids) itemFeatures[it.song.videoId] = it.features }
        }
    }

    /** A new list ([fresh], page 0) or the next page: each song's page and place ([from] + index). */
    private fun rememberPlaces(listed: List<MusicSong>, fresh: Boolean, from: Int) = synchronized(this) {
        if (fresh) {
            places.clear()
            page = 0
        } else {
            if (listed.isEmpty()) return@synchronized
            page++
        }
        listed.forEachIndexed { i, s -> places[s.videoId] = Place(page, from + i) }
    }

    /** Writes what was shown and the queues kept, if they changed (e.g. when the app goes to the background). */
    suspend fun persist() = withContext(Dispatchers.IO) {
        if (loaded || saved.dirty) {
            load()
            save()
        }
        log.flush()
    }

    /** "Not interested" or a dislike: drop it now (the rule leaves it out from then on). */
    suspend fun remove(videoId: String) = withContext(Dispatchers.IO) {
        _state.update { s -> s.copy(items = s.items.filterNot { it.videoId == videoId }) }
        saved.changed()
        save()
    }

    // ---- building ---------------------------------------------------------------------------

    private fun commitImpressions(now: Long) {
        synchronized(this) {
            val window = MusicForYouRule.IMPRESSION_DAYS * DAY_MS
            impressions.entries.removeAll { now - it.value.lastAt > window }
            for (id in seen) {
                val count = impressions[id]?.count ?: 0
                impressions[id] = Impression(count + 1, now)
            }
            seen.clear()
            saved.changed()
        }
    }

    private suspend fun readInputs(now: Long): Inputs {
        val dao = StreamShieldDatabase.getInstance(context).libraryDao()
        val videos = dao.allVideos().associateBy { it.videoId }
        val entries = dao.allWatchEntries().associateBy { it.videoId }
        val playlists = dao.allPlaylists()
        val playlistItems = dao.allPlaylistItems()
        val likedId = playlists.firstOrNull { it.builtIn == BuiltInPlaylist.LIKED.name }?.id
        val liked = playlistItems.filter { it.playlistId == likedId }.map { it.videoId }.toSet()
        val saved = playlistItems.filter { it.playlistId != likedId }.map { it.videoId }.toSet()
        val addedAt = playlistItems.groupBy { it.videoId }.mapValues { (_, list) -> list.maxOf { it.addedAt } }
        val feedback = dao.allFeedback()
        // Target id -> when it was given (dislikes and "Not interested" fade with age).
        fun given(type: FeedbackType): Map<String, Long> = feedback.filter { it.type == type.name }.associate { it.targetId to it.at }
        val notInterested = given(FeedbackType.NOT_INTERESTED)
        val disliked = given(FeedbackType.DISLIKED)
        // Hidden channels, and the artists they belong to (songs often come from "- Topic" channels).
        val hiddenIds = given(FeedbackType.HIDE_CHANNEL).keys
        val hiddenChannels = hiddenIds + videos.values.filter { it.channelId in hiddenIds }
            .map { MusicForYouRule.artistKey(it.channelName, it.channelId) }.filter { it.isNotBlank() }
        // Listened = time actually played (the play log of the last 90 days, through its index),
        // else the furthest point reached.
        val log90 = StreamShieldDatabase.getInstance(context).offlineDao()
        val playsFrom = now - ForYouRule.PLAY_LOG_DAYS * DAY_MS
        val listened = log90.listenedTotalsSince(playsFrom).associateBy { it.videoId }
        // Plays interrupted or stalled in their first 30 s: not skips.
        val troubled = log90.troubledSince(now - ForYouRule.QUICK_EXIT_DAYS * DAY_MS).toHashSet()
        fun allRead(id: String) = (entries[id]?.firstWatchedAt ?: 0L) >= playsFrom

        val plays = (entries.keys + liked + saved).mapNotNull { id ->
            val v = videos[id] ?: return@mapNotNull null
            val e = entries[id]
            if (!v.isMusic && e?.isMusic != true) return@mapNotNull null
            val l = listened[id]
            SongPlay(
                videoId = id,
                channelId = v.channelId,
                artist = v.channelName,
                listenedFraction = if (e == null) 0f else ForYouRule.watchedFraction(
                    l?.listenedSec ?: 0, e.durationSec.takeIf { it > 0 } ?: l?.durationSec ?: 0, e.watchedFraction, l != null, allRead(id)
                ),
                lastPlayedAt = maxOf(e?.lastWatchedAt ?: 0L, addedAt[id] ?: 0L),
                playCount = e?.playCount ?: 0,
                liked = id in liked,
                saved = id in saved
            )
        }
        // Songs by artist key, with what to keep of each (e.g. when it was disliked).
        fun <T> byArtist(ids: Collection<String>, value: (String) -> T): Map<String, List<T>> {
            val out = HashMap<String, MutableList<T>>()
            for (id in ids) {
                val v = videos[id] ?: continue
                val key = MusicForYouRule.artistKey(v.channelName, v.channelId)
                if (key.isNotBlank()) out.getOrPut(key) { ArrayList() }.add(value(id))
            }
            return out
        }
        val dislikedArtists = byArtist(disliked.keys) { disliked.getValue(it) }
        // Skipped at once (only songs the play log knows), as Home's quick exits.
        val skipped = plays.filter { p ->
            val l = listened[p.videoId] ?: return@filter false
            val e = entries[p.videoId] ?: return@filter false
            ForYouRule.isQuickExit(
                l.listenedSec, p.listenedFraction, e.lastWatchedAt, p.liked, p.saved, now,
                interrupted = p.videoId in troubled, allPlaysRead = allRead(p.videoId)
            )
        }.mapTo(HashSet()) { it.videoId }
        val signals = MusicSignals(
            plays = plays,
            dislikedArtists = dislikedArtists,
            notInterestedArtists = byArtist(notInterested.keys) { notInterested.getValue(it) },
            skippedArtists = byArtist(skipped) { it }.mapValues { it.value.size },
            impressions = synchronized(this) { HashMap(impressions) },
            excludedIds = notInterested.keys + disliked.keys + skipped,
            hiddenChannels = hiddenChannels
        )
        val own = MusicForYouRule.seedPool(plays, now)
        val pool = MusicForYouRule.withNewListenerSeeds(own, if (own.size < MusicForYouRule.MIN_SEEDS) starterSongs(now) else emptyList(), now)
        val follow = MusicForYouRule.followedArtists(plays, hiddenChannels, dislikedArtists, now)
        val known = HashSet<String>()
        plays.forEach { p ->
            if (p.artistKey.isNotBlank()) known += p.artistKey
            if (p.channelId.isNotBlank()) known += p.channelId
        }
        known += follow
        known += hiddenChannels
        // One dislike may be about that song only: an artist stays a possible suggestion until two.
        known += MusicForYouRule.leftOutByDislikes(dislikedArtists)
        return Inputs(signals, pool, follow, known)
    }

    private fun candidates(inputs: Inputs, now: Long, similarIds: List<String>): MusicCandidates = synchronized(this) {
        fun usable(c: Cached?, keep: Long) = c != null && now - c.at <= keep
        val seeds = inputs.pool.map { it.first.videoId }
        MusicCandidates(
            upNext = seeds.mapNotNull { id -> upNext[id]?.takeIf { usable(it, KEEP_QUEUES_MS) }?.let { id to it.items } }.toMap(),
            // The radio and the Related page's songs, taking turns (both are YouTube Music's own).
            related = seeds.mapNotNull { id ->
                val radio = related[id]?.takeIf { usable(it, KEEP_LISTS_MS) }?.items.orEmpty()
                val also = alsoLike[id]?.takeIf { usable(it, KEEP_PAGES_MS) }?.items.orEmpty()
                interleave(radio, also).takeIf { it.isNotEmpty() }?.let { id to it }
            }.toMap(),
            artistUploads = inputs.follow.flatMap { id -> artists[id]?.takeIf { usable(it, KEEP_LISTS_MS) }?.items.orEmpty() },
            similarUploads = similarIds.flatMap { id -> artists[id]?.takeIf { usable(it, KEEP_LISTS_MS) }?.items.orEmpty() }
        )
    }

    private fun <T> interleave(a: List<T>, b: List<T>): List<T> {
        val out = ArrayList<T>(a.size + b.size)
        for (i in 0 until maxOf(a.size, b.size)) {
            a.getOrNull(i)?.let(out::add)
            b.getOrNull(i)?.let(out::add)
        }
        return out
    }

    /**
     * The Related pages of up to [MusicForYouRule.RELATED_PAGES] of the strongest seeds without a
     * recent one (a week), whose radio named the page.
     */
    private suspend fun fetchRelatedPages(inputs: Inputs, now: Long) {
        val pages = synchronized(this) {
            inputs.pool.map { it.first.videoId }
                .filter { id -> relatedPages[id]?.isNotBlank() == true && (alsoLike[id]?.let { now - it.at >= KEEP_PAGES_MS } ?: true) }
                .take(MusicForYouRule.RELATED_PAGES)
                .associateWith { relatedPages.getValue(it) }
        }
        if (pages.isEmpty()) return
        coroutineScope {
            pages.map { (seed, browseId) ->
                async {
                    try {
                        val r = YouTubeMusicHome.related(browseId)
                        android.util.Log.i("StreamShield", "related page (light): $seed, ${r.songs.size} songs, ${r.artists.size} artists")
                        synchronized(this@MusicForYouRepository) {
                            alsoLike[seed] = Cached(now, r.songs.filter { it.videoId != seed })
                            similar[seed] = now to r.artists
                            saved.changed()
                        }
                    } catch (e: Exception) {
                        android.util.Log.w("StreamShield", "related page failed: ${e.javaClass.simpleName}")
                    }
                }
            }.awaitAll()
        }
    }

    /** Similar artists (channel ids) from the seeds' Related pages at hand. */
    private fun similarOf(inputs: Inputs, now: Long): List<String> = synchronized(this) {
        val lists = inputs.pool.mapNotNull { (seed, _) ->
            similar[seed.videoId]?.takeIf { now - it.first <= KEEP_PAGES_MS }?.let { seed.videoId to it.second }
        }.toMap()
        MusicForYouRule.similarArtists(lists, inputs.pool.associate { it.first.videoId to it.second }, inputs.knownArtists)
    }

    /**
     * A new list is due: the current one is older than [REFRESH_AFTER_MS], or older than
     * [KEEP_UP_MS] and a song was played (at least halfway) since it was made.
     */
    private suspend fun due(now: Long): Boolean {
        if (isStale(now)) return true
        val at = _state.value.refreshedAt
        if (now - at < KEEP_UP_MS) return false
        val played = StreamShieldDatabase.getInstance(context).libraryDao().latestWatchedAt(music = true) ?: 0L
        return played > at
    }

    private fun fresh(cache: HashMap<String, Cached>, key: String, now: Long, ttl: Long): Boolean =
        synchronized(this) { cache[key]?.let { now - it.at < ttl } ?: false }

    /** Fetches lists in parallel (3 at a time); a failure keeps the older list. */
    private suspend fun fetchInto(
        cache: HashMap<String, Cached>,
        keys: List<String>,
        now: Long,
        tally: Tally?,
        load: suspend (String) -> List<MusicSong>
    ) {
        if (keys.isEmpty()) return
        val semaphore = Semaphore(PARALLEL_FETCHES)
        coroutineScope {
            keys.distinct().map { key ->
                async {
                    semaphore.withPermit {
                        synchronized(this@MusicForYouRepository) { tally?.let { it.attempted++ } }
                        try {
                            val list = load(key)
                            synchronized(this@MusicForYouRepository) {
                                cache[key] = Cached(now, list)
                                saved.changed()
                            }
                        } catch (e: Exception) {
                            synchronized(this@MusicForYouRepository) {
                                tally?.let {
                                    it.failed++
                                    if (e is ReCaptchaException) it.captcha = true
                                }
                            }
                        }
                    }
                }
            }.awaitAll()
        }
    }

    /**
     * A new listener's first songs: YouTube Music's home songs, and when those are fewer than
     * [MusicForYouRule.NEW_LISTENER_SEEDS] (the signed-out home starts with playlists), the
     * first songs of its first [STARTER_PLAYLISTS] playlists, taking turns.
     */
    private fun starterSongs(now: Long): List<MusicSong> {
        val home = homeSongs()
        if (home.size >= MusicForYouRule.NEW_LISTENER_SEEDS) return home
        val cached = starterSongs?.takeIf { now - it.at < LIST_TTL_MS && it.items.isNotEmpty() }
        val fromLists = cached?.items ?: run {
            val lists = homePlaylists().take(STARTER_PLAYLISTS).map { id ->
                try {
                    YouTubeMusicHome.playlistSongs(id)
                } catch (e: Exception) {
                    android.util.Log.w("StreamShield", "playlist for a new listener failed: ${e.javaClass.simpleName}")
                    emptyList()
                }
            }
            val mixed = ArrayList<MusicSong>()
            for (i in 0 until (lists.maxOfOrNull { it.size } ?: 0)) lists.forEach { l -> l.getOrNull(i)?.let(mixed::add) }
            if (mixed.isNotEmpty()) starterSongs = Cached(now, mixed)
            mixed
        }
        return (home + fromLists).distinctBy { it.videoId }
    }

    /** YouTube Music's radio for a song; NewPipe's related list if that fails. */
    private fun relatedOf(videoId: String): List<MusicSong> {
        val radio = try {
            YouTubeMusicHome.radio(videoId).also { r ->
                if (r.relatedPage.isNotBlank()) synchronized(this) { relatedPages[videoId] = r.relatedPage }
            }.songs
        } catch (e: Exception) {
            android.util.Log.w("StreamShield", "radio (light) failed, using NewPipe: ${e.javaClass.simpleName}")
            emptyList()
        }
        return radio.ifEmpty {
            NewPipeSupport.relatedVideos(NewPipeSupport.streamInfo(videoId)).map {
                MusicSong(it.videoId, it.title, it.channelName, it.channelId, it.durationSec, it.viewCount, 0L, it.isShort, MusicSource.RELATED)
            }
        }
    }

    private suspend fun uploadsOf(channelId: String): List<MusicSong> {
        val feed = feeds.fetch(channelId) ?: throw IllegalStateException("feed unavailable")
        return feed.items.map {
            MusicSong(it.videoId, it.title, it.channelName.ifBlank { feed.channelName }, it.channelId, 0, it.viewCount, it.publishedAt, it.isShort, MusicSource.ARTIST)
        }
    }

    /** Keeps the lists to what the next refreshes can use. */
    private fun prune(inputs: Inputs, now: Long) = synchronized(this) {
        val poolIds = inputs.pool.map { it.first.videoId }.toSet()
        related.entries.removeAll { it.key !in poolIds || now - it.value.at > KEEP_LISTS_MS }
        upNext.entries.removeAll { now - it.value.at > KEEP_QUEUES_MS }
        relatedPages.keys.retainAll(poolIds)
        alsoLike.entries.removeAll { it.key !in poolIds || now - it.value.at > KEEP_PAGES_MS }
        similar.entries.removeAll { it.key !in poolIds || now - it.value.first > KEEP_PAGES_MS }
        val followKeep = inputs.follow.toSet() + similarOf(inputs, now)
        artists.entries.removeAll { it.key !in followKeep }
    }

    private fun noteFor(tally: Tally, empty: Boolean): String {
        if (tally.attempted == 0 || tally.failed < tally.attempted || !empty) return ""
        return if (tally.captcha) "YouTube asked for a check, so related songs could not be loaded."
        else "Related songs could not be loaded from YouTube right now."
    }

    // ---- storage ----------------------------------------------------------------------------

    /** Writes the file when something in it changed and it differs from the last write ([SavedFile]). */
    private fun save() {
        log.flush()
        // Taken before the snapshot: a change made while it is made is written by the next save.
        val count = saved.begin() ?: return
        try {
            val root = JSONObject()
                .put("v", 1)
                .put("at", _state.value.refreshedAt)
                .put("gen", _state.value.generation)
                .put("items", songsJson(_state.value.items))
            dislikes?.let { root.put("dislikes", it.toJson()) }
            synchronized(this) {
                root.put("page", page)
                root.put("places", JSONObject().apply {
                    places.forEach { (id, p) -> put(id, JSONArray().put(p.page).put(p.place)) }
                })
                root.put("upNext", cacheJson(upNext))
                root.put("related", cacheJson(related))
                root.put("artists", cacheJson(artists))
                root.put("alsoLike", cacheJson(alsoLike))
                root.put("relatedPages", JSONObject(relatedPages as Map<*, *>))
                root.put("similar", JSONObject().apply {
                    similar.forEach { (k, v) ->
                        put(k, JSONObject().put("at", v.first).put("a", JSONArray().apply { v.second.forEach { put(JSONArray().put(it.first).put(it.second)) } }))
                    }
                })
                root.put("impressions", JSONObject().apply {
                    impressions.forEach { (id, i) -> put(id, JSONArray().put(i.count).put(i.lastAt)) }
                })
                root.put("seen", JSONArray(seen.toList()))
                root.put("logged", JSONArray(logged.toList()))
                root.put("opened", JSONArray(openedInList.toList()))
                root.put("features", JSONObject().apply {
                    itemFeatures.forEach { (id, f) -> put(id, JSONObject(f.mapValues { (_, v) -> if (v.isFinite()) Math.round(v * 1000) / 1000.0 else 0.0 })) }
                })
            }
            // persist() can run while a refresh saves: the newer snapshot wins.
            saved.write(count, root.toString())
        } catch (_: Exception) {
            // Not written: still marked changed, so the next save tries again.
        }
    }

    private fun cacheJson(cache: HashMap<String, Cached>): JSONObject = JSONObject().apply {
        cache.forEach { (key, c) -> put(key, JSONObject().put("at", c.at).put("items", songsJson(c.items))) }
    }

    private fun readCache(o: JSONObject?, into: HashMap<String, Cached>) {
        o ?: return
        o.keys().forEach { key ->
            val entry = o.optJSONObject(key) ?: return@forEach
            val at = entry.optLong("at")
            // A queue the page reported before the file was read is newer.
            if ((into[key]?.at ?: -1L) < at) into[key] = Cached(at, songsFrom(entry.optJSONArray("items")))
        }
    }

    private fun songsJson(list: List<MusicSong>): JSONArray = JSONArray().apply {
        list.forEach { s ->
            put(
                JSONObject()
                    .put("id", s.videoId)
                    .put("title", s.title)
                    .put("artist", s.artist)
                    .put("channelId", s.channelId)
                    .put("dur", s.durationSec)
                    .put("views", s.viewCount)
                    .put("pub", s.publishedAt)
                    .put("short", s.isShort)
                    .put("src", s.source.name)
            )
        }
    }

    private fun songsFrom(array: JSONArray?): List<MusicSong> {
        if (array == null) return emptyList()
        val out = ArrayList<MusicSong>(array.length())
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isBlank()) continue
            out.add(
                MusicSong(
                    videoId = id,
                    title = o.optString("title"),
                    artist = o.optString("artist"),
                    channelId = o.optString("channelId"),
                    durationSec = o.optInt("dur"),
                    viewCount = o.optLong("views"),
                    publishedAt = o.optLong("pub"),
                    isShort = o.optBoolean("short"),
                    source = MusicSource.entries.firstOrNull { it.name == o.optString("src") } ?: MusicSource.UP_NEXT
                )
            )
        }
        return out
    }

    companion object {
        private const val FILE_NAME = "music_for_you.json"
        private const val DAY_MS = 24L * 60 * 60 * 1000
        /** Opening the Music tab makes a new list when the current one is older than this. */
        const val REFRESH_AFTER_MS = 4L * 60 * 60 * 1000
        /** A related list is fetched again after this. */
        private const val LIST_TTL_MS = DAY_MS
        /** A new listener's first songs come from this many of the home's playlists. */
        private const val STARTER_PLAYLISTS = 2
        /** A followed artist's uploads are fetched again after this. */
        private const val ARTIST_TTL_MS = 6L * 60 * 60 * 1000
        /** A song's Related page is read again after this (and used this long). */
        private const val KEEP_PAGES_MS = 7 * DAY_MS
        /** After listening, a list older than this is made again when the tab shows. */
        private const val KEEP_UP_MS = 45L * 60 * 1000
        /** Related lists and uploads older than this are no longer used. */
        private const val KEEP_LISTS_MS = 7 * DAY_MS
        /** YouTube Music queues are kept this long (they cost nothing to get). */
        private const val KEEP_QUEUES_MS = 30 * DAY_MS
        private const val MAX_QUEUES = 100
        private const val MAX_QUEUE = 50
        private const val EXTEND_MAX = 100
        private const val PARALLEL_FETCHES = 3

        /** Parses a queue reported by the page: {seed, list, items: [{id, title, artist, channelId, dur}]}. */
        fun parseQueue(json: String): Pair<String, List<MusicSong>>? = try {
            val o = JSONObject(json)
            val seed = o.optString("seed")
            val array = o.optJSONArray("items") ?: JSONArray()
            val items = (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                val id = item.optString("id")
                if (!VIDEO_ID.matches(id)) return@mapNotNull null
                MusicSong(id, item.optString("title"), item.optString("artist"), item.optString("channelId"), item.optInt("dur"), 0L, 0L, false, MusicSource.UP_NEXT)
            }
            if (VIDEO_ID.matches(seed) && items.isNotEmpty()) seed to items else null
        } catch (_: Exception) {
            null
        }

        private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")
    }
}

package com.example.recommend

import android.content.Context
import com.example.data.BuiltInPlaylist
import com.example.data.FeedbackType
import com.example.data.StreamShieldDatabase
import com.example.data.SubscriptionFeedClient
import com.example.download.NewPipeSupport
import com.example.download.RelatedVideo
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
 * Builds the Home tab's "For you" list with [ForYouRule]: reads the local library, keeps the
 * related lists the player page hands over ([addRelated], no requests), fetches YouTube lists
 * (related videos and related of related: [RelatedLists], one light request each, NewPipe
 * Extractor if that fails; searches: NewPipe; uploads of watched channels: RSS) within a small
 * budget per refresh, caches them, and keeps the result,
 * the cache and what was shown in a file so Home shows the last list at once on the next start.
 *
 * A list (generation) is ordered once per refresh; Home shows it page by page and asks for
 * more ([extend]) at the end. Videos that were on screen in For you ([markSeen]; not Home's
 * other chips) count as shown when the next list is made. Each video's page (0 = the refresh,
 * 1.. = each "load more") and place when it was listed go to the log with it, and with its
 * opening. The file is written only when something in it changed.
 *
 * [database] is the app's database (tests give one of their own).
 */
class ForYouRepository(
    private val context: Context,
    private val database: () -> StreamShieldDatabase = { StreamShieldDatabase.getInstance(context) }
) {

    /** A listed video's page (0 = the refresh, 1.. = each "load more") and its place then. */
    private data class Place(val page: Int, val place: Int)

    data class State(
        val items: List<ForYouVideo> = emptyList(),
        val refreshedAt: Long = 0L,
        /** Increases with every new list (Home starts again at the top). */
        val generation: Int = 0,
        val refreshing: Boolean = false,
        /** Loading more at the end of the list. */
        val extending: Boolean = false,
        /** Nothing more to add until the next refresh. */
        val endReached: Boolean = false,
        /** A short note when part of the list could not be loaded. */
        val note: String = ""
    )

    private data class Cached(val at: Long, val items: List<ForYouVideo>)

    /** What the rule needs from the library, read once per refresh. */
    private class Inputs(
        val user: UserSignals,
        val uploads: List<ForYouVideo>,
        val pool: List<Pair<WatchSignal, Double>>,
        val searches: List<String>,
        val follow: List<String>,
        /** Channels that are not new: watched, subscribed, hidden, 2 or more videos disliked. */
        val knownChannels: Set<String>,
        /** Your strongest topics (this week's videos are searched for them). */
        val topics: List<String>
    )

    /** Fetch results of one refresh, for the note. */
    private class Tally {
        var attempted = 0
        var failed = 0
        var captcha = false
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val mutex = Mutex()
    /** The saved state: written only when something in it changed ([SavedFile.changed]). */
    private val saved = SavedFile(context.filesDir, FILE_NAME)
    private val file: File get() = saved.file
    private val feeds = SubscriptionFeedClient()

    // Guarded by `this`.
    private val related = HashMap<String, Cached>()
    private val deep = HashMap<String, Cached>()
    private val searches = HashMap<String, Cached>()
    private val channels = HashMap<String, Cached>()
    /** Topic -> this week's videos for it. */
    private val freshLists = HashMap<String, Cached>()
    private val impressions = HashMap<String, Impression>()
    /** Videos on screen in the current list. */
    private val seen = HashSet<String>()
    /** Videos whose related list came from the page, oldest first (kept even when not seeds). */
    private val pageLists = LinkedHashSet<String>()
    /** The current list's videos: what their scores were made of (for the log). */
    private val itemFeatures = HashMap<String, Map<String, Double>>()
    /** Videos of the current list already logged as shown. */
    private val logged = HashSet<String>()
    /**
     * Videos of the current list opened from Home: not counted as shown again when Home reports
     * them on screen once more (it leaves the composition behind an open video and reports
     * everything again when it comes back).
     */
    private val openedInList = HashSet<String>()
    /** The current list's videos: their page and place when listed (for the log). */
    private val places = HashMap<String, Place>()
    /** The current list's last page. */
    private var page = 0
    private val log = RecLog(context, RecLog.HOME_FILE)
    private val learner = RecLearner(context, RecRanker.home(), RecLearner.HOME_FILE, music = false)

    @Volatile
    private var loaded = false

    /** How dislikes acted on the last list made (Settings; kept in the file); null before one. */
    @Volatile
    internal var dislikes: DislikeCounts? = null
        private set

    /** Your strongest topics, strongest first (Home's topic chips; set by the ViewModel). */
    @Volatile
    var topics: () -> List<String> = { emptyList() }

    /** Reads the saved state (once). */
    suspend fun load() = withContext(Dispatchers.IO) {
        if (loaded) return@withContext
        synchronized(this@ForYouRepository) {
            if (loaded) return@withContext
            loaded = true
        }
        try {
            if (!file.exists()) return@withContext
            val text = file.readText()
            val root = JSONObject(text)
            val items = videosFrom(root.optJSONArray("items"))
            saved.read(text)
            synchronized(this@ForYouRepository) {
                readPlaces(root, items.map { it.videoId })
                readCache(root.optJSONObject("related"), related)
                readCache(root.optJSONObject("deep"), deep)
                readCache(root.optJSONObject("searches"), searches)
                readCache(root.optJSONObject("channels"), channels)
                readCache(root.optJSONObject("fresh"), freshLists)
                root.optJSONObject("impressions")?.let { o ->
                    o.keys().forEach { id ->
                        val a = o.optJSONArray(id) ?: return@forEach
                        impressions[id] = Impression(a.optInt(0), a.optLong(1))
                    }
                }
                root.optJSONArray("seen")?.let { a -> for (i in 0 until a.length()) seen.add(a.optString(i)) }
                root.optJSONArray("pageLists")?.let { a -> for (i in 0 until a.length()) pageLists.add(a.optString(i)) }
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

    /**
     * A new list is due: the current one is older than [REFRESH_AFTER_MS], or older than
     * [KEEP_UP_MS] and a video was watched (at least halfway) since it was made, so Home takes in
     * what was just watched, as YouTube's does.
     */
    private suspend fun due(now: Long): Boolean {
        if (isStale(now)) return true
        val at = _state.value.refreshedAt
        if (now - at < KEEP_UP_MS) return false
        val watched = database().libraryDao().latestWatchedAt(music = false) ?: 0L
        return watched > at
    }

    /**
     * Makes a new list ([force]: even if the current one is recent). [starred] are the starred
     * channel ids. Returns at once if a refresh is already running.
     */
    suspend fun refresh(starred: Set<String>, force: Boolean) = withContext(Dispatchers.IO) {
        load()
        val now = System.currentTimeMillis()
        if (!force && !due(now)) return@withContext
        if (!mutex.tryLock()) return@withContext
        try {
            _state.update { it.copy(refreshing = true) }
            commitImpressions(now)
            val inputs = readInputs(starred, now)
            val random = Random(now)
            val tally = Tally()

            val seeds = ForYouRule.seedsToFetch(inputs.pool, { fresh(related, it, now, LIST_TTL_MS) }, ForYouRule.SEED_FETCHES_PER_REFRESH, random)
            fetchInto(related, seeds.map { it.videoId }, now, tally) { id -> relatedOf(id, ForYouSource.RELATED) }
            val neighbours = neighboursOf(inputs, now)
            fetchInto(channels, (inputs.follow + neighbours).filter { !fresh(channels, it, now, CHANNEL_TTL_MS) }, now, null) { id -> uploadsOf(id) }
            inputs.searches.firstOrNull { !fresh(searches, it, now, LIST_TTL_MS) }?.let { q ->
                fetchInto(searches, listOf(q), now, null) { query -> resultsOf(query) }
            }
            fetchInto(freshLists, inputs.topics.filter { !fresh(freshLists, it, now, FRESH_TTL_MS) }, now, null) { q -> thisWeekOf(q) }
            val ranked = scoreWithDeep(inputs, now, tally, ForYouRule.DEEP_FETCHES, neighbours)
            val items = ForYouRule.order(learned(ranked.videos, now, random), now, random, shares = ranked.shares)
            rememberFeatures(ranked.videos, items, fresh = true)
            rememberPlaces(items, fresh = true, from = 0)
            // Channels a dislike lowers (of a video or a Short), and those left out of D and N
            // (2 or more dislikes, a Short counting half).
            val disliked = inputs.user.dislikedChannels
            val counts = DislikeCounts(disliked.size, ForYouRule.leftOutByDislikes(disliked).size)
            dislikes = counts
            logList(ranked, items, neighbours, inputs.user.quickExitChannels.values.sum(), counts)

            prune(inputs, now)
            val note = noteFor(tally, inputs, now, items.isEmpty())
            _state.value = State(
                items = items,
                refreshedAt = now,
                generation = _state.value.generation + 1,
                note = note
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

    /** End of the list reached: fetch a few more lists and add the videos not yet listed. */
    suspend fun extend(starred: Set<String>) = withContext(Dispatchers.IO) {
        load()
        val current = _state.value
        if (current.items.isEmpty() || current.endReached || current.refreshing) return@withContext
        if (!mutex.tryLock()) return@withContext
        try {
            _state.update { it.copy(extending = true) }
            val now = System.currentTimeMillis()
            val inputs = readInputs(starred, now)
            val random = Random(now)
            val seeds = ForYouRule.seedsToFetch(inputs.pool, { fresh(related, it, now, LIST_TTL_MS) }, ForYouRule.SEED_FETCHES_PER_EXTEND, random)
            fetchInto(related, seeds.map { it.videoId }, now, null) { id -> relatedOf(id, ForYouSource.RELATED) }
            inputs.searches.firstOrNull { !fresh(searches, it, now, LIST_TTL_MS) }?.let { q ->
                fetchInto(searches, listOf(q), now, null) { query -> resultsOf(query) }
            }
            val ranked = scoreWithDeep(inputs, now, null, ForYouRule.DEEP_FETCHES_PER_EXTEND, neighboursOf(inputs, now))
            val listed = _state.value.items
            val more = ForYouRule.order(learned(ranked.videos, now, random), now, random, listed = listed, pin = false, max = EXTEND_MAX, shares = ranked.shares)
            rememberFeatures(ranked.videos, more, fresh = false)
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
     * Videos of the list that were on screen in For you (Home's other chips report none: the
     * owner's choice, 24 December 2026). A video counts as shown when the next list is made (an
     * impression), and it is logged as shown once per list, with its list, page and place. Ids
     * not in the current list are left out, and a video opened from this list does not count as
     * shown again. Nor is one opened from another chip before For you showed it logged as shown
     * then: that line would come after its opening, which the learner then would not find for it
     * (it looks for openings from the showing on), and the video would count as passed over.
     * (A video opened from For you itself was always on screen there, and logged, first.)
     */
    fun markSeen(videoIds: Collection<String>) {
        val now = System.currentTimeMillis()
        val state = _state.value
        synchronized(this) {
            for (id in videoIds) {
                val index = state.items.indexOfFirst { it.videoId == id }
                if (index < 0) continue
                if (id in openedInList) continue
                if (seen.add(id)) saved.changed()
                if (!logged.add(id)) continue
                saved.changed()
                val v = state.items[index]
                // Its place when its page was made, not where it is now (removals move it).
                val p = places[id]
                log.shown(
                    id, now, state.generation, p?.place ?: index, itemFeatures[id].orEmpty(), v.title, v.channelName,
                    page = p?.page ?: -1, channelKey = v.channelKey
                )
            }
        }
    }

    /**
     * Where a pick of the current list is: its list (generation), page and place when listed
     * (-1 when unknown); null when it is not in the current list. Taken when a pick is queued from
     * Home, so its opening is logged against the list it was chosen from ([openedFromQueue]).
     */
    fun placeOf(videoId: String): Triple<Int, Int, Int>? {
        val state = _state.value
        if (state.items.none { it.videoId == videoId }) return null
        val p = synchronized(this) { places[videoId] }
        return Triple(state.generation, p?.page ?: -1, p?.place ?: -1)
    }

    /**
     * A pick queued from Home ([surface]) while it was in list [generation] at [page] / [place]
     * plays from the queue: logged as opened from that list, as a tap there would have been (the
     * owner's decision, 25 December 2026), even if a newer list was made in between (logging the
     * current list would credit a showing the person did not choose from, or none). The pick's
     * bookkeeping (not counted as shown again, no impression) changes only while that list is
     * still the current one. Like any opening it counts only within a day of the showing.
     */
    fun openedFromQueue(videoId: String, surface: String, generation: Int, page: Int, place: Int) {
        val state = _state.value
        if (generation == state.generation) synchronized(this) {
            seen.remove(videoId)
            if (state.items.any { it.videoId == videoId }) openedInList.add(videoId)
            impressions.remove(videoId)
            saved.changed()
        }
        log.opened(videoId, System.currentTimeMillis(), generation, page, place, surface)
    }

    /**
     * A video of the list opened from Home ([surface]: For you itself, [RecLog.SURFACE_HOME], or
     * another chip's list): it was not skipped. Logged with its list, page and place. (A pick
     * played from the queue goes through [openedFromQueue] instead.)
     */
    fun opened(videoId: String, surface: String = RecLog.SURFACE_HOME) {
        val state = _state.value
        val generation = state.generation
        val p = synchronized(this) {
            seen.remove(videoId)
            if (state.items.any { it.videoId == videoId }) openedInList.add(videoId)
            impressions.remove(videoId)
            saved.changed()
            places[videoId]
        }
        log.opened(videoId, System.currentTimeMillis(), generation, p?.page ?: -1, p?.place ?: -1, surface)
    }

    /** What Home showed and what was opened (for learning and Settings' numbers). */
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
     * The last week of For you, what its ranking learned and how dislikes acted on the last list,
     * for Settings (IO thread).
     */
    suspend fun stats(now: Long = System.currentTimeMillis()): RecStats = withContext(Dispatchers.IO) {
        load()
        learner.stats(log, now).copy(dislikes = dislikes)
    }

    /**
     * The scores to order by: the learned ranking's, drawn from what it learned (Thompson
     * sampling), once it has learned from enough picks; else the rule's own.
     */
    private suspend fun learned(scored: List<ScoredVideo>, now: Long, random: Random): List<ScoredVideo> {
        val model = learner.current(log, now)
        val scores = learner.scores(model, scored.associate { it.video.videoId to it.features }, random) ?: return scored
        return scored.map { s -> s.copy(score = scores[s.video.videoId] ?: s.score) }
    }

    /** One line about a new list (logcat, counts only: no titles or names), to see how it was made. */
    private fun logList(
        ranked: RankedVideos,
        items: List<ForYouVideo>,
        neighbours: List<String>,
        quickExits: Int,
        dislikes: DislikeCounts
    ) {
        val byId = ranked.videos.associateBy { it.video.videoId }
        val first = items.take(24).mapNotNull { byId[it.videoId] }
        val shares = ranked.shares.entries.sortedBy { it.key }.joinToString(" ") { "%.2f".format(it.value) }
        android.util.Log.i(
            "StreamShield",
            "For you: ${items.size} videos of ${ranked.videos.size}; interests [$shares]; " +
                "neighbour channels ${neighbours.size}; quick exits left out $quickExits; " +
                "disliked channels ${dislikes.lowered} lowered, ${dislikes.leftOut} left out; " +
                "first 24: ${first.count { it.newChannel && !it.isSubscriptionUpload }} new channel, " +
                "${first.count { it.isSubscriptionUpload }} subscriptions, by source " +
                first.groupingBy { it.video.source.name.lowercase() }.eachCount()
        )
    }

    private fun rememberFeatures(scored: List<ScoredVideo>, listed: List<ForYouVideo>, fresh: Boolean) {
        val ids = listed.mapTo(HashSet()) { it.videoId }
        synchronized(this) {
            if (fresh) {
                itemFeatures.clear()
                logged.clear()
                openedInList.clear()
            }
            scored.forEach { if (it.video.videoId in ids) itemFeatures[it.video.videoId] = it.features }
        }
    }

    /** A new list ([fresh], page 0) or the next page: each video's page and place ([from] + index). */
    private fun rememberPlaces(listed: List<ForYouVideo>, fresh: Boolean, from: Int) = synchronized(this) {
        if (fresh) {
            places.clear()
            page = 0
        } else {
            if (listed.isEmpty()) return@synchronized
            page++
        }
        listed.forEachIndexed { i, v -> places[v.videoId] = Place(page, from + i) }
    }

    /** Writes what was shown (e.g. when the app goes to the background). */
    suspend fun persist() = withContext(Dispatchers.IO) {
        if (loaded || pageLists.isNotEmpty()) {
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

    /** "Don't recommend channel": drop the channel's videos now. */
    suspend fun removeChannel(channelKey: String) = withContext(Dispatchers.IO) {
        if (channelKey.isBlank()) return@withContext
        _state.update { s -> s.copy(items = s.items.filterNot { it.channelKey == channelKey || it.channelId == channelKey }) }
        saved.changed()
        save()
    }

    /**
     * The related list of a video the player page opened (from the page, no request): used when
     * the video becomes a seed, and kept a while for that even if it is not one yet.
     */
    fun addRelated(seed: String, items: List<RelatedVideo>) {
        if (seed.isBlank() || items.isEmpty()) return
        val list = items.map { it.toForYou(ForYouSource.RELATED) }
        synchronized(this) {
            related[seed] = Cached(System.currentTimeMillis(), list)
            pageLists.remove(seed)
            pageLists.add(seed)
            while (pageLists.size > MAX_PAGE_LISTS) pageLists.remove(pageLists.first())
            saved.changed()
        }
    }

    // ---- building ---------------------------------------------------------------------------

    private fun commitImpressions(now: Long) {
        synchronized(this) {
            val window = ForYouRule.IMPRESSION_DAYS * DAY_MS
            impressions.entries.removeAll { now - it.value.lastAt > window }
            for (id in seen) {
                val count = impressions[id]?.count ?: 0
                impressions[id] = Impression(count + 1, now)
            }
            seen.clear()
            saved.changed()
        }
    }

    /** What the rule gets from the library at [now] ([readInputs]; for tests). */
    internal suspend fun userSignals(now: Long, starred: Set<String> = emptySet()): UserSignals =
        withContext(Dispatchers.IO) { readInputs(starred, now).user }

    private suspend fun readInputs(starred: Set<String>, now: Long): Inputs {
        val dao = database().libraryDao()
        val videos = dao.allVideos().associateBy { it.videoId }
        val entries = dao.allWatchEntries().associateBy { it.videoId }
        val playlists = dao.allPlaylists()
        val playlistItems = dao.allPlaylistItems()
        val likedId = playlists.firstOrNull { it.builtIn == BuiltInPlaylist.LIKED.name }?.id
        val liked = playlistItems.filter { it.playlistId == likedId }.map { it.videoId }.toSet()
        val saved = playlistItems.filter { it.playlistId != likedId }.map { it.videoId }.toSet()
        val addedAt = playlistItems.groupBy { it.videoId }.mapValues { (_, list) -> list.maxOf { it.addedAt } }
        val subscribed = dao.allSubscriptions().map { it.channelId }.toSet()
        val feedback = dao.allFeedback()
        // Target id -> when it was given (dislikes and "Not interested" fade with age).
        fun given(type: FeedbackType): Map<String, Long> = feedback.filter { it.type == type.name }.associate { it.targetId to it.at }
        val notInterested = given(FeedbackType.NOT_INTERESTED)
        val hiddenChannels = given(FeedbackType.HIDE_CHANNEL).keys
        val disliked = given(FeedbackType.DISLIKED)
        // Watched = time actually played (the play log of the last 90 days, through its index),
        // else the furthest point reached.
        val plays = database().offlineDao()
        val playsFrom = now - ForYouRule.PLAY_LOG_DAYS * DAY_MS
        val listened = plays.listenedTotalsSince(playsFrom).associateBy { it.videoId }
        // Plays interrupted or stalled in their first 30 s: not quick exits.
        val troubled = plays.troubledSince(now - ForYouRule.QUICK_EXIT_DAYS * DAY_MS).toHashSet()
        fun allRead(id: String) = (entries[id]?.firstWatchedAt ?: 0L) >= playsFrom
        fun fraction(id: String): Float {
            val e = entries[id] ?: return 0f
            val l = listened[id]
            return ForYouRule.watchedFraction(l?.listenedSec ?: 0, e.durationSec.takeIf { it > 0 } ?: l?.durationSec ?: 0, e.watchedFraction, l != null, allRead(id))
        }

        val feedItems = dao.allFeedItems()
        // Shorts: marked on the video's row (liked, disliked or saved as one), or linked as
        // /shorts/ by the subscriptions' feeds. Their likes and dislikes count half.
        val feedShorts = feedItems.filter { it.isShort }.mapTo(HashSet()) { it.videoId }
        fun isShort(id: String) = videos[id]?.isShort == true || id in feedShorts

        val watches = (entries.keys + liked + saved).mapNotNull { id ->
            val v = videos[id] ?: return@mapNotNull null
            val e = entries[id]
            WatchSignal(
                videoId = id,
                channelId = v.channelId,
                channelName = v.channelName,
                watchedFraction = fraction(id),
                lastWatchedAt = maxOf(e?.lastWatchedAt ?: 0L, addedAt[id] ?: 0L),
                isMusic = v.isMusic || e?.isMusic == true,
                liked = id in liked,
                saved = id in saved,
                watchedSec = listened[id]?.listenedSec ?: 0,
                isShort = isShort(id)
            )
        }.filter { !it.isMusic }
        val watched = entries.keys.filter { fraction(it) >= ForYouRule.WATCHED_FRACTION }.toSet()
        // Opened and left at once (only videos the play log knows).
        val quickExits = entries.values.filter { e ->
            val l = listened[e.videoId] ?: return@filter false
            !e.isMusic && videos[e.videoId]?.isMusic != true &&
                ForYouRule.isQuickExit(
                    l.listenedSec, fraction(e.videoId), e.lastWatchedAt, e.videoId in liked, e.videoId in saved, now,
                    interrupted = e.videoId in troubled, allPlaysRead = allRead(e.videoId)
                )
        }.mapTo(HashSet()) { it.videoId }
        // Videos by channel key, with what to keep of each (e.g. when it was disliked).
        fun <T> byChannel(ids: Collection<String>, value: (String) -> T): Map<String, List<T>> {
            val out = HashMap<String, MutableList<T>>()
            for (id in ids) {
                val v = videos[id] ?: continue
                val key = v.channelId.ifBlank { v.channelName.trim().lowercase() }
                if (key.isNotBlank()) out.getOrPut(key) { ArrayList() }.add(value(id))
            }
            return out
        }
        val dislikedChannels = byChannel(disliked.keys) { Dislike(disliked.getValue(it), isShort(it)) }
        val user = UserSignals(
            watches = watches,
            subscribed = subscribed,
            starred = starred,
            dislikedChannels = dislikedChannels,
            notInterestedChannels = byChannel(notInterested.keys) { notInterested.getValue(it) },
            quickExitChannels = byChannel(quickExits) { it }.mapValues { it.value.size },
            impressions = synchronized(this) { HashMap(impressions) },
            excludedIds = watched + notInterested.keys + disliked.keys + quickExits,
            hiddenChannels = hiddenChannels
        )
        val uploads = feedItems.map {
            ForYouVideo(it.videoId, it.title, it.channelId, it.channelName, 0, it.viewCount, it.publishedAt, "", it.isShort, ForYouSource.SUBSCRIPTION)
        }
        // Seeds: recently watched / liked / saved videos; a new user's subscriptions instead.
        var pool = ForYouRule.seedPool(watches, now)
        if (pool.isEmpty()) {
            pool = uploads.filter { it.publishedAt > 0 && !it.isShort }
                .sortedByDescending { it.publishedAt }
                .distinctBy { it.channelKey }
                .take(NEW_USER_SEEDS)
                .map { WatchSignal(it.videoId, it.channelId, it.channelName, 1f, it.publishedAt, false, false, false) to 1.0 }
        }
        val recentSearches = dao.allSearches()
            .filter { now - it.lastUsedAt <= ForYouRule.SEARCH_DAYS * DAY_MS && it.query.isNotBlank() }
            .sortedByDescending { it.lastUsedAt }
            .take(ForYouRule.SEARCH_QUERIES)
            .map { it.query }
        val follow = ForYouRule.watchedChannels(watches, subscribed, hiddenChannels, dislikedChannels, now)
        val known = HashSet<String>()
        entries.keys.forEach { id -> videos[id]?.channelId?.takeIf { it.isNotBlank() }?.let(known::add) }
        known += subscribed
        known += hiddenChannels
        // One dislike may be about that video only: a channel stays a possible neighbour until two.
        known += ForYouRule.leftOutByDislikes(dislikedChannels)
        val topics = try {
            topics().take(ForYouRule.FRESH_TOPICS)
        } catch (_: Exception) {
            emptyList()
        }
        return Inputs(user, uploads, pool, recentSearches, follow, known, topics)
    }

    /** Scores, fetches related-of-related lists for the best related videos, scores again. */
    private suspend fun scoreWithDeep(inputs: Inputs, now: Long, tally: Tally?, deepCount: Int, neighbours: List<String>): RankedVideos {
        val first = ForYouRule.rank(candidates(inputs, now, neighbours), inputs.user, inputs.pool, now)
        val parents = ForYouRule.deepParents(first.videos, { fresh(deep, it, now, LIST_TTL_MS) }, deepCount)
        if (parents.isEmpty()) return first
        fetchInto(deep, parents, now, tally) { id -> relatedOf(id, ForYouSource.RELATED_DEEP) }
        return ForYouRule.rank(candidates(inputs, now, neighbours), inputs.user, inputs.pool, now)
    }

    /** Neighbour channels, from the seeds' related lists at hand. */
    private fun neighboursOf(inputs: Inputs, now: Long): List<String> = synchronized(this) {
        val lists = inputs.pool.mapNotNull { (seed, _) ->
            related[seed.videoId]?.takeIf { now - it.at <= KEEP_LISTS_MS }?.let { seed.videoId to it.items }
        }.toMap()
        ForYouRule.neighbourChannels(lists, inputs.pool.associate { it.first.videoId to it.second }, inputs.knownChannels)
    }

    private fun candidates(inputs: Inputs, now: Long, neighbours: List<String>): ForYouCandidates = synchronized(this) {
        val keep = KEEP_LISTS_MS
        fun usable(c: Cached?) = c != null && now - c.at <= keep
        ForYouCandidates(
            uploads = inputs.uploads,
            related = inputs.pool.mapNotNull { (seed, _) -> related[seed.videoId]?.takeIf(::usable)?.let { seed.videoId to it.items } }.toMap(),
            deep = deep.filterValues(::usable).mapValues { it.value.items },
            channelUploads = inputs.follow.flatMap { id -> channels[id]?.takeIf(::usable)?.items.orEmpty() },
            searches = inputs.searches.mapNotNull { q -> searches[q]?.takeIf(::usable)?.let { q to it.items } },
            neighbourUploads = neighbours.flatMap { id -> channels[id]?.takeIf(::usable)?.items.orEmpty() },
            fresh = inputs.topics.mapNotNull { q -> freshLists[q]?.takeIf { now - it.at <= FRESH_KEEP_MS }?.let { q to it.items } }
        )
    }

    private fun fresh(cache: HashMap<String, Cached>, key: String, now: Long, ttl: Long): Boolean =
        synchronized(this) { cache[key]?.let { now - it.at < ttl } ?: false }

    /** Fetches lists in parallel (3 at a time); a failure keeps the older list. */
    private suspend fun fetchInto(
        cache: HashMap<String, Cached>,
        keys: List<String>,
        now: Long,
        tally: Tally?,
        load: suspend (String) -> List<ForYouVideo>
    ) {
        if (keys.isEmpty()) return
        val semaphore = Semaphore(PARALLEL_FETCHES)
        coroutineScope {
            keys.distinct().map { key ->
                async {
                    semaphore.withPermit {
                        synchronized(this@ForYouRepository) { tally?.let { it.attempted++ } }
                        try {
                            val list = load(key)
                            synchronized(this@ForYouRepository) {
                                cache[key] = Cached(now, list)
                                saved.changed()
                            }
                        } catch (e: Exception) {
                            synchronized(this@ForYouRepository) {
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

    /** YouTube's related videos: the light request, NewPipe's full lookup if that fails. */
    private fun relatedOf(videoId: String, source: ForYouSource): List<ForYouVideo> {
        val light = try {
            RelatedLists.fetch(videoId)
        } catch (e: Exception) {
            android.util.Log.w("StreamShield", "related list (light) failed, using NewPipe: ${e.javaClass.simpleName}")
            emptyList()
        }
        val list = light.ifEmpty { NewPipeSupport.relatedVideos(NewPipeSupport.streamInfo(videoId)) }
        return list.map { it.toForYou(source) }
    }

    private fun thisWeekOf(query: String): List<ForYouVideo> =
        RelatedLists.searchThisWeek(query).map { it.toForYou(ForYouSource.FRESH) }

    private fun resultsOf(query: String): List<ForYouVideo> =
        NewPipeSupport.searchVideos(query).take(SEARCH_RESULTS).map { it.toForYou(ForYouSource.SEARCH) }

    private suspend fun uploadsOf(channelId: String): List<ForYouVideo> {
        val feed = feeds.fetch(channelId) ?: throw IllegalStateException("feed unavailable")
        return feed.items.map {
            ForYouVideo(it.videoId, it.title, it.channelId, it.channelName.ifBlank { feed.channelName }, 0, it.viewCount, it.publishedAt, "", it.isShort, ForYouSource.CHANNEL)
        }
    }

    private fun RelatedVideo.toForYou(source: ForYouSource) = ForYouVideo(
        videoId = videoId,
        title = title,
        channelId = channelId,
        channelName = channelName,
        durationSec = durationSec,
        viewCount = viewCount,
        publishedAt = uploadedAt,
        publishedText = uploadedText,
        isShort = isShort,
        source = source
    )

    /** Keeps the cache to what the next refreshes can use. */
    private fun prune(inputs: Inputs, now: Long) = synchronized(this) {
        val poolIds = inputs.pool.map { it.first.videoId }.toSet()
        pageLists.retainAll { id -> related[id]?.let { now - it.at <= KEEP_LISTS_MS } ?: false }
        related.entries.removeAll { (it.key !in poolIds && it.key !in pageLists) || now - it.value.at > KEEP_LISTS_MS }
        deep.entries.removeAll { now - it.value.at > KEEP_LISTS_MS }
        if (deep.size > MAX_DEEP_LISTS) {
            deep.entries.sortedBy { it.value.at }.take(deep.size - MAX_DEEP_LISTS).map { it.key }.forEach { deep.remove(it) }
        }
        val searchKeep = inputs.searches.toSet()
        searches.entries.removeAll { it.key !in searchKeep || now - it.value.at > KEEP_LISTS_MS }
        val followKeep = inputs.follow.toSet() + neighboursOf(inputs, now)
        channels.entries.removeAll { it.key !in followKeep }
        val topicKeep = inputs.topics.toSet()
        freshLists.entries.removeAll { it.key !in topicKeep || now - it.value.at > FRESH_KEEP_MS }
    }

    private fun noteFor(tally: Tally, inputs: Inputs, now: Long, empty: Boolean): String {
        if (tally.attempted == 0 || tally.failed < tally.attempted) return ""
        val haveLists = synchronized(this) { inputs.pool.any { related[it.first.videoId] != null } }
        return when {
            tally.captcha -> "YouTube asked for a check, so new related videos could not be loaded."
            empty || !haveLists -> "Related videos could not be loaded from YouTube right now."
            else -> ""
        }
    }

    // ---- storage ----------------------------------------------------------------------------

    /** Writes the file when something in it changed and it differs from the last write ([SavedFile]). */
    private fun save() {
        log.flush()
        // Taken before the snapshot: a change made while it is made is written by the next save.
        val count = saved.begin() ?: return
        try {
            val root = JSONObject()
                .put("v", 2)
                .put("at", _state.value.refreshedAt)
                .put("gen", _state.value.generation)
                .put("items", videosJson(_state.value.items))
            dislikes?.let { root.put("dislikes", it.toJson()) }
            synchronized(this) {
                root.put("page", page)
                root.put("places", JSONObject().apply {
                    places.forEach { (id, p) -> put(id, JSONArray().put(p.page).put(p.place)) }
                })
                root.put("related", cacheJson(related))
                root.put("deep", cacheJson(deep))
                root.put("searches", cacheJson(searches))
                root.put("channels", cacheJson(channels))
                root.put("fresh", cacheJson(freshLists))
                root.put("impressions", JSONObject().apply {
                    impressions.forEach { (id, i) -> put(id, JSONArray().put(i.count).put(i.lastAt)) }
                })
                root.put("seen", JSONArray(seen.toList()))
                root.put("pageLists", JSONArray(pageLists.toList()))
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
        cache.forEach { (key, c) -> put(key, JSONObject().put("at", c.at).put("items", videosJson(c.items))) }
    }

    private fun readCache(o: JSONObject?, into: HashMap<String, Cached>) {
        o ?: return
        o.keys().forEach { key ->
            val entry = o.optJSONObject(key) ?: return@forEach
            val at = entry.optLong("at")
            // A list the page handed over before the file was read is newer.
            if ((into[key]?.at ?: -1L) < at) into[key] = Cached(at, videosFrom(entry.optJSONArray("items")))
        }
    }

    private fun videosJson(list: List<ForYouVideo>): JSONArray = JSONArray().apply {
        list.forEach { v ->
            put(
                JSONObject()
                    .put("id", v.videoId)
                    .put("title", v.title)
                    .put("channelId", v.channelId)
                    .put("channelName", v.channelName)
                    .put("dur", v.durationSec)
                    .put("views", v.viewCount)
                    .put("pub", v.publishedAt)
                    .put("pubText", v.publishedText)
                    .put("short", v.isShort)
                    .put("src", v.source.name)
            )
        }
    }

    private fun videosFrom(array: JSONArray?): List<ForYouVideo> {
        if (array == null) return emptyList()
        val out = ArrayList<ForYouVideo>(array.length())
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isBlank()) continue
            out.add(
                ForYouVideo(
                    videoId = id,
                    title = o.optString("title"),
                    channelId = o.optString("channelId"),
                    channelName = o.optString("channelName"),
                    durationSec = o.optInt("dur"),
                    viewCount = o.optLong("views"),
                    publishedAt = o.optLong("pub"),
                    publishedText = o.optString("pubText"),
                    isShort = o.optBoolean("short"),
                    source = ForYouSource.entries.firstOrNull { it.name == o.optString("src") } ?: ForYouSource.RELATED
                )
            )
        }
        return out
    }

    companion object {
        private const val FILE_NAME = "for_you.json"
        private const val DAY_MS = 24L * 60 * 60 * 1000
        /** Opening Home makes a new list when the current one is older than this. */
        const val REFRESH_AFTER_MS = 4L * 60 * 60 * 1000
        /** A list (related, related of related, search) is fetched again after this. */
        private const val LIST_TTL_MS = DAY_MS
        /** A watched channel's uploads are fetched again after this. */
        private const val CHANNEL_TTL_MS = 6L * 60 * 60 * 1000
        /** This week's videos for a topic are fetched again after this, and used this long. */
        private const val FRESH_TTL_MS = 12L * 60 * 60 * 1000
        private const val FRESH_KEEP_MS = 3 * DAY_MS
        /** After watching something, a list older than this is made again when Home shows. */
        private const val KEEP_UP_MS = 45L * 60 * 1000
        /** Lists older than this are no longer used. */
        private const val KEEP_LISTS_MS = 7 * DAY_MS
        private const val MAX_DEEP_LISTS = 30
        /** Related lists handed over by the page, kept for videos that are not (yet) seeds. */
        private const val MAX_PAGE_LISTS = 60
        private const val SEARCH_RESULTS = 20
        private const val EXTEND_MAX = 100
        private const val PARALLEL_FETCHES = 3
        private const val NEW_USER_SEEDS = 5
    }
}

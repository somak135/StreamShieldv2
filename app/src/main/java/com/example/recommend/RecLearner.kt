package com.example.recommend

import android.content.Context
import com.example.data.BuiltInPlaylist
import com.example.data.FeedbackType
import com.example.data.StreamShieldDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.random.Random

/** What a list did over the last days, for Settings (see [RecLearner.stats]). */
data class RecStats(
    val shown: Int = 0,
    val opened: Int = 0,
    /** Opened and watched (listened to) most of the way, or liked. */
    val good: Int = 0,
    /** Good picks from channels or artists new to you. */
    val goodNew: Int = 0,
    val leftAtOnce: Int = 0,
    /** Share (0..1) of the time played that started from this list; -1 if nothing was played. */
    val playShare: Double = -1.0,
    /** Picks the ranking has learned from, and the good ones among them. */
    val learnedFrom: Int = 0,
    val learnedGood: Int = 0,
    val learnedAt: Long = 0L,
    /** The learned ranking is in use (enough picks to learn from). */
    val learning: Boolean = false,
    /** How dislikes acted on the last list made; null before one has counted them. */
    val dislikes: DislikeCounts? = null
)

/**
 * How dislikes acted on a list when it was made (counts only, no titles or names), so Settings
 * can show whether the softer dislikes (For you version 6, Quick picks version 5) work.
 */
data class DislikeCounts(
    /** Channels (Music: artists) with a disliked video (Home: or Short), each lowered by it. */
    val lowered: Int,
    /**
     * Of those, the ones with 2 or more dislikes (Home: a disliked Short counts half, ForYouRule
     * version 8): no longer followed or suggested as new.
     */
    val leftOut: Int
) {
    /** For the list's saved file, so Settings has the counts after a restart too. */
    fun toJson(): JSONArray = JSONArray().put(lowered).put(leftOut)

    companion object {
        /** From [toJson]; null when missing or damaged. */
        fun fromJson(a: JSONArray?): DislikeCounts? {
            if (a == null || a.length() < 2) return null
            val lowered = a.optInt(0, -1)
            val leftOut = a.optInt(1, -1)
            return if (lowered >= 0 && leftOut in 0..lowered) DislikeCounts(lowered, leftOut) else null
        }
    }
}

/**
 * The learned ranking of one list (Home's For you or the Music tab's Quick picks): keeps its
 * [RecRanker.Model] in a file, fits it again from the list's [RecLog] and the play log when it is
 * older than [RecRanker.REFIT_MS], and ranks a new list with weights drawn from it (Thompson
 * sampling) once it has learned from [RecRanker.MIN_ROWS] picks; before that the rule's own
 * score ranks. The log is read straight into numbers ([RecLog.readCompact]), the last
 * [MAX_ROWS] picks shown. A fit that fails keeps the model it had (one log line) and is tried
 * again [RecRanker.REFIT_MS] later.
 */
class RecLearner(
    private val context: Context,
    val ranker: RecRanker,
    private val fileName: String,
    private val music: Boolean
) {
    @Volatile
    private var model: RecRanker.Model? = null
    /** When a fit last failed (not tried again for [RecRanker.REFIT_MS]). */
    @Volatile
    private var failedAt = 0L
    private val file: File get() = File(context.filesDir, fileName)

    /**
     * The list's own openings ([RecRanker.Openings.countsFor]): For you's on Home (For you and the
     * chips that show its videos), Quick picks' in Music.
     */
    val surface: String get() = if (music) RecLog.SURFACE_QUICK_PICKS else RecLog.SURFACE_HOME

    /** The fit (tests make it fail). */
    internal var fitter: (RecRanker.Design, Long) -> RecRanker.Model? = { d, now -> ranker.fit(d, now) }

    private class Data(
        val shown: RecLog.ShownRows,
        val outcomes: Array<RecRanker.Outcome>,
        val opens: RecRanker.Openings,
        val plays: List<RecRanker.Play>
    )

    private suspend fun data(log: RecLog, now: Long): Data {
        val since = now - RecLog.KEEP_DAYS * DAY_MS
        val (all, opened) = log.readCompact(since, ranker)
        val shown = all.takeLast(MAX_ROWS)
        val evidence = evidence(since)
        val opens = RecRanker.Openings(opened, surface)
        return Data(shown, RecRanker.outcomes(shown, opens, evidence, now), opens, evidence.plays)
    }

    /** What labelling needs from the library ([RecRanker.Evidence]) since [since] (IO thread). */
    internal suspend fun evidence(since: Long): RecRanker.Evidence {
        val db = StreamShieldDatabase.getInstance(context)
        val plays = db.offlineDao().playsSince(since)
            .filter { it.isMusic == music }
            .map { RecRanker.Play(it.videoId, it.startedAt, it.listenedSec, it.durationSec, it.flags) }
        val dao = db.libraryDao()
        val rejected = HashMap<String, MutableList<Long>>()
        val hiddenTargets = HashMap<String, MutableList<Long>>()
        for (f in dao.allFeedback()) {
            when (f.type) {
                FeedbackType.NOT_INTERESTED.name, FeedbackType.DISLIKED.name -> rejected.getOrPut(f.targetId) { ArrayList() }.add(f.at)
                FeedbackType.HIDE_CHANNEL.name -> if (f.at >= since) hiddenTargets.getOrPut(f.targetId) { ArrayList() }.add(f.at)
            }
        }
        val hidden = HashMap<Long, MutableList<Long>>()
        hiddenTargets.forEach { (target, times) -> hidden.getOrPut(RecLog.channelHash(target)) { ArrayList() }.addAll(times) }
        if (music && hiddenTargets.isNotEmpty()) {
            // Songs are logged by artist: the artists of the hidden channels' videos.
            dao.videosOfChannels(hiddenTargets.keys.toList()).forEach { v ->
                val key = RecLog.channelHash(MusicForYouRule.artistKey(v.channelName, v.channelId))
                hiddenTargets[v.channelId]?.let { times -> hidden.getOrPut(key) { ArrayList() }.addAll(times) }
            }
        }
        val likedId = dao.getBuiltInPlaylist(BuiltInPlaylist.LIKED.name)?.id
        val liked = HashMap<String, Long>()
        if (likedId != null) dao.allPlaylistItems().forEach { if (it.playlistId == likedId) liked[it.videoId] = it.addedAt }
        val heard = HashMap<String, MutableList<RecRanker.Heard>>()
        db.syncDao().allHeard().forEach { h ->
            if (h.at >= since) heard.getOrPut(h.videoId) { ArrayList() }.add(RecRanker.Heard(h.sec, h.durationSec, h.at))
        }
        return RecRanker.Evidence(plays, rejected, hidden, liked, heard)
    }

    /** The current model, fitted again first if it is old (IO thread). */
    suspend fun current(log: RecLog, now: Long): RecRanker.Model {
        val m = model ?: load()?.also { model = it }
        if (m != null && now - m.fittedAt < RecRanker.REFIT_MS) return m
        if (now - failedAt < RecRanker.REFIT_MS) return m ?: ranker.prior(now)
        val fitted = try {
            val d = data(log, now)
            fitter(ranker.design(d.shown, d.outcomes), now)
        } catch (e: Exception) {
            android.util.Log.w("StreamShield", "$fileName: learning failed: ${e.javaClass.simpleName}")
            null
        }
        if (fitted == null) {
            // Keep what was learned (a solve or inversion failed); try again later.
            failedAt = now
            android.util.Log.w("StreamShield", "$fileName: the fit failed, keeping the model of ${m?.rows ?: 0} picks")
            return m ?: ranker.prior(now)
        }
        model = fitted
        save(fitted)
        android.util.Log.i("StreamShield", "$fileName: learned from ${fitted.rows} picks, ${fitted.positives} good, ${fitted.iterations} steps")
        return fitted
    }

    /**
     * Ranking scores for a new list: weights drawn from the model for each id's [features]
     * (Thompson sampling), or null when the model has learned from too few picks (the rule ranks).
     */
    fun scores(model: RecRanker.Model, features: Map<String, Map<String, Double>>, random: Random): Map<String, Double>? {
        if (model.rows < RecRanker.MIN_ROWS) return null
        val theta = ranker.sample(model, random)
        return features.mapValues { (_, f) -> ranker.score(theta, f) }
    }

    /** The list's last [days] days, and what the ranking learned from (IO thread). */
    suspend fun stats(log: RecLog, now: Long, days: Int = 7): RecStats {
        val d = data(log, now)
        val since = now - days * DAY_MS
        val newSlot = ranker.names.indexOf("new") + 1
        var shown = 0
        val good = HashSet<String>()
        val goodNew = HashSet<String>()
        val leftAtOnce = HashSet<String>()
        for (i in 0 until d.shown.size) {
            if (d.shown.at[i] < since) continue
            shown++
            when (d.outcomes[i]) {
                RecRanker.Outcome.GOOD -> {
                    good += d.shown.ids[i]
                    if (newSlot > 0 && d.shown.x[i * d.shown.width + newSlot] > 0.5) goodNew += d.shown.ids[i]
                }
                RecRanker.Outcome.LEFT_AT_ONCE -> leftAtOnce += d.shown.ids[i]
                else -> {}
            }
        }
        // The list's own openings, and the time played that started within minutes of one.
        val opened = d.opens.all.filter { it.at >= since }
        val opens = opened.groupBy { it.id }
        val plays = d.plays.filter { it.startedAt >= since }
        val total = plays.sumOf { it.listenedSec.toLong() }
        val fromList = plays.filter { p -> opens[p.videoId]?.any { p.startedAt >= it.at - 60_000L && p.startedAt <= it.at + RecRanker.OPEN_PLAY_MS } == true }
            .sumOf { it.listenedSec.toLong() }
        val m = model ?: load()
        return RecStats(
            shown = shown,
            opened = opened.map { it.id }.distinct().size,
            good = good.size,
            goodNew = goodNew.size,
            leftAtOnce = leftAtOnce.size,
            playShare = if (total > 0) fromList.toDouble() / total else -1.0,
            learnedFrom = m?.rows ?: 0,
            learnedGood = m?.positives ?: 0,
            learnedAt = m?.fittedAt ?: 0L,
            learning = (m?.rows ?: 0) >= RecRanker.MIN_ROWS
        )
    }

    /** Forgets the model; the next [current] fits again from what is left (also after a failed fit). */
    fun clear() {
        model = null
        failedAt = 0L
        file.delete()
    }

    private fun load(): RecRanker.Model? = try {
        if (file.exists()) ranker.fromJson(JSONObject(file.readText())) else null
    } catch (_: Exception) {
        null
    }

    private fun save(m: RecRanker.Model) {
        try {
            val tmp = File(context.filesDir, "$fileName.tmp")
            tmp.writeText(ranker.toJson(m).toString())
            if (!tmp.renameTo(file)) {
                file.writeText(tmp.readText())
                tmp.delete()
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        const val HOME_FILE = "rec_model_home.json"
        const val MUSIC_FILE = "rec_model_music.json"
        private const val MAX_ROWS = 15_000
        private const val DAY_MS = 24L * 60 * 60 * 1000
    }
}

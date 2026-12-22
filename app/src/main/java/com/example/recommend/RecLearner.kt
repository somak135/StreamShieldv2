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
    /** Channels (Music: artists) with a disliked video, each lowered by it. */
    val lowered: Int,
    /** Of those, the ones with 2 or more dislikes: no longer followed or suggested as new. */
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
 * score ranks.
 */
class RecLearner(
    private val context: Context,
    val ranker: RecRanker,
    private val fileName: String,
    private val music: Boolean
) {
    @Volatile
    private var model: RecRanker.Model? = null
    private val file: File get() = File(context.filesDir, fileName)

    private class Data(val outcomes: List<Pair<RecLog.Shown, RecRanker.Outcome>>, val plays: List<RecRanker.Play>)

    private suspend fun data(log: RecLog, now: Long): Data {
        val since = now - RecLog.KEEP_DAYS * DAY_MS
        val (shown, opened) = log.read(since)
        val db = StreamShieldDatabase.getInstance(context)
        val plays = db.offlineDao().playsSince(since)
            .filter { it.isMusic == music }
            .map { RecRanker.Play(it.videoId, it.startedAt, it.listenedSec, it.durationSec) }
        val dao = db.libraryDao()
        val rejected = HashMap<String, Long>()
        dao.allFeedback()
            .filter { it.type == FeedbackType.NOT_INTERESTED.name || it.type == FeedbackType.DISLIKED.name }
            .forEach { f -> rejected[f.targetId] = minOf(rejected[f.targetId] ?: Long.MAX_VALUE, f.at) }
        val likedId = dao.allPlaylists().firstOrNull { it.builtIn == BuiltInPlaylist.LIKED.name }?.id
        val liked = dao.allPlaylistItems().filter { it.playlistId == likedId }.mapTo(HashSet()) { it.videoId }
        val recent = shown.takeLast(MAX_ROWS)
        return Data(RecRanker.outcomes(recent, opened, plays, rejected, liked, now), plays)
    }

    /** The current model, fitted again first if it is old (IO thread). */
    suspend fun current(log: RecLog, now: Long): RecRanker.Model {
        val m = model ?: load()?.also { model = it }
        if (m != null && now - m.fittedAt < RecRanker.REFIT_MS) return m
        val fitted = try {
            ranker.fit(ranker.rows(data(log, now).outcomes), now)
        } catch (e: Exception) {
            android.util.Log.w("StreamShield", "learning failed: ${e.javaClass.simpleName}")
            m ?: ranker.prior(now)
        }
        model = fitted
        save(fitted)
        android.util.Log.i("StreamShield", "$fileName: learned from ${fitted.rows} picks, ${fitted.positives} good")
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
        val recent = d.outcomes.filter { it.first.at >= since }
        val (_, opened) = log.read(since)
        val good = recent.filter { it.second == RecRanker.Outcome.GOOD }
        // Time played that started within minutes of opening a pick of this list.
        val opens = opened.groupBy { it.id }
        val plays = d.plays.filter { it.startedAt >= since }
        val total = plays.sumOf { it.listenedSec.toLong() }
        val fromList = plays.filter { p -> opens[p.videoId]?.any { p.startedAt >= it.at - 60_000L && p.startedAt <= it.at + RecRanker.OPEN_PLAY_MS } == true }
            .sumOf { it.listenedSec.toLong() }
        val m = model ?: load()
        return RecStats(
            shown = recent.size,
            opened = opened.map { it.id }.distinct().size,
            good = good.map { it.first.id }.distinct().size,
            goodNew = good.filter { (it.first.features["new"] ?: 0.0) > 0.5 }.map { it.first.id }.distinct().size,
            leftAtOnce = recent.filter { it.second == RecRanker.Outcome.LEFT_AT_ONCE }.map { it.first.id }.distinct().size,
            playShare = if (total > 0) fromList.toDouble() / total else -1.0,
            learnedFrom = m?.rows ?: 0,
            learnedGood = m?.positives ?: 0,
            learnedAt = m?.fittedAt ?: 0L,
            learning = (m?.rows ?: 0) >= RecRanker.MIN_ROWS
        )
    }

    fun clear() {
        model = null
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

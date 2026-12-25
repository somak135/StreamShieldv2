package com.example.ui

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A video waiting in the play queue: what the list it was queued from knew about it. */
data class QueuedVideo(
    val videoId: String,
    val title: String,
    val channelName: String,
    val channelId: String = "",
    val durationSec: Int = 0,
    /** The For you list it was queued from (DownloadTarget.listSurface; "" elsewhere). */
    val fromSurface: String = "",
    /** That list's generation, page and place when it was queued (-1: unknown), for its opening. */
    val fromGeneration: Int = -1,
    val fromPage: Int = -1,
    val fromPlace: Int = -1
) {
    /** Keeps where [other] was queued from when this one does not say (the same video queued again). */
    fun keepingFrom(other: QueuedVideo?): QueuedVideo =
        if (other != null && fromSurface.isBlank() && other.fromSurface.isNotBlank())
            copy(fromSurface = other.fromSurface, fromGeneration = other.fromGeneration, fromPage = other.fromPage, fromPlace = other.fromPlace)
        else this

    companion object {
        fun of(target: DownloadTarget) =
            QueuedVideo(target.videoId, target.title, target.channelName, target.channelId, target.durationSec, target.listSurface)
    }
}

/**
 * What the player holds when a video is queued or one ends ([PlayQueueRule]): the video in the
 * player page ([videoId], blank if none), whether the player page is what plays ([webPlayback];
 * false while a download plays), and whether it is a YouTube Music song ([musicPage]), a Short
 * ([short]) or a video whose mini-player was closed ([closed]). [ended]: that video played to its
 * end ([QueueEndWatch.endedNow]), the page still shows it ended and nothing else is being opened.
 */
data class PlayerNow(
    val videoId: String,
    val webPlayback: Boolean = true,
    val musicPage: Boolean = false,
    val short: Boolean = false,
    val closed: Boolean = false,
    val ended: Boolean = false
)

/**
 * The play queue, as in the YouTube app ("Play next" / "Add to queue" in a video's ⋮ menu; the
 * owner's decision, December 2026). An ordered list of YouTube videos that play after the current
 * one, before YouTube's autoplay suggestion or the next video of a mix or playlist; once it is
 * empty, the page moves on as before.
 *
 * - **Play next** puts the video first; a video already queued moves there (one copy of each).
 * - **Add to queue** puts it last; a video already queued stays where it is.
 * - A queued video that starts playing by any route (tapped in a list, opened from the queue)
 *   leaves the queue.
 * - When no YouTube video is in the player (nothing opened yet, the mini-player closed, or a
 *   YouTube Music song or a download plays there), either action starts the video at once, as
 *   the YouTube app does: the queue moves on only when a video ends, so a video queued behind a
 *   song (which goes on through YouTube Music's own queue) would never come.
 * - When the player's video has already ended and the page did not move on (Autoplay off, the
 *   end of a live stream, the sleep timer's pause at the end, nothing to play next), the video is
 *   queued and the queue moves on at once ([movesOnNow]): that end has passed, so nothing else
 *   would start it. Play from the notification or the mini-player does the same there.
 * - Shorts and YouTube Music songs are not queued: songs have YouTube Music's own queue, and
 *   Shorts play in the Shorts tab.
 * - At the end of a video (on screen, hidden, in PiP) and on "next" (notification, lock screen,
 *   mini-player, PiP window), the first queued video opens, unless the sleep timer stops at the
 *   end of this video. The queue always continues, as mixes and playlists do, whatever the
 *   Autoplay setting (that one is about YouTube's suggestions).
 * - At most [MAX_SIZE] videos; kept on the phone across restarts ([PlayQueueStore]) until it is
 *   played through or cleared.
 */
object PlayQueueRule {

    const val MAX_SIZE = 200

    private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")

    /** What a "Play next" or "Add to queue" did (the banner says it). */
    enum class Result { PLAYS_NEXT, ADDED, ALREADY_QUEUED, FULL }

    data class Change(val queue: List<QueuedVideo>, val result: Result)

    /** Whether "Play next" / "Add to queue" are offered for [target]: a YouTube video, not a song or a Short. */
    fun canQueue(target: DownloadTarget): Boolean =
        !target.isMusic && !target.isShort && VIDEO_ID.matches(target.videoId)

    /** A YouTube video is in the player, so the queue can wait behind it (see the class notes). */
    fun hasVideo(player: PlayerNow): Boolean =
        player.videoId.isNotBlank() && player.webPlayback && !player.musicPage && !player.short && !player.closed

    /** "Play next" / "Add to queue" start the video at once instead of queueing it. */
    fun startsNow(player: PlayerNow): Boolean = !hasVideo(player)

    /**
     * The player's video has ended and nothing moves on from it (see the class notes): a video
     * queued now, or Play pressed now, opens the first queued video at once ([next]).
     */
    fun movesOnNow(player: PlayerNow): Boolean = hasVideo(player) && player.ended

    fun playNext(queue: List<QueuedVideo>, video: QueuedVideo): Change {
        val old = queue.firstOrNull { it.videoId == video.videoId }
        val rest = queue.filterNot { it.videoId == video.videoId }
        if (rest.size == queue.size && queue.size >= MAX_SIZE) return Change(queue, Result.FULL)
        // Queued again from another list: it still remembers the For you list it was chosen from.
        return Change(listOf(video.keepingFrom(old)) + rest, Result.PLAYS_NEXT)
    }

    fun add(queue: List<QueuedVideo>, video: QueuedVideo): Change = when {
        queue.any { it.videoId == video.videoId } ->
            Change(queue.map { if (it.videoId == video.videoId) it.keepingFrom(video) else it }, Result.ALREADY_QUEUED)
        queue.size >= MAX_SIZE -> Change(queue, Result.FULL)
        else -> Change(queue + video, Result.ADDED)
    }

    fun remove(queue: List<QueuedVideo>, videoId: String): List<QueuedVideo> = queue.filterNot { it.videoId == videoId }

    /** [queue] with the video at [from] moved to [to] (both clamped); unchanged if [from] is not in it. */
    fun move(queue: List<QueuedVideo>, from: Int, to: Int): List<QueuedVideo> {
        if (from !in queue.indices) return queue
        val target = to.coerceIn(0, queue.lastIndex)
        if (target == from) return queue
        val list = queue.toMutableList()
        list.add(target, list.removeAt(from))
        return list
    }

    /** [videoId] started playing (by any route): it is no longer waiting. */
    fun started(queue: List<QueuedVideo>, videoId: String): List<QueuedVideo> =
        if (queue.any { it.videoId == videoId }) remove(queue, videoId) else queue

    /**
     * The video to open now that the player's video ended or "next" was pressed, or null to leave
     * it to the page (YouTube's autoplay, the mix or playlist, YouTube Music's queue) as without a
     * queue. [sleepAtEnd]: the sleep timer pauses at the end of this video.
     */
    fun next(queue: List<QueuedVideo>, player: PlayerNow, sleepAtEnd: Boolean = false): QueuedVideo? =
        if (queue.isEmpty() || sleepAtEnd || !hasVideo(player)) null else queue.first()

    fun toJson(queue: List<QueuedVideo>): String {
        val items = JSONArray()
        queue.forEach { v ->
            items.put(
                JSONObject()
                    .put("id", v.videoId)
                    .put("t", v.title)
                    .put("c", v.channelName)
                    .apply {
                        if (v.channelId.isNotBlank()) put("ci", v.channelId)
                        if (v.durationSec > 0) put("d", v.durationSec)
                        if (v.fromSurface.isNotBlank()) {
                            put("sf", v.fromSurface)
                            put("g", v.fromGeneration)
                            put("pg", v.fromPage)
                            put("p0", v.fromPlace)
                        }
                    }
            )
        }
        return JSONObject().put("v", 1).put("items", items).toString()
    }

    /** The queue saved by [toJson]; anything unreadable is left out (a broken file: empty). */
    fun fromJson(text: String): List<QueuedVideo> {
        val items = try {
            JSONObject(text).optJSONArray("items")
        } catch (_: Exception) {
            null
        } ?: return emptyList()
        val seen = HashSet<String>()
        val queue = ArrayList<QueuedVideo>()
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (!VIDEO_ID.matches(id) || !seen.add(id)) continue
            queue.add(
                QueuedVideo(
                    id, o.optString("t"), o.optString("c"), o.optString("ci"), o.optInt("d").coerceAtLeast(0), o.optString("sf"),
                    o.optInt("g", -1), o.optInt("pg", -1), o.optInt("p0", -1)
                )
            )
            if (queue.size >= MAX_SIZE) break
        }
        return queue
    }
}

/**
 * Tells, from the player page's state reports, when a video that really played has ended (the
 * queue then opens its next video). In an in-page open the address names the new video while the
 * old one is still in the player, so a report can say "the new video ended" (the old one's end)
 * before the new one has played. So only a video seen playing counts, and each play's end counts
 * once. It must also have been seen playing for [MIN_PLAYED_MS], or, when first seen playing,
 * have been more than [MIN_LEFT_AT_START_SEC] from its end: the old video's last moment under the
 * new address is neither, while a video opened and moved straight to its last seconds (as the
 * device checks do: "seek near the end, lock the phone") still counts.
 */
class QueueEndWatch {
    private var playingId = ""
    private var playingSince = 0L
    /** Seconds from the first playing report's position to the end (0: not known). */
    private var leftAtStart = 0
    private var endHandled = true
    /** The video whose end counted, until something plays again ([endedNow]). */
    private var countedEnd = ""

    /**
     * True if this report ([now]: elapsed realtime, ms) is the end of a video that played.
     * [positionSec] and [durationSec] as the page reports them (while playing, the position in
     * 10 s steps; 0: not known).
     */
    fun onState(
        videoId: String,
        playing: Boolean,
        ended: Boolean,
        now: Long,
        positionSec: Int = 0,
        durationSec: Int = 0
    ): Boolean {
        if (videoId.isBlank()) return false
        if (playing && !ended) {
            if (videoId != playingId || endHandled) {
                playingId = videoId
                playingSince = now
                leftAtStart = if (durationSec > 0) (durationSec - positionSec).coerceAtLeast(0) else 0
                endHandled = false
                countedEnd = ""
            }
            return false
        }
        if (!ended || videoId != playingId || endHandled) return false
        // Counted or not, this end is handled: a later report of the same end must not count.
        endHandled = true
        val counted = now - playingSince >= MIN_PLAYED_MS || leftAtStart > MIN_LEFT_AT_START_SEC
        if (counted) countedEnd = videoId
        return counted
    }

    /** [videoId]'s end was the last one counted, and nothing has played since. */
    fun endedNow(videoId: String): Boolean = videoId.isNotBlank() && videoId == countedEnd

    companion object {
        const val MIN_PLAYED_MS = 2_000L

        /**
         * The page reports a playing video's position in 10 s steps (rounded down), so more than
         * 12 s left by the report is more than 2 s left in fact.
         */
        const val MIN_LEFT_AT_START_SEC = 12
    }
}

/**
 * The queue on the phone (`noBackupFilesDir/play_queue.json`: it is this phone's listening
 * session, not part of backups or sync). A few kB at most; written whole, through a temporary
 * file so a write cut short leaves the last good copy. IO thread.
 */
class PlayQueueStore(private val file: File) {

    fun load(): List<QueuedVideo> = try {
        if (file.exists()) PlayQueueRule.fromJson(file.readText()) else emptyList()
    } catch (_: Exception) {
        emptyList()
    }

    fun save(queue: List<QueuedVideo>) {
        try {
            if (queue.isEmpty()) {
                file.delete()
                return
            }
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(PlayQueueRule.toJson(queue))
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        } catch (e: Exception) {
            android.util.Log.w("StreamShield", "Play queue not saved", e)
        }
    }
}

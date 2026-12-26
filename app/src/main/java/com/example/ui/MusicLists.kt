package com.example.ui

import com.example.browser.TemporaryList
import com.example.browser.TemporaryListClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random

/**
 * Songs put into YouTube Music's own queue in the loaded page (shield.js `musicQueueAdd`, through a
 * hidden `ytmusic-menu-service-item-renderer` with a `queueAddEndpoint`, YouTube Music's own Play
 * next / Add to queue). [atEnd]: after the queue's last song (Add to queue, or the rest of a long
 * list), else right after the song playing (Play next). [after]: only once this song plays and
 * its queue has loaded (a song added right after an open was wiped when the open's queue came).
 * [openIfEmpty]: if nothing could be added, the page opens the first song (Play next / Add to
 * queue of the app's lists; not for the rest of a list).
 */
data class MusicQueueAdd(
    val ids: List<String>,
    val atEnd: Boolean,
    val after: String = "",
    val openIfEmpty: Boolean = false
) {
    /** The page's argument (shield.js `musicQueueAdd`). */
    fun json(): String = JSONObject()
        .put("ids", JSONArray(ids))
        .put("at", if (atEnd) "end" else "next")
        .put("after", after)
        .put("openIfEmpty", openIfEmpty)
        .toString()
}

/**
 * How a YouTube Music playlist of the app's plays (pure; [MusicListPlayer] carries it out). A
 * temporary list holds at most [TemporaryList.MAX] songs: a longer playlist opens the window of 50
 * that holds the song tapped (so previous still works inside it), and the songs after the window
 * are added to the end of YouTube Music's queue; those before it are not in the queue.
 */
object MusicListPlan {
    /** Songs handed to YouTube Music for one Play at most (the window and what is appended). */
    const val QUEUE_MAX = 500

    /** A window of a list: indices [from, to). */
    data class Window(val from: Int, val to: Int) {
        val size: Int get() = to - from
    }

    /** The window of at most [max] songs of a [size]-song list that holds [start]. */
    fun window(size: Int, start: Int, max: Int = TemporaryList.MAX): Window {
        if (size <= 0) return Window(0, 0)
        val k = start.coerceIn(0, size - 1)
        if (size <= max) return Window(0, size)
        val from = ((k / max) * max).coerceAtMost(size - max)
        return Window(from, from + max)
    }

    /** The address that opens [videoId] at [index] (0-based) of the temporary list [listId] in YouTube Music. */
    fun openUrl(videoId: String, listId: String, index: Int): String =
        "$MUSIC_HOME_URL/watch?v=$videoId&list=$listId&index=${index + 1}"

    /** The address of a song alone (the fallback when YouTube makes no list). */
    fun songUrl(videoId: String): String = "$MUSIC_HOME_URL/watch?v=$videoId"

    /** YouTube Music's radio of a list, starting with [videoId] (its "Start radio" on a playlist: RDAMPL + the list). */
    fun listRadioUrl(videoId: String, listId: String): String = "$MUSIC_HOME_URL/watch?v=$videoId&list=RDAMPL$listId"

    /** The list in a random order (Shuffle; the app shuffles, then plays the order as a list from its first song). */
    fun shuffled(ids: List<String>, random: Random = Random.Default): List<String> = ids.shuffled(random)
}

/**
 * Plays the app's YouTube Music playlists in YouTube Music's own queue: a fresh temporary list
 * for each Play ([TemporaryListClient]), opened at the song asked for ([open], which opens inside
 * the loaded YouTube Music page when it can); the rest of a long list, or of a list YouTube made
 * no temporary list for, goes into the queue ([MusicQueueAdd], sent with the open). Play next / Add
 * to queue go into the queue of what plays ([queueAdd]), or simply play when YouTube Music plays
 * nothing ([ytmPlaying] false).
 *
 * One id YouTube does not know (a song removed since it was saved) makes YouTube Music's get_queue
 * add nothing at all, so the songs for the queue are checked first ([TemporaryListClient.knownAmong])
 * and only those YouTube accepted are sent. Only when YouTube answers no check at all (no
 * connection, a consent page) do they go unchecked (less those found unknown before); the page
 * then reports a failed add ([onFailed]).
 */
class MusicListPlayer(
    private val scope: CoroutineScope,
    private val lists: TemporaryListClient,
    /** Opens a YouTube Music address in the player page; [then]: songs to queue once it plays. */
    private val open: (url: String, then: MusicQueueAdd?) -> Unit,
    /** Songs into the queue of the song playing; the page answers to [onAccepted] / [onRefused]. */
    private val queueAdd: (MusicQueueAdd) -> Unit,
    /** A YouTube Music song is in the player now (playing or paused, not closed or ended). */
    private val ytmPlaying: () -> Boolean,
    private val banner: (String) -> Unit
) {
    private var playJob: Job? = null

    /** Plays [ids] as a list called [title] from [start] (Play: 0; a song tapped: its place). */
    fun play(ids: List<String>, title: String, start: Int = 0) {
        val songs = ids.filter { TemporaryList.isVideoId(it) }
        if (songs.isEmpty()) return
        val k = start.coerceIn(0, songs.size - 1)
        val w = MusicListPlan.window(songs.size, k)
        val window = songs.subList(w.from, w.to)
        val after = songs.subList(w.to, songs.size).take(MusicListPlan.QUEUE_MAX - window.size)
        playJob?.cancel()
        playJob = scope.launch {
            // The window's list and the check of the songs after it, at once.
            val (made, afterKnown) = coroutineScope {
                val m = async { lists.make(window, title) }
                val r = async { if (after.isEmpty()) emptyList() else lists.knownAmong(after) }
                m.await() to r.await()
            }
            if (made != null) {
                // The song asked for, or (if YouTube did not know it) the next one it knows.
                val startId = songs.subList(k, w.to).firstOrNull { it in made.ids } ?: made.ids.first()
                val inList = made.ids.toSet()
                val rest = (afterKnown ?: lists.withoutUnknown(after)).filter { it !in inList }
                open(
                    MusicListPlan.openUrl(startId, made.listId, made.ids.indexOf(startId)),
                    if (rest.isEmpty()) null else MusicQueueAdd(rest, atEnd = true, after = startId)
                )
            } else {
                // No temporary list (no answer, a consent page, nothing YouTube knows from the song
                // asked for to the end of the window): the first song not known to be unknown
                // alone, then the others, checked if YouTube answers.
                val fromK = songs.subList(k, w.to).filter { !lists.isUnknown(it) } + after
                val startId = fromK.firstOrNull { !lists.isUnknown(it) } ?: return@launch
                val others = fromK.filter { it != startId }.distinct().take(MusicListPlan.QUEUE_MAX - 1)
                val rest = if (others.isEmpty()) emptyList() else lists.knownAmong(others) ?: lists.withoutUnknown(others)
                open(MusicListPlan.songUrl(startId), if (rest.isEmpty()) null else MusicQueueAdd(rest, atEnd = false, after = startId))
            }
        }
    }

    /** Plays [ids] in a random order. */
    fun shuffle(ids: List<String>, title: String) = play(MusicListPlan.shuffled(ids), title, 0)

    /** "Play next": after the song playing, or plays them when YouTube Music plays nothing. */
    fun playNext(ids: List<String>, title: String = "") = enqueue(ids, title, atEnd = false)

    /** "Add to queue": at the end of the queue, or plays them when YouTube Music plays nothing. */
    fun addToQueue(ids: List<String>, title: String = "") = enqueue(ids, title, atEnd = true)

    private fun enqueue(ids: List<String>, title: String, atEnd: Boolean) {
        val songs = ids.filter { TemporaryList.isVideoId(it) }.distinct().take(MusicListPlan.QUEUE_MAX)
        if (songs.isEmpty()) return
        if (!ytmPlaying()) {
            play(songs, title, 0)
            return
        }
        if (songs.size == 1) {
            // One song needs no check: if YouTube does not know it, the page reports the failed add.
            queueAdd(MusicQueueAdd(songs, atEnd, openIfEmpty = true))
            return
        }
        scope.launch {
            val known = lists.knownAmong(songs) ?: lists.withoutUnknown(songs)
            if (known.isEmpty()) {
                banner("These songs are not available")
                return@launch
            }
            queueAdd(MusicQueueAdd(known, atEnd, openIfEmpty = true))
        }
    }

    /**
     * The page took [request]: the banner for the app's Play next / Add to queue (not for the
     * rest of a list, which goes in quietly).
     */
    fun onAccepted(request: MusicQueueAdd) {
        if (!request.openIfEmpty) return
        val n = request.ids.size
        banner(
            when {
                n == 1 && request.atEnd -> "Song added to queue"
                n == 1 -> "Song will play next"
                request.atEnd -> "$n songs added to queue"
                else -> "$n songs will play next"
            }
        )
    }

    /** YouTube Music did not take songs the page put into its queue ([rest]: the rest of a long list). */
    fun onFailed(rest: Boolean) {
        banner(if (rest) "Could not add the rest of the playlist to the queue" else "Could not add to queue")
    }

    /** The page could not take [request] (no YouTube Music there): its songs play instead. */
    fun onRefused(request: MusicQueueAdd) = play(request.ids, "", 0)

    /** YouTube Music's radio of a list (Start radio in a playlist's ⋮): from its first song on. */
    fun radio(ids: List<String>, title: String) {
        val songs = ids.filter { TemporaryList.isVideoId(it) }
        if (songs.isEmpty()) return
        playJob?.cancel()
        playJob = scope.launch {
            val made = lists.make(songs.take(TemporaryList.MAX), title)
            open(if (made != null) MusicListPlan.listRadioUrl(made.ids.first(), made.listId) else radioUrl(songs.first()), null)
        }
    }

    companion object {
        /** YouTube Music's radio of one song (the music home's "Mixed for you", a song's Start radio). */
        fun radioUrl(videoId: String): String = "$MUSIC_HOME_URL/watch?v=$videoId&list=RDAMVM$videoId"
    }
}

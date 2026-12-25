package com.example.ui

import com.example.data.ShieldPreferencesState
import com.example.engine.AdBlockShieldEngine
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** The play queue's rules ([PlayQueueRule], [QueueEndWatch], [PlayQueueStore]). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlayQueueTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun v(n: Int) = QueuedVideo("video%05d0a".format(n).take(11), "Title $n", "Channel $n", "UC$n", 60 * n)
    private val a = v(1)
    private val b = v(2)
    private val c = v(3)
    private fun ids(queue: List<QueuedVideo>) = queue.map { it.videoId }
    private val playing = PlayerNow(videoId = "nowPlaying1")

    @Test
    fun `add puts a video last and play next puts it first`() {
        var q = PlayQueueRule.add(emptyList(), a).queue
        q = PlayQueueRule.add(q, b).queue
        assertEquals(ids(listOf(a, b)), ids(q))
        val next = PlayQueueRule.playNext(q, c)
        assertEquals(PlayQueueRule.Result.PLAYS_NEXT, next.result)
        assertEquals(ids(listOf(c, a, b)), ids(next.queue))
    }

    @Test
    fun `the same video is queued once`() {
        val q = listOf(a, b, c)
        // Add to queue: an already queued video stays where it is.
        val added = PlayQueueRule.add(q, b)
        assertEquals(PlayQueueRule.Result.ALREADY_QUEUED, added.result)
        assertEquals(ids(q), ids(added.queue))
        // Play next: it moves to the front, still once.
        val moved = PlayQueueRule.playNext(q, c)
        assertEquals(PlayQueueRule.Result.PLAYS_NEXT, moved.result)
        assertEquals(ids(listOf(c, a, b)), ids(moved.queue))
    }

    @Test
    fun `a full queue takes no more, but play next can still move a queued video`() {
        val full = (1..PlayQueueRule.MAX_SIZE).map { v(it) }
        assertEquals(PlayQueueRule.Result.FULL, PlayQueueRule.add(full, v(9999)).result)
        assertEquals(PlayQueueRule.Result.FULL, PlayQueueRule.playNext(full, v(9999)).result)
        val moved = PlayQueueRule.playNext(full, full.last())
        assertEquals(PlayQueueRule.Result.PLAYS_NEXT, moved.result)
        assertEquals(full.last().videoId, moved.queue.first().videoId)
        assertEquals(PlayQueueRule.MAX_SIZE, moved.queue.size)
    }

    @Test
    fun `remove, move and a queued video that starts playing`() {
        val q = listOf(a, b, c)
        assertEquals(ids(listOf(a, c)), ids(PlayQueueRule.remove(q, b.videoId)))
        assertEquals(ids(listOf(c, a, b)), ids(PlayQueueRule.move(q, 2, 0)))       // move to top
        assertEquals(ids(listOf(b, a, c)), ids(PlayQueueRule.move(q, 1, 0)))       // move up
        assertEquals(ids(listOf(a, c, b)), ids(PlayQueueRule.move(q, 1, 2)))       // move down
        assertEquals(ids(q), ids(PlayQueueRule.move(q, 5, 0)))                     // not in it
        assertEquals(ids(listOf(b, c, a)), ids(PlayQueueRule.move(q, 0, 99)))      // clamped
        // Tapped in a list while queued: it leaves the queue.
        assertEquals(ids(listOf(a, c)), ids(PlayQueueRule.started(q, b.videoId)))
        assertEquals(ids(q), ids(PlayQueueRule.started(q, "notQueued01")))
    }

    @Test
    fun `at the end of a video the first queued one opens, without a queue the page goes on`() {
        assertEquals(a, PlayQueueRule.next(listOf(a, b), playing))
        // Empty queue: null, so YouTube's autoplay / the mix / the playlist go on as before.
        assertNull(PlayQueueRule.next(emptyList(), playing))
        // The sleep timer stops at the end of this video: nothing opens.
        assertNull(PlayQueueRule.next(listOf(a), playing, sleepAtEnd = true))
        // A YouTube Music song or a download plays: their own queues go on.
        assertNull(PlayQueueRule.next(listOf(a), playing.copy(musicPage = true)))
        assertNull(PlayQueueRule.next(listOf(a), playing.copy(webPlayback = false)))
        assertNull(PlayQueueRule.next(listOf(a), playing.copy(short = true)))
        assertNull(PlayQueueRule.next(listOf(a), PlayerNow(videoId = "")))
    }

    @Test
    fun `with no YouTube video in the player, queueing starts the video at once`() {
        assertFalse(PlayQueueRule.startsNow(playing))
        assertTrue(PlayQueueRule.startsNow(PlayerNow(videoId = "")))
        assertTrue(PlayQueueRule.startsNow(playing.copy(closed = true)))
        assertTrue(PlayQueueRule.startsNow(playing.copy(musicPage = true)))
        assertTrue(PlayQueueRule.startsNow(playing.copy(webPlayback = false)))
        assertTrue(PlayQueueRule.startsNow(playing.copy(short = true)))
    }

    @Test
    fun `songs and Shorts are not queued`() {
        assertTrue(PlayQueueRule.canQueue(DownloadTarget("abcdefghijk", "t", "c")))
        assertFalse(PlayQueueRule.canQueue(DownloadTarget("abcdefghijk", "t", "c", isMusic = true)))
        assertFalse(PlayQueueRule.canQueue(DownloadTarget("abcdefghijk", "t", "c", isShort = true)))
        assertFalse(PlayQueueRule.canQueue(DownloadTarget("not an id", "t", "c")))
    }

    @Test
    fun `the queue survives a restart`() {
        val q = listOf(a, b.copy(channelId = "", durationSec = 0), c)
        assertEquals(q, PlayQueueRule.fromJson(PlayQueueRule.toJson(q)))
        val store = PlayQueueStore(File(folder.root, "play_queue.json"))
        assertEquals(emptyList<QueuedVideo>(), store.load())
        store.save(q)
        assertEquals(q, PlayQueueStore(File(folder.root, "play_queue.json")).load())
        // Cleared: the file goes.
        store.save(emptyList())
        assertFalse(File(folder.root, "play_queue.json").exists())
        assertEquals(emptyList<QueuedVideo>(), store.load())
    }

    @Test
    fun `a broken or odd file gives what can be read`() {
        assertEquals(emptyList<QueuedVideo>(), PlayQueueRule.fromJson("not json"))
        val odd = """{"v":1,"items":[{"id":"abcdefghijk","t":"A"},{"id":"bad"},{"id":"abcdefghijk","t":"again"},{"t":"no id"}]}"""
        assertEquals(listOf(QueuedVideo("abcdefghijk", "A", "")), PlayQueueRule.fromJson(odd))
    }

    @Test
    fun `the end of a video counts once, and only for a video that played`() {
        val watch = QueueEndWatch()
        assertFalse(watch.onState("videoAAAAAA", playing = false, ended = true, now = 0))      // never played
        assertFalse(watch.onState("videoAAAAAA", playing = true, ended = false, now = 1_000))
        assertTrue(watch.onState("videoAAAAAA", playing = false, ended = true, now = 300_000))
        assertFalse(watch.onState("videoAAAAAA", playing = false, ended = true, now = 301_000))  // the same end again
        // Played again from the start: its next end counts.
        assertFalse(watch.onState("videoAAAAAA", playing = true, ended = false, now = 310_000))
        assertTrue(watch.onState("videoAAAAAA", playing = false, ended = true, now = 400_000))
    }

    @Test
    fun `an in-page open does not count the old video's end as the new one's`() {
        val watch = QueueEndWatch()
        watch.onState("videoAAAAAA", playing = true, ended = false, now = 0)
        assertTrue(watch.onState("videoAAAAAA", playing = false, ended = true, now = 100_000))
        // The app opened B inside the page: the address names B while A's ended media is still there.
        assertFalse(watch.onState("videoBBBBBB", playing = false, ended = true, now = 100_100))
        // "Next" pressed while A played: the address names B while A plays on, and A ends at once.
        val next = QueueEndWatch()
        next.onState("videoAAAAAA", playing = true, ended = false, now = 0)
        next.onState("videoBBBBBB", playing = true, ended = false, now = 50_000)
        assertFalse(next.onState("videoBBBBBB", playing = false, ended = true, now = 50_500))
        assertFalse(next.onState("videoBBBBBB", playing = false, ended = true, now = 53_000))
        // B itself then plays to its end.
        next.onState("videoBBBBBB", playing = true, ended = false, now = 54_000)
        assertTrue(next.onState("videoBBBBBB", playing = false, ended = true, now = 200_000))
    }

    @Test
    fun `the player page is told when videos are queued`() {
        val prefs = ShieldPreferencesState()
        assertTrue(JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = false, appQueue = true)).getBoolean("appQueue"))
        assertFalse(JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = false)).getBoolean("appQueue"))
        // Only the player page plays videos.
        assertFalse(JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = false, role = "browse", appQueue = true)).getBoolean("appQueue"))
    }
}

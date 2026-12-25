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
    fun `after a video that ended and stayed ended, the queue moves on at once`() {
        val ended = playing.copy(ended = true)
        // Queued then, or Play pressed then: the first queued video opens (nothing else would).
        assertTrue(PlayQueueRule.movesOnNow(ended))
        assertFalse(PlayQueueRule.startsNow(ended))
        assertEquals(a, PlayQueueRule.next(listOf(a, b), ended))
        // Still playing: it waits behind the video.
        assertFalse(PlayQueueRule.movesOnNow(playing))
        // No YouTube video in the player: that is startsNow's case, not this one.
        assertFalse(PlayQueueRule.movesOnNow(ended.copy(closed = true)))
        assertFalse(PlayQueueRule.movesOnNow(ended.copy(musicPage = true)))
        assertFalse(PlayQueueRule.movesOnNow(ended.copy(webPlayback = false)))
    }

    @Test
    fun `a video counts as ended only after its own end was counted, until something plays`() {
        val watch = QueueEndWatch()
        assertFalse(watch.endedNow("videoAAAAAA"))
        watch.onState("videoAAAAAA", playing = true, ended = false, now = 0)
        assertFalse(watch.endedNow("videoAAAAAA"))
        assertTrue(watch.onState("videoAAAAAA", playing = false, ended = true, now = 60_000))
        assertTrue(watch.endedNow("videoAAAAAA"))
        // The address names another video (an in-page open) over A's ended media: not B's end.
        assertFalse(watch.onState("videoBBBBBB", playing = false, ended = true, now = 60_100))
        assertFalse(watch.endedNow("videoBBBBBB"))
        // B plays: nothing has ended now.
        watch.onState("videoBBBBBB", playing = true, ended = false, now = 61_000)
        assertFalse(watch.endedNow("videoAAAAAA"))
        assertFalse(watch.endedNow("videoBBBBBB"))
        assertFalse(watch.endedNow(""))
    }

    @Test
    fun `a video moved straight to its end counts, the old video's last moment under a new address does not`() {
        // Opened, seen playing near its start, then moved to its last seconds: it ends within 2 s
        // of starting, and still counts (the device check: "seek near the end, lock the phone").
        val seek = QueueEndWatch()
        seek.onState("videoAAAAAA", playing = true, ended = false, now = 0, positionSec = 0, durationSec = 600)
        seek.onState("videoAAAAAA", playing = true, ended = false, now = 400, positionSec = 590, durationSec = 600)
        assertTrue(seek.onState("videoAAAAAA", playing = false, ended = true, now = 1_500, positionSec = 600, durationSec = 600))
        assertTrue(seek.endedNow("videoAAAAAA"))
        // "Next" pressed in A's last second: the address names B while A plays on (its position
        // in 10 s steps: 590 of 600) and ends at once: not B's end.
        val stale = QueueEndWatch()
        stale.onState("videoAAAAAA", playing = true, ended = false, now = 0, positionSec = 0, durationSec = 600)
        stale.onState("videoBBBBBB", playing = true, ended = false, now = 599_000, positionSec = 590, durationSec = 600)
        assertFalse(stale.onState("videoBBBBBB", playing = false, ended = true, now = 599_800, positionSec = 600, durationSec = 600))
        assertFalse(stale.endedNow("videoBBBBBB"))
        // A short video (unknown or under 13 s left) still needs the 2 s of play.
        val short = QueueEndWatch()
        short.onState("videoCCCCCC", playing = true, ended = false, now = 0, positionSec = 0, durationSec = 12)
        assertFalse(short.onState("videoCCCCCC", playing = false, ended = true, now = 1_000, positionSec = 12, durationSec = 12))
        val live = QueueEndWatch()
        live.onState("videoDDDDDD", playing = true, ended = false, now = 0)
        assertFalse(live.onState("videoDDDDDD", playing = false, ended = true, now = 1_000))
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
    fun `a pick queued from For you or a Home chip keeps its list, also after a restart`() {
        val fromForYou = QueuedVideo.of(DownloadTarget("forYouAAAAA", "Pick", "Channel", listSurface = com.example.recommend.RecLog.SURFACE_HOME))
        val fromChip = QueuedVideo.of(DownloadTarget("forYouBBBBB", "Pick", "Channel", listSurface = com.example.recommend.RecLog.SURFACE_HOME_CHIP))
        val elsewhere = QueuedVideo.of(DownloadTarget("historyCCCC", "Video", "Channel"))
        assertEquals("h", fromForYou.fromSurface)
        assertEquals("hc", fromChip.fromSurface)
        assertEquals("", elsewhere.fromSurface)
        // With the list, page and place it had when queued (the ViewModel adds them from For you).
        val q = listOf(fromForYou.copy(fromGeneration = 5, fromPage = 0, fromPlace = 3), fromChip.copy(fromGeneration = 5, fromPage = 1, fromPlace = 9), elsewhere)
        val store = PlayQueueStore(File(folder.root, "play_queue_sf.json"))
        store.save(q)
        assertEquals(q, PlayQueueStore(File(folder.root, "play_queue_sf.json")).load())
        // Only a pick carries the list in the file.
        assertEquals(2, Regex("\"sf\"").findAll(PlayQueueRule.toJson(q)).count())
        // A file from before has none: read as not a pick.
        assertEquals(-1, PlayQueueRule.fromJson("""{"v":1,"items":[{"id":"forYouAAAAA","t":"Pick","c":"Channel","sf":"h"}]}""").single().fromGeneration)
    }

    @Test
    fun `the same video queued again keeps the For you list it was chosen from`() {
        val pick = QueuedVideo("forYouAAAAA", "Pick", "Channel", fromSurface = "h", fromGeneration = 5, fromPage = 0, fromPlace = 2)
        val plain = QueuedVideo("forYouAAAAA", "Pick", "Channel")
        // Play next from History after queueing it from For you: still the pick.
        assertEquals(pick, PlayQueueRule.playNext(listOf(b, pick), plain).queue.first())
        // Add to queue from For you after queueing it from History: it becomes the pick, in place.
        val added = PlayQueueRule.add(listOf(b, plain), pick)
        assertEquals(PlayQueueRule.Result.ALREADY_QUEUED, added.result)
        assertEquals(listOf(b, pick), added.queue)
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

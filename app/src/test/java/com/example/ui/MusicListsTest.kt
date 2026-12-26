package com.example.ui

import com.example.browser.BrowserController
import com.example.browser.TemporaryListClient
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.random.Random

/**
 * The app's YouTube Music playlists play in YouTube Music's own queue (MusicListPlan,
 * MusicListPlayer): a temporary list opened at the song asked for, the rest of a long list
 * queued after it, Play next / Add to queue into the queue of what plays.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MusicListsTest {

    private val list = "TLGGzGbEh0dHiuMyNjEyMjAyNg"

    private fun ids(n: Int) = (1..n).map { "song" + it.toString().padStart(7, '0') }

    /** watch_videos: a list (or, with [noList], a consent page) for every request. */
    private fun lists(noList: Boolean = false, unknown: Set<String> = emptySet()): TemporaryListClient {
        val fake = Interceptor { chain ->
            val asked = chain.request().url.queryParameter("video_ids").orEmpty().split(',')
            val location = when {
                noList -> "https://consent.youtube.com/m"
                asked.any { it in unknown } -> "https://www.youtube.com/watch?v=${asked.first()}"
                else -> "https://www.youtube.com/watch?v=${asked.first()}&list=$list"
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(303).message("See Other")
                .header("Location", location).body("".toResponseBody(null)).build()
        }
        return TemporaryListClient(OkHttpClient.Builder().followRedirects(false).addInterceptor(fake).build())
    }

    private class Calls {
        val opened = ArrayList<Pair<String, MusicQueueAdd?>>()
        val queued = ArrayList<MusicQueueAdd>()
        val banners = ArrayList<String>()
    }

    /** Runs [block] with a player whose work finishes before this returns (runBlocking waits for its children). */
    private fun withPlayer(
        playing: Boolean = true,
        noList: Boolean = false,
        unknown: Set<String> = emptySet(),
        client: TemporaryListClient = lists(noList, unknown),
        block: (MusicListPlayer) -> Unit
    ): Calls {
        val calls = Calls()
        runBlocking {
            val player = MusicListPlayer(
                scope = this,
                lists = client,
                open = { url, then -> calls.opened.add(url to then) },
                queueAdd = { calls.queued.add(it) },
                ytmPlaying = { playing },
                banner = { calls.banners.add(it) }
            )
            block(player)
        }
        return calls
    }

    @Test
    fun `windows of fifty hold the song asked for`() {
        assertEquals(MusicListPlan.Window(0, 0), MusicListPlan.window(0, 0))
        assertEquals(MusicListPlan.Window(0, 12), MusicListPlan.window(12, 7))
        assertEquals(MusicListPlan.Window(0, 50), MusicListPlan.window(120, 49))
        assertEquals(MusicListPlan.Window(50, 100), MusicListPlan.window(120, 50))
        // The last window is always full: 70 to 120 for song 110 of 120.
        assertEquals(MusicListPlan.Window(70, 120), MusicListPlan.window(120, 110))
        assertEquals(MusicListPlan.Window(70, 120), MusicListPlan.window(120, 500))
    }

    @Test
    fun `addresses and the page's argument`() {
        assertEquals("https://music.youtube.com/watch?v=song0000003&list=$list&index=3", MusicListPlan.openUrl("song0000003", list, 2))
        assertEquals("https://music.youtube.com/watch?v=song0000001&list=RDAMPL$list", MusicListPlan.listRadioUrl("song0000001", list))
        val json = JSONObject(MusicQueueAdd(listOf("a0000000001", "a0000000002"), atEnd = true, after = "b0000000001", openIfEmpty = false).json())
        assertEquals(2, json.getJSONArray("ids").length())
        assertEquals("end", json.getString("at"))
        assertEquals("b0000000001", json.getString("after"))
        assertEquals("next", JSONObject(MusicQueueAdd(listOf("a0000000001"), atEnd = false).json()).getString("at"))
        val order = MusicListPlan.shuffled(ids(20), Random(7))
        assertEquals(ids(20).toSet(), order.toSet())
        assertTrue(order != ids(20))
    }

    @Test
    fun `play opens the list at the song tapped`() {
        val calls = withPlayer { it.play(ids(5), "Road trip", start = 2) }
        assertEquals(1, calls.opened.size)
        assertEquals(MusicListPlan.openUrl("song0000003", list, 2), calls.opened[0].first)
        assertNull(calls.opened[0].second)
    }

    @Test
    fun `a long list queues the songs after its window`() {
        val calls = withPlayer { it.play(ids(120), "Long", start = 60) }
        val (url, then) = calls.opened.single()
        // Window 50..100: song 61 is its 11th.
        assertEquals(MusicListPlan.openUrl("song0000061", list, 10), url)
        assertEquals(ids(120).subList(100, 120), then!!.ids)
        assertTrue(then.atEnd)
        assertEquals("song0000061", then.after)
    }

    @Test
    fun `without a temporary list the song plays and the rest follow it`() {
        val calls = withPlayer(noList = true) { it.play(ids(4), "Mix", start = 1) }
        val (url, then) = calls.opened.single()
        assertEquals("https://music.youtube.com/watch?v=song0000002", url)
        assertEquals(listOf("song0000003", "song0000004"), then!!.ids)
        assertTrue(!then.atEnd)
        assertEquals("song0000002", then.after)
    }

    @Test
    fun `a song YouTube does not know is skipped`() {
        val calls = withPlayer(unknown = setOf("song0000002")) { it.play(ids(4), "Mix", start = 1) }
        // Song 2 was asked for but is left out: the list starts at song 3, its 2nd entry.
        assertEquals(MusicListPlan.openUrl("song0000003", list, 1), calls.opened.single().first)
    }

    @Test
    fun `play next goes into the queue of what plays`() {
        lateinit var player: MusicListPlayer
        val calls = withPlayer(playing = true) {
            player = it
            it.playNext(listOf("song0000001"))
            it.addToQueue(ids(3))
        }
        assertEquals(0, calls.opened.size)
        assertEquals(listOf("song0000001"), calls.queued[0].ids)
        assertTrue(!calls.queued[0].atEnd && calls.queued[0].openIfEmpty)
        assertEquals(ids(3), calls.queued[1].ids)
        assertTrue(calls.queued[1].atEnd)
        // The banner waits for the page's 'ok'.
        assertTrue(calls.banners.isEmpty())
        calls.queued.forEach { player.onAccepted(it) }
        assertEquals(listOf("Song will play next", "3 songs added to queue"), calls.banners)
        // The rest of a list goes in quietly; a failed add is said.
        player.onAccepted(MusicQueueAdd(ids(2), atEnd = true, after = "song0000009"))
        player.onFailed(rest = false)
        player.onFailed(rest = true)
        assertEquals(
            listOf("Could not add to queue", "Could not add the rest of the playlist to the queue"),
            calls.banners.drop(2)
        )
    }

    @Test
    fun `two removed songs in a full window still play the rest`() {
        // Before, 2 unknown ids in 50 ran out of requests in most placements: the song played alone
        // and the others went unchecked to get_queue, which added none.
        val all = ids(50)
        val gone = setOf(all[9], all[40])
        val calls = withPlayer(unknown = gone) { it.play(all, "Big", start = 0) }
        val (url, then) = calls.opened.single()
        assertEquals(MusicListPlan.openUrl("song0000001", list, 0), url)
        assertNull(then)
    }

    @Test
    fun `a removed song after the window is not queued`() {
        val all = ids(120)
        val gone = all[110]
        val calls = withPlayer(unknown = setOf(gone)) { it.play(all, "Long", start = 60) }
        val then = calls.opened.single().second!!
        assertEquals(all.subList(100, 120) - gone, then.ids)
        assertEquals("song0000061", then.after)
    }

    @Test
    fun `play next of a whole list leaves removed songs out`() {
        val calls = withPlayer(playing = true, unknown = setOf("song0000003")) { it.addToQueue(ids(5)) }
        assertEquals(ids(5) - "song0000003", calls.queued.single().ids)
    }

    @Test
    fun `without any answer the songs go unchecked`() {
        // A consent page: nothing can be checked, so the songs are sent as they are (the page
        // reports a failed add if one is unknown).
        val calls = withPlayer(playing = true, noList = true) { it.addToQueue(ids(3)) }
        assertEquals(ids(3), calls.queued.single().ids)
    }

    @Test
    fun `songs wait for a loading YouTube Music page`() {
        val m = "https://music.youtube.com/watch?v=song0000001"
        assertEquals(BrowserController.MusicQueueStep.SEND, BrowserController.musicQueueStep(m, 100, retrying = false))
        assertEquals(BrowserController.MusicQueueStep.HOLD, BrowserController.musicQueueStep(m, 40, retrying = false))
        assertEquals(BrowserController.MusicQueueStep.HOLD, BrowserController.musicQueueStep(m, 100, retrying = true))
        assertEquals(BrowserController.MusicQueueStep.REFUSE, BrowserController.musicQueueStep("https://m.youtube.com/watch?v=abc", 100, retrying = false))
        assertEquals(BrowserController.MusicQueueStep.REFUSE, BrowserController.musicQueueStep(null, 100, retrying = false))
    }

    @Test
    fun `with nothing playing play next just plays`() {
        val calls = withPlayer(playing = false) { it.addToQueue(listOf("song0000001", "song0000002")) }
        assertEquals(0, calls.queued.size)
        assertEquals(MusicListPlan.openUrl("song0000001", list, 0), calls.opened.single().first)
    }

    @Test
    fun `shuffle and radio`() {
        val calls = withPlayer {
            it.shuffle(ids(6), "Mix")
        }
        val url = calls.opened.single().first
        assertTrue(url.contains("&list=$list&index=1"))
        val radio = withPlayer { it.radio(ids(3), "Mix") }
        assertEquals(MusicListPlan.listRadioUrl("song0000001", list), radio.opened.single().first)
        val songRadio = withPlayer(noList = true) { it.radio(ids(3), "Mix") }
        assertEquals(MusicListPlayer.radioUrl("song0000001"), songRadio.opened.single().first)
    }
}

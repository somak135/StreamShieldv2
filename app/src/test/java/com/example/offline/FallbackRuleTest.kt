package com.example.offline

import org.junit.Assert.assertEquals
import org.junit.Test

/** Playing downloaded songs when the connection is gone (pure Kotlin, no Android). */
class FallbackRuleTest {
    private val now = 1_000_000_000L

    private fun web(playing: Boolean, stallAt: Long = 0L, userPaused: Boolean = false, music: Boolean = true) =
        WebSnapshot(isMusicPage = music, isPlaying = playing, userPaused = userPaused, stallAt = stallAt)

    private fun song(id: String, artist: String = "Artist $id", cached: Boolean = false, rank: Int = Int.MAX_VALUE) =
        LocalSong(id, "Song $id", artist, "", 200, cached, rank)

    @Test
    fun `no internet at the end of a song switches almost at once`() {
        assertEquals(FallbackTrigger.NONE, FallbackRule.trigger(now, false, web(false), now - 1_000))
        assertEquals(FallbackTrigger.NO_CONNECTION, FallbackRule.trigger(now, false, web(false), now - 1_500))
    }

    @Test
    fun `with internet, a next song that does not start switches after 10 s`() {
        assertEquals(FallbackTrigger.NONE, FallbackRule.trigger(now, true, web(false), now - 9_000))
        assertEquals(FallbackTrigger.NOT_STARTING, FallbackRule.trigger(now, true, web(false), now - 10_000))
    }

    @Test
    fun `waiting for data switches after 10 s, 5 s without internet`() {
        assertEquals(FallbackTrigger.NONE, FallbackRule.trigger(now, true, web(true, stallAt = now - 9_000), 0))
        assertEquals(FallbackTrigger.STALLED, FallbackRule.trigger(now, true, web(true, stallAt = now - 10_000), 0))
        assertEquals(FallbackTrigger.STALLED, FallbackRule.trigger(now, false, web(true, stallAt = now - 5_000), 0))
        assertEquals(FallbackTrigger.NONE, FallbackRule.trigger(now, false, web(true), 0))
    }

    @Test
    fun `never after the user paused, or outside YouTube Music`() {
        assertEquals(FallbackTrigger.NONE, FallbackRule.trigger(now, false, web(false, userPaused = true), now - 60_000))
        assertEquals(FallbackTrigger.NONE, FallbackRule.trigger(now, false, web(false, music = false), now - 60_000))
        assertEquals(FallbackTrigger.NONE, FallbackRule.trigger(now, false, web(false), 0))
    }

    @Test
    fun `queue songs first, then listed with the current one, same artist, smart rank`() {
        val available = listOf(
            song("rank2", rank = 2), song("rank1", rank = 1), song("q2", cached = true), song("q1", cached = true),
            song("listed"), song("sameArtist", artist = "Band - Topic"), song("cur", cached = true)
        )
        val order = FallbackRule.order(
            currentId = "cur",
            currentArtistKey = "band",
            queueAfter = listOf("q1", "missing", "q2"),
            listedWith = setOf("listed"),
            available = available,
            recentlyPlayed = emptySet()
        )
        assertEquals(listOf("q1", "q2", "listed", "sameArtist", "rank1", "rank2"), order.map { it.videoId })
    }

    @Test
    fun `recently played songs are left out except in the queue, and a song is listed once`() {
        val available = listOf(song("q1", cached = true), song("q1"), song("recent", rank = 1), song("other", rank = 5))
        val order = FallbackRule.order("cur", "", listOf("q1"), emptySet(), available, recentlyPlayed = setOf("recent", "q1"))
        assertEquals(listOf("q1", "other"), order.map { it.videoId })
        assertEquals(false, order.first().cached)   // the download is preferred over the cached copy
    }

    @Test
    fun `back to YouTube Music once the connection is stable, later after a weak signal`() {
        val start = 1_000_000L
        // Switched while offline; the connection came back 25 s ago.
        assertEquals(true, FallbackRule.mayReturn(start + 60_000, true, start + 35_000, start))
        assertEquals(false, FallbackRule.mayReturn(start + 50_000, true, start + 35_000, start))
        assertEquals(false, FallbackRule.mayReturn(start + 60_000, false, start + 35_000, start))
        // Not before 20 s after the switch, even if online for long.
        assertEquals(false, FallbackRule.mayReturn(start + 10_000, true, start + 5_000 - 60_000, start))
        // Switched while Android reported a connection (weak signal): only after 5 min.
        assertEquals(false, FallbackRule.mayReturn(start + 60_000, true, start - 600_000, start))
        assertEquals(true, FallbackRule.mayReturn(start + 300_000, true, start - 600_000, start))
    }

    @Test
    fun `YouTube Music continues after the last queue song that played`() {
        val queue = listOf("cur", "q1", "q2", "q3")
        assertEquals(1, FallbackRule.resumeIndex(queue, listOf("cur")))
        assertEquals(3, FallbackRule.resumeIndex(queue, listOf("cur", "q1", "x", "q2")))
        assertEquals(0, FallbackRule.resumeIndex(queue, listOf("x")))
    }

    @Test
    fun `a tap on Play goes back with the downloaded song, at its place`() {
        val queue = listOf("cur", "q1", "q2", "q3")
        // q2 (in the queue) was playing from the downloads, 83.9 s in.
        assertEquals(ReturnTarget("q2", 83, true), FallbackRule.userReturn(false, "q2", 83_900, 200_000, false, queue, listOf("cur", "q2")))
        // A downloaded song from outside the queue: YouTube Music plays it without the list.
        assertEquals(ReturnTarget("dl", 10, false), FallbackRule.userReturn(false, "dl", 10_000, 200_000, false, queue, listOf("cur", "dl")))
        // Length not known: resumed where it is.
        assertEquals(ReturnTarget("q2", 30, true), FallbackRule.userReturn(false, "q2", 30_000, 0, false, queue, listOf("cur")))
    }

    @Test
    fun `a tap on Play at the end of the song, or on Next, goes on with the queue`() {
        val queue = listOf("cur", "q1", "q2", "q3")
        // Ended, or within 5 s of the end: the next queue song, from its start.
        assertEquals(ReturnTarget("q3", 0, true), FallbackRule.userReturn(false, "q2", 200_000, 200_000, true, queue, listOf("cur", "q2")))
        assertEquals(ReturnTarget("q3", 0, true), FallbackRule.userReturn(false, "q2", 195_000, 200_000, false, queue, listOf("cur", "q2")))
        // Just over 5 s before the end: still resumed there.
        assertEquals(ReturnTarget("q1", 194, true), FallbackRule.userReturn(false, "q1", 194_999, 200_000, false, queue, listOf("cur")))
        // Next: after the song playing, also when it has not been counted as played yet.
        assertEquals(ReturnTarget("q2", 0, true), FallbackRule.userReturn(true, "q1", 10_000, 200_000, false, queue, listOf("cur")))
        // Next on a song from outside the queue: after the last queue song that played.
        assertEquals(ReturnTarget("q2", 0, true), FallbackRule.userReturn(true, "dl", 10_000, 200_000, false, queue, listOf("cur", "q1", "dl")))
        // Nothing left in the queue: no return (the downloads player handles the tap).
        assertEquals(null, FallbackRule.userReturn(true, "q3", 10_000, 200_000, false, queue, listOf("cur", "q3")))
        assertEquals(null, FallbackRule.userReturn(true, "dl", 10_000, 200_000, false, emptyList(), listOf("dl")))
    }

    @Test
    fun `the downloads player covers YouTube Music's song screen at the switch`() {
        assertEquals(true, FallbackRule.coversSongScreen(playerExpanded = true, musicTab = false, musicPageShown = false, songPage = false))
        assertEquals(true, FallbackRule.coversSongScreen(playerExpanded = false, musicTab = true, musicPageShown = true, songPage = true))
        // YouTube Music's search or album page, the music home, another tab: left as they are.
        assertEquals(false, FallbackRule.coversSongScreen(playerExpanded = false, musicTab = true, musicPageShown = true, songPage = false))
        assertEquals(false, FallbackRule.coversSongScreen(playerExpanded = false, musicTab = true, musicPageShown = false, songPage = true))
        assertEquals(false, FallbackRule.coversSongScreen(playerExpanded = false, musicTab = false, musicPageShown = true, songPage = true))
    }

    @Test
    fun `a tap goes back at once only when the connection came back`() {
        val start = 5_000_000L
        // Switched without a connection, now online: at once, without the 20 s waits.
        assertEquals(true, FallbackRule.userMayReturn(start + 1_000, true, start + 500, start, offlineAtSwitch = true))
        // The connection dropped after the switch and came back.
        assertEquals(true, FallbackRule.userMayReturn(start + 30_000, true, start + 29_000, start, offlineAtSwitch = false))
        // Still offline: the downloads player keeps the tap.
        assertEquals(false, FallbackRule.userMayReturn(start + 30_000, false, start + 10_000, start, offlineAtSwitch = true))
        // A weak signal: Android reported a connection all along (YouTube Music was failing on it),
        // so Next and Play stay with the downloads ...
        assertEquals(false, FallbackRule.userMayReturn(start + 60_000, true, start - 3_600_000, start, offlineAtSwitch = false))
        // ... until 5 minutes after the switch, as for going back by itself.
        assertEquals(true, FallbackRule.userMayReturn(start + 300_000, true, start - 3_600_000, start, offlineAtSwitch = false))
    }

    @Test
    fun `the song gone back to at a tap is watched for not starting wherever it starts`() {
        // Gone back at 83 s and not playing there: the switch watches it (it happens again if
        // YouTube Music cannot start it), also when it is the song played before the switch.
        assertEquals(true, FallbackRule.expectsPlayback("q2", "cur", 83, false, false, returningTo = "q2"))
        assertEquals(true, FallbackRule.expectsPlayback("cur", "cur", 83, false, false, returningTo = "cur"))
        // Otherwise as before: another song only at its start, a song ended only with autoplay,
        // a song paused in the middle never.
        assertEquals(false, FallbackRule.expectsPlayback("q2", "cur", 83, false, true, returningTo = ""))
        assertEquals(true, FallbackRule.expectsPlayback("q2", "cur", 1, false, false, returningTo = ""))
        assertEquals(true, FallbackRule.expectsPlayback("cur", "cur", 200, true, true, returningTo = ""))
        assertEquals(false, FallbackRule.expectsPlayback("cur", "cur", 200, true, false, returningTo = ""))
        assertEquals(false, FallbackRule.expectsPlayback("cur", "cur", 83, false, true, returningTo = "q2"))
    }

    @Test
    fun `a song in the player bar under a search page switches like one on its own page`() {
        // shield.js names the song YouTube Music's player holds when the address has none (a
        // search, album, artist or home page shows). The song ended there: named, as ended.
        // The rule itself is unchanged; this documents what it decides on those reports (the
        // ViewModel path with them is MusicStandInVmTest).
        assertEquals(true, FallbackRule.expectsPlayback("cur", "cur", 200, reachedEnd = true, autoplayGoesOn = true, returningTo = ""))
        // Without a connection the switch follows 1.5 s later, as on the song's own page.
        assertEquals(FallbackTrigger.NO_CONNECTION, FallbackRule.trigger(now, false, web(false), now - 1_500))
        // YouTube Music moved on: its player names the next song, not started, no length.
        assertEquals(true, FallbackRule.expectsPlayback("next", "cur", 0, reachedEnd = false, autoplayGoesOn = true, returningTo = ""))
        // What was reported before: the last song at 0:00 with no length, which looked like a
        // song paused at its start and never switched.
        assertEquals(false, FallbackRule.expectsPlayback("cur", "cur", 0, reachedEnd = false, autoplayGoesOn = true, returningTo = ""))
    }
}

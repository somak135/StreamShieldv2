package com.example.offline

import com.example.download.AudioCandidate
import com.example.download.Container
import com.example.download.StreamChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Play saved songs in the background": when the app's player takes over, with which songs, and when it gives back. */
class BackgroundSongsRuleTest {

    private val ok = BackgroundConditions(
        enabled = true, upNextOn = true, appVisible = false, pip = false, hiddenForMs = 20_000L, webSource = true,
        musicSong = true, playing = true, appQueue = false, sleepAtEnd = false, shortsShown = false, standingIn = false
    )

    private val queue = listOf("s1", "s2", "s3", "s4", "s5", "s6")

    @Test
    fun `plays only hidden for a while, with both settings on, on a song that plays`() {
        assertTrue(BackgroundSongsRule.mayPlay(ok))
        assertFalse(BackgroundSongsRule.mayPlay(ok.copy(enabled = false)))
        assertFalse(BackgroundSongsRule.mayPlay(ok.copy(upNextOn = false)))
        assertFalse(BackgroundSongsRule.mayPlay(ok.copy(appVisible = true)))
        assertFalse(BackgroundSongsRule.mayPlay(ok.copy(pip = true)))
        assertFalse(BackgroundSongsRule.mayPlay(ok.copy(hiddenForMs = BackgroundSongsRule.HIDDEN_MS - 1)))
        assertTrue(BackgroundSongsRule.mayPlay(ok.copy(hiddenForMs = BackgroundSongsRule.HIDDEN_MS)))
        assertFalse(BackgroundSongsRule.mayPlay(ok.copy(playing = false)))
    }

    @Test
    fun `never with a video page, a download playing, the app's queue, a sleep timer to the end, Shorts or a stand-in`() {
        assertFalse(BackgroundSongsRule.mayPlay(ok.copy(musicSong = false)))
        assertFalse(BackgroundSongsRule.mayPlay(ok.copy(webSource = false)))
        assertFalse(BackgroundSongsRule.mayPlay(ok.copy(appQueue = true)))
        assertFalse(BackgroundSongsRule.mayPlay(ok.copy(sleepAtEnd = true)))
        assertFalse(BackgroundSongsRule.mayPlay(ok.copy(shortsShown = true)))
        assertFalse(BackgroundSongsRule.mayPlay(ok.copy(standingIn = true)))
    }

    @Test
    fun `the saved run follows the queue and stops at the first song not saved`() {
        val saved = setOf("s2", "s3", "s5")
        assertEquals(listOf("s2", "s3"), BackgroundSongsRule.savedRun(queue, "s1") { it in saved })
        // Strictly the queue's order: s5 is saved, but s4 is not, so the page plays s4.
        assertEquals(emptyList<String>(), BackgroundSongsRule.savedRun(queue, "s3") { it in saved })
        assertEquals(emptyList<String>(), BackgroundSongsRule.savedRun(queue, "unknown") { true })
        assertEquals(emptyList<String>(), BackgroundSongsRule.savedRun(queue, "") { true })
    }

    @Test
    fun `the queue's last song is left to the page`() {
        assertEquals(listOf("s2", "s3", "s4", "s5"), BackgroundSongsRule.savedRun(queue, "s1") { true })
        assertEquals(emptyList<String>(), BackgroundSongsRule.savedRun(queue, "s5") { true })
        assertEquals("s6", BackgroundSongsRule.nextOnPage(queue, "s5"))
    }

    @Test
    fun `armed on the song playing only when the next one is saved`() {
        assertEquals("s1", BackgroundSongsRule.armFor(ok, "s1", queue) { it == "s2" })
        assertEquals("", BackgroundSongsRule.armFor(ok, "s1", queue) { it == "s3" })
        assertEquals("", BackgroundSongsRule.armFor(ok.copy(appVisible = true), "s1", queue) { true })
    }

    @Test
    fun `back to the page with the queue's next song, and why`() {
        assertEquals("s4", BackgroundSongsRule.nextOnPage(queue, "s3"))
        assertNull(BackgroundSongsRule.nextOnPage(queue, "s6"))
        assertEquals(BackgroundBack.NOT_SAVED, BackgroundSongsRule.backAtEnd(false, queue, "s3"))
        assertEquals(BackgroundBack.APP_SHOWN, BackgroundSongsRule.backAtEnd(true, queue, "s3"))
        assertEquals(BackgroundBack.QUEUE_END, BackgroundSongsRule.backAtEnd(false, queue, "s6"))
    }

    @Test
    fun `Next stays with saved songs only while hidden and one follows`() {
        assertTrue(BackgroundSongsRule.nextStaysSaved(appVisible = false, pip = false, hasNextSaved = true))
        assertFalse(BackgroundSongsRule.nextStaysSaved(appVisible = false, pip = false, hasNextSaved = false))
        assertFalse(BackgroundSongsRule.nextStaysSaved(appVisible = true, pip = false, hasNextSaved = true))
        assertFalse(BackgroundSongsRule.nextStaysSaved(appVisible = false, pip = true, hasNextSaved = true))
    }

    @Test
    fun `the Diagnostics line`() {
        assertNull(BackgroundSongsDiagnostics().line { "14:02" })
        assertEquals("3 played, last switch 14:02 (playing now)", BackgroundSongsDiagnostics(3, 1L).line { "14:02" })
        assertEquals(
            "5 played, last switch 14:02 (app opened), 1 non-music parts skipped",
            BackgroundSongsDiagnostics(5, 1L, BackgroundBack.APP_SHOWN.text, 1).line { "14:02" }
        )
    }


    @Test
    fun `made ready only in the last seconds, the page woken before the last song ends`() {
        assertEquals(50_000L, BackgroundSongsRule.leftMs(200_000L, 150_000L))
        assertEquals(0L, BackgroundSongsRule.leftMs(200_000L, 210_000L))
        assertNull(BackgroundSongsRule.leftMs(0L, 10_000L))
        assertFalse(BackgroundSongsRule.prepareNow(50_000L))
        assertTrue(BackgroundSongsRule.prepareNow(BackgroundSongsRule.PREPARE_AHEAD_MS))
        // The length not known: made ready at once (as before).
        assertTrue(BackgroundSongsRule.prepareNow(null))
        assertTrue(BackgroundSongsRule.wakePage(hidden = true, onLastListed = true, leftMs = 8_000L, playing = true))
        assertFalse(BackgroundSongsRule.wakePage(hidden = true, onLastListed = true, leftMs = 30_000L, playing = true))
        assertFalse(BackgroundSongsRule.wakePage(hidden = true, onLastListed = false, leftMs = 8_000L, playing = true))
        assertFalse(BackgroundSongsRule.wakePage(hidden = false, onLastListed = true, leftMs = 8_000L, playing = true))
        assertFalse(BackgroundSongsRule.wakePage(hidden = true, onLastListed = true, leftMs = null, playing = true))
        // Paused near the end: the time left stands still, and the page is not woken for the pause.
        assertFalse(BackgroundSongsRule.wakePage(hidden = true, onLastListed = true, leftMs = 8_000L, playing = false))
    }

    @Test
    fun `the Diagnostics line names another player taking the sound`() {
        assertEquals(
            "2 played, last switch 14:02 (playing now), another player took the sound at 14:02",
            BackgroundSongsDiagnostics(2, 1L, soundTakenAt = 2L).line { "14:02" }
        )
        assertEquals("saved copy did not play", BackgroundBack.FAILED.text)
    }

    @Test
    fun `saved copies take YouTube's Opus audio, user downloads keep m4a`() {
        val audios = listOf(
            AudioCandidate("m4a", 129_000, "mp4a.40.2", Container.MP4, original = true),
            AudioCandidate("opus160", 160_000, "opus", Container.WEBM, original = true),
            AudioCandidate("opus70", 70_000, "opus", Container.WEBM, original = true),
            AudioCandidate("dub", 170_000, "opus", Container.WEBM, original = false)
        )
        assertEquals("opus160", StreamChoice.cachePlan(audios)!!.audio!!.url)
        assertEquals(Container.WEBM, StreamChoice.cachePlan(audios)!!.container)
        assertEquals("m4a", StreamChoice.audioPlan(audios)!!.audio!!.url)
        // No Opus: the cache takes what downloads take.
        assertEquals("m4a", StreamChoice.cachePlan(audios.take(1))!!.audio!!.url)
        // Vorbis WebM is not Opus.
        val vorbis = listOf(AudioCandidate("vorbis", 128_000, "vorbis", Container.WEBM, original = true), audios[0])
        assertEquals("m4a", StreamChoice.cachePlan(vorbis)!!.audio!!.url)
    }

    @Test
    fun `the notification plays on the way back until the stand-in had its chance`() {
        // The stand-in starts once the page had RETURN_START_MS and was not playing for
        // FallbackRule.START_TIMEOUT_MS. Both count from the same moment (continueOnPage sets
        // notPlayingSince when it starts the way back), so the stand-in comes at about
        // max(RETURN_START_MS, START_TIMEOUT_MS after the page's last "not playing" reset), not
        // at their sum. The bound below is stricter than needed and kept as a margin for the
        // stand-in's own switch (it reads the history first, STAND_IN_START_MS). The
        // notification's "playing" must outlast the stand-in's start, or the service leaves the
        // foreground just before the stand-in plays (refused, then muted).
        assertTrue(BackgroundSongsRule.RETURN_HOLD_MS >= BackgroundSongsRule.RETURN_START_MS + FallbackRule.START_TIMEOUT_MS)
        assertTrue(BackgroundSongsRule.RETURN_HOLD_MS > BackgroundSongsRule.RETURN_START_MS)
    }

    @Test
    fun `a download's player means to play through a seek, not when paused or ended`() {
        val ready = androidx.media3.common.Player.STATE_READY
        val buffering = androidx.media3.common.Player.STATE_BUFFERING
        assertTrue(meansToPlay(playWhenReady = true, playbackState = ready))
        // A seek (SponsorBlock's skip, the notification's seek bar): buffering for a moment.
        assertTrue(meansToPlay(playWhenReady = true, playbackState = buffering))
        assertFalse(meansToPlay(playWhenReady = false, playbackState = ready))
        assertFalse(meansToPlay(playWhenReady = false, playbackState = buffering))
        assertFalse(meansToPlay(playWhenReady = true, playbackState = androidx.media3.common.Player.STATE_ENDED))
        assertFalse(meansToPlay(playWhenReady = true, playbackState = androidx.media3.common.Player.STATE_IDLE))
    }
}

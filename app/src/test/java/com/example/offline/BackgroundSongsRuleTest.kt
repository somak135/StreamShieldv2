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
}

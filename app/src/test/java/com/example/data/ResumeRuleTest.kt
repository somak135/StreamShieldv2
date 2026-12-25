package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where an opened video continues (pure Kotlin, no Android). */
class ResumeRuleTest {

    @Test
    fun `a partly watched video continues where it stopped`() {
        assertEquals(463, ResumeRule.resumeAt(463, 1200, 0.39f, isMusic = false))
    }

    @Test
    fun `from the start when barely started, nearly finished, music or live`() {
        assertEquals(0, ResumeRule.resumeAt(8, 1200, 0.01f, isMusic = false))
        assertEquals(0, ResumeRule.resumeAt(1090, 1200, 0.91f, isMusic = false))
        assertEquals(0, ResumeRule.resumeAt(195, 200, 0.5f, isMusic = false))   // within 10 s of the end
        assertEquals(0, ResumeRule.resumeAt(120, 240, 0.5f, isMusic = true))
        assertEquals(0, ResumeRule.resumeAt(600, 0, 0f, isMusic = false))       // live: no length
    }

    @Test
    fun `links`() {
        assertTrue(ResumeRule.isWatchLink("https://m.youtube.com/watch?v=abc123def45"))
        assertTrue(ResumeRule.isWatchLink("https://www.youtube.com/watch?v=abc123def45&list=PL1"))
        assertFalse(ResumeRule.isWatchLink("https://m.youtube.com/shorts/abc123def45"))
        assertFalse(ResumeRule.isWatchLink("https://music.youtube.com/watch?v=abc123def45"))
        assertFalse(ResumeRule.isWatchLink("https://m.youtube.com/results?search_query=watch"))
        assertTrue(ResumeRule.hasStartTime("https://m.youtube.com/watch?v=abc123def45&t=83s"))
        assertTrue(ResumeRule.hasStartTime("https://www.youtube.com/watch?start=5&v=abc123def45"))
        assertFalse(ResumeRule.hasStartTime("https://m.youtube.com/watch?v=abc123def45&list=PLt=1"))
        assertEquals("https://m.youtube.com/watch?v=abc123def45&t=463s", ResumeRule.withStart("https://m.youtube.com/watch?v=abc123def45", 463))
        assertEquals("https://m.youtube.com/watch?v=x&t=5s#c", ResumeRule.withStart("https://m.youtube.com/watch?v=x#c", 5))
    }

    @Test
    fun `the time a link names`() {
        assertEquals(179, ResumeRule.startSec("https://m.youtube.com/watch?v=-NNCca97v98&t=179s"))
        assertEquals(83, ResumeRule.startSec("https://m.youtube.com/watch?v=abc123def45&t=83"))
        assertEquals(83, ResumeRule.startSec("https://m.youtube.com/watch?v=abc123def45&t=1m23s"))
        assertEquals(3720, ResumeRule.startSec("https://m.youtube.com/watch?v=abc123def45&t=1h2m"))
        assertEquals(5, ResumeRule.startSec("https://www.youtube.com/watch?start=5&v=abc123def45"))
        assertEquals(463, ResumeRule.startSec(ResumeRule.withStart("https://m.youtube.com/watch?v=x#c", 463)))
        // No time, a zero, something else, or "t=" inside another parameter.
        assertEquals(null, ResumeRule.startSec("https://m.youtube.com/watch?v=abc123def45"))
        assertEquals(null, ResumeRule.startSec("https://m.youtube.com/watch?v=abc123def45&t=0s"))
        assertEquals(null, ResumeRule.startSec("https://m.youtube.com/watch?v=abc123def45&t="))
        assertEquals(null, ResumeRule.startSec("https://m.youtube.com/watch?v=abc123def45&t=soon"))
        assertEquals(null, ResumeRule.startSec("https://m.youtube.com/watch?v=abc123def45&list=PLt=1"))
        assertEquals(null, ResumeRule.startSec("https://m.youtube.com/watch?v=abc123def45#t=60"))
        assertEquals(60, ResumeRule.startSec("https://m.youtube.com/watch?v=abc123def45&t=1m"))
        assertEquals(null, ResumeRule.startSec("https://m.youtube.com/watch?v=abc123def45&t=s"))
        assertEquals(75, ResumeRule.startSec("https://music.youtube.com/watch?v=abc123def45&list=RDAMVMabc123def45&t=75"))
    }

    @Test
    fun `a video already showing jumps only to a time asked for`() {
        val card = "https://m.youtube.com/watch?v=abc123def45&t=600s"
        // A "Continue" card or a link that names a time: the page jumps there.
        assertEquals(600, ResumeRule.seekWhenShown(card, asked = true))
        assertEquals(75, ResumeRule.seekWhenShown("https://music.youtube.com/watch?v=abc123def45&t=75", asked = true))
        // The app's own resume point (or no time at all): it plays on from where it is.
        assertEquals(null, ResumeRule.seekWhenShown(card, asked = false))
        assertEquals(null, ResumeRule.seekWhenShown("https://m.youtube.com/watch?v=abc123def45", asked = true))
    }

    @Test
    fun `a video still coming is loaded again only for another asked time`() {
        val card = "https://m.youtube.com/watch?v=abc123def45&t=600s"
        // Coming from an open at another time, or at none: loaded at the time asked for.
        assertTrue(ResumeRule.reloadWhileComing(card, asked = true, comingFromSec = 120))
        assertTrue(ResumeRule.reloadWhileComing(card, asked = true, comingFromSec = null))
        // The same time (a second tap on the same link): the open going on already starts there.
        assertFalse(ResumeRule.reloadWhileComing(card, asked = true, comingFromSec = 600))
        // Not asked for (the app's own resume point), or no time named: the open goes on.
        assertFalse(ResumeRule.reloadWhileComing(card, asked = false, comingFromSec = 120))
        assertFalse(ResumeRule.reloadWhileComing("https://m.youtube.com/watch?v=abc123def45", asked = true, comingFromSec = 120))
    }
}

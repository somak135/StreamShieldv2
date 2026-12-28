package com.example.nativeplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the native picture's last frame, held over the page after a fallback, goes (the fallback audit of 28 Dec 2026, C). */
class NativeStillCoverTest {
    private val id = "abc123def45"

    @Test
    fun goesAtThePagesOwnFirstFrame() {
        val c = NativeStillCover()
        c.show(id, 1_000L)
        assertFalse("answered 'ok': waits for the page", c.answer("ok"))
        // The page still says "frame shown" from a frame it drew of this video earlier (before a
        // take-over): not its new player's.
        assertFalse(c.report(id, frame = true))
        assertFalse("the page forgot it", c.report(id, frame = false))
        assertFalse("another video's frame", c.report("otherVid001", frame = true))
        assertTrue("the page's own first frame", c.report(id, frame = true))
    }

    @Test
    fun aPageThatHadTheStreamsShowsItsOwnPictureAtOnce() {
        val c = NativeStillCover()
        c.show(id, 1_000L)
        assertFalse(c.answer("later"))
        assertTrue(c.report(id, frame = true))
    }

    @Test
    fun goneOrNoAnswerTakesItAway() {
        val c = NativeStillCover()
        c.show(id, 1_000L)
        assertTrue(c.answer("gone"))
        assertTrue(c.answer(null))
        assertFalse("'no': the page is loaded at the point", c.answer("no"))
    }

    @Test
    fun timeIsUpExceptWhileWaitingForTheNetwork() {
        val c = NativeStillCover()
        assertFalse("nothing shown", c.due(1_000_000L, waiting = false))
        c.show(id, 1_000L)
        assertFalse(c.due(1_000L + NativeStillCover.MAX_MS - 1, waiting = false))
        assertTrue(c.due(1_000L + NativeStillCover.MAX_MS, waiting = false))
        assertFalse(c.due(1_000L + 60_000L, waiting = true))
        c.restart(100_000L)
        assertFalse(c.due(100_000L + 5_000L, waiting = false))
        assertTrue(c.due(100_000L + NativeStillCover.MAX_MS, waiting = false))
        c.clear()
        assertNull(c.videoId)
        assertFalse(c.report(id, frame = true))
        assertEquals(false, c.answer("gone"))
    }
}

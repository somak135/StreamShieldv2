package com.example.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The end of a swipe down on YouTube Music's song screen: it minimizes only if nothing else moved
 * while the screen glided down (a Back press, a tab, the ⌄, a tap on the page).
 */
class MusicSwipeTest {
    private val song = "https://music.youtube.com/watch?v=kJQP7kiw5Fk&list=RDAMVMkJQP7kiw5Fk"
    private val toBar = MusicSwipe(toPage = false, distanceDp = 160f, released = true, commit = true, velocityDpPerMs = 0.4f)
    private val toPage = toBar.copy(toPage = true)

    @Test
    fun `nothing moved meanwhile, it minimizes`() {
        assertTrue(MusicSwipe.stillWanted(toBar, songScreenShown = true, urlNow = song, goesBackNow = false))
        assertTrue(MusicSwipe.stillWanted(toPage, songScreenShown = true, urlNow = song, goesBackNow = true))
    }

    @Test
    fun `the next song replacing the address is still the song screen`() {
        assertTrue(MusicSwipe.stillWanted(toBar, true, "https://music.youtube.com/watch?v=ZZZZZZZZZZZ&list=RDAMVMkJQP7kiw5Fk", false))
    }

    @Test
    fun `a tab tapped or the down arrow already took the song screen away`() {
        assertFalse(MusicSwipe.stillWanted(toBar, songScreenShown = false, urlNow = song, goesBackNow = false))
        assertFalse(MusicSwipe.stillWanted(toPage, songScreenShown = false, urlNow = song, goesBackNow = true))
    }

    @Test
    fun `the page went back or elsewhere meanwhile, it does not go back once more`() {
        assertFalse(MusicSwipe.stillWanted(toPage, true, "https://music.youtube.com/search?q=despacito", true))
        assertFalse(MusicSwipe.stillWanted(toBar, true, "https://music.youtube.com/browse/MPREb_abc", false))
        assertFalse(MusicSwipe.stillWanted(toBar, true, null, false))
    }

    @Test
    fun `the down arrow would now go elsewhere than the motion showed`() {
        assertFalse(MusicSwipe.stillWanted(toPage, true, song, goesBackNow = false))
        assertFalse(MusicSwipe.stillWanted(toBar, true, song, goesBackNow = true))
    }

    @Test
    fun `only a swipe let go far or fast enough minimizes`() {
        assertFalse(MusicSwipe.stillWanted(toBar.copy(commit = false), true, song, false))
        assertFalse(MusicSwipe.stillWanted(toBar.copy(released = false), true, song, false))
    }
}

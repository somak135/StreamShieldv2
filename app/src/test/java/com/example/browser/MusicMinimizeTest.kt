package com.example.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where YouTube Music's ⌄ on a song's page goes: the app's music home, or back to YouTube Music's page under the song. */
class MusicMinimizeTest {
    @Test
    fun `a song the app opened has nothing to go back to`() {
        assertFalse(MusicMinimize.backToPage(null))
    }

    @Test
    fun `an earlier song is not gone back to (it would play again)`() {
        assertFalse(MusicMinimize.backToPage("https://music.youtube.com/watch?v=kJQP7kiw5Fk&list=RDAMVMkJQP7kiw5Fk"))
        assertFalse(MusicMinimize.backToPage("https://music.youtube.com/watch"))
    }

    @Test
    fun `YouTube Music's home, a search or an album before the song is gone back to`() {
        assertTrue(MusicMinimize.backToPage("https://music.youtube.com"))
        assertTrue(MusicMinimize.backToPage("https://music.youtube.com/"))
        assertTrue(MusicMinimize.backToPage("https://music.youtube.com/search?q=shape+of+you"))
        assertTrue(MusicMinimize.backToPage("https://music.youtube.com/browse/MPREb_abc"))
        assertTrue(MusicMinimize.backToPage("https://music.youtube.com/?feature=x"))
        assertTrue(MusicMinimize.backToPage("https://music.youtube.com/watching"))
    }

    @Test
    fun `pages of other sites are not gone back to`() {
        assertFalse(MusicMinimize.backToPage("about:blank"))
        assertFalse(MusicMinimize.backToPage("https://m.youtube.com/results?search_query=x"))
        assertFalse(MusicMinimize.backToPage("https://music.youtube.com.example.org/"))
        assertFalse(MusicMinimize.backToPage("http://music.youtube.com/"))
    }

    @Test
    fun `a song's page is told from YouTube Music's other pages`() {
        assertTrue(MusicMinimize.isSongPage("https://music.youtube.com/watch?v=kJQP7kiw5Fk&list=RDAMVMkJQP7kiw5Fk"))
        assertTrue(MusicMinimize.isSongPage("https://music.youtube.com/watch"))
        assertFalse(MusicMinimize.isSongPage(null))
        assertFalse(MusicMinimize.isSongPage("https://music.youtube.com/search?q=watch"))
        assertFalse(MusicMinimize.isSongPage("https://music.youtube.com/"))
        assertFalse(MusicMinimize.isSongPage("https://music.youtube.com/watching"))
        assertFalse(MusicMinimize.isSongPage("https://m.youtube.com/watch?v=kJQP7kiw5Fk"))
        assertFalse(MusicMinimize.isSongPage("https://music.youtube.com.example.org/watch?v=x"))
    }
}

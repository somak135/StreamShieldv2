package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which picture is a song's cover, which part of it, and which load wins ([CoverRule]). */
class CoverRuleTest {

    private val square = "https://yt3.googleusercontent.com/abc=w544-h544-l90-rj"
    private val wide = "https://i.ytimg.com/vi/songAAAAAAA/hq720.jpg?sqp=x"

    @Test
    fun `the page's artwork comes first, then YouTube's thumbnail`() {
        val r = CoverRule.request("songAAAAAAA", square, null)!!
        assertEquals(listOf(square, "https://i.ytimg.com/vi/songAAAAAAA/hqdefault.jpg"), r.sources)
        assertEquals(CoverRule.RANK_PAGE, r.rank)
    }

    @Test
    fun `a download's saved picture before YouTube's thumbnail, after the page's artwork`() {
        val r = CoverRule.request("songAAAAAAA", "", "/data/thumbs/songAAAAAAA.jpg")!!
        assertEquals(listOf("/data/thumbs/songAAAAAAA.jpg", "https://i.ytimg.com/vi/songAAAAAAA/hqdefault.jpg"), r.sources)
        assertEquals(CoverRule.RANK_DOWNLOAD, r.rank)
        val both = CoverRule.request("songAAAAAAA", wide, "/data/thumbs/songAAAAAAA.jpg")!!
        assertEquals(listOf(wide, "/data/thumbs/songAAAAAAA.jpg", "https://i.ytimg.com/vi/songAAAAAAA/hqdefault.jpg"), both.sources)
    }

    @Test
    fun `only YouTube's thumbnail without artwork or a download, nothing without a song`() {
        val r = CoverRule.request("songAAAAAAA", "", null)!!
        assertEquals(listOf("https://i.ytimg.com/vi/songAAAAAAA/hqdefault.jpg"), r.sources)
        assertEquals(CoverRule.RANK_YOUTUBE, r.rank)
        assertNull(CoverRule.request("", square, null))
    }

    @Test
    fun `artwork only from YouTube's picture servers over https`() {
        assertTrue(CoverRule.pageArtAllowed(square))
        assertTrue(CoverRule.pageArtAllowed(wide))
        assertTrue(CoverRule.pageArtAllowed("https://yt3.ggpht.com/x=s120"))
        assertFalse(CoverRule.pageArtAllowed("http://i.ytimg.com/vi/x/hqdefault.jpg"))
        assertFalse(CoverRule.pageArtAllowed("https://evil.example/i.ytimg.com/x.jpg"))
        assertFalse(CoverRule.pageArtAllowed("https://ytimg.com.evil.example/x.jpg"))
        assertFalse(CoverRule.pageArtAllowed("file:///data/data/x"))
        // OkHttp ends the host at a backslash and at '#': the request would go to evil.com.
        assertFalse(CoverRule.pageArtAllowed("https://evil.com\\@i.ytimg.com/x"))
        assertFalse(CoverRule.pageArtAllowed("https://evil.com#.ytimg.com"))
        assertFalse(CoverRule.pageArtAllowed("https://evil.com?.ytimg.com"))
        // A refused address is left out, not trusted.
        val r = CoverRule.request("songAAAAAAA", "https://evil.example/x.jpg", null)!!
        assertEquals(CoverRule.RANK_YOUTUBE, r.rank)
        assertEquals(1, r.sources.size)
    }

    @Test
    fun `the cover is all of a square picture, else the middle square of its 16-9 part`() {
        assertEquals(CoverRule.Square(0, 0, 544), CoverRule.cropRect(544, 544))
        // Within 2 %: a square (a resized cover a pixel off).
        assertEquals(CoverRule.Square(2, 0, 540), CoverRule.cropRect(544, 540))
        // hq720 / sddefault: 16:9.
        assertEquals(CoverRule.Square(186, 0, 480), CoverRule.cropRect(853, 480))
        // hqdefault: 4:3 with bars above and below the 16:9 picture.
        assertEquals(CoverRule.Square(105, 45, 270), CoverRule.cropRect(480, 360))
        // mqdefault, a download's saved picture.
        assertEquals(CoverRule.Square(70, 0, 180), CoverRule.cropRect(320, 180))
        // Nothing to read: one pixel, never a crash.
        assertEquals(1, CoverRule.cropRect(0, 0).side)
    }

    @Test
    fun `the cover is never larger than asked and never enlarged`() {
        assertEquals(512, CoverRule.outputSide(544, 512))
        assertEquals(480, CoverRule.outputSide(480, 512))
        assertEquals(180, CoverRule.outputSide(180, 512))
    }

    @Test
    fun `the newest song wins`() {
        // A load of the song before finishes after the current song was wanted: dropped.
        assertFalse(CoverRule.keeps("songAAAAAAA", CoverRule.RANK_PAGE, wantedId = "songBBBBBBB", keptId = "songBBBBBBB", keptRank = 0))
        assertFalse(CoverRule.keeps("songAAAAAAA", CoverRule.RANK_PAGE, wantedId = "songBBBBBBB", keptId = null, keptRank = -1))
        // The current song's first cover.
        assertTrue(CoverRule.keeps("songBBBBBBB", CoverRule.RANK_YOUTUBE, wantedId = "songBBBBBBB", keptId = "songAAAAAAA", keptRank = 2))
        // A better picture of the same song replaces the plain one; a plain one arriving late does not.
        assertTrue(CoverRule.keeps("songBBBBBBB", CoverRule.RANK_PAGE, wantedId = "songBBBBBBB", keptId = "songBBBBBBB", keptRank = 0))
        assertFalse(CoverRule.keeps("songBBBBBBB", CoverRule.RANK_YOUTUBE, wantedId = "songBBBBBBB", keptId = "songBBBBBBB", keptRank = 2))
    }

    @Test
    fun `each song's cover is loaded once, a better source once more`() {
        val plain = CoverRule.request("songBBBBBBB", "", null)!!
        val page = CoverRule.request("songBBBBBBB", square, null)!!
        assertTrue(CoverRule.starts(plain, keptId = null, keptRank = -1, triedId = null, triedRank = -1))
        assertFalse(CoverRule.starts(plain, keptId = null, keptRank = -1, triedId = "songBBBBBBB", triedRank = 0))
        assertTrue(CoverRule.starts(page, keptId = null, keptRank = -1, triedId = "songBBBBBBB", triedRank = 0))
        assertFalse(CoverRule.starts(plain, keptId = "songBBBBBBB", keptRank = 2, triedId = "songBBBBBBB", triedRank = 2))
        assertFalse(CoverRule.starts(page, keptId = "songBBBBBBB", keptRank = 2, triedId = "songBBBBBBB", triedRank = 2))
        // Another song, whatever was tried before.
        assertTrue(CoverRule.starts(CoverRule.request("songCCCCCCC", "", null)!!, "songBBBBBBB", 2, "songBBBBBBB", 2))
    }

    @Test
    fun `the app's cover key changes with the song and its artwork only`() {
        assertEquals("", CoverRule.Spec.NONE.key)
        val a = CoverRule.Spec("songAAAAAAA", "", null)
        assertEquals(a.key, CoverRule.Spec("songAAAAAAA", "", null).key)
        assertTrue(a.key != CoverRule.Spec("songAAAAAAA", square, null).key)
        assertTrue(a.key != CoverRule.Spec("songBBBBBBB", "", null).key)
    }
}

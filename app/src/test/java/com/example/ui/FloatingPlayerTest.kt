package com.example.ui

import androidx.compose.ui.unit.Density
import com.example.ui.components.FloatingPlayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the floating card sits and which part of the player page it shows, upright and sideways. */
class FloatingPlayerTest {

    private val density = Density(2.625f)

    @Test
    fun `upright the card shows the top 16 by 9 of the page`() {
        // A 412 x 915 dp phone: the page area (WebView) is far taller than the video.
        val v = FloatingPlayer.videoRect(pageWidth = 1080f, pageAreaHeight = 2200f, pageTop = 5f)
        assertEquals(0f, v.left, 0.01f)
        assertEquals(5f, v.top, 0.01f)
        assertEquals(1080f, v.width, 0.01f)
        assertEquals(607.5f, v.height, 0.01f)
    }

    @Test
    fun `sideways the card shows the middle of the page area, not the bar under it`() {
        // 2400 px wide, the WebView 700 px high: YouTube's player fills that height, its 16:9
        // picture in the middle with black bars on both sides.
        val v = FloatingPlayer.videoRect(pageWidth = 2400f, pageAreaHeight = 700f, pageTop = 5f)
        assertEquals(700f, v.height, 0.01f)
        assertEquals(700f * 16f / 9f, v.width, 0.01f)
        assertEquals((2400f - v.width) / 2f, v.left, 0.01f)
        assertEquals(5f, v.top, 0.01f)
        // Never below the page area (the bar with Minimize, Save, Download and speed).
        assertTrue(v.bottom <= 5f + 700f + 0.01f)
    }

    @Test
    fun `the page area not known yet counts as upright`() {
        val v = FloatingPlayer.videoRect(pageWidth = 1080f, pageAreaHeight = 0f, pageTop = 5f)
        assertEquals(607.5f, v.height, 0.01f)
    }

    @Test
    fun `sideways the card stays low at the bottom right`() {
        val card = FloatingPlayer.cardRect(containerWidth = 2400f, containerHeight = 1080f, density = density)
        // At most 30 % of the height: it does not reach up to Home's chips.
        assertTrue(card.height <= 1080f * FloatingPlayer.MAX_HEIGHT_FRACTION + 0.01f)
        assertEquals(card.width * 9f / 16f, card.height, 0.01f)
        assertEquals(2400f - 8f * 2.625f, card.right, 0.01f)
        assertEquals(1080f - (56.5f + 8f) * 2.625f, card.bottom, 0.01f)
    }

    @Test
    fun `upright the card keeps its size`() {
        val card = FloatingPlayer.cardRect(containerWidth = 1080f, containerHeight = 2400f, density = density)
        assertEquals(1080f * FloatingPlayer.WIDTH_FRACTION, card.width, 0.01f)
    }
}

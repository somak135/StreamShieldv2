package com.example.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * Final check of 28 Dec 2026 (smoke test, item 1): in the light theme a 5 px cream line sat
 * between the black strip behind the status bar and the top of the video. It was the player
 * screen's 2 dp loading slot (the WebView started 5 px below the screens' top), drawn in the
 * theme's background. The slot is black now, with or without the loading bar, and the bar still
 * shows on it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageLoadingSlotTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(dark: Boolean, loading: Boolean) {
        // The bar is an endless animation: drive the clock by hand so the test can settle.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MyApplicationTheme(darkTheme = dark) {
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    PageLoadingSlot(isLoading = loading)
                }
            }
        }
        compose.mainClock.advanceTimeBy(700)
        compose.waitForIdle()
    }

    /** The slot's pixels, from the window drawn into a bitmap. */
    private fun slotPixels(): List<Color> {
        val root = compose.activity.window.decorView
        val bitmap = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { root.draw(android.graphics.Canvas(bitmap)) }
        val r = compose.onNodeWithTag("page_loading_slot").fetchSemanticsNode().boundsInWindow
        assertEquals("2 dp at 3x", 6, r.height.toInt())
        val out = ArrayList<Color>()
        for (x in r.left.toInt() until r.right.toInt() step 7) for (y in r.top.toInt() until r.bottom.toInt()) {
            out += Color(bitmap.getPixel(x, y))
        }
        return out
    }

    private fun isBlack(c: Color) = c.red < 0.02f && c.green < 0.02f && c.blue < 0.02f
    private fun isCream(c: Color) = abs(c.red - 0xFC / 255f) < 0.02f && abs(c.green - 0xFA / 255f) < 0.02f &&
        abs(c.blue - 0xF4 / 255f) < 0.02f

    @Test
    fun `the slot is black in the light theme`() {
        show(dark = false, loading = false)
        val pixels = slotPixels()
        assertTrue("no cream above the video", pixels.none(::isCream))
        assertTrue("all black", pixels.all(::isBlack))
    }

    @Test
    fun `the loading bar shows on the black slot in the light theme`() {
        show(dark = false, loading = true)
        val pixels = slotPixels()
        assertTrue("no cream", pixels.none(::isCream))
        // Some of the bar is light (the dark theme's text colour), not the light theme's near-black.
        assertTrue("the bar is visible", pixels.any { it.red > 0.5f && it.green > 0.5f && it.blue > 0.5f })
    }

    @Test
    fun `the slot is black in the dark theme too`() {
        show(dark = true, loading = false)
        assertTrue(slotPixels().all(::isBlack))
    }
}

package com.example

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.roundToInt

/**
 * Final check of 28 Dec 2026 (tester 1, note 1): in the light theme a 5 px cream line sat between
 * the status bar and the top of the video, because the black strip behind the status bar was as
 * tall as the status bar (63 px on the emulator) while the screens are padded by the safe drawing
 * area (68 px: the camera cutout reaches lower). The strip now covers the screens' whole top inset.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StatusBarStripTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `the strip reaches the top of the screens`() {
        var view: View? = null
        compose.setContent {
            view = LocalView.current
            Box(Modifier.fillMaxSize()) {
                // As MainActivity pads the screens.
                Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                    Box(Modifier.fillMaxSize().testTag("screens"))
                }
                StatusBarStrip { 1f }
            }
        }
        compose.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 63, 0, 0))
                .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(0, 68, 0, 0))
                .build()
            ViewCompat.dispatchApplyWindowInsets(view!!, insets)
        }
        compose.waitForIdle()
        val screensTop = compose.onNodeWithTag("screens").fetchSemanticsNode().boundsInRoot.top.roundToInt()
        val strip = compose.onNodeWithTag("status_bar_strip").fetchSemanticsNode().size.height
        assertEquals("the insets reached the screens", 68, screensTop)
        assertEquals("no gap between the strip and the screens", screensTop, strip)
    }
}

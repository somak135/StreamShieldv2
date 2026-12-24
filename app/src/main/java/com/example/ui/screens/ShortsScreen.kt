package com.example.ui.screens

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.browser.ShortsPageController

/**
 * The Shorts tab: YouTube's own Shorts player (its page, [ShortsPageController]) on black, with
 * the app's bottom tabs under it (black too, as in the YouTube app). A spinner shows until the
 * page is made. Back first closes what YouTube opened over the Short (comments, the menu, the
 * description, share), then leaves the tab ([onBack]).
 */
@Composable
fun ShortsScreen(
    controller: ShortsPageController,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** Off while this screen is not the one in front (a video is open over it, or it is leaving). */
    backEnabled: Boolean = true
) {
    val webView by controller.webView.collectAsStateWithLifecycle()
    BackHandler(enabled = backEnabled) {
        controller.back { closed -> if (!closed) onBack() }
    }
    Box(modifier = modifier.fillMaxSize().background(Color.Black).testTag("shorts_screen")) {
        val view = webView
        if (view != null) {
            // A new page (after one was let go) is a new view: the host is made again for it.
            key(view) {
                AndroidView(
                    // The WebView belongs to the controller and outlives this screen.
                    factory = { view.also { (it.parent as? ViewGroup)?.removeView(it) } },
                    modifier = Modifier.fillMaxSize()
                )
            }
        } else {
            CircularProgressIndicator(
                color = Color.White,
                strokeWidth = 3.dp,
                modifier = Modifier.align(Alignment.Center).size(36.dp)
            )
        }
    }
}

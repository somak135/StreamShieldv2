package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.browser.PageLoadRetry

private const val RETRY_SPIN_MS = 1200L

/** What the no-connection notice says, by the page that failed and the connection. */
object NoConnectionText {
    /** "No connection", or, with a connection that still failed the page, "Couldn't load this". */
    fun title(online: Boolean): String = if (online) "Couldn't load this" else "No connection"

    /**
     * The line under the title: what is not downloaded, and whether it loads by itself: online,
     * while timed tries are made ([timedTries]); offline, while a returning connection still loads
     * it ([loadsWhenOnline]). Otherwise it says Retry is needed.
     */
    fun line(failedUrl: String, online: Boolean, timedTries: Boolean = true, loadsWhenOnline: Boolean = true): String {
        val host = try {
            android.net.Uri.parse(failedUrl).host.orEmpty()
        } catch (_: Exception) {
            ""
        }
        val path = try {
            android.net.Uri.parse(failedUrl).path.orEmpty()
        } catch (_: Exception) {
            ""
        }
        val what = when {
            host == "music.youtube.com" && path == "/watch" -> "song"
            path == "/watch" || path.startsWith("/live/") || path.startsWith("/shorts/") -> "video"
            else -> null
        }
        val next = when {
            online && timedTries -> "Trying again…"
            online -> "Tap Retry to try again."
            loadsWhenOnline -> "It will load when you're back online."
            else -> "Tap Retry when you're back online."
        }
        return when {
            online -> "The ${what ?: "page"} didn't load. $next"
            what != null -> "This $what isn't downloaded. $next"
            else -> next
        }
    }
}

/**
 * Covers WebView's own error page ("Webpage not available ... net::ERR_INTERNET_DISCONNECTED",
 * dark text on the black player) while a page load that failed on the network waits to be tried
 * again ([PageLoadRetry]): "No connection", a short line and Retry, in the video's 16:9 slot at
 * the top of the page (so the floating card shows it too), over a plain page below. Takes every
 * touch, so nothing reaches the error page underneath. It goes when the page loads.
 */
@Composable
fun NoConnectionMessage(
    failedUrl: String,
    online: Boolean,
    onRetry: () -> Unit,
    timedTries: Boolean = true,
    loadsWhenOnline: Boolean = true,
    modifier: Modifier = Modifier
) {
    // A short spinner after a tap shows Retry did something (offline the load fails at once; the
    // page's own loading state is no guide: the timed retries keep it busy).
    var trying by remember { mutableStateOf(false) }
    LaunchedEffect(trying) {
        if (trying) {
            kotlinx.coroutines.delay(RETRY_SPIN_MS)
            trying = false
        }
    }
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .testTag("no_connection_message")
    ) {
        // The video's slot: 16:9 of the width, never taller than the page (sideways).
        val slot = minOf(maxWidth * 9f / 16f, maxHeight)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(slot)
                .background(Color.Black)
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(Icons.Default.CloudOff, contentDescription = null, tint = Color.White, modifier = Modifier.size(32.dp))
            Spacer(Modifier.height(8.dp))
            Text(
                NoConnectionText.title(online),
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(4.dp))
            Text(
                NoConnectionText.line(failedUrl, online, timedTries, loadsWhenOnline),
                color = Color.White.copy(alpha = 0.8f),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                maxLines = 2
            )
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = {
                    trying = true
                    onRetry()
                },
                modifier = Modifier.testTag("no_connection_retry")
            ) {
                if (trying) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                } else {
                    Text("Retry", color = Color.White)
                }
            }
        }
    }
}

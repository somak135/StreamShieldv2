package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GppMaybe
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.theme.BrandAccent

/** What helps against YouTube's bot check, in the order worth trying. */
internal val BOT_CHECK_TIPS = listOf(
    "Turn off a VPN or proxy, if you use one",
    "Switch between Wi-Fi and mobile data",
    "Wait a few minutes, then try again"
)

/**
 * Shown over the video page when YouTube refused to play the video with its bot check ("Sign in
 * to confirm you're not a bot"): what it means and what to do, with Retry (loads the video again)
 * and Close. YouTube's own screen offers to sign in, which the app cannot do. Takes every touch,
 * so nothing reaches the page underneath; Back closes it while the page is shown ([handleBack]).
 */
@Composable
fun BotCheckMessage(onRetry: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier, handleBack: Boolean = true) {
    BackHandler(enabled = handleBack, onBack = onClose)
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 28.dp)
            .testTag("bot_check_message")
    ) {
        Icon(Icons.Default.GppMaybe, contentDescription = null, tint = BrandAccent, modifier = Modifier.size(40.dp))
        Spacer(Modifier.height(16.dp))
        Text(
            "YouTube wants to check you're not a bot",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "YouTube sometimes stops videos when it doesn't trust the internet connection they're " +
                "watched from. It asks you to sign in, which this app can't do, so the video won't play for now.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(16.dp))
        Text("What usually helps", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        BOT_CHECK_TIPS.forEach { tip ->
            Row(modifier = Modifier.padding(top = 6.dp)) {
                Text("•", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(end = 10.dp))
                Text(tip, style = MaterialTheme.typography.bodyLarge)
            }
        }
        Spacer(Modifier.height(24.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedButton(onClick = onClose, modifier = Modifier.testTag("bot_check_close")) { Text("Close") }
            Button(onClick = onRetry, modifier = Modifier.testTag("bot_check_retry")) { Text("Retry") }
        }
    }
}

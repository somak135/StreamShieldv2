package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.sync.ContinueOffer
import com.example.sync.ContinueRule

/**
 * "Continue on another device" (sync/ContinueRule.kt): at the top of Home's For you and of the
 * You tab, drawn as the You tab's other cards are (the update card): "Continue <title>", a grey
 * line with where and when it was left ("From 12:34 on Pixel 9 · 5 min ago"), the thumbnail on
 * the left, Continue and a ✕. The thumbnail and text open it too.
 */
@Composable
internal fun ContinueCard(offer: ContinueOffer, onOpen: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    // "5 min ago" as of the app's last look (each look, also when the app comes back to the
    // front, gives a new checkedAt); no ticking clock.
    val now = remember(offer) { offer.checkedAt.takeIf { it > 0L } ?: System.currentTimeMillis() }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag("continue_card")
    ) {
        Column(modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 12.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier
                        .weight(1f)
                        .clickable(role = Role.Button, onClickLabel = "Continue", onClick = onOpen)
                ) {
                    VideoThumbnail(
                        videoId = offer.videoId,
                        durationSec = offer.durationSec,
                        progress = if (offer.durationSec > 0) offer.positionSec.toFloat() / offer.durationSec else 0f,
                        modifier = Modifier.width(112.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f).padding(top = 2.dp)) {
                        Text(
                            ContinueRule.titleLine(offer),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("continue_card_title")
                        )
                        Text(
                            ContinueRule.detailLine(offer, now),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp).testTag("continue_card_detail")
                        )
                    }
                }
                IconButton(onClick = onDismiss, modifier = Modifier.testTag("continue_card_dismiss")) {
                    Icon(Icons.Default.Close, contentDescription = "Dismiss", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = onOpen, modifier = Modifier.testTag("continue_card_open")) {
                    Text("Continue", fontWeight = FontWeight.Bold, modifier = Modifier.flareTint())
                }
            }
        }
    }
}

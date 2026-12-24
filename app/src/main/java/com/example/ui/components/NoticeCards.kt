package com.example.ui.components

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.diagnostics.CrashReport
import com.example.diagnostics.CrashReports
import com.example.update.ReleaseNotice
import com.example.update.UpdateRule

/**
 * A card at the top of the You tab, drawn as the "Update available" card is (LibraryScreen's
 * UpdateCard): a gradient icon, a bold title and a grey line under it, then [content].
 */
@Composable
private fun YouTabCard(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    testTag: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag(testTag)
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 8.dp)) {
                Icon(icon, contentDescription = null, modifier = Modifier.flareTint())
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    if (!subtitle.isNullOrBlank()) {
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            content()
        }
    }
}

/** The card's text, on the title's column. */
@Composable
private fun CardText(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        modifier = modifier.padding(start = 38.dp, top = 8.dp, end = 8.dp)
    )
}

/**
 * A note from StreamShield (`notice.json`, update/ReleaseNotices.kt), e.g. that a YouTube change
 * broke something and which version fixes it. Dismiss hides it for good (remembered by its id).
 */
@Composable
internal fun ReleaseNoticeCard(notice: ReleaseNotice, onDismiss: () -> Unit) {
    YouTabCard(icon = Icons.Default.Campaign, title = "From StreamShield", subtitle = null, testTag = "notice_card") {
        CardText(notice.text, modifier = Modifier.testTag("notice_text"))
        Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("notice_dismiss")) {
                Text("Dismiss", fontWeight = FontWeight.Bold, modifier = Modifier.flareTint())
            }
        }
    }
}

/**
 * "StreamShield stopped unexpectedly last time" (diagnostics/CrashReports.kt): the report stays on
 * the phone; Copy report puts it on the clipboard, Report on GitHub copies it too and opens
 * GitHub's new-issue page (the link carries nothing from the report), Dismiss hides the card
 * until the next crash.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CrashCard(report: CrashReport, onDismiss: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    fun copy(note: String?) {
        clipboard.setText(AnnotatedString(report.text))
        // Android 13 and later show their own note when something is copied.
        val say = note ?: if (Build.VERSION.SDK_INT < 33) "Report copied" else null
        if (say != null) Toast.makeText(context, say, Toast.LENGTH_LONG).show()
    }
    YouTabCard(
        icon = Icons.Default.ErrorOutline,
        title = "StreamShield stopped unexpectedly last time",
        subtitle = "${CrashReports.shortTime(report.at)} · ${report.summary}",
        testTag = "crash_card"
    ) {
        CardText("The report stays on this phone. To help fix it, report it on GitHub and paste the report there.")
        FlowRow(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("crash_dismiss")) {
                Text("Dismiss", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { copy(null) }, modifier = Modifier.testTag("crash_copy")) {
                Text("Copy report", modifier = Modifier.flareTint())
            }
            TextButton(
                onClick = {
                    copy("Report copied: paste it into the new issue")
                    try {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(UpdateRule.NEW_ISSUE_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } catch (_: ActivityNotFoundException) {
                        Toast.makeText(context, "No browser to open GitHub", Toast.LENGTH_SHORT).show()
                    }
                },
                modifier = Modifier.testTag("crash_report_github")
            ) {
                Text("Report on GitHub", fontWeight = FontWeight.Bold, modifier = Modifier.flareTint())
            }
        }
    }
}

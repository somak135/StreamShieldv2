package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.download.AudioChoice
import com.example.download.DownloadCatalog
import com.example.download.QualityOption
import com.example.ui.DownloadSheetState

/**
 * "Download" sheet: audio only ("Best quality", Opus, or "Most compatible", AAC) or a video
 * quality, with an estimated size. Songs pre-select audio: Opus, or AAC on Android 9 and older
 * ([AudioChoice.preferred]). It shows for every download: no choice is remembered (the owner's
 * choice, 24 Dec 2026; no song quality in Settings either).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadQualitySheet(
    state: DownloadSheetState,
    onConfirm: (QualityOption) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedKey by remember(state.options) { mutableStateOf(defaultOptionKey(state.options, state.target.isMusic)) }
    ModalBottomSheet(onDismissRequest = onDismiss, shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)) {
        Column(modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 28.dp)) {
            Text("Download", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                state.target.title.ifBlank { "This video" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(12.dp))
            when {
                state.loading -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 16.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(12.dp))
                    Text("Finding qualities…", style = MaterialTheme.typography.bodyMedium)
                }
                state.error != null -> Text(
                    state.error,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
                else -> {
                    state.options.forEach { option ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedKey = option.key }
                                .padding(vertical = 2.dp)
                                .testTag("download_option_${option.key}"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = selectedKey == option.key, onClick = { selectedKey = option.key })
                            Icon(
                                if (option.height == 0) Icons.Default.Headphones else Icons.Default.Movie,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(option.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            val size = DownloadCatalog.formatSize(option.sizeBytes)
                            if (size.isNotEmpty()) {
                                Text("≈ $size", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Spacer(modifier = Modifier.width(8.dp))
                val option = state.options.firstOrNull { it.key == selectedKey }
                Button(
                    onClick = { if (option != null) onConfirm(option) },
                    enabled = option != null && !state.loading,
                    modifier = Modifier.testTag("download_confirm")
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Download")
                }
            }
        }
    }
}

/**
 * The sheet's first choice: for a song the preferred audio ([AudioChoice.preferred]), else any
 * audio; for a video 720p, else the highest below it, else the lowest offered.
 */
internal fun defaultOptionKey(options: List<QualityOption>, isMusic: Boolean): String {
    if (isMusic) {
        val audio = options.filter { it.height == 0 }
        return (audio.firstOrNull { it.audio == AudioChoice.preferred() } ?: audio.firstOrNull() ?: options.firstOrNull())?.key.orEmpty()
    }
    val videos = options.filter { it.height > 0 }
    val pick = videos.firstOrNull { it.height == 720 } ?: videos.filter { it.height < 720 }.maxByOrNull { it.height }
        ?: videos.lastOrNull() ?: options.firstOrNull()
    return pick?.key.orEmpty()
}

/** Above the tabs while a song plays in YouTube Music: download it. */
@Composable
fun NowPlayingDownloadStrip(
    title: String,
    onDownload: () -> Unit,
    /** The sleep timer button at the end ("23 min" / "end" while it runs). */
    sleepLabel: String = "",
    onSleep: (() -> Unit)? = null,
    /** The Lyrics button before it ("Synced lyrics" on); [lyricsOpen]: its sheet shows (the button closes it). */
    onLyrics: (() -> Unit)? = null,
    lyricsOpen: Boolean = false
) {
    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onDownload)
                .padding(horizontal = 14.dp, vertical = 8.dp)
                .testTag("music_download_strip"),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Download, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                "Download “${title.ifBlank { "this song" }}”",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (onLyrics != null) {
                IconButton(onClick = onLyrics, modifier = Modifier.size(36.dp).testTag("music_lyrics")) {
                    Icon(
                        Icons.Default.Lyrics,
                        contentDescription = if (lyricsOpen) LyricsTexts.CLOSE else LyricsTexts.BUTTON,
                        tint = if (lyricsOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            if (onSleep != null) {
                if (sleepLabel.isNotBlank()) {
                    Text(if (sleepLabel == "end") "end" else sleepLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
                IconButton(onClick = onSleep, modifier = Modifier.size(36.dp).testTag("music_sleep_timer")) {
                    Icon(
                        Icons.Default.Bedtime,
                        contentDescription = "Sleep timer",
                        tint = if (sleepLabel.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

package com.example.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import com.example.scrobble.ListenBrainzClient
import com.example.scrobble.ListenBrainzUi
import com.example.ui.components.InfoDialog
import com.example.ui.components.SettingActions
import com.example.ui.components.SettingBlock
import com.example.ui.components.SettingDivider
import com.example.ui.components.SettingNote
import com.example.ui.components.SettingSwitchRow
import com.example.ui.components.flareTint

/** The short line under the ListenBrainz card; the rest is behind "Learn more" ([LISTENBRAINZ_INFO_TEXT]). */
internal const val LISTENBRAINZ_NOTE = "Your listens are public on ListenBrainz"

/** "Learn more" on the ListenBrainz card: what counts, what is sent, where, and the token. */
internal const val LISTENBRAINZ_INFO_TEXT =
    "• Only songs: songs on YouTube Music, songs you downloaded in the Music tab and smart downloads of songs, 30 seconds to 15 minutes long. " +
        "Videos, Shorts, music videos downloaded from a video's page and smart downloads of music videos are never sent.\n" +
        "• A song counts once you have listened to half of it, or 4 minutes, whichever comes first.\n" +
        "• Sent to ListenBrainz: the song's title and artist, when you started it, its length and \"StreamShield\". Not the YouTube link.\n" +
        "• ListenBrainz shows your listens to everyone on your profile.\n" +
        "• Nothing is sent while this is off or while your watch history is paused. Without a connection, listens wait on this phone (up to 5,000).\n" +
        "• Clearing your watch history also clears the listens not sent yet.\n" +
        "• Your token stays on this phone and is not in backups."

/**
 * ListenBrainz scrobbling (optional, off by default; com.example.scrobble): the switch, and while
 * it is on the user's own token (masked, edited in place; kept on this phone, see
 * ListenBrainzStore) with Check token (shows the account's name), where to get it and Remove,
 * the listens waiting, "Send what's playing now" (off by default) and a line saying listens are
 * public, with the rest behind "Learn more".
 */
@Composable
internal fun ListenBrainzSettingsCard(
    enabled: Boolean,
    nowPlaying: Boolean,
    state: ListenBrainzUi,
    onToggle: (Boolean) -> Unit,
    onToggleNowPlaying: (Boolean) -> Unit,
    onCheckToken: (String) -> Unit,
    onRemoveToken: () -> Unit
) {
    val context = LocalContext.current
    var info by rememberSaveable { mutableStateOf(false) }
    SettingsSectionCard(title = "ListenBrainz") {
        SettingSwitchRow(
            icon = Icons.Default.GraphicEq,
            title = "ListenBrainz",
            subtitle = "Adds the songs you play to your ListenBrainz profile",
            checked = enabled,
            onCheckedChange = onToggle,
            testTag = "setting_listenbrainz_switch"
        )
        if (enabled) {
            val hasToken = state.account.hasToken
            var token by rememberSaveable { mutableStateOf("") }
            var show by remember { mutableStateOf(false) }
            SettingBlock(bottom = 4.dp) {
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    singleLine = true,
                    label = { Text(if (hasToken) "ListenBrainz token (saved)" else "ListenBrainz token") },
                    placeholder = { Text(if (hasToken) "Paste a new token" else "Paste your token") },
                    visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(onClick = { show = !show }) {
                            Icon(
                                if (show) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (show) "Hide token" else "Show token"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("listenbrainz_token_input")
                )
            }
            SettingActions {
                val canCheck = token.isNotBlank() || hasToken
                TextButton(
                    onClick = {
                        onCheckToken(token)
                        token = ""
                        show = false
                    },
                    enabled = canCheck,
                    modifier = Modifier.testTag("listenbrainz_check")
                ) { Text("Check token", modifier = if (canCheck) Modifier.flareTint() else Modifier) }
                TextButton(onClick = {
                    runCatching {
                        context.startActivity(
                            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(ListenBrainzClient.TOKEN_PAGE))
                                .addCategory(android.content.Intent.CATEGORY_BROWSABLE)
                        )
                    }
                }) { Text("Get your token", modifier = Modifier.flareTint()) }
                if (hasToken) {
                    TextButton(onClick = onRemoveToken, modifier = Modifier.testTag("listenbrainz_remove")) {
                        Text("Remove token", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            val status = state.statusLine
            val waiting = state.waitingLine
            if (status.isNotBlank() || waiting.isNotBlank()) {
                // The rows' own space below (the divider under it touched the text without it).
                SettingBlock {
                    if (status.isNotBlank()) {
                        Text(status, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("listenbrainz_status"))
                    }
                    if (waiting.isNotBlank()) {
                        Text(
                            waiting,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("listenbrainz_waiting")
                        )
                    }
                }
            }
            SettingDivider()
            SettingSwitchRow(
                icon = Icons.Default.MusicNote,
                title = "Send what's playing now",
                subtitle = "Your profile shows the song while it plays",
                checked = nowPlaying,
                onCheckedChange = onToggleNowPlaying,
                testTag = "setting_listenbrainz_now_playing"
            )
            SettingNote(text = LISTENBRAINZ_NOTE, learnMore = { info = true })
        }
    }
    if (info) InfoDialog(title = "About ListenBrainz", text = LISTENBRAINZ_INFO_TEXT, onDismiss = { info = false })
}

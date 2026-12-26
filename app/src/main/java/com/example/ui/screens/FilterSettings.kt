package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.HideSource
import androidx.compose.material.icons.filled.PersonOff
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.BlockedChannel
import com.example.data.ContentFilter
import com.example.ui.components.InfoDialog
import com.example.ui.components.RowLink
import com.example.ui.components.SettingBlock
import com.example.ui.components.SettingDivider
import com.example.ui.components.SettingRow
import com.example.ui.components.SettingSwitchRow
import com.example.ui.components.SettingTextAction

/** Blocked channels shown before "Show all". */
internal const val BLOCKED_SHOWN = 5

/**
 * Settings → Shorts & filters (the owner's choices, December 2026), three cards: Shorts ("Hide
 * Shorts", and right under it "Skip Shorts made with AI", which works only in the Shorts tab and is
 * therefore greyed while Shorts are hidden; off by default; YouTube marks it only on the video's
 * own page, see [AI_SHORTS_INFO]), Blocked (the blocked channels with Unblock, blocked from a
 * video's ⋮ menu, and the channels hidden with "Don't recommend channel") and Word filters
 * (edited in place: a field and the words as chips; no dialog: an OutlinedTextField in an
 * AlertDialog never settles in Robolectric). The two heading rows open what they do and do not
 * hide when tapped (the owner found rows that do nothing when tapped broken, December 2026).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FiltersCard(
    channels: List<BlockedChannel>,
    words: List<String>,
    skipAiShorts: Boolean,
    onUnblock: (BlockedChannel) -> Unit,
    onAddWord: (String) -> Unit,
    onRemoveWord: (String) -> Unit,
    onToggleSkipAiShorts: (Boolean) -> Unit,
    hiddenChannels: Int = 0,
    onShowHiddenChannels: () -> Unit = {},
    /** "Hide Shorts" (`preferences.hideShorts`): while on, the AI switch below has nothing to do. */
    hideShorts: Boolean = false,
    onToggleHideShorts: (Boolean) -> Unit = {}
) {
    var showAll by rememberSaveable { mutableStateOf(false) }
    var info by rememberSaveable { mutableStateOf(false) }
    var channelsInfo by rememberSaveable { mutableStateOf(false) }
    var wordsInfo by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(SETTINGS_CARD_GAP)) {
        SettingsSectionCard(title = "Shorts") {
            SettingSwitchRow(
                icon = Icons.Default.HideSource,
                title = "Hide Shorts",
                subtitle = "In search, channels, under videos. Off: a Shorts tab",
                checked = hideShorts,
                onCheckedChange = onToggleHideShorts,
                testTag = "setting_hide_shorts_switch"
            )
            SettingDivider()
            // Only the Shorts tab can skip them (YouTube labels AI only on a Short's own page), and
            // the tab is there only while Shorts are not hidden: greyed until then, still explained.
            SettingSwitchRow(
                icon = Icons.Default.AutoAwesome,
                title = "Skip Shorts made with AI",
                subtitle = if (hideShorts) AI_SHORTS_NEEDS_TAB else "In the Shorts tab, as YouTube labels them",
                checked = skipAiShorts,
                onCheckedChange = onToggleSkipAiShorts,
                testTag = "setting_skip_ai_shorts_switch",
                learnMore = { info = true },
                enabled = !hideShorts
            )
        }
        SettingsSectionCard(title = "Blocked") {
            SettingRow(
                icon = Icons.Default.PersonOff,
                title = "Blocked channels",
                subtitle = if (channels.isEmpty()) "None yet. Block one from a video's ⋮ menu"
                else "Hidden in lists, search and Shorts. A video opened by link still plays",
                modifier = Modifier
                    .clickable(onClickLabel = "How blocking works") { channelsInfo = true }
                    .testTag("setting_blocked_channels_row")
            )
            if (channels.isNotEmpty()) {
                val newestFirst = channels.asReversed()
                (if (showAll) newestFirst else newestFirst.take(BLOCKED_SHOWN)).forEach { channel ->
                    SettingRow(
                        title = channel.name.ifBlank { channel.handle.ifBlank { channel.id } },
                        modifier = Modifier.testTag("blocked_channel_${channel.key}"),
                        trailing = {
                            SettingTextAction(
                                text = "Unblock",
                                onClick = { onUnblock(channel) },
                                modifier = Modifier.testTag("unblock_${channel.key}")
                            )
                        }
                    )
                }
                if (channels.size > BLOCKED_SHOWN) {
                    SettingBlock(bottom = 4.dp) {
                        RowLink(
                            text = if (showAll) "Show fewer" else "Show all ${channels.size}",
                            onClick = { showAll = !showAll },
                            modifier = Modifier.testTag("blocked_channels_show_all")
                        )
                    }
                }
            }
            // Channels left out of Home and Quick picks with "Don't recommend channel" (they still
            // show elsewhere, unlike blocked ones); the row shows only while there are some.
            if (hiddenChannels > 0) {
                SettingDivider()
                SettingRow(
                    icon = Icons.Default.VisibilityOff,
                    title = "Hidden from recommendations",
                    subtitle = "$hiddenChannels ${if (hiddenChannels == 1) "channel" else "channels"} hidden with \"Don't recommend channel\"",
                    trailing = {
                        SettingTextAction(
                            text = "Show again",
                            onClick = onShowHiddenChannels,
                            modifier = Modifier.testTag("show_hidden_channels")
                        )
                    }
                )
            }
        }
        SettingsSectionCard(title = "Word filters") {
            SettingRow(
                icon = Icons.Default.FilterAlt,
                title = "Word filters",
                subtitle = "Hides videos whose title has one of these words or phrases",
                modifier = Modifier
                    .clickable(onClickLabel = "How word filters work") { wordsInfo = true }
                    .testTag("setting_word_filters_row")
            )
            SettingBlock {
                var text by rememberSaveable { mutableStateOf("") }
                val clean = ContentFilter.cleanWord(text)
                val duplicate = clean != null && words.any { ContentFilter.normalize(it) == ContentFilter.normalize(clean) }
                val canAdd = clean != null && !duplicate
                val add = {
                    if (canAdd) {
                        onAddWord(clean!!)
                        text = ""
                    }
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(ContentFilter.MAX_WORD_LENGTH) },
                    singleLine = true,
                    label = { Text("Add a word or phrase") },
                    supportingText = if (duplicate) {
                        { Text("Already in the list") }
                    } else null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { add() }),
                    trailingIcon = {
                        IconButton(onClick = { add() }, enabled = canAdd, modifier = Modifier.testTag("word_filter_add")) {
                            Icon(Icons.Default.Add, contentDescription = "Add")
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("word_filter_input")
                )
                if (words.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        words.forEach { word -> WordChip(word, onRemove = { onRemoveWord(word) }) }
                    }
                }
            }
        }
    }
    if (info) InfoDialog(title = "Shorts made with AI", text = AI_SHORTS_INFO, onDismiss = { info = false })
    if (channelsInfo) InfoDialog(title = "Blocked channels", text = BLOCKED_CHANNELS_INFO, onDismiss = { channelsInfo = false })
    if (wordsInfo) InfoDialog(title = "Word filters", text = WORD_FILTERS_INFO, onDismiss = { wordsInfo = false })
}

/** "Skip Shorts made with AI"'s description while Shorts are hidden (it then does nothing). */
internal const val AI_SHORTS_NEEDS_TAB = "Works in the Shorts tab: turn off Hide Shorts first"

/** A word filter: the word and a button that removes it. */
@Composable
private fun WordChip(word: String, onRemove: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.testTag("word_filter_chip")
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 12.dp)) {
            Text(
                word,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 220.dp)
            )
            IconButton(onClick = onRemove, modifier = Modifier.size(36.dp).testTag("remove_word_$word")) {
                Icon(Icons.Default.Close, contentDescription = "Remove $word", modifier = Modifier.size(18.dp))
            }
        }
    }
}

/** What a tap on "Blocked channels" explains. */
internal const val BLOCKED_CHANNELS_INFO =
    "Choose Block channel in a video's ⋮ menu, or under a playing video. The channel's videos are then " +
        "hidden in Home and all its chips, Subscriptions, the Music tab's picks, search results, the lists " +
        "under videos and the Shorts tab.\n\n" +
        "Still shown: a video you open by link, your own history, playlists and Watch later, and the " +
        "channel's own page. Blocking a channel you subscribe to asks whether to unsubscribe too; otherwise the subscription stays.\n\n" +
        "\"Don't recommend channel\" is lighter: it only keeps a channel out of your recommendations."

/** What a tap on "Word filters" explains. */
internal const val WORD_FILTERS_INFO =
    "A video is hidden when its title has one of these words or phrases, in the same places as blocked " +
        "channels. Capital letters don't matter, and a word only matches as a whole word: \"art\" does not " +
        "hide \"party\". In Chinese, Japanese, Korean or Thai a word also matches inside longer text.\n\n" +
        "When the app shows a title's original instead of YouTube's translation, both are checked.\n\n" +
        "Only videos and Shorts are filtered, not playlists or channels in search results. A video you open by " +
        "link still plays."

/** Behind "Learn more" on "Skip Shorts made with AI" (checked on the live site, 24 Dec 2026). */
internal const val AI_SHORTS_INFO =
    "YouTube labels a video \"Made with AI\" when its creator says it was made or meaningfully changed " +
        "with AI tools, when the file says so (Content Credentials), or sometimes on its own.\n\n" +
        "The label is only on the video's own page, not in search results or other lists, so the app " +
        "can't leave such videos out of lists without opening each one.\n\n" +
        "In the Shorts tab each Short's page arrives before it is shown: with this on, Shorts with the " +
        "label are skipped as you swipe. The Shorts tab is there while Hide Shorts is off.\n\n" +
        "The app knows the label by its link to YouTube's article on such labels. YouTube's rarer " +
        "\"Captured with a camera\" note has not been seen yet: if it links to the same article, such " +
        "Shorts would be skipped too."

package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.engine.SponsorCategories
import com.example.engine.SponsorCategory
import com.example.engine.SponsorMode
import com.example.ui.components.InfoDialog
import com.example.ui.components.SettingFullDivider
import com.example.ui.components.SettingNote
import com.example.ui.components.SettingRowSpec
import com.example.ui.components.SettingSwitchRow

/** The privacy note under SponsorBlock's categories (one line on most phones). */
internal const val SPONSOR_PRIVACY_NOTE = "Private lookups: SponsorBlock gets a code shared by many videos, not the one you watch."

/** "Learn more" under the privacy note. */
internal const val SPONSOR_INFO_TEXT =
    "SponsorBlock is a free, open list of video parts that viewers have marked: sponsor reads, intros, " +
        "subscribe reminders and more (sponsor.ajay.app). Nothing about you or your account is sent.\n\n" +
        "Private lookups: for each video the app sends only the first 4 characters of a fingerprint " +
        "(SHA-256) of the video's id. Many videos share them, so SponsorBlock answers with the parts of " +
        "all of them and the app keeps the ones for your video. SponsorBlock still sees your internet " +
        "address, as every website does.\n\n" +
        "Skip: the part is skipped by itself, and Undo shows on the video for 5 seconds. " +
        "Button: a Skip button shows on the video while the part plays. " +
        "Off: nothing happens, and the part is not looked up.\n\n" +
        "Marks on the video's seek bar show where the parts are, in the colour next to each name. " +
        "Highlight only adds a mark where the main part starts. Songs in YouTube Music are covered too."

/**
 * Settings → SponsorBlock: on or off as a whole (`sponsorSkipEnabled`), then each category with
 * its colour on the seek bar and a choice of Skip / Button / Off (Show / Off for the highlight),
 * as the theme's choices look; the privacy note at the end. Choices apply at once, also to the
 * video playing (the page reads them live). While SponsorBlock is off the categories are greyed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SponsorBlockSheet(
    enabled: Boolean,
    modes: Map<String, SponsorMode>,
    onToggle: (Boolean) -> Unit,
    onSetMode: (String, SponsorMode) -> Unit,
    onDismiss: () -> Unit
) {
    // Opened fully: half open, most categories would be below the edge.
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var info by rememberSaveable { mutableStateOf(false) }
    // In the rows' colour, as the other Settings sheets (Material's sheet is a shade darker).
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp).testTag("sponsor_sheet")) {
            Text(
                "SponsorBlock",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
            Text(
                "Parts of videos that other viewers marked. Choose what happens to each.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
            )
            SettingSwitchRow(
                icon = Icons.Default.FastForward,
                title = "Use SponsorBlock",
                subtitle = "Off: nothing is looked up or skipped",
                checked = enabled,
                onCheckedChange = onToggle,
                testTag = "setting_sponsor_skip_switch"
            )
            SettingFullDivider()
            SponsorCategories.ALL.forEach { category ->
                SponsorCategoryRow(
                    category = category,
                    mode = modes[category.key] ?: category.default,
                    enabled = enabled,
                    onSetMode = onSetMode
                )
            }
            SettingNote(text = SPONSOR_PRIVACY_NOTE, learnMore = { info = true })
        }
    }
    if (info) InfoDialog(title = "About SponsorBlock", text = SPONSOR_INFO_TEXT, onDismiss = { info = false })
}

/**
 * One category: its seek-bar colour in the icon column, its name and what it covers, and its
 * choices underneath on the text column (equal widths; two choices keep the width of three).
 */
@Composable
private fun SponsorCategoryRow(
    category: SponsorCategory,
    mode: SponsorMode,
    enabled: Boolean,
    onSetMode: (String, SponsorMode) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = SettingRowSpec.MinHeight)
            .padding(horizontal = SettingRowSpec.Edge, vertical = SettingRowSpec.PadVertical)
            .alpha(if (enabled) 1f else 0.38f)
            .testTag("sponsor_category_${category.key}"),
        verticalAlignment = Alignment.Top
    ) {
        // 20 dp high: the dot sits on the title's line. A thin outline keeps yellow visible on cream.
        Box(modifier = Modifier.size(SettingRowSpec.IconSlot, 20.dp), contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .background(Color(category.color), CircleShape)
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f), CircleShape)
            )
        }
        Spacer(modifier = Modifier.width(SettingRowSpec.IconGap))
        Column(modifier = Modifier.weight(1f)) {
            Text(category.title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(
                category.description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).selectableGroup()
            ) {
                category.choices.forEach { choice ->
                    val selected = choice == mode
                    ChoiceChip(
                        label = choice.label,
                        selected = selected,
                        modifier = Modifier
                            .weight(1f)
                            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton) {
                                if (!selected) onSetMode(category.key, choice)
                            }
                            .testTag("sponsor_mode_${category.key}_${choice.key}")
                    )
                }
                repeat(3 - category.choices.size) { Spacer(modifier = Modifier.weight(1f)) }
            }
        }
    }
}

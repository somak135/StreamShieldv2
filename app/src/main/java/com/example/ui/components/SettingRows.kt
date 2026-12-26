package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The columns every Settings row uses, in dp from the card's edge (the card itself is 16 dp from
 * the screen's): the icon at 16 in a 24 dp slot (kept empty when a row has none), all of a row's
 * text at 56 (one text line 72 dp from the screen's edge, as in Android's and YouTube's
 * settings), trailing items 16 after the text and ending 16 before the card's edge. Rows are
 * 12 dp from top and bottom and at least 56 dp high. Owner's item 2 (December 2026): text had
 * started at five different places.
 */
internal object SettingRowSpec {
    val Edge = 16.dp
    val IconSlot = 24.dp
    val IconGap = 16.dp
    /** Where a row's text starts: [Edge] + [IconSlot] + [IconGap]. */
    val TextStart = 56.dp
    val TrailingGap = 16.dp
    val PadVertical = 12.dp
    val MinHeight = 56.dp
    /** A TextButton's own label padding: text buttons are shifted by it, so their labels line up. */
    val ButtonInset = 12.dp
}

/**
 * One Settings row: an icon in the text colour (as in the YouTube app; until December 2026 in the
 * logo's gradient), a title (16 sp) and an optional description (14 sp grey, kept to 2 lines by its
 * wording; [subtitleMaxLines] only guards against overflow), then an optional [trailing] item (a
 * switch, a value, a text button). [modifier] goes first, so a clickable or toggleable there spans
 * the card from edge to edge. [below] sits under the text (a "Learn more"). Not [enabled]: icon and
 * text greyed (38 %), as Material greys a disabled control.
 */
@Composable
internal fun SettingRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    subtitleMaxLines: Int = 4,
    alignTop: Boolean = false,
    enabled: Boolean = true,
    below: @Composable ColumnScope.() -> Unit = {},
    trailing: (@Composable () -> Unit)? = null
) {
    val faded = if (enabled) 1f else DISABLED_ALPHA
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = SettingRowSpec.MinHeight)
            .padding(horizontal = SettingRowSpec.Edge, vertical = SettingRowSpec.PadVertical),
        verticalAlignment = if (alignTop) Alignment.Top else Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.size(SettingRowSpec.IconSlot), contentAlignment = Alignment.Center) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = faded),
                    modifier = Modifier.size(SettingRowSpec.IconSlot)
                )
            }
        }
        Spacer(modifier = Modifier.width(SettingRowSpec.IconGap))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = faded),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = faded),
                    maxLines = subtitleMaxLines,
                    overflow = TextOverflow.Ellipsis
                )
            }
            below()
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.width(SettingRowSpec.TrailingGap))
            trailing()
        }
    }
}

/**
 * A switch row: the whole row toggles (as in YouTube's and Android's settings), and TalkBack
 * reads it as one switch with its title. [testTag] is on the row, which carries the switch's
 * state. A [learnMore] link under the text is its own button and does not toggle; so is an
 * [actionLink] before it ("Open settings"). Not [enabled]: greyed and not toggleable ("Learn
 * more" still opens).
 */
@Composable
internal fun SettingSwitchRow(
    title: String,
    subtitle: String?,
    icon: ImageVector?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
    learnMore: (() -> Unit)? = null,
    actionLink: String? = null,
    onActionLink: () -> Unit = {},
    actionLinkTag: String = "${testTag}_link",
    enabled: Boolean = true
) {
    SettingRow(
        title = title,
        subtitle = subtitle,
        icon = icon,
        enabled = enabled,
        modifier = Modifier
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .testTag(testTag),
        below = {
            if (actionLink != null) RowLink(text = actionLink, onClick = onActionLink, modifier = Modifier.testTag(actionLinkTag))
            if (learnMore != null) LearnMoreLink(onClick = learnMore, modifier = Modifier.testTag("${testTag}_learn_more"))
        },
        trailing = {
            // The row is the touch target; the switch only shows the state, at its drawn size.
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                FlareSwitch(checked = checked, onCheckedChange = null, enabled = enabled)
            }
        }
    )
}

/** How much a disabled row's icon and text keep (Material's disabled content alpha). */
internal const val DISABLED_ALPHA = 0.38f

/**
 * A row that opens a choice (a sheet) and shows the current one on the right ("45 min", "Off",
 * "1.0x") in the secondary grey, as the YouTube app's settings show them.
 */
@Composable
internal fun SettingValueRow(
    title: String,
    subtitle: String?,
    icon: ImageVector?,
    value: String,
    onClick: () -> Unit,
    testTag: String
) {
    SettingRow(
        title = title,
        subtitle = subtitle,
        icon = icon,
        modifier = Modifier
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(testTag),
        trailing = { SettingValue(text = value, testTag = "${testTag}_value") }
    )
}

/**
 * A row's current value at its end: the secondary grey (#AAAAAA on black, #606060 on the cream),
 * regular weight, whether it is "Off" or a choice (monochrome, the owner's choice of 26 Dec 2026;
 * it was bold and in the coral when set). At least a switch wide, so the text beside it wraps
 * where a switch row's does.
 */
@Composable
private fun SettingValue(text: String, testTag: String) {
    Box(contentAlignment = Alignment.CenterEnd, modifier = Modifier.widthIn(min = 52.dp)) {
        Text(
            text,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            // Never so wide that the row's title and description lose their room.
            modifier = Modifier.widthIn(max = 140.dp).testTag(testTag)
        )
    }
}

/**
 * A text button at a row's end ("Ask again", "Show again"), shifted by its own label padding so
 * the label ends where switches and values end.
 */
@Composable
internal fun SettingTextAction(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onClick, modifier = modifier.offset(x = SettingRowSpec.ButtonInset)) {
        Text(text, modifier = Modifier.flareTint())
    }
}

/**
 * A note in a card (privacy, how something works): a small grey ⓘ in the icon column and grey
 * text on the text column, top-aligned; may run a little longer than a row's description.
 */
@Composable
internal fun SettingNote(text: String, modifier: Modifier = Modifier, learnMore: (() -> Unit)? = null) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = SettingRowSpec.Edge, vertical = SettingRowSpec.PadVertical),
        verticalAlignment = Alignment.Top
    ) {
        // 20 dp high: the icon sits on the first line of the text.
        Box(modifier = Modifier.size(SettingRowSpec.IconSlot, 20.dp), contentAlignment = Alignment.Center) {
            Icon(
                Icons.Outlined.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(modifier = Modifier.width(SettingRowSpec.IconGap))
        Column(modifier = Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (learnMore != null) LearnMoreLink(onClick = learnMore)
        }
    }
}

/**
 * "Learn more" under a row's text: its own button (also inside a switch row, where a tap on it
 * opens the explanation and does not toggle).
 */
@Composable
internal fun LearnMoreLink(onClick: () -> Unit, modifier: Modifier = Modifier) {
    RowLink(text = "Learn more", onClick = onClick, modifier = modifier)
}

/**
 * A text button under a row's text, like "Learn more" ("Paste a code" under a row that scans): its
 * own button, so a tap on it does not do what the row does. With no accent colour (monochrome) a
 * link is the plain text colour, medium weight and underlined, so it still reads as tappable. Grey
 * while not [enabled].
 */
@Composable
internal fun RowLink(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        fontWeight = FontWeight.Medium,
        textDecoration = TextDecoration.Underline,
        modifier = modifier
            .padding(top = 2.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 4.dp)
    )
}

/**
 * An explanation behind "Learn more": a title, the text and OK; Back closes it. [moreLabel] adds
 * a second button (a guide to read further), which closes it too.
 */
@Composable
internal fun InfoDialog(title: String, text: String, onDismiss: () -> Unit, moreLabel: String? = null, onMore: () -> Unit = {}) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.verticalScroll(rememberScrollState()))
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
        dismissButton = moreLabel?.let { label ->
            {
                TextButton(onClick = {
                    onDismiss()
                    onMore()
                }, modifier = Modifier.testTag("info_dialog_more")) { Text(label) }
            }
        }
    )
}

/**
 * What belongs to the row above it (choices, a key field, a status line), on the row's text
 * column.
 */
@Composable
internal fun SettingBlock(
    modifier: Modifier = Modifier,
    bottom: Dp = SettingRowSpec.PadVertical,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = SettingRowSpec.TextStart, end = SettingRowSpec.Edge, bottom = bottom),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content
    )
}

/**
 * Text buttons for the row above ("Save key", "Back up now"): the first label starts on the text
 * column (the buttons' own padding taken off), and they wrap onto a second line on a narrow
 * phone.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingActions(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = SettingRowSpec.TextStart - SettingRowSpec.ButtonInset,
                end = SettingRowSpec.Edge - SettingRowSpec.ButtonInset,
                bottom = 4.dp
            )
    ) { content() }
}

/** A thin line between rows, starting under the text (not under the icon). */
@Composable
internal fun SettingDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier.padding(start = SettingRowSpec.TextStart, end = SettingRowSpec.Edge),
        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
    )
}

/** A line across the card (from icon column to the edge): between a card's header part and its rows. */
@Composable
internal fun SettingFullDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier.padding(horizontal = SettingRowSpec.Edge),
        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
    )
}

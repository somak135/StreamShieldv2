package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.example.ui.theme.FlareGold
import com.example.ui.theme.FlareGoldDeep
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Subscriptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import com.example.ui.AppTab

private data class TabSpec(val tab: AppTab, val label: String, val selected: ImageVector, val unselected: ImageVector)

/**
 * The tabs in the YouTube app's order. The last one is YouTube's "You" (its library since 2023,
 * with Settings behind the gear at the top right of the page): a person in a circle, as YouTube
 * shows it signed out. Internally it is still [AppTab.LIBRARY] (tag `tab_library`).
 */
private val TABS = listOf(
    TabSpec(AppTab.HOME, "Home", Icons.Filled.Home, Icons.Outlined.Home),
    TabSpec(AppTab.MUSIC, "Music", Icons.Filled.LibraryMusic, Icons.Outlined.LibraryMusic),
    TabSpec(AppTab.SUBSCRIPTIONS, "Subscriptions", Icons.Filled.Subscriptions, Icons.Outlined.Subscriptions),
    TabSpec(AppTab.LIBRARY, "You", Icons.Filled.AccountCircle, Icons.Outlined.AccountCircle)
)

/**
 * The native tabs, drawn opaquely over the (still attached) player page: tab content, the
 * mini-player when something is loaded, and the bottom navigation bar.
 */
@Composable
fun TabsScaffold(
    currentTab: AppTab,
    onSelectTab: (AppTab) -> Unit,
    miniPlayer: (@Composable () -> Unit)?,
    /** A newer version of the app is waiting (the You tab's update card): a gold dot on You. */
    updateDot: Boolean = false,
    content: @Composable (Modifier) -> Unit
) {
    val covered = LocalTabsCover.current?.covered == true
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                content(Modifier.fillMaxSize())
            }
            miniPlayer?.invoke()
            if (!covered) AppNavigationBar(currentTab = currentTab, onSelectTab = onSelectTab, updateDot = updateDot)
        }
    }
}

/**
 * Screens over a tab that take the bottom tabs' place while they are open: the search, as in
 * the YouTube app, where the keyboard gets the room. The activity provides one ([LocalTabsCover])
 * and also moves the floating mini-player down while the tabs are gone.
 */
@Stable
class TabsCover {
    private var count by mutableIntStateOf(0)
    val covered: Boolean get() = count > 0

    internal fun add(delta: Int) {
        count += delta
    }
}

val LocalTabsCover = staticCompositionLocalOf<TabsCover?> { null }

/** The bottom tabs are hidden while the calling screen is shown. */
@Composable
fun HideTabsWhileShown() {
    val cover = LocalTabsCover.current ?: return
    DisposableEffect(cover) {
        cover.add(1)
        onDispose { cover.add(-1) }
    }
}

/**
 * Bottom navigation; also shown under the YouTube Music page in the Music tab. Shaped like the
 * YouTube app's (2026-12-21): 56 dp tall (Material's bar is 80 dp), 24 dp icons, small labels,
 * no indicator pill; the selected tab shows a filled icon, the others an outlined one.
 */
@Composable
fun AppNavigationBar(currentTab: AppTab, onSelectTab: (AppTab) -> Unit, updateDot: Boolean = false) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column {
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
            Row(modifier = Modifier.fillMaxWidth().height(56.dp)) {
                TABS.forEach { spec ->
                    val selected = spec.tab == currentTab
                    val dot = updateDot && spec.tab == AppTab.LIBRARY
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .selectable(selected = selected, role = Role.Tab, onClick = { onSelectTab(spec.tab) })
                            .semantics { if (dot) stateDescription = "Update available" }
                            .testTag("tab_" + spec.tab.name.lowercase()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box {
                            Icon(
                                if (selected) spec.selected else spec.unselected,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(24.dp)
                            )
                            // An update is waiting: a small yellow dot at the icon's top right,
                            // ringed in the bar's colour so it stands off the icon. On the light
                            // cream a pale yellow fades away: amber there, with a deep-gold edge.
                            if (dot) {
                                val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 2.dp, y = (-1).dp)
                                        .size(10.dp)
                                        .background(MaterialTheme.colorScheme.background, CircleShape)
                                        .padding(1.5.dp)
                                        .background(if (dark) FlareGold else UPDATE_DOT_AMBER, CircleShape)
                                        .then(if (dark) Modifier else Modifier.border(0.75.dp, FlareGoldDeep, CircleShape))
                                        .testTag("tab_you_update_dot")
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            spec.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

/** The update dot on the light theme: a clear amber yellow (the logo's pale gold fades on cream). */
private val UPDATE_DOT_AMBER = Color(0xFFF5B000)

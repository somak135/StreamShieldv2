package com.example.ui.components

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * A top bar that slides away while its list scrolls down and comes back as soon as the list
 * scrolls up, as on the YouTube app's Home. Near the top of the list the bar stays with the
 * list's first item (after a leading slot, [leadingSlot]); a bar left part way when the finger
 * lifts settles in or out.
 */
@Stable
class HideOnScrollState {
    /** The bar's height (set when it is measured; read only in callbacks). */
    internal var heightPx = 0

    /** How far scrolling has pushed the bar up, 0 (shown) to [heightPx] (hidden). */
    private var hidden by mutableFloatStateOf(0f)

    /** The list under the bar, while one is shown (see [rememberTabListState]). */
    internal var list: LazyListState? by mutableStateOf(null)

    /**
     * The height of [leadingList]'s leading slot, an item 0 that stays above the list's real
     * first item (Home's "Continue" card, a 1 dp sliver without one), or -1 for none. Its items
     * scrolled out are not measured, so the slot reports its own height ([leadingSlot]).
     */
    private var leadingPx by mutableIntStateOf(-1)
    private var leadingList: LazyListState? = null

    internal fun setLeadingSlot(list: LazyListState, heightPx: Int) {
        leadingList = list
        leadingPx = heightPx
    }

    /** How far the bar is moved up now: never more than the list is from its top. */
    val offsetPx: Float
        get() {
            val l = list ?: return hidden
            val fromTop = when (l.firstVisibleItemIndex) {
                0 -> l.firstVisibleItemScrollOffset
                // The leading slot scrolled out, its first real item at the top: the bar still
                // follows that item (a tap on the tab glides back to the top without scroll
                // events, and the bar came in only at the last pixel).
                1 -> if (leadingList === l && leadingPx >= 0) leadingPx + l.firstVisibleItemScrollOffset else return hidden
                else -> return hidden
            }
            return min(hidden, fromTop.toFloat())
        }

    internal val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            // Towards the top: the bar comes back at once, also when the list cannot move.
            if (available.y > 0f) hidden = max(0f, hidden - available.y)
            return Offset.Zero
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            // Down: the bar goes up as far as the list did.
            if (consumed.y < 0f) hidden = min(heightPx.toFloat(), hidden - consumed.y)
            return Offset.Zero
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            settle()
            return Velocity.Zero
        }
    }

    /** A bar left part way (and not held by the top of the list) goes to the nearer end. */
    private suspend fun settle() {
        val height = heightPx.toFloat()
        val from = hidden
        if (height <= 0f || from <= 0f || from >= height || offsetPx < from) return
        val to = if (from < height / 2) 0f else height
        // Android's AppBarLayout snap: 150 ms for a whole bar's height and more, decelerating.
        val ms = ((abs(to - from) / height + 1f) * SNAP_MS_PER_BAR).toInt().coerceAtMost(SNAP_MAX_MS)
        animate(from, to, animationSpec = tween(ms, easing = DecelerateEasing)) { value, _ -> hidden = value }
    }

    private companion object {
        const val SNAP_MS_PER_BAR = 150
        const val SNAP_MAX_MS = 600
    }
}

/** The bar a tab's list registers with ([rememberTabListState]), when it has one. */
val LocalHideOnScroll = staticCompositionLocalOf<HideOnScrollState?> { null }

/**
 * On the content of [list]'s item 0 when that item is a slot above the list's real first item
 * (it must always be there): near the top, the bar under [bar] then follows the real first item.
 */
fun Modifier.leadingSlot(bar: HideOnScrollState?, list: LazyListState): Modifier =
    if (bar == null) this else onSizeChanged { bar.setLeadingSlot(list, it.height) }

/**
 * [header] over [content], moved by [state] as the content's list scrolls. The header is measured
 * first and [content] gets its height (`top`), the room to leave at the top of its list. Moving
 * the header only moves its drawn layer: nothing is measured again while scrolling.
 */
@Composable
fun HideOnScrollLayout(
    state: HideOnScrollState,
    header: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (top: Dp) -> Unit
) {
    // A refresh circle around this layout comes out from under the bar ([PullIndicatorTop]).
    val pullTop = LocalPullIndicatorTop.current
    CompositionLocalProvider(LocalHideOnScroll provides state) {
        SubcomposeLayout(modifier.nestedScroll(state.connection)) { constraints ->
            val headerPlaceables = subcompose(Slot.Header) {
                // Touches on the bar stay with it: its empty parts must not open the card
                // scrolled underneath (the bar's buttons and chips still get theirs).
                Box(Modifier.pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }) { header() }
            }.map { it.measure(constraints.copy(minHeight = 0)) }
            val headerHeight = headerPlaceables.maxOfOrNull { it.height } ?: 0
            state.heightPx = headerHeight
            if (pullTop != null && pullTop.px != headerHeight) pullTop.px = headerHeight
            val top = headerHeight.toDp()
            val contentPlaceables = subcompose(Slot.Content) { content(top) }.map { it.measure(constraints) }
            layout(constraints.maxWidth, constraints.maxHeight) {
                contentPlaceables.forEach { it.place(0, 0) }
                headerPlaceables.forEach { it.placeWithLayer(0, 0) { translationY = -state.offsetPx } }
            }
        }
    }
}

private enum class Slot { Header, Content }

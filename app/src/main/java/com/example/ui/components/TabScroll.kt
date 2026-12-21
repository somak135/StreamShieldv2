package com.example.ui.components

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Taps on the bottom-bar tab that is already shown (provided by the activity for each tab's
 * screen). As in the YouTube app, such a tap takes the tab's list back to the top.
 */
val LocalTabReselects = staticCompositionLocalOf<Flow<Unit>> { emptyFlow() }

/**
 * State for a tab's main list. It is saved with the tab's screen, so the list keeps its place
 * while another tab is shown (the activity keeps each tab's saved state), and it scrolls back
 * to the top when the shown tab is tapped again ([LocalTabReselects]).
 */
@Composable
fun rememberTabListState(): LazyListState {
    val state = rememberLazyListState()
    // A bar that hides on scroll above the list follows this list's top.
    val bar = LocalHideOnScroll.current
    if (bar != null) {
        DisposableEffect(bar, state) {
            bar.list = state
            onDispose { if (bar.list === state) bar.list = null }
        }
    }
    val reselects = LocalTabReselects.current
    LaunchedEffect(state, reselects) {
        reselects.collect {
            // From far down, jump near the top first: gliding through every card in between
            // would lay all of them out (and load their thumbnails) on the way.
            if (state.firstVisibleItemIndex > FAR_ITEMS) state.scrollToItem(NEAR_ITEMS)
            state.animateScrollToItem(0)
        }
    }
    return state
}

private const val FAR_ITEMS = 8
private const val NEAR_ITEMS = 3

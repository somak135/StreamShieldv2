package com.example.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import com.example.ui.components.HideOnScrollState
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Home's hiding top bar near the top of its list: it never sits further up than the list is
 * from its top, also when the list starts with a leading slot (the "Continue" card's item, a
 * 1 dp sliver without a card), so a tap on the tab gliding back to the top brings it in with
 * the first video, not at the last pixel.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HideOnScrollTest {

    /**
     * Runs [block] in a snapshot of its own that is never applied. A state write outside any
     * composition would otherwise reach Compose's global snapshot with no test running: its
     * apply loop was then left waiting (the looper is reset after each test), and every later
     * Compose test in the same run never got idle.
     */
    private fun isolated(block: () -> Unit) {
        val snapshot = Snapshot.takeMutableSnapshot()
        try {
            snapshot.enter(block)
        } finally {
            snapshot.dispose()
        }
    }

    /** A bar of 150 px pushed all the way up by scrolling down. */
    private fun hiddenBar() = HideOnScrollState().apply {
        heightPx = 150
        connection.onPostScroll(Offset(0f, -400f), Offset.Zero, NestedScrollSource.UserInput)
    }

    @Test
    fun `without a slot the bar follows item 0 only`() = isolated {
        val bar = hiddenBar()
        bar.list = LazyListState(0, 40)
        assertEquals(40f, bar.offsetPx)
        bar.list = LazyListState(1, 10)
        assertEquals(150f, bar.offsetPx)
    }

    @Test
    fun `with a slot the bar follows the first real item`() = isolated {
        val bar = hiddenBar()
        val list = LazyListState(1, 10)
        bar.list = list
        // The sliver (3 px) scrolled out, the first video 10 px under the top: 13 px from the top.
        bar.setLeadingSlot(list, 3)
        assertEquals(13f, bar.offsetPx)
        // Far from the top: hidden.
        bar.list = LazyListState(1, 400).also { bar.setLeadingSlot(it, 3) }
        assertEquals(150f, bar.offsetPx)
        // A card (200 px) as the slot, scrolled out: the bar is gone with it.
        bar.list = LazyListState(1, 0).also { bar.setLeadingSlot(it, 200) }
        assertEquals(150f, bar.offsetPx)
        // Further down the list: hidden.
        bar.list = LazyListState(2, 0)
        assertEquals(150f, bar.offsetPx)
    }

    @Test
    fun `a slot of another list does not count`() = isolated {
        val bar = hiddenBar()
        bar.setLeadingSlot(LazyListState(), 3)
        bar.list = LazyListState(1, 10)
        assertEquals(150f, bar.offsetPx)
    }
}

package com.example.ui

import com.example.testing.HangGuard
import org.junit.Rule
import android.app.Application
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.WebVideoState
import com.example.recommend.ChannelAvatars
import com.example.service.PlaybackCommand
import com.example.service.PlaybackCommands
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Collections

/**
 * How the ViewModel wires the Shorts tab ([ShortsTab], [ShortsPlayback]): the tab with the
 * setting, Back, Shorts opened from elsewhere, a Shorts link at a cold start, and the player
 * paused only when the tab comes into view (not when the app comes back).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ShortsTabWiringTest {

    /** Fails a hung test with a thread dump instead of blocking the run (FreshAppSingletons). */
    @get:Rule val hangGuard = HangGuard()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val commands: MutableList<PlaybackCommand> = Collections.synchronizedList(ArrayList())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val stores = ArrayList<ViewModelStore>()

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        scope.launch { PlaybackCommands.flow.collect { commands.add(it) } }
    }

    @After
    fun tearDown() {
        scope.cancel()
        // The ViewModels' work ends with them, and the process-wide channel pictures forget this
        // test's files folder (each Robolectric test has its own; ChannelAvatarsTest loads its own).
        stores.forEach { it.clear() }
        ChannelAvatars::class.java.getDeclaredField("file").apply { isAccessible = true }.set(ChannelAvatars, null)
    }

    /** A ViewModel as the activity gets it (cleared after the test). */
    private fun newViewModel(): StreamShieldViewModel {
        val store = ViewModelStore().also { stores.add(it) }
        return ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[StreamShieldViewModel::class.java]
    }

    /** Runs the main looper (and waits for the IO threads) until [done] or 5 s. */
    private fun settle(done: () -> Boolean = { false }, maxMs: Long = 5_000) {
        val until = System.currentTimeMillis() + maxMs
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        }
    }

    private fun viewModelWith(hideShorts: Boolean): StreamShieldViewModel {
        val vm = newViewModel()
        settle({ vm.preferencesLoaded.value })
        assertTrue("settings read", vm.preferencesLoaded.value)
        vm.toggleHideShorts(!hideShorts)
        vm.toggleHideShorts(hideShorts)
        settle({ vm.preferences.value.hideShorts == hideShorts })
        assertEquals(hideShorts, vm.preferences.value.hideShorts)
        return vm
    }

    @Test
    fun `the Shorts tab follows the setting, Back and Shorts opened elsewhere`() {
        val vm = viewModelWith(hideShorts = true)
        // Hidden: the tab cannot be chosen, and a Short opened plays in the player page.
        vm.selectTab(AppTab.SHORTS)
        settle()
        assertEquals(AppTab.HOME, vm.currentTab.value)
        vm.openVideoUrl("https://www.youtube.com/shorts/abcdefghijk")
        settle()
        assertEquals(AppTab.HOME, vm.currentTab.value)
        assertTrue(vm.playerExpanded.value)
        vm.collapsePlayer()

        // On: the tab is there; Back from it goes Home.
        vm.toggleHideShorts(false)
        settle({ !vm.preferences.value.hideShorts })
        vm.selectTab(AppTab.SHORTS)
        settle()
        assertEquals(AppTab.SHORTS, vm.currentTab.value)
        assertTrue(vm.shortsShown.value)
        assertTrue(vm.navigateBackInTabs())
        assertEquals(AppTab.HOME, vm.currentTab.value)

        // A Short opened from the Subscriptions tab plays in the Shorts tab; Back returns there.
        vm.selectTab(AppTab.SUBSCRIPTIONS)
        vm.openVideoUrl("https://youtube.com/shorts/abcdefghijk?si=x")
        settle()
        assertEquals(AppTab.SHORTS, vm.currentTab.value)
        assertFalse(vm.playerExpanded.value)
        assertTrue(vm.navigateBackInTabs())
        assertEquals(AppTab.SUBSCRIPTIONS, vm.currentTab.value)

        // Turned on while the tab shows: the tab goes and Home shows.
        vm.selectTab(AppTab.SHORTS)
        settle()
        assertEquals(AppTab.SHORTS, vm.currentTab.value)
        vm.toggleHideShorts(true)
        settle({ vm.currentTab.value != AppTab.SHORTS })
        assertEquals(AppTab.HOME, vm.currentTab.value)
        assertFalse(vm.shortsShown.value)
    }

    @Test
    fun `a Short handed to the Shorts tab leaves a closed mini-player closed`() {
        val vm = viewModelWith(hideShorts = false)
        vm.onVideoState(com.example.data.WebVideoState(videoId = "videoAAAAA1", isPlaying = false))
        settle()
        vm.dismissMiniPlayer()
        assertEquals("videoAAAAA1", vm.miniPlayerDismissedFor.value)
        // A Short tapped in a search or a channel page, under a video, or a shared Shorts link:
        // it plays in the Shorts tab and the player page keeps the closed video.
        vm.openVideoUrl("https://www.youtube.com/shorts/abcdefghijk")
        settle()
        assertEquals(AppTab.SHORTS, vm.currentTab.value)
        assertEquals("videoAAAAA1", vm.miniPlayerDismissedFor.value)
        vm.selectTab(AppTab.HOME)
        vm.openLink("https://youtube.com/shorts/abcdefghijk?si=x")
        settle()
        assertEquals(AppTab.SHORTS, vm.currentTab.value)
        assertEquals("videoAAAAA1", vm.miniPlayerDismissedFor.value)
        // A channel page goes to the browse page: still closed.
        vm.openVideoUrl("https://m.youtube.com/@somechannel")
        settle()
        assertEquals("videoAAAAA1", vm.miniPlayerDismissedFor.value)
        // A video the player page opens brings the mini-player back.
        vm.openVideoUrl("https://m.youtube.com/watch?v=videoBBBBB2")
        settle()
        assertEquals("", vm.miniPlayerDismissedFor.value)
        assertTrue(vm.playerExpanded.value)

        // With "Hide Shorts" on a Short opens in the player page as before: the mini-player is back.
        vm.collapsePlayer()
        vm.onVideoState(com.example.data.WebVideoState(videoId = "videoBBBBB2", isPlaying = false))
        settle()
        vm.dismissMiniPlayer()
        assertTrue(vm.miniPlayerDismissedFor.value.isNotEmpty())
        vm.toggleHideShorts(true)
        settle({ vm.preferences.value.hideShorts })
        vm.openVideoUrl("https://www.youtube.com/shorts/abcdefghijk")
        settle()
        assertEquals("", vm.miniPlayerDismissedFor.value)
        assertTrue(vm.playerExpanded.value)
    }

    @Test
    fun `a Shorts link at a cold start waits for the stored setting`() {
        viewModelWith(hideShorts = false)
        // A new process: the link arrives before the settings are read.
        val vm = newViewModel()
        vm.openInPlayer("https://www.youtube.com/shorts/abcdefghijk")
        settle({ vm.currentTab.value == AppTab.SHORTS })
        assertEquals(AppTab.SHORTS, vm.currentTab.value)
        assertFalse("not in the player page", vm.playerExpanded.value)
    }

    @Test
    fun `the player pauses when the tab comes into view, not when the app comes back`() {
        val vm = viewModelWith(hideShorts = false)
        vm.onVideoState(com.example.data.WebVideoState(videoId = "videoAAAAA1", isPlaying = true))
        vm.setAppVisible(true)
        settle()
        commands.clear()
        vm.selectTab(AppTab.SHORTS)
        settle({ commands.isNotEmpty() })
        assertEquals(listOf(PlaybackCommand.PAUSE), commands.toList())
        vm.onVideoState(com.example.data.WebVideoState(videoId = "videoAAAAA1", isPlaying = false, pageUserPaused = true))
        settle()

        // The screen locks; Play on the lock screen; unlocked on the Shorts tab: it goes on.
        vm.setAppVisible(false)
        settle()
        vm.onVideoState(com.example.data.WebVideoState(videoId = "videoAAAAA1", isPlaying = true))
        settle()
        commands.clear()
        vm.setAppVisible(true)
        settle()
        assertFalse("not paused on coming back", commands.contains(PlaybackCommand.PAUSE))

        // Picture-in-picture expanded on the tab: not paused either.
        vm.setPipMode(true)
        settle()
        vm.setPipMode(false)
        settle()
        assertFalse("not paused after PiP", commands.contains(PlaybackCommand.PAUSE))
    }

    @Test
    fun `a Short liked or disliked in the tab or at a shorts address is marked a Short in the library`() {
        val vm = viewModelWith(hideShorts = false)
        val dao = com.example.data.StreamShieldDatabase.getInstance(app).libraryDao()
        fun video(id: String) = kotlinx.coroutines.runBlocking { dao.getVideo(id) }
        val chan = "UC" + "s".repeat(22)

        // Liked in the Shorts tab: remembered as a Short on its row (For you counts it half).
        vm.onShortsState(WebVideoState(videoId = "shortTab001", title = "A Short", channel = "Chan", channelId = chan, isPlaying = true))
        vm.onPageLikeTap("shortTab001", "like")
        settle({ video("shortTab001") != null })
        assertTrue(video("shortTab001")!!.isShort)

        // "Hide Shorts" on: a Short plays in the player page at its /shorts/ address; disliked there.
        vm.toggleHideShorts(true)
        settle({ vm.preferences.value.hideShorts })
        Thread.sleep(600) // taps closer than 0.5 s are taken as one
        vm.onVideoState(WebVideoState(videoId = "shortPage01", url = "https://m.youtube.com/shorts/shortPage01", title = "Another", channel = "Chan", channelId = chan))
        vm.onPageLikeTap("shortPage01", "dislike")
        settle({ video("shortPage01")?.isShort == true })
        assertTrue(video("shortPage01")!!.isShort)

        // A normal video liked in the player page is not a Short.
        Thread.sleep(600)
        vm.onVideoState(WebVideoState(videoId = "videoPage01", url = "https://m.youtube.com/watch?v=videoPage01", title = "A video", channel = "Chan", channelId = chan))
        vm.onPageLikeTap("videoPage01", "like")
        settle({ video("videoPage01") != null })
        assertFalse(video("videoPage01")!!.isShort)
    }

    @Test
    fun `Shorts the tab saw are marked in the library at start, other rows are not`() {
        val dao = com.example.data.StreamShieldDatabase.getInstance(app).libraryDao()
        fun video(id: String) = kotlinx.coroutines.runBlocking { dao.getVideo(id) }
        val chan = "UC" + "s".repeat(22)
        // Rows from before rows were marked (or written by sync without the mark).
        kotlinx.coroutines.runBlocking {
            dao.upsertVideo(com.example.data.VideoEntity("seenShort01", "A Short", chan, "Chan", 30, 0L, false, 1L))
            dao.upsertVideo(com.example.data.VideoEntity("someVideo01", "A video", chan, "Chan", 600, 0L, false, 1L))
        }
        app.getSharedPreferences("shorts_tab", android.content.Context.MODE_PRIVATE).edit()
            .putString("seen", "seenShort01,otherShort1").commit()

        // A factory of this test's own: AndroidViewModelFactory.getInstance keeps the first
        // test's application, whose preferences are not the ones written here.
        val store = ViewModelStore().also { stores.add(it) }
        ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[StreamShieldViewModel::class.java]
        settle({ video("seenShort01")?.isShort == true })
        assertTrue(video("seenShort01")!!.isShort)
        assertFalse(video("someVideo01")!!.isShort)
        // A seen Short the library does not have gets no row.
        assertEquals(null, video("otherShort1"))
    }
}

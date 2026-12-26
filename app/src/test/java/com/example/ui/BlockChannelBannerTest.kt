package com.example.ui

import com.example.testing.HangGuard
import org.junit.Rule
import android.app.Application
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.LibraryRepository
import com.example.data.StreamShieldDatabase
import com.example.recommend.ChannelAvatars
import com.example.sync.SyncEngine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * "Block channel" on a channel the person subscribes to asks "Unsubscribe too?" (the owner's
 * choice, December 2026): the subscription stays unless the banner's button is tapped.
 * (Short test name: Robolectric names its temp folder after it, and Windows paths stop at 260.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BlockChannelBannerTest {

    /** Fails a hung test with a thread dump instead of blocking the run (FreshAppSingletons). */
    @get:Rule val hangGuard = HangGuard()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val stores = ArrayList<ViewModelStore>()

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    @After
    fun tearDown() {
        stores.forEach { it.clear() }
        ChannelAvatars::class.java.getDeclaredField("file").apply { isAccessible = true }.set(ChannelAvatars, null)
    }

    private fun newViewModel(): StreamShieldViewModel {
        val store = ViewModelStore().also { stores.add(it) }
        // Not getInstance(app): that keeps the first test's Application (AGENTS.md).
        return ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[StreamShieldViewModel::class.java]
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

    @Test
    fun `subscribed channel asks first`() {
        val library = LibraryRepository(StreamShieldDatabase.getInstance(app).libraryDao(), SyncEngine.getInstance(app).recorder)
        val subscribed = "UCblockBannerSubscribed0"
        val other = "UCblockBannerNotSubscrib"
        assertTrue("subscribed", runBlocking { library.subscribe(subscribed, "Subscribed channel") })
        val vm = newViewModel()
        settle({ vm.preferencesLoaded.value })

        // Not subscribed: a plain banner, no button.
        vm.blockChannel(other, "Other channel")
        settle({ vm.statusBanner.value == "Blocked Other channel" })
        assertEquals("Blocked Other channel", vm.statusBanner.value)
        assertNull(vm.bannerAction.value)

        // Subscribed: the banner asks, and the subscription stays while it does.
        vm.blockChannel(subscribed, "Subscribed channel")
        settle({ vm.bannerAction.value != null })
        assertEquals("Blocked Subscribed channel. Unsubscribe too?", vm.statusBanner.value)
        assertEquals("Unsubscribe", vm.bannerAction.value?.label)
        assertTrue(runBlocking { subscribed in library.subscribedIds.first() })

        // The button unsubscribes, and its own message is the one left showing.
        vm.onBannerAction()
        settle({ subscribed !in runBlocking { library.subscribedIds.first() } && vm.statusBanner.value != null })
        settle(maxMs = 300)
        assertFalse(runBlocking { subscribed in library.subscribedIds.first() })
        assertEquals("Blocked and unsubscribed from Subscribed channel", vm.statusBanner.value)
        assertTrue(vm.preferences.value.blockedChannels.any { it.id == subscribed })
    }
}

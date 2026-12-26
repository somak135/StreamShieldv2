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
import com.example.engine.DislikeCount
import com.example.engine.ReturnDislikeClient
import com.example.recommend.ChannelAvatars
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Collections

/**
 * "Show dislike count" in the ViewModel: nothing is asked while it is off, one request per video
 * opened in front while it is on, nothing for YouTube Music or while the app is hidden or in PiP
 * (asked when it shows again), and one per Short swiped to in the Shorts tab.
 * (Short test name: Robolectric names its temp folder after it, and Windows paths stop at 260.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DislikeVmTest {

    /** Fails a hung test with a thread dump instead of blocking the run (FreshAppSingletons). */
    @get:Rule val hangGuard = HangGuard()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val stores = ArrayList<ViewModelStore>()
    /** The video ids the service was asked about. */
    private val asked: MutableList<String> = Collections.synchronizedList(ArrayList())
    /** The service answers 503 (down) while this is set. */
    @Volatile
    private var serviceDown = false

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    @After
    fun tearDown() {
        stores.forEach { it.clear() }
        ChannelAvatars::class.java.getDeclaredField("file").apply { isAccessible = true }.set(ChannelAvatars, null)
    }

    /** A ViewModel whose Return YouTube Dislike answers here: every video has 1,234 dislikes. */
    private fun newViewModel(): StreamShieldViewModel {
        val store = ViewModelStore().also { stores.add(it) }
        // Not getInstance(app): that keeps the first test's Application (AGENTS.md).
        val vm = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[StreamShieldViewModel::class.java]
        val service = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            asked += chain.request().url.queryParameter("videoId").orEmpty()
            if (serviceDown) {
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(503).message("Unavailable")
                    .body("".toResponseBody("text/plain".toMediaType())).build()
            } else {
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("{\"likes\":9,\"rawDislikes\":3,\"dislikes\":1234,\"deleted\":false}".toResponseBody("application/json".toMediaType()))
                    .build()
            }
        }).build()
        StreamShieldViewModel::class.java.getDeclaredField("returnDislike").apply { isAccessible = true }
            .set(vm, ReturnDislikeClient(service))
        settle({ vm.preferencesLoaded.value })
        return vm
    }

    /** Runs the main looper (and waits for the IO threads) until [done] or [maxMs]. */
    private fun settle(done: () -> Boolean = { false }, maxMs: Long = 5_000) {
        val until = System.currentTimeMillis() + maxMs
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        }
    }

    private fun video(id: String, host: String = "m.youtube.com") =
        WebVideoState(videoId = id, url = "https://$host/watch?v=$id", title = "T", channel = "C", durationSec = 300, isPlaying = true)

    private fun setting(vm: StreamShieldViewModel, on: Boolean) {
        vm.toggleReturnDislike(on)
        settle({ vm.preferences.value.returnDislikeEnabled == on })
    }

    @Test
    fun `off asks nothing`() {
        val vm = newViewModel()
        setting(vm, false)
        vm.onVideoState(video("videoAAAAA1"))
        vm.onVideoState(video("videoAAAAA2"))
        settle(maxMs = 500)
        assertTrue(asked.toString(), asked.isEmpty())
        assertNull(vm.playerDislikes.value)
    }

    @Test
    fun `one request per video opened`() {
        val vm = newViewModel()
        // Not Home: coming back to it would refresh For you (requests to YouTube).
        vm.selectTab(AppTab.LIBRARY)
        setting(vm, true)
        vm.onVideoState(video("videoAAAAA1"))
        settle({ vm.playerDislikes.value != null })
        assertEquals(DislikeCount("videoAAAAA1", 1234L), vm.playerDislikes.value)
        // The same video reporting again (progress, an address with &t=): not asked again.
        vm.onVideoState(video("videoAAAAA1").copy(positionSec = 10))
        vm.onVideoState(video("videoAAAAA1").copy(url = "https://m.youtube.com/watch?v=videoAAAAA1&t=10"))
        settle(maxMs = 300)
        assertEquals(listOf("videoAAAAA1"), asked.toList())

        // YouTube Music's songs have no count.
        vm.onVideoState(video("songAAAAAA1", host = "music.youtube.com"))
        settle(maxMs = 300)
        assertEquals(1, asked.size)

        // Hidden (autoplay moved on with the screen off): asked once the app shows again.
        vm.setAppVisible(false)
        vm.onVideoState(video("videoAAAAA2"))
        settle(maxMs = 300)
        assertEquals(1, asked.size)
        vm.setAppVisible(true)
        settle({ vm.playerDislikes.value?.videoId == "videoAAAAA2" })
        assertEquals(listOf("videoAAAAA1", "videoAAAAA2"), asked.toList())

        // In PiP the row under the video cannot be seen: the same.
        vm.setPipMode(true)
        vm.onVideoState(video("videoAAAAA3"))
        settle(maxMs = 300)
        assertEquals(2, asked.size)
        vm.setPipMode(false)
        settle({ vm.playerDislikes.value?.videoId == "videoAAAAA3" })
        assertEquals(3, asked.size)
    }

    @Test
    fun `a failed lookup is handed over`() {
        val vm = newViewModel()
        vm.selectTab(AppTab.LIBRARY)
        setting(vm, true)
        // The service is down: the page is told there is no count (its like count, YouTube's
        // own, waits for an answer about the video), and it is not kept as the answer.
        serviceDown = true
        vm.onVideoState(video("videoAAAAA1"))
        settle({ vm.playerDislikes.value != null })
        assertEquals(DislikeCount("videoAAAAA1", null, failed = true), vm.playerDislikes.value)
        assertEquals("setDislikes(\"videoAAAAA1\", null)", vm.playerDislikes.value?.pageCall())
        // Asked again when the app shows next; the count then replaces it.
        serviceDown = false
        vm.setAppVisible(false)
        settle(maxMs = 200)
        vm.setAppVisible(true)
        settle({ vm.playerDislikes.value?.failed == false })
        assertEquals(DislikeCount("videoAAAAA1", 1234L), vm.playerDislikes.value)
        assertEquals(listOf("videoAAAAA1", "videoAAAAA1"), asked.toList())
        // A count known is not asked for again.
        vm.setAppVisible(false)
        settle(maxMs = 200)
        vm.setAppVisible(true)
        settle(maxMs = 300)
        assertEquals(2, asked.size)
    }

    @Test
    fun `switching on asks for the video on screen, off forgets`() {
        val vm = newViewModel()
        setting(vm, false)
        vm.onVideoState(video("videoAAAAA1"))
        settle(maxMs = 300)
        assertTrue(asked.isEmpty())
        setting(vm, true)
        settle({ vm.playerDislikes.value != null })
        assertEquals(DislikeCount("videoAAAAA1", 1234L), vm.playerDislikes.value)
        setting(vm, false)
        settle(maxMs = 300)
        assertNull(vm.playerDislikes.value)
        vm.onVideoState(video("videoAAAAA2"))
        settle(maxMs = 300)
        assertEquals(listOf("videoAAAAA1"), asked.toList())
    }

    @Test
    fun `each Short swiped to is asked about`() {
        val vm = newViewModel()
        setting(vm, true)
        vm.toggleHideShorts(false)
        settle({ !vm.preferences.value.hideShorts })
        fun short(id: String) = WebVideoState(videoId = id, url = "https://m.youtube.com/shorts/$id", isPlaying = false)
        // The Shorts page's last report while the tab is out of view: asked once the tab shows.
        vm.onShortsState(short("shortAAAAA0"))
        settle(maxMs = 300)
        assertTrue(asked.isEmpty())
        vm.selectTab(AppTab.SHORTS)
        settle({ vm.shortsDislikes.value != null })
        assertEquals(DislikeCount("shortAAAAA0", 1234L), vm.shortsDislikes.value)
        vm.onShortsState(short("shortAAAAA1"))
        settle({ vm.shortsDislikes.value?.videoId == "shortAAAAA1" })
        vm.onShortsState(short("shortAAAAA1").copy(positionSec = 5))
        vm.onShortsState(short("shortAAAAA2"))
        settle({ vm.shortsDislikes.value?.videoId == "shortAAAAA2" })
        assertEquals(listOf("shortAAAAA0", "shortAAAAA1", "shortAAAAA2"), asked.toList())
        // The player page's count is its own.
        assertNull(vm.playerDislikes.value)
        vm.toggleHideShorts(true)
        settle({ vm.preferences.value.hideShorts })
        setting(vm, false)
    }
}

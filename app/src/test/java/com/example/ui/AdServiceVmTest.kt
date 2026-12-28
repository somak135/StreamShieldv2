package com.example.ui

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.browser.BrowserController
import com.example.data.StreamShieldDatabase
import com.example.data.WebVideoState
import com.example.service.BackgroundPlaybackService
import com.example.testing.HangGuard
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * An ad that ad blocking skips counts as playing for the playback service
 * ([WebVideoState.adPlaying]), not for anything that reads [WebVideoState.isPlaying]: an ad that
 * lasted over 3 s while the app was hidden took the service out of the foreground, which
 * Android 12+ does not give back from the background (Android 17 then mutes the app and cuts its
 * network).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AdServiceVmTest {

    /** Fails a hung test with a thread dump instead of blocking the run (FreshAppSingletons). */
    @get:Rule val hangGuard = HangGuard()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val viewModels = TestViewModels()

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    @After
    fun tearDown() {
        viewModels.clear()
    }

    /** What the playback service was told since the last call: playing (true) or paused, in order. */
    private fun serviceUpdates(): List<Boolean> {
        val out = ArrayList<Boolean>()
        while (true) {
            val next = shadowOf(app).nextStartedService ?: break
            if (next.component?.className == BackgroundPlaybackService::class.java.name && next.action == BackgroundPlaybackService.ACTION_UPDATE) {
                out.add(next.getBooleanExtra(BackgroundPlaybackService.EXTRA_PLAYING, false))
            }
        }
        return out
    }

    private fun pass(ms: Long) {
        var left = ms
        while (left > 0) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            left -= 500
        }
    }

    /** A video at 100 s of 300 s; during an ad the media element's length is the ad's (15 s). */
    private fun page(playing: Boolean, ad: Boolean = false, userPaused: Boolean = false, id: String = "adVideo0001") = WebVideoState(
        videoId = id, url = "https://m.youtube.com/watch?v=$id", title = "A video",
        channel = "A channel", durationSec = if (ad) 15 else 300, lengthSec = 300, positionSec = 100,
        isPlaying = playing, adPlaying = ad, pageUserPaused = userPaused
    )

    @Test
    fun `the page's ad flag is read`() {
        assertTrue(BrowserController.parseState(JSONObject("""{"videoId":"abc","playing":false,"ad":true}"""))!!.adPlaying)
        assertFalse(BrowserController.parseState(JSONObject("""{"videoId":"abc","playing":true}"""))!!.adPlaying)
    }

    @Test
    fun `an ad keeps the service playing, the video stays not playing`() {
        val vm = viewModels.make(app)
        settle({ vm.preferencesLoaded.value })
        vm.setAppVisible(false)
        settle(maxMs = 50)
        vm.onVideoState(page(playing = true))
        settle(maxMs = 50)
        assertEquals(listOf(true), serviceUpdates())

        // A mid-roll that ad blocking is skipping, and it takes long (it loads slowly).
        vm.onVideoState(page(playing = false, ad = true))
        settle(maxMs = 50)
        // Past the service's 3 s grace and the autoplay gap's 30 s: still "playing". Before, the
        // ad was "paused" (and its 15 s length against the video's 100 s position started an
        // autoplay gap that timed out as "nothing started").
        pass(31_000)
        vm.onVideoState(page(playing = false, ad = true))
        settle(maxMs = 50)
        val told = serviceUpdates()
        assertTrue(told.toString(), told.all { it })
        assertEquals("", vm.autoplayDiagnostics.value.gapResult)
        // The video's own state stays not playing: what history, the play log and the queue read
        // (the next test checks history and the play log).
        assertFalse(vm.videoState.value.isPlaying)

        // The video plays again after the ad, then the user pauses: a pause.
        vm.onVideoState(page(playing = true))
        settle(maxMs = 50)
        vm.onVideoState(page(playing = false, userPaused = true))
        settle(maxMs = 50)
        assertEquals(false, serviceUpdates().lastOrNull())
    }

    /**
     * What the closing claim above means: ad time is not the video playing for history and the
     * play log. A pre-roll skipped for 31 s before a video's first frame writes neither; the
     * video playing afterwards writes both (so the check could see them).
     */
    @Test
    fun `a skipped pre-roll is neither history nor a play`() {
        val vm = viewModels.make(app)
        settle({ vm.preferencesLoaded.value })
        val id = "adVideo0002"
        val db = StreamShieldDatabase.getInstance(app)
        fun entry() = runBlocking { db.libraryDao().getWatchEntry(id) }
        fun plays() = runBlocking { db.offlineDao().playsSince(0L) }.filter { it.videoId == id }
        vm.onVideoState(page(playing = false, ad = true, id = id))
        settle(maxMs = 50)
        repeat(3) {
            pass(10_500)
            vm.onVideoState(page(playing = false, ad = true, id = id))
            settle(maxMs = 50)
        }
        // Writes go to the database on another thread: given time to arrive.
        settle(maxMs = 500)
        assertNull(entry())
        assertTrue(plays().isEmpty())

        vm.onVideoState(page(playing = true, id = id))
        settle({ entry() != null && plays().isNotEmpty() })
        assertNotNull(entry())
        assertEquals(1, plays().size)
    }
}

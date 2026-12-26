package com.example.ui

import com.example.testing.HangGuard
import org.junit.Rule
import android.app.Application
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.PlayEventEntity
import com.example.data.StreamShieldDatabase
import com.example.data.UserPreferencesRepository
import com.example.data.VideoEntity
import com.example.recap.RecapPeriod
import com.example.recap.RecapTestSeed
import com.example.recommend.ChannelAvatars
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Music Recap in the ViewModel: clearing the watch history, here or from another device through
 * sync (on an IO thread), empties an open Recap and takes the Recap's card away.
 * (Short test name: Robolectric names its temp folder after it, and Windows paths stop at 260.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecapVmTest {

    /** Fails a hung test with a thread dump instead of blocking the run (FreshAppSingletons). */
    @get:Rule val hangGuard = HangGuard()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val stores = ArrayList<ViewModelStore>()
    private val db get() = StreamShieldDatabase.getInstance(app)
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val november = RecapPeriod.month(2026, 11)
    private val december = RecapPeriod.month(2026, 12)

    private fun at(time: String): Long = LocalDateTime.parse(time).atZone(zone).toInstant().toEpochMilli()

    private fun play(at: Long) =
        PlayEventEntity(videoId = "recapSongAA", startedAt = at, listenedSec = 200, durationSec = 240, completed = false, isMusic = true)

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        runBlocking(Dispatchers.IO) {
            db.offlineDao().clearPlays()
            UserPreferencesRepository(app).setRecapDismissed("")
            db.libraryDao().upsertVideos(listOf(VideoEntity("recapSongAA", "A song", "UCrecapArtistXXXXXXXXXXX", "An artist", 240, 0L, true, 0L)))
            // Enough in November (the card) and in December (the open Recap).
            repeat(12) { db.offlineDao().insertPlay(play(at("2026-11-1${it % 9}T20:00") + it)) }
            repeat(12) { db.offlineDao().insertPlay(play(at("2026-12-0${1 + it % 2}T20:00") + it)) }
        }
        // The card as on 3 December (November's Recap is due).
        RecapTestSeed.pretendCardDate(LocalDate.of(2026, 12, 3))
    }

    @After
    fun tearDown() {
        stores.forEach { it.clear() }
        RecapTestSeed.pretendCardDate(null)
        ChannelAvatars::class.java.getDeclaredField("file").apply { isAccessible = true }.set(ChannelAvatars, null)
    }

    private fun newViewModel(): StreamShieldViewModel {
        val store = ViewModelStore().also { stores.add(it) }
        // Not getInstance(app): that keeps the first test's Application (AGENTS.md).
        return ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[StreamShieldViewModel::class.java]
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

    /** A ViewModel with November's card showing and December's Recap open. */
    private fun withCardAndRecap(): StreamShieldViewModel {
        val vm = newViewModel()
        settle({ vm.preferencesLoaded.value })
        vm.recap.checkCard()
        settle({ vm.recap.card.value != null })
        assertEquals(november, vm.recap.card.value?.period)
        vm.recap.open(december)
        settle({ vm.recap.screen.value?.recap != null })
        assertEquals(12, vm.recap.screen.value?.recap?.plays)
        // Opening another period leaves the card.
        assertEquals(november, vm.recap.card.value?.period)
        return vm
    }

    private fun assertCleared(vm: StreamShieldViewModel) {
        settle({ vm.recap.screen.value?.recap?.plays == 0 && vm.recap.card.value == null })
        // And the card does not come back from a reading that was under way.
        settle(maxMs = 500)
        val recap = vm.recap.screen.value?.recap
        assertEquals(december, recap?.period)
        assertEquals(0, recap?.plays)
        assertFalse(recap!!.enough)
        assertNull(vm.recap.card.value)
        vm.recap.checkCard()
        settle(maxMs = 500)
        assertNull(vm.recap.card.value)
    }

    @Test
    fun `history cleared`() {
        val vm = withCardAndRecap()
        vm.clearWatchHistory()
        assertCleared(vm)
    }

    @Test
    fun `sync clear`() {
        val vm = withCardAndRecap()
        // Another device cleared the history: sync removes this device's plays from before it and
        // tells the ViewModel, on an IO thread.
        val before = at("2026-12-20T00:00")
        runBlocking(Dispatchers.IO) { db.syncDao().deletePlaysBefore(before) }
        val forget = StreamShieldViewModel::class.java.getDeclaredMethod("forgetHistoryBefore", Long::class.javaPrimitiveType)
            .apply { isAccessible = true }
        Thread { forget.invoke(vm, before) }.apply { start(); join() }
        assertCleared(vm)
    }
}

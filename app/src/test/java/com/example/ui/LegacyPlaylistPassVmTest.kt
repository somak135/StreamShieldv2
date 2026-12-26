package com.example.ui

import android.app.Application
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.LegacyPlaylistKinds
import com.example.data.PlaylistEntity
import com.example.data.PlaylistKind
import com.example.data.StreamShieldDatabase
import com.example.recommend.ChannelAvatars
import com.example.testing.HangGuard
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The view model's wiring of the one-time playlist kind pass (LegacyPlaylistKinds): its start is
 * taken when it is made, not when the pass (off the main thread) gets to run, so a YouTube Music
 * playlist made in between stays YouTube Music's while an older version's one turns YouTube's.
 * The pass is held through a test hook, so the order is forced, not left to the scheduler.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LegacyPlaylistPassVmTest {

    /** Fails a hung test with a thread dump instead of blocking the run (FreshAppSingletons). */
    @get:Rule val hangGuard = HangGuard()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val stores = ArrayList<ViewModelStore>()
    private val gate = CompletableDeferred<Unit>()
    private val reached = CompletableDeferred<Unit>()

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        LegacyPlaylistKinds.beforePassForTests = {
            reached.complete(Unit)
            gate.await()
        }
    }

    @After
    fun tearDown() {
        gate.complete(Unit)
        LegacyPlaylistKinds.beforePassForTests = null
        stores.forEach { it.clear() }
        ChannelAvatars::class.java.getDeclaredField("file").apply { isAccessible = true }.set(ChannelAvatars, null)
    }

    private fun settle(done: () -> Boolean = { false }, maxMs: Long = 5_000) {
        val until = System.currentTimeMillis() + maxMs
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        }
    }

    private val dao get() = StreamShieldDatabase.getInstance(app).libraryDao()

    private fun named(name: String) = runBlocking { dao.allPlaylists().firstOrNull { it.name == name } }

    @Test
    fun `a music playlist made while the pass waits stays music`() {
        // An older version's playlist (kind from a music video's isMusic), made ten days ago.
        val oldId = runBlocking {
            dao.insertPlaylist(
                PlaylistEntity(
                    name = "Old songs", kind = PlaylistKind.MUSIC.name, builtIn = null,
                    createdAt = System.currentTimeMillis() - 10 * 24 * 60 * 60_000L
                )
            )
        }

        val store = ViewModelStore().also { stores.add(it) }
        val beforeMade = System.currentTimeMillis()
        val vm = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[StreamShieldViewModel::class.java]
        val afterMade = System.currentTimeMillis()
        // Its start is noted while it is made, not later by the pass's coroutine (which may run
        // after the first playlist is made): that noted start is the pass's cutoff.
        val noted = LegacyPlaylistKinds.earliestStartForTests()
        assertTrue("start not noted when made: $noted", noted in beforeMade..afterMade)
        // The pass is waiting inside its lock, before it has read anything.
        settle({ reached.isCompleted })
        assertTrue("the pass did not start", reached.isCompleted)

        // The Music tab's "+" right after the start, before the pass reads the table.
        vm.createMusicPlaylist("Made at once")
        settle({ named("Made at once") != null })
        assertEquals(PlaylistKind.MUSIC.name, named("Made at once")!!.kind)

        gate.complete(Unit)
        settle({ LegacyPlaylistKinds.done(app) })
        assertTrue("the pass did not finish", LegacyPlaylistKinds.done(app))

        assertEquals(PlaylistKind.VIDEO.name, runBlocking { dao.getPlaylist(oldId) }!!.kind)
        assertEquals(PlaylistKind.MUSIC.name, named("Made at once")!!.kind)
    }
}

package com.example.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.LibraryRepository
import com.example.data.StreamShieldDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.SecureRandom
import java.util.Collections

/**
 * The app's side of sync (what the ViewModel wires up): Settings' actions, scanned codes routed
 * by kind, the invitation's 2 minutes, and when the app syncs on its own (short timings here,
 * real ones in [SyncScheduleRuleTest]). Each phone has its own engine and database and talks to
 * [FakePostBox].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SyncControllerTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val box = FakePostBox { System.currentTimeMillis() }
    private val url = "https://sync.test"
    private val scopes = ArrayList<CoroutineScope>()
    private val opened = ArrayList<StreamShieldDatabase>()

    private val fast = SyncScheduleRule.Timing(debounceMs = 300, maxWaitMs = 1_500, showGapMs = 1_000, startDelayMs = 200, inviteShownMs = 400)

    inner class Phone(val name: String, serverUrl: String = url, timing: SyncScheduleRule.Timing = fast) {
        val db: StreamShieldDatabase = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java)
            .allowMainThreadQueries().build().also { opened += it }
        val engine = SyncEngine(
            db, MemorySyncStateStore(), box.client(), System::currentTimeMillis, SecureRandom(), name,
            SyncEngine.Config(rendezvousPollMs = 20, rendezvousTimeoutMs = 5_000)
        )
        val repo = LibraryRepository(db.libraryDao(), engine.recorder)
        val scheduled: MutableList<Boolean> = Collections.synchronizedList(ArrayList())
        val notes: MutableList<String> = Collections.synchronizedList(ArrayList())
        val shown: MutableList<String> = Collections.synchronizedList(ArrayList())
        val url = MutableStateFlow(serverUrl)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }
        val sync = SyncController(engine, scope, this.url, { scheduled += it }, { notes += it }, { shown += it }, timing)

        fun spaceId(): String = SyncCrypto.deriveKeys((SyncCodec.parseQr(engine.inviteQr()!!) as SyncCodec.Qr.Invite).secret).spaceId
        fun deltas(): Int = box.deltas(spaceId()).size
    }

    @After
    fun close() {
        scopes.forEach { it.cancel() }
        opened.forEach { it.close() }
    }

    /** Waits (real time) until [condition] holds, up to [ms]. */
    private suspend fun await(what: String, ms: Long = 5_000, condition: suspend () -> Boolean) {
        val until = System.currentTimeMillis() + ms
        while (!condition()) {
            if (System.currentTimeMillis() > until) throw AssertionError("Timed out waiting for: $what")
            delay(10)
        }
    }

    private suspend fun started(name: String = "Phone A"): Phone = Phone(name).also { p ->
        p.sync.start()
        await("$name syncing") { p.sync.state.value.on && !p.sync.state.value.busy }
    }

    private suspend fun idle(p: Phone) = await("${p.name} idle") { !p.sync.state.value.busy }

    @Test
    fun `Start syncing needs a post box address, then turns sync on with the hourly job`() = runBlocking {
        val p = Phone("Phone A", serverUrl = "")
        assertFalse(p.sync.state.value.on)
        assertEquals("", p.sync.state.value.serverUrl)
        p.sync.start()
        await("message") { p.sync.state.value.message == SyncController.NO_POST_BOX }
        assertEquals(listOf(SyncController.NO_POST_BOX), p.notes)
        assertTrue(box.spaces.isEmpty())
        assertEquals(listOf(false), p.scheduled) // off at start: no background job

        p.url.value = url
        await("address shown") { p.sync.state.value.serverUrl == url }
        p.sync.start()
        await("on") { p.sync.state.value.on && !p.sync.state.value.busy }
        val s = p.sync.state.value
        assertNull(s.message)
        assertTrue(s.lastSyncedAt > 0)
        assertEquals("Synced · just now", syncStatusLine(s, s.lastSyncedAt + 1_000))
        assertEquals(url, s.serverUrl)
        assertEquals(listOf(false, true), p.scheduled)
        await("note") { p.notes.lastOrNull() == "Syncing is on." }
    }

    @Test
    fun `scanned codes are routed by kind`() = runBlocking {
        val a = started()
        val b = Phone("Phone B")

        b.sync.onScanned("https://example.com/not-a-sync-code")
        await("message") { b.sync.state.value.message == SyncController.NOT_A_CODE }

        // A computer's join code on a phone that does not sync yet.
        val laptop = Phone("Laptop")
        val code = laptop.engine.makeJoinCode(url)
        b.sync.onScanned(code.qr)
        await("message") { b.sync.state.value.message == SyncController.JOIN_CODE_WHILE_OFF }

        // An invitation joins its library.
        b.sync.onScanned(a.engine.inviteQr()!!)
        await("B joined") { b.sync.state.value.on && !b.sync.state.value.busy }
        await("no message") { b.sync.state.value.message == null }
        assertEquals(true, b.scheduled.last())
        await("note") { b.notes.lastOrNull() == "Joined. Your library is syncing." }

        // A computer's join code on a phone that syncs: the secret goes through the post box.
        val waiting = async(Dispatchers.Default) { laptop.engine.awaitRendezvous(code) }
        a.sync.onScanned(code.qr)
        val joined = waiting.await()
        assertTrue(joined.message, joined.ok)
        assertEquals("Joined Phone A. Your library is syncing.", joined.message)
        assertTrue(laptop.engine.isOn)
        await("A told") { a.notes.lastOrNull() == "Sent. The other device joins in a moment." }

        // Another library's invitation on a phone that syncs: it says so and changes nothing.
        val other = started("Phone C")
        a.sync.onScanned(other.engine.inviteQr()!!)
        await("A refused") { a.notes.lastOrNull() == "This device already syncs with another library. Stop syncing first." }
        await("message") { a.sync.state.value.message == "This device already syncs with another library. Stop syncing first." }
        assertEquals(b.engine.inviteQr(), a.engine.inviteQr())
    }

    @Test
    fun `the scanner's failure is shown in plain words`() = runBlocking {
        val p = Phone("Phone A")
        p.sync.onScanFailed(SyncScanner.SETTING_UP)
        await("message") { p.sync.state.value.message == SyncScanner.SETTING_UP }
        assertEquals(listOf(SyncScanner.SETTING_UP), p.notes)
    }

    @Test
    fun `the invitation is shown for a while, logged for tests, and hidden when the app is left`() = runBlocking {
        val p = Phone("Phone A")
        p.sync.showInvite()
        assertNull("nothing to show while off", p.sync.state.value.invite)

        p.sync.start()
        await("on") { p.sync.state.value.on && !p.sync.state.value.busy }
        p.sync.showInvite()
        await("shown") { p.sync.state.value.invite != null }
        assertEquals(p.engine.inviteQr(), p.sync.state.value.invite)
        assertEquals(listOf(p.engine.inviteQr()), p.shown)
        assertTrue(p.sync.state.value.inviteUntil > System.currentTimeMillis())
        await("hidden after its time", ms = 3_000) { p.sync.state.value.invite == null }

        p.sync.showInvite()
        await("shown again") { p.sync.state.value.invite != null }
        p.sync.hideInvite()
        await("hidden by closing the sheet") { p.sync.state.value.invite == null }

        p.sync.showInvite()
        await("shown a third time") { p.sync.state.value.invite != null }
        p.sync.onAppVisible(false)
        await("hidden when the app is left") { p.sync.state.value.invite == null }
    }

    @Test
    fun `a change is sent about a debounce after it while the app is open`() = runBlocking {
        val a = started()
        val before = a.deltas()
        a.repo.subscribe("UCaaaaaaaaaaaaaaaaaaaaaa", "Channel")
        delay(100)
        assertEquals("not before the debounce", before, a.deltas())
        await("sent after the debounce") { a.deltas() == before + 1 }
        idle(a)
        assertEquals(0, a.sync.state.value.pending)

        // A stream of changes (playback progress every 15 s) is still sent within the cap.
        val start = a.deltas()
        repeat(12) { i ->
            a.repo.recordSearch("query $i")
            delay(150)
        }
        assertTrue("sent while changes kept coming", a.deltas() > start)
    }

    @Test
    fun `leaving the app sends what waits at once, hidden changes wait for the next occasion`() = runBlocking {
        val a = started()
        val before = a.deltas()
        a.repo.subscribe("UCaaaaaaaaaaaaaaaaaaaaaa", "Channel")
        a.sync.onAppVisible(false)
        await("pushed on leaving", ms = 250) { a.deltas() == before + 1 }
        idle(a)

        // Hidden: a change (background playback) is not sent by a timer...
        a.repo.subscribe("UCbbbbbbbbbbbbbbbbbbbbbb", "Other")
        delay(700)
        assertEquals(before + 1, a.deltas())
        // ...and leaving again with nothing new costs no request.
        val requests = box.requests
        a.sync.onAppVisible(false)
        delay(100)
        // (the change above is still waiting, so this one does push)
        await("pushed the hidden change") { a.deltas() == before + 2 }
        idle(a)
        val after = box.requests
        a.sync.onAppVisible(false)
        delay(200)
        assertEquals("nothing waiting: no request", after, box.requests)
        assertTrue(after > requests)
    }

    @Test
    fun `coming to the front pulls what other devices sent, not twice in a row`() = runBlocking {
        val a = started()
        val b = Phone("Phone B")
        b.sync.onScanned(a.engine.inviteQr()!!)
        await("B joined") { b.sync.state.value.on && !b.sync.state.value.busy }

        a.sync.onAppVisible(false)
        val before = b.deltas()
        b.repo.subscribe("UCaaaaaaaaaaaaaaaaaaaaaa", "Channel")
        b.sync.onAppVisible(false)
        await("B pushed") { b.deltas() > before }
        idle(b)
        delay(1_100) // past the gap since A's last sync

        a.sync.onAppVisible(true)
        await("A pulled") { a.db.libraryDao().allSubscriptions().any { it.channelId == "UCaaaaaaaaaaaaaaaaaaaaaa" } }
        idle(a)
        assertEquals(listOf("Phone B"), a.sync.state.value.otherDevices)

        // Within the gap (a lock and unlock): no second pull.
        val requests = box.requests
        a.sync.onAppVisible(false)
        a.sync.onAppVisible(true)
        delay(200)
        assertEquals(requests, box.requests)
    }

    @Test
    fun `the first sync after the app starts waits a moment, later ones do not`() = runBlocking {
        val a = Phone("Phone A")
        assertTrue(a.engine.startNew(url).ok) // syncing from an earlier run of the app
        idle(a)
        val requests = box.requests
        a.sync.onAppVisible(true) // the app's first onStart
        delay(80)
        assertEquals("waits for a video opened at once", requests, box.requests)
        await("synced after the delay") { box.requests > requests }
        idle(a)

        delay(1_100) // past the gap
        a.sync.onAppVisible(false)
        val later = box.requests
        a.sync.onAppVisible(true)
        await("at once", ms = 150) { box.requests > later }
    }

    @Test
    fun `Sync now, Devices and Stop`() = runBlocking {
        val a = started()
        val b = Phone("Phone B")
        b.sync.onScanned(a.engine.inviteQr()!!)
        await("B joined") { b.sync.state.value.on && !b.sync.state.value.busy }
        // A learns B's name from B's first batch.
        b.repo.subscribe("UCaaaaaaaaaaaaaaaaaaaaaa", "Channel")
        b.sync.syncNow()
        await("B synced") { b.notes.lastOrNull() == "Synced." }
        idle(b)

        a.sync.syncNow()
        await("synced") { a.notes.lastOrNull() == "Synced." }
        idle(a)
        assertEquals(1, a.db.libraryDao().allSubscriptions().size)

        a.sync.loadDevices()
        await("devices") { a.sync.state.value.devices != null && !a.sync.state.value.devicesLoading }
        val devices = a.sync.state.value.devices!!
        assertEquals(2, devices.size)
        assertTrue("this device first", devices[0].isThisDevice)
        assertEquals("Phone A", devices[0].name)
        assertEquals("Phone B", devices[1].name)

        a.sync.showInvite()
        await("shown") { a.sync.state.value.invite != null }
        a.sync.stop()
        await("off") { !a.sync.state.value.on && !a.sync.state.value.busy }
        assertNull(a.sync.state.value.invite)
        assertNull(a.sync.state.value.devices)
        assertEquals(false, a.scheduled.last())
        await("note") { a.notes.lastOrNull() == "Sync is off on this device. Your library stays." }
        assertNotNull(a.db.libraryDao())
    }

    @Test
    fun `failures while syncing show in the status line`() = runBlocking {
        val a = started()
        box.spaces.clear() // the post box lost the library
        a.sync.syncNow()
        await("failed") { a.sync.state.value.error != null && !a.sync.state.value.busy }
        val s = a.sync.state.value
        assertEquals("The sync server no longer has this library. Set up sync again.", syncStatusLine(s))
        assertEquals(s.error, s.message)
    }

    @Test
    fun `close lets go of the engine`() {
        val p = Phone("Phone A")
        assertNotNull(p.engine.onLocalChange)
        p.sync.close()
        assertNull(p.engine.onLocalChange)
    }

    @Test
    fun `status line in plain words`() {
        val now = 1_767_000_000_000L
        assertEquals("Off", syncStatusLine(SyncUiState(), now))
        assertEquals("Joining…", syncStatusLine(SyncUiState(working = "Joining…"), now))
        val on = SyncUiState(on = true, lastSyncedAt = now - 150_000)
        assertEquals("Synced · 2 minutes ago", syncStatusLine(on, now))
        assertEquals("Syncing…", syncStatusLine(on.copy(busy = true), now))
        assertEquals("No connection to the sync server.", syncStatusLine(on.copy(error = "No connection to the sync server."), now))
        assertEquals("Not synced yet", syncStatusLine(SyncUiState(on = true), now))
    }
}

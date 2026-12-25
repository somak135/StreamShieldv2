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
import kotlinx.coroutines.launch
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

    inner class Phone(
        val name: String,
        serverUrl: String = url,
        timing: SyncScheduleRule.Timing = fast,
        snapshotEveryMs: Long = SyncEngine.Config().snapshotEveryMs
    ) {
        val db: StreamShieldDatabase = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java)
            .allowMainThreadQueries().build().also { opened += it }
        /** Each request to the post box takes this long (a slow connection). */
        @Volatile var requestDelayMs = 0L
        /** Runs on the sync's thread before each request reaches the post box. */
        @Volatile var beforeRequest: ((okhttp3.Request) -> Unit)? = null
        val engine = SyncEngine(
            db, MemorySyncStateStore(),
            box.client { if (requestDelayMs > 0) Thread.sleep(requestDelayMs); true }.newBuilder().apply {
                interceptors().add(0, okhttp3.Interceptor { chain -> beforeRequest?.invoke(chain.request()); chain.proceed(chain.request()) })
            }.build(),
            System::currentTimeMillis, SecureRandom(), name,
            SyncEngine.Config(rendezvousPollMs = 20, rendezvousTimeoutMs = 5_000, snapshotEveryMs = snapshotEveryMs)
        )
        val repo = LibraryRepository(db.libraryDao(), engine.recorder)
        val scheduled: MutableList<Boolean> = Collections.synchronizedList(ArrayList())
        val notes: MutableList<String> = Collections.synchronizedList(ArrayList())
        val shown: MutableList<String> = Collections.synchronizedList(ArrayList())
        /** Codes hidden again (a copy of each leaves the clipboard). */
        val hidden: MutableList<String> = Collections.synchronizedList(ArrayList())
        /** Times another device cleared the history before, as the app was told. */
        val cleared: MutableList<Long> = Collections.synchronizedList(ArrayList())
        /** Times the controller said a joined library arrived (Home and Quick picks rebuilt). */
        val arrived = java.util.concurrent.atomic.AtomicInteger()
        /** Times the controller said another device's watching arrived ("Continue" looks again). */
        val watches = java.util.concurrent.atomic.AtomicInteger()
        val url = MutableStateFlow(serverUrl)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }
        val sync = SyncController(engine, scope, this.url, { scheduled += it }, { notes += it }, { shown += it }, timing,
            historyCleared = { cleared += it }, libraryArrived = { arrived.incrementAndGet() }, codeHidden = { hidden += it },
            watchesArrived = { watches.incrementAndGet() })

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
    fun `joining a library with records rebuilds the lists made from the old one, once`() = runBlocking {
        val a = started()
        a.repo.subscribe("UCaaaaaaaaaaaaaaaaaaaaaa", "Channel")
        a.sync.syncNow()
        await("A sent") { a.deltas() > 0 && !a.sync.state.value.busy }

        val b = Phone("Phone B")
        b.sync.onScanned(a.engine.inviteQr()!!)
        await("B joined") { b.sync.state.value.on && !b.sync.state.value.busy }
        await("arrived") { b.arrived.get() == 1 }
        // Later syncs do not rebuild them again (Home has its own rules for that).
        b.sync.syncNow()
        await("B idle") { !b.sync.state.value.busy }
        assertEquals(1, b.arrived.get())
        // Starting a library of one's own brings nothing in.
        assertEquals(0, a.arrived.get())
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

        // A computer's join code on a phone that syncs: the secret goes through the post box,
        // and the phone shows the check code the computer must show too (SPEC 6).
        val waiting = async(Dispatchers.Default) { laptop.engine.awaitRendezvous(code) }
        val notesBefore = a.notes.size
        a.sync.onScanned(code.qr)
        val received = waiting.await()
        assertTrue(received.message, received.ok)
        await("A shows the check code") { a.sync.state.value.checkCode != null }
        assertEquals(received.checkCode, a.sync.state.value.checkCode)
        idle(a)
        assertNull(a.sync.state.value.message)
        assertEquals("the dialog says it, no banner", notesBefore, a.notes.size)
        assertFalse(laptop.engine.isOn)
        val joined = laptop.engine.confirmJoin(received.offer!!)
        assertTrue(joined.message, joined.ok)
        assertEquals("Joined Phone A. Your library is syncing.", joined.message)
        assertTrue(laptop.engine.isOn)
        a.sync.dismissCheckCode()
        await("dialog closed") { a.sync.state.value.checkCode == null }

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
        p.sync.onScanFailed(SyncScanner.CAMERA_OFF)
        await("message") { p.sync.state.value.message == SyncScanner.CAMERA_OFF }
        assertEquals(listOf(SyncScanner.CAMERA_OFF), p.notes)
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
        // Each hiding is reported, so a copy of the code leaves the clipboard ([SyncClipboard]).
        val code = p.engine.inviteQr()!!
        await("hidden reported") { p.hidden == listOf(code) }

        p.sync.showInvite()
        await("shown again") { p.sync.state.value.invite != null }
        p.sync.hideInvite()
        await("hidden by closing the sheet") { p.sync.state.value.invite == null }
        assertEquals(listOf(code, code), p.hidden)
        p.sync.hideInvite()
        assertEquals("nothing shown, nothing reported", 2, p.hidden.size)

        p.sync.showInvite()
        await("shown a third time") { p.sync.state.value.invite != null }
        p.sync.onAppVisible(false)
        await("hidden when the app is left") { p.sync.state.value.invite == null }
        assertEquals(3, p.hidden.size)

        p.sync.showInvite()
        await("shown a fourth time") { p.sync.state.value.invite != null }
        p.sync.stop()
        await("hidden when sync stops") { p.hidden.size == 4 }
    }

    @Test
    fun `a copied invitation leaves the clipboard when the code expires`() = runBlocking {
        val p = started()
        val clipboard = SyncClipboard(context)
        p.sync.showInvite()
        await("shown") { p.sync.state.value.invite != null }
        assertTrue(clipboard.copy(p.sync.state.value.invite!!))
        val cm = context.getSystemService(android.content.ClipboardManager::class.java)
        assertTrue(cm.hasPrimaryClip())
        await("expired", ms = 3_000) { p.hidden.isNotEmpty() }
        // The ViewModel releases it on the main thread; here, on the test's.
        clipboard.release(p.hidden.single())
        assertFalse(cm.hasPrimaryClip())
    }

    @Test
    fun `a pasted code is handled as a scanned one, once the person said yes`() = runBlocking {
        val a = started()
        val b = Phone("Phone B")
        b.sync.onPasted(SyncPaste.Decision.Empty)
        await("nothing to paste") { b.sync.state.value.message == SyncPaste.NOTHING_TO_PASTE }
        assertEquals(listOf(SyncPaste.NOTHING_TO_PASTE), b.notes)
        b.sync.onPasted(SyncPaste.Decision.NotACode)
        await("not a code") { b.sync.state.value.message == SyncController.NOT_A_CODE }

        // A computer's join code on a phone that does not sync yet: as when scanned (nothing leaves
        // the phone, so nothing to ask).
        val laptop = Phone("Laptop")
        val code = laptop.engine.makeJoinCode(url)
        b.sync.onPasted(SyncPaste.decide(code.qr))
        await("join code while off") { b.sync.state.value.message == SyncController.JOIN_CODE_WHILE_OFF }
        assertNull(b.sync.state.value.pasteCheck)

        // An invitation: asked first, naming the post box; then it joins its library.
        b.sync.onPasted(SyncPaste.decide(a.engine.inviteQr()!!))
        await("asked") { b.sync.state.value.pasteCheck != null }
        assertEquals(SyncPasteCheck(forComputer = false, postBox = url), b.sync.state.value.pasteCheck)
        assertNull("the earlier failure no longer shows", b.sync.state.value.message)
        delay(100)
        assertFalse("not joined before the yes", b.sync.state.value.on)
        assertFalse(b.sync.state.value.busy)
        b.sync.confirmPaste()
        await("B joined") { b.sync.state.value.on && !b.sync.state.value.busy }
        await("note") { b.notes.lastOrNull() == "Joined. Your library is syncing." }
        assertNull(b.sync.state.value.pasteCheck)

        // A computer's join code on a phone that syncs: asked first, then the check code still
        // comes first on the computer (SPEC 6).
        val waiting = async(Dispatchers.Default) { laptop.engine.awaitRendezvous(code) }
        a.sync.onPasted(SyncPaste.decide(code.qr))
        await("asked") { a.sync.state.value.pasteCheck != null }
        assertEquals(SyncPasteCheck(forComputer = true, postBox = url, ownPostBox = null), a.sync.state.value.pasteCheck)
        delay(100)
        assertFalse("nothing sent before the yes", box.answered(code.rid))
        a.sync.confirmPaste()
        val received = waiting.await()
        assertTrue(received.message, received.ok)
        await("A shows the check code") { a.sync.state.value.checkCode != null }
        assertEquals(received.checkCode, a.sync.state.value.checkCode)
        assertNull(a.sync.state.value.pasteCheck)
        assertFalse("joins only once confirmed there", laptop.engine.isOn)
    }

    @Test
    fun `a pasted join code with another post box warns, and Cancel sends nothing`() = runBlocking {
        val a = started()
        val stranger = Phone("Stranger", serverUrl = "https://elsewhere.example")
        val code = stranger.engine.makeJoinCode("https://elsewhere.example")
        a.sync.onPasted(SyncPaste.decide(code.qr))
        await("asked") { a.sync.state.value.pasteCheck != null }
        val check = a.sync.state.value.pasteCheck!!
        assertTrue(check.forComputer)
        assertEquals("https://elsewhere.example", check.postBox)
        assertEquals("this library's own, for the warning", url, check.ownPostBox)
        // The question never holds the code (it holds no key, only addresses).
        assertFalse(a.sync.state.value.toString().contains(code.qr))

        a.sync.cancelPaste()
        await("question gone") { a.sync.state.value.pasteCheck == null }
        delay(150)
        // The fake post box answers for every address, so a send to the other one would show here.
        assertFalse("nothing sent", box.answered(code.rid))
        assertNull(a.sync.state.value.checkCode)
        assertTrue("no banner for a no", a.notes.none { it.startsWith("Check that") })
        // A yes after the no does nothing: the code was forgotten.
        a.sync.confirmPaste()
        delay(150)
        assertFalse(box.answered(code.rid))

        // The same post box written another way is not "another post box".
        val laptop = Phone("Laptop")
        val sameBox = laptop.engine.makeJoinCode("https://SYNC.test/")
        a.sync.onPasted(SyncPaste.decide(sameBox.qr))
        await("asked again") { a.sync.state.value.pasteCheck != null }
        assertNull(a.sync.state.value.pasteCheck!!.ownPostBox)
        a.sync.cancelPaste()
    }

    @Test
    fun `a pasted code waiting for a yes is forgotten when the app is left or sync stops`() = runBlocking {
        val a = started()
        val laptop = Phone("Laptop")
        val code = laptop.engine.makeJoinCode(url)
        a.sync.onPasted(SyncPaste.decide(code.qr))
        await("asked") { a.sync.state.value.pasteCheck != null }
        a.sync.onAppVisible(false)
        await("forgotten when left") { a.sync.state.value.pasteCheck == null }
        a.sync.confirmPaste()
        delay(150)
        assertFalse(box.answered(code.rid))

        a.sync.onAppVisible(true)
        a.sync.onPasted(SyncPaste.decide(code.qr))
        await("asked again") { a.sync.state.value.pasteCheck != null }
        a.sync.stop()
        await("forgotten when sync stops") { a.sync.state.value.pasteCheck == null }
        await("off") { !a.sync.state.value.on && !a.sync.state.value.busy }
        a.sync.confirmPaste()
        delay(150)
        assertFalse(box.answered(code.rid))
    }

    @Test
    fun `a pasted invitation while syncing is used at once, as nothing leaves the phone`() = runBlocking {
        val a = started()
        val other = started("Phone C")
        other.sync.onPasted(SyncPaste.decide(a.engine.inviteQr()!!))
        await("refused") { other.sync.state.value.message == "This device already syncs with another library. Stop syncing first." }
        assertNull(other.sync.state.value.pasteCheck)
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
        // Imported history older than 90 days (local history, SPEC 4): counted when Devices opens.
        a.db.libraryDao().upsertWatchEntries(
            List(3) { i -> com.example.data.WatchEntryEntity("old0000000$i", 0, 0, 0.95f, 1L, 1L, 1, false, localOnly = true) }
        )

        a.sync.loadDevices()
        await("devices") { a.sync.state.value.devices != null && !a.sync.state.value.devicesLoading }
        assertEquals(3, a.sync.state.value.localHistory)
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
    fun `failures while syncing show in the status line, a lost library is made again`() = runBlocking {
        val a = started()
        a.repo.subscribe("UCaaaaaaaaaaaaaaaaaaaaaa", "Channel")
        idle(a)
        box.spaces.clear() // the post box lost the library (or deleted it after 180 days unused)
        a.sync.syncNow()
        await("synced") { a.notes.lastOrNull() == "Synced." }
        idle(a)
        assertNull(a.sync.state.value.error)
        assertTrue(box.spaces.containsKey(a.spaceId()))
        assertTrue("the library was sent again", a.deltas() > 0)

        // The post box has the space under another token: that one cannot be mended here.
        box.spaces[a.spaceId()] = FakePostBox.Space("0".repeat(64))
        a.sync.syncNow()
        await("failed") { a.sync.state.value.error != null && !a.sync.state.value.busy }
        val s = a.sync.state.value
        assertTrue(syncStatusLine(s).startsWith("The post box did not accept this device. Stop syncing, then join again. Last synced "))
        assertEquals(s.error, s.message)
    }

    @Test
    fun `an action asked while another runs waits for it, it is not dropped`() = runBlocking {
        val a = started()
        a.requestDelayMs = 150 // Sync now takes a while
        a.sync.syncNow()
        await("syncing") { a.sync.state.value.working == "Syncing…" }
        // Stop confirmed meanwhile: done right after the sync.
        a.sync.stop()
        await("off") { !a.sync.state.value.on && !a.sync.state.value.busy }
        assertFalse(a.engine.isOn)
        val (synced, stopped) = a.notes.takeLast(2)
        assertTrue(synced, synced == "Up to date." || synced == "Synced.")
        assertEquals("Sync is off on this device. Your library stays.", stopped)
        assertEquals(false, a.scheduled.last())

        // A computer's code scanned while a sync runs is answered after it.
        val b = started("Phone B")
        val laptop = Phone("Laptop")
        val code = laptop.engine.makeJoinCode(url)
        b.requestDelayMs = 150
        b.sync.syncNow()
        b.sync.onScanned(code.qr)
        val received = laptop.engine.awaitRendezvous(code)
        assertTrue(received.message, received.ok)
        await("B shows the check code") { b.sync.state.value.checkCode == received.checkCode }
    }

    @Test
    fun `close lets go of the engine`() {
        val p = Phone("Phone A")
        assertNotNull(p.engine.onLocalChange)
        assertNotNull(p.engine.onHistoryCleared)
        p.sync.close()
        assertNull(p.engine.onLocalChange)
        assertNull(p.engine.onHistoryCleared)
    }

    @Test
    fun `continue offer round trip`() = runBlocking {
        val a = started()
        val b = Phone("Phone B")
        b.sync.onScanned(a.engine.inviteQr()!!)
        await("B joined") { b.sync.state.value.on && !b.sync.state.value.busy }
        assertTrue(a.engine.syncNow().ok)
        val before = a.watches.get()

        // Watched on B, stopped at 10:00, sent.
        b.repo.rememberVideo("videoAAAAAA", "A long talk", "UCaaaaaaaaaaaaaaaaaaaaaa", "Talks", 1800, 0, false)
        b.repo.recordProgress("videoAAAAAA", 600, 1800, isMusic = false, newSession = true)
        assertTrue(b.engine.syncNow().ok)
        // Nothing yet on A.
        assertNull(a.engine.continueOffer(System.currentTimeMillis(), "", "").offer)

        a.sync.syncNow()
        await("A told") { a.watches.get() > before }
        idle(a)
        val offer = a.engine.continueOffer(System.currentTimeMillis(), "", "").offer
        assertNotNull(offer)
        assertEquals("videoAAAAAA", offer!!.videoId)
        assertEquals("Phone B", offer.deviceName)
        assertEquals(600, offer.positionSec)
        assertEquals(1800, offer.durationSec)
        assertEquals("A long talk", offer.title)
        // B itself is offered nothing: the watching is its own.
        assertNull(b.engine.continueOffer(System.currentTimeMillis(), "", "").offer)
        // Dismissed on A: gone.
        assertNull(a.engine.continueOffer(System.currentTimeMillis(), offer.key, "").offer)

        // A plays it on: its own progress makes the record A's, and the offer goes.
        a.repo.recordProgress("videoAAAAAA", 610, 1800, isMusic = false, newSession = true)
        val after = a.engine.continueOffer(System.currentTimeMillis(), "", "")
        assertNull(after.offer)

        // Sync off: none, without a look at the library.
        a.engine.stop()
        assertEquals("sync off", a.engine.continueOffer(System.currentTimeMillis(), "", "").reason)
    }

    @Test
    fun `push on playback stop`() = runBlocking {
        val a = Phone("Phone A", timing = fast.copy(stopGapMs = 400))
        a.sync.start()
        await("syncing") { a.sync.state.value.on && !a.sync.state.value.busy }
        a.sync.onAppVisible(false)
        idle(a)
        delay(450) // past the gap since the last sync
        val before = a.deltas()

        // Nothing waits: no request.
        val requests = box.requests
        assertFalse(a.sync.onPlaybackStopped())
        assertEquals(requests, box.requests)

        // Paused in the background: the progress written goes at once (no timer while hidden).
        a.repo.recordProgress("videoAAAAAA", 600, 1800, isMusic = false, newSession = true)
        assertTrue(a.sync.onPlaybackStopped())
        await("pushed") { a.deltas() == before + 1 }
        idle(a)
        delay(50) // the finished sync's job has ended (still within the gap)

        // Again within the gap: it waits for the next occasion.
        a.repo.recordProgress("videoAAAAAA", 620, 1800, isMusic = false, newSession = false)
        assertFalse(a.sync.onPlaybackStopped())
        delay(450)
        assertEquals(before + 1, a.deltas())
        // Past the gap: once more.
        assertTrue(a.sync.onPlaybackStopped())
        await("pushed again") { a.deltas() == before + 2 }
        idle(a)

        // Open: a change goes with the usual debounce, not here.
        a.sync.onAppVisible(true)
        idle(a)
        delay(450)
        a.repo.recordProgress("videoAAAAAA", 640, 1800, isMusic = false, newSession = false)
        assertFalse(a.sync.onPlaybackStopped())
    }

    /**
     * Leaves the app (its push on leaving starts) with a video's progress waiting, and writes a
     * pause during [phone]'s [nth] upload of that sync, reported as a playback stop. Counts the
     * pulls (one per sync) in [pulls]; the answer of the stop is in [stopped].
     */
    private fun pauseDuringLeavingPush(
        phone: Phone,
        nth: Int,
        pulls: java.util.concurrent.atomic.AtomicInteger,
        stopped: java.util.concurrent.atomic.AtomicReference<Boolean?>
    ) = runBlocking {
        var uploads = 0
        phone.beforeRequest = { request ->
            val batches = request.url.encodedPath.endsWith("/batches")
            if (batches && request.method == "GET") pulls.incrementAndGet()
            if (batches && request.method == "POST" && ++uploads == nth) {
                runBlocking { phone.repo.recordProgress("videoAAAAAA", 612, 1800, isMusic = false, newSession = false) }
                stopped.set(phone.sync.onPlaybackStopped())
            }
        }
        phone.repo.recordProgress("videoAAAAAA", 600, 1800, isMusic = false, newSession = true)
        phone.sync.onAppVisible(false)
    }

    @Test
    fun `a pause during a push goes with it, no extra sync`() = runBlocking {
        val a = Phone("Phone A", timing = fast.copy(stopGapMs = 60_000))
        a.sync.start()
        await("syncing") { a.sync.state.value.on && !a.sync.state.value.busy }
        val before = a.deltas()
        val pulls = java.util.concurrent.atomic.AtomicInteger()
        val stopped = java.util.concurrent.atomic.AtomicReference<Boolean?>(null)
        pauseDuringLeavingPush(a, nth = 1, pulls, stopped)
        await("both sent") { a.deltas() == before + 2 }
        idle(a)
        delay(500)
        // Within the gap, while the push ran: noted, and that push read the records again after
        // its first batch, so the pause went with it and nothing more is asked of the post box.
        assertEquals(true, stopped.get())
        assertEquals(before + 2, a.deltas())
        assertEquals(1, pulls.get())
        assertEquals(0, a.engine.status.value.pending)
    }

    @Test
    fun `a pause the running sync missed is sent right after it`() = runBlocking {
        // A snapshot at every sync, after the push: an upload after the push read its last records.
        val a = Phone("Phone A", timing = fast.copy(stopGapMs = 60_000), snapshotEveryMs = 0)
        a.sync.start()
        await("syncing") { a.sync.state.value.on && !a.sync.state.value.busy }
        val pulls = java.util.concurrent.atomic.AtomicInteger()
        val stopped = java.util.concurrent.atomic.AtomicReference<Boolean?>(null)
        pauseDuringLeavingPush(a, nth = 2, pulls, stopped)
        await("sent after it") { pulls.get() == 2 && a.engine.status.value.pending == 0 && !a.sync.state.value.busy }
        delay(500)
        assertEquals(true, stopped.get())
        assertEquals(0, a.engine.status.value.pending)
        // Once more only.
        assertEquals(2, pulls.get())
    }


    @Test
    fun `history cleared on another device reaches the app, also after a sync in the background`() = runBlocking {
        val a = started()
        val b = Phone("Phone B")
        b.sync.onScanned(a.engine.inviteQr()!!)
        await("B joined") { b.sync.state.value.on && !b.sync.state.value.busy }
        a.repo.clearHistory()
        assertTrue(a.engine.syncNow().ok)
        b.sync.syncNow()
        await("told") { b.cleared.size == 1 }
        // The background job syncs while the app is gone: the app is told when it is back.
        b.sync.close()
        delay(5)
        a.repo.clearHistory()
        assertTrue(a.engine.syncNow().ok)
        assertTrue(b.engine.syncNow().ok)
        assertEquals(1, b.cleared.size)
        val later: MutableList<Long> = Collections.synchronizedList(ArrayList())
        SyncController(b.engine, b.scope, b.url, {}, historyCleared = { later += it })
        await("told at start") { later.size == 1 }
        assertTrue(later.single() > b.cleared.single())
    }

    @Test
    fun `status line in plain words`() {
        val now = 1_767_000_000_000L
        assertEquals("Off", syncStatusLine(SyncUiState(), now))
        assertEquals("Joining…", syncStatusLine(SyncUiState(working = "Joining…"), now))
        val on = SyncUiState(on = true, lastSyncedAt = now - 150_000)
        assertEquals("Synced · 2 minutes ago", syncStatusLine(on, now))
        assertEquals("Syncing…", syncStatusLine(on.copy(busy = true), now))
        assertEquals("No connection to the post box. Last synced 2 minutes ago.", syncStatusLine(on.copy(error = "No connection to the post box."), now))
        assertEquals("No connection to the post box.", syncStatusLine(SyncUiState(on = true, error = "No connection to the post box."), now))
        assertEquals("Not synced yet", syncStatusLine(SyncUiState(on = true), now))
    }

    // ---- "This is my first device" without a post box: one set up with a Cloudflare key ----------

    /** A phone whose post box is set up by [make] (CloudflareSetup's run, faked here). */
    private inner class SetUpPhone(val make: (String, (CloudflareSetup.Step) -> Unit) -> CloudflareSetup.Result) {
        val db: StreamShieldDatabase = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java)
            .allowMainThreadQueries().build().also { opened += it }
        val engine = SyncEngine(db, MemorySyncStateStore(), box.client(), System::currentTimeMillis, SecureRandom(), "Phone S",
            SyncEngine.Config(rendezvousPollMs = 20, rendezvousTimeoutMs = 5_000))
        val notes: MutableList<String> = Collections.synchronizedList(ArrayList())
        val saved: MutableList<String> = Collections.synchronizedList(ArrayList())
        val keys: MutableList<String> = Collections.synchronizedList(ArrayList())
        val workingSeen: MutableList<String> = Collections.synchronizedList(ArrayList())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }
        val sync = SyncController(engine, scope, MutableStateFlow(""), {}, { notes += it }, timing = fast,
            makePostBox = { key, progress -> keys += key; make(key, progress) },
            saveServerUrl = { saved += it })
        init {
            scope.launch { sync.state.collect { st -> st.working?.let { w -> if (workingSeen.lastOrNull() != w) workingSeen += w } } }
        }
    }

    private val goodKey = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789_-Kk"

    @Test
    fun `the post box made with a key - its address is kept and sync starts`() = runBlocking {
        val p = SetUpPhone { _, progress ->
            CloudflareSetup.Step.values().forEach { progress(it); Thread.sleep(30) }
            CloudflareSetup.Result(url, "Somebody's Account", reachable = true, newDatabase = true)
        }
        p.sync.setUpPostBox(goodKey)
        await("on") { p.sync.state.value.on && !p.sync.state.value.busy }
        assertEquals(listOf(goodKey), p.keys)
        assertEquals(listOf(url), p.saved)
        assertEquals(url, p.sync.state.value.serverUrl)
        assertTrue(p.notes.toString(), p.notes.contains(SyncController.POST_BOX_READY))
        assertNull(p.sync.state.value.message)
        // The steps showed as they came, then the start.
        assertTrue(p.workingSeen.toString(), p.workingSeen.containsAll(CloudflareSetup.Step.values().map { it.words } + "Starting…"))
        // The space is at the post box: another phone can join it.
        assertEquals(1, synchronized(box) { box.spaces.size })
    }

    @Test
    fun `a refusal from Cloudflare is said, and sync stays off`() = runBlocking {
        val p = SetUpPhone { _, _ ->
            throw CloudflareSetupException(CloudflareSetupException.Reason.CONFIRM_EMAIL, CloudflareSetup.CONFIRM_EMAIL_FIRST)
        }
        p.sync.setUpPostBox(goodKey)
        await("refused") { p.sync.state.value.message == CloudflareSetup.CONFIRM_EMAIL_FIRST && !p.sync.state.value.busy }
        assertFalse(p.sync.state.value.on)
        assertEquals(emptyList<String>(), p.saved)
        assertEquals(listOf(CloudflareSetup.CONFIRM_EMAIL_FIRST), p.notes)
    }

    @Test
    fun `nothing copied, or not a key - said without asking Cloudflare`() = runBlocking {
        val p = SetUpPhone { _, _ -> error("not asked") }
        p.sync.setUpPostBox("")
        await("said") { p.sync.state.value.message == SyncController.NO_KEY_COPIED }
        p.sync.setUpPostBox("some words someone copied")
        await("said") { p.sync.state.value.message == CloudflareSetup.NOT_A_KEY }
        assertEquals(emptyList<String>(), p.keys)
        assertFalse(p.sync.state.value.on)
    }

    @Test
    fun `a post box whose new address does not answer yet - kept, sync not started, said`() = runBlocking {
        val p = SetUpPhone { _, _ -> CloudflareSetup.Result("https://streamshield-sync.ss-abc.workers.dev", "A", reachable = false, newDatabase = true) }
        p.sync.setUpPostBox(goodKey)
        await("said") { p.sync.state.value.message == SyncController.ADDRESS_NOT_READY && !p.sync.state.value.busy }
        assertEquals(listOf("https://streamshield-sync.ss-abc.workers.dev"), p.saved)
        assertFalse(p.sync.state.value.on)
    }

    @Test
    fun `Try again reuses the key after something fixable, and forgets it after success or a refused key`() = runBlocking {
        val answers = ArrayDeque<() -> CloudflareSetup.Result>()
        answers += { throw CloudflareSetupException(CloudflareSetupException.Reason.OPEN_WORKERS_PAGE, CloudflareSetup.OPEN_WORKERS_PAGE_FIRST) }
        answers += { CloudflareSetup.Result(url, "A", reachable = true, newDatabase = false) }
        val p = SetUpPhone { _, _ -> answers.removeFirst()() }
        p.sync.setUpPostBox(goodKey)
        await("stopped") { p.sync.state.value.setupCanRetry && !p.sync.state.value.busy }
        assertTrue(p.sync.state.value.setupOpenWorkersPage)
        p.sync.retryPostBoxSetup()
        await("on") { p.sync.state.value.on && !p.sync.state.value.busy }
        assertEquals(listOf(goodKey, goodKey), p.keys)
        assertFalse(p.sync.state.value.setupCanRetry)
        assertFalse(p.sync.state.value.setupOpenWorkersPage)

        // A refused key is not kept: Try again asks for a new one.
        val q = SetUpPhone { _, _ -> throw CloudflareSetupException(CloudflareSetupException.Reason.KEY_REFUSED, CloudflareSetup.KEY_REFUSED) }
        q.sync.setUpPostBox(goodKey)
        await("refused") { q.sync.state.value.message?.startsWith(CloudflareSetup.KEY_REFUSED) == true && !q.sync.state.value.busy }
        assertFalse(q.sync.state.value.setupCanRetry)
        q.sync.retryPostBoxSetup()
        await("said") { q.sync.state.value.message == SyncController.NO_KEY_TO_RETRY }
        assertEquals(listOf(goodKey), q.keys)
    }
}

package com.example.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.BuiltInPlaylist
import com.example.data.FeedbackType
import com.example.data.LegacyPlaylistKinds
import com.example.data.LibraryRepository
import com.example.data.PlayEventEntity
import com.example.data.PlaylistKind
import com.example.data.PlaylistVideo
import com.example.data.StreamShieldDatabase
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Two or three devices, each with its own library database, syncing through a pretend post box
 * (SPEC 5), until they show the same library.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SyncEngineTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private var clock = 1_767_000_000_000L
    private val box = FakePostBox { clock }
    private val url = "https://sync.test"
    private val opened = ArrayList<StreamShieldDatabase>()

    private val chan1 = "UCaaaaaaaaaaaaaaaaaaaaaa"
    private val chan2 = "UCbbbbbbbbbbbbbbbbbbbbbb"

    /** [onQuery] sees each SQL statement just before it runs, on the thread that runs it. */
    inner class Phone(
        val name: String,
        config: SyncEngine.Config = SyncEngine.Config(rendezvousPollMs = 5, rendezvousTimeoutMs = 5_000),
        onQuery: ((String) -> Unit)? = null
    ) {
        /** How far this device's clock is ahead of the test's (behind if negative). */
        var skew = 0L
        val db: StreamShieldDatabase = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java)
            .allowMainThreadQueries()
            .apply { if (onQuery != null) setQueryCallback({ sql, _ -> onQuery(sql) }, Executor { it.run() }) }
            .build().also { opened += it }
        var online = true
        val store = MemorySyncStateStore()
        val engine = SyncEngine(db, store, box.client { online }, { clock + skew }, SecureRandom(), name, config)
        val repo = LibraryRepository(db.libraryDao(), engine.recorder) { clock + skew }

        suspend fun sync(): SyncResult = engine.syncNow().also { assertTrue("$name: ${it.message}", it.ok) }

        suspend fun watch(videoId: String, position: Int, duration: Int = 600, newSession: Boolean = true) {
            repo.rememberVideo(videoId, "Title $videoId", chan1, "Channel", duration, 0, false)
            repo.recordProgress(videoId, position, duration, false, newSession)
        }

        suspend fun entry(videoId: String) = db.libraryDao().getWatchEntry(videoId)

        suspend fun items(playlistLocalId: Long) = db.syncDao().playlistItems(playlistLocalId).map { it.videoId }

        suspend fun playlistId(name: String): Long? = db.libraryDao().allPlaylists().firstOrNull { it.name == name }?.id

        suspend fun playlistVideos(id: Long): List<PlaylistVideo> =
            db.syncDao().playlistItems(id).map { PlaylistVideo(id, it.videoId, it.position, "", "", "", 0) }

        /** What the person sees (and what For you reads), device-specific ids left out. */
        suspend fun view(): String {
            val lib = db.libraryDao()
            val sync = db.syncDao()
            val lines = ArrayList<String>()
            lib.recentHistory(1000).sortedBy { it.videoId }.forEach {
                lines += "watch ${it.videoId} pos=${it.positionSec} dur=${it.durationSec} frac=${it.watchedFraction} " +
                    "last=${it.lastWatchedAt} plays=${it.playCount} music=${it.isMusic} title=${it.title} channel=${it.channelName}"
            }
            lib.allSubscriptions().sortedBy { it.channelId }.forEach { lines += "sub ${it.channelId} ${it.name} ${it.subscribedAt}" }
            lib.allFeedback().sortedBy { it.type + it.targetId }.forEach { lines += "fb ${it.type} ${it.targetId} ${it.targetType} ${it.at}" }
            lib.allPlaylists().map { p ->
                val id = p.builtIn ?: sync.syncIdFor(p.id) ?: "unsynced"
                val head = if (p.builtIn == null) "${p.name} ${p.kind} ${p.createdAt}" else p.name
                "pl $id $head ${sync.playlistItems(p.id).map { it.videoId }}"
            }.sorted().forEach { lines += it }
            lib.allSearches().sortedBy { it.query }.forEach { lines += "search ${it.query} ${it.lastUsedAt}" }
            db.offlineDao().listenedTotals().sortedBy { it.videoId }.forEach { lines += "heard ${it.videoId} ${it.listenedSec}" }
            return lines.joinToString("\n")
        }
    }

    @After
    fun close() = opened.forEach { it.close() }

    private fun tick(ms: Long = 1_000) {
        clock += ms
    }

    private suspend fun syncAll(vararg phones: Phone) {
        repeat(2) { phones.forEach { if (it.online) it.sync() } }
    }

    private suspend fun assertSameLibrary(vararg phones: Phone) {
        val first = phones[0].view()
        for (p in phones.drop(1)) assertEquals("${phones[0].name} vs ${p.name}", first, p.view())
    }

    private fun spaceOf(p: Phone): String =
        SyncCrypto.deriveKeys((SyncCodec.parseQr(p.engine.inviteQr()!!) as SyncCodec.Qr.Invite).secret).spaceId

    /** A started on its own, the others joined with its invitation. */
    private suspend fun space(vararg names: String): List<Phone> {
        val phones = names.map { Phone(it) }
        assertTrue(phones[0].engine.startNew(url).ok)
        for (p in phones.drop(1)) {
            val joined = p.engine.joinFromInvite(phones[0].engine.inviteQr()!!)
            assertTrue(joined.message, joined.ok)
        }
        return phones
    }

    @Test
    fun `history and resume position travel both ways`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        a.watch("vid00000001", 120)
        a.sync()
        b.sync()
        assertEquals(120, b.entry("vid00000001")!!.positionSec)
        assertEquals("Title vid00000001", b.db.libraryDao().recentHistory(5).single().title)

        // Stop at 5:00 on B, continue at 5:00 on A.
        tick()
        b.watch("vid00000001", 300)
        b.sync()
        a.sync()
        val onA = a.entry("vid00000001")!!
        assertEquals(300, onA.positionSec)
        assertEquals(2, onA.playCount)
        assertEquals(0.5f, onA.watchedFraction, 0.001f)

        // A goes back to 1:00 (newer): the position follows, the furthest point stays.
        tick()
        a.watch("vid00000001", 60, newSession = false)
        syncAll(a, b)
        assertEquals(60, b.entry("vid00000001")!!.positionSec)
        assertEquals(0.5f, b.entry("vid00000001")!!.watchedFraction, 0.001f)
        assertEquals(2, b.entry("vid00000001")!!.playCount)
        assertSameLibrary(a, b)
        assertEquals(0, a.engine.refreshStatus().pending)
    }

    @Test
    fun `subscribe on one device, unsubscribe later on another`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        a.repo.subscribe(chan1, "Channel one")
        syncAll(a, b)
        assertTrue(b.repo.isSubscribed(chan1))
        tick()
        b.repo.unsubscribe(chan1)
        syncAll(b, a)
        assertFalse(a.repo.isSubscribed(chan1))
        tick()
        a.repo.subscribe(chan1, "Channel one")
        syncAll(a, b)
        assertTrue(b.repo.isSubscribed(chan1))
        assertSameLibrary(a, b)
    }

    @Test
    fun `feedback is given and taken back across devices`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        a.repo.setFeedback("vid00000001", FeedbackType.NOT_INTERESTED, true)
        a.repo.setFeedback(chan2, FeedbackType.HIDE_CHANNEL, true)
        a.repo.setFeedback("vid00000002", FeedbackType.DISLIKED, true)
        syncAll(a, b)
        assertEquals(3, b.repo.allFeedback().size)
        assertEquals("CHANNEL", b.repo.allFeedback().first { it.type == "HIDE_CHANNEL" }.targetType)
        tick()
        b.repo.setFeedback("vid00000001", FeedbackType.NOT_INTERESTED, false)
        syncAll(b, a)
        assertEquals(setOf("HIDE_CHANNEL", "DISLIKED"), a.repo.allFeedback().map { it.type }.toSet())
        assertSameLibrary(a, b)
    }

    @Test
    fun `old music playlists go back to YouTube everywhere`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        // As builds up to 51 stored it: a playlist made from a music video got kind MUSIC.
        val onA = a.repo.createPlaylist("Made from a music video", PlaylistKind.MUSIC)
        a.repo.addToPlaylist(onA, "vid00000001", PlaylistKind.MUSIC)
        syncAll(a, b)
        val onB = b.playlistId("Made from a music video")!!
        assertEquals("MUSIC", b.db.libraryDao().getPlaylist(onB)!!.kind)

        tick()
        assertEquals(1, LegacyPlaylistKinds.runOnce(context, a.repo, madeBefore = clock))
        assertEquals(1, a.db.syncDao().dirtyCount())
        syncAll(a, b)
        assertEquals("VIDEO", b.db.libraryDao().getPlaylist(onB)!!.kind)
        assertEquals(listOf("vid00000001"), b.items(onB))
        assertSameLibrary(a, b)
    }

    @Test
    fun `playlists are created, renamed, filled, reordered and deleted`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        val onA = a.repo.createPlaylist("Road trip", PlaylistKind.MUSIC)
        for (v in listOf("vid00000001", "vid00000002", "vid00000003")) {
            a.repo.rememberVideo(v, "Song $v", chan1, "Band", 200, 0, true)
            a.repo.addToPlaylist(onA, v, PlaylistKind.MUSIC)
        }
        syncAll(a, b)
        val onB = b.playlistId("Road trip")!!
        assertEquals("MUSIC", b.db.libraryDao().getPlaylist(onB)!!.kind)
        assertEquals(listOf("vid00000001", "vid00000002", "vid00000003"), b.items(onB))
        assertEquals("Song vid00000002", b.db.libraryDao().getVideo("vid00000002")!!.title)

        tick()
        b.repo.renamePlaylist(onB, "Road trip 2026")
        b.repo.moveInPlaylist(b.playlistVideos(onB), 2, -1) // 3 above 2
        syncAll(b, a)
        assertEquals("Road trip 2026", a.db.libraryDao().getPlaylist(onA)!!.name)
        assertEquals(listOf("vid00000001", "vid00000003", "vid00000002"), a.items(onA))

        tick()
        a.repo.addToPlaylist(onA, "vid00000004", PlaylistKind.MUSIC)
        b.repo.removeFromPlaylist(onB, "vid00000001")
        syncAll(a, b)
        assertEquals(listOf("vid00000003", "vid00000002", "vid00000004"), a.items(onA))
        assertEquals(a.items(onA), b.items(onB))
        assertSameLibrary(a, b)

        tick()
        a.repo.deletePlaylist(onA)
        syncAll(a, b)
        assertNull(b.playlistId("Road trip 2026"))
        assertSameLibrary(a, b)
    }

    @Test
    fun `watch later and liked videos follow`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        a.repo.toggleBuiltIn(BuiltInPlaylist.WATCH_LATER, "vid00000001", currentlyIn = false)
        a.repo.toggleBuiltIn(BuiltInPlaylist.LIKED, "vid00000002", currentlyIn = false)
        syncAll(a, b)
        val later = b.repo.builtInPlaylistId(BuiltInPlaylist.WATCH_LATER)
        val liked = b.repo.builtInPlaylistId(BuiltInPlaylist.LIKED)
        assertEquals(listOf("vid00000001"), b.items(later))
        assertEquals(listOf("vid00000002"), b.items(liked))
        tick()
        b.repo.toggleBuiltIn(BuiltInPlaylist.WATCH_LATER, "vid00000001", currentlyIn = true)
        syncAll(b, a)
        assertEquals(emptyList<String>(), a.items(a.repo.builtInPlaylistId(BuiltInPlaylist.WATCH_LATER)))
        assertSameLibrary(a, b)
    }

    @Test
    fun `clearing history clears it everywhere, later watches stay`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        a.watch("vid00000001", 10)
        b.watch("vid00000002", 20)
        syncAll(a, b)
        // B watches something without a connection, before A clears.
        b.online = false
        tick()
        b.watch("vid00000003", 30)
        tick()
        a.repo.clearHistory()
        a.sync()
        b.online = true
        syncAll(b, a)
        assertTrue(b.db.libraryDao().recentHistory(10).isEmpty())
        assertTrue(a.db.libraryDao().recentHistory(10).isEmpty())
        // A watch after the clear stays, even from a device whose clock is behind.
        clock -= 500
        b.watch("vid00000004", 40)
        syncAll(b, a)
        assertEquals(listOf("vid00000004"), a.db.libraryDao().recentHistory(10).map { it.videoId })
        assertSameLibrary(a, b)
    }

    @Test
    fun `an offline device keeps its changes and catches up`() = runBlocking {
        val (a, b, c) = space("Phone A", "Laptop B", "Tablet C")
        c.online = false
        c.repo.subscribe(chan2, "Channel two")
        c.watch("vid00000009", 90)
        val failed = c.engine.syncNow()
        assertFalse(failed.ok)
        assertEquals("No connection to the post box.", failed.message)
        val status = c.engine.status.value
        assertEquals("No connection to the post box.", status.lastError)
        assertTrue(status.pending >= 2)
        tick()
        a.repo.subscribe(chan1, "Channel one")
        b.watch("vid00000001", 100)
        syncAll(a, b)
        c.online = true
        syncAll(c, a, b)
        assertSameLibrary(a, b, c)
        assertTrue(a.repo.isSubscribed(chan2))
        assertNull(c.engine.status.value.lastError)
        assertTrue(c.engine.status.value.lastSuccessAt > 0)
    }

    @Test
    fun `a device with its own library joins with an invitation, nothing is lost`() = runBlocking {
        val a = Phone("Phone A")
        val b = Phone("Laptop B")
        a.watch("vid00000001", 100)
        a.repo.subscribe(chan1, "Channel one")
        a.repo.createPlaylist("Mine", PlaylistKind.VIDEO)
        a.repo.recordSearch("lofi")
        tick()
        b.watch("vid00000001", 200)
        b.watch("vid00000002", 50)
        b.repo.subscribe(chan2, "Channel two")
        val theirs = b.repo.createPlaylist("Theirs", PlaylistKind.VIDEO)
        b.repo.addToPlaylist(theirs, "vid00000002", PlaylistKind.VIDEO)
        b.repo.toggleBuiltIn(BuiltInPlaylist.LIKED, "vid00000002", currentlyIn = false)

        assertTrue(a.engine.startNew(url).ok)
        assertTrue(b.engine.joinFromInvite(a.engine.inviteQr()!!).ok)
        syncAll(a, b)
        assertSameLibrary(a, b)
        val shared = a.entry("vid00000001")!!
        assertEquals(2, shared.playCount)
        assertEquals(200, shared.positionSec) // B's is the newer watching
        assertNotNull(a.playlistId("Theirs"))
        assertNotNull(b.playlistId("Mine"))
        assertTrue(a.repo.isSubscribed(chan2) && b.repo.isSubscribed(chan1))
        assertEquals(listOf("vid00000002"), a.items(a.repo.builtInPlaylistId(BuiltInPlaylist.LIKED)))
        // Joining again with the same code only syncs; another library is refused.
        assertTrue(b.engine.joinFromInvite(a.engine.inviteQr()!!).ok)
        val other = Phone("Other")
        assertTrue(other.engine.startNew(url).ok)
        assertFalse(b.engine.joinFromInvite(other.engine.inviteQr()!!).ok)
    }

    @Test
    fun `a new device joins by showing a code that a phone scans`() = runBlocking {
        val (a) = space("Phone A")
        a.watch("vid00000001", 100)
        a.sync()
        val laptop = Phone("Laptop")
        laptop.repo.subscribe(chan2, "Channel two")
        val code = laptop.engine.makeJoinCode(url)
        assertTrue(SyncCodec.parseQr(code.qr) is SyncCodec.Qr.Join)
        val waiting = async { laptop.engine.awaitRendezvous(code) }
        delay(30)
        val sent = a.engine.sendToJoiner(code.qr)
        assertTrue(sent.message, sent.ok)
        val received = waiting.await()
        assertTrue(received.message, received.ok)
        // Both show the same check code (SPEC 6); the laptop joins only once its user says so.
        val check = sent.checkCode!!
        assertTrue(check, Regex("\\d{3} \\d{3}").matches(check))
        assertEquals(check, received.checkCode)
        assertEquals("Check that the computer shows $check.", sent.message)
        assertEquals("Check that Phone A shows $check.", received.message)
        assertEquals("JoinOffer(from=Phone A)", received.offer.toString())
        assertFalse(laptop.engine.isOn)
        val joined = laptop.engine.confirmJoin(received.offer!!)
        assertTrue(joined.message, joined.ok)
        assertEquals("Joined Phone A. Your library is syncing.", joined.message)
        assertTrue(laptop.engine.isOn)
        syncAll(laptop, a)
        assertSameLibrary(a, laptop)
        assertEquals(setOf("Phone A", "Laptop"), a.engine.devices().map { it.name }.toSet())
        // A code takes one answer; an invitation is not a join code.
        val another = Phone("Tablet").engine.makeJoinCode(url)
        assertTrue(a.engine.sendToJoiner(another.qr).ok)
        assertEquals("This code was already used. Make a new one on the computer.", a.engine.sendToJoiner(another.qr).message)
        assertFalse(a.engine.sendToJoiner(a.engine.inviteQr()!!).ok)
    }

    @Test
    fun `a code naming a post box this phone cannot reach says which one and changes nothing`() = runBlocking {
        val (a) = space("Phone A")
        a.repo.subscribe(chan1, "Channel one")
        a.sync()
        // An invitation whose post box this phone cannot reach: not joined, nothing marked.
        val b = Phone("Phone B")
        b.repo.subscribe(chan2, "Channel two")
        b.online = false
        val failed = b.engine.joinFromInvite(a.engine.inviteQr()!!)
        assertFalse(failed.ok)
        assertEquals("Could not reach the post box at https://sync.test. Check that this phone can open it, then try again.", failed.message)
        assertFalse(b.engine.isOn)
        assertEquals(0, b.db.syncDao().dirtyCount())
        assertNull(b.engine.status.value.lastError)
        // Reachable again: the same invitation joins.
        b.online = true
        assertTrue(b.engine.joinFromInvite(a.engine.inviteQr()!!).ok)
        syncAll(a, b)
        assertSameLibrary(a, b)

        // A computer's join code naming its own post box, which this phone cannot reach: the
        // phone's own sync status stays as it is, and the code can be answered again.
        val laptop = Phone("Laptop")
        val code = laptop.engine.makeJoinCode("https://laptop.test/")
        a.online = false
        val unsent = a.engine.sendToJoiner(code.qr)
        assertFalse(unsent.ok)
        assertEquals("Could not reach the post box at https://laptop.test. Check that this phone can open it, then try again.", unsent.message)
        assertNull(a.engine.status.value.lastError)
        a.online = true
        assertTrue(a.engine.sendToJoiner(code.qr).ok)
    }

    @Test
    fun `a post box that never answers a code ends within the call limit`() = runBlocking {
        // Accepts the connection and never answers, as an address that only another network
        // reaches can do; the phone's own timeouts (15 s connect, 30 s read) would wait longer.
        java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1")).use { silent ->
            val held = ArrayList<java.net.Socket>()
            val acceptor = thread(isDaemon = true) {
                try {
                    while (true) {
                        val socket = silent.accept()
                        synchronized(held) { held += socket }
                    }
                } catch (_: java.io.IOException) {
                }
            }
            val db = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java).allowMainThreadQueries().build().also { opened += it }
            val http = okhttp3.OkHttpClient.Builder()
                .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
                .build()
            val engine = SyncEngine(db, MemorySyncStateStore(), http, { clock }, SecureRandom(), "Phone", SyncEngine.Config(codeCallTimeoutMs = 500))
            val address = "http://127.0.0.1:${silent.localPort}"
            val started = System.currentTimeMillis()
            val failed = engine.joinFromInvite(SyncCodec.inviteQr(address, ByteArray(32) { 3 }))
            val tookMs = System.currentTimeMillis() - started
            assertFalse(failed.ok)
            assertEquals("Could not reach the post box at $address. Check that this phone can open it, then try again.", failed.message)
            assertTrue("took $tookMs ms", tookMs < 5_000)
            assertFalse(engine.isOn)
            // A client with a shorter whole-call limit of its own keeps it for a code's post box.
            val strict = SyncEngine(
                db, MemorySyncStateStore(), http.newBuilder().callTimeout(500, java.util.concurrent.TimeUnit.MILLISECONDS).build(),
                { clock }, SecureRandom(), "Phone", SyncEngine.Config(codeCallTimeoutMs = 60_000)
            )
            val strictStarted = System.currentTimeMillis()
            assertFalse(strict.joinFromInvite(SyncCodec.inviteQr(address, ByteArray(32) { 4 })).ok)
            val strictMs = System.currentTimeMillis() - strictStarted
            assertTrue("took $strictMs ms", strictMs < 5_000)
            synchronized(held) { held.forEach { it.close() } }
            silent.close()
            acceptor.join(2_000)
        }
    }

    @Test
    fun `someone who answers a join code first gives the computer another check code`() = runBlocking {
        val (a) = space("Phone A")
        a.repo.subscribe(chan1, "Channel one")
        a.sync()
        val (other) = space("Someone else")
        val laptop = Phone("Laptop")
        val code = laptop.engine.makeJoinCode(url)
        // Someone who saw the code answers before the owner's phone, and the laptop takes it.
        val theirs = other.engine.sendToJoiner(code.qr)
        assertTrue(theirs.ok)
        val received = laptop.engine.awaitRendezvous(code)
        assertTrue(received.ok)
        assertEquals(theirs.checkCode, received.checkCode)
        // The owner's phone answers too: its code is not the one the laptop shows, so the owner
        // says No there, and the laptop forgets the offer. Nothing joined meanwhile.
        val mine = a.engine.sendToJoiner(code.qr)
        assertTrue(mine.ok)
        assertNotEquals(mine.checkCode, received.checkCode)
        assertFalse(laptop.engine.isOn)
        assertNull(laptop.engine.inviteQr())
    }

    @Test
    fun `a join code that nobody scans expires`() = runBlocking {
        val laptop = Phone("Laptop", SyncEngine.Config(rendezvousPollMs = 1, rendezvousTimeoutMs = 20))
        val result = laptop.engine.awaitRendezvous(laptop.engine.makeJoinCode(url))
        assertFalse(result.ok)
        assertFalse(laptop.engine.isOn)
    }

    @Test
    fun `a device behind the oldest delta starts from the snapshot`() = runBlocking {
        val small = SyncEngine.Config(snapshotPartBytes = 1_500)
        val a = Phone("Phone A", small)
        val b = Phone("Laptop B")
        val c = Phone("Tablet C")
        assertTrue(a.engine.startNew(url).ok)
        assertTrue(b.engine.joinFromInvite(a.engine.inviteQr()!!).ok)
        assertTrue(c.engine.joinFromInvite(a.engine.inviteQr()!!).ok)
        c.online = false
        c.repo.subscribe(chan2, "Offline subscription")
        for (i in 1..8) {
            tick()
            a.watch("vid0000000$i", i * 10)
            a.repo.recordSearch("search $i")
            a.sync()
            b.sync()
        }
        b.repo.unsubscribe(chan2) // a tombstone for something C has not seen yet
        b.sync()
        a.sync()
        val space = spaceOf(a)
        val before = box.deltas(space).size
        assertTrue(a.engine.snapshotNow().ok)
        val parts = box.spaces.getValue(space).batches.filter { it.kind == "snapshot" }
        assertTrue("several parts, at most 4: ${parts.size}", parts.size in 2..4)
        val base = parts.first().base
        assertTrue(box.deltas(space).none { it.id <= base })
        assertTrue(box.deltas(space).size < before)

        c.online = true
        syncAll(c, a, b)
        assertSameLibrary(a, b, c)
        assertEquals(8, c.db.libraryDao().recentHistory(20).size)
    }

    @Test
    fun `a snapshot is made by itself after enough batches`() = runBlocking {
        val a = Phone("Phone A", SyncEngine.Config(snapshotAfterDeltas = 3))
        assertTrue(a.engine.startNew(url).ok)
        val b = Phone("Laptop B")
        assertTrue(b.engine.joinFromInvite(a.engine.inviteQr()!!).ok)
        for (i in 1..4) {
            tick()
            b.watch("vid0000000$i", i)
            b.sync()
            a.sync()
        }
        val space = spaceOf(a)
        assertNotNull(box.spaces.getValue(space).snapshotGroup)
        val c = Phone("Tablet C")
        assertTrue(c.engine.joinFromInvite(a.engine.inviteQr()!!).ok)
        syncAll(c, a, b)
        assertSameLibrary(a, b, c)
    }

    @Test
    fun `snapshot parts are filled as far as they go`() = runBlocking {
        // Parts start at 6 MB of JSON; one that seals over the limit is cut by its measured size.
        val limit = 2_000
        val a = Phone("Phone A", SyncEngine.Config(maxBlobChars = limit))
        assertTrue(a.engine.startNew(url).ok)
        val random = SecureRandom()
        for (i in 1..40) {
            // Titles that gzip cannot shrink much, so the library needs a few parts.
            val id = "vid000000${i.toString().padStart(2, '0')}"
            a.repo.rememberVideo(id, SyncBase64.encodeUrl(ByteArray(36).also { random.nextBytes(it) }), chan1, "Channel", 600, 0, false)
            a.repo.recordProgress(id, i, 600, false, true)
        }
        a.sync()
        assertTrue(a.engine.snapshotNow().ok)
        val parts = box.spaces.getValue(spaceOf(a)).batches.filter { it.kind == "snapshot" }.sortedBy { it.part }
        val sizes = parts.map { it.blob.length }
        assertTrue("parts $sizes", parts.size in 2..4)
        assertTrue("parts $sizes", sizes.all { it <= limit })
        assertTrue("all but the last well filled: $sizes", sizes.dropLast(1).all { it > limit * 6 / 10 })
        val b = Phone("Laptop B")
        assertTrue(b.engine.joinFromInvite(a.engine.inviteQr()!!).ok)
        assertEquals(40, b.db.libraryDao().recentHistory(50).size)
        assertSameLibrary(a, b)
    }

    @Test
    fun `a library too big for four snapshot parts sends none and still syncs`() = runBlocking {
        // One record per part: more than four parts.
        val a = Phone("Phone A", SyncEngine.Config(snapshotPartBytes = 100, snapshotEveryMs = 5_000))
        assertTrue(a.engine.startNew(url).ok)
        for (i in 1..6) a.watch("vid0000000$i", i * 10)
        tick(6_000) // a snapshot is due
        val result = a.sync()
        assertEquals("Synced.", result.message)
        val space = spaceOf(a)
        assertTrue(box.spaces.getValue(space).batches.none { it.kind == "snapshot" })
        val noted = a.engine.status.value.snapshotTooLargeAt
        assertEquals(clock, noted)
        // Tried again at the next occasion (7 days here 5 s), not at every sync.
        tick()
        a.watch("vid00000007", 70)
        a.sync()
        assertEquals(noted, a.engine.status.value.snapshotTooLargeAt)
        assertEquals(SyncEngine.SNAPSHOT_TOO_LARGE, a.engine.snapshotNow().message)
        assertTrue(box.spaces.getValue(space).batches.none { it.kind == "snapshot" })
        // Changes still travel.
        val b = Phone("Laptop B")
        assertTrue(b.engine.joinFromInvite(a.engine.inviteQr()!!).ok)
        assertEquals(7, b.db.libraryDao().recentHistory(20).size)
        assertTrue(a.engine.status.value.lastError == null)
    }

    /** Posts a batch as some other device of [owner]'s space (an older or newer app, say). */
    private fun postAs(owner: Phone, device: String, json: ByteArray) {
        val keys = SyncCrypto.deriveKeys((SyncCodec.parseQr(owner.engine.inviteQr()!!) as SyncCodec.Qr.Invite).secret)
        SyncClient(url, box.client()).postDelta(SyncClient.Auth(keys.spaceId, keys.authToken, device), SyncCodec.sealBatch(keys, device, "delta", json))
    }

    /** Posts a one-part snapshot as some other device of [owner]'s space, with `base` = [baseAt] or the newest batch id. */
    private fun postSnapshotAs(owner: Phone, device: String, json: ByteArray, baseAt: Long? = null): Long {
        val keys = SyncCrypto.deriveKeys((SyncCodec.parseQr(owner.engine.inviteQr()!!) as SyncCodec.Qr.Invite).secret)
        val base = baseAt ?: box.spaces.getValue(keys.spaceId).batches.maxOf { it.id }
        SyncClient(url, box.client()).postSnapshotPart(
            SyncClient.Auth(keys.spaceId, keys.authToken, device), SyncCodec.sealBatch(keys, device, "snapshot", json), "newerGroup", 0, 1, base
        )
        return base
    }

    private val newerBatch = """{"v":2,"device":"newerLaptop","name":"New laptop","at":1,"records":[]}""".toByteArray()

    @Test
    fun `no snapshot while batches from a newer app wait unread`() = runBlocking {
        val a = Phone("Phone A")
        val b = Phone("Laptop B", SyncEngine.Config(snapshotAfterDeltas = 1))
        assertTrue(a.engine.startNew(url).ok)
        assertTrue(b.engine.joinFromInvite(a.engine.inviteQr()!!).ok)
        val space = spaceOf(a)
        val groupBefore = box.spaces.getValue(space).snapshotGroup
        postAs(a, "newerLaptop", newerBatch)
        tick()
        a.repo.subscribe(chan1, "Channel one")
        a.sync()
        val result = b.sync() // a snapshot is due (1 batch), but B skipped one it could not read
        assertTrue(result.message.contains("newer version"))
        assertTrue(b.repo.isSubscribed(chan1))
        assertEquals(groupBefore, box.spaces.getValue(space).snapshotGroup)
        assertTrue("the newer batch is kept", box.deltas(space).any { it.device == "newerLaptop" })
        assertEquals("Update StreamShield first: a newer version is syncing.", b.engine.snapshotNow().message)
        assertEquals(groupBefore, box.spaces.getValue(space).snapshotGroup)
        // B still sends its own changes.
        tick()
        b.repo.subscribe(chan2, "Channel two")
        b.sync()
        a.sync()
        assertTrue(a.repo.isSubscribed(chan2))
        assertTrue(box.deltas(space).any { it.device == "newerLaptop" })
    }

    @Test
    fun `a snapshot from a newer app is not applied, and read again after an update`() = runBlocking {
        val (a) = space("Phone A")
        a.repo.subscribe(chan1, "Channel one")
        a.sync()
        val base = postSnapshotAs(a, "newerLaptop", """{"v":2,"device":"newerLaptop","name":"New laptop","at":1,"records":[{"t":"sub","k":"UCzzzzzzzzzzzzzzzzzzzzzz","u":1,"d":"newerLaptop","name":"Z","at":1}]}""".toByteArray())
        tick()
        a.repo.subscribe(chan2, "Channel two")
        a.sync()
        // A new device starts from the snapshot: it cannot read it, so it applies nothing from
        // it, goes on after its base, and remembers to read again from just after cursor 0.
        val c = Phone("Tablet C")
        assertTrue(c.engine.joinFromInvite(a.engine.inviteQr()!!).ok)
        assertTrue(c.engine.status.value.newerVersionSeen)
        assertFalse(c.repo.isSubscribed("UCzzzzzzzzzzzzzzzzzzzzzz"))
        assertFalse(c.repo.isSubscribed(chan1)) // only in deltas the snapshot replaced
        assertTrue(c.repo.isSubscribed(chan2)) // after the snapshot's base
        assertEquals(1L, c.store.getLong("newer_batch_id"))
        assertTrue(c.store.getLong("cursor") > base)
        // An update (an app that understands more than the one that skipped) goes back and reads
        // it again; this app still cannot, so it is noted again, from the same place.
        c.store.putLong("newer_skipped_by", 0L)
        c.sync()
        assertEquals(1L, c.store.getLong("newer_batch_id"))
        assertEquals(1L, c.store.getLong("newer_skipped_by"))
        assertTrue(c.repo.isSubscribed(chan2))
    }

    @Test
    fun `duplicate and out of order batches end the same`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        val onA = a.repo.createPlaylist("List", PlaylistKind.VIDEO)
        syncAll(a, b)
        val onB = b.playlistId("List")!!
        // B renames while it cannot send; A renames later and sends first.
        b.online = false
        tick()
        b.repo.renamePlaylist(onB, "B's name")
        b.watch("vid00000001", 100)
        tick()
        a.repo.renamePlaylist(onA, "A's name")
        a.watch("vid00000001", 200)
        a.sync()
        // Older versions from a third device arrive after A's newer ones (a higher batch id).
        val syncId = a.db.syncDao().syncIdFor(onA)!!
        val older = listOf(
            SyncRecord("pl", syncId, clock - 1500, "ghost", false, mapOf("name" to "Old name", "kind" to "VIDEO", "at" to 1L)),
            SyncRecord(
                "watch", "vid00000001", clock - 1500, "ghost", false,
                mapOf("p" to 50L, "n" to 600L, "f" to 0.9, "f0" to 1L, "l" to clock - 1500, "m" to false, "plays" to mapOf("ghost" to 3L), "ti" to "", "ci" to "", "cn" to "")
            )
        )
        postAs(a, "ghost", SyncCodec.encodeBatch("ghost", "Old tablet", clock, older))
        b.online = true
        syncAll(b, a)
        assertEquals("A's name", a.db.libraryDao().getPlaylist(onA)!!.name)
        assertEquals("A's name", b.db.libraryDao().getPlaylist(onB)!!.name)
        val watch = b.entry("vid00000001")!!
        assertEquals(200, watch.positionSec) // A's is the newest watching
        assertEquals(5, watch.playCount) // A 1, B 1, the tablet 3
        assertEquals(0.9f, watch.watchedFraction, 0.001f) // the tablet got furthest
        assertEquals(1L, watch.firstWatchedAt)
        assertSameLibrary(a, b)

        // The same batch stored twice is applied twice without harm.
        val space = spaceOf(a)
        box.duplicate(space, box.deltas(space).last().id)
        tick()
        a.repo.subscribe(chan1, "Channel one")
        a.sync()
        box.duplicate(space, box.deltas(space).last().id)
        syncAll(b, a)
        assertSameLibrary(a, b)
        assertEquals(5, a.entry("vid00000001")!!.playCount)
    }

    @Test
    fun `a damaged batch is skipped and counted`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        a.repo.subscribe(chan1, "Channel one")
        a.sync()
        val space = spaceOf(a)
        box.damage(space, box.deltas(space).last().id)
        tick()
        a.repo.subscribe(chan2, "Channel two")
        a.sync()
        b.sync()
        assertFalse(b.repo.isSubscribed(chan1))
        assertTrue(b.repo.isSubscribed(chan2))
        assertEquals(1L, b.engine.status.value.skippedBatches)
        b.sync()
        assertEquals(1L, b.engine.status.value.skippedBatches)
    }

    @Test
    fun `a batch from a newer app is skipped and noted`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        postAs(a, "newerLaptop", """{"v":2,"device":"newerLaptop","name":"New laptop","at":1,"records":[]}""".toByteArray())
        tick()
        a.repo.subscribe(chan1, "Channel one")
        a.sync()
        val result = b.sync()
        assertTrue(result.message.contains("newer version"))
        assertTrue(b.engine.status.value.newerVersionSeen)
        assertTrue(b.repo.isSubscribed(chan1))
    }

    @Test
    fun `other devices' listening counts for For you`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        a.db.offlineDao().insertPlay(PlayEventEntity(videoId = "vid00000001", startedAt = clock, listenedSec = 100, durationSec = 600, completed = false, isMusic = false))
        a.watch("vid00000001", 100)
        syncAll(a, b)
        assertEquals(100, b.db.offlineDao().listenedTotals().single().listenedSec)
        tick()
        b.db.offlineDao().insertPlay(PlayEventEntity(videoId = "vid00000001", startedAt = clock, listenedSec = 50, durationSec = 600, completed = false, isMusic = false))
        b.watch("vid00000001", 150)
        syncAll(b, a)
        assertEquals(150, a.db.offlineDao().listenedTotals().single().listenedSec)
        assertSameLibrary(a, b)
    }

    @Test
    fun `stopping keeps the library and records nothing more`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        a.repo.subscribe(chan1, "Channel one")
        syncAll(a, b)
        assertTrue(b.engine.stop().ok)
        assertFalse(b.engine.isOn)
        assertNull(b.engine.inviteQr())
        assertTrue(b.repo.isSubscribed(chan1))
        b.repo.subscribe(chan2, "Channel two")
        assertEquals(0, b.db.syncDao().dirtyCount())
        assertFalse(b.engine.syncNow().ok)
        // Joining again later sends what changed meanwhile.
        assertTrue(b.engine.joinFromInvite(a.engine.inviteQr()!!).ok)
        a.sync()
        assertTrue(a.repo.isSubscribed(chan2))
        assertSameLibrary(a, b)
    }

    @Test
    fun `failures are reported in plain words`() = runBlocking {
        val a = Phone("Phone A")
        a.online = false
        val offline = a.engine.startNew(url)
        assertFalse(offline.ok)
        assertEquals("No connection to the post box.", offline.message)
        assertFalse(a.engine.isOn)
        a.online = true
        assertEquals("That post box address is not valid.", a.engine.startNew("not a url").message)
        // Android refuses plain http (only test builds reach a post box on the PC that way).
        assertEquals("The post box address must start with https://", a.engine.startNew("http://sync.example.dev").message)
        val httpInvite = SyncCodec.inviteQr("http://sync.example.dev", ByteArray(32) { it.toByte() })
        assertEquals("The post box address must start with https://", a.engine.joinFromInvite(httpInvite).message)
        assertFalse(a.engine.isOn)
        assertTrue(a.engine.startNew(url).ok)
        assertFalse(a.engine.startNew(url).ok) // already on
        val httpJoin = SyncCodec.joinQr("http://sync.example.dev", "cmVuZGV6dm91cy1pZC0x", SyncCrypto.encodePublic(SyncCrypto.newKeyPair().public))
        assertEquals("The post box address must start with https://", a.engine.sendToJoiner(httpJoin).message)
        // The post box has the space under another token: the device is told how to recover.
        val space = spaceOf(a)
        box.spaces[space] = FakePostBox.Space("0".repeat(64))
        val refused = a.engine.syncNow()
        assertFalse(refused.ok)
        assertEquals("The post box did not accept this device. Stop syncing, then join again.", refused.message)
        assertEquals(refused.message, a.engine.status.value.lastError)
        assertFalse(a.engine.joinFromInvite("ss-sync:1:invite:nonsense").ok)
    }

    @Test
    fun `test builds reach a post box on the PC over plain http`() = runBlocking {
        // Unit tests run the debug build: a test build, as one made with -PwebviewDebug=true.
        assertTrue(SyncCodec.LOCAL_HTTP_ALLOWED)
        for (pc in listOf("http://localhost:8787", "http://10.0.2.2:8787")) {
            val a = Phone("Phone A")
            val b = Phone("Phone B")
            val started = a.engine.startNew(pc)
            assertTrue("$pc: ${started.message}", started.ok)
            val joined = b.engine.joinFromInvite(a.engine.inviteQr()!!)
            assertTrue("$pc: ${joined.message}", joined.ok)
            a.repo.subscribe(chan1, "Chan")
            a.sync()
            b.sync()
            assertTrue(pc, b.repo.isSubscribed(chan1))
        }
    }

    @Test
    fun `a library the post box lost is made again and every device carries on`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        a.watch("vid00000001", 100)
        b.repo.subscribe(chan1, "Channel one")
        syncAll(a, b)
        val space = spaceOf(a)
        // Unused for 180 days, or lost: the post box answers 404 no_space.
        box.spaces.remove(space)
        tick()
        a.repo.subscribe(chan2, "Channel two")
        val result = a.sync()
        assertNull(result.message, a.engine.status.value.lastError)
        assertTrue(box.spaces.containsKey(space))
        // A sent its whole library again (B's subscription included, which A had).
        val resent = box.deltas(space)
        assertTrue(resent.isNotEmpty())
        // B's cursor is below the new ids (never reused), so it picks them up as usual.
        b.sync()
        assertTrue(b.repo.isSubscribed(chan2))
        // A device that joins now finds everything in the new space.
        val c = Phone("Tablet C")
        assertTrue(c.engine.joinFromInvite(a.engine.inviteQr()!!).ok)
        assertTrue(c.repo.isSubscribed(chan1))
        assertEquals(listOf("vid00000001"), c.db.libraryDao().recentHistory(10).map { it.videoId })
        syncAll(a, b, c)
        assertSameLibrary(a, b, c)
    }

    /** Every record in the deltas of [owner]'s space, opened with its key. */
    private fun recordsOnBox(owner: Phone): List<SyncRecord> {
        val keys = SyncCrypto.deriveKeys((SyncCodec.parseQr(owner.engine.inviteQr()!!) as SyncCodec.Qr.Invite).secret)
        return box.deltas(keys.spaceId).flatMap { SyncCodec.openBatch(keys, it.device, it.kind, it.blob).records }
    }

    /** The records [sender] put in [owner]'s space in deltas stored after batch [after]. */
    private fun sentSince(owner: Phone, sender: Phone, after: Long): List<SyncRecord> {
        val keys = SyncCrypto.deriveKeys((SyncCodec.parseQr(owner.engine.inviteQr()!!) as SyncCodec.Qr.Invite).secret)
        return box.deltas(keys.spaceId).filter { it.id > after && it.device == sender.engine.deviceId }
            .flatMap { SyncCodec.openBatch(keys, it.device, it.kind, it.blob).records }
    }

    private suspend fun play(p: Phone, videoId: String, sec: Int) {
        p.db.offlineDao().insertPlay(PlayEventEntity(videoId = videoId, startedAt = clock, listenedSec = sec, durationSec = 600, completed = false, isMusic = false))
    }

    @Test
    fun `a space full of deltas is compacted by a snapshot, and the push goes on`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        for (i in 1..6) {
            tick()
            a.watch("vid0000000$i", i * 10)
            a.sync()
            b.sync()
        }
        val space = spaceOf(a)
        // Full: what is stored now, and not a character more.
        box.spaceLimit = box.spaces.getValue(space).batches.sumOf { it.blob.length.toLong() }
        tick()
        a.repo.subscribe(chan1, "Channel one")
        val result = a.engine.syncNow()
        assertTrue(result.message, result.ok)
        val snapshot = box.spaces.getValue(space).batches.filter { it.kind == "snapshot" }
        assertTrue(snapshot.isNotEmpty())
        assertTrue(box.deltas(space).all { it.id > snapshot.first().base })
        assertEquals(0, a.engine.refreshStatus().pending)
        b.sync()
        assertTrue(b.repo.isSubscribed(chan1))
        assertSameLibrary(a, b)
    }

    @Test
    fun `a full space is not compacted while batches from a newer app wait unread`() = runBlocking {
        val (a) = space("Phone A")
        postAs(a, "newerLaptop", newerBatch)
        a.sync()
        val space = spaceOf(a)
        box.spaceLimit = box.spaces.getValue(space).batches.sumOf { it.blob.length.toLong() }
        tick()
        a.repo.subscribe(chan1, "Channel one")
        val result = a.engine.syncNow()
        assertFalse(result.ok)
        assertEquals("The post box is full. Sync tries again later.", result.message)
        assertTrue(box.spaces.getValue(space).batches.none { it.kind == "snapshot" })
        assertTrue(box.deltas(space).any { it.device == "newerLaptop" })
    }

    @Test
    fun `a snapshot the post box refuses is tried again at the next occasion, not at every sync`() = runBlocking {
        val a = Phone("Phone A", SyncEngine.Config(snapshotEveryMs = 5_000))
        assertTrue(a.engine.startNew(url).ok)
        a.watch("vid00000001", 10)
        a.sync()
        box.spaceLimit = 10 // nothing fits
        tick(6_000) // a snapshot is due
        val refused = a.engine.syncNow()
        assertFalse(refused.ok)
        assertEquals("The post box is full. Sync tries again later.", refused.message)
        // Each try seals the whole library: not again at the next sync.
        val again = a.engine.syncNow()
        assertTrue(again.message, again.ok)
        assertTrue(box.spaces.getValue(spaceOf(a)).batches.none { it.kind == "snapshot" })
    }

    @Test
    fun `joining another library forgets the old one's removals, and both devices agree`() = runBlocking {
        // The computer's library, from before: subscribed to channel one, a video watched.
        val computer = Phone("Computer")
        computer.repo.subscribe(chan1, "Channel one")
        computer.watch("vid00000001", 30)
        tick()
        // The phone synced with another library, unsubscribed there later and cleared its history.
        val (phone) = space("Phone")
        phone.repo.subscribe(chan1, "Channel one")
        phone.watch("vid00000002", 40)
        phone.sync()
        tick()
        phone.repo.unsubscribe(chan1)
        phone.repo.clearHistory()
        phone.sync()
        assertTrue(phone.engine.stop().ok)
        // It joins the computer's library.
        assertTrue(computer.engine.startNew(url).ok)
        assertTrue(phone.engine.joinFromInvite(computer.engine.inviteQr()!!).ok)
        syncAll(computer, phone)
        assertTrue(phone.repo.isSubscribed(chan1))
        assertEquals(listOf("vid00000001"), phone.db.libraryDao().recentHistory(10).map { it.videoId })
        assertSameLibrary(computer, phone)
        assertTrue(recordsOnBox(computer).none { it.x || it.t == SyncTypes.CLEAR })
    }

    @Test
    fun `rejoining the same library after stopping keeps its removals`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        a.repo.subscribe(chan1, "Channel one")
        a.watch("vid00000001", 10)
        syncAll(a, b)
        tick()
        a.repo.unsubscribe(chan1)
        a.repo.clearHistory()
        syncAll(a, b)
        assertTrue(a.engine.stop().ok)
        tick()
        assertTrue(a.engine.joinFromInvite(b.engine.inviteQr()!!).ok)
        syncAll(a, b)
        assertFalse(a.repo.isSubscribed(chan1) || b.repo.isSubscribed(chan1))
        assertTrue(a.db.libraryDao().recentHistory(10).isEmpty())
        assertSameLibrary(a, b)
    }

    @Test
    fun `a library made again gets every version as it was, removals included`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        // A tablet with its own older subscription, which joins later.
        val c = Phone("Tablet C")
        c.repo.subscribe(chan2, "Channel two")
        tick()
        b.repo.subscribe(chan1, "Channel one")
        a.repo.subscribe(chan2, "Channel two")
        a.watch("vid00000001", 10)
        syncAll(a, b)
        tick()
        a.repo.unsubscribe(chan2)
        a.repo.clearHistory()
        syncAll(a, b)
        val versions = a.db.syncDao().all().associate { "${it.type}|${it.key}" to (it.u to it.d) }
        box.spaces.remove(spaceOf(a))
        tick()
        a.sync() // made again
        // The same versions, not new ones of this phone: other devices change nothing.
        assertEquals(versions, recordsOnBox(a).associate { it.id to (it.u to it.d) })
        b.sync()
        assertTrue(c.engine.joinFromInvite(a.engine.inviteQr()!!).ok)
        syncAll(a, b, c)
        assertFalse(c.repo.isSubscribed(chan2)) // the removal reached the new space
        assertTrue(c.repo.isSubscribed(chan1))
        assertSameLibrary(a, b, c)
    }

    @Test
    fun `a clear from another device also forgets this device's listening before it`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        val cleared = java.util.Collections.synchronizedList(ArrayList<Long>())
        b.engine.onHistoryCleared = { cleared += it }
        play(b, "vid00000001", 100)
        b.watch("vid00000001", 100)
        syncAll(b, a)
        tick()
        val clearedAt = clock
        a.repo.clearHistory()
        a.sync()
        b.sync()
        assertTrue(b.db.libraryDao().recentHistory(10).isEmpty())
        assertTrue(b.db.offlineDao().listenedTotals().isEmpty())
        assertEquals(listOf(clearedAt), cleared)
        // Watched again on B: its listening counts from the clear, on every device.
        tick()
        play(b, "vid00000001", 50)
        b.watch("vid00000001", 50)
        syncAll(b, a)
        assertEquals(50, a.db.offlineDao().listenedTotals().single().listenedSec)
        assertSameLibrary(a, b)
        // A clear applied while nobody listens (a background sync) waits for the app.
        b.engine.onHistoryCleared = null
        tick()
        a.repo.clearHistory()
        a.sync()
        b.sync()
        val waiting = ArrayList<Long>()
        b.engine.onHistoryCleared = { waiting += it }
        b.engine.deliverHistoryCleared()
        b.engine.deliverHistoryCleared()
        assertEquals(listOf(clock), waiting)
    }

    @Test
    fun `a video removed from history and watched again counts its listening from then`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        play(a, "vid00000001", 100)
        a.watch("vid00000001", 100)
        syncAll(a, b)
        tick()
        play(b, "vid00000001", 40)
        b.watch("vid00000001", 140)
        syncAll(b, a)
        assertEquals(140, a.db.offlineDao().listenedTotals().single().listenedSec)
        tick()
        a.repo.deleteHistoryEntry("vid00000001")
        syncAll(a, b)
        assertNull(b.entry("vid00000001"))
        // Watched again on A: only what was played since goes out; no device's earlier counts come back.
        tick()
        play(a, "vid00000001", 30)
        a.watch("vid00000001", 30)
        syncAll(a, b)
        val heard = b.db.syncDao().heardFor("vid00000001")
        assertEquals(listOf(SyncHeardEntity("vid00000001", a.engine.deviceId, 30, 600)), heard.map { it.copy(at = 0L) })
        assertTrue(heard.single().at > 0L)   // when the seconds last grew (the record's last-watched time)
        assertTrue(a.db.syncDao().heardFor("vid00000001").isEmpty())
        val sent = recordsOnBox(a).last { it.id == "watch|vid00000001" }
        assertEquals(mapOf(a.engine.deviceId to 30L), sent.counts("heard"))
        // This device's own play log stays, as its own removal from history leaves it.
        assertEquals(130, a.db.offlineDao().listenedTotals().single().listenedSec)
    }

    @Test
    fun `a channel hidden by its name stays on this device`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        // For you hides a channel it has no id for by its lower-case name.
        a.repo.setFeedback("some channel", FeedbackType.HIDE_CHANNEL, true)
        a.repo.setFeedback(chan2, FeedbackType.HIDE_CHANNEL, true)
        syncAll(a, b)
        assertEquals(listOf(chan2), b.repo.allFeedback().map { it.targetId })
        assertEquals(0, a.engine.refreshStatus().pending)
        assertTrue(recordsOnBox(a).none { it.k.contains("some channel") })
        // Nor in a snapshot or a new device's library; still hidden here.
        assertTrue(a.engine.snapshotNow().ok)
        val c = Phone("Tablet C")
        assertTrue(c.engine.joinFromInvite(a.engine.inviteQr()!!).ok)
        assertEquals(listOf(chan2), c.repo.allFeedback().map { it.targetId })
        assertEquals(setOf("some channel", chan2), a.repo.allFeedback().map { it.targetId }.toSet())
        a.repo.setFeedback("some channel", FeedbackType.HIDE_CHANNEL, false)
        assertEquals(0, a.engine.refreshStatus().pending)
    }

    @Test
    fun `when every device lost the library, the first to sync makes it again`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        b.repo.subscribe(chan1, "Channel one")
        syncAll(a, b)
        val space = spaceOf(a)
        box.spaces.remove(space)
        tick()
        b.repo.subscribe(chan2, "Channel two")
        b.sync() // B makes it again and sends everything
        a.sync() // A finds it there: nothing to make again
        assertTrue(a.repo.isSubscribed(chan2))
        tick()
        a.watch("vid00000002", 20)
        syncAll(a, b)
        assertSameLibrary(a, b)
    }

    // ---- device names in snapshots (SPEC 2) -----------------------------------------------------

    @Test
    fun `a device that joins after the deltas went still knows every device's name`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        b.repo.subscribe(chan1, "Channel one")
        syncAll(a, b)
        assertTrue(a.engine.snapshotNow().ok)
        val space = spaceOf(a)
        // B's deltas, which carried its name, are gone.
        assertTrue(box.deltas(space).none { it.device == b.engine.deviceId })
        // The snapshot names every device A knows, A included.
        val keys = SyncCrypto.deriveKeys((SyncCodec.parseQr(a.engine.inviteQr()!!) as SyncCodec.Qr.Invite).secret)
        val part = box.spaces.getValue(space).batches.single { it.kind == "snapshot" }
        val names = mapOf(a.engine.deviceId to "Phone A", b.engine.deviceId to "Laptop B")
        assertEquals(names, SyncCodec.openBatch(keys, part.device, part.kind, part.blob).names)

        val c = Phone("Tablet C")
        assertTrue(c.engine.joinFromInvite(a.engine.inviteQr()!!).ok)
        assertEquals(names, c.engine.status.value.otherDevices)
        assertEquals("Laptop B", c.engine.devices().single { it.id == b.engine.deviceId }.name)

        // The name a device gives itself later wins over the one a snapshot passed on.
        b.engine.setDeviceName("Work laptop")
        tick()
        b.repo.subscribe(chan2, "Channel two")
        b.sync()
        val d = Phone("Tablet D")
        assertTrue(d.engine.joinFromInvite(a.engine.inviteQr()!!).ok)
        assertEquals("Work laptop", d.engine.status.value.otherDevices[b.engine.deviceId])
        assertEquals("Phone A", d.engine.status.value.otherDevices[a.engine.deviceId])
        // A device keeps its own name, whatever others call it.
        assertFalse(d.engine.status.value.otherDevices.containsKey(d.engine.deviceId))
    }

    // ---- a post box that lost batches (SPEC 7, `last`) ------------------------------------------

    @Test
    fun `a post box restored from an older copy gets back what it lost`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        a.repo.subscribe(chan1, "Channel one")
        b.watch("vid00000001", 100)
        syncAll(a, b)
        val older = box.save()
        // Changes the post box will lose, in several batches.
        tick()
        a.repo.subscribe(chan2, "Channel two")
        a.sync()
        tick()
        val mix = b.repo.createPlaylist("Mix", PlaylistKind.VIDEO)
        b.repo.addToPlaylist(mix, "vid00000001", PlaylistKind.VIDEO)
        b.sync()
        tick()
        b.watch("vid00000002", 50)
        b.sync()
        tick()
        a.repo.recordSearch("lofi")
        syncAll(a, b)
        // Its database is restored from the older copy: those batches are gone and their ids
        // are given out again.
        box.restore(older)
        val restoredAt = box.last
        tick()
        a.sync()
        assertNull(a.engine.status.value.lastError)
        // A sent again what the post box lost (its own changes and what it had from B), and not
        // what the post box still had (A's own earlier subscription included).
        val resent = sentSince(a, a, restoredAt).map { it.id }
        assertTrue("$resent", resent.containsAll(listOf("sub|$chan2", "search|lofi", "watch|vid00000002")))
        assertTrue("$resent", resent.any { it.startsWith("pl|") })
        assertFalse("$resent", "sub|$chan1" in resent)
        // B's cursor was above what the post box gave out too: it starts again and reads new batches.
        b.sync()
        tick()
        a.repo.unsubscribe(chan1)
        a.sync()
        b.sync()
        assertFalse(b.repo.isSubscribed(chan1))
        // A new device finds everything in the post box again.
        val c = Phone("Tablet C")
        assertTrue(c.engine.joinFromInvite(a.engine.inviteQr()!!).ok)
        syncAll(a, b, c)
        assertTrue(c.repo.isSubscribed(chan2))
        assertEquals(listOf("vid00000001"), c.items(c.playlistId("Mix")!!))
        assertSameLibrary(a, b, c)
    }

    @Test
    fun `a post box that keeps answering a low last starts a device again once per sync`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        a.repo.subscribe(chan1, "Channel one")
        b.watch("vid00000001", 100)
        syncAll(a, b)
        val sent = box.deltas(spaceOf(a)).size
        box.lastOverride = 0L
        box.afters.clear()
        val result = a.engine.syncNow()
        assertTrue(result.message, result.ok)
        assertEquals(listOf(0L), box.afters.filter { it == 0L })
        // Everything it read was already there: nothing to send again.
        assertEquals(sent, box.deltas(spaceOf(a)).size)
        assertEquals(0, a.engine.refreshStatus().pending)
        box.lastOverride = null

        // A post box built before `last` (none in its answers) never starts a device again,
        // even when it lost batches: the missing value is not read as 0.
        box.answersLast = false
        val older = box.save()
        tick()
        a.repo.subscribe(chan2, "Channel two")
        syncAll(a, b)
        box.restore(older)
        box.afters.clear()
        syncAll(a, b)
        assertTrue(box.afters.none { it == 0L })
    }

    @Test
    fun `a snapshot from a cursor above what the post box kept is refused, and the device starts again`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        a.repo.subscribe(chan1, "Channel one")
        syncAll(a, b)
        val older = box.save()
        tick()
        a.repo.subscribe(chan2, "Channel two")
        syncAll(a, b) // B's cursor passes the batches the post box will lose
        box.restore(older)
        // B has not synced since: its cursor is above every id the post box holds, and the post
        // box refuses that as a snapshot's base (as sync/server does).
        val refused = b.engine.snapshotNow()
        assertFalse(refused.ok)
        assertEquals("The post box refused the request.", refused.message)
        assertTrue(box.spaces.getValue(spaceOf(a)).batches.none { it.kind == "snapshot" })
        // Its next sync starts again; then its snapshot is taken and a new device finds everything.
        b.sync()
        assertTrue(b.engine.snapshotNow().ok)
        val c = Phone("Tablet C")
        assertTrue(c.engine.joinFromInvite(a.engine.inviteQr()!!).ok)
        assertTrue(c.repo.isSubscribed(chan1) && c.repo.isSubscribed(chan2))
    }

    @Test
    fun `a snapshot based above the ids the post box gave out does not hide the batches after it`() = runBlocking {
        // Only a post box that does not check a snapshot's base can hold one (sync/server refuses
        // it, SPEC 5 does not say so yet): the device's defence, applySnapshot's `last` guard.
        box.checksSnapshotBase = false
        val (a, b) = space("Phone A", "Laptop B")
        a.repo.subscribe(chan1, "Channel one")
        syncAll(a, b)
        // Sent by a device that had not noticed the post box lost batches: its base is an old cursor.
        val everything = recordsOnBox(a)
        postSnapshotAs(a, "oldLaptop", SyncCodec.encodeBatch("oldLaptop", "Old laptop", clock, everything), baseAt = box.last + 50)
        tick()
        b.repo.subscribe(chan2, "Channel two") // stored with an id below that base
        b.sync()
        val c = Phone("Tablet C")
        assertTrue(c.engine.joinFromInvite(a.engine.inviteQr()!!).ok)
        assertTrue(c.repo.isSubscribed(chan1) && c.repo.isSubscribed(chan2))
        // Its cursor stays at what the post box gave out: no starting again at the next sync.
        box.afters.clear()
        c.sync()
        assertTrue("${box.afters}", box.afters.none { it == 0L })
        tick()
        b.repo.unsubscribe(chan1)
        b.sync()
        c.sync()
        assertFalse(c.repo.isSubscribed(chan1))
    }

    @Test
    fun `a push stored after the copy the post box was restored from is sent again`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        a.repo.subscribe(chan1, "Channel one")
        syncAll(a, b)
        val older = box.save()
        val restoredLast = older.nextId - 1
        tick()
        // A's pull finds nothing new and its push is stored above the copy's ids; A's cursor stays
        // below that push until its next pull (a laptop closed right after it synced).
        a.repo.subscribe(chan2, "Channel two")
        a.sync()
        assertTrue(a.store.getLong("cursor") <= restoredLast)
        box.restore(older)
        box.afters.clear()
        tick()
        a.sync()
        // The id the post box gave A's push is above `last`: A started again and sent it again.
        assertTrue("${box.afters}", 0L in box.afters)
        assertTrue(sentSince(a, a, restoredLast).any { it.id == "sub|$chan2" })
        b.sync()
        assertTrue(b.repo.isSubscribed(chan2))
        // The post box goes on working both ways, and nobody starts again at every sync.
        tick()
        b.repo.recordSearch("jazz")
        box.afters.clear()
        syncAll(b, a)
        assertTrue("${box.afters}", box.afters.none { it == 0L })
        assertEquals(listOf("jazz"), a.db.libraryDao().allSearches().map { it.query })
        assertSameLibrary(a, b)
        // Stopping forgets the ids too.
        assertTrue(a.engine.stop().ok)
        assertEquals(0L, a.store.getLong("highest_own_id"))
    }

    /**
     * Makes [p]'s next marking of its whole library fail inside its transaction, which then
     * rolls back (as when WorkManager cancels the job or the process ends); call the result to
     * let it work again. A trigger on `sync_records`, so the app has no test seam.
     */
    private fun cutMarkingShort(p: Phone): () -> Unit {
        val sql = p.db.openHelper.writableDatabase
        sql.execSQL(
            "CREATE TRIGGER cut_short BEFORE UPDATE OF dirty ON sync_records WHEN NEW.dirty = 1 AND OLD.dirty = 0 " +
                "BEGIN SELECT RAISE(ABORT, 'cut short'); END"
        )
        return { sql.execSQL("DROP TRIGGER cut_short") }
    }

    @Test
    fun `starting again that is cut short starts again at the next sync`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        a.repo.subscribe(chan1, "Channel one")
        syncAll(a, b)
        val older = box.save()
        tick()
        a.repo.subscribe(chan2, "Channel two")
        a.sync()
        a.sync() // its cursor passes its own batch: above everything the copy holds
        box.restore(older)
        tick()
        val undo = cutMarkingShort(a)
        assertFalse(a.engine.syncNow().ok)
        undo()
        a.sync()
        // What the post box lost was marked and sent after all.
        assertEquals(0, a.engine.refreshStatus().pending)
        b.sync()
        assertTrue(b.repo.isSubscribed(chan2))
        assertSameLibrary(a, b)
    }

    @Test
    fun `making a lost library again that is cut short is done again at the next sync`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        a.watch("vid00000001", 100)
        b.repo.subscribe(chan1, "Channel one")
        syncAll(a, b)
        // Unused for 180 days: the post box deleted it (ids are not given out again).
        box.spaces.remove(spaceOf(a))
        tick()
        val undo = cutMarkingShort(a)
        assertFalse(a.engine.syncNow().ok)
        undo()
        a.sync()
        // A sent its whole library to the space made again.
        val c = Phone("Tablet C")
        assertTrue(c.engine.joinFromInvite(a.engine.inviteQr()!!).ok)
        assertTrue(c.repo.isSubscribed(chan1))
        assertEquals(listOf("vid00000001"), c.db.libraryDao().recentHistory(10).map { it.videoId })
        syncAll(a, b, c)
        assertSameLibrary(a, b, c)
    }

    /**
     * As [cutMarkingShort], for the marking of a start or join ([SyncLibrary.markAllForJoin]),
     * which writes its versions with INSERT OR REPLACE: the first record it marks to be sent fails.
     */
    private fun cutJoinMarkingShort(p: Phone): () -> Unit {
        val sql = p.db.openHelper.writableDatabase
        sql.execSQL(
            "CREATE TRIGGER cut_join_short BEFORE INSERT ON sync_records WHEN NEW.dirty = 1 " +
                "BEGIN SELECT RAISE(ABORT, 'cut short'); END"
        )
        return { sql.execSQL("DROP TRIGGER cut_join_short") }
    }

    @Test
    fun `joining that is cut short leaves sync off, and joining again forgets the old removals`() = runBlocking {
        // The computer's library: subscribed to channel one, a video watched.
        val computer = Phone("Computer")
        computer.repo.subscribe(chan1, "Channel one")
        computer.watch("vid00000001", 30)
        tick()
        // The phone synced with another library, unsubscribed there later and cleared its history.
        val (phone) = space("Phone")
        phone.repo.subscribe(chan1, "Channel one")
        phone.watch("vid00000002", 40)
        phone.repo.recordSearch("lofi")
        phone.sync()
        tick()
        phone.repo.unsubscribe(chan1)
        phone.repo.clearHistory()
        phone.sync()
        assertTrue(phone.engine.stop().ok)
        assertTrue(computer.engine.startNew(url).ok)
        // Marking its library fails (or the process ends inside it): the phone does not sync.
        val undo = cutJoinMarkingShort(phone)
        val cut = phone.engine.joinFromInvite(computer.engine.inviteQr()!!)
        assertFalse(cut.message, cut.ok)
        assertFalse(phone.engine.isOn)
        assertFalse(phone.engine.status.value.on)
        undo()
        // Joining again marks it: the old removals are forgotten, and its library is sent at once.
        assertTrue(phone.engine.joinFromInvite(computer.engine.inviteQr()!!).ok)
        computer.sync()
        assertEquals(listOf("lofi"), computer.db.libraryDao().allSearches().map { it.query })
        syncAll(computer, phone)
        assertTrue(phone.repo.isSubscribed(chan1))
        assertEquals(listOf("vid00000001"), phone.db.libraryDao().recentHistory(10).map { it.videoId })
        assertSameLibrary(computer, phone)
        assertTrue(recordsOnBox(computer).none { it.x || it.t == SyncTypes.CLEAR })
    }

    @Test
    fun `starting that is cut short leaves sync off, and starting again sends the library without its old removals`() = runBlocking {
        // A laptop's subscription, older than the phone's removal of it in another library.
        val laptop = Phone("Laptop")
        laptop.repo.subscribe(chan2, "Channel two")
        tick()
        val (phone) = space("Phone")
        phone.repo.subscribe(chan1, "Channel one")
        phone.repo.subscribe(chan2, "Channel two")
        phone.watch("vid00000001", 30)
        phone.sync()
        tick()
        phone.repo.unsubscribe(chan2)
        phone.repo.clearHistory()
        phone.sync()
        assertTrue(phone.engine.stop().ok)
        tick()
        phone.watch("vid00000002", 20) // watched while sync was off
        val undo = cutJoinMarkingShort(phone)
        val cut = phone.engine.startNew(url)
        assertFalse(cut.message, cut.ok)
        assertFalse(phone.engine.isOn)
        assertNull(phone.engine.inviteQr())
        undo()
        assertTrue(phone.engine.startNew(url).ok)
        assertTrue(laptop.engine.joinFromInvite(phone.engine.inviteQr()!!).ok)
        // The laptop has the phone's library at once (not with a snapshot days later), and the
        // phone's old removal did not take the laptop's subscription away.
        assertTrue(laptop.repo.isSubscribed(chan1))
        assertEquals(listOf("vid00000002"), laptop.db.libraryDao().recentHistory(10).map { it.videoId })
        syncAll(phone, laptop)
        assertTrue(phone.repo.isSubscribed(chan2) && laptop.repo.isSubscribed(chan2))
        assertSameLibrary(phone, laptop)
        assertTrue(recordsOnBox(phone).none { it.x || it.t == SyncTypes.CLEAR })
    }

    @Test
    fun `a change that waits for the marking of a join is still sent`() = runBlocking {
        val (laptop) = space("Laptop")
        lateinit var phone: Phone
        val armed = AtomicBoolean(false)
        var recorderCall: Thread? = null
        phone = Phone("Phone", onQuery = { sql ->
            if (sql.contains("INTO `sync_records`") && armed.compareAndSet(true, false)) {
                // Inside the marking, after it read the tables: a subscription is written, and
                // its recorder call comes while the marking still runs (before sync is on).
                phone.db.openHelper.writableDatabase.execSQL(
                    "INSERT INTO subscriptions (channelId, name, subscribedAt, lastRefreshedAt, stale) " +
                        "VALUES ('$chan2', 'Channel two', $clock, 0, 0)"
                )
                val started = CountDownLatch(1)
                recorderCall = thread {
                    started.countDown()
                    runBlocking { phone.engine.recorder.subscriptionChanged(chan2) }
                }
                started.await()
                // Recorded, it waits for the marking's transaction; skipped, it ends at once.
                recorderCall!!.join(500)
            }
        })
        phone.repo.subscribe(chan1, "Channel one") // sync is off: found by the marking
        armed.set(true)
        assertTrue(phone.engine.joinFromInvite(laptop.engine.inviteQr()!!).ok)
        assertNotNull("the marking wrote no record", recorderCall)
        recorderCall!!.join(10_000)
        syncAll(phone, laptop)
        assertTrue(laptop.repo.isSubscribed(chan1))
        assertTrue(laptop.repo.isSubscribed(chan2))
        assertSameLibrary(phone, laptop)
    }

    // ---- joining only adds (SPEC 4) -------------------------------------------------------------

    @Test
    fun `rejoining does not send again unchanged records other devices made`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        // The device with the larger id rejoins: on a tie of `u` a version of its own would win.
        val (hi, lo) = if (a.engine.deviceId > b.engine.deviceId) a to b else b to a
        lo.repo.subscribe(chan1, "Channel one")
        lo.watch("vid00000001", 100)
        lo.repo.recordSearch("lofi")
        // A watch from a computer whose id sorts before every phone's ('!' is not base64url),
        // with a position the tables cannot hold (12.5 s).
        val ext = "!firefox"
        postAs(
            a, ext,
            ("""{"v":1,"device":"$ext","name":"Firefox","at":$clock,"records":[{"t":"watch","k":"vid00000002","u":$clock,"d":"$ext",""" +
                """"x":false,"p":12.5,"n":600,"f":0.1,"f0":$clock,"l":$clock,"m":false,"plays":{"$ext":1},"heard":{"$ext":12},""" +
                """"ti":"From Firefox","ci":"$chan2","cn":"Channel two"}]}""").toByteArray()
        )
        syncAll(a, b)
        suspend fun versions(p: Phone) = p.db.syncDao().all().associate { "${it.type}|${it.key}" to (it.u to it.d) }
        val before = versions(lo)
        assertEquals(before, versions(hi))
        tick(60_000)
        assertTrue(hi.engine.stop().ok)
        tick(60_000)
        val last = box.last
        assertTrue(hi.engine.joinFromInvite(lo.engine.inviteQr()!!).ok)
        // Unchanged records kept the versions they had, makers included: nothing sent again.
        val sent = sentSince(hi, hi, last).map { it.id }
        assertTrue("$sent", sent.none { it in setOf("sub|$chan1", "watch|vid00000001", "search|lofi", "watch|vid00000002") })
        syncAll(a, b)
        assertEquals(before, versions(hi))
        assertEquals(before, versions(lo))
        val exact = SyncLibrary.parseExtra(hi.db.syncDao().get(SyncTypes.WATCH, "vid00000002")!!.extra)[SyncLibrary.EXACT] as Map<*, *>
        assertEquals(12.5, (exact["p"] as Number).toDouble(), 0.0)
        assertSameLibrary(a, b)
    }

    @Test
    fun `joining again sends only what changed while sync was off, and those changes win`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        a.repo.subscribe(chan1, "Channel one")
        a.watch("vid00000003", 30)
        val mine = a.repo.createPlaylist("Mine", PlaylistKind.VIDEO)
        a.repo.addToPlaylist(mine, "vid00000001", PlaylistKind.VIDEO)
        tick()
        a.repo.addToPlaylist(mine, "vid00000002", PlaylistKind.VIDEO)
        tick(60_000)
        a.repo.renamePlaylist(mine, "Mine 2") // a version newer than the playlist's own time
        syncAll(a, b)
        val versionBefore = a.db.syncDao().all().associate { "${it.type}|${it.key}" to it.u }
        tick(60_000)
        assertTrue(a.engine.stop().ok)
        // While sync is off: a rename and a move, which leave the records' own times as they were.
        tick(60_000)
        a.repo.renamePlaylist(mine, "Mine 3")
        a.repo.moveInPlaylist(a.playlistVideos(mine), 1, -1)
        tick(60_000)
        val before = box.last
        assertTrue(a.engine.joinFromInvite(b.engine.inviteQr()!!).ok)
        val sent = sentSince(a, a, before).associateBy { it.id }
        // Unchanged records went with their own time (SPEC 4) and met the space's copy of the
        // version this device had (its own batches are read after joining): nothing to send.
        assertFalse(sent.keys.toString(), "sub|$chan1" in sent || "watch|vid00000003" in sent)
        // Changed ones are newer than the version this device had, or the rename and the move
        // would lose to the space's copy of it.
        val syncId = a.db.syncDao().syncIdFor(mine)!!
        assertTrue(sent.getValue("pl|$syncId").u > versionBefore.getValue("pl|$syncId"))
        assertTrue(sent.getValue("pli|$syncId|vid00000002").u > versionBefore.getValue("pli|$syncId|vid00000002"))
        assertTrue(sent.values.all { it.d == a.engine.deviceId && !it.x })
        syncAll(a, b)
        assertNotNull(b.playlistId("Mine 3"))
        assertEquals(listOf("vid00000002", "vid00000001"), b.items(b.playlistId("Mine 3")!!))
        assertSameLibrary(a, b)
        // No note of the stop is left once joined.
        assertTrue(a.db.syncDao().all().none { it.extra.contains(SyncLibrary.AT_STOP) })
    }

    @Test
    fun `rejoining reads this device's own earlier removals, so older versions from others do not come back`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        b.repo.subscribe(chan1, "Channel one") // B's version
        syncAll(a, b)
        tick()
        a.repo.unsubscribe(chan1) // A's removal, newer
        syncAll(a, b)
        assertTrue(a.engine.stop().ok)
        tick()
        // A forgets its removal when it joins again; it must not take B's older subscription for
        // the newest (it reads its own batches once after joining). Even with a first sync that fails.
        box.refuseListsFrom = a.engine.deviceId
        assertFalse(a.engine.joinFromInvite(b.engine.inviteQr()!!).ok)
        assertTrue(a.engine.isOn)
        box.refuseListsFrom = null
        a.sync()
        assertFalse(a.repo.isSubscribed(chan1))
        assertFalse(b.repo.isSubscribed(chan1))
        // Once read to the end, later syncs skip its own batches again.
        assertEquals(0L, a.store.getLong("read_own_batches"))
        assertSameLibrary(a, b)
    }

    @Test
    fun `what was removed while sync was off comes back when joining again, and nothing is removed elsewhere`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        a.repo.subscribe(chan1, "Channel one")
        a.watch("vid00000001", 10)
        a.watch("vid00000003", 30)
        val old = a.repo.createPlaylist("Old list", PlaylistKind.VIDEO)
        a.repo.addToPlaylist(old, "vid00000002", PlaylistKind.VIDEO)
        a.repo.toggleBuiltIn(BuiltInPlaylist.LIKED, "vid00000002", currentlyIn = false)
        a.repo.recordSearch("lofi")
        a.repo.setFeedback(chan2, FeedbackType.HIDE_CHANNEL, true)
        syncAll(a, b)
        assertTrue(a.engine.stop().ok)
        tick()
        a.repo.unsubscribe(chan1)
        a.repo.deleteHistoryEntry("vid00000001")
        a.repo.clearHistory()
        a.repo.deletePlaylist(old)
        a.repo.toggleBuiltIn(BuiltInPlaylist.LIKED, "vid00000002", currentlyIn = true)
        a.repo.deleteSearch("lofi")
        a.repo.setFeedback(chan2, FeedbackType.HIDE_CHANNEL, false)
        tick()
        val before = box.last
        assertTrue(a.engine.joinFromInvite(b.engine.inviteQr()!!).ok)
        syncAll(a, b)
        // Joining only adds: none of it was sent, and the pull brought it all back.
        assertTrue(sentSince(a, a, before).none { it.x || it.t == SyncTypes.CLEAR })
        assertTrue(a.repo.isSubscribed(chan1) && b.repo.isSubscribed(chan1))
        assertEquals(listOf("vid00000001", "vid00000003"), a.db.libraryDao().recentHistory(10).map { it.videoId }.sorted())
        assertEquals(listOf("vid00000002"), a.items(a.playlistId("Old list")!!))
        assertEquals(listOf("vid00000002"), a.items(a.repo.builtInPlaylistId(BuiltInPlaylist.LIKED)))
        assertEquals(listOf(chan2), a.repo.allFeedback().map { it.targetId })
        assertEquals(listOf("lofi"), a.db.libraryDao().allSearches().map { it.query })
        assertSameLibrary(a, b)
    }

    // ---- clears and clocks (SPEC 3) -------------------------------------------------------------

    @Test
    fun `a clear covers everything its device holds and later changes stay, whatever the clocks`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        b.skew = 60_000 // B's clock is a minute ahead of A's
        b.watch("vid00000001", 10)
        b.repo.recordSearch("lofi")
        syncAll(b, a)
        tick()
        // A clears with its clock behind both records: the clears are still newer than them.
        a.repo.clearHistory()
        a.db.libraryDao().clearSearches()
        a.engine.recorder.searchesCleared()
        val watchClear = a.db.syncDao().get(SyncTypes.CLEAR, SyncTypes.WATCH)!!
        val searchClear = a.db.syncDao().get(SyncTypes.CLEAR, SyncTypes.SEARCH)!!
        assertTrue(watchClear.u > clock + 60_000 - 1_000)
        assertTrue(searchClear.u > clock + 60_000 - 1_000)
        syncAll(a, b)
        assertTrue(b.db.libraryDao().recentHistory(10).isEmpty())
        assertTrue(b.db.libraryDao().allSearches().isEmpty())
        // What A does next, its clock still behind those clears, is newer than them.
        tick()
        a.watch("vid00000002", 20)
        a.repo.recordSearch("jazz")
        assertTrue(a.db.syncDao().get(SyncTypes.WATCH, "vid00000002")!!.u > watchClear.u)
        assertTrue(a.db.syncDao().get(SyncTypes.SEARCH, "jazz")!!.u > searchClear.u)
        syncAll(a, b)
        assertEquals(listOf("vid00000002"), b.db.libraryDao().recentHistory(10).map { it.videoId })
        assertEquals(listOf("jazz"), b.db.libraryDao().allSearches().map { it.query })
        // And B's own next changes too (its clock is ahead, they are newer anyway).
        tick()
        b.repo.recordSearch("lofi")
        syncAll(b, a)
        assertEquals(listOf("jazz", "lofi"), a.db.libraryDao().allSearches().map { it.query }.sorted())
        assertSameLibrary(a, b)
    }
}

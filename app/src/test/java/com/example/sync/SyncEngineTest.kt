package com.example.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.BuiltInPlaylist
import com.example.data.FeedbackType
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

    inner class Phone(val name: String, config: SyncEngine.Config = SyncEngine.Config(rendezvousPollMs = 5, rendezvousTimeoutMs = 5_000)) {
        val db: StreamShieldDatabase = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java)
            .allowMainThreadQueries().build().also { opened += it }
        var online = true
        val store = MemorySyncStateStore()
        val engine = SyncEngine(db, store, box.client { online }, { clock }, SecureRandom(), name, config)
        val repo = LibraryRepository(db.libraryDao(), engine.recorder) { clock }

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
    fun `playlists are created, renamed, filled, reordered and deleted`() = runBlocking {
        val (a, b) = space("Phone A", "Laptop B")
        val onA = a.repo.createPlaylist("Road trip", PlaylistKind.MUSIC)
        for (v in listOf("vid00000001", "vid00000002", "vid00000003")) {
            a.repo.rememberVideo(v, "Song $v", chan1, "Band", 200, 0, true)
            a.repo.addToPlaylist(onA, v)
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
        a.repo.addToPlaylist(onA, "vid00000004")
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
        a.repo.createPlaylist("Mine")
        a.repo.recordSearch("lofi")
        tick()
        b.watch("vid00000001", 200)
        b.watch("vid00000002", 50)
        b.repo.subscribe(chan2, "Channel two")
        val theirs = b.repo.createPlaylist("Theirs")
        b.repo.addToPlaylist(theirs, "vid00000002")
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

    /** Posts a one-part snapshot as some other device of [owner]'s space, with `base` = the newest batch id. */
    private fun postSnapshotAs(owner: Phone, device: String, json: ByteArray): Long {
        val keys = SyncCrypto.deriveKeys((SyncCodec.parseQr(owner.engine.inviteQr()!!) as SyncCodec.Qr.Invite).secret)
        val base = box.spaces.getValue(keys.spaceId).batches.maxOf { it.id }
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
        val onA = a.repo.createPlaylist("List")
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
}

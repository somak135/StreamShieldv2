package com.example.imports

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.BuiltInPlaylist
import com.example.data.SubscriptionFeedClient
import com.example.imports.ImportFixtures.BLUE_BROWN
import com.example.imports.ImportFixtures.DESPACITO
import com.example.imports.ImportFixtures.GANGNAM
import com.example.imports.ImportFixtures.KURZGESAGT
import com.example.imports.ImportFixtures.QUEEN_SONG
import com.example.imports.ImportFixtures.RICK
import com.example.imports.ImportFixtures.RICK_CHANNEL
import com.example.imports.ImportFixtures.VERITASIUM
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream

/** Each format the import reads, from small generated files (ImportFixtures), recognised by content. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImportReadersTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun read(bytes: ByteArray, name: String = "file"): ImportCollector {
        val c = ImportCollector()
        ImportScanner(File(context.cacheDir, "import-test")).read(ByteArrayInputStream(bytes), name, c)
        runBlocking { c.finish() }
        return c
    }

    private fun read(text: String, name: String = "file") = read(text.toByteArray(), name)

    @Test
    fun `takeout history keeps videos and songs, leaves out ads, removed videos and posts`() {
        val c = read(ImportFixtures.takeoutHistoryEn, "watch-history.json")
        assertEquals(listOf(ImportSource.TAKEOUT), c.sources.toList())
        assertEquals(setOf(RICK, QUEEN_SONG), c.history.keys)
        val rick = c.history.getValue(RICK)
        assertEquals("Never Gonna Give You Up", rick.title)
        assertEquals(RICK_CHANNEL, rick.channelId)
        assertEquals("Rick Astley", rick.channelName)
        assertEquals(2, rick.count)
        assertEquals(SubscriptionFeedClient.parseIso8601("2026-10-01T09:00:00Z"), rick.first)
        assertEquals(SubscriptionFeedClient.parseIso8601("2026-11-02T10:00:00Z"), rick.last)
        assertFalse(rick.music)
        val song = c.history.getValue(QUEEN_SONG)
        assertTrue(song.music)
        assertEquals("Bohemian Rhapsody", song.title)
        assertEquals(1, c.skipped[SkipReason.AD])
        assertEquals(1, c.skipped[SkipReason.REMOVED])
        assertEquals(1, c.skipped[SkipReason.NOT_A_VIDEO])
    }

    @Test
    fun `takeout search history takes the query from the address`() {
        val c = read(ImportFixtures.takeoutSearchEn, "search-history.json")
        assertEquals(setOf("lofi hip hop", "kurzgesagt"), c.searches.keys)
        assertEquals(SubscriptionFeedClient.parseIso8601("2026-11-01T10:00:00Z"), c.searches["lofi hip hop"])
        assertTrue(c.history.isEmpty())
    }

    @Test
    fun `a translated prefix and suffix are learned from the titles (German stand-in, real words unverified)`() {
        val c = read(ImportFixtures.takeoutWrapped(25) { "Du hast $it angesehen" }, "Wiedergabeverlauf.json")
        val titles = ImportFixtures.titles(25)
        for (i in 0 until 25) assertEquals(titles[i], c.history.getValue(ImportFixtures.videoId(i)).title)
    }

    @Test
    fun `a suffix without spaces is learned (Japanese stand-in, real words unverified)`() {
        val c = read(ImportFixtures.takeoutWrapped(25) { "「$it」を視聴しました" }, "watch-history.json")
        // The quotation marks are part of every title's wrapping, before and after.
        assertEquals(ImportFixtures.titles(25)[3], c.history.getValue(ImportFixtures.videoId(3)).title)
    }

    @Test
    fun `English titles that all start alike keep their own words`() {
        val c = read(ImportFixtures.takeoutWrapped(25) { "Watched How to $it" }, "watch-history.json")
        assertEquals("How to " + ImportFixtures.titles(25)[0], c.history.getValue(ImportFixtures.videoId(0)).title)
    }

    @Test
    fun `a small file learns its words from titles the library knows`() {
        val text = ImportFixtures.takeoutWrapped(3) { "Visto: $it" }
        val c = ImportCollector()
        ImportScanner(context.cacheDir).read(ByteArrayInputStream(text.toByteArray()), "historial.json", c)
        val titles = ImportFixtures.titles(3)
        runBlocking {
            c.finish { ids -> mapOf(ids[0] to titles[0], ids[1] to titles[1]) }
        }
        assertEquals(titles[2], c.history.getValue(ImportFixtures.videoId(2)).title)
    }

    @Test
    fun `a title still longer than YouTube allows is left blank, not stored wrong`() {
        val long = "x".repeat(95)
        val text = "[" + ImportFixtures.activity("Sie haben das Video $long angeschaut", "https://www.youtube.com/watch?v=$RICK", "2026-10-01T00:00:00Z") + "]"
        val c = read(text)
        assertEquals("", c.history.getValue(RICK).title)
        assertEquals(1, c.history.size)
    }

    @Test
    fun `the old history format has no times`() {
        val c = read(ImportFixtures.takeoutOldHistory, "watch-history.json")
        assertEquals(listOf(GANGNAM, DESPACITO), c.history.keys.toList())
        assertFalse(c.history.getValue(GANGNAM).dated)
        assertEquals(0, c.history.getValue(GANGNAM).undatedOrder)
        assertEquals(1, c.history.getValue(DESPACITO).undatedOrder)
        assertEquals("Gangnam Style", c.history.getValue(GANGNAM).title)
    }

    @Test
    fun `old likes json goes to Liked videos`() {
        val c = read(ImportFixtures.takeoutLikes, "likes.json")
        val liked = c.playlists.getValue(BuiltInPlaylist.LIKED.name)
        assertEquals(listOf(GANGNAM), liked.items.keys.toList())
        assertEquals(SubscriptionFeedClient.parseIso8601("2016-02-01T00:00:00Z"), liked.items.getValue(GANGNAM).addedAt)
        assertTrue(c.history.isEmpty())
    }

    @Test
    fun `takeout html takes titles from the links and reads English and numeric times`() {
        val c = read(ImportFixtures.takeoutHistoryHtml, "watch-history.html")
        assertEquals(listOf(ImportSource.TAKEOUT), c.sources.toList())
        assertEquals(setOf(RICK, DESPACITO, QUEEN_SONG), c.history.keys)
        val rick = c.history.getValue(RICK)
        assertEquals("Never Gonna Give You Up", rick.title)
        assertEquals(RICK_CHANNEL, rick.channelId)
        // 5:14:40 PM CET is 16:14:40 UTC.
        assertEquals(SubscriptionFeedClient.parseIso8601("2018-03-08T16:14:40Z"), rick.last)
        assertEquals(SubscriptionFeedClient.parseIso8601("2018-03-08T16:14:40Z"), c.history.getValue(DESPACITO).last)
        assertEquals("Luis Fonsi - Despacito ft. Daddy Yankee", c.history.getValue(DESPACITO).title)
        val song = c.history.getValue(QUEEN_SONG)
        assertEquals("Bohemian Rhapsody & more", song.title)
        assertTrue(song.music)
        assertFalse("a time in a form not read leaves it undated", song.dated)
        assertEquals(1, c.skipped[SkipReason.AD])
        assertEquals(1, c.skipped[SkipReason.REMOVED])
    }

    @Test
    fun `subscription csv columns are taken by position whatever the header's language`() {
        val en = read(ImportFixtures.subscriptionsEn, "subscriptions.csv").subscriptions
        assertEquals(mapOf(KURZGESAGT to "Kurzgesagt – In a Nutshell", VERITASIUM to "Veritasium, Science"), en)
        val de = read(ImportFixtures.subscriptionsDe, "Abos.csv").subscriptions
        assertEquals(mapOf(BLUE_BROWN to "3Blue1Brown", KURZGESAGT to "Der \"beste\" Kanal"), de)
        val zh = read(ImportFixtures.subscriptionsZh, "訂閱內容.csv").subscriptions
        assertEquals(mapOf(VERITASIUM to "真理元素"), zh)
    }

    @Test
    fun `subscriptions as YouTube json and opml`() {
        assertEquals(mapOf(KURZGESAGT to "Kurzgesagt"), read(ImportFixtures.subscriptionsJson, "subscriptions.json").subscriptions)
        val opml = read(ImportFixtures.subscriptionsOpml, "subscriptions.xml")
        assertEquals(mapOf(KURZGESAGT to "Kurzgesagt & friends", VERITASIUM to "Veritasium"), opml.subscriptions)
        assertEquals(listOf(ImportSource.SUBSCRIPTION_LIST), opml.sources.toList())
    }

    @Test
    fun `playlist csvs in both of Takeout's layouts`() {
        val old = read(ImportFixtures.playlistTwoBlocks, "Road trip.csv")
        val road = old.playlists.getValue("custom:Road trip")
        assertEquals(listOf(RICK, DESPACITO), road.items.keys.toList())
        assertEquals(SubscriptionFeedClient.parseIso8601("2018-04-24T09:05:28Z"), road.items.getValue(RICK).addedAt)

        val later = read(ImportFixtures.watchLaterCsv, "Watch later-videos.csv")
        assertEquals(listOf(GANGNAM, RICK), later.playlists.getValue(BuiltInPlaylist.WATCH_LATER.name).items.keys.toList())

        val zh = read(ImportFixtures.playlistZhCsv, "公路旅行-影片.csv")
        assertEquals(listOf(QUEEN_SONG), zh.playlists.getValue("custom:公路旅行").items.keys.toList())

        val songs = read(ImportFixtures.musicLibraryCsv, "music library songs.csv")
        assertEquals(2, songs.skipped[SkipReason.SONG_WITHOUT_ID])
        assertTrue(songs.playlists.isEmpty())
    }

    /** A stream that notes how it is read: the import must ask for small pieces, never the whole file. */
    private class Counting(private val inner: InputStream) : InputStream() {
        var total = 0L
        var largestRead = 0
        override fun read(): Int = inner.read().also { if (it >= 0) total++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            largestRead = maxOf(largestRead, len)
            return inner.read(b, off, len).also { if (it > 0) total += it }
        }
    }

    @Test
    fun `an English Takeout zip is read entry by entry, in small pieces`() {
        val bytes = ImportFixtures.takeoutZipEn()
        val stream = Counting(ByteArrayInputStream(bytes))
        val c = ImportCollector()
        ImportScanner(context.cacheDir).read(stream, "takeout-20261224T000000Z-001.zip", c)
        runBlocking { c.finish() }
        assertTrue("read to the end (${stream.total} of ${bytes.size})", stream.total >= bytes.size - 2048)
        assertTrue("small reads (${stream.largestRead})", stream.largestRead <= 64 * 1024)
        assertEquals(setOf(RICK, QUEEN_SONG), c.history.keys)
        assertEquals(setOf("lofi hip hop", "kurzgesagt"), c.searches.keys)
        assertEquals(setOf(KURZGESAGT, VERITASIUM), c.subscriptions.keys)
        assertEquals(listOf(GANGNAM, RICK), c.playlists.getValue(BuiltInPlaylist.WATCH_LATER.name).items.keys.toList())
        assertEquals(2, c.skipped[SkipReason.SONG_WITHOUT_ID])
        assertNull("the uploaded video and the archive page are not counted as unreadable", c.skipped[SkipReason.UNREADABLE])
    }

    @Test
    fun `a German Takeout zip with other names finds Liked through playlists csv`() {
        val c = read(ImportFixtures.takeoutZipDe(), "takeout.zip")
        assertEquals(25, c.history.size)
        assertEquals(ImportFixtures.titles(25)[7], c.history.getValue(ImportFixtures.videoId(7)).title)
        assertEquals(mapOf(BLUE_BROWN to "3Blue1Brown", KURZGESAGT to "Der \"beste\" Kanal"), c.subscriptions)
        assertEquals(listOf(GANGNAM, RICK), c.playlists.getValue(BuiltInPlaylist.LIKED.name).items.keys.toList())
        assertFalse(c.playlists.containsKey("custom:Mag ich"))
    }

    @Test
    fun `NewPipe's subscriptions json`() {
        val c = read(ImportFixtures.newPipeSubscriptions, "newpipe_subscriptions_202612241200.json")
        assertEquals(listOf(ImportSource.NEWPIPE), c.sources.toList())
        assertEquals(mapOf(KURZGESAGT to "Kurzgesagt"), c.subscriptions)
        assertEquals(1, c.skipped[SkipReason.CHANNEL_WITHOUT_ID])
        assertEquals(1, c.skipped[SkipReason.OTHER_SITE])
    }

    private fun checkNewPipe(c: ImportCollector) {
        assertEquals(mapOf(KURZGESAGT to "Kurzgesagt"), c.subscriptions)
        val rick = c.history.getValue(RICK)
        assertEquals(3, rick.count)
        assertEquals(1760000000000L, rick.first)
        assertEquals(1761000000000L, rick.last)
        assertEquals(200, rick.positionSec)
        assertTrue("past NewPipe's own finished point", rick.finished)
        assertEquals(213, rick.durationSec)
        val song = c.history.getValue(QUEEN_SONG)
        assertTrue(song.music)
        assertEquals(60, song.positionSec)
        assertFalse(song.finished)
        val favourites = c.playlists.getValue("custom:Favourites")
        assertEquals(listOf(RICK, "jfKfPfyJRdk"), favourites.items.keys.toList())
        assertEquals(mapOf("never gonna" to 1761500000000L), c.searches.toMap())
        assertEquals(1, c.skipped[SkipReason.BOOKMARKED_PLAYLIST])
    }

    @Test
    fun `a NewPipe database (schema 9), alone and in its backup zip`() {
        val file = ImportFixtures.newPipeDb(File(context.cacheDir, "np.db"), "import/newpipe_schema_9.sql", 9)
        val alone = read(file.readBytes(), "newpipe.db")
        assertEquals(listOf(ImportSource.NEWPIPE), alone.sources.toList())
        checkNewPipe(alone)
        assertEquals(1, alone.skipped[SkipReason.CHANNEL_WITHOUT_ID])
        assertEquals(1, alone.skipped[SkipReason.OTHER_SITE])

        val withPrefs = ImportFixtures.zip(
            listOf(
                "newpipe.db" to file.readBytes(),
                "newpipe.settings" to byteArrayOf(0xAC.toByte(), 0xED.toByte(), 0, 5, 1, 2, 3),
                "preferences.json" to """{"download_path":"/sdcard","theme":"dark_theme"}""".toByteArray()
            )
        )
        checkNewPipe(read(withPrefs, "NewPipeData-20261224_120000.zip"))
        checkNewPipe(read(ImportFixtures.zip(listOf("newpipe.db" to file.readBytes())), "NewPipeData.zip"))
        assertTrue("the copy made to open it is gone", File(context.cacheDir, "import-test").listFiles().orEmpty().none { it.name.endsWith(".db") })
    }

    @Test
    fun `a PipePipe database (schema 902) with a BiliBili video`() {
        val file = ImportFixtures.newPipeDb(File(context.cacheDir, "pp.db"), "import/pipepipe_schema_902.sql", 902, pipePipe = true)
        val c = read(ImportFixtures.zip(listOf("newpipe.db" to file.readBytes(), "preferences.json" to "{}".toByteArray())), "PipePipeData.zip")
        assertEquals(listOf(ImportSource.PIPEPIPE), c.sources.toList())
        checkNewPipe(c)
        assertFalse(c.history.keys.any { it.startsWith("BV") })
        // The SoundCloud subscription and the BiliBili video.
        assertEquals(2, c.skipped[SkipReason.OTHER_SITE])
    }

    @Test
    fun `a LibreTube backup`() {
        val c = read(ImportFixtures.libreTube, "libretube-backup-2026-12-24.json")
        assertEquals(listOf(ImportSource.LIBRETUBE), c.sources.toList())
        // Oldest first in the file: turned round, all without a time.
        assertEquals(0, c.history.getValue(RICK).undatedOrder)
        assertEquals(1, c.history.getValue(DESPACITO).undatedOrder)
        assertEquals(2, c.history.getValue(GANGNAM).undatedOrder)
        assertTrue(c.history.values.none { it.dated })
        assertEquals(141, c.history.getValue(DESPACITO).positionSec)
        assertEquals(-1, c.history.getValue(GANGNAM).positionSec)
        assertEquals("UCrDkAvwZum-UTjHmzDI2iIw", c.history.getValue(GANGNAM).channelId)
        assertEquals(mapOf(KURZGESAGT to "Kurzgesagt", VERITASIUM to "Veritasium"), c.subscriptions)
        assertEquals(listOf(QUEEN_SONG), c.playlists.getValue("custom:Chill").items.keys.toList())
        assertEquals("Bohemian Rhapsody", c.playlists.getValue("custom:Chill").items.getValue(QUEEN_SONG).title)
        assertEquals(listOf(RICK), c.playlists.getValue("custom:Piped list").items.keys.toList())
        assertEquals(mapOf("lofi hip hop" to 0L), c.searches.toMap())
        assertEquals(1, c.skipped[SkipReason.BOOKMARKED_PLAYLIST])
    }

    @Test
    fun `FreeTube's NeDB files, the last line wins and deleted documents go`() {
        val profiles = read(ImportFixtures.freeTubeProfiles, "profiles.db")
        assertEquals(listOf(ImportSource.FREETUBE), profiles.sources.toList())
        // Veritasium was only in the deleted profile.
        assertEquals(mapOf(KURZGESAGT to "Kurzgesagt", BLUE_BROWN to "3Blue1Brown"), profiles.subscriptions)

        val history = read(ImportFixtures.freeTubeHistory, "history.db")
        val rick = history.history.getValue(RICK)
        assertEquals("the updated line", 213, rick.positionSec)
        assertEquals(1796000000000L, rick.last)
        assertEquals(1, rick.count)
        assertEquals(30, history.history.getValue(DESPACITO).positionSec)

        val playlists = read(ImportFixtures.freeTubePlaylists, "playlists.db")
        assertEquals(listOf(DESPACITO), playlists.playlists.getValue("custom:Favorites").items.keys.toList())
        assertFalse("Favorites is not Liked", playlists.playlists.containsKey(BuiltInPlaylist.LIKED.name))
        assertEquals(listOf(GANGNAM), playlists.playlists.getValue(BuiltInPlaylist.WATCH_LATER.name).items.keys.toList())

        assertEquals(mapOf("lofi" to 1765000000000L), read(ImportFixtures.freeTubeSearch, "search-history.db").searches.toMap())
        val old = read(ImportFixtures.freeTubeOldPlaylists, "freetube-playlists.db")
        assertEquals(listOf(RICK), old.playlists.getValue("custom:Old list").items.keys.toList())
    }

    @Test
    fun `a StreamShield backup is handed to the backup's own import`() {
        val c = read("""{"app":"StreamShield","format":1,"history":[{"videoId":"$RICK"}],"subscriptions":[]}""", "streamshield-backup.json")
        assertTrue(c.summary().ownBackup)
        assertTrue(c.summary().isEmpty)
    }

    @Test
    fun `damaged and unknown files are counted, what came before the damage is kept`() {
        val c = read(ImportFixtures.takeoutHistoryEn.dropLast(40), "watch-history.json")
        assertTrue(c.history.containsKey(RICK))
        assertEquals(1, c.skipped[SkipReason.UNREADABLE])
        assertEquals(1, read(byteArrayOf(1, 2, 3, 4, 5), "photo.bin").skipped[SkipReason.UNREADABLE])
    }

    @Test
    fun `a gzip-compressed tar (Takeout's tgz) is read too`() {
        val tar = java.io.ByteArrayOutputStream()
        fun entry(name: String, data: ByteArray) {
            val h = ByteArray(512)
            name.toByteArray().copyInto(h, 0)
            "%011o".format(data.size).toByteArray().copyInto(h, 124)
            h[156] = '0'.code.toByte()
            "ustar".toByteArray().copyInto(h, 257)
            tar.write(h)
            tar.write(data)
            tar.write(ByteArray((512 - data.size % 512) % 512))
        }
        entry("Takeout/YouTube and YouTube Music/subscriptions/subscriptions.csv", ImportFixtures.subscriptionsEn.toByteArray())
        entry("Takeout/YouTube and YouTube Music/videos/clip.mp4", ByteArray(3000))
        tar.write(ByteArray(1024))
        val gz = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(gz).use { it.write(tar.toByteArray()) }
        assertEquals(setOf(KURZGESAGT, VERITASIUM), read(gz.toByteArray(), "takeout.tgz").subscriptions.keys)
    }
}

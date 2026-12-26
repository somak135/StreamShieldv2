package com.example.recap

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import android.text.TextPaint
import androidx.core.content.FileProvider
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.PlayEventEntity
import com.example.data.StreamShieldDatabase
import com.example.data.VideoEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog
import java.io.File
import java.time.ZoneId

/** The Recap's picture (size, what is drawn where) and sharing it (the file, the address, the share sheet). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecapPictureTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val zone = ZoneId.of("Pacific/Auckland")
    private val unixPaths = File.separatorChar == '/'

    private fun contentUri(file: File): Uri = Uri.parse("content://${context.packageName}.share/recap/${file.name}")

    /**
     * FileProvider keeps each authority's roots in a static map, and Robolectric gives every test a
     * new cache folder while it keeps the classes: the second test to make an address got the first
     * test's folder and was refused ("Failed to find configured root"; seen on GitHub's Linux
     * runner, where these tests use the real FileProvider). An app has one cache folder, so only
     * the tests need this.
     */
    @Before
    fun forgetFileProviderRoots() {
        val cache = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null) as MutableMap<*, *>
        synchronized(cache) { cache.clear() }
        // A failure inside the controller is only a log line and a banner: keep the log in the report.
        ShadowLog.stream = System.out
    }

    private fun recap(titles: List<String> = listOf("Alpha", "Beta", "Gamma", "Delta", "Epsilon", "Zeta")): MusicRecap {
        val period = RecapPeriod.month(2026, 11)
        val (from, _) = period.range(zone)
        val songs = titles.mapIndexed { i, t -> "v$i" to RecapSongInfo("v$i", t, "UC$i", "Artist $i") }.toMap()
        val plays = titles.indices.flatMap { i -> List(titles.size - i) { RecapPlay("v$i", from + i * 1000L + it, 240) } }
        return MusicRecapRule.build(plays, songs, period, zone, from + 40L * 86_400_000)
    }

    private fun Bitmap.near(x: Int, y: Int, color: Int, tolerance: Int = 40): Boolean {
        val p = getPixel(x, y)
        return Math.abs(Color.red(p) - Color.red(color)) <= tolerance &&
            Math.abs(Color.green(p) - Color.green(color)) <= tolerance &&
            Math.abs(Color.blue(p) - Color.blue(color)) <= tolerance
    }

    @Test
    fun `story size and pixels`() {
        val r = recap()
        assertTrue(r.enough)
        val picture = RecapPicture.draw(r, cover = null, logo = RecapPicture.logo(context))
        assertEquals(1080, picture.width)
        assertEquals(1920, picture.height)
        assertEquals(Bitmap.Config.ARGB_8888, picture.config)
        // The background is dark everywhere at the edges.
        for ((x, y) in listOf(0 to 0, 1079 to 0, 0 to 1919, 1079 to 1919, 540 to 1900)) {
            val p = picture.getPixel(x, y)
            assertTrue("($x, $y) ${Integer.toHexString(p)}", Color.red(p) < 110 && Color.green(p) < 110 && Color.blue(p) < 110)
        }
        // No cover on the phone: the gradient tile, light, where the cover goes.
        val tile = picture.getPixel(330, 370)
        assertTrue(Integer.toHexString(tile), Color.red(tile) > 180)
        // Something (text) is drawn in the rows: more than the background's few colours.
        val colours = HashSet<Int>()
        for (x in 96 until 1000 step 3) for (y in 930..1000 step 3) colours += picture.getPixel(x, y)
        assertTrue("${colours.size}", colours.size > 20)
        picture.recycle()
    }

    @Test
    fun `the cover is drawn when the phone has it`() {
        val red = Bitmap.createBitmap(480, 360, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val picture = RecapPicture.draw(recap(), cover = red, logo = null)
        assertTrue(picture.near(540, 580, Color.RED))
        // Outside the cover's rounded box, the background.
        assertFalse(picture.near(300, 580, Color.RED))
        // A 4:3 thumbnail's middle square, zoomed as the Music tab does; a 16:9 one's middle square.
        assertEquals(268, RecapPicture.squareOf(red).width())
        assertEquals(180, RecapPicture.squareOf(Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)).width())
    }

    @Test
    fun `long, Japanese and Arabic titles`() {
        val long = "A very long song title that goes on and on and on so that it cannot fit in one column of the picture"
        val paint = TextPaint().apply { textSize = 40f }
        val cut = RecapPicture.fit(long, paint, 366f)
        assertTrue(cut, cut.endsWith("…"))
        assertTrue(paint.measureText(cut) <= 366f)
        assertEquals("Short", RecapPicture.fit("Short", paint, 366f))
        assertEquals("テ", RecapPicture.firstLetter("テストの歌"))
        assertEquals("É", RecapPicture.firstLetter("été"))
        assertEquals("\uD83C\uDFB5", RecapPicture.firstLetter("\uD83C\uDFB5 notes"))
        val picture = RecapPicture.draw(recap(listOf(long, "テストの歌", "أغنية تجريبية", "Ünïcödé", "x")), null, null)
        assertEquals(1080, picture.width)
    }

    @Test
    fun `share writes a png the share sheet can read`() {
        val period = RecapPeriod.month(2026, 11)
        val picture = RecapPicture.draw(recap(), null, null)
        val file = RecapShare.writeCacheFile(context, picture, period)
        assertEquals(File(File(context.cacheDir, "recap"), "StreamShield-Recap-2026-11.png"), file)
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // Through a stream closed here (Windows will not delete a file still open).
        file.inputStream().use { BitmapFactory.decodeStream(it, null, options) }
        assertEquals(1080, options.outWidth)
        assertEquals(1920, options.outHeight)
        assertEquals("image/png", options.outMimeType)
        // Another period's share keeps the first file while an app may still be reading it...
        val year = RecapShare.writeCacheFile(context, picture, RecapPeriod.year(2026))
        assertTrue(file.exists())
        assertTrue(year.exists())
        // ...and removes it once it is old; the same period's file is replaced.
        assertTrue(file.setLastModified(System.currentTimeMillis() - RecapShare.KEEP_MS - 60_000))
        assertEquals(year, RecapShare.writeCacheFile(context, picture, RecapPeriod.year(2026)))
        assertFalse(file.exists())
        assertTrue(year.exists())

        // The app's FileProvider makes the address; it compares paths with "/", so not on a Windows PC.
        val uri = if (unixPaths) RecapShare.uriFor(context, year) else contentUri(year)
        assertEquals("content", uri.scheme)
        assertEquals(context.packageName + ".share", uri.authority)
        val chooser = RecapShare.shareIntent(uri)
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        assertEquals("Share your Recap", chooser.getCharSequenceExtra(Intent.EXTRA_TITLE).toString())
        @Suppress("DEPRECATION")
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("image/png", send.type)
        @Suppress("DEPRECATION")
        assertEquals(uri, send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(uri, send.clipData!!.getItemAt(0).uri)
        // Another app reads the picture through the address.
        if (unixPaths) context.contentResolver.openInputStream(uri)!!.use { assertTrue(it.readBytes().size > 1000) }

        // Removed at a later start once old.
        RecapShare.cleanUp(context, now = year.lastModified() + RecapShare.KEEP_MS / 2)
        assertTrue(year.exists())
        RecapShare.cleanUp(context, now = year.lastModified() + RecapShare.KEEP_MS + 1)
        assertFalse(year.exists())
    }

    @Test
    fun `the controller's share`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java).allowMainThreadQueries().build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val period = RecapPeriod.month(2026, 11)
            val (from, _) = period.range(zone)
            db.libraryDao().upsertVideos((0 until 3).map { VideoEntity("song$it", "Song $it", "UC$it", "Artist $it", 240, 0L, true, 0L) })
            repeat(12) { db.offlineDao().insertPlay(PlayEventEntity(videoId = "song${it % 3}", startedAt = from + it, listenedSec = 200, durationSec = 240, completed = false, isMusic = true)) }
            val banners = ArrayList<String>()
            val c = RecapController(
                context, db.offlineDao(), db.libraryDao(), scope,
                dismissed = { "" }, saveDismissed = {}, showBanner = { banners += it },
                clock = { from + 40L * 86_400_000 }, zone = { zone },
                uriFor = { file -> if (unixPaths) RecapShare.uriFor(context, file) else contentUri(file) }
            )
            c.open(period)
            withTimeout(5000) { c.screen.first { it?.recap != null } }
            val shared = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(15_000) { c.shareRequests.first() } }
            c.share()
            // The image loader's cache look-up runs on the main thread, which is this test's.
            withTimeout(15_000) {
                while (!shared.isCompleted) {
                    // A failed picture shows a banner and never asks for the share sheet: say why at once.
                    assertTrue(banners.toString(), banners.isEmpty())
                    shadowOf(Looper.getMainLooper()).idle()
                    delay(10)
                }
            }
            val intent = shared.await()
            assertEquals(Intent.ACTION_CHOOSER, intent.action)
            @Suppress("DEPRECATION")
            val stream = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            assertNotNull(stream)
            assertTrue(stream.toString(), stream.toString().endsWith("StreamShield-Recap-2026-11.png"))
            withTimeout(5000) { c.screen.first { it?.working == false } }
            assertTrue(banners.toString(), banners.isEmpty())
            // Not enough listening: nothing to share.
            c.select(RecapPeriod.month(2026, 10))
            withTimeout(5000) { c.screen.first { it?.recap != null && it.period.month == 10 } }
            c.share()
            assertFalse(c.screen.value!!.working)
        } finally {
            scope.cancel()
            db.close()
        }
    }
}

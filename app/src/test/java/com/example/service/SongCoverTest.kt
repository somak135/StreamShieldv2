package com.example.service

import android.app.Application
import android.app.Notification
import android.content.Intent
import android.graphics.Bitmap
import android.os.Looper
import android.support.v4.media.MediaMetadataCompat
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Collections

/**
 * The song's cover ([SongCover]): loaded once per song, the newest song's wins, small enough for
 * Binder; and the playback service puts it in the session's metadata and the notification for a
 * song, never for a video.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SongCoverTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() = SongCover.resetForTest()

    @After
    fun tearDown() = SongCover.resetForTest()

    private fun request(id: String, art: String = "") = CoverRule.request(id, art, null)!!

    @Test
    fun `a slow cover of the song before never replaces the current one`() = runBlocking<Unit> {
        val slow = CompletableDeferred<Bitmap?>()
        SongCover.fetcher = { _, source -> if ("songAAAAAAA" in source) slow.await() else Bitmap.createBitmap(480, 360, Bitmap.Config.ARGB_8888) }
        val kept = Collections.synchronizedList(mutableListOf<String>())
        SongCover.addListener { kept += it }
        val loadA = SongCover.load(app, request("songAAAAAAA"))!!
        val loadB = SongCover.load(app, request("songBBBBBBB"))!!
        loadB.join()
        val coverB = SongCover.sessionBitmapFor("songBBBBBBB")
        assertNotNull(coverB)
        // The first song's picture comes after all: dropped.
        slow.complete(Bitmap.createBitmap(480, 360, Bitmap.Config.ARGB_8888))
        loadA.join()
        assertSame(coverB, SongCover.sessionBitmapFor("songBBBBBBB"))
        assertNull(SongCover.sessionBitmapFor("songAAAAAAA"))
        assertEquals(listOf("songBBBBBBB"), kept.toList())
        // Each song's picture is asked for once.
        assertNull(SongCover.load(app, request("songBBBBBBB")))
    }

    @Test
    fun `the page's artwork replaces the plain thumbnail, never the other way round`() = runBlocking<Unit> {
        val art = "https://yt3.googleusercontent.com/abc=w544-h544-l90-rj"
        val asked = Collections.synchronizedList(mutableListOf<String>())
        SongCover.fetcher = { _, source ->
            asked += source
            if (source == art) Bitmap.createBitmap(544, 544, Bitmap.Config.ARGB_8888) else Bitmap.createBitmap(480, 360, Bitmap.Config.ARGB_8888)
        }
        SongCover.load(app, request("songBBBBBBB"))!!.join()
        assertEquals(270, SongCover.sessionBitmapFor("songBBBBBBB")!!.width)
        SongCover.load(app, request("songBBBBBBB", art))!!.join()
        assertEquals(SongCover.SESSION_PX, SongCover.sessionBitmapFor("songBBBBBBB")!!.width)
        // The widget asking again without the artwork changes nothing.
        assertNull(SongCover.load(app, request("songBBBBBBB")))
        assertEquals(2, asked.size)
    }

    @Test
    fun `a source that does not load gives way to the next`() = runBlocking<Unit> {
        val art = "https://yt3.googleusercontent.com/abc=w544-h544-l90-rj"
        SongCover.fetcher = { _, source -> if (source == art) null else Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888) }
        SongCover.load(app, request("songBBBBBBB", art))!!.join()
        assertEquals(180, SongCover.sessionBitmapFor("songBBBBBBB")!!.width)
    }

    @Test
    fun `the cover is a small square, the widget's at its own size`() = runBlocking<Unit> {
        SongCover.fetcher = { _, _ -> Bitmap.createBitmap(853, 480, Bitmap.Config.ARGB_8888) }
        SongCover.load(app, request("songBBBBBBB", "https://i.ytimg.com/vi/songBBBBBBB/hq720.jpg"))!!.join()
        val session = SongCover.sessionBitmapFor("songBBBBBBB")!!
        assertEquals(480, session.width)
        assertEquals(480, session.height)
        assertEquals(Bitmap.Config.RGB_565, session.config)
        assertTrue("session cover ${session.byteCount} bytes", session.byteCount <= 512 * 1024)
        val widget = SongCover.widgetBitmapFor("songBBBBBBB")!!
        assertEquals(SongCover.WIDGET_PX, widget.width)
        assertEquals(SongCover.WIDGET_PX, widget.height)
        // A large cover is made smaller, never past SESSION_PX.
        SongCover.fetcher = { _, _ -> Bitmap.createBitmap(1024, 1024, Bitmap.Config.ARGB_8888) }
        SongCover.load(app, request("songCCCCCCC"))!!.join()
        assertEquals(SongCover.SESSION_PX, SongCover.sessionBitmapFor("songCCCCCCC")!!.width)
        assertTrue(SongCover.sessionBitmapFor("songCCCCCCC")!!.byteCount < 1024 * 1024)
    }

    // ---- the playback service ------------------------------------------------------------

    private fun update(id: String, art: String = "", title: String = "A song"): Intent =
        Intent(app, BackgroundPlaybackService::class.java)
            .setAction(BackgroundPlaybackService.ACTION_UPDATE)
            .putExtra(BackgroundPlaybackService.EXTRA_TITLE, title)
            .putExtra("extra_artist", "Artist")
            .putExtra("extra_duration", 200)
            .putExtra("extra_playing", true)
            .putExtra(BackgroundPlaybackService.EXTRA_COVER_ID, id)
            .putExtra(BackgroundPlaybackService.EXTRA_COVER_ART, art)

    /** What the service gave its session (Robolectric's session does not hand it back). */
    private fun BackgroundPlaybackService.metadata(): MediaMetadataCompat? = lastMetadata

    @Test
    fun `a song's session and notification carry its cover, a video's none`() {
        val cover = Bitmap.createBitmap(SongCover.SESSION_PX, SongCover.SESSION_PX, Bitmap.Config.RGB_565)
        SongCover.putForTest("songBBBBBBB", cover)
        val controller = Robolectric.buildService(BackgroundPlaybackService::class.java).create()
        val service = controller.get()
        try {
            service.onStartCommand(update("songBBBBBBB"), 0, 1)
            shadowOf(Looper.getMainLooper()).idle()
            val song = service.metadata()!!
            assertEquals("A song", song.getString(MediaMetadataCompat.METADATA_KEY_TITLE))
            assertNotNull(song.getBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART))
            assertNotNull(song.getBitmap(MediaMetadataCompat.METADATA_KEY_ART))
            val notification = shadowOf(service).lastForegroundNotification
            assertNotNull(notification.extras.get(Notification.EXTRA_LARGE_ICON) ?: notification.getLargeIcon())

            // A video: no picture, as before.
            service.onStartCommand(update("", title = "A video"), 0, 2)
            shadowOf(Looper.getMainLooper()).idle()
            val video = service.metadata()!!
            assertEquals("A video", video.getString(MediaMetadataCompat.METADATA_KEY_TITLE))
            assertNull(video.getBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART))
            assertNull(video.getBitmap(MediaMetadataCompat.METADATA_KEY_ART))
            assertNull(shadowOf(service).lastForegroundNotification.getLargeIcon())
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `a cover arriving later updates the session once`() {
        val gate = CompletableDeferred<Bitmap?>()
        val asked = Collections.synchronizedList(mutableListOf<String>())
        SongCover.fetcher = { _, source -> asked += source; gate.await() }
        val art = "https://yt3.googleusercontent.com/abc=w544-h544-l90-rj"
        val controller = Robolectric.buildService(BackgroundPlaybackService::class.java).create()
        val service = controller.get()
        try {
            service.onStartCommand(update("songDDDDDDD", art), 0, 1)
            shadowOf(Looper.getMainLooper()).idle()
            assertNull(service.metadata()!!.getBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART))
            // Steady updates meanwhile ask for nothing more.
            service.onStartCommand(update("songDDDDDDD", art), 0, 2)
            gate.complete(Bitmap.createBitmap(544, 544, Bitmap.Config.ARGB_8888))
            val until = System.currentTimeMillis() + 5_000
            while (System.currentTimeMillis() < until && service.metadata()?.getBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART) == null) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            val shown = service.metadata()!!.getBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART)
            assertNotNull(shown)
            assertEquals(SongCover.SESSION_PX, shown!!.width)
            assertEquals(listOf(art), asked.toList())
            assertNotNull(shadowOf(service).lastForegroundNotification.getLargeIcon())
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `the page's artwork arriving in a later update replaces a thumbnail already kept`() {
        val art = "https://yt3.googleusercontent.com/abc=w544-h544-l90-rj"
        SongCover.fetcher = { _, source ->
            if (source == art) Bitmap.createBitmap(544, 544, Bitmap.Config.ARGB_8888) else Bitmap.createBitmap(480, 360, Bitmap.Config.ARGB_8888)
        }
        // The widget (or the first update, before the page had the player response) kept the
        // plain thumbnail's cover.
        runBlocking { SongCover.load(app, request("songFFFFFFF"))!!.join() }
        val controller = Robolectric.buildService(BackgroundPlaybackService::class.java).create()
        val service = controller.get()
        try {
            service.onStartCommand(update("songFFFFFFF"), 0, 1)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(270, service.metadata()!!.getBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART)!!.width)
            service.onStartCommand(update("songFFFFFFF", art), 0, 2)
            val until = System.currentTimeMillis() + 5_000
            while (System.currentTimeMillis() < until &&
                service.metadata()?.getBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART)?.width != SongCover.SESSION_PX
            ) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            assertEquals(SongCover.SESSION_PX, service.metadata()!!.getBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART)!!.width)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `a cover arriving after the service stopped does not bring the notification back`() {
        val gate = CompletableDeferred<Bitmap?>()
        SongCover.fetcher = { _, _ -> gate.await() }
        val controller = Robolectric.buildService(BackgroundPlaybackService::class.java).create()
        val service = controller.get()
        service.onStartCommand(update("songEEEEEEE"), 0, 1)
        shadowOf(Looper.getMainLooper()).idle()
        controller.destroy()
        gate.complete(Bitmap.createBitmap(480, 360, Bitmap.Config.ARGB_8888))
        val until = System.currentTimeMillis() + 2_000
        while (System.currentTimeMillis() < until && SongCover.sessionBitmapFor("songEEEEEEE") == null) Thread.sleep(10)
        shadowOf(Looper.getMainLooper()).idle()
        assertNotNull(SongCover.sessionBitmapFor("songEEEEEEE"))
        val manager = app.getSystemService(android.app.NotificationManager::class.java)
        assertTrue(shadowOf(manager).activeNotifications.none { it.id == BackgroundPlaybackService.NOTIFICATION_ID })
    }
}

package com.example.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.example.data.WebVideoState
import com.example.data.thumbnailUrl
import com.example.download.OfflineStorage
import com.example.ui.components.MiniPlayer
import com.example.ui.components.miniPlayerPicture
import com.example.ui.components.rememberMiniPlayerPicture
import com.example.service.CoverRule
import com.example.service.SongCover
import kotlinx.coroutines.runBlocking
import com.example.ui.screens.DownloadedLine
import com.example.ui.screens.songImage
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A download's picture in the mini-player comes from the phone (its saved picture, else the cover
 * loaded for the notification), so it shows offline; and the downloads player's "downloaded" tick
 * is grey, not green (monochrome).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class DownloadPictureTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val song = WebVideoState(videoId = "songAAAAAAA", url = "offline:7", title = "A song", category = "Music")
    private val video = WebVideoState(videoId = "videoAAAAAA", url = "offline:8", title = "A video")

    /** Idles the main thread until [done] (the work runs on IO and SongCover's thread). */
    private fun settleUntil(done: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (true) {
            compose.waitForIdle()
            if (done()) return
            assertTrue("condition not met in 5 s", System.currentTimeMillis() < until)
            Thread.sleep(20)
        }
    }

    @Test
    fun `a download's picture is its saved file, then the cover, then YouTube's`() {
        val file = java.io.File("thumbs/songAAAAAAA.jpg")
        val cover = Bitmap.createBitmap(4, 4, Bitmap.Config.RGB_565)
        assertSame(file, miniPlayerPicture(song, file, cover))
        assertSame(cover, miniPlayerPicture(song, null, cover))
        assertEquals(thumbnailUrl(song.videoId), miniPlayerPicture(song, null, null))
        assertSame(file, miniPlayerPicture(video, file, null))
        // Not a download: YouTube's pictures, whatever files there are.
        val page = WebVideoState(videoId = "pageAAAAAAA", url = "https://music.youtube.com/watch?v=pageAAAAAAA")
        assertEquals(songImage(page.videoId), miniPlayerPicture(page, file, cover))
        val web = WebVideoState(videoId = "webAAAAAAAA", url = "https://m.youtube.com/watch?v=webAAAAAAAA")
        assertEquals(thumbnailUrl(web.videoId), miniPlayerPicture(web, file, cover))
    }

    @Test
    fun `a downloaded song shows a square cover, a downloaded video a 16 by 9 picture`() {
        val app = compose.activity
        OfflineStorage.thumbnailFile(app, song.videoId).writeBytes(ByteArray(16))
        var shown by mutableStateOf(song)
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                MiniPlayer(video = shown, onExpand = {}, onTogglePlay = {}, onNext = {}, onClose = {})
            }
        }
        compose.onNodeWithTag("mini_player_cover", useUnmergedTree = true).assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
        compose.runOnUiThread { shown = video }
        compose.onNodeWithTag("mini_player_thumbnail", useUnmergedTree = true).assertWidthIsEqualTo(96.dp).assertHeightIsEqualTo(54.dp)
    }

    @Test
    fun `a cover kept after the bar is drawn shows, an empty saved file does not`() {
        val app = compose.activity
        SongCover.resetForTest()
        try {
            // A download whose picture was not saved (an empty file left by a failed write).
            val id = "coverAAAAAA"
            OfflineStorage.thumbnailFile(app, id).writeBytes(ByteArray(0))
            val download = WebVideoState(videoId = id, url = "offline:9", title = "A song", category = "Music")
            var model: Any? = null
            var shown by mutableStateOf(download)
            compose.setContent { model = rememberMiniPlayerPicture(shown) }
            compose.waitForIdle()
            assertEquals(thumbnailUrl(id), model)
            // The notification's cover arrives later; the bar takes it without a new state report.
            val bitmap = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888)
            SongCover.fetcher = { _, _ -> bitmap }
            runBlocking { SongCover.load(app, CoverRule.request(id, "", null))?.join() }
            org.junit.Assert.assertNotNull("cover kept", SongCover.sessionBitmapFor(id))
            settleUntil { model is Bitmap }
            assertSame(SongCover.sessionBitmapFor(id), model)
            // Once the picture is saved, the next download that opens uses its file.
            val next = WebVideoState(videoId = "savedAAAAAA", url = "offline:10", title = "Next", category = "Music")
            val file = OfflineStorage.thumbnailFile(app, next.videoId).apply { writeBytes(ByteArray(16)) }
            compose.runOnUiThread { shown = next }
            settleUntil { model is java.io.File }
            assertEquals(file.absolutePath, (model as java.io.File).absolutePath)
        } finally {
            SongCover.resetForTest()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the downloaded tick is grey in both themes`() {
        var dark by mutableStateOf(true)
        compose.setContent {
            MyApplicationTheme(darkTheme = dark) {
                Box(modifier = Modifier.background(if (dark) Color.Black else Color(0xFFFCFAF4))) {
                    DownloadedLine("Channel")
                }
            }
        }
        for (theme in listOf(true, false)) {
            compose.runOnUiThread { dark = theme }
            compose.waitForIdle()
            val root = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            compose.runOnUiThread { root.draw(android.graphics.Canvas(bitmap)) }
            val r = compose.onNodeWithTag("offline_downloaded").fetchSemanticsNode().boundsInWindow
            var drawn = 0
            var coloured = 0
            for (x in r.left.toInt() until r.right.toInt()) for (y in r.top.toInt() until r.bottom.toInt()) {
                val c = Color(bitmap.getPixel(x, y))
                val spread = maxOf(c.red, c.green, c.blue) - minOf(c.red, c.green, c.blue)
                if (spread > 0.12f) coloured++
                val bg = if (theme) Color.Black else Color(0xFFFCFAF4)
                if (kotlin.math.abs(c.red - bg.red) + kotlin.math.abs(c.green - bg.green) + kotlin.math.abs(c.blue - bg.blue) > 0.3f) drawn++
            }
            assertTrue("the tick and words are drawn (dark=$theme)", drawn > 20)
            assertEquals("no coloured pixel (dark=$theme)", 0, coloured)
        }
    }
}

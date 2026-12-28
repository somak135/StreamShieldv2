package com.example.offline

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Volume levelling of saved songs ([SongLoudness]). The samples are real player answers trimmed
 * to the loudness fields (no stream addresses): an iOS answer (target -14, as NewPipe's VISIONOS
 * client is iOS-like) and YouTube Music's own (WEB_REMIX, target -7), whose page played the song
 * at volume 0.8166 in the app's WebView (27 Dec 2026).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SongLoudnessTest {

    private fun sample(name: String): String =
        javaClass.getResource("/volume/$name")!!.readText()

    @Test
    fun volumeIsQuieterAboveTheTargetAndNeverBoosted() {
        assertEquals(1f, SongLoudness.volumeFor(null), 0f)
        assertEquals(1f, SongLoudness.volumeFor(0.0), 0f)
        assertEquals(1f, SongLoudness.volumeFor(-3.46), 0f)
        assertEquals(1f, SongLoudness.volumeFor(-40.0), 0f)
        assertEquals(1f, SongLoudness.volumeFor(Double.NaN), 0f)
        assertEquals(0.8166f, SongLoudness.volumeFor(1.76), 0.0005f)
        assertEquals(0.5012f, SongLoudness.volumeFor(6.0), 0.0005f)
        assertEquals(0.1f, SongLoudness.volumeFor(20.0), 0.0005f)
    }

    @Test
    fun youTubeMusicAnswerGivesThePagesVolume() {
        val (id, reading) = SongLoudness.parse(sample("web_remix_player_YJVmu6yttiw.json"))!!
        assertEquals("YJVmu6yttiw", id)
        assertEquals(-5.24, reading.overall!!, 1e-6)
        // The Opus format has only loudnessDb: absolute = loudnessDb + the answer's target.
        assertEquals(-5.24, reading.byItag[251]!!, 1e-5)
        assertEquals(1.76, reading.loudnessDb(251)!!, 1e-5)
        assertEquals(0.8166f, SongLoudness.volumeFor(reading.loudnessDb(251)), 0.0005f)
    }

    @Test
    fun iosAnswerIsReadAgainstYouTubeMusicsTarget() {
        val (id, reading) = SongLoudness.parse(sample("ios_player_OPf0YbXqDm0.json"))!!
        assertEquals("OPf0YbXqDm0", id)
        // iOS says loudnessDb 3.54 (target -14); YouTube Music's page said -3.46 (target -7).
        assertEquals(-10.46, reading.absoluteLkfs(140)!!, 1e-6)
        assertEquals(-3.46, reading.loudnessDb(140)!!, 1e-6)
        // Opus (251) is not in an iOS answer: the video's value stands in.
        assertEquals(-3.46, reading.loudnessDb(251)!!, 1e-6)
        assertEquals(-3.46, reading.loudnessDb(null)!!, 1e-6)
        assertEquals(1f, SongLoudness.volumeFor(reading.loudnessDb(251)), 0f)
        // Video formats are not read.
        assertNull(reading.byItag[137])
    }

    @Test
    fun answersWithoutLoudnessGiveNothing() {
        val botCheck = """{"playabilityStatus":{"status":"LOGIN_REQUIRED","reason":"Sign in to confirm you're not a bot"}}"""
        assertNull(SongLoudness.parse(botCheck))
        assertNull(SongLoudness.parse("""{"videoDetails":{"videoId":"OPf0YbXqDm0"},"playerConfig":{}}"""))
        assertNull(SongLoudness.parse("not json"))
        // Only loudnessDb, without the answer's target: not comparable, so not used.
        assertNull(SongLoudness.parse("""{"videoDetails":{"videoId":"OPf0YbXqDm0"},"playerConfig":{"audioConfig":{"loudnessDb":3.0}}}"""))
    }

    @Test
    fun itagIsReadFromTheStreamAddress() {
        assertEquals(251, SongLoudness.itagOf("https://rr1---sn.googlevideo.com/videoplayback?expire=1&itag=251&source=youtube"))
        assertEquals(140, SongLoudness.itagOf("https://x/opus?itag=140"))
        assertNull(SongLoudness.itagOf("https://x/videoplayback?xitag=251"))
        assertNull(SongLoudness.itagOf(null))
    }

    @Test
    fun captureReadsOnlyWatchedSongsAndMergesTwoAnswers() {
        val path = "/youtubei/v1/player"
        val ios = sample("ios_player_OPf0YbXqDm0.json")
        val sent = """{"context":{},"videoId":"OPf0YbXqDm0"}""".toByteArray()
        // Nothing watched: nothing kept (taken before watch(), which would forget it).
        SongLoudness.Capture.onPlayerAnswer(path, sent, ios)
        assertNull(SongLoudness.Capture.take("OPf0YbXqDm0"))
        SongLoudness.Capture.watch("OPf0YbXqDm0")
        // Another path: ignored. Its answer (YouTube Music's own for this id) has other loudness,
        // which would show in the reading below if it were read.
        val otherAnswer = sample("web_remix_player_YJVmu6yttiw.json").replace("YJVmu6yttiw", "OPf0YbXqDm0")
        SongLoudness.Capture.onPlayerAnswer("/youtubei/v1/next", sent, otherAnswer)
        // Another request, another video: ignored.
        SongLoudness.Capture.onPlayerAnswer(path, """{"videoId":"YJVmu6yttiw"}""".toByteArray(), sample("web_remix_player_YJVmu6yttiw.json"))
        // NewPipe's two answers: the first with loudness, the second an error.
        SongLoudness.Capture.onPlayerAnswer(path, sent, ios)
        SongLoudness.Capture.onPlayerAnswer(path, sent, """{"playabilityStatus":{"status":"UNPLAYABLE"}}""")
        val reading = SongLoudness.Capture.take("OPf0YbXqDm0")!!
        assertEquals(-10.46, reading.overall!!, 1e-6)
        assertEquals(setOf(139, 140), reading.byItag.keys)
        // Taken once; and no longer watched.
        assertNull(SongLoudness.Capture.take("OPf0YbXqDm0"))
        SongLoudness.Capture.onPlayerAnswer(path, sent, ios)
        assertNull(SongLoudness.Capture.take("OPf0YbXqDm0"))
    }

    @Test
    fun cachedSongsCarryTheirVolume() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob())
        try {
            val cache = UpNextCache(context, scope)
            val dir = File(context.cacheDir, "loud").apply { mkdirs() }
            val loud = File(dir, "a.webm").apply { writeBytes(ByteArray(10)) }
            val unknown = File(dir, "b.webm").apply { writeBytes(ByteArray(10)) }
            cache.putForTests(QueueSong("aaaaaaaaaaa", "A", "X", "", 200), loud, loudnessDb = 1.76)
            cache.putForTests(QueueSong("bbbbbbbbbbb", "B", "Y", "", 200), unknown)
            val (db, volume) = cache.levelling("aaaaaaaaaaa")!!
            assertEquals(1.76, db, 0.0)
            assertEquals(0.8166f, volume, 0.0005f)
            assertNull(cache.levelling("bbbbbbbbbbb"))
            assertNull(cache.levelling("ccccccccccc"))
        } finally {
            scope.cancel()
        }
    }
}

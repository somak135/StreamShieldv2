package com.example.download

import com.example.data.OfflineItemEntity
import com.example.data.OfflineOrigin
import com.example.data.OfflineStatus
import com.example.diagnostics.DataUsage
import com.example.diagnostics.MusicAudio
import com.example.ui.components.defaultOptionKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Which audio songs are saved in (the owner's "free audio quality", 27 Dec 2026). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AudioChoiceTest {

    private val aac = AudioCandidate("https://x/aac?itag=140", 130_000, "mp4a.40.2", Container.MP4, original = true)
    private val opus = AudioCandidate("https://x/opus?itag=251", 138_000, "opus", Container.WEBM, original = true)
    private val opusLow = AudioCandidate("https://x/opus?itag=250", 70_000, "opus", Container.WEBM, original = true)
    private val dubbedOpus = AudioCandidate("https://x/dub?itag=251", 150_000, "opus", Container.WEBM, original = false)

    @Test
    fun opusChoiceTakesTheBestOriginalOpus() {
        val plan = StreamChoice.audioPlan(listOf(aac, opusLow, opus, dubbedOpus), AudioChoice.OPUS)!!
        assertEquals(opus, plan.audio)
        assertEquals(Container.WEBM, plan.container)
        assertEquals("Opus · 138 kbps", plan.label)
    }

    @Test
    fun aacChoiceTakesAac() {
        val plan = StreamChoice.audioPlan(listOf(opus, aac), AudioChoice.AAC)!!
        assertEquals(aac, plan.audio)
        assertEquals(Container.MP4, plan.container)
        assertEquals("AAC · 130 kbps", plan.label)
    }

    @Test
    fun eachChoiceFallsBackToTheOther() {
        assertEquals(aac, StreamChoice.audioPlan(listOf(aac), AudioChoice.OPUS)!!.audio)
        assertEquals(opus, StreamChoice.audioPlan(listOf(opus), AudioChoice.AAC)!!.audio)
        assertNull(StreamChoice.audioPlan(emptyList(), AudioChoice.OPUS))
    }

    @Test
    fun theSheetOffersOnlyFormatsTheVideoHas() {
        assertNull(StreamChoice.exactAudioPlan(listOf(aac), AudioChoice.OPUS))
        assertEquals(opus, StreamChoice.exactAudioPlan(listOf(aac, opus), AudioChoice.OPUS)!!.audio)
    }

    @Test
    fun savedCopiesUseOpus() {
        assertEquals(opus, StreamChoice.cachePlan(listOf(aac, opus))!!.audio)
        assertEquals(aac, StreamChoice.cachePlan(listOf(aac))!!.audio)
    }

    @Test
    fun choiceIsStoredInTheRowsTargetHeight() {
        assertEquals(AudioChoice.AAC, AudioChoice.fromStored(0))   // every row made before
        assertEquals(AudioChoice.OPUS, AudioChoice.fromStored(AudioChoice.OPUS.stored))
        assertEquals(AudioChoice.AAC, AudioChoice.fromStored(AudioChoice.AAC.stored))
    }

    @Test
    fun smartDownloadsAreOpusManualOnesWhatTheSheetChose() {
        assertEquals(AudioChoice.OPUS, OfflineDownloader.audioChoiceOf(row(OfflineOrigin.SMART, 0)))
        assertEquals(AudioChoice.AAC, OfflineDownloader.audioChoiceOf(row(OfflineOrigin.MANUAL, 0)))
        assertEquals(AudioChoice.OPUS, OfflineDownloader.audioChoiceOf(row(OfflineOrigin.MANUAL, AudioChoice.OPUS.stored)))
    }

    @Test
    fun opusIsPreferredFromAndroid10() {
        assertEquals(AudioChoice.AAC, AudioChoice.preferred(28))
        assertEquals(AudioChoice.OPUS, AudioChoice.preferred(29))
    }

    @Test
    fun oggFilesAreDotOpus() {
        assertEquals("opus", OfflineStorage.extension(Container.OGG, audioOnly = true))
        assertEquals("audio/ogg", OfflineStorage.mimeType(Container.OGG, audioOnly = true))
        assertEquals("webm", OfflineStorage.extension(Container.WEBM, audioOnly = true))
    }

    @Test
    fun oggNameFollowsWhatAndroidKnows() {
        assertEquals("opus" to "audio/ogg", OfflineStorage.publicOggName("audio/ogg"))
        assertEquals("opus" to "audio/opus", OfflineStorage.publicOggName("audio/opus"))
        // An Android that does not know ".opus" would rename "Title.opus" to "Title.opus.ogg".
        assertEquals("ogg" to "audio/ogg", OfflineStorage.publicOggName(null))
    }

    @Test
    fun oggFileMustReadBackAsTheSameOpus() {
        assertTrue(MediaRemuxer.opusLooksRight(1, "audio/opus", 188_000_000L, 188_020_000L))
        assertTrue(MediaRemuxer.opusLooksRight(1, "audio/opus", 188_000_000L, -1L))
        assertFalse(MediaRemuxer.opusLooksRight(0, "", -1L, 188_000_000L))
        assertFalse(MediaRemuxer.opusLooksRight(1, "audio/vorbis", 188_000_000L, 188_000_000L))
        assertFalse(MediaRemuxer.opusLooksRight(2, "audio/opus", 188_000_000L, 188_000_000L))
        assertFalse(MediaRemuxer.opusLooksRight(1, "audio/opus", 0L, 188_000_000L))
        assertFalse(MediaRemuxer.opusLooksRight(1, "audio/opus", 120_000_000L, 188_000_000L))
    }

    @Test
    fun sheetPreselectsTheFirstChoice() {
        val options = listOf(
            QualityOption(0, AudioChoice.OPUS.label, 1, AudioChoice.OPUS),
            QualityOption(0, AudioChoice.AAC.label, 1, AudioChoice.AAC),
            QualityOption(1080, "1080p", 1),
            QualityOption(720, "720p", 1),
            QualityOption(360, "360p", 1)
        )
        assertEquals(AudioChoice.preferred().let { "audio_" + it.name.lowercase() }, defaultOptionKey(options, isMusic = true))
        assertEquals("720", defaultOptionKey(options, isMusic = false))
        assertEquals("360", defaultOptionKey(options.filter { it.height != 720 && it.height != 1080 }, isMusic = false))
        assertEquals("audio_aac", defaultOptionKey(options.filter { it.audio != AudioChoice.OPUS }, isMusic = true))
    }

    @Test
    fun diagnosticsLines() {
        assertEquals("Opus 251, ~138 kbps", MusicAudio.line("251|opus|138"))
        assertEquals("AAC 140, ~130 kbps", MusicAudio.line("140|mp4a|130"))
        assertEquals("Opus 251", MusicAudio.line("251|opus|0"))
        assertNull(MusicAudio.line(""))
        assertEquals("app downloads 1.5 MB, pages and the rest 20 MB", DataUsage.line(1_572_864, 1_572_864 + 20L * 1024 * 1024))
        assertEquals("app downloads 0.0 MB, pages and the rest ?", DataUsage.line(0, -1))
    }

    @Test
    fun diagnosticsShowMusicAudioAndData() {
        val items = com.example.ui.screens.diagnosticItems(
            lastStart = null, musicAudio = "Opus 251, ~138 kbps", dataUsage = "app downloads 1.5 MB, pages and the rest 20 MB"
        )
        val values = items.filterIsInstance<com.example.ui.screens.DiagnosticItem.Value>().associate { it.label to it.value }
        assertEquals("Opus 251, ~138 kbps", values["Music audio"])
        assertEquals("app downloads 1.5 MB, pages and the rest 20 MB", values["Data this session"])
        val none = com.example.ui.screens.diagnosticItems(lastStart = null)
        assertNull(none.filterIsInstance<com.example.ui.screens.DiagnosticItem.Value>().firstOrNull { it.label == "Music audio" })
    }

    @Test
    fun thePagesAudioReportIsRead() {
        val state = com.example.browser.BrowserController.parseState(org.json.JSONObject("""{"videoId":"abc","aud":"251|opus|138"}"""))!!
        assertEquals("251|opus|138", state.musicAudio)
    }

    private fun row(origin: OfflineOrigin, targetHeight: Int) = OfflineItemEntity(
        id = "v:a", videoId = "v", title = "", channelId = "", channelName = "", durationSec = 0, isMusic = true,
        audioOnly = true, targetHeight = targetHeight, qualityLabel = "", origin = origin.name,
        status = OfflineStatus.QUEUED.name, totalBytes = 0, downloadedBytes = 0, location = "", mimeType = "",
        error = "", createdAt = 0, completedAt = 0, smartSection = "", smartRank = 0
    )
}

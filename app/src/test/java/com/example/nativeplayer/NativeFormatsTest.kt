package com.example.nativeplayer

import com.example.data.NetworkKind
import com.example.data.VideoQuality
import com.example.download.AudioCandidate
import com.example.download.Container
import com.example.download.VideoCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The native player's streams: height by the quality rule, hardware codecs first, original Opus sound. */
class NativeFormatsTest {
    private fun v(height: Int, codec: String, fps: Int = 30, bitrate: Int = height * 1000, videoOnly: Boolean = true) = VideoCandidate(
        url = "https://v/$height/$codec/$fps", height = height, fps = fps, codec = codec, bitrate = bitrate,
        container = if (codec.startsWith("avc")) Container.MP4 else Container.WEBM, videoOnly = videoOnly
    )

    private fun a(codec: String, bitrate: Int, original: Boolean = true) = AudioCandidate(
        url = "https://a/$codec/$bitrate/$original", bitrate = bitrate, codec = codec,
        container = if (codec == "opus") Container.WEBM else Container.MP4, original = original
    )

    private val hwVp9 = HwDecoders(vp9 = true, av1 = false)
    private val noHw = HwDecoders(vp9 = false, av1 = false)
    private val hwAll = HwDecoders(vp9 = true, av1 = true)
    private val audios = listOf(a("mp4a.40.2", 129_000), a("opus", 135_000), a("opus", 160_000, original = false))

    private val ladder = listOf(
        v(2160, "vp9"), v(1440, "vp9"),
        v(1080, "avc1.640028"), v(1080, "vp9"), v(1080, "vp9", fps = 60), v(1080, "av01.0.08M.08"), v(1080, "vp09.02.40.10"),
        v(720, "avc1.4d401f"), v(720, "vp9"), v(480, "vp9"), v(480, "avc1.4d401e"), v(360, "avc1.42001E", videoOnly = false)
    )

    private fun plan(videos: List<VideoCandidate>, target: Int, hw: HwDecoders = hwVp9): NativePlan {
        val c = NativeFormats.choose(videos, audios, target, hw)
        assertTrue("a plan: $c", c is NativeFormats.FormatChoice.Plan)
        return (c as NativeFormats.FormatChoice.Plan).plan
    }

    @Test
    fun autoIsAFixedHeightPerNetwork() {
        assertEquals(1080, NativeFormats.targetHeight(VideoQuality.AUTO, VideoQuality.AUTO, NetworkKind.WIFI))
        assertEquals(480, NativeFormats.targetHeight(VideoQuality.AUTO, VideoQuality.AUTO, NetworkKind.MOBILE))
        assertEquals(720, NativeFormats.targetHeight(VideoQuality.P720, VideoQuality.P144, NetworkKind.WIFI))
        assertEquals(144, NativeFormats.targetHeight(VideoQuality.P720, VideoQuality.P144, NetworkKind.MOBILE))
    }

    @Test
    fun theHighestHeightAtOrBelowTheTarget() {
        assertEquals(1080, plan(ladder, 1080).video.height)
        assertEquals(720, plan(ladder, 900).video.height)
        assertEquals(480, plan(ladder, 480).video.height)
        // Nothing low enough: the lowest it has (a 144p choice on a video starting at 480p).
        assertEquals(480, plan(ladder, 144).video.height)
    }

    @Test
    fun vp9WithAHardwareDecoderThenH264() {
        val p = plan(ladder, 1080, hwVp9)
        assertEquals("vp9", NativeFormats.codecName(p.video.codec))
        assertEquals("the higher frame rate", 60, p.video.fps)
        assertEquals("h264", NativeFormats.codecName(plan(ladder, 1080, noHw).video.codec))
    }

    @Test
    fun av1OnlyWithAHardwareDecoderAndNeverTenBit() {
        val av1Only = listOf(v(1080, "av01.0.08M.08"), v(720, "av01.0.05M.08"), v(1080, "av01.0.09M.10"))
        assertEquals(NativeFormats.FormatChoice.None("no picture stream"), NativeFormats.choose(av1Only, audios, 1080, hwVp9))
        val p = plan(av1Only, 1080, hwAll)
        assertEquals("av01.0.08M.08", p.video.codec)
        // With both in hardware, VP9 still first (VP9, then H.264, then AV1).
        assertEquals("vp9", NativeFormats.codecName(plan(ladder, 1080, hwAll).video.codec))
    }

    @Test
    fun hdrVp9IsNeverTaken() {
        val hdr = listOf(v(1080, "vp09.02.40.10"), v(1080, "vp09.03.40.10"), v(720, "vp09.00.31.08"))
        assertEquals(720, plan(hdr, 1080).video.height)
    }

    @Test
    fun softwareVp9OnlyWhenNothingElse() {
        val p = plan(listOf(v(1080, "vp9"), v(1080, "avc1.640028")), 1080, noHw)
        assertEquals("h264", NativeFormats.codecName(p.video.codec))
        assertEquals("vp9", NativeFormats.codecName(plan(listOf(v(1080, "vp9")), 1080, noHw).video.codec))
    }

    @Test
    fun theOriginalSoundInOpus() {
        val p = plan(ladder, 1080)
        assertEquals(135_000, p.audio.bitrate)
        assertTrue(p.audio.original)
        // Without Opus: AAC.
        assertEquals("aac", NativeFormats.audioName(NativeFormats.bestAudio(listOf(a("mp4a.40.2", 129_000)))!!).substringBefore(' '))
    }

    @Test
    fun onlyAStreamWithSoundBuiltInOrA360pVideoStaysOnThePage() {
        assertEquals(
            NativeFormats.FormatChoice.None("only a stream with sound built in"),
            NativeFormats.choose(listOf(v(360, "avc1.42001E", videoOnly = false)), audios, 1080, hwVp9)
        )
        assertEquals(
            NativeFormats.FormatChoice.None("only 360p"),
            NativeFormats.choose(listOf(v(360, "vp9"), v(240, "vp9")), audios, 1080, hwVp9)
        )
        // Asked for 360p (or less): 360p is what was asked.
        assertEquals(360, plan(listOf(v(360, "vp9"), v(240, "vp9")), 360).video.height)
        assertEquals(NativeFormats.FormatChoice.None("no sound stream"), NativeFormats.choose(ladder, emptyList(), 1080, hwVp9))
    }

    @Test
    fun aDecoderThatCannotTakeTheSizeOrRateIsPassedOver() {
        // The hardware VP9 decoder takes 1080p only up to 30 fps (a phone found by the review):
        // 1080p60 VP9 counts as software, and H.264 at 1080p30 comes first.
        val hw30 = HwDecoders(vp9 = true, av1 = false) { family, hardware, _, height, fps ->
            !(family == "vp9" && hardware && height >= 1080 && fps > 30)
        }
        val p = plan(listOf(v(1080, "vp9", fps = 60), v(1080, "avc1.640028", fps = 30)), 1080, hw30)
        assertEquals("h264", NativeFormats.codecName(p.video.codec))
        // At 1080p30 the hardware VP9 decoder is fine again.
        assertEquals("vp9", NativeFormats.codecName(plan(listOf(v(1080, "vp9"), v(1080, "avc1.640028")), 1080, hw30).video.codec))
        // No decoder at all for a size: that stream is not played; a lower one is.
        val no1080 = HwDecoders(vp9 = true, av1 = false) { _, _, _, height, _ -> height < 1080 }
        assertEquals(720, plan(listOf(v(1080, "vp9"), v(1080, "avc1.640028"), v(720, "vp9")), 1080, no1080).video.height)
    }

    /** An upright stream as NewPipe gives it: YouTube's height is the long side, the label the short one. */
    private fun up(width: Int, height: Int, label: Int, codec: String = "vp9") = VideoCandidate(
        url = "https://v/up/$label/$codec", height = height, fps = 30, codec = codec, bitrate = label * 1000,
        container = if (codec.startsWith("avc")) Container.MP4 else Container.WEBM, videoOnly = true,
        width = width, labelHeight = label
    )

    /** A decoder made for landscape 1920x1088 at most, sizes aligned to 2, tried both ways round (as hardwareDecoders). */
    private val hw1080 = HwDecoders(vp9 = true, av1 = false) { _, _, width, height, _ ->
        fun caps(w: Int, h: Int) = w <= 1920 && h <= 1088 && w % 2 == 0 && h % 2 == 0
        caps(width, height) || caps(height, width)
    }

    private val uprightLadder = listOf(
        up(1080, 1920, 1080), up(720, 1280, 720), up(480, 854, 480), up(360, 640, 360), up(240, 426, 240)
    )

    /**
     * Review finding data-1: an upright video's 1080x1920 stream counted as 1920p, so Auto on Wi-Fi
     * (1080) played 480x854 and Auto on mobile data (480) 240x426; and the decoder check derived
     * the width as 16:9 of 1920 (3414x1920), which a 1080p decoder refuses.
     */
    @Test
    fun uprightVideosGoByTheirLabelAndRealSize() {
        val wifi = plan(uprightLadder, NativeFormats.AUTO_WIFI_HEIGHT, hw1080)
        assertEquals(1920, wifi.video.height)
        assertEquals(1080, wifi.video.quality)
        assertEquals("the hardware decoder takes 1080x1920", "vp9", NativeFormats.codecName(wifi.video.codec))
        assertEquals(0, NativeFormats.rank(wifi.video, hw1080))
        assertEquals(480, plan(uprightLadder, NativeFormats.AUTO_MOBILE_HEIGHT, hw1080).video.quality)
        assertEquals(720, plan(uprightLadder, 720, hw1080).video.quality)
        assertTrue(plan(uprightLadder, 1080, hw1080).label.startsWith("1080p "))
        // The decoder is asked about the stream's own size.
        val asked = ArrayList<Pair<Int, Int>>()
        NativeFormats.rank(up(1080, 1920, 1080), HwDecoders(vp9 = true, av1 = false) { _, _, w, h, _ -> asked += w to h; true })
        assertEquals(listOf(1080 to 1920), asked)
        // Without a label: the shorter side.
        assertEquals(1080, up(1080, 1920, 0).quality)
    }

    /** Without a width (older data): 16:9 of the height, made even, so a 2-aligned decoder takes 240p (426x240, not 427x240). */
    @Test
    fun aDerivedWidthIsEven() {
        assertEquals(854 to 480, NativeFormats.frameSize(v(480, "vp9")))
        assertEquals(1920 to 1080, NativeFormats.frameSize(v(1080, "vp9")))
        assertEquals(426 to 240, NativeFormats.frameSize(v(240, "vp9")))
        assertEquals("240p (old: 427x240, odd)", 0, NativeFormats.rank(v(240, "vp9"), hw1080))
        assertEquals(1422 to 800, NativeFormats.frameSize(v(800, "vp9")))
    }

    @Test
    fun labelAndDescription() {
        assertEquals("1080p60 vp9 + opus 135 kbps", plan(ladder, 1080).label)
        val d = NativeFormats.describe(listOf(v(720, "vp9"), v(360, "avc1.42001E", videoOnly = false)), listOf(a("opus", 135_000, original = false)))
        assertEquals("video [720/vp9/30,360/h264/30+a] audio [opus 135 kbps dub]", d)
    }
}

package com.example.nativeplayer

import com.example.data.NetworkKind
import com.example.data.VideoQuality
import com.example.download.AudioCandidate
import com.example.download.Container
import com.example.download.VideoCandidate

/**
 * Which video codecs the phone decodes in hardware (MediaCodecList; [NativeVideoPlayer.hardwareDecoders]),
 * and [fits]: whether a decoder of a codec family ("vp9", "avc", "av1"; [hardware] only, or any)
 * takes a picture of that height and frame rate (MediaCodecInfo.VideoCapabilities
 * areSizeAndRateSupported, either way round). A 1080p60 stream on a hardware decoder made for 30
 * fps would otherwise fail in the player ("decoder") and fall back. Unknown: assumed to fit.
 */
class HwDecoders(
    val vp9: Boolean,
    val av1: Boolean,
    val fits: (family: String, hardware: Boolean, height: Int, fps: Int) -> Boolean = { _, _, _, _ -> true }
) {
    override fun toString(): String = "HwDecoders(vp9=$vp9, av1=$av1)"
}

/** The streams the native player plays: a picture-only stream and a sound-only one, merged. */
data class NativePlan(val video: VideoCandidate, val audio: AudioCandidate) {
    /** "1080p60 vp9 + opus 135 kbps" (Diagnostics and logcat; never a title). */
    val label: String
        get() = "${video.height}p${if (video.fps > 30) video.fps.toString() else ""} ${NativeFormats.codecName(video.codec)}" +
            " + ${NativeFormats.audioName(audio)}"
}

/**
 * Picks the native player's streams (Stage 0, [NativeVideoRule]) from NewPipe's progressive
 * candidates (NewPipeSupport.videoCandidates / audioCandidates): YouTube's separate picture and
 * sound streams, played together (ExoPlayer's MergingMediaSource; no DASH module needed).
 *
 * - Height: the quality chosen in Settings for the network in use ([VideoQuality.forNetwork]),
 *   the highest the video has at or below it, else its lowest. Auto, which leaves YouTube's
 *   player to adapt on the page, has no such player here yet, so it is a fixed height:
 *   [AUTO_WIFI_HEIGHT] on Wi-Fi, [AUTO_MOBILE_HEIGHT] on mobile data (no adaptation in Stage 0).
 * - Codec, at that height: codecs the phone decodes in hardware first, because a software decoder
 *   costs more battery than the web player this is meant to beat (the critique of the design):
 *   VP9 when the phone has a VP9 decoder in hardware, then H.264, then AV1 only with a hardware
 *   AV1 decoder, then VP9 in software. HDR and 10-bit streams are never taken (many phones cannot
 *   show them). Then the higher frame rate (as YouTube's own player), then the higher bitrate.
 * - Sound: the original track (not a dub), Opus before AAC, the higher bitrate.
 * - None ([FormatChoice.None]) when the video has no separate picture and sound streams (only a
 *   360p stream with sound built in), or when its best picture is under [MIN_USEFUL_HEIGHT] while
 *   more was asked: "made for kids" and some age-restricted videos come at 360p from NewPipe's
 *   token-free client, and the page plays them better (the proposal's decision 1, recommended).
 *
 * Pure; tested on the JVM.
 */
object NativeFormats {
    const val AUTO_WIFI_HEIGHT = 1080
    const val AUTO_MOBILE_HEIGHT = 480

    /** Under this (when more is asked) the page's player plays the video instead. */
    const val MIN_USEFUL_HEIGHT = 480

    sealed class FormatChoice {
        data class Plan(val plan: NativePlan) : FormatChoice()
        data class None(val reason: String) : FormatChoice()
    }

    /** The picture height to aim for: the setting for [kind], Auto as above. */
    fun targetHeight(wifi: VideoQuality, mobile: VideoQuality, kind: NetworkKind): Int {
        val q = VideoQuality.forNetwork(wifi, mobile, kind)
        if (q != VideoQuality.AUTO) return q.height
        return if (kind == NetworkKind.WIFI) AUTO_WIFI_HEIGHT else AUTO_MOBILE_HEIGHT
    }

    fun choose(videos: List<VideoCandidate>, audios: List<AudioCandidate>, targetHeight: Int, hw: HwDecoders): FormatChoice {
        val audio = bestAudio(audios) ?: return FormatChoice.None("no sound stream")
        val usable = videos.filter { it.videoOnly && rank(it, hw) != null }
        if (usable.isEmpty()) {
            return FormatChoice.None(if (videos.any { !it.videoOnly }) "only a stream with sound built in" else "no picture stream")
        }
        val best = usable.maxOf { it.height }
        if (best < minOf(targetHeight, MIN_USEFUL_HEIGHT)) return FormatChoice.None("only ${best}p")
        val fitting = usable.filter { it.height <= targetHeight }
        val height = if (fitting.isNotEmpty()) fitting.maxOf { it.height } else usable.minOf { it.height }
        val video = usable.filter { it.height == height }.sortedWith(
            compareBy<VideoCandidate> { rank(it, hw) }
                .thenByDescending { it.fps.coerceAtMost(60) }
                .thenByDescending { it.bitrate }
        ).first()
        return FormatChoice.Plan(NativePlan(video, audio))
    }

    /** Original track first, then Opus, then the higher bitrate. */
    fun bestAudio(audios: List<AudioCandidate>): AudioCandidate? =
        audios.sortedWith(
            compareByDescending<AudioCandidate> { it.original }
                .thenByDescending { isOpus(it) }
                .thenByDescending { it.bitrate }
        ).firstOrNull()

    /**
     * Lower is better; null: not played natively (HDR, 10-bit, software AV1, unknown codec, or no
     * decoder that takes its size and frame rate). A VP9 stream the hardware decoder cannot take
     * at its size and rate counts as software VP9.
     */
    fun rank(v: VideoCandidate, hw: HwDecoders): Int? {
        val c = v.codec
        return when {
            c.startsWith("vp9") || c.startsWith("vp09") -> when {
                isTenBitVp9(c) -> null
                hw.vp9 && hw.fits("vp9", true, v.height, v.fps) -> 0
                hw.fits("vp9", false, v.height, v.fps) -> 3
                else -> null
            }
            c.startsWith("avc") -> if (v.container == Container.MP4 && hw.fits("avc", false, v.height, v.fps)) 1 else null
            c.startsWith("av01") -> if (hw.av1 && !isTenBitAv1(c) && hw.fits("av1", true, v.height, v.fps)) 2 else null
            else -> null
        }
    }

    /** VP9 profile 2/3 ("vp09.02...", "vp09.03..."): HDR / 10-bit. */
    private fun isTenBitVp9(c: String): Boolean = c.startsWith("vp09.02") || c.startsWith("vp09.03")

    /** "av01.0.08M.10": the fourth part is the bit depth. */
    private fun isTenBitAv1(c: String): Boolean = c.split('.').getOrNull(3)?.let { it != "08" } ?: false

    private fun isOpus(a: AudioCandidate) = a.container == Container.WEBM && (a.codec.isBlank() || "opus" in a.codec)

    fun codecName(codec: String): String = when {
        codec.startsWith("vp9") || codec.startsWith("vp09") -> "vp9"
        codec.startsWith("avc") -> "h264"
        codec.startsWith("av01") -> "av1"
        codec.isBlank() -> "?"
        else -> codec.substringBefore('.')
    }

    fun audioName(a: AudioCandidate): String {
        val name = if (isOpus(a)) "opus" else if (a.container == Container.MP4) "aac" else "audio"
        val kbps = a.bitrate / 1000
        return if (kbps > 0) "$name $kbps kbps" else name
    }

    /**
     * What a video offers, for the test sweep's log line (never a title): the picture streams as
     * "height/codec/fps" (with sound built in marked "+a") and the sound streams' kinds.
     */
    fun describe(videos: List<VideoCandidate>, audios: List<AudioCandidate>): String {
        val v = videos.sortedWith(compareByDescending<VideoCandidate> { it.height }.thenBy { codecName(it.codec) })
            .joinToString(",") { "${it.height}/${codecName(it.codec)}/${it.fps}" + if (it.videoOnly) "" else "+a" }
        val a = audios.sortedByDescending { it.bitrate }
            .joinToString(",") { audioName(it) + if (it.original) "" else " dub" }
        return "video [$v] audio [$a]"
    }
}

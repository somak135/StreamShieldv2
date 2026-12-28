package com.example.download

/**
 * File container of a stream / of the saved file. MP4 audio is the .m4a format. [OGG] is only ever
 * a saved song's format (Ogg Opus, .opus: YouTube's Opus audio remuxed, MediaRemuxer), never a
 * stream's.
 */
enum class Container { MP4, WEBM, OGG }

/**
 * Which audio a song is saved in (the owner's "free audio quality", 27 Dec 2026). [OPUS]: YouTube's
 * best audio without an account (itag 251, Opus in WebM, about 160 kbps, variable; what YouTube
 * Music's page plays), for downloads made by hand ("Best quality", the sheet's default from
 * Android 10), smart downloads and the songs "Keep next songs ready" saves. [AAC]: itag 140 (.m4a,
 * 128 kbps), "Most compatible", every row made before the choice existed. Chosen in the download
 * sheet for each download; Settings has no song quality (an earlier owner decision).
 */
enum class AudioChoice(val label: String, val stored: Int) {
    OPUS("Best quality (Opus, about 160 kbps)", 1),
    AAC("Most compatible (AAC, 128 kbps)", 0);

    companion object {
        /** A download row's choice from its targetHeight (audio rows only). */
        fun fromStored(targetHeight: Int): AudioChoice = if (targetHeight == OPUS.stored) OPUS else AAC

        /**
         * The sheet's default: Opus from Android 10, where it is saved as an Ogg Opus file; AAC on
         * Android 9 and older (Opus stays a .webm there, which fewer players know).
         */
        fun preferred(sdk: Int = android.os.Build.VERSION.SDK_INT): AudioChoice = if (sdk >= 29) OPUS else AAC
    }
}

data class VideoCandidate(
    val url: String,
    val height: Int,
    val fps: Int,
    /** e.g. "avc1.64001f", "vp9", "av01..." (lower case). */
    val codec: String,
    /** Bits per second (0 if unknown). */
    val bitrate: Int,
    val container: Container,
    /** False for the few streams that already contain sound ("progressive", e.g. 360p MP4). */
    val videoOnly: Boolean,
    /** The picture's width (0 if unknown). [height] is YouTube's format height: the long side of an upright video. */
    val width: Int = 0,
    /** The number in YouTube's quality label ("1080p60" -> 1080; 0 if unknown): the shorter side's class. */
    val labelHeight: Int = 0
) {
    /**
     * The quality step ("1080p" of an upright 1080x1920 stream, whose [height] is 1920): YouTube's
     * label, else the shorter side, else [height]. The native player picks by it (NativeFormats);
     * the downloads still go by [height].
     */
    val quality: Int
        get() = when {
            labelHeight > 0 -> labelHeight
            width > 0 -> minOf(width, height)
            else -> height
        }
}

data class AudioCandidate(
    val url: String,
    val bitrate: Int,
    val codec: String,
    val container: Container,
    /** The original language track (not a dubbed or descriptive one). */
    val original: Boolean,
    /** The track's language ("en"; blank when YouTube names none, as for a video with one sound track). */
    val language: String = ""
)

/** What to download for one file: a video stream and/or an audio stream, and the result format. */
data class DownloadPlan(
    val video: VideoCandidate?,
    val audio: AudioCandidate?,
    val container: Container,
    val label: String
) {

    fun estimatedBytes(durationSec: Long): Long {
        val bitsPerSec = (video?.bitrate ?: 0).toLong() + (audio?.bitrate ?: 0).toLong()
        return if (durationSec > 0 && bitsPerSec > 0) bitsPerSec * durationSec / 8 else 0L
    }
}

/**
 * Picks streams. Android can merge H.264 video with AAC (.m4a) audio into an MP4, and VP9 video
 * with Opus audio into a WebM; those are the only combinations offered. Streams with sound
 * built in (usually 360p) are the fallback.
 */
object StreamChoice {

    private fun isAvc(v: VideoCandidate) = v.videoOnly && v.container == Container.MP4 && v.codec.startsWith("avc")
    private fun isVp9(v: VideoCandidate) = v.videoOnly && v.container == Container.WEBM &&
        (v.codec.startsWith("vp9") || v.codec.startsWith("vp09"))

    /** Best audio in [container]: original track first, then the highest bitrate. */
    fun bestAudio(audios: List<AudioCandidate>, container: Container): AudioCandidate? =
        audios.filter { it.container == container }
            .sortedWith(compareByDescending<AudioCandidate> { it.original }.thenByDescending { it.bitrate })
            .firstOrNull()

    private fun isOpus(a: AudioCandidate) = a.container == Container.WEBM && (a.codec.isBlank() || "opus" in a.codec)

    /**
     * The one place a song's audio is chosen ([AudioChoice]): [choice] when the video has it (the
     * original track first, then the highest bitrate), else the other one, else any WebM audio.
     */
    fun audioPlan(audios: List<AudioCandidate>, choice: AudioChoice = AudioChoice.AAC): DownloadPlan? {
        val other = if (choice == AudioChoice.OPUS) AudioChoice.AAC else AudioChoice.OPUS
        exactAudioPlan(audios, choice)?.let { return it }
        exactAudioPlan(audios, other)?.let { return it }
        val webm = bestAudio(audios, Container.WEBM) ?: return null
        return DownloadPlan(null, webm, Container.WEBM, audioLabel(webm))
    }

    /** Only [choice]'s format (null when the video has none): the download sheet's options. */
    fun exactAudioPlan(audios: List<AudioCandidate>, choice: AudioChoice): DownloadPlan? {
        val pick = when (choice) {
            AudioChoice.AAC -> bestAudio(audios, Container.MP4)
            AudioChoice.OPUS -> bestAudio(audios.filter { isOpus(it) }, Container.WEBM)
        } ?: return null
        return DownloadPlan(null, pick, pick.container, audioLabel(pick))
    }

    /**
     * The up-next cache's copy of a song (offline.UpNextCache): Opus ([AudioChoice.OPUS]), which
     * YouTube Music's page plays, so a saved song played in the app's player ("Play saved songs in
     * the background") sounds as it does there; else AAC.
     */
    fun cachePlan(audios: List<AudioCandidate>): DownloadPlan? = audioPlan(audios, AudioChoice.OPUS)

    /** Video heights that can be downloaded with sound, highest first. */
    fun availableHeights(videos: List<VideoCandidate>, audios: List<AudioCandidate>): List<Int> =
        options(videos, audios).map { it.video!!.height }.distinct().sortedDescending()

    /**
     * The video plan for [targetHeight]: the highest available height not above it (or the
     * lowest available if all are above). At equal height: H.264 + AAC, then VP9 + Opus, then a
     * stream with sound built in; among those, the highest bitrate.
     */
    fun videoPlan(videos: List<VideoCandidate>, audios: List<AudioCandidate>, targetHeight: Int): DownloadPlan? {
        val all = options(videos, audios)
        if (all.isEmpty()) return null
        val fitting = all.filter { it.video!!.height <= targetHeight }
        val pool = if (fitting.isNotEmpty()) {
            val best = fitting.maxOf { it.video!!.height }
            fitting.filter { it.video!!.height == best }
        } else {
            val lowest = all.minOf { it.video!!.height }
            all.filter { it.video!!.height == lowest }
        }
        return pool.sortedWith(
            compareBy<DownloadPlan> { kindRank(it) }
                .thenBy { isHdr(it.video!!) }
                .thenByDescending { it.video!!.bitrate }
        ).first()
    }

    /** A video download for the progressive fallback (merging failed): sound built in. */
    fun progressivePlan(videos: List<VideoCandidate>, targetHeight: Int): DownloadPlan? {
        val progressive = videos.filter { !it.videoOnly }
        if (progressive.isEmpty()) return null
        val fitting = progressive.filter { it.height <= targetHeight }
        val pick = (if (fitting.isNotEmpty()) fitting.maxByOrNull { it.height } else progressive.minByOrNull { it.height })
            ?: return null
        return DownloadPlan(pick, null, pick.container, videoLabel(pick))
    }

    private fun options(videos: List<VideoCandidate>, audios: List<AudioCandidate>): List<DownloadPlan> {
        val m4a = bestAudio(audios, Container.MP4)
        val opus = bestAudio(audios, Container.WEBM)
        val plans = mutableListOf<DownloadPlan>()
        if (m4a != null) videos.filter { isAvc(it) }.forEach { plans.add(DownloadPlan(it, m4a, Container.MP4, videoLabel(it))) }
        if (opus != null) videos.filter { isVp9(it) }.forEach { plans.add(DownloadPlan(it, opus, Container.WEBM, videoLabel(it))) }
        videos.filter { !it.videoOnly }.forEach { plans.add(DownloadPlan(it, null, it.container, videoLabel(it))) }
        return plans
    }

    /** VP9 profile 2/3 ("vp09.02...", "vp09.03..."): HDR / 10-bit, which many phones cannot play. */
    private fun isHdr(v: VideoCandidate): Boolean = v.codec.startsWith("vp09.02") || v.codec.startsWith("vp09.03")

    private fun kindRank(plan: DownloadPlan): Int = when {
        plan.audio == null -> 2
        plan.container == Container.MP4 -> 0
        else -> 1
    }

    fun videoLabel(v: VideoCandidate): String = "${v.height}p" + if (v.fps > 30) v.fps.toString() else ""

    /** "Opus · 138 kbps", "AAC · 130 kbps" (a download's quality in the Downloads list). */
    fun audioLabel(a: AudioCandidate): String {
        val kbps = a.bitrate / 1000
        val name = when {
            a.container == Container.MP4 -> "AAC"
            isOpus(a) -> "Opus"
            else -> "Audio"
        }
        return if (kbps > 0) "$name · $kbps kbps" else name
    }
}

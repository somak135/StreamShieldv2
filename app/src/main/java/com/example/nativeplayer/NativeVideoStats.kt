package com.example.nativeplayer

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Settings → Diagnostics' lines about the native video experiment, for as long as the process
 * lives: "Native video: 3 played, 1 fell back (HTTP 403 1)" and the last open ("1080p60 vp9 +
 * opus 135 kbps · streams 1.2 s · playing 1.9 s · first frame 2.1 s", or what made it fall back).
 * Nothing is stored.
 */
object NativeVideoStats {
    data class Stats(
        /**
         * Native opens that started playing ([NativeOpenCount]; also those that play with the
         * picture off while the app is hidden and draw no frame).
         */
        val played: Int = 0,
        /** Fallbacks to the page's player by cause, in the order first seen. */
        val fellBack: Map<String, Int> = emptyMap(),
        /**
         * Shorts found only after the start (the library, or YouTube's `/shorts/` answer) and
         * handed to the page's player: they stay on the page, they did not fail (not fallbacks).
         */
        val shortsToPage: Int = 0,
        /** The last open (formats and times, or its fallback). */
        val last: String = ""
    ) {
        val fellBackTotal: Int get() = fellBack.values.sum()
    }

    private val _stats = MutableStateFlow(Stats())
    val stats: StateFlow<Stats> = _stats.asStateFlow()

    fun played(line: String) = _stats.update { it.copy(played = it.played + 1, last = line) }

    fun fellBack(cause: String, line: String) = _stats.update {
        val counts = LinkedHashMap(it.fellBack)
        counts[cause] = (counts[cause] ?: 0) + 1
        it.copy(fellBack = counts, last = line)
    }

    /** A Short found after the start went to the page's player ([Stats.shortsToPage]). */
    fun shortToPage(line: String) = _stats.update { it.copy(shortsToPage = it.shortsToPage + 1, last = line) }

    fun note(line: String) = _stats.update { it.copy(last = line) }

    /** Unit tests only (FreshAppSingletons): a process-wide value must not carry from one test to the next. */
    fun resetForTests() {
        _stats.value = Stats()
    }

    /** Diagnostics' summary; null while nothing was tried (the line is left out). */
    fun line(s: Stats = _stats.value): String? {
        if (s.played == 0 && s.fellBack.isEmpty() && s.shortsToPage == 0) return null
        return buildString {
            append(s.played).append(" played, ").append(s.fellBackTotal).append(" fell back")
            if (s.fellBack.isNotEmpty()) {
                append(" (").append(s.fellBack.entries.joinToString(", ") { "${it.key} ${it.value}" }).append(')')
            }
            if (s.shortsToPage > 0) append(", ").append(s.shortsToPage).append(if (s.shortsToPage == 1) " Short" else " Shorts").append(" left to the page")
        }
    }
}

/**
 * One native open's part in [NativeVideoStats] (review finding life-9): it counts as played at its
 * first playing, not at its first frame. While the app is hidden the video track is off
 * (NativeVideoPlayer.setPictureWanted), so an open that started and played with the screen off
 * (autoplay after a native end, the next queued video) drew no frame and was never counted, while
 * its fallbacks were. The first frame's time is added to the last open's line when it comes; one
 * drawn only after the picture was off is "when shown" (its time from the open would mislead).
 * Main thread only.
 */
class NativeOpenCount {
    private var counted = false
    private var pictureWasOff = false
    private var line = ""
    private var frame = ""

    /** A new open (or none). */
    fun reset() {
        counted = false
        pictureWasOff = false
        line = ""
        frame = ""
    }

    /** The picture was turned off (the app hidden) before the first frame. */
    fun pictureOff() {
        if (frame.isEmpty()) pictureWasOff = true
    }

    /** It plays: counted once per open; [line] is its formats and times so far. */
    fun playing(line: String) {
        if (counted) return
        counted = true
        this.line = line
        NativeVideoStats.played(text())
    }

    /** The first frame was drawn [frameMs] after the open (before or after it started playing). */
    fun firstFrame(frameMs: Long) {
        if (frame.isNotEmpty()) return
        frame = if (pictureWasOff) "first frame when shown" else "first frame " + String.format(java.util.Locale.US, "%.1f s", frameMs / 1000.0)
        if (counted) NativeVideoStats.note(text())
    }

    private fun text(): String = if (frame.isEmpty()) line else "$line · $frame"
}

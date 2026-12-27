package com.example.nativeplayer

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Settings → Diagnostics' lines about the native video experiment, for as long as the process
 * lives: "Native video: 3 played, 1 fell back (HTTP 403 1)" and the last open ("1080p60 vp9 +
 * opus 135 kbps · streams 1.2 s · first frame 2.1 s", or what made it fall back). Nothing is stored.
 */
object NativeVideoStats {
    data class Stats(
        /** Videos whose first frame the native player drew. */
        val played: Int = 0,
        /** Fallbacks to the page's player by cause, in the order first seen. */
        val fellBack: Map<String, Int> = emptyMap(),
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

    fun note(line: String) = _stats.update { it.copy(last = line) }

    /** Diagnostics' summary; null while nothing was tried (the line is left out). */
    fun line(s: Stats = _stats.value): String? {
        if (s.played == 0 && s.fellBack.isEmpty()) return null
        return buildString {
            append(s.played).append(" played, ").append(s.fellBackTotal).append(" fell back")
            if (s.fellBack.isNotEmpty()) {
                append(" (").append(s.fellBack.entries.joinToString(", ") { "${it.key} ${it.value}" }).append(')')
            }
        }
    }
}

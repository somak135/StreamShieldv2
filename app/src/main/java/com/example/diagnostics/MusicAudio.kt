package com.example.diagnostics

/**
 * YouTube Music's audio format as Diagnostics shows it ("Music audio: Opus 251, ~138 kbps"), from
 * the page's report "itag|codec|kbps" (shield.js `musicAudioFormat`, `WebVideoState.musicAudio`).
 * Checked on the emulator on Wi-Fi (27 Dec 2026): YouTube Music plays Opus 251, YouTube's best
 * audio without an account, so the app changes nothing in its formats.
 */
object MusicAudio {
    /** "Opus 251, ~138 kbps"; null when not known (no song in YouTube Music's player). */
    fun line(report: String): String? {
        val parts = report.split('|')
        val itag = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val codec = when (val c = parts.getOrNull(1).orEmpty().lowercase()) {
            "opus" -> "Opus"
            "mp4a" -> "AAC"
            "" -> "Audio"
            else -> c
        }
        val kbps = parts.getOrNull(2)?.toIntOrNull() ?: 0
        return if (kbps > 0) "$codec $itag, ~$kbps kbps" else "$codec $itag"
    }
}

package com.example.browser

/**
 * YouTube Music's ⌄ on a song's page, which the page script hands to the app (shield.js
 * `onMusicMinimize`). YouTube Music minimizes its player to the page under it; for a song the app
 * opened (from the music home, a widget, a link) that is YouTube Music's website home, which then
 * filled the Music tab as a second music home with its own player bar, and Back opened the song
 * again (seen on the emulator, 2026-12-25). So the ⌄ does what the app's Back does there: back to
 * the YouTube Music page the song was opened from in this visit (a search, an album, YouTube
 * Music's home opened from the music home), which YouTube Music shows with its player bar as its
 * ⌄ would; otherwise the app's music home with the song in the app's mini-player.
 */
object MusicMinimize {
    private const val MUSIC_ORIGIN = "https://music.youtube.com"

    /**
     * [previous]: the page before the song's in this visit (null: none; the player page's history
     * from the app's last load or in-page open). True when it is a YouTube Music page other than a
     * song: going back shows it. A song there (`/watch`) would play that song again instead (next
     * songs replace the address, so it is rare), so the music home shows then.
     */
    fun backToPage(previous: String?): Boolean = previous != null && musicPath(previous).let { it != null && it != SONG_PATH }

    /** [url] is a YouTube Music song's page (its player open over the site: `/watch`). */
    fun isSongPage(url: String?): Boolean = url != null && musicPath(url) == SONG_PATH

    /** The path of a YouTube Music address ("/" for the home), or null for any other address. */
    private fun musicPath(url: String): String? {
        if (!url.startsWith(MUSIC_ORIGIN)) return null
        val rest = url.substring(MUSIC_ORIGIN.length)
        // Another host that only starts the same (music.youtube.com.example).
        if (rest.isNotEmpty() && rest[0] != '/' && rest[0] != '?' && rest[0] != '#') return null
        return rest.substringBefore('#').substringBefore('?').ifEmpty { "/" }
    }

    private const val SONG_PATH = "/watch"
}

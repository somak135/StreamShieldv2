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
    fun backToPage(previous: String?): Boolean = previous != null && isMusicPageOtherThanSong(previous)

    private fun isMusicPageOtherThanSong(url: String): Boolean {
        if (!url.startsWith(MUSIC_ORIGIN)) return false
        val rest = url.substring(MUSIC_ORIGIN.length)
        // Another host that only starts the same (music.youtube.com.example).
        if (rest.isNotEmpty() && rest[0] != '/' && rest[0] != '?' && rest[0] != '#') return false
        val path = rest.substringBefore('#').substringBefore('?').ifEmpty { "/" }
        return path != "/watch"
    }
}

package com.example.browser

/**
 * A swipe down on YouTube Music's song screen, while it lasts: it does what YouTube Music's ⌄ does
 * there ([MusicMinimize]), and the screen follows the finger (MainActivity moves it).
 *
 * The page agrees to each touch at its touchstart (shield.js `musicSwipeStart`: the song player
 * open full size, nothing pulled up over it, no menu or dialog, the touch above the progress bar),
 * and [PlayerDragLayout] takes the drag once it goes down past the touch slop, as it does on a
 * video's picture. Letting go past the video pull-down's distance or speed ([PullDownRule])
 * minimizes; anything shorter slides back.
 *
 * [toPage]: the ⌄ would go back to the YouTube Music page the song was opened from (a search, an
 * album) rather than down to the app's mini-player bar; decided when the drag starts, because it
 * changes what the screen shows under the song while it moves (the app's music home with its
 * mini-player, or nothing until the page comes back).
 */
data class MusicSwipe(
    val toPage: Boolean,
    /** How far the finger is below where the drag was taken (dp; the screen starts there without a jump). */
    val distanceDp: Float = 0f,
    val released: Boolean = false,
    /** Released far or fast enough: the screen goes on down and the song minimizes. */
    val commit: Boolean = false,
    /** The finger's speed when it let go (dp per ms, down > 0). */
    val velocityDpPerMs: Float = 0f
) {
    companion object {
        /**
         * After minimizing: how long the screen waits for the app (the music home taking over) or
         * YouTube Music (the page gone back to) before it lets go anyway.
         */
        const val BACK_WAIT_MS = 600L

        /**
         * Gone back to a YouTube Music page: the page fades in this long after its address changed.
         * YouTube Music's own collapse (its player page sliding down for 300 ms) is cut short then
         * (shield.js `quickMusicBack`): it hides the player page ~35 ms after the address
         * changes (emulator, 25 Dec 2026). Without that, the fade-in showed the song screen going
         * down a second time.
         */
        const val BACK_SETTLE_MS = 60L

        /**
         * The screen has gone down for [swipe] (up to 410 ms after the finger let go): it still
         * minimizes only if nothing else moved meanwhile. [songScreenShown]: the song screen is
         * still what the app shows (a tab tapped, or the ⌄ itself, has not taken it away);
         * [urlNow]: the player page is still on a song's page (the next song replaces the
         * address, which is fine; a tap that opened another page is not); [goesBackNow]: the ⌄
         * would still go where the motion showed ([toPage]: back to a page over black, or down to
         * the mini-player bar over the music home). Otherwise the swipe just lets go.
         */
        fun stillWanted(swipe: MusicSwipe, songScreenShown: Boolean, urlNow: String?, goesBackNow: Boolean): Boolean =
            swipe.released && swipe.commit && songScreenShown && MusicMinimize.isSongPage(urlNow) && goesBackNow == swipe.toPage

        /**
         * The page's answer for a touch (`{"barTop": 512}`): the top of YouTube Music's progress
         * bar in CSS px (the WebView's dp), or null when it cannot be read.
         */
        fun barTopOf(data: String?): Float? {
            if (data.isNullOrBlank()) return null
            val top = BAR_TOP.find(data)?.groupValues?.get(1)?.toFloatOrNull() ?: return null
            return if (top > 0f && top.isFinite()) top else null
        }

        private val BAR_TOP = Regex("\"barTop\"\\s*:\\s*(-?[0-9]+(?:\\.[0-9]+)?)")
    }
}

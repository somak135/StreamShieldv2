package com.example.browser

import com.example.data.ResumeRule

/**
 * What [BrowserController.open] does with the page's answer to an in-page open (shield.js
 * `openInPage`): 'ok' (the page moves to the video or song), 'same' (it shows it already),
 * 'watching' (it is still bringing it from an earlier in-page open) or anything else ('no', no
 * answer: the address is loaded).
 *
 * Only a time that was asked for ([decide]'s `asked`: a "Continue" card from another device, a
 * link that names a time) moves a video or song the page already shows; the resume point the app
 * adds itself never does (it would only jump the video back a little). Kept apart from the
 * controller so the choice can be tested without a WebView.
 */
object InPageAnswer {
    /** The last in-page open the page took ('ok'): its video and the second it starts at (null: none named). */
    data class Coming(val videoId: String, val startSec: Int?)

    sealed interface Step {
        /**
         * 'ok': the page is moving to it. [seekSec]: also seek there once it can, for a YouTube
         * Music song the page already plays and opens again with another list (a radio): YouTube
         * Music keeps the song going without restarting it, so its start time alone does nothing.
         */
        data class Navigating(val seekSec: Int?) : Step

        /**
         * 'same': shown and played, after seeking to [seekSec] when not null (nothing navigates,
         * so the `t=` alone does nothing). shield.js `seekWhenReady` seeks at once, or once a
         * video still starting can, and checks that seek again when it starts playing.
         */
        data class Shown(val seekSec: Int?) : Step

        /** 'watching': the earlier open goes on and stays looked after; the placeholder stays until its first frame. */
        data object StillComing : Step

        /**
         * The address is loaded: the page cannot open it itself, or it is still bringing the
         * video from an open at another time than the one asked for (YouTube starts a loaded page
         * at its `t=`). [musicSeekSec]: a YouTube Music song is also sought there once it is in.
         */
        data class Load(val musicSeekSec: Int?) : Step
    }

    /**
     * The step for [answer] to the open of [url] ([targetId], a YouTube Music song if
     * [musicSong]). [asked]: [url]'s time was asked for. [shownId]: the video or song the page
     * showed before this open. [coming]: the last open the page took ('ok').
     */
    fun decide(
        answer: String?,
        url: String,
        asked: Boolean,
        targetId: String,
        shownId: String?,
        coming: Coming?,
        musicSong: Boolean
    ): Step = when (answer) {
        "ok" -> Step.Navigating(if (musicSong && shownId == targetId) ResumeRule.seekWhenShown(url, asked) else null)
        "same" -> Step.Shown(ResumeRule.seekWhenShown(url, asked))
        "watching" -> {
            // The time the earlier open starts at is known only for that video's own open; for
            // any other (not expected) it counts as unknown, and an asked time is loaded.
            val from = coming?.takeIf { it.videoId == targetId }?.startSec
            if (ResumeRule.reloadWhileComing(url, asked, from)) {
                Step.Load(if (musicSong) ResumeRule.startSec(url) else null)
            } else {
                Step.StillComing
            }
        }
        else -> Step.Load(null)
    }
}

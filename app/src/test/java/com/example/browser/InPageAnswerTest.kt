package com.example.browser

import com.example.browser.InPageAnswer.Coming
import com.example.browser.InPageAnswer.Step
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * What the player page does with the page's answer to an in-page open: only a time that was
 * asked for (a "Continue" card, a link that names a time) moves a video or song already there.
 */
class InPageAnswerTest {
    private val id = "abc123def45"
    private val card = "https://m.youtube.com/watch?v=$id&t=600s"
    private val plain = "https://m.youtube.com/watch?v=$id"
    private val song = "https://music.youtube.com/watch?v=$id&list=RDAMVMother&t=1m15s"

    private fun decide(
        answer: String?,
        url: String = card,
        asked: Boolean = true,
        shownId: String? = id,
        coming: Coming? = null,
        musicSong: Boolean = false
    ) = InPageAnswer.decide(answer, url, asked, id, shownId, coming, musicSong)

    @Test
    fun `the video already shown jumps only to a time asked for`() {
        // A "Continue" card or a link with a time: seek there, then play.
        assertEquals(Step.Shown(600), decide("same"))
        assertEquals(Step.Shown(75), decide("same", url = "https://music.youtube.com/watch?v=$id&t=75", musicSong = true))
        // The app's own resume point, or no time at all: it plays on from where it is.
        assertEquals(Step.Shown(null), decide("same", asked = false))
        assertEquals(Step.Shown(null), decide("same", url = plain))
        assertEquals(Step.Shown(null), decide("same", url = song, asked = false, musicSong = true))
    }

    @Test
    fun `still coming goes on unless another time was asked for`() {
        // The open going on starts at the same time (a second tap on the same card): it goes on.
        assertEquals(Step.StillComing, decide("watching", coming = Coming(id, 600)))
        // It starts at another time, or at none: loaded at the time asked for.
        assertEquals(Step.Load(null), decide("watching", coming = Coming(id, 120)))
        assertEquals(Step.Load(null), decide("watching", coming = Coming(id, null)))
        // The last open known is another video's (or none): its time is unknown, so loaded.
        assertEquals(Step.Load(null), decide("watching", coming = Coming("otherVideo1", 600)))
        assertEquals(Step.Load(null), decide("watching", coming = null))
        // Not asked for (the app's own resume point), or no time named: the open goes on.
        assertEquals(Step.StillComing, decide("watching", asked = false, coming = Coming(id, 120)))
        assertEquals(Step.StillComing, decide("watching", asked = false, coming = Coming("otherVideo1", 120)))
        assertEquals(Step.StillComing, decide("watching", url = plain, coming = Coming(id, 120)))
    }

    @Test
    fun `a song still coming is loaded and sought there`() {
        assertEquals(Step.Load(75), decide("watching", url = song, coming = Coming(id, 30), musicSong = true))
        assertEquals(Step.StillComing, decide("watching", url = song, coming = Coming(id, 75), musicSong = true))
        assertEquals(Step.StillComing, decide("watching", url = song, asked = false, coming = Coming(id, 30), musicSong = true))
    }

    @Test
    fun `navigating seeks only a song that stays with another list`() {
        // The song playing, opened again as another radio: YouTube Music keeps it going, so the
        // asked time is sought; another song, or a time not asked for, starts from its link.
        assertEquals(Step.Navigating(75), decide("ok", url = song, musicSong = true))
        assertEquals(Step.Navigating(null), decide("ok", url = song, shownId = "otherSong01", musicSong = true))
        assertEquals(Step.Navigating(null), decide("ok", url = song, shownId = null, musicSong = true))
        assertEquals(Step.Navigating(null), decide("ok", url = song, asked = false, musicSong = true))
        assertEquals(Step.Navigating(null), decide("ok", url = "https://music.youtube.com/watch?v=$id&list=RDAMVMother", musicSong = true))
        // A YouTube video moving in the page starts at its link's t= by itself.
        assertEquals(Step.Navigating(null), decide("ok", shownId = "otherVideo1"))
    }

    @Test
    fun `anything else is loaded`() {
        assertEquals(Step.Load(null), decide("no"))
        assertEquals(Step.Load(null), decide(null))
        assertEquals(Step.Load(null), decide("null"))
        assertEquals(Step.Load(null), decide("no", url = song, musicSong = true))
    }
}

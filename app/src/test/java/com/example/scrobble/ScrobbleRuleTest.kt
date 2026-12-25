package com.example.scrobble

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Which plays go to ListenBrainz, when they count, and what is sent (ScrobbleRule's KDoc). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScrobbleRuleTest {

    @Test
    fun `a song counts at half its length or 4 minutes, whichever comes first`() {
        // duration, listened, counts
        val table = listOf(
            Triple(29, 29, false),      // under 30 s: never
            Triple(30, 14, false),
            Triple(30, 15, true),       // 30 s is long enough; half of it
            Triple(181, 90, false),     // half of an odd length is rounded up
            Triple(181, 91, true),
            Triple(180, 89, false),     // a 3-minute song counts at 90 s
            Triple(180, 90, true),
            Triple(480, 239, false),    // an 8-minute song: 4 minutes, not half
            Triple(480, 240, true),
            Triple(600, 240, true),     // a 10-minute song at 240 s
            Triple(900, 240, true),     // 15 minutes is still a song
            Triple(901, 900, false),    // longer: a mix, a set, a podcast
            Triple(0, 500, false)       // length not known
        )
        for ((duration, listened, counts) in table) {
            assertEquals("$duration s song, $listened s listened", counts, ScrobbleRule.counts(duration, listened))
        }
        assertEquals(90, ScrobbleRule.thresholdSec(180))
        assertEquals(240, ScrobbleRule.thresholdSec(600))
    }

    @Test
    fun `only songs, never Shorts, 30 s to 15 min`() {
        assertTrue(ScrobbleRule.eligible(song = true, short = false, durationSec = 200))
        assertFalse(ScrobbleRule.eligible(song = false, short = false, durationSec = 200))
        assertFalse(ScrobbleRule.eligible(song = true, short = true, durationSec = 40))
        assertFalse(ScrobbleRule.eligible(song = true, short = false, durationSec = 29))
        assertTrue(ScrobbleRule.eligible(song = true, short = false, durationSec = 30))
        assertTrue(ScrobbleRule.eligible(song = true, short = false, durationSec = 900))
        assertFalse(ScrobbleRule.eligible(song = true, short = false, durationSec = 901))
    }

    @Test
    fun `the artist loses YouTube's Topic and the listen its start in seconds`() {
        assertEquals("Daft Punk", ScrobbleRule.cleanArtist(" Daft Punk - Topic "))
        assertEquals("Topic Band", ScrobbleRule.cleanArtist("Topic Band"))
        val listen = ScrobbleRule.listenOf(" One More Time ", "Daft Punk - Topic", 1_766_664_000_999L, 320, offline = false)!!
        assertEquals(Listen(1_766_664_000L, "Daft Punk", "One More Time", 320, "music.youtube.com"), listen)
        // A downloaded song names no service.
        assertEquals("", ScrobbleRule.listenOf("Song", "Artist", 1_766_664_000_000L, 200, offline = true)!!.service)
        // Nothing to send without a title or artist, or with a clock from before 2002.
        assertNull(ScrobbleRule.listenOf("", "Artist", 1_766_664_000_000L, 200, false))
        assertNull(ScrobbleRule.listenOf("Song", " - Topic", 1_766_664_000_000L, 200, false))
        assertNull(ScrobbleRule.listenOf("Song", "Artist", 1_000_000_000_000L, 200, false))
    }

    @Test
    fun `the payload is what ListenBrainz takes, oldest first, without link or msid`() {
        val late = Listen(1_766_664_300L, "Artist B", "Song B", 200, "music.youtube.com")
        val early = Listen(1_766_664_000L, "Artist A", "Song \"A\"", 185, "")
        assertEquals(
            """{"listen_type":"import","payload":[""" +
                """{"listened_at":1766664000,"track_metadata":{"artist_name":"Artist A","track_name":"Song \"A\"",""" +
                """"additional_info":{"duration_ms":185000,"submission_client":"StreamShield"}}},""" +
                """{"listened_at":1766664300,"track_metadata":{"artist_name":"Artist B","track_name":"Song B",""" +
                """"additional_info":{"duration_ms":200000,"submission_client":"StreamShield","music_service":"music.youtube.com"}}}]}""",
            ScrobbleRule.submitBody(ListenType.IMPORT, listOf(late, early))
        )
        val single = JSONObject(ScrobbleRule.submitBody(ScrobbleRule.typeFor(1), listOf(late)))
        assertEquals("single", single.getString("listen_type"))
        // "Playing now" has no listened_at.
        val now = JSONObject(ScrobbleRule.submitBody(ListenType.PLAYING_NOW, listOf(late)))
        assertEquals("playing_now", now.getString("listen_type"))
        val item = now.getJSONArray("payload").getJSONObject(0)
        assertFalse(item.has("listened_at"))
        val info = item.getJSONObject("track_metadata").getJSONObject("additional_info")
        // duration_ms only (never both), no origin_url, no recording_msid anywhere.
        assertFalse(info.has("duration"))
        val all = ScrobbleRule.submitBody(ListenType.IMPORT, listOf(late, early)) + now.toString()
        assertFalse(all.contains("origin_url"))
        assertFalse(all.contains("msid"))
        assertFalse(all.contains("youtube.com/watch"))
        assertEquals("import", ScrobbleRule.typeFor(2).key)
    }
}

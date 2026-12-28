package com.example.nativeplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Matching renewed addresses, the request size and the check past the first minute. */
class NativeAddressRuleTest {
    private fun url(itag: Int, clen: Long, dur: String, extra: String = "a") =
        "https://rr1---sn-x.googlevideo.com/videoplayback?expire=1&itag=$itag&c=VISIONOS&clen=$clen&dur=$dur&sig=$extra"

    @Test
    fun theSameFileIsTheSameItagAndSize() {
        assertEquals(NativeAddressRule.keyOf(url(251, 3789787, "237.381", "x")), NativeAddressRule.keyOf(url(251, 3789787, "237.381", "y")))
        assertTrue(NativeAddressRule.keyOf(url(251, 3789787, "237.381")) != NativeAddressRule.keyOf(url(251, 3789788, "237.381")))
        assertTrue(NativeAddressRule.keyOf(url(251, 3789787, "237.381")) != NativeAddressRule.keyOf(url(250, 3789787, "237.381")))
    }

    @Test
    fun aRenewalTakesOnlyTheSameFiles() {
        val video = url(248, 29418193, "237.362", "old")
        val audio = url(251, 3789787, "237.381", "old")
        val keys = listOf(NativeAddressRule.keyOf(video), NativeAddressRule.keyOf(audio))
        val freshVideo = url(248, 29418193, "237.362", "new")
        val matched = NativeAddressRule.match(keys, listOf(url(137, 50000000, "237.362", "new"), freshVideo, url(251, 3789000, "237.381", "new")))
        assertEquals(mapOf(NativeAddressRule.keyOf(video) to freshVideo), matched)
    }

    @Test
    fun refusalsAre403And410() {
        assertTrue(NativeAddressRule.refused(403))
        assertTrue(NativeAddressRule.refused(410))
        assertFalse(NativeAddressRule.refused(206))
        assertFalse(NativeAddressRule.refused(500))
        assertFalse(NativeAddressRule.refused(416))
    }

    @Test
    fun aRequestIsAboutThirtySecondsOfTheStream() {
        // Opus at ~16 KB/s: 30 s is ~480 KB (a 1 MiB request was 64 s, past the trial minute).
        assertEquals(478_949L, NativeAddressRule.requestBytes(3789787, 237.381))
        // 1080p: 30 s is far more than 1 MiB.
        assertEquals(1L shl 20, NativeAddressRule.requestBytes(29418193, 237.362))
        // Low bitrates: at least 256 KB.
        assertEquals(256L * 1024L, NativeAddressRule.requestBytes(500_000, 200.0))
        // Unknown size or length: 1 MiB.
        assertEquals(1L shl 20, NativeAddressRule.requestBytes(-1, 237.0))
        assertEquals(1L shl 20, NativeAddressRule.requestBytes("https://x/videoplayback?itag=251"))
        assertEquals(478_949L, NativeAddressRule.requestBytes(url(251, 3789787, "237.381")))
        // Stays well inside the trial minute.
        assertTrue(NativeAddressRule.requestBytes(3789787, 237.381) * 237.381 / 3789787 < NativeAddressRule.TRIAL_S)
    }

    @Test
    fun theCheckAsksOneKilobytePastTheFirstMinute() {
        // 90 s into a 237 s stream of 3,789,787 bytes.
        val start = (3789787L * (90.0 / 237.381)).toLong()
        assertEquals("bytes=$start-${start + 1023}", NativeAddressRule.checkRange(url(251, 3789787, "237.381")))
        // A 70 s video: near its end (past the minute).
        val r = NativeAddressRule.checkRange(url(251, 1_120_000, "70.0"))!!
        val s = r.removePrefix("bytes=").substringBefore('-').toLong()
        assertTrue(r, s * 70.0 / 1_120_000 > NativeAddressRule.TRIAL_S)
        assertTrue(r, s + 1024 <= 1_120_000)
        // Shorter than the trial and a bit: nothing to check; unknown size or length: none.
        assertNull(NativeAddressRule.checkRange(url(251, 900_000, "60.0")))
        assertNull(NativeAddressRule.checkRange("https://x/videoplayback?itag=251&dur=200.0"))
        assertNull(NativeAddressRule.checkRange("https://x/videoplayback?itag=251&clen=4000000"))
    }
}

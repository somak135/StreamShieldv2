package com.example.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** "Continue on another device" ([ContinueRule]): which watch record is offered, if any. */
class ContinueRuleTest {

    private val now = 1_767_000_000_000L
    private val min = 60_000L
    private val self = "selfDeviceIdAAAAAAAAAA"
    private val laptop = "laptopDeviceIdBBBBBBBB"
    private val names = mapOf(laptop to "Laptop")

    private fun watch(
        id: String = "videoAAAAAA",
        at: Long = now - 5 * min,
        device: String = laptop,
        p: Int = 600,
        n: Int = 1800,
        f: Float = p.toFloat() / n,
        music: Boolean = false,
        tombstone: Boolean = false,
        title: String = "A long talk",
        short: Boolean = false
    ) = ContinueCandidate(id, title, "Channel", p, n, f, at, music, device, tombstone, short)

    private fun decide(
        vararg records: ContinueCandidate,
        dismissed: String = "",
        playing: String = "",
        localAt: Long = 0L,
        deviceNames: Map<String, String> = names,
        at: Long = now
    ) = ContinueRule.decide(records.toList(), at, self, localAt, dismissed, playing, deviceNames)

    @Test
    fun `the newest watching from another device within the hour is offered`() {
        val r = decide(watch("videoOLDERR", at = now - 30 * min, p = 100), watch())
        val offer = assertOffer(r.offer)
        assertEquals("videoAAAAAA", offer.videoId)
        assertEquals("A long talk", offer.title)
        assertEquals("Channel", offer.channelName)
        assertEquals(600, offer.positionSec)
        assertEquals(1800, offer.durationSec)
        assertEquals("Laptop", offer.deviceName)
        assertEquals(now - 5 * min, offer.watchedAt)
        assertEquals("videoAAAAAA@${now - 5 * min}", offer.key)
        assertEquals(now + 55 * min, ContinueRule.expiresAt(offer))
    }

    @Test
    fun `nothing is offered from this device's own watching`() {
        assertNull(decide(watch(device = self)).offer)
        assertEquals("no history", decide().reason)
    }

    @Test
    fun `a tombstone is not offered`() {
        assertNull(decide(watch(tombstone = true)).offer)
    }

    @Test
    fun `music, under 10 s, 90 percent of the way or the last 10 s are never offered`() {
        assertNull(decide(watch(music = true)).offer)
        assertNull(decide(watch(p = 9)).offer)
        assertNotNull(decide(watch(p = 10)).offer)
        // 90 % of the way where it was left (1620 of 1800), whatever the furthest point.
        assertNull(decide(watch(p = 1620, f = 0.2f)).offer)
        assertEquals(1619, assertOffer(decide(watch(p = 1619, f = 0.95f)).offer).positionSec)
        assertNull(decide(watch(p = 1791)).offer)
        // Within the last 10 s of a short video, under 90 % of the way.
        assertNull(decide(watch(p = 50, n = 60)).offer)
        assertEquals(49, assertOffer(decide(watch(p = 49, n = 60)).offer).positionSec)
        // A live stream without a length starts where it is.
        assertNull(decide(watch(n = 0, f = 0f)).offer)
    }

    @Test
    fun `watched to the end before and now stopped mid-way is offered`() {
        // Once watched to the end (f = 1), now left at 4:00 of 20:00 on the laptop.
        val r = decide(watch(p = 240, n = 1200, f = 1f))
        assertEquals(240, assertOffer(r.offer).positionSec)
        // The fraction judged is where it was left (p / n), as the phone stores fractions.
        assertEquals(0.2f, ContinueRule.fractionAt(240, 1200))
        assertEquals(0f, ContinueRule.fractionAt(240, 0))
    }

    @Test
    fun `a Short is never offered, and an older video takes its place`() {
        // A Short left at 0:20 of 0:50 would continue if it were a video.
        assertNotNull(decide(watch(p = 20, n = 50)).offer)
        val short = watch("shortAAAAAA", p = 20, n = 50, short = true)
        assertNull(decide(short).offer)
        assertEquals("a Short", decide(short).reason)
        val older = watch("videoOLDERR", at = now - 30 * min)
        assertEquals("videoOLDERR", assertOffer(decide(short, older).offer).videoId)
        assertEquals(false, ContinueRule.couldOffer(20, 50, isMusic = false, isShort = true))
    }

    @Test
    fun `the window ends after 60 minutes`() {
        assertNotNull(decide(watch(at = now - (60 * min - 1_000))).offer)
        assertNotNull(decide(watch(at = now - 60 * min)).offer)
        assertNull(decide(watch(at = now - (60 * min + 1_000))).offer)
        assertEquals("too old", decide(watch(at = now - (60 * min + 1_000))).reason)
    }

    @Test
    fun `a clock up to 5 minutes ahead is allowed, more is not`() {
        assertNotNull(decide(watch(at = now + 4 * min)).offer)
        assertNull(decide(watch(at = now + 6 * min)).offer)
        assertEquals("in the future", decide(watch(at = now + 6 * min)).reason)
    }

    @Test
    fun `watching here since then ends the offer`() {
        val remote = watch(at = now - 10 * min)
        // A record this device wrote at or after it (any video, music too).
        assertNull(decide(remote, watch("videoHEREEE", at = now - 10 * min, device = self)).offer)
        assertNull(decide(remote, watch("videoSONGGG", at = now - 2 * min, device = self, music = true)).offer)
        assertEquals("watched here since", decide(remote, watch("videoHEREEE", at = now - 2 * min, device = self)).reason)
        // Watching here before it does not.
        assertNotNull(decide(remote, watch("videoHEREEE", at = now - 20 * min, device = self)).offer)
        // The caller's newest local watching counts as well.
        assertNull(decide(remote, localAt = now - 3 * min).offer)
        assertNotNull(decide(remote, localAt = now - 30 * min).offer)
    }

    @Test
    fun `a dismissed watching stays dismissed, a newer one is offered again`() {
        val first = watch(at = now - 20 * min)
        val key = assertOffer(decide(first).offer).key
        assertEquals("dismissed", decide(first, dismissed = key).reason)
        assertNull(decide(first, dismissed = key).offer)
        // The same video watched again there later: a new offer.
        val again = watch(at = now - 2 * min, p = 900)
        assertEquals(900, assertOffer(decide(again, dismissed = key).offer).positionSec)
        // Dismissing one card does not bring back an older one.
        val older = watch("videoOLDERR", at = now - 40 * min)
        assertNull(decide(older, first, dismissed = key).offer)
    }

    @Test
    fun `the newest record that does not qualify leaves the place to an older one`() {
        val older = watch("videoOLDERR", at = now - 30 * min, p = 300)
        val finished = watch("videoDONEEE", at = now - 5 * min, p = 1795)
        val r = decide(older, finished)
        assertEquals("videoOLDERR", assertOffer(r.offer).videoId)
        assertEquals("older one; newest would start at 0:00", r.reason)
    }

    @Test
    fun `the video playing here is not offered`() {
        assertNull(decide(watch(), playing = "videoAAAAAA").offer)
        assertEquals("playing here", decide(watch(), playing = "videoAAAAAA").reason)
        assertNotNull(decide(watch(), playing = "videoOTHERR").offer)
    }

    @Test
    fun `a joining device's re-versioned old records offer nothing`() {
        // Joining gives every record d = the joining device and u = l: only l counts.
        val old = (1..5).map { i -> watch("videoOLD00$i", at = now - (2 * 24 * 60 + i) * min) }
        assertNull(decide(*old.toTypedArray()).offer)
        assertEquals("too old", decide(*old.toTypedArray()).reason)
    }

    @Test
    fun `an unknown device is another device`() {
        assertEquals(ContinueRule.UNKNOWN_DEVICE, assertOffer(decide(watch(), deviceNames = emptyMap()).offer).deviceName)
        assertEquals(ContinueRule.UNKNOWN_DEVICE, assertOffer(decide(watch(), deviceNames = mapOf(laptop to " ")).offer).deviceName)
    }

    @Test
    fun `the card's words`() {
        val offer = assertOffer(decide(watch(p = 754)).offer)
        assertEquals("Continue A long talk", ContinueRule.titleLine(offer))
        assertEquals("From 12:34 on Laptop · 5 min ago", ContinueRule.detailLine(offer, now))
        assertEquals("From 12:34 on Laptop · just now", ContinueRule.detailLine(offer, offer.watchedAt + 59_000))
        val long = assertOffer(decide(watch(p = 3723, n = 7200)).offer)
        assertEquals("From 1:02:03 on Laptop · 5 min ago", ContinueRule.detailLine(long, now))
        assertEquals("Continue watching", ContinueRule.titleLine(offer.copy(title = "")))
        // Nothing about the video or the device in logs.
        assertEquals("ContinueOffer(at=${offer.watchedAt})", offer.toString())
    }

    @Test
    fun `each look carries its own time, so the card's age is new`() {
        val first = assertOffer(decide(watch()).offer)
        assertEquals(now, first.checkedAt)
        // The same record looked at again 40 minutes later: a different value (the card redraws).
        val later = assertOffer(decide(watch(), at = now + 40 * min).offer)
        assertEquals(first.key, later.key)
        assertEquals(false, first == later)
        assertEquals("From 10:00 on Laptop · 45 min ago", ContinueRule.detailLine(later, later.checkedAt))
    }

    @Test
    fun `only a watching another device could offer is worth a push when it stops`() {
        // A video paused part way, also one watched further before (the position counts).
        assertEquals(true, ContinueRule.couldOffer(600, 1800, isMusic = false))
        // A song paused or ended, a Short, a video that ended (p = n), the last 10 s, 90 % of the way.
        assertEquals(false, ContinueRule.couldOffer(100, 200, isMusic = true))
        assertEquals(false, ContinueRule.couldOffer(20, 50, isMusic = false, isShort = true))
        assertEquals(false, ContinueRule.couldOffer(1800, 1800, isMusic = false))
        assertEquals(false, ContinueRule.couldOffer(1795, 1800, isMusic = false))
        assertEquals(false, ContinueRule.couldOffer(1620, 1800, isMusic = false))
        // Just started (under 10 s), a live stream without a length.
        assertEquals(false, ContinueRule.couldOffer(5, 1800, isMusic = false))
        assertEquals(false, ContinueRule.couldOffer(600, 0, isMusic = false))
    }

    @Test
    fun `a dismissed key is the video and its last watched time`() {
        assertEquals("abcDEF12345@1767000000000", ContinueRule.key("abcDEF12345", 1_767_000_000_000L))
        assertEquals(1_767_000_000_000L, ContinueRule.dismissedAt("abcDEF12345@1767000000000"))
        assertNull(ContinueRule.dismissedAt(""))
        assertNull(ContinueRule.dismissedAt("abcDEF12345"))
    }

    private fun assertOffer(offer: ContinueOffer?): ContinueOffer {
        assertNotNull("an offer", offer)
        return offer!!
    }
}

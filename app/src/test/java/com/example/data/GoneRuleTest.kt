package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** [GoneRule]: only definite answers make a channel gone, and YouTube's channel page has the last word. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GoneRuleTest {

    private val hour = 60 * 60_000L
    private val t0 = 1_000_000_000_000L

    @Test
    fun `one 404 is a miss, a second within six hours is the same miss`() {
        val (first, confirm1) = GoneRule.afterFeed(GoneRule.Health(), GoneRule.Feed.NOT_FOUND, t0)
        assertEquals(1, first.missStreak)
        assertEquals(t0, first.firstMissAt)
        assertFalse(confirm1)
        val (second, confirm2) = GoneRule.afterFeed(first, GoneRule.Feed.NOT_FOUND, t0 + 5 * hour)
        assertEquals(first, second)
        assertFalse(confirm2)
    }

    @Test
    fun `a second 404 six hours later asks the channel page`() {
        val first = GoneRule.afterFeed(GoneRule.Health(), GoneRule.Feed.NOT_FOUND, t0).first
        val (second, confirm) = GoneRule.afterFeed(first, GoneRule.Feed.NOT_FOUND, t0 + 6 * hour)
        assertEquals(2, second.missStreak)
        assertTrue(confirm)
        assertFalse(second.gone)
    }

    @Test
    fun `errors and timeouts change nothing, a feed that works ends the misses`() {
        val missed = GoneRule.Health(missStreak = 1, firstMissAt = t0)
        assertEquals(missed to false, GoneRule.afterFeed(missed, GoneRule.Feed.TRANSIENT, t0 + 10 * hour))
        val ok = GoneRule.afterFeed(missed, GoneRule.Feed.OK, t0 + 10 * hour).first
        assertEquals(0, ok.missStreak)
        assertEquals(0L, ok.firstMissAt)
    }

    @Test
    fun `the channel page decides`() {
        val asked = GoneRule.Health(missStreak = 2, firstMissAt = t0)
        val gone = GoneRule.afterPage(asked, GoneRule.Page.Gone("This channel does not exist."), t0 + 7 * hour)
        assertTrue(gone.gone)
        assertEquals("This channel does not exist.", gone.goneText)
        assertEquals(t0 + 7 * hour, gone.goneCheckedAt)
        val exists = GoneRule.afterPage(asked, GoneRule.Page.Exists, t0 + 7 * hour)
        assertEquals(GoneRule.Health(goneCheckedAt = t0 + 7 * hour, pageAskedAt = t0 + 7 * hour), exists)
        // No answer decides nothing and notes only when it was asked.
        assertEquals(asked.copy(pageAskedAt = t0 + 7 * hour), GoneRule.afterPage(asked, GoneRule.Page.Unknown, t0 + 7 * hour))
    }

    @Test
    fun `a page that does not answer is asked again only six hours later, gone or not`() {
        val t1 = t0 + 7 * hour
        val unanswered = GoneRule.afterPage(GoneRule.Health(missStreak = 2, firstMissAt = t0), GoneRule.Page.Unknown, t1)
        assertFalse(GoneRule.afterFeed(unanswered, GoneRule.Feed.NOT_FOUND, t1 + 1 * hour).second)
        assertFalse(GoneRule.afterFeed(unanswered, GoneRule.Feed.NOT_FOUND, t1 + 5 * hour).second)
        assertTrue(GoneRule.afterFeed(unanswered, GoneRule.Feed.NOT_FOUND, t1 + GoneRule.RETRY_MS).second)
        // A gone channel past its weekly look whose page does not answer: not at every refresh.
        val gone = GoneRule.Health(gone = true, goneText = "x", goneCheckedAt = t0)
        val week = t0 + GoneRule.RECHECK_MS
        assertTrue(GoneRule.recheckDue(gone, week))
        val stillGone = GoneRule.afterPage(gone, GoneRule.Page.Unknown, week)
        assertTrue(stillGone.gone)
        assertFalse(GoneRule.recheckDue(stillGone, week + 1 * hour))
        assertTrue(GoneRule.recheckDue(stillGone, week + GoneRule.RETRY_MS))
    }

    @Test
    fun `the page is asked at most once a day while the feed keeps missing`() {
        val checked = GoneRule.Health(missStreak = 1, firstMissAt = t0, goneCheckedAt = t0 - 2 * hour)
        assertFalse(GoneRule.afterFeed(checked, GoneRule.Feed.NOT_FOUND, t0 + 6 * hour).second)
        assertTrue(GoneRule.afterFeed(checked, GoneRule.Feed.NOT_FOUND, t0 + 22 * hour).second)
    }

    @Test
    fun `a gone channel is looked at again weekly, and a channel gone again shows its notice again`() {
        val gone = GoneRule.Health(gone = true, goneText = "x", goneCheckedAt = t0, goneNotifiedAt = t0 + 1)
        assertFalse(GoneRule.recheckDue(gone, t0 + 6 * 24 * hour))
        assertTrue(GoneRule.recheckDue(gone, t0 + 7 * 24 * hour))
        assertFalse(GoneRule.recheckDue(GoneRule.Health(), t0 + 30 * 24 * hour))
        // Still gone: the dismissed notice stays dismissed.
        assertEquals(t0 + 1, GoneRule.afterPage(gone, GoneRule.Page.Gone("x"), t0 + 8 * 24 * hour).goneNotifiedAt)
        // Newly gone: shown again.
        val earlier = GoneRule.Health(missStreak = 2, goneNotifiedAt = t0 + 1)
        assertEquals(0L, GoneRule.afterPage(earlier, GoneRule.Page.Gone("x"), t0).goneNotifiedAt)
    }

    @Test
    fun `the notice uses YouTube's own words`() {
        assertEquals("Chan no longer exists on YouTube", GoneRule.noticeText("Chan", "This channel does not exist."))
        assertEquals("Chan was removed from YouTube", GoneRule.noticeText("Chan", "This account has been terminated for a violation of YouTube's Terms of Service."))
        assertEquals("Chan was removed from YouTube", GoneRule.noticeText("Chan", "This channel was removed because it violated our Community Guidelines."))
        assertEquals("A channel no longer exists on YouTube", GoneRule.noticeText("", ""))
    }

    // ---- the channel page's answer (MWEB browse, measured 24 Dec 2026) -----------------------

    /** The answer for a channel id that does not exist, as YouTube sent it (trimmed). */
    private val missing = """
        {"responseContext":{"visitorData":"x","serviceTrackingParams":[]},
         "header":{"c4TabbedHeaderRenderer":{"channelId":"UCaaaaaaaaaaaaaaaaaaaaaa","trackingParams":"x"}},
         "alerts":[{"alertRenderer":{"type":"ERROR","text":{"simpleText":"This channel does not exist."}}}],
         "trackingParams":"x","topbar":{}}
    """.trimIndent()

    @Test
    fun `an ERROR alert is a gone channel, the channel's own page is one that exists`() {
        assertEquals(
            GoneRule.Page.Gone("This channel does not exist."),
            ChannelPageCheck.parse("UCaaaaaaaaaaaaaaaaaaaaaa", missing)
        )
        val alive = """{"metadata":{"channelMetadataRenderer":{"title":"Marques Brownlee","externalId":"UCBJycsmduvYEL83R_U4JriQ"}}}"""
        assertEquals(GoneRule.Page.Exists, ChannelPageCheck.parse("UCBJycsmduvYEL83R_U4JriQ", alive))
        // Another channel's page, an empty or unreadable answer: no answer.
        assertEquals(GoneRule.Page.Unknown, ChannelPageCheck.parse("UCaaaaaaaaaaaaaaaaaaaaaa", alive))
        assertEquals(GoneRule.Page.Unknown, ChannelPageCheck.parse("UCaaaaaaaaaaaaaaaaaaaaaa", "{}"))
        assertEquals(GoneRule.Page.Unknown, ChannelPageCheck.parse("UCaaaaaaaaaaaaaaaaaaaaaa", "<html>"))
    }

    @Test
    fun `terminated channels' alerts in runs are read, other alert types are not`() {
        val terminated = """{"alerts":[{"alertRenderer":{"type":"INFO","text":{"simpleText":"Hello"}}},
            {"alertRenderer":{"type":"ERROR","text":{"runs":[{"text":"This account has been terminated "},{"text":"for spam."}]}}}]}"""
        assertEquals(
            GoneRule.Page.Gone("This account has been terminated for spam."),
            ChannelPageCheck.parse("UCaaaaaaaaaaaaaaaaaaaaaa", terminated)
        )
        val info = """{"alerts":[{"alertRenderer":{"type":"INFO","text":{"simpleText":"Hello"}}}]}"""
        assertEquals(GoneRule.Page.Unknown, ChannelPageCheck.parse("UCaaaaaaaaaaaaaaaaaaaaaa", info))
    }
}

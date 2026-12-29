package com.example.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the update card offers when the in-app update stops ([UpdateFallbackRule]). */
class UpdateFallbackTest {

    @Test
    fun `every stop the browser can get past offers it, with Try again`() {
        for (p in listOf(
            UpdateProblem.CANCELLED, UpdateProblem.NO_SPACE, UpdateProblem.NO_STORAGE, UpdateProblem.NO_DOWNLOADER,
            UpdateProblem.DOWNLOAD_FAILED, UpdateProblem.MISMATCH, UpdateProblem.NO_INSTALL_SCREEN
        )) {
            val offer = UpdateFallbackRule.offer(p)!!
            assertTrue("$p offers the browser", offer.browser)
            assertTrue("$p offers Try again", offer.tryAgain)
            assertTrue(UpdateFallbackRule.offersBrowser(p))
            assertTrue(offer.text.isNotBlank())
        }
        assertNull(UpdateFallbackRule.offer(UpdateProblem.NONE))
        assertFalse(UpdateFallbackRule.offersBrowser(UpdateProblem.NONE))
    }

    @Test
    fun `no browser for a download signed with another key, or when no browser opened`() {
        assertFalse(UpdateFallbackRule.offersBrowser(UpdateProblem.NOT_OFFICIAL))
        assertFalse(UpdateFallbackRule.offersBrowser(UpdateProblem.NO_BROWSER))
        assertTrue(UpdateFallbackRule.offer(UpdateProblem.NOT_OFFICIAL)!!.tryAgain)
        assertEquals(UpdateFallbackRule.NO_BROWSER, UpdateFallbackRule.offer(UpdateProblem.NO_BROWSER)!!.text)
    }

    @Test
    fun `every problem has its own words`() {
        val texts = UpdateProblem.entries.mapNotNull { UpdateFallbackRule.offer(it)?.text }
        assertEquals(UpdateProblem.entries.size - 1, texts.size)
        assertEquals(texts.size, texts.toSet().size)
    }

    @Test
    fun `the browser is offered beside a ready download, never while it downloads`() {
        // Built by hand: org.json is a stub in plain JVM tests.
        val latest = LatestBuild(42, "c", "", "", 10, "ab".repeat(32))
        val ready = UpdateUiState(installedCode = 40, officialKey = true, latest = latest, readyCode = 42, sdk = 35)
        assertTrue(ready.offerBrowser)
        assertFalse(ready.copy(progress = 0.5f).offerBrowser)
        assertFalse(UpdateUiState(installedCode = 40, officialKey = true, latest = latest).offerBrowser)
        // Another key: nothing is offered at all.
        assertFalse(ready.copy(officialKey = false).offerBrowser)
    }
}

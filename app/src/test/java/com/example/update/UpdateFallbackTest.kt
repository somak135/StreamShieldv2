package com.example.update

import android.content.pm.PackageInstaller
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the update card offers when the in-app update stops ([UpdateFallbackRule]). */
class UpdateFallbackTest {

    @Test
    fun `every stop the browser can get past offers it, with Try again`() {
        listOf(
            UpdateProblem.PERMISSION_OFF, UpdateProblem.PERMISSION_PAGE, UpdateProblem.CANCELLED,
            UpdateProblem.NO_SPACE, UpdateProblem.INSTALL_FAILED, UpdateProblem.NO_CONFIRMATION,
            UpdateProblem.NO_ANSWER, UpdateProblem.DOWNLOAD_FAILED, UpdateProblem.MISMATCH
        ).forEach { p ->
            val offer = UpdateFallbackRule.offer(p)!!
            assertTrue("$p", offer.browser)
            assertTrue("$p", offer.tryAgain)
            assertTrue("$p", offer.text.isNotBlank())
            assertTrue("$p", UpdateFallbackRule.offersBrowser(p))
        }
    }

    @Test
    fun `no browser for a download signed with another key, or when no browser opened`() {
        assertFalse(UpdateFallbackRule.offersBrowser(UpdateProblem.NOT_OFFICIAL))
        assertFalse(UpdateFallbackRule.offersBrowser(UpdateProblem.NO_BROWSER))
        assertTrue(UpdateFallbackRule.offer(UpdateProblem.NO_BROWSER)!!.tryAgain)
        assertNull(UpdateFallbackRule.offer(UpdateProblem.NONE))
        assertFalse(UpdateFallbackRule.offersBrowser(UpdateProblem.NONE))
    }

    @Test
    fun `Android's answers map to what the card says`() {
        assertNull(UpdateFallbackRule.problemOf(PackageInstaller.STATUS_SUCCESS))
        assertNull(UpdateFallbackRule.problemOf(PackageInstaller.STATUS_PENDING_USER_ACTION))
        assertEquals(UpdateProblem.CANCELLED, UpdateFallbackRule.problemOf(PackageInstaller.STATUS_FAILURE_ABORTED))
        assertEquals(UpdateProblem.NO_SPACE, UpdateFallbackRule.problemOf(PackageInstaller.STATUS_FAILURE_STORAGE))
        // Google Play Protect's block arrives as ABORTED on Android 17: not a cancel.
        assertEquals(
            UpdateProblem.INSTALL_FAILED,
            UpdateFallbackRule.problemOf(
                PackageInstaller.STATUS_FAILURE_ABORTED,
                "INSTALL_FAILED_VERIFICATION_FAILURE: Install not allowed for file:///data/app/vmdl1.tmp"
            )
        )
        assertEquals(
            UpdateProblem.CANCELLED,
            UpdateFallbackRule.problemOf(PackageInstaller.STATUS_FAILURE_ABORTED, "INSTALL_FAILED_ABORTED: User rejected permissions")
        )
        listOf(
            PackageInstaller.STATUS_FAILURE, PackageInstaller.STATUS_FAILURE_BLOCKED,
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE,
            PackageInstaller.STATUS_FAILURE_INVALID, 99
        ).forEach { assertEquals("status $it", UpdateProblem.INSTALL_FAILED, UpdateFallbackRule.problemOf(it)) }
    }

    @Test
    fun `a refusal names Android and Google Play Protect, with Android's words when short`() {
        assertEquals(
            "Android or Google Play Protect stopped the update.",
            UpdateFallbackRule.offer(UpdateProblem.INSTALL_FAILED)!!.text
        )
        assertEquals(
            "Android or Google Play Protect stopped the update (INSTALL_FAILED_VERIFICATION_FAILURE).",
            UpdateFallbackRule.offer(UpdateProblem.INSTALL_FAILED, "INSTALL_FAILED_VERIFICATION_FAILURE")!!.text
        )
        assertEquals(
            "Android or Google Play Protect stopped the update.",
            UpdateFallbackRule.offer(UpdateProblem.INSTALL_FAILED, "x".repeat(200))!!.text
        )
        assertEquals("The update was cancelled.", UpdateFallbackRule.offer(UpdateProblem.CANCELLED)!!.text)
    }
}

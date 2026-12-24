package com.example.ui

import android.app.Application
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.diagnostics.CrashReport
import com.example.ui.screens.LibraryScreen
import com.example.update.ReleaseNotice
import com.example.update.UpdateRule
import com.example.update.UpdateUiState
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The You tab's note from StreamShield and "StreamShield stopped unexpectedly last time" cards. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NoticeCardsTest {

    @get:Rule
    val compose = createComposeRule()

    private val report = CrashReport(
        at = 1_766_570_000_000L,
        summary = "IllegalStateException at MainActivity.kt:123",
        text = "StreamShield stopped unexpectedly\nWhat: IllegalStateException at MainActivity.kt:123\n..."
    )

    private fun showYouTab(
        update: UpdateUiState,
        crash: CrashReport? = null,
        onDismissNotice: (String) -> Unit = {},
        onDismissCrash: () -> Unit = {}
    ) {
        compose.setContent {
            MaterialTheme {
                LibraryScreen(
                    route = LibraryRoute.Root, history = emptyList(), playlists = emptyList(), historyPaused = false,
                    playlistItems = { flowOf(emptyList()) }, onNavigate = {}, onOpenVideo = { _, _ -> },
                    onDeleteHistoryEntry = {}, onClearHistory = {}, onToggleHistoryPaused = {}, onCreatePlaylist = {},
                    onRenamePlaylist = { _, _ -> }, onDeletePlaylist = {}, onRemoveFromPlaylist = { _, _ -> },
                    onMovePlaylistItem = { _, _, _ -> }, onOpenSettings = {}, downloadsSummary = "", onDownload = {},
                    update = update,
                    onDismissNotice = onDismissNotice,
                    crash = crash,
                    onDismissCrash = onDismissCrash
                )
            }
        }
    }

    @Test
    fun `a note from StreamShield shows on the You tab until dismissed`() {
        val dismissed = mutableListOf<String>()
        var state by mutableStateOf(
            UpdateUiState(installedCode = 46, notice = ReleaseNotice("n1", "Videos may not start since YouTube's change. Fixed in version 48."))
        )
        compose.setContent {
            MaterialTheme {
                LibraryScreen(
                    route = LibraryRoute.Root, history = emptyList(), playlists = emptyList(), historyPaused = false,
                    playlistItems = { flowOf(emptyList()) }, onNavigate = {}, onOpenVideo = { _, _ -> },
                    onDeleteHistoryEntry = {}, onClearHistory = {}, onToggleHistoryPaused = {}, onCreatePlaylist = {},
                    onRenamePlaylist = { _, _ -> }, onDeletePlaylist = {}, onRemoveFromPlaylist = { _, _ -> },
                    onMovePlaylistItem = { _, _, _ -> }, onOpenSettings = {}, downloadsSummary = "", onDownload = {},
                    update = state,
                    onDismissNotice = { id -> dismissed += id; state = state.copy(notice = null) }
                )
            }
        }
        compose.onNodeWithTag("notice_card").assertIsDisplayed()
        compose.onNodeWithText("From StreamShield").assertIsDisplayed()
        compose.onNodeWithText("Videos may not start since YouTube's change. Fixed in version 48.").assertIsDisplayed()
        compose.onNodeWithTag("notice_dismiss").performClick()
        compose.waitForIdle()
        assertEquals(listOf("n1"), dismissed)
        compose.onAllNodesWithTag("notice_card").assertCountEquals(0)
    }

    @Test
    fun `no crash card without a report`() {
        showYouTab(UpdateUiState(installedCode = 46))
        compose.onAllNodesWithTag("crash_card").assertCountEquals(0)
        compose.onAllNodesWithTag("notice_card").assertCountEquals(0)
    }

    @Test
    fun `after a crash the card copies the report and reports on GitHub without putting it in the link`() {
        var dismissals = 0
        showYouTab(UpdateUiState(installedCode = 46), crash = report, onDismissCrash = { dismissals++ })
        compose.onNodeWithTag("crash_card").assertIsDisplayed()
        compose.onNodeWithText("StreamShield stopped unexpectedly last time").assertIsDisplayed()
        compose.onNodeWithText("IllegalStateException at MainActivity.kt:123", substring = true).assertIsDisplayed()

        val app = ApplicationProvider.getApplicationContext<Application>()
        val clipboard = app.getSystemService(ClipboardManager::class.java)
        compose.onNodeWithTag("crash_copy").performClick()
        compose.waitForIdle()
        assertEquals(report.text, clipboard.primaryClip!!.getItemAt(0).text.toString())

        clipboard.clearPrimaryClip()
        compose.onNodeWithTag("crash_report_github").performClick()
        compose.waitForIdle()
        assertEquals(report.text, clipboard.primaryClip!!.getItemAt(0).text.toString())
        val opened = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, opened.action)
        // The plain page: nothing from the report (or the phone) in the address.
        assertEquals(UpdateRule.NEW_ISSUE_URL, opened.dataString)
        assertEquals("https://github.com/somak135/StreamShieldv2/issues/new/choose", opened.dataString)

        compose.onNodeWithTag("crash_dismiss").performClick()
        assertEquals(1, dismissals)
    }

    @Test
    fun `the note, the update and the crash cards can show together`() {
        val newer = UpdateRule.parse(
            """{"versionCode":48,"builtAt":"2026-12-23T03:21:22Z","notes":"x","size":10,"sha256":"${"ab".repeat(32)}"}"""
        )
        showYouTab(
            UpdateUiState(installedCode = 46, officialKey = true, latest = newer, notice = ReleaseNotice("n1", "A note.")),
            crash = report
        )
        listOf("notice_card", "update_card", "crash_card").forEach { compose.onNodeWithTag(it).assertExists() }
    }
}

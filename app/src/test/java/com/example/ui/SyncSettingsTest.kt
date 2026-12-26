package com.example.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import com.example.data.ShieldPreferencesState
import com.example.sync.SyncCodec
import com.example.sync.SyncDevice
import com.example.sync.SyncGuide
import com.example.sync.SyncPaste
import com.example.sync.SyncPasteCheck
import com.example.sync.SyncUiState
import com.example.ui.screens.POST_BOX_INFO_TEXT
import com.example.ui.screens.POST_BOX_SETUP_INTRO
import com.example.ui.screens.POST_BOX_SETUP_STEP_1
import com.example.ui.screens.POST_BOX_SETUP_STEP_2
import com.example.ui.screens.POST_BOX_SETUP_STEP_3
import com.example.ui.screens.PipStats
import com.example.ui.screens.SYNC_ADD_COMPUTER_HELP
import com.example.ui.screens.SYNC_CHECK_HELP
import com.example.ui.screens.SYNC_INVITE_HELP
import com.example.ui.screens.SYNC_OFF_DESCRIPTION
import com.example.ui.screens.SettingsPage
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SyncSettingsActions
import com.example.ui.screens.localHistoryLine
import com.example.ui.screens.devicesSummary
import com.example.ui.screens.diagnosticItems
import com.example.ui.screens.DiagnosticItem
import com.example.ui.screens.pasteCheckText
import com.example.ui.screens.pasteCheckWarning
import com.example.ui.screens.postBoxLabel
import com.example.ui.screens.postBoxValid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.SecureRandom

/**
 * Settings → Sync: off ("Sync your library", Start syncing, Join), on (status with Sync now, Add a
 * device with its code and Add a computer, Devices, Stop syncing with a confirmation), the post
 * box row, and its place between the App card and Diagnostics.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class SyncSettingsTest {

    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    /** The Add a device sheet's window focus, as reported (a copied code's release needs it). */
    private val sheetFocus = mutableListOf<Boolean>()
    private var state by mutableStateOf(SyncUiState())
    private var prefs by mutableStateOf(ShieldPreferencesState())

    private val actions = SyncSettingsActions(
        onStart = { calls += "start" },
        onJoin = { calls += "join" },
        onOpenCloudflare = { calls += "openCloudflare" },
        onPasteKey = { calls += "pasteKey" },
        onOpenGuide = { calls += "guide:$it" },
        onRetrySetup = { calls += "retry" },
        onOpenWorkersPage = { calls += "workersPage" },
        onShowInvite = { calls += "showInvite" },
        onHideInvite = { calls += "hideInvite" },
        onAddComputer = { calls += "addComputer" },
        onPasteCode = { calls += "pasteCode" },
        onConfirmPaste = { calls += "confirmPaste" },
        onCancelPaste = { calls += "cancelPaste" },
        onCopyInvite = {
            calls += "copyInvite"
            true
        },
        onSheetFocus = { sheetFocus += it },
        onLoadDevices = { calls += "loadDevices" },
        onSyncNow = { calls += "syncNow" },
        onStop = { calls += "stop" },
        onSetServerUrl = { calls += "url:$it" },
        onDismissCheckCode = { calls += "dismissCheck" },
        onToggleContinueOffers = { calls += "continue:$it" }
    )

    private val invite = SyncCodec.inviteQr("https://sync.example.dev", ByteArray(32).also { SecureRandom().nextBytes(it) })

    private fun show(initial: SyncUiState, preferences: ShieldPreferencesState = ShieldPreferencesState()) {
        state = initial
        prefs = preferences
        compose.setContent {
            MaterialTheme {
                SettingsScreen(
                    preferences = prefs,
                    blockCounts = BlockCounts(ads = 0, requests = 0),
                    lastStart = null,
                    pipStats = PipStats(0, 0, 0),
                    recentBlocked = emptyList(),
                    onClose = {}, onToggleAdBlock = {}, onToggleSponsorSkip = {}, onToggleBackgroundPlay = {},
                    onToggleAutoPip = {}, onOpenSpeedSheet = {}, onSetThemeMode = {}, onResetCounts = {},
                    onToggleAutoplay = {}, onToggleShowStartTime = {}, onSetSmartSize = {}, onRefreshSmart = {},
                    onExportBackup = {}, onToggleAutoBackup = {},
                    onChooseBackupFolder = {}, onBackupNow = {},
                    sync = state,
                    syncActions = actions,
                    startPage = SettingsPage.SYNC
                )
            }
        }
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("setting_sync_row"))
    }

    private fun scrollTo(tag: String) {
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag(tag))
    }

    private val on = SyncUiState(
        on = true,
        lastSyncedAt = System.currentTimeMillis() - 150_000,
        serverUrl = "https://sync.example.dev",
        deviceName = "Pixel 9 Pro",
        otherDevices = listOf("Chrome on Windows")
    )

    @Test
    fun `Sync has its own page, called Sync, and heads the top list's second group`() {
        show(SyncUiState())
        compose.onNodeWithTag("settings_title").assertTextEquals("Sync")
        // The page's title says it: no card title "Sync" under it.
        compose.onAllNodesWithText("Sync").assertCountEquals(1)
        assertEquals(SettingsPage.SYNC, com.example.ui.screens.SETTINGS_GROUPS[1].first())
        compose.onNodeWithTag("settings_back_button").performClick()
        compose.onNodeWithTag("settings_page_sync").assertIsDisplayed()
        compose.onNodeWithText("Off · your library on all devices").assertExists()
    }

    @Test
    fun `Continue from other devices - a switch while syncing, toggled from the whole row`() {
        show(on)
        scrollTo("sync_continue_offers")
        compose.onNodeWithText(com.example.ui.screens.CONTINUE_OFFERS_TITLE).assertIsDisplayed()
        compose.onNodeWithText(com.example.ui.screens.CONTINUE_OFFERS_DESCRIPTION).assertIsDisplayed()
        assertEquals("Continue from other devices", com.example.ui.screens.CONTINUE_OFFERS_TITLE)
        assertEquals("A card on Home and You for a video you just stopped elsewhere", com.example.ui.screens.CONTINUE_OFFERS_DESCRIPTION)
        // On by default: a tap anywhere on the row turns it off.
        compose.onNodeWithTag("sync_continue_offers").assertIsOn().performClick()
        assertEquals(listOf("continue:false"), calls)
        prefs = ShieldPreferencesState(continueOffers = false)
        compose.waitForIdle()
        compose.onNodeWithTag("sync_continue_offers").assertIsOff().performClick()
        assertEquals(listOf("continue:false", "continue:true"), calls)
        // Off: no such switch.
        state = SyncUiState()
        compose.waitForIdle()
        compose.onAllNodesWithTag("sync_continue_offers").assertCountEquals(0)
    }

    @Test
    fun `off - two ways in - This is my first device, and I already sync on another device`() {
        show(SyncUiState(serverUrl = "https://sync.example.dev"))
        compose.onNodeWithText("Sync your library").assertIsDisplayed()
        compose.onNodeWithText(SYNC_OFF_DESCRIPTION).assertIsDisplayed()
        compose.onNodeWithText("This is my first device").assertIsDisplayed()
        compose.onNodeWithText("I already sync on another device").assertExists()
        // A post box is set: the first device starts at once.
        compose.onNodeWithText("Start syncing with your post box").assertExists()
        compose.onNodeWithTag("sync_start").assertIsEnabled().performClick()
        scrollTo("sync_join")
        compose.onNodeWithTag("sync_join").performClick()
        assertEquals(listOf("start", "join"), calls)
        compose.onAllNodesWithTag("sync_setup").assertCountEquals(0)
        // Nothing of the on state.
        listOf("sync_now", "sync_add_device", "sync_devices", "sync_stop").forEach {
            compose.onAllNodesWithTag(it).assertCountEquals(0)
        }
    }

    @Test
    fun `off without a post box - This is my first device shows how to set one up in Cloudflare`() {
        show(SyncUiState(serverUrl = ""))
        compose.onNodeWithText("Set up a free post box in your own Cloudflare account").assertExists()
        compose.onAllNodesWithTag("sync_setup").assertCountEquals(0)
        compose.onNodeWithTag("sync_start").performClick()
        assertEquals(emptyList<String>(), calls)
        scrollTo("sync_setup")
        listOf(POST_BOX_SETUP_INTRO, POST_BOX_SETUP_STEP_1, POST_BOX_SETUP_STEP_2, POST_BOX_SETUP_STEP_3).forEach {
            compose.onNodeWithText(it).assertExists()
        }
        scrollTo("sync_open_cloudflare")
        compose.onNodeWithTag("sync_open_cloudflare").performClick()
        scrollTo("sync_paste_key")
        compose.onNodeWithTag("sync_paste_key").performClick()
        scrollTo("sync_setup_learn_more")
        compose.onNodeWithTag("sync_setup_learn_more").performClick()
        assertEquals(listOf("openCloudflare", "pasteKey", "guide:${SyncGuide.SET_UP}"), calls)
        // Tapped again: the steps fold away.
        scrollTo("sync_start")
        compose.onNodeWithTag("sync_start").performClick()
        compose.onAllNodesWithTag("sync_setup").assertCountEquals(0)
    }

    @Test
    fun `off without a post box - I have a post box address opens the address field`() {
        show(SyncUiState(serverUrl = ""))
        compose.onNodeWithTag("sync_start").performClick()
        scrollTo("sync_have_address")
        compose.onNodeWithTag("sync_have_address").performClick()
        compose.onAllNodesWithTag("sync_setup").assertCountEquals(0)
        scrollTo("sync_post_box_input")
        compose.onNodeWithTag("sync_post_box_input").performTextInput("https://sync.example.dev")
        scrollTo("sync_post_box_save")
        compose.onNodeWithTag("sync_post_box_save").performClick()
        assertEquals(listOf("url:https://sync.example.dev"), calls)
    }

    @Test
    fun `off - while setting up, the steps' buttons wait and say what is happening`() {
        show(SyncUiState(serverUrl = ""))
        compose.onNodeWithTag("sync_start").performClick()
        state = SyncUiState(busy = true, working = "Making the post box's database…")
        compose.waitForIdle()
        compose.onNodeWithText("Making the post box's database…").assertExists()
        // Said right under Paste the key (not below the next choice), and once.
        scrollTo("sync_paste_key")
        compose.onAllNodesWithTag("sync_message").assertCountEquals(1)
        val paste = compose.onNodeWithTag("sync_paste_key").getUnclippedBoundsInRoot()
        val said = compose.onNodeWithTag("sync_message").getUnclippedBoundsInRoot()
        assertTrue(said.top >= paste.bottom)
        assertTrue(said.top < compose.onNodeWithTag("sync_setup_learn_more").getUnclippedBoundsInRoot().top)
        compose.onNodeWithTag("sync_paste_key").assertIsNotEnabled()
        compose.onNodeWithTag("sync_open_cloudflare").assertIsNotEnabled()
    }

    @Test
    fun `off - a failed start is said under the buttons, which wait while it works`() {
        show(SyncUiState(message = "No connection to the post box."))
        compose.onNodeWithText("No connection to the post box.").assertExists()
        state = SyncUiState(busy = true, working = "Joining…")
        compose.waitForIdle()
        compose.onNodeWithText("Joining…").assertExists()
        compose.onNodeWithTag("sync_start").assertIsNotEnabled()
        compose.onNodeWithTag("sync_join").assertIsNotEnabled()
    }

    @Test
    fun `the post box address is changed only while off, and explained`() {
        show(SyncUiState(serverUrl = ""))
        scrollTo("sync_post_box")
        compose.onNodeWithText("Not set").assertExists()
        compose.onNodeWithTag("sync_post_box_change").performClick()
        // Empty, and the build has no post box of its own: nothing to save.
        compose.onNodeWithTag("sync_post_box_save").assertIsNotEnabled()
        compose.onNodeWithTag("sync_post_box_input").performTextInput("not an address")
        compose.onNodeWithTag("sync_post_box_save").assertIsNotEnabled()
        compose.onNodeWithTag("sync_post_box_input").performTextClearance()
        compose.onNodeWithTag("sync_post_box_input").performTextInput("https://sync.example.dev ")
        scrollTo("sync_post_box_save")
        compose.onNodeWithTag("sync_post_box_save").assertIsEnabled().performClick()
        assertEquals(listOf("url:https://sync.example.dev"), calls)
        compose.onAllNodesWithTag("sync_post_box_input").assertCountEquals(0)

        // Cancel leaves it as it was.
        compose.onNodeWithTag("sync_post_box_change").performClick()
        scrollTo("sync_post_box_cancel")
        compose.onNodeWithTag("sync_post_box_cancel").performClick()
        compose.onAllNodesWithTag("sync_post_box_input").assertCountEquals(0)
        assertEquals(1, calls.size)

        compose.onNodeWithTag("sync_post_box_learn_more").performClick()
        compose.onNodeWithText(POST_BOX_INFO_TEXT).assertIsDisplayed()
        compose.onNodeWithText("OK").performClick()
        compose.onNodeWithTag("sync_post_box_learn_more").performClick()
        compose.onNodeWithTag("info_dialog_more").performClick()
        compose.onAllNodesWithText(POST_BOX_INFO_TEXT).assertCountEquals(0)
        assertEquals("guide:${SyncGuide.POST_BOX}", calls.last())
        calls.removeAt(calls.lastIndex)

        state = on
        compose.waitForIdle()
        scrollTo("sync_post_box")
        compose.onNodeWithText("sync.example.dev").assertExists()
        compose.onAllNodesWithTag("sync_post_box_change").assertCountEquals(0)
    }

    @Test
    fun `on - the status, Sync now, and the devices in a line`() {
        show(on)
        compose.onNodeWithText("Synced · 2 minutes ago").assertIsDisplayed()
        compose.onNodeWithTag("sync_now").performClick()
        assertEquals(listOf("syncNow"), calls)
        compose.onNodeWithText("This phone and Chrome on Windows").assertExists()

        state = on.copy(error = "No connection to the post box.")
        compose.waitForIdle()
        // The error says how old the library is (SPEC 7: the last success and the last error).
        compose.onNodeWithText("No connection to the post box. Last synced 2 minutes ago.").assertExists()

        // While it syncs, no second Sync now.
        state = on.copy(busy = true)
        compose.waitForIdle()
        compose.onNodeWithText("Syncing…").assertExists()
        compose.onAllNodesWithTag("sync_now").assertCountEquals(0)
    }

    @Test
    fun `Add a device shows the invitation with how to use it, and Add a computer scans`() {
        show(on.copy(invite = invite))
        scrollTo("sync_add_device")
        compose.onNodeWithTag("sync_add_device").performClick()
        compose.onNodeWithTag("sync_invite_qr").assertExists()
        compose.onNodeWithText(SYNC_INVITE_HELP).assertExists()
        assertEquals(listOf("showInvite"), calls)

        // After its 2 minutes the code is gone, and can be shown again.
        state = on.copy(invite = null)
        compose.waitForIdle()
        compose.onAllNodesWithTag("sync_invite_qr").assertCountEquals(0)
        compose.onNodeWithTag("sync_invite_again").performClick()
        assertEquals(listOf("showInvite", "showInvite"), calls)

        compose.onNodeWithTag("sync_add_computer").performClick()
        compose.waitForIdle()
        // The sheet closes (hiding the code) and the scanner opens.
        assertTrue(calls.toString(), calls.containsAll(listOf("addComputer", "hideInvite")))
        compose.onAllNodesWithTag("sync_add_computer").assertCountEquals(0)
    }

    @Test
    fun `off - Paste a code sits under the scan to join, as its own button`() {
        show(SyncUiState(serverUrl = "https://sync.example.dev"))
        scrollTo("sync_join_paste")
        compose.onNodeWithTag("sync_join_paste").assertIsDisplayed()
        compose.onNodeWithText(SyncPaste.PASTE_LABEL).assertIsDisplayed()
        // Under the row's text, inside the row that scans.
        val row = compose.onNodeWithTag("sync_join").getUnclippedBoundsInRoot()
        val paste = compose.onNodeWithTag("sync_join_paste").getUnclippedBoundsInRoot()
        assertTrue(paste.top >= row.top && paste.bottom <= row.bottom)
        compose.onNodeWithTag("sync_join_paste").performClick()
        assertEquals("a paste, not a scan", listOf("pasteCode"), calls)

        // A failed paste is said under the row, as a failed scan is.
        state = SyncUiState(serverUrl = "https://sync.example.dev", message = SyncPaste.NOTHING_TO_PASTE)
        compose.waitForIdle()
        compose.onNodeWithText(SyncPaste.NOTHING_TO_PASTE).assertExists()

        // It waits while something runs, as the scan does.
        state = SyncUiState(serverUrl = "https://sync.example.dev", busy = true, working = "Joining…")
        compose.waitForIdle()
        compose.onNodeWithTag("sync_join_paste").assertIsNotEnabled()
        compose.onNodeWithTag("sync_join").assertIsNotEnabled()
    }

    @Test
    fun `Add a device - Copy code while the code shows, and Paste a code next to Add a computer`() {
        show(on.copy(invite = invite))
        scrollTo("sync_add_device")
        compose.onNodeWithTag("sync_add_device").performClick()
        compose.onNodeWithText(SyncPaste.COPY_LABEL).assertExists()
        compose.onAllNodesWithTag("sync_invite_copied").assertCountEquals(0)
        compose.onNodeWithTag("sync_invite_copy").performClick()
        compose.onNodeWithText(SyncPaste.COPIED).assertExists()
        assertEquals(listOf("showInvite", "copyInvite"), calls)

        // Hidden after its 2 minutes: nothing to copy.
        state = on.copy(invite = null)
        compose.waitForIdle()
        compose.onAllNodesWithTag("sync_invite_copy").assertCountEquals(0)
        compose.onAllNodesWithTag("sync_invite_copied").assertCountEquals(0)

        // Shown again: "Copied" belonged to the old one.
        state = on.copy(invite = invite)
        compose.waitForIdle()
        compose.onNodeWithTag("sync_invite_copy").assertExists()
        compose.onAllNodesWithTag("sync_invite_copied").assertCountEquals(0)

        // Paste a code sits beside Add a computer (the scan), and closes the sheet as a scan does.
        compose.onNodeWithText(SYNC_ADD_COMPUTER_HELP).assertExists()
        val scan = compose.onNodeWithTag("sync_add_computer").getUnclippedBoundsInRoot()
        val paste = compose.onNodeWithTag("sync_add_computer_paste").getUnclippedBoundsInRoot()
        assertTrue("on the same line", paste.top < scan.bottom && paste.bottom > scan.top)
        assertTrue(paste.left >= scan.right)
        compose.onNodeWithTag("sync_add_computer_paste").performClick()
        compose.waitForIdle()
        assertTrue(calls.toString(), calls.containsAll(listOf("pasteCode", "hideInvite")))
        assertFalse(calls.contains("addComputer"))
        compose.onAllNodesWithTag("sync_add_computer_paste").assertCountEquals(0)
    }

    @Test
    fun `the copied note does not promise the code stops working, and names the risk`() {
        assertFalse(SyncPaste.COPIED.contains("within"))
        assertTrue(SyncPaste.COPIED.contains("key to your library"))
        assertTrue(SyncPaste.COPIED.contains("never into a message"))
        assertTrue(SyncPaste.COPIED.contains("leaves the clipboard"))
    }

    @Test
    fun `the Add a device sheet reports its own window's focus, and none once closed`() {
        show(on.copy(invite = invite))
        scrollTo("sync_add_device")
        compose.onNodeWithTag("sync_add_device").performClick()
        compose.onNodeWithTag("sync_invite_copy").assertExists()
        assertTrue("reported while open", sheetFocus.isNotEmpty())
        state = on.copy(on = false)
        compose.waitForIdle()
        compose.onAllNodesWithTag("sync_invite_copy").assertCountEquals(0)
        assertEquals("gone: no focus", false, sheetFocus.last())
    }

    @Test
    fun `a pasted invitation is asked about, naming its post box`() {
        val check = SyncPasteCheck(forComputer = false, postBox = "https://ss-ab12cd34.example.workers.dev")
        show(SyncUiState(serverUrl = "", pasteCheck = check))
        compose.onNodeWithText("Join this library?").assertIsDisplayed()
        compose.onNodeWithText(pasteCheckText(check)).assertIsDisplayed()
        assertTrue(pasteCheckText(check).contains("ss-ab12cd34.example.workers.dev"))
        assertTrue(pasteCheckText(check).contains("Continue only if you copied the code on your own phone."))
        compose.onAllNodesWithTag("sync_paste_warning").assertCountEquals(0)
        compose.onNodeWithTag("sync_paste_confirm").assertIsDisplayed()
        compose.onNodeWithText("Join").assertIsDisplayed()
        compose.onNodeWithTag("sync_paste_confirm").performClick()
        assertEquals(listOf("confirmPaste"), calls)
    }

    @Test
    fun `a pasted computer's code is asked about, with a warning when it names another post box`() {
        val check = SyncPasteCheck(forComputer = true, postBox = "https://elsewhere.example", ownPostBox = "https://sync.example.dev")
        show(on.copy(pasteCheck = check))
        compose.onNodeWithText("Send your library's key?").assertIsDisplayed()
        assertTrue(pasteCheckText(check).contains("elsewhere.example"))
        assertTrue(pasteCheckText(check).contains("Continue only if you copied the code on your own computer."))
        compose.onNodeWithTag("sync_paste_warning").assertIsDisplayed()
        compose.onNodeWithText(pasteCheckWarning(check)!!).assertIsDisplayed()
        assertTrue(pasteCheckWarning(check)!!.contains("sync.example.dev"))
        compose.onNodeWithText("Send").assertIsDisplayed()
        compose.onNodeWithTag("sync_paste_cancel").performClick()
        assertEquals(listOf("cancelPaste"), calls)

        // The same post box: no warning.
        val same = check.copy(postBox = "https://sync.example.dev", ownPostBox = null)
        assertEquals(null, pasteCheckWarning(same))
        state = on.copy(pasteCheck = same)
        compose.waitForIdle()
        compose.onAllNodesWithTag("sync_paste_warning").assertCountEquals(0)

        // Answered: the question goes.
        state = on
        compose.waitForIdle()
        compose.onAllNodesWithTag("sync_paste_confirm").assertCountEquals(0)
    }

    @Test
    fun `every scan has a Paste a code beside it`() {
        // Off: the scan to join.
        show(SyncUiState(serverUrl = "https://sync.example.dev"))
        scrollTo("sync_join")
        compose.onNodeWithTag("sync_join").assertExists()
        compose.onNodeWithTag("sync_join_paste").assertExists()
        // On: the scan to add a computer (in the Add a device sheet); no join row then.
        state = on
        compose.waitForIdle()
        compose.onAllNodesWithTag("sync_join").assertCountEquals(0)
        compose.onAllNodesWithTag("sync_join_paste").assertCountEquals(0)
        scrollTo("sync_add_device")
        compose.onNodeWithTag("sync_add_device").performClick()
        compose.onNodeWithTag("sync_add_computer").assertExists()
        compose.onNodeWithTag("sync_add_computer_paste").assertExists()
        assertEquals(1, compose.onAllNodesWithText(SyncPaste.PASTE_LABEL).fetchSemanticsNodes().size)
    }

    @Test
    fun `Devices lists each device with when it was last seen`() {
        val now = System.currentTimeMillis()
        show(
            on.copy(
                devices = listOf(
                    SyncDevice("me", "Pixel 9 Pro", now - 86_400_000, now, true),
                    SyncDevice("pc", "Chrome on Windows", now - 86_400_000, now - 300_000, false)
                )
            )
        )
        scrollTo("sync_devices")
        compose.onNodeWithTag("sync_devices").performClick()
        assertEquals(listOf("loadDevices"), calls)
        compose.onNodeWithText("Pixel 9 Pro").assertExists()
        compose.onNodeWithText("This phone").assertExists()
        compose.onNodeWithText("Chrome on Windows").assertExists()
        compose.onNodeWithText("Last seen 5 minutes ago").assertExists()
        // No local history: nothing said about it.
        compose.onNodeWithTag("sync_local_history").assertDoesNotExist()

        state = on.copy(devices = emptyList())
        compose.waitForIdle()
        compose.onNodeWithText("Couldn't load the list. Check your connection.").assertExists()

        // Imported history older than 90 days stays on this phone (SPEC 4): counted under the list.
        state = on.copy(devices = emptyList(), localHistory = 36_000)
        compose.waitForIdle()
        compose.onNodeWithTag("sync_local_history").assertTextEquals("36,000 older videos stay on this phone")
        assertEquals("1 older video stays on this phone", localHistoryLine(1))
        assertEquals(null, localHistoryLine(0))
    }

    @Test
    fun `Stop syncing asks first`() {
        show(on)
        scrollTo("sync_stop")
        compose.onNodeWithText("Stop syncing on this phone").performClick()
        compose.onNodeWithText("Stop syncing on this phone?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        assertTrue(calls.isEmpty())
        compose.onNodeWithTag("sync_stop").performClick()
        compose.onNodeWithTag("sync_stop_confirm").performClick()
        assertEquals(listOf("stop"), calls)
    }

    @Test
    fun `after answering a computer's code, the check code shows until closed`() {
        show(on)
        compose.onNodeWithTag("sync_check_code").assertDoesNotExist()
        state = on.copy(checkCode = "752 218")
        compose.onNodeWithText("Check the computer").assertIsDisplayed()
        compose.onNodeWithText("Check that the computer shows").assertIsDisplayed()
        compose.onNodeWithTag("sync_check_code").assertIsDisplayed()
        compose.onNodeWithText("752 218").assertIsDisplayed()
        compose.onNodeWithText(SYNC_CHECK_HELP).assertIsDisplayed()
        assertTrue(calls.isEmpty())
        compose.onNodeWithTag("sync_check_done").performClick()
        assertEquals(listOf("dismissCheck"), calls)
        state = on
        compose.onNodeWithTag("sync_check_code").assertDoesNotExist()
    }

    @Test
    fun `a newer app syncing is noted`() {
        show(on.copy(newerVersionSeen = true))
        scrollTo("sync_post_box")
        compose.onNodeWithText("A newer version of StreamShield is syncing. Update this app to keep up.").assertExists()
    }

    @Test
    fun `small texts`() {
        assertEquals("Only this phone so far", devicesSummary(on.copy(otherDevices = emptyList())))
        assertEquals("This phone, Laptop and Tablet", devicesSummary(on.copy(otherDevices = listOf("Laptop", "Tablet"))))
        assertEquals("This phone and 3 others", devicesSummary(on.copy(otherDevices = listOf("A", "B", "C"))))
        assertEquals("Not set", postBoxLabel(" "))
        assertEquals("10.0.2.2:8787", postBoxLabel("http://10.0.2.2:8787"))
        assertEquals("sync.example.dev", postBoxLabel("https://sync.example.dev/"))
        assertTrue(postBoxValid("https://sync.example.dev ", ""))
        assertTrue(postBoxValid("http://10.0.2.2:8787", "")) // a test build (these tests): the PC
        assertFalse(postBoxValid("http://10.0.2.2:8787", "", allowLocalHttp = false)) // the phone's build
        assertFalse(postBoxValid("http://sync.example.dev", "")) // Android refuses plain http
        assertFalse(postBoxValid("not an address", ""))
        assertFalse(postBoxValid("ftp://sync.example.dev", ""))
        // Empty: the build's own, if it has one.
        assertFalse(postBoxValid("", ""))
        assertTrue(postBoxValid(" ", "https://sync.example.dev"))
    }

    @Test
    fun `Diagnostics has sync's numbers while it is on`() {
        val off = diagnosticItems(lastStart = null)
        assertTrue(off.none { it is DiagnosticItem.Heading && it.text == "Library sync" })
        val items = diagnosticItems(lastStart = null, sync = on.copy(pending = 3, skippedBatches = 1, error = "Sync failed."))
        assertTrue(items.contains(DiagnosticItem.Heading("Library sync")))
        assertTrue(items.contains(DiagnosticItem.Value("Changes waiting to be sent", "3")))
        assertTrue(items.contains(DiagnosticItem.Value("Damaged batches skipped", "1")))
        assertTrue(items.contains(DiagnosticItem.Value("Last error", "Sync failed.")))
        assertTrue(items.none { it is DiagnosticItem.Value && it.label == "Library too big for a snapshot" })
        val big = diagnosticItems(lastStart = null, sync = on.copy(snapshotTooLargeAt = System.currentTimeMillis() - 3 * 86_400_000L))
        assertTrue(big.contains(DiagnosticItem.Value("Library too big for a snapshot", "3 days ago")))
    }

    @Test
    fun `off - after a fixable stop, Try again and the Workers page button show under the steps`() {
        show(SyncUiState(serverUrl = ""))
        compose.onNodeWithTag("sync_start").performClick()
        compose.onAllNodesWithTag("sync_setup_retry").assertCountEquals(0)
        compose.onAllNodesWithTag("sync_open_workers_page").assertCountEquals(0)
        state = SyncUiState(serverUrl = "", message = "Cloudflare wants you to open its Workers page once", setupCanRetry = true, setupOpenWorkersPage = true)
        compose.waitForIdle()
        scrollTo("sync_open_workers_page")
        compose.onNodeWithTag("sync_open_workers_page").performClick()
        scrollTo("sync_setup_retry")
        compose.onNodeWithTag("sync_setup_retry").performClick()
        assertEquals(listOf("workersPage", "retry"), calls)
    }
}

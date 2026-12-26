package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.MarkunreadMailbox
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SyncDisabled
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.data.formatAgo
import com.example.sync.SyncCodec
import com.example.sync.SyncDevice
import com.example.sync.SyncGuide
import com.example.sync.SyncPaste
import com.example.sync.SyncPasteCheck
import com.example.sync.SyncUiState
import com.example.sync.syncStatusLine
import com.example.ui.components.InfoDialog
import com.example.ui.components.LearnMoreLink
import com.example.ui.components.QrCodeImage
import com.example.ui.components.RowLink
import com.example.ui.components.SettingActions
import com.example.ui.components.SettingBlock
import com.example.ui.components.SettingDivider
import com.example.ui.components.SettingNote
import com.example.ui.components.SettingRow
import com.example.ui.components.SettingSwitchRow
import com.example.ui.components.SettingTextAction
import com.example.ui.components.flareTint
import java.net.URI

/** What the Sync card's buttons do (the ViewModel's sync actions; the scanner is the activity's). */
class SyncSettingsActions(
    /** "This is my first device" with a post box set: start syncing. */
    val onStart: () -> Unit = {},
    /** "I already sync on another device": scan an invitation shown on another phone. */
    val onJoin: () -> Unit = {},
    /** Setting up a post box: open Cloudflare's page for a new key (the phone's browser). */
    val onOpenCloudflare: () -> Unit = {},
    /** Setting up a post box: "Paste the key" (the clipboard's text goes to the setup). */
    val onPasteKey: () -> Unit = {},
    /** A section of the sync guide on GitHub ([SyncGuide]), in the phone's browser. */
    val onOpenGuide: (String) -> Unit = {},
    /** Setting up stopped for something fixable: the same key again. */
    val onRetrySetup: () -> Unit = {},
    /** Cloudflare's Workers page (a new account's subdomain), in the phone's browser. */
    val onOpenWorkersPage: () -> Unit = {},
    /** "Add a device" opened: show the invitation code (for 2 minutes). */
    val onShowInvite: () -> Unit = {},
    /** The invitation sheet closed: hide the code. */
    val onHideInvite: () -> Unit = {},
    /** "Add a computer": scan the join code a computer shows. */
    val onAddComputer: () -> Unit = {},
    /**
     * "Paste a code" (next to Join's and Add a computer's scan): the clipboard's code, handled as a
     * scanned one; for a refused or broken camera.
     */
    val onPasteCode: () -> Unit = {},
    /** The question about a pasted code ([SyncUiState.pasteCheck]) answered yes: it is used. */
    val onConfirmPaste: () -> Unit = {},
    /** ... answered no: it is forgotten. */
    val onCancelPaste: () -> Unit = {},
    /** "Copy code" under the invitation: true when it is on the clipboard (until the code hides). */
    val onCopyInvite: () -> Boolean = { false },
    /**
     * The Add a device sheet's own window gained or lost focus (it is a window of its own, so the
     * activity's focus says nothing while it shows): a copied code's release needs to know whether
     * Android lets the app see the clipboard (SyncClipboard).
     */
    val onSheetFocus: (Boolean) -> Unit = {},
    /** "Devices" opened: load the list. */
    val onLoadDevices: () -> Unit = {},
    val onSyncNow: () -> Unit = {},
    /** "Stop syncing on this phone", after its confirmation. */
    val onStop: () -> Unit = {},
    /** A new post box address; blank = the build's own. */
    val onSetServerUrl: (String) -> Unit = {},
    /** The check code's dialog (after answering a computer's code) was closed. */
    val onDismissCheckCode: () -> Unit = {},
    /** "Continue from other devices" switched. */
    val onToggleContinueOffers: (Boolean) -> Unit = {}
)

/** Settings → Sync → the "Continue" card's switch (sync/ContinueRule.kt). */
internal const val CONTINUE_OFFERS_TITLE = "Continue from other devices"
internal const val CONTINUE_OFFERS_DESCRIPTION = "A card on Home and You for a video you just stopped elsewhere"

/** Off: what sync does (the owner's wording). */
internal const val SYNC_OFF_DESCRIPTION = "History, subscriptions, likes and playlists across your devices, encrypted"

internal const val SYNC_INVITE_HELP = "On the other phone: Settings → Sync → I already sync on another device, then scan this code"

/** "Learn more" under Post box: what it is and what it can see (SPEC 7). */
internal const val POST_BOX_INFO_TEXT =
    "• The post box passes changes between your devices. They are encrypted on your devices with a key only they have, so the post box cannot read your library.\n" +
        "• It sees random numbers for your library and devices, how much is sent and when, and your IP address.\n" +
        "• There is no account: a device joins by scanning a code from one that already syncs. Show that code only to your own devices.\n" +
        "• Each person's devices use their own post box. \"This is my first device\" sets one up in your own free Cloudflare account; or enter the address of one you run, or one run by someone you trust (Change).\n" +
        "• Every code carries the address, so another phone needs no setting. A browser asks for it once: it is shown here, under Post box."

/** "This is my first device" without a post box: what happens (the steps follow). */
internal const val POST_BOX_SETUP_INTRO =
    "Your library syncs through a small post box in your own free Cloudflare account. It takes about 5 minutes, and the post box can't read your library: it's encrypted first."
internal const val POST_BOX_SETUP_STEP_1 =
    "1. Open Cloudflare, then sign up or sign in. If you land on Cloudflare's home page (after confirming your email), come back and tap it again."
internal const val POST_BOX_SETUP_STEP_2 = "2. On Cloudflare's page, tap Continue to summary, then Create Token, then Copy."
internal const val POST_BOX_SETUP_STEP_3 = "3. Come back here and paste the key. StreamShield sets up the post box and then forgets the key."

/**
 * Settings → Sync (library sync, `sync/`): off, "Sync your library" with Start syncing and Join;
 * on, the status with Sync now, Add a device (the invitation QR code, and scanning a computer's
 * code), Devices and Stop syncing. The post box row (an address, changed only while off) is
 * last. Rows only from `SettingRows.kt`; the sheets and dialogs it opens are its own.
 */
@Composable
internal fun SyncSettingsCard(
    state: SyncUiState,
    /** The post box set in Settings ("" = the build's own). */
    customServerUrl: String,
    /** The build's own post box (BuildConfig.SYNC_URL; "" = none). */
    buildServerUrl: String,
    actions: SyncSettingsActions,
    /** "Continue from other devices" (shown while syncing). */
    continueOffers: Boolean = true,
    /** The card's title; null on the Sync page, whose own title says it. */
    title: String? = "Sync"
) {
    var inviteSheet by rememberSaveable { mutableStateOf(false) }
    var devicesSheet by rememberSaveable { mutableStateOf(false) }
    var confirmStop by rememberSaveable { mutableStateOf(false) }
    var editPostBox by rememberSaveable { mutableStateOf(false) }
    var postBoxInfo by rememberSaveable { mutableStateOf(false) }
    var setUpOpen by rememberSaveable { mutableStateOf(false) }
    val now = System.currentTimeMillis()

    SettingsSectionCard(title = title) {
        if (!state.on) {
            SettingRow(
                icon = Icons.Default.Sync,
                title = "Sync your library",
                subtitle = SYNC_OFF_DESCRIPTION,
                modifier = Modifier.testTag("setting_sync_row")
            )
            // The two ways in (the owner's wording): start a library here, or join one.
            val hasPostBox = state.serverUrl.isNotBlank()
            SettingDivider()
            SettingRow(
                icon = Icons.Default.PhoneAndroid,
                title = "This is my first device",
                subtitle = if (hasPostBox) "Start syncing with your post box" else "Set up a free post box in your own Cloudflare account",
                modifier = Modifier
                    .clickable(enabled = !state.busy, role = Role.Button) {
                        if (hasPostBox) actions.onStart() else setUpOpen = !setUpOpen
                    }
                    .testTag("sync_start")
            )
            val settingUp = setUpOpen && !hasPostBox
            if (settingUp) {
                PostBoxSetupBlock(
                    busy = state.busy,
                    canRetry = state.setupCanRetry,
                    openWorkersPage = state.setupOpenWorkersPage,
                    // What the setup is doing, or why it stopped: under its own button.
                    line = state.working ?: state.message,
                    actions = actions,
                    onHaveAddress = {
                        setUpOpen = false
                        editPostBox = true
                    }
                )
            }
            SettingDivider()
            SettingRow(
                icon = Icons.Default.QrCodeScanner,
                title = "I already sync on another device",
                subtitle = "Scan the code it shows under Sync → Add a device",
                modifier = Modifier
                    .clickable(enabled = !state.busy, role = Role.Button, onClick = actions.onJoin)
                    .testTag("sync_join"),
                // The camera refused or not working: the code copied on the other device.
                below = {
                    RowLink(
                        text = SyncPaste.PASTE_LABEL,
                        onClick = actions.onPasteCode,
                        enabled = !state.busy,
                        modifier = Modifier.testTag("sync_join_paste")
                    )
                }
            )
            (state.working ?: state.message)?.takeIf { !settingUp }?.let { line ->
                SettingBlock {
                    Text(line, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("sync_message"))
                }
            }
        } else {
            SettingRow(
                icon = Icons.Default.Sync,
                title = "Sync your library",
                subtitle = syncStatusLine(state, now),
                modifier = Modifier.testTag("setting_sync_row"),
                trailing = if (!state.busy) {
                    { SettingTextAction(text = "Sync now", onClick = actions.onSyncNow, modifier = Modifier.testTag("sync_now")) }
                } else null
            )
            // An action's failure that the status line does not already say (a code already used).
            state.message?.takeIf { !state.busy && it != state.error }?.let { line ->
                SettingBlock {
                    Text(line, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("sync_message"))
                }
            }
            SettingDivider()
            SettingRow(
                icon = Icons.Default.QrCode2,
                title = "Add a device",
                subtitle = "Show a code for another phone, or scan a computer's",
                modifier = Modifier
                    .clickable(role = Role.Button) {
                        actions.onShowInvite()
                        inviteSheet = true
                    }
                    .testTag("sync_add_device")
            )
            SettingDivider()
            SettingRow(
                icon = Icons.Default.Devices,
                title = "Devices",
                subtitle = devicesSummary(state),
                modifier = Modifier
                    .clickable(role = Role.Button) {
                        actions.onLoadDevices()
                        devicesSheet = true
                    }
                    .testTag("sync_devices")
            )
            SettingDivider()
            SettingSwitchRow(
                title = CONTINUE_OFFERS_TITLE,
                subtitle = CONTINUE_OFFERS_DESCRIPTION,
                icon = Icons.Default.PlayCircleOutline,
                checked = continueOffers,
                onCheckedChange = actions.onToggleContinueOffers,
                testTag = "sync_continue_offers"
            )
            SettingDivider()
            SettingRow(
                icon = Icons.Default.SyncDisabled,
                title = "Stop syncing on this phone",
                subtitle = "Your library stays here",
                modifier = Modifier
                    .clickable(role = Role.Button) { confirmStop = true }
                    .testTag("sync_stop")
            )
        }
        SettingDivider()
        SettingRow(
            icon = Icons.Default.MarkunreadMailbox,
            title = "Post box",
            subtitle = postBoxLabel(state.serverUrl),
            modifier = Modifier.testTag("sync_post_box"),
            below = { LearnMoreLink(onClick = { postBoxInfo = true }, modifier = Modifier.testTag("sync_post_box_learn_more")) },
            // Fixed while syncing: the library lives at that post box.
            trailing = if (!state.on && !editPostBox) {
                { SettingTextAction(text = "Change", onClick = { editPostBox = true }, modifier = Modifier.testTag("sync_post_box_change")) }
            } else null
        )
        if (editPostBox && !state.on) {
            PostBoxEditor(
                current = customServerUrl,
                buildServerUrl = buildServerUrl,
                onSave = actions.onSetServerUrl,
                onClose = { editPostBox = false }
            )
        }
        if (state.newerVersionSeen) {
            SettingNote("A newer version of StreamShield is syncing. Update this app to keep up.")
        }
    }

    if (inviteSheet && state.on) {
        AddDeviceSheet(
            invite = state.invite,
            onShowAgain = actions.onShowInvite,
            onAddComputer = {
                inviteSheet = false
                actions.onAddComputer()
            },
            // As after a scan: the sheet closes, and the result shows on the card.
            onPasteCode = {
                actions.onPasteCode()
                inviteSheet = false
            },
            onCopyInvite = actions.onCopyInvite,
            onSheetFocus = actions.onSheetFocus,
            onHide = actions.onHideInvite,
            onDismiss = { inviteSheet = false }
        )
    }
    if (devicesSheet && state.on) {
        DevicesSheet(state = state, now = now, onDismiss = { devicesSheet = false })
    }
    if (confirmStop) {
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            title = { Text("Stop syncing on this phone?") },
            text = { Text("Your library stays on this phone, and your other devices keep syncing.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmStop = false
                        actions.onStop()
                    },
                    modifier = Modifier.testTag("sync_stop_confirm")
                ) { Text("Stop syncing", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmStop = false }) { Text("Cancel") } }
        )
    }
    if (postBoxInfo) {
        InfoDialog(
            title = "About the post box",
            text = POST_BOX_INFO_TEXT,
            onDismiss = { postBoxInfo = false },
            moreLabel = "Full guide",
            onMore = { actions.onOpenGuide(SyncGuide.POST_BOX) }
        )
    }
    state.checkCode?.let { code ->
        CheckCodeDialog(code = code, onDismiss = actions.onDismissCheckCode)
    }
    state.pasteCheck?.let { check ->
        PasteCheckDialog(check = check, onConfirm = actions.onConfirmPaste, onCancel = actions.onCancelPaste)
    }
}

/** The question before a pasted code is used ([SyncUiState.pasteCheck]): its title. */
internal fun pasteCheckTitle(check: SyncPasteCheck): String =
    if (check.forComputer) "Send your library's key?" else "Join this library?"

/** ... what the code would do, the post box it names, and when to go on. */
internal fun pasteCheckText(check: SyncPasteCheck): String {
    val box = postBoxLabel(check.postBox)
    return if (check.forComputer) {
        "This code asks for your library's key, for a computer that uses the post box $box. " +
            "Continue only if you copied the code on your own computer."
    } else {
        "This code joins the library whose post box is $box, and shares this phone's library with it. " +
            "Continue only if you copied the code on your own phone."
    }
}

/** ... for a computer's code naming another post box than this library's: a warning (else null). */
internal fun pasteCheckWarning(check: SyncPasteCheck): String? = check.ownPostBox?.let { own ->
    "Your library's post box is ${postBoxLabel(own)}, not this one. A code from your own computer names " +
        "your post box, so this code may be someone else's."
}

/**
 * Before a pasted code is used: a clipboard is far easier for someone else to fill than the
 * camera's view, and the code would send this library's key (a computer's code) or join this
 * phone to a library (an invitation). Names the post box, warns when a computer's code names
 * another one than this library's; Cancel (or a tap outside) forgets the code.
 */
@Composable
private fun PasteCheckDialog(check: SyncPasteCheck, onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(pasteCheckTitle(check)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(pasteCheckText(check), style = MaterialTheme.typography.bodyMedium)
                pasteCheckWarning(check)?.let { warning ->
                    Text(
                        warning,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("sync_paste_warning")
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag("sync_paste_confirm")) {
                Text(if (check.forComputer) "Send" else "Join", modifier = Modifier.flareTint())
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("sync_paste_cancel")) { Text("Cancel") }
        }
    )
}

/** Under the check code: what to do if the computer shows another (someone else answered its code). */
internal const val SYNC_CHECK_HELP = "If it shows another number, choose No on the computer and make a new code."

/**
 * After answering a computer's join code (SPEC 6): the six digits the computer must show too.
 * The computer joins only when its user confirms they match; stays until closed.
 */
@Composable
private fun CheckCodeDialog(code: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Check the computer") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Check that the computer shows", style = MaterialTheme.typography.bodyMedium)
                Text(
                    code,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().flareTint().testTag("sync_check_code")
                )
                Text(
                    SYNC_CHECK_HELP,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("sync_check_done")) {
                Text("Done", modifier = Modifier.flareTint())
            }
        }
    )
}

/** "Devices" row: this phone and the others whose changes arrived. */
internal fun devicesSummary(state: SyncUiState): String {
    val others = state.otherDevices
    return when (others.size) {
        0 -> "Only this phone so far"
        1 -> "This phone and ${others[0]}"
        2 -> "This phone, ${others[0]} and ${others[1]}"
        else -> "This phone and ${others.size} others"
    }
}

/** The post box's address without the scheme ("sync.example.dev", "10.0.2.2:8787"), or "Not set". */
/**
 * "This is my first device" without a post box: the three steps (Cloudflare's page, its
 * buttons, paste the key), with the guide and the way to enter an address one already has.
 */
@Composable
private fun PostBoxSetupBlock(
    busy: Boolean,
    canRetry: Boolean,
    openWorkersPage: Boolean,
    line: String?,
    actions: SyncSettingsActions,
    onHaveAddress: () -> Unit
) {
    SettingBlock {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("sync_setup")) {
            Text(POST_BOX_SETUP_INTRO, style = MaterialTheme.typography.bodyMedium)
            Text(POST_BOX_SETUP_STEP_1, style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = actions.onOpenCloudflare, enabled = !busy, modifier = Modifier.testTag("sync_open_cloudflare")) {
                Text("Open Cloudflare", modifier = if (!busy) Modifier.flareTint() else Modifier)
            }
            Text(POST_BOX_SETUP_STEP_2, style = MaterialTheme.typography.bodyMedium)
            Text(POST_BOX_SETUP_STEP_3, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = actions.onPasteKey, enabled = !busy, modifier = Modifier.testTag("sync_paste_key")) {
                    Text("Paste the key", modifier = if (!busy) Modifier.flareTint() else Modifier)
                }
                if (canRetry) {
                    OutlinedButton(onClick = actions.onRetrySetup, enabled = !busy, modifier = Modifier.testTag("sync_setup_retry")) {
                        Text("Try again", modifier = if (!busy) Modifier.flareTint() else Modifier)
                    }
                }
            }
            line?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("sync_message")) }
            if (openWorkersPage) {
                OutlinedButton(onClick = actions.onOpenWorkersPage, enabled = !busy, modifier = Modifier.testTag("sync_open_workers_page")) {
                    Text("Open the Workers page", modifier = if (!busy) Modifier.flareTint() else Modifier)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                LearnMoreLink(onClick = { actions.onOpenGuide(SyncGuide.SET_UP) }, modifier = Modifier.testTag("sync_setup_learn_more"))
                TextButton(onClick = onHaveAddress, enabled = !busy, modifier = Modifier.testTag("sync_have_address")) {
                    Text("I have a post box address")
                }
            }
        }
    }
}

internal fun postBoxLabel(url: String): String {
    val u = url.trim()
    if (u.isEmpty()) return "Not set"
    return runCatching { URI(u).authority }.getOrNull()?.takeIf { it.isNotBlank() } ?: u
}

/** Under "Add a computer": a computer shows a code instead (scanned, or copied there and pasted). */
internal const val SYNC_ADD_COMPUTER_HELP = "A computer shows a code instead: scan it with this phone, or copy it there and paste it here"

/**
 * "Add a device": the invitation QR code (it holds the library's secret; hidden after 2 minutes,
 * when this sheet closes or the app is left) with "Copy code" for a phone that cannot scan (the
 * copy leaves the clipboard when the code hides), how to use it, and "Add a computer", which scans
 * the code a computer shows instead, or "Paste a code" for one copied from it.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AddDeviceSheet(
    invite: String?,
    onShowAgain: () -> Unit,
    onAddComputer: () -> Unit,
    onPasteCode: () -> Unit,
    onCopyInvite: () -> Boolean,
    onSheetFocus: (Boolean) -> Unit,
    onHide: () -> Unit,
    onDismiss: () -> Unit
) {
    // "Copied" belongs to the code shown when it was copied.
    var copied by remember(invite) { mutableStateOf(false) }
    val hide by rememberUpdatedState(onHide)
    DisposableEffect(Unit) { onDispose { hide() } }
    val reportFocus by rememberUpdatedState(onSheetFocus)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        // The sheet is a window of its own: its focus, not the activity's, says whether Android
        // lets the app see the clipboard while it shows (Copy code's release). Gone, it has none.
        val sheetFocused = LocalWindowInfo.current.isWindowFocused
        DisposableEffect(sheetFocused) {
            reportFocus(sheetFocused)
            onDispose { reportFocus(false) }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp)
        ) {
            Text("Add a device", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(16.dp))
            if (invite != null) {
                QrCodeImage(
                    text = invite,
                    contentDescription = "Invitation code",
                    modifier = Modifier.size(240.dp).testTag("sync_invite_qr")
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(SYNC_INVITE_HELP, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                Text(
                    "Shown for 2 minutes. Show it only to your own devices.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                // For a phone whose camera is refused or broken (the owner's choice): the same
                // code as text, marked sensitive, off the clipboard again when the code hides.
                TextButton(onClick = { copied = onCopyInvite() }, modifier = Modifier.testTag("sync_invite_copy")) {
                    Text(SyncPaste.COPY_LABEL, modifier = Modifier.flareTint())
                }
                if (copied) {
                    Text(
                        SyncPaste.COPIED,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.testTag("sync_invite_copied")
                    )
                }
            } else {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(240.dp)) {
                    Text(
                        "The code is hidden.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = onShowAgain, modifier = Modifier.testTag("sync_invite_again")) {
                    Text("Show the code again", modifier = Modifier.flareTint())
                }
            }
            Spacer(modifier = Modifier.height(20.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(onClick = onAddComputer, modifier = Modifier.testTag("sync_add_computer")) {
                    Icon(Icons.Default.Computer, contentDescription = null, modifier = Modifier.size(18.dp).flareTint())
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Add a computer", modifier = Modifier.flareTint())
                }
                TextButton(onClick = onPasteCode, modifier = Modifier.testTag("sync_add_computer_paste")) {
                    Text(SyncPaste.PASTE_LABEL, modifier = Modifier.flareTint())
                }
            }
            Text(
                SYNC_ADD_COMPUTER_HELP,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

/** "Devices": the library's devices, this one first, with when each was last seen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DevicesSheet(state: SyncUiState, now: Long, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Text(
                "Devices",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
            val devices = state.devices
            when {
                devices.isNullOrEmpty() -> Text(
                    if (state.devicesLoading || devices == null) "Loading…" else "Couldn't load the list. Check your connection.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp).testTag("sync_devices_status")
                )
                else -> devices.forEach { d ->
                    ListItem(
                        headlineContent = { Text(d.name) },
                        supportingContent = { Text(deviceSeenLabel(d, now)) },
                        leadingContent = {
                            Icon(
                                if (!d.isThisDevice && looksLikeComputer(d.name)) Icons.Default.Computer else Icons.Default.PhoneAndroid,
                                contentDescription = null,
                                modifier = Modifier.flareTint()
                            )
                        },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.testTag("sync_device_${d.id}")
                    )
                }
            }
            localHistoryLine(state.localHistory)?.let { line ->
                Text(
                    line,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).testTag("sync_local_history")
                )
            }
            Text(
                "To remove a device, stop syncing on it.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
            )
        }
    }
}

/**
 * Under the devices: imported history older than 90 days that stays on this phone (local
 * history, SPEC 4), "36,000 older videos stay on this phone"; null when there is none.
 */
internal fun localHistoryLine(videos: Int): String? = when {
    videos <= 0 -> null
    videos == 1 -> "1 older video stays on this phone"
    else -> "${String.format(java.util.Locale.US, "%,d", videos)} older videos stay on this phone"
}

/** "This phone", or when a device was last seen ("Last seen 5 minutes ago"). */
internal fun deviceSeenLabel(d: SyncDevice, now: Long): String = when {
    d.isThisDevice -> "This phone"
    d.lastSeen <= 0L -> "Not seen yet"
    else -> "Last seen ${formatAgo(d.lastSeen, now)}"
}

/** The extension names itself "Chrome on Windows", "Firefox on Linux" ...: a computer icon for those. */
private fun looksLikeComputer(name: String): Boolean =
    listOf("Chrome", "Firefox", "Edge", "Opera", "Brave", "Vivaldi", "Windows", "Mac", "Linux", "ChromeOS")
        .any { name.contains(it, ignoreCase = true) }

/**
 * A post box address that can be saved: an https address (plain http only to the PC, in test
 * builds), or empty when the build has its own.
 */
internal fun postBoxValid(text: String, buildServerUrl: String, allowLocalHttp: Boolean = SyncCodec.LOCAL_HTTP_ALLOWED): Boolean {
    val t = text.trim()
    return if (t.isEmpty()) buildServerUrl.isNotEmpty() else SyncCodec.isAllowedServerUrl(t, allowLocalHttp)
}

/**
 * The post box address, edited in place under its row (as the Ask key): blank uses the build's
 * own (when it has one), otherwise an https address. Save and Cancel close it.
 */
@Composable
private fun PostBoxEditor(current: String, buildServerUrl: String, onSave: (String) -> Unit, onClose: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(current) }
    val trimmed = text.trim()
    val valid = postBoxValid(trimmed, buildServerUrl)
    SettingBlock(bottom = 4.dp) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            label = { Text("Post box address") },
            placeholder = { Text(buildServerUrl.ifEmpty { "https://…" }) },
            isError = trimmed.isNotEmpty() && !valid,
            supportingText = {
                Text(
                    when {
                        trimmed.isNotEmpty() && !valid -> "Starts with https://"
                        buildServerUrl.isNotEmpty() -> "Leave empty for the app's own"
                        else -> "Starts with https://"
                    }
                )
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth().testTag("sync_post_box_input")
        )
    }
    SettingActions {
        TextButton(
            onClick = {
                onSave(trimmed)
                onClose()
            },
            enabled = valid,
            modifier = Modifier.testTag("sync_post_box_save")
        ) { Text("Save", modifier = if (valid) Modifier.flareTint() else Modifier) }
        TextButton(onClick = onClose, modifier = Modifier.testTag("sync_post_box_cancel")) {
            Text("Cancel", modifier = Modifier.flareTint())
        }
    }
}

package com.example.sync

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.SecureRandom

/**
 * "Paste a code" and "Copy code" (Settings → Sync, for a refused or broken camera): what a paste
 * decides, that a code read or copied does not stay on the clipboard, and that a copy is marked
 * sensitive. Robolectric's clipboard lets the app look at any time; Android 10+ does not once the
 * app is left, which [SyncPaste.stillHolds] covers.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SyncClipboardTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val cm: ClipboardManager get() = context.getSystemService(ClipboardManager::class.java)

    private val invite = SyncCodec.inviteQr("https://sync.example.dev", ByteArray(32).also { SecureRandom().nextBytes(it) })
    private val joinCode = SyncCodec.joinQr("https://sync.example.dev", "abcdefghijklmnop", ByteArray(65).also { it[0] = 4 })

    private fun clipText(): String? = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()

    @Test
    fun `a paste is empty, not a code, or a code as the scanner would take it`() {
        assertEquals(SyncPaste.Decision.Empty, SyncPaste.decide(null))
        assertEquals(SyncPaste.Decision.Empty, SyncPaste.decide(""))
        assertEquals(SyncPaste.Decision.Empty, SyncPaste.decide(" \n "))
        assertEquals(SyncPaste.Decision.NotACode, SyncPaste.decide("hello"))
        assertEquals(SyncPaste.Decision.NotACode, SyncPaste.decide("https://example.com/not-a-sync-code"))
        assertEquals(SyncPaste.Decision.NotACode, SyncPaste.decide("ss-sync:1:invite:broken"))
        assertEquals(SyncPaste.Decision.Code(invite), SyncPaste.decide(invite))
        assertEquals(SyncPaste.Decision.Code(invite), SyncPaste.decide("  $invite\n"))
        assertEquals(SyncPaste.Decision.Code(joinCode), SyncPaste.decide(joinCode))
    }

    @Test
    fun `after a paste the clipboard is cleared only if it still holds the code`() {
        assertTrue(SyncPaste.shouldClearAfterPaste(invite, invite))
        assertTrue(SyncPaste.shouldClearAfterPaste(" $invite\n", invite))
        assertFalse(SyncPaste.shouldClearAfterPaste("something copied since", invite))
        assertFalse(SyncPaste.shouldClearAfterPaste(null, invite))
    }

    @Test
    fun `a copied code is still there by its mark, or when the app cannot look, if no change was seen`() {
        assertTrue(SyncPaste.stillHolds("m1", readable = true, copiedMarker = "m1", changedSinceCopy = false))
        assertFalse(SyncPaste.stillHolds("m2", readable = true, copiedMarker = "m1", changedSinceCopy = false))
        assertFalse(SyncPaste.stillHolds(null, readable = true, copiedMarker = "m1", changedSinceCopy = false))
        // Android 10+ once the app is left: it cannot look, so what it saw while in front decides.
        assertTrue(SyncPaste.stillHolds(null, readable = false, copiedMarker = "m1", changedSinceCopy = false))
        assertFalse(SyncPaste.stillHolds(null, readable = false, copiedMarker = "m1", changedSinceCopy = true))
    }

    @Test
    fun `Paste a code with an empty clipboard says there is nothing to paste`() {
        SyncClipboard.clear(cm)
        assertEquals(SyncPaste.Decision.Empty, SyncClipboard(context).paste())
    }

    @Test
    fun `Paste a code with other text leaves it on the clipboard`() {
        cm.setPrimaryClip(ClipData.newPlainText("note", "shopping list"))
        assertEquals(SyncPaste.Decision.NotACode, SyncClipboard(context).paste())
        assertEquals("shopping list", clipText())
    }

    @Test
    fun `Paste a code takes a code off the clipboard`() {
        cm.setPrimaryClip(ClipData.newPlainText("", " $invite "))
        assertEquals(SyncPaste.Decision.Code(invite), SyncClipboard(context).paste())
        assertFalse(cm.hasPrimaryClip())
    }

    @Test
    @Config(sdk = [28])
    fun `on Android 9 the code is cleared too`() {
        cm.setPrimaryClip(ClipData.newPlainText("", joinCode))
        assertEquals(SyncPaste.Decision.Code(joinCode), SyncClipboard(context).paste())
        assertFalse(cm.hasPrimaryClip())
    }

    @Test
    fun `before Android 9 clearing puts an empty clip there`() {
        cm.setPrimaryClip(ClipData.newPlainText("", invite))
        SyncClipboard.clear(cm, sdk = 27)
        assertEquals("", clipText())
    }

    @Test
    fun `a link on the clipboard is not a code`() {
        cm.setPrimaryClip(ClipData.newRawUri("", android.net.Uri.parse("https://example.com/")))
        assertEquals(SyncPaste.Decision.NotACode, SyncClipboard(context).paste())
    }

    @Test
    @Config(sdk = [33])
    fun `Copy code marks the code sensitive on Android 13`() {
        assertTrue(SyncClipboard(context).copy(invite))
        assertEquals(invite, clipText())
        val description = cm.primaryClipDescription!!
        assertEquals(SyncPaste.CLIP_LABEL, description.label.toString())
        assertTrue(description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN))
        assertEquals(ClipDescription.EXTRA_IS_SENSITIVE, SyncPaste.EXTRA_IS_SENSITIVE)
        assertTrue(description.extras!!.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
    }

    @Test
    @Config(sdk = [28])
    fun `Copy code carries the same mark on older Android, for keyboards that read it`() {
        assertTrue(SyncClipboard(context).copy(invite))
        assertTrue(cm.primaryClipDescription!!.extras!!.getBoolean("android.content.extra.IS_SENSITIVE"))
    }

    @Test
    fun `a copied code comes off the clipboard when it is hidden`() {
        val clip = SyncClipboard(context)
        clip.copy(invite)
        clip.release(invite)
        assertFalse(cm.hasPrimaryClip())
    }

    @Test
    fun `something copied since stays on the clipboard`() {
        val clip = SyncClipboard(context)
        clip.copy(invite)
        cm.setPrimaryClip(ClipData.newPlainText("note", "copied since"))
        clip.release(invite)
        assertEquals("copied since", clipText())
    }

    @Test
    fun `only the copied code is released, once`() {
        val clip = SyncClipboard(context)
        clip.copy(invite)
        clip.release(joinCode)
        assertEquals(invite, clipText())
        clip.release(invite)
        assertNull(clipText())
        // The same text copied by hand afterwards is not the app's to clear.
        cm.setPrimaryClip(ClipData.newPlainText("", invite))
        clip.release(invite)
        assertEquals(invite, clipText())
    }
}

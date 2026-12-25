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
 * sensitive. Robolectric's clipboard lets the app look at any time and always tells it of changes;
 * Android 10+ does neither while none of the app's windows has focus, which [Android10Board]
 * stands in for (split screen, the notification shade, leaving the app).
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
    fun `a hidden copy is cleared by its mark, or when the app cannot look, only if it lost focus just now`() {
        val clear = SyncPaste.Release.CLEAR
        val keep = SyncPaste.Release.KEEP
        val later = SyncPaste.Release.CHECK_LATER
        fun decide(ours: Boolean, readable: Boolean, changed: Boolean = false, unseenMs: Long = 0L) =
            SyncPaste.releaseDecision(stillOurs = ours, readable = readable, changedSinceCopy = changed, unseenMs = unseenMs)
        // The app may look: whether the clip is its copy decides, whatever it saw or for how long
        // it was away.
        assertEquals(clear, decide(ours = true, readable = true))
        assertEquals(clear, decide(ours = true, readable = true, unseenMs = 60_000))
        assertEquals(keep, decide(ours = false, readable = true))
        assertEquals(keep, decide(ours = false, readable = true, unseenMs = 60_000))
        // Android 10+ without focus: it cannot look. In front until just now (the onStop after Home)
        // it saw every change, so it clears unless it saw one.
        assertEquals(clear, decide(ours = false, readable = false, unseenMs = 0))
        assertEquals(clear, decide(ours = false, readable = false, unseenMs = 400))
        assertEquals(clear, decide(ours = false, readable = false, unseenMs = SyncPaste.LEFT_JUST_NOW_MS))
        assertEquals(keep, decide(ours = false, readable = false, changed = true, unseenMs = 400))
        // Out of focus for longer (split screen, the notification shade, the 2 minutes ending
        // meanwhile): something may have been copied unseen, so it looks again once in front.
        assertEquals(later, decide(ours = false, readable = false, unseenMs = SyncPaste.LEFT_JUST_NOW_MS + 1))
        assertEquals(later, decide(ours = false, readable = false, unseenMs = 5_000))
        assertEquals(keep, decide(ours = false, readable = false, changed = true, unseenMs = 5_000))
    }

    @Test
    fun `time out of focus counts up to a pause just now, else until now`() {
        fun unseen(focused: Boolean = false, now: Long, copiedAt: Long = 0, lostAt: Long, pausedAt: Long? = null) =
            SyncPaste.unseenMs(focused, now, copiedAt, lostAt, pausedAt)
        assertEquals(0L, unseen(focused = true, now = 50_000, lostAt = 1_000))
        assertEquals(4_000L, unseen(now = 5_000, lostAt = 1_000))
        // Counted from the copy at the earliest.
        assertEquals(1_000L, unseen(now = 5_000, copiedAt = 4_000, lostAt = 1_000))
        // Leaving: paused 100 ms after losing focus, onStop 2.5 s later (a slow phone).
        assertEquals(100L, unseen(now = 3_600, lostAt = 1_000, pausedAt = 1_100))
        // Paused first, focus lost a moment later.
        assertEquals(0L, unseen(now = 2_000, lostAt = 1_000, pausedAt = 950))
        // Paused long ago (covered by another app's dialog, still visible): until now.
        assertEquals(119_000L, unseen(now = 120_000, lostAt = 1_000, pausedAt = 1_000))
        assertEquals(SyncPaste.STOP_AFTER_PAUSE_MS + 1, unseen(now = 1_000 + SyncPaste.STOP_AFTER_PAUSE_MS + 1, lostAt = 1_000, pausedAt = 1_000))
    }

    @Test
    fun `a pasted code is never printed`() {
        val decision = SyncPaste.decide(invite)
        assertTrue(decision is SyncPaste.Decision.Code)
        assertEquals(invite, (decision as SyncPaste.Decision.Code).code)
        assertFalse(decision.toString().contains(invite))
        assertFalse(decision.toString().contains(invite.substringAfterLast(':')))
        assertFalse("$decision".contains("ss-sync"))
    }

    @Test
    fun `the same post box is known in any spelling, another one is not`() {
        assertTrue(SyncPaste.samePostBox("https://sync.example.dev", "https://sync.example.dev"))
        assertTrue(SyncPaste.samePostBox("https://Sync.Example.dev/", " https://sync.example.dev "))
        assertTrue(SyncPaste.samePostBox("HTTPS://sync.example.dev:443", "https://sync.example.dev"))
        assertTrue(SyncPaste.samePostBox("http://10.0.2.2:8787", "http://10.0.2.2:8787/"))
        assertFalse(SyncPaste.samePostBox("https://sync.example.dev", "https://sync.example.dev.evil.example"))
        assertFalse(SyncPaste.samePostBox("https://sync.example.dev", "http://sync.example.dev"))
        assertFalse(SyncPaste.samePostBox("https://sync.example.dev", "https://sync.example.dev:8443"))
        assertFalse(SyncPaste.samePostBox("https://sync.example.dev/a", "https://sync.example.dev/b"))
        assertFalse(SyncPaste.samePostBox("", ""))
        assertFalse(SyncPaste.samePostBox("not an address", "not an address"))
    }

    /**
     * Android 10+'s clipboard rules, which Robolectric's does not follow: an app none of whose
     * windows has focus sees nothing (empty description and text) and hears of no change, but may
     * still write or clear it.
     */
    private class Android10Board : SyncClipboard.Board {
        var inFront = true
        var refuseWrites = false
        var clip: ClipData? = null
            private set
        private var onChange: (() -> Unit)? = null
        /** When each clip was put there, as Android's ClipDescription.getTimestamp tells it. */
        private val stamps = java.util.IdentityHashMap<ClipDescription, Long>()
        private var nextStamp = 1L

        val text: String? get() = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()

        /** Another app (or the person, elsewhere) copies [text]. */
        fun copiedElsewhere(text: String) = set(ClipData.newPlainText("other", text))

        /** The emulator's clipboard sharing: the PC's clipboard puts the same text back as its own clip. */
        fun putBackByThePc() = set(ClipData.newPlainText("host clipboard", text))

        private fun set(c: ClipData?) {
            clip = c
            c?.let { stamps[it.description] = nextStamp++ }
            if (inFront) onChange?.invoke()
        }

        override fun description(): ClipDescription? = if (inFront) clip?.description else null
        override fun text(): CharSequence? = if (inFront) text else null
        override fun write(clip: ClipData) {
            if (refuseWrites) throw SecurityException("refused")
            set(clip)
        }
        override fun clear() = set(null)
        override fun listen(onChange: (() -> Unit)?) {
            this.onChange = onChange
        }
        override fun stamp(description: ClipDescription): Long? = stamps[description]
    }

    /** A clipboard on Android 10+ with a clock, and the app's focus reported as its windows would. */
    private inner class Phone {
        var now = 1_000_000L
        val board = Android10Board()
        val clip = SyncClipboard(board) { now }

        init {
            clip.onWindowFocus(SyncClipboard.Window.ACTIVITY, true)
        }

        /** The Add a device sheet opens (its own window takes the focus) and its code is copied. */
        fun openSheetAndCopy() {
            clip.onWindowFocus(SyncClipboard.Window.ACTIVITY, false)
            clip.onWindowFocus(SyncClipboard.Window.SHEET, true)
            assertTrue(clip.copy(invite))
            assertEquals(invite, board.text)
        }

        /** None of the app's windows has the focus any more (another app's window or the shade has it). */
        fun loseFocus() {
            board.inFront = false
            clip.onWindowFocus(SyncClipboard.Window.SHEET, false)
            clip.onWindowFocus(SyncClipboard.Window.ACTIVITY, false)
        }

        fun regainFocus(window: SyncClipboard.Window = SyncClipboard.Window.SHEET) {
            board.inFront = true
            clip.onWindowFocus(window, true)
        }
    }

    @Test
    fun `split screen - something copied in the other app while away is not cleared when the code expires`() {
        val p = Phone()
        p.openSheetAndCopy()
        // The person pastes in the other half, then copies something there: the app hears nothing.
        p.loseFocus()
        p.now += 30_000
        p.board.copiedElsewhere("copied in the other app")
        p.now += 90_000
        p.clip.release(invite) // its 2 minutes ended, still in split screen
        assertEquals("copied in the other app", p.board.text)
        // Back in front: the app looks, and it is not its copy.
        p.regainFocus()
        assertEquals("copied in the other app", p.board.text)
    }

    @Test
    fun `a code copied from the notification shade survives leaving the app from there`() {
        val p = Phone()
        p.openSheetAndCopy()
        // The shade comes down (focus lost), a notification's Copy puts a one-time code there,
        // then a notification opens another app: onStop hides the invitation.
        p.loseFocus()
        p.now += 2_500
        p.board.copiedElsewhere("123456")
        p.now += 1_500
        p.clip.release(invite)
        assertEquals("123456", p.board.text)
    }

    @Test
    fun `leaving the app with Home takes the copied code off at onStop`() {
        val p = Phone()
        p.openSheetAndCopy()
        p.now += 20_000
        p.loseFocus()
        p.now += 400 // onStop, which hides the invitation
        p.clip.release(invite)
        assertNull("cleared although the app could not look", p.board.clip)
    }

    @Test
    fun `leaving on a slow phone still takes the copied code off, as the pause came at once`() {
        val p = Phone()
        p.openSheetAndCopy()
        p.now += 5_000
        p.loseFocus()
        p.now += 100
        p.clip.onActivityPaused(true)
        p.now += 2_400 // onStop only now
        p.clip.release(invite)
        assertNull(p.board.clip)
    }

    @Test
    fun `leaving from the notification shade after copying there keeps that copy, pause or not`() {
        val p = Phone()
        p.openSheetAndCopy()
        p.loseFocus() // the shade comes down: no pause
        p.now += 2_000
        p.board.copiedElsewhere("123456")
        p.now += 800
        p.clip.onActivityPaused(true) // a notification opens another app
        p.now += 600
        p.clip.release(invite)
        assertEquals("123456", p.board.text)
    }

    @Test
    fun `covered by another app's window for long, a copy made there survives the code expiring`() {
        val p = Phone()
        p.openSheetAndCopy()
        p.loseFocus()
        p.clip.onActivityPaused(true) // another app's dialog over the app, still visible
        p.now += 5_000
        p.board.copiedElsewhere("copied in the dialog")
        p.now += 110_000
        p.clip.release(invite) // its 2 minutes end
        assertEquals("copied in the dialog", p.board.text)
        p.clip.onActivityPaused(false)
        p.regainFocus(SyncClipboard.Window.ACTIVITY)
        assertEquals("copied in the dialog", p.board.text)
    }

    @Test
    fun `a change seen while in front is someone else's copy, also once the app cannot look`() {
        val p = Phone()
        p.openSheetAndCopy()
        p.board.copiedElsewhere("copied since")
        p.loseFocus()
        p.now += 300
        p.clip.release(invite)
        assertEquals("copied since", p.board.text)
    }

    @Test
    fun `the code expiring while away is cleared once the app is back in front, if it is still there`() {
        val p = Phone()
        p.openSheetAndCopy()
        p.loseFocus()
        p.now += 120_000
        p.clip.release(invite)
        assertEquals("not looked at yet: left alone", invite, p.board.text)
        // Focus comes back to the activity (the sheet was closed meanwhile): it looks and clears.
        p.regainFocus(SyncClipboard.Window.ACTIVITY)
        assertNull(p.board.clip)
        // Only once: the same text put there by hand later is not the app's to clear.
        p.board.copiedElsewhere(invite)
        p.loseFocus()
        p.regainFocus()
        assertEquals(invite, p.board.text)
    }

    @Test
    fun `a change made while away is seen on coming back, so a later release leaves it`() {
        val p = Phone()
        p.openSheetAndCopy()
        p.loseFocus()
        p.now += 5_000
        p.board.copiedElsewhere("copied while away")
        p.regainFocus()
        // Now the app may look anyway; and if it cannot at the release (left at once), what it saw
        // on coming back counts.
        p.loseFocus()
        p.now += 200
        p.clip.release(invite)
        assertEquals("copied while away", p.board.text)
    }

    @Test
    fun `moving the focus between the app's own windows changes nothing`() {
        val p = Phone()
        p.openSheetAndCopy()
        // The sheet closes: the activity's window takes the focus back, with a moment between.
        p.clip.onWindowFocus(SyncClipboard.Window.SHEET, false)
        p.clip.onWindowFocus(SyncClipboard.Window.ACTIVITY, true)
        assertEquals(invite, p.board.text)
        p.clip.release(invite)
        assertNull(p.board.clip)
    }

    @Test
    fun `the same code put back at once by the emulator's clipboard sharing is still the copy`() {
        val p = Phone()
        p.openSheetAndCopy()
        p.now += 300
        p.board.putBackByThePc()
        assertEquals(invite, p.board.text)
        p.now += 10_000
        // Closing the sheet: the put-back clip is known by when it was put there.
        p.clip.release(invite)
        assertNull(p.board.clip)
    }

    @Test
    fun `a put-back copy is still cleared when the app is left, or later once back in front`() {
        val p = Phone()
        p.openSheetAndCopy()
        p.now += 200
        p.board.putBackByThePc()
        p.loseFocus()
        p.now += 300
        p.clip.release(invite) // onStop after Home
        assertNull(p.board.clip)

        val q = Phone()
        q.openSheetAndCopy()
        q.now += 200
        q.board.putBackByThePc()
        q.loseFocus()
        q.now += 120_000
        q.clip.release(invite) // expired while away
        assertEquals(invite, q.board.text)
        q.regainFocus()
        assertNull(q.board.clip)
    }

    @Test
    fun `something else copied soon after, or the same text much later, is not taken for the copy`() {
        val p = Phone()
        p.openSheetAndCopy()
        p.now += 500
        p.board.copiedElsewhere("something else")
        p.clip.release(invite)
        assertEquals("something else", p.board.text)

        val q = Phone()
        q.openSheetAndCopy()
        q.now += SyncPaste.PUT_BACK_MS + 1
        q.board.putBackByThePc()
        q.clip.release(invite)
        assertEquals("too late to be a put-back: someone's own copy of it", invite, q.board.text)
    }

    @Test
    fun `a copy Android refused leaves the clipboard and the earlier state alone`() {
        val p = Phone()
        p.clip.onWindowFocus(SyncClipboard.Window.ACTIVITY, false)
        p.clip.onWindowFocus(SyncClipboard.Window.SHEET, true)
        p.board.copiedElsewhere("the person's own text")
        p.board.refuseWrites = true
        assertFalse(p.clip.copy(invite))
        // Hidden at onStop right after (the app cannot look): nothing of the app's to clear.
        p.loseFocus()
        p.now += 300
        p.clip.release(invite)
        assertEquals("the person's own text", p.board.text)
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

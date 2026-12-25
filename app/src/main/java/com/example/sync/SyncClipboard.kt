package com.example.sync

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import java.util.UUID

/**
 * "Paste a code" and "Copy code" in Settings → Sync, for when the camera is refused or does not
 * work (the owner's decision, 25 December 2026: an invitation holds the library's secret and
 * passes through the clipboard; accepted). The decisions are here, Android's clipboard is in
 * [SyncClipboard].
 */
object SyncPaste {

    /** The text button next to every scan button. */
    const val PASTE_LABEL = "Paste a code"

    /** The text button under the invitation code. */
    const val COPY_LABEL = "Copy code"

    const val NOTHING_TO_PASTE = "Nothing to paste yet. Copy the code on your other device, then tap Paste a code."

    /**
     * Under the invitation once copied. The code leaves the clipboard when the sheet closes, after
     * its 2 minutes or when the app is left, as the code on screen does.
     */
    const val COPIED = "Copied. Paste it on your other phone within 2 minutes, while this stays open."

    /** What the clipboard held when "Paste a code" was tapped. */
    sealed interface Decision {
        data object Empty : Decision
        data object NotACode : Decision
        /** A StreamShield sync code (whatever [SyncCodec.parseQr] accepts), trimmed as a scan is. */
        data class Code(val code: String) : Decision
    }

    fun decide(text: CharSequence?): Decision {
        val s = text?.toString()?.trim().orEmpty()
        return when {
            s.isEmpty() -> Decision.Empty
            SyncCodec.parseQr(s) == null -> Decision.NotACode
            else -> Decision.Code(s)
        }
    }

    /** After a code was read: clear the clipboard only if it still holds that code (not something copied since). */
    fun shouldClearAfterPaste(current: CharSequence?, code: String): Boolean = current?.toString()?.trim() == code

    /**
     * Whether a copied code is still on the clipboard when it is hidden. [marker] is the marker
     * in the clipboard's description, if Android let the app see the description
     * ([readable]; Android 10+ shows it only to the app in front, so not once the app is left);
     * otherwise whether the clipboard changed since the copy, as far as the app saw while it was
     * in front ([changedSinceCopy]). An empty clipboard also reads as not readable: clearing it
     * again changes nothing.
     */
    fun stillHolds(marker: String?, readable: Boolean, copiedMarker: String, changedSinceCopy: Boolean): Boolean =
        if (readable) marker == copiedMarker else !changedSinceCopy

    /** Android's "sensitive" mark (`ClipDescription.EXTRA_IS_SENSITIVE`, API 33; the same key is read below 33). */
    const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"

    /** The app's own mark on a copied code: a random value per copy, so it is known again without reading the text. */
    const val EXTRA_MARKER = "com.example.sync.CLIP_MARKER"

    /** The clipboard's label for a copied code (seen by keyboards and clipboard tools; not the code). */
    const val CLIP_LABEL = "StreamShield sync code"

    /**
     * A copied code: plain text marked sensitive, so Android 13+'s clipboard preview (and keyboards
     * that read the mark) hide it, and marked with [marker].
     */
    fun sensitiveClip(code: String, marker: String): ClipData =
        ClipData.newPlainText(CLIP_LABEL, code).apply {
            description.extras = PersistableBundle().apply {
                putBoolean(EXTRA_IS_SENSITIVE, true)
                putString(EXTRA_MARKER, marker)
            }
        }

    fun markerOf(description: ClipDescription?): String? = description?.extras?.getString(EXTRA_MARKER)
}

/**
 * The clipboard for sync codes. Read only when "Paste a code" is tapped (never in the background;
 * Android 12+ says so with its own note), and a code read is taken off the clipboard. "Copy code"
 * puts the invitation there marked sensitive and takes it off again when the code is hidden
 * ([release]: the sheet closes, its 2 minutes end, the app is left), unless something else was
 * copied since. Never logs a code. Called on the main thread.
 */
class SyncClipboard(private val context: Context) {

    private val clipboard: ClipboardManager?
        get() = context.getSystemService(ClipboardManager::class.java)

    /** The invitation copied and not yet released, its marker, and whether the clipboard changed since. */
    private var copied: String? = null
    private var copiedMarker: String? = null
    private var changedSinceCopy = false
    private var listening = false

    /**
     * Android tells the app about clipboard changes only while it is in front (Android 10+): a
     * change seen there means the copied code is gone, which [release] needs once the app is left
     * and cannot look any more.
     */
    private val listener = ClipboardManager.OnPrimaryClipChangedListener {
        val marker = copiedMarker ?: return@OnPrimaryClipChangedListener
        val description = runCatching { clipboard?.primaryClipDescription }.getOrNull()
        if (SyncPaste.markerOf(description) != marker) changedSinceCopy = true
    }

    /** "Paste a code": what the clipboard holds, decided; a code is taken off the clipboard. */
    fun paste(): SyncPaste.Decision {
        val cm = clipboard ?: return SyncPaste.Decision.Empty
        val decision = SyncPaste.decide(read(cm))
        if (decision is SyncPaste.Decision.Code && SyncPaste.shouldClearAfterPaste(read(cm), decision.code)) {
            clear(cm)
        }
        return decision
    }

    /** "Copy code": [code] on the clipboard, marked sensitive. False if Android refused. */
    fun copy(code: String): Boolean {
        val cm = clipboard ?: return false
        val marker = UUID.randomUUID().toString()
        copied = code
        copiedMarker = marker
        changedSinceCopy = false
        if (!listening) {
            runCatching { cm.addPrimaryClipChangedListener(listener) }
            listening = true
        }
        return runCatching { cm.setPrimaryClip(SyncPaste.sensitiveClip(code, marker)) }.isSuccess
    }

    /** [code] was hidden: if it is the one copied and still on the clipboard, take it off. */
    fun release(code: String) {
        if (code != copied) return
        val marker = copiedMarker
        val changed = changedSinceCopy
        copied = null
        copiedMarker = null
        changedSinceCopy = false
        val cm = clipboard ?: return
        if (listening) {
            runCatching { cm.removePrimaryClipChangedListener(listener) }
            listening = false
        }
        if (marker == null) return
        val description = runCatching { cm.primaryClipDescription }.getOrNull()
        if (SyncPaste.stillHolds(SyncPaste.markerOf(description), description != null, marker, changed)) clear(cm)
    }

    private fun read(cm: ClipboardManager): CharSequence? {
        val item = runCatching { cm.primaryClip }.getOrNull()?.takeIf { it.itemCount > 0 }?.getItemAt(0) ?: return null
        // Text only: a link or an intent on the clipboard is not a code (and reading what a link
        // points to could block).
        return item.text ?: item.uri?.toString() ?: item.intent?.toUri(0)
    }

    companion object {
        /**
         * Empties the clipboard: [ClipboardManager.clearPrimaryClip] from API 28, an empty clip
         * before. [sdk] lets tests take the older way.
         */
        fun clear(cm: ClipboardManager, sdk: Int = Build.VERSION.SDK_INT) {
            runCatching {
                if (Build.VERSION.SDK_INT >= 28 && sdk >= 28) cm.clearPrimaryClip()
                else cm.setPrimaryClip(ClipData.newPlainText("", ""))
            }
        }
    }
}

package com.example.sync

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.os.SystemClock
import android.util.Log
import com.example.BuildConfig
import java.net.URI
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
     * Under the invitation once copied. An invitation holds the library's secret itself and never
     * stops working (SPEC 6), so this must not sound short-lived: only the clipboard's copy goes
     * (when the sheet closes or the app is left, and after 2 minutes). Pasted into a message or a
     * note, it would stay in that history and its backups for good.
     */
    const val COPIED = "Copied. This code is the key to your library: paste it only into StreamShield on your own " +
        "phone, never into a message or a note. It leaves the clipboard when you close this or leave the app, " +
        "and after 2 minutes."

    /** What the clipboard held when "Paste a code" was tapped. */
    sealed interface Decision {
        data object Empty : Decision
        data object NotACode : Decision

        /**
         * A StreamShield sync code (whatever [SyncCodec.parseQr] accepts), trimmed as a scan is.
         * An invitation holds the library's secret: [toString] never shows it, so a log line, an
         * assertion or a crash message that prints a decision cannot leak it.
         */
        data class Code(val code: String) : Decision {
            override fun toString(): String = "Code(<redacted>)"
        }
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

    /** What [SyncClipboard.release] does with a copied code that was hidden. */
    enum class Release {
        /** Take it off the clipboard. */
        CLEAR,
        /** Leave the clipboard alone: it holds something else now. */
        KEEP,
        /** The app cannot tell now: look again the next time it is in front. */
        CHECK_LATER
    }

    /**
     * How long after the app lost focus a release may still go by what it saw while in front: the
     * usual onStop after Home or Back comes well within this, and copying something else in the
     * meantime (notification shade, another window) takes longer.
     */
    const val LEFT_JUST_NOW_MS = 1_500L

    /**
     * How long after the activity paused a release may count the time out of focus only up to the
     * pause: leaving (Home, Back, another app opening) pauses at once, and the onStop that hides
     * the code follows within about a second (1.1 s after losing focus on the emulator), while
     * nothing can be copied meanwhile. Paused for longer, the app may be covered but still visible
     * (another app's dialog), where something could be copied.
     */
    const val STOP_AFTER_PAUSE_MS = 3_000L

    /**
     * How long the app has been out of focus since a copy, as far as a release is concerned
     * ([releaseDecision]): 0 while one of its windows has focus; up to the pause if it paused just
     * now ([STOP_AFTER_PAUSE_MS]); else until [now]. Counted from the copy at the earliest (a tap,
     * so the app was in front then even if a focus report was missed).
     */
    fun unseenMs(focused: Boolean, now: Long, copiedAt: Long, focusLostAt: Long, pausedAt: Long?): Long {
        if (focused) return 0L
        val from = maxOf(focusLostAt, copiedAt)
        val leaving = pausedAt != null && now - pausedAt <= STOP_AFTER_PAUSE_MS
        return if (leaving) (pausedAt!! - from).coerceAtLeast(0L) else now - from
    }

    /**
     * How soon after a copy the same text coming back as a clip of someone else's still counts as
     * the app's copy. The emulator's clipboard sharing does that: the copy goes to the PC's
     * clipboard and comes back at once as a new "host clipboard" clip, without the app's marker.
     */
    const val PUT_BACK_MS = 2_000L

    /**
     * Whether a copied code is taken off the clipboard when it is hidden. If Android let the app
     * look ([readable]), whether the clip is still the app's copy ([stillOurs]: its marker) decides.
     * Android 10+ shows the clipboard only to the app in front (any of its windows focused) and
     * tells only that app about changes, so otherwise what the app saw counts only up to when it
     * lost focus: if it saw a change ([changedSinceCopy]) the clipboard is someone else's; if it
     * has been out of focus for at most [LEFT_JUST_NOW_MS] since the copy ([unseenMs]; 0 while in
     * front) nothing else can have been copied, and it clears; after longer (split screen,
     * the notification shade open, the 2 minutes ending meanwhile) it looks again once in front.
     * An empty clipboard also reads as not readable; clearing it again changes nothing.
     */
    fun releaseDecision(
        stillOurs: Boolean,
        readable: Boolean,
        changedSinceCopy: Boolean,
        unseenMs: Long
    ): Release = when {
        readable -> if (stillOurs) Release.CLEAR else Release.KEEP
        changedSinceCopy -> Release.KEEP
        unseenMs <= LEFT_JUST_NOW_MS -> Release.CLEAR
        else -> Release.CHECK_LATER
    }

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

    /**
     * Whether two post box addresses name the same post box: scheme and host in any case, a
     * default port written or not, trailing slashes. A computer's join code names the post box its
     * person entered, which is the one this phone shows under Post box ([SyncController.onPasted]
     * warns when they differ).
     */
    fun samePostBox(a: String, b: String): Boolean {
        val ka = postBoxKey(a)
        return ka != null && ka == postBoxKey(b)
    }

    private fun postBoxKey(url: String): String? = try {
        val u = URI(url.trim())
        val scheme = u.scheme?.lowercase()
        val host = u.host?.lowercase()
        if (scheme == null || host == null) {
            null
        } else {
            val port = when {
                u.port != -1 -> u.port
                scheme == "https" -> 443
                scheme == "http" -> 80
                else -> -1
            }
            "$scheme://$host:$port${u.rawPath.orEmpty().trimEnd('/')}"
        }
    } catch (e: Exception) {
        null
    }
}

/**
 * The clipboard for sync codes. Read only when "Paste a code" is tapped (never in the background;
 * Android 12+ says so with its own note), and a code read is taken off the clipboard. "Copy code"
 * puts the invitation there marked sensitive and takes it off again when the code is hidden
 * ([release]: the sheet closes, its 2 minutes end, the app is left), unless something else was
 * copied since. Android 10+ lets only the app in front look at the clipboard or hear of its
 * changes, so the app's windows report their focus ([onWindowFocus]): a release that cannot look
 * goes by what the app saw only if it lost focus just now ([SyncPaste.releaseDecision]), else it
 * looks again when the app is in front. The same text put back at once as a clip of its own (the
 * emulator's clipboard sharing) still counts as the copy ([SyncPaste.PUT_BACK_MS]). Never logs a
 * code. Called on the main thread.
 */
class SyncClipboard internal constructor(
    private val board: Board,
    private val clock: () -> Long = SystemClock::elapsedRealtime
) {
    constructor(context: Context) : this(AndroidBoard(context))

    /**
     * Android's clipboard as used here. Tests stand in for Android 10+'s rules, which
     * Robolectric's clipboard does not follow (an app not in front sees nothing and hears of no
     * change).
     */
    internal interface Board {
        /** The clip's description; null when the clipboard is empty or the app may not look. */
        fun description(): ClipDescription?

        /** The first item as text; null as for [description]. */
        fun text(): CharSequence?

        /** Puts [clip] on the clipboard; throws if Android refuses. */
        fun write(clip: ClipData)

        fun clear()

        /** [onChange] on each change Android tells the app about; null stops. */
        fun listen(onChange: (() -> Unit)?)

        /** When the clip of [description] was put on the clipboard (Android 8+; null where unknown): it tells clips apart. */
        fun stamp(description: ClipDescription): Long?
    }

    /** The app's windows whose focus counts: the activity's, and the Add a device sheet's own. */
    enum class Window { ACTIVITY, SHEET }

    /**
     * How the copied clip is known again without reading its text: the app's [marker], or, once
     * the same text came back as a clip of its own right after the copy ([SyncPaste.PUT_BACK_MS]),
     * when that clip was put there ([stamp]).
     */
    private class Ours(val marker: String?, val stamp: Long?) {
        fun isIn(board: Board, description: ClipDescription?): Boolean = description != null &&
            ((marker != null && SyncPaste.markerOf(description) == marker) || (stamp != null && board.stamp(description) == stamp))
    }

    /** The invitation copied and not yet released, how it is known, when it was copied, and whether the clipboard changed since. */
    private var copied: String? = null
    private var ours: Ours? = null
    private var copiedAt = 0L
    private var changedSinceCopy = false

    /** A release that could not look ([SyncPaste.Release.CHECK_LATER]): looked at when the app is in front again. */
    private var pending: Ours? = null

    /** The app's windows that have focus, when the last of them lost it, and when the activity paused (null: not paused). */
    private val focused = HashSet<Window>()
    private var focusLostAt = 0L
    private var pausedAt: Long? = null

    /** "Paste a code": what the clipboard holds, decided; a code is taken off the clipboard. */
    fun paste(): SyncPaste.Decision {
        val decision = SyncPaste.decide(board.text())
        if (decision is SyncPaste.Decision.Code && SyncPaste.shouldClearAfterPaste(board.text(), decision.code)) {
            board.clear()
        }
        return decision
    }

    /**
     * "Copy code": [code] on the clipboard, marked sensitive. False if Android refused; then
     * nothing is recorded, so a later release cannot clear what the person had there.
     */
    fun copy(code: String): Boolean {
        val marker = UUID.randomUUID().toString()
        if (runCatching { board.write(SyncPaste.sensitiveClip(code, marker)) }.isFailure) return false
        copied = code
        ours = Ours(marker, null)
        copiedAt = clock()
        changedSinceCopy = false
        // The new copy replaced whatever an earlier release left to look at.
        pending = null
        board.listen(::onClipChanged)
        return true
    }

    /**
     * A change Android told the app about (Android 10+: only while it is in front): unless it is
     * the app's own copy, the copied code is gone. The same text back right after the copy as a
     * clip of its own (the emulator's clipboard sharing) is still the code: known from then on by
     * when it was put there.
     */
    private fun onClipChanged() {
        val known = ours ?: return
        val description = board.description()
        if (known.isIn(board, description)) return
        if (description != null && clock() - copiedAt <= SyncPaste.PUT_BACK_MS &&
            board.text()?.toString()?.trim() == copied
        ) {
            val stamp = board.stamp(description)
            if (stamp != null) {
                ours = Ours(null, stamp)
                return
            }
        }
        changedSinceCopy = true
    }

    /** [code] was hidden: if it is the one copied and still on the clipboard, take it off. */
    fun release(code: String) {
        if (code != copied) return
        val known = ours ?: return
        val changed = changedSinceCopy
        val unseen = unseenMs()
        copied = null
        ours = null
        changedSinceCopy = false
        board.listen(null)
        val description = board.description()
        val decision = SyncPaste.releaseDecision(known.isIn(board, description), description != null, changed, unseen)
        when (decision) {
            SyncPaste.Release.CLEAR -> board.clear()
            SyncPaste.Release.KEEP -> Unit
            SyncPaste.Release.CHECK_LATER -> pending = known
        }
        // Test builds only, and never the code: how the release went, for checking on a device.
        if (BuildConfig.WEBVIEW_DEBUG) {
            Log.d(TAG, "Copy code released: $decision (could look ${description != null}, change seen $changed, away ${unseen} ms, put back ${known.marker == null})")
        }
    }

    /**
     * One of the app's windows gained or lost focus. When the app is in front again after none
     * had it, what changed meanwhile unseen is looked at: a copy still out is known to be gone, and
     * a release that could not look clears the clipboard if it still holds that copy.
     */
    fun onWindowFocus(window: Window, hasFocus: Boolean) {
        val before = focused.isNotEmpty()
        if (hasFocus) focused += window else focused -= window
        val after = focused.isNotEmpty()
        if (before && !after) focusLostAt = clock()
        if (!before && after) backInFront()
    }

    private fun backInFront() {
        if (ours == null && pending == null) return
        val description = board.description()
        ours?.let { if (!it.isIn(board, description)) changedSinceCopy = true }
        pending?.let {
            pending = null
            val clear = it.isIn(board, description)
            if (clear) board.clear()
            if (BuildConfig.WEBVIEW_DEBUG) Log.d(TAG, "Copy code looked at again in front: ${if (clear) "CLEAR" else "KEEP"}")
        }
    }

    /** The activity paused (leaving, or covered) and has not resumed since; its onStop hides the code. */
    fun onActivityPaused(paused: Boolean) {
        pausedAt = if (paused) clock() else null
    }

    private fun unseenMs(): Long =
        SyncPaste.unseenMs(focused.isNotEmpty(), clock(), copiedAt, focusLostAt, pausedAt)

    /** Android's own clipboard. */
    private class AndroidBoard(private val context: Context) : Board {
        private val cm: ClipboardManager?
            get() = context.getSystemService(ClipboardManager::class.java)
        private var listener: ClipboardManager.OnPrimaryClipChangedListener? = null

        override fun description(): ClipDescription? = runCatching { cm?.primaryClipDescription }.getOrNull()

        override fun text(): CharSequence? {
            val item = runCatching { cm?.primaryClip }.getOrNull()?.takeIf { it.itemCount > 0 }?.getItemAt(0) ?: return null
            // Text only: a link or an intent on the clipboard is not a code (and reading what a
            // link points to could block).
            return item.text ?: item.uri?.toString() ?: item.intent?.toUri(0)
        }

        override fun write(clip: ClipData) {
            (cm ?: throw IllegalStateException("no clipboard")).setPrimaryClip(clip)
        }

        override fun clear() {
            cm?.let { clear(it) }
        }

        override fun stamp(description: ClipDescription): Long? =
            if (Build.VERSION.SDK_INT >= 26) description.timestamp.takeIf { it > 0L } else null

        override fun listen(onChange: (() -> Unit)?) {
            val cm = cm ?: return
            listener?.let { runCatching { cm.removePrimaryClipChangedListener(it) } }
            listener = null
            if (onChange != null) {
                val l = ClipboardManager.OnPrimaryClipChangedListener { onChange() }
                if (runCatching { cm.addPrimaryClipChangedListener(l) }.isSuccess) listener = l
            }
        }
    }

    companion object {
        private const val TAG = "SyncClipboard"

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

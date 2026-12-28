package com.example.nativeplayer

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.CaptioningManager
import androidx.core.content.ContextCompat

/**
 * Whether captions show when the native video player opens a video ([NativeCaptionRule.shownAtOpen];
 * until 28 Dec 2026 such videos stayed on the page's player):
 * - YouTube's own choice on m.youtube.com (the `cc` field of the player page's state reports,
 *   which only m.youtube pages send; YouTube Music's reports leave it out), and the native CC
 *   button's ([choose]: saved here and in the page's own key, shield.js `setCaptionsChosen`, so
 *   the page's player and later videos follow it, as YouTube's CC button remembers). The last
 *   value is kept in SharedPreferences `native_video`, so the first video after a cold start (the
 *   player page is still empty then) follows it too;
 * - Android's own caption setting (Accessibility → Caption preferences, [CaptioningManager]).
 * [report] may be called from the bridge thread.
 */
class PageCaptions(private val context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Volatile
    var pageOn: Boolean = prefs.getBoolean(KEY, false)
        private set

    /** When the native CC button chose last (elapsed ms; 0: never). */
    @Volatile
    private var chosenAt = 0L

    /**
     * The page's `cc` (only m.youtube reports carry it). For [CHOICE_HOLD_MS] after the native CC
     * button chose, a report saying otherwise is the page's old value (its report was on its way,
     * or its 5 s cache), not a new choice.
     */
    fun report(on: Boolean, now: Long = android.os.SystemClock.elapsedRealtime()) {
        if (on == pageOn) return
        if (chosenAt > 0L && now - chosenAt < CHOICE_HOLD_MS) return
        pageOn = on
        prefs.edit().putBoolean(KEY, on).apply()
    }

    /** The native CC button turned captions [on] (the page is told too: shield.js setCaptionsChosen). */
    fun choose(on: Boolean, now: Long = android.os.SystemClock.elapsedRealtime()) {
        chosenAt = now
        pageOn = on
        prefs.edit().putBoolean(KEY, on).apply()
    }

    /** Android's own captions are on (read at each open). */
    fun systemOn(): Boolean = try {
        (context.getSystemService(Context.CAPTIONING_SERVICE) as? CaptioningManager)?.isEnabled == true
    } catch (_: Exception) {
        false
    }

    /** Captions are wanted: the page's last choice or Android's setting. */
    fun wanted(): Boolean = pageOn || systemOn()

    companion object {
        const val PREFS = "native_video"
        private const val KEY = "page_captions"

        /** The page's reports against the CC button's choice are ignored this long after it (ms). */
        const val CHOICE_HOLD_MS = 8_000L
    }
}

/**
 * Test builds only (debug, or made with -PwebviewDebug=true; registered in
 * StreamShieldApplication): makes the native player give its video up now, as if it had failed,
 * so testers can check the handover to the page's player (position, notification, history):
 *
 *     adb shell am broadcast -a com.example.nativeplayer.TEST_FALLBACK
 *
 * Optional `--es cause <word>` names the cause in Diagnostics and logcat ("test: <word>"; default
 * "test"). With `--ez exact true` the cause goes as given, without "test: ", so the causes the
 * 30-minute pause counts ("HTTP 403", "limited addresses") can be tried on a device:
 * `adb shell "am broadcast -a com.example.nativeplayer.TEST_FALLBACK --es cause 'HTTP 403' --ez exact true"`.
 * With `--ez prepare true` it is a make-before-break hand-over ([NativeSwitchRule]): the native
 * video plays on while the page's player loads it paused a little ahead, then the switch (when
 * the video has played and has media buffered; else today's hand-over):
 * `adb shell "am broadcast -a com.example.nativeplayer.TEST_FALLBACK --es cause 'HTTP 403' --ez exact true --ez prepare true"`.
 * Logs "Native video: test fallback ..." (tag StreamShield). The video is then kept on the
 * page's player for a day, as after any fallback (a new process forgets that). Only senders
 * holding DUMP (adb's shell; apps cannot get it) reach it.
 */
object NativeTestFallback {
    const val ACTION = "com.example.nativeplayer.TEST_FALLBACK"
    private const val TAG = "StreamShield"

    /** The player page's handler (BrowserController sets it, clears it when destroyed). Main thread. */
    @Volatile
    var handler: ((cause: String) -> Boolean)? = null

    /** The same for `--ez prepare true`: a make-before-break hand-over (BrowserController sets it). Main thread. */
    @Volatile
    var prepareHandler: ((cause: String) -> Boolean)? = null

    fun register(context: Context) {
        val app = context.applicationContext
        val main = Handler(Looper.getMainLooper())
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                val cause = intent?.getStringExtra("cause")?.trim()?.take(40)?.ifBlank { null } ?: "test"
                val exact = intent?.getBooleanExtra("exact", false) == true
                val prepare = intent?.getBooleanExtra("prepare", false) == true
                main.post {
                    val sent = if (exact) cause else "test: $cause"
                    val done = (if (prepare) prepareHandler else handler)?.invoke(sent) ?: false
                    Log.i(TAG, "Native video: test fallback ($cause${if (prepare) ", prepared" else ""}) " + if (done) "sent" else "ignored: no native video playing")
                }
            }
        }
        ContextCompat.registerReceiver(
            app, receiver, IntentFilter(ACTION), Manifest.permission.DUMP, null, ContextCompat.RECEIVER_EXPORTED
        )
    }
}

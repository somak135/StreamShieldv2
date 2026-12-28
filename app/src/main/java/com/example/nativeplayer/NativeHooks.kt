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
 * Whether captions are wanted, for the native video experiment's rule (the native player of Stage
 * 0 has none, so such videos stay on the page's player; review of Stage 0, finding 5):
 * - YouTube's own choice on m.youtube.com (the `cc` field of the player page's state reports,
 *   which only m.youtube pages send; YouTube Music's reports leave it out). The last value is
 *   kept in SharedPreferences `native_video`, so the first video after a cold start (the player
 *   page is still empty then) follows it too;
 * - Android's own caption setting (Accessibility → Caption preferences, [CaptioningManager]).
 * [report] may be called from the bridge thread.
 */
class PageCaptions(private val context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Volatile
    var pageOn: Boolean = prefs.getBoolean(KEY, false)
        private set

    /** The page's `cc` (only m.youtube reports carry it). */
    fun report(on: Boolean) {
        if (on == pageOn) return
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
 * "test"). Logs "Native video: test fallback ..." (tag StreamShield). The video is then kept on the
 * page's player for a day, as after any fallback (a new process forgets that). Only senders
 * holding DUMP (adb's shell; apps cannot get it) reach it.
 */
object NativeTestFallback {
    const val ACTION = "com.example.nativeplayer.TEST_FALLBACK"
    private const val TAG = "StreamShield"

    /** The player page's handler (BrowserController sets it, clears it when destroyed). Main thread. */
    @Volatile
    var handler: ((cause: String) -> Boolean)? = null

    fun register(context: Context) {
        val app = context.applicationContext
        val main = Handler(Looper.getMainLooper())
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                val cause = intent?.getStringExtra("cause")?.trim()?.take(40)?.ifBlank { null } ?: "test"
                main.post {
                    val done = handler?.invoke("test: $cause") ?: false
                    Log.i(TAG, "Native video: test fallback ($cause) " + if (done) "sent" else "ignored: no native video playing")
                }
            }
        }
        ContextCompat.registerReceiver(
            app, receiver, IntentFilter(ACTION), Manifest.permission.DUMP, null, ContextCompat.RECEIVER_EXPORTED
        )
    }
}

package com.example.nativeplayer

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.download.NewPipeSupport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.stream.DeliveryMethod

/**
 * Test builds only (debug, or made with -PwebviewDebug=true; registered in
 * StreamShieldApplication): the native video experiment's quality sweep. For each video id it
 * runs the extraction the native player uses and logs (tag StreamShield, "Native sweep: ...")
 * whether it worked (else the exception's type), the picture streams (height/codec/fps), the sound
 * streams' itags, which streams the native player would pick on Wi-Fi and on mobile data with
 * Auto, how long the extraction took, and the caption track the native player would show with
 * what its address gave (cues, size and time, or the failure; one caption request per video).
 * Never a title.
 *
 *     adb shell "am broadcast -a com.example.nativeplayer.TEST_SWEEP --es ids 'id1,id2,id3'"
 *
 * Optional `--ei pause_ms N`: the wait between two videos (default 1500 ms; YouTube's checks are
 * per address, so the sweep does not hurry). Only senders holding DUMP (adb's shell; apps cannot
 * get it) reach it. One sweep at a time: a second one while one runs is ignored.
 */
object NativeSweep {
    const val ACTION = "com.example.nativeplayer.TEST_SWEEP"
    private const val TAG = "StreamShield"

    @Volatile
    private var running = false

    fun register(context: Context) {
        val app = context.applicationContext
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                val ids = intent?.getStringExtra("ids").orEmpty().split(',', ' ', ';')
                    .map { it.trim() }.filter { ID.matches(it) }.distinct()
                val pause = (intent?.getIntExtra("pause_ms", 1_500) ?: 1_500).coerceIn(0, 60_000).toLong()
                if (ids.isEmpty()) {
                    Log.i(TAG, "Native sweep: no video ids (extra \"ids\", comma separated)")
                    return
                }
                if (running) {
                    Log.i(TAG, "Native sweep: one is running already")
                    return
                }
                running = true
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        sweep(app, ids, pause)
                    } finally {
                        running = false
                    }
                }
            }
        }
        ContextCompat.registerReceiver(
            app, receiver, IntentFilter(ACTION), Manifest.permission.DUMP, null, ContextCompat.RECEIVER_EXPORTED
        )
    }

    private suspend fun sweep(context: Context, ids: List<String>, pauseMs: Long) {
        val hw = NativeVideoPlayer.hardwareDecoders(context)
        Log.i(TAG, "Native sweep: ${ids.size} videos, hardware decoders vp9=${hw.vp9} av1=${hw.av1}")
        var ok = 0
        ids.forEachIndexed { i, id ->
            if (i > 0 && pauseMs > 0) delay(pauseMs)
            val t0 = SystemClock.elapsedRealtime()
            val line = try {
                val info = NewPipeSupport.streamInfo(id)
                val ms = SystemClock.elapsedRealtime() - t0
                val videos = NewPipeSupport.videoCandidates(info)
                val audios = NewPipeSupport.audioCandidates(info)
                val audioItags = info.audioStreams.orEmpty().joinToString(",") { a ->
                    "${a.itag}" + (if (a.deliveryMethod != DeliveryMethod.PROGRESSIVE_HTTP) "/${a.deliveryMethod.name.lowercase()}" else "")
                }
                val notProgressive = (info.videoOnlyStreams.orEmpty() + info.videoStreams.orEmpty())
                    .count { it.deliveryMethod != DeliveryMethod.PROGRESSIVE_HTTP }
                fun pick(target: Int) = when (val c = NativeFormats.choose(videos, audios, target, hw)) {
                    is NativeFormats.FormatChoice.Plan -> c.plan.label
                    is NativeFormats.FormatChoice.None -> "web (${c.reason})"
                }
                ok++
                "ok in ${ms} ms, ${info.streamType.name.lowercase()}, ${NativeFormats.describe(videos, audios)}, " +
                    "audio itags [$audioItags], other deliveries $notProgressive, hls ${!info.hlsUrl.isNullOrBlank()}, " +
                    "chosen Wi-Fi ${pick(NativeFormats.AUTO_WIFI_HEIGHT)} | mobile ${pick(NativeFormats.AUTO_MOBILE_HEIGHT)}, " +
                    captionsLine(id, info, audios)
            } catch (e: Exception) {
                "failed in ${SystemClock.elapsedRealtime() - t0} ms (${e.javaClass.simpleName})"
            }
            Log.i(TAG, "Native sweep $id: $line")
        }
        Log.i(TAG, "Native sweep: done, $ok of ${ids.size} extracted")
    }

    /**
     * The captions the native player would show (NativeCaptionRule) and what their address gave:
     * "captions 31 tracks, en (hand-made): 61 cues, 4 KB in 160 ms", or the failure.
     */
    private fun captionsLine(
        id: String,
        info: org.schabi.newpipe.extractor.stream.StreamInfo,
        audios: List<com.example.download.AudioCandidate>
    ): String {
        val tracks = NativeVideoPlayer.captionTracksOf(info)
        val original = audios.firstOrNull { it.original && it.language.isNotBlank() }?.language.orEmpty()
        val track = NativeCaptionRule.pick(tracks, original, java.util.Locale.getDefault().language)
            ?: return "captions ${tracks.size} tracks, none picked"
        val src = NativeCaptionSource(track, NativeVideoPlayer.streamClient, id)
        runCatching { src.fetch() }
        return "captions ${tracks.size} tracks (${tracks.count { it.auto }} auto), ${track.language} " +
            "(${if (track.auto) "auto" else "hand-made"}): ${src.outcome}"
    }

    private val ID = Regex("^[A-Za-z0-9_-]{11}$")
}

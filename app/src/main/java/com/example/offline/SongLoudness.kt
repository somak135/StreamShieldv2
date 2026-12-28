package com.example.offline

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.pow

/**
 * Volume levelling for songs saved for later ([UpNextCache]) and the user's own downloaded songs
 * ([DownloadLoudness], 28 Dec 2026), played by the app's own player (the owner's request, 27 Dec
 * 2026; "Volume levelling" in Settings, on by default). YouTube Music's page plays a song louder than its target
 * quieter, and never louder than it is: `video.volume = min(1, 10^(-loudnessDb / 20))`, with
 * `loudnessDb` from its player answer (`playerConfig.audioConfig`). Checked in the app's WebView on
 * the emulator, 27 Dec 2026: a song with loudnessDb 1.76 played at volume 0.8166 ("100%/82%" in
 * Stats for nerds), one with -3.46 at 1.
 *
 * `loudnessDb` depends on the client that asked: it is the song's absolute loudness less that
 * client's target (`trackAbsoluteLoudnessLkfs - loudnessTargetLkfs`). YouTube Music's web client
 * (WEB_REMIX) has the target [MUSIC_TARGET_LKFS] (-7); the iOS clients (NewPipe asks VISIONOS)
 * answer with -14, so the same song read 8.76 there and 1.76 on the page. The absolute loudness is
 * the same for every client, so it is what is kept, and the difference to YouTube Music's target
 * is taken here.
 *
 * Where it comes from, cheapest first: NewPipe's own player answer when the song is saved
 * ([Capture], read in [com.example.download.OkHttpExtractorDownloader]: no extra request), else
 * one small player request of our own ([fetchOwn], only then). Never per play. A song without a
 * value, a video and everything with the setting off play at volume 1.
 */
object SongLoudness {
    /** YouTube Music's loudness target (its web player's `loudnessTargetLkfs`, December 2026). */
    const val MUSIC_TARGET_LKFS = -7.0

    /** A song's loudness: absolute (LKFS), per audio format (itag) and for the whole video. */
    data class Reading(val byItag: Map<Int, Double>, val overall: Double?) {
        /** The absolute loudness of the format [itag] (as saved), else the video's. */
        fun absoluteLkfs(itag: Int?): Double? = itag?.let { byItag[it] } ?: overall ?: byItag.values.firstOrNull()

        /** How much louder than YouTube Music's target the saved format is (dB; YouTube Music's `loudnessDb`). */
        fun loudnessDb(itag: Int?): Double? = absoluteLkfs(itag)?.let { it - MUSIC_TARGET_LKFS }
    }

    /**
     * The volume YouTube Music's page would play a song at: quieter by its loudness above the
     * target, never louder than 1 (no boost). Null or not a number: 1.
     */
    fun volumeFor(loudnessDb: Double?): Float {
        if (loudnessDb == null || loudnessDb.isNaN() || loudnessDb.isInfinite()) return 1f
        return 10.0.pow(-loudnessDb / 20.0).coerceIn(0.0, 1.0).toFloat()
    }

    /** The itag in a stream address (`…&itag=251&…`), or null. */
    fun itagOf(url: String?): Int? = url?.let { ITAG.find(it)?.groupValues?.get(1)?.toIntOrNull() }

    /**
     * Reads a player answer: its video id and loudness, or null when it has neither (a bot check,
     * an error). Absolute loudness per format is `trackAbsoluteLoudnessLkfs`, else `loudnessDb` +
     * the answer's target; the video's is `audioConfig.trackAbsoluteLoudnessLkfs`, else
     * `perceptualLoudnessDb` (equal in every answer seen), else `loudnessDb` + target.
     */
    fun parse(answer: String): Pair<String, Reading>? {
        val json = try {
            JSONObject(answer)
        } catch (_: Exception) {
            return null
        }
        val id = json.optJSONObject("videoDetails")?.optString("videoId").orEmpty()
        if (!VIDEO_ID.matches(id)) return null
        val audio = json.optJSONObject("playerConfig")?.optJSONObject("audioConfig")
        val target = audio?.number("loudnessTargetLkfs")
        val overall = audio?.number("trackAbsoluteLoudnessLkfs")
            ?: audio?.number("perceptualLoudnessDb")
            ?: if (target != null) audio.number("loudnessDb")?.plus(target) else null
        val byItag = HashMap<Int, Double>()
        val formats: JSONArray? = json.optJSONObject("streamingData")?.optJSONArray("adaptiveFormats")
        if (formats != null) {
            for (i in 0 until formats.length()) {
                val f = formats.optJSONObject(i) ?: continue
                if (!f.optString("mimeType").startsWith("audio/")) continue
                val itag = f.optInt("itag", -1).takeIf { it > 0 } ?: continue
                val abs = f.number("trackAbsoluteLoudnessLkfs")
                    ?: if (target != null) f.number("loudnessDb")?.plus(target) else null
                if (abs != null) byItag[itag] = abs
            }
        }
        if (overall == null && byItag.isEmpty()) return null
        return id to Reading(byItag, overall)
    }

    /**
     * One player request of our own for [videoId]'s loudness (iOS client, signed out, no
     * cookies; ~30 KB gzipped measured 27 Dec 2026), only when NewPipe's answer had none.
     * Blocking; null on any failure.
     */
    fun fetchOwn(client: OkHttpClient, videoId: String): Reading? = try {
        val body = JSONObject()
            .put("context", JSONObject().put("client", JSONObject()
                .put("clientName", "IOS")
                .put("clientVersion", IOS_VERSION)
                .put("hl", "en")
                .put("gl", "US")))
            .put("videoId", videoId)
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)
            .toString()
        val request = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
            .post(body.toRequestBody("application/json".toMediaType()))
            .header("User-Agent", IOS_USER_AGENT)
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) null
            else response.body?.string()?.let(::parse)?.takeIf { it.first == videoId }?.second
        }
    } catch (_: Exception) {
        null
    }

    /**
     * NewPipe's player answers, read for the songs being saved only: [watch] before the lookup,
     * [take] after it. The downloader hands every player answer to [onPlayerAnswer]; with nothing
     * watched it returns at once, so other lookups (downloads, For you) cost nothing.
     */
    object Capture {
        private val watched = ConcurrentHashMap<String, Long>()
        private val found = ConcurrentHashMap<String, Reading>()

        fun watch(videoId: String) {
            watched[videoId] = System.currentTimeMillis()
            found.remove(videoId)
        }

        /** What NewPipe's answers said about [videoId] since [watch]; stops watching it. */
        fun take(videoId: String): Reading? {
            watched.remove(videoId)
            return found.remove(videoId)
        }

        /** A player answer ([path] ends in `/player`) for the request body [sent]. */
        fun onPlayerAnswer(path: String, sent: ByteArray?, answer: String?) {
            if (watched.isEmpty() || answer == null || !path.endsWith("/youtubei/v1/player")) return
            val asked = sent?.let { REQUEST_VIDEO_ID.find(String(it, Charsets.UTF_8))?.groupValues?.get(1) }
            if (asked != null && !watched.containsKey(asked)) return
            // Cheap check before parsing: answers without loudness (bot checks, errors) are left.
            if (!answer.contains("LoudnessLkfs") && !answer.contains("loudnessDb")) return
            val (id, reading) = parse(answer) ?: return
            if (!watched.containsKey(id)) return
            // NewPipe asks two clients; a second answer adds to the first, never removes from it.
            found.merge(id, reading) { old, new ->
                Reading(new.byItag + old.byItag, old.overall ?: new.overall)
            }
        }
    }

    private fun JSONObject.number(key: String): Double? {
        if (!has(key) || isNull(key)) return null
        return optDouble(key).takeUnless { it.isNaN() }
    }

    private const val IOS_VERSION = "20.10.4"
    private const val IOS_USER_AGENT = "com.google.ios.youtube/$IOS_VERSION (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
    private val ITAG = Regex("[?&]itag=(\\d+)")
    private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")
    private val REQUEST_VIDEO_ID = Regex("\"videoId\"\\s*:\\s*\"([A-Za-z0-9_-]{11})\"")
}

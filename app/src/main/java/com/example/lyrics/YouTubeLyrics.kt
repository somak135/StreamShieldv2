package com.example.lyrics

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** A song's Lyrics tab in YouTube Music's watch-next answer: its browse id and whether it opens. */
data class YtmLyricsTab(val browseId: String, val available: Boolean)

/**
 * YouTube Music's own lyrics, signed out (shapes seen on the live site, 25 Dec 2026):
 *  - The watch-next answer (`next`, WEB_REMIX) has a "Lyrics" tab whose browse endpoint
 *    (`MPLYt_...`, page type `MUSIC_PAGE_TYPE_TRACK_LYRICS`) names the song's lyrics; a song
 *    without lyrics has the tab `unselectable`.
 *  - YouTube Music's Android client (`ANDROID_MUSIC`) browsing that id answers timed lines in
 *    `timedLyricsModel.lyricsData.timedLyricsData[]` (`lyricLine`, `cueRange.startTimeMilliseconds`)
 *    with the provider in `sourceMessage` ("Source: LyricFind"), ~120-146 KB; a music video's
 *    lines come without times. This is YouTube's private client: it can stop answering, and the
 *    app then quietly goes on without it.
 *  - The website's client (`WEB_REMIX`) browsing the id answers plain text only
 *    (`musicDescriptionShelfRenderer`, ~4 KB), the provider in its footer.
 */
object YouTubeLyrics {
    const val BROWSE_URL = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false"
    const val NEXT_URL = "https://music.youtube.com/youtubei/v1/next?prettyPrint=false"
    const val ANDROID_MUSIC_VERSION = "7.21.50"
    const val ANDROID_MUSIC_UA = "com.google.android.apps.youtube.music/$ANDROID_MUSIC_VERSION (Linux; U; Android 11) gzip"
    /** A browser's name for the website's client (YouTube answers WEB_REMIX requests from browsers). */
    const val WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0"
    private const val MAX_DEPTH = 48
    private val LYRICS_ID = Regex("^MPLYt_[A-Za-z0-9_-]+$")

    private fun client(name: String, version: String): JSONObject {
        val locale = Locale.getDefault()
        val c = JSONObject()
            .put("clientName", name)
            .put("clientVersion", version)
            .put("hl", locale.language.ifBlank { "en" })
            .put("gl", locale.country.ifBlank { "US" })
        if (name == "ANDROID_MUSIC") c.put("androidSdkVersion", 30).put("osName", "Android").put("osVersion", "11")
        return c
    }

    /** The `next` request for [videoId] (WEB_REMIX): only its Lyrics tab is read. */
    fun nextBody(videoId: String, webVersion: String): String =
        JSONObject().put("context", JSONObject().put("client", client("WEB_REMIX", webVersion)))
            .put("videoId", videoId).put("isAudioOnly", true).toString()

    fun webHeaders(webVersion: String): Map<String, String> = mapOf(
        "Origin" to "https://music.youtube.com",
        "Referer" to "https://music.youtube.com/",
        "User-Agent" to WEB_UA,
        "X-YouTube-Client-Name" to "67",
        "X-YouTube-Client-Version" to webVersion
    )

    fun androidBody(browseId: String): String =
        JSONObject().put("context", JSONObject().put("client", client("ANDROID_MUSIC", ANDROID_MUSIC_VERSION)))
            .put("browseId", browseId).toString()

    val androidHeaders: Map<String, String> = mapOf(
        "User-Agent" to ANDROID_MUSIC_UA,
        "X-YouTube-Client-Name" to "21",
        "X-YouTube-Client-Version" to ANDROID_MUSIC_VERSION
    )

    fun webBrowseBody(browseId: String, webVersion: String): String =
        JSONObject().put("context", JSONObject().put("client", client("WEB_REMIX", webVersion)))
            .put("browseId", browseId).toString()

    /** The Lyrics tab of a watch-next answer, or null if it has none. */
    fun lyricsTab(root: JSONObject): YtmLyricsTab? {
        var found: YtmLyricsTab? = null
        fun walk(node: Any?, depth: Int) {
            if (found != null || depth > MAX_DEPTH) return
            when (node) {
                is JSONObject -> {
                    val tab = node.optJSONObject("tabRenderer")
                    val endpoint = tab?.optJSONObject("endpoint")?.optJSONObject("browseEndpoint")
                    val id = endpoint?.optString("browseId").orEmpty()
                    val pageType = endpoint?.optJSONObject("browseEndpointContextSupportedConfigs")
                        ?.optJSONObject("browseEndpointContextMusicConfig")?.optString("pageType").orEmpty()
                    if (tab != null && LYRICS_ID.matches(id) && (pageType.isEmpty() || pageType == "MUSIC_PAGE_TYPE_TRACK_LYRICS")) {
                        found = YtmLyricsTab(id, !tab.optBoolean("unselectable"))
                        return
                    }
                    val keys = node.keys()
                    while (keys.hasNext()) walk(node.opt(keys.next()), depth + 1)
                }
                is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i), depth + 1)
            }
        }
        walk(root, 0)
        return found
    }

    /**
     * Lines from the Android client's answer: synced when the lines have start times, plain when
     * they have none (a music video); null when the answer has no lyrics block (another shape,
     * an error, or "no lyrics"). YouTube's "♪" lines are the gaps between sung lines.
     */
    fun timed(root: JSONObject): Lyrics? {
        val data = findObject(root, "lyricsData") { it.has("timedLyricsData") } ?: return null
        val entries = data.optJSONArray("timedLyricsData") ?: return null
        val credit = runsOrText(data.opt("sourceMessage")).trim()
        val lines = ArrayList<LyricLine>(entries.length())
        var timedCount = 0
        for (i in 0 until entries.length()) {
            val e = entries.optJSONObject(i) ?: continue
            val text = e.optString("lyricLine").trim()
            val start = e.optJSONObject("cueRange")?.opt("startTimeMilliseconds")?.toString()?.toLongOrNull()
            if (start != null && start >= 0) timedCount++
            lines += LyricLine(start ?: -1L, if (text == "♪" || text == "♫") "" else text)
        }
        if (lines.isEmpty()) return null
        val source = providerOf(credit)
        val shownCredit = credit.ifBlank { Lyrics.YOUTUBE_CREDIT }
        return if (timedCount == lines.size) {
            Lyrics(LrcParser.tidy(lines), synced = true, source = source, credit = shownCredit)
        } else {
            val plain = lines.filter { !it.isGap }.joinToString("\n") { it.text }
            Lyrics(LrcParser.plain(plain), synced = false, source = source, credit = shownCredit).takeIf { it.lines.isNotEmpty() }
        }
    }

    /** Plain lines from the website's answer (`musicDescriptionShelfRenderer`), or null. */
    fun plain(root: JSONObject): Lyrics? {
        val shelf = findObject(root, "musicDescriptionShelfRenderer") { true } ?: return null
        val text = runsOrText(shelf.opt("description"))
        val lines = LrcParser.plain(text)
        if (lines.isEmpty()) return null
        val credit = runsOrText(shelf.opt("footer")).trim()
        return Lyrics(lines, synced = false, source = providerOf(credit), credit = credit.ifBlank { Lyrics.YOUTUBE_CREDIT })
    }

    /** "Source: LyricFind" -> "LyricFind"; YouTube Music when none is named. */
    fun providerOf(credit: String): String =
        credit.substringAfter(':', "").trim().ifBlank { Lyrics.YOUTUBE_MUSIC }

    private fun runsOrText(node: Any?): String = when (node) {
        is String -> node
        is JSONObject -> node.optString("simpleText").ifEmpty {
            val runs = node.optJSONArray("runs") ?: return@ifEmpty node.optString("content")
            (0 until runs.length()).joinToString("") { runs.optJSONObject(it)?.optString("text").orEmpty() }
        }
        else -> ""
    }

    private fun findObject(root: Any?, key: String, accept: (JSONObject) -> Boolean): JSONObject? {
        fun walk(node: Any?, depth: Int): JSONObject? {
            if (depth > MAX_DEPTH) return null
            when (node) {
                is JSONObject -> {
                    node.optJSONObject(key)?.takeIf(accept)?.let { return it }
                    val keys = node.keys()
                    while (keys.hasNext()) walk(node.opt(keys.next()), depth + 1)?.let { return it }
                }
                is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i), depth + 1)?.let { return it }
            }
            return null
        }
        return walk(root, 0)
    }
}

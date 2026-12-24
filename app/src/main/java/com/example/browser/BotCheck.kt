package com.example.browser

import com.example.data.extractYouTubeVideoId
import com.example.data.isYouTubeVideoPage
import org.json.JSONObject

/**
 * YouTube refused to play a video with its bot check ("Sign in to confirm you're not a bot"),
 * reported by the page script (shield.js `onBotCheck`) for the video on the page.
 * [how]: "response" (the player response said so) or "page" (the player's error screen did).
 * [url]: the page to load again for Retry.
 */
data class BotCheckNotice(val videoId: String, val how: String, val reason: String, val url: String)

/** Bot checks seen this session (Settings → Diagnostics): how many, the last one's time (ms). */
data class BotCheckStats(val count: Int = 0, val lastAt: Long = 0L)

object BotCheck {
    private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{6,20}$")

    /**
     * [notice] if it is about the video the player page shows at [pageUrl], else null: the
     * message never stays over another page (YouTube Music opened from the Music tab, another
     * video loaded since).
     */
    fun shownOn(notice: BotCheckNotice?, pageUrl: String): BotCheckNotice? =
        notice?.takeIf { extractYouTubeVideoId(pageUrl) == it.videoId }

    /** The page's report ({videoId, how, reason, url}); null if it is not one. Any thread. */
    fun parse(json: String?): BotCheckNotice? {
        val o = try { JSONObject(json ?: return null) } catch (_: Exception) { return null }
        val id = o.optString("videoId").trim()
        if (!VIDEO_ID.matches(id)) return null
        val page = o.optString("url").trim()
        // Only a YouTube or YouTube Music watch page is loaded again; else the video's own address.
        val url = when {
            isYouTubeVideoPage(page) -> page
            page.startsWith("https://music.youtube.com/watch") -> page
            else -> "https://m.youtube.com/watch?v=$id"
        }
        return BotCheckNotice(
            videoId = id,
            how = o.optString("how").takeIf { it == "response" || it == "page" } ?: "page",
            reason = o.optString("reason").take(200),
            url = url
        )
    }
}

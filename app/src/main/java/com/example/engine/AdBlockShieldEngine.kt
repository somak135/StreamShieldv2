package com.example.engine

import android.content.Context
import android.webkit.WebResourceResponse
import com.example.data.ShieldPreferencesState
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream

/** Glue between the WebView and the shield: blocked-request responses and the page script. */
object AdBlockShieldEngine {

    @Volatile
    private var cachedScript: String? = null

    fun createEmptyResponse(): WebResourceResponse {
        return WebResourceResponse(
            "text/plain",
            "UTF-8",
            204,
            "No Content",
            mapOf("Access-Control-Allow-Origin" to "*"),
            ByteArrayInputStream(ByteArray(0))
        )
    }

    fun createScriptResponse(script: String): WebResourceResponse {
        return WebResourceResponse(
            "application/javascript",
            "UTF-8",
            200,
            "OK",
            mapOf("Access-Control-Allow-Origin" to "*"),
            ByteArrayInputStream(script.toByteArray())
        )
    }

    /** The page script (assets/shield.js), read once and cached. */
    fun shieldScript(context: Context): String {
        cachedScript?.let { return it }
        val script = context.applicationContext.assets.open("shield.js").bufferedReader().use { it.readText() }
        cachedScript = script
        return script
    }

    /**
     * Config for the page script; [role] is "player" (plays videos), "browse" or "shorts" (the
     * Shorts tab's page; see shield.js). [pull] is what a pull-down from the top of the page does:
     * "refresh", "minimize" or "off".
     */
    fun configJson(
        prefs: ShieldPreferencesState,
        inPip: Boolean,
        role: String = "player",
        appVisible: Boolean = true,
        pull: String = "off",
        /** The page can be seen (not under the app's tabs): the page script tidies it only then. */
        pageShown: Boolean = true,
        /** Downloaded songs play in place of the page: it must stay silent (see shield.js). */
        hold: Boolean = false,
        /** The Shorts tab: the app's own Shorts its feed starts with (ShortsTab.startQueue). */
        shortsQueue: List<String> = emptyList(),
        /** Videos wait in the app's play queue: at a video's end the app opens the next one (shield.js). */
        appQueue: Boolean = false,
        /**
         * Video quality for the current network: YouTube's level name ([VideoQuality.level]),
         * "auto" to leave YouTube's own choice. Only the player page applies it.
         */
        quality: String = "auto",
        /**
         * The page is shown full size (an open video, or YouTube Music in the Music tab), not as
         * the floating card or under the mini-player: it may show its own chips on the video
         * (SponsorBlock's Skip and Undo), which the app's banner stands in for otherwise.
         */
        pageFull: Boolean = true,
        /**
         * The YouTube Music song at whose end the app's own player takes over with saved songs
         * ("Play saved songs in the background", BackgroundSongsRule): the page stays on it when
         * it ends. "" when none. Only the player page.
         */
        endHold: String = "",
        /**
         * The video the app's own player has (the native video experiment, nativeplayer/): the
         * page strips its streams. "" when none. Only the player page.
         */
        nativeVideo: String = "",
        /**
         * A video the native player gave up while paused, which the app loads in the page again
         * (`watch?v=&t=`, the handover watch's reload): the page keeps it paused when YouTube
         * starts it by itself (shield.js `holdHandoverPaused`). "" when none. Only the player page.
         */
        nativePaused: String = "",
        /**
         * Make-before-break (nativeplayer/NativeSwitchRule): the video the page's player loads
         * paused and muted while the native player plays on; its response is not stripped. "" when
         * none. Only the player page.
         */
        nativePrepare: String = ""
    ): String {
        // Only the player page plays in the background, in PiP and with the app's speed; the
        // Shorts tab plays only while it is on screen, at YouTube's own speed.
        val player = role == "player"
        val shorts = role == "shorts"
        return JSONObject()
            .put("role", role)
            .put("appVisible", appVisible)
            .put("pageShown", pageShown)
            .put("pull", if (inPip || shorts) "off" else pull)
            // The player page's drag layout takes pulls that start on the video (PlayerDragLayout).
            .put("nativePull", player)
            .put("adBlock", prefs.adBlockEnabled)
            .put("bgPlay", prefs.backgroundPlayEnabled && player)
            .put("speed", if (shorts) 1.0 else prefs.playbackSpeed.toDouble())
            .put("pip", inPip && player)
            .put("sponsorSkip", prefs.sponsorSkipEnabled && !shorts)
            // What each SponsorBlock category does ("skip", "button", "mark", "off"), read live.
            .put("sponsorModes", JSONObject().apply { prefs.sponsorModes.forEach { (key, mode) -> put(key, mode.key) } })
            .put("pageFull", pageFull && pageShown && !inPip)
            // "Show dislike count": the counts the app hands over (setDislikes) show by the Dislike
            // button of a video page or a Short, and a video page shows YouTube's own like count by
            // Like; off, any shown is taken away.
            .put("returnDislike", prefs.returnDislikeEnabled && (player || shorts))
            .put("autoplay", prefs.autoplayEnabled && !shorts)
            .put("hold", hold && player)
            .put("endHold", if (player) endHold else "")
            .put("nativeVideo", if (player) nativeVideo else "")
            .put("nativePaused", if (player) nativePaused else "")
            // Make-before-break: the video the page's player prepares while the native one plays
            // on; its response keeps its streams (shield.js stripForNative).
            .put("nativePrepare", if (player) nativePrepare else "")
            // "Ask about this video" on: the player page shows the ✦ button under videos.
            .put("ask", prefs.askEnabled && player)
            // "Synced lyrics" on: YouTube Music's page names each song's Lyrics tab (onLyricsInfo).
            .put("lyrics", prefs.syncedLyrics && player)
            // Both pages: Shorts and translated titles are in search results and channels too.
            // The Shorts tab shows Shorts whatever the setting (it is there only when it is off).
            .put("hideShorts", prefs.hideShorts && !shorts)
            .put("originalAudio", prefs.originalAudio)
            .put("shortsQueue", JSONArray(if (shorts) shortsQueue else emptyList<String>()))
            .put("appQueue", appQueue && player)
            .put("quality", if (player) quality else "auto")
            .put("filters", filtersJson(prefs, shorts))
            .toString()
    }

    /**
     * Blocked channels and word filters for the page script (shield.js section 19 matches them as
     * ContentFilter does): `channels` as {i: id, h: handle, n: name}, `words` as typed, and `ai`
     * ("Skip Shorts made with AI", the Shorts tab only).
     */
    fun filtersJson(prefs: ShieldPreferencesState, shorts: Boolean): JSONObject {
        val channels = JSONArray()
        prefs.blockedChannels.forEach { c ->
            val o = JSONObject()
            if (c.id.isNotBlank()) o.put("i", c.id)
            if (c.handle.isNotBlank()) o.put("h", c.handle)
            if (c.name.isNotBlank()) o.put("n", c.name)
            channels.put(o)
        }
        return JSONObject()
            .put("channels", channels)
            .put("words", JSONArray(prefs.wordFilters))
            .put("ai", prefs.skipAiShorts && shorts)
    }
}

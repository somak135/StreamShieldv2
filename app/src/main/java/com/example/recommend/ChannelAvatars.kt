package com.example.recommend

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File

/**
 * Channel pictures seen in YouTube's lists (related videos, search results, topic pages), by
 * channel id, so the app's cards can show a channel's picture as the YouTube app does. The RSS
 * feeds and the watch history carry none: a channel keeps its letter until it has been seen in
 * one of those lists. Nothing is downloaded for this beyond the pictures themselves.
 *
 * Kept in memory and written to files/channel_avatars.json when the app goes to the background
 * ([persist]); at most [MAX] channels, the most recently seen.
 */
object ChannelAvatars {
    private const val FILE = "channel_avatars.json"
    private const val MAX = 1500

    /** Size (px) asked of YouTube's picture server: a 36 dp avatar on a ~2.7x screen. */
    private const val SIZE_PX = 96
    private val SIZE_PARAM = Regex("=s\\d+(-|$)")

    private val byChannel = LinkedHashMap<String, String>(256, 0.75f, true)
    private val _all = MutableStateFlow<Map<String, String>>(emptyMap())
    val all: StateFlow<Map<String, String>> = _all.asStateFlow()

    private var file: File? = null
    private var dirty = false

    /** Reads the saved pictures (blocking; call off the main thread, once). */
    fun load(context: Context) {
        val f = File(context.filesDir, FILE)
        synchronized(this) {
            if (file != null) return
            file = f
            try {
                if (f.exists()) {
                    val o = JSONObject(f.readText())
                    for (key in o.keys()) {
                        // Seen before this run: kept behind what was recorded meanwhile.
                        if (key !in byChannel) byChannel[key] = o.optString(key)
                    }
                }
            } catch (_: Exception) {
                // A damaged file only costs the pictures.
            }
            publish()
        }
    }

    /** Remembers each channel's picture ([channelId] to picture address); blanks are skipped. */
    fun record(pictures: Iterable<Pair<String, String>>) {
        synchronized(this) {
            var changed = false
            for ((channelId, url) in pictures) {
                if (!channelId.startsWith("UC") || url.isBlank()) continue
                val sized = sized(url)
                if (byChannel.put(channelId, sized) != sized) changed = true
            }
            if (!changed) return
            while (byChannel.size > MAX) byChannel.remove(byChannel.keys.first())
            dirty = true
            publish()
        }
    }

    /** Writes the pictures if any were added (blocking). */
    fun persist() {
        val (f, json) = synchronized(this) {
            val f = file ?: return
            if (!dirty) return
            dirty = false
            f to JSONObject(byChannel as Map<*, *>).toString()
        }
        try {
            val tmp = File(f.path + ".tmp")
            tmp.writeText(json)
            tmp.renameTo(f)
        } catch (_: Exception) {
            synchronized(this) { dirty = true }
        }
    }

    private fun publish() {
        _all.value = HashMap(byChannel)
    }

    /**
     * The address at [SIZE_PX]: YouTube's picture server (yt3.ggpht.com, yt3.googleusercontent.com)
     * takes the size from the address's `=sNN` part; lists give 48–88 px, blurry in a 36 dp circle.
     */
    fun sized(url: String): String {
        val u = if (url.startsWith("//")) "https:$url" else url
        if (!u.contains("yt3.") || !SIZE_PARAM.containsMatchIn(u)) return u
        return SIZE_PARAM.replace(u) { "=s$SIZE_PX" + it.groupValues[1] }
    }
}

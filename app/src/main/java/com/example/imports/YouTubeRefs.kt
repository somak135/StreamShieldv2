package com.example.imports

import java.net.URLDecoder

/** What a YouTube address in an imported file points at. */
sealed class YouTubeRef {
    data class Video(val id: String, val music: Boolean, val short: Boolean) : YouTubeRef()
    /** A search; [music]: made in YouTube Music (music.youtube.com/search). */
    data class Search(val query: String, val music: Boolean = false) : YouTubeRef()
    data class Channel(val id: String) : YouTubeRef()
    object Other : YouTubeRef()
}

/** Reading video and channel ids out of the addresses imported files hold. */
object YouTubeRefs {
    val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")
    val CHANNEL_ID = Regex("^UC[A-Za-z0-9_-]{22}$")
    private val CHANNEL_IN_URL = Regex("(?:^|/)channel/(UC[A-Za-z0-9_-]{22})(?:[/?#]|$)")
    private val URL = Regex("^(?:https?:)?//([^/?#]+)([^?#]*)(?:\\?([^#]*))?", RegexOption.IGNORE_CASE)
    private val HOSTS = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be", "www.youtu.be")

    fun classify(url: String?): YouTubeRef {
        val u = url?.trim().orEmpty()
        if (u.isEmpty()) return YouTubeRef.Other
        val m = URL.find(u) ?: return relative(u)
        val host = m.groupValues[1].lowercase().substringBefore(':')
        if (host !in HOSTS) return YouTubeRef.Other
        return path(host, m.groupValues[2], m.groupValues[3])
    }

    /** Addresses without a host (Takeout's HTML has `watch?v=…`, LibreTube `/channel/UC…`). */
    private fun relative(u: String): YouTubeRef {
        val pathPart = u.substringBefore('?').substringBefore('#')
        val query = u.substringAfter('?', "").substringBefore('#')
        return path("www.youtube.com", if (pathPart.startsWith('/')) pathPart else "/$pathPart", query)
    }

    private fun path(host: String, path: String, query: String): YouTubeRef {
        val music = host == "music.youtube.com"
        if (host.endsWith("youtu.be")) {
            val id = path.trim('/').substringBefore('/')
            return if (VIDEO_ID.matches(id)) YouTubeRef.Video(id, false, false) else YouTubeRef.Other
        }
        val p = path.trimEnd('/')
        when {
            p == "/watch" -> param(query, "v")?.takeIf { VIDEO_ID.matches(it) }?.let { return YouTubeRef.Video(it, music, false) }
            p.startsWith("/shorts/") -> p.removePrefix("/shorts/").substringBefore('/').takeIf { VIDEO_ID.matches(it) }
                ?.let { return YouTubeRef.Video(it, false, true) }
            p.startsWith("/live/") -> p.removePrefix("/live/").substringBefore('/').takeIf { VIDEO_ID.matches(it) }
                ?.let { return YouTubeRef.Video(it, false, false) }
            p == "/results" || p == "/search" -> (param(query, "search_query") ?: param(query, "q"))?.takeIf { it.isNotBlank() }
                ?.let { return YouTubeRef.Search(it.trim(), music) }
        }
        channelId(p)?.let { return YouTubeRef.Channel(it) }
        return YouTubeRef.Other
    }

    /** The `UC…` id in a `/channel/UC…` address (or the bare id), else null. */
    fun channelId(url: String?): String? {
        val u = url?.trim().orEmpty()
        if (CHANNEL_ID.matches(u)) return u
        return CHANNEL_IN_URL.find(u)?.groupValues?.get(1)
    }

    private val NAMED_CHANNEL = Regex("^/(@[^/?#]+|user/[^/?#]+|c/[^/?#]+)(?:/.*)?$")

    /**
     * A channel saved by name rather than id (NewPipe keeps old subscriptions as
     * `https://www.youtube.com/user/<name>`, newer ones may be `/@<handle>`; `/c/<name>` too), as
     * the address YouTube's `navigation/resolve_url` takes: `https://www.youtube.com/@NASA`. Null
     * for anything else (a `/channel/UC…` address has its id: [channelId]).
     */
    fun channelAddress(url: String?): String? {
        val u = url?.trim().orEmpty()
        if (u.isEmpty()) return null
        val m = URL.find(u)
        val path = if (m != null) {
            if (m.groupValues[1].lowercase().substringBefore(':') !in HOSTS) return null
            m.groupValues[2]
        } else {
            u.substringBefore('?').substringBefore('#').let { if (it.startsWith('/')) it else "/$it" }
        }
        val named = NAMED_CHANNEL.find(path)?.groupValues?.get(1) ?: return null
        return "https://www.youtube.com/$named"
    }

    /** The video id in a watch, Shorts or youtu.be address (or a bare id), else null. */
    fun videoId(url: String?): String? {
        val u = url?.trim().orEmpty()
        if (VIDEO_ID.matches(u)) return u
        return (classify(u) as? YouTubeRef.Video)?.id
    }

    private fun param(query: String, name: String): String? {
        for (part in query.split('&')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            if (part.substring(0, eq) != name) continue
            return try {
                URLDecoder.decode(part.substring(eq + 1), "UTF-8")
            } catch (_: Exception) {
                part.substring(eq + 1)
            }
        }
        return null
    }
}

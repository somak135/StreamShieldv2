package com.example.data

/**
 * The link shared from the "Share" item of YouTube's top-right menu (agreed December 2026): the
 * normal YouTube address (m.youtube.com and youtube.com become www.youtube.com; YouTube Music
 * stays music.youtube.com) with only the parameters that name the page: the video (`v`), the
 * playlist (`list`) and a search with its filter (`search_query`, `sp`). Start times, tracking
 * and app parameters and the `#` part are dropped. Other sites' links are shared as they are.
 */
object ShareLinkRule {
    private val KEEP = setOf("v", "list", "search_query", "sp")

    fun canonical(url: String): String {
        val schemeEnd = url.indexOf("://")
        if (schemeEnd < 0) return url
        val rest = url.substring(schemeEnd + 3).substringBefore('#')
        val hostPart = rest.takeWhile { it != '/' && it != '?' }
        val host = when (hostPart.lowercase()) {
            "m.youtube.com", "www.youtube.com", "youtube.com" -> "www.youtube.com"
            "music.youtube.com" -> "music.youtube.com"
            else -> return url
        }
        val afterHost = rest.substring(hostPart.length)
        val path = afterHost.substringBefore('?').ifEmpty { "/" }
        val kept = afterHost.substringAfter('?', "").split('&')
            .filter { it.isNotEmpty() && it.substringBefore('=') in KEEP }
        return "https://$host$path" + if (kept.isEmpty()) "" else "?" + kept.joinToString("&")
    }
}

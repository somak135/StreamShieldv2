package com.example.recommend

import android.webkit.CookieManager
import org.json.JSONArray
import org.json.JSONObject

// Small helpers shared by the InnerTube readers in this package (YouTube's and YouTube Music's).

/** YouTube's text object: its `simpleText`, else its `runs` joined. */
internal fun text(o: JSONObject?): String {
    if (o == null) return ""
    o.optString("simpleText").takeIf { it.isNotBlank() }?.let { return it }
    return o.optJSONArray("runs").objects().joinToString("") { it.optString("text") }
}

/** The array's objects (none for a missing array). */
internal fun JSONArray?.objects(): List<JSONObject> {
    if (this == null) return emptyList()
    return (0 until length()).mapNotNull { optJSONObject(it) }
}

/** The app's WebView cookies for [site] (e.g. `https://m.youtube.com`), or null when there are none. */
internal fun webViewCookies(site: String): String? = try {
    CookieManager.getInstance().getCookie(site)?.takeIf { it.isNotBlank() }
} catch (_: Throwable) {
    null
}

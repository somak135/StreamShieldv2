package com.example.browser

import android.webkit.CookieManager

/**
 * Light or dark for YouTube's pages in the app. m.youtube.com draws a page light or dark on
 * YouTube's server, from a bit in its own PREF cookie (`f6`, 0x40000000 = dark; seen
 * 2026-12-21). Its page script then sets that bit from the device's light/dark
 * (`prefers-color-scheme`, which follows the app's theme), but only for the next page: the page
 * already shown keeps its colours. The app sets the bit itself when its theme is known or
 * changes, before the pages it loads ask for it.
 */
object YouTubePageTheme {
    private const val DARK_BIT = 0x40000000L
    private const val COOKIE_URL = "https://www.youtube.com"
    private const val COOKIE_ATTRIBUTES = "; Domain=.youtube.com; Path=/; Max-Age=63072000; Secure"

    /** Sets YouTube's dark bit to [dark]; true if the cookie changed (pages loaded before are now the wrong colours). */
    fun apply(dark: Boolean): Boolean {
        val cookies = CookieManager.getInstance()
        val pref = cookies.getCookie(COOKIE_URL).orEmpty().split(";")
            .map { it.trim() }
            .firstOrNull { it.startsWith("PREF=") }
            ?.removePrefix("PREF=")
            .orEmpty()
        val next = withDarkBit(pref, dark) ?: return false
        cookies.setCookie(COOKIE_URL, "PREF=$next$COOKIE_ATTRIBUTES")
        cookies.flush()
        return true
    }

    /** [pref] (a PREF cookie value) with the dark bit set to [dark]; null if it already is. */
    fun withDarkBit(pref: String, dark: Boolean): String? {
        val parts = pref.split('&').filter { it.isNotBlank() }.toMutableList()
        val at = parts.indexOfFirst { it.startsWith("f6=") }
        val f6 = if (at >= 0) parts[at].removePrefix("f6=").toLongOrNull(16) ?: 0L else 0L
        val next = if (dark) f6 or DARK_BIT else f6 and DARK_BIT.inv()
        if (next == f6) return null
        val entry = "f6=" + java.lang.Long.toHexString(next)
        when {
            at >= 0 && next == 0L -> parts.removeAt(at)
            at >= 0 -> parts[at] = entry
            else -> parts.add(0, entry)
        }
        return parts.joinToString("&")
    }
}

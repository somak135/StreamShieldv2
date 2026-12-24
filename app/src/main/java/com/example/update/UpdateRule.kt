package com.example.update

import org.json.JSONObject

/**
 * The newest build on GitHub, from the `version.json` the "Build APK" workflow publishes next to
 * StreamShield.apk on the "latest" release: the workflow run number (= the APK's versionCode),
 * the commit, when it was built, the commit's subject line, and the APK's size and SHA-256.
 */
data class LatestBuild(
    val versionCode: Int,
    val commit: String,
    val builtAt: String,
    val notes: String,
    val size: Long,
    val sha256: String
)

/**
 * When the app looks for an update and whether it offers one (owner's request, December 2026:
 * an Update button that downloads and installs, instead of the GitHub page every time).
 *
 * - Only builds from GitHub look: they carry the workflow run number as their versionCode, which
 *   grows with every build; builds made elsewhere (a PC, AI Studio) are versionCode 1 and would
 *   always be "older".
 * - At most once a day while "Check for updates" is on (Settings), and when asked ("Check now").
 * - Offered when the published build is newer than this one; "Later" hides the You tab's card
 *   until an even newer build comes (Settings still shows it).
 * - Offered only to a copy signed with StreamShield's key ([AppSigning]): a copy signed with
 *   another key gets its updates from wherever it came from (AppUpdater checks that).
 */
object UpdateRule {
    /** StreamShield's home on GitHub (releases, the changelog, the sync guide). */
    const val REPO = "https://github.com/somak135/StreamShieldv2"
    const val VERSION_URL = "$REPO/releases/download/latest/version.json"
    const val APK_URL = "$REPO/releases/download/latest/StreamShield.apk"
    const val CHANGES_URL = "$REPO/blob/main/CHANGELOG.md"
    /** Where problems are reported (the crash card's "Report on GitHub"; nothing is put in the link). */
    const val NEW_ISSUE_URL = "$REPO/issues/new/choose"

    const val CHECK_EVERY_MS = 24 * 60 * 60 * 1000L
    /** A downloaded APK larger than this is not ours (the app is about 4-5 MB). */
    const val MAX_APK_BYTES = 64L * 1024 * 1024

    /** Builds from GitHub's workflow have versionCode > 1; other builds don't look for updates. */
    fun looksForUpdates(installedCode: Int): Boolean = installedCode > 1

    fun shouldCheck(now: Long, lastCheckAt: Long, enabled: Boolean, installedCode: Int): Boolean =
        enabled && looksForUpdates(installedCode) &&
            (lastCheckAt <= 0L || now - lastCheckAt >= CHECK_EVERY_MS || lastCheckAt > now)

    fun isNewer(latest: LatestBuild?, installedCode: Int): Boolean =
        latest != null && looksForUpdates(installedCode) && latest.versionCode > installedCode

    /** The You tab's card: a newer build that "Later" has not set aside. */
    fun showCard(latest: LatestBuild?, installedCode: Int, dismissedCode: Int): Boolean =
        isNewer(latest, installedCode) && latest!!.versionCode > dismissedCode

    /** `version.json`, or null if it is not one (a missing field, a size out of range). */
    fun parse(json: String): LatestBuild? = try {
        val o = JSONObject(json)
        val build = LatestBuild(
            versionCode = o.getInt("versionCode"),
            commit = o.optString("commit"),
            builtAt = o.optString("builtAt"),
            notes = o.optString("notes").lines().firstOrNull().orEmpty().trim().take(200),
            size = o.getLong("size"),
            sha256 = o.getString("sha256").lowercase()
        )
        build.takeIf {
            it.versionCode > 1 && it.size in 1..MAX_APK_BYTES && it.sha256.matches(Regex("[0-9a-f]{64}"))
        }
    } catch (_: Exception) {
        null
    }

    /**
     * Settings → App's title: the version code, then the version name with the commit. GitHub's
     * builds are named after their commit already ("Version 46 · dev-78892a3"); other builds get
     * it added ("Version 1 · 1.0 (abc1234)"), and none when it is unknown (AI Studio).
     */
    fun versionTitle(code: Int, name: String, commit: String): String {
        val short = commit.trim().lowercase().takeIf { it.matches(Regex("[0-9a-f]{7,40}")) }?.take(7).orEmpty()
        val label = when {
            name.isBlank() -> short
            short.isEmpty() || name.contains(short) -> name.trim()
            else -> "${name.trim()} ($short)"
        }
        return "Version $code" + if (label.isNotEmpty()) " · $label" else ""
    }

    /** "Dec 23" from the build time ("2026-12-23T03:21:22Z"), or "" if it can't be read. */
    fun builtDay(builtAt: String): String {
        val m = Regex("^\\d{4}-(\\d{2})-(\\d{2})").find(builtAt) ?: return ""
        val month = m.groupValues[1].toInt()
        if (month !in 1..12) return ""
        val names = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
        return "${names[month - 1]} ${m.groupValues[2].toInt()}"
    }
}

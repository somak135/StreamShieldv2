package com.example.update

import com.example.BuildConfig
import org.json.JSONObject

/**
 * The newest build of a channel, from the `version.json` the "Build APK" workflow publishes next
 * to StreamShield.apk (on the "latest" pre-release for test builds, on each version's release for
 * releases): the workflow run number (= the APK's versionCode), the commit, when it was built,
 * the commit's subject line, and the APK's size and SHA-256.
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
 * Which builds a phone takes (Settings → App → Test builds; the owner's decision, December 2026:
 * numbered releases for everyone, every push for those who ask for it). The workflow numbers
 * the builds of both from one counter (its run number = versionCode), so a code is newer than
 * every code built before it, whichever channel either came from.
 */
enum class UpdateChannel(val key: String) {
    /** Numbered releases: a version tag (v1.2.0) builds one, GitHub's newest release marked "latest". */
    STABLE("stable"),
    /** Every push to main: the "latest" pre-release, the address phones used before channels. */
    NIGHTLY("nightly");

    companion object {
        fun of(key: String?): UpdateChannel? = entries.firstOrNull { it.key == key }
    }
}

/**
 * When the app looks for an update and whether it offers one (owner's request, December 2026:
 * an Update button that downloads and installs, instead of the GitHub page every time; Android
 * always asks to confirm, and the browser is the way out when the app cannot finish, see [AppUpdater]).
 *
 * - Only builds from GitHub look: they carry the workflow run number as their versionCode, which
 *   grows with every build; builds made elsewhere (a PC, AI Studio) are versionCode 1 and would
 *   always be "older".
 * - At most once a day while "Check for updates" is on (Settings), and when asked ("Check now").
 * - Offered when the published build is newer than this one; "Later" hides the You tab's card
 *   until an even newer build comes (Settings still shows it).
 * - Offered only to a copy signed with StreamShield's key ([AppSigning]): a copy signed with
 *   another key gets its updates from wherever it came from (AppUpdater checks that).
 * - From the chosen [UpdateChannel]. Never an older build: a phone that took test builds and
 *   switches to releases keeps its build until a newer release is out ([aheadOfRelease]). A
 *   higher versionCode is also newer code: the workflow refuses a version tag on a commit older
 *   than the newest test build (its code, the run number, would be higher than theirs).
 */
object UpdateRule {
    /** StreamShield's home on GitHub (releases, the changelog, the sync guide). */
    const val REPO = "https://github.com/somak135/StreamShieldv2"
    /**
     * Test builds: the "latest" pre-release, replaced by every push to main. The address every
     * build before channels reads, so those phones keep updating: do not change it.
     */
    const val VERSION_URL = "$REPO/releases/download/latest/version.json"
    const val APK_URL = "$REPO/releases/download/latest/StreamShield.apk"
    /**
     * Releases: GitHub sends `/releases/latest/download/<file>` to that file on the newest release
     * marked "latest" (a version tag's; pre-releases never are), and answers 404 while there is
     * none or it lacks the file.
     */
    const val STABLE_VERSION_URL = "$REPO/releases/latest/download/version.json"
    const val STABLE_APK_URL = "$REPO/releases/latest/download/StreamShield.apk"
    /** Where problems are reported (the crash card's "Report on GitHub"; nothing is put in the link). */
    const val NEW_ISSUE_URL = "$REPO/issues/new/choose"

    const val CHECK_EVERY_MS = 24 * 60 * 60 * 1000L
    /** A downloaded APK (or one a `version.json` names) larger than this is not ours (the app is about 4-5 MB). */
    const val MAX_APK_BYTES = 64L * 1024 * 1024

    /**
     * Test builds of the app only: a stand-in for GitHub (`-PupdateBaseUrl=http://10.0.2.2:8766`
     * reads `<base>/stable/version.json`, `<base>/nightly/StreamShield.apk` ...). Empty in every
     * other build, so published builds always read GitHub.
     */
    val TEST_BASE_URL: String by lazy {
        testBaseUrl(BuildConfig.UPDATE_BASE_URL, testBuild = BuildConfig.DEBUG || BuildConfig.WEBVIEW_DEBUG)
    }

    /** [configured] without a trailing slash, only in a test build and only an http(s) address. */
    internal fun testBaseUrl(configured: String, testBuild: Boolean): String {
        val base = configured.trim().trimEnd('/')
        return if (testBuild && (base.startsWith("http://") || base.startsWith("https://"))) base else ""
    }

    /** Where [channel]'s `version.json` is: GitHub, or `<base>/<channel>/version.json` in a test build. */
    fun versionUrl(channel: UpdateChannel, base: String = TEST_BASE_URL): String = when {
        base.isNotEmpty() -> "$base/${channel.key}/version.json"
        channel == UpdateChannel.STABLE -> STABLE_VERSION_URL
        else -> VERSION_URL
    }

    /** Where [channel]'s APK is (see [versionUrl]): the app downloads it, or the browser ("Download in browser instead"). */
    fun apkUrl(channel: UpdateChannel, base: String = TEST_BASE_URL): String = when {
        base.isNotEmpty() -> "$base/${channel.key}/StreamShield.apk"
        channel == UpdateChannel.STABLE -> STABLE_APK_URL
        else -> APK_URL
    }

    /**
     * The channel a phone takes until Test builds is switched: releases, for every phone, a new
     * install as well as one that had been getting every push before channels existed (the
     * owner's decision: test builds are opt-in, numbered releases for everyone else; the owner
     * turns them on for his own phone). Once switched, the [recorded] channel.
     */
    fun startChannel(recorded: UpdateChannel?): UpdateChannel = recorded ?: UpdateChannel.STABLE

    /**
     * Whether an answer means "nothing published here", which is no update and no failure:
     * releases before the first version tag (GitHub's 404), or a release without (or with an
     * empty) version.json. The "latest" pre-release always exists, except for the seconds the
     * workflow replaces it: a 404 there is a failure, looked at again within the hour.
     */
    fun nothingPublished(channel: UpdateChannel, httpCode: Int, body: String): Boolean =
        channel == UpdateChannel.STABLE && (httpCode == 404 || (httpCode in 200..299 && body.isBlank()))

    /**
     * On releases with this build newer than the newest release (it came from test builds): nothing
     * is offered until a newer release comes, never an older build.
     */
    fun aheadOfRelease(channel: UpdateChannel, latest: LatestBuild?, installedCode: Int): Boolean =
        channel == UpdateChannel.STABLE && latest != null && looksForUpdates(installedCode) &&
            latest.versionCode < installedCode

    /** Builds from GitHub's workflow have versionCode > 1; other builds don't look for updates. */
    fun looksForUpdates(installedCode: Int): Boolean = installedCode > 1

    fun shouldCheck(now: Long, lastCheckAt: Long, enabled: Boolean, installedCode: Int): Boolean =
        enabled && looksForUpdates(installedCode) &&
            (lastCheckAt <= 0L || now - lastCheckAt >= CHECK_EVERY_MS || lastCheckAt > now)

    /** Newer than this build: the only builds ever offered (codes grow across both channels). */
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
     * test builds are named after their commit already ("Version 46 · dev-78892a3"); releases
     * ("Version 50 · 1.2.0 (78892a3)") and other builds get it added ("Version 1 · 1.0 (abc1234)"),
     * and none when it is unknown (AI Studio).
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

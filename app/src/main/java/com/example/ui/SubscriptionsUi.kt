package com.example.ui

import com.example.data.FeedFallbackStatus
import com.example.data.FeedItemEntity
import com.example.data.FeedKind
import com.example.data.FeedRefreshText
import com.example.data.UploadAlertStatus
import com.example.data.WatchEntryEntity
import com.example.data.formatAgo

/**
 * The Subscriptions tab's chips (the owner's choice, 25 Dec 2026), left to right. Shorts only
 * while "Hide Shorts" is off (the list would be empty by design otherwise); live streams also
 * show under All, as in YouTube. No Posts (they need an account) and no Starred chip.
 */
enum class SubChip(val title: String) {
    ALL("All"),
    TODAY("Today"),
    VIDEOS("Videos"),
    SHORTS("Shorts"),
    LIVE("Live"),
    UNWATCHED("Unwatched"),
    CONTINUE("Continue watching")
}

/** What each chip shows, from the feed (newest first) and the watch rows of its videos. */
object SubscriptionChips {
    /** "Today": uploaded in the last 24 hours. */
    const val TODAY_MS = 24 * 60 * 60_000L
    /** Started: from 5 % (as Home's Continue watching); finished: from 90 %. */
    const val STARTED = 0.05f
    const val FINISHED = 0.9f
    /** A video played this long counts as started even when its length is not known. */
    const val STARTED_SEC = 30

    fun chips(hideShorts: Boolean): List<SubChip> = SubChip.entries.filter { it != SubChip.SHORTS || !hideShorts }

    /** The chip shown: [selected], or All when it is not offered (Shorts after "Hide Shorts" went on). */
    fun shown(selected: String, hideShorts: Boolean): SubChip =
        chips(hideShorts).firstOrNull { it.name == selected } ?: SubChip.ALL

    /**
     * Never opened, or left within its first moments. A video played without a known length is
     * watched: a stream watched live (stored with no length or position, so that it is never
     * "Continue watching"), or history imported without lengths.
     */
    fun isUnwatched(entry: WatchEntryEntity?): Boolean =
        entry == null || (entry.watchedFraction < STARTED && entry.positionSec < STARTED_SEC &&
            !(entry.durationSec <= 0 && entry.playCount > 0))

    /** Started and not finished (its length known). */
    fun isInProgress(entry: WatchEntryEntity?): Boolean =
        entry != null && entry.durationSec > 0 && entry.watchedFraction >= STARTED && entry.watchedFraction < FINISHED

    fun filter(chip: SubChip, feed: List<FeedItemEntity>, watch: Map<String, WatchEntryEntity>, now: Long): List<FeedItemEntity> =
        when (chip) {
            SubChip.ALL -> feed
            SubChip.TODAY -> feed.filter { it.publishedAt > 0 && now - it.publishedAt in 0..TODAY_MS }
            SubChip.VIDEOS -> feed.filter { it.kind == FeedKind.VIDEO }
            SubChip.SHORTS -> feed.filter { it.kind == FeedKind.SHORT }
            SubChip.LIVE -> feed.filter { it.kind == FeedKind.LIVE }
            SubChip.UNWATCHED -> feed.filter { isUnwatched(watch[it.videoId]) }
            // The last watched first, as YouTube's.
            SubChip.CONTINUE -> feed.filter { isInProgress(watch[it.videoId]) }.sortedByDescending { watch[it.videoId]?.lastWatchedAt ?: 0L }
        }

    /** What an empty chip says. */
    fun emptyText(chip: SubChip): String = when (chip) {
        SubChip.ALL -> "No uploads loaded yet. Pull down to refresh."
        SubChip.TODAY -> "Nothing new in the last 24 hours"
        SubChip.VIDEOS -> "No videos loaded yet"
        SubChip.SHORTS -> "No Shorts from your subscriptions"
        SubChip.LIVE -> "No live streams from your subscriptions"
        SubChip.UNWATCHED -> "You've watched everything here"
        SubChip.CONTINUE -> "Videos you started show here"
    }

    /** The red bar under a started video's picture (0 when not started). */
    fun progress(entry: WatchEntryEntity?): Float =
        if (entry == null || entry.watchedFraction < STARTED) 0f else entry.watchedFraction.coerceIn(0f, 1f)

    /**
     * A card's line: channel, views, time. Live entries get no "Streamed": the Live playlist
     * also lists streams that are live now, upcoming ones and premieres, and the feed's time is
     * when the entry was made, so only the plain time is true for all of them.
     */
    fun meta(item: FeedItemEntity, ago: String, views: (Long) -> String): String = listOfNotNull(
        item.channelName.takeIf { it.isNotBlank() },
        item.viewCount.takeIf { it > 0 }?.let { "${views(it)} views" },
        ago.takeIf { it.isNotBlank() }
    ).joinToString(" · ")
}

/**
 * When the subscriptions' uploads are on screen: the Subscriptions tab's own list or Home's
 * Subs chip, not under a video or a browse page, with the app in front ([appShown]: visible, not
 * picture-in-picture, no Settings over it). Upload alerts treat what is stored then as seen, so
 * a refresh alone (the one at start, while the app shows something else) does not silence them.
 */
object SubscriptionFeedSeen {
    /** [com.example.recommend.HomeChip.key] of Home's Subs chip. */
    const val HOME_SUBS_CHIP = "subs"

    fun shown(tab: AppTab, playerExpanded: Boolean, browseTab: AppTab?, homeChip: String, appShown: Boolean): Boolean =
        appShown && !playerExpanded && browseTab != tab &&
            (tab == AppTab.SUBSCRIPTIONS || (tab == AppTab.HOME && homeChip == HOME_SUBS_CHIP))
}

/**
 * Settings → Subscriptions → New upload alerts, and its Diagnostics lines. [notificationsAllowed]:
 * Android lets the app's notifications (and the "New uploads" channel) show; [blockedDialog]:
 * the "turn them on in Android settings" dialog is open.
 */
data class UploadAlertsUi(
    val notificationsAllowed: Boolean = true,
    val hasStarred: Boolean = false,
    val blockedDialog: Boolean = false,
    val status: UploadAlertStatus = UploadAlertStatus(),
    val channels: Int = 0,
    val stale: Int = 0,
    val gone: Int = 0,
    /** When subscriptions were last read from channel pages while feeds failed ([com.example.data.FeedFallbackRule]). */
    val fallback: FeedFallbackStatus = FeedFallbackStatus()
) {
    /** The switch is on only while alerts can work: turned on, and notifications allowed. */
    fun checked(enabled: Boolean): Boolean = enabled && notificationsAllowed

    /** Notifications turned off in Android while alerts are on: the row says so and links there. */
    fun blocked(enabled: Boolean): Boolean = enabled && !notificationsAllowed

    fun subtitle(enabled: Boolean): String = when {
        blocked(enabled) -> BLOCKED
        !hasStarred -> NO_STARS
        enabled -> NORMAL
        else -> OFF
    }

    /** Diagnostics: the subscriptions' state and what the last check did (nothing without either). */
    fun diagnostics(enabled: Boolean, now: Long = System.currentTimeMillis()): List<Pair<String, String>> = buildList {
        if (channels == 0 && !enabled) return@buildList
        if (channels > 0) {
            val parts = listOfNotNull(
                "$channels",
                stale.takeIf { it > 0 }?.let { "$it not refreshed" },
                gone.takeIf { it > 0 }?.let { "$it gone" }
            )
            add("Channels" to parts.joinToString(" · "))
        }
        fallbackLine(now)?.let { add("Read from channel pages" to it) }
        val alerts = when {
            !enabled -> "off"
            !notificationsAllowed -> "on, blocked in Android settings"
            !hasStarred -> "on, no starred channels"
            status.lastCheckAt <= 0L -> "on, not checked yet"
            status.skipped.isNotEmpty() -> "last check ${formatAgo(status.lastCheckAt, now)}: nothing checked (${status.skipped})"
            else -> "last check ${formatAgo(status.lastCheckAt, now)}: ${status.channels} channels, ${status.sent} sent, ${status.failed} failed" +
                (if (status.fromPages > 0) ", ${status.fromPages} read from pages" else "")
        }
        add("Upload alerts" to alerts)
    }

    /**
     * The feed fallback's last use: "2 hours ago (pull-down): 38 of 40 channels, 452 KB"; null when
     * never used. The alert check's own use is in the "Upload alerts" line.
     */
    fun fallbackLine(now: Long = System.currentTimeMillis()): String? {
        if (fallback.lastRunAt <= 0L) return null
        val how = if (fallback.lastManual) "pull-down" else "automatic"
        return "${formatAgo(fallback.lastRunAt, now)} ($how): ${fallback.read} of ${fallback.channels} " +
            "${if (fallback.channels == 1) "channel" else "channels"}, ${FeedRefreshText.kb(fallback.bytes)}"
    }

    companion object {
        const val NORMAL = "Starred channels, checked about every hour on Wi-Fi"
        /** Off (with channels starred): what turning it on does, not that checks run. */
        const val OFF = "A notification when a starred channel uploads"
        const val NO_STARS = "Star channels in Subscriptions first"
        const val BLOCKED = "Blocked in Android settings"
    }
}

/**
 * Turning alerts on (Android 13 and later ask for the notification permission). The start-up
 * question for the playback notification (MainActivity.requestNotificationPermissionOnce) is
 * unchanged; this one is asked only when alerts are turned on and the permission is missing.
 */
object UploadAlertPermission {
    enum class Start { ENABLE, ASK, OPEN_SETTINGS }

    /**
     * [allowed]: notifications can show now; [permissionGranted]: Android 13+'s permission (true
     * below 13). Without the permission Android is asked; blocked otherwise (turned off in
     * Android's settings, or the "New uploads" channel blocked), only Android's settings help.
     */
    fun start(sdkInt: Int, allowed: Boolean, permissionGranted: Boolean): Start = when {
        allowed -> Start.ENABLE
        sdkInt >= 33 && !permissionGranted -> Start.ASK
        else -> Start.OPEN_SETTINGS
    }

    enum class After { ENABLE, REFUSED, OPEN_SETTINGS }

    /**
     * After Android's question. [canAskAgain]: Android would ask again
     * (shouldShowRequestPermissionRationale). Refused for good (or not asked at all, after two
     * refusals): only Android's settings can turn notifications on, so the dialog says so.
     */
    fun afterAsk(granted: Boolean, allowedNow: Boolean, canAskAgain: Boolean): After = when {
        granted && allowedNow -> After.ENABLE
        granted -> After.OPEN_SETTINGS
        canAskAgain -> After.REFUSED
        else -> After.OPEN_SETTINGS
    }
}

package com.example.sync

import com.example.data.ResumeRule
import com.example.data.formatDuration

/**
 * One watch record as "Continue on another device" reads it: the record's own fields as the
 * library holds them (`p`, `n`, `f`, `l`, `m`; title and channel from the video's row, `ti` and
 * `cn`; [isShort] from the video's row, which a record's `short` marks) and the header of the
 * version this device holds ([device] = `d`, [tombstone] = `x`). A watch with no version row is
 * this device's own (sync was off when it was written, or it is local history).
 */
data class ContinueCandidate(
    val videoId: String,
    val title: String,
    val channelName: String,
    /** `p`: where it was left, in seconds. */
    val positionSec: Int,
    /** `n`: its length in seconds (0: not known, a live stream). */
    val durationSec: Int,
    /** `f`: the furthest point ever reached, as a fraction of the length (not what the rule judges by: the position is). */
    val watchedFraction: Float,
    /** `l`: when it was last watched, by the writer's clock (ms since 1970). */
    val lastWatchedAt: Long,
    /** `m`: a song or music video. */
    val isMusic: Boolean,
    /** `d` of the version this device holds: the device that wrote it. */
    val device: String,
    /** `x` of that version. */
    val tombstone: Boolean,
    /** A YouTube Short (the video's row, or the record's `short`, SPEC 3): never offered. */
    val isShort: Boolean = false
)

/** The card's offer: continue [videoId] at [positionSec], as left on [deviceName] at [watchedAt]. */
data class ContinueOffer(
    val videoId: String,
    val title: String,
    val channelName: String,
    val positionSec: Int,
    val durationSec: Int,
    /** The other device's name as sync knows it, or [ContinueRule.UNKNOWN_DEVICE]. */
    val deviceName: String,
    /** `l` of the record: when it was left there (the other device's clock). */
    val watchedAt: Long,
    /**
     * When the app last looked (ms since 1970; 0: not known): the card's "N min ago" counts to
     * it. Each look sets it, so an offer looked at again (the app back in front) is a new value
     * and the card's age is not the one from when it first appeared.
     */
    val checkedAt: Long = 0L
) {
    /** What dismissing it stores ([ContinueRule.key]). */
    val key: String get() = ContinueRule.key(videoId, watchedAt)

    /** Not shown in logs: titles and device names stay out of them. */
    override fun toString(): String = "ContinueOffer(at=$watchedAt)"
}

/**
 * "Continue on another device" (December 2026, the owner's decision): a card at the top of
 * Home's For you list and of the You tab for a video just stopped on another synced device.
 * Pure, so the app and the browser extension decide alike; this KDoc is the specification.
 *
 * **Input**: the newest few watch records ([CANDIDATES], newest `l` first) with the header of
 * the version this device holds, the time now (ms), this device's id, the newest time this
 * device is known to have watched something (`newestLocalAt`, 0: none besides the records), the
 * dismissed key (`""`: none), the video playing on this device now (`""`: none) and the other
 * devices' names (device id → name, from the batches and snapshots sync read).
 *
 * **Offer** the record with the greatest `l` (the record's last-watched time, the writer's
 * clock) such that:
 * - its version's `d` is not this device, and it is not a tombstone;
 * - `now - l <= ` [WINDOW_MS] (60 minutes) and `l <= now + ` [SKEW_MS] (5 minutes of clock
 *   difference between the devices);
 * - it is not a YouTube Short (the record's `short`, or the video known here as one);
 * - [ResumeRule.resumeAt] of its `p`, `n`, `m` and the fraction where it stands now (`p / n`,
 *   0 without a length) is above 0: never music, a live stream without a length, under 10 s, 90 %
 *   of the way or within the last 10 s. Judged by where it was left, not by the furthest point
 *   ever reached (`f`): a video once watched to the end and now stopped at 4:00 of 20:00 is
 *   offered (the owner's decision, December 2026);
 * - this device has watched nothing since: no record whose `d` is this device has an `l` at or
 *   after it, and `newestLocalAt` is before it;
 * - it is not dismissed: the dismissed key is `"<videoId>@<l>"` of the card dismissed (or
 *   opened) last, and every watching with an `l` at or before that key's `l` stays dismissed, so
 *   dismissing one card does not bring back an older one; a newer watching, of the same video
 *   too, is a new offer;
 * - it is not the video playing on this device now.
 *
 * The age is never judged by the version time `u`: joining re-versions every record with
 * `d` = the joining device and `u` = `l`, and a post box that lost a library gets every record
 * sent again with its old `d` (SPEC 7). So an old watching that arrives now offers nothing.
 *
 * **Output**: one [ContinueOffer] (position = `p`, device name from the names, else
 * [UNKNOWN_DEVICE], [ContinueOffer.checkedAt] = now) or none, with a short reason for test
 * builds' log (no title, no name).
 */
object ContinueRule {
    /** How long after it was left on the other device a video is offered. */
    const val WINDOW_MS = 60L * 60_000L

    /** How far in the future a record's `l` may be (the other device's clock running ahead). */
    const val SKEW_MS = 5L * 60_000L

    /** How many of the newest watch records are read. */
    const val CANDIDATES = 5

    /** The device name when sync does not know it (a device whose name never arrived). */
    const val UNKNOWN_DEVICE = "another device"

    /** The decision and why (for test builds' log line; never a title or a device name). */
    data class Result(val offer: ContinueOffer?, val reason: String)

    /** What dismissing (or opening) [videoId]'s card watched at [watchedAt] stores. */
    fun key(videoId: String, watchedAt: Long): String = "$videoId@$watchedAt"

    /** `l` of a dismissed key, or null for none (or one that cannot be read). */
    fun dismissedAt(key: String): Long? = key.substringAfterLast('@', "").toLongOrNull()

    /**
     * Whether a watching left at `p` of `n` (`m`: music, [isShort]: a Short) can be offered at
     * all: not a Short, and [ResumeRule.resumeAt] of `p`, `n`, `m` and the fraction where it
     * stands ([fractionAt]) above 0. Also what makes playback stopping here worth a push of its
     * own: a song, a Short, a video that ended or the moment between two videos would be offered
     * nowhere.
     */
    fun couldOffer(positionSec: Int, durationSec: Int, isMusic: Boolean, isShort: Boolean = false): Boolean =
        !isShort && ResumeRule.resumeAt(positionSec, durationSec, fractionAt(positionSec, durationSec), isMusic) > 0

    /** Where a watching stands as a fraction of its length (`p / n` in Float, as the phone stores fractions; 0 without a length). */
    fun fractionAt(positionSec: Int, durationSec: Int): Float =
        if (durationSec > 0) positionSec.toFloat() / durationSec else 0f

    /** See [ContinueRule]. */
    fun decide(
        candidates: List<ContinueCandidate>,
        now: Long,
        selfId: String,
        newestLocalAt: Long,
        dismissedKey: String,
        playingVideoId: String,
        deviceNames: Map<String, String>
    ): Result {
        if (candidates.isEmpty()) return Result(null, "no history")
        val sorted = candidates.sortedByDescending { it.lastWatchedAt }
        val localAt = maxOf(newestLocalAt, sorted.filter { it.device == selfId }.maxOfOrNull { it.lastWatchedAt } ?: 0L)
        val dismissedUpTo = dismissedAt(dismissedKey)
        // Why the newest record from another device was passed over (the log's reason).
        var reason: String? = null
        for (c in sorted) {
            if (c.device == selfId) continue
            val why = when {
                c.tombstone -> "removed"
                c.isShort -> "a Short"
                c.lastWatchedAt > now + SKEW_MS -> "in the future"
                now - c.lastWatchedAt > WINDOW_MS -> "too old"
                !couldOffer(c.positionSec, c.durationSec, c.isMusic) -> "would start at 0:00"
                localAt >= c.lastWatchedAt -> "watched here since"
                dismissedUpTo != null && c.lastWatchedAt <= dismissedUpTo -> "dismissed"
                c.videoId == playingVideoId -> "playing here"
                else -> null
            }
            if (why == null) {
                val offer = ContinueOffer(
                    videoId = c.videoId,
                    title = c.title,
                    channelName = c.channelName,
                    positionSec = c.positionSec,
                    durationSec = c.durationSec,
                    deviceName = deviceNames[c.device]?.takeIf { it.isNotBlank() } ?: UNKNOWN_DEVICE,
                    watchedAt = c.lastWatchedAt,
                    checkedAt = now
                )
                return Result(offer, if (reason == null) "newest from another device" else "older one; newest $reason")
            }
            if (reason == null) reason = why
        }
        return Result(null, reason ?: "none from another device")
    }

    /** When [offer]'s window ends: the card goes then (one wait, no polling). */
    fun expiresAt(offer: ContinueOffer): Long = offer.watchedAt + WINDOW_MS

    /** The card's first line: "Continue <title>". */
    fun titleLine(offer: ContinueOffer): String =
        if (offer.title.isBlank()) "Continue watching" else "Continue ${offer.title}"

    /** The card's grey line: "From 12:34 on Pixel 9 · 5 min ago". */
    fun detailLine(offer: ContinueOffer, now: Long): String =
        "From ${formatDuration(offer.positionSec)} on ${offer.deviceName} · ${agoText(offer.watchedAt, now)}"

    /** "just now" under a minute, else "N min ago" (the window is an hour). */
    fun agoText(watchedAt: Long, now: Long): String {
        val minutes = (now - watchedAt) / 60_000L
        return if (minutes < 1) "just now" else "$minutes min ago"
    }
}

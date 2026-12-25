// "Continue from another device": the video you were watching on another device a moment ago,
// offered at the top of the library's Home and in the toolbar popup (owner-approved rule,
// December 2026; the phone app has the same rule). Pure: no storage, no clock, no DOM.

import { formatTime, resumeAt } from './resume.js';

/** How long after watching on another device it is offered (`l`, the writer's clock). */
export const CONTINUE_WINDOW_MS = 60 * 60 * 1000;
/** How far ahead of this computer's clock another device's clock may be. */
export const CLOCK_SKEW_MS = 5 * 60 * 1000;
/** How many of the newest watchings (by `l`, every device's) the rule looks at (the app's CANDIDATES). */
export const CONTINUE_CANDIDATES = 5;
/** The device name shown when the synced names do not know it. */
export const UNKNOWN_DEVICE = 'another device';

const VIDEO_ID = /^[A-Za-z0-9_-]{1,64}$/;

/**
 * The offer to continue, or null. The specification:
 *
 * It looks only at the [CONTINUE_CANDIDATES] (5) newest live watch records by `l` (when it was
 * last watched, by the writing device's clock), every device's, this one's included
 * ([newestWatches]): a watching behind five newer ones (music, finished videos, this device's
 * own) is not offered. Of those (wire records with their version header `u`, `d`, `x`), it
 * offers the one with the greatest `l` that
 * - was won by another device (`d` is not `deviceId`) and is not a tombstone (`x`);
 * - was watched at most [CONTINUE_WINDOW_MS] ago (`now - l <= 60 min`) and at most
 *   [CLOCK_SKEW_MS] in the future (`l <= now + 5 min`). Age is never judged on `u`: joining
 *   re-versions every record with `d` = the joining device and `u` = `l`, and re-sends after a
 *   lost space keep the old `u` and `d`;
 * - is not a YouTube Short (the record's `short`, SPEC 3);
 * - would continue where it was left ([continueAt]: `resumeAt(p, n, p / n, m) > 0`, the resume
 *   rule in resume.js on the fraction where it stands now, 0 without a length: never music, live
 *   without a length, under 10 s in, 90 % of the way or within 10 s of the end). Not judged by
 *   the furthest point ever reached (`f`): a video once watched to the end and now stopped at
 *   4:00 of 20:00 is offered (the owner's decision, December 2026);
 * - is newer than anything watched on this device: `l > localWatchedAt` (the newest `l` of a
 *   live record this device won, [newestLocalWatch] over every record), and newer than every
 *   looked-at record this device won;
 * - is not dismissed: `dismissed` is the key ([dismissKey], `"<videoId>@<l>"`) of the offer last
 *   dismissed or opened here, and it covers that watching and every older one (`l` at or before
 *   its `l`), so dismissing never brings up an older offer in its place; a newer watching, of
 *   the same video or another, is a new offer;
 * - is not a video playing on this device now (`playingVideoIds`).
 *
 * The caller offers nothing while this browser is not syncing (as the app does).
 *
 * @param records watch records (others are ignored): every `watch` this browser holds, or just
 *   its [newestWatches]
 * @param deviceNames the synced device names, `{deviceId: name}`
 * @returns `{videoId, title, channelName, positionSec, durationSec, deviceName, watchedAt}`
 */
export function continueOffer({
    records, now, deviceId, localWatchedAt = 0, dismissed = '', playingVideoIds = [], deviceNames = {}
}) {
    const t = Number(now) || 0;
    const newest = newestWatches(records);
    const local = Math.max(Number(localWatchedAt) || 0, newestLocalWatch(newest, deviceId));
    const gone = dismissedAt(dismissed);
    const playing = new Set(playingVideoIds || []);
    // Newest first: the first one that passes is the offer.
    const best = newest.find((r) => {
        if (r.d === deviceId) return false;
        const l = Number(r.l) || 0;
        if (l <= 0 || t - l > CONTINUE_WINDOW_MS || l > t + CLOCK_SKEW_MS) return false;
        if (l <= local || (gone && l <= gone.l) || playing.has(r.k) || r.short === true) return false;
        return typeof r.k === 'string' && VIDEO_ID.test(r.k) && continueAt(r) > 0;
    });
    if (!best) return null;
    const name = deviceNames && typeof deviceNames[best.d] === 'string' ? deviceNames[best.d].trim() : '';
    return {
        videoId: best.k,
        title: typeof best.ti === 'string' ? best.ti : '',
        channelName: typeof best.cn === 'string' ? best.cn : '',
        positionSec: continueAt(best),
        durationSec: Math.floor(Number(best.n) || 0),
        deviceName: name || UNKNOWN_DEVICE,
        watchedAt: Number(best.l)
    };
}

/**
 * Where a watching record would continue (0: it would not): the resume rule on where it was left,
 * `resumeAt(p, n, p / n, m)` (0 without a length), not on its furthest point `f`. The phone's
 * ContinueRule.couldOffer computes the fraction the same way (in Float precision; resumeAt
 * compares in it).
 */
export function continueAt(r) {
    if (!r || r.x === true) return 0;
    const p = Math.floor(Number(r.p) || 0);
    const n = Math.floor(Number(r.n) || 0);
    return resumeAt(p, n, n > 0 ? p / n : 0, !!r.m);
}

/**
 * The `limit` newest live watch records by `l` (every device's), newest first; equal `l` keep
 * their order. One pass, without sorting the whole history.
 */
export function newestWatches(records, limit = CONTINUE_CANDIDATES) {
    const out = [];
    for (const r of records || []) {
        if (!r || r.t !== 'watch' || r.x === true) continue;
        const l = Number(r.l) || 0;
        if (out.length >= limit && l <= (Number(out[out.length - 1].l) || 0)) continue;
        let i = out.length;
        while (i > 0 && (Number(out[i - 1].l) || 0) < l) i--;
        out.splice(i, 0, r);
        if (out.length > limit) out.pop();
    }
    return out;
}

/** The newest `l` of a live watch record this device won (0 when there is none). */
export function newestLocalWatch(records, deviceId) {
    let newest = 0;
    for (const r of records || []) {
        if (r && r.t === 'watch' && r.x !== true && r.d === deviceId) newest = Math.max(newest, Number(r.l) || 0);
    }
    return newest;
}

/**
 * The video of a desktop YouTube watch page (`https://www.youtube.com/watch?v=…`), else "".
 * Only those count as "playing here": the extension runs on desktop YouTube, and a tab's address
 * is visible to it only there (its host permission; no "tabs" permission).
 */
export function watchIdOf(url) {
    try {
        const u = new URL(url);
        if (u.protocol !== 'https:' || u.hostname !== 'www.youtube.com' || u.pathname !== '/watch') return '';
        return u.searchParams.get('v') || '';
    } catch (e) {
        return '';
    }
}

/** What is stored when an offer is dismissed or opened: `"<videoId>@<l>"`. */
export function dismissKey(offer) {
    return offer.videoId + '@' + offer.watchedAt;
}

/** `{videoId, l}` of a stored [dismissKey], or null when it is not one. */
export function dismissedAt(key) {
    const m = /^([A-Za-z0-9_-]{1,64})@(\d{1,16})$/.exec(typeof key === 'string' ? key : '');
    return m ? { videoId: m[1], l: Number(m[2]) } : null;
}

// ---- Wording (owner's default) ------------------------------------------------------------

/** The first line: "Continue <title>". */
export function offerTitle(offer) {
    return offer.title ? 'Continue ' + offer.title : 'Continue watching';
}

/** The grey line: "From 12:05 on Pixel 9 · 5 min ago" ("just now" under a minute). */
export function offerDetail(offer, now) {
    const age = (Number(now) || 0) - offer.watchedAt;
    const ago = age < 60 * 1000 ? 'just now' : Math.floor(age / 60000) + ' min ago';
    return 'From ' + formatTime(offer.positionSec) + ' on ' + offer.deviceName + ' · ' + ago;
}

/** The video at the offered place (YouTube's own `t=`, so the page's resume leaves it). */
export function offerUrl(offer) {
    return 'https://www.youtube.com/watch?v=' + encodeURIComponent(offer.videoId) + '&t=' + offer.positionSec + 's';
}

/** Whether a shown offer has passed the window (a page left open drops it). */
export function offerExpired(offer, now) {
    return !offer || (Number(now) || 0) - offer.watchedAt > CONTINUE_WINDOW_MS;
}

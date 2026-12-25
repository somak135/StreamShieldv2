// "Continue from another device": the video you were watching on another device a moment ago,
// offered at the top of the library's Home and in the toolbar popup (owner-approved rule,
// December 2026; the phone app has the same rule). Pure: no storage, no clock, no DOM.

import { formatTime, resumeForRecord } from './resume.js';

/** How long after watching on another device it is offered (`l`, the writer's clock). */
export const CONTINUE_WINDOW_MS = 60 * 60 * 1000;
/** How far ahead of this computer's clock another device's clock may be. */
export const CLOCK_SKEW_MS = 5 * 60 * 1000;
/** The device name shown when the synced names do not know it. */
export const UNKNOWN_DEVICE = 'another device';

const VIDEO_ID = /^[A-Za-z0-9_-]{1,64}$/;

/**
 * The offer to continue, or null. The specification:
 *
 * Of the `watch` records given (wire records with their version header `u`, `d`, `x`), it offers
 * the one with the greatest `l` (when it was last watched, by the writing device's clock) that
 * - was won by another device (`d` is not `deviceId`) and is not a tombstone (`x`);
 * - was watched at most [CONTINUE_WINDOW_MS] ago (`now - l <= 60 min`) and at most
 *   [CLOCK_SKEW_MS] in the future (`l <= now + 5 min`). Age is never judged on `u`: joining
 *   re-versions every record with `d` = the joining device and `u` = `l`, and re-sends after a
 *   lost space keep the old `u` and `d`;
 * - would continue (`resumeAt(p, n, f, m) > 0`, the resume rule in resume.js: never music, live
 *   without a length, under 10 s in, 90 % watched or within 10 s of the end);
 * - is newer than anything watched on this device (`l > localWatchedAt`, the newest `l` of a
 *   live record this device won, [newestLocalWatch]);
 * - is not dismissed: `dismissed` is the key ([dismissKey], `"<videoId>@<l>"`) of the offer last
 *   dismissed here, and it covers that watching and every older one (`l` at or before its `l`),
 *   so dismissing never brings up an older offer in its place; a newer watching, of the same
 *   video or another, is a new offer;
 * - is not a video playing on this device now (`playingVideoIds`).
 *
 * @param records watch records (others are ignored), e.g. every `watch` this browser holds
 * @param deviceNames the synced device names, `{deviceId: name}`
 * @returns `{videoId, title, channelName, positionSec, durationSec, deviceName, watchedAt}`
 */
export function continueOffer({
    records, now, deviceId, localWatchedAt = 0, dismissed = '', playingVideoIds = [], deviceNames = {}
}) {
    const t = Number(now) || 0;
    const local = Number(localWatchedAt) || 0;
    const gone = dismissedAt(dismissed);
    const playing = new Set(playingVideoIds || []);
    let best = null;
    for (const r of records || []) {
        if (!r || r.t !== 'watch' || r.x === true || r.d === deviceId) continue;
        const l = Number(r.l) || 0;
        if (l <= 0 || t - l > CONTINUE_WINDOW_MS || l > t + CLOCK_SKEW_MS) continue;
        if (l <= local || (gone && l <= gone.l) || playing.has(r.k)) continue;
        if (!(typeof r.k === 'string' && VIDEO_ID.test(r.k)) || resumeForRecord(r) <= 0) continue;
        if (!best || l > (Number(best.l) || 0)) best = r;
    }
    if (!best) return null;
    const name = deviceNames && typeof deviceNames[best.d] === 'string' ? deviceNames[best.d].trim() : '';
    return {
        videoId: best.k,
        title: typeof best.ti === 'string' ? best.ti : '',
        channelName: typeof best.cn === 'string' ? best.cn : '',
        positionSec: resumeForRecord(best),
        durationSec: Math.floor(Number(best.n) || 0),
        deviceName: name || UNKNOWN_DEVICE,
        watchedAt: Number(best.l)
    };
}

/** The newest `l` of a live watch record this device won (0 when there is none). */
export function newestLocalWatch(records, deviceId) {
    let newest = 0;
    for (const r of records || []) {
        if (r && r.t === 'watch' && r.x !== true && r.d === deviceId) newest = Math.max(newest, Number(r.l) || 0);
    }
    return newest;
}

/** What is stored when an offer is dismissed: `"<videoId>@<l>"`. */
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

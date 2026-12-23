// Where an opened video continues: the phone's rule (app/src/main/java/com/example/data/
// ResumeRule.kt, agreed November 2026). From where you stopped, if you watched at least
// MIN_POSITION_SEC and stopped before MAX_FRACTION of it and more than END_MARGIN_SEC before its
// end; otherwise from the start. Music and live streams (no length) always start at 0:00.
// Applies to videos the person opens; autoplay and playlists moving on start at 0:00, and a link
// that names a time (t= / start=) keeps it.

export const MIN_POSITION_SEC = 10;
export const MAX_FRACTION = 0.9;
export const END_MARGIN_SEC = 10;

/** Seconds to continue from, or 0 for the start. */
export function resumeAt(positionSec, durationSec, watchedFraction, isMusic) {
    const p = Math.floor(Number(positionSec) || 0);
    const n = Math.floor(Number(durationSec) || 0);
    const f = Number(watchedFraction) || 0;
    if (isMusic || n <= 0 || p < MIN_POSITION_SEC) return 0;
    // The phone stores the fraction as a Float: compare in the same precision.
    if (Math.fround(f) >= Math.fround(MAX_FRACTION) || p >= n - END_MARGIN_SEC) return 0;
    return p;
}

/** Where a synced `watch` record continues (0 = from the start). */
export function resumeForRecord(r) {
    if (!r || r.x === true) return 0;
    return resumeAt(r.p, r.n, r.f, !!r.m);
}

/** The link already names where to start. */
export function hasStartTime(url) {
    return /[?&](t|start)=/.test(String(url).split('#')[0]);
}

/** A desktop or mobile watch page link (not Shorts, live or YouTube Music). */
export function isWatchLink(url) {
    try {
        const u = new URL(url);
        return u.pathname === '/watch' &&
            ['m.youtube.com', 'www.youtube.com', 'youtube.com'].includes(u.hostname);
    } catch (e) {
        return false;
    }
}

/** "8:05", "1:02:03". */
export function formatTime(sec) {
    const s = Math.max(0, Math.floor(Number(sec) || 0));
    const h = Math.floor(s / 3600);
    const m = Math.floor((s % 3600) / 60);
    const r = String(s % 60).padStart(2, '0');
    return h > 0 ? h + ':' + String(m).padStart(2, '0') + ':' + r : m + ':' + r;
}

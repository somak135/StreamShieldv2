// Records and how two versions merge (sync/SPEC.md section 3).
//
// A record is a plain object `{t, k, u, d, x, ...fields}`. Fields this version does not know are
// kept as they are, so a record re-sent by this device carries them on (forward compatibility).

/** The record's id in the local store: type and key. */
export function recordId(t, k) {
    return t + '|' + k;
}

/** > 0 when `a` is the newer version: larger `u`, equal `u` the larger `d` (string order). */
export function compareVersions(a, b) {
    const au = Number(a.u) || 0;
    const bu = Number(b.u) || 0;
    if (au !== bu) return au > bu ? 1 : -1;
    const ad = String(a.d || '');
    const bd = String(b.d || '');
    return ad === bd ? 0 : (ad > bd ? 1 : -1);
}

export function isLive(r) {
    return !!r && r.x !== true;
}

/** A tombstone for `r`, made at `(u, d)`. */
export function tombstone(r, u = r.u, d = r.d) {
    return { t: r.t, k: r.k, u, d, x: true };
}

function maxMap(a, b) {
    const out = {};
    for (const src of [a, b]) {
        if (!src || typeof src !== 'object') continue;
        for (const key of Object.keys(src)) {
            const v = Number(src[key]) || 0;
            if (!(key in out) || v > out[key]) out[key] = v;
        }
    }
    return out;
}

function minNonZero(a, b) {
    const x = Number(a) || 0;
    const y = Number(b) || 0;
    if (!x) return y;
    if (!y) return x;
    return Math.min(x, y);
}

/** Two live `watch` versions: the newer watching's place, the rest combined (section 3). */
function combineWatch(winner, loser) {
    const out = { ...loser, ...winner };
    out.f = Math.max(Number(winner.f) || 0, Number(loser.f) || 0);
    out.f0 = minNonZero(winner.f0, loser.f0);
    out.m = !!winner.m || !!loser.m;
    out.plays = maxMap(winner.plays, loser.plays);
    out.heard = maxMap(winner.heard, loser.heard);
    for (const field of ['ti', 'ci', 'cn']) out[field] = winner[field] || loser[field] || '';
    return out;
}

/**
 * Merges two versions of the same `(t, k)`. Commutative, associative and idempotent.
 * `local` may be null (nothing known yet).
 */
export function merge(local, incoming) {
    if (!local) return incoming;
    if (!incoming) return local;
    const incomingWins = compareVersions(incoming, local) > 0;
    const winner = incomingWins ? incoming : local;
    const loser = incomingWins ? local : incoming;
    if (winner.t === 'watch' && isLive(winner) && isLive(loser)) return combineWatch(winner, loser);
    return winner;
}

/**
 * A record of a type that was cleared (`clear` record for its type, `u` below the clear's)
 * counts as a tombstone. It takes the clear's `(u, d)`, so it is the same whichever arrived
 * first. Only `watch` and `search` can be cleared (SPEC 3): a clear of another type, from a
 * later version, is kept and passed on but not applied, as on Android.
 */
export function applyClear(r, clear) {
    if (!clear || clear.x === true || !r || r.t !== clear.k || !CLEARABLE.includes(clear.k)) return r;
    if ((Number(r.u) || 0) >= (Number(clear.u) || 0)) return r;
    return tombstone(r, clear.u, clear.d);
}

/** Two records hold the same content (key order ignored). */
export function sameRecord(a, b) {
    return stableJson(a) === stableJson(b);
}

export function stableJson(v) {
    if (v === null || typeof v !== 'object') return JSON.stringify(v);
    if (Array.isArray(v)) return '[' + v.map(stableJson).join(',') + ']';
    const keys = Object.keys(v).filter((k) => v[k] !== undefined).sort();
    return '{' + keys.map((k) => JSON.stringify(k) + ':' + stableJson(v[k])).join(',') + '}';
}

/** The `u` for a new local version: `max(now, previous u + 1)`. */
export function nextU(previous, now) {
    const prev = previous ? Number(previous.u) || 0 : 0;
    return Math.max(now, prev + 1);
}

/**
 * The record's own user-visible time, used as its `u` when joining a space with an existing
 * library (section 4): `l` for watches, `at` for the rest.
 */
export function ownTime(r) {
    if (!r || r.x === true) return 0;
    const v = r.t === 'watch' ? (Number(r.l) || Number(r.f0) || 0) : (Number(r.at) || 0);
    return v > 0 ? v : 0;
}

/**
 * The `u` for a new local version of a record of a type that can be cleared: also above the
 * type's live `clear` (`clear` may be null), else the other devices would count the change as
 * cleared when the clear's `u` is ahead of this browser's clock (Android does the same).
 */
export function nextUAfterClear(previous, now, clear) {
    const u = nextU(previous, now);
    return clear && isLive(clear) ? Math.max(u, (Number(clear.u) || 0) + 1) : u;
}

export const BUILT_IN_LISTS = ['WATCH_LATER', 'LIKED'];
export const RECORD_TYPES = ['watch', 'sub', 'fb', 'pl', 'pli', 'search', 'clear'];
/** The types a `clear` record can clear (SPEC 3). */
export const CLEARABLE = ['watch', 'search'];

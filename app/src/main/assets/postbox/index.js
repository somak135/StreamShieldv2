/**
 * StreamShield sync post box (sync/SPEC.md sections 4 and 5).
 *
 * Stores sealed batches for "spaces" (the devices that share one sync secret) and hands one
 * pairing body from a device to another. It never sees the secret or the library: only space
 * and device ids, sizes, times and IP addresses. Blobs are stored and returned as they are
 * (lengths are checked, nothing is decoded), so each request costs little CPU.
 *
 * Nothing here logs request headers or bodies: the auth token and blobs never reach a log.
 */

import { addressKey } from './address.js';
import { ensureSchema } from './schema.js';
import {
    DAY_MS,
    GLOBAL_SPACE_LIMIT,
    INACTIVE_SPACE_MS,
    MAX_BATCH_BODY,
    MAX_BLOB,
    MAX_PARTS,
    MAX_RENDEZVOUS_BODY,
    MAX_SPACE_BYTES,
    MAX_TOTAL_BYTES,
    PAGE_BUDGET,
    PAGE_DEFAULT,
    PAGE_MAX,
    PURGE_SPACES,
    RENDEZVOUS_LIMIT,
    RENDEZVOUS_TTL_MS,
    RENDEZVOUS_WINDOW_MS,
    SPACE_LIMIT,
    STALE_GROUP_MS,
} from './limits.js';

/** spaceId and deviceId: 16 bytes in base64url without padding. */
const ID22 = /^[A-Za-z0-9_-]{22}$/;
/** Rendezvous id (the SPEC makes 16 random bytes; other lengths in this range are accepted). */
const RID = /^[A-Za-z0-9_-]{16,64}$/;
/** Snapshot group id: "a random id". */
const GROUP = /^[A-Za-z0-9_-]{1,64}$/;
/** A joining device's public key (65 bytes uncompressed P-256 = 87 characters). */
const PUB = /^[A-Za-z0-9_-]{1,200}$/;
/** authToken = base64url of 32 bytes = 43 characters. */
const BEARER = /^Bearer[ \t]+([A-Za-z0-9_-]{43})[ \t]*$/i;
const DIGITS = /^[0-9]{1,16}$/;

const JSON_HEADERS = {
    'Content-Type': 'application/json; charset=utf-8',
    'Access-Control-Allow-Origin': '*',
    'Cache-Control': 'no-store',
};

const PREFLIGHT_HEADERS = {
    'Access-Control-Allow-Origin': '*',
    'Access-Control-Allow-Methods': 'GET, PUT, POST, OPTIONS',
    'Access-Control-Allow-Headers': 'Authorization, X-Device, Content-Type',
    'Access-Control-Max-Age': '86400',
};

/**
 * Recounts a space's bytes from what it holds, after deletions. (Storing a batch adds its size
 * by itself: trigger batches_added, migrations/0002_totals.sql.)
 */
const SET_BYTES =
    'UPDATE spaces SET bytes = (SELECT COALESCE(SUM(size), 0) FROM batches WHERE space = ?1) WHERE id = ?1';

/** A failure answered as `{"error": code}`. */
class HttpError extends Error {
    constructor(status, code, headers) {
        super(code);
        this.status = status;
        this.code = code;
        this.headers = headers;
    }
}

const badRequest = () => new HttpError(400, 'bad_request');

function json(status, body, headers) {
    return new Response(JSON.stringify(body), { status, headers: { ...JSON_HEADERS, ...headers } });
}

export default {
    async fetch(request, env) {
        try {
            return await route(request, env, Date.now());
        } catch (e) {
            if (e instanceof HttpError) return json(e.status, { error: e.code }, e.headers);
            // Only the message: never the request (it carries the token) or bound values.
            console.error('post box error:', String(e && e.message).slice(0, 200));
            return json(500, { error: 'server_error' });
        }
    },

    async scheduled(controller, env, ctx) {
        ctx.waitUntil(ensureSchema(env.DB).then(() => purge(env.DB, Date.now())));
    },
};

async function route(request, env, now) {
    const method = request.method;
    if (method === 'OPTIONS') return new Response(null, { status: 204, headers: PREFLIGHT_HEADERS });

    const url = new URL(request.url);
    if (url.pathname === '/') {
        allow(method, 'GET');
        return homePage(url);
    }
    const path = url.pathname.split('/');
    if (path[0] !== '' || path[1] !== 'v1') throw new HttpError(404, 'not_found');
    // The tables exist before anything uses them (a new post box makes them itself).
    await ensureSchema(env.DB);
    const p = path.slice(2);
    const db = env.DB;

    if (p.length === 1 && p[0] === 'health') {
        allow(method, 'GET');
        return json(200, { ok: true, v: 1 });
    }

    if (p[0] === 'spaces' && (p.length === 2 || p.length === 3)) {
        const sub = p.length === 3 ? p[2] : '';
        const handlers = {
            '': { PUT: putSpace },
            batches: { POST: postBatch, GET: getBatches },
            snapshot: { GET: getSnapshot },
            devices: { GET: getDevices },
        }[sub];
        if (!handlers) throw new HttpError(404, 'not_found');
        const handler = handlers[method];
        if (!handler) allow(method, Object.keys(handlers).join(', '));
        const spaceId = p[1];
        if (!ID22.test(spaceId)) throw badRequest();
        return handler(request, db, spaceId, now, env);
    }

    if (p[0] === 'rendezvous' && p.length === 2) {
        const handler = { PUT: putRendezvous, GET: getRendezvous }[method];
        if (!handler) allow(method, 'GET, PUT');
        const rid = p[1];
        if (!RID.test(rid)) throw badRequest();
        return handler(request, db, rid, now);
    }

    throw new HttpError(404, 'not_found');
}

/**
 * What a person sees who opens the post box's address in a browser: what it is and the address
 * to enter in StreamShield. Plain text in HTML; the address is escaped.
 */
function homePage(url) {
    const esc = (s) => s.replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);
    const address = esc(url.origin);
    const html = `<!doctype html><html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1"><title>StreamShield post box</title>
<style>body{font:16px/1.5 system-ui,sans-serif;max-width:36em;margin:3em auto;padding:0 1em;color:#222;background:#fcfaf4}
code{font-size:1.1em;background:#0001;padding:.15em .35em;border-radius:4px;word-break:break-all}
@media (prefers-color-scheme:dark){body{color:#eee;background:#000}code{background:#fff2}}</style></head>
<body><h1>StreamShield post box</h1>
<p>This post box passes encrypted library changes between StreamShield devices. It cannot read them.</p>
<p>Its address is <code>${address}</code></p>
<p>In StreamShield on a phone it is under Settings → Sync → Post box. In the browser extension, enter it on the Sync page.</p>
</body></html>`;
    return new Response(html, {
        status: 200,
        headers: { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff' },
    });
}

function allow(method, allowed) {
    if (!allowed.split(', ').includes(method)) {
        throw new HttpError(405, 'method_not_allowed', { Allow: `${allowed}, OPTIONS` });
    }
}

// ---------------------------------------------------------------------------------------------
// Spaces and authentication

/** The bearer token, or null when the header is missing or not a 43-character token. */
function bearer(request) {
    const m = BEARER.exec(request.headers.get('Authorization') || '');
    return m ? m[1] : null;
}

async function sha256Hex(text) {
    const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(text));
    let hex = '';
    for (const b of new Uint8Array(digest)) hex += b.toString(16).padStart(2, '0');
    return hex;
}

/** Compares two hashes in time that does not depend on where they differ. */
function sameHash(a, b) {
    if (typeof a !== 'string' || typeof b !== 'string' || a.length !== b.length) return false;
    let diff = 0;
    for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
    return diff === 0;
}

function touchDevice(db, spaceId, device, now) {
    return db
        .prepare(
            'INSERT INTO devices (space, device, first, last) VALUES (?1, ?2, ?3, ?3) ' +
                'ON CONFLICT (space, device) DO UPDATE SET last = excluded.last',
        )
        .bind(spaceId, device, now);
}

/**
 * Checks the caller of an authenticated call: 401 without a token, 400 without a device id,
 * 404 for an unknown space, 401 when the token's hash differs. Returns the device and the
 * space's byte count.
 */
async function authenticate(request, db, spaceId) {
    const token = bearer(request);
    if (!token) throw new HttpError(401, 'unauthorized');
    const device = request.headers.get('X-Device');
    if (!device || !ID22.test(device)) throw badRequest();
    const row = await db.prepare('SELECT token_hash, bytes FROM spaces WHERE id = ?1').bind(spaceId).first();
    if (!row) throw new HttpError(404, 'no_space');
    if (!sameHash(await sha256Hex(token), row.token_hash)) throw new HttpError(401, 'unauthorized');
    return { device, bytes: row.bytes };
}

/** Who rate limits count a call under: the IPv4 address, or the IPv6 address's /64. */
function clientIp(request) {
    return addressKey(request.headers.get('CF-Connecting-IP'));
}

/** New spaces allowed on the whole post box in any 24 hours (wrangler.toml can change it). */
function newSpacesPerDay(env) {
    const raw = env ? env.NEW_SPACES_PER_DAY : undefined;
    return raw !== undefined && raw !== null && DIGITS.test(String(raw)) ? Number(raw) : GLOBAL_SPACE_LIMIT;
}

/** Adds one to an IP address's counter for a window; the statement returns the new count. */
function bumpRate(db, ip, bucket, until) {
    return db
        .prepare(
            'INSERT INTO rate (ip, bucket, count, until) VALUES (?1, ?2, 1, ?3) ' +
                'ON CONFLICT (ip, bucket) DO UPDATE SET count = count + 1 RETURNING count',
        )
        .bind(ip, bucket, until);
}

/**
 * PUT /v1/spaces/{spaceId}: 201 created, 200 already there with this token, 409 otherwise.
 * A new space counts against its caller's address (SPACE_LIMIT a day) and against the whole
 * post box (newSpacesPerDay in any 24 hours); either refuses with 429.
 */
async function putSpace(request, db, spaceId, now, env) {
    const token = bearer(request);
    if (!token) throw new HttpError(401, 'unauthorized');
    const device = request.headers.get('X-Device');
    if (device !== null && !ID22.test(device)) throw badRequest();
    const hash = await sha256Hex(token);

    const existing = await db.prepare('SELECT token_hash FROM spaces WHERE id = ?1').bind(spaceId).first();
    let status;
    if (existing) {
        status = sameHash(hash, existing.token_hash) ? 200 : 409;
    } else {
        const ip = clientIp(request);
        const day = Math.floor(now / DAY_MS);
        const bucket = `space:${day}`;
        const [counted, inserted] = await db.batch([
            bumpRate(db, ip, bucket, (day + 1) * DAY_MS),
            // Both limits are checked in the statement that creates the space, so requests
            // arriving together cannot all pass. The post box's count is of spaces made in
            // the last 24 hours (index spaces_created): refused tries do not use it up.
            db
                .prepare(
                    'INSERT OR IGNORE INTO spaces (id, token_hash, created, bytes) SELECT ?1, ?2, ?3, 0 ' +
                        'WHERE (SELECT count FROM rate WHERE ip = ?4 AND bucket = ?5) <= ?6 ' +
                        'AND (SELECT COUNT(*) FROM spaces WHERE created > ?7) < ?8',
                )
                .bind(spaceId, hash, now, ip, bucket, SPACE_LIMIT, now - DAY_MS, newSpacesPerDay(env)),
        ]);
        if (counted.results[0].count > SPACE_LIMIT) throw new HttpError(429, 'rate_limited');
        if (inserted.meta.changes === 1) {
            status = 201;
        } else {
            // Made by another request in the meantime, or the post box's limit is reached.
            const row = await db.prepare('SELECT token_hash FROM spaces WHERE id = ?1').bind(spaceId).first();
            if (!row) throw new HttpError(429, 'rate_limited');
            status = sameHash(hash, row.token_hash) ? 200 : 409;
        }
    }
    if (status === 409) throw new HttpError(409, 'exists');
    if (device) await touchDevice(db, spaceId, device, now).run();
    return json(status, { ok: true });
}

/** GET /v1/spaces/{spaceId}/devices */
async function getDevices(request, db, spaceId, now) {
    const { device } = await authenticate(request, db, spaceId);
    const [, list] = await db.batch([
        touchDevice(db, spaceId, device, now),
        db.prepare('SELECT device, first, last FROM devices WHERE space = ?1 ORDER BY first, device').bind(spaceId),
    ]);
    return json(200, { devices: list.results });
}

// ---------------------------------------------------------------------------------------------
// Request bodies

/** Reads at most `max` bytes of the body; a longer body is 413 `too_large`. */
async function readBody(request, max) {
    const declared = request.headers.get('Content-Length');
    if (declared !== null && Number(declared) > max) throw new HttpError(413, 'too_large');
    if (!request.body) return '';
    const reader = request.body.getReader();
    const chunks = [];
    let total = 0;
    for (;;) {
        const { done, value } = await reader.read();
        if (done) break;
        total += value.byteLength;
        if (total > max) {
            await reader.cancel();
            throw new HttpError(413, 'too_large');
        }
        chunks.push(value);
    }
    const bytes = new Uint8Array(total);
    let offset = 0;
    for (const chunk of chunks) {
        bytes.set(chunk, offset);
        offset += chunk.byteLength;
    }
    return new TextDecoder().decode(bytes);
}

/** Parses a JSON object body; anything else is 400 `bad_request`. */
function parseObject(text) {
    let body;
    try {
        body = JSON.parse(text);
    } catch {
        throw badRequest();
    }
    if (body === null || typeof body !== 'object' || Array.isArray(body)) throw badRequest();
    return body;
}

function isCount(n, min, max) {
    return Number.isSafeInteger(n) && n >= min && n <= max;
}

// ---------------------------------------------------------------------------------------------
// Batches

/**
 * The condition, inside an INSERT into batches, that the new blob (?4 characters) fits: its
 * space and the whole post box stay within their limits once `freed` characters (what this
 * batch lets the post box delete) are gone. Part of the storing statement, and the stored size
 * is added in that statement too (trigger batches_added), so batches arriving at the same time
 * cannot all pass a check made before any of them was stored.
 */
function fitsSql(freed, spaceMax, totalMax) {
    return (
        `(SELECT bytes FROM spaces WHERE id = ?1) - ${freed} + ?4 <= ${spaceMax} ` +
        `AND (SELECT bytes FROM totals WHERE id = 1) - ${freed} + ?4 <= ${totalMax}`
    );
}

/** POST /v1/spaces/{spaceId}/batches: a delta or one part of a snapshot. Answers `{id}`. */
async function postBatch(request, db, spaceId, now) {
    const declared = request.headers.get('Content-Length');
    if (declared !== null && Number(declared) > MAX_BATCH_BODY) throw new HttpError(413, 'too_large');
    const auth = await authenticate(request, db, spaceId);
    const body = parseObject(await readBody(request, MAX_BATCH_BODY));

    const { kind, blob } = body;
    if (kind !== 'delta' && kind !== 'snapshot') throw badRequest();
    if (typeof blob !== 'string' || blob.length === 0) throw badRequest();
    if (blob.length > MAX_BLOB) throw new HttpError(413, 'too_large');

    if (kind === 'snapshot') return postSnapshotPart(db, spaceId, auth, body, blob, now);

    // Quick refusal from the count read with the token; the INSERT checks again.
    if (auth.bytes + blob.length > MAX_SPACE_BYTES) throw new HttpError(507, 'space_full');
    const [inserted] = await db.batch([
        db
            .prepare(
                "INSERT INTO batches (space, device, kind, blob, size, at) SELECT ?1, ?2, 'delta', ?3, ?4, ?5 " +
                    `WHERE ${fitsSql(0, '?6', '?7')} RETURNING id`,
            )
            .bind(spaceId, auth.device, blob, blob.length, now, MAX_SPACE_BYTES, MAX_TOTAL_BYTES),
        touchDevice(db, spaceId, auth.device, now),
    ]);
    const row = inserted.results[0];
    if (!row) throw new HttpError(507, 'space_full');
    return json(200, { id: row.id });
}

/**
 * Stores one part of a snapshot group (parts may come in any order, and again: a part that is
 * already there answers its id). When the last part arrives the group is complete; then
 *  - if another complete group has a larger `base`, this one is out of date and dropped
 *    (the other already covers everything up to its larger base);
 *  - otherwise it becomes the space's snapshot: deltas with id <= base, the other complete
 *    groups and unfinished groups with a smaller base are deleted.
 * A part sent again also completes its group if every part is there but completing failed the
 * first time (the device got an error and tries again).
 */
async function postSnapshotPart(db, spaceId, auth, body, blob, now) {
    const { group, part, parts, base } = body;
    if (typeof group !== 'string' || !GROUP.test(group)) throw badRequest();
    if (!isCount(parts, 1, Number.MAX_SAFE_INTEGER) || !isCount(part, 0, parts - 1)) throw badRequest();
    if (!isCount(base, 0, Number.MAX_SAFE_INTEGER)) throw badRequest();
    // A larger snapshot could not be sent back within the free plan's CPU time (see MAX_PARTS).
    if (parts > MAX_PARTS) throw new HttpError(413, 'too_large');

    const [, groupRow, partRow, freedRow, topRow] = await db.batch([
        touchDevice(db, spaceId, auth.device, now),
        db
            .prepare(
                'SELECT base, parts, complete, ' +
                    '(SELECT COUNT(*) FROM batches b WHERE b.space = s.space AND b.grp = s.grp) AS have ' +
                    'FROM snapshots s WHERE space = ?1 AND grp = ?2',
            )
            .bind(spaceId, group),
        db.prepare('SELECT id FROM batches WHERE space = ?1 AND grp = ?2 AND part = ?3').bind(spaceId, group, part),
        // What completing this group would delete, so a snapshot can still be stored (and free
        // the space) when deltas have filled it.
        db
            .prepare(
                'SELECT COALESCE(SUM(size), 0) AS freed FROM batches WHERE space = ?1 AND (' +
                    "(kind = 'delta' AND id <= ?2) OR (kind = 'snapshot' AND grp IN (" +
                    'SELECT grp FROM snapshots WHERE space = ?1 AND grp != ?3 ' +
                    'AND ((complete > 0 AND base <= ?2) OR base < ?2))))',
            )
            .bind(spaceId, base, group),
        // A base is a device's cursor: never above the largest batch id given out.
        db.prepare('SELECT COALESCE(MAX(id), 0) AS top FROM batches'),
    ]);
    const known = groupRow.results[0];
    if (known && (known.base !== base || known.parts !== parts)) throw badRequest();
    const stored = partRow.results[0];
    if (stored) {
        if (known && known.complete === 0 && known.have >= parts) await completeGroup(db, spaceId, group, base, now);
        return json(200, { id: stored.id });
    }
    if (base > topRow.results[0].top) throw badRequest();
    const freed = freedRow.results[0].freed;
    if (auth.bytes - freed + blob.length > MAX_SPACE_BYTES) throw new HttpError(507, 'space_full');

    const results = await db.batch([
        db
            .prepare(
                'INSERT INTO batches (space, device, kind, blob, size, at, grp, part, parts, base) ' +
                    "SELECT ?1, ?2, 'snapshot', ?3, ?4, ?5, ?6, ?7, ?8, ?9 " +
                    `WHERE ${fitsSql('?10', '?11', '?12')} ` +
                    'ON CONFLICT (space, grp, part) WHERE grp IS NOT NULL DO NOTHING RETURNING id',
            )
            .bind(spaceId, auth.device, blob, blob.length, now, group, part, parts, base, freed, MAX_SPACE_BYTES, MAX_TOTAL_BYTES),
        // The group's row comes with its first stored part (not with a refused one).
        db
            .prepare(
                'INSERT INTO snapshots (space, grp, base, parts, complete, created) SELECT ?1, ?2, ?3, ?4, 0, ?5 ' +
                    'WHERE EXISTS (SELECT 1 FROM batches WHERE space = ?1 AND grp = ?2) ON CONFLICT (space, grp) DO NOTHING',
            )
            .bind(spaceId, group, base, parts, now),
        db.prepare('SELECT id FROM batches WHERE space = ?1 AND grp = ?2 AND part = ?3').bind(spaceId, group, part),
        db.prepare('SELECT COUNT(*) AS n FROM batches WHERE space = ?1 AND grp = ?2').bind(spaceId, group),
        db.prepare('SELECT complete FROM snapshots WHERE space = ?1 AND grp = ?2').bind(spaceId, group),
    ]);
    // Stored now, or by the same part arriving twice at once; neither: it did not fit.
    const row = results[2].results[0];
    if (!row) throw new HttpError(507, 'space_full');
    const have = results[3].results[0].n;
    const state = results[4].results[0];
    if (have >= parts && state && state.complete === 0) await completeGroup(db, spaceId, group, base, now);
    return json(200, { id: row.id });
}

/**
 * Completes a snapshot group whose parts are all there (see postSnapshotPart). One
 * transaction that decides by itself, so two groups completing at the same moment cannot
 * delete each other: every deletion is guarded by "this group is now the complete one" or
 * "a complete group with a larger base exists".
 */
async function completeGroup(db, spaceId, group, base, now) {
    const better =
        'EXISTS (SELECT 1 FROM snapshots o WHERE o.space = ?1 AND o.complete > 0 AND o.grp != ?2 AND o.base > ?3)';
    const won = 'EXISTS (SELECT 1 FROM snapshots w WHERE w.space = ?1 AND w.grp = ?2 AND w.complete > 0)';
    const others = `SELECT grp FROM snapshots WHERE space = ?1 AND grp != ?2 AND (complete > 0 OR base < ?3)`;
    const statements = [
        `UPDATE snapshots SET complete = ?4 WHERE space = ?1 AND grp = ?2 AND complete = 0 AND NOT ${better}`,
        // It won: deltas it covers and the groups it replaces go.
        `DELETE FROM batches WHERE space = ?1 AND kind = 'delta' AND id <= ?3 AND ${won}`,
        `DELETE FROM batches WHERE space = ?1 AND kind = 'snapshot' AND grp IN (${others}) AND ${won}`,
        `DELETE FROM snapshots WHERE space = ?1 AND grp IN (${others}) AND ${won}`,
        // It lost: a complete group with a larger base already covers more.
        `DELETE FROM batches WHERE space = ?1 AND grp = ?2 AND NOT ${won} AND ${better}`,
        `DELETE FROM snapshots WHERE space = ?1 AND grp = ?2 AND NOT ${won} AND ${better}`,
    ];
    const params = [spaceId, group, base, Math.max(1, now)];
    await db.batch([
        // A statement takes as many values as its highest ?N.
        ...statements.map((sql) => db.prepare(sql).bind(...params.slice(0, sql.includes('?4') ? 4 : 3))),
        db.prepare(SET_BYTES).bind(spaceId),
    ]);
}

/** Reads a non-negative integer query parameter; malformed or out of range is 400. */
function intParam(url, name, fallback, min, max) {
    const raw = url.searchParams.get(name);
    if (raw === null) return fallback;
    if (!DIGITS.test(raw)) throw badRequest();
    const n = Number(raw);
    if (!isCount(n, min, max)) throw badRequest();
    return n;
}

/**
 * The highest batch id the post box has ever given out, in any space (`last` in a batches
 * answer, SPEC sections 5 and 7). SQLite keeps it for the AUTOINCREMENT column in
 * sqlite_sequence: deleting rows (compaction, a deleted space) never lowers it, a lost or
 * restored database does, and that is what devices compare their cursors with. No row before
 * the first batch: 0. The table holds one row per AUTOINCREMENT table (batches and D1's
 * d1_migrations), so this reads two rows.
 */
const LAST_ID = "SELECT COALESCE((SELECT seq FROM sqlite_sequence WHERE name = 'batches'), 0) AS last";

/**
 * GET /v1/spaces/{spaceId}/batches?after=&limit=: deltas after the cursor in id order, at most
 * `limit` and about PAGE_BUDGET characters of blobs (always at least one), with the oldest
 * delta id kept, the highest id ever given out and the latest complete snapshot.
 */
async function getBatches(request, db, spaceId, now) {
    const url = new URL(request.url);
    const after = intParam(url, 'after', 0, 0, Number.MAX_SAFE_INTEGER);
    const limit = intParam(url, 'limit', PAGE_DEFAULT, 1, PAGE_MAX);
    const { device } = await authenticate(request, db, spaceId);

    // Sizes first (from the index), so an answer never loads more blobs than it sends.
    const [, sized] = await db.batch([
        touchDevice(db, spaceId, device, now),
        db
            .prepare("SELECT id, size FROM batches WHERE space = ?1 AND kind = 'delta' AND id > ?2 ORDER BY id LIMIT ?3")
            .bind(spaceId, after, limit + 1),
    ]);
    const candidates = sized.results;
    let take = 0;
    let total = 0;
    while (take < Math.min(limit, candidates.length)) {
        const size = candidates[take].size;
        if (take > 0 && total + size > PAGE_BUDGET) break;
        total += size;
        take++;
    }
    const upTo = take > 0 ? candidates[take - 1].id : after;

    // One transaction, so `oldest`, `last` and `snapshot` match the batches sent even if a
    // snapshot completed in between: `last` is at least every id sent and the snapshot's base.
    const [rows, oldest, snapshot, given] = await db.batch([
        db
            .prepare(
                "SELECT id, device, kind, blob, at FROM batches WHERE space = ?1 AND kind = 'delta' AND id > ?2 AND id <= ?3 ORDER BY id",
            )
            .bind(spaceId, after, upTo),
        db.prepare("SELECT MIN(id) AS oldest FROM batches WHERE space = ?1 AND kind = 'delta'").bind(spaceId),
        latestSnapshot(db, spaceId),
        db.prepare(LAST_ID),
    ]);
    const snap = snapshot.results[0];
    return json(200, {
        batches: rows.results,
        more: candidates.length > take,
        oldest: oldest.results[0].oldest,
        last: given.results[0].last,
        snapshot: snap ? { group: snap.grp, base: snap.base, parts: snap.parts } : null,
    });
}

function latestSnapshot(db, spaceId) {
    return db
        .prepare(
            'SELECT grp, base, parts FROM snapshots WHERE space = ?1 AND complete > 0 ORDER BY base DESC, complete DESC LIMIT 1',
        )
        .bind(spaceId);
}

/**
 * GET /v1/spaces/{spaceId}/snapshot: the latest complete snapshot. Parts are read and sent one
 * at a time, so a large snapshot never sits in memory whole; if a newer snapshot replaces it
 * meanwhile, the answer is cut off (not valid JSON) and the device simply asks again.
 */
async function getSnapshot(request, db, spaceId, now) {
    const { device } = await authenticate(request, db, spaceId);
    const [, latest] = await db.batch([touchDevice(db, spaceId, device, now), latestSnapshot(db, spaceId)]);
    const snap = latest.results[0];
    if (!snap) throw new HttpError(404, 'no_snapshot');

    const { readable, writable } = new TransformStream();
    const writer = writable.getWriter();
    const encoder = new TextEncoder();
    const write = async () => {
        try {
            await writer.write(encoder.encode(`{"group":${JSON.stringify(snap.grp)},"base":${snap.base},"parts":[`));
            for (let part = 0; part < snap.parts; part++) {
                const row = await db
                    .prepare("SELECT part, device, blob FROM batches WHERE space = ?1 AND grp = ?2 AND part = ?3")
                    .bind(spaceId, snap.grp, part)
                    .first();
                if (!row) throw new Error('snapshot part gone');
                await writer.write(encoder.encode((part > 0 ? ',' : '') + JSON.stringify(row)));
            }
            await writer.write(encoder.encode(']}'));
            await writer.close();
        } catch (e) {
            await writer.abort(e).catch(() => {});
        }
    };
    write();
    return new Response(readable, { status: 200, headers: JSON_HEADERS });
}

// ---------------------------------------------------------------------------------------------
// Rendezvous (pairing with a code)

/**
 * The rate window of a rendezvous call. Calls that store or hand over a body count; polls that
 * find nothing yet do not (a joining device polls every 2 s for up to 10 minutes), but are
 * refused too once the address has used its 60.
 */
function rendezvousWindow(request, now) {
    const w = Math.floor(now / RENDEZVOUS_WINDOW_MS);
    return { ip: clientIp(request), bucket: `rdv:${w}`, until: (w + 1) * RENDEZVOUS_WINDOW_MS };
}

/** PUT /v1/rendezvous/{rid}: `{"pub","blob"}`, kept 10 minutes, one per rid. */
async function putRendezvous(request, db, rid, now) {
    const text = await readBody(request, MAX_RENDEZVOUS_BODY);
    const body = parseObject(text);
    if (typeof body.pub !== 'string' || !PUB.test(body.pub)) throw badRequest();
    if (typeof body.blob !== 'string' || body.blob.length === 0) throw badRequest();

    const { ip, bucket, until } = rendezvousWindow(request, now);
    const [counted, , inserted] = await db.batch([
        bumpRate(db, ip, bucket, until),
        // Every expired body goes (not only this rid's), so the table never holds more than
        // ten minutes of bodies between the daily clean-ups.
        db.prepare('DELETE FROM rendezvous WHERE expires <= ?1').bind(now),
        db
            .prepare(
                'INSERT OR IGNORE INTO rendezvous (rid, body, expires) SELECT ?1, ?2, ?3 ' +
                    'WHERE (SELECT count FROM rate WHERE ip = ?4 AND bucket = ?5) <= ?6',
            )
            .bind(rid, text, now + RENDEZVOUS_TTL_MS, ip, bucket, RENDEZVOUS_LIMIT),
    ]);
    if (counted.results[0].count > RENDEZVOUS_LIMIT) throw new HttpError(429, 'rate_limited');
    if (inserted.meta.changes !== 1) throw new HttpError(409, 'exists');
    return json(201, { ok: true });
}

/** GET /v1/rendezvous/{rid}: the stored body once, then it is gone. */
async function getRendezvous(request, db, rid, now) {
    const { ip, bucket, until } = rendezvousWindow(request, now);
    const [rate, taken] = await db.batch([
        db.prepare('SELECT count FROM rate WHERE ip = ?1 AND bucket = ?2').bind(ip, bucket),
        db
            .prepare(
                'DELETE FROM rendezvous WHERE rid = ?1 AND expires > ?2 ' +
                    'AND COALESCE((SELECT count FROM rate WHERE ip = ?3 AND bucket = ?4), 0) < ?5 RETURNING body',
            )
            .bind(rid, now, ip, bucket, RENDEZVOUS_LIMIT),
    ]);
    const used = rate.results[0] ? rate.results[0].count : 0;
    if (used >= RENDEZVOUS_LIMIT) throw new HttpError(429, 'rate_limited');
    const row = taken.results[0];
    if (!row) throw new HttpError(404, 'not_found');
    await bumpRate(db, ip, bucket, until).run();
    return new Response(row.body, { status: 200, headers: JSON_HEADERS });
}

// ---------------------------------------------------------------------------------------------
// Daily clean-up (cron)

/**
 * Deletes expired rendezvous bodies, rate counters of past windows, snapshot groups left
 * unfinished for a day (with their parts) and spaces no device has used for
 * INACTIVE_SPACE_MS (with everything in them; a device of such a space gets 404 no_space and
 * can make it again). One transaction of a few set-wide statements.
 */
async function purge(db, now) {
    const staleGroups = 'SELECT space, grp FROM snapshots WHERE complete = 0 AND created < ?1';
    // The same first PURGE_SPACES spaces in every statement: deleting their rows does not make
    // them any less inactive, and the spaces themselves go last.
    const inactive =
        'SELECT id FROM spaces s WHERE created < ?1 ' +
        'AND NOT EXISTS (SELECT 1 FROM devices d WHERE d.space = s.id AND d.last >= ?1) ORDER BY id LIMIT ?2';
    const stale = now - STALE_GROUP_MS;
    const idle = now - INACTIVE_SPACE_MS;
    const results = await db.batch([
        db.prepare('DELETE FROM rendezvous WHERE expires <= ?1').bind(now),
        db.prepare('DELETE FROM rate WHERE until <= ?1').bind(now),
        db.prepare(`DELETE FROM batches WHERE grp IS NOT NULL AND (space, grp) IN (${staleGroups})`).bind(stale),
        db
            .prepare(
                'UPDATE spaces SET bytes = (SELECT COALESCE(SUM(size), 0) FROM batches WHERE space = spaces.id) ' +
                    'WHERE id IN (SELECT space FROM snapshots WHERE complete = 0 AND created < ?1)',
            )
            .bind(stale),
        db.prepare('DELETE FROM snapshots WHERE complete = 0 AND created < ?1 RETURNING grp').bind(stale),
        db.prepare(`DELETE FROM batches WHERE space IN (${inactive})`).bind(idle, PURGE_SPACES),
        db.prepare(`DELETE FROM snapshots WHERE space IN (${inactive})`).bind(idle, PURGE_SPACES),
        db.prepare(`DELETE FROM devices WHERE space IN (${inactive})`).bind(idle, PURGE_SPACES),
        // Trigger spaces_removed takes the space's bytes off the post box's total.
        db.prepare(`DELETE FROM spaces WHERE id IN (${inactive}) RETURNING id`).bind(idle, PURGE_SPACES),
    ]);
    return { groups: results[4].results.length, spaces: results[8].results.length };
}

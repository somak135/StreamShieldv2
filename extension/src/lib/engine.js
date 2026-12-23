// The sync engine (sync/SPEC.md sections 4, 6 and 7): start a space, join one, pull, apply,
// push, snapshots, stop. It works on the same record store as [Library]; the post box only ever
// sees sealed batches.
//
// Settings kept (chrome.storage.local in the extension; never storage.sync):
//   device: {id, name}
//   sync:   {s, url, cursor, snapGroup, snapSeenAt, deltasSinceSnap, names, joinedAt, rewindTo}
//           (s = the secret, base64url; absent when not syncing. rewindTo: set while batches
//           from a newer version were skipped: the cursor to go back to after an update)
//   syncStatus: {lastOk, lastError, lastErrorAt, newer, skipped, running}
//   postBoxUrl: the address chosen in the advanced setting (else the build's default)

import { fromBase64Url, toBase64Url } from './b64.js';
import {
    SealError, answerJoin, deriveSpaceKeys, inviteCode, newSecret, openBatch, sealBatch, randomId
} from './crypto.js';
import { PostBox, PostBoxError, describeError, normalizeUrl } from './postbox.js';
import { applyClear, isLive, merge, ownTime, recordId, sameRecord } from './records.js';
import { nextDirtyMark } from './store.js';

export const MAX_BATCH_RECORDS = 500;
export const MAX_BLOB_CHARS = 1_500_000;
export const SNAPSHOT_EVERY_MS = 7 * 24 * 3600 * 1000;
export const SNAPSHOT_AFTER_DELTAS = 2000;
export const TOMBSTONE_KEEP_MS = 365 * 24 * 3600 * 1000;
const PAGE = 100;

function validRecord(r) {
    return r && typeof r === 'object' && typeof r.t === 'string' && r.t &&
        typeof r.k === 'string' && r.k && Number.isFinite(Number(r.u)) && typeof r.d === 'string';
}

/** Choosing another post box while syncing (the space and the cursor belong to the old one). */
export class SyncingError extends Error {
    constructor() {
        super('To use another post box, stop syncing on this browser first');
        this.name = 'SyncingError';
        this.code = 'syncing';
    }
}

export class SyncEngine {
    /**
     * @param store the record store shared with [Library]
     * @param settings key-value settings (chrome.storage.local)
     * @param device `{id, name}` of this install
     * @param fetch `fetch` (tests: a fake post box)
     * @param defaultUrl the post box address of this build
     * @param onApplied called with the set of record types that changed after a pull
     */
    constructor({ store, settings, device, fetch = globalThis.fetch.bind(globalThis), now = Date.now,
        defaultUrl = 'http://localhost:8787', onApplied = () => {}, onStatus = () => {} }) {
        this.store = store;
        this.settings = settings;
        this.device = device;
        this.fetch = fetch;
        this.now = now;
        this.defaultUrl = defaultUrl;
        this.onApplied = onApplied;
        this.onStatus = onStatus;
        this.keysFor = null;    // {s, keys}
        this.running = null;
        this.again = false;
    }

    // ---- Settings ----------------------------------------------------------------------------

    async getSync() {
        const { sync } = await this.settings.get('sync');
        return sync && sync.s ? sync : null;
    }

    async saveSync(patch) {
        const current = (await this.getSync()) || {};
        const next = { ...current, ...patch };
        await this.settings.set({ sync: next });
        return next;
    }

    async getStatus() {
        const { syncStatus } = await this.settings.get('syncStatus');
        return syncStatus || {};
    }

    async saveStatus(patch) {
        const next = { ...(await this.getStatus()), ...patch };
        await this.settings.set({ syncStatus: next });
        this.onStatus(next);
        return next;
    }

    /** The post box address: the one in use, else the advanced setting, else the build's. */
    async postBoxUrl() {
        const sync = await this.getSync();
        if (sync && sync.url) return sync.url;
        const { postBoxUrl } = await this.settings.get('postBoxUrl');
        return postBoxUrl || this.defaultUrl;
    }

    /**
     * The post box for starting or joining. While syncing, the space and this browser's cursor
     * belong to the post box in use, so another address is refused: stop syncing first.
     */
    async setPostBoxUrl(url) {
        const clean = url ? normalizeUrl(url) : '';
        const target = clean || normalizeUrl(this.defaultUrl);
        const sync = await this.getSync();
        if (sync) {
            if (target !== normalizeUrl(sync.url)) throw new SyncingError();
            return target;
        }
        if (clean && clean !== normalizeUrl(this.defaultUrl)) await this.settings.set({ postBoxUrl: clean });
        else await this.settings.remove('postBoxUrl');
        return target;
    }

    async keys(sync) {
        if (this.keysFor && this.keysFor.s === sync.s) return this.keysFor.keys;
        const keys = await deriveSpaceKeys(fromBase64Url(sync.s));
        this.keysFor = { s: sync.s, keys };
        return keys;
    }

    async auth(sync) {
        const keys = await this.keys(sync);
        return { spaceId: keys.spaceId, authToken: keys.authToken, deviceId: this.device.id, keys };
    }

    postBox(url) {
        return new PostBox(url, this.fetch);
    }

    /** What the status line and the Sync page show. Never includes the secret. */
    async state() {
        const sync = await this.getSync();
        const status = await this.getStatus();
        const pending = sync ? (await this.store.listDirty()).length : 0;
        return {
            syncing: !!sync,
            url: await this.postBoxUrl(),
            defaultUrl: normalizeUrl(this.defaultUrl),
            deviceId: this.device.id,
            deviceName: this.device.name,
            running: !!this.running,
            pending,
            lastOk: status.lastOk || 0,
            lastError: status.lastError || '',
            lastErrorAt: status.lastErrorAt || 0,
            newer: !!status.newer,
            skipped: status.skipped || 0,
            joinedFrom: sync && sync.joinedFrom || ''
        };
    }

    // ---- Starting, joining, stopping ---------------------------------------------------------

    /**
     * "Start syncing": a new space with this browser's library in it. Once the space exists and
     * the secret is saved, this browser is syncing whatever its first run brings (that outcome
     * goes to the status line): `{ok: true, firstSync}`.
     */
    async start(url) {
        const address = normalizeUrl(url || await this.postBoxUrl());
        const secret = newSecret();
        const s = toBase64Url(secret);
        const auth = await this.auth({ s });
        await this.postBox(address).createSpace(auth);
        await this.saveSync({
            s, url: address, cursor: 0, snapGroup: null, snapSeenAt: this.now(),
            deltasSinceSnap: 0, names: {}, joinedAt: this.now(), joinedFrom: ''
        });
        await this.saveStatus({ lastError: '', lastErrorAt: 0, newer: false, skipped: 0 });
        await this.markLocalLibrary();
        return this.firstRun();
    }

    async firstRun() {
        const run = await this.syncNow();
        return { ok: true, firstSync: !!(run && run.ok) };
    }

    /**
     * Joins the space of `secret` (from an invite or a phone's answer): checks the sync code,
     * pulls everything, marks this browser's own library and pushes it. Like [start], it has
     * succeeded once the secret is saved: `{ok: true, firstSync}`.
     */
    async join(secret, url, from = '') {
        const address = normalizeUrl(url || await this.postBoxUrl());
        const s = toBase64Url(secret);
        const auth = await this.auth({ s });
        // Throws for a wrong code or a space that is gone; nothing is saved then.
        await this.postBox(address).getBatches(auth, 0, 1);
        if (this.running) await this.running.catch(() => {});
        await this.saveSync({
            s, url: address, cursor: 0, snapGroup: null, snapSeenAt: this.now(),
            deltasSinceSnap: 0, names: {}, joinedAt: this.now(), joinedFrom: String(from || '').slice(0, 80)
        });
        await this.saveStatus({ lastError: '', lastErrorAt: 0, newer: false, skipped: 0 });
        await this.markLocalLibrary();
        return this.firstRun();
    }

    /**
     * Every record this browser has is re-made by this device at its own time (`l`, `at`) and
     * marked dirty (SPEC section 4: joining with an existing library loses nothing).
     */
    async markLocalLibrary() {
        const all = await this.store.listAll();
        const ids = all.map((e) => e.id);
        await this.store.modify(ids, async (current) => ({
            put: [...current.values()].map((e) => {
                const own = ownTime(e.rec);
                const rec = isLive(e.rec)
                    ? { ...e.rec, u: own || e.rec.u, d: this.device.id }
                    : { ...e.rec, d: this.device.id };
                return { ...e, rec, dirty: nextDirtyMark() };
            })
        }));
    }

    /** "Stop syncing on this browser": forget the secret, the cursor and the dirty marks. */
    async stop() {
        if (this.running) await this.running.catch(() => {});
        await this.settings.remove('sync');
        await this.settings.set({ syncStatus: {} });
        this.keysFor = null;
        await this.store.lock.run(() => this.store.clearAllDirty());
        this.onStatus({});
    }

    /** The invite code (holds the secret: shown only on request, never logged). */
    async invite() {
        const sync = await this.getSync();
        if (!sync) return null;
        return inviteCode(sync.url, fromBase64Url(sync.s));
    }

    /**
     * Lets a new device in that shows a join code (another browser: its code is pasted here; a
     * phone scans instead). The secret goes to the code's rendezvous sealed for that device's
     * key only, so it never travels as text. `code` is a parsed `join` code.
     */
    async answerJoinCode(code) {
        const sync = await this.getSync();
        if (!sync) return false;
        const answer = await answerJoin(code, fromBase64Url(sync.s), sync.url, this.device.name);
        // The new device asks the post box it named in its code.
        await this.postBox(code.url).putRendezvous(answer.rid, answer.body);
        return true;
    }

    /** Devices in the space: `{device, name, first, last, self}`. */
    async devices() {
        const sync = await this.getSync();
        if (!sync) return [];
        const list = await this.postBox(sync.url).getDevices(await this.auth(sync));
        const names = sync.names || {};
        return list.map((d) => ({
            device: d.device,
            name: d.device === this.device.id ? this.device.name : (names[d.device] || ''),
            first: d.first || 0,
            last: d.last || 0,
            self: d.device === this.device.id
        }));
    }

    // ---- A sync run ---------------------------------------------------------------------------

    /**
     * Pull, then push, then a snapshot when one is due. One run at a time; a call during a run
     * makes one more run after it. Never throws: the outcome goes to the status.
     */
    syncNow() {
        if (this.running) {
            this.again = true;
            return this.running;
        }
        this.running = (async () => {
            let result;
            do {
                this.again = false;
                result = await this.runOnce();
            } while (this.again);
            return result;
        })().finally(() => {
            this.running = null;
        });
        return this.running;
    }

    async runOnce() {
        const sync = await this.getSync();
        if (!sync) return { ok: false, error: 'not syncing' };
        await this.saveStatus({ running: true });
        try {
            const pulled = await this.pull();
            const pushed = await this.push();
            const snapshot = await this.maybeSnapshot();
            await this.saveStatus({ running: false, lastOk: this.now(), lastError: '', lastErrorAt: 0 });
            return { ok: true, pulled, pushed, snapshot };
        } catch (e) {
            if (!(e instanceof PostBoxError) && !(e instanceof SealError)) {
                // A bug, not the network: keep it visible in the extension's own console.
                console.warn('[StreamShield sync] run failed:', e && e.name, e && e.message);
            }
            await this.saveStatus({ running: false, lastError: describeError(e), lastErrorAt: this.now() });
            return { ok: false, error: e && e.code ? e.code : 'error' };
        }
    }

    /**
     * Fetches and applies batches after the cursor; a snapshot first when deltas this device
     * has not seen were deleted. Returns the number of records that changed here.
     */
    async pull() {
        let sync = await this.getSync();
        if (!sync) return 0;
        const auth = await this.auth(sync);
        const box = this.postBox(sync.url);
        let changed = 0;
        const types = new Set();
        let guard = 0;
        let snapshotMisses = 0;
        for (;;) {
            if (++guard > 10000) break;
            const page = await box.getBatches(auth, sync.cursor || 0, PAGE);
            const patch = {};
            if (page.snapshot && page.snapshot.group !== sync.snapGroup) {
                patch.snapGroup = page.snapshot.group;
                patch.snapSeenAt = this.now();
                patch.deltasSinceSnap = 0;
            }
            if (page.snapshot && (sync.cursor || 0) < page.snapshot.base && snapshotMisses < 3) {
                const n = await this.applySnapshot(box, auth, sync, types);
                if (n === null) {
                    // Announced but gone (replaced meanwhile): ask again; after a few misses,
                    // take the deltas that are there.
                    snapshotMisses++;
                    sync = await this.saveSync(patch);
                    continue;
                }
                changed += n.changed;
                // A snapshot from a newer version: after an update it is read again.
                if (n.newer) patch.rewindTo = 0;
                sync = await this.saveSync({ ...patch, cursor: n.base, names: n.names });
                continue;
            }
            let cursor = sync.cursor || 0;
            let deltas = (patch.deltasSinceSnap ?? sync.deltasSinceSnap) || 0;
            const names = { ...(sync.names || {}) };
            let skipped = 0;
            let newer = false;
            let rewindTo = Number.isFinite(sync.rewindTo) ? sync.rewindTo : Infinity;
            for (const b of page.batches) {
                if (typeof b.id !== 'number') continue;
                if (b.device !== this.device.id && (b.kind || 'delta') === 'delta') {
                    try {
                        const body = await openBatch(auth.keys, b.device, 'delta', b.blob);
                        if (body.v === 1) {
                            const r = await this.applyRecords(body.records);
                            changed += r.changed;
                            r.types.forEach((t) => types.add(t));
                            if (body.name) names[b.device] = String(body.name).slice(0, 80);
                        } else if (Number(body.v) > 1) {
                            // Skipped, not lost: after an update the cursor goes back before it,
                            // and meanwhile no snapshot of this browser deletes it (maybeSnapshot).
                            newer = true;
                            rewindTo = Math.min(rewindTo, b.id - 1);
                        } else {
                            skipped++;
                        }
                    } catch (e) {
                        if (!(e instanceof SealError)) throw e;
                        skipped++;
                    }
                }
                if (b.id > cursor) cursor = b.id;
                // Each delta counts once toward the next snapshot, this browser's own included
                // (push does not count them).
                deltas++;
            }
            if (Number.isFinite(rewindTo)) patch.rewindTo = Math.max(0, rewindTo);
            sync = await this.saveSync({ ...patch, cursor, deltasSinceSnap: deltas, names });
            if (skipped || newer) {
                const status = await this.getStatus();
                await this.saveStatus({ skipped: (status.skipped || 0) + skipped, newer: status.newer || newer });
            }
            if (!page.more || !page.batches.length) break;
        }
        if (changed) this.onApplied(types);
        return changed;
    }

    /**
     * After this extension was updated: batches from a newer version that were skipped are read
     * again (the cursor goes back before the first of them). Returns whether it went back.
     */
    async afterUpdate() {
        const sync = await this.getSync();
        if (!sync || !Number.isFinite(sync.rewindTo)) return false;
        await this.saveSync({ cursor: Math.max(0, Math.min(sync.cursor || 0, sync.rewindTo)), rewindTo: null });
        await this.saveStatus({ newer: false });
        return true;
    }

    /** Applies the latest complete snapshot; null when there is none any more. */
    async applySnapshot(box, auth, sync, types) {
        const snap = await box.getSnapshot(auth);
        if (!snap || !Array.isArray(snap.parts)) return null;
        let changed = 0;
        let skipped = 0;
        let newer = false;
        const names = { ...(sync.names || {}) };
        const parts = [...snap.parts].sort((a, b) => a.part - b.part);
        for (const part of parts) {
            try {
                const body = await openBatch(auth.keys, part.device, 'snapshot', part.blob);
                if (Number(body.v) > 1) {
                    newer = true;
                    continue;
                }
                if (body.v !== 1) {
                    skipped++;
                    continue;
                }
                const r = await this.applyRecords(body.records);
                changed += r.changed;
                r.types.forEach((t) => types.add(t));
                if (body.name && part.device !== this.device.id) names[part.device] = String(body.name).slice(0, 80);
            } catch (e) {
                if (!(e instanceof SealError)) throw e;
                skipped++;
            }
        }
        if (skipped || newer) {
            const status = await this.getStatus();
            await this.saveStatus({ skipped: (status.skipped || 0) + skipped, newer: status.newer || newer });
        }
        return { changed, base: Number(snap.base) || 0, names, newer };
    }

    /**
     * Merges incoming records into the store (section 3) without marking them dirty.
     * Returns `{changed, types}`.
     */
    async applyRecords(records) {
        const list = (Array.isArray(records) ? records : []).filter(validRecord)
            .map((r) => ({ ...r, u: Number(r.u), x: r.x === true }));
        if (!list.length) return { changed: 0, types: new Set() };
        // Clears first, so the records of this batch meet the newest clear.
        list.sort((a, b) => (a.t === 'clear' ? 0 : 1) - (b.t === 'clear' ? 0 : 1));
        const ids = [...new Set(list.map((r) => recordId(r.t, r.k)))];
        const clearTypes = [...new Set(list.filter((r) => r.t !== 'clear').map((r) => r.t))];
        const clearIds = clearTypes.map((t) => recordId('clear', t));
        const types = new Set();
        const raised = [];
        const changed = await this.store.modify([...new Set([...ids, ...clearIds])], async (current) => {
            const put = new Map();
            const clears = {};
            for (const t of clearTypes) {
                const e = current.get(recordId('clear', t));
                if (e) clears[t] = e.rec;
            }
            for (const incoming of list) {
                const id = recordId(incoming.t, incoming.k);
                const entry = put.get(id) || current.get(id) || null;
                const local = entry ? entry.rec : null;
                const r = incoming.t === 'clear' ? incoming : applyClear(incoming, clears[incoming.t]);
                const merged = merge(local, r);
                if (local && sameRecord(merged, local)) continue;
                put.set(id, { id, t: incoming.t, k: incoming.k, rec: merged, dirty: entry ? entry.dirty : 0 });
                types.add(incoming.t);
                if (incoming.t === 'clear' && isLive(merged)) {
                    clears[incoming.k] = merged;
                    raised.push(merged);
                }
            }
            return { put: [...put.values()], result: put.size };
        });
        // A newer clear: everything of its type made before it counts as removed.
        let more = 0;
        for (const clear of raised) more += await this.applyClearToStore(clear, types);
        return { changed: changed + more, types };
    }

    async applyClearToStore(clear, types) {
        const all = await this.store.listType(clear.k);
        const ids = all.filter((e) => applyClear(e.rec, clear) !== e.rec).map((e) => e.id);
        if (!ids.length) return 0;
        types.add(clear.k);
        return this.store.modify(ids, async (current) => {
            const put = [];
            for (const e of current.values()) {
                const rec = applyClear(e.rec, clear);
                if (rec !== e.rec && !sameRecord(rec, e.rec)) put.push({ ...e, rec });
            }
            return { put, result: put.length };
        });
    }

    /** Sends dirty records in delta batches; marks them clean once stored. Returns the count. */
    async push() {
        const sync = await this.getSync();
        if (!sync) return 0;
        const dirty = await this.store.listDirty();
        if (!dirty.length) return 0;
        const auth = await this.auth(sync);
        const box = this.postBox(sync.url);
        let sent = 0;
        for (let i = 0; i < dirty.length; i += MAX_BATCH_RECORDS) {
            sent += await this.sendDelta(box, auth, dirty.slice(i, i + MAX_BATCH_RECORDS));
        }
        // These deltas count toward the next snapshot when the next pull passes them.
        return sent;
    }

    async sendDelta(box, auth, entries) {
        const body = { v: 1, device: this.device.id, name: this.device.name, at: this.now(), records: entries.map((e) => e.rec) };
        const blob = await sealBatch(auth.keys, this.device.id, 'delta', body);
        if (blob.length > MAX_BLOB_CHARS && entries.length > 1) {
            const half = Math.ceil(entries.length / 2);
            return (await this.sendDelta(box, auth, entries.slice(0, half))) +
                (await this.sendDelta(box, auth, entries.slice(half)));
        }
        await box.postBatch(auth, { kind: 'delta', blob });
        await this.store.lock.run(() => this.store.clearDirtyIf(entries.map((e) => ({ id: e.id, dirty: e.dirty }))));
        return entries.length;
    }

    /**
     * Uploads a snapshot every 7 days or after 2,000 deltas since the last one. Not while batches
     * from a newer version wait to be read after an update: a snapshot makes the post box delete
     * the deltas up to its base and replaces the snapshot a newer version may have made.
     */
    async maybeSnapshot(force = false) {
        const sync = await this.getSync();
        if (!sync || Number.isFinite(sync.rewindTo)) return false;
        const due = force || this.now() - (sync.snapSeenAt || 0) >= SNAPSHOT_EVERY_MS ||
            (sync.deltasSinceSnap || 0) >= SNAPSHOT_AFTER_DELTAS;
        if (!due) return false;
        await this.uploadSnapshot(sync);
        return true;
    }

    /** The whole state as one or more parts (each at most 1.5 MB sealed), `base` = the cursor. */
    async uploadSnapshot(sync) {
        const auth = await this.auth(sync);
        const box = this.postBox(sync.url);
        const oldest = this.now() - TOMBSTONE_KEEP_MS;
        const records = (await this.store.listAll()).map((e) => e.rec)
            .filter((r) => isLive(r) || (Number(r.u) || 0) >= oldest);
        const blobs = await this.sealParts(auth, records);
        const group = randomId();
        const base = sync.cursor || 0;
        for (let i = 0; i < blobs.length; i++) {
            await box.postBatch(auth, { kind: 'snapshot', blob: blobs[i], group, part: i, parts: blobs.length, base });
        }
        await this.saveSync({ snapGroup: group, snapSeenAt: this.now(), deltasSinceSnap: 0 });
        return { group, parts: blobs.length, base };
    }

    async sealParts(auth, records) {
        const seal = (recs) => sealBatch(auth.keys, this.device.id, 'snapshot',
            { v: 1, device: this.device.id, name: this.device.name, at: this.now(), records: recs });
        // Roughly 3 MB of JSON per part (gzip makes it far smaller); halved until it fits.
        const chunks = [];
        let chunk = [];
        let size = 0;
        for (const r of records) {
            const n = JSON.stringify(r).length;
            if (chunk.length && size + n > 3_000_000) {
                chunks.push(chunk);
                chunk = [];
                size = 0;
            }
            chunk.push(r);
            size += n;
        }
        chunks.push(chunk);
        const out = [];
        const sealFitting = async (recs) => {
            const blob = await seal(recs);
            if (blob.length <= MAX_BLOB_CHARS || recs.length <= 1) {
                out.push(blob);
                return;
            }
            const half = Math.ceil(recs.length / 2);
            await sealFitting(recs.slice(0, half));
            await sealFitting(recs.slice(half));
        };
        for (const c of chunks) await sealFitting(c);
        return out;
    }
}

/** "Chrome on Windows", "Firefox on Mac", ... from the browser's user agent. */
export function deviceNameFrom(userAgent = '', brands = []) {
    const ua = String(userAgent);
    const brandNames = (brands || []).map((b) => b && b.brand ? b.brand : '').join(' ');
    let browser = 'Chrome';
    if (/Firefox\//.test(ua)) browser = 'Firefox';
    else if (/Edg\//.test(ua) || /Microsoft Edge/.test(brandNames)) browser = 'Edge';
    else if (/OPR\//.test(ua) || /Opera/.test(brandNames)) browser = 'Opera';
    else if (/Vivaldi/.test(ua) || /Vivaldi/.test(brandNames)) browser = 'Vivaldi';
    else if (/Brave/.test(brandNames) || /Brave/.test(ua)) browser = 'Brave';
    else if (!/Chrome\//.test(ua) && !/Chromium/.test(brandNames)) browser = 'Browser';
    let os = '';
    if (/Windows/.test(ua)) os = 'Windows';
    else if (/CrOS/.test(ua)) os = 'ChromeOS';
    else if (/Android/.test(ua)) os = 'Android';
    else if (/Macintosh|Mac OS X/.test(ua)) os = 'Mac';
    else if (/Linux/.test(ua)) os = 'Linux';
    return os ? browser + ' on ' + os : browser;
}

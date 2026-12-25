// The sync engine (sync/SPEC.md sections 4, 6 and 7): start a space, join one, pull, apply,
// push, snapshots, stop. It works on the same record store as [Library]; the post box only ever
// sees sealed batches.
//
// Settings kept (chrome.storage.local in the extension; never storage.sync):
//   device: {id, name}
//   sync:   {s, url, cursor, snapGroup, snapSeenAt, deltasSinceSnap, names, joinedAt, joinedFrom,
//            skippedFrom, skippedBy, readOwn, highestOwnId}
//           (s = the secret, base64url; absent when not syncing. skippedFrom / skippedBy: set
//           while batches from a newer version wait to be read after an update, SPEC 4.
//           readOwn: this browser's own batches are read too until a pull reaches the end, after
//           joining or reading from 0 again. highestOwnId: the highest id the post box gave this
//           browser's own uploads, compared with `last`, SPEC 7)
//   syncStatus: {lastOk, lastError, lastErrorAt, skipped, running, snapshotTooLargeAt,
//                compactFailedAt}
//   postBoxUrl: the address the person entered (else the build's, if it has one)

import { fromBase64Url, toBase64Url } from './b64.js';
import {
    SealError, answerJoin, deriveSpaceKeys, inviteCode, newSecret, openBatch, sealBatch, randomId
} from './crypto.js';
import { DEFAULT_TIMEOUTS, PostBox, PostBoxError, describeError, normalizeUrl } from './postbox.js';
import { applyClear, isLive, merge, ownTime, recordId, sameRecord } from './records.js';
import { nextDirtyMark } from './store.js';

/** The batch format version this code reads and writes (SPEC 2: `v`). */
export const BATCH_VERSION = 1;
export const MAX_BATCH_RECORDS = 500;
export const MAX_BLOB_CHARS = 1_500_000;
/** Most parts of one snapshot the post box accepts (SPEC 4 and 5). */
export const MAX_SNAPSHOT_PARTS = 4;
export const SNAPSHOT_EVERY_MS = 7 * 24 * 3600 * 1000;
export const SNAPSHOT_AFTER_DELTAS = 2000;
export const TOMBSTONE_KEEP_MS = 365 * 24 * 3600 * 1000;
const PAGE = 100;

/** Size limits; tests make them small. */
export const DEFAULT_LIMITS = Object.freeze({
    maxBlobChars: MAX_BLOB_CHARS,
    maxSnapshotParts: MAX_SNAPSHOT_PARTS,
    // JSON characters tried first for a snapshot part. gzip usually shrinks records 4-6 times;
    // from each part sealed, the next is sized by the ratio just measured.
    snapshotPartChars: 6_000_000
});

/** The smaller of `a` and `b`, where null (or undefined) is "not set". */
function minSet(a, b) {
    if (a === null || a === undefined) return b;
    if (b === null || b === undefined) return a;
    return Math.min(a, b);
}

/** The space is gone from the post box (SPEC 7). */
function isNoSpace(e) {
    return e instanceof PostBoxError && e.status === 404 && e.code === 'no_space';
}

/** The space, or the whole post box, is full (507, SPEC 5). */
function isSpaceFull(e) {
    return e instanceof PostBoxError && e.code === 'space_full';
}

/**
 * After compacting a full space did not help (the snapshot refused with 507, or still no room
 * after it), it is tried again no sooner than this: sealing the whole library at every sync
 * would waste the computer's time while nothing changes.
 */
export const COMPACT_RETRY_MS = 6 * 3600 * 1000;

function validRecord(r) {
    return r && typeof r === 'object' && typeof r.t === 'string' && r.t &&
        typeof r.k === 'string' && r.k && Number.isFinite(Number(r.u)) && typeof r.d === 'string';
}

/** Longest device name kept, and most names read from one snapshot part's `names`. */
const NAME_CHARS = 80;
const MAX_NAMES = 100;
const DEVICE_ID = /^[A-Za-z0-9_-]{1,64}$/;

/**
 * Keeps the device names a batch carries (SPEC 2): every snapshot part's `names` (the devices
 * its sender knows) and the sender's own `name`, which is first-hand and wins. This browser's
 * own entry is never taken from others: it has its own name. Changes `names` in place.
 */
function keepNames(names, body, sender, self) {
    const known = body && body.names;
    if (known && typeof known === 'object' && !Array.isArray(known)) {
        for (const [id, name] of Object.entries(known).slice(0, MAX_NAMES)) {
            if (id !== self && DEVICE_ID.test(id) && typeof name === 'string' && name.trim()) names[id] = name.slice(0, NAME_CHARS);
        }
    }
    if (body && body.name && sender !== self) names[sender] = String(body.name).slice(0, NAME_CHARS);
}

/**
 * The post box gave out ids again from below an id this browser already had from it: it lost its
 * database or was restored from an older copy (SPEC 5 `last`, SPEC 7). `seen` is the larger of
 * the cursor and the highest id the post box gave this browser's own uploads: the pull comes
 * before the push, so the cursor stays below the last push until the next pull, and a copy taken
 * in between has lost that push, which only its id shows (as on Android). Only a number counts:
 * a post box from before `last` existed does not send it.
 */
function postBoxForgot(page, seen) {
    return typeof page.last === 'number' && Number.isFinite(page.last) && seen > page.last;
}

/**
 * Starting (or answering a join code) with no post box address: the published builds have none
 * built in, so the person enters theirs first (the one their phone shows under Settings → Sync).
 */
export class NoPostBoxError extends Error {
    constructor() {
        super('Enter your post box address first');
        this.name = 'NoPostBoxError';
        this.code = 'no_post_box';
    }
}

/**
 * Joining asks the post box the other device named (in its answer to this browser's join code,
 * or in its invite), and answering a join code puts the answer at the post box that code names.
 * That address may not work from this computer: a phone set up with a test post box at
 * http://10.0.2.2:…, which only the Android emulator reaches, or one on another computer's
 * localhost. Those calls get a shorter limit than other post box calls ([DEFAULT_TIMEOUTS]),
 * well inside the 30 s after which a Chrome extension's service worker may be stopped while no
 * extension event arrives (the page waiting for its answer would hear nothing).
 */
export const CODE_ADDRESS_TIMEOUTS = Object.freeze({ answerMs: 15_000, idleMs: 15_000 });

/**
 * The post box a code named could not be reached (no connection, or no answer in time). Nothing
 * was changed on this browser. The message names the address, so a person can tell that it is
 * one this computer cannot open (an emulator's 10.0.2.2, another computer's localhost).
 */
export class UnreachablePostBoxError extends Error {
    constructor(url) {
        // No full stop at the end: the pages add it, as for the other errors.
        super('Could not reach the post box at ' + url + '. Check that this computer can open it, then try again');
        this.name = 'UnreachablePostBoxError';
        this.code = 'unreachable';
        this.url = url;
    }
}

/** A call to a post box a code named: no connection there becomes [UnreachablePostBoxError]. */
async function atCodeAddress(url, call) {
    try {
        return await call();
    } catch (e) {
        if (e instanceof PostBoxError && e.code === 'network') throw new UnreachablePostBoxError(url);
        throw e;
    }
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
     * @param defaultUrl the post box address of this build ('' = none: the person enters one)
     * @param onApplied called with the set of record types that changed after a pull
     * @param version the batch version this code understands (tests: a newer build)
     * @param limits [DEFAULT_LIMITS] (tests: smaller)
     * @param timeouts for post box calls, see [DEFAULT_TIMEOUTS] in postbox.js (tests: shorter)
     * @param codeTimeouts for calls to the post box a code names, see [CODE_ADDRESS_TIMEOUTS]
     *   (tests: shorter)
     */
    constructor({ store, settings, device, fetch = globalThis.fetch.bind(globalThis), now = Date.now,
        defaultUrl = '', onApplied = () => {}, onStatus = () => {},
        version = BATCH_VERSION, limits = {}, timeouts = {}, codeTimeouts = {} }) {
        this.store = store;
        this.settings = settings;
        this.device = device;
        this.fetch = fetch;
        this.now = now;
        this.defaultUrl = defaultUrl ? normalizeUrl(defaultUrl) : '';
        this.onApplied = onApplied;
        this.onStatus = onStatus;
        this.version = version;
        this.limits = { ...DEFAULT_LIMITS, ...limits };
        this.timeouts = timeouts;
        this.codeTimeouts = { ...CODE_ADDRESS_TIMEOUTS, ...codeTimeouts };
        this.keysFor = null;    // {s, keys}
        this.running = null;
        this.again = false;
    }

    // ---- Settings ----------------------------------------------------------------------------

    async getSync() {
        const { sync } = await this.settings.get('sync');
        if (!sync || !sync.s) return null;
        if ('rewindTo' in sync) {
            // Saved by the first version of this extension: the cursor to go back to after an
            // update (the smallest skipped id - 1, or 0 for a snapshot) and no skippedBy (1).
            const { rewindTo, ...rest } = sync;
            if (Number.isFinite(rewindTo) && rest.skippedFrom == null) {
                rest.skippedFrom = rewindTo + 1;
                rest.skippedBy = 1;
            }
            return rest;
        }
        return sync;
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

    /**
     * The post box address: the one in use, else the one the person entered, else the build's;
     * '' when there is none (builds without one built in, before the person enters it).
     */
    async postBoxUrl() {
        const sync = await this.getSync();
        if (sync && sync.url) return sync.url;
        const { postBoxUrl } = await this.settings.get('postBoxUrl');
        return postBoxUrl || this.defaultUrl;
    }

    /** [postBoxUrl], normalized; [NoPostBoxError] when there is none. */
    async requirePostBoxUrl(url) {
        const address = url || await this.postBoxUrl();
        if (!address) throw new NoPostBoxError();
        return normalizeUrl(address);
    }

    /**
     * The post box for starting or joining. While syncing, the space and this browser's cursor
     * belong to the post box in use, so another address is refused: stop syncing first.
     */
    async setPostBoxUrl(url) {
        const clean = url ? normalizeUrl(url) : '';
        // Empty = back to the build's own; '' for a build without one (no address then).
        const target = clean || this.defaultUrl;
        const sync = await this.getSync();
        if (sync) {
            if (target !== normalizeUrl(sync.url)) throw new SyncingError();
            return target;
        }
        // An address the person entered is kept even when it is the build's own, so it stays
        // if a later build has another one or none.
        if (clean) await this.settings.set({ postBoxUrl: clean });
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
        return new PostBox(url, this.fetch, this.timeouts);
    }

    /**
     * The post box a code named, with the shorter limits ([CODE_ADDRESS_TIMEOUTS]): each is the
     * smaller of that limit and this engine's own for other calls (shorter in tests), so a code's
     * post box never waits longer than the others.
     */
    codePostBox(url) {
        const general = { ...DEFAULT_TIMEOUTS, ...this.timeouts };
        const limits = { ...this.timeouts };
        for (const [key, ms] of Object.entries(this.codeTimeouts)) {
            limits[key] = Number.isFinite(general[key]) ? Math.min(general[key], ms) : ms;
        }
        return new PostBox(url, this.fetch, limits);
    }

    /** What the status line and the Sync page show. Never includes the secret. */
    async state() {
        const sync = await this.getSync();
        const status = await this.getStatus();
        const pending = sync ? (await this.store.listDirty()).length : 0;
        return {
            syncing: !!sync,
            url: await this.postBoxUrl(),
            defaultUrl: this.defaultUrl,
            deviceId: this.device.id,
            deviceName: this.device.name,
            running: !!this.running,
            pending,
            lastOk: status.lastOk || 0,
            lastError: status.lastError || '',
            lastErrorAt: status.lastErrorAt || 0,
            // Shown until an update can read what a newer version sent (SPEC 4).
            newer: !!sync && sync.skippedFrom != null,
            skipped: status.skipped || 0,
            snapshotTooLargeAt: status.snapshotTooLargeAt || 0,
            joinedFrom: sync && sync.joinedFrom || '',
            // The batch format this build reads and writes (SPEC 2 `v`), for "About this build".
            syncFormat: this.version
        };
    }

    // ---- Starting, joining, stopping ---------------------------------------------------------

    /**
     * "Start syncing": a new space with this browser's library in it. Once the space exists and
     * the secret is saved, this browser is syncing whatever its first run brings (that outcome
     * goes to the status line): `{ok: true, firstSync}`. The library is marked before the secret
     * is saved: stopped in between (the browser closed), this browser is not syncing and the
     * next start marks it again; the other way round it would sync with its old removals marked
     * to be sent.
     */
    async start(url) {
        const address = await this.requirePostBoxUrl(url);
        const secret = newSecret();
        const s = toBase64Url(secret);
        const auth = await this.auth({ s });
        await this.postBox(address).createSpace(auth);
        await this.markForJoining();
        await this.saveSync({
            s, url: address, cursor: 0, snapGroup: null, snapSeenAt: this.now(),
            deltasSinceSnap: 0, names: {}, joinedAt: this.now(), joinedFrom: '', skippedFrom: null, skippedBy: null,
            // A new space holds nothing of this browser's yet; set as for joining all the same.
            readOwn: true, highestOwnId: 0
        });
        await this.saveStatus({ lastError: '', lastErrorAt: 0, skipped: 0, snapshotTooLargeAt: 0, compactFailedAt: 0 });
        return this.firstRun();
    }

    async firstRun() {
        const run = await this.syncNow();
        return { ok: true, firstSync: !!(run && run.ok) };
    }

    /**
     * Joins the space of `secret` (from an invite, or from an answer to this browser's join code
     * once the person confirmed the check code, SPEC 6): checks the sync code, marks this
     * browser's own library ([markForJoining]), then pulls everything and pushes. Like [start],
     * it has succeeded once the secret is saved (`{ok: true, firstSync}`), and the library is
     * marked before that. A post box this computer cannot reach throws
     * [UnreachablePostBoxError] (naming the address) within [CODE_ADDRESS_TIMEOUTS], with nothing
     * changed, so the person can try again.
     */
    async join(secret, url, from = '') {
        const address = await this.requirePostBoxUrl(url);
        const s = toBase64Url(secret);
        const auth = await this.auth({ s });
        // Throws for a wrong code, a space that is gone or no connection; nothing is changed then.
        await atCodeAddress(address, () => this.codePostBox(address).getBatches(auth, 0, 1));
        if (this.running) await this.running.catch(() => {});
        await this.markForJoining();
        await this.saveSync({
            s, url: address, cursor: 0, snapGroup: null, snapSeenAt: this.now(), deltasSinceSnap: 0,
            names: {}, joinedAt: this.now(), joinedFrom: String(from || '').slice(0, 80), skippedFrom: null, skippedBy: null,
            // This browser may have synced with this space before (its device id stays when it
            // stops): its removals made there were forgotten by markForJoining and must win
            // again over older versions from the other devices, so its own batches are read too
            // until the first pull reaches the end (kept here: a first run that fails goes on).
            readOwn: true, highestOwnId: 0
        });
        await this.saveStatus({ lastError: '', lastErrorAt: 0, skipped: 0, snapshotTooLargeAt: 0, compactFailedAt: 0 });
        return this.firstRun();
    }

    /**
     * Starting or joining a space with an existing library (SPEC 4 and 6), before the first
     * pull. **Joining only adds**: this browser's removals from before (every tombstone and
     * `clear` record, made here or kept from a space it left) are forgotten, never sent; sent,
     * they would remove the space's records on every device. Every live record is re-made by
     * this device at its own time ([joinU]) and marked to be sent; the space's own clears, which
     * arrive with the pull, then apply to it like to any other history. One step under the
     * store's lock, so no change slips in between. It runs before the secret is saved, so
     * stopping part way (its two writes) leaves this browser not syncing, and starting or joining
     * again marks again. Returns the number of records marked.
     */
    async markForJoining() {
        return this.store.lock.run(async () => {
            const all = await this.store.listAll();
            const removals = all.filter((e) => e.t === 'clear' || !isLive(e.rec));
            await this.store.removeMany(removals.map((e) => e.id));
            const put = all.filter((e) => e.t !== 'clear' && isLive(e.rec)).map((e) => ({
                ...e,
                rec: { ...e.rec, u: this.joinU(e.rec), d: this.device.id },
                dirty: nextDirtyMark()
            }));
            await this.store.putMany(put);
            return put.length;
        });
    }

    /**
     * The `u` of a live record marked for joining: its own time (`l`, `at`; its `u` when it has
     * none, SPEC 4), except for a version this browser made itself whose `u` is above that time.
     * Such a record changed after its own time (a renamed channel keeps its `at`), maybe while
     * this browser was not syncing, and the space may already hold this browser's earlier
     * version at the own time: re-made there, one version `(u, d)` would have two contents and
     * the devices would keep different ones. Its own `u` is above every version of it this
     * browser sent, so the change wins as it should. As Android's `joinU`, which takes
     * max(own time, old u + 1) for a record changed since it stopped syncing.
     */
    joinU(rec) {
        const own = ownTime(rec);
        const u = Number(rec.u) || 0;
        if (rec.d === this.device.id) return Math.max(own, u);
        return own || u;
    }

    /**
     * Marks every record this browser holds to be sent again as it is (same `u` and `d`):
     * tombstones, clears and records of unknown types included. For a space the post box lost
     * (404 `no_space`) or a post box that forgot batches (`last` below the cursor, SPEC 7): the
     * removals were made in this space and belong to it, and the other devices already hold
     * these same versions, so nothing changes for them. Re-made at their own time instead, a
     * record changed after it was made (a renamed subscription) could lose to an older removal.
     * As on Android (`markAllForSpaceAgain`). Returns the number of records marked.
     */
    async markWholeLibrary() {
        return this.store.lock.run(async () => {
            const all = await this.store.listAll();
            await this.store.putMany(all.map((e) => ({ ...e, dirty: nextDirtyMark() })));
            return all.length;
        });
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
     * key only, so it never travels as text. `code` is a parsed `join` code. Returns
     * `{check}`, the check code to show once the answer is stored ("Check that the other browser
     * shows 752 218", SPEC 6), or null while not syncing. A code answered before (by anyone)
     * throws [PostBoxError] `exists`; a post box this computer cannot reach
     * [UnreachablePostBoxError].
     */
    async answerJoinCode(code) {
        const sync = await this.getSync();
        if (!sync) return null;
        const answer = await answerJoin(code, fromBase64Url(sync.s), sync.url, this.device.name);
        // The new device asks the post box it named in its code.
        const address = normalizeUrl(code.url);
        await atCodeAddress(address, () => this.codePostBox(address).putRendezvous(answer.rid, answer.body));
        return { check: answer.check };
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
     * Pull, then push, then a snapshot when one is due (or before the push is tried again when
     * the space is full, [pushOrCompact]). One run at a time; a call during a run makes one more
     * run after it. Never throws: the outcome goes to the status.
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
            // Snapshot groups fetched in this run: each at most once (SPEC 4); whether the post
            // box was found to have forgotten batches (`last`), handled once per run (SPEC 7).
            const run = { fetched: new Set(), readAgain: false };
            let pulled;
            let push;
            try {
                pulled = await this.pull(run);
                push = await this.pushOrCompact();
            } catch (e) {
                if (!isNoSpace(e)) throw e;
                // The post box deleted the space (unused for 180 days) or lost it: made again
                // with the same secret and everything sent again (SPEC 7). Once per run: a
                // second no_space fails like any other error.
                await this.recreateSpace();
                pulled = await this.pull(run);
                push = await this.pushOrCompact();
            }
            const snapshot = push.compacted || await this.maybeSnapshot();
            await this.saveStatus({ running: false, lastOk: this.now(), lastError: '', lastErrorAt: 0 });
            return { ok: true, pulled, pushed: push.sent, snapshot };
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
     * 404 `no_space` (SPEC 7): the same space again (same id and token), cursor 0, the whole
     * library marked to be sent ([markWholeLibrary]). Batch ids are never reused, so the other
     * devices pick up the new batches with their cursors as they are. Marked and read from 0
     * before the space is made: stopped right after the `PUT`, the next run would otherwise find
     * the space there, a cursor that `last` does not contradict and nothing to send. Stopped
     * before it, the next run gets `no_space` again and comes here.
     */
    async recreateSpace() {
        const sync = await this.getSync();
        if (!sync) return;
        await this.startOver();
        await this.postBox(sync.url).createSpace(await this.auth(sync));
    }

    /**
     * Everything read again from the start and the whole library sent again (SPEC 7: after 404
     * `no_space`, or when the post box gave out ids again from below the cursor). The library is
     * marked before the cursor goes back, so stopping in between cannot leave a cursor of 0
     * with nothing marked. What a newer version had sent is read again from 0 (or was lost with
     * the batches): nothing is left waiting for an update. This browser's own batches that the
     * post box still has are read too (`readOwn`, as on Android): each marks clean what it holds
     * unchanged, so mostly what the post box lost is sent again. The ids its uploads had are
     * forgotten with the cursor (`highestOwnId`).
     */
    async startOver() {
        await this.markWholeLibrary();
        return this.saveSync({
            cursor: 0, snapGroup: null, snapSeenAt: this.now(), deltasSinceSnap: 0, skippedFrom: null, skippedBy: null,
            readOwn: true, highestOwnId: 0
        });
    }

    /**
     * Fetches and applies batches after the cursor (SPEC 4, "Pull"), a snapshot first when deltas
     * this device has not seen may have been deleted. This browser's own deltas are skipped,
     * except while `readOwn` is set (after joining or reading from 0 again), until a pull reaches
     * the end. `run`: `{fetched, readAgain}` of this sync run (snapshot groups already fetched;
     * whether everything was already read again because the post box forgot batches). Returns
     * the number of records that changed here.
     */
    async pull(run = { fetched: new Set(), readAgain: false }) {
        const fetched = run.fetched;
        let sync = await this.getSync();
        if (!sync) return 0;
        sync = (await this.readSkippedAgain(sync)) || sync;
        const auth = await this.auth(sync);
        const box = this.postBox(sync.url);
        let changed = 0;
        let skipped = 0;
        const types = new Set();
        for (let guard = 0; guard < 10000; guard++) {
            const cursor = sync.cursor || 0;
            const page = await box.getBatches(auth, cursor, PAGE);
            if (!run.readAgain && postBoxForgot(page, Math.max(cursor, Number(sync.highestOwnId) || 0))) {
                // The post box lost its database or was restored from an older copy (SPEC 7):
                // its new ids would hide below this cursor, or a push it stored is gone while
                // its records are marked as sent. Everything is read again from 0 and the whole
                // library sent, so it gets back what it lost. Once per run.
                run.readAgain = true;
                sync = await this.startOver();
                continue;
            }
            const snap = page.snapshot;
            const patch = {};
            if (snap && snap.group !== sync.snapGroup) {
                // Another device made a snapshot: the 7-day and 2,000-delta counts start again.
                Object.assign(patch, { snapGroup: snap.group, snapSeenAt: this.now(), deltasSinceSnap: 0 });
            }

            // "Catching up from a snapshot": deltas after this cursor up to its base may have
            // been deleted; what they held is in the snapshot. Asked on every page, as another
            // device may compact meanwhile. (`oldest` says nothing: ids are not consecutive.)
            if (snap && Number(snap.base) > cursor && !fetched.has(snap.group)) {
                fetched.add(snap.group);
                const got = await this.readSnapshot(box, auth);
                if (got) {
                    fetched.add(got.group);
                    skipped += got.skipped;
                    if (got.group !== (patch.snapGroup || sync.snapGroup)) {
                        Object.assign(patch, { snapGroup: got.group, snapSeenAt: this.now(), deltasSinceSnap: 0 });
                    }
                    if (got.newer) {
                        // A newer version's snapshot: nothing of it is applied. After an update
                        // the cursor goes back to just after this one, so it is fetched again.
                        patch.skippedFrom = minSet(sync.skippedFrom, cursor + 1);
                        patch.skippedBy = this.version;
                    } else {
                        const names = { ...(sync.names || {}) };
                        for (const part of got.parts) {
                            const r = await this.applyRecords(part.body.records);
                            changed += r.changed;
                            r.types.forEach((t) => types.add(t));
                            keepNames(names, part.body, part.device, this.device.id);
                        }
                        patch.names = names;
                    }
                    patch.cursor = Math.max(cursor, got.base);
                }
                // Gone meanwhile (replaced): the next page names the one that replaced it.
                sync = await this.saveSync(patch);
                continue;
            }

            let next = cursor;
            let deltas = (patch.deltasSinceSnap ?? sync.deltasSinceSnap) || 0;
            const names = { ...(sync.names || {}) };
            let skippedFrom = sync.skippedFrom ?? null;
            // Its own batches are skipped (SPEC 4), except after joining or reading from 0
            // again: a removal this browser made in the space, forgotten when it joined again,
            // is only in them, and without them another device's older version would bring the
            // record back here alone (and into this browser's next snapshot). As on Android.
            const readOwn = !!sync.readOwn;
            for (const b of page.batches) {
                if (typeof b.id !== 'number' || b.id <= next) continue;
                if ((readOwn || b.device !== this.device.id) && (b.kind || 'delta') === 'delta') {
                    const r = await this.readBatch(auth.keys, b.device, 'delta', b.blob);
                    if (r.newer) {
                        // Skipped, not lost: read again after an update (readSkippedAgain), and
                        // meanwhile no snapshot of this browser deletes it (maybeSnapshot).
                        skippedFrom = minSet(skippedFrom, b.id);
                        patch.skippedBy = this.version;
                    } else if (r.damaged) {
                        skipped++;
                    } else {
                        const applied = await this.applyRecords(r.body.records);
                        changed += applied.changed;
                        applied.types.forEach((t) => types.add(t));
                        keepNames(names, r.body, b.device, this.device.id);
                    }
                }
                next = b.id;
                // Each delta counts once toward the next snapshot, this browser's own included
                // (push does not count them).
                deltas++;
            }
            const end = !page.more || !page.batches.length;
            // Read to the end: what this browser had of its own in the space is applied.
            const own = end && readOwn ? { readOwn: false } : {};
            sync = await this.saveSync({ ...patch, cursor: next, deltasSinceSnap: deltas, names, skippedFrom, ...own });
            if (end) break;
        }
        if (skipped) {
            const status = await this.getStatus();
            await this.saveStatus({ skipped: (status.skipped || 0) + skipped });
        }
        if (changed) this.onApplied(types);
        return changed;
    }

    /**
     * Batches from a newer version were skipped (`skippedFrom`, SPEC 4) and this code understands
     * a newer version than the one that skipped them (`skippedBy`): the cursor goes back to just
     * before the first of them, so they (or the snapshot that replaced them) are read again;
     * merging is idempotent. Returns the saved settings when it went back, else null.
     */
    async readSkippedAgain(sync) {
        if (!sync || sync.skippedFrom == null) return null;
        if (!(this.version > (Number(sync.skippedBy) || 1))) return null;
        const cursor = Math.max(0, Math.min(sync.cursor || 0, sync.skippedFrom - 1));
        return this.saveSync({ cursor, skippedFrom: null, skippedBy: null });
    }

    /**
     * After this extension was updated (`runtime.onInstalled`): whether batches a newer version
     * sent are now read again (the next pull does the same; this lets the caller sync at once).
     */
    async afterUpdate() {
        return !!(await this.readSkippedAgain(await this.getSync()));
    }

    /**
     * Opens a batch: `{body}` to apply, `{newer: true}` when a newer version made it (SPEC 2), or
     * `{damaged: true}` when it cannot be read (wrong key, changed, not a batch; SPEC 7).
     */
    async readBatch(keys, device, kind, blob) {
        let body;
        try {
            body = await openBatch(keys, device, kind, blob);
        } catch (e) {
            if (!(e instanceof SealError)) throw e;
            return { damaged: true };
        }
        // The version first: a newer one may have changed the body (no `records`), and is then
        // still newer, not damaged, so it is kept and read after an update (SPEC 4). Only a whole
        // JSON number is a version (as on Android).
        const v = Number.isInteger(body.v) ? body.v : NaN;
        if (v > this.version) return { newer: true };
        if (!(v >= 1)) return { damaged: true };
        if (!Array.isArray(body.records)) return { damaged: true };
        return { body };
    }

    /**
     * The latest complete snapshot, opened: `{group, base, parts: [{device, body}], newer,
     * skipped}`, or null when there is none any more. A snapshot with any part from a newer
     * version is `newer` and has no parts: nothing of it may be applied (SPEC 4).
     */
    async readSnapshot(box, auth) {
        const snap = await box.getSnapshot(auth);
        if (!snap || !Array.isArray(snap.parts)) return null;
        const parts = [];
        let skipped = 0;
        let newer = false;
        for (const part of [...snap.parts].sort((a, b) => a.part - b.part)) {
            const r = await this.readBatch(auth.keys, part.device, 'snapshot', part.blob);
            if (r.newer) newer = true;
            else if (r.damaged) skipped++;
            else parts.push({ device: part.device, body: r.body });
        }
        return { group: String(snap.group || ''), base: Number(snap.base) || 0, parts: newer ? [] : parts, newer, skipped };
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
            const changedIds = new Set();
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
                // The post box has `r`: a local change still to be sent that `r` replaced (or
                // equals) need not go again, or this browser would send another device's
                // version once more (as on Android). A combined watch is still sent.
                const dirty = entry && entry.dirty && !sameRecord(merged, r) ? entry.dirty : 0;
                if (local && sameRecord(merged, local)) {
                    if (entry.dirty && !dirty) put.set(id, { ...entry, dirty: 0 });
                    continue;
                }
                put.set(id, { id, t: incoming.t, k: incoming.k, rec: merged, dirty });
                changedIds.add(id);
                types.add(incoming.t);
                if (incoming.t === 'clear' && isLive(merged)) {
                    clears[incoming.k] = merged;
                    raised.push(merged);
                }
            }
            return { put: [...put.values()], result: changedIds.size };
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
                // Every device makes the same tombstone from the clear the post box has: a local
                // change it covers is not sent.
                if (rec !== e.rec && !sameRecord(rec, e.rec)) put.push({ ...e, rec, dirty: 0 });
            }
            return { put, result: put.length };
        });
    }

    /**
     * [push]; when the space (or the whole post box) is full, a snapshot first, then the push
     * once more. The post box accepts a snapshot that frees at least as much as it adds, "so a
     * full space can be compacted" (SPEC 5): it deletes the deltas up to this browser's cursor
     * and already holds the records still to be sent (they go as deltas too, for devices whose
     * cursor is past this one's). Without it the push would fail at every run and the snapshot
     * step after it would never be reached. Not while batches from a newer version wait unread
     * (SPEC 4). When it did not help (the snapshot refused as too big, or still no room after
     * it: the whole post box is full), not again for [COMPACT_RETRY_MS]; the run then reports
     * the push's `space_full`, as before. Returns `{sent, compacted}`.
     */
    async pushOrCompact() {
        try {
            return { sent: await this.push(), compacted: false };
        } catch (e) {
            if (!isSpaceFull(e)) throw e;
            const sync = await this.getSync();
            if (!sync || sync.skippedFrom != null) throw e;
            const failedAt = (await this.getStatus()).compactFailedAt || 0;
            if (failedAt && this.now() - failedAt < COMPACT_RETRY_MS) throw e;
            let snap;
            try {
                snap = await this.uploadSnapshot(sync);
            } catch (e2) {
                if (isSpaceFull(e2)) await this.saveStatus({ compactFailedAt: this.now() });
                throw isSpaceFull(e2) ? e : e2;
            }
            if (!snap) throw e;   // too large for four parts (noted by uploadSnapshot)
            let sent;
            try {
                sent = await this.push();
            } catch (e3) {
                if (isSpaceFull(e3)) await this.saveStatus({ compactFailedAt: this.now() });
                throw e3;
            }
            if (failedAt) await this.saveStatus({ compactFailedAt: 0 });
            return { sent, compacted: true };
        }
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
        const body = { v: this.version, device: this.device.id, name: this.device.name, at: this.now(), records: entries.map((e) => e.rec) };
        const blob = await sealBatch(auth.keys, this.device.id, 'delta', body);
        if (blob.length > this.limits.maxBlobChars && entries.length > 1) {
            const half = Math.ceil(entries.length / 2);
            return (await this.sendDelta(box, auth, entries.slice(0, half))) +
                (await this.sendDelta(box, auth, entries.slice(half)));
        }
        // Its id noted before the records are marked sent: stopped in between, they are only
        // sent again.
        await this.noteOwnId(await box.postBatch(auth, { kind: 'delta', blob }));
        await this.store.lock.run(() => this.store.clearDirtyIf(entries.map((e) => ({ id: e.id, dirty: e.dirty }))));
        return entries.length;
    }

    /**
     * The post box stored one of this browser's uploads (a delta or a snapshot part) under `id`:
     * kept as `highestOwnId` when higher. A post box whose `last` is below it has lost that
     * upload ([postBoxForgot], SPEC 7).
     */
    async noteOwnId(id) {
        if (typeof id !== 'number' || !Number.isFinite(id)) return;
        const sync = await this.getSync();
        if (sync && id > (Number(sync.highestOwnId) || 0)) await this.saveSync({ highestOwnId: id });
    }

    /**
     * Uploads a snapshot every 7 days or after 2,000 deltas since the last one. Not while batches
     * from a newer version wait to be read after an update (SPEC 4): a snapshot makes the post
     * box delete the deltas up to its base and replaces the snapshot a newer version may have
     * made. Returns whether one was sent.
     */
    async maybeSnapshot(force = false) {
        const sync = await this.getSync();
        if (!sync || sync.skippedFrom != null) return false;
        const due = force || this.now() - (sync.snapSeenAt || 0) >= SNAPSHOT_EVERY_MS ||
            (sync.deltasSinceSnap || 0) >= SNAPSHOT_AFTER_DELTAS;
        if (!due) return false;
        return !!(await this.uploadSnapshot(sync));
    }

    /**
     * Every record a snapshot holds (SPEC 4): tombstones, clears and records of types this
     * version does not know included, tombstones older than a year left out.
     */
    async snapshotRecords() {
        const oldest = this.now() - TOMBSTONE_KEEP_MS;
        return (await this.store.listAll()).map((e) => e.rec)
            .filter((r) => isLive(r) || (Number(r.u) || 0) >= oldest);
    }

    /**
     * The whole state as one to four parts of at most 1.5 MB sealed, `base` = the cursor.
     * Returns `{group, parts, base}`, or null when nothing was sent: batches from a newer version
     * wait unread, or the state does not fit in four parts (then the status notes it, and it is tried again at the next occasion (7 days or 2,000
     * deltas later, not at every sync: sealing megabytes every 15 minutes would waste the
     * computer's time for nothing)).
     */
    async uploadSnapshot(sync) {
        // Never while batches from a newer version wait unread (SPEC 4; see maybeSnapshot).
        if (sync.skippedFrom != null) return null;
        const auth = await this.auth(sync);
        const box = this.postBox(sync.url);
        const blobs = await this.sealParts(auth, await this.snapshotRecords(), this.knownNames(sync));
        if (!blobs) {
            await this.saveSync({ snapSeenAt: this.now(), deltasSinceSnap: 0 });
            await this.saveStatus({ snapshotTooLargeAt: this.now() });
            return null;
        }
        const group = randomId();
        const base = sync.cursor || 0;
        for (let i = 0; i < blobs.length; i++) {
            await this.noteOwnId(await box.postBatch(auth, { kind: 'snapshot', blob: blobs[i], group, part: i, parts: blobs.length, base }));
        }
        await this.saveSync({ snapGroup: group, snapSeenAt: this.now(), deltasSinceSnap: 0 });
        if ((await this.getStatus()).snapshotTooLargeAt) await this.saveStatus({ snapshotTooLargeAt: 0 });
        return { group, parts: blobs.length, base };
    }

    /**
     * The names of every device this browser knows, its own included, for a snapshot's `names`
     * (SPEC 2): the deltas that brought them are deleted once the snapshot is stored.
     */
    knownNames(sync) {
        return { ...((sync && sync.names) || {}), [this.device.id]: this.device.name };
    }

    /**
     * Seals `records` in parts filled by their sealed size: each part takes as many records as
     * fit in [limits.maxBlobChars]. The first part tries [limits.snapshotPartChars] of JSON;
     * each later one is sized by the ratio (sealed / JSON) just measured, and a part that seals
     * too large is cut to about 90% by that ratio and sealed again. Null when more than
     * [limits.maxSnapshotParts] parts would be needed (sealing stops there). A single record
     * larger than a part cannot be sent at all and is left out. Every part carries `names`
     * (SPEC 2), the device names this browser knows.
     */
    async sealParts(auth, records, names = this.knownNames(null)) {
        const { maxBlobChars, maxSnapshotParts, snapshotPartChars } = this.limits;
        const at = this.now();
        const seal = (list) => sealBatch(auth.keys, this.device.id, 'snapshot',
            { v: this.version, device: this.device.id, name: this.device.name, at, names, records: list });
        const sizes = records.map((r) => JSON.stringify(r).length + 1);
        const out = [];
        let target = Math.max(1, snapshotPartChars);
        let i = 0;
        while (i < records.length) {
            let end = i;
            let chars = 0;
            while (end < records.length && (end === i || chars + sizes[end] <= target)) {
                chars += sizes[end];
                end++;
            }
            const blob = await seal(records.slice(i, end));
            const fill = Math.floor(chars * 0.9 * maxBlobChars / blob.length);
            if (blob.length <= maxBlobChars) {
                if (out.length >= maxSnapshotParts) return null;
                out.push(blob);
                i = end;
                if (end < records.length) target = Math.max(1, fill);
            } else if (end - i === 1) {
                i = end;
            } else {
                target = Math.max(1, Math.min(chars - 1, fill));
            }
        }
        return out.length ? out : [await seal([])];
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

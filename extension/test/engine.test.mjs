// Engine scenarios against an in-memory post box: browsers that start, join (invite and
// rendezvous with its check code), change things and converge; snapshots (catching up, at most
// four parts); damaged and newer batches; a space the post box lost; going offline.

import test from 'node:test';
import assert from 'node:assert/strict';

import { fromBase64Url, randomId, toBase64Url } from '../src/lib/b64.js';
import {
    deriveSpaceKeys, joinCode, newJoinKeys, openBatch, openJoinAnswer, parseCode, sealBatch
} from '../src/lib/crypto.js';
import { SyncEngine, deviceNameFrom, MAX_BATCH_RECORDS } from '../src/lib/engine.js';
import { Library, LIKED, WATCH_LATER } from '../src/lib/library.js';
import { MemorySettings, MemoryStore } from '../src/lib/store.js';
import { stableJson } from '../src/lib/records.js';
import { FakePostBox } from './fake-postbox.mjs';

const URL_ = 'https://postbox.test';

function world() {
    const clock = { t: 1767000000000 };
    const now = () => clock.t;
    const box = new FakePostBox({ now });
    return { clock, now, box };
}

/**
 * A browser; `version` / `limits` / `timeouts` / `codeTimeouts` as for [SyncEngine] (a newer
 * build, small snapshot parts, short timeouts); `skew`: how far its clock is ahead (ms;
 * negative: behind).
 */
function device(w, name, options = {}) {
    const store = new MemoryStore();
    const settings = new MemorySettings();
    const dev = { id: randomId(), name };
    const skew = options.skew || 0;
    const now = skew ? () => w.now() + skew : w.now;
    const lib = new Library({ store, deviceId: dev.id, now });
    const d = { store, settings, dev, lib, name, now };
    d.engine = engineFor(w, d, options);
    return d;
}

/** Another engine on the same browser's store and settings: the extension after an update. */
function engineFor(w, d, { version, limits, timeouts, codeTimeouts } = {}) {
    return new SyncEngine({ store: d.store, settings: d.settings, device: d.dev, fetch: w.box.fetch, now: d.now || w.now, defaultUrl: URL_, version, limits, timeouts, codeTimeouts });
}

/** The pathnames a device asks for, from now on. */
function logRequests(w, d) {
    const log = [];
    d.engine.fetch = async (u, init = {}) => {
        log.push((init.method || 'GET') + ' ' + new URL(u).pathname);
        return w.box.fetch(u, init);
    };
    return log;
}

async function spaceOf(w, d) {
    const keys = await deriveSpaceKeys(fromBase64Url((await d.engine.getSync()).s));
    return { keys, space: w.box.space(keys.spaceId) };
}

const DAY = 24 * 3600 * 1000;
const ch = (c) => 'UC' + c.repeat(22);

/** The live library of a device, comparable across devices. */
async function view(d) {
    const out = {};
    for (const e of await d.store.listAll()) {
        if (e.rec.x === true || e.t === 'clear') continue;
        const r = { ...e.rec };
        delete r.u;
        delete r.d;
        out[e.id] = stableJson(r);
    }
    return out;
}

async function settle(...devices) {
    for (let round = 0; round < 3; round++) for (const d of devices) await d.engine.syncNow();
}

const video = (id, extra = {}) => ({
    videoId: id, title: 'Title ' + id, channelId: 'UC' + 'a'.repeat(22), channelName: 'Chan', duration: 600, music: false, ...extra
});

test('device names read like "Chrome on Windows"', () => {
    assert.equal(deviceNameFrom('Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0 Safari/537.36'), 'Chrome on Windows');
    assert.equal(deviceNameFrom('Mozilla/5.0 (Macintosh; Intel Mac OS X 14.5; rv:140.0) Gecko/20100101 Firefox/140.0'), 'Firefox on Mac');
    assert.equal(deviceNameFrom('Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0 Safari/537.36 Edg/141.0'), 'Edge on Windows');
    assert.equal(deviceNameFrom('Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0 Safari/537.36',
        [{ brand: 'Brave' }, { brand: 'Chromium' }]), 'Brave on Linux');
    assert.equal(deviceNameFrom('Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0 Safari/537.36 OPR/120.0'), 'Opera on Linux');
});

test('three browsers converge: start, invite, rendezvous, changes everywhere', async () => {
    const w = world();
    const a = device(w, 'Chrome on Windows');
    const b = device(w, 'Firefox on Mac');
    const c = device(w, 'Edge on Windows');

    // A has a library before syncing; B too (it keeps it when joining).
    await a.lib.recordProgress({ ...video('vidA0000001'), position: 120, newSession: true, heard: 120 });
    await a.lib.setSubscribed({ id: 'UC' + 'b'.repeat(22), name: 'B channel' }, true);
    w.clock.t += 1000;
    await b.lib.setInList(WATCH_LATER, video('vidB0000001'), true);

    const started = await a.engine.start(URL_);
    assert.equal(started.ok, true);
    assert.equal((await a.engine.state()).pending, 0);

    // B joins with A's invite code.
    const invite = parseCode(await a.engine.invite());
    assert.equal(invite.kind, 'invite');
    assert.equal(invite.url, URL_);
    w.clock.t += 1000;
    assert.equal((await b.engine.join(invite.secret, invite.url)).ok, true);

    // C joins by showing a join code that A answers (the code pasted into A, as between two
    // browsers; a phone scanning it does the same).
    const keys = await newJoinKeys();
    const rid = randomId();
    const code = joinCode(URL_, rid, keys.publicRaw);
    assert.equal(await c.engine.postBox(URL_).getRendezvous(rid), null, 'nothing before the answer');
    const answered = await a.engine.answerJoinCode(parseCode(code));
    assert.match(answered.check, /^\d{3} \d{3}$/, 'the check code to show, "752 218"');
    await assert.rejects(a.engine.answerJoinCode(parseCode(code)), (e) => e.code === 'exists', 'a code is answered once');
    const got = await c.engine.postBox(URL_).getRendezvous(rid);
    assert.equal(await c.engine.postBox(URL_).getRendezvous(rid), null, 'a rendezvous answer is given once');
    const opened = await openJoinAnswer(keys.privateKey, rid, got);
    assert.equal(opened.from, 'Chrome on Windows');
    assert.equal(opened.check, answered.check, 'both sides show the same check code (SPEC 6)');
    assert.equal((await c.engine.join(opened.secret, opened.url, opened.from)).ok, true);
    assert.equal((await c.engine.state()).joinedFrom, 'Chrome on Windows');

    await settle(a, b, c);
    assert.deepEqual(await view(b), await view(a));
    assert.deepEqual(await view(c), await view(a));
    assert.ok((await view(c))['pli|WATCH_LATER|vidB0000001'], 'B\'s own library reached the others');
    assert.ok((await view(c))['watch|vidA0000001']);

    // Changes on every device.
    w.clock.t += 5000;
    await b.lib.pressLike(video('vidA0000001'), 'like');
    await c.lib.recordProgress({ ...video('vidA0000001'), position: 300, newSession: true, heard: 170 });
    await a.lib.setSubscribed({ id: 'UC' + 'b'.repeat(22) }, false);
    await settle(a, b, c);
    const va = await view(a);
    assert.deepEqual(await view(b), va);
    assert.deepEqual(await view(c), va);
    const watch = (await a.store.get('watch|vidA0000001')).rec;
    assert.equal(watch.p, 300, 'the newest watching sets the place');
    assert.equal(watch.plays[a.dev.id], 1);
    assert.equal(watch.plays[c.dev.id], 1);
    assert.equal(watch.heard[a.dev.id], 120);
    assert.equal(watch.heard[c.dev.id], 170);
    assert.equal(await a.lib.likeState('vidA0000001'), 'like');
    assert.equal(await c.lib.isSubscribed('UC' + 'b'.repeat(22)), false);

    // The devices list names each device.
    const list = await a.engine.devices();
    assert.equal(list.length, 3);
    assert.equal(list.find((d) => d.self).name, 'Chrome on Windows');
    assert.equal(list.find((d) => d.device === b.dev.id).name, 'Firefox on Mac');
});

test('a dirty record stays dirty when it changed again during the push', async () => {
    const w = world();
    const a = device(w, 'A');
    await a.engine.start(URL_);
    await a.lib.recordProgress({ ...video('vid00000001'), position: 30, newSession: true, heard: 30 });
    const realPost = a.engine.postBox.bind(a.engine);
    a.engine.postBox = (url) => {
        const box = realPost(url);
        const post = box.postBatch.bind(box);
        box.postBatch = async (auth, body) => {
            const id = await post(auth, body);
            // A progress write arrives while the batch is on its way.
            await a.lib.recordProgress({ ...video('vid00000001'), position: 45, heard: 15 });
            return id;
        };
        return box;
    };
    await a.engine.push();
    const e = await a.store.get('watch|vid00000001');
    assert.ok(e.dirty > 0, 'the newer change is still to be sent');
    a.engine.postBox = realPost;
    await a.engine.push();
    assert.equal((await a.store.get('watch|vid00000001')).dirty, 0);
});

test('more than 500 changes go in several batches; pulls page through them', async () => {
    const w = world();
    const a = device(w, 'A');
    const b = device(w, 'B');
    await a.engine.start(URL_);
    for (let i = 0; i < 1234; i++) {
        await a.lib.recordProgress({ ...video('v' + String(i).padStart(10, '0')), position: 20, newSession: true, heard: 20 });
    }
    await a.engine.syncNow();
    const space = w.box.space((await deriveSpaceKeys(fromBase64Url((await a.engine.getSync()).s))).spaceId);
    assert.equal(space.deltas.length, Math.ceil(1234 / MAX_BATCH_RECORDS));
    // Many small batches: B pages through them (100 per page).
    for (let i = 0; i < 150; i++) await a.lib.setSubscribed({ id: 'UC' + String(i).padStart(22, '0'), name: 'c' + i }, true), await a.engine.push();
    const inv = parseCode(await a.engine.invite());
    await b.engine.join(inv.secret, inv.url);
    assert.deepEqual(await view(b), await view(a));
    assert.equal((await b.lib.subscriptions()).length, 150);
});

test('snapshot: deltas folded away; a new device starts from the snapshot', async () => {
    const w = world();
    const a = device(w, 'A');
    const b = device(w, 'B');
    await a.engine.start(URL_);
    for (let i = 0; i < 30; i++) {
        await a.lib.setSubscribed({ id: 'UC' + String(i).padStart(22, '0'), name: 'c' + i }, true);
        await a.engine.syncNow();
    }
    await a.lib.removeFromHistory('nothing');
    await a.lib.recordProgress({ ...video('vid00000001'), position: 100, newSession: true, heard: 100 });
    await a.lib.removeFromHistory('vid00000001');   // a tombstone, kept in the snapshot
    await a.engine.syncNow();
    // A week later a sync uploads a snapshot.
    w.clock.t += 7 * 24 * 3600 * 1000 + 1;
    const r = await a.engine.syncNow();
    assert.equal(r.snapshot, true);
    const sync = await a.engine.getSync();
    const space = w.box.space((await deriveSpaceKeys(fromBase64Url(sync.s))).spaceId);
    assert.ok(space.snapshot, 'a complete snapshot');
    assert.equal(space.deltas.length, 0, 'deltas up to the base are gone');

    // After the snapshot A makes one more change; B joins: snapshot, then the delta.
    await a.lib.setSubscribed({ id: 'UC' + 'z'.repeat(22), name: 'late' }, true);
    await a.engine.syncNow();
    const fetchLog = [];
    const realFetch = w.box.fetch;
    b.engine.fetch = async (u, init) => {
        fetchLog.push(new URL(u).pathname);
        return realFetch(u, init);
    };
    const inv = parseCode(await a.engine.invite());
    await b.engine.join(inv.secret, inv.url);
    assert.ok(fetchLog.some((p) => p.endsWith('/snapshot')), 'B read the snapshot');
    assert.deepEqual(await view(b), await view(a));
    assert.equal((await b.store.get('watch|vid00000001')).rec.x, true, 'the tombstone came with the snapshot');
    assert.equal((await b.engine.getSync()).cursor >= space.snapshot.base, true);
});

test('snapshot: tombstones older than a year are left out; large states split into parts', async () => {
    const w = world();
    const a = device(w, 'A');
    await a.engine.start(URL_);
    await a.lib.setSubscribed({ id: 'UC' + 'o'.repeat(22), name: 'old' }, true);
    await a.lib.setSubscribed({ id: 'UC' + 'o'.repeat(22) }, false);
    w.clock.t += 366 * 24 * 3600 * 1000;
    // Long titles that do not compress: several parts.
    for (let i = 0; i < 300; i++) {
        const noise = toBase64Url(crypto.getRandomValues(new Uint8Array(6000)));
        await a.lib.recordProgress({ ...video('n' + String(i).padStart(10, '0')), title: noise.slice(0, 300), position: 20, newSession: true });
        const id = 'watch|n' + String(i).padStart(10, '0');
        const e = await a.store.get(id);
        e.rec.junk = noise;   // a field from a newer version: kept and sent on
        await a.store.putMany([e]);
    }
    await a.engine.syncNow();
    const sync = await a.engine.getSync();
    const res = await a.engine.uploadSnapshot(sync);
    assert.ok(res.parts >= 2, 'split into ' + res.parts + ' parts');
    const keys = await deriveSpaceKeys(fromBase64Url(sync.s));
    const snap = w.box.space(keys.spaceId).snapshot;
    const { openBatch } = await import('../src/lib/crypto.js');
    let count = 0;
    for (const p of snap.parts) {
        assert.ok(p.blob.length <= 1_500_000);
        const body = await openBatch(keys, p.device, 'snapshot', p.blob);
        assert.equal(body.v, 1);
        assert.ok(!body.records.some((r) => r.k === 'UC' + 'o'.repeat(22)), 'old tombstone left out');
        assert.ok(body.records.filter((r) => r.t === 'watch').every((r) => typeof r.junk === 'string'), 'unknown fields kept');
        count += body.records.length;
    }
    assert.equal(count, 300);
});

test('a damaged batch is skipped and counted; a newer version is noted', async () => {
    const w = world();
    const a = device(w, 'A');
    const b = device(w, 'B');
    await a.engine.start(URL_);
    const inv = parseCode(await a.engine.invite());
    await b.engine.join(inv.secret, inv.url);
    const sync = await a.engine.getSync();
    const keys = await deriveSpaceKeys(fromBase64Url(sync.s));
    // Damaged, sealed with another key, and from a newer StreamShield.
    w.box.inject(keys.spaceId, 'mallory', 'AAAA' + 'B'.repeat(80));
    const other = await deriveSpaceKeys(crypto.getRandomValues(new Uint8Array(32)));
    w.box.inject(keys.spaceId, 'other', await sealBatch({ ...other, spaceId: keys.spaceId }, 'other', 'delta', { v: 1, records: [] }));
    w.box.inject(keys.spaceId, 'future', await sealBatch(keys, 'future', 'delta',
        { v: 2, device: 'future', name: 'Phone', at: 1, records: [{ t: 'sub', k: 'UC' + 'f'.repeat(22), u: 1, d: 'future', x: false }] }));
    // A good one after them still arrives.
    await a.lib.setSubscribed({ id: 'UC' + 'g'.repeat(22), name: 'good' }, true);
    await a.engine.syncNow();
    const r = await b.engine.syncNow();
    assert.equal(r.ok, true);
    const st = await b.engine.state();
    assert.equal(st.skipped, 2);
    assert.equal(st.newer, true);
    assert.equal(await b.lib.isSubscribed('UC' + 'g'.repeat(22)), true);
    assert.equal(await b.lib.isSubscribed('UC' + 'f'.repeat(22)), false);
});

test('newer deltas (SPEC 4): skipped, the cursor moves past them, no snapshot deletes them; an update reads them again', async () => {
    const w = world();
    const a = device(w, 'A');
    const b = device(w, 'B');
    await a.engine.start(URL_);
    const inv = parseCode(await a.engine.invite());
    await b.engine.join(inv.secret, inv.url);
    const { keys, space } = await spaceOf(w, b);
    const future = (k) => sealBatch(keys, 'future', 'delta',
        { v: 2, device: 'future', name: 'Phone', at: 1, records: [{ t: 'sub', k, u: w.now(), d: 'future', x: false, name: 'new', at: 1 }] });
    const first = w.box.inject(keys.spaceId, 'future', await future(ch('f')));
    const second = w.box.inject(keys.spaceId, 'future', await future(ch('e')));
    await b.lib.setSubscribed({ id: ch('g'), name: 'good' }, true);
    await b.engine.syncNow();
    let sync = await b.engine.getSync();
    assert.equal(sync.skippedFrom, first, 'skippedFrom = the smallest id skipped');
    assert.equal(sync.skippedBy, 1, 'skippedBy = the newest v understood then');
    assert.ok(sync.cursor >= second, 'the cursor moved past them');
    assert.equal((await b.engine.state()).newer, true, 'the update note');
    assert.equal(await b.lib.isSubscribed(ch('f')), false);

    // A week later neither browser sends a snapshot (both skipped them); deltas still go.
    w.clock.t += 8 * DAY;
    for (const d of [b, a, b]) {
        const r = await d.engine.syncNow();
        assert.equal(r.ok, true);
        assert.equal(r.snapshot, false, d.name + ' made no snapshot');
    }
    await b.lib.setSubscribed({ id: ch('h'), name: 'still pushed' }, true);
    assert.equal((await b.engine.syncNow()).pushed, 1, 'deltas are still pushed');
    assert.ok(space.deltas.some((x) => x.id === first) && space.deltas.some((x) => x.id === second), 'still on the post box');
    assert.equal(space.snapshot, null);

    // The same version starting again changes nothing: it understands no newer v than skippedBy.
    assert.equal(await b.engine.afterUpdate(), false);
    assert.equal((await b.engine.getSync()).skippedFrom, first);

    // Updated to a build that reads v2: cursor = min(cursor, skippedFrom - 1), skippedFrom forgotten.
    const before = (await b.engine.getSync()).cursor;
    const updated = engineFor(w, b, { version: 2 });
    assert.equal(await updated.afterUpdate(), true);
    sync = await updated.getSync();
    assert.equal(sync.cursor, Math.min(before, first - 1));
    assert.equal(sync.skippedFrom, null);
    assert.equal(sync.skippedBy, null);
    assert.equal((await updated.state()).newer, false);
    assert.equal((await updated.syncNow()).ok, true);
    assert.equal(await b.lib.isSubscribed(ch('f')), true, 'read after the update');
    assert.equal(await b.lib.isSubscribed(ch('e')), true);
    assert.equal(await b.lib.isSubscribed(ch('g')), true);
    w.clock.t += 8 * DAY;
    assert.equal((await updated.syncNow()).snapshot, true, 'snapshots again');

    // Without the separate update call the next pull does the same (a v2 build starting).
    const w2 = world();
    const c = device(w2, 'C');
    await c.engine.start(URL_);
    const k2 = (await spaceOf(w2, c)).keys;
    const id = w2.box.inject(k2.spaceId, 'future', await sealBatch(k2, 'future', 'delta',
        { v: 2, device: 'future', name: 'Phone', at: 1, records: [{ t: 'sub', k: ch('q'), u: w2.now(), d: 'future', x: false, name: 'q', at: 1 }] }));
    await c.engine.syncNow();
    assert.equal((await c.engine.getSync()).skippedFrom, id);
    const c2 = engineFor(w2, c, { version: 2 });
    await c2.syncNow();
    assert.equal(await c.lib.isSubscribed(ch('q')), true);
    assert.equal((await c2.getSync()).skippedFrom, null);
});

test('a newer delta whose body changed shape (no records) is newer, not damaged: kept and noted', async () => {
    // A newer v may change the body itself (that is what v is for): v decides before the shape.
    const w = world();
    const a = device(w, 'A');
    const b = device(w, 'B');
    await a.engine.start(URL_);
    const inv = parseCode(await a.engine.invite());
    await b.engine.join(inv.secret, inv.url);
    const { keys, space } = await spaceOf(w, b);
    const id = w.box.inject(keys.spaceId, 'future', await sealBatch(keys, 'future', 'delta',
        { v: 2, device: 'future', name: 'Phone', at: 1, changes: { sub: [{ k: ch('f'), u: w.now() }] } }));
    // A v1 batch without records is still damaged, and so are a body that is not an object and
    // a version that is not a whole number (as on Android).
    w.box.inject(keys.spaceId, 'old', await sealBatch(keys, 'old', 'delta', { v: 1, device: 'old', name: 'Old', at: 1 }));
    w.box.inject(keys.spaceId, 'list', await sealBatch(keys, 'list', 'delta', [{ v: 2, records: [] }]));
    w.box.inject(keys.spaceId, 'text', await sealBatch(keys, 'text', 'delta', { v: '2', records: [] }));
    assert.equal((await b.engine.syncNow()).ok, true);
    const sync = await b.engine.getSync();
    assert.equal(sync.skippedFrom, id, 'skippedFrom = its id');
    assert.ok(sync.cursor > id, 'the cursor moved past it');
    const st = await b.engine.state();
    assert.equal(st.newer, true, 'the update note');
    assert.equal(st.skipped, 3, 'only the v1 batch without records, the list and the text version are damaged');

    // A week later no snapshot of either browser deletes it.
    w.clock.t += 8 * DAY;
    for (const d of [b, a, b]) assert.equal((await d.engine.syncNow()).snapshot, false, d.name + ' made no snapshot');
    assert.ok(space.deltas.some((x) => x.id === id), 'still on the post box');
});

test('a newer one-part snapshot whose body changed shape (no records): nothing applied, skippedFrom = cursor + 1', async () => {
    const w = world();
    const a = device(w, 'A');
    await a.engine.start(URL_);
    const inv = parseCode(await a.engine.invite());
    await a.lib.setSubscribed({ id: ch('s'), name: 'before the snapshot' }, true);
    await a.engine.syncNow();
    const { keys, space } = await spaceOf(w, a);
    const base = Math.max(...space.deltas.map((x) => x.id));
    const blob = await sealBatch(keys, 'future', 'snapshot', { v: 2, device: 'future', name: 'Phone', at: 1, changes: {} });
    w.box.postBatch(space, 'future', { kind: 'snapshot', blob, group: 'g-future', part: 0, parts: 1, base });
    assert.equal(space.snapshot.group, 'g-future');
    // After it, a v1 change from A.
    await a.lib.setSubscribed({ id: ch('a'), name: 'after the snapshot' }, true);
    await a.engine.syncNow();

    // B (v1) joins: fetches the snapshot, cannot read it, and remembers it for after an update.
    const b = device(w, 'B');
    assert.equal((await b.engine.join(inv.secret, inv.url)).ok, true);
    const sync = await b.engine.getSync();
    assert.equal(sync.skippedFrom, 1, 'cursor 0 + 1');
    assert.ok(sync.cursor >= base, 'the cursor went to its base and on');
    const st = await b.engine.state();
    assert.equal(st.newer, true, 'the update note');
    assert.equal(st.skipped || 0, 0, 'not counted as damaged');
    assert.equal(await b.lib.isSubscribed(ch('a')), true, 'the deltas after it were read');
    w.clock.t += 8 * DAY;
    assert.equal((await b.engine.syncNow()).snapshot, false, 'the newer snapshot is not replaced');
    assert.equal(space.snapshot.group, 'g-future');
});

test('a newer snapshot (SPEC 4): nothing applied, skippedFrom = cursor + 1, cursor = its base, deltas after it read; an update fetches it again', async () => {
    const w = world();
    const a = device(w, 'A');
    await a.engine.start(URL_);
    const inv = parseCode(await a.engine.invite());
    // N, a newer build (v2), joins with a library and sends a v2 snapshot.
    const n = device(w, 'N', { version: 2 });
    await n.lib.setSubscribed({ id: ch('n'), name: 'from the newer build' }, true);
    await n.engine.join(inv.secret, inv.url);
    await n.engine.syncNow();
    assert.ok(await n.engine.uploadSnapshot(await n.engine.getSync()));
    const { space } = await spaceOf(w, n);
    const base = space.snapshot.base;
    assert.ok(base > 0);
    // After it, a v1 change from A.
    await a.lib.setSubscribed({ id: ch('a'), name: 'after the snapshot' }, true);
    await a.engine.syncNow();

    // B (v1) joins: fetches the snapshot, cannot read it, applies nothing of it.
    const b = device(w, 'B');
    await b.engine.join(inv.secret, inv.url);
    const sync = await b.engine.getSync();
    assert.equal(sync.skippedFrom, 1, 'cursor 0 + 1');
    assert.equal(sync.skippedBy, 1);
    assert.ok(sync.cursor >= base, 'the cursor went to its base and on');
    assert.equal(await b.lib.isSubscribed(ch('n')), false, 'nothing of the newer snapshot');
    assert.equal(await b.lib.isSubscribed(ch('a')), true, 'the deltas after it were read');
    assert.equal((await b.engine.state()).newer, true);
    w.clock.t += 8 * DAY;
    assert.equal((await b.engine.syncNow()).snapshot, false, 'the newer snapshot is not replaced');
    assert.equal(space.snapshot.base, base);

    // Updated: back to cursor 0 (skippedFrom - 1); the snapshot is fetched again and read.
    const updated = engineFor(w, b, { version: 2 });
    assert.equal(await updated.afterUpdate(), true);
    assert.equal((await updated.getSync()).cursor, 0);
    const log = [];
    updated.fetch = async (u, init = {}) => {
        log.push(new URL(u).pathname);
        return w.box.fetch(u, init);
    };
    assert.equal((await updated.syncNow()).ok, true);
    assert.equal(log.filter((x) => x.endsWith('/snapshot')).length, 1);
    assert.equal(await b.lib.isSubscribed(ch('n')), true);
    assert.equal(await b.lib.isSubscribed(ch('a')), true);
});

test('catching up from a snapshot (SPEC 4): only when its base is above the cursor, once per group per sync; oldest is never used', async () => {
    const w = world();
    const a = device(w, 'A');
    const b = device(w, 'B');
    await a.engine.start(URL_);
    const inv = parseCode(await a.engine.invite());
    await b.engine.join(inv.secret, inv.url);
    await settle(a, b);
    const { space } = await spaceOf(w, a);

    // A compacts while B is level with it: B's cursor equals the base, so B does not fetch it,
    // although other spaces took ids meanwhile and the oldest delta is far above B's cursor.
    await a.engine.uploadSnapshot(await a.engine.getSync());
    assert.equal(space.snapshot.base, (await b.engine.getSync()).cursor);
    w.box.nextId += 50;
    await a.lib.setSubscribed({ id: ch('x'), name: 'x' }, true);
    await a.engine.syncNow();
    const page = await b.engine.postBox(URL_).getBatches(await b.engine.auth(await b.engine.getSync()), (await b.engine.getSync()).cursor, 10);
    assert.ok(page.oldest > (await b.engine.getSync()).cursor + 1, 'the oldest delta is above the cursor');
    let log = logRequests(w, b);
    await b.engine.syncNow();
    assert.equal(log.filter((x) => x.endsWith('/snapshot')).length, 0, 'not fetched');
    assert.equal(await b.lib.isSubscribed(ch('x')), true);

    // B is away while A changes things and compacts them away: B fetches the snapshot once,
    // moves to its base and reads the delta after it.
    for (let i = 0; i < 5; i++) {
        await a.lib.setSubscribed({ id: ch(String(i)), name: 'c' + i }, true);
        await a.engine.syncNow();
    }
    await a.engine.uploadSnapshot(await a.engine.getSync());
    await a.lib.setSubscribed({ id: ch('y'), name: 'after' }, true);
    await a.engine.syncNow();
    const base = space.snapshot.base;
    assert.ok(base > (await b.engine.getSync()).cursor);
    log = logRequests(w, b);
    await b.engine.syncNow();
    assert.equal(log.filter((x) => x.endsWith('/snapshot')).length, 1);
    assert.ok((await b.engine.getSync()).cursor > base);
    assert.equal((await b.engine.getSync()).snapGroup, space.snapshot.group);
    assert.deepEqual(await view(b), await view(a));

    // A post box that keeps naming a snapshot above the cursor (another device compacting all
    // the time) is answered with one fetch per group per sync, not a loop.
    const real = w.box.fetch;
    let fetches = 0;
    b.engine.fetch = async (u, init = {}) => {
        const path = new URL(u).pathname;
        if (path.endsWith('/snapshot')) fetches++;
        const r = await real(u, init);
        if (!path.endsWith('/batches') || (init.method || 'GET') !== 'GET') return r;
        const body = await r.json();
        body.snapshot = { ...body.snapshot, base: Number(new URL(u).searchParams.get('after')) + 1000 };
        return new Response(JSON.stringify(body), { status: 200 });
    };
    assert.equal((await b.engine.syncNow()).ok, true);
    assert.equal(fetches, 1, 'once in this sync');
    assert.equal((await b.engine.syncNow()).ok, true);
    assert.equal(fetches, 2, 'once again in the next sync');

    // Announced but gone meanwhile (404 no_snapshot): no loop, the deltas are read.
    b.engine.fetch = async (u, init = {}) => {
        const path = new URL(u).pathname;
        if (path.endsWith('/snapshot')) {
            fetches++;
            return new Response(JSON.stringify({ error: 'no_snapshot' }), { status: 404 });
        }
        const r = await real(u, init);
        if (!path.endsWith('/batches') || (init.method || 'GET') !== 'GET') return r;
        const body = await r.json();
        body.snapshot = { group: 'gone', base: 1e9, parts: 1 };
        return new Response(JSON.stringify(body), { status: 200 });
    };
    await a.lib.setSubscribed({ id: ch('z'), name: 'z' }, true);
    await a.engine.syncNow();
    assert.equal((await b.engine.syncNow()).ok, true);
    assert.equal(fetches, 3);
    assert.equal(await b.lib.isSubscribed(ch('z')), true);
});

test('snapshots (SPEC 4): parts filled by sealed size, at most four; a larger state is not sent, noted and tried at the next occasion', async () => {
    const w = world();
    const limits = { maxBlobChars: 40000, snapshotPartChars: 400000 };
    const a = device(w, 'A', { limits });
    await a.engine.start(URL_);
    // Records that do not compress: a field from a newer version holding 2,000 random characters.
    const add = async (from, to) => {
        for (let i = from; i < to; i++) {
            const id = 'n' + String(i).padStart(10, '0');
            await a.lib.recordProgress({ ...video(id), position: 20, newSession: true });
            const e = await a.store.get('watch|' + id);
            e.rec.junk = toBase64Url(crypto.getRandomValues(new Uint8Array(1500)));
            await a.store.putMany([e]);
        }
    };
    await add(0, 50);
    await a.engine.syncNow();
    const res = await a.engine.uploadSnapshot(await a.engine.getSync());
    assert.ok(res && res.parts >= 2 && res.parts <= 4, res && res.parts + ' parts');
    const { keys, space } = await spaceOf(w, a);
    const { openBatch } = await import('../src/lib/crypto.js');
    let count = 0;
    space.snapshot.parts.forEach((p, i) => {
        assert.ok(p.blob.length <= limits.maxBlobChars, 'part ' + i + ' fits');
        if (i < space.snapshot.parts.length - 1) assert.ok(p.blob.length >= 0.75 * limits.maxBlobChars, 'part ' + i + ' is filled: ' + p.blob.length);
    });
    for (const p of space.snapshot.parts) count += (await openBatch(keys, p.device, 'snapshot', p.blob)).records.length;
    assert.equal(count, 50, 'every record');

    // Twice as much does not fit in four parts: nothing is sent, the status notes it.
    await add(50, 200);
    await a.engine.syncNow();
    const group = space.snapshot.group;
    const log = logRequests(w, a);
    w.clock.t += 8 * DAY;
    const r = await a.engine.syncNow();
    assert.equal(r.ok, true);
    assert.equal(r.snapshot, false);
    assert.equal(space.snapshot.group, group, 'the old snapshot stays');
    assert.equal(log.filter((x) => x.startsWith('POST') && x.endsWith('/batches')).length, 0, 'no part was sent');
    const st = await a.engine.state();
    assert.equal(st.snapshotTooLargeAt, w.now());
    assert.equal(st.lastError, '', 'syncing goes on');
    // Not at every sync: at the next occasion (7 days later).
    w.clock.t += DAY;
    assert.equal((await a.engine.syncNow()).snapshot, false);
    assert.equal((await a.engine.state()).snapshotTooLargeAt, w.now() - DAY);
    // A larger part size (an update, a smaller library) lets it through and clears the note.
    a.engine.limits = { ...a.engine.limits, maxBlobChars: 1_500_000 };
    w.clock.t += 7 * DAY;
    assert.equal((await a.engine.syncNow()).snapshot, true);
    assert.equal((await a.engine.state()).snapshotTooLargeAt, 0);
    assert.notEqual(space.snapshot.group, group);
});

test('the post box lost the space (404 no_space, SPEC 7): made again with the same secret, everything sent; once per sync', async () => {
    const w = world();
    const a = device(w, 'A');
    const b = device(w, 'B');
    await a.lib.setSubscribed({ id: ch('a'), name: 'a' }, true);
    await a.engine.start(URL_);
    const inv = parseCode(await a.engine.invite());
    await b.lib.recordProgress({ ...video('vidB0000001'), position: 50, newSession: true });
    await b.engine.join(inv.secret, inv.url);
    await settle(a, b);
    const { keys } = await spaceOf(w, a);
    const firstNew = w.box.nextId;
    w.box.deleteSpace(keys.spaceId);

    await a.lib.setSubscribed({ id: ch('c'), name: 'c' }, true);
    const log = logRequests(w, a);
    const r = await a.engine.syncNow();
    assert.equal(r.ok, true);
    assert.equal(log.filter((x) => x === 'PUT /v1/spaces/' + keys.spaceId).length, 1, 'made again once');
    const space = w.box.space(keys.spaceId);
    assert.ok(space, 'the same space id');
    assert.ok(space.deltas.length >= 1 && space.deltas.every((x) => x.id >= firstNew), 'new ids only');
    assert.equal((await a.engine.state()).pending, 0, 'the whole library was sent');
    assert.equal((await a.engine.getSync()).skippedFrom, null);
    // B, whose cursor is below the new ids, picks them up as usual.
    assert.ok((await b.engine.getSync()).cursor < firstNew);
    assert.equal((await b.engine.syncNow()).ok, true);
    assert.equal(await b.lib.isSubscribed(ch('c')), true);
    await settle(a, b);
    assert.deepEqual(await view(b), await view(a));

    // A post box that keeps answering no_space: one try to make it again per sync, then an error.
    const real = w.box.fetch;
    let puts = 0;
    a.engine.fetch = async (u, init = {}) => {
        if ((init.method || 'GET') === 'PUT') {
            puts++;
            return real(u, init);
        }
        return new Response(JSON.stringify({ error: 'no_space' }), { status: 404 });
    };
    const failed = await a.engine.syncNow();
    assert.equal(failed.ok, false);
    assert.equal(failed.error, 'no_space');
    assert.equal(puts, 1);
    assert.match((await a.engine.state()).lastError, /no longer exists/);
    a.engine.fetch = real;
    assert.equal((await a.engine.syncNow()).ok, true);
});

test('settings saved by the first version (rewindTo) read as skippedFrom', async () => {
    const w = world();
    const a = device(w, 'A');
    await a.engine.start(URL_);
    const sync = (await a.settings.get('sync')).sync;
    await a.settings.set({ sync: { ...sync, cursor: 40, rewindTo: 11 } });
    const got = await a.engine.getSync();
    assert.equal(got.skippedFrom, 12);
    assert.equal(got.skippedBy, 1);
    assert.equal('rewindTo' in got, false);
    assert.equal((await a.engine.state()).newer, true);
    assert.equal(await engineFor(w, a, { version: 2 }).afterUpdate(), true);
    assert.equal((await a.engine.getSync()).cursor, 11);
});

test('each delta counts once toward the next snapshot, this browser\'s own included', async () => {
    const w = world();
    const a = device(w, 'A');
    await a.engine.start(URL_);
    for (let i = 0; i < 10; i++) {
        await a.lib.setSubscribed({ id: 'UC' + String(i).padStart(22, '0'), name: 'c' + i }, true);
        await a.engine.syncNow();
    }
    await a.engine.syncNow();
    const keys = await deriveSpaceKeys(fromBase64Url((await a.engine.getSync()).s));
    assert.equal(w.box.space(keys.spaceId).deltas.length, 10);
    assert.equal((await a.engine.getSync()).deltasSinceSnap, 10);
});

test('starting or joining succeeds once the secret is saved, even when the first sync fails', async () => {
    const w = world();
    const a = device(w, 'A');
    // The space is made, then the post box fails (503) for everything else.
    let failing = false;
    const flaky = async (u, init = {}) => {
        if (failing) return new Response(JSON.stringify({ error: 'oops' }), { status: 503 });
        const r = await w.box.fetch(u, init);
        if ((init.method || 'GET') === 'PUT') failing = true;
        return r;
    };
    a.engine.fetch = flaky;
    await a.lib.setSubscribed({ id: 'UC' + 'a'.repeat(22), name: 'mine' }, true);
    const started = await a.engine.start(URL_);
    assert.deepEqual(started, { ok: true, firstSync: false });
    const st = await a.engine.state();
    assert.equal(st.syncing, true);
    assert.equal(st.lastError, 'The post box had a problem');
    assert.equal(st.pending, 1, 'the library waits to be sent');
    failing = false;
    a.engine.fetch = w.box.fetch;
    assert.equal((await a.engine.syncNow()).ok, true);

    // Joining: the code is checked, then the first run fails.
    const b = device(w, 'B');
    let calls = 0;
    b.engine.fetch = async (u, init) => (++calls > 1 ? new Response('', { status: 502 }) : w.box.fetch(u, init));
    const inv = parseCode(await a.engine.invite());
    assert.deepEqual(await b.engine.join(inv.secret, inv.url), { ok: true, firstSync: false });
    assert.equal((await b.engine.state()).syncing, true);
    b.engine.fetch = w.box.fetch;
    assert.equal((await b.engine.syncNow()).ok, true);
    assert.equal(await b.lib.isSubscribed('UC' + 'a'.repeat(22)), true);
});

test('the post box cannot be changed while syncing', async () => {
    const w = world();
    const a = device(w, 'A');
    assert.equal(await a.engine.setPostBoxUrl('https://other.test/'), 'https://other.test');
    assert.equal(await a.engine.postBoxUrl(), 'https://other.test');
    assert.equal(await a.engine.setPostBoxUrl(''), URL_, 'back to the build\'s');
    await a.engine.start(URL_);
    await a.lib.setSubscribed({ id: 'UC' + 'a'.repeat(22), name: 'mine' }, true);
    await a.engine.syncNow();
    const before = await a.engine.getSync();
    await assert.rejects(a.engine.setPostBoxUrl('https://other.test'), (e) => e.code === 'syncing');
    assert.equal(await a.engine.setPostBoxUrl(URL_ + '/'), URL_, 'the same address is fine');
    assert.deepEqual(await a.engine.getSync(), before, 'cursor and address kept');
    assert.equal((await a.engine.syncNow()).ok, true);
    await a.engine.stop();
    assert.equal(await a.engine.setPostBoxUrl('https://other.test'), 'https://other.test');
});

test('offline: changes stay dirty, the status says so, the next run sends them', async () => {
    const w = world();
    const a = device(w, 'A');
    await a.engine.start(URL_);
    await a.lib.setInList(WATCH_LATER, video('vid00000001'), true);
    w.box.offline = true;
    const r = await a.engine.syncNow();
    assert.equal(r.ok, false);
    const st = await a.engine.state();
    assert.equal(st.lastError, 'No connection to the post box');
    assert.equal(st.pending, 1);
    w.box.offline = false;
    assert.equal((await a.engine.syncNow()).ok, true);
    const st2 = await a.engine.state();
    assert.equal(st2.lastError, '');
    assert.equal(st2.pending, 0);
});

test('joining with a wrong code saves nothing', async () => {
    const w = world();
    const a = device(w, 'A');
    await a.engine.start(URL_);
    const b = device(w, 'B');
    await assert.rejects(b.engine.join(crypto.getRandomValues(new Uint8Array(32)), URL_), (e) => e.code === 'no_space');
    assert.equal(await b.engine.getSync(), null);
});

test('joining through a post box this computer cannot reach: a plain error naming it within the limit, nothing joined; Yes again joins once it answers', async () => {
    const w = world();
    const a = device(w, 'A');
    await a.engine.start(URL_);
    const secret = fromBase64Url((await a.engine.getSync()).s);
    // The phone named a post box only its emulator reaches; here it never answers (and does not
    // even listen to the abort signal), as one on another network.
    const phoneBox = 'http://10.0.2.2:8799';
    const b = device(w, 'B', { codeTimeouts: { answerMs: 150, idleMs: 150 } });
    await b.lib.setSubscribed({ id: ch('b'), name: 'b' }, true);
    await b.lib.recordProgress({ videoId: 'vidBBBBBBB01', title: 'B', channelId: ch('b'), channelName: 'b', duration: 600, position: 30, heard: 30 });
    const before = await b.store.listAll();
    let silent = true;
    const asked = [];
    b.engine.fetch = (u, init = {}) => {
        asked.push(new URL(u).origin);
        if (silent && u.startsWith(phoneBox)) return new Promise(() => {});
        return w.box.fetch(u.replace(phoneBox, URL_), init);
    };
    const started = Date.now();
    await assert.rejects(b.engine.join(secret, phoneBox, 'Phone'), (e) => {
        assert.equal(e.code, 'unreachable');
        assert.equal(e.message, 'Could not reach the post box at http://10.0.2.2:8799. Check that this computer can open it, then try again');
        return true;
    });
    assert.ok(Date.now() - started < 3000, 'ended by the limit');
    assert.deepEqual([...new Set(asked)], [phoneBox], 'only the address the phone named was asked');
    // Nothing half-joined: not syncing, nothing marked to be sent, the library as it was.
    assert.equal(await b.engine.getSync(), null);
    assert.equal((await b.engine.state()).pending, 0);
    assert.deepEqual(await b.store.listAll(), before);
    assert.equal((await b.engine.getStatus()).lastError, undefined, 'the status line is not touched');

    // The address works from this computer now: the same answer joins.
    silent = false;
    const r = await b.engine.join(secret, phoneBox, 'Phone');
    assert.deepEqual(r, { ok: true, firstSync: true });
    assert.equal((await b.engine.getSync()).url, phoneBox);
    await settle(a, b);
    assert.deepEqual(await view(a), await view(b));
});

test('answering a join code at a post box this computer cannot reach: a plain error naming it, the code can be answered again', async () => {
    const w = world();
    const a = device(w, 'A', { codeTimeouts: { answerMs: 150, idleMs: 150 } });
    await a.engine.start(URL_);
    const keys = await newJoinKeys();
    const rid = randomId();
    const otherBox = 'http://localhost:8799';
    const code = parseCode(joinCode(otherBox, rid, keys.publicRaw));
    let silent = true;
    a.engine.fetch = (u, init = {}) => {
        if (u.startsWith(otherBox)) return silent ? new Promise(() => {}) : w.box.fetch(u.replace(otherBox, URL_), init);
        return w.box.fetch(u, init);
    };
    await assert.rejects(a.engine.answerJoinCode(code), (e) => e.code === 'unreachable' &&
        e.message === 'Could not reach the post box at http://localhost:8799. Check that this computer can open it, then try again');
    silent = false;
    const answered = await a.engine.answerJoinCode(code);
    assert.match(answered.check, /^\d{3} \d{3}$/);
    assert.ok(await openJoinAnswer(keys.privateKey, rid, await (await w.box.fetch(URL_ + '/v1/rendezvous/' + rid)).json()));
});

test("a code's post box never waits longer than the engine's other post box calls", async () => {
    const w = world();
    const a = device(w, 'A');
    await a.engine.start(URL_);
    const secret = fromBase64Url((await a.engine.getSync()).s);
    // Shorter limits for every call (as in tests, or a tighter default later), none of its own
    // for a code's post box: those calls end within the shorter ones, not after 15 s.
    const b = device(w, 'B', { timeouts: { answerMs: 150, idleMs: 150 } });
    b.engine.fetch = () => new Promise(() => {});
    const started = Date.now();
    await assert.rejects(b.engine.join(secret, 'http://10.0.2.2:8799', 'Phone'), (e) => e.code === 'unreachable');
    assert.ok(Date.now() - started < 3000, 'ended by the shorter limit');
    assert.equal(await b.engine.getSync(), null);
    // Each limit is the smaller of the two, key by key; other limits are kept.
    const limits = (engine) => engine.codePostBox('http://10.0.2.2:8799').timeouts;
    assert.deepEqual(
        [limits(b.engine).answerMs, limits(b.engine).idleMs, limits(b.engine).uploadCharsPerSecond],
        [150, 150, 25_000]);
    const c = device(w, 'C', { timeouts: { answerMs: 60_000, idleMs: 5_000 } });
    assert.deepEqual([limits(c.engine).answerMs, limits(c.engine).idleMs], [15_000, 5_000]);
    const d = device(w, 'D');
    assert.deepEqual([limits(d.engine).answerMs, limits(d.engine).idleMs], [15_000, 15_000]);
});

test('clearing history on one device clears older watches everywhere, newer ones stay', async () => {
    const w = world();
    const a = device(w, 'A');
    const b = device(w, 'B');
    await a.engine.start(URL_);
    const inv = parseCode(await a.engine.invite());
    await b.engine.join(inv.secret, inv.url);
    await a.lib.recordProgress({ ...video('old00000001'), position: 50, newSession: true });
    await b.lib.recordProgress({ ...video('old00000002'), position: 50, newSession: true });
    await settle(a, b);
    w.clock.t += 1000;
    await a.lib.clearHistory();
    w.clock.t += 1000;
    // B watches something new before it hears of the clear.
    await b.lib.recordProgress({ ...video('new00000001'), position: 50, newSession: true });
    await settle(a, b);
    for (const d of [a, b]) {
        const ids = (await d.lib.history()).map((r) => r.k);
        assert.deepEqual(ids, ['new00000001'], d.name);
    }
});

test('stop syncing forgets the secret and dirty marks, keeps the library', async () => {
    const w = world();
    const a = device(w, 'A');
    await a.engine.start(URL_);
    await a.lib.setSubscribed({ id: 'UC' + 'k'.repeat(22), name: 'kept' }, true);
    await a.engine.stop();
    assert.equal(await a.engine.getSync(), null);
    assert.equal(await a.engine.invite(), null);
    assert.equal((await a.store.listDirty()).length, 0);
    assert.equal(await a.lib.isSubscribed('UC' + 'k'.repeat(22)), true);
    const settings = JSON.stringify(a.settings.data);
    assert.ok(!settings.includes('"s"'), 'no secret left in the settings');
});

test('likes and dislikes exclude each other, like the phone', async () => {
    const w = world();
    const a = device(w, 'A');
    const v = video('vid00000001');
    assert.equal(await a.lib.pressLike(v, 'like'), 'like');
    assert.equal(await a.lib.inList(LIKED, v.videoId), true);
    assert.equal(await a.lib.pressLike(v, 'dislike'), 'dislike');
    assert.equal(await a.lib.inList(LIKED, v.videoId), false);
    assert.equal(await a.lib.likeState(v.videoId), 'dislike');
    assert.equal(await a.lib.pressLike(v, 'like'), 'like');
    assert.equal(await a.lib.isDisliked(v.videoId), false);
    assert.equal(await a.lib.pressLike(v, 'like'), '');
    const items = await a.store.listType('pli');
    assert.equal(items[0].rec.x, true, 'removal is a tombstone');
});

test('progress: plays per session, heard seconds, furthest point and resume', async () => {
    const w = world();
    const a = device(w, 'A');
    const v = video('vid00000001');
    await a.lib.recordProgress({ ...v, position: 5, newSession: true, heard: 0 });
    w.clock.t += 15000;
    await a.lib.recordProgress({ ...v, position: 20, heard: 15 });
    w.clock.t += 15000;
    await a.lib.recordProgress({ ...v, position: 400, heard: 4 });   // a seek
    let r = await a.lib.watchRecord(v.videoId);
    assert.equal(r.plays[a.dev.id], 1);
    assert.equal(r.heard[a.dev.id], 19);
    assert.equal(r.p, 400);
    assert.equal(r.n, 600);
    assert.ok(Math.abs(r.f - 400 / 600) < 1e-9);
    assert.equal(r.ti, 'Title vid00000001');
    assert.equal(await a.lib.resumeFor(v.videoId), 400);
    w.clock.t += 1000;
    await a.lib.recordProgress({ ...v, position: 100, newSession: true });
    r = await a.lib.watchRecord(v.videoId);
    assert.equal(r.plays[a.dev.id], 2);
    assert.ok(Math.abs(r.f - 400 / 600) < 1e-9, 'the furthest point stays');
    assert.ok(r.u > r.f0);
    assert.equal(await a.lib.resumeFor(v.videoId), 100);
    await a.lib.recordProgress({ ...video('song0000001', { music: true }), position: 100, newSession: true });
    assert.equal(await a.lib.resumeFor('song0000001'), 0, 'music starts over');
    assert.deepEqual((await a.lib.continueWatching()).map((x) => x.k), ['vid00000001']);
});

// ---- Fixes after the cross-implementation review (December 2026) --------------------------------

/** POSTs a device makes from now on, as "kind status" ("delta 507", "snapshot 200"). */
function logPosts(d, fetchImpl) {
    const log = [];
    d.engine.fetch = async (u, init = {}) => {
        const r = await fetchImpl(u, init);
        if ((init.method || 'GET') === 'POST') log.push(JSON.parse(init.body).kind + ' ' + r.status);
        return r;
    };
    return log;
}

test('a full space (507 space_full, SPEC 5) is compacted: a snapshot, then the push again', async () => {
    const w = world();
    const a = device(w, 'A');
    const b = device(w, 'B');
    await a.engine.start(URL_);
    const inv = parseCode(await a.engine.invite());
    await b.engine.join(inv.secret, inv.url);
    const { space } = await spaceOf(w, a);
    // A re-records the same 20 videos every round, so every delta holds them all again.
    const round = async (n) => {
        for (let i = 0; i < 20; i++) {
            await a.lib.recordProgress({ ...video('v' + String(i).padStart(10, '0')), position: 10 + n, heard: 1, newSession: n === 0 });
        }
        w.clock.t += 1000;
        return a.engine.syncNow();
    };
    for (let n = 0; n < 5; n++) assert.equal((await round(n)).ok, true);
    assert.equal((await b.engine.syncNow()).ok, true);
    // Nothing more fits.
    w.box.maxSpaceChars = w.box.spaceChars(space) + 100;
    const log = logPosts(a, w.box.fetch);
    const r = await round(5);
    assert.deepEqual(log, ['delta 507', 'snapshot 200', 'delta 200'], 'refused, compacted, sent');
    assert.equal(r.ok, true, JSON.stringify(r));
    assert.equal(r.snapshot, true);
    assert.equal(r.pushed, 20);
    assert.ok(space.snapshot, 'a snapshot replaced the deltas');
    assert.equal(space.deltas.length, 1, 'only the delta sent after it');
    const st = await a.engine.state();
    assert.equal(st.lastError, '');
    assert.equal(st.pending, 0);
    // No snapshot again at the next sync: its counters started again.
    log.length = 0;
    assert.equal((await round(6)).snapshot, false);
    assert.deepEqual(log, ['delta 200']);
    // B, which had read the deltas the snapshot replaced, keeps up.
    await settle(a, b);
    assert.deepEqual(await view(b), await view(a));
    assert.equal((await b.lib.watchRecord('v0000000000')).p, 16);
});

test('a full space: a refused snapshot is tried again 6 h later, not at every sync; none while newer batches wait unread', async () => {
    const w = world();
    const a = device(w, 'A');
    await a.engine.start(URL_);
    // A post box whose space is full until a snapshot is accepted.
    let full = true;
    let refuseSnapshots = true;
    const box = async (u, init = {}) => {
        if ((init.method || 'GET') === 'POST') {
            const kind = JSON.parse(init.body).kind;
            if ((kind === 'delta' && full) || (kind === 'snapshot' && refuseSnapshots)) {
                return new Response(JSON.stringify({ error: 'space_full' }), { status: 507 });
            }
            if (kind === 'snapshot') full = false;
        }
        return w.box.fetch(u, init);
    };
    const log = logPosts(a, box);
    await a.lib.setSubscribed({ id: ch('a'), name: 'a' }, true);
    assert.deepEqual(await a.engine.syncNow(), { ok: false, error: 'space_full' });
    assert.deepEqual(log, ['delta 507', 'snapshot 507']);
    let st = await a.engine.state();
    assert.equal(st.lastError, 'The sync space is full');
    assert.equal(st.pending, 1, 'still to be sent');
    // An hour later: the push is tried, the snapshot is not sealed again.
    w.clock.t += 3600 * 1000;
    log.length = 0;
    assert.equal((await a.engine.syncNow()).error, 'space_full');
    assert.deepEqual(log, ['delta 507']);
    // 6 h after the refusal: tried again; now it fits, and the push goes through.
    w.clock.t += 5 * 3600 * 1000;
    refuseSnapshots = false;
    log.length = 0;
    const r = await a.engine.syncNow();
    assert.equal(r.ok, true);
    assert.equal(r.snapshot, true);
    assert.deepEqual(log, ['delta 507', 'snapshot 200', 'delta 200']);
    st = await a.engine.state();
    assert.equal(st.pending, 0);
    assert.equal((await a.engine.getStatus()).compactFailedAt, 0);

    // While batches from a newer version wait unread (SPEC 4) no snapshot is sent, full or not.
    full = true;
    await a.engine.saveSync({ skippedFrom: 1, skippedBy: 1 });
    await a.lib.setSubscribed({ id: ch('b'), name: 'b' }, true);
    log.length = 0;
    assert.equal((await a.engine.syncNow()).error, 'space_full');
    assert.deepEqual(log, ['delta 507']);
});

test('a full post box: a compaction that leaves no room for the push is not repeated at every sync', async () => {
    const w = world();
    const a = device(w, 'A');
    await a.engine.start(URL_);
    // Every delta is refused (the whole post box is full); snapshots, which free as much as they
    // add, are stored.
    const box = async (u, init = {}) => {
        if ((init.method || 'GET') === 'POST' && JSON.parse(init.body).kind === 'delta') {
            return new Response(JSON.stringify({ error: 'space_full' }), { status: 507 });
        }
        return w.box.fetch(u, init);
    };
    const log = logPosts(a, box);
    await a.lib.setSubscribed({ id: ch('a'), name: 'a' }, true);
    assert.deepEqual(await a.engine.syncNow(), { ok: false, error: 'space_full' });
    assert.deepEqual(log, ['delta 507', 'snapshot 200', 'delta 507']);
    assert.equal((await a.engine.getStatus()).compactFailedAt, w.now());
    w.clock.t += 3600 * 1000;
    log.length = 0;
    assert.equal((await a.engine.syncNow()).error, 'space_full');
    assert.deepEqual(log, ['delta 507'], 'not sealed again an hour later');
    assert.equal((await a.engine.state()).pending, 1);
});

test('a stalled post box call ends as "no connection" after its timeout; the next sync asks again', async () => {
    const w = world();
    const a = device(w, 'A', { timeouts: { answerMs: 100, idleMs: 100 } });
    await a.engine.start(URL_);
    await a.lib.setSubscribed({ id: ch('a'), name: 'a' }, true);
    let hang = true;
    let calls = 0;
    a.engine.fetch = (u, init = {}) => {
        calls++;
        // Never answers (and does not even listen to the abort signal).
        return hang ? new Promise(() => {}) : w.box.fetch(u, init);
    };
    const started = Date.now();
    assert.deepEqual(await a.engine.syncNow(), { ok: false, error: 'network' });
    assert.ok(Date.now() - started < 5000);
    assert.equal(a.engine.running, null, 'the run is over');
    const st = await a.engine.state();
    assert.equal(st.lastError, 'No connection to the post box');
    assert.equal(st.pending, 1);
    hang = false;
    const r = await a.engine.syncNow();
    assert.equal(r.ok, true);
    assert.equal(r.pushed, 1);
    assert.ok(calls >= 2);
});

test('a change is made newer than a known clear, and a clear newer than every watch it knows, whatever the clocks (as on Android)', async () => {
    const w = world();
    const phone = device(w, 'Phone', { skew: 2 * 60 * 1000 });   // its clock 2 minutes ahead
    const pc = device(w, 'PC');
    await phone.engine.start(URL_);
    const inv = parseCode(await phone.engine.invite());
    await pc.engine.join(inv.secret, inv.url);
    await phone.lib.recordProgress({ ...video('old00000001'), position: 50, newSession: true });
    await settle(phone, pc);

    // The phone clears its history; the computer, whose clock is behind, then watches a video.
    w.clock.t += 1000;
    const clear = await phone.lib.clearHistory();
    await settle(phone, pc);
    w.clock.t += 1000;
    await pc.lib.recordProgress({ ...video('newOnPc0001'), position: 30, newSession: true });
    assert.ok((await pc.lib.watchRecord('newOnPc0001')).u > clear.u, 'u above the clear\'s');
    await settle(phone, pc);
    for (const d of [phone, pc]) assert.deepEqual((await d.lib.history()).map((r) => r.k), ['newOnPc0001'], d.name);

    // The phone watches a video (u ahead of the computer's clock); the computer clears its history.
    w.clock.t += 1000;
    await phone.lib.recordProgress({ ...video('onPhone0001'), position: 30, newSession: true });
    await settle(phone, pc);
    const ahead = (await pc.lib.watchRecord('onPhone0001')).u;
    assert.ok(ahead > w.now(), 'made by a clock ahead of the computer\'s');
    const pcClear = await pc.lib.clearHistory();
    assert.ok(pcClear.u > ahead, 'the clear is newer than every watch the computer knows');
    await settle(phone, pc);
    for (const d of [phone, pc]) assert.deepEqual((await d.lib.history()).map((r) => r.k), [], d.name);
});

/**
 * The phone watched A 60 days ago and B 40 days ago. The computer, not syncing yet, watched A and
 * X 50 days ago, cleared its history 30 days ago and watched C 10 days ago. Then `first` starts
 * syncing and `second` joins.
 */
async function clearedBeforeSyncing(order) {
    const w = world();
    const t0 = w.now();
    const phone = device(w, 'Phone');
    const pc = device(w, 'PC');
    const at = async (daysAgo, fn) => {
        w.clock.t = t0 - daysAgo * DAY;
        await fn();
    };
    await at(60, () => phone.lib.recordProgress({ ...video('vidA0000000'), position: 30, newSession: true }));
    await at(50, () => pc.lib.recordProgress({ ...video('vidA0000000'), position: 40, newSession: true }));
    await at(50, () => pc.lib.recordProgress({ ...video('vidX0000000'), position: 40, newSession: true }));
    await at(40, () => phone.lib.recordProgress({ ...video('vidB0000000'), position: 30, newSession: true }));
    await at(30, () => pc.lib.clearHistory());
    await at(10, () => pc.lib.recordProgress({ ...video('vidC0000000'), position: 30, newSession: true }));
    w.clock.t = t0;
    const [first, second] = order === 'phone first' ? [phone, pc] : [pc, phone];
    await first.engine.start(URL_);
    const inv = parseCode(await first.engine.invite());
    await second.engine.join(inv.secret, inv.url);
    await settle(phone, pc);
    return { phone, pc };
}

for (const order of ['phone first', 'computer first']) {
    test('a browser that cleared its history before syncing does not clear the other device\'s older history (SPEC 4; ' + order + ')', async () => {
        const { phone, pc } = await clearedBeforeSyncing(order);
        for (const d of [phone, pc]) {
            assert.deepEqual((await d.lib.history()).map((r) => r.k), ['vidC0000000', 'vidB0000000', 'vidA0000000'], d.name);
        }
        assert.equal(await phone.store.get('clear|watch'), null, 'the computer\'s old clear was not sent');
        assert.equal(await pc.store.get('clear|watch'), null, 'and is forgotten on the computer');
        assert.equal(await phone.store.get('watch|vidX0000000'), null, 'nor the tombstones it made');
        assert.equal(await pc.store.get('watch|vidX0000000'), null);
        assert.equal((await pc.lib.watchRecord('vidA0000000')).p, 30, 'the phone\'s A, which the clear on the computer never covered');
    });
}

test('a clear made while syncing still clears everywhere, and is sent again when the space is made again (404 no_space)', async () => {
    const w = world();
    const a = device(w, 'A');
    const b = device(w, 'B');
    await a.engine.start(URL_);
    const inv = parseCode(await a.engine.invite());
    await b.engine.join(inv.secret, inv.url);
    await b.lib.recordProgress({ ...video('old00000001'), position: 50, newSession: true });
    await settle(a, b);
    w.clock.t += 1000;
    const clear = await a.lib.clearHistory();
    w.clock.t += 1000;
    await a.lib.recordProgress({ ...video('new00000001'), position: 50, newSession: true });
    await settle(a, b);
    for (const d of [a, b]) assert.deepEqual((await d.lib.history()).map((r) => r.k), ['new00000001'], d.name);
    // The post box loses the space; A makes it again and sends everything, its clear included.
    w.box.deleteSpace((await spaceOf(w, a)).keys.spaceId);
    assert.equal((await a.engine.syncNow()).ok, true);
    const c = device(w, 'C');
    await c.engine.join(inv.secret, inv.url);
    assert.deepEqual((await c.store.get('clear|watch')).rec, clear, 'the clear as it was made');
    assert.deepEqual((await c.lib.history()).map((r) => r.k), ['new00000001']);
});

test('a waiting local change that an incoming version replaces (or equals) is not sent again (as on Android); a combined watch still is', async () => {
    const w = world();
    const a = device(w, 'A');
    const other = 'AND' + 'x'.repeat(19);
    // Replaced by a newer version from another device.
    await a.lib.setSubscribed({ id: ch('s'), name: 'Local' }, true);
    assert.ok((await a.store.get('sub|' + ch('s'))).dirty > 0);
    assert.equal((await a.engine.applyRecords([{ t: 'sub', k: ch('s'), u: w.now() + 5000, d: other, x: false, name: 'Remote', at: 1 }])).changed, 1);
    let e = await a.store.get('sub|' + ch('s'));
    assert.equal(e.rec.name, 'Remote');
    assert.equal(e.dirty, 0, 'the post box has it');
    // The same version arriving: nothing changes, nothing to send.
    await a.lib.setSubscribed({ id: ch('t'), name: 'Mine' }, true);
    e = await a.store.get('sub|' + ch('t'));
    assert.equal((await a.engine.applyRecords([structuredClone(e.rec)])).changed, 0);
    assert.equal((await a.store.get('sub|' + ch('t'))).dirty, 0);
    // An older version loses: the local change is still to be sent.
    await a.lib.setSubscribed({ id: ch('u'), name: 'Newer here' }, true);
    await a.engine.applyRecords([{ t: 'sub', k: ch('u'), u: 1, d: other, x: false, name: 'Old', at: 1 }]);
    assert.ok((await a.store.get('sub|' + ch('u'))).dirty > 0);
    // A newer watching from another device, combined with this browser's own seconds: sent.
    await a.lib.recordProgress({ ...video('vid00000001'), position: 30, newSession: true, heard: 30 });
    await a.engine.applyRecords([{
        t: 'watch', k: 'vid00000001', u: w.now() + 5000, d: other, x: false, p: 100, n: 600, f: 0.2, f0: 1,
        l: w.now() + 5000, m: false, plays: { [other]: 1 }, heard: { [other]: 100 }, ti: 'T', ci: '', cn: ''
    }]);
    e = await a.store.get('watch|vid00000001');
    assert.equal(e.rec.p, 100);
    assert.equal(e.rec.heard[a.dev.id], 30, 'this browser\'s seconds kept');
    assert.ok(e.dirty > 0, 'the combined version is still to be sent');
    // A clear from another device covering a waiting watch: every device makes the same tombstone.
    await a.engine.applyRecords([{ t: 'clear', k: 'watch', u: w.now() + 60000, d: other, x: false }]);
    e = await a.store.get('watch|vid00000001');
    assert.equal(e.rec.x, true);
    assert.equal(e.dirty, 0);
    assert.equal((await a.store.listDirty()).map((x) => x.id).join(), 'sub|' + ch('u'));
});

test('joining: records the space already has in a newer version are not sent back', async () => {
    const w = world();
    const a = device(w, 'A');
    const b = device(w, 'B');
    // B subscribed long ago; A renamed the same channel's entry later and syncs.
    await b.lib.setSubscribed({ id: ch('s'), name: 'Old name' }, true);
    w.clock.t += DAY;
    await a.lib.setSubscribed({ id: ch('s'), name: 'New name' }, true);
    await a.engine.start(URL_);
    const inv = parseCode(await a.engine.invite());
    w.clock.t += DAY;
    await b.engine.join(inv.secret, inv.url);
    const { space } = await spaceOf(w, a);
    assert.equal(space.deltas.filter((x) => x.device === b.dev.id).length, 0, 'B sent nothing: it had nothing the space lacks');
    assert.equal((await b.engine.state()).pending, 0);
    assert.equal((await b.lib.subscriptions())[0].name, 'New name');
});

// ---- The newest SPEC decisions (commit a08159b, December 2026) ----------------------------------

/** Every record `d` sent in the deltas the post box still holds, oldest first. */
async function sentBy(w, d) {
    const { keys, space } = await spaceOf(w, d);
    const out = [];
    for (const b of space.deltas.filter((x) => x.device === d.dev.id)) {
        out.push(...(await openBatch(keys, d.dev.id, 'delta', b.blob)).records);
    }
    return out;
}

/** What `d` holds for `(t, k)`: its record, or null. */
const held = async (d, t, k) => {
    const e = await d.store.get(t + '|' + k);
    return e ? e.rec : null;
};

/**
 * A computer that used StreamShield before syncing: it removed things the phone still has
 * (unsubscribed, removed a watch, unliked, took back a dislike, deleted a playlist, cleared its
 * history 20 days ago) and has a library of its own (a subscription, a video watched after its
 * clear, one watched before the phone's clear).
 */
async function computerWithRemovals(w, pc, t0) {
    const at = async (daysAgo, fn) => {
        w.clock.t = t0 - daysAgo * DAY;
        await fn();
    };
    await at(60, () => pc.lib.setSubscribed({ id: ch('x'), name: 'X' }, true));
    await at(60, () => pc.lib.recordProgress({ ...video('vidV1000000'), position: 40, newSession: true }));
    await at(60, () => pc.lib.setInList(LIKED, video('vidL1000000'), true));
    await at(60, () => pc.lib.setDisliked('vidD1000000', true));
    await at(50, () => pc.lib.setSubscribed({ id: ch('x') }, false));
    await at(50, () => pc.lib.removeFromHistory('vidV1000000'));
    await at(50, () => pc.lib.setInList(LIKED, video('vidL1000000'), false));
    await at(50, () => pc.lib.setDisliked('vidD1000000', false));
    await at(50, () => pc.store.putMany([{ id: 'pl|PLgone000000000000000', t: 'pl', k: 'PLgone000000000000000', dirty: 1,
        rec: { t: 'pl', k: 'PLgone000000000000000', u: w.now(), d: pc.dev.id, x: true } }]));
    await at(20, () => pc.lib.clearHistory());
    await at(15, () => pc.lib.setSubscribed({ id: ch('y'), name: 'Y' }, true));
    await at(10, () => pc.lib.recordProgress({ ...video('vidC1000000'), position: 30, newSession: true }));
    await at(5, () => pc.lib.recordProgress({ ...video('vidO1000000'), position: 30, newSession: true }));
}

for (const how of ['joins', 'starts']) {
    test('joining only adds (SPEC 4): a computer that ' + how + ' forgets its own removals and never sends them', async () => {
        const w = world();
        const t0 = w.now();
        const phone = device(w, 'Phone');
        const pc = device(w, 'PC');
        await computerWithRemovals(w, pc, t0);
        // The phone has, 40 days ago, what the computer removed before it synced.
        w.clock.t = t0 - 40 * DAY;
        await phone.lib.setSubscribed({ id: ch('x'), name: 'X' }, true);
        await phone.lib.recordProgress({ ...video('vidV1000000'), position: 70, newSession: true });
        await phone.lib.setInList(LIKED, video('vidL1000000'), true);
        await phone.lib.setDisliked('vidD1000000', true);
        w.clock.t = t0;
        if (how === 'joins') {
            await phone.engine.start(URL_);
            await pc.engine.join(parseCode(await phone.engine.invite()).secret, URL_);
        } else {
            await pc.engine.start(URL_);
            await phone.engine.join(parseCode(await pc.engine.invite()).secret, URL_);
        }
        await settle(phone, pc);

        const sent = await sentBy(w, pc);
        assert.deepEqual(sent.filter((r) => r.x === true || r.t === 'clear'), [], 'no removal from before was sent');
        // Its own library went, each record at its own time, made by the computer.
        const y = sent.find((r) => r.t === 'sub' && r.k === ch('y'));
        assert.equal(y.u, y.at);
        assert.equal(y.d, pc.dev.id);
        const c = sent.find((r) => r.t === 'watch' && r.k === 'vidC1000000');
        assert.equal(c.u, c.l);
        for (const d of [phone, pc]) {
            assert.equal(await d.lib.isSubscribed(ch('x')), true, d.name + ': X still subscribed');
            assert.equal(await d.lib.isSubscribed(ch('y')), true, d.name + ': the computer\'s Y added');
            assert.deepEqual((await d.lib.history()).map((r) => r.k), ['vidO1000000', 'vidC1000000', 'vidV1000000'], d.name);
            assert.equal(await d.lib.likeState('vidL1000000'), 'like', d.name);
            assert.equal(await d.lib.isDisliked('vidD1000000'), true, d.name);
            assert.equal(await held(d, 'clear', 'watch'), null, d.name + ': no clear anywhere');
        }
        assert.equal(await held(pc, 'pl', 'PLgone000000000000000'), null, 'its deleted playlist forgotten');
        assert.equal((await pc.engine.state()).pending, 0);
    });
}

test('joining only adds, but the space\'s clear applies to a joining computer\'s older history (SPEC 4)', async () => {
    const w = world();
    const t0 = w.now();
    const phone = device(w, 'Phone');
    const pc = device(w, 'PC');
    await computerWithRemovals(w, pc, t0);
    w.clock.t = t0 - 12 * DAY;
    await phone.lib.recordProgress({ ...video('vidP1000000'), position: 30, newSession: true });
    await phone.engine.start(URL_);
    // "Clear history" in the space, 8 days ago: between the computer's vidC (10 days) and vidO (5).
    w.clock.t = t0 - 8 * DAY;
    const clear = await phone.lib.clearHistory();
    await phone.engine.syncNow();
    w.clock.t = t0;
    await pc.engine.join(parseCode(await phone.engine.invite()).secret, URL_);
    await settle(phone, pc);
    for (const d of [phone, pc]) {
        assert.deepEqual((await d.lib.history()).map((r) => r.k), ['vidO1000000'], d.name + ': older history stays out');
        assert.deepEqual(await held(d, 'clear', 'watch'), clear, d.name + ': the space\'s own clear');
    }
    const sent = await sentBy(w, pc);
    assert.equal(sent.some((r) => r.k === 'vidC1000000'), false, 'the covered watch was marked before the pull and not sent');
    assert.equal(sent.some((r) => r.x === true || r.t === 'clear'), false);
});

/**
 * The browser closes (or the extension's background is stopped) right after `d` saved a sync
 * secret: nothing after that save runs. The engine is then made anew, as at the next start.
 */
function stopAfterSecretSaved(d) {
    const real = d.settings.set.bind(d.settings);
    let stopped = false;
    d.settings.set = async (obj) => {
        await real(obj);
        if (!stopped && obj.sync && obj.sync.s) {
            stopped = true;
            throw new Error('the background stopped');
        }
    };
}

for (const how of ['joins', 'starts']) {
    test('joining only adds, also when the background stops right after the secret is saved (a computer that ' + how + ')', async () => {
        // Review, December 2026: the secret was saved before the removals were forgotten, so
        // stopping in between left a syncing browser whose next run sent them.
        const w = world();
        const t0 = w.now();
        const phone = device(w, 'Phone');
        const pc = device(w, 'PC');
        await computerWithRemovals(w, pc, t0);
        w.clock.t = t0 - 40 * DAY;
        await phone.lib.setSubscribed({ id: ch('x'), name: 'X' }, true);
        await phone.lib.recordProgress({ ...video('vidV1000000'), position: 70, newSession: true });
        w.clock.t = t0;
        stopAfterSecretSaved(pc);
        if (how === 'joins') {
            await phone.engine.start(URL_);
            await assert.rejects(pc.engine.join(parseCode(await phone.engine.invite()).secret, URL_), /stopped/);
        } else {
            await assert.rejects(pc.engine.start(URL_), /stopped/);
        }
        pc.engine = engineFor(w, pc);
        assert.equal((await pc.engine.state()).syncing, true, 'the secret was saved');
        if (how === 'starts') await phone.engine.join(parseCode(await pc.engine.invite()).secret, URL_);
        await settle(phone, pc);

        const sent = await sentBy(w, pc);
        assert.deepEqual(sent.filter((r) => r.x === true || r.t === 'clear'), [], 'no removal from before was sent');
        const y = sent.find((r) => r.t === 'sub' && r.k === ch('y'));
        assert.ok(y, 'its own library was sent');
        assert.equal(y.u, y.at, 'at its own time');
        for (const d of [phone, pc]) {
            assert.equal(await d.lib.isSubscribed(ch('x')), true, d.name + ': X still subscribed');
            assert.equal(await d.lib.isSubscribed(ch('y')), true, d.name + ': the computer\'s Y added');
            assert.deepEqual((await d.lib.history()).map((r) => r.k), ['vidO1000000', 'vidC1000000', 'vidV1000000'], d.name);
            assert.equal(await held(d, 'clear', 'watch'), null, d.name + ': no clear anywhere');
        }
        assert.equal((await pc.engine.state()).pending, 0);
    });
}

test('a space made again (404 no_space): stopped right after the post box made it, the next sync still sends the whole library', async () => {
    // Review, December 2026: the space was made before the library was marked, so stopping in
    // between left a space that existed, a cursor at or below `last` and nothing to send.
    const w = world();
    const a = device(w, 'A');
    const b = device(w, 'B');
    await a.lib.setSubscribed({ id: ch('a'), name: 'a' }, true);
    await a.engine.start(URL_);
    const inv = parseCode(await a.engine.invite());
    await b.engine.join(inv.secret, inv.url);
    await settle(a, b);
    const { keys } = await spaceOf(w, a);
    w.box.deleteSpace(keys.spaceId);

    // The post box makes the space again; the background stops before its answer is read.
    a.engine.fetch = async (u, init = {}) => {
        const res = await w.box.fetch(u, init);
        if ((init.method || 'GET') === 'PUT') throw new Error('the background stopped');
        return res;
    };
    assert.equal((await a.engine.syncNow()).ok, false);
    assert.ok(w.box.space(keys.spaceId), 'the space exists again');
    a.engine = engineFor(w, a);
    assert.equal((await a.engine.syncNow()).ok, true);
    assert.equal((await a.engine.state()).pending, 0);
    assert.ok((await sentBy(w, a)).some((r) => r.t === 'sub' && r.k === ch('a')), 'its library is in the space again');
    const c = device(w, 'C');
    await c.engine.join(inv.secret, inv.url);
    await settle(a, b, c);
    assert.equal(await c.lib.isSubscribed(ch('a')), true, 'a new device gets it');
    assert.deepEqual(await view(c), await view(a));
});

test('snapshot parts carry the device names the sender knows; a device keeps them for its list (SPEC 2)', async () => {
    const w = world();
    const a = device(w, 'Chrome on Windows');
    const b = device(w, 'Pixel 9 Pro');
    const c = device(w, 'Firefox on Linux');
    await a.engine.start(URL_);
    const inv = parseCode(await a.engine.invite());
    await b.lib.setSubscribed({ id: ch('b'), name: 'b' }, true);
    await b.engine.join(inv.secret, inv.url);
    await c.lib.setSubscribed({ id: ch('c'), name: 'c' }, true);
    await c.engine.join(inv.secret, inv.url);
    await a.engine.syncNow();
    // A's snapshot replaces the deltas that carried B's and C's names.
    assert.equal(await a.engine.maybeSnapshot(true), true);
    const { keys, space } = await spaceOf(w, a);
    assert.equal(space.deltas.length, 0);
    const part = await openBatch(keys, a.dev.id, 'snapshot', space.snapshot.parts[0].blob);
    assert.deepEqual(part.names, { [a.dev.id]: 'Chrome on Windows', [b.dev.id]: 'Pixel 9 Pro', [c.dev.id]: 'Firefox on Linux' });

    // A new device learns every name from the snapshot alone.
    const d = device(w, 'Edge on Mac');
    await d.engine.join(inv.secret, inv.url);
    const names = Object.fromEntries((await d.engine.devices()).map((x) => [x.device, x.name]));
    assert.equal(names[a.dev.id], 'Chrome on Windows');
    assert.equal(names[b.dev.id], 'Pixel 9 Pro');
    assert.equal(names[c.dev.id], 'Firefox on Linux');
    assert.equal(names[d.dev.id], 'Edge on Mac', 'its own name is its own');

    // A snapshot that names this device otherwise, or holds names that are not names, changes
    // nothing of that; a part's own `name` is first-hand and wins over another's `names`.
    const odd = await sealBatch(keys, b.dev.id, 'snapshot', {
        v: 1, device: b.dev.id, name: 'Pixel 10', at: w.now(), records: [],
        names: { [d.dev.id]: 'Not me', [b.dev.id]: 'Old phone name', [c.dev.id]: 7, 'bad id!': 'x', [a.dev.id]: 'Chrome at work' }
    });
    space.snapshot = { group: 'g-odd', base: w.box.nextId++, parts: [{ part: 0, device: b.dev.id, blob: odd }] };
    await d.engine.syncNow();
    const kept = (await d.engine.getSync()).names;
    assert.equal(kept[b.dev.id], 'Pixel 10');
    assert.equal(kept[a.dev.id], 'Chrome at work');
    assert.equal(kept[c.dev.id], 'Firefox on Linux', 'a name that is not text is not kept');
    assert.equal(d.dev.id in kept, false);
    assert.equal('bad id!' in kept, false);
});

test('a post box that forgot batches (last below the cursor, SPEC 7): read from 0, everything sent again, once per sync', async () => {
    const w = world();
    const a = device(w, 'A');
    const b = device(w, 'B');
    await a.lib.setSubscribed({ id: ch('a'), name: 'a' }, true);
    await a.lib.recordProgress({ ...video('vidA0000001'), position: 50, newSession: true });
    await a.engine.start(URL_);
    const inv = parseCode(await a.engine.invite());
    await b.lib.recordProgress({ ...video('vidB0000001'), position: 50, newSession: true });
    await b.engine.join(inv.secret, inv.url);
    await settle(a, b);
    // Removals made in the space: sent again too (they belong to it).
    w.clock.t += 1000;
    await a.lib.setSubscribed({ id: ch('a') }, false);
    const clear = await b.lib.clearHistory();
    w.clock.t += 1000;
    await b.lib.recordProgress({ ...video('vidB0000002'), position: 50, newSession: true });
    await settle(a, b);
    const cursorA = (await a.engine.getSync()).cursor;
    const before = await view(a);

    // Restored from a copy made before any batch: ids start again from 1.
    w.box.forget();
    const log = logRequests(w, a);
    const r = await a.engine.syncNow();
    assert.equal(r.ok, true);
    const gets = log.filter((x) => x.startsWith('GET') && x.endsWith('/batches'));
    assert.ok(gets.length >= 2, 'asked again from 0: ' + gets.join(', '));
    assert.ok((await a.engine.getSync()).cursor < cursorA);
    assert.equal((await a.engine.state()).pending, 0);
    const resent = await sentBy(w, a);
    assert.equal(resent.length, (await a.store.listAll()).length, 'the whole library');
    assert.ok(resent.some((r2) => r2.t === 'sub' && r2.x === true), 'its removal');
    assert.deepEqual(resent.find((r2) => r2.t === 'clear'), clear, 'the clear as it was made');
    assert.deepEqual(await view(a), before, 'nothing changed here');

    // B finds the same and sends its own; a new device gets everything.
    assert.equal((await b.engine.syncNow()).ok, true);
    const c = device(w, 'C');
    await c.engine.join(inv.secret, inv.url);
    await settle(a, b, c);
    assert.deepEqual(await view(c), await view(a));
    assert.deepEqual((await c.lib.history()).map((x) => x.k), ['vidB0000002']);
    assert.equal(await c.lib.isSubscribed(ch('a')), false);

    // A post box that keeps answering a lower `last`: once per sync, not in a loop.
    const real = w.box.fetch;
    let gets2 = 0;
    a.engine.fetch = async (u, init = {}) => {
        const res = await real(u, init);
        if ((init.method || 'GET') !== 'GET' || !new URL(u).pathname.endsWith('/batches')) return res;
        gets2++;
        const body = await res.json();
        return new Response(JSON.stringify({ ...body, last: 0 }), { status: 200 });
    };
    assert.equal((await a.engine.syncNow()).ok, true);
    assert.ok(gets2 <= 3, 'asked ' + gets2 + ' times');
    // A post box from before `last` (none in the answer) is never taken for one that forgot.
    a.engine.fetch = real;
    w.box.sendsLast = false;
    const log2 = logRequests(w, a);
    assert.equal((await a.engine.syncNow()).ok, true);
    assert.equal(log2.filter((x) => x.startsWith('POST')).length, 0, 'nothing sent again');
});

test('SPEC 3: a change to a watch or search is newer than its type\'s clear; a new clear is newer than every record of its type, tombstones included', async () => {
    const w = world();
    const pc = device(w, 'PC');
    const other = 'PHN' + 'x'.repeat(19);
    const ahead = w.now() + 10 * 60 * 1000;   // a device whose clock is 10 minutes ahead
    await pc.engine.applyRecords([
        { t: 'clear', k: 'search', u: ahead, d: other, x: false },
        { t: 'clear', k: 'watch', u: ahead, d: other, x: false }
    ]);
    const search = await pc.lib.change('search', 'piano', () => ({ at: w.now() }));
    assert.ok(search.u > ahead, 'a search used here stays after the other device\'s clear');
    const watch = await pc.lib.recordProgress({ ...video('vidW0000001'), position: 30, newSession: true });
    assert.ok(watch.u > ahead);
    const removed = await pc.lib.removeFromHistory('vidW0000001');
    assert.equal(removed.x, true);
    assert.ok(removed.u > ahead, 'a removal too');
    assert.equal((await pc.lib.history()).length, 0);
    // A tombstone from a device whose clock is far ahead: the new clear is newer still.
    const far = w.now() + 3600 * 1000;
    await pc.engine.applyRecords([{ t: 'watch', k: 'vidF0000001', u: far, d: other, x: true }]);
    const clear = await pc.lib.clearHistory();
    assert.ok(clear.u > far, 'newer than every watch held, tombstones included');
    assert.ok(clear.u > removed.u);
});

test('a subscription made on another device, pressed off here, is sent and reaches it (the owner\'s Firefox test)', async () => {
    const w = world();
    const phone = device(w, 'Phone', { skew: 5 * 60 * 1000 });   // the phone's clock 5 minutes ahead
    const pc = device(w, 'Firefox on Windows');
    await phone.engine.start(URL_);
    await pc.engine.join(parseCode(await phone.engine.invite()).secret, URL_);
    // The phone's record differs from one made here: another device, its own name and time, a
    // field this version does not know.
    const blender = 'UCSMOQeBJ2RAnuFungnQOxLg';
    const ahead = phone.now();
    await phone.store.putMany([{ id: 'sub|' + blender, t: 'sub', k: blender, dirty: 1,
        rec: { t: 'sub', k: blender, u: ahead, d: phone.dev.id, x: false, name: 'Blender Studio', at: ahead - 999, zz: { a: 1 } } }]);
    await settle(phone, pc);
    assert.equal(await pc.lib.isSubscribed(blender), true, 'the button shows "Subscribed"');

    // The press (background.js: toggleSub -> Library.toggleSubscribed).
    assert.equal(await pc.lib.toggleSubscribed({ id: blender, name: 'Blender' }), false);
    const e = await pc.store.get('sub|' + blender);
    assert.equal(e.rec.x, true);
    assert.ok(e.rec.u > ahead, 'newer than the phone\'s version, whose clock is ahead');
    assert.ok(e.dirty > 0, 'waiting to be sent');
    assert.equal((await pc.engine.syncNow()).pushed, 1);
    const sent = (await sentBy(w, pc)).filter((r) => r.t === 'sub');
    assert.deepEqual(sent.map((r) => [r.k, r.x]), [[blender, true]]);
    await phone.engine.syncNow();
    assert.equal(await phone.lib.isSubscribed(blender), false, 'unsubscribed on the phone');

    // Pressed again: subscribed again everywhere.
    w.clock.t += 1000;
    assert.equal(await pc.lib.toggleSubscribed({ id: blender, name: 'Blender' }), true);
    await settle(pc, phone);
    assert.equal(await phone.lib.isSubscribed(blender), true);
});

// ---- Cross-implementation check, December 2026: where the extension disagreed with Android ------

test('rejoining the same space: its own removals made there win again over older versions from others, also after a failed first sync (as on Android)', async () => {
    const w = world();
    const phone = device(w, 'Phone');
    const pc = device(w, 'PC');
    await phone.lib.setSubscribed({ id: ch('x'), name: 'X' }, true);
    await phone.lib.setInList(WATCH_LATER, video('vidW0000001'), true);
    await phone.engine.start(URL_);
    const inv = parseCode(await phone.engine.invite());
    await pc.engine.join(inv.secret, inv.url);
    await settle(phone, pc);
    assert.equal((await pc.engine.getSync()).readOwn, false, 'read to the end once: its own batches are skipped again');
    // Removed on the computer while it synced with this space.
    w.clock.t += 60_000;
    await pc.lib.setSubscribed({ id: ch('x') }, false);
    await pc.lib.setInList(WATCH_LATER, video('vidW0000001'), false);
    await settle(pc, phone);
    assert.equal(await phone.lib.isSubscribed(ch('x')), false);

    // Stopped, then joined again with the same device id; the first sync after the join check
    // finds no connection.
    w.clock.t += 60_000;
    await pc.engine.stop();
    const real = w.box.fetch;
    let calls = 0;
    pc.engine.fetch = async (u, init = {}) => {
        if (++calls > 1) throw new TypeError('Failed to fetch');
        return real(u, init);
    };
    assert.equal((await pc.engine.join(inv.secret, inv.url)).firstSync, false);
    assert.equal((await pc.engine.getSync()).readOwn, true, 'kept for the next sync');
    pc.engine.fetch = real;
    assert.equal((await pc.engine.syncNow()).ok, true);
    assert.equal((await pc.engine.getSync()).readOwn, false);
    await settle(pc, phone);
    for (const d of [phone, pc]) {
        assert.equal(await d.lib.isSubscribed(ch('x')), false, d.name + ': X stays unsubscribed');
        assert.equal(await d.lib.inList(WATCH_LATER, 'vidW0000001'), false, d.name + ': stays out of Watch later');
    }
    assert.equal((await pc.engine.state()).pending, 0);

    // Its snapshot does not bring them back to a device that starts from it.
    assert.equal(await pc.engine.maybeSnapshot(true), true);
    const { space } = await spaceOf(w, pc);
    assert.equal(space.deltas.length, 0, 'the deltas, its removals among them, are gone');
    const c = device(w, 'C');
    await c.engine.join(inv.secret, inv.url);
    await settle(phone, pc, c);
    assert.equal(await c.lib.isSubscribed(ch('x')), false);
    assert.deepEqual(await view(c), await view(phone));
});

test('a post box restored to a copy taken between this browser\'s pull and its push: the push is sent again (SPEC 7, highest own id, as on Android)', async () => {
    const w = world();
    const a = device(w, 'A');
    const b = device(w, 'B');
    await a.engine.start(URL_);
    const inv = parseCode(await a.engine.invite());
    await b.lib.setSubscribed({ id: ch('b'), name: 'b' }, true);
    await b.engine.join(inv.secret, inv.url);
    await settle(a, b);
    // Between two syncs the highest id of its own uploads is above its cursor; a normal next
    // sync is not taken for a post box that forgot.
    w.clock.t += 60_000;
    await a.lib.setSubscribed({ id: ch('q'), name: 'Q' }, true);
    await a.engine.syncNow();
    let sync = await a.engine.getSync();
    assert.ok(sync.highestOwnId > sync.cursor);
    const quiet = logRequests(w, a);
    assert.equal((await a.engine.syncNow()).ok, true);
    assert.equal(quiet.filter((x) => x.startsWith('POST')).length, 0, 'nothing sent again');
    assert.equal((await a.engine.getSync()).cursor, sync.highestOwnId, 'the next pull passed its push');

    w.clock.t += 60_000;
    const firstNew = w.box.nextId;
    await a.lib.setSubscribed({ id: ch('y'), name: 'Y' }, true);
    a.engine.fetch = w.box.fetch;
    await a.engine.syncNow();   // the pull finds nothing new; the push is stored as firstNew
    sync = await a.engine.getSync();
    assert.ok(sync.cursor < firstNew, 'the cursor stays below its own push until the next pull');
    assert.equal(sync.highestOwnId, firstNew);

    // Restored to a copy from just before that push: `last` is not below the cursor, only below
    // the id of its push, whose records are marked as sent.
    w.box.forget({ keepBelow: firstNew });
    a.engine.fetch = w.box.fetch;
    sync = await a.engine.getSync();
    assert.ok(w.box.nextId - 1 >= sync.cursor, 'last is not below the cursor');
    assert.equal((await a.engine.state()).pending, 0);
    const log = logRequests(w, a);
    assert.equal((await a.engine.syncNow()).ok, true);
    assert.ok(log.filter((x) => x.startsWith('GET') && x.endsWith('/batches')).length >= 2, 'read again from 0');
    assert.ok((await sentBy(w, a)).some((r) => r.t === 'sub' && r.k === ch('y')), 'Y is in the space again');
    await settle(a, b);
    assert.equal(await b.lib.isSubscribed(ch('y')), true, 'and reaches the other device');
    assert.deepEqual(await view(b), await view(a));
    assert.equal((await a.engine.state()).pending, 0);

    // Snapshot parts count as its uploads too; the next restore below them starts again.
    assert.equal(await a.engine.maybeSnapshot(true), true);
    sync = await a.engine.getSync();
    assert.equal(sync.highestOwnId, w.box.nextId - 1, 'the snapshot part\'s id');
    w.box.forget({ keepBelow: sync.highestOwnId });
    const log2 = logRequests(w, a);
    assert.equal((await a.engine.syncNow()).ok, true);
    assert.ok(log2.filter((x) => x.startsWith('POST')).length > 0, 'its library sent again');
    await settle(a, b);
    assert.deepEqual(await view(b), await view(a));
});

test('rejoining after a change made while not syncing (a renamed channel): the change wins everywhere, one version never has two contents (as Android\'s joinU)', async () => {
    const w = world();
    const pc = device(w, 'PC');
    const phone = device(w, 'Phone');
    await phone.lib.setSubscribed({ id: ch('p'), name: 'Phone\'s channel' }, true);
    await phone.engine.start(URL_);
    const inv = parseCode(await phone.engine.invite());
    await pc.engine.join(inv.secret, inv.url);
    w.clock.t += 1000;
    await pc.lib.setSubscribed({ id: ch('x'), name: 'Old name' }, true);
    await pc.lib.setSubscribed({ id: ch('z'), name: 'Unchanged' }, true);
    await settle(pc, phone);
    const zBefore = await held(phone, 'sub', ch('z'));
    await pc.engine.stop();

    // An hour later, not syncing: the channel's name changes here (its `at` stays).
    w.clock.t += 3600 * 1000;
    await pc.lib.setSubscribed({ id: ch('x'), name: 'New name' }, true);
    const renamed = await held(pc, 'sub', ch('x'));
    assert.ok(renamed.u > renamed.at);
    w.clock.t += 1000;
    await pc.engine.join(inv.secret, inv.url);
    await settle(pc, phone);
    for (const d of [phone, pc]) {
        const x = await held(d, 'sub', ch('x'));
        assert.equal(x.name, 'New name', d.name);
        assert.equal(x.u, renamed.u, d.name + ': the version made with the change');
        assert.equal(x.d, pc.dev.id);
        assert.deepEqual(await held(d, 'sub', ch('z')), zBefore, d.name + ': an unchanged one keeps the version the space has');
    }
    // A record another device made still goes at its own time, made by this browser (SPEC 4),
    // and loses to the space's own version of it.
    const p = (await sentBy(w, pc)).find((r) => r.t === 'sub' && r.k === ch('p'));
    assert.ok(!p || (p.u === p.at && p.d === pc.dev.id));
    assert.deepEqual(await view(pc), await view(phone));
    assert.equal((await pc.engine.state()).pending, 0);
});

test('a build with no post box built in (the published one): no address until the person enters one; Start waits for it, joining takes the other device\'s', async () => {
    const w = world();
    const bare = (name) => {
        const store = new MemoryStore();
        const settings = new MemorySettings();
        const dev = { id: randomId(), name };
        const lib = new Library({ store, deviceId: dev.id, now: w.now });
        // No defaultUrl: what background.js passes for a build without SYNC_URL ('').
        const engine = new SyncEngine({ store, settings, device: dev, fetch: w.box.fetch, now: w.now, defaultUrl: '' });
        return { store, settings, dev, lib, engine, name };
    };
    const a = bare('A');
    let st = await a.engine.state();
    assert.equal(st.url, '');
    assert.equal(st.defaultUrl, '');
    await assert.rejects(a.engine.start(), (e) => e.code === 'no_post_box' && /post box address/.test(e.message));
    assert.equal(await a.engine.getSync(), null);
    assert.equal(w.box.requests.length, 0);
    // Emptying the address with none built in leaves none (nothing to fall back to).
    assert.equal(await a.engine.setPostBoxUrl(''), '');
    assert.equal((await a.engine.state()).url, '');
    assert.equal(await a.engine.setPostBoxUrl(URL_ + '/'), URL_);
    st = await a.engine.state();
    assert.equal(st.url, URL_);
    assert.equal(st.defaultUrl, '');
    await a.lib.recordProgress({ ...video('vidN0000001'), position: 61, newSession: true, heard: 61 });
    assert.equal((await a.engine.start()).ok, true);
    assert.equal((await a.engine.getSync()).url, URL_);

    // Another browser with none built in and none entered joins from A's invite: the code
    // carries the address (SPEC 6), so it needs no setting for that.
    const b = bare('B');
    const code = parseCode(await a.engine.invite());
    assert.equal(code.url, URL_);
    assert.equal((await b.engine.join(code.secret, code.url, 'A')).ok, true);
    assert.equal((await b.engine.getSync()).url, URL_);
    assert.deepEqual(await view(b), await view(a));
});

test('an address the person entered is kept even when it is the build\'s own (it stays for a build with another or none)', async () => {
    const w = world();
    const settings = new MemorySettings();
    const dev = { id: randomId(), name: 'A' };
    const withDefault = new SyncEngine({ store: new MemoryStore(), settings, device: dev, fetch: w.box.fetch, now: w.now, defaultUrl: URL_ });
    assert.equal(await withDefault.setPostBoxUrl(URL_), URL_);
    const later = new SyncEngine({ store: new MemoryStore(), settings, device: dev, fetch: w.box.fetch, now: w.now, defaultUrl: '' });
    assert.equal((await later.state()).url, URL_);
    // Emptying it goes back to the build's own: none here.
    assert.equal(await later.setPostBoxUrl(''), '');
    assert.equal((await later.state()).url, '');
});

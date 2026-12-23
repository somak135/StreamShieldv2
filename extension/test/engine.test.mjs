// Engine scenarios against an in-memory post box: browsers that start, join (invite and
// rendezvous), change things and converge; snapshots; damaged and newer batches; going offline.

import test from 'node:test';
import assert from 'node:assert/strict';

import { fromBase64Url, randomId, toBase64Url } from '../src/lib/b64.js';
import {
    deriveSpaceKeys, joinCode, newJoinKeys, openJoinAnswer, parseCode, sealBatch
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

function device(w, name) {
    const store = new MemoryStore();
    const settings = new MemorySettings();
    const dev = { id: randomId(), name };
    const lib = new Library({ store, deviceId: dev.id, now: w.now });
    const engine = new SyncEngine({ store, settings, device: dev, fetch: w.box.fetch, now: w.now, defaultUrl: URL_ });
    return { store, settings, dev, lib, engine, name };
}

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
    assert.equal(await a.engine.answerJoinCode(parseCode(code)), true);
    await assert.rejects(a.engine.answerJoinCode(parseCode(code)), (e) => e.code === 'exists', 'a code is answered once');
    const got = await c.engine.postBox(URL_).getRendezvous(rid);
    assert.equal(await c.engine.postBox(URL_).getRendezvous(rid), null, 'a rendezvous answer is given once');
    const opened = await openJoinAnswer(keys.privateKey, rid, got);
    assert.equal(opened.from, 'Chrome on Windows');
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

test('a newer version\'s batch stays on the post box: no snapshot deletes it, an update reads it again', async () => {
    const w = world();
    const a = device(w, 'A');
    const b = device(w, 'B');
    await a.engine.start(URL_);
    const inv = parseCode(await a.engine.invite());
    await b.engine.join(inv.secret, inv.url);
    const keys = await deriveSpaceKeys(inv.secret);
    const space = w.box.space(keys.spaceId);
    const newerId = w.box.inject(keys.spaceId, 'future', await sealBatch(keys, 'future', 'delta',
        { v: 2, device: 'future', name: 'Phone', at: 1, records: [{ t: 'sub', k: 'UC' + 'f'.repeat(22), u: 1, d: 'future', x: false }] }));
    await b.lib.setSubscribed({ id: 'UC' + 'g'.repeat(22), name: 'good' }, true);
    await b.engine.syncNow();
    assert.equal((await b.engine.state()).newer, true);
    assert.ok((await b.engine.getSync()).cursor >= newerId, 'the cursor moved past it');

    // A week later both would take a snapshot; neither deletes the newer batch.
    w.clock.t += 8 * 24 * 3600 * 1000;
    for (const d of [b, a, b]) {
        const r = await d.engine.syncNow();
        assert.equal(r.ok, true);
        assert.equal(r.snapshot, false, d.name + ' made no snapshot');
    }
    assert.ok(space.deltas.some((x) => x.id === newerId), 'the newer batch is still on the post box');
    assert.equal(space.snapshot, null);

    // After an update the cursor goes back before it (this test's engine still reads v1 only,
    // so it is noted again and stays).
    assert.equal(await b.engine.afterUpdate(), true);
    assert.equal((await b.engine.getSync()).cursor, newerId - 1);
    assert.equal((await b.engine.state()).newer, false);
    assert.equal(await b.engine.afterUpdate(), false, 'only once');
    await b.engine.syncNow();
    assert.equal((await b.engine.state()).newer, true);
    assert.ok(space.deltas.some((x) => x.id === newerId));
    assert.equal(await b.lib.isSubscribed('UC' + 'g'.repeat(22)), true);

    // A browser that never met a newer batch still takes its snapshots.
    const w2 = world();
    const c = device(w2, 'C');
    await c.engine.start(URL_);
    w2.clock.t += 8 * 24 * 3600 * 1000;
    assert.equal((await c.engine.syncNow()).snapshot, true);
});

test('a snapshot from a newer version is noted and read again after an update', async () => {
    const w = world();
    const a = device(w, 'A');
    const b = device(w, 'B');
    await a.engine.start(URL_);
    const inv = parseCode(await a.engine.invite());
    const keys = await deriveSpaceKeys(inv.secret);
    const auth = { spaceId: keys.spaceId, authToken: keys.authToken, deviceId: 'future' };
    const blob = await sealBatch(keys, 'future', 'snapshot', { v: 2, device: 'future', name: 'Phone', at: 1, records: [] });
    await a.engine.postBox(URL_).postBatch(auth, { kind: 'snapshot', blob, group: 'g1', part: 0, parts: 1, base: 1 });
    await b.engine.join(inv.secret, inv.url);
    assert.equal((await b.engine.state()).newer, true);
    assert.equal((await b.engine.getSync()).rewindTo, 0);
    w.clock.t += 8 * 24 * 3600 * 1000;
    assert.equal((await b.engine.syncNow()).snapshot, false, 'the newer snapshot is not replaced');
    assert.equal(await b.engine.afterUpdate(), true);
    assert.equal((await b.engine.getSync()).cursor, 0, 'the snapshot is fetched again');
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

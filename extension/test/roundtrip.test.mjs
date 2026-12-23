// The storage round trip of sync/test-vectors.json (SPEC 2, 3 and 4): records applied to an empty
// library come back, for a snapshot, exactly as they came: unknown fields and unknown record
// types included, tombstones and the clear as they were, nothing added, nothing waiting to be
// sent, and the same again after a second apply. Here on the in-memory store; on IndexedDB in
// Chromium (the extension's real store) in roundtrip-idb.test.mjs.

import test from 'node:test';
import assert from 'node:assert/strict';

import { deriveSpaceKeys, openBatch } from '../src/lib/crypto.js';
import { SyncEngine } from '../src/lib/engine.js';
import { MemorySettings, MemoryStore } from '../src/lib/store.js';
import { runRoundTrip } from './roundtrip-case.mjs';
import { RT, byId, check } from './roundtrip-check.mjs';

test('round trip (test-vectors.json): in-memory store', async () => {
    const result = await runRoundTrip({ SyncEngine, deriveSpaceKeys, openBatch }, new MemoryStore(), new MemorySettings(), RT);
    check(result, 'memory');
});

function roundTripEngine() {
    const store = new MemoryStore();
    const engine = new SyncEngine({ store, settings: new MemorySettings(), device: { id: RT.deviceId, name: 'x' }, now: () => RT.now, fetch: () => Promise.reject(new Error('offline')) });
    return { store, engine };
}

test('round trip (test-vectors.json): joining another space re-sends the live records as they came, unknown type included; never its removals', async () => {
    // These records kept from a space this device left, then it joins another (SPEC 4, "Joining
    // only adds"): only a live record's u and d change (its own time, this device); tombstones
    // and clears are forgotten, not sent.
    const { store, engine } = roundTripEngine();
    await engine.applyRecords(structuredClone(RT.records));
    await engine.markForJoining();
    const dirty = byId((await store.listDirty()).map((e) => e.rec));
    const all = byId((await store.listAll()).map((e) => e.rec));
    for (const id of RT.expect.back) {
        const sent = byId(RT.records).get(id);
        if (sent.x === true || sent.t === 'clear') {
            assert.equal(all.has(id), false, id + ' forgotten');
            continue;
        }
        const { u, d, ...rest } = dirty.get(id);
        const { u: u0, d: d0, ...sentRest } = sent;
        assert.deepStrictEqual(rest, sentRest, id);
        assert.equal(d, RT.deviceId);
        assert.equal(u, (sent.t === 'watch' ? sent.l : sent.at) || u0, id + ' at its own time');
    }
    for (const id of Object.keys(RT.expect.notBack)) assert.equal(all.has(id), false, id + ' (a removal) forgotten');
    assert.equal(dirty.size, all.size, 'everything left is to be sent');
});

test('round trip (test-vectors.json): the space lost (no_space) or forgotten (last): every record re-sent exactly as it came', async () => {
    const { store, engine } = roundTripEngine();
    await engine.applyRecords(structuredClone(RT.records));
    const before = byId(await engine.snapshotRecords());
    await engine.markWholeLibrary();
    const dirty = byId((await store.listDirty()).map((e) => e.rec));
    assert.deepStrictEqual(dirty, before);
    for (const id of RT.expect.back) assert.deepStrictEqual(dirty.get(id), byId(RT.records).get(id), id);
});

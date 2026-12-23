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

test('round trip (test-vectors.json): the records are re-sent as they came, unknown type included', async () => {
    // Pushed again after joining (every record marked dirty, SPEC 4): only a live record's u and
    // d change; tombstones and clears have no own time and go exactly as they are (no second
    // version with the same u).
    const store = new MemoryStore();
    const engine = new SyncEngine({ store, settings: new MemorySettings(), device: { id: RT.deviceId, name: 'x' }, now: () => RT.now, fetch: () => Promise.reject(new Error('offline')) });
    await engine.applyRecords(structuredClone(RT.records));
    await engine.markLocalLibrary();
    const dirty = byId((await store.listDirty()).map((e) => e.rec));
    for (const id of RT.expect.back) {
        const sent = byId(RT.records).get(id);
        if (sent.x === true || sent.t === 'clear') {
            assert.deepStrictEqual(dirty.get(id), sent, id);
            continue;
        }
        const { u, d, ...rest } = dirty.get(id);
        const { u: u0, d: d0, ...sentRest } = sent;
        assert.deepStrictEqual(rest, sentRest, id);
        assert.equal(d, RT.deviceId);
    }
});

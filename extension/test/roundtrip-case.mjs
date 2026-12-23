// The storage round trip of sync/test-vectors.json (`roundtrip`), run on a given store. Plain
// browser JavaScript (no Node imports), so roundtrip.test.mjs runs it both in Node (MemoryStore)
// and in a Chromium page (IndexedDB, as in the extension).

/**
 * Applies the case's records as one batch to an empty library (SPEC 4, "Apply"), reads back
 * every record a snapshot would hold, applies the batch again and reads back again. Also seals
 * the read-back as a snapshot and opens it, as another device would receive it. Returns plain
 * data for the caller to check.
 */
export async function runRoundTrip({ SyncEngine, deriveSpaceKeys, openBatch }, store, settings, rt) {
    const device = { id: rt.deviceId, name: 'Round trip' };
    const engine = new SyncEngine({
        store, settings, device, now: () => rt.now,
        fetch: () => Promise.reject(new Error('no network in the round trip'))
    });
    const dirty = async () => (await store.listDirty()).map((e) => e.id);
    const first = await engine.applyRecords(structuredClone(rt.records));
    const pendingAfterApply = await dirty();
    const back = await engine.snapshotRecords();
    const pendingAfterReadBack = await dirty();
    const second = await engine.applyRecords(structuredClone(rt.records));
    const pendingAfterAgain = await dirty();
    const backAgain = await engine.snapshotRecords();

    // Through the wire: sealed as this device's snapshot, opened as another device would.
    const keys = await deriveSpaceKeys(new Uint8Array(32));
    const blobs = await engine.sealParts({ keys }, back);
    const sealedBack = [];
    for (const blob of blobs) sealedBack.push(...(await openBatch(keys, device.id, 'snapshot', blob)).records);

    return {
        firstChanged: first.changed,
        secondChanged: second.changed,
        pendingAfterApply, pendingAfterReadBack, pendingAfterAgain,
        back, backAgain, sealedBack, parts: blobs.length
    };
}

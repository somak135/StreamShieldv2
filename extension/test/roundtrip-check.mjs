// The expectations of the storage round trip in sync/test-vectors.json (`roundtrip.expect`),
// checked on what runRoundTrip (roundtrip-case.mjs) returned. Node only.

import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { recordId } from '../src/lib/records.js';

const here = path.dirname(fileURLToPath(import.meta.url));
export const RT = JSON.parse(readFileSync(path.join(here, '../../sync/test-vectors.json'), 'utf8')).roundtrip;

export const byId = (list) => new Map(list.map((r) => [recordId(r.t, r.k), r]));

/** Every expectation of the case (`expect`), on what [runRoundTrip] returned. */
export function check(result, where) {
    const sent = byId(RT.records);
    const back = byId(result.back);
    assert.equal(back.size, result.back.length, where + ': each record once');
    assert.ok(result.firstChanged > 0, where + ': the batch changed the empty library');

    // "back": each comes back equal to the record sent: same fields and values, none missing,
    // none added (deepStrictEqual: key order free, numbers as numbers, booleans stay booleans).
    for (const id of RT.expect.back) {
        assert.ok(back.has(id), where + ': ' + id + ' comes back');
        assert.deepStrictEqual(back.get(id), sent.get(id), where + ': ' + id + ' (' + (RT.expect.why[id] || '') + ')');
    }
    // "notBack": left out, or a tombstone not older than the clear that covers it.
    const clear = sent.get('clear|search');
    for (const id of Object.keys(RT.expect.notBack)) {
        const r = back.get(id);
        if (!r) continue;
        assert.equal(r.x, true, where + ': ' + id + ' is not live');
        assert.ok(r.u >= clear.u, where + ': ' + id + ' u is not below the clear\'s');
    }
    // "nothingElse".
    const allowed = new Set([...RT.expect.back, ...Object.keys(RT.expect.notBack)]);
    for (const id of back.keys()) assert.ok(allowed.has(id), where + ': nothing else comes back: ' + id);
    // "notPending": applied records are not this device's changes.
    assert.deepEqual(result.pendingAfterApply, [], where + ': nothing to send after the apply');
    assert.deepEqual(result.pendingAfterReadBack, [], where + ': nothing to send after the read-back');
    // "again": idempotent.
    assert.equal(result.secondChanged, 0, where + ': the second apply changes nothing');
    assert.deepEqual(result.pendingAfterAgain, [], where + ': nothing to send after the second apply');
    assert.deepStrictEqual(byId(result.backAgain), back, where + ': the same read-back');
    // And through a sealed snapshot, as another device receives it.
    assert.deepStrictEqual(byId(result.sealedBack), back, where + ': the same after sealing and opening');
    assert.equal(result.parts, 1);
    // The unknown type and the unknown fields, spelled out.
    assert.deepStrictEqual(back.get('future|kh6jdiSJbYs#754'), sent.get('future|kh6jdiSJbYs#754'));
    assert.deepStrictEqual(back.get('watch|jt11YkNrjI8').zq, [1, 'two', true, 0.5]);
    assert.equal(back.get('watch|kh6jdiSJbYs').f, 0.7018691588785047);
}

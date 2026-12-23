// The shared cases of sync/test-vectors.json (keys, seal, batch, join and its check code, merge,
// clears; the storage round trip is in roundtrip.test.mjs): every
// implementation passes them, so the phone, the post box and the extension provably agree.

import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { fromBase64, fromBase64Url, fromHex, fromUtf8, toBase64Url, toHex, utf8 } from '../src/lib/b64.js';
import {
    answerJoin, checkCode, deriveSpaceKeys, gunzip, importAesKey, importJoinPrivateKey, inviteCode, joinCode,
    joinKeyBytes, open, openBatch, openJoinAnswer, parseCode, seal, sealBatch, sha256Hex, sharedSecret,
    showCheckCode, SealError
} from '../src/lib/crypto.js';
import { applyClear, merge, recordId } from '../src/lib/records.js';

const here = path.dirname(fileURLToPath(import.meta.url));
const V = JSON.parse(readFileSync(path.join(here, '../../sync/test-vectors.json'), 'utf8'));

test('keys: spaceId, authToken, its hash and encKey from the secret', async () => {
    const k = await deriveSpaceKeys(fromHex(V.keys.secretHex));
    assert.equal(k.spaceId, V.keys.spaceId);
    assert.equal(k.spaceId.length, 22);
    assert.equal(k.authToken, V.keys.authToken);
    assert.equal(await sha256Hex(k.authToken), V.keys.authTokenSha256Hex);
    assert.equal(toHex(k.encKeyBytes), V.keys.encKeyHex);
});

test('seal: the shared case opens, and sealing with its nonce gives the same text', async () => {
    const key = fromHex(V.seal.keyHex);
    const plain = await open(key, V.seal.aad, V.seal.sealedBase64);
    assert.equal(fromUtf8(plain), V.seal.plaintext);
    const nonce = fromBase64(V.seal.sealedBase64).subarray(0, 12);
    assert.equal(await seal(key, V.seal.aad, utf8(V.seal.plaintext), nonce), V.seal.sealedBase64);
});

test('seal: any change, another aad or another key fails', async () => {
    const key = fromHex(V.seal.keyHex);
    const raw = fromBase64(V.seal.sealedBase64);
    raw[20] ^= 1;
    const { toBase64 } = await import('../src/lib/b64.js');
    await assert.rejects(open(key, V.seal.aad, toBase64(raw)), SealError);
    await assert.rejects(open(key, V.seal.aad + 'x', V.seal.sealedBase64), SealError);
    const other = fromHex(V.seal.keyHex.replace(/^99/, '98'));
    await assert.rejects(open(other, V.seal.aad, V.seal.sealedBase64), SealError);
    await assert.rejects(open(key, V.seal.aad, 'not base64!'), SealError);
});

test('batch: the shared case opens, gunzips and parses', async () => {
    const key = fromHex(V.batch.keyHex);
    const packed = await open(key, V.batch.aad, V.batch.sealedBase64);
    assert.equal(fromUtf8(await gunzip(packed)), V.batch.plaintext);
    const keys = { spaceId: V.batch.spaceId, encKey: await importAesKey(key) };
    const body = await openBatch(keys, V.batch.device, V.batch.kind, V.batch.sealedBase64);
    assert.deepEqual(body, JSON.parse(V.batch.plaintext));
    // Under another device or kind it does not open (the aad binds both).
    await assert.rejects(openBatch(keys, 'devA', V.batch.kind, V.batch.sealedBase64), SealError);
    await assert.rejects(openBatch(keys, V.batch.device, 'snapshot', V.batch.sealedBase64), SealError);
});

test('batch: what this extension seals opens again', async () => {
    const keys = { spaceId: V.batch.spaceId, encKey: await importAesKey(fromHex(V.batch.keyHex)) };
    const body = JSON.parse(V.batch.plaintext);
    const blob = await sealBatch(keys, 'devB', 'delta', body);
    assert.deepEqual(await openBatch(keys, 'devB', 'delta', blob), body);
});

test('join: shared secret, key, the scanner\'s answer and both codes', async () => {
    const J = V.join;
    const joinerPublic = fromBase64Url(J.joinerPublicB64u);
    const scannerPublic = fromBase64Url(J.scannerPublicB64u);
    const joiner = await importJoinPrivateKey(fromHex(J.joinerPrivateHex), joinerPublic);
    const scanner = await importJoinPrivateKey(fromHex(J.scannerPrivateHex), scannerPublic);
    assert.equal(toHex(await sharedSecret(joiner, scannerPublic)), J.sharedSecretHex);
    assert.equal(toHex(await sharedSecret(scanner, joinerPublic)), J.sharedSecretHex);
    assert.equal(toHex(await joinKeyBytes(joiner, scannerPublic, J.rid)), J.keyHex);
    assert.equal(J.aad, 'ss1-join|' + J.rid);
    assert.equal(fromUtf8(await open(fromHex(J.keyHex), J.aad, J.sealedBase64)), J.payload);

    const payload = JSON.parse(J.payload);
    const opened = await openJoinAnswer(joiner, J.rid, { pub: J.scannerPublicB64u, blob: J.sealedBase64 });
    assert.equal(toBase64Url(opened.secret), payload.s);
    assert.equal(opened.url, payload.url);
    assert.equal(opened.from, payload.from);

    // The check code both sides show (SPEC 6): "752218", shown as "752 218".
    assert.equal(J.checkInfo, 'ss-join-check');
    assert.equal(await checkCode(fromHex(J.sharedSecretHex), J.rid), J.checkCode);
    assert.equal(showCheckCode(J.checkCode), J.checkShown);
    assert.equal(J.checkShown, '752 218');
    assert.equal(opened.check, J.checkShown, 'the joining side shows it after opening the answer');

    assert.equal(joinCode(payload.url, J.rid, joinerPublic), J.joinQr);
    assert.equal(inviteCode(payload.url, fromBase64Url(payload.s)), J.inviteQr);
    const pj = parseCode(J.joinQr);
    assert.equal(pj.kind, 'join');
    assert.equal(pj.url, payload.url);
    assert.equal(pj.rid, J.rid);
    assert.equal(toBase64Url(pj.publicRaw), J.joinerPublicB64u);
    const pi = parseCode(J.inviteQr);
    assert.equal(pi.kind, 'invite');
    assert.equal(pi.url, payload.url);
    assert.equal(toBase64Url(pi.secret), payload.s);
    assert.equal(parseCode('ss-sync:2:invite:x:y'), null);
    assert.equal(parseCode('hello'), null);

    // The answer this extension makes (as a phone would) opens on the joining side.
    const answer = await answerJoin(J.joinQr, fromBase64Url(payload.s), payload.url, 'Scanner',
        { privateKey: scanner, publicRaw: scannerPublic });
    assert.equal(answer.rid, J.rid);
    assert.equal(answer.body.pub, J.scannerPublicB64u);
    assert.equal(answer.check, J.checkShown, 'the answering side shows the same code');
    const back = await openJoinAnswer(joiner, J.rid, answer.body);
    assert.equal(toBase64Url(back.secret), payload.s);
    assert.equal(back.from, 'Scanner');
});

for (const c of V.merge) {
    test('merge: ' + c.name, () => {
        assert.deepEqual(merge(c.local, c.incoming), c.expected);
        // Merging is commutative (the shared cases are written local-first).
        assert.deepEqual(merge(c.incoming, c.local), c.expected);
        // ... and idempotent.
        assert.deepEqual(merge(c.expected, c.incoming), c.expected);
    });
}

for (const c of V.clears) {
    test('clears: ' + c.name, () => {
        // The clear arriving after the records, and the records arriving after the clear.
        for (const order of ['clear last', 'clear first']) {
            const state = new Map();
            const apply = (r) => {
                const id = recordId(r.t, r.k);
                const clear = r.t === 'clear' ? null : state.get(recordId('clear', r.t));
                state.set(id, merge(state.get(id) || null, applyClear(r, clear)));
                if (r.t === 'clear') {
                    for (const [k, v] of state) if (k !== id) state.set(k, applyClear(v, state.get(id)));
                }
            };
            if (order === 'clear first') apply(c.clear);
            for (const r of c.records) apply(r);
            if (order === 'clear last') apply(c.clear);
            for (const id of c.expectedDeleted) assert.equal(state.get(id).x, true, order + ': ' + id + ' deleted');
            for (const id of c.expectedKept) assert.equal(state.get(id).x, false, order + ': ' + id + ' kept');
        }
    });
}

test('clears: a clear of a type that cannot be cleared (a later version) is not applied', () => {
    // SPEC 3: only watch and search have clears; another clear is kept and passed on (as on Android).
    const sub = { t: 'sub', k: 'UCchan', x: false, name: 'Chan', at: 1000, u: 1000, d: 'B' };
    const clear = { t: 'clear', k: 'sub', u: 5000, d: 'A', x: false };
    assert.equal(applyClear(sub, clear), sub);
    const watch = { t: 'watch', k: 'old1', x: false, u: 4000, d: 'B' };
    assert.equal(applyClear(watch, { ...clear, k: 'watch' }).x, true);
});

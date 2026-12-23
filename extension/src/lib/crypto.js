// Keys, sealing, batches and pairing codes (sync/SPEC.md sections 1, 2 and 6), on WebCrypto
// and CompressionStream, so the same module runs in the extension's background, its pages and
// in Node's tests.
//
// Nothing here logs: the sync secret, the auth token and the keys must never reach a console.

import {
    concat, fromBase64, fromBase64Url, fromUtf8, randomBytes, randomId, toBase64, toBase64Url, toHex, utf8
} from './b64.js';

const subtle = globalThis.crypto.subtle;
const SALT = utf8('streamshield-sync-v1');

/** HKDF-SHA256 (RFC 5869): `length` bytes. */
export async function hkdf(ikm, salt, info, length) {
    const key = await subtle.importKey('raw', ikm, 'HKDF', false, ['deriveBits']);
    const bits = await subtle.deriveBits(
        { name: 'HKDF', hash: 'SHA-256', salt, info: typeof info === 'string' ? utf8(info) : info },
        key, length * 8);
    return new Uint8Array(bits);
}

export async function sha256Hex(text) {
    const digest = await subtle.digest('SHA-256', utf8(text));
    return toHex(new Uint8Array(digest));
}

export function importAesKey(bytes) {
    return subtle.importKey('raw', bytes, { name: 'AES-GCM' }, false, ['encrypt', 'decrypt']);
}

/**
 * The space's identifiers and key from the sync secret `S` (32 bytes):
 * `{spaceId, authToken, encKey}`; `encKeyBytes` only for the shared test cases.
 */
export async function deriveSpaceKeys(secret) {
    const spaceId = toBase64Url(await hkdf(secret, SALT, 'space', 16));
    const authToken = toBase64Url(await hkdf(secret, SALT, 'auth', 32));
    const encKeyBytes = await hkdf(secret, SALT, 'enc', 32);
    return { spaceId, authToken, encKeyBytes, encKey: await importAesKey(encKeyBytes) };
}

/** A new sync secret: 32 random bytes. */
export function newSecret() {
    return randomBytes(32);
}

/** Raised when a sealed blob cannot be opened (wrong key, changed, damaged). */
export class SealError extends Error {
    constructor(message) {
        super(message);
        this.name = 'SealError';
    }
}

async function asKey(key) {
    return key instanceof Uint8Array ? importAesKey(key) : key;
}

/**
 * `base64(nonce(12) || AES-256-GCM(key, nonce, aad, bytes))`, the 16-byte tag at the end.
 * `nonce` is only given by tests (the shared cases use a fixed one).
 */
export async function seal(key, aad, bytes, nonce = randomBytes(12)) {
    const cipher = await subtle.encrypt(
        { name: 'AES-GCM', iv: nonce, additionalData: utf8(aad), tagLength: 128 },
        await asKey(key), bytes);
    return toBase64(concat(nonce, new Uint8Array(cipher)));
}

/** Reverses [seal]; throws [SealError] on any change or the wrong key. */
export async function open(key, aad, sealed) {
    let raw;
    try {
        raw = fromBase64(sealed);
    } catch (e) {
        throw new SealError('not base64');
    }
    if (raw.length < 12 + 16) throw new SealError('too short');
    try {
        const plain = await subtle.decrypt(
            { name: 'AES-GCM', iv: raw.subarray(0, 12), additionalData: utf8(aad), tagLength: 128 },
            await asKey(key), raw.subarray(12));
        return new Uint8Array(plain);
    } catch (e) {
        throw new SealError('cannot open');
    }
}

async function pipe(bytes, transform) {
    const stream = new Blob([bytes]).stream().pipeThrough(transform);
    return new Uint8Array(await new Response(stream).arrayBuffer());
}

export function gzip(bytes) {
    return pipe(bytes, new CompressionStream('gzip'));
}

export async function gunzip(bytes) {
    try {
        return await pipe(bytes, new DecompressionStream('gzip'));
    } catch (e) {
        throw new SealError('not gzip');
    }
}

export function batchAad(spaceId, deviceId, kind) {
    return 'ss1|' + spaceId + '|' + deviceId + '|' + kind;
}

/** Seals a batch body (`{v, device, name, at, records}`) as `kind` (`delta` / `snapshot`). */
export async function sealBatch(keys, deviceId, kind, body) {
    const packed = await gzip(utf8(JSON.stringify(body)));
    return seal(keys.encKey, batchAad(keys.spaceId, deviceId, kind), packed);
}

/**
 * Opens a batch posted by `deviceId`: its body, a JSON object. Throws [SealError] when it cannot
 * be read. The shape inside (`records`) is not checked here: a newer `v` may change it, so the
 * caller reads `v` first (SPEC 2).
 */
export async function openBatch(keys, deviceId, kind, blob) {
    const packed = await open(keys.encKey, batchAad(keys.spaceId, deviceId, kind), blob);
    const text = fromUtf8(await gunzip(packed));
    let body;
    try {
        body = JSON.parse(text);
    } catch (e) {
        throw new SealError('not JSON');
    }
    if (!body || typeof body !== 'object' || Array.isArray(body)) throw new SealError('not a batch');
    return body;
}

// ---- Pairing codes (section 6) ----------------------------------------------------------------

const CODE_PREFIX = 'ss-sync:1:';

/** The invite an existing device shows: the post box address and the secret. */
export function inviteCode(url, secret) {
    return CODE_PREFIX + 'invite:' + toBase64Url(utf8(url)) + ':' + toBase64Url(secret);
}

/** The code a joining device shows: address, rendezvous id and its public key (65 bytes). */
export function joinCode(url, rid, publicRaw) {
    return CODE_PREFIX + 'join:' + toBase64Url(utf8(url)) + ':' + rid + ':' + toBase64Url(publicRaw);
}

/**
 * Reads an `ss-sync:1:...` code: `{kind:'invite', url, secret}` or
 * `{kind:'join', url, rid, publicRaw}`; null for anything else.
 */
export function parseCode(text) {
    const parts = String(text || '').trim().split(':');
    if (parts.length < 5 || parts[0] !== 'ss-sync' || parts[1] !== '1') return null;
    try {
        const url = fromUtf8(fromBase64Url(parts[3]));
        if (!/^https?:\/\//.test(url)) return null;
        if (parts[2] === 'invite' && parts.length === 5) {
            const secret = fromBase64Url(parts[4]);
            return secret.length === 32 ? { kind: 'invite', url, secret } : null;
        }
        if (parts[2] === 'join' && parts.length === 6) {
            const publicRaw = fromBase64Url(parts[5]);
            return publicRaw.length === 65 && parts[4].length > 0
                ? { kind: 'join', url, rid: parts[4], publicRaw } : null;
        }
    } catch (e) {
        return null;
    }
    return null;
}

const P256 = { name: 'ECDH', namedCurve: 'P-256' };

/** A new P-256 key pair for joining: `{privateKey, publicRaw}` (uncompressed, 65 bytes). */
export async function newJoinKeys() {
    const pair = await subtle.generateKey(P256, false, ['deriveBits']);
    const publicRaw = new Uint8Array(await subtle.exportKey('raw', pair.publicKey));
    return { privateKey: pair.privateKey, publicRaw };
}

/** A private key from its scalar and public point (tests only: the shared cases fix both). */
export function importJoinPrivateKey(privateBytes, publicRaw) {
    const jwk = {
        kty: 'EC', crv: 'P-256', ext: true,
        d: toBase64Url(privateBytes),
        x: toBase64Url(publicRaw.subarray(1, 33)),
        y: toBase64Url(publicRaw.subarray(33, 65))
    };
    return subtle.importKey('jwk', jwk, P256, false, ['deriveBits']);
}

/** ECDH shared secret Z (the x coordinate, 32 bytes). */
export async function sharedSecret(privateKey, peerPublicRaw) {
    const peer = await subtle.importKey('raw', peerPublicRaw, P256, false, []);
    return new Uint8Array(await subtle.deriveBits({ name: 'ECDH', public: peer }, privateKey, 256));
}

/** `k = HKDF(ikm = Z, salt = rid, info = "ss-join", 32)`. */
export async function joinKeyBytes(privateKey, peerPublicRaw, rid) {
    return joinKeyFromShared(await sharedSecret(privateKey, peerPublicRaw), rid);
}

function joinKeyFromShared(z, rid) {
    return hkdf(z, utf8(rid), 'ss-join', 32);
}

/**
 * The check code both devices show when joining with a code (section 6): six digits from
 * `HKDF(ikm = Z, salt = rid, info = "ss-join-check", 4)` read as an unsigned big-endian number
 * mod 1,000,000. Someone else who answered the join code first would have given the joining
 * device another one.
 */
export async function checkCode(z, rid) {
    const c = await hkdf(z, utf8(rid), 'ss-join-check', 4);
    const n = ((c[0] << 24) >>> 0) + (c[1] << 16) + (c[2] << 8) + c[3];
    return String(n % 1000000).padStart(6, '0');
}

/** A check code as shown: "752 218". */
export function showCheckCode(code) {
    const s = String(code || '');
    return s.length === 6 ? s.slice(0, 3) + ' ' + s.slice(3) : s;
}

export function joinAad(rid) {
    return 'ss1-join|' + rid;
}

/**
 * The joining side: opens the rendezvous answer `{pub, blob}` with its own private key.
 * Returns `{secret, url, from, check}` (`check`: the check code as shown, "752 218"; join only
 * once the person saw the same on the other device); throws [SealError] when it cannot be read.
 */
export async function openJoinAnswer(privateKey, rid, answer) {
    let peer;
    try {
        peer = fromBase64Url(answer.pub);
    } catch (e) {
        throw new SealError('bad public key');
    }
    let z;
    try {
        z = await sharedSecret(privateKey, peer);
    } catch (e) {
        throw new SealError('bad public key');
    }
    const key = await joinKeyFromShared(z, rid);
    const text = fromUtf8(await open(key, joinAad(rid), answer.blob));
    let payload;
    try {
        payload = JSON.parse(text);
    } catch (e) {
        throw new SealError('not JSON');
    }
    const secret = fromBase64Url(payload.s || '');
    if (secret.length !== 32) throw new SealError('bad secret');
    return {
        secret, url: String(payload.url || ''), from: String(payload.from || ''),
        check: showCheckCode(await checkCode(z, rid))
    };
}

/**
 * The scanning side (a phone does this; the extension uses it to pair two browsers by hand, and
 * in tests): the body to `PUT /v1/rendezvous/{rid}` for a join code, and the check code the
 * joining device will show (`check`, "752 218"), to be shown once the `PUT` succeeded.
 */
export async function answerJoin(code, secret, url, from, keys = null) {
    const parsed = typeof code === 'string' ? parseCode(code) : code;
    if (!parsed || parsed.kind !== 'join') throw new Error('not a join code');
    const own = keys || await newJoinKeys();
    const z = await sharedSecret(own.privateKey, parsed.publicRaw);
    const key = await joinKeyFromShared(z, parsed.rid);
    const payload = JSON.stringify({ s: toBase64Url(secret), url, from });
    const blob = await seal(key, joinAad(parsed.rid), utf8(payload));
    return {
        rid: parsed.rid,
        body: { pub: toBase64Url(own.publicRaw), blob },
        check: showCheckCode(await checkCode(z, parsed.rid))
    };
}

export { randomId };

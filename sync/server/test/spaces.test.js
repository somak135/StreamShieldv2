// Spaces, the test-vectors keys case, authentication of every space call, devices, and the
// limit on new spaces per IP address.
import { describe, expect, it } from 'vitest';
import vectors from '../../test-vectors.json';
import { GLOBAL_SPACE_LIMIT, SPACE_LIMIT } from '../src/limits.js';
import {
    b64url,
    call,
    client,
    env,
    expectError,
    freshIp,
    hexBytes,
    newSpace,
    randomId,
    setNow,
    sha256Hex,
    toHex,
} from './helpers.js';

const DAY = 86_400_000;

async function hkdf(ikm, info, bytes) {
    const key = await crypto.subtle.importKey('raw', ikm, 'HKDF', false, ['deriveBits']);
    const enc = new TextEncoder();
    return new Uint8Array(
        await crypto.subtle.deriveBits(
            { name: 'HKDF', hash: 'SHA-256', salt: enc.encode('streamshield-sync-v1'), info: enc.encode(info) },
            key,
            bytes * 8,
        ),
    );
}

describe('test-vectors: keys', () => {
    const keys = vectors.keys;

    it('the vectors derive from the secret as SPEC section 1 says', async () => {
        const s = hexBytes(keys.secretHex);
        expect(b64url(await hkdf(s, 'space', 16))).toBe(keys.spaceId);
        expect(b64url(await hkdf(s, 'auth', 32))).toBe(keys.authToken);
        expect(toHex(await hkdf(s, 'enc', 32))).toBe(keys.encKeyHex);
        expect(await sha256Hex(keys.authToken)).toBe(keys.authTokenSha256Hex);
    });

    it('PUT stores lower-hex SHA-256 of the token, and the token then authenticates', async () => {
        const device = randomId();
        const res = await call('PUT', `/v1/spaces/${keys.spaceId}`, { token: keys.authToken, device, body: {} });
        expect(res.status).toBe(201);
        expect(await res.json()).toEqual({ ok: true });

        const row = await env.DB.prepare('SELECT * FROM spaces WHERE id = ?1').bind(keys.spaceId).first();
        expect(row.token_hash).toBe(keys.authTokenSha256Hex);
        expect(row.bytes).toBe(0);
        // Nothing but the hash is kept: the token itself is in no column of any table.
        for (const table of ['spaces', 'devices', 'batches', 'snapshots', 'rate']) {
            const all = await env.DB.prepare(`SELECT * FROM ${table}`).all();
            expect(JSON.stringify(all.results)).not.toContain(keys.authToken);
        }

        const space = client(keys.spaceId, keys.authToken, device);
        expect((await space.call('GET', '/devices')).status).toBe(200);
        await expectError(await client(keys.spaceId, randomId(32), device).call('GET', '/devices'), 401, 'unauthorized');
        // The same token again: 200, another one: 409.
        expect((await call('PUT', `/v1/spaces/${keys.spaceId}`, { token: keys.authToken, body: {} })).status).toBe(200);
        await expectError(await call('PUT', `/v1/spaces/${keys.spaceId}`, { token: randomId(32), body: {} }), 409, 'exists');
    });
});

describe('PUT /v1/spaces/{spaceId}', () => {
    it('creates (201), accepts the same token again (200) and refuses another (409)', async () => {
        const spaceId = randomId();
        const token = randomId(32);
        const first = await call('PUT', `/v1/spaces/${spaceId}`, { token, device: randomId(), body: {} });
        expect(first.status).toBe(201);
        const again = await call('PUT', `/v1/spaces/${spaceId}`, { token, device: randomId(), body: {} });
        expect(again.status).toBe(200);
        expect(await again.json()).toEqual({ ok: true });
        await expectError(await call('PUT', `/v1/spaces/${spaceId}`, { token: randomId(32), body: {} }), 409, 'exists');
        // The refused token changed nothing.
        const row = await env.DB.prepare('SELECT token_hash FROM spaces WHERE id = ?1').bind(spaceId).first();
        expect(row.token_hash).toBe(await sha256Hex(token));
    });

    it('needs a well-formed bearer token; X-Device is optional but checked', async () => {
        const path = `/v1/spaces/${randomId()}`;
        await expectError(await call('PUT', path, { body: {} }), 401, 'unauthorized');
        await expectError(await call('PUT', path, { token: 'short', body: {} }), 401, 'unauthorized');
        await expectError(
            await call('PUT', path, { headers: { Authorization: `Basic ${randomId(32)}` }, body: {} }),
            401,
            'unauthorized',
        );
        await expectError(await call('PUT', path, { token: randomId(32), device: 'nope', body: {} }), 400, 'bad_request');
        // Nothing was created by the refused calls.
        expect(await env.DB.prepare('SELECT id FROM spaces WHERE id = ?1').bind(path.slice(11)).first()).toBeNull();
        // Without X-Device it works, and no device is recorded.
        expect((await call('PUT', path, { token: randomId(32) })).status).toBe(201);
        const devices = await env.DB.prepare('SELECT * FROM devices WHERE space = ?1').bind(path.slice(11)).all();
        expect(devices.results).toEqual([]);
    });

    it('allows 10 new spaces per IP address per day (429 rate_limited after)', async () => {
        const day = Date.UTC(2027, 0, 5);
        setNow(day + 3_600_000);
        const ip = freshIp();
        const made = [];
        for (let i = 0; i < SPACE_LIMIT; i++) {
            const spaceId = randomId();
            const token = randomId(32);
            expect((await call('PUT', `/v1/spaces/${spaceId}`, { token, ip, body: {} })).status).toBe(201);
            made.push({ spaceId, token });
        }
        const refusedId = randomId();
        await expectError(await call('PUT', `/v1/spaces/${refusedId}`, { token: randomId(32), ip, body: {} }), 429, 'rate_limited');
        expect(await env.DB.prepare('SELECT id FROM spaces WHERE id = ?1').bind(refusedId).first()).toBeNull();
        // Re-sending an existing space is not a creation and still works.
        expect((await call('PUT', `/v1/spaces/${made[0].spaceId}`, { token: made[0].token, ip, body: {} })).status).toBe(200);
        // Another address is not affected.
        expect((await call('PUT', `/v1/spaces/${randomId()}`, { token: randomId(32), body: {} })).status).toBe(201);
        // The next day (UTC) the address may create again.
        setNow(day + DAY + 1);
        expect((await call('PUT', `/v1/spaces/${refusedId}`, { token: randomId(32), ip, body: {} })).status).toBe(201);
    });

    it('counts a whole IPv6 /64 as one address', async () => {
        setNow(Date.UTC(2027, 0, 9, 8));
        const made = [];
        for (let i = 1; i <= 25; i++) {
            const res = await call('PUT', `/v1/spaces/${randomId()}`, {
                token: randomId(32),
                ip: `2001:db8:1234:5678::${i.toString(16)}`,
                body: {},
            });
            made.push(res.status);
        }
        expect(made.filter((s) => s === 201)).toHaveLength(SPACE_LIMIT);
        expect(made.slice(SPACE_LIMIT).every((s) => s === 429)).toBe(true);
        // The neighbouring /64 is someone else.
        const next = await call('PUT', `/v1/spaces/${randomId()}`, { token: randomId(32), ip: '2001:db8:1234:5679::1', body: {} });
        expect(next.status).toBe(201);
        const row = await env.DB.prepare('SELECT count FROM rate WHERE ip = ?1').bind('2001:db8:1234:5678::/64').first();
        expect(row.count).toBe(25);
    });

    it(`allows ${GLOBAL_SPACE_LIMIT} new spaces on the whole post box in any 24 hours`, async () => {
        // A time no other test uses, so only this test's spaces are in the window.
        const t0 = Date.UTC(2033, 3, 3, 12);
        setNow(t0);
        const vars = { NEW_SPACES_PER_DAY: undefined }; // the default
        const put = (spaceId, token, at) => call('PUT', `/v1/spaces/${spaceId}`, { token, body: {}, vars, ip: at });
        const made = [];
        for (let i = 0; i < GLOBAL_SPACE_LIMIT; i++) {
            const spaceId = randomId();
            const token = randomId(32);
            setNow(t0 + i * 60_000);
            expect((await put(spaceId, token)).status).toBe(201); // each from another address
            made.push({ spaceId, token });
        }
        const refused = randomId();
        await expectError(await put(refused, randomId(32)), 429, 'rate_limited');
        await expectError(await put(refused, randomId(32)), 429, 'rate_limited');
        expect(await env.DB.prepare('SELECT id FROM spaces WHERE id = ?1').bind(refused).first()).toBeNull();
        // An existing space is not a new one.
        expect((await put(made[0].spaceId, made[0].token)).status).toBe(200);
        // 24 hours after the first was made, there is room for one again (refused tries used none).
        setNow(t0 + DAY + 1);
        expect((await put(refused, randomId(32))).status).toBe(201);
        await expectError(await put(randomId(), randomId(32)), 429, 'rate_limited');
    });

    it('checks the post box limit in the statement that makes the space (requests at the same time)', async () => {
        setNow(Date.UTC(2034, 5, 6, 7));
        const vars = { NEW_SPACES_PER_DAY: '5' };
        const results = await Promise.all(
            Array.from({ length: 12 }, () => call('PUT', `/v1/spaces/${randomId()}`, { token: randomId(32), body: {}, vars })),
        );
        const statuses = results.map((r) => r.status).sort();
        expect(statuses.filter((s) => s === 201)).toHaveLength(5);
        expect(statuses.filter((s) => s === 429)).toHaveLength(7);
        // A number from wrangler.toml works too.
        setNow(Date.UTC(2034, 5, 9));
        expect((await call('PUT', `/v1/spaces/${randomId()}`, { token: randomId(32), body: {}, vars: { NEW_SPACES_PER_DAY: 1 } })).status).toBe(201);
        await expectError(
            await call('PUT', `/v1/spaces/${randomId()}`, { token: randomId(32), body: {}, vars: { NEW_SPACES_PER_DAY: 1 } }),
            429,
            'rate_limited',
        );
    });

    it('without CF-Connecting-IP every caller shares the "unknown" counter', async () => {
        setNow(Date.UTC(2027, 1, 1));
        const headers = { 'CF-Connecting-IP': '' };
        for (let i = 0; i < SPACE_LIMIT; i++) {
            expect((await call('PUT', `/v1/spaces/${randomId()}`, { token: randomId(32), headers })).status).toBe(201);
        }
        await expectError(await call('PUT', `/v1/spaces/${randomId()}`, { token: randomId(32), headers }), 429, 'rate_limited');
        const row = await env.DB.prepare('SELECT count FROM rate WHERE ip = ?1').bind('unknown').first();
        expect(row.count).toBe(SPACE_LIMIT + 1);
    });
});

describe('authentication of space calls', () => {
    const calls = [
        ['POST', '/batches', { kind: 'delta', blob: 'AAAA' }],
        ['GET', '/batches?after=0'],
        ['GET', '/snapshot'],
        ['GET', '/devices'],
    ];

    it('401 without, with a malformed or with a wrong token', async () => {
        const space = await newSpace();
        for (const [method, sub, body] of calls) {
            const path = `/v1/spaces/${space.spaceId}${sub}`;
            await expectError(await call(method, path, { device: space.device, body }), 401, 'unauthorized');
            await expectError(await call(method, path, { token: space.token.slice(1), device: space.device, body }), 401, 'unauthorized');
            await expectError(await call(method, path, { token: randomId(32), device: space.device, body }), 401, 'unauthorized');
            await expectError(
                await call(method, path, { headers: { Authorization: space.token, 'X-Device': space.device }, body }),
                401,
                'unauthorized',
            );
        }
        // Nothing was stored by the refused POSTs.
        const rows = await env.DB.prepare('SELECT COUNT(*) AS n FROM batches WHERE space = ?1').bind(space.spaceId).first();
        expect(rows.n).toBe(0);
    });

    it('404 no_space for an unknown space', async () => {
        const unknown = client(randomId(), randomId(32), randomId());
        for (const [method, sub, body] of calls) {
            await expectError(await unknown.call(method, sub, { body }), 404, 'no_space');
        }
    });

    it('400 bad_request without a well-formed X-Device', async () => {
        const space = await newSpace();
        for (const [method, sub, body] of calls) {
            const path = `/v1/spaces/${space.spaceId}${sub}`;
            await expectError(await call(method, path, { token: space.token, body }), 400, 'bad_request');
            await expectError(await call(method, path, { token: space.token, device: 'devA', body }), 400, 'bad_request');
            await expectError(await call(method, path, { token: space.token, device: `${space.device}x`, body }), 400, 'bad_request');
        }
    });

    it('accepts "bearer" in any case', async () => {
        const space = await newSpace();
        const res = await call('GET', `/v1/spaces/${space.spaceId}/devices`, {
            headers: { Authorization: `bearer ${space.token}`, 'X-Device': space.device },
        });
        expect(res.status).toBe(200);
    });
});

describe('GET /v1/spaces/{spaceId}/devices', () => {
    it('lists the devices with first and last seen; every authenticated call updates last', async () => {
        const t0 = Date.UTC(2027, 2, 1);
        setNow(t0);
        const phone = await newSpace();
        setNow(t0 + 1000);
        const laptop = phone.as(randomId());
        await laptop.postDelta('AAAA');
        setNow(t0 + 5000);
        await phone.batches();
        setNow(t0 + 9000);
        const res = await laptop.call('GET', '/devices');
        expect(res.status).toBe(200);
        expect(await res.json()).toEqual({
            devices: [
                { device: phone.device, first: t0, last: t0 + 5000 },
                { device: laptop.device, first: t0 + 1000, last: t0 + 9000 },
            ],
        });
        // A refused call does not count as seen.
        setNow(t0 + 20000);
        await client(phone.spaceId, randomId(32), phone.device).call('GET', '/devices');
        const row = await env.DB.prepare('SELECT last FROM devices WHERE space = ?1 AND device = ?2')
            .bind(phone.spaceId, phone.device)
            .first();
        expect(row.last).toBe(t0 + 5000);
    });

    it('keeps spaces apart', async () => {
        const a = await newSpace();
        const b = await newSpace();
        const res = await b.call('GET', '/devices');
        const { devices } = await res.json();
        expect(devices.map((d) => d.device)).toEqual([b.device]);
        expect(devices.map((d) => d.device)).not.toContain(a.device);
    });
});

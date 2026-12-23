// Rendezvous for "Join with a code" (SPEC section 6): one body per rid, handed over once,
// kept 10 minutes, at most 4 KB, 60 counted calls per IP address per 10 minutes.
import { describe, expect, it } from 'vitest';
import vectors from '../../test-vectors.json';
import { MAX_RENDEZVOUS_BODY, RENDEZVOUS_LIMIT, RENDEZVOUS_TTL_MS, RENDEZVOUS_WINDOW_MS } from '../src/limits.js';
import { addressKey } from '../src/address.js';
import { call, env, expectError, freshIp, randomId, setNow } from './helpers.js';

const put = (rid, body, opts = {}) => call('PUT', `/v1/rendezvous/${rid}`, { body, ...opts });
const get = (rid, opts = {}) => call('GET', `/v1/rendezvous/${rid}`, opts);
const someBody = () => ({ pub: randomId(65), blob: randomId(120) });

describe('rendezvous', () => {
    it('hands the test-vectors join body over once, unchanged', async () => {
        const { rid } = vectors.join;
        const body = { pub: vectors.join.scannerPublicB64u, blob: vectors.join.sealedBase64 };
        await expectError(await get(rid), 404, 'not_found');

        const stored = await put(rid, body);
        expect(stored.status).toBe(201);
        expect(stored.headers.get('Access-Control-Allow-Origin')).toBe('*');
        expect(await stored.json()).toEqual({ ok: true });

        const res = await get(rid);
        expect(res.status).toBe(200);
        expect(res.headers.get('Access-Control-Allow-Origin')).toBe('*');
        expect(res.headers.get('Content-Type')).toMatch(/^application\/json/);
        expect(await res.json()).toEqual(body);

        await expectError(await get(rid), 404, 'not_found');
        const left = await env.DB.prepare('SELECT * FROM rendezvous WHERE rid = ?1').bind(rid).first();
        expect(left).toBeNull();
    });

    it('keeps one body per rid (409 exists)', async () => {
        const rid = randomId();
        const first = someBody();
        expect((await put(rid, first)).status).toBe(201);
        await expectError(await put(rid, someBody()), 409, 'exists');
        expect(await (await get(rid)).json()).toEqual(first);
    });

    it('keeps a body 10 minutes', async () => {
        const t0 = Date.UTC(2027, 5, 1);
        setNow(t0);
        const early = randomId();
        const late = randomId();
        const body = someBody();
        expect((await put(early, body)).status).toBe(201);
        expect((await put(late, someBody())).status).toBe(201);

        setNow(t0 + RENDEZVOUS_TTL_MS - 1);
        expect(await (await get(early)).json()).toEqual(body);
        setNow(t0 + RENDEZVOUS_TTL_MS);
        await expectError(await get(late), 404, 'not_found');
        // An expired rid can be used again.
        const again = someBody();
        expect((await put(late, again)).status).toBe(201);
        expect(await (await get(late)).json()).toEqual(again);
    });

    it('drops every expired body when a new one is stored', async () => {
        const t0 = Date.UTC(2027, 5, 2);
        setNow(t0);
        const old = [randomId(), randomId()];
        for (const rid of old) expect((await put(rid, someBody())).status).toBe(201);
        setNow(t0 + RENDEZVOUS_TTL_MS);
        expect((await put(randomId(), someBody())).status).toBe(201);
        for (const rid of old) {
            expect(await env.DB.prepare('SELECT rid FROM rendezvous WHERE rid = ?1').bind(rid).first()).toBeNull();
        }
    });

    it('takes a body of 4 KB and refuses a larger one (413 too_large)', async () => {
        const make = (size) => {
            const skeleton = JSON.stringify({ pub: 'P', blob: '' });
            return JSON.stringify({ pub: 'P', blob: 'B'.repeat(size - skeleton.length) });
        };
        const rid = randomId();
        expect(make(MAX_RENDEZVOUS_BODY)).toHaveLength(MAX_RENDEZVOUS_BODY);
        expect((await put(rid, make(MAX_RENDEZVOUS_BODY))).status).toBe(201);
        await expectError(await put(randomId(), make(MAX_RENDEZVOUS_BODY + 1)), 413, 'too_large');
        // Counted in bytes: 4096 characters of which one takes two bytes is too much.
        const twoByte = make(MAX_RENDEZVOUS_BODY).replace('B', 'é');
        await expectError(await put(randomId(), twoByte), 413, 'too_large');
        expect(await (await get(rid)).text()).toBe(make(MAX_RENDEZVOUS_BODY));
    });

    it('refuses malformed rids and bodies (400 bad_request)', async () => {
        for (const rid of ['a'.repeat(15), 'a'.repeat(65), 'has+plus0000000000', 'dot.dot.dot.dot.dot']) {
            await expectError(await put(rid, someBody()), 400, 'bad_request');
            await expectError(await get(rid), 400, 'bad_request');
        }
        const rid = randomId();
        for (const body of ['nope', '[]', 'null', {}, { pub: 'P' }, { blob: 'B' }, { pub: '', blob: 'B' },
            { pub: 'not/base64url', blob: 'B' }, { pub: 'P', blob: '' }, { pub: 'P', blob: 5 }, { pub: 7, blob: 'B' }]) {
            await expectError(await put(rid, body), 400, 'bad_request');
        }
        await expectError(await get(rid), 404, 'not_found');
        // The rid lengths the SPEC allows.
        for (const len of [16, 64]) expect((await put('r'.repeat(len), someBody())).status).toBe(201);
    });
});

describe('rendezvous rate limit', () => {
    it('allows 60 calls per IP address per 10 minutes, then 429 rate_limited', async () => {
        const t0 = Math.ceil(Date.UTC(2027, 6, 1) / RENDEZVOUS_WINDOW_MS) * RENDEZVOUS_WINDOW_MS;
        setNow(t0 + 1000);
        const ip = freshIp();
        const rids = [];
        for (let i = 0; i < RENDEZVOUS_LIMIT / 2; i++) {
            const rid = randomId();
            rids.push(rid);
            expect((await put(rid, someBody(), { ip })).status).toBe(201);
        }
        // Handing a body over counts too.
        for (const rid of rids) expect((await get(rid, { ip })).status).toBe(200);

        const blocked = randomId();
        await expectError(await put(blocked, someBody(), { ip }), 429, 'rate_limited');
        expect(await env.DB.prepare('SELECT * FROM rendezvous WHERE rid = ?1').bind(blocked).first()).toBeNull();
        // Polls are refused too once the address has used its calls, without taking the body.
        const waiting = randomId();
        expect((await put(waiting, someBody())).status).toBe(201); // from another address
        await expectError(await get(waiting, { ip }), 429, 'rate_limited');
        expect(await env.DB.prepare('SELECT rid FROM rendezvous WHERE rid = ?1').bind(waiting).first()).not.toBeNull();
        expect((await get(waiting)).status).toBe(200);

        // The next window starts afresh.
        setNow(t0 + RENDEZVOUS_WINDOW_MS);
        expect((await put(blocked, someBody(), { ip })).status).toBe(201);
    });

    it('does not count polls that find nothing yet (a joining device polls every 2 s)', async () => {
        const t0 = Math.ceil(Date.UTC(2027, 7, 1) / RENDEZVOUS_WINDOW_MS) * RENDEZVOUS_WINDOW_MS;
        setNow(t0);
        const ip = freshIp();
        const rid = randomId();
        const polls = (RENDEZVOUS_WINDOW_MS / 2000) + 10; // more than 10 minutes of polling
        for (let i = 0; i < polls; i++) {
            setNow(t0 + i * 2000 / 2); // stay inside one window
            expect((await get(rid, { ip })).status).toBe(404);
        }
        expect((await put(rid, someBody())).status).toBe(201);
        expect((await get(rid, { ip })).status).toBe(200);
        const row = await env.DB.prepare('SELECT count FROM rate WHERE ip = ?1').bind(addressKey(ip)).first();
        expect(row.count).toBe(1);
    });

    it('counts addresses separately', async () => {
        setNow(Date.UTC(2027, 8, 1, 12, 1));
        const a = freshIp();
        const b = freshIp();
        for (let i = 0; i < RENDEZVOUS_LIMIT; i++) expect((await put(randomId(), someBody(), { ip: a })).status).toBe(201);
        await expectError(await put(randomId(), someBody(), { ip: a }), 429, 'rate_limited');
        expect((await put(randomId(), someBody(), { ip: b })).status).toBe(201);
    });
});

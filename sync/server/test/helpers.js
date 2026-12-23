// Helpers for the post box tests: requests go straight to the Worker's fetch handler inside
// the Workers runtime, with the local D1 database from wrangler.toml (migrated by setup.js).
import { env } from 'cloudflare:workers';
import { createExecutionContext, createScheduledController, waitOnExecutionContext } from 'cloudflare:test';
import { afterEach, expect, vi } from 'vitest';
import worker from '../src/index.js';

export { env };

export const BASE = 'https://post.box';

afterEach(() => {
    vi.useRealTimers();
});

/** Fixes Date.now() (for the Worker too: it runs in the same isolate) at `ms`. */
export function setNow(ms) {
    vi.useFakeTimers({ toFake: ['Date'] });
    vi.setSystemTime(ms);
}

export function b64url(bytes) {
    let s = '';
    for (const b of bytes) s += String.fromCharCode(b);
    return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

export function hexBytes(hex) {
    return new Uint8Array(hex.match(/../g).map((h) => parseInt(h, 16)));
}

export function toHex(bytes) {
    return [...new Uint8Array(bytes)].map((b) => b.toString(16).padStart(2, '0')).join('');
}

/** n random bytes in base64url: 16 → a space or device id (22 chars), 32 → a token (43). */
export function randomId(n = 16) {
    return b64url(crypto.getRandomValues(new Uint8Array(n)));
}

export async function sha256Hex(text) {
    return toHex(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(text)));
}

/** A documentation-range address no other test uses, so rate limits never collide. */
export function freshIp() {
    const r = crypto.getRandomValues(new Uint8Array(6));
    return `2001:db8:${toHex(r.slice(0, 2))}:${toHex(r.slice(2, 4))}:${toHex(r.slice(4, 6))}::1`;
}

/**
 * Sends a request to the Worker. `body` is JSON-encoded unless it is a string; `token`,
 * `device` and `ip` fill Authorization, X-Device and CF-Connecting-IP; `vars` replace
 * environment values for this call.
 */
export async function call(method, path, { token, device, ip, body, headers = {}, vars } = {}) {
    const h = new Headers(headers);
    if (token !== undefined) h.set('Authorization', `Bearer ${token}`);
    if (device !== undefined) h.set('X-Device', device);
    if (!h.has('CF-Connecting-IP')) h.set('CF-Connecting-IP', ip ?? freshIp());
    let payload;
    if (body !== undefined) {
        payload = typeof body === 'string' ? body : JSON.stringify(body);
        h.set('Content-Type', 'application/json');
    }
    const ctx = createExecutionContext();
    const callEnv = vars ? { ...env, ...vars } : env;
    const res = await worker.fetch(new Request(BASE + path, { method, headers: h, body: payload }), callEnv, ctx);
    await waitOnExecutionContext(ctx);
    return res;
}

/** Runs the daily cron handler at `ms`. */
export async function runCron(ms) {
    const ctx = createExecutionContext();
    await worker.scheduled(createScheduledController({ scheduledTime: ms, cron: '17 3 * * *' }), env, ctx);
    await waitOnExecutionContext(ctx);
}

/** Expects a JSON error answer with CORS. */
export async function expectError(res, status, code) {
    expect(res.headers.get('Access-Control-Allow-Origin')).toBe('*');
    expect(res.status).toBe(status);
    expect(await res.json()).toEqual({ error: code });
}

/** Creates a space with a random secret and returns a small client for it. */
export async function newSpace() {
    const spaceId = randomId(16);
    const token = randomId(32);
    const device = randomId(16);
    const res = await call('PUT', `/v1/spaces/${spaceId}`, { token, device, body: {} });
    expect(res.status).toBe(201);
    return client(spaceId, token, device);
}

export function client(spaceId, token, device) {
    const base = `/v1/spaces/${spaceId}`;
    const self = {
        spaceId,
        token,
        device,
        /** The same space seen from another device. */
        as: (other) => client(spaceId, token, other),
        call: (method, sub, opts = {}) => call(method, base + sub, { token, device, ...opts }),
        async postDelta(blob) {
            const res = await self.call('POST', '/batches', { body: { kind: 'delta', blob } });
            expect(res.status).toBe(200);
            return (await res.json()).id;
        },
        postSnapshot: (fields) => self.call('POST', '/batches', { body: { kind: 'snapshot', ...fields } }),
        async postPart(fields) {
            const res = await self.postSnapshot(fields);
            expect(res.status).toBe(200);
            return (await res.json()).id;
        },
        async batches(query = '') {
            const res = await self.call('GET', `/batches${query}`);
            expect(res.status).toBe(200);
            return res.json();
        },
        async bytes() {
            const row = await env.DB.prepare('SELECT bytes FROM spaces WHERE id = ?1').bind(spaceId).first();
            return row.bytes;
        },
    };
    return self;
}

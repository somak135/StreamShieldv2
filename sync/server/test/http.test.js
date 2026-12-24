// Health, CORS, preflight, unknown routes and malformed ids.
import { describe, expect, it } from 'vitest';
import { call, expectError, randomId } from './helpers.js';

describe('health', () => {
    it('answers ok and the protocol version', async () => {
        const res = await call('GET', '/v1/health');
        expect(res.status).toBe(200);
        expect(res.headers.get('Content-Type')).toMatch(/^application\/json/);
        expect(res.headers.get('Access-Control-Allow-Origin')).toBe('*');
        expect(await res.json()).toEqual({ ok: true, v: 1 });
    });
});

describe('CORS', () => {
    it('answers preflights for every path with the headers the clients send', async () => {
        for (const path of ['/v1/health', `/v1/spaces/${randomId()}/batches`, `/v1/rendezvous/${randomId()}`, '/nowhere']) {
            const res = await call('OPTIONS', path, {
                headers: {
                    Origin: 'chrome-extension://abcdef',
                    'Access-Control-Request-Method': 'POST',
                    'Access-Control-Request-Headers': 'authorization, x-device, content-type',
                },
            });
            expect(res.status).toBe(204);
            expect(res.headers.get('Access-Control-Allow-Origin')).toBe('*');
            const allowed = res.headers.get('Access-Control-Allow-Headers').toLowerCase();
            for (const h of ['authorization', 'x-device', 'content-type']) expect(allowed).toContain(h);
            const methods = res.headers.get('Access-Control-Allow-Methods');
            for (const m of ['GET', 'PUT', 'POST']) expect(methods).toContain(m);
            expect(await res.text()).toBe('');
        }
    });

    it('puts Allow-Origin on errors too', async () => {
        await expectError(await call('GET', '/v2/health'), 404, 'not_found');
        await expectError(await call('GET', `/v1/spaces/${randomId()}/batches`), 401, 'unauthorized');
        await expectError(await call('GET', `/v1/rendezvous/${randomId()}`), 404, 'not_found');
    });
});

describe('routing', () => {
    it('answers 404 not_found for unknown paths', async () => {
        for (const path of ['/index.html', '/v1', '/v1/', '/v1/health/x', '/v1/spaces', `/v1/spaces/${randomId()}/other`,
            `/v1/spaces/${randomId()}/batches/1`, '/v1/rendezvous', `/v1/rendezvous/${randomId()}/x`]) {
            await expectError(await call('GET', path), 404, 'not_found');
        }
    });

    it('answers 405 for a wrong method, naming the allowed ones', async () => {
        const res = await call('DELETE', '/v1/health');
        expect(res.headers.get('Allow')).toContain('GET');
        await expectError(res, 405, 'method_not_allowed');
        await expectError(await call('POST', `/v1/spaces/${randomId()}`), 405, 'method_not_allowed');
        await expectError(await call('PUT', `/v1/spaces/${randomId()}/snapshot`), 405, 'method_not_allowed');
        await expectError(await call('DELETE', `/v1/spaces/${randomId()}/batches`), 405, 'method_not_allowed');
        await expectError(await call('POST', `/v1/rendezvous/${randomId()}`), 405, 'method_not_allowed');
    });

    it('refuses malformed space ids with 400 bad_request', async () => {
        const token = randomId(32);
        const device = randomId();
        for (const id of ['short', randomId() + 'A', randomId().slice(1), 'ZHEROCx21RuX12N2TcCd+Q', 'ZHEROCx21RuX12N2TcCd%2F']) {
            await expectError(await call('PUT', `/v1/spaces/${id}`, { token, device, body: {} }), 400, 'bad_request');
            await expectError(await call('GET', `/v1/spaces/${id}/batches`, { token, device }), 400, 'bad_request');
        }
    });
});

// An in-memory post box with the HTTP API of sync/SPEC.md section 5, as a `fetch` function.
// Used by the engine tests and, served over HTTP, by the extension's end-to-end test.

import { createHash } from 'node:crypto';

function json(status, body) {
    return new Response(JSON.stringify(body), {
        status,
        headers: {
            'Content-Type': 'application/json',
            'Access-Control-Allow-Origin': '*',
            'Access-Control-Allow-Headers': 'Authorization, X-Device, Content-Type',
            'Access-Control-Allow-Methods': 'GET, PUT, POST, OPTIONS'
        }
    });
}

const err = (status, code) => json(status, { error: code });
const sha256Hex = (s) => createHash('sha256').update(s, 'utf8').digest('hex');

export class FakePostBox {
    /**
     * @param maxSpaceChars blob characters a space may hold (507 `space_full` above it; a
     *   snapshot part is still stored when it fits once what its group would delete is gone, as
     *   on the real post box)
     */
    constructor({ now = Date.now, maxSpaceChars = Infinity, sendsLast = true } = {}) {
        this.now = now;
        this.maxSpaceChars = maxSpaceChars;
        // false: a post box from before `last` was added to GET batches (SPEC 5).
        this.sendsLast = sendsLast;
        this.spaces = new Map();
        this.rendezvous = new Map();
        this.offline = false;
        this.requests = [];
        // Batch ids grow across the whole post box and are never reused, even after a space
        // was deleted and made again (SPEC 5).
        this.nextId = 1;
        this.fetch = this.fetch.bind(this);
    }

    /**
     * The post box loses its database (or is restored from an older copy keeping only `keep`
     * of its spaces' batches, as they were): ids are given out again from just above the
     * highest id kept (SPEC 7). Space records (the token hashes) are kept unless `spaces` is
     * false; with `spaces: false` every space is gone (404 `no_space`).
     */
    forget({ keepBelow = 1, spaces = true } = {}) {
        let highest = 0;
        for (const [id, s] of this.spaces) {
            if (!spaces) {
                this.spaces.delete(id);
                continue;
            }
            s.deltas = s.deltas.filter((b) => b.id < keepBelow);
            if (s.snapshot && s.snapshot.parts.some((p) => p.id >= keepBelow)) s.snapshot = null;
            s.pending = new Map();
            for (const b of s.deltas) highest = Math.max(highest, b.id);
            if (s.snapshot) for (const p of s.snapshot.parts) highest = Math.max(highest, p.id);
        }
        this.nextId = highest + 1;
    }

    space(id) {
        return this.spaces.get(id);
    }

    async fetch(input, init = {}) {
        if (this.offline) throw new TypeError('Failed to fetch');
        const url = new URL(typeof input === 'string' ? input : input.url);
        const method = (init.method || 'GET').toUpperCase();
        const headers = new Headers(init.headers || {});
        const body = init.body ? JSON.parse(init.body) : null;
        this.requests.push({ method, path: url.pathname });
        if (method === 'OPTIONS') return json(200, {});
        const p = url.pathname.split('/').filter(Boolean);
        if (p[0] !== 'v1') return err(404, 'not_found');
        if (p[1] === 'health') return json(200, { ok: true, v: 1 });
        if (p[1] === 'rendezvous' && p[2]) return this.rendezvousCall(method, p[2], body);
        if (p[1] !== 'spaces' || !p[2]) return err(404, 'not_found');
        const spaceId = p[2];
        const auth = headers.get('Authorization') || '';
        const token = auth.startsWith('Bearer ') ? auth.slice(7) : '';
        const device = headers.get('X-Device') || '';
        if (p.length === 3 && method === 'PUT') {
            const hash = sha256Hex(token);
            const existing = this.spaces.get(spaceId);
            if (!existing) {
                this.spaces.set(spaceId, { hash, deltas: [], pending: new Map(), snapshot: null, devices: new Map(), bytes: 0 });
                this.touch(spaceId, device);
                return json(201, { ok: true });
            }
            if (existing.hash !== hash) return err(409, 'exists');
            this.touch(spaceId, device);
            return json(200, { ok: true });
        }
        const s = this.spaces.get(spaceId);
        if (!s) return err(404, 'no_space');
        if (s.hash !== sha256Hex(token)) return err(401, 'unauthorized');
        this.touch(spaceId, device);
        const what = p[3];
        if (what === 'batches' && method === 'POST') return this.postBatch(s, device, body);
        if (what === 'batches' && method === 'GET') {
            const after = Number(url.searchParams.get('after') || 0);
            const limit = Math.min(200, Number(url.searchParams.get('limit') || 100));
            const list = s.deltas.filter((b) => b.id > after).sort((a, b) => a.id - b.id);
            const page = list.slice(0, limit);
            return json(200, {
                batches: page.map((b) => ({ id: b.id, device: b.device, kind: 'delta', blob: b.blob, at: b.at })),
                more: list.length > limit,
                oldest: s.deltas.length ? Math.min(...s.deltas.map((b) => b.id)) : null,
                // The highest batch id ever given out, in any space (0 before the first).
                ...(this.sendsLast ? { last: this.nextId - 1 } : {}),
                snapshot: s.snapshot ? { group: s.snapshot.group, base: s.snapshot.base, parts: s.snapshot.parts.length } : null
            });
        }
        if (what === 'snapshot' && method === 'GET') {
            if (!s.snapshot) return err(404, 'no_snapshot');
            return json(200, {
                group: s.snapshot.group, base: s.snapshot.base,
                parts: s.snapshot.parts.map((x) => ({ part: x.part, device: x.device, blob: x.blob }))
            });
        }
        if (what === 'devices' && method === 'GET') {
            return json(200, { devices: [...s.devices.entries()].map(([d, v]) => ({ device: d, first: v.first, last: v.last })) });
        }
        return err(404, 'not_found');
    }

    touch(spaceId, device) {
        const s = this.spaces.get(spaceId);
        if (!s || !device) return;
        const d = s.devices.get(device) || { first: this.now(), last: 0 };
        d.last = this.now();
        s.devices.set(device, d);
    }

    /** Blob characters stored in a space: deltas, the snapshot and unfinished snapshot parts. */
    spaceChars(s) {
        let n = s.deltas.reduce((m, b) => m + b.blob.length, 0);
        if (s.snapshot) n += s.snapshot.parts.reduce((m, p) => m + p.blob.length, 0);
        for (const g of s.pending.values()) n += g.parts.reduce((m, p) => m + p.blob.length, 0);
        return n;
    }

    postBatch(s, device, body) {
        if (!body || typeof body.blob !== 'string') return err(400, 'bad_request');
        if (body.blob.length > 1_500_000) return err(413, 'too_large');
        if (body.kind === 'snapshot' && !(body.parts >= 1 && body.parts <= 4)) return err(413, 'too_large');
        let freed = 0;
        if (body.kind === 'snapshot') {
            freed = s.deltas.filter((b) => b.id <= body.base).reduce((m, b) => m + b.blob.length, 0);
            if (s.snapshot && s.snapshot.base <= body.base) freed += s.snapshot.parts.reduce((m, p) => m + p.blob.length, 0);
        }
        if (this.spaceChars(s) - freed + body.blob.length > this.maxSpaceChars) return err(507, 'space_full');
        const id = this.nextId++;
        if (body.kind === 'delta') {
            s.deltas.push({ id, device, blob: body.blob, at: this.now() });
            return json(200, { id });
        }
        if (body.kind === 'snapshot') {
            const g = s.pending.get(body.group) || { group: body.group, base: body.base, parts: [], total: body.parts };
            g.parts.push({ part: body.part, device, blob: body.blob, id });
            s.pending.set(body.group, g);
            if (g.parts.length === g.total) {
                g.parts.sort((a, b) => a.part - b.part);
                s.snapshot = g;
                s.pending.delete(body.group);
                s.deltas = s.deltas.filter((b) => b.id > g.base);
            }
            return json(200, { id });
        }
        return err(400, 'bad_request');
    }

    rendezvousCall(method, rid, body) {
        if (method === 'PUT') {
            if (this.rendezvous.has(rid)) return err(409, 'exists');
            if (JSON.stringify(body).length > 4096) return err(413, 'too_large');
            this.rendezvous.set(rid, body);
            return json(201, { ok: true });
        }
        if (method === 'GET') {
            if (!this.rendezvous.has(rid)) return err(404, 'not_found');
            const b = this.rendezvous.get(rid);
            this.rendezvous.delete(rid);
            return json(200, b);
        }
        return err(404, 'not_found');
    }

    /** Deletes a space with everything in it (as the post box does after 180 days unused). */
    deleteSpace(spaceId) {
        this.spaces.delete(spaceId);
    }

    /** Puts a raw delta in a space (tests: damaged or foreign batches). */
    inject(spaceId, device, blob) {
        const s = this.spaces.get(spaceId);
        const id = this.nextId++;
        s.deltas.push({ id, device, blob, at: this.now() });
        return id;
    }
}

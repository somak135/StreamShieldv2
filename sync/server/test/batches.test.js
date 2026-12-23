// Deltas: storing, ids, order, paging, size limits and the space's byte count.
import { describe, expect, it } from 'vitest';
import vectors from '../../test-vectors.json';
import { MAX_BATCH_BODY, MAX_BLOB, MAX_SPACE_BYTES, MAX_TOTAL_BYTES, PAGE_BUDGET, PAGE_DEFAULT, PAGE_MAX } from '../src/limits.js';
import { env, expectError, newSpace, randomId, setNow } from './helpers.js';

describe('POST /v1/spaces/{spaceId}/batches (delta)', () => {
    it('stores a sealed batch unchanged and gives back growing ids', async () => {
        const t0 = Date.UTC(2027, 3, 1);
        setNow(t0);
        const space = await newSpace();
        const laptop = space.as(randomId());
        const other = await newSpace();

        const id1 = await space.postDelta(vectors.batch.sealedBase64);
        setNow(t0 + 10);
        await other.postDelta('BBBB'); // another space in between
        const id2 = await laptop.postDelta(vectors.seal.sealedBase64);
        setNow(t0 + 20);
        const id3 = await space.postDelta('CCCC');
        expect(id1).toBeGreaterThan(0);
        expect(id2).toBeGreaterThan(id1);
        expect(id3).toBeGreaterThan(id2);

        const page = await space.batches('?after=0');
        expect(page).toEqual({
            batches: [
                { id: id1, device: space.device, kind: 'delta', blob: vectors.batch.sealedBase64, at: t0 },
                { id: id2, device: laptop.device, kind: 'delta', blob: vectors.seal.sealedBase64, at: t0 + 10 },
                { id: id3, device: space.device, kind: 'delta', blob: 'CCCC', at: t0 + 20 },
            ],
            more: false,
            oldest: id1,
            last: id3,
            snapshot: null,
        });
        expect(await space.bytes()).toBe(vectors.batch.sealedBase64.length + vectors.seal.sealedBase64.length + 4);
        expect(await other.bytes()).toBe(4);
    });

    it('answers JSON with CORS', async () => {
        const space = await newSpace();
        const res = await space.call('POST', '/batches', { body: { kind: 'delta', blob: 'AAAA' } });
        expect(res.status).toBe(200);
        expect(res.headers.get('Access-Control-Allow-Origin')).toBe('*');
        expect(res.headers.get('Content-Type')).toMatch(/^application\/json/);
        expect(Object.keys(await res.json())).toEqual(['id']);
    });

    it('refuses malformed bodies with 400 bad_request', async () => {
        const space = await newSpace();
        const bad = [
            'not json',
            '[]',
            'null',
            '"delta"',
            { blob: 'AAAA' },
            { kind: 'other', blob: 'AAAA' },
            { kind: 'DELTA', blob: 'AAAA' },
            { kind: 'delta' },
            { kind: 'delta', blob: '' },
            { kind: 'delta', blob: 1234 },
            { kind: 'delta', blob: ['AAAA'] },
        ];
        for (const body of bad) {
            await expectError(await space.call('POST', '/batches', { body }), 400, 'bad_request');
        }
        await expectError(await space.call('POST', '/batches'), 400, 'bad_request');
        expect(await space.bytes()).toBe(0);
    });

    it('takes a blob of 1,500,000 characters and refuses a longer one (413 too_large)', async () => {
        const space = await newSpace();
        const id = await space.postDelta('A'.repeat(MAX_BLOB));
        expect(id).toBeGreaterThan(0);
        await expectError(
            await space.call('POST', '/batches', { body: { kind: 'delta', blob: 'A'.repeat(MAX_BLOB + 1) } }),
            413,
            'too_large',
        );
        // A body longer than any valid batch is refused before it is read.
        await expectError(
            await space.call('POST', '/batches', { body: `{"kind":"delta","blob":"${'A'.repeat(MAX_BATCH_BODY)}"}` }),
            413,
            'too_large',
        );
        await expectError(
            await space.call('POST', '/batches', {
                body: '{"kind":"delta","blob":"AAAA"}',
                headers: { 'Content-Length': String(MAX_BATCH_BODY + 1) },
            }),
            413,
            'too_large',
        );
        expect(await space.bytes()).toBe(MAX_BLOB);
    });

    it('refuses a batch that would take the space over 50 MB (507 space_full)', async () => {
        const space = await newSpace();
        await space.postDelta('AAAA');
        // Stand in for 50 MB of earlier batches.
        await env.DB.prepare('UPDATE spaces SET bytes = ?2 WHERE id = ?1').bind(space.spaceId, MAX_SPACE_BYTES - 10).run();
        await expectError(
            await space.call('POST', '/batches', { body: { kind: 'delta', blob: 'A'.repeat(11) } }),
            507,
            'space_full',
        );
        await space.postDelta('A'.repeat(10));
        expect(await space.bytes()).toBe(MAX_SPACE_BYTES);
        await expectError(await space.call('POST', '/batches', { body: { kind: 'delta', blob: 'A' } }), 507, 'space_full');
        const page = await space.batches();
        expect(page.batches.map((b) => b.blob)).toEqual(['AAAA', 'A'.repeat(10)]);
    });

    it('lets only what fits through when deltas arrive at the same time', async () => {
        const space = await newSpace();
        const laptop = space.as(randomId());
        await env.DB.prepare('UPDATE spaces SET bytes = ?2 WHERE id = ?1').bind(space.spaceId, MAX_SPACE_BYTES - 25).run();
        const sends = [];
        for (let i = 0; i < 5; i++) {
            const from = i % 2 ? laptop : space;
            sends.push(from.call('POST', '/batches', { body: { kind: 'delta', blob: `${i}`.repeat(10) } }));
        }
        const statuses = (await Promise.all(sends)).map((r) => r.status);
        expect(statuses.filter((s) => s === 200)).toHaveLength(2);
        expect(statuses.filter((s) => s === 507)).toHaveLength(3);
        expect(await space.bytes()).toBe(MAX_SPACE_BYTES - 5);
        expect((await space.batches()).batches).toHaveLength(2);
    });

    it(`refuses a batch that would take the whole post box over ${MAX_TOTAL_BYTES} (507 space_full)`, async () => {
        const space = await newSpace();
        await space.postDelta('AAAA');
        // Stand in for other spaces' batches: the post box is 10 characters short of full.
        const offset = MAX_TOTAL_BYTES - 10 - (await totalBytes());
        await env.DB.prepare('UPDATE totals SET bytes = bytes + ?1 WHERE id = 1').bind(offset).run();
        try {
            await expectError(await space.call('POST', '/batches', { body: { kind: 'delta', blob: 'B'.repeat(11) } }), 507, 'space_full');
            await space.postDelta('B'.repeat(10));
            expect(await totalBytes()).toBe(MAX_TOTAL_BYTES);
            await expectError(await space.call('POST', '/batches', { body: { kind: 'delta', blob: 'C' } }), 507, 'space_full');
            // Another space is refused too.
            const other = await newSpace();
            await expectError(await other.call('POST', '/batches', { body: { kind: 'delta', blob: 'D' } }), 507, 'space_full');
            // A snapshot that replaces at least as much as it adds still fits, and makes room.
            const last = (await space.batches()).batches.at(-1).id;
            await space.postPart({ blob: 'S'.repeat(12), group: 'room', part: 0, parts: 1, base: last });
            expect(await totalBytes()).toBe(MAX_TOTAL_BYTES - 2);
            await space.postDelta('EE');
            expect((await space.batches()).batches.map((b) => b.blob)).toEqual(['EE']);
        } finally {
            await env.DB.prepare('UPDATE totals SET bytes = bytes - ?1 WHERE id = 1').bind(offset).run();
        }
    });

    it('keeps the post box total equal to the sum of the spaces', async () => {
        const a = await newSpace();
        const b = await newSpace();
        await a.postDelta('a'.repeat(100));
        const b1 = await b.postDelta('b'.repeat(50));
        await b.postPart({ blob: 'snap', group: 'g', part: 0, parts: 1, base: b1 });
        const sums = await env.DB.prepare('SELECT COALESCE(SUM(bytes), 0) AS n FROM spaces').first();
        expect(await totalBytes()).toBe(sums.n);
        expect(await a.bytes()).toBe(100);
        expect(await b.bytes()).toBe(4);
    });
});

async function totalBytes() {
    return (await env.DB.prepare('SELECT bytes FROM totals WHERE id = 1').first()).bytes;
}

describe('GET /v1/spaces/{spaceId}/batches', () => {
    it('pages in id order after the cursor', async () => {
        const space = await newSpace();
        const ids = [];
        for (let i = 0; i < 5; i++) ids.push(await space.postDelta(`B${i}`));

        let page = await space.batches('?after=0&limit=2');
        expect(page.batches.map((b) => b.id)).toEqual(ids.slice(0, 2));
        expect(page.more).toBe(true);
        page = await space.batches(`?after=${ids[1]}&limit=2`);
        expect(page.batches.map((b) => b.blob)).toEqual(['B2', 'B3']);
        expect(page.more).toBe(true);
        page = await space.batches(`?after=${ids[3]}&limit=2`);
        expect(page.batches.map((b) => b.id)).toEqual([ids[4]]);
        expect(page.more).toBe(false);
        page = await space.batches(`?after=${ids[4]}`);
        expect(page).toEqual({ batches: [], more: false, oldest: ids[0], last: ids[4], snapshot: null });
        // A cursor between ids works too.
        page = await space.batches(`?after=${ids[2] - 1}&limit=1`);
        expect(page.batches.map((b) => b.id)).toEqual([ids[2]]);
    });

    it('an empty space has no oldest delta, and its last counts other spaces', async () => {
        const elsewhere = await (await newSpace()).postDelta('elsewhere');
        const space = await newSpace();
        expect(await space.batches()).toEqual({ batches: [], more: false, oldest: null, last: elsewhere, snapshot: null });
    });

    it('sends 100 by default and at most 200', async () => {
        const space = await newSpace();
        // Rows written directly: 201 requests would only slow the test down.
        const insert = env.DB.prepare(
            "INSERT INTO batches (space, device, kind, blob, size, at) VALUES (?1, ?2, 'delta', ?3, 4, 0)",
        );
        await env.DB.batch(Array.from({ length: PAGE_MAX + 1 }, (_, i) => insert.bind(space.spaceId, space.device, `D${String(i).padStart(3, '0')}`)));
        let page = await space.batches();
        expect(page.batches).toHaveLength(PAGE_DEFAULT);
        expect(page.more).toBe(true);
        page = await space.batches(`?limit=${PAGE_MAX}`);
        expect(page.batches).toHaveLength(PAGE_MAX);
        expect(page.batches[PAGE_MAX - 1].blob).toBe('D199');
        expect(page.more).toBe(true);
        page = await space.batches(`?after=${page.batches[PAGE_MAX - 1].id}&limit=${PAGE_MAX}`);
        expect(page.batches.map((b) => b.blob)).toEqual(['D200']);
        expect(page.more).toBe(false);
    });

    it('refuses malformed after and limit (400 bad_request)', async () => {
        const space = await newSpace();
        for (const q of ['?limit=0', `?limit=${PAGE_MAX + 1}`, '?limit=abc', '?limit=-1', '?limit=1.5', '?limit=',
            '?after=-1', '?after=x', '?after=1e3', '?after=99999999999999999']) {
            await expectError(await space.call('GET', `/batches${q}`), 400, 'bad_request');
        }
    });

    it('keeps an answer to about 4 MB of blobs, but always sends at least one', async () => {
        const space = await newSpace();
        const big = 'A'.repeat(MAX_BLOB);
        const ids = [];
        for (let i = 0; i < 3; i++) ids.push(await space.postDelta(big));
        ids.push(await space.postDelta('small'));
        expect(2 * MAX_BLOB).toBeLessThanOrEqual(PAGE_BUDGET);
        expect(3 * MAX_BLOB).toBeGreaterThan(PAGE_BUDGET);

        let page = await space.batches('?after=0&limit=200');
        expect(page.batches.map((b) => b.id)).toEqual(ids.slice(0, 2));
        expect(page.more).toBe(true);
        page = await space.batches(`?after=${ids[1]}&limit=200`);
        expect(page.batches.map((b) => b.id)).toEqual(ids.slice(2, 4));
        expect(page.more).toBe(false);
        page = await space.batches(`?after=${ids[1]}&limit=1`);
        expect(page.batches.map((b) => b.id)).toEqual([ids[2]]);
        expect(page.more).toBe(true);
    });

    it('returns only deltas of this space', async () => {
        const a = await newSpace();
        const b = await newSpace();
        await a.postDelta('A1');
        await b.postDelta('B1');
        await a.postDelta('A2');
        const page = await a.batches();
        expect(page.batches.map((x) => x.blob)).toEqual(['A1', 'A2']);
    });
});

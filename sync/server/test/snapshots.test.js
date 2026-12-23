// Snapshot groups (SPEC sections 4 and 5): parts in any order, completion, compaction of
// deltas and older groups, the oldest/snapshot fields, and GET /snapshot.
import { describe, expect, it } from 'vitest';
import vectors from '../../test-vectors.json';
import { MAX_PARTS, MAX_SPACE_BYTES } from '../src/limits.js';
import { env, expectError, newSpace, randomId, setNow } from './helpers.js';

async function getSnapshot(space) {
    const res = await space.call('GET', '/snapshot');
    expect(res.status).toBe(200);
    expect(res.headers.get('Access-Control-Allow-Origin')).toBe('*');
    return res.json();
}

async function groupRows(space, group) {
    const r = await env.DB.prepare('SELECT part FROM batches WHERE space = ?1 AND grp = ?2 ORDER BY part')
        .bind(space.spaceId, group)
        .all();
    return r.results.map((x) => x.part);
}

async function actualBytes(space) {
    const r = await env.DB.prepare('SELECT COALESCE(SUM(size), 0) AS n FROM batches WHERE space = ?1').bind(space.spaceId).first();
    return r.n;
}

describe('snapshot groups', () => {
    it('complete when every part is there, in any order; then old deltas go', async () => {
        const space = await newSpace();
        const laptop = space.as(randomId());
        const d = [];
        for (let i = 0; i < 4; i++) d.push(await space.postDelta(`delta${i}`));
        const base = d[1];
        const group = randomId(12);
        const blobs = ['part-zero', vectors.seal.sealedBase64, 'part-two'];

        const id2 = await laptop.postPart({ blob: blobs[2], group, part: 2, parts: 3, base });
        const id0 = await laptop.postPart({ blob: blobs[0], group, part: 0, parts: 3, base });
        expect(id0).toBeGreaterThan(id2);
        expect(id2).toBeGreaterThan(d[3]);

        // Not complete yet: nothing is offered and no delta is gone.
        await expectError(await space.call('GET', '/snapshot'), 404, 'no_snapshot');
        let page = await space.batches();
        expect(page.snapshot).toBeNull();
        expect(page.oldest).toBe(d[0]);
        expect(page.batches.map((b) => b.id)).toEqual(d); // snapshot parts are never listed as batches

        await laptop.postPart({ blob: blobs[1], group, part: 1, parts: 3, base });

        page = await space.batches('?after=0');
        expect(page.batches.map((b) => b.blob)).toEqual(['delta2', 'delta3']);
        expect(page.oldest).toBe(d[2]);
        expect(page.snapshot).toEqual({ group, base, parts: 3 });

        expect(await getSnapshot(space)).toEqual({
            group,
            base,
            parts: blobs.map((blob, part) => ({ part, device: laptop.device, blob })),
        });
        expect(await space.bytes()).toBe('delta2delta3'.length + blobs.join('').length);
        expect(await space.bytes()).toBe(await actualBytes(space));
    });

    it('a one-part snapshot completes at once', async () => {
        const space = await newSpace();
        const d1 = await space.postDelta('one');
        const group = randomId(16);
        const p0 = await space.postPart({ blob: vectors.batch.sealedBase64, group, part: 0, parts: 1, base: d1 });
        const page = await space.batches();
        expect(page).toEqual({ batches: [], more: false, oldest: null, last: p0, snapshot: { group, base: d1, parts: 1 } });
        const snap = await getSnapshot(space);
        expect(snap.parts).toEqual([{ part: 0, device: space.device, blob: vectors.batch.sealedBase64 }]);
    });

    it('base 0 (nothing pulled yet) keeps every delta', async () => {
        const space = await newSpace();
        const d1 = await space.postDelta('kept');
        await space.postPart({ blob: 'S', group: 'g0', part: 0, parts: 1, base: 0 });
        const page = await space.batches();
        expect(page.batches.map((b) => b.id)).toEqual([d1]);
        expect(page.snapshot).toEqual({ group: 'g0', base: 0, parts: 1 });
    });

    it('a part sent again answers the stored id and stores nothing new', async () => {
        const space = await newSpace();
        const d1 = await space.postDelta('x');
        const fields = { blob: 'part0', group: 'again', part: 0, parts: 2, base: d1 };
        const first = await space.postPart(fields);
        const bytes = await space.bytes();
        expect(await space.postPart({ ...fields, blob: 'resealed' })).toBe(first);
        expect(await space.bytes()).toBe(bytes);
        expect(await groupRows(space, 'again')).toEqual([0]);
        await space.postPart({ ...fields, part: 1, blob: 'part1' });
        // After completion too.
        expect(await space.postPart(fields)).toBe(first);
        expect((await getSnapshot(space)).parts.map((p) => p.blob)).toEqual(['part0', 'part1']);
    });

    it('a part sent again completes the group when completing failed the first time', async () => {
        const space = await newSpace();
        const d1 = await space.postDelta('covered');
        const d2 = await space.postDelta('newer');
        // Every part stored, the group never marked complete: what a failed completion leaves.
        const insert = env.DB.prepare(
            "INSERT INTO batches (space, device, kind, blob, size, at, grp, part, parts, base) VALUES (?1, ?2, 'snapshot', ?3, ?4, 0, 'stuck', ?5, 2, ?6)",
        );
        await env.DB.batch([
            env.DB.prepare("INSERT INTO snapshots (space, grp, base, parts, complete, created) VALUES (?1, 'stuck', ?2, 2, 0, 0)")
                .bind(space.spaceId, d1),
            insert.bind(space.spaceId, space.device, 'p0', 2, 0, d1),
            insert.bind(space.spaceId, space.device, 'p1', 2, 1, d1),
        ]);
        expect((await space.batches()).snapshot).toBeNull();

        const stored = await env.DB.prepare("SELECT id FROM batches WHERE space = ?1 AND grp = 'stuck' AND part = 1")
            .bind(space.spaceId)
            .first();
        expect(await space.postPart({ blob: 'p1', group: 'stuck', part: 1, parts: 2, base: d1 })).toBe(stored.id);

        const page = await space.batches();
        expect(page.snapshot).toEqual({ group: 'stuck', base: d1, parts: 2 });
        expect(page.batches.map((b) => b.id)).toEqual([d2]);
        expect((await getSnapshot(space)).parts.map((p) => p.blob)).toEqual(['p0', 'p1']);
        expect(await space.bytes()).toBe(await actualBytes(space));
    });

    it('the last part arriving twice at once completes the group once', async () => {
        const space = await newSpace();
        const d1 = await space.postDelta('d1');
        await space.postPart({ blob: 'first', group: 'twice', part: 0, parts: 2, base: d1 });
        const last = { blob: 'second', group: 'twice', part: 1, parts: 2, base: d1 };
        const answers = await Promise.all([space.postSnapshot(last), space.postSnapshot(last), space.postSnapshot(last)]);
        expect(answers.map((r) => r.status)).toEqual([200, 200, 200]);
        const ids = await Promise.all(answers.map((r) => r.json()));
        expect(new Set(ids.map((x) => x.id)).size).toBe(1);
        expect(await groupRows(space, 'twice')).toEqual([0, 1]);
        const page = await space.batches();
        expect(page.snapshot).toEqual({ group: 'twice', base: d1, parts: 2 });
        expect(page.batches).toEqual([]);
        expect(await space.bytes()).toBe('firstsecond'.length);
    });

    it('parts arriving at the same time: only what fits is stored, a refused one leaves no group behind', async () => {
        const space = await newSpace();
        await env.DB.prepare('UPDATE spaces SET bytes = ?2 WHERE id = ?1').bind(space.spaceId, MAX_SPACE_BYTES - 15).run();
        const groups = ['g0', 'g1', 'g2'];
        const answers = await Promise.all(
            groups.map((group) => space.postSnapshot({ blob: 'S'.repeat(10), group, part: 0, parts: 2, base: 0 })),
        );
        const statuses = answers.map((r) => r.status);
        expect(statuses.filter((s) => s === 200)).toHaveLength(1);
        expect(statuses.filter((s) => s === 507)).toHaveLength(2);
        const rows = await env.DB.prepare('SELECT grp FROM snapshots WHERE space = ?1').bind(space.spaceId).all();
        expect(rows.results.map((r) => r.grp)).toEqual([groups[statuses.indexOf(200)]]);
        expect(await space.bytes()).toBe(MAX_SPACE_BYTES - 5);
    });

    it('refuses malformed snapshot fields (400 bad_request)', async () => {
        const space = await newSpace();
        const d1 = await space.postDelta('x');
        const ok = { blob: 'P', group: 'grp', part: 0, parts: 2, base: d1 };
        const bad = [
            { group: undefined },
            { group: '' },
            { group: 'has space' },
            { group: 'a'.repeat(65) },
            { group: 12 },
            { part: undefined },
            { part: -1 },
            { part: 2 },
            { part: 0.5 },
            { part: '0' },
            { parts: 0 },
            { parts: undefined },
            { base: undefined },
            { base: -1 },
            { base: 1.5 },
            { base: String(d1) },
            { base: d1 + 1000000 }, // above every id given out: no device can have that cursor
        ];
        for (const change of bad) {
            await expectError(await space.postSnapshot({ ...ok, ...change }), 400, 'bad_request');
        }
        // More parts than a snapshot download can carry (MAX_PARTS): too large.
        await expectError(await space.postSnapshot({ ...ok, parts: MAX_PARTS + 1 }), 413, 'too_large');
        await space.postPart(ok);
        // The group's parts and base cannot change later.
        await expectError(await space.postSnapshot({ ...ok, part: 1, parts: 3 }), 400, 'bad_request');
        await expectError(await space.postSnapshot({ ...ok, part: 1, base: 0 }), 400, 'bad_request');
        expect(await groupRows(space, 'grp')).toEqual([0]);
    });

    it('a newer snapshot replaces the older one', async () => {
        const space = await newSpace();
        const d1 = await space.postDelta('d1');
        await space.postPart({ blob: 'old', group: 'g1', part: 0, parts: 1, base: d1 });
        const d2 = await space.postDelta('d2');
        const d3 = await space.postDelta('d3');
        await space.postPart({ blob: 'new-a', group: 'g2', part: 0, parts: 2, base: d2 });
        // Until g2 is complete, g1 is still the snapshot.
        expect((await space.batches()).snapshot).toEqual({ group: 'g1', base: d1, parts: 1 });
        await space.postPart({ blob: 'new-b', group: 'g2', part: 1, parts: 2, base: d2 });

        const page = await space.batches();
        expect(page.snapshot).toEqual({ group: 'g2', base: d2, parts: 2 });
        expect(page.batches.map((b) => b.id)).toEqual([d3]);
        expect(page.oldest).toBe(d3);
        expect(await groupRows(space, 'g1')).toEqual([]);
        const groups = await env.DB.prepare('SELECT grp FROM snapshots WHERE space = ?1').bind(space.spaceId).all();
        expect(groups.results.map((g) => g.grp)).toEqual(['g2']);
        expect((await getSnapshot(space)).parts.map((p) => p.blob)).toEqual(['new-a', 'new-b']);
        expect(await space.bytes()).toBe('d3new-anew-b'.length);
    });

    it('a snapshot finished late with a smaller base is dropped', async () => {
        const space = await newSpace();
        const slow = space.as(randomId());
        const d1 = await space.postDelta('d1');
        const d2 = await space.postDelta('d2');
        await slow.postPart({ blob: 'slow-0', group: 'slow', part: 0, parts: 2, base: d1 });
        await space.postPart({ blob: 'fast', group: 'fast', part: 0, parts: 1, base: d2 });
        // The slow group (base d1) was unfinished and older than the new snapshot: deleted.
        expect(await groupRows(space, 'slow')).toEqual([]);
        // Its last part arrives: the group is incomplete again, so it is kept...
        const late = await slow.postPart({ blob: 'slow-1', group: 'slow', part: 1, parts: 2, base: d1 });
        expect(late).toBeGreaterThan(0);
        // ...and when it does complete it is out of date and dropped.
        await slow.postPart({ blob: 'slow-0', group: 'slow', part: 0, parts: 2, base: d1 });
        expect(await groupRows(space, 'slow')).toEqual([]);
        const page = await space.batches();
        expect(page.snapshot).toEqual({ group: 'fast', base: d2, parts: 1 });
        expect((await getSnapshot(space)).parts.map((p) => p.blob)).toEqual(['fast']);
        expect(await space.bytes()).toBe('fast'.length);
    });

    it('an unfinished group with a base at least as large survives another group completing', async () => {
        const space = await newSpace();
        const d1 = await space.postDelta('d1');
        const d2 = await space.postDelta('d2');
        await space.postPart({ blob: 'ahead-0', group: 'ahead', part: 0, parts: 2, base: d2 });
        await space.postPart({ blob: 'done', group: 'done', part: 0, parts: 1, base: d1 });
        expect(await groupRows(space, 'ahead')).toEqual([0]);
        expect((await space.batches()).snapshot).toEqual({ group: 'done', base: d1, parts: 1 });
        await space.postPart({ blob: 'ahead-1', group: 'ahead', part: 1, parts: 2, base: d2 });
        const page = await space.batches();
        expect(page.snapshot).toEqual({ group: 'ahead', base: d2, parts: 2 });
        expect(page.batches).toEqual([]);
        expect(await groupRows(space, 'done')).toEqual([]);
    });

    it('can be stored when deltas filled the space, since it frees them', async () => {
        const space = await newSpace();
        const deltas = [];
        for (let i = 0; i < 3; i++) deltas.push(await space.postDelta('D'.repeat(1000)));
        // Stand in for a space filled by deltas.
        await env.DB.prepare('UPDATE spaces SET bytes = ?2 WHERE id = ?1').bind(space.spaceId, MAX_SPACE_BYTES - 5).run();
        await expectError(await space.call('POST', '/batches', { body: { kind: 'delta', blob: 'A'.repeat(10) } }), 507, 'space_full');
        // A snapshot that frees nothing does not fit either.
        await expectError(
            await space.postSnapshot({ blob: 'S'.repeat(2000), group: 'none', part: 0, parts: 1, base: 0 }),
            507,
            'space_full',
        );
        // One that replaces the three deltas does.
        await space.postPart({ blob: 'S'.repeat(2000), group: 'frees', part: 0, parts: 1, base: deltas[2] });
        expect(await space.bytes()).toBe(2000);
        expect((await space.batches()).batches).toEqual([]);
        await space.postDelta('fits again');
    });

    it('never touches other spaces', async () => {
        const a = await newSpace();
        const b = await newSpace();
        const b1 = await b.postDelta('b1');
        const a1 = await a.postDelta('a1');
        await a.postPart({ blob: 'A', group: 'same', part: 0, parts: 1, base: a1 });
        expect((await b.batches()).batches.map((x) => x.id)).toEqual([b1]);
        await expectError(await b.call('GET', '/snapshot'), 404, 'no_snapshot');
        // Group ids are per space.
        await b.postPart({ blob: 'B', group: 'same', part: 0, parts: 1, base: 0 });
        expect((await getSnapshot(a)).parts[0].blob).toBe('A');
        expect((await getSnapshot(b)).parts[0].blob).toBe('B');
    });
});

describe('GET /v1/spaces/{spaceId}/snapshot', () => {
    it('404 no_snapshot when there is none', async () => {
        const space = await newSpace();
        await expectError(await space.call('GET', '/snapshot'), 404, 'no_snapshot');
    });

    it('sends a large snapshot part by part', async () => {
        const space = await newSpace();
        const d1 = await space.postDelta('x');
        const parts = MAX_PARTS;
        const blobs = Array.from({ length: parts }, (_, i) => String.fromCharCode(65 + i).repeat(1_400_000));
        for (const part of [3, 1, 0, 2]) {
            await space.postPart({ blob: blobs[part], group: 'large', part, parts, base: d1 });
        }
        const snap = await getSnapshot(space);
        expect(snap.group).toBe('large');
        expect(snap.base).toBe(d1);
        expect(snap.parts.map((p) => p.part)).toEqual([0, 1, 2, 3]);
        expect(snap.parts.every((p, i) => p.blob === blobs[i] && p.device === space.device)).toBe(true);
    });

    it('updates the caller\'s last seen time', async () => {
        const t0 = Date.UTC(2027, 4, 1);
        setNow(t0);
        const space = await newSpace();
        await space.postPart({ blob: 'S', group: 'g', part: 0, parts: 1, base: 0 });
        const reader = space.as(randomId());
        setNow(t0 + 777);
        await getSnapshot(reader);
        const row = await env.DB.prepare('SELECT first, last FROM devices WHERE space = ?1 AND device = ?2')
            .bind(space.spaceId, reader.device)
            .first();
        expect(row).toEqual({ first: t0 + 777, last: t0 + 777 });
    });
});

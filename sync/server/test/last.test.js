// `last` in GET batches answers (SPEC sections 5 and 7): the highest batch id the post box has
// ever given out, in any space. A device whose cursor is above it is talking to a post box that
// lost its database or was restored from an older copy, and starts again from 0.
//
// The tests of this file share one database and run in order: the first needs a post box that
// has given out no id yet (each test file starts from a fresh database, test/setup.js), and the
// last two turn the id counter back, as a restored copy would.
import { describe, expect, it } from 'vitest';
import { DAY_MS, INACTIVE_SPACE_MS, STALE_GROUP_MS } from '../src/limits.js';
import { call, env, expectError, newSpace, randomId, runCron, setNow } from './helpers.js';

const one = async (sql, ...args) => (await env.DB.prepare(sql).bind(...args).first()).n;
/** The largest id still stored in any space (deletions lower it; `last` must not follow). */
const maxStored = () => one('SELECT COALESCE(MAX(id), 0) AS n FROM batches');
const spaceExists = async (spaceId) => (await one('SELECT COUNT(*) AS n FROM spaces WHERE id = ?1', spaceId)) > 0;

/**
 * What a post box restored from an older copy holds: the rows given out after `copied` are
 * gone and SQLite's counter is where it was when the copy was taken.
 */
const restoreCopy = (copied) => env.DB.batch([
    env.DB.prepare('DELETE FROM batches WHERE id > ?1').bind(copied),
    env.DB.prepare("UPDATE sqlite_sequence SET seq = ?1 WHERE name = 'batches'").bind(copied),
    env.DB.prepare('UPDATE spaces SET bytes = (SELECT COALESCE(SUM(size), 0) FROM batches WHERE space = spaces.id)'),
]);

describe('last in GET /v1/spaces/{spaceId}/batches', () => {
    it('is 0 before the post box has given out any id, and refused batches give none out', async () => {
        // A fresh database: no batch stored, and SQLite's counter has no row for the table yet.
        expect(await one("SELECT COUNT(*) AS n FROM sqlite_sequence WHERE name = 'batches'")).toBe(0);
        const space = await newSpace();
        expect(await space.batches()).toEqual({ batches: [], more: false, oldest: null, last: 0, snapshot: null });

        await expectError(await space.call('POST', '/batches', { body: { kind: 'delta' } }), 400, 'bad_request');
        // No cursor can be above the highest id given out, so no snapshot base can either.
        await expectError(await space.postSnapshot({ blob: 'S', group: 'g', part: 0, parts: 1, base: 1 }), 400, 'bad_request');
        const page = await space.batches('?after=0');
        expect(page.last).toBe(0);
        expect(page.batches).toEqual([]);
    });

    it('is the highest id given out in any space, whichever space asks', async () => {
        const a = await newSpace();
        const b = await newSpace();
        const c = await newSpace();
        const a1 = await a.postDelta('a1');
        const b1 = await b.postDelta('b1');
        for (const s of [a, b, c]) expect((await s.batches()).last).toBe(b1);

        // An unfinished snapshot part counts too, though it is never listed as a batch.
        const c0 = await c.postPart({ blob: 'c-part0', group: 'cg', part: 0, parts: 2, base: 0 });
        for (const s of [a, b, c]) expect((await s.batches()).last).toBe(c0);

        // A page cut short by `limit` still names the highest id, not the page's own last one.
        const a2 = await a.postDelta('a2');
        const a3 = await a.postDelta('a3');
        let page = await a.batches('?after=0&limit=1');
        expect(page.batches.map((x) => x.id)).toEqual([a1]);
        expect(page.more).toBe(true);
        expect(page.last).toBe(a3);

        // A complete snapshot: `last` is at least its base and every id sent.
        const s0 = await a.postPart({ blob: 'a-snap', group: 'ag', part: 0, parts: 1, base: a2 });
        page = await a.batches('?after=0');
        expect(page).toEqual({
            batches: [{ id: a3, device: a.device, kind: 'delta', blob: 'a3', at: expect.any(Number) }],
            more: false,
            oldest: a3,
            last: s0,
            snapshot: { group: 'ag', base: a2, parts: 1 },
        });

        // A cursor equal to `last` is up to date: nothing to send, nothing wrong.
        page = await b.batches(`?after=${s0}`);
        expect(page).toEqual({ batches: [], more: false, oldest: b1, last: s0, snapshot: null });

        // The other group completes in its own space.
        const c1 = await c.postPart({ blob: 'c-part1', group: 'cg', part: 1, parts: 2, base: 0 });
        expect(c1).toBeGreaterThan(s0);
        for (const s of [a, b, c]) expect((await s.batches()).last).toBe(c1);
    });

    it('stays when the newest rows were deleted (a dropped snapshot, an abandoned one)', async () => {
        const t0 = Date.now();
        setNow(t0);
        const space = await newSpace();
        const slow = space.as(randomId());
        const d1 = await space.postDelta('d1');
        const d2 = await space.postDelta('d2');
        const fast = await space.postPart({ blob: 'fast', group: 'fast', part: 0, parts: 1, base: d2 });
        // A snapshot with a smaller base completes after it and is dropped at once, with the
        // newest row of the post box.
        const late = await slow.postPart({ blob: 'late', group: 'late', part: 0, parts: 1, base: d1 });
        expect(late).toBeGreaterThan(fast);
        expect(await maxStored()).toBe(fast);
        expect(await space.batches()).toEqual({
            batches: [],
            more: false,
            oldest: null,
            last: late,
            snapshot: { group: 'fast', base: d2, parts: 1 },
        });

        // An unfinished group's part, the newest row again, is deleted by the daily clean-up.
        const abandoned = await slow.postPart({ blob: 'abandoned', group: 'abandoned', part: 0, parts: 2, base: fast });
        const t1 = t0 + STALE_GROUP_MS + 60_000;
        setNow(t1);
        await runCron(t1);
        expect(await one("SELECT COUNT(*) AS n FROM batches WHERE grp = 'abandoned'")).toBe(0);
        expect(await maxStored()).toBe(fast);
        expect((await space.batches()).last).toBe(abandoned);
        // The next id is still above every id given out.
        expect(await space.postDelta('next')).toBeGreaterThan(abandoned);
    });

    it('keeps growing after a space was deleted and made again', async () => {
        // Later than anything the tests above did, so their spaces are idle too.
        const t0 = Date.now() + 2 * DAY_MS;
        setNow(t0);
        const gone = await newSpace();
        const kept = await newSpace();
        const k1 = await kept.postDelta('kept');
        await gone.postDelta('g1');
        const g2 = await gone.postDelta('g2'); // the highest id, in the space that goes

        // Only `kept` is used again before the clean-up deletes idle spaces.
        setNow(t0 + INACTIVE_SPACE_MS - DAY_MS);
        expect((await kept.batches()).last).toBe(g2);
        const t1 = t0 + INACTIVE_SPACE_MS + 60_000;
        setNow(t1);
        for (let i = 0; i < 5 && (await spaceExists(gone.spaceId)); i++) await runCron(t1);
        expect(await spaceExists(gone.spaceId)).toBe(false);
        expect(await maxStored()).toBeLessThan(g2);

        let page = await kept.batches();
        expect(page.batches.map((x) => x.id)).toEqual([k1]);
        expect(page.last).toBe(g2);

        // Its device gets no_space, makes the space again and starts from 0 (SPEC section 7).
        await expectError(await gone.call('GET', '/batches'), 404, 'no_space');
        expect((await call('PUT', `/v1/spaces/${gone.spaceId}`, { token: gone.token, device: gone.device, body: {} })).status).toBe(201);
        expect(await gone.batches()).toEqual({ batches: [], more: false, oldest: null, last: g2, snapshot: null });
        const g3 = await gone.postDelta('again');
        expect(g3).toBeGreaterThan(g2);
        page = await gone.batches('?after=0');
        expect(page.batches.map((x) => x.blob)).toEqual(['again']);
        expect(page.last).toBe(g3);
        // Another space's device, its cursor at its own k1, sees the new id as `last` too.
        page = await kept.batches(`?after=${k1}`);
        expect(page.batches).toEqual([]);
        expect(page.last).toBe(g3);
    });

    // The tests from here on turn the id counter back: keep them the last of the file.
    it('falls below a device\'s cursor when the post box is restored from an older copy', async () => {
        const space = await newSpace();
        const copied = await space.postDelta('in the copy');
        await space.postDelta('lost 1');
        const cursor = await space.postDelta('lost 2'); // a device pulled up to here

        await restoreCopy(copied);

        let page = await space.batches(`?after=${cursor}`);
        expect(page).toEqual({ batches: [], more: false, oldest: copied, last: copied, snapshot: null });
        expect(page.last).toBeLessThan(cursor); // what tells the device to start again from 0

        // New batches get ids the device has already passed; only `last` shows them.
        const next = await space.as(randomId()).postDelta('after the restore');
        expect(next).toBeLessThanOrEqual(cursor);
        page = await space.batches(`?after=${cursor}`);
        expect(page.batches).toEqual([]);
        expect(page.last).toBe(next);
        // Starting again from 0, the device gets everything the post box holds.
        page = await space.batches('?after=0');
        expect(page.batches.map((x) => x.blob)).toEqual(['in the copy', 'after the restore']);
        expect(page.last).toBe(next);
    });

    // What SPEC section 7's cursor check cannot see: every run pulls before it pushes, so the ids
    // of a device's last push are above its cursor. A copy taken between that pull and that push
    // loses the push while the cursor stays at or below `last`; only the id the POST was
    // answered with is above it, and only until the post box gives that id out again.
    it('falls below the id a lost POST was answered with, though no cursor is above it', async () => {
        const phone = await newSpace();
        const laptop = phone.as(randomId());
        const p1 = await phone.postDelta('phone 1');
        let page = await laptop.batches('?after=0');
        expect(page.batches.map((x) => x.id)).toEqual([p1]);
        const cursor = p1; // the laptop's cursor after its pull; the copy is taken here
        const pushed = await laptop.postDelta('laptop 1'); // answered, so the laptop marks it clean
        expect(pushed).toBeGreaterThan(cursor);

        await restoreCopy(p1);

        page = await laptop.batches(`?after=${cursor}`);
        expect(page).toEqual({ batches: [], more: false, oldest: p1, last: p1, snapshot: null });
        expect(page.last).toBeGreaterThanOrEqual(cursor); // the cursor shows nothing wrong
        expect(page.last).toBeLessThan(pushed); // the id of the laptop's own POST does

        // The next POST, in any space, gets the lost id again with other content, and `last`
        // is no longer below anything the laptop was told.
        const again = await phone.postDelta('phone 2');
        expect(again).toBe(pushed);
        page = await laptop.batches(`?after=${cursor}`);
        expect(page.batches.map((x) => [x.id, x.blob])).toEqual([[pushed, 'phone 2']]);
        expect(page.last).toBe(pushed);
    });
});

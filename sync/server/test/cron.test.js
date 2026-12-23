// The daily clean-up (cron trigger in wrangler.toml).
import { describe, expect, it } from 'vitest';
import {
    DAY_MS,
    INACTIVE_SPACE_MS,
    PURGE_SPACES,
    RENDEZVOUS_TTL_MS,
    RENDEZVOUS_WINDOW_MS,
    STALE_GROUP_MS,
} from '../src/limits.js';
import { addressKey } from '../src/address.js';
import { call, env, freshIp, newSpace, randomId, runCron, setNow } from './helpers.js';

const count = async (sql, ...args) => (await env.DB.prepare(sql).bind(...args).first()).n;
const totalBytes = async () => (await env.DB.prepare('SELECT bytes FROM totals WHERE id = 1').first()).bytes;

/**
 * Runs the clean-up at `ms` until no space other tests left is old and unused then; the clock
 * is put back to `back`.
 */
async function clearInactive(ms, back) {
    setNow(ms);
    const cut = ms - INACTIVE_SPACE_MS;
    const inactive = () =>
        count(
            'SELECT COUNT(*) AS n FROM spaces s WHERE created < ?1 ' +
                'AND NOT EXISTS (SELECT 1 FROM devices d WHERE d.space = s.id AND d.last >= ?1)',
            cut,
        );
    for (let i = 0; i < 100 && (await inactive()) > 0; i++) await runCron(ms);
    expect(await inactive()).toBe(0);
    setNow(back);
}

describe('scheduled clean-up', () => {
    it('drops expired rendezvous bodies, past rate windows and unfinished snapshot groups', async () => {
        const t0 = Date.UTC(2027, 9, 1, 3, 0);
        setNow(t0);
        const ip = freshIp();
        const expired = randomId();
        expect((await call('PUT', `/v1/rendezvous/${expired}`, { ip, body: { pub: 'P', blob: 'B' } })).status).toBe(201);
        expect((await call('PUT', `/v1/spaces/${randomId()}`, { token: randomId(32), ip, body: {} })).status).toBe(201);

        const space = await newSpace();
        const d1 = await space.postDelta('d1');
        await space.postPart({ blob: 'abandoned', group: 'abandoned', part: 0, parts: 2, base: d1 });
        await space.postPart({ blob: 'kept', group: 'kept', part: 0, parts: 1, base: 0 });

        // A day later: a fresh body, a fresh unfinished group and a current rate window.
        const t1 = t0 + Math.max(STALE_GROUP_MS, DAY_MS) + 60_000;
        setNow(t1);
        const fresh = randomId();
        expect((await call('PUT', `/v1/rendezvous/${fresh}`, { ip, body: { pub: 'P', blob: 'B' } })).status).toBe(201);
        await space.postPart({ blob: 'recent', group: 'recent', part: 0, parts: 2, base: d1 });
        expect(await space.bytes()).toBe('d1abandonedkeptrecent'.length);

        await runCron(t1);

        expect(await count('SELECT COUNT(*) AS n FROM rendezvous WHERE rid = ?1', expired)).toBe(0);
        expect(await count('SELECT COUNT(*) AS n FROM rendezvous WHERE rid = ?1', fresh)).toBe(1);
        const windows = await env.DB.prepare('SELECT bucket FROM rate WHERE ip = ?1').bind(addressKey(ip)).all();
        expect(windows.results.map((r) => r.bucket)).toEqual([`rdv:${Math.floor(t1 / RENDEZVOUS_WINDOW_MS)}`]);

        const groups = await env.DB.prepare('SELECT grp FROM snapshots WHERE space = ?1 ORDER BY grp').bind(space.spaceId).all();
        expect(groups.results.map((g) => g.grp)).toEqual(['kept', 'recent']);
        expect(await count("SELECT COUNT(*) AS n FROM batches WHERE space = ?1 AND grp = 'abandoned'", space.spaceId)).toBe(0);
        expect(await space.bytes()).toBe('d1keptrecent'.length);
        expect((await space.batches()).batches.map((b) => b.blob)).toEqual(['d1']);

        // The fresh body is still handed over; it goes at the next run once expired.
        setNow(t1 + RENDEZVOUS_TTL_MS + 1);
        await runCron(t1 + RENDEZVOUS_TTL_MS + 1);
        expect(await count('SELECT COUNT(*) AS n FROM rendezvous WHERE rid = ?1', fresh)).toBe(0);
    });

    it(`deletes spaces no device has used for ${INACTIVE_SPACE_MS / DAY_MS} days, with everything in them`, async () => {
        const t0 = Date.UTC(2028, 0, 10, 3, 0);
        setNow(t0);
        await clearInactive(t0 + INACTIVE_SPACE_MS + 60_000, t0);
        const idle = await newSpace();
        const d1 = await idle.postDelta('idle-delta');
        await idle.postPart({ blob: 'idle-snap', group: 'g', part: 0, parts: 1, base: d1 });
        await idle.as(randomId()).postDelta('second device');
        const kept = await newSpace();
        await kept.postDelta('kept');
        // Made with no device and never used.
        const empty = randomId();
        expect((await call('PUT', `/v1/spaces/${empty}`, { token: randomId(32), body: {} })).status).toBe(201);
        const totalBefore = await totalBytes();

        // One device of `kept` comes back the day before the clean-up.
        setNow(t0 + INACTIVE_SPACE_MS - DAY_MS);
        await kept.as(randomId()).call('GET', '/devices');
        const t1 = t0 + INACTIVE_SPACE_MS + 60_000;
        setNow(t1);
        await runCron(t1);

        for (const table of ['batches', 'snapshots', 'devices']) {
            expect(await count(`SELECT COUNT(*) AS n FROM ${table} WHERE space = ?1`, idle.spaceId)).toBe(0);
        }
        expect(await count('SELECT COUNT(*) AS n FROM spaces WHERE id IN (?1, ?2)', idle.spaceId, empty)).toBe(0);
        expect((await kept.batches()).batches.map((b) => b.blob)).toEqual(['kept']);
        const idleBytes = 'idle-snap'.length + 'second device'.length;
        expect(await totalBytes()).toBe(totalBefore - idleBytes);
        const sums = await env.DB.prepare('SELECT COALESCE(SUM(bytes), 0) AS n FROM spaces').first();
        expect(await totalBytes()).toBe(sums.n);

        // Its devices now get no_space, and the space can be made again.
        const res = await idle.call('GET', '/batches');
        expect(res.status).toBe(404);
        expect((await call('PUT', `/v1/spaces/${idle.spaceId}`, { token: idle.token, device: idle.device, body: {} })).status).toBe(201);
    });

    it(`deletes at most ${PURGE_SPACES} spaces per run`, async () => {
        const t0 = Date.UTC(2029, 0, 10, 3, 0);
        setNow(t0);
        await clearInactive(t0 + INACTIVE_SPACE_MS + 1, t0);
        const spaces = [];
        for (let i = 0; i < PURGE_SPACES + 3; i++) {
            const s = await newSpace();
            await s.postDelta(`d${i}`);
            spaces.push(s.spaceId);
        }
        const left = async () => {
            const rows = await env.DB.prepare(`SELECT id FROM spaces WHERE id IN (${spaces.map(() => '?').join(',')})`)
                .bind(...spaces)
                .all();
            return rows.results.length;
        };
        const t1 = t0 + INACTIVE_SPACE_MS + 1;
        setNow(t1);
        await runCron(t1);
        expect(await left()).toBe(3);
        const orphans = await count(
            'SELECT COUNT(*) AS n FROM batches WHERE space NOT IN (SELECT id FROM spaces)',
        );
        expect(orphans).toBe(0);
        setNow(t1 + DAY_MS);
        await runCron(t1 + DAY_MS);
        expect(await left()).toBe(0);
    });

    it('does nothing harmful on an empty database', async () => {
        setNow(Date.UTC(2027, 10, 1));
        await runCron(Date.now());
        expect((await call('GET', '/v1/health')).status).toBe(200);
    });
});

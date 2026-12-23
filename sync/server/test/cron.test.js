// The daily clean-up (cron trigger in wrangler.toml).
import { describe, expect, it } from 'vitest';
import { DAY_MS, RENDEZVOUS_TTL_MS, RENDEZVOUS_WINDOW_MS, STALE_GROUP_MS } from '../src/limits.js';
import { call, env, freshIp, newSpace, randomId, runCron, setNow } from './helpers.js';

const count = async (sql, ...args) => (await env.DB.prepare(sql).bind(...args).first()).n;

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
        const windows = await env.DB.prepare('SELECT bucket FROM rate WHERE ip = ?1').bind(ip).all();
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

    it('does nothing harmful on an empty database', async () => {
        setNow(Date.UTC(2027, 10, 1));
        await runCron(Date.now());
        expect((await call('GET', '/v1/health')).status).toBe(200);
    });
});

// The post box makes its own tables (src/schema.js): a database nobody migrated gets exactly
// what `wrangler d1 migrations apply` makes, recorded the same way; two requests at once apply
// nothing twice; src/migrations.js is migrations/ as wrangler splits it. And the home page.
import { describe, expect, it } from 'vitest';
import { MIGRATIONS } from '../src/migrations.js';
import { forgetSchemaCheck, migrate } from '../src/schema.js';
import { call, env, expectError, newSpace } from './helpers.js';

const lf = (q) => q.replace(/\r\n/g, '\n');

/** Tables, indexes and triggers with their SQL, without SQLite's and D1's own. */
async function schemaOf(db) {
    const { results } = await db
        .prepare("SELECT type, name, tbl_name, sql FROM sqlite_master WHERE name NOT LIKE 'sqlite_%' AND name NOT LIKE '_cf_%' ORDER BY type, name")
        .all();
    // Compared without layout: a Windows checkout's migrations/ has CRLF, which the tables wrangler
    // made keep in their SQL, and d1_migrations is written with other spaces and quotes there.
    return results.map((r) => ({ ...r, sql: r.sql && r.sql.replace(/"/g, '').replace(/\s+/g, ' ').trim() }));
}

/** Empties the database the way a brand-new D1 database is: no tables at all. */
async function dropAll(db) {
    const objects = await schemaOf(db);
    for (const o of objects.filter((x) => x.type === 'trigger')) await db.prepare(`DROP TRIGGER "${o.name}"`).run();
    for (const o of objects.filter((x) => x.type === 'table')) await db.prepare(`DROP TABLE "${o.name}"`).run();
    expect(await schemaOf(db)).toEqual([]);
}

const names = async (db) => (await db.prepare('SELECT name FROM d1_migrations ORDER BY id').all()).results.map((r) => r.name);

describe('the post box makes its own tables', () => {
    it('src/migrations.js is migrations/ as wrangler splits it (run npm run schema after changing a migration)', () => {
        expect(MIGRATIONS).toEqual(env.TEST_MIGRATIONS.map((m) => ({ name: m.name, queries: m.queries.map(lf) })));
    });

    it('an empty database gets what wrangler makes, recorded in d1_migrations; again it does nothing', async () => {
        const wranglers = await schemaOf(env.DB);
        await dropAll(env.DB);
        expect(await migrate(env.DB)).toEqual(['0001_init.sql', '0002_totals.sql']);
        expect(await schemaOf(env.DB)).toEqual(wranglers);
        expect(await names(env.DB)).toEqual(['0001_init.sql', '0002_totals.sql']);
        expect(await migrate(env.DB)).toEqual([]);
        expect(await names(env.DB)).toEqual(['0001_init.sql', '0002_totals.sql']);
    });

    it('a database wrangler migrated (the owner\'s post box) is left as it is', async () => {
        const before = await schemaOf(env.DB);
        expect(await migrate(env.DB)).toEqual([]);
        expect(await schemaOf(env.DB)).toEqual(before);
    });

    it('two requests that start at once both succeed, and each migration is applied once', async () => {
        const wranglers = await schemaOf(env.DB);
        await dropAll(env.DB);
        const [a, b] = await Promise.all([migrate(env.DB), migrate(env.DB)]);
        expect([...a, ...b].sort()).toEqual(['0001_init.sql', '0002_totals.sql']);
        expect(await schemaOf(env.DB)).toEqual(wranglers);
        expect(await names(env.DB)).toEqual(['0001_init.sql', '0002_totals.sql']);
    });

    it('a brand-new post box (empty database) works from its first request', async () => {
        await dropAll(env.DB);
        forgetSchemaCheck();
        const res = await call('GET', '/v1/health');
        expect(res.status).toBe(200);
        expect(await names(env.DB)).toEqual(['0001_init.sql', '0002_totals.sql']);
        const space = await newSpace();
        const id = await space.postDelta('AAAA');
        const page = await space.batches();
        expect(page.batches.map((b) => b.id)).toEqual([id]);
        expect(page.last).toBe(id);
        // The byte counting of migration 0002 works too (its triggers were made).
        const total = await env.DB.prepare('SELECT bytes FROM totals WHERE id = 1').first();
        expect(total.bytes).toBe(4);
    });

    it('a later migration is applied to a post box that has the earlier ones', async () => {
        const extra = [...MIGRATIONS, { name: '9999_test.sql', queries: ['CREATE TABLE test_only (x INTEGER)'] }];
        expect(await migrate(env.DB, extra)).toEqual(['9999_test.sql']);
        expect(await names(env.DB)).toEqual(['0001_init.sql', '0002_totals.sql', '9999_test.sql']);
        // A migration that fails is not recorded, and nothing of it stays.
        const bad = [...extra, { name: '9999_bad.sql', queries: ['CREATE TABLE half_done (x INTEGER)', 'NOT SQL'] }];
        await expect(migrate(env.DB, bad)).rejects.toThrow();
        expect(await names(env.DB)).not.toContain('9999_bad.sql');
        expect((await schemaOf(env.DB)).some((o) => o.name === 'half_done')).toBe(false);
    });
});

describe('home page', () => {
    it('shows what the post box is and its address, as HTML', async () => {
        const res = await call('GET', '/');
        expect(res.status).toBe(200);
        expect(res.headers.get('Content-Type')).toMatch(/^text\/html/);
        const text = await res.text();
        expect(text).toContain('StreamShield post box');
        expect(text).toContain('<code>https://post.box</code>');
        await expectError(await call('POST', '/'), 405, 'method_not_allowed');
    });
});

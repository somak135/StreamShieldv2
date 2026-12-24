/**
 * The post box creates and upgrades its own tables (migrations/, as statements in
 * src/migrations.js), so a post box set up without `wrangler d1 migrations apply` works: the
 * app's own setup uploads only the Worker and an empty database, and Cloudflare's "Deploy" button
 * runs no migrations. Applied migrations are recorded in `d1_migrations` exactly as wrangler
 * records them, so its migrate command and this code see the same list and never apply one twice.
 * Each migration goes in one batch (one transaction) together with its record: two requests
 * that start at the same time cannot both apply it; the second one's batch fails and it finds
 * the migration recorded.
 */
import { MIGRATIONS } from './migrations.js';

const MIGRATIONS_TABLE = `CREATE TABLE IF NOT EXISTS d1_migrations (
    id         INTEGER PRIMARY KEY AUTOINCREMENT,
    name       TEXT UNIQUE,
    applied_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL
)`;

async function appliedNames(db) {
    const { results } = await db.prepare('SELECT name FROM d1_migrations').all();
    return new Set(results.map((r) => r.name));
}

/** Applies every migration the database does not have yet; returns the names applied. */
export async function migrate(db, migrations = MIGRATIONS) {
    await db.prepare(MIGRATIONS_TABLE).run();
    let done = await appliedNames(db);
    const applied = [];
    for (const m of migrations) {
        if (done.has(m.name)) continue;
        try {
            await db.batch([
                ...m.queries.map((q) => db.prepare(q)),
                db.prepare('INSERT INTO d1_migrations (name) VALUES (?1)').bind(m.name),
            ]);
            applied.push(m.name);
        } catch (e) {
            // Another request applied it meanwhile; anything else is a real failure.
            done = await appliedNames(db);
            if (!done.has(m.name)) throw e;
        }
    }
    return applied;
}

let ready = null;

/**
 * Makes sure the tables exist before a request uses them: once per Worker instance (a
 * failure is tried again by the next request).
 */
export function ensureSchema(db) {
    if (!ready) {
        ready = migrate(db).then(
            () => true,
            (e) => {
                ready = null;
                throw e;
            },
        );
    }
    return ready;
}

/** Tests: forget that the tables were checked, as a new Worker instance would. */
export function forgetSchemaCheck() {
    ready = null;
}

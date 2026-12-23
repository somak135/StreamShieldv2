// Where the library lives: every record this browser knows, as the wire record plus a local
// dirty mark, and the channel feeds for Home. IndexedDB in the extension; a Map in tests.
//
// An entry is `{id, t, k, rec, dirty}`: `rec` is the full record (unknown fields kept), `dirty`
// is 0 when the post box has it, else a number that changes with every local change, so a push
// can mark it clean only if nothing changed meanwhile.

/** Runs async functions one at a time, in order. */
export class Mutex {
    constructor() {
        this.tail = Promise.resolve();
    }

    run(fn) {
        const result = this.tail.then(() => fn());
        this.tail = result.catch(() => {});
        return result;
    }
}

let dirtyCounter = Date.now() * 1000;

/** A new dirty mark: different from every earlier one (also across restarts). */
export function nextDirtyMark() {
    dirtyCounter = Math.max(dirtyCounter + 1, Date.now() * 1000);
    return dirtyCounter;
}

/**
 * Read-modify-write of records, one at a time for the whole store, so a local change and a
 * pulled batch never overwrite each other. `fn(current: Map<id, entry>)` returns
 * `{put: entry[], result}`.
 */
async function modify(store, ids, fn) {
    return store.lock.run(async () => {
        const current = await store.getMany(ids);
        const out = (await fn(current)) || {};
        if (out.put && out.put.length) await store.putMany(out.put);
        return out.result;
    });
}

/** In-memory store with the same interface (tests, and a fallback without IndexedDB). */
export class MemoryStore {
    constructor() {
        this.records = new Map();
        this.feeds = new Map();
        this.lock = new Mutex();
    }

    modify(ids, fn) {
        return modify(this, ids, fn);
    }

    async getMany(ids) {
        const out = new Map();
        for (const id of ids) {
            const e = this.records.get(id);
            if (e) out.set(id, clone(e));
        }
        return out;
    }

    async get(id) {
        const e = this.records.get(id);
        return e ? clone(e) : null;
    }

    async putMany(entries) {
        for (const e of entries) this.records.set(e.id, clone(e));
    }

    async removeMany(ids) {
        for (const id of ids) this.records.delete(id);
    }

    async listType(t) {
        return [...this.records.values()].filter((e) => e.t === t).map(clone);
    }

    async listAll() {
        return [...this.records.values()].map(clone);
    }

    async listDirty() {
        return [...this.records.values()].filter((e) => e.dirty > 0).map(clone);
    }

    async clearDirtyIf(pairs) {
        for (const { id, dirty } of pairs) {
            const e = this.records.get(id);
            if (e && e.dirty === dirty) e.dirty = 0;
        }
    }

    async clearAllDirty() {
        for (const e of this.records.values()) e.dirty = 0;
    }

    async getFeed(channelId) {
        const f = this.feeds.get(channelId);
        return f ? clone(f) : null;
    }

    async putFeed(feed) {
        this.feeds.set(feed.channelId, clone(feed));
    }

    async listFeeds() {
        return [...this.feeds.values()].map(clone);
    }
}

function clone(v) {
    return structuredClone(v);
}

// ---- IndexedDB --------------------------------------------------------------------------------

const DB_NAME = 'streamshield-sync';
const DB_VERSION = 1;

function req(r) {
    return new Promise((resolve, reject) => {
        r.onsuccess = () => resolve(r.result);
        r.onerror = () => reject(r.error);
    });
}

function done(tx) {
    return new Promise((resolve, reject) => {
        tx.oncomplete = () => resolve();
        tx.onerror = () => reject(tx.error);
        tx.onabort = () => reject(tx.error || new Error('aborted'));
    });
}

export function openDatabase(name = DB_NAME) {
    return new Promise((resolve, reject) => {
        const r = indexedDB.open(name, DB_VERSION);
        r.onupgradeneeded = () => {
            const db = r.result;
            if (!db.objectStoreNames.contains('records')) {
                const s = db.createObjectStore('records', { keyPath: 'id' });
                s.createIndex('t', 't');
                s.createIndex('dirty', 'dirty');
            }
            if (!db.objectStoreNames.contains('feeds')) db.createObjectStore('feeds', { keyPath: 'channelId' });
        };
        r.onsuccess = () => resolve(r.result);
        r.onerror = () => reject(r.error);
    });
}

/** The extension's store. Each call is one transaction, so batches apply all or nothing. */
export class IdbStore {
    constructor(dbPromise = openDatabase()) {
        this.db = dbPromise;
        this.lock = new Mutex();
    }

    modify(ids, fn) {
        return modify(this, ids, fn);
    }

    async tx(stores, mode) {
        return (await this.db).transaction(stores, mode);
    }

    async getMany(ids) {
        const tx = await this.tx('records', 'readonly');
        const s = tx.objectStore('records');
        const out = new Map();
        await Promise.all(ids.map(async (id) => {
            const e = await req(s.get(id));
            if (e) out.set(id, e);
        }));
        return out;
    }

    async get(id) {
        const tx = await this.tx('records', 'readonly');
        return (await req(tx.objectStore('records').get(id))) || null;
    }

    async putMany(entries) {
        if (!entries.length) return;
        const tx = await this.tx('records', 'readwrite');
        const s = tx.objectStore('records');
        for (const e of entries) s.put(e);
        await done(tx);
    }

    /** Deletes records (one transaction: all or none). */
    async removeMany(ids) {
        if (!ids.length) return;
        const tx = await this.tx('records', 'readwrite');
        const s = tx.objectStore('records');
        for (const id of ids) s.delete(id);
        await done(tx);
    }

    async listType(t) {
        const tx = await this.tx('records', 'readonly');
        return req(tx.objectStore('records').index('t').getAll(t));
    }

    async listAll() {
        const tx = await this.tx('records', 'readonly');
        return req(tx.objectStore('records').getAll());
    }

    async listDirty() {
        const tx = await this.tx('records', 'readonly');
        return req(tx.objectStore('records').index('dirty').getAll(IDBKeyRange.lowerBound(1)));
    }

    async clearDirtyIf(pairs) {
        if (!pairs.length) return;
        const tx = await this.tx('records', 'readwrite');
        const s = tx.objectStore('records');
        for (const { id, dirty } of pairs) {
            const r = s.get(id);
            r.onsuccess = () => {
                const e = r.result;
                if (e && e.dirty === dirty) {
                    e.dirty = 0;
                    s.put(e);
                }
            };
        }
        await done(tx);
    }

    async clearAllDirty() {
        const tx = await this.tx('records', 'readwrite');
        const s = tx.objectStore('records');
        const cursorReq = s.index('dirty').openCursor(IDBKeyRange.lowerBound(1));
        cursorReq.onsuccess = () => {
            const c = cursorReq.result;
            if (!c) return;
            const e = c.value;
            e.dirty = 0;
            c.update(e);
            c.continue();
        };
        await done(tx);
    }

    async getFeed(channelId) {
        const tx = await this.tx('feeds', 'readonly');
        return (await req(tx.objectStore('feeds').get(channelId))) || null;
    }

    async putFeed(feed) {
        const tx = await this.tx('feeds', 'readwrite');
        tx.objectStore('feeds').put(feed);
        await done(tx);
    }

    async listFeeds() {
        const tx = await this.tx('feeds', 'readonly');
        return req(tx.objectStore('feeds').getAll());
    }
}

/** Key-value settings: `chrome.storage.local` in the extension, a Map in tests. */
export class MemorySettings {
    constructor(initial = {}) {
        this.data = structuredClone(initial);
    }

    async get(keys) {
        const out = {};
        for (const k of [].concat(keys)) if (k in this.data) out[k] = structuredClone(this.data[k]);
        return out;
    }

    async set(obj) {
        for (const [k, v] of Object.entries(obj)) this.data[k] = structuredClone(v);
    }

    async remove(keys) {
        for (const k of [].concat(keys)) delete this.data[k];
    }
}

export class ExtensionSettings {
    constructor(area) {
        this.area = area;
    }

    get(keys) {
        return this.area.get(keys);
    }

    set(obj) {
        return this.area.set(obj);
    }

    remove(keys) {
        return this.area.remove(keys);
    }
}

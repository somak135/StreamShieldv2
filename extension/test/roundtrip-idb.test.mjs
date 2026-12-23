// The storage round trip of sync/test-vectors.json on IndexedDB in Chromium, the extension's real
// store (see roundtrip.test.mjs for the in-memory store).
//
// Run: NODE_PATH=$(npm root -g) node --test test/roundtrip-idb.test.mjs   (needs playwright)

import test, { after, before } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { RT, check } from './roundtrip-check.mjs';

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, '..');

const require = createRequire(import.meta.url);
let chromium = null;
try {
    ({ chromium } = require('playwright'));
} catch (e) {}
const skip = !chromium ? 'playwright is not installed (run with NODE_PATH=$(npm root -g))' : false;

let browser = null;
before(async () => {
    if (chromium) browser = await chromium.launch();
});
after(async () => {
    if (browser) await browser.close();
});

const TYPES = { '.js': 'text/javascript', '.mjs': 'text/javascript', '.html': 'text/html' };

test('round trip (test-vectors.json): IndexedDB in Chromium', { skip }, async () => {
    const context = await browser.newContext();
    try {
        // The extension's own modules, served from disk on an https origin (WebCrypto and
        // IndexedDB need a secure context).
        await context.route('https://roundtrip.test/**', (route) => {
            const u = new URL(route.request().url());
            if (u.pathname === '/') return route.fulfill({ status: 200, contentType: 'text/html', body: '<!doctype html><title>round trip</title>' });
            const file = path.resolve(root, '.' + decodeURIComponent(u.pathname));
            if (!file.startsWith(root + path.sep) || !TYPES[path.extname(file)]) return route.fulfill({ status: 404, body: '' });
            return route.fulfill({ status: 200, contentType: TYPES[path.extname(file)], body: readFileSync(file) });
        });
        const page = await context.newPage();
        const errors = [];
        page.on('pageerror', (e) => errors.push(e.message));
        await page.goto('https://roundtrip.test/');
        const result = await page.evaluate(async (rt) => {
            const { SyncEngine } = await import('/src/lib/engine.js');
            const { deriveSpaceKeys, openBatch } = await import('/src/lib/crypto.js');
            const { IdbStore, MemorySettings, openDatabase } = await import('/src/lib/store.js');
            const { runRoundTrip } = await import('/test/roundtrip-case.mjs');
            const store = new IdbStore(openDatabase('roundtrip'));
            if ((await store.listAll()).length) throw new Error('the library is not empty');
            return runRoundTrip({ SyncEngine, deriveSpaceKeys, openBatch }, store, new MemorySettings(), rt);
        }, RT);
        check(result, 'IndexedDB');
        assert.deepEqual(errors, []);
    } finally {
        await context.close();
    }
});

test('IndexedDB store: removeMany deletes the records named, nothing else (starting or joining drops old clears)', { skip }, async () => {
    const context = await browser.newContext();
    try {
        await context.route('https://roundtrip.test/**', (route) => {
            const u = new URL(route.request().url());
            if (u.pathname === '/') return route.fulfill({ status: 200, contentType: 'text/html', body: '<!doctype html><title>store</title>' });
            const file = path.resolve(root, '.' + decodeURIComponent(u.pathname));
            if (!file.startsWith(root + path.sep) || !TYPES[path.extname(file)]) return route.fulfill({ status: 404, body: '' });
            return route.fulfill({ status: 200, contentType: TYPES[path.extname(file)], body: readFileSync(file) });
        });
        const page = await context.newPage();
        await page.goto('https://roundtrip.test/');
        const left = await page.evaluate(async () => {
            const { IdbStore, openDatabase } = await import('/src/lib/store.js');
            const store = new IdbStore(openDatabase('remove'));
            const entry = (t, k) => ({ id: t + '|' + k, t, k, rec: { t, k, u: 1, d: 'd', x: false }, dirty: 0 });
            await store.putMany([entry('clear', 'watch'), entry('watch', 'a'), entry('watch', 'b')]);
            await store.removeMany(['clear|watch', 'watch|a', 'watch|missing']);
            await store.removeMany([]);
            return (await store.listAll()).map((e) => e.id);
        });
        assert.deepEqual(left, ['watch|b']);
    } finally {
        await context.close();
    }
});

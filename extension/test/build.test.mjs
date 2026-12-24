// The build: both manifests, the post box address written in, and store packages that unpack
// to the same files.

import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';

import { GECKO_ID, build } from '../scripts/build.mjs';
import { crc32, unzip, zip } from '../scripts/zip.mjs';

test('zip: CRC-32 and a round trip', () => {
    assert.equal(crc32(Buffer.from('123456789')), 0xcbf43926);
    const files = [
        { name: 'a.txt', data: Buffer.from('hello '.repeat(100)) },
        { name: 'dir/b.bin', data: Buffer.from([0, 1, 2, 3, 255]) },
        { name: 'dir/ü.json', data: Buffer.from('{}') }
    ];
    const back = unzip(zip(files));
    assert.equal(back.size, 3);
    for (const f of files) assert.deepEqual(back.get(f.name), f.data);
});

test('build: Chrome and Firefox manifests, post box address, packages', () => {
    const out = mkdtempSync(path.join(tmpdir(), 'ss-build-'));
    try {
        const { url, results } = build({ url: 'https://sync.example.org/', outDir: out });
        assert.equal(url, 'https://sync.example.org');
        const chrome = results.find((r) => r.target === 'chrome');
        const firefox = results.find((r) => r.target === 'firefox');
        const mc = JSON.parse(readFileSync(path.join(chrome.dir, 'manifest.json'), 'utf8'));
        const mf = JSON.parse(readFileSync(path.join(firefox.dir, 'manifest.json'), 'utf8'));
        for (const m of [mc, mf]) {
            assert.equal(m.manifest_version, 3);
            assert.ok(m.description.length <= 132, 'store limit');
            assert.deepEqual(m.permissions, ['storage', 'alarms']);
            // Only YouTube: the post box is reached through CORS, whatever its address.
            assert.deepEqual(m.host_permissions, ['https://www.youtube.com/*']);
            assert.equal(m.optional_host_permissions, undefined);
            assert.equal(m.content_scripts[0].world, 'MAIN');
            assert.equal(m.content_scripts[0].run_at, 'document_start');
            assert.equal(m.content_scripts[1].world, undefined);
            for (const size of ['16', '32', '48', '128']) assert.ok(readFileSync(path.join(chrome.dir, m.icons[size])).length > 100);
        }
        assert.deepEqual(mc.background, { service_worker: 'background.js', type: 'module' });
        assert.equal(mc.browser_specific_settings, undefined);
        assert.deepEqual(mf.background, { scripts: ['background.js'], type: 'module' });
        assert.equal(mf.browser_specific_settings.gecko.id, GECKO_ID);
        assert.equal(mf.browser_specific_settings.gecko.strict_min_version, '128.0');
        assert.match(readFileSync(path.join(chrome.dir, 'config.js'), 'utf8'), /DEFAULT_SYNC_URL = "https:\/\/sync\.example\.org"/);
        const files = unzip(readFileSync(firefox.zip));
        assert.equal(files.size, firefox.files);
        assert.deepEqual(JSON.parse(files.get('manifest.json').toString('utf8')), mf);
        assert.ok(files.has('content/content.js') && files.has('vendor/LICENSE-qr.txt'));
        // Another post box changes only the build's default address, not the permissions.
        const plain = build({ url: 'https://streamshield-sync.someone.workers.dev', outDir: path.join(out, 'plain') });
        const mp = JSON.parse(readFileSync(path.join(plain.results[0].dir, 'manifest.json'), 'utf8'));
        assert.deepEqual(mp, mc);
        assert.match(readFileSync(path.join(plain.results[0].dir, 'config.js'), 'utf8'), /someone\.workers\.dev/);
        // No address (the published builds, no SYNC_URL): none built in, the same permissions.
        const none = build({ url: '', outDir: path.join(out, 'none') });
        assert.equal(none.url, '');
        assert.match(readFileSync(path.join(none.results[0].dir, 'config.js'), 'utf8'), /DEFAULT_SYNC_URL = "";/);
        assert.deepEqual(JSON.parse(readFileSync(path.join(none.results[0].dir, 'manifest.json'), 'utf8')), mc);
    } finally {
        rmSync(out, { recursive: true, force: true });
    }
});

test('build: without SYNC_URL there is no post box built in (the published builds)', () => {
    const out = mkdtempSync(path.join(tmpdir(), 'ss-build-'));
    const saved = process.env.SYNC_URL;
    try {
        delete process.env.SYNC_URL;
        const { url, results } = build({ outDir: out });
        assert.equal(url, '');
        for (const r of results) assert.match(readFileSync(path.join(r.dir, 'config.js'), 'utf8'), /DEFAULT_SYNC_URL = "";/);
        // The source's own config.js says the same, for loading src/ unpacked.
        assert.match(readFileSync(new URL('../src/config.js', import.meta.url), 'utf8'), /DEFAULT_SYNC_URL = '';/);
    } finally {
        if (saved === undefined) delete process.env.SYNC_URL;
        else process.env.SYNC_URL = saved;
        rmSync(out, { recursive: true, force: true });
    }
});

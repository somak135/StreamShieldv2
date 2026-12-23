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
            assert.ok(m.host_permissions.includes('https://www.youtube.com/*'));
            assert.ok(m.host_permissions.includes('https://*.workers.dev/*'));
            assert.ok(m.host_permissions.includes('http://localhost:8787/*'));
            assert.ok(m.host_permissions.includes('https://sync.example.org/*'), 'the build\'s own post box');
            assert.deepEqual(m.optional_host_permissions, ['https://*/*']);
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
        // The default build covers the default post box without an extra permission.
        const plain = build({ url: 'https://streamshield-sync.someone.workers.dev', outDir: path.join(out, 'plain') });
        const mp = JSON.parse(readFileSync(path.join(plain.results[0].dir, 'manifest.json'), 'utf8'));
        assert.equal(mp.host_permissions.length, 3);
    } finally {
        rmSync(out, { recursive: true, force: true });
    }
});

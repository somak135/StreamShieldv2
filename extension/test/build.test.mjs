// The build: both manifests, the post box address written in, and store packages that unpack
// to the same files.

import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';

import { GECKO_ID, build, buildCommit, extensionVersion, noticeAddress } from '../scripts/build.mjs';
import { crc32, unzip, zip } from '../scripts/zip.mjs';
import { NOTICE_URL } from '../src/config.js';

const PKG_VERSION = JSON.parse(readFileSync(new URL('../package.json', import.meta.url), 'utf8')).version;
const SHA = '0123456789abcdef0123456789abcdef01234567';

/** Runs `fn` with the build's environment variables unset (CI sets some for its Build step). */
function withoutBuildEnv(fn) {
    const names = ['SYNC_URL', 'BUILD_NUMBER', 'BUILD_COMMIT', 'NOTICE_URL'];
    const saved = Object.fromEntries(names.map((n) => [n, process.env[n]]));
    try {
        for (const n of names) delete process.env[n];
        return fn();
    } finally {
        for (const n of names) {
            if (saved[n] === undefined) delete process.env[n];
            else process.env[n] = saved[n];
        }
    }
}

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
    try {
        withoutBuildEnv(() => {
            const { url, results } = build({ outDir: out });
            assert.equal(url, '');
            for (const r of results) assert.match(readFileSync(path.join(r.dir, 'config.js'), 'utf8'), /DEFAULT_SYNC_URL = "";/);
        });
        // The source's own config.js says the same, for loading src/ unpacked.
        assert.match(readFileSync(new URL('../src/config.js', import.meta.url), 'utf8'), /DEFAULT_SYNC_URL = '';/);
    } finally {
        rmSync(out, { recursive: true, force: true });
    }
});

test('build: the version from the build number, the commit and the notices address in config.js', () => {
    const out = mkdtempSync(path.join(tmpdir(), 'ss-build-'));
    try {
        // GitHub: BUILD_NUMBER (the run number) and BUILD_COMMIT.
        const ci = withoutBuildEnv(() => build({ url: '', outDir: out, buildNumber: '57', commit: SHA.toUpperCase() }));
        assert.equal(ci.version, '1.0.57');
        assert.equal(ci.commit, SHA);
        for (const r of ci.results) {
            const m = JSON.parse(readFileSync(path.join(r.dir, 'manifest.json'), 'utf8'));
            assert.equal(m.version, '1.0.57');
            // Firefox's manifest has no version_name (it would warn about an unknown key); the
            // commit is only in config.js.
            assert.equal(m.version_name, undefined);
            // The package's name has no version: unzipped, it makes a folder of the same name, and
            // Chromium's unpacked extensions take their ID from the folder (a new folder, a new
            // extension with an empty library).
            assert.equal(path.basename(r.zip), 'streamshield-sync-' + r.target + '.zip');
            const config = readFileSync(path.join(r.dir, 'config.js'), 'utf8');
            assert.match(config, new RegExp('^export const BUILD_COMMIT = "' + SHA + '";$', 'm'));
            assert.match(config, /^export const NOTICE_URL = "https:\/\/raw\.githubusercontent\.com\/somak135\/StreamShieldv2\/main\/notice\.json";$/m);
            assert.equal(unzip(readFileSync(r.zip)).get('config.js').toString('utf8'), config);
        }
        // The source's config.js holds the same default.
        assert.equal(NOTICE_URL, 'https://raw.githubusercontent.com/somak135/StreamShieldv2/main/notice.json');

        // Another notices address (tests serve their own).
        const local = build({ url: '', outDir: path.join(out, 'local'), buildNumber: '0', commit: SHA, noticeUrl: 'http://localhost:8787/notice.json' });
        assert.equal(local.version, '1.0.0');
        assert.match(readFileSync(path.join(local.results[0].dir, 'config.js'), 'utf8'), /NOTICE_URL = "http:\/\/localhost:8787\/notice\.json";/);
        assert.throws(() => build({ outDir: path.join(out, 'x'), noticeUrl: 'ftp://example.org/notice.json' }), /NOTICE_URL/);
        assert.throws(() => build({ outDir: path.join(out, 'x'), noticeUrl: 'not an address' }), /NOTICE_URL/);

        // No notices (a fork, a test that makes no outside call): '' given to build(), or
        // NOTICE_URL=none. An empty NOTICE_URL counts as not set.
        assert.equal(noticeAddress(' NONE '), '');
        const configOf = (b) => readFileSync(path.join(b.results[0].dir, 'config.js'), 'utf8');
        const off = build({ url: '', outDir: path.join(out, 'off'), commit: SHA, noticeUrl: '' });
        assert.equal(off.noticeUrl, '');
        assert.match(configOf(off), /^export const NOTICE_URL = "";$/m);
        withoutBuildEnv(() => {
            process.env.NOTICE_URL = 'none';
            const env = build({ url: '', outDir: path.join(out, 'env-none'), commit: SHA });
            assert.equal(env.noticeUrl, '');
            assert.match(configOf(env), /^export const NOTICE_URL = "";$/m);
            process.env.NOTICE_URL = '';
            assert.equal(build({ url: '', outDir: path.join(out, 'env-empty'), commit: SHA }).noticeUrl, NOTICE_URL);
        });
    } finally {
        rmSync(out, { recursive: true, force: true });
    }
});

test('build: on a computer, package.json\'s version and the checkout\'s commit', () => {
    const out = mkdtempSync(path.join(tmpdir(), 'ss-build-'));
    try {
        withoutBuildEnv(() => {
            assert.equal(extensionVersion(), PKG_VERSION);
            assert.equal(extensionVersion(''), PKG_VERSION);
            const { version, commit, results } = build({ outDir: out });
            assert.equal(version, PKG_VERSION);
            // git rev-parse HEAD in a checkout; 'unknown' in a source archive without git.
            assert.match(commit, /^([0-9a-f]{40}|[0-9a-f]{64}|unknown)$/);
            assert.equal(buildCommit(), commit);
            for (const r of results) {
                assert.equal(JSON.parse(readFileSync(path.join(r.dir, 'manifest.json'), 'utf8')).version, PKG_VERSION);
                assert.match(readFileSync(path.join(r.dir, 'config.js'), 'utf8'), new RegExp('BUILD_COMMIT = "' + commit + '";'));
            }
        });
        // The source's config.js (the defaults) has no commit.
        assert.match(readFileSync(new URL('../src/config.js', import.meta.url), 'utf8'), /BUILD_COMMIT = 'unknown';/);
    } finally {
        rmSync(out, { recursive: true, force: true });
    }
});

test('build: a build number or commit browsers would not take is refused before anything is written', () => {
    assert.equal(extensionVersion(65535), '1.0.65535');
    assert.equal(extensionVersion(' 12 '), '1.0.12');
    for (const bad of ['012', '65536', '-1', '1.5', 'abc', '1e3']) {
        assert.throws(() => extensionVersion(bad), /BUILD_NUMBER/, bad);
    }
    for (const bad of ['main', 'abc', 'xyz1234567', SHA + '0'.repeat(30)]) {
        assert.throws(() => buildCommit(bad), /BUILD_COMMIT/, bad);
    }
    assert.equal(buildCommit('ABCDEF1'), 'abcdef1');
    const out = mkdtempSync(path.join(tmpdir(), 'ss-build-'));
    try {
        assert.throws(() => build({ outDir: path.join(out, 'dist'), buildNumber: 'nope' }), /BUILD_NUMBER/);
        assert.throws(() => readFileSync(path.join(out, 'dist', 'chrome', 'manifest.json')), /ENOENT/);
    } finally {
        rmSync(out, { recursive: true, force: true });
    }
});

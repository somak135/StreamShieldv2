// "Copy diagnostics": browser and system names, and the text, which never holds the post box
// address, the secret, the device id or device names.

import test from 'node:test';
import assert from 'node:assert/strict';

import { browserLabel, countsLine, diagnosticsText, osLabel, readEnvironment } from '../src/lib/diagnostics.js';
import { Library } from '../src/lib/library.js';
import { MemoryStore } from '../src/lib/store.js';

const CHROME_UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36';
const EDGE_UA = CHROME_UA + ' Edg/143.0.0.0';
const FIREFOX_UA = 'Mozilla/5.0 (X11; Linux x86_64; rv:146.0) Gecko/20100101 Firefox/146.0';

test('diagnostics: the browser from Firefox, client hints or the user agent', () => {
    assert.equal(browserLabel({ firefox: { name: 'Firefox', version: '146.0.1' }, userAgent: FIREFOX_UA }), 'Firefox 146.0.1');
    const full = [{ brand: 'Not_A Brand', version: '24.0.0.0' }, { brand: 'Chromium', version: '143.0.7499.40' }, { brand: 'Google Chrome', version: '143.0.7499.40' }];
    assert.equal(browserLabel({ brands: full, userAgent: CHROME_UA }), 'Google Chrome 143.0.7499.40');
    assert.equal(browserLabel({ brands: [{ brand: 'Microsoft Edge', version: '143' }, { brand: 'Chromium', version: '143' }, { brand: 'Not)A;Brand', version: '8' }] }), 'Microsoft Edge 143');
    assert.equal(browserLabel({ brands: [{ brand: 'Brave', version: '143' }, { brand: 'Chromium', version: '143' }] }), 'Brave 143');
    // Vivaldi does not name itself in client hints.
    assert.equal(browserLabel({ brands: [{ brand: 'Not.A/Brand', version: '99' }, { brand: 'Chromium', version: '143' }] }), 'Chromium 143');
    assert.equal(browserLabel({ brands: [{ brand: 'Some Browser', version: '7' }] }), 'Some Browser 7');
    assert.equal(browserLabel({ userAgent: FIREFOX_UA }), 'Firefox 146.0');
    assert.equal(browserLabel({ userAgent: EDGE_UA }), 'Microsoft Edge 143.0.0.0');
    assert.equal(browserLabel({ userAgent: CHROME_UA }), 'Chrome 143.0.0.0');
    assert.equal(browserLabel({}), 'Unknown browser');
});

test('diagnostics: the system from getPlatformInfo, client hints or the user agent', () => {
    assert.equal(osLabel({ platform: { os: 'win', arch: 'x86-64' }, platformVersion: '19.0.0' }), 'Windows 11 (x86-64)');
    assert.equal(osLabel({ platform: { os: 'win', arch: 'x86-64' }, platformVersion: '10.0.0' }), 'Windows 10 (x86-64)');
    assert.equal(osLabel({ platform: { os: 'win', arch: 'arm64' } }), 'Windows (arm64)');
    assert.equal(osLabel({ platform: { os: 'mac', arch: 'arm64' }, platformVersion: '15.2.0' }), 'macOS 15.2.0 (arm64)');
    assert.equal(osLabel({ platform: { os: 'linux', arch: 'x86-64' }, platformVersion: '6.8.0' }), 'Linux (x86-64)');
    assert.equal(osLabel({ platform: { os: 'cros', arch: 'x86-64' } }), 'ChromeOS (x86-64)');
    assert.equal(osLabel({ userAgent: CHROME_UA }), 'Windows');
    assert.equal(osLabel({ userAgent: FIREFOX_UA }), 'Linux');
    assert.equal(osLabel({}), 'Unknown system');
});

test('diagnostics: reads the browser and system, leaving out what fails', async () => {
    const chromeApi = { runtime: { getPlatformInfo: async () => ({ os: 'win', arch: 'x86-64' }) } };
    const nav = {
        userAgent: CHROME_UA,
        userAgentData: {
            brands: [{ brand: 'Google Chrome', version: '143' }],
            getHighEntropyValues: async () => ({ fullVersionList: [{ brand: 'Google Chrome', version: '143.0.7499.40' }], platformVersion: '15.0.0' })
        }
    };
    assert.deepEqual(await readEnvironment(chromeApi, nav), { browser: 'Google Chrome 143.0.7499.40', os: 'Windows 11 (x86-64)' });
    const firefoxApi = {
        runtime: { getBrowserInfo: async () => ({ name: 'Firefox', version: '146.0' }), getPlatformInfo: async () => ({ os: 'linux', arch: 'x86-64' }) }
    };
    assert.deepEqual(await readEnvironment(firefoxApi, { userAgent: FIREFOX_UA }), { browser: 'Firefox 146.0', os: 'Linux (x86-64)' });
    const failing = { runtime: { getBrowserInfo: async () => { throw new Error('x'); }, getPlatformInfo: async () => { throw new Error('x'); } } };
    const hintsFail = { userAgent: CHROME_UA, userAgentData: { brands: [{ brand: 'Google Chrome', version: '143' }], getHighEntropyValues: async () => { throw new Error('x'); } } };
    assert.deepEqual(await readEnvironment(failing, hintsFail), { browser: 'Google Chrome 143', os: 'Windows' });
    assert.deepEqual(await readEnvironment(null, null), { browser: 'Unknown browser', os: 'Unknown system' });
});

test('diagnostics: the text has the build, browser, sync state and counts, and nothing private', () => {
    const now = Date.parse('2026-12-24T10:15:00Z');
    const info = {
        syncing: true, running: false, postBox: true, syncFormat: 1,
        lastOk: Date.parse('2026-12-24T10:10:00Z'), lastError: '', lastErrorAt: 0, pending: 3,
        newer: false, skipped: 0, snapshotTooLargeAt: 0,
        counts: { watch: { live: 120, removed: 3 }, sub: { live: 14, removed: 0 }, clear: { live: 1, removed: 0 } },
        // Never copied, even if an answer held them.
        url: 'https://streamshield-sync.someone.workers.dev', deviceName: 'Chrome on Windows', deviceId: 'dev-1234567890',
        joinedFrom: 'Pixel 9 Pro', s: 'c2VjcmV0LXNlY3JldC1zZWNyZXQtc2VjcmV0LXNlY3I'
    };
    const text = diagnosticsText({ version: '1.0.57', commit: '0123456789abcdef0123456789abcdef01234567', browser: 'Google Chrome 143.0.7499.40', os: 'Windows 11 (x86-64)', info, now });
    assert.equal(text, [
        'StreamShield Sync diagnostics, 2026-12-24T10:15:00Z',
        'Extension: 1.0.57, commit 0123456789abcdef0123456789abcdef01234567, sync format 1',
        'Browser: Google Chrome 143.0.7499.40',
        'OS: Windows 11 (x86-64)',
        'Post box address: set',
        'Sync: on',
        'Last sync: 2026-12-24T10:10:00Z',
        'Last error: none',
        'Changes waiting to be sent: 3',
        'Records: clear 1, sub 14, watch 120 (3 removed)'
    ].join('\n'));
    for (const secret of [info.url, 'workers.dev', info.deviceName, info.deviceId, info.joinedFrom, info.s]) {
        assert.ok(!text.includes(secret), 'not in the text: ' + secret);
    }

    // Off, never synced, with an error and the other notes.
    const off = diagnosticsText({
        version: '1.0.0', commit: 'unknown', browser: 'Firefox 146.0', os: 'Linux (x86-64)', now,
        info: { syncing: false, postBox: false, lastError: 'No connection to the post box', lastErrorAt: Date.parse('2026-12-24T09:00:00Z'), newer: true, skipped: 2, snapshotTooLargeAt: Date.parse('2026-12-20T00:00:00Z'), counts: {} }
    });
    assert.match(off, /^Extension: 1\.0\.0, commit unknown$/m);
    assert.match(off, /^Post box address: not set$/m);
    assert.match(off, /^Sync: off$/m);
    assert.match(off, /^Last sync: never$/m);
    assert.match(off, /^Last error: No connection to the post box \(2026-12-24T09:00:00Z\)$/m);
    assert.doesNotMatch(off, /Changes waiting/);
    assert.match(off, /^A newer version is syncing/m);
    assert.match(off, /^Changes that could not be read: 2$/m);
    assert.match(off, /^Snapshot too large: 2026-12-20T00:00:00Z$/m);
    assert.match(off, /^Records: none$/m);

    // The background could not answer: the build and browser still go.
    const failed = diagnosticsText({ version: '1.0.57', commit: 'abc1234', browser: 'Chrome 143', os: 'Windows', info: { error: 'No answer' }, now });
    assert.match(failed, /^Extension: 1\.0\.57, commit abc1234$/m);
    assert.match(failed, /^Sync: the state could not be read$/m);
    assert.equal(countsLine(undefined), 'none');
});

test('diagnostics: the library counts records by type, live and removed', async () => {
    const store = new MemoryStore();
    const lib = new Library({ store, deviceId: 'dev-a' });
    await lib.recordProgress({ videoId: 'vidAAAAAAA01', title: 'One', channelId: 'UCaaaaaaaaaaaaaaaaaaaaaa', duration: 60, position: 10, newSession: true, heard: 10 });
    await lib.recordProgress({ videoId: 'vidAAAAAAA02', title: 'Two', channelId: 'UCaaaaaaaaaaaaaaaaaaaaaa', duration: 60, position: 10, newSession: true, heard: 10 });
    await lib.removeFromHistory('vidAAAAAAA02');
    await lib.setSubscribed({ id: 'UCaaaaaaaaaaaaaaaaaaaaaa', name: 'A' }, true);
    assert.deepEqual(await lib.counts(), { watch: { live: 1, removed: 1 }, sub: { live: 1, removed: 0 } });
});

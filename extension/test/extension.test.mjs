// End to end: the built extension (dist/chrome) loaded into three separate Chromium profiles
// ("three computers"), syncing through a fake post box served over HTTP. The real content
// scripts run on fixture pages imitating desktop YouTube.
//
// A starts syncing and watches a video; B joins with A's invite code and gets A's history and
// subscription; a position A stopped at continues on B; B's like reaches A; C joins with the
// QR code (read from the page with jsQR) that a "phone" answers at the rendezvous.
//
// Run: NODE_PATH=$(npm root -g) node --test test/extension.test.mjs   (needs playwright + ffmpeg)

import test, { after, before } from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import http from 'node:http';
import { createRequire } from 'node:module';
import { tmpdir } from 'node:os';
import path from 'node:path';

import { build } from '../scripts/build.mjs';
import { answerJoin, parseCode } from '../src/lib/crypto.js';
import { FakePostBox } from './fake-postbox.mjs';
import { CHANNEL_A, watchPage } from './fixtures/youtube.mjs';

const require = createRequire(import.meta.url);
let chromium = null;
try {
    ({ chromium } = require('playwright'));
} catch (e) {}
const jsQR = require('jsqr');

const skip = !chromium ? 'playwright is not installed (run with NODE_PATH=$(npm root -g))' : false;
const box = new FakePostBox();
let server;
let url;
let extDir;
let work;
let clip;
const browsers = [];

before(async () => {
    if (!chromium) return;
    server = http.createServer(async (req, res) => {
        const chunks = [];
        for await (const c of req) chunks.push(c);
        const body = Buffer.concat(chunks).toString('utf8');
        const r = await box.fetch('http://localhost' + req.url, { method: req.method, headers: req.headers, body: body || undefined });
        res.writeHead(r.status, Object.fromEntries(r.headers));
        res.end(await r.text());
    });
    await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
    url = 'http://localhost:' + server.address().port;
    work = mkdtempSync(path.join(tmpdir(), 'ss-ext-'));
    extDir = build({ url, outDir: path.join(work, 'dist') }).results.find((r) => r.target === 'chrome').dir;
    const file = path.join(work, 'clip.webm');
    execFileSync('ffmpeg', ['-loglevel', 'error', '-y', '-f', 'lavfi', '-i', 'testsrc=size=160x90:rate=10',
        '-f', 'lavfi', '-i', 'sine=frequency=440', '-t', '30', '-c:v', 'libvpx', '-b:v', '100k',
        '-c:a', 'libopus', '-shortest', file]);
    clip = readFileSync(file);
});

after(async () => {
    for (const b of browsers) await b.ctx.close().catch(() => {});
    if (server) server.close();
    if (work) rmSync(work, { recursive: true, force: true });
});

/** A browser profile with the extension: `{ctx, id, page(path), msg(m)}`. */
async function launch(name) {
    const ctx = await chromium.launchPersistentContext(path.join(work, 'profile-' + name), {
        channel: 'chromium',
        headless: true,
        viewport: { width: 1200, height: 900 },
        args: ['--disable-extensions-except=' + extDir, '--load-extension=' + extDir, '--autoplay-policy=no-user-gesture-required']
    });
    await ctx.route('https://www.youtube.com/**', (route) => {
        const u = new URL(route.request().url());
        if (u.pathname === '/clip.webm') {
            const range = /bytes=(\d+)-(\d*)/.exec(route.request().headers().range || '');
            if (!range) return route.fulfill({ status: 200, contentType: 'video/webm', body: clip, headers: { 'Accept-Ranges': 'bytes' } });
            const start = Number(range[1]);
            const end = range[2] ? Math.min(Number(range[2]), clip.length - 1) : clip.length - 1;
            return route.fulfill({ status: 206, contentType: 'video/webm', body: clip.subarray(start, end + 1),
                headers: { 'Accept-Ranges': 'bytes', 'Content-Range': 'bytes ' + start + '-' + end + '/' + clip.length } });
        }
        return route.fulfill({ status: 200, contentType: 'text/html', body: watchPage({ signedIn: false }) });
    });
    // Thumbnails are not needed.
    await ctx.route('https://i.ytimg.com/**', (route) => route.fulfill({ status: 404, body: '' }));
    let [sw] = ctx.serviceWorkers();
    if (!sw) sw = await ctx.waitForEvent('serviceworker', { timeout: 20000 });
    const id = new URL(sw.url()).host;
    const lib = await ctx.newPage();
    const errors = [];
    lib.on('pageerror', (e) => errors.push(e.message));
    await lib.goto('chrome-extension://' + id + '/library/library.html#sync');
    const b = {
        name, ctx, id, lib, errors,
        msg: (m) => lib.evaluate((x) => chrome.runtime.sendMessage(x), m),
        open: async (hash) => {
            await lib.goto('chrome-extension://' + id + '/library/library.html#' + hash);
            await lib.waitForLoadState('domcontentloaded');
        }
    };
    browsers.push(b);
    return b;
}

async function waitFor(fn, what, timeout = 20000) {
    const end = Date.now() + timeout;
    for (;;) {
        const v = await fn();
        if (v) return v;
        if (Date.now() > end) throw new Error('timed out waiting for ' + what);
        await new Promise((r) => setTimeout(r, 250));
    }
}

/** Reads the QR code drawn on the page (an SVG) back into text. */
async function readQr(page) {
    const img = await page.evaluate(async () => {
        const svg = document.querySelector('svg.qr');
        const text = new XMLSerializer().serializeToString(svg);
        const src = URL.createObjectURL(new Blob([text], { type: 'image/svg+xml' }));
        const im = new Image();
        await new Promise((resolve, reject) => { im.onload = resolve; im.onerror = reject; im.src = src; });
        const c = document.createElement('canvas');
        c.width = im.width;
        c.height = im.height;
        const g = c.getContext('2d');
        g.drawImage(im, 0, 0);
        const d = g.getImageData(0, 0, c.width, c.height);
        return { w: c.width, h: c.height, data: Array.from(d.data) };
    });
    const res = jsQR(new Uint8ClampedArray(img.data), img.w, img.h);
    return res ? res.data : null;
}

test('three browsers sync through the post box', { skip, timeout: 240000 }, async () => {
    const a = await launch('a');
    const b = await launch('b');

    // A: start syncing from the Sync page.
    await a.lib.getByRole('button', { name: 'Start syncing' }).click();
    await a.lib.getByText(/^Synced /).first().waitFor();
    const stateA = await a.msg({ type: 'syncState' });
    assert.equal(stateA.syncing, true);
    assert.equal(stateA.url, url);
    assert.match(stateA.deviceName, / on /);

    // A watches a video on "YouTube" and subscribes there (signed out).
    const yt = await a.ctx.newPage();
    await yt.goto('https://www.youtube.com/watch?v=vidAAAAAAA01');
    await waitFor(async () => (await a.msg({ type: 'history' })).items.some((r) => r.k === 'vidAAAAAAA01'), 'A\'s history');
    const hist = (await a.msg({ type: 'history' })).items.find((r) => r.k === 'vidAAAAAAA01');
    assert.equal(hist.ti, 'First video');
    assert.equal(hist.ci, CHANNEL_A);
    await yt.waitForFunction(() => document.querySelector('ytd-subscribe-button-renderer button'));
    await yt.waitForTimeout(500);
    await yt.click('#sub');
    await yt.waitForFunction(() => document.querySelector('#sub').textContent.trim() === 'Subscribed');
    assert.deepEqual(await yt.evaluate(() => window.__prompts), [], 'YouTube never asked to sign in');
    // A stopped another video at 0:15 (as a phone would report it).
    await a.msg({ type: 'progress', videoId: 'vidCCCCCCC03', title: 'Third video', channelId: CHANNEL_A, channelName: 'Channel A',
        duration: 30, position: 15, newSession: true, heard: 15 });
    await a.msg({ type: 'syncNow' });

    // The invite shown on A's page is a QR code of the same text the background gives.
    await a.open('sync');
    await a.lib.getByRole('button', { name: 'Add a device' }).click();
    await a.lib.locator('svg.qr').waitFor();
    const invite = (await a.msg({ type: 'syncInvite' })).code;
    assert.equal(await readQr(a.lib), invite);
    assert.equal(parseCode(invite).url, url);

    // B: joins with the code pasted.
    await b.lib.getByPlaceholder('ss-sync:1:invite:…').fill(invite);
    await b.lib.getByRole('button', { name: 'Join', exact: true }).click();
    await b.lib.getByText(/^Synced /).first().waitFor();
    assert.ok((await b.msg({ type: 'history' })).items.some((r) => r.k === 'vidAAAAAAA01'), 'A\'s history reached B');
    assert.deepEqual((await b.msg({ type: 'subscriptions' })).items.map((s) => s.k), [CHANNEL_A]);
    await b.open('history');
    await b.lib.getByText('First video').waitFor();

    // B opens the video A stopped at 0:15: it continues there, with the note.
    const ytb = await b.ctx.newPage();
    await ytb.goto('https://www.youtube.com/watch?v=vidCCCCCCC03');
    const note = ytb.locator('streamshield-note');
    await note.waitFor({ timeout: 15000 });
    assert.match(await note.innerText(), /Resumed at 0:15/);
    await ytb.waitForFunction(() => document.querySelector('video').currentTime >= 14);
    // The page shows the synced subscription.
    await ytb.waitForFunction(() => document.querySelector('#sub').textContent.trim() === 'Subscribed');

    // B likes it; A sees it in Liked videos after syncing.
    await ytb.waitForTimeout(600);
    await ytb.click('#like');
    await ytb.waitForFunction(() => document.querySelector('#like').getAttribute('aria-pressed') === 'true');
    await b.msg({ type: 'syncNow' });
    await a.msg({ type: 'syncNow' });
    const liked = await a.msg({ type: 'list', list: 'LIKED' });
    assert.deepEqual(liked.items.map((r) => r.videoId), ['vidCCCCCCC03']);
    assert.equal(liked.items[0].ti, 'Third video');

    // C: joins by showing a code that a phone scans and answers at the rendezvous.
    const c = await launch('c');
    await c.lib.getByRole('button', { name: 'Join from another device' }).click();
    await c.lib.locator('svg.qr').waitFor();
    const joinCode = await readQr(c.lib);
    assert.match(joinCode, /^ss-sync:1:join:/);
    const answer = await answerJoin(joinCode, parseCode(invite).secret, url, 'Test phone');
    const put = await fetch(url + '/v1/rendezvous/' + answer.rid, {
        method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(answer.body)
    });
    assert.equal(put.status, 201);
    await c.lib.getByText('Joined with Test phone.').waitFor({ timeout: 20000 });
    assert.ok((await c.msg({ type: 'history' })).items.some((r) => r.k === 'vidAAAAAAA01'));
    assert.deepEqual((await c.msg({ type: 'list', list: 'LIKED' })).items.map((r) => r.videoId), ['vidCCCCCCC03']);

    // The devices list on C names all three browsers.
    await c.open('sync');
    await c.lib.getByText('This browser', { exact: true }).waitFor();
    const devices = (await c.msg({ type: 'syncDevices' })).devices;
    assert.equal(devices.length, 3);

    // Stop syncing on B: the library stays, the secret goes.
    await b.open('sync');
    await b.lib.getByRole('button', { name: 'Stop syncing on this browser' }).click();
    await b.lib.getByRole('dialog').getByRole('button', { name: 'Stop syncing' }).click();
    await b.lib.getByRole('button', { name: 'Start syncing' }).waitFor();
    assert.equal((await b.msg({ type: 'syncState' })).syncing, false);
    assert.ok((await b.msg({ type: 'history' })).items.length >= 2);
    assert.equal(await b.msg({ type: 'syncInvite' }).then((r) => r.code), null);

    // YouTube's own page cannot reach the extension at all (no externally_connectable).
    assert.equal(await ytb.evaluate(() => typeof (window.chrome && window.chrome.runtime && window.chrome.runtime.sendMessage)), 'undefined');
    for (const br of browsers) assert.deepEqual(br.errors, [], br.name + ' page errors');
});

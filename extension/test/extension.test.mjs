// End to end: the built extension (dist/chrome) loaded into three separate Chromium profiles
// ("three computers"), syncing through a fake post box served over HTTP. The real content
// scripts run on fixture pages imitating desktop YouTube.
//
// A starts syncing and watches a video; B joins with its join code pasted into A, after the
// check code (SPEC 6): No first (B does not join and shows a new code), then Yes; B gets A's
// history and subscription; a position A stopped at continues on B; B's like reaches A; C joins
// with the QR code (read from the page with jsQR) that a "phone" answers at the rendezvous, again
// No first, then Yes.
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
import {
    answerJoin, deriveSpaceKeys, joinCode as makeJoinCode, newJoinKeys, openBatch, parseCode, randomId, sealBatch
} from '../src/lib/crypto.js';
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
// The release notices (notice.json) the test server answers with, as raw.githubusercontent.com
// does (text/plain, CORS for any origin); null = 404.
let noticeFile = null;
let noticeRequests = 0;
const BUILD_NUMBER = '57';
const COMMIT = '0123456789abcdef0123456789abcdef01234567';

before(async () => {
    if (!chromium) return;
    server = http.createServer(async (req, res) => {
        if (req.url.startsWith('/notice.json')) {
            noticeRequests++;
            res.writeHead(noticeFile ? 200 : 404, { 'Content-Type': 'text/plain; charset=utf-8', 'Access-Control-Allow-Origin': '*' });
            res.end(noticeFile || '404: Not Found');
            return;
        }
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
    extDir = build({ url, outDir: path.join(work, 'dist'), buildNumber: BUILD_NUMBER, commit: COMMIT, noticeUrl: url + '/notice.json' })
        .results.find((r) => r.target === 'chrome').dir;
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

/** A browser profile with the extension (`dir`: another build of it): `{ctx, id, page(path), msg(m)}`. */
async function launch(name, dir = extDir) {
    const ctx = await chromium.launchPersistentContext(path.join(work, 'profile-' + name), {
        channel: 'chromium',
        headless: true,
        viewport: { width: 1200, height: 900 },
        args: ['--disable-extensions-except=' + dir, '--load-extension=' + dir, '--autoplay-policy=no-user-gesture-required']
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

// With SS_SCREENSHOTS=<folder>, the check code views, the release notice and About this build are
// saved there in light and dark, to look at.
const SHOTS = process.env.SS_SCREENSHOTS || '';

async function shot(page, name, panel = page.locator('.panel', { has: page.locator('.check') }).first()) {
    if (!SHOTS) return;
    for (const scheme of ['light', 'dark']) {
        await page.emulateMedia({ colorScheme: scheme });
        await page.waitForTimeout(300);   // buttons fade their colour (120 ms)
        await panel.screenshot({ path: path.join(SHOTS, name + '-' + scheme + '.png') });
    }
    await page.emulateMedia({ colorScheme: null });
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

/**
 * The extension's content script world in YouTube tab `page` of browser `b`, reached through the
 * DevTools protocol: returns `run(expression)`, which evaluates `expression` (awaiting a promise)
 * there and gives back its value.
 */
async function contentScriptOf(b, page) {
    const cdp = await b.ctx.newCDPSession(page);
    const contexts = [];
    cdp.on('Runtime.executionContextCreated', (e) => contexts.push(e.context));
    await cdp.send('Runtime.enable');
    const isolated = contexts.find((ctx) => ctx.auxData && ctx.auxData.type === 'isolated' && /FTATube/.test(ctx.name));
    assert.ok(isolated, 'the content script\'s world: ' + JSON.stringify(contexts.map((ctx) => [ctx.name, ctx.auxData && ctx.auxData.type])));
    return async (expression) => {
        const r = await cdp.send('Runtime.evaluate', { contextId: isolated.id, awaitPromise: true, returnByValue: true, expression });
        return r.result.value;
    };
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

    // The invite for a phone shown on A's page is a QR code of the same text the background
    // gives, and only a QR code: it holds the sync code, so it is not offered as text.
    await a.open('sync');
    await a.lib.getByRole('button', { name: 'Show a code for a phone' }).click();
    await a.lib.locator('svg.qr').waitFor();
    const invite = (await a.msg({ type: 'syncInvite' })).code;
    assert.equal(await readQr(a.lib), invite);
    assert.equal(parseCode(invite).url, url);
    assert.equal(await a.lib.getByRole('button', { name: /copy/i }).count(), 0);

    // B joins from A, browser to browser: B shows a join code (no secret in it), it is pasted
    // into A, and A answers at the post box. Both then show the check code; B joins only when
    // the person says they match.
    assert.equal(await b.lib.getByPlaceholder('ss-sync:1:invite:…').count(), 0, 'no invite to paste');
    await b.lib.getByRole('button', { name: 'Join from another device' }).click();
    const joinText = await b.lib.getByLabel('Join code').inputValue();
    assert.match(joinText, /^ss-sync:1:join:/);
    assert.equal(await readQr(b.lib), joinText);
    const answerOnA = async (code) => {
        await a.lib.getByLabel('Code from the other browser').fill(code);
        await a.lib.getByRole('button', { name: 'Add', exact: true }).click();
        const shown = a.lib.locator('.check-lead', { hasText: 'Check that the other browser shows' });
        await shown.waitFor();
        const check = (await shown.locator('.check-code').textContent()).trim();
        assert.match(check, /^\d{3} \d{3}$/);
        assert.equal((await shown.textContent()).replace(/\s+/g, ' ').trim(), 'Check that the other browser shows ' + check);
        return check;
    };
    const asked = (page, who) => page.getByRole('heading', { name: 'Does ' + who + ' show this code?' });
    // Also when the other device shows no number (someone else answered first, SPEC 6).
    const HINT = 'Join only if the numbers are the same. If they differ, or the other device shows no number, choose No for a new code.';
    const hint = async (page) => (await page.locator('.check .hint').textContent()).trim();

    // First answer: the person says No. B does not join, forgets it and shows a new code.
    const check1 = await answerOnA(joinText);
    await asked(b.lib, stateA.deviceName).waitFor({ timeout: 20000 });
    assert.equal((await b.lib.locator('.check-code').textContent()).trim(), check1, 'both show the same code');
    assert.equal(await hint(b.lib), HINT);
    await shot(a.lib, 'answered');
    await shot(b.lib, 'confirm');
    assert.equal((await b.msg({ type: 'syncState' })).syncing, false, 'not joined before Yes');
    await b.lib.getByRole('button', { name: 'No', exact: true }).click();
    await b.lib.getByText(/^Not joined/).waitFor();
    const joinText2 = await b.lib.getByLabel('Join code').inputValue();
    assert.notEqual(joinText2, joinText, 'a new code');
    assert.equal(await readQr(b.lib), joinText2);
    assert.equal((await b.msg({ type: 'syncState' })).syncing, false, 'No does not join');
    // A code someone else answered first (their answer still waits at the post box): A's
    // answer is refused in plain words (409 exists), with no check code.
    const taken = makeJoinCode(url, randomId(), (await newJoinKeys()).publicRaw);
    const first = await answerJoin(taken, crypto.getRandomValues(new Uint8Array(32)), url, 'Someone else');
    assert.equal((await fetch(url + '/v1/rendezvous/' + first.rid, {
        method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(first.body)
    })).status, 201);
    await a.lib.getByLabel('Code from the other browser').fill(taken);
    await a.lib.getByRole('button', { name: 'Add', exact: true }).click();
    await a.lib.getByText('This code was already used. Make a new one on the other browser.').waitFor();
    assert.equal(await a.lib.locator('.check-code').count(), 0, 'no check code for a refused answer');

    // The new code: Yes joins.
    const check2 = await answerOnA(joinText2);
    await asked(b.lib, stateA.deviceName).waitFor({ timeout: 20000 });
    assert.equal((await b.lib.locator('.check-code').textContent()).trim(), check2);
    await b.lib.getByRole('button', { name: 'Yes, join' }).click();
    await b.lib.getByText('Joined with ' + stateA.deviceName + '.').waitFor({ timeout: 20000 });
    await b.lib.getByText(/^Synced /).first().waitFor();
    // Not a join code: refused in plain words.
    await a.lib.getByLabel('Code from the other browser').fill(invite);
    await a.lib.getByRole('button', { name: 'Add', exact: true }).click();
    await a.lib.getByText(/That is not a code from FTATube/).waitFor();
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

    // The subscription B got from A: "Subscribed" pressed on B (right after Like there, as in
    // the owner's Firefox test) unsubscribes, B sends it and A hears of it; pressed again, A has
    // it back.
    const keys = await deriveSpaceKeys(parseCode(invite).secret);
    const subsSentBy = async (who) => {
        const out = [];
        for (const d of box.space(keys.spaceId).deltas.filter((x) => x.device === who)) {
            out.push(...(await openBatch(keys, who, 'delta', d.blob)).records.filter((r) => r.t === 'sub'));
        }
        return out;
    };
    const bId = (await b.msg({ type: 'syncState' })).deviceId;
    await ytb.waitForTimeout(600);
    await ytb.click('#like');
    await ytb.click('#sub');
    await ytb.waitForFunction(() => document.querySelector('#sub').textContent.trim() === 'Subscribe');
    assert.deepEqual(await ytb.evaluate(() => window.__prompts), [], 'YouTube never asked to sign in');
    await b.msg({ type: 'syncNow' });
    assert.deepEqual((await subsSentBy(bId)).map((r) => [r.k, r.x]), [[CHANNEL_A, true]], 'B sent the change');
    await a.msg({ type: 'syncNow' });
    assert.deepEqual((await a.msg({ type: 'subscriptions' })).items, [], 'unsubscribed on A');
    await ytb.waitForTimeout(600);
    await ytb.click('#like');
    await ytb.click('#sub');
    await ytb.waitForFunction(() => document.querySelector('#sub').textContent.trim() === 'Subscribed');
    await ytb.waitForFunction(() => document.querySelector('#like').getAttribute('aria-pressed') === 'true');
    await b.msg({ type: 'syncNow' });
    await a.msg({ type: 'syncNow' });
    assert.deepEqual((await a.msg({ type: 'subscriptions' })).items.map((s) => s.k), [CHANNEL_A], 'subscribed again on A');
    assert.deepEqual((await a.msg({ type: 'list', list: 'LIKED' })).items.map((r) => r.videoId), ['vidCCCCCCC03']);

    // C: joins by showing a code that a phone scans and answers at the rendezvous. The phone
    // shows the check code once its PUT succeeded; C asks whether it matches.
    const c = await launch('c');
    await c.lib.getByRole('button', { name: 'Join from another device' }).click();
    await c.lib.locator('svg.qr').waitFor();
    const phoneAnswers = async (from) => {
        const joinCode = await readQr(c.lib);
        assert.match(joinCode, /^ss-sync:1:join:/);
        const answer = await answerJoin(joinCode, parseCode(invite).secret, url, from);
        const put = await fetch(url + '/v1/rendezvous/' + answer.rid, {
            method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(answer.body)
        });
        assert.equal(put.status, 201);
        return answer.check;
    };
    // A phone that sends no name is "your phone". No: not joined.
    const phoneCheck1 = await phoneAnswers('');
    await asked(c.lib, 'your phone').waitFor({ timeout: 20000 });
    assert.equal((await c.lib.locator('.check-code').textContent()).trim(), phoneCheck1);
    assert.equal(await hint(c.lib), HINT);
    await c.lib.getByRole('button', { name: 'No', exact: true }).click();
    await c.lib.getByText(/^Not joined/).waitFor();
    assert.equal((await c.msg({ type: 'syncState' })).syncing, false, 'No does not join');
    // The new code, answered by "Test phone": Yes joins.
    const phoneCheck2 = await phoneAnswers('Test phone');
    await asked(c.lib, 'Test phone').waitFor({ timeout: 20000 });
    assert.equal((await c.lib.locator('.check-code').textContent()).trim(), phoneCheck2);
    assert.equal((await c.msg({ type: 'syncState' })).syncing, false, 'not joined before Yes');
    await c.lib.getByRole('button', { name: 'Yes, join' }).click();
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

    // Nor can the content script's world read storage.local, where the sync code is kept.
    const inTab = await contentScriptOf(a, yt);
    const probe = await inTab('(async () => { try { const v = await chrome.storage.local.get(null); return "read " + Object.keys(v).join(","); }' +
        ' catch (e) { return "refused: " + e.message; } })()');
    assert.match(probe, /^refused/);
    // (The probe itself works: the same code in the extension's page reads it.)
    assert.match(await a.lib.evaluate(() => chrome.storage.local.get(null).then((v) => Object.keys(v).join(','))), /sync/);

    // The library page draws a section again only for changes it shows: progress at most once a
    // minute, and nothing while the tab is hidden (drawn when shown).
    const mark = () => a.lib.evaluate(() => document.querySelector('#main > :last-child').setAttribute('data-mark', '1'));
    const marked = () => a.lib.evaluate(() => !!document.querySelector('#main [data-mark]'));
    const progress = { type: 'progress', videoId: 'vidAAAAAAA01', title: 'First video', channelId: CHANNEL_A, channelName: 'Channel A', duration: 30, heard: 1 };
    await a.open('history');
    await a.lib.getByText('First video').first().waitFor();
    await mark();
    await a.msg({ ...progress, position: 20 });
    await a.lib.waitForTimeout(1200);
    assert.equal(await marked(), true, 'History follows progress at most once a minute');
    await a.open('subscriptions');
    await a.lib.getByText('Channel A').first().waitFor();
    await mark();
    await a.msg({ ...progress, position: 21 });
    await a.lib.waitForTimeout(1200);
    assert.equal(await marked(), true, 'progress does not redraw Subscriptions');
    await a.lib.evaluate(() => Object.defineProperty(document, 'hidden', { configurable: true, get: () => true }));
    await a.msg({ type: 'unsubscribe', channelId: CHANNEL_A });
    await a.lib.waitForTimeout(1200);
    assert.equal(await marked(), true, 'not redrawn while hidden');
    await a.lib.evaluate(() => {
        Object.defineProperty(document, 'hidden', { configurable: true, get: () => false });
        document.dispatchEvent(new Event('visibilitychange'));
    });
    await waitFor(async () => !(await marked()), 'the page drawn again when shown', 5000);
    assert.equal(await a.lib.getByText('Channel A').count(), 0);
    for (const br of browsers) assert.deepEqual(br.errors, [], br.name + ' page errors');
});

test('a build with no post box built in (the published one) asks for the address first; the join code then carries it', { skip, timeout: 120000 }, async () => {
    const bareDir = build({ url: '', outDir: path.join(work, 'dist-bare'), noticeUrl: url + '/notice.json' }).results.find((r) => r.target === 'chrome').dir;
    const b = await launch('bare', bareDir);
    const lib = b.lib;
    await lib.getByText('First, your post box address').waitFor({ timeout: 15000 });
    const joinBtn = lib.locator('button', { hasText: 'Join from another device' });
    const startBtn = lib.locator('button', { hasText: 'Start syncing' });
    assert.equal(await joinBtn.isDisabled(), true);
    assert.equal(await startBtn.isDisabled(), true);
    assert.ok(await lib.getByText('Settings → Sync → Post box', { exact: false }).count() > 0, 'says where the phone shows it');
    assert.equal((await b.msg({ type: 'syncState' })).url, '');
    assert.equal((await b.msg({ type: 'syncStart' })).code, 'no_post_box');

    // Something that is not an address is refused and nothing is saved.
    const input = lib.locator('input[aria-label="Post box address"]');
    await input.fill('not an address');
    await lib.locator('button', { hasText: 'Save' }).first().click();
    await lib.getByText('That address does not look right.').waitFor({ timeout: 5000 });
    assert.equal((await b.msg({ type: 'syncState' })).url, '');

    // The post box's address: saved after it answers, and Join and Start can go.
    await input.fill(url);
    await lib.locator('button', { hasText: 'Save' }).first().click();
    await waitFor(async () => !(await lib.locator('button', { hasText: 'Join from another device' }).isDisabled()), 'Join enabled');
    assert.equal(await lib.getByText('First, your post box address').count(), 0);
    assert.equal((await b.msg({ type: 'syncState' })).url, url);
    await lib.locator('button', { hasText: 'Join from another device' }).click();
    const code = await waitFor(() => lib.locator('input[aria-label="Join code"]').inputValue().catch(() => ''), 'the join code');
    assert.equal(parseCode(code).url, url);
    assert.deepEqual(b.errors, []);
});

test('a phone answer naming a post box this computer cannot reach (the emulator\'s 10.0.2.2): a plain error naming it, nothing joined; Yes again joins once it answers', { skip, timeout: 120000 }, async () => {
    // The phone's library, on the fake post box.
    const secret = crypto.getRandomValues(new Uint8Array(32));
    const keys = await deriveSpaceKeys(secret);
    const made = await fetch(url + '/v1/spaces/' + keys.spaceId, {
        method: 'PUT', body: '{}',
        headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + keys.authToken, 'X-Device': 'phoneDeviceIdAAAAAAAAAA' }
    });
    assert.equal(made.status, 201);
    // The address the phone names: accepts the connection and never answers, until `silent` is
    // turned off (then it is the fake post box).
    let silent = true;
    let asked = 0;
    const far = http.createServer(async (req, res) => {
        asked++;
        res.on('error', () => {});
        const chunks = [];
        for await (const c of req) chunks.push(c);
        if (silent) return;
        const body = Buffer.concat(chunks).toString('utf8');
        const r = await box.fetch('http://localhost' + req.url, { method: req.method, headers: req.headers, body: body || undefined });
        res.writeHead(r.status, Object.fromEntries(r.headers));
        res.end(await r.text());
    });
    await new Promise((resolve) => far.listen(0, '127.0.0.1', resolve));
    const farUrl = 'http://127.0.0.1:' + far.address().port;
    try {
        const j = await launch('far');
        await j.lib.getByRole('button', { name: 'Join from another device' }).click();
        await j.lib.locator('svg.qr').waitFor();
        const answer = await answerJoin(await readQr(j.lib), secret, farUrl, 'Test phone');
        const put = await fetch(url + '/v1/rendezvous/' + answer.rid, {
            method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(answer.body)
        });
        assert.equal(put.status, 201);
        await j.lib.getByRole('heading', { name: 'Does Test phone show this code?' }).waitFor({ timeout: 20000 });
        const yes = j.lib.getByRole('button', { name: 'Yes, join' });
        await yes.click();
        await j.lib.getByText('Joining…').waitFor();
        const started = Date.now();
        const error = j.lib.getByText(/^Could not reach the post box at /);
        await error.waitFor({ timeout: 30000 });
        assert.ok(Date.now() - started < 25000, 'ended by the join limit (15 s), not left waiting');
        assert.equal((await error.textContent()).trim(),
            'Could not reach the post box at ' + farUrl + '. Check that this computer can open it, then try again.');
        assert.ok(asked > 0, 'the address the phone named was asked');
        const st = await j.msg({ type: 'syncState' });
        assert.equal(st.syncing, false, 'nothing joined');
        assert.equal(st.pending, 0);
        assert.equal(st.lastError, '', 'the status line is not touched');
        // The same answer, once the address works from this computer.
        assert.equal(await yes.isDisabled(), false);
        silent = false;
        await yes.click();
        await j.lib.getByText('Joined with Test phone.').waitFor({ timeout: 20000 });
        assert.equal((await j.msg({ type: 'syncState' })).url, farUrl);
        assert.deepEqual(j.errors, []);
    } finally {
        far.closeAllConnections();
        far.close();
    }
});

test('release notices: the first for the extension, until dismissed, read once a day; About this build and Copy diagnostics; not for YouTube tabs', { skip, timeout: 120000 }, async () => {
    noticeFile = JSON.stringify({ notices: [
        { id: 'phone-only', text: 'Only for the phone app.', platform: 'app', fixedIn: 48 },
        { id: 'ended', text: 'This one has ended.', until: '2020-01-31' },
        { id: 'player', text: 'YouTube changed its player: resume points may not work until the next update.', platform: 'extension', colour: 'red' },
        { id: 'everyone', text: 'A second notice <b>for everyone</b>.' }
    ] });
    const requestsBefore = noticeRequests;
    const n = await launch('notices');
    const lib = n.lib;
    const banner = lib.locator('.notice');
    await banner.getByText('YouTube changed its player', { exact: false }).waitFor({ timeout: 15000 });
    assert.equal(await banner.count(), 1);
    await shot(lib, 'notice', banner);
    // The file's text stays text.
    await banner.getByRole('button', { name: 'Dismiss' }).click();
    await banner.getByText('A second notice <b>for everyone</b>.').waitFor();
    assert.equal(await banner.locator('b').count(), 0);
    // On every section, and kept: opened again, the page does not read the file again that day.
    await lib.reload();
    await lib.getByRole('heading', { name: 'Sync', exact: true }).waitFor();
    await banner.getByText('A second notice', { exact: false }).waitFor();
    await n.open('history');
    await lib.getByRole('heading', { name: 'History', exact: true }).waitFor();
    assert.equal(await banner.count(), 1);
    assert.equal(noticeRequests - requestsBefore, 1, 'read once');
    await banner.getByRole('button', { name: 'Dismiss' }).click();
    await waitFor(async () => (await banner.count()) === 0, 'the banner gone');
    await lib.reload();
    await lib.getByRole('heading', { name: 'History', exact: true }).waitFor();
    assert.equal((await n.msg({ type: 'notice' })).notice, null);
    assert.equal(await banner.count(), 0);
    // No host permission was needed for it (CORS).
    const manifest = await lib.evaluate(() => chrome.runtime.getManifest());
    assert.deepEqual(manifest.host_permissions, ['https://www.youtube.com/*']);
    assert.equal(manifest.version, '1.0.' + BUILD_NUMBER);

    // About this build, then Copy diagnostics while syncing.
    await n.open('sync');
    await lib.getByRole('button', { name: 'Start syncing' }).click();
    await lib.getByText(/^Synced /).first().waitFor();
    await n.msg({ type: 'progress', videoId: 'vidAAAAAAA01', title: 'First video', channelId: CHANNEL_A, channelName: 'Channel A',
        duration: 30, position: 15, newSession: true, heard: 15 });
    await lib.locator('summary', { hasText: 'Advanced' }).click();
    assert.equal((await lib.locator('.build-line').textContent()).trim(), 'Version 1.0.' + BUILD_NUMBER + ' · commit 0123456 · sync format 1');
    await lib.evaluate(() => {
        window.__copied = null;
        Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText: async (t) => { window.__copied = t; } } });
    });
    await lib.getByRole('button', { name: 'Copy diagnostics' }).click();
    await lib.getByText('Copied.', { exact: false }).waitFor();
    const text = await lib.evaluate(() => window.__copied);
    assert.match(text, /^FTATube Sync diagnostics, \d{4}-\d{2}-\d{2}T/);
    assert.match(text, new RegExp('^Extension: 1\\.0\\.' + BUILD_NUMBER + ', commit ' + COMMIT + ', sync format 1$', 'm'));
    assert.match(text, /^Browser: (Chromium|Google Chrome|Chrome) \d+/m);
    assert.match(text, /^OS: \S+/m);
    assert.match(text, /^Sync: on$/m);
    assert.match(text, /^Last sync: \d{4}-\d{2}-\d{2}T[\d:]+Z$/m);
    assert.match(text, /^Last error: none$/m);
    assert.match(text, /^Records: watch 1$/m);
    const st = await n.msg({ type: 'syncState' });
    const { sync } = await lib.evaluate(() => chrome.storage.local.get('sync'));
    for (const secret of [url, 'localhost', st.deviceName, st.deviceId, sync.s]) {
        assert.ok(!text.includes(secret), 'not copied: ' + secret);
    }
    // Where the clipboard refuses, the text is shown selected to copy by hand.
    await lib.evaluate(() => {
        Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText: async () => { throw new Error('denied'); } } });
    });
    await lib.getByRole('button', { name: 'Copy diagnostics' }).click();
    const area = lib.getByLabel('Diagnostics');
    await area.waitFor();
    assert.match(await area.inputValue(), /^Sync: on$/m);
    await lib.getByText('Press Ctrl+C to copy.').waitFor();
    await shot(lib, 'about', lib.locator('details.advanced .panel'));

    // A YouTube tab's content script may ask only what it needs (FROM_TABS in background.js):
    // diagnostics, notices, the sync state and an invitation (it carries the secret) are refused
    // to it, here in a browser that syncs.
    const yt = await n.ctx.newPage();
    await yt.goto('https://www.youtube.com/watch?v=vidAAAAAAA01');
    const inTab = await contentScriptOf(n, yt);
    const fromTab = (m) => inTab('(async () => { try { return await chrome.runtime.sendMessage(' + JSON.stringify(m) + '); }' +
        ' catch (e) { return { thrown: e.message }; } })()');
    for (const m of [{ type: 'diagnostics' }, { type: 'notice' }, { type: 'dismissNotice', id: 'x' }, { type: 'syncState' }, { type: 'syncInvite' },
        { type: 'continueOffer' }, { type: 'dismissContinue', videoId: 'vidAAAAAAA01', watchedAt: 1 }]) {
        assert.deepEqual(await fromTab(m), { error: 'not allowed' }, m.type);
    }
    assert.deepEqual((await lib.evaluate(() => chrome.storage.local.get('dismissedNotices'))).dismissedNotices, ['player', 'everyone']);
    // (The way works: what a tab may ask is answered.)
    assert.equal(typeof (await fromTab({ type: 'resumeFor', videoId: 'vidAAAAAAA01' })).at, 'number');
    await yt.close();

    assert.deepEqual(n.errors, []);
    noticeFile = null;
});

test('continue from another device: a card on Home and a line in the popup until dismissed, opened or watched here, never while not syncing; the popup syncs when stale', { skip, timeout: 180000 }, async () => {
    const a = await launch('continue');
    await a.lib.getByRole('button', { name: 'Start syncing' }).click();
    await a.lib.getByText(/^Synced /).first().waitFor();
    // A phone in the same space sends what it watched (as its delta would).
    const keys = await deriveSpaceKeys(parseCode((await a.msg({ type: 'syncInvite' })).code).secret);
    const PHONE = 'testPhoneDevice01';
    const phoneSends = async (records) => {
        box.inject(keys.spaceId, PHONE, await sealBatch(keys, PHONE, 'delta', { v: 1, device: PHONE, name: 'Test phone', at: Date.now(), records }));
        await a.msg({ type: 'syncNow' });
    };
    const watched = (k, ti, l, p, more = {}) => ({ t: 'watch', k, u: l, d: PHONE, x: false, p, n: 600, f: p / 600, f0: l, l, m: false, ti, cn: 'Channel A', ci: CHANNEL_A, ...more });
    const dismissedKey = async (page = a.lib) => (await page.evaluate(() => chrome.storage.local.get('continueDismissed'))).continueDismissed;
    const card = a.lib.locator('.offer');
    const rowTitles = () => a.lib.locator('.row .vtitle').allTextContents();

    // A Home left open: the card goes once the watching is an hour old (at the next tick of the
    // page's 30 s clock or when it is shown again; here the latter).
    const WINDOW = 60 * 60 * 1000;
    const lx = Date.now() - WINDOW + 6000;
    await phoneSends([watched('vidEXPIRE001', 'Expiring video', lx, 125)]);
    await a.open('home');
    await card.waitFor();
    assert.equal(await card.locator('.offer-title').textContent(), 'Continue Expiring video');
    await a.lib.waitForTimeout(Math.max(0, lx + WINDOW + 300 - Date.now()));
    await a.lib.evaluate(() => document.dispatchEvent(new Event('visibilitychange')));
    await waitFor(async () => (await card.count()) === 0, 'the card gone once an hour old');
    assert.deepEqual(await rowTitles(), ['Expiring video']);

    const at = Date.now() - 3 * 60 * 1000;
    await phoneSends([
        watched('vidPHONE0001', 'Phone video', at, 125),
        // Watched two days ago, versioned now (as when the phone joined): in the row, not offered.
        watched('vidOLDPHONE1', 'Old phone video', Date.now() - 2 * 86400000, 60, { u: Date.now() })
    ]);

    // Home: the card at the top of Continue watching, the video not again in the row under it.
    await a.lib.reload();   // (already on Home, which follows progress only once a minute)
    await card.waitFor();
    assert.equal(await card.locator('.offer-title').textContent(), 'Continue Phone video');
    assert.equal(await card.locator('.offer-detail').textContent(), 'From 2:05 on Test phone · 3 min ago');
    const href = 'https://www.youtube.com/watch?v=vidPHONE0001&t=125s';
    assert.equal(await card.getByRole('link', { name: 'Continue', exact: true }).getAttribute('href'), href);
    assert.equal(await card.getByRole('button', { name: 'Dismiss' }).count(), 1);
    await shot(a.lib, 'continue-home', a.lib.locator('main'));
    assert.deepEqual(await rowTitles(), ['Expiring video', 'Old phone video']);
    assert.ok(await a.lib.evaluate(() => {
        const h2 = [...document.querySelectorAll('h2')].find((e) => e.textContent === 'Continue watching');
        return !!h2 && h2.nextElementSibling === document.querySelector('.offer');
    }), 'the card is the first thing under "Continue watching"');

    // The popup: one line at the top, opening the video there in a new tab. It is in place
    // before the rest is drawn, so nothing moves down under the pointer.
    const popup = await a.ctx.newPage();
    const popupErrors = [];
    popup.on('pageerror', (e) => popupErrors.push(e.message));
    const watchFirstDraw = () => {
        document.addEventListener('DOMContentLoaded', () => {
            const video = document.getElementById('video');
            new MutationObserver((list, observer) => {
                if (!video.firstChild) return;
                window.__lineBeforeCard = !document.getElementById('continue').hidden;
                observer.disconnect();
            }).observe(video, { childList: true });
        });
    };
    await popup.addInitScript(watchFirstDraw);
    await popup.goto('chrome-extension://' + a.id + '/popup/popup.html');
    const line = popup.locator('#continue .offer');
    await line.waitFor();
    assert.equal(await line.locator('.offer-title').textContent(), 'Continue Phone video');
    assert.equal(await line.locator('.offer-detail').textContent(), 'From 2:05 on Test phone · 3 min ago');
    const link = line.locator('a.offer-link');
    assert.equal(await link.getAttribute('href'), href);
    assert.equal(await link.getAttribute('target'), '_blank');
    assert.equal(await popup.evaluate(() => document.querySelector('header').nextElementSibling.id), 'continue');
    await waitFor(() => popup.evaluate(() => window.__lineBeforeCard !== undefined), 'the popup drawn');
    assert.equal(await popup.evaluate(() => window.__lineBeforeCard), true, 'the line was there before the video card');
    if (SHOTS) await popup.setViewportSize({ width: 340, height: 300 });
    await shot(popup, 'continue-popup', popup.locator('body'));

    // Home scrolled down to the uploads keeps them in place when the card above goes. (A long
    // uploads list stands in for real ones: without room below, the page would only be clamped.)
    await a.lib.addStyleTag({ content: 'main { padding-bottom: 3000px !important; }' });
    await a.lib.evaluate(() => window.scrollTo(0, document.querySelector('[data-anchor]').getBoundingClientRect().top + window.scrollY - 40));
    const anchorTop = () => a.lib.evaluate(() => Math.round(document.querySelector('[data-anchor]').getBoundingClientRect().top));
    const scrolled = await a.lib.evaluate(() => window.scrollY);
    const anchorBefore = await anchorTop();
    assert.equal(anchorBefore, 40);
    assert.ok(scrolled > 150, 'scrolled down past the card (' + scrolled + ')');

    // Dismissed in the popup: kept on this browser as videoId@l, gone from the popup and Home,
    // and the video is back in the row.
    await line.getByRole('button', { name: 'Dismiss' }).click();
    await waitFor(() => popup.locator('#continue').isHidden(), 'the popup line gone');
    assert.equal(await dismissedKey(), 'vidPHONE0001@' + at);
    await waitFor(async () => (await card.count()) === 0, 'the Home card gone');
    await waitFor(async () => (await rowTitles()).length === 3, 'the video back in the row');
    assert.equal(await anchorTop(), anchorBefore, 'the uploads stayed where they were on screen');
    assert.ok(await a.lib.evaluate(() => window.scrollY) < scrolled, 'scrolled up by the card');
    assert.equal((await a.msg({ type: 'continueOffer' })).offer, null);

    // The phone goes on with it: a new offer. The popup, already used (the Dismiss click), does
    // not put it in above what may be under the pointer; it shows at the next open.
    const at2 = Date.now() - 1000;
    await phoneSends([watched('vidPHONE0001', 'Phone video', at2, 200)]);
    await a.lib.reload();   // (Home follows progress only once a minute)
    await card.waitFor();
    assert.equal(await card.locator('.offer-detail').textContent(), 'From 3:20 on Test phone · just now');
    await popup.waitForTimeout(1000);
    assert.equal(await popup.locator('#continue').isHidden(), true, 'not inserted into a popup in use');
    await popup.reload();
    await line.waitFor();
    assert.equal(await line.locator('.offer-detail').textContent(), 'From 3:20 on Test phone · just now');
    // Dismissed here with the card's X.
    await card.getByRole('button', { name: 'Dismiss' }).click();
    await waitFor(async () => (await card.count()) === 0, 'the card dismissed');
    assert.equal(await dismissedKey(), 'vidPHONE0001@' + at2);

    // Another video on the phone is offered, until something is watched on this browser.
    await phoneSends([watched('vidPHONE0002', 'Second phone video', Date.now() - 500, 90)]);
    assert.equal((await a.msg({ type: 'continueOffer' })).offer.videoId, 'vidPHONE0002');
    await a.msg({ type: 'progress', videoId: 'vidLOCAL0001', title: 'Here', channelId: CHANNEL_A, channelName: 'Channel A',
        duration: 300, position: 30, newSession: true, heard: 30 });
    assert.equal((await a.msg({ type: 'continueOffer' })).offer, null);

    // A popup nobody has touched yet shows an offer that a sync brings while it is open; opening
    // it counts as dismissing it (the line would otherwise stay for the hour if the tab never
    // played). The phone's clock is a little ahead (newer than what played here just now).
    const fresh = await a.ctx.newPage();
    fresh.on('pageerror', (e) => popupErrors.push(e.message));
    await fresh.goto('chrome-extension://' + a.id + '/popup/popup.html');
    await fresh.locator('#status').filter({ hasText: /^Synced / }).waitFor();
    assert.equal(await fresh.locator('#continue').isHidden(), true);
    const at3 = Date.now() + 2000;
    await phoneSends([watched('vidAAAAAAA01', 'First video', at3, 120)]);
    const freshLine = fresh.locator('#continue .offer');
    await freshLine.waitFor();
    assert.equal(await freshLine.locator('.offer-title').textContent(), 'Continue First video');
    const [opened] = await Promise.all([a.ctx.waitForEvent('page'), freshLine.locator('a.offer-link').click()]);
    await waitFor(async () => (await dismissedKey()) === 'vidAAAAAAA01@' + at3, 'opening the popup line dismisses it');
    assert.equal((await a.msg({ type: 'continueOffer' })).offer, null);
    await opened.close();
    await fresh.close();

    // So does Home's Continue (here the library tab goes to the video itself).
    const at4 = Date.now() + 3000;
    await phoneSends([watched('vidCCCCCCC03', 'Third video', at4, 150)]);
    // Already on Home (open('home') would not draw it again), and Home still shows the First
    // video card dismissed in the popup until its debounced redraw; a click there opened that
    // video and dismissed it again (GitHub run 52049104221). Drawn afresh, and this video's card.
    await a.lib.reload();
    const third = card.filter({ hasText: 'Continue Third video' });
    await third.waitFor();
    await Promise.all([a.lib.waitForURL(/youtube\.com\/watch/), third.getByRole('link', { name: 'Continue', exact: true }).click()]);
    await waitFor(async () => (await dismissedKey(popup)) === 'vidCCCCCCC03@' + at4,
        'opening the Home card dismisses it');
    await a.open('history');

    // The popup asks for a sync when the last one is more than 2 minutes old, and not otherwise.
    const pulls = () => box.requests.filter((r) => r.method === 'GET' && r.path === '/v1/spaces/' + keys.spaceId + '/batches').length;
    await a.lib.evaluate(() => chrome.storage.local.get('syncStatus').then(({ syncStatus }) =>
        chrome.storage.local.set({ syncStatus: { ...syncStatus, lastOk: Date.now() - 3 * 60 * 1000, lastErrorAt: 0 } })));
    let before = pulls();
    await popup.reload();
    await waitFor(() => pulls() > before, 'a sync from the popup');
    await waitFor(async () => !(await a.msg({ type: 'syncState' })).running, 'the sync done');
    before = pulls();
    await popup.reload();
    await popup.locator('#status').filter({ hasText: /^Synced / }).waitFor();
    await popup.waitForTimeout(1000);
    assert.equal(pulls(), before, 'no sync when the last one was just now');
    assert.equal(await popup.locator('#continue').isHidden(), true);

    // Nothing while not syncing (as the app): the records stay, the offer does not.
    const at5 = Date.now() + 4000;
    await phoneSends([watched('vidPHONE0005', 'Fifth phone video', at5, 100)]);
    assert.equal((await a.msg({ type: 'continueOffer' })).offer.videoId, 'vidPHONE0005');
    assert.deepEqual(await a.msg({ type: 'syncStop' }), { ok: true });
    assert.equal((await a.msg({ type: 'continueOffer' })).offer, null);
    await a.open('home');
    await a.lib.locator('.row .vtitle', { hasText: 'Fifth phone video' }).waitFor();
    assert.equal(await card.count(), 0);
    await popup.reload();
    await popup.locator('#status').filter({ hasText: /./ }).waitFor();
    await popup.waitForTimeout(500);
    assert.equal(await popup.locator('#continue').isHidden(), true);

    assert.deepEqual(popupErrors, []);
    assert.deepEqual(a.errors, []);
});

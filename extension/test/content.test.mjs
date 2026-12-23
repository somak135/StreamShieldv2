// The content scripts on small pages imitating desktop YouTube (headless Chromium, Playwright):
// progress recording, resume and its note, and Subscribe / Like taken over only when signed out.
//
// Run: NODE_PATH=$(npm root -g) node --test test/content.test.mjs   (needs playwright + ffmpeg)

import test, { after, before } from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { mkdtempSync, readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { CHANNEL_A, CHANNEL_B, CHANNEL_C, CHANNEL_D, FAKE_BACKGROUND, channelPage, watchPage } from './fixtures/youtube.mjs';

const require = createRequire(import.meta.url);
let chromium;
try {
    ({ chromium } = require('playwright'));
} catch (e) {
    chromium = null;
}

const here = path.dirname(fileURLToPath(import.meta.url));
const pageJs = readFileSync(path.join(here, '../src/content/page.js'), 'utf8');
const contentJs = readFileSync(path.join(here, '../src/content/content.js'), 'utf8');

let browser;
let clip;

before(async () => {
    if (!chromium) return;
    const file = path.join(mkdtempSync(path.join(tmpdir(), 'ss-sync-')), 'clip.webm');
    execFileSync('ffmpeg', ['-loglevel', 'error', '-y', '-f', 'lavfi', '-i', 'testsrc=size=160x90:rate=10',
        '-f', 'lavfi', '-i', 'sine=frequency=440', '-t', '30', '-c:v', 'libvpx', '-b:v', '100k',
        '-c:a', 'libopus', '-shortest', file]);
    clip = readFileSync(file);
    browser = await chromium.launch();
});

after(async () => {
    if (browser) await browser.close();
});

async function open(url, { signedIn = false, kind = 'watch', setup = '' } = {}) {
    const context = await browser.newContext({ viewport: { width: 1000, height: 800 } });
    await context.route('https://www.youtube.com/**', (route) => {
        const u = new URL(route.request().url());
        if (u.pathname === '/clip.webm') {
            // Byte ranges, or the player cannot seek.
            const range = /bytes=(\d+)-(\d*)/.exec(route.request().headers().range || '');
            if (!range) {
                return route.fulfill({ status: 200, contentType: 'video/webm', body: clip, headers: { 'Accept-Ranges': 'bytes' } });
            }
            const start = Number(range[1]);
            const end = range[2] ? Math.min(Number(range[2]), clip.length - 1) : clip.length - 1;
            return route.fulfill({
                status: 206, contentType: 'video/webm', body: clip.subarray(start, end + 1),
                headers: { 'Accept-Ranges': 'bytes', 'Content-Range': 'bytes ' + start + '-' + end + '/' + clip.length }
            });
        }
        const body = kind === 'channel' ? channelPage({ signedIn }) : watchPage({ signedIn });
        return route.fulfill({ status: 200, contentType: 'text/html', body });
    });
    const page = await context.newPage();
    // As a document_start content script: before the page's own scripts.
    await page.addInitScript({ content: FAKE_BACKGROUND + setup + '\n' + pageJs + '\n' + contentJs });
    await page.goto(url);
    return { page, context };
}

const sent = (page, type) => page.evaluate((t) => window.__sent.filter((m) => m.type === t), type);
const waitSent = (page, fnText, timeout = 15000) => page.waitForFunction(fnText, null, { timeout });

const skip = !chromium ? 'playwright is not installed (run with NODE_PATH=$(npm root -g))' : false;

test('progress: a session, every few seconds, heard seconds, pause, leaving the video', { skip }, async () => {
    const { page, context } = await open('https://www.youtube.com/watch?v=vidAAAAAAA01');
    try {
        await waitSent(page, 'window.__sent.some(m => m.type === "progress" && m.newSession)');
        const first = (await sent(page, 'progress'))[0];
        assert.equal(first.videoId, 'vidAAAAAAA01');
        assert.equal(first.newSession, true);
        assert.equal(first.title, 'First video');
        assert.equal(first.channelId, CHANNEL_A);
        assert.equal(first.channelName, 'Channel A');
        assert.equal(first.duration, 30);
        assert.equal(first.music, false);
        // resumeFor was asked before the first write.
        const order = await page.evaluate(() => window.__sent.map((m) => m.type));
        assert.ok(order.indexOf('resumeFor') < order.indexOf('progress'));

        await page.waitForTimeout(2500);
        const ticks = await sent(page, 'progress');
        assert.ok(ticks.length >= 3, 'periodic writes: ' + ticks.length);
        assert.equal(ticks.filter((m) => m.newSession).length, 1, 'one session');
        const heard = ticks.reduce((s, m) => s + m.heard, 0);
        const pos = await page.evaluate(() => document.querySelector('video').currentTime);
        assert.ok(heard >= pos - 2 && heard <= pos + 1, 'heard ' + heard + ' vs played ' + pos);

        // A seek forward is not heard.
        await page.evaluate(() => { document.querySelector('video').currentTime = 20; });
        await page.waitForTimeout(900);
        const afterSeek = (await sent(page, 'progress')).reduce((s, m) => s + m.heard, 0);
        assert.ok(afterSeek - heard <= 3, 'a seek does not count as heard');

        // Pause: where it stopped is written at once (unless the last write already had it), and
        // nothing more while paused.
        await page.waitForTimeout(700);
        const at = await page.evaluate(() => {
            const v = document.querySelector('video');
            v.pause();
            return Math.floor(v.currentTime);
        });
        await waitSent(page, 'window.__sent.filter(m => m.type === "progress").at(-1).position === ' + at);
        const count = (await sent(page, 'progress')).length;
        await page.waitForTimeout(1000);
        assert.equal((await sent(page, 'progress')).length, count, 'no writes while paused');

        // Another video: the first one's place is kept, the second gets its own session.
        await page.evaluate(() => window.__navigate('/watch?v=vidBBBBBBB02'));
        await waitSent(page, 'window.__sent.some(m => m.type === "progress" && m.videoId === "vidBBBBBBB02" && m.newSession)');
        const all = await sent(page, 'progress');
        const b = all.find((m) => m.videoId === 'vidBBBBBBB02');
        assert.equal(b.music, true, 'category Music');
        assert.equal(b.title, 'Second video');
        assert.ok(all.filter((m) => m.videoId === 'vidAAAAAAA01').every((m) => m.position <= 30));
    } finally {
        await context.close();
    }
});

test('progress: nothing while an ad plays', { skip }, async () => {
    const { page, context } = await open('https://www.youtube.com/watch?v=vidAAAAAAA01', {
        setup: 'document.addEventListener("DOMContentLoaded", function () { document.getElementById("movie_player").classList.add("ad-showing"); });'
    });
    try {
        await page.waitForFunction(() => document.querySelector('video').currentTime > 1.5);
        assert.equal((await sent(page, 'progress')).length, 0, 'no progress during the ad');
        await page.evaluate(() => {
            document.getElementById('movie_player').classList.remove('ad-showing');
            const v = document.querySelector('video');
            v.pause();
            v.currentTime = 0;
            v.play();
        });
        await waitSent(page, 'window.__sent.some(m => m.type === "progress" && m.newSession)');
    } finally {
        await context.close();
    }
});

test('resume: an opened video continues, with the note; Start over goes back', { skip }, async () => {
    const { page, context } = await open('https://www.youtube.com/watch?v=vidAAAAAAA01', {
        setup: 'window.__bgInit = function () { window.__bg.resumeAt = { vidAAAAAAA01: 14, vidCCCCCCC03: 12, vidBBBBBBB02: 9 }; }; window.__bgInit();'
    });
    try {
        await page.waitForFunction(() => window.__seeks.includes(14));
        const note = page.locator('streamshield-note');
        await note.waitFor();
        assert.match(await note.innerText(), /Resumed at 0:14/);
        assert.match(await note.innerText(), /Start over/);
        // The first write comes after the seek, from the resumed place.
        await waitSent(page, 'window.__sent.some(m => m.type === "progress" && m.newSession)');
        const first = (await sent(page, 'progress')).find((m) => m.newSession);
        assert.ok(first.position >= 14, 'first write at ' + first.position);

        await note.locator('button').click();
        await page.waitForFunction(() => window.__seeks.includes(0));
        assert.equal(await page.locator('streamshield-note').count(), 0);
        // The note's click never reached the player.
        assert.equal(await page.evaluate(() => document.querySelector('video').paused), false);

        // A related video the person clicks: resumed.
        await page.click('#related-link');
        await page.waitForFunction(() => window.__seeks.includes(12));

        // Autoplay after the end: from the start, nothing asked.
        await page.evaluate(() => { const v = document.querySelector('video'); v.currentTime = v.duration - 0.3; });
        await page.waitForFunction(() => document.querySelector('video').ended);
        await page.evaluate(() => window.__navigate('/watch?v=vidBBBBBBB02'));
        await page.waitForTimeout(800);
        const asked = await page.evaluate(() => window.__sent.filter((m) => m.type === 'resumeFor').map((m) => m.videoId));
        assert.deepEqual(asked, ['vidAAAAAAA01', 'vidCCCCCCC03']);
        assert.ok(!(await page.evaluate(() => window.__seeks.includes(9))));
    } finally {
        await context.close();
    }
});

// A tab opened in the background (middle-click): Chrome does not load its video until the tab is
// shown. Here the page reports itself hidden and the video's source is held back until released.
const BACKGROUND_TAB = `
window.__ssSyncTest.resumeWaitMs = 300;
window.__bg.resumeAt = { vidAAAAAAA01: 14 };
window.__vis = 'hidden';
Object.defineProperty(document, 'visibilityState', { configurable: true, get: function () { return window.__vis; } });
Object.defineProperty(document, 'hidden', { configurable: true, get: function () { return window.__vis === 'hidden'; } });
(function () {
    var desc = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'src');
    var held = [];
    window.__mediaHeld = true;
    Object.defineProperty(HTMLMediaElement.prototype, 'src', { configurable: true, get: desc.get, set: function (v) {
        if (window.__mediaHeld) held.push([this, v]); else desc.set.call(this, v);
    } });
    window.__releaseMedia = function () {
        window.__mediaHeld = false;
        held.forEach(function (p) { desc.set.call(p[0], p[1]); p[0].play().catch(function () {}); });
        held = [];
    };
    window.__show = function () {
        window.__vis = 'visible';
        document.dispatchEvent(new Event('visibilitychange'));
    };
})();
`;

test('resume: a tab opened in the background resumes when shown, long after; never 0:00 first', { skip }, async () => {
    const { page, context } = await open('https://www.youtube.com/watch?v=vidAAAAAAA01', { setup: BACKGROUND_TAB });
    try {
        await page.waitForFunction(() => window.__sent.some((m) => m.type === 'resumeFor'));
        // Hidden for longer than the resume's quick wait: nothing seeks, nothing is written.
        await page.waitForTimeout(1200);
        assert.deepEqual(await page.evaluate(() => window.__seeks), []);
        assert.equal((await sent(page, 'progress')).length, 0);
        // Shown, but the video takes its time (longer than the quick wait again).
        await page.evaluate(() => window.__show());
        await page.waitForTimeout(1200);
        assert.deepEqual(await page.evaluate(() => window.__seeks), []);
        assert.equal((await sent(page, 'progress')).length, 0);
        // The video loads and plays: it continues where it stopped, with the note.
        await page.evaluate(() => window.__releaseMedia());
        await page.waitForFunction(() => window.__seeks.includes(14), null, { timeout: 5000 });
        await page.locator('streamshield-note').waitFor();
        await waitSent(page, 'window.__sent.some(m => m.type === "progress" && m.newSession)');
        const written = await sent(page, 'progress');
        assert.ok(written.every((m) => m.position >= 14), 'no write before the resume: ' + written.map((m) => m.position));
    } finally {
        await context.close();
    }
});

test('resume: a video that starts playing in a hidden tab resumes at once', { skip }, async () => {
    const { page, context } = await open('https://www.youtube.com/watch?v=vidAAAAAAA01', { setup: BACKGROUND_TAB });
    try {
        await page.waitForFunction(() => window.__sent.some((m) => m.type === 'resumeFor'));
        await page.waitForTimeout(600);
        await page.evaluate(() => window.__releaseMedia());
        await page.waitForFunction(() => window.__seeks.includes(14), null, { timeout: 5000 });
        assert.equal(await page.evaluate(() => document.visibilityState), 'hidden');
        await waitSent(page, 'window.__sent.some(m => m.type === "progress" && m.newSession)');
        assert.ok((await sent(page, 'progress')).every((m) => m.position >= 14));
    } finally {
        await context.close();
    }
});

test('resume: the playlist\'s Next button and a link with a time start as YouTube does', { skip }, async () => {
    const { page, context } = await open('https://www.youtube.com/watch?v=vidAAAAAAA01&t=5s', {
        setup: 'window.__bg.resumeAt = { vidAAAAAAA01: 14, vidBBBBBBB02: 9 };'
    });
    try {
        await waitSent(page, 'window.__sent.some(m => m.type === "progress" && m.newSession)');
        await page.click('.ytp-next-button');
        await waitSent(page, 'window.__sent.some(m => m.type === "progress" && m.videoId === "vidBBBBBBB02")');
        await page.waitForTimeout(500);
        const asked = await page.evaluate(() => window.__sent.filter((m) => m.type === 'resumeFor').length);
        assert.equal(asked, 0);
        assert.deepEqual(await page.evaluate(() => window.__seeks), []);
    } finally {
        await context.close();
    }
});

test('signed out: Subscribe, Like and Dislike change the synced library, not YouTube', { skip }, async () => {
    const { page, context } = await open('https://www.youtube.com/watch?v=vidAAAAAAA01');
    try {
        await page.waitForFunction(() => window.__ssSyncTest.internals.pageState().video);
        assert.equal(await page.evaluate(() => window.__ssSyncTest.internals.signedOut()), true);
        await page.click('#sub');
        await page.waitForFunction(() => document.querySelector('#sub').textContent.trim() === 'Subscribed');
        assert.deepEqual((await sent(page, 'toggleSub'))[0].channel, { id: CHANNEL_A, name: 'Channel A' });
        assert.equal(await page.locator('streamshield-toast').innerText(), 'Subscribed');
        await page.waitForTimeout(600);
        await page.click('#sub');
        await page.waitForFunction(() => document.querySelector('#sub').textContent.trim() === 'Subscribe');

        await page.waitForTimeout(600);
        await page.click('#like');
        await page.waitForFunction(() => document.querySelector('#like').getAttribute('aria-pressed') === 'true');
        const press = (await sent(page, 'pressLike'))[0];
        assert.equal(press.kind, 'like');
        assert.equal(press.video.videoId, 'vidAAAAAAA01');
        assert.equal(press.video.title, 'First video');
        await page.waitForTimeout(600);
        await page.click('#dislike');
        await page.waitForFunction(() => document.querySelector('#dislike').getAttribute('aria-pressed') === 'true' &&
            document.querySelector('#like').getAttribute('aria-pressed') === 'false');

        // A comment's Like stays YouTube's.
        await page.click('#comment-like');
        assert.deepEqual(await page.evaluate(() => window.__prompts), ['Like this comment along with 3 other people']);
        assert.equal((await sent(page, 'pressLike')).length, 2);

        // YouTube re-renders its buttons with its own text: the library's state is shown again.
        await page.waitForTimeout(600);
        await page.click('#sub');
        await page.waitForFunction(() => document.querySelector('#sub').textContent.trim() === 'Subscribed');
        await page.evaluate(() => {
            document.querySelector('#sub span').textContent = 'Subscribe';
            document.querySelector('#sub').removeAttribute('data-ss-sub');
        });
        await page.waitForFunction(() => document.querySelector('#sub').textContent.trim() === 'Subscribed');
        // A library change from elsewhere (the background tells the tab) shows too.
        await page.evaluate((id) => { window.__bg.subs[id] = false; window.__onMessage({ type: 'changed' }, {}, () => {}); }, CHANNEL_A);
        await page.waitForFunction(() => document.querySelector('#sub').textContent.trim() === 'Subscribe');
    } finally {
        await context.close();
    }
});

/** The page's own data now names an ad (YouTube's player during an ad), as `which` says. */
function showAd(page, which) {
    return page.evaluate(({ which, zz }) => {
        const p = document.getElementById('movie_player');
        window.__player = window.__player || { getPlayerResponse: p.getPlayerResponse, getVideoData: p.getVideoData };
        p.classList.add('ad-showing');
        const ad = { videoDetails: { videoId: 'adXXXXXXX01', title: 'An ad', author: 'Advertiser', channelId: zz, lengthSeconds: '15', isLive: false } };
        p.getVideoData = () => ({ video_id: 'adXXXXXXX01', title: 'An ad', author: 'Advertiser', isLive: false });
        if (which === 'both') p.getPlayerResponse = () => ad;
        document.querySelector('video').dispatchEvent(new Event('playing'));
    }, { which, zz: 'UC' + 'z'.repeat(22) });
}

/** The ad is over: the player names the page's video again. */
function endAd(page) {
    return page.evaluate(() => {
        const p = document.getElementById('movie_player');
        p.classList.remove('ad-showing');
        p.getPlayerResponse = window.__player.getPlayerResponse;
        p.getVideoData = window.__player.getVideoData;
    });
}

const subText = (page) => page.evaluate(() => document.querySelector('#sub').textContent.trim());

test('Subscribed from another device: a press unsubscribes, also right after a Like; a double click toggles once', { skip }, async () => {
    // The owner's hand test (Firefox, December 2026): the button showed "Subscribed" for a
    // channel subscribed on the phone, was pressed right before Like, and no change was sent.
    // One pause for all buttons swallowed a press on one button within 500 ms of another's.
    const { page, context } = await open('https://www.youtube.com/watch?v=vidAAAAAAA01', {
        setup: 'window.__bg.subs["' + CHANNEL_A + '"] = true;'
    });
    try {
        await page.waitForFunction(() => document.querySelector('#sub').textContent.trim() === 'Subscribed');
        await page.click('#like');
        await page.click('#sub');
        await page.waitForFunction(() => document.querySelector('#sub').textContent.trim() === 'Subscribe');
        assert.equal((await sent(page, 'pressLike')).length, 1);
        assert.deepEqual((await sent(page, 'toggleSub')).map((m) => m.channel.id), [CHANNEL_A]);
        assert.equal(await page.evaluate((id) => window.__bg.subs[id], CHANNEL_A), false);
        assert.deepEqual(await page.evaluate(() => window.__prompts), [], 'YouTube never asked to sign in');
        // Pressed twice in a row (a double click): one change.
        await page.waitForTimeout(600);
        await page.dblclick('#sub');
        await page.waitForFunction(() => document.querySelector('#sub').textContent.trim() === 'Subscribed');
        await page.waitForTimeout(300);
        assert.equal((await sent(page, 'toggleSub')).length, 2);
        assert.equal(await subText(page), 'Subscribed');
    } finally {
        await context.close();
    }
});

test('an ad playing: Subscribe stays the video\'s channel\'s, whatever the player\'s data names', { skip }, async () => {
    // During an ad YouTube's player names the ad (getVideoData, maybe its response too). The
    // channel must not depend on it, or a press falls through to YouTube's sign-in prompt
    // while Like (which needs only the address) is still taken over.
    const { page, context } = await open('https://www.youtube.com/watch?v=vidAAAAAAA01', {
        setup: 'window.__bg.subs["' + CHANNEL_A + '"] = true;'
    });
    try {
        await page.waitForFunction(() => document.querySelector('#sub').textContent.trim() === 'Subscribed');
        // Only the player's own data is the ad's.
        await showAd(page, 'videoData');
        await page.waitForTimeout(400);
        await page.click('#sub');
        await page.waitForFunction(() => document.querySelector('#sub').textContent.trim() === 'Subscribe');
        assert.deepEqual((await sent(page, 'toggleSub')).map((m) => m.channel.id), [CHANNEL_A]);
        // Its response too.
        await showAd(page, 'both');
        await page.waitForTimeout(600);
        await page.click('#sub');
        await page.waitForFunction(() => document.querySelector('#sub').textContent.trim() === 'Subscribed');
        assert.deepEqual((await sent(page, 'toggleSub')).map((m) => m.channel.id), [CHANNEL_A, CHANNEL_A]);
        assert.deepEqual(await page.evaluate(() => window.__prompts), []);

        // Another video opened in the page (the first page's data stays behind), then an ad:
        // its own channel, as the page named it before the ad.
        await endAd(page);
        await page.evaluate(() => window.__navigate('/watch?v=vidBBBBBBB02'));
        await page.waitForFunction(() => {
            const v = window.__ssSyncTest.internals.pageState().video;
            return v && v.videoId === 'vidBBBBBBB02';
        });
        await page.waitForFunction(() => document.querySelector('#sub').textContent.trim() === 'Subscribe');
        await showAd(page, 'both');
        await page.waitForTimeout(600);
        await page.click('#sub');
        await page.waitForFunction(() => document.querySelector('#sub').textContent.trim() === 'Subscribed');
        assert.equal((await sent(page, 'toggleSub')).at(-1).channel.id, CHANNEL_B);
        assert.deepEqual(await page.evaluate(() => window.__prompts), []);
    } finally {
        await context.close();
    }
});

test('a pre-roll ad from the start: the Subscribe button is marked and taken over during it', { skip }, async () => {
    const { page, context } = await open('https://www.youtube.com/watch?v=vidAAAAAAA01', {
        setup: 'window.__bg.subs["' + CHANNEL_A + '"] = true;' +
            'document.addEventListener("DOMContentLoaded", function () { var p = document.getElementById("movie_player");' +
            ' p.classList.add("ad-showing");' +
            ' var ad = { videoDetails: { videoId: "adXXXXXXX01", title: "An ad", author: "Advertiser", channelId: "UC' + 'z'.repeat(22) + '", lengthSeconds: "15" } };' +
            ' p.getPlayerResponse = function () { return ad; };' +
            ' p.getVideoData = function () { return { video_id: "adXXXXXXX01", title: "An ad", author: "Advertiser" }; }; });'
    });
    try {
        await page.waitForFunction(() => document.querySelector('#sub').textContent.trim() === 'Subscribed');
        await page.click('#sub');
        await page.waitForFunction(() => document.querySelector('#sub').textContent.trim() === 'Subscribe');
        assert.deepEqual((await sent(page, 'toggleSub')).map((m) => m.channel), [{ id: CHANNEL_A, name: 'Channel A' }]);
        assert.deepEqual(await page.evaluate(() => window.__prompts), []);
        assert.equal((await sent(page, 'progress')).length, 0, 'nothing recorded during the ad');
    } finally {
        await context.close();
    }
});

/**
 * YouTube opens another video inside the page (Home, search, a related video) and its pre-roll
 * starts at once, before the page's data named the new video: the player's data and response
 * are the ad's and the first page's response is the old video's. `bare`: the navigation's
 * finish event carries no player response either.
 */
function openInPageWithAd(page, bare) {
    return page.evaluate(({ bare, zz }) => {
        const p = document.getElementById('movie_player');
        window.__player = window.__player || { getPlayerResponse: p.getPlayerResponse, getVideoData: p.getVideoData };
        window.__navigate('/watch?v=vidBBBBBBB02', bare);
        p.classList.add('ad-showing');
        const ad = { videoDetails: { videoId: 'adXXXXXXX01', title: 'An ad', author: 'Advertiser', channelId: zz, lengthSeconds: '15', isLive: false } };
        p.getPlayerResponse = () => ad;
        p.getVideoData = () => ({ video_id: 'adXXXXXXX01', title: 'An ad', author: 'Advertiser', isLive: false });
        document.querySelector('video').dispatchEvent(new Event('playing'));
    }, { bare, zz: 'UC' + 'z'.repeat(22) });
}

test('a video opened inside the page with its pre-roll at once: Subscribe is the new video\'s channel\'s', { skip }, async () => {
    // Review of the ad fix (December 2026): the previous video's "Subscribed" stayed on
    // YouTube's reused button and a press opened YouTube's sign-in prompt.
    const { page, context } = await open('https://www.youtube.com/watch?v=vidAAAAAAA01', {
        setup: 'window.__bg.subs["' + CHANNEL_A + '"] = true;'
    });
    try {
        await page.waitForFunction(() => document.querySelector('#sub').textContent.trim() === 'Subscribed');
        await openInPageWithAd(page, false);
        // The navigation's own player response names Channel B (not subscribed).
        await page.waitForFunction(() => {
            const b = document.querySelector('#sub');
            return b.textContent.trim() === 'Subscribe' && b.getAttribute('data-ss-sub') === '0';
        }, null, { timeout: 3000 });
        await page.click('#sub');
        await page.waitForFunction(() => document.querySelector('#sub').textContent.trim() === 'Subscribed');
        assert.deepEqual((await sent(page, 'toggleSub')).map((m) => m.channel), [{ id: CHANNEL_B, name: 'Channel B' }]);
        assert.deepEqual(await page.evaluate(() => window.__prompts), [], 'YouTube never asked to sign in');
        assert.equal((await sent(page, 'progress')).filter((m) => m.videoId !== 'vidAAAAAAA01').length, 0, 'nothing recorded during the ad');
    } finally {
        await context.close();
    }
});

test('the channel not known yet (no data names the new video during its ad): the button is YouTube\'s, never the last video\'s', { skip }, async () => {
    const { page, context } = await open('https://www.youtube.com/watch?v=vidAAAAAAA01', {
        setup: 'window.__bg.subs["' + CHANNEL_A + '"] = true; window.__bg.subs["' + CHANNEL_B + '"] = true;'
    });
    try {
        await page.waitForFunction(() => document.querySelector('#sub').textContent.trim() === 'Subscribed');
        await openInPageWithAd(page, true);
        // Channel A's "Subscribed" goes: shown, it would be a state a press cannot change.
        await page.waitForFunction(() => {
            const b = document.querySelector('#sub');
            return b.textContent.trim() === 'Subscribe' && !b.hasAttribute('data-ss-sub');
        }, null, { timeout: 3000 });
        await page.click('#sub');
        await page.waitForFunction(() => window.__prompts.length === 1);
        assert.equal((await sent(page, 'toggleSub')).length, 0);
        // The ad ends; the player names the new video: Channel B's state, taken over again.
        await endAd(page);
        await page.evaluate(() => document.querySelector('video').dispatchEvent(new Event('playing')));
        await page.waitForFunction(() => document.querySelector('#sub').getAttribute('data-ss-sub') === '1');
        assert.equal(await subText(page), 'Subscribed');
        await page.click('#sub');
        await page.waitForFunction(() => document.querySelector('#sub').textContent.trim() === 'Subscribe');
        assert.deepEqual((await sent(page, 'toggleSub')).map((m) => m.channel.id), [CHANNEL_B]);
        assert.equal(await page.evaluate(() => window.__prompts.length), 1);
    } finally {
        await context.close();
    }
});

test('a press is never swallowed silently: the background failing says so; an orphaned script leaves the buttons to YouTube', { skip }, async () => {
    const { page, context } = await open('https://www.youtube.com/watch?v=vidAAAAAAA01', {
        setup: 'window.__bg.subs["' + CHANNEL_A + '"] = true;'
    });
    try {
        await page.waitForFunction(() => document.querySelector('#sub').textContent.trim() === 'Subscribed');
        // The background answers with an error: the press is not lost without a word.
        await page.evaluate(() => {
            const real = window.browser.runtime.sendMessage;
            window.browser.runtime.sendMessage = (m) => (m.type === 'toggleSub' ? Promise.resolve({ error: 'Something went wrong' }) : real(m));
        });
        await page.click('#sub');
        await page.waitForFunction(() => {
            const t = document.querySelector('streamshield-toast');
            return t && t.textContent === 'Not saved. Reload the page and try again.';
        });
        assert.equal(await subText(page), 'Subscribed', 'the button still shows the library\'s state');

        // The extension reloaded while the page stayed open (Chrome keeps this copy running):
        // its marks go and presses are YouTube's again, not stopped and lost.
        await page.evaluate(() => {
            delete window.browser.runtime.id;
            window.browser.runtime.sendMessage = () => { throw new Error('Extension context invalidated.'); };
        });
        await page.waitForTimeout(600);
        await page.click('#sub');
        await page.waitForFunction(() => window.__prompts.length === 1);
        assert.equal(await subText(page), 'Subscribe', 'YouTube\'s own state again');
        assert.equal(await page.evaluate(() => document.querySelector('#sub').hasAttribute('data-ss-sub')), false);
        await page.click('#like');
        await page.waitForFunction(() => window.__prompts.length === 2);
    } finally {
        await context.close();
    }
});

test('signed out, YouTube in another language: its Subscribe button still works', { skip }, async () => {
    const { page, context } = await open('https://www.youtube.com/watch?v=vidAAAAAAA01', {
        setup: 'document.addEventListener("DOMContentLoaded", function () { var b = document.getElementById("sub");' +
            ' b.setAttribute("aria-label", "Channel A abonnieren."); b.querySelector("span").textContent = "Abonnieren"; });'
    });
    try {
        await page.waitForFunction(() => window.__ssSyncTest.internals.pageState().video);
        await page.click('#sub');
        await page.waitForFunction(() => document.querySelector('#sub').getAttribute('data-ss-sub') === '1');
        assert.equal((await sent(page, 'toggleSub'))[0].channel.id, CHANNEL_A);
        assert.deepEqual(await page.evaluate(() => window.__prompts), []);
        assert.equal(await page.evaluate(() => document.querySelector('#sub').textContent.trim()), 'Abonnieren', 'its own words are kept');
    } finally {
        await context.close();
    }
});

test('signed in: YouTube\'s own buttons are left alone (history still recorded)', { skip }, async () => {
    const { page, context } = await open('https://www.youtube.com/watch?v=vidAAAAAAA01', { signedIn: true });
    try {
        await waitSent(page, 'window.__sent.some(m => m.type === "progress" && m.newSession)');
        assert.equal(await page.evaluate(() => window.__ssSyncTest.internals.signedOut()), false);
        await page.click('#sub');
        await page.click('#like');
        assert.equal((await page.evaluate(() => window.__prompts)).length, 2);
        assert.equal((await sent(page, 'toggleSub')).length, 0);
        assert.equal((await sent(page, 'pressLike')).length, 0);
        assert.equal(await page.evaluate(() => document.querySelector('#sub').textContent.trim()), 'Subscribe');
    } finally {
        await context.close();
    }
});

test('channel page: Subscribe uses the page\'s channel, also after in-page navigation', { skip }, async () => {
    const { page, context } = await open('https://www.youtube.com/@channelc', { kind: 'channel' });
    try {
        await page.waitForFunction(() => window.__ssSyncTest.internals.pageState().channel);
        await page.click('#sub');
        await page.waitForFunction(() => document.querySelector('#sub').textContent.trim() === 'Subscribed');
        assert.equal((await sent(page, 'toggleSub'))[0].channel.id, CHANNEL_C);
        assert.deepEqual(await page.evaluate(() => window.__prompts), []);

        // A channel row in a list is not taken over (its channel is not the page's).
        await page.click('#row-sub');
        assert.equal((await sent(page, 'toggleSub')).length, 1);

        // Another channel opened inside the page: its id comes from the navigation, not the
        // first page's data.
        await page.evaluate((id) => window.__navigateChannel('/@channeld', id, 'Channel D'), CHANNEL_D);
        await page.waitForFunction((id) => {
            const c = window.__ssSyncTest.internals.pageState().channel;
            return c && c.id === id;
        }, CHANNEL_D);
        await page.waitForTimeout(600);
        await page.click('#sub');
        await page.waitForFunction(() => window.__sent.filter((m) => m.type === 'toggleSub').length === 2);
        assert.equal((await sent(page, 'toggleSub'))[1].channel.id, CHANNEL_D);
    } finally {
        await context.close();
    }
});

test('the popup can ask a tab for its video', { skip }, async () => {
    const { page, context } = await open('https://www.youtube.com/watch?v=vidAAAAAAA01');
    try {
        await page.waitForFunction(() => window.__ssSyncTest.internals.pageState().video);
        const meta = await page.evaluate(() => new Promise((resolve) => window.__onMessage({ type: 'getVideo' }, {}, resolve)));
        assert.equal(meta.videoId, 'vidAAAAAAA01');
        assert.equal(meta.channelId, CHANNEL_A);
        assert.equal(meta.duration, 30);
    } finally {
        await context.close();
    }
});

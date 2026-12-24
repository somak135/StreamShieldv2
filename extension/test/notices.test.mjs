// Release notices (notice.json): which notice the extension shows, and that the file is read at
// most once a day (a failed try again an hour later), without cookies, with failures silent.

import test from 'node:test';
import assert from 'node:assert/strict';

import { NOTICE_CHECK_EVERY_MS, NOTICE_RETRY_AFTER_FAILURE_MS, Notices, noticeEnded, noticeToShow, parseNotices } from '../src/lib/notices.js';
import { MemorySettings } from '../src/lib/store.js';

const URL_ = 'https://raw.githubusercontent.com/example/repo/main/notice.json';
const DAY = 24 * 3600 * 1000;
const HOUR = 3600 * 1000;

/** A fake GitHub: answers with `answer()` ({status, body} or a thrown error) and counts calls. */
function fakeFetch(answer) {
    const calls = [];
    const fetch = async (url, init) => {
        calls.push({ url, init });
        const a = await answer();
        return {
            status: a.status,
            ok: a.status >= 200 && a.status < 300,
            text: async () => a.body
        };
    };
    return { fetch, calls };
}

const file = (notices) => JSON.stringify({ notices });

test('notices: the file is read as the contract says', () => {
    assert.deepEqual(parseNotices('not json'), []);
    assert.deepEqual(parseNotices('null'), []);
    assert.deepEqual(parseNotices('[]'), []);
    assert.deepEqual(parseNotices('{"notices": "no"}'), []);
    const list = parseNotices(file([
        { id: 'a', text: ' First. ', platform: 'Extension', fixedIn: 48, until: '2027-01-31', colour: 'red' },
        { id: 'no-text' },
        { text: 'no id' },
        { id: '', text: 'empty id' },
        { id: 'b', text: 42 },
        'not an object',
        null,
        { id: 'c', text: 'For all.' },
        { id: 'd', text: 'x'.repeat(1000) }
    ]));
    // Unknown fields and fixedIn (an app versionCode) are not kept; a missing platform is all.
    assert.deepEqual(list.slice(0, 2), [
        { id: 'a', text: 'First.', platform: 'extension', until: '2027-01-31' },
        { id: 'c', text: 'For all.', platform: 'all', until: '' }
    ]);
    assert.equal(list[2].id, 'd');
    assert.ok(list[2].text.length <= 400 && list[2].text.endsWith('…'), 'a long text is shortened');
});

test('notices: the first one for the extension that was not dismissed and has not ended', () => {
    const now = new Date(2026, 11, 24, 12).getTime();
    const list = parseNotices(file([
        { id: 'app', text: 'Phone only.', platform: 'app', fixedIn: 99 },
        { id: 'future', text: 'A platform this version does not know.', platform: 'tv' },
        { id: 'ended', text: 'Over.', until: '2026-12-23' },
        { id: 'ext', text: 'For the extension.', platform: 'extension', fixedIn: 1 },
        { id: 'all', text: 'For everyone.', platform: 'all' }
    ]));
    // fixedIn is the app's: the extension shows such a notice all the same.
    assert.deepEqual(noticeToShow(list, { now }), { id: 'ext', text: 'For the extension.' });
    assert.deepEqual(noticeToShow(list, { now, dismissed: ['ext'] }), { id: 'all', text: 'For everyone.' });
    assert.equal(noticeToShow(list, { now, dismissed: ['ext', 'all'] }), null);
    assert.deepEqual(noticeToShow(list, { now, platform: 'app' }), { id: 'app', text: 'Phone only.' });
    assert.equal(noticeToShow([], { now }), null);
    assert.equal(noticeToShow(undefined, { now }), null);
});

test('notices: until is the last day shown (local time), a full time is exact, an unreadable one is ignored', () => {
    const day = '2027-01-31';
    assert.equal(noticeEnded(day, new Date(2027, 0, 31, 0, 0).getTime()), false);
    assert.equal(noticeEnded(day, new Date(2027, 0, 31, 23, 59, 59).getTime()), false);
    assert.equal(noticeEnded(day, new Date(2027, 1, 1, 0, 0).getTime()), true);
    assert.equal(noticeEnded('2027-01-31T12:00:00Z', Date.parse('2027-01-31T11:59:59Z')), false);
    assert.equal(noticeEnded('2027-01-31T12:00:00Z', Date.parse('2027-01-31T12:00:01Z')), true);
    assert.equal(noticeEnded('soon', Date.parse('2099-01-01')), false);
    assert.equal(noticeEnded('', Date.now()), false);
});

test('notices: read at most once a day, without cookies; the answer is kept', async () => {
    let now = Date.parse('2026-12-24T10:00:00Z');
    let body = file([{ id: 'n1', text: 'YouTube changed its player.' }]);
    const gh = fakeFetch(() => ({ status: 200, body }));
    const settings = new MemorySettings();
    const notices = new Notices({ settings, url: URL_, fetch: gh.fetch, now: () => now });

    assert.deepEqual(await notices.current(), { id: 'n1', text: 'YouTube changed its player.' });
    assert.equal(gh.calls.length, 1);
    assert.equal(gh.calls[0].url, URL_);
    assert.equal(gh.calls[0].init.credentials, 'omit');
    assert.ok(gh.calls[0].init.signal, 'a call that stalls is given up');
    const { notices: kept } = await settings.get('notices');
    assert.equal(kept.checkedAt, now);

    // The file changes on GitHub; within the day the kept answer is used.
    body = file([{ id: 'n2', text: 'Something else.' }]);
    now += DAY - 1000;
    assert.deepEqual(await notices.current(), { id: 'n1', text: 'YouTube changed its player.' });
    assert.equal(gh.calls.length, 1);
    // A day after the last look it is read again.
    now += 1000;
    assert.deepEqual(await notices.current(), { id: 'n2', text: 'Something else.' });
    assert.equal(gh.calls.length, 2);

    // A new background (the service worker started again) uses what storage.local kept.
    const again = new Notices({ settings, url: URL_, fetch: gh.fetch, now: () => now });
    assert.deepEqual(await again.current(), { id: 'n2', text: 'Something else.' });
    assert.equal(gh.calls.length, 2);

    // A clock set back before the last look counts as due.
    now -= 2 * DAY;
    await again.current();
    assert.equal(gh.calls.length, 3);
});

test('notices: two library tabs opening together read the file once', async () => {
    let release;
    const gate = new Promise((resolve) => { release = resolve; });
    const gh = fakeFetch(async () => {
        await gate;
        return { status: 200, body: file([{ id: 'n1', text: 'Hello.' }]) };
    });
    const notices = new Notices({ settings: new MemorySettings(), url: URL_, fetch: gh.fetch });
    const both = Promise.all([notices.current(), notices.current()]);
    await new Promise((r) => setTimeout(r, 10));
    release();
    const [a, b] = await both;
    assert.deepEqual(a, { id: 'n1', text: 'Hello.' });
    assert.deepEqual(b, a);
    assert.equal(gh.calls.length, 1);
});

test('notices: failures are silent; a missing or broken file means no notice', async () => {
    let now = 1_000_000_000_000;
    let answer = () => ({ status: 200, body: file([{ id: 'n1', text: 'Kept.' }]) });
    const gh = fakeFetch(() => answer());
    const settings = new MemorySettings();
    const notices = new Notices({ settings, url: URL_, fetch: gh.fetch, now: () => now });
    assert.equal((await notices.current()).id, 'n1');

    // No connection or a server error: what was read stays, and it is tried again an hour later,
    // not at every page opened in between.
    for (const fail of [() => { throw new TypeError('Failed to fetch'); }, () => ({ status: 503, body: 'busy' })]) {
        now += DAY;
        answer = fail;
        const calls = gh.calls.length;
        assert.equal((await notices.current()).id, 'n1');
        assert.equal(gh.calls.length, calls + 1);
        now += HOUR - 1000;
        assert.equal((await notices.current()).id, 'n1');
        assert.equal(gh.calls.length, calls + 1, 'not again within the hour');
        now += 1000;
        assert.equal((await notices.current()).id, 'n1');
        assert.equal(gh.calls.length, calls + 2, 'again an hour later');
        // The kept answer's time is not moved by a failure.
        assert.ok((await settings.get('notices')).notices.checkedAt <= now - DAY);
    }
    // Back online: an answer counts for the day again, and the failure is forgotten.
    answer = () => ({ status: 200, body: file([{ id: 'n2', text: 'Back.' }]) });
    now += HOUR;
    assert.equal((await notices.current()).id, 'n2');
    const calls = gh.calls.length;
    const { notices: kept } = await settings.get('notices');
    assert.equal(kept.checkedAt, now);
    assert.equal(kept.failedAt, undefined);
    now += DAY - 1000;
    assert.equal((await notices.current()).id, 'n2');
    assert.equal(gh.calls.length, calls, 'an answer holds for a day');

    // A failure on a first look (just installed, offline): no notice, again an hour later.
    let offline = true;
    const fresh = fakeFetch(() => {
        if (offline) throw new TypeError('Failed to fetch');
        return { status: 200, body: file([{ id: 'n1', text: 'Urgent.' }]) };
    });
    const first = new Notices({ settings: new MemorySettings(), url: URL_, fetch: fresh.fetch, now: () => now });
    assert.equal(await first.current(), null);
    offline = false;
    assert.equal(await first.current(), null);
    assert.equal(fresh.calls.length, 1);
    now += NOTICE_RETRY_AFTER_FAILURE_MS;
    assert.deepEqual(await first.current(), { id: 'n1', text: 'Urgent.' });
    assert.equal(fresh.calls.length, 2);

    // The file removed (404), broken, or far too large: no notice, and that answer counts for the
    // day (no hourly retries).
    for (const gone of [
        () => ({ status: 404, body: '404: Not Found' }),
        () => ({ status: 200, body: '{"notices": [' }),
        () => ({ status: 200, body: file([{ id: 'big', text: 'x' }]) + ' '.repeat(70 * 1024) })
    ]) {
        answer = () => ({ status: 200, body: file([{ id: 'n1', text: 'Kept.' }]) });
        now += DAY;
        assert.equal((await notices.current()).id, 'n1');
        answer = gone;
        now += DAY;
        assert.equal(await notices.current(), null);
        const before = gh.calls.length;
        now += 2 * HOUR;
        assert.equal(await notices.current(), null);
        assert.equal(gh.calls.length, before);
    }

    // A call that never answers is given up after the timeout, silently.
    const stalled = new Notices({
        settings: new MemorySettings(), url: URL_, timeoutMs: 50,
        fetch: (url, init) => new Promise((resolve, reject) => {
            init.signal.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError')));
        })
    });
    assert.equal(await stalled.current(), null);

    // Storage that fails: no notice, no error.
    const broken = new Notices({ settings: { get: async () => { throw new Error('no storage'); }, set: async () => {} }, url: URL_, fetch: gh.fetch });
    assert.equal(await broken.current(), null);
});

test('notices: a dismissed notice is not shown again, the next one is', async () => {
    const gh = fakeFetch(() => ({ status: 200, body: file([
        { id: 'n1', text: 'First.' }, { id: 'n2', text: 'Second.', platform: 'extension' }
    ]) }));
    const settings = new MemorySettings();
    const notices = new Notices({ settings, url: URL_, fetch: gh.fetch });
    assert.equal((await notices.current()).id, 'n1');
    await notices.dismiss('n1');
    assert.equal((await notices.current()).id, 'n2');
    await notices.dismiss('n2');
    await notices.dismiss('n2');
    assert.equal(await notices.current(), null);
    assert.deepEqual((await settings.get('dismissedNotices')).dismissedNotices, ['n1', 'n2']);
    // Only the newest 100 ids are kept.
    for (let i = 0; i < 150; i++) await notices.dismiss('old-' + i);
    const { dismissedNotices } = await settings.get('dismissedNotices');
    assert.equal(dismissedNotices.length, 100);
    assert.equal(dismissedNotices[99], 'old-149');
});

test('notices: no address, no notices and no request', async () => {
    const gh = fakeFetch(() => ({ status: 200, body: file([{ id: 'n1', text: 'x' }]) }));
    const notices = new Notices({ settings: new MemorySettings(), url: '', fetch: gh.fetch });
    assert.equal(await notices.current(), null);
    assert.equal(gh.calls.length, 0);
    assert.equal(NOTICE_CHECK_EVERY_MS, DAY);
});

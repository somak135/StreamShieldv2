// The post box client's timeouts and the join page's poll interval (sync/SPEC.md 5 and 6).

import test from 'node:test';
import assert from 'node:assert/strict';

import {
    DEFAULT_TIMEOUTS, JOIN_POLL_MS, PostBox, PostBoxError, RATE_LIMITED_WAIT_MS, joinPollDelay
} from '../src/lib/postbox.js';

const URL_ = 'https://postbox.test';
const SHORT = { answerMs: 150, idleMs: 150, uploadCharsPerSecond: 10_000 };
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/** A JSON answer whose body arrives in pieces, `gapMs` apart (`stallAfter`: pieces, then silence). */
function slowAnswer(text, { pieces = 4, gapMs = 30, stallAfter = Infinity } = {}) {
    const bytes = new TextEncoder().encode(text);
    const size = Math.ceil(bytes.length / pieces);
    let i = 0;
    let sent = 0;
    const body = new ReadableStream({
        async pull(controller) {
            if (sent >= stallAfter) return new Promise(() => {});
            await sleep(gapMs);
            if (i >= bytes.length) return controller.close();
            controller.enqueue(bytes.slice(i, i + size));
            i += size;
            sent++;
        }
    });
    return new Response(body, { status: 200 });
}

async function networkError(p) {
    await assert.rejects(p, (e) => e instanceof PostBoxError && e.code === 'network');
}

test('the defaults: 30 s to the answer, 30 s without data while reading it', () => {
    assert.equal(DEFAULT_TIMEOUTS.answerMs, 30_000);
    assert.equal(DEFAULT_TIMEOUTS.idleMs, 30_000);
    assert.ok(DEFAULT_TIMEOUTS.uploadCharsPerSecond > 0);
});

test('an answer that never comes is "no connection" after answerMs; the fetch is aborted', async () => {
    let signal = null;
    const box = new PostBox(URL_, (u, init) => {
        signal = init.signal;
        return new Promise((resolve, reject) => init.signal.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError'))));
    }, SHORT);
    const started = Date.now();
    await networkError(box.health());
    assert.ok(Date.now() - started >= 140, 'not before the timeout');
    assert.equal(signal.aborted, true);
    // Also when the fetch does not listen to the signal.
    const deaf = new PostBox(URL_, () => new Promise(() => {}), SHORT);
    await networkError(deaf.getRendezvous('rid'));
});

test('an answer that stops part way is "no connection"; one that keeps coming may take longer than the timeouts', async () => {
    const text = JSON.stringify({ batches: [], more: false, oldest: null, snapshot: null, pad: 'x'.repeat(4000) });
    const auth = { spaceId: 's', authToken: 't', deviceId: 'd' };
    const stalls = new PostBox(URL_, async () => slowAnswer(text, { stallAfter: 2 }), SHORT);
    await networkError(stalls.getBatches(auth, 0));
    // 12 pieces 30 ms apart: 360 ms in all, more than answerMs + idleMs, but never 150 ms silent.
    const steady = new PostBox(URL_, async () => slowAnswer(text, { pieces: 12, gapMs: 30 }), SHORT);
    const started = Date.now();
    const page = await steady.getBatches(auth, 0);
    assert.ok(Date.now() - started > 300);
    assert.deepEqual(page.batches, []);
});

test('a large request gets time to be sent: answerMs plus its size at uploadCharsPerSecond', async () => {
    const auth = { spaceId: 's', authToken: 't', deviceId: 'd' };
    // The post box answers 250 ms after the request: too late for a small call (150 ms) ...
    const late = async () => {
        await sleep(250);
        return new Response(JSON.stringify({ id: 7 }), { status: 200 });
    };
    const box = new PostBox(URL_, late, SHORT);
    await networkError(box.postBatch(auth, { kind: 'delta', blob: 'x' }));
    // ... but in time for 2,000 more characters (150 ms + 200 ms).
    assert.equal(await box.postBatch(auth, { kind: 'delta', blob: 'x'.repeat(2000) }), 7);
});

test('answers and errors read as before', async () => {
    const answer = (status, body) => async () => new Response(body, { status });
    assert.deepEqual(await new PostBox(URL_, answer(200, '{"ok":true,"v":1}'), SHORT).health(), { ok: true, v: 1 });
    await assert.rejects(new PostBox(URL_, answer(507, '{"error":"space_full"}'), SHORT).health(),
        (e) => e.code === 'space_full' && e.status === 507);
    await assert.rejects(new PostBox(URL_, answer(502, 'Bad gateway'), SHORT).health(),
        (e) => e.code === 'http_502' && e.status === 502);
    await assert.rejects(new PostBox(URL_, answer(200, 'not json'), SHORT).health(), (e) => e.code === 'bad_answer');
    await networkError(new PostBox(URL_, async () => { throw new TypeError('Failed to fetch'); }, SHORT).health());
});

test('a joining browser asks every 2 s for the whole 10 minutes (SPEC 6), 30 s after a 429', () => {
    assert.equal(JOIN_POLL_MS, 2000);
    assert.equal(joinPollDelay(), 2000, 'nothing there yet');
    assert.equal(joinPollDelay(null), 2000);
    assert.equal(joinPollDelay(new PostBoxError('network')), 2000, 'no connection: the next poll as usual');
    assert.equal(joinPollDelay(new PostBoxError('rate_limited', 429)), RATE_LIMITED_WAIT_MS);
    assert.equal(RATE_LIMITED_WAIT_MS, 30000);
});

test('a typed post box address: the bare host the phone shows gets https://; spaces and a trailing slash go', async () => {
    const { typedPostBoxUrl } = await import('../src/lib/postbox.js');
    assert.equal(typedPostBoxUrl('streamshield-sync.someone.workers.dev'), 'https://streamshield-sync.someone.workers.dev');
    assert.equal(typedPostBoxUrl('  https://a.b.workers.dev/ '), 'https://a.b.workers.dev');
    assert.equal(typedPostBoxUrl('http://localhost:8787'), 'http://localhost:8787');
    assert.equal(typedPostBoxUrl(''), '');
    assert.equal(typedPostBoxUrl('   '), '');
    assert.throws(() => typedPostBoxUrl('not an address'));
    assert.throws(() => typedPostBoxUrl('ftp://a.b'));
    // Chromium's URL parser took these; they are not addresses.
    assert.throws(() => typedPostBoxUrl('https://exa mple.com'));
    assert.throws(() => typedPostBoxUrl('a%20b.com'));
    assert.equal(typedPostBoxUrl('http://[::1]:8787'), 'http://[::1]:8787');
});

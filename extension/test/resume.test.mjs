// The resume rule: the same cases as the phone's ResumeRuleTest.kt.

import test from 'node:test';
import assert from 'node:assert/strict';

import { formatTime, hasStartTime, isWatchLink, resumeAt, resumeForRecord } from '../src/lib/resume.js';

test('a partly watched video continues where it stopped', () => {
    assert.equal(resumeAt(463, 1200, 0.39, false), 463);
});

test('from the start when barely started, nearly finished, music or live', () => {
    assert.equal(resumeAt(8, 1200, 0.01, false), 0);
    assert.equal(resumeAt(1090, 1200, 0.91, false), 0);
    assert.equal(resumeAt(195, 200, 0.5, false), 0);    // within 10 s of the end
    assert.equal(resumeAt(120, 240, 0.5, true), 0);
    assert.equal(resumeAt(600, 0, 0, false), 0);        // live: no length
});

test('edges: exactly 10 s in, exactly 90%, exactly 10 s before the end', () => {
    assert.equal(resumeAt(10, 1200, 0.01, false), 10);
    assert.equal(resumeAt(9, 1200, 0.01, false), 0);
    assert.equal(resumeAt(500, 1200, 0.9, false), 0);
    assert.equal(resumeAt(500, 1200, 0.8999, false), 500);
    assert.equal(resumeAt(189, 200, 0.5, false), 189);
    assert.equal(resumeAt(190, 200, 0.5, false), 0);
});

test('from a synced record', () => {
    assert.equal(resumeForRecord({ t: 'watch', k: 'v', p: 485, n: 1200, f: 0.5, m: false, x: false }), 485);
    assert.equal(resumeForRecord({ t: 'watch', k: 'v', p: 485, n: 1200, f: 0.5, m: true, x: false }), 0);
    assert.equal(resumeForRecord({ t: 'watch', k: 'v', u: 1, d: 'a', x: true }), 0);
    assert.equal(resumeForRecord(null), 0);
});

test('links', () => {
    assert.equal(isWatchLink('https://m.youtube.com/watch?v=abc123def45'), true);
    assert.equal(isWatchLink('https://www.youtube.com/watch?v=abc123def45&list=PL1'), true);
    assert.equal(isWatchLink('https://m.youtube.com/shorts/abc123def45'), false);
    assert.equal(isWatchLink('https://music.youtube.com/watch?v=abc123def45'), false);
    assert.equal(isWatchLink('https://m.youtube.com/results?search_query=watch'), false);
    assert.equal(hasStartTime('https://m.youtube.com/watch?v=abc123def45&t=83s'), true);
    assert.equal(hasStartTime('https://www.youtube.com/watch?start=5&v=abc123def45'), true);
    assert.equal(hasStartTime('https://m.youtube.com/watch?v=abc123def45&list=PLt=1'), false);
    assert.equal(hasStartTime('https://www.youtube.com/watch?v=abc123def45#t=20'), false);
});

test('times read like YouTube\'s', () => {
    assert.equal(formatTime(485), '8:05');
    assert.equal(formatTime(5), '0:05');
    assert.equal(formatTime(3723), '1:02:03');
});

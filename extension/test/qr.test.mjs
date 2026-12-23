// The QR encoder: what it draws decodes (jsQR, an independent decoder) to the same text, at
// every size a pairing code can need, and the structure matches the standard.

import test from 'node:test';
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';

import { encodeQr } from '../src/vendor/qr.js';

const require = createRequire(import.meta.url);
const jsQR = require('jsqr');

/** Renders the code as RGBA pixels with a 4-module quiet zone, `scale` pixels per module. */
function render(qr, scale = 4) {
    const quiet = 4;
    const n = (qr.size + quiet * 2) * scale;
    const data = new Uint8ClampedArray(n * n * 4);
    for (let py = 0; py < n; py++) {
        for (let px = 0; px < n; px++) {
            const x = Math.floor(px / scale) - quiet;
            const y = Math.floor(py / scale) - quiet;
            const v = qr.get(x, y) ? 0 : 255;
            const o = (py * n + px) * 4;
            data[o] = data[o + 1] = data[o + 2] = v;
            data[o + 3] = 255;
        }
    }
    return { data, width: n, height: n };
}

function decode(qr) {
    const img = render(qr);
    const res = jsQR(img.data, img.width, img.height, { inversionAttempts: 'dontInvert' });
    return res ? res.data : null;
}

test('pairing codes decode to the same text', () => {
    const codes = [
        'ss-sync:1:join:aHR0cHM6Ly9zeW5jLmV4YW1wbGUud29ya2Vycy5kZXY:cmVuZGV6dm91cy1pZC0x:BAIX5hfwtkQ5KCePlpmeaaI6TywVK99tbN9m5bgCgtTtGUp968uXcS0t2jyoWqh2Wlb0X8dYWZZS8ol8ZTBuV5Q',
        'ss-sync:1:invite:aHR0cHM6Ly9zeW5jLmV4YW1wbGUud29ya2Vycy5kZXY:AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8',
        'ss-sync:1:invite:aHR0cDovL2xvY2FsaG9zdDo4Nzg3:AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8'
    ];
    for (const c of codes) {
        const qr = encodeQr(c, 'M');
        assert.equal(decode(qr), c, 'version ' + qr.version);
    }
});

test('every level and many lengths decode (versions 1 to 40)', () => {
    const seen = new Set();
    for (const ecl of ['L', 'M', 'Q', 'H']) {
        for (const len of [1, 7, 17, 30, 60, 100, 150, 220, 300, 420, 600, 900, 1270]) {
            let text = '';
            for (let i = 0; text.length < len; i++) text += String.fromCharCode(33 + ((i * 7 + len) % 90));
            let qr;
            try {
                qr = encodeQr(text, ecl);
            } catch (e) {
                continue;   // too long for this level
            }
            seen.add(qr.version);
            assert.equal(qr.size, qr.version * 4 + 17);
            assert.equal(decode(qr), text, ecl + ' ' + len + ' chars, version ' + qr.version);
        }
    }
    assert.ok(seen.has(1) && seen.has(40), 'covers versions 1 and 40: ' + [...seen].sort((a, b) => a - b).join(','));
    assert.ok([...seen].some((v) => v >= 7 && v < 40), 'covers versions with version information');
});

test('capacity limits: 2953 bytes fit at L, 2954 do not', () => {
    assert.equal(encodeQr('x'.repeat(2953), 'L').version, 40);
    assert.throws(() => encodeQr('x'.repeat(2954), 'L'));
    assert.equal(encodeQr('x'.repeat(17), 'L').version, 1);
    assert.equal(encodeQr('x'.repeat(18), 'L').version, 2);
    assert.equal(encodeQr('x'.repeat(14), 'M').version, 1);
    assert.equal(encodeQr('x'.repeat(15), 'M').version, 2);
});

test('error correction works: a damaged code still decodes', () => {
    const text = 'ss-sync:1:invite:aHR0cHM6Ly9zeW5jLmV4YW1wbGUud29ya2Vycy5kZXY:AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8';
    const qr = encodeQr(text, 'M');
    const c = Math.floor(qr.size / 2);
    // A 4x4 smudge in the middle (data area): only Reed-Solomon brings these codewords back.
    const damaged = { ...qr, get: (x, y) => (Math.abs(x - c - 1) < 2 && Math.abs(y - c - 1) < 2) ? !qr.get(x, y) : qr.get(x, y) };
    assert.equal(decode(damaged), text);
});

test('UTF-8 text decodes', () => {
    const text = 'Grüße · 東京 · ✦';
    assert.equal(decode(encodeQr(text, 'M')), text);
});

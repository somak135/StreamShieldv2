// A minimal QR Code encoder (ISO/IEC 18004): byte mode, versions 1-40, error correction
// L/M/Q/H, automatic version and mask. Written for StreamShield Sync to show pairing codes; it
// follows the structure of Project Nayuki's MIT-licensed "QR Code generator library" (see
// LICENSE-qr.txt), reimplemented from the standard.
//
//   const qr = encodeQr('ss-sync:1:invite:...', 'M');
//   qr.size        // modules per side
//   qr.get(x, y)   // true = dark

const ECC_FORMAT_BITS = { L: 1, M: 0, Q: 3, H: 2 };
const ECC_INDEX = { L: 0, M: 1, Q: 2, H: 3 };

// Error correction codewords per block, and number of blocks, by level (L, M, Q, H) and version.
const ECC_CODEWORDS_PER_BLOCK = [
    [-1, 7, 10, 15, 20, 26, 18, 20, 24, 30, 18, 20, 24, 26, 30, 22, 24, 28, 30, 28, 28, 28, 28, 30, 30, 26, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30],
    [-1, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26, 26, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28],
    [-1, 13, 22, 18, 26, 18, 24, 18, 22, 20, 24, 28, 26, 24, 20, 30, 24, 28, 28, 26, 30, 28, 30, 30, 30, 30, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30],
    [-1, 17, 28, 22, 16, 22, 28, 26, 26, 24, 28, 24, 28, 22, 24, 24, 30, 28, 28, 26, 28, 30, 24, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30]
];
const NUM_ERROR_CORRECTION_BLOCKS = [
    [-1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 4, 4, 4, 4, 4, 6, 6, 6, 6, 7, 8, 8, 9, 9, 10, 12, 12, 12, 13, 14, 15, 16, 17, 18, 19, 19, 20, 21, 22, 24, 25],
    [-1, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16, 17, 17, 18, 20, 21, 23, 25, 26, 28, 29, 31, 33, 35, 37, 38, 40, 43, 45, 47, 49],
    [-1, 1, 1, 2, 2, 4, 4, 6, 6, 8, 8, 8, 10, 12, 16, 12, 17, 16, 18, 21, 20, 23, 23, 25, 27, 29, 34, 34, 35, 38, 40, 43, 45, 48, 51, 53, 56, 59, 62, 65, 68],
    [-1, 1, 1, 2, 4, 4, 4, 5, 6, 8, 8, 11, 11, 16, 16, 18, 16, 19, 21, 25, 25, 25, 34, 30, 32, 35, 37, 40, 42, 45, 48, 51, 54, 57, 60, 63, 66, 70, 74, 77, 81]
];

/** Modules available for data and error correction (everything but the function patterns). */
function rawDataModules(ver) {
    let result = (16 * ver + 128) * ver + 64;
    if (ver >= 2) {
        const numAlign = Math.floor(ver / 7) + 2;
        result -= (25 * numAlign - 10) * numAlign - 55;
        if (ver >= 7) result -= 36;
    }
    return result;
}

function dataCodewords(ver, ecl) {
    const e = ECC_INDEX[ecl];
    return Math.floor(rawDataModules(ver) / 8) - ECC_CODEWORDS_PER_BLOCK[e][ver] * NUM_ERROR_CORRECTION_BLOCKS[e][ver];
}

// ---- Reed-Solomon over GF(2^8), primitive polynomial 0x11D -----------------------------------

function gfMultiply(x, y) {
    let z = 0;
    for (let i = 7; i >= 0; i--) {
        z = (z << 1) ^ ((z >>> 7) * 0x11d);
        z ^= ((y >>> i) & 1) * x;
    }
    return z & 0xff;
}

function rsDivisor(degree) {
    const result = new Array(degree).fill(0);
    result[degree - 1] = 1;
    let root = 1;
    for (let i = 0; i < degree; i++) {
        for (let j = 0; j < result.length; j++) {
            result[j] = gfMultiply(result[j], root);
            if (j + 1 < result.length) result[j] ^= result[j + 1];
        }
        root = gfMultiply(root, 0x02);
    }
    return result;
}

function rsRemainder(data, divisor) {
    const result = divisor.map(() => 0);
    for (const b of data) {
        const factor = b ^ result.shift();
        result.push(0);
        divisor.forEach((coef, i) => { result[i] ^= gfMultiply(coef, factor); });
    }
    return result;
}

// ---- Encoding -----------------------------------------------------------------------------------

function utf8Bytes(text) {
    return Array.from(new TextEncoder().encode(text));
}

/** The data codewords for `bytes` at `ver` (mode, count, data, terminator, padding). */
function dataBits(bytes, ver, ecl) {
    const bits = [];
    const push = (val, len) => {
        for (let i = len - 1; i >= 0; i--) bits.push((val >>> i) & 1);
    };
    push(0x4, 4);
    push(bytes.length, ver <= 9 ? 8 : 16);
    for (const b of bytes) push(b, 8);
    const capacity = dataCodewords(ver, ecl) * 8;
    push(0, Math.min(4, capacity - bits.length));
    push(0, (8 - (bits.length % 8)) % 8);
    for (let pad = 0xec; bits.length < capacity; pad ^= 0xec ^ 0x11) push(pad, 8);
    const out = [];
    for (let i = 0; i < bits.length; i += 8) {
        let v = 0;
        for (let j = 0; j < 8; j++) v = (v << 1) | bits[i + j];
        out.push(v);
    }
    return out;
}

function addEccAndInterleave(data, ver, ecl) {
    const e = ECC_INDEX[ecl];
    const numBlocks = NUM_ERROR_CORRECTION_BLOCKS[e][ver];
    const eccLen = ECC_CODEWORDS_PER_BLOCK[e][ver];
    const rawCodewords = Math.floor(rawDataModules(ver) / 8);
    const numShortBlocks = numBlocks - (rawCodewords % numBlocks);
    const shortBlockLen = Math.floor(rawCodewords / numBlocks);
    const divisor = rsDivisor(eccLen);
    const blocks = [];
    for (let i = 0, k = 0; i < numBlocks; i++) {
        const dat = data.slice(k, k + shortBlockLen - eccLen + (i < numShortBlocks ? 0 : 1));
        k += dat.length;
        const ecc = rsRemainder(dat, divisor);
        if (i < numShortBlocks) dat.push(0);
        blocks.push(dat.concat(ecc));
    }
    const result = [];
    for (let i = 0; i < blocks[0].length; i++) {
        blocks.forEach((block, j) => {
            if (i !== shortBlockLen - eccLen || j >= numShortBlocks) result.push(block[i]);
        });
    }
    return result;
}

function alignmentPositions(ver, size) {
    if (ver === 1) return [];
    const numAlign = Math.floor(ver / 7) + 2;
    const step = ver === 32 ? 26 : Math.ceil((ver * 4 + 4) / (numAlign * 2 - 2)) * 2;
    const result = [6];
    for (let pos = size - 7; result.length < numAlign; pos -= step) result.splice(1, 0, pos);
    return result;
}

class Matrix {
    constructor(ver) {
        this.ver = ver;
        this.size = ver * 4 + 17;
        this.dark = Array.from({ length: this.size }, () => new Array(this.size).fill(false));
        this.fn = Array.from({ length: this.size }, () => new Array(this.size).fill(false));
    }

    setFn(x, y, dark) {
        this.dark[y][x] = dark;
        this.fn[y][x] = true;
    }

    drawFunctionPatterns() {
        const n = this.size;
        for (let i = 0; i < n; i++) {
            this.setFn(6, i, i % 2 === 0);
            this.setFn(i, 6, i % 2 === 0);
        }
        this.drawFinder(3, 3);
        this.drawFinder(n - 4, 3);
        this.drawFinder(3, n - 4);
        const pos = alignmentPositions(this.ver, n);
        const last = pos.length - 1;
        for (let i = 0; i < pos.length; i++) {
            for (let j = 0; j < pos.length; j++) {
                if ((i === 0 && j === 0) || (i === 0 && j === last) || (i === last && j === 0)) continue;
                this.drawAlignment(pos[i], pos[j]);
            }
        }
        this.drawFormatBits('M', 0);    // reserves the area; drawn again with the real values
        this.drawVersion();
    }

    drawFinder(cx, cy) {
        for (let dy = -4; dy <= 4; dy++) {
            for (let dx = -4; dx <= 4; dx++) {
                const x = cx + dx;
                const y = cy + dy;
                if (x < 0 || y < 0 || x >= this.size || y >= this.size) continue;
                const dist = Math.max(Math.abs(dx), Math.abs(dy));
                this.setFn(x, y, dist !== 2 && dist !== 4);
            }
        }
    }

    drawAlignment(cx, cy) {
        for (let dy = -2; dy <= 2; dy++) {
            for (let dx = -2; dx <= 2; dx++) this.setFn(cx + dx, cy + dy, Math.max(Math.abs(dx), Math.abs(dy)) !== 1);
        }
    }

    drawFormatBits(ecl, mask) {
        const data = (ECC_FORMAT_BITS[ecl] << 3) | mask;
        let rem = data;
        for (let i = 0; i < 10; i++) rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
        const bits = ((data << 10) | rem) ^ 0x5412;
        const bit = (i) => ((bits >>> i) & 1) !== 0;
        const n = this.size;
        for (let i = 0; i <= 5; i++) this.setFn(8, i, bit(i));
        this.setFn(8, 7, bit(6));
        this.setFn(8, 8, bit(7));
        this.setFn(7, 8, bit(8));
        for (let i = 9; i < 15; i++) this.setFn(14 - i, 8, bit(i));
        for (let i = 0; i < 8; i++) this.setFn(n - 1 - i, 8, bit(i));
        for (let i = 8; i < 15; i++) this.setFn(8, n - 15 + i, bit(i));
        this.setFn(8, n - 8, true);
    }

    drawVersion() {
        if (this.ver < 7) return;
        let rem = this.ver;
        for (let i = 0; i < 12; i++) rem = (rem << 1) ^ ((rem >>> 11) * 0x1f25);
        const bits = (this.ver << 12) | rem;
        for (let i = 0; i < 18; i++) {
            const dark = ((bits >>> i) & 1) !== 0;
            const a = this.size - 11 + (i % 3);
            const b = Math.floor(i / 3);
            this.setFn(a, b, dark);
            this.setFn(b, a, dark);
        }
    }

    drawCodewords(data) {
        const n = this.size;
        let i = 0;
        for (let right = n - 1; right >= 1; right -= 2) {
            if (right === 6) right = 5;
            for (let vert = 0; vert < n; vert++) {
                for (let j = 0; j < 2; j++) {
                    const x = right - j;
                    const upward = ((right + 1) & 2) === 0;
                    const y = upward ? n - 1 - vert : vert;
                    if (!this.fn[y][x] && i < data.length * 8) {
                        this.dark[y][x] = ((data[i >>> 3] >>> (7 - (i & 7))) & 1) !== 0;
                        i++;
                    }
                }
            }
        }
    }

    applyMask(mask) {
        const n = this.size;
        for (let y = 0; y < n; y++) {
            for (let x = 0; x < n; x++) {
                if (this.fn[y][x]) continue;
                let invert;
                switch (mask) {
                    case 0: invert = (x + y) % 2 === 0; break;
                    case 1: invert = y % 2 === 0; break;
                    case 2: invert = x % 3 === 0; break;
                    case 3: invert = (x + y) % 3 === 0; break;
                    case 4: invert = (Math.floor(x / 3) + Math.floor(y / 2)) % 2 === 0; break;
                    case 5: invert = ((x * y) % 2) + ((x * y) % 3) === 0; break;
                    case 6: invert = (((x * y) % 2) + ((x * y) % 3)) % 2 === 0; break;
                    default: invert = (((x + y) % 2) + ((x * y) % 3)) % 2 === 0; break;
                }
                if (invert) this.dark[y][x] = !this.dark[y][x];
            }
        }
    }

    /** The standard's penalty (lower reads better): runs, 2x2 blocks, finder look-alikes, balance. */
    penalty() {
        const n = this.size;
        const d = this.dark;
        let score = 0;
        const line = (get) => {
            let s = 0;
            let run = 1;
            for (let i = 1; i <= n; i++) {
                if (i < n && get(i) === get(i - 1)) {
                    run++;
                } else {
                    if (run >= 5) s += 3 + (run - 5);
                    run = 1;
                }
            }
            for (let i = 0; i + 11 <= n; i++) {
                const p = [];
                for (let j = 0; j < 11; j++) p.push(get(i + j) ? 1 : 0);
                const str = p.join('');
                if (str === '10111010000' || str === '00001011101') s += 40;
            }
            return s;
        };
        for (let y = 0; y < n; y++) score += line((i) => d[y][i]);
        for (let x = 0; x < n; x++) score += line((i) => d[i][x]);
        for (let y = 0; y + 1 < n; y++) {
            for (let x = 0; x + 1 < n; x++) {
                const c = d[y][x];
                if (c === d[y][x + 1] && c === d[y + 1][x] && c === d[y + 1][x + 1]) score += 3;
            }
        }
        let dark = 0;
        for (const row of d) for (const v of row) if (v) dark++;
        const total = n * n;
        const k = Math.ceil(Math.abs(dark * 20 - total * 10) / total) - 1;
        score += Math.max(0, k) * 10;
        return score;
    }
}

/**
 * Encodes `text` (UTF-8, byte mode). `ecl` is 'L', 'M', 'Q' or 'H' (default 'M').
 * Returns `{version, size, get(x, y)}`; throws when the text is too long for a QR code.
 */
export function encodeQr(text, ecl = 'M') {
    if (!(ecl in ECC_INDEX)) throw new Error('bad error correction level');
    const bytes = utf8Bytes(String(text));
    let ver = 1;
    for (; ver <= 40; ver++) {
        const needed = 4 + (ver <= 9 ? 8 : 16) + bytes.length * 8;
        if (needed <= dataCodewords(ver, ecl) * 8) break;
    }
    if (ver > 40) throw new Error('too long for a QR code');
    const codewords = addEccAndInterleave(dataBits(bytes, ver, ecl), ver, ecl);
    let best = null;
    let bestScore = Infinity;
    for (let mask = 0; mask < 8; mask++) {
        const m = new Matrix(ver);
        m.drawFunctionPatterns();
        m.drawCodewords(codewords);
        m.applyMask(mask);
        m.drawFormatBits(ecl, mask);
        const score = m.penalty();
        if (score < bestScore) {
            best = m;
            bestScore = score;
        }
    }
    return {
        version: ver,
        size: best.size,
        get: (x, y) => x >= 0 && y >= 0 && x < best.size && y < best.size && best.dark[y][x]
    };
}

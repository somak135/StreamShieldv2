// The post box's HTTP API (sync/SPEC.md section 5).

/** A failed call: `code` is the post box's error code, or `network` / `bad_answer`. */
export class PostBoxError extends Error {
    constructor(code, status = 0) {
        super(code);
        this.name = 'PostBoxError';
        this.code = code;
        this.status = status;
    }
}

/** "https://x.workers.dev/" -> "https://x.workers.dev" (no trailing slash, no path changes). */
/**
 * What a person typed as a post box address, made into one: the phone shows it without
 * "https://" (Settings → Sync → Post box shows only the host), so a bare host gets https://.
 */
export function typedPostBoxUrl(text) {
    const t = String(text || '').trim();
    if (!t) return '';
    // Browsers differ on what new URL() accepts (Chromium took "https://not an address"): an
    // address has no spaces and a host name of letters, digits, dots and dashes (or [IPv6]).
    if (/\s/.test(t)) throw new Error('not an address');
    const url = normalizeUrl(/^[a-z][a-z0-9+.-]*:\/\//i.test(t) ? t : 'https://' + t);
    const host = new URL(url).hostname;
    if (!/^([a-z0-9-]+\.)*[a-z0-9-]+$/i.test(host) && !/^\[[0-9a-f:.]+\]$/i.test(host)) throw new Error('not an address');
    return url;
}

export function normalizeUrl(url) {
    const u = new URL(String(url).trim());
    if (u.protocol !== 'https:' && u.protocol !== 'http:') throw new Error('not http');
    return (u.origin + u.pathname).replace(/\/+$/, '');
}

/**
 * The timer of one call: `arm(ms)` (re)starts it; when it fires, `signal` (given to fetch)
 * aborts, and `race(p)` rejects even if `p` does not listen to the signal.
 */
class Deadline {
    constructor() {
        this.controller = new AbortController();
        this.signal = this.controller.signal;
        this.timer = null;
        this.fired = new Promise((resolve, reject) => {
            this.signal.addEventListener('abort', () => reject(new Error('timeout')), { once: true });
        });
        this.fired.catch(() => {});
    }

    arm(ms) {
        clearTimeout(this.timer);
        this.timer = setTimeout(() => this.controller.abort(), ms);
    }

    race(p) {
        return Promise.race([p, this.fired]);
    }

    clear() {
        clearTimeout(this.timer);
        this.timer = null;
    }
}

/** The answer's text, read as it arrives: each piece gives the deadline `idleMs` more. */
async function readText(res, deadline, idleMs) {
    const body = res.body;
    if (!body || typeof body.getReader !== 'function') return deadline.race(res.text());
    const reader = body.getReader();
    const decoder = new TextDecoder();
    let text = '';
    try {
        for (;;) {
            const { done, value } = await deadline.race(reader.read());
            if (done) break;
            deadline.arm(idleMs);
            text += decoder.decode(value, { stream: true });
        }
    } catch (e) {
        reader.cancel().catch(() => {});
        throw e;
    }
    return text + decoder.decode();
}

/**
 * How long a post box call may take before it counts as no connection (`network`). Without a
 * limit one stalled connection kept every later sync waiting behind it (one run at a time), and
 * stopped a join page's polling. Android's client has connect 15 s and read 30 s timeouts.
 */
export const DEFAULT_TIMEOUTS = Object.freeze({
    // Until the answer starts: connecting, sending the request, the post box's work.
    answerMs: 30_000,
    // Sending a large request takes longer: this many characters a second are allowed on top
    // (about 200 kbit/s; a 1.5 MB snapshot part gets 60 s more).
    uploadCharsPerSecond: 25_000,
    // Reading the answer: at most this long without any data arriving, however long the whole
    // answer takes (a pull page or a snapshot can be several megabytes on a slow connection).
    idleMs: 30_000
});

/** How often a joining device asks for the answer to its code (SPEC 6: every 2 s). */
export const JOIN_POLL_MS = 2000;
/** After the post box's 429 `rate_limited`, the wait before asking again. */
export const RATE_LIMITED_WAIT_MS = 30_000;

/**
 * The wait before the next rendezvous poll, after `error` (null when the poll found nothing).
 * Every 2 s for the whole 10 minutes: the post box counts only a GET that hands an answer over
 * (and the PUT) toward its 60 rendezvous calls per 10 minutes, not one that finds nothing, so
 * polling less often protects nothing and only shows the check code later than the phone does.
 */
export function joinPollDelay(error = null) {
    return error && error.code === 'rate_limited' ? RATE_LIMITED_WAIT_MS : JOIN_POLL_MS;
}

export class PostBox {
    /**
     * @param url the post box address
     * @param fetchImpl `fetch` (tests pass a fake post box)
     * @param timeouts [DEFAULT_TIMEOUTS], each may be replaced (tests: shorter)
     */
    constructor(url, fetchImpl = globalThis.fetch.bind(globalThis), timeouts = {}) {
        this.url = normalizeUrl(url);
        this.fetch = fetchImpl;
        this.timeouts = { ...DEFAULT_TIMEOUTS, ...timeouts };
    }

    async call(method, path, { auth = null, body = undefined, okStatuses = [200] } = {}) {
        const headers = {};
        if (body !== undefined) headers['Content-Type'] = 'application/json';
        if (auth) {
            headers.Authorization = 'Bearer ' + auth.authToken;
            headers['X-Device'] = auth.deviceId;
        }
        const text = body === undefined ? undefined : JSON.stringify(body);
        const { answerMs, uploadCharsPerSecond, idleMs } = this.timeouts;
        const deadline = new Deadline();
        try {
            deadline.arm(answerMs + (text ? Math.ceil(text.length * 1000 / uploadCharsPerSecond) : 0));
            let res;
            try {
                res = await deadline.race(this.fetch(this.url + path, {
                    method,
                    headers,
                    body: text,
                    credentials: 'omit',
                    cache: 'no-store',
                    signal: deadline.signal
                }));
            } catch (e) {
                throw new PostBoxError('network');
            }
            deadline.arm(idleMs);
            let raw;
            try {
                raw = await readText(res, deadline, idleMs);
            } catch (e) {
                // The answer stopped part way (connection lost, or no data for idleMs).
                throw new PostBoxError('network', res.status);
            }
            let data = null;
            try {
                data = raw ? JSON.parse(raw) : null;
            } catch (e) {
                data = null;
            }
            if (!okStatuses.includes(res.status)) {
                const code = data && typeof data.error === 'string' ? data.error : 'http_' + res.status;
                throw new PostBoxError(code, res.status);
            }
            if (!data || typeof data !== 'object') throw new PostBoxError('bad_answer', res.status);
            return { status: res.status, data };
        } finally {
            deadline.clear();
        }
    }

    /** Creates the space (201) or finds it with the same token (200). */
    async createSpace(auth) {
        const { status } = await this.call('PUT', '/v1/spaces/' + auth.spaceId, { auth, body: {}, okStatuses: [200, 201] });
        return status;
    }

    /** Stores a batch; returns its id. */
    async postBatch(auth, body) {
        const { data } = await this.call('POST', '/v1/spaces/' + auth.spaceId + '/batches', { auth, body });
        if (typeof data.id !== 'number') throw new PostBoxError('bad_answer');
        return data.id;
    }

    /** Deltas after `cursor`: `{batches, more, oldest, last, snapshot}`. */
    async getBatches(auth, cursor, limit = 100) {
        const { data } = await this.call('GET',
            '/v1/spaces/' + auth.spaceId + '/batches?after=' + encodeURIComponent(cursor) + '&limit=' + limit, { auth });
        if (!Array.isArray(data.batches)) throw new PostBoxError('bad_answer');
        return {
            batches: data.batches,
            more: !!data.more,
            oldest: typeof data.oldest === 'number' ? data.oldest : null,
            // The highest batch id the post box ever gave out (SPEC 5); null from a post box
            // that does not say (older than this field), never taken as 0.
            last: typeof data.last === 'number' && Number.isFinite(data.last) ? data.last : null,
            snapshot: data.snapshot && typeof data.snapshot === 'object' ? data.snapshot : null
        };
    }

    /** The latest complete snapshot, or null. */
    async getSnapshot(auth) {
        try {
            const { data } = await this.call('GET', '/v1/spaces/' + auth.spaceId + '/snapshot', { auth });
            return data;
        } catch (e) {
            if (e instanceof PostBoxError && e.code === 'no_snapshot') return null;
            throw e;
        }
    }

    async getDevices(auth) {
        const { data } = await this.call('GET', '/v1/spaces/' + auth.spaceId + '/devices', { auth });
        return Array.isArray(data.devices) ? data.devices : [];
    }

    async putRendezvous(rid, body) {
        await this.call('PUT', '/v1/rendezvous/' + encodeURIComponent(rid), { body, okStatuses: [200, 201] });
    }

    /** The rendezvous answer once it is there, else null. */
    async getRendezvous(rid) {
        try {
            const { data } = await this.call('GET', '/v1/rendezvous/' + encodeURIComponent(rid));
            return data;
        } catch (e) {
            if (e instanceof PostBoxError && e.code === 'not_found') return null;
            throw e;
        }
    }

    async health() {
        const { data } = await this.call('GET', '/v1/health');
        return data;
    }
}

/** A failed call in plain words, for the status line. */
export function describeError(e) {
    const code = e && e.code ? e.code : '';
    switch (code) {
        case 'network': return 'No connection to the post box';
        case 'unauthorized': return 'The post box did not accept this browser\'s sync code';
        case 'no_space': return 'This sync space no longer exists on the post box';
        case 'space_full': return 'The sync space is full';
        case 'rate_limited': return 'The post box asked to wait a little';
        case 'too_large': return 'Too much to send at once';
        case 'exists': return 'That sync space is already in use';
        case 'bad_answer': return 'The post box gave an answer this browser cannot read';
        default:
            if (e && e.status >= 500) return 'The post box had a problem';
            return 'Something went wrong while syncing';
    }
}

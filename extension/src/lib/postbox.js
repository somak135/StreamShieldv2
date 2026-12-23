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
export function normalizeUrl(url) {
    const u = new URL(String(url).trim());
    if (u.protocol !== 'https:' && u.protocol !== 'http:') throw new Error('not http');
    return (u.origin + u.pathname).replace(/\/+$/, '');
}

export class PostBox {
    /**
     * @param url the post box address
     * @param fetchImpl `fetch` (tests pass a fake post box)
     */
    constructor(url, fetchImpl = globalThis.fetch.bind(globalThis)) {
        this.url = normalizeUrl(url);
        this.fetch = fetchImpl;
    }

    async call(method, path, { auth = null, body = undefined, okStatuses = [200] } = {}) {
        const headers = {};
        if (body !== undefined) headers['Content-Type'] = 'application/json';
        if (auth) {
            headers.Authorization = 'Bearer ' + auth.authToken;
            headers['X-Device'] = auth.deviceId;
        }
        let res;
        try {
            res = await this.fetch(this.url + path, {
                method,
                headers,
                body: body === undefined ? undefined : JSON.stringify(body),
                credentials: 'omit',
                cache: 'no-store'
            });
        } catch (e) {
            throw new PostBoxError('network');
        }
        let data = null;
        try {
            data = await res.json();
        } catch (e) {
            data = null;
        }
        if (!okStatuses.includes(res.status)) {
            const code = data && typeof data.error === 'string' ? data.error : 'http_' + res.status;
            throw new PostBoxError(code, res.status);
        }
        if (!data || typeof data !== 'object') throw new PostBoxError('bad_answer', res.status);
        return { status: res.status, data };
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

    /** Deltas after `cursor`: `{batches, more, oldest, snapshot}`. */
    async getBatches(auth, cursor, limit = 100) {
        const { data } = await this.call('GET',
            '/v1/spaces/' + auth.spaceId + '/batches?after=' + encodeURIComponent(cursor) + '&limit=' + limit, { auth });
        if (!Array.isArray(data.batches)) throw new PostBoxError('bad_answer');
        return {
            batches: data.batches,
            more: !!data.more,
            oldest: typeof data.oldest === 'number' ? data.oldest : null,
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

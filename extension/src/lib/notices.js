// Release notices: short warnings the owner puts in notice.json in the repository (for example
// "YouTube changed something; resume points may not work until the next update"), shown at the
// top of the library page until the person dismisses them.
//
// The file (shared with the app):
//   {"notices": [{"id": "2026-12-20-downloads", "text": "One or two sentences.",
//                 "platform": "app" | "extension" | "all", "fixedIn": 48, "until": "2027-01-31"}]}
// Only `id` and `text` are required; a missing `platform` means all. `fixedIn` is an app
// versionCode, so the extension ignores it. `until` is the last day a notice is shown (a date is
// shown through the end of that day, local time; a full ISO time until that moment; a date that
// cannot be read is ignored). Unknown fields are ignored; a missing or broken file means no
// notice. It is read at most once a day, without cookies, and the answer is kept in storage.local
// (`notices: {checkedAt, list, failedAt}`; dismissed ids in `dismissedNotices`). Failures are
// silent. A read that got no answer (no connection, too slow, a server error) is tried again an
// hour later rather than the next day: a library page opened offline, right after installing or
// on a laptop just woken, would otherwise hide an urgent warning for a whole day. An answer,
// including "no such file" (404), counts for the day.

export const NOTICE_CHECK_EVERY_MS = 24 * 3600 * 1000;
export const NOTICE_RETRY_AFTER_FAILURE_MS = 3600 * 1000;
export const NOTICE_FETCH_TIMEOUT_MS = 15000;
/** Larger answers are not a notice file (it holds a few sentences). */
const MAX_FILE_CHARS = 64 * 1024;
const MAX_NOTICES = 20;
const MAX_ID_CHARS = 100;
const MAX_TEXT_CHARS = 400;
/** Dismissed ids kept: the newest (an id dismissed long ago belongs to a notice long gone). */
const MAX_DISMISSED = 100;

/** The notices in notice.json's text, in order; [] for a broken file. */
export function parseNotices(text) {
    let data;
    try {
        data = JSON.parse(text);
    } catch (e) {
        return [];
    }
    const list = data && typeof data === 'object' && Array.isArray(data.notices) ? data.notices : [];
    const out = [];
    for (const n of list) {
        if (out.length >= MAX_NOTICES) break;
        if (!n || typeof n !== 'object') continue;
        const id = typeof n.id === 'string' ? n.id.trim() : '';
        let body = typeof n.text === 'string' ? n.text.trim() : '';
        if (!id || id.length > MAX_ID_CHARS || !body) continue;
        if (body.length > MAX_TEXT_CHARS) body = body.slice(0, MAX_TEXT_CHARS - 1).trimEnd() + '…';
        out.push({
            id,
            text: body,
            platform: typeof n.platform === 'string' ? n.platform.trim().toLowerCase() : 'all',
            until: typeof n.until === 'string' ? n.until.trim() : ''
        });
    }
    return out;
}

/** Whether a notice's `until` has passed at `now` (ms). */
export function noticeEnded(until, now = Date.now()) {
    if (!until) return false;
    const day = /^(\d{4})-(\d{2})-(\d{2})$/.exec(until);
    // Shown through the whole of that day, wherever the person is.
    if (day) return now >= new Date(Number(day[1]), Number(day[2]) - 1, Number(day[3]) + 1).getTime();
    const at = Date.parse(until);
    return Number.isFinite(at) && now > at;
}

/**
 * The first notice of `list` for `platform` ('extension': those for 'extension' or 'all') that
 * was not dismissed and has not ended: `{id, text}`, or null.
 */
export function noticeToShow(list, { platform = 'extension', dismissed = [], now = Date.now() } = {}) {
    for (const n of list || []) {
        if (n.platform !== 'all' && n.platform !== platform) continue;
        if (dismissed.includes(n.id) || noticeEnded(n.until, now)) continue;
        return { id: n.id, text: n.text };
    }
    return null;
}

/** Reads notice.json once a day and remembers what was dismissed (the background owns it). */
export class Notices {
    /**
     * @param settings key-value settings (chrome.storage.local)
     * @param url notice.json's address ('' = no notices)
     * @param fetch `fetch` (tests: a fake)
     */
    constructor({ settings, url, fetch = (...a) => globalThis.fetch(...a), now = Date.now,
        platform = 'extension', timeoutMs = NOTICE_FETCH_TIMEOUT_MS }) {
        this.settings = settings;
        this.url = url;
        this.fetch = fetch;
        this.now = now;
        this.platform = platform;
        this.timeoutMs = timeoutMs;
        this.checking = null;
    }

    /** The notice to show now, or null; reads the file first when the last look was a day ago. */
    async current() {
        try {
            await this.checkIfDue();
            const { notices, dismissedNotices } = await this.settings.get(['notices', 'dismissedNotices']);
            return noticeToShow((notices && notices.list) || [], {
                platform: this.platform, dismissed: Array.isArray(dismissedNotices) ? dismissedNotices : [], now: this.now()
            });
        } catch (e) {
            return null;
        }
    }

    /** Remembers that the person dismissed notice `id`: it is not shown again. */
    async dismiss(id) {
        if (!id) return;
        const { dismissedNotices } = await this.settings.get('dismissedNotices');
        const list = (Array.isArray(dismissedNotices) ? dismissedNotices : []).filter((x) => x !== id);
        list.push(id);
        await this.settings.set({ dismissedNotices: list.slice(-MAX_DISMISSED) });
    }

    async checkIfDue() {
        if (!this.url) return;
        const { notices } = await this.settings.get('notices');
        const now = this.now();
        // A clock set back since (a time in the future) counts as due.
        const within = (at, ms) => !!at && at <= now && now - at < ms;
        if (within(notices && notices.checkedAt, NOTICE_CHECK_EVERY_MS)) return;
        if (within(notices && notices.failedAt, NOTICE_RETRY_AFTER_FAILURE_MS)) return;
        // Two library tabs opening together read the file once.
        if (!this.checking) this.checking = this.check(notices).finally(() => { this.checking = null; });
        await this.checking;
    }

    async check(cached) {
        const startedAt = this.now();
        const kept = (cached && Array.isArray(cached.list)) ? cached.list : [];
        let text;
        try {
            text = await this.download();
        } catch (e) {
            // No connection, too slow or a server error: what was read before stays, the last
            // answer's time too, and the file is tried again in an hour.
            await this.settings.set({ notices: { checkedAt: (cached && cached.checkedAt) || 0, list: kept, failedAt: startedAt } });
            return;
        }
        await this.settings.set({ notices: { checkedAt: startedAt, list: text === null ? [] : parseNotices(text) } });
    }

    /** notice.json's text; null when the file is not there (no notices). Throws on failures. */
    async download() {
        const stop = new AbortController();
        const timer = setTimeout(() => stop.abort(), this.timeoutMs);
        try {
            // Without cookies. GitHub sees the request as it sees any download: the IP address and
            // the extension's origin (an id that stays the same for this install), so it can tell
            // one install's daily reads apart. Nothing about the library is sent.
            const r = await this.fetch(this.url, { credentials: 'omit', cache: 'no-cache', signal: stop.signal });
            if (r.status === 404 || r.status === 410) return null;
            if (!r.ok) throw new Error('HTTP ' + r.status);
            const text = await r.text();
            return text.length > MAX_FILE_CHARS ? '' : text;
        } finally {
            clearTimeout(timer);
        }
    }
}

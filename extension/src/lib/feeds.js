// New uploads of subscribed channels for the library's Home, from each channel's public RSS feed
// (https://www.youtube.com/feeds/videos.xml?channel_id=...), as the phone does. The background
// fetches them without cookies, at most every 6 hours per channel, four at a time.
//
// Service workers have no DOMParser, so the feed is read with a small, strict pattern parser.

export const FEED_TTL_MS = 6 * 3600 * 1000;
const CONCURRENCY = 4;

function decodeXml(s) {
    return String(s || '')
        .replace(/<!\[CDATA\[([\s\S]*?)\]\]>/g, '$1')
        .replace(/&#x([0-9a-f]+);/gi, (_, h) => safeChar(parseInt(h, 16)))
        .replace(/&#(\d+);/g, (_, d) => safeChar(parseInt(d, 10)))
        .replace(/&quot;/g, '"').replace(/&apos;/g, '\'').replace(/&lt;/g, '<').replace(/&gt;/g, '>')
        .replace(/&amp;/g, '&')
        .trim();
}

function safeChar(code) {
    try {
        return String.fromCodePoint(code);
    } catch (e) {
        return '';
    }
}

function tag(xml, name) {
    const m = new RegExp('<' + name + '(?:\\s[^>]*)?>([\\s\\S]*?)</' + name + '>').exec(xml);
    return m ? decodeXml(m[1]) : '';
}

/** Entries of a channel feed: `{videoId, title, channelId, channelName, published, views, short}`. */
export function parseFeed(xml, channelId = '') {
    const text = String(xml || '');
    const feedAuthor = tag(text.split('<entry')[0] || '', 'name');
    const out = [];
    const re = /<entry[\s>]([\s\S]*?)<\/entry>/g;
    let m;
    while ((m = re.exec(text))) {
        const e = m[1];
        const videoId = tag(e, 'yt:videoId');
        if (!/^[A-Za-z0-9_-]{6,20}$/.test(videoId)) continue;
        const link = /<link[^>]*rel="alternate"[^>]*href="([^"]+)"/.exec(e) || /<link[^>]*href="([^"]+)"/.exec(e);
        const views = /<media:statistics[^>]*views="(\d+)"/.exec(e);
        const published = Date.parse(tag(e, 'published')) || 0;
        out.push({
            videoId,
            title: tag(e, 'title'),
            channelId: tag(e, 'yt:channelId') || channelId,
            channelName: tag(e, 'name') || feedAuthor,
            published,
            views: views ? Number(views[1]) : 0,
            short: !!(link && /\/shorts\//.test(decodeXml(link[1])))
        });
    }
    return out;
}

export function feedUrl(channelId) {
    return 'https://www.youtube.com/feeds/videos.xml?channel_id=' + encodeURIComponent(channelId);
}

/**
 * Refreshes the feeds of `channelIds` that are older than the TTL (or all with `force`, still
 * at most once every 10 minutes). Returns the number fetched.
 */
export async function refreshFeeds(store, channelIds, { force = false, now = Date.now, fetch = globalThis.fetch.bind(globalThis) } = {}) {
    const known = new Map((await store.listFeeds()).map((x) => [x.channelId, x]));
    const due = [];
    for (const id of channelIds) {
        const f = known.get(id);
        const age = f ? now() - (f.fetchedAt || 0) : Infinity;
        if (age >= FEED_TTL_MS || (force && age >= 10 * 60 * 1000)) due.push(id);
    }
    let fetched = 0;
    const work = async () => {
        while (due.length) {
            const id = due.shift();
            try {
                const res = await fetch(feedUrl(id), { credentials: 'omit', cache: 'no-store' });
                if (!res.ok) throw new Error('http ' + res.status);
                const items = parseFeed(await res.text(), id).slice(0, 15);
                await store.putFeed({ channelId: id, fetchedAt: now(), items, failed: false });
                fetched++;
            } catch (e) {
                const old = await store.getFeed(id);
                await store.putFeed({ channelId: id, fetchedAt: now(), items: old ? old.items : [], failed: true });
            }
        }
    };
    await Promise.all(Array.from({ length: CONCURRENCY }, work));
    return fetched;
}

/** Whether any subscribed channel's feed is older than the TTL (or missing). */
export async function feedsStale(store, subscriptions, now = Date.now) {
    const known = new Map((await store.listFeeds()).map((x) => [x.channelId, x]));
    return subscriptions.some((s) => {
        const f = known.get(s.k);
        return !f || now() - (f.fetchedAt || 0) >= FEED_TTL_MS;
    });
}

/** New uploads of the subscribed channels, newest first (Shorts left out). */
export async function homeFeed(store, subscriptions, limit = 60) {
    const known = new Map((await store.listFeeds()).map((x) => [x.channelId, x]));
    const items = [];
    for (const sub of subscriptions) {
        const f = known.get(sub.k);
        if (!f) continue;
        for (const it of f.items || []) {
            if (it.short) continue;
            items.push({ ...it, channelName: it.channelName || sub.name || '' });
        }
    }
    return items.sort((a, b) => b.published - a.published).slice(0, limit);
}

// Small helpers for the extension's own pages (popup and library). Text from YouTube (titles,
// channel names) is untrusted: it only ever goes into textContent, never into markup.

export const api = globalThis.browser || globalThis.chrome;

/** `h('div', {class: 'x', onclick: fn}, 'text', child, ...)`. */
export function h(tag, attrs, ...children) {
    const el = tag === 'svg' || tag === 'path' || tag === 'circle' || tag === 'rect' || tag === 'g' ||
        tag === 'linearGradient' || tag === 'stop' || tag === 'defs'
        ? document.createElementNS('http://www.w3.org/2000/svg', tag)
        : document.createElement(tag);
    for (const [k, v] of Object.entries(attrs || {})) {
        if (v === undefined || v === null || v === false) continue;
        if (k.startsWith('on') && typeof v === 'function') el.addEventListener(k.slice(2), v);
        else if (k === 'class') el.setAttribute('class', v);
        else if (k === 'text') el.textContent = v;
        else if (k === 'dataset') Object.assign(el.dataset, v);
        else if (v === true) el.setAttribute(k, '');
        else el.setAttribute(k, String(v));
    }
    for (const c of children.flat()) {
        if (c === undefined || c === null || c === false) continue;
        el.appendChild(typeof c === 'string' || typeof c === 'number' ? document.createTextNode(String(c)) : c);
    }
    return el;
}

/** Sends a message to the background; resolves `{error}` instead of throwing. */
export async function ask(msg) {
    try {
        const r = await api.runtime.sendMessage(msg);
        return r || { error: 'No answer' };
    } catch (e) {
        return { error: 'No answer' };
    }
}

/**
 * A link click that opens it in place (main button, no Ctrl, Cmd, Shift or Alt): the page is
 * left or, in the popup, closed. Other clicks open another tab or window and keep the page.
 */
export function plainClick(e) {
    return !!e && e.button === 0 && !e.ctrlKey && !e.metaKey && !e.shiftKey && !e.altKey;
}

export function timeAgo(ms, now = Date.now()) {
    if (!ms) return '';
    const s = Math.max(0, Math.round((now - ms) / 1000));
    if (s < 45) return 'just now';
    const m = Math.round(s / 60);
    if (m < 60) return m === 1 ? '1 minute ago' : m + ' minutes ago';
    const hr = Math.round(m / 60);
    if (hr < 24) return hr === 1 ? '1 hour ago' : hr + ' hours ago';
    const d = Math.round(hr / 24);
    if (d < 7) return d === 1 ? 'yesterday' : d + ' days ago';
    if (d < 31) {
        const w = Math.round(d / 7);
        return w === 1 ? '1 week ago' : w + ' weeks ago';
    }
    const mo = Math.round(d / 30);
    if (mo < 12) return mo === 1 ? '1 month ago' : mo + ' months ago';
    const y = Math.round(d / 365);
    return y <= 1 ? '1 year ago' : y + ' years ago';
}

export function formatTime(sec) {
    const s = Math.max(0, Math.floor(Number(sec) || 0));
    const hr = Math.floor(s / 3600);
    const m = Math.floor((s % 3600) / 60);
    const r = String(s % 60).padStart(2, '0');
    return hr > 0 ? hr + ':' + String(m).padStart(2, '0') + ':' + r : m + ':' + r;
}

export function thumb(videoId) {
    return 'https://i.ytimg.com/vi/' + encodeURIComponent(videoId) + '/mqdefault.jpg';
}

export function watchUrl(videoId) {
    return 'https://www.youtube.com/watch?v=' + encodeURIComponent(videoId);
}

export function channelUrl(channelId) {
    return 'https://www.youtube.com/channel/' + encodeURIComponent(channelId);
}

/** The sync status in plain words: `{text, tone}` with tone 'ok', 'warn' or 'off'. */
export function statusLine(st) {
    if (!st || st.error) return { text: 'Sync status unknown', tone: 'warn' };
    if (!st.syncing) return { text: 'Sync is off on this browser', tone: 'off' };
    if (st.running && !st.lastOk) return { text: 'Syncing…', tone: 'ok' };
    if (st.lastError && st.lastErrorAt >= (st.lastOk || 0)) {
        return { text: 'Could not sync: ' + st.lastError.charAt(0).toLowerCase() + st.lastError.slice(1) + '. It will try again.', tone: 'warn' };
    }
    if (st.lastOk) return { text: 'Synced ' + timeAgo(st.lastOk), tone: 'ok' };
    return { text: 'Waiting to sync', tone: 'ok' };
}

// Icons (24-unit paths, Material-like outlines).
const ICONS = {
    home: 'M12 3 3 10.5V21h6v-6h6v6h6V10.5L12 3zm7 16h-2v-6H7v6H5v-7.6l7-5.4 7 5.4V19z',
    history: 'M13 3a9 9 0 0 0-9 9H1l3.9 3.9L9 12H6a7 7 0 1 1 2.05 4.95l-1.42 1.42A9 9 0 1 0 13 3zm-1 5v5l4.25 2.52.77-1.28-3.52-2.09V8H12z',
    later: 'M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20zm0 18a8 8 0 1 1 0-16 8 8 0 0 1 0 16zm.5-13H11v6l5.25 3.15.75-1.23-4.5-2.67V7z',
    like: 'M18.77 11h-4.23l1.52-4.94C16.38 5.03 15.54 4 14.38 4c-.58 0-1.14.24-1.52.65L7 11H3v10h14.43c1.06 0 1.98-.74 2.19-1.77l1.34-6.5c.27-1.4-.79-2.73-2.19-2.73zM7 20H4v-8h3v8zm12.98-6.79-1.34 6.5c-.11.51-.57.88-1.11.88H8v-8.61l5.6-6.06c.19-.2.47-.32.78-.32.45 0 .79.4.66.82L13.18 12h5.59c.75 0 1.32.68 1.21 1.21z',
    likeFilled: 'M3 11h3v10H3V11zm15.77 0h-4.23l1.52-4.94C16.38 5.03 15.54 4 14.38 4c-.58 0-1.14.24-1.52.65L8 10v11h9.43c1.06 0 1.98-.74 2.19-1.77l1.34-6.5c.27-1.4-.79-2.73-2.19-2.73z',
    laterFilled: 'M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20zm4.25 14.15-5.25-3.15V7h1.5v5.25l4.5 2.67-.75 1.23z',
    playlist: 'M3 6h12v2H3V6zm0 4h12v2H3v-2zm0 4h8v2H3v-2zm14-4v8l6-4-6-4z',
    subs: 'M10 18v-6l5 3-5 3zm7-15H7v1h10V3zm3 3H4v1h16V6zm2 3H2v12h20V9zM3 10h18v10H3V10z',
    sync: 'M12 4V1L8 5l4 4V6a6 6 0 0 1 5.65 8.03l1.46 1.46A7.96 7.96 0 0 0 20 12a8 8 0 0 0-8-8zm0 14a6 6 0 0 1-5.65-8.03L4.89 8.51A7.96 7.96 0 0 0 4 12a8 8 0 0 0 8 8v3l4-4-4-4v3z',
    close: 'M19 6.41 17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 19 17.59 13.41 12z',
    refresh: 'M17.65 6.35A7.96 7.96 0 0 0 12 4a8 8 0 1 0 7.73 10h-2.08A6 6 0 1 1 12 6c1.66 0 3.14.69 4.22 1.78L13 11h7V4l-2.35 2.35z',
    open: 'M19 19H5V5h7V3H5a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7h-2v7zM14 3v2h3.59l-9.83 9.83 1.41 1.41L19 6.41V10h2V3h-7z',
    device: 'M4 6h18V4H4a2 2 0 0 0-2 2v11H0v3h14v-3H4V6zm19 2h-6a1 1 0 0 0-1 1v10a1 1 0 0 0 1 1h6a1 1 0 0 0 1-1V9a1 1 0 0 0-1-1zm-1 9h-4v-7h4v7z',
    phone: 'M17 1H7a2 2 0 0 0-2 2v18a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V3a2 2 0 0 0-2-2zm0 18H7V5h10v14z',
    info: 'M11 7h2v2h-2V7zm0 4h2v6h-2v-6zm1-9a10 10 0 1 0 0 20 10 10 0 0 0 0-20zm0 18a8 8 0 1 1 0-16 8 8 0 0 1 0 16z'
};

export function icon(name, size = 24) {
    return h('svg', { viewBox: '0 0 24 24', width: size, height: size, 'aria-hidden': 'true', class: 'icon' },
        h('path', { d: ICONS[name] || '' }));
}

/** Draws `qr` (from vendor/qr.js) as an SVG with a quiet zone, dark modules on white. */
export function qrSvg(qr, px = 4) {
    const quiet = 4;
    const n = qr.size + quiet * 2;
    let d = '';
    for (let y = 0; y < qr.size; y++) {
        for (let x = 0; x < qr.size; x++) {
            if (qr.get(x, y)) d += 'M' + (x + quiet) + ' ' + (y + quiet) + 'h1v1h-1z';
        }
    }
    return h('svg', { viewBox: '0 0 ' + n + ' ' + n, width: n * px, height: n * px, class: 'qr', role: 'img', 'shape-rendering': 'crispEdges' },
        h('rect', { width: n, height: n, fill: '#ffffff' }),
        h('path', { d, fill: '#000000' }));
}

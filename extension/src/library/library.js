// The library page: Home, History, Watch later, Liked videos, Playlists, Subscriptions and Sync.
// All library data comes from the background; this page never writes the store itself.

import { BUILD_COMMIT } from '../config.js';
import { toBase64Url } from '../lib/b64.js';
import { joinCode, newJoinKeys, openJoinAnswer, randomId } from '../lib/crypto.js';
import { offerDetail, offerExpired, offerTitle, offerUrl } from '../lib/continue.js';
import { diagnosticsText, readEnvironment } from '../lib/diagnostics.js';
import { JOIN_POLL_MS, PostBox, PostBoxError, describeError, joinPollDelay, typedPostBoxUrl } from '../lib/postbox.js';
import { encodeQr } from '../vendor/qr.js';
import {
    api, ask, channelUrl, formatTime, h, icon, plainClick, qrSvg, statusLine, thumb, timeAgo, watchUrl
} from '../ui/ui.js';

const main = document.getElementById('main');
const SECTIONS = [
    ['home', 'Home', 'home'],
    ['history', 'History', 'history'],
    ['watch-later', 'Watch later', 'later'],
    ['liked', 'Liked videos', 'like'],
    ['playlists', 'Playlists', 'playlist'],
    ['subscriptions', 'Subscriptions', 'subs'],
    null,
    ['sync', 'Sync', 'sync']
];
const HISTORY_PAGE = 120;

let renderToken = 0;
let lastRenderAt = 0;
let leaving = [];          // cleanups of the shown section (timers, polling)
let historyShown = HISTORY_PAGE;
let homeRefreshed = false;
let drawnHash = null;       // the address main was last drawn for

// ---- Navigation -----------------------------------------------------------------------------------

function route() {
    const hash = (location.hash || '#home').slice(1);
    const [name, ...rest] = hash.split('/');
    return { name: name || 'home', arg: decodeURIComponent(rest.join('/')) };
}

function renderNav() {
    const nav = document.getElementById('nav');
    const { name } = route();
    nav.replaceChildren(...SECTIONS.map((s) => {
        if (!s) return h('hr');
        const current = s[0] === name || (s[0] === 'playlists' && name === 'playlist');
        return h('a', { href: '#' + s[0], 'aria-current': current ? 'page' : null }, icon(s[2], 22), s[1]);
    }));
}

async function render() {
    const token = ++renderToken;
    lastRenderAt = Date.now();
    leaving.forEach((fn) => { try { fn(); } catch (e) {} });
    leaving = [];
    renderNav();
    const { name, arg } = route();
    const view = {
        home: renderHome, history: renderHistory, 'watch-later': () => renderList('WATCH_LATER'),
        liked: () => renderList('LIKED'), playlists: renderPlaylists, playlist: () => renderList(arg),
        subscriptions: renderSubscriptions, sync: renderSync
    }[name] || renderHome;
    const [content, banner] = await Promise.all([view(), accessBanner()]);
    if (token !== renderToken) return;
    // Drawn again in place (the library changed) while scrolled: the part marked data-anchor
    // (Home's uploads) stays where it is on screen when something above it comes or goes (the
    // "Continue" card), instead of the list jumping. Every node is new, so the browser's own
    // scroll anchoring cannot do this.
    const again = drawnHash === location.hash && window.scrollY > 0;
    const before = again ? anchorTop() : null;
    main.replaceChildren(...[noticeSlot, banner].concat(content).filter(Boolean));
    drawnHash = location.hash;
    const after = before === null ? null : anchorTop();
    if (after !== null && after !== before) window.scrollBy(0, after - before);
}

/** Where the shown section's anchor is on screen (px from the top), or null when it has none. */
function anchorTop() {
    const anchor = main.querySelector('[data-anchor]');
    return anchor ? anchor.getBoundingClientRect().top : null;
}

// ---- Release notices --------------------------------------------------------------------------

/**
 * The owner's notice about a YouTube breakage (notice.json, read by the background at most once
 * a day), at the top of every section until dismissed. It is filled when the answer comes, so a
 * slow or failed read never holds the page up; failures show nothing.
 */
const noticeSlot = h('div', { class: 'notice-slot' });

function showNotice(notice) {
    if (!notice || !notice.id || !notice.text) {
        delete noticeSlot.dataset.id;
        noticeSlot.replaceChildren();
        return;
    }
    if (noticeSlot.dataset.id === notice.id) return;
    noticeSlot.dataset.id = notice.id;
    const dismiss = h('button', { class: 'btn', type: 'button', onclick: async () => {
        dismiss.disabled = true;
        const r = await ask({ type: 'dismissNotice', id: notice.id });
        // The next notice, if there is one.
        showNotice(r && !r.error ? r.notice : null);
    } }, 'Dismiss');
    noticeSlot.replaceChildren(h('div', { class: 'panel notice', role: 'status' },
        icon('info', 22),
        // Text only: the file is read from the network, so it never becomes markup.
        h('p', { text: notice.text }),
        dismiss));
}

ask({ type: 'notice' }).then((r) => showNotice(r && !r.error ? r.notice : null));

const YOUTUBE = { origins: ['https://www.youtube.com/*'] };

/**
 * Without access to youtube.com nothing is recorded there (Firefox may leave it to the person;
 * Chrome can be set to "on click"): say so, with a button to allow it.
 */
async function accessBanner() {
    try {
        if (await api.permissions.contains(YOUTUBE)) return null;
    } catch (e) {
        return null;
    }
    return h('div', { class: 'panel access' },
        h('h3', { text: 'Allow StreamShield on YouTube' }),
        h('p', { text: 'To keep your history and resume points and to make YouTube\'s Subscribe and Like buttons work, StreamShield needs access to youtube.com.' }),
        h('div', { class: 'btns' }, h('button', { class: 'btn primary', type: 'button', onclick: async () => {
            try {
                if (await api.permissions.request(YOUTUBE)) render();
            } catch (e) {}
        } }, 'Allow on YouTube')));
}

window.addEventListener('hashchange', () => {
    historyShown = HISTORY_PAGE;
    render().then(() => main.focus({ preventScroll: true }));
    window.scrollTo(0, 0);
});

// ---- Pieces -----------------------------------------------------------------------------------------

function progressBar(p, n) {
    if (!(n > 0 && p > 0)) return null;
    return h('div', { class: 'progress' }, h('span', { style: 'width:' + Math.min(100, (p / n) * 100).toFixed(1) + '%' }));
}

function durationBadge(n) {
    return n > 0 ? h('span', { class: 'duration', text: formatTime(n) }) : null;
}

function videoCard({ id, title, meta, p = 0, n = 0, showDuration = true }) {
    return h('a', { class: 'vcard', href: watchUrl(id) },
        h('div', { class: 'frame' }, h('img', { src: thumb(id), alt: '', loading: 'lazy' }),
            showDuration ? durationBadge(n) : null, progressBar(p, n)),
        h('div', { class: 'vtitle', text: title || 'YouTube video', title: title || '' }),
        h('div', { class: 'vmeta', text: meta.filter(Boolean).join(' · ') }));
}

function videoRow({ id, title, meta, p = 0, n = 0, onRemove, removeLabel }) {
    return h('div', { class: 'vrow' },
        h('a', { href: watchUrl(id) },
            h('div', { class: 'frame' }, h('img', { src: thumb(id), alt: '', loading: 'lazy' }), durationBadge(n), progressBar(p, n))),
        h('a', { class: 'text', href: watchUrl(id) },
            h('div', { class: 'vtitle', text: title || 'YouTube video', title: title || '' }),
            h('div', { class: 'vmeta', text: meta.filter(Boolean).join(' · ') })),
        onRemove ? h('button', { class: 'btn icon-only remove', type: 'button', title: removeLabel, 'aria-label': removeLabel, onclick: onRemove }, icon('close', 20)) : null);
}

function empty(text) {
    return h('div', { class: 'empty', text });
}

function heading(title, ...extra) {
    return h('div', { class: 'head' }, h('h1', { text: title }), h('span', { class: 'spacer' }), ...extra);
}

/** A small yes/no dialog. Resolves true for yes. */
function confirmDialog(title, text, yes) {
    return new Promise((resolve) => {
        const d = h('dialog', {},
            h('h3', { text: title }),
            h('p', { text }),
            h('div', { class: 'btns' },
                h('button', { class: 'btn', type: 'button', onclick: () => d.close('no') }, 'Cancel'),
                h('button', { class: 'btn primary', type: 'button', onclick: () => d.close('yes') }, yes)));
        d.addEventListener('close', () => {
            d.remove();
            resolve(d.returnValue === 'yes');
        });
        document.body.append(d);
        d.showModal();
    });
}

function views(n) {
    if (!n) return '';
    if (n >= 1e9) return (n / 1e9).toFixed(n >= 1e10 ? 0 : 1).replace(/\.0$/, '') + 'B views';
    if (n >= 1e6) return (n / 1e6).toFixed(n >= 1e7 ? 0 : 1).replace(/\.0$/, '') + 'M views';
    if (n >= 1e3) return (n / 1e3).toFixed(n >= 1e4 ? 0 : 1).replace(/\.0$/, '') + 'K views';
    return n + (n === 1 ? ' view' : ' views');
}

// ---- Home ---------------------------------------------------------------------------------------

/** The "Continue from another device" offer shown on Home, if any. */
let shownOffer = null;

/**
 * "Continue from another device" (lib/continue.js): the video watched on another device in the
 * last hour, at the top of Continue watching. The X dismisses it on this browser only.
 */
function continueCard(offer) {
    const dismiss = h('button', { class: 'btn icon-only', type: 'button', title: 'Dismiss', 'aria-label': 'Dismiss', onclick: async () => {
        dismiss.disabled = true;
        await ask({ type: 'dismissContinue', videoId: offer.videoId, watchedAt: offer.watchedAt });
        render();
    } }, icon('close', 20));
    const url = offerUrl(offer);
    // Opening it counts as dismissing it (as in the app): the card does not stay for the rest of
    // the hour when the video never plays. A plain click leaves this page, and a message sent as
    // a page unloads can be lost: it goes to the video once the dismissal is answered. Clicks
    // that open another tab or window keep this page and the link's own way.
    const opened = () => ask({ type: 'dismissContinue', videoId: offer.videoId, watchedAt: offer.watchedAt });
    const onclick = (e) => {
        if (!plainClick(e)) {
            opened();
            return;
        }
        e.preventDefault();
        opened().then(() => location.assign(url));
    };
    const link = (attrs, ...children) => h('a', { ...attrs, href: url, onclick,
        onauxclick: (e) => { if (e.button === 1) opened(); } }, ...children);
    return h('div', { class: 'offer' },
        link({ class: 'frame', tabindex: '-1', 'aria-hidden': 'true' },
            h('img', { src: thumb(offer.videoId), alt: '' }), progressBar(offer.positionSec, offer.durationSec)),
        link({ class: 'text' },
            h('div', { class: 'offer-title', text: offerTitle(offer), title: offer.title || '' }),
            h('div', { class: 'vmeta offer-detail', text: offerDetail(offer, Date.now()) })),
        h('div', { class: 'btns' }, link({ class: 'btn primary' }, 'Continue'), dismiss));
}

/** A Home left open: the offer's "N min ago" moves on, and it goes once it is an hour old. */
function refreshContinueCard() {
    const card = main.querySelector('.offer');
    if (!card || !shownOffer) return;
    if (offerExpired(shownOffer, Date.now())) {
        if (route().name === 'home') render();
        return;
    }
    const detail = card.querySelector('.offer-detail');
    if (detail) detail.textContent = offerDetail(shownOffer, Date.now());
}

async function renderHome() {
    const data = await ask({ type: 'home' });
    if (data.error) return [heading('Home'), empty('The library could not be read.')];
    const out = [heading('Home')];
    const offer = data.continueOffer || null;
    shownOffer = offer;
    // The offered video is in the card: not again in the row under it.
    const rest = data.continueWatching.filter((r) => !offer || r.k !== offer.videoId);
    if (offer || rest.length) out.push(h('h2', { text: 'Continue watching' }));
    if (offer) out.push(continueCard(offer));
    if (rest.length) {
        out.push(h('div', { class: 'row' }, rest.map((r) => videoCard({
            id: r.k, title: r.ti, p: r.p, n: r.n, showDuration: false,
            meta: [r.cn, 'stopped at ' + formatTime(r.p)]
        }))));
    }
    const refresh = h('button', { class: 'btn text', type: 'button', onclick: async () => {
        refresh.disabled = true;
        await ask({ type: 'home', refresh: true, force: true });
        render();
    } }, icon('refresh', 20), 'Refresh');
    // The anchor: it keeps its place on screen when the Continue card above it comes or goes.
    out.push(h('div', { class: 'head', dataset: { anchor: 'uploads' } }, h('h2', { text: 'New from your subscriptions' }), h('span', { class: 'spacer' }),
        data.subscriptions ? refresh : null));
    if (!data.subscriptions) {
        out.push(empty('Subscribe to channels on YouTube, or in StreamShield on your phone, and their new videos show up here.'));
    } else if (!data.uploads.length) {
        out.push(empty(data.stale ? 'Looking for new videos…' : 'No new videos from your subscriptions.'));
    } else {
        out.push(h('div', { class: 'grid' }, data.uploads.map((v) => videoCard({
            id: v.videoId, title: v.title, meta: [v.channelName, views(v.views), timeAgo(v.published)]
        }))));
    }
    if (data.stale && !homeRefreshed) {
        homeRefreshed = true;
        ask({ type: 'home', refresh: true }).then(() => { if (route().name === 'home') render(); });
    }
    return out;
}

// ---- History ------------------------------------------------------------------------------------

function dayLabel(ms, now = new Date()) {
    const d = new Date(ms);
    const start = (x) => new Date(x.getFullYear(), x.getMonth(), x.getDate()).getTime();
    const days = Math.round((start(now) - start(d)) / 86400000);
    if (days <= 0) return 'Today';
    if (days === 1) return 'Yesterday';
    if (days < 7) return d.toLocaleDateString(undefined, { weekday: 'long' });
    return d.toLocaleDateString(undefined, { day: 'numeric', month: 'long', year: d.getFullYear() === now.getFullYear() ? undefined : 'numeric' });
}

async function renderHistory() {
    const data = await ask({ type: 'history' });
    const clear = h('button', { class: 'btn danger', type: 'button', onclick: async () => {
        const ok = await confirmDialog('Clear all history?', 'Your watch history and resume points are removed here and on every synced device.', 'Clear history');
        if (!ok) return;
        await ask({ type: 'clearHistory' });
        render();
    } }, 'Clear all history');
    const items = data.items || [];
    const out = [heading('History', items.length ? clear : null)];
    if (!items.length) {
        out.push(empty('Videos you watch on YouTube in this browser, and on your synced devices, show up here.'));
        return out;
    }
    const list = h('div', { class: 'list' });
    let lastDay = '';
    for (const r of items.slice(0, historyShown)) {
        const day = dayLabel(r.l);
        if (day !== lastDay) {
            list.append(h('div', { class: 'day', text: day }));
            lastDay = day;
        }
        const finished = r.n > 0 && r.p >= r.n - 10;
        list.append(videoRow({
            id: r.k, title: r.ti, p: r.p, n: r.n,
            meta: [r.cn, r.m ? 'music' : (finished ? 'watched' : r.p > 0 ? 'stopped at ' + formatTime(r.p) : ''), timeAgo(r.l)],
            removeLabel: 'Remove from history',
            onRemove: async () => {
                await ask({ type: 'removeHistory', videoId: r.k });
                render();
            }
        }));
    }
    out.push(list);
    if (items.length > historyShown) {
        out.push(h('div', { style: 'margin-top:20px' }, h('button', { class: 'btn', type: 'button', onclick: () => {
            historyShown += HISTORY_PAGE;
            render();
        } }, 'Show more')));
    }
    return out;
}

// ---- Lists (Watch later, Liked, playlists) ------------------------------------------------------

async function renderList(listId) {
    const data = await ask({ type: 'list', list: listId });
    if (!data.name) return [heading('Playlist'), empty('This playlist is not in your library any more.')];
    const items = data.items || [];
    const count = items.length === 1 ? '1 video' : items.length + ' videos';
    const out = [heading(data.name), h('p', { class: 'lead', text: count })];
    if (!items.length) {
        out.push(empty(listId === 'WATCH_LATER'
            ? 'Save videos to watch later from the StreamShield button in your toolbar, or on your phone.'
            : listId === 'LIKED' ? 'Videos you like show up here.' : 'This playlist is empty.'));
        return out;
    }
    out.push(h('div', { class: 'list' }, items.map((r) => videoRow({
        id: r.videoId, title: r.ti, n: r.n, meta: [r.cn],
        removeLabel: 'Remove from ' + data.name,
        onRemove: async () => {
            await ask({ type: 'removeFromList', list: listId, videoId: r.videoId });
            render();
        }
    }))));
    return out;
}

async function renderPlaylists() {
    const data = await ask({ type: 'playlists' });
    const items = data.items || [];
    const out = [heading('Playlists'), h('p', { class: 'lead', text: 'Playlists you made in StreamShield on your phone.' })];
    if (!items.length) {
        out.push(empty('No playlists yet. Playlists you make in StreamShield show up here once your devices sync.'));
        return out;
    }
    out.push(h('div', { class: 'grid' }, items.map((p) => h('a', { class: 'vcard pcard', href: '#playlist/' + encodeURIComponent(p.id) },
        h('div', { class: 'frame' },
            p.first ? h('img', { src: thumb(p.first), alt: '', loading: 'lazy' }) : null,
            h('div', { class: 'count' }, icon('playlist', 20), String(p.count))),
        h('div', { class: 'vtitle', text: p.name }),
        h('div', { class: 'vmeta', text: (p.kind === 'MUSIC' ? 'Music · ' : '') + (p.count === 1 ? '1 video' : p.count + ' videos') })))));
    return out;
}

// ---- Subscriptions ----------------------------------------------------------------------------

async function renderSubscriptions() {
    const data = await ask({ type: 'subscriptions' });
    const items = data.items || [];
    const out = [heading('Subscriptions'), h('p', { class: 'lead', text: items.length === 1 ? '1 channel' : items.length + ' channels' })];
    if (!items.length) {
        out.push(empty('Channels you subscribe to on YouTube in this browser, or in StreamShield on your phone, show up here.'));
        return out;
    }
    out.push(h('div', { class: 'channels' }, items.map((s) => h('div', { class: 'channel' },
        h('a', { href: channelUrl(s.k), class: 'avatar', 'aria-hidden': 'true', text: (s.name || '?').trim().charAt(0).toUpperCase() }),
        h('a', { href: channelUrl(s.k), class: 'name', text: s.name || s.k }),
        h('button', { class: 'btn', type: 'button', onclick: async (e) => {
            e.currentTarget.disabled = true;
            await ask({ type: 'unsubscribe', channelId: s.k });
            render();
        } }, 'Unsubscribe')))));
    return out;
}

// ---- Sync -------------------------------------------------------------------------------------

const INVITE_SHOWN_MS = 2 * 60 * 1000;
const JOIN_WAIT_MS = 10 * 60 * 1000;

function message(el, text, tone) {
    el.className = 'msg' + (tone ? ' ' + tone : '');
    el.textContent = text || '';
}

async function renderSync() {
    const st = await ask({ type: 'syncState' });
    if (st.error) return [heading('Sync'), empty('The sync settings could not be read.')];
    return st.syncing ? syncingView(st) : notSyncingView(st);
}

/** The plain-language sync guide on GitHub (docs/SYNC.md), and its section about computers. */
const SYNC_GUIDE = 'https://github.com/somak135/StreamShieldv2/blob/main/docs/SYNC.md';
const GUIDE_ADD_COMPUTER = SYNC_GUIDE + '#add-your-computer';

/** Where the person finds their post box address (as in the app's Settings → Sync). */
const WHERE_IS_MY_POST_BOX = 'Your phone shows it in StreamShield under Settings → Sync → Post box (another browser that syncs shows it under Sync → Advanced).';

/** A "Learn more" link to a section of the sync guide, in a new tab. */
function guideLink(href) {
    return h('a', { class: 'guide-link', href, target: '_blank', rel: 'noopener', text: 'Learn more' });
}

/**
 * The post box address (changeable only while not syncing: the space and this browser's place
 * in it belong to the post box in use) and this browser's name. A build has none built in when
 * `st.defaultUrl` is empty; until the person saves one, `st.url` is empty too.
 */
function addressPart(st) {
    if (st.syncing) {
        return [
            h('p', { text: 'Where your devices leave their encrypted changes for each other. This browser syncs through:' }),
            h('div', { class: 'field' }, h('input', { type: 'url', value: st.url, readonly: true, spellcheck: 'false', 'aria-label': 'Post box address' })),
            h('p', { class: 'small', style: 'margin-top:10px', text: 'To use another post box, stop syncing on this browser first.' })
        ];
    }
    const urlInput = h('input', { type: 'url', value: st.url, spellcheck: 'false', placeholder: 'https://…', 'aria-label': 'Post box address' });
    const urlMsg = h('div', { class: 'msg' });
    return [
        h('p', {}, 'Where your devices leave their encrypted changes for each other. Every device in a sync must use the same one. ' +
            (st.defaultUrl ? 'The default is ' + st.defaultUrl + '. ' : WHERE_IS_MY_POST_BOX + ' '), guideLink(GUIDE_ADD_COMPUTER)),
        h('div', { class: 'field' }, urlInput,
            h('button', { class: 'btn', type: 'button', onclick: async () => {
                let url;
                try {
                    url = typedPostBoxUrl(urlInput.value) || st.defaultUrl;
                    if (!url) throw new Error('empty');
                } catch (e) {
                    message(urlMsg, 'That address does not look right. It looks like https://name.example.workers.dev', 'error');
                    return;
                }
                const check = await ask({ type: 'checkPostBox', url });
                if (check.error) {
                    message(urlMsg, 'No post box answered at that address: ' + check.error.toLowerCase() + '.', 'error');
                    return;
                }
                const r = await ask({ type: 'setPostBoxUrl', url });
                if (r.error) message(urlMsg, r.error + '.', 'error');
                else if (!st.url) render(); // the first address: Join and Start can go now
                else {
                    urlInput.value = r.url;
                    message(urlMsg, 'Saved.', 'ok');
                }
            } }, 'Save')),
        urlMsg
    ];
}

/** "Version 1.0.57 · commit 0123abc · sync format 1". */
function buildLine(st) {
    let version = '';
    try {
        version = api.runtime.getManifest().version;
    } catch (e) {}
    const commit = BUILD_COMMIT && BUILD_COMMIT !== 'unknown' ? BUILD_COMMIT.slice(0, 7) : 'unknown';
    return 'Version ' + (version || 'unknown') + ' · commit ' + commit + (st.syncFormat ? ' · sync format ' + st.syncFormat : '');
}

/**
 * This build, and "Copy diagnostics" for a bug report: the build, browser, system and how sync
 * stands (lib/diagnostics.js; never the post box address, secret or device names). Where the
 * clipboard refuses, the text is shown selected to copy by hand.
 */
function aboutPart(st) {
    const msg = h('div', { class: 'msg' });
    const manual = h('div');
    const copy = h('button', { class: 'btn', type: 'button', onclick: async () => {
        copy.disabled = true;
        manual.replaceChildren();
        message(msg, '');
        let version = '';
        try {
            version = api.runtime.getManifest().version;
        } catch (e) {}
        const [info, env] = await Promise.all([ask({ type: 'diagnostics' }), readEnvironment(api)]);
        const text = diagnosticsText({ version, commit: BUILD_COMMIT, browser: env.browser, os: env.os, info });
        copy.disabled = false;
        try {
            await navigator.clipboard.writeText(text);
            message(msg, 'Copied. Paste it into your message or bug report.', 'ok');
        } catch (e) {
            const area = h('textarea', { class: 'diagnostics', readonly: true, rows: text.split('\n').length, spellcheck: 'false', 'aria-label': 'Diagnostics' });
            area.value = text;
            manual.replaceChildren(area);
            area.focus();
            area.select();
            message(msg, 'Press Ctrl+C to copy.');
        }
    } }, 'Copy diagnostics');
    return [
        h('h3', { text: 'About this build', style: 'margin-top:6px' }),
        h('p', { class: 'build-line', text: buildLine(st) }),
        h('p', { text: 'Diagnostics for a bug report: this version, your browser and system, how sync stands and how many items the library holds. Never your post box address, sync code or device names.' }),
        h('div', { class: 'btns' }, copy),
        msg,
        manual
    ];
}

/**
 * Sync settings and this build. Without a post box address its part is left out: the page then
 * asks for the address at the top.
 */
function advancedPanel(st) {
    const nameInput = h('input', { type: 'text', value: st.deviceName, maxlength: 60, 'aria-label': 'This browser\'s name' });
    const nameMsg = h('div', { class: 'msg' });
    return h('details', { class: 'advanced' },
        h('summary', {}, 'Advanced'),
        h('div', { class: 'panel' },
            st.url ? [h('h3', { text: 'Post box address' }), ...addressPart(st)] : null,
            h('h3', { text: 'This browser\'s name', style: st.url ? 'margin-top:18px' : null }),
            h('p', { text: 'How your other devices list this browser.' }),
            h('div', { class: 'field' }, nameInput,
                h('button', { class: 'btn', type: 'button', onclick: async () => {
                    const r = await ask({ type: 'setDeviceName', name: nameInput.value });
                    message(nameMsg, r.error ? 'Please enter a name.' : 'Saved.', r.error ? 'error' : 'ok');
                } }, 'Save')),
            nameMsg,
            st.skipped ? h('p', { class: 'small', style: 'margin-top:14px', text: st.skipped + ' synced changes could not be read and were skipped.' }) : null,
            // A snapshot needs more than four parts (SPEC 4): changes still go as deltas.
            st.snapshotTooLargeAt ? h('p', { class: 'small', style: 'margin-top:14px', text: 'The library is too big for a snapshot (tried ' + timeAgo(st.snapshotTooLargeAt) + '). Changes still sync.' }) : null,
            aboutPart(st)));
}

function notSyncingView(st) {
    const joinBox = h('div');
    const startMsg = h('div', { class: 'msg' });
    const startBtn = h('button', { class: 'btn primary', type: 'button', onclick: async () => {
        startBtn.disabled = true;
        message(startMsg, 'Starting…');
        const r = await ask({ type: 'syncStart' });
        if (r.error) {
            message(startMsg, r.error + '.', 'error');
            startBtn.disabled = false;
            return;
        }
        render();
    } }, 'Start syncing');

    const joinBtn = h('button', { class: 'btn primary', type: 'button', onclick: () => showJoin(joinBox, st, joinBtn) }, icon('phone', 20), 'Join from another device');
    // No post box yet (no address built in, none entered): the address first, the rest waits.
    const noAddress = !st.url;
    if (noAddress) {
        startBtn.disabled = true;
        joinBtn.disabled = true;
    }

    return [
        heading('Sync'),
        h('p', { class: 'lead', text: 'Keep this browser in step with StreamShield on your phone: history and where you stopped, subscriptions, likes, Watch later and playlists. There is no account, and everything is encrypted before it leaves this browser.' }),
        h('div', { class: 'cards' },
            noAddress ? h('div', { class: 'panel wide' },
                h('h3', { text: 'First, your post box address' }),
                addressPart(st)) : null,
            h('div', { class: 'panel wide' },
                h('h3', { text: 'Already syncing on your phone or another browser?' }),
                h('p', { text: 'Show a code here: scan it with your phone, or copy it into the other browser. This browser then joins, and its own history is kept and shared too.' }),
                h('div', { class: 'btns' }, joinBtn),
                joinBox),
            h('div', { class: 'panel wide' },
                h('h3', { text: 'Is this your first device?' }),
                // Setting up a post box is done on the phone (StreamShield makes it in the
                // person's Cloudflare account); a browser starts only with an address it has.
                h('p', { text: noAddress
                    ? 'Set up sync on your phone first (StreamShield → Settings → Sync → This is my first device), then join from here. Already run a post box of your own? Enter its address above.'
                    : 'Start syncing here, then add your phone or another browser.' }),
                h('div', { class: 'btns' }, startBtn),
                startMsg)),
        advancedPanel(st)
    ];
}

/** A read-only code with a Copy button (only for codes without the secret in them). */
function copyField(text, label) {
    const input = h('input', { type: 'text', value: text, readonly: true, spellcheck: 'false', 'aria-label': label, onfocus: (e) => e.currentTarget.select() });
    const done = h('span', { class: 'msg ok small', style: 'margin:0' });
    return h('div', { class: 'field' }, input,
        h('button', { class: 'btn', type: 'button', onclick: async () => {
            try {
                await navigator.clipboard.writeText(text);
                done.textContent = 'Copied';
            } catch (e) {
                input.select();
                done.textContent = 'Press Ctrl+C to copy';
            }
        } }, 'Copy'),
        done);
}

/**
 * The check code of a join (SPEC 6), big: `lead` and the code read as one sentence ("Check that
 * the other browser shows 752 218").
 */
function checkCodeView(lead, code, hint) {
    return h('div', { class: 'check' },
        h('div', { class: 'check-lead' }, lead + ' ', h('span', { class: 'check-code', text: code })),
        hint ? h('p', { class: 'hint', text: hint }) : null);
}

/**
 * Shows the join code and waits for the answer at the rendezvous: a phone scans the code;
 * another browser that syncs gets it pasted under Sync → Add a device. The code holds no secret
 * (a rendezvous id and this browser's public key), so it may be copied. `note` is shown while
 * waiting (after a "No", a new code).
 */
async function showJoin(box, st, button, note = '') {
    button.hidden = true;
    const url = st.url;
    const keys = await newJoinKeys();
    const rid = randomId();
    const code = joinCode(url, rid, keys.publicRaw);
    const status = h('div', { class: 'msg', text: note || 'Waiting for your other device…' });
    let stopped = false;
    let timer = null;
    const stop = () => {
        stopped = true;
        if (timer) clearTimeout(timer);
    };
    leaving.push(stop);
    const cancel = h('button', { class: 'btn', type: 'button', onclick: () => {
        stop();
        box.replaceChildren();
        button.hidden = false;
    } }, 'Cancel');
    box.replaceChildren(h('div', { class: 'pairing', style: 'margin-top:18px' },
        qrSvg(encodeQr(code, 'M'), 4),
        h('div', {},
            h('ol', {},
                h('li', { text: 'Open StreamShield on your phone.' }),
                h('li', { text: 'Go to Settings → Sync → Add a device → Add a computer.' }),
                h('li', { text: 'Scan this code.' })),
            h('p', { class: 'hint', text: 'From another browser that syncs: copy this code and paste it there under Sync → Add a device.' }),
            copyField(code, 'Join code'),
            h('p', { class: 'hint small', style: 'margin-top:10px', text: 'The code works for 10 minutes and only once.' }),
            status,
            h('div', { class: 'btns', style: 'margin-top:12px' }, cancel))));

    const box_ = new PostBox(url);
    const started = Date.now();
    const poll = async () => {
        if (stopped) return;
        if (Date.now() - started > JOIN_WAIT_MS) {
            message(status, 'The code has expired.', 'error');
            cancel.textContent = 'Show a new code';
            return;
        }
        let answer = null;
        let delay = joinPollDelay();
        try {
            answer = await box_.getRendezvous(rid);
        } catch (e) {
            // Every 2 s for the whole wait (SPEC 6); 30 s after the post box's 429. A stalled
            // poll ends after the post box timeouts (postbox.js) and polling goes on.
            delay = joinPollDelay(e);
            if (!(e instanceof PostBoxError && e.code === 'rate_limited')) message(status, describeError(e) + '. Still trying…', 'error');
        }
        if (stopped) return;
        if (!answer) {
            timer = setTimeout(poll, delay);
            return;
        }
        let opened;
        try {
            opened = await openJoinAnswer(keys.privateKey, rid, answer);
        } catch (e) {
            message(status, 'The answer could not be read. Show a new code and scan it again.', 'error');
            cancel.textContent = 'Show a new code';
            return;
        }
        stop();
        confirmJoin(box, st, button, opened, url);
    };
    timer = setTimeout(poll, JOIN_POLL_MS);
}

/**
 * The other device answered the join code (SPEC 6): this browser joins only once the person
 * confirms that the other device shows the same check code. Someone else who saw the code and
 * answered first would show another one (or none). "No" forgets the answer, secret included,
 * and shows a new join code.
 */
function confirmJoin(box, st, button, opened, url) {
    const who = opened.from || 'your phone';
    const msg = h('div', { class: 'msg' });
    const yes = h('button', { class: 'btn primary', type: 'button', onclick: async () => {
        yes.disabled = true;
        no.disabled = true;
        message(msg, 'Joining…');
        const r = await ask({ type: 'syncJoin', s: toBase64Url(opened.secret), url: opened.url || url, from: opened.from });
        if (r.error) {
            message(msg, r.error + '.', 'error');
            yes.disabled = false;
            no.disabled = false;
            return;
        }
        opened = null;
        render();
    } }, 'Yes, join');
    const no = h('button', { class: 'btn', type: 'button', onclick: () => {
        opened = null;
        showJoin(box, st, button, 'Not joined. This is a new code: scan or paste it again.');
    } }, 'No');
    box.replaceChildren(h('div', { class: 'check', style: 'margin-top:18px' },
        h('h3', { class: 'check-lead', text: 'Does ' + who + ' show this code?' }),
        h('span', { class: 'check-code', text: opened.check }),
        // No number there means someone else answered first (the other device got 409).
        h('p', { class: 'hint', text: 'Join only if the numbers are the same. If they differ, or the other device shows no number, choose No for a new code.' }),
        h('div', { class: 'btns' }, yes, no),
        msg));
    // Leaving the page forgets the answer too.
    leaving.push(() => { opened = null; });
}

async function syncingView(st) {
    const line = statusLine(st);
    const statusEl = h('div', { class: 'status big-status ' + line.tone, id: 'sync-status', text: line.text });
    const pending = h('div', { class: 'muted small', id: 'sync-pending', text: st.pending ? (st.pending === 1 ? '1 change waiting to be sent' : st.pending + ' changes waiting to be sent') : '' });
    const nowBtn = h('button', { class: 'btn', type: 'button', onclick: async () => {
        nowBtn.disabled = true;
        statusEl.textContent = 'Syncing…';
        await ask({ type: 'syncNow' });
        render();
    } }, icon('sync', 20), 'Sync now');

    const inviteBox = h('div');
    const inviteBtn = h('button', { class: 'btn primary', type: 'button', onclick: () => showInvite(inviteBox, inviteBtn) }, icon('phone', 20), 'Show a code for a phone');

    // Another browser shows a join code (no secret in it); pasted here, the background answers
    // it at the post box, so the sync code never travels as text.
    const joinInput = h('input', { type: 'text', placeholder: 'ss-sync:1:join:…', spellcheck: 'false', 'aria-label': 'Code from the other browser' });
    const joinMsg = h('div', { class: 'msg' });
    const checkBox = h('div');
    const addBtn = h('button', { class: 'btn', type: 'button', onclick: async () => {
        const code = joinInput.value.trim();
        checkBox.replaceChildren();
        if (!code) {
            message(joinMsg, 'Paste the code the other browser shows.', 'error');
            return;
        }
        addBtn.disabled = true;
        message(joinMsg, 'Adding…');
        const r = await ask({ type: 'syncAnswerJoin', code });
        addBtn.disabled = false;
        if (r.error) {
            message(joinMsg, r.error + '.', 'error');
            return;
        }
        joinInput.value = '';
        message(joinMsg, '');
        // The other browser asks whether this browser shows the same code (SPEC 6).
        checkBox.replaceChildren(checkCodeView('Check that the other browser shows', r.check,
            'The other browser joins once you confirm there. If it shows another number, choose No there.'));
    } }, 'Add');

    const devicesBox = h('div', { class: 'devices' }, h('div', { class: 'muted', text: 'Loading…' }));
    ask({ type: 'syncDevices' }).then((r) => {
        if (r.error) {
            devicesBox.replaceChildren(h('div', { class: 'muted', text: 'Could not load the devices: ' + r.error.toLowerCase() + '.' }));
            return;
        }
        const list = (r.devices || []).sort((a, b) => (b.self - a.self) || (b.last - a.last));
        devicesBox.replaceChildren(...list.map((d) => h('div', { class: 'device' },
            icon(/phone|pixel|android|galaxy/i.test(d.name) ? 'phone' : 'device', 24),
            h('div', {},
                h('div', {}, h('span', { class: 'name', text: d.name || 'A device' }), d.self ? h('span', { class: 'tag', text: 'This browser' }) : null),
                h('div', { class: 'muted small', text: d.self ? 'Active now' : 'Last synced ' + timeAgo(d.last) })))));
    });

    const stopBtn = h('button', { class: 'btn danger', type: 'button', onclick: async () => {
        const ok = await confirmDialog('Stop syncing on this browser?',
            'This browser stops sharing changes. Its library stays here, and your other devices keep theirs.', 'Stop syncing');
        if (!ok) return;
        await ask({ type: 'syncStop' });
        render();
    } }, 'Stop syncing on this browser');

    return [
        heading('Sync'),
        h('div', { class: 'cards' },
            h('div', { class: 'panel wide' },
                statusEl,
                st.joinedFrom ? h('div', { class: 'muted small', style: 'margin-top:4px', text: 'Joined with ' + st.joinedFrom + '.' }) : null,
                pending,
                st.newer ? h('p', { style: 'margin-top:10px', text: 'A newer version of StreamShield is syncing; update this extension to keep up.' }) : null,
                h('div', { class: 'btns', style: 'margin-top:14px' }, nowBtn)),
            h('div', { class: 'panel wide' },
                h('h3', { text: 'Add a device' }),
                h('p', { text: 'A phone: show a code here and scan it with StreamShield on the phone. Keep the code private: whoever has it can read your synced library.' }),
                h('div', { class: 'btns' }, inviteBtn),
                inviteBox,
                h('p', { style: 'margin-top:18px', text: 'Another browser: there, open Sync and choose "Join from another device", copy the code it shows and paste it here.' }),
                h('div', { class: 'field' }, joinInput, addBtn),
                joinMsg,
                checkBox),
            h('div', { class: 'panel wide' },
                h('h3', { text: 'Devices' }),
                devicesBox),
            h('div', { class: 'panel wide' },
                h('h3', { text: 'Stop syncing' }),
                h('p', { text: 'Nothing is deleted: this browser keeps its library and simply stops sharing it.' }),
                h('div', { class: 'btns' }, stopBtn))),
        advancedPanel(st)
    ];
}

/**
 * The invite (a QR code holding the sync code, for a phone to scan), hidden after 2 minutes or
 * when the page changes. It is never offered as text: copied, it would outlive the 2 minutes in
 * the clipboard and its history. Another browser joins with its own join code instead.
 */
async function showInvite(box, button) {
    const r = await ask({ type: 'syncInvite' });
    if (!r.code) return;
    button.hidden = true;
    const countdown = h('span', { class: 'muted small' });
    let timer = null;
    const hide = () => {
        if (timer) clearInterval(timer);
        box.replaceChildren();
        button.hidden = false;
    };
    leaving.push(hide);
    const until = Date.now() + INVITE_SHOWN_MS;
    const tick = () => {
        const left = Math.max(0, Math.ceil((until - Date.now()) / 1000));
        countdown.textContent = 'Hidden in ' + formatTime(left);
        if (left <= 0) hide();
    };
    box.replaceChildren(h('div', { class: 'pairing', style: 'margin-top:18px' },
        qrSvg(encodeQr(r.code, 'M'), 4),
        h('div', {},
            h('ol', {},
                h('li', { text: 'On the new phone, open StreamShield and choose to join a sync from Settings → Sync.' }),
                h('li', { text: 'Scan this code.' })),
            h('div', { class: 'btns' },
                h('button', { class: 'btn', type: 'button', onclick: hide }, 'Hide')),
            h('div', { style: 'margin-top:10px' }, countdown))));
    tick();
    timer = setInterval(tick, 1000);
}

// ---- Live updates -------------------------------------------------------------------------------

async function renderSideStatus() {
    const st = await ask({ type: 'syncState' });
    const line = statusLine(st);
    const el = document.getElementById('side-status');
    el.className = 'status small ' + line.tone;
    el.textContent = line.text;
    const big = document.getElementById('sync-status');
    if (big && st.syncing) {
        big.className = 'status big-status ' + line.tone;
        big.textContent = line.text;
        const pending = document.getElementById('sync-pending');
        if (pending) pending.textContent = st.pending ? (st.pending === 1 ? '1 change waiting to be sent' : st.pending + ' changes waiting to be sent') : '';
    }
}

// What each section shows, by record type: other changes leave it as it is.
const SHOWS = {
    home: ['watch', 'sub', 'clear', 'continue'],
    history: ['watch', 'clear'],
    'watch-later': ['pli', 'pl'],
    liked: ['pli', 'pl'],
    playlist: ['pli', 'pl'],
    playlists: ['pli', 'pl'],
    subscriptions: ['sub']
};
// While a video plays, its progress changes the library every 15 s: Home and History follow it
// at most once a minute.
const PROGRESS_RENDER_EVERY_MS = 60 * 1000;
let changeTimer = null;
let changedTypes = new Set();
let renderWhenShown = false;

/** The library changed: the section shown is drawn again, but never while this tab is hidden. */
function onLibraryChanged(types) {
    const shows = SHOWS[route().name];
    if (!shows) return;
    const list = Array.isArray(types) && types.length ? types : shows;
    const relevant = list.filter((t) => shows.includes(t));
    if (!relevant.length) return;
    relevant.forEach((t) => changedTypes.add(t));
    if (document.hidden) {
        renderWhenShown = true;
        return;
    }
    const onlyProgress = [...changedTypes].every((t) => t === 'watch');
    const wait = onlyProgress ? Math.max(400, lastRenderAt + PROGRESS_RENDER_EVERY_MS - Date.now()) : 400;
    clearTimeout(changeTimer);
    changeTimer = setTimeout(() => {
        changeTimer = null;
        if (document.hidden) {
            renderWhenShown = true;
            return;
        }
        changedTypes = new Set();
        render();
    }, wait);
}

document.addEventListener('visibilitychange', () => {
    if (document.hidden || !renderWhenShown) return;
    renderWhenShown = false;
    clearTimeout(changeTimer);
    changeTimer = null;
    changedTypes = new Set();
    render();
});

api.runtime.onMessage.addListener((msg) => {
    if (!msg || typeof msg !== 'object') return;
    if (msg.type === 'status' && !document.hidden) renderSideStatus();
    if (msg.type === 'changed') onLibraryChanged(msg.types);
});

render();
renderSideStatus();
setInterval(() => {
    if (document.hidden) return;
    renderSideStatus();
    refreshContinueCard();
}, 30000);
document.addEventListener('visibilitychange', () => {
    if (document.hidden) return;
    renderSideStatus();
    refreshContinueCard();
});

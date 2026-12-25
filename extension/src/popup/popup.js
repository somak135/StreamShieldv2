// The toolbar popup: the video to continue from another device (if any), the YouTube video in
// the current tab with Watch later and Like, the sync status, and the way to the library.

import { offerDetail, offerTitle, offerUrl } from '../lib/continue.js';
import { api, ask, formatTime, h, icon, plainClick, statusLine, thumb, watchUrl } from '../ui/ui.js';

const main = document.getElementById('video');

function watchId(url) {
    try {
        const u = new URL(url);
        if (u.hostname !== 'www.youtube.com' || u.pathname !== '/watch') return '';
        return u.searchParams.get('v') || '';
    } catch (e) {
        return '';
    }
}

async function currentVideo() {
    let tab;
    try {
        [tab] = await api.tabs.query({ active: true, currentWindow: true });
    } catch (e) {
        return null;
    }
    const id = tab && tab.url ? watchId(tab.url) : '';
    if (!id) return null;
    let meta = null;
    try {
        meta = await api.tabs.sendMessage(tab.id, { type: 'getVideo' });
    } catch (e) {
        meta = null;
    }
    if (!meta || meta.videoId !== id) {
        meta = { videoId: id, title: (tab.title || '').replace(/\s*-\s*YouTube$/, ''), channelName: '', channelId: '', duration: 0, music: false };
    }
    return meta;
}

function toggle(label, iconOff, iconOn, pressed, onclick) {
    const b = h('button', { class: 'btn', type: 'button', 'aria-pressed': String(pressed), onclick },
        icon(pressed ? iconOn : iconOff, 20), label);
    return b;
}

async function render() {
    const video = await currentVideo();
    const state = video ? await ask({ type: 'videoState', videoId: video.videoId }) : null;
    // The offer line above it is in place first: this card and its buttons never move down once
    // drawn (a click meant for Watch later would open the other device's video).
    await firstOffer;
    main.replaceChildren();
    if (!video) {
        main.append(h('div', { class: 'empty' }, 'Open a video on YouTube to save it to Watch later or Liked videos.'));
        return;
    }
    const w = state && state.watch;
    const frame = h('div', { class: 'frame' }, h('img', { src: thumb(video.videoId), alt: '' }));
    if (w && w.n > 0 && w.p > 0) {
        frame.append(h('div', { class: 'progress' }, h('span', { style: 'width:' + Math.min(100, (w.p / w.n) * 100).toFixed(1) + '%' })));
    }
    const meta = [video.channelName || (w && w.cn) || ''];
    if (w && w.p > 0 && !w.m) meta.push('stopped at ' + formatTime(w.p));
    main.append(
        h('a', { class: 'card', href: watchUrl(video.videoId), target: '_blank' },
            frame,
            h('div', { class: 'title', text: video.title || (w && w.ti) || 'YouTube video' }),
            h('div', { class: 'meta muted small', text: meta.filter(Boolean).join(' · ') })),
        h('div', { class: 'actions' },
            toggle('Watch later', 'later', 'laterFilled', !!(state && state.watchLater), async () => {
                await ask({ type: 'toggleList', list: 'WATCH_LATER', video });
                render();
            }),
            toggle(state && state.like === 'like' ? 'Liked' : 'Like', 'like', 'likeFilled', !!(state && state.like === 'like'), async () => {
                await ask({ type: 'pressLike', kind: 'like', video });
                render();
            }))
    );
}

const offerSlot = document.getElementById('continue');
let offerToken = 0;
let offerTimer = null;
/**
 * The person moved the pointer over the popup, scrolled or pressed a key: from then on a change
 * that arrives later (an offer a sync brought, one that went) leaves the line as it is, so
 * nothing moves under what they are about to press. The next open shows it.
 */
let touched = false;
for (const type of ['pointermove', 'pointerdown', 'wheel', 'keydown']) {
    document.addEventListener(type, () => { touched = true; }, { capture: true, passive: true, once: true });
}

/**
 * "Continue from another device" (lib/continue.js): one line at the top while there is an
 * offer; it opens the video at that place in a new tab. `sync`: ask the background to sync
 * first when it has not in the last 2 minutes (what that brings arrives as 'changed').
 * `late`: a change after the popup was drawn (see [touched]).
 */
async function renderOffer({ sync = false, late = false } = {}) {
    if (late && touched) return;
    const token = ++offerToken;
    const r = await ask({ type: 'continueOffer', sync });
    if (token !== offerToken) return;   // a later answer draws it
    if (late && touched) return;
    const offer = r && !r.error ? r.offer : null;
    if (!offer) {
        offerSlot.hidden = true;
        offerSlot.replaceChildren();
        return;
    }
    const dismiss = h('button', { class: 'btn icon-only', type: 'button', title: 'Dismiss', 'aria-label': 'Dismiss', onclick: async () => {
        dismiss.disabled = true;
        await ask({ type: 'dismissContinue', videoId: offer.videoId, watchedAt: offer.watchedAt });
        renderOffer();
    } }, icon('close', 20));
    // Opening it counts as dismissing it (as in the app): the line does not stay for the rest
    // of the hour when the new tab never plays. A plain click opens the tab once the dismissal
    // is answered, then closes the popup (the popup closes as the tab takes the focus, and a
    // message sent as a page goes can be lost). Ctrl/middle clicks open a tab behind it and
    // leave the popup open: the link's own way.
    const url = offerUrl(offer);
    const opened = () => ask({ type: 'dismissContinue', videoId: offer.videoId, watchedAt: offer.watchedAt });
    const openedBehind = () => opened().then(() => renderOffer());   // the person's own act: the line goes
    const onclick = async (e) => {
        if (!plainClick(e)) {
            openedBehind();
            return;
        }
        e.preventDefault();
        await opened();
        try {
            await api.tabs.create({ url });
        } catch (err) {
            window.open(url, '_blank');
        }
        window.close();
    };
    offerSlot.replaceChildren(h('div', { class: 'offer' },
        h('a', { class: 'offer-link', href: url, target: '_blank', onclick,
            onauxclick: (e) => { if (e.button === 1) openedBehind(); } },
            h('div', { class: 'offer-frame' }, h('img', { src: thumb(offer.videoId), alt: '' })),
            h('div', { class: 'offer-text' },
                h('div', { class: 'offer-title', text: offerTitle(offer), title: offer.title || '' }),
                h('div', { class: 'muted small offer-detail', text: offerDetail(offer, Date.now()) }))),
        dismiss));
    offerSlot.hidden = false;
}

async function renderStatus() {
    const st = await ask({ type: 'syncState' });
    const line = statusLine(st);
    const el = document.getElementById('status');
    el.className = 'status small ' + line.tone;
    el.textContent = line.text;
}

document.getElementById('open').addEventListener('click', async () => {
    try {
        await api.runtime.openOptionsPage();
    } catch (e) {
        await api.tabs.create({ url: api.runtime.getURL('library/library.html') });
    }
    window.close();
});

api.runtime.onMessage.addListener((msg) => {
    if (msg && msg.type === 'status') renderStatus();
    if (msg && msg.type === 'changed' && Array.isArray(msg.types) &&
        msg.types.some((t) => t === 'watch' || t === 'clear' || t === 'continue')) {
        clearTimeout(offerTimer);
        offerTimer = setTimeout(() => renderOffer({ late: true }), 300);
    }
});

/** The first answer about an offer: the video card waits for it ([render]). */
const firstOffer = renderOffer({ sync: true });
render();
renderStatus();

// StreamShield Sync: the background (Chrome: service worker; Firefox: event page).
//
// It owns the library store and the sync engine. Content scripts and the extension's own pages
// talk to it with runtime messages. It syncs on an alarm every 15 minutes, when a YouTube page
// or the library opens (at most every 2 minutes), and about 30 s after a local change.

import { DEFAULT_SYNC_URL, NOTICE_URL } from './config.js';
import { fromBase64Url, randomId } from './lib/b64.js';
import { dismissKey, dismissedAt, watchIdOf } from './lib/continue.js';
import { parseCode } from './lib/crypto.js';
import { SyncEngine, deviceNameFrom } from './lib/engine.js';
import { feedsStale, homeFeed, refreshFeeds } from './lib/feeds.js';
import { LIKED, Library, WATCH_LATER } from './lib/library.js';
import { Notices } from './lib/notices.js';
import { PostBox, PostBoxError, describeError, normalizeUrl } from './lib/postbox.js';
import { ExtensionSettings, IdbStore } from './lib/store.js';

const api = globalThis.browser || globalThis.chrome;

// The sync secret is kept in storage.local. Content scripts never need storage, so only the
// extension's own pages and this background may read it, not code in a YouTube tab (Chrome 102+;
// Firefox has no such setting for storage.local).
try {
    if (typeof api.storage.local.setAccessLevel === 'function') {
        const p = api.storage.local.setAccessLevel({ accessLevel: 'TRUSTED_CONTEXTS' });
        if (p && p.catch) p.catch(() => {});
    }
} catch (e) {}

const settings = new ExtensionSettings(api.storage.local);
const store = new IdbStore();
// The owner's warnings about YouTube breakages (notice.json), for the library page. Read from
// GitHub like a web page reads it (CORS), so no host permission is needed.
const notices = new Notices({ settings, url: NOTICE_URL });
const OPEN_SYNC_EVERY_MS = 2 * 60 * 1000;
/** A join code someone (or this browser) already answered (SPEC 6). The page adds no full stop. */
const CODE_ALREADY_USED = 'This code was already used. Make a new one on the other browser';
const PUSH_DELAY_MIN = 0.5;

let ready = null;

/** The device identity, the library and the engine (made once per background start). */
function init() {
    if (!ready) {
        ready = (async () => {
            let { device } = await settings.get('device');
            if (!device || !device.id) {
                const brands = (navigator.userAgentData && navigator.userAgentData.brands) || [];
                device = { id: randomId(), name: deviceNameFrom(navigator.userAgent, brands) };
                await settings.set({ device });
            }
            const library = new Library({ store, deviceId: device.id, onLocalChange: onLocalChange });
            const engine = new SyncEngine({
                store, settings, device, defaultUrl: DEFAULT_SYNC_URL,
                onApplied: (types) => announceChange([...types]),
                onStatus: () => toPages({ type: 'status' })
            });
            return { device, library, engine };
        })();
    }
    return ready;
}

// ---- Telling pages and tabs ---------------------------------------------------------------------

function toPages(msg) {
    try {
        const p = api.runtime.sendMessage(msg);
        if (p && p.catch) p.catch(() => {});
    } catch (e) {}
}

let announceTimer = null;
let announceTypes = new Set();

/** The library changed: the extension's pages re-read it, YouTube tabs re-check their buttons. */
function announceChange(types) {
    // At once, not with the message: a read after this must not get the kept watchings.
    if (types.some((t) => t === 'watch' || t === 'clear')) forgetContinueInput();
    types.forEach((t) => announceTypes.add(t));
    if (announceTimer) return;
    announceTimer = setTimeout(async () => {
        const list = [...announceTypes];
        announceTypes = new Set();
        announceTimer = null;
        toPages({ type: 'changed', types: list });
        if (!list.some((t) => t === 'sub' || t === 'pli' || t === 'fb')) return;
        try {
            const tabs = await api.tabs.query({ url: 'https://www.youtube.com/*' });
            for (const tab of tabs) {
                const p = api.tabs.sendMessage(tab.id, { type: 'changed' });
                if (p && p.catch) p.catch(() => {});
            }
        } catch (e) {}
    }, 300);
}

function onLocalChange(type) {
    announceChange([type]);
    schedulePush();
}

// ---- When to sync -----------------------------------------------------------------------------

async function ensureAlarms() {
    const a = await api.alarms.get('sync');
    if (!a) api.alarms.create('sync', { periodInMinutes: 15, delayInMinutes: 1 });
}

async function schedulePush() {
    const { engine } = await init();
    if (!(await engine.getSync())) return;
    const pending = await api.alarms.get('push');
    if (!pending) api.alarms.create('push', { delayInMinutes: PUSH_DELAY_MIN });
}

async function runSync() {
    const { engine } = await init();
    if (!(await engine.getSync())) return { ok: false, error: 'not syncing' };
    return engine.syncNow();
}

/** A YouTube page or the library opened: sync unless that happened in the last 2 minutes. */
async function syncIfStale() {
    const { engine } = await init();
    if (!(await engine.getSync())) return;
    const st = await engine.getStatus();
    const last = Math.max(st.lastOk || 0, st.lastErrorAt || 0);
    if (Date.now() - last >= OPEN_SYNC_EVERY_MS) runSync();
}

api.runtime.onInstalled.addListener((details) => {
    ensureAlarms();
    init().then(async ({ engine }) => {
        // Updated: batches from a newer version that were skipped may be readable now.
        if (details && details.reason === 'update' && await engine.afterUpdate()) runSync();
    }).catch(() => {});
});
api.runtime.onStartup.addListener(() => {
    ensureAlarms();
    syncIfStale();
});
api.alarms.onAlarm.addListener((alarm) => {
    if (alarm.name === 'sync' || alarm.name === 'push') runSync();
});
ensureAlarms();

// ---- Messages ---------------------------------------------------------------------------------

/** What a YouTube tab's content script may ask. Everything else needs an extension page. */
const FROM_TABS = new Set(['pageOpened', 'progress', 'resumeFor', 'subState', 'likeState', 'toggleSub', 'pressLike']);

function fromExtensionPage(sender) {
    const base = api.runtime.getURL('');
    return !!sender && typeof sender.url === 'string' && sender.url.startsWith(base) && sender.id === api.runtime.id;
}

function isList(id) {
    return id === WATCH_LATER || id === LIKED || /^[A-Za-z0-9_-]{6,64}$/.test(String(id || ''));
}

async function home(library, engine, { refresh = false, force = false } = {}) {
    const subs = await library.subscriptions();
    if (refresh) await refreshFeeds(store, subs.map((s) => s.k), { force });
    const stale = await feedsStale(store, subs);
    // The history is read once, for both Continue watching and the offer above it.
    const gen = continueInputGen;
    const history = await library.history();
    const input = await library.continueInput(history);
    if (gen === continueInputGen) continueInput = input;
    return {
        continueOffer: await continueOfferNow(library, engine, input),
        continueWatching: await library.continueWatching(12, history),
        uploads: await homeFeed(store, subs, 60),
        subscriptions: subs.length,
        stale
    };
}

// ---- Continue from another device ---------------------------------------------------------------

/** The offer last dismissed or opened on this browser, `"<videoId>@<l>"` (lib/continue.js). Not synced. */
const CONTINUE_DISMISSED = 'continueDismissed';

/**
 * What the offer is decided from ([Library.continueInput]: the 5 newest watchings and the newest
 * one of this browser), kept so that opening the popup does not read the whole history each
 * time. Dropped when watch records may have changed (announceChange of 'watch' or 'clear';
 * starting, joining or stopping sync, which re-make or keep records without announcing) and
 * with the background itself; then read again on the next ask. No timer.
 */
let continueInput = null;
/** Counts the drops: a read that was under way during one is not kept. */
let continueInputGen = 0;

function forgetContinueInput() {
    continueInput = null;
    continueInputGen++;
}

/**
 * Starting or joining re-makes every record with this device as `d` (markForJoining) without
 * announcing it: what was kept goes before and after.
 */
async function forgettingContinue(fn) {
    forgetContinueInput();
    try {
        return await fn();
    } finally {
        forgetContinueInput();
    }
}

async function continueInputNow(library) {
    if (continueInput) return continueInput;
    const gen = continueInputGen;
    const input = await library.continueInput();
    if (gen === continueInputGen) continueInput = input;
    return input;
}

/**
 * The videos playing on this browser now: YouTube tabs making sound. Without the "tabs"
 * permission a tab's address shows only for YouTube (the host permission), which is all it needs.
 */
async function playingHere() {
    try {
        return (await api.tabs.query({ audible: true })).map((t) => watchIdOf(t.url)).filter(Boolean);
    } catch (e) {
        return [];
    }
}

/**
 * What the library's Home and the popup offer to continue, or null; nothing while this browser
 * is not syncing (as the app: the records left after "Stop syncing" have no device names, and
 * the other devices no longer send). `input`: [Library.continueInput] when already read.
 */
async function continueOfferNow(library, engine, input = null) {
    const [saved, sync] = await Promise.all([settings.get(CONTINUE_DISMISSED), engine.getSync()]);
    if (!sync) return null;
    const [read, playing] = await Promise.all([input || continueInputNow(library), playingHere()]);
    return library.continueOffer({
        input: read,
        dismissed: (saved && saved[CONTINUE_DISMISSED]) || '',
        playingVideoIds: playing,
        deviceNames: sync.names || {}
    });
}

async function handle(msg, sender) {
    if (!msg || typeof msg.type !== 'string') return { error: 'bad message' };
    if (!FROM_TABS.has(msg.type) && !fromExtensionPage(sender)) return { error: 'not allowed' };
    const { library, engine, device } = await init();
    switch (msg.type) {
        // From YouTube tabs.
        case 'pageOpened':
            syncIfStale();
            return { ok: true };
        case 'progress':
            await library.recordProgress(msg);
            return { ok: true };
        case 'resumeFor':
            return { at: await library.resumeFor(String(msg.videoId || '')) };
        case 'subState':
            return { subscribed: await library.isSubscribed(String(msg.channelId || '')) };
        case 'likeState':
            return { like: await library.likeState(String(msg.videoId || '')) };
        case 'toggleSub':
            return { subscribed: await library.toggleSubscribed(msg.channel || {}) };
        case 'pressLike':
            return { like: await library.pressLike(msg.video || {}, msg.kind) };

        // From the popup and the library page.
        case 'videoState':
            return library.videoState(String(msg.videoId || ''));
        case 'toggleList':
            if (!isList(msg.list)) return { error: 'bad list' };
            return { inList: await library.toggleInList(msg.list, msg.video || {}) };
        case 'removeFromList':
            if (!isList(msg.list)) return { error: 'bad list' };
            await library.setInList(msg.list, { videoId: msg.videoId }, false);
            return { ok: true };
        case 'home':
            syncIfStale();
            return home(library, engine, { refresh: !!msg.refresh, force: !!msg.force });
        case 'continueOffer':
            // The popup: sync first when that has not happened in the last 2 minutes (the pages
            // hear of what it brings through 'changed').
            if (msg.sync) syncIfStale();
            return { offer: await continueOfferNow(library, engine) };
        case 'dismissContinue': {
            const key = dismissKey({ videoId: String(msg.videoId || ''), watchedAt: Number(msg.watchedAt) });
            if (!dismissedAt(key)) return { error: 'bad offer' };
            await settings.set({ [CONTINUE_DISMISSED]: key });
            announceChange(['continue']);
            return { ok: true };
        }
        case 'history':
            return { items: await library.history() };
        case 'removeHistory':
            await library.removeFromHistory(String(msg.videoId || ''));
            return { ok: true };
        case 'clearHistory':
            await library.clearHistory();
            return { ok: true };
        case 'list':
            return { name: await library.playlistName(msg.list), items: await library.listItems(msg.list) };
        case 'playlists':
            return { items: await library.playlists() };
        case 'subscriptions':
            return { items: await library.subscriptions() };
        case 'unsubscribe':
            await library.setSubscribed({ id: String(msg.channelId || '') }, false);
            return { ok: true };

        // Sync.
        case 'syncState':
            return engine.state();
        case 'syncStart':
            if (await engine.getSync()) return { error: 'This browser is already syncing' };
            return forgettingContinue(() => guarded(() => engine.start(msg.url || undefined)));
        case 'syncJoin': {
            if (await engine.getSync()) return { error: 'This browser is already syncing' };
            // The page met the other device at the rendezvous, opened its answer and the person
            // confirmed that both devices show the same check code (SPEC 6).
            const secret = fromBase64Url(String(msg.s || ''));
            if (secret.length !== 32) return { error: 'That code could not be read' };
            return forgettingContinue(() => guarded(() => engine.join(secret, msg.url, msg.from || '')));
        }
        case 'syncAnswerJoin': {
            // Another browser shows a join code; the person pasted it here. The secret goes to
            // the rendezvous sealed for that browser and never reaches this page.
            if (!(await engine.getSync())) return { error: 'This browser is not syncing' };
            const code = parseCode(msg.code);
            if (!code || code.kind !== 'join') return { error: 'That is not a code from StreamShield\'s "Join from another device"' };
            return guarded(async () => {
                let answered;
                try {
                    answered = await engine.answerJoinCode(code);
                } catch (e) {
                    // A rendezvous answered before: the code was used, by this browser or by
                    // someone else who saw it (SPEC 6).
                    if (e instanceof PostBoxError && e.code === 'exists') return { error: CODE_ALREADY_USED, code: 'exists' };
                    throw e;
                }
                if (!answered) return { error: 'This browser is not syncing' };
                // The other browser shows the same code before it joins.
                return { ok: true, check: answered.check };
            });
        }
        case 'syncNow':
            return engine.syncNow();
        case 'syncInvite':
            return { code: await engine.invite() };
        case 'syncDevices':
            return guarded(async () => ({ devices: await engine.devices() }));
        case 'syncStop':
            await engine.stop();
            forgetContinueInput();
            await api.alarms.clear('push');
            return { ok: true };
        case 'setPostBoxUrl':
            return guarded(async () => ({ url: await engine.setPostBoxUrl(msg.url || '') }));
        case 'checkPostBox':
            return guarded(async () => ({ health: await new PostBox(await engine.requirePostBoxUrl(msg.url || '')).health() }));
        case 'setDeviceName': {
            const name = String(msg.name || '').trim().slice(0, 60);
            if (!name) return { error: 'empty name' };
            device.name = name;
            await settings.set({ device });
            return { name };
        }
        case 'defaults':
            return { defaultUrl: DEFAULT_SYNC_URL ? normalizeUrl(DEFAULT_SYNC_URL) : '' };
        case 'diagnostics': {
            // "Copy diagnostics" (Sync → Advanced): whether there is a post box address, not the
            // address; no secret, device id or device names.
            const st = await engine.state();
            return {
                syncing: st.syncing, running: st.running, postBox: !!st.url, syncFormat: st.syncFormat,
                lastOk: st.lastOk, lastError: st.lastError, lastErrorAt: st.lastErrorAt, pending: st.pending,
                newer: st.newer, skipped: st.skipped, snapshotTooLargeAt: st.snapshotTooLargeAt,
                counts: await library.counts()
            };
        }

        // Release notices (the library page's banner).
        case 'notice':
            return { notice: await notices.current() };
        case 'dismissNotice':
            await notices.dismiss(String(msg.id || '').slice(0, 100));
            return { notice: await notices.current() };
        default:
            return { error: 'unknown message' };
    }
}

/** Runs a sync action; failures come back in plain words (and nothing is half-saved). */
async function guarded(fn) {
    try {
        const result = await fn();
        return result && typeof result === 'object' ? result : { ok: true };
    } catch (e) {
        // These say what to do in their own words (an unreachable post box names its address).
        if (e && (e.code === 'syncing' || e.code === 'no_post_box' || e.code === 'unreachable')) return { error: e.message, code: e.code };
        if (e instanceof PostBoxError) return { error: describeError(e), code: e.code };
        if (e && e.name === 'SealError') return { error: 'That code could not be read' };
        if (e instanceof TypeError || (e && /url|http/i.test(String(e.message)))) return { error: 'That post box address does not look right' };
        return { error: 'Something went wrong' };
    }
}

api.runtime.onMessage.addListener((msg, sender, sendResponse) => {
    handle(msg, sender).then(sendResponse, () => sendResponse({ error: 'Something went wrong' }));
    return true;
});

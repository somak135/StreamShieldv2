// The library as this browser changes and reads it: history and resume positions, subscriptions,
// likes and dislikes, Watch later, playlists. Every change becomes a record version made by this
// device (sync/SPEC.md sections 3 and 4) and is marked dirty for the next push.

import { continueOffer, newestLocalWatch, newestWatches } from './continue.js';
import { CLEARABLE, isLive, nextU, nextUAfterClear, recordId, tombstone } from './records.js';
import { nextDirtyMark } from './store.js';
import { resumeForRecord } from './resume.js';

export const WATCH_LATER = 'WATCH_LATER';
export const LIKED = 'LIKED';
const DISLIKED = 'DISLIKED';

function str(v, max = 300) {
    return typeof v === 'string' ? v.slice(0, max) : '';
}

export class Library {
    /**
     * @param store the record store ([MemoryStore] / [IdbStore])
     * @param deviceId this install's device id
     * @param onLocalChange called after every local change (schedules a push)
     */
    constructor({ store, deviceId, now = Date.now, onLocalChange = () => {} }) {
        this.store = store;
        this.deviceId = deviceId;
        this.now = now;
        this.onLocalChange = onLocalChange;
    }

    /**
     * Changes one record. `mutate(prev)` gets the current live record (or null) and returns the
     * new fields (an object), `null` to delete it (a tombstone) or `undefined` for no change.
     * Fields this version does not know are kept. Returns the new record (or the old one).
     * A change of a type that can be cleared is made newer than the type's `clear`, read in the
     * same step (see [nextUAfterClear]).
     */
    async change(t, k, mutate) {
        const id = recordId(t, k);
        const clearId = CLEARABLE.includes(t) ? recordId('clear', t) : null;
        const result = await this.store.modify(clearId ? [id, clearId] : [id], async (current) => {
            const entry = current.get(id);
            const prev = entry ? entry.rec : null;
            const live = isLive(prev) ? prev : null;
            const next = mutate(live);
            if (next === undefined) return { result: prev };
            const clear = clearId && current.get(clearId);
            const u = nextUAfterClear(prev, this.now(), clear ? clear.rec : null);
            let rec;
            if (next === null) {
                if (!live) return { result: prev };
                rec = tombstone({ t, k }, u, this.deviceId);
            } else {
                rec = { ...(live || {}), ...next, t, k, u, d: this.deviceId, x: false };
            }
            return { put: [{ id, t, k, rec, dirty: nextDirtyMark() }], result: rec };
        });
        this.onLocalChange(t);
        return result;
    }

    async get(t, k) {
        const e = await this.store.get(recordId(t, k));
        return e && isLive(e.rec) ? e.rec : null;
    }

    async live(t) {
        return (await this.store.listType(t)).map((e) => e.rec).filter(isLive);
    }

    // ---- History and resume ------------------------------------------------------------------

    /**
     * Where a video stands, written every 15 s while it plays and on pause / leaving. Counts a
     * play when `newSession` (the first write after it started) and adds `heard` seconds
     * actually played on this device.
     */
    async recordProgress(p) {
        const videoId = str(p.videoId, 64);
        if (!videoId) return null;
        const now = this.now();
        const me = this.deviceId;
        return this.change('watch', videoId, (prev) => {
            const old = prev || {};
            const duration = p.live ? 0 : Math.round(Number(p.duration) || 0);
            const n = duration > 0 ? duration : (Number(old.n) || 0);
            const position = Math.max(0, Math.floor(Number(p.position) || 0));
            const fraction = n > 0 ? Math.min(1, Math.max(0, position / n)) : 0;
            const plays = { ...(old.plays || {}) };
            if (p.newSession) plays[me] = (Number(plays[me]) || 0) + 1;
            const heard = { ...(old.heard || {}) };
            const add = Math.max(0, Math.round(Number(p.heard) || 0));
            if (add > 0 || !(me in heard)) heard[me] = (Number(heard[me]) || 0) + add;
            return {
                p: position,
                n,
                f: Math.max(fraction, Number(old.f) || 0),
                f0: Number(old.f0) || now,
                l: now,
                m: !!p.music || !!old.m,
                plays,
                heard,
                ti: str(p.title) || old.ti || '',
                ci: str(p.channelId, 64) || old.ci || '',
                cn: str(p.channelName, 200) || old.cn || ''
            };
        });
    }

    async removeFromHistory(videoId) {
        return this.change('watch', videoId, () => null);
    }

    /**
     * "All history cleared now": a `clear` record, and every watch so far becomes a tombstone.
     * The clear is made newer than every watch this browser knows (`u` = max(now, previous
     * clear + 1, newest watch + 1), as on Android), so it also clears watches from a device
     * whose clock is ahead. One step under the store's lock: no watch slips in between.
     */
    async clearHistory() {
        const id = recordId('clear', 'watch');
        const clear = await this.store.lock.run(async () => {
            const watches = await this.store.listType('watch');
            const prevEntry = (await this.store.getMany([id])).get(id);
            const prev = prevEntry ? prevEntry.rec : null;
            const newest = watches.reduce((m, e) => Math.max(m, Number(e.rec.u) || 0), 0);
            const u = Math.max(nextU(prev, this.now()), newest + 1);
            const rec = { ...(isLive(prev) ? prev : {}), t: 'clear', k: 'watch', u, d: this.deviceId, x: false };
            const put = [{ id, t: 'clear', k: 'watch', rec, dirty: nextDirtyMark() }];
            for (const e of watches) {
                if (isLive(e.rec) && e.rec.u < u) put.push({ ...e, rec: tombstone(e.rec, u, this.deviceId) });
            }
            await this.store.putMany(put);
            return rec;
        });
        this.onLocalChange('clear');
        this.onLocalChange('watch');
        return clear;
    }

    async watchRecord(videoId) {
        return this.get('watch', videoId);
    }

    /** Seconds to continue `videoId` from (the phone's rule), 0 for the start. */
    async resumeFor(videoId) {
        return resumeForRecord(await this.watchRecord(videoId));
    }

    /** Watched videos, last watched first. */
    async history() {
        return (await this.live('watch')).sort((a, b) => (b.l || 0) - (a.l || 0));
    }

    /**
     * Videos stopped part way that would continue (not music), last watched first. `history`:
     * [history] when already read.
     */
    async continueWatching(limit = 12, history = null) {
        return (history || await this.history()).filter((r) => resumeForRecord(r) > 0).slice(0, limit);
    }

    /**
     * What "Continue from another device" reads ([continueOffer]): the newest watchings
     * ([newestWatches], every device's, with their version header) and the newest `l` this
     * browser watched. Small, so the background can keep it. `history`: the live watch records
     * when already read (in any order).
     */
    async continueInput(history = null) {
        const records = history || await this.live('watch');
        return { records: newestWatches(records), localWatchedAt: newestLocalWatch(records, this.deviceId) };
    }

    /**
     * "Continue from another device" ([continueOffer]) now. `input`: from [continueInput], read
     * when not given.
     */
    async continueOffer({ input = null, dismissed = '', playingVideoIds = [], deviceNames = {} } = {}) {
        const { records, localWatchedAt } = input || await this.continueInput();
        return continueOffer({
            records, now: this.now(), deviceId: this.deviceId, localWatchedAt,
            dismissed, playingVideoIds, deviceNames
        });
    }

    // ---- Subscriptions -----------------------------------------------------------------------

    async isSubscribed(channelId) {
        return !!channelId && !!(await this.get('sub', channelId));
    }

    async setSubscribed(channel, on) {
        const id = str(channel && channel.id, 64);
        if (!/^UC[A-Za-z0-9_-]{22}$/.test(id)) return false;
        await this.change('sub', id, (prev) => {
            if (!on) return null;
            if (prev) return channel.name && channel.name !== prev.name ? { name: str(channel.name, 200) } : undefined;
            return { name: str(channel.name, 200), at: this.now() };
        });
        return on;
    }

    async toggleSubscribed(channel) {
        const on = !(await this.isSubscribed(channel && channel.id));
        return this.setSubscribed(channel, on);
    }

    async subscriptions() {
        return (await this.live('sub')).sort((a, b) =>
            String(a.name || '').localeCompare(String(b.name || ''), undefined, { sensitivity: 'base' }));
    }

    // ---- Likes, dislikes and lists -----------------------------------------------------------

    async inList(listId, videoId) {
        return !!(await this.get('pli', listId + '|' + videoId));
    }

    async isDisliked(videoId) {
        return !!(await this.get('fb', DISLIKED + ':' + videoId));
    }

    /** 'like', 'dislike' or ''. */
    async likeState(videoId) {
        if (await this.inList(LIKED, videoId)) return 'like';
        if (await this.isDisliked(videoId)) return 'dislike';
        return '';
    }

    async setDisliked(videoId, on) {
        return this.change('fb', DISLIKED + ':' + videoId, (prev) => {
            if (!on) return null;
            return prev ? undefined : { tt: 'video', at: this.now() };
        });
    }

    /** Adds or removes `video` (`{videoId, title, channelId, channelName, duration, music}`). */
    async setInList(listId, video, on) {
        const videoId = str(video && video.videoId, 64);
        if (!videoId || !listId) return false;
        let pos = 0;
        if (on) {
            const items = await this.listItems(listId);
            pos = items.reduce((m, r) => Math.max(m, Number(r.pos) || 0), 0) + 1;
        }
        await this.change('pli', listId + '|' + videoId, (prev) => {
            if (!on) return null;
            if (prev) return undefined;
            return {
                pos,
                at: this.now(),
                ti: str(video.title),
                ci: str(video.channelId, 64),
                cn: str(video.channelName, 200),
                n: Math.round(Number(video.duration) || 0),
                m: !!video.music
            };
        });
        return on;
    }

    async toggleInList(listId, video) {
        const on = !(await this.inList(listId, video.videoId));
        return this.setInList(listId, video, on);
    }

    /**
     * YouTube's Like or Dislike for `video`, as on the phone: toggles it; one excludes the
     * other. Returns the new state ('like', 'dislike' or '').
     */
    async pressLike(video, kind) {
        const id = video && video.videoId;
        if (!id || (kind !== 'like' && kind !== 'dislike')) return this.likeState(id);
        const liked = await this.inList(LIKED, id);
        const disliked = await this.isDisliked(id);
        if (kind === 'like') {
            if (disliked) await this.setDisliked(id, false);
            await this.setInList(LIKED, video, !liked);
            return liked ? '' : 'like';
        }
        if (liked) await this.setInList(LIKED, video, false);
        await this.setDisliked(id, !disliked);
        return disliked ? '' : 'dislike';
    }

    /** A list's videos in its order (`pos`, then older `at`). */
    async listItems(listId) {
        const prefix = listId + '|';
        return (await this.live('pli'))
            .filter((r) => r.k.startsWith(prefix))
            .map((r) => ({ ...r, videoId: r.k.slice(prefix.length) }))
            .sort((a, b) => (Number(a.pos) || 0) - (Number(b.pos) || 0) || (Number(a.at) || 0) - (Number(b.at) || 0));
    }

    /** The person's own playlists (not Watch later / Liked) with their size and first video. */
    async playlists() {
        const lists = (await this.live('pl')).filter((p) => p.k !== WATCH_LATER && p.k !== LIKED);
        const items = await this.live('pli');
        return lists
            .map((p) => {
                const own = items.filter((r) => r.k.startsWith(p.k + '|'))
                    .sort((a, b) => (Number(a.pos) || 0) - (Number(b.pos) || 0));
                return {
                    id: p.k, name: p.name || 'Playlist', kind: p.kind || 'VIDEO', at: p.at || 0,
                    count: own.length, first: own.length ? own[0].k.slice(p.k.length + 1) : ''
                };
            })
            .sort((a, b) => a.at - b.at);
    }

    /** Whether a playlist is shown (built-in, or a live `pl` record). */
    async playlistName(listId) {
        if (listId === WATCH_LATER) return 'Watch later';
        if (listId === LIKED) return 'Liked videos';
        const p = await this.get('pl', listId);
        return p ? (p.name || 'Playlist') : null;
    }

    /** What the popup shows for a video. */
    async videoState(videoId) {
        return {
            watchLater: await this.inList(WATCH_LATER, videoId),
            like: await this.likeState(videoId),
            watch: await this.watchRecord(videoId)
        };
    }

    /**
     * How many records of each type this browser holds, `{type: {live, removed}}`, for "Copy
     * diagnostics" (counts only, nothing about what they are).
     */
    async counts() {
        const out = {};
        for (const e of await this.store.listAll()) {
            const c = out[e.t] || (out[e.t] = { live: 0, removed: 0 });
            if (isLive(e.rec)) c.live++;
            else c.removed++;
        }
        return out;
    }
}

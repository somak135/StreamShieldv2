// "Continue from another device": the rule (the same cases as the phone's ContinueRuleTest),
// its wording, and Library.continueOffer on the in-memory store.

import test from 'node:test';
import assert from 'node:assert/strict';

import {
    CLOCK_SKEW_MS, CONTINUE_CANDIDATES, CONTINUE_WINDOW_MS, UNKNOWN_DEVICE, continueAt, continueOffer, dismissKey, dismissedAt,
    newestLocalWatch, newestWatches, offerDetail, offerExpired, offerTitle, offerUrl, watchIdOf
} from '../src/lib/continue.js';
import { Library } from '../src/lib/library.js';
import { recordId } from '../src/lib/records.js';
import { MemoryStore } from '../src/lib/store.js';
import { plainClick } from '../src/ui/ui.js';

const NOW = 1_766_000_000_000;
const MIN = 60 * 1000;
const ME = 'thisBrowser';
const PHONE = 'phoneDevice';
const NAMES = { [PHONE]: 'Pixel 9 Pro' };

/** A watch record won by `d`, watched `ago` ms before NOW (half of a 20-minute video). */
function watch(k, { d = PHONE, ago = 5 * MIN, u, ...rest } = {}) {
    const l = NOW - ago;
    return { t: 'watch', k, u: u === undefined ? l : u, d, x: false, p: 600, n: 1200, f: 0.5, m: false, l, ti: 'Title ' + k, cn: 'Channel', ...rest };
}

function offer(records, extra = {}) {
    return continueOffer({ records, now: NOW, deviceId: ME, deviceNames: NAMES, ...extra });
}

test('offers the video another device watched a moment ago, at its place', () => {
    assert.deepEqual(offer([watch('vidPHONE001')]), {
        videoId: 'vidPHONE001', title: 'Title vidPHONE001', channelName: 'Channel', positionSec: 600,
        durationSec: 1200, deviceName: 'Pixel 9 Pro', watchedAt: NOW - 5 * MIN
    });
    assert.equal(offer([]), null);
    assert.equal(offer(null), null);
});

test('the newest watching wins, by l (never by u)', () => {
    const older = watch('vidOLDER0001', { ago: 30 * MIN });
    const newer = watch('vidNEWER0001', { ago: 10 * MIN });
    assert.equal(offer([older, newer]).videoId, 'vidNEWER0001');
    assert.equal(offer([newer, older]).videoId, 'vidNEWER0001');
    // Joining re-versions every record (u = l, d = the joining device): an old watching with a
    // new version is not offered.
    assert.equal(offer([watch('vidJOINED001', { ago: 3 * 24 * 60 * MIN, u: NOW - MIN })]), null);
    // A re-send after a lost space keeps the old u: the watching's own time decides.
    assert.equal(offer([watch('vidRESENT001', { ago: 2 * MIN, u: NOW - 10 * 24 * 60 * MIN })]).videoId, 'vidRESENT001');
    // A newer version of an older watching does not beat a newer watching.
    assert.equal(offer([watch('vidA00000001', { ago: 40 * MIN, u: NOW }), watch('vidB00000001', { ago: 20 * MIN })]).videoId, 'vidB00000001');
});

test('window edges: exactly 60 minutes ago is offered, a millisecond more is not', () => {
    assert.equal(CONTINUE_WINDOW_MS, 60 * MIN);
    assert.equal(offer([watch('vidEDGE00001', { ago: 60 * MIN })]).videoId, 'vidEDGE00001');
    assert.equal(offer([watch('vidEDGE00001', { ago: 60 * MIN + 1 })]), null);
    assert.equal(offer([watch('vidEDGE00001', { ago: 0 })]).videoId, 'vidEDGE00001');
    assert.equal(offer([watch('vidNOTIME001', { l: 0 })]), null);
    assert.equal(offer([watch('vidNOTIME001', { l: undefined })]), null);
});

test('clock skew: another device 4 minutes ahead is offered, 6 minutes ahead is not', () => {
    assert.equal(CLOCK_SKEW_MS, 5 * MIN);
    assert.equal(offer([watch('vidAHEAD0001', { ago: -4 * MIN })]).videoId, 'vidAHEAD0001');
    assert.equal(offer([watch('vidAHEAD0001', { ago: -5 * MIN })]).videoId, 'vidAHEAD0001');
    assert.equal(offer([watch('vidAHEAD0001', { ago: -6 * MIN })]), null);
});

test('never this device\'s own watching, nor a tombstone', () => {
    assert.equal(offer([watch('vidOWN000001', { d: ME })]), null);
    assert.equal(offer([watch('vidGONE00001', { x: true })]), null);
    // A tombstone as the newest does not hide an older live watching of another video.
    const live = watch('vidLIVE00001', { ago: 20 * MIN });
    assert.equal(offer([{ t: 'watch', k: 'vidGONE00001', u: NOW, d: PHONE, x: true }, live]).videoId, 'vidLIVE00001');
    // Other record types are ignored.
    assert.equal(offer([{ ...watch('vidPLI000001'), t: 'pli' }]), null);
});

test('only what would continue: not music, live, barely started or nearly done (where it was left)', () => {
    assert.equal(offer([watch('vidMUSIC0001', { m: true })]), null);
    assert.equal(offer([watch('vidLIVE00001', { n: 0, f: 0 })]), null);           // live: no length
    assert.equal(offer([watch('vidSHORT0001', { p: 9, f: 0.01 })]), null);        // under 10 s in
    assert.equal(offer([watch('vidSHORT0001', { p: 10, f: 0.01 })]).positionSec, 10);
    assert.equal(offer([watch('vidDONE00001', { p: 1080, f: 0.2 })]), null);      // 90 % of the way (p / n)
    assert.equal(offer([watch('vidDONE00001', { p: 1079, f: 0.95 })]).positionSec, 1079); // f is not judged
    assert.equal(offer([watch('vidEND000001', { p: 50, n: 60, f: 0.5 })]), null);   // within 10 s of the end (under 90 %)
    assert.equal(offer([watch('vidEND000001', { p: 49, n: 60, f: 0.5 })]).positionSec, 49);
    // A finished newer watching leaves an older one that would continue.
    const finished = watch('vidDONE00001', { ago: 2 * MIN, p: 1195, f: 1 });
    assert.equal(offer([finished, watch('vidPART00001', { ago: 30 * MIN })]).videoId, 'vidPART00001');
});

test('watched to the end before and now stopped mid-way is offered (the phone\'s case)', () => {
    // Once watched to the end (f = 1), now left at 4:00 of 20:00 on the phone.
    assert.equal(offer([watch('vidAGAIN0001', { p: 240, n: 1200, f: 1 })]).positionSec, 240);
    // continueAt: the resume rule on p / n; 0 without a length, for music and for a tombstone.
    assert.equal(continueAt({ p: 240, n: 1200, f: 1, m: false }), 240);
    assert.equal(continueAt({ p: 1080, n: 1200, f: 0 }), 0);
    assert.equal(continueAt({ p: 240, n: 0, f: 0.1 }), 0);
    assert.equal(continueAt({ p: 240, n: 1200, f: 0.1, m: true }), 0);
    assert.equal(continueAt({ p: 240, n: 1200, x: true }), 0);
});

test('a Short is never offered, and an older video takes its place', () => {
    // A Short left at 0:20 of 0:50 would continue if it were a video.
    assert.equal(offer([watch('vidSHORTS001', { p: 20, n: 50, f: 0.4 })]).positionSec, 20);
    const short = watch('vidSHORTS001', { p: 20, n: 50, f: 0.4, short: true });
    assert.equal(offer([short]), null);
    assert.equal(offer([short, watch('vidOLDER0001', { ago: 30 * MIN })]).videoId, 'vidOLDER0001');
    // Any other value is "not known to be a Short" (SPEC 3).
    assert.equal(offer([watch('vidSHORTS001', { p: 20, n: 50, short: 'yes' })]).videoId, 'vidSHORTS001');
});

test('nothing once this device watched something at the same time or later', () => {
    const phone = watch('vidPHONE001', { ago: 10 * MIN });
    assert.equal(offer([phone], { localWatchedAt: NOW - 11 * MIN }).videoId, 'vidPHONE001');
    assert.equal(offer([phone], { localWatchedAt: NOW - 10 * MIN }), null);
    assert.equal(offer([phone], { localWatchedAt: NOW - 2 * MIN }), null);
    // The newest local watching: live records this device won, nothing else.
    const records = [
        phone,
        watch('vidMINE00001', { d: ME, ago: 20 * MIN }),
        watch('vidMINE00002', { d: ME, ago: 40 * MIN }),
        { t: 'watch', k: 'vidMINE00003', u: NOW, d: ME, x: true },
        { ...watch('vidLIST00001', { d: ME, ago: MIN }), t: 'pli' }
    ];
    assert.equal(newestLocalWatch(records, ME), NOW - 20 * MIN);
    assert.equal(newestLocalWatch([], ME), 0);
    assert.equal(offer(records, { localWatchedAt: newestLocalWatch(records, ME) }).videoId, 'vidPHONE001');
});

test('dismissed: that watching and older ones stay hidden; a newer watching is offered again', () => {
    const b = watch('vidBBBBBBBB1', { ago: 10 * MIN });
    const a = watch('vidAAAAAAAA1', { ago: 30 * MIN });
    const shown = offer([a, b]);
    const key = dismissKey(shown);
    assert.equal(key, 'vidBBBBBBBB1@' + (NOW - 10 * MIN));
    assert.deepEqual(dismissedAt(key), { videoId: 'vidBBBBBBBB1', l: NOW - 10 * MIN });
    assert.equal(offer([a, b], { dismissed: key }), null, 'not the older one in its place');
    // The same video watched again on the phone: a new offer.
    const again = watch('vidBBBBBBBB1', { ago: 2 * MIN, p: 700 });
    assert.equal(offer([a, again], { dismissed: key }).positionSec, 700);
    // Another video watched later: offered.
    assert.equal(offer([a, b, watch('vidCCCCCCCC1', { ago: 5 * MIN })], { dismissed: key }).videoId, 'vidCCCCCCCC1');
    // Something that is not a key dismisses nothing.
    for (const bad of ['', 'nonsense', 'vid@', '@123', 'a b@1', null, 42]) {
        assert.equal(dismissedAt(bad), null);
        assert.equal(offer([b], { dismissed: bad }).videoId, 'vidBBBBBBBB1');
    }
});

test('not a video playing on this device now', () => {
    const b = watch('vidBBBBBBBB1', { ago: 10 * MIN });
    const a = watch('vidAAAAAAAA1', { ago: 30 * MIN });
    assert.equal(offer([a, b], { playingVideoIds: ['vidBBBBBBBB1'] }).videoId, 'vidAAAAAAAA1');
    assert.equal(offer([b], { playingVideoIds: ['vidBBBBBBBB1', 'vidZZZZZZZZ1'] }), null);
    assert.equal(offer([b], { playingVideoIds: [] }).videoId, 'vidBBBBBBBB1');
});

test('the device name comes from the synced names, else "another device"', () => {
    assert.equal(offer([watch('vidPHONE001')]).deviceName, 'Pixel 9 Pro');
    assert.equal(offer([watch('vidOTHER001', { d: 'unknownDevice' })]).deviceName, UNKNOWN_DEVICE);
    assert.equal(UNKNOWN_DEVICE, 'another device');
    assert.equal(offer([watch('vidPHONE001')], { deviceNames: { [PHONE]: '   ' } }).deviceName, UNKNOWN_DEVICE);
    assert.equal(offer([watch('vidPHONE001')], { deviceNames: { [PHONE]: 7 } }).deviceName, UNKNOWN_DEVICE);
    assert.equal(offer([watch('vidPHONE001')], { deviceNames: undefined }).deviceName, UNKNOWN_DEVICE);
    assert.equal(offer([{ ...watch('vidNODEV001'), d: undefined }]).deviceName, UNKNOWN_DEVICE);
});

test('a record whose key is not a video id is never offered (it goes into a link)', () => {
    assert.equal(offer([watch('bad id/../x')]), null);
    assert.equal(offer([watch('')]), null);
});

test('wording: "Continue <title>", "From 10:00 on Pixel 9 Pro · 5 min ago", the link', () => {
    const o = offer([watch('vidPHONE001', { ago: 5 * MIN })]);
    assert.equal(offerTitle(o), 'Continue Title vidPHONE001');
    assert.equal(offerTitle({ ...o, title: '' }), 'Continue watching');
    assert.equal(offerDetail(o, NOW), 'From 10:00 on Pixel 9 Pro · 5 min ago');
    assert.equal(offerDetail(o, o.watchedAt + 59_999), 'From 10:00 on Pixel 9 Pro · just now');
    assert.equal(offerDetail(o, o.watchedAt + 60_000), 'From 10:00 on Pixel 9 Pro · 1 min ago');
    assert.equal(offerDetail(o, o.watchedAt - 4 * MIN), 'From 10:00 on Pixel 9 Pro · just now', 'a clock ahead');
    assert.equal(offerDetail(o, o.watchedAt + 60 * MIN), 'From 10:00 on Pixel 9 Pro · 60 min ago');
    assert.equal(offerDetail({ ...o, positionSec: 3723, deviceName: UNKNOWN_DEVICE }, NOW), 'From 1:02:03 on another device · 5 min ago');
    assert.equal(offerUrl(o), 'https://www.youtube.com/watch?v=vidPHONE001&t=600s');
    assert.equal(offerExpired(o, o.watchedAt + 60 * MIN), false);
    assert.equal(offerExpired(o, o.watchedAt + 60 * MIN + 1), true);
    assert.equal(offerExpired(null, NOW), true);
});

test('only the 5 newest watchings are looked at (the app reads 5): one behind 5 newer ones is not offered', () => {
    assert.equal(CONTINUE_CANDIDATES, 5);
    const wanted = watch('vidWANTED001', { ago: 40 * MIN });
    // Newer, but none would be offered: music, finished, barely started, live.
    const newer = [
        watch('vidMUSIC0001', { ago: 10 * MIN, m: true }),
        watch('vidDONE00001', { ago: 15 * MIN, p: 1195, f: 1 }),
        watch('vidMUSIC0002', { ago: 20 * MIN, m: true }),
        watch('vidSTART0001', { ago: 25 * MIN, p: 3, f: 0.01 }),
        watch('vidLIVE00001', { ago: 30 * MIN, n: 0, f: 0 })
    ];
    // In 5th place: offered.
    assert.equal(offer([wanted, ...newer.slice(0, 4)]).videoId, 'vidWANTED001');
    // In 6th place: not offered, whatever the order given.
    assert.equal(offer([wanted, ...newer]), null);
    assert.equal(offer([...newer, wanted]), null);
    // Tombstones and other types do not take a place.
    const removed = { t: 'watch', k: 'vidGONE00001', u: NOW, d: PHONE, x: true, l: NOW - MIN };
    const listed = { ...watch('vidPLI000001', { ago: MIN }), t: 'pli' };
    assert.equal(offer([removed, listed, wanted, ...newer.slice(0, 4)]).videoId, 'vidWANTED001');
    // This device's own watchings take places too (and older ones from the phone are watched over).
    const mine = [1, 2, 3, 4, 5].map((i) => watch('vidMINE0000' + i, { d: ME, ago: (50 + i) * MIN }));
    assert.equal(offer([wanted, ...mine]).videoId, 'vidWANTED001', 'older ones of mine: still offered');
    assert.equal(offer([...newer.slice(0, 4), watch('vidMINE00001', { d: ME, ago: 35 * MIN }), wanted]), null);
});

test('newestWatches: the 5 newest live watch records by l, newest first, without a whole sort', () => {
    const recs = [30, 10, 50, 20, 40, 60, 5].map((m) => watch('vid' + String(m).padStart(9, '0'), { ago: m * MIN }));
    assert.deepEqual(newestWatches(recs).map((r) => r.k), ['vid000000005', 'vid000000010', 'vid000000020', 'vid000000030', 'vid000000040']);
    assert.deepEqual(newestWatches(recs, 2).map((r) => r.k), ['vid000000005', 'vid000000010']);
    assert.deepEqual(newestWatches([]), []);
    assert.deepEqual(newestWatches(null), []);
    // Equal l keep the order given (also at the cut).
    const same = ['vidSAME00001', 'vidSAME00002', 'vidSAME00003'].map((k) => watch(k, { ago: MIN }));
    assert.deepEqual(newestWatches(same, 2).map((r) => r.k), ['vidSAME00001', 'vidSAME00002']);
    // Tombstones, other types and empty entries are left out.
    assert.deepEqual(newestWatches([null, { t: 'watch', k: 'x', x: true, l: NOW }, { ...watch('vidPLI000001'), t: 'pli' }, recs[0]]).map((r) => r.k), ['vid000000030']);
});

test('a watching of this device among the 5 newest counts even when localWatchedAt is not given (as the app)', () => {
    const phone = watch('vidPHONE001', { ago: 10 * MIN });
    assert.equal(offer([phone, watch('vidMINE00001', { d: ME, ago: 5 * MIN })]), null);
    assert.equal(offer([phone, watch('vidMINE00001', { d: ME, ago: 10 * MIN })]), null, 'at the same time');
    assert.equal(offer([phone, watch('vidMINE00001', { d: ME, ago: 11 * MIN })]).videoId, 'vidPHONE001');
});

test('watchIdOf: only desktop YouTube watch pages count as playing here', () => {
    assert.equal(watchIdOf('https://www.youtube.com/watch?v=vidPHONE001&t=60s'), 'vidPHONE001');
    assert.equal(watchIdOf('https://www.youtube.com/watch?list=PL1&v=vidPHONE001'), 'vidPHONE001');
    assert.equal(watchIdOf('https://www.youtube.com/watch'), '');
    assert.equal(watchIdOf('https://m.youtube.com/watch?v=vidPHONE001'), '');
    assert.equal(watchIdOf('https://music.youtube.com/watch?v=vidPHONE001'), '');
    assert.equal(watchIdOf('https://www.youtube.com/shorts/vidPHONE001'), '');
    assert.equal(watchIdOf('https://www.youtube.com/live/vidPHONE001'), '');
    assert.equal(watchIdOf('https://www.youtube.com/'), '');
    assert.equal(watchIdOf('http://www.youtube.com/watch?v=vidPHONE001'), '');
    assert.equal(watchIdOf('https://www.youtube.com.example.org/watch?v=vidPHONE001'), '');
    assert.equal(watchIdOf(undefined), '');
    assert.equal(watchIdOf(''), '');
    assert.equal(watchIdOf('not a url'), '');
});

test('opening the offer: a plain click waits for the dismissal before it leaves; other clicks keep the page', () => {
    assert.equal(plainClick({ button: 0 }), true);
    for (const e of [{ button: 1 }, { button: 2 }, { button: 0, ctrlKey: true }, { button: 0, metaKey: true },
        { button: 0, shiftKey: true }, { button: 0, altKey: true }, null, undefined]) {
        assert.equal(plainClick(e), false, JSON.stringify(e));
    }
});

test('Library.continueOffer reads the newest watchings the store holds, its own newest watching included', async () => {
    let now = NOW;
    const store = new MemoryStore();
    const library = new Library({ store, deviceId: ME, now: () => now });
    const put = (rec) => store.putMany([{ id: recordId(rec.t, rec.k), t: rec.t, k: rec.k, rec, dirty: 0 }]);
    await put(watch('vidPHONE001', { ago: 10 * MIN }));
    await put({ t: 'watch', k: 'vidGONE00001', u: NOW, d: PHONE, x: true });
    const o = await library.continueOffer({ deviceNames: NAMES });
    assert.equal(o.videoId, 'vidPHONE001');
    assert.equal(o.deviceName, 'Pixel 9 Pro');
    assert.equal(await library.continueOffer({ dismissed: dismissKey(o) }), null);
    assert.equal((await library.continueOffer({ playingVideoIds: ['vidPHONE001'] })), null);
    // What the background keeps between asks: small, and the same answer.
    const input = await library.continueInput();
    assert.deepEqual(input.records.map((r) => r.k), ['vidPHONE001']);
    assert.equal(input.localWatchedAt, 0);
    assert.deepEqual(await library.continueOffer({ input, deviceNames: NAMES }), o);
    // From a history Home already read: the same input, and Continue watching from it too.
    const history = await library.history();
    assert.deepEqual(await library.continueInput(history), input);
    assert.deepEqual((await library.continueWatching(12, history)).map((r) => r.k), ['vidPHONE001']);
    // Watching anything on this browser afterwards ends the offer.
    now = NOW + 1000;
    await library.recordProgress({ videoId: 'vidLOCAL0001', title: 'Here', duration: 300, position: 30, newSession: true, heard: 30 });
    assert.equal(await library.continueOffer({ deviceNames: NAMES }), null);
    assert.equal((await library.continueInput()).localWatchedAt, NOW + 1000);
    // The phone goes on later: offered again, while it is among the 5 newest.
    await put(watch('vidPHONE002', { ago: -2000 }));
    assert.equal((await library.continueOffer({ deviceNames: NAMES })).videoId, 'vidPHONE002');
    for (let i = 1; i <= 5; i++) await put(watch('vidMUSIC000' + i, { ago: -2000 - i * 1000, m: true }));
    assert.equal(await library.continueOffer({ deviceNames: NAMES }), null, 'behind 5 newer songs');
});

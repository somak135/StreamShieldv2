// StreamShield Sync on www.youtube.com (isolated content script, document_start).
//
// 1. Progress: while a watch page plays, where it stands goes to the library every 15 s and on
//    pause, end, tab hidden and leaving the video (plays per session and seconds actually heard,
//    as the phone counts them). Ads are never counted.
// 2. Resume: a video the person opens continues from the synced position (the phone's rule), with
//    a small "Resumed at 8:05 · Start over" note. Autoplay, a playlist moving on and links with a
//    time start as YouTube starts them.
// 3. Subscribe / Like / Dislike: only when nobody is signed in to YouTube, YouTube's own buttons
//    on watch and channel pages change the synced library instead of asking to sign in, and show
//    its state. When anything here is not found, the page is left as it is.
//
// Player data comes from content/page.js (the page's world) through window.postMessage.
// Everything is built with DOM calls (YouTube enforces Trusted Types) and styled through CSSOM.

(function () {
    'use strict';
    if (window.__streamShieldSyncContent) return;
    window.__streamShieldSyncContent = true;

    var api = globalThis.browser || globalThis.chrome;
    var TEST = globalThis.__ssSyncTest || null;          // the fixture tests shorten the timers
    var PROGRESS_MS = (TEST && TEST.progressMs) || 15000;
    var MARK_MS = (TEST && TEST.markMs) || 1500;
    var NOTE_MS = (TEST && TEST.noteMs) || 6000;
    var RESUME_FAST_MS = (TEST && TEST.resumeWaitMs) || 120000;   // a resume looks often this long
    var RESUME_SLOW_MS = 2000;                                     // ... then this often
    var SRC = 'streamshield-sync';

    var pageState = { url: '', video: null, channel: null, loggedIn: null };
    var current = null;           // the watch page being tracked
    var lastEndedAt = 0;          // a video ended (autoplay may follow)
    var lastGestureAt = 0;        // the person clicked or typed
    var lastNextPressAt = 0;      // ... on the player's Next button (a playlist moving on)
    var watchedVideos = typeof WeakSet === 'function' ? new WeakSet() : null;
    var subCache = {};            // channelId -> true / false
    var likeCache = {};           // videoId -> 'like' / 'dislike' / ''
    var lastTaps = {};            // 'sub:<channel>' / 'like:<video>' / ... -> when it was last pressed
    var videoChannel = null;      // {videoId, id, name}: the watch page's channel, once the page's data named it

    // ---- Messages ---------------------------------------------------------------------------------

    function send(msg) {
        try {
            var p = api && api.runtime && api.runtime.sendMessage(msg);
            return p && typeof p.then === 'function' ? p.catch(function () { return null; }) : Promise.resolve(null);
        } catch (e) {
            // The extension was reloaded or removed: this copy of the script is orphaned.
            return Promise.resolve(null);
        }
    }

    function toPage(type, data) {
        window.postMessage({ source: SRC, dir: 'to-page', type: type, data: data || null }, location.origin);
    }

    window.addEventListener('message', function (e) {
        if (e.source !== window || !e.data || e.data.source !== SRC || e.data.dir !== 'from-page') return;
        if (e.data.type === 'state' && e.data.data) {
            pageState = e.data.data;
            onPageChanged();
        }
    });

    try {
        api.runtime.onMessage.addListener(function (msg, sender, sendResponse) {
            if (!msg || typeof msg !== 'object') return false;
            if (msg.type === 'changed') {
                subCache = {};
                likeCache = {};
                refreshStates();
                return false;
            }
            if (msg.type === 'getVideo') {
                sendResponse(currentVideoMeta());
                return false;
            }
            return false;
        });
    } catch (e) {}

    // ---- Where we are -----------------------------------------------------------------------------

    function watchIdFromUrl() {
        if (location.pathname !== '/watch') return '';
        try {
            return new URL(location.href).searchParams.get('v') || '';
        } catch (e) {
            return '';
        }
    }

    function isChannelPage() {
        return /^\/(channel\/UC|@|c\/|user\/)/.test(location.pathname);
    }

    function hasStartTime(url) {
        return /[?&](t|start)=/.test(String(url).split('#')[0]);
    }

    function playerEl() {
        return document.getElementById('movie_player');
    }

    function videoEl() {
        return document.querySelector('#movie_player video.html5-main-video') ||
            document.querySelector('video.html5-main-video') ||
            document.querySelector('#movie_player video');
    }

    function adShowing() {
        var p = playerEl();
        return !!(p && p.classList && (p.classList.contains('ad-showing') || p.classList.contains('ad-interrupting')));
    }

    function miniplayerActive() {
        var app = document.querySelector('ytd-app');
        return !!(app && app.hasAttribute('miniplayer-is-active')) || !!document.querySelector('ytd-miniplayer[active]');
    }

    /** The video the player is playing for the person: the watch page's, or the miniplayer's. */
    function playingVideoId() {
        var id = watchIdFromUrl();
        if (id) return id;
        if (miniplayerActive() && current) return current.videoId;
        return '';
    }

    function cleanTitle() {
        return (document.title || '').replace(/^\(\d+\+?\)\s*/, '').replace(/\s*-\s*YouTube$/, '');
    }

    /** What is known about the tracked video (the page's data, else what the page shows). */
    function metaFor(videoId) {
        var v = pageState.video;
        if (v && v.videoId === videoId && v.consistent !== false) return v;
        var video = videoEl();
        var owner = document.querySelector('ytd-watch-metadata #owner #channel-name a, #owner #channel-name a, ytd-video-owner-renderer #channel-name a');
        return {
            videoId: videoId,
            title: watchIdFromUrl() === videoId ? cleanTitle() : '',
            channelId: '',
            channelName: owner ? (owner.textContent || '').trim() : '',
            duration: video && isFinite(video.duration) ? video.duration : 0,
            live: false,
            music: false
        };
    }

    function currentVideoMeta() {
        var id = watchIdFromUrl();
        if (!id) return null;
        var m = metaFor(id);
        return {
            videoId: id, title: m.title, channelId: m.channelId, channelName: m.channelName,
            duration: m.duration, music: !!m.music, live: !!m.live
        };
    }

    // ---- 1. Progress ------------------------------------------------------------------------------

    function startTracking(videoId) {
        var url = location.href;
        var now = Date.now();
        var kind = 'pick';
        if (hasStartTime(url)) kind = 'link-time';
        else if (now - lastNextPressAt < 4000) kind = 'next';
        else if (lastEndedAt && now - lastEndedAt < 20000 && lastGestureAt < lastEndedAt) kind = 'autoplay';
        current = {
            videoId: videoId,
            kind: kind,
            openedAt: now,
            sessionCounted: false,
            lastPos: null,          // last position seen while playing (not an ad)
            lastWritten: -1,
            heard: 0,
            timer: null,
            resumeSettled: kind !== 'pick',
            ended: false
        };
        if (kind === 'pick') {
            var cur = current;
            send({ type: 'resumeFor', videoId: videoId }).then(function (r) {
                applyResume(cur, r && r.at ? Number(r.at) : 0);
            });
        }
    }

    /**
     * Whether `video` holds `cur`'s video now (not an ad, not the previous video). Right after
     * an in-page navigation the page's data can already name the new video while the element
     * still plays the old one, so a known length must match the element's too.
     */
    function playerShows(cur, video) {
        if (!video || adShowing() || playingVideoId() !== cur.videoId) return false;
        var v = pageState.video;
        if (v && v.videoId !== cur.videoId) return false;
        if (v && v.duration > 0 && !v.live && isFinite(video.duration) && video.duration > 0 &&
            Math.abs(video.duration - v.duration) > 2) return false;
        return true;
    }

    function knownPosition(cur) {
        var video = videoEl();
        if (playerShows(cur, video) && isFinite(video.currentTime)) return video.currentTime;
        return cur.lastPos;
    }

    /** Sends where `cur` stands. `newSession` the first time after it started playing. */
    function writeProgress(cur, why) {
        if (!cur || !cur.resumeSettled) return;
        var pos = knownPosition(cur);
        if (pos === null || pos === undefined) return;
        var known = pageState.video && pageState.video.videoId === cur.videoId;
        if (!cur.sessionCounted && !known && why !== 'leave' && Date.now() - cur.openedAt < 3000) {
            // The page's data (title, channel, music) comes a moment after playback starts:
            // the first write waits for it a little.
            if (!cur.metaRetry) {
                cur.metaRetry = setTimeout(function () {
                    cur.metaRetry = null;
                    if (cur === current) writeProgress(cur, why);
                }, 250);
            }
            return;
        }
        var meta = metaFor(cur.videoId);
        var duration = Number(meta.duration) || 0;
        var video = videoEl();
        if (!duration && video && playingVideoId() === cur.videoId && isFinite(video.duration)) duration = video.duration;
        var position = cur.ended && duration > 0 ? duration : Math.floor(pos);
        var newSession = !cur.sessionCounted;
        var heard = Math.floor(cur.heard);
        if (!newSession && heard === 0 && position === cur.lastWritten && why !== 'meta') return;
        cur.sessionCounted = true;
        cur.heard -= heard;
        cur.lastWritten = position;
        send({
            type: 'progress',
            videoId: cur.videoId,
            title: meta.title || '',
            channelId: meta.channelId || '',
            channelName: meta.channelName || '',
            duration: meta.live ? 0 : Math.round(duration),
            live: !!meta.live,
            music: !!meta.music,
            position: position,
            newSession: newSession,
            heard: heard,
            ended: !!cur.ended
        });
    }

    function startTimer(cur) {
        if (cur.timer) return;
        cur.timer = setInterval(function () {
            if (cur !== current) {
                clearInterval(cur.timer);
                cur.timer = null;
                return;
            }
            writeProgress(cur, 'tick');
        }, PROGRESS_MS);
    }

    function stopTimer(cur) {
        if (cur && cur.timer) {
            clearInterval(cur.timer);
            cur.timer = null;
        }
    }

    /** Leaving the tracked video (another video, another page): store where it was left. */
    function leaveCurrent() {
        if (!current) return;
        var cur = current;
        stopTimer(cur);
        if (cur.sessionCounted || cur.heard >= 1) writeProgress(cur, 'leave');
        current = null;
    }

    function onPlaying(video) {
        if (adShowing()) return;
        var id = playingVideoId();
        if (!id) return;
        if (!current || current.videoId !== id) {
            leaveCurrent();
            startTracking(id);
        }
        var cur = current;
        cur.ended = false;
        if (cur.lastPos === null) cur.lastPos = video.currentTime;
        resumeWaiting(cur);
        if (!cur.sessionCounted) writeProgress(cur, 'start');
        startTimer(cur);
    }

    function attachVideo(video) {
        if (!video || (watchedVideos && watchedVideos.has(video)) || video.__ssSync) return;
        if (watchedVideos) watchedVideos.add(video); else video.__ssSync = true;
        video.addEventListener('playing', function () { onPlaying(video); });
        video.addEventListener('pause', function () {
            if (adShowing() || !current) return;
            stopTimer(current);
            writeProgress(current, 'pause');
        });
        video.addEventListener('ended', function () {
            if (adShowing()) return;
            lastEndedAt = Date.now();
            if (!current) return;
            current.ended = true;
            stopTimer(current);
            writeProgress(current, 'ended');
        });
        video.addEventListener('timeupdate', function () {
            var cur = current;
            // During an ad, or once the player shows another video, the last real position stays.
            if (!cur || !playerShows(cur, video)) return;
            var t = video.currentTime;
            if (cur.lastPos !== null && !video.paused) {
                var step = t - cur.lastPos;
                // Normal playback moves a fraction of a second per update (also at 2x); a seek
                // jumps and does not count as heard.
                if (step > 0 && step < 3) cur.heard += step;
            }
            cur.lastPos = t;
        });
        video.addEventListener('seeking', function () {
            // The person moved in the video (not the click that opened it): leave it there.
            if (current && lastGestureAt > current.openedAt && Date.now() - lastGestureAt < 1500) current.userSeeked = true;
        });
        if (!video.paused && video.readyState > 2) onPlaying(video);
    }

    // The video element can be made late or replaced: look for it on media events.
    document.addEventListener('loadedmetadata', function (e) {
        if (e.target && e.target.tagName === 'VIDEO') attachVideo(e.target);
    }, true);
    document.addEventListener('playing', function (e) {
        if (e.target && e.target.tagName === 'VIDEO' && !(watchedVideos ? watchedVideos.has(e.target) : e.target.__ssSync)) {
            attachVideo(e.target);
            onPlaying(e.target);
        }
    }, true);

    document.addEventListener('visibilitychange', function () {
        if (document.visibilityState === 'hidden') {
            if (current) writeProgress(current, 'hidden');
        } else {
            resumeWaiting(current);
            subCache = {};
            likeCache = {};
            refreshStates();
        }
    });
    window.addEventListener('pagehide', function () {
        if (current) writeProgress(current, 'leave');
    });
    document.addEventListener('yt-navigate-start', function () {
        if (current) writeProgress(current, 'leave');
    }, true);

    function onAddressMaybeChanged() {
        var id = watchIdFromUrl();
        if (id && (!current || current.videoId !== id)) {
            leaveCurrent();
            startTracking(id);
        } else if (!id && current && !miniplayerActive()) {
            leaveCurrent();
        }
        var v = videoEl();
        if (v) attachVideo(v);
    }

    var lastHref = '';
    function onPageChanged() {
        if (location.href !== lastHref) {
            lastHref = location.href;
            onAddressMaybeChanged();
            subCache = {};
            likeCache = {};
            refreshStates();
        }
        // The page's data for the tracked video arrived: store its title and channel.
        if (current && current.sessionCounted && pageState.video && pageState.video.videoId === current.videoId &&
            pageState.video.channelId && current.metaWritten !== current.videoId) {
            current.metaWritten = current.videoId;
            writeProgress(current, 'meta');
        }
        markButtons();
    }

    document.addEventListener('yt-navigate-finish', function () { onPageChanged(); }, true);
    window.addEventListener('popstate', function () { setTimeout(onPageChanged, 0); });

    // ---- Gestures (to tell a video the person opened from autoplay) -------------------------------

    function noteGesture(e) {
        lastGestureAt = Date.now();
        var t = e.target;
        if (t && t.closest && t.closest('.ytp-next-button, .ytp-autonav-endscreen-upnext-play-button, .ytp-autonav-endscreen-countdown-overlay')) {
            lastNextPressAt = Date.now();
        }
        if (e.type === 'keydown' && e.shiftKey && (e.key === 'N' || e.key === 'n')) lastNextPressAt = Date.now();
    }
    window.addEventListener('pointerdown', noteGesture, { capture: true, passive: true });
    window.addEventListener('keydown', noteGesture, { capture: true, passive: true });

    // ---- 2. Resume ----------------------------------------------------------------------------------

    function formatTime(sec) {
        var s = Math.max(0, Math.floor(sec));
        var h = Math.floor(s / 3600);
        var m = Math.floor((s % 3600) / 60);
        var r = String(s % 60).padStart(2, '0');
        return h > 0 ? h + ':' + String(m).padStart(2, '0') + ':' + r : m + ':' + r;
    }

    /**
     * Continues `cur` from `at` once the player shows its video (ads over). Until then nothing
     * about it is written, so a start at 0:00 can never replace the synced place: the wait has no
     * end. A tab opened in the background may not load its video until it is shown, so a hidden
     * tab is not polled; showing the tab or the video playing looks again.
     */
    function applyResume(cur, at) {
        if (cur !== current) return;
        if (!at) {
            cur.resumeSettled = true;
            var v = videoEl();
            if (v && !v.paused && !adShowing()) writeProgress(cur, 'start');
            return;
        }
        cur.resumeAt = at;
        waitToResume(cur);
    }

    /** Looks every 250 ms for a while (visible time), then every 2 s, never while hidden. */
    function waitToResume(cur) {
        if (cur.resumeTimer) clearTimeout(cur.resumeTimer);
        cur.resumeTimer = null;
        var fastUntil = Date.now() + RESUME_FAST_MS;
        var tick = function () {
            cur.resumeTimer = null;
            if (cur !== current || tryResume(cur)) return;
            if (document.visibilityState === 'hidden') return;
            cur.resumeTimer = setTimeout(tick, Date.now() < fastUntil ? 250 : RESUME_SLOW_MS);
        };
        tick();
    }

    /** A resume still waiting for the player: look now (the tab was shown, the video plays). */
    function resumeWaiting(cur) {
        if (cur && cur === current && !cur.resumeSettled && cur.resumeAt && !cur.resumeTimer) waitToResume(cur);
    }

    /** Seeks to the resume point when the player shows `cur`'s video now; true once handled. */
    function tryResume(cur) {
        if (cur.resumeSettled || cur.resumeSeeking) return true;
        var at = cur.resumeAt;
        if (!at) return false;
        var video = videoEl();
        var ready = video && video.readyState >= 1 && isFinite(video.duration) && video.duration > 0 &&
            watchIdFromUrl() === cur.videoId && playerShows(cur, video);
        if (!ready) return false;
        cur.resumeSeeking = true;
        // Writes wait until the seek has landed, so the first one is from the resumed place.
        var settle = function () {
            if (cur.resumeSettled) return;
            cur.resumeSettled = true;
            var v = videoEl();
            if (v && cur === current) {
                cur.lastPos = v.currentTime;
                if (!v.paused && !adShowing()) writeProgress(cur, 'start');
            }
        };
        if (cur.userSeeked || Math.abs(video.currentTime - at) <= 3) {
            settle();
            return true;
        }
        video.addEventListener('seeked', settle, { once: true });
        setTimeout(settle, 2000);
        toPage('seek', { t: at });
        showResumeNote(at);
        return true;
    }

    var note = null;
    var noteTimer = null;

    function styled(tag, css) {
        var el = document.createElement(tag);
        el.style.cssText = css;
        return el;
    }

    function hideNote() {
        if (noteTimer) clearTimeout(noteTimer);
        noteTimer = null;
        if (note && note.parentNode) note.parentNode.removeChild(note);
        note = null;
    }

    function showResumeNote(at) {
        hideNote();
        var host = playerEl() || document.body;
        if (!host) return;
        note = styled('streamshield-note',
            'all: initial; position: absolute; left: 12px; bottom: 64px; z-index: 70; display: flex; align-items: center; gap: 4px;' +
            'padding: 6px 6px 6px 14px; border-radius: 18px; background: rgba(15,15,15,.9); color: #f1f1f1;' +
            'font: 500 14px/20px Roboto, Arial, sans-serif; box-shadow: 0 2px 8px rgba(0,0,0,.4); pointer-events: auto;' +
            'transition: opacity 200ms; opacity: 1;');
        note.setAttribute('role', 'status');
        var text = styled('span', 'all: initial; font: inherit; color: inherit;');
        text.textContent = 'Resumed at ' + formatTime(at);
        var dot = styled('span', 'all: initial; font: inherit; color: #aaa; padding: 0 2px;');
        dot.textContent = '·';
        var btn = styled('button', 'all: initial; font: inherit; font-weight: 600; color: #ffda8c; cursor: pointer;' +
            'padding: 4px 10px; border-radius: 14px;');
        btn.type = 'button';
        btn.textContent = 'Start over';
        btn.addEventListener('click', function (e) {
            e.stopPropagation();
            toPage('seek', { t: 0 });
            if (current) current.lastPos = 0;
            hideNote();
        });
        btn.addEventListener('mouseenter', function () { btn.style.background = 'rgba(255,218,140,.16)'; });
        btn.addEventListener('mouseleave', function () { btn.style.background = 'none'; });
        // Clicks on the note must not reach the player (it would pause).
        ['click', 'mousedown', 'mouseup', 'pointerdown', 'pointerup', 'dblclick'].forEach(function (type) {
            note.addEventListener(type, function (e) { e.stopPropagation(); });
        });
        note.appendChild(text);
        note.appendChild(dot);
        note.appendChild(btn);
        host.appendChild(note);
        noteTimer = setTimeout(function () {
            if (!note) return;
            note.style.opacity = '0';
            noteTimer = setTimeout(hideNote, 250);
        }, NOTE_MS);
    }

    var toast = null;
    var toastTimer = null;

    /** A short line at the bottom of the window ("Subscribed", "Liked", ...). */
    function showToast(text) {
        if (!document.body) return;
        if (!toast) {
            toast = styled('streamshield-toast',
                'all: initial; position: fixed; left: 50%; bottom: 24px; transform: translateX(-50%); z-index: 2300;' +
                'padding: 10px 16px; border-radius: 8px; background: #0f0f0f; color: #f1f1f1;' +
                'font: 400 14px/20px Roboto, Arial, sans-serif; box-shadow: 0 4px 16px rgba(0,0,0,.3);' +
                'transition: opacity 200ms; pointer-events: none;');
            toast.setAttribute('role', 'status');
        }
        if (!toast.parentNode) document.body.appendChild(toast);
        toast.textContent = text;
        toast.style.opacity = '1';
        if (toastTimer) clearTimeout(toastTimer);
        toastTimer = setTimeout(function () {
            if (toast) toast.style.opacity = '0';
        }, 3000);
    }

    // ---- 3. Subscribe / Like / Dislike when signed out --------------------------------------------

    var SIGN_IN = 'ytd-masthead a[href*="accounts.google.com/ServiceLogin"], #masthead a[href*="accounts.google.com/ServiceLogin"], ' +
        'ytd-masthead a[aria-label="Sign in"], #masthead a[aria-label="Sign in"], ytd-masthead [href*="/ServiceLogin"]';
    var AVATAR = 'ytd-masthead #avatar-btn, #masthead #avatar-btn, ytd-topbar-menu-button-renderer #avatar-btn, ' +
        'ytd-masthead img#img[alt="Avatar image"]';

    /** True only when the page clearly has nobody signed in. */
    function signedOut() {
        if (pageState.loggedIn === true) return false;
        if (document.querySelector(AVATAR)) return false;
        if (pageState.loggedIn === false) return true;
        return !!document.querySelector(SIGN_IN);
    }

    var SUB_TEXT = /^subscribed?\b/i;
    var SUB_ARIA = /^(un)?subscribed?\b/i;
    var SUB_HOSTS = 'ytd-subscribe-button-renderer, yt-subscribe-button-view-model, #subscribe-button';
    var SUB_SCAN = 'ytd-subscribe-button-renderer button, yt-subscribe-button-view-model button, ' +
        '#subscribe-button button, #subscribe-button [role="button"]';
    var LIST_ITEMS = 'ytd-channel-renderer, ytd-grid-channel-renderer, ytd-compact-video-renderer, ytd-video-renderer, ' +
        'ytd-rich-item-renderer, yt-lockup-view-model, ytd-comment-thread-renderer, ytd-comment-view-model';

    var SUB_COMPONENTS = 'ytd-subscribe-button-renderer, yt-subscribe-button-view-model';
    var NOT_SUBSCRIBE = '#notification-preference-button, ytd-subscription-notification-toggle-button-renderer, ' +
        'ytd-subscription-notification-toggle-button-renderer-next, [aria-haspopup="true"], [aria-haspopup="menu"]';

    function subscribeButtonFor(target) {
        var el = target && target.closest && target.closest('button, [role="button"], a');
        if (!el || !el.closest(SUB_HOSTS) || el.closest(LIST_ITEMS) || el.closest(NOT_SUBSCRIBE)) return null;
        var text = (el.textContent || '').replace(/\s+/g, ' ').trim();
        var aria = (el.getAttribute('aria-label') || '').trim();
        var textMatch = text.length <= 40 && SUB_TEXT.test(text);
        // In YouTube's own subscribe component the button is the Subscribe button whatever the
        // page's language; elsewhere (#subscribe-button) only by its English label.
        if (!textMatch && !SUB_ARIA.test(aria) && !(el.closest(SUB_COMPONENTS) && text.length <= 40)) return null;
        return el;
    }

    /**
     * The channel a Subscribe button is for: the video's on a watch page, the page's on a channel
     * page. A video's channel is remembered once the page's data named it: during an ad the
     * player's data names the ad, and the button (perhaps already showing "Subscribed") must
     * still be the video's channel's, or a press would fall through to YouTube's sign-in prompt.
     * The page's data gives the channel only from the same player response as the video id, so
     * it needs no check against the player's own data (`consistent`).
     */
    function channelForButton() {
        var vid = watchIdFromUrl();
        if (vid) {
            var v = pageState.video;
            if (v && v.videoId === vid && /^UC[A-Za-z0-9_-]{22}$/.test(v.channelId)) {
                videoChannel = { videoId: vid, id: v.channelId, name: v.channelName || '' };
            }
            return videoChannel && videoChannel.videoId === vid ? { id: videoChannel.id, name: videoChannel.name } : null;
        }
        if (isChannelPage()) {
            var c = pageState.channel;
            if (c && /^UC[A-Za-z0-9_-]{22}$/.test(c.id) && pageState.url === location.href) return { id: c.id, name: c.name || '' };
            var m = /^\/channel\/(UC[A-Za-z0-9_-]{22})/.exec(location.pathname);
            if (m) return { id: m[1], name: (document.title || '').replace(/\s*-\s*YouTube$/, '') };
        }
        return null;
    }

    var LIKE_HOSTS = 'like-button-view-model, dislike-button-view-model, segmented-like-dislike-button-view-model, ' +
        'ytd-segmented-like-dislike-button-renderer, #segmented-like-button, #segmented-dislike-button, ytd-toggle-button-renderer';
    var LIKE_SCAN = 'ytd-watch-metadata like-button-view-model button, ytd-watch-metadata dislike-button-view-model button, ' +
        'ytd-watch-metadata #segmented-like-button button, ytd-watch-metadata #segmented-dislike-button button, ' +
        '#top-level-buttons-computed like-button-view-model button, #top-level-buttons-computed dislike-button-view-model button';
    var COMMENTS = 'ytd-comments, ytd-comment-thread-renderer, ytd-comment-view-model, ytd-comment-renderer, ' +
        'ytd-comment-engagement-bar, ytd-comment-action-buttons-renderer, ytd-engagement-panel-section-list-renderer, ' +
        'ytd-reel-video-renderer, ytd-shorts';
    var LIKE_LABEL = /^(i )?like this video\b|^like\b(?! this comment)/i;
    var DISLIKE_LABEL = /^(i )?dislike this video\b|^dislike\b(?! this comment)/i;

    function likeKindOf(btn) {
        var label = (btn.getAttribute('aria-label') || btn.getAttribute('title') || '').trim();
        if (DISLIKE_LABEL.test(label)) return 'dislike';
        if (LIKE_LABEL.test(label)) return 'like';
        if (btn.closest('dislike-button-view-model, #segmented-dislike-button')) return 'dislike';
        if (btn.closest('like-button-view-model, #segmented-like-button')) return 'like';
        return '';
    }

    function likeButtonFor(target) {
        if (!watchIdFromUrl()) return null;
        var btn = target && target.closest && target.closest('button, [role="button"]');
        if (!btn || btn.closest(COMMENTS)) return null;
        if (!btn.closest(LIKE_HOSTS)) return null;
        var kind = likeKindOf(btn);
        return kind ? { btn: btn, kind: kind } : null;
    }

    function darkPage() {
        return document.documentElement.hasAttribute('dark');
    }

    function showSubscribed(btn, on) {
        var walker = document.createTreeWalker(btn, NodeFilter.SHOW_TEXT, null);
        var node;
        while ((node = walker.nextNode())) {
            var v = node.nodeValue || '';
            if (SUB_TEXT.test(v.trim())) {
                var next = v.replace(/subscribed?/i, on ? 'Subscribed' : 'Subscribe');
                if (next !== v) node.nodeValue = next;
                break;
            }
        }
        var flag = on ? '1' : '0';
        if (btn.getAttribute('data-ss-sub') === flag) return;
        btn.setAttribute('data-ss-sub', flag);
        if (on) {
            btn.style.setProperty('background-color', darkPage() ? 'rgba(255,255,255,0.1)' : 'rgba(0,0,0,0.05)', 'important');
            btn.style.setProperty('color', darkPage() ? '#f1f1f1' : '#0f0f0f', 'important');
        } else {
            btn.style.removeProperty('background-color');
            btn.style.removeProperty('color');
        }
    }

    function showLiked(btn, on) {
        var flag = on ? '1' : '0';
        if (btn.getAttribute('aria-pressed') !== String(on)) btn.setAttribute('aria-pressed', String(on));
        if (btn.getAttribute('data-ss-like') === flag) return;
        btn.setAttribute('data-ss-like', flag);
        // The logo's coral for the page's theme.
        var color = darkPage() ? '#ff886f' : '#c8473a';
        var paint = function (el) {
            if (on) {
                el.style.setProperty('color', color, 'important');
                el.style.setProperty('fill', color, 'important');
            } else {
                el.style.removeProperty('color');
                el.style.removeProperty('fill');
            }
        };
        paint(btn);
        var icons = btn.querySelectorAll('svg, path, yt-icon');
        for (var i = 0; i < icons.length && i < 8; i++) paint(icons[i]);
    }

    function refreshStates() {
        if (!signedOut()) return;
        var ch = channelForButton();
        if (ch && !(ch.id in subCache)) {
            subCache[ch.id] = null;
            send({ type: 'subState', channelId: ch.id }).then(function (r) {
                if (r && typeof r.subscribed === 'boolean') {
                    subCache[ch.id] = r.subscribed;
                    markButtons();
                }
            });
        }
        var vid = watchIdFromUrl();
        if (vid && !(vid in likeCache)) {
            likeCache[vid] = null;
            send({ type: 'likeState', videoId: vid }).then(function (r) {
                if (r && typeof r.like === 'string') {
                    likeCache[vid] = r.like;
                    markButtons();
                }
            });
        }
    }

    /**
     * The extension was reloaded, updated or removed while this page stayed open: this copy of
     * the script can no longer reach the library (Chrome keeps it running in the page).
     */
    function orphaned() {
        try {
            return !api || !api.runtime || !api.runtime.id;
        } catch (e) {
            return true;
        }
    }

    /** Gives YouTube's Subscribe buttons back as YouTube showed them (signed out: not subscribed). */
    function releaseSubscribe() {
        var marked = document.querySelectorAll('[data-ss-sub]');
        for (var i = 0; i < marked.length; i++) {
            showSubscribed(marked[i], false);
            marked[i].removeAttribute('data-ss-sub');
        }
    }

    /** Gives YouTube's buttons back as YouTube showed them (signed out: not subscribed, not liked). */
    function releaseButtons() {
        releaseSubscribe();
        var liked = document.querySelectorAll('[data-ss-like]');
        for (var i = 0; i < liked.length; i++) {
            showLiked(liked[i], false);
            liked[i].removeAttribute('data-ss-like');
        }
    }

    /** Shows the library's state on YouTube's buttons (they are re-rendered often). */
    function markButtons() {
        if (orphaned()) {
            // This copy of the script stops, and no button keeps a state it can no longer change.
            clearInterval(markTimer);
            releaseButtons();
            return;
        }
        if (!watchIdFromUrl() && !isChannelPage()) return;
        if (!document.body || document.visibilityState === 'hidden' || !signedOut()) return;
        var ch = channelForButton();
        if (!ch) {
            // Not known (yet): a video opened inside the page whose ad started before any data
            // named it. YouTube reuses the button, and the last video's mark would show a state
            // that a press (then YouTube's own: it asks to sign in) does not change.
            releaseSubscribe();
        } else if (typeof subCache[ch.id] === 'boolean') {
            var subs = document.querySelectorAll(SUB_SCAN);
            for (var i = 0; i < subs.length && i < 8; i++) {
                var b = subscribeButtonFor(subs[i]);
                if (b) showSubscribed(b, subCache[ch.id]);
            }
        } else if (!(ch.id in subCache)) {
            refreshStates();
        }
        var vid = watchIdFromUrl();
        if (vid && typeof likeCache[vid] === 'string') {
            var likes = document.querySelectorAll(LIKE_SCAN);
            for (var j = 0; j < likes.length && j < 8; j++) {
                var found = likeButtonFor(likes[j]);
                if (found) showLiked(found.btn, found.kind === likeCache[vid]);
            }
        } else if (vid && !(vid in likeCache)) {
            refreshStates();
        }
    }

    var markTimer = setInterval(markButtons, MARK_MS);

    /** A press the library did not take (the extension's background failed): never silent. */
    var NOT_SAVED = 'Not saved. Reload the page and try again.';

    function onButtonEvent(e) {
        if (!e.isTrusted && !(TEST && TEST.allowSynthetic)) return;
        var sub = subscribeButtonFor(e.target);
        var like = sub ? null : likeButtonFor(e.target);
        if (!sub && !like) return;
        if (!signedOut()) return;
        if (orphaned()) {
            // Taken over, the press would be stopped and then go nowhere: YouTube's own.
            releaseButtons();
            return;
        }
        var channel = sub ? channelForButton() : null;
        var videoId = like ? watchIdFromUrl() : '';
        if (sub && !channel) return;           // unknown channel: leave YouTube's own behaviour
        if (like && !videoId) return;
        // YouTube's own handlers (they ask to sign in) never see this press.
        e.stopImmediatePropagation();
        if (e.type !== 'click') return;
        e.preventDefault();
        // A double click on one button changes it once. Per button: one pause for all of them
        // swallowed a press on Subscribe right after one on Like, with nothing recorded.
        var control = sub ? 'sub:' + channel.id : like.kind + ':' + videoId;
        if (Date.now() - (lastTaps[control] || 0) < 500) return;
        lastTaps[control] = Date.now();
        if (sub) {
            send({ type: 'toggleSub', channel: channel }).then(function (r) {
                if (!r || typeof r.subscribed !== 'boolean') return showToast(NOT_SAVED);
                subCache[channel.id] = r.subscribed;
                showSubscribed(sub, r.subscribed);
                markButtons();
                showToast(r.subscribed ? 'Subscribed' : 'Unsubscribed');
            });
        } else {
            send({ type: 'pressLike', kind: like.kind, video: currentVideoMeta() }).then(function (r) {
                if (!r || typeof r.like !== 'string') return showToast(NOT_SAVED);
                likeCache[videoId] = r.like;
                var all = document.querySelectorAll(LIKE_SCAN);
                for (var i = 0; i < all.length && i < 8; i++) {
                    var f = likeButtonFor(all[i]);
                    if (f) showLiked(f.btn, f.kind === r.like);
                }
                showLiked(like.btn, like.kind === r.like);
                showToast(r.like === 'like' ? 'Added to Liked videos' : r.like === 'dislike' ? 'Disliked'
                    : like.kind === 'like' ? 'Removed from Liked videos' : 'Dislike removed');
            });
        }
    }

    ['pointerdown', 'pointerup', 'mousedown', 'mouseup', 'touchstart', 'touchend', 'click', 'dblclick'].forEach(function (type) {
        window.addEventListener(type, onButtonEvent, true);
    });

    // ---- Start ----------------------------------------------------------------------------------

    function start() {
        onPageChanged();
        toPage('query');
        send({ type: 'pageOpened' });
    }

    if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start, { once: true });
    else start();

    if (TEST) {
        TEST.internals = {
            current: function () { return current; },
            signedOut: signedOut,
            pageState: function () { return pageState; }
        };
    }
})();

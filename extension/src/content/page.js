// StreamShield Sync: the small part that runs in the YouTube page's own world (content script,
// world MAIN, document_start). The extension's isolated content script cannot call the page's
// player or read its data, so this script reads them and passes them on with
// window.postMessage; it also seeks the player when asked. It sends nothing elsewhere, keeps
// no library data and changes nothing on the page.

(function () {
    'use strict';
    if (window.__streamShieldSyncPage) return;
    window.__streamShieldSyncPage = true;

    var SRC = 'streamshield-sync';
    // The last in-page navigation: its address, its page data and (a video page) its player response.
    var lastNav = { url: '', response: null, player: null };
    var postTimer = null;

    function player() {
        return document.getElementById('movie_player') || document.querySelector('.html5-video-player');
    }

    /** The video the address names (`/watch?v=`), or ''. */
    function addressVideo() {
        if (location.pathname !== '/watch') return '';
        try {
            return new URL(location.href).searchParams.get('v') || '';
        } catch (e) {
            return '';
        }
    }

    /**
     * The player's response, else the page's first one; of these, the one for the video the
     * address names when they differ. During an ad the player's response can be the ad's. The
     * video's own response is then the page's first one (a page loaded at this address) or, for
     * a video YouTube opened inside the page (Home, search, a related video), the one its
     * navigation brought, used only when it names the address's video.
     */
    function playerResponse() {
        var p = player();
        var list = [];
        try {
            var r = p && typeof p.getPlayerResponse === 'function' ? p.getPlayerResponse() : null;
            if (r && r.videoDetails) list.push(r);
        } catch (e) {}
        var want = addressVideo();
        if (want && lastNav.player && lastNav.player.videoDetails.videoId === want) list.push(lastNav.player);
        var w = window.ytInitialPlayerResponse;
        if (w && w.videoDetails) list.push(w);
        for (var i = 0; i < list.length; i++) {
            if (want && list[i].videoDetails.videoId === want) return list[i];
        }
        return list[0] || null;
    }

    function videoInfo() {
        var r = playerResponse();
        var p = player();
        var vd = null;
        try { vd = p && typeof p.getVideoData === 'function' ? p.getVideoData() : null; } catch (e) {}
        var d = (r && r.videoDetails) || {};
        var micro = (r && r.microformat && r.microformat.playerMicroformatRenderer) || {};
        var id = d.videoId || (vd && vd.video_id) || '';
        if (!id) return null;
        // Details and the microformat belong to the response's video; the player's own data
        // can already be the next one, or an ad.
        var sameAsResponse = !vd || !vd.video_id || vd.video_id === d.videoId;
        // The player's own data describes the video reported (not an ad, not the next one).
        var vdSame = !!vd && (!vd.video_id || vd.video_id === id);
        return {
            videoId: String(id),
            title: String(d.title || (vd && vd.title) || ''),
            // Only from the response of this video id (never the player's own data), so the
            // channel is right whenever the video id is.
            channelId: d.videoId ? String(d.channelId || micro.externalChannelId || '') : '',
            channelName: String(d.author || micro.ownerChannelName || (vdSame && vd.author) || ''),
            duration: Number(d.lengthSeconds) || 0,
            live: !!(d.isLive || (vd && vd.isLive) ||
                (micro.liveBroadcastDetails && micro.liveBroadcastDetails.isLiveNow)),
            music: micro.category === 'Music',
            consistent: sameAsResponse
        };
    }

    function channelMetadata(data) {
        try {
            var m = data && data.metadata && data.metadata.channelMetadataRenderer;
            if (m && m.externalId) return m;
        } catch (e) {}
        return null;
    }

    /** Whether channel metadata belongs to the page at the current address. */
    function matchesAddress(m) {
        var path = location.pathname;
        var byId = /^\/channel\/(UC[A-Za-z0-9_-]{22})/.exec(path);
        if (byId) return m.externalId === byId[1];
        var first = (path.split('/')[1] || '').toLowerCase();
        if (!first) return false;
        var name = decodeURIComponent(first);
        var urls = [m.vanityChannelUrl, m.channelUrl].concat(m.ownerUrls || []);
        for (var i = 0; i < urls.length; i++) {
            var u = String(urls[i] || '').toLowerCase();
            try { u = decodeURIComponent(u); } catch (e) {}
            if (u && (u.endsWith('/' + name) || u.indexOf('/' + name + '/') >= 0)) return true;
        }
        return false;
    }

    function channelInfo() {
        var candidates = [];
        if (lastNav.response && lastNav.url === location.href) candidates.push({ data: lastNav.response, fresh: true });
        try {
            var browse = document.querySelectorAll('ytd-browse');
            for (var i = 0; i < browse.length; i++) {
                if (browse[i].hidden) continue;
                candidates.push({ data: browse[i].data || (browse[i].__data && browse[i].__data.data), fresh: false });
            }
        } catch (e) {}
        candidates.push({ data: window.ytInitialData, fresh: false });
        for (var j = 0; j < candidates.length; j++) {
            var m = channelMetadata(candidates[j].data);
            if (m && (candidates[j].fresh || matchesAddress(m))) {
                return { id: String(m.externalId), name: String(m.title || '') };
            }
        }
        var byPath = /^\/channel\/(UC[A-Za-z0-9_-]{22})/.exec(location.pathname);
        return byPath ? { id: byPath[1], name: '' } : null;
    }

    function loggedIn() {
        try {
            var cfg = window.ytcfg;
            var v = cfg && typeof cfg.get === 'function' ? cfg.get('LOGGED_IN') : undefined;
            if (v === undefined && cfg && cfg.data_) v = cfg.data_.LOGGED_IN;
            return typeof v === 'boolean' ? v : null;
        } catch (e) {
            return null;
        }
    }

    function state() {
        return { url: location.href, video: videoInfo(), channel: channelInfo(), loggedIn: loggedIn() };
    }

    function post() {
        postTimer = null;
        window.postMessage({ source: SRC, dir: 'from-page', type: 'state', data: state() }, location.origin);
    }

    /** Coalesces bursts of events into one message. */
    function schedulePost() {
        if (postTimer === null) postTimer = setTimeout(post, 60);
    }

    document.addEventListener('yt-navigate-finish', function (e) {
        try {
            var d = e && e.detail;
            var res = d && d.response;
            var pr = res && res.playerResponse;
            lastNav = {
                url: location.href,
                response: (res && (res.response || res)) || null,
                player: pr && pr.videoDetails && pr.videoDetails.videoId ? pr : null
            };
        } catch (err) {
            lastNav = { url: location.href, response: null, player: null };
        }
        schedulePost();
    }, true);
    ['yt-page-data-updated', 'yt-player-updated', 'yt-navigate-start'].forEach(function (type) {
        document.addEventListener(type, schedulePost, true);
    });
    // Media events do not bubble; a capturing listener on the document still sees them.
    ['loadedmetadata', 'playing', 'durationchange'].forEach(function (type) {
        document.addEventListener(type, function (e) {
            if (e.target && e.target.tagName === 'VIDEO') schedulePost();
        }, true);
    });
    window.addEventListener('popstate', schedulePost);

    window.addEventListener('message', function (e) {
        if (e.source !== window || !e.data || e.data.source !== SRC || e.data.dir !== 'to-page') return;
        var msg = e.data;
        if (msg.type === 'query') {
            schedulePost();
        } else if (msg.type === 'seek') {
            var t = Math.max(0, Number(msg.data && msg.data.t) || 0);
            var p = player();
            try {
                if (p && typeof p.seekTo === 'function') {
                    p.seekTo(t, true);
                    return;
                }
            } catch (err) {}
            var v = document.querySelector('#movie_player video, video.html5-main-video');
            if (v) v.currentTime = t;
        }
    });
})();

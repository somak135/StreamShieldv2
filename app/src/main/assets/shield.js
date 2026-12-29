/*
 * StreamShield page script for m.youtube.com / www.youtube.com.
 *
 * Injected at document start (WebViewCompat.addDocumentStartJavaScript) so the hooks are in place
 * before YouTube's own scripts run. Falls back to evaluateJavascript on older WebViews, which is
 * why everything below is idempotent.
 *
 * Responsibilities:
 *   1. Remove ad payloads from YouTube JSON (player response, feed/search/watch-next renderers) so
 *      the player never schedules an ad. This is the same technique uBlock Origin / Brave use.
 *      Covers fetch, XHR (text and responseType 'json'), JSON.parse, inline globals, and batched
 *      / wrapped responses. Also shortens YouTube's 17 s native-code timers (uBO rule).
 *   2. Fallback: if an ad still starts, mute it, press skip, fast-forward to the end, then restore.
 *   3. Cosmetic CSS for leftover ad slots; hide YouTube's "Open App" / "Sign in" buttons and
 *      m.youtube's bottom bar (the app has its own tabs); the YouTube logo opens the app's Home;
 *      close "use the app" prompts (also while the app is hidden, if one could hold playback).
 *   4. Background play: keep the page "visible" so YouTube does not pause when the app is hidden.
 *   5. Playback speed, SponsorBlock segment skipping, PiP layout, play/pause/next/previous
 *      commands (through the page's own Media Session handlers when it has them) and autoplay,
 *      also while the app is hidden (the next video is taken from the watch-next responses).
 *      YouTube Music's queues are reported to the app (the Music tab's "For you" uses them).
 *   6. Report compact playback state to the app (only when it changes), including the video's
 *      channel, length and position from the player response.
 *   7. Taps on the page's play/pause control that the page missed are applied by the app.
 *   8. Pull-down gestures (refresh / minimize) are reported to the app, which draws them.
 *   9. YouTube's Subscribe, Like and Dislike buttons work in the app (no account).
 *  10. Browse page: a short fade while YouTube swaps pages.
 *  11. Idle-callback timeouts are capped: the WebView gives YouTube's pages no idle time while
 *      a spinner turns, and YouTube's scheduler waited out 3 s timeouts to finish a video page.
 *  12. Less like a browser: no tap highlight, no text selection or dragging of links and images
 *      (text fields and the video description stay selectable), no scrollbars. Nothing unseen
 *      animates (QUIET_CSS: end-of-list spinners, the "cinematic" glow).
 *  13. Hide Shorts (config.hideShorts): Shorts shelves and items on m.youtube.com's pages.
 *  14. Original audio and titles (config.originalAudio): dubs are taken out of the player
 *      response; titles YouTube translated show the original again.
 *  15. YouTube's bot check ("Sign in to confirm you're not a bot") is reported to the app.
 *  16. A video or song the app opened inside the loaded page whose page did not arrive (its
 *      request failed, or nothing was drawn) is reported, and the app loads it instead.
 *  17. The Shorts tab (role 'shorts'): the app's Shorts first, Like / Dislike as thumbs, Save in the
 *      app's playlists, nothing that slows the swipe, Back closes YouTube's panels; Shorts tapped
 *      on video pages go to the Shorts tab while "Hide Shorts" is off.
 *  18. Video quality (config.quality, section 4): the app's choice for Wi-Fi or mobile data on
 *      m.youtube.com's videos, and the lowest while only the sound plays.
 *  19. Blocked channels and word filters (config.filters): their videos leave YouTube's lists and
 *      the Shorts feed; optionally, Shorts YouTube labels "Made with AI" are skipped.
 *  20. Synced lyrics (config.lyrics): YouTube Music's page names each song's Lyrics tab, and
 *      while the app's Lyrics sheet shows synced lyrics it reports the line playing when it
 *      changes (never while the app is hidden).
 *
 * Native side talks to this script through window.__streamShield.* and receives events through
 * window.StreamShieldBridge (an @JavascriptInterface object).
 */
(function () {
    'use strict';
    if (window.__streamShield) {
        return;
    }

    var bridge = window.StreamShieldBridge || null;

    // role: 'player' (the page that plays videos and YouTube Music), 'browse' (search results,
    // channels...; video taps there are handed to the player page and nothing plays) or 'shorts'
    // (the Shorts tab's own page, section 17; shortsQueue: the app's Shorts to show first).
    // appVisible: false while the app is in the background (the heartbeat then skips page tidying
    // and slows down; playback state is still reported for the notification and autoplay).
    // pull: what a pull-down from the top of the page does in the app: 'refresh', 'minimize'
    // (the video page shrinks to the mini-player) or 'off'. hideShorts and originalAudio are the
    // app's "Hide Shorts" and "Original audio and titles" settings (both on unless turned off).
    // appQueue: videos wait in the app's play queue, so at a video's end the app opens the next
    // one and the page holds its own autoplay back (waitForAppQueue).
    // quality: YouTube's name for the video quality chosen for the network in use ('auto': YouTube
    // chooses; section 4, "video quality").
    // filters: blocked channels and word filters, and "Skip Shorts made with AI" (section 19).
    // lyrics: "Synced lyrics" is on (section 20: onLyricsInfo for YouTube Music's songs).
    // returnDislike: "Show dislike count" is on: the counts the app hands over (setDislikes) show by
    // the Dislike button, and on video pages YouTube's own like count by Like (section 9).
    // nativeVideo: the video the app plays in its own player (the native video experiment): the
    // page keeps that video's player response without its streams (stripForNative), so its own
    // player neither plays nor downloads it; '' when none. nativePaused: a video the app's player
    // gave up while paused, loaded again by the app: kept paused here (holdHandoverPaused).
    // nativePrepare: the video this page's player prepares for the app's switch (make-before-
    // break, nativePrepare): its response keeps its streams.
    var config = { adBlock: true, bgPlay: true, speed: 1.0, pip: false, sponsorSkip: true, autoplay: true, role: 'player', appVisible: true, pull: 'off', hold: false, ask: false, hideShorts: false, originalAudio: false, appQueue: false, quality: 'auto', lyrics: false, returnDislike: false, endHold: '', nativeVideo: '', nativePaused: '', nativePrepare: '' };
    try {
        if (bridge && bridge.getConfig) {
            var initial = JSON.parse(String(bridge.getConfig()));
            for (var k in initial) {
                if (Object.prototype.hasOwnProperty.call(initial, k)) config[k] = initial[k];
            }
        }
    } catch (e) {}

    function report(method, arg) {
        try {
            if (bridge && typeof bridge[method] === 'function') bridge[method](arg);
        } catch (e) {}
    }

    // Upright full screen after a swipe below the video, which the app takes natively: the page
    // may only go full screen right after a tap, so the app arms the page
    // (armUprightFullscreen) and sends one tap. That tap stops here, before YouTube or anything
    // else sees it (these are the first listeners), and its click presses YouTube's own
    // full-screen button (enterUprightFullscreen). Trailing mouse events of the tap stop too.
    // The press waits for the click: WebView 159 (December 2026) refuses full screen asked for
    // inside the touchend ("not granted", although the tap counts as a user gesture there) and
    // grants it inside the click that follows, so the touchend only lets that click through.
    // On the phone the swipe then went full screen for a moment and slid back.
    var uprightArmedUntil = 0;
    var uprightSwallowUntil = 0;
    var uprightClickUntil = 0;
    var uprightClickFallback = 0;
    ['touchstart', 'touchmove', 'pointerdown', 'pointermove', 'pointerup', 'mousedown', 'mouseup', 'click'].forEach(function (type) {
        var trailing = type === 'mousedown' || type === 'mouseup' || type === 'click';
        window.addEventListener(type, function (e) {
            var now = Date.now();
            if (type === 'click' && e.isTrusted && now <= uprightClickUntil) {
                uprightClickUntil = 0;
                clearTimeout(uprightClickFallback);
                e.stopImmediatePropagation();
                if (e.cancelable) e.preventDefault();
                enterUprightFullscreen();
                return;
            }
            if (e.isTrusted && (now <= uprightArmedUntil || (trailing && now <= uprightSwallowUntil))) e.stopImmediatePropagation();
        }, true);
    });
    window.addEventListener('touchend', function (e) {
        if (!e.isTrusted || Date.now() > uprightArmedUntil) return;
        uprightArmedUntil = 0;
        uprightSwallowUntil = Date.now() + 350;
        uprightClickUntil = Date.now() + 350;
        // Not cancelled: that would stop the click the press waits for.
        e.stopImmediatePropagation();
        // No click came (the browser did not take it for a tap): press from here after all.
        clearTimeout(uprightClickFallback);
        uprightClickFallback = setTimeout(function () {
            if (!uprightClickUntil) return;
            uprightClickUntil = 0;
            enterUprightFullscreen();
        }, 300);
    }, { capture: true, passive: false });

    // Full screen entered or left: the page lays itself out again (its first full-screen frames
    // still show the page as it was). Reported once that is drawn, two frames later, so the app
    // can keep its still of the video over it until then (UprightTransition).
    function reportFullscreenLaidOut() {
        var on = !!(document.fullscreenElement || document.webkitFullscreenElement);
        requestAnimationFrame(function () {
            requestAnimationFrame(function () { report('onFullscreenLaidOut', on ? '1' : '0'); });
        });
    }
    document.addEventListener('fullscreenchange', reportFullscreenLaidOut);
    document.addEventListener('webkitfullscreenchange', reportFullscreenLaidOut);

    // The page's own Media Session handlers (YouTube and YouTube Music register "nexttrack" /
    // "previoustrack" for their queue and autoplay). Captured at document start so the app's
    // next/previous buttons (notification, lock screen, PiP) can trigger exactly what the page does.
    var mediaHandlers = {};
    (function hookMediaSession() {
        var ms = navigator.mediaSession;
        if (!ms || typeof ms.setActionHandler !== 'function') return;
        var nativeSet = ms.setActionHandler.bind(ms);
        try {
            ms.setActionHandler = function (action, handler) {
                mediaHandlers[action] = typeof handler === 'function' ? handler : null;
                try { return nativeSet(action, handler); } catch (e) {}
            };
        } catch (e) {}
    })();

    function mediaMetadata() {
        try {
            var m = navigator.mediaSession && navigator.mediaSession.metadata;
            return m ? { title: String(m.title || ''), artist: String(m.artist || '') } : null;
        } catch (e) {
            return null;
        }
    }

    // ---------------------------------------------------------------------------------------
    // 1. JSON ad pruning
    // ---------------------------------------------------------------------------------------
    var PLAYER_AD_KEYS = ['adPlacements', 'adSlots', 'playerAds', 'adBreakHeartbeatParams', 'adBreakParams'];
    // Renderers that only ever wrap ads in browse/search/next responses.
    var AD_RENDERER_KEYS = {
        adSlotRenderer: 1,
        promotedSparklesWebRenderer: 1,
        promotedSparklesTextSearchRenderer: 1,
        promotedVideoRenderer: 1,
        compactPromotedVideoRenderer: 1,
        compactPromotedItemRenderer: 1,
        inFeedAdLayoutRenderer: 1,
        displayAdRenderer: 1,
        searchPyvRenderer: 1,
        bannerPromoRenderer: 1,
        statementBannerRenderer: 1,
        brandVideoSingletonRenderer: 1,
        brandVideoShelfRenderer: 1,
        companionAdRenderer: 1,
        actionCompanionAdRenderer: 1,
        mealbarPromoRenderer: 1,
        adBreakServiceRenderer: 1,
        reelShelfAdRenderer: 1
    };
    var MAX_WALK_DEPTH = 40;

    function isAdItem(item) {
        if (!item || typeof item !== 'object') return false;
        for (var key in item) {
            if (AD_RENDERER_KEYS[key]) return true;
        }
        // Shorts feed: ads are ordinary reel entries flagged in their endpoint.
        var reel = item.command && item.command.reelWatchEndpoint;
        if (reel && reel.adClientParams && reel.adClientParams.isAd) return true;
        // Feed cells wrap the real renderer: {richItemRenderer: {content: {adSlotRenderer: ...}}}
        var rich = item.richItemRenderer;
        if (rich && rich.content && typeof rich.content === 'object') {
            for (var k2 in rich.content) {
                if (AD_RENDERER_KEYS[k2]) return true;
            }
        }
        // Mobile section items: {itemSectionRenderer: {contents: [{adSlotRenderer: ...}]}}
        var section = item.itemSectionRenderer;
        if (section && Array.isArray(section.contents) && section.contents.length > 0) {
            for (var i = 0; i < section.contents.length; i++) {
                if (!isAdItem(section.contents[i])) return false;
            }
            return true;
        }
        return false;
    }

    // Channel pictures. YouTube's lists give each video's channel with its picture (related
    // videos, search results: channelThumbnailWithLinkRenderer; the watched video's channel:
    // compactChannelBarViewModel). The app shows them on its own cards; they are picked up
    // during the ad walk below (no walk of their own) and reported in batches.
    var AVATAR_KEYS = { channelThumbnailWithLinkRenderer: 1, compactChannelBarViewModel: 1 };
    var AVATAR_REPORT_DELAY_MS = 2000;
    var AVATAR_SEEN_MAX = 3000;
    var CHANNEL_ID_RE = /^UC[A-Za-z0-9_-]{22}$/;
    var VIDEO_ID_RE = /^[A-Za-z0-9_-]{11}$/;
    var avatarBatch = null;
    var avatarSeen = {};
    var avatarSeenCount = 0;

    function noteAvatar(channelId, url) {
        if (typeof channelId !== 'string' || !CHANNEL_ID_RE.test(channelId) ||
            typeof url !== 'string' || url.indexOf('http') !== 0) return;
        if (avatarSeen[channelId] === url || (avatarBatch && avatarBatch[channelId])) return;
        if (!avatarBatch) {
            avatarBatch = {};
            setTimeout(flushAvatars, AVATAR_REPORT_DELAY_MS);
        }
        avatarBatch[channelId] = url;
    }

    function flushAvatars() {
        var batch = avatarBatch;
        avatarBatch = null;
        if (!batch) return;
        if (avatarSeenCount > AVATAR_SEEN_MAX) {
            avatarSeen = {};
            avatarSeenCount = 0;
        }
        for (var id in batch) {
            if (!(id in avatarSeen)) avatarSeenCount++;
            avatarSeen[id] = batch[id];
        }
        report('onChannelAvatars', JSON.stringify(batch));
    }

    // The watched video's channel bar: its picture and the first channel id in it.
    function findOwner(node, depth, found) {
        if (!node || typeof node !== 'object' || depth > 14 || (found.id && found.url)) return;
        if (Array.isArray(node)) {
            for (var i = 0; i < node.length; i++) findOwner(node[i], depth + 1, found);
            return;
        }
        if (!found.url && node.avatarViewModel && node.avatarViewModel.image) {
            var sources = node.avatarViewModel.image.sources;
            if (sources && sources[0] && sources[0].url) found.url = String(sources[0].url);
        }
        if (!found.id && typeof node.browseId === 'string' && CHANNEL_ID_RE.test(node.browseId)) found.id = node.browseId;
        for (var key in node) {
            var value = node[key];
            if (value && typeof value === 'object') findOwner(value, depth + 1, found);
        }
    }

    function noteAvatarRenderer(key, value) {
        if (key === 'channelThumbnailWithLinkRenderer') {
            var thumbs = value.thumbnail && value.thumbnail.thumbnails;
            var browse = value.navigationEndpoint && value.navigationEndpoint.browseEndpoint;
            if (thumbs && thumbs[0] && browse) noteAvatar(browse.browseId, thumbs[0].url);
        } else {
            var found = { id: '', url: '' };
            findOwner(value, 0, found);
            noteAvatar(found.id, found.url);
        }
    }

    // Returns the number of ad entries removed.
    function stripAdRenderers(node, depth) {
        if (!node || typeof node !== 'object' || depth > MAX_WALK_DEPTH) return 0;
        var removed = 0;
        if (Array.isArray(node)) {
            for (var i = node.length - 1; i >= 0; i--) {
                if (isAdItem(node[i])) {
                    node.splice(i, 1);
                    removed++;
                } else {
                    removed += stripAdRenderers(node[i], depth + 1);
                }
            }
            return removed;
        }
        for (var key in node) {
            if (!Object.prototype.hasOwnProperty.call(node, key)) continue;
            var value = node[key];
            if (value && typeof value === 'object') {
                if (AVATAR_KEYS[key]) {
                    try { noteAvatarRenderer(key, value); } catch (e) {}
                } else if (key === 'browseEndpoint') {
                    noteHandleChannel(value);
                }
                if (AD_RENDERER_KEYS[key]) {
                    delete node[key];
                    removed++;
                } else {
                    removed += stripAdRenderers(value, depth + 1);
                }
            }
        }
        return removed;
    }

    // Removed but not counted as a blocked ad: every Short's player response carries heartbeat
    // parameters, also when no ad was scheduled (seen December 2026), and each Short then counted
    // as an ad blocked.
    var PLAYER_AD_UNCOUNTED = { adBreakHeartbeatParams: 1 };

    function stripPlayerAds(obj) {
        if (!obj || typeof obj !== 'object') return 0;
        var removed = 0;
        for (var i = 0; i < PLAYER_AD_KEYS.length; i++) {
            var key = PLAYER_AD_KEYS[i];
            if (Object.prototype.hasOwnProperty.call(obj, key)) {
                if (!PLAYER_AD_UNCOUNTED[key] && (Array.isArray(obj[key]) ? obj[key].length > 0 : !!obj[key])) removed++;
                delete obj[key];
            }
        }
        // Anti-adblock enforcement dialog ("Ad blockers are not allowed on YouTube").
        var aux = obj.auxiliaryUi;
        if (aux && aux.messageRenderers && aux.messageRenderers.enforcementMessageViewModel) {
            delete aux.messageRenderers.enforcementMessageViewModel;
        }
        // "Get the best experience - Watch in YouTube app" dialog (uBO annoyances filter prunes
        // the same key). Not an ad, so not counted.
        if (aux && aux.messageRenderers && aux.messageRenderers.upsellDialogRenderer) {
            delete aux.messageRenderers.upsellDialogRenderer;
        }
        return removed;
    }

    // "Get the best experience - Watch in YouTube app" as a dialog command in the Shorts page's
    // sequence answers (bkaEnforcementMessageViewModel, December 2026). It paused the Short and
    // made the page ignore taps until closed, which the page tidy did only on its next heartbeat.
    // Not an ad, so not counted; independent of ad blocking (it is a prompt, like those closed
    // by dismissAppUpsell).
    var RESPONSE_ACTION_KEYS = ['onResponseReceivedActions', 'onResponseReceivedCommands', 'onResponseReceivedEndpoints'];
    var appDialogsDropped = 0;

    function dropAppDialogs(obj) {
        for (var k = 0; k < RESPONSE_ACTION_KEYS.length; k++) {
            var list = obj[RESPONSE_ACTION_KEYS[k]];
            if (!Array.isArray(list)) continue;
            for (var i = list.length - 1; i >= 0; i--) {
                var dialog = list[i] && list[i].showDialogCommand;
                if (dialog && JSON.stringify(dialog).indexOf('bkaEnforcementMessageViewModel') !== -1) {
                    list.splice(i, 1);
                    appDialogsDropped++;
                }
            }
        }
    }

    // YouTube Music's song menus (the song screen's ⋮ and the queue's songs, all from the same
    // answers) offer "Add to liked songs" ("Remove from liked songs" once toggled), which signed
    // out only asks to sign in. The app keeps likes itself (the song screen's thumb, section 9),
    // so the item leaves the menus' data before YouTube Music reads it. Found by its icons, not
    // its words (YouTube Music speaks the account's language): a toggleMenuServiceItemRenderer
    // with defaultIcon FAVORITE / toggledIcon UNFAVORITE (live site, 2026-12-25).
    // "Report" (a menuServiceItemRenderer with the FLAG icon) only asks to sign in there too
    // ("Sign in to report inappropriate content"), so it leaves the menus as well, but only while
    // its answer is that sign-in prompt. "Save to playlist" (icon ADD_TO_PLAYLIST) is taken over
    // instead (musicSaveItemAt): each such item of a song's menu gets the song it is for
    // (`ssSong`: id, title, artist, channel, length, from the menu's own row and its Play next
    // item), and a tap opens the app's own playlist sheet (onSaveVideo). The menus' other items
    // that ask to sign in (Subscribe, Save to library) stay.
    // Up next's "Save" chip (the queue header's buttons: a chipCloudChipRenderer, icon
    // ADD_TO_PLAYLIST, whose navigationEndpoint is a sign-in modal next to
    // saveQueueToPlaylistCommand; live site, 2026-12-26) only asks to sign in on every queue
    // (radios, the app's temporary lists), so a header button leaves while its endpoint leads to
    // a sign-in button; signed in it would lead elsewhere and stay.
    var LIKED_SONGS_ICONS = { FAVORITE: true, UNFAVORITE: true };
    // Large parts of an answer that never hold a menu.
    var NO_MENU_KEYS = { responseContext: true, streamingData: true, playerConfig: true, storyboards: true, captions: true,
        playbackTracking: true, frameworkUpdates: true, heartbeatParams: true, attestation: true, trackingParams: true };
    var likedSongsItemsDropped = 0;
    var reportItemsDropped = 0;
    var queueSaveChipsDropped = 0;
    var saveItemsMarked = 0;
    var DURATION_TEXT = /^\d{1,2}(:\d{2}){1,2}$/;

    function isLikedSongsItem(item) {
        var t = item && item.toggleMenuServiceItemRenderer;
        if (!t) return false;
        return !!((t.defaultIcon && LIKED_SONGS_ICONS[t.defaultIcon.iconType]) || (t.toggledIcon && LIKED_SONGS_ICONS[t.toggledIcon.iconType]));
    }

    // "Report" that only asks to sign in (FLAG icon; its endpoint leads to a sign-in button).
    function isSignInReportItem(item) {
        var r = item && (item.menuServiceItemRenderer || item.menuNavigationItemRenderer);
        if (!r || !r.icon || r.icon.iconType !== 'FLAG') return false;
        try { return JSON.stringify(r.serviceEndpoint || r.navigationEndpoint || {}).indexOf('signInEndpoint') !== -1; } catch (e) { return false; }
    }

    // Up next's header buttons that only ask to sign in (its "Save" chip).
    function tidyQueueHeader(header) {
        var buttons = header && header.buttons;
        if (!Array.isArray(buttons)) return;
        for (var i = buttons.length - 1; i >= 0; i--) {
            var b = buttons[i];
            var r = b && (b.chipCloudChipRenderer || b.buttonRenderer);
            if (!r) continue;
            var asks = false;
            try { asks = JSON.stringify(r.navigationEndpoint || r.command || r.serviceEndpoint || {}).indexOf('signInEndpoint') !== -1; } catch (e) {}
            if (!asks) continue;
            buttons.splice(i, 1);
            queueSaveChipsDropped++;
        }
    }

    function saveItemOf(item) {
        var r = item && item.menuNavigationItemRenderer;
        return r && r.icon && r.icon.iconType === 'ADD_TO_PLAYLIST' ? r : null;
    }

    // The song a menu is for, from its own items: Play next / Add to queue name it
    // (queueAddEndpoint.queueTarget.videoId; an album's or a playlist's names a playlist instead),
    // else Start mix (watchEndpoint.videoId); Go to artist names the artist's channel.
    function songOfMenuItems(items) {
        var id = '';
        var channelId = '';
        for (var i = 0; i < items.length; i++) {
            var r = items[i] && (items[i].menuServiceItemRenderer || items[i].menuNavigationItemRenderer);
            if (!r) continue;
            var qa = r.serviceEndpoint && r.serviceEndpoint.queueAddEndpoint;
            var target = qa && qa.queueTarget;
            if (!id && target && typeof target.videoId === 'string') id = target.videoId;
            var we = r.navigationEndpoint && r.navigationEndpoint.watchEndpoint;
            if (!id && r.icon && r.icon.iconType === 'MIX' && we && typeof we.videoId === 'string') id = we.videoId;
            var be = r.navigationEndpoint && r.navigationEndpoint.browseEndpoint;
            if (!channelId && r.icon && r.icon.iconType === 'ARTIST' && be && CHANNEL_ID_RE.test(be.browseId || '')) channelId = be.browseId;
        }
        return VIDEO_ID_RE.test(id) ? { id: id, title: '', artist: '', channelId: channelId, dur: 0 } : null;
    }

    function columnRuns(owner, i) {
        var c = owner.flexColumns && owner.flexColumns[i];
        var t = c && c.musicResponsiveListItemFlexColumnRenderer && c.musicResponsiveListItemFlexColumnRenderer.text;
        return (t && Array.isArray(t.runs)) ? t.runs : [];
    }

    function artistRunOf(runs) {
        for (var r = 0; r < runs.length; r++) {
            var be = runs[r] && runs[r].navigationEndpoint && runs[r].navigationEndpoint.browseEndpoint;
            if (be && CHANNEL_ID_RE.test(be.browseId || '')) return { name: runs[r].text || '', id: be.browseId };
        }
        return null;
    }

    // Title, artist and length of the row a menu belongs to: a queue song
    // (playlistPanelVideoRenderer), a list row (musicResponsiveListItemRenderer) or a tile
    // (musicTwoRowItemRenderer). Read from the renderers' fields, never from words.
    function fillSongFromOwner(song, owner) {
        if (!owner || typeof owner !== 'object') return;
        if (owner.title && !owner.flexColumns) {
            song.title = runsText(owner.title);
            var by = artistRunOf((owner.shortBylineText && owner.shortBylineText.runs) || []) ||
                artistRunOf((owner.longBylineText && owner.longBylineText.runs) || []) ||
                artistRunOf((owner.subtitle && owner.subtitle.runs) || []);
            song.artist = by ? by.name : (runsText(owner.shortBylineText) || runsText(owner.longBylineText).split(' \u2022 ')[0]);
            // The artist named in the row (its link), over Go to artist's channel: name and id agree.
            if (by) song.channelId = by.id;
            song.dur = durationSeconds(runsText(owner.lengthText));
            return;
        }
        if (owner.flexColumns) {
            song.title = columnRuns(owner, 0).map(function (r) { return (r && r.text) || ''; }).join('');
            var runs = columnRuns(owner, 1);
            var artist = artistRunOf(runs);
            if (artist) {
                song.artist = artist.name;
                song.channelId = artist.id;
            }
            var cols = (owner.fixedColumns || []).map(function (c) {
                var f = c && c.musicResponsiveListItemFixedColumnRenderer;
                return f && f.text ? runsText(f.text) : '';
            });
            var texts = runs.map(function (r) { return (r && r.text) || ''; }).concat(cols);
            for (var t = 0; t < texts.length; t++) {
                if (DURATION_TEXT.test(texts[t].trim())) { song.dur = durationSeconds(texts[t]); break; }
            }
        }
    }

    function tidyMusicMenu(items, owner) {
        var save = null;
        for (var i = items.length - 1; i >= 0; i--) {
            if (isLikedSongsItem(items[i])) {
                items.splice(i, 1);
                likedSongsItemsDropped++;
            } else if (isSignInReportItem(items[i])) {
                items.splice(i, 1);
                reportItemsDropped++;
            } else if (!save) {
                save = saveItemOf(items[i]);
            }
        }
        if (!save) return;
        var song = songOfMenuItems(items);
        if (!song) return;
        fillSongFromOwner(song, owner);
        save.ssSong = song;
        saveItemsMarked++;
    }

    // [owner]: the object whose `menu` this node is (the row the menu belongs to), if any.
    function dropLikedSongsItems(node, depth, owner) {
        if (!node || typeof node !== 'object' || depth > 48) return;
        if (Array.isArray(node)) {
            for (var a = 0; a < node.length; a++) {
                if (node[a] && typeof node[a] === 'object') dropLikedSongsItems(node[a], depth + 1, null);
            }
            return;
        }
        var items = node.menuRenderer && node.menuRenderer.items;
        if (Array.isArray(items)) tidyMusicMenu(items, owner);
        if (node.musicQueueHeaderRenderer) tidyQueueHeader(node.musicQueueHeaderRenderer);
        for (var key in node) {
            if (NO_MENU_KEYS[key] || !Object.prototype.hasOwnProperty.call(node, key)) continue;
            var value = node[key];
            if (value && typeof value === 'object') dropLikedSongsItems(value, depth + 1, key === 'menu' ? node : null);
        }
    }

    var prunedObjects = typeof WeakSet === 'function' ? new WeakSet() : null;

    function isPlayerResponse(obj) {
        return !!obj && typeof obj === 'object' && !Array.isArray(obj) &&
            ('playabilityStatus' in obj || 'streamingData' in obj || 'videoDetails' in obj);
    }

    // Responses nested in a wrapper: www's /watch?pbj=1 items and m.youtube's in-app navigation
    // return {playerResponse: {...}, response: {...}} (the watch page's player + up-next data).
    var WRAPPER_KEYS = ['playerResponse', 'response', 'watchNextResponse'];

    function wrappedResponses(obj) {
        var found = [];
        for (var i = 0; i < WRAPPER_KEYS.length; i++) {
            var inner = obj[WRAPPER_KEYS[i]];
            if (inner && typeof inner === 'object' && !Array.isArray(inner) &&
                (isPlayerResponse(inner) || 'responseContext' in inner)) {
                found.push(inner);
            }
        }
        return found;
    }

    // Prunes a parsed YouTube InnerTube response in place. Only touches objects that look like
    // YouTube responses so unrelated JSON is never walked. Batched responses are arrays of such
    // objects (or of wrappers); each element is pruned.
    function pruneResponse(obj) {
        if (!config.adBlock || !obj || typeof obj !== 'object') return obj;
        if (Array.isArray(obj)) {
            for (var a = 0; a < obj.length && a < 16; a++) {
                var item = obj[a];
                if (item && typeof item === 'object' && !Array.isArray(item)) pruneResponse(item);
            }
            return obj;
        }
        if (prunedObjects && prunedObjects.has(obj)) return obj;
        var looksLikePlayer = isPlayerResponse(obj);
        var inner = looksLikePlayer ? [] : wrappedResponses(obj);
        if (!looksLikePlayer && !('responseContext' in obj) && inner.length === 0) return obj;
        if (prunedObjects) prunedObjects.add(obj);

        // Player ads first (also from wrapped player responses), so the renderer walk below has
        // less to visit.
        var adsRemoved = stripPlayerAds(obj);
        for (var i = 0; i < inner.length; i++) {
            if (isPlayerResponse(inner[i])) adsRemoved += stripPlayerAds(inner[i]);
            if (prunedObjects) prunedObjects.add(inner[i]);
        }
        if (!looksLikePlayer) {
            adsRemoved += stripAdRenderers(obj, 0);
        }
        if (adsRemoved > 0) {
            diag.pruned += adsRemoved;
            sinceTap.pruned += adsRemoved;
            report('onAdBlocked', 'prune');
        }
        return obj;
    }

    // Metadata of the current video from the player response (videoDetails + microformat), so the
    // app can show channel, length and views without scraping the page. Independent of ad-block.
    // `details` is the last player response seen; the last few are also kept by video id
    // (detailsFor): the Shorts page fetches the next Short's player response while one plays, and
    // with only the last one the Short on screen lost its channel (Subscribe sent no channel id).
    var details = null;
    var DETAILS_KEPT = 8;
    var detailsById = Object.create(null);
    var detailsOrder = [];

    function detailsFor(id) {
        if (!id) return null;
        if (details && details.videoId === id) return details;
        return detailsById[id] || null;
    }
    // The channel page being shown (channel id, name, path), from YouTube's own page data; used
    // by the Subscribe button (section 7).
    var pageChannel = null;

    function noteChannel(obj) {
        var m = obj.metadata && obj.metadata.channelMetadataRenderer;
        if (!m && obj.response && obj.response.metadata) m = obj.response.metadata.channelMetadataRenderer;
        if (!m || !m.externalId) return;
        var id = String(m.externalId);
        pageChannel = {
            id: id,
            name: String(m.title || ''),
            path: channelPath(String(m.vanityChannelUrl || '')) || '/channel/' + id
        };
    }

    // YouTube's player pauses itself in the PiP window, on every progress update (about four
    // times a second), unless the video is "backgroundable", which YouTube's server marks only for
    // Premium accounts (playabilityStatus.backgroundability; read in the player script on
    // 2026-12-21). The pause guard (section 4) kept such videos playing, but every refused pause
    // left the player believing it was paused: after PiP its controls showed "paused" over a
    // playing video (reported from a phone). Marking every video backgroundable stops those
    // pauses where they start. Not tied to ad blocking: background play is the app's own feature.
    function allowBackgroundPlay(pr) {
        var ps = pr && pr.playabilityStatus;
        if (!ps || typeof ps !== 'object') return;
        ps.backgroundability = { backgroundabilityRenderer: { backgroundable: true } };
    }

    // ---- The native video player experiment (config.nativeVideo; the app's nativeplayer/) ----
    // The app plays config.nativeVideo in its own player, laid over this page's video area, and
    // this page shows everything else (title, buttons, description, comments, related videos).
    // So the page's own player must neither play nor download that video: its player response
    // loses its streams (streamingData) and its ad entries, nothing else; the page's play() is
    // not refused (refusing play() on m.youtube once came with a ~30 s black start screen, AGENTS
    // "Feed previews"). A stream that is live now keeps its streams (the app falls back on live
    // streams). If the app's player cannot play after all, it clears config.nativeVideo and calls
    // nativeFallback, which has the page's player load the video again, with its streams, at the
    // same point (loadVideoById fetches the player response again).
    // ids: stripped here (id -> when); letGo: let go by the app (id -> the point, s); away: the
    // address has named another video since it was let go; openT: the t= of the app's own open of
    // it (-1: none); back: the video the page's history (popstate) has just gone back to.
    var nativeStrip = { count: 0, fallbacks: 0, revived: 0, resumed: 0, pulledBack: 0, userSought: 0, last: '', ids: Object.create(null), letGo: Object.create(null),
        away: Object.create(null), openT: Object.create(null), back: '' };
    var NATIVE_STRIPS_KEPT = 8;

    function forgetNativeMarks(id) {
        delete nativeStrip.ids[id];
        delete nativeStrip.letGo[id];
        delete nativeStrip.away[id];
        delete nativeStrip.openT[id];
        if (nativeStrip.back === id) nativeStrip.back = '';
    }

    // The address changed (pushState / replaceState; [pop]: the page's history, Back): a video let
    // go is "away" once another video is shown, and one shown again by popstate after that is
    // "back". Only such a video is revived or continued at its let-go point (review of round 2,
    // page-1 and page-4): while the app replaces the page the old one still shows the video, and
    // the page's own taps and autoplay start a video as YouTube does.
    function noteNativeAddress(pop) {
        var cur = currentVideoId();
        for (var id in nativeStrip.letGo) {
            if (id !== cur) nativeStrip.away[id] = true;
        }
        nativeStrip.back = pop && cur && (cur in nativeStrip.letGo) && nativeStrip.away[cur] ? cur : '';
    }

    // The app's own player shows the video this page shows (its player has no streams for it).
    function nativeShown() {
        return !!config.nativeVideo && config.nativeVideo === currentVideoId();
    }

    // A response of a video stripped here before that now keeps its streams (YouTube fetched it
    // again after the app let it go): this page's player has it whole, nothing to revive. But it
    // starts it from 0:00 (Back to a video played natively, then left for one tapped in the page:
    // the 4702 test, 27 Dec 2026), so a video the app let go continues where the app left it, as
    // a video tapped in the page does (pendingSeek once its media has loaded). Only when the page
    // went back to it (popstate: noteNativeAddress); a tap on it in the page, its autoplay or an
    // open by the app start it as they would have. Not when the address names a time of its own:
    // a t= other than the app's own open's (openT; the app's resume point stays in the address
    // after an in-page open, review of round 2, life-2).
    function noteNativeKept(pr, vd) {
        var id = String(vd.videoId || '');
        if (!id || !nativeStrip.ids[id] || config.nativeVideo === id || !pr.streamingData) return;
        var at = nativeStrip.letGo[id] || 0;
        var back = nativeStrip.back === id && currentVideoId() === id;
        var openT = id in nativeStrip.openT ? nativeStrip.openT[id] : -1;
        forgetNativeMarks(id);
        if (at <= 0 || !back) return;
        var own = ownStartSeconds();
        if (own >= 0 && own !== openT) return;
        var now = Date.now();
        pendingSeek = { id: id, pos: at, until: now + RESUME_WAIT_MS, since: now, afterLoad: true };
        nativeStrip.resumed++;
        resumeGuard = null;
        resumeHush = { id: id, pos: at, start: own >= 0 ? own : 0, since: now, until: now + RESUME_WAIT_MS, video: null,
            wasMuted: false, pulledBack: false };
        applyPendingSeek();
    }

    // Back to a video the app played natively: YouTube's own start (the address's t=, the app's
    // open's time) played a few seconds before the seek to where the app left it landed, an
    // audible replay (final check of 28 Dec 2026). So its sound is held off from when the element
    // holds the video until it plays at that point (the seek checked again at 'playing' and
    // landed), at most RESUME_WAIT_MS; then put back as it was (not if the user muted meanwhile).
    // Muted once, never re-asserted; the unmute of section 4 leaves it alone meanwhile.
    // Final review of 28 Dec 2026: put back means sound for a video YouTube had started muted (its
    // muted autoplay: section 4's unmute, ensureSound, decides), a SponsorBlock mute part at the
    // point keeps its muting (and puts the sound back at its end), and a seek of the user's own
    // during the hush (a touch just before) ends it at once, at the user's place. YouTube's own
    // start can also come after the seek has landed (the 'playing' recheck cleared pendingSeek):
    // for RESUME_GUARD_MS a seek to the address's start time that no touch asked for is muted and
    // pulled back to the point once (resumeGuard, noteResumeSeek).
    var resumeHush = null;
    var resumeGuard = null;
    var RESUME_GUARD_MS = 5000;
    function updateResumeHush(video) {
        var h = resumeHush;
        if (!h) return;
        video = video || findVideo();
        var now = Date.now();
        var here = currentVideoId() === h.id;
        if (now > h.until || !here) { endResumeHush(); return; }
        if (!video) return;
        if (!h.video) {
            // Only once the element holds that video (not the one the page is leaving).
            if (!(lastLoadAt > h.since || holdsVideo(video, h.id))) return;
            h.video = video;
            h.wasMuted = !!video.muted;
            try { video.muted = true; } catch (e) {}
            return;
        }
        var landed = !video.seeking && !(pendingSeek && pendingSeek.id === h.id) &&
            Math.abs((video.currentTime || 0) - h.pos) <= SEEK_RECHECK_S;
        if (landed) endResumeHush(true);
    }

    // [landed]: it plays at the point (not a timeout, another video or the user's seek): YouTube's
    // own start is watched for a little longer (resumeGuard), once.
    function endResumeHush(landed) {
        var h = resumeHush;
        resumeHush = null;
        if (!h || !h.video) return;
        if (landed === true && !h.pulledBack) {
            resumeGuard = { id: h.id, pos: h.pos, start: h.start, since: h.since, until: Date.now() + RESUME_GUARD_MS, wasMuted: h.wasMuted };
        }
        if (userMuted) return;
        // A SponsorBlock mute part at the point: muted by the part now, which puts the sound back
        // as it was before the hush when it ends.
        if (sponsorMute) { sponsorMute.wasMuted = h.wasMuted; return; }
        // Started muted by YouTube (no tap in the page): the usual unmute, as for any video.
        if (h.wasMuted) { ensureSound(h.video); return; }
        try { h.video.muted = false; } catch (e) {}
    }

    // A seek starts ('seeking') while the hush or its guard is on.
    function noteResumeSeek(video) {
        var now = Date.now();
        var touched = now - lastPointerAt < NATIVE_TOUCH_SEEK_MS;
        var h = resumeHush;
        if (h) {
            if (!touched || !h.video || h.video !== video) return;
            // The page's own seek to the point (applyPendingSeek) is not the user's.
            if (Math.abs((video.currentTime || 0) - h.pos) <= SEEK_RECHECK_S) return;
            // The user's own seek: their place, with sound, not pulled back to the point.
            if (pendingSeek && pendingSeek.id === h.id) pendingSeek = null;
            nativeStrip.userSought++;
            endResumeHush(false);
            return;
        }
        var g = resumeGuard;
        if (!g) return;
        if (now > g.until || currentVideoId() !== g.id || touched) { resumeGuard = null; return; }
        var t = video.currentTime || 0;
        if (Math.abs(t - g.start) > SEEK_RECHECK_S || Math.abs(t - g.pos) <= SEEK_RECHECK_S) return;
        // YouTube's own start, late: silent again, back to the point, and the sound back once it
        // plays there (no second guard).
        resumeGuard = null;
        nativeStrip.pulledBack++;
        resumeHush = { id: g.id, pos: g.pos, start: g.start, since: g.since, until: now + RESUME_WAIT_MS, video: video,
            wasMuted: g.wasMuted, pulledBack: true };
        try { video.muted = true; } catch (e) {}
        try { video.currentTime = g.pos; } catch (e) {}
    }

    // The address's own start time (t= / start=, linkStartSeconds), -1 when it names none.
    function ownStartSeconds() {
        var raw = null;
        try {
            var u = new URL(location.href);
            raw = u.searchParams.get('t');
            if (raw == null) raw = u.searchParams.get('start');
        } catch (e) {}
        return raw == null ? -1 : linkStartSeconds(raw);
    }

    // The app's player let the video go without a fallback (another video opened, one tapped in
    // this page) at startSec (0 for an ended video); openT: the t= the app opened it with (-1:
    // none). Should this page leave it and show it again, reviveStripped plays it from there.
    function nativeLetGo(id, startSec, openT) {
        id = String(id || '');
        if (nativeTake.id === id) nativeTake.id = '';
        if (!id || !nativeStrip.ids[id]) return 'no';
        nativeStrip.letGo[id] = Math.max(0, Number(startSec) || 0);
        var t = Number(openT);
        nativeStrip.openT[id] = isFinite(t) && t >= 0 ? Math.floor(t) : -1;
        // Already away when the page moved on by itself; still shown when the app opens another
        // video (in this page or by loading another).
        if (currentVideoId() !== id) nativeStrip.away[id] = true;
        else delete nativeStrip.away[id];
        return 'ok';
    }

    // A video the app played natively and let go keeps its stripped response in YouTube's page
    // cache: shown again by Back or the page's own history (no new player response comes), this
    // page's player would show its error and play nothing. After NATIVE_REVIVE_WAIT_MS on it
    // without a fresh response (which keeps its streams: noteNativeKept), the player loads it
    // again, with its streams, where the app left it. Runs on the heartbeat (player page). Only a
    // video the app let go (nativeLetGo; one it gave up is the app's to hand over: nativeFallback,
    // also while that waits for the network, page-3) that the page left and came back to (away):
    // while the app loads another page, the old one, still on the video, is left alone (page-1).
    var NATIVE_REVIVE_WAIT_MS = 1200;
    var nativeRevive = { id: '', since: 0, last: '' };
    function reviveStripped() {
        var id = currentVideoId();
        if (!id || isMusicSite() || !nativeStrip.ids[id] || config.nativeVideo === id ||
            !(id in nativeStrip.letGo) || !nativeStrip.away[id]) {
            nativeRevive.id = '';
            return '';
        }
        var now = Date.now();
        if (nativeRevive.id !== id) {
            nativeRevive.id = id;
            nativeRevive.since = now;
            return 'waiting';
        }
        if (now - nativeRevive.since < NATIVE_REVIVE_WAIT_MS) return 'waiting';
        var player = hookedPlayer || findPlayer();
        if (!player || typeof player.loadVideoById !== 'function') return 'no player';
        var at = nativeStrip.letGo[id] || 0;
        forgetNativeMarks(id);
        nativeRevive.id = '';
        try {
            player.loadVideoById({ videoId: id, startSeconds: at });
        } catch (e) {
            return 'failed';
        }
        nativeStrip.revived++;
        nativeRevive.last = id;
        return 'ok';
    }

    // The app's native player takes over the video this page's own player has (the app opened
    // that very video again from its lists; the owner's request of 28 Dec 2026): its time is
    // answered, the page's video paused, and its player loads it again, whose response is then
    // stripped as for any native video. Until the app's config names it (sent right after the
    // answer; at most NATIVE_TAKE_MS) nativeTake.id marks it for stripForNative, so a config sent
    // meanwhile cannot let that response keep its streams (two sounds). JSON: s 'ok' (t: its time,
    // s; d: its length, s; e: ended), 'gone' (another video shown), 'live' or 'no' (no player).
    var nativeTake = { id: '', until: 0, count: 0 };
    var NATIVE_TAKE_MS = 5000;
    function nativeTakeOver(id) {
        id = String(id || '');
        var out = { s: 'no', t: 0, d: 0, e: false };
        if (!id || isMusicSite() || currentVideoId() !== id) {
            out.s = 'gone';
            return JSON.stringify(out);
        }
        var d = detailsFor(id);
        if (d && d.isLive) {
            out.s = 'live';
            return JSON.stringify(out);
        }
        // Asked again for the video being taken over (the app dropped the first answer: a second
        // tap on the same row came first): the first answer's time, not the player's, which is
        // now reloading the video without streams (review of the native polish, finding 3).
        if (takingOver(id) && nativeTake.out) {
            nativeTake.until = Date.now() + NATIVE_TAKE_MS;
            config.nativeVideo = id;
            return JSON.stringify(nativeTake.out);
        }
        var player = hookedPlayer || findPlayer();
        if (!player || typeof player.loadVideoById !== 'function') return JSON.stringify(out);
        var v = findVideo();
        var media = !!v && !adActive && holdsVideo(v, id);
        var t = 0;
        // The player's own time (the video's, also during an ad), else the element's.
        try { if (typeof player.getCurrentTime === 'function') t = Number(player.getCurrentTime()) || 0; } catch (e) {}
        if (!t && media) t = v.currentTime || 0;
        out.t = Math.max(0, t);
        out.d = media && isFinite(v.duration) ? v.duration : Number(d && d.lengthSeconds) || 0;
        out.e = media && !!v.ended;
        nativeTake = { id: id, until: Date.now() + NATIVE_TAKE_MS, count: nativeTake.count + 1 };
        config.nativeVideo = id;
        if (v && !v.paused) pauseVideo(v);
        try {
            player.loadVideoById({ videoId: id, startSeconds: Math.floor(out.t) });
        } catch (e) {
            nativeTake.id = '';
            config.nativeVideo = '';
            out.s = 'no';
            return JSON.stringify(out);
        }
        out.s = 'ok';
        nativeTake.out = out;
        return JSON.stringify(out);
    }

    // The take-over's mark for [id] still holds (see nativeTakeOver).
    function takingOver(id) {
        if (!nativeTake.id) return false;
        if (Date.now() > nativeTake.until) {
            nativeTake.id = '';
            return false;
        }
        return nativeTake.id === id;
    }

    function stripForNative(pr, vd) {
        var id = String(vd.videoId || '');
        if (!(config.nativeVideo && id === config.nativeVideo) && !takingOver(id)) return false;
        if (vd.isLive) return false;
        // Prepared for the app's switch (make-before-break, nativePrepare): its streams stay. Only
        // this page's own preparing counts: a page that replaced it while the app prepared
        // (config.nativePrepare still names the video) has no hold or mute, and YouTube's start
        // with sound would have played beside the app's player (review of release-final, 3).
        if (nativePrep.id === id) return false;
        if (!pr.streamingData && !pr.adSlots && !pr.playerAds) return false;
        // How long YouTube would hold this video's bytes back after a fresh answer (a scheduled
        // pre-roll): the app's lead when the page prepares it later (nativePrerollWait).
        try { noteNativeWait(id, prerollWaitMs(pr)); } catch (e) {}
        delete pr.streamingData;
        delete pr.adSlots;
        delete pr.playerAds;
        delete pr.adPlacements;
        // Native again: its old marks go, and it moves to the end, so the least recently stripped
        // is the one forgotten (review of round 2, page-5: a video stripped again kept its first
        // place and could be forgotten while it was the newest).
        forgetNativeMarks(id);
        var kept = Object.keys(nativeStrip.ids);
        if (kept.length >= NATIVE_STRIPS_KEPT) forgetNativeMarks(kept[0]);
        nativeStrip.ids[id] = Date.now();
        nativeStrip.count++;
        nativeStrip.last = id;
        return true;
    }

    // The app's player gave the video up: the page's own player plays it from startSec.
    // 'ok': loading; 'later': this page never stripped it (its response still comes, whole);
    // 'gone': the page shows another video now; 'no': no player to ask (the app loads the page).
    // The page's player then starts at startSec even if YouTube's own start goes elsewhere
    // (pendingSeek; a handover once played from 0:02 instead of 3:07), and the app looks at it
    // (nativeHandoverState) until it plays there. [play] false (the app's video was paused, or its
    // mini-player closed): it stays paused here (review of round 2, life-1 / page-2:
    // loadVideoById starts playback by itself): userPaused, and YouTube's own start is paused
    // (holdHandoverPaused) until the user plays.
    function nativeFallback(id, startSec, play) {
        id = String(id || '');
        if (!id) return 'no';
        // Prepared here already (make-before-break) and handed over the old way after all: it
        // plays (or stays paused) from startSec, nothing is loaded again.
        if (nativePrep.id === id && currentVideoId() === id && nativeSwitch(id, startSec, play) === 'ok') return 'ok';
        if (config.nativeVideo === id) config.nativeVideo = '';
        // A take-over's mark must not strip the response that brings its streams back.
        if (nativeTake.id === id) nativeTake.id = '';
        var at = Math.max(0, Number(startSec) || 0);
        var paused = play === false;
        // A preparing called off offline whose copy never got its media (the hand-over tester,
        // 28 Dec 2026: 'later' left it to YouTube's own retry, sound 26 s after the network came
        // back instead of ~5 s): loaded at the point as a stripped video is.
        var calledOff = nativeCalledOff === id;
        if (calledOff) nativeCalledOff = '';
        var reload = calledOff && currentVideoId() === id && !copyHasMedia(id);
        if (!nativeStrip.ids[id] && !reload) {
            if (currentVideoId() === id) {
                handoverStarts(id, at);
                if (paused) keepHandoverPaused(id);
                else if (nativeHold.id === id) {
                    // Held paused by a preparing the app called off (nativePrepareCancel): it
                    // has its streams here already, and plays now.
                    endHandoverPaused();
                    userPaused = false;
                    var held = findVideo();
                    if (held && held.paused && holdsVideo(held, id)) resumeVideo(held);
                }
            }
            return 'later';
        }
        if (currentVideoId() !== id) return 'gone';
        var player = hookedPlayer || findPlayer();
        if (!player || typeof player.loadVideoById !== 'function') return 'no';
        forgetNativeMarks(id);
        if (paused) keepHandoverPaused(id);
        else {
            userPaused = false;
            // (A hold left by a preparing called off must not pause this start.)
            if (nativeHold.id === id) endHandoverPaused();
        }
        try {
            player.loadVideoById({ videoId: id, startSeconds: at });
        } catch (e) {
            return 'no';
        }
        handoverStarts(id, at);
        nativeStrip.fallbacks++;
        if (reload) nativeCalledOffLoads++;
        // A first frame this page drew of the video earlier (before a take-over, or a stale one
        // during an in-page open; only the page's own requestVideoFrameCallback sets it) is not
        // the new player's: forgotten, so the next first-frame report is (the app holds the
        // native picture's last frame until then).
        if (frameShownFor === id) {
            frameShownFor = '';
            reportState(true);
        }
        return 'ok';
    }

    // The page's own <video> holds [id]'s media (its metadata at least) and YouTube shows no error.
    function copyHasMedia(id) {
        var v = findVideo();
        return !!v && !adActive && v.readyState >= 1 && holdsVideo(v, id) && !playerErrorShown();
    }

    // ---- Make-before-break (the app's NativeSwitchRule; the fallback audit of 28 Dec 2026, A) ----
    // The app's player breaks with media left to play (a refused address, limited addresses, a
    // bot check met by a renewal, a failed caption fetch, the experiment switched off): it plays
    // on while this page's player loads the video paused and muted a little ahead (nativePrepare),
    // then the app switches once (nativeSwitch): its player stops first, this one seeks to the
    // app's position if more than NATIVE_SYNC_S away and plays, with sound. Until then the fresh
    // response keeps its streams (stripForNative), YouTube's own start is paused (the hold, with
    // no exception for touches), the sound is off (muted; section 4's unmute leaves it), and the
    // app looks at it (nativePrepareState). Never two sounds. Ready only after the app's position
    // had passed the point (a late page: a seek at the switch costs 0.5-3 s of silence, even
    // inside what is buffered), the app moves it on, still paused and muted (nativeRetarget).
    var nativePrep = { id: '', at: 0, since: 0, wasMuted: false, muted: false, count: 0, switched: 0, cancelled: 0, moves: 0, moved: 0 };
    // A preparing the app called off while its player played on (offline): the copy here may hold
    // no media of it (nativeFallback then loads it rather than wait for YouTube's own retry).
    var nativeCalledOff = '';
    var nativeCalledOffLoads = 0;
    // Paused switches to a page not ready, loaded again at the point (nativeSwitch).
    var nativeSwitchLoads = 0;
    // ... of which broken copies (YouTube's error, or no media long after the preparing began).
    var nativeSwitchBrokenLoads = 0;
    // YouTube holds a fresh answer's bytes back at most PREROLL_MAX_WAIT_MS (8 s): a copy with no
    // media of the video this long after the preparing began is not coming by itself.
    var NATIVE_PREP_STALE_MS = 12000;
    var NATIVE_SYNC_S = 0.3;
    var NATIVE_READY_NEAR_S = 1.5;
    // YouTube's hold-back after a fresh answer that scheduled a pre-roll, as Flow's PrerollWait
    // (github.com/Flow-Tube/Flow, GPL-3.0): 0.8 x the START placement's skip offset, at most 8 s.
    var PREROLL_MAX_WAIT_MS = 8000;
    var PREROLL_SHARE = 0.8;
    // m.youtube schedules its pre-roll as an adSlots entry with a playerBytesAdLayoutRenderer
    // (AGENTS "Slow video starts": a ~4 s backoff); without a skip offset there, 5 s is assumed.
    var PREROLL_DEFAULT_SKIP_MS = 5000;
    var nativeWaits = Object.create(null);

    function prerollWaitMs(pr) {
        var best = 0;
        var places = Array.isArray(pr.adPlacements) ? pr.adPlacements : [];
        for (var i = 0; i < places.length && i < 20; i++) {
            var r = places[i] && places[i].adPlacementRenderer;
            var cfg = r && r.config && r.config.adPlacementConfig;
            if (!cfg || cfg.kind !== 'AD_PLACEMENT_KIND_START') continue;
            var ivr = r.renderer && r.renderer.instreamVideoAdRenderer;
            var skip = Number(ivr && ivr.skipOffsetMilliseconds);
            best = Math.max(best, skip > 0 ? skip * PREROLL_SHARE : PREROLL_MAX_WAIT_MS);
        }
        var slots = Array.isArray(pr.adSlots) ? pr.adSlots : [];
        for (var k = 0; k < slots.length && k < 20; k++) {
            var json = '';
            try { json = JSON.stringify(slots[k]); } catch (e) {}
            if (json.indexOf('playerBytesAdLayoutRenderer') < 0) continue;
            var m = /"skipOffsetMilliseconds"\s*:\s*"?(\d+)/.exec(json);
            best = Math.max(best, (m ? Number(m[1]) : PREROLL_DEFAULT_SKIP_MS) * PREROLL_SHARE);
        }
        return Math.min(PREROLL_MAX_WAIT_MS, Math.round(best));
    }

    function noteNativeWait(id, ms) {
        delete nativeWaits[id];
        nativeWaits[id] = ms;
        var keys = Object.keys(nativeWaits);
        if (keys.length > NATIVE_STRIPS_KEPT) delete nativeWaits[keys[0]];
    }

    function muteForPrep(v) {
        if (!nativePrep.id || !v || v.muted) return;
        try { v.muted = true; } catch (e) {}
        nativePrep.muted = true;
    }

    function nativePrepare(id, startSec) {
        id = String(id || '');
        if (!id || isMusicSite() || currentVideoId() !== id) return 'gone';
        var player = hookedPlayer || findPlayer();
        if (!player || typeof player.loadVideoById !== 'function') return 'no';
        var at = Math.max(0, Number(startSec) || 0);
        if (nativeTake.id === id) nativeTake.id = '';
        forgetNativeMarks(id);
        nativeCalledOff = '';
        var v = findVideo();
        nativePrep = { id: id, at: at, since: Date.now(), wasMuted: !!(v && v.muted), muted: false,
            count: nativePrep.count + 1, switched: nativePrep.switched, cancelled: nativePrep.cancelled, moves: 0, moved: nativePrep.moved };
        // YouTube's own start (loadVideoById plays by itself) is paused, without the touch exception.
        keepHandoverPaused(id);
        muteForPrep(v);
        try {
            player.loadVideoById({ videoId: id, startSeconds: at });
        } catch (e) {
            nativePrep.id = '';
            endHandoverPaused();
            return 'no';
        }
        // Its media at that point even if YouTube's start goes elsewhere (pendingSeek).
        handoverStarts(id, at);
        // A first frame drawn before (the app's, or the stripped page's) is not this player's.
        if (frameShownFor === id) {
            frameShownFor = '';
            reportState(true);
        }
        return 'ok';
    }

    // The buffered range holding [t] (s) as [start, end], null when none does.
    function bufferedRangeAt(v, t) {
        try {
            var b = v.buffered;
            for (var i = 0; b && i < b.length; i++) {
                if (t >= b.start(i) - 0.05 && t <= b.end(i) + 0.05) return [b.start(i), b.end(i)];
            }
        } catch (e) {}
        return null;
    }

    function nativePrepareState(id) {
        id = String(id || '');
        // be / bs: the end and start of the buffered range holding its time (the app's offline
        // switch needs the native position inside it, and its moves stay inside it).
        var out = { s: 'loading', t: 0, rs: 0, f: false, be: -1, bs: -1 };
        if (!id || isMusicSite() || currentVideoId() !== id) {
            out.s = 'gone';
            return JSON.stringify(out);
        }
        // Lost (this page was replaced meanwhile): the app's cap switches.
        if (nativePrep.id !== id) {
            out.s = 'stuck';
            return JSON.stringify(out);
        }
        var v = findVideo();
        muteForPrep(v);
        // The point, sought once its media is there (a paused player may send no event for it).
        try { applyPendingSeek(); } catch (e) {}
        out.f = frameShownFor === id;
        var media = !!v && !adActive && (holdsVideo(v, id) || lastLoadAt >= nativePrep.since);
        if (media) {
            out.t = v.currentTime || 0;
            out.rs = v.readyState;
            var range = bufferedRangeAt(v, out.t);
            if (range) {
                out.bs = range[0];
                out.be = range[1];
            }
            var sought = !(pendingSeek && pendingSeek.id === id && !pendingSeek.applied);
            if (v.readyState >= 3 && !v.seeking && sought && Math.abs(out.t - nativePrep.at) <= NATIVE_READY_NEAR_S) out.s = 'ready';
        } else if (playerErrorShown()) {
            out.s = 'stuck';
        }
        return JSON.stringify(out);
    }

    // The app's position passed the point before this page was ready (NativeSwitchRule RETARGET):
    // its player moves to startSec, still paused, muted and held, so the seek happens while the
    // app's player plays on and the switch needs none. 'ok', 'gone' (another video shown), 'no'
    // (nothing prepared here, or no media of it yet: the app switches as before).
    function nativeRetarget(id, startSec) {
        id = String(id || '');
        if (!id || isMusicSite() || currentVideoId() !== id) return 'gone';
        if (nativePrep.id !== id) return 'no';
        var v = findVideo();
        if (!v || adActive || v.readyState < 1 || !(holdsVideo(v, id) || lastLoadAt >= nativePrep.since)) return 'no';
        var at = Math.max(0, Number(startSec) || 0);
        nativePrep.at = at;
        nativePrep.moves++;
        nativePrep.moved++;
        keepHandoverPaused(id);
        muteForPrep(v);
        if (!v.paused) pauseVideo(v);
        // The point for the readiness check and a later 'playing' recheck, sought now.
        handoverStarts(id, at);
        try { v.currentTime = at; } catch (e) {}
        if (pendingSeek && pendingSeek.id === id) pendingSeek.applied = true;
        return 'ok';
    }

    // The preparing ends; [sound]: the switch (the sound back unless the user muted, or a
    // SponsorBlock mute part goes on), else as it was before.
    function endNativePrep(sound) {
        var p = nativePrep;
        if (!p.id) return;
        p.id = '';
        if (!p.muted) return;
        var v = findVideo();
        if (!v) return;
        if (!sound) {
            try { v.muted = p.wasMuted; } catch (e) {}
            return;
        }
        if (userMuted || sponsorMute) return;
        var player = hookedPlayer || findPlayer();
        unmuting = true;
        try {
            if (player && typeof player.unMute === 'function') player.unMute();
            v.muted = false;
        } catch (e) {
        } finally {
            unmuting = false;
        }
    }

    // [online]: the app's NetworkMonitor (false: no network; a load then throws away what is
    // buffered here and leaves YouTube's error until it comes back).
    function nativeSwitch(id, startSec, play, online) {
        id = String(id || '');
        if (!id || isMusicSite() || currentVideoId() !== id) {
            if (nativePrep.id === id) endNativePrep(false);
            return 'gone';
        }
        if (config.nativeVideo === id) config.nativeVideo = '';
        if (nativeTake.id === id) nativeTake.id = '';
        if (nativePrep.id !== id) return 'no';
        var at = Math.max(0, Number(startSec) || 0);
        var paused = play === false;
        var v = findVideo();
        var prepSince = nativePrep.since;
        nativePrep.switched++;
        if (!paused) endHandoverPaused();
        endNativePrep(true);
        // Its first frame from here on is reported as its own (the app's still waits for it).
        if (frameShownFor === id) {
            frameShownFor = '';
            reportState(true);
        }
        // The point (pendingSeek, the user's seeks told apart), and the seek now if it is not there.
        handoverStarts(id, at);
        var ownMedia = !!v && v.readyState >= 1 && !adActive && (holdsVideo(v, id) || lastLoadAt >= prepSince);
        var readyHere = ownMedia && v.readyState >= 3 && !v.seeking;
        // Paused (the user's pause) before the page was ready: a seek of the <video> behind
        // YouTube's player while it still starts at its own point left it "seeking" for the whole
        // pause, and Play then took 8.5-9 s and started at the prepared point, ~2 s past the
        // user's pause (the hand-over tester, 28 Dec 2026). Its player loads it at the point
        // instead, held paused as any paused hand-over is.
        // Offline, a copy with its media is only sought (review of 8656fd0, H2): a load could fetch
        // nothing and would leave YouTube's error until the network is back. A broken copy
        // (YouTube's error, or no media of it long after the preparing began: the network went
        // first, H1) is loaded at the point too, playing or paused, rather than sought on an empty
        // player and left silent until the hand-over watch's 8 s "stuck" reload. A copy ready here
        // is never broken, even with YouTube's error from the stripped page still drawn over it: a
        // load would throw its buffer away (review of e2449e4, finding 5).
        var offline = online === false || navigator.onLine === false;
        var broken = !readyHere && (playerErrorShown() || (!ownMedia && Date.now() - prepSince > NATIVE_PREP_STALE_MS));
        var loadHere = (paused && !readyHere && !(offline && ownMedia)) || (broken && !offline);
        var player = hookedPlayer || findPlayer();
        if (loadHere && player && typeof player.loadVideoById === 'function') {
            if (paused) keepHandoverPaused(id);
            else userPaused = false;
            try {
                player.loadVideoById({ videoId: id, startSeconds: at });
                nativeSwitchLoads++;
                if (broken) nativeSwitchBrokenLoads++;
                return 'ok';
            } catch (e) {}
        }
        if (v && Math.abs((v.currentTime || 0) - at) > NATIVE_SYNC_S) {
            try { v.currentTime = at; } catch (e) {}
        }
        // Its media is there and at the point (or was just sought there): the pending seek counts
        // as made, so applyPendingSeek does not seek it again. A page already within NATIVE_SYNC_S
        // was sought anyway before (final check of 28 Dec 2026: 0.25-0.6 s of silence at every
        // switch, 1-3 s when the point had passed the buffered part).
        if (ownMedia && pendingSeek && pendingSeek.id === id) pendingSeek.applied = true;
        if (paused) {
            keepHandoverPaused(id);
        } else {
            userPaused = false;
            resumeVideo(v);
        }
        return 'ok';
    }

    // [appPlaysOn]: the app says its player goes on playing the video (offline, a cancelled
    // preparing). Not read from config.nativeVideo: when the app lets the video go it cancels
    // before its config drops the video, and the let-go video was left muted (review of
    // 5308de4..cb33eb7, finding 3).
    function nativePrepareCancel(id, appPlaysOn) {
        id = String(id || '');
        if (!id || nativePrep.id !== id) return 'no';
        nativePrep.cancelled++;
        if (appPlaysOn === true && config.nativeVideo === id) {
            // The app's player plays on with it (offline, a cancelled preparing): this page's copy
            // now has its streams, so it stays paused and silent (review of release-final, 6: a
            // touch or a resync on the page would otherwise have played it with sound). It may
            // never have got its media (the network went first): a later hand-over loads it
            // (nativeFallback, nativeCalledOff).
            nativePrep.id = '';
            nativeCalledOff = id;
            var v = findVideo();
            try { if (v) { v.muted = true; if (!v.paused) v.pause(); } } catch (e) {}
            keepHandoverPaused(id);
            return 'ok';
        }
        endNativePrep(false);
        return 'ok';
    }

    // ---- Captions for a video handed over from the app's player ----
    // The hand-over came for captions (a caption fetch failed natively, no fitting track) or the
    // app's player showed them: this page's player shows them for that video too. Found on the
    // live m.youtube.com (28 Dec 2026, Playwright, Pixel 7 profile): after loadVideoById,
    // loadModule('captions') + setOption('captions', 'track', {languageCode, kind}) selects the
    // track in the player (getOption follows) and saves "on" in yt-player-caption-persistence;
    // toggleSubtitlesOn() selects without saving. Whether the text then shows could not be seen
    // there: YouTube answered the PC's timedtext requests with 429. The track is the one Ask reads
    // (pickCaptionTrack: the original sound's language, a hand-made one first); YouTube's saved
    // choice is put back as it was right after (and 1.5 s later: it may save late), so later
    // videos start as the app decides (captionsOffUnlessChosen, setCaptionsChosen). Tried every
    // 500 ms until the player has the video's caption list and shows a track, at most CAPTIONS_FOR_MS.
    var CAPTIONS_FOR_MS = 20000;
    var captionsFor = { id: '', until: 0, prefs: null, tries: 0, asked: false, last: '', how: '' };

    function showCaptionsFor(id) {
        id = String(id || '');
        if (!id || !isMobileYouTube || isMusicSite()) return 'no';
        captionsFor = { id: id, until: Date.now() + CAPTIONS_FOR_MS, prefs: captionPrefs(), tries: 0, asked: false,
            last: captionsFor.last, how: '' };
        return applyCaptionsFor();
    }

    function applyCaptionsFor() {
        var w = captionsFor;
        if (!w.id) return 'none';
        var finish = function (how) {
            w.how = how;
            w.last = w.id;
            // Selected here: the next video in this page must not keep them (captionsAfterHandover).
            if (w.asked) markCaptionsOffNext(w.id);
            w.id = '';
            if (w.asked && w.prefs) {
                var keep = w.prefs;
                restoreCaptionPrefs(keep);
                setTimeout(function () { restoreCaptionPrefs(keep); }, 1500);
            }
            return how;
        };
        if (Date.now() > w.until || currentVideoId() !== w.id) return finish('gave up');
        var p = hookedPlayer || findPlayer();
        var resp = null;
        try { resp = p && typeof p.getPlayerResponse === 'function' ? p.getPlayerResponse() : null; } catch (e) {}
        var mine = resp && resp.videoDetails && resp.videoDetails.videoId === w.id;
        var list = mine && resp.captions && resp.captions.playerCaptionsTracklistRenderer;
        var tracks = list && Array.isArray(list.captionTracks) ? list.captionTracks : null;
        if (mine && !tracks) return finish('none');
        var shown = null;
        try { shown = p && typeof p.getOption === 'function' ? p.getOption('captions', 'track') : null; } catch (e) {}
        if (tracks && tracks.length && shown && shown.languageCode) return finish(w.asked ? 'on' : 'on already');
        w.tries++;
        if (tracks && tracks.length && p && typeof p.setOption === 'function') {
            var track = pickCaptionTrack(tracks, originalAudioLanguage(resp));
            w.asked = true;
            try { if (typeof p.loadModule === 'function') p.loadModule('captions'); } catch (e) {}
            try { p.setOption('captions', 'track', { languageCode: track.languageCode || '', kind: track.kind || '' }); } catch (e) {}
            if (w.prefs) restoreCaptionPrefs(w.prefs);
        }
        setTimeout(applyCaptionsFor, 500);
        return 'waiting';
    }

    // A video handed over paused: YouTube starts it by itself (loadVideoById; a page the app
    // loaded again, config.nativePaused), and each such start is paused again here until the user
    // plays it (the app's play() clears userPaused; a trusted touch on the page just before its
    // play is the user's own), another video shows, or NATIVE_HOLD_PAUSED_MS have passed.
    var NATIVE_HOLD_PAUSED_MS = 120000;
    var nativeHold = { id: '', until: 0, held: 0, applied: '' };
    function keepHandoverPaused(id) {
        userPaused = true;
        nativeHold.id = id;
        nativeHold.until = Date.now() + NATIVE_HOLD_PAUSED_MS;
    }

    function holdHandoverPaused(e) {
        var v = e && e.target;
        if (!nativeHold.id || !v || v.tagName !== 'VIDEO') return;
        var now = Date.now();
        // The app's player plays this video (a preparing cancelled while it plays on): held for
        // as long as that lasts, silent, and no touch on the page counts as its play.
        var appPlays = !!config.nativeVideo && config.nativeVideo === nativeHold.id;
        if ((now > nativeHold.until && !appPlays) || currentVideoId() !== nativeHold.id) {
            nativeHold.id = '';
            return;
        }
        // Muted while it prepares for the app's switch (no sound before the switch, ever).
        if (nativePrep.id === nativeHold.id) muteForPrep(v);
        else if (appPlays) { try { v.muted = true; } catch (e2) {} }
        // (Not while it prepares: the app's player plays it then, and taps on the page around it
        // are not a play of this one.)
        if (now - lastPointerAt < 1500 && nativePrep.id !== nativeHold.id && !appPlays) {
            // The user's own play on the page's player.
            nativeHold.id = '';
            userPaused = false;
            return;
        }
        nativeHold.held++;
        userPaused = true;
        pauseVideo(v);
        // The video's own 'playing' listener (after this one) clears userPaused: set again.
        setTimeout(function () { if (nativeHold.id) userPaused = true; }, 0);
    }

    // The app's own play (its play button, notification, mini-player): the hold is over.
    function endHandoverPaused() {
        nativeHold.id = '';
    }

    // config.nativePaused: a page the app loads again for a video handed over paused (applied once
    // per value, at document start or when the app sends a new one).
    function applyNativePaused() {
        var id = String(config.nativePaused || '');
        if (id === nativeHold.applied) return;
        nativeHold.applied = id;
        if (id) keepHandoverPaused(id);
    }
    // (First applied at document start once userPaused exists: section 4.)
    // Media events do not bubble: caught on their way down (the player's <video> may come later).
    document.addEventListener('play', holdHandoverPaused, true);
    document.addEventListener('playing', holdHandoverPaused, true);

    // A handover to this page's player: the user's own seeks on it are told apart from YouTube's
    // start (a trusted touch on the player shortly before: nativeHand.touchAt), and the point is
    // sought once the video's media has loaded.
    var nativeHand = { id: '', at: 0, since: 0, touchAt: 0, userSeek: false };
    var NATIVE_TOUCH_SEEK_MS = 3000;
    var NATIVE_HANDOVER_SEEK_MS = 30000;
    function handoverStarts(id, at) {
        var now = Date.now();
        nativeHand = { id: id, at: at, since: now, touchAt: 0, userSeek: false };
        if (at > 0) pendingSeek = { id: id, pos: at, until: now + NATIVE_HANDOVER_SEEK_MS, since: now, afterLoad: true };
    }

    // A seek of the video playing: the user's when the player was touched just before.
    function noteHandoverSeek() {
        if (!nativeHand.id || nativeHand.userSeek || nativeHand.id !== currentVideoId()) return;
        if (nativeHand.touchAt && Date.now() - nativeHand.touchAt <= NATIVE_TOUCH_SEEK_MS) nativeHand.userSeek = true;
    }

    // What this page's player does with the video handed over (the app's watch,
    // NativeHandoverWatch), as JSON: s 'playing' / 'paused' (its media is there; t: its time),
    // 'loading', 'stuck' (YouTube's error shown, no player response, or still the stripped one) or
    // 'gone' (another video shown); us: the user sought it since the handover.
    function nativeHandoverState(id) {
        id = String(id || '');
        var out = { s: 'loading', t: 0, us: false };
        if (!id || isMusicSite() || currentVideoId() !== id) {
            out.s = 'gone';
            return JSON.stringify(out);
        }
        out.us = nativeHand.id === id && nativeHand.userSeek;
        var v = findVideo();
        var player = hookedPlayer || findPlayer();
        var pr = null;
        var st = -2;
        try { if (player && typeof player.getPlayerResponse === 'function') pr = player.getPlayerResponse(); } catch (e) {}
        try { if (player && typeof player.getPlayerState === 'function') st = Number(player.getPlayerState()); } catch (e) {}
        var media = !!v && v.readyState >= 1 && isFinite(v.duration) && v.duration > 0 && !adActive &&
            (holdsVideo(v, id) || (nativeHand.id === id && lastLoadAt >= nativeHand.since));
        // (Kept paused here on purpose, holdHandoverPaused: paused, even if YouTube never started it.)
        var unstarted = (st === -1 || st === 5) && nativeHold.id !== id;
        if (media && !(v.paused && unstarted)) {
            out.s = v.paused ? 'paused' : 'playing';
            out.t = Math.floor(v.currentTime || 0);
        } else if (!media && (playerErrorShown() || !pr || (pr && !pr.streamingData && !adActive))) {
            out.s = 'stuck';
        }
        return JSON.stringify(out);
    }

    // YouTube's error over the player (the stripped video's own, or a load that failed).
    function playerErrorShown() {
        var el = document.querySelector('.player-error-overlay, .ytp-error, ytm-player-error-message-renderer');
        return !!el && el.getClientRects().length > 0;
    }

    // YouTube's captions are chosen in its player (its own key, which section 4's
    // captionsOffUnlessChosen keeps 'false' until the CC button turns them on): reported as `cc`,
    // and the app's native player then shows YouTube's captions too (its CC button saves its own
    // choice here: setCaptionsChosen).
    var captionsChosenAt = 0;
    var captionsChosenValue = false;

    // The app's native CC button chose captions [on]: saved in YouTube's own key, in YouTube's
    // shape (as captionsOffUnlessChosen), so this page's player follows it and its next report
    // (`cc`) agrees with the app. 'ok', or 'no' where nothing could be saved.
    function setCaptionsChosen(on) {
        if (!isMobileYouTube) return 'no';
        try {
            var now = Date.now();
            localStorage.setItem('yt-player-caption-persistence',
                JSON.stringify({ data: on ? 'true' : 'false', expiration: now + 3122064000000, creation: now }));
        } catch (e) {
            return 'no';
        }
        captionsChosenValue = !!on;
        captionsChosenAt = Date.now();
        return 'ok';
    }
    // m.youtube's player may keep a selected caption track in memory across in-page opens (as it
    // keeps a dub's language; review of release-final, finding 4, not seen on a device): after
    // captions were selected for a handed-over video, the next video this page shows has them
    // turned off once, unless the viewer's saved choice is on (AGENTS "Captions only when
    // chosen"). YouTube's saved keys are put back as they were.
    // Only the next video's own media counts (its loadedmetadata after the address moved: the
    // handed-over video's 'playing' in an in-page open's ~5 ms before its media changes is not the
    // next one's), and the mark is used up only once it acted, or CAPTIONS_OFF_NEXT_MS after the
    // next video's media came with no track shown (looked at again at 1, 3 and 6 s: m.youtube may
    // apply a remembered track only after loadedmetadata; review of 5308de4..cb33eb7, finding 4).
    var CAPTIONS_OFF_NEXT_MS = 8000;
    var captionsOffNext = { id: '', done: 0, loadedFor: '', since: 0 };
    function markCaptionsOffNext(id) {
        captionsOffNext.id = id;
        captionsOffNext.loadedFor = '';
        captionsOffNext.since = 0;
    }
    function captionsAfterHandover(e) {
        var v = e && e.target;
        var c = captionsOffNext;
        if (!c.id || !v || v.tagName !== 'VIDEO') return;
        var id = currentVideoId();
        if (!id || id === c.id || isMusicSite()) return;
        if (e.type === 'loadedmetadata' && c.loadedFor !== id) {
            c.loadedFor = id;
            c.since = Date.now();
            [1000, 3000, 6000, CAPTIONS_OFF_NEXT_MS + 100].forEach(function (ms) { setTimeout(turnOffNextCaptions, ms); });
        }
        turnOffNextCaptions();
    }
    function turnOffNextCaptions() {
        var c = captionsOffNext;
        if (!c.id || !c.loadedFor) return;
        var id = currentVideoId();
        if (!id || id === c.id || id !== c.loadedFor || isMusicSite()) return;
        var done = function () { markCaptionsOffNext(''); };
        if (captionsChosen()) return done();
        var p = hookedPlayer || findPlayer();
        var shown = null;
        if (p && typeof p.getOption === 'function') {
            try { shown = p.getOption('captions', 'track'); } catch (e2) {}
        }
        if (!shown || !shown.languageCode || !p || typeof p.setOption !== 'function') {
            if (Date.now() - c.since >= CAPTIONS_OFF_NEXT_MS) done();
            return;
        }
        var keep = captionPrefs();
        try { p.setOption('captions', 'track', {}); } catch (e3) {}
        restoreCaptionPrefs(keep);
        c.done++;
        done();
    }
    document.addEventListener('loadedmetadata', captionsAfterHandover, true);
    document.addEventListener('playing', captionsAfterHandover, true);

    function captionsChosen() {
        var now = Date.now();
        if (now - captionsChosenAt < 5000) return captionsChosenValue;
        captionsChosenAt = now;
        var on = false;
        try {
            var raw = localStorage.getItem('yt-player-caption-persistence');
            on = raw != null && String(JSON.parse(raw).data) === 'true';
        } catch (e) {}
        captionsChosenValue = on;
        return on;
    }

    // The video's picture for the app's lock screen and notification cover (songs only, the app
    // decides): of the player response's thumbnails, the smallest whose shorter side is at least
    // ART_WANT_PX, else the largest. YouTube Music gives songs square album covers (60 to 544 px,
    // yt3.googleusercontent.com) and music videos 16:9 pictures up to 853x480 (i.ytimg.com);
    // checked on the emulator, 26 Dec 2026. Android WebView has no navigator.mediaSession, so
    // YouTube Music's own artwork list is not there. '' when none.
    var ART_WANT_PX = 480;
    function artFrom(thumbs) {
        if (!Array.isArray(thumbs)) return '';
        var best = null;
        var bestSide = 0;
        for (var i = 0; i < thumbs.length; i++) {
            var t = thumbs[i];
            var url = t && typeof t.url === 'string' ? t.url : '';
            if (url.indexOf('//') === 0) url = 'https:' + url;
            if (url.indexOf('https://') !== 0) continue;
            var side = Math.min(Number(t.width) || 0, Number(t.height) || 0);
            if (side <= 0) continue;
            var better = !best ||
                (side >= ART_WANT_PX ? bestSide < ART_WANT_PX || side < bestSide : bestSide < ART_WANT_PX && side > bestSide);
            if (better) { best = url; bestSide = side; }
        }
        return best || '';
    }

    function noteDetails(obj) {
        if (!obj || typeof obj !== 'object') return;
        if (Array.isArray(obj)) {
            for (var a = 0; a < obj.length && a < 16; a++) noteDetails(obj[a]);
            return;
        }
        try { noteChannel(obj); } catch (e) {}
        // The related list goes to Home's For you as YouTube sent it (the app leaves blocked
        // channels out of its own lists after ranking; the reviewed rule sees what YouTube relates).
        if (isPlayerRole()) try {
            reportRelatedOf(obj);
            if (obj.response) reportRelatedOf(obj.response);
            if (obj.watchNextResponse) reportRelatedOf(obj.watchNextResponse);
        } catch (e) {}
        // Blocked channels and word filters (section 19): before the page reads the lists.
        if (filterState.active) try { filterLists(obj); } catch (e) {}
        try { dropAppDialogs(obj); } catch (e) {}
        // YouTube Music's "Add to liked songs" (the app's Like is the song screen's thumb).
        if (isMusicSite() && 'responseContext' in obj) try { dropLikedSongsItems(obj, 0); } catch (e) {}
        if (isShortsRole()) try {
            steerShortsSequence(obj);
            dropBlockedReels(obj);
            if (filterState.active || filterState.ai) noteReel(obj);
        } catch (e) {}
        // The Shorts tab reports no related lists (Home's For you) and no bot check (the page
        // shows YouTube's own message there).
        if (isPlayerRole()) try {
            captureNextVideo(obj);
            if (obj.response) captureNextVideo(obj.response);
            if (obj.watchNextResponse) captureNextVideo(obj.watchNextResponse);
        } catch (e) {}
        if (config.hideShorts) try {
            noteShortsTabs(obj);
            if (obj.response) noteShortsTabs(obj.response);
        } catch (e) {}
        if (isPlayerRole()) try { checkPlayability(obj); } catch (e) {}
        var pr = obj.videoDetails ? obj : (obj.playerResponse && obj.playerResponse.videoDetails ? obj.playerResponse : null);
        // Shorts never play in the background: YouTube's own pause when hidden stays.
        if (pr && !isShortsRole()) allowBackgroundPlay(pr);
        var vd = pr && pr.videoDetails;
        // The app plays this video in its own player: no streams for the page's (before the
        // original-audio filter below, which then has nothing to do).
        // A video stripped before whose fresh response keeps its streams (after the app let it go).
        if (vd && isPlayerRole() && !isMusicSite()) try {
            if (!((config.nativeVideo || nativeTake.id) && stripForNative(pr, vd))) noteNativeKept(pr, vd);
        } catch (e) {}
        if (config.originalAudio) try {
            // The player response first: a wrapper can hold both, and the title needs it.
            if (pr) keepOriginalAudio(pr);
            if (vd && vd.videoId) noteOriginalTitle(vd);
            restoreWatchTitle(obj);
            if (obj.response) restoreWatchTitle(obj.response);
        } catch (e) {}
        if (!vd || !vd.videoId) return;
        try { noteOpenData(String(vd.videoId)); } catch (e) {}
        var mf = pr.microformat && pr.microformat.playerMicroformatRenderer;
        details = {
            videoId: String(vd.videoId),
            title: String(vd.title || ''),
            author: String(vd.author || ''),
            channelId: String(vd.channelId || ''),
            lengthSeconds: parseInt(vd.lengthSeconds, 10) || 0,
            viewCount: parseInt(vd.viewCount, 10) || 0,
            category: mf && mf.category ? String(mf.category) : '',
            keywords: Array.isArray(vd.keywords) ? vd.keywords.slice(0, TOPIC_KEYWORDS_MAX).map(String) : [],
            // For the app's Ask (no Ask on a stream that is live now).
            description: String(vd.shortDescription || '').slice(0, 3000),
            isLive: !!vd.isLive,
            // YouTube's exact like count (section 9, "Show dislike count"); null when not given.
            likeCount: mf && /^\d+$/.test(String(mf.likeCount)) ? parseInt(mf.likeCount, 10) : null,
            // The lock screen and notification cover (artFrom).
            art: artFrom(vd.thumbnail && vd.thumbnail.thumbnails)
        };
        if (!detailsById[details.videoId]) {
            detailsOrder.push(details.videoId);
            if (detailsOrder.length > DETAILS_KEPT) delete detailsById[detailsOrder.shift()];
        }
        detailsById[details.videoId] = details;
    }

    // A video's topic (YouTube category and the creator's keywords), reported once per video
    // once it plays on YouTube (not YouTube Music), for the topic chips on the app's Home.
    var TOPIC_KEYWORDS_MAX = 30;
    var topicsReportedFor = '';
    function reportTopics(d) {
        if (!d || d.videoId === topicsReportedFor || isMusicSite()) return;
        topicsReportedFor = d.videoId;
        report('onVideoTopics', JSON.stringify({
            id: d.videoId, cat: d.category, kw: d.keywords || [], ch: d.channelId, chn: d.author
        }));
    }

    // ---------------------------------------------------------------------------------------
    // Original audio and titles (config.originalAudio, the app's setting of that name; on by
    // default). YouTube dubs many videos (people's dubs and AI voices, "auto-dubbed") and
    // translates titles automatically for viewers in other languages.
    //
    // Audio (checked on the emulator, 2026-12-24): each audio format names its track
    // (audioTrack.id "es-US.4", "en-US.10"; displayName "Spanish (US) original") and its kind in
    // xtags, a base64 protobuf of key/value pairs ("acont" = original, dubbed, dubbed-auto).
    // m.youtube's player starts the original by itself, but once a dub is chosen (YouTube's
    // audio track menu) it remembers the language ("484" in localStorage yt-player-user-settings,
    // and in memory for in-page navigation) and starts every later video that has that dub in it:
    // an English listener who once picked English got AI voices on every Spanish video. So the
    // player response keeps only the original's audio formats (and caption audio list), before
    // the player reads it; a video without a recognisable original is left as it is.
    //
    // Titles: the player response's videoDetails.title is the original, the watch-next response
    // (the title under the video) carries the translation. The translation is replaced there by
    // the original when the player response came first (it does on in-page navigation), else on
    // the page itself once both are known (fixWatchTitle). Lists (search, related videos) carry
    // only the translation: their originals come from YouTube's oEmbed address, one small request
    // per video shown (restoreListTitles, section 3), and only once a translated title was seen
    // under a video on this phone (titlesTranslatedRecently): most people never get one, and
    // their lists then cost nothing.
    // ---------------------------------------------------------------------------------------
    var originalTitles = {};          // videoId -> original title (player responses)
    var originalTitleIds = [];
    var translatedTitles = {};        // videoId -> title the watch-next response showed
    var watchTitleFix = null;         // {id, from, to, until}: the page still shows the translation
    var audioStats = { kept: 0, dropped: 0, titles: 0 };

    // When YouTube last translated a title here: in m.youtube's localStorage, which both pages
    // share, so the browse page's lists follow what the player page saw. Lists are looked up for
    // 30 days after.
    var TITLES_TRANSLATED_KEY = 'ss-titles-translated';
    var TITLES_TRANSLATED_MS = 30 * 24 * 3600 * 1000;
    var titlesTranslatedAt = 0;
    var titlesTranslatedReadAt = 0;

    function sameTitle(a, b) {
        return String(a).replace(/\s+/g, ' ').trim() === String(b).replace(/\s+/g, ' ').trim();
    }

    function noteTitleTranslated() {
        titlesTranslatedAt = Date.now();
        try { localStorage.setItem(TITLES_TRANSLATED_KEY, String(titlesTranslatedAt)); } catch (e) {}
    }

    function titlesTranslatedRecently() {
        var now = Date.now();
        // Read again now and then: the other page may have seen one.
        if (!titlesTranslatedReadAt || now - titlesTranslatedReadAt > 30000) {
            titlesTranslatedReadAt = now;
            var saved = 0;
            try { saved = Number(localStorage.getItem(TITLES_TRANSLATED_KEY)) || 0; } catch (e) {}
            if (saved > titlesTranslatedAt) titlesTranslatedAt = saved;
        }
        return titlesTranslatedAt > 0 && now - titlesTranslatedAt < TITLES_TRANSLATED_MS;
    }

    function trackKind(format) {
        var x = '';
        try { x = atob(String(format.xtags || '').replace(/-/g, '+').replace(/_/g, '/')); } catch (e) { return ''; }
        // ...\x05acont\x12<length><value>...
        var m = /acont\x12([\s\S])([\s\S]*)/.exec(x);
        return m ? m[2].slice(0, m[1].charCodeAt(0)) : '';
    }

    function isOriginalTrack(format) {
        var kind = trackKind(format);
        if (kind) return kind === 'original';
        var t = format.audioTrack;
        // Without xtags: the original's id ends in .4 (a person's dub .3, an automatic one .10).
        return /\.4$/.test(String(t.id || ''));
    }

    function keepOriginalAudio(pr) {
        var sd = pr && pr.streamingData;
        var formats = sd && sd.adaptiveFormats;
        if (!Array.isArray(formats)) return;
        var original = '';
        var tracks = {};
        var count = 0;
        for (var i = 0; i < formats.length; i++) {
            var t = formats[i] && formats[i].audioTrack;
            if (!t || !t.id) continue;
            if (!tracks[t.id]) { tracks[t.id] = 1; count++; }
            if (!original && isOriginalTrack(formats[i])) original = String(t.id);
        }
        if (!original || count < 2) return;
        var before = formats.length;
        sd.adaptiveFormats = formats.filter(function (f) {
            return !(f && f.audioTrack && f.audioTrack.id && String(f.audioTrack.id) !== original);
        });
        sd.adaptiveFormats.forEach(function (f) { if (f && f.audioTrack) f.audioTrack.audioIsDefault = true; });
        var list = pr.captions && pr.captions.playerCaptionsTracklistRenderer;
        if (list && Array.isArray(list.audioTracks)) {
            var mine = list.audioTracks.filter(function (a) { return a && a.audioTrackId === original; });
            if (mine.length) {
                list.audioTracks = mine;
                list.defaultAudioTrackIndex = 0;
            }
        }
        audioStats.kept++;
        audioStats.dropped += before - sd.adaptiveFormats.length;
    }

    function noteOriginalTitle(vd) {
        var id = String(vd.videoId);
        var title = String(vd.title || '');
        if (!title) return;
        if (!(id in originalTitles)) {
            originalTitleIds.push(id);
            if (originalTitleIds.length > 40) delete originalTitles[originalTitleIds.shift()];
        }
        originalTitles[id] = title;
        // The watch-next response came first: the page shows the translation until fixed.
        var shown = translatedTitles[id];
        if (shown && !sameTitle(shown, title)) {
            watchTitleFix = { id: id, from: shown, to: title, until: Date.now() + 20000 };
            noteTitleTranslated();
        }
    }

    // The title the watch-next response shows under the video (two shapes seen in December 2026).
    function shownWatchTitle(obj) {
        var found = '';
        (function walk(node, depth) {
            if (found || !node || typeof node !== 'object' || depth > 24) return;
            if (Array.isArray(node)) {
                for (var i = 0; i < node.length && !found; i++) walk(node[i], depth + 1);
                return;
            }
            var vm = node.videoMetadataViewModel;
            if (vm && vm.title && typeof vm.title.content === 'string') { found = vm.title.content; return; }
            var slim = node.slimVideoInformationRenderer;
            if (slim && slim.title) { found = runsText(slim.title) || String(slim.title.simpleText || ''); return; }
            for (var key in node) {
                if (key !== 'frameworkUpdates' && node[key] && typeof node[key] === 'object') walk(node[key], depth + 1);
            }
        })(obj, 0);
        return found;
    }

    // Replaces the translated title [from] by [to] in the response: texts that are the title
    // (under the video, overlays, the description's header) and accessibility labels that hold it.
    // Ranges into a replaced text (links on its hashtags) no longer match it and go.
    var TITLE_TEXT_KEYS = { content: 1, text: 1, simpleText: 1, title: 1 };
    function replaceTitle(node, from, to, depth) {
        if (!node || typeof node !== 'object' || depth > 40) return 0;
        var n = 0;
        for (var key in node) {
            if (!Object.prototype.hasOwnProperty.call(node, key)) continue;
            var value = node[key];
            if (typeof value === 'string') {
                if (value === from && TITLE_TEXT_KEYS[key]) {
                    node[key] = to;
                    n++;
                    if (key === 'content') { delete node.commandRuns; delete node.styleRuns; }
                } else if (key === 'label' && from.length >= 12 && value.indexOf(from) >= 0) {
                    node[key] = value.split(from).join(to);
                }
            } else if (value && typeof value === 'object') {
                if (key === 'runs' && Array.isArray(value) && value.length > 1 && runsText(node) === from) {
                    node.runs = [{ text: to }];
                    n++;
                } else {
                    n += replaceTitle(value, from, to, depth + 1);
                }
            }
        }
        return n;
    }

    function restoreWatchTitle(obj) {
        var next = obj && obj.contents && obj.contents.singleColumnWatchNextResults ? obj : null;
        if (!next) return;
        var ep = next.currentVideoEndpoint && next.currentVideoEndpoint.watchEndpoint;
        var id = ep && ep.videoId ? String(ep.videoId) : '';
        if (!id) return;
        var shown = shownWatchTitle(next);
        if (!shown) return;
        var original = originalTitles[id];
        if (!original) {
            translatedTitles = {};
            translatedTitles[id] = shown;   // the player response is still to come
            return;
        }
        if (sameTitle(original, shown)) return;
        noteTitleTranslated();
        if (replaceTitle(next, shown, original, 0) > 0) audioStats.titles++;
    }

    // ---------------------------------------------------------------------------------------
    // YouTube's bot check: "Sign in to confirm you're not a bot" (playabilityStatus
    // LOGIN_REQUIRED; reported with "unusual traffic" too). It refuses playback for an address
    // YouTube distrusts (VPNs, proxies, shared networks) and a signed-out app cannot answer it.
    // Taken from the player response, else from the player's error screen (botCheckOnPage), and
    // reported once per video (onBotCheck); the app explains what to do.
    //
    // In the response it is a LOGIN_REQUIRED status that is not an age check (those carry
    // desktopLegacyAgeGateReason, as MWEB sends them in December 2026) with the check's help
    // link, which reads the same in every language, or its words (English). The help link is
    // YouTube's general "Troubleshoot video errors" article opened at its sign-in section: the
    // article alone, or another status, is some other error. The link can sit deep in the error
    // screen (MWEB's interstitialViewModel: description.commandRuns[].onTap...url, 12 levels), so
    // it is looked for in the status as text; a status other than OK is rare, so that is cheap.
    // The error screen on the page is a fallback for responses the hooks did not see: its link or
    // the check's own phrase, never a single word ("Robot Records" blocking a video in a
    // copyright notice is not a bot check).
    // ---------------------------------------------------------------------------------------
    var BOT_CHECK_LINK = /answer\/3037019[^"'\s<>]*signed-?in-?to-?youtube/;
    var BOT_CHECK_WORDS = /\bbots?\b|\brobots?\b|unusual traffic|confirm you.re not/i;
    var BOT_CHECK_PHRASE = /\bnot an? (?:ro)?bot\b|unusual traffic|confirm you.re not/i;
    var botCheck = null;              // {id, how, reason, at}: seen, waiting to be reported
    var botCheckReportedFor = '';
    var botChecksSeen = 0;
    var playabilityJudged = { id: '', bot: false };   // the last refusal the hooks saw

    // The status's texts, without addresses and tracking values (words only).
    function playabilityTexts(ps) {
        var out = [];
        (function walk(node, depth) {
            if (!node || depth > 16 || out.length > 80) return;
            if (typeof node === 'string') {
                if (!/^(?:https?:|\/|intent:)/.test(node)) out.push(node);
                return;
            }
            if (typeof node !== 'object') return;
            for (var key in node) {
                if (key !== 'thumbnail' && key !== 'trackingParams' && key !== 'clickTrackingParams') walk(node[key], depth + 1);
            }
        })(ps, 0);
        return out.join(' ');
    }

    function isBotCheck(ps) {
        if (!ps || typeof ps !== 'object' || ps.status !== 'LOGIN_REQUIRED') return false;
        // Age checks ask to sign in too.
        if (ps.desktopLegacyAgeGateReason) return false;
        var raw = '';
        try { raw = JSON.stringify(ps).slice(0, 20000); } catch (e) {}
        if (BOT_CHECK_LINK.test(raw)) return true;
        return BOT_CHECK_WORDS.test(playabilityTexts(ps));
    }

    function checkPlayability(obj) {
        var pr = obj.playabilityStatus ? obj : (obj.playerResponse && obj.playerResponse.playabilityStatus ? obj.playerResponse : null);
        var ps = pr && pr.playabilityStatus;
        if (!ps || typeof ps !== 'object' || !ps.status || ps.status === 'OK') return;
        var vd = pr.videoDetails;
        var bot = isBotCheck(ps);
        if (vd && vd.videoId) playabilityJudged = { id: String(vd.videoId), bot: bot };
        if (!bot) return;
        botChecksSeen++;
        botCheck = {
            id: vd && vd.videoId ? String(vd.videoId) : '',
            how: 'response',
            reason: String(ps.reason || ps.status).slice(0, 200),
            at: Date.now()
        };
        setTimeout(confirmBotCheck, 0);
    }

    // Reported when it is the video on the page and it is not playing (a check for a video
    // loaded ahead, or one that plays after all, is not).
    function confirmBotCheck() {
        if (!botCheck || isBrowsePage()) return;
        if (Date.now() - botCheck.at > 30000) { botCheck = null; return; }
        var id = currentVideoId() || (isMusicSite() && details ? details.videoId : '');
        if (!id || (botCheck.id && botCheck.id !== id)) return;
        var v = hookedVideo || findVideo();
        if (v && !v.paused && !v.ended && v.currentTime > 0) {
            // The video it was about plays after all; another (the one before, still in the
            // address) is left to finish its change.
            if (botCheck.id === id) botCheck = null;
            return;
        }
        var check = botCheck;
        botCheck = null;
        if (botCheckReportedFor === id) return;
        botCheckReportedFor = id;
        report('onBotCheck', JSON.stringify({ videoId: id, how: check.how, reason: check.reason, url: location.href }));
    }

    // The player's own error screen (a response the hooks did not see): the check's help link or
    // its phrase. A refusal the hooks saw for this video was judged from the response already.
    function botCheckOnPage() {
        if (isBrowsePage() || botCheck) return;
        var id = currentVideoId();
        if (!id || botCheckReportedFor === id) return;
        if (playabilityJudged.id === id && !playabilityJudged.bot) return;
        // m.youtube's error overlay (December 2026: div.player-error-overlay holding a
        // yt-interstitial-view-model), and the older player's .ytp-error.
        var screen = document.querySelector('.player-error-overlay, yt-interstitial-view-model, .ytp-error, ytm-player-error-message-renderer');
        if (!screen) return;
        var text = (screen.textContent || '').replace(/\s+/g, ' ');
        if (!BOT_CHECK_PHRASE.test(text) && !BOT_CHECK_LINK.test(screen.innerHTML || '')) return;
        botChecksSeen++;
        botCheck = { id: id, how: 'page', reason: text.trim().slice(0, 200), at: Date.now() };
        confirmBotCheck();
    }

    // A channel's Shorts tab (hidden with Shorts, section 3): its title as the page shows it, from
    // the tab whose address ends in /shorts (the title is a word, the address is not).
    var shortsTabTitles = { Shorts: 1 };
    function noteShortsTabs(obj) {
        var tabs = obj && obj.contents && obj.contents.singleColumnBrowseResultsRenderer &&
            obj.contents.singleColumnBrowseResultsRenderer.tabs;
        if (!Array.isArray(tabs)) return;
        tabs.forEach(function (tab) {
            var t = tab && tab.tabRenderer;
            var ep = t && t.endpoint;
            var url = ep && ep.commandMetadata && ep.commandMetadata.webCommandMetadata && ep.commandMetadata.webCommandMetadata.url;
            if (t && t.title && /\/shorts\/?$/.test(String(url || ''))) shortsTabTitles[String(t.title)] = 1;
        });
    }

    // ---------------------------------------------------------------------------------------
    // Next video, for autoplay while the app is hidden (section 4). Watch-next responses say what
    // plays next: autoplay.autoplay.sets[0].nextVideo (playlists, mixes) or .autoplayVideo
    // (suggestions), and the queue: playlistPanelRenderer (YouTube Music) or, on m.youtube.com,
    // singleColumnWatchNextResults.playlist.playlist. Keyed by the video the response is for.
    // Same approach as the original StreamShield (its commits 84418cd and d4e373e).
    // ---------------------------------------------------------------------------------------
    var nextByVideo = {};
    var nextByVideoKeys = [];

    function endpointOf(node) {
        var we = node && (node.watchEndpoint || (node.navigationEndpoint && node.navigationEndpoint.watchEndpoint));
        return we && typeof we.videoId === 'string' ? we : null;
    }

    // A queue entry is {playlistPanelVideoRenderer} or, on YouTube Music, a song/video pair:
    // {playlistPanelVideoWrapperRenderer: {primaryRenderer: {playlistPanelVideoRenderer}}}.
    function queueItem(entry) {
        if (!entry || typeof entry !== 'object') return null;
        if (entry.playlistPanelVideoRenderer) return entry.playlistPanelVideoRenderer;
        var w = entry.playlistPanelVideoWrapperRenderer;
        return (w && w.primaryRenderer && w.primaryRenderer.playlistPanelVideoRenderer) || null;
    }

    function queueItemId(item) {
        var e = endpointOf(item);
        return e ? e.videoId : (item && typeof item.videoId === 'string' ? item.videoId : '');
    }

    function captureNextVideo(obj) {
        if (!obj || typeof obj !== 'object' || Array.isArray(obj)) return;
        var current = endpointOf(obj.currentVideoEndpoint);
        // YouTube Music's watch-next response is recognised by its renderer when it does not name
        // the current video; the queue entry marked "selected" is the current song then.
        var musicNext = !!(obj.contents && obj.contents.singleColumnMusicWatchNextResultsRenderer);
        if (!current && !musicNext) return;   // only watch-next responses
        var found = { playlist: null, autoplay: null };
        var queues = [];
        (function walk(node, depth) {
            if (!node || typeof node !== 'object' || depth > MAX_WALK_DEPTH) return;
            if (Array.isArray(node)) {
                for (var i = 0; i < node.length; i++) walk(node[i], depth + 1);
                return;
            }
            for (var key in node) {
                if (!Object.prototype.hasOwnProperty.call(node, key)) continue;
                var value = node[key];
                if (!value || typeof value !== 'object') continue;
                if (key === 'nextVideo' && !found.playlist) found.playlist = endpointOf(value);
                else if (key === 'autoplayVideo' && !found.autoplay) found.autoplay = endpointOf(value);
                else if ((key === 'playlistPanelRenderer' || key === 'playlist') && Array.isArray(value.contents) &&
                    queues.length < 4) {
                    queues.push(value.contents);
                }
                walk(value, depth + 1);
            }
        })(obj, 0);

        var currentId = current ? current.videoId : '';
        var q, i;
        for (q = 0; q < queues.length && !currentId; q++) {
            for (i = 0; i < queues[q].length; i++) {
                var sel = queueItem(queues[q][i]);
                if (sel && sel.selected === true) { currentId = queueItemId(sel); break; }
            }
        }
        if (!currentId) return;
        // (A video's related list was reported before the filters ran: reportRelatedOf.)
        if (musicNext) {
            try { reportMusicQueue(queues, currentId); } catch (e) {}
            try { reportLyricsInfo(obj, queues, currentId); } catch (e) {}
        }
        // The current video's entry, found by id: contents can be a window of a long playlist, and
        // currentIndex is the position in the whole playlist, not in contents.
        var panel = null;
        for (q = 0; q < queues.length && !panel; q++) {
            for (i = 0; i < queues[q].length; i++) {
                if (queueItemId(queueItem(queues[q][i])) !== currentId) continue;
                panel = endpointOf(queueItem(queues[q][i + 1]));
                break;
            }
        }
        var next = found.playlist || panel || found.autoplay;
        // YouTube's pick from a blocked channel or with a filtered word (section 19): the first
        // video left in the list instead.
        if (next && next === found.autoplay && videoFiltered(next.videoId)) {
            next = firstListedEndpoint(obj, currentId);
            filterStats.autoplay++;
        }
        if (!next || next.videoId === currentId) return;
        if (!nextByVideo[currentId]) {
            nextByVideoKeys.push(currentId);
            if (nextByVideoKeys.length > 50) delete nextByVideo[nextByVideoKeys.shift()];
        }
        // YouTube Music always plays on through its queue (a radio when it runs out), so a song
        // counts as part of a playlist there.
        nextByVideo[currentId] = { endpoint: next, inPlaylist: !!(found.playlist || panel || musicNext) };
    }

    // YouTube Music's queue for a song: its radio (playlist "RDAMVM" + the song it started from)
    // or the album / playlist being played. The app keeps these lists for the Music tab's "For
    // you" as the songs YouTube Music plays after the seed song (no extra requests to YouTube).
    // Each list is reported once, and again only if it grew.
    var MUSIC_QUEUE_MAX = 50;
    var reportedQueues = Object.create(null);

    function runsText(t) {
        if (!t) return '';
        if (typeof t.simpleText === 'string') return t.simpleText;
        if (!Array.isArray(t.runs)) return '';
        return t.runs.map(function (r) { return (r && r.text) || ''; }).join('');
    }

    function artistChannelOf(item) {
        function runs(t) { return (t && Array.isArray(t.runs)) ? t.runs : []; }
        var by = artistRunOf(runs(item.shortBylineText)) || artistRunOf(runs(item.longBylineText));
        return by ? by.id : '';
    }

    // YouTube's related list for a video the player page opened (m.youtube's list under the
    // video and its end-screen suggestions), for Home's "For you": the app needs no request of
    // its own for videos that were watched. Reported once per video.
    var RELATED_MAX = 30;
    var RELATED_RENDERERS = ['videoWithContextRenderer', 'compactVideoRenderer', 'endScreenVideoRenderer'];
    var reportedRelated = Object.create(null);
    var reportedRelatedKeys = [];
    function relatedItem(r) {
        if (!r || typeof r.videoId !== 'string' || !VIDEO_ID_RE.test(r.videoId)) return null;
        var style = '';
        (r.thumbnailOverlays || []).forEach(function (o) {
            var s = o && o.thumbnailOverlayTimeStatusRenderer;
            if (s && typeof s.style === 'string') style = s.style;
        });
        var views = runsText(r.shortViewCountText) || runsText(r.viewCountText);
        if (style === 'LIVE' || style === 'SHORTS' || style === 'UPCOMING' || /watching/.test(views)) return null;
        var run = null;
        [r.shortBylineText, r.longBylineText].forEach(function (t) {
            if (!run && t && Array.isArray(t.runs) && t.runs[0]) run = t.runs[0];
        });
        function browseId(e) { return (e && e.browseEndpoint && e.browseEndpoint.browseId) || ''; }
        var thumb = r.channelThumbnail && r.channelThumbnail.channelThumbnailWithLinkRenderer;
        var channelId = browseId(run && run.navigationEndpoint) || browseId(thumb && thumb.navigationEndpoint);
        var dur = typeof r.lengthInSeconds === 'number' ? r.lengthInSeconds : durationSeconds(runsText(r.lengthText));
        return {
            id: r.videoId,
            title: runsText(r.headline) || runsText(r.title),
            channel: (run && run.text) || '',
            channelId: CHANNEL_ID_RE.test(channelId) ? channelId : '',
            dur: dur || 0,
            views: views,
            age: runsText(r.publishedTimeText)
        };
    }
    // A watch-next answer of m.youtube.com (not YouTube Music's, whose queue is reported by
    // captureNextVideo): its related list, read before the filters take anything out of it.
    function reportRelatedOf(obj) {
        if (!obj || typeof obj !== 'object' || Array.isArray(obj)) return;
        if (obj.contents && obj.contents.singleColumnMusicWatchNextResultsRenderer) return;
        var current = endpointOf(obj.currentVideoEndpoint);
        if (current && current.videoId) reportRelated(obj, current.videoId);
    }

    function reportRelated(obj, currentId) {
        if (isMusicSite() || isBrowsePage() || reportedRelated[currentId]) return;
        var byId = Object.create(null);
        var order = [];
        (function walk(node, depth) {
            if (!node || typeof node !== 'object' || depth > MAX_WALK_DEPTH) return;
            if (Array.isArray(node)) {
                for (var i = 0; i < node.length; i++) walk(node[i], depth + 1);
                return;
            }
            for (var key in node) {
                if (!Object.prototype.hasOwnProperty.call(node, key)) continue;
                var value = node[key];
                if (!value || typeof value !== 'object') continue;
                if (RELATED_RENDERERS.indexOf(key) >= 0) {
                    var it = relatedItem(value);
                    if (!it || it.id === currentId) continue;
                    var old = byId[it.id];
                    if (!old) {
                        if (order.length < RELATED_MAX) { byId[it.id] = it; order.push(it); }
                    } else {
                        // The end-screen entry knows the upload age, the list entry may not.
                        for (var f in it) if (!old[f] && it[f]) old[f] = it[f];
                    }
                    continue;
                }
                walk(value, depth + 1);
            }
        })(obj, 0);
        if (order.length < 3) return;
        reportedRelated[currentId] = true;
        reportedRelatedKeys.push(currentId);
        if (reportedRelatedKeys.length > 50) delete reportedRelated[reportedRelatedKeys.shift()];
        report('onRelatedList', JSON.stringify({ seed: currentId, items: order }));
    }

    function durationSeconds(text) {
        var parts = String(text || '').trim().split(':');
        if (parts.length < 2 || parts.length > 3) return 0;
        var sec = 0;
        for (var i = 0; i < parts.length; i++) {
            var n = parseInt(parts[i], 10);
            if (isNaN(n)) return 0;
            sec = sec * 60 + n;
        }
        return sec;
    }

    function reportMusicQueue(queues, currentId) {
        if (!isMusicSite() || isBrowsePage() || !queues.length) return;
        var contents = queues[0];
        for (var q = 0; q < queues.length; q++) {
            for (var c = 0; c < queues[q].length; c++) {
                if (queueItemId(queueItem(queues[q][c])) === currentId) { contents = queues[q]; q = queues.length; break; }
            }
        }
        var listId = '';
        var all = [];
        var ids = Object.create(null);
        for (var i = 0; i < contents.length && all.length < QUEUE_READ_MAX; i++) {
            var item = queueItem(contents[i]);
            var id = queueItemId(item);
            if (!VIDEO_ID_RE.test(id) || ids[id]) continue;
            ids[id] = true;
            var e = endpointOf(item);
            if (!listId && e && typeof e.playlistId === 'string') listId = e.playlistId;
            all.push({
                id: id,
                title: runsText(item.title),
                artist: runsText(item.shortBylineText) || runsText(item.longBylineText).split(' \u2022 ')[0],
                channelId: artistChannelOf(item),
                dur: durationSeconds(runsText(item.lengthText))
            });
        }
        // YouTube Music's automix after the list the address names (RDAMPL + that list) also
        // starts with the song playing, but it plays only after the list: not the upcoming songs.
        var pageList = '';
        try { pageList = new URL(location.href).searchParams.get('list') || ''; } catch (e) {}
        if (!(pageList && listId === 'RDAMPL' + pageList)) reportUpcoming(all, currentId, listId);
        // A temporary list (TLGG..., the app's own YouTube Music playlists played in YouTube
        // Music's queue) or YouTube Music's radio of one (RDAMPLTLGG...): the person's own choice,
        // not what YouTube Music plays after the song, so Music For you does not learn it.
        if (listId.indexOf('TLGG') !== -1) return;
        var radio = /^RDAMVM([A-Za-z0-9_-]{11})$/.exec(listId);
        var seed = radio ? radio[1] : currentId;
        var items = all.filter(function (it) { return it.id !== seed; }).slice(0, MUSIC_QUEUE_MAX);
        if (items.length < 3 || (reportedQueues[seed] || 0) >= items.length) return;
        reportedQueues[seed] = items.length;
        report('onMusicQueue', JSON.stringify({ seed: seed, list: listId, items: items }));
    }

    // ---- 20. Synced lyrics (config.lyrics; the app's Lyrics sheet) -----------------------------
    // YouTube Music's watch-next answer names the song as YouTube Music lists it (title, artist,
    // length: cleaner than a music video's own title) and its Lyrics tab (a browse id, MPLYt_...;
    // "unselectable" when YouTube has no lyrics for it). Reported once per song while "Synced
    // lyrics" is on, so the app finds YouTube's lyrics without a request of its own when LRCLIB
    // has none. The lyrics themselves are looked up by the app only when its sheet is opened.
    var reportedLyricsInfo = Object.create(null);
    var reportedLyricsKeys = [];

    function lyricsTabOf(obj) {
        var found = null;
        (function walk(node, depth) {
            if (found || !node || typeof node !== 'object' || depth > MAX_WALK_DEPTH) return;
            if (Array.isArray(node)) {
                for (var i = 0; i < node.length && !found; i++) walk(node[i], depth + 1);
                return;
            }
            var tab = node.tabRenderer;
            var be = tab && tab.endpoint && tab.endpoint.browseEndpoint;
            if (be && /^MPLYt_[A-Za-z0-9_-]+$/.test(be.browseId || '')) {
                found = { id: be.browseId, available: tab.unselectable !== true };
                return;
            }
            for (var key in node) {
                if (Object.prototype.hasOwnProperty.call(node, key) && node[key] && typeof node[key] === 'object') walk(node[key], depth + 1);
            }
        })(obj, 0);
        return found;
    }

    function reportLyricsInfo(obj, queues, currentId) {
        if (!config.lyrics || !isPlayerRole() || !isMusicSite() || !VIDEO_ID_RE.test(currentId)) return;
        var item = null;
        for (var q = 0; q < queues.length && !item; q++) {
            for (var i = 0; i < queues[q].length; i++) {
                var it = queueItem(queues[q][i]);
                if (queueItemId(it) === currentId) { item = it; break; }
            }
        }
        var tab = lyricsTabOf(obj);
        var info = {
            videoId: currentId,
            title: item ? runsText(item.title) : '',
            artist: item ? (runsText(item.shortBylineText) || runsText(item.longBylineText).split(' \u2022 ')[0]) : '',
            dur: item ? durationSeconds(runsText(item.lengthText)) : 0,
            lyricsId: tab ? tab.id : '',
            hasLyrics: !!(tab && tab.available)
        };
        var json = JSON.stringify(info);
        if (reportedLyricsInfo[currentId] === json) return;
        if (!(currentId in reportedLyricsInfo)) {
            reportedLyricsKeys.push(currentId);
            if (reportedLyricsKeys.length > 50) delete reportedLyricsInfo[reportedLyricsKeys.shift()];
        }
        reportedLyricsInfo[currentId] = json;
        report('onLyricsInfo', json);
    }

    // While the app's Lyrics sheet shows synced lyrics of the song playing here, the app hands
    // over the lines' start times once (setLyricTimes, ms of media time). The page then finds the
    // line playing at each 'timeupdate' (about 4 a second, already listened to) and reports it
    // only when it changes (onLyricLine {videoId, index}; -1 before the first line): about once
    // every few seconds while singing, and right after a seek. Nothing is reported while the app
    // is hidden or in PiP (nobody sees the sheet); seen again, the line is sent at once. A line
    // lights up LYRIC_LEAD_MS early, as timeupdate comes up to 250 ms after a line starts.
    var LYRIC_LEAD_MS = 200;
    var lyricTimes = { videoId: '', times: [], index: -2, reports: 0 };

    function lyricLineAt(times, ms) {
        var lo = 0, hi = times.length - 1, found = -1;
        while (lo <= hi) {
            var mid = (lo + hi) >> 1;
            if (times[mid] <= ms) { found = mid; lo = mid + 1; } else hi = mid - 1;
        }
        return found;
    }

    function checkLyricLine() {
        if (!lyricTimes.times.length || config.appVisible === false || config.pip || adActive) return;
        var video = hookedVideo || findVideo();
        if (!video || playingVideoId() !== lyricTimes.videoId) return;
        var index = lyricLineAt(lyricTimes.times, (video.currentTime || 0) * 1000 + LYRIC_LEAD_MS);
        if (index === lyricTimes.index) return;
        lyricTimes.index = index;
        lyricTimes.reports++;
        report('onLyricLine', JSON.stringify({ videoId: lyricTimes.videoId, index: index }));
    }

    function setLyricTimes(videoId, times) {
        var list = [];
        if (Array.isArray(times)) {
            for (var i = 0; i < times.length && i < 2000; i++) {
                var t = Number(times[i]);
                list.push(isFinite(t) && t >= 0 ? t : 0);
            }
        }
        lyricTimes = { videoId: String(videoId || ''), times: list, index: -2, reports: lyricTimes.reports };
        checkLyricLine();
    }

    // The songs YouTube Music plays from the current one on (the current song first), for the
    // app's up-next cache and for playing downloaded songs when the connection is gone.
    // Reported whenever they change.
    var QUEUE_READ_MAX = 100;
    var UPCOMING_MAX = 25;
    var lastUpcoming = '';
    function reportUpcoming(all, currentId, listId) {
        var at = -1;
        for (var i = 0; i < all.length; i++) {
            if (all[i].id === currentId) { at = i; break; }
        }
        if (at < 0) return;
        var upcoming = all.slice(at, at + UPCOMING_MAX);
        var key = listId + '|' + upcoming.map(function (it) { return it.id; }).join(',');
        if (key === lastUpcoming) return;
        lastUpcoming = key;
        report('onMusicUpcoming', JSON.stringify({ list: listId, current: currentId, items: upcoming }));
    }

    // Expose pure helpers for tests.
    var internals = { nextByVideo: nextByVideo };
    internals.setAutoplayDelay = function (ms) { AUTOPLAY_DELAY_MS = ms; };
    internals.setAdvanceDelays = function (first, musicFallback, queueWait) {
        ADVANCE_DELAY_MS = first;
        MUSIC_PAGE_FALLBACK_MS = musicFallback;
        if (typeof queueWait === 'number') QUEUE_WAIT_MS = queueWait;
    };
    internals.diag = function () { return diag; };
    internals.flushAvatars = flushAvatars;
    // Synced lyrics: the song and line times the app handed over, the line last reported, and how many reports.
    internals.lyrics = function () {
        return { videoId: lyricTimes.videoId, lines: lyricTimes.times.length, index: lyricTimes.index, reports: lyricTimes.reports };
    };

    // Captions YouTube's player read (json3, marked wireMagic "pb3"), for the app's Ask
    // (fetchTranscript): the newest one and when it came.
    var lastCaptions = null;
    var captionsCaught = 0;
    // Captions the player loaded, by the video showing then: with the user's captions on, the
    // player loads them as the video starts, and Ask can use them at once (December 2026: asking
    // the player for the track it already shows loads nothing, and Ask waited 8 s in vain).
    var captionsByVideo = {};
    function noteCaptions(obj) {
        if (obj && Array.isArray(obj.events)) {
            lastCaptions = { at: Date.now(), obj: obj };
            captionsCaught++;
            var vid = '';
            try { vid = currentVideoId(); } catch (e) {}
            if (vid) {
                captionsByVideo[vid] = obj;
                var ids = Object.keys(captionsByVideo);
                if (ids.length > 4) delete captionsByVideo[ids[0]];
            }
        }
    }
    // The player's caption address is also read back from the resource timings (fallback): keep
    // more of them than the default 250 on a long-running page, and once they are full, start
    // again (a full list records nothing new, the caption request included).
    var timingsCleared = 0;
    try {
        if (performance.setResourceTimingBufferSize) performance.setResourceTimingBufferSize(1500);
        performance.addEventListener('resourcetimingbufferfull', function () {
            timingsCleared++;
            try { performance.clearResourceTimings(); } catch (e) {}
        });
    } catch (e) {}
    // YouTube's page clears the resource timings itself (on a phone only 5 were left, December
    // 2026): caption addresses are also noted as they are recorded.
    var timedtextSeen = [];
    try {
        new PerformanceObserver(function (list) {
            list.getEntries().forEach(function (e) {
                if (e.name.indexOf('/api/timedtext') < 0) return;
                timedtextSeen.push(e.name);
                if (timedtextSeen.length > 20) timedtextSeen.shift();
            });
        }).observe({ type: 'resource', buffered: true });
    } catch (e) {}

    // YouTube keeps the viewer's caption choice in localStorage ("yt-player-caption-…"); selecting
    // a track to read it saved "captions on" there, so every later video showed captions
    // (December 2026). Ask puts them back as they were.
    function captionPrefs() {
        var saved = {};
        try {
            for (var i = 0; i < localStorage.length; i++) {
                var k = localStorage.key(i);
                if (k && k.indexOf('yt-player-caption') === 0) saved[k] = localStorage.getItem(k);
            }
        } catch (e) {}
        return saved;
    }
    function restoreCaptionPrefs(saved) {
        try {
            Object.keys(captionPrefs()).forEach(function (k) { if (!(k in saved)) localStorage.removeItem(k); });
            Object.keys(saved).forEach(function (k) { if (localStorage.getItem(k) !== saved[k]) localStorage.setItem(k, saved[k]); });
        } catch (e) {}
    }

    // ---------------------------------------------------------------------------------------
    // 19. Blocked channels and word filters (config.filters; Settings → Filters)
    // ---------------------------------------------------------------------------------------
    // The app filters its own lists (ContentFilter.kt); this does YouTube's pages, matching the
    // same way: a channel by its id or handle, by its name only when the video names neither (two
    // channels can share a name) or when it was blocked by name alone; a word or phrase as a whole
    // word of the title (both NFKC, lower case, plain quotes, single spaces), inside longer text in
    // scripts written without spaces (Chinese, Japanese, Korean, Thai, Lao, Khmer, Burmese).
    // - Lists in YouTube's answers (search, channels, under videos, end screens, continuations)
    //   lose the matching items before the page sees them (Home's For you gets the related list
    //   whole: reportRelatedOf runs first), in one walk per answer, and only while
    //   something is blocked or filtered. Never on YouTube Music, in a playlist being played (it
    //   plays as made), the page's own parts (title, channel header, description, comments), or a
    //   blocked channel's own videos on its own page. Each item's channel and title are noted by
    //   video id for the next point.
    // - Items drawn before the filters changed are hidden by stylesheet and marks (.ss-blocked) in
    //   the tidy pass, only when the page is seen: by what was noted, else by what the item shows
    //   (its /@handle link turned into the channel id with the links every answer carried).
    // - A title YouTube translated is also matched as the original the page shows (section 1/3).
    // - A whole page's answer is read before m.youtube changes the address, so only a
    //   continuation counts as the channel page shown.
    // - Autoplay: YouTube's pick for after the video, when it is filtered, gives way to the first
    //   video left in the list (the app's background autoplay; YouTube's own countdown keeps its).
    // - The Shorts tab: its sequence names each Short only by id, but the entry's params (a
    //   protobuf) hold the Short's channel id (checked on 17 live entries, 24 Dec 2026), so
    //   entries of blocked channels are dropped. A Short whose own data matches (its title, its
    //   channel, or with config.filters.ai YouTube's "Made with AI" label, which is only on the
    //   video's own page) is skipped when it comes on screen, as a swipe would: the page's own
    //   hidden "Next video" / "Previous video" buttons, in the direction the person was going.
    //   The Short the tab started on or the app opened is never skipped.
    // A video opened directly (a link, the app's lists) is never touched: its player response,
    // its own page parts and the Short opened stay.
    function unicodeRe(source, flags, fallback) {
        try { return new RegExp(source, flags); } catch (e) { return fallback; }
    }
    var WORD_CHAR = unicodeRe('[\\p{L}\\p{N}\\p{M}]', 'u', /[A-Za-z0-9\u00C0-\u024F\u0370-\u1FFF]/);
    var NO_SPACE_SCRIPT = unicodeRe('[\\p{Script=Han}\\p{Script=Hiragana}\\p{Script=Katakana}\\p{Script=Hangul}' +
        '\\p{Script=Thai}\\p{Script=Lao}\\p{Script=Khmer}\\p{Script=Myanmar}]', 'u', /[\u0E00-\u0FFF\u1000-\u109F\u1780-\u17FF\u3040-\u30FF\u3400-\u9FFF\uAC00-\uD7AF]/);
    var FILTER_SPACES = unicodeRe('[\\s\\p{Z}]+', 'gu', /\s+/g);
    var filterState = { key: '', active: false, ai: false, version: 0, ids: {}, handles: {}, names: {}, lone: {}, words: [] };
    var filterStats = { pruned: 0, marked: 0, reels: 0, skipped: 0, ai: 0, autoplay: 0 };
    var filterInfo = Object.create(null);   // video id -> { c: channel id, h: handle, n: name, t: title }
    var filterInfoCount = 0;
    var FILTER_INFO_MAX = 3000;
    // Channel ids by handle, noted from the channel links in every answer (the ad walk, section 2,
    // also while nothing is filtered): m.youtube's items link their channel as /@handle, and a
    // channel blocked from the app's menus is known by its id. Items drawn before a block are
    // matched through it (domItemFiltered).
    var handleChannels = Object.create(null);
    var handleChannelCount = 0;
    var HANDLE_CHANNELS_MAX = 5000;
    var filteredObjects = typeof WeakMap === 'function' ? new WeakMap() : null;
    // Video items of YouTube's lists (m.youtube.com, and www's forms).
    var FILTER_ITEM_KEYS = { videoWithContextRenderer: 1, compactVideoRenderer: 1, videoRenderer: 1, gridVideoRenderer: 1,
        videoCardRenderer: 1, reelItemRenderer: 1, shortsLockupViewModel: 1, lockupViewModel: 1, endScreenVideoRenderer: 1 };
    // Not walked: the player response, a playlist being played, playlist pages (each plays as
    // made), the page's panels (description, comments), YouTube's entity store and header.
    var FILTER_SKIP_KEYS = { playerResponse: 1, playlist: 1, playlistPanelRenderer: 1, playlistVideoListRenderer: 1,
        engagementPanels: 1, frameworkUpdates: 1, microformat: 1, topbar: 1 };
    // Parts of an item that may name other channels than its own.
    var ITEM_CHANNEL_SKIP = { menu: 1, menuOnTap: 1, menuButton: 1, detailedMetadataSnippets: 1, descriptionSnippet: 1,
        thumbnailOverlays: 1, inlinePlaybackEndpoint: 1, accessibility: 1, loggingDirectives: 1 };

    function ownKey(o, k) {
        return Object.prototype.hasOwnProperty.call(o, k);
    }

    function noteHandleChannel(be) {
        var url = be.canonicalBaseUrl;
        if (typeof url !== 'string' || url.charAt(1) !== '@' || url.charAt(0) !== '/') return;
        var id = be.browseId;
        if (typeof id !== 'string' || id.length !== 24 || id.indexOf('UC') !== 0) return;
        // As the address shows it (the DOM link is the same text); normHandle only when matching.
        if (handleChannels[url] === id) return;
        if (!(url in handleChannels)) {
            if (handleChannelCount >= HANDLE_CHANNELS_MAX) {
                handleChannels = Object.create(null);
                handleChannelCount = 0;
            }
            handleChannelCount++;
        }
        handleChannels[url] = id;
    }

    function normText(s) {
        s = String(s == null ? '' : s);
        if (!s) return '';
        try { s = s.normalize('NFKC'); } catch (e) {}
        return s.toLowerCase().replace(/[\u2018\u2019\u201B\u2032]/g, "'").replace(/[\u201C\u201D\u2033]/g, '"')
            .replace(FILTER_SPACES, ' ').trim();
    }

    function normHandle(h) {
        h = String(h == null ? '' : h).trim();
        if (!h) return '';
        h = h.slice(h.lastIndexOf('/') + 1);
        try { h = decodeURIComponent(h); } catch (e) {}
        h = h.replace(/^@/, '').trim();
        if (!h) return '';
        try { h = h.normalize('NFKC'); } catch (e) {}
        return '@' + h.toLowerCase();
    }

    function isWordChar(ch) {
        return !!ch && WORD_CHAR.test(ch);
    }

    function charBefore(t, i) {
        var c = t.charCodeAt(i - 1);
        return (c >= 0xDC00 && c <= 0xDFFF && i >= 2) ? t.slice(i - 2, i) : t.charAt(i - 1);
    }

    function charAtPoint(t, i) {
        var c = t.charCodeAt(i);
        return (c >= 0xD800 && c <= 0xDBFF && i + 1 < t.length) ? t.slice(i, i + 2) : t.charAt(i);
    }

    function wordPattern(word) {
        var t = normText(word);
        if (!t) return null;
        var first = charAtPoint(t, 0);
        var last = charBefore(t, t.length);
        return { t: t, s: isWordChar(first) && !NO_SPACE_SCRIPT.test(first), e: isWordChar(last) && !NO_SPACE_SCRIPT.test(last) };
    }

    function wordIn(t, w) {
        var from = 0;
        while (from <= t.length - w.t.length) {
            var i = t.indexOf(w.t, from);
            if (i < 0) return false;
            var end = i + w.t.length;
            if ((!w.s || i === 0 || !isWordChar(charBefore(t, i))) && (!w.e || end >= t.length || !isWordChar(charAtPoint(t, end)))) return true;
            from = i + 1;
        }
        return false;
    }

    function blockedChannel(id, handle, name) {
        if (id && filterState.ids[id]) return true;
        var h = normHandle(handle);
        if (h && filterState.handles[h]) return true;
        var n = normText(name);
        if (!n) return false;
        if (filterState.lone[n]) return true;
        return !id && !h && !!filterState.names[n];
    }

    function blockedTitle(title) {
        if (!filterState.words.length || !title) return false;
        var t = normText(title);
        for (var i = 0; i < filterState.words.length; i++) {
            if (wordIn(t, filterState.words[i])) return true;
        }
        return false;
    }

    /** Reads config.filters again when it changed; true when it did. */
    function rebuildFilters() {
        var f = config.filters && typeof config.filters === 'object' ? config.filters : {};
        var key = '';
        try { key = JSON.stringify(f); } catch (e) {}
        if (key === filterState.key) return false;
        var next = { key: key, active: false, ai: !!f.ai, version: filterState.version + 1, ids: Object.create(null),
            handles: Object.create(null), names: Object.create(null), lone: Object.create(null), words: [] };
        var count = 0;
        (Array.isArray(f.channels) ? f.channels : []).forEach(function (c) {
            if (!c || typeof c !== 'object') return;
            var id = typeof c.i === 'string' && c.i.indexOf('UC') === 0 ? c.i : '';
            var h = normHandle(c.h);
            var n = normText(c.n);
            if (id) next.ids[id] = true;
            if (h) next.handles[h] = true;
            if (n) {
                next.names[n] = true;
                if (!id && !h) next.lone[n] = true;
            }
            if (id || h || n) count++;
        });
        (Array.isArray(f.words) ? f.words : []).forEach(function (w) {
            var p = wordPattern(w);
            if (p) next.words.push(p);
        });
        next.active = count > 0 || next.words.length > 0;
        filterState = next;
        return true;
    }
    rebuildFilters();

    function jsonText(t) {
        if (!t) return '';
        if (typeof t === 'string') return t;
        if (typeof t.content === 'string') return t.content;
        return runsText(t);
    }

    function handleOf(url) {
        return typeof url === 'string' && url.indexOf('/@') === 0 ? url : '';
    }

    function channelRun(text) {
        var runs = text && text.runs;
        if (!Array.isArray(runs)) return null;
        for (var i = 0; i < runs.length; i++) {
            var be = runs[i] && runs[i].navigationEndpoint && runs[i].navigationEndpoint.browseEndpoint;
            if (be && typeof be.browseId === 'string' && CHANNEL_ID_RE.test(be.browseId)) {
                return { c: be.browseId, h: handleOf(be.canonicalBaseUrl), n: String(runs[i].text || '') };
            }
        }
        return null;
    }

    // A channel's browse endpoint anywhere in an item but its menus (a lockup has it in its avatar).
    function channelIn(node, depth) {
        if (!node || typeof node !== 'object' || depth > 10) return null;
        var be = node.browseEndpoint;
        if (be && typeof be.browseId === 'string' && CHANNEL_ID_RE.test(be.browseId)) {
            return { c: be.browseId, h: handleOf(be.canonicalBaseUrl), n: '' };
        }
        for (var k in node) {
            if (!ownKey(node, k) || ITEM_CHANNEL_SKIP[k]) continue;
            var v = node[k];
            if (v && typeof v === 'object') {
                var found = channelIn(v, depth + 1);
                if (found) return found;
            }
        }
        return null;
    }

    // A Short's channel from its endpoint's params (a protobuf holding the channel id as text).
    function reelChannel(reel) {
        var p = reel && typeof reel.params === 'string' ? reel.params : '';
        if (!p) return '';
        try {
            var bytes = atob(decodeURIComponent(p).replace(/-/g, '+').replace(/_/g, '/'));
            var m = bytes.match(/UC[A-Za-z0-9_-]{22}/g);
            return m && m.length === 1 ? m[0] : '';
        } catch (e) {
            return '';
        }
    }

    function reelOf(r) {
        return (r.onTap && r.onTap.innertubeCommand && r.onTap.innertubeCommand.reelWatchEndpoint) ||
            (r.navigationEndpoint && r.navigationEndpoint.reelWatchEndpoint) || null;
    }

    function rememberFilterInfo(id, info) {
        if (!(id in filterInfo)) {
            if (filterInfoCount >= FILTER_INFO_MAX) {
                filterInfo = Object.create(null);
                filterInfoCount = 0;
            }
            filterInfoCount++;
        }
        filterInfo[id] = info;
    }

    function itemFilterInfo(r) {
        var reel = reelOf(r);
        var id = typeof r.videoId === 'string' ? r.videoId
            : (typeof r.contentId === 'string' ? r.contentId : (reel && typeof reel.videoId === 'string' ? reel.videoId : ''));
        var lockup = r.metadata && r.metadata.lockupMetadataViewModel;
        var title = jsonText(r.headline) || jsonText(r.title) || (lockup && jsonText(lockup.title)) ||
            (r.overlayMetadata && jsonText(r.overlayMetadata.primaryText)) || '';
        var ch = channelRun(r.shortBylineText) || channelRun(r.longBylineText) || channelRun(r.ownerText) || channelIn(r, 0);
        var info = { c: ch ? ch.c : '', h: ch ? ch.h : '', n: ch ? ch.n : '', t: title };
        if (!info.c && reel) info.c = reelChannel(reel);
        else if (info.c && info.h) noteHandleChannel({ browseId: info.c, canonicalBaseUrl: info.h });
        if (!info.n) info.n = jsonText(r.shortBylineText) || jsonText(r.longBylineText) || jsonText(r.ownerText);
        if (id) rememberFilterInfo(id, info);
        info.id = id;
        return info;
    }

    function filterItemOf(el) {
        if (!el || typeof el !== 'object' || Array.isArray(el)) return null;
        var k;
        for (k in el) {
            if (FILTER_ITEM_KEYS[k] && el[k] && typeof el[k] === 'object') return el[k];
        }
        var c = el.richItemRenderer && el.richItemRenderer.content;
        if (c && typeof c === 'object') {
            for (k in c) {
                if (FILTER_ITEM_KEYS[k] && c[k] && typeof c[k] === 'object') return c[k];
            }
        }
        return null;
    }

    // The original of a title YouTube translated, when this page knows it (section 1: the video's
    // own player response, or YouTube's oEmbed for list items); the page shows that one.
    function originalTitleOf(id) {
        return (id && (originalTitles[id] || listTitles[id])) || '';
    }

    function titleKnown(id) {
        return !!id && (id in originalTitles || id in listTitles);
    }

    /**
     * [own]: the channel whose page this is; its own videos stay there. A filtered word in either
     * the title YouTube sent or its original (shown when "Original audio and titles" restored it).
     */
    function infoFiltered(info, own, id) {
        if (!(own && info.c === own) && blockedChannel(info.c, info.h, info.n)) return true;
        if (blockedTitle(info.t)) return true;
        var original = originalTitleOf(id);
        return !!original && original !== info.t && blockedTitle(original);
    }

    function videoFiltered(id) {
        var info = id && filterState.active ? filterInfo[id] : null;
        return !!info && infoFiltered(info, '', id);
    }

    function onChannelPage() {
        return /^\/(@|channel\/|c\/|user\/)/.test(location.pathname);
    }

    function ownChannelOf(obj) {
        var m = (obj.metadata && obj.metadata.channelMetadataRenderer) ||
            (obj.response && obj.response.metadata && obj.response.metadata.channelMetadataRenderer);
        if (m && typeof m.externalId === 'string') return m.externalId;
        // A continuation of the channel page shown (more of its videos as it scrolls). A whole page
        // without the channel's data is another page, even while the address still names the
        // channel: m.youtube reads the next page's answer before it changes the address (a search
        // opened from a blocked channel's page keeps its filtering).
        var r = obj.response && typeof obj.response === 'object' ? obj.response : obj;
        var continuation = !r.contents && !r.header &&
            !!(r.onResponseReceivedActions || r.onResponseReceivedEndpoints || r.onResponseReceivedCommands || r.continuationContents);
        return continuation && pageChannel && onChannelPage() ? pageChannel.id : '';
    }

    function emptyList(a) {
        return Array.isArray(a) && a.length === 0;
    }

    // A shelf or section whose list is empty (checked only after the walk took videos out of it).
    function emptiedShelf(el) {
        var s;
        if ((s = el.gridShelfViewModel)) return emptyList(s.contents);
        if ((s = el.reelShelfRenderer)) return emptyList(s.items);
        if ((s = el.itemSectionRenderer)) return emptyList(s.contents);
        if ((s = el.horizontalCardListRenderer)) return emptyList(s.cards);
        if ((s = el.shelfRenderer)) {
            var c = s.content || {};
            var list = c.verticalListRenderer || c.horizontalListRenderer || c.expandedShelfContentsRenderer;
            return !!list && emptyList(list.items);
        }
        if ((s = el.richSectionRenderer) && s.content && s.content.richShelfRenderer) return emptyList(s.content.richShelfRenderer.contents);
        return false;
    }

    /** Returns the number of videos taken out below [node]. */
    function pruneFiltered(node, depth, own) {
        if (!node || typeof node !== 'object' || depth > MAX_WALK_DEPTH) return 0;
        var removed = 0;
        if (Array.isArray(node)) {
            for (var i = node.length - 1; i >= 0; i--) {
                var item = filterItemOf(node[i]);
                if (item) {
                    var info = itemFilterInfo(item);
                    if (infoFiltered(info, own, info.id)) {
                        node.splice(i, 1);
                        removed++;
                        filterStats.pruned++;
                    }
                } else {
                    var inside = pruneFiltered(node[i], depth + 1, own);
                    removed += inside;
                    // A shelf whose videos all went goes too: its title stayed alone (an empty
                    // "Shorts" shelf, which Hide Shorts no longer recognised without its Shorts).
                    if (inside > 0 && node[i] && typeof node[i] === 'object' && emptiedShelf(node[i])) node.splice(i, 1);
                }
            }
            return removed;
        }
        for (var key in node) {
            if (!ownKey(node, key) || FILTER_SKIP_KEYS[key]) continue;
            var value = node[key];
            if (value && typeof value === 'object') removed += pruneFiltered(value, depth + 1, own);
        }
        return removed;
    }

    /** Takes the filtered videos out of a YouTube answer's lists (in place, once per answer and filters). */
    function filterLists(obj) {
        if (!filterState.active || isMusicSite() || isShortsRole() || isPlayerResponse(obj)) return;
        if (filteredObjects) {
            if (filteredObjects.get(obj) === filterState.version) return;
            filteredObjects.set(obj, filterState.version);
        }
        pruneFiltered(obj, 0, ownChannelOf(obj));
    }

    /** The first video left in a watch-next answer's list (not [currentId]), for autoplay. */
    function firstListedEndpoint(obj, currentId) {
        var found = null;
        (function walk(node, depth) {
            if (found || !node || typeof node !== 'object' || depth > MAX_WALK_DEPTH) return;
            if (Array.isArray(node)) {
                for (var i = 0; i < node.length && !found; i++) walk(node[i], depth + 1);
                return;
            }
            for (var key in node) {
                if (found) return;
                if (!ownKey(node, key) || FILTER_SKIP_KEYS[key]) continue;
                var value = node[key];
                if (!value || typeof value !== 'object') continue;
                if (key === 'videoWithContextRenderer' || key === 'compactVideoRenderer') {
                    var e = endpointOf(value);
                    if (e && e.videoId !== currentId && !videoFiltered(e.videoId)) found = e;
                    continue;
                }
                walk(value, depth + 1);
            }
        })(obj, 0);
        return found;
    }

    // ---- Items drawn before the filters changed (tidy pass, page seen) ----
    var FILTERS_CSS = 'html.ss-filtering .ss-blocked { display: none !important; }';
    var FILTER_ITEMS = 'ytm-video-with-context-renderer, ytm-compact-video-renderer, ytm-video-card-renderer, ' +
        'yt-lockup-view-model, ytm-rich-item-renderer, ytm-shorts-lockup-view-model, ytm-shorts-lockup-view-model-v2, ytm-reel-item-renderer';
    var filterMarks = 0;

    function domItemId(el) {
        var id = itemVideoId(el);
        if (id) return id;
        var a = el.querySelector(SHORTS_LINK);
        var m = a && /\/shorts\/([A-Za-z0-9_-]{11})/.exec(a.getAttribute('href') || '');
        return m ? m[1] : '';
    }

    function domItemFiltered(el, id) {
        var info = filterInfo[id];
        if (!info) {
            // From an answer read before anything was filtered: what the item itself shows.
            // A /@handle link names its channel id through the links YouTube's answers carried.
            var titleEl = itemTitleElement(el);
            var link = el.querySelector('a[href^="/@"], a[href^="/channel/UC"]');
            var href = link ? String(link.getAttribute('href') || '') : '';
            var byId = /^\/channel\/(UC[A-Za-z0-9_-]{22})/.exec(href);
            var byHandle = /^\/@[^\/?#]+/.exec(href);
            var handle = byHandle ? byHandle[0] : '';
            var byline = el.querySelector('.ytmBadgeAndBylineRendererItemByline');
            info = { c: byId ? byId[1] : (handle && handleChannels[handle]) || '', h: handle,
                n: byline ? byline.textContent : '', t: titleEl ? titleEl.textContent : '' };
        }
        return infoFiltered(info, pageChannel && onChannelPage() ? pageChannel.id : '', id);
    }

    function markFiltered() {
        var root = document.documentElement;
        if (!root || !root.classList) return;
        var on = filterState.active && !isMusicSite() && !isShortsRole();
        setClass(root, 'ss-filtering', on);
        if (filterMarks > 0) {
            // Shown again when the filters changed or YouTube reused the element for another video.
            var marked = document.querySelectorAll('.ss-blocked');
            filterMarks = marked.length;
            for (var m = 0; m < marked.length; m++) {
                var el = marked[m];
                var memo = el.__ssFilter;
                if (!on || !memo || memo.v !== filterState.version || domItemId(el) !== memo.id) {
                    el.classList.remove('ss-blocked');
                    el.__ssFilter = null;
                    filterMarks--;
                }
            }
        }
        if (!on) return;
        var items = document.querySelectorAll(FILTER_ITEMS);
        for (var i = 0; i < items.length && i < 800; i++) {
            var it = items[i];
            var id = domItemId(it);
            var seen = it.__ssFilter;
            // Looked at again when the original of a translated title arrived (section 3).
            var known = titleKnown(id);
            if (seen && seen.v === filterState.version && seen.id === id && seen.o === known) continue;
            it.__ssFilter = { v: filterState.version, id: id, o: known };
            // Never the page's own parts (title, channel header, description, comments).
            if (!id || it.closest(SHORTS_NOT_ITEMS) || it.querySelector(SHORTS_PAGE_PARTS)) continue;
            if (domItemFiltered(it, id)) {
                it.classList.add('ss-blocked');
                filterMarks++;
                filterStats.marked++;
            }
        }
    }

    // ---- The Shorts tab ----
    var shortsIndex = Object.create(null);    // Short id -> its place in the sequences seen
    var shortsIndexCount = 0;
    var shortsExempt = Object.create(null);   // the Short the tab started on, Shorts the app opened
    var shortsChecked = Object.create(null);  // id -> filters version it was found clean with
    var shortsSkippedIds = Object.create(null);
    var reelsSeen = Object.create(null);      // ids whose own data (and label) arrived
    var aiShorts = Object.create(null);
    var shortsAt = { id: '', prev: '' };
    // YouTube's article on "How this content was made" disclosures, linked from the "Made with AI"
    // label in every language (seen in English, German and Hindi, 24 Dec 2026). The article is
    // about all such disclosures: its "Disclosure types" name only "Made with AI", and the other
    // one, "Captured with a camera" (Content Credentials, no edits), has its own article
    // (answer/15446725). A camera disclosure was never seen live: one that links its own article is
    // not taken for AI; one that linked only the general article would be (a known risk, said in
    // the setting's Learn more).
    var AI_DISCLOSURE_ANSWER = 'answer/15447836';
    var CAMERA_DISCLOSURE_ANSWER = 'answer/15446725';
    if (isShortsRole()) shortsExempt[currentVideoId()] = true;

    function dropBlockedReels(obj) {
        if (!Array.isArray(obj.entries)) return;
        var current = currentVideoId();
        if (filterState.active) {
            for (var i = obj.entries.length - 1; i >= 0; i--) {
                var reel = obj.entries[i] && obj.entries[i].command && obj.entries[i].command.reelWatchEndpoint;
                if (!reel || reel.videoId === current) continue;
                var channel = reelChannel(reel);
                if (channel && blockedChannel(channel, '', '')) {
                    obj.entries.splice(i, 1);
                    filterStats.reels++;
                }
            }
        }
        for (var j = 0; j < obj.entries.length && shortsIndexCount < 5000; j++) {
            var id = reelEntryId(obj.entries[j]);
            if (id && !(id in shortsIndex)) shortsIndex[id] = shortsIndexCount++;
        }
    }

    function madeWithAi(panels) {
        for (var i = 0; i < panels.length; i++) {
            var content = panels[i] && panels[i].engagementPanelSectionListRenderer && panels[i].engagementPanelSectionListRenderer.content;
            var items = content && content.structuredDescriptionContentRenderer && content.structuredDescriptionContentRenderer.items;
            if (!Array.isArray(items)) continue;
            for (var j = 0; j < items.length; j++) {
                var section = items[j] && items[j].howThisWasMadeSectionViewModel;
                if (!section) continue;
                var text = JSON.stringify(section);
                if (text.indexOf(AI_DISCLOSURE_ANSWER) !== -1 && text.indexOf(CAMERA_DISCLOSURE_ANSWER) === -1) return true;
            }
        }
        return false;
    }

    // A Short's own data (reel_item_watch: its player response and its description panels).
    function noteReel(obj) {
        var vd = obj.playerResponse && obj.playerResponse.videoDetails;
        var id = vd && typeof vd.videoId === 'string' ? vd.videoId : '';
        if (!id) return;
        reelsSeen[id] = true;
        if (Array.isArray(obj.engagementPanels) && madeWithAi(obj.engagementPanels)) aiShorts[id] = true;
        if (id === currentVideoId()) setTimeout(skipFilteredShort, 0);
    }

    function pressShortsButton(back) {
        var buttons = document.querySelectorAll('.ytShortsCarouselShortsA11yNavButton');
        if (buttons.length < 2) buttons = document.querySelectorAll('shorts-carousel .hidden-a11y-nav button');
        var button = buttons.length >= 2 ? buttons[back ? 0 : 1] : null;
        if (!button || button.disabled) return false;
        button.click();
        return true;
    }

    /** The Short on screen is blocked, filtered or (with the setting) made with AI: on to the next. */
    function skipFilteredShort() {
        if (!isShortsRole()) return;
        var id = currentVideoId();
        if (!id) return;
        if (id !== shortsAt.id) {
            shortsAt.prev = shortsAt.id;
            shortsAt.id = id;
        }
        if (!(filterState.active || filterState.ai) || shortsExempt[id] || shortsSkippedIds[id] ||
            shortsChecked[id] === filterState.version) return;
        var d = detailsFor(id);
        var ai = filterState.ai && !!aiShorts[id];
        var hit = ai || (!!d && filterState.active && (blockedChannel(d.channelId, '', d.author) || blockedTitle(d.title)));
        if (!hit) {
            // Clean once its details (and, for the label, its own data) are known.
            if (d && (!filterState.ai || reelsSeen[id])) shortsChecked[id] = filterState.version;
            return;
        }
        var a = shortsIndex[shortsAt.prev];
        var b = shortsIndex[id];
        var back = typeof a === 'number' && typeof b === 'number' && b < a;
        if (!pressShortsButton(back)) return;
        shortsSkippedIds[id] = true;
        if (ai) filterStats.ai++;
        else filterStats.skipped++;
    }

    internals.filters = function () {
        return { active: filterState.active, ai: filterState.ai, version: filterState.version, pruned: filterStats.pruned,
            marked: filterStats.marked, reels: filterStats.reels, skipped: filterStats.skipped, aiSkipped: filterStats.ai,
            autoplay: filterStats.autoplay, known: filterInfoCount, handles: handleChannelCount };
    };
    // The matching itself, for the tests (the same cases as ContentFilterTest).
    internals.filterTitle = function (title) { return blockedTitle(title); };
    internals.filterChannel = function (id, handle, name) { return blockedChannel(id || '', handle || '', name || ''); };

    (function installJsonHooks() {
        var nativeParse = JSON.parse;
        JSON.parse = function (text, reviver) {
            var result = nativeParse.apply(this, arguments);
            if (result && typeof result === 'object' && result.wireMagic === 'pb3') noteCaptions(result);
            if (result && typeof result === 'object' && typeof text === 'string' &&
                text.length > 64 && text.indexOf('responseContext') !== -1) {
                try { noteDetails(result); } catch (e) {}
                if (config.adBlock) {
                    try { pruneResponse(result); } catch (e) {}
                }
            }
            return result;
        };
        try { JSON.parse.toString = function () { return nativeParse.toString(); }; } catch (e) {}

        if (window.Response && Response.prototype && Response.prototype.json) {
            var nativeJson = Response.prototype.json;
            Response.prototype.json = function () {
                return nativeJson.apply(this, arguments).then(function (data) {
                    if (data && data.wireMagic === 'pb3') noteCaptions(data);
                    try { noteDetails(data); } catch (e) {}
                    try { pruneResponse(data); } catch (e) {}
                    return data;
                });
            };
        }

        // XMLHttpRequest with responseType 'json': the browser parses the body itself, so neither
        // hook above sees it. Prune the parsed object when the page reads xhr.response (the same
        // object is returned on every read, and pruneResponse skips objects it has done).
        var xhrProto = window.XMLHttpRequest && XMLHttpRequest.prototype;
        var responseDesc = xhrProto && Object.getOwnPropertyDescriptor(xhrProto, 'response');
        if (responseDesc && responseDesc.get && responseDesc.configurable) {
            try {
                Object.defineProperty(xhrProto, 'response', {
                    configurable: true,
                    enumerable: responseDesc.enumerable,
                    get: function () {
                        var value = responseDesc.get.call(this);
                        if (value && typeof value === 'object' && this.responseType === 'json' && this.readyState === 4) {
                            try { noteDetails(value); } catch (e) {}
                            try { pruneResponse(value); } catch (e) {}
                        }
                        return value;
                    }
                });
            } catch (e) {}
        }

        // Inline <script> globals. They are declared with `var ytInitialPlayerResponse = {...}`,
        // which goes through this setter because the property already exists on window.
        ['ytInitialPlayerResponse', 'ytInitialData'].forEach(function (name) {
            var stored = window[name];
            try {
                Object.defineProperty(window, name, {
                    configurable: true,
                    enumerable: true,
                    get: function () { return stored; },
                    set: function (value) {
                        try { noteDetails(value); } catch (e) {}
                        try { pruneResponse(value); } catch (e) {}
                        stored = value;
                    }
                });
                if (stored) {
                    noteDetails(stored);
                    pruneResponse(stored);
                }
            } catch (e) {}
        });
    })();

    // Start-up timing for in-page navigation: YouTube changes the URL with history.pushState once
    // the next page's data has arrived, so the user's tap is the real start. Ads pruned and timers
    // shortened since that tap belong to the new video.
    var lastTapAt = 0;
    var sinceTap = { pruned: 0, boosted: 0 };
    var navStartAt = 0;        // YouTube's own navigation-start events (see markNavigationStart)
    var NAV_WINDOW_MS = 10000;
    window.addEventListener('click', function () {
        lastTapAt = Date.now();
        sinceTap = { pruned: 0, boosted: 0 };
    }, true);

    function onUrlChanged() {
        setTimeout(endNavFade, 80);
        // The Shorts tab moved to another Short (section 19).
        if (isShortsRole()) setTimeout(function () { try { skipFilteredShort(); } catch (e) {} }, 0);
        // Another video or Short: the last one's dislike count goes at once (section 9).
        try { refreshDislikeCount(); } catch (e) {}
        // Another song on YouTube Music: its own like state on the song screen's thumb at once.
        if (isMusicSite() && pageSeen()) try { markMusicLike(); } catch (e) {}
        try { maybeResumeTapped(); } catch (e) {}
        try { noteOpenUrl(); } catch (e) {}
        if (!diag) return;
        var id = currentVideoId();
        if (id === diag.videoId) return;   // same video (e.g. a replaceState adding &t=)
        if (diag.fresh && !diag.videoId && id === loadedVideoId) {
            // The loaded page's own video (YouTube rewriting its address): still timed from the
            // page's start.
            diag.videoId = id;
            watchPageReady();
            return;
        }
        var now = Date.now();
        var fresh;
        if (now - lastTapAt < NAV_WINDOW_MS) {
            fresh = newDiag(id, lastTapAt);
            fresh.pruned = sinceTap.pruned;
            fresh.boosted = sinceTap.boosted;
        } else if (now - navStartAt < NAV_WINDOW_MS && !diag.videoId) {
            fresh = newDiag(id, diag.navAt);
            fresh.pruned = diag.pruned;
            fresh.boosted = diag.boosted;
        } else {
            fresh = newDiag(id, now);    // e.g. autoplay moving on
        }
        diag = fresh;
    }

    (function hookHistory() {
        ['pushState', 'replaceState'].forEach(function (name) {
            var original = history[name];
            if (typeof original !== 'function') return;
            try {
                history[name] = function () {
                    var before = location.href;
                    var result = original.apply(this, arguments);
                    if (location.href !== before) {
                        try { markWatchPage(); } catch (e) {}
                        try { markShortsPage(); } catch (e) {}
                        try { onUrlChanged(); } catch (e) {}
                        try { noteNativeAddress(false); } catch (e) {}
                    }
                    return result;
                };
            } catch (e) {}
        });
        window.addEventListener('popstate', function () {
            try { markWatchPage(); } catch (e) {}
            try { markShortsPage(); } catch (e) {}
            try { onUrlChanged(); } catch (e) {}
            try { noteNativeAddress(true); } catch (e) {}
        });
    })();

    // YouTube's player can hold playback back with a 17 s timer whose callback is a bound
    // (native-code) function. uBlock Origin's YouTube filters shorten exactly these timers
    // ("nano-stb, [native code], 17000, 0.001": 17000 ms x 0.001 = 17 ms); same rule here.
    // Only delays of exactly 17000 ms with a native-code callback are touched.
    var BOOST_DELAY_MS = 17000;
    (function installTimerBoost() {
        var nativeSetTimeout = window.setTimeout;
        var fnToString = Function.prototype.toString;
        window.setTimeout = function (callback, delay) {
            if (config.adBlock && delay === BOOST_DELAY_MS && typeof callback === 'function') {
                try {
                    if (fnToString.call(callback).indexOf('[native code]') !== -1) {
                        arguments[1] = Math.round(BOOST_DELAY_MS * 0.001);
                        if (diag) diag.boosted++;
                        sinceTap.boosted++;
                    }
                } catch (e) {}
            }
            return nativeSetTimeout.apply(this, arguments);
        };
        try { window.setTimeout.toString = function () { return fnToString.call(nativeSetTimeout); }; } catch (e) {}
    })();

    // YouTube's page scheduler (scheduler.js) queues the steps that finish a loaded watch page
    // (player controls, title, the list under the video) with requestIdleCallback and a 3000 ms
    // timeout. In the app's WebView a YouTube page whose loading spinner is turning never gets
    // idle time, so each step ran only when its timeout expired: two of them in a row left the
    // video playing alone for ~6 s (HANDOFF 4.1, measured 2026-12-20). Explicit timeouts are
    // capped; idle time is still used when the browser has some, and callbacks without a timeout
    // are left alone. Not tied to the ad shield.
    var IDLE_TIMEOUT_CAP_MS = 200;
    var idleStats = { calls: 0, capped: 0, timedOut: 0 };
    (function installIdleCap() {
        var nativeIdle = window.requestIdleCallback;
        if (typeof nativeIdle !== 'function') return;
        var fnToString = Function.prototype.toString;
        window.requestIdleCallback = function (callback, options) {
            idleStats.calls++;
            var timeout = options && options.timeout;
            if (typeof callback !== 'function' || !(timeout > IDLE_TIMEOUT_CAP_MS)) {
                return nativeIdle.apply(window, arguments);
            }
            idleStats.capped++;
            return nativeIdle.call(window, function (deadline) {
                if (deadline && deadline.didTimeout) idleStats.timedOut++;
                return callback.apply(this, arguments);
            }, { timeout: IDLE_TIMEOUT_CAP_MS });
        };
        try { window.requestIdleCallback.toString = function () { return fnToString.call(nativeIdle); }; } catch (e) {}
    })();
    internals.idle = function () { return idleStats; };

    // ---------------------------------------------------------------------------------------
    // 2. Background play: keep the page visible and swallow visibility/pause triggers.
    // ---------------------------------------------------------------------------------------
    function isBrowsePage() {
        return config.role === 'browse';
    }

    // The app's Shorts tab: its own WebView with YouTube's Shorts player (m.youtube.com/shorts).
    // Shorts play there only while the tab is on screen: no background play, no PiP, no
    // autoplay of other videos, and nothing reported for the app's history or recommendations.
    function isShortsRole() {
        return config.role === 'shorts';
    }

    // The page that plays videos and YouTube Music (the app's player page).
    function isPlayerRole() {
        return !isBrowsePage() && !isShortsRole();
    }

    function keepAlive() {
        return isPlayerRole() && !!(config.bgPlay || config.pip);
    }

    (function installVisibilityHooks() {
        function override(target, prop, fakeValue) {
            var proto = Object.getPrototypeOf(target);
            var desc = null;
            while (proto && !desc) {
                desc = Object.getOwnPropertyDescriptor(proto, prop);
                proto = Object.getPrototypeOf(proto);
            }
            if (!desc || !desc.get) return;
            try {
                Object.defineProperty(target, prop, {
                    configurable: true,
                    get: function () { return keepAlive() ? fakeValue : desc.get.call(target); }
                });
            } catch (e) {}
        }
        override(document, 'hidden', false);
        override(document, 'webkitHidden', false);
        override(document, 'visibilityState', 'visible');
        override(document, 'webkitVisibilityState', 'visible');

        var nativeHasFocus = document.hasFocus;
        document.hasFocus = function () {
            return keepAlive() ? true : nativeHasFocus.call(document);
        };

        // Registered at document start, so these capture listeners run before any of YouTube's.
        var swallowed = ['visibilitychange', 'webkitvisibilitychange', 'blur', 'pagehide', 'freeze'];
        swallowed.forEach(function (type) {
            window.addEventListener(type, function (event) {
                // Only page-level events; element blur (e.g. the search box) must still work.
                var t = event.target;
                if (keepAlive() && (t === window || t === document)) event.stopImmediatePropagation();
            }, true);
        });
    })();

    // ---------------------------------------------------------------------------------------
    // 3. Cosmetic filtering
    // ---------------------------------------------------------------------------------------
    var COSMETIC_CSS = [
        'ytm-promoted-sparkles-web-renderer',
        'ytm-promoted-sparkles-text-search-renderer',
        'ytm-promoted-video-renderer',
        'ytm-companion-ad-renderer',
        'ytm-companion-slot',
        'ytm-in-feed-ad-layout-renderer',
        'ytm-ad-slot-renderer',
        'ad-slot-renderer',
        'ytm-rich-item-renderer:has(> ad-slot-renderer)',
        'ytm-rich-item-renderer:has(ytm-ad-slot-renderer)',
        'ytm-item-section-renderer:has(> ytm-ad-slot-renderer)',
        'ytm-mealbar-promo-renderer',
        'ytmusic-mealbar-promo-renderer',
        'ytm-statement-banner-renderer',
        'ytm-brand-video-singleton-renderer',
        'ytm-paid-content-overlay-renderer',
        'ytm-search-pyv-renderer',
        'ytd-ad-slot-renderer',
        'ytd-in-feed-ad-layout-renderer',
        'ytd-banner-promo-renderer',
        'ytd-promoted-sparkles-web-renderer',
        'ytd-player-legacy-desktop-watch-ads-renderer',
        'ytd-enforcement-message-view-model',
        '#player-ads',
        '#masthead-ad',
        '.ytp-ad-overlay-container',
        '.ytp-ad-overlay-slot',
        '.ytp-ad-image-overlay',
        '.ytp-ad-text-overlay',
        '.ytp-ad-action-interstitial',
        '.ytp-featured-product',
        '.ytm-promoted-sparkles-web-renderer',
        // "Try YouTube Kids · Open app" and "Choices for families · Learn more" (youtube.com/
        // myfamily) under made-for-kids videos: slides of a carousel that also says "Comments are
        // turned off". Its title follows the slide shown, so it goes too.
        'yt-carousel-item-view-model:has(a[href*="ytkids."], a[href*="/myfamily"])',
        'yt-video-metadata-carousel-view-model:has(a[href*="ytkids."], a[href*="/myfamily"]) .ytVideoMetadataCarouselViewModelTitleSection',
        'yt-video-metadata-carousel-view-model:has(a[href*="ytkids."], a[href*="/myfamily"]):not(:has(yt-comments-entry-point-message-view-model))'
    ].join(',\n') + ' { display: none !important; }';

    // Kept as in the original app (known to work in Android PiP): everything but the player is
    // hidden and both the player and the <video> are pinned to the viewport.
    var PIP_CSS = [
        'html, body { overflow: hidden !important; background: #000 !important;',
        '  margin: 0 !important; padding: 0 !important; }',
        'ytm-mobile-topbar-renderer, #header-bar, .player-controls-content, #player-control-overlay,',
        '.ytp-chrome-top, .ytp-chrome-bottom, ytm-single-column-watch-next-results-renderer,',
        'ytm-item-section-renderer, ytm-comments-entry-point-header-renderer',
        '{ display: none !important; opacity: 0 !important; }',
        '#player-container-id, #player, #movie_player, .html5-video-player, .html5-main-video, video {',
        '  position: fixed !important; top: 0 !important; left: 0 !important; right: 0 !important;',
        '  bottom: 0 !important; width: 100vw !important; height: 100vh !important;',
        '  max-width: 100vw !important; max-height: 100vh !important; z-index: 2147483647 !important;',
        '  background: #000 !important; object-fit: contain !important; }'
    ].join('\n');

    function ensureStyle(id, css, enabled) {
        var root = document.head || document.documentElement;
        var el = document.getElementById(id);
        if (!enabled) {
            if (el) el.remove();
            return;
        }
        if (!root) return;
        if (!el) {
            el = document.createElement('style');
            el.id = id;
            el.textContent = css;
            root.appendChild(el);
        } else if (el.parentNode !== root && root === document.head) {
            root.appendChild(el);
        }
    }

    // m.youtube.com's own bottom bar (Home / Shorts / Subscriptions / You): the app shows its own
    // tabs under the page instead. YouTube Music's bar is left alone (Home / Explore / Library are
    // its own sections).
    var APP_UI_CSS = 'ytm-pivot-bar-renderer { display: none !important; }';
    var isMobileYouTube = location.hostname === 'm.youtube.com';

    // Takes away what makes the pages feel like a web page rather than an app (both sites, both
    // WebViews): the grey flash on tap, text selection and its copy bar on long-press, dragging
    // links and images, scrollbars. Text fields stay selectable (search), and so does the video
    // description, which people copy links from. The WebViews also turn off Android's own
    // scrollbars and overscroll effect.
    var NATIVE_FEEL_CSS = [
        '* { -webkit-tap-highlight-color: transparent !important; scrollbar-width: none !important; }',
        '*::-webkit-scrollbar { display: none !important; }',
        'html, body { -webkit-touch-callout: none; -webkit-user-select: none; user-select: none; }',
        'a, img { -webkit-user-drag: none; }',
        'input, textarea, [contenteditable="true"], [contenteditable="plaintext-only"],',
        'ytm-expandable-video-description-body-renderer,',
        'ytm-expandable-video-description-body-renderer * {',
        '  -webkit-touch-callout: default; -webkit-user-select: text; user-select: text; }',
        // Full screen is pure black around the video, as in the YouTube app: no "cinematic" glow
        // (canvases tinted from the video) behind it. Separate rules: an unknown selector would
        // drop a whole list.
        ':fullscreen .player-cinematics, :fullscreen ytm-cinematic-container-renderer { display: none !important; }',
        ':-webkit-full-screen .player-cinematics, :-webkit-full-screen ytm-cinematic-container-renderer { display: none !important; }'
    ].join('\n');

    // Nothing unseen may animate (both sites, every role): the WebView draws a frame for every
    // running animation, on screen or not, and a page with one never goes quiet (found 27 Dec
    // 2026: ~171% of a core on a Pixel 9 Pro playing a video, 37% for the YouTube app; window
    // redrawn ~63 times a second). None of these rules changes what is seen.
    //  - m.youtube's lists end in ytm-continuation-item-renderer, whose div.spinner turns for good
    //    thousands of pixels below the screen (related list, search, channel tabs): 9-15% of a
    //    core while a video page shows, playing or paused. content-visibility: auto skips it until
    //    it nears the screen; the list still loads more when scrolled (checked on search, channel
    //    and video pages). `auto` keeps its last drawn size while skipped (its margins are inside
    //    the box now: layout containment stops them collapsing out).
    //  - YouTube's "cinematic" glow on video pages copies a frame every ~12 s and cross-fades for
    //    5 s, redrawing the window at twice the video's rate; full screen already hides it
    //    (NATIVE_FEEL_CSS). Its container (#player-cinematics-container) is also the only black
    //    behind the video (the player's own boxes are transparent): without it the light theme's
    //    cream showed beside 4:3 and upright videos, and under a 16:9 one whose <video> YouTube
    //    rounds ~1 px short of the box (a cream seam the app's placeholder does not have). So the
    //    player container gets the black itself, the box the glow container covered.
    //  - YouTube Music without a song keeps its hidden player page's Up next spinner turning
    //    (`player-ui-state` INACTIVE, the page `visibility: hidden`) under its home, search,
    //    artist and Explore pages.
    var QUIET_CSS = [
        'ytm-continuation-item-renderer { content-visibility: auto; contain-intrinsic-size: auto 32px; }',
        'html.ss-watch .player-cinematics, html.ss-watch ytm-cinematic-container-renderer { display: none !important; }',
        'html.ss-watch #player-container-id { background-color: #000 !important; }',
        'ytmusic-app-layout[player-ui-state="INACTIVE"] ytmusic-player-page tp-yt-paper-spinner-lite { display: none !important; }'
    ].join('\n');

    // Video pages in the player page look like the YouTube app's: the video at the very top, not
    // under the website's header (logo, search, menu). The app has its own search and the row
    // under the video has Share. The player container is fixed 48 px down and ytm-app is padded
    // by 48 px for the header. html.ss-watch is set from the address (markWatchPage), from the
    // start of the load: YouTube's own html.sticky-player comes later, and the video jumped up.
    var WATCH_TOP_CSS = [
        'html.ss-watch ytm-mobile-topbar-renderer, html.ss-watch #header-bar { display: none !important; }',
        'html.ss-watch #player-container-id { top: 0 !important; }',
        'html.ss-watch ytm-app { padding-top: 0 !important; }'
    ].join('\n');

    function markWatchPage() {
        var root = document.documentElement;
        if (!root || !root.classList) return;
        var on = isMobileYouTube && !isBrowsePage() && /^\/(watch|live\/)/.test(location.pathname);
        setClass(root, 'ss-watch', on);
    }

    // The app's themes are a very faint cream (ui/theme/Color.kt DaylightBg) and pure black;
    // YouTube's pages are white and #0F0F0F. A light m.youtube page (its background white once
    // YouTube's styles apply) gets the cream, a dark one (#0F0F0F) black. Their greys are
    // see-through black or white, so they shade the new background as the app's own greys do.
    var CREAM = '#fcfaf4';
    var PAGE_BACKGROUNDS = { 'rgb(255, 255, 255)': 'ss-cream', 'rgb(15, 15, 15)': 'ss-black' };
    var PAGE_BACKGROUND_CSS = [
        'html.ss-cream, html.ss-cream body, html.ss-cream ytm-mobile-topbar-renderer, html.ss-cream #header-bar',
        '{ background-color: ' + CREAM + ' !important; }',
        'html.ss-black, html.ss-black body, html.ss-black ytm-mobile-topbar-renderer, html.ss-black #header-bar',
        '{ background-color: #000 !important; }'
    ].join('\n');

    function markPageBackground() {
        var root = document.documentElement;
        // The Shorts tab is black in both themes (SHORTS_TAB_CSS), as in the YouTube app.
        if (!isMobileYouTube || isShortsRole() || !root || !root.classList) return;
        if (root.classList.contains('ss-cream') || root.classList.contains('ss-black')) return;
        var mark = PAGE_BACKGROUNDS[getComputedStyle(root).backgroundColor];
        if (mark) root.classList.add(mark);
    }

    function applyStyles() {
        ensureStyle('streamshield-page-background', PAGE_BACKGROUND_CSS, isMobileYouTube);
        markPageBackground();
        ensureStyle('streamshield-cosmetic', COSMETIC_CSS, config.adBlock);
        ensureStyle('streamshield-pip', PIP_CSS, config.pip);
        ensureStyle('streamshield-app-ui', APP_UI_CSS, isMobileYouTube);
        ensureStyle('streamshield-native-feel', NATIVE_FEEL_CSS, true);
        ensureStyle('streamshield-quiet', QUIET_CSS, true);
        ensureStyle('streamshield-watch-top', WATCH_TOP_CSS, isMobileYouTube && !isBrowsePage());
        ensureStyle('streamshield-ask', ASK_CSS, isMobileYouTube && !isBrowsePage() && !!config.ask);
        ensureStyle('streamshield-shorts', SHORTS_CSS, !!config.hideShorts && !isMusicSite());
        ensureStyle('streamshield-shorts-tab', SHORTS_TAB_CSS, isShortsRole() && isMobileYouTube);
        // Also while SponsorBlock is off: its chip must never show unstyled (an unsized icon).
        ensureStyle('streamshield-sponsor', SPONSOR_CSS, isPlayerRole());
        ensureStyle('streamshield-filters', FILTERS_CSS, filterState.active && !isMusicSite() && !isShortsRole());
        markWatchPage();
        markShortsPage();
        markShortsTabPage();
        updateSoundLabel();
    }

    // ---------------------------------------------------------------------------------------
    // Hide Shorts (config.hideShorts, the app's "Hide Shorts" setting; on unless turned off).
    // m.youtube.com shows Shorts as shelves (search results: grid-shelf-view-model of
    // ytm-shorts-lockup-view-model, December 2026; elsewhere ytm-reel-shelf-renderer) and as
    // single items. The stylesheet hides those elements, and list items holding a link to
    // /shorts/; the tidy pass (markShorts) hides any other item whose only video is a Short, and
    // the channel tab that lists them. Matched by elements and links, not by labels. A Shorts page
    // the person opens (a shared link, a channel's /shorts address) is left alone, and so is
    // YouTube Music. Separate rules: a selector the WebView did not know would drop a whole list.
    // ---------------------------------------------------------------------------------------
    var SHORTS_LINK = 'a[href^="/shorts/"], a[href*="youtube.com/shorts/"]';
    var SHORTS_CSS = [
        'ytm-reel-shelf-renderer',
        'ytm-shorts-lockup-view-model',
        'ytm-shorts-lockup-view-model-v2',
        'ytm-reel-item-renderer',
        // A grid of Shorts; a grid that mixes them with videos keeps its videos (the items' own
        // rules hide its Shorts).
        'grid-shelf-view-model:has(ytm-shorts-lockup-view-model, ytm-shorts-lockup-view-model-v2, ' + SHORTS_LINK + '):not(:has(a[href*="/watch?"]))',
        'ytm-rich-section-renderer:has(ytm-reel-shelf-renderer, ytm-shorts-lockup-view-model, ytm-shorts-lockup-view-model-v2)',
        'ytm-item-section-renderer:has(> lazy-list > ytm-reel-shelf-renderer:only-child)',
        'ytm-video-with-context-renderer:has(' + SHORTS_LINK + ')',
        'ytm-compact-video-renderer:has(' + SHORTS_LINK + ')',
        'ytm-rich-item-renderer:has(' + SHORTS_LINK + ')',
        'ytm-video-card-renderer:has(' + SHORTS_LINK + ')',
        'yt-lockup-view-model:has(' + SHORTS_LINK + ')',
        'yt-tab-shape[tab-title="Shorts"]',
        '.ss-short'
    ].map(function (sel) { return 'html.ss-hide-shorts ' + sel + ' { display: none !important; }'; }).join('\n');

    function isShortsPage() {
        // /shorts/<id> and a channel's Shorts tab (/@name/shorts).
        return /^\/shorts(\/|$)/.test(location.pathname) || /\/shorts\/?$/.test(location.pathname);
    }

    function markShortsPage() {
        var root = document.documentElement;
        if (!root || !root.classList) return;
        var on = !!config.hideShorts && !isMusicSite() && !isShortsPage();
        setClass(root, 'ss-hide-shorts', on);
    }

    // Where a Short sits in a list: below these the page is built of items.
    var SHORTS_LISTS = 'lazy-list, ytm-section-list-renderer, ytm-rich-grid-renderer, ytm-single-column-watch-next-results-renderer, ytm-browse, ytm-search, body';
    // The page's own parts: the video's title, channel and buttons under the video (December
    // 2026: ytm-slim-video-metadata-section-renderer holding yt-video-metadata-view-model and
    // yt-compactify-video-action-bar-view-model, then the yt-video-metadata-carousel-view-model),
    // a channel's header, and their older forms. Never an item to hide, nor inside one.
    var SHORTS_PAGE_PARTS = 'ytm-slim-video-metadata-section-renderer, yt-video-metadata-view-model, ' +
        'yt-compactify-video-action-bar-view-model, yt-video-metadata-carousel-view-model, ytm-slim-owner-renderer, ' +
        'ytm-slim-video-action-bar-renderer, ytm-slim-video-information-renderer, yt-page-header-renderer, ' +
        'yt-page-header-view-model, ytm-c4-tabbed-header-renderer, ytm-subscribe-button-renderer, ' +
        'yt-subscribe-button-view-model, like-button-view-model, ytm-like-button-renderer';
    // Text that may link a Short (a description, comments) and the page's own parts.
    var SHORTS_NOT_ITEMS = 'ytm-expandable-video-description-body-renderer, ytm-structured-description-content-renderer, ' +
        'ytm-comment-thread-renderer, ytm-comment-renderer, ytm-engagement-panel-section-list-renderer, ' +
        '#player-container-id, .yt-core-attributed-string, .ytAttributedStringHost, ' + SHORTS_PAGE_PARTS;
    var THUMBNAIL = 'img, ytm-thumbnail-cover, yt-thumbnail-view-model, .video-thumbnail-img, .ytThumbnailViewModelImage';
    var shortsStats = { items: 0, tabs: 0 };

    // The item a Short's link belongs to: the highest element below the list that holds a
    // picture, no other video and none of the page's own parts.
    function shortsItemOf(link) {
        if (link.closest(SHORTS_NOT_ITEMS)) return null;
        var item = null;
        for (var el = link.parentElement, depth = 0; el && depth < 10; el = el.parentElement, depth++) {
            if (el.matches(SHORTS_LISTS)) break;
            if (el.querySelector('a[href*="/watch?"], a[href^="/live/"]')) break;
            if (el.querySelector(SHORTS_PAGE_PARTS)) {
                // Holds part of the page: the item is below it, if any; with none, the link is
                // not looked at again.
                if (!item) link.__ssShort = true;
                break;
            }
            item = el;
        }
        return item && item.querySelector(THUMBNAIL) ? item : null;
    }

    function markShorts() {
        var root = document.documentElement;
        if (!root.classList.contains('ss-hide-shorts')) return;
        // Marked before but no longer a Short (YouTube reused the element): shown again.
        var marked = document.querySelectorAll('.ss-short');
        for (var m = 0; m < marked.length; m++) {
            var el = marked[m];
            if (el.tagName !== 'YT-TAB-SHAPE' && !el.querySelector(SHORTS_LINK)) el.classList.remove('ss-short');
        }
        var links = document.querySelectorAll(SHORTS_LINK);
        for (var i = 0; i < links.length && i < 400; i++) {
            var a = links[i];
            if (a.__ssShort || a.closest('.ss-short')) continue;
            var item = shortsItemOf(a);
            if (item) {
                item.classList.add('ss-short');
                shortsStats.items++;
            }
            // Looked at again next time while its item may still be drawing its picture.
            if (item || a.closest(SHORTS_NOT_ITEMS)) a.__ssShort = true;
        }
        var tabs = document.querySelectorAll('yt-tab-shape[tab-title]');
        for (var t = 0; t < tabs.length; t++) {
            if (shortsTabTitles[tabs[t].getAttribute('tab-title')] && !tabs[t].classList.contains('ss-short')) {
                tabs[t].classList.add('ss-short');
                shortsStats.tabs++;
            }
        }
    }
    internals.shorts = function () { return shortsStats; };

    // ---- Original titles in lists (config.originalAudio, see section 1) ----
    // Search results and related videos carry only YouTube's translation; the original comes from
    // YouTube's oEmbed address (~0.5 KB a video, asked only for items on or near the screen, at
    // most 4 at a time, remembered for the page's life), and only within 30 days of a translated
    // title under a video (titlesTranslatedRecently, section 1).
    var TITLE_ITEMS = 'ytm-video-with-context-renderer, ytm-compact-video-renderer, ytm-video-card-renderer, yt-lockup-view-model, ytm-playlist-video-renderer';
    var TITLE_FETCH_MAX = 4;
    var TITLE_CACHE_MAX = 1500;
    var listTitles = {};              // videoId -> original title ('' if unknown)
    var listTitleCount = 0;
    var listTitleQueue = [];
    var listTitleQueued = {};
    var listTitleFetching = 0;
    var listTitleStats = { asked: 0, restored: 0 };

    function itemVideoId(item) {
        var a = item.querySelector('a[href*="watch?v="]');
        var m = a && /[?&]v=([A-Za-z0-9_-]{11})/.exec(a.getAttribute('href') || '');
        return m ? m[1] : '';
    }

    // The element holding the item's title text (its heading's text span).
    function itemTitleElement(item) {
        var heading = item.querySelector('.media-item-headline, h3, h4');
        if (!heading) return null;
        var span = heading.querySelector('.ytAttributedStringHost, .yt-core-attributed-string');
        return span || heading;
    }

    function pumpListTitles() {
        while (listTitleFetching < TITLE_FETCH_MAX && listTitleQueue.length) {
            fetchListTitle(listTitleQueue.shift());
        }
    }

    function fetchListTitle(id) {
        listTitleFetching++;
        listTitleStats.asked++;
        var done = function (title) {
            delete listTitleQueued[id];
            if (listTitleCount > TITLE_CACHE_MAX) { listTitles = {}; listTitleCount = 0; }
            if (!(id in listTitles)) listTitleCount++;
            listTitles[id] = title;
            listTitleFetching--;
            pumpListTitles();
        };
        fetch('https://www.youtube.com/oembed?format=json&url=' + encodeURIComponent('https://www.youtube.com/watch?v=' + id),
            { credentials: 'omit' })
            .then(function (r) { return r.ok ? r.json() : null; })
            .then(function (o) { done(o && typeof o.title === 'string' ? o.title : ''); }, function () { done(''); });
    }

    // Shows [text] in [el] by changing the text nodes YouTube put there, never replacing them:
    // YouTube keeps those nodes and writes into them when it reuses the element for another video,
    // which must then show. The first text gets [text]; any others (a hashtag's link) are emptied.
    function setShownText(el, text) {
        var walker = document.createTreeWalker(el, NodeFilter.SHOW_TEXT);
        var first = null;
        for (var node = walker.nextNode(); node; node = walker.nextNode()) {
            if (first) {
                if (node.nodeValue) node.nodeValue = '';
            } else if (node.nodeValue.trim()) {
                first = node;
                node.nodeValue = text;
            }
        }
        return !!first;
    }

    function restoreListTitles() {
        if (!config.originalAudio || !isMobileYouTube || !titlesTranslatedRecently()) return;
        var items = document.querySelectorAll(TITLE_ITEMS);
        var screen = window.innerHeight || 800;
        for (var i = 0; i < items.length; i++) {
            var item = items[i];
            if (item.classList.contains('ss-short')) continue;
            var id = itemVideoId(item);
            if (!id) continue;
            var original = originalTitles[id] || listTitles[id];
            if (original === undefined) {
                if (listTitleQueued[id]) continue;
                var r = item.getBoundingClientRect();
                if (r.height === 0 || r.bottom < -screen || r.top > 2 * screen) continue;
                listTitleQueued[id] = true;
                listTitleQueue.push(id);
                continue;
            }
            if (!original) continue;
            var el = itemTitleElement(item);
            if (!el) continue;
            var shown = (el.textContent || '').trim();
            if (!shown || sameTitle(shown, original)) continue;
            var label = el.getAttribute('aria-label');
            if (!setShownText(el, original)) continue;
            if (label && label.indexOf(shown) >= 0) el.setAttribute('aria-label', label.split(shown).join(original));
            listTitleStats.restored++;
        }
        pumpListTitles();
    }

    // The watch-next response came before the player response, so the page shows the
    // translation under the video: replaced in the page once both are known (section 1).
    function fixWatchTitle() {
        var fix = watchTitleFix;
        if (!fix) return;
        if (Date.now() > fix.until || !config.originalAudio) { watchTitleFix = null; return; }
        if (currentVideoId() !== fix.id) return;
        var area = document.querySelector('ytm-single-column-watch-next-results-renderer, ytm-slim-video-metadata-section-renderer');
        if (!area) return;
        var found = 0;
        var candidates = area.querySelectorAll('h1, h2, h3, .slim-video-information-title, [class*="Title"]');
        for (var i = 0; i < candidates.length && i < 60; i++) {
            var el = candidates[i];
            if (!sameTitle(el.textContent || '', fix.from)) continue;
            var span = el.querySelector('.ytAttributedStringHost, .yt-core-attributed-string') || el;
            if (setShownText(span, fix.to)) found++;
        }
        if (found) {
            audioStats.titles++;
            watchTitleFix = null;
        }
    }
    internals.originalAudio = function () {
        return { audio: audioStats, lists: listTitleStats, titles: listTitles, original: originalTitles };
    };
    internals.botCheck = function () { return { seen: botChecksSeen, reportedFor: botCheckReportedFor }; };

    // The YouTube logo in m.youtube's top bar opens the app's Home tab rather than YouTube's
    // signed-out home page. Registered on window in the capture phase at document start, so it
    // runs before YouTube's own click handling.
    var HOME_LOGO_LABEL = /^YouTube( Home)?$/i;

    function homeLogoFor(target) {
        if (!isMobileYouTube || !target || !target.closest) return null;
        var bar = target.closest('ytm-mobile-topbar-renderer, #header-bar');
        if (!bar) return null;
        var logo = target.closest('ytm-home-logo');
        if (logo) return logo;
        var el = target.closest('a, button, [role="button"]');
        if (!el || !bar.contains(el)) return null;
        var href = el.getAttribute('href');
        var aria = (el.getAttribute('aria-label') || '').trim();
        if (href === '/' || href === 'https://m.youtube.com/' || HOME_LOGO_LABEL.test(aria)) return el;
        return null;
    }

    window.addEventListener('click', function (e) {
        if (!homeLogoFor(e.target)) return;
        e.preventDefault();
        e.stopImmediatePropagation();
        report('onHomeLogo', location.href);
    }, true);

    // ---- YouTube Music's ⌄ on the song's page ----------------------------------------------
    // YouTube Music minimizes its player to the page under it, which for a song the app opened
    // is YouTube Music's website home: a second music home in the Music tab (with its own player
    // bar), and Back there opened the song again. The ⌄ stops here and the app does what its own
    // Back does: the app's music home with the song in its mini-player, or the YouTube Music page
    // the song was opened from (history back, which YouTube Music shows with its player bar, as
    // its ⌄ would have). Only YouTube Music's own tap (isTrusted).
    function musicCollapseButtonFor(target) {
        if (!isMusicSite() || !isPlayerRole() || !target || !target.closest) return null;
        return target.closest('ytmusic-player-page #collapse-button');
    }

    window.addEventListener('click', function (e) {
        if (!e.isTrusted || !musicCollapseButtonFor(e.target)) return;
        e.preventDefault();
        e.stopImmediatePropagation();
        report('onMusicMinimize', location.href);
    }, true);

    // ---- Swipe down on YouTube Music's song screen ------------------------------------------
    // A downward swipe that starts above the song's progress bar does what the ⌄ does. The app
    // takes the swipe natively (PlayerDragLayout, like the pull-down on a video), but only for a
    // touch this page agrees to at its touchstart: YouTube Music's song player open full size
    // (song or video mode), Up next / Lyrics / Related not pulled up over it (TABS_VIEW), no menu,
    // dialog or sheet open, and the touch above the progress bar (its top goes with the answer,
    // in CSS px). Everything else (seeking, the Up next panel, menus) stays YouTube Music's, and
    // taps and sideways swipes stay the page's in any case: the app takes only a downward drag.
    var MUSIC_POPUPS = 'ytmusic-popup-container tp-yt-iron-dropdown, tp-yt-paper-dialog, ytmusic-dialog, ' +
        '[role="dialog"], [aria-modal="true"]';

    // shownOnScreen is the play/pause tap fix's (section 4, below): at least 8 px, not faded out.
    function musicPopupOpen() {
        var list = document.querySelectorAll(MUSIC_POPUPS);
        for (var i = 0; i < list.length; i++) if (shownOnScreen(list[i])) return true;
        return false;
    }

    // The top of the song's progress bar (its whole slider, the seek area) on the open player page.
    function musicProgressTop(playerPage) {
        var bars = playerPage.querySelectorAll('#progress-bar');
        for (var i = 0; i < bars.length; i++) {
            if (shownOnScreen(bars[i])) return bars[i].getBoundingClientRect().top;
        }
        return null;
    }

    // Up next / Lyrics / Related. On a phone held upright they lie below the progress bar (or
    // pulled up, TABS_VIEW); a wider layout may put them beside the player, above the bar's top.
    var MUSIC_SWIPE_LISTS = '#side-panel, ytmusic-player-queue';

    // Between el and the player page, a box that scrolls up and down (whatever its position): a
    // downward drag there scrolls it. On the song screen itself nothing does (emulator, upright and
    // sideways, 25 Dec 2026: the only overflow box there is no taller than itself).
    function scrollsInMusicPage(el, page) {
        for (var n = el; n && n.nodeType === 1 && n !== page; n = n.parentElement) {
            if (n.scrollHeight > n.clientHeight + 1) {
                var oy = getComputedStyle(n).overflowY;
                if (oy === 'auto' || oy === 'scroll') return true;
            }
        }
        return false;
    }

    // The top of the progress bar when a touch at (target, clientY) may start the swipe, else null.
    function musicSwipeStart(target, clientY) {
        if (!isMusicSite() || !isPlayerRole() || !config.nativePull || !config.pageFull || config.pip) return null;
        if (document.fullscreenElement || document.webkitFullscreenElement) return null;
        var page = document.querySelector('ytmusic-player-page');
        if (!page || !page.hasAttribute('player-page-open') || page.hasAttribute('is-tabs-view')) return null;
        var ui = page.getAttribute('player-page-ui-state');
        if (ui && ui !== 'FULL_PLAYER_VIEW') return null;
        if (!target || target.nodeType !== 1 || !page.contains(target) || musicPopupOpen()) return null;
        if ((target.closest && target.closest(MUSIC_SWIPE_LISTS)) || scrollsInMusicPage(target, page)) return null;
        var top = musicProgressTop(page);
        if (top === null || !(clientY < top)) return null;
        return top;
    }

    window.addEventListener('touchstart', function (e) {
        if (!e.touches || e.touches.length !== 1 || !isMusicSite()) return;
        var top = musicSwipeStart(e.target, e.touches[0].clientY);
        if (top !== null) report('onMusicSwipeCandidate', JSON.stringify({ barTop: Math.round(top) }));
    }, { capture: true, passive: true });

    // When such a swipe goes back to the YouTube Music page the song was opened from, the app has
    // already moved the song screen down out of sight: YouTube Music's own collapse (its player
    // page sliding down for 300 ms, its bar sliding up) would show the song screen going down a
    // second time as the page fades back in. For a moment its animations end at once (1 ms, so
    // their animationend still comes and YouTube Music finishes as usual: hidden ~35 ms after the
    // address changed), and the page goes back itself: WebView's own goBack reached the page
    // ~200 ms later than history.back() on the emulator (25 Dec 2026), all of it a black screen.
    var MUSIC_QUICK_COLLAPSE_CSS = 'ytmusic-player-page, ytmusic-player-page *, ytmusic-player-bar, ' +
        '#player-bar-background, #nav-bar-background, #mini-guide-background ' +
        '{ animation-duration: 1ms !important; animation-delay: 0s !important; transition-duration: 0s !important; }';
    var MUSIC_QUICK_COLLAPSE_MS = 1000;
    var musicQuickTimer = 0;

    function quickMusicBack() {
        if (!isMusicSite() || !isPlayerRole()) return false;
        ensureStyle('streamshield-music-quick-collapse', MUSIC_QUICK_COLLAPSE_CSS, true);
        clearTimeout(musicQuickTimer);
        musicQuickTimer = setTimeout(function () {
            ensureStyle('streamshield-music-quick-collapse', '', false);
        }, MUSIC_QUICK_COLLAPSE_MS);
        history.back();
        return true;
    }

    // ---- Up next / Lyrics / Related pulled up over the song screen ---------------------------
    // YouTube Music's song screen pulls its Up next / Lyrics / Related panel up over the player
    // (player-page-ui-state TABS_VIEW and is-tabs-view on ytmusic-player-page; the player shrinks
    // to a bar at the top). The app's Back lets the panel down first (the next Back minimizes as
    // before), and a song the app opens or shows again comes with the player view, not a panel
    // left up from earlier (the app asks when the page goes under its tabs, when it shows, and
    // before it opens a song in this page). The page itself never asks.
    // Let down as the page's own UI does it: a tap on that bar at the top (the player page's
    // onTopPlayerBarClick), else the transition its drag handle ends in. Both change the state at
    // once, so the answer says whether the panel is down now (false: nothing was up, or the page
    // did not take it, and the app goes on with its own Back).
    var musicPanelStats = { closed: 0, refused: 0, lastWhy: '', lastHow: '' };

    function musicPanelUp(page) {
        return !!page && page.hasAttribute('player-page-open') &&
            (page.hasAttribute('is-tabs-view') || page.getAttribute('player-page-ui-state') === 'TABS_VIEW');
    }

    function closeMusicPanel(why) {
        if (!isMusicSite() || !isPlayerRole()) return false;
        var page = document.querySelector('ytmusic-player-page');
        if (!musicPanelUp(page)) return false;
        var c = page.polymerController || page.inst || page;
        var how = '';
        try {
            if (typeof c.onTopPlayerBarClick === 'function') {
                c.onTopPlayerBarClick();
                how = 'top bar';
            } else if (typeof c.transition === 'function') {
                c.transition('FULL_PLAYER_VIEW');
                how = 'transition';
            }
        } catch (e) {}
        if (!how || musicPanelUp(page)) {
            musicPanelStats.refused++;
            return false;
        }
        musicPanelStats.closed++;
        musicPanelStats.lastWhy = String(why || '');
        musicPanelStats.lastHow = how;
        return true;
    }
    internals.musicPanel = function () { return musicPanelStats; };

    // ---- player page / browse page routing ----------------------------------------------
    // Browse page: a tap on a video opens it in the player page (this page stays where it is).
    // Player page: a tap on a channel, playlist, hashtag or search link opens it in the browse
    // page, and the video keeps playing in the mini-player.
    var BROWSE_PATH = /^\/(@|channel\/|c\/|user\/|results|hashtag\/|playlist|feed\/|source\/)/;

    function isVideoPath(path) {
        return path === '/watch' || /^\/(shorts|embed)\/[^\/]/.test(path) || /^\/live\/[A-Za-z0-9_-]{6,}/.test(path);
    }

    function youTubeLinkFor(target) {
        var a = target && target.closest && target.closest('a[href]');
        if (!a) return null;
        var u;
        try { u = new URL(a.getAttribute('href'), location.href); } catch (e) { return null; }
        var host = u.hostname;
        if (host === 'youtu.be') return { url: u.href, video: true, browse: false };
        if (host !== 'm.youtube.com' && host !== 'www.youtube.com' && host !== 'youtube.com') return null;
        return { url: u.href, video: isVideoPath(u.pathname), browse: BROWSE_PATH.test(u.pathname) };
    }

    window.addEventListener('click', function (e) {
        if (!isMobileYouTube) return;
        var link = youTubeLinkFor(e.target);
        if (!link) return;
        // Shorts tab: other Shorts stay in this page; a regular video opens in the player page
        // (this page pauses), channels and searches in the browse page (below).
        if (isShortsRole() && link.video && !/^https:\/\/[^\/]+\/shorts\//.test(link.url)) {
            e.preventDefault();
            e.stopImmediatePropagation();
            report('onOpenVideo', link.url);
            return;
        }
        // Player page with "Hide Shorts" off (the Shorts shelf under videos): a Short plays in
        // the app's Shorts tab, not in this page (where a swipe down would minimize it).
        if (isPlayerRole() && config.hideShorts === false && !isMusicSite() && /^https:\/\/[^\/]+\/shorts\/[A-Za-z0-9_-]{11}/.test(link.url)) {
            e.preventDefault();
            e.stopImmediatePropagation();
            report('onOpenVideo', link.url);
            return;
        }
        if (isBrowsePage() && link.video) {
            e.preventDefault();
            e.stopImmediatePropagation();
            report('onOpenVideo', link.url);
        } else if (!isBrowsePage() && link.browse) {
            e.preventDefault();
            e.stopImmediatePropagation();
            report('onOpenBrowse', link.url);
        } else if (isBrowsePage() && !link.video) {
            startNavFade();
        } else if (!isBrowsePage() && link.video) {
            noteTappedVideo(link.url);
        }
    }, true);

    // Player page: a search typed into YouTube's search box opens the results in the browse page.
    function isSearchInput(el) {
        if (!el || el.tagName !== 'INPUT') return false;
        var hints = (el.type || '') + ' ' + (el.name || '') + ' ' + (el.className || '') + ' ' +
            (el.getAttribute('aria-label') || '') + ' ' + (el.getAttribute('placeholder') || '');
        return /search/i.test(hints);
    }

    function openSearchInBrowse(input, e) {
        var q = (input.value || '').trim();
        if (!q) return;
        e.preventDefault();
        e.stopImmediatePropagation();
        try { input.blur(); } catch (err) {}
        report('onOpenBrowse', location.origin + '/results?search_query=' + encodeURIComponent(q));
        // The Shorts tab: YouTube's search box closes (its own Back), so the Short is there,
        // uncovered, when the results are left.
        if (isShortsRole() && /^#searching/.test(location.hash)) setTimeout(function () { history.back(); }, 0);
    }

    window.addEventListener('keydown', function (e) {
        if (isBrowsePage() || !isMobileYouTube || e.key !== 'Enter' || !isSearchInput(e.target)) return;
        openSearchInBrowse(e.target, e);
    }, true);

    window.addEventListener('submit', function (e) {
        if (isBrowsePage() || !isMobileYouTube || !e.target || !e.target.querySelector) return;
        var input = e.target.querySelector('input');
        if (isSearchInput(input)) openSearchInBrowse(input, e);
    }, true);

    // YouTube's "Open App" and "Sign in" buttons in the top bars are pointless in this app (it has
    // no accounts). They are matched by label (English UI) rather than class names, which YouTube
    // changes often. The bot-check "Sign in" inside the player is page content and is left alone.
    // Only the handful of buttons inside the top bar are checked, from tick(), so this stays cheap.
    var OPEN_APP_LABEL = /^(open (the )?app|sign in)$/i;
    // m.youtube.com's top bar, or YouTube Music's nav bar / page header.
    var TOP_BARS = 'ytm-mobile-topbar-renderer, #header-bar, ytmusic-nav-bar, header';

    function hideOpenAppButton() {
        var bars = document.querySelectorAll(TOP_BARS);
        for (var b = 0; b < bars.length; b++) hideOpenAppIn(bars[b]);
    }

    // "Use the app" prompts that still appear (other sources than the player response): press the
    // prompt's own close button, or hide it. Found by the label of the button that opens the app
    // ("Watch in YouTube app", "Open App", "Get the app", "Open YouTube Music", "Listen in the
    // YouTube Music app"; English UI), or by a dialog's own text about the app when its button
    // says something else. YouTube Music shows these after a page load (pull-to-refresh, autoplay
    // opening the next song's page). Only short labels and small dialogs are read.
    var APP_UPSELL_LABEL = new RegExp('^(' + [
        '(watch|continue|open|listen|play) (in|on|with) (the )?(youtube( music)? )?app',
        '(open|get|use) (the )?(youtube( music)? )?app',
        'open youtube music'
    ].join('|') + ')$', 'i');
    var CLOSE_LABEL = new RegExp('^(' + [
        'close', 'dismiss', 'not now', 'no,? thanks', 'cancel', 'maybe later',
        '(continue|stay) (in|on|with) (the )?(browser|web|mobile web|website)',
        'use (the )?(browser|web|website)( version)?'
    ].join('|') + ')$', 'i');
    var APP_PROMPTS = '[role="dialog"], [aria-modal="true"], dialog, tp-yt-paper-dialog, ' +
        'ytmusic-mealbar-promo-renderer, ytm-mealbar-promo-renderer';
    var APP_PROMPT_TEXT = /\b(youtube( music)? app|the app|open app|get the app)\b/i;

    function dismissAppUpsell() {
        if (!document.body) return false;
        shareItemsInMenus();
        if (!closeUpsellByButton() && !closeAppPrompt()) return false;
        if (isBrowsePage()) return true;
        // The prompt holds back playback; start the video unless the user paused it (or, after
        // autoplay moved on, wherever it is: resumeAfterAdvance does the same).
        setTimeout(function () {
            var v = findVideo();
            if (v && v.paused && !v.ended && !userPaused && (v.currentTime < 2 || lastAdvanceAt)) resumeVideo(v);
        }, 300);
        return true;
    }

    function closeUpsellByButton() {
        // Buttons, plus links only inside dialogs (feeds have hundreds of links).
        var buttons = document.querySelectorAll(
            'button, [role="button"], [role="dialog"] a, [aria-modal="true"] a, dialog a'
        );
        for (var i = 0; i < buttons.length; i++) {
            var text = (buttons[i].textContent || '').trim();
            if (!text || text.length > 40 || !APP_UPSELL_LABEL.test(text)) continue;
            if (buttons[i].offsetParent === null && getComputedStyle(buttons[i]).position !== 'fixed') continue;
            if (buttons[i].closest(TOP_BARS)) continue;   // hideOpenAppButton() takes care of those
            if (buttons[i].closest('[data-ss-share]') || siteMenuItem(buttons[i])) continue;   // a menu item
            if (closeDialogAround(buttons[i])) return true;
        }
        return false;
    }

    // Text of a small element with its pieces kept apart ("…app" + "Open" is not "appOpen").
    function spacedText(el) {
        var parts = [];
        var walker = document.createTreeWalker(el, NodeFilter.SHOW_TEXT, null);
        for (var n = walker.nextNode(); n; n = walker.nextNode()) parts.push(n.nodeValue);
        return parts.join(' ').replace(/\s+/g, ' ').trim();
    }

    function closeAppPrompt() {
        var boxes = document.querySelectorAll(APP_PROMPTS);
        for (var i = 0; i < boxes.length; i++) {
            var box = boxes[i];
            if (box.style.display === 'none' || box.closest(TOP_BARS)) continue;
            var r = box.getBoundingClientRect();
            if (r.width === 0 || r.height === 0) continue;
            if ((box.textContent || '').length > 1000) continue;
            var text = spacedText(box);
            if (!text || text.length > 600 || !APP_PROMPT_TEXT.test(text)) continue;
            var video = findVideo();
            if (video && box.contains(video)) continue;
            // YouTube's own menu with an "Open App" item (see shareItemsInMenus).
            if (box.querySelector('[data-ss-share]')) continue;
            var leaf = upsellLabelIn(box);
            var menuItem = leaf && siteMenuItem(leaf);
            if (menuItem) {
                makeShareItem(menuItem);
                continue;
            }
            var controls = box.querySelectorAll('button, [role="button"]');
            for (var j = 0; j < controls.length; j++) {
                var label = (controls[j].getAttribute('aria-label') || controls[j].textContent || '').trim();
                if (CLOSE_LABEL.test(label)) {
                    controls[j].click();
                    return true;
                }
            }
            box.style.setProperty('display', 'none', 'important');
            hideOverlayBackdrops();
            return true;
        }
        return false;
    }

    function closeDialogAround(el) {
        var video = findVideo();
        var box = el.parentElement;
        for (var depth = 0; box && box !== document.body && depth < 8; depth++, box = box.parentElement) {
            if (video && box.contains(video)) break;   // walked out of the dialog
            var controls = box.querySelectorAll('button, [role="button"]');
            for (var j = 0; j < controls.length; j++) {
                var c = controls[j];
                if (c === el || c.contains(el)) continue;
                var label = (c.getAttribute('aria-label') || c.textContent || '').trim();
                if (CLOSE_LABEL.test(label)) {
                    c.click();
                    return true;
                }
            }
        }
        var dialog = el.closest('[role="dialog"], dialog, [aria-modal="true"]');
        if (dialog) {
            dialog.style.setProperty('display', 'none', 'important');
            hideOverlayBackdrops();
            return true;
        }
        return false;
    }

    // A dialog hidden by hand can leave its full-screen backdrop behind, which (even when
    // transparent) takes every tap meant for the page underneath.
    var BACKDROP_SELECTOR = 'c3-overlay, .c3-overlay, tp-yt-iron-overlay-backdrop, iron-overlay-backdrop, ' +
        '.dialog-backdrop, [class*="overlay-backdrop"]';

    function hideOverlayBackdrops() {
        var list = document.querySelectorAll(BACKDROP_SELECTOR);
        for (var i = 0; i < list.length; i++) {
            if (getComputedStyle(list[i]).position === 'fixed') list[i].style.setProperty('display', 'none', 'important');
        }
    }

    // YouTube's own top-right menu (signed out: Sign in, Settings, Your data in YouTube, Open App,
    // Feedback, Help) has "Open App" as one item of a list. It is not a prompt: the menu stays,
    // and that item becomes "Share", which hands the page's link to the app (Android's share
    // sheet). Agreed December 2026.
    var MENU_ITEM_TEXT_MAX = 60;

    // A control whose label means "Open App" inside one of YouTube's menus. A menu: the item (the
    // largest box around the label holding nothing else) has, at its own level or one or two
    // levels up, at least two other items, each a short tappable entry; none of them closes a
    // prompt, opens the app or talks about the app, and there is no other text (prompts have
    // a message).
    function siteMenuItem(el) {
        if (!el || el.nodeType !== 1 || !document.body || !document.body.contains(el)) return null;
        var label = spacedText(el);
        if (!label || label.length > 40 || !APP_UPSELL_LABEL.test(label)) return null;
        var item = el;
        for (var d = 0; d < 6 && item.parentElement && item.parentElement !== document.body; d++) {
            if (spacedText(item.parentElement) !== label) break;
            item = item.parentElement;
        }
        var node = item;
        for (var level = 0; level < 3; level++) {
            var list = node.parentElement;
            if (!list || list === document.body || list === document.documentElement) return null;
            var others = 0;
            for (var i = 0; i < list.children.length; i++) {
                var sib = list.children[i];
                if (sib === node) continue;
                var t = spacedText(sib);
                if (hasCloseControl(sib)) return null;
                if (!t) continue;
                if (t.length > MENU_ITEM_TEXT_MAX || CLOSE_LABEL.test(t) || APP_UPSELL_LABEL.test(t) || APP_PROMPT_TEXT.test(t)) return null;
                if (!tappable(sib)) return null;
                others++;
            }
            if (others >= 2) return item;
            node = list;
        }
        return null;
    }

    var CONTROL_SELECTOR = 'button, a[href], [role="button"], [role="menuitem"], [role="option"]';

    function tappable(el) {
        return !!((el.matches && el.matches(CONTROL_SELECTOR)) || el.querySelector(CONTROL_SELECTOR));
    }

    function hasCloseControl(el) {
        var controls = Array.prototype.slice.call(el.querySelectorAll('button, [role="button"]'));
        if (el.matches && el.matches('button, [role="button"]')) controls.push(el);
        for (var i = 0; i < controls.length; i++) {
            var label = (controls[i].getAttribute('aria-label') || controls[i].textContent || '').trim();
            if (label && CLOSE_LABEL.test(label)) return true;
        }
        return false;
    }

    // The innermost element of [box] whose text is an "Open App" label (parents come before
    // their children in document order, so the last match on a chain is the innermost).
    function upsellLabelIn(box) {
        var all = box.querySelectorAll('*');
        var found = null;
        for (var i = 0; i < all.length; i++) {
            var t = spacedText(all[i]);
            if (!t || t.length > 40 || !APP_UPSELL_LABEL.test(t)) continue;
            if (!found || found.contains(all[i])) found = all[i];
        }
        return found;
    }

    // "Open App" items of YouTube's menus, found by their buttons (the usual markup) or menu items.
    function shareItemsInMenus() {
        var controls = document.querySelectorAll('button, [role="button"], [role="menuitem"]');
        for (var i = 0; i < controls.length; i++) {
            var c = controls[i];
            var text = (c.textContent || '').trim();
            if (!text || text.length > 40 || !APP_UPSELL_LABEL.test(text)) continue;
            if (c.closest(TOP_BARS) || c.closest('[data-ss-share]')) continue;
            var item = siteMenuItem(c);
            if (item) makeShareItem(item);
        }
    }

    function makeShareItem(item) {
        if (item.getAttribute('data-ss-share') === '1') return;
        item.setAttribute('data-ss-share', '1');
        var texts = [];
        var walker = document.createTreeWalker(item, NodeFilter.SHOW_TEXT, null);
        for (var n = walker.nextNode(); n; n = walker.nextNode()) {
            if (n.nodeValue.trim()) texts.push(n);
        }
        var replaced = false;
        for (var i = 0; i < texts.length; i++) {
            var v = texts[i].nodeValue.trim();
            if (APP_UPSELL_LABEL.test(v)) {
                texts[i].nodeValue = texts[i].nodeValue.replace(v, 'Share');
                replaced = true;
            }
        }
        if (!replaced && texts.length) {
            // The label split over several text nodes: the first says "Share", the rest nothing.
            texts[0].nodeValue = 'Share';
            for (var j = 1; j < texts.length; j++) texts[j].nodeValue = '';
        }
        var labelled = [item].concat(Array.prototype.slice.call(item.querySelectorAll('[aria-label]')));
        for (var k = 0; k < labelled.length; k++) {
            var aria = labelled[k].getAttribute('aria-label');
            if (aria && APP_UPSELL_LABEL.test(aria.trim())) labelled[k].setAttribute('aria-label', 'Share');
        }
    }

    // A tap on the menu's share item (or on its "Open App" label before it was renamed): the
    // page's link goes to the app, YouTube never sees the tap, and the menu closes.
    function menuShareItemAt(target) {
        if (!target || target.nodeType !== 1 || !target.closest) return null;
        var marked = target.closest('[data-ss-share]');
        if (marked) return marked;
        var el = target;
        for (var d = 0; d < 6 && el && el !== document.body; d++, el = el.parentElement) {
            var t = spacedText(el);
            if (t.length > 40) return null;
            if (t && APP_UPSELL_LABEL.test(t)) return el.closest(TOP_BARS) ? null : siteMenuItem(el);
        }
        return null;
    }

    function itemShown(item) {
        if (!item.isConnected) return false;
        var r = item.getBoundingClientRect();
        return r.width > 0 && r.height > 0 && getComputedStyle(item).visibility !== 'hidden';
    }

    function pressEscape() {
        var esc = { key: 'Escape', code: 'Escape', keyCode: 27, which: 27, bubbles: true, cancelable: true };
        (document.activeElement || document.body).dispatchEvent(new KeyboardEvent('keydown', esc));
    }

    // Closed as the user would. m.youtube.com opens its menus as a history entry (the page's
    // address gets a "#..." part, e.g. "#menu"), which Android's back button closes: so does going
    // back here (seen in the app, December 2026). Otherwise Escape, then a tap on the menu's
    // backdrop; hidden only if none of these worked (YouTube may then not show it again until
    // the page reloads).
    function closeMenuOf(item) {
        var viaHistory = location.hash.length > 1;
        try {
            if (viaHistory) {
                history.back();
            } else {
                pressEscape();
            }
        } catch (e) {}
        setTimeout(function () {
            if (!itemShown(item)) return;
            var backs = document.querySelectorAll(BACKDROP_SELECTOR);
            for (var i = 0; i < backs.length; i++) {
                var r = backs[i].getBoundingClientRect();
                if (r.width > 0 && r.height > 0 && getComputedStyle(backs[i]).position === 'fixed') {
                    try { backs[i].click(); } catch (e) {}
                    break;
                }
            }
            setTimeout(function () {
                if (!itemShown(item)) return;
                var box = item.closest('[role="dialog"], dialog, [aria-modal="true"], [role="menu"], [role="listbox"]') ||
                    fixedAncestor(item);
                if (box) {
                    box.style.setProperty('display', 'none', 'important');
                    hideOverlayBackdrops();
                }
            }, 150);
        }, 150);
    }

    window.addEventListener('click', function (e) {
        var item = menuShareItemAt(e.target);
        if (!item) {
            // A tap may have opened a menu: rename its "Open App" item before the next heartbeat.
            if (inForeground()) setTimeout(shareItemsInMenus, 250);
            return;
        }
        e.preventDefault();
        e.stopImmediatePropagation();
        makeShareItem(item);
        // The page's address without the menu's "#..." part.
        report('onShareLink', location.href.split('#')[0]);
        closeMenuOf(item);
    }, true);

    function hideOpenAppIn(bar) {
        var candidates = bar.querySelectorAll('button, a, [role="button"]');
        for (var i = 0; i < candidates.length; i++) {
            var el = candidates[i];
            var text = (el.textContent || '').trim();
            var aria = (el.getAttribute('aria-label') || '').trim();
            if (!OPEN_APP_LABEL.test(text) && !OPEN_APP_LABEL.test(aria)) continue;
            var target = (el.closest && el.closest('ytm-button-renderer')) || el;
            if (target.style.display !== 'none') target.style.setProperty('display', 'none', 'important');
        }
    }

    // ---------------------------------------------------------------------------------------
    // 4. Player hooks: ad fallback, speed, SponsorBlock, state reporting
    // ---------------------------------------------------------------------------------------
    var hookedPlayer = null;
    var hookedVideo = null;
    var playerObserver = null;
    var adActive = false;
    var savedMuted = false;
    var settingRate = false;
    var lastLoadAt = 0;
    var userPaused = false;      // pause requested by the user through the app (notification, PiP button)
    // A page the app loaded for a video the native player gave up while paused starts paused
    // (config.nativePaused, holdHandoverPaused).
    applyNativePaused();
    // When the video began waiting for data (0: it is not). Reported, so the app can play a
    // downloaded song when this lasts (no connection).
    var stallSince = 0;
    var pipKeeper = null;
    var adTimer = null;
    // Start-up diagnostics for the current video (shown in the app's settings).
    function newDiag(videoId, navAt) {
        return { videoId: videoId, navAt: navAt, loadMs: -1, startMs: -1, adMs: 0, adSince: 0, pruned: 0, boosted: 0,
            fresh: false, domMs: -1, ctlMs: -1, listMs: -1 };
    }
    var diag = newDiag('', Date.now() - Math.round((window.performance && performance.now()) || 0));
    // A video page that was loaded (by the app, a link or a reload), not reached inside YouTube's
    // page: its video's times count from the page's start (see watchPageReady).
    var loadedVideoId = currentVideoId();
    diag.fresh = !!loadedVideoId;
    // PiP pauses: refused page calls (YouTube's own code) vs pauses that came from the browser.
    var pipStats = { blocked: 0, system: 0, stalls: 0 };
    var allowPauseCall = false;   // true while the app itself pauses
    var lastPauseCallAt = 0;

    // In PiP the only legitimate pause is the user's (through the app's PiP button). YouTube's
    // player pauses the video when it enters the PiP window; refusing that call is what keeps
    // playback smooth (resuming afterwards made it stutter: pause, play, pause...). Videos marked
    // backgroundable (allowBackgroundPlay) are not paused there at all; this guard stays for
    // anything that still pauses, such as a response the page read before this script.
    (function installPauseGuard() {
        var proto = window.HTMLMediaElement && HTMLMediaElement.prototype;
        if (!proto || !proto.pause) return;
        var nativePause = proto.pause;
        proto.pause = function () {
            if (config.pip && !userPaused && !allowPauseCall && this.tagName === 'VIDEO' && !this.ended) {
                pipStats.blocked++;
                resyncPlayer();
                return;
            }
            lastPauseCallAt = Date.now();
            return nativePause.apply(this, arguments);
        };
    })();

    // The refused pause leaves YouTube's player believing it is paused, and a "paused" player
    // stops downloading: invisible for normal videos (long buffer), but live streams run dry
    // every few seconds. Tell the player to play again (at most every 2 s).
    var lastResyncAt = 0;
    function resyncPlayer() {
        var now = Date.now();
        if (now - lastResyncAt < 2000) return;
        lastResyncAt = now;
        setTimeout(function () {
            var player = hookedPlayer || findPlayer();
            if (config.pip && !userPaused && player && typeof player.playVideo === 'function') {
                try { player.playVideo(); } catch (e) {}
            }
        }, 0);
    }

    // Browse page: refuse playback (feed previews, or a watch page reached before the app moved
    // the video to the player page).
    (function installBrowsePlayBlock() {
        if (!isBrowsePage()) return;
        var proto = window.HTMLMediaElement && HTMLMediaElement.prototype;
        if (!proto || !proto.play) return;
        proto.play = function () {
            try { this.pause(); } catch (e) {}
            return Promise.reject(new DOMException('Videos play in the player page', 'NotAllowedError'));
        };
    })();

    // The app plays downloaded songs in place of the page (no connection, or YouTube Music stopped
    // loading): config.hold. The page must stay silent then. A page that starts playing again takes
    // Android's audio focus, and the app's player stops for good: found 2026-12-22 on a phone, a
    // song stalled in the background, the app switched, the page started again and both ended up
    // silent. The app's own play command (it clears the hold) and a real tap on the page still play.
    var holdStats = { refused: 0, queueRefused: 0, song: '', tapCleared: 0 };
    (function installHoldGuard() {
        if (isBrowsePage()) return;
        var proto = window.HTMLMediaElement && HTMLMediaElement.prototype;
        if (!proto || !proto.play) return;
        var nativePlay = proto.play;
        proto.play = function () {
            if (config.hold && !(navigator.userActivation && navigator.userActivation.isActive)) {
                holdStats.refused++;
                return Promise.reject(new DOMException('Downloaded songs are playing', 'NotAllowedError'));
            }
            return nativePlay.apply(this, arguments);
        };
    })();
    internals.hold = function () {
        return { hold: !!config.hold, refused: holdStats.refused, queueRefused: holdStats.queueRefused,
            song: holdStats.song, tapCleared: holdStats.tapCleared, queueGuard: !!guardedMusicStore };
    };

    // Held, YouTube Music must also stay on its song. Without a connection every song fails ("An
    // error occurred") and YouTube Music moves on to the next one ~10 s later, through its whole
    // queue (found 2026-12-26: the song screen ended on another song, paused at 0:00, while the
    // app's downloaded song played). A song's end and each failure move on through its queue's
    // store: SHIFT_AUTOPLAY_ITEMS (a radio's next song into the queue), then SET_INDEX (read on
    // the live site, 2026-12-26). While held those two actions are dropped, so the page stays on
    // its song; held taps on the page itself clear the hold first (below), so YouTube Music's own
    // Next and a tapped queue song still work.
    var HELD_QUEUE_ACTIONS = { SET_INDEX: 1, SHIFT_AUTOPLAY_ITEMS: 1 };
    var guardedMusicStore = null;

    // YouTube Music's queue store (Redux): its queue service's, the app element's own property
    // (`queue.store`, names kept by YouTube's compiler). null when not there.
    function musicQueueStore() {
        var app = document.querySelector('ytmusic-app');
        if (!app) return null;
        var queue = null;
        try { queue = (app.inst && app.inst.queue) || app.queue || null; } catch (e) {}
        var store = queue && queue.store;
        return store && typeof store.dispatch === 'function' && typeof store.getState === 'function' ? store : null;
    }

    function guardMusicQueue() {
        if (!isMusicSite()) return;
        var store = musicQueueStore();
        if (!store || store === guardedMusicStore) return;
        var dispatch = store.dispatch;
        store.dispatch = function (action) {
            if (action && HELD_QUEUE_ACTIONS[action.type] === 1) {
                if (config.hold) {
                    holdStats.queueRefused++;
                    return action;
                }
                if (endHeld()) {
                    endHoldStats.queueRefused++;
                    return action;
                }
            }
            return dispatch.apply(this, arguments);
        };
        guardedMusicStore = store;
    }

    // "Play saved songs in the background" (the app's BackgroundSongsRule): with the app hidden,
    // the next songs of YouTube Music's queue that the app has saved play in its own player. It
    // takes over at the end of a song (config.endHold names it), so at that song's end YouTube
    // Music must not move on: its queue's moves are dropped as while held (guardMusicQueue) and
    // the page's own autoplay waits; the song simply ends here and the page reports it ended. The
    // app then holds the page (config.hold) and plays the next song itself. Before the end, and
    // for any other song, nothing changes. If the app lets go instead (endHold cleared while not
    // held: the app came to the front, the next song is not saved after all), a song that ended
    // meanwhile moves on now, as it would have.
    var endHoldStats = { queueRefused: 0, ended: 0, released: 0, song: '' };
    internals.endHold = function () {
        return { endHold: config.endHold || '', held: endHeld(), queueRefused: endHoldStats.queueRefused,
            ended: endHoldStats.ended, released: endHoldStats.released, song: endHoldStats.song };
    };

    // The song playing has ended here: its media element, or YouTube's player state 0 (some
    // players stop at the end without the element's `ended`).
    function songAtEnd(v) {
        if (v && v.ended) return true;
        var player = hookedPlayer || findPlayer();
        var state = -2;
        try { if (player && typeof player.getPlayerState === 'function') state = player.getPlayerState(); } catch (e) {}
        return state === 0;
    }

    // The song the app takes over at has ended here (songAtEnd).
    function endHeld() {
        if (!config.endHold || !isMusicSite() || !isPlayerRole()) return false;
        if (playingVideoId() !== config.endHold) return false;
        return songAtEnd(hookedVideo || findVideo());
    }

    // endHold changed from [was]: the queue guard for a new song, or a song left ended moves on.
    // "Ended" is endHeld's own test: its queue moves were dropped also for a song that only
    // reached state 0, and nothing else moves such a song on (scheduleAutoAdvance waits for the
    // element's `ended`), so the page stayed at its end (review of 27 Dec 2026).
    function noteEndHold(was) {
        if (config.endHold) try { guardMusicQueue(); } catch (e) {}
        if (!was || was === config.endHold || config.hold) return;
        var v = hookedVideo || findVideo();
        if (playingVideoId() !== was || userPaused || adActive || !songAtEnd(v)) return;
        endHoldStats.released++;
        if (v && v.ended && hiddenForAutoplay()) { scheduleAutoAdvance(v); return; }
        // Hidden: the song the page moves to starts although nobody tapped (resumeAfterAdvance).
        if (hiddenForAutoplay()) noteAdvance('queue');
        next();
    }

    // Downloaded songs took over: whatever still plays here stops, through the player's own API
    // too (so YouTube Music knows it is paused), the page's own autoplay is called off, and the
    // song it was on is remembered (internals.hold().song).
    function holdPage() {
        cancelAutoAdvance();
        clearAdvanceFlag();
        pendingStart = null;
        holdStats.song = playingVideoId();
        try { guardMusicQueue(); } catch (e) {}
        var player = hookedPlayer || findPlayer();
        var held = findVideo();
        if (held && !held.paused) {
            if (player && typeof player.pauseVideo === 'function') try { player.pauseVideo(); } catch (e) {}
            if (!held.paused) pauseVideo(held);
        }
    }

    // A real tap on a control that starts playback (the play button, Next / Previous, a song in
    // the queue or a list, a song's play button or link) while held: the user picked YouTube
    // Music, so the hold goes before the page's own handler runs (YouTube Music's buttons act on
    // the touch's end, before the click). Not for the player bar or the video themselves (they
    // expand or show the controls), album or playlist tiles (they only open a page), scrolls,
    // other taps, or a click made by script (untrusted). The app's next config while downloads
    // still play holds the page again (setConfig), e.g. once the page is covered or hidden.
    var HOLD_TAP_TARGETS = '#play-pause-button, .play-pause-button, .next-button, .previous-button, ' +
        'ytmusic-play-button-renderer, ytmusic-player-queue-item, a[href*="watch?v="]';
    // A list row or tile plays only when it is a song's (it links to a song's page).
    var HOLD_TAP_ROWS = 'ytmusic-responsive-list-item-renderer, ytmusic-two-row-item-renderer';
    var HOLD_TAP_SLOP_PX = 16;
    var holdTapStart = null;

    // 'play': the play/pause control; true: another control that plays; false: none.
    function holdTapTarget(e) {
        var t = e.target;
        if (!t || t.nodeType !== 1 || typeof t.closest !== 'function') return false;
        for (var n = t; n && n.nodeType === 1 && n !== document.body; n = n.parentElement) {
            if (isPlayPauseControl(n)) return 'play';
        }
        if (t.closest(HOLD_TAP_TARGETS)) return true;
        var row = t.closest(HOLD_TAP_ROWS);
        return !!(row && row.querySelector('a[href*="watch?v="]'));
    }

    function clearHoldOnTap(e) {
        if (!config.hold || !e.isTrusted) return;
        var target = holdTapTarget(e);
        if (!target) return;
        config.hold = false;
        holdStats.tapCleared++;
        // YouTube Music's own play does nothing on a song that failed while held: loaded again.
        if (target === 'play') {
            setTimeout(function () {
                if (heldSongStuck(true)) reloadStuckSong(playingVideoId(), 0);
            }, PLAY_TAP_CHECK_MS);
        }
    }

    (function installHoldTap() {
        if (isBrowsePage()) return;
        window.addEventListener('pointerdown', function (e) {
            holdTapStart = config.hold && e.isTrusted ? { x: e.clientX, y: e.clientY, at: Date.now() } : null;
        }, { capture: true, passive: true });
        window.addEventListener('pointerup', function (e) {
            var start = holdTapStart;
            holdTapStart = null;
            if (!start || Date.now() - start.at > 1000) return;
            if (Math.abs(e.clientX - start.x) > HOLD_TAP_SLOP_PX || Math.abs(e.clientY - start.y) > HOLD_TAP_SLOP_PX) return;
            clearHoldOnTap(e);
        }, { capture: true, passive: true });
        window.addEventListener('click', clearHoldOnTap, { capture: true, passive: true });
    })();

    // YouTube Music's song that failed (no connection) is stuck: unstarted with no media, and
    // neither its own play nor a navigation to it loads it again (tried on the live site,
    // 2026-12-26). Loading it through the player API does.
    function musicSongStuck() {
        if (!isMusicSite()) return false;
        var player = hookedPlayer || findPlayer();
        if (!player || typeof player.getPlayerState !== 'function' || typeof player.loadVideoById !== 'function') return false;
        var state = -2;
        try { state = player.getPlayerState(); } catch (e) {}
        var v = findVideo();
        return (state === -1 || state === 5) && (!v || v.readyState === 0);
    }

    // A song stuck that way because of the hold: held now ([wasHold]) or the song held at the
    // switch (holdStats.song), so a song merely still loading is not loaded again. Nor is a song
    // just loaded again (songReloaded): until /player answers it still looks stuck, and the app's
    // play() right after its open ('same') would load it a second time, from 0:00.
    var SONG_RELOAD_QUIET_MS = 5000;
    var songReloaded = { id: '', at: 0 };
    // The song is the one the page's player holds (playingVideoId): YouTube Music's search, album
    // or artist page can show while it sits in the player bar.
    function heldSongStuck(wasHold) {
        var id = playingVideoId();
        if (!id) return false;
        if (songReloaded.id === id && Date.now() - songReloaded.at < SONG_RELOAD_QUIET_MS) return false;
        return (wasHold || id === holdStats.song) && musicSongStuck();
    }

    // Play for the app's commands: a song stuck after the hold is loaded again where it was.
    function resumeOrReload(v, wasHold) {
        if (heldSongStuck(wasHold)) {
            var at = 0;
            try { at = Math.floor((v && v.currentTime) || 0); } catch (e) {}
            if (reloadStuckSong(playingVideoId(), at)) return;
        }
        resumeVideo(v);
    }

    function reloadStuckSong(id, startSec) {
        var player = hookedPlayer || findPlayer();
        var args = { videoId: id };
        if (startSec > 0) args.startSeconds = startSec;
        try { player.loadVideoById(args); } catch (e) { return false; }
        songReloaded = { id: id, at: Date.now() };
        songLoadedInPlace = id;
        ensureMusicWatchNext(id);
        return true;
    }

    // The song screen of a song loaded again that way (found 2026-12-26): its Up next, Lyrics and
    // Related tabs stayed a spinner for good. They come from YouTube Music's /youtubei/v1/next
    // answer for the song, which had failed too while the connection was gone, and
    // loadVideoById fetches only /player. YouTube Music asks for it again only when its queue's
    // index changes (its queue service, read on the live site), which a song loaded in place
    // never does; a navigation to the song playing is either ignored (with its index) or starts a
    // new queue. So the page asks for it as YouTube Music does (its own network manager, the
    // queue item's watch endpoint) and hands the answer to the song screen with the same store
    // actions YouTube Music's queue service uses after its own request: the song keeps playing
    // where it is and the queue is not touched. Only while that song is the one shown, and only
    // if its answer did not come by itself; tried again while the connection is still coming
    // back (WATCH_NEXT_TRIES, WATCH_NEXT_RETRY_MS apart).
    var WATCH_NEXT_CHECK_MS = 1500;
    var WATCH_NEXT_RETRY_MS = 5000;
    var WATCH_NEXT_TRIES = 4;
    var watchNextFix = { id: '', tries: 0, timer: 0, waitOnline: false, asked: 0, filled: 0, failed: 0, last: '' };
    internals.watchNextFix = function () {
        return { id: watchNextFix.id, tries: watchNextFix.tries, asked: watchNextFix.asked, filled: watchNextFix.filled,
            failed: watchNextFix.failed, last: watchNextFix.last };
    };
    internals.setWatchNextTimes = function (check, retry) {
        WATCH_NEXT_CHECK_MS = check;
        WATCH_NEXT_RETRY_MS = retry;
    };

    function ensureMusicWatchNext(id) {
        if (!isMusicSite() || !id) return;
        if (watchNextFix.timer) clearTimeout(watchNextFix.timer);
        watchNextFix.id = id;
        watchNextFix.tries = 0;
        watchNextFix.waitOnline = false;
        watchNextFix.timer = setTimeout(checkMusicWatchNext, WATCH_NEXT_CHECK_MS);
        if (!watchNextOnlineHooked) {
            watchNextOnlineHooked = true;
            window.addEventListener('online', function () {
                if (!watchNextFix.waitOnline || watchNextFix.timer) return;
                watchNextFix.waitOnline = false;
                watchNextFix.timer = setTimeout(checkMusicWatchNext, WATCH_NEXT_CHECK_MS);
            });
        }
    }
    var watchNextOnlineHooked = false;

    // The renderer of a queue item (a plain one, or the song side of a song / video pair).
    function queueItemRenderer(item) {
        if (!item) return null;
        if (item.playlistPanelVideoRenderer) return item.playlistPanelVideoRenderer;
        var w = item.playlistPanelVideoWrapperRenderer;
        return (w && w.primaryRenderer && w.primaryRenderer.playlistPanelVideoRenderer) || null;
    }

    // The song screen has the answer of YouTube Music's /next for [id]: only a server answer has
    // trackingParams (the one YouTube Music builds while it waits has not).
    function musicWatchNextHas(store, id) {
        var page = null;
        try { page = store.getState().playerPage; } catch (e) {}
        var r = page && page.playerPageWatchNextResponse;
        if (!r || !r.trackingParams) return false;
        var e = r.currentVideoEndpoint && r.currentVideoEndpoint.watchEndpoint;
        return !!(e && e.videoId === id);
    }

    function retryMusicWatchNext(why) {
        watchNextFix.last = why;
        if (watchNextFix.tries >= WATCH_NEXT_TRIES) return;
        watchNextFix.timer = setTimeout(checkMusicWatchNext, WATCH_NEXT_RETRY_MS);
    }

    function checkMusicWatchNext() {
        watchNextFix.timer = 0;
        var id = watchNextFix.id;
        if (!id || playingVideoId() !== id) { watchNextFix.last = 'moved on'; return; }
        var app = document.querySelector('ytmusic-app');
        var inst = app && (app.inst || app);
        var store = musicQueueStore();
        var net = inst && inst.networkManager;
        if (!store || !net || typeof net.fetch !== 'function') { watchNextFix.last = 'no YouTube Music api'; return; }
        if (musicWatchNextHas(store, id)) { watchNextFix.last = 'came by itself'; return; }
        // Offline: nothing is asked until the connection is back (the 'online' event), rather
        // than waking every few seconds for as long as it stays gone.
        if (navigator.onLine === false) {
            watchNextFix.last = 'offline';
            watchNextFix.waitOnline = true;
            return;
        }
        // The queue item's own endpoint (its list, place and params), as YouTube Music asks.
        var req = { enablePersistentPlaylistPanel: true, tunerSettingValue: 'AUTOMIX_SETTING_NORMAL', isAudioOnly: true, videoId: id };
        try {
            var q = store.getState().queue;
            var r = queueItemRenderer(q && q.items && q.items[q.selectedItemIndex]);
            var we = r && r.videoId === id && r.navigationEndpoint && r.navigationEndpoint.watchEndpoint;
            if (we) {
                ['playlistId', 'index', 'params', 'playlistSetVideoId'].forEach(function (k) {
                    if (we[k] !== undefined && we[k] !== null) req[k] = we[k];
                });
            } else {
                var list = new URL(location.href).searchParams.get('list');
                if (list) req.playlistId = list;
            }
        } catch (e) {}
        watchNextFix.tries++;
        watchNextFix.asked++;
        var answer;
        try { answer = net.fetch('/next', req); } catch (e) { answer = null; }
        if (!answer || typeof answer.then !== 'function') { watchNextFix.failed++; return retryMusicWatchNext('no request'); }
        answer.then(function (resp) {
            // Meanwhile another song, or YouTube Music's own answer came.
            if (playingVideoId() !== id || watchNextFix.id !== id) { watchNextFix.last = 'moved on'; return; }
            if (musicWatchNextHas(store, id)) { watchNextFix.last = 'came by itself'; return; }
            var e = resp && resp.currentVideoEndpoint && resp.currentVideoEndpoint.watchEndpoint;
            if (!resp || !resp.contents || (e && e.videoId && e.videoId !== id)) {
                watchNextFix.failed++;
                return retryMusicWatchNext('no answer');
            }
            var c = resp.contents.singleColumnMusicWatchNextResultsRenderer || null;
            var tabbed = c && c.tabbedRenderer && c.tabbedRenderer.watchNextTabbedResultsRenderer;
            store.dispatch({ type: 'SET_PLAYER_PAGE_WATCH_NEXT_RESPONSE', payload: resp });
            store.dispatch({ type: 'SET_PLAYER_OVERLAY', payload: resp.playerOverlays || null });
            store.dispatch({ type: 'SET_PLAYER_PAGE_WATCH_NEXT_METADATA', payload: (c && c.metadataScreen) || null });
            store.dispatch({ type: 'SET_PLAYER_PAGE_TABS', payload: (tabbed && tabbed.tabs) || [] });
            store.dispatch({ type: 'SET_PLAYER_PAGE_TABS_CONTENT', payload: {} });
            watchNextFix.filled++;
            watchNextFix.last = 'filled';
        }, function () {
            watchNextFix.failed++;
            retryMusicWatchNext('failed');
        });
    }

    // m.youtube.com outside a watch page (no video id in the address): YouTube plays feed items
    // there as muted previews. Those are never unmuted (see ensureSound). The player page no
    // longer opens on YouTube's home page (BrowserController), so normally it never shows one.
    // Refusing the previews' play() here instead coincided with a ~30 s black start screen on a
    // phone (YouTube's preview code probably kept retrying); do not reintroduce that.
    function outsideWatchPage() {
        return isMobileYouTube && !currentVideoId();
    }

    function pauseVideo(v) {
        allowPauseCall = true;
        try { v.pause(); } finally { allowPauseCall = false; }
    }

    // Resume through YouTube's player API when available so its own state stays in sync;
    // calling video.play() behind its back makes the player pause it again.
    function resumeVideo(v) {
        var player = hookedPlayer || findPlayer();
        if (player && typeof player.playVideo === 'function') {
            try { player.playVideo(); } catch (e) {}
        }
        if (v && v.paused) v.play().catch(function () {});
    }

    // ---- taps on the page's own play/pause button ----------------------------------------
    // Reported from a phone: YouTube's play/pause on the video stopped reacting while the app's
    // mini-player could still pause. A tap on a visible play/pause control that has not changed
    // playback after PLAY_TAP_CHECK_MS is applied by the app; each such fix is counted for
    // Settings > Diagnostics together with the element that was on top at the tapped point.
    var PLAY_TAP_CHECK_MS = 400;
    var PLAY_PAUSE_LABEL = /^(pause|play)( video)?( \(k\))?$/i;
    var PLAYER_AREA = '#movie_player, .html5-video-player, #player-container-id, ytm-custom-control, ' +
        'ytmusic-player-bar, ytmusic-player';
    var tapFix = { count: 0, top: '' };
    var pendingPlayTap = null;
    var lastPointerAt = 0;

    function isPlayPauseControl(el) {
        var cls = typeof el.className === 'string' ? el.className : '';
        if (/play-pause|ytp-play-button/.test(cls) || el.id === 'play-pause-button') return true;
        return PLAY_PAUSE_LABEL.test((el.getAttribute('aria-label') || el.getAttribute('title') || '').trim());
    }

    // Laid out, not display:none / visibility:hidden, and not faded out (YouTube hides its
    // controls by fading them).
    function shownOnScreen(el) {
        var r = el.getBoundingClientRect();
        if (r.width < 8 || r.height < 8) return false;
        var opacity = 1;
        for (var n = el; n && n.nodeType === 1; n = n.parentElement) {
            var cs = getComputedStyle(n);
            if (cs.display === 'none' || cs.visibility === 'hidden') return false;
            var o = parseFloat(cs.opacity);
            opacity *= isNaN(o) ? 1 : o;
            if (opacity < 0.5) return false;
            if (n === document.body) break;
        }
        return true;
    }

    function playPauseControlAt(x, y) {
        var areas = document.querySelectorAll(PLAYER_AREA);
        for (var a = 0; a < areas.length; a++) {
            var box = areas[a].getBoundingClientRect();
            if (x < box.left || x > box.right || y < box.top || y > box.bottom) continue;
            var controls = areas[a].querySelectorAll('button, [role="button"]');
            for (var i = 0; i < controls.length; i++) {
                var el = controls[i];
                if (!isPlayPauseControl(el)) continue;
                var r = el.getBoundingClientRect();
                if (x < r.left - 6 || x > r.right + 6 || y < r.top - 6 || y > r.bottom + 6) continue;
                if (shownOnScreen(el)) return el;
            }
        }
        return null;
    }

    function describeElement(el, control) {
        if (!el) return 'nothing';
        if (el === control || (control && control.contains(el))) return 'the button itself';
        var cls = typeof el.className === 'string' ? el.className.trim().split(/\s+/)[0] : '';
        return (el.tagName.toLowerCase() + (el.id ? '#' + el.id : '') + (cls ? '.' + cls : '')).slice(0, 60);
    }

    window.addEventListener('pointerdown', function (e) {
        lastPointerAt = Date.now();
        lastPointerTarget = e.target;
        pendingPlayTap = null;
        // Not on the Shorts tab: every swipe starts with a pointerdown there, and the search
        // below (the whole carousel, boxes and styles) could force a layout as the drag begins;
        // a tap on a Short pauses through YouTube's own reel player.
        if (isBrowsePage() || isShortsRole() || e.isPrimary === false) return;
        // SponsorBlock's chip (Undo, Skip) sits near the controls: a tap on it is not play/pause.
        if (e.target && e.target.closest && e.target.closest('#ss-sb-chip')) return;
        var control = playPauseControlAt(e.clientX, e.clientY);
        var v = control && findVideo();
        if (!v || v.ended || adActive) return;
        pendingPlayTap = { at: Date.now(), x: e.clientX, y: e.clientY, wantPause: !v.paused, control: control };
    }, true);

    window.addEventListener('pointerup', function (e) {
        var tap = pendingPlayTap;
        pendingPlayTap = null;
        if (!tap || Date.now() - tap.at > 800 || Math.abs(e.clientX - tap.x) > 16 || Math.abs(e.clientY - tap.y) > 16) return;
        userPaused = tap.wantPause;
        setTimeout(function () {
            var v = findVideo();
            if (!v || v.ended || adActive || tap.wantPause === v.paused) return;   // the page handled it
            tapFix.count++;
            tapFix.top = describeElement(document.elementFromPoint(tap.x, tap.y), tap.control);
            if (tap.wantPause) pauseVideo(v); else resumeVideo(v);
            reportState(true);
        }, PLAY_TAP_CHECK_MS);
    }, true);

    // ---- sound: undo YouTube's muted autoplay ---------------------------------------------
    // YouTube starts a video muted ("Tap to unmute") when its page was opened without a tap on
    // it: the app's own page loads (the first video after opening the app, links opened in the
    // app) and autoplay while the screen is off. The WebView allows sound without a tap, so the
    // video is unmuted when it plays, through the player's API so YouTube's own state follows.
    // A mute the user chose on the page (a tap on a mute/volume control) is kept, also for later
    // videos in this tab, until they unmute. Ads keep the fallback's muting (section 4).
    var lastPointerTarget = null;
    var userMuted = false;
    var USER_MUTED_FLAG = 'streamshield.userMuted';
    var MAX_UNMUTES_PER_VIDEO = 5;
    var unmutes = { id: '', count: 0 };
    var unmuting = false;
    try { userMuted = sessionStorage.getItem(USER_MUTED_FLAG) === '1'; } catch (e) {}

    // YouTube's "Tap to unmute" button flashes while the app unmutes the video itself: it is
    // hidden then, and shown again when the user muted on purpose or unmuting did not work (still
    // muted 1.5 s after an attempt, or the attempts for this video used up).
    var SOUND_LABEL_CSS = '.ytp-unmute { display: none !important; }';
    var SOUND_CHECK_MS = 1500;
    var soundLabelHidden = true;

    function updateSoundLabel() {
        ensureStyle('streamshield-sound-label', SOUND_LABEL_CSS, soundLabelHidden && !userMuted && !isBrowsePage());
    }

    function stillMuted(video) {
        var player = hookedPlayer || findPlayer();
        var playerMuted = false;
        try { playerMuted = !!(player && typeof player.isMuted === 'function' && player.isMuted()); } catch (e) {}
        return video.muted || video.volume === 0 || playerMuted;
    }

    function isMuteControl(el) {
        for (var n = el, depth = 0; n && n.nodeType === 1 && depth < 6; n = n.parentElement, depth++) {
            var cls = typeof n.className === 'string' ? n.className : '';
            var label = (n.getAttribute('aria-label') || n.getAttribute('title') || '') + ' ' + cls;
            if (/mute|volume/i.test(label)) return true;
        }
        return false;
    }

    function setUserMuted(muted) {
        userMuted = muted;
        try {
            if (muted) sessionStorage.setItem(USER_MUTED_FLAG, '1');
            else sessionStorage.removeItem(USER_MUTED_FLAG);
        } catch (e) {}
        updateSoundLabel();
    }

    function ensureSound(video) {
        // Only the video of a watch page (or a song): feed previews stay as YouTube started them.
        // A part SponsorBlock mutes (section 4) stays muted.
        // Nor a video prepared for the app's switch (nativePrepare): silent until the switch.
        // Nor the page's copy of a video the app's player plays (config.nativeVideo).
        if (!video || adActive || userMuted || sponsorMute || resumeHush || nativePrep.id || isBrowsePage() || outsideWatchPage()) return;
        if (config.nativeVideo && config.nativeVideo === currentVideoId()) return;
        if (!stillMuted(video)) return;
        // At most a few times per video, so the app never fights the page in a loop.
        var id = playingVideoId();
        if (unmutes.id !== id) {
            unmutes = { id: id, count: 0 };
            soundLabelHidden = true;
            updateSoundLabel();
        }
        if (unmutes.count >= MAX_UNMUTES_PER_VIDEO) {
            soundLabelHidden = false;
            updateSoundLabel();
            return;
        }
        unmutes.count++;
        setTimeout(function () {
            if (unmutes.id === id && !userMuted && stillMuted(video)) {
                soundLabelHidden = false;
                updateSoundLabel();
            }
        }, SOUND_CHECK_MS);
        var player = hookedPlayer || findPlayer();
        unmuting = true;
        try {
            if (player && typeof player.unMute === 'function') player.unMute();
            if (video.volume === 0) {
                if (player && typeof player.setVolume === 'function') player.setVolume(100);
                video.volume = 1;
            }
            video.muted = false;
        } catch (e) {
        } finally {
            unmuting = false;
        }
    }

    function onVolumeChange(video) {
        if (adActive || unmuting) return;
        var muted = video.muted || video.volume === 0;
        if (Date.now() - lastPointerAt < 1500 && isMuteControl(lastPointerTarget)) {
            setUserMuted(muted);   // the user's own choice on the page
            return;
        }
        if (muted && !video.paused) ensureSound(video);
    }

    var sponsor = { videoId: '', segments: [] };
    var lastStateJson = '';
    var lastPos = 0;

    // ---- exact position for the app's media notification ----------------------------------
    // reportState's `pos` moves in 10 s steps while playing, so the state is not re-sent every
    // tick. Android's notification needs the exact position at a known moment and the speed, and
    // moves its seek bar by itself from there; without them it counted from the last update and
    // showed a song at 3:28 as 0:50 (owner's phone, December 2026). This anchor is taken only when
    // playback jumps: playing, pause, seeked, ratechange, waiting, a new video or song
    // (loadedmetadata), ended, an ad starting or ending. Steady playback leaves it alone (no new
    // report). During an ad it stays where the video was, not moving. Media events still come
    // with the screen off, so it stays right in the background.
    // Each anchor names its video (id). After an in-page change (YouTube Music moving on, an
    // in-page open, the app's queue) the address and the player response name the new video
    // before the media element holds it, and the element's change sends no 'pause'; until the new
    // video's loadedmetadata the report then says "not known" (-1) instead of pairing the new
    // title and length with the old video's position.
    var posAnchor = { ms: -1, at: 0, rate: 0, id: '' };
    var ANCHOR_SLACK_MS = 50;
    // The video the hooked media element was loaded for: the one named at its last
    // loadedmetadata (or when it was hooked). Not reset on 'emptied': m.youtube's quality reload
    // empties the same video.
    var mediaVideoId = '';

    function anchorPositionAt(now) {
        if (posAnchor.ms < 0) return -1;
        return Math.round(posAnchor.ms + Math.max(0, now - posAnchor.at) * posAnchor.rate);
    }

    // The video id reportState names. YouTube Music's address often has none (its search, album,
    // artist or home page shows while the song plays in its player bar): then the song its player
    // holds (playerVideoId), also at the song's end. Under such a page `details` alone named
    // no song at a song's end, and after YouTube Music moved on without a connection (the next
    // song's data never comes) it went on naming the last song, at 0:00 with no length: the app
    // never saw the next song fail to start, and downloaded songs did not stand in (found
    // 2026-12-26; on the song's own page the address names the new song and it worked).
    function reportedVideoId(video) {
        var id = currentVideoId();
        if (id || !isMusicSite() || !details || !video) return id;
        return playerVideoId() || (video.ended ? '' : details.videoId);
    }

    // The video whose position the element holds: the one named now if it was loaded for it or
    // has its length (holdsVideo; the address may change after the new video loaded), else the
    // one it was loaded for.
    function anchorVideoId(video) {
        var id = reportedVideoId(video);
        if (id && (id === mediaVideoId || holdsVideo(video, id))) return id;
        return mediaVideoId;
    }

    // Returns true when the anchor changed. Not in the Shorts tab (no notification for Shorts; a
    // looping Short would be reported at every loop).
    function takeAnchor(video) {
        video = video || hookedVideo;
        if (!video || isShortsRole()) return false;
        var now = Date.now();
        var id = anchorVideoId(video);
        if (adActive || isAdShowing(hookedPlayer)) {
            // An ad before another video (a pre-roll after an in-page change): that video's
            // position is not known until it plays itself.
            if (posAnchor.id !== id) {
                posAnchor = { ms: -1, at: 0, rate: 0, id: id };
                return true;
            }
            // Frozen where the video was when the ad began (the media element holds the ad now).
            if (!posAnchor.rate) return false;
            posAnchor = { ms: anchorPositionAt(now), at: now, rate: 0, id: id };
            return true;
        }
        // Moving only while it really plays: not paused, ended, seeking or waiting for data.
        var moving = !video.paused && !video.ended && !video.seeking && video.readyState >= 3;
        var rate = moving ? (Number(video.playbackRate) || 1) : 0;
        var ms = Math.max(0, Math.round((video.currentTime || 0) * 1000));
        // Where the anchor already says it is (an event that changed nothing): kept, so the
        // state stays the same and nothing is sent.
        if (posAnchor.ms >= 0 && posAnchor.id === id && rate === posAnchor.rate &&
            Math.abs(anchorPositionAt(now) - ms) <= ANCHOR_SLACK_MS) return false;
        posAnchor = { ms: ms, at: now, rate: rate, id: id };
        return true;
    }

    // The anchor fields of a report naming `videoId`: "not known" (-1) while the anchor belongs
    // to another video. Once the element holds the named video (its length: the address changed
    // after it loaded), it is anchored anew.
    function anchorFor(video, videoId) {
        if (!posAnchor.id || !videoId || posAnchor.id === videoId) return posAnchor;
        if (video && holdsVideo(video, videoId)) {
            mediaVideoId = videoId;
            takeAnchor(video);
            if (posAnchor.id === videoId) return posAnchor;
        }
        return { ms: -1, at: 0, rate: 0 };
    }

    function hookAnchor(video) {
        // Registered before hookVideo's own listeners, so their reports already carry it. Those
        // that report nothing themselves report here.
        video.addEventListener('loadedmetadata', function () {
            if (video !== hookedVideo) return;
            mediaVideoId = reportedVideoId(video);
            takeAnchor(video);
        });
        ['playing', 'pause', 'ended'].forEach(function (type) {
            video.addEventListener(type, function () { if (video === hookedVideo) takeAnchor(video); });
        });
        ['seeked', 'ratechange', 'waiting'].forEach(function (type) {
            video.addEventListener(type, function () {
                if (video === hookedVideo && takeAnchor(video)) reportState();
            });
        });
    }
    internals.anchor = function () {
        return { ms: posAnchor.ms, at: posAnchor.at, rate: posAnchor.rate, id: posAnchor.id, media: mediaVideoId };
    };

    function currentVideoId() {
        try {
            var url = new URL(location.href);
            var v = url.searchParams.get('v');
            if (v) return v;
            var m = url.pathname.match(/^\/(?:shorts|embed|live)\/([A-Za-z0-9_-]{6,})/);
            return m ? m[1] : '';
        } catch (e) {
            return '';
        }
    }

    function findPlayer() {
        return document.getElementById('movie_player') || document.querySelector('.html5-video-player');
    }

    function findVideo() {
        var player = hookedPlayer || findPlayer();
        return (player && player.querySelector('video')) || document.querySelector('video');
    }

    function isAdShowing(player) {
        if (!player || !player.classList) return false;
        return player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting');
    }

    function setRate(video, rate) {
        if (!video || Math.abs(video.playbackRate - rate) < 0.01) return;
        settingRate = true;
        try { video.playbackRate = rate; } catch (e) {}
        settingRate = false;
    }

    // YouTube's press and hold on the video plays at 2x until the finger lifts: no speed choice,
    // so not adopted (the ratechange listener). When the app takes such a touch over (a swipe down
    // on the video, in or out of full screen) the page gets a touchcancel and YouTube stayed at 2x
    // for good, which the app then also kept as the speed for every video (found 2026-12-23).
    // A cancelled touch on the player puts the speed back.
    var holdTouch = false;
    window.addEventListener('touchstart', function (e) {
        var t = e.target;
        holdTouch = !!(t && t.closest && t.closest('#movie_player, #player-container-id'));
        // A seek soon after is the user's (a handover's guard ends: noteHandoverSeek).
        if (holdTouch && e.isTrusted) nativeHand.touchAt = Date.now();
    }, { capture: true, passive: true });
    window.addEventListener('touchend', function (e) {
        // The end of a drag along the seek bar counts too (the seek comes after it).
        if (holdTouch && e.isTrusted) nativeHand.touchAt = Date.now();
        holdTouch = false;
    }, { capture: true, passive: true });
    window.addEventListener('touchcancel', function () {
        if (!holdTouch) return;
        holdTouch = false;
        var video = findVideo();
        if (!video || adActive || Math.abs(video.playbackRate - config.speed) < 0.01) return;
        var player = hookedPlayer || findPlayer();
        try { if (player && typeof player.setPlaybackRate === 'function') player.setPlaybackRate(config.speed); } catch (e) {}
        setRate(video, config.speed);
    }, { capture: true, passive: true });

    function clickSkipButtons() {
        var buttons = document.querySelectorAll(
            '.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button, ' +
            '.ytp-ad-skip-button-slot button, .ytp-ad-overlay-close-button'
        );
        for (var i = 0; i < buttons.length; i++) {
            try { buttons[i].click(); } catch (e) {}
        }
    }

    function fastForwardAd() {
        var video = findVideo();
        var player = hookedPlayer || findPlayer();
        if (player && typeof player.skipAd === 'function') {
            try { player.skipAd(); } catch (e) {}
        }
        clickSkipButtons();
        if (!video) return;
        video.muted = true;
        setRate(video, 16);
        var d = video.duration;
        if (isFinite(d) && d > 0 && video.currentTime < d - 0.1) {
            try { video.currentTime = d; } catch (e) {}
        }
    }

    // The player's own ad class, whatever config.adBlock says (the notification's position).
    var adShownRaw = false;

    function onAdStateChanged() {
        var raw = isAdShowing(hookedPlayer);
        var showing = config.adBlock && raw;
        if (showing && !adActive) {
            adActive = true;
            diag.adSince = Date.now();
            hideSponsorChip();
            var video = findVideo();
            savedMuted = video ? video.muted : false;
            report('onAdBlocked', 'skip');
            // The notification's position stops where the video was (takeAnchor).
            if (takeAnchor()) reportState();
            fastForwardAd();
            // Media events can stall while an ad loads; keep nudging, but only while it lasts.
            if (!adTimer) adTimer = setInterval(fastForwardAd, 100);
        } else if (showing) {
            fastForwardAd();
        } else if (!showing && adActive) {
            adActive = false;
            if (adTimer) { clearInterval(adTimer); adTimer = null; }
            if (diag.adSince) { diag.adMs += Date.now() - diag.adSince; diag.adSince = 0; }
            var v = findVideo();
            if (v) {
                v.muted = savedMuted;
                setRate(v, config.speed);
                // Muted before the ad by YouTube's muted autoplay (not by the user): sound on.
                if (!v.paused) ensureSound(v);
            }
            // The notification's position follows the video again.
            if (takeAnchor()) reportState();
        }
        // With ad blocking off the ad plays and nothing above runs, and a media event during the
        // ad (a stall, the video's own 'playing' while the class is still there) froze the
        // position with nothing after the class went to move it on: the class changing
        // re-anchors too. With ad blocking on, the branches above already did (no second report).
        if (raw !== adShownRaw) {
            adShownRaw = raw;
            if (takeAnchor()) reportState();
        }
    }

    function applySpeed() {
        // The Shorts tab: YouTube's own speed (its menu has Playback speed), not the videos' one.
        if (adActive || isShortsRole()) return;
        setRate(findVideo(), config.speed);
    }

    // ---- video quality (config.quality) -----------------------------------------------------
    // The app's "Video quality" for the network in use (Wi-Fi or mobile data): config.quality is
    // YouTube's name for it ('auto': YouTube's own choice, the default, left alone; 'hd1080',
    // 'hd720', 'large' (480p), 'medium' (360p), 'tiny' (144p)). While only the sound plays (the
    // app hidden, not in PiP) the lowest the video has is asked for instead, to save data and
    // battery. The chosen quality applies only to videos on m.youtube.com's watch and live pages
    // (not Shorts); YouTube Music gets only the lowest while only the sound plays (December 2026,
    // the owner's "music data saver"; see musicQualityPage).
    // How YouTube's player takes it (measured on the live m.youtube.com, December 2026):
    //  - setPlaybackQualityRange('auto', q) changes what is fetched from then on: the part already
    //    loaded (up to ~40 s, on a phone up to 2 minutes) plays out first, with no gap and no
    //    'waiting'. Every change uses it, so a change never stalls playback (also in the background);
    //  - it is not a cap that YouTube adapts below: YouTube holds q (or one level less) until
    //    playback runs dry. Throttled to 400 kbps, a 720p choice waited 8-20 s for data where Auto
    //    went down to 144p without waiting, and (q, q) waited for good. So a cap is held only while
    //    the connection keeps up: when less than 8 s is loaded ahead (after 10 s had been), or
    //    playback waits for data, the choice goes back to YouTube ('auto', 'auto'; measured: no
    //    wait at 250, 400 and 1000 kbps), and comes back once YouTube fetches above the cap with
    //    20 s loaded ahead (lowering never stalls);
    //  - setPlaybackQualityRange(q, q) switches at once by loading the video again (emptied, then
    //    0.25-2.4 s without picture or sound). Used only to bring the picture back when the app is
    //    seen again after the lowest, while the video plays on screen (else up to ~40 s of 144p),
    //    and opened again to ('auto', q) once the reload plays, as a fixed level never lowers;
    //  - setPlaybackQuality(q) alone changes nothing; the same range again changes nothing;
    //  - a level the video lacks becomes the best one it has (hd1080 on a 240p video: 240p);
    //  - getPreferredQuality() is 'auto' again for each new video, but YouTube keeps the last
    //    choice in localStorage 'yt-player-quality' ({"quality":480}; 0 for auto) and starts every
    //    later video at it, in the page and after a reload (Shorts too). A page load therefore
    //    starts as that stored choice says: it is set at document start (primeQuality). A choice
    //    made in YouTube's own menu before the app first changed it is kept and put back with Auto.
    var QUALITY_HEIGHTS = { hd2160: 2160, hd1440: 1440, hd1080: 1080, hd720: 720, large: 480, medium: 360, small: 240, tiny: 144 };
    var QUALITY_STORE_KEY = 'yt-player-quality';   // YouTube's stored choice
    var QUALITY_OWNED_KEY = 'ss-quality';          // the level this script stored there last ('' none)
    var QUALITY_OWNED_LOW_KEY = 'ss-quality-low';  // '1': that level is the lowest (only the sound played)
    var QUALITY_PREV_KEY = 'ss-quality-prev';      // YouTube's stored choice before this script's first change
    var QUALITY_LOW_AFTER_MS = 10000;       // hidden this long first: not for a glance at the lock screen
    var QUALITY_LOW_AHEAD_S = 5;            // seconds loaded ahead that a playing video needs to switch
    var QUALITY_STALL_WATCH_S = 15;         // a wait this long (video time) after the lowest plays stops switches
    var QUALITY_PICTURE_AFTER_MS = 2000;    // the lowest asked this long ago may be what plays: reload
    var QUALITY_PICTURE_MIN_S = 8;          // ... and at least this much of it is left to play (else it plays out)
    var QUALITY_WIDEN_AFTER_MS = 4000;      // a reload that has not played by then is opened again anyway
    var QUALITY_RELEASE_PEAK_S = 10;        // a cap is held once this much was loaded ahead (not at the start)
    var QUALITY_RELEASE_AHEAD_S = 8;        // ... and left to YouTube when less than this is loaded ahead
    var QUALITY_RECAP_AHEAD_S = 20;         // capped again when YouTube fetches above it with this much ahead
    var QUALITY_RECAP_AFTER_MS = 30000;     // ... and at least this long after it was left to YouTube
    // asked: the level this page asked for ('' none); target: what was applied last ('low' or a
    // config.quality); before: YouTube's quality when the lowest was asked; hiddenSince: when only
    // the sound started playing (0: seen); watchFrom/watchTo: the video time in which a wait for
    // data counts against the switch to the lowest; blocked: no more switches to the lowest on
    // this page; pictureDue: the picture is brought back on the next play on screen while the
    // video time is before lowEndsAt; reloadAt: when that reload was asked (0: none);
    // released: the cap (releasedFor) was left to YouTube, the connection did not keep up;
    // autoTop: the range's top with Auto ('auto', or a choice from YouTube's menu); lastLow: the
    // last time only the sound played (level, ms, when it ended), for Diagnostics.
    var quality = { asked: '', target: '', low: false, lowAt: 0, lowSince: 0, before: '', hiddenSince: 0,
        watchFrom: 0, watchTo: 0, stalls: 0, blocked: false, videoId: '', lastSeekAt: 0,
        pictureDue: false, lowEndsAt: 0, reloadAt: 0, reloadEmptied: false,
        peakAhead: 0, released: false, releasedFor: '', releasedAt: 0, releases: 0, autoTop: 'auto', playerDue: false,
        lastLow: { level: '', ms: 0, at: 0 } };

    function qualityPage() {
        return (isPlayerRole() && isMobileYouTube &&
            (location.pathname === '/watch' || location.pathname.indexOf('/live/') === 0)) || musicQualityPage();
    }

    // YouTube Music, on any of its pages while its player holds a song (the song plays on under a
    // search, album or home page): only the lowest while only the sound plays, otherwise YouTube
    // Music's own choice (chosenQuality is 'auto' there). Checked over CDP (27 Dec 2026): its
    // #movie_player is the same html5 player (setPlaybackQualityRange, getAvailableQualityLevels
    // hd1080 ... tiny), and lowering the picture to 144p left the sound on Opus 251. The range
    // touches neither its queue nor its autoplay.
    function musicQualityPage() {
        return isPlayerRole() && isMusicSite() && !!playingVideoId();
    }

    // The id of the video the quality follows: on YouTube Music the song its player holds.
    function qualityVideoId() {
        return isMusicSite() ? playingVideoId() : currentVideoId();
    }

    // YouTube Music shows the video only on its open song screen (ytmusic-player-page#player-page
    // [player-page-open] holding ytmusic-player#player[video-mode][player-page-open]), with its
    // Up next / Lyrics panel down; otherwise the song's picture, a small bar or nothing shows, and
    // the picture is not brought back yet (a reload costs ~0.25 s of sound on Wi-Fi; it is brought
    // back once the screen shows, while enough of the lowest is left). Read on the emulator over
    // CDP (27 Dec 2026, Test_Phone_B): both elements carry player-page-open and video-mode on the
    // open song screen; the mobile site's Song/Video toggle is disabled (toggle-disabled) and
    // video-mode stays in either playback-mode, the video element showing (a song's cover is its
    // video); after 25 s with the screen off the reload ran 8 ms after the return (medium, medium).
    function musicPictureShown() {
        var page = document.querySelector('ytmusic-player-page');
        var pl = document.querySelector('ytmusic-player');
        return !!(page && pl && page.hasAttribute('player-page-open') && pl.hasAttribute('video-mode') &&
            pl.hasAttribute('player-page-open') && !musicPanelUp(page));
    }

    function soundOnly() {
        return config.appVisible === false && !config.pip;
    }

    function chosenQuality() {
        if (isMusicSite()) return 'auto';
        var q = String(config.quality || 'auto');
        return QUALITY_HEIGHTS[q] ? q : 'auto';
    }

    function ownedQuality() {
        try { return localStorage.getItem(QUALITY_OWNED_KEY) || ''; } catch (e) { return ''; }
    }

    function ownedLow() {
        try { return localStorage.getItem(QUALITY_OWNED_LOW_KEY) === '1'; } catch (e) { return false; }
    }

    // [low]: the level is the sound-only lowest, which must not outlive this page (see primeQuality).
    function setOwnedQuality(level, low) {
        try {
            if (level) localStorage.setItem(QUALITY_OWNED_KEY, level);
            else localStorage.removeItem(QUALITY_OWNED_KEY);
            if (level && low) localStorage.setItem(QUALITY_OWNED_LOW_KEY, '1');
            else localStorage.removeItem(QUALITY_OWNED_LOW_KEY);
        } catch (e) {}
    }

    // The level in a stored choice as YouTube writes it ('' none, or 0: auto).
    function storedLevel(raw) {
        try {
            var o = JSON.parse(raw);
            var d = typeof o.data === 'string' ? JSON.parse(o.data) : o.data;
            var h = Number(d && d.quality) || 0;
            for (var k in QUALITY_HEIGHTS) if (QUALITY_HEIGHTS[k] === h) return k;
        } catch (e) {}
        return '';
    }

    // Before this script first changes YouTube's stored choice (itself or through the player),
    // a choice made in YouTube's own menu is kept, to be put back with Auto (giveBackStored).
    function claimStored() {
        if (ownedQuality()) return;
        try {
            var raw = localStorage.getItem(QUALITY_STORE_KEY);
            if (raw && storedLevel(raw)) localStorage.setItem(QUALITY_PREV_KEY, raw);
            else localStorage.removeItem(QUALITY_PREV_KEY);
        } catch (e) {}
    }

    // The level of the choice claimStored kept ('' none).
    function prevLevel() {
        try { return storedLevel(localStorage.getItem(QUALITY_PREV_KEY) || ''); } catch (e) { return ''; }
    }

    // YouTube's stored choice as it was before this script's first change: the menu choice
    // claimStored kept, else none (YouTube chooses). Nothing changes when this script stored nothing.
    function giveBackStored() {
        try {
            var raw = localStorage.getItem(QUALITY_PREV_KEY);
            if (raw) localStorage.setItem(QUALITY_STORE_KEY, raw);
            else if (ownedQuality()) localStorage.removeItem(QUALITY_STORE_KEY);
            localStorage.removeItem(QUALITY_PREV_KEY);
        } catch (e) {}
        setOwnedQuality('', false);
    }

    // YouTube's stored choice back to the chosen quality (Auto: YouTube's own), for what loads next.
    function storeChosenQuality() {
        var level = chosenQuality();
        if (level === 'auto') {
            giveBackStored();
        } else {
            claimStored();
            storeQuality(level);
            setOwnedQuality(level, false);
        }
        quality.asked = level === 'auto' ? '' : level;
        quality.target = level;
    }

    // YouTube's stored choice, written as its player writes it.
    function storeQuality(level) {
        try {
            var now = Date.now();
            var h = QUALITY_HEIGHTS[level];
            localStorage.setItem(QUALITY_STORE_KEY, JSON.stringify({
                data: JSON.stringify({ quality: h, previousQuality: h }),
                expiration: now + 360 * 86400000,
                creation: now
            }));
        } catch (e) {}
    }

    // A page load (the app's, a link, autoplay while hidden): YouTube's player reads its stored
    // choice when it starts, so the first video starts in the chosen quality (the lowest while
    // only the sound plays) instead of switching after its first seconds. Auto gives back a
    // choice this script stored. The Shorts tab (which shares the stored choice) gives back any
    // choice this script stored, so Shorts play in YouTube's own choice, not in the quality of
    // the network the player page last saw nor at 144p; the browse page (which plays nothing)
    // only gives back a sound-only lowest left behind (the app closed while only the sound played).
    (function primeQuality() {
        // YouTube Music (its song page loaded while hidden: autoplay's fallback) only in the player page.
        if (!(isMobileYouTube || (isMusicSite() && isPlayerRole())) || window.top !== window) return;
        if (isShortsRole()) {
            if (ownedQuality()) giveBackStored();
            return;
        }
        if (!isPlayerRole()) {
            if (ownedLow()) giveBackStored();
            return;
        }
        if (soundOnly()) {
            claimStored();
            storeQuality('tiny');
            setOwnedQuality('tiny', true);
            quality.low = true;
            quality.lowAt = 1;          // what plays is the lowest from the start
            quality.lowSince = Date.now();
            quality.hiddenSince = 1;
            quality.asked = 'tiny';
            quality.target = 'low';
            return;
        }
        if (chosenQuality() !== 'auto' || ownedQuality()) storeChosenQuality();
    })();

    // Captions only when the viewer turns them on (found 2026-12-26). m.youtube's player starts a
    // video muted when its page was opened without a tap (the app's own loads, see "Muted
    // autoplay"). For a muted start of a video whose captions are "off, recommended"
    // (captionsInitialState CAPTIONS_INITIAL_STATE_OFF_RECOMMENDED, most videos with captions) it
    // turns captions on, so a muted viewer can follow, and saves "captions on" in localStorage
    // (yt-player-caption-persistence) when nothing was saved yet. The page then unmutes, the
    // captions stay, and every later video starts with them. A saved "off" keeps muted starts
    // without captions (checked in Chromium with YouTube's live page), so "off" is saved where
    // nothing is; YouTube's CC button still saves the viewer's own choice over it. Once
    // (CAPTIONS_RESET_KEY), an "on" saved before this fix becomes "off" as well: it was the
    // muted start's (or the old Ask caption fetch's) almost every time.
    var CAPTIONS_STORE_KEY = 'yt-player-caption-persistence';
    var CAPTIONS_RESET_KEY = 'ss-captions-reset';
    (function captionsOffUnlessChosen() {
        if (!isMobileYouTube || window.top !== window) return;
        try {
            var raw = localStorage.getItem(CAPTIONS_STORE_KEY);
            var firstTime = localStorage.getItem(CAPTIONS_RESET_KEY) !== '1';
            var on = false;
            try { on = raw != null && String(JSON.parse(raw).data) === 'true'; } catch (e) {}
            if (raw == null || (firstTime && on)) {
                var now = Date.now();
                // YouTube's own shape for this key (it keeps it for about 99 years).
                localStorage.setItem(CAPTIONS_STORE_KEY, JSON.stringify({ data: 'false', expiration: now + 3122064000000, creation: now }));
            }
            if (firstTime) localStorage.setItem(CAPTIONS_RESET_KEY, '1');
        } catch (e) {}
    })();

    function qualityPlayer() {
        var p = hookedPlayer || findPlayer();
        return p && typeof p.setPlaybackQualityRange === 'function' ? p : null;
    }

    function qualityNow(player) {
        try { return String((player && player.getPlaybackQuality && player.getPlaybackQuality()) || ''); } catch (e) { return ''; }
    }

    function lowestQuality(player) {
        var best = '';
        try {
            var levels = player.getAvailableQualityLevels() || [];
            for (var i = 0; i < levels.length; i++) {
                var h = QUALITY_HEIGHTS[levels[i]];
                if (h && (!best || h < QUALITY_HEIGHTS[best])) best = levels[i];
            }
        } catch (e) {}
        return best || 'tiny';
    }

    // Seconds of the video loaded ahead of what plays.
    function loadedAhead(v) {
        try {
            for (var i = 0; i < v.buffered.length; i++) {
                if (v.buffered.start(i) <= v.currentTime + 0.5 && v.buffered.end(i) > v.currentTime) {
                    return v.buffered.end(i) - v.currentTime;
                }
            }
        } catch (e) {}
        return 0;
    }

    // A playing video switches to the lowest only when that cannot stall it: it plays (no ad, not
    // waiting) with several seconds loaded ahead, which play out while the lighter part comes.
    function safeForLowest(v) {
        return !!(v && !v.paused && !v.ended && !adActive && !stallSince && v.readyState >= 3 &&
            loadedAhead(v) >= QUALITY_LOW_AHEAD_S);
    }

    // 'low' (the lowest: only the sound plays) or the chosen level / 'auto'. [fresh]: a video was
    // just loaded (nothing of it to keep). Once on the lowest it stays there while hidden; a wait
    // for data soon after a switch stops further switches of a playing video on this page (for
    // that song on YouTube Music: quality.blocked). A new video loaded while hidden still starts at
    // the lowest: nothing is switched there, and on a slow connection the lowest is the safest.
    function qualityTarget(fresh) {
        if (soundOnly()) {
            var hiddenLong = quality.hiddenSince > 0 && Date.now() - quality.hiddenSince >= QUALITY_LOW_AFTER_MS;
            if (quality.low || fresh || (hiddenLong && !quality.blocked)) return 'low';
        }
        return chosenQuality();
    }

    // The cap held on this video ('' none: Auto, the lowest, or left to YouTube).
    function heldCap() {
        return !quality.low && QUALITY_HEIGHTS[quality.target] && !quality.released ? quality.target : '';
    }

    // The top of the range for the chosen [target] once the picture is back: the cap, YouTube's
    // own choice where the connection did not keep up with it, Auto's top (autoTop).
    function rangeTop(target) {
        if (target === 'auto') return quality.autoTop || 'auto';
        return quality.released ? 'auto' : target;
    }

    // Only the sound no longer plays: noted for Diagnostics.
    function endLow(now) {
        if (quality.low && quality.lowSince) quality.lastLow = { level: quality.asked, ms: now - quality.lowSince, at: now };
        quality.low = false;
        quality.lowSince = 0;
    }

    // Applies the quality when it should change: a new video ([fresh]), the config (network,
    // setting, the app hidden or seen), the heartbeat (the lowest after QUALITY_LOW_AFTER_MS).
    function applyQuality(fresh) {
        var now = Date.now();
        if (!qualityPage()) {
            // Left the video for another page (a Short) on the lowest, and seen again: YouTube's
            // stored choice must not keep the lowest for what plays next.
            if (quality.low && !soundOnly() && isPlayerRole() && (isMobileYouTube || isMusicSite())) {
                endLow(now);
                storeChosenQuality();
            }
            return;
        }
        var player = qualityPlayer();
        if (!player) {
            // Seen again before YouTube's player is there (a page autoplay loaded while hidden):
            // the player that starts later reads the chosen quality, not the lowest.
            if (quality.low && !soundOnly()) {
                endLow(now);
                storeChosenQuality();
            }
            return;
        }
        var target = qualityTarget(fresh);
        if (!fresh && target === quality.target) return;
        var v = hookedVideo || findVideo();
        if (target === 'low') {
            if (!fresh && !safeForLowest(v)) return;     // tried again at the next heartbeat
            if (!quality.low) {
                quality.before = qualityNow(player);
                quality.lowSince = now;
            }
            var lowest = lowestQuality(player);
            claimStored();
            try { player.setPlaybackQualityRange('auto', lowest); } catch (e) { return; }
            if (!fresh && !quality.low) {
                // What was loaded plays out first: a wait for data counts against the switch until
                // the lowest has played for QUALITY_STALL_WATCH_S (video time, so pauses do not count).
                quality.watchFrom = v.currentTime;
                quality.watchTo = v.currentTime + loadedAhead(v) + QUALITY_STALL_WATCH_S;
            }
            // A new video is the lowest from its start; a playing one once what it had loaded played.
            if (fresh || !quality.low) quality.lowAt = fresh ? 1 : now;
            quality.low = true;
            quality.pictureDue = false;
            quality.reloadAt = 0;
            quality.asked = lowest;
            quality.target = 'low';
            setOwnedQuality(lowest, true);
            return;
        }
        var wasLow = quality.low;
        endLow(now);
        // Another choice (network or setting): held again until the connection does not keep up.
        if (quality.released && quality.releasedFor !== target) quality.released = false;
        quality.target = target;
        try {
            if (target === 'auto') {
                // YouTube's own choice: untouched, unless this page had changed it.
                if (!wasLow && !quality.asked && !ownedQuality()) return;
                quality.autoTop = prevLevel() || 'auto';
                player.setPlaybackQualityRange('auto', quality.autoTop);
                quality.asked = '';
                giveBackStored();
            } else {
                claimStored();
                player.setPlaybackQualityRange('auto', rangeTop(target));
                quality.asked = target;
                setOwnedQuality(target, false);
            }
        } catch (e) { return; }
        if (wasLow && !fresh) {
            // Seen again: what plays may be the lowest (asked QUALITY_PICTURE_AFTER_MS ago or
            // more), up to what is loaded now; the picture is brought back while that lasts.
            quality.pictureDue = now - quality.lowAt >= QUALITY_PICTURE_AFTER_MS && !!v;
            quality.lowEndsAt = quality.pictureDue ? v.currentTime + loadedAhead(v) : 0;
            bringPictureBack(v);
        }
    }

    // The level the picture comes back in: the cap, or YouTube's quality before the lowest when
    // that was lower (a slower connection, a video without the cap); Auto: Auto's top (a choice
    // from YouTube's menu), else YouTube's quality before the lowest, else what it names now
    // ('' while that is still the lowest: no reload).
    function pictureLevel(player) {
        var before = QUALITY_HEIGHTS[quality.before] ? quality.before : '';
        var level;
        if (quality.target === 'auto') {
            level = QUALITY_HEIGHTS[quality.autoTop] ? quality.autoTop : (before || qualityNow(player));
        } else {
            level = before && QUALITY_HEIGHTS[before] < QUALITY_HEIGHTS[quality.target] ? before : quality.target;
        }
        return QUALITY_HEIGHTS[level] && level !== quality.lastLow.level ? level : '';
    }

    // Seen again after the lowest: YouTube plays what it loaded first (up to ~40 s of the
    // lowest), so the video is loaded again in the chosen quality (setPlaybackQualityRange(q, q):
    // 0.25-2.4 s without picture or sound while it plays, 3-4.5 s from a press of play), but only
    // while it plays on screen: not paused (then on its next 'playing': a reload while paused
    // keeps it paused but shows 0:00 until it plays, which the app's position would take), not
    // during an ad, not covered by the app's screens nor in PiP, and not once less than
    // QUALITY_PICTURE_MIN_S of the lowest is left. The range is opened again once the reload
    // plays (widenAfterReload).
    function bringPictureBack(v) {
        if (!quality.pictureDue || quality.low || !v) return;
        if (quality.lowEndsAt - v.currentTime < QUALITY_PICTURE_MIN_S) { quality.pictureDue = false; return; }
        if (config.appVisible === false || config.pip || config.pageShown === false || adActive ||
            v.paused || v.ended || !qualityPage() || (isMusicSite() && !musicPictureShown())) return;
        var player = qualityPlayer();
        if (!player) return;
        quality.pictureDue = false;
        var level = pictureLevel(player);
        if (!level) return;
        // YouTube stores the fixed level for later videos: marked as this script's, so it is
        // replaced (widenAfterReload, the next video, the next page load) and never left behind.
        claimStored();
        try { player.setPlaybackQualityRange(level, level); } catch (e) { return; }
        setOwnedQuality(level, false);
        quality.reloadAt = Date.now();
        quality.reloadEmptied = false;
        quality.peakAhead = 0;
    }

    // The reload played (or did not within QUALITY_WIDEN_AFTER_MS): the range opened again, so
    // YouTube may lower the quality when the connection slows (a fixed level waits instead).
    function widenAfterReload() {
        if (!quality.reloadAt) return;
        quality.reloadAt = 0;
        var player = qualityPlayer();
        if (!player || quality.low || !qualityPage()) return;
        try { player.setPlaybackQualityRange('auto', rangeTop(quality.target)); } catch (e) { return; }
        if (quality.target === 'auto') giveBackStored();
        else setOwnedQuality(quality.target, false);
    }

    // The connection did not keep up with the cap: YouTube chooses (it lowers the quality where
    // the cap would wait for data), until watchQuality caps it again.
    function releaseCap(cap) {
        var player = qualityPlayer();
        if (!player) return;
        try { player.setPlaybackQualityRange('auto', 'auto'); } catch (e) { return; }
        quality.released = true;
        quality.releasedFor = cap;
        quality.releasedAt = Date.now();
        quality.releases++;
    }

    // The heartbeat (no timer of its own): the reload's range opened again if its 'playing' did not
    // come, the picture brought back once the video plays on screen, and the cap held only while
    // the connection keeps up (less than QUALITY_RELEASE_AHEAD_S loaded ahead after
    // QUALITY_RELEASE_PEAK_S had been: left to YouTube) and capped again once YouTube fetches
    // above it with QUALITY_RECAP_AHEAD_S ahead.
    function watchQuality() {
        if (!qualityPage()) return;
        var v = hookedVideo || findVideo();
        if (!v) return;
        var now = Date.now();
        if (quality.reloadAt && now - quality.reloadAt >= QUALITY_WIDEN_AFTER_MS) widenAfterReload();
        bringPictureBack(v);
        if (v.paused || v.ended || v.seeking || adActive || quality.reloadAt || quality.low) return;
        var ahead = loadedAhead(v);
        if (ahead > quality.peakAhead) quality.peakAhead = ahead;
        var cap = QUALITY_HEIGHTS[quality.target] ? quality.target : '';
        if (!cap) return;
        if (!quality.released) {
            if (quality.peakAhead >= QUALITY_RELEASE_PEAK_S && ahead < QUALITY_RELEASE_AHEAD_S &&
                now - quality.lastSeekAt > 1500) releaseCap(cap);
            return;
        }
        if (now - quality.releasedAt < QUALITY_RECAP_AFTER_MS || ahead < QUALITY_RECAP_AHEAD_S) return;
        var player = qualityPlayer();
        if (!player || (QUALITY_HEIGHTS[qualityNow(player)] || 0) <= QUALITY_HEIGHTS[cap]) return;
        try { player.setPlaybackQualityRange('auto', cap); } catch (e) { return; }
        quality.released = false;
    }

    // A video was loaded: the new one starts in YouTube's stored choice, and this makes it the
    // chosen one (also after a choice in YouTube's menu on the last video). Not before YouTube's
    // player has its API (quality.playerDue: the heartbeat tries again).
    function noteQualityVideo() {
        var id = qualityVideoId();
        if (!id || id === quality.videoId || !qualityPage()) return;
        quality.playerDue = !qualityPlayer();
        if (quality.playerDue) return;
        // A wait after a switch stops switches for the page (quality.blocked). YouTube Music's page
        // lives for hours (songs and pages open inside it), so there it lasts one song: the next
        // song may be switched again, and another wait stops it again.
        if (quality.videoId && isMusicSite()) { quality.blocked = false; quality.watchTo = 0; }
        quality.videoId = id;
        quality.peakAhead = 0;
        quality.pictureDue = false;
        quality.reloadAt = 0;
        applyQuality(true);
    }

    // The app was hidden or seen again (setConfig), before applyQuality.
    function noteSoundOnly(was) {
        var now = soundOnly();
        if (now && !was) quality.hiddenSince = Date.now();
        else if (!now) quality.hiddenSince = 0;
    }

    // The video's events for the quality: a seek empties what is loaded ahead (its wait is not the
    // connection's); the reload back to the picture emptied the video, then played.
    function noteQualitySeek() {
        quality.lastSeekAt = Date.now();
        quality.peakAhead = 0;
    }

    function noteQualityEmptied() {
        if (quality.reloadAt) quality.reloadEmptied = true;
    }

    function noteQualityPlaying(v) {
        if (quality.reloadAt) {
            if (quality.reloadEmptied) widenAfterReload();
            return;
        }
        bringPictureBack(v);
    }

    // Playback waited for data (not after a seek). On the lowest, soon after the switch: no more
    // switches on this page (keeping the current quality is safer than another switch; shown in
    // Diagnostics). With a cap: the connection did not keep up, YouTube chooses.
    function noteQualityWait(v) {
        if (v.paused || v.ended || adActive || v.seeking || Date.now() - quality.lastSeekAt < 1500) return;
        if (quality.low) {
            if (!quality.watchTo) return;
            var t = v.currentTime;
            if (t > quality.watchTo) { quality.watchTo = 0; return; }
            if (t < quality.watchFrom) return;
            quality.watchTo = 0;
            quality.stalls++;
            quality.blocked = true;
            return;
        }
        var cap = heldCap();
        if (cap && !quality.reloadAt && quality.peakAhead >= QUALITY_RELEASE_PEAK_S) releaseCap(cap);
    }

    internals.quality = function () { return JSON.parse(JSON.stringify(quality)); };
    internals.setQualityTimes = function (lowAfter, pictureAfter, limits) {
        QUALITY_LOW_AFTER_MS = lowAfter;
        QUALITY_PICTURE_AFTER_MS = pictureAfter;
        limits = limits || {};
        if (limits.widenAfter != null) QUALITY_WIDEN_AFTER_MS = limits.widenAfter;
        if (limits.pictureMin != null) QUALITY_PICTURE_MIN_S = limits.pictureMin;
        if (limits.releasePeak != null) QUALITY_RELEASE_PEAK_S = limits.releasePeak;
        if (limits.releaseAhead != null) QUALITY_RELEASE_AHEAD_S = limits.releaseAhead;
        if (limits.recapAhead != null) QUALITY_RECAP_AHEAD_S = limits.recapAhead;
        if (limits.recapAfter != null) QUALITY_RECAP_AFTER_MS = limits.recapAfter;
    };
    internals.watchQuality = function () { watchQuality(); };

    // ---- YouTube Music's audio format (Diagnostics) ---------------------------------------------
    // Which sound YouTube Music's player plays, for Settings -> Diagnostics ("Music audio: Opus 251,
    // ~138 kbps"): the player's own audio itag (getVideoStats().afmt) and that format's codec and
    // average bitrate from the player response. Checked over CDP on the emulator on Wi-Fi (27 Dec
    // 2026): Opus 251 (~138 kbps on that song), also with the picture lowered to 144p, so the app
    // does not change YouTube Music's audio formats. Read at most every 10 s (and while not yet
    // known), not on every state report. A read that fails for the same song (no afmt while the
    // player reloads, its docid a moment behind) keeps the last value read for it: only another
    // song clears it (the state report would flip to '' and back, an extra report each time).
    var MUSIC_AUDIO_EVERY_MS = 10000;
    var musicAudio = { id: '', at: 0, value: '' };

    function musicAudioFormat() {
        if (!isMusicSite() || !isPlayerRole()) return '';
        var id = playingVideoId();
        if (!id) return '';
        var now = Date.now();
        if (id === musicAudio.id && musicAudio.value && now - musicAudio.at < MUSIC_AUDIO_EVERY_MS) return musicAudio.value;
        if (id !== musicAudio.id) {
            musicAudio.id = id;
            musicAudio.value = '';
        }
        musicAudio.at = now;
        var p = hookedPlayer || findPlayer();
        try {
            var stats = p && typeof p.getVideoStats === 'function' ? p.getVideoStats() : null;
            if (stats && stats.docid && String(stats.docid) !== id) return musicAudio.value;
            var itag = stats && stats.afmt ? String(stats.afmt) : '';
            if (!itag) return musicAudio.value;
            var codec = '', kbps = 0;
            var pr = typeof p.getPlayerResponse === 'function' ? p.getPlayerResponse() : null;
            var formats = (pr && pr.streamingData && pr.streamingData.adaptiveFormats) || [];
            for (var i = 0; i < formats.length; i++) {
                var f = formats[i];
                if (String(f.itag) !== itag) continue;
                var m = /codecs="?([^".]+)/.exec(String(f.mimeType || ''));
                codec = m ? m[1] : String(f.mimeType || '').split(';')[0];
                kbps = Math.round((Number(f.averageBitrate) || Number(f.bitrate) || 0) / 1000);
                break;
            }
            musicAudio.value = itag + '|' + codec + '|' + kbps;
        } catch (e) {}
        return musicAudio.value;
    }
    internals.musicAudio = function () { musicAudio.at = 0; return musicAudioFormat(); };

    // ---- SponsorBlock ------------------------------------------------------------------------
    // The app looks up the video's parts on SponsorBlock (hashed: it is told only a 4-character
    // prefix of the id's SHA-256) and hands them over (setSponsorSegments) as [{s, e, c, a, id}]:
    // start and end in seconds, SponsorBlock's category, its action type ('skip', 'mute', 'poi' a
    // highlight, 'full' a label on the whole video, not used here) and an id. What each category
    // does is config.sponsorModes, read live: 'skip' (automatically, then an Undo chip on the video
    // for 5 s; a 'mute' part is muted instead), 'button' (a "Skip <name>" chip while it plays),
    // 'mark' (the highlight: a seek-bar mark only) or 'off'. Parts of the categories in use are
    // marked on the seek bar in SponsorBlock's colours (m.youtube's and YouTube Music's bars).
    // The chips show only while the page is seen full size (config.pageFull: not the floating card
    // or under the mini-player), its player is on screen at a usable size (not YouTube Music's
    // 48 px thumbnail while its player page is minimized inside the site), not in PiP and not
    // during an ad; an automatic skip the page could not offer Undo for is reported with
    // chip: false, and the app's banner offers it. Undone parts are not skipped again until
    // another video's parts arrive. Skips also happen while the app is hidden (background play
    // keeps timeupdate going); Button parts are then left alone.
    // Both sites seek through the <video> element: measured on the live sites (December 2026),
    // YouTube Music's player follows such a seek (state, slider, buffering) exactly as it follows
    // its own seekTo().
    var SPONSOR_NAMES = {
        sponsor: 'sponsor', selfpromo: 'self-promo', interaction: 'reminder', intro: 'intro', outro: 'end cards',
        preview: 'preview', music_offtopic: 'non-music part', filler: 'tangent', poi_highlight: 'highlight'
    };
    // SponsorBlock's own colours for its categories.
    var SPONSOR_COLORS = {
        sponsor: '#00d400', selfpromo: '#ffff00', interaction: '#cc00ff', intro: '#00ffff', outro: '#0202ed',
        preview: '#008fd6', music_offtopic: '#ff9900', filler: '#7300ff', poi_highlight: '#ff1684'
    };
    // The app's defaults (engine/SponsorCategories.kt), for a config without sponsorModes.
    var SPONSOR_DEFAULT_MODES = {
        sponsor: 'skip', selfpromo: 'skip', interaction: 'skip', intro: 'button', outro: 'button',
        preview: 'button', music_offtopic: 'skip', filler: 'off', poi_highlight: 'mark'
    };
    var SPONSOR_UNDO_MS = 5000;
    // Seek bars (live sites, December 2026): inside m.youtube's #player-container-id, the line of
    // yt-progress-bar, or for a video with chapters the chaptered line that replaces it (one
    // piece per chapter, no plain line); YouTube Music's sliders (player page and bar).
    var SPONSOR_BARS = 'yt-progress-bar .ytProgressBarLineProgressBarLine, yt-progress-bar yt-chaptered-progress-bar-line';
    var SPONSOR_MUSIC_BARS = 'ytmusic-player-controls #progress-bar #progressContainer, ytmusic-player-bar #progress-bar #progressContainer';
    // Marks in place are trusted for this long before the bars are searched again (a bar YouTube
    // adds next to the marked one); a marked bar that left the page is noticed at once.
    var SPONSOR_MARKS_RECHECK_MS = 10000;
    // The smallest player the chip goes on (YouTube Music's minimized player is a 48 px thumbnail).
    var SPONSOR_CHIP_MIN_W = 200, SPONSOR_CHIP_MIN_H = 100;
    var SVG_NS = 'http://www.w3.org/2000/svg';
    // Material icons (skip_next, undo).
    var SKIP_ICON = 'M6 18l8.5-6L6 6v12zM16 6v12h2V6h-2z';
    var SPONSOR_CSS = [
        '#ss-sb-chip { position: absolute; right: 12px; bottom: calc(var(--ss-sb-b, 0px) + 12px); z-index: 1000;',
        '  display: none; align-items: center; gap: 8px; box-sizing: border-box; min-height: 32px; max-width: 80%;',
        '  padding: 6px 14px; border-radius: 16px; background: rgba(15, 15, 15, 0.8); color: #fff;',
        '  font: 500 14px/20px Roboto, Arial, sans-serif; letter-spacing: 0.2px; white-space: nowrap;',
        '  box-shadow: 0 1px 4px rgba(0, 0, 0, 0.3); cursor: pointer; pointer-events: auto;',
        '  -webkit-user-select: none; user-select: none; touch-action: manipulation; }',
        '#ss-sb-chip.ss-on { display: inline-flex; }',
        '#ss-sb-chip:active { background: rgba(70, 70, 70, 0.9); }',
        '#ss-sb-chip .ss-sb-text { overflow: hidden; text-overflow: ellipsis; }',
        '#ss-sb-chip .ss-sb-action { font-weight: 700; color: #fff; }',
        '#ss-sb-chip .ss-sb-action:empty { display: none; }',
        '#ss-sb-chip svg { width: 20px; height: 20px; fill: currentColor; flex: none; margin-right: -4px; }',
        '#ss-sb-chip.ss-sb-undo svg { display: none; }',
        // m.youtube's controls showing: above the middle row, clear of the full-screen button.
        '#player-container-id:has(#player-control-overlay.fadein) > #ss-sb-chip { bottom: auto; top: calc(var(--ss-sb-t, 0px) + 52px); }',
        '.ss-sb-marks { position: absolute; left: 0; top: 0; width: 100%; height: 100%; pointer-events: none; z-index: 1; }',
        '.ss-sb-mark { position: absolute; top: 0; height: 100%; min-width: 2px; opacity: 0.9; }',
        '.ss-sb-mark.ss-sb-poi { width: 3px; min-width: 3px; margin-left: -1px; opacity: 1; }'
    ].join('\n');
    var sponsorUndone = { videoId: '', ids: {} };
    var sponsorMute = null;
    var sponsorChip = { el: null, kind: '', id: '', timer: 0 };
    var sponsorMarksKey = '';
    // The marks drawn for sponsorMarksKey (one box per bar) and when the bars were last searched.
    var sponsorMarkBoxes = [];
    var sponsorMarksSearchedAt = 0;

    function normalizeSponsorSegments(list) {
        var out = [];
        if (!Array.isArray(list)) return out;
        for (var i = 0; i < list.length; i++) {
            var x = list[i];
            // The old shape: [start, end] of a sponsor.
            if (Array.isArray(x)) x = { s: x[0], e: x[1], c: 'sponsor', a: 'skip' };
            if (!x || typeof x !== 'object') continue;
            var s = Number(x.s), e = Number(x.e);
            if (!isFinite(s)) continue;
            out.push({ s: s, e: isFinite(e) ? e : s, c: String(x.c || 'sponsor'), a: String(x.a || 'skip'), id: String(x.id || ('seg' + i)) });
        }
        return out;
    }

    function sponsorMode(category) {
        var modes = config.sponsorModes;
        var m = modes && typeof modes === 'object' ? modes[category] : undefined;
        return typeof m === 'string' ? m : (SPONSOR_DEFAULT_MODES[category] || 'off');
    }

    // The parts of the video playing, or null (none, another video's, or SponsorBlock off).
    function sponsorSegmentsNow() {
        if (!config.sponsorSkip || !isPlayerRole() || !sponsor.segments.length) return null;
        var id = playingVideoId();
        if (!id || sponsor.videoId !== id) return null;
        if (sponsorUndone.videoId !== id) sponsorUndone = { videoId: id, ids: {} };
        return sponsor.segments;
    }

    function sponsorSegmentById(id) {
        for (var i = 0; i < sponsor.segments.length; i++) {
            if (sponsor.segments[i].id === id) return sponsor.segments[i];
        }
        return null;
    }

    // A part's end, within the video (SponsorBlock's times can run past a re-uploaded video's end).
    function sponsorEnd(video, seg) {
        var d = video.duration;
        return isFinite(d) && d > 0 ? Math.min(seg.e, d) : seg.e;
    }

    // The <video> holds the video the parts are for, as far as its length tells (unknown: yes).
    function sponsorVideoLoaded(video) {
        var d = detailsFor(sponsor.videoId);
        if (!d || !d.lengthSeconds || !isFinite(video.duration) || video.duration <= 0) return true;
        return Math.abs(video.duration - d.lengthSeconds) <= 2;
    }

    // The conditions that need no layout; showSponsorChip also checks the player's size.
    function chipsAllowed() {
        return pageSeen() && config.pageFull !== false && !config.pip && !adActive && isPlayerRole();
    }

    // The chip's host is on screen at a usable size (r: its getBoundingClientRect()).
    function usableChipRect(r) {
        var vw = window.innerWidth || 0, vh = window.innerHeight || 0;
        return r.width >= SPONSOR_CHIP_MIN_W && r.height >= SPONSOR_CHIP_MIN_H && r.bottom > 0 && r.right > 0 &&
            (!vw || r.left < vw) && (!vh || r.top < vh);
    }

    function checkSponsorSegments(video) {
        if (!video || adActive || Date.now() < sponsorQuietUntil) return;
        var segs = sponsorSegmentsNow();
        // m.youtube changes the address before the player holds the new video: the old one's
        // time must not be taken for the new one's.
        if (segs && !sponsorVideoLoaded(video)) segs = null;
        // Nothing to do on every timeupdate of a video without parts.
        if (!segs && !sponsorMute && !sponsorChip.kind) return;
        var t = video.currentTime;
        var inButton = null, inMute = null;
        if (segs) {
            for (var i = 0; i < segs.length; i++) {
                var seg = segs[i];
                if (seg.a !== 'skip' && seg.a !== 'mute') continue;
                // A skip stops half a second before the end (no seek for a moment's worth); a mute lasts to it.
                var end = sponsorEnd(video, seg);
                if (!(t >= seg.s && t < (seg.a === 'mute' ? end : end - 0.5))) continue;
                var mode = sponsorMode(seg.c);
                if (mode === 'skip' && !sponsorUndone.ids[seg.id]) {
                    if (seg.a === 'skip') {
                        skipSponsorSegment(video, seg, 'auto');
                        return;
                    }
                    if (!inMute) inMute = seg;
                } else if (mode === 'button' && !inButton) {
                    inButton = seg;
                }
            }
        }
        updateSponsorMute(video, inMute);
        updateSponsorButton(video, inButton);
    }

    function reportSponsor(kind, seg, chip) {
        report('onSponsorSkipped', JSON.stringify({
            kind: kind, v: sponsor.videoId, c: seg.c, id: seg.id, len: Math.max(0, Math.round(seg.e - seg.s)), chip: !!chip
        }));
    }

    function skipSponsorSegment(video, seg, kind) {
        var to = sponsorEnd(video, seg);
        var d = video.duration;
        // A part that runs to the end: just before it, so the video ends as it would (autoplay).
        if (isFinite(d) && d > 0 && to > d - 0.25) to = Math.max(seg.s, d - 0.25);
        try { video.currentTime = to; } catch (e) { return; }
        noteSponsorStartSkip(seg, to);
        // Reported as shown only if it really is: otherwise the app's banner offers Undo.
        var chip = kind === 'auto' && showSponsorChip('undo', seg);
        if (!chip && sponsorChip.id === seg.id) hideSponsorChip();
        reportSponsor(kind, seg, chip);
    }

    // Previous after a skipped start (found 2026-12-26). Previous restarts a song past its first
    // 5 s, in the app (previous()) and in YouTube Music's own button (its player checks the
    // time the same way). A part SponsorBlock skips from the start (an intro or a non-music
    // part from 0:00) puts a song past 5 s at once: Previous restarted it, the skip landed past
    // 5 s again, and Previous never reached the song before. So where such a skip landed counts
    // as the start: [at] for the video [id]. A part skipped right where the last one landed (parts
    // in a row from the start) moves it on; an undone part clears it (undoSponsor).
    var SPONSOR_START_SLACK_SEC = 1;
    // Skips wait until then (a Previous putting the time back to 0 for a song loaded in place).
    var sponsorQuietUntil = 0;
    var sponsorStartSkip = { id: '', at: 0 };

    function noteSponsorStartSkip(seg, to) {
        var id = sponsor.videoId;
        if (!id) return;
        var edge = sponsorStartSkip.id === id ? sponsorStartSkip.at : 0;
        if (seg.s <= edge + SPONSOR_START_SLACK_SEC && to > edge) sponsorStartSkip = { id: id, at: to };
    }

    // How far into the video playback is, counted from where a skipped start landed (seconds).
    function secondsFromStart(video) {
        var t = Number(video.currentTime) || 0;
        var skip = sponsorStartSkip;
        if (!skip.id || !sponsorSegmentsNow() || skip.id !== playingVideoId()) return t;
        // Before it (the start being heard, or a seek back into it): the time as it is.
        return t >= skip.at - 0.5 ? Math.max(0, t - skip.at) : t;
    }

    // Previous will go to the song before (within its first seconds after a skipped start), but
    // the skip put the time past what the page's own previous allows.
    function previousNeedsRewind(video) {
        if (!video) return false;
        var t = Number(video.currentTime) || 0;
        return t > PREVIOUS_RESTART_SEC && secondsFromStart(video) <= PREVIOUS_RESTART_SEC;
    }

    // Then the time goes back to 0 just before the page's own previous runs, so it goes back
    // instead of restarting (YouTube Music's player.previousVideo(), which the app's WebView uses
    // for lack of the Media Session API, reads the video's time at once: checked on the emulator
    // 2026-12-26). True if it did.
    function rewindForPrevious(video) {
        if (!previousNeedsRewind(video)) return false;
        try { video.currentTime = 0; } catch (e) { return false; }
        previousRewinds++;
        return true;
    }
    var previousRewinds = 0;
    var previousButtonTaps = 0;
    internals.previousStart = function () {
        var v = findVideo();
        return { id: sponsorStartSkip.id, at: sponsorStartSkip.at, fromStart: v ? secondsFromStart(v) : -1,
            rewinds: previousRewinds, buttonTaps: previousButtonTaps };
    };

    // YouTube Music's own Previous buttons (the song screen's and the player bar's) restart a song
    // past 5 s by the player's own idea of the time, which a seek changes only later (a rewind
    // just before its click handler still restarted it, on the emulator 2026-12-26). So a real
    // click there within the first seconds after a skipped start is the app's Previous instead
    // (stopped at window capture, before YouTube Music's handler); any other click is left to it.
    // A finger's tap is taken at its first event that ends it (pointerup, then touchend): YouTube
    // Music's buttons can act on the touch's end, before the click (see the hold tap). The rest of
    // that tap (touchend, click) is swallowed too, so the page's own previous never follows.
    var PREVIOUS_TAP_REST_MS = 800;
    var previousTakenUntil = 0;
    (function installPreviousButtonTakeover() {
        if (isBrowsePage()) return;
        var takeOver = function (e) {
            if (!e.isTrusted || !isMusicSite() || !isPlayerRole()) return;
            var t = e.target;
            if (!t || t.nodeType !== 1 || typeof t.closest !== 'function' || !t.closest('.previous-button')) return;
            var rest = Date.now() < previousTakenUntil;
            if (!rest && !previousNeedsRewind(findVideo())) return;
            e.stopImmediatePropagation();
            if (e.cancelable) e.preventDefault();
            if (rest) {
                if (e.type === 'click') previousTakenUntil = 0;
                return;
            }
            previousTakenUntil = e.type === 'click' ? 0 : Date.now() + PREVIOUS_TAP_REST_MS;
            previousButtonTaps++;
            previous();
        };
        ['pointerup', 'touchend', 'click'].forEach(function (type) {
            window.addEventListener(type, takeOver, { capture: true, passive: false });
        });
    })();

    function setSponsorMuted(video, muted) {
        try { video.muted = muted; } catch (e) {}
    }

    // A 'mute' part in Skip mode: muted while it plays (the unmute of section 4 stays out of it),
    // the sound put back as it was when it ends, the video changes or SponsorBlock goes off.
    function updateSponsorMute(video, seg) {
        if (sponsorMute && (!seg || seg.id !== sponsorMute.id)) endSponsorMute(video);
        if (!seg || sponsorMute) return;
        sponsorMute = { id: seg.id, wasMuted: !!video.muted };
        setSponsorMuted(video, true);
        reportSponsor('mute', seg, showSponsorChip('mute', seg));
    }

    function endSponsorMute(video) {
        var m = sponsorMute;
        sponsorMute = null;
        if (!m) return;
        if (!m.wasMuted && video) setSponsorMuted(video, false);
        if (sponsorChip.id === m.id && sponsorChip.kind === 'mute') hideSponsorChip();
    }

    function updateSponsorButton(video, seg) {
        var allowed = chipsAllowed();
        if (seg && allowed) {
            if (sponsorChip.kind === 'button' && sponsorChip.id === seg.id) {
                // Gone when the player shrinks meanwhile (YouTube Music's player page minimized).
                if (!placeSponsorChip(sponsorChip.el)) hideSponsorChip();
            } else if (!showSponsorChip('button', seg) && sponsorChip.kind) {
                hideSponsorChip();
            }
        } else if (sponsorChip.kind === 'button') {
            hideSponsorChip();
        } else if (sponsorChip.kind && !allowed) {
            // An Undo chip would be stale when the page shows again.
            hideSponsorChip();
        }
    }

    function sponsorChipHost() {
        if (isMusicSite()) return document.querySelector('ytmusic-player#player') || document.querySelector('ytmusic-player') || findPlayer();
        return document.getElementById('player-container-id') || findPlayer();
    }

    function sponsorChipElement(host) {
        var el = sponsorChip.el;
        if (!el) {
            // DOM calls only: YouTube's pages enforce Trusted Types.
            el = document.createElement('div');
            el.id = 'ss-sb-chip';
            el.setAttribute('role', 'button');
            var text = document.createElement('span');
            text.className = 'ss-sb-text';
            var action = document.createElement('span');
            action.className = 'ss-sb-action';
            var svg = document.createElementNS(SVG_NS, 'svg');
            svg.setAttribute('viewBox', '0 0 24 24');
            // Sized here too: never a container-wide icon, whatever the styles.
            svg.setAttribute('width', '20');
            svg.setAttribute('height', '20');
            svg.setAttribute('aria-hidden', 'true');
            var path = document.createElementNS(SVG_NS, 'path');
            path.setAttribute('d', SKIP_ICON);
            svg.appendChild(path);
            el.appendChild(text);
            el.appendChild(action);
            el.appendChild(svg);
            // The chip's touches are its own: YouTube's player must not show or hide its controls.
            ['touchstart', 'touchend', 'pointerdown', 'pointerup', 'mousedown', 'mouseup'].forEach(function (type) {
                el.addEventListener(type, function (e) { e.stopPropagation(); }, { passive: true });
            });
            el.addEventListener('click', function (e) {
                e.stopPropagation();
                e.preventDefault();
                onSponsorChipTap();
            });
            sponsorChip.el = el;
        }
        if (el.parentNode !== host) host.appendChild(el);
        return el;
    }

    // Kept on the video picture: in upright full screen the video sits in the middle of the page.
    // False when the host is not on screen at a usable size (hostRect: already read).
    function placeSponsorChip(el, hostRect) {
        if (!el || !el.parentNode) return false;
        var hr = hostRect || el.parentNode.getBoundingClientRect();
        if (!usableChipRect(hr)) return false;
        var video = findVideo();
        var vr = video && video.getBoundingClientRect();
        var top = 0, bottom = 0;
        if (vr && vr.height > 0 && vr.top >= hr.top - 1 && vr.bottom <= hr.bottom + 1) {
            top = Math.round(vr.top - hr.top);
            bottom = Math.round(hr.bottom - vr.bottom);
        }
        if (el.style.getPropertyValue('--ss-sb-t') !== top + 'px') el.style.setProperty('--ss-sb-t', top + 'px');
        if (el.style.getPropertyValue('--ss-sb-b') !== bottom + 'px') el.style.setProperty('--ss-sb-b', bottom + 'px');
        return true;
    }

    // Shows the chip on the player; false when it could not be seen there (chipsAllowed, or the
    // player off screen or too small: one layout read, made only when a chip is due).
    function showSponsorChip(kind, seg) {
        if (!chipsAllowed()) return false;
        var host = sponsorChipHost();
        if (!host) return false;
        var hr = host.getBoundingClientRect();
        if (!usableChipRect(hr)) return false;
        var el = sponsorChipElement(host);
        var name = SPONSOR_NAMES[seg.c] || seg.c;
        var text = el.firstChild;
        var action = text.nextSibling;
        if (kind === 'button') {
            text.textContent = 'Skip ' + name;
            action.textContent = '';
            el.setAttribute('aria-label', 'Skip ' + name);
        } else {
            text.textContent = (kind === 'mute' ? 'Muted ' : 'Skipped ') + name;
            action.textContent = 'Undo';
            el.setAttribute('aria-label', 'Undo: ' + text.textContent);
        }
        el.classList.toggle('ss-sb-undo', kind !== 'button');
        el.setAttribute('data-kind', kind);
        sponsorChip.kind = kind;
        sponsorChip.id = seg.id;
        placeSponsorChip(el, hr);
        el.classList.add('ss-on');
        clearTimeout(sponsorChip.timer);
        sponsorChip.timer = 0;
        if (kind !== 'button') {
            sponsorChip.timer = setTimeout(function () {
                if (sponsorChip.id === seg.id && sponsorChip.kind === kind) hideSponsorChip();
            }, SPONSOR_UNDO_MS);
        }
        return true;
    }

    function hideSponsorChip() {
        clearTimeout(sponsorChip.timer);
        sponsorChip.timer = 0;
        sponsorChip.kind = '';
        sponsorChip.id = '';
        if (sponsorChip.el) sponsorChip.el.classList.remove('ss-on');
    }

    // SponsorBlock turned off: the chip leaves the page.
    function removeSponsorChip() {
        hideSponsorChip();
        if (sponsorChip.el) sponsorChip.el.remove();
        sponsorChip.el = null;
    }

    function onSponsorChipTap() {
        var kind = sponsorChip.kind;
        var seg = sponsorSegmentById(sponsorChip.id);
        var video = findVideo();
        if (!kind || !seg || !video || adActive) {
            hideSponsorChip();
            return;
        }
        if (kind === 'button') {
            hideSponsorChip();
            skipSponsorSegment(video, seg, 'button');
        } else {
            undoSponsor(seg.id);
        }
    }

    // Undo (the chip, or the app's banner): back to the part's start (a muted part gets its sound
    // back), and the part is not skipped again until another video plays (setSponsorSegments).
    function undoSponsor(id) {
        var seg = sponsorSegmentById(String(id || ''));
        if (!seg || !sponsorSegmentsNow()) return false;
        sponsorUndone.ids[seg.id] = true;
        // The start is heard after all: Previous counts from the video's own start again.
        if (sponsorStartSkip.id === sponsor.videoId && seg.s <= sponsorStartSkip.at) sponsorStartSkip = { id: '', at: 0 };
        if (sponsorChip.id === seg.id) hideSponsorChip();
        var video = findVideo();
        if (seg.a === 'mute') {
            if (sponsorMute && sponsorMute.id === seg.id) endSponsorMute(video);
        } else if (video) {
            try { video.currentTime = seg.s; } catch (e) {}
        }
        reportSponsor('undo', seg, false);
        return true;
    }

    // Settings or the parts changed: apply at once (a paused video gets no timeupdate).
    function refreshSponsor() {
        var video = hookedVideo;
        if (video && !adActive) checkSponsorSegments(video);
        if (!sponsorSegmentsNow()) {
            if (sponsorMute) endSponsorMute(video || findVideo());
            if (!config.sponsorSkip) removeSponsorChip();
            else if (sponsorChip.kind) hideSponsorChip();
        }
        // Off as a whole: the marks go even while the page is not seen.
        if (pageSeen() || !config.sponsorSkip) placeSponsorMarks();
    }

    // The seek-bar marks: once per video when its length is known, put back when YouTube builds
    // a new bar (m.youtube makes one per video), redrawn when a category's mode changes. Placed
    // from the heartbeat only while the page is seen (inside YouTube's bar, they show and hide
    // with it).
    function placeSponsorMarks() {
        if (!isPlayerRole() || !document.body) return;
        var segs = sponsorSegmentsNow();
        var list = [];
        var d = 0;
        var video = hookedVideo || findVideo();
        if (segs && video && !adActive) {
            var det = detailsFor(sponsor.videoId);
            d = det && det.lengthSeconds > 0 ? Number(det.lengthSeconds) : (isFinite(video.duration) ? video.duration : 0);
        }
        if (d > 0) {
            for (var i = 0; i < segs.length; i++) {
                var seg = segs[i];
                var mode = sponsorMode(seg.c);
                var shown = seg.a === 'poi' ? mode === 'mark' : ((seg.a === 'skip' || seg.a === 'mute') && (mode === 'skip' || mode === 'button'));
                if (shown && seg.s < d) list.push(seg);
            }
        }
        var key = '';
        if (list.length) {
            key = sponsor.videoId + '|' + Math.round(d);
            for (var k = 0; k < list.length; k++) key += '|' + list[k].id;
        }
        if (!key && !sponsorMarkBoxes.length) {
            sponsorMarksKey = '';
            return;
        }
        // Marks in place: no search (the heartbeat calls this every 1.5 s while the page is seen).
        var now = Date.now();
        if (key && key === sponsorMarksKey && now - sponsorMarksSearchedAt < SPONSOR_MARKS_RECHECK_MS && sponsorMarksInPlace(key)) return;
        sponsorMarksSearchedAt = now;
        var kept = [];
        var bars = key ? sponsorBars() : [];
        for (var b = 0; b < bars.length; b++) {
            var bar = bars[b];
            var have = bar.querySelector(':scope > .ss-sb-marks');
            if (have && have.getAttribute('data-key') === key) {
                kept.push(have);
                continue;
            }
            if (have) have.remove();
            var box = buildSponsorMarks(list, d, key);
            bar.appendChild(box);
            kept.push(box);
        }
        // Another video's or category's marks, and marks on bars no longer found.
        for (var r = 0; r < sponsorMarkBoxes.length; r++) {
            if (kept.indexOf(sponsorMarkBoxes[r]) < 0) sponsorMarkBoxes[r].remove();
        }
        sponsorMarkBoxes = kept;
        sponsorMarksKey = key;
    }

    // The seek bars to mark, searched inside the player only on m.youtube.
    function sponsorBars() {
        if (isMusicSite()) return document.querySelectorAll(SPONSOR_MUSIC_BARS);
        var host = document.getElementById('player-container-id');
        return host ? host.querySelectorAll(SPONSOR_BARS) : [];
    }

    function sponsorMarksInPlace(key) {
        if (!sponsorMarkBoxes.length) return false;
        for (var i = 0; i < sponsorMarkBoxes.length; i++) {
            var box = sponsorMarkBoxes[i];
            if (!box.isConnected || box.getAttribute('data-key') !== key) return false;
        }
        return true;
    }

    function buildSponsorMarks(list, d, key) {
        var box = document.createElement('div');
        box.className = 'ss-sb-marks';
        box.setAttribute('data-key', key);
        box.setAttribute('aria-hidden', 'true');
        for (var i = 0; i < list.length; i++) {
            var seg = list[i];
            var mark = document.createElement('div');
            mark.className = 'ss-sb-mark' + (seg.a === 'poi' ? ' ss-sb-poi' : '');
            mark.setAttribute('data-c', seg.c);
            var left = Math.max(0, Math.min(100, seg.s / d * 100));
            mark.style.left = left.toFixed(3) + '%';
            if (seg.a !== 'poi') mark.style.width = Math.max(0, Math.min(100 - left, (Math.min(seg.e, d) - seg.s) / d * 100)).toFixed(3) + '%';
            mark.style.background = SPONSOR_COLORS[seg.c] || '#ffffff';
            box.appendChild(mark);
        }
        return box;
    }

    function textOf(selector) {
        var el = document.querySelector(selector);
        var text = el && (el.textContent || '').trim();
        return text || '';
    }

    function reportState(force) {
        if (isBrowsePage()) return;
        var video = hookedVideo;
        var playing = !!(video && !video.paused && !video.ended && !adActive);
        // An ad being skipped that plays (or loads to play): `playing` is about the video itself
        // (history, play logs, autoplay), but the app's playback service must stay "playing"
        // through it, or a hidden app left the foreground and Android 12+ did not let it back
        // (Android 17 then muted the app and cut its network). With ad blocking off adActive stays
        // false, and an ad already counts as playing.
        var adPlaying = !!(video && adActive && !video.paused && !video.ended);
        var videoId = reportedVideoId(video);
        var d = detailsFor(videoId);
        // The player response names title and channel; the page is read only as a fallback.
        var title = d && d.title ? '' : textOf('.slim-video-information-title, ytm-slim-video-metadata-section-renderer h2, h1.title') ||
            (document.title || '').replace(/ - YouTube( Music)?$/, '').replace(/^YouTube( Music)?$/, '');
        var channel = d && d.author ? '' : textOf('ytm-slim-owner-renderer .slim-owner-channel-name, .slim-owner-icon-and-title .subhead, #channel-name a');
        if (video && !adActive) {
            // Paused: exact position (used to resume). Playing: 10 s steps, so the state is not
            // re-reported every tick.
            var t = video.currentTime || 0;
            lastPos = video.paused || video.ended ? Math.floor(t) : Math.floor(t / 10) * 10;
        }
        var mm = mediaMetadata();
        var anchor = anchorFor(video, videoId);
        var state = {
            videoId: videoId,
            url: location.href,
            title: (d && d.title) || title || (mm && mm.title) || '',
            channel: (d && d.author) || channel || (mm && mm.artist) || '',
            channelId: d ? d.channelId : '',
            lengthSec: d ? d.lengthSeconds : 0,
            views: d ? d.viewCount : 0,
            category: d ? d.category : '',
            // The video's picture (artFrom): the app's lock screen and notification cover for songs.
            art: d && d.art ? d.art : '',
            pos: lastPos,
            // The exact position for the app's notification (takeAnchor): ms at anchorAt (ms
            // since 1970), moving at anchorRate (0: not moving); -1: not known yet (also while
            // the element still holds the previous video). A live stream has no position there.
            anchorMs: anchor.ms,
            anchorAt: anchor.at,
            anchorRate: anchor.rate,
            live: !!(d && d.isLive),
            ended: !!(video && video.ended),
            duration: video && isFinite(video.duration) ? Math.round(video.duration) : 0,
            playing: playing,
            ad: adPlaying,
            frame: !!videoId && frameShownFor === videoId,
            width: video ? video.videoWidth : 0,
            height: video ? video.videoHeight : 0,
            // Start-up diagnostics: ms from navigation to first frame, ms spent in ad state,
            // ad entries removed from YouTube's responses.
            loadMs: diag.loadMs,
            startMs: diag.startMs,
            pipBlocked: pipStats.blocked,
            pipSystem: pipStats.system,
            pipStalls: pipStats.stalls,
            adMs: diag.adMs,
            pruned: diag.pruned,
            boosted: diag.boosted,
            // A loaded page (not reached inside YouTube's page), and when (ms from its start)
            // YouTube's scripts were ready, its play/pause control built, the page under the
            // video drawn (-1: not yet).
            fresh: !!diag.fresh,
            domMs: diag.domMs,
            ctlMs: diag.ctlMs,
            listMs: diag.listMs,
            // The page's copy of the app's PiP flag (the app re-sends its config if they differ).
            cfgPip: !!config.pip,
            tapFix: tapFix.count,
            tapTop: tapFix.top,
            // Last time autoplay moved on while the app was hidden, and how.
            adv: lastAdvance.how,
            advAt: lastAdvance.at,
            // Waiting for data since (ms since 1970; 0: not waiting), and a pause the user asked for.
            stallAt: stallSince,
            up: userPaused,
            // Video quality (Diagnostics): what this page asked for ('' left to YouTube), whether
            // that is the lowest while only the sound plays, YouTube's quality now (also YouTube
            // Music's while its player holds a song, musicQualityPage; '' where the app leaves
            // quality alone: the Shorts tab, pages without a video) and waits after a switch.
            qAsk: quality.asked,
            qLow: quality.low,
            qNow: qualityPage() ? qualityNow(hookedPlayer || findPlayer()) : '',
            qStall: quality.stalls,
            // The cap left to YouTube (the connection did not keep up), and the last time only
            // the sound played on this page: its level, how long (ms) and when it ended.
            qRel: quality.released,
            qLowQ: quality.lastLow.level,
            qLowMs: quality.lastLow.ms,
            qLowAt: quality.lastLow.at,
            // YouTube Music's audio format: "itag|codec|kbps" ('' elsewhere or not known yet).
            aud: musicAudioFormat()
        };
        // Captions chosen in YouTube's player (the app then keeps videos on this player): only
        // m.youtube says (YouTube Music's reports leave it out, so a song never clears it).
        if (isMobileYouTube) state.cc = captionsChosen();
        if (playing && d && isPlayerRole()) reportTopics(d);
        var json = JSON.stringify(state);
        if (!force && json === lastStateJson) return;
        lastStateJson = json;
        report('onState', json);
    }

    // The first frame of the current video has been drawn (requestVideoFrameCallback). The app
    // keeps its opening placeholder (the thumbnail) up until then: "playing" comes a moment
    // before the first frame, and the page showed black in between. Reported as `frame`; when
    // (frameShownAt) also times the Ask ✦'s entrance (checkAskIntro).
    var frameShownFor = '';
    var frameShownAt = 0;

    function noteFirstFrame(id) {
        frameShownFor = id;
        frameShownAt = Date.now();
        try { checkAskIntro(); } catch (e) {}
    }

    function watchFirstFrame(video) {
        var id = currentVideoId() || (details && details.videoId) || '';
        if (!id || frameShownFor === id || adActive) return;
        if (typeof video.requestVideoFrameCallback !== 'function') {
            noteFirstFrame(id);    // cannot tell: say so at once, the app then shows the page
            return;
        }
        if (video.__ssFrameFor === id) return;
        video.__ssFrameFor = id;
        video.requestVideoFrameCallback(function () {
            video.__ssFrameFor = '';
            var now = currentVideoId() || (details && details.videoId) || '';
            if (now === id) noteFirstFrame(id);
            reportState(true);
        });
    }

    function hookVideo(video) {
        if (!video || video === hookedVideo) return;
        hookedVideo = video;
        hookAnchor(video);
        video.addEventListener('loadedmetadata', function () {
            lastLoadAt = Date.now();
            applyPendingSeek();
            updateResumeHush(video);
            trackNavigation();
            if (diag.loadMs < 0 && diag.videoId && diag.videoId === currentVideoId()) {
                diag.loadMs = Date.now() - diag.navAt;
            }
            applySpeed();
            noteQualityVideo();
            onAdStateChanged();
            cancelAutoAdvance();
            resumeAfterAdvance(video);
            startIfPending();
            reportState();
        });
        video.addEventListener('durationchange', function () { if (adActive) fastForwardAd(); });
        // The user's seek on a video handed over from the app's player (nativeHandoverState).
        video.addEventListener('seeking', noteHandoverSeek);
        // Back to a natively played video: the user's own seek, or YouTube's own start come late.
        video.addEventListener('seeking', function () { if (resumeHush || resumeGuard) noteResumeSeek(video); });
        // Back to a natively played video: its sound comes back once the seek has landed.
        video.addEventListener('seeked', function () { if (resumeHush) updateResumeHush(video); });
        video.addEventListener('timeupdate', function () { if (resumeHush) updateResumeHush(video); });
        video.addEventListener('playing', function () {
            userPaused = false;
            stallSince = 0;
            // A seek made before this video first played is checked once more (applyPendingSeek).
            applyPendingSeek(true);
            updateResumeHush(video);
            cancelAutoAdvance();
            if (lastAdvanceAt && !adActive) clearAdvanceFlag();
            var id = currentVideoId();
            if (id && diag.videoId === id && diag.startMs < 0 && !adActive) {
                diag.startMs = Date.now() - diag.navAt;
            }
            applySpeed();
            ensureSound(video);
            watchFirstFrame(video);
            noteQualityPlaying(video);
            reportState();
        });
        video.addEventListener('volumechange', function () { onVolumeChange(video); });
        video.addEventListener('pause', function () {
            // Paused right after a tap in the page (its own controls): the user's choice, so the
            // app does not start it again (e.g. after closing an app-upsell dialog).
            if (!config.pip && !allowPauseCall && Date.now() - lastPointerAt < 1500) userPaused = true;
            stallSince = 0;
            reportState();
            if (config.pip && !userPaused && !video.ended) {
                // Not a page call (those are refused above): the browser paused it.
                if (Date.now() - lastPauseCallAt > 200) pipStats.system++;
                resumeVideo(video);
            }
        });
        video.addEventListener('ended', function () {
            stallSince = 0;
            reportState();
            // Shorts loop; the Shorts tab never moves on to other videos.
            if (!isPlayerRole()) return;
            // The app plays the next song from its saved copy: the page stays on this one.
            if (endHeld()) {
                endHoldStats.ended++;
                endHoldStats.song = playingVideoId();
                cancelAutoAdvance();
                return;
            }
            if (config.appQueue && !isMusicSite()) waitForAppQueue(video);
            else if (hiddenForAutoplay()) scheduleAutoAdvance(video);
            else scheduleAutoplay();
        });
        video.addEventListener('waiting', function () {
            if (config.pip) pipStats.stalls++;
            noteQualityWait(video);
            // Reported by the heartbeat: a short wait (seeking) comes and goes between two ticks.
            if (!stallSince && !video.paused && !video.ended) stallSince = Date.now();
        });
        video.addEventListener('emptied', function () { stallSince = 0; noteQualityEmptied(); });
        video.addEventListener('seeking', noteQualitySeek);
        video.addEventListener('ratechange', function () {
            if (settingRate || adActive || isShortsRole() || Math.abs(video.playbackRate - config.speed) < 0.01) return;
            // A finger on the player: YouTube's press-and-hold 2x, not a speed choice.
            if (holdTouch) return;
            var rate = video.playbackRate;
            if (!video.paused && Date.now() - lastLoadAt > 1500 && rate >= 0.25 && rate <= 3) {
                // Changed from YouTube's own speed menu: adopt it so the app stays in sync.
                config.speed = rate;
                report('onSpeedChanged', String(rate));
            } else {
                // YouTube resetting the rate while loading a new video: keep the user's speed.
                setRate(video, config.speed);
            }
        });
        video.addEventListener('timeupdate', function () {
            if (adActive) fastForwardAd();
            else checkSponsorSegments(video);
            // The app's Lyrics sheet: the line playing, reported when it changes (setLyricTimes).
            if (lyricTimes.times.length) checkLyricLine();
            if (stallSince && video.readyState >= 3) stallSince = 0;
        });
        applySpeed();
        // Its 'loadedmetadata' went unseen (hooked late): the quality for this video now.
        if (video.readyState >= 1) noteQualityVideo();
        // The Shorts tab's first Short starts muted (the page was opened without a tap in it) and
        // was often playing before this hook: sound on, as for a video's 'playing'.
        if (isShortsRole() && !video.paused) ensureSound(video);
        // A page opened by autoplay may have loaded the video before this hook was attached.
        resumeAfterAdvance(video);
        startIfPending();
        // Hooked while it already plays (a script injected late): its 'playing' went unseen, but
        // the app's placeholder still gets the first frame.
        if (!video.paused && !video.ended) watchFirstFrame(video);
        mediaVideoId = reportedVideoId(video);
        takeAnchor(video);
        reportState();
    }

    // ---- next / previous / autoplay ------------------------------------------------------

    function upNextLink() {
        var current = currentVideoId();
        var links = document.querySelectorAll(
            'ytm-single-column-watch-next-results-renderer a[href*="watch?v="], #related a[href*="watch?v="], a[href*="/watch?v="]'
        );
        for (var i = 0; i < links.length; i++) {
            var m = (links[i].getAttribute('href') || '').match(/[?&]v=([A-Za-z0-9_-]{6,})/);
            if (m && m[1] !== current) return links[i];
        }
        return null;
    }

    function next() {
        userPaused = false;
        if (mediaHandlers.nexttrack) {
            try { mediaHandlers.nexttrack({ action: 'nexttrack' }); return 'mediaSession'; } catch (e) {}
        }
        if (loadedInPlace() && clickMusicButton('.next-button')) return 'button';
        var player = hookedPlayer || findPlayer();
        if (player && typeof player.nextVideo === 'function') {
            try { player.nextVideo(); return 'player'; } catch (e) {}
        }
        var link = upNextLink();
        if (link) {
            link.click();
            return 'link';
        }
        return '';
    }

    var PREVIOUS_RESTART_SEC = 5;
    var PREVIOUS_BUTTON_DELAY_MS = 400;

    // A song YouTube Music's player loaded in place (reloadStuckSong, after the hold) is a lone
    // video to its player: nextVideo() / previousVideo() did nothing until another song played
    // (the notification's Next, on the emulator 2026-12-26), while YouTube Music's own buttons go
    // through its queue. For that song the app's next / previous press them (an untrusted click,
    // which YouTube Music's handlers take and the page's own tap listeners leave alone).
    var songLoadedInPlace = '';
    function loadedInPlace() {
        if (!songLoadedInPlace || !isMusicSite()) return false;
        if (songLoadedInPlace === playingVideoId()) return true;
        songLoadedInPlace = '';
        return false;
    }

    function clickMusicButton(cls) {
        var b = document.querySelector('ytmusic-player-bar ' + cls) || document.querySelector('ytmusic-player-controls ' + cls);
        if (!b) return false;
        try { b.click(); } catch (e) { return false; }
        return true;
    }
    function previous() {
        userPaused = false;
        var video = findVideo();
        // Like the YouTube app: past the first few seconds, "previous" restarts the video. The
        // seconds count from where SponsorBlock's skip of the start landed (secondsFromStart).
        if (video && secondsFromStart(video) > PREVIOUS_RESTART_SEC) {
            video.currentTime = 0;
            return 'restart';
        }
        // A song loaded in place: YouTube Music's own button (its player's previous does nothing).
        // After a skipped start the button needs the player's time back at 0 first, which comes
        // a moment after the seek; the skip waits meanwhile.
        if (loadedInPlace()) {
            if (previousNeedsRewind(video)) {
                sponsorQuietUntil = Date.now() + 1500;
                rewindForPrevious(video);
                setTimeout(function () { clickMusicButton('.previous-button'); }, PREVIOUS_BUTTON_DELAY_MS);
                return 'button';
            }
            if (clickMusicButton('.previous-button')) return 'button';
        }
        // Within them after a skipped start: the page's own previous would restart it.
        rewindForPrevious(video);
        if (mediaHandlers.previoustrack) {
            try { mediaHandlers.previoustrack({ action: 'previoustrack' }); return 'mediaSession'; } catch (e) {}
        }
        var player = hookedPlayer || findPlayer();
        if (player && typeof player.previousVideo === 'function') {
            try { player.previousVideo(); return 'player'; } catch (e) {}
        }
        if (video) video.currentTime = 0;
        return 'restart';
    }

    // On screen: if the page has not moved on by itself a few seconds after a video ended
    // (YouTube's own autoplay can be off), go to the next one. Hidden: scheduleAutoAdvance().
    var autoplayTimer = null;
    function scheduleAutoplay() {
        if (autoplayTimer) clearTimeout(autoplayTimer);
        // Held (downloaded songs play instead): the page stays on its song.
        if (!config.autoplay || adActive || config.hold || endHeld()) return;
        var endedId = currentVideoId();
        autoplayTimer = setTimeout(function () {
            autoplayTimer = null;
            var v = findVideo();
            if (config.autoplay && !adActive && !userPaused && !config.hold && !endHeld() && currentVideoId() === endedId && v && v.ended) next();
        }, AUTOPLAY_DELAY_MS);
    }
    var AUTOPLAY_DELAY_MS = 4000;

    // ---- autoplay while the app is hidden ----------------------------------------------------
    // With the screen off or the app in the background nothing is drawn, so YouTube's "Up next"
    // countdown (driven by on-screen animation) never finishes; in picture-in-picture it is hidden.
    // The original StreamShield found this and verified the remedy with the screen off: when a
    // video ends there, move on without the page's countdown.
    //  - m.youtube.com: open the video the watch-next response names (keeps the mix or playlist
    //    and the position in it). next() is only a fallback: this player does not know the
    //    playlist, and its nextVideo() leaves a mix for an unrelated suggestion.
    //  - YouTube Music: its own "next track" first (keeps the queue as the user arranged it); if
    //    the song has still not changed, open the next song's page.
    // The video opened this way is started even though nobody tapped it (resumeAfterAdvance).
    var ADVANCE_DELAY_MS = 1500;
    var MUSIC_PAGE_FALLBACK_MS = 4000;
    var ADVANCE_RESUME_MS = 30000;
    var ADVANCE_FLAG = 'streamshield.autoAdvanceAt';
    var ADVANCE_LOG = 'streamshield.lastAdvance';
    var advanceTimers = [];
    var lastAdvanceAt = 0;                    // set while a video opened by autoplay should start
    var lastAdvance = { how: '', at: 0 };     // for Settings > Diagnostics
    try {
        lastAdvanceAt = Number(sessionStorage.getItem(ADVANCE_FLAG)) || 0;
        var savedAdvance = JSON.parse(sessionStorage.getItem(ADVANCE_LOG) || 'null');
        if (savedAdvance && typeof savedAdvance.how === 'string') lastAdvance = savedAdvance;
    } catch (e) {}

    function hiddenForAutoplay() {
        return !!config.pip || config.appVisible === false;
    }

    function isMusicSite() {
        return location.hostname === 'music.youtube.com';
    }

    // On YouTube Music the address often has no video id (the song plays under another page):
    // the song its player holds. The player takes the next song's id as soon as YouTube Music
    // moves on, before that song's data and also when its data never comes (measured, section
    // 16), while `details` is the last song whose data came.
    function playingVideoId() {
        var id = currentVideoId();
        if (id || !isMusicSite()) return id;
        return playerVideoId() || (details ? details.videoId : '');
    }

    function nextVideoUrl(info) {
        var e = info.endpoint;
        var url = location.origin + '/watch?v=' + encodeURIComponent(e.videoId);
        if (e.playlistId) url += '&list=' + encodeURIComponent(e.playlistId);
        // m.youtube.com's index parameter counts from 1, the endpoint's from 0.
        if (typeof e.index === 'number' && !isMusicSite()) url += '&index=' + (e.index + 1);
        return url;
    }

    function cancelAutoAdvance() {
        advanceTimers.forEach(clearTimeout);
        advanceTimers = [];
        if (autoplayTimer) { clearTimeout(autoplayTimer); autoplayTimer = null; }
    }

    function noteAdvance(how) {
        lastAdvance = { how: how, at: Date.now() };
        if (how !== 'none') lastAdvanceAt = lastAdvance.at;
        try {
            if (how !== 'none') sessionStorage.setItem(ADVANCE_FLAG, String(lastAdvanceAt));
            sessionStorage.setItem(ADVANCE_LOG, JSON.stringify(lastAdvance));
        } catch (e) {}
        reportState(true);
    }

    function clearAdvanceFlag() {
        lastAdvanceAt = 0;
        try { sessionStorage.removeItem(ADVANCE_FLAG); } catch (e) {}
    }

    function scheduleAutoAdvance(video) {
        cancelAutoAdvance();
        if (adActive || userPaused || config.hold || endHeld()) return;
        var id = playingVideoId();
        var music = isMusicSite();
        var info = nextByVideo[id];
        // Mixes, playlists and YouTube Music's queue always continue (as on YouTube); a suggested
        // video only with the app's Autoplay setting on.
        if (!config.autoplay && !music && !(info && info.inPlaylist)) return;
        function stillStuck() {
            return playingVideoId() === id && video.ended && !userPaused && !adActive && !config.hold && !endHeld();
        }
        advanceTimers.push(setTimeout(function () {
            if (!stillStuck()) return;
            if (!hiddenForAutoplay()) { scheduleAutoplay(); return; }   // back on screen meanwhile
            if (music) {
                noteAdvance('queue');
                next();
                advanceTimers.push(setTimeout(function () {
                    if (!stillStuck() || !hiddenForAutoplay()) return;
                    var later = nextByVideo[id];
                    if (later) {
                        noteAdvance('page');
                        location.assign(nextVideoUrl(later));
                    } else {
                        noteAdvance('none');
                    }
                }, MUSIC_PAGE_FALLBACK_MS));
                return;
            }
            var known = nextByVideo[id];
            if (known) {
                if (!config.autoplay && !known.inPlaylist) return;
                noteAdvance('page');
                location.assign(nextVideoUrl(known));
                return;
            }
            noteAdvance(next() ? 'player' : 'none');
        }, ADVANCE_DELAY_MS));
    }

    // The app's play queue (config.appQueue): at a video's end the app opens the next queued video
    // itself (the same way it opens a tapped one), before YouTube's suggestion or the mix's next
    // video. So the page does not move on by itself: hidden, it only notes the advance, so the
    // video the app opens starts although nobody tapped it (resumeAfterAdvance). Should the app
    // not open one (its queue emptied meanwhile), the page's own autoplay runs after
    // QUEUE_WAIT_MS, as without a queue. A pause (the sleep timer, the notification) cancels it.
    var QUEUE_WAIT_MS = 5000;
    function waitForAppQueue(video) {
        cancelAutoAdvance();
        if (adActive || userPaused || config.hold) return;
        var id = playingVideoId();
        if (hiddenForAutoplay()) noteAdvance('app queue');
        advanceTimers.push(setTimeout(function () {
            if (playingVideoId() !== id || !video.ended || userPaused || adActive) return;
            clearAdvanceFlag();
            if (hiddenForAutoplay()) scheduleAutoAdvance(video);
            else scheduleAutoplay();
        }, QUEUE_WAIT_MS));
    }

    // After autoplay moved on (possibly to a freshly loaded page), start the new video even
    // though nobody tapped it. Called when a video loads, when it is hooked and on each tick.
    // A song the app opened (a tap in its lists, a shared link) that YouTube Music loaded but never
    // started: on a slow connection (EDGE-speed data, 2026-12-22) its player gave up waiting and
    // left the song at 0:00 in state -1 (unstarted), although the data came later. Start it once
    // it can play, within START_PENDING_MS. Only a never-started song (state -1 or 5) is started,
    // so a pause on the page is respected; the app's pause, another song or the time limit end it.
    var START_PENDING_MS = 120000;
    var pendingStart = null;
    var lastPendingTryAt = 0;
    function startIfPending() {
        if (!pendingStart) return;
        var now = Date.now();
        var id = currentVideoId();
        // [from]: the video an in-page open leaves (openingByApp), still named until the router
        // changes the address; any other video ends it.
        var other = id && id !== pendingStart.id && id !== pendingStart.from;
        if (now > pendingStart.until || userPaused || other) { pendingStart = null; return; }
        var v = hookedVideo || findVideo();
        if (!v || v.ended || adActive || config.hold || id !== pendingStart.id) return;
        if (!v.paused) {
            if (v.currentTime > 0.5) pendingStart = null;
            return;
        }
        var p = hookedPlayer || findPlayer();
        var state = p && typeof p.getPlayerState === 'function' ? p.getPlayerState() : -1;
        if (v.readyState < 2 || (state !== -1 && state !== 5) || now - lastPendingTryAt < 3000) return;
        lastPendingTryAt = now;
        resumeVideo(v);
    }

    // A video the app opens inside this page by itself (openInPage's [how]: its play queue, at a
    // video's end or on "next" from the lock screen, notification or PiP window). Like next(), it
    // clears the user's pause of the last video; and should YouTube leave the new video unstarted
    // (the app hidden, nobody tapped), startIfPending starts it. Not noteAdvance: its
    // resumeAfterAdvance would resume whatever video is there, so the last one, paused, would play
    // again under the new address until YouTube has loaded the new one. startIfPending starts only
    // a video that never started, and only once the address names it.
    function openingByApp(id) {
        userPaused = false;
        pendingStart = { id: id, from: currentVideoId(), until: Date.now() + START_PENDING_MS };
        lastPendingTryAt = 0;
    }

    // A link's start time (t= / start=) in seconds, read as the app's ResumeRule.startSec reads it:
    // 83, 83s, 1m23s, 1h2m; 0 for none, 0 or one that cannot be read.
    function linkStartSeconds(raw) {
        var m = /^(?:(\d{1,6})h)?(?:(\d{1,6})m)?(?:(\d{1,7})s?)?$/.exec(String(raw || '').toLowerCase());
        if (!m) return 0;
        return (Number(m[1]) || 0) * 3600 + (Number(m[2]) || 0) * 60 + (Number(m[3]) || 0);
    }

    // YouTube Music: a song opened inside the loaded page through YouTube Music's own navigation
    // (the yt-navigate event its links send), instead of the app reloading the whole site. Measured
    // 2026-12-22 on the emulator: sound after 1.3 s instead of ~3 s, the address changes within
    // ~50 ms, the page's queue and player bar follow. A playlist (&list=, e.g. a radio) and a start
    // time (&t=, linkStartSeconds) go along. 'same': this song is already the page's (and no other
    // list was asked); 'watching': it is, but still coming from an earlier open (section 16).
    function openMusicInPage(target) {
        var app = document.querySelector('ytmusic-app');
        if (!app || target.pathname !== '/watch') return 'no';
        var id = target.searchParams.get('v');
        if (!id) return 'no';
        var list = target.searchParams.get('list') || '';
        var currentList = '';
        try { currentList = new URL(location.href).searchParams.get('list') || ''; } catch (e) {}
        var start = linkStartSeconds(target.searchParams.get('t') || target.searchParams.get('start'));
        // This song failed while the connection was gone (downloaded songs stood in): loaded again
        // through the player, from the time asked for; the app then plays it as a song shown here.
        // Only the song held at the switch (heldSongStuck): one merely still fetching its /player
        // (a full page load, the warm-up) is left to finish. A list in the address is not
        // compared: the app's return names the stand-in queue's list, which the address may lack,
        // and a navigation cannot load a stuck song.
        // The song may sit in YouTube Music's player bar under a search or album page (no id in
        // the address): the song its player holds counts (playingVideoId).
        if (id === playingVideoId() && !(openWatch && openWatch.id === id) && heldSongStuck(false) && reloadStuckSong(id, start)) {
            userPaused = false;
            return 'same';
        }
        if (id === currentVideoId() && (!list || list === currentList)) {
            // Still coming from an earlier open (a second tap while it loads): the app keeps
            // looking after that open. It never came (section 16): the app loads it.
            if (openWatch && openWatch.id === id) return 'watching';
            return id === failedOpenId ? 'no' : 'same';
        }
        var endpoint = { videoId: id };
        if (list) endpoint.playlistId = list;
        // The song's place in the list (&index=, 1-based as in YouTube's links; 0-based in the
        // endpoint): the app's playlists played from a tapped song (a temporary list).
        // Not for the song already here: YouTube Music ignores a navigation to the song playing
        // when it names an index (seen on the emulator, 2026-12-26), and the app's lists hold
        // each song once, so the song alone finds its place.
        var same = id === currentVideoId();
        var index = parseInt(target.searchParams.get('index') || '', 10);
        if (list && index > 0 && !same) endpoint.index = index - 1;
        if (start > 0) endpoint.startTimeSeconds = start;
        userPaused = false;
        // Watched from before the event: YouTube Music sends its requests inside it (section 16).
        watchOpen(id, true);
        app.dispatchEvent(new CustomEvent('yt-navigate', {
            bubbles: true, composed: true, detail: { endpoint: { watchEndpoint: endpoint } }
        }));
        // One of the app's playlists (a temporary list) played from the song already here: its
        // queue loads without restarting the song (as for a radio), so it starts over and plays,
        // as a tapped song does.
        if (same && /^TLGG/.test(list)) {
            setTimeout(function () {
                if (currentVideoId() !== id) return;
                var p = hookedPlayer || findPlayer();
                try { if (p && typeof p.seekTo === 'function') p.seekTo(0, true); } catch (e) {}
                resumeVideo(findVideo());
            }, SAME_SONG_RESTART_MS);
        }
        return 'ok';
    }
    var SAME_SONG_RESTART_MS = 400;

    // YouTube Music: a search, artist, album or playlist page the app opens (the Music tab's
    // search, an artist tap) goes inside the loaded page through YouTube Music's own navigation,
    // as its links and search box do, so the song playing goes on with YouTube Music's player bar
    // at the bottom. Loading the address instead ended the website and its song (the app started
    // it again after the load, without the player bar; found on a phone, 2026-12-26). The
    // endpoints have the shapes of YouTube Music's own (read on the live site, 2026-12-26):
    // a suggestion's searchEndpoint {query}, and a result's browseEndpoint {browseId} with
    // browseEndpointContextSupportedConfigs.browseEndpointContextMusicConfig.pageType
    // (MUSIC_PAGE_TYPE_ARTIST for UC..., _ALBUM for MPREb_..., _PLAYLIST for VL...; a user channel
    // opened as an artist page shows as YouTube Music shows it). null: not such a page.
    function musicPageEndpoint(target) {
        var path = target.pathname.replace(/\/+$/, '');
        if (path === '/search') {
            var q = (target.searchParams.get('q') || '').trim();
            return q ? { searchEndpoint: { query: q } } : null;
        }
        var id = '';
        var m = /^\/channel\/(UC[A-Za-z0-9_-]{10,})$/.exec(path);
        if (m) id = m[1];
        if (!id && path === '/playlist') {
            var list = target.searchParams.get('list') || '';
            if (/^[A-Za-z0-9_-]{2,}$/.test(list)) id = 'VL' + list;
        }
        if (!id) {
            m = /^\/browse\/([A-Za-z0-9_-]{2,})$/.exec(path);
            if (m) id = m[1];
        }
        if (!id) return null;
        var type = /^UC/.test(id) ? 'MUSIC_PAGE_TYPE_ARTIST' : /^MPREb_/.test(id) ? 'MUSIC_PAGE_TYPE_ALBUM' :
            /^VL/.test(id) ? 'MUSIC_PAGE_TYPE_PLAYLIST' : '';
        var browse = { browseId: id };
        if (type) browse.browseEndpointContextSupportedConfigs = { browseEndpointContextMusicConfig: { pageType: type } };
        return { browseEndpoint: browse };
    }

    // [target] is the page shown already (YouTube Music writes a search as q=a+b, the app as a%20b).
    function musicPageShown(target) {
        var here;
        try { here = new URL(location.href); } catch (e) { return false; }
        if (here.pathname.replace(/\/+$/, '') !== target.pathname.replace(/\/+$/, '')) return false;
        if (here.pathname === '/search') return (here.searchParams.get('q') || '').trim() === (target.searchParams.get('q') || '').trim();
        if (here.pathname === '/playlist') return (here.searchParams.get('list') || '') === (target.searchParams.get('list') || '');
        return true;
    }

    // The last page navigation the app asked for (musicPageGoing): the address it started from,
    // whether YouTube Music sent its request for the page (it does within ~10 ms, then changes the
    // address only once the answer is there: ~1 s on Wi-Fi, longer on a slow network) and how that
    // request ended: a request that failed or stalls leaves the address where it was for good
    // (YouTube Music shows nothing new), so the app looks again and loads the address then.
    var musicPageNav = null;
    var MUSIC_PAGE_REQUEST = /\/youtubei\/v1\/(?:search|browse)(?:[?#]|$)/;
    // Waiting for the first request; then for a retry of a failed one (YouTube Music's own, or the
    // user's next tap), as long as the app may still ask (it gives up after 5 minutes offline).
    var MUSIC_PAGE_WATCH_MS = 10000;
    var MUSIC_PAGE_RETRY_WATCH_MS = 6 * 60 * 1000;

    function noteMusicPageRequest(url, result) {
        var nav = musicPageNav;
        if (!nav || (nav.requested && !nav.failed)) return;
        if (Date.now() - nav.at > (nav.requested ? MUSIC_PAGE_RETRY_WATCH_MS : MUSIC_PAGE_WATCH_MS)) { musicPageNav = null; return; }
        if (!MUSIC_PAGE_REQUEST.test(url)) return;
        nav.requested = true;
        nav.failed = '';
        nav.ended = false;
        var tries = ++nav.tries;
        if (!result || typeof result.then !== 'function') return;
        // A separate chain: the page's own promise and its rejection stay the page's.
        result.then(function (res) {
            if (musicPageNav !== nav || nav.tries !== tries) return;
            nav.ended = true;
            nav.failed = res && res.ok ? '' : 'failed';
        }, function (e) {
            if (musicPageNav !== nav || nav.tries !== tries) return;
            nav.ended = true;
            // Aborted: YouTube Music dropped it itself (a newer navigation), not a failure.
            nav.failed = e && e.name === 'AbortError' ? '' : 'network';
        });
    }

    // The address moved away from where the navigation started. A song moving on inside the song
    // screen (/watch to /watch: autoplay) is not the page arriving.
    function musicPageMoved(nav) {
        if (location.href === nav.from) return false;
        try {
            if (new URL(nav.from).pathname === '/watch' && location.pathname === '/watch') return false;
        } catch (e) {}
        return true;
    }

    // [again]: the app opens the page once more after YouTube Music's request for it failed (YouTube
    // Music then shows the page's address over the old page), so the address is no reason for 'same'.
    function openMusicPageInPage(url, again) {
        try {
            if (isBrowsePage() || !isPlayerRole() || !document.body || !isMusicSite()) return 'no';
            var target = new URL(String(url), location.href);
            if (target.hostname !== 'music.youtube.com') return 'no';
            var app = document.querySelector('ytmusic-app');
            var endpoint = musicPageEndpoint(target);
            if (!app || !endpoint) return 'no';
            if (!again && musicPageShown(target)) return 'same';
            musicPageNav = { from: location.href, target: target, requested: false, ended: false, failed: '', tries: 0, at: Date.now() };
            app.dispatchEvent(new CustomEvent('yt-navigate', { bubbles: true, composed: true, detail: { endpoint: endpoint } }));
            return 'ok';
        } catch (e) {
            return 'no';
        }
    }

    // How the last page navigation goes: 'failed' (its request got an error answer) or 'network' (no
    // answer: no connection) while the page shows where it started or the page's address (YouTube
    // Music changes the address when its request fails, about 4-10 s offline, and leaves the old
    // page under it; seen on the emulator, 2026-12-26); 'yes' (the address moved, or YouTube Music
    // has its answer: whatever it shows now is its own), 'waiting' (its request is still on the
    // way), 'no' (YouTube Music never asked for the page). The app opens the page once more, or
    // loads it, for 'failed' at once and for 'network' once it has a connection; it loads for 'no'
    // and after a long 'waiting'.
    function musicPageGoing() {
        var nav = musicPageNav;
        if (!nav) return 'no';
        if (nav.requested && nav.ended && nav.failed && (location.href === nav.from || musicPageShown(nav.target))) return nav.failed;
        if (musicPageMoved(nav)) return 'yes';
        if (!nav.requested) return 'no';
        if (!nav.ended) return 'waiting';
        return nav.failed || 'yes';
    }

    function resumeAfterAdvance(video) {
        if (!lastAdvanceAt) return;
        if (Date.now() - lastAdvanceAt > ADVANCE_RESUME_MS || userPaused) { clearAdvanceFlag(); return; }
        if (!video || video.ended || adActive || video.readyState < 1) return;
        if (!video.paused) { clearAdvanceFlag(); return; }
        if (!(hiddenForAutoplay() || config.bgPlay)) return;
        setTimeout(function () {
            if (lastAdvanceAt && video.paused && !video.ended && !userPaused && !adActive) resumeVideo(video);
        }, 400);
    }

    function hookPlayer() {
        var player = findPlayer();
        if (player && player !== hookedPlayer) {
            if (playerObserver) playerObserver.disconnect();
            hookedPlayer = player;
            // adActive is kept: if the new player shows no ad, onAdStateChanged() below restores
            // sound and speed and stops the skip timer (resetting it here left the timer running).
            if (typeof MutationObserver === 'function') {
                // Only the player's own class attribute: cheap, and it is where YouTube flags ads.
                playerObserver = new MutationObserver(onAdStateChanged);
                playerObserver.observe(player, { attributes: true, attributeFilter: ['class'] });
            }
            onAdStateChanged();
        }
        var video = findVideo();
        if (video) hookVideo(video);
    }

    // A video the page made since the last tick is hooked at its first media event. YouTube builds
    // its player in script after the page started (a loaded video page, or the first video opened
    // in a page that had none: the app's empty or warmed-up player page), and that first video
    // often loaded and played before the next tick (1.5 s): its 'loadedmetadata' and 'playing'
    // went unseen, so Diagnostics had no start times for the first video after app start and the
    // app's placeholder waited for its fallback instead of the first frame (found 2026-12-24).
    // Media events do not bubble, but a capture listener on the document gets them before the
    // video does, and the listeners hookVideo adds there still receive the same event.
    function hookOnMediaEvent(e) {
        var target = e.target;
        if (!target || target.tagName !== 'VIDEO' || target === hookedVideo || isBrowsePage()) return;
        hookPlayer();
    }
    ['loadstart', 'loadedmetadata', 'playing'].forEach(function (type) {
        document.addEventListener(type, hookOnMediaEvent, true);
    });

    function trackNavigation() {
        var id = currentVideoId();
        if (!id || id === diag.videoId) return;
        if (!diag.videoId) {
            // First video since a navigation start (or page load): keep its start time and the
            // ads pruned from responses fetched on the way.
            diag.videoId = id;
            if (diag.fresh && id !== loadedVideoId) diag.fresh = false;   // not the loaded video
            watchPageReady();
        } else {
            // Video changed without a navigation event (e.g. autoplay): start timing now.
            diag = newDiag(id, Date.now());
        }
    }

    function markNavigationStart() {
        navStartAt = Date.now();
        // YouTube's own first navigation while a loaded page starts: keep timing from the page's
        // start.
        if (!(diag && diag.fresh && !diag.videoId)) diag = newDiag('', navStartAt);
        startNavFade();
    }

    // ---- how long YouTube takes to draw a loaded video page (Settings > Diagnostics) ---------
    // Reported from a phone (December 2026): a video opened from the app's lists (a page load)
    // played at the top for ~5 s with no controls and nothing under it; videos tapped inside the
    // page were fine. Measured from the page's start: YouTube's scripts ready (DOMContentLoaded),
    // its play/pause control built, and the title / list under the video drawn.
    // Polled every 250 ms (was 100: each poll looks up the player and forces a layout), and not
    // while the app is hidden (autoplay loads pages then).
    var READY_POLL_MS = 250;
    var READY_MAX_MS = 30000;
    var readyTimer = null;
    var PAGE_UNDER_VIDEO = 'ytm-slim-video-metadata-section-renderer, .slim-video-information-title, ' +
        'ytm-single-column-watch-next-results-renderer';

    function controlsBuilt() {
        var areas = document.querySelectorAll(PLAYER_AREA);
        for (var a = 0; a < areas.length; a++) {
            var controls = areas[a].querySelectorAll('button, [role="button"]');
            for (var i = 0; i < controls.length; i++) {
                if (isPlayPauseControl(controls[i])) return true;
            }
        }
        return false;
    }

    function pageUnderVideoDrawn() {
        var list = document.querySelectorAll(PAGE_UNDER_VIDEO);
        for (var i = 0; i < list.length; i++) {
            var r = list[i].getBoundingClientRect();
            if (r.width > 20 && r.height > 4) return true;
        }
        return false;
    }

    // True when there is nothing left to measure for the current video.
    function checkPageReady() {
        var d = diag;
        if (!d || !d.fresh) return true;
        if (!d.videoId || d.videoId !== currentVideoId()) return false;
        var changed = false;
        if (d.domMs < 0 && window.performance && performance.getEntriesByType) {
            var nav = performance.getEntriesByType('navigation')[0];
            if (nav && nav.domContentLoadedEventEnd > 0) {
                d.domMs = Math.round(nav.domContentLoadedEventEnd);
                changed = true;
            }
        }
        var now = Date.now() - d.navAt;
        if (d.ctlMs < 0 && controlsBuilt()) { d.ctlMs = now; changed = true; }
        if (d.listMs < 0 && pageUnderVideoDrawn()) { d.listMs = now; changed = true; }
        if (changed) reportState();
        return d.domMs >= 0 && d.ctlMs >= 0 && d.listMs >= 0;
    }

    function watchPageReady() {
        if (readyTimer || !isPlayerRole() || isMusicSite() || !diag || !diag.fresh) return;
        readyTimer = setInterval(function () {
            var done = true;
            try {
                done = !diag.fresh || Date.now() - diag.navAt > READY_MAX_MS || (inForeground() && checkPageReady());
            } catch (e) {}
            if (done) {
                clearInterval(readyTimer);
                readyTimer = null;
            }
        }, READY_POLL_MS);
    }

    // In-page navigation to m.youtube's home ("/") from another page (e.g. a Home link in a menu):
    // same as tapping the logo. A full page load of "/" (the app's own loads) is not reported.
    var lastPath = location.pathname;
    function checkHomeNavigation() {
        var path = location.pathname;
        if (isMobileYouTube && path === '/' && lastPath !== '/') report('onHomeLogo', location.href);
        lastPath = path;
    }

    // Something should be playing but is not: autoplay just moved on, or the page paused the
    // video in the last minute without the user asking through the app.
    var HELD_CHECK_MS = 60000;
    function playbackMayBeHeld() {
        if (lastAdvanceAt) return true;
        var v = hookedVideo;
        return !!(v && v.paused && !v.ended && !userPaused && !adActive &&
            Date.now() - lastPauseCallAt < HELD_CHECK_MS);
    }

    function inForeground() {
        return config.appVisible !== false || !!config.pip;
    }

    // The page can be seen: the app on screen, the page not under the app's tabs (config.pageShown,
    // e.g. a minimized song) and not a PiP window (which shows only the video). Tidying the page
    // (labels, "Open app" buttons, prompts) scans it every heartbeat, so only then.
    function pageSeen() {
        return inForeground() && config.pageShown !== false && !config.pip;
    }

    function tick() {
        if (pageSeen()) {
            checkHomeNavigation();
            applyStyles();
            hideOpenAppButton();
            dismissAppUpsell();
            markSubscribeButtons();
            if (isShortsRole()) {
                // Only the Short's own buttons: no whole-page scans while people swipe.
                try { watchShortsOverlay(); markShortsActions(); } catch (e) {}
                markLikeButtons();
                try { skipFilteredShort(); } catch (e) {}
            } else {
                markLikeButtons();
                try { markMusicLike(); } catch (e) {}
                try { markAskButton(); } catch (e) {}
                // After the ✦: the count's room is measured with it in the row.
                try { markDislikeCount(); } catch (e) {}
                try { markShorts(); } catch (e) {}
                try { markFiltered(); } catch (e) {}
                try { restoreListTitles(); } catch (e) {}
                try { fixWatchTitle(); } catch (e) {}
                if (isPlayerRole()) try { placeSponsorMarks(); } catch (e) {}
            }
        } else if (inForeground()) {
            // Styles stay applied (the PiP layout among them); a prompt could hold playback.
            applyStyles();
            if (!isBrowsePage() && playbackMayBeHeld()) dismissAppUpsell();
        } else if (!isBrowsePage() && playbackMayBeHeld()) {
            // A "use the app" prompt that appeared while hidden (e.g. on the next song's page)
            // would hold playback until the app came back.
            dismissAppUpsell();
        }
        if (isBrowsePage()) return;
        if (isPlayerRole()) try { confirmBotCheck(); botCheckOnPage(); } catch (e) {}
        trackNavigation();
        hookPlayer();
        if (isPlayerRole()) {
            // Held: YouTube Music's queue stays put also on a page loaded while held, or whose
            // queue store came after the switch (returns at once once guarded).
            if (config.hold || config.endHold) try { guardMusicQueue(); } catch (e) {}
            // A video the app played natively and let go, shown again without its streams.
            try { reviveStripped(); } catch (e) {}
            applyPendingSeek();
            if (resumeHush) try { updateResumeHush(hookedVideo); } catch (e) {}
            if (lastAdvanceAt) resumeAfterAdvance(hookedVideo);
            startIfPending();
            // The lowest once only the sound has played for a while (returns at once otherwise);
            // the picture back, and the cap held only while the connection keeps up. A video whose
            // player had no API yet when it loaded gets its quality now.
            if (quality.playerDue) noteQualityVideo();
            applyQuality(false);
            watchQuality();
        }
        reportState();
    }

    // Heartbeat: 1.5 s while the app is on screen; 5 s in the background (only playback state);
    // the browse page and the Shorts tab do nothing while they are not shown (their WebViews are
    // paused then, so the page is hidden).
    var HEARTBEAT_MS = 1500;
    var BACKGROUND_HEARTBEAT_MS = 5000;
    var HIDDEN_BROWSE_HEARTBEAT_MS = 10000;
    function heartbeat() {
        var hiddenBrowse = (isBrowsePage() || isShortsRole()) && document.hidden;
        if (!hiddenBrowse) tick();
        var delay = hiddenBrowse ? HIDDEN_BROWSE_HEARTBEAT_MS : (inForeground() ? HEARTBEAT_MS : BACKGROUND_HEARTBEAT_MS);
        setTimeout(heartbeat, delay);
    }

    function start() {
        tick();
        // YouTube is a single-page app: re-check after its own navigation events and on a slow
        // heartbeat for title changes and player re-creation (tick() tidies the page only while
        // it can be seen, pageSeen()).
        ['yt-navigate-finish', 'state-navigateend', 'yt-page-data-updated', 'popstate'].forEach(function (type) {
            window.addEventListener(type, function () {
                setTimeout(tick, 50);
                setTimeout(endNavFade, type === 'popstate' ? 250 : 60);
            });
        });
        ['yt-navigate-start', 'state-navigatestart'].forEach(function (type) {
            window.addEventListener(type, markNavigationStart);
        });
        setTimeout(heartbeat, HEARTBEAT_MS);
    }


    // ---------------------------------------------------------------------------------------
    // 6. Pull-down gesture (the app's pull-to-refresh, and pull-down-to-minimize on videos)
    // ---------------------------------------------------------------------------------------
    // The page keeps handling every touch (nothing is prevented); this only watches for a
    // vertical pull that starts at the top of the page (or, to minimize, on the video) and
    // reports its distance in CSS px. The app draws the indicator and decides what happens.
    var PULL_SLOP = 12;
    var PULL_TOP_BARS = 'ytm-mobile-topbar-renderer, #header-bar, ytmusic-nav-bar, header';
    var PULL_VIDEO_AREA = '#player-container-id, #player, #movie_player, .html5-video-player, video';
    var pull = null;
    var pullFrame = 0;

    function pullMode() {
        if (config.pip) return 'off';
        return config.pull === 'refresh' || config.pull === 'minimize' ? config.pull : 'off';
    }

    function pageAtTop() {
        var se = document.scrollingElement || document.documentElement;
        return (window.scrollY || window.pageYOffset || 0) <= 0 && (!se || se.scrollTop <= 0);
    }

    // Inside a box that scrolls on its own and is not at its top (a list in a sheet, etc.).
    function insideScrolledBox(el) {
        for (var n = el; n && n.nodeType === 1 && n !== document.body && n !== document.documentElement; n = n.parentElement) {
            if (n.scrollTop > 0 && n.scrollHeight > n.clientHeight) {
                var oy = getComputedStyle(n).overflowY;
                if (oy === 'auto' || oy === 'scroll') return true;
            }
        }
        return false;
    }

    function fixedAncestor(el) {
        for (var n = el; n && n.nodeType === 1 && n !== document.body; n = n.parentElement) {
            if (getComputedStyle(n).position === 'fixed') return n;
        }
        return null;
    }

    function pullStartsAt(target, mode) {
        if (!target || target.nodeType !== 1 || !target.closest) return false;
        if (document.fullscreenElement || document.webkitFullscreenElement) return false;
        var onVideo = !!target.closest(PULL_VIDEO_AREA);
        // A pull that starts on the video: the app takes it natively (config.nativePull), so the
        // page reports nothing for it.
        if (mode === 'minimize' && onVideo) return !config.nativePull;
        if (mode === 'refresh' && onVideo) return false;
        if (!pageAtTop() || insideScrolledBox(target)) return false;
        // Dialogs, sheets and YouTube Music's player page are fixed on top of the page: their own
        // gestures win. The top bars are fixed too but a pull may start there.
        var fixed = fixedAncestor(target);
        return !fixed || !!(fixed.matches && fixed.matches(PULL_TOP_BARS));
    }

    // A pull that starts below the video on a video page (page at its top) opens the video full
    // screen, upright: as in the YouTube app, the video sits in the middle of a black screen. The
    // app keeps the screen upright for it (onUprightFullscreen). YouTube's own full-screen button
    // is pressed inside the touch, so the page may go full screen.
    var FULLSCREEN_PULL = 60;
    function enterUprightFullscreen() {
        if (document.fullscreenElement || document.webkitFullscreenElement) return;
        // The app's own player shows this video: this page's player has no streams, so its full
        // screen would show only its error over the native picture (the app refuses it too).
        if (nativeShown()) return;
        report('onUprightFullscreen', '');
        var button = document.querySelector('button.fullscreen-icon');
        if (button) { button.click(); return; }
        var el = document.getElementById('player-container-id') || document.getElementById('movie_player');
        try { if (el && el.requestFullscreen) el.requestFullscreen(); } catch (e) {}
    }

    function endPull(cancelled) {
        var p = pull;
        pull = null;
        if (!p || !p.active) return;
        if (p.kind === 'fullscreen') {
            if (!cancelled && p.distance >= FULLSCREEN_PULL) enterUprightFullscreen();
            return;
        }
        report('onPullEnd', JSON.stringify({
            mode: p.mode,
            distance: Math.round(p.distance || 0),
            velocity: Math.round((p.vy || 0) * 1000) / 1000,
            cancelled: !!cancelled
        }));
    }

    window.addEventListener('touchstart', function (e) {
        if (pull) endPull(true);
        var mode = pullMode();
        if (mode === 'off' || !e.touches || e.touches.length !== 1) return;
        if (!pullStartsAt(e.target, mode)) return;
        var t = e.touches[0];
        var belowVideo = mode === 'minimize' && !isMusicSite() && !(e.target.closest && e.target.closest(PULL_VIDEO_AREA)) &&
            document.documentElement.classList.contains('ss-watch');
        // The app takes such a swipe itself when the page agrees for this touch (a video page at
        // its top, no YouTube panel or dialog under the finger: pullStartsAt).
        if (belowVideo && config.nativePull && !nativeShown()) report('onUprightCandidate', '');
        pull = { mode: mode, kind: belowVideo ? 'fullscreen' : mode, x0: t.clientX, y0: t.clientY, startY: 0, active: false,
            distance: 0, lastY: t.clientY, lastT: Date.now(), vy: 0 };
    }, { capture: true, passive: true });

    window.addEventListener('touchmove', function (e) {
        if (!pull) return;
        if (!e.touches || e.touches.length !== 1) { endPull(true); return; }
        var t = e.touches[0];
        var dx = t.clientX - pull.x0;
        var dy = t.clientY - pull.y0;
        if (!pull.active) {
            // Decide once: sideways or upwards is not a pull.
            if (Math.abs(dx) > PULL_SLOP && Math.abs(dx) >= Math.abs(dy)) { pull = null; return; }
            if (dy < -PULL_SLOP) { pull = null; return; }
            if (dy <= PULL_SLOP || dy < Math.abs(dx) * 1.3) return;
            if (pull.mode === 'refresh' && !pageAtTop()) { pull = null; return; }
            pull.active = true;
            pull.startY = t.clientY;
        }
        var now = Date.now();
        var dt = now - pull.lastT;
        if (dt > 0) pull.vy = 0.7 * ((t.clientY - pull.lastY) / dt) + 0.3 * pull.vy;
        pull.lastY = t.clientY;
        pull.lastT = now;
        pull.distance = Math.max(0, t.clientY - pull.startY);
        if (!pullFrame) {
            pullFrame = requestAnimationFrame(function () {
                pullFrame = 0;
                if (pull && pull.active && pull.kind !== 'fullscreen') report('onPull', pull.mode + ':' + Math.round(pull.distance));
            });
        }
    }, { capture: true, passive: true });

    window.addEventListener('touchend', function () { endPull(false); }, { capture: true, passive: true });
    window.addEventListener('touchcancel', function () { endPull(true); }, { capture: true, passive: true });

    // ---------------------------------------------------------------------------------------
    // 7. Subscribe buttons: subscriptions are kept by the app (there is no Google account)
    // ---------------------------------------------------------------------------------------
    // A tap on YouTube's Subscribe button (video page, channel page, channel rows) goes to the
    // app instead of YouTube's sign-in prompt, and buttons show the app's subscribed state.
    var SUBSCRIBE_TEXT = /^subscribed?\b/i;
    var SUBSCRIBE_ARIA = /^(un)?subscribed?\b/i;
    var SUBSCRIBE_HOSTS = 'ytm-subscribe-button-renderer, yt-subscribe-button-view-model, ' +
        'ytmusic-subscribe-button-renderer, [class*="subscribe-button"]';
    var CHANNEL_LINK = 'a[href^="/channel/UC"], a[href^="/@"], a[href*="youtube.com/channel/UC"], a[href*="youtube.com/@"]';
    var CHANNEL_ITEM = 'ytm-compact-channel-renderer, ytm-channel-renderer, ytm-rich-item-renderer, ' +
        'ytm-video-with-context-renderer, ytmusic-responsive-list-item-renderer, ytmusic-two-row-item-renderer, ' +
        'ytm-slim-owner-renderer, ytm-video-owner-renderer';
    // Where Subscribe buttons are looked for to show their state (each heartbeat, on screen).
    var SUBSCRIBE_SCAN = (SUBSCRIBE_HOSTS + ', ytm-slim-owner-renderer, ytm-video-owner-renderer, ' +
        'ytm-c4-tabbed-header-renderer, ytm-page-header-renderer, ytm-compact-channel-renderer, ytm-channel-renderer')
        .split(', ').map(function (h) { return h + ' button, ' + h + ' [role="button"]'; }).join(', ') +
        ', button[aria-label^="Subscribe"], button[aria-label^="Unsubscribe"]';
    var SUBSCRIBED_CSS = '[data-ss-sub="1"] { background: rgba(127,127,127,0.28) !important; color: inherit !important; }';
    var subCache = {};
    var lastSubscribeTap = 0;

    function channelPath(href) {
        try {
            var u = new URL(href, location.href);
            var m = u.pathname.match(/^\/(channel\/UC[A-Za-z0-9_-]{22}|@[^\/?#]+)/);
            return m ? '/' + m[1] : '';
        } catch (e) {
            return '';
        }
    }

    function idFromPath(path) {
        var m = /^\/channel\/(UC[A-Za-z0-9_-]{22})$/.exec(path || '');
        return m ? m[1] : '';
    }

    function subscribeButtonFor(target) {
        var el = target && target.closest && target.closest('button, [role="button"], yt-button-shape');
        if (!el) return null;
        var text = (el.textContent || '').replace(/\s+/g, ' ').trim();
        var aria = (el.getAttribute('aria-label') || '').trim();
        var textMatch = text.length <= 40 && SUBSCRIBE_TEXT.test(text);
        if (!textMatch && !SUBSCRIBE_ARIA.test(aria)) return null;
        // Outside YouTube's subscribe components only a plain "Subscribe" / "Subscribed" label.
        if (!el.closest(SUBSCRIBE_HOSTS) && !(text.length <= 24 && textMatch)) return null;
        return el;
    }

    // The channel's name in a card or row: the text of one of its channel links, else a heading
    // (the avatar link has no text). A link that holds the card's whole text block (m.youtube's
    // search results, December 2026: the name's <h4>, then "@handle" and "15.2M subscribers",
    // which together read "NASA@NASA15.2M subscribers") gives only its heading.
    var CHANNEL_NAME_HEAD = 'h1, h2, h3, h4, [role="heading"], [class*="headline" i], [class*="title" i]';
    function channelNameIn(item, btn) {
        var clean = function (t) { return (t || '').replace(/\s+/g, ' ').trim(); };
        var links = item.querySelectorAll(CHANNEL_LINK);
        for (var i = 0; i < links.length; i++) {
            if (btn.contains(links[i])) continue;
            var head = links[i].querySelector(CHANNEL_NAME_HEAD);
            var t = clean(head && head.textContent) || clean(links[i].textContent) || clean(links[i].getAttribute('aria-label'));
            if (t && t.charAt(0) !== '@') return t.slice(0, 80);
        }
        var heads = item.querySelectorAll('h1, h2, h3, h4, [role="heading"], [class*="headline"], [class*="title"]');
        for (var j = 0; j < heads.length; j++) {
            if (btn.contains(heads[j])) continue;
            var h = clean(heads[j].textContent);
            if (h && h.length <= 80) return h;
        }
        return '';
    }

    function channelFromInitialData() {
        try {
            var d = window.ytInitialData;
            if (typeof d === 'string') d = JSON.parse(d);
            var m = d && d.metadata && d.metadata.channelMetadataRenderer;
            if (m && m.externalId) return { id: String(m.externalId), name: String(m.title || '') };
        } catch (e) {}
        return null;
    }

    var LIST_ITEM = 'ytm-compact-channel-renderer, ytm-channel-renderer, ytm-rich-item-renderer, ' +
        'ytm-video-with-context-renderer, ytmusic-responsive-list-item-renderer, ytmusic-two-row-item-renderer';

    function channelForButton(btn) {
        var inListItem = !!btn.closest(LIST_ITEM);
        // Video page (and YouTube Music's player page): the current video's channel, from the
        // player response (exact id).
        // A Short's player response may have come several Shorts ago (the next one is fetched
        // ahead): it is looked up by the Short's id (detailsFor).
        var onVideo = location.pathname === '/watch' || /^\/shorts\//.test(location.pathname);
        var shown = location.hostname === 'music.youtube.com' ? details : detailsFor(currentVideoId());
        if (!isBrowsePage() && onVideo && !inListItem && shown && shown.channelId) {
            return { id: shown.channelId, path: '/channel/' + shown.channelId, name: shown.author };
        }
        // A channel card, row or owner line with its own link (search results, lists, video page).
        var item = btn.closest(CHANNEL_ITEM);
        var link = item && item.querySelector(CHANNEL_LINK);
        if (link) {
            var lp = channelPath(link.getAttribute('href'));
            if (lp) return { id: idFromPath(lp), path: lp, name: channelNameIn(item, btn) };
        }
        // Channel page (also a YouTube Music artist page, whatever is playing).
        var here = channelPath(location.href);
        if (here) {
            var known = pageChannel && (pageChannel.path === here || '/channel/' + pageChannel.id === here) ? pageChannel : null;
            if (!known) known = channelFromInitialData();
            return {
                id: (known && known.id) || idFromPath(here),
                path: here,
                name: (known && known.name) || (document.title || '').replace(/ - YouTube( Music)?$/, '')
            };
        }
        // Anywhere else (e.g. a Short's overlay): the nearest channel link around the button.
        var box = btn.parentElement;
        // (m.youtube's subscribe button sits about 8 levels below the row with the avatar link.)
        for (var depth = 0; box && box !== document.body && depth < 12; depth++, box = box.parentElement) {
            var near = box.querySelector(CHANNEL_LINK);
            var np = near && channelPath(near.getAttribute('href'));
            if (np) return { id: idFromPath(np), path: np, name: channelNameIn(box, btn) };
        }
        return null;
    }

    function subscribedState(ch) {
        var key = ch.id || ch.path;
        if (!key || !bridge || typeof bridge.isSubscribed !== 'function') return null;
        var cached = subCache[key];
        if (cached && Date.now() - cached.at < 4000) return cached.value;
        var value = null;
        try { value = !!bridge.isSubscribed(JSON.stringify({ id: ch.id || '', path: ch.path || '' })); } catch (e) {}
        subCache[key] = { value: value, at: Date.now() };
        return value;
    }

    function showSubscribed(btn, subscribed) {
        var walker = document.createTreeWalker(btn, NodeFilter.SHOW_TEXT, null);
        var node;
        while ((node = walker.nextNode())) {
            var v = node.nodeValue || '';
            if (SUBSCRIBE_TEXT.test(v.trim())) {
                var label = subscribed ? 'Subscribed' : 'Subscribe';
                var next = v.replace(/subscribed?/i, label);
                if (next !== v) node.nodeValue = next;
                break;
            }
        }
        var flag = subscribed ? '1' : '0';
        if (btn.getAttribute('data-ss-sub') !== flag) btn.setAttribute('data-ss-sub', flag);
    }

    function markSubscribeButtons() {
        if (!document.body) return;
        ensureStyle('streamshield-subscribe', SUBSCRIBED_CSS, true);
        var list = document.querySelectorAll(SUBSCRIBE_SCAN);
        for (var i = 0; i < list.length && i < 12; i++) {
            var btn = subscribeButtonFor(list[i]);
            if (!btn) continue;
            var ch = channelForButton(btn);
            if (!ch) continue;
            var state = subscribedState(ch);
            if (state !== null) showSubscribed(btn, state);
        }
    }

    // The Shorts tab: a swipe may start on these buttons, so touches and pointers reach the page
    // (YouTube's carousel follows them); YouTube's own buttons act on the click, stopped here.
    function swipeMayStartHere(e) {
        return isShortsRole() && /^(touch|pointer)/.test(e.type);
    }

    function onSubscribeEvent(e) {
        if (swipeMayStartHere(e)) return;
        var btn = subscribeButtonFor(e.target);
        if (!btn) return;
        // YouTube's own handlers (they open its sign-in prompt) never see this tap.
        e.stopImmediatePropagation();
        if (e.type !== 'click') return;
        e.preventDefault();
        if (Date.now() - lastSubscribeTap < 600) return;
        lastSubscribeTap = Date.now();
        var ch = channelForButton(btn) || { id: '', path: '', name: '' };
        subCache = {};
        try {
            // For logcat when a channel cannot be identified: the button's surroundings.
            var trail = [];
            for (var n = btn, d = 0; n && n !== document.body && d < 8; n = n.parentElement, d++) {
                trail.push(n.tagName.toLowerCase() + (n.className && typeof n.className === 'string' ? '.' + n.className.trim().split(/\s+/)[0] : ''));
            }
            console.info('[StreamShield] subscribe tap ' + JSON.stringify(ch) + ' in ' + trail.join(' < '));
        } catch (err) {}
        report('onSubscribeTap', JSON.stringify({ id: ch.id || '', path: ch.path || '', name: ch.name || '' }));
    }

    ['pointerdown', 'pointerup', 'mousedown', 'mouseup', 'touchstart', 'touchend', 'click'].forEach(function (type) {
        window.addEventListener(type, onSubscribeEvent, true);
    });

    // ---------------------------------------------------------------------------------------
    // 9. Like / Dislike on a video page: kept by the app (there is no Google account)
    // ---------------------------------------------------------------------------------------
    // A tap on YouTube's Like or Dislike for the video (not a comment's) goes to the app instead
    // of YouTube's sign-in prompt, and the buttons show the app's state (aria-pressed, a filled
    // thumb: markVoteIcon).
    var LIKE_HOSTS = 'like-button-view-model, dislike-button-view-model, segmented-like-dislike-button-view-model, ' +
        'ytm-like-button-renderer, ytm-segmented-like-dislike-button-renderer, ytm-slim-video-action-bar-renderer';
    var LIKE_SCAN = LIKE_HOSTS.split(', ').map(function (h) { return h + ' button'; }).join(', ') +
        ', button[aria-label*="like this video" i]';
    var LIKE_LABEL = /^(i )?like this video\b|^like$/i;
    var DISLIKE_LABEL = /^(i )?dislike this video\b|^dislike$/i;
    // Comments (their Like stays YouTube's), also in the newer panels Shorts open (December 2026:
    // engagement-panel-view-model, comment-view-model); a label naming a comment is one too.
    var COMMENT_AREA = 'ytm-comment-renderer, ytm-comment-thread-renderer, ytm-comments-entry-point-header-renderer, ' +
        'ytm-engagement-panel-section-list-renderer, ytm-comment-action-buttons-renderer, ' +
        'engagement-panel-view-model, comment-view-model, ytm-comment-view-model, ytm-comment-thread-view-model';
    var COMMENT_LABEL = /\bcomment|\breply\b/i;
    // A video liked (or disliked) in the app: its button's icon is the filled thumb in the
    // button's own text colour (white on dark pages, #0F0F0F on light ones), no colour of its own
    // (the app is monochrome). YouTube's own paths are hidden only while the button is marked.
    var VOTE_FILL = 'ss-vote-fill';
    var VOTE_SVG = 'ss-vote-svg';
    var LIKED_CSS = [
        '.' + VOTE_FILL + ' { display: none; }',
        '[data-ss-like="1"] svg.' + VOTE_SVG + ' > :not(.' + VOTE_FILL + ') { display: none !important; }',
        '[data-ss-like="1"] svg.' + VOTE_SVG + ' > .' + VOTE_FILL + ' { display: inline !important; }',
        '.' + VOTE_FILL + ' path { fill: currentColor !important; stroke: none !important; }'
    ].join('\n');
    var likeCache = { id: '', value: null, at: 0 };
    var lastLikeTap = 0;

    function likeKindOf(btn) {
        var label = (btn.getAttribute('aria-label') || btn.getAttribute('title') || '').trim();
        if (DISLIKE_LABEL.test(label)) return 'dislike';
        if (LIKE_LABEL.test(label)) return 'like';
        // Unlabelled buttons inside YouTube's own like / dislike components.
        if (btn.closest('dislike-button-view-model')) return 'dislike';
        if (btn.closest('like-button-view-model')) return 'like';
        return '';
    }

    function likeButtonFor(target) {
        if (isBrowsePage()) return null;
        if (isMusicSite()) return musicLikeButtonFor(target);
        if (!isMobileYouTube) return null;
        if (location.pathname !== '/watch' && !/^\/shorts\//.test(location.pathname)) return null;
        var btn = target && target.closest && target.closest('button, [role="button"]');
        if (!btn || btn.closest(COMMENT_AREA)) return null;
        var label = (btn.getAttribute('aria-label') || '').trim();
        if (COMMENT_LABEL.test(label)) return null;
        var kind = likeKindOf(btn);
        if (!kind) return null;
        if (!/this video/i.test(label) && !btn.closest(LIKE_HOSTS)) return null;
        return { btn: btn, kind: kind };
    }

    /** 'like', 'dislike', '' (neither) or null (unknown) for the video, from the app. */
    function likeState(videoId) {
        if (!videoId || !bridge || typeof bridge.likeState !== 'function') return null;
        if (likeCache.id === videoId && Date.now() - likeCache.at < 4000) return likeCache.value;
        var value = null;
        try { value = String(bridge.likeState(videoId) || ''); } catch (e) {}
        likeCache = { id: videoId, value: value, at: Date.now() };
        return value;
    }

    // ---- YouTube Music: Like on the song screen ----------------------------------------------
    // YouTube Music's website draws no thumbs on a phone: the Like / Dislike of its player bar
    // (ytmusic-like-button-renderer) are display:none in its mobile layout, and the song screen
    // (ytmusic-player-controls: title, artist, seek bar, buttons) has none (live site,
    // 2026-12-25; signed out, its Like would only ask to sign in). So the song screen gets the
    // app's own thumb at the end of the title and artist, where the YouTube Music app had it. A
    // tap goes to the app (onLikeTap, kind 'like': Library > Liked videos and the Music tab's
    // Liked songs), and the thumb is filled while the song is liked, as YouTube Music fills its
    // own. No thumbs-down: songs are not disliked (the owner's choice, 25 Dec 2026). Should a
    // layout show YouTube Music's own Like, its taps go to the app too (a filled thumb shows the
    // state), and its Dislike is hidden: in every layout, with or without the song screen's row (a wide
    // window or a tablet may draw the player bar's thumbs and no song screen). Its answers also
    // carry m.youtube's like / dislike components (playerOverlays' videoActionBar,
    // segmentedLikeDislikeButtonViewModel; not drawn on a phone, 2026-12-25): treated the same.
    var MUSIC_LIKE_ID = 'ss-music-like';
    var MUSIC_LIKE_ROW = 'ytmusic-player-page ytmusic-player-controls .content-info-wrapper';
    var MUSIC_OWN_LIKE = 'ytmusic-player-bar ytmusic-like-button-renderer #button-shape-like button, ' +
        'ytmusic-player-page like-button-view-model button, ytmusic-player-bar like-button-view-model button';
    var MUSIC_LIKE_CSS = [
        // Room for the thumb at the end of the row: the title and artist stop before it.
        '.ss-music-like-row { position: relative !important; padding-inline-end: 40px !important; box-sizing: border-box !important; }',
        // A 48 px touch target whose 24 px icon ends where the seek bar ends.
        '#' + MUSIC_LIKE_ID + ' { position: absolute; inset-inline-end: -12px; top: 50%; transform: translateY(-50%); ' +
        'width: 48px; height: 48px; margin: 0; padding: 12px; border: 0; border-radius: 50%; box-sizing: border-box; ' +
        'background: transparent; color: var(--ytmusic-text-primary, #fff); cursor: pointer; outline: none; ' +
        '-webkit-tap-highlight-color: transparent; }',
        '#' + MUSIC_LIKE_ID + ':active { background: rgba(255, 255, 255, 0.12); }',
        '#' + MUSIC_LIKE_ID + ' svg { display: block; width: 24px; height: 24px; pointer-events: none; }',
        'ytmusic-like-button-renderer #button-shape-dislike, dislike-button-view-model { display: none !important; }'
    ].join('\n');

    function musicLikeButtonFor(target) {
        if (!isPlayerRole() || !target || !target.closest) return null;
        var btn = target.closest('#' + MUSIC_LIKE_ID) || target.closest(MUSIC_OWN_LIKE);
        return btn ? { btn: btn, kind: 'like' } : null;
    }

    function musicLikeButton() {
        var btn = document.createElement('button');
        btn.id = MUSIC_LIKE_ID;
        btn.type = 'button';
        btn.setAttribute('aria-label', 'Like');
        // Built with DOM calls: YouTube's pages enforce Trusted Types (no innerHTML).
        var svg = document.createElementNS(SVG_NS, 'svg');
        svg.setAttribute('viewBox', '0 0 24 24');
        svg.setAttribute('aria-hidden', 'true');
        var path = document.createElementNS(SVG_NS, 'path');
        path.setAttribute('fill', 'currentColor');
        svg.appendChild(path);
        btn.appendChild(svg);
        return btn;
    }

    /** The song screen's thumb (put in, or brought up to date with the app's like), and YouTube Music's own Like. */
    function markMusicLike() {
        if (!isMusicSite() || !isPlayerRole() || !document.body) return;
        // YouTube Music's Dislike stays hidden in every layout, also where there is no song screen.
        ensureStyle('streamshield-music-like', MUSIC_LIKE_CSS, true);
        var row = document.querySelector(MUSIC_LIKE_ROW);
        var own = document.querySelectorAll(MUSIC_OWN_LIKE);
        if (!row && !own.length) return;
        var id = playingVideoId();
        var state = id ? likeState(id) : null;
        if (state === null) return;
        var on = state === 'like';
        if (own.length) ensureStyle('streamshield-like', LIKED_CSS, true);
        for (var i = 0; i < own.length && i < 4; i++) {
            if (own[i].getAttribute('data-ss-like') !== (on ? '1' : '0')) own[i].setAttribute('data-ss-like', on ? '1' : '0');
            if (own[i].getAttribute('aria-pressed') !== String(on)) own[i].setAttribute('aria-pressed', String(on));
            markVoteIcon(own[i], 'like', on);
        }
        if (!row) return;
        var btn = document.getElementById(MUSIC_LIKE_ID);
        if (!btn || btn.parentNode !== row) {
            if (btn) btn.remove();
            btn = musicLikeButton();
            row.appendChild(btn);
        }
        if (!row.classList.contains('ss-music-like-row')) row.classList.add('ss-music-like-row');
        if (btn.getAttribute('aria-pressed') !== String(on)) btn.setAttribute('aria-pressed', String(on));
        if (btn.getAttribute('data-ss-for') !== id) btn.setAttribute('data-ss-for', id);
        setIconPath(btn, on ? THUMB_UP_ON : THUMB_UP);
    }
    internals.musicLike = function () {
        var b = document.getElementById(MUSIC_LIKE_ID);
        return { menuItemsDropped: likedSongsItemsDropped, shown: !!b, pressed: b ? b.getAttribute('aria-pressed') : null,
            song: b ? b.getAttribute('data-ss-for') : null };
    };

    // ---- YouTube Music: "Save to playlist", and the app's songs in its queue ------------------
    // "Save to playlist" in YouTube Music's song menus (the song screen's ⋮, the songs of Up next,
    // search results, albums) asks to sign in. A tap on it goes to the app instead: its own
    // playlist sheet opens with the app's YouTube Music playlists (onSaveVideo, with the song as
    // JSON: id, title, artist, channelId, dur), and YouTube Music's menu closes. The item is found
    // by its icon (ADD_TO_PLAYLIST, in the element's data), the song by the mark the answer walk
    // put on it (tidyMusicMenu: `ssSong`), else by the menu's own Play next / Start mix items.
    // An album's or a playlist's Save (no single song) is left to YouTube Music.
    var MUSIC_SAVE_TAG = 'YTMUSIC-MENU-NAVIGATION-ITEM-RENDERER';
    var lastMusicSave = 0;
    var musicSaves = 0;

    function rendererData(el) {
        if (!el) return null;
        var d = el.data || (el.__data && el.__data.data);
        return d && typeof d === 'object' ? d : null;
    }

    function musicSaveItemAt(e) {
        if (!isMusicSite() || isShortsRole()) return null;
        var path = typeof e.composedPath === 'function' ? e.composedPath() : [];
        if (!path.length) {
            for (var n = e.target; n && n !== document; n = n.parentNode) path.push(n);
        }
        for (var i = 0; i < path.length && i < 16; i++) {
            var el = path[i];
            if (!el || el.nodeType !== 1 || el.tagName !== MUSIC_SAVE_TAG) continue;
            var data = rendererData(el);
            if (!data || !data.icon || data.icon.iconType !== 'ADD_TO_PLAYLIST') return null;
            return musicSaveSongOf(el, data) ? el : null;
        }
        return null;
    }

    function musicSaveSongOf(el, data) {
        var song = data.ssSong;
        if (!song || !song.id) {
            // Copied without the mark: the song from the menu's other items.
            var items = [];
            var box = el.parentNode;
            for (var c = box ? box.firstElementChild : null; c; c = c.nextElementSibling) {
                var d = rendererData(c);
                if (d) items.push(c.tagName === 'YTMUSIC-MENU-SERVICE-ITEM-RENDERER' ? { menuServiceItemRenderer: d } : { menuNavigationItemRenderer: d });
            }
            song = songOfMenuItems(items);
        }
        if (!song) return null;
        var copy = { id: song.id, title: song.title || '', artist: song.artist || '', channelId: song.channelId || '', dur: song.dur || 0 };
        // The song screen's own ⋮ has no row: the song playing, from its player response.
        var known = detailsFor(copy.id);
        if (known) {
            if (!copy.title) copy.title = known.title;
            if (!copy.artist) copy.artist = known.author;
            if (!copy.channelId) copy.channelId = known.channelId;
            if (!copy.dur) copy.dur = known.lengthSeconds;
        }
        return copy;
    }

    function closeMusicPopup(item) {
        var dropdown = item.closest ? item.closest('tp-yt-iron-dropdown') : null;
        try {
            if (dropdown && typeof dropdown.close === 'function') { dropdown.close(); return; }
        } catch (e) {}
        try {
            pressEscape();
        } catch (e) {}
    }

    ['pointerdown', 'pointerup', 'mousedown', 'mouseup', 'touchstart', 'touchend', 'click'].forEach(function (type) {
        window.addEventListener(type, function (e) {
            if (!isMusicSite()) return;
            var item = musicSaveItemAt(e);
            if (!item) return;
            e.stopImmediatePropagation();
            if (e.type !== 'click') return;
            e.preventDefault();
            if (Date.now() - lastMusicSave < 600) return;
            lastMusicSave = Date.now();
            var song = musicSaveSongOf(item, rendererData(item));
            if (!song) return;
            musicSaves++;
            report('onSaveVideo', JSON.stringify(song));
            closeMusicPopup(item);
        }, true);
    });

    // The app's songs into YouTube Music's own queue (musicQueueAdd in the API below): a hidden
    // ytmusic-menu-service-item-renderer given a queueAddEndpoint and clicked runs YouTube Music's
    // own Play next / Add to queue (its handleQueueAddEndpoint asks /music/get_queue and inserts
    // the songs in order; research 2026-12-25). Requests are kept in order and done one at a time
    // (each waits until the queue grew, or QUEUE_CHECK_MS, before the next is clicked). [after]:
    // only once that song plays here and its queue holds it, then QUEUE_SETTLE_MS later (an add
    // sent right after an open is wiped when the open's queue arrives); it does not hold back the
    // requests behind it, and a newer one with [after] (a new Play's rest) replaces it. One song
    // YouTube does not know makes get_queue answer 404 and add nothing: if the queue does not grow,
    // the app is told (onMusicQueueFailed), except on an empty queue with [openIfEmpty], where the
    // first song opens instead (YouTube Music opens it itself when the add works there).
    var QUEUE_ADD_WAIT_MS = 30000;
    var QUEUE_SETTLE_MS = 1200;
    var QUEUE_CHECK_MS = 10000;
    var QUEUE_POLL_MS = 250;
    var queueAdds = [];
    var queueAddBusy = null;
    var queueAddTimer = 0;
    var queueAddStats = { asked: 0, added: 0, failed: 0, expired: 0, opened: 0, replaced: 0, last: '' };

    function ytmQueue() {
        try {
            var app = document.querySelector('ytmusic-app');
            var state = app && typeof app.getState === 'function' ? app.getState() : null;
            var q = state && state.queue;
            return q && Array.isArray(q.items) ? q : null;
        } catch (e) {
            return null;
        }
    }

    function ytmQueueIds(q) {
        var ids = [];
        for (var i = 0; q && i < q.items.length; i++) ids.push(queueItemId(queueItem(q.items[i])));
        return ids;
    }

    function clickQueueAdd(ids, at) {
        var targets = ids.map(function (v) {
            var t = { videoId: v };
            if (ids.length === 1) t.onEmptyQueue = { watchEndpoint: { videoId: v } };
            return t;
        });
        var endpoint = { queueAddEndpoint: { queueInsertPosition: at === 'end' ? 'INSERT_AT_END' : 'INSERT_AFTER_CURRENT_VIDEO' } };
        if (targets.length === 1) endpoint.queueAddEndpoint.queueTarget = targets[0];
        else endpoint.queueAddEndpoint.queueTargets = targets;
        var el = document.createElement('ytmusic-menu-service-item-renderer');
        el.hidden = true;
        el.style.display = 'none';
        el.setAttribute('data-ss-queue-add', '1');
        document.body.appendChild(el);
        el.data = { text: { runs: [{ text: '' }] }, serviceEndpoint: endpoint };
        el.click();
        return el;
    }

    function openMusicSong(id) {
        var app = document.querySelector('ytmusic-app');
        if (!app) return;
        userPaused = false;
        app.dispatchEvent(new CustomEvent('yt-navigate', {
            bubbles: true, composed: true, detail: { endpoint: { watchEndpoint: { videoId: id } } }
        }));
    }

    function scheduleQueueAdd(ms) {
        if (queueAddTimer) clearTimeout(queueAddTimer);
        queueAddTimer = setTimeout(tryQueueAdd, ms);
    }

    // The request [p] was clicked with [before] songs in the queue: done once the queue grew,
    // failed if it has not after QUEUE_CHECK_MS (get_queue refused, or no answer).
    function watchQueueAdd(p, before, startedAt, el) {
        var after = ytmQueue();
        if (after && after.items.length > before) {
            queueAddStats.added++;
            queueAddStats.last = 'added ' + (after.items.length - before);
        } else if (Date.now() - startedAt < QUEUE_CHECK_MS) {
            setTimeout(function () { watchQueueAdd(p, before, startedAt, el); }, QUEUE_POLL_MS);
            return;
        } else {
            queueAddStats.failed++;
            queueAddStats.last = 'not added';
            if (before === 0 && p.openIfEmpty && p.ids.length) {
                queueAddStats.opened++;
                openMusicSong(p.ids[0]);
            } else {
                report('onMusicQueueFailed', JSON.stringify({ n: p.ids.length, at: p.at, rest: !!p.after }));
            }
        }
        // The hidden item goes once its add is settled (YouTube Music's handler is done with it).
        try { if (el) el.remove(); } catch (e) {}
        if (queueAddBusy === p) queueAddBusy = null;
        scheduleQueueAdd(0);
    }

    function tryQueueAdd() {
        queueAddTimer = 0;
        if (queueAddBusy || !queueAdds.length) return;
        var now = Date.now();
        queueAdds = queueAdds.filter(function (p) {
            if (now <= p.until) return true;
            queueAddStats.expired++;
            queueAddStats.last = 'expired';
            return false;
        });
        if (!queueAdds.length) return;
        // YouTube Music defines its menu item once its app has started (a page just loaded).
        if (typeof customElements !== 'undefined' && !customElements.get('ytmusic-menu-service-item-renderer')) {
            scheduleQueueAdd(300);
            return;
        }
        var q = ytmQueue();
        var ids = null;
        var pick = -1;
        for (var i = 0; i < queueAdds.length && pick < 0; i++) {
            var w = queueAdds[i];
            if (!w.after) { pick = i; break; }
            if (!ids) ids = ytmQueueIds(q);
            if (currentVideoId() !== w.after || ids.indexOf(w.after) === -1) { w.readyAt = 0; continue; }
            if (!w.readyAt) w.readyAt = now;
            if (now - w.readyAt >= QUEUE_SETTLE_MS) pick = i;
        }
        if (pick < 0) { scheduleQueueAdd(300); return; }
        var p = queueAdds.splice(pick, 1)[0];
        queueAddBusy = p;
        var before = q ? q.items.length : 0;
        var el = null;
        try { el = clickQueueAdd(p.ids, p.at); } catch (e) {}
        setTimeout(function () { watchQueueAdd(p, before, now, el); }, QUEUE_POLL_MS);
    }

    function musicQueueAdd(json) {
        if (!isMusicSite() || isBrowsePage() || isShortsRole()) return 'no';
        var req;
        try { req = typeof json === 'string' ? JSON.parse(json) : json; } catch (e) { return 'no'; }
        var ids = (req && Array.isArray(req.ids) ? req.ids : []).filter(function (v) { return VIDEO_ID_RE.test(String(v)); });
        // Songs for after an open may come before YouTube Music's app is there (a page loading).
        if (!ids.length || (!req.after && !document.querySelector('ytmusic-app'))) return 'no';
        queueAddStats.asked++;
        var p = {
            ids: ids.slice(0, 500), at: req.at === 'end' ? 'end' : 'next', after: VIDEO_ID_RE.test(String(req.after || '')) ? String(req.after) : '',
            openIfEmpty: req.openIfEmpty === true, until: Date.now() + QUEUE_ADD_WAIT_MS, readyAt: 0
        };
        if (p.after) {
            // A new Play's rest: an older list's rest that still waits is not added any more.
            queueAdds = queueAdds.filter(function (o) {
                if (!o.after) return true;
                queueAddStats.replaced++;
                return false;
            });
        }
        queueAdds.push(p);
        if (!queueAddBusy) tryQueueAdd();
        return 'ok';
    }

    internals.musicSave = function () {
        return { saves: musicSaves, marked: saveItemsMarked, reportsDropped: reportItemsDropped, queueSaveChipsDropped: queueSaveChipsDropped };
    };
    internals.musicQueue = function () {
        var q = ytmQueue();
        var waiting = 0;
        queueAdds.forEach(function (p) { waiting += p.ids.length; });
        return { stats: queueAddStats, pending: waiting, requests: queueAdds.length, busy: !!queueAddBusy, queue: ytmQueueIds(q) };
    };
    internals.setQueueTimes = function (settle, check, poll) {
        QUEUE_SETTLE_MS = settle;
        QUEUE_CHECK_MS = check;
        if (poll) QUEUE_POLL_MS = poll;
    };

    // ---- Ask about this video (the app's optional AI feature: config.ask) --------------------
    // As in the YouTube app (December 2026): an icon-only ✦ in the row under the video, right
    // after Share. It is a copy of the page's Share button (so it sits like its neighbours)
    // with the app's own four-point sparkle, on regular video pages only (not Shorts, not a stream
    // that is live now, not YouTube Music), and only while the feature is on: off, it is removed.
    // A tap opens the app's Ask sheet (onAsk). The same path is the app's ✦ (ASK_SPARKLE_PATH in
    // ui/components/Sparkle.kt; a unit test keeps them equal).
    var ASK_ID = 'ss-ask-button';
    var ASK_ICON = 'M12 2Q13 11 22 12Q13 13 12 22Q11 13 2 12Q11 11 12 2Z';

    // Its look (the owner's choices, December 2026; monochrome since 26 Dec 2026, as the app):
    // - the star is filled with the plain text colour, like the app's ✦ (FlareSparkle) and the
    //   other icons: it was the logo's gradient, then the coral (#ss-ask-flare, built in
    //   markAskButton, stays; its five stops all name the same colour). The fill names
    //   currentColor as its fallback, and the stops are currentColor until this sheet styles
    //   them, so the star never disappears;
    // - a faint neutral disc of the same colour behind it (::before, under the icon in the
    //   isolated button), 8% on the cream and 12% on black, about YouTube's own grey button
    //   washes. 36 px, or 40 px (YouTube's own AI disc) when the button is that big (--ss-disc,
    //   from the Share button's box);
    // - the button keeps Share's exact box (the disc is absolutely placed, the rest are colours
    //   and transforms), so YouTube's row (compactify, below) sees no change;
    // - colours for the page's theme: #0f0f0f on the cream (the default), #f1f1f1 on black
    //   (html.ss-black), and a dark page not marked yet follows prefers-color-scheme (the
    //   WebView follows the app's theme);
    // - a press doubles the wash and shrinks the star a little: the copy has none of YouTube's
    //   own tap feedback (its listeners are not cloned);
    // - the entrance (ss-ask-pending, then ss-ask-intro) is explained at checkAskIntro.
    var ASK_LIGHT = '--ss-f1: #0f0f0f; --ss-f2: #0f0f0f; --ss-f3: #0f0f0f; --ss-f4: #0f0f0f; --ss-f5: #0f0f0f; --ss-wash: .08;';
    var ASK_DARK = '--ss-f1: #f1f1f1; --ss-f2: #f1f1f1; --ss-f3: #f1f1f1; --ss-f4: #f1f1f1; --ss-f5: #f1f1f1; --ss-wash: .12;';
    var ASK_EASE = 'cubic-bezier(.05, 0, 0, 1)';    // emphasized decelerate (Motion.kt)
    var ASK_CSS = [
        '#ss-ask-button { position: relative; isolation: isolate; ' + ASK_LIGHT + ' }',
        'html.ss-black #ss-ask-button { ' + ASK_DARK + ' }',
        '@media (prefers-color-scheme: dark) { html:not(.ss-cream) #ss-ask-button { ' + ASK_DARK + ' } }',
        '#ss-ask-flare stop:nth-child(1) { stop-color: var(--ss-f1); }',
        '#ss-ask-flare stop:nth-child(2) { stop-color: var(--ss-f2); }',
        '#ss-ask-flare stop:nth-child(3) { stop-color: var(--ss-f3); }',
        '#ss-ask-flare stop:nth-child(4) { stop-color: var(--ss-f4); }',
        '#ss-ask-flare stop:nth-child(5) { stop-color: var(--ss-f5); }',
        '#ss-ask-button svg path { fill: url(#ss-ask-flare) currentColor !important; }',
        '#ss-ask-button svg { transform-origin: 50% 50%; transition: transform 120ms, opacity 150ms; }',
        '#ss-ask-button::before { content: ""; position: absolute; left: 50%; top: 50%;',
        '  width: var(--ss-disc, 36px); height: var(--ss-disc, 36px);',
        '  margin: calc(var(--ss-disc, 36px) / -2) 0 0 calc(var(--ss-disc, 36px) / -2);',
        '  border-radius: 50%; pointer-events: none; z-index: -1; opacity: var(--ss-wash);',
        '  background: linear-gradient(90deg, var(--ss-f1), var(--ss-f2), var(--ss-f3), var(--ss-f4), var(--ss-f5));',
        '  transition: opacity 120ms; }',
        '#ss-ask-button:active::before { opacity: calc(var(--ss-wash) * 2); }',
        '#ss-ask-button:active svg { transform: scale(.88); }',
        '#ss-ask-button.ss-ask-pending svg, #ss-ask-button.ss-ask-pending::before { opacity: 0; }',
        // No transitions while it plays: one starting as the ✦ stops waiting would override the
        // entrance's opacity (a running transition wins over an animation).
        '#ss-ask-button.ss-ask-intro svg { animation: ss-ask-twinkle 640ms ' + ASK_EASE + ' both; transition: none; }',
        '#ss-ask-button.ss-ask-intro::before { animation: ss-ask-wash 420ms ' + ASK_EASE + ' both; transition: none; }',
        // Only the start and the overshoot are given: the end is the star's resting look.
        '@keyframes ss-ask-twinkle { 0% { transform: rotate(-90deg) scale(.5); opacity: 0; }',
        '  65% { transform: rotate(8deg) scale(1.12); opacity: 1; } }',
        '@keyframes ss-ask-wash { from { transform: scale(.4); opacity: 0; } }',
        // Android's "Remove animations": no entrance and no press movement (the press still shows).
        '@media (prefers-reduced-motion: reduce) {',
        '  #ss-ask-button.ss-ask-intro svg, #ss-ask-button.ss-ask-intro::before { animation: none !important; }',
        '  #ss-ask-button.ss-ask-pending svg { opacity: 1; }',
        '  #ss-ask-button.ss-ask-pending::before { opacity: var(--ss-wash); }',
        '  #ss-ask-button:active svg { transform: none; } }'
    ].join('\n');

    function askWanted() {
        if (!config.ask || !isMobileYouTube || isBrowsePage() || location.pathname !== '/watch') return false;
        var id = currentVideoId();
        var d = detailsFor(id);
        return !!id && !(d && d.isLive);
    }
    // YouTube fits this row to the space ("compactify"): it keeps the row transparent (its
    // "Unmeasured" class) until it has measured each of its own items, and a sixth item it does
    // not know left the row transparent for good (seen 2026-12-22). So the ✦ goes inside the Share
    // item, right after the Share button: the row keeps YouTube's own items. Should the row still
    // stay hidden with the ✦ in it (two checks in a row, not YouTube's brief measuring), the ✦ is
    // taken out and put back (YouTube measures again), at most ASK_REFITS times per video, then
    // it steps aside so YouTube's own buttons always show.
    var ASK_REFITS = 3;
    var askRefits = { id: '', count: 0, hiddenTicks: 0 };

    /** The row's Share item and button, which the ✦ joins; null if there is none (or its label is not English). */
    function askShareItem(row) {
        for (var i = 0; i < row.children.length; i++) {
            var b = row.children[i].querySelector && row.children[i].querySelector('button:not(#' + ASK_ID + ')');
            if (b && /share/i.test(b.getAttribute('aria-label') || '')) return { item: row.children[i], button: b };
        }
        return null;
    }

    function markAskButton() {
        var existing = document.getElementById(ASK_ID);
        if (!askWanted()) {
            if (existing) existing.remove();
            return;
        }
        var id = currentVideoId();
        if (askRefits.id !== id) askRefits = { id: id, count: 0, hiddenTicks: 0 };
        if (askRefits.count > ASK_REFITS) {
            if (existing) existing.remove();
            return;
        }
        var row = document.querySelector('.ytCompactifyVideoActionBarViewModelActionButtons');
        if (!row) return;
        var share = askShareItem(row);
        if (!share) return;
        var shareItem = share.item;
        var shareButton = share.button;
        if (existing && existing.parentNode === shareItem) {
            // Still in place: its entrance may be due (or, kept by YouTube for the next video, due again).
            startAskIntro(existing, id);
            if (getComputedStyle(row).opacity !== '0') { askRefits.hiddenTicks = 0; return; }
            if (++askRefits.hiddenTicks < 2) return;
            askRefits.hiddenTicks = 0;
            existing.remove();
            ++askRefits.count;
            return;   // put back at the next check, once YouTube has measured its own items
        }
        if (existing) existing.remove();
        var ask = shareButton.cloneNode(true);
        ask.id = ASK_ID;
        ask.setAttribute('aria-label', 'Ask');
        ask.setAttribute('title', '');
        // The row's items overlap by 7 px (YouTube's margin); the ✦ sits as one of them.
        ask.style.marginInlineStart = '-7px';
        ask.style.setProperty('--ss-disc', askDiscSize(shareButton) + 'px');
        var svg = ask.querySelector('svg');
        if (svg) {
            // YouTube's pages require Trusted Types: no innerHTML, the icon is built node by node.
            while (svg.firstChild) svg.removeChild(svg.firstChild);
            svg.setAttribute('viewBox', '0 0 24 24');
            // The logo's gradient, left to right over the star (a linearGradient's default
            // direction). Its colours come from ASK_CSS; until then the stops are the text colour.
            var defs = document.createElementNS(SVG_NS, 'defs');
            var flare = document.createElementNS(SVG_NS, 'linearGradient');
            flare.setAttribute('id', 'ss-ask-flare');
            for (var s = 0; s < 5; s++) {
                var stop = document.createElementNS(SVG_NS, 'stop');
                stop.setAttribute('offset', String(s / 4));
                stop.setAttribute('stop-color', 'currentColor');
                flare.appendChild(stop);
            }
            defs.appendChild(flare);
            svg.appendChild(defs);
            var path = document.createElementNS(SVG_NS, 'path');
            path.setAttribute('d', ASK_ICON);
            path.setAttribute('fill', 'url(#ss-ask-flare) currentColor');
            svg.appendChild(path);
        }
        ask.addEventListener('click', function (e) {
            e.preventDefault();
            e.stopPropagation();
            report('onAsk', currentVideoId());
        }, true);
        shareButton.parentNode.insertBefore(ask, shareButton.nextSibling);
        startAskIntro(ask, id);
    }

    /** The disc's size: YouTube's own AI disc (40 px) if the button has room, else 36 px or less. */
    function askDiscSize(button) {
        var box = button.getBoundingClientRect();
        var side = Math.min(box.width, box.height);
        if (!side) return 36;    // not laid out yet
        return side >= 40 ? 40 : Math.max(24, Math.min(36, Math.floor(side)));
    }

    // The ✦'s entrance: the star turns in from a quarter turn back (a four-point star looks the
    // same there) and grows past its size, 0.5 -> 1.12 -> 1, while the disc grows in; 640 ms,
    // decelerating. Once per video: a refit (the ✦ put in again) does not replay it. It must play
    // when the ✦ can first be seen, which is often not when it is put in: the app's opening
    // placeholder (the thumbnail) covers the whole page until the page reports the video's first
    // frame (`frame`), stays 350 ms more and then fades out in 260 ms (StreamShieldViewModel,
    // BrowserScreen), and YouTube keeps the row transparent while it measures it. So a new ✦
    // waits hidden (ss-ask-pending: the twinkle's own first frame, so nothing jumps) until the
    // row shows and the first frame was ASK_INTRO_AFTER_FRAME_MS ago. Checked from the heartbeat,
    // at the first frame, and every ASK_INTRO_CHECK_MS while waiting on screen. A ✦ whose video
    // shows no frame (paused before it started, failed) appears without the twinkle once it has
    // waited ASK_INTRO_WAIT_MS on screen (the placeholder is gone by then: at most 5 s). No
    // entrance when Android asks for less motion (prefers-reduced-motion).
    var ASK_INTRO_AFTER_FRAME_MS = 650;    // 350 + 260 ms and the report's way to the app: the placeholder is gone
    var ASK_INTRO_MS = 640;
    var ASK_INTRO_WAIT_MS = 4000;
    var ASK_INTRO_CHECK_MS = 250;
    // how: '' (waiting), 'twinkle', 'no frame' (appeared without it) or 'less motion'.
    var askIntro = { id: '', done: true, how: '', seenSince: 0, timer: 0 };
    internals.askIntro = function () {
        return { id: askIntro.id, done: askIntro.done, how: askIntro.how, frameAt: frameShownAt };
    };
    internals.setAskIntroWait = function (ms) { ASK_INTRO_WAIT_MS = ms; };

    function reducedMotion() {
        try {
            return !!(window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches);
        } catch (e) {
            return false;
        }
    }

    // Class changes only when needed (no attribute writes every heartbeat): the ✦ sits in
    // YouTube's row, which may measure itself again when something in it changes.
    function setClass(el, name, on) {
        if (el.classList.contains(name) !== on) el.classList.toggle(name, on);
    }

    /** The ✦ just put in, or still there (perhaps for the next video): its entrance is set up or checked. */
    function startAskIntro(ask, id) {
        if (askIntro.id !== id) {
            clearTimeout(askIntro.timer);
            var still = reducedMotion();
            askIntro = { id: id, done: still, how: still ? 'less motion' : '', seenSince: 0, timer: 0 };
        }
        if (askIntro.done) setClass(ask, 'ss-ask-pending', false);
        else if (!ask.classList.contains('ss-ask-intro')) setClass(ask, 'ss-ask-pending', true);
        checkAskIntro();
    }

    function checkAskIntro() {
        clearTimeout(askIntro.timer);
        askIntro.timer = 0;
        var ask = document.getElementById(ASK_ID);
        if (!ask || !ask.classList.contains('ss-ask-pending')) return;
        if (currentVideoId() !== askIntro.id) return;   // another video: markAskButton sets it up
        if (askIntro.done) {
            setClass(ask, 'ss-ask-pending', false);
            return;
        }
        if (!pageSeen()) {
            askIntro.seenSince = 0;
            return;   // checked again when the page is seen (setConfig then runs the heartbeat)
        }
        var row = ask.closest('.ytCompactifyVideoActionBarViewModelActionButtons');
        var now = Date.now();
        var next = ASK_INTRO_CHECK_MS;
        if (!row || getComputedStyle(row).opacity === '0') {
            askIntro.seenSince = 0;
        } else if (frameShownFor === askIntro.id && frameShownAt) {
            var wait = frameShownAt + ASK_INTRO_AFTER_FRAME_MS - now;
            if (wait <= 0) {
                playAskIntro(ask);
                return;
            }
            next = wait;
        } else if (!askIntro.seenSince) {
            askIntro.seenSince = now;
        } else if (now - askIntro.seenSince >= ASK_INTRO_WAIT_MS) {
            askIntro.done = true;
            askIntro.how = 'no frame';
            setClass(ask, 'ss-ask-pending', false);
            return;
        }
        askIntro.timer = setTimeout(checkAskIntro, next);
    }

    function playAskIntro(ask) {
        askIntro.done = true;
        askIntro.how = 'twinkle';
        setClass(ask, 'ss-ask-pending', false);
        setClass(ask, 'ss-ask-intro', true);
        // Taken off once played: an animation starts again when its element is put back in the page.
        setTimeout(function () { setClass(ask, 'ss-ask-intro', false); }, ASK_INTRO_MS + 60);
    }

    // The video's captions for the app's Ask (onAskTranscript: {videoId, lang, lines: [[ms, text]]},
    // lines empty if there are none). Fetching YouTube's caption address directly now returns an
    // empty answer (found 2026-12-22: the player adds a token to its own requests), so the
    // player loads them: the track is chosen through its API (captions kept hidden meanwhile and
    // set back as the user had them), and the captions are taken as the player reads them
    // (noteCaptions), or else read again from the address it used.
    var transcriptCache = {};
    // Language codes compared by their first part (en-US is en), with YouTube's old codes.
    function baseLanguage(code) {
        var base = String(code || '').split(/[-_.]/)[0].toLowerCase();
        return base === 'he' ? 'iw' : base === 'in' ? 'id' : base;
    }
    // The language of the video's own sound. Auto-dubbed videos (found 2026-12-22: an English
    // video with 19 dubs) have an audio track per dub, and each dub its own automatic captions,
    // listed alphabetically: "the automatic track" was then the Arabic dub's, and Ask answered
    // in Arabic. The original track is the default one ("English (US) original").
    function originalAudioLanguage(resp) {
        var list = resp && resp.captions && resp.captions.playerCaptionsTracklistRenderer;
        var audio = list && list.audioTracks;
        var index = list && list.defaultAudioTrackIndex;
        if (audio && typeof index === 'number' && audio[index] && audio[index].audioTrackId) return baseLanguage(audio[index].audioTrackId);
        // Else the media formats: the original's id ends in .4 (a person's dub .3, an automatic
        // one .10), and on m.youtube it is also the default (on www.youtube.com the default is
        // the dub in the viewer's language).
        var formats = resp && resp.streamingData && resp.streamingData.adaptiveFormats || [];
        var fallback = '';
        for (var i = 0; i < formats.length; i++) {
            var t = formats[i] && formats[i].audioTrack;
            if (!t || !t.id) continue;
            if (/\.4$/.test(t.id)) return baseLanguage(t.id);
            if (t.audioIsDefault && !fallback) fallback = baseLanguage(t.id);
        }
        return fallback;
    }
    function pickCaptionTrack(tracks, original) {
        function isAsr(t) { return t.kind === 'asr'; }
        function inLanguage(lang) { return function (t) { return baseLanguage(t.languageCode) === lang; }; }
        var asr = tracks.filter(isAsr);
        // The spoken language: the original audio's, else the only automatic track's (a video
        // without dubs has one); a hand-made track in it is better than the automatic one.
        var spoken = original || (asr.length === 1 ? baseLanguage(asr[0].languageCode) : '');
        if (spoken) {
            var mine = tracks.filter(inLanguage(spoken));
            var pick = mine.filter(function (t) { return !isAsr(t); })[0] || mine[0];
            if (pick) return pick;
        }
        // Not known (or no captions in it): the viewer's language, then English, a hand-made track
        // before an automatic one; then any hand-made track (with dubs, most automatic tracks are
        // a dub's). Answers are in the viewer's language whatever the captions' (the app says so).
        var viewer = baseLanguage(navigator.language || 'en');
        function best(list) { return list.filter(function (t) { return !isAsr(t); })[0] || list[0]; }
        return best(tracks.filter(inLanguage(viewer))) || best(tracks.filter(inLanguage('en'))) ||
            tracks.filter(function (t) { return !isAsr(t); })[0] || tracks[0];
    }
    function timedtextAddress(id, lang) {
        var entries = performance.getEntriesByType ? performance.getEntriesByType('resource') : [];
        var names = timedtextSeen.concat(entries.map(function (e) { return e.name; }));
        for (var i = names.length - 1; i >= 0; i--) {
            var n = names[i];
            if (n.indexOf('/api/timedtext') < 0 || n.indexOf('pot=') < 0) continue;
            try {
                var u = new URL(n);
                if (u.searchParams.get('v') === id && (!lang || u.searchParams.get('lang') === lang)) return n;
            } catch (e) {}
        }
        return '';
    }
    function captionLines(obj) {
        var lines = [];
        (obj && obj.events || []).forEach(function (ev) {
            if (!ev || !ev.segs) return;
            var text = ev.segs.map(function (s) { return s.utf8 || ''; }).join('').replace(/\s+/g, ' ').trim();
            if (text) lines.push([ev.tStartMs || 0, text]);
        });
        return lines;
    }
    function fetchTranscript(id) {
        var began = Date.now();
        // How it went, in words for the app's log and Settings → Diagnostics (no caption text).
        function done(lang, lines, how) {
            var d = detailsFor(id);
            var out = JSON.stringify({
                videoId: id, lang: lang || '', lines: lines || [],
                title: d ? d.title : '', channel: d ? d.author : '', description: d ? d.description : '',
                lengthSeconds: d ? d.lengthSeconds || 0 : 0,
                how: (how || '') + ', ' + ((Date.now() - began) / 1000).toFixed(1) + ' s'
            });
            if (lines && lines.length) transcriptCache[id] = out;
            report('onAskTranscript', out);
        }
        if (!id) return;
        if (transcriptCache[id]) { report('onAskTranscript', transcriptCache[id]); return; }
        var p = hookedPlayer || findPlayer();
        var resp = null;
        var from = 'player';
        try { resp = p && typeof p.getPlayerResponse === 'function' ? p.getPlayerResponse() : null; } catch (e) {}
        if (!resp || !resp.videoDetails || resp.videoDetails.videoId !== id) {
            var other = resp && resp.videoDetails ? resp.videoDetails.videoId : '';
            var initial = window.ytInitialPlayerResponse;
            resp = initial && initial.videoDetails && initial.videoDetails.videoId === id ? initial : null;
            from = resp ? 'first page' : (other ? 'none (player holds ' + other + ')' : 'none');
        }
        var list = resp && resp.captions && resp.captions.playerCaptionsTracklistRenderer;
        var tracks = list && list.captionTracks || [];
        if (!p || typeof p.setOption !== 'function') { done('', [], 'no player'); return; }
        if (!tracks.length) { done('', [], 'no caption list (video data from ' + from + ')'); return; }
        var original = originalAudioLanguage(resp);
        var track = pickCaptionTrack(tracks, original);
        var lang = track.languageCode || '';
        var started = Date.now();
        var caughtBefore = captionsCaught;
        var trackInfo = 'track ' + lang + (track.kind === 'asr' ? ' (automatic)' : '') + ' of ' + tracks.length +
            (original ? ', sound ' + original : '');
        // Loaded already (the viewer's captions are on): no need to ask the player.
        var early = captionsByVideo[id];
        var earlyLines = early ? captionLines(early) : [];
        var known = detailsFor(id);
        var length = known ? known.lengthSeconds || 0 : 0;
        if (earlyLines.length && (!length || earlyLines[earlyLines.length - 1][0] <= length * 1000 + 15000)) {
            var shown = null;
            try { shown = p.getOption('captions', 'track'); } catch (e) {}
            done(shown && shown.languageCode || lang, earlyLines, 'caught earlier from the player (captions on' +
                (shown && shown.languageCode ? ', ' + shown.languageCode : '') + (original ? ', sound ' + original : '') + ')');
            return;
        }
        // Caption requests the page recorded (any video, and this one), for the reason line.
        function seen() {
            var all = 0, mine = 0, withToken = 0;
            var entries = performance.getEntriesByType ? performance.getEntriesByType('resource') : [];
            entries.forEach(function (e) {
                if (e.name.indexOf('timedtext') < 0) return;
                all++;
                if (e.name.indexOf('v=' + id) >= 0) { mine++; if (e.name.indexOf('pot=') >= 0) withToken++; }
            });
            return 'caption requests seen: ' + mine + ' for this video (' + withToken + ' with token), ' + all +
                ' in all; ' + entries.length + ' requests recorded' + (timingsCleared ? ', list restarted ' + timingsCleared + 'x' : '') +
                '; captions caught ' + (captionsCaught - caughtBefore);
        }
        var known = timedtextAddress(id, lang);
        var before = null;
        var hide = null;
        var prefs = null;
        if (!known) {
            try { before = p.getOption('captions', 'track'); } catch (e) {}
            var showing = before && before.languageCode === lang && (before.kind || '') === (track.kind || '');
            trackInfo += before && before.languageCode ? ', captions were on (' + before.languageCode + (showing ? ', reloaded' : '') + ')' : '';
            prefs = captionPrefs();
            if (!showing) {
                hide = document.createElement('style');
                hide.textContent = '.caption-window,.ytp-caption-window-container,.captions-text,.ytp-caption-segment{visibility:hidden!important}';
                (document.head || document.documentElement).appendChild(hide);
            }
            try { p.loadModule('captions'); } catch (e) {}
            // The track the player shows already: selecting it again loads nothing, so reload it.
            if (showing) {
                try { p.setOption('captions', 'reload', true); } catch (e) {}
            } else {
                try { p.setOption('captions', 'track', { languageCode: lang, kind: track.kind }); } catch (e) {}
            }
        }
        var tries = 0;
        (function wait() {
            var caught = lastCaptions && lastCaptions.at >= started ? lastCaptions.obj : null;
            var address = known || timedtextAddress(id, lang);
            if (!caught && !address && ++tries < 32) { setTimeout(wait, 250); return; }
            if (hide) {
                try { p.setOption('captions', 'track', before && before.languageCode ? before : {}); } catch (e) {}
                var style = hide;
                setTimeout(function () { style.remove(); }, 400);
            }
            // The viewer's caption choice as it was (YouTube may save it a moment later, too).
            if (prefs) {
                var keep = prefs;
                restoreCaptionPrefs(keep);
                setTimeout(function () { restoreCaptionPrefs(keep); }, 1500);
            }
            if (caught && captionLines(caught).length) { done(lang, captionLines(caught), 'caught from the player, ' + trackInfo); return; }
            if (!address) { done(lang, [], 'no caption request within 8 s, ' + trackInfo + '; ' + seen()); return; }
            var url = new URL(address, location.href);
            url.searchParams.set('fmt', 'json3');
            var status = 0;
            fetch(url.toString(), { credentials: 'include' })
                .then(function (r) { status = r.status; return r.text(); })
                .then(function (t) {
                    var obj = null;
                    try { obj = JSON.parse(t); } catch (e) {}
                    var lines = captionLines(obj);
                    done(lang, lines, (lines.length ? 'fetched' : 'fetched but empty') + ' (HTTP ' + status + ', ' + t.length +
                        ' bytes' + (known ? ', address known before' : '') + '), ' + trackInfo + (lines.length ? '' : '; ' + seen()));
                }, function (e) { done(lang, [], 'fetch failed (' + (e && e.name || 'error') + '), ' + trackInfo); });
        })();
    }

    /** YouTube's own icon in a Like / Dislike button: the first outermost svg that is not the app's thumb. */
    function voteIconSvg(btn) {
        var list = btn.querySelectorAll('svg');
        for (var i = 0; i < list.length && i < 6; i++) {
            var up = list[i].parentNode;
            if (!list[i].classList.contains(VOTE_FILL) && !(up && up.closest && up.closest('svg'))) return list[i];
        }
        return null;
    }

    /**
     * A Like / Dislike button the app's state presses ([on]) shows the filled thumb (YouTube does
     * not know the app's likes: signed out). The thumb is an svg of the app's own nested in
     * YouTube's icon svg, over the same box (compactify sees no change; the counts after the icon
     * stay as they are), and LIKED_CSS hides YouTube's paths while the button is marked. Not
     * pressed, the thumb goes and YouTube's outlined icon is back as it was (its paths are never
     * changed). YouTube drawing the icon or the button afresh drops the thumb or the mark; the
     * next mark (heartbeat, refreshLikeButtons) puts them back. Built with DOM calls: the page
     * enforces Trusted Types.
     */
    function markVoteIcon(btn, kind, on) {
        var svg = on ? voteIconSvg(btn) : null;
        var fills = btn.querySelectorAll('svg.' + VOTE_FILL);
        for (var i = 0; i < fills.length; i++) {
            if (fills[i].parentNode !== svg) fills[i].remove();
        }
        if (!svg) {
            var marked = btn.querySelectorAll('svg.' + VOTE_SVG);
            for (var j = 0; j < marked.length; j++) marked[j].classList.remove(VOTE_SVG);
            return;
        }
        var fill = null;
        for (var c = svg.firstElementChild; c; c = c.nextElementSibling) {
            if (c.classList && c.classList.contains(VOTE_FILL)) { fill = c; break; }
        }
        if (!fill) {
            fill = document.createElementNS(SVG_NS, 'svg');
            fill.setAttribute('class', VOTE_FILL);
            fill.setAttribute('viewBox', '0 0 24 24');
            fill.setAttribute('aria-hidden', 'true');
            var path = document.createElementNS(SVG_NS, 'path');
            path.setAttribute('fill', 'currentColor');
            fill.appendChild(path);
            svg.appendChild(fill);
        }
        placeVoteFill(svg, fill);
        var d = kind === 'dislike' ? THUMB_DOWN_ON : THUMB_UP_ON;
        var p = fill.querySelector('path');
        if (p && p.getAttribute('d') !== d) p.setAttribute('d', d);
        if (!svg.classList.contains(VOTE_SVG)) svg.classList.add(VOTE_SVG);
    }

    /**
     * Puts the app's thumb where YouTube's glyph is drawn: the icon's own box (the svg's parent),
     * in the svg's units. m.youtube's Like is an animated (Lottie) icon whose svg is 48 px with a
     * 48-unit grid, overflowing its 24 px box by 12 px on each side (live site, 26 Dec 2026);
     * Dislike's is a plain 24 px svg on a 24-unit grid. Measured again only when a size changes.
     */
    function placeVoteFill(svg, fill) {
        var s = svg.getBoundingClientRect();
        var host = svg.parentElement && svg.parentElement.getBoundingClientRect();
        if (!s.width || !s.height) {
            if (!fill.hasAttribute('width')) setFillBox(fill, svg, null);
            return;
        }
        var h = host && host.width >= 4 && host.height >= 4 && host.width <= s.width + 0.5 && host.height <= s.height + 0.5 ? host : s;
        var key = [s.width, s.height, h.left - s.left, h.top - s.top, h.width, h.height].map(Math.round).join(',');
        if (fill.getAttribute('data-ss-box') === key) return;
        fill.setAttribute('data-ss-box', key);
        setFillBox(fill, svg, { s: s, h: h });
    }

    function setFillBox(fill, svg, m) {
        var vb = svg.viewBox && svg.viewBox.baseVal;
        var hasVb = vb && vb.width > 0 && vb.height > 0;
        var box;
        if (!m) {
            box = hasVb ? [vb.x, vb.y, vb.width, vb.height] : [0, 0, '100%', '100%'];
        } else {
            // User units per CSS px (preserveAspectRatio meet: the smaller scale; none: px).
            var k = hasVb ? Math.max(vb.width / m.s.width, vb.height / m.s.height) : 1;
            var ox = hasVb ? vb.x + (vb.width - m.s.width * k) / 2 : 0;
            var oy = hasVb ? vb.y + (vb.height - m.s.height * k) / 2 : 0;
            var size = Math.min(m.h.width, m.h.height);
            box = [ox + (m.h.left - m.s.left + (m.h.width - size) / 2) * k, oy + (m.h.top - m.s.top + (m.h.height - size) / 2) * k, size * k, size * k];
            box = box.map(function (v) { return Math.round(v * 1000) / 1000; });
        }
        fill.setAttribute('x', String(box[0]));
        fill.setAttribute('y', String(box[1]));
        fill.setAttribute('width', String(box[2]));
        fill.setAttribute('height', String(box[3]));
    }

    function markLikeButtons() {
        if (!document.body || !isMobileYouTube || isBrowsePage()) return;
        var id = currentVideoId();
        var state = id ? likeState(id) : null;
        if (state === null) return;
        ensureStyle('streamshield-like', LIKED_CSS, true);
        var list = document.querySelectorAll(LIKE_SCAN);
        for (var i = 0; i < list.length && i < 12; i++) {
            var found = likeButtonFor(list[i]);
            if (!found) continue;
            var on = found.kind === state;
            if (found.btn.getAttribute('data-ss-like') !== (on ? '1' : '0')) found.btn.setAttribute('data-ss-like', on ? '1' : '0');
            if (found.btn.getAttribute('aria-pressed') !== String(on)) found.btn.setAttribute('aria-pressed', String(on));
            // The Shorts tab draws its thumbs itself (markShortsActions: Like's icon, the Dislike copy).
            if (!isShortsRole()) markVoteIcon(found.btn, found.kind, on);
        }
    }

    function onLikeEvent(e) {
        if (swipeMayStartHere(e)) return;
        var found = likeButtonFor(e.target);
        if (!found) return;
        // YouTube's own handlers (they open its sign-in prompt) never see this tap.
        e.stopImmediatePropagation();
        if (e.type !== 'click') return;
        e.preventDefault();
        if (Date.now() - lastLikeTap < 600) return;
        lastLikeTap = Date.now();
        // YouTube Music's address may name no song (its player over another page): the song playing.
        var id = playingVideoId();
        if (!id) return;
        likeCache = { id: '', value: null, at: 0 };
        var tap = { videoId: id, kind: found.kind };
        // A song tapped before the app has its state report (autoplay moved on a moment ago): its
        // details from the player response, so its library row is not left blank.
        var d = isMusicSite() ? detailsFor(id) : null;
        if (d) {
            tap.title = d.title;
            tap.channel = d.author;
            tap.channelId = d.channelId;
            tap.lengthSec = d.lengthSeconds;
        }
        report('onLikeTap', JSON.stringify(tap));
    }

    ['pointerdown', 'pointerup', 'mousedown', 'mouseup', 'touchstart', 'touchend', 'click'].forEach(function (type) {
        window.addEventListener(type, onLikeEvent, true);
    });

    // ---- Dislike counts ("Show dislike count": config.returnDislike, off by default) ---------
    // The app asks Return YouTube Dislike (returnyoutubedislikeapi.com) for the estimate of the
    // video on screen and hands it over: setDislikes(videoId, count), count null when the service
    // knows none or the lookup failed (asked again when the app shows next; a count that comes
    // then replaces it). The page keeps the last DISLIKE_COUNTS_KEPT by video id and shows a count
    // only next to its own video: never the last video's after an in-page open (the label goes
    // when the address changes, before YouTube builds the new row), never the last Short's after
    // a swipe (the address is replaced 0.1-0.3 s before YouTube builds the next Short's buttons;
    // live site, 2026-12-25).
    //
    // Video page: m.youtube's row under the video ("compactify", see Ask) has icon-only buttons,
    // 48 px, overlapping by 7 px and right-aligned, the channel and Subscribe on the left
    // (December 2026; Like's own count is only in the line above, "19M likes"). The count goes in
    // YouTube's Dislike button after its icon, as YouTube draws its labelled buttons, and the
    // button grows by its width (the icon stays where it was in the button). YouTube's row
    // measures its items again when one grows and, when they no longer fit, hides its last ones
    // into the ⋮ menu (Share went on a 360 px screen with the Ask ✦; live site, 2026-12-25). So
    // the count goes in only when the row has that much room beside Like (the ✦ still to come
    // counted, where it can come), measured with the count in place before anything is drawn, and
    // it steps aside for that video should YouTube hide one of its items after all (a wider
    // Subscribe later); the row then shows its items again. The room is measured for one window
    // width: when the width changes (leaving full screen, a turn of the phone, PiP) the count is
    // taken out and measured again in the resize or fullscreenchange event, which comes before
    // YouTube's row measures itself in the same frame (a count put in at a wide window hid Share
    // for ~0.5 s back at 360 px; live site, 2026-12-25). Not put in during full screen, where the
    // row is out of sight and measured for the wrong width. Right-to-left pages (Arabic, Hebrew)
    // pack the row's items to the left, so the room is the row's width less its items' extent,
    // and the gap is on the icon's side.
    // Shorts tab: the app's own Dislike (section 17) has a label like Like's count: the count, else
    // "Dislike".
    //
    // Like counts (the owner's decision of 25 Dec 2026): with the setting on, a video page also
    // shows YouTube's own like count in YouTube's Like button after its icon, shortened as the
    // dislike count ('19M'). Nothing more is asked of anyone: the number is the player response's
    // (microformat likeCount, kept by video id, so never another video's), else the one in Like's
    // own label ("like this video along with 56,912,870 other people", in the page's language:
    // "56.912.870", "56 912 870", "5,69,12,871", other digits; live site, 2026-12-25; m.youtube's
    // player response had likeCount, so the label is the fallback). Like's label decides whether:
    // no number in it (a creator who hides the count, or none) shows none, and neither does 0
    // (YouTube's own Like then shows no number); a label number whose size cannot be read is never
    // shown, only the player response's. The dislike count comes first: the like count waits for
    // the app's answer about the video (so it is never put in and pushed out again a moment later;
    // both go in together), goes in only beside a dislike count that is shown or where there is
    // none (the service knows none, or the app's lookup failed: the app hands both over as none,
    // and a count that comes later still goes first), and only in the room the dislike count
    // left; should YouTube hide one of its items later, the like count steps aside first. Both
    // are measured and kept for one window width, video and text, as above. Shorts need none:
    // YouTube shows the like count under the thumb there itself.
    var DISLIKE_COUNT_ID = 'ss-dislike-count';
    var LIKE_COUNT_ID = 'ss-like-count';
    var DISLIKE_COUNTS_KEPT = 8;
    var DISLIKE_ROOM_SLACK = 8;    // px kept free at the row's left (YouTube's -7 px overlap, rounding)
    var ACTION_ROW = '.ytCompactifyVideoActionBarViewModelActionButtons';
    var DISLIKE_COUNT_CSS = 'button[data-ss-dislikes], button[data-ss-likes] { width: auto !important; padding: 0 12px !important; }\n' +
        '#' + DISLIKE_COUNT_ID + ', #' + LIKE_COUNT_ID + ' { margin-inline-start: 6px; font-size: 14px; font-weight: 500; line-height: 20px; ' +
        'white-space: nowrap; pointer-events: none; }';
    var dislikeCounts = [];    // { id, count (null: none known) }, newest last
    // The video page's counts: the video they are shown for, how many of YouTube's items were
    // hidden and the window's width when they went in, and the video (at a window width) the
    // dislike count, and the like count, had no room for.
    var dislikeShown = { id: '', hidden: 0, width: 0, noRoom: '', likeNoRoom: '' };
    internals.dislikes = function () {
        var label = document.getElementById(DISLIKE_COUNT_ID);
        var like = document.getElementById(LIKE_COUNT_ID);
        return { counts: dislikeCounts.slice(), shown: label ? label.textContent : '', shownFor: dislikeShown.id, noRoom: dislikeShown.noRoom,
            likeShown: like ? like.textContent : '', likeNoRoom: dislikeShown.likeNoRoom };
    };

    /**
     * A count shortened as YouTube shortens its own ("19M likes" for 19,599,886, "56M" for
     * 56,912,823, "1.6K"): one decimal under 10 of a unit, cut rather than rounded; K, M, B.
     */
    function compactCount(n) {
        n = Math.floor(Number(n));
        if (!isFinite(n) || n < 0) return '';
        if (n < 1000) return String(n);
        var unit = n >= 1e9 ? 1e9 : n >= 1e6 ? 1e6 : 1e3;
        var suffix = unit === 1e9 ? 'B' : unit === 1e6 ? 'M' : 'K';
        var tenths = Math.floor(n * 10 / unit);
        if (tenths < 100) return (tenths % 10 ? (tenths / 10).toFixed(1) : String(tenths / 10)) + suffix;
        return Math.floor(n / unit) + suffix;
    }
    internals.compactCount = compactCount;

    /** Keeps [count] (null: the service knows none) for the video [id]; false for a bad id. */
    function noteDislikeCount(id, count) {
        id = String(id || '');
        if (!VIDEO_ID_RE.test(id)) return false;
        var n = count === null || count === undefined || count === '' ? NaN : Number(count);
        var value = isFinite(n) && n >= 0 ? Math.floor(n) : null;
        dislikeCounts = dislikeCounts.filter(function (e) { return e.id !== id; });
        dislikeCounts.push({ id: id, count: value });
        if (dislikeCounts.length > DISLIKE_COUNTS_KEPT) dislikeCounts.splice(0, dislikeCounts.length - DISLIKE_COUNTS_KEPT);
        return true;
    }

    /** Whether the app has answered about the video [id] (count or none known) with the setting on. */
    function dislikeKnown(id) {
        if (!config.returnDislike || !id) return false;
        for (var i = dislikeCounts.length - 1; i >= 0; i--) if (dislikeCounts[i].id === id) return true;
        return false;
    }

    /** What to show for the video [id]: its shortened count, or '' (none known, or the setting off). */
    function dislikeText(id) {
        if (!config.returnDislike || !id) return '';
        for (var i = dislikeCounts.length - 1; i >= 0; i--) {
            if (dislikeCounts[i].id === id) return dislikeCounts[i].count === null ? '' : compactCount(dislikeCounts[i].count);
        }
        return '';
    }

    // Decimal digits of other scripts (the first of each run of ten), read as 0-9: Arabic-Indic,
    // Persian, NKo, Devanagari, Bengali, Gurmukhi, Gujarati, Oriya, Tamil, Telugu, Kannada,
    // Malayalam, Sinhala, Thai, Lao, Tibetan, Myanmar, Khmer, Mongolian, full width.
    var DIGIT_ZEROS = [0x660, 0x6F0, 0x7C0, 0x966, 0x9E6, 0xA66, 0xAE6, 0xB66, 0xBE6, 0xC66, 0xCE6, 0xD66, 0xDE6,
        0xE50, 0xED0, 0xF20, 0x1040, 0x17E0, 0x1810, 0xFF10];
    // The first number in a label: digits with the separators of any language between them (",",
    // ".", spaces and no-break spaces, the Arabic ones, "'" and "’"), then perhaps a size:
    // YouTube's short form ("1.2K", the letter on its own, not a word's first: "870 Kólko" is
    // 870), the words of its English labels on Shorts ("218 thousand") or the Chinese, Japanese
    // and Korean ones ("21.8万", "1.2천").
    var LABEL_COUNT = /(\d+(?:[,.\u00a0\u202f\u2009\u066b\u066c'\u2019 ]\d+)*)\s?(?:([KMB]|thousand|million|billion)(?=$|[\s.,;:!?)\]])|([\u4e07\u842c\u4ebf\u5104\u5343\ub9cc\uc5b5\ucc9c]))?/;
    var LABEL_UNITS = { K: 1e3, M: 1e6, B: 1e9, thousand: 1e3, million: 1e6, billion: 1e9,
        '\u5343': 1e3, '\u4e07': 1e4, '\u842c': 1e4, '\u4ebf': 1e8, '\u5104': 1e8, '\ucc9c': 1e3, '\ub9cc': 1e4, '\uc5b5': 1e8 };

    /**
     * The like count in the Like button's label, in any of YouTube's languages: "like this video
     * along with 56,912,870 other people" (also "56.912.870", "56 912 870", "56’912’870",
     * "5,69,12,871", other scripts' digits) or a short "1.2K"; null when it names none ("like this
     * video"); NaN when it names one whose size cannot be read: a decimal ("21.8", "٥٦٫٩") whose
     * size is a word not known here ("٥٦٫٩ ألف"; never read as 569).
     */
    function likeCountFromLabel(label) {
        var text = String(label || '').replace(/[^\x00-\x7f]/g, function (c) {
            var code = c.charCodeAt(0);
            for (var i = 0; i < DIGIT_ZEROS.length; i++) {
                if (code >= DIGIT_ZEROS[i] && code < DIGIT_ZEROS[i] + 10) return String(code - DIGIT_ZEROS[i]);
            }
            return c;
        });
        var m = LABEL_COUNT.exec(text);
        if (!m) return null;
        var unit = LABEL_UNITS[m[2] || m[3]] || 1;
        var groups = m[1].split(/[^0-9]/);
        // "1.2K", "1,5 M": the one short group after the point is a decimal. Grouped digits come
        // in threes (Indian grouping: twos, then three), so a decimal without a size known here
        // is a size in words this cannot read.
        if (groups.length === 2 && groups[1].length <= 2) {
            return unit > 1 ? Math.round(parseFloat(groups[0] + '.' + groups[1]) * unit) : NaN;
        }
        var n = parseInt(groups.join(''), 10);
        return isFinite(n) ? n * unit : null;
    }
    internals.likeCountFromLabel = likeCountFromLabel;
    internals.artFrom = artFrom;

    /**
     * What Like shows for the video [id], by its button [btn]: the shortened count, or '' (the
     * label names none or 0). The number is the player response's for this video when it came,
     * else the label's (none when the label's cannot be read).
     */
    function likeText(id, btn) {
        var fromLabel = likeCountFromLabel(btn && btn.getAttribute('aria-label'));
        if (fromLabel === null || fromLabel === 0) return '';
        var d = detailsFor(id);
        var n = d && d.likeCount > 0 ? d.likeCount : fromLabel;
        return n > 0 ? compactCount(n) : '';
    }

    /** The video's own Like or Dislike button ([host]: its component) in [row], or on the page; not a comment's. */
    function videoVoteButton(host, row) {
        var hosts = (row || document).querySelectorAll(host);
        for (var i = 0; i < hosts.length && i < 6; i++) {
            if (hosts[i].closest(COMMENT_AREA)) continue;
            var b = hosts[i].querySelector('button');
            if (b) return b;
        }
        return null;
    }

    function hiddenRowItems(row) {
        var n = 0;
        for (var i = 0; i < row.children.length; i++) {
            if (getComputedStyle(row.children[i]).display === 'none') n++;
        }
        return n;
    }

    /**
     * The room (px) the row has beside its shown items: its width less theirs, end to end. The row
     * packs them to its end, the right or (right-to-left pages) the left.
     */
    function rowRoom(row) {
        var min = Infinity;
        var max = -Infinity;
        for (var i = 0; i < row.children.length; i++) {
            var r = row.children[i].getBoundingClientRect();
            if (!r.width) continue;
            if (r.left < min) min = r.left;
            if (r.right > max) max = r.right;
        }
        if (max < min) return 0;
        return row.getBoundingClientRect().width - (max - min) - DISLIKE_ROOM_SLACK;
    }

    function removeVoteCount(label, mark) {
        var b = label.closest('button');
        label.remove();
        if (b) b.removeAttribute(mark);
    }

    /**
     * Puts a count ([text]) in [btn] after its icon if the button's growth fits in [room] px,
     * measured with the count in place before anything is drawn; false (and nothing left) if not.
     */
    function putVoteCount(btn, id, mark, text, room) {
        var before = btn.getBoundingClientRect().width;
        var span = document.createElement('span');
        span.id = id;
        span.textContent = text;
        var icon = btn.querySelector('.ytSpecButtonShapeNextIcon');
        if (icon && icon.parentNode === btn) btn.insertBefore(span, icon.nextSibling);
        else btn.appendChild(span);
        btn.setAttribute(mark, '1');
        // Measured now, before YouTube's row can see it: no room, and it is gone again unseen.
        if (btn.getBoundingClientRect().width - before > room) {
            removeVoteCount(span, mark);
            return false;
        }
        return true;
    }

    /**
     * The video page's counts by its Dislike and Like buttons: put in, brought up to date or taken
     * away. The dislike count first; the like count with it, in the room it left.
     */
    function markDislikeCount() {
        if (!isMobileYouTube || !isPlayerRole() || !document.body) return;
        var label = document.getElementById(DISLIKE_COUNT_ID);
        var likeLabel = document.getElementById(LIKE_COUNT_ID);
        var id = currentVideoId();
        var videoPage = location.pathname === '/watch' || /^\/live\//.test(location.pathname);
        // Nothing before the app has answered about this video (the like count waits for it too).
        var known = videoPage && dislikeKnown(id);
        if (!known && !label && !likeLabel) return;
        var text = known ? dislikeText(id) : '';
        var btn = known ? videoVoteButton('dislike-button-view-model') : null;
        var row = btn && btn.closest(ACTION_ROW);
        var likeBtn = btn ? videoVoteButton('like-button-view-model', row) : null;
        var like = likeBtn ? likeText(id, likeBtn) : '';
        var place = id + '@' + window.innerWidth;
        var fullscreen = !!(document.fullscreenElement || document.webkitFullscreenElement);
        var measured = dislikeShown.id === id && dislikeShown.width === window.innerWidth && !fullscreen;
        // Each kept only as it was measured: the same video and text, at the same window width. The
        // like count only while the dislike count stays (or none is known): with a dislike count
        // put in again, it is taken out and measured again after it.
        var keepDislike = !!label && !!text && label.parentNode === btn && label.textContent === text && measured;
        var keepLike = !!likeLabel && !!like && likeLabel.parentNode === likeBtn && likeLabel.textContent === like && measured &&
            (!text || keepDislike);
        if ((keepDislike || keepLike) && row && pageSeen() && (hiddenRowItems(row) > dislikeShown.hidden || rowRoom(row) < 0)) {
            // YouTube hid one of its own buttons after all: the like count steps aside for this
            // video first, then the dislike count. YouTube's row measures itself again in the next
            // frame (its ResizeObserver, after that frame's animation callbacks); the frame after
            // sees whether that was enough (and if not, the dislike count goes before it is drawn).
            if (likeLabel) {
                keepLike = false;
                dislikeShown.likeNoRoom = place;
                if (keepDislike) requestAnimationFrame(function () {
                    requestAnimationFrame(function () { try { markDislikeCount(); } catch (e) {} });
                });
            } else {
                keepDislike = false;
                dislikeShown.noRoom = place;
            }
        }
        if (label && !keepDislike) removeVoteCount(label, 'data-ss-dislikes');
        if (likeLabel && !keepLike) removeVoteCount(likeLabel, 'data-ss-likes');
        if (!keepDislike && !keepLike) dislikeShown.id = '';
        var wantDislike = !!text && !keepDislike && dislikeShown.noRoom !== place;
        // Beside a dislike count shown or to be put in, or where none is known; never in its place.
        var wantLike = !!like && !!likeBtn && !keepLike && dislikeShown.likeNoRoom !== place && (!text || keepDislike || wantDislike);
        if (!btn || fullscreen || !pageSeen() || !(wantDislike || wantLike)) return;
        if (row && getComputedStyle(row).opacity === '0') return;    // YouTube is still measuring its row
        var hidden = row ? hiddenRowItems(row) : 0;
        // The Ask ✦ still to come takes one more button's room in the row: a copy of Share joining
        // it (so only where the row has a Share item it finds), overlapping by 7 px. (A Share the
        // row has hidden has no width: then Dislike's, at least as wide.)
        var share = row && askWanted() && !document.getElementById(ASK_ID) ? askShareItem(row) : null;
        var askRoom = share ? Math.max(0, (share.button.getBoundingClientRect().width || btn.getBoundingClientRect().width) - 7) : 0;
        ensureStyle('streamshield-dislike-count', DISLIKE_COUNT_CSS, true);
        if (wantDislike && !putVoteCount(btn, DISLIKE_COUNT_ID, 'data-ss-dislikes', text, row ? rowRoom(row) - askRoom : Infinity)) {
            dislikeShown.noRoom = place;
            return;    // no dislike count: no like count either
        }
        var likePut = wantLike && putVoteCount(likeBtn, LIKE_COUNT_ID, 'data-ss-likes', like, row ? rowRoom(row) - askRoom : Infinity);
        if (wantLike && !likePut) dislikeShown.likeNoRoom = place;
        if (!wantDislike && !likePut) return;    // nothing put in
        dislikeShown.id = id;
        dislikeShown.hidden = hidden;
        dislikeShown.width = window.innerWidth;
    }

    // The window's width changed, or full screen came or went: the count is measured again now.
    // Both events come before YouTube's row measures itself in the same frame (see above), so a
    // count measured for the old width is gone before the row sees it, and one that fits again
    // is back in that frame (not at the next heartbeat). A resize of the height alone (the
    // keyboard) does nothing.
    var dislikeLastWidth = 0;
    function onDislikeLayoutChange(e) {
        if (!config.returnDislike) return;
        if (e.type === 'resize' && window.innerWidth === dislikeLastWidth) return;
        dislikeLastWidth = window.innerWidth;
        try { markDislikeCount(); } catch (err) {}
    }
    window.addEventListener('resize', onDislikeLayoutChange, { passive: true });
    document.addEventListener('fullscreenchange', onDislikeLayoutChange);
    document.addEventListener('webkitfullscreenchange', onDislikeLayoutChange);

    /** The Shorts tab's Dislike label: the Short's count, else "Dislike". */
    function labelShortDislike(dislike) {
        var text = dislike && (dislike.querySelector('.ytSpecButtonShapeWithLabelLabel span') || dislike.querySelector('.ytSpecButtonShapeWithLabelLabel'));
        if (!text) return;
        var want = dislikeText(currentVideoId()) || 'Dislike';
        if (text.textContent !== want) text.textContent = want;
    }

    /** The count on the page brought up to date (a new count, the setting, another video). */
    function refreshDislikeCount() {
        if (isShortsRole()) labelShortDislike(document.getElementById(DISLIKE_ID));
        else markDislikeCount();
    }

    // ---------------------------------------------------------------------------------------
    // 17. The Shorts tab (role 'shorts'): YouTube's own Shorts player, made like the YouTube app's
    // ---------------------------------------------------------------------------------------
    // m.youtube.com/shorts is a carousel with one <video> that YouTube moves from Short to Short
    // (the swipe follows the finger, then a 0.3 s compositor slide; the address is replaced, not
    // pushed). The page script keeps out of its way: no whole-page tidying (Hide Shorts, titles,
    // Ask), no speed of its own (YouTube's menu has Playback speed), no background play.
    //
    // Signed out, YouTube's sequence is generic popular Shorts. The app's own Shorts go first:
    // its subscriptions' Shorts not seen yet (config.shortsQueue, newest first) are put at the
    // front of the first sequence YouTube gives the page (the HTML's
    // ytInitialReelWatchSequenceResponse on /shorts/<id>, or the first reel_watch_sequence answer
    // on /shorts); YouTube's own entries and its continuation follow. The page loads each entry's
    // details itself (reel_item_watch), so an id is all an entry needs (tested on the live site,
    // December 2026).
    var reelStats = { steered: 0, marked: 0, observed: 0 };
    var shortsSteered = false;

    function reelEntry(id) {
        return { command: {
            commandMetadata: { webCommandMetadata: { url: '/shorts/' + id, webPageType: 'WEB_PAGE_TYPE_SHORTS', rootVe: 37414 } },
            reelWatchEndpoint: { videoId: id }
        } };
    }

    function reelEntryId(entry) {
        var reel = entry && entry.command && entry.command.reelWatchEndpoint;
        return reel && typeof reel.videoId === 'string' ? reel.videoId : '';
    }

    function steerShortsSequence(obj) {
        if (shortsSteered || !Array.isArray(obj.entries) || !obj.entries.length || !reelEntryId(obj.entries[0])) return;
        shortsSteered = true;
        var queue = Array.isArray(config.shortsQueue) ? config.shortsQueue : [];
        var current = currentVideoId();
        var queued = Object.create(null);
        var add = [];
        for (var i = 0; i < queue.length && add.length < 30; i++) {
            var id = String(queue[i] || '');
            if (!VIDEO_ID_RE.test(id) || id === current || queued[id]) continue;
            queued[id] = true;
            add.push(reelEntry(id));
        }
        if (!add.length) return;
        var rest = obj.entries.filter(function (e) { return !queued[reelEntryId(e)]; });
        obj.entries = add.concat(rest);
        reelStats.steered += add.length;
    }

    // Like the YouTube app's Shorts tab: no YouTube logo in the top bar (search and the menu
    // stay), and Like / Dislike as thumbs (m.youtube draws Like as a heart and has no Dislike).
    // html.ss-shorts-tab marks the Shorts tab's page.
    var SHORTS_TAB_CSS = [
        'html.ss-shorts-tab, html.ss-shorts-tab body { background-color: #000 !important; }',
        'html.ss-shorts-tab ytm-home-logo { visibility: hidden !important; }',
        // The copy has none of YouTube's tap feedback (its listeners are not copied).
        'html.ss-shorts-tab #ss-dislike button:active { opacity: .6; }'
    ].join('\n');

    // Material Design thumbs (Apache 2.0), outlined and filled, on YouTube's 24 px grid.
    var THUMB_UP = 'M9 21h9c.83 0 1.54-.5 1.84-1.22l3.02-7.05c.09-.23.14-.47.14-.73v-2c0-1.1-.9-2-2-2h-6.31l.95-4.57.03-.32c0-.41-.17-.79-.44-1.06L14.17 1 7.58 7.59C7.22 7.95 7 8.45 7 9v10c0 1.1.9 2 2 2zM9 9l4.34-4.34L12 10h9v2l-3 7H9V9zM1 9h4v12H1z';
    var THUMB_UP_ON = 'M1 21h4V9H1v12zm22-11c0-1.1-.9-2-2-2h-6.31l.95-4.57.03-.32c0-.41-.17-.79-.44-1.06L14.17 1 7.59 7.59C7.22 7.95 7 8.45 7 9v10c0 1.1.9 2 2 2h9c.83 0 1.54-.5 1.84-1.22l3.02-7.05c.09-.23.14-.47.14-.73v-2z';
    var THUMB_DOWN = 'M15 3H6c-.83 0-1.54.5-1.84 1.22l-3.02 7.05c-.09.23-.14.47-.14.73v2c0 1.1.9 2 2 2h6.31l-.95 4.57-.03.32c0 .41.17.79.44 1.06L9.83 23l6.59-6.59c.36-.36.58-.86.58-1.41V5c0-1.1-.9-2-2-2zm0 12l-4.34 4.34L12 14H3v-2l3-7h9v10zm4-12h4v12h-4z';
    var THUMB_DOWN_ON = 'M15 3H6c-.83 0-1.54.5-1.84 1.22l-3.02 7.05c-.09.23-.14.47-.14.73v2c0 1.1.9 2 2 2h6.31l-.95 4.57-.03.32c0 .41.17.79.44 1.06L9.83 23l6.59-6.59c.36-.36.58-.86.58-1.41V5c0-1.1-.9-2-2-2zm4 0v12h4V3h-4z';
    var DISLIKE_ID = 'ss-dislike';

    function markShortsTabPage() {
        var root = document.documentElement;
        if (!root || !root.classList) return;
        var on = isShortsRole() && isMobileYouTube;
        setClass(root, 'ss-shorts-tab', on);
    }

    /** An empty icon (setIconPath draws it), as big as Like's ([size] px, read once). */
    var reelIconSize = 0;
    function plainIcon(like) {
        if (!reelIconSize) {
            var ref = like && (like.querySelector('c3-icon') || like.querySelector('svg'));
            var r = ref && ref.getBoundingClientRect();
            if (r && r.width >= 12 && r.width <= 64) reelIconSize = Math.round(r.width);
        }
        var size = (reelIconSize || 24) + 'px';
        var box = document.createElement('span');
        box.style.cssText = 'display:block;width:' + size + ';height:' + size;
        var svg = document.createElementNS(SVG_NS, 'svg');
        svg.setAttribute('viewBox', '0 0 24 24');
        svg.setAttribute('width', '24');
        svg.setAttribute('height', '24');
        svg.setAttribute('aria-hidden', 'true');
        svg.style.cssText = 'display:block;width:100%;height:100%;pointer-events:none';
        svg.appendChild(document.createElementNS(SVG_NS, 'path'));
        box.appendChild(svg);
        return box;
    }

    /** Sets an icon button's single path (YouTube's own svg, or the copy's) unless it is already [d]. */
    function setIconPath(button, d) {
        var svg = button && button.querySelector('svg');
        if (!svg) return;
        var paths = svg.querySelectorAll('path');
        if (paths.length !== 1) {
            // Not the simple icon expected: drawn afresh (DOM calls: the page enforces Trusted Types).
            while (svg.firstChild) svg.removeChild(svg.firstChild);
            svg.appendChild(document.createElementNS(SVG_NS, 'path'));
            paths = svg.querySelectorAll('path');
        }
        if (svg.getAttribute('viewBox') !== '0 0 24 24') svg.setAttribute('viewBox', '0 0 24 24');
        if (paths[0].getAttribute('d') !== d) paths[0].setAttribute('d', d);
        if (paths[0].getAttribute('fill') !== 'currentColor') paths[0].setAttribute('fill', 'currentColor');
    }

    /**
     * The Short on screen gets the app's Like and Dislike: Like's heart becomes a thumb, and a
     * Dislike (a copy of Like's button, built with DOM calls) goes under it. Taps on both go to
     * the app (section 9), which keeps them; filled thumbs show the app's state. YouTube builds
     * the Short's buttons anew for every Short, so this runs when it does (watchShortsOverlay)
     * and on the heartbeat.
     */
    function markShortsActions() {
        if (!isShortsRole() || !document.body) return;
        var bar = document.querySelector('reel-action-bar-view-model');
        var likeHost = bar && bar.querySelector('like-button-view-model');
        var like = likeHost && likeHost.querySelector('button');
        if (!like) return;
        var state = likeState(currentVideoId());
        setIconPath(like, state === 'like' ? THUMB_UP_ON : THUMB_UP);
        var dislike = document.getElementById(DISLIKE_ID);
        if (!dislike || dislike.previousElementSibling !== likeHost) {
            if (dislike) dislike.remove();
            var cell = likeHost.querySelector('label') || like;
            dislike = document.createElement('div');
            dislike.id = DISLIKE_ID;
            // The column's own spacing (the like host's classes, without its own component's).
            dislike.className = String(likeHost.className || '').split(/\s+/).filter(function (c) { return c && !/^ytLikeButton/.test(c); }).join(' ');
            dislike.appendChild(cell.cloneNode(true));
            var button = dislike.querySelector('button');
            if (button) {
                button.setAttribute('aria-label', 'Dislike this video');
                button.setAttribute('aria-pressed', 'false');
                button.setAttribute('title', '');
                // YouTube's icon element draws itself again once in the page (an empty copy on
                // WebView 159): a plain svg of the app's own takes its place before that.
                var icon = button.querySelector('c3-icon, yt-icon') || button.querySelector('svg');
                if (icon) icon.parentNode.replaceChild(plainIcon(like), icon);
            }
            likeHost.parentNode.insertBefore(dislike, likeHost.nextSibling);
            reelStats.marked++;
        }
        // "Dislike", or this Short's count (section 9): a copy for the next Short never shows the last one's.
        labelShortDislike(dislike);
        setIconPath(dislike.querySelector('button'), state === 'dislike' ? THUMB_DOWN_ON : THUMB_DOWN);
    }

    // YouTube builds the Short's overlay anew ~0.1-0.3 s after each swipe. Watching the part of
    // the page that holds it (.video-wrapper: the player and the overlay; elements added or
    // removed below it, not attributes or text, not the whole document) puts the app's buttons
    // in within the same frame, with no flash of YouTube's own. Measured on the emulator
    // (December 2026): no callback in 30 s of playback, about 9 per swipe (batched into one
    // microtask each, a query or two; the buttons are made once per Short).
    var overlayWatched = null;
    var overlayObserver = null;
    var overlayMarkPending = false;

    function watchShortsOverlay() {
        if (!isShortsRole() || typeof MutationObserver !== 'function') return;
        var holder = document.querySelector('#carousel-player-slot .video-wrapper') || document.querySelector('.video-wrapper');
        if (!holder || holder === overlayWatched) return;
        if (overlayObserver) overlayObserver.disconnect();
        overlayWatched = holder;
        overlayObserver = new MutationObserver(function () {
            if (overlayMarkPending) return;
            overlayMarkPending = true;
            // After YouTube's own changes of this task; before the frame is drawn.
            Promise.resolve().then(function () {
                overlayMarkPending = false;
                reelStats.observed++;
                var bar = document.querySelector('reel-action-bar-view-model');
                if (bar && !(document.getElementById(DISLIKE_ID) && bar.contains(document.getElementById(DISLIKE_ID)))) {
                    try { markShortsActions(); markLikeButtons(); markSubscribeButtons(); } catch (e) {}
                }
            });
        });
        overlayObserver.observe(holder, { childList: true, subtree: true });
    }
    internals.reels = function () { return { steered: reelStats.steered, marked: reelStats.marked, observed: reelStats.observed, dialogs: appDialogsDropped }; };

    // The app's play (coming back to the app or to the tab) waits until the page is shown and
    // YouTube has the video again. YouTube's Shorts player lets go of the video when the page is
    // hidden and, when it is shown, loads it anew at the same point, paused. The app sends its
    // play when it comes back, before Chromium shows the page, and YouTube's reload undid it
    // (found 2026-12-24 on the emulator: Home key on the Shorts tab, back to the app, the Short
    // stayed paused at 0:00 until tapped). So the play is applied once the page is visible and the
    // video can play, within SHORTS_PLAY_WAIT_MS of being shown; the app's pause or a touch on
    // the page ends the wait.
    var SHORTS_PLAY_WAIT_MS = 4000;
    var SHORTS_PLAY_CHECK_MS = 250;
    var shortsPlay = { pending: false, until: 0, timer: 0, started: 0 };

    function playShortWhenShown() {
        shortsPlay.pending = true;
        shortsPlay.until = 0;
        checkShortPlay();
    }

    function endShortPlayWait() {
        shortsPlay.pending = false;
        if (shortsPlay.timer) {
            clearInterval(shortsPlay.timer);
            shortsPlay.timer = 0;
        }
    }

    function checkShortPlay() {
        if (!shortsPlay.pending) return;
        if (userPaused) return endShortPlayWait();
        // Hidden: nothing runs until the page is shown (the visibilitychange below).
        if (document.visibilityState === 'hidden') {
            if (shortsPlay.timer) {
                clearInterval(shortsPlay.timer);
                shortsPlay.timer = 0;
            }
            return;
        }
        var now = Date.now();
        if (!shortsPlay.until) shortsPlay.until = now + SHORTS_PLAY_WAIT_MS;
        if (now > shortsPlay.until) return endShortPlayWait();
        if (!shortsPlay.timer) shortsPlay.timer = setInterval(checkShortPlay, SHORTS_PLAY_CHECK_MS);
        var v = findVideo();
        if (!v) return;
        if (!v.paused && v.readyState >= 3) {
            shortsPlay.started++;
            return endShortPlayWait();
        }
        if (v.paused && v.readyState >= 2 && !v.seeking) resumeVideo(v);
    }

    document.addEventListener('visibilitychange', function () {
        if (isShortsRole()) checkShortPlay();
    });
    // Media events do not bubble; a capture listener still sees them.
    ['loadeddata', 'canplay', 'seeked'].forEach(function (type) {
        document.addEventListener(type, function () {
            if (isShortsRole() && shortsPlay.pending) checkShortPlay();
        }, true);
    });
    window.addEventListener('pointerdown', function () {
        if (shortsPlay.pending) endShortPlayWait();
    }, { capture: true, passive: true });
    internals.shortsPlay = function () { return { pending: shortsPlay.pending, started: shortsPlay.started }; };

    // The Short's Share opens Android's share sheet with the Short's link, as the YouTube app
    // does (YouTube's web sheet offers websites to share on, which would open inside the app).
    function shortsShareButtonFor(target) {
        if (!isShortsRole() || !target || !target.closest) return null;
        var btn = target.closest('button');
        if (!btn || !btn.closest('reel-action-bar-view-model')) return null;
        return /^share\b/i.test((btn.getAttribute('aria-label') || '').trim()) ? btn : null;
    }

    var lastShortShare = 0;
    ['pointerdown', 'pointerup', 'mousedown', 'mouseup', 'touchstart', 'touchend', 'click'].forEach(function (type) {
        window.addEventListener(type, function (e) {
            if (swipeMayStartHere(e) || !shortsShareButtonFor(e.target)) return;
            e.stopImmediatePropagation();
            if (e.type !== 'click') return;
            e.preventDefault();
            var id = currentVideoId();
            if (!id || Date.now() - lastShortShare < 600) return;
            lastShortShare = Date.now();
            report('onShareLink', 'https://www.youtube.com/shorts/' + id);
        }, true);
    });

    // "Save to playlist" in the Short's menu (YouTube's top bar "More actions" sheet) asks to sign
    // in: the app's own playlist sheet opens instead (onSaveVideo), and YouTube's menu closes.
    // Found by the item's text (a list item of a few words), not by YouTube's class names.
    var SAVE_ITEM_LABEL = /^save( to playlist)?$/i;
    var lastShortSave = 0;

    function shortsSaveItemAt(target) {
        if (!isShortsRole() || !target || target.nodeType !== 1 || !target.closest) return null;
        // A Short's own title or channel line that happens to read "Save" is not the menu item.
        if (target.closest('yt-shorts-video-title-view-model, yt-reel-channel-bar-view-model')) return null;
        var el = target;
        for (var d = 0; d < 6 && el && el !== document.body; d++, el = el.parentElement) {
            var t = spacedText(el);
            if (t.length > 40) return null;
            if (t && SAVE_ITEM_LABEL.test(t)) {
                // The whole item (its parents with the same text), as the share item is found.
                while (el.parentElement && el.parentElement !== document.body && spacedText(el.parentElement) === t) el = el.parentElement;
                return el;
            }
        }
        return null;
    }

    ['pointerdown', 'pointerup', 'mousedown', 'mouseup', 'touchstart', 'touchend', 'click'].forEach(function (type) {
        window.addEventListener(type, function (e) {
            if (swipeMayStartHere(e)) return;
            var item = shortsSaveItemAt(e.target);
            if (!item) return;
            e.stopImmediatePropagation();
            if (e.type !== 'click') return;
            e.preventDefault();
            var id = currentVideoId();
            if (!id || Date.now() - lastShortSave < 600) return;
            lastShortSave = Date.now();
            report('onSaveVideo', id);
            closeMenuOf(item);
        }, true);
    });

    // Back in the Shorts tab: a sheet or panel open over the Short (the menu, share, comments,
    // the description) closes first, as in the YouTube app. Returns true if one was open.
    // YouTube's sheets and its search box add #bottom-sheet or #searching to the address (its own
    // Back closes them, so this goes back the same way); sheets lie on a scrim; panels have a
    // Close button.
    var SHORTS_PANELS = 'ytm-engagement-panel-section-list-renderer, engagement-panel-view-model, ytm-unified-share-panel-renderer, ' +
        '[role="dialog"], dialog, [aria-modal="true"]';
    var PANEL_CLOSE_LABEL = /^(close|dismiss|cancel)\b/i;

    function shortsBack() {
        if (/^#(bottom-sheet|searching)/.test(location.hash)) {
            history.back();
            return true;
        }
        var scrims = document.querySelectorAll('ytw-scrim, .ytWebScrimHost');
        for (var s = 0; s < scrims.length; s++) {
            if (itemShown(scrims[s])) { scrims[s].click(); return true; }
        }
        var panels = document.querySelectorAll(SHORTS_PANELS);
        for (var i = panels.length - 1; i >= 0; i--) {
            if (!itemShown(panels[i])) continue;
            var buttons = panels[i].querySelectorAll('button, [role="button"]');
            for (var b = 0; b < buttons.length; b++) {
                var label = (buttons[b].getAttribute('aria-label') || buttons[b].textContent || '').trim();
                if (PANEL_CLOSE_LABEL.test(label)) {
                    buttons[b].click();
                    return true;
                }
            }
        }
        return false;
    }

    // ---------------------------------------------------------------------------------------
    // 8. Browse page: a short fade while YouTube swaps the page (search -> channel, Back, ...)
    // ---------------------------------------------------------------------------------------
    var FADE_CSS = 'html.ss-nav body { opacity: 0.55 !important; transition: opacity 120ms ease-out !important; }\n' +
        'body { transition: opacity 180ms ease-in; }';
    var fadeTimer = null;

    function startNavFade() {
        if (!isBrowsePage() || !document.documentElement || !document.body) return;
        ensureStyle('streamshield-fade', FADE_CSS, true);
        document.documentElement.classList.add('ss-nav');
        clearTimeout(fadeTimer);
        fadeTimer = setTimeout(endNavFade, 2500);
    }

    function endNavFade() {
        clearTimeout(fadeTimer);
        fadeTimer = null;
        if (document.documentElement) document.documentElement.classList.remove('ss-nav');
    }

    // ---- Seeking once a video is there: YouTube Music after the app reloaded the page, and a
    // video tapped in the player page continuing where it was left (below) ---------------------
    var pendingSeek = null;
    // How far from the asked point a video may start before its seek is made again (below).
    var SEEK_RECHECK_S = 3;

    // [playingNow]: called from the video's 'playing' event. A seek made before the video ever
    // played (its data still held back, e.g. by the backoff after a stripped pre-roll, or a page
    // loaded at another &t= a moment ago) can still be undone by YouTube's own start at the point
    // its address names, so it is kept until the video plays and made again once then if the
    // video starts more than SEEK_RECHECK_S away (nothing in between: no seek per heartbeat).
    function applyPendingSeek(playingNow) {
        if (!pendingSeek) return;
        if (Date.now() > pendingSeek.until) { pendingSeek = null; return; }
        if (pendingSeek.applied && playingNow !== true) return;
        var v = findVideo();
        var id = currentVideoId() || (details && details.videoId) || '';
        if (!v || id !== pendingSeek.id || v.readyState < 1 || adActive) return;
        // After an in-page tap the URL changes before the player has the new video: seek only
        // once it loaded since then (or its length is the new video's), not the old one.
        if (pendingSeek.afterLoad && !(lastLoadAt > pendingSeek.since || holdsVideo(v, pendingSeek.id))) return;
        if (!pendingSeek.applied || Math.abs((v.currentTime || 0) - pendingSeek.pos) > SEEK_RECHECK_S) {
            try { v.currentTime = pendingSeek.pos; } catch (e) {}
        }
        if (playingNow === true || (v.played && v.played.length > 0)) { pendingSeek = null; return; }
        pendingSeek.applied = true;
    }

    function holdsVideo(v, id) {
        var d = detailsFor(id);
        if (!d || !d.lengthSeconds || !isFinite(v.duration)) return false;
        return Math.abs(v.duration - d.lengthSeconds) <= 2;
    }

    // A video tapped in the player page (related videos, a playlist's entries, ...) continues
    // where it was left, as videos the app opens do (the app adds &t= to their link). Only the
    // video whose link was tapped: autoplay, mixes and playlists moving on, and the player's next
    // button, start at 0:00. The app answers with ResumeRule (0: from the start).
    var RESUME_TAP_MS = 15000;
    var RESUME_WAIT_MS = 20000;
    var tappedVideo = { id: '', at: 0 };

    function noteTappedVideo(url) {
        var u;
        try { u = new URL(url, location.href); } catch (e) { return; }
        var id = u.pathname === '/watch' ? (u.searchParams.get('v') || '') : '';
        // A link that names a time (e.g. a timestamp in a comment) keeps it.
        if (u.searchParams.has('t') || u.searchParams.has('start')) id = '';
        tappedVideo = { id: id, at: id ? Date.now() : 0 };
    }

    function maybeResumeTapped() {
        if (!tappedVideo.id || isBrowsePage() || isMusicSite()) return;
        var id = currentVideoId();
        if (id !== tappedVideo.id) return;
        var recent = Date.now() - tappedVideo.at <= RESUME_TAP_MS;
        tappedVideo = { id: '', at: 0 };
        if (!recent || location.pathname !== '/watch' || /[?&](t|start)=/.test(location.search)) return;
        var at = 0;
        try {
            if (bridge && typeof bridge.resumeAt === 'function') at = Number(bridge.resumeAt(id)) || 0;
        } catch (e) {}
        if (at <= 0) return;
        var now = Date.now();
        pendingSeek = { id: id, pos: at, until: now + RESUME_WAIT_MS, since: now, afterLoad: true };
        applyPendingSeek();
    }

    // ---- An in-page open whose page does not arrive (section 16) ----------------------------
    // openInPage (below) opens a video inside the loaded page. m.youtube.com changes the address
    // at once and then fetches the video's page (one XHR, /watch?v=…&pbj=1); YouTube Music fetches
    // /youtubei/v1/player and /next. When that fetch failed (the network went at the moment of the
    // tap, found 2026-12-24 on the emulator) m.youtube's page stayed empty for good (the player
    // 0x0, no text, the old video cued), and the app's own check (has the address changed?)
    // passed. YouTube Music tries a failed player request again after ~5 and ~10 s, then gives up
    // ("Oops, something went wrong", the song never starts; measured 2026-12-24). So each in-page
    // open is watched until its page is there: a network error on the request for it (on YouTube
    // Music: on its retry too), no page once its requests are done (or after OPEN_DEADLINE_MS with
    // none seen), or a request that shows no sign of life for OPEN_STALL_MS, is reported
    // (onOpenFailed) and the app loads the address instead, once the network is back; a page that
    // comes after all before that is reported too (onOpenArrived), so it is not loaded again. A
    // request that is slow but alive (a weak network) is waited for: a reload would only be
    // slower. Only those requests are looked at, only on the player page and only while an open
    // is watched; an open that works ends its watch ~1.5 s after its data arrived. A video that
    // is only slow to play (a stripped pre-roll's ~5 s server wait) has its page, so it is not
    // reloaded.
    var OPEN_PAGE_REQUEST = /\/watch\?(?:[^#]*&)?pbj=1(?:[&#]|$)/;
    // The player request itself (/player/heartbeat and /player/ad_break carry the video id too).
    var OPEN_PLAYER_REQUEST = /\/youtubei\/v1\/player(?:[?#]|$)/;
    var OPEN_NEXT_REQUEST = /\/youtubei\/v1\/next(?:[?#]|$)/;
    var OPEN_CHECK_MS = 1500;       // after the data arrived or the requests ended: time to draw
    var OPEN_RECHECK_MS = 4000;     // not there yet: once more before calling it failed
    var OPEN_DEADLINE_MS = 15000;   // no request seen at all
    var OPEN_STALL_MS = 30000;      // a request in flight without headers or data for this long
    var OPEN_MUSIC_RETRY_MS = 7000; // YouTube Music's retry of a failed player request (~5 s later)
    var openWatch = null;
    var openStats = { watched: 0, arrived: 0, failed: 0, last: '' };
    // The last open reported as failed, until its page arrives after all (YouTube Music's later
    // retry, a stalled request that finished): opening it again until then loads it (openInPage
    // 'no', not 'same'). Its arrival is reported (onOpenArrived): an open the app keeps waiting
    // for the network would otherwise be loaded over the video now playing, starting it again.
    var failedOpenId = '';
    var lateArrivalTimer = 0;

    function watchOpen(id, music) {
        endOpenWatch();
        openStats.watched++;
        var now = Date.now();
        // replied: one of its requests got an HTTP answer (any status), so YouTube was reached.
        openWatch = {
            id: id, music: music, at: now, aliveAt: now, inFlight: 0, seen: 0, fatalSeen: 0,
            data: false, answered: false, replied: false, netFailed: false, rechecked: false, timer: 0
        };
        scheduleOpenCheck(openWatch, OPEN_DEADLINE_MS);
    }

    function endOpenWatch() {
        if (openWatch) clearTimeout(openWatch.timer);
        openWatch = null;
    }

    function scheduleOpenCheck(w, ms) {
        clearTimeout(w.timer);
        w.timer = setTimeout(function () { checkOpen(w); }, ms);
    }

    // A request of the watched open: [fatal] when its failure means the page cannot come (the
    // m.youtube page's own request, or the player's); [url] and [body] say whether it is for
    // the opened video at all (another video's request is not looked at).
    function openRequestKind(url, body) {
        var w = openWatch;
        if (!w) return null;
        var page = OPEN_PAGE_REQUEST.test(url);
        var player = !page && OPEN_PLAYER_REQUEST.test(url);
        if (!page && !player && !OPEN_NEXT_REQUEST.test(url)) return null;
        if (page && url.indexOf(w.id) < 0) return null;
        if (!page && typeof body === 'string' && body.indexOf(w.id) < 0) return null;
        return { w: w, fatal: page || player };
    }

    function openRequestStarted(kind) {
        var w = kind.w;
        w.inFlight++;
        w.seen++;
        if (kind.fatal) w.fatalSeen++;
        w.aliveAt = Date.now();
    }

    // Headers or data of a request came: it is alive.
    function openRequestAlive(kind) {
        kind.w.aliveAt = Date.now();
    }

    // [outcome]: 'ok' (answered with HTTP 2xx: the page's or player's answer came, whatever it
    // says; a video YouTube refuses, e.g. with its bot check, has no video details but shows its
    // own message), 'bad' (another status), 'network' (a network error) or 'abort' (YouTube
    // cancels requests itself, e.g. its own timeout on a dead network: no answer either).
    function openRequestEnded(kind, outcome) {
        var w = kind.w;
        w.inFlight = Math.max(0, w.inFlight - 1);
        w.aliveAt = Date.now();
        if (w !== openWatch) return;
        if (outcome === 'ok' || outcome === 'bad') w.replied = true;
        if (kind.fatal && outcome === 'ok') w.answered = true;
        if (kind.fatal && outcome === 'network' && !w.data && !w.answered) {
            // m.youtube.com does not try again: its page stays empty. YouTube Music tries again
            // ~5 s later: its retry is waited for, and its failure reported.
            if (!w.music || w.netFailed) { openFailed(w, 'network'); return; }
            w.netFailed = true;
            scheduleOpenCheck(w, OPEN_MUSIC_RETRY_MS);
            return;
        }
        if (w.inFlight > 0) return;
        if (w.netFailed && !w.data && !w.answered) return;   // its check waits for the retry
        scheduleOpenCheck(w, OPEN_CHECK_MS);
    }

    // noteDetails saw a player response for [videoId].
    function noteOpenData(videoId) {
        if (videoId && videoId === failedOpenId) noteLateArrival(videoId);
        var w = openWatch;
        if (!w || w.data || videoId !== w.id) return;
        w.data = true;
        scheduleOpenCheck(w, OPEN_CHECK_MS);
    }

    // The data of the open last reported as failed came after all. It counts as there as an open
    // does (openArrived): on YouTube Music its data is enough; on m.youtube the page must show the
    // video, looked at once it had time to draw (OPEN_CHECK_MS).
    function noteLateArrival(videoId) {
        clearTimeout(lateArrivalTimer);
        if (isMusicSite()) { openLateArrived(videoId); return; }
        lateArrivalTimer = setTimeout(function () {
            if (failedOpenId === videoId && currentVideoId() === videoId && watchPageDrawn()) openLateArrived(videoId);
        }, OPEN_CHECK_MS);
    }

    function openLateArrived(videoId) {
        failedOpenId = '';
        openStats.last = 'arrived late';
        report('onOpenArrived', JSON.stringify({ videoId: videoId }));
    }

    // The address changed: on m.youtube another video than the one watched means the page moved
    // on (a tap in the page, Back), which ends the watch. YouTube Music's address can show other
    // pages while the song plays.
    function noteOpenUrl() {
        var w = openWatch;
        if (w && !w.music && currentVideoId() !== w.id) endOpenWatch();
    }

    function playerVideoId() {
        var p = hookedPlayer || findPlayer();
        try {
            var d = p && typeof p.getVideoData === 'function' ? p.getVideoData() : null;
            return d && d.video_id ? String(d.video_id) : '';
        } catch (e) {
            return '';
        }
    }

    // The watch page shows something: the player has a size, or there is text. (After a failed
    // open m.youtube's page had neither.)
    function watchPageDrawn() {
        var p = findPlayer();
        if (p) {
            var r = p.getBoundingClientRect();
            if (r.width > 0 && r.height > 0) return true;
        }
        var b = document.body;
        return !!(b && String(b.innerText || '').trim());
    }

    // The player holding the video counts only when no page or player request was sent for it
    // (a song YouTube Music had ready, the next in its queue): YouTube Music's player takes the
    // new id at once, before its data, and keeps it when the request fails (measured).
    function openArrived(w) {
        var data = w.data || w.answered || (w.fatalSeen === 0 && playerVideoId() === w.id);
        // YouTube Music: the song's data is enough (starting it is startWhenReady's job).
        if (w.music) return data;
        // m.youtube: the page must show something too (once the sound played with nothing on
        // screen).
        return data && watchPageDrawn();
    }

    function checkOpen(w) {
        if (w !== openWatch) return;
        if (openArrived(w)) {
            openStats.arrived++;
            openStats.last = 'arrived';
            endOpenWatch();
            return;
        }
        if (w.inFlight > 0) {
            if (Date.now() - w.aliveAt < OPEN_STALL_MS) scheduleOpenCheck(w, OPEN_RECHECK_MS);
            else openFailed(w, 'stalled');
            return;
        }
        if (w.netFailed) { openFailed(w, 'network'); return; }
        if (!w.rechecked) {
            w.rechecked = true;
            scheduleOpenCheck(w, OPEN_RECHECK_MS);
            return;
        }
        // 'no data': YouTube answered, without the page (the network works); 'no answer': its
        // requests ended without any (cancelled, a failed /next), as good as a network error.
        openFailed(w, w.data || w.answered ? 'blank' : !w.seen ? 'timeout' : w.replied ? 'no data' : 'no answer');
    }

    function openFailed(w, why) {
        if (w !== openWatch) return;
        endOpenWatch();
        // YouTube Music moved on to another song meanwhile (one tapped in its own page, the
        // network back): that song plays, and loading the failed one would replace it. Its
        // address shows no song on other pages (an artist, an album): still reported then.
        // (m.youtube's watch already ended when its address moved on, noteOpenUrl.)
        if (w.music) {
            var shown = currentVideoId();
            if (shown && shown !== w.id) {
                openStats.last = 'moved on';
                return;
            }
        }
        openStats.failed++;
        openStats.last = why;
        failedOpenId = w.id;
        report('onOpenFailed', JSON.stringify({ videoId: w.id, why: why, ms: Date.now() - w.at }));
    }

    (function hookOpenRequests() {
        // Only the player page opens videos inside itself (the Shorts page's opens are not watched).
        if (!isPlayerRole()) return;
        // The wrappers keep the name, length and text of what they wrap.
        function likeNative(fn, native) {
            try {
                Object.defineProperty(fn, 'name', { value: native.name, configurable: true });
                Object.defineProperty(fn, 'length', { value: native.length, configurable: true });
            } catch (e) {}
            try { fn.toString = function () { return native.toString(); }; } catch (e) {}
        }
        var nativeFetch = window.fetch;
        if (typeof nativeFetch === 'function') {
            var wrapped = function (input, init) {
                var result = nativeFetch.apply(this, arguments);
                if (musicPageNav && (!musicPageNav.requested || musicPageNav.failed)) {
                    try { noteMusicPageRequest(typeof input === 'string' ? input : String((input && input.url) || input), result); } catch (e) {}
                }
                if (openWatch) {
                    try {
                        var url = typeof input === 'string' ? input : String((input && input.url) || input);
                        var kind = openRequestKind(url, init && init.body);
                        if (kind) {
                            openRequestStarted(kind);
                            result.then(function (res) { openRequestEnded(kind, res && res.ok ? 'ok' : 'bad'); }, function (e) {
                                openRequestEnded(kind, e && e.name === 'AbortError' ? 'abort' : 'network');
                            });
                        }
                    } catch (e) {}
                }
                return result;
            };
            likeNative(wrapped, nativeFetch);
            window.fetch = wrapped;
        }
        // An XHR counts from its send() (loadstart): one opened and never sent ends nothing.
        function watchXhr(xhr, kind) {
            var started = false;
            var outcome = '';
            var alive = function () { if (started) openRequestAlive(kind); };
            var onNetwork = function () { outcome = 'network'; };
            var onAbort = function () { outcome = 'abort'; };
            xhr.addEventListener('loadstart', function () { started = true; openRequestStarted(kind); }, { once: true });
            xhr.addEventListener('readystatechange', alive);
            xhr.addEventListener('progress', alive);
            xhr.addEventListener('error', onNetwork, { once: true });
            xhr.addEventListener('timeout', onNetwork, { once: true });
            xhr.addEventListener('abort', onAbort, { once: true });
            xhr.addEventListener('loadend', function () {
                xhr.removeEventListener('readystatechange', alive);
                xhr.removeEventListener('progress', alive);
                xhr.removeEventListener('error', onNetwork);
                xhr.removeEventListener('timeout', onNetwork);
                xhr.removeEventListener('abort', onAbort);
                if (started) openRequestEnded(kind, outcome || (xhr.status >= 200 && xhr.status < 300 ? 'ok' : 'bad'));
            }, { once: true });
        }
        var xhrProto = window.XMLHttpRequest && XMLHttpRequest.prototype;
        var nativeOpen = xhrProto && xhrProto.open;
        if (typeof nativeOpen === 'function') {
            var wrappedOpen = function (method, url) {
                if (openWatch) {
                    try {
                        var kind = openRequestKind(String(url), null);
                        if (kind) watchXhr(this, kind);
                    } catch (e) {}
                }
                return nativeOpen.apply(this, arguments);
            };
            likeNative(wrappedOpen, nativeOpen);
            xhrProto.open = wrappedOpen;
        }
    })();
    internals.openWatch = function () {
        var w = openWatch;
        return {
            watching: w ? { id: w.id, music: w.music, inFlight: w.inFlight, seen: w.seen, fatalSeen: w.fatalSeen, data: w.data, answered: w.answered, replied: w.replied, netFailed: w.netFailed } : null,
            stats: openStats,
            failedOpenId: failedOpenId
        };
    };
    internals.setOpenTimes = function (check, recheck, deadline, stall, musicRetry) {
        OPEN_CHECK_MS = check;
        OPEN_RECHECK_MS = recheck;
        OPEN_DEADLINE_MS = deadline;
        OPEN_STALL_MS = stall;
        if (musicRetry) OPEN_MUSIC_RETRY_MS = musicRetry;
    };

    if (document.readyState === 'loading') {
        // Styles as soon as <head> exists (avoids ad slots flashing in), the rest once parsed.
        if (document.head) {
            applyStyles();
        } else if (typeof MutationObserver === 'function') {
            var headWatcher = new MutationObserver(function () {
                if (document.head) {
                    headWatcher.disconnect();
                    applyStyles();
                }
            });
            headWatcher.observe(document, { childList: true, subtree: true });
        }
        document.addEventListener('DOMContentLoaded', start);
    } else {
        start();
    }

    // ---------------------------------------------------------------------------------------
    // 5. Native -> page API
    // ---------------------------------------------------------------------------------------
    // An in-page open: a tap on a hidden link, which YouTube's router handles like its own.
    function clickHiddenLink(href) {
        var a = document.createElement('a');
        a.href = href;
        a.style.cssText = 'position:fixed;left:0;top:0;width:1px;height:1px;opacity:0;pointer-events:none';
        document.body.appendChild(a);
        a.click();
        a.remove();
    }

    function nudgeLayout() {
        // YouTube sizes the player from window size in JS; after PiP / fullscreen transitions the
        // WebView settles over a few frames, so re-dispatch resize until it has.
        [0, 120, 300, 600, 1000].forEach(function (delay) {
            setTimeout(function () { window.dispatchEvent(new Event('resize')); }, delay);
        });
    }

    // The PiP window closed: Android stops the app before or just after PiP ends, so the nudge
    // for leaving PiP runs while the page still has the PiP window's size, and when the app comes
    // back the page settles to its real size with no nudge after it. Once (emulator, 2026-12-25;
    // not seen again in eight tries) the paused video then stayed smaller than its slot, with a
    // black strip at the right and bottom.
    // So nudge once more when the app is shown again.
    var PIP_CLOSE_STOP_MS = 2000;
    var pipEndedAt = 0;
    var relayoutWhenShown = false;
    function notePipRelayout(wasPip, wasShown) {
        var shown = config.appVisible !== false;
        if (wasPip && !config.pip) {
            pipEndedAt = Date.now();
            if (!shown) relayoutWhenShown = true;
        }
        // The other order (PiP ended, then the app stopped) on older Android versions.
        if (wasShown && !shown && !config.pip && Date.now() - pipEndedAt < PIP_CLOSE_STOP_MS) relayoutWhenShown = true;
        if (!wasShown && shown && relayoutWhenShown) {
            relayoutWhenShown = false;
            if (!config.pip) nudgeLayout();
        }
    }

    // The native video experiment: what the page stripped (stripForNative) and handed back.
    internals.nativeStrip = function () {
        return { count: nativeStrip.count, fallbacks: nativeStrip.fallbacks, revived: nativeStrip.revived, resumed: nativeStrip.resumed,
            last: nativeStrip.last, ids: Object.keys(nativeStrip.ids), letGo: Object.assign({}, nativeStrip.letGo),
            away: Object.keys(nativeStrip.away), openT: Object.assign({}, nativeStrip.openT), back: nativeStrip.back,
            revive: { waiting: nativeRevive.id, last: nativeRevive.last },
            hush: { on: !!resumeHush, guard: !!resumeGuard, pulledBack: nativeStrip.pulledBack, userSought: nativeStrip.userSought },
            hand: { id: nativeHand.id, at: nativeHand.at, userSeek: nativeHand.userSeek },
            hold: { id: nativeHold.id, held: nativeHold.held, userPaused: userPaused },
            take: { id: nativeTake.id, count: nativeTake.count },
            prep: { id: nativePrep.id, at: nativePrep.at, count: nativePrep.count, switched: nativePrep.switched, cancelled: nativePrep.cancelled,
                muted: nativePrep.muted, moves: nativePrep.moves, moved: nativePrep.moved, waits: Object.assign({}, nativeWaits),
                calledOff: nativeCalledOff, calledOffLoads: nativeCalledOffLoads, switchLoads: nativeSwitchLoads, brokenLoads: nativeSwitchBrokenLoads },
            captions: { id: captionsFor.id, last: captionsFor.last, how: captionsFor.how, tries: captionsFor.tries,
                offNext: captionsOffNext.id, offDone: captionsOffNext.done },
            seek: pendingSeek ? { id: pendingSeek.id, pos: pendingSeek.pos, applied: !!pendingSeek.applied } : null };
    };

    window.__streamShield = {
        version: 2,
        internals: internals,
        setConfig: function (next) {
            var wasPip = config.pip;
            var wasShown = config.appVisible !== false;
            var wasAdBlock = config.adBlock;
            var wasSeen = pageSeen();
            var wasHold = !!config.hold;
            var wasEndHold = config.endHold || '';
            var wasSoundOnly = soundOnly();
            for (var key in next) {
                if (Object.prototype.hasOwnProperty.call(next, key)) config[key] = next[key];
            }
            // Blocked channels or word filters changed: items already drawn are marked at once
            // (the next answers are filtered as they come), and the Short on screen looked at again.
            if (rebuildFilters() && document.body) {
                try { if (pageSeen()) markFiltered(); } catch (e) {}
                try { skipFilteredShort(); } catch (e) {}
            }
            // Another network or setting, or the app hidden / seen again: the video's quality.
            try {
                noteSoundOnly(wasSoundOnly);
                applyQuality(false);
                // Shown again (no longer covered, out of PiP): the picture back if still due.
                bringPictureBack(hookedVideo || findVideo());
            } catch (e) {}
            // Downloaded songs took over: whatever still plays here stops (the app pauses too), and
            // YouTube Music stays on its song (holdPage).
            if (config.hold && !wasHold) holdPage();
            // A video the native player gave up while paused, loaded again: kept paused.
            try { applyNativePaused(); } catch (e) {}
            // The app takes over at a song's end (or no longer does): see noteEndHold.
            if ((config.endHold || '') !== wasEndHold) try { noteEndHold(wasEndHold); } catch (e) {}
            applyStyles();
            // The Ask setting turned on or off: the button comes or goes at once.
            if (document.body) try { markAskButton(); } catch (e) {}
            // "Show dislike count" on or off: the count comes or goes at once.
            if (document.body) try { refreshDislikeCount(); } catch (e) {}
            // Seen again (back on screen, uncovered, out of PiP): tidy the page now rather than at
            // the next heartbeat.
            if (!wasSeen && pageSeen() && document.body) tick();
            if (wasAdBlock !== config.adBlock) onAdStateChanged();
            applySpeed();
            // SponsorBlock on or off, a category's mode, the page covered or shown: chips and marks follow.
            if (isPlayerRole()) try { refreshSponsor(); } catch (e) {}
            // Seen again (or out of PiP) with the Lyrics sheet open: its line at once.
            if (lyricTimes.times.length) try { checkLyricLine(); } catch (e) {}
            if (wasPip !== config.pip) {
                if (config.pip) {
                    var v = findVideo();
                    if (v && v.paused && !v.ended && !adActive && !userPaused) resumeVideo(v);
                    // Backstop for pauses that do not fire a 'pause' event (cheap; PiP only).
                    if (!pipKeeper) {
                        pipKeeper = setInterval(function () {
                            var pv = findVideo();
                            if (config.pip && !userPaused && pv && pv.paused && !pv.ended && pv.readyState >= 2) {
                                resumeVideo(pv);
                            }
                        }, 500);
                    }
                } else if (pipKeeper) {
                    clearInterval(pipKeeper);
                    pipKeeper = null;
                }
                nudgeLayout();
            }
            notePipRelayout(wasPip, wasShown);
        },
        getConfig: function () { return JSON.parse(JSON.stringify(config)); },
        setSponsorSegments: function (videoId, segments) {
            sponsor = { videoId: String(videoId || ''), segments: normalizeSponsorSegments(segments) };
            // The app looks up every video that plays (also one without parts): another video's
            // parts end what was undone on the last one, so coming back to it skips again.
            if (sponsorUndone.videoId !== sponsor.videoId) sponsorUndone = { videoId: sponsor.videoId, ids: {} };
            refreshSponsor();
        },
        // "Show dislike count": Return YouTube Dislike's estimate for a video (count null: none
        // known), shown by its Dislike button while it is the one on screen (section 9).
        setDislikes: function (videoId, count) {
            if (!noteDislikeCount(videoId, count)) return;
            if (document.body) try { refreshDislikeCount(); } catch (e) {}
        },
        // The app's banner Undo (the page could not show its own chip): true if it was undone.
        sponsorUndo: function (id) {
            return undoSponsor(id);
        },
        // The native video experiment: the app's player gave the video up (see stripForNative).
        // [play] false: the app's video was paused (or closed), and stays paused here.
        nativeFallback: function (id, startSec, play) {
            return nativeFallback(id, startSec, play);
        },
        // The app's player takes over the video this page's player has (JSON: s, t, d, e; see
        // nativeTakeOver): it is paused here and loaded again without its streams.
        nativeTakeOver: function (id) {
            return nativeTakeOver(id);
        },
        // Make-before-break (the app's NativeSwitchRule): YouTube's hold-back for [id] after a
        // fresh answer (ms; 0: no pre-roll scheduled), from the response stripped at the open.
        nativePrerollWait: function (id) {
            return nativeWaits[String(id || '')] || 0;
        },
        // The page's player loads [id] paused and muted at startSec while the app's plays on:
        // 'ok', 'gone' (another video shown), 'no' (no player).
        nativePrepare: function (id, startSec) {
            return nativePrepare(id, startSec);
        },
        // How the prepared video is doing (JSON: s ready / loading / stuck / gone, t, rs, f, be).
        nativePrepareState: function (id) {
            return nativePrepareState(id);
        },
        // The switch: the app's player has stopped; this one plays from startSec ([play] false:
        // stays paused), with sound; [online] false: the network is gone. 'ok', 'gone', 'no' (nothing prepared here).
        nativeSwitch: function (id, startSec, play, online) {
            return nativeSwitch(id, startSec, play, online);
        },
        // The prepared video moves to startSec (the page got ready after the app's position had
        // passed the point): 'ok', 'gone', 'no'.
        nativeRetarget: function (id, startSec) {
            return nativeRetarget(id, startSec);
        },
        // The app no longer switches to it (another video opened): it stays paused here.
        nativePrepareCancel: function (id, appPlaysOn) {
            return nativePrepareCancel(id, appPlaysOn);
        },
        // Captions for a video handed over from the app's player (see showCaptionsFor).
        showCaptionsFor: function (id) {
            return showCaptionsFor(id);
        },
        // The app's native CC button: captions on or off, saved as YouTube's own choice.
        setCaptionsChosen: function (on) {
            return setCaptionsChosen(!!on);
        },
        // The app's player drew the video's first frame (the page's own player has no picture):
        // what waits for the first frame here (the Ask ✦'s entrance) goes on.
        nativeFrame: function (id) {
            id = String(id || '');
            if (!id || currentVideoId() !== id || frameShownFor === id) return 'no';
            noteFirstFrame(id);
            return 'ok';
        },
        // The app's player let the video go without a fallback, at startSec (reviveStripped);
        // openT: the t= the app opened it with (-1: none; noteNativeKept).
        nativeLetGo: function (id, startSec, openT) {
            return nativeLetGo(id, startSec, openT);
        },
        // What this page's player does with a video handed over from the app's (JSON; the app's
        // handover watch): playing / paused / loading / stuck / gone, its time, a user's seek.
        nativeHandoverState: function (id) {
            return nativeHandoverState(id);
        },
        // The video after [id] that the watch-next response named, as an address ('' when none):
        // the app opens it after a native video's end ([auto]: Autoplay rules, as the page's own
        // end-of-video advance: a mix's or playlist's next item always, a suggestion only with
        // Autoplay on) or on Next. The page's own player, without streams, does not move on.
        nextAfter: function (id, auto) {
            var info = nextByVideo[String(id || '')];
            if (!info) return '';
            if (auto && !config.autoplay && !info.inPlaylist) return '';
            return nextVideoUrl(info);
        },
        play: function () {
            // The app sends this only when the page is its player again.
            var wasHold = !!config.hold;
            config.hold = false;
            userPaused = false;
            endHandoverPaused();
            // The Shorts tab: applied once the page is shown and YouTube has the video (section 17).
            if (isShortsRole()) return playShortWhenShown();
            resumeOrReload(findVideo(), wasHold);
        },
        pause: function () {
            userPaused = true;
            endShortPlayWait();
            cancelAutoAdvance();
            clearAdvanceFlag();
            var v = findVideo();
            if (v) pauseVideo(v);
        },
        togglePlay: function () {
            var v = findVideo();
            if (!v) return;
            if (v.paused) {
                var wasHold = !!config.hold;
                config.hold = false;
                userPaused = false;
                endHandoverPaused();
                resumeOrReload(v, wasHold);
            } else {
                userPaused = true;
                cancelAutoAdvance();
                clearAdvanceFlag();
                pauseVideo(v);
            }
        },
        // The app is about to send the tap that opens upright full screen (see the top).
        armUprightFullscreen: function () {
            if (document.fullscreenElement || document.webkitFullscreenElement) return false;
            uprightArmedUntil = Date.now() + 1500;
            return true;
        },
        exitFullscreen: function () {
            try {
                if (document.fullscreenElement) document.exitFullscreen();
                else if (document.webkitFullscreenElement) document.webkitExitFullscreen();
            } catch (e) {}
        },
        nudgeLayout: nudgeLayout,
        next: next,
        previous: previous,
        reportState: function () { reportState(true); },
        // The app changed a subscription: show the new state on the page's buttons.
        refreshSubscribeButtons: function () {
            subCache = {};
            markSubscribeButtons();
        },
        // The app's Ask sheet wants the video's captions (reported through onAskTranscript).
        askTranscript: function (videoId) {
            fetchTranscript(String(videoId || ''));
        },
        // The app's Lyrics sheet shows synced lyrics of [videoId]: the lines' start times (ms of
        // media time, in order). The line playing is reported when it changes (onLyricLine).
        setLyricTimes: function (videoId, times) {
            setLyricTimes(videoId, times);
        },
        // The sheet closed (or shows another song, or lyrics without times): no more reports.
        clearLyricTimes: function () {
            setLyricTimes('', []);
        },
        // A swipe down on YouTube Music's song screen goes back to the page under the song: the
        // page goes back in its history with its own collapse animation cut short (for a second).
        // False (nothing done) anywhere else: the app goes back itself.
        quickMusicBack: function () {
            return quickMusicBack();
        },
        // YouTube Music's Up next / Lyrics / Related panel pulled up over the song screen goes
        // down to the player view ([why]: 'back', 'shown', 'hidden', 'open'). True when it was up and is
        // down now; false anywhere else (the app's Back then does what it does without a panel).
        closeMusicPanel: function (why) {
            return closeMusicPanel(why);
        },
        // A time in an Ask answer was tapped, or a line in the Lyrics sheet (fractional seconds):
        // jump the video there.
        seekTo: function (seconds) {
            var s = Math.max(0, Number(seconds) || 0);
            var p = hookedPlayer || findPlayer();
            if (p && typeof p.seekTo === 'function') {
                try { p.seekTo(s, true); return; } catch (e) {}
            }
            var v = findVideo();
            if (v) v.currentTime = s;
        },
        // The app's likes / dislikes changed: show the new state on the page's buttons.
        refreshLikeButtons: function () {
            likeCache = { id: '', value: null, at: 0 };
            try { markShortsActions(); } catch (e) {}
            markLikeButtons();
            try { markMusicLike(); } catch (e) {}
        },
        // Back in the Shorts tab: closes a panel open over the Short (true), else false (the app
        // goes back itself).
        shortsBack: function () {
            try { return shortsBack(); } catch (e) { return false; }
        },
        // The app opened a song's page itself (back from downloaded songs when the connection
        // returned), or loaded a queued video while hidden ([how] 'app queue', for Diagnostics):
        // start it although nobody tapped it, as after autoplay moved on.
        autoStart: function (how) {
            noteAdvance(typeof how === 'string' && how ? how : 'app');
            var v = hookedVideo || findVideo();
            if (v) resumeAfterAdvance(v);
        },
        // YouTube Music after the app reloaded the page: play the song that was playing, from
        // where it was, through the player's own API (the page stays where it is). Reports
        // 'ok' once it plays, otherwise 'fail' (the app then opens the song's page).
        resumeMusic: function (videoId, pos) {
            var id = String(videoId || '');
            var start = Number(pos) || 0;
            var tries = 0;
            var called = false;
            (function attempt() {
                var p = findPlayer();
                if (!called && p && typeof p.loadVideoById === 'function') {
                    called = true;
                    userPaused = false;
                    try { p.loadVideoById({ videoId: id, startSeconds: start }); } catch (e) {
                        try { p.loadVideoById(id, start); } catch (e2) {}
                    }
                }
                var v = findVideo();
                var now = currentVideoId() || (details && details.videoId) || '';
                if (called && v && !v.paused && now === id) { report('onResumeResult', 'ok'); return; }
                if (++tries < 24) setTimeout(attempt, 250); else report('onResumeResult', 'fail');
            })();
        },
        // Songs into YouTube Music's own queue (the app's Play next / Add to queue, the rest of a
        // long playlist): JSON {ids, at: 'next' | 'end', after, openIfEmpty}. 'ok': taken (added in
        // order, [after] once that song plays with its queue; a queue that does not grow is reported
        // with onMusicQueueFailed); 'no': no YouTube Music page here (the app plays them).
        musicQueueAdd: function (json) {
            try { return musicQueueAdd(json); } catch (e) { return 'no'; }
        },
        // The app opened the song [videoId]: start it once it can play if YouTube Music leaves it
        // unstarted (see startIfPending).
        startWhenReady: function (videoId) {
            pendingStart = { id: String(videoId || ''), until: Date.now() + START_PENDING_MS };
            lastPendingTryAt = 0;
            startIfPending();
        },
        // Seek to [pos] once the video [videoId] has loaded (within 20 s); a video that had not
        // played yet is checked again when it starts (applyPendingSeek).
        seekWhenReady: function (videoId, pos) {
            pendingSeek = { id: String(videoId || ''), pos: Number(pos) || 0, until: Date.now() + 20000 };
            applyPendingSeek();
        },
        // A YouTube Music search, artist, album or playlist page the app opens, inside the loaded
        // YouTube Music page (openMusicPageInPage): 'ok' (navigating; musicPageGoing() then says
        // how it goes: 'yes', 'waiting', 'failed', 'network' or 'no'), 'same' (shown already) or 'no' (not YouTube Music, no
        // YouTube Music app yet, or not such a page: the app loads the address). Unlike openInPage
        // it leaves config.hold alone: a page is not a song, downloaded songs standing in go on.
        // [again] true: once more after its request failed (the address shown is then no reason for 'same').
        openMusicPage: function (url, again) {
            return openMusicPageInPage(url, again === true);
        },
        musicPageGoing: function () {
            return musicPageGoing();
        },
        // Opens a video inside this already-loaded m.youtube.com page, the way a tapped related
        // video opens (YouTube's own router handles a click on a /watch link), instead of the app
        // reloading the whole site: it plays ~0.4 s and shows its title ~1 s sooner. The link
        // keeps the app's &t= (YouTube honours it, so resuming needs nothing more).
        // 'ok': navigating (watched until its page is there, section 16); 'same': this video is
        // already the page's; 'watching': it is still coming from an earlier open (watched); 'no':
        // not possible here (another site, no YouTube app shell yet, not a watch link, or this
        // video's page never came) - the app loads the page. [how] ('app queue'): a video the app
        // opens by itself (its play queue: a video's end, "next" from the lock screen,
        // notification or PiP window), see openingByApp.
        openInPage: function (url, how) {
            // The app opens a video here only when the page is its player again.
            config.hold = false;
            try {
                if (isBrowsePage() || !document.body) return 'no';
                var music = new URL(String(url), location.href);
                if (isMusicSite() && music.hostname === 'music.youtube.com') return openMusicInPage(music);
                if (!isMobileYouTube) return 'no';
                if (!document.querySelector('ytm-app')) return 'no';
                var target = new URL(String(url), location.href);
                if (!/(^|\.)youtube\.com$/.test(target.hostname) || target.hostname === 'music.youtube.com') return 'no';
                // The Shorts tab opens a Short the same way (another Short from the app, e.g. a
                // link): YouTube's router plays it in the loaded carousel.
                if (isShortsRole()) {
                    var shortId = (/^\/shorts\/([A-Za-z0-9_-]{11})/.exec(target.pathname) || [])[1];
                    if (!shortId || !document.querySelector('shorts-page, ytm-app')) return 'no';
                    if (shortId === currentVideoId()) return 'same';
                    // Opened on purpose: never skipped by the filters (section 19).
                    shortsExempt[shortId] = true;
                    clickHiddenLink('/shorts/' + shortId);
                    return 'ok';
                }
                if (target.pathname !== '/watch') return 'no';
                var id = target.searchParams.get('v');
                if (!id) return 'no';
                if (id === currentVideoId()) {
                    // Still coming from an earlier open (a second tap while it loads): the app
                    // keeps looking after that open; clicking again would only start it over.
                    if (openWatch && openWatch.id === id) return 'watching';
                    // Its page never came (section 16): the app loads it.
                    return watchPageDrawn() && id !== failedOpenId ? 'same' : 'no';
                }
                if (typeof how === 'string' && how) openingByApp(id);
                // Watched from before the click: YouTube's router sends its request inside it.
                watchOpen(id, false);
                clickHiddenLink('/watch' + target.search);
                return 'ok';
            } catch (e) {
                return 'no';
            }
        }
    };
})();

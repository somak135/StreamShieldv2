// Headless-Chromium tests for app/src/main/assets/shield.js against mock YouTube pages.
//
// Run:  NODE_PATH=$(npm root -g) node tools/shield-js-test/shield.test.mjs [path/to/clip.webm]
// Needs the `playwright` package and a Chromium build. If no clip is given, one is generated
// with ffmpeg (a 30 s VP8/Opus test pattern).

import { createRequire } from 'node:module';
import { execFileSync } from 'node:child_process';
import { existsSync, mkdtempSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const require = createRequire(import.meta.url);
const { chromium } = require('playwright');

const here = path.dirname(fileURLToPath(import.meta.url));
const shieldJs = readFileSync(path.join(here, '../../app/src/main/assets/shield.js'), 'utf8');

let clipPath = process.argv[2];
if (!clipPath || !existsSync(clipPath)) {
    clipPath = path.join(mkdtempSync(path.join(tmpdir(), 'shield-')), 'clip.webm');
    execFileSync('ffmpeg', ['-loglevel', 'error', '-y', '-f', 'lavfi', '-i', 'testsrc=size=320x180:rate=15',
        '-f', 'lavfi', '-i', 'sine=frequency=440', '-t', '30', '-c:v', 'libvpx', '-b:v', '200k',
        '-c:a', 'libopus', '-shortest', clipPath]);
}
const clip = readFileSync(clipPath);

const PLAYER_RESPONSE_WITH_ADS = {
    responseContext: { serviceTrackingParams: [] },
    playabilityStatus: { status: 'OK' },
    streamingData: { formats: [] },
    videoDetails: { videoId: 'abc123def45', title: 'Test video', author: 'Test Channel', channelId: 'UCtestchannel000000000AA',
        lengthSeconds: '30', viewCount: '1234', keywords: ['Test Topic', 'another tag'] },
    microformat: { playerMicroformatRenderer: { category: 'Music' } },
    adPlacements: [{ adPlacementRenderer: { kind: 'AD_PLACEMENT_KIND_START' } }],
    playerAds: [{ playerLegacyDesktopWatchAdsRenderer: {} }],
    adSlots: [{ adSlotRenderer: {} }],
    auxiliaryUi: { messageRenderers: {
        enforcementMessageViewModel: { title: 'Ad blockers are not allowed' },
        upsellDialogRenderer: { dialogMessage: 'Get the best experience' }
    } }
};

const BROWSE_RESPONSE_WITH_ADS = {
    responseContext: {},
    contents: {
        singleColumnBrowseResultsRenderer: {
            tabs: [{
                tabRenderer: {
                    content: {
                        richGridRenderer: {
                            contents: [
                                { richItemRenderer: { content: { videoRenderer: { videoId: 'real1' } } } },
                                { richItemRenderer: { content: { adSlotRenderer: { slotId: 'ad' } } } },
                                { itemSectionRenderer: { contents: [{ promotedSparklesWebRenderer: {} }] } },
                                { itemSectionRenderer: { contents: [{ videoWithContextRenderer: { videoId: 'real2' } }] } },
                                { richItemRenderer: { content: { videoRenderer: { videoId: 'real3' } } } }
                            ]
                        }
                    }
                }
            }]
        }
    }
};

function watchPage() {
    return `<!doctype html><html><head><title>Test video - YouTube</title>
<script>var ytInitialPlayerResponse = ${JSON.stringify(PLAYER_RESPONSE_WITH_ADS)};</script>
<script>
  window.__pageSaw = {
    adPlacements: ytInitialPlayerResponse.adPlacements,
    playerAds: ytInitialPlayerResponse.playerAds,
    enforcement: ytInitialPlayerResponse.auxiliaryUi.messageRenderers.enforcementMessageViewModel,
    upsell: ytInitialPlayerResponse.auxiliaryUi.messageRenderers.upsellDialogRenderer,
    videoId: ytInitialPlayerResponse.videoDetails.videoId,
    bg: ytInitialPlayerResponse.playabilityStatus.backgroundability
  };
  // What YouTube's player would read when it starts (video quality tests).
  window.__storedQualityAtStart = localStorage.getItem('yt-player-quality');
  // ...and its caption choice (captions only when chosen).
  window.__captionsAtStart = localStorage.getItem('yt-player-caption-persistence');
  window.__visibilityEvents = 0;
  window.__inputBlurEvents = 0;
  window.__resizeEvents = 0;
  window.__skipAdCalls = 0;
  window.__nextCalls = 0;
  window.__prevCalls = 0;
  if (navigator.mediaSession) {
    navigator.mediaSession.setActionHandler('nexttrack', function () { window.__nextCalls++; });
    navigator.mediaSession.setActionHandler('previoustrack', function () { window.__prevCalls++; });
  }
  document.addEventListener('visibilitychange', function () { window.__visibilityEvents++; });
  window.addEventListener('resize', function () { window.__resizeEvents++; });
</script>
</head><body>
<ytm-mobile-topbar-renderer>
  <a id="topbarLogo" href="/">YouTube</a>
  <button id="topbarSearch" aria-label="Search YouTube"></button>
  <ytm-button-renderer id="openAppRenderer"><button>Open App</button></ytm-button-renderer>
  <ytm-button-renderer id="signInRenderer"><a href="/signin">Sign in</a></ytm-button-renderer>
</ytm-mobile-topbar-renderer>
<div id="movie_player" class="html5-video-player playing-mode">
  <video src="/clip.webm" playsinline></video>
</div>
<div class="slim-video-information-title">Test video</div>
<div class="slim-owner-icon-and-title"><div class="subhead">Test Channel</div></div>
<ytm-subscribe-button-renderer><button id="subBtn" aria-label="Subscribe to Test Channel."><span id="subLabel">Subscribe</span></button></ytm-subscribe-button-renderer>
<button id="subsTab">Subscriptions</button>
<ytm-promoted-sparkles-web-renderer id="feedAd">Sponsored</ytm-promoted-sparkles-web-renderer>
<ytm-rich-item-renderer id="realItem">Real video</ytm-rich-item-renderer>
<yt-video-metadata-carousel-view-model id="kidsCarousel">
  <div id="kidsTitle" class="ytVideoMetadataCarouselViewModelTitleSection">Try YouTube Kids</div>
  <div class="ytVideoMetadataCarouselViewModelCarouselContainer">
    <yt-carousel-item-view-model id="kidsSlide"><a href="https://ytkids.app.goo.gl/x">Open app</a></yt-carousel-item-view-model>
    <yt-carousel-item-view-model id="commentsOffSlide"><yt-comments-entry-point-message-view-model>Comments are turned off.</yt-comments-entry-point-message-view-model></yt-carousel-item-view-model>
  </div>
</yt-video-metadata-carousel-view-model>
<ytm-pivot-bar-renderer id="pivotBar">Home Shorts Subscriptions You</ytm-pivot-bar-renderer>
<a id="videoLink" href="/watch?v=other123456"><span id="videoLinkTitle">Other video</span></a>
<a id="channelLink" href="/@testchannel">Test Channel</a>
<form id="searchForm" action="/results"><input id="ytSearch" class="searchbox-input" name="search_query" placeholder="Search YouTube"></form>
<input id="search"><button id="other">x</button>
<script>document.getElementById('search').addEventListener('blur', function () { window.__inputBlurEvents++; });
document.getElementById('movie_player').skipAd = function () { window.__skipAdCalls++; };
window.__signIn = 0; window.__subsTab = 0;
document.getElementById('subBtn').addEventListener('click', function () { window.__signIn++; });
document.getElementById('subsTab').addEventListener('click', function () { window.__subsTab++; });</script>
</body></html>`;
}

function bridgeInit(config) {
    return `
    window.__bridgeLog = [];
    window.StreamShieldBridge = {
      getConfig: function () { return ${JSON.stringify(JSON.stringify(config))}; },
      onAdBlocked: function (kind) { window.__bridgeLog.push(['ad', kind]); },
      onState: function (json) { window.__bridgeLog.push(['state', JSON.parse(json)]); },
      onSpeedChanged: function (s) { window.__bridgeLog.push(['speed', s]); },
      onSponsorSkipped: function (s) { window.__bridgeLog.push(['sponsor', s]); },
      onHomeLogo: function (u) { window.__bridgeLog.push(['home', u]); },
      onMusicMinimize: function (u) { window.__bridgeLog.push(['musicMinimize', u]); },
      onMusicSwipeCandidate: function (j) { window.__bridgeLog.push(['musicSwipe', JSON.parse(j)]); },
      onOpenVideo: function (u) { window.__bridgeLog.push(['openVideo', u]); },
      onOpenBrowse: function (u) { window.__bridgeLog.push(['openBrowse', u]); },
      onSubscribeTap: function (j) { window.__bridgeLog.push(['subscribeTap', JSON.parse(j)]); },
      isSubscribed: function (j) {
        var k = JSON.parse(j);
        return !!(window.__subscribedKeys && (window.__subscribedKeys[k.id] || window.__subscribedKeys[k.path]));
      },
      onPull: function (s) { window.__bridgeLog.push(['pull', s]); },
      onPullEnd: function (j) { window.__bridgeLog.push(['pullEnd', JSON.parse(j)]); },
      onResumeResult: function (s) { window.__bridgeLog.push(['resume', s]); },
      onLikeTap: function (j) { window.__bridgeLog.push(['likeTap', JSON.parse(j)]); },
      onMusicQueue: function (j) { window.__bridgeLog.push(['musicQueue', JSON.parse(j)]); },
      onMusicQueueFailed: function (j) { window.__bridgeLog.push(['musicQueueFailed', JSON.parse(j)]); },
      onRelatedList: function (j) { window.__bridgeLog.push(['related', JSON.parse(j)]); },
      onUprightFullscreen: function () { window.__bridgeLog.push(['upright']); },
      onUprightCandidate: function () { window.__bridgeLog.push(['uprightCandidate']); },
      onFullscreenLaidOut: function (s) { window.__bridgeLog.push(['fullscreenLaidOut', s]); },
      onMusicUpcoming: function (j) { window.__bridgeLog.push(['musicUpcoming', JSON.parse(j)]); },
      onVideoTopics: function (j) { window.__bridgeLog.push(['topics', JSON.parse(j)]); },
      onChannelAvatars: function (j) { window.__bridgeLog.push(['avatars', JSON.parse(j)]); },
      onShareLink: function (u) { window.__bridgeLog.push(['share', u]); },
      onSaveVideo: function (id) { window.__bridgeLog.push(['saveVideo', id]); },
      onAsk: function (id) { window.__bridgeLog.push(['ask', id]); },
      onAskTranscript: function (j) { window.__bridgeLog.push(['askTranscript', JSON.parse(j)]); },
      onBotCheck: function (j) { window.__bridgeLog.push(['botCheck', JSON.parse(j)]); },
      onOpenFailed: function (j) { window.__bridgeLog.push(['openFailed', JSON.parse(j)]); },
      onOpenArrived: function (j) { window.__bridgeLog.push(['openArrived', JSON.parse(j)]); },
      onLyricsInfo: function (j) { window.__bridgeLog.push(['lyricsInfo', JSON.parse(j)]); },
      onLyricLine: function (j) { window.__bridgeLog.push(['lyricLine', JSON.parse(j)]); },
      likeState: function (id) { return (window.__likeStates && window.__likeStates[id]) || ''; },
      resumeAt: function (id) { return (window.__resumeAt && window.__resumeAt[id]) || 0; }
    };`;
}

let failures = 0;
let passes = 0;
function check(name, condition, detail) {
    if (condition) {
        passes++;
        console.log(`  ok   ${name}`);
    } else {
        failures++;
        console.log(`  FAIL ${name}${detail !== undefined ? ' -> ' + JSON.stringify(detail) : ''}`);
    }
}

const browser = await chromium.launch({
    args: ['--autoplay-policy=no-user-gesture-required']
});

// Watch-next responses (/youtubei/v1/next?kind=...) for the autoplay-while-hidden tests.
function nextResponse(kind) {
    const next = { watchEndpoint: { videoId: 'nextVid0001', playlistId: 'RDabc', index: 3 } };
    const item = (videoId, index, list) => ({ playlistPanelVideoRenderer: { videoId,
        navigationEndpoint: { watchEndpoint: { videoId, playlistId: list, index } } } });
    if (kind === 'mweb-related') {
        // m.youtube.com's related list (shape seen on the live site, 21 Dec 2026): a
        // videoWithContextRenderer per video (title in "headline", no upload age), the same
        // videos again as end-screen suggestions (with the age); a live stream, a Short and the
        // video itself are left out.
        const vwc = (videoId, n, extra) => ({ videoWithContextRenderer: Object.assign({ videoId,
            headline: { runs: [{ text: 'Related ' + n }] },
            shortBylineText: { runs: [{ text: 'Channel ' + n, navigationEndpoint: { browseEndpoint: { browseId: 'UCchan' + String(n).padStart(18, '0') } } }] },
            lengthText: { runs: [{ text: '4:1' + n }] },
            shortViewCountText: { runs: [{ text: n + '.2M views' }] },
            thumbnailOverlays: [{ thumbnailOverlayTimeStatusRenderer: { style: 'DEFAULT', text: { runs: [{ text: '4:1' + n }] } } }] }, extra || {}) });
        const end = (videoId, n) => ({ endScreenVideoRenderer: { videoId, title: { runs: [{ text: 'Related ' + n }] },
            shortBylineText: { runs: [{ text: 'Channel ' + n }] }, lengthInSeconds: 250 + n,
            publishedTimeText: { runs: [{ text: n + ' days ago' }] } } });
        const noBylineLink = vwc('relatedVid3', 3);
        noBylineLink.videoWithContextRenderer.shortBylineText = { runs: [{ text: 'Channel 3' }] };
        noBylineLink.videoWithContextRenderer.channelThumbnail = { channelThumbnailWithLinkRenderer: {
            navigationEndpoint: { browseEndpoint: { browseId: 'UCchan000000000000000003' } } } };
        return { responseContext: {}, currentVideoEndpoint: { watchEndpoint: { videoId: 'abc123def45' } },
            contents: { singleColumnWatchNextResults: { results: { results: { contents: [{ itemSectionRenderer: { contents: [
                vwc('relatedVid1', 1), vwc('abc123def45', 9), vwc('relatedVid2', 2), noBylineLink,
                vwc('liveVideo01', 4, { thumbnailOverlays: [{ thumbnailOverlayTimeStatusRenderer: { style: 'LIVE' } }] }),
                vwc('shortVideo1', 5, { thumbnailOverlays: [{ thumbnailOverlayTimeStatusRenderer: { style: 'SHORTS' } }] })
            ] } }] } } } },
            playerOverlays: { playerOverlayRenderer: { endScreen: { watchNextEndScreenRenderer: { results: [
                end('relatedVid2', 2), end('relatedVid6', 6)] } } } } };
    }
    if (kind === 'music-radio') {
        // A YouTube Music radio as the live site sends it: titles, bylines (artist with its
        // channel, album, year), lengths; started from seedSong001, now playing radioSong02.
        const song = (videoId, n, selected) => ({ playlistPanelVideoRenderer: {
            videoId, selected: !!selected,
            title: { runs: [{ text: 'Song ' + n }] },
            shortBylineText: { runs: [{ text: 'Artist ' + n, navigationEndpoint: { browseEndpoint: { browseId: 'UCartist' + String(n).padStart(16, '0') } } }] },
            longBylineText: { runs: [{ text: 'Artist ' + n }, { text: ' \u2022 ' }, { text: 'Album' }, { text: ' \u2022 ' }, { text: '2021' }] },
            lengthText: { runs: [{ text: n === 3 ? '1:02:03' : '3:4' + n }] },
            navigationEndpoint: { watchEndpoint: { videoId, playlistId: 'RDAMVMseedSong001', index: n } } } });
        const wrapped = (videoId, n) => ({ playlistPanelVideoWrapperRenderer: { primaryRenderer: song(videoId, n) } });
        return { responseContext: {}, contents: { singleColumnMusicWatchNextResultsRenderer: { tabbedRenderer: {
            watchNextTabbedResultsRenderer: { tabs: [{ tabRenderer: { content: { musicQueueRenderer: { content: {
                playlistPanelRenderer: { playlistId: 'RDAMVMseedSong001', contents: [
                    song('seedSong001', 0), wrapped('radioSong01', 1), song('radioSong02', 2, true),
                    song('radioSong03', 3), song('radioSong01', 1), song('radioSong04', 4)] }
                } } } } }] } } } } };
    }
    if (kind === 'music-lyrics' || kind === 'music-nolyrics') {
        // YouTube Music's watch-next answer with its tabs (shape seen on the live site, 25 Dec
        // 2026): the current song's own title and artists, and a "Lyrics" tab naming the song's
        // lyrics (unselectable when YouTube has none for it).
        const song = { playlistPanelVideoRenderer: { videoId: 'abc123def45', selected: true,
            title: { runs: [{ text: 'Despacito' }] },
            shortBylineText: { runs: [{ text: 'Luis Fonsi & Daddy Yankee' }] },
            longBylineText: { runs: [{ text: 'Luis Fonsi & Daddy Yankee' }, { text: ' \u2022 ' }, { text: 'Despacito' }, { text: ' \u2022 ' }, { text: '2017' }] },
            lengthText: { runs: [{ text: '3:49' }] },
            navigationEndpoint: { watchEndpoint: { videoId: 'abc123def45', playlistId: 'RDAMVMabc123def45' } } } };
        const lyricsTab = { tabRenderer: { title: 'Lyrics', endpoint: { browseEndpoint: { browseId: 'MPLYt_78js9pEDBUZ-1',
            browseEndpointContextSupportedConfigs: { browseEndpointContextMusicConfig: { pageType: 'MUSIC_PAGE_TYPE_TRACK_LYRICS' } } } } } };
        if (kind === 'music-nolyrics') lyricsTab.tabRenderer.unselectable = true;
        return { responseContext: {}, currentVideoEndpoint: { watchEndpoint: { videoId: 'abc123def45' } },
            contents: { singleColumnMusicWatchNextResultsRenderer: { tabbedRenderer: { watchNextTabbedResultsRenderer: { tabs: [
                { tabRenderer: { title: 'Up next', content: { musicQueueRenderer: { content: { playlistPanelRenderer: {
                    playlistId: 'RDAMVMabc123def45', contents: [song] } } } } } },
                lyricsTab,
                { tabRenderer: { title: 'Related', endpoint: { browseEndpoint: { browseId: 'MPTRt_78js9pEDBUZ-1' } } } }
            ] } } } } };
    }
    if (kind === 'music-menu') {
        // YouTube Music's song menu as the live site sends it with the queue (25 Dec 2026, signed
        // out): "Add to liked songs" is a toggle with the FAVORITE / UNFAVORITE icons that opens
        // a sign-in prompt; Save to playlist and Report ask to sign in too.
        const modal = (title) => ({ modalEndpoint: { modal: { modalWithTitleAndButtonRenderer: { title: { runs: [{ text: title }] },
            button: { buttonRenderer: { text: { runs: [{ text: 'Sign in' }] }, navigationEndpoint: { signInEndpoint: { hack: true } } } } } } } });
        const menu = (liked, videoId) => ({ menuRenderer: { items: [
            { menuNavigationItemRenderer: { text: { runs: [{ text: 'Start mix' }] }, icon: { iconType: 'MIX' },
                navigationEndpoint: { watchEndpoint: { videoId, playlistId: 'RDAMVM' + videoId } } } },
            { menuServiceItemRenderer: { text: { runs: [{ text: 'Play next' }] }, icon: { iconType: 'QUEUE_PLAY_NEXT' },
                serviceEndpoint: { queueAddEndpoint: { queueTarget: { videoId, onEmptyQueue: { watchEndpoint: { videoId } } },
                    queueInsertPosition: 'INSERT_AFTER_CURRENT_VIDEO' } } } },
            { toggleMenuServiceItemRenderer: { defaultText: { runs: [{ text: 'Zu Lieblingssongs hinzufügen' }] }, defaultIcon: { iconType: 'FAVORITE' },
                defaultServiceEndpoint: modal('Like this song'), toggledText: { runs: [{ text: 'Remove from liked songs' }] },
                toggledIcon: { iconType: 'UNFAVORITE' }, isToggled: liked } },
            { toggleMenuServiceItemRenderer: { defaultText: { runs: [{ text: 'Save to library' }] }, defaultIcon: { iconType: 'LIBRARY_ADD' },
                toggledIcon: { iconType: 'LIBRARY_SAVED' } } },
            { menuNavigationItemRenderer: { text: { runs: [{ text: 'Save to playlist' }] }, icon: { iconType: 'ADD_TO_PLAYLIST' },
                navigationEndpoint: modal('Save this for later') } },
            { menuNavigationItemRenderer: { text: { runs: [{ text: 'Go to artist' }] }, icon: { iconType: 'ARTIST' },
                navigationEndpoint: { browseEndpoint: { browseId: 'UCartist0000000000000009' } } } },
            { menuServiceItemRenderer: { text: { runs: [{ text: 'Report' }] }, icon: { iconType: 'FLAG' }, serviceEndpoint: modal('Need to report the video?') } }
        ] } });
        const song = (videoId, selected) => ({ playlistPanelVideoRenderer: { videoId, selected,
            title: { runs: [{ text: 'Song ' + videoId }] }, menu: menu(false, videoId),
            shortBylineText: { runs: [{ text: 'Artist ' + videoId, navigationEndpoint: { browseEndpoint: { browseId: 'UCartist0000000000000007' } } }] },
            lengthText: { runs: [{ text: '3:21' }] },
            navigationEndpoint: { watchEndpoint: { videoId, playlistId: 'RDAMVMabc123def45' } } } });
        // A search result's song row (musicResponsiveListItemRenderer): title, then "Song • 2:45"
        // with the artist linked in another layout.
        const row = { musicResponsiveListItemRenderer: { playlistItemData: { videoId: 'rowSong0001' }, menu: menu(false, 'rowSong0001'),
            flexColumns: [
                { musicResponsiveListItemFlexColumnRenderer: { text: { runs: [{ text: 'Row song' }] } } },
                { musicResponsiveListItemFlexColumnRenderer: { text: { runs: [{ text: 'Song' }, { text: ' \u2022 ' },
                    { text: 'Row Artist', navigationEndpoint: { browseEndpoint: { browseId: 'UCrowartist0000000000001' } } }, { text: ' \u2022 ' }, { text: '2:45' }] } } }
            ] } };
        return { responseContext: {}, contents: { singleColumnMusicWatchNextResultsRenderer: { tabbedRenderer: {
            watchNextTabbedResultsRenderer: { tabs: [{ tabRenderer: { content: { musicQueueRenderer: { content: {
                playlistPanelRenderer: { playlistId: 'RDAMVMabc123def45', contents: [song('abc123def45', true),
                    { playlistPanelVideoWrapperRenderer: { primaryRenderer: song('nextSong001', false) } }] } } } } } }] } } } },
            playerOverlays: { playerOverlayRenderer: { actions: [menu(true, 'abc123def45')] } },
            results: { musicShelfRenderer: { contents: [row] } } };
    }
    if (kind === 'music-queue-save') {
        // Up next's header as the live site sends it signed out (26 Dec 2026): "Playing from
        // <list>" and a "Save" chip that opens a sign-in modal (next to saveQueueToPlaylistCommand).
        // The second chip stands for one that does not ask to sign in (signed in, or another chip).
        const chip = (text, endpoint) => ({ chipCloudChipRenderer: { style: { styleType: 'STYLE_TRANSPARENT' }, text: { runs: [{ text }] },
            navigationEndpoint: endpoint, icon: { iconType: 'ADD_TO_PLAYLIST' }, uniqueId: text } });
        const signIn = { modalEndpoint: { modal: { modalWithTitleAndButtonRenderer: { title: { runs: [{ text: 'Für später speichern' }] },
            button: { buttonRenderer: { text: { runs: [{ text: 'Anmelden' }] }, navigationEndpoint: { signInEndpoint: { hack: true } } } } } } },
            saveQueueToPlaylistCommand: {} };
        return { responseContext: {}, contents: { singleColumnMusicWatchNextResultsRenderer: { tabbedRenderer: {
            watchNextTabbedResultsRenderer: { tabs: [{ tabRenderer: { content: { musicQueueRenderer: {
                header: { musicQueueHeaderRenderer: { title: { runs: [{ text: 'Wiedergabe von' }] }, subtitle: { runs: [{ text: 'SS Test Mix' }] },
                    buttons: [chip('Speichern', signIn), chip('Other', { addToPlaylistEndpoint: { playlistId: 'TLGGzGbEh0dHiuMyNjEyMjAyNg' } })] } },
                content: { playlistPanelRenderer: { playlistId: 'TLGGzGbEh0dHiuMyNjEyMjAyNg', contents: [] } } } } } }] } } } } };
    }
    if (kind === 'music-album' || kind === 'music-album-mix') {
        // An album (OLAK...), or YouTube Music's automix after it (RDAMPL + the album's list),
        // whose queue also starts with the song playing.
        const list = kind === 'music-album' ? 'OLAKalbum0000000001' : 'RDAMPLOLAKalbum0000000001';
        return JSON.parse(JSON.stringify(nextResponse('music-radio')).split('RDAMVMseedSong001').join(list));
    }
    if (kind === 'music-tlgg' || kind === 'music-tlgg-radio') {
        // One of the app's playlists played as a temporary list (TLGG...), or YouTube Music's radio of it.
        const list = kind === 'music-tlgg' ? 'TLGGzGbEh0dHiuMyNjEyMjAyNg' : 'RDAMPLTLGGzGbEh0dHiuMyNjEyMjAyNg';
        return JSON.parse(JSON.stringify(nextResponse('music-radio')).split('RDAMVMseedSong001').join(list));
    }
    if (kind === 'music') {
        // YouTube Music: the queue in a playlistPanelRenderer, songs wrapped as song/video pairs,
        // the current song marked "selected", and (here) no currentVideoEndpoint.
        const wrap = (videoId, index) => ({ playlistPanelVideoWrapperRenderer: { primaryRenderer: item(videoId, index, 'RDAMVMabc') } });
        const current = item('abc123def45', 1, 'RDAMVMabc');
        current.playlistPanelVideoRenderer.selected = true;
        return { responseContext: {}, contents: { singleColumnMusicWatchNextResultsRenderer: { tabbedRenderer: {
            watchNextTabbedResultsRenderer: { tabs: [{ tabRenderer: { content: { musicQueueRenderer: { content: {
                playlistPanelRenderer: { playlistId: 'RDAMVMabc', contents: [wrap('prevSong001', 0), current, wrap('nextSong001', 2)] }
            } } } } }] } } } } };
    }
    let results;
    if (kind === 'mweb-mix') {
        // m.youtube.com (shape seen on the live site): the queue is in playlist.playlist and the
        // autoplay sets carry only autoplayVideo.
        results = {
            playlist: { playlist: { playlistId: 'RDabc', currentIndex: 2, isInfinite: true,
                contents: [item('prevVid0001', 1, 'RDabc'), item('abc123def45', 2, 'RDabc'), item('nextVid0001', 3, 'RDabc')] } },
            autoplay: { autoplay: { sets: [{ autoplayVideo: next }] } }
        };
    } else {
        const sets = kind === 'suggestion'
            ? [{ autoplayVideo: { watchEndpoint: { videoId: 'suggVid0001' } } }]
            : [{ nextVideo: next, autoplayVideo: next }];
        results = { autoplay: { autoplay: { sets } } };
    }
    return { responseContext: {}, currentVideoEndpoint: { watchEndpoint: { videoId: 'abc123def45' } },
        contents: { singleColumnWatchNextResults: results } };
}

// beforeShield: an extra init script that runs before shield.js (e.g. to stand in for a WebView API).
async function openWatchPage(config = {}, startUrl = 'https://m.youtube.com/watch?v=abc123def45', beforeShield = '', contextOptions = {}) {
    const context = await browser.newContext(contextOptions);
    const page = await context.newPage();
    await page.route('**/*', async (route) => {
        const url = new URL(route.request().url());
        if (url.pathname === '/clip.webm') {
            // Range support so the media element can seek.
            const range = /bytes=(\d+)-(\d*)/.exec(route.request().headers()['range'] || '');
            if (range) {
                const start = Number(range[1]);
                const end = range[2] ? Number(range[2]) : clip.length - 1;
                return route.fulfill({
                    status: 206,
                    headers: {
                        'Content-Type': 'video/webm',
                        'Accept-Ranges': 'bytes',
                        'Content-Range': `bytes ${start}-${end}/${clip.length}`
                    },
                    body: clip.subarray(start, end + 1)
                });
            }
            return route.fulfill({ status: 200, headers: { 'Content-Type': 'video/webm', 'Accept-Ranges': 'bytes' }, body: clip });
        }
        if (url.pathname === '/youtubei/v1/player') {
            return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(PLAYER_RESPONSE_WITH_ADS) });
        }
        if (url.pathname === '/youtubei/v1/get_watch') {
            // In-app navigation: a batch of wrappers (player + up-next data).
            return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify([
                { playerResponse: PLAYER_RESPONSE_WITH_ADS },
                { response: BROWSE_RESPONSE_WITH_ADS }
            ]) });
        }
        if (url.pathname === '/youtubei/v1/browse') {
            return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(BROWSE_RESPONSE_WITH_ADS) });
        }
        if (url.pathname === '/youtubei/v1/next') {
            return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(nextResponse(url.searchParams.get('kind'))) });
        }
        // '/': YouTube's home page (the mock's video stands for a feed preview).
        if (url.pathname === '/watch' || url.pathname === '/') {
            return route.fulfill({ status: 200, contentType: 'text/html', body: watchPage() });
        }
        return route.fulfill({ status: 404, body: '' });
    });
    await page.addInitScript(bridgeInit({ adBlock: true, bgPlay: true, speed: 1.0, pip: false, sponsorSkip: true, ...config }));
    if (beforeShield) await page.addInitScript(beforeShield);
    await page.addInitScript(shieldJs);
    await page.goto(startUrl);
    await page.waitForFunction(() => {
        const v = document.querySelector('video');
        return v && v.readyState >= 1 && isFinite(v.duration);
    });
    return { context, page };
}

const adEvents = (page) => page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'ad').map((e) => e[1]));
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// ---------------------------------------------------------------------------------------------
console.log('JSON pruning');
{
    const { context, page } = await openWatchPage();
    const saw = await page.evaluate(() => window.__pageSaw);
    check('inline ytInitialPlayerResponse has no adPlacements when the page reads it', saw.adPlacements === undefined, saw);
    check('inline ytInitialPlayerResponse has no playerAds', saw.playerAds === undefined);
    check('anti-adblock enforcement message removed', saw.enforcement === undefined);
    check('"Watch in YouTube app" dialog data removed', saw.upsell === undefined);
    check('real player data untouched', saw.videoId === 'abc123def45');
    check('inline player response marked backgroundable (YouTube does not pause it in PiP)',
        !!saw.bg && saw.bg.backgroundabilityRenderer.backgroundable === true, saw.bg);
    check('prune reported once for the inline response', (await adEvents(page)).filter((k) => k === 'prune').length === 1, await adEvents(page));

    const fetched = await page.evaluate(async () => {
        const r = await fetch('/youtubei/v1/player', { method: 'POST' });
        const data = await r.json();
        return { ads: data.adPlacements, slots: data.adSlots, status: data.playabilityStatus.status,
            bg: !!(data.playabilityStatus.backgroundability && data.playabilityStatus.backgroundability.backgroundabilityRenderer.backgroundable) };
    });
    check('fetch().json() player response pruned', fetched.ads === undefined && fetched.slots === undefined && fetched.status === 'OK', fetched);
    check('fetch().json() player response marked backgroundable', fetched.bg === true, fetched);

    const viaText = await page.evaluate(async () => {
        const r = await fetch('/youtubei/v1/player', { method: 'POST' });
        const data = JSON.parse(await r.text());
        return { ads: data.adPlacements, ads2: data.playerAds };
    });
    check('JSON.parse(text) player response pruned', viaText.ads === undefined && viaText.ads2 === undefined, viaText);

    const feed = await page.evaluate(async () => {
        const r = await fetch('/youtubei/v1/browse', { method: 'POST' });
        const data = await r.json();
        const items = data.contents.singleColumnBrowseResultsRenderer.tabs[0].tabRenderer.content.richGridRenderer.contents;
        return items.map((i) => JSON.stringify(i));
    });
    check('feed ad cells removed, real videos kept', feed.length === 3 && feed.every((s) => /real\d/.test(s)), feed);

    const shorts = await page.evaluate(() => {
        const text = JSON.stringify({
            responseContext: {},
            entries: [
                { command: { reelWatchEndpoint: { videoId: 'short1' } } },
                { command: { reelWatchEndpoint: { videoId: 'adShort', adClientParams: { isAd: true } } } },
                { command: { reelWatchEndpoint: { videoId: 'short2' } } }
            ]
        });
        return JSON.parse(text).entries.map((e) => e.command.reelWatchEndpoint.videoId);
    });
    check('Shorts sequence ad entries removed', shorts.join(',') === 'short1,short2', shorts);

    const avatars = await page.evaluate(() => {
        const thumb = (id, url) => ({ channelThumbnailWithLinkRenderer: {
            thumbnail: { thumbnails: [{ url: url, width: 68, height: 68 }] },
            navigationEndpoint: { browseEndpoint: { browseId: id, canonicalBaseUrl: '/@x' } } } });
        const text = JSON.stringify({
            responseContext: {},
            contents: { singleColumnWatchNextResults: { results: { results: { contents: [
                { slimVideoMetadataSectionRenderer: { contents: [{ compactChannelBarViewModel: { channelBarHeader: { channelBarHeaderViewModel: {
                    avatar: { avatarViewModel: { image: { sources: [{ url: 'https://yt3.ggpht.com/owner=s88-c' }] } } },
                    subscribeButton: { onTap: { browseEndpoint: { browseId: 'UCowner0000000000000000A' } } } } } } }] } },
                { itemSectionRenderer: { contents: [
                    { videoWithContextRenderer: { videoId: 'rel00000001', channelThumbnail: thumb('UCrelated00000000000000A', 'https://yt3.ggpht.com/rel=s68-c') } },
                    { videoWithContextRenderer: { videoId: 'rel00000002', channelThumbnail: thumb('not-a-channel', 'https://yt3.ggpht.com/bad=s68') } },
                    { videoWithContextRenderer: { videoId: 'rel00000003', channelThumbnail: thumb('UCrelated00000000000000A', 'https://yt3.ggpht.com/rel=s68-c') } }
                ] } }
            ] } } } }
        });
        JSON.parse(text);
        window.__streamShield.internals.flushAvatars();
        const first = window.__bridgeLog.filter((e) => e[0] === 'avatars').map((e) => e[1]);
        // The same pictures again are not reported twice.
        JSON.parse(text);
        window.__streamShield.internals.flushAvatars();
        const again = window.__bridgeLog.filter((e) => e[0] === 'avatars').length;
        return { first, again };
    });
    check('channel pictures from related videos and the channel bar reported',
        avatars.first.length === 1 &&
        avatars.first[0].UCrelated00000000000000A === 'https://yt3.ggpht.com/rel=s68-c' &&
        avatars.first[0].UCowner0000000000000000A === 'https://yt3.ggpht.com/owner=s88-c' &&
        Object.keys(avatars.first[0]).length === 2, avatars);
    check('channel pictures already reported are not sent again', avatars.again === 1, avatars);

    const unrelated = await page.evaluate(() => {
        const o = JSON.parse('{"adPlacements":[1],"other":true,"padding":"' + 'x'.repeat(80) + '"}');
        return o.adPlacements;
    });
    check('unrelated JSON (no responseContext) is not modified', Array.isArray(unrelated) && unrelated.length === 1, unrelated);

    const parseString = await page.evaluate(() => JSON.parse('"plain"') === 'plain' && JSON.parse('[1,2]').length === 2);
    check('JSON.parse still behaves for primitives/arrays', parseString);

    const cosmetic = await page.evaluate(() => ({
        ad: getComputedStyle(document.getElementById('feedAd')).display,
        real: getComputedStyle(document.getElementById('realItem')).display
    }));
    check('cosmetic filter hides promoted renderer', cosmetic.ad === 'none', cosmetic);
    check('cosmetic filter leaves real items visible', cosmetic.real !== 'none', cosmetic);

    const kids = await page.evaluate(() => {
        const d = (id) => getComputedStyle(document.getElementById(id)).display;
        return { carousel: d('kidsCarousel'), title: d('kidsTitle'), slide: d('kidsSlide'), comments: d('commentsOffSlide') };
    });
    check('YouTube Kids slide and its title hidden', kids.slide === 'none' && kids.title === 'none', kids);
    check('"Comments are turned off" stays', kids.carousel !== 'none' && kids.comments !== 'none', kids);
    const kidsOnly = await page.evaluate(() => {
        document.getElementById('commentsOffSlide').remove();
        return getComputedStyle(document.getElementById('kidsCarousel')).display;
    });
    check('carousel with only the YouTube Kids slide hidden', kidsOnly === 'none', kidsOnly);
    const families = await page.evaluate(() => {
        const c = document.createElement('yt-video-metadata-carousel-view-model');
        c.innerHTML = '<div class="ytVideoMetadataCarouselViewModelTitleSection">Choices for families</div>' +
            '<yt-carousel-item-view-model id="familySlide"><a href="https://www.youtube.com/myfamily/#mf-compare">Learn more</a></yt-carousel-item-view-model>' +
            '<yt-carousel-item-view-model id="familyComments"><yt-comments-entry-point-message-view-model>Comments are turned off.</yt-comments-entry-point-message-view-model></yt-carousel-item-view-model>';
        document.body.appendChild(c);
        const d = (el) => getComputedStyle(el).display;
        const out = { slide: d(c.querySelector('#familySlide')), title: d(c.firstElementChild), comments: d(c.querySelector('#familyComments')) };
        c.remove();
        return out;
    });
    check('"Choices for families" slide hidden, comments note kept',
        families.slide === 'none' && families.title === 'none' && families.comments !== 'none', families);

    const topbar = await page.evaluate(() => ({
        openApp: getComputedStyle(document.getElementById('openAppRenderer')).display,
        search: getComputedStyle(document.getElementById('topbarSearch')).display,
        logo: getComputedStyle(document.getElementById('topbarLogo')).display
    }));
    check("YouTube's Open App button is hidden", topbar.openApp === 'none', topbar);
    check('Sign in button in the top bar is hidden',
        await page.evaluate(() => getComputedStyle(document.getElementById('signInRenderer')).display) === 'none');
    check('other top bar buttons stay visible', topbar.search !== 'none' && topbar.logo !== 'none', topbar);

    // YouTube re-renders the top bar on navigation: a re-created button is hidden again.
    await page.evaluate(() => {
        const r = document.createElement('ytm-button-renderer');
        r.id = 'openAppAgain';
        r.innerHTML = '<button aria-label="Open App"><span></span></button>';
        document.querySelector('ytm-mobile-topbar-renderer').appendChild(r);
        window.dispatchEvent(new Event('yt-navigate-finish'));
    });
    await sleep(200);
    const again = await page.evaluate(() => getComputedStyle(document.getElementById('openAppAgain')).display);
    check('re-created Open App button (aria-label) hidden after navigation', again === 'none', again);

    // A page nobody sees (under the app's tabs) is not tidied; it is as soon as it shows again.
    const covered = await page.evaluate(async () => {
        window.__streamShield.setConfig({ pageShown: false });
        const r = document.createElement('ytm-button-renderer');
        r.id = 'openAppCovered';
        r.innerHTML = '<button aria-label="Open App"><span></span></button>';
        document.querySelector('ytm-mobile-topbar-renderer').appendChild(r);
        window.dispatchEvent(new Event('yt-navigate-finish'));
        await new Promise((done) => setTimeout(done, 1800));
        const whileCovered = getComputedStyle(r).display;
        window.__streamShield.setConfig({ pageShown: true });
        const shown = getComputedStyle(r).display;
        r.remove();
        return { whileCovered, shown };
    });
    check('covered page: not tidied (button left alone)', covered.whileCovered !== 'none', covered);
    check('uncovered again: tidied at once', covered.shown === 'none', covered);

    // Video pages put the video at the top: no website header above it (marked from the address,
    // from the start of the load), and the header is back on other pages.
    const watchTop = await page.evaluate(async () => {
        const c = document.createElement('div');
        c.id = 'player-container-id';
        c.style.cssText = 'position: fixed; top: 48px; left: 0; width: 100px; height: 50px;';
        document.body.appendChild(c);
        const bar = document.querySelector('ytm-mobile-topbar-renderer');
        const look = () => ({ bar: getComputedStyle(bar).display, top: c.getBoundingClientRect().top });
        const onWatch = look();
        history.pushState({}, '', '/results?search_query=test');
        await new Promise((r) => requestAnimationFrame(r));
        const onResults = look();
        history.pushState({}, '', '/watch?v=abc123def45');
        await new Promise((r) => requestAnimationFrame(r));
        const backOnWatch = look();
        c.remove();
        return { onWatch, onResults, backOnWatch };
    });
    check('video page: website header hidden and the player at the top',
        watchTop.onWatch.bar === 'none' && watchTop.onWatch.top === 0, watchTop);
    check('other pages keep the website header', watchTop.onResults.bar !== 'none' && watchTop.onResults.top === 48, watchTop);
    check('back on a video page: header hidden again', watchTop.backOnWatch.bar === 'none', watchTop);

    // The app's themes are a faint cream and pure black: a light (white) YouTube page gets the
    // cream, a dark (#0F0F0F) one black, any other is left alone.
    const backgrounds = await page.evaluate(() => {
        const root = document.documentElement;
        const look = (color) => {
            root.classList.remove('ss-cream', 'ss-black');
            root.style.backgroundColor = color;
            window.__streamShield.setConfig({});
            return { cls: [...root.classList].filter((c) => c === 'ss-cream' || c === 'ss-black').join(''), bg: getComputedStyle(root).backgroundColor };
        };
        const out = { light: look('#fff'), dark: look('#0f0f0f'), other: look('#123456') };
        root.style.backgroundColor = '';
        root.classList.remove('ss-cream', 'ss-black');
        return out;
    });
    check('a light YouTube page gets the cream background',
        backgrounds.light.cls === 'ss-cream' && backgrounds.light.bg === 'rgb(252, 250, 244)', backgrounds);
    check('a dark YouTube page gets pure black',
        backgrounds.dark.cls === 'ss-black' && backgrounds.dark.bg === 'rgb(0, 0, 0)', backgrounds);
    check('another page background is left alone',
        backgrounds.other.cls === '' && backgrounds.other.bg === 'rgb(18, 52, 86)', backgrounds);

    // Less like a browser: no tap highlight, no text selection (except text fields and the video
    // description), links and images not draggable.
    const feel = await page.evaluate(() => {
        const desc = document.createElement('ytm-expandable-video-description-body-renderer');
        desc.innerHTML = '<span id="descText">Description link https://example.com</span>';
        document.body.appendChild(desc);
        const cs = (id) => getComputedStyle(document.getElementById(id));
        const sel = (s) => s.userSelect || s.webkitUserSelect;
        return {
            style: !!document.getElementById('streamshield-native-feel'),
            tap: cs('videoLink').webkitTapHighlightColor,
            title: sel(getComputedStyle(document.querySelector('.slim-video-information-title'))),
            input: sel(cs('ytSearch')),
            desc: sel(cs('descText')),
            drag: cs('videoLink').webkitUserDrag
        };
    });
    check('native-feel stylesheet installed', feel.style, feel);
    check('no tap highlight on links', feel.tap === 'rgba(0, 0, 0, 0)', feel.tap);
    check('page text is not selectable', feel.title === 'none', feel);
    check('search field stays selectable', feel.input === 'text', feel);
    check('video description stays selectable', feel.desc === 'text', feel);
    check('links cannot be dragged', feel.drag === 'none', feel);
    await page.dblclick('.slim-video-information-title');
    const picked = await page.evaluate(() => String(window.getSelection()));
    check('double-tapping page text selects nothing', picked === '', picked);
    await page.dblclick('#descText');
    const pickedDesc = await page.evaluate(() => { const s = String(window.getSelection()); window.getSelection().removeAllRanges(); return s; });
    check('double-tapping the description selects a word', pickedDesc.length > 0, pickedDesc);

    // Nothing unseen animates: the WebView draws a frame for every running animation, on screen
    // or not. The end-of-list spinner is skipped while far off screen, the "cinematic" glow is
    // gone on video pages, and YouTube Music's hidden player page has no turning spinner.
    const quiet = await page.evaluate(async () => {
        const add = (html) => { const d = document.createElement('div'); d.innerHTML = html; document.body.appendChild(d); return d; };
        const box = add('<div style="height: 6000px"></div><ytm-continuation-item-renderer id="contItem"><div class="spinner" style="width: 32px; height: 32px; animation: ss-test-spin 1s linear infinite"></div></ytm-continuation-item-renderer>'
            + '<div id="player-cinematics-container" class="player-cinematics"><canvas></canvas></div>'
            + '<ytm-cinematic-container-renderer id="cineRenderer"><canvas></canvas></ytm-cinematic-container-renderer>'
            + '<div id="player-container-id"></div>'
            + '<ytmusic-app-layout id="ytmLayout" player-ui-state="INACTIVE"><ytmusic-player-page><div id="side-panel">'
            + '<tp-yt-paper-spinner-lite id="ytmSpinner" class="loading-spinner" active></tp-yt-paper-spinner-lite></div></ytmusic-player-page></ytmusic-app-layout>');
        const s = document.createElement('style');
        s.textContent = '@keyframes ss-test-spin { to { transform: rotate(360deg); } }';
        document.head.appendChild(s);
        const display = (id) => getComputedStyle(document.getElementById(id)).display;
        const cont = getComputedStyle(document.getElementById('contItem'));
        const out = {
            style: !!document.getElementById('streamshield-quiet'),
            contVisibility: cont.contentVisibility,
            contSize: cont.containIntrinsicHeight || cont.containIntrinsicSize,
            watch: document.documentElement.classList.contains('ss-watch'),
            cineOnWatch: [display('player-cinematics-container'), display('cineRenderer')],
            backdropOnWatch: getComputedStyle(document.getElementById('player-container-id')).backgroundColor,
            ytmInactive: display('ytmSpinner')
        };
        document.getElementById('ytmLayout').setAttribute('player-ui-state', 'PLAYER_PAGE_OPEN');
        out.ytmPlaying = display('ytmSpinner');
        history.pushState({}, '', '/results?search_query=test');
        await new Promise((r) => requestAnimationFrame(r));
        out.cineElsewhere = [display('player-cinematics-container'), display('cineRenderer')];
        out.backdropElsewhere = getComputedStyle(document.getElementById('player-container-id')).backgroundColor;
        history.pushState({}, '', '/watch?v=abc123def45');
        await new Promise((r) => requestAnimationFrame(r));
        out.cineBack = display('cineRenderer');
        box.remove();
        s.remove();
        return out;
    });
    check('quiet stylesheet installed', quiet.style, quiet);
    check('end-of-list spinner skipped while off screen (content-visibility: auto, 32 px)',
        quiet.contVisibility === 'auto' && /32px/.test(quiet.contSize), quiet);
    check('video page: cinematic glow not drawn', quiet.watch && quiet.cineOnWatch.every((d) => d === 'none'), quiet);
    // The glow's container was the only black behind the video: the player keeps a black backdrop
    // of its own, or the light theme's cream shows beside 4:3 videos and as a seam under 16:9 ones.
    check('video page: the player container is black behind the video', quiet.backdropOnWatch === 'rgb(0, 0, 0)', quiet);
    check('other pages: the player container left to YouTube', quiet.backdropElsewhere !== 'rgb(0, 0, 0)', quiet);
    check('other pages: cinematic glow left to YouTube', quiet.cineElsewhere.every((d) => d !== 'none'), quiet);
    check('back on a video page: cinematic glow gone again', quiet.cineBack === 'none', quiet);
    check('YouTube Music without a song: hidden player page spinner not drawn', quiet.ytmInactive === 'none', quiet);
    check('YouTube Music with a song: its spinner left alone', quiet.ytmPlaying !== 'none', quiet);
    await context.close();
}

// The browse page (home, search, channels) gets the same quiet stylesheet: its lists end in the
// same turning spinner.
{
    const { context, page } = await openWatchPage({ role: 'browse' });
    const browseQuiet = await page.evaluate(() => {
        const r = document.createElement('ytm-continuation-item-renderer');
        document.body.appendChild(r);
        const out = { style: !!document.getElementById('streamshield-quiet'), cv: getComputedStyle(r).contentVisibility };
        r.remove();
        return out;
    });
    check('browse page: end-of-list spinner skipped while off screen', browseQuiet.style && browseQuiet.cv === 'auto', browseQuiet);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Response shapes (in-app navigation, XHR)');
{
    const { context, page } = await openWatchPage();
    const batch = await page.evaluate(async () => {
        const r = await fetch('/youtubei/v1/get_watch', { method: 'POST' });
        const data = await r.json();
        const items = data[1].response.contents.singleColumnBrowseResultsRenderer.tabs[0].tabRenderer.content.richGridRenderer.contents;
        return { ads: data[0].playerResponse.adPlacements, slots: data[0].playerResponse.adSlots,
            status: data[0].playerResponse.playabilityStatus.status, cells: items.length,
            bg: !!data[0].playerResponse.playabilityStatus.backgroundability };
    });
    check('batched get_watch: wrapped player response marked backgroundable', batch.bg === true, batch);
    check('batched get_watch: wrapped player response pruned', batch.ads === undefined && batch.slots === undefined && batch.status === 'OK', batch);
    check('batched get_watch: up-next ad cells removed', batch.cells === 3, batch);

    const viaParse = await page.evaluate(async () => {
        const r = await fetch('/youtubei/v1/get_watch', { method: 'POST' });
        const data = JSON.parse(await r.text());
        return { ads: data[0].playerResponse.adPlacements, ads2: data[0].playerResponse.playerAds };
    });
    check('batched get_watch via JSON.parse pruned', viaParse.ads === undefined && viaParse.ads2 === undefined, viaParse);

    const wrapper = await page.evaluate(() => {
        const text = JSON.stringify({ page: 'watch', playerResponse: { playabilityStatus: { status: 'OK' }, adPlacements: [1], responseContext: {} } });
        return JSON.parse(text).playerResponse.adPlacements;
    });
    check('wrapper object {page, playerResponse} pruned', wrapper === undefined, wrapper);

    const xhr = await page.evaluate(() => new Promise((resolve) => {
        const x = new XMLHttpRequest();
        x.open('POST', '/youtubei/v1/player');
        x.responseType = 'json';
        x.onload = () => resolve({ ads: x.response.adPlacements, slots: x.response.adSlots, status: x.response.playabilityStatus.status });
        x.send();
    }));
    check("XHR responseType 'json' player response pruned", xhr.ads === undefined && xhr.slots === undefined && xhr.status === 'OK', xhr);

    const xhrText = await page.evaluate(() => new Promise((resolve) => {
        const x = new XMLHttpRequest();
        x.open('POST', '/youtubei/v1/player');
        x.onload = () => resolve(JSON.parse(x.responseText).adPlacements);
        x.send();
    }));
    check('XHR text + JSON.parse pruned', xhrText === undefined, xhrText);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('17 s player timer');
{
    const { context, page } = await openWatchPage();
    const boosted = await page.evaluate(() => new Promise((resolve) => {
        const t0 = performance.now();
        const done = function () { resolve(performance.now() - t0); };
        setTimeout(done.bind(null), 17000);   // bound function: toString() is native code
    }));
    check('17000 ms timer with a native-code callback fires almost at once', boosted < 1000, boosted);
    const untouched = await page.evaluate(() => new Promise((resolve) => {
        let fired = false;
        const id = setTimeout(function () { fired = true; }, 17000);
        const other = setTimeout(function () {}.bind(null), 16999);
        setTimeout(() => { clearTimeout(id); clearTimeout(other); resolve(fired); }, 400);
    }));
    check('other 17 s timers (page code, other delays) keep their delay', untouched === false, untouched);
    await page.evaluate(() => window.__streamShield.reportState());
    const state = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'state').pop()[1]);
    check('boosted timers are reported in the state', state.boosted >= 1, state.boosted);
    await context.close();
}
{
    const { context, page } = await openWatchPage({ adBlock: false });
    const plain = await page.evaluate(() => new Promise((resolve) => {
        let fired = false;
        const id = setTimeout(function () { fired = true; }.bind(null), 17000);
        setTimeout(() => { clearTimeout(id); resolve(fired); }, 400);
    }));
    check('with the ad shield off, the timer is left alone', plain === false, plain);
    const sawOff = await page.evaluate(() => window.__pageSaw);
    check('with the ad shield off, videos are still marked backgroundable (background play)',
        !!sawOff.bg && sawOff.bg.backgroundabilityRenderer.backgroundable === true, sawOff.bg);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Idle callbacks (YouTube\'s page scheduler)');
// The app's WebView, seen on 2026-12-20: on a YouTube page with its spinner turning, an idle
// callback never gets idle time and runs only when its timeout expires (or never, without one).
// YouTube's scheduler.js passes 3000 ms, so each step that finishes a loaded video page waited 3 s.
const STARVED_IDLE = `
    window.requestIdleCallback = function (cb, opts) {
      var t = opts && opts.timeout;
      if (!(t > 0)) return 0;
      return setTimeout(function () { cb({ didTimeout: true, timeRemaining: function () { return 0; } }); }, t);
    };
    window.cancelIdleCallback = function (id) { clearTimeout(id); };`;
{
    const { context, page } = await openWatchPage({}, undefined, STARVED_IDLE);
    const ran = await page.evaluate(() => new Promise((resolve) => {
        const t0 = performance.now();
        requestIdleCallback((d) => resolve({ ms: performance.now() - t0, timedOut: d.didTimeout }), { timeout: 3000 });
    }));
    check('a 3 s idle callback runs after ~200 ms when the page never gets idle time', ran.ms >= 150 && ran.ms < 700, ran);
    const short = await page.evaluate(() => new Promise((resolve) => {
        const t0 = performance.now();
        requestIdleCallback(() => resolve(performance.now() - t0), { timeout: 50 });
    }));
    check('shorter timeouts are kept as they are', short >= 40 && short < 180, short);
    const leftAlone = await page.evaluate(() => new Promise((resolve) => {
        let fired = false;
        requestIdleCallback(() => { fired = true; });
        setTimeout(() => resolve(fired), 500);
    }));
    check('callbacks without a timeout are left alone', leftAlone === false, leftAlone);
    const cancelled = await page.evaluate(() => new Promise((resolve) => {
        let fired = false;
        const id = requestIdleCallback(() => { fired = true; }, { timeout: 3000 });
        cancelIdleCallback(id);
        setTimeout(() => resolve(fired), 400);
    }));
    check('cancelIdleCallback still cancels a capped callback', cancelled === false, cancelled);
    const stats = await page.evaluate(() => window.__streamShield.internals.idle());
    check('capped callbacks that timed out are counted', stats.capped === 2 && stats.timedOut === 1 && stats.calls === 4, stats);
    await context.close();
}
{
    // Headless Chromium has idle time: the browser's own scheduling is still used.
    const { context, page } = await openWatchPage();
    const idle = await page.evaluate(() => new Promise((resolve) => {
        requestIdleCallback((d) => resolve({ timedOut: d.didTimeout, left: d.timeRemaining() }), { timeout: 3000 });
    }));
    check('with idle time, the callback still runs in idle time', idle.timedOut === false, idle);
    const looksNative = await page.evaluate(() => String(window.requestIdleCallback).indexOf('[native code]') !== -1);
    check('requestIdleCallback still looks native to the page', looksNative, looksNative);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('App upsell dialog');
{
    const { context, page } = await openWatchPage();
    await page.evaluate(() => {
        const v = document.querySelector('video');
        v.pause();
        v.currentTime = 0;
        const d = document.createElement('div');
        d.id = 'upsell';
        d.style.cssText = 'position:fixed;top:20px;left:20px;width:200px;height:200px;background:#333';
        d.innerHTML = '<div><button id="upsellClose" aria-label="Close">x</button></div>' +
            '<div><p>Get the best experience</p><button id="upsellWatch"><span>Watch in YouTube app</span></button></div>';
        d.querySelector('#upsellClose').addEventListener('click', () => d.remove());
        document.body.appendChild(d);
        window.dispatchEvent(new Event('yt-navigate-finish'));
    });
    await sleep(700);
    const gone = await page.evaluate(() => !document.getElementById('upsell'));
    check("'Watch in YouTube app' dialog closed with its own close button", gone);
    const playing = await page.evaluate(() => !document.querySelector('video').paused);
    check('video starts after the dialog is closed', playing);
    const counted = (await adEvents(page)).filter((k) => k !== 'prune').length;
    check('closing the dialog is not counted as a blocked ad', counted === 0, await adEvents(page));

    await page.evaluate(() => {
        const d = document.createElement('div');
        d.id = 'upsell2';
        d.setAttribute('role', 'dialog');
        d.style.cssText = 'position:fixed;top:20px;left:20px;width:200px;height:200px;background:#333';
        d.innerHTML = '<a id="upsellLink" href="/app">Open in YouTube app</a>';
        document.body.appendChild(d);
        window.dispatchEvent(new Event('yt-navigate-finish'));
    });
    await sleep(300);
    const hidden = await page.evaluate(() => getComputedStyle(document.getElementById('upsell2')).display);
    check('dialog without a close button is hidden', hidden === 'none', hidden);

    // Other wordings: an "Open App" button with "Not now", and a prompt known by its text.
    const addPrompt = (html, attrs = {}) => page.evaluate(({ h, a }) => {
        const d = document.createElement(a.tag || 'div');
        d.id = a.id;
        if (a.role) d.setAttribute('role', a.role);
        d.style.cssText = 'position:fixed;top:20px;left:20px;width:200px;height:200px;background:#333';
        d.innerHTML = h;
        d.querySelectorAll('button').forEach((b) => b.addEventListener('click', () => {
            window.__promptClicks = (window.__promptClicks || []).concat(b.id);
            if (b.dataset.closes) d.remove();
        }));
        document.body.appendChild(d);
        window.dispatchEvent(new Event('yt-navigate-finish'));
    }, { h: html, a: attrs });
    await addPrompt('<p>Listen with the app</p><button id="openApp">Open App</button><button id="notNow" data-closes="1">Not now</button>',
        { id: 'upsell3', tag: 'tp-yt-paper-dialog' });
    await sleep(300);
    check("'Open App' prompt closed with its own 'Not now'",
        await page.evaluate(() => !document.getElementById('upsell3') && window.__promptClicks.join() === 'notNow'),
        await page.evaluate(() => window.__promptClicks));
    await addPrompt('<p>Keep listening in the YouTube Music app</p><button id="getIt">Open</button><button id="noThanks" data-closes="1">No thanks</button>',
        { id: 'upsell4', role: 'dialog' });
    await sleep(300);
    check('prompt about the YouTube Music app closed by its text ("Open" button)',
        await page.evaluate(() => !document.getElementById('upsell4') && !window.__promptClicks.includes('getIt')));
    await addPrompt('<p>Sign in to like videos</p><button id="signInBtn">Sign in</button><button id="cancelBtn" data-closes="1">Cancel</button>',
        { id: 'notUpsell', role: 'dialog' });
    await sleep(300);
    check('a dialog that is not about the app is left alone',
        await page.evaluate(() => !!document.getElementById('notUpsell') &&
            getComputedStyle(document.getElementById('notUpsell')).display !== 'none' && !window.__promptClicks.includes('cancelBtn')));
    check("the top bar's 'Open App' button is not pressed", await page.evaluate(() => !window.__promptClicks.includes('openAppRenderer')));
    await context.close();
}
{
    // App hidden: a prompt that appeared while the page was not drawn and holds playback.
    const { context, page } = await openWatchPage({ appVisible: false });
    const addHeldPrompt = (id) => page.evaluate((pid) => {
        const v = document.querySelector('video');
        v.currentTime = 0;
        v.pause();                                    // the page pauses (not the user)
        const d = document.createElement('div');
        d.id = pid;
        d.setAttribute('role', 'dialog');
        d.style.cssText = 'position:fixed;top:20px;left:20px;width:200px;height:200px;background:#333';
        d.innerHTML = '<p>Get the app</p><button>Open YouTube Music</button><button class="x" aria-label="Close">x</button>';
        d.querySelector('.x').addEventListener('click', () => d.remove());
        document.body.appendChild(d);
        window.dispatchEvent(new Event('yt-navigate-finish'));
    }, id);
    await addHeldPrompt('heldPrompt');
    await sleep(700);
    check('app hidden: a prompt holding playback is closed', await page.evaluate(() => !document.getElementById('heldPrompt')));
    check('app hidden: playback continues after it', await page.evaluate(() => !document.querySelector('video').paused));
    await page.evaluate(() => window.__streamShield.pause());
    await addHeldPrompt('pausedPrompt');
    await sleep(700);
    check('app hidden, paused by the user: the page is left alone',
        await page.evaluate(() => !!document.getElementById('pausedPrompt') && document.querySelector('video').paused));
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log("YouTube's own menu: 'Open App' becomes 'Share'");
{
    // The signed-out top-right menu as seen on m.youtube.com (December 2026): Sign in, Settings,
    // Your data in YouTube, Open App, Feedback, Help, over a backdrop that closes it.
    const addMenu = (page, { id, dialog = true, items = 'buttons', hash = false }) => page.evaluate(({ id, dialog, items, hash }) => {
        window.__menuClicks = [];
        const back = document.createElement('c3-overlay');
        back.id = id + 'Back';
        back.style.cssText = 'position:fixed;top:0;left:0;right:0;bottom:0;background:rgba(0,0,0,.4)';
        const m = document.createElement('div');
        m.id = id;
        if (dialog) m.setAttribute('role', 'dialog');
        m.style.cssText = 'position:fixed;top:40px;right:0;width:220px;background:#222';
        const labels = ['Sign in', 'Settings', 'Your data in YouTube', 'Open App', 'Feedback', 'Help'];
        const entry = (l, i) => items === 'buttons'
            ? '<ytm-menu-item><button id="' + id + 'Item' + i + '"><c3-icon></c3-icon><span>' + l + '</span></button></ytm-menu-item>'
            : '<div class="item" role="menuitem" id="' + id + 'Item' + i + '"><span>' + l + '</span></div>';
        m.innerHTML = '<div class="menu-content">' + labels.map(entry).join('') + '</div>';
        m.querySelectorAll('button, [role="menuitem"]').forEach((b) => b.addEventListener('click', () => {
            window.__menuClicks.push(b.textContent.trim());
            m.remove(); back.remove();
        }));
        const close = () => { m.remove(); back.remove(); };
        if (hash) {
            // As m.youtube.com does: the open menu is a history entry; going back closes it, and
            // then only (its backdrop ignores taps here, to tell the two apart).
            history.pushState({}, '', location.pathname + location.search + '#menu');
            window.addEventListener('popstate', () => { if (location.hash !== '#menu') close(); });
        } else {
            back.addEventListener('click', close);
        }
        document.addEventListener('keydown', (e) => { if (e.key === 'Escape' && window.__escCloses) close(); });
        document.body.appendChild(back);
        document.body.appendChild(m);
    }, { id, dialog, items, hash });
    const shown = (page, id) => page.evaluate((id) => {
        const m = document.getElementById(id);
        return !!m && getComputedStyle(m).display !== 'none';
    }, id);
    const shares = (page) => page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'share').map((e) => e[1]));

    const { context, page } = await openWatchPage();
    await addMenu(page, { id: 'siteMenu' });
    await page.evaluate(() => window.dispatchEvent(new Event('yt-navigate-finish')));
    await sleep(400);
    check('the menu stays open', await shown(page, 'siteMenu'));
    const label = await page.evaluate(() => document.getElementById('siteMenuItem3').textContent.trim());
    check("its 'Open App' item now says 'Share'", label === 'Share', label);
    check('the other items are unchanged', await page.evaluate(() =>
        document.getElementById('siteMenuItem1').textContent.trim() === 'Settings'));
    await page.click('#siteMenuItem3');
    await sleep(500);
    const sent = await shares(page);
    check("tapping 'Share' sends the page's link to the app", sent.length === 1 && sent[0] === page.url(), sent);
    check("YouTube's own 'Open App' action does not run", await page.evaluate(() => window.__menuClicks.length === 0),
        await page.evaluate(() => window.__menuClicks));
    check('the menu closes (through its backdrop)', !(await shown(page, 'siteMenu')));

    // Tapped before the heartbeat renamed it: still a share, never "Open App".
    await addMenu(page, { id: 'quickMenu' });
    await page.click('#quickMenuItem3');
    await sleep(500);
    check("an 'Open App' item tapped at once also shares", (await shares(page)).length === 2);
    check("... and YouTube's action does not run", await page.evaluate(() => window.__menuClicks.length === 0));

    // The menu as a history entry ("#menu"): closed by going back, the shared link without "#menu".
    const before = page.url();
    await addMenu(page, { id: 'hashMenu', hash: true });
    await page.evaluate(() => window.dispatchEvent(new Event('yt-navigate-finish')));
    await sleep(400);
    await page.click('#hashMenuItem3');
    await sleep(600);
    const hashShares = await shares(page);
    check("'#menu' menu: the link is the page's, without '#menu'", hashShares.length === 3 && hashShares[2] === before, hashShares);
    check("'#menu' menu: closed by going back (the page stays)", !(await shown(page, 'hashMenu')) && page.url() === before, page.url());

    // Menu items without buttons, inside a dialog (found by the dialog's text), closed by Escape.
    await page.evaluate(() => { window.__escCloses = true; });
    await addMenu(page, { id: 'divMenu', items: 'menuitems' });
    await page.evaluate(() => window.dispatchEvent(new Event('yt-navigate-finish')));
    await sleep(400);
    check('a menu of plain menu items stays open too', await shown(page, 'divMenu'));
    check('... with its item renamed', await page.evaluate(() =>
        document.getElementById('divMenuItem3').textContent.trim() === 'Share'));
    await page.click('#divMenuItem3');
    await sleep(500);
    check('... sharing, and closing with Escape', (await shares(page)).length === 4 && !(await shown(page, 'divMenu')));
    await page.evaluate(() => { window.__escCloses = false; });

    // Other menus are left as they are.
    await page.evaluate(() => {
        const m = document.createElement('div');
        m.id = 'plainMenu';
        m.setAttribute('role', 'dialog');
        m.style.cssText = 'position:fixed;top:40px;right:0;width:220px;background:#222';
        m.innerHTML = '<button>Save to Watch later</button><button>Save to playlist</button><button>Share</button>';
        document.body.appendChild(m);
        window.dispatchEvent(new Event('yt-navigate-finish'));
    });
    await sleep(400);
    check('a menu without an app item is untouched', await shown(page, 'plainMenu') &&
        await page.evaluate(() => !document.querySelector('#plainMenu [data-ss-share]')));
    await context.close();
}
{
    // Channel, playlist and search pages (the browse page) have the same menu.
    const { context, page } = await openWatchPage({ role: 'browse' });
    await page.evaluate(() => {
        history.pushState({}, '', '/@testchannel');
        const m = document.createElement('div');
        m.id = 'browseMenu';
        m.setAttribute('role', 'dialog');
        m.style.cssText = 'position:fixed;top:40px;right:0;width:220px;background:#222';
        m.innerHTML = ['Sign in', 'Settings', 'Open App', 'Help'].map((l, i) => '<button id="b' + i + '">' + l + '</button>').join('');
        document.body.appendChild(m);
        window.dispatchEvent(new Event('yt-navigate-finish'));
    });
    await sleep(1800);   // one heartbeat
    check('browse page: the menu stays open', await page.evaluate(() =>
        getComputedStyle(document.getElementById('browseMenu')).display !== 'none'));
    await page.click('#b2');
    await sleep(500);
    const sent = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'share').map((e) => e[1]));
    check("browse page: 'Share' sends the channel's link", sent.length === 1 && sent[0] === 'https://m.youtube.com/@testchannel', sent);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Start-up timing for in-page navigation');
{
    const { context, page } = await openWatchPage();
    const r = await page.evaluate(async () => {
        document.getElementById('other').click();          // the user's tap
        const tapAt = Date.now();
        await new Promise((res) => setTimeout(res, 400));  // YouTube fetches the next video's data
        JSON.parse(JSON.stringify({ responseContext: {}, playabilityStatus: { status: 'OK' }, adPlacements: [1, 2] }));
        await new Promise((res) => setTimeout(res, 100));
        history.pushState({}, '', '/watch?v=zzzzzzzzzzz');
        const d = window.__streamShield.internals.diag();
        return { videoId: d.videoId, sinceTap: d.navAt - tapAt, pruned: d.pruned };
    });
    check('in-page navigation: timing starts at the tap', r.videoId === 'zzzzzzzzzzz' && Math.abs(r.sinceTap) < 50, r);
    check('in-page navigation: ads removed after the tap count for the new video', r.pruned === 1, r);
    const same = await page.evaluate(() => {
        const before = window.__streamShield.internals.diag();
        history.replaceState({}, '', '/watch?v=zzzzzzzzzzz&t=5');
        return window.__streamShield.internals.diag() === before;
    });
    check('URL change within the same video keeps its timing', same);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Loaded video page: when YouTube drew it (Diagnostics)');
{
    const { context, page } = await openWatchPage();
    const lastState = () => page.evaluate(() => {
        const s = window.__bridgeLog.filter((e) => e[0] === 'state');
        return s.length ? s[s.length - 1][1] : null;
    });
    await sleep(600);
    let s = await lastState();
    check('a loaded video page counts as a page load', s && s.fresh === true, s && s.fresh);
    check("YouTube's scripts ready (DOMContentLoaded) is timed", s && s.domMs >= 0, s && s.domMs);
    check('the title under the video is timed', s && s.listMs >= 0 && s.listMs < 20000, s && s.listMs);
    check('no play/pause control yet: not timed', s && s.ctlMs === -1, s && s.ctlMs);
    // YouTube builds its controls later.
    const builtAt = await page.evaluate(() => {
        const b = document.createElement('button');
        b.setAttribute('aria-label', 'Pause video');
        document.getElementById('movie_player').appendChild(b);
        return Date.now() - window.__streamShield.internals.diag().navAt;
    });
    await sleep(400);
    s = await lastState();
    check('the play/pause control is timed when it appears', s && s.ctlMs >= builtAt && s.ctlMs < builtAt + 400, { ctl: s && s.ctlMs, builtAt });
    // A video tapped inside the page: not a page load, so not timed this way.
    await page.evaluate(() => {
        document.getElementById('other').click();
        history.pushState({}, '', '/watch?v=yyyyyyyyyyy');
    });
    await sleep(300);
    const d = await page.evaluate(() => {
        const x = window.__streamShield.internals.diag();
        return { fresh: x.fresh, ctlMs: x.ctlMs, listMs: x.listMs };
    });
    check('a video reached inside the page is not a page load', d.fresh === false && d.ctlMs === -1 && d.listMs === -1, d);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Player page / browse page');
{
    const { context, page } = await openWatchPage({ role: 'browse' });
    const before = page.url();
    await page.click('#videoLinkTitle');
    await sleep(200);
    const opened = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'openVideo').map((e) => e[1]));
    check('browse page: a video tap is handed to the player page', opened.length === 1 && opened[0] === 'https://m.youtube.com/watch?v=other123456', opened);
    check('browse page: the page itself does not navigate', page.url() === before, page.url());
    const refused = await page.evaluate(() => document.querySelector('video').play().then(() => 'played', (e) => e.name));
    check('browse page: nothing plays', refused === 'NotAllowedError', refused);
    await page.evaluate(() => window.__streamShield.reportState());
    const states = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'state').length);
    check('browse page: no playback state is reported', states === 0, states);
    const visible = await page.evaluate(() => document.hidden);
    check('browse page: no background-play visibility override', visible === false);
    await context.close();
}
{
    const { context, page } = await openWatchPage();
    const before = page.url();
    await page.click('#channelLink');
    await sleep(200);
    const opened = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'openBrowse').map((e) => e[1]));
    check('player page: a channel tap opens the browse page', opened.length === 1 && opened[0] === 'https://m.youtube.com/@testchannel', opened);
    check('player page: the video page stays', page.url() === before, page.url());
    await page.fill('#ytSearch', 'lofi beats');
    await page.press('#ytSearch', 'Enter');
    await sleep(200);
    const searched = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'openBrowse').map((e) => e[1]));
    check('player page: a search opens the results in the browse page',
        searched.length === 2 && searched[1] === 'https://m.youtube.com/results?search_query=lofi%20beats', searched);
    check('player page: still on the video page after the search', page.url() === before, page.url());
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Background heartbeat');
{
    const { context, page } = await openWatchPage({ appVisible: false });
    await page.evaluate(() => {
        const r = document.createElement('ytm-button-renderer');
        r.id = 'openAppLater';
        r.innerHTML = '<button>Open App</button>';
        document.querySelector('ytm-mobile-topbar-renderer').appendChild(r);
        window.__bridgeLog.length = 0;
        document.querySelector('video').play();
    });
    await sleep(1800);
    const inBackground = await page.evaluate(() => ({
        hidden: getComputedStyle(document.getElementById('openAppLater')).display === 'none',
        states: window.__bridgeLog.filter((e) => e[0] === 'state').length
    }));
    check('app in background: page tidying is skipped', inBackground.hidden === false, inBackground);
    check('app in background: playback state is still reported', inBackground.states > 0, inBackground);
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: true }));
    await sleep(100);
    const back = await page.evaluate(() => getComputedStyle(document.getElementById('openAppLater')).display);
    check('back on screen: the page is tidied at once', back === 'none', back);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('App navigation hooks');
{
    const { context, page } = await openWatchPage();
    // On a search page: video pages have no website header (logo, search) to tap.
    await page.evaluate(() => history.pushState({}, '', '/results?search_query=test'));
    const pivot = await page.evaluate(() => getComputedStyle(document.getElementById('pivotBar')).display);
    check("m.youtube's own bottom bar is hidden", pivot === 'none', pivot);
    const before = page.url();
    await page.click('#topbarLogo');
    await sleep(200);
    const home = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'home').length);
    check('YouTube logo tap goes to the app (bridge call)', home === 1, home);
    check('YouTube logo tap does not navigate the page', page.url() === before, page.url());
    await page.click('#topbarSearch');
    await sleep(100);
    const home2 = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'home').length);
    check('other top bar buttons are not intercepted', home2 === 1, home2);
    await page.evaluate(() => {
        history.pushState({}, '', '/');
        window.dispatchEvent(new Event('yt-navigate-finish'));
    });
    await sleep(200);
    const home3 = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'home').length);
    check('in-page navigation to the YouTube home page goes to the app', home3 === 2, home3);
    await page.evaluate(() => window.dispatchEvent(new Event('yt-navigate-finish')));
    await sleep(200);
    const home4 = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'home').length);
    check('...reported once, not on every check', home4 === 2, home4);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Ad fallback (ad still starts)');
{
    const { context, page } = await openWatchPage({ speed: 1.25 });
    await page.evaluate(() => document.querySelector('video').play());
    await sleep(300);
    const before = await page.evaluate(() => {
        const v = document.querySelector('video');
        return { muted: v.muted, rate: v.playbackRate };
    });
    check('content plays at the configured speed', Math.abs(before.rate - 1.25) < 0.01 && before.muted === false, before);

    await page.evaluate(() => {
        const p = document.getElementById('movie_player');
        p.classList.add('ad-showing');
        // YouTube keeps flipping other classes while an ad plays; must not re-count.
        for (let i = 0; i < 20; i++) p.classList.toggle('ytp-autohide');
    });
    await sleep(150);
    const during = await page.evaluate(() => {
        const v = document.querySelector('video');
        return { muted: v.muted, rate: v.playbackRate, t: v.currentTime, d: v.duration };
    });
    check('ad is muted', during.muted === true, during);
    check("player's own skipAd() is used", (await page.evaluate(() => window.__skipAdCalls)) > 0);
    check('ad is fast-forwarded to its end', during.d - during.t < 0.5, during);
    const skips = (await adEvents(page)).filter((k) => k === 'skip').length;
    check('one ad counts once despite many class mutations', skips === 1, skips);

    await page.evaluate(() => {
        const p = document.getElementById('movie_player');
        p.classList.remove('ad-showing');
        const v = document.querySelector('video');
        v.currentTime = 1;
        v.play();
    });
    await sleep(300);
    const after = await page.evaluate(() => {
        const v = document.querySelector('video');
        return { muted: v.muted, rate: v.playbackRate };
    });
    check('sound restored after the ad', after.muted === false, after);
    check('speed restored after the ad', Math.abs(after.rate - 1.25) < 0.01, after);
    const callsAfterAd = await page.evaluate(() => window.__skipAdCalls);
    await sleep(400);
    check('ad nudging stops once the ad is over', (await page.evaluate(() => window.__skipAdCalls)) === callsAfterAd);
    const adDiag = await page.evaluate(() => { window.__streamShield.reportState(); return window.__bridgeLog.filter((e) => e[0] === 'state').pop()[1]; });
    check('diagnostics record time spent in the ad state', adDiag.adMs >= 100, adDiag);

    await page.evaluate(() => window.__streamShield.setConfig({ adBlock: false }));
    await page.evaluate(() => document.getElementById('movie_player').classList.add('ad-showing'));
    await sleep(150);
    const disabled = await page.evaluate(() => document.querySelector('video').muted);
    check('with ad-block off, ads are left alone', disabled === false, disabled);
    const cosmeticOff = await page.evaluate(() => getComputedStyle(document.getElementById('feedAd')).display);
    check('with ad-block off, cosmetic filter removed', cosmeticOff !== 'none', cosmeticOff);
    await context.close();
}

// The player element re-created while an ad shows (YouTube does this on some navigations): the
// skip timer must stop and sound/speed come back, or the next videos get skipped muted.
{
    const { context, page } = await openWatchPage({ speed: 1.25 });
    await page.evaluate(() => document.querySelector('video').play());
    await sleep(300);
    await page.evaluate(() => document.getElementById('movie_player').classList.add('ad-showing'));
    await sleep(150);
    await page.evaluate(() => {
        const old = document.getElementById('movie_player');
        const fresh = document.createElement('div');
        fresh.id = 'movie_player';
        fresh.className = 'html5-video-player';
        fresh.appendChild(document.querySelector('video'));
        old.replaceWith(fresh);
        window.dispatchEvent(new Event('yt-navigate-finish'));   // re-hooks the player now
    });
    await sleep(300);
    await page.evaluate(() => {
        const v = document.querySelector('video');
        v.currentTime = 1;
        v.play();
    });
    await sleep(500);
    const swapped = await page.evaluate(() => {
        const v = document.querySelector('video');
        return { muted: v.muted, rate: v.playbackRate, t: v.currentTime, d: v.duration };
    });
    check('player swapped mid-ad: sound restored', swapped.muted === false, swapped);
    check('player swapped mid-ad: speed restored', Math.abs(swapped.rate - 1.25) < 0.01, swapped);
    check('player swapped mid-ad: content is not fast-forwarded', swapped.d - swapped.t > 1, swapped);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Background play');
{
    const { context, page } = await openWatchPage({ bgPlay: true });
    const res = await page.evaluate(() => {
        document.dispatchEvent(new Event('visibilitychange'));
        window.dispatchEvent(new Event('blur'));
        const search = document.getElementById('search');
        search.focus();
        document.getElementById('other').focus();
        return {
            hidden: document.hidden,
            state: document.visibilityState,
            vis: window.__visibilityEvents,
            inputBlur: window.__inputBlurEvents
        };
    });
    check('document reports visible', res.hidden === false && res.state === 'visible', res);
    check('visibilitychange swallowed', res.vis === 0, res);
    check('element blur still delivered (search box keeps working)', res.inputBlur === 1, res);

    await page.evaluate(() => window.__streamShield.setConfig({ bgPlay: false }));
    const off = await page.evaluate(() => {
        document.dispatchEvent(new Event('visibilitychange'));
        return window.__visibilityEvents;
    });
    check('with background play off, visibility events pass through', off === 1, off);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Speed, SponsorBlock, state reporting');
{
    const { context, page } = await openWatchPage({ speed: 1.0 });
    await page.evaluate(() => window.__streamShield.setConfig({ speed: 1.5 }));
    check('setConfig speed applies immediately', Math.abs(await page.evaluate(() => document.querySelector('video').playbackRate) - 1.5) < 0.01);

    await page.evaluate(() => document.querySelector('video').play());
    await sleep(1700);
    await page.evaluate(() => { document.querySelector('video').playbackRate = 2; });
    await sleep(100);
    const speedLog = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'speed').map((e) => e[1]));
    check('speed change from YouTube\'s own menu is adopted and reported', speedLog.length === 1 && speedLog[0] === '2', speedLog);

    // YouTube's press and hold on the video (2x while the finger is down) is no speed choice;
    // when the app takes the touch over, the page gets a touchcancel and the speed goes back.
    const hold = await page.evaluate(async () => {
        const v = document.querySelector('video');
        window.__streamShield.setConfig({ speed: 1 });
        const speedReports = () => window.__bridgeLog.filter((e) => e[0] === 'speed').length;
        const before = speedReports();
        const touch = (type) => {
            const t = new Touch({ identifier: 1, target: v, clientX: 50, clientY: 50 });
            v.dispatchEvent(new TouchEvent(type, { bubbles: true, cancelable: true,
                touches: type === 'touchstart' ? [t] : [], changedTouches: [t] }));
        };
        touch('touchstart');
        v.playbackRate = 2;
        await new Promise((r) => setTimeout(r, 100));
        const held = v.playbackRate;
        touch('touchcancel');
        await new Promise((r) => setTimeout(r, 100));
        return { held, after: v.playbackRate, reported: speedReports() - before };
    });
    check('press-and-hold 2x on the video is not taken as the speed', hold.held === 2 && hold.reported === 0, hold);
    check('a cancelled hold (the app took the swipe) goes back to the speed', Math.abs(hold.after - 1) < 0.01, hold);

    await page.evaluate(() => {
        window.__streamShield.setSponsorSegments('abc123def45', [[3, 8]]);
        document.querySelector('video').currentTime = 3.2;
    });
    await sleep(700);
    const t = await page.evaluate(() => document.querySelector('video').currentTime);
    check('SponsorBlock segment skipped', t >= 8, t);

    await page.evaluate(() => {
        window.__streamShield.setSponsorSegments('someOtherId', [[10, 20]]);
        document.querySelector('video').currentTime = 10.5;
    });
    await sleep(600);
    const t2 = await page.evaluate(() => document.querySelector('video').currentTime);
    check('segments for a different video are ignored', t2 < 20 && t2 >= 10.5, t2);

    await sleep(600);
    const beforeSteady = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'state').length);
    await sleep(2500);
    const states = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'state').map((e) => e[1]));
    const last = states[states.length - 1];
    check('state reports video id, title, channel, dimensions', last.videoId === 'abc123def45' && last.title === 'Test video' &&
        last.channel === 'Test Channel' && last.width === 320 && last.height === 180 && last.playing === true, last);
    // Every speed change and seek above is reported (the notification's position anchor), but
    // steady playback with its heartbeat ticks is not.
    check('state is only reported on change (not every tick)', states.length - beforeSteady <= 1 && states.length <= 16,
        { steady: states.length - beforeSteady, total: states.length });
    check('diagnostics: load time, start time and ads removed are reported',
        last.loadMs >= 0 && last.startMs >= last.loadMs && last.startMs < 10000 && last.pruned >= 1, last);

    check('state includes channel id, length, views and category from the player response',
        last.channelId === 'UCtestchannel000000000AA' && last.lengthSec === 30 && last.views === 1234 &&
        last.category === 'Music', last);
    check('while playing, position is reported in 10 s steps', last.pos % 10 === 0 && last.ended === false, last);
    const topics = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'topics').map((e) => e[1]));
    check('a playing video\'s category and keywords are reported once (Home topic chips)',
        topics.length === 1 && topics[0].id === 'abc123def45' && topics[0].cat === 'Music' &&
        topics[0].kw.join('|') === 'Test Topic|another tag' && topics[0].ch === 'UCtestchannel000000000AA' &&
        topics[0].chn === 'Test Channel', topics);

    await page.evaluate(() => window.__streamShield.pause());
    await sleep(150);
    const pausedState = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'state').pop()[1]);
    const exactPos = await page.evaluate(() => Math.floor(document.querySelector('video').currentTime));
    check('pause command pauses and reports', pausedState.playing === false);
    check('paused state reports the exact position (for resume)', pausedState.pos === exactPos, [pausedState.pos, exactPos]);
    await page.evaluate(() => window.__streamShield.togglePlay());
    await sleep(200);
    check('togglePlay resumes', await page.evaluate(() => !document.querySelector('video').paused));
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('SponsorBlock: categories, Skip / Button / Off, Undo, seek-bar marks');
{
    // The app's modes as the config carries them (engine/SponsorCategories.kt defaults).
    const MODES = { sponsor: 'skip', selfpromo: 'skip', interaction: 'skip', intro: 'button', outro: 'button',
        preview: 'button', music_offtopic: 'skip', filler: 'off', poi_highlight: 'mark' };
    const SEGMENTS = [
        { s: 3, e: 8, c: 'sponsor', a: 'skip', id: 'sp1' },
        { s: 10, e: 10, c: 'poi_highlight', a: 'poi', id: 'hl1' },
        { s: 12, e: 16, c: 'intro', a: 'skip', id: 'in1' },
        { s: 18, e: 21, c: 'filler', a: 'skip', id: 'fi1' },
        { s: 23, e: 26, c: 'selfpromo', a: 'mute', id: 'mu1' }
    ];
    // m.youtube's seek bar, as on the live site (December 2026): the line inside yt-progress-bar,
    // under #player-container-id (outside #movie_player).
    const addBar = () => {
        let c = document.getElementById('player-container-id');
        if (!c) {
            c = document.createElement('div');
            c.id = 'player-container-id';
            c.style.cssText = 'position:relative;width:320px;height:180px';
            document.body.appendChild(c);
        }
        const bar = document.createElement('yt-progress-bar');
        const line = document.createElement('div');
        line.className = 'ytProgressBarLineProgressBarLine';
        line.style.cssText = 'position:relative;width:300px;height:3px';
        bar.appendChild(line);
        c.appendChild(bar);
        return true;
    };
    const sponsorLog = (page) => page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'sponsor').map((e) => JSON.parse(e[1])));
    const chip = (page) => page.evaluate(() => {
        const c = document.getElementById('ss-sb-chip');
        return c ? { on: c.classList.contains('ss-on'), kind: c.getAttribute('data-kind'), text: c.textContent,
            label: c.getAttribute('aria-label'), host: c.parentElement && c.parentElement.id } : null;
    });
    const seek = (page, t) => page.evaluate((t) => { document.querySelector('video').currentTime = t; }, t);
    const now = (page) => page.evaluate(() => document.querySelector('video').currentTime);

    const { context, page } = await openWatchPage({ sponsorModes: MODES });
    await page.evaluate(addBar);
    await page.evaluate(() => document.querySelector('video').play());
    await page.evaluate((segs) => window.__streamShield.setSponsorSegments('abc123def45', segs), SEGMENTS);

    // Skip: automatic, then Undo on the video.
    await seek(page, 3.2);
    await sleep(700);
    check('Skip: a sponsor part is skipped by itself', (await now(page)) >= 8, await now(page));
    let log = await sponsorLog(page);
    check('Skip: reported with category, id, length and that the page shows Undo',
        log.length === 1 && log[0].kind === 'auto' && log[0].c === 'sponsor' && log[0].id === 'sp1' && log[0].len === 5 &&
        log[0].v === 'abc123def45' && log[0].chip === true, log);
    let c = await chip(page);
    check('Skip: an Undo chip shows on the video ("Skipped sponsor" + "Undo")',
        c && c.on && c.kind === 'undo' && c.text === 'Skipped sponsorUndo' && c.label === 'Undo: Skipped sponsor' &&
        c.host === 'player-container-id', c);
    // Monochrome (26 Dec 2026): the chip's action is white bold text on the dark chip, no blue.
    const actionLook = await page.evaluate(() => {
        const a = document.querySelector('#ss-sb-chip .ss-sb-action');
        const s = getComputedStyle(a);
        return { color: s.color, weight: s.fontWeight, chip: getComputedStyle(document.getElementById('ss-sb-chip')).color };
    });
    check('Skip: the chip\'s Undo is white and bold, as its text (no accent colour)',
        actionLook.color === 'rgb(255, 255, 255)' && actionLook.weight === '700' && actionLook.chip === 'rgb(255, 255, 255)', actionLook);

    // Undo: back to the start, and not skipped again in this viewing.
    await page.click('#ss-sb-chip');
    await sleep(150);
    const back = await now(page);
    check('Undo: back to the part\'s start', back >= 3 && back < 4, back);
    check('Undo: the chip goes', !(await chip(page)).on);
    await sleep(1200);
    const after = await now(page);
    check('Undo: the part is not skipped again (it plays)', after > back && after < 8, [back, after]);
    log = await sponsorLog(page);
    check('Undo: reported to the app', log.length === 2 && log[1].kind === 'undo' && log[1].id === 'sp1', log);
    await seek(page, 3.5);
    await sleep(600);
    check('Undo: seeking into it again does not skip it either', (await now(page)) < 8, await now(page));

    // Button: a "Skip intro" chip while inside, the part plays until it is tapped.
    await seek(page, 12.2);
    await sleep(600);
    c = await chip(page);
    check('Button: "Skip intro" shows inside an intro', c && c.on && c.kind === 'button' && c.text === 'Skip intro', c);
    check('Button: the intro is not skipped by itself', (await now(page)) < 16, await now(page));
    await page.click('#ss-sb-chip');
    await sleep(300);
    check('Button: a tap skips to its end', (await now(page)) >= 16, await now(page));
    log = await sponsorLog(page);
    check('Button: reported as a button skip', log[log.length - 1].kind === 'button' && log[log.length - 1].c === 'intro', log);
    await seek(page, 12.5);
    await sleep(600);
    check('Button: the chip shows again when the part plays again', (await chip(page)).kind === 'button');
    await seek(page, 16.5);
    await sleep(600);
    check('Button: the chip goes once the part is over', !(await chip(page)).on, await chip(page));

    // Off: nothing happens.
    const before = (await sponsorLog(page)).length;
    await seek(page, 18.2);
    await sleep(700);
    const t18 = await now(page);
    check('Off: a filler part plays (not skipped, no chip)', t18 < 21 && t18 >= 18.2 && !(await chip(page)).on &&
        (await sponsorLog(page)).length === before, [t18, await chip(page)]);

    // Mute parts in Skip mode: muted while they play, the sound back afterwards; YouTube's
    // unmute (section 4) stays out of it.
    await seek(page, 23.2);
    await sleep(700);
    const muted = await page.evaluate(() => ({ muted: document.querySelector('video').muted, t: document.querySelector('video').currentTime }));
    c = await chip(page);
    check('Mute: a mute part is muted, not skipped', muted.muted === true && muted.t < 26, muted);
    check('Mute: "Muted self-promo" with Undo', c && c.on && c.kind === 'mute' && c.text === 'Muted self-promoUndo', c);
    await seek(page, 27);
    await sleep(600);
    check('Mute: the sound comes back after it', await page.evaluate(() => !document.querySelector('video').muted));

    // Seek-bar marks: in the categories in use, in SponsorBlock's colours, placed by length.
    await sleep(1700);
    let marks = await page.evaluate(() => Array.from(document.querySelectorAll('.ytProgressBarLineProgressBarLine > .ss-sb-marks > .ss-sb-mark'))
        .map((m) => ({ c: m.getAttribute('data-c'), left: m.style.left, width: m.style.width, color: getComputedStyle(m).backgroundColor })));
    check('Marks: sponsor, highlight, intro and the mute part (not the filler, which is off)',
        marks.map((m) => m.c).join(',') === 'sponsor,poi_highlight,intro,selfpromo', marks);
    const sp = marks.find((m) => m.c === 'sponsor');
    check('Marks: placed by the video\'s length (3-8 s of 30 s) in SponsorBlock\'s green',
        sp && Math.abs(parseFloat(sp.left) - 10) < 0.01 && Math.abs(parseFloat(sp.width) - 16.667) < 0.01 && sp.color === 'rgb(0, 212, 0)', sp);
    const hl = marks.find((m) => m.c === 'poi_highlight');
    check('Marks: the highlight is a thin pink mark at its point', hl && Math.abs(parseFloat(hl.left) - 33.333) < 0.01 && !hl.width && hl.color === 'rgb(255, 22, 132)', hl);

    // YouTube builds a new bar (m.youtube does per video): the marks come back with the heartbeat.
    await page.evaluate(() => document.querySelector('yt-progress-bar').remove());
    await page.evaluate(addBar);
    await sleep(1800);
    marks = await page.evaluate(() => document.querySelectorAll('.ytProgressBarLineProgressBarLine > .ss-sb-marks > .ss-sb-mark').length);
    check('Marks: put back on a bar YouTube built again', marks === 4, marks);
    const drawnOnce = await page.evaluate(async () => {
        const box = document.querySelector('.ss-sb-marks');
        await new Promise((r) => setTimeout(r, 1700));
        return box === document.querySelector('.ss-sb-marks') && document.querySelectorAll('.ss-sb-marks').length === 1;
    });
    check('Marks: drawn once, not again on every heartbeat', drawnOnce);
    const searches = await page.evaluate(async () => {
        let n = 0;
        const wrap = (proto) => {
            const orig = proto.querySelectorAll;
            proto.querySelectorAll = function (sel) {
                if (/yt-progress-bar|progressContainer/.test(String(sel))) n++;
                return orig.call(this, sel);
            };
            return () => { proto.querySelectorAll = orig; };
        };
        const undo = [wrap(Element.prototype), wrap(Document.prototype)];
        await new Promise((r) => setTimeout(r, 3300));
        undo.forEach((u) => u());
        return n;
    });
    check('Marks in place: the bars are not searched on every heartbeat', searches === 0, searches);

    // A video with chapters (live m.youtube, December 2026): no plain line, a chaptered line with
    // one piece per chapter takes its place. The marks go on the chaptered line.
    await page.evaluate(() => {
        document.querySelector('yt-progress-bar').remove();
        const bar = document.createElement('yt-progress-bar');
        const line = document.createElement('yt-chaptered-progress-bar-line');
        line.style.cssText = 'position:absolute;display:flex;width:300px;height:3px';
        for (let i = 0; i < 3; i++) {
            const piece = document.createElement('div');
            piece.className = 'ytChapteredProgressBarChapteredPlayerBarChapter';
            piece.style.cssText = 'position:relative;width:98px;margin-right:2px;height:3px';
            line.appendChild(piece);
        }
        bar.appendChild(line);
        document.getElementById('player-container-id').appendChild(bar);
    });
    await sleep(1800);
    marks = await page.evaluate(() => Array.from(document.querySelectorAll('yt-chaptered-progress-bar-line > .ss-sb-marks > .ss-sb-mark'))
        .map((m) => m.getAttribute('data-c')).join(','));
    check('Marks: on the chaptered line of a video with chapters', marks === 'sponsor,poi_highlight,intro,selfpromo', marks);
    check('Marks: only there (one set)', (await page.evaluate(() => document.querySelectorAll('.ss-sb-marks').length)) === 1);

    // A mode changed in Settings applies at once: intro off takes its mark away.
    await page.evaluate((m) => window.__streamShield.setConfig({ sponsorModes: Object.assign({}, m, { intro: 'off' }) }), MODES);
    marks = await page.evaluate(() => Array.from(document.querySelectorAll('.ss-sb-mark')).map((m) => m.getAttribute('data-c')).join(','));
    check('Marks: a category turned off loses its mark at once', marks === 'sponsor,poi_highlight,selfpromo', marks);
    await seek(page, 12.2);
    await sleep(600);
    check('Off: no button for an intro turned off', !(await chip(page)).on && (await now(page)) < 16);
    await page.evaluate((m) => window.__streamShield.setConfig({ sponsorModes: m }), MODES);

    // Not the floating card / mini-player (pageFull false), not in PiP: no chips; skips go on,
    // reported without a chip so the app's banner offers Undo.
    await page.evaluate(() => window.__streamShield.setConfig({ pageFull: false }));
    await seek(page, 12.2);
    await sleep(600);
    check('Card / mini-player: no Skip button', !(await chip(page)).on);
    await page.evaluate((segs) => window.__streamShield.setSponsorSegments('abc123def45', segs.concat([{ s: 28, e: 29.5, c: 'interaction', a: 'skip', id: 'ia1' }])), SEGMENTS);
    await seek(page, 28.1);
    await sleep(700);
    log = await sponsorLog(page);
    let last = log[log.length - 1];
    check('Card / mini-player: an automatic skip still happens, reported for the app\'s banner',
        last.kind === 'auto' && last.id === 'ia1' && last.chip === false && !(await chip(page)).on, [last, await chip(page)]);
    const undone = await page.evaluate(() => window.__streamShield.sponsorUndo('ia1'));
    await sleep(150);
    const tUndo = await now(page);
    check('The banner\'s Undo (sponsorUndo) goes back to the part', undone === true && tUndo >= 28 && tUndo < 29.5, [undone, tUndo]);
    check('sponsorUndo of an unknown part does nothing', (await page.evaluate(() => window.__streamShield.sponsorUndo('nope'))) === false);
    await page.evaluate(() => window.__streamShield.setConfig({ pageFull: true }));

    await page.evaluate(() => window.__streamShield.setConfig({ pip: true }));
    await seek(page, 12.2);
    await sleep(600);
    check('PiP: no Skip button (the part is left alone)', !(await chip(page)).on && (await now(page)) < 16);
    await page.evaluate(() => window.__streamShield.setConfig({ pip: false }));
    await sleep(500);
    check('Out of PiP inside the part: the button shows', (await chip(page)).kind === 'button');

    // The app hidden (screen off, background play): Skip parts are still skipped.
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: false }));
    check('Hidden: the button goes', !(await chip(page)).on);
    await page.evaluate((segs) => window.__streamShield.setSponsorSegments('abc123def45', segs.concat([{ s: 4, e: 7, c: 'sponsor', a: 'skip', id: 'sp2' }])), SEGMENTS);
    await seek(page, 4.1);
    await sleep(700);
    log = await sponsorLog(page);
    last = log[log.length - 1];
    check('Hidden: an automatic skip still happens (no chip)', (await now(page)) >= 7 && last.id === 'sp2' && last.chip === false, [await now(page), last]);
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: true }));

    // During an ad: no chip (the fallback takes the video).
    await seek(page, 12.2);
    await sleep(600);
    check('Before the ad: the button shows', (await chip(page)).kind === 'button');
    await page.evaluate(() => document.getElementById('movie_player').classList.add('ad-showing'));
    await sleep(100);
    check('Ad: the chip goes while an ad plays', !(await chip(page)).on);
    await page.evaluate(() => document.getElementById('movie_player').classList.remove('ad-showing'));
    await sleep(200);

    // SponsorBlock turned off: chips and marks go. The chip must not stay in the page unstyled
    // (it once fell back to display:block with a container-wide icon).
    await seek(page, 12.2);
    await sleep(600);
    check('Before turning off: the button shows', (await chip(page)).kind === 'button');
    await page.evaluate(() => window.__streamShield.setConfig({ sponsorSkip: false }));
    check('Off as a whole: the marks go', (await page.evaluate(() => document.querySelectorAll('.ss-sb-marks').length)) === 0);
    const leftover = await page.evaluate(() => {
        const c = document.getElementById('ss-sb-chip');
        return c ? getComputedStyle(c).display + ' ' + Math.round(c.getBoundingClientRect().height) : 'gone';
    });
    check('Off as a whole: the chip leaves the page', leftover === 'gone', leftover);
    check('Off as a whole: the chip\'s styles stay (hidden by default)',
        await page.evaluate(() => !!document.getElementById('streamshield-sponsor')));
    await page.evaluate(() => window.__streamShield.setConfig({ sponsorSkip: true }));
    await seek(page, 12.3);
    await sleep(600);
    c = await chip(page);
    check('On again: the button comes back, with a 20 px icon', c && c.on && c.kind === 'button' &&
        (await page.evaluate(() => Math.round(document.querySelector('#ss-sb-chip svg').getBoundingClientRect().width))) === 20, c);
    await context.close();
}
{
    // A tap on the chip is not a play/pause tap, even next to YouTube's play/pause button
    // (the tap fix of section 3 would otherwise pause the video 400 ms after Undo).
    const { context, page } = await openWatchPage({ sponsorModes: { sponsor: 'skip' } });
    await page.evaluate(() => {
        document.getElementById('movie_player').style.position = 'relative';
        document.querySelector('video').play();
    });
    await page.evaluate(() => window.__streamShield.setSponsorSegments('abc123def45', [{ s: 2, e: 6, c: 'sponsor', a: 'skip', id: 'a' }]));
    await page.evaluate(() => { document.querySelector('video').currentTime = 2.1; });
    await sleep(600);
    const box = await page.evaluate(() => {
        const c = document.getElementById('ss-sb-chip');
        const r = c.getBoundingClientRect();
        // YouTube's play/pause button right under the chip.
        const b = document.createElement('button');
        b.className = 'icon-button player-control-play-pause-icon';
        b.setAttribute('aria-label', 'Pause video');
        b.style.cssText = `position:fixed;left:${r.left}px;top:${r.top}px;width:${r.width}px;height:${r.height}px`;
        document.getElementById('movie_player').appendChild(b);
        return { on: c.classList.contains('ss-on'), x: r.left + r.width / 2, y: r.top + r.height / 2 };
    });
    check('Chip tap: the Undo chip shows', box.on, box);
    await page.mouse.click(box.x, box.y);
    await sleep(800);
    const after = await page.evaluate(() => ({ paused: document.querySelector('video').paused, t: document.querySelector('video').currentTime }));
    const st = await page.evaluate(() => {
        const s = window.__bridgeLog.filter((e) => e[0] === 'state');
        return s.length ? s[s.length - 1][1] : null;
    });
    check('Chip tap: Undo went back and the video keeps playing (not taken for a pause tap)',
        !after.paused && after.t >= 2 && after.t < 6 && st && st.tapFix === 0, [after, st && st.tapFix]);
    await context.close();
}
{
    // Undo lasts until another video plays: after one without parts, coming back skips again.
    const { context, page } = await openWatchPage({ sponsorModes: { sponsor: 'skip' } });
    await page.evaluate(() => document.querySelector('video').play());
    const segs = [{ s: 2, e: 6, c: 'sponsor', a: 'skip', id: 'a' }];
    await page.evaluate((s) => window.__streamShield.setSponsorSegments('abc123def45', s), segs);
    await page.evaluate(() => { document.querySelector('video').currentTime = 2.1; });
    await sleep(600);
    await page.evaluate(() => window.__streamShield.sponsorUndo('a'));
    await sleep(300);
    const undoneT = await page.evaluate(() => document.querySelector('video').currentTime);
    // Another video without parts (the app sends an empty list), then this one again.
    await page.evaluate(() => window.__streamShield.setSponsorSegments('otherVideo1', []));
    await page.evaluate((s) => window.__streamShield.setSponsorSegments('abc123def45', s), segs);
    await page.evaluate(() => { document.querySelector('video').currentTime = 2.2; });
    await sleep(700);
    const t = await page.evaluate(() => document.querySelector('video').currentTime);
    check('Undo: after another video, the part is skipped again', undoneT < 6 && t >= 6, [undoneT, t]);
    await context.close();
}
{
    // The Undo chip leaves by itself after 5 s; another video's parts are not used.
    const { context, page } = await openWatchPage({ sponsorModes: { sponsor: 'skip' } });
    await page.evaluate(() => document.querySelector('video').play());
    await page.evaluate(() => window.__streamShield.setSponsorSegments('abc123def45', [{ s: 2, e: 4, c: 'sponsor', a: 'skip', id: 'a' }]));
    await page.evaluate(() => { document.querySelector('video').currentTime = 2.1; });
    await sleep(600);
    const shown = await page.evaluate(() => document.getElementById('ss-sb-chip').classList.contains('ss-on'));
    await sleep(5000);
    const gone = await page.evaluate(() => !document.getElementById('ss-sb-chip').classList.contains('ss-on'));
    check('Undo chip: shown, then gone after 5 s', shown && gone, [shown, gone]);
    check('Undo chip: built without innerHTML (an svg icon and two spans)', await page.evaluate(() => {
        const c = document.getElementById('ss-sb-chip');
        return c.children.length === 3 && c.children[2].namespaceURI === 'http://www.w3.org/2000/svg';
    }));
    await page.evaluate(() => window.__streamShield.setSponsorSegments('otherVideo1', [{ s: 10, e: 20, c: 'sponsor', a: 'skip', id: 'b' }]));
    await page.evaluate(() => { document.querySelector('video').currentTime = 10.5; });
    await sleep(600);
    const t = await page.evaluate(() => document.querySelector('video').currentTime);
    check('Another video\'s parts are ignored', t < 20, t);
    // The address already names the video but the player still holds another one (its length
    // differs from the video's): nothing is skipped on the old one's clock.
    await page.evaluate(() => JSON.parse(JSON.stringify({ responseContext: {}, playabilityStatus: { status: 'OK' },
        videoDetails: { videoId: 'abc123def45', title: 'Test video', lengthSeconds: '300' } })));
    await page.evaluate(() => window.__streamShield.setSponsorSegments('abc123def45', [{ s: 12, e: 22, c: 'sponsor', a: 'skip', id: 'c' }]));
    await page.evaluate(() => { document.querySelector('video').currentTime = 12.5; });
    await sleep(600);
    const t2 = await page.evaluate(() => document.querySelector('video').currentTime);
    check('Not skipped while the player holds a video of another length', t2 < 22, t2);
    await context.close();
}
{
    // YouTube Music: the non-music part of a music video is skipped, the song's seek bar marked.
    const { context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45');
    await page.evaluate(() => {
        const controls = document.createElement('ytmusic-player-controls');
        const slider = document.createElement('div');
        slider.id = 'progress-bar';
        const container = document.createElement('div');
        container.id = 'progressContainer';
        container.style.cssText = 'position:relative;width:300px;height:2px';
        slider.appendChild(container);
        controls.appendChild(slider);
        document.body.appendChild(controls);
        document.querySelector('video').play();
    });
    await page.evaluate(() => window.__streamShield.setSponsorSegments('abc123def45', [
        { s: 0, e: 5, c: 'music_offtopic', a: 'skip', id: 'mo1' }, { s: 25, e: 30, c: 'music_offtopic', a: 'skip', id: 'mo2' }]));
    await sleep(900);
    const t = await page.evaluate(() => document.querySelector('video').currentTime);
    check('YouTube Music: the non-music start of a music video is skipped (default Skip)', t >= 5, t);
    const log = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'sponsor').map((e) => JSON.parse(e[1])));
    check('YouTube Music: reported as a non-music skip with Undo', log.length === 1 && log[0].c === 'music_offtopic' && log[0].chip === true, log);
    check('YouTube Music: "Skipped non-music part"', (await page.evaluate(() => document.getElementById('ss-sb-chip').textContent)) === 'Skipped non-music partUndo');
    await sleep(1700);
    const marks = await page.evaluate(() => Array.from(document.querySelectorAll('ytmusic-player-controls #progressContainer > .ss-sb-marks > .ss-sb-mark'))
        .map((m) => Math.round(parseFloat(m.style.left)) + '+' + Math.round(parseFloat(m.style.width))));
    check('YouTube Music: both parts marked on its seek bar', marks.join(' ') === '0+17 83+17', marks);
    await context.close();
}
{
    // YouTube Music's ⌄ on the song's page: the app decides, as for its own Back (its music home,
    // or back to the YouTube Music page the song was opened from).
    const { context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45');
    await page.evaluate(() => {
        const pp = document.createElement('ytmusic-player-page');
        const holder = document.createElement('yt-icon-button');
        holder.id = 'collapse-button';
        const button = document.createElement('button');
        button.id = 'collapseInner';
        button.textContent = 'v';
        button.style.cssText = 'position:fixed;top:0;left:0;width:48px;height:48px;z-index:9999';
        holder.appendChild(button);
        pp.appendChild(holder);
        document.body.appendChild(pp);
        window.__ytmMinimized = 0;
        holder.addEventListener('click', () => { window.__ytmMinimized++; });
    });
    await page.click('#collapseInner');
    await sleep(100);
    let r = await page.evaluate(() => ({ minimized: window.__ytmMinimized, log: window.__bridgeLog.filter((e) => e[0] === 'musicMinimize') }));
    check("YouTube Music's ⌄: stopped before YouTube Music minimizes", r.minimized === 0, r);
    check("YouTube Music's ⌄: the app is told", r.log.length === 1 && /^https:\/\/music\.youtube\.com\/watch/.test(r.log[0][1]), r.log);
    await page.evaluate(() => document.getElementById('collapseInner').click());
    r = await page.evaluate(() => ({ minimized: window.__ytmMinimized, log: window.__bridgeLog.filter((e) => e[0] === 'musicMinimize').length }));
    check("a click YouTube Music's own script makes is left alone", r.minimized === 1 && r.log === 1, r);
    await context.close();
}
{
    // m.youtube.com has no YouTube Music player: nothing stops there.
    const { context, page } = await openWatchPage();
    await page.evaluate(() => {
        const pp = document.createElement('ytmusic-player-page');
        const holder = document.createElement('yt-icon-button');
        holder.id = 'collapse-button';
        holder.innerHTML = '<button id="collapseInner" style="position:fixed;top:0;left:0;width:48px;height:48px;z-index:9999">v</button>';
        pp.appendChild(holder);
        document.body.appendChild(pp);
        window.__ytmMinimized = 0;
        holder.addEventListener('click', () => { window.__ytmMinimized++; });
    });
    await page.click('#collapseInner');
    await sleep(100);
    const r = await page.evaluate(() => ({ minimized: window.__ytmMinimized, log: window.__bridgeLog.filter((e) => e[0] === 'musicMinimize').length }));
    check('m.youtube.com: a ⌄ there is not taken', r.minimized === 1 && r.log === 0, r);
    await context.close();
}
{
    // The swipe down on YouTube Music's song screen: the app takes it natively, only for a touch
    // the page agrees to at its touchstart (above the progress bar, the song player open, nothing
    // pulled up over it, no menu or dialog open). The answer names the progress bar's top.
    const musicSongScreen = () => {
        const box = (tag, id, top, height) => {
            const el = document.createElement(tag);
            if (id) el.id = id;
            el.style.cssText = 'position:absolute;left:0;width:360px;top:' + top + 'px;height:' + height + 'px;display:block';
            return el;
        };
        const pp = document.createElement('ytmusic-player-page');
        pp.id = 'player-page';
        pp.setAttribute('player-page-open', '');
        pp.setAttribute('player-page-ui-state', 'FULL_PLAYER_VIEW');
        pp.style.cssText = 'position:fixed;left:0;top:0;width:360px;height:740px;display:block;z-index:9000;background:#000';
        const collapse = box('yt-icon-button', 'collapse-button', 8, 48);
        collapse.style.width = '48px';
        pp.appendChild(collapse);
        pp.appendChild(box('div', 'msCover', 120, 300));
        pp.appendChild(box('div', 'msTitle', 440, 50));
        const controls = box('ytmusic-player-controls', '', 500, 200);
        const bar = box('tp-yt-paper-slider', 'progress-bar', 0, 32);
        bar.className = 'msBar';
        controls.appendChild(bar);
        controls.appendChild(box('button', 'msPlay', 80, 64));
        pp.appendChild(controls);
        // YouTube Music's own player bar inside the page: its progress bar is not drawn there.
        const playerBar = document.createElement('ytmusic-player-bar');
        const hiddenBar = document.createElement('tp-yt-paper-slider');
        hiddenBar.id = 'progress-bar';
        hiddenBar.style.cssText = 'display:block;width:0;height:0';
        playerBar.appendChild(hiddenBar);
        pp.insertBefore(playerBar, pp.firstChild);
        pp.appendChild(box('div', 'side-panel', 700, 40));
        document.body.appendChild(pp);
        const popups = document.createElement('ytmusic-popup-container');
        const dropdown = document.createElement('tp-yt-iron-dropdown');
        dropdown.id = 'msMenu';
        dropdown.style.cssText = 'position:fixed;left:150px;top:50px;width:200px;height:300px;display:none;z-index:9500';
        popups.appendChild(dropdown);
        document.body.appendChild(popups);
    };
    const touchOn = (page, selector) => page.evaluate((selector) => {
        window.__bridgeLog.length = 0;
        const el = document.querySelector(selector);
        const r = el.getBoundingClientRect();
        const t = new Touch({ identifier: 1, target: el, clientX: r.left + r.width / 2, clientY: r.top + r.height / 2 });
        el.dispatchEvent(new TouchEvent('touchstart', { bubbles: true, cancelable: true, touches: [t], changedTouches: [t], targetTouches: [t] }));
        el.dispatchEvent(new TouchEvent('touchend', { bubbles: true, cancelable: true, touches: [], changedTouches: [t] }));
        return window.__bridgeLog.filter((e) => e[0] === 'musicSwipe').map((e) => e[1]);
    }, selector);
    const { context, page } = await openWatchPage({ nativePull: true, pageFull: true, pull: 'refresh' }, 'https://music.youtube.com/watch?v=abc123def45');
    await page.evaluate(musicSongScreen);
    let l = await touchOn(page, '#msCover');
    check('song screen: a touch on the cover may start the swipe, naming the progress bar\'s top',
        l.length === 1 && l[0].barTop === 500, l);
    l = await touchOn(page, '#msTitle');
    check('song screen: and one on the title', l.length === 1 && l[0].barTop === 500, l);
    l = await touchOn(page, '#collapse-button');
    check('song screen: and one on the top bar', l.length === 1, l);
    l = await touchOn(page, '.msBar');
    check('song screen: not on the progress bar (seeking stays YouTube Music\'s)', l.length === 0, l);
    l = await touchOn(page, '#msPlay');
    check('song screen: not below the progress bar', l.length === 0, l);
    l = await touchOn(page, '#side-panel');
    check('song screen: not on the Up next tabs', l.length === 0, l);
    await page.evaluate(() => { document.getElementById('msMenu').style.display = 'block'; });
    l = await touchOn(page, '#msCover');
    check('song screen: not while YouTube Music\'s menu is open', l.length === 0, l);
    await page.evaluate(() => {
        const d = document.getElementById('msMenu');
        d.style.display = 'none';
        d.setAttribute('aria-hidden', 'true');
    });
    l = await touchOn(page, '#msCover');
    check('song screen: again once the menu has closed', l.length === 1, l);
    await page.evaluate(() => {
        const dialog = document.createElement('tp-yt-paper-dialog');
        dialog.id = 'msDialog';
        dialog.style.cssText = 'position:fixed;left:20px;top:200px;width:300px;height:200px;display:block;z-index:9600';
        document.body.appendChild(dialog);
    });
    l = await touchOn(page, '#msCover');
    check('song screen: not while a dialog is open', l.length === 0, l);
    await page.evaluate(() => document.getElementById('msDialog').remove());
    await page.evaluate(() => {
        const pp = document.getElementById('player-page');
        pp.setAttribute('player-page-ui-state', 'TABS_VIEW');
        pp.setAttribute('is-tabs-view', '');
    });
    l = await touchOn(page, '#msCover');
    check('song screen: not while Up next / Lyrics / Related is pulled up over the player', l.length === 0, l);
    await page.evaluate(() => {
        const pp = document.getElementById('player-page');
        pp.setAttribute('player-page-ui-state', 'FULL_PLAYER_VIEW');
        pp.removeAttribute('is-tabs-view');
    });
    l = await touchOn(page, '#msCover');
    check('song screen: again once the panel is down', l.length === 1, l);
    // A wider layout (a tablet, a phone on its side) may put Up next beside the player, above the
    // progress bar's top: a downward drag on its list scrolls it. So may another list that scrolls.
    await page.evaluate(() => {
        const sp = document.getElementById('side-panel');
        sp.style.cssText = 'position:absolute;left:200px;width:160px;top:60px;height:400px;display:block;overflow-y:auto';
        const row = document.createElement('div');
        row.id = 'msQueueRow';
        row.style.cssText = 'display:block;height:420px';
        sp.appendChild(row);
        const list = document.createElement('div');
        list.id = 'msList';
        list.style.cssText = 'position:absolute;left:0;width:150px;top:60px;height:300px;display:block;overflow-y:auto';
        const inner = document.createElement('div');
        inner.id = 'msListRow';
        inner.style.cssText = 'display:block;height:400px';
        list.appendChild(inner);
        document.getElementById('player-page').appendChild(list);
    });
    l = await touchOn(page, '#msQueueRow');
    check('song screen: not on Up next laid beside the player, above the progress bar', l.length === 0, l);
    l = await touchOn(page, '#msListRow');
    check('song screen: not on another list there that scrolls (at its top or not)', l.length === 0, l);
    await page.evaluate(() => {
        document.getElementById('msList').remove();
        const sp = document.getElementById('side-panel');
        sp.textContent = '';
        sp.style.cssText = 'position:absolute;left:0;width:360px;top:700px;height:40px;display:block';
        // A box that may scroll but is no taller than itself (as around the live song screen).
        document.getElementById('msTitle').style.overflowY = 'auto';
    });
    l = await touchOn(page, '#msTitle');
    check('song screen: a box that could scroll but has nothing more to show does not stop it', l.length === 1, l);
    // A real downward drag (the Music tab's pull-to-refresh is on): only the app's swipe is asked
    // for, the page starts no pull-to-refresh of its own. The same drag at the top of a page does.
    const dragOn = (page, selector) => page.evaluate(async (selector) => {
        window.__bridgeLog.length = 0;
        const el = document.querySelector(selector);
        const r = el.getBoundingClientRect();
        const x = r.left + r.width / 2;
        const y0 = r.top + 10;
        const frame = () => new Promise((res) => requestAnimationFrame(() => res()));
        const send = (type, y, down) => {
            const t = new Touch({ identifier: 1, target: el, clientX: x, clientY: y });
            el.dispatchEvent(new TouchEvent(type, { bubbles: true, cancelable: true, touches: down ? [t] : [],
                targetTouches: down ? [t] : [], changedTouches: [t] }));
        };
        send('touchstart', y0, true);
        for (let dy = 20; dy <= 140; dy += 20) {
            send('touchmove', y0 + dy, true);
            await frame();
        }
        send('touchend', y0 + 140, false);
        await frame();
        await frame();
        return window.__bridgeLog.map((e) => e[0]).filter((n) => n === 'musicSwipe' || n === 'pull' || n === 'pullEnd');
    }, selector);
    for (const [selector, name] of [['#msCover', 'the cover'], ['#collapse-button', 'the top bar']]) {
        l = await dragOn(page, selector);
        check('song screen: a drag down on ' + name + ' asks for the swipe once and starts no pull of the page\'s own',
            l.filter((n) => n === 'musicSwipe').length === 1 && !l.includes('pull') && !l.includes('pullEnd'), l);
    }
    await page.evaluate(() => {
        const top = document.createElement('div');
        top.id = 'msPageTop';
        top.style.cssText = 'display:block;height:80px';
        document.body.insertBefore(top, document.body.firstChild);
    });
    l = await dragOn(page, '#msPageTop');
    check('song screen: (the same drag at the top of the page under it is a pull-to-refresh)',
        !l.includes('musicSwipe') && l.includes('pull') && l.includes('pullEnd'), l);
    await page.evaluate(() => document.getElementById('msPageTop').remove());
    await page.evaluate(() => window.__streamShield.setConfig({ pageFull: false }));
    l = await touchOn(page, '#msCover');
    check('song screen: not while the page is not shown full size (minimized, under the tabs)', l.length === 0, l);
    await page.evaluate(() => window.__streamShield.setConfig({ pageFull: true }));
    await page.evaluate(() => document.getElementById('player-page').removeAttribute('player-page-open'));
    l = await touchOn(page, '#msCover');
    check('song screen: not when YouTube Music\'s player page is closed (its own pages)', l.length === 0, l);
    await context.close();
}
{
    // The swipe went back to the YouTube Music page under the song: the app has moved the song
    // screen out of sight already, so the page goes back itself and YouTube Music's own collapse
    // (its player page sliding down for 300 ms) ends at once for a moment; its animationend still
    // comes.
    const { context, page } = await openWatchPage({ nativePull: true, pageFull: true }, 'https://music.youtube.com/watch?v=abc123def45');
    const r = await page.evaluate(async () => {
        const css = document.createElement('style');
        css.textContent = '@keyframes ytm-collapse { from { transform: none; } to { transform: translateY(100%); } }' +
            'ytmusic-player-page.collapsing { animation: ytm-collapse 300ms linear; }';
        document.head.appendChild(css);
        const pp = document.createElement('ytmusic-player-page');
        pp.style.cssText = 'position:fixed;left:0;top:0;width:360px;height:740px;display:block';
        document.body.appendChild(pp);
        window.__backs = 0;
        history.back = () => { window.__backs++; };
        const answer = window.__streamShield.quickMusicBack();
        const t0 = performance.now();
        const ended = new Promise((res) => pp.addEventListener('animationend', () => res(performance.now() - t0), { once: true }));
        pp.classList.add('collapsing');
        const ms = await Promise.race([ended, new Promise((res) => setTimeout(() => res(-1), 250))]);
        return { answer, ms, backs: window.__backs, styled: !!document.getElementById('streamshield-music-quick-collapse') };
    });
    check('quick collapse: the page goes back itself', r.answer === true && r.backs === 1, r);
    check('quick collapse: YouTube Music\'s collapse ends at once and still says so', r.ms >= 0 && r.ms < 120, r);
    check('quick collapse: for a moment only', r.styled === true, r);
    await sleep(1100);
    const after = await page.evaluate(async () => {
        const pp = document.querySelector('ytmusic-player-page');
        pp.classList.remove('collapsing');
        void pp.offsetWidth;
        pp.classList.add('collapsing');
        const a = pp.getAnimations()[0];
        return { styled: !!document.getElementById('streamshield-music-quick-collapse'),
            duration: a ? a.effect.getComputedTiming().duration : null };
    });
    check('quick collapse: a second later YouTube Music\'s animations are its own again', after.styled === false && after.duration === 300, after);
    await context.close();
    const mweb = await openWatchPage({ nativePull: true, pageFull: true });
    const no = await mweb.page.evaluate(() => {
        window.__backs = 0;
        history.back = () => { window.__backs++; };
        return { answer: window.__streamShield.quickMusicBack(), backs: window.__backs,
            styled: !!document.getElementById('streamshield-music-quick-collapse') };
    });
    check('quick collapse: nothing on m.youtube.com (the app goes back itself)', no.answer === false && no.backs === 0 && no.styled === false, no);
    await mweb.context.close();
}
{
    // YouTube Music's Up next / Lyrics / Related panel pulled up over the song screen (TABS_VIEW):
    // the app's Back lets it down first, as YouTube Music's own tap on the bar above it does (the
    // player page's onTopPlayerBarClick, which changes the state at once), and a song the app
    // opens or shows again ('hidden' / 'shown') comes with the player view.
    const songPage = (kind) => {
        const pp = document.createElement('ytmusic-player-page');
        pp.setAttribute('player-page-open', '');
        pp.setAttribute('player-page-ui-state', 'TABS_VIEW');
        pp.setAttribute('is-tabs-view', '');
        document.body.appendChild(pp);
        window.__calls = [];
        const toView = (s) => {
            pp.setAttribute('player-page-ui-state', s);
            if (s === 'TABS_VIEW') pp.setAttribute('is-tabs-view', ''); else pp.removeAttribute('is-tabs-view');
        };
        window.__toView = toView;
        const ctrl = {};
        if (kind === 'top bar') ctrl.onTopPlayerBarClick = () => { window.__calls.push('top bar'); toView('FULL_PLAYER_VIEW'); };
        if (kind === 'transition' || kind === 'top bar') ctrl.transition = (s) => { window.__calls.push('transition ' + s); toView(s); };
        if (kind === 'refuses') ctrl.onTopPlayerBarClick = () => { window.__calls.push('top bar'); };
        pp.polymerController = ctrl;
    };
    const { context, page } = await openWatchPage({ nativePull: true, pageFull: true }, 'https://music.youtube.com/watch?v=abc123def45');
    let r = await page.evaluate((fn) => {
        eval('(' + fn + ')')('top bar');
        const first = window.__streamShield.closeMusicPanel('back');
        const pp = document.querySelector('ytmusic-player-page');
        const state = pp.getAttribute('player-page-ui-state');
        const second = window.__streamShield.closeMusicPanel('back');
        return { first, state, tabs: pp.hasAttribute('is-tabs-view'), second, calls: window.__calls,
            stats: window.__streamShield.internals.musicPanel() };
    }, songPage.toString());
    check('music panel: Back lets the pulled-up panel down with YouTube Music\'s own tap on the bar above it',
        r.first === true && r.state === 'FULL_PLAYER_VIEW' && !r.tabs && r.calls.join() === 'top bar', r);
    check('music panel: the next Back finds no panel (the app minimizes as before)', r.second === false && r.calls.length === 1, r);
    check('music panel: counted with what asked', r.stats.closed === 1 && r.stats.lastWhy === 'back' && r.stats.lastHow === 'top bar', r);
    r = await page.evaluate(() => {
        window.__calls = [];
        window.__toView('TABS_VIEW');
        const hidden = window.__streamShield.closeMusicPanel('hidden');
        return { hidden, calls: window.__calls };
    });
    check('music panel: a song shown again (the page under the tabs, then shown) comes with the player view',
        r.hidden === true && r.calls.join() === 'top bar', r);
    // A panel pulled up after the song showed is the user's: the page itself never pulls it down
    // (its heartbeat, media events and state reports, a song tapped in the page). Only the app's
    // calls do (Back, the page covered or shown, an open of the app's; tested in MusicPanelTest).
    r = await page.evaluate(async () => {
        window.__calls = [];
        window.__toView('TABS_VIEW');
        const v = document.querySelector('video');
        for (const type of ['pause', 'playing', 'timeupdate', 'seeked', 'ratechange']) v.dispatchEvent(new Event(type));
        const a = document.createElement('a');
        a.href = '/watch?v=zyxwvut9876';
        a.addEventListener('click', (e) => e.preventDefault());
        document.body.appendChild(a);
        a.click();
        a.remove();
        window.__streamShield.setConfig && window.__streamShield.setConfig({ nativePull: true, pageFull: true });
        await new Promise((res) => setTimeout(res, 3300));   // two heartbeats (1.5 s)
        return { calls: window.__calls, still: document.querySelector('ytmusic-player-page').getAttribute('player-page-ui-state'),
            closed: window.__streamShield.internals.musicPanel().closed };
    });
    check('music panel: one pulled up afterwards stays up (heartbeats, media events, a tap in the page)',
        r.still === 'TABS_VIEW' && r.calls.length === 0 && r.closed === 2, r);
    r = await page.evaluate(() => {
        const pp = document.querySelector('ytmusic-player-page');
        pp.removeAttribute('player-page-open');
        window.__calls = [];
        const closedPage = window.__streamShield.closeMusicPanel('shown');
        pp.setAttribute('player-page-open', '');
        window.__toView('FULL_PLAYER_VIEW');
        const down = window.__streamShield.closeMusicPanel('shown');
        return { closedPage, down, calls: window.__calls };
    });
    check('music panel: nothing when the player page is closed or the panel is down', r.closedPage === false && r.down === false && r.calls.length === 0, r);
    r = await page.evaluate((fn) => {
        document.querySelector('ytmusic-player-page').remove();
        eval('(' + fn + ')')('transition');
        const ok = window.__streamShield.closeMusicPanel('back');
        return { ok, calls: window.__calls };
    }, songPage.toString());
    check('music panel: without the bar\'s tap, the transition the drag handle ends in', r.ok === true && r.calls.join() === 'transition FULL_PLAYER_VIEW', r);
    r = await page.evaluate((fn) => {
        document.querySelector('ytmusic-player-page').remove();
        eval('(' + fn + ')')('refuses');
        const refused = window.__streamShield.closeMusicPanel('back');
        document.querySelector('ytmusic-player-page').remove();
        eval('(' + fn + ')')('none');
        const none = window.__streamShield.closeMusicPanel('back');
        return { refused, none, stats: window.__streamShield.internals.musicPanel() };
    }, songPage.toString());
    check('music panel: a page that does not take it (or has neither) answers false: the app\'s Back goes on',
        r.refused === false && r.none === false && r.stats.refused === 2, r);
    await context.close();
    for (const [config, url, name] of [
        [{ nativePull: true, pageFull: true }, 'https://m.youtube.com/watch?v=abc123def45', 'm.youtube.com'],
        [{ nativePull: true, pageFull: true, role: 'browse' }, 'https://music.youtube.com/watch?v=abc123def45', 'the browse page']]) {
        const other = await openWatchPage(config, url);
        const o = await other.page.evaluate((fn) => {
            eval('(' + fn + ')')('top bar');
            return { answer: window.__streamShield.closeMusicPanel('back'), calls: window.__calls };
        }, songPage.toString());
        check('music panel: nothing on ' + name, o.answer === false && o.calls.length === 0, o);
        await other.context.close();
    }
}
{
    // m.youtube.com and the browse page: never.
    for (const [config, url, name] of [
        [{ nativePull: true, pageFull: true }, 'https://m.youtube.com/watch?v=abc123def45', 'm.youtube.com'],
        [{ nativePull: true, pageFull: true, role: 'browse' }, 'https://music.youtube.com/watch?v=abc123def45', 'the browse page']]) {
        const { context, page } = await openWatchPage(config, url);
        await page.evaluate(() => {
            const pp = document.createElement('ytmusic-player-page');
            pp.setAttribute('player-page-open', '');
            pp.setAttribute('player-page-ui-state', 'FULL_PLAYER_VIEW');
            pp.style.cssText = 'position:fixed;left:0;top:0;width:360px;height:740px;display:block;z-index:9000';
            const cover = document.createElement('div');
            cover.id = 'msCover';
            cover.style.cssText = 'position:absolute;top:100px;height:200px;width:360px';
            const bar = document.createElement('tp-yt-paper-slider');
            bar.id = 'progress-bar';
            bar.style.cssText = 'position:absolute;display:block;top:500px;height:32px;width:300px';
            pp.appendChild(cover);
            pp.appendChild(bar);
            document.body.appendChild(pp);
        });
        const l = await page.evaluate(() => {
            window.__bridgeLog.length = 0;
            const el = document.getElementById('msCover');
            const t = new Touch({ identifier: 1, target: el, clientX: 100, clientY: 150 });
            el.dispatchEvent(new TouchEvent('touchstart', { bubbles: true, cancelable: true, touches: [t], changedTouches: [t], targetTouches: [t] }));
            return window.__bridgeLog.filter((e) => e[0] === 'musicSwipe').length;
        });
        check(name + ': no song screen swipe', l === 0, l);
        await context.close();
    }
}
{
    // YouTube Music's player page minimized inside the site (browsing its pages in the Music tab;
    // pageFull is true there): its player is a 48 px thumbnail at the bottom (live site, December
    // 2026). No chip goes into it: the skip is reported without one, so the app's banner offers
    // Undo, and a Button part is left alone until the player page is open again.
    const { context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45');
    await page.evaluate(() => {
        const p = document.createElement('ytmusic-player');
        p.id = 'player';
        p.style.cssText = 'position:fixed;left:8px;bottom:8px;width:48px;height:48px;display:block';
        document.body.appendChild(p);
        document.querySelector('video').play();
    });
    await page.evaluate(() => window.__streamShield.setSponsorSegments('abc123def45', [
        { s: 0, e: 4, c: 'music_offtopic', a: 'skip', id: 'mo1' }, { s: 10, e: 14, c: 'intro', a: 'skip', id: 'in1' }]));
    await sleep(900);
    const t = await page.evaluate(() => document.querySelector('video').currentTime);
    const log = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'sponsor').map((e) => JSON.parse(e[1])));
    const shownOn = () => page.evaluate(() => {
        const c = document.getElementById('ss-sb-chip');
        return c && c.classList.contains('ss-on') ? c.getAttribute('data-kind') + '@' + c.parentElement.tagName.toLowerCase() : '';
    });
    check('Minimized YouTube Music player: skipped, reported without a chip (the banner offers Undo)',
        t >= 4 && log.length === 1 && log[0].kind === 'auto' && log[0].chip === false, [t, log]);
    check('Minimized YouTube Music player: no chip in the thumbnail', (await shownOn()) === '', await shownOn());
    await page.evaluate(() => { document.querySelector('video').currentTime = 10.2; });
    await sleep(700);
    check('Minimized YouTube Music player: no Skip button, the intro plays',
        (await shownOn()) === '' && (await page.evaluate(() => document.querySelector('video').currentTime)) < 14);
    // The player page opened again: a full-size player, the button shows in it.
    await page.evaluate(() => { document.getElementById('player').style.cssText = 'position:fixed;left:0;top:0;width:400px;height:300px;display:block'; });
    await sleep(700);
    check('YouTube Music player page open: the Skip button shows on the player', (await shownOn()) === 'button@ytmusic-player', await shownOn());
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Picture-in-picture layout');
{
    const { context, page } = await openWatchPage();
    await page.setViewportSize({ width: 400, height: 225 });
    await page.evaluate(() => window.__streamShield.setConfig({ pip: true }));
    const inPip = await page.evaluate(() => {
        const p = document.getElementById('movie_player').getBoundingClientRect();
        return { style: !!document.getElementById('streamshield-pip'), w: p.width, h: p.height, top: p.top };
    });
    check('PiP style fills the window with the player', inPip.style && inPip.w === 400 && inPip.h === 225 && inPip.top === 0, inPip);
    const videoBox = await page.evaluate(() => { const r = document.querySelector('video').getBoundingClientRect(); return { w: r.width, h: r.height }; });
    check('PiP: the video itself fills the window', videoBox.w === 400 && videoBox.h === 225, videoBox);

    await page.evaluate(() => {
        const v = document.querySelector('video');
        window.__pauseEvents = 0;
        v.addEventListener('pause', () => window.__pauseEvents++);
        // Mock of YouTube's player API, used for resuming.
        window.__playVideoCalls = 0;
        document.getElementById('movie_player').playVideo = () => { window.__playVideoCalls++; v.play(); };
        return v.play();
    });
    await sleep(200);
    // YouTube's player calling pause() when the window turns into PiP, repeatedly.
    await page.evaluate(() => { for (let i = 0; i < 3; i++) document.querySelector('video').pause(); });
    await sleep(300);
    const pipPause = await page.evaluate(() => ({
        paused: document.querySelector('video').paused,
        pauseEvents: window.__pauseEvents,
        state: (window.__streamShield.reportState(), window.__bridgeLog.filter((e) => e[0] === 'state').pop()[1])
    }));
    check('PiP: page pause calls are refused (no pause/play stutter)', !pipPause.paused && pipPause.pauseEvents === 0, pipPause);
    check('PiP: refused pauses are counted for diagnostics', pipPause.state.pipBlocked === 3, pipPause.state);
    check("PiP: YouTube's player is told to keep playing (keeps live streams loading)",
        (await page.evaluate(() => window.__playVideoCalls)) >= 1);
    await page.evaluate(() => window.__streamShield.togglePlay()); // the PiP window's pause button
    await sleep(1200);
    check("PiP: the user's own pause is respected", await page.evaluate(() => document.querySelector('video').paused));
    await page.evaluate(() => window.__streamShield.togglePlay());
    await sleep(300);
    check('PiP: play button resumes', await page.evaluate(() => !document.querySelector('video').paused));
    check("PiP: resuming goes through YouTube's player API", (await page.evaluate(() => window.__playVideoCalls)) >= 1);

    await page.setViewportSize({ width: 412, height: 800 });
    await page.evaluate(() => { window.__resizeEvents = 0; window.__streamShield.setConfig({ pip: false }); });
    await page.evaluate(() => document.querySelector('video').pause());
    check('outside PiP, the page can pause normally', await page.evaluate(() => document.querySelector('video').paused));
    await sleep(1200);
    const outPip = await page.evaluate(() => ({ style: !!document.getElementById('streamshield-pip'), resizes: window.__resizeEvents }));
    check('PiP style removed on exit', outPip.style === false, outPip);
    check('resize re-dispatched so the player re-lays out (fixes cropped view)', outPip.resizes >= 5, outPip);

    // The PiP window closed (Android 17: the app stops, then PiP ends): the page is nudged again
    // when the app is shown, as it settles to its real size then.
    const resizesAfter = async (change) => {
        await page.evaluate(() => { window.__resizeEvents = 0; });
        await page.evaluate(change);
        await sleep(1200);
        return page.evaluate(() => window.__resizeEvents);
    };
    await page.evaluate(() => window.__streamShield.setConfig({ pip: true }));
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: false }));
    await page.evaluate(() => window.__streamShield.setConfig({ pip: false }));
    await sleep(1200);
    const shownAfterClose = await resizesAfter(() => window.__streamShield.setConfig({ appVisible: true }));
    check('PiP window closed (stopped first): shown again, the page is nudged', shownAfterClose >= 5, shownAfterClose);
    const shownAgain = await resizesAfter(async () => {
        window.__streamShield.setConfig({ appVisible: false });
        window.__streamShield.setConfig({ appVisible: true });
    });
    check('only once: a later return without PiP is not nudged', shownAgain === 0, shownAgain);
    // Older Android versions: PiP ends, then the app stops.
    await page.evaluate(() => window.__streamShield.setConfig({ pip: true }));
    await page.evaluate(() => { window.__streamShield.setConfig({ pip: false }); window.__streamShield.setConfig({ appVisible: false }); });
    await sleep(1200);
    const shownAfterOldOrder = await resizesAfter(() => window.__streamShield.setConfig({ appVisible: true }));
    check('PiP window closed (PiP ended first): shown again, the page is nudged', shownAfterOldOrder >= 5, shownAfterOldOrder);
    // PiP expanded to the app (nothing hidden): the nudge on leaving PiP is enough; a return
    // to the app later is not nudged.
    await page.evaluate(() => window.__streamShield.setConfig({ pip: true }));
    await page.evaluate(() => window.__streamShield.setConfig({ pip: false }));
    await sleep(2200);
    const shownAfterExpand = await resizesAfter(async () => {
        window.__streamShield.setConfig({ appVisible: false });
        window.__streamShield.setConfig({ appVisible: true });
    });
    check('PiP expanded, the app left and shown later: no extra nudge', shownAfterExpand === 0, shownAfterExpand);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Performance');
{
    const { context, page } = await openWatchPage();
    const perf = await page.evaluate(() => {
        const items = [];
        for (let i = 0; i < 3000; i++) {
            items.push(i % 25 === 0
                ? { richItemRenderer: { content: { adSlotRenderer: { slotId: 'ad' + i, payload: 'x'.repeat(200) } } } }
                : { richItemRenderer: { content: { videoRenderer: { videoId: 'v' + i, title: { runs: [{ text: 'Video ' + i }] },
                    thumbnail: { thumbnails: [{ url: 'https://i.ytimg.com/vi/' + i + '/hq.jpg', width: 480, height: 360 }] },
                    description: 'y'.repeat(400) } } } });
        }
        const text = JSON.stringify({ responseContext: {}, contents: { richGridRenderer: { contents: items } } });
        // Reference: the browser's own parser, captured before any page code ran is not possible
        // here, so compare against parsing a copy without the trigger keyword.
        const plain = text.replace('responseContext', 'responseKontext');
        const runs = 5;
        let hooked = 0, base = 0, kept = 0;
        for (let r = 0; r < runs; r++) {
            let t = performance.now(); JSON.parse(plain); base += performance.now() - t;
            t = performance.now(); const out = JSON.parse(text); hooked += performance.now() - t;
            kept = out.contents.richGridRenderer.contents.length;
        }
        return { mb: (text.length / 1e6).toFixed(2), base: base / runs, hooked: hooked / runs, kept };
    });
    console.log(`       ${perf.mb} MB response: parse ${perf.base.toFixed(1)} ms, parse+prune ${perf.hooked.toFixed(1)} ms`);
    check('pruning keeps all 2880 real items', perf.kept === 2880, perf.kept);
    check('pruning overhead on a large feed response is small (< 25 ms)', perf.hooked - perf.base < 25, perf);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Next / previous / autoplay');
{
    const { context, page } = await openWatchPage();
    await page.evaluate(() => document.querySelector('video').play());
    await sleep(300);
    const viaNext = await page.evaluate(() => window.__streamShield.next());
    check("next() uses the page's own Media Session handler", viaNext === 'mediaSession' &&
        (await page.evaluate(() => window.__nextCalls)) === 1, viaNext);

    await page.evaluate(() => { document.querySelector('video').currentTime = 12; });
    await sleep(200);
    const viaPrev = await page.evaluate(() => window.__streamShield.previous());
    const tAfterPrev = await page.evaluate(() => document.querySelector('video').currentTime);
    check('previous() past 5 s restarts the video (like the YouTube app)', viaPrev === 'restart' && tAfterPrev < 2, [viaPrev, tAfterPrev]);
    const viaPrev2 = await page.evaluate(() => window.__streamShield.previous());
    check('previous() at the start goes to the previous track', viaPrev2 === 'mediaSession' &&
        (await page.evaluate(() => window.__prevCalls)) === 1, viaPrev2);

    // Autoplay: the video ends and the page does not move on by itself.
    await page.evaluate(() => {
        window.__streamShield.internals.setAutoplayDelay(150);
        const v = document.querySelector('video');
        v.currentTime = v.duration - 0.3;
        v.play();
    });
    await page.waitForFunction(() => document.querySelector('video').ended, null, { timeout: 5000 });
    await sleep(500);
    check('autoplay moves on after a video ends', (await page.evaluate(() => window.__nextCalls)) === 2,
        await page.evaluate(() => window.__nextCalls));
    await context.close();
}
{
    const { context, page } = await openWatchPage({ autoplay: false });
    await page.evaluate(() => {
        window.__streamShield.internals.setAutoplayDelay(150);
        const v = document.querySelector('video');
        v.currentTime = v.duration - 0.3;
        v.play();
    });
    await page.waitForFunction(() => document.querySelector('video').ended, null, { timeout: 5000 });
    await sleep(500);
    check('with autoplay off, nothing happens after the video ends', (await page.evaluate(() => window.__nextCalls)) === 0);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Previous after SponsorBlock skipped the start');
{
    const MODES = { music_offtopic: 'skip', sponsor: 'skip' };
    // The page's own previous (Media Session), recording the time it saw: YouTube Music's player
    // restarts a song past 5 s itself.
    const setup = async (url, segs, contextOptions = {}) => {
        const opened = await openWatchPage({ sponsorModes: MODES }, url, '', contextOptions);
        await opened.page.evaluate((segs) => {
            window.__prevAt = [];
            navigator.mediaSession.setActionHandler('previoustrack', function () {
                window.__prevCalls++;
                window.__prevAt.push(document.querySelector('video').currentTime);
            });
            window.__streamShield.setSponsorSegments('abc123def45', segs);
            const v = document.querySelector('video');
            // Into the start (a seek, so the skip comes even before playback does).
            v.currentTime = 0.1;
            // Not awaited: a play() that stays pending must not hold the test up.
            v.play().catch(() => {});
        }, segs);
        // Playing past the skipped start (a slow start is played again).
        await opened.page.waitForFunction(() => {
            const v = document.querySelector('video');
            if (v.paused) v.play().catch(() => {});
            return v.currentTime >= 4.9;
        }, null, { timeout: 10000, polling: 200 }).catch(() => {});
        return opened;
    };
    const prev = (page) => page.evaluate(() => {
        const r = window.__streamShield.previous();
        return { r, calls: window.__prevCalls, at: (window.__prevAt || []).slice(), t: document.querySelector('video').currentTime,
            start: window.__streamShield.internals.previousStart() };
    });

    // A non-music part from 0:00 skipped (to 0:12): 1 s after where it landed.
    let { context, page } = await setup('https://m.youtube.com/watch?v=abc123def45', [{ s: 0, e: 12, c: 'music_offtopic', a: 'skip', id: 'nm' }]);
    await sleep(1000);
    let r = await prev(page);
    check('previous() within 5 s after a skipped start goes to the track before (the time put back to 0 for the page\'s own previous)',
        r.r === 'mediaSession' && r.calls === 1 && r.at[0] < 1 && r.start.id === 'abc123def45' && Math.abs(r.start.at - 11.5) < 0.6, r);
    // Later in the song (8 s after the landing point): it restarts, as always.
    await page.evaluate(() => { document.querySelector('video').currentTime = 20; });
    await sleep(300);
    r = await prev(page);
    check('previous() later in the song still restarts it (the skip lands again)', r.r === 'restart' && r.calls === 1, r);
    await sleep(800);
    check('... and the restarted song skips its start again', (await page.evaluate(() => document.querySelector('video').currentTime)) >= 11);
    await context.close();

    // Parts in a row from the start (0-5, then 5-12): the start is where the last one landed.
    ({ context, page } = await setup('https://m.youtube.com/watch?v=abc123def45', [
        { s: 0, e: 5, c: 'music_offtopic', a: 'skip', id: 'a' }, { s: 5.2, e: 12, c: 'sponsor', a: 'skip', id: 'b' }]));
    // The second part from where the first landed (a seek into it if playback has not got there).
    await page.waitForFunction(() => window.__streamShield.internals.previousStart().at >= 4.9, null, { timeout: 5000 }).catch(() => {});
    await page.evaluate(() => { const v = document.querySelector('video'); if (v.currentTime < 11) v.currentTime = 5.3; });
    await page.waitForFunction(() => window.__streamShield.internals.previousStart().at >= 11.9, null, { timeout: 5000 }).catch(() => {});
    await sleep(1000);
    r = await prev(page);
    check('parts skipped in a row from the start count as one start', r.r === 'mediaSession' && r.calls === 1 && Math.abs(r.start.at - 11.5) < 0.6, r);
    await context.close();

    // A part skipped in the middle (3-8 s) is not the start: past 5 s Previous restarts.
    ({ context, page } = await openWatchPage({ sponsorModes: MODES }));
    await page.evaluate(() => {
        window.__streamShield.setSponsorSegments('abc123def45', [{ s: 3, e: 8, c: 'sponsor', a: 'skip', id: 'mid' }]);
        const v = document.querySelector('video');
        v.currentTime = 3.2;
        v.play().catch(() => {});
    });
    await page.waitForFunction(() => document.querySelector('video').currentTime >= 8, null, { timeout: 5000 }).catch(() => {});
    await sleep(300);
    r = await prev(page);
    check('a part skipped after the start: Previous past 5 s restarts', r.r === 'restart' && r.calls === 0 && r.start.id === '', r);
    await context.close();

    // YouTube Music's own Previous button: its handler restarts a song past 5 s by the player's
    // own time, which a seek changes only later, so a click right after a skipped start is the
    // app's previous instead (the page's Media Session previous, the time put back to 0).
    ({ context, page } = await setup('https://music.youtube.com/watch?v=abc123def45', [{ s: 0, e: 12, c: 'music_offtopic', a: 'skip', id: 'nm' }]));
    await page.evaluate(() => {
        window.__buttonAt = [];
        const b = document.createElement('yt-icon-button');
        b.className = 'previous-button style-scope ytmusic-player-controls';
        b.style.cssText = 'display:block;position:fixed;top:0;left:0;width:48px;height:48px;z-index:99999;background:#888';
        b.addEventListener('click', () => { window.__buttonAt.push(document.querySelector('video').currentTime); });
        document.body.appendChild(b);
    });
    await sleep(1000);
    await page.click('.previous-button');
    const early = await page.evaluate(() => ({ button: window.__buttonAt.slice(), calls: window.__prevCalls, at: window.__prevAt.slice(),
        taps: window.__streamShield.internals.previousStart().buttonTaps }));
    check("YouTube Music's own Previous within 5 s after a skipped start goes to the song before (the app's previous, not its restart)",
        early.button.length === 0 && early.calls === 1 && early.at[0] < 1 && early.taps === 1, early);
    await page.waitForFunction(() => document.querySelector('video').currentTime >= 11, null, { timeout: 3000 }).catch(() => {});
    await page.evaluate(() => { document.querySelector('video').currentTime = 22; });
    await sleep(300);
    await page.click('.previous-button');
    const late = await page.evaluate(() => ({ button: window.__buttonAt.slice(), calls: window.__prevCalls }));
    check("... and later in the song the click is YouTube Music's own (it restarts)", late.button.length === 1 && late.button[0] >= 21 && late.calls === 1, late);
    await context.close();

    // A finger's tap, on a button that acts at the touch's end (before the click): taken over
    // there, and the rest of the tap does not reach the button either.
    ({ context, page } = await setup('https://music.youtube.com/watch?v=abc123def45', [{ s: 0, e: 12, c: 'music_offtopic', a: 'skip', id: 'nm' }], { hasTouch: true }));
    await page.evaluate(() => {
        window.__buttonAt = [];
        const b = document.createElement('yt-icon-button');
        b.className = 'previous-button style-scope ytmusic-player-controls';
        b.style.cssText = 'display:block;position:fixed;top:0;left:0;width:48px;height:48px;z-index:99999;background:#888';
        const act = (e) => { window.__buttonAt.push(e.type + '@' + document.querySelector('video').currentTime); };
        b.addEventListener('touchend', act);
        b.addEventListener('pointerup', act);
        b.addEventListener('click', act);
        document.body.appendChild(b);
    });
    await sleep(1000);
    await page.touchscreen.tap(24, 24);
    await sleep(300);
    const touched = await page.evaluate(() => ({ button: window.__buttonAt.slice(), calls: window.__prevCalls, at: window.__prevAt.slice(),
        taps: window.__streamShield.internals.previousStart().buttonTaps }));
    check("a finger's tap on YouTube Music's Previous within 5 s after a skipped start: the app's previous once, nothing reaches the button",
        touched.button.length === 0 && touched.calls === 1 && touched.at[0] < 1 && touched.taps === 1, touched);
    await context.close();

    // Undone: the start is heard, Previous counts from the video's own start again.
    ({ context, page } = await setup('https://m.youtube.com/watch?v=abc123def45', [{ s: 0, e: 12, c: 'music_offtopic', a: 'skip', id: 'nm' }]));
    const undone = await page.evaluate(() => {
        window.__streamShield.sponsorUndo('nm');
        return window.__streamShield.internals.previousStart();
    });
    check('an undone start: Previous counts from 0:00 again', undone.id === '', undone);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Feed previews on m.youtube.com');
{
    // Outside a watch page (here YouTube's home page) YouTube plays feed items as muted
    // previews: they are left alone (not refused, which slowed app start) and never unmuted.
    async function mutedStart(page) {
        return page.evaluate(async () => {
            const v = document.querySelector('video');
            v.muted = true;
            const r = await v.play().then(() => 'played', (e) => 'refused:' + e.name);
            await new Promise((ok) => setTimeout(ok, 400));
            return { r, muted: v.muted, paused: v.paused };
        });
    }
    let { context, page } = await openWatchPage({}, 'https://m.youtube.com/');
    const home = await mutedStart(page);
    check('home page: a muted feed preview is not refused and stays muted', home.r === 'played' && home.muted, home);
    await context.close();

    // After a video, YouTube moves to its home page in-page (its mini-player keeps the video).
    ({ context, page } = await openWatchPage());
    await page.evaluate(() => history.pushState({}, '', '/'));
    const after = await mutedStart(page);
    check("home page after a video: plays (YouTube's mini-player), not unmuted",
        after.r === 'played' && after.muted && !after.paused, after);
    await context.close();

    // YouTube Music plays songs (with sound) from any page.
    ({ context, page } = await openWatchPage({}, 'https://music.youtube.com/'));
    const music = await mutedStart(page);
    check('YouTube Music home page: a song plays with sound', music.r === 'played' && !music.muted, music);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Opening a video inside the loaded page (openInPage)');
{
    const { context, page } = await openWatchPage();
    const open = (url) => page.evaluate((u) => window.__streamShield.openInPage(u), url);
    check('no YouTube app shell yet: the app loads the page', (await open('https://m.youtube.com/watch?v=other123456')) === 'no');
    // YouTube's router: a click on a /watch link (recorded here instead of navigating).
    await page.evaluate(() => {
        document.body.appendChild(document.createElement('ytm-app'));
        window.__routedClicks = [];
        document.addEventListener('click', (e) => {
            const a = e.target.closest && e.target.closest('a');
            if (a) { window.__routedClicks.push(a.getAttribute('href')); e.preventDefault(); }
        });
    });
    check('the video already shown: same', (await open('https://m.youtube.com/watch?v=abc123def45')) === 'same');
    const ok = await open('https://www.youtube.com/watch?v=other123456&t=30s');
    const routed = await page.evaluate(() => ({ clicks: window.__routedClicks.slice(), leftover: document.querySelectorAll('a[href="/watch?v=other123456&t=30s"]').length }));
    check('another video: a click on its /watch link, start time kept', ok === 'ok' &&
        routed.clicks.length === 1 && routed.clicks[0] === '/watch?v=other123456&t=30s', { ok, routed });
    check('the link is removed again', routed.leftover === 0, routed);
    check('YouTube Music links are loaded instead', (await open('https://music.youtube.com/watch?v=other123456')) === 'no');
    check('Shorts are loaded instead', (await open('https://m.youtube.com/shorts/other123456')) === 'no');
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Opening a song inside the loaded YouTube Music page');
{
    const { context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45&list=RDAMVMabc123def45');
    const open = (url) => page.evaluate((u) => window.__streamShield.openInPage(u), url);
    check('no YouTube Music app yet: the app loads the page', (await open('https://music.youtube.com/watch?v=other123456')) === 'no');
    // YouTube Music's navigation: the yt-navigate event its links send (recorded here; the address
    // changes as YouTube Music changes it).
    await page.evaluate(() => {
        const app = document.createElement('ytmusic-app');
        document.body.appendChild(app);
        window.__navigations = [];
        app.addEventListener('yt-navigate', (e) => {
            const we = e.detail.endpoint.watchEndpoint;
            window.__navigations.push(we);
            history.pushState({}, '', '/watch?v=' + we.videoId + (we.playlistId ? '&list=' + we.playlistId : ''));
        });
    });
    check('the song already playing: same', (await open('https://music.youtube.com/watch?v=abc123def45')) === 'same');
    check('the same song in its own list: same', (await open('https://music.youtube.com/watch?v=abc123def45&list=RDAMVMabc123def45')) === 'same');
    const radio = await open('https://music.youtube.com/watch?v=abc123def45&list=RDAMVMother');
    check('the same song as another radio: opened', radio === 'ok', radio);
    const ok = await open('https://music.youtube.com/watch?v=other123456&list=PLabc&t=42');
    const navs = await page.evaluate(() => window.__navigations.slice());
    const last = navs[navs.length - 1] || {};
    check('another song: YouTube Music navigates in the page, list and start time kept', ok === 'ok' &&
        last.videoId === 'other123456' && last.playlistId === 'PLabc' && last.startTimeSeconds === 42, { ok, navs });
    check('the page was not reloaded', await page.evaluate(() => location.href.includes('other123456') && !!window.__navigations));
    await open('https://music.youtube.com/watch?v=third123456&t=1m5s');
    await open('https://music.youtube.com/watch?v=fourth12345&start=90');
    await open('https://music.youtube.com/watch?v=fifth123456&t=soon');
    const times = (await page.evaluate(() => window.__navigations.slice(-3))).map((n) => n.startTimeSeconds);
    check("start times read as the app reads them (1m5s is 65 s, start=, nothing unreadable)", times[0] === 65 && times[1] === 90 && times[2] === undefined, times);
    // One of the app's playlists from its third song: a temporary list, &index= 1-based as in YouTube's links.
    await open('https://music.youtube.com/watch?v=sixth123456&list=TLGGzGbEh0dHiuMyNjEyMjAyNg&index=3');
    await open('https://music.youtube.com/watch?v=seventh1234&index=3');
    const listed = await page.evaluate(() => window.__navigations.slice(-2));
    check("a song of a temporary list opens at its place in the list (index 0-based in YouTube Music's endpoint)",
        listed[0].videoId === 'sixth123456' && listed[0].playlistId === 'TLGGzGbEh0dHiuMyNjEyMjAyNg' && listed[0].index === 2 &&
            listed[1].index === undefined, listed);
    // The song already playing, into one of the app's playlists: YouTube Music ignores a navigation
    // to the song playing that names an index, so none is sent (the song finds its place).
    await open('https://music.youtube.com/watch?v=seventh1234&list=TLGGzGbEh0dHiuMyNjEyMjAyNg&index=2');
    const again = await page.evaluate(() => window.__navigations.slice(-1)[0]);
    check('the song already playing goes into a temporary list without an index', again.videoId === 'seventh1234' &&
        again.playlistId === 'TLGGzGbEh0dHiuMyNjEyMjAyNg' && again.index === undefined, again);
    check('a YouTube video from the YouTube Music page is loaded instead', (await open('https://m.youtube.com/watch?v=other123456')) === 'no');
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Opening a YouTube Music page inside the loaded page (openMusicPage)');
{
    // The endpoints have the shapes of YouTube Music's own links and suggestions (live site,
    // 2026-12-26): searchEndpoint {query}; browseEndpoint {browseId} with the page type.
    const typed = (type) => ({ browseEndpointContextMusicConfig: { pageType: type } });
    const { context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45');
    const openPage = (url) => page.evaluate((u) => window.__streamShield.openMusicPage(u), url);
    const going = () => page.evaluate(() => window.__streamShield.musicPageGoing());
    const lastNav = () => page.evaluate(() => window.__navigations[window.__navigations.length - 1] || null);
    const navCount = () => page.evaluate(() => window.__navigations.length);
    // YouTube Music's search answers (the harness answers 404 to what it does not know).
    await page.route('**/youtubei/v1/search**', (route) => route.fulfill({ status: 200, contentType: 'application/json', body: '{}' }));
    check('no YouTube Music app yet (not ready): the app loads the page', (await openPage('https://music.youtube.com/search?q=rick')) === 'no');
    check('nothing asked yet: not going', (await going()) === 'no');
    await page.evaluate(() => {
        const app = document.createElement('ytmusic-app');
        document.body.appendChild(app);
        window.__navigations = [];
        // Recorded only: YouTube Music sends its request (a test calls window.__ytmRequest) and
        // changes the address once the answer is there.
        app.addEventListener('yt-navigate', (e) => window.__navigations.push(e.detail.endpoint));
        window.__ytmRequest = (path) => fetch(path, { method: 'POST', body: '{}' }).catch(() => null);
    });
    const before = await page.evaluate(() => location.href);
    let r = await openPage('https://music.youtube.com/search?q=rick%20ross');
    let nav = await lastNav();
    check('a search: YouTube Music navigates with a searchEndpoint, the words decoded', r === 'ok' &&
        JSON.stringify(nav) === JSON.stringify({ searchEndpoint: { query: 'rick ross' } }), { r, nav });
    check('the page was not reloaded and the address waits for YouTube Music', await page.evaluate((b) => location.href === b && !!window.__navigations, before));
    check('before YouTube Music sent its request: not going', (await going()) === 'no');
    await page.evaluate(() => window.__ytmRequest('/youtubei/v1/next?prettyPrint=false'));
    check('another request does not count', (await going()) === 'no');
    await page.evaluate(() => window.__ytmRequest('/youtubei/v1/search?prettyPrint=false'));
    check("YouTube Music's search request, answered: going", (await going()) === 'yes');

    r = await openPage('https://music.youtube.com/channel/UCayETQO60tEaJ0ihqZYstRQ');
    nav = await lastNav();
    check('an artist: a browseEndpoint with the artist page type', r === 'ok' && JSON.stringify(nav) ===
        JSON.stringify({ browseEndpoint: { browseId: 'UCayETQO60tEaJ0ihqZYstRQ', browseEndpointContextSupportedConfigs: typed('MUSIC_PAGE_TYPE_ARTIST') } }), nav);
    check('a new navigation is not going until its own request', (await going()) === 'no');
    await page.evaluate(() => window.__ytmRequest('/youtubei/v1/browse?prettyPrint=false'));
    check("YouTube Music's browse request: going", (await going()) === 'yes');
    await openPage('https://music.youtube.com/browse/MPREb_dcYZhAh5urI');
    nav = await lastNav();
    check('an album: the album page type', nav.browseEndpoint.browseId === 'MPREb_dcYZhAh5urI' &&
        JSON.stringify(nav.browseEndpoint.browseEndpointContextSupportedConfigs) === JSON.stringify(typed('MUSIC_PAGE_TYPE_ALBUM')), nav);
    await openPage('https://music.youtube.com/playlist?list=RDCLAK5uy_n20FRYQXNt1p1wS55Nj2r14IouO5weaYU');
    nav = await lastNav();
    check('a playlist: VL + the list, the playlist page type', nav.browseEndpoint.browseId === 'VLRDCLAK5uy_n20FRYQXNt1p1wS55Nj2r14IouO5weaYU' &&
        JSON.stringify(nav.browseEndpoint.browseEndpointContextSupportedConfigs) === JSON.stringify(typed('MUSIC_PAGE_TYPE_PLAYLIST')), nav);
    await openPage('https://music.youtube.com/browse/FEmusic_moods_and_genres');
    nav = await lastNav();
    check('another browse page: the browse id alone', JSON.stringify(nav) === JSON.stringify({ browseEndpoint: { browseId: 'FEmusic_moods_and_genres' } }), nav);
    // The address moving counts too (a page YouTube Music had ready, no request).
    await openPage('https://music.youtube.com/search?q=abba');
    check('not going before the address moves', (await going()) === 'no');
    await page.evaluate(() => history.pushState({}, '', '/search?q=abba'));
    check('the address moved: going', (await going()) === 'yes');
    // Shown already (YouTube Music writes the words as a+b, the app as a%20b).
    await page.evaluate(() => history.pushState({}, '', '/search?q=rick+ross'));
    let count = await navCount();
    check('the search shown already: same, no navigation', (await openPage('https://music.youtube.com/search?q=rick%20ross')) === 'same' && (await navCount()) === count);
    check('other words: navigates', (await openPage('https://music.youtube.com/search?q=rick')) === 'ok' && (await navCount()) === count + 1);
    count = await navCount();
    const refused = [];
    for (const u of ['https://music.youtube.com/watch?v=other123456', 'https://music.youtube.com/', 'https://music.youtube.com/search?q=%20',
        'https://music.youtube.com/channel/notachannel', 'https://m.youtube.com/channel/UCayETQO60tEaJ0ihqZYstRQ']) refused.push(await openPage(u));
    check('a song, the home, no words, a bad channel, another site: no (songs have their own open; the rest is loaded)',
        refused.every((x) => x === 'no') && (await navCount()) === count, refused);
    await context.close();
}
{
    // YouTube Music's request for the page fails or stalls: the address stays where it was for
    // good, so the page says so and the app looks again (or loads the address).
    const { context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45');
    let mode = 'hold';
    const held = [];
    await page.route('**/youtubei/v1/search**', (route) => {
        if (mode === 'hold') held.push(route);
        else if (mode === 'fail') route.fulfill({ status: 500, body: '' });
        else if (mode === 'network') route.abort('internetdisconnected');
        else route.fulfill({ status: 200, contentType: 'application/json', body: '{}' });
    });
    await page.evaluate(() => {
        document.body.appendChild(document.createElement('ytmusic-app'));
        // Sent and not waited for, as YouTube Music sends it; the page's own result is kept.
        window.__ytmSend = (path) => {
            window.__ytmResult = 'pending';
            fetch(path, { method: 'POST', body: '{}' }).then((r) => { window.__ytmResult = 'status ' + r.status; }, () => { window.__ytmResult = 'rejected'; });
        };
    });
    const openPage = (url) => page.evaluate((u) => window.__streamShield.openMusicPage(u), url);
    const going = () => page.evaluate(() => window.__streamShield.musicPageGoing());
    const send = async () => { await page.evaluate(() => window.__ytmSend('/youtubei/v1/search?prettyPrint=false')); await page.waitForTimeout(200); };

    await openPage('https://music.youtube.com/search?q=slow');
    await send();
    check("YouTube Music's request still on the way: waiting", held.length === 1 && (await going()) === 'waiting', held.length);
    mode = 'ok';
    held.splice(0).forEach((route) => route.fulfill({ status: 200, contentType: 'application/json', body: '{}' }));
    await page.waitForTimeout(200);
    check('answered: going (what YouTube Music shows now is its own)', (await going()) === 'yes');

    mode = 'fail';
    await openPage('https://music.youtube.com/search?q=broken');
    await send();
    check('an error answer and the address where it was: failed', (await going()) === 'failed');
    check("the page's own request still gets its answer", (await page.evaluate(() => window.__ytmResult)) === 'status 500');
    mode = 'network';
    await send();
    check("YouTube Music's retry finds no connection: network", (await going()) === 'network');
    check("the page's own request still fails for the page", (await page.evaluate(() => window.__ytmResult)) === 'rejected');
    mode = 'ok';
    await send();
    check('a later retry that is answered: going', (await going()) === 'yes');

    // In flight, the song moves on (autoplay): not the page arriving.
    mode = 'hold';
    await openPage('https://music.youtube.com/search?q=offline');
    await send();
    await page.evaluate(() => history.replaceState({}, '', '/watch?v=next1234567'));
    check('the song moving on (/watch to /watch, autoplay) is not the page arriving', (await going()) === 'waiting');
    // YouTube Music, its request failed, changes the address to the page and leaves the old page
    // under it (emulator, 2026-12-26): still a failure.
    held.splice(0).forEach((route) => route.abort('internetdisconnected'));
    await page.waitForTimeout(200);
    await page.evaluate(() => history.pushState({}, '', '/search?q=offline'));
    check("failed, then YouTube Music shows the page's address: still network", (await going()) === 'network');
    check("asked again: the address shown is no reason for 'same'", (await page.evaluate(() =>
        window.__streamShield.openMusicPage('https://music.youtube.com/search?q=offline', true))) === 'ok');
    check('without again it is the same page', (await openPage('https://music.youtube.com/search?q=offline')) === 'same');
    mode = 'network';
    await openPage('https://music.youtube.com/search?q=elsewhere');
    await send();
    check('a failure where it started: network', (await going()) === 'network');
    await page.evaluate(() => history.pushState({}, '', '/library'));
    check('the user went to another page since: going (nothing for the app to do)', (await going()) === 'yes');
    await context.close();
}
{
    // m.youtube.com in the player page (a YouTube video playing): never navigated, the app loads.
    const { context, page } = await openWatchPage();
    await page.evaluate(() => {
        document.body.appendChild(document.createElement('ytm-app'));
        window.__clicks = 0;
        document.addEventListener('click', () => window.__clicks++, true);
        document.addEventListener('yt-navigate', () => window.__clicks++, true);
    });
    const before = await page.evaluate(() => location.href);
    const r = await page.evaluate(() => window.__streamShield.openMusicPage('https://music.youtube.com/search?q=rick'));
    const after = await page.evaluate(() => ({ url: location.href, clicks: window.__clicks, going: window.__streamShield.musicPageGoing() }));
    check('m.youtube.com: openMusicPage answers no and leaves the page alone', r === 'no' && after.url === before && after.clicks === 0 && after.going === 'no', { r, after });
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('An in-page open whose page does not arrive is reported (section 16)');
{
    const OTHER = 'other123456';
    const openedPlayer = (id) => ({ responseContext: {}, playabilityStatus: { status: 'OK' }, streamingData: { formats: [] },
        videoDetails: { videoId: id, title: 'Opened ' + id, author: 'C', channelId: 'UCtestchannel000000000BB', lengthSeconds: '30' } });
    const failures = (page) => page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'openFailed').map((e) => e[1]));
    const arrivals = (page) => page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'openArrived').map((e) => e[1]));
    const watch = (page) => page.evaluate(() => window.__streamShield.internals.openWatch());
    // m.youtube.com's in-page navigation as seen on the live site (2026-12-24, desktop Chromium
    // with a phone's agent): a click on a /watch link changes the address at once, then one XHR
    // fetches the video's page (/watch?v=…&pbj=1). When that fails YouTube empties the page (the
    // player 0x0, no text) and leaves it so.
    async function mobilePage(mode) {
        const { context, page } = await openWatchPage();
        const state = { mode };
        await page.route((url) => url.searchParams.get('pbj') === '1', async (route) => {
            const id = new URL(route.request().url()).searchParams.get('v');
            if (state.mode === 'fail') return route.abort('internetdisconnected');
            if (state.mode === '503') return route.fulfill({ status: 503, body: '' });
            if (state.mode === 'refused') {
                // A video YouTube refuses: no video details, the page shows YouTube's message.
                return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify([{ playerResponse: {
                    responseContext: {}, playabilityStatus: { status: 'UNPLAYABLE', reason: 'Video unavailable' } } }]) });
            }
            if (state.mode === 'slow') {
                await sleep(1500);
                if (state.mode === 'fail') return route.abort('internetdisconnected');
            }
            // A weak network: the answer takes long (alive or not is up to the page's events).
            if (state.mode === 'long') await sleep(2500);
            // (The test may have closed the page meanwhile.)
            return route.fulfill({ status: 200, contentType: 'application/json',
                body: JSON.stringify([{ playerResponse: openedPlayer(id) }, { response: { responseContext: {}, contents: {} } }]) }).catch(() => {});
        });
        await page.evaluate(() => {
            document.body.appendChild(document.createElement('ytm-app'));
            window.__blank = () => {
                document.getElementById('movie_player').style.display = 'none';
                Array.from(document.body.children).forEach((el) => {
                    if (el.id !== 'movie_player' && el.tagName !== 'SCRIPT' && el.tagName !== 'YTM-APP') el.remove();
                });
            };
            document.addEventListener('click', (e) => {
                const a = e.target.closest && e.target.closest('a');
                const href = a && a.getAttribute('href');
                if (!href || !href.startsWith('/watch')) return;
                e.preventDefault();
                history.pushState({}, '', href);
                const xhr = new XMLHttpRequest();
                xhr.open('GET', href + '&pbj=1');
                xhr.onload = () => {
                    if (xhr.status !== 200) { window.__blank(); return; }
                    JSON.parse(xhr.responseText);
                    if (window.__blankAnyway) window.__blank();
                };
                xhr.onerror = () => window.__blank();
                xhr.send();
                // YouTube's own timeout cancelling the request on a dead network.
                if (window.__abortAfter) setTimeout(() => xhr.abort(), window.__abortAfter);
                // Data trickling in on a weak network (stands for the browser's progress events).
                if (window.__trickle) {
                    const t = setInterval(() => {
                        if (xhr.readyState === 4) { clearInterval(t); return; }
                        xhr.dispatchEvent(new ProgressEvent('progress'));
                    }, 150);
                }
            });
            window.__streamShield.internals.setOpenTimes(300, 600, 2500, 6000);
        });
        return { context, page, state };
    }
    const open = (page, url) => page.evaluate((u) => window.__streamShield.openInPage(u), url);

    let { context, page, state } = await mobilePage('fail');
    let r = await open(page, 'https://m.youtube.com/watch?v=' + OTHER);
    await sleep(400);
    let f = await failures(page);
    check('m.youtube: the page request fails on the network: reported at once', r === 'ok' && f.length === 1 &&
        f[0].videoId === OTHER && f[0].why === 'network' && f[0].ms < 300, { r, f });
    check('m.youtube: the same video again while its page is empty: the app loads it', (await open(page, 'https://m.youtube.com/watch?v=' + OTHER)) === 'no');
    check('m.youtube: its page never comes: no arrival reported', (await arrivals(page)).length === 0);
    await context.close();

    ({ context, page, state } = await mobilePage('ok'));
    await page.evaluate(() => document.querySelector('video').pause());
    r = await open(page, 'https://m.youtube.com/watch?v=' + OTHER);
    await sleep(1500);
    let w = await watch(page);
    check('m.youtube: the page arrives: nothing reported, the watch ends (the video need not play yet)', r === 'ok' &&
        (await failures(page)).length === 0 && !w.watching && w.stats.arrived === 1, { r, w });
    check('m.youtube: the same video again: same', (await open(page, 'https://m.youtube.com/watch?v=' + OTHER)) === 'same');
    // Requests while no open is watched are not looked at.
    state.mode = 'fail';
    await page.evaluate(() => new Promise((res) => {
        const x = new XMLHttpRequest();
        x.open('GET', '/watch?v=third123456&pbj=1');
        x.onloadend = res;
        x.send();
    }));
    check('m.youtube: requests while no open is watched: nothing reported', (await failures(page)).length === 0);
    await context.close();

    ({ context, page, state } = await mobilePage('503'));
    await open(page, 'https://m.youtube.com/watch?v=' + OTHER);
    await sleep(500);
    const early = (await failures(page)).length;
    await sleep(1200);
    f = await failures(page);
    check('m.youtube: an answer without the page (HTTP 503): reported once the checks find no page', early === 0 &&
        f.length === 1 && f[0].why === 'no data', { early, f });
    await context.close();

    ({ context, page, state } = await mobilePage('refused'));
    await open(page, 'https://m.youtube.com/watch?v=' + OTHER);
    await sleep(1500);
    w = await watch(page);
    check('m.youtube: a video YouTube refuses (answered, its message shown): not reported', (await failures(page)).length === 0 &&
        !w.watching && w.stats.arrived === 1, w);
    await context.close();

    ({ context, page, state } = await mobilePage('ok'));
    await page.evaluate(() => { window.__blankAnyway = true; });
    await open(page, 'https://m.youtube.com/watch?v=' + OTHER);
    await sleep(1500);
    f = await failures(page);
    check('m.youtube: the data came but nothing was drawn: reported as blank', f.length === 1 && f[0].why === 'blank', f);
    await context.close();

    ({ context, page, state } = await mobilePage('slow'));
    await open(page, 'https://m.youtube.com/watch?v=' + OTHER);
    await sleep(800);
    w = await watch(page);
    check('m.youtube: a slow answer is waited for', (await failures(page)).length === 0 && w.watching && w.watching.inFlight === 1, w);
    // Tapped again while it loads: the open goes on (watched), nothing is clicked again.
    const clicks = await page.evaluate(() => window.__streamShield.internals.openWatch().stats.watched);
    r = await open(page, 'https://m.youtube.com/watch?v=' + OTHER);
    w = await watch(page);
    check('m.youtube: the same video again while its page still loads: watching (the open goes on)', r === 'watching' &&
        w.watching && w.watching.inFlight === 1 && w.stats.watched === clicks, { r, w });
    // ... and its failure is still reported.
    state.mode = 'fail';
    await sleep(1200);
    f = await failures(page);
    check('m.youtube: that open failing is still reported', f.length === 1 && f[0].why === 'network', f);
    await context.close();

    ({ context, page, state } = await mobilePage('slow'));
    await open(page, 'https://m.youtube.com/watch?v=' + OTHER);
    await sleep(800);
    // The viewer taps another video in the page meanwhile, and the slow answer then fails.
    state.mode = 'fail';
    await page.evaluate(() => history.pushState({}, '', '/watch?v=third123456'));
    await sleep(1500);
    w = await watch(page);
    check('m.youtube: the page moved on to another video: the open is no longer watched', (await failures(page)).length === 0 && !w.watching, w);
    await context.close();

    // A weak network: the answer takes longer than the stall time but data keeps coming.
    ({ context, page, state } = await mobilePage('long'));
    await page.evaluate(() => { window.__trickle = true; window.__streamShield.internals.setOpenTimes(300, 300, 600, 1000); });
    await open(page, 'https://m.youtube.com/watch?v=' + OTHER);
    await sleep(3500);
    w = await watch(page);
    check('m.youtube: a slow answer that keeps sending data is waited for, however long: not reloaded',
        (await failures(page)).length === 0 && !w.watching && w.stats.arrived === 1, w);
    await context.close();

    // A request that shows no sign of life (no headers, no data) for the stall time.
    ({ context, page, state } = await mobilePage('long'));
    await page.evaluate(() => window.__streamShield.internals.setOpenTimes(300, 300, 600, 1000));
    await open(page, 'https://m.youtube.com/watch?v=' + OTHER);
    await sleep(1800);
    f = await failures(page);
    check('m.youtube: a request without any sign of life for the stall time: reported as stalled', f.length === 1 &&
        f[0].why === 'stalled' && f[0].ms >= 1000 && f[0].ms < 2000, f);
    // It finishes after all (at 2.5 s) and the page shows the video: the app is told, so an open
    // it keeps waiting for the network is not loaded over the playing video.
    check('m.youtube: before its page came: no arrival reported', (await arrivals(page)).length === 0);
    await sleep(1600);
    let late = await arrivals(page);
    w = await watch(page);
    check('m.youtube: the stalled request finishes after all and the page shows it: reported as arrived', late.length === 1 &&
        late[0].videoId === OTHER && w.failedOpenId === '' && w.stats.last === 'arrived late', { late, w });
    await context.close();

    // YouTube's own timeout cancels the page request on a dead network: no answer came, so the
    // app may wait for the network (as after a network error) rather than load at once.
    ({ context, page, state } = await mobilePage('long'));
    await page.evaluate(() => { window.__abortAfter = 200; });
    await open(page, 'https://m.youtube.com/watch?v=' + OTHER);
    await sleep(1500);
    f = await failures(page);
    check('m.youtube: the page request cancelled without an answer: reported as no answer (not no data)', f.length === 1 &&
        f[0].why === 'no answer', f);
    await context.close();

    // An XHR opened and never sent is not a request in flight: the page's answer (HTTP 503) is
    // judged as usual, not waited for until the stall time.
    ({ context, page, state } = await mobilePage('503'));
    await page.evaluate(() => {
        window.__streamShield.internals.setOpenTimes(300, 300, 600, 1000);
        window.__unsent = new XMLHttpRequest();
        document.addEventListener('click', () => { window.__unsent.open('GET', '/watch?v=other123456&pbj=1'); }, true);
    });
    await open(page, 'https://m.youtube.com/watch?v=' + OTHER);
    await sleep(900);
    f = await failures(page);
    check('m.youtube: an XHR opened but never sent is not counted', f.length === 1 && f[0].why === 'no data' && f[0].ms < 1000, f);
    await context.close();

    // YouTube Music: yt-navigate changes the address, then /youtubei/v1/player and /next are
    // fetched (POST, the video id in the body). A failed player request is tried again ~5 s and
    // ~10 s later (measured 2026-12-24; here [retryMs] apart), then YouTube Music gives up:
    // "Oops, something went wrong" and the song never starts.
    async function musicPage(mode, opts = {}) {
        const { context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45');
        const state = { mode, failIds: [], failFirst: opts.failFirst || 0, playerDelay: opts.playerDelay || 0 };
        await page.route((url) => url.pathname.startsWith('/youtubei/v1/player') || url.pathname === '/youtubei/v1/next', async (route) => {
            const body = JSON.parse(route.request().postData() || '{}');
            const path = new URL(route.request().url()).pathname;
            // /player/heartbeat and /player/ad_break: not the player request (they fail here).
            if (path !== '/youtubei/v1/player' && path !== '/youtubei/v1/next') return route.abort('internetdisconnected');
            const isPlayer = path === '/youtubei/v1/player';
            if (isPlayer && state.failFirst > 0 && body.videoId === OTHER) { state.failFirst--; return route.abort('internetdisconnected'); }
            if (isPlayer && (state.mode === 'fail' || state.failIds.includes(body.videoId))) return route.abort('internetdisconnected');
            if (isPlayer && state.playerDelay) await sleep(state.playerDelay);
            return route.fulfill({ status: 200, contentType: 'application/json',
                body: JSON.stringify(isPlayer ? openedPlayer(body.videoId) : { responseContext: {} }) });
        });
        await page.evaluate(({ retries, retryMs, prepared }) => {
            const app = document.createElement('ytmusic-app');
            document.body.appendChild(app);
            const player = document.getElementById('movie_player');
            player.getVideoData = () => ({ video_id: window.__playerId || '' });
            const post = (path, id) => fetch(path, { method: 'POST', body: JSON.stringify({ videoId: id }) }).then((res) => res.json());
            const loadSong = (id, left) => post('/youtubei/v1/player?prettyPrint=false', id).catch(() => {
                if (left > 0) setTimeout(() => loadSong(id, left - 1), retryMs);
            });
            app.addEventListener('yt-navigate', (e) => {
                const id = e.detail.endpoint.watchEndpoint.videoId;
                history.pushState({}, '', '/watch?v=' + id);
                // The player takes the new id at once, before its data (as YouTube Music's does).
                window.__playerId = id;
                // A song it had ready (the next in its queue): no player request.
                if (!prepared) loadSong(id, retries);
                post('/youtubei/v1/next?prettyPrint=false', id).catch(() => null);
            });
            window.__post = (path, id) => post(path, id).catch(() => null);
            window.__streamShield.internals.setOpenTimes(300, 600, 2500, 6000, 800);
        }, { retries: opts.retries || 0, retryMs: opts.retryMs || 300, prepared: !!opts.prepared });
        return { context, page, state };
    }
    ({ context, page, state } = await musicPage('fail'));
    r = await open(page, 'https://music.youtube.com/watch?v=' + OTHER);
    await sleep(400);
    const before = (await failures(page)).length;
    await sleep(700);
    f = await failures(page);
    check('YouTube Music: the player request fails and no retry comes: reported once the retry time passed', r === 'ok' &&
        before === 0 && f.length === 1 && f[0].videoId === OTHER && f[0].why === 'network' && f[0].ms >= 800, { r, before, f });
    check('YouTube Music: the same song again after it failed: the app loads it', (await open(page, 'https://music.youtube.com/watch?v=' + OTHER)) === 'no');
    await context.close();

    ({ context, page, state } = await musicPage('fail', { retries: 2, retryMs: 300 }));
    await open(page, 'https://music.youtube.com/watch?v=' + OTHER);
    await sleep(600);
    f = await failures(page);
    check("YouTube Music: its retry fails too: reported at the retry's failure", f.length === 1 && f[0].why === 'network' &&
        f[0].ms >= 300 && f[0].ms < 600, f);
    await context.close();

    // Its last retry brings the song after all (the network back before Android saw it): the app
    // is told, so an open it keeps waiting for the network is not loaded over the song.
    ({ context, page, state } = await musicPage('ok', { retries: 2, retryMs: 300, failFirst: 2 }));
    await open(page, 'https://music.youtube.com/watch?v=' + OTHER);
    await sleep(1200);
    f = await failures(page);
    let a = await arrivals(page);
    w = await watch(page);
    check("YouTube Music: reported at the first retry's failure, then the last retry brings the song: reported as arrived",
        f.length === 1 && f[0].why === 'network' && a.length === 1 && a[0].videoId === OTHER && w.failedOpenId === '', { f, a, w });
    check('YouTube Music: that song opened again: same (not loaded)', (await open(page, 'https://music.youtube.com/watch?v=' + OTHER)) === 'same');
    await context.close();

    // The open's player request fails, and the viewer taps another song in YouTube Music's own
    // page, which plays (the network back): the failed open must not be loaded over it.
    ({ context, page, state } = await musicPage('ok'));
    state.failIds.push(OTHER);
    await open(page, 'https://music.youtube.com/watch?v=' + OTHER);
    await sleep(150);
    await page.evaluate(() => document.querySelector('ytmusic-app').dispatchEvent(new CustomEvent('yt-navigate', {
        detail: { endpoint: { watchEndpoint: { videoId: 'third123456' } } } })));
    await sleep(1200);
    f = await failures(page);
    w = await watch(page);
    check('YouTube Music: the open failed after the page moved on to another song: not reported (no reload over that song)',
        f.length === 0 && !w.watching && w.stats.last === 'moved on' && w.stats.failed === 0, { f, w });
    await context.close();

    // ... but an artist or album page shows no song in its address while the queue plays: still reported.
    ({ context, page, state } = await musicPage('ok'));
    state.failIds.push(OTHER);
    await open(page, 'https://music.youtube.com/watch?v=' + OTHER);
    await sleep(150);
    await page.evaluate(() => history.pushState({}, '', '/channel/UCartist0000000000000000'));
    await sleep(1200);
    f = await failures(page);
    check('YouTube Music: the open failed while an artist page is shown: reported', f.length === 1 && f[0].videoId === OTHER &&
        f[0].why === 'network', f);
    await context.close();

    ({ context, page, state } = await musicPage('ok', { retries: 2, retryMs: 300, failFirst: 1 }));
    r = await open(page, 'https://music.youtube.com/watch?v=' + OTHER);
    await sleep(1500);
    w = await watch(page);
    check("YouTube Music: the first player request fails, its retry brings the song: nothing reported (no reload)", r === 'ok' &&
        (await failures(page)).length === 0 && !w.watching && w.stats.arrived === 1, { r, w });
    await context.close();

    ({ context, page, state } = await musicPage('ok', { playerDelay: 400 }));
    r = await open(page, 'https://music.youtube.com/watch?v=' + OTHER);
    // Another song's player request failing meanwhile (e.g. the next song prepared) is not the open's,
    // nor are the opened song's own /player/heartbeat and /player/ad_break requests.
    state.failIds.push('nextSong123');
    await page.evaluate((id) => {
        window.__post('/youtubei/v1/player', 'nextSong123');
        window.__post('/youtubei/v1/player/heartbeat?alt=json', id);
        window.__post('/youtubei/v1/player/ad_break?prettyPrint=false', id);
    }, OTHER);
    await sleep(150);
    const during = await watch(page);
    check('YouTube Music: /player/heartbeat and /player/ad_break are not the player request', during.watching &&
        during.watching.fatalSeen === 1 && !during.watching.netFailed, during);
    // Tapped again while it loads: watching.
    check('YouTube Music: the same song again while it still loads: watching', (await open(page, 'https://music.youtube.com/watch?v=' + OTHER)) === 'watching');
    await sleep(1500);
    w = await watch(page);
    check("YouTube Music: the song's data arrives: nothing reported, other requests' failures ignored", r === 'ok' &&
        (await failures(page)).length === 0 && !w.watching && w.stats.arrived === 1, { r, w });
    check('YouTube Music: the same song again: same', (await open(page, 'https://music.youtube.com/watch?v=' + OTHER)) === 'same');
    await context.close();

    ({ context, page, state } = await musicPage('ok', { prepared: true }));
    await page.evaluate(() => document.querySelector('video').pause());
    r = await open(page, 'https://music.youtube.com/watch?v=' + OTHER);
    await sleep(1500);
    w = await watch(page);
    check('YouTube Music: a song it had ready (no player request), not started yet: arrived, not reported', r === 'ok' &&
        (await failures(page)).length === 0 && !w.watching && w.stats.arrived === 1, { r, w });
    await context.close();

    // Cost: the page's own fetch and XHR still behave as without the script, and look native.
    ({ context, page } = await openWatchPage());
    const plain = await page.evaluate(async () => {
        const res = await fetch('/youtubei/v1/browse', { method: 'POST', body: '{}' });
        const viaFetch = (await res.json()).responseContext !== undefined;
        const viaXhr = await new Promise((resolve) => {
            const x = new XMLHttpRequest();
            x.open('GET', '/youtubei/v1/browse');
            x.onload = () => resolve(x.status);
            x.send();
        });
        let aborted = '';
        try {
            const c = new AbortController();
            const p = fetch('/youtubei/v1/browse', { signal: c.signal });
            c.abort();
            await p;
        } catch (e) { aborted = e.name; }
        const open = XMLHttpRequest.prototype.open;
        return { viaFetch, viaXhr, aborted, native: /native code/.test(String(window.fetch)) && /native code/.test(String(open)),
            names: [window.fetch.name, window.fetch.length, open.name, open.length] };
    });
    check("the page's own fetch and XHR work as before (and still look native: text, name, length)", plain.viaFetch && plain.viaXhr === 200 &&
        plain.aborted === 'AbortError' && plain.native && JSON.stringify(plain.names) === JSON.stringify(['fetch', 1, 'open', 2]), plain);
    await context.close();
    // The browse page never opens videos inside itself: its fetch and XHR are not wrapped.
    ({ context, page } = await openWatchPage({ role: 'browse' }));
    const browse = await page.evaluate(() => /native code/.test(Function.prototype.toString.call(window.fetch)) &&
        /native code/.test(Function.prototype.toString.call(XMLHttpRequest.prototype.open)));
    check('the browse page: fetch and XHR are left as they are', browse);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('A song the app opened is started once it can play');
{
    // YouTube Music left the song unstarted (state -1) after a slow load.
    const setup = async (page, state) => page.evaluate(async (state) => {
        const v = document.querySelector('video');
        v.pause();
        if (v.readyState < 2) await new Promise((r) => v.addEventListener('loadeddata', r, { once: true }));
        const p = document.getElementById('movie_player');
        p.getPlayerState = () => state;
        p.playVideo = () => { v.play(); };
    }, state);
    const playing = (page) => page.evaluate(() => !document.querySelector('video').paused);
    let { context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45');
    await setup(page, -1);
    await page.evaluate(() => window.__streamShield.startWhenReady('abc123def45'));
    await sleep(600);
    check('unstarted after loading: started', await playing(page));
    await context.close();

    ({ context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45'));
    await setup(page, 2);
    await page.evaluate(() => window.__streamShield.startWhenReady('abc123def45'));
    await sleep(600);
    check('paused on the page (state 2): left paused', !(await playing(page)));
    await context.close();

    ({ context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45'));
    await setup(page, -1);
    await page.evaluate(() => { window.__streamShield.pause(); window.__streamShield.startWhenReady('abc123def45'); });
    await sleep(600);
    check("paused through the app: left paused", !(await playing(page)));
    await context.close();

    ({ context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45'));
    await setup(page, -1);
    await page.evaluate(() => window.__streamShield.startWhenReady('other123456'));
    await sleep(600);
    check('another song than the one opened: left alone', !(await playing(page)));
    await context.close();
}

// YouTube's action row under the video (like, dislike, share, more), as on m.youtube.com: round
// icon buttons of `size` px (YouTube's real size was not measured; its own AI disc is 40 dp).
async function addActionRow(page, size = 40) {
    await page.evaluate((size) => {
        const style = document.createElement('style');
        style.textContent = '.ytCompactifyVideoActionBarViewModelActionButtons { display: flex; color: rgb(15, 15, 15); }\n' +
            '.ytCompactifyVideoActionBarViewModelActionButtons button { width: ' + size + 'px; height: ' + size + 'px; padding: 0; ' +
            'border: 0; border-radius: 50%; background: none; color: inherit; display: inline-flex; align-items: center; ' +
            'justify-content: center; vertical-align: top; }\n' +
            '.ytCompactifyVideoActionBarViewModelActionButtons svg { width: 24px; height: 24px; display: block; }';
        document.head.appendChild(style);
        const row = document.createElement('div');
        row.className = 'ytCompactifyVideoActionBarViewModelActionButtons';
        row.innerHTML = '<like-button-view-model><button aria-label="like this video"></button></like-button-view-model>' +
            '<dislike-button-view-model><button aria-label="Dislike this video"></button></dislike-button-view-model>' +
            '<button-view-model id="shareModel"><button aria-label="Share"><div><svg viewBox="0 0 24 24"><path d="M1 1"></path></svg></div></button></button-view-model>' +
            '<yt-overflow-menu-button-view-model><button aria-label="More actions"></button></yt-overflow-menu-button-view-model>';
        document.body.appendChild(row);
        window.__rowClicks = 0;
        row.addEventListener('click', () => { window.__rowClicks++; });
    }, size);
}

// How the ✦ looks: its entrance classes, the star's fill and gradient stops, the disc behind it,
// and its box next to the Share button's.
const askLook = (page) => page.evaluate(() => {
    const b = document.getElementById('ss-ask-button');
    if (!b) return null;
    const svg = b.querySelector('svg');
    const path = b.querySelector('path');
    const share = b.parentNode.querySelector('button[aria-label="Share"]');
    const disc = getComputedStyle(b, '::before');
    const star = getComputedStyle(svg);
    const box = b.getBoundingClientRect();
    const shareBox = share.getBoundingClientRect();
    const stops = Array.from(b.querySelectorAll('#ss-ask-flare stop'));
    return {
        classes: Array.from(b.classList).filter((c) => /^ss-ask-/.test(c)),
        fill: getComputedStyle(path).fill,
        fillAttr: path.getAttribute('fill'),
        stops: stops.map((s) => getComputedStyle(s).stopColor),
        stopAttrs: stops.map((s) => s.getAttribute('stop-color')),
        offsets: stops.map((s) => s.getAttribute('offset')),
        disc: { width: disc.width, height: disc.height, radius: disc.borderRadius, opacity: disc.opacity, z: disc.zIndex,
            animation: disc.animationName, content: disc.content },
        star: { opacity: star.opacity, animation: star.animationName, transform: star.transform },
        box: [box.width, box.height],
        shareBox: [shareBox.width, shareBox.height],
        intro: window.__streamShield.internals.askIntro()
    };
});
// Monochrome (26 Dec 2026, as the app): every stop the plain text colour, #0f0f0f on the cream and
// #f1f1f1 on black. It was the logo's gradient, then the coral.
const LIGHT_FLARE = Array(5).fill('rgb(15, 15, 15)');
const DARK_FLARE = Array(5).fill('rgb(241, 241, 241)');
const sameList = (a, b) => JSON.stringify(a) === JSON.stringify(b);
// Waits for the ✦'s entrance and returns what it looked like as it started.
const awaitIntro = (page, timeout = 5000) => page.waitForFunction(() => {
    const b = document.getElementById('ss-ask-button');
    if (!b || !b.classList.contains('ss-ask-intro')) return false;
    return { afterFrame: Date.now() - window.__streamShield.internals.askIntro().frameAt,
        star: getComputedStyle(b.querySelector('svg')).animationName,
        disc: getComputedStyle(b, '::before').animationName };
}, null, { timeout, polling: 20 }).then((h) => h.jsonValue()).catch(() => null);
// The page's video starts again (a new video in the same page: 'playing', then its first frame).
const replay = (page) => page.evaluate(async () => {
    const v = document.querySelector('video');
    v.pause();
    v.currentTime = 0;
    await v.play();
});

// ---------------------------------------------------------------------------------------------
console.log('Ask about this video: the ✦ button');
{
    const { context, page } = await openWatchPage();
    // As on YouTube's pages: Trusted Types (no innerHTML from strings).
    await page.evaluate(() => {
        const desc = Object.getOwnPropertyDescriptor(Element.prototype, 'innerHTML');
        Object.defineProperty(Element.prototype, 'innerHTML', {
            configurable: true, get: desc.get,
            set(v) { if (window.__trustedTypes && typeof v === 'string') throw new TypeError("This document requires 'TrustedHTML' assignment."); desc.set.call(this, v); }
        });
    });
    await addActionRow(page);
    await page.evaluate(() => { window.__trustedTypes = true; });
    const askButton = () => page.evaluate(() => {
        const b = document.getElementById('ss-ask-button');
        if (!b) return null;
        const row = document.querySelector('.ytCompactifyVideoActionBarViewModelActionButtons');
        const order = Array.from(row.querySelectorAll('button')).map((x) => x.getAttribute('aria-label'));
        return { order, items: row.children.length, icon: b.querySelector('path') && b.querySelector('path').getAttribute('d') };
    });
    await page.evaluate(() => window.__streamShield.setConfig({}));
    check('Ask off (the default): no button', (await askButton()) === null);
    check('Ask off: no ✦ stylesheet', await page.evaluate(() => !document.getElementById('streamshield-ask')));
    await page.evaluate(() => window.__streamShield.setConfig({ ask: true }));
    const shown = await askButton();
    check('Ask on: an "Ask" button right after Share, with the app\'s sparkle; the row keeps YouTube\'s 4 items', shown &&
        JSON.stringify(shown.order) === JSON.stringify(['like this video', 'Dislike this video', 'Share', 'Ask', 'More actions']) &&
        shown.items === 4 && /^M12 2Q13 11/.test(shown.icon), shown);
    const look = await askLook(page);
    check('the ✦ waits hidden for its entrance (no first frame yet)', sameList(look.classes, ['ss-ask-pending']) &&
        look.star.opacity === '0' && look.disc.opacity === '0' && look.intro.how === '', look);
    check('the star is filled with the accent (#ss-ask-flare), the text colour as its fallback',
        /^url\("?#ss-ask-flare"?\) rgb\(15, 15, 15\)$/.test(look.fill) && look.fillAttr === 'url(#ss-ask-flare) currentColor', look.fill);
    check('the star is near-black on the cream (the default; no accent colour)', sameList(look.stops, LIGHT_FLARE) &&
        sameList(look.offsets, ['0', '0.25', '0.5', '0.75', '1']), look.stops);
    check('a disc behind the star: 40 px round on a 40 px button, under the icon', look.disc.width === '40px' &&
        look.disc.height === '40px' && look.disc.radius === '50%' && look.disc.z === '-1' && look.disc.content === '""', look.disc);
    check('the ✦ keeps the Share button\'s exact box', Math.abs(look.box[0] - look.shareBox[0]) < 0.5 &&
        Math.abs(look.box[1] - look.shareBox[1]) < 0.5 && look.box[0] > 0, { box: look.box, share: look.shareBox });
    const layout = await page.evaluate(() => {
        const row = document.querySelector('.ytCompactifyVideoActionBarViewModelActionButtons');
        const measure = () => Array.from(row.querySelectorAll('button')).map((x) => {
            const r = x.getBoundingClientRect();
            return [r.left, r.top, r.width, r.height].map((n) => Math.round(n * 10) / 10).join(',');
        }).join(' ') + ' row ' + row.getBoundingClientRect().width;
        const sheet = document.getElementById('streamshield-ask').sheet;
        const styled = measure();
        sheet.disabled = true;
        const plain = measure();
        const stops = Array.from(document.querySelectorAll('#ss-ask-flare stop')).map((s) => getComputedStyle(s).stopColor);
        const fill = getComputedStyle(document.querySelector('#ss-ask-button path')).fill;
        sheet.disabled = false;
        return { styled, plain, stops, fill };
    });
    check('the look moves nothing in the row (same boxes without its stylesheet)', layout.styled === layout.plain, layout);
    check('without its stylesheet the star is the text colour (it never disappears)',
        layout.stops.every((c) => c === 'rgb(15, 15, 15)') && /rgb\(15, 15, 15\)$/.test(layout.fill), layout);
    const themes = await page.evaluate(() => {
        const stops = () => Array.from(document.querySelectorAll('#ss-ask-flare stop')).map((s) => getComputedStyle(s).stopColor);
        const root = document.documentElement;
        root.classList.add('ss-black');
        const black = stops();
        root.classList.remove('ss-black');
        return { black };
    });
    check('on a black page (html.ss-black) the star is near-white', sameList(themes.black, DARK_FLARE), themes);
    await page.emulateMedia({ colorScheme: 'dark' });
    const unmarked = await page.evaluate(() => {
        const stops = () => Array.from(document.querySelectorAll('#ss-ask-flare stop')).map((s) => getComputedStyle(s).stopColor);
        const dark = stops();
        document.documentElement.classList.add('ss-cream');
        const cream = stops();
        document.documentElement.classList.remove('ss-cream');
        return { dark, cream };
    });
    await page.emulateMedia({ colorScheme: 'light' });
    check('a dark page not marked yet follows prefers-color-scheme; a cream page keeps near-black',
        sameList(unmarked.dark, DARK_FLARE) && sameList(unmarked.cream, LIGHT_FLARE), unmarked);
    await page.evaluate(() => { window.__bridgeLog.length = 0; document.getElementById('ss-ask-button').click(); });
    const log = await page.evaluate(() => ({ asks: window.__bridgeLog.filter((e) => e[0] === 'ask'), rowClicks: window.__rowClicks }));
    check('a tap opens Ask for this video, and YouTube does not see it', log.asks.length === 1 && log.asks[0][1] === 'abc123def45' && log.rowClicks === 0, log);
    // YouTube's compactify hid the row while laying it out with the ✦ in it; a new insertion
    // makes it measure again (here: it shows the row again when its children change).
    const refit = await page.evaluate(async () => {
        const row = document.querySelector('.ytCompactifyVideoActionBarViewModelActionButtons');
        const observer = new MutationObserver(() => { row.style.opacity = '1'; });
        observer.observe(row, { childList: true, subtree: true });
        row.style.opacity = '0';
        // Two checks with the row hidden, then out; the next check puts it back.
        for (let i = 0; i < 3; i++) {
            window.__streamShield.setConfig({});
            await new Promise((r) => setTimeout(r, 20));
        }
        observer.disconnect();
        return { opacity: getComputedStyle(row).opacity, ask: !!document.getElementById('ss-ask-button') };
    });
    check('YouTube hid the row with the ✦ in it: the ✦ goes in again and the row shows', refit.opacity === '1' && refit.ask, refit);
    const gaveUp = await page.evaluate(async () => {
        const row = document.querySelector('.ytCompactifyVideoActionBarViewModelActionButtons');
        for (let i = 0; i < 16; i++) {
            row.style.opacity = document.getElementById('ss-ask-button') ? '0' : '1';
            window.__streamShield.setConfig({});
            await new Promise((r) => setTimeout(r, 20));
        }
        return { ask: !!document.getElementById('ss-ask-button') };
    });
    check('a row YouTube keeps hiding: the ✦ steps aside for this video', !gaveUp.ask, gaveUp);
    await page.evaluate(() => window.__streamShield.setConfig({ ask: false }));
    check('Ask turned off: the button and its stylesheet are gone at once', (await askButton()) === null &&
        await page.evaluate(() => !document.getElementById('streamshield-ask')));
    await page.evaluate(() => { window.__streamShield.setConfig({ ask: true }); history.pushState({}, '', '/shorts/short123456'); window.__streamShield.setConfig({ ask: true }); });
    check('not on Shorts', (await askButton()) === null);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log("Ask about this video: the ✦'s entrance and press");
{
    const { context, page } = await openWatchPage({ ask: true });
    await addActionRow(page);
    await page.evaluate(() => window.__streamShield.setConfig({}));
    check('put in before the video shows: waiting, hidden', sameList((await askLook(page)).classes, ['ss-ask-pending']));
    await page.evaluate(() => document.querySelector('video').play());
    const first = await awaitIntro(page);
    check('the entrance plays once the first frame is reported and the placeholder is gone (650 ms)',
        first && first.afterFrame >= 600 && first.afterFrame < 1500, first);
    check('the star twinkles and the disc grows in', first && first.star === 'ss-ask-twinkle' && first.disc === 'ss-ask-wash', first);
    await sleep(800);
    const rest = await askLook(page);
    check('then it rests: no classes left, the star shown, a faint neutral wash, 8% on the cream', sameList(rest.classes, []) &&
        rest.star.opacity === '1' && rest.star.animation === 'none' && rest.disc.opacity === '0.08' && rest.intro.how === 'twinkle', rest);
    await page.hover('#ss-ask-button');
    await page.mouse.down();
    await sleep(250);
    const pressed = await askLook(page);
    await page.mouse.up();
    await sleep(250);
    const released = await askLook(page);
    check('a press shows: the wash doubles and the star shrinks a little', pressed.disc.opacity === '0.16' &&
        /^matrix\(0\.88, 0, 0, 0\.88/.test(pressed.star.transform), pressed);
    check('and goes back when released', released.disc.opacity === '0.08' && released.star.transform === 'none', released);
    const dark = await page.evaluate(async () => {
        document.documentElement.classList.add('ss-black');
        await new Promise((r) => setTimeout(r, 250));    // the wash eases to its new strength
        const o = getComputedStyle(document.getElementById('ss-ask-button'), '::before').opacity;
        document.documentElement.classList.remove('ss-black');
        return o;
    });
    check('the wash is 12% on black', dark === '0.12', dark);
    // A refit (YouTube's row measured again): the ✦ is put in again, without a second entrance.
    await page.evaluate(() => { document.getElementById('ss-ask-button').remove(); window.__streamShield.setConfig({}); });
    const refit = await askLook(page);
    await sleep(900);
    const refitLater = await askLook(page);
    check('put in again for the same video: shown at once, no second entrance', refit && sameList(refit.classes, []) &&
        refit.star.opacity === '1' && sameList(refitLater.classes, []), { refit, refitLater });
    // The next video in the same page (YouTube keeps the row): waiting again, then its own entrance.
    await page.evaluate(() => { history.pushState({}, '', '/watch?v=other123456'); window.__streamShield.setConfig({}); });
    const next = await askLook(page);
    check('the next video: the ✦ waits for that video\'s first frame', next && sameList(next.classes, ['ss-ask-pending']) &&
        next.intro.id === 'other123456', next);
    await replay(page);
    const nextIntro = await awaitIntro(page);
    check('and plays the entrance again for it', nextIntro && nextIntro.star === 'ss-ask-twinkle', nextIntro);
    // The row is still transparent (YouTube measuring it): the entrance waits until it shows.
    await sleep(800);
    await page.evaluate(() => {
        history.pushState({}, '', '/watch?v=thirdVideo1');
        window.__streamShield.setConfig({});
        document.querySelector('.ytCompactifyVideoActionBarViewModelActionButtons').style.opacity = '0';
    });
    await replay(page);
    await sleep(1100);
    const whileHidden = await page.evaluate(() => window.__streamShield.internals.askIntro());
    await page.evaluate(() => { document.querySelector('.ytCompactifyVideoActionBarViewModelActionButtons').style.opacity = '1'; });
    const afterShown = await awaitIntro(page);
    check('a transparent row: no entrance until it shows, then at once', whileHidden.id === 'thirdVideo1' && whileHidden.how === '' &&
        afterShown && afterShown.star === 'ss-ask-twinkle', { whileHidden, afterShown });
    // The page is not seen (under the app's tabs): the entrance waits for the user to see it.
    await sleep(800);
    await page.evaluate(() => { history.pushState({}, '', '/watch?v=fourthVideo'); window.__streamShield.setConfig({ pageShown: false }); });
    await replay(page);
    await sleep(1100);
    const unseen = await page.evaluate(() => window.__streamShield.internals.askIntro());
    const seen = await page.evaluate(() => {
        window.__streamShield.setConfig({ pageShown: true });
        const b = document.getElementById('ss-ask-button');
        return { intro: b.classList.contains('ss-ask-intro'), star: getComputedStyle(b.querySelector('svg')).animationName };
    });
    check('a page not seen: no entrance, it plays when the page is seen again', unseen.id === 'fourthVideo' && unseen.how === '' &&
        seen.intro && seen.star === 'ss-ask-twinkle', { unseen, seen });
    // A video that shows no frame (paused before it started): the ✦ appears without the entrance.
    await sleep(800);
    await page.evaluate(() => {
        window.__streamShield.internals.setAskIntroWait(300);
        document.querySelector('video').pause();
        history.pushState({}, '', '/watch?v=fifthVideo1');
        window.__streamShield.setConfig({});
    });
    const waiting = await askLook(page);
    await sleep(1000);
    const gaveUp = await askLook(page);
    check('no first frame: after a while on screen the ✦ simply shows', sameList(waiting.classes, ['ss-ask-pending']) &&
        sameList(gaveUp.classes, []) && gaveUp.star.opacity === '1' && gaveUp.intro.how === 'no frame', { waiting, gaveUp });
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Ask about this video: the ✦ with less motion (prefers-reduced-motion)');
{
    const { context, page } = await openWatchPage({ ask: true }, undefined, '', { reducedMotion: 'reduce' });
    await addActionRow(page, 32);
    await page.evaluate(() => window.__streamShield.setConfig({}));
    const look = await askLook(page);
    check('shown at once, no waiting', look && sameList(look.classes, []) && look.star.opacity === '1' &&
        look.disc.opacity === '0.08' && look.intro.how === 'less motion', look);
    check('the disc fits a smaller button (32 px)', look && look.disc.width === '32px' && look.disc.height === '32px', look && look.disc);
    await page.evaluate(() => document.querySelector('video').play());
    await sleep(1200);
    check('no entrance after the first frame', sameList((await askLook(page)).classes, []));
    const forced = await page.evaluate(() => {
        const b = document.getElementById('ss-ask-button');
        b.classList.add('ss-ask-intro', 'ss-ask-pending');
        const out = { star: getComputedStyle(b.querySelector('svg')).animationName, disc: getComputedStyle(b, '::before').animationName,
            starOpacity: getComputedStyle(b.querySelector('svg')).opacity };
        b.classList.remove('ss-ask-intro', 'ss-ask-pending');
        return out;
    });
    check('the stylesheet itself plays no entrance and hides nothing', forced.star === 'none' && forced.disc === 'none' &&
        forced.starOpacity === '1', forced);
    await page.hover('#ss-ask-button');
    await page.mouse.down();
    await sleep(250);
    const pressed = await askLook(page);
    await page.mouse.up();
    check('a press still shows (the wash), without movement', pressed.disc.opacity === '0.16' && pressed.star.transform === 'none', pressed);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log("Ask about this video: the video's captions");
{
    // YouTube's player: a list of caption tracks; choosing one makes it load and read them
    // (JSON.parse of the json3 captions, as the real player does).
    const setup = (page, tracks, extra) => page.evaluate(({ tracks, extra }) => {
        const p = document.getElementById('movie_player');
        p.getPlayerResponse = () => Object.assign({ videoDetails: { videoId: 'abc123def45' },
            captions: { playerCaptionsTracklistRenderer: Object.assign({ captionTracks: tracks }, extra && extra.list) } }, extra && extra.resp);
        window.__chosen = [];
        p.loadModule = () => {};
        p.getOption = () => ({});
        p.setOption = (module, option, value) => {
            window.__chosen.push(value);
            if (!value || !value.languageCode) return;
            setTimeout(() => JSON.parse(JSON.stringify({ wireMagic: 'pb3', events: [
                { tStartMs: 4220, segs: [{ utf8: 'This is a ' }, { utf8: '3.' }] },
                { tStartMs: 6060, segs: [{ utf8: '\n' }] },
                { tStartMs: 10713, segs: [{ utf8: 'Your brain sees a 3.' }] }
            ] })), 100);
        };
    }, { tracks, extra: extra || null });
    const transcript = (page) => page.evaluate(async () => {
        window.__bridgeLog.length = 0;
        window.__streamShield.askTranscript('abc123def45');
        for (let i = 0; i < 40; i++) {
            const r = window.__bridgeLog.find((e) => e[0] === 'askTranscript');
            if (r) return { report: r[1], chosen: window.__chosen };
            await new Promise((ok) => setTimeout(ok, 100));
        }
        return null;
    });
    let { context, page } = await openWatchPage();
    await setup(page, [
        { languageCode: 'ar', kind: '' },
        { languageCode: 'en', kind: 'asr' },
        { languageCode: 'en', kind: '' }
    ]);
    const got = await transcript(page);
    check('the spoken language\'s hand-made track is chosen, and set back afterwards', got &&
        got.chosen[0].languageCode === 'en' && got.chosen[0].kind === '' && got.chosen[got.chosen.length - 1] &&
        !got.chosen[got.chosen.length - 1].languageCode, got && got.chosen);
    check('the captions are reported with their times', got && got.report.videoId === 'abc123def45' && got.report.lang === 'en' &&
        JSON.stringify(got.report.lines) === JSON.stringify([[4220, 'This is a 3.'], [10713, 'Your brain sees a 3.']]), got && got.report);
    check('how the captions came is reported (for Diagnostics)', got && /^caught from the player, track en of 3, [0-9.]+ s$/.test(got.report.how), got && got.report.how);
    await context.close();

    ({ context, page } = await openWatchPage());
    await setup(page, []);
    const none = await transcript(page);
    check('no captions: reported empty (Gemini then watches the video)', none && none.report.lines.length === 0, none && none.report);
    check('no captions: the reason is reported', none && /^no caption list \(video data from player\), [0-9.]+ s$/.test(none.report.how), none && none.report.how);
    await context.close();

    // An auto-dubbed video (December 2026: an English video with 19 dubs): each dub has its own
    // automatic captions, listed alphabetically, and the first (Arabic) made Ask answer in Arabic.
    // The original sound's captions are chosen.
    ({ context, page } = await openWatchPage());
    await setup(page, [
        { languageCode: 'ar', kind: 'asr' }, { languageCode: 'bn', kind: 'asr' }, { languageCode: 'en', kind: 'asr' },
        { languageCode: 'fr', kind: 'asr' }, { languageCode: 'ko', kind: 'asr' }
    ], { list: { audioTracks: [{ audioTrackId: 'ar.10' }, { audioTrackId: 'bn.10' }, { audioTrackId: 'en-US.10' }, { audioTrackId: 'fr-FR.10' },
        { audioTrackId: 'ko.4' }], defaultAudioTrackIndex: 4 } });
    const dubbed = await transcript(page);
    check("an auto-dubbed video: the original sound's captions, not the first dub's (nor the viewer's)", dubbed &&
        dubbed.chosen[0].languageCode === 'ko' && dubbed.chosen[0].kind === 'asr' && dubbed.report.lang === 'ko', dubbed && dubbed.chosen);
    check('the original sound\'s language is reported (for Diagnostics)', dubbed && /track ko \(automatic\) of 5, sound ko, /.test(dubbed.report.how),
        dubbed && dubbed.report.how);
    await context.close();

    // The original sound named only by the media formats (its id ends in .4; the default flag may
    // be a dub's, as on www.youtube.com); a hand-made track in its language wins.
    ({ context, page } = await openWatchPage());
    await setup(page, [
        { languageCode: 'de', kind: 'asr' }, { languageCode: 'en', kind: 'asr' }, { languageCode: 'es', kind: 'asr' }, { languageCode: 'es-419', kind: '' }
    ], { resp: { streamingData: { adaptiveFormats: [{ audioTrack: { id: 'de-DE.10', audioIsDefault: true } }, { audioTrack: { id: 'es-US.4', audioIsDefault: false } }] } } });
    const spanish = await transcript(page);
    check('a Spanish video with dubs: its own hand-made Spanish captions', spanish && spanish.chosen[0].languageCode === 'es-419' &&
        spanish.chosen[0].kind === '', spanish && spanish.chosen);
    await context.close();

    // Several automatic tracks and nothing saying which sound is the original: the viewer's
    // language (the test browser's is English), not the alphabetically first.
    ({ context, page } = await openWatchPage());
    await setup(page, [{ languageCode: 'ar', kind: 'asr' }, { languageCode: 'en', kind: 'asr' }, { languageCode: 'ja', kind: 'asr' }]);
    const unknown = await page.evaluate(() => navigator.language).then(async (viewer) => ({ viewer, got: await transcript(page) }));
    const expected = ['ar', 'ja'].indexOf(String(unknown.viewer).split('-')[0]) >= 0 ? String(unknown.viewer).split('-')[0] : 'en';
    check("several automatic tracks, original unknown: the viewer's language (else English)", unknown.got &&
        unknown.got.chosen[0].languageCode === expected, unknown);
    await context.close();

    // The viewer's captions on (December 2026, a phone): the player shows the track already, so
    // selecting it again loaded nothing and Ask waited 8 s. It is reloaded instead, and the
    // viewer's caption choice (YouTube's localStorage) is left as it was.
    const captionsOn = (page) => page.evaluate(() => {
        const p = document.getElementById('movie_player');
        p.getPlayerResponse = () => ({ videoDetails: { videoId: 'abc123def45' }, captions: { playerCaptionsTracklistRenderer: { captionTracks: [{ languageCode: 'en', kind: '' }] } } });
        window.__chosen = [];
        p.loadModule = () => {};
        p.getOption = () => ({ languageCode: 'en', kind: '' });
        p.setOption = (module, option, value) => {
            window.__chosen.push(option + ':' + JSON.stringify(value));
            localStorage.setItem('yt-player-caption-sticky-language', 'changed by the player');
            if (option === 'track' && !(value && value.languageCode)) return;
            setTimeout(() => JSON.parse(JSON.stringify({ wireMagic: 'pb3', events: [{ tStartMs: 1000, segs: [{ utf8: 'Hello.' }] }] })), 100);
        };
    });
    ({ context, page } = await openWatchPage());
    await page.evaluate(() => localStorage.setItem('yt-player-caption-persistence', 'on, the viewer\'s choice'));
    await captionsOn(page);
    const reloaded = await transcript(page);
    check('captions already shown: the track is reloaded, not selected again', reloaded && reloaded.report.lines.length === 1 &&
        reloaded.chosen.join() === 'reload:true' && /reloaded/.test(reloaded.report.how), reloaded);
    const prefs = await page.evaluate(() => [localStorage.getItem('yt-player-caption-persistence'), localStorage.getItem('yt-player-caption-sticky-language')]);
    check("the viewer's caption choice is left as it was", prefs[0] === "on, the viewer's choice" && prefs[1] === null, prefs);
    await context.close();

    // Loaded by the player as the video started (captions on): used at once, nothing asked.
    ({ context, page } = await openWatchPage());
    await captionsOn(page);
    await page.evaluate(() => JSON.parse(JSON.stringify({ wireMagic: 'pb3', events: [{ tStartMs: 2000, segs: [{ utf8: 'Loaded earlier.' }] }] })));
    const early = await transcript(page);
    check('captions loaded earlier are used at once', early && early.report.lines[0][1] === 'Loaded earlier.' &&
        early.chosen.length === 0 && /^caught earlier from the player/.test(early.report.how), early);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('First frame (the app keeps its opening placeholder until then)');
{
    const { context, page } = await openWatchPage();
    const lastState = () => page.evaluate(() => {
        window.__streamShield.reportState();
        return window.__bridgeLog.filter((e) => e[0] === 'state').pop()[1];
    });
    const before = await lastState();
    check('no first frame reported before playback', before.frame === false, before.frame);
    await page.evaluate(() => document.querySelector('video').play());
    await sleep(700);
    const after = await lastState();
    check('first frame reported once the video draws', after.frame === true && after.videoId === 'abc123def45', after);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('A player built after the page started (the first video after app start)');
{
    // m.youtube.com builds its player in script once the page has started, so the first video
    // the app opens (from its empty or warmed-up player page) gets a new video element. It used
    // to be hooked only at the next tick (1.5 s), after it had loaded and started: no start
    // times in Diagnostics and no first frame for the app's placeholder.
    const SHELL = '<!doctype html><html><head><title>YouTube</title></head><body><ytm-app>' +
        '<button id="other">x</button><div id="playerHost"></div></ytm-app></body></html>';
    async function openShell(path) {
        const context = await browser.newContext();
        const page = await context.newPage();
        await page.route('**/*', (route) => {
            const url = new URL(route.request().url());
            if (url.pathname === '/clip.webm') {
                return route.fulfill({ status: 200, headers: { 'Content-Type': 'video/webm', 'Accept-Ranges': 'bytes' }, body: clip });
            }
            if (url.pathname === '/watch' || url.pathname === '/feed/library') {
                return route.fulfill({ status: 200, contentType: 'text/html', body: SHELL });
            }
            return route.fulfill({ status: 404, body: '' });
        });
        await page.addInitScript(bridgeInit({ adBlock: true, bgPlay: true, speed: 1.0, pip: false }));
        await page.addInitScript(shieldJs);
        await page.goto('https://m.youtube.com' + path);
        await page.waitForFunction(() => document.readyState === 'complete' && !!window.__streamShield);
        return { context, page };
    }
    // YouTube's script makes the player and starts the video, well before the next tick.
    const buildPlayer = (page) => page.evaluate(() => new Promise((resolve) => {
        const player = document.createElement('div');
        player.id = 'movie_player';
        player.className = 'html5-video-player';
        const video = document.createElement('video');
        video.muted = true;
        video.playsInline = true;
        video.addEventListener('playing', () => resolve(Date.now()), { once: true });
        player.appendChild(video);
        document.getElementById('playerHost').appendChild(player);
        video.src = '/clip.webm';
        video.play();
    }));
    const timing = (page) => page.evaluate(() => {
        const d = window.__streamShield.internals.diag();
        const states = window.__bridgeLog.filter((e) => e[0] === 'state').map((e) => e[1]);
        return { videoId: d.videoId, navAt: d.navAt, loadMs: d.loadMs, startMs: d.startMs, fresh: d.fresh, last: states[states.length - 1] };
    });

    let { context, page } = await openShell('/watch?v=abc123def45');
    let playingAt = await buildPlayer(page);
    await sleep(400);
    let t = await timing(page);
    check("a loaded page whose player came later: its start is timed from the page's start",
        t.videoId === 'abc123def45' && t.fresh === true && t.loadMs >= 0 && t.startMs >= t.loadMs &&
        Math.abs(t.navAt + t.startMs - playingAt) < 250, { ...t, playingAt });
    check('… and the page reports its start time and first frame itself',
        !!t.last && t.last.frame === true && t.last.startMs === t.startMs && t.last.fresh === true, t.last);
    await context.close();

    ({ context, page } = await openShell('/feed/library'));
    const tapAt = await page.evaluate(() => {
        document.getElementById('other').click();
        history.pushState({}, '', '/watch?v=yyyyyyyyyyy');
        return Date.now();
    });
    playingAt = await buildPlayer(page);
    await sleep(400);
    t = await timing(page);
    check('the first video opened in a page without a player (the warmed-up page): timed from the tap',
        t.videoId === 'yyyyyyyyyyy' && t.fresh === false && Math.abs(t.navAt - tapAt) < 100 && t.loadMs >= 0 &&
        t.startMs >= t.loadMs && Math.abs(t.navAt + t.startMs - playingAt) < 250, { ...t, playingAt, tapAt });
    check('… and the page reports its first frame', !!t.last && t.last.frame === true && t.last.videoId === 'yyyyyyyyyyy', t.last);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log("YouTube's muted autoplay");
{
    // The page starts the video muted, as m.youtube.com does when it was opened without a tap.
    async function startMuted(page, { api = false } = {}) {
        await page.evaluate(async (useApi) => {
            const v = document.querySelector('video');
            window.__unMuteCalls = 0;
            if (useApi) {
                const p = document.getElementById('movie_player');
                window.__ytMuted = true;
                p.isMuted = () => window.__ytMuted;
                p.unMute = () => { window.__unMuteCalls++; window.__ytMuted = false; v.muted = false; };
            }
            v.muted = true;
            await v.play();
        }, api);
        await sleep(400);
    }
    const isMuted = (page) => page.evaluate(() => document.querySelector('video').muted);

    // YouTube's "Tap to unmute" button, as m.youtube.com shows it over a muted start.
    const addUnmuteLabel = (page) => page.evaluate(() => {
        const b = document.createElement('button');
        b.id = 'unmuteLabel';
        b.className = 'ytp-unmute ytp-popup ytp-button';
        b.textContent = 'Tap to unmute';
        document.getElementById('movie_player').appendChild(b);
    });
    const labelShown = (page) => page.evaluate(() => getComputedStyle(document.getElementById('unmuteLabel')).display !== 'none');

    let { context, page } = await openWatchPage();
    await addUnmuteLabel(page);
    await startMuted(page, { api: true });
    check('a video YouTube started muted plays with sound', (await isMuted(page)) === false);
    check("unmuted through the player's API", (await page.evaluate(() => window.__unMuteCalls)) === 1);
    check('"Tap to unmute" is hidden while the app unmutes', (await labelShown(page)) === false);
    await sleep(1700);
    check('"Tap to unmute" stays hidden once the sound is on', (await labelShown(page)) === false);
    // YouTube mutes again a moment later (e.g. syncing its own state): unmuted again.
    await page.evaluate(() => { document.querySelector('video').muted = true; });
    await sleep(300);
    check('a later automatic mute is undone too', (await isMuted(page)) === false);
    await context.close();

    // Unmuting does not work (the player keeps itself muted): the label comes back.
    ({ context, page } = await openWatchPage());
    await addUnmuteLabel(page);
    await page.evaluate(async () => {
        const v = document.querySelector('video');
        const p = document.getElementById('movie_player');
        p.isMuted = () => true;
        p.unMute = () => {};
        Object.defineProperty(v, 'muted', { get: () => true, set: () => {}, configurable: true });
        await v.play();
    });
    await sleep(2000);
    check('"Tap to unmute" shows again when unmuting did not work', (await labelShown(page)) === true);
    await context.close();

    // The user mutes with the page's own mute button: kept, also on the next page in this tab.
    ({ context, page } = await openWatchPage());
    await page.evaluate(() => document.querySelector('video').play());
    await page.evaluate(() => {
        const b = document.createElement('button');
        b.className = 'ytp-mute-button';
        b.setAttribute('aria-label', 'Mute (m)');
        b.innerHTML = '<span id="muteIcon">x</span>';
        b.addEventListener('click', () => { document.querySelector('video').muted = true; });
        document.getElementById('movie_player').appendChild(b);
    });
    await addUnmuteLabel(page);
    await page.click('#muteIcon');
    await sleep(400);
    check("the user's own mute is kept", (await isMuted(page)) === true);
    check('"Tap to unmute" shows after the user muted', (await labelShown(page)) === true);
    await page.goto('https://m.youtube.com/watch?v=abc123def45');
    await page.waitForFunction(() => { const v = document.querySelector('video'); return v && v.readyState >= 1; });
    await startMuted(page);
    check("the user's mute also holds for the next video in the tab", (await isMuted(page)) === true);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Autoplay while the app is hidden');
{
    // kind: the watch-next response the page saw ('none': none was seen). The mock page's own
    // "next track" handler only counts calls (window.__nextCalls), like a page that cannot move
    // on by itself while nothing is drawn.
    async function endVideo(page, kind, delays = [300, 800]) {
        await page.evaluate(async ({ k, d }) => {
            window.__streamShield.internals.setAdvanceDelays(d[0], d[1], d[2]);
            if (k !== 'none') await (await fetch('/youtubei/v1/next?kind=' + k, { method: 'POST' })).json();
            const v = document.querySelector('video');
            v.currentTime = v.duration - 0.3;
            await v.play();
        }, { k: kind, d: delays });
        await page.waitForFunction(() => document.querySelector('video').ended, null, { timeout: 5000 });
    }
    const otherVideo = /watch\?v=(?!abc123def45)/;
    const lastState = (page) => page.evaluate(() => {
        const s = window.__bridgeLog.filter((e) => e[0] === 'state');
        return s.length ? s[s.length - 1][1] : null;
    });

    // Picture-in-picture, a playlist: opens the next video with its playlist position.
    let { context, page } = await openWatchPage({ pip: true });
    await endVideo(page, 'playlist');
    await page.waitForURL(otherVideo, { timeout: 8000 }).catch(() => {});
    check('PiP: opens the next video of the playlist with its position',
        /watch\?v=nextVid0001&list=RDabc&index=4/.test(page.url()), page.url());
    await page.waitForFunction(() => { const v = document.querySelector('video'); return v && !v.paused; }, null, { timeout: 5000 }).catch(() => {});
    check('the next video starts playing on its own', await page.evaluate(() => !document.querySelector('video').paused));
    check('the new page reports how autoplay moved on (diagnostics)', (await lastState(page))?.adv === 'page', await lastState(page));
    await context.close();

    // Screen off, m.youtube.com mix (live-site shape), Autoplay setting off: a mix still continues.
    ({ context, page } = await openWatchPage({ appVisible: false, autoplay: false }));
    await endVideo(page, 'mweb-mix');
    await page.waitForURL(otherVideo, { timeout: 8000 }).catch(() => {});
    check('screen off: the next video of an m.youtube.com mix, even with Autoplay off',
        /watch\?v=nextVid0001&list=RDabc&index=4/.test(page.url()), page.url());
    check('the page\'s own next track handler is not used when the next video is known',
        (await page.evaluate(() => window.__nextCalls)) === 0);
    await context.close();

    // Screen off, a suggestion: follows the Autoplay setting.
    ({ context, page } = await openWatchPage({ appVisible: false, autoplay: true }));
    await endVideo(page, 'suggestion');
    await page.waitForURL(otherVideo, { timeout: 8000 }).catch(() => {});
    check('screen off, Autoplay on: opens the suggested video', /watch\?v=suggVid0001$/.test(page.url()), page.url());
    await context.close();

    ({ context, page } = await openWatchPage({ appVisible: false, autoplay: false }));
    await endVideo(page, 'suggestion');
    await sleep(1500);
    check('screen off, Autoplay off: a suggested video is not opened',
        page.url().includes('abc123def45') && (await page.evaluate(() => window.__nextCalls)) === 0, page.url());
    await context.close();

    // Nothing known about the next video: the page's own next track.
    ({ context, page } = await openWatchPage({ pip: true }));
    await endVideo(page, 'none');
    await sleep(1000);
    check('no next video known: falls back to the page\'s next track',
        (await page.evaluate(() => window.__nextCalls)) === 1 && page.url().includes('abc123def45'), page.url());
    await context.close();

    // A pause from the app (notification) right after the end cancels it.
    ({ context, page } = await openWatchPage({ appVisible: false }));
    await endVideo(page, 'playlist', [600, 800]);
    await page.evaluate(() => window.__streamShield.pause());
    await sleep(1500);
    check('a pause from the app right after the end stops autoplay', page.url().includes('abc123def45'), page.url());
    await context.close();

    // App on screen: left to YouTube's own countdown (and the slower fallback above).
    ({ context, page } = await openWatchPage({ appVisible: true }));
    await endVideo(page, 'playlist');
    await sleep(1500);
    check('app on screen: does not open the next video itself', page.url().includes('abc123def45'), page.url());
    await context.close();

    // YouTube Music, screen off: its own next track first, then the next song's page.
    ({ context, page } = await openWatchPage({ appVisible: false }, 'https://music.youtube.com/watch?v=abc123def45'));
    await endVideo(page, 'music', [300, 900]);
    const music = await page.evaluate(() => window.__streamShield.internals.nextByVideo['abc123def45'] || null);
    check('YouTube Music queue: next song found from the selected entry',
        music && music.endpoint.videoId === 'nextSong001' && music.inPlaylist === true, music);
    await sleep(700);
    check('YouTube Music: first asks the page for its next track',
        (await page.evaluate(() => window.__nextCalls)) === 1 && page.url().includes('abc123def45'), page.url());
    await page.waitForURL(otherVideo, { timeout: 8000 }).catch(() => {});
    check('YouTube Music: song unchanged, so it opens the next song\'s page (no index)',
        /^https:\/\/music\.youtube\.com\/watch\?v=nextSong001&list=RDAMVMabc$/.test(page.url()), page.url());
    await page.waitForFunction(() => { const v = document.querySelector('video'); return v && !v.paused; }, null, { timeout: 5000 }).catch(() => {});
    check('YouTube Music: the next song starts playing', await page.evaluate(() => !document.querySelector('video').paused));
    await context.close();

    // The app's play queue (config.appQueue): at the end the app opens the next queued video
    // itself, so the page holds its own autoplay back.
    ({ context, page } = await openWatchPage({ appVisible: false, appQueue: true }));
    await endVideo(page, 'playlist', [300, 800, 3000]);
    await sleep(1200);
    check('app queue, screen off: the page does not open the playlist\'s next video itself',
        page.url().includes('abc123def45') && (await page.evaluate(() => window.__nextCalls)) === 0, page.url());
    check('app queue: the advance is noted (Diagnostics; the video the app opens starts)',
        (await lastState(page))?.adv === 'app queue', await lastState(page));
    // The app loads the queued video's page: it starts although nobody tapped it.
    await page.goto('https://m.youtube.com/watch?v=queuedVid01');
    await page.waitForFunction(() => { const v = document.querySelector('video'); return v && !v.paused; }, null, { timeout: 5000 }).catch(() => {});
    check('app queue: the queued video the app loaded starts playing on its own',
        await page.evaluate(() => !document.querySelector('video').paused));
    await context.close();

    // YouTube's router for in-page opens: a click on a /watch link changes the address at once,
    // and the new video replaces the old one in the same element [swapMs] later (its page
    // fetched), loaded but not started, as YouTube may leave it with nobody tapping. The player's
    // state is 2 (paused) for the old video and 5 (cued) for the new one until it plays.
    // window.__playedSrc: the media address of every 'playing' since.
    async function installRouter(page, swapMs) {
        await page.evaluate((ms) => {
            document.body.appendChild(document.createElement('ytm-app'));
            window.__playedSrc = [];
            window.__cued = false;
            const v = document.querySelector('video');
            v.addEventListener('playing', () => { window.__playedSrc.push(v.getAttribute('src')); window.__cued = false; });
            document.getElementById('movie_player').getPlayerState = () =>
                (!v.paused ? 1 : v.ended ? 0 : window.__cued ? 5 : 2);
            document.addEventListener('click', (e) => {
                const a = e.target.closest && e.target.closest('a');
                const m = a && /^\/watch\?v=([\w-]{11})/.exec(a.getAttribute('href') || '');
                if (!m) return;
                e.preventDefault();
                history.pushState({}, '', a.getAttribute('href'));
                setTimeout(() => {
                    window.__cued = true;
                    v.src = '/clip.webm?v=' + m[1];
                    v.load();
                }, ms);
            });
        }, swapMs);
    }
    const newVideoPlays = (page) => page.waitForFunction(() => {
        const v = document.querySelector('video');
        return v && !v.paused && (v.getAttribute('src') || '').includes('queuedVid01');
    }, null, { timeout: 8000 }).then(() => true).catch(() => false);

    // The usual way on a phone: the app opens the queued video inside the loaded page during the
    // wait. The new video starts though nobody tapped it, and the wait stands down (no next(), no
    // playlist video loaded over it).
    ({ context, page } = await openWatchPage({ appVisible: false, appQueue: true }));
    await installRouter(page, 300);
    await endVideo(page, 'playlist', [300, 800, 1500]);
    const queuedOpen = await page.evaluate(() => window.__streamShield.openInPage('https://m.youtube.com/watch?v=queuedVid01', 'app queue'));
    check('app queue, screen off: the queued video opens inside the page', queuedOpen === 'ok', queuedOpen);
    check('app queue, screen off: the queued video opened in the page starts on its own', await newVideoPlays(page));
    await sleep(2000);
    check('app queue: once the app opened its video, the page neither calls next() nor loads the playlist\'s video',
        page.url().includes('queuedVid01') && (await page.evaluate(() => window.__nextCalls)) === 0,
        [page.url(), await page.evaluate(() => window.__nextCalls)]);
    await context.close();

    // "Next" from the lock screen after the user paused there: the queued video the app opens in
    // the page plays (the pause was the last video's), and the paused video does not play again
    // meanwhile.
    ({ context, page } = await openWatchPage({ appVisible: false, appQueue: true }));
    await page.evaluate(() => document.querySelector('video').play());
    await page.waitForFunction(() => !document.querySelector('video').paused);
    await installRouter(page, 700);
    await page.evaluate(() => window.__streamShield.pause());
    await page.waitForFunction(() => document.querySelector('video').paused);
    await page.evaluate(() => { window.__playedSrc = []; });
    const nextOpen = await page.evaluate(() => window.__streamShield.openInPage('https://m.youtube.com/watch?v=queuedVid01', 'app queue'));
    check('app queue, paused then "next": the queued video opens inside the page', nextOpen === 'ok', nextOpen);
    check('app queue, paused then "next": the queued video starts though the last one was paused by the user', await newVideoPlays(page));
    const played = await page.evaluate(() => window.__playedSrc.slice());
    check('app queue, paused then "next": the paused video did not play again before the new one came',
        played.every((src) => (src || '').includes('queuedVid01')), played);
    await context.close();

    // The app opens nothing (its queue emptied meanwhile): the page moves on by itself after the wait.
    ({ context, page } = await openWatchPage({ appVisible: false, appQueue: true }));
    await endVideo(page, 'playlist', [300, 800, 900]);
    await page.waitForURL(otherVideo, { timeout: 8000 }).catch(() => {});
    check('app queue: without an open from the app, the playlist goes on after the wait',
        /watch\?v=nextVid0001&list=RDabc&index=4/.test(page.url()), page.url());
    await context.close();

    // A pause from the app during the wait (the sleep timer at the end of the video) stops it all.
    ({ context, page } = await openWatchPage({ appVisible: false, appQueue: true }));
    await endVideo(page, 'playlist', [300, 800, 900]);
    await page.evaluate(() => window.__streamShield.pause());
    await sleep(2000);
    check('app queue: a pause during the wait stops the page\'s own autoplay', page.url().includes('abc123def45'), page.url());
    await context.close();

    // On screen: YouTube's own countdown is not hurried by the page either (no next() at the usual delay).
    ({ context, page } = await openWatchPage({ appVisible: true, appQueue: true }));
    await page.evaluate(() => window.__streamShield.internals.setAutoplayDelay(300));
    await endVideo(page, 'none', [300, 800, 1500]);
    await sleep(900);
    const onScreenEarly = await page.evaluate(() => window.__nextCalls);
    await sleep(1800);
    check('app queue, on screen: the page\'s next only after the queue wait, not at its usual delay',
        onScreenEarly === 0 && (await page.evaluate(() => window.__nextCalls)) === 1, [onScreenEarly, await page.evaluate(() => window.__nextCalls)]);
    await context.close();

    // YouTube Music songs are not queued: its own queue goes on as before.
    ({ context, page } = await openWatchPage({ appVisible: false, appQueue: true }, 'https://music.youtube.com/watch?v=abc123def45'));
    await endVideo(page, 'music', [300, 900, 5000]);
    await sleep(700);
    check('app queue: YouTube Music still asks the page for its next track at once',
        (await page.evaluate(() => window.__nextCalls)) === 1, await page.evaluate(() => window.__nextCalls));
    await context.close();
}


// ---------------------------------------------------------------------------------------------
console.log('YouTube Music queues (Music tab For you)');
{
    const queues = (page) => page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'musicQueue').map((e) => e[1]));
    const fetchNext = (page, kind) => page.evaluate(async (k) => {
        await (await fetch('/youtubei/v1/next?kind=' + k, { method: 'POST' })).json();
    }, kind);
    let { context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=radioSong02');
    await fetchNext(page, 'music-radio');
    let q = await queues(page);
    const first = q[0];
    check('the radio is reported under the song it started from', q.length === 1 && first.seed === 'seedSong001' &&
        first.list === 'RDAMVMseedSong001', q);
    check('songs once each, without the seed, in queue order',
        first && first.items.map((i) => i.id).join() === 'radioSong01,radioSong02,radioSong03,radioSong04', first && first.items);
    const s3 = first && first.items.find((i) => i.id === 'radioSong03');
    check('title, artist, artist channel and length are read',
        s3 && s3.title === 'Song 3' && s3.artist === 'Artist 3' && s3.channelId === 'UCartist0000000000000003' && s3.dur === 3723, s3);
    const upcoming = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'musicUpcoming').map((e) => e[1]));
    check('the upcoming songs start with the current one, in queue order',
        upcoming.length === 1 && upcoming[0].current === 'radioSong02' && upcoming[0].list === 'RDAMVMseedSong001' &&
            upcoming[0].items.map((i) => i.id).join() === 'radioSong02,radioSong03,radioSong04', upcoming);
    await fetchNext(page, 'music-radio');
    check('the same list is reported once', (await queues(page)).length === 1);
    check('unchanged upcoming songs are not reported again',
        (await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'musicUpcoming').length)) === 1);
    await fetchNext(page, 'music');
    check('a queue of two songs is not reported', (await queues(page)).length === 1, await queues(page));
    await context.close();

    ({ context, page } = await openWatchPage({}, 'https://m.youtube.com/watch?v=abc123def45'));
    await fetchNext(page, 'music-radio');
    check('not reported from m.youtube.com', (await queues(page)).length === 0);
    await context.close();

    // The app's own playlists play as temporary lists (TLGG...): the person's choice, not what
    // YouTube Music plays after a song, so not for Music For you; nor YouTube Music's radio of one.
    ({ context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=radioSong02'));
    await fetchNext(page, 'music-tlgg');
    await fetchNext(page, 'music-tlgg-radio');
    const tlggUpcoming = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'musicUpcoming').map((e) => e[1]));
    check("a temporary list (the app's playlist) and its radio are not reported to For you", (await queues(page)).length === 0, await queues(page));
    check('... but its upcoming songs are (downloads can stand in for them)', tlggUpcoming.length === 2 &&
        tlggUpcoming[0].list === 'TLGGzGbEh0dHiuMyNjEyMjAyNg' && tlggUpcoming[0].items[0].id === 'radioSong02', tlggUpcoming);
    await context.close();

    // An album or playlist playing: YouTube Music also fetches its automix (RDAMPL + the list),
    // which starts with the song playing too. That is not what plays next: the album's own queue
    // stays the upcoming songs (where downloads stand in and YouTube Music continues).
    ({ context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=radioSong02&list=OLAKalbum0000000001'));
    await fetchNext(page, 'music-album');
    await fetchNext(page, 'music-album-mix');
    const albumUpcoming = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'musicUpcoming').map((e) => e[1]));
    check("an album's automix does not replace the album's upcoming songs",
        albumUpcoming.length === 1 && albumUpcoming[0].list === 'OLAKalbum0000000001', albumUpcoming);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Related lists (Home For you)');
{
    const lists = (page) => page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'related').map((e) => e[1]));
    const fetchNext = (page, kind) => page.evaluate(async (k) => {
        await (await fetch('/youtubei/v1/next?kind=' + k, { method: 'POST' })).json();
    }, kind);
    let { context, page } = await openWatchPage({}, 'https://m.youtube.com/watch?v=abc123def45');
    await fetchNext(page, 'mweb-related');
    let l = await lists(page);
    const first = l[0];
    check('the related list is reported under the video', l.length === 1 && first.seed === 'abc123def45', l);
    check('videos once each, in order, without the video itself, live streams or Shorts',
        first && first.items.map((i) => i.id).join() === 'relatedVid1,relatedVid2,relatedVid3,relatedVid6', first && first.items);
    const r2 = first && first.items.find((i) => i.id === 'relatedVid2');
    check('title, channel, channel id, length and views are read; the age comes from the end screen',
        r2 && r2.title === 'Related 2' && r2.channel === 'Channel 2' && r2.channelId === 'UCchan000000000000000002' &&
            r2.dur === 252 && r2.views === '2.2M views' && r2.age === '2 days ago', r2);
    const r3 = first && first.items.find((i) => i.id === 'relatedVid3');
    check('the channel id is taken from the channel picture when the name has no link',
        r3 && r3.channelId === 'UCchan000000000000000003', r3);
    await fetchNext(page, 'mweb-related');
    check('the same video is reported once', (await lists(page)).length === 1);
    await fetchNext(page, 'playlist');
    check('a watch-next answer without a list is not reported', (await lists(page)).length === 1);
    await context.close();

    ({ context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45'));
    await fetchNext(page, 'mweb-related');
    check('not reported from YouTube Music', (await lists(page)).length === 0);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Waiting for data, and starting a page the app opened');
{
    const lastState = (page) => page.evaluate(() => {
        const s = window.__bridgeLog.filter((e) => e[0] === 'state');
        return s.length ? s[s.length - 1][1] : null;
    });
    let { context, page } = await openWatchPage();
    await page.evaluate(async () => { await document.querySelector('video').play(); });
    await page.evaluate(() => {
        document.querySelector('video').dispatchEvent(new Event('waiting'));
        window.__streamShield.reportState(true);   // what the next heartbeat sends
    });
    const stalled = await lastState(page);
    check('waiting for data is reported with its start time', stalled && stalled.stallAt > 0, stalled);
    await page.evaluate(() => document.querySelector('video').dispatchEvent(new Event('playing')));
    await page.evaluate(() => window.__streamShield.reportState(true));
    check('playing again clears it', (await lastState(page)).stallAt === 0, await lastState(page));
    await context.close();

    ({ context, page } = await openWatchPage({ appVisible: false }, 'https://music.youtube.com/watch?v=abc123def45'));
    await page.evaluate(() => {
        const v = document.querySelector('video');
        v.pause();
        v.currentTime = 0;
    });
    await page.evaluate(() => window.__streamShield.autoStart());
    await page.waitForFunction(() => !document.querySelector('video').paused, null, { timeout: 3000 }).catch(() => {});
    check('autoStart plays the song of a page the app opened', await page.evaluate(() => !document.querySelector('video').paused));
    check('and is noted for diagnostics', (await lastState(page))?.adv === 'app', await lastState(page));
    await context.close();

    // A queued video the app loaded while hidden: noted as the queue's.
    ({ context, page } = await openWatchPage({ appVisible: false }));
    await page.evaluate(() => {
        const v = document.querySelector('video');
        v.pause();
        v.currentTime = 0;
    });
    await page.evaluate(() => window.__streamShield.autoStart('app queue'));
    await page.waitForFunction(() => !document.querySelector('video').paused, null, { timeout: 3000 }).catch(() => {});
    check('autoStart(\'app queue\') plays a queued video the app loaded', await page.evaluate(() => !document.querySelector('video').paused));
    check('and is noted as the queue\'s', (await lastState(page))?.adv === 'app queue', await lastState(page));
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log("Taps on the page's play/pause button");
async function addPlayPauseButton(page, { handled = false, hidden = false, overlay = false } = {}) {
    await page.evaluate(({ handled, hidden, overlay }) => {
        const player = document.getElementById('movie_player');
        player.style.position = 'relative';
        const controls = document.createElement('div');
        controls.className = 'player-controls-content';
        controls.style.cssText = 'position:absolute;inset:0;opacity:' + (hidden ? '0' : '1');
        const b = document.createElement('button');
        b.id = 'pp';
        b.className = 'icon-button player-control-play-pause-icon';
        b.setAttribute('aria-label', 'Pause video');
        b.style.cssText = 'position:absolute;left:100px;top:40px;width:60px;height:60px';
        if (handled) b.addEventListener('click', () => {
            const v = document.querySelector('video');
            if (v.paused) v.play(); else v.pause();
        });
        controls.appendChild(b);
        player.appendChild(controls);
        if (overlay) {
            const o = document.createElement('div');
            o.id = 'leftoverBackdrop';
            o.style.cssText = 'position:fixed;inset:0;background:transparent;z-index:99999';
            document.body.appendChild(o);
        }
    }, { handled, hidden, overlay });
    const box = await page.locator('#pp').boundingBox();
    return { x: box.x + box.width / 2, y: box.y + box.height / 2 };
}
const lastState = (page) => page.evaluate(() => {
    const s = window.__bridgeLog.filter((e) => e[0] === 'state');
    return s.length ? s[s.length - 1][1] : null;
});
{
    const { context, page } = await openWatchPage();
    await page.evaluate(() => document.querySelector('video').play());
    await sleep(300);
    const at = await addPlayPauseButton(page);
    await page.mouse.click(at.x, at.y);
    await sleep(700);
    const paused = await page.evaluate(() => document.querySelector('video').paused);
    const st = await lastState(page);
    check('a tap the page missed is applied by the app (pause)', paused === true, paused);
    check('the fix is counted for diagnostics', st && st.tapFix === 1 && st.tapTop === 'the button itself', st && [st.tapFix, st.tapTop]);
    await page.mouse.click(at.x, at.y);
    await sleep(700);
    check('... and play again', (await page.evaluate(() => document.querySelector('video').paused)) === false);
    await context.close();
}
{
    const { context, page } = await openWatchPage();
    await page.evaluate(() => document.querySelector('video').play());
    await sleep(300);
    const at = await addPlayPauseButton(page, { handled: true });
    await page.mouse.click(at.x, at.y);
    await sleep(700);
    const st = await lastState(page);
    check('a tap the page handles is left alone', (await page.evaluate(() => document.querySelector('video').paused)) === true &&
        st && st.tapFix === 0, st && st.tapFix);
    await context.close();
}
{
    const { context, page } = await openWatchPage();
    await page.evaluate(() => document.querySelector('video').play());
    await sleep(300);
    const at = await addPlayPauseButton(page, { hidden: true });
    await page.mouse.click(at.x, at.y);
    await sleep(700);
    check('a tap where the controls are faded out does nothing', (await page.evaluate(() => document.querySelector('video').paused)) === false);
    await context.close();
}
{
    const { context, page } = await openWatchPage();
    await page.evaluate(() => document.querySelector('video').play());
    await sleep(300);
    const at = await addPlayPauseButton(page, { overlay: true });
    await page.mouse.click(at.x, at.y);
    await sleep(700);
    const st = await lastState(page);
    check('a tap swallowed by an invisible overlay still pauses', (await page.evaluate(() => document.querySelector('video').paused)) === true);
    check('the overlay is named in diagnostics', st && st.tapTop === 'div#leftoverBackdrop', st && st.tapTop);
    check('state carries the page copy of the PiP flag', st && st.cfgPip === false, st && st.cfgPip);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Subscribe button');
{
    const { context, page } = await openWatchPage();
    await page.click('#subBtn');
    await sleep(150);
    const taps = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'subscribeTap').map((e) => e[1]));
    check("Subscribe goes to the app with the video's channel", taps.length === 1 &&
        taps[0].id === 'UCtestchannel000000000AA' && taps[0].name === 'Test Channel', taps);
    check("YouTube's sign-in handler never runs", (await page.evaluate(() => window.__signIn)) === 0);
    await page.click('#subsTab');
    check('other buttons ("Subscriptions") are not touched', (await page.evaluate(() => window.__subsTab)) === 1);
    await page.evaluate(() => {
        window.__subscribedKeys = { UCtestchannel000000000AA: true };
        window.__streamShield.refreshSubscribeButtons();
    });
    const shown = await page.evaluate(() => [document.getElementById('subLabel').textContent,
        document.getElementById('subBtn').getAttribute('data-ss-sub')]);
    check('a subscribed channel shows "Subscribed"', shown[0] === 'Subscribed' && shown[1] === '1', shown);
    await page.evaluate(() => {
        window.__subscribedKeys = {};
        window.__streamShield.refreshSubscribeButtons();
    });
    const back = await page.evaluate(() => document.getElementById('subLabel').textContent);
    check('... and "Subscribe" after unsubscribing', back === 'Subscribe', back);
    await context.close();
}
{
    // Channel page in the browse page: the channel comes from YouTube's page data.
    const { context, page } = await openWatchPage({ role: 'browse' });
    await page.evaluate(() => {
        JSON.parse(JSON.stringify({ responseContext: {}, metadata: { channelMetadataRenderer: {
            externalId: 'UCchannelpage0000000000A', title: 'Channel Page', vanityChannelUrl: 'http://www.youtube.com/@channelpage' } } }));
        history.pushState({}, '', '/@channelpage/videos');
    });
    await page.click('#subBtn');
    await sleep(150);
    const taps = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'subscribeTap').map((e) => e[1]));
    check('channel page: Subscribe sends the channel id from the page data', taps.length === 1 &&
        taps[0].id === 'UCchannelpage0000000000A' && taps[0].path === '/@channelpage' && taps[0].name === 'Channel Page', taps);
    await context.close();
}

{
    // m.youtube's current owner row: the button deep inside wrappers, the avatar link higher up.
    const { context, page } = await openWatchPage({ role: 'browse' });
    await page.evaluate(() => {
        const row = document.createElement('div');
        row.className = 'owner-row';
        row.innerHTML = '<a href="/@deepchannel"><img alt=""></a><div class="modern-subscribe-button-container">' +
            '<div class="modern-subscribe-button"><div class="ytwAnimatedSubscribeButtonHost"><yt-animated-action>' +
            '<div><div><div><button id="deepSub" class="ytSpecButtonShapeNextHost">Subscribe</button></div></div></div>' +
            '</yt-animated-action></div></div></div>';
        document.body.appendChild(row);
    });
    await page.click('#deepSub');
    await sleep(150);
    const taps = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'subscribeTap').map((e) => e[1]));
    check('a deeply wrapped Subscribe button finds the nearest channel link', taps.length === 1 && taps[0].path === '/@deepchannel', taps);
    await context.close();
}

{
    // A channel card in m.youtube's search results (copied from the live page for "nasa", 25 Dec
    // 2026, the animation's svg left out): the name's <h4>, the handle and the subscriber count
    // are all inside one channel link. The name must be "NASA", not "NASA@NASA15.2M subscribers".
    const { context, page } = await openWatchPage({ role: 'browse' });
    await page.evaluate(() => {
        const card = document.createElement('ytm-compact-channel-renderer');
        card.className = 'YtmCompactChannelRendererHost item YtmCompactChannelRendererFeedItem';
        card.innerHTML = '<div class="YtmCompactMediaItemHost" data-has-subscribe-button="true">' +
            '<a href="/@NASA" class="YtmCompactMediaItemImage" aria-hidden="true"><ytm-compact-thumbnail ' +
            'class="video-thumbnail-container-compact video-thumbnail-container-compact-rounded"><div class="video-thumbnail-img ' +
            'video-thumbnail-bg"></div><img class="ytCoreImageHost video-thumbnail-img" alt=""><div class="video-preview-shim">' +
            '</div></ytm-compact-thumbnail></a>' +
            '<div class="YtmCompactMediaItemMetadata" data-has-badges="false">' +
            '<a href="/@NASA" class="YtmCompactMediaItemMetadataContent"><h4 class="YtmCompactMediaItemHeadline">' +
            '<span class="ytAttributedStringHost ytAttributedStringLinkInheritColor" role="text">NASA</span></h4>' +
            '<div class="YtmCompactMediaItemSubhead YtmCompactChannelRendererHostMediaItemSubhead" aria-hidden="false">' +
            '<div class="YtmCompactMediaItemByline" dir="auto"><span class="ytAttributedStringHost" role="text">@NASA</span></div>' +
            '<div class="YtmCompactMediaItemByline" dir="auto"><span class="ytAttributedStringHost" ' +
            'aria-label="15.2 million subscribers" role="text">15.2M subscribers</span></div></div></a>' +
            '<div class="channel-subscribe-button"><ytm-subscribe-button-renderer class="is-not-subscribed">' +
            '<yt-smartimation class="ytSmartImationsHost ytSmartImationsEnableMasking"><div class="ytSmartImationsContent">' +
            '<div class="modern-subscribe-button-container"><div class="notification-bell-container hidden"></div>' +
            '<div class="modern-subscribe-button"><div class="ytwAnimatedSubscribeButtonHost"><yt-animated-action ' +
            'class="ytAnimatedActionHost"><div class="ytAnimatedActionContentWithBackground"><div ' +
            'class="ytwAnimatedSubscribeButtonContentContainer"><div class="ytwAnimatedSubscribeButtonFlexContainer">' +
            '<button id="searchSub" class="ytSpecButtonShapeNextHost ytSpecButtonShapeNextFilled ytSpecButtonShapeNextMono" ' +
            'title="" aria-label="Subscribe to NASA." aria-disabled="false"><div class="ytSpecButtonShapeNextButtonTextContent">' +
            '<span class="ytAttributedStringHost ytAttributedStringWhiteSpaceNoWrap" role="text">Subscribe</span></div>' +
            '</button></div></div></div></yt-animated-action></div><div class="subscribe-button-count"></div></div></div>' +
            '</div></yt-smartimation></ytm-subscribe-button-renderer></div></div></div>';
        // An older row: the channel link holds the name alone (no heading inside).
        const row = document.createElement('ytm-compact-channel-renderer');
        row.innerHTML = '<a href="/channel/UCplainname000000000000A"><img alt=""></a>' +
            '<a href="/channel/UCplainname000000000000A"><span>Plain  Name</span></a>' +
            '<ytm-subscribe-button-renderer><button id="plainSub">Subscribe</button></ytm-subscribe-button-renderer>';
        document.body.append(card, row);
    });
    await page.click('#searchSub');
    await sleep(700);   // a second tap within 600 ms counts as the same one
    await page.click('#plainSub');
    await sleep(150);
    const taps = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'subscribeTap').map((e) => e[1]));
    check('a search result channel card subscribes with the name alone', taps.length === 2 &&
        taps[0].path === '/@NASA' && taps[0].name === 'NASA', taps[0]);
    check('... and a link holding only the name still gives it', taps[1] && taps[1].id === 'UCplainname000000000000A' &&
        taps[1].name === 'Plain Name', taps[1]);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Like / Dislike buttons');
{
    const { context, page } = await openWatchPage();
    // m.youtube.com's markup: a segmented like/dislike in the action bar, and a comment's like.
    await page.evaluate(() => {
        window.__ytPrompt = 0;
        const bar = document.createElement('ytm-slim-video-action-bar-renderer');
        bar.innerHTML = '<segmented-like-dislike-button-view-model>' +
            '<like-button-view-model><button id="likeBtn" aria-label="like this video along with 1,234 other people">' +
            // The live site's Like (26 Dec 2026): an animated (Lottie) icon, a 48 px svg on a
            // 48-unit grid overflowing its 24 px box by 12 px on each side.
            '<span id="likeIcon" style="display:inline-block;width:24px;height:24px;margin:12px"><animated-icon data-size="24" ' +
            'style="display:block;width:24px;height:24px"><lottie-component style="display:block;width:24px;height:24px">' +
            '<svg id="ytLikeSvg" xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 48" preserveAspectRatio="xMidYMid meet" ' +
            'style="display:block;width:48px;height:48px;margin:-12px"><g><g><path stroke="currentColor" fill="none" ' +
            'd="M17 34h18.8l5.2-16.4V13h-13.6l2.4-10.6-2.2-2.4L17 10.8V34z"></path></g></g>' +
            '</svg></lottie-component></animated-icon></span><span>1.2K</span></button></like-button-view-model>' +
            '<dislike-button-view-model><button id="dislikeBtn" aria-label="Dislike this video">D</button></dislike-button-view-model>' +
            '</segmented-like-dislike-button-view-model>';
        const comment = document.createElement('ytm-comment-renderer');
        comment.innerHTML = '<button id="commentLike" aria-label="Like this comment along with 5 other people">L</button>';
        document.body.append(bar, comment);
        for (const id of ['likeBtn', 'dislikeBtn', 'commentLike']) {
            document.getElementById(id).addEventListener('click', () => window.__ytPrompt++);
        }
    });
    const taps = () => page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'likeTap').map((e) => e[1]));
    await page.click('#likeIcon');
    await sleep(100);
    await page.waitForTimeout(650);
    await page.click('#dislikeBtn');
    await sleep(100);
    check('Like goes to the app with the video id', JSON.stringify((await taps())[0]) === JSON.stringify({ videoId: 'abc123def45', kind: 'like' }), await taps());
    check('Dislike goes to the app', (await taps())[1] && (await taps())[1].kind === 'dislike', await taps());
    check("YouTube's sign-in prompt never sees those taps", (await page.evaluate(() => window.__ytPrompt)) === 0);
    await page.click('#commentLike');
    await sleep(100);
    check("a comment's Like is left to YouTube", (await taps()).length === 2 && (await page.evaluate(() => window.__ytPrompt)) === 1);

    await page.evaluate(() => {
        window.__likeStates = { abc123def45: 'like' };
        window.__streamShield.refreshLikeButtons();
    });
    const shown = await page.evaluate(() => ({
        like: [document.getElementById('likeBtn').getAttribute('data-ss-like'), document.getElementById('likeBtn').getAttribute('aria-pressed')],
        dislike: [document.getElementById('dislikeBtn').getAttribute('data-ss-like'), document.getElementById('dislikeBtn').getAttribute('aria-pressed')],
        comment: document.getElementById('commentLike').getAttribute('data-ss-like')
    }));
    check("the buttons show the app's state (liked)", JSON.stringify(shown) === JSON.stringify({ like: ['1', 'true'], dislike: ['0', 'false'], comment: null }), shown);
    await page.evaluate(() => {
        window.__likeStates = { abc123def45: 'dislike' };
        window.__streamShield.refreshLikeButtons();
    });
    const flipped = await page.evaluate(() => [document.getElementById('likeBtn').getAttribute('aria-pressed'), document.getElementById('dislikeBtn').getAttribute('aria-pressed')]);
    check('and follow it when it changes (disliked)', JSON.stringify(flipped) === JSON.stringify(['false', 'true']), flipped);

    // A liked video: YouTube's Like shows the filled thumb in the button's text colour (YouTube's
    // own: #f1f1f1 on dark pages, #0f0f0f on light ones), never a colour of its own; YouTube's own
    // icon comes back as it was when the like goes. Built with DOM calls (Trusted Types).
    await page.evaluate(() => {
        const desc = Object.getOwnPropertyDescriptor(Element.prototype, 'innerHTML');
        Object.defineProperty(Element.prototype, 'innerHTML', {
            configurable: true, get: desc.get,
            set(v) { if (window.__trustedTypes && typeof v === 'string') throw new TypeError("This document requires 'TrustedHTML' assignment."); desc.set.call(this, v); }
        });
        window.__trustedTypes = true;
        const style = document.createElement('style');
        style.textContent = 'html.t-dark ytm-slim-video-action-bar-renderer button { color: #f1f1f1; }\n' +
            'html.t-light ytm-slim-video-action-bar-renderer button { color: #0f0f0f; }';
        document.head.appendChild(style);
        document.documentElement.classList.add('t-dark');
        window.__ownLikeD = document.querySelector('#ytLikeSvg path').getAttribute('d');
    });
    const likeIcon = () => page.evaluate(() => {
        const b = document.getElementById('likeBtn');
        const svg = b.querySelector('svg');
        const own = [...svg.querySelectorAll('path')].find((p) => !p.closest('.ss-vote-fill'));
        const host = svg.parentElement;
        const fill = svg.querySelector(':scope > svg.ss-vote-fill');
        const fp = fill && fill.querySelector('path');
        const shown = (el) => !!el && el.getBoundingClientRect().width > 0 && getComputedStyle(el).display !== 'none';
        // The thumb (1..23 x 1..21 on the 24 px grid) drawn in the icon's own 24 px box.
        const thumbAt = (p, s) => {
            const r = p.getBoundingClientRect();
            const o = s.getBoundingClientRect();
            return [r.left - o.left, r.top - o.top, r.width, r.height].map(Math.round).join(',');
        };
        const colours = [b, ...b.querySelectorAll('*')].map((e) => getComputedStyle(e).color + ' ' + getComputedStyle(e).fill).join(' ');
        return { filled: shown(fill) && fp ? fp.getAttribute('d').slice(0, 15) : null, fillColour: fp ? getComputedStyle(fp).fill : null,
            text: getComputedStyle(b).color, ownShown: shown(own), ownSame: own.getAttribute('d') === window.__ownLikeD,
            sameBox: fp && shown(fill) ? thumbAt(fp, host) === '1,1,22,20' : null, thumbAt: fp ? thumbAt(fp, host) : null,
            iconBox: host.getBoundingClientRect().width + 'x' + host.getBoundingClientRect().height + ' ' + svg.getBoundingClientRect().width + 'x' + svg.getBoundingClientRect().height, blue: /62, 166, 255/.test(colours), dislikeFills: document.querySelectorAll('#dislikeBtn .ss-vote-fill').length };
    });
    await page.evaluate(() => { window.__likeStates = { abc123def45: 'like' }; window.__streamShield.refreshLikeButtons(); });
    const dark = await likeIcon();
    check('a liked video: YouTube\'s Like shows the filled thumb in place of its own icon', dark.filled === 'M1 21h4V9H1v12z' && !dark.ownShown &&
        dark.sameBox === true && dark.iconBox === '24x24 48x48' && dark.dislikeFills === 0, dark);
    check('... in the text colour on a dark page (white), no blue', dark.fillColour === 'rgb(241, 241, 241)' && dark.text === dark.fillColour && !dark.blue, dark);
    await page.evaluate(() => document.documentElement.classList.replace('t-dark', 't-light'));
    const light = await likeIcon();
    check('... and on a light page (#0f0f0f), no blue', light.filled === 'M1 21h4V9H1v12z' && light.fillColour === 'rgb(15, 15, 15)' &&
        light.text === light.fillColour && !light.blue, light);
    await page.evaluate(() => { window.__likeStates = { abc123def45: '' }; window.__streamShield.refreshLikeButtons(); });
    const unliked = await likeIcon();
    check('unliking brings back YouTube\'s outlined icon as it was', unliked.filled === null && unliked.ownShown && unliked.ownSame &&
        (await page.evaluate(() => document.querySelectorAll('.ss-vote-fill, .ss-vote-svg').length)) === 0, unliked);

    // YouTube draws the icon afresh, then the whole button: the heartbeat fills it again.
    await page.evaluate(() => { window.__likeStates = { abc123def45: 'like' }; window.__streamShield.refreshLikeButtons(); });
    const redraw = (whole) => page.evaluate((whole) => {
        const NS = 'http://www.w3.org/2000/svg';
        const svg = document.createElementNS(NS, 'svg');
        svg.setAttribute('viewBox', '0 0 24 24');
        svg.setAttribute('width', '24');
        svg.setAttribute('height', '24');
        svg.style.display = 'block';
        const path = document.createElementNS(NS, 'path');
        path.setAttribute('d', window.__ownLikeD);
        svg.appendChild(path);
        const c3 = document.createElement('c3-icon');
        c3.style.cssText = 'display:block;width:24px;height:24px';
        c3.appendChild(svg);
        const old = document.getElementById('likeBtn');
        if (whole) {
            const b = document.createElement('button');
            b.id = 'likeBtn';
            b.setAttribute('aria-label', 'like this video along with 1,234 other people');
            const icon = document.createElement('span');
            icon.id = 'likeIcon';
            icon.style.cssText = 'display:inline-block;width:24px;height:24px';
            icon.appendChild(c3);
            b.appendChild(icon);
            old.replaceWith(b);
        } else {
            document.getElementById('likeIcon').replaceChildren(c3);
        }
    }, whole);
    const refilled = async () => {
        for (let i = 0; i < 30; i++) {
            const s = await likeIcon();
            if (s.filled) return s;
            await sleep(100);
        }
        return likeIcon();
    };
    await redraw(false);
    const afterIcon = await refilled();
    check('a liked Like keeps its filled thumb when YouTube draws the icon again', afterIcon.filled === 'M1 21h4V9H1v12z' && !afterIcon.ownShown &&
        afterIcon.sameBox === true, afterIcon);
    await redraw(true);
    const afterButton = await refilled();
    check('... and when YouTube draws the button again', afterButton.filled === 'M1 21h4V9H1v12z' && !afterButton.ownShown &&
        afterButton.fillColour === 'rgb(15, 15, 15)', afterButton);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('YouTube Music song likes');
// YouTube Music's song screen as the live site draws it on a phone (25 Dec 2026): the player
// bar's Like / Dislike exist but its mobile layout hides them; the song screen (title, artist,
// seek bar, buttons) has none.
async function addMusicSongScreen(page) {
    await page.evaluate(() => {
        window.__ytmTaps = 0;
        const pp = document.createElement('ytmusic-player-page');
        pp.innerHTML = '<ytmusic-player-controls><div class="content-info-wrapper" style="width:347px">' +
            '<yt-formatted-string class="title" style="display:block;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;font-size:24px">' +
            'La Cintura (Remix) (feat. Flo Rida &amp; TINI), a long title</yt-formatted-string>' +
            '<div class="byline-wrapper"><yt-formatted-string class="byline" style="display:block">Alvaro Soler</yt-formatted-string></div>' +
            '</div></ytmusic-player-controls>';
        const bar = document.createElement('ytmusic-player-bar');
        bar.innerHTML = '<div class="middle-controls-buttons"><ytmusic-like-button-renderer like-status="INDIFFERENT">' +
            '<div class="like-button-wrapper"><yt-button-shape id="button-shape-like"><button id="ytmLike" aria-pressed="false" aria-label="Like">' +
            '<span id="ytmLikeIcon">L</span><svg viewBox="0 0 24 24" width="24" height="24"><path d="M9 21h9l3-7v-4h-7l1-6-1-1-6 6v12z"></path></svg></button></yt-button-shape></div>' +
            '<yt-button-shape id="button-shape-dislike"><button id="ytmDislike" aria-pressed="false" aria-label="Dislike">D</button></yt-button-shape>' +
            '</ytmusic-like-button-renderer></div>';
        document.body.append(pp, bar);
        // YouTube Music's own handlers (its sign-in prompt) count what reaches them.
        document.addEventListener('click', (e) => { if (e.target.closest('ytmusic-player-page, ytmusic-player-bar')) window.__ytmTaps++; });
    });
}
{
    const { context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45');
    await addMusicSongScreen(page);
    await page.evaluate(() => window.__streamShield.refreshLikeButtons());
    const put = await page.evaluate(() => {
        const b = document.getElementById('ss-music-like');
        const title = document.querySelector('ytmusic-player-controls .title').getBoundingClientRect();
        const row = document.querySelector('ytmusic-player-controls .content-info-wrapper').getBoundingClientRect();
        const r = b && b.getBoundingClientRect();
        return b && { inRow: b.parentElement.classList.contains('content-info-wrapper'), pressed: b.getAttribute('aria-pressed'),
            d: b.querySelector('path').getAttribute('d'), titleEnds: title.right, thumbStarts: r.left + 12, iconEnds: r.right - 12, rowEnds: row.right,
            middle: Math.round(r.top + r.height / 2 - (row.top + row.height / 2)) };
    });
    check('YouTube Music: the song screen gets a thumb at the end of the title and artist', !!put && put.inRow, put);
    check('... not pressed, an outlined thumb', put && put.pressed === 'false' && /^M9 21h9/.test(put.d), put);
    check('... the title stops before it, its icon ends with the row', put && put.titleEnds <= put.thumbStarts &&
        Math.abs(put.iconEnds - put.rowEnds) < 1 && put.middle === 0, put);

    const taps = () => page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'likeTap').map((e) => e[1]));
    await page.click('#ss-music-like');
    await sleep(100);
    check('YouTube Music: the thumb likes the song in the app', (await taps()).length === 1 && (await taps())[0].videoId === 'abc123def45' &&
        (await taps())[0].kind === 'like', await taps());
    // With the song's details from its player response: a row liked before the app's state report is not blank.
    check("... with the song's title, artist, channel and length", JSON.stringify(await taps()) === JSON.stringify([{ videoId: 'abc123def45', kind: 'like',
        title: 'Test video', channel: 'Test Channel', channelId: 'UCtestchannel000000000AA', lengthSec: PLAYER_RESPONSE_WITH_ADS.videoDetails.lengthSeconds | 0 }]), await taps());
    check("... and YouTube Music's own handlers never see the tap", (await page.evaluate(() => window.__ytmTaps)) === 0);

    await page.evaluate(() => { window.__likeStates = { abc123def45: 'like' }; window.__streamShield.refreshLikeButtons(); });
    const liked = await page.evaluate(() => {
        const b = document.getElementById('ss-music-like');
        const own = document.getElementById('ytmLike');
        const fill = own.querySelector('svg.ss-vote-fill');
        const colours = [b, own, ...b.querySelectorAll('*'), ...own.querySelectorAll('*')]
            .map((e) => getComputedStyle(e).color + ' ' + getComputedStyle(e).fill).join(' ');
        return { pressed: b.getAttribute('aria-pressed'), d: b.querySelector('path').getAttribute('d'),
            own: [own.getAttribute('data-ss-like'), own.getAttribute('aria-pressed')],
            ownFilled: fill && getComputedStyle(fill).display !== 'none' ? fill.querySelector('path').getAttribute('d').slice(0, 15) : null,
            ownFillColour: fill ? getComputedStyle(fill.querySelector('path')).fill : null, ownText: getComputedStyle(own).color,
            blue: /62, 166, 255/.test(colours) };
    });
    check("YouTube Music: a liked song's thumb is filled", liked.pressed === 'true' && /^M1 21h4V9H1v12z/.test(liked.d), liked);
    check("... and YouTube Music's own Like shows it too", JSON.stringify(liked.own) === JSON.stringify(['1', 'true']), liked);
    check('... as a filled thumb in its text colour, no blue', liked.ownFilled === 'M1 21h4V9H1v12z' && liked.ownFillColour === liked.ownText && !liked.blue, liked);

    // YouTube Music's own Like, should a layout show it: the app's as well; its Dislike is hidden.
    await sleep(650);
    await page.click('#ytmLikeIcon');
    await sleep(100);
    check("YouTube Music: its own Like goes to the app", (await taps()).length === 2 && (await taps())[1].kind === 'like', await taps());
    check('... never to its sign-in prompt', (await page.evaluate(() => window.__ytmTaps)) === 0);
    check("YouTube Music's Dislike is hidden", (await page.evaluate(() => document.getElementById('ytmDislike').getClientRects().length)) === 0);

    // Autoplay moved on: the next song's own state at once (the address changed).
    await page.evaluate(() => { window.__likeStates = { abc123def45: 'like' }; history.replaceState(null, '', '/watch?v=nextSong001'); });
    const next = await page.evaluate(() => window.__streamShield.internals.musicLike());
    check("YouTube Music: another song shows its own state when the address changes", next.song === 'nextSong001' && next.pressed === 'false', next);
    // The player over another YouTube Music page (no song in the address): the song playing.
    await page.evaluate(() => history.replaceState(null, '', '/explore'));
    await sleep(650);
    await page.click('#ss-music-like');
    await sleep(100);
    check('... and a tap with no song in the address likes the song playing', (await taps())[2] && (await taps())[2].videoId === 'abc123def45', await taps());
    // A song whose player response the page has not seen: only its id (the app fills the row from its state report).
    await page.evaluate(() => history.replaceState(null, '', '/watch?v=nextSong001'));
    await sleep(650);
    await page.click('#ss-music-like');
    await sleep(100);
    check('... a song without details sends only its id', JSON.stringify((await taps())[3]) === JSON.stringify({ videoId: 'nextSong001', kind: 'like' }), await taps());

    // "Add to liked songs" leaves YouTube Music's menus (by its icons: the words are the account's language).
    const menus = await page.evaluate(async () => {
        const items = (m) => m.menuRenderer.items.map((i) => Object.keys(i)[0] + ':' +
            ((i.menuNavigationItemRenderer || i.menuServiceItemRenderer || {}).icon || (i.toggleMenuServiceItemRenderer || {}).defaultIcon || {}).iconType);
        const fetched = await (await fetch('/youtubei/v1/next?kind=music-menu')).json();
        const queue = fetched.contents.singleColumnMusicWatchNextResultsRenderer.tabbedRenderer.watchNextTabbedResultsRenderer.tabs[0]
            .tabRenderer.content.musicQueueRenderer.content.playlistPanelRenderer.contents;
        const text = await (await fetch('/youtubei/v1/next?kind=music-menu')).text();
        const parsed = JSON.parse(text);
        const saveOf = (m) => (m.menuRenderer.items.find((i) => i.menuNavigationItemRenderer && i.menuNavigationItemRenderer.icon.iconType === 'ADD_TO_PLAYLIST') || {})
            .menuNavigationItemRenderer.ssSong;
        return { first: items(queue[0].playlistPanelVideoRenderer.menu),
            wrapped: items(queue[1].playlistPanelVideoWrapperRenderer.primaryRenderer.playlistPanelVideoRenderer.menu),
            overlay: items(fetched.playerOverlays.playerOverlayRenderer.actions[0]),
            parsed: items(parsed.playerOverlays.playerOverlayRenderer.actions[0]),
            dropped: window.__streamShield.internals.musicLike().menuItemsDropped,
            save: window.__streamShield.internals.musicSave(),
            songs: { wrapped: saveOf(queue[1].playlistPanelVideoWrapperRenderer.primaryRenderer.playlistPanelVideoRenderer.menu),
                overlay: saveOf(fetched.playerOverlays.playerOverlayRenderer.actions[0]),
                row: saveOf(fetched.results.musicShelfRenderer.contents[0].musicResponsiveListItemRenderer.menu) } };
    });
    const expected = ['menuNavigationItemRenderer:MIX', 'menuServiceItemRenderer:QUEUE_PLAY_NEXT', 'toggleMenuServiceItemRenderer:LIBRARY_ADD',
        'menuNavigationItemRenderer:ADD_TO_PLAYLIST', 'menuNavigationItemRenderer:ARTIST'];
    check('YouTube Music: "Add to liked songs" and "Report" (it only asks to sign in) leave the song menus, the rest stay',
        JSON.stringify(menus.first) === JSON.stringify(expected) && JSON.stringify(menus.wrapped) === JSON.stringify(expected), menus);
    check('... also a toggled one ("Remove from liked songs"), and in answers read as text', JSON.stringify(menus.overlay) === JSON.stringify(expected) &&
        JSON.stringify(menus.parsed) === JSON.stringify(expected) && menus.dropped === 8 && menus.save.reportsDropped === 8, menus);
    const w = menus.songs.wrapped || {};
    check('YouTube Music: a queue song\'s "Save to playlist" knows its song (id, title, artist, channel, length from its row)',
        w.id === 'nextSong001' && w.title === 'Song nextSong001' && w.artist === 'Artist nextSong001' && w.channelId === 'UCartist0000000000000007' &&
            w.dur === 201, menus.songs);
    const rowSong = menus.songs.row || {};
    check('... a search row\'s (title, linked artist and length from its columns)', rowSong.id === 'rowSong0001' && rowSong.title === 'Row song' &&
        rowSong.artist === 'Row Artist' && rowSong.channelId === 'UCrowartist0000000000001' && rowSong.dur === 165, menus.songs);
    const ov = menus.songs.overlay || {};
    check("... the song screen's own ⋮ (no row): the song's id, and the artist's channel from Go to artist", ov.id === 'abc123def45' &&
        ov.title === '' && ov.channelId === 'UCartist0000000000000009', menus.songs);

    // Up next's "Save" chip only asks to sign in: it leaves the queue header, found by its endpoint (any language).
    const header = await page.evaluate(async () => {
        const headerOf = (a) => a.contents.singleColumnMusicWatchNextResultsRenderer.tabbedRenderer.watchNextTabbedResultsRenderer.tabs[0]
            .tabRenderer.content.musicQueueRenderer.header.musicQueueHeaderRenderer;
        const fetched = headerOf(await (await fetch('/youtubei/v1/next?kind=music-queue-save')).json());
        const parsed = headerOf(JSON.parse(await (await fetch('/youtubei/v1/next?kind=music-queue-save')).text()));
        return { fetched: fetched.buttons.map((b) => b.chipCloudChipRenderer.uniqueId), parsed: parsed.buttons.map((b) => b.chipCloudChipRenderer.uniqueId),
            subtitle: fetched.subtitle.runs[0].text, dropped: window.__streamShield.internals.musicSave().queueSaveChipsDropped };
    });
    check('YouTube Music: Up next\'s "Save" chip (it only asks to sign in) leaves the queue header, a chip that does not ask stays',
        JSON.stringify(header.fetched) === '["Other"]' && JSON.stringify(header.parsed) === '["Other"]' && header.subtitle === 'SS Test Mix' &&
            header.dropped === 2, header);
    await context.close();
}
// YouTube Music's popup menu for [items] (an answer's menu items): elements whose data is the
// item's renderer, in a tp-yt-iron-dropdown, as YouTube Music draws its menus. Taps that reach
// YouTube Music's own handlers are counted (its sign-in prompt).
async function addMusicPopup(page, kind = 'music-menu') {
    return page.evaluate(async (k) => {
        const answer = await (await fetch('/youtubei/v1/next?kind=' + k)).json();
        const queue = answer.contents.singleColumnMusicWatchNextResultsRenderer.tabbedRenderer.watchNextTabbedResultsRenderer.tabs[0]
            .tabRenderer.content.musicQueueRenderer.content.playlistPanelRenderer.contents;
        const items = queue[1].playlistPanelVideoWrapperRenderer.primaryRenderer.playlistPanelVideoRenderer.menu.menuRenderer.items;
        const dropdown = document.createElement('tp-yt-iron-dropdown');
        window.__closed = 0;
        window.__ytmTaps = 0;
        dropdown.close = () => { window.__closed++; };
        const list = document.createElement('tp-yt-paper-listbox');
        dropdown.appendChild(list);
        document.body.appendChild(dropdown);
        for (const it of items) {
            const key = Object.keys(it)[0];
            const r = it[key];
            const tag = key === 'menuServiceItemRenderer' ? 'ytmusic-menu-service-item-renderer'
                : key === 'menuNavigationItemRenderer' ? 'ytmusic-menu-navigation-item-renderer' : 'ytmusic-toggle-menu-service-item-renderer';
            const el = document.createElement(tag);
            el.data = r;
            el.id = 'item_' + ((r.icon || r.defaultIcon || {}).iconType || 'x');
            el.innerHTML = '<div class="text">' + ((r.text || r.defaultText).runs[0].text) + '</div>';
            list.appendChild(el);
        }
        document.addEventListener('click', (e) => { if (e.target.closest('tp-yt-iron-dropdown')) window.__ytmTaps++; });
        return items.length;
    }, kind);
}
{
    // "Save to playlist" in YouTube Music's menus asks to sign in: the app's playlist sheet instead.
    const { context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45');
    await addMusicPopup(page);
    const saves = () => page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'saveVideo').map((e) => JSON.parse(e[1])));
    await page.click('#item_ADD_TO_PLAYLIST .text');
    await sleep(100);
    let saved = await saves();
    check('YouTube Music: Save to playlist opens the app\'s sheet for that song (onSaveVideo with the song)', saved.length === 1 &&
        saved[0].id === 'nextSong001' && saved[0].title === 'Song nextSong001' && saved[0].artist === 'Artist nextSong001' && saved[0].dur === 201, saved);
    check("... YouTube Music's own handlers never see the tap, and its menu closes", (await page.evaluate(() => [window.__ytmTaps, window.__closed])).join() === '0,1',
        await page.evaluate(() => [window.__ytmTaps, window.__closed]));
    await page.click('#item_MIX .text');
    await sleep(100);
    check('... the menu\'s other items still reach YouTube Music', (await page.evaluate(() => window.__ytmTaps)) === 1);
    // YouTube Music copied the item without the app's mark: the song from the menu's Play next item.
    await sleep(650);
    await page.evaluate(() => {
        const el = document.getElementById('item_ADD_TO_PLAYLIST');
        const copy = JSON.parse(JSON.stringify(el.data));
        delete copy.ssSong;
        el.data = copy;
    });
    await page.click('#item_ADD_TO_PLAYLIST .text');
    await sleep(100);
    saved = await saves();
    check('... an item without the mark: the song from its menu\'s other items', saved.length === 2 && saved[1].id === 'nextSong001' &&
        saved[1].channelId === 'UCartist0000000000000009', saved);
    // An album's Save (no single song in the menu): left to YouTube Music.
    await sleep(650);
    await page.evaluate(() => {
        const items = document.querySelectorAll('tp-yt-paper-listbox > *');
        items.forEach((el) => {
            if (el.id === 'item_ADD_TO_PLAYLIST') { const d = JSON.parse(JSON.stringify(el.data)); delete d.ssSong; el.data = d; }
            if (el.id === 'item_QUEUE_PLAY_NEXT') el.data = { icon: { iconType: 'QUEUE_PLAY_NEXT' }, serviceEndpoint: { queueAddEndpoint: { queueTarget: { playlistId: 'OLAK5uy_album' } } } };
            if (el.id === 'item_MIX') el.data = { icon: { iconType: 'MIX' }, navigationEndpoint: { watchPlaylistEndpoint: { playlistId: 'RDAMPLOLAK5uy_album' } } };
        });
    });
    await page.click('#item_ADD_TO_PLAYLIST .text');
    await sleep(100);
    check('... an album\'s Save to playlist (no song in its menu) is left to YouTube Music', (await saves()).length === 2 &&
        (await page.evaluate(() => window.__ytmTaps)) === 2);
    await context.close();
}
{
    // m.youtube.com: no such takeover.
    const { context, page } = await openWatchPage();
    await addMusicPopup(page);
    await page.click('#item_ADD_TO_PLAYLIST .text');
    await sleep(100);
    check('m.youtube: Save to playlist items are left alone', (await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'saveVideo').length)) === 0 &&
        (await page.evaluate(() => window.__ytmTaps)) === 1);
    check('m.youtube: musicQueueAdd says no', (await page.evaluate(() => window.__streamShield.musicQueueAdd(JSON.stringify({ ids: ['song0000001'] })))) === 'no');
    await context.close();
}
{
    // The app's songs into YouTube Music's own queue: a hidden ytmusic-menu-service-item-renderer
    // with a queueAddEndpoint, clicked (YouTube Music's own Play next / Add to queue).
    const { context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45');
    const add = (req) => page.evaluate((j) => window.__streamShield.musicQueueAdd(j), JSON.stringify(req));
    check('YouTube Music not there yet: musicQueueAdd says no (the app plays the songs)', (await add({ ids: ['song0000001'], at: 'next' })) === 'no');
    await page.evaluate(() => {
        window.__queue = [{ playlistPanelVideoRenderer: { videoId: 'abc123def45' } }];
        window.__adds = [];
        window.__navs = [];
        const app = document.createElement('ytmusic-app');
        app.getState = () => ({ queue: { items: window.__queue } });
        app.addEventListener('yt-navigate', (e) => window.__navs.push(e.detail.endpoint));
        document.body.appendChild(app);
        // YouTube Music's menu item: its click runs handleQueueAddEndpoint (here: the queue grows).
        customElements.define('ytmusic-menu-service-item-renderer', class extends HTMLElement {
            connectedCallback() {
                this.addEventListener('click', () => {
                    const qa = this.data.serviceEndpoint.queueAddEndpoint;
                    window.__adds.push(JSON.parse(JSON.stringify(qa)));
                    if (window.__refuse) return;
                    const songs = (qa.queueTargets || [qa.queueTarget]).map((t) => ({ playlistPanelVideoRenderer: { videoId: t.videoId } }));
                    const put = () => {
                        if (qa.queueInsertPosition === 'INSERT_AT_END') window.__queue.push(...songs);
                        else window.__queue.splice(1, 0, ...songs);
                    };
                    // get_queue taking a while (window.__delay ms).
                    if (window.__delay) setTimeout(put, window.__delay); else put();
                });
            }
        });
        window.__streamShield.internals.setQueueTimes(150, 300, 30);
    });
    const adds = () => page.evaluate(() => window.__adds.slice());
    let r = await add({ ids: ['song0000001', 'song0000002'], at: 'next' });
    await sleep(50);
    let a = await adds();
    check('Play next of two songs: YouTube Music\'s queueAddEndpoint with both, after the song playing', r === 'ok' && a.length === 1 &&
        JSON.stringify(a[0].queueTargets) === JSON.stringify([{ videoId: 'song0000001' }, { videoId: 'song0000002' }]) &&
        a[0].queueInsertPosition === 'INSERT_AFTER_CURRENT_VIDEO', a);
    r = await add({ ids: ['song0000003'], at: 'end' });
    await sleep(150);
    a = await adds();
    check("Add to queue of one song: YouTube Music's own one-song shape (queueTarget with onEmptyQueue), at the end", r === 'ok' &&
        a[1].queueTarget.videoId === 'song0000003' && a[1].queueTarget.onEmptyQueue.watchEndpoint.videoId === 'song0000003' &&
        a[1].queueInsertPosition === 'INSERT_AT_END', a);
    await sleep(400);
    let q = await page.evaluate(() => window.__streamShield.internals.musicQueue());
    check('... the queue grew as asked, and the hidden item is gone', q.queue.join() === 'abc123def45,song0000001,song0000002,song0000003' &&
        q.stats.added === 2 && (await page.evaluate(() => document.querySelectorAll('[data-ss-queue-add]').length)) === 0, q);
    // The rest of a long list: only once its first song plays here with its queue (an add sent
    // right after an open is wiped when the open's queue arrives), and a moment after.
    r = await add({ ids: ['song0000004'], at: 'end', after: 'nextSong001' });
    await sleep(300);
    const waiting = (await adds()).length;
    await page.evaluate(() => history.replaceState(null, '', '/watch?v=nextSong001'));
    await sleep(300);
    const noQueueYet = (await adds()).length;
    await page.evaluate(() => window.__queue.push({ playlistPanelVideoRenderer: { videoId: 'nextSong001' } }));
    await sleep(80);
    const settling = (await adds()).length;
    await sleep(900);
    a = await adds();
    check('songs for after an open wait until that song plays with its queue, then a moment', r === 'ok' && waiting === 2 && noQueueYet === 2 &&
        settling === 2 && a.length === 3 && a[2].queueTarget.videoId === 'song0000004', { waiting, noQueueYet, settling, a });
    // Requests are done one at a time, in order: the second is clicked only once the first is in.
    await page.evaluate(() => { window.__delay = 200; });
    const before = (await adds()).length;
    await add({ ids: ['song0000006'], at: 'end' });
    await add({ ids: ['song0000007'], at: 'end' });
    await sleep(100);
    const firstOnly = (await adds()).length - before;
    await sleep(500);
    a = await adds();
    q = await page.evaluate(() => window.__streamShield.internals.musicQueue());
    check('two adds in a row: one at a time, in order (the second waits until the first is in)', firstOnly === 1 && a.length - before === 2 &&
        q.queue.slice(-2).join() === 'song0000006,song0000007', { firstOnly, a, q });
    await page.evaluate(() => { window.__delay = 0; });
    // The rest of a long list that waits for its song does not hold back a Play next, and a new
    // Play's rest replaces an older one that still waits.
    const n0 = (await adds()).length;
    await add({ ids: ['song0000008'], at: 'end', after: 'notYet00001' });
    await add({ ids: ['song0000009'], at: 'next' });
    await sleep(150);
    const notHeld = (await adds()).slice(n0);
    await add({ ids: ['song0000010'], at: 'end', after: 'notYet00002' });
    q = await page.evaluate(() => window.__streamShield.internals.musicQueue());
    check('a waiting rest does not hold back Play next; a newer rest replaces it', notHeld.length === 1 && notHeld[0].queueTarget.videoId === 'song0000009' &&
        q.requests === 1 && q.pending === 1 && q.stats.replaced === 1, { notHeld, q });
    // Not taken (the queue did not grow; get_queue answers 404 when one song is unknown): the app
    // is told, and the song playing goes on (nothing opens over it).
    await page.evaluate(() => { window.__refuse = true; window.__bridgeLog.length = 0; });
    await add({ ids: ['song0000005', 'song0000011'], at: 'next', openIfEmpty: true });
    await add({ ids: [], at: 'next' }).then((x) => check('no songs: no', x === 'no', x));
    await sleep(500);
    let navs = await page.evaluate(() => window.__navs.slice());
    let failed = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'musicQueueFailed').map((e) => e[1]));
    q = await page.evaluate(() => window.__streamShield.internals.musicQueue());
    check('... not added to a queue that plays: reported, nothing opens over the song playing', navs.length === 0 && failed.length === 1 &&
        failed[0].n === 2 && failed[0].rest === false && q.stats.failed === 1, { navs, failed, q });
    // On an empty queue (YouTube Music opens the song itself when the add works there), a failed
    // add opens the first song instead.
    await page.evaluate(() => { window.__queue.length = 0; window.__bridgeLog.length = 0; });
    await add({ ids: ['song0000005'], at: 'next', openIfEmpty: true });
    await sleep(500);
    navs = await page.evaluate(() => window.__navs.slice());
    failed = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'musicQueueFailed'));
    check('... not added to an empty queue: the song opens instead', navs.length === 1 && navs[0].watchEndpoint.videoId === 'song0000005' && failed.length === 0, { navs, failed });
    await context.close();
}
{
    // A layout without the song screen's row (a wide window, a tablet) that draws YouTube Music's
    // own thumbs, and m.youtube's like / dislike components, which YouTube Music's answers carry.
    const { context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45');
    await page.evaluate(() => {
        window.__ytmTaps = 0;
        const bar = document.createElement('ytmusic-player-bar');
        bar.innerHTML = '<div class="middle-controls-buttons"><ytmusic-like-button-renderer like-status="INDIFFERENT">' +
            '<yt-button-shape id="button-shape-like"><button id="ytmLike" aria-pressed="false" aria-label="Like">L</button></yt-button-shape>' +
            '<yt-button-shape id="button-shape-dislike"><button id="ytmDislike" aria-pressed="false" aria-label="Dislike">D</button></yt-button-shape>' +
            '</ytmusic-like-button-renderer></div>';
        const pp = document.createElement('ytmusic-player-page');
        pp.innerHTML = '<segmented-like-dislike-button-view-model><like-button-view-model><button id="vmLike" aria-pressed="false">56M</button>' +
            '</like-button-view-model><dislike-button-view-model><button id="vmDislike">D</button></dislike-button-view-model></segmented-like-dislike-button-view-model>';
        document.body.append(pp, bar);
        document.addEventListener('click', (e) => { if (e.target.closest('ytmusic-player-page, ytmusic-player-bar')) window.__ytmTaps++; });
    });
    await page.evaluate(() => { window.__likeStates = { abc123def45: 'like' }; window.__streamShield.refreshLikeButtons(); });
    const shown = await page.evaluate(() => ({
        thumb: !!document.getElementById('ss-music-like'),
        dislikes: [document.getElementById('ytmDislike').getClientRects().length, document.getElementById('vmDislike').getClientRects().length],
        own: [document.getElementById('ytmLike').getAttribute('aria-pressed'), document.getElementById('vmLike').getAttribute('aria-pressed')]
    }));
    check('YouTube Music without the song screen: its Dislikes are still hidden', JSON.stringify(shown.dislikes) === '[0,0]', shown);
    check("... its Likes show the app's like (no thumb of the app's without the row)", !shown.thumb && JSON.stringify(shown.own) === '["true","true"]', shown);
    await page.click('#vmLike');
    await sleep(100);
    const tapped = await page.evaluate(() => ({ taps: window.__bridgeLog.filter((e) => e[0] === 'likeTap').map((e) => e[1].videoId + ':' + e[1].kind),
        ytm: window.__ytmTaps }));
    check("... and m.youtube's Like component goes to the app, never to a sign-in prompt", JSON.stringify(tapped.taps) === '["abc123def45:like"]' &&
        tapped.ytm === 0, tapped);
    await context.close();
}
{
    // m.youtube.com is unchanged: no thumb of the song screen's, the same menus.
    const { context, page } = await openWatchPage();
    await addMusicSongScreen(page);
    await page.evaluate(() => window.__streamShield.refreshLikeButtons());
    const left = await page.evaluate(async () => {
        const answer = await (await fetch('/youtubei/v1/next?kind=music-menu')).json();
        return { thumb: !!document.getElementById('ss-music-like'), items: answer.playerOverlays.playerOverlayRenderer.actions[0].menuRenderer.items.length,
            dislike: document.getElementById('ytmDislike').getClientRects().length };
    });
    check('m.youtube: no song-screen thumb, its menus keep every item', !left.thumb && left.items === 7 && left.dislike === 1, left);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Pull-down gesture');
async function drag(page, selector, dx, dy, steps = 8, keep = false) {
    await page.evaluate(({ selector, dx, dy, steps }) => {
        const el = document.querySelector(selector);
        const r = el.getBoundingClientRect();
        const x0 = r.left + Math.min(20, r.width / 2);
        const y0 = r.top + Math.min(10, r.height / 2);
        const touch = (x, y) => new Touch({ identifier: 1, target: el, clientX: x, clientY: y });
        const fire = (type, t) => el.dispatchEvent(new TouchEvent(type, {
            bubbles: true, cancelable: true, touches: t ? [t] : [], changedTouches: t ? [t] : [], targetTouches: t ? [t] : []
        }));
        fire('touchstart', touch(x0, y0));
        for (let i = 1; i <= steps; i++) fire('touchmove', touch(x0 + dx * i / steps, y0 + dy * i / steps));
        el.dispatchEvent(new TouchEvent('touchend', { bubbles: true, cancelable: true, touches: [], changedTouches: [touch(x0 + dx, y0 + dy)] }));
    }, { selector, dx, dy, steps });
    await sleep(80);
    return page.evaluate((keep) => {
        const ends = window.__bridgeLog.filter((e) => e[0] === 'pullEnd').map((e) => e[1]);
        if (!keep) window.__bridgeLog.length = 0;
        return ends;
    }, keep);
}
{
    const { context, page } = await openWatchPage({ pull: 'refresh' });
    let ends = await drag(page, '.slim-video-information-title', 0, 160);
    check('refresh: a pull from the top of the page is reported', ends.length === 1 && ends[0].mode === 'refresh' &&
        ends[0].distance > 120 && ends[0].cancelled === false, ends);
    ends = await drag(page, '.slim-video-information-title', 160, 20);
    check('refresh: a sideways drag is not a pull', ends.length === 0, ends);
    ends = await drag(page, '.slim-video-information-title', 0, -160);
    check('refresh: an upward drag is not a pull', ends.length === 0, ends);
    ends = await drag(page, 'video', 0, 160);
    check('refresh: a drag on the video is left to the player', ends.length === 0, ends);
    await page.evaluate(() => { document.body.style.minHeight = '4000px'; window.scrollTo(0, 300); });
    ends = await drag(page, '#realItem', 0, 160);
    check('refresh: not when the page is scrolled down', ends.length === 0, ends);
    await page.evaluate(() => window.__streamShield.setConfig({ pull: 'off' }));
    await page.evaluate(() => window.scrollTo(0, 0));
    ends = await drag(page, '.slim-video-information-title', 0, 160);
    check('off: nothing is reported', ends.length === 0, ends);
    await context.close();
}
{
    const { context, page } = await openWatchPage({ pull: 'minimize' });
    const ends = await drag(page, 'video', 0, 200);
    check('minimize: a pull on the video is reported', ends.length === 1 && ends[0].mode === 'minimize' && ends[0].distance > 150, ends);
    await page.evaluate(() => window.__streamShield.setConfig({ pip: true }));
    const inPip = await drag(page, 'video', 0, 200);
    check('minimize: never in picture-in-picture', inPip.length === 0, inPip);
    await context.close();
}
{
    // The app takes pulls on the video natively (PlayerDragLayout): the page reports none of
    // those. A pull from the top of the page below the video opens it full screen, upright: the
    // page tells the app, then presses YouTube's own full-screen button.
    const { context, page } = await openWatchPage({ pull: 'minimize', nativePull: true });
    let ends = await drag(page, 'video', 0, 200);
    check('native pull: a pull on the video is left to the app', ends.length === 0, ends);
    await page.evaluate(() => {
        const b = document.createElement('button');
        b.className = 'icon-button fullscreen-icon';
        b.addEventListener('click', () => window.__bridgeLog.push(['fullscreenClick']));
        document.body.appendChild(b);
    });
    const log = () => page.evaluate(() => {
        const l = window.__bridgeLog.map((e) => e[0]).filter((k) => k === 'upright' || k === 'fullscreenClick' || k === 'pullEnd');
        window.__bridgeLog.length = 0;
        return l;
    });
    await drag(page, '.slim-video-information-title', 0, 200, 8, true);
    let l = await log();
    check('below the video: upright full screen asked for, then YouTube\'s button pressed',
        l.join() === 'upright,fullscreenClick', l);
    await drag(page, '.slim-video-information-title', 0, 40, 8, true);
    l = await log();
    check('below the video: a short pull does nothing', l.length === 0, l);
    await page.evaluate(() => history.pushState({}, '', '/results?search_query=x'));
    await sleep(50);
    ends = await drag(page, '.slim-video-information-title', 0, 200, 8, true);
    l = await log();
    check('not a video page: a pull below is still a minimize pull', ends.length === 1 && ends[0].mode === 'minimize' && !l.includes('upright'), [ends, l]);
    await context.close();
}

{
    // The app takes a swipe below the video natively when the page agrees for the touch; then it
    // arms the page and sends one real tap, which the page keeps to itself and turns into a press
    // of YouTube's full-screen button.
    const { context, page } = await openWatchPage({ pull: 'minimize', nativePull: true }, undefined, '', { hasTouch: true });
    await page.evaluate(() => {
        const b = document.createElement('button');
        b.className = 'icon-button fullscreen-icon';
        // As YouTube's button: it asks for full screen, which the browser grants only inside a
        // user gesture it accepts (WebView 159 refused it inside the touchend).
        b.addEventListener('click', () => {
            window.__bridgeLog.push(['fullscreenClick']);
            document.documentElement.requestFullscreen().then(() => window.__bridgeLog.push(['fsGranted']),
                (err) => window.__bridgeLog.push(['fsRefused:' + err.message]));
        });
        document.body.appendChild(b);
        ['touchstart', 'touchend', 'pointerdown', 'pointerup', 'click'].forEach((t) =>
            document.addEventListener(t, (e) => { if (e.isTrusted) window.__bridgeLog.push(['pageSaw', t]); }));
    });
    const log = (keys) => page.evaluate((keys) => {
        const l = window.__bridgeLog.map((e) => e[0] === 'pageSaw' ? 'pageSaw:' + e[1] : e[0]).filter((k) => keys.some((x) => k.startsWith(x)));
        window.__bridgeLog.length = 0;
        return l;
    }, keys);
    await drag(page, '.slim-video-information-title', 0, 200, 8, true);
    let l = await log(['uprightCandidate']);
    check('a touch below the video tells the app it may take the swipe', l[0] === 'uprightCandidate', l);
    await drag(page, 'video', 0, 200, 8, true);
    l = await log(['uprightCandidate']);
    check('a touch on the video does not', l.length === 0, l);
    // The page's own pull below the video (its fallback) may have gone full screen here (desktop
    // Chromium allows it from a touchend): out of it before the app's way is tried.
    await page.evaluate(() => document.fullscreenElement && document.exitFullscreen());
    await sleep(150);
    await log([]);
    const armed = await page.evaluate(() => window.__streamShield.armUprightFullscreen());
    const box = await page.evaluate(() => { const r = document.querySelector('video').getBoundingClientRect(); return { x: r.left + 20, y: r.top + 20 }; });
    await page.touchscreen.tap(box.x, box.y);
    await sleep(300);
    l = await log(['upright', 'fullscreenClick', 'pageSaw', 'fs']);
    check('armed: the next tap presses the full-screen button, and the page sees none of it',
        armed === true && l.filter((k) => !k.startsWith('fs')).join() === 'upright,fullscreenClick', [armed, l]);
    check('the browser grants that full screen (pressed from the tap\'s click, not its touchend)', l.includes('fsGranted'), l);
    await page.evaluate(() => document.fullscreenElement && document.exitFullscreen());
    await sleep(150);
    await page.touchscreen.tap(box.x, box.y);
    await sleep(150);
    l = await log(['upright', 'fullscreenClick', 'pageSaw']);
    check('only one tap: the next one is the page\'s again', !l.includes('fullscreenClick') && l.includes('pageSaw:touchstart'), l);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Browse page fade');
{
    const { context, page } = await openWatchPage({ role: 'browse' });
    await page.evaluate(() => window.dispatchEvent(new Event('state-navigatestart')));
    const fading = await page.evaluate(() => document.documentElement.classList.contains('ss-nav'));
    await page.evaluate(() => history.pushState({}, '', '/results?search_query=x'));
    await sleep(200);
    const done = await page.evaluate(() => document.documentElement.classList.contains('ss-nav'));
    check('the page fades while YouTube navigates, and comes back', fading === true && done === false, [fading, done]);
    await context.close();
}
{
    const { context, page } = await openWatchPage();
    await page.evaluate(() => window.dispatchEvent(new Event('state-navigatestart')));
    const fading = await page.evaluate(() => document.documentElement.classList.contains('ss-nav'));
    check('the player page never fades', fading === false);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Resume after reload (YouTube Music)');
{
    const { context, page } = await openWatchPage();
    await page.evaluate(() => {
        document.getElementById('movie_player').loadVideoById = function (args) {
            window.__loaded = args;
            const v = document.querySelector('video');
            v.currentTime = args.startSeconds;
            v.play();
        };
        window.__streamShield.resumeMusic('abc123def45', 6);
    });
    await sleep(900);
    const r = await page.evaluate(() => ({
        log: window.__bridgeLog.filter((e) => e[0] === 'resume').map((e) => e[1]),
        loaded: window.__loaded,
        t: document.querySelector('video').currentTime
    }));
    check("resumeMusic plays the song through the player's API", r.log[0] === 'ok' && r.loaded.videoId === 'abc123def45' && r.t >= 5.5, r);
    await page.evaluate(() => { document.querySelector('video').pause(); window.__streamShield.seekWhenReady('abc123def45', 12); });
    await sleep(200);
    const t = await page.evaluate(() => document.querySelector('video').currentTime);
    check('seekWhenReady seeks once the video is there', Math.abs(t - 12) < 0.6, t);
    // That video has played: sought at once and done (a "Continue" on a video still loaded), so
    // a move after it is not undone when it plays.
    const moved = await page.evaluate(async () => {
        const v = document.querySelector('video');
        v.currentTime = 5;
        await v.play();
        await new Promise((r) => setTimeout(r, 300));
        v.pause();
        return v.currentTime;
    });
    check('a seek on a video that played is made once', moved > 4.5 && moved < 7, moved);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('A seek made before the video first played is made again if its start moves it');
{
    const { context, page } = await openWatchPage();
    // The page holds a video that has not played yet (YouTube still holding its data back, or a
    // page just loaded at another &t=): the app's seekWhenReady seeks it, then YouTube's own start
    // puts it where its address says.
    const r = await page.evaluate(async () => {
        const v = document.querySelector('video');
        const wait = (ms) => new Promise((res) => setTimeout(res, ms));
        const playedBefore = v.played.length;
        window.__streamShield.seekWhenReady('abc123def45', 12);
        await wait(100);
        const sought = v.currentTime;
        v.currentTime = 4;                  // YouTube's own start
        await wait(1800);                   // a heartbeat passes
        const beforePlay = v.currentTime;
        await v.play();
        await wait(400);
        const started = v.currentTime;
        v.pause();
        // Made again once only: a later move stays.
        v.currentTime = 2;
        await v.play();
        await wait(300);
        v.pause();
        return { playedBefore, sought, beforePlay, started, later: v.currentTime };
    });
    check('sought before it played', r.playedBefore === 0 && Math.abs(r.sought - 12) < 0.6, r);
    check('not sought again while it waits to play (no seek per heartbeat)', Math.abs(r.beforePlay - 4) < 0.3, r);
    check('sought again when it starts more than 3 s away', r.started > 11.5 && r.started < 14, r);
    check('then done: a later move is not undone', r.later > 1.5 && r.later < 4, r);
    // Starting close to the point asked for (within 3 s) is left alone.
    const near = await page.evaluate(async () => {
        const v = document.querySelector('video');
        const wait = (ms) => new Promise((res) => setTimeout(res, ms));
        v.src = v.currentSrc;               // another load: nothing played again
        await new Promise((res) => v.addEventListener('loadedmetadata', res, { once: true }));
        const playedBefore = v.played.length;
        window.__streamShield.seekWhenReady('abc123def45', 20);
        await wait(100);
        v.currentTime = 18.5;
        await v.play();
        await wait(300);
        v.pause();
        return { playedBefore, t: v.currentTime };
    });
    check('a start within 3 s of the point asked for is left alone', near.playedBefore === 0 && near.t > 18.4 && near.t < 19.5, near);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Downloaded songs playing instead: the page is held silent');
{
    const { context, page } = await openWatchPage({ hold: true }, 'https://music.youtube.com/watch?v=abc123def45');
    // YouTube Music's own code starting playback (no tap): through CDP without a user gesture, as
    // Playwright's evaluate counts as one.
    const cdp = await context.newCDPSession(page);
    await page.evaluate(() => document.querySelector('video').pause());
    await sleep(5200);   // the evaluate's activation lasts 5 s
    const self = await cdp.send('Runtime.evaluate', {
        expression: `(async () => { const v = document.querySelector('video');
            const r = await v.play().then(() => 'played', (e) => 'refused:' + e.name);
            return JSON.stringify({ r, paused: v.paused, active: navigator.userActivation.isActive, held: window.__streamShield.internals.hold() }); })()`,
        awaitPromise: true, returnByValue: true, userGesture: false
    });
    const held = JSON.parse(self.result.value);
    check('held: the page cannot start playing by itself', held.r === 'refused:NotAllowedError' && held.paused && held.held.refused === 1, held);
    // A real tap on the page still plays.
    const tapped = await page.evaluate(async () => {
        const v = document.querySelector('video');
        const r = await v.play().then(() => 'played', (e) => 'refused:' + e.name);
        return { r, active: navigator.userActivation.isActive };
    });
    check('held: a tap on the page still plays', tapped.r === 'played', tapped);
    // Holding again (downloads took over) pauses what plays.
    await page.evaluate(() => window.__streamShield.setConfig({ hold: false }));
    await page.evaluate(() => window.__streamShield.setConfig({ hold: true }));
    await sleep(200);
    check('holding pauses what still plays', await page.evaluate(() => document.querySelector('video').paused));
    // The app's play command (YouTube Music is the player again) clears the hold and plays.
    await sleep(5200);
    await cdp.send('Runtime.evaluate', { expression: 'window.__streamShield.play()', userGesture: false });
    await page.waitForFunction(() => !document.querySelector('video').paused, null, { timeout: 3000 }).catch(() => {});
    const back = await page.evaluate(() => ({ paused: document.querySelector('video').paused, held: window.__streamShield.internals.hold() }));
    check("the app's play command clears the hold and plays", !back.paused && !back.held.hold, back);
    await context.close();

    // Not held (the default): the page plays by itself as before.
    const free = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45');
    const fcdp = await free.context.newCDPSession(free.page);
    await free.page.evaluate(() => document.querySelector('video').pause());
    await sleep(5200);
    const r = await fcdp.send('Runtime.evaluate', {
        expression: `document.querySelector('video').play().then(() => 'played', (e) => 'refused:' + e.name)`,
        awaitPromise: true, returnByValue: true, userGesture: false
    });
    check('not held: the page plays by itself', r.result.value === 'played', r.result.value);
    await free.context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('YouTube Music: the song in the player bar under a search page is the one reported');
{
    // YouTube Music's search (album, artist, home) page shows while the song plays in its player
    // bar: no id in the address. The state names the song its player holds, also at the song's
    // end and after YouTube Music moved on to a song whose data never comes (no connection), so
    // the app can let downloaded songs stand in.
    const { context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45');
    const stateNow = async () => {
        await page.evaluate(() => window.__streamShield.reportState());
        return lastState(page);
    };
    await page.evaluate(async () => {
        window.__playerId = 'abc123def45';
        document.getElementById('movie_player').getVideoData = () => ({ video_id: window.__playerId });
        history.pushState({}, '', '/search?q=abba');
        await document.querySelector('video').play();
    });
    await sleep(300);
    let s = await stateNow();
    check('search page, song playing: the song is named', s.videoId === 'abc123def45' && s.playing === true && s.url.includes('/search'), s);
    await page.evaluate(async () => {
        const v = document.querySelector('video');
        v.currentTime = v.duration - 0.2;
        await v.play();
    });
    await page.waitForFunction(() => document.querySelector('video').ended, null, { timeout: 5000 });
    s = await stateNow();
    check('search page, song ended: still named, as ended (was blank)', s.videoId === 'abc123def45' && s.ended === true && s.playing === false, s);
    // YouTube Music moves on offline: its player takes the next id, the song's data never comes.
    await page.evaluate(() => {
        window.__playerId = 'nextSong001';
        const v = document.querySelector('video');
        v.removeAttribute('src');
        v.load();
    });
    s = await stateNow();
    check('search page, moved on without data: the next song is named, not started, no length',
        s.videoId === 'nextSong001' && s.pos === 0 && s.ended === false && s.playing === false && s.lengthSec === 0, s);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Held: YouTube Music stays on its song, a real tap ends the hold');
{
    // YouTube Music's queue store (its queue service's `store`, a Redux store) and player API,
    // as the live site has them (2026-12-26).
    const addYtm = (page) => page.evaluate(() => {
        window.__queueLog = [];
        const store = { dispatch(a) { window.__queueLog.push(a.type); return a; }, getState() { return {}; } };
        const app = document.createElement('ytmusic-app');
        app.inst = { queue: { store } };
        document.body.appendChild(app);
        window.__ytmStore = store;
        window.__apiPauses = 0;
        document.getElementById('movie_player').pauseVideo = function () { window.__apiPauses++; document.querySelector('video').pause(); };
        const bar = document.createElement('ytmusic-player-bar');
        const button = (id, left, label) => {
            const b = document.createElement('button');
            b.id = id;
            if (label) b.setAttribute('aria-label', label);
            b.style.cssText = 'position:fixed;top:0;left:' + left + 'px;width:60px;height:60px;z-index:9999';
            b.textContent = id;
            return b;
        };
        bar.appendChild(button('play-pause-button', 0, 'Play'));
        document.body.appendChild(bar);
        document.body.appendChild(button('notPlay', 100));
    });
    const queueMoves = (page) => page.evaluate(() => {
        window.__queueLog = [];
        window.__ytmStore.dispatch({ type: 'SHIFT_AUTOPLAY_ITEMS', payload: [] });
        window.__ytmStore.dispatch({ type: 'SET_INDEX', payload: 3 });
        window.__ytmStore.dispatch({ type: 'SET_IS_PLAYING', payload: false });
        return window.__queueLog.slice();
    });

    let { context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45');
    await addYtm(page);
    check('not held: YouTube Music\'s queue moves on as usual', (await queueMoves(page)).join() === 'SHIFT_AUTOPLAY_ITEMS,SET_INDEX,SET_IS_PLAYING');
    await page.evaluate(() => document.querySelector('video').play());
    await page.evaluate(() => window.__streamShield.setConfig({ hold: true }));
    const moved = await queueMoves(page);
    const held = await page.evaluate(() => ({ h: window.__streamShield.internals.hold(), paused: document.querySelector('video').paused, api: window.__apiPauses }));
    check('held: YouTube Music\'s queue does not move on (its next song and index changes are dropped)',
        moved.join() === 'SET_IS_PLAYING' && held.h.queueRefused === 2 && held.h.queueGuard, { moved, held });
    check('held: paused through the player API, and the song it was on is remembered',
        held.paused && held.api === 1 && held.h.song === 'abc123def45', held);

    // Taps that are not on something that plays, or clicks made by script, leave the hold.
    await page.click('#notPlay');
    await page.evaluate(() => document.getElementById('play-pause-button').click());
    check('held: another tap, or a click made by script, keeps the hold', (await page.evaluate(() => window.__streamShield.internals.hold())).hold === true);
    // A real tap on the play button: the hold goes before YouTube Music's handler runs.
    const atTap = page.evaluate(() => new Promise((resolve) => {
        document.getElementById('play-pause-button').addEventListener('pointerup',
            () => resolve(window.__streamShield.getConfig().hold), { once: true });
    }));
    await page.click('#play-pause-button');
    const holdAtHandler = await atTap;
    const after = await page.evaluate(() => window.__streamShield.internals.hold());
    check('held: a real tap on the play button ends the hold (already in the page\'s own handler)',
        holdAtHandler === false && after.hold === false && after.tapCleared === 1, { holdAtHandler, after });
    check('... and YouTube Music\'s queue moves again (its own Next, a tapped song)', (await queueMoves(page)).join() === 'SHIFT_AUTOPLAY_ITEMS,SET_INDEX,SET_IS_PLAYING');
    await context.close();

    // Screen off: the page's own move to the next song at a song's end waits while held.
    const endHidden = async (hold) => {
        const opened = await openWatchPage({ appVisible: false, hold }, 'https://music.youtube.com/watch?v=abc123def45');
        await opened.page.evaluate(async () => {
            window.__streamShield.internals.setAdvanceDelays(300, 800);
            const v = document.querySelector('video');
            v.currentTime = v.duration - 0.3;
            await v.play();
        });
        await opened.page.waitForFunction(() => document.querySelector('video').ended, null, { timeout: 5000 });
        await sleep(1500);
        const calls = await opened.page.evaluate(() => window.__nextCalls);
        await opened.context.close();
        return calls;
    };
    const freeCalls = await endHidden(false);
    const heldCalls = await endHidden(true);
    check('screen off, held: the page does not move on to the next song by itself', freeCalls === 1 && heldCalls === 0, { freeCalls, heldCalls });

    // A song that failed while held (unstarted, no media): the app's open of that song loads it
    // again through the player, from the time asked for.
    ({ context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45'));
    await addYtm(page);
    await page.evaluate(() => {
        window.__loads = [];
        const p = document.getElementById('movie_player');
        p.getPlayerState = () => (document.querySelector('video').readyState === 0 ? -1 : 1);
        p.loadVideoById = (a) => { window.__loads.push(a); };
    });
    const fine = await page.evaluate(() => window.__streamShield.openInPage('https://music.youtube.com/watch?v=abc123def45'));
    check('a song with its media: "same", not loaded again', fine === 'same' && (await page.evaluate(() => window.__loads.length)) === 0, fine);
    // Still fetching its media but never held (a full page load): left to finish.
    await page.evaluate(() => { const v = document.querySelector('video'); v.removeAttribute('src'); v.load(); });
    const loading = await page.evaluate(() => window.__streamShield.openInPage('https://music.youtube.com/watch?v=abc123def45&t=83'));
    check('a song still loading, never held: "same", not loaded again', loading === 'same' && (await page.evaluate(() => window.__loads.length)) === 0, loading);
    // Held at the switch, then stuck: the app's return (its open, then the play() it always sends).
    await page.evaluate(() => {
        const v = document.querySelector('video');
        v.src = '/clip.webm';
        v.load();
    });
    await page.waitForFunction(() => document.querySelector('video').readyState > 0, null, { timeout: 5000 }).catch(() => {});
    await page.evaluate(() => {
        window.__streamShield.setConfig({ hold: true });
        const v = document.querySelector('video');
        v.removeAttribute('src');
        v.load();
    });
    const stuck = await page.evaluate(() => window.__streamShield.openInPage('https://music.youtube.com/watch?v=abc123def45&list=RDAMVMabc123def45&t=83'));
    await page.evaluate(() => window.__streamShield.play());
    const loads = await page.evaluate(() => window.__loads);
    check('a song that failed while held: loaded again through the player once, at the time asked for ("same"), also with the play() that follows',
        stuck === 'same' && loads.length === 1 && loads[0].videoId === 'abc123def45' && loads[0].startSeconds === 83, { stuck, loads });
    await context.close();

    // Only controls that start playback end the hold: YouTube Music's player bar itself (it
    // expands), the video, or an album tile (it opens a page) keep it; a song's tile ends it.
    ({ context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45'));
    await addYtm(page);
    await page.evaluate(() => {
        const place = (el, left) => {
            el.style.cssText = 'display:block;position:fixed;top:100px;left:' + left + 'px;width:60px;height:60px;z-index:9999';
            document.body.appendChild(el);
            return el;
        };
        const tile = (id, href, left) => {
            const t = place(document.createElement('ytmusic-two-row-item-renderer'), left);
            t.id = id;
            const a = document.createElement('a');
            a.href = href;
            t.appendChild(a);
            return t;
        };
        // The bar's own area outside its buttons.
        place(document.querySelector('ytmusic-player-bar'), 0).id = 'barArea';
        document.getElementById('play-pause-button').style.top = '300px';
        tile('albumTile', '/browse/MPREb_album0001', 100);
        tile('songTile', '/watch?v=songTile0001', 200);
        const v = document.querySelector('video');
        v.style.cssText = 'position:fixed;top:200px;left:0;width:100px;height:60px;z-index:9999';
    });
    await page.evaluate(() => window.__streamShield.setConfig({ hold: true }));
    await page.mouse.click(30, 130);
    await page.mouse.click(130, 130);
    await page.mouse.click(30, 230);
    const keptOn = await page.evaluate(() => window.__streamShield.internals.hold());
    check('held: a tap on the player bar, an album tile or the video keeps the hold', keptOn.hold === true && keptOn.tapCleared === 0, keptOn);
    await page.mouse.click(230, 130);
    const songTap = await page.evaluate(() => window.__streamShield.internals.hold());
    check("held: a tap on a song's tile ends it", songTap.hold === false && songTap.tapCleared === 1, songTap);
    // Downloads still play: the app's next config (hidden, covered ...) holds the page again.
    await page.evaluate(() => document.querySelector('video').play());
    await page.evaluate(() => window.__streamShield.setConfig({ hold: true, appVisible: false }));
    const again = await page.evaluate(() => ({ h: window.__streamShield.internals.hold(), paused: document.querySelector('video').paused }));
    check("... and the app's next config while downloads play holds it again (paused, queue guarded)",
        again.h.hold === true && again.paused && (await queueMoves(page)).join() === 'SET_IS_PLAYING', again);
    await context.close();

    // A song that failed while held is loaded again by the app's play / play-pause commands and by
    // a real tap on YouTube Music's play button (their own play does nothing on it).
    const stuckPage = async () => {
        const opened = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45');
        await addYtm(opened.page);
        await opened.page.evaluate(() => {
            window.__loads = [];
            const p = document.getElementById('movie_player');
            p.getPlayerState = () => (document.querySelector('video').readyState === 0 ? -1 : 1);
            p.loadVideoById = (a) => { window.__loads.push(a); };
            window.__streamShield.setConfig({ hold: true });
            const v = document.querySelector('video');
            v.removeAttribute('src');
            v.load();
        });
        return opened;
    };
    for (const command of ['play', 'togglePlay']) {
        ({ context, page } = await stuckPage());
        await page.evaluate((c) => window.__streamShield[c](), command);
        const reloaded = await page.evaluate(() => ({ loads: window.__loads, hold: window.__streamShield.internals.hold().hold }));
        check(`the app's ${command}() on a song that failed while held loads it again`,
            reloaded.loads.length === 1 && reloaded.loads[0].videoId === 'abc123def45' && reloaded.hold === false, reloaded);
        await context.close();
    }
    ({ context, page } = await stuckPage());
    await page.click('#play-pause-button');
    await sleep(700);
    const tapped = await page.evaluate(() => ({ loads: window.__loads, hold: window.__streamShield.internals.hold().hold }));
    check('a real tap on the play button on a song that failed while held loads it again',
        tapped.loads.length === 1 && tapped.loads[0].videoId === 'abc123def45' && tapped.hold === false, tapped);
    await context.close();
    // Not held and not the held song: a song still loading is left alone by play().
    ({ context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45'));
    await addYtm(page);
    await page.evaluate(() => {
        window.__loads = [];
        const p = document.getElementById('movie_player');
        p.getPlayerState = () => -1;
        p.loadVideoById = (a) => { window.__loads.push(a); };
        const v = document.querySelector('video');
        v.removeAttribute('src');
        v.load();
        window.__streamShield.play();
    });
    check('play() on a song still loading (never held) does not load it again', (await page.evaluate(() => window.__loads.length)) === 0);
    await context.close();

    // A page loaded while already held (a reload while downloads play), whose queue store comes
    // later: the heartbeat guards it.
    ({ context, page } = await openWatchPage({ hold: true }, 'https://music.youtube.com/watch?v=abc123def45'));
    await addYtm(page);
    await page.waitForFunction(() => window.__streamShield.internals.hold().queueGuard, null, { timeout: 5000 }).catch(() => {});
    const lateGuard = await page.evaluate(() => window.__streamShield.internals.hold());
    check('loaded while held: the queue store found later is guarded too',
        lateGuard.queueGuard && (await queueMoves(page)).join() === 'SET_IS_PLAYING', lateGuard);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Background saved songs: the page stays on the song whose end the app takes over (config.endHold)');
{
    const addStore = (page) => page.evaluate(() => {
        window.__queueLog = [];
        const store = { dispatch(a) { window.__queueLog.push(a.type); return a; }, getState() { return {}; } };
        const app = document.createElement('ytmusic-app');
        app.inst = { queue: { store } };
        document.body.appendChild(app);
        window.__ytmStore = store;
    });
    const moves = (page) => page.evaluate(() => {
        window.__queueLog = [];
        window.__ytmStore.dispatch({ type: 'SHIFT_AUTOPLAY_ITEMS', payload: [] });
        window.__ytmStore.dispatch({ type: 'SET_INDEX', payload: 3 });
        window.__ytmStore.dispatch({ type: 'SET_IS_PLAYING', payload: false });
        return window.__queueLog.slice();
    });
    // YouTube Music's song played to its end with the app hidden.
    const toEnd = async (config) => {
        const opened = await openWatchPage(Object.assign({ appVisible: false }, config), 'https://music.youtube.com/watch?v=abc123def45');
        await addStore(opened.page);
        await opened.page.evaluate(async () => {
            window.__streamShield.internals.setAdvanceDelays(300, 800);
            await document.querySelector('video').play();
        });
        await sleep(300);
        // Before the end the queue moves as usual (a radio's next songs come in).
        const playingMoves = await moves(opened.page);
        await opened.page.evaluate(() => { const v = document.querySelector('video'); v.currentTime = v.duration - 0.3; });
        await opened.page.waitForFunction(() => document.querySelector('video').ended, null, { timeout: 5000 });
        await sleep(1500);
        const endMoves = await moves(opened.page);
        const r = await opened.page.evaluate(() => {
            const s = window.__bridgeLog.filter((e) => e[0] === 'state');
            return { next: window.__nextCalls, e: window.__streamShield.internals.endHold(), last: s.length ? s[s.length - 1][1] : null };
        });
        return Object.assign(r, { playingMoves, endMoves, opened });
    };

    const free = await toEnd({});
    check('no endHold: the page moves on by itself at the song\'s end (its queue too)',
        free.next === 1 && free.endMoves.join() === 'SHIFT_AUTOPLAY_ITEMS,SET_INDEX,SET_IS_PLAYING', free);
    await free.opened.context.close();

    const held = await toEnd({ endHold: 'abc123def45' });
    check('endHold on the song: before its end YouTube Music\'s queue moves as usual',
        held.playingMoves.join() === 'SHIFT_AUTOPLAY_ITEMS,SET_INDEX,SET_IS_PLAYING', held.playingMoves);
    check('endHold on the song: at its end the page does not move on (no next track, its queue moves dropped) and reports it ended',
        held.next === 0 && held.endMoves.join() === 'SET_IS_PLAYING' && held.e.held && held.e.ended === 1 && held.e.queueRefused === 2 &&
        held.last && held.last.ended === true && held.last.videoId === 'abc123def45', held);
    // The app switches: it holds the page (downloads play), then lets go of the end; nothing moves.
    await held.opened.page.evaluate(() => window.__streamShield.setConfig({ hold: true }));
    await held.opened.page.evaluate(() => window.__streamShield.setConfig({ endHold: '' }));
    await sleep(1500);
    const switched = await held.opened.page.evaluate(() => ({ next: window.__nextCalls, e: window.__streamShield.internals.endHold() }));
    check('... the app holds the page, then lets go of the end: the page still does not move on', switched.next === 0 && switched.e.released === 0, switched);
    await held.opened.context.close();

    // The app lets go without taking over (it came to the front, the next song was not saved after all).
    const released = await toEnd({ endHold: 'abc123def45' });
    await released.opened.page.evaluate(() => window.__streamShield.setConfig({ endHold: '' }));
    await sleep(1500);
    const after = await released.opened.page.evaluate(() => ({ next: window.__nextCalls, e: window.__streamShield.internals.endHold() }));
    check('endHold let go after the end without a hold: the page moves on as it would have', after.next === 1 && after.e.released === 1, after);
    await released.opened.context.close();

    const other = await toEnd({ endHold: 'zzzzzzzzzzz' });
    check('endHold on another song: this one moves on as usual', other.next === 1 && other.e.queueRefused === 0, other);
    await other.opened.context.close();

    // YouTube's player stopped the song at its end (state 0) without the element's `ended`: its
    // queue moves are dropped as at a real end, and letting go moves the page on all the same.
    {
        const opened = await openWatchPage({ appVisible: false }, 'https://music.youtube.com/watch?v=abc123def45');
        await addStore(opened.page);
        await opened.page.evaluate(async () => {
            window.__streamShield.setConfig({ endHold: 'abc123def45' });
            const v = document.querySelector('video');
            await v.play();
            v.pause();
            document.getElementById('movie_player').getPlayerState = () => 0;
        });
        await sleep(300);
        const stopMoves = await moves(opened.page);
        await opened.page.evaluate(() => window.__streamShield.setConfig({ endHold: '' }));
        await sleep(300);
        const r = await opened.page.evaluate(() => ({ next: window.__nextCalls, e: window.__streamShield.internals.endHold(),
            ended: document.querySelector('video').ended }));
        check('endHold on a song stopped in state 0 (not ended): queue moves dropped; let go, the page moves on',
            stopMoves.join() === 'SET_IS_PLAYING' && !r.ended && r.next === 1 && r.e.released === 1, { stopMoves, r });
        await opened.context.close();
    }

    // The app's config carries endHold for the player page only.
    const cfg = await toEnd({});
    await cfg.opened.page.evaluate(() => window.__streamShield.setConfig({ endHold: 'abc123def45' }));
    const c = await cfg.opened.page.evaluate(() => window.__streamShield.getConfig().endHold);
    check('setConfig takes endHold', c === 'abc123def45', c);
    await cfg.opened.context.close();
}

console.log('A song loaded again after the hold gets its Up next (YouTube Music\'s /next asked again)');
{
    // YouTube Music's store (queue and song screen, as on the live site 2026-12-26), its network
    // manager (fetch('/next', request) -> the answer) and a song that failed while held.
    const ID = 'abc123def45';
    const setup = async (opts = {}) => {
        const opened = await openWatchPage({}, 'https://music.youtube.com/watch?v=' + ID + '&list=RDAMVMother000001');
        await opened.page.evaluate(({ ID, opts }) => {
            window.__actions = [];
            window.__asked = [];
            window.__navigations = 0;
            const item = (id, index) => ({ playlistPanelVideoRenderer: { videoId: id, navigationEndpoint: { watchEndpoint: {
                videoId: id, playlistId: 'RDAMVMother000001', index, params: 'OAHyAQIIAQ%3D%3D',
                watchEndpointMusicSupportedConfigs: { watchEndpointMusicConfig: { musicVideoType: 'MUSIC_VIDEO_TYPE_OMV' } } } } } });
            // What YouTube Music shows while it waits: no trackingParams.
            const state = {
                queue: { items: [item('before00001', 0), item(ID, 1), item('after000001', 2)], selectedItemIndex: 1 },
                playerPage: { playerPageWatchNextResponse: opts.answered
                    ? { trackingParams: 'x', currentVideoEndpoint: { watchEndpoint: { videoId: ID } }, contents: {} }
                    : { currentVideoEndpoint: { watchEndpoint: { videoId: ID } }, contents: {} } }
            };
            const store = {
                dispatch(a) {
                    window.__actions.push(a.type);
                    if (a.type === 'SET_PLAYER_PAGE_WATCH_NEXT_RESPONSE') state.playerPage = Object.assign({}, state.playerPage, { playerPageWatchNextResponse: a.payload });
                    if (a.type === 'SET_PLAYER_PAGE_TABS') state.playerPage = Object.assign({}, state.playerPage, { playerPageTabs: a.payload });
                    return a;
                },
                getState() { return state; }
            };
            let fails = opts.fails || 0;
            const networkManager = {
                fetch(path, req) {
                    window.__asked.push({ path, req: JSON.parse(JSON.stringify(req)) });
                    if (fails > 0) { fails--; return Promise.reject(new Error('net::ERR_INTERNET_DISCONNECTED')); }
                    return Promise.resolve({ trackingParams: 't', currentVideoEndpoint: { watchEndpoint: { videoId: req.videoId } },
                        playerOverlays: { playerOverlayRenderer: {} },
                        contents: { singleColumnMusicWatchNextResultsRenderer: { metadataScreen: { m: 1 },
                            tabbedRenderer: { watchNextTabbedResultsRenderer: { tabs: [{ tabRenderer: {} }, { tabRenderer: {} }, { tabRenderer: {} }] } } } } });
                }
            };
            const app = document.createElement('ytmusic-app');
            app.inst = { queue: { store }, networkManager };
            app.addEventListener('yt-navigate', () => { window.__navigations++; });
            document.body.appendChild(app);
            window.__state = state;
            window.__loads = [];
            const p = document.getElementById('movie_player');
            p.getPlayerState = () => (document.querySelector('video').readyState === 0 ? -1 : 1);
            p.loadVideoById = (a) => { window.__loads.push(a); };
            window.__streamShield.internals.setWatchNextTimes(150, 300);
            window.__streamShield.setConfig({ hold: true });
            const v = document.querySelector('video');
            v.removeAttribute('src');
            v.load();
        }, { ID, opts });
        return opened;
    };
    const result = (page) => page.evaluate(() => ({
        loads: window.__loads, asked: window.__asked, actions: window.__actions.slice(), navigations: window.__navigations,
        fix: window.__streamShield.internals.watchNextFix(),
        tabs: (window.__state.playerPage.playerPageTabs || []).length
    }));

    // The app's return: the song is loaded again where the downloaded one was.
    let { context, page } = await setup();
    const answer = await page.evaluate((id) => window.__streamShield.openInPage('https://music.youtube.com/watch?v=' + id + '&list=RDAMVMother000001&t=83'), ID);
    await page.waitForFunction(() => window.__streamShield.internals.watchNextFix().last === 'filled', null, { timeout: 3000 }).catch(() => {});
    let r = await result(page);
    check('a song loaded again: YouTube Music\'s /next for it is asked once, with the queue item\'s own endpoint',
        answer === 'same' && r.loads.length === 1 && r.loads[0].startSeconds === 83 && r.asked.length === 1 && r.asked[0].path === '/next' &&
        r.asked[0].req.videoId === ID && r.asked[0].req.playlistId === 'RDAMVMother000001' && r.asked[0].req.index === 1 &&
        r.asked[0].req.params === 'OAHyAQIIAQ%3D%3D' && r.asked[0].req.enablePersistentPlaylistPanel === true &&
        !('watchEndpointMusicSupportedConfigs' in r.asked[0].req), r);
    check('... the answer goes to the song screen as YouTube Music\'s queue service hands it on (tabs filled)',
        r.actions.join() === 'SET_PLAYER_PAGE_WATCH_NEXT_RESPONSE,SET_PLAYER_OVERLAY,SET_PLAYER_PAGE_WATCH_NEXT_METADATA,SET_PLAYER_PAGE_TABS,SET_PLAYER_PAGE_TABS_CONTENT' &&
        r.tabs === 3 && r.fix.filled === 1, r);
    check('... without touching the queue or navigating (the song is not started again)',
        !r.actions.some((a) => /INDEX|ITEMS|QUEUE/.test(a)) && r.navigations === 0 && r.loads.length === 1, r);
    // Its player knows it as a lone video: the app's next / previous press YouTube Music's own
    // buttons (they go through its queue).
    const buttons = await page.evaluate(() => {
        window.__pressed = [];
        const bar = document.createElement('ytmusic-player-bar');
        ['previous-button', 'next-button'].forEach((c) => {
            const b = document.createElement('yt-icon-button');
            b.className = c;
            b.addEventListener('click', () => window.__pressed.push(c));
            bar.appendChild(b);
        });
        document.body.appendChild(bar);
        // The app's WebView has no Media Session API (navigator.mediaSession is undefined there).
        navigator.mediaSession.setActionHandler('nexttrack', null);
        navigator.mediaSession.setActionHandler('previoustrack', null);
        window.__nextCalls = 0;
        window.__prevCalls = 0;
        const n = window.__streamShield.next();
        const p = window.__streamShield.previous();
        return { n, p, pressed: window.__pressed.slice(), media: window.__nextCalls + window.__prevCalls };
    });
    check("... and the app's next / previous on it press YouTube Music's own buttons",
        buttons.n === 'button' && buttons.p === 'button' && buttons.pressed.join() === 'next-button,previous-button', buttons);
    await page.evaluate(() => history.pushState({}, '', '/watch?v=another0001'));
    const later = await page.evaluate(() => { window.__pressed = []; return { n: window.__streamShield.next(), pressed: window.__pressed.length }; });
    check('... but not once another song is shown', later.n !== 'button' && later.pressed === 0, later);
    await context.close();

    // The connection is still coming back: asked again a few seconds later.
    ({ context, page } = await setup({ fails: 1 }));
    await page.evaluate(() => window.__streamShield.play());
    await page.waitForFunction(() => window.__streamShield.internals.watchNextFix().last === 'filled', null, { timeout: 3000 }).catch(() => {});
    r = await result(page);
    check('the app\'s play() on such a song: a failed /next is asked again, then filled',
        r.loads.length === 1 && r.asked.length === 2 && r.fix.failed === 1 && r.fix.filled === 1 && r.tabs === 3, r);
    await context.close();

    // Offline: nothing asked and no timer while it stays gone; asked once it is back.
    ({ context, page } = await setup());
    await context.setOffline(true);
    await page.evaluate(() => window.__streamShield.play());
    await sleep(1200);
    const offline = await result(page);
    await context.setOffline(false);
    await page.waitForFunction(() => window.__streamShield.internals.watchNextFix().last === 'filled', null, { timeout: 3000 }).catch(() => {});
    r = await result(page);
    check('offline: /next is not asked (no retries while the connection stays gone), then asked once it is back',
        offline.asked.length === 0 && offline.fix.last === 'offline' && offline.fix.tries === 0 && r.asked.length === 1 && r.fix.filled === 1, { offline, r });
    await context.close();

    // YouTube Music's own answer came: nothing asked.
    ({ context, page } = await setup({ answered: true }));
    await page.evaluate(() => window.__streamShield.play());
    await sleep(600);
    r = await result(page);
    check('the song screen has its answer already: nothing asked', r.loads.length === 1 && r.asked.length === 0 && r.fix.last === 'came by itself', r);
    await context.close();

    // Another song by the time of the check: nothing asked.
    ({ context, page } = await setup());
    await page.evaluate(() => { window.__streamShield.play(); history.pushState({}, '', '/watch?v=another0001'); });
    await sleep(600);
    r = await result(page);
    check('moved on to another song before the check: nothing asked', r.asked.length === 0 && r.fix.last === 'moved on', r);
    await context.close();

    // The same return with YouTube Music's search page showing and the song in its player bar
    // (no id in the address): the song its player holds is the one loaded again and filled.
    const underSearch = async () => {
        const opened = await setup();
        await opened.page.evaluate((id) => {
            window.__playerId = id;
            document.getElementById('movie_player').getVideoData = () => ({ video_id: window.__playerId });
            history.pushState({}, '', '/search?q=abba');
        }, ID);
        return opened;
    };
    ({ context, page } = await underSearch());
    const searchAnswer = await page.evaluate((id) => window.__streamShield.openInPage('https://music.youtube.com/watch?v=' + id + '&list=RDAMVMother000001&t=83'), ID);
    await page.waitForFunction(() => window.__streamShield.internals.watchNextFix().last === 'filled', null, { timeout: 3000 }).catch(() => {});
    r = await result(page);
    check('search page showing: the return loads the song in the player bar again at its time ("same") and fills its Up next',
        searchAnswer === 'same' && r.loads.length === 1 && r.loads[0].videoId === ID && r.loads[0].startSeconds === 83 &&
        r.asked.length === 1 && r.asked[0].req.videoId === ID && r.fix.last === 'filled' && r.tabs === 3, { searchAnswer, r });
    await context.close();
    for (const command of ['play', 'togglePlay']) {
        ({ context, page } = await underSearch());
        await page.evaluate((c) => window.__streamShield[c](), command);
        await page.waitForFunction(() => window.__streamShield.internals.watchNextFix().last === 'filled', null, { timeout: 3000 }).catch(() => {});
        r = await result(page);
        check(`search page showing: the app's ${command}() loads the held song again and fills its Up next`,
            r.loads.length === 1 && r.loads[0].videoId === ID && r.fix.last === 'filled', r);
        await context.close();
    }
    // The player moved on to another song before the check: nothing asked.
    ({ context, page } = await underSearch());
    await page.evaluate(() => { window.__streamShield.play(); window.__playerId = 'another0001'; });
    await sleep(600);
    r = await result(page);
    check('search page showing, the player moved on before the check: nothing asked', r.asked.length === 0 && r.fix.last === 'moved on', r);
    await context.close();

    // A song played as usual (never held, its media there): nothing loaded, nothing asked.
    ({ context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=' + ID));
    await page.evaluate(() => {
        window.__asked = [];
        const app = document.createElement('ytmusic-app');
        app.inst = { queue: { store: { dispatch: (a) => a, getState: () => ({}) } },
            networkManager: { fetch(path) { window.__asked.push(path); return Promise.resolve({}); } } };
        document.body.appendChild(app);
        window.__streamShield.internals.setWatchNextTimes(150, 300);
        window.__streamShield.play();
    });
    await sleep(500);
    check('a song played as usual: nothing asked', (await page.evaluate(() => window.__asked.length)) === 0);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('A video tapped in the player page continues where it was left');
{
    const { context, page } = await openWatchPage();
    // YouTube changes the URL itself after the tap (no page load), then loads the next video.
    const navigate = async (path, tap) => page.evaluate(async ({ path, tap }) => {
        const v = document.querySelector('video');
        v.pause();
        if (tap) {
            const a = document.getElementById('videoLink');
            a.setAttribute('href', path);
            a.addEventListener('click', (e) => e.preventDefault(), { once: true });
            document.getElementById('videoLinkTitle').click();
            await new Promise((r) => setTimeout(r, 300));
        }
        const before = v.currentTime;
        history.pushState({}, '', path);
        await new Promise((r) => setTimeout(r, 50));
        const atUrlChange = v.currentTime;             // the old video must not be seeked
        v.currentTime = 0;
        v.dispatchEvent(new Event('loadedmetadata'));   // the tapped video is there
        await new Promise((r) => setTimeout(r, 300));
        return { before, atUrlChange, t: v.currentTime };
    }, { path, tap });
    await page.evaluate(() => { window.__resumeAt = { other123456: 12, yyyyyyyyyyy: 12, zzzzzzzzzzz: 12 }; });
    const tapped = await navigate('/watch?v=other123456', true);
    check('a tapped video continues where it was left, once it is there', Math.abs(tapped.t - 12) < 0.6 &&
        Math.abs(tapped.atUrlChange - tapped.before) < 0.2, tapped);
    const auto = await navigate('/watch?v=yyyyyyyyyyy', false);
    check('autoplay moving on (no tap) starts from the beginning', auto.t < 1, auto);
    const timed = await navigate('/watch?v=zzzzzzzzzzz&t=3s', true);
    check('a link that names a time keeps it (no resume)', timed.t < 1, timed);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
// Ticks the page now (a heartbeat would come within 1.5 s): seen again runs one at once.
const tickNow = (page) => page.evaluate(() => {
    window.__streamShield.setConfig({ pageShown: false });
    window.__streamShield.setConfig({ pageShown: true });
});
const hidden = (page, ids) => page.evaluate((ids) => {
    const out = {};
    ids.forEach((id) => { const el = document.getElementById(id); out[id] = el ? getComputedStyle(el).display === 'none' : 'missing'; });
    return out;
}, ids);

console.log('Hide Shorts');
{
    const { context, page } = await openWatchPage({ hideShorts: true });
    await page.evaluate(() => {
        const box = document.createElement('div');
        box.innerHTML = `
<ytm-search><ytm-section-list-renderer><lazy-list>
  <ytm-item-section-renderer><lazy-list>
    <ytm-video-with-context-renderer id="regularItem"><a href="/watch?v=regular0001"><img alt=""></a><h3>Regular video</h3></ytm-video-with-context-renderer>
    <grid-shelf-view-model id="gridShelf"><div class="row"><ytm-shorts-lockup-view-model id="lockup"><a href="/shorts/short000001"><img alt=""></a><h3>Short 1</h3></ytm-shorts-lockup-view-model></div></grid-shelf-view-model>
    <ytm-video-with-context-renderer id="shortItem"><a href="/shorts/short000003"><img alt=""></a><h3>Short 3</h3></ytm-video-with-context-renderer>
    <div id="genericItem"><div class="thumb"><img alt=""></div><a href="https://m.youtube.com/shorts/short000004">A Short in an unknown item</a></div>
    <div id="mixedItem"><a href="/watch?v=regular0002"><img alt=""></a><a href="/shorts/short000005">and a Short</a></div>
  </lazy-list></ytm-item-section-renderer>
  <ytm-item-section-renderer id="reelSection"><lazy-list><ytm-reel-shelf-renderer id="reelShelf"><a href="/shorts/short000002"><img alt=""></a></ytm-reel-shelf-renderer></lazy-list></ytm-item-section-renderer>
  <ytm-item-section-renderer><lazy-list>
    <grid-shelf-view-model id="mixedGrid">
      <ytm-video-with-context-renderer id="gridVideo"><a href="/watch?v=regular0003"><img alt=""></a><h3>A video in the grid</h3></ytm-video-with-context-renderer>
      <ytm-shorts-lockup-view-model id="gridShort"><a href="/shorts/short000007"><img alt=""></a></ytm-shorts-lockup-view-model>
    </grid-shelf-view-model>
    <div id="ownerRow"><img alt=""><a href="/shorts/short000010">A Short beside a channel's Subscribe</a><ytm-subscribe-button-renderer><button>Subscribe</button></ytm-subscribe-button-renderer></div>
  </lazy-list></ytm-item-section-renderer>
</lazy-list></ytm-section-list-renderer></ytm-search>
<ytm-single-column-watch-next-results-renderer>
  <ytm-slim-video-metadata-section-renderer id="metaSection">
    <yt-video-metadata-view-model><h2>The video's title</h2></yt-video-metadata-view-model>
    <yt-compactify-video-action-bar-view-model><img alt="" id="ownerAvatar"><a id="metaShort" href="/shorts/short000008"><span>Remixed from a Short</span></a><button>Subscribe</button></yt-compactify-video-action-bar-view-model>
  </ytm-slim-video-metadata-section-renderer>
  <ytm-item-section-renderer><lazy-list><yt-video-metadata-carousel-view-model id="metaCarousel"><img alt=""><a href="/shorts/short000009">Shorts remixing this video</a></yt-video-metadata-carousel-view-model></lazy-list></ytm-item-section-renderer>
</ytm-single-column-watch-next-results-renderer>
<yt-page-header-view-model id="channelHeader"><img alt=""><div><a href="/shorts/short000011">A Short in the channel's header</a></div></yt-page-header-view-model>
<ytm-expandable-video-description-body-renderer id="desc"><span class="yt-core-attributed-string">See <a id="descShort" href="/shorts/short000006">this Short</a></span></ytm-expandable-video-description-body-renderer>
<div id="tabs"><yt-tab-shape id="tabVideos" tab-title="Videos">Videos</yt-tab-shape><yt-tab-shape id="tabShorts" tab-title="Shorts">Shorts</yt-tab-shape><yt-tab-shape id="tabCortos" tab-title="Cortos">Cortos</yt-tab-shape><yt-tab-shape id="tabVideosEs" tab-title="Vídeos">Vídeos</yt-tab-shape></div>`;
        document.body.appendChild(box);
        // A channel page's tabs in another language: the Shorts tab is the one whose address ends in /shorts.
        JSON.parse(JSON.stringify({ responseContext: {}, contents: { singleColumnBrowseResultsRenderer: { tabs: [
            { tabRenderer: { title: 'Cortos', endpoint: { commandMetadata: { webCommandMetadata: { url: '/@canal/shorts' } } } } },
            { tabRenderer: { title: 'Vídeos', endpoint: { commandMetadata: { webCommandMetadata: { url: '/@canal/videos' } } } } }
        ] } } }));
    });
    await tickNow(page);
    const ids = ['regularItem', 'gridShelf', 'lockup', 'shortItem', 'genericItem', 'mixedItem', 'reelShelf', 'reelSection', 'desc', 'descShort', 'tabVideos', 'tabShorts', 'tabCortos', 'tabVideosEs',
        'mixedGrid', 'gridVideo', 'gridShort', 'ownerRow', 'metaSection', 'metaShort', 'ownerAvatar', 'metaCarousel', 'channelHeader'];
    const on = await hidden(page, ids);
    check('Shorts shelves are hidden (search grid shelf, reel shelf and its section)', on.gridShelf === true && on.reelShelf === true && on.reelSection === true, on);
    check('a list item linking a Short is hidden', on.shortItem === true, on);
    check('an unknown item whose only video is a Short is hidden by the tidy pass', on.genericItem === true, on);
    check('regular videos stay, also an item with a Short beside a video', on.regularItem === false && on.mixedItem === false, on);
    check('a grid mixing videos and a Short keeps its videos, only the Short goes', on.mixedGrid === false && on.gridVideo === false && on.gridShort === true, on);
    check("a Short linked in the video's title area, the carousel under it or a channel's header leaves them alone",
        on.metaSection === false && on.metaShort === false && on.ownerAvatar === false && on.metaCarousel === false && on.channelHeader === false, on);
    check('nothing holding a Subscribe button is taken for a Short', on.ownerRow === false, on);
    check('a Short linked in a description stays (text, not an item)', on.desc === false && on.descShort === false, on);
    check("the channel's Shorts tab is hidden, also by its title in another language", on.tabShorts === true && on.tabCortos === true, on);
    check('other channel tabs stay', on.tabVideos === false && on.tabVideosEs === false, on);
    check('counted for diagnostics', (await page.evaluate(() => window.__streamShield.internals.shorts().items)) >= 1);

    // A Shorts page the person opens is left alone (in-page navigation to it).
    await page.evaluate(() => history.pushState({}, '', '/shorts/short000001'));
    const onShortsPage = await hidden(page, ['lockup', 'gridShelf']);
    check('on a Shorts page nothing is hidden', onShortsPage.lockup === false && onShortsPage.gridShelf === false, onShortsPage);
    await page.evaluate(() => history.pushState({}, '', '/@canal/shorts'));
    check("on a channel's Shorts address nothing is hidden", (await hidden(page, ['lockup'])).lockup === false);
    await page.evaluate(() => history.pushState({}, '', '/results?search_query=x'));
    check('hidden again after leaving it', (await hidden(page, ['lockup'])).lockup === true);

    // The setting turned off: everything shows at once.
    await page.evaluate(() => window.__streamShield.setConfig({ hideShorts: false }));
    const off = await hidden(page, ids);
    check('setting off: Shorts show again', Object.keys(off).every((k) => off[k] === false), off);
    await page.evaluate(() => window.__streamShield.setConfig({ hideShorts: true }));
    check('setting on again: hidden again', (await hidden(page, ['genericItem', 'gridShelf'])).genericItem === true);
    await context.close();
}
{
    const { context, page } = await openWatchPage({ hideShorts: false });
    const style = await page.evaluate(() => ({ style: !!document.getElementById('streamshield-shorts'), cls: document.documentElement.classList.contains('ss-hide-shorts') }));
    check('setting off from the start: no Shorts stylesheet', !style.style && !style.cls, style);
    await context.close();
}
{
    const { context, page } = await openWatchPage({ hideShorts: true }, 'https://music.youtube.com/watch?v=abc123def45');
    const style = await page.evaluate(() => ({ style: !!document.getElementById('streamshield-shorts'), cls: document.documentElement.classList.contains('ss-hide-shorts') }));
    check('YouTube Music: Shorts are not touched', !style.style && !style.cls, style);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Original audio and titles');
// xtags as YouTube sends them: base64url of a protobuf list of {key, value} (checked against a
// real one below).
function xtags(pairs) {
    const parts = [];
    for (const [k, v] of pairs) {
        const inner = Buffer.concat([Buffer.from([0x0a, k.length]), Buffer.from(k, 'latin1'), Buffer.from([0x12, v.length]), Buffer.from(v, 'latin1')]);
        parts.push(Buffer.from([0x0a, inner.length]), inner);
    }
    return Buffer.concat(parts).toString('base64').replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}
check('test xtags match a real one', xtags([['acont', 'original'], ['drc', '1'], ['lang', 'en-US']]) === 'ChEKBWFjb250EghvcmlnaW5hbAoICgNkcmMSATEKDQoEbGFuZxIFZW4tVVM');
function dubbedPlayerResponse(id, opts = {}) {
    const audio = (trackId, name, isDefault, kind, itag) => ({ itag, mimeType: 'audio/webm; codecs="opus"',
        audioTrack: { displayName: name, id: trackId, audioIsDefault: isDefault },
        xtags: opts.noXtags || !kind ? undefined : xtags([['acont', kind], ['lang', trackId.split('.')[0]]]) });
    const formats = [
        { itag: 248, mimeType: 'video/webm; codecs="vp9"', width: 1920 },
        audio('en-US.10', 'English (US)', !!opts.dubDefault, opts.noOriginal ? 'dubbed-auto' : 'dubbed-auto', 251),
        audio('ar.3', 'Arabic', false, 'dubbed', 251),
        audio(opts.noOriginal ? 'es-US.3' : 'es-US.4', opts.noOriginal ? 'Spanish (US)' : 'Spanish (US) original', !opts.dubDefault, opts.noOriginal ? 'dubbed' : 'original', 251),
        audio('en-US.10', 'English (US)', !!opts.dubDefault, 'dubbed-auto', 250)
    ];
    return { responseContext: {}, playabilityStatus: { status: 'OK' },
        streamingData: { adaptiveFormats: formats, serverAbrStreamingUrl: 'https://rr1---sn.googlevideo.com/videoplayback' },
        captions: { playerCaptionsTracklistRenderer: { captionTracks: [{ languageCode: 'es', kind: 'asr' }],
            audioTracks: [{ audioTrackId: 'en-US.10', captionTrackIndices: [0] }, { audioTrackId: 'ar.3', captionTrackIndices: [0] },
                { audioTrackId: opts.noOriginal ? 'es-US.3' : 'es-US.4', captionTrackIndices: [0] }], defaultAudioTrackIndex: 0 } },
        videoDetails: { videoId: id, title: 'Receta original con plátanos', author: 'Cocina', channelId: 'UCcocina000000000000000A', lengthSeconds: '600' } };
}
function watchNextResponse(id, shown) {
    return { responseContext: {}, currentVideoEndpoint: { watchEndpoint: { videoId: id } },
        contents: { singleColumnWatchNextResults: { results: { results: { contents: [
            { slimVideoMetadataSectionRenderer: { contents: [{ videoMetadataViewModel: { title: { content: shown,
                commandRuns: [{ startIndex: shown.length - 8, length: 8, onTap: { innertubeCommand: { browseEndpoint: { browseId: 'FEhashtag' } } } }] } } }] } },
            { itemSectionRenderer: { contents: [{ videoWithContextRenderer: { videoId: 'related0001',
                headline: { runs: [{ text: 'Another video' }], accessibility: { accessibilityData: { label: 'Another video by Someone' } } } } }] } }
        ] } } } },
        playerOverlays: { playerOverlayRenderer: { videoDetails: { playerOverlayVideoDetailsRenderer: {
            title: { runs: [{ text: shown }] },
            subtitle: { runs: [{ text: 'Cocina' }] } } } } },
        engagementPanels: [{ videoTitleHeaderViewModel: { videoTitle: { content: shown },
            a11y: { label: shown + ' by Cocina 657 thousand views' } } }] };
}
{
    const { context, page } = await openWatchPage({ originalAudio: true });
    const r = await page.evaluate((pr) => {
        const o = JSON.parse(JSON.stringify(pr));
        const audio = o.streamingData.adaptiveFormats.filter((f) => f.audioTrack);
        return { ids: audio.map((f) => f.audioTrack.id), defaults: audio.map((f) => f.audioTrack.audioIsDefault),
            video: o.streamingData.adaptiveFormats.filter((f) => !f.audioTrack).length,
            captionAudio: o.captions.playerCaptionsTracklistRenderer.audioTracks.map((t) => t.audioTrackId),
            captionDefault: o.captions.playerCaptionsTracklistRenderer.defaultAudioTrackIndex };
    }, dubbedPlayerResponse('dubbedVid01', { dubDefault: true }));
    check('dubs (people and AI voices) are taken out of the player response, the original stays',
        r.ids.length === 1 && r.ids[0] === 'es-US.4' && r.video === 1, r);
    check('the original is the default audio track, also in the caption list', r.defaults[0] === true &&
        r.captionAudio.join() === 'es-US.4' && r.captionDefault === 0, r);

    await page.route(/\/youtubei\/v1\/player\?kind=dubbed/, (route) => route.fulfill({ status: 200, contentType: 'application/json',
        body: JSON.stringify(dubbedPlayerResponse('dubbedVid02')) }));
    const fetched = await page.evaluate(async () => {
        const data = await (await fetch('/youtubei/v1/player?kind=dubbed', { method: 'POST' })).json();
        return data.streamingData.adaptiveFormats.filter((f) => f.audioTrack).map((f) => f.audioTrack.id);
    });
    check('fetch().json() player response: original audio only', fetched.join() === 'es-US.4', fetched);

    const noXtags = await page.evaluate((pr) => JSON.parse(JSON.stringify(pr)).streamingData.adaptiveFormats
        .filter((f) => f.audioTrack).map((f) => f.audioTrack.id), dubbedPlayerResponse('dubbedVid03', { noXtags: true }));
    check('without xtags the original is known by its id (.4)', noXtags.join() === 'es-US.4', noXtags);
    const noOriginal = await page.evaluate((pr) => JSON.parse(JSON.stringify(pr)).streamingData.adaptiveFormats
        .filter((f) => f.audioTrack).length, dubbedPlayerResponse('dubbedVid04', { noOriginal: true }));
    check('no recognisable original: every track stays', noOriginal === 4, noOriginal);

    // Titles: the player response (original) came first, then the watch-next response (translated).
    const titles = await page.evaluate(({ pr, next }) => {
        JSON.parse(JSON.stringify(pr));
        const n = JSON.parse(JSON.stringify(next));
        const vm = n.contents.singleColumnWatchNextResults.results.results.contents[0].slimVideoMetadataSectionRenderer.contents[0].videoMetadataViewModel;
        const related = n.contents.singleColumnWatchNextResults.results.results.contents[1].itemSectionRenderer.contents[0].videoWithContextRenderer;
        return { content: vm.title.content, runs: vm.title.commandRuns,
            overlay: n.playerOverlays.playerOverlayRenderer.videoDetails.playerOverlayVideoDetailsRenderer.title.runs[0].text,
            header: n.engagementPanels[0].videoTitleHeaderViewModel.videoTitle.content,
            label: n.engagementPanels[0].videoTitleHeaderViewModel.a11y.label,
            related: related.headline.runs[0].text, relatedLabel: related.headline.accessibility.accessibilityData.label };
    }, { pr: dubbedPlayerResponse('titleVid001'), next: watchNextResponse('titleVid001', 'If you have bananas, make this recipe #healthy') });
    check('the title under the video is the original, not the translation', titles.content === 'Receta original con plátanos' &&
        titles.runs === undefined, titles);
    check('overlay and description titles too, and the label that holds the title',
        titles.overlay === 'Receta original con plátanos' && titles.header === 'Receta original con plátanos' &&
        titles.label === 'Receta original con plátanos by Cocina 657 thousand views', titles);
    check('other videos in the response are left alone', titles.related === 'Another video' && titles.relatedLabel === 'Another video by Someone', titles);

    // The other order (watch-next first): the page's title is fixed once the original is known.
    await page.evaluate(({ pr, next }) => {
        history.pushState({}, '', '/watch?v=orderVid001');
        const area = document.createElement('ytm-slim-video-metadata-section-renderer');
        area.innerHTML = '<h2 id="watchTitle"><span class="yt-core-attributed-string">If you have bananas, make this recipe <a href="/hashtag/healthy">#healthy</a></span></h2>';
        document.body.appendChild(area);
        JSON.parse(JSON.stringify(next));
        JSON.parse(JSON.stringify(pr));
    }, { pr: dubbedPlayerResponse('orderVid001'), next: watchNextResponse('orderVid001', 'If you have bananas, make this recipe #healthy') });
    await tickNow(page);
    const fixed = await page.evaluate(() => document.getElementById('watchTitle').textContent);
    check('watch-next first: the title on the page becomes the original', fixed === 'Receta original con plátanos', fixed);

    // Lists: the original title from YouTube's oEmbed address, for items on screen.
    const asked = [];
    await page.route(/www\.youtube\.com\/oembed/, (route) => {
        const u = new URL(route.request().url());
        const id = new URL(u.searchParams.get('url')).searchParams.get('v');
        asked.push(id);
        const titles = { listVid0001: 'Título original', listVid0002: 'Same title' };
        return route.fulfill({ status: titles[id] ? 200 : 404, contentType: 'application/json',
            headers: { 'Access-Control-Allow-Origin': 'https://m.youtube.com' },
            body: titles[id] ? JSON.stringify({ title: titles[id], author_name: 'X' }) : 'Not Found' });
    });
    await page.evaluate(() => {
        const box = document.createElement('div');
        const item = (id, title) => `<ytm-video-with-context-renderer id="item_${id}"><a href="/watch?v=${id}&pp=x"><img alt=""></a>` +
            `<a href="/watch?v=${id}"><h3 class="media-item-headline"><span class="ytAttributedStringHost" aria-label="${title} by X 5 views">${title}</span></h3></a></ytm-video-with-context-renderer>`;
        box.innerHTML = item('listVid0001', 'Translated title') + item('listVid0002', 'Same title') + item('listVid0003', 'Private video');
        document.body.insertBefore(box, document.body.firstChild);
        // The text node YouTube rendered (and keeps, to write the title of a video it reuses the item for).
        window.__ytTitleNode = document.querySelector("#item_listVid0001 span").firstChild;
    });
    await tickNow(page);
    await sleep(400);
    await tickNow(page);
    const list = await page.evaluate(() => ['listVid0001', 'listVid0002', 'listVid0003'].map((id) => {
        const span = document.querySelector('#item_' + id + ' span');
        return [span.textContent, span.getAttribute('aria-label')];
    }));
    check('a translated title in a list becomes the original', list[0][0] === 'Título original' && list[0][1] === 'Título original by X 5 views', list);
    check('titles that are the same, or unknown to oEmbed, stay', list[1][0] === 'Same title' && list[2][0] === 'Private video', list);
    await tickNow(page);
    await sleep(200);
    check('each video is asked once', asked.length === 3 && new Set(asked).size === 3, asked);

    // YouTube reuses the item for another video and writes its title into the text node it kept:
    // that title shows (the original's text went into the same node, it was not replaced).
    const reused = await page.evaluate(async () => {
        const item = document.getElementById('item_listVid0001');
        const span = item.querySelector('span');
        const kept = window.__ytTitleNode;
        const sameNode = span.firstChild === kept && kept.nodeValue === 'Título original';
        item.querySelectorAll('a').forEach((a) => a.setAttribute('href', '/watch?v=listVid0004'));
        kept.nodeValue = 'The next video, translated';
        return { sameNode };
    });
    await tickNow(page);
    await sleep(300);
    await tickNow(page);
    const afterReuse = await page.evaluate(() => document.querySelector('#item_listVid0001 span').textContent);
    check("the original title goes into YouTube's own text node, so a reused item shows its new video",
        reused.sameNode && afterReuse === 'The next video, translated', { reused, afterReuse });
    await context.close();
}
{
    // Nobody saw a translated title on this phone yet: lists cost no requests.
    const { context, page } = await openWatchPage({ originalAudio: true });
    const asked = [];
    await page.route(/www\.youtube\.com\/oembed/, (route) => {
        asked.push(route.request().url());
        return route.fulfill({ status: 200, contentType: 'application/json', headers: { 'Access-Control-Allow-Origin': 'https://m.youtube.com' },
            body: JSON.stringify({ title: 'Título original' }) });
    });
    await page.evaluate(() => {
        const box = document.createElement('div');
        box.innerHTML = '<ytm-video-with-context-renderer id="quietItem"><a href="/watch?v=quietVid001"><img alt=""></a>' +
            '<h3 class="media-item-headline"><span class="ytAttributedStringHost">Translated title</span></h3></ytm-video-with-context-renderer>';
        document.body.insertBefore(box, document.body.firstChild);
    });
    await tickNow(page);
    await sleep(300);
    await tickNow(page);
    check('no oEmbed requests before a translated title was seen', asked.length === 0, asked);
    // A video whose title YouTube translated is opened: from then on lists are looked up.
    await page.evaluate(({ pr, next }) => { JSON.parse(JSON.stringify(pr)); JSON.parse(JSON.stringify(next)); },
        { pr: dubbedPlayerResponse('seenVid0001'), next: watchNextResponse('seenVid0001', 'A recipe with bananas') });
    await tickNow(page);
    await sleep(300);
    await tickNow(page);
    const seen = await page.evaluate(() => ({ text: document.querySelector('#quietItem span').textContent,
        saved: Number(localStorage.getItem('ss-titles-translated')) }));
    check('after a translated title: lists are looked up, and that is remembered for the other page',
        asked.length === 1 && seen.text === 'Título original' && Date.now() - seen.saved < 60000, { asked, seen });
    await context.close();
}
{
    // The browse page saw nothing itself, but the player page did (shared localStorage); a
    // translation seen over 30 days ago no longer counts.
    for (const [age, want] of [[3600e3, 1], [31 * 86400e3, 0]]) {
        const { context, page } = await openWatchPage({ originalAudio: true, role: 'browse' }, undefined,
            `localStorage.setItem('ss-titles-translated', String(Date.now() - ${age}));`);
        const asked = [];
        await page.route(/www\.youtube\.com\/oembed/, (route) => {
            asked.push(route.request().url());
            return route.fulfill({ status: 404, headers: { 'Access-Control-Allow-Origin': 'https://m.youtube.com' }, body: '' });
        });
        await page.evaluate(() => {
            const box = document.createElement('div');
            box.innerHTML = '<ytm-video-with-context-renderer><a href="/watch?v=storedVid01"><img alt=""></a>' +
                '<h3 class="media-item-headline"><span class="ytAttributedStringHost">Some title</span></h3></ytm-video-with-context-renderer>';
            document.body.insertBefore(box, document.body.firstChild);
        });
        await tickNow(page);
        await sleep(300);
        check(want ? 'a translation the other page saw an hour ago: lists are looked up' : 'one seen over 30 days ago: not any more',
            asked.length === want, asked);
        await context.close();
    }
}
{
    const { context, page } = await openWatchPage({ originalAudio: false });
    const ids = await page.evaluate((pr) => JSON.parse(JSON.stringify(pr)).streamingData.adaptiveFormats
        .filter((f) => f.audioTrack).length, dubbedPlayerResponse('dubbedVid05'));
    check('setting off: dubs stay in the player response', ids === 4, ids);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log("YouTube's bot check");
const BOT_LINK = 'https://support.google.com/youtube/answer/3037019#zippy=%2Ccheck-that-youre-signed-into-youtube';
function botResponse(id, reason, link = BOT_LINK, status = 'LOGIN_REQUIRED', extra = {}) {
    return { responseContext: {}, playabilityStatus: Object.assign({ status, reason,
        errorScreen: { playerErrorMessageRenderer: { reason: { simpleText: reason },
            subreason: { runs: [{ text: 'This helps protect our community. ' }, link ? { text: 'Learn more', navigationEndpoint: { urlEndpoint: { url: link } } } : { text: '' }] } } } }, extra),
        videoDetails: id ? { videoId: id, title: 'Some video' } : undefined };
}
// The bot check in the error screen m.youtube uses now (the shape of its age check and "Video
// unavailable", fetched 2026-12-24): the help link in the description's commandRuns.
function interstitialBotResponse(id, reason, description) {
    const tap = { innertubeCommand: { clickTrackingParams: 'CAEQ', commandMetadata: { webCommandMetadata: { url: BOT_LINK, webPageType: 'WEB_PAGE_TYPE_UNKNOWN', rootVe: 83769 } },
        urlEndpoint: { url: BOT_LINK } } };
    return { responseContext: {}, playabilityStatus: { status: 'LOGIN_REQUIRED', reason,
        errorScreen: { playerInterstitialRenderer: { content: { interstitialViewModel: {
            title: { content: reason },
            description: { content: description, commandRuns: [{ startIndex: description.length - 10, length: 10, onTap: tap }] },
            loggingDirectives: { trackingParams: 'CAEQ4NYU', visibility: { types: '12' } } } }, stateEntityStoreKey: '' } },
        contextParams: 'Q0FBU0FnZ0E=' },
        videoDetails: id ? { videoId: id, title: 'Some video' } : undefined };
}
const botReports = (page) => page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'botCheck').map((e) => e[1]));
{
    const { context, page } = await openWatchPage();
    await page.evaluate(() => document.querySelector('video').pause());
    const parse = (o) => page.evaluate((o) => { JSON.parse(JSON.stringify(o)); }, o);
    await parse(botResponse('abc123def45', 'Sign in to confirm your age', null, 'LOGIN_REQUIRED', { desktopLegacyAgeGateReason: 1 }));
    await parse(botResponse('otherVideo1', 'Sign in to confirm you’re not a bot'));
    await sleep(100);
    check('an age check and a bot check for another video are not reported', (await botReports(page)).length === 0, await botReports(page));

    await page.evaluate(async () => { const v = document.querySelector('video'); await v.play(); await new Promise((r) => setTimeout(r, 600)); });
    await parse(botResponse('abc123def45', 'Sign in to confirm you’re not a bot'));
    await sleep(100);
    check('not reported while the video plays', (await botReports(page)).length === 0, await botReports(page));
    await page.evaluate(() => document.querySelector('video').pause());

    await parse(botResponse('abc123def45', 'Sign in to confirm you’re not a bot'));
    await sleep(100);
    await parse(botResponse('abc123def45', 'Sign in to confirm you’re not a bot'));
    await tickNow(page);
    const first = await botReports(page);
    check('a bot check for the video on the page is reported once, from the response', first.length === 1 &&
        first[0].videoId === 'abc123def45' && first[0].how === 'response' && /not a bot/.test(first[0].reason) &&
        first[0].url === 'https://m.youtube.com/watch?v=abc123def45', first);

    // In another language: the help link is enough, also 12 levels deep in m.youtube's current
    // error screen (the interstitialViewModel its age check and "Video unavailable" use).
    await page.evaluate(() => history.pushState({}, '', '/watch?v=ptBotVideo1'));
    await parse(interstitialBotResponse('ptBotVideo1', 'Faça login para confirmar que você não é um robô', 'Isso ajuda a proteger nossa comunidade. Saiba mais'));
    await sleep(100);
    const pt = await botReports(page);
    check('reported in another language by its help link (current error screen)', pt.length === 2 && pt[1].videoId === 'ptBotVideo1', pt);

    // Another error on the player's screen is not a bot check.
    await page.evaluate(() => {
        history.pushState({}, '', '/watch?v=unavail0001');
        const err = document.createElement('div');
        err.className = 'player-error-overlay';
        err.id = 'unavailable';
        err.textContent = 'Video unavailable This video is unavailable Go to Home';
        document.getElementById('movie_player').appendChild(err);
    });
    await tickNow(page);
    check('another error screen is not reported', (await botReports(page)).length === 2, await botReports(page));
    await page.evaluate(() => document.getElementById('unavailable').remove());

    // The player's own error screen (no response seen).
    await page.evaluate(() => {
        history.pushState({}, '', '/watch?v=screenBot01');
        // m.youtube's error overlay as seen on the emulator (December 2026).
        const err = document.createElement('div');
        err.className = 'player-error-overlay';
        err.innerHTML = '<div class="error-screen-interstitial"><yt-interstitial-view-model>Sign in to confirm you’re not a bot' +
            '<span>This helps protect our community. Learn more</span></yt-interstitial-view-model></div>';
        document.getElementById('movie_player').appendChild(err);
    });
    await tickNow(page);
    const screen = await botReports(page);
    check("reported from the player's error screen as a fallback", screen.length === 3 && screen[2].videoId === 'screenBot01' && screen[2].how === 'page', screen);
    check('counted', (await page.evaluate(() => window.__streamShield.internals.botCheck().seen)) >= 3);

    // The older error screen in another language: its link is found too.
    await page.evaluate(() => history.pushState({}, '', '/watch?v=jaBotVideo1'));
    await parse(botResponse('jaBotVideo1', 'ロボットではないことを確認するにはログインしてください'));
    await sleep(100);
    const ja = await botReports(page);
    check('reported in another language by its help link (older error screen)', ja.length === 4 && ja[3].videoId === 'jaBotVideo1', ja);
    await context.close();
}
{
    // Other refusals are not bot checks: not reported, not counted.
    const { context, page } = await openWatchPage();
    await page.evaluate(() => document.querySelector('video').pause());
    const parse = (o) => page.evaluate((o) => { JSON.parse(JSON.stringify(o)); }, o);
    const article = 'https://support.google.com/youtube/answer/3037019';
    const playerError = (status, reason, sub, url) => ({ responseContext: {}, playabilityStatus: { status, reason,
        errorScreen: { playerErrorMessageRenderer: { reason: { simpleText: reason },
            subreason: { runs: [{ text: sub }].concat(url ? [{ text: 'Learn more', navigationEndpoint: { urlEndpoint: { url } } }] : []) } } } },
        videoDetails: { videoId: 'abc123def45', title: 'Some video' } });
    const cases = [
        ['a general error linking the troubleshooting article', playerError('ERROR', 'Something went wrong', 'Refresh or try again later. ', article)],
        ['an error linking its sign-in section, without LOGIN_REQUIRED', playerError('UNPLAYABLE', 'Video unavailable', '', BOT_LINK)],
        ['a copyright block naming a robot company', playerError('UNPLAYABLE', 'Video unavailable',
            'This video contains content from RobotCache, who has blocked it on copyright grounds', null)],
        ['a copyright block naming "Robot Records"', playerError('UNPLAYABLE', 'Video unavailable',
            'This video contains content from Robot Records, who has blocked it on copyright grounds', null)],
        ['a private video', playerError('LOGIN_REQUIRED', 'This video is private', 'Sign in if you\'ve been granted access to this video', null)],
        ['a private video linking the article', playerError('LOGIN_REQUIRED', 'This video is private', '', article)],
        ["m.youtube's \"not available on your mobile browser\"", { responseContext: {}, playabilityStatus: { status: 'UNPLAYABLE',
            reason: 'This content isn\u2019t available on your mobile browser', errorScreen: { playerErrorMessageRenderer: {
                reason: { simpleText: 'This content isn\u2019t available on your mobile browser' },
                subreason: { runs: [{ text: 'Open the YouTube app', navigationEndpoint: { urlEndpoint: {
                    url: 'intent://www.youtube.com/watch?v=abc123def45#Intent;package=com.google.android.youtube;scheme=https;end' } } }] } } } },
            videoDetails: { videoId: 'abc123def45' } }],
        // As MWEB sends its age check (fetched 2026-12-24, in Portuguese).
        ['an age check (MWEB interstitial)', { responseContext: {}, playabilityStatus: { status: 'LOGIN_REQUIRED', reason: 'Faça login para confirmar sua idade',
            errorScreen: { playerInterstitialRenderer: { content: { interstitialViewModel: {
                title: { content: 'Faça login para confirmar sua idade' },
                description: { content: 'Este vídeo pode ser impróprio para alguns usuários.' },
                primaryButton: { buttonViewModel: { onTap: { innertubeCommand: { commandMetadata: { webCommandMetadata: {
                    url: 'https://accounts.google.com/ServiceLogin?service=youtube&uilel=3&passive=true', webPageType: 'WEB_PAGE_TYPE_UNKNOWN' } },
                    signInEndpoint: { nextEndpoint: { urlEndpoint: { url: '' } } } } }, titleFormatted: { content: 'Fazer login' } } } } } } },
            desktopLegacyAgeGateReason: 1 }, videoDetails: { videoId: 'abc123def45' } }]
    ];
    for (const [, response] of cases) await parse(response);
    await sleep(100);
    await tickNow(page);
    check('not reported: ' + cases.map((c) => c[0]).join('; '), (await botReports(page)).length === 0, await botReports(page));
    check('and not counted', (await page.evaluate(() => window.__streamShield.internals.botCheck().seen)) === 0);

    // Error screens whose responses the hooks did not see: a copyright notice naming a robot, the
    // troubleshooting article alone.
    for (const [id, html] of [
        ['robotScreen', 'Video unavailable <span>This video contains content from Robot Records, who has blocked it on copyright grounds</span>'],
        ['linkScreen1', 'Something went wrong <a href="' + article + '">Learn more</a>']
    ]) {
        await page.evaluate(({ id, html }) => {
            history.pushState({}, '', '/watch?v=' + id);
            document.querySelectorAll('.player-error-overlay').forEach((e) => e.remove());
            const err = document.createElement('div');
            err.className = 'player-error-overlay';
            err.innerHTML = html;
            document.getElementById('movie_player').appendChild(err);
        }, { id, html });
        await tickNow(page);
    }
    check('error screens that are not the bot check are not reported', (await botReports(page)).length === 0, await botReports(page));
    await context.close();
}
{
    const { context, page } = await openWatchPage({ role: 'browse' });
    await page.evaluate((o) => { document.querySelector('video').pause(); JSON.parse(JSON.stringify(o)); }, botResponse('abc123def45', 'Sign in to confirm you’re not a bot'));
    await sleep(100);
    check('the browse page does not report bot checks', (await botReports(page)).length === 0);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Shorts tab (role shorts)');
const SHORT_ID = 'shortAAAAA1';
function shortPlayerResponse(id, channelId, author) {
    return { responseContext: {}, playabilityStatus: { status: 'OK' }, streamingData: { formats: [] },
        videoDetails: { videoId: id, title: 'Short ' + id, author, channelId, lengthSeconds: '30', viewCount: '5', keywords: ['k'] },
        microformat: { playerMicroformatRenderer: { category: 'Comedy' } },
        // Every Short's player response carries these, also without an ad (December 2026).
        adBreakHeartbeatParams: 'Q0FB' };
}
function shortsSequence(ids, extra = {}) {
    return Object.assign({ responseContext: {}, entries: ids.map((id) => ({ command: { reelWatchEndpoint: { videoId: id } } })),
        continuationEndpoint: { continuationCommand: { token: 'next' } } }, extra);
}
const APP_DIALOG = { showDialogCommand: { dialogViewModel: { customContent: { bkaEnforcementMessageViewModel: { title: 'Get the best experience' } } } } };
function shortsOverlay() {
    const cell = (id, label, text) => `<button-view-model class="ytwReelActionBarViewModelHostMobileActionButton"><label class="ytSpecButtonShapeWithLabelHost">` +
        `<button id="${id}" aria-label="${label}"><div><svg viewBox="0 0 24 24"><path d="M2 2h2"></path></svg></div></button>` +
        `<div class="ytSpecButtonShapeWithLabelLabel"><span>${text}</span></div></label></button-view-model>`;
    return `<reel-action-bar-view-model id="actionBar"><like-button-view-model class="ytLikeButtonViewModelHost ytwReelActionBarViewModelHostMobileActionButton">` +
        `<toggle-button-view-model><button-view-model><label class="ytSpecButtonShapeWithLabelHost">` +
        `<button id="shortLike" aria-pressed="false" aria-label="like this video along with 17 thousand other people"><div><svg viewBox="0 0 24 24"><path d="M1 1h2"></path></svg></div></button>` +
        `<div class="ytSpecButtonShapeWithLabelLabel"><span>17K</span></div></label></button-view-model></toggle-button-view-model></like-button-view-model>` +
        cell('shortComments', 'View 184 comments', '184') + cell('shortShare', 'Share this video', 'Share') +
        `</reel-action-bar-view-model>` +
        `<yt-reel-channel-bar-view-model><a href="/@shortchannel">@shortchannel</a><div class="ytReelChannelBarViewModelReelSubscribeButton">` +
        `<button-view-model><button id="shortSub">Subscribe</button></button-view-model></div></yt-reel-channel-bar-view-model>`;
}
function shortsPage() {
    const seq = shortsSequence(['ytShort0001', 'queued00002', 'ytShort0003'], { onResponseReceivedActions: [APP_DIALOG, { appendContinuationItemsAction: { continuationItems: [] } }] });
    return `<!doctype html><html><head><title>YouTube</title>
<script>
  window.__seq = JSON.parse(${JSON.stringify(JSON.stringify(seq))});
  var ytInitialPlayerResponse = ${JSON.stringify(shortPlayerResponse(SHORT_ID, 'UCshortchannel0000000001', 'Short Channel'))};
  window.__bg = ytInitialPlayerResponse.playabilityStatus.backgroundability;
  window.__ytTaps = 0; window.__touches = 0;
  window.addEventListener('touchstart', function () { window.__touches++; });
  // Stands for YouTube's router: a Short's link stays in the page.
  window.addEventListener('click', function (e) {
    var a = e.target.closest && e.target.closest('a[href^="/shorts/"]');
    if (a) { e.preventDefault(); history.replaceState({}, '', a.getAttribute('href')); window.__routed = a.getAttribute('href'); }
  });
</script></head><body class="page-shorts"><ytm-app>
<yt-top-bar-view-model><ytm-home-logo id="logo"><button aria-label="YouTube Home">YT</button></ytm-home-logo>
  <button aria-label="Search">S</button><button aria-label="More actions">M</button></yt-top-bar-view-model>
<div id="carousel-player-slot"><div class="video-wrapper" id="wrapper">
  <div id="movie_player" class="html5-video-player"><video src="/clip.webm" playsinline loop muted></video></div>
  <ytm-reel-player-overlay-renderer id="overlay">${shortsOverlay()}</ytm-reel-player-overlay-renderer>
</div></div>
<a id="watchLink" href="/watch?v=regular0001">A video</a><a id="channelLink2" href="/@channelx">A channel</a><a id="otherShort" href="/shorts/shortCCCCC3">Another Short</a>
</ytm-app>
<script>['shortLike', 'shortComments', 'shortShare', 'shortSub'].forEach(function (id) {
  document.getElementById(id).addEventListener('click', function () { window.__ytTaps++; });
});</script>
</body></html>`;
}
async function openShortsPage(config = {}, beforeShield = null) {
    const context = await browser.newContext();
    const page = await context.newPage();
    await page.route('**/*', async (route) => {
        const url = new URL(route.request().url());
        if (url.pathname === '/clip.webm') return route.fulfill({ status: 200, headers: { 'Content-Type': 'video/webm' }, body: clip });
        if (url.pathname.startsWith('/shorts')) return route.fulfill({ status: 200, contentType: 'text/html', body: shortsPage() });
        return route.fulfill({ status: 404, body: '' });
    });
    await page.addInitScript(bridgeInit({ adBlock: true, bgPlay: false, speed: 1.0, pip: false, sponsorSkip: false, autoplay: false,
        role: 'shorts', appVisible: true, pageShown: true, pull: 'off', nativePull: false, hideShorts: false, originalAudio: true, ...config }));
    if (beforeShield) await page.addInitScript(beforeShield);
    await page.addInitScript(shieldJs);
    await page.goto('https://m.youtube.com/shorts/' + SHORT_ID);
    await page.waitForFunction(() => !!document.getElementById('ss-dislike'), null, { timeout: 5000 }).catch(() => {});
    return { context, page };
}
{
    const { context, page } = await openShortsPage({ shortsQueue: ['queued00001', 'queued00002', SHORT_ID, 'bad id!', 'queued00001'] });
    const seq = await page.evaluate(() => ({ ids: window.__seq.entries.map((e) => e.command.reelWatchEndpoint.videoId),
        dialogs: window.__seq.onResponseReceivedActions.length }));
    check("the app's Shorts go first (not the one on screen, nor twice), then YouTube's",
        seq.ids.join(',') === 'queued00001,queued00002,ytShort0001,ytShort0003', seq.ids);
    check('"Watch in YouTube app" dialog taken out of the sequence, other actions kept', seq.dialogs === 1, seq);
    const again = await page.evaluate((s) => JSON.parse(JSON.stringify(s)).entries.length, shortsSequence(['later000001']));
    check('only the first sequence of the page is steered', again === 1, again);
    check('heartbeat parameters alone are not counted as a blocked ad', (await adEvents(page)).length === 0, await adEvents(page));
    check('a Short is not made backgroundable (no background play)', (await page.evaluate(() => window.__bg)) === undefined);

    const look = await page.evaluate(() => {
        const dis = document.getElementById('ss-dislike');
        const b = dis && dis.querySelector('button');
        return {
            after: !!dis && dis.previousElementSibling === document.querySelector('like-button-view-model'),
            label: b && b.getAttribute('aria-label'), text: dis && dis.textContent.trim(),
            likePath: document.querySelector('#shortLike path').getAttribute('d').slice(0, 8),
            disPath: b && b.querySelector('path').getAttribute('d').slice(0, 8),
            logo: getComputedStyle(document.getElementById('logo')).visibility,
            bg: getComputedStyle(document.documentElement).backgroundColor,
            cls: document.documentElement.classList.contains('ss-shorts-tab')
        };
    });
    check('a Dislike goes under Like', look.after && look.label === 'Dislike this video' && look.text === 'Dislike', look);
    check('Like and Dislike are thumbs', look.likePath === 'M9 21h9c' && look.disPath === 'M15 3H6c', look);
    check('no YouTube logo; the page is black', look.logo === 'hidden' && look.bg === 'rgb(0, 0, 0)' && look.cls, look);

    // YouTube builds the overlay anew for every Short: the Dislike is back within the same task.
    const rebuilt = await page.evaluate(async (html) => {
        document.getElementById('overlay').innerHTML = html;
        await new Promise((r) => setTimeout(r, 0));
        return { dislike: !!document.getElementById('ss-dislike'), thumb: document.querySelector('#shortLike path').getAttribute('d').slice(0, 8) };
    }, shortsOverlay());
    check('a rebuilt overlay gets its Dislike and thumb at once', rebuilt.dislike && rebuilt.thumb === 'M9 21h9c', rebuilt);
    await page.evaluate(() => ['shortLike', 'shortComments', 'shortShare', 'shortSub'].forEach(function (id) {
        document.getElementById(id).addEventListener('click', function () { window.__ytTaps++; });
    }));

    const taps = () => page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'likeTap').map((e) => e[1]));
    await page.click('#shortLike');
    await sleep(700);
    await page.click('#ss-dislike button');
    await sleep(100);
    const t = await taps();
    check('Like and Dislike on a Short go to the app', t.length === 2 && t[0].videoId === SHORT_ID && t[0].kind === 'like' && t[1].kind === 'dislike', t);
    await page.evaluate(() => { window.__likeStates = { shortAAAAA1: 'dislike' }; window.__streamShield.refreshLikeButtons(); });
    const state = await page.evaluate(() => ({
        like: document.getElementById('shortLike').getAttribute('aria-pressed'),
        dislike: document.querySelector('#ss-dislike button').getAttribute('aria-pressed'),
        filled: document.querySelector('#ss-dislike path').getAttribute('d').indexOf('zm4 0v12') !== -1
    }));
    check("the thumbs show the app's state (disliked: filled)", state.like === 'false' && state.dislike === 'true' && state.filled, state);
    await page.evaluate(() => { window.__likeStates = { shortAAAAA1: 'like' }; window.__streamShield.refreshLikeButtons(); });
    const plain = await page.evaluate(() => {
        const like = document.getElementById('shortLike');
        const dis = document.querySelector('#ss-dislike button');
        const colours = (b) => [b, ...b.querySelectorAll('*')].map((e) => getComputedStyle(e).color + ' ' + getComputedStyle(e).fill);
        return { filled: like.querySelector('path').getAttribute('d').slice(0, 15), text: getComputedStyle(like).color,
            fill: getComputedStyle(like.querySelector('path')).fill, colours: [...new Set(colours(like).concat(colours(dis)))].join(' | '),
            nested: document.querySelectorAll('reel-action-bar-view-model .ss-vote-fill').length };
    });
    check('a liked Short: a filled thumb in the text colour, no blue (and none of the video page\'s thumb)', plain.filled === 'M1 21h4V9H1v12z' &&
        plain.fill === plain.text && !/62, 166, 255/.test(plain.colours) && plain.nested === 0, plain);

    // The next Short's player response arrives ahead (prefetch): Subscribe still names this Short's channel.
    await page.evaluate((o) => JSON.parse(JSON.stringify(o)), shortPlayerResponse('shortBBBBB2', 'UCnextchannel00000000002', 'Next Channel'));
    await page.click('#shortSub');
    await sleep(150);
    const subs = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'subscribeTap').map((e) => e[1]));
    check("Subscribe names the channel of the Short on screen, not the next one's", subs.length === 1 && subs[0].id === 'UCshortchannel0000000001', subs);
    await page.click('#shortShare');
    await sleep(100);
    const shares = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'share').map((e) => e[1]));
    check("Share opens the app's share sheet with the Short's link", shares.length === 1 && shares[0] === 'https://www.youtube.com/shorts/' + 'shortAAAAA1', shares);
    check("YouTube's own handlers never see those taps", (await page.evaluate(() => window.__ytTaps)) === 0, await page.evaluate(() => window.__ytTaps));
    await page.dispatchEvent('#shortLike', 'touchstart');
    check('touches on the buttons still reach the page (a swipe may start there)', (await page.evaluate(() => window.__touches)) === 1);

    await page.click('#watchLink');
    await page.click('#channelLink2');
    await page.click('#otherShort');
    await sleep(100);
    const routed = await page.evaluate(() => ({ log: window.__bridgeLog.filter((e) => e[0] === 'openVideo' || e[0] === 'openBrowse').map((e) => e[0] + ' ' + e[1]), routed: window.__routed }));
    check('a video opens in the player page, a channel in the browse page, a Short stays here',
        routed.log.length === 2 && /^openVideo .*watch\?v=regular0001/.test(routed.log[0]) && /^openBrowse .*\/@channelx/.test(routed.log[1]) && routed.routed === '/shorts/shortCCCCC3', routed);
    await page.evaluate(() => history.replaceState({}, '', '/shorts/shortAAAAA1'));

    // Back: YouTube's sheet (#bottom-sheet in the address), then a panel's Close, then nothing.
    check('Back with nothing open: false', (await page.evaluate(() => window.__streamShield.shortsBack())) === false);
    await page.evaluate(() => history.pushState({}, '', location.pathname + '#bottom-sheet'));
    const sheet = await page.evaluate(() => window.__streamShield.shortsBack());
    await sleep(150);
    check('Back closes a sheet the way YouTube does', sheet === true && (await page.evaluate(() => location.hash)) === '', await page.evaluate(() => location.href));
    // YouTube's search box (#searching): a search goes to the browse page and the box closes.
    await page.evaluate(() => {
        history.pushState({}, '', location.pathname + '#searching');
        const input = document.createElement('input');
        input.className = 'ytSearchboxComponentInput yt-searchbox-input';
        input.placeholder = 'Search YouTube';
        input.value = 'cute cats';
        document.body.appendChild(input);
        input.focus();
        input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }));
    });
    await sleep(200);
    const searched = await page.evaluate(() => ({ hash: location.hash, browse: window.__bridgeLog.filter((e) => e[0] === 'openBrowse').map((e) => e[1]).pop() }));
    check('a search in the Shorts tab opens in the browse page and the search box closes',
        /\/results\?search_query=cute%20cats$/.test(searched.browse || '') && searched.hash === '', searched);
    await page.evaluate(() => history.pushState({}, '', location.pathname + '#searching'));
    const closedSearch = await page.evaluate(() => window.__streamShield.shortsBack());
    await sleep(150);
    check('Back closes the search box', closedSearch === true && (await page.evaluate(() => location.hash)) === '');
    await page.evaluate(() => {
        const p = document.createElement('ytm-engagement-panel-section-list-renderer');
        p.style.cssText = 'display:block;height:300px';
        const close = document.createElement('button');
        close.setAttribute('aria-label', 'Close');
        close.addEventListener('click', () => p.remove());
        p.appendChild(close);
        document.body.appendChild(p);
    });
    const panel = await page.evaluate(() => window.__streamShield.shortsBack());
    check('Back closes the comments panel', panel === true && (await page.evaluate(() => !document.querySelector('ytm-engagement-panel-section-list-renderer'))));

    // "Save to playlist" in YouTube's menu of the Short: the app's sheet, not YouTube's sign-in.
    await page.evaluate(() => {
        window.__ytSave = 0; window.__ytCaptions = 0;
        history.pushState({}, '', location.pathname + '#bottom-sheet');
        const menu = document.createElement('div');
        menu.id = 'ytMenu';
        menu.setAttribute('role', 'dialog');
        const item = (id, text, counter) => {
            const el = document.createElement('yt-list-item-view-model');
            el.id = id;
            el.style.cssText = 'display:block;height:48px';
            const inner = document.createElement('div');
            const label = document.createElement('span');
            label.className = 'label';
            label.textContent = text;
            inner.appendChild(label);
            el.appendChild(inner);
            el.addEventListener('click', () => { window[counter]++; });
            return el;
        };
        menu.appendChild(item('saveItem', 'Save to playlist', '__ytSave'));
        menu.appendChild(item('captionsItem', 'Captions', '__ytCaptions'));
        document.body.appendChild(menu);
    });
    await page.click('#saveItem .label');
    await sleep(250);
    await page.click('#captionsItem .label');
    await sleep(50);
    const saved = await page.evaluate(() => ({ log: window.__bridgeLog.filter((e) => e[0] === 'saveVideo').map((e) => e[1]),
        yt: window.__ytSave, captions: window.__ytCaptions, hash: location.hash }));
    check("Save to playlist in a Short's menu opens the app's sheet for that Short, and the menu closes",
        saved.log.length === 1 && saved.log[0] === SHORT_ID && saved.yt === 0 && saved.hash === '', saved);
    check("the menu's other items stay YouTube's", saved.captions === 1, saved);
    await page.evaluate(() => document.getElementById('ytMenu').remove());

    // A comment's Like in the panel Shorts open stays YouTube's (it would have liked the Short).
    await page.evaluate(() => {
        window.__commentLikes = 0;
        const panel = document.createElement('engagement-panel-view-model');
        panel.style.cssText = 'display:block';
        const comment = document.createElement('comment-view-model');
        const host = document.createElement('like-button-view-model');
        const b = document.createElement('button');
        b.id = 'commentLike';
        b.textContent = 'like';
        b.addEventListener('click', () => { window.__commentLikes++; });
        host.appendChild(b);
        comment.appendChild(host);
        panel.appendChild(comment);
        document.body.appendChild(panel);
        // Elsewhere, but labelled as a comment's.
        const other = document.createElement('like-button-view-model');
        const b2 = document.createElement('button');
        b2.id = 'replyLike';
        b2.setAttribute('aria-label', 'Like this comment along with 3 other people');
        b2.addEventListener('click', () => { window.__commentLikes++; });
        other.appendChild(b2);
        document.body.appendChild(other);
    });
    const likesBefore = (await taps()).length;
    await page.click('#commentLike');
    await sleep(700);
    await page.click('#replyLike');
    await sleep(100);
    const commentLikes = await page.evaluate(() => window.__commentLikes);
    check("a comment's Like on a Short stays YouTube's", (await taps()).length === likesBefore && commentLikes === 2, { taps: await taps(), commentLikes });
    await page.evaluate(() => { document.querySelector('engagement-panel-view-model').remove(); document.getElementById('replyLike').parentNode.remove(); });

    // In-page opening of another Short; a video is not opened here.
    const opens = await page.evaluate(() => [
        window.__streamShield.openInPage('https://m.youtube.com/shorts/shortAAAAA1'),
        window.__streamShield.openInPage('https://m.youtube.com/watch?v=regular0001'),
        window.__streamShield.openInPage('https://www.youtube.com/shorts/shortDDDDD4?feature=share')
    ]);
    check('openInPage: the same Short, no video, another Short in the page', opens.join(',') === 'same,no,ok' && (await page.evaluate(() => window.__routed)) === '/shorts/shortDDDDD4', opens);
    await page.evaluate(() => history.replaceState({}, '', '/shorts/shortAAAAA1'));

    // Played a while: no topics or related lists for the app, and YouTube's own speed stays.
    await page.evaluate(() => { const v = document.querySelector('video'); v.muted = false; return v.play().catch(() => {}); });
    await sleep(600);
    await page.evaluate(() => { document.querySelector('video').playbackRate = 1.5; });
    await sleep(1800);
    const quiet = await page.evaluate(() => ({ kinds: [...new Set(window.__bridgeLog.map((e) => e[0]))],
        rate: document.querySelector('video').playbackRate,
        state: (window.__bridgeLog.filter((e) => e[0] === 'state').pop() || [])[1] }));
    check('no topics, related lists or speed reports from Shorts', !quiet.kinds.includes('topics') && !quiet.kinds.includes('related') && !quiet.kinds.includes('speed'), quiet.kinds);
    check("YouTube's speed is left as it is", quiet.rate === 1.5, quiet.rate);
    check('the state names the Short and its channel', !!quiet.state && quiet.state.videoId === SHORT_ID && quiet.state.channelId === 'UCshortchannel0000000001', quiet.state);
    await context.close();
}
for (const role of ['shorts', 'player']) {
    // A play/pause control tap the page "missed": the player page applies it (section 7), the
    // Shorts tab leaves taps to YouTube's reel player (no search of the carousel at each swipe).
    const { context, page } = await openShortsPage({ role, shortsQueue: [] });
    await page.evaluate(() => {
        const v = document.querySelector('video');
        v.muted = true;
        const b = document.createElement('button');
        b.className = 'play-pause';
        b.setAttribute('aria-label', 'Pause video');
        b.style.cssText = 'position:fixed;left:10px;top:10px;width:60px;height:60px;z-index:99';
        document.getElementById('movie_player').appendChild(b);
        return v.play().catch(() => {});
    });
    await sleep(300);
    await page.mouse.click(40, 40);
    await sleep(700);
    const paused = await page.evaluate(() => document.querySelector('video').paused);
    if (role === 'shorts') check('the Shorts tab does not apply missed play/pause taps (YouTube does)', paused === false, paused);
    else check('the player page still applies a missed play/pause tap', paused === true, paused);
    await context.close();
}
for (const pausedAgain of [false, true]) {
    // Back to the app on the Shorts tab: YouTube's Shorts player lets go of the video while the
    // page is hidden and loads it again, paused, when it is shown. The app's play, sent before
    // the page shows, plays it once YouTube has it again (it stayed paused at 0:00 on the
    // emulator); a pause from the app before that keeps it paused.
    const fakeVisibility = () => {
        // Stands for Chromium's page visibility (read through Document.prototype, as shield.js does).
        window.__vis = 'visible';
        Object.defineProperty(Document.prototype, 'visibilityState', { configurable: true, get() { return window.__vis; } });
        Object.defineProperty(Document.prototype, 'hidden', { configurable: true, get() { return window.__vis === 'hidden'; } });
    };
    const { context, page } = await openShortsPage({ shortsQueue: [] }, fakeVisibility);
    await page.evaluate(async () => {
        const v = document.querySelector('video');
        // Stands for YouTube's Shorts player: hidden, the video goes; shown, it is loaded again
        // at the same point and left paused.
        window.addEventListener('visibilitychange', () => {
            if (document.visibilityState === 'hidden') {
                window.__savedAt = v.currentTime;
                v.removeAttribute('src');
                v.load();
            } else {
                v.addEventListener('loadedmetadata', () => { v.currentTime = window.__savedAt; }, { once: true });
                v.src = '/clip.webm';
            }
        }, true);
        v.muted = true;
        await v.play().catch(() => {});
    });
    await sleep(600);
    const hidden = await page.evaluate((pauseAfter) => {
        const v = document.querySelector('video');
        window.__vis = 'hidden';
        document.dispatchEvent(new Event('visibilitychange'));
        // The app: the Short pauses as the app goes, and plays as it comes back (onStart, before
        // the page is shown); or pauses once more.
        window.__streamShield.pause();
        window.__streamShield.play();
        if (pauseAfter) window.__streamShield.pause();
        return { paused: v.paused, saved: window.__savedAt };
    }, pausedAgain);
    await sleep(300);
    const whileHidden = await page.evaluate(() => ({ paused: document.querySelector('video').paused, wait: window.__streamShield.internals.shortsPlay() }));
    await page.evaluate(() => { window.__vis = 'visible'; document.dispatchEvent(new Event('visibilitychange')); });
    await sleep(1500);
    const shown = await page.evaluate(() => {
        const v = document.querySelector('video');
        return { paused: v.paused, t: v.currentTime, wait: window.__streamShield.internals.shortsPlay() };
    });
    if (!pausedAgain) {
        check('Shorts tab: a play sent while hidden waits (nothing plays hidden)', hidden.saved > 0 && whileHidden.paused && whileHidden.wait.pending, { hidden, whileHidden });
        check('Shorts tab: ... and plays once the page is shown and YouTube has the video again',
            !shown.paused && shown.t >= hidden.saved && !shown.wait.pending && shown.wait.started === 1, { hidden, shown });
    } else {
        check("Shorts tab: the app's pause after it keeps the Short paused", shown.paused && !whileHidden.wait.pending && !shown.wait.pending, { whileHidden, shown });
    }
    await context.close();
}
for (const hideShorts of [false, true]) {
    // A Short in the shelf under a video (player page): with "Hide Shorts" off it goes to the
    // app (the Shorts tab), with it on it stays YouTube's (plays in this page, as before).
    const { context, page } = await openWatchPage({ role: 'player', hideShorts });
    await page.evaluate(() => {
        window.__routedShort = '';
        const a = document.createElement('a');
        a.id = 'shelfShort';
        a.href = '/shorts/shelfShort1';
        a.textContent = 'A Short';
        a.style.cssText = 'display:block;height:40px';
        document.body.appendChild(a);
        // Stands for YouTube's router.
        a.addEventListener('click', (e) => { e.preventDefault(); window.__routedShort = a.getAttribute('href'); });
    });
    await page.click('#shelfShort');
    await sleep(100);
    const r = await page.evaluate(() => ({ open: window.__bridgeLog.filter((e) => e[0] === 'openVideo').map((e) => e[1]), routed: window.__routedShort }));
    if (!hideShorts) check('Hide Shorts off: a Short under a video opens in the Shorts tab',
        r.open.length === 1 && /\/shorts\/shelfShort1$/.test(r.open[0]) && r.routed === '', r);
    else check('Hide Shorts on: a Short under a video stays in the player page', r.open.length === 0 && r.routed === '/shorts/shelfShort1', r);
    await context.close();
}
{
    // Nothing of the app's own: YouTube's sequence as it is.
    const { context, page } = await openShortsPage({ shortsQueue: [] });
    const ids = await page.evaluate(() => window.__seq.entries.map((e) => e.command.reelWatchEndpoint.videoId));
    check("without the app's Shorts YouTube's sequence is unchanged", ids.join(',') === 'ytShort0001,queued00002,ytShort0003', ids);
    await context.close();
}
{
    // The player page leaves Shorts' look and order alone.
    const { context, page } = await openShortsPage({ role: 'player', shortsQueue: ['queued00001'] });
    const r = await page.evaluate(() => ({ ids: window.__seq.entries.length, dislike: !!document.getElementById('ss-dislike'),
        cls: document.documentElement.classList.contains('ss-shorts-tab'), bg: !!window.__bg }));
    check('the player page: no steering, no Dislike copy, Shorts backgroundable as videos', r.ids === 3 && !r.dislike && !r.cls && r.bg, r);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Blocked channels and word filters');
const BLOCKED_ID = 'UCblocked000000000000001';
const OTHER_ID = 'UCother00000000000000001';
const FILTERS = {
    channels: [{ i: BLOCKED_ID, n: 'Blocked Channel' }, { h: '@HandleOnly', n: 'Handle Person' }, { n: 'Lone Name' },
        { i: 'UCaaaaaaaaaaaaaaaaaaaaaa', n: 'Same Name' }],
    words: ['Minecraft', 'spoiler alert', 'c++', '#ad', 'кошка', '游戏', 'हिन्दी', "don't", '💀'],
    ai: false
};
// The same cases as ContentFilterTest (both must hide the same videos).
const FILTER_TITLES = [
    ["MINECRAFT Let's Play", true], ['Minecrafting tips', false], ['Best minecraft-mods 2026', true], ["minecraft's secrets", true],
    ['Spoiler   Alert: the end', true], ['spoileralert', false], ['Learn C++ fast', true], ['ABC++ tricks', false],
    ['Great deal #ad', true], ['#adventure time', false], ['Моя КОШКА спит', true], ['Мои кошками', false],
    ['最好玩的游戏推荐', true], ['हिन्दी गाने', true], ['हिन्दीभाषी लोग', false], ['Don’t do this', true], ['the end 💀💀', true],
    ['𝐌𝐢𝐧𝐞𝐜𝐫𝐚𝐟𝐭 in bold', true], ['Ｍｉｎｅｃｒａｆｔ wide', true], ['A calm video', false], ['', false]
];
const FILTER_CHANNELS = [
    [['UCaaaaaaaaaaaaaaaaaaaaaa', '', 'anything'], true], [['UCbbbbbbbbbbbbbbbbbbbbbb', '', 'Same Name'], false],
    [['', '', 'same  name'], true], [['', '/@handleonly', ''], true], [['', 'HANDLEONLY', ''], true],
    [['UCcccccccccccccccccccccc', '', 'Lone  NAME'], true], [['', '@other', 'Same Name'], false], [['', '', ''], false]
];
// A reel endpoint's params as YouTube writes them: base64url of a protobuf holding the Short's channel id.
function reelParams(channelId) {
    return Buffer.concat([Buffer.from([0x08, 0x0c, 0xba, 0x01, 0x18]), Buffer.from(channelId), Buffer.from([0xd2, 0x01, 0x02, 0x41, 0x42])]).toString('base64url');
}
function fVideo(videoId, title, channelId, opts = {}) {
    const run = { text: opts.name || 'Channel ' + videoId };
    if (channelId) run.navigationEndpoint = { browseEndpoint: Object.assign({ browseId: channelId }, opts.handle ? { canonicalBaseUrl: '/' + opts.handle } : {}) };
    return { videoWithContextRenderer: { videoId, headline: { runs: [{ text: title }] }, shortBylineText: { runs: [run] },
        navigationEndpoint: { watchEndpoint: { videoId } } } };
}
function fShort(videoId, title, channelId) {
    return { shortsLockupViewModel: { entityId: 'shorts-shelf-item-' + videoId,
        onTap: { innertubeCommand: { reelWatchEndpoint: { videoId, params: reelParams(channelId) } } },
        overlayMetadata: { primaryText: { content: title } } } };
}
const ids = (list) => list.map((x) => {
    const r = x.videoWithContextRenderer || (x.richItemRenderer && x.richItemRenderer.content.videoWithContextRenderer) || x.shortsLockupViewModel ||
        x.playlistPanelVideoRenderer || x.playlistVideoRenderer;
    return r ? (r.videoId || r.onTap.innertubeCommand.reelWatchEndpoint.videoId) : Object.keys(x)[0];
});
{
    const { context, page } = await openWatchPage({ filters: FILTERS });
    const titles = await page.evaluate((cases) => cases.map((c) => window.__streamShield.internals.filterTitle(c[0])), FILTER_TITLES);
    const wrongTitles = FILTER_TITLES.filter((c, i) => titles[i] !== c[1]);
    check('titles match as ContentFilterTest does: whole words, any case, punctuation, other scripts', wrongTitles.length === 0, wrongTitles);
    const channels = await page.evaluate((cases) => cases.map((c) => window.__streamShield.internals.filterChannel(c[0][0], c[0][1], c[0][2])), FILTER_CHANNELS);
    const wrongChannels = FILTER_CHANNELS.filter((c, i) => channels[i] !== c[1]);
    check('channels match by id, handle, or name only when nothing else names them', wrongChannels.length === 0, wrongChannels);

    // Search results and their continuation.
    const search = { responseContext: {}, contents: { sectionListRenderer: { contents: [{ itemSectionRenderer: { contents: [
        fVideo('keep0000001', 'A calm video', OTHER_ID),
        fVideo('blkId000001', 'Anything', BLOCKED_ID),
        fVideo('blkHnd00001', 'Anything', 'UCzzzzzzzzzzzzzzzzzzzzzz', { handle: '@handleonly' }),
        fVideo('blkLone0001', 'Anything', '', { name: 'Lone Name' }),
        fVideo('keepSame001', 'Anything', 'UCbbbbbbbbbbbbbbbbbbbbbb', { name: 'Same Name' }),
        fVideo('blkWord0001', "MINECRAFT Let's Play", OTHER_ID),
        fVideo('keepWord001', 'Minecrafting tips', OTHER_ID),
        { gridShelfViewModel: { contents: [fShort('shortBlk02x', 'fun', BLOCKED_ID), fShort('shortWrd02x', 'minecraft', OTHER_ID)] } },
        { gridShelfViewModel: { contents: [fShort('shortBlk01x', 'fun', BLOCKED_ID), fShort('shortOk001x', 'fun', OTHER_ID), fShort('shortWrd01x', 'the end 💀', OTHER_ID)] } }
    ] } }, { itemSectionRenderer: { contents: [fVideo('blkSec00001', 'Minecraft', OTHER_ID)] } },
    { itemSectionRenderer: { contents: [fVideo('blkSec00002', 'Minecraft', OTHER_ID), { continuationItemRenderer: { trigger: 'CONTINUATION_TRIGGER_ON_ITEM_SHOWN' } }] } }] } },
    onResponseReceivedCommands: [{ appendContinuationItemsAction: { continuationItems: [fVideo('blkCont0001', 'spoiler alert!!', OTHER_ID), fVideo('keepCont001', 'ok', OTHER_ID)] } }] };
    const s = await page.evaluate((text) => {
        const o = JSON.parse(text);
        const sections = o.contents.sectionListRenderer.contents;
        const items = sections[0].itemSectionRenderer.contents;
        return { items: items.map((x) => x.videoWithContextRenderer ? x.videoWithContextRenderer.videoId : 'shelf'),
            shorts: items[items.length - 1].gridShelfViewModel.contents.map((x) => x.shortsLockupViewModel.entityId),
            sections: sections.map((x) => x.itemSectionRenderer.contents.map((c) => Object.keys(c)[0]).join('+')),
            more: o.onResponseReceivedCommands[0].appendContinuationItemsAction.continuationItems.map((x) => x.videoWithContextRenderer.videoId) };
    }, JSON.stringify(search));
    check('search: blocked channels (id, handle, name alone) and filtered titles leave the results',
        s.items.join(',') === 'keep0000001,keepSame001,keepWord001,shelf' && s.more.join(',') === 'keepCont001', s);
    check("search: Shorts of a blocked channel (named in the Short's params) or with a filtered title leave their shelf",
        s.shorts.join(',') === 'shorts-shelf-item-shortOk001x', s);
    check('search: a shelf or section left empty goes too, a section with more to load stays',
        s.sections.length === 2 && s.sections[1] === 'continuationItemRenderer', s);

    // Under a video: the related list goes, the page's own parts and panels stay; autoplay skips a blocked pick.
    const next = { responseContext: {}, currentVideoEndpoint: { watchEndpoint: { videoId: 'abc123def45' } },
        contents: { singleColumnWatchNextResults: {
            results: { results: { contents: [
                { slimVideoMetadataSectionRenderer: { contents: [{ videoMetadataViewModel: { title: { content: 'My Minecraft video' } } },
                    { compactChannelBarViewModel: { channelBarHeader: { channelBarHeaderViewModel: { subscribeButton: { onTap: { browseEndpoint: { browseId: BLOCKED_ID } } } } } } }] } },
                { itemSectionRenderer: { contents: [fVideo('blkAuto0001', 'Blocked pick', BLOCKED_ID), fVideo('relOk000001', 'Related', OTHER_ID), fVideo('relWord0001', 'кошка и собака', OTHER_ID)] } }
            ] } },
            autoplay: { autoplay: { sets: [{ autoplayVideo: { watchEndpoint: { videoId: 'blkAuto0001' } } }] } }
        } },
        engagementPanels: [{ engagementPanelSectionListRenderer: { content: { sectionListRenderer: { contents: [{ itemSectionRenderer: { contents: [
            { commentThreadRenderer: { comment: { text: 'minecraft rocks' } } }, fVideo('inPanel0001', 'Minecraft in a panel', BLOCKED_ID)] } }] } } } }] };
    const n = await page.evaluate((text) => {
        const o = JSON.parse(text);
        const c = o.contents.singleColumnWatchNextResults.results.results.contents;
        const next = window.__streamShield.internals.nextByVideo.abc123def45;
        return { own: c[0].slimVideoMetadataSectionRenderer.contents.length, title: c[0].slimVideoMetadataSectionRenderer.contents[0].videoMetadataViewModel.title.content,
            related: c[1].itemSectionRenderer.contents.map((x) => x.videoWithContextRenderer.videoId),
            panel: o.engagementPanels[0].engagementPanelSectionListRenderer.content.sectionListRenderer.contents[0].itemSectionRenderer.contents.length,
            next: next && next.endpoint.videoId };
    }, JSON.stringify(next));
    check('under a video: blocked and filtered videos leave the related list', n.related.join(',') === 'relOk000001', n);
    const reportedList = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'related' && e[1].seed === 'abc123def45').map((e) => e[1].items.map((i) => i.id)));
    check("under a video: Home's For you still gets YouTube's related list whole (blocked channel and filtered word included)",
        reportedList.length === 1 && reportedList[0].join(',') === 'blkAuto0001,relOk000001,relWord0001,inPanel0001', reportedList);
    check("under a video: the page's own title and channel bar, and its panels (comments), are never touched",
        n.own === 2 && n.title === 'My Minecraft video' && n.panel === 2, n);
    check("autoplay: YouTube's pick from a blocked channel gives way to the first video left", n.next === 'relOk000001', n);

    // A playlist being played, and a playlist page, play as made.
    const pl = await page.evaluate((text) => {
        const o = JSON.parse(text);
        return { panel: o.contents.singleColumnWatchNextResults.playlist.playlist.contents.length, page: o.sidebar.playlistVideoListRenderer.contents.length };
    }, JSON.stringify({ responseContext: {}, contents: { singleColumnWatchNextResults: { playlist: { playlist: { contents: [
        { playlistPanelVideoRenderer: { videoId: 'plBlk000001', title: { simpleText: 'Minecraft' }, shortBylineText: { runs: [{ text: 'B', navigationEndpoint: { browseEndpoint: { browseId: BLOCKED_ID } } }] } } }] } } } },
        sidebar: { playlistVideoListRenderer: { contents: [{ playlistVideoRenderer: { videoId: 'plBlk000002', title: { runs: [{ text: 'Minecraft' }] } } }] } } }));
    check('a playlist being played and a playlist page keep their videos', pl.panel === 1 && pl.page === 1, pl);

    // A blocked channel's own page shows its own videos (word filters still apply); its guests go.
    const own = await page.evaluate((text) => {
        const o = JSON.parse(text);
        return o.contents.singleColumnBrowseResultsRenderer.tabs[0].tabRenderer.content.richGridRenderer.contents
            .map((x) => x.richItemRenderer.content.videoWithContextRenderer.videoId);
    }, JSON.stringify({ responseContext: {}, metadata: { channelMetadataRenderer: { externalId: BLOCKED_ID, title: 'Blocked Channel', vanityChannelUrl: 'http://www.youtube.com/@blocked' } },
        contents: { singleColumnBrowseResultsRenderer: { tabs: [{ tabRenderer: { content: { richGridRenderer: { contents: [
            { richItemRenderer: { content: fVideo('own00000001', 'Own upload', BLOCKED_ID) } },
            { richItemRenderer: { content: fVideo('ownWord0001', 'Own minecraft upload', BLOCKED_ID) } },
            { richItemRenderer: { content: fVideo('guest000001', 'A guest', 'UCaaaaaaaaaaaaaaaaaaaaaa') } }
        ] } } } }] } } }));
    check("a blocked channel's own page keeps its own videos, filtered words and other blocked channels still go", own.join(',') === 'own00000001', own);

    // The video itself (opened by link) is never touched.
    const player = await page.evaluate((text) => {
        const o = JSON.parse(text);
        return { id: o.videoDetails.videoId, title: o.videoDetails.title, status: o.playabilityStatus.status };
    }, JSON.stringify(Object.assign({}, PLAYER_RESPONSE_WITH_ADS, { videoDetails: Object.assign({}, PLAYER_RESPONSE_WITH_ADS.videoDetails, { channelId: BLOCKED_ID, title: 'Minecraft forever' }) })));
    check("a blocked channel's video opened by link keeps its player data (it plays)", player.id === 'abc123def45' && player.title === 'Minecraft forever' && player.status === 'OK', player);
    check('counted for diagnostics', (await page.evaluate(() => window.__streamShield.internals.filters().pruned)) >= 9);
    await context.close();
}
{
    // Items drawn before a block: hidden by the tidy pass; the page's own parts never.
    const { context, page } = await openWatchPage({ filters: { channels: [], words: ['zzzunused'] } });
    await page.evaluate((text) => {
        JSON.parse(text);
        const box = document.createElement('div');
        box.innerHTML = `
<ytm-single-column-watch-next-results-renderer>
  <ytm-slim-video-metadata-section-renderer id="ownSection"><yt-video-metadata-view-model><h2 id="ownTitle">Minecraft and more</h2></yt-video-metadata-view-model>
    <a href="/channel/UCdomlink000000000000001">The channel</a></ytm-slim-video-metadata-section-renderer>
  <ytm-item-section-renderer><lazy-list>
    <ytm-video-with-context-renderer id="d1"><a href="/watch?v=domJson0001"><img alt=""></a><h3>Video one</h3></ytm-video-with-context-renderer>
    <ytm-video-with-context-renderer id="d2"><a href="/watch?v=domLink0001"><img alt=""></a><h3>Video two</h3><a href="/channel/UCdomlink000000000000001">Linked</a></ytm-video-with-context-renderer>
    <ytm-video-with-context-renderer id="d3"><a href="/watch?v=domWord0001"><img alt=""></a><h3 class="media-item-headline">A MINECRAFT build</h3></ytm-video-with-context-renderer>
    <ytm-video-with-context-renderer id="d4"><a href="/watch?v=domOk000001"><img alt=""></a><h3>Fine</h3></ytm-video-with-context-renderer>
  </lazy-list></ytm-item-section-renderer>
</ytm-single-column-watch-next-results-renderer>
<yt-page-header-view-model id="header"><h1>Minecraft channel</h1><a href="/channel/UCdomlink000000000000001">x</a></yt-page-header-view-model>
<ytm-comment-thread-renderer id="comment"><ytm-video-with-context-renderer id="inComment"><a href="/watch?v=domJson0001"><img alt=""></a><h3>Minecraft</h3></ytm-video-with-context-renderer></ytm-comment-thread-renderer>`;
        document.body.appendChild(box);
    }, JSON.stringify({ responseContext: {}, contents: { itemSectionRenderer: { contents: [fVideo('domJson0001', 'Video one', 'UCdomjson000000000000001'), fVideo('domOk000001', 'Fine', OTHER_ID)] } } }));
    const all = ['ownSection', 'ownTitle', 'd1', 'd2', 'd3', 'd4', 'header', 'comment', 'inComment'];
    const before = await hidden(page, all);
    check('nothing is hidden before a block', Object.keys(before).every((k) => before[k] === false), before);
    await page.evaluate(() => window.__streamShield.setConfig({ filters: { channels: [{ i: 'UCdomjson000000000000001' }, { i: 'UCdomlink000000000000001' }], words: ['minecraft'] } }));
    const after = await hidden(page, all);
    check('drawn items are hidden at once: by the channel noted from the answer, by a channel link, by a word',
        after.d1 === true && after.d2 === true && after.d3 === true && after.d4 === false, after);
    check("the page's own title, its channel header and the comments are never hidden",
        after.ownSection === false && after.ownTitle === false && after.header === false && after.comment === false && after.inComment === false, after);
    // YouTube reuses the element for another video: shown again.
    await page.evaluate(() => document.querySelector('#d1 a').setAttribute('href', '/watch?v=domOk000002'));
    await tickNow(page);
    check('an element reused for another video shows again', (await hidden(page, ['d1'])).d1 === false);
    await page.evaluate(() => window.__streamShield.setConfig({ filters: { channels: [], words: [] } }));
    const cleared = await hidden(page, all);
    check('unblocked: everything shows again', Object.keys(cleared).every((k) => cleared[k] === false), cleared);
    check('no filtering mark left on the page', !(await page.evaluate(() => document.documentElement.classList.contains('ss-filtering'))));
    await context.close();
}
{
    // Drawn while nothing was filtered: m.youtube links the channel as /@handle, and the app blocks
    // by channel id. The handle's id comes from the answers' channel links (noted also then).
    const { context, page } = await openWatchPage({});
    await page.evaluate((text) => {
        JSON.parse(text);
        const item = (id, title, href, byline) => `<ytm-video-with-context-renderer id="${id}"><a href="/watch?v=${id}000"><img alt=""></a>` +
            `<div class="media-channel"><ytw-channel-thumbnail-with-link-renderer><a href="${href}" aria-label="Go to channel ${byline}"></a></ytw-channel-thumbnail-with-link-renderer></div>` +
            `<h3 class="media-item-headline"><span class="yt-core-attributed-string">${title}</span></h3>` +
            `<ytm-badge-and-byline-renderer><span class="ytmBadgeAndBylineRendererItemByline">${byline}</span><span class="ytmBadgeAndBylineRendererItemByline">5 views</span></ytm-badge-and-byline-renderer></ytm-video-with-context-renderer>`;
        const box = document.createElement('div');
        box.innerHTML = '<ytm-item-section-renderer>' +
            item('hndl0001', 'Video by handle', '/@HandleChan', 'Handle Chan') +
            item('hndl0002', 'Another by handle, never in an answer', '/@HandleChan/videos', 'Handle Chan') +
            item('lone0001', 'By a channel blocked by name alone', '/@SomeoneElse', 'Lone  name') +
            item('same0001', 'Same name, another channel', '/@OtherChan', 'Handle Chan') +
            '</ytm-item-section-renderer>';
        document.body.appendChild(box);
    }, JSON.stringify({ responseContext: {}, contents: { itemSectionRenderer: { contents: [
        fVideo('hndl0001000', 'Video by handle', 'UChandlechan000000000001', { handle: '@HandleChan', name: 'Handle Chan' })] } } }));
    const ids4 = ['hndl0001', 'hndl0002', 'lone0001', 'same0001'];
    check('nothing hidden while nothing is filtered', Object.values(await hidden(page, ids4)).every((v) => v === false));
    await page.evaluate(() => window.__streamShield.setConfig({ filters: { channels: [{ i: 'UChandlechan000000000001', n: 'Handle Chan' }, { n: 'Lone Name' }], words: [] } }));
    const h = await hidden(page, ids4);
    check('drawn before the block: a /@handle link is matched by the id noted for it', h.hndl0001 === true && h.hndl0002 === true, h);
    check('drawn before the block: the byline names a channel blocked by name alone', h.lone0001 === true, h);
    check('drawn before the block: another channel with the same name stays', h.same0001 === false, h);
    check('handles noted for diagnostics', (await page.evaluate(() => window.__streamShield.internals.filters().handles)) >= 1);
    await context.close();
}
{
    // A title YouTube translated: the page shows the original ("Original audio and titles"), and a
    // filtered word in it hides the video too, also in a continuation that came first.
    const { context, page } = await openWatchPage({ originalAudio: true, filters: { channels: [], words: ['meccha'] } },
        undefined, `localStorage.setItem('ss-titles-translated', String(Date.now()));`);
    await page.route(/www\.youtube\.com\/oembed/, (route) => {
        const id = new URL(new URL(route.request().url()).searchParams.get('url')).searchParams.get('v');
        const titles = { trVid000001: 'ESCONDE-ESCONDE NO MECCHA CHAMELEON!' };
        return route.fulfill({ status: titles[id] ? 200 : 404, contentType: 'application/json',
            headers: { 'Access-Control-Allow-Origin': 'https://m.youtube.com' },
            body: titles[id] ? JSON.stringify({ title: titles[id], author_name: 'X' }) : 'Not Found' });
    });
    const cont = (ids) => JSON.stringify({ responseContext: {}, onResponseReceivedCommands: [{ appendContinuationItemsAction: { continuationItems:
        ids.map((id) => fVideo(id, id === 'trVid000001' ? 'Hide-and-seek in Mecha Chameleon!' : 'Mecha robots', OTHER_ID)) } }] });
    const firstIds = await page.evaluate((text) => {
        const o = JSON.parse(text);
        const item = (id, title) => `<ytm-video-with-context-renderer id="item_${id}"><a href="/watch?v=${id}"><img alt=""></a>` +
            `<h3 class="media-item-headline"><span class="ytAttributedStringHost">${title}</span></h3></ytm-video-with-context-renderer>`;
        const box = document.createElement('div');
        box.innerHTML = item('trVid000001', 'Hide-and-seek in Mecha Chameleon!') + item('trVid000002', 'Mecha robots');
        document.body.insertBefore(box, document.body.firstChild);
        return o.onResponseReceivedCommands[0].appendContinuationItemsAction.continuationItems.map((x) => x.videoWithContextRenderer.videoId);
    }, cont(['trVid000001', 'trVid000002']));
    check('translated: kept while only the translation is known', firstIds.join(',') === 'trVid000001,trVid000002', firstIds);
    await tickNow(page);
    await sleep(400);
    await tickNow(page);
    const tr = await page.evaluate(() => ({ shown: document.querySelector('#item_trVid000001 span').textContent }));
    const trHidden = await hidden(page, ['item_trVid000001', 'item_trVid000002']);
    check('translated: hidden once the original with the word shows', tr.shown === 'ESCONDE-ESCONDE NO MECCHA CHAMELEON!' &&
        trHidden.item_trVid000001 === true && trHidden.item_trVid000002 === false, { tr, trHidden });
    const again = await page.evaluate((text) => JSON.parse(text).onResponseReceivedCommands[0].appendContinuationItemsAction.continuationItems
        .map((x) => x.videoWithContextRenderer.videoId), cont(['trVid000001', 'trVid000002']));
    check('translated: with the original known, the next answer leaves it out', again.join(',') === 'trVid000002', again);
    await context.close();
}
{
    // On a blocked channel's own page its videos stay, in more of the page too; a search opened from
    // there is read before the address changes and is filtered as any search.
    const { context, page } = await openWatchPage({ filters: { channels: [{ i: BLOCKED_ID }], words: [] } });
    const r = await page.evaluate(({ chan, search, more }) => {
        history.pushState({}, '', '/@blocked/videos');
        JSON.parse(chan);
        const s = JSON.parse(search).contents.sectionListRenderer.contents[0].itemSectionRenderer.contents.map((x) => x.videoWithContextRenderer.videoId);
        const m = JSON.parse(more).onResponseReceivedActions[0].appendContinuationItemsAction.continuationItems.map((x) => x.videoWithContextRenderer.videoId);
        return { search: s, more: m };
    }, {
        chan: JSON.stringify({ responseContext: {}, metadata: { channelMetadataRenderer: { externalId: BLOCKED_ID, title: 'Blocked Channel', vanityChannelUrl: 'http://www.youtube.com/@blocked' } },
            contents: { singleColumnBrowseResultsRenderer: { tabs: [] } } }),
        search: JSON.stringify({ responseContext: {}, contents: { sectionListRenderer: { contents: [{ itemSectionRenderer: { contents: [
            fVideo('srchBlk0001', 'From the blocked channel', BLOCKED_ID), fVideo('srchOk00001', 'Someone else', OTHER_ID)] } }] } } }),
        more: JSON.stringify({ responseContext: {}, onResponseReceivedActions: [{ appendContinuationItemsAction: { continuationItems: [
            fVideo('ownMore0001', 'More of its own', BLOCKED_ID)] } }] })
    });
    check("a search opened from a blocked channel's page leaves its videos out", r.search.join(',') === 'srchOk00001', r);
    check("more of the blocked channel's own page keeps its videos", r.more.join(',') === 'ownMore0001', r);
    await context.close();
}
{
    const { context, page } = await openWatchPage({ filters: FILTERS }, 'https://music.youtube.com/watch?v=abc123def45');
    const kept = await page.evaluate((text) => JSON.parse(text).contents.itemSectionRenderer.contents.length,
        JSON.stringify({ responseContext: {}, contents: { itemSectionRenderer: { contents: [fVideo('blkId000001', 'Minecraft', BLOCKED_ID)] } } }));
    check('YouTube Music: nothing is filtered', kept === 1, kept);
    await context.close();
}
{
    // The Shorts tab: sequence entries of blocked channels go; a filtered Short is skipped as it comes on screen.
    const { context, page } = await openShortsPage({ filters: { channels: [{ i: BLOCKED_ID }], words: ['minecraft'], ai: true } });
    const entry = (id, channel) => ({ command: { reelWatchEndpoint: channel ? { videoId: id, params: reelParams(channel) } : { videoId: id } } });
    const seq = await page.evaluate((text) => JSON.parse(text).entries.map((e) => e.command.reelWatchEndpoint.videoId),
        JSON.stringify({ responseContext: {}, entries: [entry('seqOk000001', OTHER_ID), entry('seqBlk00001', BLOCKED_ID), entry('seqNoPar001'),
            entry('aiShort0001', OTHER_ID), entry('cleanShort1', OTHER_ID), entry('back0000001', OTHER_ID), entry('back0000002', OTHER_ID)] }));
    check("Shorts tab: entries of a blocked channel leave every sequence YouTube sends",
        seq.join(',') === 'seqOk000001,seqNoPar001,aiShort0001,cleanShort1,back0000001,back0000002', seq);
    await page.evaluate(() => {
        const nav = document.createElement('shorts-carousel');
        nav.innerHTML = '<div class="hidden-a11y-nav ytShortsCarouselShortsA11yNav"><button class="ytShortsCarouselShortsA11yNavButton" id="navPrev">Previous video</button>' +
            '<button class="ytShortsCarouselShortsA11yNavButton" id="navNext">Next video</button></div>';
        document.body.appendChild(nav);
        window.__nav = [];
        document.getElementById('navPrev').addEventListener('click', () => window.__nav.push('prev'));
        document.getElementById('navNext').addEventListener('click', () => window.__nav.push('next'));
    });
    const reel = (id, title, ai) => JSON.stringify({ responseContext: {}, playerResponse: shortPlayerResponse(id, OTHER_ID, 'Other'),
        engagementPanels: ai ? [{ engagementPanelSectionListRenderer: { content: { structuredDescriptionContentRenderer: { items: [
            { howThisWasMadeSectionViewModel: { sectionTitle: { content: 'How this was made' }, bodyHeader: { content: 'Mit KI erstellt' },
                bodyText: { content: '…', commandRuns: [{ onTap: { innertubeCommand: { urlEndpoint: { url: '//support.google.com/youtube/answer/15447836?hl=de' } } } }]
                    // "Captured with a camera" (never seen live): also its own article.
                    .concat(ai === 'camera' ? [{ onTap: { innertubeCommand: { urlEndpoint: { url: '//support.google.com/youtube/answer/15446725?hl=de' } } } }] : []) } } }] } } } }] : [] })
        .replace('"Short ' + id + '"', JSON.stringify(title));
    const swipe = async (id, text) => {
        await page.evaluate(({ id, text }) => {
            if (text) JSON.parse(text);
            history.replaceState({}, '', '/shorts/' + id);
        }, { id, text });
        await sleep(150);
        return page.evaluate(() => window.__nav.slice());
    };
    // The Short the tab started on is never skipped, even once its channel is blocked.
    await page.evaluate(() => window.__streamShield.setConfig({ filters: { channels: [{ i: 'UCblocked000000000000001' }, { i: 'UCshortchannel0000000001' }], words: ['minecraft'], ai: true } }));
    await sleep(100);
    check('Shorts tab: the Short the tab started on is never skipped', (await page.evaluate(() => window.__nav.length)) === 0);
    let nav = await swipe('seqOk000001', reel('seqOk000001', 'Minecraft speedrun', false));
    check('Shorts tab: a Short with a filtered word is skipped forward as it comes on screen', nav.join(',') === 'next', nav);
    nav = await swipe('aiShort0001', reel('aiShort0001', 'A pretty cat', true));
    check('Shorts tab: a Short YouTube labels "Made with AI" (any language) is skipped with the switch on', nav.join(',') === 'next,next', nav);
    nav = await swipe('cleanShort1', reel('cleanShort1', 'A pretty cat', false));
    check('Shorts tab: other Shorts play', nav.join(',') === 'next,next', nav);
    nav = await swipe('camShort001', reel('camShort001', 'A pretty cat', 'camera'));
    check('Shorts tab: a disclosure that links the "Captured with a camera" article is not taken for AI', nav.join(',') === 'next,next', nav);
    await swipe('back0000002', reel('back0000002', 'Fine', false));
    nav = await swipe('back0000001', reel('back0000001', 'minecraft again', false));
    check('Shorts tab: swiping back onto a filtered Short skips it backwards', nav.join(',') === 'next,next,prev', nav);
    await page.evaluate(() => window.__streamShield.setConfig({ filters: { channels: [], words: [], ai: false } }));
    await page.evaluate((text) => JSON.parse(text), reel('aiShort0002', 'Another', true));
    nav = await swipe('aiShort0002', null);
    check('Shorts tab: with the switch off a Short made with AI plays', nav.join(',') === 'next,next,prev', nav);
    const stats = await page.evaluate(() => window.__streamShield.internals.filters());
    check('Shorts tab: counted for diagnostics', stats.reels === 1 && stats.skipped === 2 && stats.aiSkipped === 1, stats);
    // A Short the app opens is never skipped.
    await page.evaluate(() => window.__streamShield.setConfig({ filters: { channels: [], words: ['minecraft'], ai: false } }));
    await page.evaluate((text) => JSON.parse(text), reel('opened00001', 'Minecraft opened from a link', false));
    await page.evaluate(() => window.__streamShield.openInPage('https://m.youtube.com/shorts/opened00001'));
    await sleep(150);
    check('Shorts tab: a Short the app opened plays even when it matches', (await page.evaluate(() => window.__nav.length)) === 3);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Video quality (config.quality)');
// YouTube's player API as the live m.youtube.com has it (December 2026): the range asked for,
// the levels the video has, and the quality YouTube names (the range's top; Auto: its own pick).
const QUALITY_MOCK = `
  window.__qCalls = [];
  window.__q = 'hd720';
  window.__levels = ['hd1080', 'hd720', 'large', 'medium', 'small', 'tiny', 'auto'];
  HTMLDivElement.prototype.setPlaybackQualityRange = function (min, max) {
    window.__qCalls.push(min + '|' + max);
    window.__q = max === 'auto' ? 'medium' : max;
    // YouTube keeps the choice for later videos (0: auto).
    var h = { hd1080: 1080, hd720: 720, large: 480, medium: 360, small: 240, tiny: 144 }[max] || 0;
    localStorage.setItem('yt-player-quality', JSON.stringify({ data: JSON.stringify({ quality: h }) }));
  };
  HTMLDivElement.prototype.getAvailableQualityLevels = function () { return window.__levels.slice(); };
  HTMLDivElement.prototype.getPlaybackQuality = function () { return window.__q; };`;
{
    const calls = (page) => page.evaluate(() => window.__qCalls.slice());
    const last = async (page) => (await calls(page)).slice(-1)[0];
    const stored = (page) => page.evaluate(() => {
        const s = localStorage.getItem('yt-player-quality');
        return s ? JSON.parse(JSON.parse(s).data).quality : null;
    });
    const playingWithBuffer = (page) => page.waitForFunction(() => {
        const v = document.querySelector('video');
        return !v.paused && v.readyState >= 3 && v.buffered.length > 0 && v.buffered.end(v.buffered.length - 1) - v.currentTime >= 5;
    }, null, { timeout: 5000 });
    // Short quality timings (no widening, no release at a peak), then play until 5 s are loaded.
    const playWithShortTimes = async (page) => {
        await page.evaluate(() => { window.__streamShield.internals.setQualityTimes(300, 200, { widenAfter: 60000, releasePeak: 1e9 }); document.querySelector('video').play(); });
        await playingWithBuffer(page);
    };

    // A quality chosen for the network: YouTube's stored choice is set before its player starts,
    // and the video is asked for it when it loads (no reload).
    let { context, page } = await openWatchPage({ quality: 'large' }, undefined, QUALITY_MOCK);
    await page.waitForFunction(() => window.__qCalls.length > 0, null, { timeout: 3000 }).catch(() => {});
    const atStart = await page.evaluate(() => window.__storedQualityAtStart);
    check("page load: YouTube's stored choice is 480p before its scripts run",
        !!atStart && JSON.parse(JSON.parse(atStart).data).quality === 480, atStart);
    check('the video is asked for 480p when it loads, without a reload', (await calls(page)).join() === 'auto|large', await calls(page));

    // Another network (the app re-sends its config): its quality, again without a reload.
    await page.evaluate(() => window.__streamShield.setConfig({ quality: 'hd720' }));
    check('another network: its quality, without a reload', (await last(page)) === 'auto|hd720', await calls(page));
    await page.evaluate(() => { window.__streamShield.setConfig({ pageShown: false }); window.__streamShield.setConfig({ pageShown: true }); });
    check('other config changes leave the quality alone', (await calls(page)).length === 2, await calls(page));
    await page.evaluate(() => window.__streamShield.reportState());
    let state = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'state').pop()[1]);
    check('reported for Diagnostics: asked and YouTube\'s quality', state.qAsk === 'hd720' && state.qNow === 'hd720' && state.qLow === false, state);
    await page.evaluate(() => window.__streamShield.setConfig({ quality: 'auto' }));
    check('Auto again: YouTube chooses again (auto..auto)', (await last(page)) === 'auto|auto', await calls(page));
    await page.evaluate(() => window.__streamShield.setConfig({ quality: 'auto', appVisible: true }));
    check('Auto: left alone after that', (await calls(page)).length === 3, await calls(page));
    check("Auto: the app's mark on YouTube's stored choice is gone", (await page.evaluate(() => localStorage.getItem('ss-quality'))) === null);

    // Only the sound: the lowest after a while (not for a glance), and the picture back when seen.
    await page.evaluate(() => {
        window.__streamShield.internals.setQualityTimes(300, 200, { widenAfter: 60000, releasePeak: 1e9 });
        window.__streamShield.setConfig({ quality: 'large' });
        document.querySelector('video').play();
    });
    await playingWithBuffer(page);
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: false }));
    check('hidden: not switched at once', (await last(page)) === 'auto|large', await calls(page));
    await sleep(400);
    await page.evaluate(() => window.__streamShield.setConfig({}));     // as the heartbeat does
    check('only the sound for a while: the lowest the video has, without a reload', (await last(page)) === 'auto|tiny', await calls(page));
    await page.evaluate(() => window.__streamShield.reportState());
    state = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'state').pop()[1]);
    check('reported: the lowest while only the sound plays', state.qLow === true && state.qAsk === 'tiny', state);
    await sleep(300);
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: true }));
    check('seen again while it plays: the chosen quality at once (reloaded)', (await last(page)) === 'large|large', await calls(page));
    check('...and still playing', await page.evaluate(() => !document.querySelector('video').paused));
    // The reload played: the range is opened again, or YouTube could not lower the quality for the
    // rest of the video when the connection slows (a fixed level waits for data instead).
    await page.evaluate(() => { const v = document.querySelector('video'); v.dispatchEvent(new Event('emptied')); v.dispatchEvent(new Event('playing')); });
    check('the reload played: the range is opened again (auto..480p)', (await last(page)) === 'auto|large', await calls(page));
    await page.evaluate(() => window.__streamShield.reportState());
    state = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'state').pop()[1]);
    check('reported once seen: the last time only the sound played (level and how long)',
        state.qLow === false && state.qLowQ === 'tiny' && state.qLowMs >= 250 && state.qLowAt > 0, state);

    // PiP shows the video: never the lowest there.
    const before = (await calls(page)).length;
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: false, pip: true }));
    await sleep(400);
    await page.evaluate(() => window.__streamShield.setConfig({}));
    check('in PiP the video is seen: no lowest', (await calls(page)).length === before, await calls(page));
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: true, pip: false }));

    // A paused video is not switched; once it plays, it is.
    await page.evaluate(() => { document.querySelector('video').pause(); window.__streamShield.setConfig({ appVisible: false }); });
    await sleep(400);
    await page.evaluate(() => window.__streamShield.setConfig({}));
    check('paused: not switched to the lowest', (await calls(page)).length === before, await calls(page));
    await page.evaluate(() => document.querySelector('video').play());
    await playingWithBuffer(page);
    await page.evaluate(() => window.__streamShield.setConfig({}));
    check('playing again: switched to the lowest', (await last(page)) === 'auto|tiny', await calls(page));

    // A wait for data right after that switch: no more switches on this page (and no switch back).
    await page.evaluate(() => document.querySelector('video').dispatchEvent(new Event('waiting')));
    let q = await page.evaluate(() => window.__streamShield.internals.quality());
    check('a wait for data after the switch is counted and stops further switches', q.stalls === 1 && q.blocked && q.low, q);
    const afterStall = (await calls(page)).length;
    await page.evaluate(() => window.__streamShield.setConfig({}));
    check('...and the quality is kept while hidden', (await calls(page)).length === afterStall, await calls(page));
    await sleep(300);
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: true }));
    check('seen again: the chosen quality', (await last(page)) === 'large|large', await calls(page));
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: false }));
    await sleep(400);
    await page.evaluate(() => window.__streamShield.setConfig({}));
    check('hidden again on that page: no switch any more', (await last(page)) === 'large|large', await calls(page));
    await page.evaluate(() => window.__streamShield.reportState());
    state = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'state').pop()[1]);
    check('reported: the wait after the switch', state.qStall === 1, state);
    await context.close();

    // The heartbeat switches by itself (no timer of its own); a video without 144p gets its lowest.
    ({ context, page } = await openWatchPage({ quality: 'hd720' }, undefined, QUALITY_MOCK + `window.__levels = ['hd720', 'large', 'small', 'auto'];`));
    await playWithShortTimes(page);
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: false }));
    await page.waitForFunction(() => window.__qCalls.slice(-1)[0] === 'auto|small', null, { timeout: 7000 }).catch(() => {});
    check('the heartbeat switches to the lowest the video has (240p here)', (await last(page)) === 'auto|small', await calls(page));
    await context.close();

    // A page loaded while only the sound plays (autoplay in the background) starts at the lowest.
    ({ context, page } = await openWatchPage({ quality: 'large', appVisible: false }, undefined, QUALITY_MOCK));
    const hiddenStart = await page.evaluate(() => window.__storedQualityAtStart);
    check('page loaded while hidden: YouTube starts it at 144p',
        !!hiddenStart && JSON.parse(JSON.parse(hiddenStart).data).quality === 144, hiddenStart);
    await playWithShortTimes(page);
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: true }));
    check('seen: the chosen quality at once', (await last(page)) === 'large|large', await calls(page));
    await context.close();

    // The same with Auto: the picture comes back in the quality YouTube names, the next video is
    // YouTube's choice again.
    ({ context, page } = await openWatchPage({ appVisible: false }, undefined, QUALITY_MOCK));
    await playWithShortTimes(page);
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: true }));
    check('Auto, seen again: YouTube chooses, and its pick is loaded at once',
        (await calls(page)).slice(-2).join() === 'auto|auto,medium|medium', await calls(page));
    await page.evaluate(() => {
        history.pushState({}, '', '/watch?v=other123456');
        document.querySelector('video').dispatchEvent(new Event('loadedmetadata'));
    });
    check('Auto: the next video is YouTube\'s choice again', (await last(page)) === 'auto|auto', await calls(page));
    await page.evaluate(() => {
        history.pushState({}, '', '/watch?v=third123456');
        document.querySelector('video').dispatchEvent(new Event('loadedmetadata'));
    });
    check('Auto: and left alone after that', (await calls(page)).slice(-2).join() === 'medium|medium,auto|auto', await calls(page));
    await context.close();

    // ... and once that reload played, the range is opened again (YouTube's own choice) and the
    // fixed level is not left in YouTube's stored choice for later videos.
    ({ context, page } = await openWatchPage({ appVisible: false }, undefined, QUALITY_MOCK));
    await playWithShortTimes(page);
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: true }));
    await page.evaluate(() => { const v = document.querySelector('video'); v.dispatchEvent(new Event('emptied')); v.dispatchEvent(new Event('playing')); });
    check('Auto: the reload played, the range is opened again',
        (await calls(page)).slice(-3).join() === 'auto|auto,medium|medium,auto|auto', await calls(page));
    check("Auto: nothing of the app's is left in YouTube's stored choice",
        (await stored(page)) === null && (await page.evaluate(() => localStorage.getItem('ss-quality'))) === null, await stored(page));
    const autoCalls = (await calls(page)).length;
    await page.evaluate(() => {
        history.pushState({}, '', '/watch?v=other123456');
        document.querySelector('video').dispatchEvent(new Event('loadedmetadata'));
    });
    check('Auto: the next video is left to YouTube', (await calls(page)).length === autoCalls, await calls(page));
    await context.close();

    // A choice made in YouTube's own menu (Auto in the app) survives the lowest while only the
    // sound played, the picture coming back and the next video.
    const menu1080 = `localStorage.setItem('yt-player-quality', JSON.stringify({ data: JSON.stringify({ quality: 1080 }) }));`;
    ({ context, page } = await openWatchPage({}, undefined, QUALITY_MOCK + menu1080));
    await playWithShortTimes(page);
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: false }));
    await sleep(400);
    await page.evaluate(() => window.__streamShield.setConfig({}));
    check('menu choice: the lowest while only the sound plays', (await last(page)) === 'auto|tiny' && (await stored(page)) === 144, await calls(page));
    await sleep(300);
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: true }));
    check('menu choice: seen again, the picture back in the menu choice',
        (await calls(page)).slice(-2).join() === 'auto|hd1080,hd1080|hd1080', await calls(page));
    await page.evaluate(() => { const v = document.querySelector('video'); v.dispatchEvent(new Event('emptied')); v.dispatchEvent(new Event('playing')); });
    check('menu choice: the range opened again up to it', (await last(page)) === 'auto|hd1080', await calls(page));
    const marks = await page.evaluate(() => [localStorage.getItem('ss-quality'), localStorage.getItem('ss-quality-prev')]);
    check("menu choice: YouTube's stored choice is the menu's again, nothing of the app's left",
        (await stored(page)) === 1080 && marks[0] === null && marks[1] === null, { stored: await stored(page), marks });
    const menuCalls = (await calls(page)).length;
    await page.evaluate(() => {
        history.pushState({}, '', '/watch?v=other123456');
        document.querySelector('video').dispatchEvent(new Event('loadedmetadata'));
    });
    check('menu choice: the next video is left to YouTube (its menu choice)',
        (await calls(page)).length === menuCalls && (await stored(page)) === 1080, await calls(page));
    await context.close();
    // ... also when the page was loaded while only the sound played.
    ({ context, page } = await openWatchPage({ appVisible: false }, undefined, QUALITY_MOCK + menu1080));
    const menuStart = await page.evaluate(() => window.__storedQualityAtStart);
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: true }));
    check('menu choice: a page loaded hidden started at 144p, and seen the menu choice is back',
        JSON.parse(JSON.parse(menuStart).data).quality === 144 && (await stored(page)) === 1080, { menuStart, stored: await stored(page) });
    await context.close();

    // Seen again while paused (paused from the lock screen or a headset): what is fetched next is
    // the chosen quality at once, and the picture comes back when the video plays again.
    ({ context, page } = await openWatchPage({ quality: 'large' }, undefined, QUALITY_MOCK));
    await playWithShortTimes(page);
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: false }));
    await sleep(400);
    await page.evaluate(() => window.__streamShield.setConfig({}));
    await sleep(300);
    await page.evaluate(() => document.querySelector('video').pause());
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: true }));
    q = await page.evaluate(() => window.__streamShield.internals.quality());
    check('seen again while paused: 480p fetched next, no reload yet', (await last(page)) === 'auto|large' && q.pictureDue, { calls: await calls(page), q });
    await page.evaluate(() => document.querySelector('video').play());
    await page.waitForFunction(() => window.__qCalls.slice(-1)[0] === 'large|large', null, { timeout: 3000 }).catch(() => {});
    check('...played again: the picture back at once (reloaded)', (await last(page)) === 'large|large', await calls(page));
    await context.close();

    // Seen again but covered by the app's own screens: the reload waits until the video shows.
    ({ context, page } = await openWatchPage({ quality: 'large' }, undefined, QUALITY_MOCK));
    await playWithShortTimes(page);
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: false }));
    await sleep(400);
    await page.evaluate(() => window.__streamShield.setConfig({}));
    await sleep(300);
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: true, pageShown: false }));
    check('seen again but covered: no reload (nobody sees the picture)', (await last(page)) === 'auto|large', await calls(page));
    await page.evaluate(() => window.__streamShield.setConfig({ pageShown: true }));
    check('...shown: the picture back at once', (await last(page)) === 'large|large', await calls(page));
    await context.close();

    // Little of the lowest left to play when seen again: no reload, it plays out by itself.
    ({ context, page } = await openWatchPage({ quality: 'large' }, undefined, QUALITY_MOCK));
    await page.evaluate(() => { window.__streamShield.internals.setQualityTimes(300, 200, { widenAfter: 60000, releasePeak: 1e9, pictureMin: 1000 }); document.querySelector('video').play(); });
    await playingWithBuffer(page);
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: false }));
    await sleep(400);
    await page.evaluate(() => window.__streamShield.setConfig({}));
    await sleep(300);
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: true }));
    q = await page.evaluate(() => window.__streamShield.internals.quality());
    check('seen again with little of the lowest left: no reload', (await last(page)) === 'auto|large' && !q.pictureDue, { calls: await calls(page), q });
    await context.close();

    // Seen again before YouTube's player has its API (a page autoplay loaded while hidden): the
    // player that starts later reads the chosen quality, not the lowest, and the video gets it.
    const QUALITY_MOCK_LATE = QUALITY_MOCK.replace(/HTMLDivElement\.prototype\.(\w+) = /g, 'window.__late_$1 = ') + `
      window.__installQuality = function () {
        ['setPlaybackQualityRange', 'getAvailableQualityLevels', 'getPlaybackQuality'].forEach(function (k) { HTMLDivElement.prototype[k] = window['__late_' + k]; });
      };`;
    ({ context, page } = await openWatchPage({ quality: 'large', appVisible: false }, undefined, QUALITY_MOCK_LATE));
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: true }));
    check("seen again before the player is there: YouTube's stored choice is 480p again (not 144p)",
        (await stored(page)) === 480 && (await page.evaluate(() => localStorage.getItem('ss-quality-low'))) === null, await stored(page));
    await page.evaluate(() => window.__installQuality());
    await page.waitForFunction(() => window.__qCalls.length > 0, null, { timeout: 5000 }).catch(() => {});
    check('...and the video is asked for 480p once the player has its API', (await calls(page)).join() === 'auto|large', await calls(page));
    await context.close();

    // A wait for data right after a seek (a skipped segment, the app's resume) is not the switch's.
    ({ context, page } = await openWatchPage({ quality: 'large' }, undefined, QUALITY_MOCK));
    await playWithShortTimes(page);
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: false }));
    await sleep(400);
    await page.evaluate(() => window.__streamShield.setConfig({}));
    await page.evaluate(() => { const v = document.querySelector('video'); v.dispatchEvent(new Event('seeking')); v.dispatchEvent(new Event('waiting')); });
    q = await page.evaluate(() => window.__streamShield.internals.quality());
    check('a wait right after a seek is not counted against the switch', q.low && q.stalls === 0 && !q.blocked, q);
    await context.close();

    // A connection too slow for the cap: YouTube holds a chosen level until playback runs dry, so
    // the choice goes back to YouTube when little is loaded ahead ...
    ({ context, page } = await openWatchPage({ quality: 'large' }, undefined, QUALITY_MOCK));
    await page.evaluate(() => { window.__streamShield.internals.setQualityTimes(300, 200, { widenAfter: 60000, releasePeak: 1, releaseAhead: 0 }); document.querySelector('video').play(); });
    await playingWithBuffer(page);
    await page.evaluate(() => window.__streamShield.internals.watchQuality());
    check('enough loaded ahead: the cap is held', (await last(page)) === 'auto|large', await calls(page));
    await page.evaluate(() => { window.__streamShield.internals.setQualityTimes(300, 200, { releaseAhead: 1000 }); window.__streamShield.internals.watchQuality(); });
    q = await page.evaluate(() => window.__streamShield.internals.quality());
    check('little loaded ahead: the choice goes back to YouTube (auto..auto)', (await last(page)) === 'auto|auto' && q.released && q.releases === 1, { calls: await calls(page), q });
    await page.evaluate(() => window.__streamShield.reportState());
    state = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'state').pop()[1]);
    check('reported: the cap left to YouTube (slow connection)', state.qRel === true && state.qAsk === 'large', state);
    // ... a new video then starts with YouTube's own choice ...
    await page.evaluate(() => {
        history.pushState({}, '', '/watch?v=other123456');
        document.querySelector('video').dispatchEvent(new Event('loadedmetadata'));
    });
    check('the next video on that connection: YouTube chooses', (await last(page)) === 'auto|auto', await calls(page));
    // ... and the cap comes back once YouTube fetches above it with enough loaded ahead.
    await page.evaluate(() => {
        window.__q = 'hd720';
        window.__streamShield.internals.setQualityTimes(300, 200, { releaseAhead: 0, recapAhead: 1, recapAfter: 0 });
        window.__streamShield.internals.watchQuality();
    });
    q = await page.evaluate(() => window.__streamShield.internals.quality());
    check('YouTube above the cap again with enough ahead: capped again (no reload)', (await last(page)) === 'auto|large' && !q.released, { calls: await calls(page), q });
    // Another network: its quality is held again.
    await page.evaluate(() => {
        window.__streamShield.internals.setQualityTimes(300, 200, { releaseAhead: 1000 });
        window.__streamShield.internals.watchQuality();
        window.__streamShield.internals.setQualityTimes(300, 200, { releaseAhead: 0 });
        window.__streamShield.setConfig({ quality: 'hd720' });
    });
    q = await page.evaluate(() => window.__streamShield.internals.quality());
    check('another network after the cap was left to YouTube: its quality held again', (await calls(page)).slice(-2).join() === 'auto|auto,auto|hd720' && !q.released, { calls: await calls(page), q });
    await context.close();
    // ... and when playback waits for data (not right after a seek).
    ({ context, page } = await openWatchPage({ quality: 'large' }, undefined, QUALITY_MOCK));
    await page.evaluate(() => { window.__streamShield.internals.setQualityTimes(300, 200, { widenAfter: 60000, releasePeak: 1, releaseAhead: 0 }); document.querySelector('video').play(); });
    await playingWithBuffer(page);
    await page.evaluate(() => { const v = document.querySelector('video'); window.__streamShield.internals.watchQuality(); v.dispatchEvent(new Event('seeking')); v.dispatchEvent(new Event('waiting')); });
    check('a wait right after a seek keeps the cap', (await last(page)) === 'auto|large', await calls(page));
    await sleep(1600);
    await page.evaluate(() => { window.__streamShield.internals.watchQuality(); document.querySelector('video').dispatchEvent(new Event('waiting')); });
    check('playback waited for data with the cap: YouTube chooses', (await last(page)) === 'auto|auto', await calls(page));
    await context.close();

    // Auto leaves YouTube alone, also a choice made in YouTube's own menu.
    ({ context, page } = await openWatchPage({}, undefined,
        QUALITY_MOCK + `localStorage.setItem('yt-player-quality', JSON.stringify({ data: JSON.stringify({ quality: 1080 }) }));`));
    await page.evaluate(() => window.__streamShield.setConfig({ pageShown: true }));
    check('Auto: YouTube is not asked anything', (await calls(page)).length === 0, await calls(page));
    check("Auto: YouTube's own stored choice is left as it was", (await stored(page)) === 1080, await stored(page));
    await context.close();

    // Shorts opened in the player page are left alone.
    ({ context, page } = await openWatchPage({ quality: 'large' }, undefined, QUALITY_MOCK));
    await page.waitForFunction(() => window.__qCalls.length > 0, null, { timeout: 3000 }).catch(() => {});
    await page.evaluate(() => {
        history.pushState({}, '', '/shorts/short123456');
        document.querySelector('video').dispatchEvent(new Event('loadedmetadata'));
        window.__streamShield.setConfig({ quality: 'hd720' });
    });
    check('a Short in the player page: untouched', (await calls(page)).join() === 'auto|large', await calls(page));
    await page.evaluate(() => window.__streamShield.reportState());
    state = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'state').pop()[1]);
    check('a Short: no quality reported', state.qNow === '', state);
    await context.close();

    // YouTube Music (the owner's "music data saver", 27 Dec 2026): the app's chosen quality is
    // never applied there (YouTube Music's own choice), but while only the sound plays the lowest
    // is asked for, as on m.youtube; its queue and autoplay are not touched.
    ({ context, page } = await openWatchPage({ quality: 'large' }, 'https://music.youtube.com/watch?v=abc123def45', QUALITY_MOCK));
    await page.evaluate(() => { window.__streamShield.setConfig({ quality: 'hd720' }); });
    await page.evaluate(() => window.__streamShield.reportState());
    state = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'state').pop()[1]);
    check("YouTube Music, seen: the app's chosen quality is not applied", (await calls(page)).length === 0 && (await stored(page)) === null,
        { calls: await calls(page), stored: await stored(page) });
    // Its own quality is reported all the same (Diagnostics' Playback quality line): its player
    // holds the song (musicQualityPage).
    check("YouTube Music: its own quality is reported (Diagnostics)", state.qNow === 'hd720', state.qNow);
    await playWithShortTimes(page);
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: false }));
    check('YouTube Music, hidden: not switched at once', (await calls(page)).length === 0, await calls(page));
    await sleep(400);
    await page.evaluate(() => window.__streamShield.setConfig({}));     // as the heartbeat does
    check('YouTube Music, only the sound for a while: the lowest, without a reload', (await calls(page)).join() === 'auto|tiny', await calls(page));
    await page.evaluate(() => window.__streamShield.reportState());
    state = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'state').pop()[1]);
    check('YouTube Music: reported as the lowest while only the sound plays', state.qLow === true && state.qAsk === 'tiny' && state.qNow === 'tiny', state);
    const ytmPlace = await page.evaluate(() => [location.href, document.querySelector('video').paused]);
    check('YouTube Music: the song plays on where it was (queue and autoplay untouched)',
        ytmPlace[0] === 'https://music.youtube.com/watch?v=abc123def45' && ytmPlace[1] === false, ytmPlace);
    await sleep(300);
    // Seen again with the song's picture, not its video (a mini-player bar, or a song in song mode): no reload.
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: true }));
    check('YouTube Music, seen again without its video showing: its own choice again, no reload',
        (await calls(page)).join() === 'auto|tiny,auto|auto' && (await stored(page)) === null, await calls(page));
    await context.close();

    // ... seen again on its open song screen: the picture comes back (reloaded). The markup is
    // YouTube Music's as read over CDP on the emulator (27 Dec 2026): the song screen
    // ytmusic-player-page#player-page and the player ytmusic-player#player both carry
    // player-page-open and video-mode (video-mode stays in either playback-mode on the mobile site).
    const YTM_SONG_SCREEN = `document.addEventListener('DOMContentLoaded', function () {
            var pp = document.createElement('ytmusic-player-page');
            pp.id = 'player-page';
            pp.setAttribute('player-page-open', ''); pp.setAttribute('video-mode', '');
            pp.setAttribute('player-page-ui-state', 'FULL_PLAYER_VIEW'); pp.setAttribute('player-ui-state', 'PLAYER_PAGE_OPEN');
            var pl = document.createElement('ytmusic-player');
            pl.id = 'player';
            pl.setAttribute('video-mode', ''); pl.setAttribute('playback-mode', 'ATV_PREFERRED');
            pl.setAttribute('player-ui-state', 'PLAYER_PAGE_OPEN'); pl.setAttribute('player-page-open', '');
            pp.appendChild(pl);
            document.body.appendChild(pp);
        });`;
    ({ context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45', QUALITY_MOCK + YTM_SONG_SCREEN));
    await playWithShortTimes(page);
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: false }));
    await sleep(400);
    await page.evaluate(() => window.__streamShield.setConfig({}));
    await sleep(300);
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: true }));
    check('YouTube Music, seen again with its video on screen: the picture back at once',
        (await calls(page)).join() === 'auto|tiny,auto|auto,hd720|hd720', await calls(page));
    await context.close();

    // ... with Up next / Lyrics pulled up over the song screen (the video a small bar): not yet;
    // once the panel is down again, the heartbeat brings the picture back.
    ({ context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45', QUALITY_MOCK + YTM_SONG_SCREEN));
    await playWithShortTimes(page);
    await page.evaluate(() => {
        const pp = document.getElementById('player-page');
        pp.setAttribute('is-tabs-view', ''); pp.setAttribute('player-page-ui-state', 'TABS_VIEW');
        window.__streamShield.setConfig({ appVisible: false });
    });
    await sleep(400);
    await page.evaluate(() => window.__streamShield.setConfig({}));
    await sleep(300);
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: true }));
    check('YouTube Music, seen again with its panel up: no reload yet',
        (await calls(page)).join() === 'auto|tiny,auto|auto', await calls(page));
    await page.evaluate(() => {
        const pp = document.getElementById('player-page');
        pp.removeAttribute('is-tabs-view'); pp.setAttribute('player-page-ui-state', 'FULL_PLAYER_VIEW');
        window.__streamShield.internals.watchQuality();
    });
    check('...the panel let down: the picture back',
        (await calls(page)).join() === 'auto|tiny,auto|auto,hd720|hd720', await calls(page));
    await context.close();

    // A wait for data after the switch stops switches on YouTube Music for that song only: its
    // page lives for hours, so the next song may be switched again.
    ({ context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45', QUALITY_MOCK));
    await playWithShortTimes(page);
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: false }));
    await sleep(400);
    await page.evaluate(() => window.__streamShield.setConfig({}));
    await page.evaluate(() => document.querySelector('video').dispatchEvent(new Event('waiting')));
    q = await page.evaluate(() => window.__streamShield.internals.quality());
    check('YouTube Music: a wait after the switch stops switches for the song', q.stalls === 1 && q.blocked, q);
    await page.evaluate(() => {
        history.pushState({}, '', '/watch?v=nextsong123');
        document.querySelector('video').dispatchEvent(new Event('loadedmetadata'));
    });
    q = await page.evaluate(() => window.__streamShield.internals.quality());
    check('YouTube Music: the next song may be switched again', !q.blocked && q.videoId === 'nextsong123' && q.stalls === 1, q);
    await context.close();

    // A song page loaded while only the sound plays (autoplay's fallback) starts at the lowest,
    // and YouTube Music's choice is given back when seen.
    ({ context, page } = await openWatchPage({ appVisible: false }, 'https://music.youtube.com/watch?v=abc123def45', QUALITY_MOCK));
    const ytmHiddenStart = await page.evaluate(() => window.__storedQualityAtStart);
    check('YouTube Music page loaded while hidden: starts at 144p',
        !!ytmHiddenStart && JSON.parse(JSON.parse(ytmHiddenStart).data).quality === 144, ytmHiddenStart);
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: true }));
    check("YouTube Music, seen: its stored choice is its own again", (await stored(page)) === null && (await page.evaluate(() => localStorage.getItem('ss-quality'))) === null, await stored(page));
    await context.close();

    // The browse page never plays music: nothing there.
    ({ context, page } = await openWatchPage({ role: 'browse', appVisible: false }, 'https://music.youtube.com/watch?v=abc123def45', QUALITY_MOCK));
    await sleep(300);
    check('YouTube Music in the browse page: untouched', (await stored(page)) === null && (await calls(page)).length === 0, await calls(page));
    await context.close();

    // YouTube Music's audio format, for Diagnostics: the player's audio itag and its codec and bitrate.
    ({ context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45', QUALITY_MOCK + `
        HTMLDivElement.prototype.getVideoStats = function () { return { docid: 'abc123def45', afmt: window.__afmt || '', fmt: '243' }; };
        HTMLDivElement.prototype.getPlayerResponse = function () { return { streamingData: { adaptiveFormats: [
            { itag: 140, mimeType: 'audio/mp4; codecs="mp4a.40.2"', bitrate: 130350, averageBitrate: 129500 },
            { itag: 251, mimeType: 'audio/webm; codecs="opus"', bitrate: 160000, averageBitrate: 138241 }] } }; };`));
    let aud = await page.evaluate(() => window.__streamShield.internals.musicAudio());
    check('music audio: not known before the player names it', aud === '', aud);
    aud = await page.evaluate(() => { window.__afmt = '251'; return window.__streamShield.internals.musicAudio(); });
    check('music audio: Opus 251 at its average bitrate', aud === '251|opus|138', aud);
    await page.evaluate(() => window.__streamShield.reportState());
    state = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'state').pop()[1]);
    check('music audio: reported in the state', state.aud === '251|opus|138', state.aud);
    aud = await page.evaluate(() => { window.__afmt = '140'; return window.__streamShield.internals.musicAudio(); });
    check('music audio: AAC 140 named as such', aud === '140|mp4a|130', aud);
    // A read that fails for the same song (the player reloading has no afmt, or its docid is a
    // moment behind) keeps the last value; the state does not flip to '' and back.
    aud = await page.evaluate(() => { window.__afmt = ''; return window.__streamShield.internals.musicAudio(); });
    check('music audio: a failed read keeps the last value', aud === '140|mp4a|130', aud);
    await page.evaluate(() => window.__streamShield.reportState());
    state = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'state').pop()[1]);
    check('music audio: ...also in the state', state.aud === '140|mp4a|130', state.aud);
    // Another song: not known until its own read.
    aud = await page.evaluate(() => { history.pushState({}, '', '/watch?v=nextsong123'); window.__afmt = '251'; return window.__streamShield.internals.musicAudio(); });
    check('music audio: another song clears it until read', aud === '', aud);
    await context.close();
    ({ context, page } = await openWatchPage({}, undefined, QUALITY_MOCK + `
        HTMLDivElement.prototype.getVideoStats = function () { return { docid: 'abc123def45', afmt: '251' }; };`));
    await page.evaluate(() => window.__streamShield.reportState());
    state = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'state').pop()[1]);
    check('music audio: nothing reported for m.youtube videos', state.aud === '', state.aud);
    await context.close();

    // The Shorts tab (its own page) is left alone too.
    ({ context, page } = await openShortsPage({ quality: 'large' }, QUALITY_MOCK));
    await sleep(300);
    check('the Shorts tab: untouched', (await calls(page)).length === 0 && (await stored(page)) === null,
        { calls: await calls(page), stored: await stored(page) });
    await context.close();

    // The lowest is never left behind for what plays next: the app closed while only the sound
    // played (the Shorts tab, which shares YouTube's stored choice, must not start at 144p) ...
    const leftLow = `localStorage.setItem('yt-player-quality', JSON.stringify({ data: JSON.stringify({ quality: 144 }) }));
        localStorage.setItem('ss-quality', 'tiny'); localStorage.setItem('ss-quality-low', '1');`;
    ({ context, page } = await openShortsPage({}, QUALITY_MOCK + leftLow));
    check('the Shorts tab after the app was closed on the lowest: YouTube chooses again',
        (await stored(page)) === null && (await page.evaluate(() => localStorage.getItem('ss-quality-low'))) === null);
    await context.close();
    ({ context, page } = await openShortsPage({}, QUALITY_MOCK +
        `localStorage.setItem('yt-player-quality', JSON.stringify({ data: JSON.stringify({ quality: 480 }) })); localStorage.setItem('ss-quality', 'large');`));
    check("the Shorts tab: a quality the app chose is given back (Shorts in YouTube's own choice, not the last network's)",
        (await stored(page)) === null && (await page.evaluate(() => localStorage.getItem('ss-quality'))) === null, await stored(page));
    await context.close();
    ({ context, page } = await openShortsPage({}, QUALITY_MOCK +
        `localStorage.setItem('yt-player-quality', JSON.stringify({ data: JSON.stringify({ quality: 480 }) })); localStorage.setItem('ss-quality', 'large');
         localStorage.setItem('ss-quality-prev', JSON.stringify({ data: JSON.stringify({ quality: 1080 }) }));`));
    check("the Shorts tab: a choice from YouTube's menu that the app had replaced comes back", (await stored(page)) === 1080, await stored(page));
    await context.close();
    ({ context, page } = await openShortsPage({}, QUALITY_MOCK +
        `localStorage.setItem('yt-player-quality', JSON.stringify({ data: JSON.stringify({ quality: 720 }) }));`));
    check("the Shorts tab: YouTube's own stored choice (not the app's) is left as it is", (await stored(page)) === 720, await stored(page));
    await context.close();
    // ... nor when the player page left the video for a Short while only the sound played.
    ({ context, page } = await openWatchPage({ quality: 'large' }, undefined, QUALITY_MOCK));
    await playWithShortTimes(page);
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: false }));
    await sleep(400);
    await page.evaluate(() => window.__streamShield.setConfig({}));
    const lowMark = await page.evaluate(() => localStorage.getItem('ss-quality-low'));
    await page.evaluate(() => { history.pushState({}, '', '/shorts/short123456'); window.__streamShield.setConfig({ appVisible: true }); });
    check('left for a Short on the lowest, seen again: YouTube\'s stored choice is the chosen one again',
        lowMark === '1' && (await stored(page)) === 480 && (await page.evaluate(() => localStorage.getItem('ss-quality-low'))) === null,
        { lowMark, stored: await stored(page) });
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Synced lyrics (section 20)');
{
    const infos = (page) => page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'lyricsInfo').map((e) => e[1]));
    const lines = (page) => page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'lyricLine').map((e) => e[1]));
    const indexes = async (page) => (await lines(page)).map((x) => x.index).join();
    const fetchNext = (page, kind) => page.evaluate(async (k) => {
        await (await fetch('/youtubei/v1/next?kind=' + k, { method: 'POST' })).json();
    }, kind);
    // The video paused at [seconds] (the 'timeupdate' a seek fires, plus one more: one report at most).
    const at = (page, seconds) => page.evaluate(async (s) => {
        const v = document.querySelector('video');
        v.pause();
        await new Promise((resolve) => { v.addEventListener('seeked', resolve, { once: true }); v.currentTime = s; });
        v.dispatchEvent(new Event('timeupdate'));
    }, seconds);

    let { context, page } = await openWatchPage({ lyrics: true }, 'https://music.youtube.com/watch?v=abc123def45');
    await fetchNext(page, 'music-lyrics');
    let i = await infos(page);
    check("YouTube Music's own title, artist, length and Lyrics tab are reported for the song",
        i.length === 1 && i[0].videoId === 'abc123def45' && i[0].title === 'Despacito' && i[0].artist === 'Luis Fonsi & Daddy Yankee' &&
            i[0].dur === 229 && i[0].lyricsId === 'MPLYt_78js9pEDBUZ-1' && i[0].hasLyrics === true, i);
    await fetchNext(page, 'music-lyrics');
    check('the same details are reported once', (await infos(page)).length === 1);
    await fetchNext(page, 'music-nolyrics');
    i = await infos(page);
    check('a Lyrics tab YouTube Music cannot open: reported as no lyrics there', i.length === 2 && i[1].hasLyrics === false, i);

    await at(page, 0.5);
    check('no line is reported before the app sends line times', (await lines(page)).length === 0);
    await page.evaluate(() => window.__streamShield.setLyricTimes('abc123def45', [1000, 5000, 9000, 9000, 20000]));
    let l = await lines(page);
    check('the line playing is reported as soon as the times arrive (-1 before the first line)',
        l.length === 1 && l[0].index === -1 && l[0].videoId === 'abc123def45', l);
    await at(page, 1.2);
    await at(page, 2);
    await at(page, 4.9);   // 4.9 s + the 200 ms lead: the line at 5 s
    check('one report per line change, 200 ms early', (await indexes(page)) === '-1,0,1', await lines(page));
    await at(page, 9.5);
    check('two lines at the same time: the later one', (await indexes(page)) === '-1,0,1,3', await lines(page));
    await at(page, 3);
    check('a seek back is reported once', (await indexes(page)) === '-1,0,1,3,0', await lines(page));
    check('internals count the reports', (await page.evaluate(() => window.__streamShield.internals.lyrics())).reports === 5);

    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: false }));
    await at(page, 21);
    check('nothing is reported while the app is hidden', (await lines(page)).length === 5, await lines(page));
    await page.evaluate(() => window.__streamShield.setConfig({ appVisible: true }));
    check('seen again: the line playing at once', (await indexes(page)) === '-1,0,1,3,0,4', await lines(page));
    await page.evaluate(() => { window.__streamShield.setConfig({ pip: true }); window.__streamShield.pause(); });
    await at(page, 2);
    check('nor in picture-in-picture', (await lines(page)).length === 6, await lines(page));
    await page.evaluate(() => { window.__streamShield.setConfig({ pip: false }); window.__streamShield.pause(); });

    await page.evaluate(() => window.__streamShield.clearLyricTimes());
    const before = (await lines(page)).length;
    await at(page, 10);
    await at(page, 1.5);
    check('times cleared (the sheet closed): no more reports', (await lines(page)).length === before, await lines(page));
    await page.evaluate(() => window.__streamShield.setLyricTimes('other123456', [0, 1000]));
    await at(page, 5);
    check('times of another song than the one playing: no reports', (await lines(page)).length === before, await lines(page));

    // Played through: every line once, in order, from the timeupdates the page already gets.
    await page.evaluate(() => window.__streamShield.setLyricTimes('abc123def45', [0, 700, 1400, 2100]));
    await at(page, 0);
    const start = (await lines(page)).length;
    await page.evaluate(async () => {
        const v = document.querySelector('video');
        await v.play();
        await new Promise((resolve) => setTimeout(resolve, 2600));
        v.pause();
    });
    const played = (await lines(page)).slice(start).map((x) => x.index);
    check('played through: each line reported once, in order', played.join() === '1,2,3', played);
    await context.close();

    ({ context, page } = await openWatchPage({ lyrics: false }, 'https://music.youtube.com/watch?v=abc123def45'));
    await fetchNext(page, 'music-lyrics');
    check('"Synced lyrics" off: no details reported', (await infos(page)).length === 0);
    await context.close();

    ({ context, page } = await openWatchPage({ lyrics: true }, 'https://m.youtube.com/watch?v=abc123def45'));
    await fetchNext(page, 'music-lyrics');
    check('not reported from m.youtube.com', (await infos(page)).length === 0);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Dislike counts (Return YouTube Dislike, config.returnDislike)');
// m.youtube.com's row under the video as measured on the live site (December 2026): icon-only
// 48 px buttons (padding 0 20px), overlapping by 7 px, packed to the row's end (the right; the
// left on right-to-left pages) in a row that clips. rowWidth: px, or a CSS width.
async function addDislikeRow(page, rowWidth = 279, { dir = 'ltr', shareLabel = 'Share' } = {}) {
    await page.evaluate(({ rowWidth, dir, shareLabel }) => {
        const style = document.createElement('style');
        style.textContent = '.ytCompactifyVideoActionBarViewModelActionButtons { display: flex; justify-content: flex-end; overflow: hidden; ' +
            'width: ' + (typeof rowWidth === 'number' ? rowWidth + 'px' : rowWidth) + '; margin-left: 40px; color: rgb(15, 15, 15); font: 500 18px/48px sans-serif; }\n' +
            '.ytCompactifyVideoActionBarViewModelActionButtons > * { display: flex; margin-inline-start: -7px; }\n' +
            '.ytCompactifyVideoActionBarViewModelActionButtons button { width: 48px; height: 48px; padding: 0 20px; box-sizing: border-box; ' +
            'border: 0; background: none; color: inherit; font: inherit; display: flex; align-items: center; justify-content: center; }\n' +
            '.ytSpecButtonShapeNextIcon svg { width: 24px; height: 24px; display: block; }';
        document.head.appendChild(style);
        const svg = (id) => {
            const box = document.createElement('div');
            box.className = 'ytSpecButtonShapeNextIcon';
            box.id = id;
            const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
            s.setAttribute('viewBox', '0 0 24 24');
            box.appendChild(s);
            return box;
        };
        const item = (tag, id, label) => {
            const host = document.createElement(tag);
            const b = document.createElement('button');
            b.id = id;
            b.setAttribute('aria-label', label);
            b.appendChild(svg(id + 'Icon'));
            host.appendChild(b);
            return host;
        };
        const row = document.createElement('div');
        row.className = 'ytCompactifyVideoActionBarViewModelActionButtons';
        row.append(item('like-button-view-model', 'rowLike', 'like this video along with 1,234 other people'),
            item('dislike-button-view-model', 'rowDislike', 'Dislike this video'),
            item('button-view-model', 'rowShare', shareLabel),
            item('yt-overflow-menu-button-view-model', 'rowMore', 'More actions'));
        row.dir = dir;
        document.body.prepend(row);
    }, { rowWidth, dir, shareLabel });
}
// YouTube's "compactify" for the mock row: measured by a ResizeObserver, Share (the item before
// ⋮) is hidden while the row's items do not fit and shown again once they do. Every frame is
// recorded: [window width, Share hidden, dislike count in, full screen, like count in].
async function addCompactify(page) {
    await page.evaluate(() => {
        const row = document.querySelector('.ytCompactifyVideoActionBarViewModelActionButtons');
        const share = document.getElementById('rowShare').parentNode;
        const fit = () => {
            share.style.display = '';
            const boxes = [...row.children].map((c) => c.getBoundingClientRect()).filter((r) => r.width);
            const extent = Math.max(...boxes.map((r) => r.right)) - Math.min(...boxes.map((r) => r.left));
            if (extent > row.getBoundingClientRect().width) share.style.display = 'none';
        };
        const observer = new ResizeObserver(fit);
        observer.observe(row);
        for (const c of row.children) observer.observe(c);
        window.__rowFrames = [];
        const loop = () => {
            window.__rowFrames.push([innerWidth, getComputedStyle(share).display === 'none', !!document.getElementById('ss-dislike-count'), !!document.fullscreenElement,
                !!document.getElementById('ss-like-count')]);
            requestAnimationFrame(loop);
        };
        requestAnimationFrame(loop);
    });
}
const rowFrames = (page) => page.evaluate(() => window.__rowFrames.splice(0));
// The row's buttons: where they are and how wide, and the counts shown (count: the dislike count;
// likes: the like count).
const dislikeRow = (page) => page.evaluate(() => {
    const box = (id) => { const r = document.getElementById(id).getBoundingClientRect(); return [Math.round(r.left), Math.round(r.width)]; };
    const label = document.getElementById('ss-dislike-count');
    const likeLabel = document.getElementById('ss-like-count');
    return { like: box('rowLike'), dislike: box('rowDislike'), share: box('rowShare'), more: box('rowMore'),
        icon: Math.round(document.getElementById('rowDislikeIcon').getBoundingClientRect().left - document.getElementById('rowDislike').getBoundingClientRect().left),
        likeIcon: Math.round(document.getElementById('rowLikeIcon').getBoundingClientRect().left - document.getElementById('rowLike').getBoundingClientRect().left),
        count: label ? label.textContent : null, inButton: !!label && label.parentNode === document.getElementById('rowDislike'),
        likes: likeLabel ? likeLabel.textContent : null, likeInButton: !!likeLabel && likeLabel.parentNode === document.getElementById('rowLike'),
        internals: window.__streamShield.internals.dislikes() };
});
{
    // The count as YouTube shortens its own (cut, not rounded: 19,599,733 likes show as "19M").
    const { context, page } = await openWatchPage({ returnDislike: true });
    const table = [[0, '0'], [7, '7'], [999, '999'], [1000, '1K'], [1094, '1K'], [1234, '1.2K'], [9999, '9.9K'], [10000, '10K'],
        [524443, '524K'], [999999, '999K'], [1000000, '1M'], [6305222, '6.3M'], [19599733, '19M'], [56912823, '56M'],
        [1.2e9, '1.2B'], [1849346995, '1.8B'], [12.7, '12'], [-1, ''], [NaN, ''], ['x', '']];
    const got = await page.evaluate((t) => t.map(([n]) => window.__streamShield.internals.compactCount(n)), table);
    check('counts are shortened as YouTube shortens its own', table.every(([, want], i) => got[i] === want), table.map(([n], i) => [n, got[i]]));

    // As on YouTube's pages: Trusted Types (no innerHTML from strings).
    await page.evaluate(() => {
        const desc = Object.getOwnPropertyDescriptor(Element.prototype, 'innerHTML');
        Object.defineProperty(Element.prototype, 'innerHTML', {
            configurable: true, get: desc.get,
            set(v) { if (typeof v === 'string') throw new TypeError("This document requires 'TrustedHTML' assignment."); desc.set.call(this, v); }
        });
    });
    await addDislikeRow(page);
    const before = await dislikeRow(page);
    await page.evaluate(() => window.__streamShield.setDislikes('other123456', 777));
    check("another video's count is not shown", (await dislikeRow(page)).count === null, await dislikeRow(page));
    await page.evaluate(() => window.__streamShield.setDislikes('abc123def45', 524443));
    const shown = await dislikeRow(page);
    check('the count goes inside the Dislike button, after its icon', shown.count === '524K' && shown.inButton, shown);
    check('the button grows by the count; its icon stays where it was; Share and More do not move',
        shown.dislike[1] > before.dislike[1] + 20 && shown.icon === 12 && before.icon === 12 &&
        JSON.stringify([shown.share, shown.more]) === JSON.stringify([before.share, before.more]) && shown.like[0] < before.like[0], { before, shown });
    check("YouTube's own label and state are left alone", await page.evaluate(() =>
        document.getElementById('rowDislike').getAttribute('aria-label') === 'Dislike this video' &&
        document.getElementById('rowDislike').querySelector('#rowDislikeIcon') !== null));

    // A tap on the count is a tap on Dislike: it goes to the app.
    await page.click('#ss-dislike-count', { force: true });
    await sleep(150);
    const taps = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'likeTap').map((e) => e[1]));
    check('a tap on the count is a Dislike for the app', taps.length === 1 && taps[0].kind === 'dislike' && taps[0].videoId === 'abc123def45', taps);

    // The same count sent again (a page load) changes nothing; a new one replaces it.
    await page.evaluate(() => window.__streamShield.setDislikes('abc123def45', 524443));
    await page.evaluate(() => window.__streamShield.setDislikes('abc123def45', 6305222));
    check('a newer count replaces it', (await dislikeRow(page)).count === '6.3M', await dislikeRow(page));
    check('only one count in the page', (await page.evaluate(() => document.querySelectorAll('#ss-dislike-count').length)) === 1);

    // The service knows nothing about it: nothing shown.
    await page.evaluate(() => window.__streamShield.setDislikes('abc123def45', null));
    const none = await dislikeRow(page);
    check('no data: nothing shown, the button as it was', none.count === null && none.dislike[1] === before.dislike[1], none);

    // The setting off and on again.
    await page.evaluate(() => window.__streamShield.setDislikes('abc123def45', 524443));
    await page.evaluate(() => window.__streamShield.setConfig({ returnDislike: false }));
    const off = await dislikeRow(page);
    check('switched off: the count goes at once', off.count === null && off.dislike[1] === before.dislike[1], off);
    await page.evaluate(() => window.__streamShield.setConfig({ returnDislike: true }));
    check('switched on: it comes back', (await dislikeRow(page)).count === '524K', await dislikeRow(page));

    // Covered by the app's tabs (a minimized video): nothing is put in until the page is seen.
    await page.evaluate(() => { window.__streamShield.setConfig({ returnDislike: false }); window.__streamShield.setConfig({ returnDislike: true, pageShown: false }); });
    check('not put in while the page cannot be seen', (await dislikeRow(page)).count === null, await dislikeRow(page));
    await page.evaluate(() => window.__streamShield.setConfig({ pageShown: true }));
    check('put in when it is seen again', (await dislikeRow(page)).count === '524K', await dislikeRow(page));

    // Another video in the same page: the last one's count goes with the address change.
    await page.evaluate(() => history.pushState({}, '', '/watch?v=third123456'));
    const moved = await dislikeRow(page);
    check("an in-page open takes the last video's count away at once", moved.count === null && moved.dislike[1] === before.dislike[1], moved);
    await page.evaluate(() => window.__streamShield.setDislikes('third123456', 40));
    check("the new video's own count", (await dislikeRow(page)).count === '40', await dislikeRow(page));
    await page.evaluate(() => history.pushState({}, '', '/watch?v=other123456'));
    check('a video whose count came earlier shows it', (await dislikeRow(page)).count === '777', await dislikeRow(page));
    await page.evaluate(() => history.pushState({}, '', '/watch?v=abc123def45'));
    check('back to the first video: its count is kept', (await dislikeRow(page)).count === '524K', await dislikeRow(page));

    // YouTube's row hides one of its own buttons after all (a wider Subscribe): the like count
    // steps aside first, and the dislike count in the next frame since the row still hides it.
    check('both counts in the row before', (await dislikeRow(page)).likes === '1.2K', await dislikeRow(page));
    const firstStep = await page.evaluate(() => {
        document.getElementById('rowShare').parentNode.style.display = 'none';
        window.__streamShield.setDislikes('abc123def45', 524443);
        return window.__streamShield.internals.dislikes();
    });
    check('YouTube hid a button: the like count steps aside first', firstStep.likeShown === '' && firstStep.shown === '524K' &&
        firstStep.likeNoRoom.indexOf('abc123def45@') === 0, firstStep);
    await sleep(100);
    const hidden = await dislikeRow(page);
    check('YouTube hid a button: the count steps aside for that video', hidden.count === null && hidden.likes === null && hidden.internals.noRoom.indexOf('abc123def45@') === 0, hidden);
    await page.evaluate(() => { document.getElementById('rowShare').parentNode.style.display = ''; window.__streamShield.setDislikes('abc123def45', 524443); });
    check('and is not put back for it (no flapping)', (await dislikeRow(page)).count === null && (await dislikeRow(page)).likes === null, await dislikeRow(page));
    await context.close();
}
{
    // A row without room for the count (a narrow phone): nothing is put in, the row is untouched.
    const { context, page } = await openWatchPage({ returnDislike: true });
    await addDislikeRow(page, 190);
    const before = await dislikeRow(page);
    await page.evaluate(() => window.__streamShield.setDislikes('abc123def45', 524443));
    const after = await dislikeRow(page);
    check('no room in the row: no count, nothing moved', after.count === null && JSON.stringify([after.like, after.dislike, after.share, after.more]) ===
        JSON.stringify([before.like, before.dislike, before.share, before.more]) && after.internals.noRoom !== '', { before, after });
    await context.close();
}
{
    // Room for the count in a row of 240 px (the case below without the ✦).
    const { context, page } = await openWatchPage({ returnDislike: true });
    await addDislikeRow(page, 240);
    await page.evaluate(() => window.__streamShield.setDislikes('abc123def45', 524443));
    check('a 240 px row has room for the count', (await dislikeRow(page)).count === '524K', await dislikeRow(page));
    await context.close();
}
{
    // Room for the count, but not once the Ask ✦ that is still to come sits by Share.
    const { context, page } = await openWatchPage({ returnDislike: true, ask: true });
    await addDislikeRow(page, 240);
    await page.evaluate(() => window.__streamShield.setDislikes('abc123def45', 524443));
    check("the ✦ still to come keeps its room", (await dislikeRow(page)).count === null, await dislikeRow(page));
    await page.waitForFunction(() => !!document.getElementById('ss-ask-button'), null, { timeout: 4000 }).catch(() => {});
    await sleep(1700);
    const later = await dislikeRow(page);
    check('the ✦ came, and the count stays out', later.count === null && (await page.evaluate(() => !!document.getElementById('ss-ask-button'))), later);
    await context.close();
}
{
    // The window narrows with a count in (leaving full screen, a turned phone): it is measured
    // again before YouTube's row measures itself, so the row never hides Share for it (live site:
    // a count put in at 780 px hid Share for ~30 frames back at 360 px).
    const { context, page } = await openWatchPage({ returnDislike: true });
    await page.setViewportSize({ width: 400, height: 800 });
    await addDislikeRow(page, 'calc(100vw - 100px)');
    await addCompactify(page);
    await page.evaluate(() => window.__streamShield.setDislikes('abc123def45', 524443));
    check('a 400 px window (300 px row) has room for the count', (await dislikeRow(page)).count === '524K', await dislikeRow(page));
    await sleep(100);
    await rowFrames(page);
    await page.setViewportSize({ width: 300, height: 800 });
    await sleep(300);
    let frames = await rowFrames(page);
    const narrowed = await dislikeRow(page);
    check('narrowed to a 200 px row: the count goes before the row sees it; Share is never hidden',
        narrowed.count === null && narrowed.internals.noRoom === 'abc123def45@300' && frames.length > 3 &&
        frames.every((f) => !f[1]) && narrowed.share[1] === 48, { narrowed, frames: frames.slice(0, 6) });
    await page.setViewportSize({ width: 400, height: 800 });
    await sleep(100);
    frames = await rowFrames(page);
    check('wider again: the count is back at once, Share stays', (await dislikeRow(page)).count === '524K' && frames.every((f) => !f[1]), { row: await dislikeRow(page), frames: frames.slice(0, 6) });
    await page.setViewportSize({ width: 360, height: 800 });
    await sleep(300);
    frames = await rowFrames(page);
    check('narrowed to a 260 px row it still fits: the count stays, Share too', (await dislikeRow(page)).count === '524K' &&
        frames.length > 3 && frames.every((f) => !f[1] && f[2]), { row: await dislikeRow(page), frames: frames.slice(0, 6) });
    // The keyboard (a resize of the height alone) changes nothing.
    await page.setViewportSize({ width: 360, height: 500 });
    await sleep(200);
    frames = await rowFrames(page);
    check('a resize of the height alone leaves the count in', frames.every((f) => f[2] && !f[1]) && (await dislikeRow(page)).count === '524K', frames.slice(0, 6));
    await context.close();
}
{
    // Full screen: the row is out of sight and laid out for another width; no count while it
    // lasts, and back in the frame it ends (not at the next heartbeat).
    const { context, page } = await openWatchPage({ returnDislike: true });
    await addDislikeRow(page);
    await addCompactify(page);
    await page.evaluate(() => window.__streamShield.setDislikes('abc123def45', 524443));
    check('the count is in before full screen', (await dislikeRow(page)).count === '524K', await dislikeRow(page));
    await page.evaluate(() => document.documentElement.requestFullscreen());
    await page.waitForFunction(() => !!document.fullscreenElement, null, { timeout: 3000 }).catch(() => {});
    await sleep(100);
    check('full screen: the count is taken out', (await dislikeRow(page)).count === null, await dislikeRow(page));
    await page.evaluate(() => window.__streamShield.setDislikes('abc123def45', 524443));
    await sleep(1700);
    check('and not put in while it lasts', (await dislikeRow(page)).count === null, await dislikeRow(page));
    await rowFrames(page);
    await page.evaluate(() => document.exitFullscreen());
    await page.waitForFunction(() => !document.fullscreenElement, null, { timeout: 3000 }).catch(() => {});
    await sleep(150);
    const frames = await rowFrames(page);
    const out = frames.findIndex((f) => !f[3]);
    check('out of full screen: the count is back within a frame, Share never hidden',
        out >= 0 && frames.slice(out + 1).every((f) => f[2]) && frames.every((f) => !f[1]), frames.slice(0, 12));
    await context.close();
}
{
    // A right-to-left page (Arabic, Hebrew): YouTube packs the row's items to the left, Like
    // rightmost, so the room is on the row's right. A 190 px row has none for the count.
    const { context, page } = await openWatchPage({ returnDislike: true });
    await addDislikeRow(page, 190, { dir: 'rtl' });
    const before = await dislikeRow(page);
    await page.evaluate(() => window.__streamShield.setDislikes('abc123def45', 524443));
    const after = await dislikeRow(page);
    check('right to left, no room in the row: no count, nothing moved', after.count === null && after.internals.noRoom !== '' &&
        JSON.stringify([after.like, after.dislike, after.share, after.more]) === JSON.stringify([before.like, before.dislike, before.share, before.more]), { before, after });
    await context.close();
}
{
    // Right to left with room: the count goes in, its gap on the icon's side (the icon's left).
    const { context, page } = await openWatchPage({ returnDislike: true });
    await addDislikeRow(page, 240, { dir: 'rtl' });
    const before = await dislikeRow(page);
    await page.evaluate(() => window.__streamShield.setDislikes('abc123def45', 524443));
    const after = await dislikeRow(page);
    const gap = await page.evaluate(() => {
        const label = document.getElementById('ss-dislike-count');
        return label && Math.round(document.getElementById('rowDislikeIcon').getBoundingClientRect().left - label.getBoundingClientRect().right);
    });
    check('right to left with room: the count goes in, 6 px from its icon; Share and More do not move',
        after.count === '524K' && gap === 6 && JSON.stringify([after.share, after.more]) === JSON.stringify([before.share, before.more]), { before, after, gap });
    await context.close();
}
{
    // Ask on, but the page is not in English: the ✦ finds no "Share" to join and never comes, so
    // no room is kept for it (the count fits a 240 px row, as without Ask).
    const { context, page } = await openWatchPage({ returnDislike: true, ask: true });
    await addDislikeRow(page, 240, { shareLabel: 'Partager' });
    await page.evaluate(() => window.__streamShield.setDislikes('abc123def45', 524443));
    await sleep(1700);
    check('Ask on, no Share the ✦ can find: the count goes in, no ✦', (await dislikeRow(page)).count === '524K' &&
        !(await page.evaluate(() => !!document.getElementById('ss-ask-button'))), await dislikeRow(page));
    await context.close();
}
{
    // Off (the default): a count sent anyway is not shown.
    const { context, page } = await openWatchPage({});
    await addDislikeRow(page);
    await page.evaluate(() => window.__streamShield.setDislikes('abc123def45', 524443));
    await sleep(1700);
    const off = await dislikeRow(page);
    check('off by default: nothing shown, no like count either, the row as YouTube draws it', off.count === null && off.likes === null &&
        off.like[1] === 48 && off.dislike[1] === 48 && (await page.evaluate(() => !document.querySelector('[data-ss-likes], [data-ss-dislikes]'))), off);
    check('the page starts with the setting off', (await page.evaluate(() => window.__streamShield.getConfig().returnDislike)) === false);
    await context.close();
}
{
    // The Shorts tab: the app's Dislike label shows the Short's count, keyed by its id.
    const { context, page } = await openShortsPage({ shortsQueue: [], returnDislike: true });
    const label = () => page.evaluate(() => {
        const d = document.getElementById('ss-dislike');
        const t = d && d.querySelector('.ytSpecButtonShapeWithLabelLabel span');
        return t ? t.textContent : null;
    });
    check('no count yet: "Dislike"', (await label()) === 'Dislike', await label());
    await page.evaluate((id) => window.__streamShield.setDislikes(id, 5564), SHORT_ID);
    check("the Short's count under Dislike", (await label()) === '5.5K', await label());
    await page.evaluate(() => window.__streamShield.setDislikes('shortBBBBB2', 40));
    check("the next Short's count (it arrived early) is not this one's", (await label()) === '5.5K', await label());

    // A swipe: YouTube replaces the address, then builds the next Short's buttons anew.
    await page.evaluate(() => history.replaceState({}, '', '/shorts/shortCCCCC3'));
    check("swiped: the last Short's count goes at once", (await label()) === 'Dislike', await label());
    const rebuilt = await page.evaluate(async (html) => {
        document.getElementById('overlay').innerHTML = html;
        await new Promise((r) => setTimeout(r, 0));
        const d = document.getElementById('ss-dislike');
        return d && d.querySelector('.ytSpecButtonShapeWithLabelLabel span').textContent;
    }, shortsOverlay());
    check("the next Short's new buttons say Dislike until its count comes", rebuilt === 'Dislike', rebuilt);
    await page.evaluate(() => window.__streamShield.setDislikes('shortCCCCC3', null));
    check('a Short the service knows nothing about: "Dislike"', (await label()) === 'Dislike', await label());
    await page.evaluate(() => history.replaceState({}, '', '/shorts/shortBBBBB2'));
    check('a Short whose count came early shows it', (await label()) === '40', await label());
    await page.evaluate((id) => history.replaceState({}, '', '/shorts/' + id), SHORT_ID);
    check('back to the first Short: its count is kept', (await label()) === '5.5K', await label());
    // Like's count under the thumb is YouTube's own on Shorts: left as it is, nothing added.
    const likeCell = await page.evaluate(() => ({
        text: document.getElementById('shortLike').closest('label').querySelector('.ytSpecButtonShapeWithLabelLabel span').textContent,
        added: !!document.getElementById('ss-like-count') || !!document.querySelector('[data-ss-likes]')
    }));
    check("Shorts: Like's own count stays YouTube's, no count added", likeCell.text === '17K' && !likeCell.added, likeCell);
    await page.evaluate(() => window.__streamShield.setConfig({ returnDislike: false }));
    check('switched off: "Dislike" again', (await label()) === 'Dislike', await label());
    await context.close();
}

// Like counts by Like (the owner's decision of 25 Dec 2026): YouTube's own count, with "Show
// dislike count" on, never pushing Share (or the ✦) into ⋮; the dislike count goes first.
{
    // The count in Like's label, in the formats YouTube's languages use (live site, 2026-12-25:
    // every language tested had ASCII digits; other scripts' digits are read too).
    const { context, page } = await openWatchPage({ returnDislike: true });
    const labels = [
        ['like this video along with 56,912,870 other people', 56912870, '56M'],
        ['Dieses Video liken (bisher 56.912.870 positive Bewertungen)', 56912870, '56M'],
        ["J'aime cette vidéo, comme 56\u202f912\u202f871 autres personnes avant moi", 56912871, '56M'],
        ['поставить отметку "Нравится" (это видео понравилось 56\u00a0912\u00a0871 пользователю)', 56912871, '56M'],
        ['इस वीडियो को पसंद करें. इसे 5,69,12,871 और लोगों ने पसंद किया है', 56912871, '56M'],
        ['他 56,912,871 人もこの動画を高く評価しました', 56912871, '56M'],
        ['إبداء الإعجاب بهذا الفيديو إضافةً إلى ٥٦٬٩١٢٬٨٧١ شخصًا آخر', 56912871, '56M'],
        ['این ویدیو را به‌همراه ۵۶٬۹۱۲٬۸۷۱ نفر دیگر بپسندید', 56912871, '56M'],
        ['এই ভিডিওটি অন্য ৫,৬৯,১২,৮৭১ জনের মতো লাইক করুন', 56912871, '56M'],
        ['इतर ५,६९,१२,८७१ लोकांसह हा व्हिडिओ लाइक करा', 56912871, '56M'],
        ['กดชอบวิดีโอนี้ร่วมกับคนอื่นอีก ๑๒,๓๔๕ คน', 12345, '12K'],
        ['like this video along with 1,234 other people', 1234, '1.2K'],
        ['like this video along with 1.2K other people', 1200, '1.2K'],
        ['like this video along with 2.3K other people', 2300, '2.3K'],
        ['like this video along with 19M other people', 19000000, '19M'],
        ['like this video along with 218 thousand other people', 218000, '218K'],
        ['like this video along with 1 other person', 1, '1'],
        // Swiss grouping with the right single quote.
        ['Dieses Video zusammen mit 56’912’870 anderen Personen mit „Mag ich“ markieren', 56912870, '56M'],
        // A word after the number that starts with K, M or B is not a size.
        ['56 912 870 Kólko', 56912870, '56M'], ['zusammen mit 1.234 Mädchen', 1234, '1.2K'],
        ['along with 2.3Ké other people', 'NaN', ''],
        // Chinese, Japanese and Korean sizes.
        ['他 21.8万 人', 218000, '218K'], ['他 21万人', 210000, '210K'], ['其他 1.2億 人', 120000000, '120M'],
        ['다른 1.2천명', 1200, '1.2K'], ['다른 3만명', 30000, '30K'],
        // A decimal whose size is a word not known here: not read (never 569 or 218).
        ['إبداء الإعجاب مع ٥٦٫٩ ألف شخص', 'NaN', ''],
        ['comme 21,8 k autres', 'NaN', ''],
        ['like this video', null, ''], ['', null, ''], [null, null, '']
    ];
    const got = await page.evaluate((t) => t.map(([l]) => {
        const n = window.__streamShield.internals.likeCountFromLabel(l);
        return [Number.isNaN(n) ? 'NaN' : n, n > 0 ? window.__streamShield.internals.compactCount(n) : ''];
    }), labels);
    check("the like count is read from Like's label in any of YouTube's formats, and shortened",
        labels.every(([, n, s], i) => got[i][0] === n && got[i][1] === s), labels.map(([l], i) => [l, got[i]]));
    await context.close();
}
{
    // A 400 px window (a 300 px row): room for both counts, the like count inside Like after its
    // icon, Share and More where they were, and YouTube's row never hides Share.
    const { context, page } = await openWatchPage({ returnDislike: true });
    await page.setViewportSize({ width: 400, height: 800 });
    await addDislikeRow(page, 'calc(100vw - 100px)');
    await addCompactify(page);
    const before = await dislikeRow(page);
    await sleep(1700);
    check('no like count before the app has answered about the video', (await dislikeRow(page)).likes === null, await dislikeRow(page));
    // The frames from the answer on (cleared in the same task, so none comes before it).
    await page.evaluate(() => { window.__rowFrames.length = 0; window.__streamShield.setDislikes('abc123def45', 524443); });
    const both = await dislikeRow(page);
    check('both counts at 400 px: the like count inside Like, after its icon', both.count === '524K' && both.likes === '1.2K' &&
        both.likeInButton && both.likeIcon === 12 && before.likeIcon === 12 && both.like[1] > before.like[1] + 20, { before, both });
    check('with both in, Share and More do not move', JSON.stringify([both.share, both.more]) === JSON.stringify([before.share, before.more]), { before, both });
    check("YouTube's own Like label is left alone", await page.evaluate(() =>
        document.getElementById('rowLike').getAttribute('aria-label') === 'like this video along with 1,234 other people'));
    await sleep(1700);
    const frames = await rowFrames(page);
    check('both counts stay in every frame (no flapping) and Share is never hidden', frames.length > 10 && frames.every((f) => !f[1] && f[2] && f[4]) &&
        (await dislikeRow(page)).likes === '1.2K', frames.filter((f) => f[1] || !f[2] || !f[4]).slice(0, 6));

    // A tap on the like count is a Like for the app.
    await page.click('#ss-like-count', { force: true });
    await sleep(150);
    const taps = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'likeTap').map((e) => e[1]));
    check('a tap on the like count is a Like for the app', taps.length === 1 && taps[0].kind === 'like' && taps[0].videoId === 'abc123def45', taps);

    // The player response's own number for the video comes first (kept by video id, so never
    // another video's); a video without it shows the label's.
    await page.evaluate(() => JSON.parse(JSON.stringify({ responseContext: {}, playabilityStatus: { status: 'OK' },
        videoDetails: { videoId: 'abc123def45', title: 'Test video', author: 'Test Channel', channelId: 'UCtestchannel000000000AA', lengthSeconds: '30' },
        microformat: { playerMicroformatRenderer: { category: 'Music', likeCount: '19599733' } } })));
    await page.evaluate(() => window.__streamShield.setDislikes('abc123def45', 524443));
    check("the player response's like count for the video", (await dislikeRow(page)).likes === '19M', await dislikeRow(page));
    // On the live site the old Like goes ~15 ms after an in-page open and YouTube builds the new
    // video's own, with its own label, ~0.6 s later: here its label is changed with the address.
    const relabel = (n) => page.evaluate((n) => document.getElementById('rowLike').setAttribute('aria-label', 'like this video along with ' + n + ' other people'), n);
    await page.evaluate(() => history.pushState({}, '', '/watch?v=third123456'));
    check('an in-page open takes both counts away at once', (await dislikeRow(page)).likes === null && (await dislikeRow(page)).count === null, await dislikeRow(page));
    await relabel('2,345');
    await page.evaluate(() => window.__streamShield.setDislikes('third123456', 40));
    check("another video: not the last one's number (none known for it: its own label's)", (await dislikeRow(page)).likes === '2.3K' &&
        (await dislikeRow(page)).count === '40', await dislikeRow(page));
    // A label whose size cannot be read: none for a video without the player response's number.
    await page.evaluate(() => { document.getElementById('rowLike').setAttribute('aria-label', 'مع ٥٦٫٩ ألف شخص'); window.__streamShield.setDislikes('third123456', 40); });
    check('a label whose size cannot be read: no like count without the number', (await dislikeRow(page)).likes === null &&
        (await dislikeRow(page)).count === '40', await dislikeRow(page));
    await page.evaluate(() => history.pushState({}, '', '/watch?v=abc123def45'));
    await page.evaluate(() => window.__streamShield.setDislikes('abc123def45', 524443));
    check("the same label beside the player response's number: that number", (await dislikeRow(page)).likes === '19M', await dislikeRow(page));
    await relabel('1,234');
    await page.evaluate(() => window.__streamShield.setDislikes('abc123def45', 524443));
    check('back: its own number again', (await dislikeRow(page)).likes === '19M', await dislikeRow(page));

    // Like's label names no count (a creator who hides it): none shown, whatever the data says.
    await page.evaluate(() => { document.getElementById('rowLike').setAttribute('aria-label', 'like this video'); window.__streamShield.setDislikes('abc123def45', 524443); });
    const hiddenLikes = await dislikeRow(page);
    check('no count in Like\'s label: no like count; the dislike count stays', hiddenLikes.likes === null && hiddenLikes.count === '524K' &&
        hiddenLikes.like[1] === 48, hiddenLikes);
    await page.evaluate(() => { document.getElementById('rowLike').setAttribute('aria-label', 'like this video along with 1,234 other people'); window.__streamShield.setDislikes('abc123def45', 524443); });
    check('a count in the label again: back', (await dislikeRow(page)).likes === '19M', await dislikeRow(page));

    // Off: both go at once and the row is as YouTube drew it.
    await page.evaluate(() => window.__streamShield.setConfig({ returnDislike: false }));
    const off = await dislikeRow(page);
    check('switched off: both counts go at once, the buttons as they were', off.count === null && off.likes === null &&
        off.like[1] === before.like[1] && off.dislike[1] === before.dislike[1] &&
        (await page.evaluate(() => !document.querySelector('[data-ss-likes], [data-ss-dislikes]'))), off);
    await context.close();
}
{
    // A narrow row (240 px, room for one count): the dislike count only; the like count is left
    // out for the video at that width, and is not tried again.
    const { context, page } = await openWatchPage({ returnDislike: true });
    await addDislikeRow(page, 240);
    await addCompactify(page);
    const before = await dislikeRow(page);
    await page.evaluate(() => { window.__rowFrames.length = 0; window.__streamShield.setDislikes('abc123def45', 524443); });
    const one = await dislikeRow(page);
    check('room for one: the dislike count, not the like count', one.count === '524K' && one.likes === null && one.like[1] === 48 &&
        one.internals.likeNoRoom.indexOf('abc123def45@') === 0 && JSON.stringify([one.share, one.more]) === JSON.stringify([before.share, before.more]), { before, one });
    await sleep(1700);
    const frames = await rowFrames(page);
    check('it stays so in every frame (never a like count), and Share is never hidden', frames.length > 10 && frames.every((f) => !f[1] && f[2] && !f[4]) &&
        (await dislikeRow(page)).likes === null, frames.filter((f) => f[1] || !f[2] || f[4]).slice(0, 6));
    await context.close();
}
{
    // The service knows no dislike count, or the app's lookup failed (handed over the same way):
    // the like count alone, where it fits. A dislike count coming later goes first, and the like
    // count makes way where there is room for only one.
    const { context, page } = await openWatchPage({ returnDislike: true });
    await addDislikeRow(page, 240);
    await page.evaluate(() => window.__streamShield.setDislikes('abc123def45', null));
    const alone = await dislikeRow(page);
    check('no dislike count known: the like count alone', alone.likes === '1.2K' && alone.count === null && alone.dislike[1] === 48, alone);
    await page.evaluate(() => window.__streamShield.setDislikes('abc123def45', 524443));
    const later = await dislikeRow(page);
    check('a dislike count after all: it goes in, the like count makes way', later.count === '524K' && later.likes === null, later);
    await context.close();
}
{
    // YouTube's row hides an item later (a wider Subscribe narrows the row): taking the like count
    // out is enough here, YouTube shows Share again and the dislike count stays.
    const { context, page } = await openWatchPage({ returnDislike: true });
    await addDislikeRow(page, 300);
    await addCompactify(page);
    await page.evaluate(() => window.__streamShield.setDislikes('abc123def45', 524443));
    check('both counts in a 300 px row', (await dislikeRow(page)).likes === '1.2K' && (await dislikeRow(page)).count === '524K', await dislikeRow(page));
    await page.evaluate(() => { document.querySelector('.ytCompactifyVideoActionBarViewModelActionButtons').style.width = '230px'; });
    await sleep(100);
    check('the row narrowed: YouTube hid Share', await page.evaluate(() => getComputedStyle(document.getElementById('rowShare').parentNode).display === 'none'));
    await page.evaluate(() => window.__streamShield.setDislikes('abc123def45', 524443));
    await sleep(200);
    const after = await dislikeRow(page);
    check('the like count stepped aside; Share is back and the dislike count stays', after.likes === null && after.count === '524K' &&
        after.share[1] === 48 && (await page.evaluate(() => getComputedStyle(document.getElementById('rowShare').parentNode).display !== 'none')), after);
    await context.close();
}
{
    // Ask on: the ✦ still to come keeps its room before the like count gets any (a 300 px row has
    // room for both counts with the ✦), and once it came Share is still never hidden.
    const { context, page } = await openWatchPage({ returnDislike: true, ask: true });
    await addDislikeRow(page, 300);
    await addCompactify(page);
    await page.evaluate(() => window.__streamShield.setDislikes('abc123def45', 524443));
    const r = await dislikeRow(page);
    check('Ask on, 300 px row: both counts and room for the ✦', r.count === '524K' && r.likes === '1.2K', r);
    await page.waitForFunction(() => !!document.getElementById('ss-ask-button'), null, { timeout: 4000 }).catch(() => {});
    await sleep(300);
    const frames = await rowFrames(page);
    check('the ✦ came; Share never hidden, both counts stay', (await page.evaluate(() => !!document.getElementById('ss-ask-button'))) &&
        frames.every((f) => !f[1]) && (await dislikeRow(page)).likes === '1.2K', frames.slice(-6));
    await context.close();

    // A 270 px row: room for the dislike count beside the ✦, not for the like count too.
    const second = await openWatchPage({ returnDislike: true, ask: true });
    await addDislikeRow(second.page, 270);
    await second.page.evaluate(() => window.__streamShield.setDislikes('abc123def45', 524443));
    const narrow = await dislikeRow(second.page);
    check('Ask on, 270 px row: the dislike count only', narrow.count === '524K' && narrow.likes === null, narrow);
    await second.context.close();
}
{
    // Full screen: no like count either while it lasts; both back when it ends.
    const { context, page } = await openWatchPage({ returnDislike: true });
    await addDislikeRow(page);
    await page.evaluate(() => window.__streamShield.setDislikes('abc123def45', 524443));
    check('both counts before full screen', (await dislikeRow(page)).likes === '1.2K', await dislikeRow(page));
    await page.evaluate(() => document.documentElement.requestFullscreen());
    await page.waitForFunction(() => !!document.fullscreenElement, null, { timeout: 3000 }).catch(() => {});
    await sleep(100);
    check('full screen: the like count is taken out too', (await dislikeRow(page)).likes === null && (await dislikeRow(page)).count === null, await dislikeRow(page));
    await page.evaluate(() => document.exitFullscreen());
    await page.waitForFunction(() => !document.fullscreenElement, null, { timeout: 3000 }).catch(() => {});
    await sleep(150);
    check('out of full screen: both back', (await dislikeRow(page)).likes === '1.2K' && (await dislikeRow(page)).count === '524K', await dislikeRow(page));
    await context.close();
}
{
    // Right to left, room for both: the like count's gap is on its icon's side too.
    const { context, page } = await openWatchPage({ returnDislike: true });
    await addDislikeRow(page, 300, { dir: 'rtl' });
    const before = await dislikeRow(page);
    await page.evaluate(() => window.__streamShield.setDislikes('abc123def45', 524443));
    const after = await dislikeRow(page);
    const gap = await page.evaluate(() => {
        const label = document.getElementById('ss-like-count');
        return label && Math.round(document.getElementById('rowLikeIcon').getBoundingClientRect().left - label.getBoundingClientRect().right);
    });
    check('right to left: both counts, the like count 6 px from its icon; Share and More do not move', after.count === '524K' && after.likes === '1.2K' &&
        gap === 6 && JSON.stringify([after.share, after.more]) === JSON.stringify([before.share, before.more]), { before, after, gap });
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log("The video's picture for the app's lock screen and notification cover");
{
    const { context, page } = await openWatchPage();
    const pick = (thumbs) => page.evaluate((t) => window.__streamShield.internals.artFrom(t), thumbs);
    const yt3 = (n) => ({ url: 'https://yt3.googleusercontent.com/cover=w' + n + '-h' + n + '-l90-rj', width: n, height: n });
    // YouTube Music's song (ATV): square covers 60 to 544 px.
    check('a song: the square cover nearest 480 px from above', await pick([yt3(60), yt3(120), yt3(226), yt3(544)]) === yt3(544).url);
    // A music video (OMV): 16:9 pictures, the one whose shorter side reaches 480 px.
    const omv = [
        { url: 'https://i.ytimg.com/vi/x/sddefault.jpg?sqp=a', width: 400, height: 225 },
        { url: 'https://i.ytimg.com/vi/x/hq720.jpg?sqp=b', width: 800, height: 450 },
        { url: 'https://i.ytimg.com/vi/x/hq720.jpg?sqp=c', width: 853, height: 480 },
        { url: 'https://i.ytimg.com/vi/x/maxres.jpg', width: 1280, height: 720 }
    ];
    check('a music video: the smallest picture reaching 480 px, not the largest', await pick(omv) === omv[2].url);
    check('none reaching 480 px: the largest', await pick([yt3(60), yt3(226), yt3(120)]) === yt3(226).url);
    check('protocol-relative addresses are made https, other schemes and sizeless entries left out',
        await pick([{ url: '//yt3.ggpht.com/a=s88', width: 88, height: 88 }, { url: 'http://i.ytimg.com/x.jpg', width: 900, height: 900 },
            { url: 'https://i.ytimg.com/y.jpg' }]) === 'https://yt3.ggpht.com/a=s88');
    check('nothing usable: empty', await pick(undefined) === '' && await pick([]) === '' && await pick([{ width: 500, height: 500 }]) === '');

    // The state names the reported video's picture from its own player response.
    const state = () => page.evaluate(() => { window.__streamShield.reportState(true); return window.__bridgeLog.filter((e) => e[0] === 'state').pop()[1]; });
    check('no picture before the player response names one', (await state()).art === '');
    await page.evaluate((thumbs) => JSON.parse(JSON.stringify({ responseContext: {}, playabilityStatus: { status: 'OK' },
        videoDetails: { videoId: 'abc123def45', title: 'Test video', author: 'Test Channel', channelId: 'UCtestchannel000000000AA',
            lengthSeconds: '30', thumbnail: { thumbnails: thumbs } } })), [yt3(120), yt3(544)]);
    const named = await state();
    check("the state carries the video's picture", named.videoId === 'abc123def45' && named.art === yt3(544).url, named);
    // Another video's player response (prefetched, or the next song) does not change it.
    await page.evaluate((thumbs) => JSON.parse(JSON.stringify({ responseContext: {}, playabilityStatus: { status: 'OK' },
        videoDetails: { videoId: 'other123456', title: 'Other', author: 'Other', channelId: 'UCother', lengthSeconds: '40',
            thumbnail: { thumbnails: thumbs } } })), [{ url: 'https://i.ytimg.com/vi/other123456/hq720.jpg', width: 853, height: 480 }]);
    const still = await state();
    check("another video's player response leaves the picture to its own video", still.videoId === 'abc123def45' && still.art === yt3(544).url, still);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log("The notification's position anchor (exact position, changed only when playback jumps)");
{
    const { context, page } = await openWatchPage({ speed: 1.0 });
    const lastState = () => page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'state').pop()[1]);
    const anchorKey = (s) => s.anchorMs + '@' + s.anchorAt + 'x' + s.anchorRate;
    const exact = () => page.evaluate(() => Math.round(document.querySelector('video').currentTime * 1000));

    const start = await lastState();
    check('anchor: a paused video has its exact position, not moving', start.anchorMs === 0 && start.anchorRate === 0 &&
        start.anchorAt > 0 && start.live === false, start);

    await page.evaluate(() => document.querySelector('video').play());
    await sleep(400);
    const playing = await lastState();
    check('anchor: playing moves at the speed', playing.playing === true && playing.anchorRate === 1, playing);

    // Steady playback across a 10 s step of `pos`: new reports, the same anchor.
    await page.evaluate(() => { document.querySelector('video').currentTime = 8.5; });
    await page.waitForFunction(() => { const v = document.querySelector('video'); return !v.seeking && v.readyState >= 3; });
    await sleep(300);
    const seekedTo = await lastState();
    check('anchor: a seek moves it to the new position', Math.abs(seekedTo.anchorMs - 8500) < 400 && seekedTo.anchorRate === 1, seekedTo);
    const reportsBefore = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'state').length);
    await page.waitForFunction(() => document.querySelector('video').currentTime >= 11, null, { timeout: 8000 });
    await sleep(1700);   // and a heartbeat tick
    const steady = await page.evaluate((n) => window.__bridgeLog.filter((e) => e[0] === 'state').slice(n).map((e) => e[1]), reportsBefore);
    const keys = new Set(steady.map(anchorKey));
    check('anchor: not changed by the 10 s step or the ticks (pos moved, anchor did not)',
        steady.some((s) => s.pos === 10) && keys.size === 1 && [...keys][0] === anchorKey(seekedTo), { keys: [...keys], n: steady.length });
    const drift = await page.evaluate(() => {
        const a = window.__streamShield.internals.anchor();
        return Math.round(a.ms + (Date.now() - a.at) * a.rate - document.querySelector('video').currentTime * 1000);
    });
    check('anchor: extrapolated from its time and speed, it matches the video', Math.abs(drift) < 300, drift);

    await page.evaluate(() => window.__streamShield.setConfig({ speed: 1.25 }));
    await sleep(200);
    const faster = await lastState();
    const fasterNow = await exact();
    check('anchor: a speed change re-anchors at the new rate', faster.anchorRate === 1.25 &&
        Math.abs(faster.anchorMs + (Date.now() - faster.anchorAt) * 1.25 - fasterNow) < 400, { faster, fasterNow });

    await page.evaluate(() => window.__streamShield.pause());
    await sleep(200);
    const paused = await lastState();
    const pausedAt = await exact();
    check('anchor: pause stops it at the exact position', paused.playing === false && paused.anchorRate === 0 &&
        Math.abs(paused.anchorMs - pausedAt) <= 50, { paused, pausedAt });
    await page.evaluate(() => { document.querySelector('video').currentTime = 4.2; });
    await sleep(300);
    const pausedSeek = await lastState();
    check('anchor: a seek while paused moves it, still not moving', Math.abs(pausedSeek.anchorMs - 4200) <= 50 && pausedSeek.anchorRate === 0, pausedSeek);
    const pausedReports = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'state').length);
    await sleep(1700);
    check('anchor: paused, nothing more is reported', (await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'state').length)) === pausedReports);

    // An ad: the anchor stays where the video was, not moving, while the ad is fast-forwarded.
    await page.evaluate(() => document.querySelector('video').play());
    await sleep(400);
    const beforeAd = await lastState();
    await page.evaluate(() => document.getElementById('movie_player').classList.add('ad-showing'));
    await sleep(400);
    const duringAd = await lastState();
    const adPos = await exact();
    const beforeAdNow = beforeAd.anchorMs + (duringAd.anchorAt - beforeAd.anchorAt) * beforeAd.anchorRate;
    check('anchor: an ad freezes it where the video was (the ad itself is fast-forwarded)', duringAd.anchorRate === 0 &&
        Math.abs(duringAd.anchorMs - beforeAdNow) < 500 && adPos > 20000 && duringAd.anchorMs < 10000, { beforeAd, duringAd, adPos });
    await page.evaluate(() => {
        document.getElementById('movie_player').classList.remove('ad-showing');
        const v = document.querySelector('video');
        v.currentTime = 2;
        v.play();
    });
    await sleep(500);
    const afterAd = await lastState();
    check('anchor: after the ad it follows the video again', afterAd.anchorRate === 1.25 && Math.abs(afterAd.anchorMs - 2000) < 700, afterAd);

    // An in-page change (YouTube Music moving on, an in-page open, the app's queue): the address
    // and the player response name the next video while the element still holds the old one,
    // and YouTube's swap sends no 'pause'. "Not known" (-1) until the next video loads, never the
    // old video's position under the new title and length.
    const nextPlayer = (id, len) => ({ responseContext: {}, playabilityStatus: { status: 'OK' }, streamingData: { formats: [] },
        videoDetails: { videoId: id, title: 'Video ' + id, author: 'C', channelId: 'UCtestchannel000000000BB', lengthSeconds: String(len) } });
    await page.evaluate((r) => { JSON.parse(JSON.stringify(r)); history.pushState({}, '', '/watch?v=nextVideo01'); }, nextPlayer('nextVideo01', 300));
    await sleep(1700);   // a heartbeat report
    const named = await lastState();
    check('anchor: the next video, named before the element holds it, has no position yet', named.videoId === 'nextVideo01' &&
        named.anchorMs === -1 && named.anchorAt === 0 && named.anchorRate === 0, named);
    await page.evaluate(() => document.querySelector('video').pause());
    await sleep(300);
    const oldPaused = await lastState();
    check('anchor: a pause of the old video is not the next one\'s position', oldPaused.videoId === 'nextVideo01' &&
        oldPaused.playing === false && oldPaused.anchorMs === -1, oldPaused);
    await page.evaluate(() => { document.querySelector('video').src = '/clip.webm?next'; });
    await page.waitForFunction(() => document.querySelector('video').readyState >= 1);
    await sleep(300);
    const loaded = await lastState();
    const loadedAnchor = await page.evaluate(() => window.__streamShield.internals.anchor());
    check('anchor: once loaded, the next video has its own position', loaded.videoId === 'nextVideo01' && loaded.anchorMs >= 0 &&
        loaded.anchorMs < 500 && loaded.anchorAt > 0 && loadedAnchor.id === 'nextVideo01', { loaded, loadedAnchor });

    // The address changing after the next video loaded (its length is the video's): anchored anew.
    await page.evaluate(() => { document.querySelector('video').src = '/clip.webm?third'; });
    await page.waitForFunction(() => document.querySelector('video').readyState >= 1);
    await page.evaluate((r) => { JSON.parse(JSON.stringify(r)); history.pushState({}, '', '/watch?v=thirdVideo1'); }, nextPlayer('thirdVideo1', 30));
    await sleep(1700);
    const third = await lastState();
    check('anchor: an address changed after the video loaded keeps a position', third.videoId === 'thirdVideo1' && third.anchorMs >= 0 &&
        third.anchorAt > 0, third);

    // A pre-roll before another video: no position (not the previous video's, not the ad's).
    await page.evaluate(() => document.querySelector('video').play());
    await sleep(400);
    await page.evaluate((r) => {
        JSON.parse(JSON.stringify(r));
        history.pushState({}, '', '/watch?v=fourthVideo');
        document.getElementById('movie_player').classList.add('ad-showing');
    }, nextPlayer('fourthVideo', 300));
    await sleep(300);
    const preRoll = await lastState();
    await page.evaluate(() => { document.querySelector('video').src = '/clip.webm?ad'; });
    await page.waitForFunction(() => document.querySelector('video').readyState >= 1);
    await sleep(300);
    const adLoaded = await lastState();
    check('anchor: a pre-roll before another video gives it no position', preRoll.videoId === 'fourthVideo' && preRoll.anchorMs === -1 &&
        adLoaded.videoId === 'fourthVideo' && adLoaded.anchorMs === -1, { preRoll, adLoaded });
    await page.evaluate(() => {
        document.getElementById('movie_player').classList.remove('ad-showing');
        const v = document.querySelector('video');
        v.currentTime = 3;
        v.play();
    });
    await sleep(600);
    const fourth = await lastState();
    check('anchor: after the pre-roll the video has its position', fourth.videoId === 'fourthVideo' && fourth.anchorRate === 1.25 &&
        Math.abs(fourth.anchorMs - 3000) < 700, fourth);
    await context.close();
}

console.log("The notification's position anchor with ad blocking off");
{
    // The ad plays (nothing skips it); a stall during it froze the position, and the class going
    // away must move it on again.
    const { context, page } = await openWatchPage({ speed: 1.0, adBlock: false });
    const lastState = () => page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'state').pop()[1]);
    await page.evaluate(() => document.querySelector('video').play());
    await sleep(500);
    await page.evaluate(() => document.getElementById('movie_player').classList.add('ad-showing'));
    await sleep(200);
    await page.evaluate(() => document.querySelector('video').dispatchEvent(new Event('waiting')));
    await sleep(200);
    const during = await lastState();
    check('anchor (ad blocking off): an ad stops it', during.anchorRate === 0, during);
    await page.evaluate(() => document.getElementById('movie_player').classList.remove('ad-showing'));
    await sleep(300);
    const after = await lastState();
    const now = await page.evaluate(() => Math.round(document.querySelector('video').currentTime * 1000));
    check('anchor (ad blocking off): the class going away moves it on', after.anchorRate === 1 &&
        Math.abs(after.anchorMs + (Date.now() - after.anchorAt) - now) < 500, { after, now });
    check('ad (ad blocking off): an ad that plays is playing, not the ad flag', during.playing === true && during.ad === false, during);
    await context.close();
}

console.log('An ad being skipped counts for the playback service (`ad`), not as the video playing');
{
    const { context, page } = await openWatchPage({ speed: 1.0 });
    const state = () => page.evaluate(() => { window.__streamShield.reportState(); return window.__bridgeLog.filter((e) => e[0] === 'state').pop()[1]; });
    await page.evaluate(() => document.querySelector('video').play());
    await sleep(400);
    const before = await state();
    check('ad flag: a video playing is playing, no ad', before.playing === true && before.ad === false, before);
    // An ad that loads slowly: no length yet, so the fast-forward cannot jump to its end.
    await page.evaluate(() => {
        const v = document.querySelector('video');
        Object.defineProperty(v, 'duration', { get: () => NaN, configurable: true });
        document.getElementById('movie_player').classList.add('ad-showing');
    });
    await sleep(300);
    const during = await state();
    check('ad flag: during the ad the video is not playing, the ad is', during.playing === false && during.ad === true, during);
    await page.evaluate(() => document.querySelector('video').pause());
    await sleep(200);
    const pausedAd = await state();
    check('ad flag: a paused ad is not playing either', pausedAd.playing === false && pausedAd.ad === false, pausedAd);
    await page.evaluate(() => {
        const v = document.querySelector('video');
        delete v.duration;
        document.getElementById('movie_player').classList.remove('ad-showing');
        v.currentTime = 1;
        v.play();
    });
    await sleep(500);
    const after = await state();
    check('ad flag: after the ad the video plays again, no ad', after.playing === true && after.ad === false, after);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Captions only when the viewer turns them on');
{
    const captionsAtStart = (page) => page.evaluate(() => {
        const raw = window.__captionsAtStart;
        return raw == null ? null : JSON.parse(raw).data;
    });
    // Nothing saved: "off" is saved before YouTube's player reads it, so a muted start shows none.
    let { context, page } = await openWatchPage();
    check('captions: nothing saved becomes "off" before the player starts', (await captionsAtStart(page)) === 'false', await captionsAtStart(page));
    check('captions: the one-time reset is marked', (await page.evaluate(() => localStorage.getItem('ss-captions-reset'))) === '1');
    await context.close();

    // "On" saved before this fix (a muted start's): set to "off" once.
    ({ context, page } = await openWatchPage({}, undefined,
        "localStorage.setItem('yt-player-caption-persistence', JSON.stringify({ data: 'true', expiration: Date.now() + 1e10, creation: Date.now() }));"));
    check('captions: an "on" saved before the fix is reset to "off" once', (await captionsAtStart(page)) === 'false', await captionsAtStart(page));
    await context.close();

    // "On" chosen after that (YouTube's CC button saved it): kept.
    ({ context, page } = await openWatchPage({}, undefined,
        "localStorage.setItem('ss-captions-reset', '1'); localStorage.setItem('yt-player-caption-persistence', JSON.stringify({ data: 'true', expiration: Date.now() + 1e10, creation: Date.now() }));"));
    check("captions: the viewer's own \"on\" is kept", (await captionsAtStart(page)) === 'true', await captionsAtStart(page));
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Native video experiment (config.nativeVideo)');
{
    const nativeResponse = (id, extra = {}) => ({ responseContext: {}, playabilityStatus: { status: 'OK' },
        streamingData: { adaptiveFormats: [{ itag: 248, mimeType: 'video/webm; codecs="vp9"' }], formats: [{ itag: 18 }] },
        adSlots: [{ adSlotRenderer: {} }], playerAds: [{}],
        captions: { playerCaptionsTracklistRenderer: { captionTracks: [{ languageCode: 'en' }] } },
        microformat: { playerMicroformatRenderer: { likeCount: '12' } },
        videoDetails: { videoId: id, title: 'Native test', author: 'Someone', channelId: 'UCsomeone0000000000000AA', lengthSeconds: '300', ...extra } });
    // The page's initial response (abc123def45) is the app's video.
    const { context, page } = await openWatchPage({ nativeVideo: 'abc123def45' });
    const initial = await page.evaluate(() => ({ saw: !!window.ytInitialPlayerResponse.streamingData,
        details: window.ytInitialPlayerResponse.videoDetails.videoId, strip: window.__streamShield.internals.nativeStrip() }));
    check("native video: the page's initial player response loses its streams, keeps its details",
        !initial.saw && initial.details === 'abc123def45' && initial.strip.count === 1 && initial.strip.ids.join() === 'abc123def45', initial);

    await page.evaluate(() => window.__streamShield.setConfig({ nativeVideo: 'nativeVid01' }));
    const parsed = await page.evaluate(({ a, b, live }) => {
        const x = JSON.parse(JSON.stringify(a));
        const y = JSON.parse(JSON.stringify(b));
        const z = JSON.parse(JSON.stringify(live));
        return { stripped: !x.streamingData && !x.adSlots && !x.playerAds, kept: !!(x.videoDetails && x.captions && x.microformat && x.playabilityStatus),
            other: !!y.streamingData, live: !!z.streamingData };
    }, { a: nativeResponse('nativeVid01'), b: nativeResponse('otherVid001'), live: nativeResponse('nativeVid01', { isLive: true }) });
    check("native video: only that video's streams and ads go (details, captions, like count stay)", parsed.stripped && parsed.kept, parsed);
    check('native video: other videos keep their streams', parsed.other, parsed);
    check('native video: a stream that is live now keeps its streams', parsed.live, parsed);

    await page.route(/\/youtubei\/v1\/player\?kind=native/, (route) => route.fulfill({ status: 200, contentType: 'application/json',
        body: JSON.stringify(nativeResponse('nativeVid01')) }));
    const fetched = await page.evaluate(async () => {
        const data = await (await fetch('/youtubei/v1/player?kind=native', { method: 'POST' })).json();
        return { streams: !!data.streamingData, id: data.videoDetails.videoId };
    });
    check('native video: a fetched player response loses its streams too', !fetched.streams && fetched.id === 'nativeVid01', fetched);

    // The app's player gave up: the page's own player loads the video again, at that point.
    await page.evaluate(() => {
        window.__loads = [];
        document.getElementById('movie_player').loadVideoById = function (a) { window.__loads.push(a); };
        window.__streamShield.setConfig({ nativeVideo: '' });
    });
    const back = await page.evaluate(() => ({
        gone: window.__streamShield.nativeFallback('nativeVid01', 10),
        ok: window.__streamShield.nativeFallback('abc123def45', 42),
        again: window.__streamShield.nativeFallback('abc123def45', 42),
        never: window.__streamShield.nativeFallback('neverSeen01', 0),
        loads: window.__loads,
        strip: window.__streamShield.internals.nativeStrip()
    }));
    check("native video fallback: the page's player loads the video at the same point",
        back.ok === 'ok' && back.loads.length === 1 && back.loads[0].videoId === 'abc123def45' && back.loads[0].startSeconds === 42, back);
    check('native video fallback: once only; never stripped is "later", another video shown is "gone"',
        back.again === 'later' && back.never === 'later' && back.gone === 'gone' && back.strip.fallbacks === 1, back);
    const after = await page.evaluate((a) => !!JSON.parse(JSON.stringify(a)).streamingData, nativeResponse('abc123def45'));
    check('native video fallback: its next player response keeps its streams', after);

    const frame = await page.evaluate(() => ({ other: window.__streamShield.nativeFrame('nativeVid01') }));
    check("native video: the app's first frame is taken only for the video shown", frame.other === 'no', frame);
    // Review of round 2, page-6: the shown video's first frame is taken (once), and the page's
    // next report says the frame is shown (the Ask ✦'s entrance waits for it).
    const shownFrame = await page.evaluate(async () => {
        const s = window.__streamShield;
        const ok = s.nativeFrame('abc123def45');
        const again = s.nativeFrame('abc123def45');
        window.__bridgeLog.length = 0;
        const v = document.querySelector('video');
        v.muted = true;
        await v.play().catch(() => {});
        await new Promise((res) => setTimeout(res, 400));
        v.pause();
        await new Promise((res) => setTimeout(res, 200));
        const states = window.__bridgeLog.filter((e) => e[0] === 'state').map((e) => e[1]);
        return { ok, again, frames: states.map((x) => x.frame), ids: states.map((x) => x.videoId) };
    });
    check("native video: the shown video's first frame is taken once, and reported",
        shownFrame.ok === 'ok' && shownFrame.again === 'no' && shownFrame.frames.length > 0 && shownFrame.frames.every((f) => f === true), shownFrame);
    // No player API to ask: 'no' (the app then loads the page at the point).
    const noPlayer = await page.evaluate(() => {
        const s = window.__streamShield;
        s.setConfig({ nativeVideo: 'abc123def45' });
        JSON.parse(JSON.stringify({ responseContext: {}, playabilityStatus: { status: 'OK' }, streamingData: { adaptiveFormats: [{ itag: 248 }] },
            videoDetails: { videoId: 'abc123def45', lengthSeconds: '300' } }));    // (not the clip's length: no earlier seek applies to it)
        s.setConfig({ nativeVideo: '' });
        const p = document.getElementById('movie_player');
        const load = p.loadVideoById;
        p.loadVideoById = undefined;
        const answer = s.nativeFallback('abc123def45', 15, true);
        p.loadVideoById = load;
        return { answer, ids: s.internals.nativeStrip().ids };
    });
    check("native video fallback: no player to ask answers 'no' and keeps the mark", noPlayer.answer === 'no' && noPlayer.ids.includes('abc123def45'), noPlayer);
    // The fallback audit of 28 Dec 2026 (C): the app holds the native picture's last frame over the
    // page until the page's own player draws its first frame. So a fallback forgets the first frame
    // the app's player drew (a report with frame false at once), and the page's next drawn frame is
    // reported as its own.
    const forgot = await page.evaluate(async () => {
        const s = window.__streamShield;
        window.__bridgeLog.length = 0;
        const answer = s.nativeFallback('abc123def45', 15, true);
        const first = window.__bridgeLog.filter((e) => e[0] === 'state').map((e) => e[1].frame);
        const v = document.querySelector('video');
        v.muted = true;
        await v.play().catch(() => {});
        await new Promise((res) => setTimeout(res, 400));
        v.pause();
        await new Promise((res) => setTimeout(res, 200));
        const all = window.__bridgeLog.filter((e) => e[0] === 'state').map((e) => e[1].frame);
        return { answer, first, last: all.length ? all[all.length - 1] : null };
    });
    check("native video fallback: the app's first frame is forgotten, the page's own is reported",
        forgot.answer === 'ok' && forgot.first.length > 0 && forgot.first[0] === false && forgot.last === true, forgot);
    // The page's play() is never refused for the native video (refusing it on m.youtube once came
    // with a ~30 s black start screen): a play() call plays.
    await page.evaluate(() => window.__streamShield.setConfig({ nativeVideo: 'abc123def45' }));
    const played = await page.evaluate(async () => {
        const v = document.querySelector('video');
        if (!v) return { video: false };
        v.muted = true;
        v.pause();
        const answer = await v.play().then(() => 'played', (e) => 'refused: ' + e.name);
        await new Promise((r) => setTimeout(r, 200));
        return { video: true, answer, paused: v.paused };
    });
    check("native video: the page's play() is left alone (never refused on m.youtube)",
        played.video && played.answer === 'played' && played.paused === false, played);
    await context.close();
}
{
    // 28 Dec 2026 (the owner: no detour through another video): the app's player takes over the
    // very video this page's own player has (nativeTakeOver). Its time is answered, the video
    // paused, the player told to load it again, and that response loses its streams although no
    // config names it yet (a config sent before the app's own must not let it play here too).
    const { context, page } = await openWatchPage({});
    const take = await page.evaluate(async () => {
        const s = window.__streamShield;
        window.__loads = [];
        const p = document.getElementById('movie_player');
        p.loadVideoById = function (a) { window.__loads.push(a); };
        const v = document.querySelector('video');
        v.muted = true;
        await v.play().catch(() => {});
        await new Promise((r) => setTimeout(r, 1200));
        const before = v.currentTime;
        const other = JSON.parse(s.nativeTakeOver('otherVid001'));
        const answer = JSON.parse(s.nativeTakeOver('abc123def45'));
        // Asked again before the app acted (a second tap on the same row): the same answer, no reload.
        const again = JSON.parse(s.nativeTakeOver('abc123def45'));
        const paused = v.paused;
        s.setConfig({ nativeVideo: '' });
        const resp = JSON.parse(JSON.stringify({ responseContext: {}, playabilityStatus: { status: 'OK' },
            streamingData: { adaptiveFormats: [{ itag: 248 }] }, videoDetails: { videoId: 'abc123def45', lengthSeconds: '300' } }));
        const otherResp = JSON.parse(JSON.stringify({ responseContext: {}, playabilityStatus: { status: 'OK' },
            streamingData: { adaptiveFormats: [{ itag: 248 }] }, videoDetails: { videoId: 'otherVid002', lengthSeconds: '300' } }));
        const take = s.internals.nativeStrip().take;
        const loads = window.__loads.slice();
        // Handed back at once (the experiment switched off): the response that brings the
        // streams back is not stripped by the take-over's mark.
        const fell = s.nativeFallback('abc123def45', 1, true);
        const back = JSON.parse(JSON.stringify({ responseContext: {}, playabilityStatus: { status: 'OK' },
            streamingData: { adaptiveFormats: [{ itag: 248 }] }, videoDetails: { videoId: 'abc123def45', lengthSeconds: '300' } }));
        return { before, other: other.s, answer, again, paused, loads, stripped: !resp.streamingData, otherKept: !!otherResp.streamingData,
            take, fell, backKept: !!back.streamingData, takeAfter: s.internals.nativeStrip().take.id };
    });
    check("native take-over: another video shown answers 'gone'", take.other === 'gone', take);
    check("native take-over: the page's time answered, its video paused and loaded again from there",
        take.answer.s === 'ok' && take.answer.t > 0.3 && Math.abs(take.answer.t - take.before) < 1 && take.paused &&
        take.loads.length === 1 && take.loads[0].videoId === 'abc123def45' && take.loads[0].startSeconds === Math.floor(take.answer.t), take);
    check('native take-over: asked again while it is under way, the first answer and no second load',
        take.again.s === 'ok' && take.again.t === take.answer.t && take.loads.length === 1, take);
    check('native take-over: its next response loses its streams before the config names it; others keep theirs',
        take.stripped && take.otherKept && take.take.id === 'abc123def45' && take.take.count === 1, take);
    check("native take-over: handed back, the page's next response keeps its streams",
        take.fell === 'ok' && take.backKept && take.takeAfter === '', take);

    // The native CC button's choice is saved as YouTube's own, and the page's reports say so.
    const cc = await page.evaluate(async () => {
        const s = window.__streamShield;
        const on = s.setCaptionsChosen(true);
        const savedOn = JSON.parse(localStorage.getItem('yt-player-caption-persistence')).data;
        window.__bridgeLog.length = 0;
        const v = document.querySelector('video');
        await v.play().catch(() => {});
        await new Promise((r) => setTimeout(r, 300));
        v.pause();
        await new Promise((r) => setTimeout(r, 200));
        const reported = window.__bridgeLog.filter((e) => e[0] === 'state').map((e) => e[1].cc);
        s.setCaptionsChosen(false);
        const savedOff = JSON.parse(localStorage.getItem('yt-player-caption-persistence')).data;
        return { on, savedOn, savedOff, reported };
    });
    check("native CC button: saved in YouTube's own key, and reported as chosen",
        cc.on === 'ok' && cc.savedOn === 'true' && cc.savedOff === 'false' && cc.reported.length > 0 && cc.reported.every((x) => x === true), cc);
    await context.close();
}
{
    // Upright full screen is not the page's while the app's player shows the video: its own player
    // has no streams (its full screen would show YouTube's error over the native picture).
    const { context, page } = await openWatchPage({ pull: 'minimize', nativePull: true, nativeVideo: 'abc123def45' }, undefined, '', { hasTouch: true });
    await page.evaluate(() => {
        const b = document.createElement('button');
        b.className = 'icon-button fullscreen-icon';
        b.addEventListener('click', () => window.__bridgeLog.push(['fullscreenClick']));
        document.body.appendChild(b);
    });
    const log = () => page.evaluate(() => {
        const l = window.__bridgeLog.map((e) => e[0]).filter((k) => k === 'upright' || k === 'uprightCandidate' || k === 'fullscreenClick');
        window.__bridgeLog.length = 0;
        return l;
    });
    await log();
    await drag(page, '.slim-video-information-title', 0, 200, 8, true);
    await sleep(100);
    let l = await log();
    check('native video: a swipe below it neither offers the app upright full screen nor goes full screen itself', l.length === 0, l);
    const armed = await page.evaluate(() => window.__streamShield.armUprightFullscreen());
    const box = await page.evaluate(() => { const r = document.querySelector('video').getBoundingClientRect(); return { x: r.left + 20, y: r.top + 20 }; });
    await page.touchscreen.tap(box.x, box.y);
    await sleep(400);
    l = await log();
    check("native video: an armed tap does not press the page's full-screen button either", !l.includes('fullscreenClick') && !l.includes('upright'), [armed, l]);
    await page.evaluate(() => document.fullscreenElement && document.exitFullscreen());
    await page.evaluate(() => window.__streamShield.setConfig({ nativeVideo: '' }));
    await drag(page, '.slim-video-information-title', 0, 200, 8, true);
    await sleep(100);
    l = await log();
    check('native video let go: the swipe below the video is offered to the app again', l.includes('uprightCandidate'), l);
    await context.close();
}
{
    // A video the app played natively and let go (another one tapped in the page), shown again by
    // Back without a fresh player response: the page's player loads it, where the app left it.
    const { context, page } = await openWatchPage({ nativeVideo: 'abc123def45' });
    const before = await page.evaluate(() => window.__streamShield.internals.nativeStrip());
    await page.evaluate(() => {
        window.__loads = [];
        document.getElementById('movie_player').loadVideoById = function (a) { window.__loads.push(a); };
    });
    // While the app still has it: nothing is revived.
    await sleep(3200);
    const kept = await page.evaluate(() => window.__loads.length);
    check('native video: no revive while the app plays it', before.ids.includes('abc123def45') && kept === 0, [before, kept]);
    const letGo = await page.evaluate(() => {
        window.__streamShield.setConfig({ nativeVideo: '' });
        return { ok: window.__streamShield.nativeLetGo('abc123def45', 75, -1), unknown: window.__streamShield.nativeLetGo('neverSeen01', 5, -1) };
    });
    // Let go while this page still shows it (the app loads another page, which takes a while to
    // come): the old page never starts it (review of round 2, page-1).
    await sleep(3200);
    const stillHere = await page.evaluate(() => ({ loads: window.__loads.length, strip: window.__streamShield.internals.nativeStrip() }));
    check('native video let go while still shown (the app loading another page): not revived',
        stillHere.loads === 0 && stillHere.strip.ids.includes('abc123def45') && !stillHere.strip.away.includes('abc123def45'), stillHere);
    // The page moves on (a video tapped in it) and comes back by Back.
    await page.evaluate(() => history.pushState({}, '', '/watch?v=otherVid009'));
    await page.evaluate(() => new Promise((res) => { window.addEventListener('popstate', res, { once: true }); history.back(); }));
    await page.waitForFunction(() => window.__loads.length > 0, null, { timeout: 6000 }).catch(() => {});
    const revived = await page.evaluate(() => ({ loads: window.__loads, strip: window.__streamShield.internals.nativeStrip() }));
    check('native video let go and shown again: its player loads it with its streams where the app left it',
        letGo.ok === 'ok' && letGo.unknown === 'no' && revived.loads.length === 1 && revived.loads[0].videoId === 'abc123def45' &&
        revived.loads[0].startSeconds === 75 && revived.strip.revived === 1 && !revived.strip.ids.includes('abc123def45'), [letGo, revived]);
    await sleep(3200);
    const once = await page.evaluate(() => window.__loads.length);
    check('native video revive: once only', once === 1, once);

    // The app's player gave it up (a fallback): the strip is cleared but no let-go point is sent,
    // and the app hands it over itself, also once the network is back (nativeFallback). Not
    // revived meanwhile, even after leaving and coming back (review of round 2, page-3).
    await page.evaluate(() => {
        const s = window.__streamShield;
        s.setConfig({ nativeVideo: 'abc123def45' });
        JSON.parse(JSON.stringify({ responseContext: {}, playabilityStatus: { status: 'OK' }, streamingData: { adaptiveFormats: [{ itag: 248 }] },
            videoDetails: { videoId: 'abc123def45', lengthSeconds: '30' } }));
        s.setConfig({ nativeVideo: '' });
        history.pushState({}, '', '/watch?v=otherVid009');
    });
    await page.evaluate(() => new Promise((res) => { window.addEventListener('popstate', res, { once: true }); history.back(); }));
    await sleep(3200);
    const fellBack = await page.evaluate(() => ({ loads: window.__loads.length, strip: window.__streamShield.internals.nativeStrip() }));
    check('native video given up (waiting for its handover): never revived by the page',
        fellBack.loads === 1 && fellBack.strip.ids.includes('abc123def45'), fellBack);

    // A fresh response that keeps its streams (YouTube fetched it again) needs no revive.
    const fresh = await page.evaluate(() => {
        window.__streamShield.setConfig({ nativeVideo: 'otherVid001' });
        JSON.parse(JSON.stringify({ responseContext: {}, playabilityStatus: { status: 'OK' }, streamingData: { adaptiveFormats: [{ itag: 248 }] },
            videoDetails: { videoId: 'otherVid001', lengthSeconds: '60' } }));
        const stripped = window.__streamShield.internals.nativeStrip().ids.includes('otherVid001');
        window.__streamShield.setConfig({ nativeVideo: '' });
        const r = JSON.parse(JSON.stringify({ responseContext: {}, playabilityStatus: { status: 'OK' }, streamingData: { adaptiveFormats: [{ itag: 248 }] },
            videoDetails: { videoId: 'otherVid001', lengthSeconds: '60' } }));
        return { stripped, kept: !!r.streamingData, ids: window.__streamShield.internals.nativeStrip().ids };
    });
    check('native video: a later response with its streams clears the mark (nothing to revive)',
        fresh.stripped && fresh.kept && !fresh.ids.includes('otherVid001'), fresh);
    await context.close();
}
{
    // Back to a video the app played natively and let go (another one tapped in the page), when
    // YouTube fetches its player response again, with its streams: its player would start it from
    // 0:00 (the 4702 test: 9bZkp7q19f0 from 0:04, not ~20 s); it continues where the app left it.
    const { context, page } = await openWatchPage({ nativeVideo: 'abc123def45' });
    const r = await page.evaluate(async () => {
        const s = window.__streamShield;
        s.setConfig({ nativeVideo: '' });
        const letGo = s.nativeLetGo('abc123def45', 12, -1);
        // Another video tapped in the page, then Back (popstate) to this one.
        history.pushState({}, '', '/watch?v=otherVid009');
        await new Promise((res) => { window.addEventListener('popstate', res, { once: true }); history.back(); });
        JSON.parse(JSON.stringify({ responseContext: {}, playabilityStatus: { status: 'OK' }, streamingData: { adaptiveFormats: [{ itag: 248 }] },
            videoDetails: { videoId: 'abc123def45', lengthSeconds: '30' } }));
        const strip = s.internals.nativeStrip();
        // YouTube's player loads the video again and starts it from its start (the seek made at
        // once landed on the media it held, the same clip here): checked again when it plays.
        const v = document.querySelector('video');
        v.muted = true;
        v.load();
        await new Promise((res) => v.addEventListener('loadedmetadata', res, { once: true }));
        await v.play().catch(() => {});
        await new Promise((res) => setTimeout(res, 400));
        return { letGo, strip, at: v.currentTime, after: s.internals.nativeStrip() };
    });
    check('native video let go, its fresh response on Back: the page continues where the app left it',
        r.letGo === 'ok' && r.strip.resumed === 1 && r.strip.seek && r.strip.seek.id === 'abc123def45' && r.strip.seek.pos === 12 &&
        !r.strip.ids.includes('abc123def45') && Math.abs(r.at - 12) < 1.5, r);
    check('native video let go: not revived as well (one load)', r.after.revived === 0, r.after);
    // Never let go (no point): a fresh response sets no seek.
    const none = await page.evaluate(() => {
        const s = window.__streamShield;
        s.setConfig({ nativeVideo: 'otherVid002' });
        JSON.parse(JSON.stringify({ responseContext: {}, playabilityStatus: { status: 'OK' }, streamingData: { adaptiveFormats: [{ itag: 248 }] },
            videoDetails: { videoId: 'otherVid002', lengthSeconds: '60' } }));
        s.setConfig({ nativeVideo: '' });
        JSON.parse(JSON.stringify({ responseContext: {}, playabilityStatus: { status: 'OK' }, streamingData: { adaptiveFormats: [{ itag: 248 }] },
            videoDetails: { videoId: 'otherVid002', lengthSeconds: '60' } }));
        return s.internals.nativeStrip();
    });
    check('native video: a fresh response of a video never let go seeks nothing', none.resumed === 1 && !none.ids.includes('otherVid002'), none);

    // Review of round 2: the let-go point applies only on the way back (page-4), and an address's
    // t= counts as the user's only when it is not the app's own open's (life-2); the strips are
    // forgotten by last use (page-5).
    const cases = await page.evaluate(async () => {
        const s = window.__streamShield;
        const strip = (id) => {
            s.setConfig({ nativeVideo: id });
            JSON.parse(JSON.stringify({ responseContext: {}, playabilityStatus: { status: 'OK' }, streamingData: { adaptiveFormats: [{ itag: 248 }] },
                videoDetails: { videoId: id, lengthSeconds: '600' } }));
            s.setConfig({ nativeVideo: '' });
        };
        const fresh = (id) => JSON.parse(JSON.stringify({ responseContext: {}, playabilityStatus: { status: 'OK' },
            streamingData: { adaptiveFormats: [{ itag: 248 }] }, videoDetails: { videoId: id, lengthSeconds: '600' } }));
        const back = () => new Promise((res) => { window.addEventListener('popstate', res, { once: true }); history.back(); });
        const out = {};
        // A video let go, then tapped again in the page (pushState, not Back): YouTube's own start.
        history.replaceState({}, '', '/watch?v=tapVideo001');
        strip('tapVideo001');
        s.nativeLetGo('tapVideo001', 90, -1);
        history.pushState({}, '', '/watch?v=otherVid009');
        history.pushState({}, '', '/watch?v=tapVideo001');
        let before = s.internals.nativeStrip().resumed;
        fresh('tapVideo001');
        out.tap = { resumed: s.internals.nativeStrip().resumed - before, ids: s.internals.nativeStrip().ids };
        // Opened by the app with its resume point (&t=30s), let go at 1:30, Back to it: the
        // address still has the app's t=30s, so the let-go point wins.
        history.pushState({}, '', '/watch?v=resumeVid01&t=30s');
        strip('resumeVid01');
        s.nativeLetGo('resumeVid01', 90, 30);
        history.pushState({}, '', '/watch?v=otherVid009');
        await back();
        before = s.internals.nativeStrip().resumed;
        fresh('resumeVid01');
        const st = s.internals.nativeStrip();
        out.own = { resumed: st.resumed - before, seek: st.seek };
        // The same, but the address names another time (a comment's timestamp): that time wins.
        history.pushState({}, '', '/watch?v=stampVid001&t=10s');
        strip('stampVid001');
        s.nativeLetGo('stampVid001', 90, 30);
        history.pushState({}, '', '/watch?v=otherVid009');
        await back();
        before = s.internals.nativeStrip().resumed;
        fresh('stampVid001');
        out.stamp = { resumed: s.internals.nativeStrip().resumed - before };
        // Eight kept: the one stripped again is the newest, the oldest of the rest goes.
        ['lruVideo001', 'lruVideo002', 'lruVideo003', 'lruVideo004', 'lruVideo005', 'lruVideo006', 'lruVideo007', 'lruVideo008'].forEach(strip);
        strip('lruVideo001');
        strip('lruVideo009');
        out.lru = s.internals.nativeStrip().ids;
        return out;
    });
    check('native video let go, then tapped in the page (not Back): YouTube starts it, no jump to the let-go point',
        cases.tap.resumed === 0 && !cases.tap.ids.includes('tapVideo001'), cases.tap);
    check("native video let go, Back to it with the app's own t= in the address: continues at the let-go point",
        cases.own.resumed === 1 && cases.own.seek && cases.own.seek.id === 'resumeVid01' && cases.own.seek.pos === 90, cases.own);
    check('native video let go, Back to an address naming another time: that time wins', cases.stamp.resumed === 0, cases.stamp);
    check('native video strips: the one stripped again is kept, the least recently stripped is forgotten',
        cases.lru.includes('lruVideo001') && !cases.lru.includes('lruVideo002') && cases.lru.includes('lruVideo009') && cases.lru.length === 8, cases.lru);
    await context.close();
}
{
    const { context, page } = await openWatchPage({ nativeVideo: '' });
    // Final check of 28 Dec 2026: YouTube's own start (the address's t=) played a few seconds
    // before the seek to the let-go point landed. The sound is held off until it plays there.
    const hush = await page.evaluate(async () => {
        const s = window.__streamShield;
        const v = document.querySelector('video');
        history.replaceState({}, '', '/watch?v=hushVideo01&t=5s');
        s.setConfig({ nativeVideo: 'hushVideo01' });
        JSON.parse(JSON.stringify({ responseContext: {}, playabilityStatus: { status: 'OK' }, streamingData: { adaptiveFormats: [{ itag: 248 }] },
            videoDetails: { videoId: 'hushVideo01', lengthSeconds: '600' } }));
        s.setConfig({ nativeVideo: '' });
        s.nativeLetGo('hushVideo01', 20, 5);
        history.pushState({}, '', '/watch?v=otherVid009');
        await new Promise((res) => { window.addEventListener('popstate', res, { once: true }); history.back(); });
        v.pause();
        v.muted = false;
        JSON.parse(JSON.stringify({ responseContext: {}, playabilityStatus: { status: 'OK' }, streamingData: { adaptiveFormats: [{ itag: 248 }] },
            videoDetails: { videoId: 'hushVideo01', lengthSeconds: '600' } }));
        const beforeLoad = v.muted;
        v.load();
        await new Promise((res) => v.addEventListener('loadedmetadata', res, { once: true }));
        // YouTube's own start at the address's t=5s, after the page's seek.
        await new Promise((res) => setTimeout(res, 50));
        v.currentTime = 5;
        const seekUntil = Date.now() + 2000;
        while (Date.now() < seekUntil && (v.seeking || Math.abs(v.currentTime - 5) > 0.5)) await new Promise((res) => setTimeout(res, 20));
        const atStart = { muted: v.muted, at: v.currentTime };
        await v.play().catch(() => {});
        const until = Date.now() + 3000;
        while (Date.now() < until && (v.muted || Math.abs(v.currentTime - 20) > 1.5)) await new Promise((res) => setTimeout(res, 50));
        return { beforeLoad, atStart, end: { muted: v.muted, at: v.currentTime } };
    });
    check('native video let go, Back: silent while YouTube starts it at the address\'s time',
        hush.beforeLoad === false && hush.atStart.muted === true && Math.abs(hush.atStart.at - 5) < 0.5, hush);
    check('native video let go, Back: the sound is back once it plays at the let-go point',
        hush.end.muted === false && Math.abs(hush.end.at - 20) < 1.5, hush);
    await context.close();
}
{
    // Final review of 28 Dec 2026 (findings 1 and 2): the hush after Back to a natively played
    // video, in the orders the tester and the review describe.
    const { context, page } = await openWatchPage({ nativeVideo: '', sponsorModes: { selfpromo: 'skip' } });
    const r = await page.evaluate(async () => {
        const s = window.__streamShield;
        const v = document.querySelector('video');
        const sleep = (ms) => new Promise((res) => setTimeout(res, ms));
        const waitFor = async (f, ms) => { const u = Date.now() + ms; while (Date.now() < u && !f()) await sleep(25); return f(); };
        const response = (id, len) => JSON.parse(JSON.stringify({ responseContext: {}, playabilityStatus: { status: 'OK' },
            streamingData: { adaptiveFormats: [{ itag: 248 }] }, videoDetails: { videoId: id, lengthSeconds: len } }));
        // Played natively from the app's open at t=5s, let go at 0:20, another video, then Back.
        const backTo = async (id, len, mutedStart) => {
            v.pause();
            history.replaceState({}, '', '/watch?v=' + id + '&t=5s');
            s.setConfig({ nativeVideo: id });
            response(id, len);
            s.setConfig({ nativeVideo: '' });
            s.nativeLetGo(id, 20, 5);
            history.pushState({}, '', '/watch?v=otherVid009');
            await new Promise((res) => { window.addEventListener('popstate', res, { once: true }); history.back(); });
            v.muted = mutedStart;
            // YouTube's player swaps its media for the video it loads: nothing is held meanwhile
            // (with the old clip held, a length equal to the new video's made it count as that video).
            v.removeAttribute('src');
            v.load();
            response(id, len);
            v.src = '/clip.webm';
            v.load();
            await new Promise((res) => v.addEventListener('loadedmetadata', res, { once: true }));
            await waitFor(() => !v.seeking, 2000);
        };
        const out = {};

        // Finding 2: YouTube's own start (t=5) comes after the 'playing' recheck cleared the seek.
        await backTo('hushLate001', '600', false);
        await v.play().catch(() => {});
        await waitFor(() => !v.muted && Math.abs(v.currentTime - 20) < 1.5, 3000);
        out.landed = { muted: v.muted, at: v.currentTime, hush: s.internals.nativeStrip().hush };
        let heard = false;
        const listen = () => { if (!v.muted && Math.abs(v.currentTime - 5) < 2) heard = true; };
        ['seeking', 'seeked', 'timeupdate', 'playing'].forEach((t) => v.addEventListener(t, listen));
        // Muted as the seek starts (the page's listener runs first).
        v.addEventListener('seeking', () => { out.lateMuted = v.muted; }, { once: true });
        v.currentTime = 5;
        await waitFor(() => !v.seeking && !v.muted && Math.abs(v.currentTime - 20) < 1.5, 3000);
        await sleep(400);
        ['seeking', 'seeked', 'timeupdate', 'playing'].forEach((t) => v.removeEventListener(t, listen));
        out.late = { heard, muted: v.muted, at: v.currentTime, hush: s.internals.nativeStrip().hush };

        // Finding 1: a video YouTube started muted (its muted autoplay) gets its sound after the hush.
        await backTo('hushMute001', '600', true);
        v.currentTime = 5;   // YouTube's own start, before play
        await waitFor(() => !v.seeking, 2000);
        await v.play().catch(() => {});
        await waitFor(() => !v.muted && Math.abs(v.currentTime - 20) < 1.5, 4000);
        out.mutedStart = { muted: v.muted, at: v.currentTime, hush: s.internals.nativeStrip().hush.on };

        // The user's own seek during the hush (a touch just before): sound, at the user's place.
        await backTo('hushSeek001', '600', false);
        const hushedBefore = v.muted;
        document.body.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, isPrimary: true }));
        v.currentTime = 26;
        await waitFor(() => !v.seeking, 2000);
        await sleep(50);
        const afterSeek = { muted: v.muted, hush: s.internals.nativeStrip().hush };
        await v.play().catch(() => {});
        await sleep(700);
        out.userSeek = { hushedBefore, afterSeek, at: v.currentTime, muted: v.muted, seek: s.internals.nativeStrip().seek };

        // A SponsorBlock mute part at the let-go point (18-24 s): muted by the part, sound after it.
        // (After the touch above has aged: a seek within 3 s of a touch counts as the user's.)
        v.pause();
        await sleep(3200);
        await backTo('hushSpons01', '30', false);
        s.setSponsorSegments('hushSpons01', [{ s: 18, e: 24, c: 'selfpromo', a: 'mute', id: 'hmu1' }]);
        v.currentTime = 5;
        await waitFor(() => !v.seeking, 2000);
        await v.play().catch(() => {});
        await waitFor(() => !s.internals.nativeStrip().hush.on && v.currentTime > 20 && v.currentTime < 23, 4000);
        await sleep(300);
        out.inPart = { muted: v.muted, at: v.currentTime, hush: s.internals.nativeStrip().hush.on };
        await waitFor(() => v.currentTime > 24.6, 6000);
        await sleep(200);
        out.afterPart = { muted: v.muted, at: v.currentTime };
        v.pause();
        return out;
    });
    check('hush (finding 2): YouTube\'s own t= seek after the seek landed is silent and pulled back to the let-go point',
        r.landed.muted === false && r.landed.hush.guard === true && r.lateMuted === true && r.late.heard === false &&
        r.late.muted === false && Math.abs(r.late.at - 20) < 1.5 && r.late.hush.pulledBack === 1, r);
    check('hush (finding 1): a video YouTube started muted has sound once it plays at the let-go point',
        r.mutedStart.muted === false && r.mutedStart.hush === false && Math.abs(r.mutedStart.at - 20) < 1.5, r.mutedStart);
    check('hush: the user\'s own seek during it brings the sound back at once, at the user\'s place',
        r.userSeek.hushedBefore === true && r.userSeek.afterSeek.muted === false && r.userSeek.afterSeek.hush.on === false &&
        r.userSeek.afterSeek.hush.userSought === 1 && r.userSeek.at > 25 && r.userSeek.muted === false && r.userSeek.seek === null, r.userSeek);
    check('hush: a SponsorBlock mute part at the let-go point stays muted, and the sound comes back after it',
        r.inPart.muted === true && r.inPart.hush === false && r.afterPart.muted === false, { inPart: r.inPart, afterPart: r.afterPart });
    await context.close();
}
{
    // Review of round 2, life-1 / page-2: a fallback of a paused video (nativeFallback's third
    // argument false) has the page's player load it but keeps it paused: YouTube's own start is
    // paused again, until the user plays (the app's play, or a touch on the page just before).
    const { context, page } = await openWatchPage({ nativeVideo: 'abc123def45' });
    const r = await page.evaluate(async () => {
        const s = window.__streamShield;
        window.__loads = [];
        const p = document.getElementById('movie_player');
        p.loadVideoById = function (a) { window.__loads.push(a); document.querySelector('video').play().catch(() => {}); };
        s.setConfig({ nativeVideo: '' });
        const v = document.querySelector('video');
        v.muted = true;
        const answer = s.nativeFallback('abc123def45', 20, false);
        await new Promise((res) => setTimeout(res, 400));
        const held = { answer, loads: window.__loads.length, paused: v.paused, hold: s.internals.nativeStrip().hold };
        // YouTube starts it again by itself: paused again.
        await v.play().catch(() => {});
        await new Promise((res) => setTimeout(res, 300));
        held.again = v.paused;
        // The app's play: it plays.
        s.play();
        await new Promise((res) => setTimeout(res, 400));
        held.played = !v.paused;
        held.after = s.internals.nativeStrip().hold;
        return held;
    });
    check('native handover while paused: the page loads it, and keeps it paused (YouTube started it)',
        r.answer === 'ok' && r.loads === 1 && r.paused && r.hold.id === 'abc123def45' && r.hold.held >= 1 && r.hold.userPaused, r);
    check('native handover while paused: started again by YouTube, paused again', r.again === true, r);
    check("native handover while paused: the app's play plays it", r.played && r.after.id === '', r);
    // The page's own play button, touched by the user: theirs.
    await page.evaluate(() => {
        const s = window.__streamShield;
        const v = document.querySelector('video');
        v.pause();
        s.nativeFallback('abc123def45', 0, false);    // never stripped now: 'later', held all the same
    });
    const box = await page.evaluate(() => { const b = document.querySelector('video').getBoundingClientRect(); return { x: b.left + 30, y: b.top + 30 }; });
    await page.mouse.click(box.x, box.y);
    const touched = await page.evaluate(async () => {
        const v = document.querySelector('video');
        await v.play().catch(() => {});
        await new Promise((res) => setTimeout(res, 300));
        return { playing: !v.paused, hold: window.__streamShield.internals.nativeStrip().hold };
    });
    check("native handover while paused: a play right after the user's touch on the page is theirs",
        touched.playing && touched.hold.id === '', touched);
    // A playing handover is not held.
    const playing = await page.evaluate(() => {
        const s = window.__streamShield;
        s.setConfig({ nativeVideo: 'abc123def45' });
        JSON.parse(JSON.stringify({ responseContext: {}, playabilityStatus: { status: 'OK' }, streamingData: { adaptiveFormats: [{ itag: 248 }] },
            videoDetails: { videoId: 'abc123def45', lengthSeconds: '30' } }));
        s.setConfig({ nativeVideo: '' });
        return { answer: s.nativeFallback('abc123def45', 0, true), hold: s.internals.nativeStrip().hold };
    });
    check('native handover while playing: not held', playing.answer === 'ok' && playing.hold.id === '' && !playing.hold.userPaused, playing);
    await context.close();
}
{
    // A page the app loads again for a video handed over paused (config.nativePaused, the watch's
    // reload or no player to ask): YouTube's start is paused at once, and the app's handover
    // watch reads it 'paused' (not still loading), even if YouTube's player says unstarted.
    const { context, page } = await openWatchPage({ nativePaused: 'abc123def45' });
    const r = await page.evaluate(async () => {
        const s = window.__streamShield;
        const v = document.querySelector('video');
        v.muted = true;
        await v.play().catch(() => {});
        await new Promise((res) => setTimeout(res, 300));
        const p = document.getElementById('movie_player');
        p.getPlayerState = function () { return -1; };
        p.getPlayerResponse = function () { return { streamingData: {}, videoDetails: { videoId: 'abc123def45' } }; };
        // Its player response (the length of the media held), as YouTube's arrives.
        JSON.parse(JSON.stringify({ responseContext: {}, playabilityStatus: { status: 'OK' }, streamingData: { adaptiveFormats: [{ itag: 248 }] },
            videoDetails: { videoId: 'abc123def45', lengthSeconds: String(Math.round(v.duration)) } }));
        return { paused: v.paused, hold: s.internals.nativeStrip().hold, state: JSON.parse(s.nativeHandoverState('abc123def45')) };
    });
    check('native handover reloaded while paused: the new page keeps it paused', r.paused && r.hold.id === 'abc123def45' && r.hold.held >= 1, r);
    check("native handover reloaded while paused: the app's watch reads it paused", r.state.s === 'paused', r.state);
    await context.close();
}
{
    // A fallback: the page's player is sought to the handover point once its media loads, and the
    // app's watch reads what it does (nativeHandoverState): stuck without media or response
    // (YouTube's "An error occurred"), playing at its time, gone for another video, and whether
    // the user sought it (a touch on the player just before the seek).
    const { context, page } = await openWatchPage({ nativeVideo: 'abc123def45' }, undefined, '', { hasTouch: true });
    const st = (id) => page.evaluate((x) => JSON.parse(window.__streamShield.nativeHandoverState(x)), id);
    await page.evaluate(() => {
        window.__loads = [];
        const p = document.getElementById('movie_player');
        p.loadVideoById = function (a) { window.__loads.push(a); };
        p.getPlayerResponse = function () { return window.__pr; };
        p.getPlayerState = function () { return window.__st; };
        window.__pr = null;
        window.__st = -1;
        const v = document.querySelector('video');
        v.removeAttribute('src');
        v.load();
        window.__streamShield.setConfig({ nativeVideo: '' });
    });
    const answer = await page.evaluate(() => window.__streamShield.nativeFallback('abc123def45', 20));
    const stuck = await st('abc123def45');
    const gone = await st('otherVid001');
    check("native handover: the page's player without media or response reads stuck; another video gone",
        answer === 'ok' && stuck.s === 'stuck' && gone.s === 'gone', { answer, stuck, gone });
    // Its response with streams came, its media not yet: loading (page-6).
    const loading = await page.evaluate(() => {
        window.__pr = { streamingData: {}, videoDetails: { videoId: 'abc123def45' } };
        const out = JSON.parse(window.__streamShield.nativeHandoverState('abc123def45'));
        window.__pr = null;
        return out;
    });
    check('native handover: a response with streams and no media yet reads loading', loading.s === 'loading', loading);
    // Its media comes (YouTube's own start at 0:00): sought to 0:20 once loaded.
    await page.evaluate(async () => {
        window.__pr = { streamingData: {}, videoDetails: { videoId: 'abc123def45' } };
        const v = document.querySelector('video');
        v.src = '/clip.webm';
        v.muted = true;
        await new Promise((res) => v.addEventListener('loadedmetadata', res, { once: true }));
        await new Promise((res) => setTimeout(res, 200));
        window.__st = 1;
        await v.play().catch(() => {});
        await new Promise((res) => setTimeout(res, 300));
    });
    const playing = await st('abc123def45');
    check('native handover: the page plays it at the handover point, not from 0:00, no seek of the user',
        playing.s === 'playing' && playing.t >= 19 && playing.t <= 23 && playing.us === false, playing);
    const pausedNow = await page.evaluate(() => {
        window.__st = 2;
        document.querySelector('video').pause();
        return JSON.parse(window.__streamShield.nativeHandoverState('abc123def45'));
    });
    check('native handover: paused there reads paused, with its time (page-6)', pausedNow.s === 'paused' && pausedNow.t >= 19, pausedNow);
    await page.evaluate(() => document.querySelector('video').play().catch(() => {}));
    // The user taps the player and seeks: the guard is the user's to end.
    const box = await page.evaluate(() => { const r = document.querySelector('video').getBoundingClientRect(); return { x: r.left + 10, y: r.top + 10 }; });
    await page.touchscreen.tap(box.x, box.y);
    await page.evaluate(() => { document.querySelector('video').currentTime = 5; });
    await sleep(200);
    const sought = await st('abc123def45');
    check("native handover: a seek right after a touch on the player is the user's", sought.us === true, sought);
    await context.close();
}
{
    // After a native video's end (or on Next) the app opens the video the watch-next response named.
    const { context, page } = await openWatchPage();
    const next = await page.evaluate(() => {
        JSON.parse(JSON.stringify({ responseContext: {}, currentVideoEndpoint: { watchEndpoint: { videoId: 'abc123def45' } },
            contents: { singleColumnWatchNextResults: { autoplay: { autoplay: { sets: [{ autoplayVideo: { watchEndpoint: { videoId: 'autoNext001' } } }] } } } } }));
        JSON.parse(JSON.stringify({ responseContext: {}, currentVideoEndpoint: { watchEndpoint: { videoId: 'mixVideo001', playlistId: 'RDmix', index: 4 } },
            contents: { singleColumnWatchNextResults: { playlist: { playlist: { contents: [
                { playlistPanelVideoRenderer: { videoId: 'mixVideo001', navigationEndpoint: { watchEndpoint: { videoId: 'mixVideo001', playlistId: 'RDmix', index: 4 } } } },
                { playlistPanelVideoRenderer: { videoId: 'mixVideo002', navigationEndpoint: { watchEndpoint: { videoId: 'mixVideo002', playlistId: 'RDmix', index: 5 } } } }
            ] } } } } }));
        const s = window.__streamShield;
        const r = { auto: s.nextAfter('abc123def45', true), mix: s.nextAfter('mixVideo001', true), none: s.nextAfter('unknownVid1', true) };
        s.setConfig({ autoplay: false });
        r.autoOff = s.nextAfter('abc123def45', true);
        r.userNext = s.nextAfter('abc123def45', false);
        r.mixOff = s.nextAfter('mixVideo001', true);
        return r;
    });
    check('native video end: the suggestion YouTube named, with Autoplay on', /\/watch\?v=autoNext001$/.test(next.auto) && next.none === '', next);
    check('native video end: a mix keeps its list and place (index counts from 1)', /\/watch\?v=mixVideo002&list=RDmix&index=6$/.test(next.mix), next);
    check('native video end: Autoplay off stops after a suggestion, not in a mix; Next still moves on',
        next.autoOff === '' && /v=mixVideo002/.test(next.mixOff) && /v=autoNext001$/.test(next.userNext), next);
    await context.close();
}
{
    // Make-before-break (the app's NativeSwitchRule; the fallback audit of 28 Dec 2026, A): the
    // app's player plays on while this page's player prepares the video paused and muted a little
    // ahead (nativePrepare), then one switch (nativeSwitch) plays it here with sound.
    const fresh = (id, len, extra = {}) => ({ responseContext: {}, playabilityStatus: { status: 'OK' },
        streamingData: { adaptiveFormats: [{ itag: 248, mimeType: 'video/webm; codecs="vp9"' }] },
        videoDetails: { videoId: id, title: 'Prepared', author: 'A', channelId: 'UCsomeone0000000000000AA', lengthSeconds: String(len) }, ...extra });
    const { context, page } = await openWatchPage({ nativeVideo: 'abc123def45' });
    // The predicted hold-back after a scheduled pre-roll, from the response stripped at the open.
    const waits = await page.evaluate(() => {
        const f = (id) => ({ responseContext: {}, playabilityStatus: { status: 'OK' }, streamingData: { adaptiveFormats: [{ itag: 248 }] },
            videoDetails: { videoId: id, lengthSeconds: '300' } });
        const s = window.__streamShield;
        const strip = (id, extra) => {
            s.setConfig({ nativeVideo: id });
            JSON.parse(JSON.stringify(Object.assign(f(id), extra)));
        };
        strip('placement01', { adPlacements: [{ adPlacementRenderer: { config: { adPlacementConfig: { kind: 'AD_PLACEMENT_KIND_START' } },
            renderer: { instreamVideoAdRenderer: { skipOffsetMilliseconds: 5000 } } } },
        { adPlacementRenderer: { config: { adPlacementConfig: { kind: 'AD_PLACEMENT_KIND_END' } } } }] });
        strip('slotsNoSkip', { adSlots: [{ adSlotRenderer: { fulfillmentContent: { fulfilledLayout: { playerBytesAdLayoutRenderer: {} } } } }] });
        strip('longSkip001', { adPlacements: [{ adPlacementRenderer: { config: { adPlacementConfig: { kind: 'AD_PLACEMENT_KIND_START' } },
            renderer: { instreamVideoAdRenderer: { skipOffsetMilliseconds: 30000 } } } }] });
        strip('noAds000001', {});
        s.setConfig({ nativeVideo: 'abc123def45' });
        return { placement: s.nativePrerollWait('placement01'), slots: s.nativePrerollWait('slotsNoSkip'), long: s.nativePrerollWait('longSkip001'),
            none: s.nativePrerollWait('noAds000001'), unknown: s.nativePrerollWait('neverSeen01') };
    });
    check('make-before-break: the pre-roll wait is 0.8 x the START skip offset (Flow\'s PrerollWait), at most 8 s, 0 without one',
        waits.placement === 4000 && waits.slots === 4000 && waits.long === 8000 && waits.none === 0 && waits.unknown === 0, waits);

    const prepared = await page.evaluate(async (base) => {
        const f = (id, len) => Object.assign(JSON.parse(JSON.stringify(base)), { videoDetails: Object.assign({}, base.videoDetails, { videoId: id, lengthSeconds: String(len) }) });
        const s = window.__streamShield;
        const v = document.querySelector('video');
        const p = document.getElementById('movie_player');
        window.__loads = [];
        // YouTube's loadVideoById starts the video by itself.
        p.loadVideoById = function (a) { window.__loads.push(a); v.play().catch(() => {}); };
        v.muted = false;
        const len = Math.round(v.duration);
        s.setConfig({ nativePrepare: 'abc123def45' });
        const answer = s.nativePrepare('abc123def45', 2);
        const gone = s.nativePrepare('otherVid001', 2);
        // Its fresh response arrives while the app's config still names it native: streams kept.
        const r = JSON.parse(JSON.stringify(f('abc123def45', len)));
        await new Promise((res) => setTimeout(res, 500));
        // Section 4's unmute leaves it silent.
        v.dispatchEvent(new Event('volumechange'));
        // The app looks every 0.5 s: the first look also seeks it to the point.
        JSON.parse(s.nativePrepareState('abc123def45'));
        await new Promise((res) => setTimeout(res, 500));
        const state = JSON.parse(s.nativePrepareState('abc123def45'));
        return { answer, gone, loads: window.__loads, kept: !!r.streamingData, paused: v.paused, muted: v.muted, at: v.currentTime,
            state, prep: s.internals.nativeStrip().prep, hold: s.internals.nativeStrip().hold };
    }, fresh('abc123def45', 0));
    check('make-before-break: nativePrepare loads it at the point; another video shown is "gone"',
        prepared.answer === 'ok' && prepared.gone === 'gone' && prepared.loads.length === 1 && prepared.loads[0].videoId === 'abc123def45' &&
        prepared.loads[0].startSeconds === 2, prepared);
    check("make-before-break: the prepared video's fresh response keeps its streams", prepared.kept, prepared);
    check('make-before-break: YouTube\'s own start is paused and the sound is off until the switch',
        prepared.paused && prepared.muted && prepared.prep.id === 'abc123def45' && prepared.prep.muted && prepared.hold.id === 'abc123def45', prepared);
    check('make-before-break: nativePrepareState says ready at the point', prepared.state.s === 'ready' && Math.abs(prepared.state.t - 2) < 0.5 && prepared.state.rs >= 3, prepared.state);
    // A tap on the page around it does not let YouTube's start through (the app's player plays it).
    const box = await page.evaluate(() => { const b = document.querySelector('video').getBoundingClientRect(); return { x: b.left + 30, y: b.top + 30 }; });
    await page.mouse.click(box.x, box.y);
    const strict = await page.evaluate(async () => {
        const v = document.querySelector('video');
        await v.play().catch(() => {});
        await new Promise((res) => setTimeout(res, 300));
        return { paused: v.paused, muted: v.muted };
    });
    check('make-before-break: held strictly while it prepares (a touch on the page is not its play)', strict.paused && strict.muted, strict);

    // The switch: plays from the app's position, with sound, nothing loaded again.
    const switched = await page.evaluate(async () => {
        const s = window.__streamShield;
        const v = document.querySelector('video');
        window.__bridgeLog.length = 0;
        const answer = s.nativeSwitch('abc123def45', 2.6, true);
        await new Promise((res) => setTimeout(res, 500));
        return { answer, loads: window.__loads.length, playing: !v.paused, muted: v.muted, at: v.currentTime,
            prep: s.internals.nativeStrip().prep, hold: s.internals.nativeStrip().hold, cfg: s.getConfig().nativeVideo };
    });
    check('make-before-break: the switch plays it from the app\'s position with sound, no second load',
        switched.answer === 'ok' && switched.loads === 1 && switched.playing && !switched.muted && switched.at >= 2.5 &&
        switched.prep.id === '' && switched.prep.switched === 1 && switched.hold.id === '' && switched.cfg === '', switched);

    // Paused at the switch: stays paused (and muted no longer), the hold keeps YouTube's starts paused.
    const pausedSwitch = await page.evaluate(async () => {
        const s = window.__streamShield;
        const v = document.querySelector('video');
        // (Past the 1.5 s in which a play after a touch on the page counts as the user's.)
        await new Promise((res) => setTimeout(res, 1600));
        v.pause();
        s.setConfig({ nativeVideo: 'abc123def45' });
        s.nativePrepare('abc123def45', 1);
        await new Promise((res) => setTimeout(res, 300));
        const answer = s.nativeSwitch('abc123def45', 1, false);
        await v.play().catch(() => {});
        await new Promise((res) => setTimeout(res, 300));
        return { answer, paused: v.paused, muted: v.muted, hold: s.internals.nativeStrip().hold };
    });
    check('make-before-break: a paused switch stays paused', pausedSwitch.answer === 'ok' && pausedSwitch.paused && !pausedSwitch.muted &&
        pausedSwitch.hold.id === 'abc123def45', pausedSwitch);

    // Cancelled (the app opened another video): it stays paused here, the sound as it was.
    const cancelled = await page.evaluate(async () => {
        const s = window.__streamShield;
        const v = document.querySelector('video');
        v.pause();
        v.muted = false;
        s.nativePrepare('abc123def45', 1);
        await new Promise((res) => setTimeout(res, 200));
        const wasMuted = v.muted;
        const answer = s.nativePrepareCancel('abc123def45');
        const again = s.nativePrepareCancel('abc123def45');
        return { wasMuted, answer, again, muted: v.muted, paused: v.paused, prep: s.internals.nativeStrip().prep };
    });
    check('make-before-break: a cancel leaves it paused, its sound as before', cancelled.wasMuted && cancelled.answer === 'ok' &&
        cancelled.again === 'no' && !cancelled.muted && cancelled.paused && cancelled.prep.cancelled === 1 && cancelled.prep.id === '', cancelled);

    // The old hand-over while it is prepared (the app gave up deciding): nothing loaded again.
    const viaFallback = await page.evaluate(async () => {
        const s = window.__streamShield;
        window.__loads = [];
        s.nativePrepare('abc123def45', 1);
        const before = window.__loads.length;
        const answer = s.nativeFallback('abc123def45', 1, true);
        await new Promise((res) => setTimeout(res, 300));
        return { before, after: window.__loads.length, answer, playing: !document.querySelector('video').paused };
    });
    check('make-before-break: nativeFallback of a prepared video switches, no second load',
        viaFallback.answer === 'ok' && viaFallback.before === 1 && viaFallback.after === 1 && viaFallback.playing, viaFallback);

    // A page ready at the point is not sought again at the switch (final check of 28 Dec 2026:
    // every switch sought, 0.25-0.6 s of silence even with the page ready there).
    const noSeek = await page.evaluate(async () => {
        const s = window.__streamShield;
        const v = document.querySelector('video');
        v.pause();
        s.setConfig({ nativeVideo: 'abc123def45' });
        s.nativePrepare('abc123def45', 3);
        let state = {};
        for (let i = 0; i < 20 && state.s !== 'ready'; i++) {
            await new Promise((res) => setTimeout(res, 150));
            state = JSON.parse(s.nativePrepareState('abc123def45'));
        }
        let seeks = 0;
        const count = () => { seeks++; };
        v.addEventListener('seeking', count);
        const answer = s.nativeSwitch('abc123def45', v.currentTime + 0.1, true);
        await new Promise((res) => setTimeout(res, 600));
        v.removeEventListener('seeking', count);
        return { state: state.s, answer, seeks, playing: !v.paused };
    });
    check('make-before-break: a switch within 0.3 s of the prepared point plays without a seek',
        noSeek.state === 'ready' && noSeek.answer === 'ok' && noSeek.seeks === 0 && noSeek.playing, noSeek);

    // A page ready only after the app's position passed the point (NativeSwitchRule RETARGET; the
    // final check's pre-roll runs, a seek at the switch cost 1-3 s of silence): it moves on, still
    // paused, muted and held, reports where its buffer ends, is ready again there, and the switch
    // then needs no seek.
    const moved = await page.evaluate(async () => {
        const s = window.__streamShield;
        const v = document.querySelector('video');
        v.pause();
        v.muted = false;
        s.setConfig({ nativeVideo: 'abc123def45' });
        const untouched = s.nativeRetarget('abc123def45', 4);
        s.nativePrepare('abc123def45', 1);
        let first = {};
        for (let i = 0; i < 20 && first.s !== 'ready'; i++) {
            await new Promise((res) => setTimeout(res, 150));
            first = JSON.parse(s.nativePrepareState('abc123def45'));
        }
        const gone = s.nativeRetarget('otherVid001', 4);
        // (Review of 5308de4..cb33eb7, 6: proven by the seek's own event, from a time away from 4 s.)
        const before = v.currentTime;
        let moveSeeks = 0;
        const countMove = () => { moveSeeks++; };
        v.addEventListener('seeking', countMove);
        const answer = s.nativeRetarget('abc123def45', 4);
        await new Promise((res) => setTimeout(res, 50));
        v.removeEventListener('seeking', countMove);
        const seekingAt = before < 3 && moveSeeks >= 1 && Math.abs(v.currentTime - 4) < 0.1;
        // YouTube's own start meanwhile stays paused and silent.
        await v.play().catch(() => {});
        await new Promise((res) => setTimeout(res, 200));
        const held = { paused: v.paused, muted: v.muted };
        let again = {};
        for (let i = 0; i < 20 && again.s !== 'ready'; i++) {
            await new Promise((res) => setTimeout(res, 150));
            again = JSON.parse(s.nativePrepareState('abc123def45'));
        }
        let seeks = 0;
        const count = () => { seeks++; };
        v.addEventListener('seeking', count);
        const switched = s.nativeSwitch('abc123def45', v.currentTime + 0.05, true);
        await new Promise((res) => setTimeout(res, 600));
        v.removeEventListener('seeking', count);
        return { untouched, first, gone, answer, seekingAt, held, again, switched, seeks, playing: !v.paused, muted: v.muted,
            prep: s.internals.nativeStrip().prep };
    });
    check('make-before-break: nativePrepareState reports the end of what is buffered from its time on',
        moved.first.s === 'ready' && moved.first.be >= moved.first.t && moved.first.be > 0, moved.first);
    check('make-before-break: a page ready late moves on (nativeRetarget), paused, muted and held; nothing prepared or another video: no / gone',
        moved.untouched === 'no' && moved.gone === 'gone' && moved.answer === 'ok' && moved.seekingAt && moved.held.paused && moved.held.muted, moved);
    check('make-before-break: ready again at the new point, and the switch there needs no seek',
        moved.again.s === 'ready' && Math.abs(moved.again.t - 4) < 0.5 && moved.switched === 'ok' && moved.seeks === 0 && moved.playing && !moved.muted &&
        moved.prep.moves === 1 && moved.prep.moved >= 1, moved);

    // A preparing cancelled while the app's player plays on (offline): the page's copy, which now
    // has its streams, stays paused and silent; a touch on the page does not start it.
    const keptSilent = await page.evaluate(async () => {
        const s = window.__streamShield;
        const v = document.querySelector('video');
        v.pause();
        v.muted = false;
        s.setConfig({ nativeVideo: 'abc123def45' });
        s.nativePrepare('abc123def45', 1);
        await new Promise((res) => setTimeout(res, 200));
        const answer = s.nativePrepareCancel('abc123def45', true);
        return { answer, muted: v.muted, paused: v.paused };
    });
    const vbox = await page.evaluate(() => { const b = document.querySelector('video').getBoundingClientRect(); return { x: b.left + 30, y: b.top + 30 }; });
    await page.mouse.click(vbox.x, vbox.y);
    const afterTouch = await page.evaluate(async () => {
        const v = document.querySelector('video');
        await v.play().catch(() => {});
        await new Promise((res) => setTimeout(res, 300));
        v.dispatchEvent(new Event('volumechange'));
        await new Promise((res) => setTimeout(res, 100));
        return { muted: v.muted, paused: v.paused };
    });
    check('make-before-break: a cancel while the app plays on keeps the page\'s copy paused and silent, also after a touch',
        keptSilent.answer === 'ok' && keptSilent.muted && keptSilent.paused && afterTouch.muted && afterTouch.paused, { keptSilent, afterTouch });

    // A page that replaced the preparing one (config.nativePrepare still names the video, but this
    // page never prepared it): its response is stripped as any native video's, no second sound.
    const replaced = await page.evaluate((base) => {
        const s = window.__streamShield;
        s.setConfig({ nativeVideo: 'abc123def45', nativePrepare: 'abc123def45' });
        const r = JSON.parse(JSON.stringify(Object.assign({}, base, { videoDetails: Object.assign({}, base.videoDetails, { lengthSeconds: '30' }) })));
        s.setConfig({ nativeVideo: '', nativePrepare: '' });
        return { stripped: !r.streamingData, prep: s.internals.nativeStrip().prep.id };
    }, fresh('abc123def45', 30));
    check('make-before-break: config.nativePrepare alone does not keep the streams (a replaced page)',
        replaced.stripped && replaced.prep === '', replaced);

    // The range holding its time, start and end (the app's offline switch needs the native
    // position inside it; review of 5308de4..cb33eb7, finding 1).
    const range = await page.evaluate(async () => {
        const s = window.__streamShield;
        const v = document.querySelector('video');
        v.pause();
        s.setConfig({ nativeVideo: 'abc123def45' });
        s.nativePrepare('abc123def45', 2);
        let st = {};
        for (let i = 0; i < 20 && st.s !== 'ready'; i++) {
            await new Promise((res) => setTimeout(res, 150));
            st = JSON.parse(s.nativePrepareState('abc123def45'));
        }
        return st;
    });
    check('make-before-break: nativePrepareState reports the start of the buffered range too (bs <= t <= be)',
        range.s === 'ready' && range.bs >= 0 && range.bs <= range.t && range.be >= range.t, range);

    // The app lets the native video go while the page prepares (another video, a song): its
    // config still names the video when the cancel comes, which now says the app does not play
    // on: the sound goes back as it was (review of 5308de4..cb33eb7, finding 3: left muted).
    const letGo = await page.evaluate(async () => {
        const s = window.__streamShield;
        const v = document.querySelector('video');
        v.pause();
        v.muted = false;
        s.setConfig({ nativeVideo: 'abc123def45' });
        s.nativePrepare('abc123def45', 1);
        await new Promise((res) => setTimeout(res, 200));
        const mutedWhilePrepared = v.muted;
        const answer = s.nativePrepareCancel('abc123def45', false);
        s.setConfig({ nativeVideo: '' });
        return { mutedWhilePrepared, answer, muted: v.muted, calledOff: s.internals.nativeStrip().prep.calledOff };
    });
    check('make-before-break: a cancel for a let-go video puts its sound back even while the config still names it',
        letGo.mutedWhilePrepared && letGo.answer === 'ok' && !letGo.muted && letGo.calledOff === '', letGo);

    // A preparing called off offline whose copy never got its media (the hand-over tester: the
    // later hand-over answered 'later' and the sound came 26 s after the network): loaded at the
    // point. A copy with its media is left as it was ('later', resumed there).
    const calledOff = await page.evaluate(async () => {
        const s = window.__streamShield;
        const v = document.querySelector('video');
        window.__loads = [];
        // A copy with its media: 'later', nothing loaded.
        s.setConfig({ nativeVideo: 'abc123def45' });
        s.nativePrepare('abc123def45', 1);
        // Its fresh response (the clip's own length), as the page's load brings it.
        JSON.parse(JSON.stringify({ responseContext: {}, playabilityStatus: { status: 'OK' }, streamingData: { adaptiveFormats: [{ itag: 248 }] },
            videoDetails: { videoId: 'abc123def45', title: 'Prepared', author: 'A', lengthSeconds: String(Math.round(v.duration)) } }));
        await new Promise((res) => setTimeout(res, 300));
        s.nativePrepareCancel('abc123def45', true);
        const loadsBefore = window.__loads.length;
        const withMedia = s.nativeFallback('abc123def45', 1, true);
        const loadsWithMedia = window.__loads.length - loadsBefore;
        // A video whose copy never got anything (no answer came: no details, no media of it).
        history.pushState({}, '', '/watch?v=noMedia0001');
        s.setConfig({ nativeVideo: 'noMedia0001' });
        const prep = s.nativePrepare('noMedia0001', 30);
        const cancel = s.nativePrepareCancel('noMedia0001', true);
        const mark = s.internals.nativeStrip().prep.calledOff;
        window.__loads = [];
        const answer = s.nativeFallback('noMedia0001', 41, true);
        const out = { withMedia, loadsWithMedia, prep, cancel, mark, answer, loads: window.__loads.slice(),
            info: s.internals.nativeStrip().prep, hold: s.internals.nativeStrip().hold };
        history.pushState({}, '', '/watch?v=abc123def45');
        return out;
    });
    check('make-before-break: a copy called off offline without its media is loaded at the point when handed over; one with media is not',
        calledOff.withMedia === 'later' && calledOff.loadsWithMedia === 0 && calledOff.prep === 'ok' && calledOff.cancel === 'ok' &&
        calledOff.mark === 'noMedia0001' && calledOff.answer === 'ok' && calledOff.loads.length === 1 &&
        calledOff.loads[0].videoId === 'noMedia0001' && calledOff.loads[0].startSeconds === 41 &&
        calledOff.info.calledOff === '' && calledOff.info.calledOffLoads === 1 && calledOff.hold.id === '', calledOff);

    // The user's pause before the page was ready: its player loads it at the pause point, held
    // paused (a seek of the <video> behind it left it seeking: Play took 8.5 s and started ~2 s past
    // the pause, the hand-over tester, 28 Dec 2026).
    const pausedEarly = await page.evaluate(async () => {
        const s = window.__streamShield;
        const v = document.querySelector('video');
        // (Past the 1.5 s in which a play after a touch on the page counts as the user's; paused
        // first, as the app's player was: the mock's loadVideoById plays the same element.)
        await new Promise((res) => setTimeout(res, 1600));
        v.pause();
        history.pushState({}, '', '/watch?v=noMedia0002');
        s.setConfig({ nativeVideo: 'noMedia0002' });
        window.__loads = [];
        s.nativePrepare('noMedia0002', 3.2);
        const answer = s.nativeSwitch('noMedia0002', 1, false);
        await v.play().catch(() => {});
        await new Promise((res) => setTimeout(res, 300));
        const out = { answer, loads: window.__loads.slice(), paused: v.paused, hold: s.internals.nativeStrip().hold,
            seek: s.internals.nativeStrip().seek, switchLoads: s.internals.nativeStrip().prep.switchLoads };
        history.pushState({}, '', '/watch?v=abc123def45');
        return out;
    });
    check('make-before-break: a paused switch to a page not ready loads it at the pause point, held paused',
        pausedEarly.answer === 'ok' && pausedEarly.loads.length === 2 && pausedEarly.loads[1].videoId === 'noMedia0002' &&
        pausedEarly.loads[1].startSeconds === 1 && pausedEarly.paused && pausedEarly.hold.id === 'noMedia0002' &&
        pausedEarly.switchLoads === 1 && pausedEarly.seek && pausedEarly.seek.pos === 1, pausedEarly);

    // A playing switch to a broken copy (YouTube's error over the player; review of 8656fd0, H1):
    // loaded at the point online, not sought on an empty player; offline nothing is loaded.
    const brokenCopy = await page.evaluate(async () => {
        const s = window.__streamShield;
        const v = document.querySelector('video');
        v.pause();
        const err = document.createElement('div');
        err.className = 'player-error-overlay';
        err.style.cssText = 'display:block;width:10px;height:10px';
        document.body.appendChild(err);
        const run = (id, online) => {
            history.pushState({}, '', '/watch?v=' + id);
            s.setConfig({ nativeVideo: id });
            s.nativePrepare(id, 5);
            window.__loads = [];
            const answer = s.nativeSwitch(id, 7, true, online);
            return { answer, loads: window.__loads.slice() };
        };
        const before = s.internals.nativeStrip().prep.brokenLoads;
        const off = run('noMedia0004', false);
        const on = run('noMedia0003', true);
        const brokenLoads = s.internals.nativeStrip().prep.brokenLoads - before;
        err.remove();
        v.pause();
        history.pushState({}, '', '/watch?v=abc123def45');
        s.setConfig({ nativeVideo: '' });
        return { off, on, brokenLoads };
    });
    check('make-before-break: a playing switch to a copy showing YouTube\'s error loads it at the point online, not offline',
        brokenCopy.on.answer === 'ok' && brokenCopy.on.loads.length === 1 && brokenCopy.on.loads[0].videoId === 'noMedia0003' &&
        brokenCopy.on.loads[0].startSeconds === 7 && brokenCopy.off.answer === 'ok' && brokenCopy.off.loads.length === 0 &&
        brokenCopy.brokenLoads === 1, brokenCopy);

    // A copy that is ready is never "broken", even with YouTube's error still drawn over it (review
    // of e2449e4, finding 5); a copy with no media of it 12 s after the preparing began is (H1's
    // second half), one without media just after it began is not.
    const brokenMore = await page.evaluate(async () => {
        const s = window.__streamShield;
        const v = document.querySelector('video');
        v.pause();
        await new Promise((res) => setTimeout(res, 300));
        const err = document.createElement('div');
        err.className = 'player-error-overlay';
        err.style.cssText = 'display:block;width:10px;height:10px';
        document.body.appendChild(err);
        const start = s.internals.nativeStrip().prep;
        s.setConfig({ nativeVideo: 'abc123def45' });
        s.nativePrepare('abc123def45', v.currentTime);
        await new Promise((res) => setTimeout(res, 300));
        window.__loads = [];
        const ready = { readyState: v.readyState, seeking: v.seeking };
        ready.answer = s.nativeSwitch('abc123def45', v.currentTime, true, true);
        ready.loads = window.__loads.length;
        err.remove();
        v.pause();
        const run = (id, laterMs) => {
            history.pushState({}, '', '/watch?v=' + id);
            s.setConfig({ nativeVideo: id });
            s.nativePrepare(id, 5);
            window.__loads = [];
            const realNow = Date.now;
            if (laterMs) Date.now = () => realNow.call(Date) + laterMs;
            let answer;
            try { answer = s.nativeSwitch(id, 9, true, true); } finally { Date.now = realNow; }
            v.pause();
            return { answer, loads: window.__loads.slice() };
        };
        const fresh = run('noMedia0005', 0);
        const stale = run('noMedia0006', 13000);
        const end = s.internals.nativeStrip().prep;
        history.pushState({}, '', '/watch?v=abc123def45');
        s.setConfig({ nativeVideo: '' });
        return { ready, fresh, stale, brokenLoads: end.brokenLoads - start.brokenLoads, switchLoads: end.switchLoads - start.switchLoads };
    });
    check('make-before-break: a ready copy under YouTube\'s error is not loaded again; a copy without media 12 s on is, at the point',
        brokenMore.ready.readyState >= 3 && !brokenMore.ready.seeking && brokenMore.ready.answer === 'ok' && brokenMore.ready.loads === 0 &&
        brokenMore.fresh.answer === 'ok' && brokenMore.fresh.loads.length === 0 &&
        brokenMore.stale.answer === 'ok' && brokenMore.stale.loads.length === 1 && brokenMore.stale.loads[0].videoId === 'noMedia0006' &&
        brokenMore.stale.loads[0].startSeconds === 9 && brokenMore.brokenLoads === 1 && brokenMore.switchLoads === 1, brokenMore);

    // Offline, a paused switch to a copy that has its media but is not ready this moment (a seek
    // under way; review of 8656fd0, H2) is sought, not loaded: a load would throw the buffer away.
    const offlineSeeking = await page.evaluate(async () => {
        const s = window.__streamShield;
        const v = document.querySelector('video');
        v.pause();
        const run = (online) => {
            s.setConfig({ nativeVideo: 'abc123def45' });
            s.nativePrepare('abc123def45', 1);
            window.__loads = [];
            v.currentTime = 2;
            const seeking = v.seeking;
            const answer = s.nativeSwitch('abc123def45', 2, false, online);
            return { seeking, answer, loads: window.__loads.length };
        };
        const off = run(false);
        await new Promise((res) => setTimeout(res, 300));
        const on = run(true);
        await new Promise((res) => setTimeout(res, 300));
        v.pause();
        s.setConfig({ nativeVideo: '' });
        return { off, on };
    });
    check('make-before-break: offline, a paused switch to a copy with its media is not loaded again (online it is)',
        offlineSeeking.off.seeking && offlineSeeking.off.answer === 'ok' && offlineSeeking.off.loads === 0 &&
        offlineSeeking.on.answer === 'ok' && offlineSeeking.on.loads === 1, offlineSeeking);
    await context.close();
}
{
    // Captions for a video handed over from the app's player: selected in the page's player for
    // that video (loadModule + setOption, as found live), YouTube's saved choice put back.
    const { context, page } = await openWatchPage();
    const r = await page.evaluate(async () => {
        const s = window.__streamShield;
        const p = document.getElementById('movie_player');
        const calls = [];
        let shown = {};
        p.getPlayerResponse = () => ({ videoDetails: { videoId: 'abc123def45' }, captions: { playerCaptionsTracklistRenderer: {
            captionTracks: [{ languageCode: 'de' }, { languageCode: 'en', kind: 'asr' }, { languageCode: 'en' }] } } });
        p.loadModule = (m) => calls.push('load ' + m);
        p.getOption = (m, k) => shown;
        p.setOption = (m, k, v) => {
            calls.push(m + ' ' + k + ' ' + JSON.stringify(v));
            // YouTube saves the choice when a track is selected.
            localStorage.setItem('yt-player-caption-persistence', JSON.stringify({ data: 'true', expiration: Date.now() + 1e10, creation: Date.now() }));
            shown = { languageCode: v.languageCode, kind: v.kind };
        };
        const before = localStorage.getItem('yt-player-caption-persistence');
        const answer = s.showCaptionsFor('abc123def45');
        await new Promise((res) => setTimeout(res, 800));
        const info = s.internals.nativeStrip().captions;
        const after = localStorage.getItem('yt-player-caption-persistence');
        const other = s.showCaptionsFor('otherVid001');
        await new Promise((res) => setTimeout(res, 100));
        return { answer, calls, before, after, info, other: s.internals.nativeStrip().captions };
    });
    check("captions handed over: the page's player selects the original language's hand-made track",
        r.answer === 'waiting' && r.calls.includes('load captions') && r.calls.includes('captions track {"languageCode":"en","kind":""}') && r.info.how === 'on', r);
    check("captions handed over: YouTube's saved choice for later videos is put back", r.after === r.before && JSON.parse(r.after).data === 'false', r);
    check('captions handed over: another video shown gives up', r.other.how === 'gave up', r.other);
    // The next video this page shows does not keep the track selected for the handed-over one
    // (the player may keep it in memory across in-page opens), YouTube's saved keys untouched.
    const next = await page.evaluate(async () => {
        const s = window.__streamShield;
        const p = document.getElementById('movie_player');
        const calls = [];
        let shown = { languageCode: 'en', kind: '' };
        p.getOption = () => shown;
        p.setOption = (m, k, v) => { calls.push(m + ' ' + k + ' ' + JSON.stringify(v)); shown = v; };
        const before = localStorage.getItem('yt-player-caption-persistence');
        const mark = s.internals.nativeStrip().captions.offNext;
        // The same video again: left alone.
        document.querySelector('video').dispatchEvent(new Event('playing'));
        const same = calls.length;
        history.pushState({}, '', '/watch?v=otherVid001');
        document.querySelector('video').dispatchEvent(new Event('loadedmetadata'));
        document.querySelector('video').dispatchEvent(new Event('playing'));
        await new Promise((res) => setTimeout(res, 50));
        return { mark, same, calls, after: s.internals.nativeStrip().captions, kept: localStorage.getItem('yt-player-caption-persistence') === before };
    });
    check('captions handed over: the next video in the page has them turned off once, the saved choice kept',
        next.mark === 'abc123def45' && next.same === 0 && next.calls.length === 1 && next.calls[0] === 'captions track {}' &&
        next.after.offNext === '' && next.after.offDone === 1 && next.kept, next);
    // Review of 5308de4..cb33eb7, finding 4: the handed-over video's own 'playing' just after the
    // address moved does not use the mark up, and a track the player applies only after the next
    // video's loadedmetadata is still turned off (looked at again).
    const late = await page.evaluate(async () => {
        const s = window.__streamShield;
        const p = document.getElementById('movie_player');
        const v = document.querySelector('video');
        history.pushState({}, '', '/watch?v=abc123def45');
        let shown = {};
        const calls = [];
        p.getOption = () => shown;
        p.setOption = (m, k, val) => { calls.push(m + ' ' + k + ' ' + JSON.stringify(val)); shown = val; };
        s.showCaptionsFor('abc123def45');
        await new Promise((res) => setTimeout(res, 800));
        const mark = s.internals.nativeStrip().captions.offNext;
        calls.length = 0;
        shown = { languageCode: 'en', kind: '' };
        history.pushState({}, '', '/watch?v=thirdVid001');
        // The old media's 'playing' in the in-page open's first moment: not the next video's.
        v.dispatchEvent(new Event('playing'));
        const afterOldPlaying = { calls: calls.length, mark: s.internals.nativeStrip().captions.offNext };
        // The next video's media, its track applied a moment later.
        shown = {};
        v.dispatchEvent(new Event('loadedmetadata'));
        const atLoad = calls.length;
        await new Promise((res) => setTimeout(res, 300));
        shown = { languageCode: 'en', kind: '' };
        await new Promise((res) => setTimeout(res, 1200));
        return { mark, afterOldPlaying, atLoad, calls, after: s.internals.nativeStrip().captions };
    });
    check('captions handed over: the old video\'s playing does not use the mark up; a track applied late is still turned off',
        late.mark === 'abc123def45' && late.afterOldPlaying.calls === 0 && late.afterOldPlaying.mark === 'abc123def45' && late.atLoad === 0 &&
        late.calls.length === 1 && late.calls[0] === 'captions track {}' && late.after.offNext === '' && late.after.offDone === 2, late);
    await context.close();
}
{
    // YouTube Music's reports carry no captions choice (they must not clear m.youtube's).
    const { context, page } = await openWatchPage({}, 'https://music.youtube.com/watch?v=abc123def45');
    await page.waitForFunction(() => window.__bridgeLog.some((e) => e[0] === 'state'));
    const state = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'state').pop()[1]);
    check('captions: YouTube Music reports leave cc out', !('cc' in state), Object.keys(state).length);
    await context.close();
}
{
    // Captions chosen in YouTube's player are reported (the app keeps such videos on the page).
    let { context, page } = await openWatchPage({}, undefined,
        "localStorage.setItem('ss-captions-reset', '1'); localStorage.setItem('yt-player-caption-persistence', JSON.stringify({ data: 'true', expiration: Date.now() + 1e10, creation: Date.now() }));");
    await page.waitForFunction(() => window.__bridgeLog.some((e) => e[0] === 'state'));
    let cc = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'state').pop()[1].cc);
    check('captions chosen: the state says cc', cc === true, cc);
    await context.close();
    ({ context, page } = await openWatchPage());
    await page.waitForFunction(() => window.__bridgeLog.some((e) => e[0] === 'state'));
    cc = await page.evaluate(() => window.__bridgeLog.filter((e) => e[0] === 'state').pop()[1].cc);
    check('captions not chosen: cc is false', cc === false, cc);
    await context.close();
}

// ---------------------------------------------------------------------------------------------
console.log('Idempotence');
{
    const { context, page } = await openWatchPage();
    const v = await page.evaluate((src) => { (0, eval)(src); return window.__streamShield.version; }, shieldJs);
    check('re-injection is a no-op', v === 2);
    await context.close();
}

await browser.close();
console.log(`\n${passes} passed, ${failures} failed`);
process.exit(failures ? 1 : 0);

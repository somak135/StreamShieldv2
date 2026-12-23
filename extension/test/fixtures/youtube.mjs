// Small pages that imitate desktop www.youtube.com closely enough for the content scripts:
// the masthead (signed in or out), #movie_player with YouTube's player API, the watch page's
// Subscribe / Like / Dislike buttons, comments, a channel page, and YouTube's SPA navigation
// events (yt-navigate-start / yt-navigate-finish with history.pushState).

export const CHANNEL_A = 'UCaaaaaaaaaaaaaaaaaaaaaa';
export const CHANNEL_B = 'UCbbbbbbbbbbbbbbbbbbbbbb';
export const CHANNEL_C = 'UCcccccccccccccccccccccc';
export const CHANNEL_D = 'UCdddddddddddddddddddddd';

export const VIDEOS = {
    vidAAAAAAA01: { title: 'First video', author: 'Channel A', channelId: CHANNEL_A, lengthSeconds: '30', category: 'Education' },
    vidBBBBBBB02: { title: 'Second video', author: 'Channel B', channelId: CHANNEL_B, lengthSeconds: '30', category: 'Music' },
    vidCCCCCCC03: { title: 'Third video', author: 'Channel A', channelId: CHANNEL_A, lengthSeconds: '30', category: 'Education' }
};

function masthead(signedIn) {
    return signedIn
        ? '<ytd-masthead id="masthead"><div id="end"><ytd-topbar-menu-button-renderer><button id="avatar-btn" aria-label="Account menu">A</button></ytd-topbar-menu-button-renderer></div></ytd-masthead>'
        : '<ytd-masthead id="masthead"><div id="end"><ytd-button-renderer><yt-button-shape>' +
          '<a class="yt-spec-button-shape-next" href="https://accounts.google.com/ServiceLogin?service=youtube" aria-label="Sign in">Sign in</a>' +
          '</yt-button-shape></ytd-button-renderer></div></ytd-masthead>';
}

const COMMON_SCRIPT = `
window.__prompts = [];
window.__seeks = [];
// YouTube's own handlers: signed out, its Subscribe and Like buttons ask to sign in.
document.addEventListener('click', function (e) {
    var b = e.target.closest('button');
    if (b && b.closest('ytd-subscribe-button-renderer, like-button-view-model, dislike-button-view-model')) {
        window.__prompts.push(b.getAttribute('aria-label') || b.textContent.trim());
    }
});
`;

export function watchPage({ signedIn = false } = {}) {
    return `<!doctype html><html><head><meta charset="utf-8"><title>Loading - YouTube</title>
<style>
  body { margin: 0; font-family: Roboto, Arial, sans-serif; }
  #movie_player { position: relative; width: 640px; height: 360px; background: #000; }
  video { width: 100%; height: 100%; }
  button { padding: 6px 12px; margin: 4px; }
</style></head><body>
<ytd-app>
${masthead(signedIn)}
<div id="player-container"><div id="movie_player" class="html5-video-player">
  <video class="html5-main-video" muted playsinline></video>
  <button class="ytp-next-button" aria-label="Next">Next</button>
</div></div>
<ytd-watch-metadata>
  <h1><yt-formatted-string id="title"></yt-formatted-string></h1>
  <div id="owner">
    <ytd-video-owner-renderer><div id="channel-name"><a id="owner-link" href="/@channela">Channel A</a></div></ytd-video-owner-renderer>
    <div id="subscribe-button"><ytd-subscribe-button-renderer><yt-button-shape>
      <button id="sub" aria-label="Subscribe to Channel A."><div class="yt-spec-button-shape-next__button-text-content"><span class="yt-core-attributed-string" role="text">Subscribe</span></div></button>
    </yt-button-shape></ytd-subscribe-button-renderer></div>
  </div>
  <div id="top-level-buttons-computed"><segmented-like-dislike-button-view-model>
    <like-button-view-model><toggle-button-view-model><button-view-model>
      <button id="like" aria-label="like this video along with 1,234 other people" aria-pressed="false"><svg width="16" height="16"><path d="M0 0h16v16H0z"></path></svg><span>1.2K</span></button>
    </button-view-model></toggle-button-view-model></like-button-view-model>
    <dislike-button-view-model><toggle-button-view-model><button-view-model>
      <button id="dislike" aria-label="Dislike this video" aria-pressed="false"><svg width="16" height="16"><path d="M0 0h16v16H0z"></path></svg></button>
    </button-view-model></toggle-button-view-model></dislike-button-view-model>
  </segmented-like-dislike-button-view-model></div>
</ytd-watch-metadata>
<div id="related"><a id="related-link" href="/watch?v=vidCCCCCCC03">Third video</a></div>
<ytd-comments><ytd-comment-thread-renderer><ytd-comment-view-model>
  <like-button-view-model><button id="comment-like" aria-label="Like this comment along with 3 other people">3</button></like-button-view-model>
</ytd-comment-view-model></ytd-comment-thread-renderer></ytd-comments>
</ytd-app>
<script>
${COMMON_SCRIPT}
var VIDEOS = ${JSON.stringify(VIDEOS)};
window.ytcfg = { data_: { LOGGED_IN: ${signedIn} }, get: function (k) { return this.data_[k]; } };
var player = document.getElementById('movie_player');
var video = player.querySelector('video');
var cur = new URL(location.href).searchParams.get('v');
function responseFor(id) {
    var v = VIDEOS[id];
    return { videoDetails: { videoId: id, title: v.title, author: v.author, channelId: v.channelId, lengthSeconds: v.lengthSeconds, isLive: false },
             microformat: { playerMicroformatRenderer: { category: v.category, externalChannelId: v.channelId } } };
}
function show(id) {
    document.title = VIDEOS[id].title + ' - YouTube';
    document.getElementById('title').textContent = VIDEOS[id].title;
    document.getElementById('owner-link').textContent = VIDEOS[id].author;
}
window.ytInitialPlayerResponse = responseFor(cur);
player.getPlayerResponse = function () { return responseFor(cur); };
player.getVideoData = function () { return { video_id: cur, title: VIDEOS[cur].title, author: VIDEOS[cur].author, isLive: false }; };
player.seekTo = function (t) { window.__seeks.push(t); video.currentTime = t; };
show(cur);
video.src = '/clip.webm?v=' + cur;
if (!window.__noAutoplay) video.play().catch(function () {});
// YouTube's in-page navigation to another video. \`bare\`: its finish event carries no player
// response (only the address and the player then say which video it is).
window.__navigate = function (url, bare) {
    document.dispatchEvent(new CustomEvent('yt-navigate-start', { bubbles: true }));
    history.pushState({}, '', url);
    cur = new URL(location.href).searchParams.get('v');
    show(cur);
    video.src = '/clip.webm?v=' + cur;
    video.play().catch(function () {});
    document.dispatchEvent(new CustomEvent('yt-navigate-finish', { bubbles: true,
        detail: bare ? {} : { response: { playerResponse: responseFor(cur) } } }));
};
document.getElementById('related-link').addEventListener('click', function (e) {
    e.preventDefault();
    window.__navigate(this.getAttribute('href'));
});
document.querySelector('.ytp-next-button').addEventListener('click', function () {
    window.__navigate('/watch?v=vidBBBBBBB02&list=PLtest&index=2');
});
</script></body></html>`;
}

export function channelPage({ signedIn = false } = {}) {
    return `<!doctype html><html><head><meta charset="utf-8"><title>Channel C - YouTube</title></head><body>
<ytd-app>
${masthead(signedIn)}
<ytd-browse page-subtype="channels"><yt-page-header-renderer>
  <h1 id="channel-title">Channel C</h1>
  <yt-subscribe-button-view-model><yt-button-shape><button id="sub" aria-label="Subscribe to Channel C."><div><span>Subscribe</span></div></button></yt-button-shape></yt-subscribe-button-view-model>
</yt-page-header-renderer></ytd-browse>
<ytd-channel-renderer><a href="/channel/${CHANNEL_D}">Channel D</a>
  <ytd-subscribe-button-renderer><button id="row-sub">Subscribe</button></ytd-subscribe-button-renderer>
</ytd-channel-renderer>
</ytd-app>
<script>
${COMMON_SCRIPT}
document.addEventListener('click', function (e) {
    var b = e.target.closest('yt-subscribe-button-view-model button');
    if (b) window.__prompts.push(b.getAttribute('aria-label'));
});
window.ytcfg = { data_: { LOGGED_IN: ${signedIn} }, get: function (k) { return this.data_[k]; } };
window.ytInitialData = { metadata: { channelMetadataRenderer: { externalId: '${CHANNEL_C}', title: 'Channel C',
    vanityChannelUrl: 'http://www.youtube.com/@channelc', channelUrl: 'https://www.youtube.com/channel/${CHANNEL_C}' } } };
// YouTube's in-page navigation to another channel: the old initial data stays behind.
window.__navigateChannel = function (path, id, title) {
    document.dispatchEvent(new CustomEvent('yt-navigate-start', { bubbles: true }));
    history.pushState({}, '', path);
    document.title = title + ' - YouTube';
    document.getElementById('channel-title').textContent = title;
    document.dispatchEvent(new CustomEvent('yt-navigate-finish', { bubbles: true, detail: { response: { response:
        { metadata: { channelMetadataRenderer: { externalId: id, title: title, vanityChannelUrl: 'http://www.youtube.com' + path } } } } } }));
};
</script></body></html>`;
}

/**
 * Runs before the content scripts: a fake extension background (records every message and
 * answers like the real one) and shorter timers.
 */
export const FAKE_BACKGROUND = `
window.__ssSyncTest = { progressMs: 400, markMs: 100, noteMs: 1500 };
window.__sent = [];
window.__bg = { resumeAt: {}, subs: {}, likes: {} };
window.browser = { runtime: {
    id: 'test-extension',
    sendMessage: function (msg) {
        window.__sent.push(JSON.parse(JSON.stringify(msg)));
        var bg = window.__bg;
        switch (msg.type) {
            case 'resumeFor': return Promise.resolve({ at: bg.resumeAt[msg.videoId] || 0 });
            case 'subState': return Promise.resolve({ subscribed: !!bg.subs[msg.channelId] });
            case 'toggleSub': bg.subs[msg.channel.id] = !bg.subs[msg.channel.id]; return Promise.resolve({ subscribed: bg.subs[msg.channel.id] });
            case 'likeState': return Promise.resolve({ like: bg.likes[msg.videoId] || '' });
            case 'pressLike': {
                var id = msg.video.videoId, before = bg.likes[id] || '';
                bg.likes[id] = before === msg.kind ? '' : msg.kind;
                return Promise.resolve({ like: bg.likes[id] });
            }
            default: return Promise.resolve({ ok: true });
        }
    },
    onMessage: { addListener: function (fn) { window.__onMessage = fn; } }
} };
`;

# Architecture

This document describes how FTATube is structured, so you can find where a change belongs.
It covers what is stable; details that change often are left to the code.

## Bird's-eye view

FTATube is a single-activity Android app. The YouTube mobile website runs in **two
WebViews** that live as long as the activity: the *player page* (`BrowserController`: videos and
YouTube Music) and the *browse page* (`BrowsePageController`: search results, channels,
playlists; nothing plays there, a tapped video is handed to the player page). Downloads play in a
third, native player (Media3 ExoPlayer, `offline/OfflinePlayerController`). Around them the app
draws native Compose screens in the YouTube app's layout: Home, Music, Subscriptions, You,
Settings, the mini-player (a live floating video card for YouTube videos), the player controls
and the optional "Ask about this video" sheet. Features are added in three layers:

1. **Page layer:** a JavaScript file, `app/src/main/assets/shield.js`, injected into every YouTube
   page *before YouTube's own scripts run*. It removes ads from YouTube's data, keeps playback
   going in the background and in PiP, controls speed and SponsorBlock skipping, reports playback
   state and the lists the page already has (related videos, YouTube Music queues), routes taps
   between the two pages, opens videos inside the loaded page, reports pull-down gestures,
   handles Subscribe and Like buttons and, when Ask is on, adds the ✦ button and reads the
   video's captions.
2. **Network layer:** `WebViewClient.shouldInterceptRequest` refuses ad and tracker requests.
3. **Android layer:** Compose UI, a ViewModel holding app state, a local library (Room), a
   foreground service with a MediaSession for background play, WorkManager jobs for downloads and
   backups, picture-in-picture and fullscreen.

There is no Google account. Subscriptions, history, likes, playlists and feedback are stored in
the app; new uploads come from each channel's public RSS feed. "For you" reads YouTube's related
lists with the same light InnerTube request m.youtube.com makes (`recommend/RelatedLists`) and
YouTube Music's radios (`YouTubeMusicHome.radio`), and the player page hands over the lists of
what it plays; NewPipe Extractor (JitPack) is the fallback there and does searches, downloads and
smart downloads. The only other services are SponsorBlock (it gets only a 4-character SHA-256
prefix of the video ID, shared by many videos), LRCLIB (`lyrics/`, title, artist and length of a
song when its lyrics are opened) and, if the user turns on "Show dislike count", Return YouTube
Dislike (the video ID); and, if the user turns on "Ask about this video", Google's Gemini API with the user's own key and
Google's public Gemini price page (`ai/`), and, if the user turns on library sync, the post box
(`sync/`) that passes the library, encrypted on the phone, between the person's devices.

```
 ┌───────────────────────────────── MainActivity ──────────────────────────────────┐
 │  Compose: StreamShieldApp ── TabsScaffold (Home, Music, Subscriptions, You,      │
 │           browse page) · BrowserScreen (player page, also the floating card) ·   │
 │           OfflinePlayerScreen · SettingsScreen · AskSheet · sheets and dialogs   │
 │        │ reads StateFlows / calls actions                                        │
 │        ▼                                                                         │
 │  StreamShieldViewModel ──► DataStore prefs · Room (library, downloads, plays)    │
 │        ▲     │        ──► ForYouRepository · MusicForYouRepository (RecLearner)  │
 │        │     │        ──► SubscriptionRefresher (RSS) · UpNextCache              │
 │        │     │        ──► DownloadWorker / SmartDownloadWorker (WorkManager)     │
 │        │     │        ──► AskController ─► GeminiClient (optional, own key)      │
 │        │     └──► BackgroundPlaybackService (MediaSession, notification)         │
 │        │ onVideoState / onWebPull / onPageSubscribeTap / …                       │
 │  BrowserController ─► PlayerDragLayout ─► KeepAliveWebView (player page) ─┐      │
 │  BrowsePageController ─► WebView (browse page) ───────────────────────────┤      │
 │        ▲  evaluateJavascript(window.__streamShield.*)  shield.js per page │      │
 │        └──────────── StreamShieldBridge (@JavascriptInterface) ◄──────────┘      │
 │  OfflinePlayerController ─► ExoPlayer (downloads)    PlaybackCommands (media     │
 │                                                      buttons) ─► active player   │
 └──────────────────────────────────────────────────────────────────────────────────┘
```

## Code map

All Kotlin lives under `app/src/main/java/com/example/` (the namespace is `com.example`; the
original StreamShield's application id is `com.aistudio.streamshield.vqxkpl`, this fork builds as
`com.aistudio.streamshield.vytkzp`, see [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md#application-id)).

### `MainActivity.kt`
The only activity. It creates the two page controllers and the offline player, hosts the Compose
tree (`StreamShieldApp`) and owns window-level behaviour:
- picture-in-picture: params with the video's aspect ratio, previous / play-pause / next
  `RemoteAction`s, `setAutoEnterEnabled` on Android 12+ (videos only, not songs) and
  `onUserLeaveHint` before that;
- keep-screen-on while a video (not a song) plays;
- notification permission on Android 13+;
- theme: on Android 12+ `UiModeManager.setApplicationNightMode` follows the Theme setting, so the
  window and the pages' `prefers-color-scheme` match; `YouTubePageTheme` sets m.youtube.com's own
  light/dark cookie bit;
- closing the PiP window pauses: Android 17 stops the activity before PiP ends, so PiP ending
  while the lifecycle is `CREATED` means the window was closed;
- links: `youtube.com` / `youtu.be` / `music.youtube.com` links opened with the app or shared to
  it;
- `StreamShieldApp`: the player page is always composed (so playback continues); the tabs are
  drawn over it, and an open video is drawn over the tabs (`zIndex`) with the slide animation;
  a minimized YouTube video stays over the tabs, shrunk into the live floating card
  (`FloatingPlayer`, scaled and clipped to the video), other playback minimizes to the
  mini-player bar;
  the tab area is an `AnimatedContent` keyed by `TabScreen`; pull-to-refresh wrappers; the
  predictive-back handler for the player (off while the Ask sheet shows; Back closes the sheet
  first); each tab's screen in a `SaveableStateProvider`, so its list keeps its place behind an
  open video; the Ask sheet (`AskSheet`) below the playing video; the unsubscribe, backup-import
  and "Still watching?" dialogs;
- Back at the root page: moves the task to the background if something is playing with
  background play on, otherwise finishes.

`configChanges` in the manifest covers rotation, resizing, PiP and dark-mode changes. The activity
is not recreated in those cases, so the WebViews keep playing.

### `browser/BrowserController.kt` and `browser/BrowsePageController.kt`
`BrowserController` owns the player page's `KeepAliveWebView` and everything WebView-specific:
- **Settings:** the user agent is the WebView default with the WebView markers removed, so YouTube
  serves its normal Chrome layout.
- **Script injection:** `shield.js` is registered through
  `WebViewCompat.addDocumentStartJavaScript` for `https://*.youtube.com`. On WebViews without that
  feature it falls back to `evaluateJavascript` in page callbacks.
- **Network filter:** `shouldInterceptRequest` calls `RequestFilter`; main-frame navigations are
  never blocked.
- **Fullscreen:** `onShowCustomView` puts the view in a `FullscreenDragLayout` (a downward swipe
  on the video leaves full screen) on the decor view, hides the system bars, locks landscape for
  landscape videos (not for portrait videos or upright full screen) and registers a Back
  callback. Upright full screen (a swipe down below the video, see Key flows) is started by the
  controller: it arms the page (`armUprightFullscreen`) and sends it a tap. For upright full
  screen, a still of the video (PixelCopy) covers the first full-screen frames (`StillCover`) and
  the move back (drawn by `UprightTransition`).
- **Bridge and commands:** the `StreamShieldBridge` JavaScript interface receives page events. The
  controller forwards `PlaybackCommands` (notification, lock screen, PiP buttons) to the page as
  `window.__streamShield.play()/pause()/togglePlay()/next()/previous()` while the web player is the
  active player.
- **Config push:** observes preferences, PiP state, app visibility, the pull-down mode, whether
  the tabs cover the player page (`pageShown`), whether downloaded songs stand in for it (`hold`)
  and the Ask switch (`ask`), and calls `window.__streamShield.setConfig(...)` when they change.
  The page echoes its PiP flag in each state report; if it differs from the app's, the config is
  sent again.
- **Start:** the player page loads nothing until the first video or YouTube Music, apart from the
  fast-start warm-up (a page without a video, only while it is still empty). (On YouTube's home
  page, which nobody sees there, YouTube played a feed item as a background preview.)
- **Visits:** every page the app opens with `load()` starts a *visit*; Back walks the WebView
  history only inside it. `refreshPage()` reloads (pull-to-refresh) and restarts a YouTube Music
  song that was playing.
- **Opening inside the page:** `open()` asks a loaded m.youtube.com page to open a video itself,
  and a loaded YouTube Music page a song (`window.__streamShield.openInPage`), instead of
  reloading the site. `'same'` (already showing) only plays; `'no'`, or an address that has not
  changed after 1.5 s, falls back to `load()`. Songs the app opens are started if YouTube Music
  leaves them unstarted (`startWhenReady`).
- **Ask:** `askTranscript(videoId)` asks the page for a video's captions, and `seekTo(seconds)`
  follows a time tapped in an answer.
- **Failed loads** (both controllers): a YouTube page whose main-frame load failed on a network
  error is loaded again (`PageLoadRetry`): at once when Android reports a working connection
  again (`NetworkMonitor`), else after 1, 2, 4 ... 30 s, for 2 minutes. `onJsBeforeUnload`
  confirms at once, so a "Leave this page?" dialog never holds the page.

`BrowsePageController` is the same for the browse page (role `browse`): nothing plays, video
taps and video URLs go to the player page (`openVideoUrl`), the WebView is paused while the app is
hidden.

**Rule:** the controllers read settings from the ViewModel *when they need them*. They never
capture them in a closure; an earlier version did, and toggles silently stopped working.

`KeepAliveWebView` fakes window visibility and focus and ignores `onPause()` while `keepAlive` is
true, so Chromium keeps decoding media. `keepAlive` is true in PiP, and with background play on
only while the web player has a video or song loaded (and is the active player); an idle page is
left to Chromium's normal background throttling.

### Other files in `browser/`
- `PlayerDragLayout.kt`: the player WebView's parent (`BrowserController.playerHost`). It takes a
  downward drag that starts on the video (the top 16:9, minus the seek-bar strip) once it passes
  the touch slop and reports it as `onWebPull` / `onWebPullEnd`. Once the page has approved the
  touch, a downward drag below the video starts upright full screen.
- `UprightTransition.kt`: the move into and out of upright full screen (the page slides down on a
  black curtain and the video settles in the middle; clocked by frames drawn), and `StillCover`,
  the still of the video shown over the first full-screen frames.
- `FullscreenDragLayout.kt`: holds the full-screen view and leaves full screen on a downward
  swipe on the video (not in the top and bottom bands, where the controls are).
- `InPageAnswer.kt`: what `BrowserController.open` does with the page's answer to an in-page open
  ('ok', 'same', 'watching', else load), including when an asked time moves a video that shows.
- `MusicMinimize.kt`: where YouTube Music's own down arrow on a song goes (back, or the music home).
- `PageLoadRetry.kt`: loads a YouTube page again after its loading failed on a network error
  (see the controllers).
- `YouTubePageTheme.kt`: sets the light/dark bit in YouTube's `PREF` cookie (`f6`, 0x40000000),
  from which m.youtube.com's server draws its pages, when the app's theme is known or changes.

### `assets/shield.js`
The page script. It is idempotent: it returns early if `window.__streamShield` exists. Its main
parts (the file numbers its own sections in another order):
1. **JSON ad pruning:** wraps `JSON.parse`, `Response.prototype.json` and the
   `XMLHttpRequest.prototype.response` getter (for `responseType = 'json'`), and puts setters on
   `window.ytInitialPlayerResponse` / `ytInitialData`. It deletes `adPlacements`, `adSlots`,
   `playerAds` and similar keys from player responses, removes ad renderers from
   browse/search/next/Shorts responses, and drops the anti-adblock enforcement dialog. Only objects
   that look like YouTube InnerTube responses (`responseContext`, `playabilityStatus`, …) are walked.
   Batched responses (arrays) and wrappers (`{playerResponse, response}`, as returned for in-app
   navigation) are pruned element by element. `setTimeout` calls with exactly 17000 ms and a
   native-code callback are shortened to 17 ms (uBlock Origin's `nano-stb` rule for YouTube).
   Not tied to ads: `requestIdleCallback` timeouts are capped at 200 ms, because the WebView gives
   a YouTube page with a turning spinner no idle time and YouTube's scheduler otherwise waited 3 s
   per step to finish a loaded video page.
2. **Background play:** overrides `document.hidden` / `visibilityState`, and stops page-level
   `visibilitychange`/`blur`/`pagehide`/`freeze` events with capture listeners registered first.
   Every player response is marked backgroundable (`allowBackgroundPlay`, also with the ad
   shield off): YouTube's player otherwise pauses itself in PiP for anyone without Premium.
3. **Cosmetic CSS** for leftover ad slots, plus a PiP layout stylesheet. `hideOpenAppButton()`
   (run from `tick()`) hides YouTube's "Open App" / "Sign in" buttons, matched by label inside the
   top bar. m.youtube's own bottom bar (`ytm-pivot-bar-renderer`) is hidden because the app shows
   its tabs under the page. A capture-phase click listener on `window` turns a tap on the YouTube
   logo into `onHomeLogo` (the app's Home tab); so does in-page navigation to `/`. The "Watch in
   YouTube app" dialog is pruned from player responses (`upsellDialogRenderer`) and, if one still
   shows, closed with its own close button (`dismissAppUpsell()`). YouTube's own top-right menu
   (signed out: Sign in, Settings, Your data in YouTube, Open App, Feedback, Help) is not such a
   prompt: `siteMenuItem()` recognizes "Open App" as one item of a list of short tappable entries
   (no message, no close button, nothing else about the app), `shareItemsInMenus()` renames it
   "Share", and a capture-phase click on it (or on "Open App" tapped before the rename) calls
   `onShareLink(url)` (the address without its `#…` part) instead of YouTube's action and closes
   the menu: by going back when the menu is a history entry (a `#…` address, as m.youtube.com
   does; Android's back button closes it the same way), else with Escape, then its backdrop.
   The app shares `ShareLinkRule.canonical(url)` (www.youtube.com, only `v`, `list`,
   `search_query`, `sp`) through Android's share sheet.
   An always-on stylesheet (`streamshield-native-feel`, both sites) makes the pages feel less like
   a browser: no tap highlight, no text selection or long-press callout, links and images not
   draggable, no scrollbars. Text fields and the video description
   (`ytm-expandable-video-description-body-renderer`) stay selectable. Both controllers turn off
   Android's scrollbars and overscroll effect for their WebViews. On the player page, video pages
   (`html.ss-watch`, set from the address) hide m.youtube's header so the video sits at the top,
   as in the YouTube app, and YouTube's "Tap to unmute" button is hidden while the app unmutes a
   muted start itself (shown again if the user muted or unmuting did not work).
   Light m.youtube pages get the app's cream background (`html.ss-cream`, `CREAM`, the same colour
   as `DaylightBg`) and dark ones pure black (`html.ss-black`). The heartbeat tidies the page
   (labels, "Open app" buttons, prompts, Subscribe/Like marks) only when it is seen (`pageSeen()`:
   the app visible, the player page not under the tabs (`config.pageShown`), not PiP); otherwise
   it keeps its styles applied and closes only prompts that could hold playback
   (`playbackMayBeHeld`).
4. **Player hooks:**
   - a `MutationObserver` on the player's `class` attribute only; when `ad-showing` appears, it
     mutes the ad, presses skip and seeks to the end, then restores sound and speed;
   - speed enforcement;
   - SponsorBlock on `timeupdate`: automatic skips with an Undo chip, "Skip …" chips for Button
     parts, muting of mute parts; seek-bar marks placed from the heartbeat;
   - blocked channels and word filters (section 19, `config.filters`): list items leave YouTube's
     responses, items already drawn are marked, the Shorts tab drops matching Shorts;
   - state reporting (sent only when the state changes);
   - a heartbeat that re-finds the player after single-page navigation: every 1.5 s while the
     app is on screen (`config.appVisible`), every 5 s in the background (playback state only,
     no page tidying), and every 10 s on a hidden browse page (which then does nothing);
   - a PiP keep-playing guard: in PiP, any pause the user did not request through the app is
     undone, using the `pause` event plus a 500 ms check that runs only in PiP; after a refused
     page pause, `resyncPlayer()` calls `playVideo()` so the player keeps downloading (live
     streams), and `waiting` events in PiP are counted as stalls;
   - autoplay while hidden: on `ended` in PiP or with the app hidden, open the next video of the
     mix/playlist (or the suggestion, if Autoplay is on) captured from watch-next responses
     (`nextByVideo`); on YouTube Music, the page's next track first;
   - muted starts: a video YouTube started muted is unmuted through `player.unMute()` (not during
     ads, not after the user muted on the page, at most 5 times per video), only on a watch page
     or YouTube Music, so feed previews elsewhere stay muted;
   - start-up diagnostics (time to first frame, time in ad state, ads removed, 17 s timers
     shortened), sent with the state report, shown in Settings → Diagnostics and, when turned
     on there ("Show start time", off by default), as a short note when a video starts. For
     in-page navigation, timing starts at the user's last tap (the URL only changes, via
     `history.pushState`, once the data has arrived);
   - the first video frame drawn (`frame`, from `requestVideoFrameCallback`), so the app's
     opening placeholder stays until the video is on screen;
   - lists the page already has, reported so the app needs no requests: each video's related
     list (`onRelatedList`), YouTube Music's queues (`onMusicQueue`) and upcoming songs
     (`onMusicUpcoming`; the state report adds `stallAt` when the media waits for data), a
     video's category and keywords (`onVideoTopics`) and channel pictures (`onChannelAvatars`);
   - songs the app opened are started once they can play if YouTube Music leaves them unstarted
     (`startWhenReady`); while downloaded songs stand in (`config.hold`) the page refuses
     `play()` unless the user tapped it.
5. **Native → page API:** `window.__streamShield.setConfig`, `setSponsorSegments`, `play`, `pause`,
   `togglePlay`, `next`, `previous`, `seekTo`, `exitFullscreen`, `armUprightFullscreen`,
   `nudgeLayout`, `openInPage`, `refreshSubscribeButtons`, `refreshLikeButtons`, `resumeMusic`,
   `seekWhenReady`, `startWhenReady`, `autoStart`, `askTranscript`. `getConfig`, `reportState`
   and `internals` are for tests and CDP debugging.
6. **Play/pause taps:** a tap on a visible play/pause control in the player that has not changed
   playback 400 ms later is applied by the app (`pauseVideo` / `resumeVideo`). Each fix is counted
   with the element that was on top at the tapped point (`tapFix`, `tapTop` in the state report;
   Settings → Diagnostics). A pause right after a tap in the page counts as the user's own. The
   state report also carries the page's copy of the PiP flag (`cfgPip`); the app re-sends its
   config if they differ. A dialog hidden by `dismissAppUpsell()` takes its backdrop with it.
7. **Pull-down gesture:** passive touch listeners report a vertical pull that starts at the top of
   the page (`onPull`, `onPullEnd` with distance and velocity); nothing is prevented. `config.pull`
   decides: `refresh` (browse page, YouTube Music in the Music tab), `minimize` (video page; also
   a pull that starts on the video) or `off` (and always off in PiP). The app draws the indicator.
   On the player page a pull that starts on the video is not the page's: `config.nativePull`
   leaves it to `PlayerDragLayout` (the WebView's parent in `BrowserController.playerHost`), which
   takes a downward drag on the top 16:9 of the page after the touch slop, natively, and reports it
   through the same `onWebPull` / `onWebPullEnd`. On a video page at its top, a pull that starts
   below the video asks for upright full screen instead: under `config.nativePull` the page
   approves the touch (`onUprightCandidate`) and `PlayerDragLayout` takes the swipe (see
   Upright full screen in Key flows); the page's own 60 px pull (`onUprightFullscreen`) is the fallback.
   Once armed (`armUprightFullscreen`), the page swallows the app's tap and presses YouTube's own
   full-screen button.
8. **Subscribe buttons:** taps on YouTube's Subscribe buttons are stopped in the capture phase
   (YouTube's sign-in prompt never opens) and sent as `onSubscribeTap {id, path, name}`: the video
   page's channel (player response), a channel row's link, or the channel page (its
   `channelMetadataRenderer`, noted from YouTube's JSON, or the URL). Buttons show the app's state
   through the synchronous bridge call `isSubscribed`.
9. **Like / Dislike buttons** (video and Shorts pages on m.youtube.com, not comments): taps are
   stopped the same way and sent as `onLikeTap {videoId, kind}`; the app keeps likes in Liked
   videos and dislikes as feedback (`DISLIKED`). Buttons show the state from `likeState(videoId)`
   (`aria-pressed`, a filled thumb in the text colour); `refreshLikeButtons()` after a change.
   The browse page never shows a video page, so its bridge answers these calls with no-ops.
10. **Browse page fade:** while YouTube swaps pages in the browse page, `html.ss-nav` dims the body
   briefly.
11. **Ask about this video** (only with `config.ask`): the ✦ button after Share on m.youtube.com
   video pages (`onAsk`), and the video's captions for `askTranscript` (`pickCaptionTrack`,
   `fetchTranscript`, reported through `onAskTranscript`); see Key flows.

Page → native calls go through `window.StreamShieldBridge`: `getConfig()`, `isSubscribed(json)`,
`likeState(videoId)` and `resumeAt(videoId)` (synchronous), `onAdBlocked(kind)`, `onState(json)`,
`onSpeedChanged(rate)`, `onSponsorSkipped(seconds)`, `onHomeLogo(url)`, `onShareLink(url)`,
`onOpenVideo(url)` (browse page), `onOpenBrowse(url)` (player page), `onPull(mode:distance)`,
`onPullEnd(json)`, `onSubscribeTap(json)`, `onLikeTap(json)`, `onResumeResult(result)`,
`onUprightCandidate`, `onUprightFullscreen`, `onFullscreenLaidOut`, `onRelatedList(json)`,
`onMusicQueue(json)`, `onMusicUpcoming(json)`, `onVideoTopics(json)`, `onChannelAvatars(json)`,
`onAsk(videoId)` and `onAskTranscript(json)`. Both controllers implement the same surface
(`BrowserController.PageBridge`, `BrowsePageController.Bridge`; no-ops where a call does not
apply). Bridge methods run on a background thread; the controllers post to the main thread.

### `engine/`
- `RequestFilter.kt`: pure Kotlin. Matches the host (walking up parent domains in hash sets) and,
  for YouTube/Google hosts, the path (`/pagead/`, `/api/stats/ads`, …). It must stay cheap
  because it runs for every request. `surrogateFor` answers ad-blocker check scripts
  (`static.doubleclick.net/instream/ad_status.js`) with a harmless stand-in instead of blocking
  them, as uBlock Origin does.
- `AdBlockShieldEngine.kt`: the empty 204 response for blocked requests, cached loading of
  `shield.js`, and the config JSON sent to the page.
- `SponsorBlockClient.kt`: hashed lookups on `sponsor.ajay.app` (only a 4-character SHA-256 prefix
  of the id is sent), keeps this video's parts in the categories not Off, caches answers for an
  hour; `SponsorCategories.kt`: the categories, their modes (Skip / Button / Off; the highlight
  Show / Off) and defaults, `SponsorEvent` and `SponsorDiagnostics`. `data/ContentFilter.kt`: blocked
  channels and word filters as one matcher (the app's lists are filtered with it in MainActivity;
  `ui/screens/FilterSettings.kt` is Settings → Shorts & filters).
- `ReturnDislikeClient.kt`: "Show dislike count" (off by default): `GET
  returnyoutubedislikeapi.com/votes?videoId=` for the video on the player page and the Short on
  screen in the Shorts tab (the ViewModel asks only while the app is in front and not in PiP,
  once per video); reads `dislikes` (no data: `rawDislikes` null with 0, or deleted); keeps 100
  answers for an hour; backs off after a 429. `DislikeCount.pageCall()` is shield.js
  `setDislikes`.

### `lyrics/` (synced lyrics)
Settings → Music & downloads → Synced lyrics (on by default). Looked up only when the Lyrics sheet opens,
plus once when a music download finishes.
- `LyricsFinder.kt`: the rule order (LRCLIB `/api/get`, then `/api/search`, then YouTube Music's
  timed lyrics, then plain lyrics) over a `LyricsHttp` interface (`OkLyricsHttp`: LRCLIB's
  User-Agent, 300 ms spacing, 429 back-off, cancellable calls).
- `LyricsMatch.kt`: title and artist cleaning, matching of LRCLIB records, the URLs.
  `Lyrics.kt`: the model, `LrcParser` and `LyricsLines.indexAt` (200 ms lead).
  `YouTubeLyrics.kt`: the Lyrics tab from a watch-next answer, the ANDROID_MUSIC timed parser, the
  WEB_REMIX plain parser, request bodies.
- `LyricsCache.kt`: one JSON per song in `noBackupFilesDir/lyrics` (600 at most), and `kept/` for
  downloaded songs. `LyricsService.kt`: process singleton (cache first, one lookup at a time,
  downloads). `LyricsController.kt`: the sheet's state in the ViewModel; it follows the playing
  song and holds the page's line times.
- The sheet is `ui/components/LyricsSheet.kt`; shield.js section 20 reports the sung line
  (`onLyricsInfo`, `onLyricLine`) and takes `setLyricTimes`.

### `ai/` (optional "Ask about this video")
Off by default (Settings → Ask). While it is off, the page shows no ✦ (`config.ask`) and nothing
is sent.
- `AskController.kt`: one conversation per video, kept in memory for the 5 most recent videos
  (`MAX_SESSIONS`; conversations are never written to disk, only the answer trace is). It asks
  the player page for the video's captions (`BrowserController.askTranscript` → shield.js →
  `onAskTranscript`; waits up to 12 s), has the lightest model write three suggested questions,
  and streams answers with follow-up questions, asking the next model when one is busy or
  refuses (`answerWithFallbacks`). The answer language is read at each request (Settings → Ask →
  Language, English by default). Each answer's trace (captions used or why not, models tried,
  timings) is kept for Settings → Diagnostics.
- `AskPrompts.kt`: what is sent (the captions as timed lines, the rules, YouTube's three fixed
  suggestions, the chosen language) and how answers are read (follow-ups after a marker, times
  that jump the video).
- `GeminiClient.kt`: Google's Gemini REST API with the user's own key in the `x-goog-api-key`
  header (no SDK): streamed answers (`alt=sse`), the key's model list, and Google's public pricing
  page (no key sent). Without captions Gemini watches the video from its YouTube address (low
  resolution, at most 300 frames).
- `ModelCatalog.kt`: which free model answers, chosen automatically: the free general chat models
  the key offers, dearest (strongest) first by Google's price, moved down for a while when mostly
  busy or refusing (`Stats`); the lightest writes the suggestions.
- `GeminiKeyStore.kt`: the key, the chosen models, their stats and the last answers' trace, in
  `gemini_key.xml`, which is left out of Android's backups and device transfers (`res/xml` rules)
  and out of the app's backup file. The key is never logged.

The sheet is `ui/components/AskSheet.kt` (YouTube's Ask panel: suggestions, conversation,
follow-ups, "AI can make mistakes"); `MainActivity` draws it over the page below the playing
video.

### `ui/`
- `StreamShieldViewModel.kt`: the single source of app state (StateFlows): preferences, page and
  video state, tabs and navigation (`currentTab`, `playerExpanded`, `browseTab`, `libraryRoute`,
  the Music tab's Explore pages `musicBrowse`), the library flows, downloads, playback source
  (web or offline) and the switch to downloaded songs, pull-down and refresh state, the
  opening-video placeholder, For you and Quick picks, the sleep timer and "Still watching?", Ask
  (`AskController`) and diagnostics. It records history and the listening log from
  `onVideoState`, fetches SponsorBlock segments, keeps the background service in sync, and
  batches counters (flushed to DataStore at most every 5 s and on `onStop`).
- `screens/`: `HomeScreen` (the YouTube app's layout: a top bar with search that slides away
  while scrolling, a chip row (Explore, All, Subs, YouTube's topic pages, your topics, Recently
  uploaded, Watched, New to you; `HomeChipRule`) and full-width cards), `MusicScreen` (the
  YouTube Music app's layout: mood chips, Speed dial, Quick picks, Mixed for you, Forgotten
  favorites, New releases, then YouTube Music's own shelves; the compass opens Explore, drawn
  over the home), `SubscriptionsScreen` (channels with stars, feed), `LibraryScreen` (the You
  tab: downloads, continue watching, history, Watch later, Liked, playlists; the gear at the top
  right opens Settings), `DownloadsScreen`, `BrowserScreen` (player page: the WebView, the
  opening-video placeholder, the pull indicator and the player control bar: minimize, save,
  download, speed), `BrowsePageScreen`, `OfflinePlayerScreen` and `SettingsScreen` (a list of
  pages in three groups, `SETTINGS_GROUPS`: Ad shield, Playback, Shorts & filters, Music &
  downloads; Sync, Backup & restore, Ask, General; About & updates, then Diagnostics with a Copy
  button; each page is cards of `SettingRows`; reached from the You tab's
  gear, the Downloads gear and the Ask sheet; it slides over everything and the WebViews stay
  alive underneath).
- `components/`: `TabsScaffold` and `AppNavigationBar` (with `TabsCover` /
  `HideTabsWhileShown`: the search hides the tabs), `AppStyle` (top bar, top tabs, chip row, feed
  card, `SearchScreen`), `VideoComponents` (cards, rows, the ⋮ button) and `ItemMenuSheet` (the
  ⋮ menu as a YouTube-style sheet: Watch later, a playlist, download, share), `PlayerChrome`
  (mini-player, the Save sheet `VideoActionsSheet`, and the sleep timer, "Still watching?" and
  Ask language sheets), `FloatingPlayer` (the live floating card's geometry, clip shape and
  controls), `AskSheet` (the Ask panel), `DownloadComponents` (quality sheet, the download strip
  above the tabs), `PlaybackSpeedSheet`, `SettingRows` (the rows every Settings card uses: one
  set of columns, switch rows that toggle from anywhere, "Learn more" dialogs), `FlareStyle` (what was
  the accent, now the plain text colour: `flareTint`, `FlareSwitch`) and `Sparkle` (the ✦, the same
  path as shield.js's), `PullRefresh` (`PullToRefreshContainer` for native lists and
  `PullIndicator`, shared with the web pages), `HideOnScroll` (Home's top bar that slides away),
  `TabScroll` (`rememberTabListState`: tab lists keep their place; tapping the shown tab scrolls
  to the top) and `Motion` (the YouTube app's durations and curves for the player slide and page
  transitions). `AppNavigationBar` is a compact 56 dp bar like the YouTube app's; the
  mini-player for songs and downloads is a floating card above it.
- `SubscriptionsUi.kt`: the Subscriptions tab's chips (`SubChip`, `SubscriptionChips`), the upload
  alerts row's state and Diagnostics lines (`UploadAlertsUi`), `SubscriptionFeedSeen` and the
  permission decisions (`UploadAlertPermission`).
- `theme/`: colours, typography and `MyApplicationTheme` with two schemes, chosen by the Theme
  setting (match the device (default), light, dark; `isAppInDarkTheme`). Dark is pure black, with
  YouTube's dark greys for raised surfaces; light is a faint cream (`#FCFAF4`, also in `shield.js`
  and `res/values/colors_window.xml`). There is no accent colour: the app is black and white,
  `primary` is the text colour, and only the logo and the pictures have colour (AGENTS.md,
  Monochrome); the type is Android's standard font.

### `service/`
- `BackgroundPlaybackService.kt`: a foreground service (`mediaPlayback` type) with a
  `MediaSessionCompat` and a media-style notification. It only mirrors the active player's
  state; it does not play anything itself.
  - While playing: foreground plus a partial wake lock.
  - While paused: notification detached, wake lock released.
  - Shuts down on Stop, on task removal, or when the activity finishes.
  - `stop()` goes through `onStartCommand(ACTION_SHUTDOWN)` rather than `stopService()`, to honour
    the `startForegroundService` contract.
- `PlaybackCommands.kt`: a process-wide `SharedFlow` carrying media-control commands from the
  service, MediaSession, PiP receiver and mini-player to whichever player is active.

### `data/`
- `UserPreferencesRepository.kt`: DataStore preferences (`ShieldPreferencesState`), including
  the theme (`ThemeMode`), download qualities, smart-download size, starred channels, the "Still
  watching?" time and the Ask switch and language. Counter keys carry a `_v2` suffix because the
  v1 values were seeded with fake numbers. Settings that were removed are deleted once at start
  (`dropRemovedSettings`).
- `AppDatabase.kt`: Room database `streamshield_offline.db`, version 10, with migrations 1→2
  (library), 2→3 (downloads, listening log), 3→4 (Shorts flag on feed items), 4→5 (library
  sync's `sync_records`, `sync_playlist_ids`, `sync_heard`), 5→6 (play flags, the `startedAt`
  index, `sync_heard.at`), 6→7 (`videos.isShort`) and 7→8 (feed kinds, gone channels,
  `upload_baselines` and `notified_uploads`) and 8→9 (`watch_entries.localOnly` and `localSince`,
  local history) and 9→10 (`offline_items.fromMusicTab`: downloads made in the Music tab, which
  keep YouTube Music's title and artist). The original
  tables `bookmarks`, `watch_history` and `downloads` are kept so the schema stays compatible:
  `downloads` (the original simulated downloads) is unused, and `bookmarks` has no UI any more but
  still goes into and out of backups. `fallbackToDestructiveMigration` is on, so **bumping the
  version without a migration wipes the library**.
- `LibraryEntities.kt`, `LibraryDao.kt`, `LibraryRepository.kt`: videos, watch entries (resume
  position, watched fraction), subscriptions, feed items, playlists (Watch later and Liked are
  built in), feedback ("Not interested", hidden channels, dislikes) and searches.
- `MusicSearchHistory.kt`: the Music tab's own recent searches (SharedPreferences
  `music_searches`, the 30 newest, this phone only), kept apart from Home's synced `search_history`.
- `OfflineEntities.kt`: downloads (`offline_items`), the listening log (`play_events`) and smart
  downloads the rule removed (`smart_removed`).
- `SubscriptionFeed.kt`: the feed client (`FeedSource`: the channel's own feed, its Videos
  playlist UULF and Live playlist UULV), `ChannelClassifier` (video, Short or live), and the
  refresher (4 requests at a time; feed 404s go to `GoneRule`).
- `FeedFallback.kt`: while YouTube's feeds fail, reads channels' upload lists (MWEB `browse`,
  `VLUULF…`) from YouTube; `FeedFallbackRule` decides which channels and how often (a pure rule),
  and the alert check uses it for starred channels.
- `GoneRule.kt`: when a subscribed channel counts as gone (channel-feed 404s 6 h apart, confirmed
  by YouTube's channel page, `ChannelPageCheck`). A pure rule, unit-tested.
- `UploadAlerts.kt`: new upload alerts for starred channels: `UploadAlertRule` (pure),
  `UploadAlertCheck`, the hourly `UploadAlertWorker` (with the test builds' broadcast trigger)
  and `UploadNotifications` (the "New uploads" channel).
- `BackupManager.kt`, `AutoBackupWorker.kt`: export/import of the library and settings as one JSON
  file (written as a stream, `JsonWriter`), and the daily automatic backup into a folder the user
  picked.
- `StreamModels.kt`: `WebVideoState`, speed presets, URL and format helpers.
- `ResumeRule.kt` (where an opened video continues), `SleepRule.kt` (the sleep timer, which pauses after
  the chosen minutes or at the end of the video or song, and "Still watching?": off, 30, 45
  (default), 60, 90 or 120 min) and `ShareLinkRule.kt` (the link shared
  from YouTube's menu): small agreed rules, pure Kotlin, unit-tested.

### `imports/`
Import from Google Takeout, NewPipe, Tubular, PipePipe, LibreTube and FreeTube.

- `ImportSniffer` (the kind of a file, by its first bytes), `ImportScanner` (zip, tgz, SQLite copy)
  and the readers (`JsonImport`, `TakeoutText`, `NewPipeDbImport`).
- `ImportCollector` (adds up what was found and writes the summary text, `ImportTexts`) and
  `TitleCleaner` (the "Watched …" words of a Takeout, learned from the file).
- `ImportWriter` + `ImportMerge`: batches of 500 through `LibraryRepository`, the library wins.
  The sync limit is `SyncBudget` (in `sync/SyncEngine.kt`); imported history older than 90 days
  is local history (`WatchEntryEntity.localOnly`) and does not count.
- `ChannelLookup`: NewPipe channels saved by name (`/user/`, `/@`, `/c/`) are looked up through
  InnerTube `navigation/resolve_url` before the plan (at most 300 per import).
- `ImportWorker` (WorkManager, one import at a time), `TitleBackfill` (oEmbed titles, Wi-Fi only)
  and `NewPipeExport` (subscriptions for NewPipe).

### `download/`
- `NewPipeSupport.kt`: NewPipe Extractor setup on OkHttp, stream and related-video lists, channel
  id lookup.
- `StreamChoice.kt`, `RangeFetcher.kt`, `MediaRemuxer.kt`, `OfflineStorage.kt`,
  `OfflineDownloader.kt`, `DownloadWorker.kt`, `DownloadCatalog.kt`: picking streams, fetching them
  in 512 KB ranges, merging video and audio, saving to `Movies/StreamShield` / `Music/StreamShield`,
  and the WorkManager job with its notification.
- `SmartRule.kt` (the reviewed smart-download rule, pure Kotlin) and `SmartDownloads.kt` (the
  daily job that applies it).

### `recommend/`
- `ForYouRule.kt` (the agreed "For you" rule, version 6, pure Kotlin) and `ForYouRepository.kt`
  (reads the library, keeps the related lists the player page hands over, fetches related /
  related-of-related lists, this week's videos for the strongest topics, searches and the RSS
  feeds of watched and neighbour channels within a budget, caches them, logs what was shown
  (`RecLog`), ranks with `RecLearner` and saves it all in `for_you.json`).
- `HomeChipRule.kt` (Home's agreed chip row: topic pages, topics from watched videos' keywords
  and searches, a topic's list, Watched; pure Kotlin), `YouTubeDestinations.kt` (YouTube's topic
  pages, InnerTube WEB browse without cookies, parsed by hand) and `HomeTopics.kt` (watched
  videos' category and keywords from `onVideoTopics`, `home_topics.json`).
- `MusicForYouRule.kt` (the Music tab's agreed rule for Quick picks, version 5, pure Kotlin) and
  `MusicForYouRepository.kt` (keeps YouTube Music's queues reported by the page, fetches a few
  YouTube Music radios and songs' "Related" pages and the RSS feeds of followed and similar
  artists, logs and learns as Home does, saves it all in `music_for_you.json`).
- `RelatedLists.kt`: YouTube's related videos for a video, with the one light InnerTube `next`
  request m.youtube.com makes (client MWEB, ~30 KB), or read from the player page's own report
  when it played the video (`onRelatedList`); also this week's search results for a topic
  (`searchThisWeek`).
- `RecGraph.kt`: the graph of what YouTube relates (seed and listed video, video and channel) and
  its personalized PageRank walk; interests (seeds grouped by channel or shared listings);
  `RecOrder`, which fills a list's places in the agreed pattern (O = the best of an interest, S =
  a subscription upload, N = a channel or artist new to you).
- `RecRanker.kt` and `RecLearner.kt`: the learned ranking, a Bayesian logistic regression per list
  whose prior is the rule, fitted again every 6 h (`rec_model_home.json` /
  `rec_model_music.json`) and used with Thompson sampling once 30 shown picks can be judged;
  `RecLearner.stats` and `DislikeCounts` feed Settings → Diagnostics.
- `RecLog.kt`: what each list showed (place and score parts) and what was opened from it
  (`rec_home.jsonl` / `rec_music.jsonl`), batched and cleared with the watch history.
  `RecTitleLog.kt`: the titles and channel names of shown picks, in `noBackupFilesDir` (out of
  Android's backups and the app's backup file), cleared with the history and never logged;
  nothing reads it yet.
- `ChannelAvatars.kt`: channel pictures seen in YouTube's lists, by channel id, so cards can show
  them (`channel_avatars.json`).
- `MusicShelves.kt`: the music home's own shelves from the history: Speed dial, Mixed for you,
  Forgotten favorites (pure Kotlin).
- `YouTubeMusicHome.kt`: YouTube Music's own signed-out pages through InnerTube (client
  WEB_REMIX): the home shelves and mood chips, Explore and the pages under it, a song's radio
  (`radio`) and "Related" page, playlist songs and search suggestions; `save` / `restore` turn
  the first shelves into the text the view model keeps in `ytm_home.json`.

### `offline/`
- `OfflinePlayerController.kt`: ExoPlayer for downloads; reports its state in the same shape as the
  web player and takes the media buttons while it is the active player. It can stop at the end of
  the song (`offlinePauseAtEnd`) and start mid-song (`OfflinePlayRequest.startMs`).
- `FallbackRule.kt`: the agreed rule for playing downloaded songs when the connection is gone
  (when to switch, the order of the songs, when and where YouTube Music continues; pure Kotlin).
- `NetworkMonitor.kt`: Android's default network, usable when it has internet and was validated
  (`StreamShieldViewModel.networkOnline`); used by the switch to downloaded songs and by
  `PageLoadRetry`.
- `UpNextCache.kt`: the up-next cache (`cacheDir/upnext`): the next songs of YouTube Music's queue,
  fetched one at a time while music plays (NewPipe → `StreamChoice.audioPlan` → `RangeFetcher`).

### `update/`
- `UpdateRule.kt`: when the app looks for a newer build (once a day, only builds from GitHub,
  versionCode > 1), whether it offers one, and the `version.json` the "Build APK" workflow
  publishes on the "latest" release (pure Kotlin).
- `AppUpdater.kt`: the check, and Update, which has Android's DownloadManager download the
  channel's APK, checks it (size, SHA-256, signer) and then shows what to tap; its Open Files button
  opens the Files app at the Download folder, which starts Android's installer (Install opens the
  file on Android 7). The app holds no install permission (Google Play Protect, see AGENTS.md
  "In-app updates"). `PackageReplacedReceiver` removes the download and posts "FTATube updated".
  Shown by the You tab's card (`UpdateCard` in `LibraryScreen`) and Settings → About & updates.
- `UpdateDownloads.kt`: DownloadManager as the updater uses it (`SystemUpdateDownloads`; a
  stand-in in tests).
- `UpdateInstallRule.kt`: per Android version, where the download goes, which notification it
  keeps, how the installer is reached and what the card says (pure Kotlin).
- `UpdateFallbackRule.kt`: what the card says and offers when the in-app update stops (Try again,
  "Download in browser instead"; pure Kotlin).

### `widget/` (home-screen music widget)
Songs only (YouTube Music and downloaded songs), RemoteViews, updated only on change.
- `MusicWidget`: drawing and button handling (`onButton`, `ACTION_PLAY_LAST`);
  `MusicWidgetProvider` (the widget) and `MusicWidgetButtons` (non-exported receiver for the
  three buttons).
- `MusicWidgetStore` (`music_widget.xml`: song, play state, process id and start time) and
  `MusicWidgetRule` (pure: live or "app closed" look, `cardMinHeightDp`).
- `MusicWidgetViews` (strip and card layouts, size mapping) and `MusicWidgetArt` (the cover, once
  per song). The ViewModel's `syncWidget` writes the state; `BackgroundPlaybackService` runs the
  buttons.

### `recap/` (Music Recap)
This phone's music plays for a month or year; nothing leaves the phone. `MusicRecapRule` (the rule),
`RecapController` (screen, month-end card, sharing; made by the ViewModel as `recap`),
`RecapPicture` (1080x1920 Canvas story picture), `RecapShare` (FileProvider `.share` for
`cache/recap/`, MediaStore save), `RecapTestSeed` (test builds' `TEST_SEED_PLAYS`). The screen is
`ui/screens/RecapScreen.kt`, drawn over the Music tab's home.

### `sync/` (library sync)
The contract is [sync/SPEC.md](sync/SPEC.md) (shared with the post box in `sync/server/` and the
browser extension); `sync/test-vectors.json` holds the cases every side's tests pass. Details and
the choices where the SPEC leaves room: [app/src/main/java/com/example/sync/README.md](app/src/main/java/com/example/sync/README.md).
- Core: `SyncCrypto` (HKDF keys, AES-GCM sealing, ECDH for join codes), `SyncRecord` /
  `SyncMerge` (records, last writer wins, the watch merge, clears), `SyncCodec` (batches, QR
  texts), `SyncClient` (the post box's HTTP API), `SyncState` (`sync.xml`, holding the secret;
  out of every backup), `SyncEntities` (Room tables) and `SyncLibrary` (records read from and
  written to the library tables without counting as local changes; local history stays out of it:
  `SyncRecorder.localHistoryVersion`, `LibraryDao.deleteLocalHistoryBefore`).
- `SyncEngine`: one per process (`getInstance`, shared by the ViewModel and `SyncWorker`);
  start, invite, join, sync, snapshots, stop. Its `recorder` goes to `LibraryRepository` and
  `BackupManager`, which report every change to a synced table.
- `SyncController` (made by the ViewModel): when the app syncs (`SyncScheduleRule`: 5 s after
  start, on coming to the front, ~30 s after a change while open, at most 2 minutes into a
  stream of changes, on leaving when something waits) and Settings → Sync's state and actions
  (`SyncUiState`; the invitation QR code is shown for 2 minutes; after answering a computer's
  code, the check code both must show; actions queue, one at a time). `SyncWorker`: the hourly
  WorkManager job (with a network). `SyncScanner`: the code scanner, ZXing's open-source camera
  screen (zxing-android-embedded, `SyncScanActivity`), opened by `MainActivity` after asking for
  the camera (only then). The card is `ui/screens/SyncSettings.kt`, the QR drawing
  `ui/components/QrCode.kt` (zxing).
- `ContinueRule.kt`: which video to offer as "Continue on another device" (pure; the newest of
  the 5 newest watch records, from `SyncDao.newestWatches` through `SyncEngine.continueOffer`;
  age judged on `l`, not `u`; the extension's `lib/continue.js` mirrors it).
  `ui/components/ContinueCard.kt` draws the card at the top of Home's For you list and the You
  tab. The ViewModel looks again on events only (a sync that brought watch records, the app
  shown, a dismiss, a setting), never by polling. When playback stops while the app is hidden,
  `SyncScheduleRule.pushOnPlaybackStopped` starts one sync, so the other device sees the
  position soon. In the browser extension, `src/lib/continue.js` is the same rule; the library
  page's Home shows the card and the toolbar popup a line.

## Key flows

**Downloads.** A Download button (player controls, Save sheet, every ⋮ menu, the strip above the
tabs while a YouTube Music song plays) calls `StreamShieldViewModel.requestDownload`, which
always opens `DownloadQualitySheet` with what `DownloadCatalog` found (no quality is remembered:
the owner's choice, 24 Dec 2026). `DownloadWorker` (WorkManager, foreground notification) runs
`OfflineDownloader`: `NewPipeSupport` → `StreamChoice` (H.264+AAC → MP4, VP9+Opus → WebM, or a
stream with sound built in) → `RangeFetcher` → `MediaRemuxer` → `OfflineStorage`. Rows live in
`offline_items` (added in database version 3).

**Smart downloads (music only).** `SmartDownloadWorker` runs daily on Wi-Fi while charging (and
on "Update now" / size changes) and applies `SmartRule` (see its KDoc for the reviewed rule) to
the listening log (`play_events`, one row per play, written by the view model), likes, playlists,
subscriptions and feedback; Discover uses YouTube's related lists via NewPipe Extractor.

**No connection on YouTube Music.** `shield.js` reports the queue from the current song on
(`onMusicUpcoming`), when the media element waits for data (`stallAt`) and whether the user paused
(`up`). The view model keeps the up-next cache in step with the queue (`refreshUpNext`), follows
playback (`trackForFallback`: when a song that should start does not) and checks
`FallbackRule.trigger` every second (`fallbackTick`). A switch (`startFallback`) orders the
downloads and cached songs with `FallbackRule.order`, makes the offline player the source and
freezes the cache. Once `FallbackRule.mayReturn`, the offline player stops at the end of the song
and `returnToYouTubeMusic` opens the queue's next song (`webStartRequests` →
`BrowserController.loadAndStart`, which calls `autoStart()` once the page is there). While the
switch lasts, YouTube Music starting by itself is paused again (`webPauseRequests`) unless its page
is on screen; anything the user opens on YouTube ends the switch (`switchToWebPlayback`). While
downloaded songs stand in, the page is held silent (`config.hold`): it refuses `play()` unless
the user taps it, because a page that starts again takes Android's audio focus back and stops the
offline player for good.

**Search suggestions.** `SearchScreen` reports each change (`onQueryChange`); the view model
asks after a 200 ms pause (`onSearchQuery`): `NewPipeSupport.searchSuggestions` (YouTube) or
`YouTubeMusicHome.suggestions` (YouTube Music's search, YouTube's as a fallback), cached for the
session.

**Fast start.** `ytm_home.json` holds YouTube Music's first shelves (`YouTubeMusicHome.save` /
`restore`; restored with `loadedAt` 0, so the Music tab refreshes them in the background).
`prefetchImages` puts the first thumbnails of each list into Coil's disk cache.
`warmUpRequests` → `BrowserController.warmUp` loads a page without a video only while the player
page has loaded nothing. Before that, each time the app comes on screen, `preconnectRequests` →
`BrowserController.preconnect` sends two tiny no-cors requests (with cookies, so they share the
pages' connection pool) to m.youtube.com and music.youtube.com from the empty player page: the
first page loaded later reuses those connections instead of spending 0.5–1 s on the TLS handshake
and certificate check.

**Sleep protection** (`data/SleepRule.kt`). The view model's 1 s loop runs `sleepTick` and
`stillWatchingTick`; `sleepAtEnd` checks each player state for an end-of-video timer. "Still
watching?" asks after a chosen time without a touch (off, 30, 45 (default), 60, 90 or 120 min;
Settings → Playback, `StillWatchingSheet`) and pauses if nobody answers within a minute. Pausing
goes through `PlaybackCommands` (both players). Activity is `MainActivity.onUserInteraction` and
any `PlaybackCommands` command.

**Continuing where you stopped** (`data/ResumeRule.kt`). The view model keeps the newest
history entry per video (`resumePoints`). `openInPlayer` adds YouTube's `t=` to a watch link
that has no time (`withResume`); in the player page, a tapped video link is noted by shield.js
(`noteTappedVideo`), and when the URL changes to that video it asks `resumeAt` and seeks once
the new video has loaded (`pendingSeek` with `afterLoad`). Autoplay and the player's next
button never tap a video link, so they start at 0:00.

**Playback source.** `StreamShieldViewModel.playbackSource` is WEB or OFFLINE. The active player
reports `WebVideoState` and takes the media buttons (`PlaybackCommands`); the mini-player,
notification, PiP and history work the same for both.

**Navigation (YouTube-app style).** The app's tabs (Home · Music · Subscriptions · You) are on
screen for every browsing page: the native screens, and web pages such as search results,
channels, playlists and YouTube Music (`BrowserScreen`'s `bottomBar` slot). Only a YouTube video
page (`isYouTubeVideoPage`: `/watch`, `/shorts/`, `/live/<id>`, `/embed/`) hides them and shows the
player controls. `StreamShieldViewModel.playerExpanded` says whether the web page or a native
screen is shown; `webPageUrl` is the page shown or being opened. Every page the app opens through
`BrowserController.load` starts a new *visit*: Back walks the WebView history only inside the
visit, and at its first page returns to the native tab. Back on a video page goes to the results /
channel page it was opened from (same visit), otherwise minimizes to the mini-player.

**Opening a video.** `StreamShieldViewModel.openInPlayer` (with the resume time) calls
`BrowserController.open`. If m.youtube.com is already loaded, the page opens the video itself
(`openInPage`: a click on a temporary `/watch?v=…` link, which YouTube's router handles like a
tapped related video), without reloading the site; YouTube Music songs open the same way in a
loaded YouTube Music page (its own `yt-navigate` event). Otherwise, or if the address has not
changed after 1.5 s, the page is loaded. The document-start script has already hooked
`JSON.parse`/`fetch`, so the player response arrives without ad placements. The script hooks the
`<video>` element and reports `onState`. The ViewModel then fetches SponsorBlock segments, which
the controller pushes into the page, and records history.

**Transitions.** The player page is always composed under the tabs. Opening a video raises it
above the tabs (`zIndex`) and slides it up from the bottom (`playerSlide`, an `Animatable`);
minimizing slides it down and puts it back underneath. Back on a video page uses
`PredictiveBackHandler` (the player follows the gesture on Android 14+; the manifest enables
`enableOnBackInvokedCallback`), and the page script's pull-down drives the same slide. While a
video loads, `pendingVideo` (thumbnail and title) covers the page until the page reports the
video's first frame drawn, plus 350 ms for it to reach the screen. Fallbacks: 1.5 s after it
reports playing without a frame, 1.8 s after the new video's page first reports itself, 2.5 s
after the page loaded, or 5 s at most. Minimizing a YouTube video (a /watch or /live page; not a
song, download or Short) shrinks the player page into the live floating card instead
(`floatProgress`, `FloatingPlayer`): it is scaled and clipped to the video, keeps playing above
the tabs, expands on a tap and closes on a swipe down or sideways. The tab area is an
`AnimatedContent` keyed by `TabScreen`: deeper screens (browse page, the You tab's sub-screens)
slide in from the right, other tabs cross-fade.

**Pull-to-refresh.** Native screens use `PullToRefreshContainer` (nested scrolling, no
experimental Material API): Home refreshes subscriptions and rebuilds "For you", Subscriptions
refreshes the feeds, the music home rebuilds its "For you", You / Downloads only show the
gesture. Web pages report the pull
from the page script; `StreamShieldViewModel.onWebPullEnd` reloads the page (`reloadRequests`) or
minimizes the player. Reloading YouTube Music while a song plays stops it, so
`BrowserController.refreshPage` starts it again afterwards (`resumeMusic` through the player's
`loadVideoById`; if that does not take, the song's page is opened and `seekWhenReady` seeks).
A search from the music home opens YouTube Music's search page the same way
(`BrowserController.loadKeepingMusic`).

**Music tab.** It opens on the app's music home (`MusicScreen`); `musicPageShown` says whether
YouTube Music's page (in the player page) fills the tab instead. A song, a search or the
"YouTube Music" button shows the page; Back at the first page of that visit, or tapping the Music
tab, returns to the music home, with the song in the mini-player (tapping it shows the page
again). YouTube Music is loaded only from there, so opening the tab does not replace a paused
video. The compass opens Explore: YouTube Music's own Explore page and the pages under it (New
releases, Charts, Moods & genres; `YouTubeMusicHome.page`, signed out, kept in memory 30 min),
drawn natively over the music home as a page stack (`musicBrowse`); the home keeps its place
underneath.

**For you (Music)** (Quick picks). `recommend/MusicForYouRule` (agreed rule, version 5, KDoc;
unit-tested) and `MusicForYouRepository`, built like Home's. Seeds are songs played in the app in
the last 60 days for at least half their length, liked or saved (play count counts); a new
listener (fewer than 3 seeds) starts from YouTube Music's own home songs. Candidates: YouTube
Music's queue after a seed song, reported by the page script (`onMusicQueue`, from the
watch-next response: radio, album or playlist; no extra requests), YouTube Music radios of seed
songs (`YouTubeMusicHome.radio`, one light request each, up to 8 per refresh; NewPipe as the
fallback), the "You might also like" songs of the strongest seeds' "Related" pages, and RSS
uploads of the 5 artists played most and of up to 6 similar artists. Relevance is the same walk
as Home's (`RecGraph`); places follow `OOON` (1 in 4 an artist new to you), and the learned
ranking works as Home's. Artists are matched by name ("- Topic" removed). Songs played for at
least half their length in the last 14 days are left out (they are in Speed dial).

**Music home shelves.** `recommend/MusicShelves` (pure Kotlin, unit-tested) makes Speed dial,
Mixed for you (radios: `watch?v=X&list=RDAMVMX`) and Forgotten favorites from the history.
`recommend/YouTubeMusicHome` loads YouTube Music's own signed-out home through InnerTube
(`/youtubei/v1/browse`, client WEB_REMIX, the version NewPipe Extractor determines, the WebView's
YouTube Music cookies): the first page has the mood chips and a few shelves; further shelves need
the `visitorData` of the first response as `X-Goog-Visitor-Id` (without it the continuation
returns an empty page). A chip is the same request with the chip's `params`.

**For you (Home).** `recommend/ForYouRule` (pure Kotlin, unit-tested; its KDoc is the agreed
rule, version 6) and `ForYouRepository`. Seeds are non-music videos of the last 90 days watched
at least half (or 20 minutes), liked or saved, weighted by how much was played and how recently.
Candidates: new uploads from subscriptions (RSS); the seeds' related lists (the player page hands
over the list of every video it plays; each refresh fetches at most 12 more with `RelatedLists`,
one light InnerTube request each, NewPipe as the fallback); related lists of the 4 best related
videos; uploads of often-watched channels without a subscription and of "neighbour" channels (in
2 or more seeds' lists, never watched; RSS); results of the 2 latest searches; and this week's
videos for the 2 strongest topics (`RelatedLists.searchThisWeek`). Relevance is a personalized
PageRank walk over what YouTube relates (`RecGraph`); the score adds the sources' terms,
popularity and the channel's score minus its (softened) dislikes, and videos shown in earlier
lists without being opened are discounted (x 0.6 per list, 3 days). Up to 4 subscription uploads
of the last 48 hours come first. Seeds are grouped into interests, each with a share of the
places, and `RecOrder` fills the places in the pattern `OOSNOSNOSNOS` (every third a
subscription upload, 1 in 4 a channel new to you), within a kind in a random order weighted by
e^(score / 0.35), at most 2 per channel in 20. Once 30 shown picks can be judged, the order comes
from a Bayesian logistic regression learned from what was opened and watched (`RecRanker`,
`RecLearner`; the rule is its prior, Thompson sampling), using what `RecLog` recorded. Home shows
30, then 20 more as you scroll, and asks the repository for more lists at the end. A new list is
made when Home shows and the list is older than 4 h, or older than 45 min with a video watched
halfway since, or on pull-down. Starred channels are a preference (`starredChannels`, long-press
in the Subscriptions tab).

**Background play.**
1. A state of `playing=true` makes the ViewModel call `BackgroundPlaybackService.update(...)`
   (`startForegroundService` the first time).
2. When the app is hidden, `KeepAliveWebView` and the visibility overrides in `shield.js` keep
   playback going; player responses are marked backgroundable, so YouTube's player does not pause
   itself in PiP. Between two videos of autoplay the notification stays "playing" for up to 30 s
   (`holdThroughAutoplayGap`), so Android keeps the service in the foreground.
3. Notification and lock-screen buttons go to the service, then to `PlaybackCommands`, then to
   `BrowserController`, then to `__streamShield.play()/pause()`.
4. The page reports the new state, which updates the notification.

**Picture-in-picture.**
1. The activity enters PiP (auto-enter, Home, or the button).
2. `isInPipMode=true` hides the Compose chrome and pushes `pip:true`, which applies the
   full-window player CSS.
3. On exit, the CSS is removed and `nudgeLayout()` fires several `resize` events so YouTube
   re-sizes the player. This fixes a cropped player after PiP.
4. Closing the PiP window (rather than expanding it) pauses the video: Android 17 stops the
   activity before PiP ends, so `MainActivity` takes "PiP ended while the lifecycle is
   `CREATED`" as a closed window (the `onStop` path stays for the other order).

**Fullscreen.** YouTube's fullscreen button calls `requestFullscreen`. WebView then calls
`onShowCustomView`, and the controller shows that view over everything in a
`FullscreenDragLayout`; landscape videos turn the screen sideways. Back, YouTube's exit button or
a swipe down on the video leaves full screen (`onHideCustomView`).

**Upright full screen** (as in the YouTube app: a swipe down that starts below the video): the
page approves the touch (`onUprightCandidate`), `PlayerDragLayout` takes the swipe, and
`UprightTransition` slides the page down on a black curtain; past 30 % or on a flick the video
settles in the middle. Full screen needs a tap's user activation, so the app arms the page
(`armUprightFullscreen`) and sends it a tap, on which the page presses YouTube's own full-screen
button. The screen stays as the phone is held. A still of the video (`StillCover`, PixelCopy)
covers the first full-screen frames until the page reports `onFullscreenLaidOut`; leaving plays
the move backwards from a still. These moves are clocked by frames drawn, not by time.

**Ask about this video** (optional, off by default). With Settings → Ask on, the page shows a ✦
after Share on regular m.youtube.com video pages (not Shorts, streams that are live now, or
YouTube Music). A tap (`onAsk`) opens `AskSheet` below the playing video and calls
`AskController.open`; without a saved key the sheet points to Settings → Ask. The player page is
asked for the captions (`askTranscript` → `onAskTranscript`): it uses captions the player already
loaded, or has YouTube's player load the track in the original sound's language
(`pickCaptionTrack`; auto-dubbed videos have one automatic track per dub), and puts YouTube's
saved caption choice back as it was. The lightest free model writes three questions about the
video. Each question is answered by the strongest free model that is not busy (`ModelCatalog`;
the next model is asked on a busy answer or a refusal), streamed, with the captions as timed
lines or, without captions, Gemini watching the video from its YouTube address. Times in answers
jump the video (`seekRequests` → `BrowserController.seekTo`). Answers are in the Settings language
(English by default) unless the user asks for another in the chat. Conversations stay in memory;
only the key, the chosen models and their recent results, and the last answers' trace are stored
(`GeminiKeyStore`).

## Architectural invariants

- Exactly two WebViews per activity (player page and browse page), created in
  `MainActivity.onCreate` and destroyed in `onDestroy`. Never create WebViews inside composables;
  composables host the controllers' instances with `AndroidView` (the factory detaches the view
  from any previous host).
- `shield.js` must stay idempotent and must not throw at document start: `document.head` and even
  `document.documentElement` may not exist yet.
- Native code talks to the page only through `window.__streamShield.*`; the page talks to native
  code only through `StreamShieldBridge`. Keep both surfaces small and update both sides (and
  both controllers) together.
- One player at a time: `playbackSource` decides whether the web player or the offline player
  owns the mini-player, notification and media buttons.
- Hot paths stay cheap. That means `shouldInterceptRequest`, the bridge callbacks and anything in
  `shield.js` that runs per mutation, per request or per `timeupdate`. Do not add document-wide
  `MutationObserver`s or fast `setInterval`s, and do not write to disk per event.
- Counters count events once: one ad prevented, or one request blocked.
- Ask sends nothing while it is off. The Gemini key goes only in a request header, never in an
  address, a log or a backup (`gemini_key.xml` is excluded in `res/xml/backup_rules.xml` and
  `data_extraction_rules.xml`).
- Titles of what the lists showed (`RecTitleLog`) stay in `noBackupFilesDir`, out of logcat and
  out of the app's backup file.
- Nothing about the library leaves the phone unencrypted: sync sends only sealed batches. The
  sync secret, auth token and keys are never logged or put in a message; only test builds
  (`-PwebviewDebug=true`) log the QR codes the app shows.

## Testing

- `app/src/test/.../ExampleRobolectricTest.kt` covers the request filter, SponsorBlock parsing,
  config JSON, URL/format helpers, the user-agent rewrite, PiP aspect-ratio clamping, and Ask's
  language and the still-watching time in backups.
- `data/SubscriptionFeedTest.kt` (kinds, which feeds a refresh asks, gone channels, the feed's
  limit), `data/GoneRuleTest.kt`, `data/UploadAlertsTest.kt` (rule, check, worker, job),
  `ui/SubscriptionsChipsTest.kt` and `ui/UploadAlertsSettingsTest.kt`. The `imports/` tests make
  their own files (`ImportFixtures`, with real-schema NewPipe databases from
  `src/test/resources/import/`).
- `app/src/test/.../data/LibraryTest.kt` covers the database migrations, library round trips, the
  RSS and Takeout parsers and page classification; `download/SmartRuleTest.kt` and
  `recommend/ForYouRuleTest.kt` cover the two reviewed rules, `recommend/MusicForYouRuleTest.kt`
  the music rule, `offline/FallbackRuleTest.kt` the switch to downloaded songs,
  `recommend/HomeChipRuleTest.kt` Home's chips and `recommend/YouTubeDestinationsTest.kt` reading
  YouTube's topic pages, `data/ResumeRuleTest.kt` where opened videos continue,
  `data/SleepRuleTest.kt` the sleep timer and "Still watching?", `data/ShareLinkRuleTest.kt`
  shared links.
- Recommendations: `recommend/RecGraphTest.kt` (the walk, interests, the order of places),
  `RecRankerTest.kt` (the learned ranking), `RelatedListsTest.kt` (light related lists, radios,
  Related pages, the shown/opened log), `RecTitleLogTest.kt`, `DislikeCountsTest.kt`,
  `MusicShelvesTest.kt`, `YouTubeMusicHomeTest.kt` (Explore pages) and `ChannelAvatarsTest.kt`.
- `ai/AskTest.kt` (prompts, language, follow-ups, suggestions, answer times, the ✦ path equal to
  shield.js's, streaming with the key in a header) and `ai/ModelCatalogTest.kt` (reading the
  pricing page, model order); `browser/PageLoadRetryTest.kt` and
  `browser/YouTubePageThemeTest.kt`; `ui/SettingsScreenTest.kt` and `ui/YouTabTest.kt` (Compose
  under Robolectric: Settings rows and Diagnostics, the You tab and its gear).
- Library sync: `sync/SyncCryptoTest`, `SyncMergeTest` and `SyncCodecTest` load
  `sync/test-vectors.json`; `SyncStorageTest` (tables, recorder, backups), `SyncEngineTest` (two
  or three devices against `FakePostBox`, SPEC 5 in memory), `SyncControllerTest` (scanned codes,
  the invitation, when the app syncs), `SyncScheduleRuleTest`, `SyncWorkerTest`;
  `ui/SyncSettingsTest.kt` (the Sync card) and `ui/SyncQrTest.kt` (the QR codes read back).
- `tools/shield-js-test/shield.test.mjs` runs `shield.js` in headless Chromium against mock
  YouTube pages. It covers pruning and the backgroundable mark, the ad fallback, the 17 s timer
  rule, the idle-callback cap (against a stand-in for the WebView's missing idle time),
  background-play events, speed, SponsorBlock, PiP layout, page routing, the heartbeat and page
  tidying only when seen, the cream/black page backgrounds and the native-feel stylesheet,
  play/pause tap fixes, Subscribe and Like / Dislike buttons, feed previews left muted, muted
  starts, autoplay while hidden, opening videos and songs inside the loaded page,
  `startWhenReady`, the reported related lists and YouTube Music queues, the first-frame report,
  pull-down gestures and the upright full-screen swipe, the browse-page fade, holding the page
  silent, resuming after a reload, the Ask button and caption reading, and parse overhead. It
  cannot catch YouTube changing its markup or JSON shape, so verify on a device after YouTube
  updates.

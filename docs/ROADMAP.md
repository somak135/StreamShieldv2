# Roadmap: closer to the YouTube app's fluid feel

Written 2026-12-20 after the owner described the app as "very browser-like, rough, stuttering"
next to the YouTube Android app. These are proposals, ordered by cost, not decisions. Each larger
step needs the owner's go-ahead. Current state and open problems: [HANDOFF.md](HANDOFF.md).

## Why it feels like a browser

1. The search results, channel and playlist pages, and the player are YouTube's mobile website
   (`m.youtube.com`) in WebViews. Scrolling, layout shifts, tap handling and page swaps are the
   web page's, not Android's.
2. Every video opened from the app's own lists (Home, Subs, search, History) reloads that website
   (`BrowserController.load` → `loadUrl`). YouTube restarts its whole web app each time. Videos
   tapped inside the page don't reload, and the owner reports those are never slow.
3. The app runs as a **debug build** (AI Studio and CI build `assembleDebug`). Google's Compose
   performance guidance says debug mode carries a performance cost and recommends checking
   performance in release mode with R8 enabled. This affects every screen the app draws itself (Home, Music, Subs,
   Library). The gain on this app has not been measured.
4. At start the app does its own network and CPU work (For you and Subs refresh, YouTube Music
   home, about 36 thumbnails downloaded ahead, the player page warm-up) while the first video's
   page loads.

## How to measure (do this first on the PC)

Measure on the owner's phone, before and after each change:

| What | How |
|---|---|
| Janky frames while scrolling Home / Music | `adb shell dumpsys gfxinfo com.aistudio.streamshield.vytkzp reset`, scroll for 10 s, `adb shell dumpsys gfxinfo com.aistudio.streamshield.vytkzp` (janky frames %, 90th/99th percentile) |
| Cold start to Home drawn | `adb shell am start -W -n com.aistudio.streamshield.vytkzp/com.example.MainActivity` (TotalTime), after `adb shell am force-stop …` |
| Tap → video plays, controls, list | Settings → Diagnostics (see HANDOFF 4.1) |
| Where the page's time goes | Chrome → `chrome://inspect` → the app's WebView → Performance panel recording of a video page load |
| Whole-system view | Android Studio Profiler or a Perfetto trace |

Confirm the activity class name with `adb shell cmd package resolve-activity` before using it.

## Tier 1: cheap, low risk (days)

1. **Optimized build without changing the key.**
   - Add a build type (for example `fast`, via `initWith(debug)`) with `isDebuggable = false` and
     R8 (`isMinifyEnabled = true`), signed with the same debug signing config. It installs over
     builds signed with the same key.
   - Leave the `debug` build type (and AI Studio's build) as it is. Keep `signingConfigs`
     unchanged.
   - Risks:
     - R8 can strip classes used by reflection: NewPipe Extractor (Rhino, jsoup), Room,
       WorkManager, Media3. That needs keep rules and a full test pass.
     - WebView debugging is tied to `BuildConfig.DEBUG`, so `chrome://inspect` won't work on this
       build.
   - Later: an app-specific **Baseline Profile** (Macrobenchmark module). Per Google's guidance,
     it precompiles the code of the main user journeys; Compose ships a default one, and an
     app-specific one is recommended.
2. **Make YouTube's pages feel less like a browser.**
   - CSS: no tap highlight (`-webkit-tap-highlight-color`), no text selection or long-press
     callouts (`user-select`, `-webkit-touch-callout`), hidden scrollbars, no pinch zoom (viewport
     / `touch-action`).
   - WebView settings: no overscroll glow (`overScrollMode`).
   - For the player WebView, consider `WebSettings.setOffscreenPreRaster(true)` (less blank area
     while scrolling, more memory) and `WebView.setRendererPriorityPolicy(...)`. Check both against
     the current Android documentation before relying on them.
3. **Calm start-up.** While a video page is loading, hold the app's own refreshes and thumbnail
   prefetch: until "Playback started" plus a few seconds, or at most about 8 s.
4. **Start sooner.** Begin loading on finger-down instead of on tap release. That gains roughly
   0.1–0.2 s per tap (an estimate). Consider starting the player-page warm-up right at launch
   instead of after 4 s, if the measurements show it helps.

## Tier 2: open videos inside the already-loaded YouTube page (medium)

When the player WebView already holds a running m.youtube.com page, open the next video through
YouTube's own in-page navigation instead of `loadUrl`, as a tapped related video does. Fall back to
`loadUrl` otherwise.

- **Mechanism.** It has to be verified on the live site with `chrome://inspect`. Candidates:
  clicking a synthetic `<a href="/watch?v=…">` that YouTube's router intercepts, or YouTube's
  internal navigation. Neither is checked yet.
- **Touches:**
  - resume (`t=` from `ResumeRule`);
  - Back (`BrowserController.sessionStartIndex`);
  - the opening cover (`pendingVideo`);
  - autoplay and the music queue;
  - the diagnostics' page-load timing (`diag.fresh` in `shield.js`);
  - muted autoplay handling.
- **Expected gain.** It removes the reload that HANDOFF 4.1 points at. The size of the gain is
  unknown until measured.

## Tier 3: the app's own browse screens (larger)

Draw search results, channel pages (tabs: videos, shorts, playlists) and playlists as Compose
screens from NewPipe Extractor. The app already uses NewPipe for search suggestions, the Home chips
and "For you". The player stays YouTube's page.

- **Gains:**
  - native scrolling and instant Back;
  - one design language;
  - a shared-element transition from the tapped thumbnail into the player (Compose
    `SharedTransitionLayout`; check that the Compose version in use has it);
  - no web page per browse step.
- **Costs:**
  - rebuild the search filters, channel tabs and pagination;
  - Subscribe buttons become native (the app already keeps subscriptions);
  - keep "Open YouTube's page" as a fallback.
- **NewPipe pieces.** Search, channel and channel-tab info, playlist info, and related items in
  stream info. Verify the API of the pinned commit before designing.

## Tier 4: the app's own player (largest, risky)

Play videos with Media3 ExoPlayer from NewPipe's stream URLs, as downloads already do, with
YouTube's page as the fallback when extraction fails.

- **Gains.** This is the closest to the real app:
  - instant start, with stream data fetched ahead for the visible list;
  - double-tap seek;
  - dragging the player down into the mini-player;
  - native picture-in-picture and background play (the media session already exists);
  - title, description and related videos drawn by the app;
  - no ads to remove.
- **YouTube Music.** The same path could take over: the offline player and the up-next cache
  already play songs natively.
- **Risk: YouTube's new streaming method and its verification tokens ("SABR", "PO tokens").**
  - NewPipe issue #13320 reports playback stuck at 360p MP4 "(SABR enforcement)". In our stored
    copy from 2026-09-27 a maintainer had started work on the extractor side; no fixed version
    was named.
  - PipePipe (a NewPipe fork) had 1–2 s waits with "SABR PO token was rejected" and shipped a fix
    in 5.6.0-beta1 on 2026-11-12.
  - The app pins NewPipe Extractor at its 2026-10-21 commit, so how well native playback works
    today is unknown. Expect ongoing extractor updates.
- **Quick feasibility test.** Download a normal video in the app.
  - A full range of qualities that also plays: native playback has a chance.
  - Only 360p, or the download fails: wait for NewPipe to catch up.
- **Shape.** Native first, with the web player as fallback, behind a setting while it matures.

## Suggested order

1. Measure the baseline, then tier 1, steps 1–3.
2. Use the slow-start diagnostics to choose between tier 2 and tier 3.
3. Run tier 4 as an experiment behind a setting, after the feasibility test.

## Sources

- [Android Developers: Compose performance](https://developer.android.com/develop/ui/compose/performance)
  (debug vs release, R8, Baseline Profiles).
- [NewPipe issue #13320](https://github.com/TeamNewPipe/NewPipe/issues/13320) (360p only, SABR
  enforcement).
- [PipePipe issue #3118](https://github.com/InfinityLoop1308/PipePipe/issues/3118) (SABR PO token
  rejected; fixed in 5.6.0-beta1).

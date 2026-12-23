# Roadmap: closer to the YouTube app's fluid feel

Written 2026-12-20 after the owner described the app as "very browser-like, rough, stuttering"
next to the YouTube Android app; status updated 2026-12-22. Each larger step needs the owner's
go-ahead. Current state and open problems: [HANDOFF.md](HANDOFF.md).

## Status (2026-12-22)

| Step | Status |
|---|---|
| Tier 1: optimized build, page feel, early connection | Done 2026-12-21. GitHub builds the optimized `fast` APK and the phone runs it. Baseline Profile not done. |
| Tier 2: open videos inside the loaded page | Done: YouTube videos (2026-12-21), YouTube Music songs (2026-12-22). Shorts, and a YouTube video while YouTube Music is loaded (or the reverse), still load the page. |
| Tier 3: the app's own browse screens | Not started for YouTube. The Music tab's Explore is native (2026-12-21). |
| Tier 4: the app's own player | Not now (owner, 2026-12-21 and 12-22). |
| AI for recommendations | Shelved by the owner, 2026-12-22 (below). |
| iPhone version | Decided against, 2026-12-21 (below). |

Beyond the tiers, the same push brought the native pull-down, a live floating mini-player,
upright full screen by swiping below the video, sizes and motion measured from the YouTube apps,
⋮ menus as sheets and a Theme setting ([CHANGELOG.md](../CHANGELOG.md)).

## Why it feels like a browser

Background from 2026-12-20. Points 2–4 have been dealt with: a video opened while a YouTube
page is loaded opens inside it instead of reloading (tier 2), GitHub builds the optimized APK
(tier 1), and the start-up work turned out not to be in the way (tier 1, step 3). Point 1 stands:
search, channel and playlist pages (tier 3) and the player (tier 4) are still YouTube's website.

1. The search results, channel and playlist pages, and the player are YouTube's mobile website
   (`m.youtube.com`) in WebViews. Scrolling, layout shifts, tap handling and page swaps are the
   web page's, not Android's.
2. Every video opened from the app's own lists (Home, Subs, search, History) reloads that website
   (`BrowserController.load` → `loadUrl`). YouTube restarts its whole web app each time. Videos
   tapped inside the page don't reload, and the owner reports those are never slow.
3. The app ran as a **debug build** (AI Studio and CI built `assembleDebug`; CI builds the optimized
   `fast` build since 2026-12-21, see tier 1). Google's Compose
   performance guidance says debug mode carries a performance cost and recommends checking
   performance in release mode with R8 enabled. This affects every screen the app draws itself (Home, Music, Subs,
   Library). The gain on this app has not been measured.
4. At start the app does its own network and CPU work (For you and Subs refresh, YouTube Music
   home, about 36 thumbnails downloaded ahead, the player page warm-up) while the first video's
   page loads.

## How to measure

Measure on the emulator, before and after each change (cold-boot it first: AGENTS, "Measuring
on the emulator"). The owner's phone takes read-only commands only (no `am force-stop`, no
installs), so there the tool is Settings → Diagnostics. `chrome://inspect` works on a `debug`
build or a `fast` build made with `-PwebviewDebug=true` (both `versionCode 1`, so emulator only).

| What | How |
|---|---|
| Janky frames while scrolling Home / Music | `adb shell dumpsys gfxinfo com.aistudio.streamshield.vytkzp reset`, scroll for 10 s, `adb shell dumpsys gfxinfo com.aistudio.streamshield.vytkzp` (janky frames %, 90th/99th percentile) |
| Cold start to Home drawn | `adb shell am start -W -n com.aistudio.streamshield.vytkzp/com.example.MainActivity` (TotalTime), after `adb shell am force-stop …` |
| Tap → video plays, controls, list | Settings → Diagnostics: "Video data", "Playing", and for a page loaded from scratch (not a video opened inside the loaded page) "Scripts ready", "Controls ready", "Title and list", "Tap to page start" |
| Where the page's time goes | Chrome → `chrome://inspect` → the app's WebView → Performance panel recording of a video page load |
| Whole-system view | Android Studio Profiler or a Perfetto trace |

Confirm the activity class name with `adb shell cmd package resolve-activity` before using it.

## Tier 1: cheap, low risk (days)

**Status: done** (2026-12-21, measured on the emulator; merged into `main`, and the phone has run
the `fast` build from GitHub since that evening):

- Step 1, optimized build: the `fast` build type (see [DEVELOPMENT.md](DEVELOPMENT.md), Build
  types). Cold start 0.73–1.0 s instead of 1.3–1.5 s, memory with a video playing 164 MB instead
  of 273 MB, APK 4.5 MB instead of 26 MB; janky frames scrolling Home's topic lists 4.0–5.9%
  instead of 5.6–6.5% (the emulator's floor is ~5%; a phone should show more). The Baseline
  Profile is not done.
- Step 2, page feel: done, except the two WebView settings. `setRendererPriorityPolicy`: the
  documentation says WebView already binds its renderer at the highest priority by default, and
  both WebViews share one renderer. `setOffscreenPreRaster`: meant for an off-screen WebView about
  to be animated on screen; the player page is always on screen (covered, or sliding), so it
  would only cost memory.
- Step 3, calm start-up: measured, not needed. A video opened ~4 s after start lost 0.55–1.0 s
  to the TLS handshake and certificate check of its first connection; YouTube's server answered
  in ~0.1 s early and late alike, so the app's start-up downloads were not in the way. Instead,
  `BrowserController.preconnect` opens the connections from the empty player page when the app
  shows. A/B on a freshly booted emulator, a fixed video opened ~4 s after start, 4 runs each:
  first answer 0.08–0.15 s instead of 0.63–0.81 s, playing at 1.08–1.76 s (median 1.53)
  instead of 1.69–2.15 s (1.99), title and list at 1.81–2.67 s (2.20) instead of 2.42–2.81 s
  (2.73). Opened 9 s after start (after the warm-up) both builds play at ~1.1–1.4 s. The same A/B
  showed that step 2's stylesheet costs nothing measurable.
- Step 4, finger-down: dropped (under 0.1 s for a tap; a press that starts a scroll would load
  videos). The warm-up stays at 4 s: the preconnect covers the connection, which was the cost.

The proposals these steps came from are in this file's history (before 2026-12-22).

## Tier 2: open videos inside the already-loaded YouTube page (medium)

**Status: done** for YouTube (2026-12-21, `d32371f`; AGENTS, "Opening a video without a reload")
and for YouTube Music (2026-12-22, `e4df743`; AGENTS, "YouTube Music songs open inside the loaded
page too"). Mechanism: a click on a temporary `/watch?v=…` link (YouTube) or YouTube Music's own
`yt-navigate` event, with a fallback to a load after 1.5 s. YouTube, a video opened while a video
page is loaded: playing 0.71–0.97 s after the tap instead of 1.08–1.37 s, title 0.84–0.90 s
instead of 1.74–2.17 s. YouTube Music on Wi-Fi: playing after 1.1–1.3 s instead of 2.1–2.5 s.
Checked on the emulator: resume (`&t=` honoured), the same video again (expands, no reload),
Back, autoplay with the screen off, the placeholder hand-over (no black frames). Not in place:
Shorts, a page without YouTube's app loaded yet (the first seconds after start), the first video
after a theme change, and a YouTube video while YouTube Music is loaded (or the reverse).

## Tier 3: the app's own browse screens (larger)

**Status (2026-12-22): not started for YouTube, and not scheduled.** The Music tab's Explore
pages are native (2026-12-21; AGENTS, "Music tab Explore"), read from YouTube Music's own data
rather than NewPipe.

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

**Status: not now** (owner, 2026-12-21). On 2026-12-22, for weak mobile data (HANDOFF 4.3), the
owner chose song switching inside the loaded page over a native music player. Downsides discussed
then: NewPipe breaking when YouTube changes, rebuilding the queue, lyrics and related lists,
loudness normalisation, expiring stream addresses, two players to keep in step, and testing
that only a phone can do. Gains: battery (HANDOFF 4.4: on the emulator the app's own player used
7% of a core for a downloaded video, the web player about 75%) and very slow networks.

Play videos with Media3 ExoPlayer from NewPipe's stream URLs, as downloads already do, with
YouTube's page as the fallback when extraction fails.

- **Gains.** This is the closest to the real app:
  - instant start, with stream data fetched ahead for the visible list;
  - native picture-in-picture and background play (the media session already exists);
  - title, description and related videos drawn by the app;
  - no ads to remove;
  - less battery and CPU with a video on screen (HANDOFF 4.4).

  Dragging the player down into the mini-player is native already (2026-12-21), and YouTube's
  player has double-tap seek.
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

## What next

Nothing is scheduled (2026-12-22: the owner finds the app in a good spot). Open checks on the
phone are in HANDOFF section 3. Candidates, for the owner to pick: the smaller ideas below,
tier 3 for search, channel and playlist pages, and tier 4 later, after the feasibility test.

## AI for recommendations (shelved 2026-12-22)

Planned 2026-12-22 and shelved by the owner the same day ("we may pick that idea up later"). Do
not start it unless the owner brings it up.

- Step 0, done and kept (owner's choice): `RecTitleLog` keeps the title and channel or artist of
  each pick the lists showed, on the phone only (`noBackupFilesDir`, 90 days, cleared with the
  watch history), so a later step can be tested on past outcomes. Nothing reads it.
- Step 1: a word-match signal from those titles, run in shadow (logged, not used) against what
  was actually watched.
- Step 2: an on-phone embedding model (about 165 MB, EmbeddingGemma-sized, behind its own
  switch), also tested in shadow before it may change the order.
- Perhaps later: occasional Gemini queries. Nothing from the viewing goes to Gemini today.

Softer dislikes came out of the same study; they are a rule change, not AI, and stay.

## Decided against

- **An iPhone version** (2026-12-21): outside the EU an iPhone installs apps only from the App
  Store, through TestFlight, or with a developer's own signing that runs out (after 7 days with
  a free Apple account, a year with a paid one); none suits a personal app.

## Smaller ideas, not done

- YouTube hides its bottom bar while scrolling down (Home's top bar already does); the
  Subscriptions tab's top bar could hide too.
- YouTube Music's "Play all" on shelves; YouTube's short dates ("16y ago"); several channel
  pictures on collaboration videos.
- An app-specific Baseline Profile (needs a Macrobenchmark module; tier 1).
- The speed check of HANDOFF 4.2.
- For bad networks, what the YouTube apps do (AGENTS, "A page load that fails on the network is
  tried again"): a media cache, the next song fetched ahead.
- A first version tag (for example `v2.0.0`) for a permanent release next to `latest`
  ([DEVELOPMENT.md](DEVELOPMENT.md), "Continuous integration and releases").

## Sources

- [Android Developers: Compose performance](https://developer.android.com/develop/ui/compose/performance)
  (debug vs release, R8, Baseline Profiles).
- [NewPipe issue #13320](https://github.com/TeamNewPipe/NewPipe/issues/13320) (360p only, SABR
  enforcement).
- [PipePipe issue #3118](https://github.com/InfinityLoop1308/PipePipe/issues/3118) (SABR PO token
  rejected; fixed in 5.6.0-beta1).

# Handoff: state of the fork, December 2026

Where the fork [somak135/StreamShieldv2](https://github.com/somak135/StreamShieldv2) stands on
2026-12-20, written at the end of the Google AI Studio sessions (October–December 2026) for the
next phase on a Windows PC with Android Studio. Read [ARCHITECTURE.md](../ARCHITECTURE.md) and
[AGENTS.md](../AGENTS.md) for how the app works; this file is about status, open problems and how
to continue. The plan for a smoother, more app-like experience is in [ROADMAP.md](ROADMAP.md); the
prompt for the PC session is in [PC_SESSION_PROMPT.md](PC_SESSION_PROMPT.md).

## 1. Identity, keys and install channels

| | |
|---|---|
| Fork | `somak135/StreamShieldv2` (branch `main`), forked from the roommate's StreamShield |
| Application id | `com.aistudio.streamshield.vytkzp` (keep it; `app/build.gradle.kts`) |
| Kotlin namespace | `com.example` |
| minSdk / targetSdk | 24 / 36 (compileSdk 36.1) |
| NewPipe Extractor | JitPack commit `e8f89145…` (the one NewPipe used on 2026-10-21) |

**Signing keys.** Android installs an update only over an app signed with the same key. There are
two keys in play:

1. **AI Studio's own key.** Every install on the owner's phone so far came from AI Studio over USB
   and is signed with it. As far as we found, AI Studio does not export this key (not in its zip
   export), so nothing built elsewhere installs over the phone's current app.
2. **The shared debug key** `debug.keystore` (alias `androiddebugkey`, passwords `android`),
   created 2026-10-24, certificate SHA-256
   `CA:5B:D1:DC:4C:F8:05:F1:1F:A4:C1:6A:E1:F9:8A:07:E8:4B:9C:EF:AE:B7:94:14:F1:4F:33:C6:83:B6:C0:86`.
   The owner has the file (and its base64 text, `DEBUG_KEYSTORE_BASE64.txt`). The GitHub secret
   `DEBUG_KEYSTORE_BASE64` was set from it, so GitHub's APKs are signed with it (CI run #7 printed
   no "secret not set" warning; check a release APK with `apksigner verify --print-certs` to be
   sure). Never commit it; it is git-ignored.

`signingConfigs` in `app/build.gradle.kts` must stay as they are (AI Studio needs them).

Consequences for the PC:

- Builds from Android Studio signed with the shared key install over GitHub builds, **not** over
  the phone's AI Studio install.
- To move the phone to PC/GitHub builds: Settings → export a backup, uninstall, install the new
  build, import the backup. After that, AI Studio installs no longer install over it.
- While iterating, a side-by-side debug build with its own id (for example an
  `applicationIdSuffix ".dev"` on a separate build type) would avoid touching the phone's main
  install. That is a build-configuration change: ask the owner first.

**Install channels.**

| Channel | How | Key |
|---|---|---|
| AI Studio | upload changed files as a zip in the code view, Save (it rebuilds), **Install** over USB | AI Studio's |
| GitHub | owner replaces the files from the zip and pushes; Actions builds, runs unit tests and replaces the `latest` pre-release | shared |
| PC (new) | Android Studio / Gradle `installDebug`, `adb` | shared (if restored) or a new one |

**GitHub today.** `main` is at `3b17899` ("resume logic"): the "videos continue where you stopped"
update, plus a stray old `MERGING.md` (harmless; it survives because files are replaced, not
deleted). Actions run #7 passed and the `latest` release was built from it. Everything below in
section 2 since that update is in this push.

**The owner's phone** runs an AI Studio build from around 2026-11-17/23 (search suggestions, sleep
timer). The ⋮-menu fix and the new diagnostics are not on it yet.

## 2. What changed in the last AI Studio sessions

Details in [CHANGELOG.md](../CHANGELOG.md). Newest first:

1. **Diagnostics for slow video pages** (2026-12-20): Settings → Diagnostics shows when YouTube's
   page was ready after a video page load (section 4.1).
2. **YouTube's top-right ⋮ menu** (2026-12-20): it closed as soon as it opened, because the rule that
   closes YouTube's "use the app" prompts took it for one (it has an "Open App" item). It now stays
   open and its "Open App" item is **Share**: Android's share sheet with the page's link as
   `https://www.youtube.com/…` (only `v`, `list`, `search_query`, `sp` kept;
   `data/ShareLinkRule.kt`). The menu is closed by going back (m.youtube.com opens menus as a
   `#…` history entry) or Escape, then its backdrop.
3. **Search suggestions** (YouTube's; YouTube Music's own in the Music tab), **faster first open**
   (YouTube Music shelves kept in `ytm_home.json`, first thumbnails downloaded ahead, the player
   page warmed up 4 s after start), **sleep timer** and **"Still watching?"** (45 min without a
   touch while playing; `data/SleepRule.kt`).
4. **Resume everywhere** (`data/ResumeRule.kt`), **Home chips and Explore**
   (`recommend/HomeChipRule.kt`, `YouTubeDestinations.kt`), **offline fallback and up-next cache**
   for YouTube Music (`offline/FallbackRule.kt`, `UpNextCache.kt`).

## 3. Verified vs untested

Verified in AI Studio's emulator (its network always gets YouTube's "confirm you're not a bot"
check, so nothing there can actually play):

- Builds compile; the app starts.
- ⋮ → Share on a channel page (`https://www.youtube.com/@veritasium`) and a search page
  (`…/results?search_query=veritasium`). The menu opens again afterwards.
- Search suggestions (Home: "lofi"; Music: "tayl").
- Sleep timer banner from Settings; the warm-up loading `m.youtube.com/feed/library` after 4 s.
- Home chips, Explore pages, topic chips.
- Diagnostics: "YouTube's scripts ready", "Player controls built", "Title / list under the video",
  "From the tap to the page's start", "App open for" filled in for a video opened from search.

Tests:

- 209 `shield.js` tests pass (`tools/shield-js-test/shield.test.mjs`; 202 before the idle-callback
  cap, 2026-12-20).
- 83 JVM/Robolectric unit tests in `app/src/test`: all passed on the PC on 2026-12-20
  (`gradlew testDebugUnitTest`), including `ShareLinkRuleTest`.

**Not tested on a phone yet:**

- Playback-dependent features: resume positions, sleep timer at the end of a video, the
  "Still watching?" prompt after 45 min, the offline switch for YouTube Music, fast start's real
  effect, YouTube Music shelves restored after a restart.
- ⋮ → Share on playlist pages and on the video page's own top bar.
- Whether m.youtube.com shows its own "Continue watching?" prompt inside the app.

## 4. Open problems

### 4.1 Slow start of a video page opened from the app (main issue)

**Symptom (owner, 2026-12-20).** A video opened from the app's own lists (Home, Subs, search,
History), most often right after starting the app, plays at the top with picture and sound. For
about 5 s there are no controls, tapping the video pauses it, and nothing shows below it. Videos
tapped inside the player page (the list under a video) never do this.

**Status (2026-12-20, PC): cause found, fixed in `shield.js`; verified on the emulator, not yet on
the phone.**

- **Cause.** YouTube's page scheduler (`scheduler.js`) finishes a loaded watch page (player
  controls, title, the list under the video) through `requestIdleCallback` with a 3000 ms
  timeout. In the app's WebView a YouTube page whose loading spinner (`ytm-app > div.spinner`,
  an infinite CSS animation) is turning gets **no idle time**: in a DevTools trace every
  `FireIdleCallback` had `allotted 0`, `timedOut`. Two of those steps run one after the other, so
  the video played alone for 2 × 3 s. During the wait the renderer's main thread was mostly idle
  (76–286 ms of work per second) and nothing was downloading.
- **Not the cause:** the ad shield (equally slow with Ad blocking off), the network, the app's
  start-up work (a warm open with nothing else running was the slowest case), the app's cover.
- **Controls.** Desktop Chromium with Pixel 7 emulation, same network, with and without
  `shield.js`: title and list ~0.1 s after playback starts. A trivial page in the same WebView,
  even with a CSS or rAF animation, gets idle time; on the YouTube page, cancelling its two
  running animations brought idle time back. Why the YouTube page starves completely is not
  known (somewhere in Chromium's scheduler); the fix does not depend on it.
- **Fix.** `shield.js` caps explicit idle-callback timeouts at 200 ms (callbacks without a
  timeout are left alone); tests stand in for the starved WebView.
- **Numbers** (emulator, Android 17, WebView 145, video opened from Library → History; seconds
  after the tap):

  | | playing | title + list | controls |
  |---|---|---|---|
  | cold start, before | 4.37 | 6.09 | 6.29 |
  | cold start, fixed | 2.53 | 3.30 | 3.44 |
  | app running, before | 1.16 | 7.58 | 7.74 |
  | app running, fixed | 1.57 / 1.62 | 2.27 / 2.16 | 2.50 / 2.28 |

  Settings → Diagnostics: "Title / list under the video" 7.6 s before, 2.1 s after. The page
  download itself varies (first byte 0.1–1.2 s, the HTML up to 3 s on a cold start); in-page
  navigation (ROADMAP tier 2) would still save that part.
- **Checked with the fix:** autoplay to the next video with the screen off, background play,
  PiP, YouTube Music playback. The cap fires ~0.4 times a second during playback.
- **Still to do:** confirm on the phone (Diagnostics after a slow open).

**What is known (from the code).**

- Every video opened from the app's lists is a full page load:
  `StreamShieldViewModel.openInPlayer` → `openUrlRequests` → `BrowserController.load` →
  `webView.loadUrl`. A video tapped inside the page is YouTube's own in-page navigation, with no
  reload.
- The app's own cover over a video being opened (`VideoPlaceholder` in `BrowserScreen.kt`,
  thumbnail + spinner, at most `PENDING_MAX_MS` = 5 s) is **not** the cause. The owner sees the
  real video moving.
- Right after start, the app also refreshes For you and Subs, loads YouTube Music's home, downloads
  about 36 thumbnails ahead, and loads `feed/library` into the player page 4 s after start
  (warm-up).

**Hypotheses (before the PC measurements; see Status above: 1 is closest, 2 was ruled out, 3 in
a different form: YouTube waits for idle time, not for a refused request).**

1. YouTube's core player is already running while the rest of its web app (controls overlay,
   watch-next list) is still starting. A tap that pauses instead of showing controls fits this.
   It is worse when nothing is warm yet.
2. The app's start-up work competes with the page for network and CPU.
3. YouTube waits for something (a refused request, an ad module) before drawing the rest.

**Diagnostics added (not yet run on the phone).** Settings → Diagnostics, for a video page loaded
from the app. Times are from the page's start, like "Video data" and "Playing" (the shorter
labels of the December 2026 Settings pass; the measurements below quote the old ones):

| Line | Meaning |
|---|---|
| Scripts ready (was "YouTube's scripts ready") | `DOMContentLoaded` of the page |
| Controls ready (was "Player controls built") | first time a play/pause button exists in the player (may be before it is visible) |
| Title and list (was "Title / list under the video") | first time the title, metadata or watch-next list is drawn (Shorts: "not seen") |
| Tap to page start (was "From the tap to the page's start") | the app's own delay (tap → `onPageStarted`) |
| App open (at tap) (was "App open for (at the tap)") | how long the app had been running |

Diagnostics keep only the last video, so read them right after the slow one. How to read them:

- Title and list ≈ 5 s while Playing is much earlier: YouTube's page is slow (hypothesis 1).
- Scripts ready also late: its code is still loading.
- A large tap → page time: the app's side.

**Next steps on the PC** (as planned before the measurements).

- Reproduce on the phone and on an emulator that can play. *Emulator: done (Status above).
  Phone: still to do.*
- Record the page load with Chrome DevTools (desktop Chrome → `chrome://inspect`; debug builds
  enable WebView debugging, see `BrowserController`). *Done over raw CDP (`Tracing`); the same
  trace opens in DevTools → Performance → Load profile.*
- Then pick between the fixes in [ROADMAP.md](ROADMAP.md) (tier 1 start-up calm, tier 2 in-page
  navigation). *Neither was needed for the ~5 s; tier 2 would still save the page download.
  Tier 1 was then done on the emulator (2026-12-21, branch `perf/tier1`; ROADMAP, Tier 1
  status): the `fast` build, the page-feel changes and an early connection instead of the calm
  start-up. Still to do: install the `fast` build on the phone and check there.*

### 4.2 Videos playing at 2x while the setting said 1x (2026-11-23, worked around)

**Symptom.** Every video played at 2x while Settings → Playback speed showed 1x. Tapping **1x** in
the speed sheet fixed it. The cause is unknown.

**What the code does.**

- `shield.js` adopts speed changes made in YouTube's own player (`ratechange` while playing,
  > 1.5 s after load) and reports them (`onSpeedChanged`), which changes the app's setting.
- With "Lock speed across videos" off, the app resets the setting to 1x at each new video.
- The app sends its settings to the page only when the settings JSON changes
  (`distinctUntilChanged` in `BrowserController`) and on page load / commit.

The tap's exact effect is not known. Either the stored value was not exactly 1.0 (the badge
rounds to two decimals), or opening the sheet or Settings caused a resend.

**Possible hardening (not done).** Have the page compare the playing video's rate with the app's
setting at each heartbeat and log/correct a mismatch it did not adopt itself.

### 4.3 Smaller items

- While searching, the app's bottom bar shows above the keyboard and covers the last suggestions
  (pre-existing; owner was offered to hide it).
- ⋮ → Share keeps YouTube's "Open App" icon; only the text changes. Menus whose items are not
  buttons or `role="menuitem"` are not recognized (they would close as before).
- A screenshot of YouTube Music's "open app" popup was requested in an earlier session and never
  arrived.
- `MERGING.md` on GitHub is stale; delete it there if wanted.

## 5. Working with the owner

- Make code changes directly, narrate what you do and any errors, and **ask before important
  changes**. Agree on a plan before building larger things, and show previews (screenshots)
  regularly.
- Keep the application id and the `signingConfigs` unchanged. Never commit `debug.keystore` or
  other secrets. Never enter passwords or credentials. Never delete user data permanently; leave
  that to the owner.
- Ask before committing or pushing to GitHub.
- Answers should be technically precise, with uncertainty flagged explicitly.

## 6. AI Studio notes (if it is used again)

- After a session restart, the emulator and **Install** serve an old placeholder APK (a black
  "StreamShieldv2" screen) until a rebuild finishes (about 4–5 min). If the emulator still shows
  it after "Build successful", **reload the browser tab**. Install only once the emulator shows
  the real app.
- The preview pauses after a few minutes without interaction ("App has been paused" / "Device
  session ended"); reloading the tab restarts it.
- "N errors running the code" is usually emulator noise (rendernode, variations seed); check the
  debug panel for `BUILD FAILED` or `e:` lines.
- Saves sometimes add `.build-outputs/app-debug.apk` and `debug.keystore.base64` to the project;
  they are not part of the repository.
- Don't use AI Studio's "Fix" button; it hands the problem to Gemini.

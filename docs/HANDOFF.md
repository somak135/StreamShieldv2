# Handoff: state of the fork, December 2026

Where the fork [somak135/StreamShieldv2](https://github.com/somak135/StreamShieldv2) stands on
2026-12-24, after the first PC phase (Claude Code on a Windows PC with Android Studio and an
emulator, 2026-12-20 to 12-22; before that, Google AI Studio, October–December 2026). Read
[ARCHITECTURE.md](../ARCHITECTURE.md) and [AGENTS.md](../AGENTS.md) for how the app works; this
file is about status, keys, open problems and how to continue. What could come next, and what
was decided against, is in [ROADMAP.md](ROADMAP.md); what changed, in
[CHANGELOG.md](../CHANGELOG.md).

## 1. Identity, keys and install channels

| | |
|---|---|
| Fork | `somak135/StreamShieldv2` (branch `main`), forked from [streamshield-app/StreamShield](https://github.com/streamshield-app/StreamShield) |
| Restore point | tag `before-youtube-feel` = `main` before the PC phase (`f9aedca`) |
| Application id | `com.aistudio.streamshield.vytkzp` (keep it; `app/build.gradle.kts`) |
| Kotlin namespace | `com.example` |
| minSdk / targetSdk | 24 / 36 (compileSdk 36.1) |
| NewPipe Extractor | JitPack commit `e8f89145…` (the one NewPipe used on 2026-10-21) |

**Signing keys.** Android installs an update only over an app signed with the same key. There are
two keys in play:

1. **AI Studio's own key.** AI Studio signs its installs with a key it does not export (not in
   its zip export). The owner's phone ran such a build until 2026-12-21 and no longer does.
2. **The shared debug key** `debug.keystore` (alias `androiddebugkey`, passwords `android`),
   created 2026-10-24, certificate SHA-256
   `CA:5B:D1:DC:4C:F8:05:F1:1F:A4:C1:6A:E1:F9:8A:07:E8:4B:9C:EF:AE:B7:94:14:F1:4F:33:C6:83:B6:C0:86`.
   The owner has the file (and its base64 text, `DEBUG_KEYSTORE_BASE64.txt`). The GitHub secret
   `DEBUG_KEYSTORE_BASE64` was set from it, so GitHub's APKs are signed with it (checked
   2026-12-21: the `latest` APK carries the certificate above). The PC's `debug.keystore` is the
   same key. Never commit it; it is git-ignored.

`signingConfigs` in `app/build.gradle.kts` must stay as they are (AI Studio needs them).

Consequences:

- The owner's phone runs GitHub's `latest` build since 2026-12-21. The AI Studio copy had to be
  uninstalled first (different key); the route given was Settings → export a backup, uninstall,
  install the GitHub build, import the backup. Updates install over it from the download link
  and keep the library.
- AI Studio installs no longer install over the phone's app (different key): don't use AI
  Studio's **Install** on that phone.
- PC builds have `versionCode 1` (CI sets the workflow run number, e.g. 36 for `eba6773`), so Android
  refuses them over a GitHub build as a downgrade. Changes reach the phone through a push to
  `main`; the owner then installs the new `latest`. PC builds go on the emulator.

**Install channels.**

| Channel | How | Key | For |
|---|---|---|---|
| GitHub | push to `main`; Actions builds the optimized `fast` APK, runs the unit tests and the page-script tests and replaces the `latest` pre-release | shared | the owner's phone and everyone the app is shared with |
| PC | Android Studio / Gradle (`installDebug`, `assembleFast`), `adb` | shared | the emulator (`versionCode 1`: not over a GitHub build) |
| AI Studio | upload changed files as a zip in the code view, Save (it rebuilds), **Install** over USB | AI Studio's | not used since 2026-12-20; its project is behind `main` |

**GitHub today (2026-12-24).** The newest app build is Actions run #46, from `78892a3` (the sync
code scanner fixed in the optimized build), published as `latest` (`StreamShield.apk`, 4.9 MB).
`main` is at `5cfc2a9`: the two commits after `78892a3` change only the extension's install
steps, `docs/SYNC.md` and the app workflow's list of pushes to skip, so `latest` is still build
46 (run #47, started by the first of them, was cancelled; the second skipped CI). The next app
build will be number 48 or higher. `main` is the only branch: the PC work was merged into it,
and the tag `before-youtube-feel` marks `main` before it (`f9aedca`). The fork has no version
tag yet.

**The owner's phone** (Pixel 9 Pro, WebView 159) runs a GitHub build from 45 on: on 2026-12-24
it set up the owner's post box with **This is my first device**, which came with build 45, and
syncs with the owner's laptop. The exact number was not checked (Settings → About & updates shows it).

## 2. What changed in the PC phase (2026-12-20 to 12-22)

Details in [CHANGELOG.md](../CHANGELOG.md) ("Unreleased"), which also lists the earlier AI Studio
work (⋮ → Share, search suggestions, sleep timer, resume, Home chips, offline fallback). Newest
first:

0. **Library sync and the browser extension** (2026-12-23, branch `feat/sync`): an encrypted,
   account-free sync of the library between phones and computers through a small post box on
   Cloudflare (`sync/SPEC.md` is the contract; `sync/server/`, `app/.../sync/`, `extension/`).
   Tested on two emulators, an Android user that joined later, and throwaway Chrome, Brave, Edge
   and Firefox profiles (the owner checked Chrome and Firefox by hand): pairing with the check
   code, history and resume both ways, Subscribe/Like on signed-out desktop YouTube, removals,
   snapshots for new devices, a device that stops and joins again, and a post box that lost its
   newest batches. Tests for all three parts (counts in section 3). The owner's post box runs on
   their Cloudflare account (deployed 2026-12-23; its database id is in the git-ignored
   `sync/server/wrangler.local.toml` on the owner's PC). **No post box address is built into the
   published app or extension** (owner, 2026-12-23: other people use the app too). Instead the
   app sets up a post box in each person's own Cloudflare account ("This is my first device":
   Cloudflare's token page, Paste the key; `sync/CloudflareSetup.kt`), and the post box makes its
   own tables. User guide: `docs/SYNC.md`. Tested end to end with a new throwaway Cloudflare
   account on the emulator (2026-12-23); it needed the subdomain before the cron and a DNS
   fallback for the brand-new address (AGENTS.md, Library sync). The owner's own phone can either use that or enter their
   existing post box's address.
1. **Ask about this video** (optional, with the owner's own free Gemini key): the model is
   chosen automatically from Google's price list; captions are read without switching them on
   for every video, and from the original sound on auto-dubbed videos; Settings → Ask →
   Language (English by default).
2. **You tab and Settings:** the Library tab is "You", Settings is its gear; one row layout,
   shorter wording, Diagnostics folded at the bottom with Copy; "Still watching?" after Off, 30,
   45, 60, 90 or 120 min; a ✦ in the logo's colours.
3. **Recommendations** (`ForYouRule` version 6, `MusicForYouRule` version 5): light related lists,
   relevance over what YouTube relates, interests, channels new to you, learned ranking on the
   phone, softer dislikes, a local log of shown titles.
4. **Closer to the YouTube apps:** the optimized `fast` build, videos and songs opened inside the
   loaded page (no reload), native pull-down, a live floating mini-player, upright full screen by
   swiping below the video, sizes and motion measured from the apps, lists that keep their place,
   the new logo and its colours, a Theme setting, native Explore in the Music tab, ⋮ menus as
   sheets.
5. **Fixes:** the slow video page (4.1); "paused" over a playing video after PiP; closing the PiP
   window pauses on Android 17; page loads tried again after a network drop; no "Confirm
   Navigation" dialog; the YouTube Music page kept silent while downloaded songs play; no freeze
   when the app closes.

## 3. Verified vs untested

Tests (2026-12-24, at `5cfc2a9`): 328 `shield.js` checks (`tools/shield-js-test/shield.test.mjs`),
375 JVM/Robolectric app unit tests (passed in build 46; no app code changed since), 116
extension tests and 81 post box tests pass. GitHub Actions runs the app's unit tests and the
`shield.js` checks on every push to `main` that changes the app and on every pull request, and
publishes nothing if they fail or if the APK is not signed with the shared key; the extension's
and the post box's workflows run their own tests when those parts change. Until that workflow
change reaches GitHub, the `shield.js` checks have run only on Windows PCs: watch their first
runs on GitHub's Linux machines for checks that fail on timing.

The PC's emulator (Google Play image, Android 17) plays YouTube, unlike AI Studio's; changes
were checked there as they were made (measurements in AGENTS and the CHANGELOG). It shows Doze
only when forced (AGENTS, "Autoplay while hidden"), its slowed networks are not a reliable
stand-in for a weak signal, and it is not a phone's real speed (AGENTS, "Measuring on the
emulator").

**Confirmed on the phone:**

- the GitHub `fast` build installs and works (2026-12-21);
- the `e4df743` build, which opens songs inside YouTube Music, in daily use ("works for now"; the
  in-page switch itself was not checked separately);
- Ask with a real key: captions read (`be0de9c`; a summary in 5.3 s, a follow-up in 7.1 s); with
  `eba6773` its suggestions come in English (they had come in Arabic).

**On the phone, not specifically checked yet:**

- the slow-video-page fix: Settings → Diagnostics → "Title and list" for a video opened from
  Home within about 4 s of a cold start, before the warm-up page loads (about 2 s expected, not
  5 s or more). Videos opened later go inside the loaded page, and Diagnostics then shows no
  "Title and list" line;
- after PiP, a lock and an unlock, the expanded video shows "pause", not "play"; closing the PiP
  window pauses;
- swiping below the video for upright full screen, the first time after start (fixed from the
  owner's recording; checked frame by frame on the emulator only);
- patchy networks: a song opened as Wi-Fi drops; downloaded songs taking over and handing back
  (needs real use away from home);
- the learned ranking: it starts once about 30 picks can be judged; Settings → Diagnostics shows
  each list's last 7 days;
- older items never checked on a phone: resume positions, the sleep timer at the end of a video,
  "Still watching?", YouTube Music shelves after a restart, ⋮ → Share on playlist pages, and
  whether m.youtube.com shows its own "Continue watching?" prompt inside the app.

## 4. Open problems

### 4.1 Slow start of a video page opened from the app (fixed 2026-12-21)

A video opened from the app's lists played alone for about 5 s: no controls, nothing under it,
a tap paused it. Cause: in the app's WebView a YouTube page whose loading spinner turns gets no
idle time, so YouTube's `scheduler.js` finished the page only when its two 3 s
`requestIdleCallback` timeouts ran out. Not the ad shield, the network or the app's start-up
work. `shield.js` caps explicit idle-callback timeouts at 200 ms (`aadb1e9`; AGENTS, "Idle
callbacks get no idle time"). Emulator, video opened from History: title and list 2.2–3.3 s
after the tap instead of 6.1–7.6 s. Videos opened while a YouTube page is loaded no longer
reload it at all (ROADMAP tier 2). Why the page gets no idle time is not known (somewhere in
Chromium's scheduler); the fix does not depend on it. Still to do: one Diagnostics reading on
the phone of a video opened within ~4 s of start (section 3; Diagnostics keep only the last video, so read them right after it).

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

**Status (2026-12-22):** unchanged; the hardening is not done (also listed in ROADMAP, smaller
ideas).

### 4.3 Very slow mobile data

On EDGE-speed data the YouTube Music website took about 75 s to load and the player had not
fetched the song after 2.5 minutes (the YouTube Music app needed 45 s), because a song opened
with no YouTube Music page loaded loads the whole website. Songs opened while the page is loaded
now switch inside it (2026-12-22), and failed loads are tried again (AGENTS, "A page load that
fails on the network is tried again", which also lists how the YouTube apps cope). A native
music player (ROADMAP tier 4) would avoid loading the website; for now the owner chose the
in-page switch instead (2026-12-22). The emulator's slowed networks are not reliable for
measuring this.

### 4.4 Battery with a video on screen (emulator only)

Measured on the emulator 2026-12-21: a video playing on screen used about 75% of a CPU core in
the app and 13–14% in the YouTube app (the app's own player, for downloads, 7%). Idle was about
the same (~3.6%, the app using about 70 MB more memory), a song under the tabs ~5%, a video with
the screen off ~11%. The emulator decodes video in software, which may exaggerate the gap; not
yet measured on a phone. The owner's soft goal is RAM and battery close to the YouTube app's.

### 4.5 Smaller items

- ⋮ → Share keeps YouTube's "Open App" icon; only the text changes. Menus whose items are not
  buttons or `role="menuitem"` are not recognized (they would close as before).
- Leaving full screen holds a still for about 0.4 s on the emulator before the page slides back
  (it waits for the page's layout).
- Ask: once on the emulator, the first tap on Summarize right after the sheet opened was lost;
  not reproduced since.

## 5. Working with the owner

- The owner is not a developer. Report in plain words: what changed for them, what was checked
  and what is still untested; code names only when needed. Say when something is unverified.
- Decide engineering questions yourself, with measurements. Ask the owner only what they can
  answer: what they see or use, and matters of taste. Harmless changes towards the YouTube
  apps' feel need no asking; for bigger or sensitive ones agree the plan first, build and test
  on the emulator, and put them on the phone at the end.
- Every change must leave the app no worse. Soft goal: RAM and battery close to the YouTube
  app's; measure and compare.
- Commit and push to `main` when a change is ready (allowed by the owner, 2026-12-21); use a
  branch for risky work. Every push replaces the `latest` APK that people install.
- When the owner has to do something in GitHub or Android Studio, give numbered, click-by-click
  steps.
- The owner's phone is read-only over USB: `logcat`, `dumpsys`, `getprop`. Never install, clear
  data, force-stop or uninstall there; the owner installs GitHub builds. On the PC, use only
  your own emulator (`adb -s <serial>`); the owner may run one of their own.
- Never restart the PC. Keep the application id and the `signingConfigs`. Never commit
  `debug.keystore` or other secrets, and never type passwords or API keys (the owner pastes
  their Gemini key). Never delete user data permanently.
- `SmartRule`, `ForYouRule` and `MusicForYouRule` change only with the owner's agreement.

**Decided already (don't ask again):**

- No iPhone version (2026-12-21). No app-own player for now (2026-12-21; ROADMAP tier 4). AI
  recommendations shelved (2026-12-22): keep `RecTitleLog`, start nothing more unless the owner
  brings it up (ROADMAP).
- Ask: no rating buttons on answers; the model is chosen automatically (no setting); answers in
  the Settings language (English by default), another only when asked in the chat.
- Look: Settings in the logo's gradient; the light theme a faint cream (`#FCFAF4`); dark always
  pure black; the Music tab follows the theme; no hint texts such as "Long-press to star".
- The bar under videos keeps Minimize, Save, Download and the speed (Pop out and Settings were
  removed with the owner's OK); the "Started in…" note is off by default and stays a setting.
- Home's For you: 1 in 4 places for channels new to you.

## 6. AI Studio notes (if it is used again)

AI Studio has not been used since 2026-12-20; its project is behind `main` (upload the current
files before building there), and its installs cannot go on the owner's phone (different key).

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

## 7. The PC

- Android Studio 2026.2.3 and its bundled JDK (set `JAVA_HOME` to its `jbr` folder to run
  `gradlew` from a shell); SDK platforms 36.1 and 37.0. `gradlew` was generated and is
  git-ignored. Emulator: a Google Play x86_64 image, Android 17; YouTube plays there.
- Android Studio's sync leaves `gradle/gradle-daemon-jvm.properties` (it asks for a JDK 25
  toolchain; CI uses 17), an `org.gradle.tooling.parallel=true` line in `gradle.properties` and
  `.idea/`. Don't commit them.
- The local tag `latest` is an old copy (CI recreates it on GitHub with every push); don't push
  tags with `--tags`.
- Screenshots go to `captures/` (git-ignored).
- Restoring the shared key, also on Windows: [DEVELOPMENT.md](DEVELOPMENT.md), Signing.

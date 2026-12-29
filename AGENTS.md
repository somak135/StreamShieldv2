# AGENTS.md

Working notes for AI coding agents and contributors. Read [ARCHITECTURE.md](ARCHITECTURE.md)
first for the component map; this file covers commands, conventions and pitfalls.

## Project at a glance

- Android app, Kotlin + Jetpack Compose, single activity (`MainActivity`), package `com.example`.
- **The name.** The app is called **FTATube** since 26 Dec 2026 (the owner's choice; said
  publicly as "free-to-air"; never write out another expansion). It was StreamShield, and this
  repository is a fork of the original StreamShield project. Only the visible name changed: the
  launcher label, on-screen texts, Home's top bar, Diagnostics / crash report lines, the Recap
  picture, the User-Agents sent to LRCLIB, SponsorBlock and Return YouTube Dislike, the post box
  page, the extension's name ("FTATube Sync") and the release titles. These keep "StreamShield" on
  purpose: the application id (an update path for every phone), the backup's `"app":
  "StreamShield"` (older versions accept only it; restore and Import also accept "FTATube"), the
  `streamshield-auto-` backup prefix (old automatic backups are still cleaned up), the download
  folders Movies/Music/Pictures `StreamShield` (one folder, not two), the release files
  `StreamShield.apk` / `version.json` and the repository `somak135/StreamShieldv2` (every
  installed copy asks for them), the sync salt `streamshield-sync-v1`, the post box Worker and D1
  name `streamshield-sync` (part of every post box address; setup finds them by name), the
  extension's Firefox id, local database and zip names, and every internal name (classes,
  `StreamShieldBridge`, `window.__streamShield`, the log tag, files and preferences).
- YouTube runs in two WebViews: the player page (`browser/BrowserController.kt`) and the browse
  page (`browser/BrowsePageController.kt`), plus a third, made only while the Shorts tab is in
  use (`browser/ShortsPageController.kt`, see Shorts below). Ad blocking, player control, page
  routing, pull-down gestures and Subscribe buttons are done by `app/src/main/assets/shield.js`,
  injected at document start into all of them (`config.role`: player, browse, shorts).
- Native screens (Home, Music, Subscriptions, You (internally the library: `AppTab.LIBRARY`,
  `LibraryScreen`), Downloads, Settings) are Compose; state lives
  in `ui/StreamShieldViewModel.kt` (StateFlows). Preferences are in DataStore; the library,
  downloads and listening log in Room.
- Downloads, smart downloads and "For you" use NewPipe Extractor (JitPack, pinned commit) and
  WorkManager; downloads play in Media3 ExoPlayer (`offline/`).
- Used by the owner and by other people who install the GitHub builds (the owner, 2026-12-23):
  never build the owner's own accounts, servers or keys into it (the sync post box is entered by
  each person, see Library sync). Favour robustness and low battery and CPU use over feature
  breadth.

## Start here (fork, December 2026)

On the fork `somak135/StreamShieldv2`, read [docs/HANDOFF.md](docs/HANDOFF.md) first: what was
done, what is verified, the signing keys (AI Studio installs and builds signed with the shared
key don't install over each other), the open problems (section 4; the slow video page start, 4.1,
is fixed and waits for one reading on the phone) and how the owner wants to work. Planned
improvements are in [docs/ROADMAP.md](docs/ROADMAP.md).

## Local environment

If you are running in the Docker dev container (`Dockerfile`) or another environment with
internet access and a device/emulator, follow [docs/LOCAL_TESTING.md](docs/LOCAL_TESTING.md):
setup, inspecting the live YouTube page over CDP, and the test plan.

## Commands

```sh
./gradlew assembleDebug                 # build
./gradlew assembleFast                  # optimized build for the phone (R8, not debuggable; same key)
./gradlew testDebugUnitTest             # Robolectric/JVM unit tests
NODE_PATH=$(npm root -g) node tools/shield-js-test/shield.test.mjs   # shield.js browser tests
node --check app/src/main/assets/shield.js                          # quick syntax check
```

- There is no `gradlew` script checked in. `tools/dev-setup.sh` generates it, plus the git-ignored
  `debug.keystore` that debug builds are signed with, and `local.properties`; or use Android
  Studio. Building, CI, releases and signing: [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md).
- The build needs Google Maven (`dl.google.com`), Maven Central and JitPack. In sandboxes without
  them, run at least the shield.js tests; the pure-Kotlin rules (`download/SmartRule.kt`,
  `recommend/ForYouRule.kt`, `engine/RequestFilter.kt`) compile in a plain Kotlin/JVM project
  (the Kotlin compiler from GitHub releases works where Maven is blocked; JUnit test names must
  not contain `:` or `.`).
- The shield.js tests need the `playwright` npm package, Chromium and `ffmpeg` (used to generate a
  test clip).

### Working through Google AI Studio

The app is also developed in a Google AI Studio project, which builds it and runs it in a cloud
Android emulator. Changed files are uploaded there as a zip (the code view's upload) and saved;
AI Studio rebuilds, and "Build successful" plus a relaunch of the app (no `FATAL` in the console)
confirms the build. If a save reports that the preview is outdated, save again and accept the
uploaded version in the conflict dialog. The emulator's network always gets YouTube's "confirm
you're not a bot" check, so playback, downloads and NewPipe requests cannot be tested there;
browsing, navigation, the library, settings and Subscribe buttons can. **Install** in AI Studio
installs on a phone over USB.

## Conventions

- Match the surrounding style: four-space indent, KDoc on classes and non-obvious functions, and
  short comments that explain *why*.
- **Read settings live.** Inside WebView callbacks, bridge methods and service code, read
  `viewModel.preferences.value` at call time. Never capture preference values in lambdas created
  once (factory blocks, clients).
- **Main thread.** `@JavascriptInterface` methods run on a background thread: only read StateFlow
  values, `@Volatile` snapshots or parse JSON there, and `post` everything else to the main thread.
- **Bridge changes.** When you add a native → page call, add it to `window.__streamShield` in
  `shield.js` *and* a test in `tools/shield-js-test/shield.test.mjs`. When you add a page → native
  call, add a `@JavascriptInterface` method to **all three** `BrowserController.PageBridge`,
  `BrowsePageController.Bridge` and `ShortsPageController.Bridge` (a no-op where it does not
  apply; a missing one throws in the page), and to the mock bridge in the
  tests.
- **Batching.** Counters and other high-frequency events are batched in memory; do not write
  DataStore or Room per event. Progress is written at most every 15 s.
- **Settings rows** use the composables in `ui/components/SettingRows.kt` (December 2026, the
  owner found Settings misaligned and wordy): icon 16 dp from the card edge in a 24 dp slot, all
  row text on the 56 dp keyline, trailing items ending 16 dp before the edge, titles 16 sp and
  descriptions 14 sp in at most two short lines, dividers starting under the text, switch rows
  toggling from the whole row (test tag on the row), row icons in the plain text colour, values
  at the end in the secondary grey and links underlined (see Monochrome). Longer explanations
  go behind "Learn more". **Pages** (26 Dec 2026, the owner's choice, as
  YouTube's settings): `SettingsScreen` opens on a top list of `SettingsPage`s in three groups
  (`SETTINGS_GROUPS`: Ad shield, Playback, Shorts & filters, Music & downloads | Sync, Backup &
  restore, Ask, General | About & updates, Diagnostics last), which must fit on one screen; each
  row has a one-line live status (`settingsStatus`), and a slim "Version N is available ·
  Update" line heads it while an update is offered. A new setting goes on a page, not the list.
  The page shown is `rememberSaveable` (survives the scanner and permission prompts); Settings
  leaves the composition when closed, so it opens at its `startPage` again. Back goes sheet →
  page → list → close. `openSettings(page)`: the You tab's gear opens the list, the Downloads gear
  Music & downloads, the Ask sheet's key link Ask. Every page's list keeps the `settings_list`
  tag; tests pass `startPage`. Sync, Ask and Backup & restore start with a card of their own,
  "Step-by-step guide" (`settings_guide_sync` / `_ask` / `_backup`), which opens the whole of
  docs/SYNC.md, ASK.md or BACKUP.md on GitHub in the phone's browser (`ui/Guides.kt`, the
  owner's request of 26 Dec 2026: steps on the page would crowd it); keep those files' names
  (GuidesTest). Diagnostics is its own page with Copy at the top. The bar under
  videos has no Settings button.
- **Preferences.** New preferences go in `ShieldPreferencesState` + `UserPreferencesRepository`
  (and `toBackupJson` / `restoreFromBackup` if they belong in backups). Toggles are exposed as
  `toggleX(enabled)` on the ViewModel.
- **Database.** Never bump the Room version without a `Migration`
  (`fallbackToDestructiveMigration` would wipe the library). New columns need a default in both the
  entity (`@ColumnInfo(defaultValue = …)`) and the `ALTER TABLE`. Add the migration to the
  migration test in `LibraryTest`. Going back is not covered: once a phone or emulator has run a
  build with a newer database version, installing an older build over it wipes the library
  (destructive migration also applies to downgrades). Version 7 (24 Dec 2026) adds
  `videos.isShort`; back up an emulator's app data (`run-as … tar`) before installing an older
  build on it. Version 8 (25 Dec 2026) adds `feed_items.kind` and its indices on `channelId` and
  `publishedAt`, the subscriptions' gone columns (`missStreak`, `firstMissAt`, `goneState`,
  `goneText`, `goneCheckedAt`, `goneNotifiedAt`, `pageAskedAt`) and the tables `upload_baselines`
  and `notified_uploads`. A device that ran test build 1040 has an earlier, incompatible version 8:
  restore a version-7 backup before installing 1041 or later. Version 9 (25 Dec 2026) adds
  `watch_entries.localOnly` and `localSince` (local history: imported history more than 90 days
  old, out of sync). Its layout changed before release (build 1060 had only `localOnly`): an
  emulator that ran build 1060 must get its version-8 backup back before a newer build is
  installed. Version 10 (25 Dec 2026) adds `offline_items.fromMusicTab` (default 0 in the entity
  and the `ALTER TABLE`): a download made in the Music tab, which keeps YouTube Music's title and
  artist (`OfflineDownloader.keptNames`). `MIGRATION_9_10` gives every existing row 0, because
  nothing tells the Music tab from the normal player. Tap Download on such a song again in the
  Music tab: the download already there takes the mark and YouTube Music's names, not fetched
  again. The column came with ListenBrainz (test build 51), which also marked smart downloads;
  since ListenBrainz was removed (26 Dec 2026) the column is kept (dropping a column needs a table
  rebuild) and read only for those names, and build 51's marks on smart downloads are left (nothing
  reads them). Versions 8-10 are unpublished, so phones on build 49 (database 7) migrate 7 to 10 at
  once. Installing a version-9 build over version 10 wipes the library.
- **Reviewed rules.** `SmartRule`, `ForYouRule` and `MusicForYouRule` implement rules the owner
  reviewed; their KDoc is the specification. Change them only with the owner's agreement, and keep their tests in step.
- **Gradle.** Keep the `signingConfigs` blocks in `app/build.gradle.kts` unchanged; AI Studio
  needs them. Unused dependencies are commented out rather than deleted. Java 17 and core library
  desugaring are required by NewPipe Extractor (it contains records and uses `java.time`).
- **Compose APIs.** Avoid experimental Material 3 APIs that changed between versions (the pull-to-
  refresh is built on nested scrolling for this reason). Inside a `Box` that is itself in a
  `Column`, call `androidx.compose.animation.AnimatedVisibility` fully qualified, or the
  `ColumnScope` overload is picked and fails to compile.

## Pitfalls (learned the hard way)

- **Injection timing.** Injecting `shield.js` from `onPageStarted`/`onPageFinished` is too late:
  YouTube has already read its ad schedule, so ads start and must be skipped (a 3–4 s delay).
  Keep the document-start registration.
- **Ad-state detection.** Do not watch the whole document with a `MutationObserver`, or poll
  quickly, to detect ads. YouTube mutates the DOM constantly; the old version burned CPU and
  reported hundreds of "ads blocked" for a single ad. Observe only `#movie_player`'s `class`.
- **Restore after a skipped ad.** Anything changed to skip an ad (muted, `playbackRate`) must be
  restored when `ad-showing` goes away.
- **Element blur.** Stop `blur` only when the target is `window`/`document`; element blur events
  (e.g. the search box) must still reach the page.
- **Foreground service rules.** Android 12+ forbids starting foreground services from the
  background. The ViewModel uses `startForegroundService` only for the first start; later updates
  use `startService`. Stopping goes through `ACTION_SHUTDOWN` so a just-started service can still
  call `startForeground` (Android 9–11 crash otherwise). Download workers fall back to normal
  background work when a foreground notification is not allowed.
  **Never leave the foreground for a moment while hidden** (found 27 Dec 2026 on Android 17): once
  out of it, `startForeground` from the background is refused (logcat `Background started FGS:
  Disallowed ... BG_UPDATE`), Android 17 mutes the app's players (`AS.AudioService: AudioHardening
  background playback muted ... level: partial`; `dumpsys audio` shows the player
  `mutedState:opControlAudio`) and cuts its network (`dumpsys netpolicy`: the uid's
  `APP_BACKGROUND`), so the page cannot load the next song either. The trigger was SponsorBlock's
  skip of a saved song's last seconds: the seek's moment of buffering reported "paused". So a
  download counts as playing while its player means to (`WebVideoState.playRequested`:
  playWhenReady, ready or buffering, as Media3's own session service does; the page's
  `isPlaying` is "not paused" already, except during an ad that ad blocking skips: that counts
  through `WebVideoState.adPlaying`, shield.js `ad`, for the service and the widget only, while
  history, play logs, autoplay and the queue keep `isPlaying`), a pause leaves the foreground only
  after it lasted 3 s
  (`BackgroundPlaybackService.LEAVE_FOREGROUND_AFTER_MS`, counted from the pause's first update:
  later paused updates do not put it off), and a paused update calls `startForeground` only while
  owed (`foregroundOwed`: started with `startForegroundService` while not in the foreground; every
  such start carries `EXTRA_FOREGROUND`, so keep adding it; `shutdown()` pays it too, and
  `ACTION_SHUTDOWN` calls it whenever the service is not in the foreground, as a start sent with
  `startForegroundService` just after the shutdown is owed before it is delivered). Holds that
  say "playing" across a hand-over (the autoplay gap, the switch to downloaded songs, the way back,
  the native player's hand-over) must outlast whatever takes over after them, each re-syncs the
  service when its time runs out (`resyncService`, which also draws the widget), and a pause from
  the notification, the app or a headset ends them (`endReturning`, `fallbackStartingUntil`,
  `playerSwitchUntil`) and, when one was holding, updates the service at once (`resyncService`;
  not for Stop, nor while the state is blank just after a switch), or the paused notification
  would say "playing". `resyncService` never touches the autoplay gap (the state before the page's
  paused report still says "playing", which ended the gap and let the paused report start a new
  one), and no gap starts at the user's own pause (`pageUserPaused`). A pause on the way back to
  YouTube Music's page is remembered (`pausedReturnTo`, while hidden, at least 30 s): YouTube Music
  may still start the song it navigated to by itself, and it is then paused again and shown paused.
  Check with `adb shell dumpsys activity services <pkg>` (`isForeground=true types=0x00000002`).
- **Autoplay while hidden.** With the screen off nothing is drawn, so YouTube's "Up next"
  countdown never finishes (in PiP it is hidden). `shield.js` moves on itself when a video ends
  while the app is hidden: on m.youtube.com it opens the next video named by the watch-next
  response (keeps mix/playlist position; `nextVideo()` would leave the mix), on YouTube Music it
  calls the page's next track and opens the next song's page only if that did not work. The
  ViewModel keeps the notification service "playing" (foreground + wake lock) for up to 30 s
  between the two videos; reporting "paused" there let Android suspend the app and stopped the
  service from returning to the foreground. `holdThroughAutoplayGap()` must run on every state
  report (it also ends the gap when the next video plays); a skipped call left the gap stuck and
  broke every change after the first. Without the foreground service the app also loses network
  in Doze, which the emulator (plugged in) does not show: test with
  `adb shell dumpsys battery unplug` and `adb shell dumpsys deviceidle force-idle`. Settings → Diagnostics shows how the last autoplay
  went and how long the gap was.
- **Muted autoplay.** YouTube starts a video muted when its page was opened without a tap (the
  app's own loads, background autoplay). `shield.js` unmutes on `playing`/`volumechange` through
  `player.unMute()`, except during ads and after the user muted with a mute/volume control on
  the page (remembered per tab in sessionStorage); at most 5 times per video.
- **Feed previews / player page start.** The player page used to open on m.youtube.com's home
  page, which nobody sees; YouTube played the first feed item there as a muted preview, and
  once muted starts were unmuted that became hidden audio on app start. The player page now
  starts empty (`BrowserController` loads nothing until the first video or YouTube Music), and
  `shield.js` never unmutes outside a watch page. Refusing the previews' `play()` instead
  coincided with a ~30 s black start screen on a phone; do not reintroduce it.
- **PiP playback.** YouTube's player pauses the video when the window turns into PiP. Resuming
  with `video.play()` behind the player's back makes it pause again (audible stutter). Instead,
  `shield.js` refuses page `pause()` calls in PiP unless the user asked (`userPaused`), and resumes
  through the player API (`playVideo()`). Because that refusal would also swallow the user's own
  taps if the page wrongly thought it was in PiP, the page echoes its PiP flag (`cfgPip`) and the
  app re-sends its config when they differ. The controller also calls `webView.onResume()` /
  `resumeTimers()` on entering PiP. Settings → Diagnostics counts refused page pauses, browser
  pauses and stalls in PiP. The PiP stylesheet is the original app's; change it only with
  on-device testing.
- **Refused pauses leave YouTube "paused".** After refusing a page pause in PiP, call
  `player.playVideo()` (`resyncPlayer`): a player that believes it is paused stops downloading,
  which live streams (few seconds of buffer) hit within seconds.
- **Why YouTube pauses in PiP: `backgroundable`** (found 2026-12-21). The player knows it is in
  PiP and, on every progress update (~4 times a second), calls its own `pauseVideo()` unless the
  video is backgroundable, which the server marks only for Premium
  (`playabilityStatus.backgroundability.backgroundabilityRenderer.backgroundable`). Refusing
  each of those pauses kept the sound going, but the player ended up believing it was paused
  (and seeking): after PiP and a screen lock its controls showed "play" over a playing video,
  and nothing (`playVideo`, `seekTo`, synthetic `playing`/`seeked` events) brought it back.
  `shield.js` (`allowBackgroundPlay`, in `noteDetails`, independent of ad blocking) marks every
  player response backgroundable, so the player never pauses there; the refusal stays as a
  fallback. To see what pauses the page, log `HTMLMediaElement.prototype.pause` with
  `Error.stackTraceLimit = 40`.
- **Closing the PiP window must pause by itself.** Android 17 stops the activity *before*
  `onPictureInPictureModeChanged(false)`, so `onStop` cannot tell a closed window from an
  expanded one; a closed window is "PiP ended while the lifecycle is `CREATED`", and
  `MainActivity` pauses there (the `onStop` path stays for the other order). Until the
  backgroundable fix this went unnoticed because YouTube's own PiP pause stopped the video.
- **Testing as a new user.** For a fresh install without touching the emulator's data, use a
  throwaway Android user: `adb shell pm create-user --ephemeral cold`, `am switch-user <id>`,
  `pm install-existing --user <id> com.aistudio.streamshield.vytkzp`; switching back to user 0
  removes it. `adb shell svc power stayon true` keeps the screen on (taps on a sleeping screen
  are lost).
- **Testing with `adb shell am start`.** Quote the whole command when the link has `&`
  (`adb shell "am start -d 'https://...&t=60' -n ..."`): unquoted, the device shell cuts it at
  `&`, drops `-n`, and the link opens in the YouTube app if it is installed.
- **m.youtube.com playlists.** The mobile player does not know the playlist (`getPlaylist()` is
  `[]`), so `player.nextVideo()` leaves a mix for an unrelated suggestion. The queue is in
  `singleColumnWatchNextResults.playlist.playlist` (no `nextVideo` key), and its `contents` can be a
  window of the playlist: find the current video by id, not by `currentIndex`.
- **Play/pause taps.** A user reported YouTube's on-video play/pause not reacting. The page
  script now applies a tap the page missed and counts it in Settings → Diagnostics with the
  element that was on top. A dialog hidden by hand must take its backdrop with it.
- **Slow video starts.** Settings → Diagnostics shows when the video data loaded and when playback
  started, time spent in the ad state and recently blocked requests. Ask for those numbers before
  changing ad-blocking rules.
  Known cause (2026-10-24): when YouTube scheduled a pre-roll (`adSlots` with
  `playerBytesAdLayoutRenderer`) and the shield strips it, the SABR media server answers the first
  `videoplayback` request with a 4000 ms backoff (UMP part 35) and no media, so playback starts
  ~5 s after the tap. The server enforces it: removing the backoff from the response makes the
  player retry and wait longer, and letting the ad play while fast-forwarding takes 13–22 s.
  Videos without a scheduled pre-roll start in ~1 s. Measure with `tools/device-probe`.
- **Idle callbacks get no idle time (slow video page).** In the app's WebView a YouTube page
  whose loading spinner is turning gets no idle time: every `requestIdleCallback` runs only when
  its timeout expires (found 2026-12-20 with a DevTools trace; `FireIdleCallback` with
  `allotted 0`, `timedOut`). YouTube's `scheduler.js` finishes a loaded watch page (controls,
  title, the list under the video) through two such callbacks with 3000 ms timeouts, so a video
  opened from the app's lists played alone for ~6 s (HANDOFF 4.1). `shield.js` caps explicit
  idle timeouts at 200 ms (`IDLE_TIMEOUT_CAP_MS`); callbacks without a timeout are left alone.
  Desktop Chromium has idle time on the same page, so it does not show this; the tests stand in
  for the starved WebView, and on a device `window.__streamShield.internals.idle()` counts calls,
  capped calls and capped calls that timed out. A trivial page in the same WebView, even with an
  animation, does get idle time; why the YouTube page does not is not known.
- **The first connection (fast start).** A video opened in the first seconds after start spent
  0.55–1.0 s on the TLS handshake and certificate check before YouTube answered in ~0.1 s
  (emulator, 2026-12-21, navigation timing over CDP); the app's own start-up downloads did not
  slow it (server wait the same early and late), so holding them back was measured and dropped.
  `BrowserController.preconnect` opens the connections from the empty player page each time the
  app shows. Its requests must carry credentials (`credentials:'include'`): Chromium keeps
  uncredentialed requests on separate connections, which the pages would not reuse.
- **Fast build (R8).** The `fast` build type is what goes on the phone; R8 removes what looks
  unused. `@JavascriptInterface` methods are kept by a rule in `proguard-rules.pro`, and NewPipe
  needs its Rhino and time-ago rules. After touching reflection-reached code (NewPipe, Room
  entities, WorkManager workers, bridges), test the `fast` build, not only `debug`. Its WebView is
  inspectable only when built with `-PwebviewDebug=true`.
- **The sync code scanner** (`sync/SyncScanner.kt`, `SyncScanActivity`; December 2026, the
  owner's choice: open source) is ZXing's camera screen, `com.journeyapps:zxing-android-embedded`
  4.3.0 (Apache 2.0, pinned; on the ZXing core the app already draws codes with; maintenance-mode
  project on the old Camera1 API, which still works). It replaced Google's code scanner
  (`play-services-code-scanner`: closed source, brought Google's datatransport telemetry and ML
  Kit, and failed only in the fast build until R8 kept ML Kit's `ComponentRegistrar`
  constructors); those workarounds are gone and the dependency is commented out (the fast APK
  got ~131 KB smaller). The camera is asked for only when a scan starts (`MainActivity`:
  `RequestPermission`, then `ScanContract` with `SyncScanner.options()`: QR only, upright, no
  beep, no picture kept); the launchers are registered in the activity, not in Compose, so a
  result survives the app being recreated. A refusal shows "tap again and allow"
  (`CAMERA_REFUSED`), or where to allow it in Android settings once Android stops asking
  (`CAMERA_OFF`); the library's own missing-permission dialog is off (it blamed the camera).
  `SyncScanActivity` is the library's capture screen declared portrait (its landscape one is
  removed in the manifest). The phone has no way to type or paste a code. Test the scanner
  itself in a fast build on a device, not only the TEST_SCAN broadcast.
- **Android 8-11 call `onUserLeaveHint` when the app opens its own screen** (any activity started
  without `FLAG_ACTIVITY_NO_USER_ACTION`, and the permission dialog). With auto-PiP on and a video
  playing, PiP started there closed Settings and showed a false "PiP is turned off" banner.
  `MainActivity` ignores the hint for 1.5 s after opening the camera question or the scanner
  (`ownScreenOpeningUntil`); do the same for any new screen of the app's own.
- **The first video after app start was not timed** (found 2026-12-24). YouTube builds its player
  (a new `<video>`) in script after the page started: on every loaded video page, and for the
  first video opened in the empty or warmed-up player page. `shield.js` hooked the video at its
  next 1.5 s tick, after it had loaded and started, so `loadedmetadata`/`playing` and the first
  frame were missed (Diagnostics showed "?"). Capture listeners on the document
  (`hookOnMediaEvent`: `loadstart`, `loadedmetadata`, `playing`) now hook the player at the
  video's first media event. Diagnostics' "Last video start" also has the app's own times for
  every video it opens (`ui/OpenTiming.kt`): Tap to page start (loaded pages), Tap to playing (to
  the page's `playing` event or the first frame, never to `isPlaying`, which is true while still
  waiting for data), Tap to first frame, App open (at tap). Reports from before the new page
  started are ignored, an open ends once the page has shown its video and moves to another one,
  nothing is timed after 2 minutes, and a reload after a failed in-page open or a second tap
  while the video is still coming keeps the first tap's time.
- **Less like a browser.** `shield.js`'s `streamshield-native-feel` stylesheet turns off text
  selection on both sites; text fields and the video description must stay selectable (tests
  check both).
- **Offscreen animations and the ambient glow cost CPU on every frame** (found 27 Dec 2026: on
  the owner's Pixel 9 Pro the app used ~171% of a core playing a video, the YouTube app 37%, and
  the window was redrawn ~63 times a second). The WebView draws a frame for every running
  animation, seen or not, so a page with one never goes quiet. `shield.js`'s `QUIET_CSS`
  (stylesheet `streamshield-quiet`, both sites, every role) covers what was found: m.youtube's
  lists end in `ytm-continuation-item-renderer`, whose `div.spinner` turns for good thousands of
  pixels below the screen (9-15% of a core on a video page, playing or paused; `content-visibility:
  auto; contain-intrinsic-size: auto 32px` skips it until it nears the screen, and the lists still
  load more); YouTube's "cinematic" glow on video pages (`.player-cinematics`,
  `ytm-cinematic-container-renderer`) copies a frame every ~12 s and cross-fades for 5 s at twice
  the video's frame rate (hidden under `html.ss-watch`). Its container was the only black behind
  the video, so `#player-container-id` gets `background-color: #000` on video pages; without it
  the light theme's cream showed beside 4:3 and upright videos and, about 1 px high, under 16:9
  ones (YouTube rounds the `<video>` a little short of the box, while the app's `VideoPlaceholder`
  matches the box). A headless desktop check had shown no difference: it has neither the app's
  cream nor that rounding. YouTube Music
  without a song keeps its hidden player page's Up next spinner turning (`player-ui-state`
  INACTIVE). Before adding an animation of the app's own, make sure it ends; to look for new ones,
  list `document.getAnimations()` with `playState === 'running'` and an infinite
  `effect.getComputedTiming().iterations`, and count `BeginFrame` events in a DevTools trace of a
  paused page (0 when quiet).
- **Video page without the website header.** On the player page, video pages hide m.youtube's
  header so the video sits at the top (`WATCH_TOP_CSS`, `html.ss-watch` set from the address by
  `markWatchPage`, also on pushState/popstate). Marking from YouTube's own `html.sticky-player`
  was too late in the load: the video jumped up 48 px. `VideoPlaceholder` in `BrowserScreen`
  has no header gap to match; keep the two in step.
- **Opening placeholder until the first frame.** The thumbnail placeholder stays until
  `shield.js` reports the video's first frame drawn (`frame` in the state, from
  `requestVideoFrameCallback`) plus 350 ms (the frame reaches the screen a little later);
  "playing" alone came early and the page showed black. It also covers reopening the video that
  was loaded (the page reloads); the old page's reports for the same video are ignored until the
  new page has started (`lastOpen.pageStartedAt`). The fallback timers stay.
- **Native pull-down on the video** (`browser/PlayerDragLayout.kt`). The player WebView sits in
  a layout that intercepts a downward drag starting on the video (top 16:9, minus a 24 dp strip
  for the seek bar) once it passes the touch slop; taps, double taps, sideways and upward moves
  stay the page's. Use raw (screen) coordinates: the layout slides down with the drag, and its
  own coordinates halved the distance. The release decision counts distance and speed from the
  touch-down (a fast flick can be taken over on its last move). The page script leaves such
  pulls alone (`config.nativePull`); a pull that starts below the video on a video page (page at
  its top) opens the video full screen upright instead, as the YouTube app does (see below).
  Elsewhere it still reports pulls from the top of the page. On the emulator `input swipe` flicks often pause before the finger lifts,
  and Android then reports no speed (by design): test flicks on a phone, or check the logged
  speed.
- **Upright full screen and leaving full screen by swiping down** (YouTube app behaviour, checked
  on the emulator 21 Dec 2026: down on the video minimizes, up on the video goes sideways full
  screen, down below the video goes full screen upright with the video in the middle of black,
  down on the video in full screen leaves it). Full screen needs user activation, and Chrome
  often grants none for a swipe's `touchend`: on a phone the first swipe after start did
  nothing. So the app takes the swipe itself. `PlayerDragLayout` intercepts a downward drag that
  starts below the video once the page has approved that touch (`onUprightCandidate`, sent from
  the page's touchstart under `config.nativePull`; waited for up to 250 ms). `UprightTransition`
  slides the page down on a black curtain (half the finger's movement); past 30 % or on a flick
  it settles in the middle starting at the finger's speed (cubic Hermite), then the app arms the
  page (`armUprightFullscreen`, 1.5 s) and sends a synthetic tap to the WebView. The page
  swallows that tap at window capture, and the tap's `click` presses YouTube's own
  `button.fullscreen-icon`. Not the `touchend`: WebView 159 (December 2026) refuses full screen
  asked for inside it ("TypeError: not granted", although `navigator.userActivation.isActive`
  is true there) and grants it inside the click; on the phone the swipe went full screen for a
  moment and slid back (the app's 1.5 s timeout). So the touchend is not cancelled (that would
  stop the click); a press from it is only the fallback when no click follows within 300 ms. The page's own 60 px pull
  (`onUprightFullscreen`) stays as a fallback. A full-screen view arriving within 2 s keeps the
  screen as the phone is held. The full-screen view's first frames show the page in its old
  layout, so a still of the video (PixelCopy) covers it until the page reports
  `onFullscreenLaidOut` (fullscreenchange plus two animation frames). Leaving, a still is held
  where the full-screen video was, in screen coordinates read again before every frame (the
  system bars coming back move the page down), until the page has laid itself out and frames
  come on time; then the page slides back up. These moves are clocked by frames drawn, not by
  time (`FrameAnimation`): the first frames after full screen reach the screen late, and a
  time-clocked slide then jumped to catch up. Check them with `screenrecord` frame by frame (the
  video's top row per frame), not by eye. m.youtube has its
  own upright full-screen controls (`enable-fullscreen-controls-for-portrait`). The full-screen
  view sits in `FullscreenDragLayout`, which takes a downward swipe on the video (not in the top
  12 % or bottom 20 %, where the controls are) and leaves full screen past 100 dp or a flick.
  YouTube's "cinematic" glow is hidden in full screen (pure black, as the app).
- **Opening a video without a reload (tier 2).** `BrowserController.open` asks the loaded
  m.youtube.com page to open a video itself (`window.__streamShield.openInPage`: a click on a
  temporary `/watch?v=…` link, which YouTube's router handles like a tapped related video).
  'same' (already showing) expands and plays, and seeks first when the open's time was asked for
  (below); 'no' (another site, Shorts, no app shell yet) and an address that has not changed
  after 1.5 s fall back to `load`. YouTube honours `&t=`, so resume needs nothing more.
  **An asked time** (`PlayerOpen(url, seekIfShown)`, set where the open starts; the owner's
  decision, 25 Dec 2026: tapping a Continue card jumps to the card's time even when that video is
  already loaded on the phone). Only a time asked for moves a video that is showing: a Continue
  card (`openContinueOffer`) and a link that names a time (`t=` / `start=`: shared, pasted or
  searched links, a link tapped in a YouTube page, a YouTube Music song link). The app's own
  resume point and the positions History and Continue watching rows pass (`openVideo`, `withResume`,
  the queue, `playSong`) never do; nothing moves on its own, as two browser tabs on one video do
  not follow each other. On 'same' the page runs `seekWhenReady` (at once, or when a video still
  loading can seek) and then `play()`. On 'watching' (still bringing the video from an earlier
  in-page open; `comingOpen` remembers that open's start time, set on 'ok') an asked time that
  differs from it loads the page at that time: a seek would land on the old video or race
  YouTube's own start (YouTube Music also gets `seekAfterLoad` / `startSongAfterLoad`). The
  choices are `InPageAnswer` (pure, tested without a WebView) with `ResumeRule.startSec` (reads
  `t=83s`, `1m23s`, `1h2m`, `83`, `start=83`), `seekWhenShown` and `reloadWhileComing`. An in-page open must count as "the new page started"
  (`onOpenedInPage` sets `lastOpen.pageStartedAt`), or the placeholder ignores the first-frame
  report. YouTube reports such a video as playing while it still buffers (~0.6 s), so placeholder
  fallbacks keyed on "playing" must be longer than that (1.5 s; the page fallback is 1.8 s).
- **An in-page open whose page never arrives** (found 2026-12-24: tapping a video as the network
  dropped left a blank page, or sound with nothing on screen, for good). On m.youtube the address
  changes ~5 ms after the tap (pushState), then one XHR (`/watch?v=…&pbj=1`) fetches the page; if
  it fails, YouTube empties the page (player 0x0, no text, old video cued) and never retries.
  YouTube Music fetches `/youtubei/v1/player` and `/next`, retries a failed `/player` at about
  5 s and 10 s, then shows "Oops, something went wrong" or moves on to the next radio song.
  `shield.js` section 16 watches each in-page open (fetch and `XMLHttpRequest.open` wrapped on
  the player page only, keeping the native `name`/`length`, active only while a watch runs) and
  reports `onOpenFailed` for a network error on the page or player request (music: only after
  YouTube Music's own retry, `OPEN_MUSIC_RETRY_MS`), for no page once the requests are done
  ("no data", or data but blank), for a request with no sign of life for 30 s ("stalled"; slow
  but alive requests are waited for), or for no request within 15 s. `InPageOpenFallback` then
  loads the address: at once for "blank" / "no data" (YouTube answered, but nothing came), and
  for network / no answer (requests ended without any HTTP answer) / stalled / timeout at once
  when `NetworkMonitor` is online, else when it comes back (up to 5 min); only for the last
  open, while it is still wanted. If the page of a failed open comes after all (YouTube Music's
  last retry, a stalled request that finished; on m.youtube once drawn), the page reports
  `onOpenArrived` and a waiting fallback is dropped instead of reloading a playing video. On
  YouTube Music a failed open is not reported once the page shows another song ('moved on').
  Each open is numbered and registered *before* `evaluateJavascript` (offline, the report
  arrives ~45 ms later, before the call's answer); the late answer and the 1.5 s address check
  act only while that open is still the current one (`isCurrent`: a second tap within 1.5 s was
  replaced by the first video). `openInPage` answers 'watching' for a second tap on the open
  being watched (keeps the fallback) and 'no' rather than 'same' for a video whose page never
  came. YouTube's own retry recovers short drops (6 s), so the fallback mostly acts on longer
  ones (seen on the emulator with 25 s). `internals.openWatch()` shows the counts. The Shorts
  tab coming into view cancels a looked-after open (`InPageOpenFallback.stillWanted` includes
  `!shortsShown`), or it loaded and played behind the tab; such a video's card then shows a
  blank page until the video is tapped again (`openInPage` answers 'no').
- **A closed mini-player stays closed.** `_miniPlayerDismissedFor` is cleared only when the
  player page actually gets an address (`openInPlayerNow`, `openLink`'s music branch,
  `retryBotCheck`); a Short going to the Shorts tab, or a page going to the browse page, leaves
  a closed video closed (clearing it earlier brought the closed card back, kept the page running
  and revived a waiting open).
- **Kotlin initialises properties in textual order.** A `BrowserController` field that a
  collector started in `init` reads must be declared before `init`; a `by lazy` declared after it
  is still null there (two start-up crashes, December 2026). A "stopped unexpectedly last time"
  card with a NullPointerException at `BrowserController.kt:279` or `:295` (`InPageOpenFallback`,
  `Lazy.getValue()`) comes from data of a build of 24 Dec 2026 (versionCode 901), not from a
  current build.
- **One collector per coroutine.** A StateFlow's or SharedFlow's `collect` never returns, so
  nothing after it in the same `launch { }` block ever runs. Give each collector its own `launch`.
  Merging two branches that each append a collector to the end of the same block makes exactly
  this, with no conflict: "Show dislike count" never reached a video opened in the loaded player
  page because its collector sat after the lyrics' one (found 25 Dec 2026, `PagePushTest`).
  `BrowserController` can be built under Robolectric (`Robolectric.buildActivity` of a
  `ComponentActivity`, plus the ViewModel); a shadow extending `ShadowWebView` records every
  `evaluateJavascript` call (`ScriptLogWebView` in `PagePushTest`; Robolectric's own keeps only the
  last).
- **Unit tests hung for good on Windows** (found 26 Dec 2026; `ContinueVmTest.setUp`, later
  `MusicPageRouteTest`, every thread idle). Robolectric keeps statics from test to test, so the
  app's one DataStore lived on from the first test. DataStore runs an edit's transform in the
  caller's context while holding its write lock, and the ViewModel's start writes a preference from
  the main thread (`dropRemovedSettings`): when a test ended before that main-looper task ran,
  Robolectric emptied the looper, the task was lost, the lock stayed held, and the next preference
  write in any later test waited forever (a race: a busy PC loses it, GitHub's runner had not yet).
  `PendingPrefsWriteTest` reproduces it. Now `FreshAppSingletons` (a Robolectric
  `TestEnvironmentLifecyclePlugin` in `META-INF/services`) gives every Robolectric test a fresh
  DataStore (`PreferencesStore.resetForTests`), database, sync engine, lyrics service and channel
  pictures file before its Application is made; add any new process-wide singleton there. Guards:
  `HangGuard` (a rule in every test that builds a ViewModel or BrowserController; add it to new
  ones) fails a test after 2 minutes with a thread dump, and Gradle stops a test task after 30
  minutes. JUnit's own `Timeout` rule moves the test off Robolectric's main thread: do not use it.
  **A run that ends with "Process 'Gradle Test Executor 1' finished with non-zero exit value 10"**
  (found 28 Dec 2026): the app's crash handler (`CrashReports`, installed by every test's
  Application) hands a crash on to the handler before it, and with none ends the process with
  `exitProcess(10)`; Android always has one, the test JVM has none. Work a test left running (a
  ViewModel's progress write on `Dispatchers.IO`, which clearing the ViewModel does not stop once
  it is inside a query) met the database FreshAppSingletons had closed for the next test, and its
  uncaught "connection pool has been closed" ended the whole run, at a test that changed with
  timing. FreshAppSingletons now puts `TestUncaughtHandler` behind the app's handler (it prints,
  as the JVM would, and the run goes on; `UncaughtInTestsTest`), before every test in place of an
  earlier test's crash handler, matched by class name: Robolectric loads the app's classes once
  per SDK sandbox (tests run on 28, 30, 33 and 35), and a handler from another sandbox failed the
  `is` check and was nested instead. Such a line in a test's output
  is work that outlived its test, not that test's failure.
- **YouTube Music songs open inside the loaded page too** (December 2026). With YouTube Music
  loaded in the player page, `open` asks it to navigate itself (`openInPage` → the `yt-navigate`
  event its own links send, with a `watchEndpoint`: `videoId`, `playlistId` from `&list=`,
  `startTimeSeconds` from `&t=`). The address changes within ~50 ms, so the 1.5 s fallback to
  `load` cannot misfire on a slow connection. Measured on the emulator on Wi-Fi: playing after
  1.1-1.3 s instead of 2.1-2.5 s with a reload; the queue, player bar, notification and history
  follow. The same song with another list (a radio) loads that queue without restarting the
  song. Every song the app opens also gets `startWhenReady`: YouTube Music on a slow connection
  loaded a song and left it at 0:00 in state -1 (unstarted); for 2 minutes a song that never
  started (state -1 or 5, not a pause) is started once it can play. The emulator's slowed
  mobile data (`adb emu network speed umts/edge`) stalled far below its nominal speed (2 KB in
  20 s), probably QUIC through the emulator; do not trust it for comparisons.
- **YouTube Music pages open inside the loaded page too** (26 Dec 2026, the owner's report from
  build 51: a search result paused the song a moment and it came back without its bottom bar; on
  the emulator the song stopped and its mini-player closed). Loading a music.youtube.com address
  ends the website and its song. With a finished YouTube Music page in the player page, the Music
  tab's search, suggestion and recent-search taps, artist taps (`openMusicArtist`, Recap, Speed
  dial), album and playlist taps (`openYtmItem`) and pasted music page links go through
  `BrowserController.openMusicPage` → shield.js `openMusicPage(url)` ('ok' / 'same' / 'no'): a
  `yt-navigate` with YouTube Music's own endpoints (`searchEndpoint {query}`; `browseEndpoint
  {browseId}` with `browseEndpointContextSupportedConfigs.browseEndpointContextMusicConfig.pageType`
  for artist / album / playlist pages; read from its links over CDP, its search box navigates
  internally and sends no DOM event). The song keeps playing with YouTube Music's own player bar;
  artist pages end up at `/@handle`. YouTube Music sends `/youtubei/v1/search|browse` ~10 ms after
  the event but moves the address only when the answer arrives (~1 s on Wi-Fi), so the fallback
  watches the request, not the address (`musicPageGoing()`: yes / waiting / failed / network / no,
  from the player page's fetch wrapper; `browser/MusicPageOpen.kt`): it loads the address (restarting
  the playing song) only when after 1.5 s nothing went, on an error answer, on no answer while
  online, when the network comes back (up to 5 min) or after a minute on the way; before that it
  asks inside the page once more (`openMusicPage(url, true)`). Offline, YouTube Music's failed
  search still moves the address over the old results and never asks again, hence the second ask.
  A separate bridge entry from `openInPage`, so `config.hold` (downloads standing in) stays. Still
  loaded as before: a YouTube video in the player page (it stops), nothing loaded yet, a page
  still loading or a load error being retried. Back from a page opened this way goes to the music
  home (the visit starts there); search recording, the 60 s unrecorded artist search, `revisit`,
  `MusicMinimize` and the swipe are unchanged; expanding YouTube Music's bar pushes `/watch`, so the
  down arrow and swipe go back to the page. An earlier song open still looked after is dropped,
  and a closed mini-player stays closed (its mark is cleared only when the page is loaded,
  `onPlayerPageReplaced`).
- **Live floating mini-player** (`ui/components/FloatingPlayer.kt`, `floatProgress` in
  `MainActivity`). A minimized YouTube video (web playback, a /watch or /live page, not a song,
  download, Short or a closed one: `canFloat`) is not hidden under the tabs: the player page stays
  on top (z 2) and is scaled from its top left, moved to the card at the bottom right and clipped
  to its top 16:9 (`FloatingClipShape`), so the live video plays in the card. Compose hit-tests the
  clipped layer, so touches outside the card reach the tabs. The card's controls are a separate
  overlay (z 2.5): a tap expands; a swipe down past half its height, or sideways past a third of
  its width, closes it (`cardDrag` moves the page layer and the overlay together; its callbacks go
  through `rememberUpdatedState`, the gesture handler outlives recompositions). Everything else
  keeps the mini-player bar. In PiP the layer must be reset to
  identity explicitly (an early return keeps the last scale). When `canFloat` turns false (closed,
  a download or YouTube Music took over) the card goes down and out and the page returns under
  the tabs.
- **Fixes from the bug hunt** (26 Dec 2026, merged in 5a0e44e; the owner's decisions).
  - **Card sideways.** `FloatingPlayer.videoRect(pageWidth, pageAreaHeight, pageTop)` is the
    video's place on the page: the top 16:9 upright, the 16:9 picture in the middle of the page
    area sideways (m.youtube's player fills the WebView's height; `BrowserScreen` reports it with
    `onPageAreaHeight`, read live). The card is at most 30 % of the screen high
    (`MAX_HEIGHT_FRACTION`); a 360 dp card sideways reached Home's chips.
  - **No connection notice** (`ui/components/NoConnectionMessage.kt`, in `BrowserScreen`'s notice
    slot, opaque over the page with its text in the video's 16:9 slot; player page and YouTube
    Music's song screen). `PageLoadRetry.failure` is `Failure(url, timedTries, loadsWhenOnline)`
    and its text follows it ("Trying again", "It will load when you're back online", "Tap Retry
    ..."). After the 2-minute deadline the timed tries stop but the notice stays. Reloads (timed
    or on a returning connection) happen only while `stillWanted(url)` holds
    (`BrowserController.pageStillWanted`: `InPageOpenFallback.stillWanted` for a video or song;
    another page only needs the Shorts tab not in front), so a closed video does not start behind
    the tabs, and on a returning connection only within `NETWORK_WAIT_MS` (5 min) of the failure
    or of Retry; later only Retry (`retry()`) loads. Do not tie Retry to `browserState.isLoading`
    (the timed tries keep it busy; it showed a 1.2 s spinner and is never disabled). For an
    in-page open waiting for the network, `InPageOpenFallback.notice` drives the same message while
    the address names that video (m.youtube shows an empty page there); it clears on a new open, a
    load, arrival or when no longer wanted, and after `WAIT_MAX_MS` offers Retry only
    (`retryOpenNotice`). The notice reads `networkOnline` inside its own lambda, not at the top of
    `StreamShieldApp`.
  - **Downloads.** Deleting a finished download asks first ("Delete download?"; cancelling one
    still coming does not). Deleting the one in the downloads player stops it and closes its
    mini-player (`DownloadPlayback.isPlayingItem`: source OFFLINE and `offline:<id>`).
  - **Live streams** (`WebVideoState.bestDurationSec` is 0 while `isLive`) are stored with length,
    position and watched share 0 (`rememberVideo` / `recordProgress` with `live = true`; it also
    clears an hour older builds stored), so never in Continue watching or resume; a position
    would be passed to `&t=`. `SubscriptionChips.isUnwatched` counts a played entry with no known
    length as watched (also imported history without lengths). A finished stream is an ordinary
    video.
  - **Captions only when chosen** (found 2026-12-26). For a muted start (the app's own page loads)
    of a video with `captionsInitialState` `CAPTIONS_INITIAL_STATE_OFF_RECOMMENDED`, m.youtube
    turns English captions on and saves `yt-player-caption-persistence` `true` when nothing was
    saved; the app's unmute then left them on for every video. `shield.js`
    (`captionsOffUnlessChosen`) saves `'false'` at document start where nothing is saved, and once
    (marker `ss-captions-reset`) turns an existing `true` into `false` (it came from the muted
    start or the old Ask caption fetch). The CC button's later choice is kept.
  - **Smaller.** The History "Pause history" row toggles from its words (`Role.Switch`, test tag
    `history_pause_switch`; the `FlareSwitch` only shows the state). Backup Export, Merge, Restore
    and failures show a 5 s banner with counts (`BackupSummary`, `ImportTexts.backupSaved` /
    `backupImported`); the dialog's counts use singular and plural. `VideoCard` is not clipped as
    a whole (the rounded clip cut a leading "j" in the channel line).
- **Motion values** (`ui/components/Motion.kt`) are the YouTube app's durations and curves; use
  them for new transitions of the player and pages rather than ad-hoc numbers. After a drag,
  animate only the remaining part (`remainingMs`), decelerating.
- **Sizes measured from the apps** (emulator, YouTube 21.x and YouTube Music 9.10.52, December
  2026; screenshots compared row by row, not by eye). YouTube's phone feed: thumbnails edge to
  edge with square corners, title 16 sp regular with lines 20 sp apart, the channel line about
  8.5 dp below, about 33 dp of space under each card, the "more" button three dots side by side
  (`OverflowMenu`; YouTube Music's rows keep stacked dots, `vertical = true`). You tab: section
  titles 18 sp bold, "History ›" opens the list, card titles 16 sp regular, thumbnails 8 dp
  corners, sheets 12 dp corners. YouTube Music's home: chips 32 dp, 14 sp, 10 dp inside, no
  outline; song rows 72 dp with a 56 dp picture (2 dp corners), title and artist both 14 sp,
  baselines 21 dp apart; columns leave the next one 16 dp; shelf titles 20 sp bold. Much of
  both apps' layout comes from their servers, so the decompiled values alone can mislead (the
  home chips' 40 dp / 16 sp values there are not what the live home shows).
- **Tab lists keep their place** (`ui/components/TabScroll.kt`). Each tab's own screen is
  wrapped in a `SaveableStateProvider` from a holder in `MainActivity` that lives outside the
  tabs (they leave the composition behind an open video), so a tab's main list must take its
  state from `rememberTabListState()` (saveable; scrolls to the top when the shown tab is
  tapped again). Anything that would reset the list when the screen comes back (a
  `LaunchedEffect` that scrolls to 0, `remember` of the page count) must be saved too, or
  coming back jumps to the top. Library sub-screens, downloads and browse pages are not kept.
- **Home's hiding top bar** (`ui/components/HideOnScroll.kt`) lies over the list and is only
  translated while scrolling (no relayout). Near the top it stays with the list's first item
  (the list registers through `rememberTabListState`; For you's first item is the always-present
  Continue card slot, a 1 dp sliver without a card, which reports its height with
  `Modifier.leadingSlot`, so the bar follows the first video near the top, also while a tap on
  the tab glides back to the top). The bar takes all touches on itself:
  without that, a tap on its empty part opened the card scrolled underneath.
- **Page tidying only when the page is seen.** `shield.js`'s heartbeat tidies the page (labels,
  "Open app" buttons, prompts, Subscribe/Like marks; it scans the whole page) only when
  `pageSeen()`: the app visible, `config.pageShown` (the player page not under the tabs,
  `playerPageCovered` from `MainActivity`) and not PiP. Otherwise it keeps the styles applied
  and still dismisses prompts that could hold playback. Becoming seen again tidies at once.
  Values shown only in Settings are collected inside its `AnimatedVisibility`, not at the top of
  `StreamShieldApp` (each change there recomposes the whole app).
- **A closed video is not kept alive.** The player page is kept "visible" in the background
  (`KeepAliveWebView.keepAlive`) only while a video or song is loaded and its mini-player not
  closed (or it plays again); closing the mini-player also ends the notification session. When
  `keepAlive` changes while the app is hidden, the WebView passes the real window visibility on
  to Chromium (it was told VISIBLE), or the page kept running at full speed (~7% of a core).
- **A paused page rests after 2 minutes** (idea 4, E6, the owner's approval of 28 Dec 2026;
  `ui/PageRestRule.kt`, its KDoc is the rule). A video or song paused *by the user* (or ended)
  with the app hidden, not in PiP, the service not told "playing" (the 30 s autoplay gap, the
  holds of a player switch, a seek's buffering), no stand-in waiting and no song armed for the
  background saved songs, for 2 minutes without a break: `playerPageResting` turns true and
  `BrowserController` stops keeping the page alive (`PageRestRule.keepAlive`; the saved songs'
  `playerPageWake` still wins). Measured before: 0.8-1.0 % of a core paused in the background.
  A pause the user did not ask for (a call took the sound) never rests, so Chromium's own resume
  works. **Wake before play**: every path that may start playback on the page calls
  `BrowserController.wakePage()` first (`play`, `togglePlay`, `next`, `previous`, so every
  `PlaybackCommand` from the notification, lock screen, headset, widget and PiP; `open`, `load`,
  `loadAndStart` (the way back from downloaded songs), `loadKeepingMusic`, `musicQueueAdd`,
  `refreshPage`, the native player's hand-over `nativeFellBack` / `handToPage` (also after a
  wait for the network) and its next video `advanceFromNative` (its end with Autoplay, and Next),
  and `PageLoadRetry`'s own reloads (a timed try, the network back, Retry: its `beforeLoad`;
  review of idea 4, a queued video loaded offline and retried minutes later started in a resting
  page)). It sets `keepAlive` at once, from the current values (the collector follows), and
  starts the 2 minutes again (a play that never reports rests again 2 minutes later); when that
  woke a hidden page, everything sent to the page for `WAKE_SETTLE_MS` (150 ms) waits and goes
  in the order sent (`evaluateAfterWake`: page commands, the in-page open, the native hand-over,
  YouTube Music's queue and pages, the config; a PAUSE right after a PLAY stays after it), so the
  play reaches a page Chromium already shows. `wakePage` reads `keepAlive` before the VM's wake:
  the keep-alive collector can run inline when `playerPageResting` drops (Main.immediate, a call
  from outside a coroutine), and read after it the page counted as alive already, so nothing
  waited (found by `PageWakeTest`). A new play path must call `wakePage()` before it
  reaches the page, and send through `runPageCommand` / `evaluateAfterWake`, not
  `webView.evaluateJavascript`. The VM's
  `playbackInputsChanged()` re-decides after each player report, service re-sync, gap end and
  stand-in change; anything new that holds the service "playing" must be in
  `pageRestInputs().servicePlaying`. Diagnostics "Idle" shows it (a rest counts only where it
  changes something: background play on, the mini-player not closed); logcat "Player page:
  resting" / "awake" / "woken to play" ("kept alive to play" when the page was not kept alive for
  another reason, e.g. downloads giving the music back). Test on a device: pause, Home, wait 2+ min (`dumpsys gfxinfo` / top
  shows the renderer idle), then Play from the lock screen, also after `dumpsys deviceidle
  force-idle`; `PageWakeTest` / `IdleDrainVmTest`.
- **The one-second loop runs only when needed** (idea 4, E7; `ui/TickNeedRule.kt`, its KDoc is
  the rule). `fallbackTick`, `upNextListenTick`, `sleepTick` and `stillWatchingTick` ran every
  second for the process's whole life; now `ensureTicker()` (end of the ViewModel) starts the loop
  when a need may have begun (player reports, `resyncService`, the gap's end, the stand-in's
  start, end and way back, and a collector on visibility, PiP, source, sleep timer, the question,
  the armed song and the settings) and it stops after a tick that finds none: the sleep timer
  counting, "Still watching?" asked or on while playing (on by default: anything playing runs
  it; the gain is when paused or idle), the stand-in or background saved songs
  playing, a song armed/prepared, YouTube Music playing on the page, the stand-in waiting for a
  start (`notPlayingSince` set and not yet decided for that song), and 76 s after YouTube Music
  last played (the up-next cache's 15 s refresh must see the 60 s stop; the loop's end also
  refreshes once; a wall clock moved back closes that window, `TickNeedRule.sinceMs`). A state that a tick needs must be one of these, and setting it must call
  `playbackInputsChanged()` (or be a flow in that collector), or the loop may not be running.
  The stand-in's need is its session (`fallbackActive`, paused included): closing the downloads
  mini-player after a stand-in or background saved-songs run ends it (`dismissMiniPlayer` →
  `endFallback`), or the loop ran for good with nothing playing (idea 4's emulator test;
  `IdleDrainVmTest`). Nothing between the loop's last check and `tickJob = null` may suspend. The other
  `while (true)` loops were left: the update check wakes hourly, the Continue look waits only
  while a card shows.
- **Saving only in `onStop` is not enough.** With a video playing, Home turns the app into PiP
  (paused, not stopped), and the process can end without `onStop` ever running. Channel pictures
  (`ChannelAvatars`) are therefore also written a minute after new ones arrive; they were lost on
  the emulator before that.
- **Search hides the bottom tabs** (`HideTabsWhileShown`, `TabsCover`), as in the YouTube app;
  the floating card then sits at the bottom (`cardRect(tabsShown = false)`), above the keyboard.
- **Theme setting** (`ThemeMode`: match the device (default), light, dark; the old `dark_mode`
  switch, if set by hand, maps to light or dark). On Android 12+ `UiModeManager.
  setApplicationNightMode` follows it, so the window theme (`values`/`values-night`) and the
  WebViews' `prefers-color-scheme` match. YouTube's server draws m.youtube.com light or dark
  from bit 0x40000000 of `f6` in its `PREF` cookie; its page script corrects that bit only for
  the next load, so `YouTubePageTheme` sets it when the app's theme is known or changes, the
  browse page reloads, and the player page (it may be playing) loads the next video afresh.
- **Monochrome: no accent colour** (`ui/theme/Color.kt`, the owner's choice of 26 Dec 2026,
  after the logo's five-colour gradient read as confetti and a day of "one coral"). The logo
  (launcher icon, the top bar's logo) and the pictures (thumbnails, covers, channel pictures and
  their letter stand-ins) are the only colour; error and warning (`CrimsonError`, `AmberWarning`)
  keep theirs, and so do the colours YouTube draws in its own pages and SponsorBlock's category
  marks.  "Done" marks are not green (`EmeraldSafe` is gone): the downloads player's downloaded
  tick (`DownloadedLine`) is the secondary grey. `primary` and `tertiary` are the text colour,
  `AccentOnBlack` #F1F1F1 on black and `AccentOnCream` #0F0F0F on the cream, with `onPrimary`
  the background colour (#0F0F0F / the cream #FCFAF4); every container and inverse colour is
  a neutral grey, and none equals primary (SettingsPagesTest checks). `colorScheme.primary`
  is what used to be the accent: switches that are on, progress (thumbnails, downloads, the
  mini-player), sliders, the update dot, filled buttons. Text on such a fill uses `onPrimary`;
  on `inverseSurface` (the status banner) use `inverseOnSurface`, not primary. A state shown
  only by colour needs another cue now: weight, a check, a filled icon, the label's words,
  YouTube's inverted chip (selected chips and the speed sheet's selected preset: white with
  #0F0F0F text on black, #0F0F0F with cream text on the cream). Values at a row's end ("Off",
  "1.5x", "Auto") are the secondary grey (`onSurfaceVariant`, #AAAAAA / #606060), regular
  weight; links (`RowLink`, "Learn more", the times in Ask's answers) are the text colour,
  medium weight and underlined; text buttons are the text colour. `ui/components/FlareStyle.kt`:
  `Modifier.flareTint()` (content drawn, then primary SrcAtop in an offscreen layer; only on
  the normal background and cards) and `FlareSwitch` (Material's size and Switch semantics; on:
  a #F1F1F1 track with a black knob on black, a #0F0F0F track with a cream knob on the cream;
  off: a #1F1F1F / #EFEEE8 track with a #757575 / #7A7873 outline, 4:1 against the card; also
  in Library and the speed sheet); the names stay from the gradient days. Dark Settings cards
  are `SettingsCardDark` #141414 without a shadow (distinct from `surfaceVariant` #1A1A1A),
  the top bar plain black. The Ask star in the page (`ASK_DARK` / `ASK_LIGHT` in `shield.js`:
  #f1f1f1 / #0f0f0f, a faint 12% / 8% disc) and in the app (`FlareSparkle`) are the plain text
  colour; the SponsorBlock chip is white on its dark pill (its Undo bold white, no blue); the
  music widget's play button (`colors_widget.xml`) is #F1F1F1 with a black icon at night and
  #0F0F0F with a white icon by day (`widget_preview.xml`, drawn before Android 12, has fixed
  light colours). Left in colour on purpose: SponsorBlock's category colours (the seek-bar
  marks and Settings' legend dots), the LIVE badge's red and the Recap share picture (drawn as
  a poster in the logo's colours). A video liked in the app shows on YouTube's Like button as
  a filled thumb in the button's text colour (the owner's choice, 26 Dec 2026; it was blue):
  see "Like / Dislike buttons".
- **The light theme's cream** (`#FCFAF4`, the owner's choice) is in three places that must match:
  `DaylightBg` in `ui/theme/Color.kt`, `CREAM` in `shield.js` (light m.youtube pages: the page
  background, found white once YouTube's styles apply, is turned cream with `html.ss-cream`),
  and `window_background_light` in `res/values/colors_window.xml`. The other light greys are the
  cream darkened by YouTube's see-through black steps (5%, 10%...). Dark is always pure black
  (owner's choice; no separate switch): dark m.youtube pages (#0F0F0F) get `html.ss-black`.
- **Material `Surface` gives its children its own size** (`propagateMinConstraints`). The black
  strip behind the status bar on video pages was a direct child: it became screen-sized, sat
  under everything and never showed (invisible in the dark theme, a white status bar in the
  light one). It is now drawn last, in a `Box` of its own (`StatusBarStrip`), as tall as the
  screens' top inset (`WindowInsets.safeDrawing`, which pads them), so it meets them also where a
  camera cutout reaches below the status bar (`StatusBarStripTest`). The 5 px cream line above
  the video in the light theme (final checks of 28 Dec 2026) was not that inset (63 px for both
  on the emulator): it was the player screen's 2 dp loading slot above the WebView
  (`FloatingPlayer.PAGE_TOP`), drawn in the cream background. `PageLoadingSlot` (BrowserScreen) is
  black in both themes, its bar in the dark theme's colours on the light one (`PageLoadingSlotTest`
  reads the pixels); the page, the placeholder and the floating card did not move.
- **Theme colours must not collide.** Material picks a surface's content colour by exact colour
  match (`contentColorFor`): a container colour equal to `surfaceVariant` got grey
  `onSurfaceVariant` text (the mini-player did). Keep `surfaceVariant` distinct from every
  `surfaceContainer*`, and `primary` (the text colour since the app went monochrome) distinct
  from every container, background and `inverseSurface`, or pass `contentColor` explicitly.
- **Measuring on the emulator.** After hours of use the emulator ran short of memory (swap in use)
  and every video start got 1–2 s slower, for every build. Cold-boot it (`-no-snapshot-load`)
  before comparing builds, open a fixed link (VIEW intent) rather than "the first History item"
  (autoplay changes it), and alternate the builds. An emulator keeps the PC's DNS servers from
  when it booted: after a VPN on the PC is turned on or off, every name lookup in it can fail
  (`ping m.youtube.com`: unknown host) until it is cold-booted again (2026-12-24). Gradle's build
  cache once packaged a debug APK with versionCode 1 despite `-PversionCode` (check with
  `aapt2 dump badging`). The emulators' YouTube app is signed in to an account: do not swipe or
  play there for comparisons (it adds to that account's history).
- **Do not start Gradle with little memory free** (2026-12-25). An emulator froze when a Gradle
  build began with 3.6 GB free while two emulators and another Gradle daemon ran. Keep 4 GB free
  before a build, and stop the other daemon. The cure was `adb emu kill` and a cold boot; the app's
  data was put back with the network off, so nothing synced or fetched over it.
- **Layout after PiP/fullscreen.** YouTube sizes its player in JavaScript. After PiP or fullscreen
  transitions, call `nudgeLayout()` or the player stays cropped. Closing the PiP window stops the
  app before (Android 17) or just after PiP ends, so the nudge for leaving PiP can run while the
  page still has the PiP window's size; `shield.js` nudges once more when the app is shown after a
  PiP that ended while hidden (either order; a PiP expanded to the app is not nudged again later).
  Without it the paused video once stayed smaller than its slot (a black strip right and below).
- **Two pages, one player.** Only the player page plays. The browse page refuses playback and
  hands video taps over; the player page hands channel, playlist and search links to the browse
  page. Keep the routing in `shield.js` and the URL fallbacks in both controllers in step.
- **Subscribe buttons.** YouTube's markup changes; on m.youtube the button sits about eight levels
  below the row with the channel link (see the `deepSub` test). Subscribe taps log
  `[StreamShield] subscribe tap {…}` with the button's ancestry to the console (logcat), which
  shows what to match when a channel cannot be identified. m.youtube's search result channel card
  (December 2026) puts the name's `<h4>`, `@handle` and subscriber count inside one channel link;
  `channelNameIn` takes a heading inside a link before the link's whole text (it stored
  "NASA@NASA15.2M subscribers").
- **Shorts.** RSS feeds link Shorts as `/shorts/…`; `feed_items.isShort` keeps them out of For you.
  Home's lists always drop them; the Subscriptions tab and YouTube's pages follow Hide Shorts
  (`config.hideShorts`, on by default). On m.youtube (December 2026) search shows Shorts as
  `grid-shelf-view-model > ytm-shorts-lockup-view-model`, and channel tabs are
  `yt-tab-shape[tab-title]` without a link (the Shorts tab's address is only in the browse
  response, ending in `/shorts`). `shield.js` hides them by stylesheet under
  `html.ss-hide-shorts`, plus `.ss-short` marks from `markShorts` (only when `pageSeen()`).
  The page's own parts (title, channel and action area, metadata carousel, channel headers,
  Subscribe/Like holders: `SHORTS_PAGE_PARTS`) are never treated as a Short's item, a grid with
  `/watch` links keeps its videos, and `/shorts/…` and `/@x/shorts` pages are left alone.
- **The Shorts tab** (December 2026, owner's request; `AppTab.SHORTS`, third of five, only while
  Hide Shorts is off; rules in `ui/ShortsTab.kt`, screen `ui/screens/ShortsScreen.kt`). It is
  m.youtube.com's own Shorts player in a third WebView (`ShortsPageController`), made the first
  time the tab shows and let go 5 minutes off the tab, when the app goes to the background on
  another tab, on `TRIM_MEMORY_RUNNING_LOW`, or when Hide Shorts turns on; it comes back at the
  same Short. Sharing the player page would throw away a minimized video or song. Measured on
  the emulator: Shorts playing = app 249 MB + renderer 310 MB PSS, against 213 + 180 MB on Home.
  Android 14+ freezes the cached app, so the 5-minute timer then fires on return.
  - The page: one `<video>` moved through a transform carousel (`#carousel-items`, a CSS
    transition on release), the address replaced, not pushed; the player response is prefetched
    for one Short ahead, which overwrote `shield.js`'s single `details` (Subscribe lost the
    channel id), so details are kept per video (`detailsFor`, last 8). YouTube rebuilds the
    overlay (`ytm-reel-player-overlay-renderer`) 0.1-0.3 s after each swipe; the app's Dislike
    copy and thumbs are put back from a MutationObserver on `#carousel-player-slot
    .video-wrapper` (childList, subtree; measured ~9 callbacks per swipe, 0 idle). Ads are
    sequence entries with `adClientParams.isAd` (`isAdItem` drops them); the "Watch in YouTube
    app" dialog (`bkaEnforcementMessageViewModel`) is removed from responses;
    `adBreakHeartbeatParams` alone is not a blocked ad.
  - `shield.js` role `shorts` (section 17): no background play, backgroundable marking, app
    speed, autoplay, related lists, topics, whole-page tidying or missed-tap fixing (each swipe
    must stay cheap). Like (a heart on m.youtube, shown as a thumb), the app's own Dislike, Subscribe
    and Share are taken over by clicks only: touch and pointer events pass, or a swipe starting
    on a button dies. In a copy of YouTube's button, `c3-icon` redraws itself empty (WebView 159):
    use a plain svg. "Save to playlist" (an `<a role=menuitem>` to accounts.google.com) opens the
    app's save sheet (`onSaveVideo`). `shortsBack()` closes YouTube's sheets and search box
    (`#bottom-sheet`, `#searching` in the address) with `history.back()`.
  - The feed starts with the newest unseen subscription Short and puts the other unseen ones at
    the front of YouTube's first sequence (`shortsQueue`, up to 20); seen ids (400) are in
    SharedPreferences `shorts_tab`, cleared with the watch history. Playing Shorts records no
    history, play log or related lists; likes, dislikes and saves go to the library like any
    video's (and so count for For you, as Shorts liked in the player page already did).
  - One player at a time (`ShortsPlayback`): the tab coming into view pauses a playing video,
    song or download (also one that just ended or is between songs); coming back from the
    background, PiP or Settings never pauses it. Shorts never play in the background or PiP.
    Cold-start Shorts links and the bottom tabs wait for the stored settings
    (`preferencesLoaded`), or a link opened at start went to the player page and the bar
    redrew from four to five tabs. With Hide Shorts off, Shorts tapped under videos go to the
    tab (`PageBridge.onOpenVideo`, and `reportPage` for an address change without a link).
  - Keep-screen-on has a 5 s grace (each swipe pauses for a moment; toggling the window flag
    relaid out the app at every swipe), and channel pictures from the Shorts feed are not
    recorded (each batch recomposed the app).
  - YouTube's Shorts player empties its `<video>` when the page goes hidden and, when shown,
    reloads it at the same point, paused: a play sent before the page is visible (the app's
    PLAY_SHORTS in `onStart`, ~0.1 s early) was undone and the Short stayed paused after Home
    and back. In the shorts role `play()` waits until the page is visible and the video can
    play (at most 4 s after shown; `internals.shortsPlay()`). Check on a device: Home key,
    reopen, the Shorts page's video has `paused=false`.
- **Dubbed audio and translated titles** (found 2026-12-24). m.youtube's player starts the
  original track unless a dub was picked once; it then remembers the language (localStorage
  `yt-player-user-settings` key "484", and in memory across in-page navigation) and plays that
  dub on every later video that has it, AI dubs included. Clearing localStorage does not help
  in-page. With "Original audio and titles" on (`config.originalAudio`, default), `keepOriginalAudio`
  leaves only the original track's formats in the player response. Track kinds are in
  `adaptiveFormats[].xtags`, a base64url protobuf (`acont` = original / dubbed / dubbed-auto);
  ids end in `.4` original, `.3` human dub, `.10` auto-dub; `audioIsDefault` and
  `defaultAudioTrackIndex` do not decide the player's choice. Titles: the player response's
  `videoDetails.title` is the original, the watch-next response carries the translation, and
  lists carry only the translation. `https://www.youtube.com/oembed` gives the original and
  allows requests from m.youtube.com; list titles are looked up only within 30 days of a
  translated title seen under a video (localStorage `ss-titles-translated`, shared by both
  pages), at most 4 at a time, for items near the screen. Restored titles change YouTube's own
  text nodes (`setShownText`), never replace them: YouTube reuses list items.
- **YouTube's bot check** (`BotCheck.kt`, `BotCheckMessage.kt`, `onBotCheck`). m.youtube's errors
  now come as `errorScreen.playerInterstitialRenderer.content.interstitialViewModel`, with the
  "Learn more" link in `description.commandRuns` about 12 levels deep. `answer/3037019` is
  YouTube's general "Troubleshoot video errors" article, not a bot-check page. So a response
  counts only with status `LOGIN_REQUIRED`, no `desktopLegacyAgeGateReason` (the age gate), and
  either that article's sign-in section (searched as text, at any depth) or bot/unusual-traffic
  wording; the error-overlay fallback (`div.player-error-overlay`) needs the check's own phrase.
  The message shows only over the video it is about (`BotCheck.shownOn`) and only full size;
  Retry opens the video as a tap does, then reloads the page. The emulator never gets a real
  bot check: to test, `JSON.parse` a fake `LOGIN_REQUIRED` response over CDP with the video
  paused.
- **For you budget.** A related list is one light InnerTube `next` request
  (`recommend/RelatedLists.kt`, client MWEB, ~30 KB, 12 videos; measured 21 Dec 2026), not
  NewPipe's video lookup (5 requests, ~80 KB, two of them for the streams; still the fallback).
  The light request also works where YouTube's bot check stops NewPipe (the emulator). The
  player page hands over the related list of every video it opens (`onRelatedList`, from the
  watch-next response `captureNextVideo` already reads), so watched videos cost nothing. Each
  refresh fetches at most 12 related lists, 4 related-of-related lists, 1 search and the watched
  channels' RSS feeds (6 h); loading more fetches 6 + 2. Lists are cached a day and used for a
  week (`for_you.json`; page lists of non-seeds are kept for the 60 newest). The Music tab's For
  you fetches YouTube Music radios (`YouTubeMusicHome.radio`, `RDAMVM<id>`, 50 songs, ~27 KB):
  at most 8 per refresh, 5 more when loading more, plus the followed artists' RSS feeds (6 h);
  YouTube Music's queues come from the page for free (`onMusicQueue`). A new listener (fewer
  than 3 seeds) starts from YouTube Music's home songs, or the first songs of its first two
  playlists when the signed-out home shows playlists (it usually does).
- **How For you and Quick picks rank** (`ForYouRule` version 4, `MusicForYouRule` version 3, agreed
  December 2026; their KDoc is the specification). Relevance is a personalized PageRank walk over
  what YouTube relates (`RecGraph`: seed - listed video with place weight 1/sqrt(1+place), video -
  channel 0.5), not a count of lists. Seeds are grouped into interests (same channel, one listing
  the other, or 2 shared listed videos), each interest gets places in proportion to strength^0.7,
  and `RecOrder` fills places in a fixed pattern: Home `OOSNOSNOSNOS` (every third a subscription
  upload, 1 in 4 a channel new to you, as the owner chose), Music `OOON`. A kind with nothing
  left hands its places on, so with a small history more than 1 in 4 can be new. Discovery
  sources: neighbour channels (in 2+ seeds' related lists, never watched; their RSS), this week's
  videos for the 2 strongest Home topics (`RelatedLists.searchThisWeek`, filter `EgQIAxAB`), and
  for music each strong seed's "Related" page (`MPTRt_...`, named in its radio's `next` answer;
  "You might also like" and "Similar artists"). Quick exits (opened, played < 30 s and < 25 %,
  settled 10 min) are left out and lower the channel. Home and Quick picks are rebuilt when shown
  if older than 45 min and something was watched halfway since. Each refresh logs a one-line
  summary (`For you: ...`, `Quick picks: ...`) to logcat.
- **Softer dislikes** (`ForYouRule` version 6, `MusicForYouRule` version 5, agreed December 2026):
  each dislike or "Not interested" takes 0.25 x 0.5^(days since / 90) off its channel or artist,
  all of them together at most 0.5 (quick exits are separate); a channel with 2 or more disliked
  videos (an artist with 2 or more disliked songs) is no longer followed or suggested as a
  neighbour / similar artist, one dislike only lowers it; the disliked video itself never shows
  again. Diagnostics shows "Dislikes at the last update: N lowered, M left out" per list
  (`DislikeCounts`, saved with the lists).
- **Shorts count half** (`ForYouRule` version 8, 24 Dec 2026, the owner's decision: "make the
  contribution from like/dislike in a short be half of that in a non-short video"). A liked Short
  adds 0.5 instead of 1 to its seed strength and to its channel's score (likes still at most 3); a
  disliked Short takes 0.125 x the fade off its channel (the 0.5 limit stays) and counts as half a
  disliked video towards the 2 that leave a channel out (`SHORT_WEIGHT`). Saves count in full (the
  decision names likes and dislikes); "Not interested", quick exits, music and `RecRanker` are
  unchanged. A video is a Short when the library marks it (`videos.isShort`, never cleared): set
  from the Shorts tab, a /shorts/ address in the player page, a feed item with `isShort` (also at
  each feed save), the Shorts tab's seen list at every start (`markShorts`), and once from a sync
  field an older app kept (`markLegacyShorts`). Library sync carries an optional `"short": true`
  on watch and pli records (SPEC 3; watch merges it with OR); `fb` records carry none, so a Short
  disliked in the Shorts tab lowers For you only on that device. In Robolectric,
  `AndroidViewModelFactory.getInstance(app)` keeps the first test's Application: use
  `AndroidViewModelFactory(app)` when a test writes preferences first. Robolectric names each
  test's temp folder after the test method; on Windows a long test name pushes the database path
  past 260 characters and SQLite cannot open it (`SQLiteCantOpenDatabaseException`), so tests that
  open a database keep short names (about 60 characters or less).
- **Learned ranking** (`RecRanker`, `RecLearner`; Home rule version 6, music version 5). A Bayesian
  logistic regression per list on the logged score parts, prior = the rule (each part's weight
  centred on 1, impressions on -0.5, sd 0.5), fitted by Newton's method every 6 h at a refresh
  (`rec_model_home.json` / `rec_model_music.json`), used once 30 picks can be judged; each new
  list ranks with weights drawn from the posterior (Thompson sampling). The place in the list is
  learned as a nuisance and left out when ranking. Labels: good = opened from the list within a
  day and played at least half (or 10 minutes), or liked; an opened pick is judged 10 minutes
  after opening, one never opened after 6 hours; "Not interested" / dislike weigh 2 (3 let one
  rejection outweigh too much), an opening
  left at once 1.5. Feature names in `RecRanker.home()/music()` must match the keys the rules
  put in `features`; a saved model with other names is ignored and fitted again. Settings →
  Diagnostics shows each list's last 7 days and what was learned (`RecLearner.stats`).
  **Labels version 7 / 6** (December 2026, the owner approved these fixes from
  docs/RECOMMENDER-STUDY.md 4.2/4.3 and dropped the study itself; `RecRanker`'s KDoc is the
  specification): an opening counts only for the same list (`g`), page (`pg`) and surface
  (Quick picks: only taps in Quick picks; For you: taps in For you and in Home's chips that show
  its videos); openings logged before this match by id for any surface, for up to 90 days.
  "Not interested" / dislike count only within 24 h after showing, once (against the latest
  showing); "Don't recommend channel" weighs 2 against that channel's picks shown in the day
  before (`ch`). Left at once needs < 30 s and < 25 %. Likes count only within 24 h after
  showing. Other devices' playing within 24 h counts (`sync_heard.at`, local only). A video that
  never started, or a short play that was interrupted or stalled (`PlayInterruptions`), gets no
  label unless played again that day. Newton stops when a full step is < 1e-6 (step halving,
  Laplace at the final estimate); a failed fit keeps the last model (one log line, no retry for
  6 h, `clear()` resets that).
- **Play interruptions** (`recommend/PlayInterruptions.kt`, `play_events.flags`, database version
  6 with `MIGRATION_5_6`: `flags`, an index on `startedAt`, `sync_heard.at`). Bit
  `INTERRUPTED`: a pause the user did not ask for in the first 30 s while a call had the audio or
  the screen was off (so the system stopped it), or while another app's sound had it 1.5 s later
  (not while the offline player plays: `isMusicActive` also sees this app). A skip or pause from
  the lock screen, notification or headset, and leaving the app, are the user's own reactions.
  Bit `FAILED`: a wait for data of 3 s or more after the play really started (first frame, or
  playing and not waiting); a slow start is not a stall (a stripped pre-roll alone waits ~5 s)
  unless it took 15 s, or the play was left while starting for 3 s. Flags are written at once
  (`addPlayFlags`, at most once per flag and play). Quick exits and Music skips leave out plays
  flagged in the last 30 days. Recommendations read 90 days of plays through the index
  (`listenedTotalsSince`); `play_events` is kept whole for Music Recap (`recap/`, which reads one month or year of it through
  the `startedAt` index).
- **Home-screen music widget** (`widget/`, owner's decisions, 25 Dec 2026). Songs only
  (`WebVideoState.isSong`: YouTube Music's page, or a downloaded song), previous / play-pause /
  next, built with RemoteViews (no Glance): a 4x1 strip, resizable to a 4x2 card
  (`MusicWidgetViews`; Android 12+ maps sizes, older versions build `RemoteViews(landscape,
  portrait)` from `OPTION_APPWIDGET_MIN_HEIGHT` / `MAX_HEIGHT`). Phone figures: the strip is 50 dp
  high (a row is 51 dp sideways), the card 148 dp and picked from `cardMinHeightDp(fontScale)`
  (150 dp at normal text, more with large text; the old 110 dp threshold cut the card). Colours:
  `values(-night)/colors_widget.xml`.
  - **Updated only on change.** `updatePeriodMillis` is 0. The ViewModel's `syncWidget` writes
    `MusicWidgetStore` (`music_widget.xml`, out of backups) when the song or its play state
    changes, and the widget is drawn then, when `BackgroundPlaybackService` starts or ends, and
    when Android asks. "Live" means the service holds the song and runs in this process; the stored
    `pid` and process start time keep a dead process's "playing" from being shown
    (`MusicWidgetRule.aliveHere`).
  - **Buttons** are broadcasts to `MusicWidgetButtons` (not exported, `goAsync`). With a player
    they go through the service like the notification's buttons (`BackgroundPlaybackService.control`).
    Android 8+ stops a started service that is not in the foreground about a minute after the app
    went to the background (a song paused there loses its notification): the widget stays live while
    the app's players exist (`PlaybackCommands.hasListeners`), and Play / Next / Previous start the
    service again with `startForegroundService`, which a widget tap allows on Android 12+ (extra
    `EXTRA_FOREGROUND` with the song's name, so `startForeground` always follows). Android 14+ limits
    background starts further: after Android itself ended the app, the first tap may only switch the
    widget to its "app closed" look.
  - **Play when the app was closed** is an activity PendingIntent (`MusicWidget.ACTION_PLAY_LAST`
    -> `playLastSong`: the download if it is still on the phone, else the song on YouTube Music from
    its start); it is not acted on for a screen recreated from that intent
    (`MusicWidget.actsOnLaunch`).
  - **Cover** (`MusicWidgetArt`): the lock screen's cover (`service/SongCover.kt`, see "Song cover
    on the lock screen"), at 200 px; the widget asks for it only while a widget is placed, and is
    drawn again when a cover for its song is kept (`SongCover` listener). A finished load is kept
    only if that song is still the one wanted (an older, slower load once overwrote the current
    cover).
  - Robolectric measures text only with `@GraphicsMode(GraphicsMode.Mode.NATIVE)` (works on Windows
    with 4.16.1); legacy graphics gives every TextView one 35 px line (`WidgetLayoutTest`).
- **Two search histories** (December 2026, the owner's request). Home's searches are YouTube's:
  the synced `search_history` table, which feeds Home's chips and For you (the reviewed
  `ForYouRule`'s source E, the 2 newest searches of the last 14 days, now sees YouTube searches
  only; the rule is unchanged, its input changed). The Music tab keeps its own list in
  `data/MusicSearchHistory.kt`: SharedPreferences `music_searches`, the 30 newest, one per query
  whatever its case, newest first, written off the main thread. It is not synced and not in the
  app's backup file (Android Auto Backup takes it with `shared_prefs`). The search screen shows
  the newest 8 (`RECENT_SHOWN`) with an X each and matches what is typed against all of them. A
  music search is recorded when typed, when a suggestion or recent search is tapped, or when a
  `music.youtube.com/search` page is reached by typing in YouTube Music's own box
  (`handleSearchPage`). Never recorded: a pasted link, an artist tap that searches for the name
  (`openMusicArtist` -> `openMusicSearch(record = false)`; the page's address is also skipped for
  60 s), or a search page reached by Back (`BrowserController.reportPage` passes `revisit` when
  the WebView still holds pages after the current one; the player page only, Home's browse page
  still re-records on Back). Takeout and JSON imports skip YouTube Music searches
  (`SkipReason.MUSIC_SEARCH`: "Not imported: N YouTube Music searches"). You > History > "Search
  history - Clear" clears both, with sync's `clear` record for Home's (`searchesCleared`). Older
  music searches already in Home's list stay there. "Pause history" covers watch history only.
  `MusicForYouRule` does not read searches. YouTube Music's suggestions
  (`YouTubeMusicHome.suggestions`, WEB_REMIX, signed out) were checked live on 2026-12-25 and work;
  the answer has text suggestions (`searchSuggestionRenderer`, the query in
  `navigationEndpoint.searchEndpoint.query`) and a second section of artist and song rows that the
  app does not show. `parseSuggestions` is tested on a saved answer
  (`app/src/test/resources/search/ytm_suggestions_dua.json`).
- **ListenBrainz scrobbling was removed** (26 Dec 2026, the owner's decision: it needs an account
  token, and ListenBrainz listening histories are public). It was in test build 51 only.
  `data/ListenBrainzCleanup.kt` runs at every start (`StreamShieldApplication.onCreate`, four file
  checks when nothing is there) and removes what it left: the token store `listenbrainz.xml`, the
  waiting listens `noBackupFilesDir/listenbrainz_queue.jsonl` (and its `.tmp`), a one-time fix's flag
  (`offline_fixes.xml`) and the sender's unique work `listenbrainz_send` (a run that starts before
  the cancel finds no worker class: WorkManager marks it failed, no crash); `dropRemovedSettings`
  drops its two switches, and a backup that names them restores without them. `listenbrainz.xml`
  stays excluded from Android's backups until then. `isSong` (widget, Recap, recommendations,
  lyrics, the offline stand-in) and `play_events` were never ListenBrainz's and are unchanged.
- **Music Recap** (`recap/`, December 2026, owner's decisions of 25 Dec; `MusicRecapRule`'s KDoc is
  the specification). The Music tab's chart icon opens it over the music home (like Explore's
  pages): a calendar month or year in the phone's time zone, from this phone's music plays only
  (`play_events` with `isMusic`; other devices and imported history are not counted, and the
  picture says "on this phone"). Minutes include skips; a play counts from 30 s or when the song
  finished (an interrupted or stalled one, flags 1 and 2, from 60 s); top 5 songs by plays, top 5
  artists by minutes (" - Topic" folded with `artistKeyOf`); at least 10 plays or 30 minutes, else
  "Not enough listening yet". One period is read through the `startedAt` index
  (`OfflineDao.musicPlaysBetween`) when opened; nothing runs in the background and nothing is
  stored but the card's dismissal (`recap_dismissed`, not in backups). Nothing leaves the phone.
  - **The card.** In a month's first 7 days the Music tab offers last month's Recap until it is
    dismissed or opened (it goes on the 8th); no notification. In January the year's card comes
    first, then December's own card the next time the Music tab shows (`MusicRecapRule.cardPeriods`,
    `cardPeriod(now, zone, done)`: the first period after the stored key, so one key is enough).
    It is looked for when the Music home is composed and when the app comes to the front on it
    (`setAppVisible` calls `recap.checkCard()`). The chart icon opens the showing card's period,
    else this month so far, never last month just because it is a month's first week.
  - **Threads.** `RecapController`'s state is main-thread only. `playsChanged()` may be called from
    any thread (`clearWatchHistory` and sync's `forgetHistoryBefore` run on IO) and posts itself to
    `Dispatchers.Main.immediate`; a generation check drops a card read from before a clear. The
    card's dismissal is read from the stored DataStore value (`prefsRepo.preferencesFlow.first()`),
    not from the preferences StateFlow, which holds the defaults at a cold start (as Continue does).
  - **Share.** `RecapPicture` draws a 1080x1920 PNG with `android.graphics.Canvas` (the top song's
    cover only from a download's thumbnail or Coil's cache, with the network off) and sends it
    through the app's FileProvider (`${applicationId}.share`, `cache/recap/` only); Save to Pictures
    uses MediaStore (Android 10+). Files older than an hour (`RecapShare.KEEP_MS`) are removed
    when another is written; only the same period's file is overwritten. `MainActivity` calls
    `openingOwnScreen()` before starting the share sheet (Android 8-11 call `onUserLeaveHint` and
    would start PiP). An artist the library knows only by channel id counts in the "artists" number
    but is not listed (no "UC..." name on screen).
  - Tests: Coil's `execute` hops to the main thread, so a Robolectric test that waits in
    `runBlocking` must idle the main looper; androidx `FileProvider` compares paths with "/", so
    `getUriForFile` fails in Robolectric on Windows (the test makes the address by hand). It also
    keeps each authority's roots in a static map (`sCache`) while Robolectric gives every test a
    new cache folder, so on Linux the second test to make an address was refused (GitHub build 50
    failed on it); `RecapPictureTest` clears the map before each test. Test
    builds (and `DUMP`): `adb shell am broadcast -a com.example.recap.TEST_SEED_PLAYS --ei count 300
    --ei days 40` adds test plays, `--ez clear true` removes them, `--es card_date 2027-01-03` shows
    the card as on that day (reset with `--es card_date ''`, quoted inside `adb shell "..."`, or
    force-stop the app). Until cleared, those plays also count for smart downloads and
    recommendations; do not use it on a phone that syncs with a real post box.
- **What lists showed is logged** (`recommend/RecLog.kt`, `rec_home.jsonl` / `rec_music.jsonl`):
  each video or song the first time it is on screen in a list, with its place and score parts,
  and each one opened from the list. Batched in memory, appended on save, cleared with the
  watch history. Shown (`s`) lines carry the page (`pg`), the place when the page was made
  (`p0`; old lines have `p`) and a 64-bit FNV-1a hash of the channel/artist key (`ch`, 16
  zero-padded hex digits; readers accept older shorter values). Opened (`o`) lines carry the
  list (`g`), `pg`, `p0` and the surface (`sf`: `h` For you, `hc` Home's other chips, `q` Quick
  picks, `nr` New releases, `ff` Forgotten favorites, `sd` Speed dial). Only For you itself
  reports what is on screen: a pick passed over in Home's other chips (Recent, New to you,
  Watched, topics) is not "shown" and adds no impression (the owner's choice, 24 Dec 2026), so
  a chip opening ("hc", topics included) teaches the learner only when the pick was also shown
  on For you. Each list keeps the ids opened from it (`opened` in `for_you.json` /
  `music_for_you.json`), so a pick reported again when Home comes back is not counted as shown
  and skipped; a For you pick opened from a chip before For you showed it is never logged as
  shown afterwards (its shown line would come after the opening, and the learner would call it
  passed over).
  Each log is pruned when it passes 4 MB, down to 3 MB by bytes (also 90 days, 20,000 lines),
  reading only each line's `"at"`. The refit and Diagnostics read it with `RecLog.readCompact`
  (flat arrays, no map per row; the fit is identical; measured on the PC with 13,564 rows:
  16.6 ms and 5.8 MB live instead of 41.9 ms and 22.3 MB). `for_you.json` /
  `music_for_you.json` (with each pick's page and place) are written only when changed
  (`SavedFile`: a change counter and a 64-bit hash). "Watched" for recommendations is the time
  actually played (play log, the last 90 days: `listenedTotalsSince`), not the furthest point
  reached; for a video first watched before those 90 days it is the larger of the two, and it
  cannot be a quick exit. Each shown pick's title and channel/artist
  also go to `RecTitleLog` (`rec_home_titles.jsonl` / `rec_music_titles.jsonl`) in
  `noBackupFilesDir` (filesDir is uploaded by Android Auto Backup): newest line per video, 90
  days, at most 20,000 videos, cleared with the watch history, never in logcat. Nothing reads it
  yet: it is step 0 of the agreed AI plan (a word-match signal, then an on-phone embedding model,
  each tested in shadow on these past outcomes before it may change the order; nothing from the
  viewing goes to Gemini).
- **YouTube's topic pages** (`recommend/YouTubeDestinations.kt`, Home's Music, Gaming, Live, ...
  chips) are InnerTube WEB browse responses read by hand, signed out and without cookies. Each
  page uses other renderers (`videoRenderer`, `gridVideoRenderer`, `videoCardRenderer`,
  `lockupViewModel`), so the parser walks the whole response for them. Signed-out YouTube Home
  (`FEwhat_to_watch`) is empty and `/feed/trending` now resolves to it (Trending was removed in
  July 2025), so neither is used. Browse ids and params come from `navigation/resolve_url` of
  the pages' links (youtube.com/gaming, /podcasts).
- **YouTube Music's home shelves** (`recommend/YouTubeMusicHome.kt`) are InnerTube responses
  read by hand (shapes from the live site, October 2026). Continuations need the first
  response's `visitorData` as `X-Goog-Visitor-Id`, or YouTube returns an empty page. Loaded at
  most once an hour (and on pull-down), up to 6 pages.
- **Music tab Explore** (the compass; `MusicBrowseView` in `MusicScreen`, the `musicBrowse` page
  stack in the ViewModel, `YouTubeMusicHome.page`). YouTube Music's own `FEmusic_explore` and the
  pages under it (`FEmusic_new_releases`, `FEmusic_charts` with params, `FEmusic_moods_and_genres`,
  `FEmusic_moods_and_genres_category` with params, `FEmusic_non_music_audio`, "More" pages such as
  `FEmusic_new_releases_albums`), read like the home (WEB_REMIX, signed out; shapes December
  2026): the home's carousels plus `gridRenderer`s of `musicNavigationButtonRenderer` buttons
  (an `iconStyle` icon, or a `solid.leftStripeColor` for moods) or of tiles, chart places in
  `customIndexColumn`, and an empty `musicShelfRenderer` (Charts' country menu). None of these
  pages had continuations. The pages lie over the music home (which keeps its place) and must
  take every touch, or taps fall through to the home's cards. Kept in memory 30 min (12 pages).
- **YouTube Music's own ⌄ on a song** (`browser/MusicMinimize.kt`, shield.js `onMusicMinimize`,
  25 Dec 2026). For a song the app opened, YouTube Music's minimize showed its website home with
  its own player bar in the Music tab (a second music home), and Back there opened the song
  again. The page stops the tap on the arrow and reports it (a no-op bridge method on the browse
  and Shorts pages too); the app does what its Back does: back to the YouTube Music page the song
  was opened from in this visit (a search, an album, YouTube Music's home), else the app's music
  home with the song in its mini-player. An earlier song before it is never gone back to.
- **"Use the app" prompts.** YouTube Music shows them after a page load (pull-to-refresh, coming
  back to the app, autoplay opening the next song's page). `dismissAppUpsell` finds them by the
  app button's label or by a small dialog's own text about the app and presses its own Not now /
  Close (else hides it). While the app is hidden it runs only when a prompt could hold playback
  (`playbackMayBeHeld`), to keep the background heartbeat cheap.
- **YouTube's press and hold on the video** plays at 2x while the finger is down. When the app
  takes such a touch over (`PlayerDragLayout`, `FullscreenDragLayout`), the page gets a
  `touchcancel` and YouTube stayed at 2x; the page then reported 2x as the user's speed and the
  app kept it for every video (found 2026-12-23). `shield.js` (`holdTouch`) does not adopt a rate
  change while a finger is on the player, and a cancelled touch there puts `config.speed` back.
- **In-app updates** (`update/`; December 2026, owner's request: an Update button that downloads
  and installs; since 28 Dec 2026 **without any install permission**, the owner's wish "keep the
  update inside the app (no browser) and not show that warning"). The "Build APK" workflow
  publishes `version.json` next to StreamShield.apk on the "latest" pre-release and on each version
  tag's release (run number = versionCode, commit, its first line, APK size and SHA-256), and
  skips pushes that only change `*.md` / `docs/`, so a phone is never offered the same app.
  `UpdateRule` looks once a day (Settings → About & updates → Check for updates) and only in builds
  from GitHub (versionCode > 1; PC and AI Studio builds are 1).
  - **The download.** Update (`AppUpdater.update`) hands the channel's APK address to Android's
    DownloadManager (`SystemUpdateDownloads`; GitHub's redirect is followed, title "FTATube N",
    mime `application/vnd.android.package-archive`) and follows it once a second while it runs
    with the app in front (`POLL_MS`, nothing polls otherwise), every 20 s while DownloadManager
    holds it back or the app is hidden (`SLOW_POLL_MS`; at once when the app shows, `nudge`):
    progress on the card, "The download waits for a connection…" while DownloadManager pauses it
    or has not started it 5 s after it was asked for (`PENDING_HELD_MS`: a download asked for
    with no connection stays STATUS_PENDING and never reports a pause; review of 5ab6fb0, finding
    1), and then Cancel (the update button, `cancelDownload`; also when the last check found
    nothing to offer any more) and "Download in browser instead" (it may wait for hours; the check
    for a newer build still runs meanwhile; review of 18b0c68, U3). A download overtaken by a newer
    build meanwhile is removed once finished and never announced (`verify`; finding 3).
    No answer from DownloadManager (an exception) is never taken for "removed" (`look` returns a
    `Result`; 10 failed looks in a row say the download failed, keeping it for Try again), a
    download no longer wanted is removed rather than only forgotten, and Update waits for every
    removal under way before it starts the new one (`removal`, also after Cancel; else
    DownloadManager names the new file `FTATube-N-1.apk` beside the old one; U4). Ready while the
    app is hidden, a notification "FTATube update downloaded" opens the app (`notifyReady`, gone
    when the app shows or after the update; Android 8+ show DownloadManager's own only while it
    runs; U7). A hidden app's process is frozen by Android 14+ within seconds, so its 20 s look
    may not come: `UpdateDownloadReceiver` (DOWNLOAD_COMPLETE, which the download manager sends
    to the package itself; exported, it only makes the app look at its own stored download id)
    wakes the look at once (`downloadCompleted`, `goAsync` up to 9 s), and with no updater in
    the process (the app closed) posts "Open FTATube to check and install version N." and the app
    checks it when opened (`resume`; review of 5ab6fb0, finding 2; not yet seen on a device). Where it goes (`UpdateInstallRule.destination`):
    Android 10+ the public Download folder (`setDestinationInExternalPublicDir`: no storage
    permission from Android 10, and Files shows it under Download); Android 7-9 the app's own `Android/data/<package>/files/
    Download` (`setDestinationInExternalFilesDir`: the public folder needs WRITE_EXTERNAL_STORAGE
    there; Files still shows Android/data before Android 11). Finished, the file is copied through
    `openDownloadedFile` into `cacheDir/update` (deleted after) and checked: size, SHA-256 and the
    signer (`AppSigning.apkIsOfficial`); a bad one is removed with `DownloadManager.remove` and the
    card says why (`MISMATCH` looks at the version again). The id, build, channel, "checked" and
    file name are in the `app_update` preferences (`download_*`), so a download that went on with
    the app closed is followed or ready at the next start (`resume`), Update for a build already
    downloaded and checked reuses it, a ready file deleted meanwhile turns the card back to Update
    (`onAppShown`, `resume`, or Open Files downloads it again; `readyGone` also opens the file,
    because a file deleted behind DownloadManager's back, `rm` or another app, leaves the entry
    "successful": the update tester, 29 Dec 2026, Files opened an empty Download), and a download of an installed or replaced build,
    or of a channel left, is removed. `PackageReplacedReceiver` removes the download after the
    update.
  - **The install** (`UpdateInstallRule`, its KDoc is the rule; `InstallRoute`). The app may not
    start Android's installer itself: `InstallStart` refuses an install asked by a uid that does
    not declare REQUEST_INSTALL_PACKAGES. **Android's Downloads screen and its "Download complete"
    notification do not help either**: the Downloads provider passes the app that made the
    download as the asker (`EXTRA_ORIGINATING_UID`), and the install is refused without a word
    (logcat `Requesting uid <FTATube's uid> needs to declare permission
    android.permission.REQUEST_INSTALL_PACKAGES`). Seen on Android 13 (experiments E1, E2) and on
    Android 17 (28 Dec 2026, Medium_Phone_API_37.0, Google's package installer PIA V2: the
    Downloads screen listed the download as "FTATube 9002", and both its tap and the notification's
    tap were refused), although AOSP's Android 14+ `InstallStart` code takes the caller's uid
    (web.md 4.1 expected that route to work from Android 14; it does not on Google's build). What
    works on every version from 8 (checked on Android 13 and 17 with this code, Play images): the
    Files app opened at the folder **by storage path** ("Open Files": `ACTION_VIEW` of the
    ExternalStorageProvider document `primary:Download`, `MIME_TYPE_DIR`; it opened straight at
    Download on both; else the storage root, else `CATEGORY_APP_FILES`). Files (DocumentsUI,
    MANAGE_DOCUMENTS) starts the installer as itself: Android's "unknown apps" warning (Continue),
    then "Update this app?" (no screen to allow Files as a source came on Android 13 or 17: Files
    may install apps already). Both intents
    carry `android.content.extra.SHOW_ADVANCED` (`UpdateInstallRule.EXTRA_SHOW_ADVANCED`): before
    Android 11 Files hides internal storage unless asked, and could open at Recent or Downloads,
    where the tap is refused (review of 18b0c68, U1; Android 8-10 not checked on a device). So on
    Android 8+ the card says "Downloaded. Tap Open Files, then FTATube-N.apk in Download, then
    Update." (`readyNote`), and below it (`readyHint`) "Use the Open Files button: from the
    Downloads list Android won't install it. Android should ask to update this app; if it asks to install a
    new one, cancel." (U2: every place the Downloads provider serves refuses it without a word; U5:
    between the check and the tap the file sits where apps with the storage permission could
    replace it on Android 8-10, and Android's same-key rule then shows another package as a new
    app), and DownloadManager's notification shows only while it runs
    (`VISIBILITY_VISIBLE`, `notifyWhenDone` false: its "complete" tap installs nothing). Android 7
    has no per-app permission: Install opens the file itself (`ACTION_VIEW` of
    `getUriForDownloadedFile`), and the completion notification stays. Nothing opens by itself.
    Testing note: Android 17's DownloadManager could not reach the PC at `10.0.2.2` (connect
    timeout, the app itself could: local-network limits on the system downloader), so test builds
    for this use `-PupdateBaseUrl=http://127.0.0.1:<port>` with `adb reverse tcp:<port>
    tcp:<port>`.
  - **Fallback** (`UpdateFallbackRule`, its KDoc is the rule): a failed, cancelled (removed from
    its notification) or mismatched download, no space, no storage, Android's download manager
    off (`NO_DOWNLOADER`), Files not opening (`NO_INSTALL_SCREEN`): the card (You
    tab, and About & updates' version row) says why and offers Try again and "Download in browser
    instead" (`useBrowser`: `UpdateRule.apkUrl` in the default browser, `openInBrowser` through the
    manifest's `<queries>`, so the GitHub app does not take it; then `BROWSER_HINT`). The browser
    link also stays beside a ready download (the person's choice). Not offered for a download
    signed with another key (`NOT_OFFICIAL`) or when no browser opened. Before Update the card says
    how this phone installs it (`beforeNote`). `PackageReplacedReceiver` posts "FTATube updated"
    within a day of a download made ready or handed to the browser; a short note ("updated to
    version N") replaces it when the app is up already (`uiStarted`). To test on the emulator,
    install a PC build made with `-PversionCode=<lower than GitHub's>` (or `-PupdateBaseUrl`, see
    Update channels).
  - **Why no install permission: Google Play Protect (28 Dec 2026).** Play Protect blocked new
    files as a "Harmful app" (`JIT scan response: {"verdict":"POTENTIALLY_UNWANTED", ...
    "threatType":"generic_malware"}`). Measured on Google Play emulator images (Android 13 and 17,
    no account), each APK a file Google had not seen, installed with "Scan app" (verdicts are kept
    per file hash and shared by every device once given): with REQUEST_INSTALL_PACKAGES *and* the
    silent install (`setRequireUserAction(USER_ACTION_NOT_REQUIRED)` +
    `UPDATE_PACKAGES_WITHOUT_USER_ACTION`, builds 40-58), blocked every time (8+ files, any key; 41-57
    keep the safe verdicts they got when first judged, a fresh rebuild of 57's code was blocked).
    With the permission and no silent call: SAFE for several files (G, G4, H, H', H-e2e with the
    official key and older code, the release-final debug build re-signed), but BLOCKED for some
    fresh files of the release-final code (8656fd0): new-5502 (official key, debug) and
    rf-fast-named-8010 (fast) blocked; rf-debug-named-8011 and three more fresh fast files of the
    same code, key and signing (8012, 8013, 8014, re-signed with the same named key, apksigner v2,
    5,389,241 B each) SAFE: 5 safe / 2 blocked of 7 (fast builds 3 of 4), so a per-file risk not
    predictable from build type or key. **Without any install permission: SAFE every time**,
    also with the official key (E2b), with this route's code (18b0c68: dl-fast-named-8020, fast,
    named key; and fast-5604lo, the official key, scanned in the real flow below), and in every
    public report (about 10 other GitHub projects
    removed the permission to get rid of the same warning; ZEROCHILL found its DownloadManager-only
    build "safe" with its production key while its PackageInstaller updater, even with user
    confirmation, was blocked). So the manifest removes REQUEST_INSTALL_PACKAGES,
    UPDATE_PACKAGES_WITHOUT_USER_ACTION and REQUEST_DELETE_PACKAGES (`tools:node="remove"`, also
    against a library's manifest), there is no PackageInstaller session code and no
    `UpdateInstallReceiver`; the workflow's "Check the permissions" step fails a build whose APK
    (`aapt2 dump permissions`, which must list INTERNET or the step fails too) holds any of the
    three, or whose `app/src/main` code (comments left out) names `USER_ACTION_NOT_REQUIRED` /
    `setRequireUserAction`; `UpdateNoInstallPermissionTest` (source manifest and code) and
    `UpdateSafetyTest` (merged manifest) check the same. Never bring them back. Phones on builds
    56-58 update through their silent updater (they still hold the permission): it installs a
    permission-free file Google knows as safe without any dialog; Play Protect judges the new file,
    not the old app. Only a system-installer install with "Scan app" gives a verdict for a file
    Google has not seen (`adb install` of a new file is allowed unscanned); the logcat lines are
    Finsky's `VerifyApps: ... response=`, `overallScanResult` and `JIT scan response`
    (`response=9` / `overallScanResult 9` is "scan recommended", not the verdict).
    **The flow as measured** (28 Dec 2026, 18b0c68 fast builds 5603 -> 5604lo, Play images, no
    account): Android 17 (Medium_Phone_API_37.0): Update, "Downloaded…" in ~4 s, Open Files (Files
    at Download), the file, Android's unknown-apps warning (Continue; it came on every run, no
    "allow Files" toggle screen), "Update this app?" Update; for a file Google had not judged, Play
    Protect's "App scan recommended" -> Scan app (6-13 s) -> "This app looks safe" -> Install
    (`JIT scan response: {"verdict":"SAFE"}`), then "App updated"; 5 taps plus 2 for Play Protect.
    Android did not reopen the app (Files stayed in front); "FTATube updated" was posted and the
    APK left Download. Android 13 (Test_Phone_API33): the same 5 taps ("Do you want to update this
    app?"), installed within 2 s with no Play Protect screen (the file's verdict was cached,
    `chooseScanResult returning verdict 15`). Build 58's silent updater (with the install
    permission already allowed) installed the permission-free 5604 in 2 s with no dialog at all.
    **Device results of 5ab6fb0** (update tester, 29 Dec 2026, fast builds 5703 -> 5704 with
    `-PupdateBaseUrl`): Android 17 (Medium_Phone_API_37.0): progress with no buttons while running;
    the ready card with `readyHint`, Open Files and the browser link; held back (the server dropping
    the transfer) "The download waits for a connection…" with Cancel and the browser link, Cancel
    removed it and the card went back to Update; Update after Cancel and after a channel switch both
    gave `FTATube-5704.apk` (no "-1"); ready while hidden (Home 2 s after Update) posted "FTATube
    update downloaded", whose tap opened About & updates with the ready card; then 7 taps (Update,
    Open Files, the file, Continue, Update, Play Protect's Scan app ~10 s, Install), "App updated",
    the APK removed, "FTATube updated" posted, the app not reopened by Android. Android 13
    (Test_Phone_API33): the same in 5 taps, no Play Protect screen (cached verdict). Seen there: with
    the download finished while the app was hidden, Android 17's download manager left its own
    "FTATube 5704" notification (indeterminate, with Cancel) for 5+ minutes after the download, the
    check and the install: the platform's, not reproduced on 13, not fixed. Not seen on a device: the
    check running while held back, a download asked for offline (pending), the DOWNLOAD_COMPLETE
    receiver, Android 8-10's `SHOW_ADVANCED`.
- **Updates only for the official key** (December 2026). `AppSigning.OFFICIAL_CERT_SHA256` is the
  SHA-256 of the shared signing certificate (public); the "Build APK" workflow's
  `SIGNING_CERT_SHA256` must be the same value (its "Check the signing key" step stops a build in
  this repository signed with anything else). An update is offered only when the installed copy
  is officially signed (`officialKey == true`; null means "not known yet", so nothing is offered),
  and the downloaded APK's signer is checked before the card offers to install it (a file signed
  otherwise is removed from the phone). Read the downloaded file's
  signers with `GET_SIGNING_CERTIFICATES | GET_SIGNATURES` (`archiveFlags`): Android 9, 10 and
  the first Android 13 release read an archive's certificates only with `GET_SIGNATURES`, and
  the other flag alone refused every genuine update there. "Download in browser instead" leaves
  that check to Android's installer, which refuses an APK signed with another key over the app.
  The workflow's check reads the
  APK's digest with each installed build-tools (newest first) and Java 17/21/25: apksigner 37
  (on GitHub's runners since December 2026) prints "V2 Signer: certificate SHA-256 digest: …"
  instead of "Signer #1 certificate SHA-256 digest: …", which stopped build 48's run.
- **Update channels** (December 2026, the owner's decision "numbered releases + opt-in nightly";
  `UpdateChannel`, `UpdateRule`). Releases: `$REPO/releases/latest/download/version.json` and
  `StreamShield.apk` (GitHub's newest release marked latest, the newest version tag's; a 404
  before the first tag, or an empty file, means "No release yet", not a failure). Test builds
  (Settings → About & updates → **Test builds**, `nightlyUpdates`, off on every phone until switched on, in
  backups): the `latest` pre-release, the address every build before channels reads, so never
  change `VERSION_URL` / `APK_URL` (a 404 there is a failure: the pre-release is re-created on
  every push). versionCode is the run number in both, so no phone is offered a lower code; a test
  build newer than the newest release says "Newer than the latest release" and waits. That holds
  for newer *code* only because the publish job refuses a version tag that does not hold the
  newest test build ("Check that the tag holds the newest test build"): tag the tip of `main`, and
  push only the tag (the workflow creates the release; one made on GitHub's page first makes it
  fail). The last build seen and "Later" are kept per channel; switching during a download stops
  it and removes it, as it removes a finished one of the channel left; a switch checks the new
  channel at once (a download handed to the browser is left to it). Diagnostics' Copy and
  crash reports carry an `Updates:` line. To test, `-PupdateBaseUrl=http://10.0.2.2:<port>`
  (debug or `-PwebviewDebug=true` builds only; published builds read GitHub) reads
  `<base>/stable/…` and `<base>/nightly/…` (DownloadManager fetches `<base>/<channel>/StreamShield.apk`
  under the app's network security config, which allows 10.0.2.2 over http in test builds; "Download
  in browser instead" opens the same address).
- **Crash reports stay on the phone** (`diagnostics/CrashReports.kt`). The handler is set in
  `StreamShieldApplication.attachBaseContext` (content providers and WorkManager start before
  `onCreate`), chains to the previous handler, and writes at most the last 3 reports to
  `noBackupFilesDir/crash/` (out of Auto Backup), redacted (`redact`: file paths keep only the
  file type, links only a known host, the post box and any workers.dev address, e-mail addresses
  and long key-like values are replaced). Android 11+ adds `ApplicationExitInfo`. Nothing is
  sent: the You tab offers Copy report and "Report on GitHub", which opens the issue forms only.
- **Notices** (`update/ReleaseNotices.kt`, the extension's `lib/notices.js`): `notice.json` at the
  repository root, read from raw.githubusercontent.com with the daily update check, shape
  `{"notices":[{"id","text","platform":"app"|"extension"|"all","fixedIn":versionCode,"until":"yyyy-MM-dd"}]}`.
  A notice shows only to builds older than `fixedIn` (0: all), until the end of `until`, and
  hides once dismissed (by id); one without id or text, or with an `until` that is not a date,
  is skipped.
  Changing only `notice.json` does not start a build.
- **Diagnostics Copy** (`diagnostics/AppReport.kt`) starts with version, commit
  (`BuildConfig.GIT_COMMIT`), phone, Android, WebView, installer and official key yes/no; never a
  key, secret or post box address (AppReportTest).
- **Like / Dislike buttons** follow the Subscribe pattern (capture-phase stop, sync state call).
  Comments have Like buttons too ("Like this comment …"); they must stay YouTube's. The app's
  state shows as a filled thumb (`markVoteIcon`, 26 Dec 2026; the app is monochrome, it was a
  blue tint): an svg of the app's own (`.ss-vote-fill`, THUMB_UP_ON / THUMB_DOWN_ON, fill
  `currentColor`) nested inside YouTube's icon svg, whose own paths `LIKED_CSS` hides while the
  button has `data-ss-like="1"`. YouTube's paths are never changed, so unliking removes the
  nested svg and the outlined icon is back; the box is the same, so compactify and the counts
  after the icon are unaffected. A redraw drops it and the heartbeat puts it back. YouTube
  Music's own Like (where a layout shows it) gets the same; the Shorts tab draws its thumbs
  itself (`markShortsActions`), so `markLikeButtons` skips `markVoteIcon` there.
- **Dislike counts (Return YouTube Dislike)** (`engine/ReturnDislikeClient.kt`, shield.js section 9
  "Dislike counts", Settings → Playback → Show dislike count; the owner's decisions of 25 Dec
  2026: off by default, only on the video page and in the Shorts tab, never send votes, in
  backups, not synced). `GET https://returnyoutubedislikeapi.com/votes?videoId=<id>` (~0.2 KB,
  0.2-0.4 s, no key). The id goes in the clear (no hashed lookup exists), so only videos opened
  while the app is in front and not in PiP are asked about, once each; a video autoplay opened in
  the background is asked about when the app shows. Show `dislikes`, never `rawDislikes`;
  `rawDislikes: null` with `dislikes: 0`, or `deleted: true`, is no data (nothing shown). 100
  answers are kept an hour; errors are not kept; a 429 stops every lookup for its `Retry-After`
  (1 s to 10 min) or 2 min. The fetch is native (OkHttp), not from the page (CSP, Trusted Types,
  section 16's fetch wrapper). One logcat line per request, never the id. The ViewModel has
  separate slots (`playerDislikes`, `shortsDislikes`); the page (`setDislikes(videoId, count)`,
  a native → page call only, no bridge methods) keeps the last 8 by id and shows a count only by
  its own video. Counts are shortened as YouTube shortens them: cut, not rounded (19,599,733 is
  `19M`, 9,999 is `9.9K`).
  - **The row (video page).** m.youtube's row under the video is compactify with icon-only 48 px
    buttons. The count goes inside YouTube's Dislike button after its icon (a fifth element left
    compactify transparent for good), and the button grows. Compactify then hides its last
    buttons into ⋮ when they no longer fit (Share and the ✦ at 360 px). So the count goes in only
    when the room left of Like (less 8 px, less a ✦ still to come) is at least its growth,
    measured right after insertion, before YouTube's ResizeObserver can see it, and it steps
    aside for that video when YouTube hides a button later. On a 360 dp phone with Ask on there
    is no count. The room is the row's width less its items' extent (right-to-left pages pack the
    items to the left); the gap is `margin-inline-start`.
  - **Window changes.** A count is kept only at the width it was measured for, and never in full
    screen (the WebView draws the row at 0 width there). A passive `resize` listener (acts only
    when the width changes) and `fullscreenchange` re-measure in the event, which runs before
    compactify's ResizeObserver in the same frame; without that, a count put in at a wide window
    hid Share for ~30 frames at 360 px on every exit from full screen or rotation.
  - **Shorts tab.** The address is replaced 0.1-0.3 s before YouTube builds the next Short's
    buttons, so the label of the app's own Dislike copy is set when the copy is made and again at
    each address change; it never shows the previous Short's count. A Short opened in the player
    page is not looked up.
  - Known limit: the Ask ✦ finds Share only by `/share/i` on its aria-label, so on non-English
    YouTube pages the ✦ never appears (the count then keeps no room for it).
  - `internals.dislikes()` shows the counts held, what is shown and the no-room memo. Diagnostics
    Copy and crash reports say `dislike counts on/off` after SponsorBlock (`AppReport.settingsLine`).
  - **Like counts** (owner's decision, 25 Dec 2026). With the setting on, video pages also show
    YouTube's own like count inside its Like button after the icon, shortened like the dislike
    count (`56M`). No request: the player response's
    `microformat.playerMicroformatRenderer.likeCount` (`details.likeCount`, kept by video id),
    else the number in Like's aria-label (`likeCountFromLabel`: ASCII and other scripts' digits,
    `,` `.` NBSP, narrow NBSP and U+2019 grouping, Indian grouping, `1.2K`, "218 thousand"; a size
    letter counts only before an end, space or punctuation). No number in the label (a creator
    hiding likes) or 0: no count. The dislike count comes first: the like count waits for the
    app's `setDislikes` answer (a failed lookup is handed over as `failed`, so the like count
    still shows), goes only into the room left after the dislike count and an Ask star still to
    come (`likeNoRoom` memo per video and width), and when YouTube hides an item later it steps
    aside first, the dislike count two frames later if Share is still hidden (compactify's
    ResizeObserver runs after the frame's animation callbacks). Measured live: both counts at
    400/412 px, only the dislike count at 360 px; with Ask only the dislike count at 400/412 px.
    Shorts need nothing (YouTube shows the like count there). The helpers are
    `putVoteCount` / `removeVoteCount` / `videoVoteButton`; `internals.dislikes()` also has
    `likeShown` and `likeNoRoom`.
- **Merging test sections.** When two branches append test sections at the same place in
  `tools/shield-js-test/shield.test.mjs`, a merge may share each section's closing lines and leave
  the file broken without a conflict marker (seen merging lyrics and dislike counts, 25 Dec
  2026). After resolving, run `node --check tools/shield-js-test/shield.test.mjs` and the tests.
- **Fast start warm-up.** `BrowserController.warmUp` must only load while the player page is
  empty (`webView.url` null / about:blank): it runs 4 s after start, and a video opened meanwhile
  (a shared link, a quick tap) must win. Its pages have no video (sign-in prompts), so nothing
  plays and the page is never shown unless the user opens YouTube Music.
- **Resuming a video tapped in the player page.** YouTube changes the URL (pushState) before
  the player holds the new video, so a seek at that moment lands on the old one; `pendingSeek`
  with `afterLoad` waits for `loadedmetadata` after the URL change (or a matching length). Only
  the video whose link was tapped resumes, so autoplay and mixes start at 0:00.
- **Play queue** (`ui/PlayQueue.kt`, `ui/components/PlayQueueSheet.kt`, December 2026, the owner's
  decision; `PlayQueueRule`'s KDoc is the specification). "Play next" / "Add to queue" in every
  video ⋮ menu the app draws (ItemMenuSheet; History and playlists through `queueMenuActions`),
  never for Shorts, nor for songs (YouTube Music's own queue, see Music playlists; `canQueue`; History and playlist rows carry `isShort` from
  `videos.isShort`). The end of a video comes from the page's state reports, not a bridge call:
  `QueueEndWatch` counts an end only for a video seen playing for 2 s, or first seen more than
  12 s from its end (positions come in 10 s steps), once per play, because during an in-page open
  the address names the new video while the old one's ended media is still there. The first
  queued video opens through `startOpening(expand = false)` and `BrowserController.open(url,
  autoStart = true)` (`openInPage(url, 'app queue')`: the page clears `userPaused` and sets
  `pendingStart`; do not use `noteAdvance`, which would resume the old media); the player stays
  full size, minimized or floating. While the queue has videos the page gets `appQueue` and holds
  its own autoplay back (`waitForAppQueue`, 5 s fallback so playback never stalls); YouTube Music
  ignores it. PlaybackCommand.NEXT (notification, lock screen, headset, PiP) tries the queue first.
  An end-of-video sleep timer wins over the queue. A video that ended and stays ended (Autoplay
  off, a live end, the sleep timer) counts as "nothing playing": Play next / Add to queue then
  opens the first queued video at once ("Playing now"), and Play opens the next queued one. With
  nothing (or a song/download) in the player, queueing starts the video in the mini-player. The
  queue (max 200) is this phone's session: `noBackupFilesDir/play_queue.json`, written 3 s after
  a change and on leaving, out of backups and sync. A For you pick queued from For you or one of
  Home's chips (`DownloadTarget.listSurface` → `QueuedVideo.fromSurface`, saved as `sf` with
  `g`/`pg`/`p0` from `ForYouRepository.placeOf` at queue time) is logged as opened from that list,
  as it was then, when it plays from the queue (`openedFromQueue`: a list made in between must not
  take the credit; its bookkeeping changes only if that list is still current). The same video
  queued again keeps the list it was chosen from (`keepingFrom`). The owner's decision, 25 Dec
  2026; RecRanker and ForYouRule KDoc say so. Like any opening it counts within a day of the showing.
- **SponsorBlock** (`engine/SponsorBlockClient.kt`, `engine/SponsorCategories.kt`, shield.js section 4,
  Settings → Ad shield → SponsorBlock; December 2026, the owner's choices). Lookups are hashed: `GET
  /api/skipSegments/<first 4 hex of sha256(videoId)>?categories=[…]&actionTypes=["skip","mute","poi","full"]`
  answers with every video sharing the prefix (~150, ~14.5 KB gzipped); the app keeps its own
  (`videoID`), never sends the plain id, 404 is "none", answers are kept an hour (24 videos). Only
  categories not Off are asked for; modes travel in `config.sponsorModes` (read live: Skip ↔ Button
  needs no new lookup, turning one on does). Defaults: sponsor, self-promotion, subscribe reminders,
  non-music part = Skip; intro, end cards, preview = Button; filler = Off; highlight = a seek-bar mark.
  Only choices made by hand are stored (`sponsor_categories`). Mute parts are muted (the owner's
  choice). Both sites seek the `<video>`; on m.youtube nothing is skipped while the video's length
  differs from the known one by 2 s (the address changes before the player holds the new video).
  The chip (Undo 5 s, "Skip <name>") shows only when the page is seen full size (`config.pageFull`),
  not in PiP or an ad, on a player of at least 200x100 px (YouTube Music's minimized player is a
  48 px thumbnail); otherwise the app's banner offers Undo while the app is visible. The chip's
  stylesheet stays on the player page even with SponsorBlock off, and turning it off removes the
  element (an unstyled chip filled the player). The tap fix ignores taps on `#ss-sb-chip`. Undo
  lasts until another video's parts arrive. Marks go into `#player-container-id`'s `yt-progress-bar`
  line, or `yt-chaptered-progress-bar-line` on videos with chapters, and YouTube Music's
  `#progressContainer`; drawn boxes are remembered (no whole-page query per heartbeat). Test videos:
  -NNCca97v98 (chapters: intro 39.9-45.8, sponsor 702-788.5), kJQP7kiw5Fk (non-music 0-21.8, also on
  YouTube Music).
  **Previous after a skipped start** (found 2026-12-26). Previous restarts a song past its first
  5 s (the app's `previous()`, and YouTube Music's own player, which reads the video's time the
  same way), so a skip from 0:00 (to 0:21.8) made every Previous a restart. Where a skip that
  began within 1 s of the start (or of where the last such skip landed) landed counts as the
  start (`sponsorStartSkip`, `secondsFromStart`; cleared by Undo). Within 5 s of it, `previous()`
  (every app path: notification, lock screen, widget, PiP) puts the time to 0 just before the
  page's own previous runs (`rewindForPrevious`; in the app's WebView that is the player's
  `previousVideo()`, which reads the video's time at once), so it goes to the song before; later
  it restarts as always. YouTube Music's own `.previous-button` decides by the player's cached
  time, which a seek changes only later (a rewind just before its click still restarted), so a
  real click on it in that window is stopped at window capture and runs `previous()` instead;
  other clicks stay YouTube Music's. `internals.previousStart()` shows it.
- **Blocked channels and word filters** (`data/ContentFilter.kt`, `ui/screens/FilterSettings.kt`,
  shield.js section 19; the owner's choices, December 2026). "Block channel" is in every ⋮ menu the
  app draws; YouTube's own menus are not touched. Blocking a subscribed channel offers "Unsubscribe"
  in the banner (kept otherwise). Lists are preferences (`blocked_channels`, `word_filters`,
  `skip_ai_shorts`), in backups (a restore adds), not synced (the owner's choice). The app filters
  its lists where shown (For you and every Home chip, Subscriptions, Quick picks, Music history
  shelves, the Shorts tab's start); the library, downloads, playlists and YouTube Music are not
  filtered, nor a blocked channel's own page or a video opened by link. `ContentFilter`'s KDoc is
  the matching spec and shield.js's `blockedChannel` / `blockedTitle` must match it (shared test
  table). Channels match by id, then handle, by name only without either; CJK/Thai words match
  inside text. On YouTube's pages items leave the responses in one walk (`filterLists`, at the start
  of `noteDetails`; related lists are reported to For you BEFORE it, so the reviewed rule's input
  is unchanged); items already drawn get a stylesheet + marks. m.youtube links channels as
  `/@handle`: handle → id is noted from every answer's browseEndpoints inside the ad walk (cap
  5000). A translated title is matched against both the translation and the original. The pages'
  config is built from `pagePreferences` (`sameExceptCounts`), so counter writes do not
  re-serialise the lists. YouTube's "Made with AI" label is only on the video's own page
  (watch-next description panel; a Short's `howThisWasMadeSectionViewModel`, link
  answer/15447836; "Captured with a camera" is answer/15446725 and excluded), so only the Shorts
  tab can skip AI videos ("Skip Shorts made with AI", off).
- **Imports from other apps** (`imports/`, Settings → Backup & restore → Import; the owner's
  decisions, 25 Dec 2026). One picker (several files at once) for Google Takeout (zip or tgz as
  downloaded, or its JSON, HTML and CSV files), NewPipe, Tubular and PipePipe (`newpipe.db` or
  `NewPipeData-….zip`), NewPipe's subscriptions JSON, LibreTube backups and FreeTube's `.db`
  files (NeDB: the last line per `_id` wins, `$$deleted` removes). Files are told apart by their
  first bytes (`ImportSniffer`), never by name. Everything is streamed (zip entry by entry, JSON
  element by element, HTML cell by cell); a SQLite file is copied to `cacheDir/import` and deleted
  afterwards. A summary (`ImportTexts`) is shown before anything is written. Then `ImportWorker`
  reads the files a second time and writes in transactions of 500 (`ImportWriter`) through
  `LibraryRepository`'s `import…` methods, with progress at most every 15 s. Nothing large is kept
  between the two reads, because the process can die in between. One import runs at a time
  (WorkManager unique work, KEEP).
  - **Takeout titles.** `TitleCleaner` learns the account language's "Watched …" words from the
    file: a prefix or suffix shared by 90 % of at least 20 titles, cut at a word boundary (the
    library's titles vote for small files; English is checked first). The whole shared part is
    kept when the library votes for it, or when 100 or more titles share it and the letter next to
    it varies (glued particles). A title still over 100 characters is stored blank, not wrong. A
    title that is the video's own address is a removed or private video: counted as removed, or
    kept with a blank title when it has a channel. `subscriptions.csv` columns are read by position
    (0 id, 2 title), because the headers are translated. Only rows whose header is YouTube or
    YouTube Music count ("My Activity" holds other products).
  - **Merge** (`ImportMerge`). The library wins: titles only fill blanks, and new rows get
    `updatedAt` 0 so any later title wins. Entries never move backwards: time and position change
    only for a newer dated viewing, plays and the furthest point only grow. Running the same import
    again changes nothing (tested).
  - **No times.** History without viewing times goes to the bottom: a day below the oldest entry,
    at the latest 400 days back, one second apart in file order. Playlist items without a time get
    the same, because For you and `RecLearner` read `addedAt` as "saved" or "liked" time, and
    "now" made fresh seeds and false likes.
  - **Titles from oEmbed** (`TitleBackfill`): videos left without a title (Takeout's playlist CSVs
    hold only ids) get title and channel from YouTube's oEmbed after the import. Wi-Fi only, at
    most 500 per import, 4 at a time, and it stops after three rounds with no answer.
  - **Sync budget.** A snapshot (SPEC 4) is four parts of 1.5 MB, and a sealed watch record
    measured 134 to 169 characters (Zipf titles, Latin, Cyrillic, Chinese), so about 35,000 to
    45,000 fit. A library that does not fit never gets a snapshot, and the post box then fills its
    space until every sync fails (507). `SyncBudget.RECORDS` (in `sync/SyncEngine.kt`) is 25,000.
    Only what syncs counts: imported history last watched more than 90 days before the import
    (undated too) is local history (see Library sync) and costs nothing, so an import of any size
    works with sync on, and the summary and banner say "History older than 90 days stays on this
    phone (N videos): other devices get the last 90 days." The history that syncs (the last 90
    days) is still held to the budget, newest first (new searches only while the library holds
    fewer than 1,000); the summary and banner then say how many stay out. Without sync the same
    rule applies to what would sync, and the summary warns when that part passes the budget. Start
    and Join (and the Cloudflare setup) refuse a library whose synced part is over it
    (`SyncEngine.tooLargeToSync`) with a message that suggests clearing watch history. Imports
    record each changed row in batches (`SyncRecorder.watchesChanged`, `videosDetailsChanging`),
    never with `recordingAllChanges`, which fingerprints the whole library twice. The worker syncs
    once before writing so the merge sees the other devices' latest. `ImportSyncTest` measures the
    record size again.
  - **Not imported**, but counted in the summary: ads, removed videos, posts, other sites,
    bookmarked or remote playlists, songs without ids, unreadable files or parts. FreeTube's Favorites becomes a playlist named Favorites. The worker releases
    the picked files' read permission only on a final result (WorkManager re-runs a stopped
    worker). Tests make their own files (`ImportFixtures`; real-schema `newpipe.db` files from
    `src/test/resources/import/*.sql`).
  - **Channels saved by name** (NewPipe's `/user/<name>`, `/@<handle>`, also `/c/`;
    `ImportItem.ChannelByAddress`, `ChannelLookup`): looked up in the import worker before the
    plan with InnerTube `navigation/resolve_url` (WEB, signed out; ~0.6 KB each, 404 or 400 when
    unknown), at most 300 per import, 4 at a time. Those resolving to a UC id are imported with
    the file's name, the rest count as channels without an id; the summary says how many will be
    looked up. A resolver throws when there is no answer and returns null when YouTube knows no
    such address; no-answer lookups are retried once after 2 s, except when none of more than 4
    answered. The banner names the cases separately (not found on YouTube; could not be looked up,
    import again on a connection; past the 300), and starts "Import finished: nothing new added"
    when nothing else was added.
  - **Local history** (SPEC 3/4, the owner's decision of 25 Dec 2026; database version 9):
    imported watch entries last watched more than 90 days before the import (undated too) are
    written with `watch_entries.localOnly = 1`, with sync on or off, and never get a sync record
    (no record, tombstone, join mark or snapshot; `syncedRowCount`, the budget, does not count
    them). See Library sync for the rules.
- **Backups are written as a stream** (`BackupManager.export(OutputStream)`,
  `android.util.JsonWriter`). Building a large library as one JSON tree and string took several
  times the file's size (over 100 MB for 100,000 videos). The format is unchanged and "app" comes
  first (the Import hands the app's own backups (`"app": "StreamShield"`, or "FTATube") to Merge / Replace by it). Restoring still reads
  the whole file.
- **Subscription feeds, gone channels and upload alerts** (`data/SubscriptionFeed.kt`,
  `data/GoneRule.kt`, `data/UploadAlerts.kt`, `ui/SubscriptionsUi.kt`; measured 24-25 Dec 2026).
  - **Kinds.** A channel's own feed (`channel_id=UC…`) has its 15 newest uploads of every kind,
    Shorts linked as `/shorts/`. Its automatic playlists `UULF<id without UC>` (Videos: no Shorts,
    no live streams, reaching back months) and `UULV…` (Live: past streams and premieres) never
    share a video. `UU…`, `UUMO…` and `UUMF…` answer 503 and are not used. A refresh reads the
    channel feed and UULF, and UULV only for entries that are neither and not stored as live
    already (`ChannelClassifier`). `feed_items.kind` is 0 video, 1 Short, 2 live; `isShort`
    always equals kind 1. At most 4 requests at a time. Feeds are cached 15 min at YouTube's edge
    and have no ETag.
  - **The limit.** Hide Shorts is applied in `observeFeed`'s SQL (`kind != 1`) before its LIMIT
    (300). Filtered after the limit (until December 2026), Shorts pushed videos out of the list.
  - **YouTube's feed server answers 503.** `/feeds/videos.xml` ("Server: YouTube RSS Feeds
    server") answers 503 in bursts, and sometimes for days for every channel (seen from this PC
    for about a week up to 25 Dec 2026; other projects reported the same; it answered 200 again on
    25 Dec 2026, so the real feeds do not exercise the fallback below now). Playlists a channel
    does not have answer 503 too. A 503 never counts as a miss, and stored rows are kept. UULF's
    404 is normal (a channel without long videos): it means an empty Videos playlist, so nothing
    older is kept. With no answer at all, only the 15 newest older videos are kept. Check from the
    PC with curl before blaming the app.
  - **Reading pages while the feeds are down** (`data/FeedFallback.kt`, `FeedFallbackRule`'s KDoc
    is the rule; the owner's decisions of 25 Dec 2026). Only for channels whose own feed failed in
    this refresh, never after a 404 (GoneRule's). `FeedResult` has four cases: Ok, NotFound
    (404), Transient (an HTTP answer that was an error, 503 and the like) and Unreachable (no
    HTTP answer on any try). Both Transient and Unreachable keep the channel's videos and may go
    to the page fallback, but only Transient counts as "YouTube's feeds are down". m.youtube's
    own `browse` (MWEB, `hl=en`, signed out; `MwebBrowse`, shared with `ChannelPageCheck`) of
    the channel's automatic playlists: `VLUULF…` (Videos, 20 per page, ~11 KB gzip; the Videos
    tab is 19-21 KB for 30), `VLUULV…` only for a channel with live rows stored (~10 KB), and
    with Shorts shown `VLUU…` (all uploads with their times, ~12 KB) plus `VLUUSH…` (which are
    Shorts, no times, ~8 KB; the Shorts tab is 61-124 KB). Measured 25 Dec on the emulator: 40
    channels = 348 KB (~8.7 KB each). Times come from "N units ago" (middle of YouTube's floor
    range); stored rows keep their times; new ones stay between their listed neighbours;
    upcoming entries and new ones without a time are left out; 60 rows per channel; a page whose
    entries carry no time words is no answer. A page read stores through
    `saveChannelFeed(keepMisses = true)` (`markReadKeepingMisses`): GoneRule's `missStreak` and
    `firstMissAt` are cleared only by a feed that answers. A pull-down (the Subscriptions tab's,
    its refresh button, subscribing) reads up to 40 channels each time; automatic refreshes (the
    app's own, and Home's pull-down) at most every 3 hours (40). Order: starred, then most played
    in 90 days (`channelPlaySecondsSince`), then least recently read, with 10 rotation places;
    4 in flight; a channel read in the last 30 min is neither read again nor counted failed; a
    failed page waits 30 min. `DownProbe`: after 8 feeds in a row answer with an error
    (Unreachable is ignored, any other answer resets the count) the rest of the feeds are not
    asked, but one of them is asked again after the first pass, and if it answers, all the rest
    are. Nothing runs while `NetworkMonitor` reports no network (`online` parameter), and a run
    in which no page answered is not stored (no `saveRun` or `saveAlert`, `failedAt` untouched).
    The tab says "YouTube's feeds are down; N channels read from their pages" (or "pull down to
    read channels from their pages" when an automatic refresh held back), or "No connection:
    showing saved videos"; one log line per refresh ("Subscriptions refresh …", counts and KB);
    Diagnostics "Read from channel pages"; state in SharedPreferences `feed_fallback`. Test
    builds (debug or `-PwebviewDebug=true`; DUMP-protected, lasts as long as the process): `adb
    shell am broadcast -a com.example.subscriptions.TEST_FEEDS_DOWN --ez down true|false`
    (`FeedTestSwitch`) makes every feed request return Transient without asking YouTube. Still
    open: offline, each feed still makes its two tries 1.5 s apart (~18 s for 47 channels) before
    the "No connection" message.
  - **Gone channels** (`GoneRule`; its KDoc is the rule). Only a 404 of the channel's own feed on
    both tries is a miss, because YouTube answers 404 for existing channels in some daily
    windows. The second miss must come from a refresh at least 6 h later. Then one MWEB `browse`
    of the channel page (`ChannelPageCheck`, the Videos tab's params) decides: an ERROR alert is
    gone, an `externalId` equal to the id is exists, anything else is Unknown and asked again after
    6 h (at most once a day per channel for a channel whose feed keeps failing). Nothing is
    unsubscribed automatically. A gone channel shows Unavailable and a notice, is not fetched, and
    its page is asked again weekly. All of it is in local `subscriptions` columns, not in sync.
  - **Upload alerts** (off by default, per device; the owner's decisions of 25 Dec 2026: starred
    channels, about hourly, no interval setting). `UploadAlertWorker` runs hourly on Wi-Fi only
    (UNMETERED, the owner's decision of 25 Dec 2026; scheduled with UPDATE so older "any network"
    jobs switch in place; 15 min flex; no exact alarms, wake locks or foreground service) and reads only each starred channel's
    own feed (3 at a time, one try, 8 s). `UploadAlertRule`: a channel without an
    `upload_baselines` row is recorded silently. After that, uploads newer than the baseline alert
    unless they are Shorts, older than 48 h, in `notified_uploads` (kept 30 days) or watched (any
    watch row, also synced ones). They go out oldest first; more than 3 become one summary.
    Turning alerts on or off clears all baselines, unstarring clears that channel's, and
    unsubscribing too (also through sync). Baselines move up to the newest upload only while the
    subscriptions' uploads are on screen (`SubscriptionFeedSeen.shown()`: the Subscriptions tab or
    Home's Subs chip, app in front), so nothing seen in the app is announced later; that move
    also records each based channel's feed rows of the last 48 h in `notified_uploads`
    (`advanceBaselinesAndDecide`), so a page's estimated time is never announced later at its
    exact feed time. One upload's notification is one title line, YouTube's words: "<Channel>
    uploaded: <Title>" (`UploadAlertRule.alertLine`), BigTextStyle with an empty big title and
    the same line as big text, no text line. While feeds are down the check reads starred
    channels' `VLUULF` pages at most every 3 hours (40, `alertAt`); uploads count from the
    earliest time their words allow (`RelativeTime.earliest`), and every listed upload is
    recorded in `notified_uploads` (decided once), so none is announced twice; an upload within
    about a unit of the baseline may be missed.
  - **Switch and permission.** The switch reads on only while `UploadNotifications.allowed()`;
    when notifications are blocked the setting stays on, the job is cancelled, and it returns when
    `onResume` sees them allowed. POST_NOTIFICATIONS is asked when the switch is turned on and the
    permission is missing (`UploadAlertPermission`); refused for good, a dialog leads to Android's
    notification settings. Data: about 6 KB per starred channel per check (about 5 MB a month), on
    Wi-Fi only.
  - **Never back from a backup.** A setting that must not come back on through Android Auto
    Backup or device transfer (alerts need this phone's permission) stores `InstallId`
    (`noBackupFilesDir/install_id`) instead of true. `uploadAlertsEnabled` uses the key
    `upload_alerts_device` and reads as on only when the value equals this installation's id. It
    is also left out of the JSON backup.
  - **Test trigger** (test builds only, debug or `-PwebviewDebug=true`; the receiver requires
    DUMP and is registered in `StreamShieldApplication`): `adb shell am broadcast -a
    com.example.subscriptions.TEST_UPLOAD_ALERTS` runs one check now. `--ei rewind_hours N` sets
    the starred channels' baselines N hours back, `--ez forget true` forgets the alerts sent. The
    result is the logcat line "Upload alerts:". A channel with a long upload in the last 48 h is
    needed to see a notification.
  - **Chips** (`SubscriptionChips`). Today is the last 24 hours. Unwatched is no watch row, or
    under 5 % and under 30 s played. Continue watching is 5-90 % of a known length.
- **Continue on another device** (`sync/ContinueRule.kt`, `ui/components/ContinueCard.kt`,
  25 Dec 2026, the owner's decisions). A card at the top of Home's For you list and of the You tab
  for a video left part way on another synced device in the last 60 minutes: "Continue <title>",
  "From 12:34 on Laptop · 5 min ago", Continue (opens at that position) and ✕ (Dismiss). On by
  default (Settings → Sync → "Continue from other devices", `continueOffers`, in backups); no
  notification. `ContinueRule`'s KDoc is the rule, and the extension's `lib/continue.js` must
  decide the same: the newest watch record whose `d` is not this device and that is not a
  tombstone, with `now - l <= 60 min` and `l <= now + 5 min` (clock skew),
  `ResumeRule.resumeAt > 0`, nothing watched here since (a record with `d` = this device and
  `l` at or after it, or the last progress write in memory), not dismissed and not playing
  here. Only the 5 newest live watch records by `l` are looked at (`ContinueRule.CANDIDATES`;
  the extension's `CONTINUE_CANDIDATES`: change both together), and the extension offers nothing
  while not syncing and, like the app, stores the dismiss key when the card is opened.
  - **No Shorts; "finished" is where it was left** (owner, 25 Dec 2026). A Short is never offered
    (`videos.isShort`, which a record's `short` sets), and a video is finished by where it was
    left (`ResumeRule.resumeAt(p, n, p / n, m)`), not by the furthest point `f`. `ContinueRule`
    and the extension's `continue.js` (`continueAt`) must stay identical; both test files carry
    the same cases.
  - **Age is judged on `l`, never on `u`**: joining re-versions every record with `u` = `l` and
    `d` = the joining device, and re-sends after a lost space keep the old `u` and `d`.
  - **Dismissal** stores `<videoId>@<l>` (`continueDismissed`, not in backups, left out of
    `sameExceptCounts`). It hides that watching and every older one (`l` at or before the
    key's): with one stored key, anything less made two cards take turns. A newer watching is a
    new offer. Opening the card stores the key too. A card's "N min ago" counts to the last look
    (`ContinueOffer.checkedAt`).
  - **Continue jumps** (owner, 25 Dec 2026). Opening the card passes `seekIfShown = true`, so the
    video jumps to the card's time even when the same video is already loaded on the phone
    (paused, minimized, or its mini-player closed); see "Opening a video without a reload".
    Nothing else moves a showing video on its own.
  - **Where it runs.** `SyncDao.newestWatches(5)` (one query: watch_entries, videos,
    sync_records) through `SyncEngine.continueOffer`, which answers "sync off" without touching
    the database; no SPEC, schema or record change. The ViewModel looks on a sync that applied
    watch records (`onWatchesArrived`, set by `SyncController`'s `watchesArrived`; a watch clear
    counts), the app coming to the front, a dismiss, the stored settings, the setting or sync
    turning on or off, a new local play while a card shows, a cleared history and one wait until
    the shown card's hour ends. All go through one flow with `collectLatest`, so a newer look
    cancels the running one and its wait. No polling.
  - **Push on stop** (`SyncScheduleRule.pushOnPlaybackStopped`): when playback stops while the
    app is hidden, one sync starts, so the position reaches the other device in seconds. Only
    when something waits, 30 s after the last sync (`Timing.stopGapMs`) and only when the entry
    just written could be offered (`ContinueRule.couldOffer`: a video paused part way; never a
    song, a finished video or the moment between two videos, or listening in the background would
    sync at every track). The notification's Stop does not push itself (the pause it causes is
    written and pushes). A stop while a sync runs makes one more sync only if that one ended with
    records still waiting (`SyncController.stoppedDuringSync`). In PiP the app counts as visible:
    a pause there goes with the usual debounced push.
  - **Home's first item is always there** (`continue_card`, a 1 dp spacer without a card), and so
    is the You tab's (empty, zero height; the rows below have no keys): a card arriving at the top
    shows and pushes the list down, a scrolled list does not move, and the saved list place stays
    right. Do not make either conditional. Home's hiding top bar follows the slot
    (`HideOnScrollState` leading slot).
  - Test builds (debug or `-PwebviewDebug=true`) log `Continue offer: shown|none (<trigger>:
    <reason>)` and `Sync: pushed on playback stop`, never a title or a device name. Test with two
    emulators: play past 0:10 on one, press Home and pause, and bring the other to the front. On
    an emulator, `MEDIA_PAUSE` key events did not pause a locked one;
    `adb shell cmd media_session dispatch pause` did.
  - **`preferencesLoaded` turns true just before `preferences.value` holds the stored values**
    (the `onEach` runs before `stateIn` stores it, and collectors on `Main.immediate` can resume
    inline). Code started by that flag must read `prefsRepo.preferencesFlow.first()`, as
    `openInPlayer` and the Continue look do.
  - **Robolectric**: a test that writes Compose snapshot state outside a composition (a state
    holder's unit test) must do it inside `Snapshot.takeMutableSnapshot().enter { }` and then
    dispose the snapshot; a global write leaves every later Compose test in the run failing with
    "Compose did not get idle" (found with `HideOnScrollTest`).
- **Video quality per network** (`data/VideoQuality.kt`, `NetworkMonitor.kind`, shield.js section
  4 "video quality", December 2026, the owner's decision). Settings → Playback → Playback quality: one
  choice for Wi-Fi and one for mobile data (Auto by default; 1080p/720p/480p/360p, 144p for mobile
  data). NOT_METERED is Wi-Fi, every metered network is mobile data, a VPN over Wi-Fi counts as
  Wi-Fi. The player page gets YouTube's level name in `config.quality` and applies it only on
  m.youtube.com watch and live pages (not YouTube Music, not Shorts; YouTube Music gets only the
  sound-only lowest, see "Music data saver"). Measured on the live site
  (Playwright, CDP throttling, 2026-12-24): `setPlaybackQualityRange('auto', q)` never reloads
  (a change shows after what is loaded, 15-40 s) but it is not a cap YouTube adapts below: at
  400 kbps it held q until playback ran dry (8-20 s stalls). So a choice is held only while the
  connection keeps up (8 s loaded ahead after 10 s had been, no non-seek `waiting`); otherwise the
  page hands over to ('auto','auto') and caps again when YouTube fetches above it with 20 s
  ahead: no stalls measured at 250-1000 kbps. While only the sound plays (app hidden, not PiP),
  after 10 s and with 5 s loaded ahead it asks for the lowest; seen again, the picture comes back
  with one (q, q) reload on the next `playing` (a reload while paused reports currentTime 0), then
  the range is reopened with ('auto', q) or the rest of the video stays pinned. `yt-player-quality`
  in localStorage is written at document start so a page load starts right; a choice from
  YouTube's own menu is saved as `ss-quality-prev` and given back with Auto; the Shorts tab (same
  localStorage) gives back any value the app stored. Diagnostics: "Playback quality: asked … ·
  YouTube … · picture … · last sound only: 144p for N min"; long Diagnostics values are drawn
  under their label.
- **Synced lyrics** (`lyrics/`, `ui/components/LyricsSheet.kt`, shield.js section 20; 25 Dec 2026,
  the owner's decisions). A Lyrics button (the Download strip above the tabs while a YouTube Music
  song plays; the downloads player's header) opens the app's own sheet, for streamed YouTube Music
  songs and downloaded songs. Settings → Music & downloads → Synced lyrics (`syncedLyrics`, on by default,
  in backups; off: no button, no request). Lookups happen only while the sheet is open and the app
  is seen, plus one when a music download finishes (`OfflineDownloader.keepLyrics`, manual and
  smart downloads; never fails the download). No timing nudge yet (the owner's choice).
  - **Order** (`LyricsFinder`): LRCLIB `/api/get` (cleaned title, first artist, length within 4 s;
    no album, because a wrong album is a 404), `/api/search` only after get found nothing
    fitting, YouTube Music's timed lyrics (private ANDROID_MUSIC 7.21.50 client, browse of the
    song's `MPLYt_` Lyrics tab, ~120-146 KB; the page names the tab in `onLyricsInfo`, else one
    WEB_REMIX `next`), then plain lyrics (LRCLIB's before YouTube's), else none.
  - **LRCLIB etiquette.** User-Agent `FTATube/<versionName> (https://github.com/somak135/
    StreamShieldv2)`, at least 300 ms between requests, a 429 blocks it until `Retry-After` (60 s
    if absent, 1 h at most, in memory). It accepts `duration=1..3600` only and answers 400
    otherwise: a longer video is not sent, and a 400 counts as "LRCLIB has none". The album is
    never sent.
  - **Results.** A YouTube request that was needed and got no answer (-1 or 5xx) makes a lookup
    that found nothing a failure ("Try again", not saved); an answer the app cannot read (its
    private client changed) is "No lyrics" (kept a week). When nothing needed asking (LRCLIB
    skipped and the page says there are no lyrics), the result is "No lyrics", never "no
    connection": that needs a request that was made and got no answer. A lookup cancelled (song
    changed, sheet closed) cancels its OkHttp call (`LyricsHttp.cancelAll`) and asks nothing more.
  - **Matching** (`LyricsMatch`). "First artist" splits at commas, feat./ft., lower-case ` x `,
    vs and with, but keeps `&` (`Simon & Garfunkel`) and `/` (AC/DC). A `/search` record matches a
    collaboration when its credit names every one of our names in any form; one of the pair alone
    does not. "Artist - X" drops the artist unless X is only version or packaging words (`Live
    Forever` is a song, `Live` is not). Version words must match the record. The cleaning table
    in `LyricsParseTest` is the specification.
  - **Cache.** One JSON per song in `noBackupFilesDir/lyrics`, 600 at most (least recently read
    out first), misses re-checked after 7 days, failures never cached, not cleared with the watch
    history. Lyrics of downloads are kept in `lyrics/kept` (never evicted, read first, deleted
    with the download); they are checked against `offline_items` just before keeping, orphans
    are dropped once at start, and opening the sheet on a download also keeps what it shows.
  - **Line sync.** The page gets the line times once (`setLyricTimes`, `clearLyricTimes` in
    `window.__streamShield`); its existing `timeupdate` listener reports `onLyricLine` only when
    the line changes (200 ms lead), never while hidden, in PiP or in an ad, and at once when seen
    again. `onLyricsInfo` (once per song) and `onLyricLine` are on all three bridges
    (`BrowserController.PageBridge` for real, the other two no-ops) and in the test mock.
    Downloads read ExoPlayer's position every 200 ms only while the sheet is composed and the
    activity resumed. A tap on a line seeks (`BrowserController.seekToMs`, `player.seekTo`). The
    sheet is always black, like YouTube Music; `MainActivity.LyricsSheetHost` collects its state
    so line changes recompose only the sheet.
  - Settings → Diagnostics: "Lyrics (last lookup)"; logcat `Lyrics <videoId>: ...` (never
    titles or words). Test fixtures are live answers with the words replaced by "Line N":
    lyrics are copyrighted, never commit real ones.
- **Ask about this video** (optional, off by default; `ai/`, `ui/components/AskSheet.kt`, December
  2026). The owner's own Gemini key (Google AI Studio, free tier) answers questions about a video
  as YouTube's Premium "Ask" does; the design copies YouTube's panel as seen on the emulator
  (icon-only ✦ after Share; "Ask about this video" sheet below the playing video; Summarize /
  Quiz me / Learn with flashcards plus three questions about the video; the question on the
  right, "Selected" for a suggestion; the answer under a ✦ with bold, bullets and times that jump
  the video; follow-ups to scroll sideways; "AI can make mistakes"). No answer thumbs: YouTube's
  rate its AI for Google (the owner's choice). Off, the page has no ✦ (`config.ask`) and nothing
  is sent. Things learned:
  - Captions: YouTube's caption address fetched directly now answers 200 with an empty body
    (the player adds a token, `pot`, to its own requests), and InnerTube `get_transcript`
    answers "Precondition check failed". So the page has YouTube's player load the track
    (`setOption('captions','track',…)`, captions hidden meanwhile, set back after) and takes the
    json3 as the player parses it (`wireMagic: "pb3"` in the JSON hooks), else reads the
    player's own address again from the resource timings. No captions: Gemini watches the
    video from its YouTube address (`fileData`, low media resolution).
  - Which captions, and the answer language (found 2026-12-22: Arabic suggestions on the phone,
    a Chinese answer on the emulator, for English videos). Auto-dubbed videos have an audio
    track per dub and each dub its own automatic captions, all `kind: 'asr'`, listed
    alphabetically (Arabic first); "the automatic track" was the first dub's. `pickCaptionTrack`
    now takes the original sound's language (`audioTracks[defaultAudioTrackIndex].audioTrackId`,
    e.g. `en-US.4`, else the `adaptiveFormats` audio track with `audioIsDefault`), a hand-made
    track in it first; the Diagnostics line names the track and the sound language. Answers,
    follow-ups and suggestions are written in the language chosen in Settings → Ask → Language
    (`askLanguage`, English by default; owner's choice), whatever the video's or the question's
    ("in the video's language" made the Arabic suggestions); another language only when the user
    asks for one in the chat. The language is read at each request (`AskController.language`);
    a kept video's suggestions are written again after a change, until something was asked.
  - The ✦ is a copy of the Share button built with DOM calls: YouTube's pages enforce Trusted
    Types (`innerHTML` throws; the tests enforce it too). It sits *inside* the Share item: the
    action row is YouTube's "compactify" bar, transparent (`…Unmeasured`) until it has measured
    its own items, and a fifth item it did not know left it transparent for good.
  - Gemini: REST with the key in the `x-goog-api-key` header, streamed (`alt=sse`). The key is
    kept in `gemini_key.xml`, left out of Android's backups and transfers and of the app's
    backup file; never logged.
  - Models are chosen automatically (`ai/ModelCatalog.kt`, owner's choice: no manual setting).
    Weekly (and on "Check key"), the app reads Google's public pricing page (`PRICING_URL`, no key
    sent; apps get a Markdown copy, 34 models priced in December 2026): each model's free-tier
    status and paid output price. Candidates = free general chat models the key lists (no live,
    tts, image, robotics, preview ...). Order = dearest first (Google's price as the strength
    measure), equal prices by fewer busy answers, then the newer version; a model mostly busy in
    the last 6 h or always refusing goes last, one using over 2.5x the tokens of the next swaps
    with it (`Stats`, results fading by 0.85, from each answer's `usageMetadata`). The cheapest
    writes the suggestions. A 404 ("no longer available to new users": gemini-2.5-flash-lite,
    though priced as free) sets a model aside for 30 days. Without the page: the last
    candidates, else `pickModels` (Gemini 4 Helium/Hydrogen named by hand, else the newest
    Flash). Every model often answers 503 "high demand" on the free tier (in about 0.5 s), and
    3.8 Flash once sent nothing for 90 s: answers ask each model in turn (`answerWithFallbacks`;
    a refusal also goes to the next), and an answer without the video that has not started after
    30 s counts as busy.
  - Thinking counts against `maxOutputTokens`: with 2048 a summary stopped mid-sentence. Answers
    send `thinkingLevel: low` (Gemini 3 and later; a 400 that mentions thinking is asked again
    without) and allow 6144 tokens. Measured with captions: 1.2-6.8 s to the whole answer;
    Gemini watching a 1-minute video without captions: 20 s. Each answer logs one line
    (`Gemini <model>: N chars, first after ... ms`, finish reason, token counts; never the key
    or the text) and `Ask <id>: captions (...)` says whether the captions arrived.
  - Settings → Diagnostics → "Ask: last answers" (`AskController.trace`, kept in `gemini_key.xml`)
    shows, per answer, whether captions were used and how getting them went (the page's own
    words: `fetchTranscript` reports `how`, e.g. "caught from the player", "no caption list", "no
    caption request within 8 s" with the caption requests it saw), each model tried (busy, no
    answer, refused, answered with first-word time and thinking tokens) and the total. Found
    2026-12-22 on the owner's phone (Pixel 9 Pro, WebView 159): captions failed on a video that
    has them, Gemini watched 20 min of video (130k tokens, 39 s). Cause, found by inspecting the
    phone's page: the app's own earlier caption fetch had saved "captions on" in YouTube's
    localStorage (`yt-player-caption-persistence` true, `…-sticky-language` en; selecting a track
    saves it), so every video started with English shown, selecting it again loaded nothing, and
    the wait ran out (and the owner's videos showed captions). Now: captions the player loads are
    kept per video (`captionsByVideo`) and used at once; a track already shown is reloaded
    (`setOption('captions','reload',true)`); the `yt-player-caption*` keys are put back as they
    were. YouTube's page also clears its resource timings (5 left on the phone), so caption
    addresses are noted by a PerformanceObserver too. To test on the emulator, set those two keys
    as the phone had them and load a video.
  - Videos Gemini watches are sampled at most `MAX_VIDEO_FRAMES` (300) frames (`videoMetadata.fps`,
    asked again without if refused): a 25.6-min video took 71k tokens and 6.1 s.
  - A temporary Diagnostics switch "Allow inspection over USB" (December 2026) let the owner's
    phone pages be inspected over adb/CDP; it found the caption cause and was removed again (its
    saved value is deleted at start, `dropRemovedSettings`). To inspect a phone-only problem
    again, a build made with `-PwebviewDebug=true` is inspectable, but it is versionCode 1 and
    will not install over a GitHub build: bring the switch back for the occasion instead.
  - Answers' times are linked wherever they are ("(0:04, 1:43)", "at 2:43", not only
    "(2:43-5:31)"); indented bullets keep their level and headings show bold.
  - Keys made in Google AI Studio since 28 May 2026 are "auth keys" starting with `AQ.`, not
    `AIza`: never check the prefix. Google refuses a wrong `AQ.` key with 401 UNAUTHENTICATED
    (an `AIza` one with 400 `API_KEY_INVALID`), and a just-made key gets the same 401 for up to
    a minute, so "Check key" tries a 401 again 3 times, 20 s apart, before calling it wrong.
  - The ✦'s look (December 2026; monochrome since): the star in the plain text colour (#0f0f0f
    on the cream, #f1f1f1 on black; still drawn through `#ss-ask-flare`, createElementNS, falling
    back to currentColor) on a `::before` disc of the same colour (8% on the cream, 12% on
    black: `ASK_LIGHT` / `ASK_DARK`), keeping the Share button's exact box
    so compactify sees no change; `:active` doubles the wash (the clone has none of YouTube's
    tap feedback). Entrance once per video (rotate -90° and scale 0.5 → 1.12 → 1, 640 ms) only
    once the row is visible and the first frame was reported 650 ms ago (the placeholder is gone);
    none under prefers-reduced-motion; `window.__streamShield.internals.askIntro()` reports it.
    The same star is `ASK_SPARKLE_PATH` / `FlareSparkle` (ui/components/Sparkle.kt) in the Ask
    sheet title and the Settings row; AskTest keeps the two paths equal.
  - The sheet lies over the page below the 16:9 video and takes every touch; Back closes it
    first (the video page's predictive Back is off while it shows).
- **A page load that fails on the network is tried again** (`browser/PageLoadRetry.kt`,
  2026-12-22). Wi-Fi dropping a second after a song was opened aborted the page
  (`net::ERR_CONNECTION_ABORTED`) and WebView kept "Webpage not available" for good; the YouTube
  Music app played the same song in 1.3 s. Main-frame network errors on YouTube pages are now
  retried at once when Android reports a working connection again, else after 1, 2, 4 ... 30 s
  (jittered), for 2 minutes, as YouTube's InnerTube retry policy does. Measured on the emulator,
  cold start to sound with Wi-Fi going off 1 s after opening: never before, 3.5-5.4 s after;
  Wi-Fi off/on every 6 s: 2.6 s. Still slow: EDGE-speed mobile data (the website took ~75 s to
  load, then the player did not fetch the song within 2.5 minutes; the YouTube Music app needed
  45 s), because each song loads the whole website. The app's own lists (Home, Music, For you)
  are saved on the phone and show at once on a bad network. How the YouTube apps cope (from
  the reference copies): Cronet with QUIC connection migration on network change, stale/async
  DNS, retries with backoff for 2 minutes, a cached home first, a 64-256 MB media cache and the
  next song prefetched.
- **No "Leave this page?" dialog.** YouTube Music sets a `beforeunload` handler when it has
  unsaved work (more often on a slow network), and once the page has had a tap, WebView then
  shows its own "Confirm Navigation" dialog when the app loads another song, and the page waits
  for an answer: in the background the song never starts (caught on the emulator on mobile data,
  2026-12-22). Both controllers' `onJsBeforeUnload` confirm at once.
- **The page is held silent while downloaded songs stand in** (`config.hold`, found 2026-12-22
  from a phone report). The YouTube Music page holds Android's audio focus while it plays; when
  the offline player takes over, Chromium gets the loss and lets go. If the page then starts
  again (a phone that slowed the background page let a stalled song resume after the switch),
  it takes the focus back and the offline player stops for good: silence, "paused" in the app,
  and Play there started a downloaded song. While the source is `OFFLINE` the page refuses
  `play()` unless the user tapped (`navigator.userActivation`); the app's own play commands and
  `openInPage` clear the hold. Settings → Diagnostics notes when downloaded songs stop because
  another player took the sound. The trigger in that report was a stall with Wi-Fi working;
  the emulator kept background playback smooth for 8 minutes behind Chrome, so the slowdown
  was the phone's.
- **The held page stays on its song** (found 2026-12-26, also in build 51). Offline, YouTube
  Music fails every song ("An error occurred") and moves on to the next one about 10 s later,
  through its whole queue: the song screen ended on another song at 0:00 while the app played a
  download. A song's end and each failure move on through its queue store (`ytmusic-app`'s
  `inst.queue.store`, Redux): `SHIFT_AUTOPLAY_ITEMS`, then `SET_INDEX`. While `config.hold`,
  `shield.js` (`holdPage`, `guardMusicQueue`) pauses through the player API, drops those two
  actions, calls off its own autoplay (`scheduleAutoAdvance`, `scheduleAutoplay`,
  `waitForAppQueue`, `startIfPending`) and remembers the song (`internals.hold()`: `song`,
  `queueRefused`, `queueGuard`, `tapCleared`); the heartbeat guards a queue store found later
  (a page loaded while held). A real tap (trusted, moved less than 16 px) on a control that
  starts playback (play/pause, Next / Previous, a queue song, a song's play button, link, row
  or tile) clears the hold at `pointerup` capture, before YouTube Music's own handler; the
  player bar itself, the video and album tiles do not, and the app's next config while
  downloads play (hidden, covered) holds the page again. A song that failed this way stays
  stuck (state -1, no media): neither its play nor `yt-navigate` to it loads it again, so
  `openInPage` of that song, the app's `play` / `togglePlay` and a real tap on the play button
  load it through `player.loadVideoById` (only a song held now or held at the switch, never
  one still loading). Its `/youtubei/v1/next` had failed too, and `loadVideoById` fetches only
  `/player`, so its Up next / Lyrics / Related tabs stayed a spinner (found 2026-12-26). YouTube
  Music asks for `next` again only when its queue index changes (`zGb` in its queue service); a
  `yt-navigate` to the song playing is ignored with an index and, without one, starts a new queue
  (the song restarted, or the index pointed at another song). So `reloadStuckSong` also runs
  `ensureMusicWatchNext`: 1.5 s later, if the song screen has no server answer for that song
  (`playerPage.playerPageWatchNextResponse` with `trackingParams`), it asks through YouTube
  Music's own `networkManager.fetch('/next', …)` with the queue item's watch endpoint (videoId,
  playlistId, index, params, playlistSetVideoId) and dispatches the five actions its queue service
  dispatches after its own answer (`SET_PLAYER_PAGE_WATCH_NEXT_RESPONSE`, `SET_PLAYER_OVERLAY`,
  `SET_PLAYER_PAGE_WATCH_NEXT_METADATA`, `SET_PLAYER_PAGE_TABS`, `SET_PLAYER_PAGE_TABS_CONTENT`):
  the queue and playback are not touched. Up to 4 tries 5 s apart while that song is shown;
  `internals.watchNextFix()` shows how it went. Such a song is also a lone video to YouTube
  Music's player: its `nextVideo()` / `previousVideo()` did nothing (the notification's Next after
  a return), so while it is shown the app's `next()` / `previous()` press YouTube Music's own
  `.next-button` / `.previous-button` (`songLoadedInPlace`), which go through its queue. (The
  app's WebView has no `navigator.mediaSession`, so `next()` / `previous()` otherwise use the
  player API.)
  While downloads stand in, the song screen is never shown: at the switch the downloads player
  covers it (`FallbackRule.coversSongScreen`), and `showMusicPage` / `expandPlayer` open the
  downloads player. A tap on Play or Next (bar, downloads player's own controls through a
  `ForwardingPlayer`, notification, widget) goes back at once once the connection is back
  (`FallbackRule.userMayReturn`: online, and offline at the switch or dropped since; after a
  weak-signal switch, where Android reported a connection all along, the taps stay with the
  downloads until 5 minutes have passed) (`FallbackRule.userReturn`, `returnToMusicOnTap`): Play resumes the downloaded song on YouTube
  Music at its place (an in-page open with `t=`, `seekIfShown`), unless within 5 s of its end;
  Next, and Play at the end, continue YouTube Music's queue. For 15 s (`FALLBACK_RETURN_HOLD_MS`)
  the notification stays "playing" and the page's paused reports of another song are left out
  (a song playing, a new open or the user's pause ends that); the song gone back to counts as
  expected to play (`FallbackRule.expectsPlayback`), so if it does not start the switch happens
  again.
  The automatic return is unchanged. The upcoming songs (`onMusicUpcoming`, where downloads
  stand in and YouTube Music continues) ignore the automix YouTube Music fetches for an album or
  playlist (`RDAMPL` + the address's list): it also starts with the song playing, and once
  reported it sent a return from an album's track to the automix instead of the next track.
  Checked on the emulator (Test_Phone_C, 26 Dec 2026) with a radio and an album: the page stays
  on its song offline, the first tap goes back in about a second, at the downloaded song's place.
- **Downloaded songs when the connection is gone.** Two clocks: `FallbackRule.trigger` uses ms
  since 1970 (the page's `stallAt`), `mayReturn` elapsed realtime (`NetworkMonitor.changedAt`).
  Android's "validated" network does not see a weak signal, hence the timeouts and the 5-minute
  wait before going back after such a switch. Keep the notification "playing" through both
  switches (`fallbackStartingUntil`, and the autoplay gap on the way back), or Android 12+ will
  not let the service back into the foreground from the background. A song paused in the middle
  (a call takes the audio) must not count as "should be playing".
  Under YouTube Music's search, album, artist or home page (no id in the address, the song in its
  player bar) the page names the song its player holds (`playerVideoId`, in `reportedVideoId`
  and `playingVideoId`), also at the song's end and after YouTube Music moved on to a song whose
  data never came. Named from the address or `details` alone, an ended song was blank and a
  moved-on one the last song at 0:00 with no length, so downloaded songs never stood in there
  (found 2026-12-26). The hold, the stuck-song reload and the Up next fill follow the same id,
  so a return with a search page showing resumes the right song and fills its Up next (checked
  on Test_Phone_B, 26 Dec 2026). As on the song's page, a queue that really ends while online
  (YouTube Music's Autoplay off, an album's end) with the app's Autoplay on lets downloaded songs
  start after 10 s (`NOT_STARTING`); not changed. `MusicStandInVmTest` feeds such reports to the
  ViewModel.
- **Play saved songs in the background** (27 Dec 2026, the owner's idea 1; `offline/BackgroundSongsRule.kt`
  is the rule, Settings → Music & downloads, under "Keep next songs ready": `backgroundSavedSongs`,
  off by default, in backups, greyed while the up-next cache is off). Measured: with the screen off
  YouTube Music's page took 8-12 % of a core and ~10 MB a minute (Flow 2 %, the YouTube Music app
  1.5 %) while the up-next cache already held the next songs. With the app hidden 15 s (not PiP),
  a song playing on YouTube Music's page, no videos in the app's queue, no sleep timer to the end
  and no stand-in, and the queue's next song saved (the cache, or an audio download), the ViewModel
  arms that song (`pageEndHold` → shield.js `config.endHold`, in every config push: the collector's
  and `currentConfigJson` share `playerConfigJson`; one-second tick and visibility
  changes, `armBackgroundSongs`) and, in the song's last 20 s only (`prepareNow`: a ready player
  keeps its codec and audio output set up), makes the app's player ready with the run paused
  (`OfflinePlayRequest(play = false)`; `OfflinePlayerController` runs each request and append in
  its own coroutine under a fair `Mutex`, so its collectors never suspend and the flows' small
  buffers never drop the switch's start; a list only made ready never starts on an error and
  skips no SponsorBlock part). At the song's
  end the page stays on it (`endHeld()`: its queue's SET_INDEX / SHIFT_AUTOPLAY_ITEMS dropped by
  the hold's queue guard, the page's own autoplay skipped; before the end nothing changes), and the
  report "ended" (or stopped within 2 s of the end, not by the user: `endOfArmedSong`) starts it
  (`startBackgroundSongs`): the offline stand-in's machinery with `fallbackBackground`, source
  OFFLINE first (the page is held: `config.hold`), then `endHold` cleared. Songs: strictly YouTube
  Music's queue after the song, while each is saved (`savedRun`; never FallbackRule.order's extra
  groups, and never the queue's last song, so the page always has one to continue with and an
  album's end keeps YouTube Music's own autoplay). The cache is not frozen in this mode
  (`refreshBackgroundUpNext` from the song the app plays), and songs saved later go on the list
  (`offlineAppendRequests`). Back to the page (`returnFromBackground` → `continueOnPage`, shared
  with `returnNow`: an in-page open of the queue's next song with `&list=`): at the end of the run,
  at the end of the song playing once the app shows (`offlinePauseAtEnd` follows "hidden"), or at
  Next with no saved song after it or with the app in front (hidden, Next goes to the next saved
  song). Should the app let go without taking over (shown before the end, nothing saved after all),
  a song left ended moves on by itself (`noteEndHold`, with `endHeld`'s own test, `songAtEnd`: the
  element's `ended` or player state 0; a song stopped in state 0 only once stayed at its end, its
  queue moves dropped). A saved copy the app's player cannot play (an error, also on the last
  song, which left it idle and the page held, silent) goes back to the page at that song and
  place (`onBackgroundSongFailed`, `BackgroundBack.FAILED`); the stand-in keeps skipping to the
  next file. A way back with the app hidden holds the stand-in's NOT_STARTING for 30 s
  (`RETURN_START_MS`, `backgroundReturnGraceUntil`; a lost connection and a stall still switch at
  once) and keeps the notification "playing" 45 s (`RETURN_HOLD_MS`: those 30 s plus 15 s for the
  stand-in's switch; ending both at 30 s sent "paused" just before the stand-in's "playing", which
  Android refused, see "Foreground service rules"), and the page is woken (`playerPageWake`
  in BrowserController's `keepAlive`) 10 s before the last listed song ends (`wakePage`; only
  while the app's player means to play, or a pause there kept it woken as long as it lasted). While
  the app's player plays the page rests: `keepAlive` is false for the OFFLINE source
  (`hasWebMedia`). Measured on the emulator (27 Dec 2026, 60 s, screen off): held page 0.3 % of a
  core in the renderer and 18 KB, against 4.1 % and 4.3 MB with the page playing; the player
  WebView's `onPause()` has no caller at all, and with figures this low it is left so. Plays are recorded as the
  stand-in's are (`isMusic`, `fromDownload`: play log, Recap, recommendations, history). The cache
  now saves YouTube's Opus audio (`StreamChoice.cachePlan`, itag 251 WebM ~160 kbps, what the page
  plays); for user downloads see "Song audio" below. SponsorBlock's "Non-music part" set to Skip is
  skipped in the app's player (hashed lookups per song while armed and for songs added, only
  while online, with the page's own category list so SponsorBlockClient's cached answer serves
  the page too; `offlineSkips`, player messages at each part's start). Saved songs play at YouTube
  Music's levelled volume (see "Volume levelling of saved and downloaded songs" below). Diagnostics: "Background
  saved songs: N played, last switch HH:mm (why back)", plus when another player took the sound in
  this mode (not the stand-in's "Downloads stopped");
  logcat `Background saved songs: switched after <id> / back to YouTube Music (<why>)` (and "armed"
  in test builds); shield.js `internals.endHold()`. Not yet checked on a phone: the gap at the
  switch (on the emulator probably under 0.5 s, not measured on audio), and the way back hidden
  on mobile data.
- **Music data saver** (27 Dec 2026, the owner's idea 2; `offline/UpNextRule.kt`). "Keep next songs
  ready" saves 4 songs ahead on Wi-Fi and 3 on mobile data (`UpNextRule.ahead(NetworkMonitor.kind)`,
  the owner: "keep the count 3"; a move to mobile data deletes nothing already saved, it only stops
  fetching at 3; a 4th song being fetched at the move stops and keeps its bytes, `UpNextCache.keptName`,
  and its next fetch goes on from them, so nothing is fetched twice), and only once the song playing has played 30 s (`ListenClock`, fed by the page's
  and the app player's state reports; pauses not counted; a video on the page, the user's own
  download or the stand-in stop it, `ListenClock.stop`, as the song may never report its pause;
  `upNextListenTick` starts the cache at the 30 s mark instead of the next refresh). At a new song the fetch running for a song still
  wanted finishes (`finishRunning`), no other starts. Both refresh paths (page, and idea 1's
  background songs) use it. Each fetch writes a temporary file of its own (`partName`, numbered): a
  worker stopped (offline, a pause) and a new one started at once could both be on one song, and the
  old one's clean-up deleted the new one's file. A song that can never be saved (longer than 20
  minutes by the queue's own `dur`, no lookup needed; YouTube says unavailable, private,
  age-restricted: NewPipe's `ContentNotAvailableException`, `lastsForSession`) is not looked up again
  while the ViewModel lives; other failures (bot check, network) after 10 minutes as before. The
  network parts are `UpNextCache.SongSource` (tests use their own, `UpNextCacheTest`). Under 1 GB
  free on the phone (`MIN_FREE_BYTES`) nothing is fetched; that stop is now shown in Diagnostics
  ("Saved / failed: … stopped: under 1 GB free on the phone", `Stats.lowSpace`, one logcat line):
  it was silent, and is one likely cause of a radio that saved nothing for minutes and was fine
  after a restart (which empties the cache's folder) in the final check of 28 Dec 2026 (5b, not
  reproduced). The other one (final review, finding 3): `refreshUpNext` returns early while the
  song YouTube Music plays is not in its reported upcoming list (a stale queue); that is now one
  logcat line per song ("Up next: the song playing (<id>) is not in the upcoming list ...") and
  "waiting: the song playing is not in YouTube Music's upcoming list (since HH:mm)" after Saved /
  failed (`UpNextCache.noteQueueMiss`, `Stats.queueMissSince`); the behaviour is unchanged. Checked on Test_Phone_B: nothing fetched for 30 s, 3 ahead on mobile
  data, the 4th fetched at once when Wi-Fi came back. shield.js: the sound-only lowest quality now
  also applies on YouTube Music's player page while a song is in its player (`musicQualityPage`,
  `qualityVideoId` = `playingVideoId()`); the app's chosen quality is never applied there
  (`chosenQuality` is 'auto'), and the picture is reloaded on return only when its video shows
  (`musicPictureShown`: `ytmusic-player-page[player-page-open]` holding
  `ytmusic-player[video-mode][player-page-open]`, Up next / Lyrics panel down; read over CDP: both
  elements carry both attributes on the open song screen, and the mobile site's Song/Video toggle is
  disabled with `video-mode` kept in either `playback-mode`), else the range is just reopened and
  the picture comes back at a heartbeat once the screen shows. A wait for data after the switch
  (`quality.blocked`) stops further switches only for that song on YouTube Music (its page lives
  for hours), for the page on m.youtube. Checked over CDP: YouTube Music's `#movie_player` has `setPlaybackQualityRange` /
  `getAvailableQualityLevels`; hidden it went to 144p (itag 160 / 394) with the sound still Opus
  251, autoplay moved to the next radio song as before, and the picture came back on return.
  Diagnostics: "Data this session: app downloads X MB, pages and the rest Y MB"
  (`diagnostics/DataUsage.kt`: an OkHttp network interceptor counting body bytes as read, also of
  a body that failed half way, on `NewPipeSupport.http`, which carries
  downloads, saved songs, smart downloads, NewPipe lookups and the light InnerTube requests;
  the rest is `TrafficStats.getUidRxBytes` since process start less that; read once each time
  Diagnostics shows, off the main thread, `produceState` in `DiagnosticsCard`: TrafficStats is a
  binder call and the card recomposes at every change of its numbers).
- **Song audio: Opus** (27 Dec 2026, the owner's "free audio quality"; `AudioChoice` and
  `StreamChoice.audioPlan(audios, choice)` are the one place). YouTube's best audio without an
  account is Opus itag 251 (WebM, ~130-160 kbps VBR); 256 kbps AAC is Premium only (no 320).
  Saved copies (`cachePlan`) and smart downloads take Opus (falling back to AAC 140). Smart
  downloads' budget counts songs as that Opus (`SmartRule.BYTES_PER_SEC` 18 400, about 147 kbps,
  15 % over AAC's 16 000; the owner agreed on 28 Dec 2026, so the reviewed rule's KDoc says so):
  1 GB is "≈ 243 songs" (279 before). The download sheet offers "Best quality (Opus, about 160 kbps)" (default from Android 10) and "Most compatible
  (AAC, 128 kbps)" (default on Android 9 and older); no song quality in Settings (an earlier owner
  decision). The choice is kept in an audio row's `targetHeight` (0 AAC, as every older row; 1
  Opus; no schema change). A manual Opus song is remuxed into Ogg Opus (`Container.OGG`, `.opus`,
  `audio/ogg`, MediaMuxer `MUXER_OUTPUT_OGG`, Android 10+, no re-encoding), checked after writing
  (`MediaRemuxer.checkOggOpus`: one Opus track within 2 s of the source's length), else kept as
  `.webm`; where Android's MIME table does not know `.opus` (`MimeTypeMap`), it is saved as `.ogg`
  so MediaStore does not rename it `x.opus.ogg` (`OfflineStorage.publicOggName`; not checked on an
  Android 10-12 device);
  smart downloads stay `.webm` inside the app. Checked on Test_Phone_B (Android 17): MediaStore
  took `x.opus` as audio/ogg with its duration, ffprobe read a valid Ogg Opus (48 kHz stereo,
  145 kb/s, decodes without errors) and it plays in the downloads player. Labels are "Opus · N
  kbps" / "AAC · N kbps". The YouTube Music page itself plays Opus 251 on Wi-Fi (shield.js
  `musicAudioFormat`: `getVideoStats().afmt` plus the format's codec and `averageBitrate`; state
  `aud`, Diagnostics "Music audio: Opus 251, ~139 kbps"), so its formats are not filtered.
- **Native video player experiment, Stage 0** (`nativeplayer/`, 27 Dec 2026, the owner's go-ahead
  for "its first stage"; design study: proposal, critique, ftatube-fit; the owner accepted that
  videos played natively are not counted as YouTube views). Settings → Diagnostics → last row,
  "Native video player (experiment)", off by default; stored like upload alerts (this
  installation's id, `native_video_device`: not in backup files, not synced), read at each open
  (a video link opened at a cold start, before the stored settings are read, waits for them:
  `BrowserController.open` → `storedPreferences()`; it read as the default, off).
  On, `BrowserController.open` asks `NativeVideoRule` whether the video may go native (an
  m.youtube / www.youtube watch address; not a Short whatever its address (a `/watch?v=` Short
  the app knows from the Shorts tab, a feed or an earlier `/shorts/` answer is refused at once;
  the library's `videos.isShort` is asked right after the start; once the streams come, NewPipe's
  `isShortFormContent` (false for a lookup by id: an unseen Short played natively in the smoke
  test) and, for an upright or square video of up to 3 minutes only, one cookie-less
  `HEAD https://www.youtube.com/shorts/<id>` without redirects (`ShortsAddressCheck`: 200 is a
  Short, 303 to `/watch` is not, no clear answer counts as a Short; measured from the PC
  28 Dec 2026, Short 0SV9XFtqNAo 200 in 1.0-1.4 s, video IHZwWFHWa-w 303 in 0.13-0.17 s; answers
  kept in memory, `ShortsAddressRule`) decide before anything is prepared. Any of them hands it to
  the page, logged and counted as "stays on the page (Short)" (`NativeVideoStats.shortsToPage`,
  "1 Short left to the page"), not as a fallback: a Short that played natively ended in the
  page's next() going to its `/shorts/` page, which failed to load, final check of 28 Dec 2026),
  YouTube Music, a `list=` mix or playlist,
  videos in the app's queue, a video the page already shows that it does not hand over (see
  "Switching players" below), downloads playing, a
  video that fell back in the last day, or anything for 2 h after a bot check, or anything for 30 min
  after YouTube refused the native streams twice within 30 min (`NativeFallbackMemory.gateUntil`,
  causes "HTTP 403" and "limited addresses", `webReason` "streams refused", as Flow's
  `ClientGateTracker`; logcat "streams refused again" and Diagnostics' last line say so); captions wanted no
  longer keep a video on the page since 28 Dec 2026, see "Captions" below). Then `config.nativeVideo` names it before the page is asked, and
  shield.js `stripForNative` deletes that video's `streamingData` and ad entries from its player
  response (never a live one); the page keeps title, Subscribe, the Like row, description,
  comments and related videos. Measured on the live site (Playwright, Pixel 7 profile): no
  `videoplayback` request, and YouTube's own "An error occurred" overlay inside the page's top
  16:9 player box, which the native SurfaceView covers; nothing re-fetched in a loop. The page's
  `play()` is never refused (AGENTS "Feed previews"). `NativeVideoPlayer` extracts with NewPipe
  (the pinned commit; 6 s limit, `EXTRACT_TIMEOUT_MS`: 528 opens measured streams in after
  1.5 s median, 2.4 s at the 99th percentile; it was 12 s, which kept a stuck open waiting that
  long before the page was asked, fallback audit of 28 Dec 2026; the first extraction of a process,
  until one has succeeded, gets 10 s, `NativeFallbackRule.extractTimeoutMs` /
  `FIRST_EXTRACT_TIMEOUT_MS`: NewPipe starts cold and fetches YouTube's player script, reviewer
  finding 4 of release-final; the decoder list is read on the IO thread too), picks streams
  with `NativeFormats` (the quality rule's height, Auto = 1080p on Wi-Fi / 480p on mobile data as
  a fixed height, compared with the stream's quality step, `VideoCandidate.quality`: YouTube's
  label, else the shorter side, because YouTube's format height is the long side of an upright
  video, 1920 for its 1080p; VP9 with a hardware decoder, then H.264, AV1 only in hardware, never
  HDR / 10-bit; a decoder must take the stream's own width, height and frame rate
  (`areSizeAndRateSupported`, either way round; a width derived from 16:9 is made even), or a
  VP9 stream counts as software and others are passed over; original Opus sound; a video with only
  a muxed stream or under 480p goes to the page) and plays a `MergingMediaSource` of two
  progressive sources read in ranges of about 30 s of the stream (`ChunkedStreamDataSource`,
  visionOS user agent for visionOS addresses; see "Addresses served only for the first minute"
  below). A time asked for before the streams came (a Continue card, a timed link
  opened again) is kept for the start. Its view (`NativeVideoFrame` in `playerHost`, above the
  WebView: the top 16:9, the whole page in PiP) has minimal controls (tap: play/pause, time, seek
  bar, the CC button when the video has captions; hidden after 3 s while playing, and whenever they cannot be seen: app hidden, player not
  full size, PiP, `setControlsSeen`; paused, they stayed up with their 500 ms tick, also in the
  background). There is no third `PlaybackSource`: `routeReport` lays the
  native playing, position, anchor, first frame and size over the page's report of that video
  (`mergeNative`; the page's old video's reports are dropped until it shows the native one; a
  move to a Short that goes to the Shorts tab, after which the page is put back, does not let the
  native video go: review of round 2, life-3), so
  notification, lock screen, mini-player, history and PiP follow it, and `play` / `pause` /
  `togglePlay` / `seekTo` / `previous` go to it while it is active.
  - **"Playing" is the page's meaning** (`NativePlaybackRule.reportsPlaying`): asked to play and
    playing or waiting for data (also while extracting), not ExoPlayer's `isPlaying` (false while
    buffering: every rebuffer read as a pause and the notification service left the foreground,
    which Android 12+ does not let it re-enter with the screen off). Waiting shows as `anchorRate`
    0 and `stallAt`. Toggles (overlay, mini-player, notification, PiP) go by the wanted state
    (`wantPlay`, kept in step with `playWhenReady`), never by "is playing now" (a pause while
    buffering or extracting played instead). The position tick runs only while playback is wanted.
  - **Hidden** (not PiP) for 3 s: the video track is disabled (sound only, nothing of the picture
    fetched or decoded); shown again, it comes back at once from the position playing (a short
    wait for data).
  - **SponsorBlock**: the app's own lookup (hashed, as for the page) drives automatic skips of
    Skip-mode "skip" parts (`NativeSponsorRule`; modes read live). Not done natively: Button mode
    chips, mutes, the highlight mark, the Undo chip or banner, and the skip-from-0 Previous rule.
  - **Its end and Next**: the page's player has no streams, so neither its autoplay nor its
    end-of-video advance runs. 3 s after a native video ended (nothing queued, not paused), and on
    Next, the app asks shield.js `nextAfter(id, auto)` for the video the watch-next response named
    (as `scheduleAutoAdvance` picks it: a mix's or playlist's next item keeps list and index, a
    suggestion only with Autoplay on; Next ignores Autoplay) and opens it as a queued video opens
    (`openNextAfterNative`: in-page, where the player is, from 0:00, timed; it may go native
    again), also with the screen off (the autoplay gap keeps the service). None named: the page's
    own `next()`.
  - **Page full screen is refused** while native: the page's upright pull and armed tap do nothing
    (`nativeShown()`), `onUprightCandidate` is not sent, and `onShowCustomView` answers
    `onCustomViewHidden` (the page's full screen would show only its error over the native
    picture, with the sound behind it). The floating card is off for it (`canFloat`; a
    SurfaceView does not follow the scaled page).
  - **Shown again by Back.** A video the app let go without a fallback (another one tapped in the
    page or opened by the app; `nativeLetGo(id, sec, openT)` tells the page where, 0 for a video
    that ended or was within 10 s of its end, `NativePlaybackRule.letGoSec`, and the `t=` of the
    app's open, -1 for none) keeps its stripped response in YouTube's cache; shown again by Back or
    the page's history with no fresh response, shield.js `reviveStripped` has its player
    `loadVideoById` it there after 1.2 s (heartbeat; once), but only once the page has shown
    another video and come back to it (`away`, from the history hooks, `noteNativeAddress`): the
    old page goes on running while the app loads another, and once started the let-go video there
    (review of round 2, page-1). A video the app gave up (a fallback, also one waiting for the
    network) has no let-go point and is never revived: the app hands it over itself. Usually
    YouTube fetches a fresh response instead (with its streams), and its player then started from
    0:00 (4702 test, 27 Dec 2026); `noteNativeKept` clears the mark and, only when the page went
    back to it (popstate: `nativeStrip.back`; a tap on it in the page, its autoplay or an open by
    the app start it as YouTube does), sets a `pendingSeek` to the let-go point (`afterLoad`, as a
    tapped video's resume), unless the address names a time other than the app's own open's
    (`openT`: the app's resume point stays in the address after an in-page open). The page keeps
    the 8 videos stripped last (one stripped again moves to the end). `internals.nativeStrip()`
    shows `revived`, `resumed`, `letGo`, `away`, `openT`, `back`, the seek and the paused hold.
    YouTube's own start (the address's `t=`) still played a few seconds before that seek landed,
    an audible replay: the sound is held off (`resumeHush`: muted once the element holds that
    video, back as it was once it plays at the point, the 'playing' recheck done; at most 20 s; not
    put back if the user muted; section 4's unmute leaves it alone meanwhile). Final review of
    28 Dec 2026: "back as it was" is section 4's unmute (`ensureSound`) for a video YouTube had
    started muted; a SponsorBlock mute part at the point keeps its muting (`sponsorMute.wasMuted`
    takes the pre-hush state); a seek after a touch (3 s) ends the hush at once at the user's place;
    and YouTube's own start arriving after the seek landed is caught for 5 s (`resumeGuard`: a seek
    to the address's start time with no touch is muted and pulled back to the point, once).
    `internals.nativeStrip().hush` shows on / guard / pulledBack / userSought.
  - **A notice never covers another video.** While the native player has a video, the page's
    load-failure and open-waiting notices show only when their address names that video
    (`NativeVideoRule.noticeShown`, in `MainActivity`): a failed `/shorts/` page's "Trying again"
    stayed over the next native video, which played with sound and no picture.
  - **Fallback** (`NativeFallbackRule`): extraction error or timeout, live, no fitting streams, a
    player error (HTTP 403/410, decoder) or waiting for data over 8 s with the network up for 8 s
    (`onlineForMs`: a wait that began offline once gave up the moment the network came back): the
    strip is cleared first (`pushConfig`), then shield.js `nativeFallback(id, sec, play)` has the
    page's player `loadVideoById` at that point and sets a `pendingSeek` there ('later' when the
    page never stripped it: its response comes whole; 'no' loads `watch?v=&t=`), and
    `holdForPlayerSwitch` keeps the notification "playing" up to 20 s (then the service follows
    the page's state). The handover point is the
    native position when the native player had this video's streams (0 too: a restart), else the
    time asked for (the open's, or a seek since, 0 too; `handoverSec`). **Paused stays paused**
    (review of round 2, life-1: `loadVideoById` plays by itself, so a paused or closed video
    started on the page after a 403 or a long offline wait): `play` is the native player's wanted
    state; false, the page sets `userPaused` and pauses each start YouTube makes
    (`holdHandoverPaused`, capture listeners for `play` / `playing`) until the app's play, a play
    right after a trusted touch on the page, another video or 2 minutes; a page the app loads for
    it (the 'no' answer, the watch's reload) gets `config.nativePaused` and does the same from
    document start; the notification is not held "playing".
  - **The last frame stays until the page's picture is there** (fallback audit of 28 Dec 2026,
    item C; the owner's principle: "if youtube blocks the native player, app should fallback to
    webview player as seamlessly as possible"). Before, the native picture went at the fallback and
    the page's stripped player showed YouTube's "An error occurred", then black, for the 1.5-6 s
    its player needed (a new `/player` answer, plus the SABR backoff when a pre-roll was
    stripped). Now `NativeVideoPlayer.fallBack` first copies the picture on screen
    (`PixelCopy` of the SurfaceView, before the player stops and the surface is released; at most
    `STILL_COPY_MAX_MS`, 300 ms, then without it) into `still` (`NativeStillFrame`, over
    `native.view` in `playerHost`, the same top 16:9; it never takes a touch: a touch's start
    takes it away and goes on to the page), only when a frame was drawn and is seen now (picture
    on, `controlsSeen`: app shown, full size, not PiP). shield.js `nativeFallback` ('ok') forgets
    a first frame the page itself drew of that video earlier (`frameShownFor`, set only by the
    page's own `requestVideoFrameCallback`: the page's video before a take-over, or a stale frame
    during an in-page open; the native player never reports to the page) and reports at once, so
    the page's next first-frame report is its new player's; otherwise its next ordinary report
    (`loadedmetadata`, `playing`) already carries `frame` false; `NativeStillCover` (pure, its KDoc is the rule)
    takes the still away at that report (or at once for 'later': the page had its picture), for
    'gone' / no answer, another video opened or loaded (`dropStillUnlessFor`), PiP, a touch, or
    10 s (`MAX_MS`; not while the handover waits for the network, counted again from the
    handover). Logcat "last frame held over the page" / "last frame goes (why)". For breaks with
    media left to play the sound gap is closed by make-before-break (next bullet); the others
    (stalls, decoder errors, failures at the open) keep this hand-over and its gap.
  - **Make-before-break** (`NativeSwitchRule`, its KDoc is the rule; the audit's item A, 28 Dec
    2026). Measured before on the emulator: 0.3-1.5 s of silence at every fallback, ~5.3 s on a
    video with a scheduled pre-roll (dQw4w9WgXcQ: the page's fresh load meets the SABR backoff).
    For the breaks that come with media still buffered (`NativeSwitchRule.prepares`: HTTP 403/410
    once the renewals are spent, limited addresses from the check ahead, a bot check met by a
    renewal, a caption fetch that failed while playing, the experiment switched off) and a video
    that has played, is wanted playing, not held for the network, with at least 1.5 s buffered
    (`eligible`, `MIN_AHEAD_MS`), the native player plays on (`NativeVideoPlayer.preparing`) while
    `BrowserController.beginPrepare` has the page's player load the video paused and muted at a
    point a little ahead: `targetMs` = native position + `leadMs` (3 s, or the predicted pre-roll
    wait + 3 s, at most 11 s; tuned on the final check of 28 Dec 2026, where the page was ready
    1.0-2.4 s after the ask without a pre-roll and 5.5-6.7 s with a 4 s wait), never past the
    native buffer's end less 0.5 s. A refused address is
    told the moment its request ends refused for good (`NativeStreamAddresses.onRefusedForGood`,
    from `ChunkedStreamDataSource`; only a prepare, never an earlier hand-over: Media3 itself
    reports the refused load only when the buffer has run out, 20-40 s later). Online only, and
    only when the page is the loaded m.youtube page of that video; else today's hand-over at once.
    Page side (shield.js): `nativePrerollWait(id)` is the hold-back YouTube would put on a fresh
    answer, read from the response stripped at the open (`prerollWaitMs`, as Flow's PrerollWait:
    0.8 x the START placement's `skipOffsetMilliseconds`, at most 8 s; an `adSlots` entry with a
    `playerBytesAdLayoutRenderer` counts as a pre-roll, 5 s skip offset assumed when it names
    none; that adSlots shape was not seen live, no pre-roll was scheduled in the two loads of
    28 Dec); `nativePrepare(id, at)` (config.nativePrepare first, and `nativePrep`, so
    `stripForNative` keeps the fresh response's streams although config.nativeVideo still names
    it; only `nativePrep` counts there, never config.nativePrepare alone: a page that replaced the
    preparing one has no hold or mute, and kept streams played beside the native player) `loadVideoById`s it there with a `pendingSeek`, pauses YouTube's own start
    (`keepHandoverPaused`, strictly: no exception for a touch on the page meanwhile), mutes the
    element (`muteForPrep`; section 4's `ensureSound` leaves it alone while `nativePrep.id`) and
    forgets a first frame drawn before; `nativePrepareState(id)` (polled every 0.5 s,
    `CHECK_MS`) answers ready (media of that video, readyState >= 3, not seeking, the point
    sought, within 1.5 s of it), loading, stuck or gone, its time (`t`), the end of its buffered
    range holding that time (`be`, -1 none) and whether it drew a frame. The switch (`decide`):
    ready and the native position at the point, which is where the page actually waits (its `t`;
    looked at again exactly then); **ready late** (the native position more than 0.3 s past that
    point, 3 of 9 runs of the final check: a seek of m.youtube's player costs 0.55-2.9 s of
    silence even inside its buffer, measured in that check's CDP traces) the page is moved
    instead, `RETARGET`: `retargetPrep` → shield.js `nativeRetarget(id, at)` seeks it, still
    paused, muted and strictly held, to the native position + 4 s (`RETARGET_LEAD_MS`; never past
    the native buffer's end less 0.5 s, at least 2 s ahead, ending before the cap; at most 2
    moves, `MAX_RETARGETS`; 'no' / 'gone' spends the moves), and it is waited for again, so its
    seek happens while the native player still plays and the switch needs none; with the moves
    spent or no room, the switch seeks it as before (logged "past the point by N ms, the page
    seeks inside / beyond its buffer"); at once
    when the native player's buffer ran out (`onPlayerError` while preparing, a stall), it waits
    for data while the page is ready, the user paused / played / sought (the native player's
    `play`/`pause`/`seekTo` and Media3's own pause: `notifyPrepareUserAction`), or after 20 s
    (`CAP_MS`); 'gone' (another video on the page) ends the preparing and the native player plays
    on. **Offline** (`decide(online = false)`) a page counts only when it is ready, its buffered
    range holding its time (`bs`..`be` from `nativePrepareState`) holds the native position (start
    at most 0.3 s after it, end 1 s past it, `PAGE_COVER_MS`) and reaches at least as far as the
    native buffer (or the native player has nothing left: its buffer ran out, it waits for data);
    a move offline stays inside that range too. A page ready *ahead* with such a range is waited
    for until the native position reaches its start (not on the user's pause or seek, nor while
    the native player waits). Anything else is never switched to (not ready: it could not load,
    and m.youtube stayed on "An error occurred", the 4702 problem; ready but shorter than the
    native buffer: it would play its few seconds and stall where the native player had more, or
    be sought back before what it holds; review of 5308de4..cb33eb7, finding 1): the preparing
    ends (`nativePrepareCancel(id, true)`) and the native player plays on from its buffer,
    keeping the user's pause, play or seek; once that buffer ran out it is `HAND_OVER`
    (`giveUpPrep` → today's hand-over, which waits for the network before the page is asked).
    Such a copy may never have got its media (the network went first): the later `nativeFallback`
    then `loadVideoById`s it at the point (`nativeCalledOff`, `copyHasMedia`; answered 'later' it
    was left to YouTube's own retry, sound 26 s after the network came back instead of ~5 s, the
    hand-over tester's o2 run). Then `NativeVideoPlayer.switchOut`: the still is copied only if the page has drawn no frame
    of it yet, the native player stops (silent first: never two sounds), and
    `nativeFellBack(..., switchAtMs)` does the usual bookkeeping (fallback memory, the 30-min
    refusal pause and the 2 h bot-check pause still count; `NativeHandover`, `holdForPlayerSwitch`,
    `wakePage`) and calls `nativeSwitch(id, at, play, online)`: the page seeks to the native position (ms)
    if more than 0.3 s away, unmutes (not if the user muted, nor inside a SponsorBlock mute part)
    and plays, or stays paused (paused stays paused; **paused before the page was ready** (not
    readyState >= 3 with its own media, or still seeking: the user's pause 0.7 s after the trigger)
    its player `loadVideoById`s it at the pause point, held paused, instead of a seek of the
    `<video>` behind YouTube's starting player, which sat "seeking" through the pause, and Play
    then took 8.5-9 s and started at the prepared point, ~2 s past the pause; hand-over tester,
    28 Dec 2026; `internals.nativeStrip().prep.switchLoads`; offline (`online`, the app's
    `NetworkMonitor`) a copy that has its media is only sought, as a load would throw its buffer
    away and leave YouTube's error; review of 8656fd0, H2); **a broken copy** (YouTube's error
    over the player, or no media of the video 12 s after the preparing began,
    `NATIVE_PREP_STALE_MS`: the network went first), playing or paused, is loaded at the point too
    while online, rather than sought on an empty player and left silent until the hand-over
    watch's 8 s "stuck" reload (review of 8656fd0, H1; `prep.brokenLoads`); a copy ready here (readyState >= 3 with its own media, not seeking) is never broken, even with YouTube's error from the stripped page still drawn over it: a load would throw its buffer away, review of e2449e4, finding 5). Checked on the emulator (hand-over tester, build 5706, Test_Phone_C, 28-29 Dec 2026; a broken copy made by blocking only the app's traffic, `cmd connectivity set-chain3-enabled true` + `set-package-networking-enabled false <pkg>`: with the network really off the app calls the preparing off ~0.5 s later and `nativeSwitch` is never reached): the broken copy was loaded at the point (`brokenLoads` 1), page sound ~6 s after the unblock (YouTube's 4 s pre-roll backoff included), no error overlay, no rewind, the session PLAYING; offline and paused, a buffered copy was kept (`switchLoads` 0) and Play gave sound in 0.07 s at the pause; `nativeSwitch(..., online)` called directly sought offline and loaded online; switch gaps 0.09-0.18 s; a page whose media is already within 0.3 s
    is not sought again by its `pendingSeek` (marked applied: every switch sought before, 0.25-0.6 s
    of silence with the page ready there, final check of 28 Dec 2026); 'ok' starts the handover watch, anything else
    today's `nativeFallback` path. A `nativeFallback` of a video prepared there switches the same
    way (no second load). The page told nothing more (another video opened: `stopNative`) gets
    `nativePrepareCancel(id, false)` (stays paused, its sound as before); only the app's own
    `nativePrepareCancel(id, true)` (offline, ABANDON: its player plays on) keeps it muted and held
    paused for as long as config.nativeVideo names it, no touch exception, and section 4's
    `ensureSound` never unmutes the page's copy of the app's native video. Said by the app, not
    read from the config: `stopNative` cancels before its config drops the video, and the let-go
    video was left muted (review of 5308de4..cb33eb7, finding 3). The page answering 'no' / 'gone' to
    `nativePrepare`, or too little buffered by then: today's hand-over at once (`abandonPrepare`).
    Counted once, at the preparing's start ("fell back: X ... the page prepares while this plays
    on"); logcat "the page's player prepares at Ns", "the page's player moves to Ns (...)",
    "switches (why), the page ready after N s[, moved Nx]", "switched to the page's player at Ns";
    Diagnostics' last line "switched to the page's player after N s (why; ...)";
    `internals.nativeStrip().prep` (`moves` this preparing, `moved` in all). Measured on the
    emulator before the moves and the new leads (build 5501): 0.35-0.8 s without a pre-roll,
    0.7 / 3.1 / 1.3 s on dQw4w9WgXcQ with one (the two long ones ready late); expected now the
    page's play start without a seek. Measured after the moves (hand-over tester, 28 Dec 2026,
    build 5505 on Test_Phone_C, a fake HTTP 410 at ~1:30; gap = native AudioTrack stop to the
    page's time moving unmuted): 0.09-0.15 s without a pre-roll (3 runs), 0.09-0.14 s on
    dQw4w9WgXcQ with one (4 runs), 0.07-0.16 s minimized and with the screen off; no overlap, no
    rewind, no black frame, the session PLAYING throughout, no error overlay. A hidden page
    (screen off) did get its paused video ready (1.0 s in that check). Left: during a paused
    switch to a page not ready the session position flickered (0, 60000, 97054 ms, then right;
    seen before the load-at-the-pause fix, not checked since).
  - **No network is not a fallback** (`NativeNetworkRule`, 4702 test: a fallback while offline
    left m.youtube's player on "An error occurred" for good, or played from 0:02 instead of 3:07
    once the network was back). A network error (not an HTTP status) while `NetworkMonitor` is
    offline keeps the video native and waiting (reported "playing", `stallAt`; the player idle);
    when the network is back it prepares again where it was (Media3 keeps the position), or after
    more than 5 minutes offline hands over (now with a network). Online, 3 tries 2, 4 and 8 s
    apart, then the page. An extraction that fails offline waits the same way and extracts again.
    A fallback for another cause while offline waits for the network before the page is asked
    (`nativeHandoverWaiting`); meanwhile the page's reports of it (the stripped page plays nothing)
    read as the native video's did, playing if wanted and waiting at the point (`stallAt`), or the
    notification left the foreground after the first hold (review of round 2, life-4); the app's
    play and pause while it waits decide how it is handed over. A video paused or closed while it
    waits is neither prepared, fetched again nor handed over when the network is back (it buffered
    20-40 s of video, or played on the page, for nobody): the user's play tries then (life-6).
    `NativeVideoPlayer.networkWait` says "offline" / "retry".
  - **After the handover** (`NativeHandover`, `NativeHandoverWatch`): the page's reports of the
    video below the point are dropped for 20 s, then passed with the position raised to the point,
    with no time limit, so History, Continue, RecLog and the play log never take a rewind; it ends
    when the page reaches the point, the user seeks (the app's seekTo / previous, or a seek on the
    page's player within 3 s of a trusted touch on it: shield.js `nativeHand.userSeek`, or a time
    asked for when it is opened again: a Continue card, a timed link), or another video is opened
    (that video opened again from a list keeps it, as a load of it does: review of round 2,
    life-7). The app also asks the page every 3 s (`nativeHandoverState(id)`: playing /
    paused with its time, loading, stuck = no media and YouTube's error, no player response or the
    stripped one, gone): stuck after 8 s or loading after 25 s loads the page again at the point
    (`watch?v=&t=`, once, never offline); playing or paused more than 10 s before the point is
    sought there once; the watch ends at the point, on the user's seek, another video or after 2
    minutes. Logcat: `... waits for the network`, `tries again in`, `network back after`, `the
    page's player has no video (...), loaded again at Ns`, `sought to Ns`.
    Live: 0.3 s to playing for Big Buck Bunny, 12.8 s for a video with a scheduled pre-roll
    (probably the SABR backoff after a stripped pre-roll, see "Slow video starts"; not checked).
  - **Addresses served only for the first minute** (`NativeStreamAddresses`, found 27 Dec 2026
    with the test builds' `Native net:` request lines, `NativeNetLog`; NewPipe's issue 13824).
    About one extraction in four (19-32 % per round of 22 opens on the emulator) gives addresses
    YouTube serves only up to about 60 s of media: a range ending before that is answered, any
    range past it is refused with 403 for the picture and the sound alike, from either user
    agent, as `&range=` or POST, at once and seconds later. This was the "HTTP 403 ... after
    6-7 s" fallback (8 of 43 opens on build 4711): the sound's first 1 MiB request is 64 s of
    Opus, and Media3 retried the refused address 4 times over 3 s. A fresh extraction of the
    same video is usually served in full (8 of 8 made seconds later; made at once, about 2 in 5
    were limited again, once four in a row). Now requests cover about 30 s of the stream
    (`NativeAddressRule.requestBytes`, 256 KB to 1 MiB), so the start plays inside the minute; one
    1 KB request at 90 s (`checkAhead`, on IO after `prepare`) finds a limited extraction and,
    once the video has played 5 s past its start (`NativePlaybackRule.renewAheadNow`, from the
    tick; a renewal is a whole NewPipe extraction, about four requests, and an open left within
    seconds never reaches the minute; streams starting past the first minute, a resume or a
    link with a time, at once, as a limited extraction cannot play a second there), renews both streams with one fresh extraction (matched by
    itag and `clen`, the same file), 3 s between renewals, at most 4. Its answer is acted on:
    still limited after those (or no fresh extraction with the same file) hands the video to the
    page at once (cause "limited addresses"). A refusal of the player's own request renews at
    once and lets the check ahead renew too (it waits, at most 2 such renewals; the renewal runs on its own thread, as Media3 cancels
    a load by interrupting it; the refused answer is closed before the wait, and a load cancelled
    meanwhile asks nothing more). The budget starts again once an address was served past the
    minute and 5 s (`served`): later refusals (another network, to which the addresses are bound;
    an address past its expiry) get their own renewals. A renewal whose extraction got no answer
    (IOException, or any failure while Android reports no network) is not counted and ends the
    read as a network error, which the player holds for the network (`NativeNetworkRule`); so
    does a read whose renewal is still running after 15 s (it is tried again, from the renewed
    address, instead of falling back as "HTTP 403"). YouTube's bot check stopping a renewal ends the open's
    renewals and falls back as "bot check" (the 2-hour pause of native opens); no request is
    repeated against it. Only renewals a player request waited for restart the stall watchdog's
    clock (`renewedForPlayer`; the check ahead's own do nothing for a stream it waits on). What
    is still refused fails at once (`NativeLoadErrorPolicy`: no retries for 403/404/410) and
    falls back. Build 4712 (emulator; it renewed ahead at once, the 5 s wait is not measured on a device yet): 110 of 110 opens from 0:00 played natively, first frame median
    2.3 s, the same for the 26 renewed ones; from 2:30, 64 of 66 (both misses one 60 fps video
    whose software-decoded start ran into the watchdog after two renewals, before a renewal
    restarted its clock; 22 of 22 after). From past the minute a limited extraction costs about
    1.5-2 s per renewal (first frame median 5.6 s against 4.0 s).
  - Diagnostics: "Native video: N played, M fell back (causes)[, K Shorts left to the page]" and the last open
    (`NativeVideoStats`; an open counts as played at its first playing, `NativeOpenCount`, also
    one that played with the picture off while hidden and drew no frame; its first frame is added
    to the line, "when shown" after the picture was off); logcat `Native video: <id> ...` (formats, streams and first-frame times,
    cause, picture on/off, skips, the next video; never a title). Test builds (DUMP): `adb shell
    "am broadcast -a com.example.nativeplayer.TEST_SWEEP --es ids 'id1,id2'"` (`--ei pause_ms`)
    logs per id `Native sweep <id>: ...` (ok/exception type, heights/codecs/fps, audio itags,
    picks for Wi-Fi and mobile data, extraction ms); `adb shell am broadcast -a
    com.example.nativeplayer.TEST_FALLBACK` (`--es cause <word>`; `--ez exact true` sends it without "test: ", so "HTTP 403" counts towards the 30-minute pause; `--ez prepare true` makes it a make-before-break hand-over, whatever the cause, when the video is eligible, else today's) makes the native video fall back
    now (`NativeTestFallback`; the video then stays on the page for a day, until the process
    ends). Unit tests stand in for the extraction with `NativeVideoPlayer.extractionForTests`
    (null: it fails; `TestStreams`: those streams are prepared with the test's OkHttp client;
    NativePlayerTest) and `preparedForTests` (the media source goes to the test, which checks it:
    no ExoPlayer is made in unit tests, where nothing can play), and FreshAppSingletons resets
    both and `NativeVideoStats`.
  - **Flow first** (the owner, 28 Dec 2026: "for issues with native player, a good starting point
    is always to find out what flow does"). Flow (github.com/Flow-Tube/Flow, GPL-3.0, a YouTube
    client with a native ExoPlayer player; studied at commit 5939851, never run) is the reference
    for native player behaviour. Small adapted pieces are credited in their file headers
    (`NativeTapSeek`, `NativeCaptions.kt`, `CaptionRenderers`); the README credit is the owner's call.
  - **Double tap** (`NativeTapSeek`, pure; the owner: "i cannot double tap on it to skip forward
    or backward"). As the YouTube app and Flow: the video's width in thirds; a double tap on the
    left third goes back 10 s, on the right forward, and each further tap on that side within
    800 ms of the last (Flow's window) adds 10 s from where the seek began (`targetMs`, kept inside
    the video); the ripple (`NativeSeekRipple`: the side's arc, arrows, "10 seconds" / "20
    seconds", a circle from the finger; spoken by TalkBack) goes 800 ms after the last tap. A
    single tap shows or hides the controls at the finger's lift, never after the double-tap wait
    (Flow's default "instant" reveal): the second tap of a double tap then hides what the first
    showed. A centre double tap is one tap: its second tap does nothing (Flow plays/pauses there;
    the owner's brief: nothing special). The second tap lands where the first one just showed a
    control (play/pause in the middle, CC at the top right, the seek bar along the bottom), so
    while it may come (`NativeTapSeek.claims`: within the double-tap time of the last tap in the
    same zone, or on the seeking side while its ripple shows) the frame takes the touch at its down
    (`NativeVideoFrame.takesTouch`, `onInterceptTouchEvent`; review of the native polish, finding
    1; `double tap over the controls` dispatches MotionEvents through the view tree). Only while
    the controls can be seen (`setControlsSeen`: full size, app shown, not PiP); minimized taps are
    plain clicks. Not in full screen: the page's full screen is refused while native, so the native
    player is never there. The frame's touch listener reads taps (`onVideoTouch`: no movement past
    the touch slop) and clicks for a single tap, so TalkBack's click still toggles the controls
    (its description says only that: TalkBack's own double tap activates); a touch held past the
    long-press time shows or hides the controls too and is never part of a double tap.
  - **Captions** (`NativeCaptions.kt`; the owner: "yt's subtitles are wanted in native player
    too"). Source, measured 28 Dec 2026: the caption list of the same NewPipe answer the streams
    came from (`StreamInfo.subtitles`, read from the VISIONOS player response: no extra request)
    and the track's signed `timedtext` address fetched as it is with `fmt=vtt`, no Origin /
    Referer, no PO token (as Flow's `CaptionTrackResolver` / `captionHeaders`). The `pot` that left
    the page's own caption address empty (see "Ask about this video") is the web player's alone:
    from the PC, IOS caption addresses gave real cues for dQw4w9WgXcQ (hand-made 4.0 KB, automatic
    14.8 KB), aircAruvnKk (hand-made 27.3 KB) and IHZwWFHWa-w (automatic json3 320 KB) in
    0.16-0.29 s, and VISIONOS's for dQw4w9WgXcQ the same (its next player requests from the PC got
    the bot check). Test builds' `TEST_SWEEP` logs per video "captions N tracks (M auto), <lang>
    (hand-made|auto): K cues, X KB in Y ms" or the failure. Track (`NativeCaptionRule.pick`): the
    original sound's language (the chosen audio stream's `audioLocale`, `AudioCandidate.language`,
    else the automatic track's language), its hand-made track, else its automatic one; never a
    dub's transcript (`variant=timing-optimized`) or a translation (`tlang=`); else a hand-made one
    in the phone's language, else the first hand-made one. Text (`cleanVtt`): header lines, cue
    settings (`align:start position:0%` put automatic captions at the left edge), word times and
    `<c>` tags and YouTube's 10 ms in-between cues go; an empty answer is no captions. Played as a
    text track merged with the streams (`SingleSampleMediaSource` over `NativeCaptionSource`'s
    data source, load errors end the track, never the video; `CaptionRenderers` enables Media3
    1.6's legacy text decoding for it, as Flow does): `MergingMediaPeriod` loads only enabled
    periods, so the caption file is fetched only while the text track is selected (at most two
    tries 0.5 s apart, each cut at 3.5 s, one try for a 403/404/410 or 429; the text is kept for
    the open, and so is a failure: the CC check and the text track share one fetch, Media3 does not
    retry the text track (`CAPTION_ERRORS`), and after an answer without captions nothing more is
    asked in that open, after no answer (offline) not for 15 s, `NETWORK_HOLD_MS`, unless the CC
    check asks with the network up; review of the native polish, finding 2; playback never waits
    for it: Media3's `CompositeSequenceableLoader` counts only the picture's and sound's buffers).
    Media3 ends the text track at its error; text that arrives later (offline at first, CC turned
    on with the network back) is given to a new text track over the same streams and addresses at
    the position playing (`reloadForCaptions`, a short wait for data; finding 5).
    Shown when the video opens if YouTube's CC
    choice (`PageCaptions`: the last m.youtube report's `cc`, kept in SharedPreferences
    `native_video`, YouTube Music's reports never clear it) or Android's caption setting
    (`CaptioningManager`) says so (`NativeCaptionRule.shownAtOpen`). Styled by Android's caption
    settings (`SubtitleView.setUserDefaultStyle` / `setUserDefaultTextSize`), lifted above the
    controls' bottom bar while it shows. The CC button (top right, "CC" filled when on, outlined
    when off) toggles them and saves the choice as YouTube's (`PageCaptions.choose`, and shield.js
    `setCaptionsChosen` writes `yt-player-caption-persistence` in YouTube's shape; the page's
    reports saying otherwise are ignored for 8 s, its old value). With Android's captions on,
    turning them off with CC lasts for that video only. If captions are to show and YouTube gives
    no text for the track (an empty answer or an error after the two tries, online), the video
    goes to the page's player (cause "captions", `NativeFallbackRule.CAPTIONS`, a fallback like
    any other, remembered for the day as every fallback is), whose player shows YouTube's own. A
    caption address refused (403/404/410) more than 30 min into the open
    (`CAPTION_ADDRESS_FRESH_MS`: its signature expired, CC turned on hours later) hands over as
    "captions address expired" (`NativeFallbackRule.CAPTIONS_EXPIRED`), not remembered
    (`NativeFallbackRule.remembered`; finding 7): its next open gets fresh addresses. Captions
    wanted, the video has tracks but none `pick` takes (a dub's transcript, a translation, another
    language's automatic track only): the page's player takes it before anything is prepared
    (`CAPTIONS_NO_TRACK`, "no fitting caption track"; finding 8, the owner's principle: the page is
    the fallback). **HTTP 429**: after about 20 caption requests in
    ten minutes from the PC and the emulator behind it (the sweeps, 28 Dec 2026) YouTube answered
    every caption address, also ones that had worked minutes before, with 429 and Google's
    "Sorry..." page. A 429 is not tried again (Flow found the interstitial hardens with tries), and
    for 30 min (`NativeCaptionLimit`, in memory) a video opened with captions wanted stays on the
    page's player from the start (`webReason` "captions refused") instead of starting natively and
    handing over seconds later; videos without captions still go native. The video handed over by
    the 429 itself is also remembered for the day like any fallback (`nativeMemory`), so it stays
    on the page's player for that day even after the 30 min. Whether the page's own
    player gets its captions while the address is refused was not checked. **Captions on the
    page after a hand-over**: a hand-over for captions (`NativeFallbackRule.isCaptions`: captions,
    captions address expired, no fitting caption track) or of a video whose captions showed
    natively (`NativeVideoPlayer.captionsWereShown`) has the page's player show them for that video
    (`BrowserController.showCaptionsOnPage` → shield.js `showCaptionsFor(id)`, after 'ok' / 'later'
    and after a make-before-break switch; not after a load of the page, 'no'): every 0.5 s, at
    most 20 s, once the player has the video's caption list, `loadModule('captions')` +
    `setOption('captions', 'track', {languageCode, kind})` with `pickCaptionTrack`'s track (as
    Ask), until `getOption('captions', 'track')` names one; the `yt-player-caption*` keys are put
    back as they were right after and 1.5 s later (`captionPrefs` / `restoreCaptionPrefs`), so
    later videos start as the app decides. The player may also keep the track in memory across
    in-page opens (not seen on a device): the next video the page shows has it turned off once
    (`captionsAfterHandover`, `setOption('captions', 'track', {})`) unless the saved choice is on;
    only the next video's own media counts (its `loadedmetadata` after the address moved: the
    handed-over video's `playing` in an in-page open's first ~5 ms is not it), and the mark is used
    up only once it acted, or 8 s after that media came with no track shown (looked at again at 1,
    3 and 6 s: the player may apply a remembered track late; review of 5308de4..cb33eb7, 4). Checked on the live m.youtube.com (28 Dec 2026,
    Playwright, Pixel 7 profile, signed out): after `loadVideoById` that call selects the track
    (`getOption` follows) and saves "on" in `yt-player-caption-persistence` (hence the put-back);
    `toggleSubtitlesOn()` selects without saving. Not seen: the text itself, YouTube answered the
    PC's timedtext requests with 429. `internals.nativeStrip().captions`. A video with no tracks plays natively without
    captions (YouTube's player would have none either); no CC button then. Not done: YouTube's
    caption language menu, translations, the sticky caption language, srv3 styling and positions.
  - **Switching players** (the owner: "hopefully i would not have to do this home -> new vid ->
    history -> old vid"). (a) With the experiment on, an app open (History, Home, a Continue card,
    a link: `BrowserController.open`, never an in-page tap) of the very video the page's own player
    has (`pageCanHandOver`: a loaded m.youtube watch page showing it, not live in the app's state,
    `nativeReason` null) asks shield.js `nativeTakeOver(id)`: the page answers its time (the
    player's `getCurrentTime`, else the element's), length and ended, pauses its video, marks the
    video for stripping (`nativeTake`, 5 s, so a config sent before the app's own cannot let the
    reload keep its streams) and has its player `loadVideoById` it again, stripped as any native
    video. The native player then starts there (`startNative`), at the time asked for instead
    with `seekIfShown` (a Continue card), from 0:00 for a video at its end or within 10 s of it
    (`NativePlaybackRule.letGoSec` gives 0 there). 'gone' / 'live' / 'no' / no answer: it plays on
    the page as before ("already on the page"). Review of the native polish (findings 3, 4): every
    open, load and let-go of the native video ends a take-over still waiting for its answer
    (`endTakeOver`: its answer is dropped, and the page is sent the app's config again, as it had
    named the video native); asked again for the video it is taking over (a second tap on the same
    History row), shield.js answers the first answer's time without loading it again
    (`nativeTake.out`); the page's reports of that video while the answer is awaited (its player
    reloading it at 0:00) are dropped (`takeOverId`, at most 5 s), so History and the play log take
    no rewind; and a video still being brought to a hand-over's point (`handedOver`: switched off
    at 5:00, on again and reopened at once) is not taken over (the page's time is not the video's
    yet): it plays on there. (b) Turning the experiment off while a native video plays
    hands it to the page's player at once (`native.forceFallback(SWITCHED_OFF)`, the usual
    handover with its guard and watch, playing or paused as it was), not counted and not
    remembered as a fallback, so switched on again the video may go native again; only a change
    from on to off acts (a cold start's defaults read "off" first). Opened again with the
    experiment off, the page plays it ('same'). (c) Turning the experiment on while the page's
    player plays a video changes nothing until the next open (the owner's brief allowed it; that
    open, of the same video too, then takes it over as in (a)).
  - **Not in Stage 0**: native full screen, the floating card, adaptive or Auto quality
    (a fixed height; no step-down on a slow network, where the page adapts), a lower quality while
    only the sound plays (the picture is off instead), the For you topics the page reports while
    it plays (`reportTopics` needs its own `playing`: natively played videos add none), autoplay
    inside mixes (mixes never go native), YouTube's playback reports (views do not count), and the
    page stays kept alive behind the native player. Not gated by Android version (PiP on a
    SurfaceView before Android 14 is to be checked on an Android 13 emulator).
- **Volume levelling of saved and downloaded songs** (27 Dec 2026, owner-approved;
  `offline/SongLoudness.kt`; downloads and the switch 28 Dec 2026, the owner's "yes to all").
  YouTube Music's page plays a song at `video.volume = min(1, 10^(-loudnessDb/20))` (never louder);
  checked in the app's WebView over CDP: loudnessDb 1.76 played at 0.8166 ("100%/82%" in Stats for
  nerds), -3.46 at 1. The app's player now does the same for up-next cache songs (origin
  `UP_NEXT`) and for the user's own downloaded songs (below). `loudnessDb` depends on the client asking: it is
  `trackAbsoluteLoudnessLkfs - loudnessTargetLkfs`, the target -7 for YouTube Music's WEB_REMIX and
  -14 for the iOS clients (the same song: 1.76 on the page, 8.76 from IOS). So the absolute
  loudness is kept (per audio itag, else the video's `audioConfig`; `perceptualLoudnessDb` equals
  it) and compared with `MUSIC_TARGET_LKFS` (-7). Source, cheapest first: NewPipe Extractor does
  not expose it (no `loudness` anywhere in the pinned jar), but its player answers pass through
  `OkHttpExtractorDownloader`, which hands each `/youtubei/v1/player` answer to
  `SongLoudness.Capture` (parsed only for a song the cache is saving: `watch` before
  `streamInfo`, `take` after; 0 extra bytes). Only if that found nothing, one IOS `/player` request
  of our own after the song is saved (`fetchOwn`, ~33 KB gzipped, ~139 KB raw; on this PC IOS
  answers while VISIONOS, ANDROID_VR and TVHTML5 get the bot check and signed-out WEB / WEB_REMIX
  "The page needs to be reloaded"); never per play. The value lives in the cache's in-memory
  `Entry.loudnessDb` (gone with the cache). `OfflinePlayerController.applyVolume` looks it up for
  the song playing (`savedSongLevelling`) and sets `player.volume` after `setMediaItems` and at
  every item change, so a song's first moment can still play at the previous one's volume. Looked
  up then, not frozen into the MediaItem when the song joins the list: the own request ends after
  the song is already playable, often already appended to the background list
  (`SavedSongVolumeTest`). Logcat (no titles): at saving `Volume: <id>
  loudness X dB (NewPipe's answer|own request) -> volume Y` or `unknown (...) -> volume 1`, and
  when the player applies it `Volume: <id> loudness X dB -> volume Y`. Not checked: whether
  NewPipe's VISIONOS answer carries the loudness fields (bot-checked from this PC; if not, every
  saved song costs the IOS request).
  - **Downloaded songs** (`offline/DownloadLoudness.kt`). Levelled: audio-only downloads marked as
    music, manual or smart (`DownloadLoudness.levels`); videos (also music videos with their
    picture) and audio of other videos never. Each download keeps its song's absolute loudness of
    the saved format (one float per download id in SharedPreferences `song_loudness`; no Room
    column, so no migration; left in Android's backup with the database it describes): kept when
    the download finishes (`OfflineDownloader.keepLoudness`: `SongLoudness.Capture` around each
    `streamInfo` of a song download, itag from the saved stream's address; else one `fetchOwn`,
    only while levelling is on; never fails the download, a cancellation there is swallowed so a
    saved file never goes back to the queue). Songs downloaded before, and lookups that found
    nothing, are looked up by `DownloadLoudness.backfill` from the ViewModel: a minute after start,
    then at most once an hour when the connection comes (back) or the setting turns on, and an hour
    after a run that took its limit; at most 30
    songs a run on Wi-Fi and 10 on mobile data (~33 KB each), 2 s apart, newest downloads first;
    the format is read from the file type (`itagOf`: .m4a 140, .webm/.opus/.ogg 251). A failure
    while still online marks the song (asked again after a week, `RETRY_MS`); a failure that went
    with the connection ends the run and marks nothing. Each run first drops values of downloads
    that are gone (`prune`); deleting a download also drops its own. Logcat: `Volume: download <id>
    loudness ...` at download, one `Volume: download loudness looked up for N songs, M found` line
    per run; never titles.
  - **The switch** (Settings → Music & downloads → Volume levelling, `volumeLevelling`, on by
    default, in backups). `StreamShieldViewModel.savedSongLevelling` reads it live and answers
    null (volume 1) when off; `OfflinePlayerController`'s preferences collector calls
    `applyVolume()`, so turning it off or on changes the song playing at once.
- **Downloads.** Stream URLs expire and some need the client's user agent; `RangeFetcher` and
  `OfflineDownloader` handle that. Do not reintroduce placeholder or sample-video fallbacks.
- **Library sync** (`sync/`, Settings → Sync, December 2026). [sync/SPEC.md](sync/SPEC.md) is the
  contract with the post box (`sync/server/`) and the extension; change it only together with
  them, and keep `sync/test-vectors.json` passing. Things to keep:
  - **Every write to a synced table goes through `LibraryRepository` or `BackupManager`** built
    with `SyncEngine.getInstance(context).recorder` (the ViewModel's are). A DAO write elsewhere is
    only noticed at the next push or snapshot. Applying remote records writes the tables directly
    and must not call the recorder (it would send them back).
  - **Local history never syncs** (see Imports, SPEC 3/4): a local row (`watch_entries.localOnly`)
    never has a `watch` version in `sync_records`, so keep it that way (the import and a restore
    check `versionedWatchIdsAmong`). `SyncLibrary`'s sources leave it out (no record, no
    tombstone when it is removed from History, not in joins or snapshots). It becomes an ordinary
    row when the video is watched here again (`recordProgress` writes a fresh row) or a watch
    record for it arrives (`applyOne` calls `endLocalHistory`, then merges as for a row never
    versioned), and a restored newer viewing that is not local history does too. A watch clear
    removes it only when the clear's `u` is above both its `l` and its `localSince` (the `u` its
    version would have had: the import time on a syncing phone, 0 when imported with sync off, as
    joining marks ordinary rows), so a clear made before a syncing phone imported it leaves it.
    Code that writes `watch_entries` with `copy()` keeps the mark: decide whether it should.
    Backups carry `"localOnly": true`; Settings → Sync → Devices counts it.
  - **One engine per process** (`SyncEngine.getInstance`): the ViewModel's `SyncController` and
    `SyncWorker` share it, its mutex keeps their syncs apart.
  - **When it syncs** is `SyncScheduleRule` (5 s after start so a video opened at once comes first,
    on coming to the front unless a sync started < 30 s ago, ~30 s after a change while open but
    at most 2 minutes into a stream of changes such as playback progress, on leaving only when
    something waits, once when playback stops while the app is hidden (see Continue on another
    device below), hourly from WorkManager with a network). Never sync per event.
  - **Secrets**: the sync secret is in `sync.xml` (out of Auto Backup and device transfer, like
    `gemini_key.xml`) and in the invitation QR code, shown only on request for 2 minutes and
    hidden when the app is left. Never log the secret, auth token or keys. Only builds made with
    `-PwebviewDebug=true` log the codes the app shows (`Sync test code: …`) and accept a "scanned"
    code by broadcast, because emulators cannot scan: `adb shell "am broadcast -a
    com.example.sync.TEST_SCAN --es code 'ss-sync:1:…'"`. The receiver requires `DUMP`, which
    adb's shell holds and apps cannot get: keep it so, or any app could hand the phone a code.
    Its reply shows on the Settings screen (banner and the line under "Sync your library"), hidden
    under the "Add a device" sheet if that is open: close it first.
  - **Check code** (SPEC 6): after answering a computer's code, the phone shows six digits the
    computer must show too; the computer joins only when its user confirms they match.
  - **Paste a code / Copy code** (`sync/SyncClipboard.kt`, December 2026, the owner's decision for
    a refused or broken camera; an invitation then passes through the clipboard, accepted). "Paste
    a code" sits under "I already sync on another device" and beside "Add a computer": the
    clipboard is read on that tap only, and a code `SyncCodec.parseQr` accepts goes to
    `SyncController.onPasted` → `onScanned` (the scanner's handler: same messages, the check code
    for computers), cleared off the clipboard if it is still there. A pasted code that would send
    the key (a computer's code while syncing) or join a library (an invitation while off) is first
    asked about, naming the code's post box, with a warning when a computer's code names another
    post box (the clipboard is easy to fill remotely: phishing texts, other apps). Scans and
    TEST_SCAN are unchanged. "Copy code" under the invitation QR: plain text marked
    `IS_SENSITIVE` plus a random marker in the description, released when the code hides (sheet
    closed, 2 minutes, app left, sync stopped) but never clearing something copied since. Android
    10+ show the clipboard and its changes only to the app in front, so the activity and the Add a
    device sheet's own window (Material 3's sheet is a dialog window) report focus; the release is
    anchored at `onPause`, and the same text put back within 2 s (the emulator's clipboard
    sharing does this) still counts as the copy. An invitation never expires (SPEC 6): the note
    says to paste it only into FTATube on one's own phone. Emulator clipboard sharing copies
    such text to the PC's clipboard too: clear it after testing.
  - **Setting up a post box from the app** (`sync/CloudflareSetup.kt`, December 2026, owner's
    plan): "This is my first device" without a post box opens Cloudflare's token page with the
    permissions filled in (`TOKEN_PAGE`, Cloudflare's template link; in the phone's browser,
    never a WebView), the person pastes the key (`MainActivity` reads the clipboard and clears
    it), and the app makes the D1 database, uploads the post box's modules from
    `assets/postbox` with the binding, sets the cron, registers a random `ss-xxxxxxxx`
    workers.dev subdomain when the account has none, turns the Worker on there and waits for
    `/v1/health`; then it saves the address and starts syncing. Calls as wrangler 4.177 makes
    them (read from its bundle). The key is never stored or logged and the app forgets it after
    setup. Running it again reuses the database and subdomain and updates the Worker.
    `assets/postbox` must equal `sync/server/src/*.js` (PostBoxBundleTest); the post box makes
    its own tables (`sync/server/src/schema.js`; `npm run schema` after changing a migration).
    The user guide is `docs/SYNC.md`; its headings are the Learn more links' anchors
    (`SyncGuide`, the extension's `SYNC_GUIDE`; SyncGuideTest). Tested end to end on
    2026-12-23 with a brand-new throwaway Cloudflare account on the emulator; what it taught:
    - **Subdomain before cron.** Cloudflare refuses a cron schedule on an account without a
      workers.dev subdomain (403, code 10063 "You need a workers.dev subdomain"): register the
      subdomain first. 10063 elsewhere means "open the Workers page once"
      (`OPEN_WORKERS_PAGE`, with a button).
    - **A new address and the phone's DNS.** Checked seconds after Cloudflare made it, the new
      workers.dev name was not published yet, and Android then answered "no such name" for up to
      30 minutes (workers.dev's negative TTL) while the PC reached it. Sync's OkHttp client uses
      `FallbackDns`: the phone's DNS, then Cloudflare's DNS over HTTPS when it fails.
    - **Errors say where.** A failure names the step and Cloudflare's answer ("While giving it a
      web address: PUT workers/subdomain: HTTP 403, code ..."), also one log line (never the key).
    - **Try again** reuses the key after a fixable stop (email, Workers page, connection): kept in
      memory only, 30 minutes, dropped on success or a refused key; the clipboard was cleared.
  - **Post box address**: the published builds have none (no `-PsyncUrl` / `SYNC_URL` in the
    workflows, and none may be added: other people use the app, so the owner's post box must not
    be their default). Settings → Sync → Post box is set on the first device (joining devices
    take it from the code); the extension asks on its Sync page. `-PsyncUrl=https://…` puts one
    in a build for one's own use or tests (`BuildConfig.SYNC_URL`). The phone's builds take https only (Android's defaults,
    `res/xml/network_security_config.xml`). Test builds (debug, or made with
    `-PwebviewDebug=true`) also reach a post box on the PC over http at 10.0.2.2, localhost or
    127.0.0.1 (`network_security_config_local.xml`, picked by a manifest placeholder in
    `app/build.gradle.kts`; `SyncCodec.LOCAL_HTTP_ALLOWED` must match it).
  - **A post box named by a code may not be reachable** (an emulator's `http://10.0.2.2:…`, another
    computer's `localhost`). Calls to an address taken from a code have short limits, so joining
    ends with a plain error instead of waiting: the phone's `joinFromInvite` and `sendToJoiner` get
    a 20 s whole-call limit (`SyncEngine.Config.codeCallTimeoutMs`, covering several addresses of a
    name and the DNS fallback); the extension's join check and its answer to a join code use
    `CODE_ADDRESS_TIMEOUTS` (15 s for the answer and for idle, under the 30 s after which Chrome may
    stop an MV3 service worker) and throw `UnreachablePostBoxError` (`unreachable`). Text: "Could
    not reach the post box at <address>. Check that this phone|computer can open it, then try
    again." Nothing changes before that check, and a computer's post box failing does not write the
    phone's own sync error line. An address the user typed keeps the old "No connection" message.
    SPEC is unchanged.
  - Nothing brings androidx.fragment 1.0.0 since the code scanner is ZXing's (December 2026). If
    a dependency brings it again, lint stops the fast build
    (InvalidFragmentVersionForActivityResult); the commented-out constraint in
    `app/build.gradle.kts` lifts it.
  - Robolectric: an `OutlinedTextField` inside an `AlertDialog` never let the test clock settle
    (the test ran out of memory); Settings edits text in place (as the Ask key and the post box).
  - **Three implementations, one contract.** The app (`sync/`), the post box (`sync/server/`) and
    the extension (`extension/`) each have a README with their own notes; a rule that changes in
    one changes in SPEC and the other two. Rules that are easy to break: joining only adds (own
    tombstones and clears forgotten, then the device's own batches are read until a pull reaches
    the end), marking before saving `S` or resetting the cursor, no_space and a lost post box
    re-send every record *as it is*, and the restore check compares both the cursor and the
    highest id the device's own uploads got with `last`.
  - **Never restore the post box's database from an older copy** without every device stopping
    and joining again (post box README): ids are given out again, and the `last` check sees that
    only for a while.
  - **Testing in browsers** (December 2026): Edge and Brave load an unpacked extension from
    `--load-extension`, Chrome 137+ ignores it (use Puppeteer's `installExtension`); Edge needs
    Developer mode turned on with its own toggle (its Preferences are signed). Firefox under
    WebDriver BiDi cannot open `moz-extension://` or `about:debugging` pages, so the Firefox build
    was tested by hand. YouTube refuses to seek in a browser driven by automation
    (`navigator.webdriver`): every seek stalls, then "Something went wrong"; resume was checked in
    a normal Edge profile and by hand. The extension ignores synthetic (untrusted) clicks on
    YouTube's buttons by design: use the driver's real click.
- **YouTube Music song likes** (26 Dec 2026, the owner's decisions). YouTube Music's phone page draws
  no thumbs: `ytmusic-like-button-renderer` is only in the player bar's `.middle-controls-buttons`,
  which is `display:none` in its mobile layout (chosen by user agent, not width, so landscape does
  not show it). `shield.js` section 9 (`markMusicLike`) adds the app's own `#ss-music-like` thumb
  (Material THUMB_UP / THUMB_UP_ON, filled white when liked) at the end of
  `ytmusic-player-controls .content-info-wrapper`. A tap goes through `onLikeEvent` /
  `musicLikeButtonFor` with `playingVideoId()` and never reaches YouTube Music. The stylesheet
  `streamshield-music-like` (hides YouTube Music's Dislike, also `dislike-button-view-model`) and the
  marking of its own Likes (`MUSIC_OWN_LIKE`) apply without the song screen's row; only the app's
  thumb needs it. "Add to liked songs" (a `toggleMenuServiceItemRenderer`, icon FAVORITE /
  UNFAVORITE, sign-in modal) is dropped from every menu in YouTube Music's answers by
  `dropLikedSongsItems` (in `noteDetails`), found by icon, not text. Save to playlist opens the app's sheet
  of YouTube Music playlists (`onSaveVideo`); Report and Up next's Save chip, which only asked to sign
  in, are dropped (26 Dec 2026, see Music playlists). **Liked songs** (Music tab, right after Quick picks) = the LIKED list with a video
  row that is music (`videos.isMusic`, or a watch row with `isMusic`) and not a Short,
  newest first, `LIKED_SONGS_LIMIT` 100 (`LibraryDao.observeLikedSongs`); taps log surface `ls`
  (`RecLog.SURFACE_LIKED_SONGS`; like `sd`/`ff`/`nr` the learner ignores it). Its Download is a
  Music tab download (`musicTabDownloadTarget`, `fromMusicTab = true`). Quick picks and Liked songs rows have Add/Remove from liked songs
  (`toggleLikedSong`, `likedIds`); the downloads player header has Like (`offline_like`). No schema,
  sync or rule change: a liked song is already a seed in `MusicForYouRule` (+1, artist at most 3).
  `onLikeTap` carries the song's title, channel and length when the page has its player response
  (`TappedSong`); otherwise `blankLikedSong` fills the row at the first state report.
  `toggleLikeCurrent` decides by `likedSnapshot`, not `currentVideoActions.liked`, which lags after
  the player moves on.
- **Media notification position** (26 Dec 2026, the owner's phone, build 51: a song at 3:28 showed
  0:50). The service used to send `PLAYBACK_POSITION_UNKNOWN` at speed 1, and Android then counts
  from -1 at the last update, so the notification showed the time since the last render. Now
  `service/SessionPosition.kt` (pure, tested; `forSession`) turns the page's anchor into
  MediaSession position, speed and update time (`nowElapsed - (nowWall - anchorAt)`). `shield.js`
  `takeAnchor` keeps `anchorMs`/`anchorAt`/`anchorRate`/`live` in the state: `currentTime` at a
  `Date.now()` moment and the rate it moves at, 0 while paused, ended, seeking, waiting or in an ad.
  It changes only on discontinuities (`loadedmetadata`, `playing`, `pause`, `ended`, `seeked`,
  `ratechange`, `waiting`, an ad starting or ending, whatever the ad-blocking setting), so steady
  playback sends nothing; `pos` keeps its 10 s steps; not in the Shorts tab. Each anchor names its
  video (`posAnchor.id`, `mediaVideoId`): the address and player response name the next video before
  the media element holds it (YouTube Music moving on, in-page opens, the app's queue, with no
  `pause` on the swap), so a report naming another video sends -1, never the old position under
  the new title. "Unknown" always goes at speed 0, also between two songs and while a page loads;
  live streams and unknown lengths stay unknown with no seeking (service length 0). The ViewModel's
  service signature comes from the position the service gets (`positionMs|speed|anchorAt`, `-` when
  unknown), so a live stream's re-anchors send nothing. The downloads player takes the same anchor
  from ExoPlayer events. **Seeking from the notification**: `ACTION_SEEK_TO` / `onSeekTo` ->
  `PlaybackCommands.seeks` (a SharedFlow beside the command enum, each consumer in its own
  `launch`) -> `BrowserController.seekToMs` or `player.seekTo`; the player's `seeked` re-anchors.
  Check with `adb shell dumpsys media_session` (position, updated, speed) against `video.currentTime`
  over CDP; `internals.anchor()` shows the page's (id, media, ms). The "state is only reported on
  change" shield.js test counts a steady 2.5 s window, since every seek and speed change reports.
- **Song cover on the lock screen and in the notification** (26 Dec 2026, the owner's request;
  `service/CoverRule.kt` is the rule, `service/SongCover.kt` the loader). Songs only
  (`WebVideoState.isSong`; `StreamShieldViewModel.coverSpecOf` is the one place to widen it to
  videos): the session gets `METADATA_KEY_ALBUM_ART` and `METADATA_KEY_ART`, the notification its
  large icon, so Android 12+'s media player takes picture and colours from it. Sources, first that
  loads: the page's artwork (shield.js `artFrom`: of the player response's
  `videoDetails.thumbnail.thumbnails`, the smallest whose shorter side reaches 480 px, else the
  largest; state field `art`, `WebVideoState.artUrl`; YouTube Music gives songs (ATV) square
  covers up to 544 px on yt3.googleusercontent.com and music videos 16:9 up to 853x480; only
  YouTube's picture hosts over https are taken), then a download's saved picture (320x180), then
  `hqdefault` (Coil, its disk cache offline). Android WebView has no `navigator.mediaSession`, so
  YouTube Music's own artwork list is not there. The cover is all of a square picture, else the
  middle square of its 16:9 part, at most 512 px in RGB_565 (512 KB; a bigger bitmap risks
  TransactionTooLarge), and a 200 px copy for the widget: one cover kept per process, loaded once
  per song (a better source for the same song once more: `CoverRule.starts` / `keeps`, so a slow
  load of the song before never replaces the current one). The service names the song in the
  update (`EXTRA_COVER_*`, part of the ViewModel's service signature, constant per song), asks
  `SongCover` in `render()` while the cover is missing, and renders once more when it is kept;
  the session's metadata is sent again only when title, artist, length or cover changed. A cover
  arriving after `shutdown()` does nothing (`stopped`). Check with `adb shell dumpsys
  media_session` (`metadata: size=…` with the cover) and the lock screen.
- **Music playlists** (26 Dec 2026, the owner's decisions; `ui/MusicLists.kt`,
  `ui/screens/MusicPlaylistScreen.kt`, `browser/TemporaryList.kt`). YouTube's and YouTube Music's
  playlists are never mixed: what a playlist takes follows the surface it is saved from
  (`PlaylistKindRule`; `LibraryRepository.addToPlaylist` refuses the other kind, `createPlaylist`
  takes the kind). The You tab shows YouTube playlists and Liked videos without the liked songs (the
  complement of the Music tab's Liked songs); the Music tab has "Your playlists" (newest first, "+"
  makes one), a Liked songs screen and the music playlist screen (Play, Shuffle, Download as audio,
  Play next, Add to queue, Start radio, Rename, Delete, Edit to drag, per-song options). Downloads
  from there and from Liked songs are Music tab downloads (`musicTabDownloadTarget`, `fromMusicTab =
  true`; the owner's surface rule, 26 Dec 2026: what is done in the Music tab is YouTube Music's), and
  a download played never renames a song's library row (`LibraryRepository.keepsNames`: only blanks
  are filled; with YouTube's names it renamed the song in every list and moved its length a second;
  `recordProgress(fromDownload)` keeps the watch row's length too, which History reads first). Keep `enqueueDownload(DownloadTarget,
  Int)`: tests reach it by reflection. Playback is in YouTube Music's own queue: `TemporaryListClient`
  asks `www.youtube.com/watch_videos?video_ids=...&title=...` (no cookies; ids and name go to YouTube)
  for a temporary `TLGG` list and opens it at the tapped song; it is a real list there (Up next,
  next/previous, shuffle, Autoplay radio after the end). Things that cost time:
  - A list holds at most 50 songs (`TemporaryList.MAX`; more ids are ignored). The songs after the
    window go in with YouTube Music's own `queueAddEndpoint` (`shield.js` `musicQueueAdd`), as do
    Play next and Add to queue. Adds are a FIFO done one at a time; a waiting rest of a list must
    not swallow a Play next, and a new Play replaces an old rest. A queue that does not grow in 10 s
    is reported (`onMusicQueueFailed`, on all three bridges).
  - One id YouTube does not know makes `watch_videos` name no list and `get_queue` add nothing, so
    ids are checked first (`knownAmong`, 50 at a time; `TemporaryListClient` finds unknown ones by
    halving, known and unknown ids remembered). Unchecked only when YouTube answers no check (consent
    page, offline); then the fallback without a list is used.
  - A `queueAdd` sent right after `yt-navigate` is wiped by the navigation: it waits for the queue
    to hold the new song (`musicQueueStep`). Play next while the page loads waits for it, never
    plays over the song playing.
  - The same order and title give the same list id, so Shuffle landing on the order already playing
    answers `same` and only resumes (known, minor). A navigation to the song already loaded must
    leave out the index, or YouTube Music ignores it.
  - Never store a `TLGG` id (the lifetime is unknown; one list per Play); `reportMusicQueue`
    skips them so they never reach Music For you.
  - YouTube Music's sign-in items go from its answers by endpoint, not words (`noteDetails` walk):
    "Add to liked songs", "Report" and the queue header's "Save" chip (a `chipCloudChipRenderer`
    whose endpoint leads to a sign-in; `internals.musicSave()` counts the drops). Still asking to
    sign in, left alone: Subscribe on artist pages, "Save to library" in album/playlist menus.
  - The always-collected playlist summaries read only the playlist tables; the You tab's Liked count
    is its own flow, collected while the tab shows (a join on `videos` re-ran on every progress write).
  - Testing: each emulator its own `adb forward` port (a forward silently moves to the last device
    that asked).
  - **Older versions' playlists** (`data/LegacyPlaylistKinds.kt`): builds up to 51 stored kind MUSIC
    for a playlist made from a music video on regular YouTube (from `video.isMusic`), though no
    YouTube Music surface made playlists then. On the first start of a version with the pass
    (ViewModel start, IO, before `ensureBuiltInPlaylists`) every user playlist stored as MUSIC and
    made before that start becomes VIDEO through `LibraryRepository.makeMusicPlaylistsYouTubes`,
    each recorded for sync like a rename (no SPEC change). "Before that start" (26 Dec 2026): the
    pass runs asynchronously, and a YouTube Music playlist made before it read the table was turned
    into a YouTube one (a flaky `MusicPlaylistsVmTest` on a busy PC). The ViewModel takes
    `madeAt` (wall clock) synchronously when it is made and passes it as `madeBefore`; only
    `createdAt < madeBefore` changes, so every writer (sheets, the Music tab's "+", imports,
    restores, sync, which keeps a playlist's own `createdAt`) is covered and nothing waits for the
    pass. Each ViewModel notes its `madeAt` process-wide when made (`LegacyPlaylistKinds.noteStart`)
    and the first attempt's time is stored (`legacy_music_made_before`); the earliest of these and
    the caller's wins, so a retry after a failed pass, or a second ViewModel whose pass takes the
    lock first, keeps the playlists made since. A MUSIC playlist dated more than a day after the
    start (`CLOCK_FAULT_MS`: a wrong clock, not made since) is turned at once too; it would
    otherwise refuse YouTube videos for good. `LegacyPlaylistPassVmTest` holds the pass
    (`beforePassForTests`, reset by FreshAppSingletons) to test the wiring. Once only: flag
    `legacy_music_made_video` in SharedPreferences `playlist_kinds`, kept in Android's Auto Backup
    on purpose (it must travel with the database it describes). The
    app's backup files now carry `"playlistKindsBySurface": true`; a file without it restores its
    MUSIC user playlists as VIDEO. Known limit: two app devices updated at different times can turn a
    real music playlist made in between into a YouTube one (the extension never runs the pass).
- **Swipe down on the song screen** (26 Dec 2026, the owner's request; `browser/MusicSwipe.kt`,
  `browser/PullDownRule.kt`, `PlayerDragLayout` music mode, `shield.js` `musicSwipeStart` /
  `onMusicSwipeCandidate` / `quickMusicBack`, `MainActivity` `musicSlide` / `musicFade` /
  `musicSnapBack`). It does what YouTube Music's down arrow does (`BrowserController.minimizeMusic`,
  shared). The page approves each touch at `touchstart` (song screen `FULL_PLAYER_VIEW`, the visible
  progress bar present; not Up next / Lyrics pulled up, not the ⋮ menu, `#side-panel`, a vertical
  scroller, or sideways full screen) and the app takes the drag past the slop (waits up to 250 ms).
  `PullDownRule` is shared with the video pull-down: 140 dp, or >= 0.8 dp/ms after >= 48 dp. The
  release glides as a cubic Hermite from the finger's speed to rest over the rest of 410 ms (start
  slope at most 3, at least 100 ms), so the speed does not jump; a short drag springs back with
  `DecelerateEasing`. Only the page and the strip above the tabs move; the bottom bar stays
  (clipped), and tabs enter with `EnterTransition.None` (on a spring back they leave with
  `ExitTransition.None`). When the down arrow would go back to a YouTube Music page (search, album),
  the backdrop is black, chosen at drag start; the page then goes back by itself (`quickMusicBack`,
  `history.back()` with YouTube Music's 300 ms collapse animation cut to 1 ms) and fades in.
  Back is held while the screen moves (`musicBackHeld`), or both went back two pages. At the end
  `MusicSwipe.stillWanted` must hold (released, committed, song page still shown, same choice as
  at the start), else it lets go (`finishMusicSwipe`). Known: ~40 ms before the first frame and
  ~0.3 s of black when going back to a page. `PlayerDragLayout` reads density, slop and the seek
  strip live (a stale density shifted the thresholds). Measure with `screenrecord` started 2.5 s
  before the swipe and `dumpsys gfxinfo <pkg> framestats`. With Up next / Lyrics / Related pulled up
  (TABS_VIEW) Back first lets the panel down (`backOnMusicPage`, shield.js `closeMusicPanel`: the player
  page's own `polymerController.onTopPlayerBarClick()`, the tap on the bar above the panel), and the panel
  is let down when the page goes under the tabs or shows (`playerPageCovered`) and before `open` opens a
  song inside the loaded page (a link or the widget while the song screen shows), so a song the app opens
  or expands shows the player view (YouTube Music keeps TABS_VIEW across in-page opens). Nothing else
  asks (`MusicPanelTest`): a panel the user pulls up while the song screen shows stays up.

## Verifying changes

1. `./gradlew testDebugUnitTest` and the shield.js tests pass.
2. For page-script or WebView changes, check on a device:
   - a pre-roll ad does not appear and the video starts immediately; feed and Shorts ads are
     hidden;
   - the on-video play/pause, the mini-player and the lock-screen controls all pause and play;
   - with the screen off, the next video of a mix and the next song in the Music tab start on
     their own (seek near the end, lock the phone, wait);
   - fullscreen enters and exits; PiP enters on Home, the player is not cropped after expanding,
     and closing the PiP window pauses;
   - a video opens with the slide and placeholder, Back and pull-down minimize it;
   - pull-to-refresh on Home, a search page and the Music tab (a playing song resumes);
   - Subscribe on a video page and a channel page shows "Subscribed".
3. For download changes: download a song (audio only) and a 720p video, play both offline.
4. For sync changes: two emulators built with `-PwebviewDebug=true` and a post box (see Library
   sync above): start on one, join from the other with the logged code, then like, subscribe,
   add to a playlist, watch and clear history on each and see it arrive on the other.

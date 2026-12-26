# Development

Building, testing, releasing and signing FTATube. For how the app works, read
[ARCHITECTURE.md](../ARCHITECTURE.md); for conventions and known pitfalls, [AGENTS.md](../AGENTS.md).

## Requirements

- Android Studio, or the Android SDK with platform `android-36.1`, and JDK 17 or newer.
- The build uses AGP 9.1, Gradle 9.3.1 and Kotlin 2.2, with dependencies from Google Maven, Maven
  Central and JitPack (NewPipe Extractor).
- The `shield.js` tests need Node, the `playwright` npm package with its Chromium, and `ffmpeg`.

## Set up a checkout

```sh
git clone https://github.com/somak135/StreamShieldv2.git
cd StreamShieldv2
# Restore the shared signing key first if you have it (see "Signing" below), then:
tools/dev-setup.sh
```

The repository has `gradle/wrapper/gradle-wrapper.properties` but no `gradlew` script.
`tools/dev-setup.sh` generates `gradlew` (with `gradlew.bat` and the wrapper jar),
`local.properties` (from `ANDROID_HOME`, if it is set) and, if none exists, a new
`debug.keystore`. All of them are git-ignored. It needs `keytool` (from the JDK) on the `PATH`
when it creates a key, and Gradle 9.3.1 as `gradle` on the `PATH` for the wrapper.

On Windows, open the project once in Android Studio first: it writes `local.properties` and
downloads Gradle 9.3.1. Then, in Git Bash, put Android Studio's own JDK and that Gradle on the path
and run the script:

```sh
export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"
export PATH="$JAVA_HOME/bin:$(ls -d ~/.gradle/wrapper/dists/gradle-9.3.1-bin/*/gradle-9.3.1)/bin:$PATH"
tools/dev-setup.sh
```

(Do not let the script write `local.properties` from an `ANDROID_HOME` with backslashes: Java
reads them as escapes. Android Studio's own file is fine.) Then use `./gradlew` in Git Bash, or
`.\gradlew.bat` in PowerShell with `JAVA_HOME` set. Android Studio also builds without the script.

## Build and test

```sh
./gradlew assembleDebug            # APK in app/build/outputs/apk/debug/
./gradlew installDebug             # install on a connected device (not over a GitHub build, see below)
./gradlew assembleFast             # optimized APK for daily use, in app/build/outputs/apk/fast/
./gradlew testDebugUnitTest        # JVM/Robolectric unit tests
NODE_PATH=$(npm root -g) node tools/shield-js-test/shield.test.mjs   # shield.js in headless Chromium
```

**Build types.**

| Type | Used by | What it is |
|---|---|---|
| `debug` | AI Studio, unit tests (also in CI), development | debuggable, not optimized; WebView inspection on |
| `fast` | GitHub's APK (CI), the phone, daily use | debug's twin (same application id and debug key, so it and debug builds install over each other, keeping the data), but not debuggable and optimized by R8; WebView inspection only with `-PwebviewDebug=true` |
| `release` | nothing yet | signed with the upload key from the environment; R8 off |

The `fast` build makes the app's own screens faster (Compose is slow in debuggable builds): on the
emulator, cold start 0.73–1.0 s instead of 1.3–1.5 s, memory with a video playing 164 MB instead of
273 MB, APK 4.5 MB instead of 26 MB. Its R8 rules are in `app/proguard-rules.pro` (class names are
kept, so crash logs stay readable). After changing code that NewPipe, Room, WorkManager or Media3
reach by reflection, or a page → native bridge method, test the `fast` build, not only `debug`:
R8 removes what it thinks is unused. `chrome://inspect` works on it only when built with
`-PwebviewDebug=true` (measuring on the emulator); GitHub's APK is built without it, so the
phone's copy cannot be inspected. The manifest's `<profileable>` lets Perfetto and Android
Studio's profiler measure it.

A `fast` APK installed with adb or from a file runs with the JIT only (compiler filter `verify`)
until Android compiles it with its startup profile in the background (idle and charging); on the
emulator both measured about the same. To measure as a compiled app would run:
`adb shell cmd package compile -m speed-profile -f com.aistudio.streamshield.vytkzp`.

See [tools/shield-js-test/README.md](../tools/shield-js-test/README.md) for the page-script tests and
[LOCAL_TESTING.md](LOCAL_TESTING.md) for the on-device test plan.

### Docker dev environment

The `Dockerfile` provides JDK 17, Gradle, the Android SDK, an Android 15 emulator, Node,
Playwright and Claude Code. On Linux, `tools/docker-dev.sh` runs it with rootless Docker (no sudo,
nothing started at boot):

```sh
tools/docker-dev.sh build                # once
tools/docker-dev.sh shell                # stops the Docker daemon again when you exit
tools/docker-dev.sh run "cd /workspace && ./gradlew assembleDebug"   # one command
```

[LOCAL_TESTING.md](LOCAL_TESTING.md) covers the emulator, inspecting the YouTube page over CDP,
and what to test.

## Continuous integration and releases

`.github/workflows/build-apk.yml` runs on every push to `main` that changes the app, on pull
requests, on version tags and on demand (**Actions → Build APK → Run workflow**). It has three
jobs:

- **page-script-tests**: the `shield.js` tests (below), about 3 minutes with their set-up.
- **build**, at the same time: the optimized APK (the `fast` build type: R8, not debuggable,
  same signing key as debug builds; until 2026-12-21 it was the debug APK) with JDK 17 and Gradle
  9.3.1, the JVM unit tests (`testDebugUnitTest`), a check that the APK is signed with the
  shared key (**Check the signing key**, below), and the APK as the run's artifact
  **StreamShield-apk** (downloading artifacts needs a GitHub login). About 8 minutes (runs 42 to
  46 took 7.5 to 9 minutes in all).
- **publish**: only on `main` and version tags, and only when both other jobs passed; it puts
  the APK on the release page (below). It is the only job that may write to the repository: the
  other two run code fetched from npm and Maven, with a read-only token.

So nothing is published if the build or any test fails, and a failure in one of the first two
jobs does not hide the other's result.

The page-script tests are the same command as on a PC,
`NODE_PATH="$(npm root -g)" node tools/shield-js-test/shield.test.mjs`, with Node 24, the
`playwright` npm package (1.66.1, the version the extension's workflow uses; change both
together) and its Chromium installed with `--with-deps`, and `ffmpeg` for the test clip (since
December 2026; before, they ran only on developers' machines). When they fail, the run's log
lists each check with `ok` or `FAIL` and what the failing one saw; run the same command locally
to reproduce it. Some checks wait for timers and video events: if one fails once and passes on
the PC, **Re-run failed jobs** on the run's page runs only the failed tests again, without
building again, and publishes when they pass. A check that fails twice is a real failure.

Pushes that change only documentation (`*.md`, `docs/`), the browser extension, the post box,
their two workflows, the issue forms (`.github/ISSUE_TEMPLATE/`) or `notice.json` start no app
build (`paths-ignore`), so phones are not offered an "update" with the same app. Version tags
always build.

- **Push to `main`** (or **Run workflow** on `main`): replaces the pre-release **"FTATube
  (latest build)"** (tag `latest`) with the new `StreamShield.apk`. The README's download link,
  `https://github.com/somak135/StreamShieldv2/releases/download/latest/StreamShield.apk`,
  always serves it, and phones with Settings → About & updates → **Test builds** on update to it (its
  `version.json` address is the one every build before update channels reads: keep it). Its notes end with the signing certificate's SHA-256 for the README's
  "Verify your download". The build job reads it from the APK (`apksigner`) and compares it with
  `SIGNING_CERT_SHA256` in the workflow, which the README and docs/INSTALL.md repeat: change all three together. In
  this repository a different key stops the run (the `DEBUG_KEYSTORE_BASE64` secret is missing
  or wrong; see Signing) before anything is published; elsewhere (a fork that signs with its own
  key, pull requests) it is a warning, and the notes give the key the APK carries.
- **Pull requests:** build and test only. A pull request from another fork gets no repository
  secrets, so its APK is signed with a throwaway key and does not install over the app.
- **Version tag:** publishes a permanent release.

  ```sh
  git tag v1.1.0 && git push origin v1.1.0
  ```

  The release **FTATube v1.1.0** gets `StreamShield-v1.1.0.apk`, `StreamShield.apk` and
  `version.json`, and is marked as the repository's latest release, so
  `https://github.com/somak135/StreamShieldv2/releases/latest/download/StreamShield.apk` serves
  the newest version and phones with **Test builds** off are offered it (before this fork's
  first version tag that address answers 404 and those phones show "No release yet": GitHub's
  "latest release" skips pre-releases). Tag only the tip of `main` (the newest test build): the
  publish job refuses a tag whose commit does not hold the `latest` pre-release's commit, because
  its versionCode (the run number) would be higher than newer test builds' and phones would be
  offered older code. Push only the tag (`git tag v1.1.0 && git push origin v1.1.0`, or Android
  Studio's Git → New Tag, then Push with "Push tags" ticked); do not create the release on
  GitHub's page, or the workflow's `gh release create` fails. The release text is the signing certificate's line
  followed by GitHub's generated notes (merged pull requests and a comparison link), not the
  changelog: before tagging, move "Unreleased" in CHANGELOG.md under the new version, and
  afterwards paste its highlights into the release (**Edit release**).
- **Other tags** (such as `before-youtube-feel`, a restore point at `main` as it was on
  2026-12-20) start no build.

CI sets `versionCode` to the workflow run number, so every build installs over the previous one,
and `versionName` to the tag without its `v` (or `dev-<commit>` for other builds). Local builds use
`versionCode 1` and `versionName "1.0"`, so they do not install over a GitHub build (Android
refuses a lower `versionCode`, and uninstalling first erases the library): try them on the
emulator, or ship them through GitHub. To try a local build on a test device that has a GitHub
build, give it the installed build's number, read with
`adb shell dumpsys package com.aistudio.streamshield.vytkzp | grep versionCode`:
`./gradlew assembleFast -PversionCode=<n>`. Use that number, not a higher one, or the next GitHub
build will not install over it.

On a fork, GitHub keeps Actions off until you open the **Actions** tab and enable them.

### Library sync: the post box and the browser extension

Two more workflows run only when their part changes (the APK build skips `extension/**` and
`sync/server/**`, so they never offer phones a new build):

- `.github/workflows/sync-server.yml` (**Sync post box**): tests the post box (`sync/server`, a
  Cloudflare Worker with a D1 database) in the Workers runtime and builds its bundle without
  deploying. Deploying is done by hand from a PC: `sync/server/README.md`, "Put it on the
  internet".
- `.github/workflows/extension.yml` (**Browser extension**): builds and tests the extension
  (Playwright with Chromium, ffmpeg) and runs Mozilla's checks for Firefox. On `main` it replaces
  the pre-release **"FTATube Sync browser extension (latest build)"** (tag
  `extension-latest`) with the two zips, Chrome and Firefox.

**No post box is built in.** FTATube is used by more people than its owner, so the
published app and extension carry no post box address (the owner's choice, 2026-12-23): each
person enters the address of their own post box (or one someone they trust runs) on the first
device, the app under Settings → Sync → Post box, the extension on its Sync page. Devices that
join with a code take the address from the code. Neither workflow passes one, and none should:
`-PsyncUrl=…` (app) and `SYNC_URL=…` (extension build) are for one's own builds and tests
only. People get a post box from the app itself (Settings → Sync → This is my first device makes
one in their own Cloudflare account; user guide `docs/SYNC.md`); running one by hand:
`sync/server/README.md`. Unsigned extensions stay in Firefox only
until it closes; keeping it needs Mozilla's signature (an unlisted add-on on addons.mozilla.org,
free).

## Notices (`notice.json`)

When a change on YouTube's side breaks something (downloads, ad blocking, Subscribe buttons) and
the fix takes a while, the owner can tell everyone who uses the app or the extension, without a
build: `notice.json` at the top of the repository lists short notices, read from
`https://raw.githubusercontent.com/somak135/StreamShieldv2/main/notice.json` (no GitHub account
needed; it is in docs/PRIVACY.md). The app reads it together with its daily update
check, so only while **Check for updates** is on (Settings → About & updates; also on **Check now**), and
only in GitHub builds; the extension reads it at most once a day, without cookies. A notice
shows on the You tab and in Settings → About & updates, and at the top of the extension's library page,
until the person dismisses it, and stays dismissed (remembered by its `id`). Editing the file
starts no app build.

**To post a notice**, on GitHub in a browser:

1. Open the repository and click `notice.json` in the list of files.
2. Click the pencil (**Edit this file**).
3. Put the notice between the square brackets, as in the example below. Two notices are
   separated by a comma.
4. Click **Commit changes...**, keep **Commit directly to the `main` branch**, and click
   **Commit changes**.
5. Open the raw link above to see the new file (GitHub may show the old one for up to 5
   minutes). Phones and browsers pick it up at their next daily check.

```json
{"notices":[
  {"id":"2026-12-28-downloads","text":"Downloads stopped working after a change on YouTube's side. A fix is on its way: update the app when it offers it.","platform":"app","until":"2027-01-31"}
]}
```

| Field | | What it does |
|---|---|---|
| `id` | required | A name no notice has had before, such as the date and a word. Never reuse one: people who dismissed the old notice would not see the new one. To show an edited notice to everyone again, give it a new id. |
| `text` | required | Plain words, one or two sentences: what is broken and what to do. At most about 400 characters: longer text is cut. No double quotes (`"`) inside it: write `'` instead, or `\"`. |
| `platform` | optional | `"app"`, `"extension"` or `"all"`; left out, both show it. |
| `fixedIn` | optional, app only | A build number: only app builds older than it show the notice. Add it once the build with the fix is published, with that build's number (its run number under **Actions → Build APK**, or `versionCode` in the `latest` release's `version.json`): phones that have updated stop showing it, the others keep being told. The extension ignores it, so give such a notice `"platform":"app"`. |
| `until` | optional | A plain date, `YYYY-MM-DD` (such as `2027-01-31`): the last day the notice is shown. Anything else (a time, `2027-1-31`) makes the app ignore the whole notice. |

Other fields are ignored. **One notice shows at a time**: the first in the list that applies
(right platform, not past `until`, not fixed in that build, not dismissed); the next one
appears once that one is dismissed. Put the most important first. If the file is not valid JSON
(a missing comma, quote or bracket), the apps show no notice at all, so change only the text
between the quotes of the example and check the raw link afterwards.

**To remove a notice**, edit the file the same way and delete it (from its `{` to its `}`, and the
comma between it and another notice), leaving `{"notices":[]}` when none is left. People who
have not dismissed it stop seeing it at their next check. A notice with `until` or `fixedIn` also
retires itself.

## Signing

Android installs an update only if it is signed with the same key as the installed app. If the
key is lost, every user has to uninstall (losing their library unless they exported a backup)
and install again.

- Debug and `fast` builds, including the released APKs, are signed with `./debug.keystore`
  (git-ignored; alias `androiddebugkey`, store and key password `android`). The password protects
  nothing, so the file itself is the secret: anyone who has it can sign an APK that installs as an
  update of this app. Never commit it.
- CI takes the key from the repository secret `DEBUG_KEYSTORE_BASE64` (**Settings → Secrets and
  variables → Actions**). Without the secret, every CI build gets a new key and the workflow
  prints a warning; in this repository the build job's **Check the signing key** then stops the
  run, so no release is published with a key phones would refuse.
- GitHub never shows a secret's value again, so the secret is not a backup. Keep the key in a
  password manager (the base64 text as a secure note, or the file as an attachment), plus an
  offline copy.

To check a key or an APK against the shared key (the one GitHub's builds are signed with):

```sh
keytool -list -keystore debug.keystore -storepass android | grep SHA-256
apksigner verify --print-certs StreamShield.apk | grep SHA-256    # build-tools/<version>/apksigner
```

To restore the key on a new machine, before running `tools/dev-setup.sh`:

```sh
base64 -d > debug.keystore      # paste the base64 text, then Enter and Ctrl-D
```

On Windows, in PowerShell, from the base64 text saved as `DEBUG_KEYSTORE_BASE64.txt` in the
repository folder (git-ignored):

```powershell
[IO.File]::WriteAllBytes("$PWD\debug.keystore", [Convert]::FromBase64String((Get-Content DEBUG_KEYSTORE_BASE64.txt -Raw)))
```

To create a key for a new project (only once; it can never be changed for existing installs):

```sh
keytool -genkeypair -keystore debug.keystore -storepass android -keypass android \
  -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug"
base64 -w0 debug.keystore      # macOS: base64 -i debug.keystore; paste as DEBUG_KEYSTORE_BASE64
```

Release signing (`signingConfigs.release` in `app/build.gradle.kts`) reads `KEYSTORE_PATH`,
`STORE_PASSWORD` and `KEY_PASSWORD` from the environment; it is not used by CI.

## Google AI Studio

The app is also developed in a Google AI Studio project (see [AGENTS.md](../AGENTS.md#working-through-google-ai-studio)).
AI Studio signs its builds with its own key, which is not part of its zip export, so AI Studio
installs and GitHub builds do not install over each other. To switch a phone from one to the
other: export a backup in Settings, uninstall, install the other build and import the backup.
**Install** in AI Studio installs on a phone over USB (Chrome or Edge, USB debugging on);
**Export → Download as .zip** contains the source only.

## Application id

The application id is `com.aistudio.streamshield.vytkzp` (this fork's Google AI Studio project's),
so phones with the fork update in place; the Kotlin namespace is `com.example`. The original
StreamShield ([streamshield-app/StreamShield](https://github.com/streamshield-app/StreamShield))
uses `com.aistudio.streamshield.vqxkpl`, so the two install side by side, and a backup moves a
library from one to the other (docs/INSTALL.md, "Had StreamShield before?"). Keep the `applicationId` line
in `app/build.gradle.kts` when merging between the two repositories.

## The original StreamShield

This repository is a fork of
[streamshield-app/StreamShield](https://github.com/streamshield-app/StreamShield) (an earlier
address of that repository now redirects there), started from its commit `574d020` ("Stop PiP
stutter", 2026-10-24). The earlier merges are done: the original merged this fork twice (28 and
29 October 2026, up to `c6f91f2`, now the last shared commit) and has not changed since, and on
30 October this fork took in the original's final `main` by copying its files (`7867c9a`). That
is why GitHub still counts the original's 13 commits as "behind" although their content is here.
A pull request to the original would conflict wherever this fork later rewrote the same code;
this fork's side is the newer one. Keep this fork's application id (above) in any merge.

To clear the "behind" count, so that a later pull request to the original is a fast-forward
(optional; it changes no file):

```sh
git remote add upstream https://github.com/streamshield-app/StreamShield.git
git fetch upstream
git diff c6f91f2 upstream/main --stat     # what the original changed after the shared commit
git merge -s ours upstream/main           # records the original's history, keeps every file
```

A check on 2026-12-22 found everything the original changed after `c6f91f2` already in this fork,
except its application id and its own wording of the README, CHANGELOG, ARCHITECTURE and
DEVELOPMENT documents.

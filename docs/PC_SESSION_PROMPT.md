# Prompt for the PC session (Claude Code on Windows)

Paste the text below into Claude Code, started in the folder where the repository is (or should
be) cloned. It assumes Android Studio is installed. Details it refers to are in
[HANDOFF.md](HANDOFF.md) and [ROADMAP.md](ROADMAP.md).

```text
You're continuing work on my personal Android app, a fork of StreamShield: an ad-free, login-free
YouTube / YouTube Music client (Kotlin + Jetpack Compose; YouTube's mobile site in WebViews with
an injected script, app/src/main/assets/shield.js; NewPipe Extractor; Media3). Until now it was
developed in Google AI Studio, where nothing could actually play YouTube. On this Windows PC
("vengeance") we can build, test, and play videos on an emulator and on my phone.

Repository: https://github.com/somak135/StreamShieldv2 (branch main). Clone it here if it isn't
already. Before doing anything else, read AGENTS.md, ARCHITECTURE.md, docs/HANDOFF.md,
docs/ROADMAP.md, docs/DEVELOPMENT.md and docs/LOCAL_TESTING.md.

How I want to work:
- Make code changes yourself, narrate what you're doing and any errors, and ask me before
  important changes. Agree a plan with me before building anything large. Show me screenshots
  (adb exec-out screencap) and measured numbers regularly.
- Keep the application id com.aistudio.streamshield.vytkzp and the signingConfigs in
  app/build.gradle.kts unchanged.
- Never commit debug.keystore or any secret. Never type passwords or credentials anywhere.
- Never uninstall the app on my phone or delete data without my explicit OK; uninstalling erases
  my library unless I've exported a backup first.
- Work on a git branch and ask before any commit or push. I may push myself with GitHub Desktop.
- Be technically precise, and say explicitly when you're unsure or haven't verified something.

Step 1: environment (report what's missing; ask before installing anything big).
- Android Studio with SDK platform 36.1, build-tools, platform-tools (adb) and the emulator. JDK 17
  or newer (Android Studio's bundled one is fine).
- The repo has no gradlew script. Open the project in Android Studio (it syncs from
  gradle/wrapper/gradle-wrapper.properties), or generate the wrapper with tools/dev-setup.sh in
  Git Bash.
- Signing: I'll give you the shared key file debug.keystore (or DEBUG_KEYSTORE_BASE64.txt).
  Put it at the repo root (it's git-ignored). In PowerShell:
  [IO.File]::WriteAllBytes("$PWD\debug.keystore", [Convert]::FromBase64String((Get-Content DEBUG_KEYSTORE_BASE64.txt -Raw)))
  Then check that its SHA-256 is CA:5B:D1:DC:4C:F8:05:F1:1F:A4:C1:6A:E1:F9:8A:07:E8:4B:9C:EF:AE:B7:94:14:F1:4F:33:C6:83:B6:C0:86
  (keytool -list -v -keystore debug.keystore -storepass android).
- For the shield.js tests: Node.js, the playwright npm package with its Chromium, and ffmpeg.

Step 2: baseline.
- Build (assembleDebug).
- Run the unit tests (testDebugUnitTest, 83 tests; ShareLinkRuleTest has never run yet).
- Run the shield.js tests with NODE_PATH set to the output of `npm root -g` (PowerShell:
  $env:NODE_PATH = (npm root -g); node tools/shield-js-test/shield.test.mjs). Expect 202 to pass.
- Create an emulator with a Google Play system image and check whether YouTube actually plays in
  the app on this network. AI Studio's emulator always got "confirm you're not a bot".

Step 3: my phone.
- I'll connect it over USB with USB debugging on.
- Its current app was installed from AI Studio and is signed with AI Studio's key, which we don't
  have, so our builds won't install over it.
- Propose the options (side-by-side debug build with an applicationIdSuffix, or export backup →
  uninstall → install → import backup) and wait for my choice.

Step 4: the main open problem (docs/HANDOFF.md 4.1).
- Symptom: a video opened from the app's own lists, mostly right after starting the app, plays at
  the top with no controls and nothing below it for about 5 s, and tapping pauses it. Videos
  tapped inside the player page are fine.
- Reproduce it on the phone and the emulator.
- Read Settings → Diagnostics right after a slow start.
- Record the page load with desktop Chrome → chrome://inspect (debug builds enable WebView
  debugging).
- Tell me what's slow, with evidence, and propose a fix (ROADMAP tiers 1–2) before changing code.

Step 5: performance baseline and tier 1.
- Take the measurements in docs/ROADMAP.md ("How to measure") on my phone.
- Then propose the exact tier 1 changes for my approval. Don't start tiers 3–4 without asking.
```

# Install, update and move your data

This page covers putting FTATube on a phone, keeping it up to date, checking that a download
is genuine, and bringing your library from YouTube or from another copy of the app.

## Install

FTATube needs Android 7.0 or newer.

1. On your phone, tap
   [**Download StreamShield.apk**](https://github.com/somak135/StreamShieldv2/releases/download/latest/StreamShield.apk).
   The file keeps the app's old name.
2. Open the downloaded file (from the download notification, or Files → Downloads). If Android
   asks, allow your browser to install apps.
3. Google Play Protect may warn that it doesn't know the app, since it isn't from the Play
   Store. Choose to install anyway if you trust this project's page. To make sure the file is
   this project's, see [Verify your download](#verify-your-download).
4. Open FTATube. There is nothing to sign in to.

## Releases and test builds

The app updates to numbered releases (1.1.0, 1.2.0 and so on). None is out yet, so until the
first one, turn on **Settings** → **About & updates** → **Test builds** to get updates at all
(the download above is the newest test build); without it the app says "No release yet". Test
builds bring every change as soon as it is made, and may be less stable. Turning it off never installs an older version: the app keeps its build until a
newer release is out.

Every change to the app on `main` is built, tested (the unit tests and the page-script tests)
and published automatically as a
[test build](https://github.com/somak135/StreamShieldv2/releases/tag/latest). Nothing is
published when a test fails. Numbered
[releases](https://github.com/somak135/StreamShieldv2/releases) are made from it from time to
time, and the app updates to those unless Test builds is on.

## Updating

Once a day the app looks for a newer version, and the You tab then shows **Update available**.
Tap **Update**: it downloads the new version and installs it over the app you have, keeping
your library. The app closes for a moment while it updates.

The first time, Android asks you to allow FTATube to install apps (a switch in Android's
settings). After that, Android itself does not ask again. On Android 11 and older it asks you
to confirm each update.

Google Play Protect may still step in with **App scan recommended**, as it does for any app
that is not from the Play Store. Choose **Scan app**, then **Install** once it says the app
looks safe.

You can also update by hand: download the file from the link above again and open it. Versions
installed before in-app updates existed (December 2026) need that once.

The daily check can be turned off in **Settings** → **About & updates** → **Check for
updates**. **Check now** on the same page still works when it is off.

## Had StreamShield before?

FTATube was called StreamShield until December 2026. What to do depends on where your copy came
from.

If you installed it from this project's page, install the new file over it. Nothing is lost.

If you installed it some other way (through Google AI Studio, or someone else's build of this
project), Android refuses with "App not installed" or "conflicts with an existing package",
because that copy was signed with a different key. Move your library over like this:

1. In the old app: **Settings** (the gear on the You tab, called Library in older versions) →
   **Backup & restore** → **Export**. Save the file somewhere you can find it (Downloads,
   Google Drive).
2. Uninstall the old app (long-press its icon → App info → Uninstall). This erases its library,
   which is why the backup comes first.
3. Install this one as described under [Install](#install).
4. In the new app: **Settings** → **Backup & restore** → **Import** → pick the file →
   **Replace**.

The original StreamShield app
([streamshield-app/StreamShield](https://github.com/streamshield-app/StreamShield)) is a
separate app and installs next to this one. Export a backup there (step 1 above), import it
here (step 4), then uninstall the original if you like.

### What a backup holds

Backups hold your subscriptions, playlists, likes, history, searches and settings. Downloaded
videos and songs are not in them, and neither is your Gemini key (for Ask) or the sync secret.
Download those again and paste the key again.

## Verify your download

This check is optional. Every APK this project publishes is signed with the same key, and Android installs an
update over the app only when it is signed with that key too. So one check, before the first
install, is enough.

- Package name: `com.aistudio.streamshield.vytkzp`
- Signing certificate SHA-256 fingerprint:
  `CA:5B:D1:DC:4C:F8:05:F1:1F:A4:C1:6A:E1:F9:8A:07:E8:4B:9C:EF:AE:B7:94:14:F1:4F:33:C6:83:B6:C0:86`

### On the phone

[AppVerifier](https://github.com/soupslurpr/AppVerifier), a free and open-source app, checks an
installed app against these two values. Install FTATube, then copy the two lines below and
share or paste them into AppVerifier. It says whether FTATube matches.

```text
com.aistudio.streamshield.vytkzp
CA:5B:D1:DC:4C:F8:05:F1:1F:A4:C1:6A:E1:F9:8A:07:E8:4B:9C:EF:AE:B7:94:14:F1:4F:33:C6:83:B6:C0:86
```

### On a computer

Before installing, with `apksigner` from the Android SDK's build tools (the SDK's
`build-tools/<version>` folder; on Windows it is `apksigner.bat`):

```sh
apksigner verify --print-certs StreamShield.apk
```

`apksigner` needs Java: without it, it stops with "JAVA_HOME is not set". Android Studio's own
Java works: set `JAVA_HOME` to its `jbr` folder. Newer Java may print a few warnings first.
They do not matter.

The line `Signer #1 certificate SHA-256 digest` (newer versions of `apksigner` print it as
`V2 Signer: certificate SHA-256 digest`) must read
`ca5bd1dc4cf805f11fa4c16ae1f98a07e84b9cefaeb79414f14f33c683b6c086`, which is the same value
without the colons. The release notes on the download page give it too, read from that very
APK: the build publishes nothing signed with another key.

If it does not match, do not install the file. It was not built by this project. Copies built
elsewhere (Google AI Studio, someone else's build of this project) carry another key, which is
why they do not install over this one.

## Bring your YouTube subscriptions and history

Coming from the official YouTube or YouTube Music app? Google lets you download your data with
Google Takeout, and FTATube can read it as downloaded. The labels on Google's page may differ
slightly from the ones below.

1. In a browser, open [takeout.google.com](https://takeout.google.com) and sign in to your
   Google account.
2. Click **Deselect all**, then scroll down and tick **YouTube and YouTube Music**.
3. Under it, click **All YouTube data included**, keep only **history** and **subscriptions**,
   and click OK.
4. Click **Multiple formats** and set **history** to **JSON** (HTML also works). Click OK.
5. Click **Next step**, then **Create export**. Google emails you a download link when it is
   ready, usually within minutes, sometimes hours.
6. Download the `.zip` on your phone. You do not need to unzip it.
7. In FTATube: **Settings** (the gear at the top right of the You tab) → **Backup & restore**
   → **Import** → choose the zip. The Subscriptions tab's import button opens the same picker.

The app shows what it found before it changes anything. It only adds, and importing the same
file again changes nothing.

Your history then shapes "For you" on Home and Quick picks in the Music tab. Videos without a
viewing time go to the bottom of History. Imported history last watched more than 90 days
before the import stays on this phone, with sync on or off: it is in History, resume and "For
you", and your other synced devices get the last 90 days.

### From NewPipe, Tubular, PipePipe, LibreTube or FreeTube

Backups from these apps are read the same way: **Settings** → **Backup & restore** →
**Import**, then pick the file the other app exported. You can pick several files at once.

To go the other way, **Settings** → **Backup & restore** → **Export subscriptions for
NewPipe** writes a file that NewPipe, Tubular, PipePipe, LibreTube and FreeTube can import.

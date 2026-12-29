# Install and update

This page covers putting FTATube on a phone, keeping it up to date and checking that a download
is genuine. Backups, moving to a new phone and bringing your library from YouTube or other apps
are in [BACKUP.md](BACKUP.md).

## Install

FTATube needs Android 7.0 or newer. It is tested on Android 13 and 17; older versions should
work but are not tested.

1. On your phone, tap
   [**Download StreamShield.apk**](https://github.com/somak135/StreamShieldv2/releases/latest/download/StreamShield.apk).
   The file keeps the app's old name.
2. Open the downloaded file (from the download notification, or Files → Downloads). If Android
   asks, allow your browser to install apps.
3. Google Play Protect may warn that it doesn't know the app, since it isn't from the Play
   Store. Choose to install anyway if you trust this project's page. To make sure the file is
   this project's, see [Verify your download](#verify-your-download).
4. Open FTATube. There is nothing to sign in to.

## Releases and test builds

The app updates to numbered releases (1.1.0 was the first, then 1.2.0 and so on), and the
download above is the newest release. With **Settings** → **About & updates** → **Test builds**
on, it gets every change as soon as it is made instead; test builds may be less stable. Turning it off never installs an older version: the app keeps its build until a
newer release is out.

Every change to the app on `main` is built, tested (the unit tests and the page-script tests)
and published automatically as a
[test build](https://github.com/somak135/StreamShieldv2/releases/tag/latest). Nothing is
published when a test fails. Numbered
[releases](https://github.com/somak135/StreamShieldv2/releases) are made from it from time to
time, and the app updates to those unless Test builds is on.

## Updating

Once a day the app looks for a newer version, and the You tab then shows **Update available**.
Tap **Update**: Android's download manager downloads the new version (the card and Android's
notification show how far it got), and the app checks it. Then the card says what to tap:

- **Android 8 and newer:** tap **Open Files**. The Files app opens at the **Download** folder
  (on Android 8 and 9, FTATube's own download folder); tap the file (for example
  **FTATube-60.apk**), then **Continue** if Android warns about unknown apps, then **Update**. If
  Files opens somewhere else, go to **Download** first.
- **Android 7:** tap **Install**, then **Install** in Android's screen.

These steps were checked on Android 13 and 17; on Android 7 to 10 they are not tested.

Android installs it over the app you have, and your library stays. The first time, Android
asks you to allow **Files** (on Android 7, unknown sources) to install apps: turn on **Allow
from this source**, go back, and tap the file again. No browser is needed. Opening the file
from Android's **Downloads** list or its **Download complete** notification does not work:
Android refuses it there without a word, because FTATube made the download. Android should ask
to **update** this app; if it asks to install a new app instead, tap **Cancel** (the file is not
FTATube's).

FTATube itself has no permission to install apps, and never installs an update by itself. Until
December 2026 it had one, and Google Play Protect then started to block new versions as a
"harmful app", a false alarm it raises for apps that may install apps. Without the permission
the warning does not come.

Google Play Protect may still step in with **App scan recommended**, as it does for any app
that is not from the Play Store. Choose **Scan app**, then **Install** once it says the app
looks safe.

If the update cannot finish in the app (the download failed or was cancelled, the file did not
match the published update, or Files did not open), the card says why and offers
**Try again** and **Download in browser instead**; the browser link also stays beside a finished
download, if you prefer it. The browser downloads the same file: open the download (from the
browser's message or its downloads) and tap **Install**. If Android asks, allow your browser to
install apps, as for the first install.

The downloaded file is removed after the update. If you delete it before installing, tap
**Update** again.

You can also update by hand: download the file from the link above again and open it.

The daily check can be turned off in **Settings** → **About & updates** → **Check for
updates**. **Check now** on the same page still works when it is off.

## Had StreamShield before?

FTATube was called StreamShield until December 2026. What to do depends on where your copy came
from.

If you installed it from this project's page, install the new file over it. Nothing is lost.

If you installed it some other way (through Google AI Studio, or someone else's build of this
project), Android refuses with "App not installed" or "conflicts with an existing package",
because that copy was signed with a different key. Back up in the old app, uninstall it, install
this one and restore the backup: the steps are in
[BACKUP.md](BACKUP.md#move-to-a-new-phone-or-another-copy).

The original StreamShield app
([streamshield-app/StreamShield](https://github.com/streamshield-app/StreamShield)) is a
separate app and installs next to this one. Export a backup there and
[restore it here](BACKUP.md#restore-a-backup), then uninstall the original if you like.

### What a backup holds

Your library, history and settings, but not downloads, your Gemini key or the sync secret. The
full list is in [BACKUP.md](BACKUP.md#what-a-backup-holds).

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

Coming from the YouTube or YouTube Music app? Download your data with Google Takeout and import
the zip in **Settings** → **Backup & restore** → **Import**. The step-by-step guide is in
[BACKUP.md](BACKUP.md#bring-your-youtube-subscriptions-and-history).

### From NewPipe, Tubular, PipePipe, LibreTube or FreeTube

Export from the other app, then pick the file in **Settings** → **Backup & restore** →
**Import**. Where each app keeps its export, and how to send your subscriptions back the other
way, is in [BACKUP.md](BACKUP.md#from-newpipe-tubular-pipepipe-libretube-or-freetube).

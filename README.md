<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png" width="96" alt="FTATube icon">
</p>

<h1 align="center">FTATube</h1>

<p align="center">
  YouTube and YouTube Music on Android, without ads and without a Google account.
</p>

<p align="center">
  <a href="https://github.com/somak135/StreamShieldv2/releases/latest/download/StreamShield.apk"><b>Download for Android (APK, about 5 MB)</b></a>
  <br>
  <a href="#install">How to install</a>
  · <a href="docs/FEATURES.md">All features</a>
  · <a href="docs/BACKUP.md#bring-your-youtube-subscriptions-and-history">Bring your YouTube data</a>
  · <a href="#had-streamshield-before">Had StreamShield before?</a>
</p>

<p align="center">
  <img src="docs/screenshots/home.jpg" width="190" alt="Home in the dark theme: the FTATube top bar, topic chips and For you, with a video playing in the floating mini-player">
  <img src="docs/screenshots/player.jpg" width="190" alt="A Blender Studio film playing in the dark theme, its description open, with the app's bar below">
  <img src="docs/screenshots/music.jpg" width="190" alt="The Music tab in the dark theme: mood chips, Speed dial and Quick picks">
  <img src="docs/screenshots/settings.jpg" width="190" alt="Settings in the light theme: a list of pages from Ad shield to Diagnostics">
</p>

FTATube plays YouTube and YouTube Music without the ads. Videos carry on with the screen off or
in a small window over other apps, and a download plays when there is no signal at all. You never
sign in: subscriptions, history and playlists are kept on the phone, and you can take them
with you as one file.

The app shows YouTube's own mobile pages and builds its screens around them (Home, Music,
Subscriptions, You), laid out like the YouTube and YouTube Music apps, so there is little to
learn. It costs nothing and is not on the Play Store. It was called StreamShield until December
2026 and is a fork of the
[original StreamShield](https://github.com/streamshield-app/StreamShield).

## What it does

This is the short list. [docs/FEATURES.md](docs/FEATURES.md) has everything, with where each
setting is.

### Watching

- Video ads are taken out before YouTube's player sees them, so there is nothing to skip. Ad
  slots in feeds are hidden as well.
- [SponsorBlock](https://sponsor.ajay.app) skips sponsor reads, self-promotion and subscribe
  reminders, with an Undo for the times it is wrong.
- Background play with lock-screen controls, picture-in-picture, and a floating mini-player:
  pull a video down and it keeps playing in a corner while you browse.
- Download any video in the quality you pick, or only its sound.
- An experimental setting, off by default, plays ordinary videos in the app's own player to use
  less power. Videos played that way are not counted as YouTube views.
- A play queue, speeds of 0.25× to 3×, a sleep timer, and one video quality for Wi-Fi and
  another for mobile data.
- Shorts are hidden unless you want them, in which case they get a tab of their own. You can
  block channels and filter out titles by word.
- Paste a YouTube or YouTube Music link into either search bar and it opens straight away, at
  the time the link names. It works even when the link is inside a longer message.
- Dislike counts from [Return YouTube Dislike](https://returnyoutubedislike.com), if you turn
  them on.

### Ask about a video

Ask is like the Ask button in the YouTube app. It summarizes the video you are watching, quizzes
you on it, makes flashcards or answers your own questions, and the times in its answers are
links that jump the video there. It runs on Google's Gemini with a free key of your own from
Google AI Studio. You won't pay anything: the app never asks for a card. Google decides how much
you can ask for free and changes that from time to time, so at busy moments an answer can be
refused, and the app tries another free model first. Ask is off until you add a key.
[The Ask guide](docs/ASK.md) walks you through it in about two minutes.

### Music

- A Music tab laid out like YouTube Music: quick picks, mixes, radios, and Explore with charts
  and new releases.
- Synced lyrics: the line being sung lights up, and tapping a line plays from there.
- Liked songs and your own music playlists, played in YouTube Music's queue.
- Smart downloads keep about 1 GB of your music on the phone and refresh it daily on Wi-Fi while charging.
  When the connection drops mid-song, downloaded songs take over.
- Saved songs and music downloads use Opus, the best sound YouTube gives for free (about 130 to
  160 kbps). The next songs are saved as you listen, and an optional setting plays them with the
  screen off, which uses less battery and data.
- Songs show their cover on the lock screen player and in the notification.
- A home-screen widget with the cover and previous, play and next.
- Music Recap: your month or year in minutes, top songs and top artists, counted on the phone.

### Your library

- Subscriptions, history that resumes where you stopped, Watch later, likes and playlists, all
  without an account. YouTube's own Subscribe and Like buttons work.
- "For you" on Home and Quick picks in Music are worked out on the phone from what you watch
  and play there, building on YouTube's own related videos. See
  [how recommendations work](docs/RECOMMENDATIONS.md).
- Imports history, subscriptions and playlists from Google Takeout, NewPipe, Tubular, PipePipe,
  LibreTube and FreeTube.
- Backs up to a file whenever you ask, or to a folder every day. See
  [docs/BACKUP.md](docs/BACKUP.md).
- Optional sync between your phones and a computer (through a
  [browser extension](extension/README.md)). It is encrypted on your devices and goes through a
  small post box in your own Cloudflare account, which the app sets up in about five minutes.
  See [docs/SYNC.md](docs/SYNC.md).

### Privacy

There is no account, and the app has no analytics and sends no crash reports. It talks to
YouTube as a signed-out browser would, and to a few other services only for the features that
need them: SponsorBlock gets a short hash that many videos share, the lyrics service gets a
song's title and artist, and Gemini, Return YouTube Dislike and sync are contacted only if you
turn them on. [docs/PRIVACY.md](docs/PRIVACY.md) lists every server and what it receives.

## Install

FTATube needs Android 7.0 or newer. It is tested on Android 13 and 17; older versions should
work but are not tested.

1. On your phone, tap
   [**Download StreamShield.apk**](https://github.com/somak135/StreamShieldv2/releases/latest/download/StreamShield.apk)
   (the file keeps the app's old name).
2. Open the downloaded file. If Android asks, allow your browser to install apps.
3. Google Play Protect may warn that it doesn't know the app, since it isn't from the Play
   Store. Choose to install anyway if you trust this page, or
   [check the file first](#verify-your-download).
4. Open FTATube. There is nothing to sign in to.

After that the app can update itself: once a day it looks for a newer version, and the You tab
shows **Update available** when there is one. **Update** downloads it; then you install it from
the Files app (**Open Files**), and Android asks you to confirm.
Your library stays. It follows numbered releases, starting with
1.1.0. To get every change as soon as it is made instead, turn on **Settings** → **About &
updates** → **Test builds**. [docs/INSTALL.md](docs/INSTALL.md) has the details.

### Had StreamShield before?

- If you installed it from this page, install the new file over it. Nothing is lost.
- If you installed it some other way (Google AI Studio, or someone else's build), Android
  refuses the file because that copy was signed with a different key. Export a backup in the old
  app, uninstall it, install this one and import the backup.
- The [original StreamShield](https://github.com/streamshield-app/StreamShield) is a separate
  app and installs next to this one. A backup moves your library across.

The steps are in
[docs/INSTALL.md](docs/INSTALL.md#had-streamshield-before).

### Verify your download

This step is optional. Every APK this project publishes is signed with the same key:

- Package name: `com.aistudio.streamshield.vytkzp`
- Signing certificate SHA-256 fingerprint:
  `CA:5B:D1:DC:4C:F8:05:F1:1F:A4:C1:6A:E1:F9:8A:07:E8:4B:9C:EF:AE:B7:94:14:F1:4F:33:C6:83:B6:C0:86`

[docs/INSTALL.md](docs/INSTALL.md#verify-your-download) shows how to check a file against
these on the phone or on a computer.

## Questions people ask

**Is it on the Play Store or F-Droid?** No. The APK on this page is the only place to get it,
and the app updates itself from here (it downloads the update; you install it from the
Files app, and Android asks you to confirm).

**Do I need a Google account?** No. The one exception is Ask: its Gemini key comes from Google
AI Studio, which needs an account. The app itself still has no sign-in.

**Can I see my YouTube account's subscriptions and history?** Not by signing in. You can bring
them over once with
[Google Takeout](docs/BACKUP.md#bring-your-youtube-subscriptions-and-history). After that,
what you like and subscribe to in FTATube stays in FTATube. Your YouTube account does not see
it.

**Why do some videos take about five seconds to start?** When YouTube had scheduled an ad
before a video, its servers hold back the first video data for about four seconds even though
the ad is gone. Other videos start in about a second.

**YouTube says "Confirm you're not a bot".** YouTube does this on some networks, often VPNs.
Playback and downloads don't work while it does, and the app can't get around it.

**Something stopped working.** The app depends on YouTube's website. When YouTube changes its
pages, ad blocking, Subscribe buttons or downloads can break until the app is updated. Check
for an update, then [open an issue](https://github.com/somak135/StreamShieldv2/issues/new/choose).

The full list of limits is in [docs/FEATURES.md](docs/FEATURES.md#limitations).

## How it works

The YouTube pages run in Android WebViews. A script that loads before YouTube's own code
removes ads from the page's data, keeps playback going in the background, and reports what is
playing to the app, which drives the notification, the mini-player and the library. Downloads
use [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor), and offline playback
uses Media3 ExoPlayer. There is more in
[docs/FEATURES.md](docs/FEATURES.md#how-it-works), and the full design is in
[ARCHITECTURE.md](ARCHITECTURE.md).

## Contributing and documentation

Found a problem? [Open an issue](https://github.com/somak135/StreamShieldv2/issues/new/choose)
and pick **Something is not working**. It asks what you did and what happened, and for the top
lines of **Settings** → **Diagnostics** → **Copy diagnostics**, which name your version, phone,
Android and WebView. The whole copy gives the numbers that help find out why (it includes the
title of the last video you played; remove it if you like). Ideas go under **Idea or request**.
Pull requests are welcome too. GitHub Actions builds every pull request and runs the app's unit
and page-script tests, and the extension's or post box's own tests when those change.

For people who use the app:

- [docs/FEATURES.md](docs/FEATURES.md): every feature, its settings and its limits.
- [docs/INSTALL.md](docs/INSTALL.md): installing, updating and checking a download.
- [docs/BACKUP.md](docs/BACKUP.md): backing up, restoring, moving to a new phone, importing your
  YouTube data and other apps' exports.
- [docs/SYNC.md](docs/SYNC.md): setting up sync on your phones and computers.
- [docs/ASK.md](docs/ASK.md): getting a free Gemini key and using Ask.
- [docs/RECOMMENDATIONS.md](docs/RECOMMENDATIONS.md): how "For you" and Quick picks choose and
  learn.
- [docs/PRIVACY.md](docs/PRIVACY.md): what is sent where.
- [CHANGELOG.md](CHANGELOG.md): what changed.

For people who work on it:

- [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md): building, testing, releases and signing.
- [ARCHITECTURE.md](ARCHITECTURE.md): how the app is put together and why.
- [AGENTS.md](AGENTS.md): conventions and pitfalls, for contributors and AI coding agents.
- [docs/LOCAL_TESTING.md](docs/LOCAL_TESTING.md): the Docker dev environment and the on-device
  test plan.
- [docs/HANDOFF.md](docs/HANDOFF.md) (state, keys, open problems) and
  [docs/ROADMAP.md](docs/ROADMAP.md) (what is done and what may come) describe where this fork
  stands.

## Credits

- [StreamShield](https://github.com/streamshield-app/StreamShield), the original app this one
  builds on.
- [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor) for stream extraction.
- [SponsorBlock](https://sponsor.ajay.app) for crowd-sourced skip segments.
- [LRCLIB](https://lrclib.net) for synced lyrics.
- [Return YouTube Dislike](https://returnyoutubedislike.com) for estimated dislike counts.
- [ZXing](https://github.com/zxing/zxing) and
  [ZXing Android Embedded](https://github.com/journeyapps/zxing-android-embedded) for drawing
  and scanning sync codes.
- The Home and video screenshots show Blender Studio's open movies *Spring* and *Sprite Fright*,
  © Blender Foundation, released under
  [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/), and its *Project Gold* production
  logs. The Music screenshot shows YouTube Music's own suggestions, whose pictures belong to
  their artists and labels.

FTATube is an independent personal project. It is not made by, affiliated with or endorsed by
YouTube or Google. YouTube and YouTube Music are trademarks of Google LLC.

## Licence

FTATube is free software under the [GNU General Public License v3.0](LICENSE), like the
[original StreamShield](https://github.com/streamshield-app/StreamShield) it is forked from and
[NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor), which it uses.

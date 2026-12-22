<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png" width="96" alt="StreamShield icon">
</p>

<h1 align="center">StreamShield</h1>

<p align="center">
  YouTube and YouTube Music on Android without ads and without a Google account: background
  play, picture-in-picture, downloads, and a library that stays on your phone.
</p>

<p align="center">
  <a href="https://github.com/somak135/StreamShieldv2/releases/download/latest/StreamShield.apk"><b>⬇ Download for Android (APK, about 4 MB)</b></a>
  <br>
  <a href="#install">How to install</a>
  · <a href="#bring-your-youtube-subscriptions-and-history">Bring your YouTube data</a>
  · <a href="#had-streamshield-before">Had StreamShield before?</a>
</p>

<p align="center">
  <img src="docs/screenshots/player.jpg" width="200" alt="A video playing, its description open, with the app's bar below">
  <img src="docs/screenshots/download.jpg" width="200" alt="Choosing a download quality, in the dark theme">
  <img src="docs/screenshots/floating.jpg" width="200" alt="A video playing in the floating mini-player over search results">
  <img src="docs/screenshots/settings.jpg" width="200" alt="Playback and theme settings, in the light theme">
</p>

StreamShield shows YouTube's mobile website and YouTube Music inside the app and builds native
screens around them, laid out like the YouTube and YouTube Music apps: Home, Music,
Subscriptions and You. There is no sign-in; your subscriptions, history and playlists are
kept on the phone. It is a small personal project, not a Google product, and not on the Play
Store.

## Install

Needs Android 7.0 or newer.

1. On your phone, tap
   [**Download StreamShield.apk**](https://github.com/somak135/StreamShieldv2/releases/download/latest/StreamShield.apk).
2. Open the downloaded file (from the download notification, or Files → Downloads). If Android
   asks, allow your browser to install apps.
3. Google Play Protect may warn that it doesn't know the app, since it isn't from the Play
   Store. Choose to install anyway if you trust this page.
4. Open StreamShield. There is nothing to sign in to.

**Updating:** download the same link again and install it over the app you have; your library
stays. The app doesn't check for updates itself. The
[latest build](https://github.com/somak135/StreamShieldv2/releases/tag/latest) page shows when the
current file was made.

### Had StreamShield before?

- **Installed from this page:** just install the new file over it. Nothing is lost.
- **Installed some other way** (through Google AI Studio, or someone else's build of this
  project): Android refuses with "App not installed" or "conflicts with an existing package",
  because that copy was signed with a different key. Move your library over like this:
  1. In the old app: **Settings** (the gear on the You tab, called Library in older versions) →
     **Backup & restore** → **Export**. Save the file somewhere you can find it (Downloads,
     Google Drive).
  2. Uninstall the old app (long-press its icon → App info → Uninstall). This erases its library,
     which is why the backup comes first.
  3. Install this one as above.
  4. In the new app: **Settings** → **Backup & restore** → **Import** → pick the file →
     **Replace**.
- **The original StreamShield app**
  ([streamshield-app/StreamShield](https://github.com/streamshield-app/StreamShield)) is a
  separate app and installs next to this one. Export a backup there (step 1 above), import it
  here (step 4), then uninstall the original if you like.

Backups hold your subscriptions, playlists, likes, history, searches and settings. Downloaded
videos and songs are not in them; download those again.

## Bring your YouTube subscriptions and history

Coming from the official YouTube or YouTube Music app? Google lets you download your data with
Google Takeout, and StreamShield can read two files from it. The labels on Google's page may
differ slightly.

1. In a browser, open [takeout.google.com](https://takeout.google.com) and sign in to your
   Google account.
2. Click **Deselect all**, then scroll down and tick **YouTube and YouTube Music**.
3. Under it, click **All YouTube data included**, keep only **history** and **subscriptions**,
   and click OK.
4. Click **Multiple formats** and set **history** to **JSON** (not HTML). Click OK.
5. Click **Next step**, then **Create export**. Google emails you a download link when it is
   ready, usually within minutes, sometimes hours.
6. Download the `.zip` on your phone and open it in the Files app (Extract). Inside
   `Takeout/YouTube and YouTube Music/` are the two files you need:
   `subscriptions/subscriptions.csv` and `history/watch-history.json`.
7. In StreamShield:
   - **Subscriptions** tab → the upload icon at the top right → choose `subscriptions.csv`.
   - **Settings** (the gear on the You tab) → **Import YouTube history** → choose
     `watch-history.json`.

Your history then shapes "For you" on Home and Quick picks in the Music tab. Your YouTube
playlists, liked videos and Watch later are not imported; the app keeps its own.

## What you get

- **No ads.** Video ads are removed before YouTube's player sees them; ad slots in feeds and
  promotions are hidden, and requests to ad and tracking servers are refused.
  [SponsorBlock](https://sponsor.ajay.app) skips sponsor segments (can be turned off).
- **Feels like the YouTube app:** Home with topic chips and channel pictures, a top bar that
  slides away as you scroll, pull a video down to shrink it into a floating mini-player, menus
  with Watch later, playlists, download and share, and the YouTube app's timings and colours.
- **A Music tab like YouTube Music:** speed dial, quick picks, mixes, radios and YouTube Music's
  own home shelves. Songs play in YouTube Music, whose radio carries on after them.
- **Background play** with notification and lock-screen controls, **picture-in-picture**,
  fullscreen, playback speed from 0.25× to 3×, a **sleep timer**, and autoplay that keeps going
  with the screen off.
- **A library without an account:** subscriptions (YouTube's Subscribe buttons work), history
  with resume, Watch later, liked videos and your own playlists, plus backups to a file or a
  daily backup to a folder of your choice.
- **Downloads:** any video in the quality you pick, or audio only, to play offline. **Smart
  downloads** keep songs you like ready offline (1 GB by default), and when the connection drops
  in the Music tab, downloaded songs take over.
- **Light, dark or match the phone:** a soft cream light theme and a pure-black dark theme,
  applied to YouTube's pages too.

## Privacy

- No account and no sign-in. History, subscriptions, playlists, likes and settings are stored
  only on the phone, and leave it only in backups you make.
- No analytics or crash reporting. The app connects to:
  - YouTube and Google's video servers, as any browser showing YouTube does (YouTube sees your IP
    address and the videos you watch, but no account);
  - each subscribed channel's RSS feed on `youtube.com`, to list new uploads;
  - YouTube, through NewPipe Extractor, for downloads, smart downloads and "For you";
  - the SponsorBlock API (`sponsor.ajay.app`), which receives the ID of each video you open, while
    SponsorBlock is on.

## Limitations

- **It depends on YouTube's website.** When YouTube changes its pages or data, ad blocking,
  Subscribe buttons or downloads can stop working until the app is updated.
- **"Confirm you're not a bot."** On some networks (often VPNs and cloud servers) YouTube asks
  for this check; playback and downloads don't work while it does.
- **Nothing is synced to YouTube.** Likes, subscriptions and history stay in the app; your
  YouTube account and its recommendations don't see them.
- **Recommendations are simple.** "For you" and smart downloads only know what you did in the app
  and any history you imported.
- **Videos with a pre-roll ad start a few seconds later.** When YouTube had scheduled an ad, its
  servers hold back the first video data for about 4 s even though the ad is removed; other videos
  start in about a second ([measurements](docs/test-reports/2026-10-24.md)).
- **Terms of service.** Blocking ads and downloading videos may be against YouTube's Terms of
  Service. Download only what you have the right to keep.

## How it works

The YouTube pages run in Android WebViews. A script injected before YouTube's own code
(`app/src/main/assets/shield.js`) removes ads from the data, hides ad slots, keeps playback going
in the background and in picture-in-picture, and reports playback state to the app, which drives
the notification, the mini-player and the library. Requests to ad and tracking hosts are refused
by the app before they leave the phone. Downloads, smart downloads and "For you" use
[NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor); offline playback uses
Media3 ExoPlayer. The full design is in [ARCHITECTURE.md](ARCHITECTURE.md).

Every change to `main` is built, tested and published automatically as the
[latest build](https://github.com/somak135/StreamShieldv2/releases/tag/latest), the file the
download link above points to.

## Contributing and documentation

Issues and pull requests are welcome. Every pull request is built and unit-tested by GitHub
Actions.

- [CHANGELOG.md](CHANGELOG.md): what changed.
- [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md): building, testing, releases and signing.
- [ARCHITECTURE.md](ARCHITECTURE.md): how the app is put together and why.
- [AGENTS.md](AGENTS.md): conventions and pitfalls, for contributors and AI coding agents.
- [docs/LOCAL_TESTING.md](docs/LOCAL_TESTING.md): the Docker dev environment and the on-device
  test plan.
- Fork status: [docs/HANDOFF.md](docs/HANDOFF.md) (state, keys, open problems) and
  [docs/ROADMAP.md](docs/ROADMAP.md) (towards the YouTube app's feel). This is a fork of
  [streamshield-app/StreamShield](https://github.com/streamshield-app/StreamShield).

## Credits

- [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor) for stream extraction.
- [SponsorBlock](https://sponsor.ajay.app) for crowd-sourced skip segments.
- The screenshots show the Blender Foundation's open movies (*Big Buck Bunny*, *Spring* and
  others), released under Creative Commons licences; *Big Buck Bunny* is © Blender Foundation,
  [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/).

YouTube and YouTube Music are trademarks of Google LLC. StreamShield is not affiliated with or
endorsed by Google.

<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png" width="96" alt="StreamShield icon">
</p>

<h1 align="center">StreamShield</h1>

<p align="center">
  YouTube and YouTube Music on Android without ads and without a Google account: background
  play, picture-in-picture, downloads, and a library that stays on your phone.
</p>

<p align="center">
  <a href="https://github.com/somak135/StreamShieldv2/releases/download/latest/StreamShield.apk"><b>⬇ Download for Android (APK, about 5 MB)</b></a>
  <br>
  <a href="#install">How to install</a>
  · <a href="#bring-your-youtube-subscriptions-and-history">Bring your YouTube data</a>
  · <a href="#had-streamshield-before">Had StreamShield before?</a>
</p>

<p align="center">
  <img src="docs/screenshots/player.jpg" width="160" alt="A video playing, its description open, with the app's bar below">
  <img src="docs/screenshots/ask.jpg" width="160" alt="Ask about this video: a summary of the film with times to tap">
  <img src="docs/screenshots/floating.jpg" width="160" alt="A video playing in the floating mini-player over search results, in the dark theme">
  <img src="docs/screenshots/download.jpg" width="160" alt="Choosing a download quality, in the dark theme">
  <img src="docs/screenshots/settings.jpg" width="160" alt="Ad shield and playback settings, in the light theme">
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
   Store. Choose to install anyway if you trust this page. To make sure the file is this
   project's, see [Verify your download](#verify-your-download).
4. Open StreamShield. There is nothing to sign in to.

**Releases or test builds:** the app updates to numbered releases (1.1.0, 1.2.0 …). To get every
change as soon as it is made, turn on **Settings** → **App** → **Test builds**; those builds may
be less stable. Turning it off never installs an older version: the app keeps its build until a
newer release is out.

**Updating:** once a day the app looks for a newer version, and the You tab then shows
**Update available**. Tap **Update**: it downloads the new version and installs it over the app
you have, keeping your library. The first time, Android asks you to allow StreamShield to
install apps (a switch in Android's settings); after that, Android itself does not ask again
(on Android 11 and older it asks you to confirm each update). Google Play Protect may still
step in with **App scan recommended**, as for any app that is not from the Play Store: choose
**Scan app**, then **Install** once it says the app looks safe. The app closes for a moment
while it updates. You can also install by hand: download the
link above again and open it. Versions installed before this feature (December 2026) need that
once.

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
videos and songs are not in them, and neither is your Gemini key (for Ask): download those
again and paste the key again.

### Verify your download

Optional. Every APK this project publishes is signed with the same key, and Android installs an
update over the app only when it is signed with that key too, so one check, before the first
install, is enough.

- Package name: `com.aistudio.streamshield.vytkzp`
- Signing certificate SHA-256 fingerprint:
  `CA:5B:D1:DC:4C:F8:05:F1:1F:A4:C1:6A:E1:F9:8A:07:E8:4B:9C:EF:AE:B7:94:14:F1:4F:33:C6:83:B6:C0:86`

**On the phone:** [AppVerifier](https://github.com/soupslurpr/AppVerifier), a free and open-source
app, checks an installed app against these two values. Install StreamShield, then copy the two
lines below and share or paste them into AppVerifier; it says whether StreamShield matches.

```text
com.aistudio.streamshield.vytkzp
CA:5B:D1:DC:4C:F8:05:F1:1F:A4:C1:6A:E1:F9:8A:07:E8:4B:9C:EF:AE:B7:94:14:F1:4F:33:C6:83:B6:C0:86
```

**On a computer**, before installing, with `apksigner` from the Android SDK's build tools
(the SDK's `build-tools/<version>` folder; on Windows it is `apksigner.bat`):

```sh
apksigner verify --print-certs StreamShield.apk
```

`apksigner` needs Java: without it, it stops with "JAVA_HOME is not set". Android Studio's own
Java works: set `JAVA_HOME` to its `jbr` folder. Newer Java may print a few warnings first;
they do not matter.

The line `Signer #1 certificate SHA-256 digest` must read
`ca5bd1dc4cf805f11fa4c16ae1f98a07e84b9cefaeb79414f14f33c683b6c086` (the same value, without the
colons). The release notes on the download page give it too, read from that very APK: the
build publishes nothing signed with another key. If it does not match, do not install the file:
it was not built by this project. Copies built elsewhere (Google AI Studio, someone else's build
of this project) carry another key, which is why they do not install over this one.

## Bring your YouTube subscriptions and history

Coming from the official YouTube or YouTube Music app? Google lets you download your data with
Google Takeout, and StreamShield can read it as downloaded. The labels on Google's page may
differ slightly. NewPipe, Tubular, PipePipe, LibreTube and FreeTube backups are read the same
way (**Settings** → **Backup & restore** → **Import**).

1. In a browser, open [takeout.google.com](https://takeout.google.com) and sign in to your
   Google account.
2. Click **Deselect all**, then scroll down and tick **YouTube and YouTube Music**.
3. Under it, click **All YouTube data included**, keep only **history** and **subscriptions**,
   and click OK.
4. Click **Multiple formats** and set **history** to **JSON** (HTML also works). Click OK.
5. Click **Next step**, then **Create export**. Google emails you a download link when it is
   ready, usually within minutes, sometimes hours.
6. Download the `.zip` on your phone. You do not need to unzip it.
7. In StreamShield: **Settings** (the gear at the top right of the You tab) → **Backup & restore**
   → **Import** → choose the zip (the Subscriptions tab's import button opens the same picker).
   The app shows what it found before it changes anything. It only adds, and importing the same
   file again changes nothing.

Your history then shapes "For you" on Home and Quick picks in the Music tab. Videos without a
viewing time go to the bottom of History. Imported history last watched more than 90 days before
the import stays on this phone (with sync on or off): it is in History, resume and "For you", and
your other synced devices get the last 90 days.

## Sync your phones and computer

Optional, off until you turn it on: your history (and where you stopped), subscriptions, likes,
Watch later and playlists on all your phones, and on a computer with the StreamShield Sync browser
extension. There is no StreamShield account or server: your devices pass encrypted changes through
a small free post box in **your own** Cloudflare account, which the app sets up for you in about 5
minutes (Settings → Sync → **This is my first device**). Other devices join by scanning a code.

Continue where you stopped on your other device: a video you left part way on another synced
device in the last hour shows as a card at the top of Home and You (in the extension, on its
library's Home and in its popup). Settings → Sync → Continue from other devices turns it off.

Step by step, what to avoid and what to do if something goes wrong:
**[docs/SYNC.md](docs/SYNC.md)**.

## What you get

- **No ads.** Video ads are removed before YouTube's player sees them; ad slots in feeds and
  promotions are hidden, and requests to ad and tracking servers are refused.
  [SponsorBlock](https://sponsor.ajay.app) skips sponsors, self-promotion, subscribe reminders
  and the non-music part of music videos (also in YouTube Music), with Undo; a Skip button for
  intros, end cards and previews; marks on the seek bar. Each kind can be Skip, Button or Off
  (Settings → Ad shield → SponsorBlock).
- **Music widget:** the song playing (YouTube Music or a downloaded song) on the home screen, with
  its cover, previous, play/pause and next. After the app was closed, Play opens it and plays the
  last song.
- **ListenBrainz (optional, off by default):** adds the songs you play to your own ListenBrainz
  profile, with your token (Settings → ListenBrainz): songs on YouTube Music, songs downloaded in
  the Music tab and smart downloads (not music videos downloaded from a video's page). Listens
  wait on the phone without a connection.
- **Music Recap:** your month or year in music on this phone (minutes, top songs and artists, your
  biggest day) from the chart icon in the Music tab, with a card in a month's first week and a
  story picture to share or save. It is worked out on the phone and goes nowhere unless you share it.
- **Dislike counts (optional, off by default):** an estimate from
  [Return YouTube Dislike](https://returnyoutubedislike.com) next to Dislike on a video's page and
  under it in the Shorts tab (Settings → Ad shield → Show dislike count), with YouTube's own like
  count next to Like when there is room. Your own votes are never sent.
- **Block channels and filter words:** a blocked channel's videos disappear from Home,
  Subscriptions, search, channel pages, the videos under a video and the Shorts tab; word filters
  hide videos whose title has a word or phrase (Settings → Filters).
- **Feels like the YouTube app:** Home with topic chips and channel pictures, a top bar that
  slides away as you scroll, menus with Watch later, playlists, download and share, and the
  YouTube app's sizes and timings. Pull a video down and it keeps playing in a small floating
  window over the app; swipe down below the video for full screen held upright, and swipe down
  on the full-screen video to leave it.
- **A Music tab like YouTube Music:** speed dial, quick picks, mixes, radios and YouTube Music's
  own home shelves, and the compass opens Explore (new releases, charts, moods and genres,
  podcasts). Songs play in YouTube Music, whose radio carries on after them. Its search remembers
  your recent music searches (on this phone only, apart from Home's YouTube searches) and
  suggests as you type.
- **Picks worked out on your phone:** "For you" on Home and Quick picks in the Music tab start
  from what you watch and play here, mix in new uploads from your subscriptions and channels new
  to you, and learn which picks you actually watch. **⋮ → Not interested** or **Don't recommend
  channel** takes things out; a thumbs-down lowers a channel a little.
- **Ask about a video (optional):** a ✦ under the video summarizes it, quizzes you, makes
  flashcards or answers your questions, with times you can tap to jump there. It uses Google's
  Gemini with your own free key (**Settings** → **Ask**; off until you turn it on). Answers are in
  English unless you pick another language there, or ask for one in the chat.
- **Synced lyrics:** a Lyrics button on songs in the Music tab and on downloaded songs opens a
  sheet where the line being sung lights up and follows the song; tap a line to play from there.
  Lyrics come from [LRCLIB](https://lrclib.net), else YouTube Music's own, and downloaded songs
  keep theirs for offline (Settings → Playback → Synced lyrics, on by default).
- **Background play** with notification and lock-screen controls, **picture-in-picture**,
  fullscreen, playback speed from 0.25× to 3×, a **sleep timer**, a **"Still watching?"** check
  after a time you choose (30 min to 2 hr, or never), and autoplay that keeps going with the
  screen off.
- **Play queue:** Play next and Add to queue in any video's ⋮ menu. Queued videos play after the
  current one, before YouTube's autoplay, also with the screen off; "Queue · N" under the video
  shows, reorders and clears them.
- **Video quality per network:** one quality for Wi-Fi and one for mobile data; while only the
  sound plays, videos use the lowest quality to save data and battery.
- **The You tab, without an account:** history with resume, Watch later, liked videos, your own
  playlists and your downloads; **Settings** is the gear at its top right. Subscriptions work with
  YouTube's own Subscribe buttons. Back up to a file, or daily to a folder of your choice.
- **Subscriptions without an account:** YouTube's chips (All, Today, Videos, Shorts, Live,
  Unwatched, Continue watching), channels that no longer exist on YouTube marked as removed, and
  optional hourly alerts for new uploads from channels you star (Settings → Subscriptions, off
  until you turn it on; checked on Wi-Fi only and worded as in YouTube: "Channel uploaded:
  Title"). When YouTube's feed server is down, the tab reads channels' upload lists from YouTube
  itself and says so.
- **Bring your data from other apps:** history, subscriptions and playlists from Google Takeout
  (the zip as downloaded), NewPipe, Tubular, PipePipe, LibreTube and FreeTube; export your
  subscriptions for NewPipe. Old imported history stays on the phone you import on, so a big
  history works with sync on.
- **Downloads:** any video in the quality you pick, or audio only, to play offline (on Android 10
  and newer they are saved in Movies/StreamShield and Music/StreamShield). **Smart downloads**
  keep songs you like ready offline (1 GB by default), and the next few songs are saved as you
  listen (also on mobile data; can be turned off), so when the connection drops in the Music tab,
  downloaded songs take over.
- **Copes with a bad connection:** a page that failed because the network dropped loads again by
  itself when the connection comes back within two minutes.
- **Opens shared links:** share a YouTube or YouTube Music link from any app to StreamShield.
- **Updates itself:** a newer release shows on the You tab; **Update** downloads and installs it
  (or every change, with **Test builds** on).
- **Light, dark or match the phone:** a soft cream light theme and a pure-black dark theme,
  applied to YouTube's pages too.

## Privacy

- No account and no sign-in. History, subscriptions, playlists, likes and settings are stored
  only on the phone. They leave it only in copies: the backup file or daily backup you make in
  Settings, and Android's own backup to your Google account or its transfer to a new phone, if
  you use them, and, if you turn on sync, encrypted copies for your other devices (below). Your
  Gemini key and the sync secret are in none of the backups. To build "For you" and Quick picks,
  the app asks YouTube about some of them, signed out (see below).
- No analytics or crash reporting. The app connects to:
  - YouTube, YouTube Music and Google's video and picture servers, as any browser showing
    YouTube does (YouTube sees your IP address and the videos you watch, but no account);
  - YouTube and YouTube Music again, signed out, for the app's own lists and searches: "For
    you" and Quick picks ask for the related videos and radios of what you watched, liked or
    saved (imported history included), your two most recent searches and your strongest topics;
    also Home's topic chips, the Music tab's home and Explore, and search suggestions (partly
    through NewPipe Extractor);
  - the RSS feeds on `youtube.com` of channels and artists you subscribe to, watch or listen to
    often, or that "For you" suggests, to list new uploads; with upload alerts on, the feeds of
    your starred channels about once an hour, on Wi-Fi only (about 5 MB a month per starred
    channel); a channel that seems gone is checked once on its YouTube page; while YouTube's feed
    server answers errors, a channel's own upload list from YouTube (about 11 KB per channel, at
    most 40 channels per refresh, by itself at most every 3 hours);
  - YouTube's address lookup, at an import, for NewPipe channels saved by name (`/user/`, `/@`;
    at most 300, about 0.6 KB each);
  - YouTube's oEmbed address, after an import, to look up titles that are missing (Wi-Fi only, at
    most 500 per import);
  - YouTube, through NewPipe Extractor, for downloads, smart downloads and the next songs kept
    ready;
  - the SponsorBlock API (`sponsor.ajay.app`), which receives only the first 4 characters of a
    SHA-256 hash of each video's ID (a code many videos share, so it cannot tell which one you
    watch), while SponsorBlock is on;
  - only while **Synced lyrics** is on (Settings → Playback, on by default): LRCLIB (`lrclib.net`,
    a free community lyrics service), when you open Lyrics on a song and once when a song finishes
    downloading. It receives the song's title, artist and length and the app's name and version
    (no account, cookie or ID; it sees your IP address). If LRCLIB has no timed lyrics, YouTube
    Music is asked for that song's lyrics, signed out (about 150 KB). Lyrics are kept on the phone
    (up to 600 songs, plus those of downloaded songs), out of backups and sync;
  - only if you turn on **Show dislike count** (off by default): Return YouTube Dislike's API
    (`returnyoutubedislikeapi.com`), which receives the ID of each video or Short you open while
    the app is on screen (in the clear: unlike SponsorBlock it has no hashed lookup) and your
    phone's internet address; nothing else, and never your likes or dislikes. Answers are kept on
    the phone for an hour;
  - only if you turn on **ListenBrainz** and paste your token (off by default): `api.listenbrainz.org`
    (MetaBrainz Foundation). For each song that counts as played it receives the artist, title,
    the time you started listening, the song's length and "StreamShield" (never a YouTube link);
    "Send what's playing now" (off by default) also sends the song you are on. Your listens are
    public on your ListenBrainz profile. The token is in none of the backups and is never logged.
    **Music Recap** and the widget use only what is on the phone;
  - this project's GitHub page, once a day while **Check for updates** is on (Settings → App)
    and when you tap **Check now** there: `github.com` and GitHub's file servers under
    `githubusercontent.com`, which its downloads come from, to see whether a newer version
    exists and to download it when you tap **Update**; and, in the same check, the notice file
    (`notice.json` on `raw.githubusercontent.com`), the same short file for everyone, in which
    the project warns when a change on YouTube's side has broken something and says what to do
    (a notice shows until you dismiss it). With **Check for updates** off, none of these is
    asked unless you tap **Check now**;
  - only if you turn on Ask (off by default): Google's Gemini API
    (`generativelanguage.googleapis.com`), with your own key. For each video you open Ask on, it
    receives the video's title, channel, description and captions (or its link, when it has none,
    so Gemini can watch it) and your questions; on the free tier Google may use them to improve
    its products. To pick a free model, the app also reads Google's public Gemini price list
    (`ai.google.dev`), without your key: when you save or check a key, and when you use Ask and
    the last reading is over a week old. Nothing from your history or library is sent to Gemini.
  - only if you turn on sync (Settings → Sync, off by default): the post box your devices sync
    through (its address is under Settings → Sync → Post box). Your library is encrypted on the
    phone with a key only your devices have (it travels in the code you scan) before anything is
    sent, so the post box cannot read it. It sees random numbers for your library and devices,
    how much is sent and when, and your IP address. Stopping sync on a phone keeps its library on
    the phone.
  - only while you set up a post box from the app (Settings → Sync → **This is my first
    device**): Cloudflare's page for making a key (`dash.cloudflare.com`), opened in your
    browser, and Cloudflare's API (`api.cloudflare.com`), which the app calls with the key you
    paste to make the post box in your own Cloudflare account. The key is never saved: the app
    forgets it once the post box is made, or 30 minutes after a setup that stopped.
  - for sync and post box setup only, when the phone's own lookup cannot find a name (a
    brand-new post box can take a while to be known): Cloudflare's DNS over HTTPS
    (`cloudflare-dns.com`), asked for that name alone, which is the post box's address or,
    during setup, one of Cloudflare's own.

## Limitations

- **It depends on YouTube's website.** When YouTube changes its pages or data, ad blocking,
  Subscribe buttons or downloads can stop working until the app is updated.
- **"Confirm you're not a bot."** On some networks (often VPNs and cloud servers) YouTube asks
  for this check; playback and downloads don't work while it does.
- **Nothing is synced to YouTube.** Likes, subscriptions and history stay in the app; your
  YouTube account and its recommendations don't see them.
- **Recommendations only know this phone.** "For you", Quick picks and smart downloads learn from
  what you play in the app and any history you imported, not from your YouTube account; they get
  better as you watch and listen.
- **Ask needs a free Gemini key** from [Google AI Studio](https://aistudio.google.com/apikey),
  which needs a Google account (the app itself still has no sign-in). The free tier has daily
  limits and is often busy, so an answer can take a while (the app then asks another model), and
  AI can make mistakes.
- **Videos with a pre-roll ad start a few seconds later.** When YouTube had scheduled an ad, its
  servers hold back the first video data for about 4 s even though the ad is removed; other videos
  start in about a second ([measurements](docs/test-reports/2026-10-24.md)).
- **Very slow mobile data.** The first song loads YouTube Music's whole website, so on a very weak
  signal it can take a minute or more to start, or not start at all. Downloaded songs, and the
  next songs kept ready, play without a connection.
- **Terms of service.** Blocking ads and downloading videos may be against YouTube's Terms of
  Service. Download only what you have the right to keep.

## How it works

The YouTube pages run in Android WebViews. A script injected before YouTube's own code
(`app/src/main/assets/shield.js`) removes ads from the data, hides ad slots, keeps playback going
in the background and in picture-in-picture, and reports playback state to the app, which drives
the notification, the mini-player and the library. Requests to ad and tracking hosts are refused
by the app before they leave the phone. "For you" and Quick picks are worked out on the phone
from YouTube's and YouTube Music's own related videos, radios, searches and RSS feeds; the Music
tab's home and Explore show YouTube Music's own pages. Downloads, smart downloads and some of
those searches use [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor); offline
playback uses Media3 ExoPlayer. Ask sends the video's title, description and the captions
YouTube's player loads (or the video's link) to Google's Gemini with your key. The full design is
in [ARCHITECTURE.md](ARCHITECTURE.md).

Every change to the app on `main` is built, tested (the unit tests and the page-script tests)
and published automatically as a
[test build](https://github.com/somak135/StreamShieldv2/releases/tag/latest); nothing is
published when a test fails. Numbered [releases](https://github.com/somak135/StreamShieldv2/releases)
are made from it from time to time, and the app updates to those unless **Settings** → **App** →
**Test builds** is on.

## Contributing and documentation

Found a problem? [Open an issue](https://github.com/somak135/StreamShieldv2/issues/new/choose)
and pick **Something is not working**. It asks what you did and what happened, and for the top
lines of **Settings** → **Diagnostics** (at the bottom) → **Copy**, which name your version,
phone, Android and WebView; the whole copy gives the numbers that help find out why (it
includes the title of the last video you played; remove it if you like). Ideas go under
**Idea or request**. Pull requests are welcome too: GitHub Actions builds every pull request
and runs the app's unit and page-script tests, and the extension's or post box's own tests when
those change.

- [CHANGELOG.md](CHANGELOG.md): what changed.
- [docs/SYNC.md](docs/SYNC.md): setting up sync, for everyone.
- [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md): building, testing, releases and signing.
- [ARCHITECTURE.md](ARCHITECTURE.md): how the app is put together and why.
- [AGENTS.md](AGENTS.md): conventions and pitfalls, for contributors and AI coding agents.
- [docs/LOCAL_TESTING.md](docs/LOCAL_TESTING.md): the Docker dev environment and the on-device
  test plan.
- Fork status: [docs/HANDOFF.md](docs/HANDOFF.md) (state, keys, open problems) and
  [docs/ROADMAP.md](docs/ROADMAP.md) (what is done and what may come). This is a fork of
  [streamshield-app/StreamShield](https://github.com/streamshield-app/StreamShield).

## Credits

- [StreamShield](https://github.com/streamshield-app/StreamShield), the original app this one
  builds on.
- [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor) for stream extraction.
- [SponsorBlock](https://sponsor.ajay.app) for crowd-sourced skip segments.
- [LRCLIB](https://lrclib.net) for synced lyrics.
- [Return YouTube Dislike](https://returnyoutubedislike.com) for estimated dislike counts.
- The screenshots show the Blender Foundation's open movies (*Big Buck Bunny*, *Tears of Steel*,
  *Spring*, *Singularity* and others), © Blender Foundation, released under Creative Commons
  licences: *Big Buck Bunny* and *Tears of Steel* under
  [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/), *Spring* under
  [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).
  The summary in the Ask screenshot was written by Gemini.

YouTube and YouTube Music are trademarks of Google LLC. StreamShield is not affiliated with or
endorsed by Google.

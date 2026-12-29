# Privacy

This page says what FTATube keeps on the phone and lists every server it talks to. FTATube has
no accounts and no server of its own, and it sends no analytics or crash reports.

## What stays on the phone

You never sign in. History, subscriptions, playlists, likes and settings are
stored only on the phone. They leave it only in copies:

- the backup file or daily backup you make in Settings;
- Android's own backup to your Google account, or its transfer to a new phone, if you use them;
- if you turn on sync, encrypted copies for your other devices (see [Sync](#sync)).

Your Gemini key and the sync secret are in none of the backups. The backup file itself is not
encrypted, so keep it somewhere private. What a backup holds: [BACKUP.md](BACKUP.md#what-a-backup-holds).

To build "For you" and Quick picks, the app asks YouTube about some of what you watched, signed
out (see [the app's own lists and searches](#the-apps-own-lists-and-searches)).

If the app stops unexpectedly, the crash report is written to the phone and stays there. The
You tab offers to copy it or to open this project's issue form. Nothing is sent by itself.

**Music Recap** uses only what is on the phone. The home-screen widget, the lock screen and the
media notification show the song's cover: a download's saved picture, else the picture loaded
from YouTube's picture servers (i.ytimg.com and the like).

## Servers the app always uses

These are all YouTube's or Google's own, and the app is signed out everywhere.

### YouTube's pages and videos

YouTube, YouTube Music and Google's video and picture servers, as any browser showing YouTube
does. YouTube sees your IP address and the videos you watch, but no account.

### The app's own lists and searches

YouTube and YouTube Music again, signed out. "For you" and Quick picks ask for the related
videos and radios of what you watched, liked or saved (imported history included), your two
most recent searches and your strongest topics. The same goes for Home's topic chips, the Music
tab's home and Explore, and search suggestions (partly through NewPipe Extractor).

### Channel feeds

The RSS feeds on `youtube.com` of channels and artists you subscribe to, watch or listen to
often, or that "For you" suggests, to list new uploads.

With upload alerts on, the feeds of your starred channels are read about once an hour, on Wi-Fi
only (about 5 MB a month per starred channel).

A channel that seems gone is checked once on its YouTube page.

While YouTube's feed server answers errors, the app reads a channel's own upload list from
YouTube: about 11 KB per channel, at most 40 channels per refresh, and by itself at most every
3 hours.

### Music playlists

When you play one of your music playlists, its name and up to 50 song ids are sent to YouTube
(`www.youtube.com/watch_videos`, no cookies) to make a temporary list that YouTube Music plays.

### Imports

At an import, YouTube's address lookup is asked about NewPipe channels saved by name (`/user/`,
`/@`): at most 300, about 0.6 KB each.

After an import, YouTube's oEmbed address is asked for titles that are missing: on Wi-Fi only,
at most 500 per import.

### Downloads

YouTube, through NewPipe Extractor, for downloads, smart downloads and the next songs kept
ready, including the Opus or AAC audio you choose. For **Volume levelling**, a downloaded song
whose loudness YouTube's answer did not include, or one downloaded before the app kept it, is
looked up once more with YouTube (the song's video id only, no account), a few at a time while
you are online. With **Play saved songs in the background**
on, the saved songs play from the phone. If you turn on the experimental **Native video
player** (**Settings** → **Diagnostics**), the app asks YouTube for the video's streams the same
way and plays them itself, so YouTube does not count those videos as views; when captions are on
it also fetches that video's caption file from YouTube. Nothing new goes to anyone but YouTube.

## Services that are on by default

Each of these can be turned off, and then nothing is sent to it.

### SponsorBlock

While SponsorBlock is on (**Settings** → **Ad shield** → **SponsorBlock**), its API
(`sponsor.ajay.app`) receives only the first 4 characters of a SHA-256 hash of each video's ID.
Many videos share that code, so it cannot tell which one you watch.

### LRCLIB, for lyrics

While **Synced lyrics** is on (**Settings** → **Music & downloads**), LRCLIB (`lrclib.net`, a
free community lyrics service) is asked when you open Lyrics on a song, and once when a song
finishes downloading. It receives the song's title, artist and length and the app's name and
version. There is no account, cookie or ID, and it sees your IP address.

If LRCLIB has no timed lyrics, YouTube Music is asked for that song's lyrics, signed out (about
150 KB).

Lyrics are kept on the phone (up to 600 songs, plus those of downloaded songs), out of backups
and sync.

### GitHub, for updates and notices

Once a day while **Check for updates** is on (**Settings** → **About & updates**), and when you
tap **Check now** there, the app asks this project's GitHub page whether a newer version
exists: `github.com` and GitHub's file servers under `githubusercontent.com`, which its
downloads come from. When you tap **Update**, Android's own download manager downloads the new
version from there into the phone's Download folder (on Android 9 and older, FTATube's own folder
on the phone's storage); the file is removed after the update. If you choose
**Download in browser instead**, your browser downloads it from there (the app hands it the
address; the browser's own privacy rules apply to that download).

The same check reads the notice file (`notice.json` on `raw.githubusercontent.com`), the same
short file for everyone. In it the project warns when a change on YouTube's side has broken
something and says what to do. A notice shows until you dismiss it.

With **Check for updates** off, none of these is asked unless you tap **Check now**.

## Services that are off until you turn them on

### Return YouTube Dislike

This is used only if you turn on **Show dislike count** (**Settings** → **Playback**). Its API
(`returnyoutubedislikeapi.com`) receives the ID of each video or Short you open while the app
is on screen, and your phone's internet address. The ID goes in the clear: unlike SponsorBlock
it has no hashed lookup. Nothing else is sent, and never your likes or dislikes. Answers are
kept on the phone for an hour.

### Gemini, for Ask

This is used only if you turn on Ask (**Settings** → **Ask**). Google's Gemini API
(`generativelanguage.googleapis.com`) is called with your own key. For each video you open Ask
on, it receives the video's title, channel, description and captions (or its link, when it has
none, so Gemini can watch it) and your questions. On the free tier Google may use them and the
answers to improve its products, and people at Google may read some of them (Google's
[Gemini API terms](https://aistudio.google.com/docs/terms), "Unpaid Services"). Your key is kept
on the phone only, out of every backup. How to get a key and remove it: [ASK.md](ASK.md).

To pick a free model, the app also reads Google's public Gemini price list (`ai.google.dev`),
without your key: when you save or check a key, and when you use Ask and the last reading is
over a week old.

Nothing from your history or library is sent to Gemini.

### Sync

This applies only if you turn on sync (**Settings** → **Sync**). Your devices sync through a post box, whose
address is under **Settings** → **Sync** → **Post box**. Your library is encrypted on the phone
with a key only your devices have (it travels in the code you scan) before anything is sent, so
the post box cannot read it. It sees random numbers for your library and devices, how much is
sent and when, and your IP address. Stopping sync on a phone keeps its library on the phone.
How to set it up: [SYNC.md](SYNC.md).

### Cloudflare, while setting up a post box

This happens only while you set up a post box from the app (**Settings** → **Sync** → **This is
my first device**). The app opens Cloudflare's page for making a key (`dash.cloudflare.com`) in your
browser, and calls Cloudflare's API (`api.cloudflare.com`) with the key you paste, to make the
post box in your own Cloudflare account. The key is never saved: the app forgets it once the
post box is made, or 30 minutes after a setup that stopped.

### Cloudflare's DNS, as a fallback

For sync and post box setup only, when the phone's own lookup cannot find a name (a brand-new
post box can take a while to be known), the app asks Cloudflare's DNS over HTTPS
(`cloudflare-dns.com`) for that name alone. The name is the post box's address or, during
setup, one of Cloudflare's own.

# Features

This page lists everything FTATube does, grouped the way the [README](../README.md) groups it,
and says where each setting is. Settings is the gear at the top right of the You tab. It opens a list of pages: Ad
shield, Playback, Shorts & filters, Music & downloads, Sync, Backup & restore, Ask, General,
About & updates and Diagnostics.

- [Watching](#watching)
- [Music](#music)
- [Your library](#your-library)
- [Sync between devices](#sync-between-devices)
- [The app itself](#the-app-itself)
- [Limitations](#limitations)
- [How it works](#how-it-works)

## Watching

### No ads

Video ads are removed before YouTube's player sees them. Ad slots in feeds and promotions are
hidden, and requests to ad and tracking servers are refused. The switch is **Settings** → **Ad
shield** → **Block ads & trackers**.

### SponsorBlock

[SponsorBlock](https://sponsor.ajay.app) skips sponsors, self-promotion, subscribe reminders and
the non-music part of music videos (also in YouTube Music), with Undo. Intros, end cards and
previews get a Skip button, and the seek bar shows marks. Each kind can be set to Skip, Button
or Off in **Settings** → **Ad shield** → **SponsorBlock**.

### Background play and picture-in-picture

Videos and songs keep playing with the screen off or while you use other apps, with controls in
the notification and on the lock screen. Leaving the app with a video playing turns it into a
picture-in-picture window. Autoplay keeps going with the screen off. The switches are in
**Settings** → **Playback**: Autoplay next video, Background play and Picture-in-picture.

### Like the YouTube app

Home has topic chips and channel pictures, and its top bar slides away as you scroll. Menus
have Watch later, playlists, download and share. Sizes and timings are the YouTube app's.

Pull a video down and it keeps playing in a small floating window over the app. Swipe down
below the video for full screen held upright, and swipe down on the full-screen video to leave
it.

### Play queue

Every video's ⋮ menu has Play next and Add to queue. Queued videos play after the current one
and before YouTube's autoplay, also with the screen off. "Queue · N" under the video shows the
queue, where you can reorder and clear it.

### Speed, sleep timer and "Still watching?"

Playback speed goes from 0.25× to 3×. A sleep timer pauses after a set time or at the end of
the video or song. "Still watching?" asks after a time you choose (30 min to 2 hr, or never)
and pauses if nobody answers. All three are in **Settings** → **Playback**.

### Video quality per network

Choose one quality for Wi-Fi and one for mobile data in **Settings** → **Playback** →
**Playback quality**. While only the sound plays, videos and YouTube Music use the lowest
quality to save data and battery.

### Original audio and titles

Videos play their original sound, not a dubbed voice, and show their original titles, not
translated ones. On by default: **Settings** → **Playback** → **Original audio and titles**.

### Downloads

Download any video in the quality you pick, or audio only, to play offline. For songs the
download sheet offers **Best quality (Opus)**, about 130 to 160 kbps, or **Most compatible
(AAC)**, 128 kbps. On Android 10 and newer the files are saved in Movies/StreamShield and
Music/StreamShield.

### Shorts

Shorts are hidden by default: in search, on channel pages and under videos. Turn off
**Settings** → **Shorts & filters** → **Hide Shorts** and a Shorts tab appears in the middle of
the bottom bar. **Skip Shorts made with AI** on the same page skips Shorts that YouTube labels
as made with AI.

### Block channels and filter words

A blocked channel's videos disappear from Home, Subscriptions, search, channel pages, the
videos under a video and the Shorts tab. "Block channel" is in every ⋮ menu the app draws. Word
filters hide videos whose title has a word or phrase. Both lists, and the channels you hid with
"Don't recommend channel", are in **Settings** → **Shorts & filters**.

### Dislike counts (optional)

Dislike counts are off by default. With **Settings** → **Playback** → **Show dislike count** on,
an estimate from
[Return YouTube Dislike](https://returnyoutubedislike.com) shows next to Dislike on a video's
page and under it in the Shorts tab, with YouTube's own like count next to Like when there is
room. Your own votes are never sent.

### Ask about a video (optional)

Ask is off until you turn it on in **Settings** → **Ask**. A star button (✦) under the video
summarizes it, quizzes you, makes flashcards or answers your questions, with times you can tap
to jump there. It uses Google's Gemini with your own free key. Answers are in English unless
you pick another language on that page, or ask for one in the chat. Getting the key, what is
sent to Google and what to do when it fails: [ASK.md](ASK.md).

### Shared and pasted links

Share a YouTube or YouTube Music link from any app to FTATube and it opens there. You can also
paste a link into the search bar on Home or in the Music tab: instead of searching for it, the
app opens it. A video opens in the player, at the time the link names if it has one; a YouTube
Music link opens in the Music tab; channels, playlists and other pages open as pages. Short
youtu.be links work too, and so does a link inside a longer message you pasted.

## Music

### A Music tab like YouTube Music

The tab has a speed dial, quick picks, mixes, radios and YouTube Music's own home shelves. The
compass opens
Explore: new releases, charts, moods and genres, podcasts. Songs play in YouTube Music, whose
radio carries on after them. The tab's search remembers your recent music searches (on this
phone only, apart from Home's YouTube searches) and suggests as you type. Songs show their cover
on the lock screen player and in the notification.

### Song likes

The song screen has a thumb, the Music tab has a Liked songs shelf, and Quick picks rows have
Add to and Remove from liked songs. Liked songs shape your Quick picks. Swipe down on the song
screen to minimize it.

### Music playlists

Make playlists of songs in the Music tab (Your playlists). Play or shuffle them in YouTube
Music's own queue, add songs with Play next and Add to queue, and download them. YouTube's and
YouTube Music's playlists stay separate.

### Synced lyrics

A Lyrics button on songs in the Music tab and on downloaded songs opens a sheet where the line
being sung lights up and follows the song. Tap a line to play from there. Lyrics come from
[LRCLIB](https://lrclib.net), or from YouTube Music when LRCLIB has none, and downloaded songs
keep theirs for offline. On by default: **Settings** → **Music & downloads** → **Synced
lyrics**.

### Smart downloads and songs kept ready

Smart downloads keep a mix of your music ready offline (1 GB by default, about 243 songs),
updated daily on Wi-Fi while charging. The next songs are also saved as you listen: 4 ahead on
Wi-Fi and 3 on mobile data, once a song has played for 30 seconds (it can be turned off). They
are saved as Opus, the best sound YouTube gives for free. When the connection drops in the Music
tab, downloaded songs take over. Both are in **Settings** → **Music & downloads**: Smart
downloads and Keep next songs ready.

### Volume levelling

Songs kept ready and the songs you downloaded play as loud as YouTube Music's page would play
them: a song mastered louder than YouTube Music's level is made quieter, and none is made louder.
So the volume does not jump from song to song, or when the app switches between its own player
and YouTube Music. Songs you downloaded before learn their volume once, a few at a time while you
are online. Videos are not changed. On by default: **Settings** → **Music & downloads** →
**Volume levelling**.

### Play saved songs in the background (optional)

Off by default: **Settings** → **Music & downloads** → **Play saved songs in the background**
(it needs Keep next songs ready). With the screen off, the next songs of YouTube Music's queue
that are already saved play in the app's own player, in the same order, while YouTube Music's
page rests. That uses less battery and data. When a song is not saved yet, the queue runs out,
or you open the app, YouTube Music takes over again after the song that is playing.
**Settings** → **Diagnostics** shows **Data this session** and **Music audio**.

### Music widget

A home-screen widget shows the song playing (from YouTube Music or a download) with its cover,
previous, play/pause and next. After the app was closed, Play opens it and plays the last song.

### Music Recap

The chart icon in the Music tab opens your month or year in music on this phone: minutes, top
songs and artists, and your biggest day. A card offers last month's Recap in a month's first
week, and there is a story picture to share or save. It is worked out on the phone and goes
nowhere unless you share it.

## Your library

### The You tab, without an account

The You tab holds your history (with resume), Watch later, liked videos, your own playlists
and your downloads. Subscriptions work with YouTube's own Subscribe buttons.

### Subscriptions

The Subscriptions tab has YouTube's chips: All, Today, Videos, Shorts, Live, Unwatched and
Continue watching. Channels that no longer exist on YouTube are marked as removed. When
YouTube's feed server is down, the tab reads channels' upload lists from YouTube itself and
says so.

### New upload alerts (optional)

Alerts are off until you turn on **Settings** → **General** → **New upload alerts**. Channels you star are
checked about once an hour, on Wi-Fi only, and a new upload is announced as YouTube words it:
"Channel uploaded: Title".

### Picks worked out on your phone

"For you" on Home and Quick picks in the Music tab start from what you watch and play here.
They mix in new uploads from your subscriptions and channels new to you, and learn which picks
you actually watch. **⋮** → **Not interested** or **Don't recommend channel** takes things out,
and a thumbs-down lowers a channel a little. [How recommendations work](RECOMMENDATIONS.md)
explains how the picks are chosen and how they learn.

### Bring your data from other apps

**Settings** → **Backup & restore** → **Import** reads history, subscriptions and playlists
from Google Takeout (the zip as downloaded), NewPipe, Tubular, PipePipe, LibreTube and FreeTube.
**Export subscriptions for NewPipe** goes the other way. Old imported history stays on the
phone you import on, so a big history works with sync on. The steps for Google Takeout and
each app are in [BACKUP.md](BACKUP.md#bring-your-youtube-subscriptions-and-history).

### Backups

**Settings** → **Backup & restore** → **Export backup** writes your library, history and
settings to one file. **Daily backup** writes one every day to a folder of your choice, and
keeps the newest 7. **Import** restores a backup, merged with what is on the phone or replacing
it. Step by step, and what a backup holds: [BACKUP.md](BACKUP.md).

## Sync between devices

Sync is optional and off until you turn it on in **Settings** → **Sync**. It keeps your history (and
where you stopped), subscriptions, likes, Watch later and playlists the same on all your
phones, and on a computer with the FTATube Sync
[browser extension](../extension/README.md).

There is no FTATube account or server. Your devices pass encrypted changes through a small
free post box in your own Cloudflare account, which the app sets up for you in about 5 minutes
(**Settings** → **Sync** → **This is my first device**). Other devices join by scanning a code.

A video you left part way on another synced device in the last hour shows as a card at the top
of Home and You, so you can continue where you stopped. In the extension the card is on its
library's Home and in its popup. **Settings** → **Sync** → **Continue from other devices** turns
it off.

Step by step, adding phones and computers, what to avoid and what to do if something goes
wrong: [SYNC.md](SYNC.md).

## The app itself

### Updates

A newer release shows on the You tab. **Update** downloads it with Android's download manager and
checks it; then **Open Files** opens the Files app at the Download folder, where you tap the
update and Android asks you to confirm. Your library stays, and FTATube needs no permission to install apps. If that cannot
finish, **Download in browser instead** gets the same file through your browser. With
**Settings** → **About & updates** → **Test builds** on, every change arrives as soon as it is
made. More in [INSTALL.md](INSTALL.md#updating).

### Theme

Choose light, dark or match the phone in **Settings** → **General** → **Theme**. The app is black
and white: only the logo and the videos and pictures have colour. The light theme keeps its soft
cream background and the dark theme is pure black, and YouTube's pages follow.

### A bad connection

When a page fails because the network dropped, the app shows its own "No connection" notice at
once. The page tries again by itself for two minutes, and also loads when the connection comes
back within five minutes. After that, tap Retry.

### Low power when idle

A video or song you paused and left for 2 minutes with the app hidden lets its page rest, and
it wakes when you press Play. Spinners and glows you cannot see do not animate, and the app's
own once-a-second timer runs only when something needs it.

### Diagnostics

**Settings** → **Diagnostics** shows how the last video start went and other numbers, and
**Copy diagnostics** copies them with the version, phone and Android for a bug report. If the
app ever stops unexpectedly, the report stays on the phone until you copy it yourself.

### Native video player (experiment)

The last row of **Settings** → **Diagnostics** is off by default. With it on, ordinary videos
the app opens play in the app's own player over YouTube's page, which uses less power. Videos
played this way are not counted as YouTube views. In it, a double tap on the left or right side
skips back or forward 10 seconds (each further tap on that side adds 10), and YouTube's captions
show, styled by Android's caption settings, when captions are chosen on YouTube or in Android;
the **CC** button turns them on or off and remembers the choice as YouTube's does. Opening the
video YouTube's player already has (from History, Home or a link) moves it to the app's player
at the same point; turning the experiment off hands a playing video back to YouTube's player at
the same point. Live streams and Shorts stay on YouTube's player, and so does any video where
the app's player fails: it hands the video over at the same point, playing or paused as it was,
and keeps the last picture on screen until YouTube's player shows its own. When the app's player
still has some of the video loaded at that moment (YouTube refused it a few seconds or a minute
in, or you switch the experiment off), it keeps playing while YouTube's player gets the video
ready at the same moment, and then switches without a pause. YouTube's player shows captions for
that video when the hand-over came because of captions or captions were on. When YouTube refuses
the app's player twice within half an hour, videos start on YouTube's player for the next half
hour. It is an experiment and may not work on every video.

## Limitations

### It depends on YouTube's website

When YouTube changes its pages or data, ad blocking, Subscribe buttons or downloads can stop
working until the app is updated.

### "Confirm you're not a bot"

On some networks (often VPNs and cloud servers) YouTube asks for this check. Playback and
downloads don't work while it does.

### Nothing is synced to YouTube

Likes, subscriptions and history stay in the app. Your YouTube account and its recommendations
don't see them.

### Recommendations only know this phone

"For you", Quick picks and smart downloads learn from what you play in the app and any history
you imported, not from your YouTube account. They get better as you watch and listen.

### Ask needs a free Gemini key

The key comes from [Google AI Studio](https://aistudio.google.com/apikey), which needs a
Google account (the app itself still has no sign-in). The free tier has daily limits and is
often busy, so an answer can take a while (the app then asks another model), and AI can make
mistakes. How to get the key: [ASK.md](ASK.md#get-a-free-gemini-key).

### Videos with a pre-roll ad start a few seconds later

When YouTube had scheduled an ad, its servers hold back the first video data for about 4 s even
though the ad is removed. Other videos start in about a second
([measurements](test-reports/2026-10-24.md)).

### Very slow mobile data

The first song loads YouTube Music's whole website, so on a very weak signal it can take a
minute or more to start, or not start at all. Downloaded songs, and the next songs kept ready,
play without a connection.

## How it works

The YouTube pages run in Android WebViews. A script injected before YouTube's own code
(`app/src/main/assets/shield.js`) removes ads from the data, hides ad slots, keeps playback
going in the background and in picture-in-picture, and reports playback state to the app, which
drives the notification, the mini-player and the library. Requests to ad and tracking hosts are
refused by the app before they leave the phone.

"For you" and Quick picks are worked out on the phone from YouTube's and YouTube Music's own
related videos, radios, searches and RSS feeds. The Music tab's home and Explore show YouTube
Music's own pages. Downloads, smart downloads and some of those searches use
[NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor), and offline playback uses
Media3 ExoPlayer, which also plays saved songs with the screen off and, if you turn the
experiment on, videos. Ask sends the video's title, description and the captions YouTube's player
loads (or the video's link) to Google's Gemini with your key.

The full design is in [ARCHITECTURE.md](../ARCHITECTURE.md). How builds are tested and
published is in [INSTALL.md](INSTALL.md#releases-and-test-builds).

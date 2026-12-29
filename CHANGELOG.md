# Changelog

This fork's numbered releases start at 1.1.0 ([releases](https://github.com/somak135/StreamShieldv2/releases)).
Every change to `main` is also published as the
[latest test build](https://github.com/somak135/StreamShieldv2/releases/tag/latest). Versions
1.0.0 and 1.0.1 were released by the original project:
<https://github.com/streamshield-app/StreamShield/releases>.

## Unreleased

- **Updates without the "harmful app" warning.** Google Play Protect started to block new
  versions as a "harmful app", a false alarm it raises for apps that may install apps. FTATube no
  longer asks for that permission at all. Tap **Update**: Android's own download manager downloads
  the new version (you see how far it got, also in Android's notification) and FTATube checks it.
  Then the card says what to tap: **Open Files** opens the Files app at the Download folder, where
  you tap the file (**FTATube-** and the version number) and then **Update**. The first time,
  Android asks you to allow Files to install apps. No browser is needed, and your library
  stays. If something stops it, the card says why and offers **Try again** and **Download in
  browser instead**; a download that waits for a connection can be cancelled. If FTATube is in
  the background when the download is ready, a notification says so. The downloaded file is
  removed after the update.
- **Play saved songs in the background (optional).** With the screen off, the next songs of
  YouTube Music's queue that **Keep next songs ready** has already saved play in the app's own
  player, in the same order, while YouTube Music's page rests. That uses less battery and data.
  When a song is not saved yet, the queue runs out, or you open the app, YouTube Music takes over
  again after the song that is playing. Off by default: **Settings** → **Music & downloads** →
  **Play saved songs in the background**.
- **Less data for music.** **Keep next songs ready** now saves 4 songs ahead on Wi-Fi and 3 on
  mobile data, and only after a song has played for 30 seconds, so skipping through songs saves
  nothing you will not hear. While only the sound plays, YouTube Music uses its lowest video
  quality, as videos already did. **Settings** → **Diagnostics** shows **Data this session** and
  **Music audio**.
- **Better sound for saved songs and downloads.** The app now saves the best audio YouTube
  gives for free, Opus at about 130 to 160 kbps, instead of AAC at 128 kbps. The download sheet
  offers **Best quality (Opus)** or **Most compatible (AAC)**. Downloads you made before keep
  their format.
- **Saved songs and your downloaded songs are as loud as YouTube Music's page would play them**,
  so the volume does not jump from song to song, or when the app switches between its own player
  and the page. Songs you downloaded before learn their volume once, a few at a time while you are
  online. Videos are not changed. On by default: **Settings** → **Music & downloads** →
  **Volume levelling**.
- **Smart downloads count songs at their real size.** They are saved as Opus, about 15 % bigger
  than the AAC they used to be, and the space you choose now allows for that, so 1 GB is about
  243 songs instead of 279.
- **Background music no longer cut off on Android 17.** When the app switched to saved songs, the
  music could stop or go silent. It now carries on.
- **Less power used by parts of the page you cannot see.** Spinners that are off screen and the
  soft glow behind videos no longer animate.
- **Lower drain while idle.** A video or song you paused and left for 2 minutes with the app
  hidden now lets its page rest, and it wakes when you press Play. The app's own
  once-a-second timer runs only when something needs it.
- **Native video player (experiment).** Off by default: **Settings** → **Diagnostics** →
  **Native video player (experiment)**. With it on, ordinary videos the app opens play in the
  app's own player over YouTube's page, which uses less power. Videos played this way are not
  counted as YouTube views. Double tap the left or right side of the video to skip back or
  forward 10 seconds (tap more to skip further). YouTube's captions show in it too, with a **CC**
  button, when you chose captions on YouTube or in Android's caption settings. Opening the video
  that is already playing on YouTube's player moves it to the app's player where it was, and
  turning the experiment off hands a playing video back to YouTube's player at the same point.
  It falls back to YouTube's own player for live streams, Shorts, and whenever something goes
  wrong. That hand-over is smoother now: the video's last picture stays on screen until YouTube's
  player shows its own, instead of an error message and black; a video whose streams do not come
  within 6 seconds goes to YouTube's player sooner (it waited up to 12; the first video after the
  app starts gets 10 seconds); and when YouTube refuses the app's player twice within half an
  hour, videos start on YouTube's player for the next half hour instead of breaking a few seconds
  in. When YouTube stops the app's player while it still has some of the video loaded, the app's
  player now keeps playing while YouTube's player gets ready, and the switch happens at the same
  moment of the video, with about a tenth of a second of silence instead of the few seconds it
  had (up to 5 seconds on videos with an ad planned at the start). Without a connection it
  switches only when YouTube's player has more of the video ready than the app's player, and if
  you paused just before the switch, playing again starts where you paused. When the hand-over came because of captions, or captions were
  on in the app's player, YouTube's player shows captions for that video. It is an experiment and
  may not work on every video.

## 1.1.1 (27 December 2026)

- **Step-by-step guides.** The Sync, Ask and Backup & restore pages in Settings now start with a
  **Step-by-step guide** link that opens a guide in your browser:
  [setting up sync](docs/SYNC.md), [getting a free key for Ask](docs/ASK.md) and
  [backing up, restoring and importing](docs/BACKUP.md).
- **README.** Ask has its own section, and it mentions that a link pasted into search opens
  straight away.

## 1.1.0 (27 December 2026)

In [somak135/StreamShieldv2](https://github.com/somak135/StreamShieldv2) after `c6f91f2` (the fork
keeps its application id `com.aistudio.streamshield.vytkzp`).

**Highlights:**

- A new name: FTATube, formerly StreamShield. Only the name changed: it updates over the old app
  and keeps your library.
- Looks, moves and feels more like the YouTube and YouTube Music apps: a live floating
  mini-player, a video you pull down with your finger, upright full screen by swiping below the
  video, Home's chip row, a You tab with Settings behind its gear (a short list of categories with
  a page each), Explore in the Music tab, and a black and white look with a Match device / Light /
  Dark theme.
- Faster: an optimized build, videos and songs that open inside the page already loaded, and no
  more ~5 s wait for a video page's controls.
- Recommendations that learn on the phone from what you open, watch and skip, and find channels
  and artists new to you; dislikes now lower a channel gently.
- Ask about this video (optional): summaries, quizzes, flashcards and answers from Google's Gemini
  with your own free key, in the language you choose.
- Sturdier on a bad connection: pages load again by themselves, the next songs can be kept ready,
  and downloaded songs take over when the connection drops, then hand back to YouTube Music when
  you tap Play or Next once it is back.
- A sleep timer, a choosable "Still watching?", search suggestions, and videos that continue where
  you stopped wherever you open them.
- Songs show their cover on the lock screen, in the media notification and on the music widget.
- Your library on all your phones and computers, without an account: encrypted sync, and a
  browser extension for YouTube on a computer.
- A shorter README, with guides to every feature, installing and privacy in
  [docs/FEATURES.md](docs/FEATURES.md), [docs/INSTALL.md](docs/INSTALL.md) and
  [docs/PRIVACY.md](docs/PRIVACY.md).

**All changes**, newest first:

- **A licence.** FTATube is free software under the GNU GPL v3.0, like the original StreamShield
  and NewPipe Extractor.
- **Downloads take over on any YouTube Music page.** When the connection drops while a song plays
  in YouTube Music's bar under a search, album or artist page, your downloaded songs now take over
  there too, and tapping Play once you are back online returns to YouTube Music at the same
  place. A downloaded song shows its own picture in the mini-player, offline as well, and its
  "downloaded" tick is grey like the rest of the app.
- **Under the hood.** Less duplicated code; no change in behaviour.
- **A filled thumb for your likes.** On a video you liked or disliked in the app, YouTube's Like
  or Dislike button now shows a filled thumb in the page's text colour instead of turning blue.
  Unliking brings YouTube's outlined thumb back.
- **A new README.** The README is now a short description with a feature list and four
  screenshots (Home, a video, the Music tab and Settings). The details moved to new guides:
  [docs/FEATURES.md](docs/FEATURES.md) lists every feature and where its setting is,
  [docs/INSTALL.md](docs/INSTALL.md) covers installing, updating, checking a download and
  bringing your data from other apps, and [docs/PRIVACY.md](docs/PRIVACY.md) says which servers
  the app talks to and what it sends them.
- **Black and white.** FTATube no longer has an accent colour. The logo's gradient in Settings,
  the coral of switches, links and selected options, the Ask star's colours and the red watched
  line under thumbnails are now the text colour: white on black, near-black on the cream. A switch
  that is on is a white track with a black knob in the dark theme and a black track with a cream
  knob in the light one, and links are underlined. The logo keeps its colours.
- **Up next and Previous fixes.** A song you go back to after downloaded songs stood in for it
  now fills its Up next, Lyrics and Related tabs (they kept spinning), and Next and Previous from
  the notification, lock screen or widget work on it (they did nothing). On a song whose intro
  SponsorBlock skipped, Previous pressed within 5 seconds of the skip now goes to the song before,
  as it does at the start of a song, instead of starting the same song over.
- **Song covers on the lock screen.** For songs from YouTube Music and for downloaded songs, the
  lock screen player and the media notification show the song's cover (on Android 12 and later
  the player also takes its colours from it). It is YouTube Music's square album cover where there
  is one, else a download's saved picture or YouTube's thumbnail. The music widget shows the same
  cover. Videos keep the plain look.
- **Music playlists made just after an update stay music playlists.** Older versions stored a
  playlist made from a music video on YouTube as a music playlist, and a one-time step turns those
  into YouTube playlists. It could also catch a YouTube Music playlist made or synced in the first
  moments after the update; it now changes only playlists made before the updated app first
  started.
- **New name: FTATube (formerly StreamShield).** The launcher, Home's top bar, messages, the
  widget, the Recap picture and the browser extension (now FTATube Sync) use the new name. Only
  the name changed: the app updates over StreamShield and keeps your library, settings and sync,
  backups work as before, and downloads still go to the StreamShield folders.
- **Settings as a list of categories.** Settings opens on a short list that fits on one screen:
  Ad shield, Playback, Shorts & filters, Music & downloads, Sync, Backup & restore, Ask, General,
  About & updates and Diagnostics. Each row has a line saying how it is set (for example the ads
  blocked, or when sync last ran) and opens its own page; Back goes from the page to the list.
  While an update is offered, a line at the top says so with an Update button. Some settings
  moved: Show dislike count is in Playback, Synced lyrics in Music & downloads, Hide Shorts next to
  "Skip Shorts made with AI" in Shorts & filters, and one Import row in Backup & restore takes an
  FTATube backup or another app's file. The Downloads gear opens Music & downloads and the Ask
  sheet's key link opens Ask.
- **Downloaded songs stand in without losing your place.** When the connection drops and
  downloaded songs take over, YouTube Music's page now stays on the song it was playing. Before,
  it failed each song in turn and moved through its whole queue, so its song screen ended on
  another song paused at 0:00, and back online the first tap on Play did nothing. While downloads
  play, the downloads player now covers the song screen. Once the connection is back, Play or
  Next (in the mini-player, the downloads player, the notification or the widget) goes back to
  YouTube Music at once instead of waiting for the automatic return. After a switch caused by a
  weak signal, taps stay with the downloads until 5 minutes have passed, as the automatic return
  does. If the song you go back to does not start, downloads take over again. After an album or
  playlist, going back continues with the album's next song instead of YouTube Music's automix.
- **Songs keep their names; Back closes Up next first.** A song downloaded from Liked songs or a
  music playlist keeps YouTube Music's title and artist, and playing a download no longer renames
  the song or changes its length in your lists and History. On a song's screen, Back first closes
  the Up next / Lyrics / Related panel, and a song opened from the app always shows the player
  with its down arrow.
- **Music keeps playing while you search.** Opening a YouTube Music search result, an artist,
  album or playlist page while a song plays no longer pauses the song or hides its controls: the
  page opens inside YouTube Music, with its player bar at the bottom.
- **Fixes from testing.** The floating video card sideways shows the video itself and stays at most
  30 % of the screen high. A video or song that cannot load offline shows the app's own "No
  connection" notice with Retry, and loads by itself when you are back online. Deleting a finished
  download asks first, and deleting the one that is playing stops it. Live streams no longer get a
  resume point or show under Continue watching or Unwatched. Captions now stay off until you turn
  them on with the CC button (a "captions on" saved earlier on m.youtube is reset once; turn them on
  again if you rely on them). The History "Pause history" row switches from its words. Backup export,
  merge and restore show a banner with counts, with correct singular and plural.

- **Music playlists.** The Music tab has **Your playlists** (make one with "+"), a Liked songs
  screen and a playlist screen with Play, Shuffle, Download, Play next, Add to queue, Start radio,
  Rename, Delete and drag to reorder. Playlists play in YouTube Music's own queue (Up next, next and
  previous, shuffle, then Autoplay). YouTube's and YouTube Music's playlists are kept apart: the You
  tab shows only YouTube's. YouTube Music's sign-in-only Report item and Up next "Save" chip are gone;
  Save to playlist opens the app's own sheet. Song menus in Quick picks and Liked songs get Play next,
  Add to queue and Save to playlist.
- **The notification shows where the song is.** The media notification and lock screen showed the
  time since the last update (3:28 showed as 0:50); they now show the real position and speed, and
  you can drag the bar to seek from the notification.
- **Like songs.** YouTube Music's phone page has no thumbs, so the song screen now has one at the
  end of the title row (filled when liked). The Music tab has a **Liked songs** shelf after Quick
  picks (up to 100, newest first); Quick picks songs have Add / Remove from liked songs; the
  downloads player has a Like button. YouTube Music's own "Add to liked songs", which only asked
  you to sign in, is gone. Liked songs also shape Quick picks.
- **Swipe down to close the song screen.** On YouTube Music's song screen, drag down (past about
  140 dp, or flick) and it minimizes like its down arrow, following your finger's speed.
- **Settings: Hidden channels moved to Filters.** The empty "Recommendations" card is gone; "Hidden
  from recommendations / Show again" is now in Filters.
- **ListenBrainz removed.** ListenBrainz scrobbling, briefly in test build 51, was removed again
  (it needs an account token, and ListenBrainz shows listening histories to everyone). On a phone
  that had it, its token, the listens not sent yet and its settings are deleted at the next start.
- **Music tab download names.** Songs downloaded in the Music tab (YouTube Music's page in the
  player, Quick picks) keep the title and artist YouTube Music shows, instead of YouTube's
  "Artist - Song (Official Video)" by the uploader. Tapping Download again in the Music tab on a
  song downloaded earlier gives it YouTube Music's names in Downloads, without downloading it again.
- **Joining through a post box that cannot be reached.** Joining with a code that names a post box
  this phone or computer cannot open (an emulator's or another computer's local test post box)
  now ends within 15-20 seconds with "Could not reach the post box at <address>…" instead of
  waiting, and changes nothing; Join works once the address answers.
- **Music tab: YouTube Music's down arrow.** On a song, the arrow now does what Back does: back to
  the YouTube Music page the song was opened from, or the music home with the song in the
  mini-player (it showed a second music home before). Also: the video no longer stays smaller than
  its slot after the PiP window was closed.
- **Music tab search history.** The Music tab's search now shows your recent music searches (its
  own list, newest 8 shown, each with an X), kept on this phone and apart from Home's YouTube
  searches; music searches no longer go into Home's synced search history. Tapping an artist or
  going Back does not add to it. You > History > Search history > Clear empties both lists.
  Imported Takeout files no longer put YouTube Music searches into Home's searches.
- **Music widget.** A home-screen widget for songs (YouTube Music and downloads): cover, title,
  artist, previous / play-pause / next, as a 4x1 strip or a 4x2 card, light and dark. It changes
  only when the song or its state does. After the app was swiped away, Play opens the app and plays
  the last song (on Android 14 and later, the first tap after Android itself ended the app may only
  switch the widget to its "app closed" look).
- **Music Recap.** The chart icon in the Music tab opens your month or year in music, counted from
  this phone's plays: minutes, plays, top 5 songs and artists, and your biggest day. A card shows
  in the first 7 days of the next month (the year's card in the first week of January, then
  December's). Share a story picture (1080x1920) or save it to Pictures. Nothing leaves the phone.
- **Synced lyrics.** A Lyrics button on songs playing in YouTube Music and on downloaded songs
  opens the app's own lyrics sheet. The line being sung is bright and the list follows the song;
  tap a line to play from there. Lyrics come from LRCLIB, else from YouTube Music; downloaded
  songs keep theirs for playing offline. Settings → Playback → Synced lyrics (on by default);
  lyrics are looked up only when you open the sheet and once when a song finishes downloading.
- **Dislike counts (optional, off by default).** Return YouTube Dislike's estimate shows next to
  Dislike on a video's page and under it in the Shorts tab; only the video's ID is sent, never
  your votes (Settings → Ad shield → Show dislike count). Video pages then also show YouTube's
  own like count next to Like when there is room (the dislike count comes first; nothing more is
  sent anywhere).
- **Subscriptions keep refreshing while YouTube's feeds are down.** YouTube's feed server answered
  "unavailable" for every channel for about a week (it answered again on 25 Dec 2026). The
  Subscriptions tab then reads each channel's upload list from YouTube itself (up to 40 channels
  per pull-down, and by itself at most every 3 hours; Home's pull-down follows the same limit)
  and says so ("YouTube's feeds are down; N channels read from their pages", or "No connection:
  showing saved videos"). New upload alerts check on Wi-Fi only and read "<Channel> uploaded:
  <Title>", as YouTube's do. NewPipe subscriptions saved as `/user/` or `/@` addresses are now
  looked up and imported, and subscribing from a search result card no longer stores the handle
  and subscriber count in the channel's name.
- **Continue where you stopped on your other device.** With sync on, a video you left part way on
  another phone or computer in the last hour shows as a card at the top of Home and You (and on
  the extension's library Home and in its popup): "Continue <title>", where you stopped and on
  which device. It never offers a Short, and a video you watched to the end before and have now
  stopped part way on another device is offered (it judges "finished" by where you left it, not
  by the furthest point ever reached). Continue opens it from there, also when that video is
  already loaded on the phone (it jumps to the card's time; only a time you asked for, a card or a
  link that names one, moves a video that is showing; History and Continue watching rows keep
  their place, and nothing moves on its own); ✕ hides it, along with older
  videos from that hour. Settings → Sync → Continue from other devices turns it off. No notification. A video
  paused while StreamShield is in the background is sent to your other devices at once (not songs
  or finished videos, so listening in the background costs no extra sync).
- **Import from other apps.** Settings → Backup & restore → Import reads Google Takeout (the zip
  as downloaded, in any language), NewPipe, Tubular, PipePipe, LibreTube and FreeTube: history,
  subscriptions and playlists. A summary shows what was found before anything changes. The import
  only adds, and importing the same file again changes nothing. Videos without a viewing time go
  to the bottom of History. Titles a file lacks are looked up on Wi-Fi after the import (at most
  500). Imported history last watched more than 90 days before the import stays on the phone that
  imported it, with sync on or off (in its History, resume, recommendations and backups): other
  devices get the last 90 days, so a big Google Takeout works with sync on and a phone with a big
  imported history can start or join sync. The import says "History older than 90 days stays on
  this phone (N videos): other devices get the last 90 days."; Settings → Sync → Devices counts
  them, and Clear history on any device removes them too (a clear made before you imported does
  not). Watching one again makes it ordinary. NewPipe channels saved by name are looked up. It
  replaces "Import YouTube
  history". New: **Export subscriptions for NewPipe**. Backups are written as they go, so a large
  library no longer needs a lot of memory.
- **A better Subscriptions tab.** YouTube's chips (All, Today, Videos, Shorts while Hide Shorts is
  off, Live, Unwatched, Continue watching); videos reach back months instead of being crowded out
  by Shorts; started videos show a red bar. A channel that no longer exists on YouTube is marked
  Unavailable, with an offer to unsubscribe (never done for you). Optional **new upload alerts**
  for starred channels (Settings → Subscriptions, off by default): checked about every hour;
  Shorts and videos you have opened are skipped, and more than three at once become one summary.
- **SponsorBlock, your way.** Choose Skip, Button or Off for each kind of part (sponsors,
  self-promotion, subscribe reminders, intros, end cards, previews, the non-music part of music
  videos, tangents); coloured marks on the seek bar; Undo after a skip. Lookups no longer tell
  SponsorBlock which video you watch. Songs in the Music tab are covered too.
- **Block channels and word filters** (Settings → Filters). "Block channel" in a video's ⋮ menu
  hides that channel's videos from Home, Subscriptions, Music's picks, search, channel pages, the
  videos under a video and the Shorts tab (for a channel you subscribe to, the app offers to
  unsubscribe too); word filters hide videos whose title has a word or phrase. Optional "Skip
  Shorts made with AI" in the Shorts tab. Kept on this phone and in backup files.
- **A play queue,** as in the YouTube app: Play next and Add to queue in a video's ⋮ menu.
  Queued videos play before YouTube's autoplay, also with the screen off and from the lock
  screen's Next; "Queue · N" under the video lists them (play now, move, remove, clear).
- **Video quality per network:** Settings → Playback → Playback quality has one choice for Wi-Fi
  and one for mobile data (Auto until you pick one). While only the sound plays, videos drop to
  the lowest quality to save data and battery, and the picture comes back when you look again.
  On a slow connection YouTube is left to lower it, so playback doesn't stall. Songs are not
  changed.
- **Sync without the camera.** Settings → Sync has **Paste a code** next to every scan, and
  **Copy code** under the Add a device code. A pasted code asks first, naming the post box,
  before it joins a library or sends your library's key; a copied code is hidden from Android's
  clipboard preview and taken off the clipboard when the code hides.
- **Numbered releases, and Test builds for every change.** The app updates to numbered releases;
  **Settings → App → Test builds** gets every change as soon as it is made (it may be less
  stable). An update never installs an older version: turning Test builds off keeps your build
  until a newer release is out. Diagnostics' Copy says which you get.
- **Sync's QR scanner is open source** (ZXing) instead of Google's. Android asks for the camera
  the first time you scan; the app is about 130 KB smaller.
- **Diagnostics times the first video after opening the app** too, and shows new "Tap to
  playing" and "Tap to first frame" lines for every video opened from the app. The first video's
  picture also replaces the placeholder as soon as it is drawn.
- **Every download asks for its quality.** The "Remember my choice" box and Settings' "Video
  quality", "Song quality" and "Download folders" rows are gone; a quality remembered before is
  forgotten. Downloads are found in the Downloads screen (You tab).
- **Shorts count half in For you.** Liking or disliking a Short (in the Shorts tab or on a Shorts
  page) moves Home's For you half as much as a normal video's like or dislike. The library
  remembers which videos are Shorts; backups and library sync carry it. The library database
  moves to version 7 by itself on the first start (nothing is lost).
- **Shorts tab.** With Hide Shorts turned off, a Shorts tab in the middle of the bar plays
  Shorts one after another, starting with your subscriptions' new ones. Like and Dislike are
  saved in the app, Subscribe and Share work, and Save to playlist uses your playlists. A video
  or song pauses while you watch Shorts, and Shorts pause when you leave the tab or the app.
  Shorts links, Shorts in your subscriptions and Shorts under videos open there. Subscribe on a
  Short now always names the right channel.
- **Fixed: a blank video page after the connection dropped at the tap.** Tapping a video (or a
  song in the Music tab) just as Wi-Fi or mobile data dropped could leave the player page empty,
  or playing sound with nothing on screen, until another video was opened. The video now loads
  as soon as the connection is back. A song whose first request fails during a network change
  starts from YouTube Music's own retry instead of a reload, a slow but working connection is
  no longer cut off and reloaded, and tapping the same video again while it loads keeps this
  safety net.
- **A pick you opened no longer counts as skipped** in the next Home or Quick picks list (coming
  back to Home after a video reported it as passed over again). For you videos opened from a
  topic chip now count as For you openings, as they already did from Recent and New to you.
- **For you and Quick picks learn from fairer signals.** Picks are chosen the same way; what the
  learning counts as a good or bad pick is corrected:
  - a tap counts only for the list (and page) it was made in; taps in New releases, Forgotten
    favorites or Speed dial no longer count as Quick picks;
  - a call, another app's sound, a stall or a video that never started no longer counts as
    "left at once"; skipping from the lock screen still does;
  - "Not interested" and dislikes count only within a day of the pick being shown, once, and
    "Don't recommend channel" now counts too;
  - likes count only when given within a day of the pick being shown;
  - playing a pick on your other devices counts.

  Learning takes about half the time and a quarter of the memory (measured on a computer), a
  failed update keeps the last thing learned, the recommendation logs stay under 4 MB each, and
  the saved lists are written only when they change. The library database moves to version 6 by
  itself on the first start (nothing is lost).
- **Hide Shorts** (Settings → Playback, on by default): no Shorts in search, on channels (no
  Shorts tab), under videos or in the Subscriptions tab. A Shorts link you open still plays.
  Home's lists never show Shorts, as before, whatever the setting.
- **Original audio and titles** (Settings → Playback, on by default): videos play their own
  sound rather than a dub or an AI voice, even after a dub was chosen once, and show their own
  titles rather than YouTube's translation. Titles in lists are looked up only after a
  translated title has been seen under a video, so phones that never see translations make no
  extra requests. While it is on, YouTube's audio-track menu offers only the original; turn it
  off to choose a dub.
- **"Confirm you're not a bot", explained.** When YouTube refuses a video with its bot check,
  the app says what that means and what usually helps (turn off a VPN or proxy, switch between
  Wi-Fi and mobile data, wait a few minutes), with Retry and Close. Settings → Diagnostics counts
  these checks.
- **Reporting a problem is easier.** Settings → Diagnostics → Copy now starts with the app's
  version and commit, the phone, Android and WebView versions, where the app was installed from
  and whether it carries the official signing key (never a key, secret or post box address).
  Settings → App shows the version and commit. If the app stopped unexpectedly, the You tab says
  so the next time, with **Copy report** (the crash details, kept only on the phone, at most the
  last 3) and **Report on GitHub**, which opens the issue forms without sending anything.
- **Notices about known problems.** When a build has a known problem, a short notice can appear
  on the You tab and in Settings (dismissed once read); it is read with the daily update check
  from `notice.json` in this repository.
- **Updates only for the official build.** The in-app update is offered only to copies signed
  with the published key, and the downloaded file's signer is checked before it is installed;
  copies built elsewhere are told to update the way they were installed. The release page lists
  the key's fingerprint, and README → "Verify your download" says how to check it.
- **The browser extension** shows its build number and commit (About this build) with a Copy
  diagnostics button, and the same notices.
- **GitHub:** the page-script tests run on every build before it is published, the build stops if
  it was not signed with the official key, and new issues use short forms (bug report, feature
  request).

- **StreamShield Sync, a browser extension** for Chrome, Brave, Edge (and other Chromium
  browsers) and Firefox: desktop YouTube with the phone's library. Videos continue where you
  stopped on any device, what you watch joins the history, and when nobody is signed in to
  YouTube its own Subscribe and Like buttons save to the library instead of asking you to sign
  in. It has its own pages for history, Watch later, likes, playlists and subscriptions (with
  their new uploads). To join, the computer shows a code that the phone scans (or another
  browser pastes), and both show the same six digits before it joins.
- **Sync your library across your devices** (Settings → Sync, off until you start it): history and
  where you stopped, subscriptions, likes, Watch later, playlists, "Not interested" and searches,
  on every phone and computer that joins. Still no StreamShield account and no StreamShield
  server: your devices sync through a small **post box in your own free Cloudflare account**.
  On the first phone, **This is my first device** sets it up for you in about 5 minutes: sign up
  or in on Cloudflare's page, tap Create Token and Copy, come back and tap **Paste the key**
  (the app then forgets the key). Other phones tap **I already sync on another device** and scan
  the code a syncing phone shows under **Add a device**; a computer enters the post box address
  once and shows a code that the phone scans, and both show the same six digits so you can check
  it is your computer that joins. Everything is encrypted on your devices before it goes to the
  post box, which cannot read it. It syncs when the app opens or closes, shortly after a change,
  and about hourly in the background. Joining never removes anything from the library you join;
  a phone that joins brings its own history along. Step by step: [docs/SYNC.md](docs/SYNC.md).
- **A gold dot on You** when a newer version is waiting (it goes with the update card).
- **Update from inside the app.** Once a day the app looks for a newer version on GitHub (Settings
  → App → Check for updates, on by default); the You tab then shows **Update available**, and
  **Update** downloads it, checks it and installs it (the first time, Android asks to allow
  StreamShield to install apps). GitHub no longer makes a new build when only documents change.

- **Upright full screen stays.** Swiping down below a video went full screen for a moment and
  slid back (the newer Android WebView refused the request the way the app made it); it now
  stays, at any time after the video starts.
- **Speed no longer sticks at 2x.** Pressing and holding on the video (YouTube's 2x) and then
  swiping down left the video at 2x, and the app then kept 2x for every video. The speed now goes
  back, and the hold no longer changes the app's speed.

- **Ask answers in your language.** On YouTube's auto-dubbed videos Ask read a dub's captions
  (Arabic, say) and wrote its suggested questions, and sometimes its answers, in that language.
  It now reads the original sound's captions and always writes in the language chosen in
  Settings → Ask → Language (English unless you change it); to get another, ask for it in the
  chat. *Italic* words in answers show in italics instead of with stars.
- **The Library tab is now "You"**, as in the YouTube app, with a person-in-a-circle icon;
  Settings is the gear at its top right. The Settings button under videos is gone (the bar keeps
  Minimize, Save, Download and the speed).
- **Settings, tidied.** Every option lines up on one text column with YouTube-sized text, the
  descriptions are short (longer explanations behind "Learn more"), switches turn from anywhere
  on their row, Theme has its own icon, and the technical Diagnostics are folded at the bottom
  (with the recommendation numbers and a Copy button). The "Started in…" note under videos is
  now off unless you turn it on.
- **Choose when "Still watching?" asks**: Off, 30 min, 45 min, 1 hr, 1 hr 30 min or 2 hr (it was
  on/off at 45 min, which stays the starting choice).
- **A catchier Ask button**: the ✦ under videos is in the logo's colours on a soft circle, with a
  short twinkle once per video (none when Android's animations are off) and press feedback. The
  Ask panel and Settings use the same ✦.
- **Softer dislikes.** A thumbs-down or "Not interested" now lowers that channel a little (fading
  over about 3 months) instead of burying it; a channel or artist stops being suggested only
  after two dislikes. Settings → Diagnostics shows how many channels (in Music, artists) dislikes
  lowered or left out at the last update. The titles and channel names of what Home and Quick
  picks show are now also kept on the phone (90 days, not in backups, deleted with the watch
  history), so later improvements can be tested on them; nothing uses them yet.
- **Ask about this video (optional).** As YouTube's Premium "Ask": a ✦ button under videos opens
  a panel that summarizes the video, quizzes you, makes flashcards or answers anything you ask,
  with times you can tap to jump there and follow-up questions. It uses Google's Gemini with your
  own free key (Settings → Ask, off by default; the button is not there while it is off).
  The key stays on the phone and out of backups. Google's keys now start with "AQ." (not "AIza");
  one made a moment ago is given up to a minute to start working before the app calls it wrong.
  The model is chosen automatically: once a week the app reads Google's public price list and
  uses the strongest model your key gets for free, so new free models are used without an app
  update; it notices which ones are often busy or use many more tokens and moves them down.
  When Google says a model is too busy, which happens often on the free tier, the app quietly
  asks the next one; answers no longer stop mid-sentence, and times in them can always be tapped.
  Videos without captions are answered faster (Gemini looks at fewer frames of long videos).
  Fixed: reading a video's captions for Ask could switch captions on for all your videos, and
  then Ask could no longer read them (it watched the whole video instead, which was slow).
  Settings → Diagnostics shows how the last answers went.
- **Songs switch without reloading YouTube Music.** A song tapped while YouTube Music is open now
  opens inside it, as its own links do, instead of reloading the whole site: it plays after about
  1.2 s instead of 2.3 s on Wi-Fi, with fewer steps to fail on a weak connection. A song that
  YouTube Music loaded but never started (seen on a very slow connection) is now started.
- **Songs and videos start when the network hops.** A song opened just as Wi-Fi dropped (leaving
  home, the phone moving to mobile data) left YouTube Music's page on "Webpage not available"
  and never played; YouTube's own apps simply try again. The app now loads the page again as
  soon as the connection works (and after 1, 2, 4 ... 30 s, for up to 2 minutes): measured, such
  a song now plays in 3.5-5.4 s instead of never.
- **No more "Confirm Navigation" dialog stopping a song.** YouTube Music's page sometimes asked
  whether to leave it when another song was opened ("Changes you made may not be saved"); the
  song then waited for an answer, unseen if the app was in the background. The app now always
  moves on.
- **Downloaded songs no longer go silent after taking over.** When a YouTube Music song stopped
  loading in the background and downloaded songs took over, the YouTube Music page could start
  again and take the sound, leaving both silent; Play in the app then started a downloaded
  song. The page now stays silent while downloaded songs play (a tap on it, or opening something,
  still hands back to YouTube Music). The note says "YouTube Music stopped loading" rather than
  "No connection" when the phone is online, and Settings → Diagnostics shows if downloaded songs
  were stopped by another player.
- **Settings in the logo's gradient.** Headings, counters, icons, switches, buttons and the
  selected options run from the logo's gold to its orchid, as the logo does (the switches
  elsewhere too).
- **Colours from the new logo.** Settings and the app's accents (switches, headings, links,
  progress) use the logo's coral, with its orchid, gold, peach and pink for the counters and
  icons, instead of the first logo's orange-red, cyan and green; deeper shades of the same
  colours on the light theme so text stays easy to read.
- **Closer to the YouTube and YouTube Music apps, measured side by side.** Home and
  Subscriptions cards space their text as YouTube does (regular-weight titles, more room under
  each video); the "more" button is three dots side by side; the You tab's cards and playlists use
  YouTube's larger titles, its sections have YouTube's headings and "History ›" opens the full
  history; small thumbnails and all menus from the bottom have YouTube's corners. The Music tab's
  chips, song rows (bigger pictures, taller rows), song columns and shelf titles now have
  YouTube Music's sizes.
- **No freeze when the app closes.** Saving the "ads blocked" counters as the app closed held
  up the screen until the write finished (once long enough for Android's "isn't responding",
  after an app update); it now happens in the background, and a save cut off halfway can no
  longer count the same blocks twice.
- **Swipe below the video works the first time, and moves smoothly.** On the phone the first
  swipe after opening the app did nothing (the page is not always allowed to go full screen from
  a swipe); the app now takes the swipe itself. The video follows the finger down onto black,
  settles in the middle at the finger's speed, and full screen takes over without a flash;
  leaving full screen slides it back up the same way, without the jump at the start.
- **No "Pop out" button under the video.** It did what going Home does (the video carries on in
  a small window, with "Picture-in-picture" on in Settings, as it is by default), and the YouTube
  app has no such button. The downloads player keeps its own (Home does not pop out a
  downloaded video).
- **Swipe down below the video for full screen, upright, as in the YouTube app.** The video
  then plays in the middle of a black screen with YouTube's full-screen controls; swiping down
  on the video leaves full screen (also the sideways full screen from YouTube's button). A swipe
  down on the video itself still makes it small. Full screen is pure black around the video
  (YouTube's coloured glow is hidden there).
- **Recommendations, part 3: learning from you.** Home and Quick picks now learn, on the phone,
  which kinds of picks you actually open and watch (or listen to) most of the way, and which you
  skip, leave at once or mark "Not interested", and weigh their reasons accordingly. Until about
  30 picks can be judged they follow the agreed rule exactly, and they move away from it only as
  your own choices show; each new list tries a little (picks the app is unsure about get a
  chance now and then). Settings → Diagnostics shows, for each list, the last week (shown,
  opened, watched most of the way, from channels new to you, left at once, share of your
  watching that started there) and what it has learned from.
- **Recommendations, part 2: finding new things that fit.** Home now also follows "neighbour"
  channels (channels YouTube keeps relating to what you watch but you have never watched) and
  searches this week's videos for your two strongest topics; the Music tab reads each favourite
  song's "Related" page on YouTube Music ("You might also like", "Similar artists") and follows
  similar artists' new songs. Relevance is now worked out over the whole web of what YouTube
  relates (a video several of your favourites lead to, even indirectly, ranks higher), your
  favourites are grouped into interests that share the list fairly, and 1 in 4 places go to
  channels or artists new to you. What you watched this week counts more than older things. A
  video opened and left within seconds is not suggested again and lowers its channel a little.
  After you have watched something, Home and Quick picks are rebuilt the next time they show
  (if the list is older than 45 minutes).
- **Recommendations, part 1: more to choose from, and fixes.** YouTube's related videos are now
  fetched with the small request YouTube's own mobile site makes (about a third of the data,
  one request instead of five), and every video you watch hands its related list over for free,
  so Home's For you starts from about twice as many lists for less data. The Music tab uses
  YouTube Music's own radio for a song (50 songs) instead of YouTube's general related list.
  Quick picks shows 32 songs and 20 more each time it is swiped to the end (it stopped at 20).
  Home's ⋮ has "Don't recommend channel" (Settings → Recommendations can show such channels
  again). "Not interested" now also lowers that channel or artist a little, as its message
  says. "Watched" counts the time actually played, so skipping to the end no longer counts as
  watching. A new listener gets Quick picks at once, from YouTube Music's own suggestions. What
  the lists show and what is opened from them is now kept on the phone, to learn from later.
- **The Music tab's compass opens Explore, as in the YouTube Music app.** It used to open the
  whole YouTube Music website (its own buttons and prompts; it also replaced a video that was
  loaded). Explore has New releases, Charts, Moods & genres and Podcasts, then YouTube Music's
  Explore shelves (new albums and singles, moods and genres, popular episodes, trending, new music
  videos). Each opens its page in the app (charts numbered, artists round), a shelf's ">" opens
  its full list, and albums, playlists and songs open in YouTube Music as on the music home. Back
  steps back; the Music tab returns to the music home.
- **After picture-in-picture, the video's controls no longer show "paused" while it plays.**
  YouTube's player paused itself about four times a second in the PiP window (it keeps
  background play for Premium); the app refused each pause, so the video played on, but YouTube
  then believed it was paused: after PiP and a locked screen, a tap on the expanded video showed
  the play button. Videos are now marked as allowed to play in the background, so YouTube does
  not pause them at all (also less work while in PiP). Closing the PiP window now pauses through
  the app itself; on Android 17 the app's own pause never ran and YouTube's pause had done it.
- **GitHub's download is the optimized build.** The automatic build (`build-apk.yml`) makes the
  `fast` build (R8; started in 0.7–1.0 s instead of 1.3–1.5 s and used ~165 MB instead of ~270 MB
  with a video playing, on the emulator) instead of the debug build. Same signing key, so it
  installs over earlier GitHub builds; the artifact is now named `StreamShield-apk`.
- **A playing song's mini-player shows its square cover** (48 dp), as in YouTube Music, instead of
  a wide video picture.
- **The You tab's playlists are a row of cards**, as in the YouTube app (the first video's
  picture under a "stack" edge, or a dark tile with the Watch later or Like icon and the count).
- **Closing the mini-player stops everything**, as in the YouTube app: the playback notification
  goes and YouTube's page is no longer kept running in the background for the closed video
  (emulator, app in the background afterwards: 6.7% of a core before, 1.2% now).
- **Less work in the background.** The page script no longer tidies a YouTube page that is under
  the app's tabs or in picture-in-picture (it tidies it as soon as it shows again); a playing
  download reports its position every 10 s instead of every second while the app is hidden;
  download progress is saved every 2 s instead of every 0.75 s; the start-up check after a video
  page loads polls 4 times a second instead of 10 and not while hidden; prefetched pictures are
  no longer decoded at full size; Settings-only numbers (blocked requests, diagnostics) no longer
  redraw the whole app when they change; each playback report is parsed once instead of twice;
  and a song or video playing under the app's tabs no longer has its hidden page redrawn about 25
  times a second (emulator, a YouTube Music song while Home shows: 5% of a core instead of 37%).
- **Music tab closer to YouTube Music:** its chips stay pinned at the top while the page scrolls,
  and the "A video is playing…" note under the title is gone.
- **Tidier pages:** Subscriptions no longer shows a "Long-press a channel to star it" hint (the
  star is still in the long-press menu), and the "Choices for families" promo under children's
  videos is hidden like the YouTube Kids one.
- **⋮ menus are sheets from the bottom, as in the YouTube app.** On a video card they offer Save
  to Watch later (or remove it), Save to playlist (with "New playlist"), Download video and
  Share for that video, above the card's own entries ("Not interested"). The Subscriptions tab
  shows full-width cards like Home's (it had small rows).
- **Theme setting: Match device (the default), Light or Dark.** The app used to be dark unless
  switched off. YouTube's pages in the app follow it too (a video already open keeps its colours
  until the next one). The light theme is a very faint cream (`#FCFAF4`) with greys darkened
  from it as YouTube's are from white (it was bluish, with pink bars); YouTube's light pages in
  the app get the same cream. Dark is always pure black (the separate "Pure black" switch is
  gone), YouTube's dark pages too. The pull-to-refresh circle is a neutral spinner on a grey disc
  (dark in the light theme, light in the dark one), as in the YouTube app (it was a coral ring), on the app's lists and YouTube's pages alike; on
  Home it comes out from under the title bar and chips.
- **New logo** ("Sonic Flow, Solar Flare": a gradient play symbol between sound bars on a
  near-black square) for the app icon, the themed icon and the logo in the top bars, drawn as
  vectors from the SVG in `tools/icons`.
- **Search hides the bottom tabs** while it is open, as in the YouTube app; a minimized video
  stays above the keyboard.
- **Home's top bar slides away while you scroll down** and comes back as soon as you scroll up,
  title and chips together, as in the YouTube app (more room for the videos).
- **Channel pictures on the cards.** Home's cards and the Subscriptions row show a channel's real
  picture, as in the YouTube app, once the app has seen it in one of YouTube's lists (a video
  you watch and its related videos, search results and channel pages, For you's lists, the
  topic chips); until then, the coloured letter. The pictures come with what the app and
  YouTube's pages download anyway (saved in `channel_avatars.json`).
- **No "Try YouTube Kids" advert** under made-for-kids videos; their "Comments are turned off"
  note stays.
- **Lists keep your place.** Home, Music, Subscriptions and You used to jump back to the top
  after another tab, a video or a channel page; like the YouTube app they now stay where you
  were. Tapping the tab you are on takes its list back to the top.
- **Faster: videos open without reloading YouTube.** When a YouTube page is already loaded, a
  video tapped in the app's lists (or opened from a link) opens inside it, the way a related
  video does: it plays about 0.4 s sooner and its title shows about 1 s sooner (emulator: 0.7–1.0
  s and 0.85 s after the tap). Resume, Back and autoplay work as before; anything else still
  loads the page.
- **Live floating mini-player, like the YouTube app's.** A minimized video keeps playing in a
  small rounded card at the bottom right, over whatever tab is open: tap it to expand, pause or
  close it with its buttons or by swiping it away (down or sideways), or pull the video down and
  it shrinks into the card under your finger. Songs, downloads and Shorts keep the mini-player
  bar.
- **Pull the video down natively.** Dragging the video down to minimize is handled by the app
  itself, like in the YouTube app, instead of by the web page reporting the finger to the app:
  the page follows the finger directly (it used to trail it, more so while YouTube was busy).
  Taps, double-tap seeking, the seek bar and fullscreen are left to YouTube's player.
- **No black flash when a video opens.** The thumbnail placeholder now stays until the video's
  first frame is on screen (it used to go when playback was reported, a moment before the first
  frame), and it also covers reopening the same video after closing the mini-player, which
  showed about 1.5 s of black. Home's title reads "YouTube".
- **Looks and moves more like the YouTube app.** The video page shows the video at the very top
  (no website header above it) and no longer flashes "Tap to unmute". Minimising, the pull-down,
  opening the player and moving between pages use the YouTube app's timings (410 ms to the
  mini-player, only the rest of the way after a pull; 150 ms page fades with a slight zoom), and
  the video page fades as it slides down. The dark theme's greys are YouTube's neutral ones
  instead of navy, Android's standard font replaces the three bundled fonts, the bottom bar is
  56 dp like YouTube's instead of 80 dp, the mini-player is a floating card, and the status bar
  is black on a video page.
- **Faster: videos opened right after start.** The app now opens YouTube's connections from the
  empty player page as soon as it shows, so the first video does not wait 0.5–1 s for the secure
  connection. Emulator, a video opened ~4 s after start: YouTube's first answer after 0.08–0.15 s
  instead of 0.63–0.81 s, playing after 1.5 s instead of 2.0 s (medians of 4).
- **Less like a browser.** YouTube's pages no longer flash grey on a tap, select text or show a
  copy bar on long-press, drag links or show scrollbars, and Android's overscroll glow is gone.
  Search fields and the video description stay selectable.
- **Faster: an optimized build for the phone** (ROADMAP tier 1). The new `fast` build type is the
  debug build without debugging and with R8 code optimization, signed with the same key; it is
  what GitHub publishes (see above). Emulator: cold start 0.73–1.0 s instead of 1.3–1.5 s, memory
  with a video playing 164 MB instead of 273 MB, APK 4.5 MB instead of 26 MB, slightly fewer
  janky frames on the app's own lists. Downloads, smart downloads, For you, YouTube Music,
  backups, PiP and background autoplay were checked on it.
- **Fixed: a video opened from the app's lists played alone for ~5 s** (no controls, nothing
  under it, a tap paused it; HANDOFF 4.1). Found on the PC with the new diagnostics and a
  DevTools trace: YouTube's page scheduler finishes a loaded video page (controls, title, the list
  under the video) through idle callbacks with a 3 s timeout, and in the app's WebView a YouTube
  page whose loading spinner is turning never gets idle time, so two of those steps each waited
  the full 3 s. Not the ad shield (the same with Ad blocking off), not the network or the app's
  start-up work. `shield.js` now caps idle-callback timeouts at 200 ms (callbacks without a
  timeout are left alone). Emulator, video opened from History: title and list 2.2–3.3 s after
  the tap instead of 6.1–7.6 s; Settings → Diagnostics "Title / list under the video" 2.1 s
  instead of 7.6 s.
- **Docs for the next phase** (on a PC with Android Studio): `docs/HANDOFF.md` (status, signing
  keys and install channels, what is verified, open problems with what is known), `docs/ROADMAP.md`
  (four tiers towards the YouTube app's fluid feel, with risks and how to measure) and
  `docs/PC_SESSION_PROMPT.md` (the prompt to start Claude Code there; removed on 2026-12-22, once
  the PC was set up).
- **Diagnostics for slow video pages** (agreed: measure first). Reported: a video opened from the
  app's lists plays at the top for ~5 s with no controls and nothing under it (videos tapped
  inside the player page are fine). Settings → Diagnostics now shows, for a video page loaded
  from the app, when YouTube's scripts were ready (DOMContentLoaded), when its player controls
  were built and when the title / list under the video were drawn (from the page's start, like
  "Video data loaded" and "Playback started"), the time from the tap to the page's start, and how
  long the app had been open. The page script polls for these every 0.1 s for at most 30 s after
  a page load.
- **Fixed: YouTube's top-right ⋮ menu closed as soon as it opened** (channel, playlist, search and
  video pages). The menu has an "Open App" item, so the rule that closes YouTube's "use the app"
  prompts took the whole menu for one. The menu now stays, and its "Open App" item is a
  **Share** item (agreed): it opens Android's share sheet with the page's link in the normal form
  (www.youtube.com, e.g. `https://www.youtube.com/@veritasium`; only the video, playlist and
  search are kept, not start times or tracking parameters; `data/ShareLinkRule.kt`).
- **Search suggestions** while typing, as in the apps: Home's search shows YouTube's suggestions
  (its suggestion service, through NewPipe Extractor), the Music search YouTube Music's own
  (`music/get_search_suggestions`, signed out; YouTube's if that fails), under your matching
  recent searches; an arrow puts a suggestion in the field. Asked 200 ms after typing stops,
  kept for the session.
- **Faster first open:** YouTube Music's home shelves are kept on the phone (`ytm_home.json`) and
  shown at once on the next start, then refreshed; after each list refresh the first thumbnails of
  For you, Quick picks and YouTube Music's first shelves are downloaded into the image cache
  (12 each); 4 s after start, the empty player page loads a page without a video of the site used
  last (m.youtube.com/feed/library or music.youtube.com/library), so the first video or song
  opened finds the connection and the site's scripts ready.
- **Sleep protection** (`data/SleepRule.kt`, agreed): a sleep timer (15 / 30 / 45 / 60 min or the
  end of the current video / song) in the YouTube Music strip, the player's Speed sheet, the
  downloaded-song player and Settings, with the time left in the mini-player; and "Still
  watching?" (Settings → Playback; 45 min unless you choose another time, see above): after that
  much playback without a touch or key in the app (media buttons count), the app asks and pauses
  if nobody answers within a minute.
- **Videos continue where you stopped, wherever you open them** (`data/ResumeRule.kt`, agreed
  rule), as in the YouTube app: from search results, Home and its chips, Subs, channel and
  playlist pages, shared links, and related videos tapped in the player page, not only from
  History. A video resumes if you watched at least 10 s and stopped before 90 % and more than
  10 s before its end; music, Shorts and live streams start from the beginning, and links that
  name a time keep it. Autoplay, mixes and playlists moving on (and the player's next button)
  start at 0:00. The app adds YouTube's `t=` to the links it opens; in the player page,
  shield.js notes the tapped video link and asks the app (`resumeAt`) once the URL changes to
  it, then seeks when that video has loaded.
- **Home's chip row like the YouTube app** (`recommend/HomeChipRule.kt`, agreed rule): the 4
  tabs became a scrolling row of chips with an Explore button: All (For you) · Subs · YouTube's
  topic pages you watch most · your topics · the other topic pages · Recently uploaded · Watched
  · New to you. Topic pages are YouTube's own Music, Gaming, Live, News and Podcasts pages (plus
  Sports and Learning when you watch those categories), loaded signed out like its website does
  (`recommend/YouTubeDestinations.kt`; checked 3 Nov 2026), with YouTube's search as a fallback.
  Your topics come from the keywords creators give the videos you watch (at least 3 videos from
  2 channels; recent ones count more) and your recent short searches; a topic shows For you
  videos about it and YouTube's results for it. Watched lists videos you finished or played
  twice. Explore lists the topic pages (shown in the app) and Movies & TV and Charts
  (on YouTube). shield.js reports a playing video's category and keywords once
  (`onVideoTopics`, kept in `home_topics.json`, cleared with the watch history; nothing is
  recorded while history is paused).
- **No connection: downloaded songs play instead** (`offline/FallbackRule.kt`, agreed rule). On
  YouTube Music, when a song ends and Android reports no working internet (after 1.5 s), when the
  next song has not started after 10 s, or when a song waits for data for 10 s (5 s without
  internet), the app plays downloaded songs: first the songs of YouTube Music's queue that are
  here (in its order), then songs YouTube lists with the current one, songs by the same artist,
  then smart downloads by rank and the other song downloads (songs played in the last 2 hours
  left out, except queue songs). A song cut off while waiting for data continues from where it
  was if it is here. At most one switch per song; never after you paused, and not for a song
  paused in the middle (a call). Once the connection has worked for 20 s (5 min if it switched
  while Android still reported a connection), the downloaded song finishes and YouTube Music
  continues its queue after the last of its songs that played. The notification stays in the
  foreground through both switches.
- **Keep next songs ready** (up-next cache, `offline/UpNextCache.kt`, on by default in Settings →
  Downloads): while YouTube Music plays, its next 4 songs are downloaded one at a time (audio,
  normal quality, also on mobile data) into the app's cache, separate from smart downloads and
  not listed under Downloads. Kept: the song playing, the next 4 and the last 2 played; at most
  60 MB; nothing fetched with less than 1 GB free; songs already downloaded are not fetched
  again. Emptied when the app is swiped away and when it starts. Settings → Diagnostics shows the
  cache and the last switch.
- **Home like the YouTube app:** a top bar with search (a full-screen search with recent
  searches), tabs Home · Subs · Recently uploaded · New to you that swipe, and full-width video
  cards (720p thumbnail, channel letter, title, "channel · views · age", menu). Home is For you;
  Subs the subscriptions' uploads; Recently uploaded For you and subscription videos of the last
  7 days, newest first; New to you For you without channels already watched or subscribed.
  Continue watching moved to the You tab (Recently watched was already there as History).
- **Music tab home like the YouTube Music app:** it opens on the app's own screen: a top bar with
  search and YouTube Music, YouTube Music's mood chips, then the app's shelves from the songs
  played here (Speed dial: 3 x 3 tiles of top songs and artists; Quick picks: the music For you;
  Mixed for you: radios of top songs; Forgotten favorites; New releases from your artists) and
  below them YouTube Music's own home shelves (signed out, loaded like its website does, more as
  you scroll; `recommend/YouTubeMusicHome.kt`). A chip shows YouTube Music's home for that mood.
  A song plays in YouTube Music, whose radio continues after it; Back, or tapping the tab,
  returns to the music home with the song in the mini-player. Opening the tab no longer loads
  YouTube Music by itself (it replaced a paused video). A search opens YouTube Music's search
  page, and a playing song goes on.
- **Music → For you** (`recommend/MusicForYouRule.kt`, agreed rule, version 1): built like
  Home's from the songs played in the app (play count counts), from YouTube Music's "Up next" for
  those songs (kept from the page, no extra requests), YouTube's related lists (up to 4 per
  refresh) and new uploads of the 5 artists played most (RSS). Weighted random mix, a new one on
  each pull-down, songs scrolled past without playing fade out, at most 2 per artist in any 20.
  Songs played in the last 14 days are left out (they are in Speed dial). The music home shows
  the first 20 as Quick picks.
- **YouTube Music "use the app" prompts:** more wordings are closed ("Open App", "Get the app",
  "Open YouTube Music", dialogs whose text is about the app) with their own Not now / No thanks /
  Close; while the app is hidden they are closed too if one could hold playback (autoplay just
  moved on, or the page paused the song).
- Tests: 203 unit tests (every agreed rule, the database migrations and the new Settings / You
  screens) and 325 shield.js tests; GitHub runs the unit tests on every change.

Merged from [somak135/StreamShieldv2](https://github.com/somak135/StreamShieldv2) (commit `c6f91f2`).

- **Like / Dislike:** YouTube's own buttons under a video work without an account. A like adds the video to Library → Liked videos; a dislike removes it
  from For you and lowers its channel there. Tapping again undoes it, and one replaces the other.
  The buttons show the app's state; comments' Like buttons stay YouTube's.
- **Home → For you, version 2** (`recommend/ForYouRule.kt`, reviewed rule):
  - more sources: related videos of a rotating sample of up to 30 seed videos (recent watches
    count double), related videos of the best related videos, recent uploads of channels you
    watch often without a subscription (RSS) and results of your 2 most recent searches;
  - fresh subscription uploads (48 h) come first, then a random order weighted by score, every
    third video a subscription upload, at most 2 per channel in any 20;
  - each pull-down draws a new mix; videos that were on screen without being opened score lower
    in the next lists (for 3 days);
  - Home shows 30 videos, 20 more as you scroll, and fetches a few more lists at the end;
  - each refresh fetches only a few lists from YouTube; lists are cached a day and used for a
    week.
- Home: "Recently watched" now comes before For you, which grows as you scroll.
- The hidden player page no longer loads YouTube's home page at start, where YouTube played a
  feed preview in the background (heard as audio once muted starts were unmuted). It stays empty
  until the first video or YouTube Music, and the page script never unmutes outside a watch page.
- The cover shown while a video opens (thumbnail and title) goes away about 1 s after the new
  page is there instead of waiting for playback (it could stay up to 8 s on a phone; now at most
  5 s).
- Tests: shield.js tests for Like / Dislike and feed previews; `ForYouRuleTest` rewritten for the
  new rule.

## 1.0.1 (2026-10-28)

- Ad blocking: if YouTube re-created its player while an ad was showing, the ad skipper kept
  running and skipped and muted the following videos; it now restores sound and speed and stops.
- Autoplay with the screen off: only the first song or video change worked. After it, the
  notification service left the foreground at the next change, Android did not let it return
  while the screen was off, and playback stopped until the screen was turned on (most visible in
  YouTube Music). Every change now keeps the service in the foreground.
- Autoplay: a pause from the notification or lock screen after a video ended on screen no longer
  lets the app open the next video a few seconds later.
- Library and downloads: subscriptions no longer refresh in full on every start when one channel's
  feed keeps failing; backup and Takeout imports run in one transaction (all or nothing, faster);
  backups include "Show start time"; a download deleted while it was being saved no longer leaves
  its file behind; smart downloads are no longer scheduled when turned off, and finished songs
  whose file is gone are cleaned up; play-progress writes no longer race.
- Build: unit tests run before an APK is published; GitHub Actions updated to their Node 24
  versions.
- Clean-up: unused code, resources (about 1.2 MB of images), dependencies and the template unit
  test removed; documentation brought up to date.

## 1.0.0 (2026-10-28)

The first release from [streamshield-app/StreamShield](https://github.com/streamshield-app/StreamShield):
the original StreamShield merged with [somak135/StreamShieldv2](https://github.com/somak135/StreamShieldv2),
a fork started from the original's commit `574d020` ("Stop PiP stutter"). Everything from the
original is kept except the address bar and the bookmarks screen.

- Autoplay while hidden: the fork's version is kept (it covers YouTube Music and diagnostics).
  The original's "Autoplay next video" setting is folded into **Autoplay**; a value saved under
  its old key (`auto_advance`) is used until Autoplay is changed.
- From the original's later commits (`84418cd` to `a6e2bc8`): live streams keep loading in PiP
  (`resyncPlayer()`), the PiP stall counter in Diagnostics, WebView debugging in debug builds, the
  Docker dev environment, `docs/LOCAL_TESTING.md` and `tools/device-probe`.
- The application id is the original's `com.aistudio.streamshield.vqxkpl`, so the app updates an
  install of the original in place (the database migrations keep its watch history).

What the fork added:

### Navigation and screens

- **YouTube-app layout:** native tabs Home · Music · Subscriptions · Library, shown on every
  browsing page. A video fills the screen with the app's player controls (Minimize, Save,
  Download, speed, Pop out, Settings) and minimizes to a mini-player.
- **Second WebView (browse page)** for search results, channels and playlists: tapping a video
  there plays it in the player page, and Back returns to the same results with the video still
  playing. Searches typed into YouTube's own search box open there too.
- The YouTube logo opens the app's Home; m.youtube's own bottom bar is hidden; no Shorts tab.
- **Transitions:** the player slides up from the mini-player and back down; while a video loads,
  its thumbnail and title cover the page; deeper screens slide in, tabs cross-fade; predictive
  Back on Android 14+; a short fade while YouTube swaps pages.
- **Pull down to refresh** on every page; on a video page, pull down to minimize.
- Links opened with the app or shared to it ("Share → StreamShield"), including pasted links in
  the search box.
- Removed: the address bar and the bookmarks screen (bookmark data stays in the database and in
  backups).

### Library (stored on the phone, no account)

- History with resume (Continue watching, Recently watched), Watch later, Liked videos,
  playlists, "Not interested", search history.
- **Subscriptions** from each channel's RSS feed; import from Google Takeout
  (`subscriptions.csv`); YouTube's own Subscribe buttons subscribe in the app; starred channels.
- **Home → For you:** new uploads from subscriptions mixed 50/50 with videos related to what you
  watch (`recommend/ForYouRule.kt`, reviewed rule).
- **Backups:** export/import of the library and settings as one file, an optional daily backup
  into a folder you pick, and import of YouTube watch history from Google Takeout.

### Music

- YouTube Music in the Music tab, with the app's tabs under it; songs keep playing in the
  background but keep neither the screen on nor open picture-in-picture.
- Pull-to-refresh in the Music tab restarts the song that was playing from the same point.

### Downloads

- **Downloads of any video or song** (NewPipe Extractor): a quality sheet (remembered per kind),
  audio-only for songs by default, H.264+AAC → MP4 or VP9+Opus → WebM, merged on the phone, saved
  to `Movies/StreamShield` and `Music/StreamShield` (Android 10+), with a progress notification
  and retries.
- An **offline player** (Media3 ExoPlayer) with the same mini-player, notification, lock-screen
  controls and picture-in-picture as online playback.
- **Smart downloads (music):** a chosen amount (default 1 GB) of songs you listen to plus new
  ones from YouTube's related lists, refreshed daily on Wi-Fi while charging
  (`download/SmartRule.kt`, reviewed rule); kept inside the app.

### Playback and ad blocking

- Faster starts: pruning also covers batched/wrapped responses and XHR JSON, shortens YouTube's
  17 s player timers, and removes the "Watch in the YouTube app" dialog that held back autoplay.
- **Autoplay with the screen off and in picture-in-picture**, for videos and YouTube Music: the
  page moves on itself when YouTube's countdown cannot run, and the notification stays in the
  foreground between two videos so Android does not suspend the app in the gap. Mixes,
  playlists and the Music queue always continue; suggestions follow the Autoplay setting.
  (The video part follows the original's commits `84418cd` and `d4e373e`.)
- **No muted starts:** videos YouTube starts muted (the first one after opening the app, links
  opened in the app, autoplay with the screen off) play with sound; a mute chosen on the page
  is kept.
- Taps on YouTube's play/pause that the page missed are applied by the app and counted in
  Settings → Diagnostics; the page's PiP flag is checked against the app's.
- Battery: the player page is kept awake in the background only while something is loaded; the
  page script's heartbeat slows down in the background; the browse page pauses when hidden; only
  videos (not songs) keep the screen on or enter picture-in-picture.

### Technical

- New launcher icon (red shield with a play symbol), including a themed-icon layer for
  Android 13+; built from `tools/icons/streamshield-logo.png` by `tools/icons/make_icons.py`.
- Room database version 4 with migrations from version 1, so an install of the original app keeps
  its watch history if it is updated to this version (same application id and signing key
  required).
- Java 17 and core library desugaring (NewPipe Extractor); JitPack repository; new dependencies:
  WorkManager, Media3 ExoPlayer/UI, NewPipe Extractor; Coil enabled.
- GitHub Actions also publishes each `main` build as the `latest` release.
- Tests: `LibraryTest`, `SmartRuleTest`, `ForYouRuleTest`, and many new shield.js tests (routing,
  heartbeat, tap fixes, Subscribe buttons, pull-down, fade, resume).

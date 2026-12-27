# Back up, restore and import

Your FTATube library lives only on your phone: there is no account to keep a copy for you. A
backup file is how you keep it safe, move it to a new phone, or bring it back after a reinstall.
The same page also imports your history and subscriptions from YouTube and from other apps.

In the app, all of this is on one page: open **You**, tap the gear at the top right (Settings),
then tap **Backup & restore**.

## Back up to a file

1. On **Settings** → **Backup & restore**, tap **Export backup**.
2. Android's save screen opens with the name `ftatube-backup-` and today's date (for example
   `ftatube-backup-2026-12-26.json`). Choose a folder, such as Downloads or Documents, and tap
   **Save**.
3. The app says **Backup saved:** with the number of watched videos, playlists and
   subscriptions in it.

A backup on the phone is lost with the phone. Now and then, copy the file somewhere else: a
computer, Google Drive, an email to yourself.

## Daily backup

FTATube can write a backup by itself every day into a folder you choose once.

1. On **Settings** → **Backup & restore**, turn on **Daily backup**.
2. Android's folder picker opens. Go to the folder you want (or make a new one), tap **Use this
   folder**, then **Allow**.
3. The row now says where the backups go, when the last one was made, and "newest 7 kept".

Daily backups are named `streamshield-auto-` followed by the date and time (the app's old name).
The app keeps the newest 7 and deletes older ones; it never touches other files in the folder.
Android decides the exact time each day, and waits while the battery is low.

Under the switch, **Back up now** writes one at once, and **Change folder** picks another folder.

## Restore a backup

1. On **Settings** → **Backup & restore**, tap **Import**.
2. Pick the backup file (`ftatube-backup-….json`, or a daily `streamshield-auto-….json`).
   Choose it on its own, without other files.
3. **Import backup?** shows which phone the backup came from, how old it is and what it holds.
4. Choose **Merge** or **Replace**:
   - **Merge** keeps everything on this phone and adds what the backup has. Nothing is deleted.
     A video watched in both places keeps the furthest point and the latest viewing.
   - **Replace** deletes this phone's library first, then restores the backup. Use it for a new
     phone or a fresh install.
5. The app says **Backup merged:** or **Backup restored:** with the counts.

Both choices also restore the backup's settings.

If this phone syncs with other devices, prefer **Merge**. With sync on, whatever **Replace**
removes from this phone is removed from your other devices too.

Backups from older versions, from StreamShield and from copies of the app built elsewhere all
restore the same way.

## Move to a new phone or another copy

1. On the old phone: [back up to a file](#back-up-to-a-file).
2. Get the file onto the new phone: upload it to Google Drive, email it to yourself, or copy it
   over a cable.
3. On the new phone, [install FTATube](INSTALL.md#install).
4. [Restore the backup](#restore-a-backup) and choose **Replace**.

If both phones should stay in step from now on, use [sync](SYNC.md) instead: the new phone joins
by scanning a code and gets the whole library.

To swap one copy of the app for another on the same phone (for example a copy from Google AI
Studio for this project's build, which Android refuses to install over it):

1. In the old copy, [back up to a file](#back-up-to-a-file) and save it where you can find it
   (Downloads, Google Drive). In older versions the tab with the gear is called Library, and the
   button may be called **Export**.
2. Uninstall the old copy: long-press its icon, then **App info** → **Uninstall**. This erases
   its library, which is why the backup comes first.
3. [Install this project's build](INSTALL.md#install).
4. [Restore the backup](#restore-a-backup) and choose **Replace**.

## What a backup holds

A backup holds:

- subscriptions;
- watch history and where you stopped in each video;
- likes, Watch later and your playlists (YouTube and YouTube Music ones);
- dislikes, and your "Not interested" and "Don't recommend channel" choices;
- YouTube searches made from Home;
- settings, including blocked channels, word filters, starred channels and the post box address
  for sync.

A backup never holds:

- downloaded videos and songs (download them again);
- your Gemini key for [Ask](ASK.md) (paste it again);
- the sync secret, which is your library's key (join sync again with a code);
- searches made in the Music tab, and **New upload alerts** (turn them on again, since they need
  this phone's permission for notifications).

The file is plain text and not encrypted. Keep it somewhere private.

## Bring your YouTube subscriptions and history

If you used the YouTube or YouTube Music app, Google lets you download your history,
subscriptions and playlists with Google Takeout, and FTATube reads the download as it is.
Google's labels may differ a little from the ones below.

1. In a browser, open [takeout.google.com](https://takeout.google.com) and sign in to your
   Google account.
2. Click **Deselect all**. Scroll down and tick **YouTube and YouTube Music**.
3. Under it, click **All YouTube data included**. Keep **history**, **playlists** and
   **subscriptions** ticked, untick the rest, and click **OK**.
4. Click **Multiple formats**. Set **history** to **JSON** (HTML also works) and click **OK**.
5. Click **Next step**. Keep "Send download link via email", "Export once" and the `.zip` file
   type, then click **Create export**.
6. Google emails you a link when the export is ready, usually within minutes, sometimes hours.
   On your phone, open the email and download the `.zip`. Do not unzip it.
7. In FTATube, open **Settings** → **Backup & restore** → **Import** and pick the zip. If Google
   split the export into several zips, pick all of them at once. (The import button at the top
   of the Subscriptions tab opens the same picker.)
8. The app shows what it found and what it will leave out. Tap **Import**.

While it works, the **Import** row shows its progress. A large history takes a few minutes, and
you can keep using the app.

Good to know:

- An import only adds. Nothing on the phone is removed or replaced, and importing the same file
  again changes nothing.
- Your history then shapes "For you" on Home and Quick picks in the Music tab.
- Videos without a viewing time go to the bottom of History.
- Takeout's playlists list only the videos, without titles. The app fills the titles in
  afterwards from YouTube, on Wi-Fi, up to 500 per import.
- History you last watched more than 90 days before the import stays on this phone, with sync
  on or off. It is in History, resume and "For you", and your other synced devices get the last
  90 days.
- Not imported, but counted in the summary: ads, removed videos, posts and other Google
  products' activity.

## From NewPipe, Tubular, PipePipe, LibreTube or FreeTube

First make an export in the other app, then import it here the same way: **Settings** →
**Backup & restore** → **Import**, and pick the file. You can pick several files at once. The
app recognises each file by what is inside, so the file names don't matter.

Where each app makes its export (labels can differ between versions):

- In NewPipe and Tubular, open Settings → **Backup and restore** → **Export database**. This
  saves a `NewPipeData-….zip` with your history, subscriptions and playlists.
- PipePipe and older NewPipe versions have the same **Export database** under Settings →
  **Content**.
- NewPipe's subscriptions file works too. In its Subscriptions tab, tap ⋮ → **Export to** →
  **File**.
- In LibreTube, open Settings → **Backup & restore** and make a backup with everything ticked.
- FreeTube runs on a computer. Open its Settings → **Data Settings** and use **Export
  Subscriptions** (choose the FreeTube format), **Export History** and **Export Playlists**.
  Copy the `.db` files to your phone and pick them all at once.

A list of subscriptions as OPML (from feed readers and some older apps) imports too.

Channels that NewPipe saved by name instead of by ID are looked up on YouTube during the
import (up to 300 per import). FreeTube's Favorites becomes a playlist named Favorites.

## Export subscriptions for NewPipe and others

To take your subscriptions to another app:

1. On **Settings** → **Backup & restore**, tap **Export subscriptions for NewPipe**.
2. Save the file (`newpipe_subscriptions_` and the date, `.json`).
3. Import it in the other app. In NewPipe, Tubular and PipePipe, open the Subscriptions tab and
   tap ⋮ → **Import from** → **Previous export**. LibreTube and FreeTube import NewPipe
   subscriptions from their own backup settings.

This file holds subscriptions only. Your history and playlists stay in FTATube's own backup.

## If something goes wrong

- "Could not save the backup" means the folder you chose refused the file. Export again and pick
  another folder, such as Downloads.
- "Backup failed (folder no longer accessible?)" means the daily backup folder was deleted or
  renamed, or is on a memory card that was taken out. Tap **Change folder** and choose it again.
- "Not an FTATube backup file" means the file is not a backup, or it was changed. Pick the
  `.json` file that **Export backup** made.
- "Choose the FTATube backup on its own" means you picked a backup together with other files.
  Import the backup by itself, and the other files separately.
- "Nothing to import in that file" or "Could not read that file" usually means another file was
  picked: choose the export itself (Takeout's zip, NewPipe's zip, the other app's backup file). A
  Takeout export made without **history** and **subscriptions** has nothing to read.
- "channels could not be looked up" after an import means the phone was offline for part of it.
  Import the same file again on a connection. Nothing else changes.

# Sync your devices

FTATube can keep your library the same on your phones and computers: watch history and where
you stopped, subscriptions, likes, Watch later, playlists, "Not interested" and searches. Blocked channels
and word filters stay on each device. There is no FTATube account and no FTATube server.

Your devices pass their changes to each other through a **post box**: a small free service in
**your own** Cloudflare account. Everything is encrypted on your devices with a key only they have,
so the post box (and Cloudflare) cannot read your library. Nobody else's devices use your post box,
and yours use nobody else's.

What you need:

- FTATube on an Android phone.
- A free Cloudflare account. No card is needed. The app makes the post box in it for you, once,
  in about 5 minutes.
- For a computer: the FTATube Sync browser extension (Chrome, Edge, Brave and other
  Chromium browsers, or Firefox).

Sync is off until you turn it on.

When you stop a video part way on one device, your other devices show a card for it for an hour:
at the top of Home and You on a phone, on Home in the extension's library and in its popup. It
says "Continue <title>", where you stopped and on which device. Continue opens it from there; the
cross hides it, and older videos from that hour with it. Songs, live streams, videos you barely
started or nearly finished, and videos you watched on this device since are not offered. Turn it
off in Settings → Sync → Continue from other devices. Nothing new is sent for this: it uses the
watch history sync already carries.

## Set up sync on your first phone

1. In FTATube, open **You**, tap the gear at the top right (Settings), then **Sync**, then
   **This is my first device**. Three short steps open under it, with the buttons used below.
2. Tap **Open Cloudflare**. Cloudflare's page opens in your phone's browser.
3. Sign up (or sign in if you already have an account). You can use an email and password, or
   Google, Apple or GitHub. Cloudflare may ask you to confirm your email: open the email from
   Cloudflare and tap its link.
4. If you now see Cloudflare's home page instead of a page called "Create API Token", go back to
   FTATube and tap **Open Cloudflare** again. You are signed in now, so the right page opens.
5. On the "Create API Token" page everything is filled in for you: the name "FTATube post
   box" and the permissions it needs (Workers Scripts and D1, Edit; Account Settings, Read).
   Scroll down, tap **Continue to summary**, then **Create Token**.
6. Cloudflare shows the new key once. Tap **Copy**.
7. Go back to FTATube and tap **Paste the key**.
8. FTATube sets up your post box. This takes about a minute and says what it is doing:
   checking the key, making the database, putting the post box online and giving it a web
   address. A brand-new address can take a few more minutes to start working; the app waits.
9. "Your post box is ready and sync is on." FTATube forgets the key right away. You can
   now delete it on Cloudflare (recommended): open
   [dash.cloudflare.com/profile/api-tokens](https://dash.cloudflare.com/profile/api-tokens),
   find "FTATube post box" ("StreamShield post box" if you set it up before the app's new name)
   and delete it. The post box keeps working without it.

Your post box's address looks like `streamshield-sync.ss-k3f9q2.workers.dev`. You will see it
under Settings → Sync → Post box. You only need it for a computer (see below).

Once sync is on, the Sync page shows when it last synced, with **Sync now** next to it. Phones
sync by themselves: a few seconds after the app opens, about half a minute after a change, and
about once an hour in the background. **Devices** lists every phone and browser that shares the
library.

## Add another phone

1. On the new phone: Settings → Sync → **I already sync on another device**. The first time,
   Android asks to let FTATube use the camera: choose **Allow** (it is used only to scan the
   code). The camera opens.
2. On a phone that already syncs: Settings → Sync → **Add a device**. It shows a code for 2
   minutes.
3. Scan that code with the new phone. It joins, and its own history is added to the library.

A computer that already syncs can add a phone too: on its Sync page, click **Show a code for a
phone**, and scan that code with **I already sync on another device**.

If the new phone can't use its camera: on the phone that syncs, tap **Copy code** under the code,
and on the new phone tap **Paste a code** under **I already sync on another device**, then
**Join** after checking the post box it names. This works only where a clipboard reaches both
phones (a clipboard the phones share). The code is your library's key and never stops working:
never put it in a message, a note or an email. FTATube takes it off the clipboard when the
code hides, but a keyboard's or phone's clipboard history may keep a copy.

The new phone needs no Cloudflare account, key or address: the code carries everything.

## Add your computer

1. Install the extension. Download it from the
   [extension's latest build](https://github.com/somak135/StreamShieldv2/releases/tag/extension-latest):
   - **Chrome, Edge, Brave**: download the `-chrome` zip and unzip it. Open the browser's
     extensions page (`chrome://extensions`, `edge://extensions`, `brave://extensions`), turn on
     **Developer mode**, click **Load unpacked** and choose the unzipped folder.
   - **Firefox**: until the extension is signed by Mozilla, Firefox keeps it only until it closes
     (see the [extension's README](../extension/README.md)).

   The extension is not in the browsers' add-on stores (Chrome Web Store, Microsoft Edge
   Add-ons, Firefox Add-ons). If you would like it to be available there, please
   [open an issue on GitHub](https://github.com/somak135/StreamShieldv2/issues/new) and say so.
2. Click the extension's button in the browser's toolbar (in Chrome and Edge it may be under the
   puzzle-piece button), then **Open library**, then **Sync** in the library's menu.
3. Enter your post box address. Your phone shows it under Settings → Sync → Post box (you can type
   it without `https://`). Click **Save**.
4. Click **Join from another device**. A code appears.
5. On your phone: Settings → Sync → **Add a device** → **Add a computer**, and scan the code.
   If the phone can't use its camera, click **Copy** next to the code on the computer, get the
   text to your phone (this code holds no key), copy it there and tap **Paste a code** next to
   Add a computer. The phone asks **Send your library's key?** and names the post box: tap
   **Send** only if it is yours (tap **Cancel** if a warning shows).
6. The phone shows **Check the computer** with six digits, and the computer asks whether your
   phone shows the same code. If they are the same, click **Yes, join** on the computer and tap
   **Done** on the phone. If not, click **No**: someone else answered the code, and you get a new
   one.

A second computer joins the same way, or from the first computer: there, Sync → Add a device, and
paste the code the new computer shows, click **Add**, and check that both show the same six
digits.

## Use a post box you already have

If you run a post box yourself, or someone you trust runs one for you, you don't need Cloudflare:
Settings → Sync → **This is my first device** → **I have a post box address** (or Post box →
**Change**), enter its address in **Post box address** and tap **Save**, then tap **This is my
first device** again. It now says "Start syncing with your post box", and syncing starts.

Someone who runs a post box for you can see when and how much your devices sync, and your IP
address. They cannot read your library.

## About the post box

- It passes encrypted changes between your devices. It sees random numbers for your library and
  devices, how much is sent and when, and your IP address. Never your library.
- It runs on Cloudflare's free plan, which charges nothing. If a free daily limit were ever
  reached, sync would pause until the next day.
- It holds at most 50 MB for one library, far more than a library needs.
- A library no device has used for 180 days is deleted from the post box. Your devices keep their
  libraries and can start syncing again.
- Setting it up again (on a new phone, after an update) keeps the same post box, address and
  libraries, and updates the post box's program.

## Things to avoid

- **Don't show your "Add a device" code to anyone.** It holds your library's key: whoever scans
  it can read and change your library. It hides itself after 2 minutes. If you copy it with
  **Copy code**, paste it only into FTATube on your own phone.
- **Don't share the Cloudflare key**, and don't paste it anywhere but FTATube. Delete it on
  Cloudflare once the post box is set up.
- **Don't press "This is my first device" on a second device** that should share your library.
  That starts a separate library. Use "I already sync on another device" (phones) or "Join from
  another device" (computers).
- **Don't delete or rename the post box in Cloudflare** (the Worker and the D1 database, both
  named `streamshield-sync`) while your devices use it, and don't change your workers.dev
  subdomain: that changes the post box's address.
- **Don't restore the post box's database from an older copy** in Cloudflare. If it happened:
  Stop syncing on every device, then set up again on one and join from the others. Nothing is
  lost.
- **A big imported history is fine.** Watched videos an import brings that were last watched more
  than 90 days before the import (and undated ones) stay on the phone you imported on: they are
  in its History, resume and recommendations, but are never sent to your other devices, which get
  the last 90 days. Watching one again sends it as usual. Clear history on any device removes
  them too, except a clear made before a syncing phone imported them. Sync carries about 25,000
  items that do sync: if the last 90 days and the rest of your library come to more, an import
  adds the newest that fit and says how many stay out, and a phone whose synced part is bigger
  cannot start or join sync (the app says so).
- **Sync is not a backup.** Removing a video from your history removes it on every device. Keep a
  backup file too: Settings → Backup & restore ([how](BACKUP.md)).

## If something goes wrong

- **"Cloudflare wants you to confirm your email first"**: open the email Cloudflare sent you and
  tap its link, then tap **Try again** (it uses the same key).
- **"Cloudflare wants you to open its Workers page once"**: tap **Open the Workers page**, look at
  the page for a moment, then come back and tap **Try again**.
- **"Cloudflare did not accept this key"**: it was mistyped, deleted or expired. Tap **Open
  Cloudflare**, make a new one and paste it.
- **"This key is missing a permission"**: the permissions were changed on Cloudflare's page. Make
  a new key with **Open Cloudflare**; its page fills them in again.
- **"Nothing to paste yet"** or **"That isn't a Cloudflare key"**: on Cloudflare's page, tap
  **Copy** next to the new key, then **Paste the key**.
- **"This key can't reach a Cloudflare account"**: make a new key with **Open Cloudflare**, and
  leave the account choice on Cloudflare's page as it is.
- **"Cloudflare is busy"** or **"No connection to Cloudflare"**: wait a minute, check the phone's
  connection, then tap **Try again**.
- **"Its new address doesn't answer yet"**: a new web address can take a few minutes. Wait, then
  tap **This is my first device** again.
- Every message about Cloudflare ends with where it stopped and Cloudflare's own code, in
  brackets. If you ask for help, include that part.
- **"No connection to the post box"**: your phone or computer is offline, or the post box was
  deleted in Cloudflare. Your devices keep working and catch up when they reach it again.
- **"Could not reach the post box at …"** while joining: the code names an address this phone or
  computer cannot open. A test post box on an emulator (`http://10.0.2.2:…`) or another
  computer's `localhost` is out of reach from anywhere else. Nothing was changed; check that the
  address opens from this device, or make a new code from a device that uses a reachable post box,
  then try again.
- **"This code was already used"**: make a new code on the computer and scan that.
- **"That code adds a computer to a library that syncs"**: you scanned a computer's code on a
  phone that does not sync yet. Set up sync on the phone first (or join with another phone's
  code), then use **Add a device** → **Add a computer**.
- **"Set the post box address first"**: **This is my first device** has no post box to start
  with. Set one up with **Open Cloudflare**, or enter your own under **Post box** → **Change**.
- **"Nothing to paste yet. Copy the code on your other device…"**: copy the code first (Copy
  code on a phone, Copy next to the code on a computer), then tap **Paste a code** again.
- **"This is not an FTATube sync code"** after Paste a code: the clipboard held something
  else; copy the code again. Android's own "FTATube pasted from your clipboard" note is
  normal.
- **"FTATube needs the camera to scan the code"**: tap again and choose **Allow**. If
  Android doesn't ask any more, open Android settings → Apps → FTATube → Permissions →
  Camera, allow it, and scan again.
- **A lost phone**: if another device syncs, set up the new phone with "I already sync on another
  device" and scan that device's code. If no other device synced, the library on the post box
  can't be opened any more (only your devices had its key):
  [restore a backup file](BACKUP.md#restore-a-backup) instead.

## Stop syncing

On a phone: Settings → Sync → **Stop syncing on this phone**, then **Stop syncing** to confirm.
On a computer: the extension's Sync page → **Stop syncing on this browser**. The library stays on
the device, and the others keep syncing. To sync that device again later, join with a code as
above.

To remove the post box itself, delete the Worker and the D1 database named `streamshield-sync`
in Cloudflare's dashboard.

## For developers

The post box's code, how to run it on your own computer and how to put it online from a terminal
are in [sync/server/README.md](../sync/server/README.md). How sync works: [sync/SPEC.md](../sync/SPEC.md).

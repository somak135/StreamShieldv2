# StreamShield Sync (browser extension)

Watch YouTube on a computer with the library of StreamShield on your phone. The extension keeps
history and resume positions, subscriptions, likes and dislikes, Watch later and playlists in
step with the phone app and with other browsers, through the same encrypted sync as the phones
([sync/SPEC.md](../sync/SPEC.md)). There is no account: devices that share one sync secret form a
space, and the post box (a Cloudflare Worker, `sync/server/`) only stores what it cannot read.

One codebase, two builds: Chrome, Brave, Edge, Opera and Vivaldi (Manifest V3, service worker)
and Firefox 128+ (Manifest V3, event page). No Safari. No ad blocking in this version.

## What it does

- **On www.youtube.com** (content scripts):
  - records where each watched video stands every 15 s and on pause, end, tab hidden and leaving
    the video: one play per session and the seconds actually heard on this browser, like the
    phone; ads are never counted;
  - continues a video you open from where you stopped on any device (the phone's rule,
    `app/.../data/ResumeRule.kt`: after 10 s, before 90 % and more than 10 s before the end; music
    and live streams start over) and shows "Resumed at 8:05 · Start over" for 6 s, also in a tab
    opened in the background and looked at later. Autoplay, a playlist moving on and links with
    `t=` / `start=` start as YouTube starts them;
  - only when nobody is signed in to YouTube: YouTube's own Subscribe button (watch and channel
    pages) and Like / Dislike (watch pages) change the synced library instead of asking you to
    sign in, and show its state. Signed in, YouTube's buttons are left alone.
- **Toolbar popup**: the video in the current tab with Watch later and Like, the sync status and
  "Open library".
- **Library page** (also the extension's options page): Home (Continue watching and new videos of
  your subscriptions from their public feeds), History (remove, clear all), Watch later, Liked
  videos, Playlists, Subscriptions (unsubscribe) and Sync: Start syncing, Join from another device
  (a code your phone scans, or that you copy into another browser), Add a device (a QR code a
  phone scans, hidden after 2 minutes; or the code another browser shows, pasted here), the
  devices, Sync now, Stop syncing on this browser and, under Advanced, the post box address
  (changeable while not syncing) and this browser's name.

Syncing runs from the background every 15 minutes, when a YouTube page or the library opens (at
most every 2 minutes) and about 30 s after a change.

## Build

Needs Node 22 or newer (developed on Node 26). No runtime dependencies.

```sh
cd extension
SYNC_URL=https://streamshield-sync.<you>.workers.dev node scripts/build.mjs   # or: npm run build
```

PowerShell: `$env:SYNC_URL = 'https://...'; node scripts/build.mjs`.

This writes `dist/chrome/` and `dist/firefox/` (load these unpacked) and the store packages
`dist/streamshield-sync-chrome-<version>.zip` and `dist/streamshield-sync-firefox-<version>.zip`.
`SYNC_URL` is the post box this build uses by default (default `http://localhost:8787`, a post
box run with `wrangler dev`). People can change it under Sync → Advanced.

The manifest asks for access to `www.youtube.com` only. The extension reaches the post box like a
web page would, so **the post box must send the CORS headers of SPEC section 5**: every answer
`Access-Control-Allow-Origin: *`, and `OPTIONS` preflights allowing `Authorization`, `X-Device`
and `Content-Type` (methods `GET`, `PUT`, `POST`). Without them nothing syncs.

The icons (`src/icons/`) are made from the logo with FFmpeg: `node scripts/icons.mjs`.

## Test

```sh
cd extension
npm ci                                   # jsqr, a test-only QR decoder (pinned)
NODE_PATH=$(npm root -g) npm test        # everything (Playwright tests need the global package)
npm run test:unit                        # without a browser
npm run lint:firefox                     # Mozilla's linter on dist/firefox (build first)
```

The browser tests need the `playwright` npm package installed globally with its Chromium, and
FFmpeg (to make a test clip). Without Playwright they are skipped.

| File | What it checks |
|---|---|
| `test/vectors.test.mjs` | every shared case of `sync/test-vectors.json`: keys, seal, batch, join, merge (both orders, idempotent), clears |
| `test/engine.test.mjs` | three browsers converge through an in-memory post box (start, invite, a join code answered once); dirty marks; paging; snapshots (folding, parts, old tombstones, each delta counted once); damaged batches; newer-version batches and snapshots kept and read again after an update; starting / joining when the first sync fails; the post box fixed while syncing; offline; wrong codes; clearing history; stop; likes; progress counting |
| `test/resume.test.mjs` | the resume rule, the phone's cases |
| `test/feeds.test.mjs`, `test/qr.test.mjs`, `test/build.test.mjs` | channel feeds; the QR encoder decoded by jsQR at all sizes; manifests and packages |
| `test/content.test.mjs` | the content scripts on fixture pages imitating desktop YouTube: progress, ads, resume and its note (also in a tab opened in the background, never writing 0:00 first), autoplay / Next / `t=`, Subscribe and Like only when signed out, channel pages and in-page navigation |
| `test/extension.test.mjs` | the built extension (host permission for YouTube only: the post box through CORS) in three Chromium profiles syncing through a local fake post box, with the real content scripts: start, the phone invite as a QR code only, a browser joining another by its pasted join code, cross-device resume, likes, joining with the QR code answered at the rendezvous, devices, stop, storage closed to the content script's world, the library page not redrawn while hidden or for every progress write |

## Install for testing

**Chrome, Brave, Edge, Opera, Vivaldi**: open `chrome://extensions` (Edge: `edge://extensions`,
Opera: `opera://extensions`), turn on **Developer mode**, click **Load unpacked** and choose
`extension/dist/chrome`. After a rebuild, click the extension's reload button.

**Firefox**: open `about:debugging#/runtime/this-firefox`, click **Load Temporary Add-on…** and
choose `extension/dist/firefox/manifest.json`. It stays until Firefox closes. If Firefox did not
grant access to YouTube at install, the library page shows "Allow on YouTube".

Then open the library (toolbar button → Open library) → Sync:
- first device: **Start syncing**;
- a phone already syncing: **Join from another device**, then on the phone Settings → Sync → Add
  a device → Add a computer, and scan the code;
- another browser already syncing: here, **Join from another device** → **Copy**; there, Sync →
  Add a device, paste it under "Another browser" and click **Add**.

## How it is built

| Path | |
|---|---|
| `src/lib/b64.js`, `crypto.js` | base64, HKDF keys, AES-GCM sealing, gzip batches, ECDH pairing codes (WebCrypto, CompressionStream) |
| `src/lib/records.js` | merge rules (last writer wins; watches combined; clears) |
| `src/lib/store.js` | IndexedDB store of records `{id, t, k, rec, dirty}` (unknown fields kept) and feeds; settings in `storage.local` |
| `src/lib/library.js` | the library as this browser changes and reads it |
| `src/lib/engine.js` | start, join, pull, apply, push, snapshots, stop, device names |
| `src/lib/postbox.js` | the post box HTTP API and its errors in plain words |
| `src/lib/feeds.js`, `resume.js` | channel feeds for Home; the resume rule |
| `src/background.js` | alarms, messages (YouTube tabs may only send progress and button presses) |
| `src/content/page.js` | page world: reads YouTube's player data, seeks |
| `src/content/content.js` | progress, resume, Subscribe / Like |
| `src/popup/`, `src/library/`, `src/ui/` | the popup, the library page, shared look and helpers |
| `src/vendor/qr.js` | QR encoder (see `LICENSE-qr.txt`) |

Privacy: the sync secret, auth token and keys stay in `storage.local` (never `storage.sync`) and
are never logged. In Chrome-family browsers `storage.local` is closed to the content scripts
(`setAccessLevel('TRUSTED_CONTEXTS')`, Chrome 102+), so code in a YouTube tab cannot read the
secret; Firefox has no such setting for `storage.local`. The invite (which holds the secret) is
shown only on request, only as a QR code for a phone, and hidden after 2 minutes; two browsers pair
through the rendezvous instead, so the secret is never copied as text. Feeds are fetched without
cookies. Nothing about the library leaves the browser unencrypted.

## Notes

Choices made where the spec was silent, ambiguous or in conflict, and known limits:

1. **Rendezvous polling.** SPEC 6 says to ask every 2 s for up to 10 minutes, but SPEC 5 allows
   60 rendezvous calls per IP address per 10 minutes (300 calls would be refused after 2
   minutes, and the phone on the same network shares the budget). The page asks every 2 s for
   the first 30 s, every 6 s until 3 minutes, then every 30 s (54 calls in 10 minutes), and waits
   30 s after a 429.
2. **Batches from a newer version** are skipped and noted ("A newer version of StreamShield is
   syncing; update this extension to keep up"), and the cursor moves past them, so one such batch
   does not stop all syncing. To keep them on the post box (SPEC 2), the lowest skipped id is
   remembered (`sync.rewindTo`, 0 for a newer snapshot) and, while it is set, this browser makes
   no snapshots: a snapshot would make the post box delete the deltas up to its base and replace a
   snapshot the newer version made. After the extension is updated (`runtime.onInstalled`, reason
   `update`) the cursor goes back before the first skipped batch and they are read again. Other
   devices' snapshots may still delete them; that is beyond this browser.
3. **Snapshots** are fetched when the device's cursor is below the latest snapshot's `base`
   (deltas up to `base` are the only ones the post box deletes), which is what "below the oldest
   delta" amounts to; ids are not contiguous, so `oldest` alone cannot tell.
4. **Joining with an existing library**: the browser's own records are re-made at their own time
   (`l` / `at`) by this device and marked dirty just before the first pull rather than after it,
   so records that only arrive in that pull are not re-sent as this browser's. Nothing is lost on
   either side.
5. **Clears**: a record turned into a tombstone by a `clear` takes the clear's `(u, d)`, so the
   result is the same whichever arrived first.
6. **Watch counts** (`plays`, `heard`) can differ slightly with arrival order when a removal or
   clear is involved: two live versions combine their counts, but a live version that wins over a
   tombstone keeps only its own (as the spec says). This follows from the spec's rules.
7. **Searches and "not interested" / "hide channel"** from the phone are stored and re-sent but
   not used on desktop; the extension does not record YouTube searches. Playlists can be viewed
   and items removed; making or renaming playlists is the phone's.
8. **Shorts** (`/shorts/`) are not recorded on desktop, and Home leaves them out.
9. **Subscribe / Like** are taken over only on watch and channel pages (not in lists such as
   search results) and only when the page clearly has nobody signed in (`ytcfg.LOGGED_IN`, else
   the masthead's Sign in button). The Subscribe button is recognised by YouTube's own component,
   so other page languages work (its label then stays YouTube's). YouTube's markup changes; the
   selectors have fallbacks, and anything not found leaves the page as it is. They were tested on
   fixture pages, not yet on the live site.
10. **Firefox**: `npx web-ext lint` gives 0 errors and 2 warnings: `data_collection_permissions`
    (required by addons.mozilla.org) is newer than the minimum version 128; older versions ignore
    it. Not yet run in a real Firefox here (only Chromium in tests).
11. **Device names** come from the user agent; Brave is told apart by `navigator.userAgentData`
    brands. The name can be changed under Sync → Advanced.
12. **Icons** have the round launcher icon's look but are drawn from the logo's 1024 px PNG
    (`tools/icons/`) so the small sizes stay sharp. The page icons follow Google's Material Icons
    (Apache License 2.0).
13. **Phone wording**: the join instructions name the phone's menu as "Settings → Sync → Add a
    device → Add a computer"; the invite instructions say only "join a sync from Settings → Sync".
    Adjust when the phone's screens are final.
14. **Two browsers pair through the rendezvous.** SPEC 6 has the new device show a join code that
    an existing *phone* scans. Computers cannot scan, so an existing browser does the phone's part
    with the code pasted: the new browser shows its join code also as text with a Copy button (it
    holds only a rendezvous id and a public key), and Sync → Add a device → "Another browser" on
    the browser already syncing answers it at the post box named in the code (in the background:
    the secret never reaches the page). The invite is offered only as a QR code, never as text, so
    the secret cannot linger in the clipboard or its history.
15. **Starting and joining** succeed once the space exists (or the code was checked) and the
    secret is saved. If the first sync run then fails, the browser is syncing all the same and the
    status line says "Could not sync: … It will try again."
16. **The post box address** can be changed only while this browser is not syncing (the space and
    this browser's place in it belong to the post box in use); while syncing, Advanced shows it
    read-only with "To use another post box, stop syncing on this browser first."
17. **Snapshot count**: each delta counts once toward the 2,000 (when a pull passes it, this
    browser's own included); pushing does not count.
18. **Resume waits without a time limit**, and writes nothing about the video until it has seeked
    (or the person moved in the video), so a start at 0:00 can never replace the synced place.
    It looks every 250 ms for 2 minutes of visible time, then every 2 s, never while the tab is
    hidden (a tab opened in the background does not load its video until shown); showing the tab
    or the video playing looks again at once.
19. **The library page** draws the shown section again only for record types it shows, Home and
    History follow progress at most once a minute, and nothing is drawn while the tab is hidden
    (it is drawn when shown).

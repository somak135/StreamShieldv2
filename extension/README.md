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
- **Toolbar popup**: at the top, the video you stopped part way on another synced device in the
  last hour ("Continue <title>", "From 12:05 on Pixel 9 Pro · 5 min ago"; it opens there in a new
  tab, the X dismisses it), then the video in the current tab with Watch later and Like, the sync
  status and "Open library". It syncs first when the last sync is over 2 minutes old; once the
  pointer is over the popup, a later change leaves the line as it is until the next open.
- **Library page** (also the extension's options page): Home (Continue watching, with the video another
  device played in the last hour at the top: Continue or dismiss it; and new videos of
  your subscriptions from their public feeds), History (remove, clear all), Watch later, Liked
  videos, Playlists, Subscriptions (unsubscribe) and Sync: Start syncing, Join from another device
  (a code your phone scans, or that you copy into another browser; once answered, it joins only
  after you confirm that both devices show the same six-digit check code), Add a device (a QR
  code a phone scans, hidden after 2 minutes; or the code another browser shows, pasted here,
  after which this browser shows the check code), the devices, Sync now, Stop syncing on this
  browser and, under Advanced, the post box address (changeable while not syncing) and this
  browser's name. Without an address (the published builds have none built in), the Sync page
  asks for it first and Start and Join wait for it.

Syncing runs from the background every 15 minutes, when a YouTube page or the library opens (at
most every 2 minutes) and about 30 s after a change.

## Build

Needs Node 22 or newer (developed on Node 26). No runtime dependencies.

```sh
cd extension
node scripts/build.mjs                                   # or: npm run build (no post box built in)
SYNC_URL=http://localhost:8787 node scripts/build.mjs    # tests with `wrangler dev`
```

PowerShell: `$env:SYNC_URL = 'http://localhost:8787'; node scripts/build.mjs`.

This writes `dist/chrome/` and `dist/firefox/` (load these unpacked) and the store packages
`dist/streamshield-sync-chrome.zip` and `dist/streamshield-sync-firefox.zip` (no version in the
name: unzipped, each update lands in the same folder, which Chromium needs to keep the same
extension; a new folder is a new extension with an empty library).
`SYNC_URL` is the post box a build uses until the person enters another. The published builds
(`.github/workflows/extension.yml`) have none: StreamShield is used by more people than its
owner, so each person enters the address of their own post box on the Sync page (the one their
phone shows under Settings → Sync → Post box). Set it only for builds for your own use or tests.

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
| `test/vectors.test.mjs` | the shared cases of `sync/test-vectors.json`: keys, seal, batch, join and its check code (`752 218`), merge (both orders, idempotent), clears |
| `test/roundtrip.test.mjs`, `test/roundtrip-idb.test.mjs` | the shared storage round trip (`roundtrip` in `sync/test-vectors.json`) on the in-memory store and on IndexedDB in Chromium: every record comes back for a snapshot as it came (unknown fields and types included), nothing pending, idempotent, also after sealing; re-sent after joining another space (live records at their own time, tombstones and clears forgotten) and after the space was lost or forgotten (every record exactly as it came); `removeMany` on IndexedDB |
| `test/engine.test.mjs` | three browsers converge through an in-memory post box (start, invite, a join code answered once, both sides' check codes); dirty marks; paging; snapshots (folding, old tombstones, each delta counted once, parts filled by sealed size, at most four, a larger state noted and tried 7 days later); catching up from a snapshot (only when its base is above the cursor, once per group per sync, never by `oldest`); damaged batches; newer-version deltas and snapshots per SPEC 4, also with a changed body (no `records`) (`skippedFrom` / `skippedBy`, no snapshot meanwhile, read again by a newer build); a space the post box lost (404 `no_space`, made again once per sync, its clears sent again); a post box that forgot batches (`last` below the cursor: read from 0, everything sent again as it is, once per sync; no `last` is never taken for it), also one restored to a copy taken between this browser's pull and its push (`last` below its own push's id, snapshot parts included); device names carried in snapshot parts (`names`) and kept for the devices list; a full space (507: compacted by a snapshot, then pushed; not again for 6 h when that did not help; none while newer batches wait); a stalled call ends the run; starting / joining when the first sync fails; the post box fixed while syncing; offline; wrong codes; clearing history (also with clocks that differ: changes above a known clear, a clear above every watch); a browser that cleared its history before syncing, starting or joining, loses nothing of the other device's; joining only adds (starting or joining, none of the browser's earlier removals is sent, its live records go at their own time, the space's clear still applies to its older history); joining the same space again (its own removals made there win again, also after a failed first sync, and stay out of its next snapshot; a channel renamed while not syncing wins everywhere with one version, an unchanged one keeps the space's version); SPEC 3's clear rule for watches and searches, tombstones included; a subscription made on another device and pressed off here is sent and reaches it; pulled versions that win over a waiting change are not sent back; stop; likes; progress counting |
| `test/postbox.test.mjs` | post box call timeouts (no answer, an answer that stops, a slow but steady answer, time to send a large request), errors read as before; the join page's 2 s polling (30 s after a 429) |
| `test/resume.test.mjs` | the resume rule, the phone's cases |
| `test/feeds.test.mjs`, `test/qr.test.mjs`, `test/build.test.mjs` | channel feeds; the QR encoder decoded by jsQR at all sizes; manifests and packages |
| `test/content.test.mjs` | the content scripts on fixture pages imitating desktop YouTube: progress, ads, resume and its note (also in a tab opened in the background, never writing 0:00 first), autoplay / Next / `t=`, Subscribe and Like only when signed out (a "Subscribed" from another device pressed right after Like, a double click changing a button once, an ad or a pre-roll naming another video in the player's data, a failed press said, an orphaned script leaving the buttons to YouTube), channel pages and in-page navigation |
| `test/extension.test.mjs` | the built extension (host permission for YouTube only: the post box through CORS) in three Chromium profiles syncing through a local fake post box, with the real content scripts: start, the phone invite as a QR code only, a browser joining another by its pasted join code (the check code on both sides: No does not join and shows a new code, Yes joins; a code someone answered first is refused), cross-device resume, likes, a subscription from another browser pressed off and on again (right after Like; the change is in the batch sent), joining with the QR code answered at the rendezvous (No, then Yes; "your phone" when the phone sends no name), devices, stop, storage closed to the content script's world, the library page not redrawn while hidden or for every progress write. With `SS_SCREENSHOTS=<folder>` it saves the check code views in light and dark |

## Install for testing

**Chrome, Brave, Edge, Opera, Vivaldi**: open `chrome://extensions` (Edge: `edge://extensions`,
Opera: `opera://extensions`), turn on **Developer mode**, click **Load unpacked** and choose
`extension/dist/chrome`. After a rebuild, click the extension's reload button.

**Firefox**: open `about:debugging#/runtime/this-firefox`, click **Load Temporary Add-on…** and
choose `extension/dist/firefox/manifest.json`. It stays until Firefox closes. If Firefox did not
grant access to YouTube at install, the library page shows "Allow on YouTube". To keep it
installed, the add-on must be signed by Mozilla: an unlisted add-on on addons.mozilla.org (free,
no public listing; `npx web-ext sign --channel=unlisted` with an AMO API key), then install the
signed `.xpi`.

The extension is not in the browsers' add-on stores (Chrome Web Store, Microsoft Edge Add-ons,
Firefox Add-ons). If you would like it to be available there, please
[open an issue on GitHub](https://github.com/somak135/StreamShieldv2/issues/new) and say so.

Then open the library (toolbar button → Open library) → Sync. A build without `SYNC_URL` (the
published one) first asks for the post box address: enter the one the phone shows under Settings
→ Sync → Post box (without https:// is fine), or `http://localhost:8787` for `wrangler dev`.
Then:
- first device: **Start syncing** (people without a post box set one up on the phone: Settings →
  Sync → This is my first device; [docs/SYNC.md](../docs/SYNC.md));
- a phone already syncing: **Join from another device**, then on the phone Settings → Sync → Add
  a device → Add a computer, and scan the code; when both show the same six digits, click
  **Yes, join** here;
- another browser already syncing: here, **Join from another device** → **Copy**; there, Sync →
  Add a device, paste it under "Another browser" and click **Add**; when both show the same six
  digits, click **Yes, join** here.

Calls to a post box that a code names (the join's first check, the answer to another browser's
join code) get 15 s limits (`CODE_ADDRESS_TIMEOUTS` in `engine.js`: answer and idle, under the 30 s
after which Chrome may stop an MV3 service worker). A failure throws `UnreachablePostBoxError`
(`unreachable`; background `guarded()` passes its message on): "Could not reach the post box at
<address>. Check that this computer can open it, then try again." Nothing is changed before that
check, and **Yes, join** works again once the address answers. SPEC is unchanged.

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
| `src/lib/continue.js` | continue from another device: the rule (`continueOffer`, its KDoc the specification, the same as the phone's `ContinueRule`) and its wording |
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

1. **Rendezvous polling.** The page asks every 2 s for the whole 10 minutes (SPEC 6) and waits
   30 s after a 429. SPEC 5's "60 rendezvous calls per IP address per 10 minutes" reads as if
   that were too many, but the post box counts only a `PUT` and a `GET` that hands an answer
   over, not a `GET` that finds nothing (its README, "Rendezvous rate limit"; the reviewers'
   proposed SPEC 5 wording). An earlier version slowed down to every 30 s, so the computer could
   show the check code up to 30 s after the phone.
2. **Batches from a newer version** (SPEC 4): a skipped delta moves the cursor past it and sets
   `skippedFrom` (the smallest such id) and `skippedBy` (the batch version this code reads,
   `BATCH_VERSION` in `engine.js`); a fetched snapshot with any part from a newer version is not
   applied at all, sets `skippedFrom` = min(`skippedFrom`, cursor + 1) and moves the cursor to its
   `base`. While `skippedFrom` is set the browser sends no snapshot, keeps pushing deltas and shows
   "A newer version of StreamShield is syncing; update this extension to keep up". Code that reads
   a newer version than `skippedBy` sets the cursor to min(cursor, `skippedFrom` − 1) at its next
   pull (and at once after `runtime.onInstalled` with reason `update`). An update that still reads
   only version 1 changes nothing. Settings saved by the first version of this extension
   (`rewindTo`) are read as `skippedFrom` = `rewindTo` + 1, `skippedBy` = 1. A batch's `v` is read
   before its shape: a newer `v` without `records` (a changed body) is still newer, not damaged; a
   `v` that is not a whole number, or a version this code reads without `records`, is damaged
   (SPEC 7), as on Android.
3. **Snapshots**: a pull answer whose snapshot `base` is above the cursor sent makes the browser
   fetch that snapshot, apply it, move its cursor to the base and go on pulling; each group at most
   once per sync run (a post box that keeps naming one is not a loop). `oldest` is not used.
   Snapshots sent have one to four parts filled by their sealed size (each at most 1.5 MB sealed;
   the part size is measured from the last part sealed). A state that needs more is not sent; the
   Sync page's Advanced section says so, and it is tried again at the next occasion, which this
   browser takes to be 7 days or 2,000 deltas later, as the phone does (sealing megabytes at every
   sync would waste the computer's time). **A full space** (507 `space_full` on a push): the run
   sends a snapshot at once, due or not (SPEC 5 accepts one that frees as much as it adds, "so a
   full space can be compacted"), then pushes again; not while `skippedFrom` is set. If that did
   not help (the snapshot refused, or still no room: the whole post box is full), it is not tried
   again for 6 hours, and the status line says "The sync space is full".
4. **Joining only adds** (SPEC 4 and 6): when starting or joining, the browser first forgets its
   own removals from before (every tombstone and `clear` record: "Clear all history", a video
   removed from history, an unsubscribe, a like taken back, made here or kept from a space it
   left) and never sends them, since they would remove the space's records on every device. Its
   live records are then re-made at their own time (`l` / `at`) by this device and marked dirty,
   in one step and before the first pull, so records that only arrive in that pull are not
   re-sent as this browser's. One exception, as Android's `joinU`: a version this browser made
   itself whose `u` is above its own time (changed after it, like a channel renamed while this
   browser was not syncing; `at` stays) keeps that `u`. Re-made at the own time, it would have
   had the same `(u, d)` as the version this browser sent to the space before, with other
   content, and the devices kept different names. The space's own clears do apply to that
   history: what is older than a "Clear history" made in the space stays out. Live items of a
   playlist deleted before joining are sent too (not shown anywhere unless the space has that
   playlist; Android leaves them out). A record pulled whose version wins over (or equals) a
   change still waiting here is not sent back (as on Android). **Joining a space again** (the
   device id stays when this browser stops syncing): until a pull has read to the end, this
   browser's own batches are read too (`readOwn`, kept in the settings so a first sync that fails
   goes on next time), as on Android. Its removals made in that space were forgotten with the
   rest and are only in its own batches; skipped, another device's older version brought the
   record back on this computer alone, and into its next snapshot. SPEC 4 says "a device skips
   its own batches" and "u = its own time" without these exceptions; reported as contract gaps.
5. **Clears**: a record turned into a tombstone by a `clear` takes the clear's `(u, d)`, so the
   result is the same whichever arrived first. A local change of a watch (or search) gets a `u`
   above its type's clear, and "Clear all history" gets a `u` above every watch this browser
   knows, tombstones included (max(now, previous clear + 1, newest watch + 1)), as SPEC 3 says
   and as on Android, so clocks that differ between devices neither hide a new watch on the
   other devices nor leave watches after a clear.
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
   selectors have fallbacks, and anything not found leaves the page as it is. The video's
   channel is taken from the player response of the video the address names (the page's first
   response when the player's is an ad's) and remembered for that video, so during an ad, whose
   data the player then shows, Subscribe still acts on the video's channel. A double click
   changes a button once; each button has its own pause (one pause for all of them swallowed a
   press on Subscribe right after one on Like). Either of these would explain the owner's
   Firefox test in December 2026 ("Subscribed" pressed, Like sent, no subscription change
   sent). A press the background did not take says "Not saved. Reload the page and try again."
   A page left open while the extension was reloaded, updated or removed keeps the old script in
   Chrome; it gives the buttons back to YouTube (its marks removed) instead of stopping presses
   it can no longer save. Tested on fixture pages; on the live site only by the owner's hand tests, not during
   ads.
10. **Firefox**: `npx web-ext lint` gives 0 errors and 2 warnings: `data_collection_permissions`
    (required by addons.mozilla.org) is newer than the minimum version 128; older versions ignore
    it. The owner ran it as a temporary add-on in Firefox 162 (December 2026); the tests here run
    in Chromium only.
11. **Device names** come from the user agent; Brave is told apart by `navigator.userAgentData`
    brands. The name can be changed under Sync → Advanced.
12. **Icons** have the round launcher icon's look but are drawn from the logo's 1024 px PNG
    (`tools/icons/`) so the small sizes stay sharp. The page icons follow Google's Material Icons
    (Apache License 2.0).
13. **Phone wording**: the join instructions name the phone's menu as "Settings → Sync → Add a
    device → Add a computer"; the invite instructions say only "join a sync from Settings → Sync".
    Adjust when the phone's screens are final.
14. **Check code** (SPEC 6). The joining side opens the answer, shows "Does <name> show this
    code?" (the answer's `from`, else "your phone") with the six digits, and joins only on "Yes,
    join"; "No" forgets the answer, secret included, and shows a new join code. The hint under it
    says to choose No also when the other device shows no number (someone else answered first, so
    that device got 409). The answering side (a pasted code) shows "Check that the other browser
    shows 752 218" once its `PUT` was stored; a 409 is "This code was already used. Make a new one
    on the other browser." The post box deletes an answer once the joining device fetched it, so
    after that the same code can be answered again (201) without anyone reading it; only an answer
    still waiting gets 409.
15. **Two browsers pair through the rendezvous.** SPEC 6 has the new device show a join code that
    an existing *phone* scans. Computers cannot scan, so an existing browser does the phone's part
    with the code pasted: the new browser shows its join code also as text with a Copy button (it
    holds only a rendezvous id and a public key), and Sync → Add a device → "Another browser" on
    the browser already syncing answers it at the post box named in the code (in the background:
    the secret never reaches the page). The invite is offered only as a QR code, never as text, so
    the secret cannot linger in the clipboard or its history.
16. **Starting and joining** succeed once the space exists (or the code was checked) and the
    secret is saved. If the first sync run then fails, the browser is syncing all the same and the
    status line says "Could not sync: … It will try again."
17. **The post box address** can be changed only while this browser is not syncing (the space and
    this browser's place in it belong to the post box in use); while syncing, Advanced shows it
    read-only with "To use another post box, stop syncing on this browser first."
18. **Snapshot count**: each delta counts once toward the 2,000 (when a pull passes it, this
    browser's own included); pushing does not count.
19. **Resume waits without a time limit**, and writes nothing about the video until it has seeked
    (or the person moved in the video), so a start at 0:00 can never replace the synced place.
    It looks every 250 ms for 2 minutes of visible time, then every 2 s, never while the tab is
    hidden (a tab opened in the background does not load its video until shown); showing the tab
    or the video playing looks again at once.
20. **The library page** draws the shown section again only for record types it shows, Home and
    History follow progress at most once a minute, and nothing is drawn while the tab is hidden
    (it is drawn when shown).
21. **A space the post box lost** (404 `no_space`, SPEC 7): the sync run makes it again with the
    same secret (`PUT`), sets the cursor to 0, forgets `skippedFrom` (what a newer version sent
    went with the space), marks every record it holds to be sent again exactly as it is (same
    `u` and `d`; tombstones and clears included, as they belong to the space; as Android's
    `markAllForSpaceAgain`) and pulls and pushes again; once per run, so a post box that keeps
    answering `no_space` gives the status line "Could not sync: this sync space no longer exists
    on the post box. It will try again." Joining a space that is gone still fails ("This sync
    space no longer exists on the post box"): the joining browser does not make it again.
    SPEC 7 says "as when it started syncing", which since "joining only adds" would also forget
    the removals; reported as a contract gap.
22. **Post box calls time out** (`DEFAULT_TIMEOUTS` in `postbox.js`): 30 s until the answer
    starts (plus time to send a large request, at about 25,000 characters a second) and 30 s
    without any data while reading it, however long the whole answer takes. Then the call counts
    as no connection: the sync run ends ("No connection to the post box") and the next one starts
    afresh; a join page goes on polling.
23. **A post box that forgot batches** (SPEC 5 `last`, SPEC 7): when a pull answer's `last` (the
    highest batch id the post box ever gave out) is below the cursor, or below the highest id the
    post box gave this browser's own uploads (`highestOwnId`: deltas and snapshot parts, noted
    before the records are marked sent), the post box lost its database or was restored from an
    older copy. The second matters because the pull comes before the push: until the next pull
    (up to 15 minutes in the background) the cursor is below this browser's last push, and a copy
    taken in between has lost that push while its records are marked sent (as on Android, whose
    `highest_own_id` this is; SPEC 7 names only the cursor, reported as a contract gap). The
    browser marks every record it holds to be sent again as it is (as for `no_space`), sets its
    cursor to 0 and `highestOwnId` to 0 (after marking, so stopping in between cannot leave a
    cursor of 0 with nothing marked), forgets `skippedFrom` and reads everything again, a
    snapshot first if there is one, its own batches included (`readOwn`, as on Android: each
    marks clean what the post box still has, so mostly what it lost is sent); once per sync run.
    Only a number counts: a post box that sends no `last` (built before it) is never taken for
    one that forgot.
24. **Device names in snapshots** (SPEC 2): every snapshot part carries `names`, the names of
    every device this browser knows (its own included). Names are kept from a delta's or part's
    `name` and from a part's `names` for the devices list; a part's own `name` wins over what
    another device's `names` says, this browser's own entry is never taken from others, and
    entries that are not text (or not a device id) are skipped.
25. **Continue from another device** (`lib/continue.js`, the phone's rule; its KDoc is the
    specification). Offered: another device's newest live watch by `l` (never `u`: joining
    re-versions every record with `u` = `l`), at most 60 minutes old and 5 minutes ahead, that
    would continue (resume rule), newer than anything watched on this browser and not playing
    here (YouTube tabs making sound, `tabs.query({audible})`, no extra permission). Only the 5
    newest live watchings are looked at (`CONTINUE_CANDIDATES`, as the phone's `CANDIDATES`;
    change both together), and nothing is offered while not syncing. The X, and opening the
    card or line, keep `continueDismissed` = `<videoId>@<l>` in `storage.local` (not synced); it
    hides that watching and older ones, so a dismissal never brings up an older video, and a
    newer watching is a new offer. A message sent as a page unloads can be lost (about 1 in 3 in
    the end-to-end test), so a plain click waits for the answer, then navigates (library:
    `location.assign`; popup: `tabs.create`, then `window.close`). The background keeps the 5
    newest watchings for the popup and drops them in `announceChange` (watch, clear) and around
    start, join and stop (`markForJoining` re-makes records without announcing): add a drop to
    any new path that writes watch records without announcing. No badge, nothing in YouTube's
    pages, no timers: Home's 30 s status tick moves "N min ago" on and drops the offer after the
    hour. Home keeps its uploads heading (`data-anchor`) in place when a redraw adds or removes
    something above it while scrolled.
    Judged by where the video was left (`continueAt`: `resumeAt(p, n, p / n, m)`), not by its
    furthest point `f`, so a video once watched to the end and now stopped at 4:00 of 20:00 on
    another device is offered; a record marked `short: true` (a YouTube Short) is never offered.
    `test/continue.test.mjs` has the phone's `ContinueRuleTest` cases.
26. **Local history on phones** (SPEC 3 and 4, December 2026): the phone keeps history it
    imported from other apps or Google Takeout and last watched more than 90 days before the
    import out of sync, so an import of any size works with sync on. The extension has no
    import, holds no local history and needs no change: those videos never arrive here. Joins,
    snapshots, clears and merges work as before (a `watch` clear from this browser also removes
    them on the phone, as it would if they synced: a clear made before the phone imported them
    does not; when the phone watches one again, or receives a record
    of it, it becomes an ordinary record and arrives as any watch). The phone's 25,000-record
    budget counts only what syncs, so a browser joining that phone's library sees at most that.

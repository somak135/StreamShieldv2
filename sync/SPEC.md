# StreamShield library sync, version 1

The library (history and resume positions, subscriptions, likes, Watch later, playlists,
feedback, searches) is kept in step between a person's devices: phones (the Android app) and
computers (the browser extension). There is no account. Devices that share one **sync secret**
form a **space**; they exchange encrypted **batches** of records through a small **post box**
(a Cloudflare Worker with a D1 database, `sync/server/`) that stores what it cannot read.

This document is the contract between the three implementations: the post box
(`sync/server/`, JavaScript), the Android app (`app/src/main/java/com/example/sync/`, Kotlin) and
the extension (`extension/`, JavaScript). `sync/test-vectors.json` holds cases that every
implementation's tests must pass, so they provably agree.

## 1. Keys and identifiers

- **Sync secret `S`**: 32 random bytes, made by the first device ("Start syncing"). It never
  reaches the post box. It is stored outside every backup (Android: `sync.xml`, left out of Auto
  Backup and device transfer like `gemini_key.xml`; extension: `storage.local`, never
  `storage.sync`).
- Derived with HKDF-SHA256 (RFC 5869), `salt = UTF-8 "streamshield-sync-v1"`, `ikm = S`:
  - `spaceId = base64url(HKDF(info="space", L=16))` (22 characters, no padding);
  - `authToken = base64url(HKDF(info="auth", L=32))`; the post box stores only
    `lower-hex(SHA-256(UTF-8 authToken))`;
  - `encKey = HKDF(info="enc", L=32)`, an AES-256-GCM key.
- **Device id**: 16 random bytes, base64url (22 characters), made per install. Not a secret.
  Every device also has a **name** shown to the user ("Pixel 9 Pro", "Chrome on Windows").
- base64url is RFC 4648 §5 without padding; base64 (in batch bodies) is standard with padding.

## 2. Sealing

`seal(key, aad, bytes) = base64( nonce(12 random bytes) || AES-256-GCM(key, nonce, aad, bytes) )`
with the 16-byte tag at the end of the ciphertext. `open` reverses it and fails on any change.

A **batch** is sealed with `encKey` and
`aad = UTF-8 "ss1|" + spaceId + "|" + deviceId + "|" + kind` (`kind` = `delta` or `snapshot`),
over `gzip(UTF-8 JSON)` of:

```json
{"v":1,"device":"<deviceId>","name":"<device name>","at":<ms>,"records":[ ...records ]}
```

A snapshot part also carries `"names": {"<deviceId>": "<device name>", ...}`, the names of every
device the sender knows, so names are not lost when the deltas that brought them are deleted. A
device keeps every name it reads (from `name` and from `names`) for its devices list.

`v` must be 1; a batch with a newer `v` is skipped and the device notes "a newer version of
StreamShield is syncing; update to keep up" (section 4, "Batches from a newer version", says how
it reads them once updated). Unknown record types and unknown fields are ignored (forward
compatibility), and kept when a device re-sends a record. Records of unknown types are stored as
they came and included in the device's snapshots, so a snapshot from an older version never
drops what a newer one sent.

## 3. Records

Every record has:

| Field | Meaning |
|---|---|
| `t` | type (below) |
| `k` | key within the type |
| `u` | when this version was made, ms since 1970 (the device's clock) |
| `d` | device id that made this version |
| `x` | `true` = deleted (a tombstone); type fields may then be absent |

**Last writer wins**: of two versions of the same `(t, k)`, the one with the larger `u` wins;
equal `u`: the larger `d` (plain string comparison) wins. Merging is commutative, associative and
idempotent, so batches can arrive in any order, twice, or through a snapshot. A device keeps the
winning version's `(u, d, x)` for every record it knows (Android: table `sync_records`).

Types:

- **`watch`**, key = video id. A watched video and where it stands.
  `p` position (s), `n` duration (s), `f` furthest fraction watched (0..1), `f0` first watched
  (ms), `l` last watched (ms), `m` music, `plays` and `heard` (maps device id → number: times
  started, seconds actually played on that device), `ti` title, `ci` channel id, `cn` channel name,
  `short` (optional, see below).
  Merging two live versions is **not** plain last-writer-wins:
  - `p`, `n`, `l`, `u`, `d` from the winner (larger `u`, i.e. the newer watching);
  - `f` = max; `f0` = min of the non-zero values; `m` = or; `short` = or (present if either
    version has it);
  - `plays`, `heard`: per device id, the max (each device only ever raises its own count);
  - `ti`, `ci`, `cn`: the winner's, or the other's where the winner's is empty.
  A tombstone (removed from history) wins or loses by `(u, d)` like any record; a later watch
  brings the video back. When a live version wins over a tombstone, its own fields are taken as
  they are (counts from before the removal are not brought back).
- **`sub`**, key = channel id. `name`, `at` (subscribed at, ms). Tombstone = unsubscribed.
- **`fb`**, key = `<TYPE>:<target id>` with `TYPE` one of `NOT_INTERESTED`, `HIDE_CHANNEL`,
  `DISLIKED`. `tt` target type (`video` / `channel`), `at` (ms). Tombstone = taken back.
- **`pl`**, key = playlist id: `WATCH_LATER` and `LIKED` for the built-in lists, otherwise a
  random id (16 random bytes, base64url) given when the playlist is made. `name`, `kind`
  (`VIDEO` / `MUSIC`), `at` (created, ms). Tombstone = deleted (never for the built-in lists).
- **`pli`**, key = `<playlist id>|<video id>`. `pos` (number; lower first, equal → older `at`
  first), `at` (added, ms), and the video's `ti`, `ci`, `cn`, `n`, `m`, `short` (optional, see
  below). Tombstone = removed.
  Liking a video is membership of `LIKED`; Watch later is membership of `WATCH_LATER`.
  An item whose playlist is a tombstone is not shown; it reappears only if the playlist does.
- **`search`**, key = the query as typed, trimmed. `at` (last used, ms). Tombstone = deleted.
- **`clear`**, key = a type name (`watch` or `search`): "all of that type was cleared at `u`".
  Every record of that type with `u` below the clear's `u` counts as a tombstone (on arrival and
  when the clear arrives). Merged by the larger `u`. A clear whose key is another type is kept
  and passed on but not applied (a later version may define it). A `watch` clear also removes a
  device's local history (section 4) that it would remove if those entries synced: an entry
  counts with the larger of its `l` and the time it became local history on a device that was
  syncing then (section 4).

**`short`** (in `watch` and `pli`; added December 2026): `true` when the device knows the video is
a YouTube Short (the Android app: liked, disliked or saved in its Shorts tab or at a `/shorts/`
address, or a subscription upload its feed links as `/shorts/`; the app's "For you" counts a
Short's like and dislike half). It is written only when `true`: absent means "not known
to be a Short", and a device treats any other value as absent (and may drop it). A device that
does not know the field keeps it as an unknown field (section 2), so versions made before this
field and devices that do not set it (the extension) need no change. Being a Short never ends:
a device that knows it keeps it for the video, but each record's version keeps its own content
(a `watch` made before the video was known to be a Short has no `short` until its next version).
A device that kept `short` as an unknown field and then learns the field marks those videos once.
`fb` records carry no `short` (and no video details): a dislike counts half only on a device that
knows the video as a Short. A Short disliked in the app's Shorts tab has no `watch` or `pli`
record, so other devices know nothing of its channel and their "For you" is not lowered by it
(only the video itself is left out there), as for any disliked video they have no record of.

**Local history** (December 2026): a device may keep watched videos it imported from another app
or service out of sync (section 4, "Local history"). No record exists for them: to the other
devices they are not there. A `watch` record for such a video that arrives merges with it as a
live version of the receiving device with `u` = its `l` and `d` = that device (as section 4
marks a record when joining), by the `watch` rules above (`p`, `n`, `l` from the larger `u`, the
larger `f`, its plays counted as that device's), and a newer tombstone removes it. From then on
it is an ordinary record.

Times inside records (`at`, `l`, `f0`) are the user-visible times; `u` is only for merging. A
device that changes a record sets `u = max(now, previous u + 1)`, so a slightly slow clock cannot
make its own new change lose to its own old one. A change to a `watch` or `search` record is
also made newer than that type's `clear` (`u = max(…, clear u + 1)`), and a new `clear` newer than
every record of its type the device holds, so clocks that differ between devices can neither hide
a new watch behind an old clear nor leave history a new clear should remove.

## 4. What a device does

- **Local changes**: every change to a synced table marks the record dirty and gives it a new
  `(u, d = this device)`. Playback progress is written every 15 s as before; only the latest
  state is sent.
- **Push**: dirty records are read back as they are now (a missing row → tombstone), sent in
  delta batches of at most 500 records, and marked clean once the post box has stored them
  (unless they changed again meanwhile). When: about 30 s after a change while the app is open,
  when the app goes to the background, and from a background job (Android WorkManager about
  every hour with a network; the extension every 15 minutes and when a page is opened).
- **Pull**: on start and when the app comes to the front, before the push, from the background
  job: fetch batches after the device's **cursor** (the highest batch id applied), apply them,
  advance the cursor. A device skips its own batches, except after joining (and after reading
  from 0 again, section 7): until a pull reaches the end it applies its own deltas too, so
  removals it made earlier in this space, which it forgot on joining, win again over older
  versions from other devices, and what the post box already holds is not sent again.
- **Apply**: merge each record with the local one (section 3); if the result differs from the
  local row, write the local tables accordingly **without** marking it dirty. Remote watch
  counts (`heard` of other devices) add to the play log totals the recommendations use
  (Android: table `sync_heard`), so "For you" learns from every device.
- **Joining with an existing library** (and starting a new space): every live local record
  (local history excepted, below) is marked dirty with `u` = its own time (`l`, `at`, ...) and
  `d` = this device, then pushed;
  nothing is lost on either side. **Joining only adds**: the device first forgets its own
  tombstones and `clear` records (removals made before it joined this space) and never sends
  them; they would remove the space's records on every device. The space's own `clear` records
  do apply to the joining device's history like any other: after "Clear history" in a space,
  history older than that clear stays out of it, whichever device brings it. A device never
  sends two contents under one version `(u, d)`: joining again a space it synced with before,
  a record that changed since it stopped syncing is sent under a version above every one of it
  this device sent (Android: max(own time, old `u` + 1); the extension, whose local changes get
  a new `u` also while not syncing: max(own time, current `u`) for a version it made), and an
  unchanged record may keep its version as it is. The marking is done before the device saves
  `S` and starts syncing, so a marking cut short leaves it not syncing and is done again when
  the user starts or joins again.
- **Snapshots**: every 7 days, or after 2,000 deltas since the last snapshot, a device uploads
  its whole state (every record, tombstones and clears included; not its local history) as a
  snapshot: one to four parts, each at most 1.5 MB sealed, sent with `base` = its cursor after
  its last pull and push. The post box then deletes deltas with id ≤ `base`. A state that does not fit in four
  parts is not sent (the device notes it in Diagnostics and tries again at the next occasion).
  Tombstones older than 365 days are left out of snapshots.
- **Local history** (December 2026; the Android app, which imports other apps' and Google
  Takeout's history): watched videos a device imported whose `l` is more than 90 days before the
  import (imported history without viewing times counts as older) may stay on that device, out
  of sync. The device makes no record for them and never sends them (no tombstone either when
  one is removed from its history), leaves them out of joins and of its snapshots, and does not
  count them against its size limits. They stay in its history, resume positions,
  recommendations and backup files. Such an entry becomes an ordinary one when the video is
  watched again on that device (a local change: a new version as usual) or when a `watch` record
  for it arrives (merged as section 3 says; the result is stored as any applied record and sent
  if it differs from the incoming one). A `watch` `clear`, from any device, removes them as it
  would if they synced: an entry made local history while the device syncs keeps that time (the
  `u` its version would have had: the device's time, after its `watch` clear), and a clear
  removes it only when its `u` is above both that time and the entry's `l`; an entry made local
  history while the device does not sync counts by its own `l` (as joining marks a record). So
  a clear made before a syncing device imported (arriving late, or brought back when that
  device joins again) leaves it, as it leaves that import's other history; the device's own
  Clear history removes it. Imported history from the last 90 days, and everything else an
  import brings (subscriptions, playlists, searches), syncs as usual. Other devices need to do
  nothing: they never see local history. A device without imports (the extension) has none.
- **Catching up from a snapshot**: every pull answer names the latest complete snapshot. When
  its `base` is greater than the `after` the device sent (its cursor), deltas the device has not
  seen may have been deleted, so it fetches that snapshot, applies it like any batch, sets its
  cursor to the snapshot's `base`, and goes on pulling deltas after it. A new device (cursor 0)
  therefore starts from the snapshot. A device's own snapshot has `base` = its cursor and is
  never fetched back. (`oldest` in the answer is for information only: batch ids are not
  consecutive, so comparing a cursor with it says nothing.)
- **Batches from a newer version** (section 2): a device that skips a delta because its `v` is
  newer still moves its cursor past it, but remembers `skippedFrom` = the smallest id it skipped
  that way and `skippedBy` = the newest `v` it understood then. A snapshot it fetched and cannot
  read for the same reason: it applies nothing from it, sets `skippedFrom` = min(`skippedFrom`,
  cursor + 1), sets its cursor to the snapshot's `base` and goes on with the deltas after it.
  While `skippedFrom` is set the device sends no snapshot (its own would delete batches it never
  read, or replace a newer device's snapshot with a poorer one) and shows the update note; it
  goes on pushing deltas. When it starts with code that understands a newer `v` than
  `skippedBy`, it sets its cursor to min(cursor, `skippedFrom` − 1) and forgets `skippedFrom`, so
  it reads those batches (or the snapshot that replaced them) again; merging is idempotent.

## 5. Post box HTTP API

All bodies are JSON (`Content-Type: application/json`), UTF-8. Errors are
`{"error": "<code>"}` with a 4xx/5xx status. Authenticated calls carry
`Authorization: Bearer <authToken>` and `X-Device: <deviceId>`; the post box checks
`SHA-256(authToken)` against the space's stored hash (constant-time) and answers 401
`unauthorized` otherwise, 404 `no_space` for an unknown space.

- `PUT /v1/spaces/{spaceId}`: create the space (body `{}`; the token is taken from the
  `Authorization` header and its hash stored). 201 when created, 200 when it exists with the
  same token hash, 409 `exists` otherwise. At most 10 new spaces per IP address (IPv6: per
  /64) per day, and at most 20 on the whole post box in any 24 hours (`NEW_SPACES_PER_DAY` can
  raise it): 429 `rate_limited`. A space no device has used for 180 days is deleted with
  everything in it (its devices then get 404 `no_space`; section 7).
- `POST /v1/spaces/{spaceId}/batches`: store a batch. Body
  `{"kind":"delta","blob":"<sealed>"}` or
  `{"kind":"snapshot","blob":"<sealed>","group":"<random id>","part":0,"parts":3,"base":1234}`.
  `blob` at most 1,500,000 characters, a snapshot at most 4 parts (413 `too_large`). A space
  holds at most 50 MB of blobs and the whole post box 400 MB (507 `space_full`; a snapshot that
  frees at least as much as it adds is still accepted, so a full space can be compacted). A
  snapshot whose `base` is above the highest batch id the post box holds is refused (400
  `bad_request`): a device's cursor is never above it. Answer `{"id": <batch id>}`; ids grow
  strictly and are never reused, even after a space was deleted and made again (one counter for
  the whole post box). When the last part of a snapshot group arrives, the group becomes the
  space's latest complete snapshot and the post box deletes deltas with id ≤ `base` and older
  snapshot groups.
- `GET /v1/spaces/{spaceId}/batches?after={cursor}&limit={n}` (`n` ≤ 200, default 100): deltas
  with id > cursor in id order: `{"batches":[{"id":..,"device":"..","kind":"delta","blob":"..",
  "at":<ms>}], "more": true|false, "oldest": <smallest delta id kept, or null>,
  "last": <the highest batch id the post box has ever given out, in any space>,
  "snapshot": {"group":"..","base":..,"parts":..} | null}`. An answer holds at most about
  4,000,000 blob characters (a single larger batch is still sent alone); `more` says to ask again.
- `GET /v1/spaces/{spaceId}/snapshot`: the latest complete snapshot,
  `{"group":"..","base":..,"parts":[{"part":0,"device":"..","blob":".."}, ...]}` or 404
  `no_snapshot`.
- `GET /v1/spaces/{spaceId}/devices`: `{"devices":[{"device":"..","first":<ms>,"last":<ms>}]}`
  (every authenticated call updates the caller's `last`).
- `PUT /v1/rendezvous/{rid}` (no auth): body `{"pub":"<base64url>","blob":"<sealed>"}`, at
  most 4 KB, kept 10 minutes, one per `rid` (409 `exists`).
  `GET /v1/rendezvous/{rid}`: that body once, then deleted; 404 `not_found` before it exists.
  At most 60 counted rendezvous calls per IP address per 10 minutes (429): a `PUT`, and a `GET`
  that hands a body over, count; a `GET` that finds nothing yet does not, so a new device can
  poll every 2 s for its 10 minutes. Once an address has used its 60, every rendezvous call from
  it gets 429 until the window ends (a refused poll does not take the body).
- `GET /v1/health`: `{"ok":true,"v":1}`.
- CORS: every answer has `Access-Control-Allow-Origin: *` and answers `OPTIONS` preflights
  (allowing `Authorization`, `X-Device`, `Content-Type`), so the extension can call it.

## 6. Pairing

Each person's devices use their own post box. The published builds have none built in (other
people use StreamShield); a build for one's own use or tests may have one (Android
`BuildConfig.SYNC_URL`, the extension's `SYNC_URL` build setting), which an entered address
replaces. The first device gets its address one of two ways: the Android app makes a post box
in the person's Cloudflare account with an API token they paste (app/.../sync/CloudflareSetup.kt,
docs/SYNC.md), or the person enters the address of one they have. Every QR code carries the
address, so a phone that joins by scanning an invitation needs no setting. A browser joins by
showing its own join code, which needs an address for the rendezvous: it asks for the address
once (the phone shows it under Settings → Sync → Post box); the answer then names the space's
post box (`url` below).

- **Start syncing** (first device): make `S`, `PUT` the space, mark everything dirty, push.
- **Invite** (an existing device shows a QR code; a new device scans it): the QR holds
  `ss-sync:1:invite:<base64url(UTF-8 post box URL)>:<base64url(S)>`. It is shown only on request
  and hidden after 2 minutes or when the screen is left.
- **Join with a code** (the new device shows a QR code; an existing *phone* scans it; for
  computers, which cannot scan): the new device makes an ECDH P-256 key pair and a rendezvous id
  `rid` (16 random bytes, base64url), shows
  `ss-sync:1:join:<base64url(UTF-8 post box URL)>:<rid>:<base64url(uncompressed public key, 65 bytes)>`
  and asks `GET /v1/rendezvous/{rid}` every 2 s for up to 10 minutes. The scanning device makes
  its own P-256 key pair, computes the shared secret `Z` (the x coordinate, 32 bytes), derives
  `k = HKDF-SHA256(ikm=Z, salt=UTF-8 rid, info="ss-join", L=32)` and
  `PUT /v1/rendezvous/{rid}` `{"pub": base64url(its public key), "blob": seal(k, aad=UTF-8
  "ss1-join|" + rid, UTF-8 JSON {"s": base64url(S), "url": "<post box URL>", "from": "<its
  name>"})}`. The new device derives the same `k` and opens the blob.
- **Check code** (join with a code only): both devices derive
  `c = HKDF-SHA256(ikm=Z, salt=UTF-8 rid, info="ss-join-check", L=4)` and show
  `uint32_big_endian(c) mod 1,000,000` as six digits with a space in the middle (`752 218`). The
  scanning device shows it once its `PUT` succeeded ("Check that the computer shows 752 218").
  The new device shows its own after opening the blob and joins only when the user confirms that
  the two match; if they say no, it forgets what it received. Someone else who saw the join QR
  and answered first would have given the new device another code (the phone's `PUT` then gets
  409 `exists`, shown as "This code was already used. Make a new one on the computer.").
  An invite QR holds `S` itself, so whoever scans it joins; it needs no check code.
- Joining: mark the local library (section 4, "Joining with an existing library": its own
  removals forgotten, live records with their own times), then pull everything (snapshot first
  if there is one) and push. Marking before the pull gives the same result as after it, since
  merging does not depend on order, and nothing local can be missed.
- **Stop syncing on this device**: forget `S`, cursor and dirty marks; the library stays.

## 7. Limits and failure

- No connection, a post box error or a full space: the device keeps working on its own data
  and keeps its dirty marks; it tries again at the next occasion. The status shows the last
  successful sync and the last error in plain words.
- A batch that cannot be opened (wrong key, damaged) is skipped and counted in Diagnostics.
- 404 `no_space` (the post box deleted a space unused for 180 days, or lost it): the device
  marks every record it holds to be sent again with the version it has, tombstones and clears
  included (these removals belong to this space: not the joining rule of section 4), then sets
  its cursor to 0, creates the space again with the same `S` (`PUT`, same id and token) and
  pushes. Marking first means a reset cut short is done again at the next sync. Batch ids are
  never reused (not even across spaces), so the space's other devices, whose cursors are below
  the new ids, pick the new batches up as usual.
- A post box that lost its database or was restored from an older copy gives out ids again from
  a lower number. A device keeps the highest id the post box gave its own uploads (deltas and
  snapshot parts; reset with its cursor), since its cursor stays below its last push until the
  next pull. When its cursor or that id is above an answer's `last`, it marks every record as
  for `no_space`, sets its cursor to 0 and pulls everything (making the space again only if the
  post box says `no_space`), so the post box gets back what it lost. This sees the loss only
  until new uploads lift `last` again above what the device holds; a device that does not sync
  in that time misses it. So after restoring the post box's database from an older copy, or
  making it anew, stop syncing on every device, then start on one and join from the others (the
  post box's README says so).
- Nothing about the library is ever sent unencrypted. The post box sees space ids, device ids,
  sizes, times and IP addresses.

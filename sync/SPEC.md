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

`v` must be 1; a batch with a newer `v` is skipped (kept on the server) and the device notes
"a newer version of StreamShield is syncing; update to keep up". Unknown record types and
unknown fields are ignored (forward compatibility), and kept when a device re-sends a record.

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
  started, seconds actually played on that device), `ti` title, `ci` channel id, `cn` channel name.
  Merging two live versions is **not** plain last-writer-wins:
  - `p`, `n`, `l`, `u`, `d` from the winner (larger `u`, i.e. the newer watching);
  - `f` = max; `f0` = min of the non-zero values; `m` = or;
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
  first), `at` (added, ms), and the video's `ti`, `ci`, `cn`, `n`, `m`. Tombstone = removed.
  Liking a video is membership of `LIKED`; Watch later is membership of `WATCH_LATER`.
  An item whose playlist is a tombstone is not shown; it reappears only if the playlist does.
- **`search`**, key = the query as typed, trimmed. `at` (last used, ms). Tombstone = deleted.
- **`clear`**, key = a type name (`watch` or `search`): "all of that type was cleared at `u`".
  Every record of that type with `u` below the clear's `u` counts as a tombstone (on arrival and
  when the clear arrives). Merged by the larger `u`.

Times inside records (`at`, `l`, `f0`) are the user-visible times; `u` is only for merging. A
device that changes a record sets `u = max(now, previous u + 1)`, so a slightly slow clock cannot
make its own new change lose to its own old one.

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
  advance the cursor. A device skips its own batches.
- **Apply**: merge each record with the local one (section 3); if the result differs from the
  local row, write the local tables accordingly **without** marking it dirty. Remote watch
  counts (`heard` of other devices) add to the play log totals the recommendations use
  (Android: table `sync_heard`), so "For you" learns from every device.
- **Joining with an existing library**: every local record is marked dirty with `u` = its own
  time (`l`, `at`, ...) and `d` = this device, then pushed; nothing is lost on either side.
- **Snapshots**: every 7 days, or after 2,000 deltas since the last snapshot, a device uploads
  its whole state (every record, tombstones and clears included) as a snapshot: one or more
  parts, each at most 1.5 MB sealed, sent with `base` = its cursor after its last pull and
  push. The post box then deletes deltas with id ≤ `base`. A device whose cursor is below the
  oldest delta the post box still has (it reports `oldest`) fetches the latest complete
  snapshot, applies it, sets its cursor to that snapshot's `base`, then fetches deltas after it.
  Tombstones older than 365 days are left out of snapshots.

## 5. Post box HTTP API

All bodies are JSON (`Content-Type: application/json`), UTF-8. Errors are
`{"error": "<code>"}` with a 4xx/5xx status. Authenticated calls carry
`Authorization: Bearer <authToken>` and `X-Device: <deviceId>`; the post box checks
`SHA-256(authToken)` against the space's stored hash (constant-time) and answers 401
`unauthorized` otherwise, 404 `no_space` for an unknown space.

- `PUT /v1/spaces/{spaceId}`: create the space (body `{}`; the token is taken from the
  `Authorization` header and its hash stored). 201 when created, 200 when it exists with the
  same token hash, 409 `exists` otherwise. At most 10 new spaces per IP address per day
  (429 `rate_limited`).
- `POST /v1/spaces/{spaceId}/batches`: store a batch. Body
  `{"kind":"delta","blob":"<sealed>"}` or
  `{"kind":"snapshot","blob":"<sealed>","group":"<random id>","part":0,"parts":3,"base":1234}`.
  `blob` at most 1,500,000 characters (413 `too_large`). A space holds at most 50 MB of blobs
  (507 `space_full`). Answer `{"id": <batch id>}`; ids grow strictly within a space. When the
  last part of a snapshot group arrives, the group becomes the space's latest complete snapshot
  and the post box deletes deltas with id ≤ `base` and older snapshot groups.
- `GET /v1/spaces/{spaceId}/batches?after={cursor}&limit={n}` (`n` ≤ 200, default 100): deltas
  with id > cursor in id order: `{"batches":[{"id":..,"device":"..","kind":"delta","blob":"..",
  "at":<ms>}], "more": true|false, "oldest": <smallest delta id kept, or null>,
  "snapshot": {"group":"..","base":..,"parts":..} | null}`.
- `GET /v1/spaces/{spaceId}/snapshot`: the latest complete snapshot,
  `{"group":"..","base":..,"parts":[{"part":0,"device":"..","blob":".."}, ...]}` or 404
  `no_snapshot`.
- `GET /v1/spaces/{spaceId}/devices`: `{"devices":[{"device":"..","first":<ms>,"last":<ms>}]}`
  (every authenticated call updates the caller's `last`).
- `PUT /v1/rendezvous/{rid}` (no auth): body `{"pub":"<base64url>","blob":"<sealed>"}`, at
  most 4 KB, kept 10 minutes, one per `rid` (409 `exists`).
  `GET /v1/rendezvous/{rid}`: that body once, then deleted; 404 `not_found` before it exists.
  At most 60 rendezvous calls per IP address per 10 minutes (429).
- `GET /v1/health`: `{"ok":true,"v":1}`.
- CORS: every answer has `Access-Control-Allow-Origin: *` and answers `OPTIONS` preflights
  (allowing `Authorization`, `X-Device`, `Content-Type`), so the extension can call it.

## 6. Pairing

The post box address comes with each build (Android `BuildConfig.SYNC_URL`, the extension's
build setting) and can be changed in an advanced setting; every QR code carries it too.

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
  name>"})}`. The new device derives the same `k`, opens the blob and joins.
- After joining: pull everything (snapshot first if there is one), then mark the local library
  dirty (section 4) and push.
- **Stop syncing on this device**: forget `S`, cursor and dirty marks; the library stays.

## 7. Limits and failure

- No connection, a post box error or a full space: the device keeps working on its own data
  and keeps its dirty marks; it tries again at the next occasion. The status shows the last
  successful sync and the last error in plain words.
- A batch that cannot be opened (wrong key, damaged) is skipped and counted in Diagnostics.
- Nothing about the library is ever sent unencrypted. The post box sees space ids, device ids,
  sizes, times and IP addresses.

# StreamShield sync post box

The post box is a small Cloudflare Worker with a D1 database that keeps the encrypted library
batches a person's devices exchange (see [../SPEC.md](../SPEC.md), sections 4 and 5). It never
sees the sync secret or the library: only space and device ids, sizes, times and IP addresses.

Files: `src/index.js` (the Worker, plain JavaScript, no framework), `src/limits.js` (sizes and
rate limits), `src/address.js` (the address rate limits count by), `migrations/` (tables:
`0001_init.sql`; `0002_totals.sql` adds byte counting by the database and the post box's
total), `src/schema.js` and `src/migrations.js` (the post box makes its own tables, below),
`wrangler.toml`, `test/` (Vitest in the Workers runtime).

**It makes its own tables.** On its first request a post box applies the migrations its database
does not have (`src/schema.js`, from the statements in `src/migrations.js`) and records them in
`d1_migrations` exactly as `wrangler d1 migrations apply` does, so either way works and neither
applies one twice. A post box set up by the app, or by Cloudflare's Deploy button, runs no
migrations itself. After adding or changing a file in `migrations/`, run `npm run schema`
(test/schema.test.js fails until `src/migrations.js` matches). The app uploads the post box's
files itself: copy `src/*.js` into `app/src/main/assets/postbox/` after any change
(PostBoxBundleTest in the app fails until they match).

Opening the post box's address in a browser shows a short page with the address to enter in
StreamShield.

## Run it on this computer

Needs Node.js 22.19 or later (wrangler 4.177's minimum; tested with Node 26) and npm. No
Cloudflare account is needed.

```sh
cd sync/server
npm ci                    # installs the pinned wrangler, vitest and @cloudflare/vitest-plugin
npm run db:migrate:local  # creates the tables in a local D1 database (.wrangler/state)
npm run dev               # serves http://localhost:8787 (all interfaces)
curl http://localhost:8787/v1/health      # {"ok":true,"v":1}
```

An Android emulator reaches it at `http://10.0.2.2:8787` (Android refuses plain `http` unless
the debug build allows cleartext traffic to that address). On another port:
`npx wrangler dev --local --port 8799 --ip 0.0.0.0` (`npm run dev -- --port …` does not work,
the script already sets the port). While it runs, other devices on the same network can reach
it too. The local database survives restarts; delete `.wrangler/` to start empty.

## Tests

```sh
cd sync/server
npm ci
npm test
```

The tests run inside the Workers runtime (Miniflare) with a fresh local D1 database to which
`migrations/` is applied (`test/setup.js`). They load `../test-vectors.json` (the `keys` case:
the stored hash of `keys.authToken` must be `keys.authTokenSha256Hex`; the sealed blobs of the
`seal`, `batch` and `join` cases are stored and must come back unchanged). Time-dependent cases
fix `Date.now()` with Vitest's fake timers.

## Put it on the internet (free Cloudflare account)

StreamShield's builds have no post box built in: whoever syncs needs one. **The app sets it up**
in the person's own free Cloudflare account (Settings → Sync → This is my first device, with a
Cloudflare API key; [docs/SYNC.md](../../docs/SYNC.md), app/.../sync/CloudflareSetup.kt). By
hand, from a computer with Node.js 22.19 or later and this repository (about 10 minutes):

1. Make a free account at <https://dash.cloudflare.com/sign-up> and confirm the e-mail.
2. On the computer, in a terminal:
   ```sh
   cd sync/server
   npm ci
   npx wrangler login --scopes account:read user:read workers:write workers_scripts:write d1:write
   ```
   A browser page opens; sign in and press **Allow**. The `--scopes` list asks only for what the
   post box needs; plain `npx wrangler login` asks for much more (billing, AI, e-mail ...).
   Wrangler then warns that "some expected OAuth scopes" are missing: that is expected.
3. Create the database:
   ```sh
   npx wrangler d1 create streamshield-sync
   ```
   It prints a `database_id` (a long id with dashes). Put it in `wrangler.toml` in place of
   `00000000-0000-0000-0000-000000000000`. In a Git repository others see (a public fork), keep
   it out instead: copy `wrangler.toml` to `wrangler.local.toml` (Git ignores that name), put
   the id there, and add `--config wrangler.local.toml` to every command below.
4. Create the tables in it (optional: the post box makes them on its first request anyway):
   ```sh
   npm run db:migrate:remote
   # or: npx wrangler d1 migrations apply streamshield-sync --remote --config wrangler.local.toml
   ```
5. Publish the Worker:
   ```sh
   npm run deploy
   # or: npx wrangler deploy --config wrangler.local.toml
   ```
   It prints the address: `https://streamshield-sync.<subdomain>.workers.dev`. The first time,
   the account has no `workers.dev` subdomain yet: Wrangler asks whether to register one and for
   its name (any free name; it becomes part of the public address), then "Ok to proceed?". A new
   subdomain can take a few minutes to start working. Changing it later (Cloudflare dashboard)
   changes the address, and every device would have to be given the new one.
6. Check it: open `https://streamshield-sync.<subdomain>.workers.dev/v1/health` in a browser;
   it shows `{"ok":true,"v":1}`.
7. Use it. On the first phone: Settings → Sync → **This is my first device** → **I have a post
   box address** (or Post box → **Change**), enter the address, then tap **This is my first
   device** again. Other phones join with a code (Add a device) and need no setting: every code
   carries the address. In the browser extension: Sync → enter the address, then **Join from
   another device** (docs/SYNC.md, "Add your computer").

Later changes: run step 5 again (the post box applies new migrations itself; step 4 first does no
harm). With `wrangler.local.toml`, keep it the same as `wrangler.toml` apart from its
`database_id` (copy it again after `wrangler.toml` changes), and add `--config
wrangler.local.toml` to the commands below too. The daily
clean-up (`[triggers]` in `wrangler.toml`) is set up by the deploy. On the free plan nothing is
ever charged; if a free daily limit (requests, rows read or written) were reached, requests fail
until the next day and the devices try again. One person's devices use a tiny part of those
limits.

Anyone who learns the address (every sync code holds it) could use the post box. So that nobody
can fill the free database (500 MB), the post box limits itself:

- it holds at most 400 MB of encrypted batches in all, and one space (one person's devices) at
  most 50 MB; past that, devices get "full" and keep their changes until there is room;
- at most 20 new spaces in any 24 hours (10 per internet address a day; for IPv6, per /64
  network); raise it with `NEW_SPACES_PER_DAY` in `wrangler.toml` if many people share it;
- a space that no device has used for 180 days is deleted by the daily clean-up (its devices
  keep their libraries and can start syncing again).

A full post box does **not** empty itself until spaces are unused for 180 days. If the app ever
says the post box is full and you know why (for example a stranger's spaces), see which spaces
are biggest, then delete one (replace `SPACE` with its id from the first command):

```sh
npx wrangler d1 execute streamshield-sync --remote --command "SELECT s.id, s.bytes, datetime(MAX(d.last) / 1000, 'unixepoch') AS last_used, COUNT(d.device) AS devices FROM spaces s LEFT JOIN devices d ON d.space = s.id GROUP BY s.id ORDER BY s.bytes DESC LIMIT 20"
npx wrangler d1 execute streamshield-sync --remote --command "DELETE FROM batches WHERE space = 'SPACE'; DELETE FROM snapshots WHERE space = 'SPACE'; DELETE FROM devices WHERE space = 'SPACE'; DELETE FROM spaces WHERE id = 'SPACE'"
```

Your own space is the one whose `last_used` and number of devices match yours.

**Never restore the database from an older copy** (D1 Time Travel) or delete and make it again
while devices sync with it, unless you then do this on every device: Stop syncing, start
syncing again on one, and join from the others. The devices notice a lost database only for a
while (SPEC section 7); one that was offline then would skip what the others send next. Starting
again this way loses nothing on the devices: each keeps its library and sends it again.

## API

As in SPEC section 5. All answers are JSON with `Access-Control-Allow-Origin: *`;
`OPTIONS` answers 204 for any path. Limits are in `src/limits.js`.

| Call | Answer |
|---|---|
| `GET /v1/health` | `{"ok":true,"v":1}` |
| `PUT /v1/spaces/{spaceId}` | 201 / 200 `{"ok":true}`, 409 `exists`, 429 `rate_limited` (10 new spaces per IP address, IPv6 per /64, per UTC day; 20 on the whole post box in any 24 hours) |
| `POST /v1/spaces/{spaceId}/batches` | 200 `{"id":n}`, 413 `too_large` (blob over 1,500,000 chars, or a snapshot of more than 4 parts), 507 `space_full` (space over 50,000,000 chars, or the post box over 400,000,000) |
| `GET /v1/spaces/{spaceId}/batches?after=&limit=` | `{"batches":[…],"more":…,"oldest":…,"last":…,"snapshot":…}` (`last`: the highest batch id ever given out, in any space; 0 before the first) |
| `GET /v1/spaces/{spaceId}/snapshot` | `{"group","base","parts":[{"part","device","blob"}]}`, 404 `no_snapshot` |
| `GET /v1/spaces/{spaceId}/devices` | `{"devices":[{"device","first","last"}]}` |
| `PUT /v1/rendezvous/{rid}` | 201 `{"ok":true}`, 409 `exists`, 413 `too_large` (over 4096 bytes), 429 |
| `GET /v1/rendezvous/{rid}` | the stored body once, then 404 `not_found` |

Authenticated calls (all `/v1/spaces/…` but `PUT`) need `Authorization: Bearer <authToken>`
and `X-Device: <deviceId>`: 401 `unauthorized` (missing, malformed or wrong token), 400
`bad_request` (missing or malformed `X-Device`), 404 `no_space`.

## Notes

How this post box does what SPEC asks, and decisions where SPEC leaves room:

- **Test package.** `@cloudflare/vitest-pool-workers` is deprecated on npm ("renamed to
  `@cloudflare/vitest-plugin`… will not receive future updates", last release October 2026, only
  for Vitest 4). The tests use its successor `@cloudflare/vitest-plugin` 1.13.2 with Vitest 5.1.2
  and wrangler 4.177.0 (pinned exactly).
- **Rendezvous rate limit.** As SPEC section 5 says, polls that find nothing yet are not
  counted (a joining device polls every 2 s for up to 10 minutes, 300 calls); a `PUT` and a
  `GET` that hands a body over are. Windows are fixed (10-minute and UTC-day blocks), not
  sliding. Storing a body also deletes every expired one, so the table holds at most ten
  minutes of them.
- **Counted addresses.** Rate limits count an IPv4 address as it is and an IPv6 address by its
  /64 (one subscriber usually has a whole /64); `::ffff:a.b.c.d` counts as `a.b.c.d`.
- **Limits for the whole post box** (SPEC section 5; they keep the free database from being
  filled from outside): at most 20 new spaces in any 24 hours (`NEW_SPACES_PER_DAY`; 429
  `rate_limited`, like the per-address limit; refused tries do not use it up), at most
  400,000,000 blob characters in all spaces together (507 `space_full`, like a full space), and
  spaces no device has called for 180 days are deleted by the daily clean-up (with their
  batches, snapshots and devices; a later call gets 404 `no_space`). Someone who makes 20
  spaces a day can still keep others from starting to sync that day, but cannot stop spaces that
  exist.
- **Extra error codes:** 400 `bad_request` (malformed ids, bodies or parameters, `limit` outside
  1..200), 404 `not_found` (unknown path), 405 `method_not_allowed`, 500 `server_error`. An
  invalid space id is 400, not 404.
- **Answers SPEC does not give:** `PUT` space and rendezvous answer `{"ok":true}`; `POST`
  batches answers 200. `PUT` space ignores its body and takes `X-Device` as optional (recorded
  when given). A rendezvous `GET` returns the body exactly as it was put (it must be a JSON
  object with base64url `pub` and a non-empty string `blob`).
- **Batch ids** come from one counter for the whole database: they grow within a space but are
  not consecutive.
- **`last`** in a batches answer is that counter: the highest batch id the post box has ever
  given out, in any space (deltas and snapshot parts). It is SQLite's own record for the
  `AUTOINCREMENT` column (`sqlite_sequence`, a table of two rows), read in the same transaction
  as the page, so it is at least every id sent and the snapshot's `base`. Deleting rows
  (compaction, a dropped snapshot, a deleted space, also one deleted by hand as shown above)
  never lowers it; it is 0 before the first batch and never null. It goes down only when the
  database is lost or restored from an older copy, and that is what it is for: a device whose
  cursor is above it starts again from 0 and sends its library again (SPEC section 7).
- **Paging.** An answer carries at most `limit` deltas and about 4,000,000 characters of blobs
  (always at least one delta), with `more: true` when there are more. Keep asking while `more`.
- **When to fetch the snapshot.** When an answer's `snapshot.base` is greater than the `after`
  the device sent, deltas up to `base` may be gone: the device ignores that page, fetches the
  snapshot, applies it, sets its cursor to `base` and asks for deltas after it. Compare with the
  `after` that was sent, not with a cursor already moved by the page. As SPEC section 4 says,
  `oldest` (smallest delta id kept, null when none) is for information only. `oldest` and
  `snapshot` are read in the same transaction as the batches sent.
- **Snapshot groups.** A group's `parts` and `base` are fixed by its first part (later parts that
  differ: 400). A part sent again answers the id stored the first time, and completes the group
  if all its parts are there but completing failed earlier (the first try got an error).
  `base` may not exceed the highest batch id the post box holds (400). A group has at most 4 parts
  (6 MB sealed; more: 413 `too_large`): `GET /snapshot` sends every part in one answer, at
  about 1.5 ms of CPU per part, and the free plan allows 10 ms of CPU per request. A library
  of tens of thousands of videos fits. After deploying, `npx wrangler tail` shows each
  request's real CPU time. When a group completes:
  if another complete group has a larger `base` it is out of date and deleted (the other already
  covers more); otherwise it becomes the snapshot, and deltas with id <= `base`, the other complete
  groups and unfinished groups with a smaller `base` are deleted. Groups still unfinished a day
  after their first part are deleted by the daily clean-up.
- **Space limit and snapshots.** For a snapshot part the 50 MB (and 400 MB) check subtracts what
  completing the group will delete, so a space filled by deltas, or a full post box, can still be
  compacted. While a snapshot is being uploaded, a space may hold a little more than 50 MB.
- **Byte counts** are kept by the database (`migrations/0002_totals.sql`): storing a batch adds
  its size to its space, and a space's change to the one-row `totals` table, in the statement
  that stores it. The size checks are part of that statement, so batches arriving at the same
  time cannot together go over a limit. Deletions recount the space (one statement).
- **Snapshot download** is sent part by part (never the whole snapshot in memory). If a newer
  snapshot replaces it during the download, the answer is cut off (not valid JSON): ask again.
- **Sizes** are counted in characters of the base64 blobs (equal to bytes stored); rendezvous
  bodies in bytes. Blobs are never decoded or checked beyond their length (low CPU per request).
- **Privacy.** The Worker logs nothing from requests (no headers, tokens or bodies); only
  unexpected errors log their message. `wrangler.toml` does not turn on Workers observability.
  Only `SHA-256(authToken)` is stored.
- Wrangler 4.177 prints a banner recommending Cloudflare's newer `cf` command; the wrangler
  commands above work as they are and `cf` is not used.

Points for SPEC that the post box cannot settle (it cannot read the batches); not changed here:

- **Snapshot size.** SPEC allows at most 4 parts (6 MB sealed), which one `GET /snapshot` sends
  within the free plan's CPU time (see above). For larger libraries SPEC could add
  `GET /snapshot?part=N` (one part per request).

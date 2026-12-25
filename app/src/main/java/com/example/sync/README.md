# Library sync on Android (`com.example.sync`)

The Android side of `sync/SPEC.md`: history and resume positions, subscriptions, likes, Watch
later, playlists, feedback and searches, kept in step with the person's other devices through
an encrypted post box. Stage 1 is the core (engine, crypto, merge, tables); stage 2 wires it into
the app: when it syncs, Settings → Sync, the QR codes, the scanner and the hourly job.

## Files

| File | What it is |
|---|---|
| `SyncEngine.kt` | The public API (KDoc at the top): start, invite, join with a code, sync, stop, status. |
| `SyncController.kt` | The app's side (stage 2): when to sync, `SyncUiState` for Settings, the Settings actions, scanned codes routed by kind. |
| `SyncScheduleRule.kt` | When the app syncs on its own (pure; timings in `Timing`), including `pushOnPlaybackStopped`. |
| `ContinueRule.kt` | Which video to offer as "Continue on another device" (pure; KDoc is the rule; the extension's `lib/continue.js` is the same). |
| `SyncWorker.kt` | The hourly WorkManager job (with a network), on while sync is on. |
| `SyncClipboard.kt` | "Paste a code" and "Copy code": `SyncPaste` holds the decisions (empty / not a code / a code; clear after a paste only if the clipboard still holds it; whether a copied code is still there) and the sensitive clip; `SyncClipboard` reads only on a tap, clears a pasted code, and takes a copied invitation off again when `SyncController.codeHidden` reports it hidden, never clearing something copied since. |
| `SyncScanner.kt`, `SyncScanActivity.kt` | The code scanner: ZXing's open-source camera screen (zxing-android-embedded), upright. `MainActivity` asks for the camera only when a scan starts, then opens it; `SyncScanner` holds the decisions (start, refusal message, outcome) and the scan options (QR only, no beep). |
| `SyncRecorder.kt` | What the library reports after each change; `SyncRecorder.None` without sync. |
| `SyncLibrary.kt` | Records read back from the library tables, merged records applied to them, join marks, snapshots. |
| `SyncMerge.kt` | Last writer wins, the watch merge, clears (pure). |
| `SyncRecord.kt` | A record (`t`, `k`, `u`, `d`, `x` + body, unknown fields kept); types and fields. |
| `SyncCodec.kt` | Batch JSON, sealed batches, QR payloads, the join payload. |
| `SyncCrypto.kt` | HKDF-SHA256, space keys, AES-256-GCM seal/open, gzip, ECDH P-256. |
| `SyncBase64.kt`, `SyncJson.kt` | Small strict codecs (API 24 has no `java.util.Base64`; records need no org.json). |
| `SyncClient.kt` | The post box HTTP API (OkHttp, org.json). |
| `SyncState.kt` | The `sync` SharedPreferences file (secret, device id and name, cursor, counters, last error). |
| `SyncEntities.kt` | Room tables `sync_records`, `sync_playlist_ids`, `sync_heard` and `SyncDao` (database version 5). |

Outside the package: `data/AppDatabase.kt` (version 5, `MIGRATION_4_5`), `OfflineDao.listenedTotals`
(adds other devices' seconds), `LibraryRepository` and `BackupManager` (call the recorder),
`LibraryDao` (playlist order ties broken by `addedAt`), `res/xml/backup_rules.xml` and
`data_extraction_rules.xml` (`sync.xml` stays on the phone). Stage 2: `ui/StreamShieldViewModel.kt`
(the engine, the recorder, a `SyncController`, `syncState`), `MainActivity.kt` (the scanner, the
test builds' broadcast), `ui/screens/SyncSettings.kt` (the Sync card and its sheets),
`ui/components/QrCode.kt` (zxing), `data/UserPreferencesRepository.kt` (`syncServerUrl`, in
backups), `res/xml/network_security_config.xml` (Android's defaults, the phone's builds) and
`network_security_config_local.xml` (test builds: cleartext also to 10.0.2.2 and localhost, for
a post box on the PC) and `app/build.gradle.kts` (`BuildConfig.SYNC_URL` from `-PsyncUrl`; the
manifest placeholder that picks the network config).

## How the app uses it

```kotlin
val engine = SyncEngine.getInstance(context)            // one per process (ViewModel and worker)
val library = LibraryRepository(db.libraryDao(), engine.recorder)
val backup = BackupManager(db, prefs, engine.recorder)
val sync = SyncController(engine, viewModelScope, serverUrl, scheduleBackground = { SyncWorker.schedule(app, it) },
    notify = ::showBanner, codeShown = { /* test builds log it */ },
    historyCleared = { before -> /* forget the For you and Music logs and Home's topics before it */ })
sync.onAppVisible(true / false)                          // from setAppVisible (onStart / onStop)
sync.start(); sync.onScanned(text); sync.showInvite(); sync.loadDevices(); sync.syncNow(); sync.stop()
sync.state                                               // SyncUiState for Settings → Sync
```

When it syncs (`SyncScheduleRule`): 5 s after the app starts (a video opened at once comes
first), on coming to the front unless a sync started less than 30 s ago, 30 s after a local
change while the app is open (each change moves it on, but at most 2 minutes after the first:
playback progress is written every 15 s), on going to the background only when something waits
(no request otherwise), once when playback stops while the app is hidden (a video paused part
way; `pushOnPlaybackStopped`, 30 s after the last sync), and about hourly from `SyncWorker` with a
network.

What the app shows from sync besides the library: **Continue on another device**, a card at the
top of Home's For you and the You tab for a video left part way on another device in the last 60
minutes (`ContinueRule`, fed by `SyncDao.newestWatches(5)` through `SyncEngine.continueOffer`;
age judged on `l`, never `u`). `SyncController`'s `watchesArrived` tells the ViewModel when a
sync applied watch records. Settings → Sync → "Continue from other devices" turns it off.

Settings → Sync (`ui/screens/SyncSettings.kt`, rows from `SettingRows.kt`): off, "Sync your
library" with **Start syncing** and **Join** (scans an invitation); on, the status line with
**Sync now**, **Add a device** (the invitation QR code for 2 minutes, and **Add a computer**,
which scans the join code a computer shows), **Devices**, **Stop syncing on this phone** (asks
first); then **Post box** (its address, changed only while off; "Learn more" says what it sees).
Diagnostics shows changes waiting, other devices, damaged batches skipped and the last error.

### Testing on emulators

Emulators cannot scan. Builds made with `-PwebviewDebug=true` (and only those) log each code the
app shows and accept a "scanned" code by broadcast:

```sh
./gradlew assembleDebug -PwebviewDebug=true -PsyncUrl=http://10.0.2.2:8787   # a post box on the PC
# or, through adb reverse on every emulator that syncs (localhost there is the PC's port 8787;
# set it again after an emulator or adb restart):
./gradlew assembleDebug -PwebviewDebug=true -PsyncUrl=http://localhost:8787
adb -s emulator-5554 reverse tcp:8787 tcp:8787
adb -s emulator-5556 reverse tcp:8787 tcp:8787
adb -s emulator-5554 logcat -s StreamShield | grep "Sync test code"            # after Add a device
adb -s emulator-5556 shell "am broadcast -a com.example.sync.TEST_SCAN --es code 'ss-sync:1:invite:…'"
```

The broadcast is handled as a scan (Join or Add a computer): an invitation joins, a computer's
join code is answered through the post box. `10.0.2.2` is the PC as an emulator sees it. A
device that joins uses the post box address in the invitation, so with `localhost` the joining
emulator needs its own `adb reverse` too. Only
senders holding `DUMP` reach the receiver (adb's shell has it, other apps cannot get it), so
another app cannot hand the phone a code. Plain `http://` post boxes work only in test builds
(debug, or any build made with `-PwebviewDebug=true`) and only to 10.0.2.2, localhost and
127.0.0.1; the phone's builds take https only.

An address taken from a code (an invitation, or a computer's join code answered through the post
box) may not be reachable from this phone (an emulator's `http://10.0.2.2:…` on another device, a
computer's `localhost`). `joinFromInvite` and `sendToJoiner` therefore run under a whole-call limit
(`SyncEngine.Config.codeCallTimeoutMs`, 20 s: OkHttp's 15 s connect / 30 s read limits could add up
over several addresses of a name and the DNS fallback) and fail with "Could not reach the post box
at <address>. Check that this phone can open it, then try again." Nothing is changed first, and a
computer's post box failing does not set the phone's own sync error line. An address the user typed
keeps the old "No connection to the post box." message.

`SyncBudget` (in `SyncEngine.kt`) is 25,000 records: the most a library's synced part may hold to
start, join or grow by an import. A snapshot is four parts of 1.5 MB and a sealed watch record
measured 134-194 characters, so about 35,000-45,000 fit, and a library that does not fit never
gets a snapshot. Imports (`com.example.imports.ImportWriter`) go through `LibraryRepository`'s
import methods, which record per row with the batch recorder calls `watchesChanged` and
`videosDetailsChanging`.

**Local history** (SPEC 4, the owner's decision of 25 December 2026; database version 9): an
imported video last watched more than 90 days before the import (an undated one too) is written
with `watch_entries.localOnly = 1` and stays on the phone, so "import everything" works with sync
on at any size. `SyncLibrary` never sees it: `DbSource.watchEntry` and the bulk source
(`syncedWatchEntries`) leave it out, so no record is read, made (`recordLocal` and
`recordWatches` skip it; removing it from History sends no tombstone), marked for a join or put
in a snapshot, and `syncedRowCount` (the budget, Start / Join, the import plan) does not count it.
A local row never has a `watch` version in `sync_records`: the import and a restore make a row
local only without one. It ends (becomes an ordinary row without a version) when the video is
watched here again (`recordProgress` writes a fresh row) or a watch record for it arrives
(`applyOne` ends it first, `endLocalHistory`, then merges as for any row never versioned: the
larger `f`, this phone's plays, sent back when the result differs; one primary-key update per
watch record without a version, which matches nothing in a library without local history). A
`clear` removes it as it would the row had it synced (`cover`, one `DELETE`): each local row
keeps `localSince`, the `u` its version would have carried when it was written
(`SyncRecorder.localHistoryVersion`: now, after the watch clear, while syncing; 0 while not, so
it counts by its own `l`, as a join marks it), and goes when the clear's `u` is above both. So a
clear made before a syncing phone imported (late from an offline device, or brought back by
`forgetRemovals` when the phone joins again) leaves it, as it leaves the same import's ordinary
rows (versions at the import time), while a phone that imported with sync off and then joins a
space loses the history older than the space's last clear, local and ordinary alike (SPEC 4's
join rule). Backups carry `"localOnly": true` and a restore keeps the mark for rows this phone
did not have (and holds no version of); a restored newer viewing that is not local history makes
a local row ordinary. Settings → Sync → Devices counts it ("36,000 older videos stay on this
phone").

## Tests

```sh
export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"   # Windows, Git Bash
./gradlew testDebugUnitTest --tests "com.example.sync.*" --tests "com.example.ui.Sync*" --tests "com.example.data.LibraryTest"
```

`app/src/test/java/com/example/sync/`: `SyncCryptoTest`, `SyncMergeTest` and `SyncCodecTest`
load `sync/test-vectors.json` (keys, seal, batch, join, merge, clears) plus random merge checks;
`SyncStorageTest` covers the tables, the recorder and the applier (records read back exactly
as applied; details written here leave other devices' versions as they came; a video's items
are looked up by key, checked with SQLite's query plan); `SyncRoundTripTest` runs the vectors'
`roundtrip` case (a batch applied to an empty library and read back as for a snapshot gives
every record back as it came, in any order and batching, and again changes nothing), plus local
changes that send unknown fields on; `SyncScannerTest` checks the manifest (ZXing's portrait
screen, not exported, no ML Kit or Google scanner), the scan options, the permission and outcome
decisions, and opens the camera screen under Robolectric; `SyncEngineTest` runs two or
three devices, each with its own Room database (and, where it matters, its own clock), against
`FakePostBox` (SPEC 5 in memory behind an OkHttp interceptor; it answers `last`, refuses a
snapshot `base` above every batch id it holds as `sync/server` does, and can be put back to an
older copy of itself, as a post box whose database was restored). Stage 2:
`SyncControllerTest` (the app's side with real engines and `FakePostBox`: start, scanned codes by
kind, the invitation's time, debounce and cap, pushing on leaving, pulling on coming back, the
start delay, devices, stop, errors), `SyncScheduleRuleTest`, `SyncWorkerTest` (the hourly job and
its network constraint), `LocalHistoryTest` (imported history older than 90 days kept on the
phone: the import plan and texts, the budget, Start and Join with a big local history, joins and
snapshots without it, a clear, a record arriving, watching again, a restore, two phones end to
end) and `ContinueRuleTest`; `app/src/test/java/com/example/ui/SyncSettingsTest.kt` (the Sync card
off and on, its sheets and dialog, its place between App and Diagnostics) and `SyncQrTest.kt`
(the drawn QR codes read back with zxing).

## Notes (choices where the SPEC leaves room)

- **Join marks before the first pull.** A joining device versions its own library (u = each
  record's own time, d = this device) *before* pulling, then merges the space's versions with
  those like any others. Same result as "pull, then mark", without having to decide what an
  unversioned local row is during the pull. Starting and joining also mark *before* the secret
  is saved (`markThenBegin`, as the extension does): a marking cut short (it failed, the process
  ended) leaves sync off, and starting or joining again marks again. Saved first, the device
  synced without the marking (its old removals applied and put in its snapshots, its library
  sent only with the next snapshot), and Join again only synced. The recorder works while the
  marking runs, so a change that waited for it is still sent.
- **When to read the snapshot.** A device reads the snapshot when its cursor is below the
  snapshot's `base` (SPEC 4, "Catching up from a snapshot"), checked on every page of a pull
  (another device may compact meanwhile), each snapshot group at most once per pull.
- **Batches from a newer app** are skipped and the cursor moves on (the rest still arrives).
  The lowest skipped id is remembered (`skippedFrom`); after an app update (`SyncCodec.VERSION`
  grows) the cursor goes back there. A snapshot from a newer app is applied not at all (parts
  are read in order and the first newer one stops it; one device writes every part with one
  version): `skippedFrom` becomes the cursor before it + 1 and the cursor its `base`. While
  `skippedFrom` is set the device sends no snapshot (neither the weekly one nor `snapshotNow`).
- **Snapshot parts** are filled as far as they go: a part starts at 6 MB of JSON
  (`snapshotPartBytes`), and one that seals larger than 1.5 MB is cut to about 90% of a part
  by the ratio just measured. A library that needs more than 4 parts sends none: the sync
  still succeeds, Diagnostics shows "Library too big for a snapshot" and the next try is at
  the next occasion (7 days or 2,000 batches later, not every sync). Sealing stops at the
  fifth part, so the check costs little.
- **A lost library** (404 `no_space`, SPEC 7) is made again within the same sync: every record
  this device holds marked to be sent again with the version it has (`markAllForSpaceAgain`:
  the same space, so tombstones, `clear` records and records no table holds go too, and an
  unchanged version changes nothing on the other devices), `PUT` the space, cursor 0, pull and
  push once more (once only). Marked before the `PUT`: a marking cut short (the job cancelled,
  the process ended) leaves no space, so the next sync does it all again; the other way round,
  it found an empty space and never sent the library. What a newer app had sent went with it,
  so `skippedFrom` is forgotten.
- **A full space** (507 `space_full` at the push) is compacted once per sync: a snapshot (the
  post box takes one that frees as much as it adds), then the batch again. Not while
  `skippedFrom` is set. A snapshot the post box refuses is tried again at the next occasion
  (7 days or 2,000 batches), not at every sync; a network failure is tried at the next sync.
- **Request bodies** are written with `SyncJson`, not org.json: Android's org.json writes `/`
  as `\/`, which made the body of a blob near 1,500,000 characters (standard base64) longer
  than the post box's 1,501,000-byte body limit.
- **Clears.** A clear made here gets `u = max(now, previous clear + 1, newest record of the
  type + 1)`, so it covers everything this device knows. A watch or search made after a clear
  gets a `u` above the clear's, so a slow clock cannot clear it away. Covered records are
  deleted together with their `sync_records` rows: the clear record stands for their
  tombstones (and keeps snapshots small). A watch clear from another device does what this
  phone's own Clear history does, for the time before it: this device's plays (`play_events`)
  and the old `watch_history` rows from before it go in the same transaction, and the app is
  told (`SyncEngine.onHistoryCleared`, kept in the sync state until the app is there) to drop
  the For you and Music logs and Home's topics from before it.
- **Merge ties and order.** Equal `(u, d)` is broken by content (sorted-key JSON), so devices
  agree even on a damaged state. SPEC 3's watch rules are not fully associative: (1) a live
  watch that beats a removal is "taken as it is", so with a removal between two watches the
  older watch's counts survive only if it was combined in first (winner, position and presence
  agree either way; counts converge to the larger per device once a newer version is sent);
  (2) "the other's title where the winner's is empty" depends on the order only if two older
  versions disagree on a video's title. Unknown fields of a watch follow the newer version
  (plain last-writer-wins) rather than falling back to an older one, which would also depend
  on the order. The random merge test checks everything else.
- **Missing fields** of known types are filled with defaults on arrival (0, "", false, {}), so
  versions compare field by field.
- **Exact values.** `sync_records.extra` keeps what the tables cannot hold exactly: unknown
  fields, other devices' `plays` (this device's = `playCount` minus theirs), and the exact value
  of any known field the tables give back differently (a position of 12.5 s, a fraction of 1/6
  stored as a Float, an empty title where the table keeps an old one, an unknown playlist kind,
  a fractional `pos`). A local change drops the exact values (the tables are then the truth).
  One video's details (title, channel, length, music) are one `videos` row that its `watch` and
  every `pli` of it read; when an applied record changes that row, the video's other records
  first keep what they showed as exact values, so each comes back with its own (a song liked as
  "Midnight Drive" and watched later as "Midnight Drive (Official Audio)"). The app's own writes
  of other details (`LibraryRepository.rememberVideo`: a new playback session, a like, a save)
  do the same through `SyncRecorder.videoDetailsChanging`; writes that keep the details as they
  were skip it. After playback the watch gets a new version with the new details; an item keeps
  its own until its next local change. The video's playlist items are found playlist by
  playlist, by key (`playlist_items` has no index on `videoId`).
  Records with no table to live in keep their whole body there: `clear`, unknown types and
  feedback kinds, the built-in playlists' own `pl` records (their names are fixed in the app;
  Android never makes these), and items of a playlist that is not on this device.
- **Deleted playlists.** Their items are not tombstoned; they keep their content and return if
  the playlist does (a newer rename on another device). Restoring a backup with "Replace" makes
  new playlists with new sync ids.
- **Playlist order.** A whole-number `pos` is the local position. If a `pos` is fractional, the
  playlist's items are numbered 0, 1, 2 ... locally and each record's own `pos` is kept; a
  local append or move in that playlist first gives those items plain numbers (new versions).
  Equal positions are ordered by `addedAt`; moving among equal positions numbers the list first.
- **Heard seconds.** `heard` of this device is its play log total for the video; other devices'
  go to `sync_heard`, which `OfflineDao.listenedTotals` adds (so "For you" learns from them).
  A watch removed from history (here or elsewhere) forgets the other devices' `sync_heard` and
  keeps this device's total so far in its row (`~heardBefore`, never sent): a later watch's
  `heard` counts only what was played since (SPEC 3). The play log itself stays, as this
  phone's own removal from history leaves it.
- **Shown details.** The `videos` row shows a video's newest details: its `updatedAt` is the
  time (`u`) of the record whose title it shows, and an older record, or one without a title
  ("YouTube" / "YouTube Music" are page titles, as in `LibraryRepository.rememberVideo`), only
  fills what is missing. So History shows the same title whatever order records arrive in.
- **Channels hidden by name.** For you hides a channel it has no id for by its lower-case name;
  SPEC 3's `fb` key is `<TYPE>:<target id>`, so such a HIDE_CHANNEL stays on this phone
  (`SyncLibrary.syncsFeedback`). One that already has a version keeps syncing.
- **Stopping** forgets the secret, cursor, counters and dirty marks, but keeps the versions in
  `sync_records`, so joining again does not count other devices' plays as this device's. Each
  sent live record also notes what it read then (`~atStop`, a fingerprint of its body, never
  sent).
- **Joining only adds** (SPEC 4; a join or start). First forgotten: this device's removals
  (tombstones and `clear` records; sent, they would remove the space's records, an old clear
  its whole older history) and the versions whose table row went while sync was off (with a
  playlist, its items' versions). Nothing is removed from the space. Then every live record
  gets a version of this device with its own time. Two exceptions. A record that changed while
  sync was off (its `~atStop` differs, or it has none: not yet sent when sync stopped, or
  stopped by an older app) gets `max(own time, old u + 1)`. The recorder records nothing while
  sync is off, and with its own time a rename or a move (whose own times, created and added,
  stay) would lose to the space's copy of the old version. And an unchanged record whose own
  time is its version's `u` (most are: both come from one clock reading) keeps that version
  whole, its maker (`d`) and exact values included: with this device as maker, the tie with
  the space's copy went by device id, and a device with a larger id sent again every unchanged
  record the others had made. Records no table holds are sent as they are, except items of a
  playlist that is not on this phone.
- **Own batches after joining.** SPEC 4 skips a device's own batches; the first pull after a
  join (and after starting again from 0, below) reads them too, to the end
  (`read_own_batches` in the sync state, so a first sync that fails keeps it). A device keeps
  its id when it stops, so rejoining a space it synced with before needs them: what it removed
  while off comes back from its own versions, and its earlier removals win again over older
  versions from other devices (without them, another device's older subscription came back on
  this phone alone). An unchanged record that kept its version (see "Joining only adds") then
  meets the space's copy of it and is not sent again.
- **A post box that lost batches** (a database restored from an older copy, SPEC 7). When the
  cursor, or the highest id the post box gave this device's own uploads (`highest_own_id` in
  the sync state), is above `last` in a batches answer, the device starts again from 0 within
  the same sync, once per sync: every version it holds is marked to be sent as it is
  (`markAllForSpaceAgain`, as for `no_space` but without the `PUT`), then the cursor goes to 0
  and everything is pulled again, its own batches included, so records the post box still has
  are marked clean and only what it lost is sent. The upload ids matter because the pull comes
  before the push: the cursor stays below the device's last push until its next pull, and a
  copy from in between has lost that push, whose records are already clean (a laptop closed
  right after it synced). Marked before the cursor is reset, so a marking cut short starts
  again at the next sync. A post box that leaves `last` out (built before it) is never taken
  for one that lost batches. Not caught: other devices pushing after the restore until `last`
  is back above this device's cursor and ids before it pulls (SPEC 7 has no signal for that).
  The post box refuses a snapshot whose `base` is above every batch id it holds, so a stored
  one is below `last`; should a post box not check, such a snapshot is applied but the cursor
  is not moved past `last`, so the batches given those ids again are still read and the device
  does not start again at every sync.
- **Device names.** Each snapshot part carries `names`, every name this device knows (its own
  included). A device keeps the names it reads from a batch's `names` and then its `name` (the
  sender's own wins), never one for itself; the devices list and Diagnostics use them.
- **Channel renames** seen by the feed refresh are recorded (the subscription's name is synced).
- **Unrecorded writes** (a table row appearing or vanishing without the recorder) are versioned
  at the next push or snapshot.
- **Constructors.** `LibraryRepository(dao, now)` and `BackupManager(db, prefs, now)` are
  unchanged (no sync); the recorder comes through new secondary constructors, so existing calls,
  including `LibraryRepository(dao) { clock }`, compile as before.

### Stage 2 notes

- **The phone never shows a join code.** SPEC 6's "join with a code" is for computers, which
  cannot scan; a phone only scans one (**Add a computer**). Both Join and Add a computer open
  the same scanner and the code says which it is: an invitation joins, a join code is answered
  (only while syncing), anything else is "not a StreamShield sync code".
- **Check code** (SPEC 6). After answering a computer's code, Settings shows a dialog with the
  six digits the computer must show too ("Check that the computer shows 752 218"; if it shows
  another number, the person chooses No there and makes a new code). The dialog stays until
  closed (no banner repeats it). The new device's side is in the engine for completeness
  (`awaitRendezvous` returns a `JoinOffer` and the code, only `confirmJoin` joins); the phone's
  UI never uses it. A code that was already answered gives "This code was already used. Make a
  new one on the computer."
- **Settings actions queue.** One asked while another runs (Stop confirmed during Sync now, a
  computer's code scanned meanwhile) runs right after it, in the order asked; none is dropped.
- **"Post box" everywhere.** Messages call the server the post box, as Settings does.
- **Setting up a post box** (`CloudflareSetup.kt`): "This is my first device" without a post
  box shows three steps: Open Cloudflare (its token page with the permissions filled in, in the
  phone's browser), Continue to summary → Create Token → Copy there, then Paste the key here. With
  the key the app makes the D1 database, uploads the post box (`assets/postbox`, equal to
  `sync/server/src`), sets its cron and workers.dev address and waits for `/v1/health`; then
  keeps the address and starts syncing (`SyncController.setUpPostBox`). The key is never stored
  or logged; the clipboard is cleared after reading a key. Errors in plain words (an email not
  confirmed, code 10034; the Workers page to open, code 10063; a refused key; a missing
  permission; no connection), each with where it stopped and Cloudflare's code; "Try again"
  reuses the key, kept in memory only for 30 minutes. The account's workers.dev subdomain is
  made before the cron (Cloudflare refuses a cron without one). Sync's OkHttp client resolves
  with `FallbackDns` (Cloudflare's DNS over HTTPS when the phone's DNS cannot find a name: a new
  workers.dev address looked up too early stays "unknown" on Android for up to 30 minutes).
- **Post box address.** `BuildConfig.SYNC_URL` comes from `-PsyncUrl` (default empty; the
  published builds have none, as other people use the app: each person enters their own). The
  address set in Settings → Sync → Post box (`syncServerUrl`, kept in backups) wins over it; it
  can be changed only while sync is off (the library lives at that post box). Joining devices
  take the address from the code they scan.
- **Status line.** "Synced · 2 minutes ago" from the last successful sync; while an automatic
  sync fails, the engine's plain-words error (cleared by the next success). A Settings action's
  own failure (a refused code) is shown under the row until an action succeeds, and as a banner.
- **Start and join count as syncs** for the 30 s gap, so coming back from the scanner right
  after joining does not sync again.
- **The first sync after start waits 5 s** (not in the SPEC), like the update check, so a video
  opened at once gets the connection first.
- **Invitation hidden** after 2 minutes, when its sheet closes, when Settings closes (the sheet
  goes with it) and when the app goes to the background.
- **Diagnostics** shows changes waiting, other devices heard from, damaged batches skipped, the
  last error, a newer app syncing and a snapshot left out as too big; the secret never appears.
- **Post box editing is in place** (under its row, as the Ask key), not in a dialog: a text field
  inside an `AlertDialog` never let Robolectric's test clock settle.

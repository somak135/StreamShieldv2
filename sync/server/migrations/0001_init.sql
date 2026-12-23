-- StreamShield sync post box, first schema (sync/SPEC.md sections 4 and 5).
-- The post box stores sealed blobs it cannot read; times are ms since 1970.

-- A space: the devices that share one sync secret. Only the SHA-256 of the auth token is kept.
CREATE TABLE spaces (
    id         TEXT PRIMARY KEY,           -- spaceId, 22 base64url characters
    token_hash TEXT NOT NULL,              -- lower-hex SHA-256 of the auth token
    created    INTEGER NOT NULL,
    bytes      INTEGER NOT NULL DEFAULT 0  -- characters of all blobs kept for the space
);

-- Deltas and snapshot parts. AUTOINCREMENT: ids are never reused, so they grow within a space
-- even after compaction deleted the newest rows.
CREATE TABLE batches (
    id     INTEGER PRIMARY KEY AUTOINCREMENT,
    space  TEXT NOT NULL,
    device TEXT NOT NULL,                  -- the sender's X-Device
    kind   TEXT NOT NULL,                  -- 'delta' or 'snapshot'
    blob   TEXT NOT NULL,                  -- sealed, base64
    size   INTEGER NOT NULL,               -- length of blob
    at     INTEGER NOT NULL,               -- when the post box stored it
    grp    TEXT,                           -- snapshot parts only ("group" is an SQL keyword)
    part   INTEGER,
    parts  INTEGER,
    base   INTEGER
);
-- Paging deltas by id, the oldest delta, and byte sums without reading the blobs.
CREATE INDEX batches_space_kind_id ON batches (space, kind, id, size);
-- One row per snapshot part; also finds a group's parts.
CREATE UNIQUE INDEX batches_snapshot_part ON batches (space, grp, part) WHERE grp IS NOT NULL;

-- Snapshot groups. complete = 0 while parts are missing, else when the last part arrived.
CREATE TABLE snapshots (
    space    TEXT NOT NULL,
    grp      TEXT NOT NULL,
    base     INTEGER NOT NULL,
    parts    INTEGER NOT NULL,
    complete INTEGER NOT NULL DEFAULT 0,
    created  INTEGER NOT NULL,
    PRIMARY KEY (space, grp)
);
CREATE INDEX snapshots_complete ON snapshots (complete, created);

-- Devices seen in a space (every authenticated call updates last).
CREATE TABLE devices (
    space  TEXT NOT NULL,
    device TEXT NOT NULL,
    first  INTEGER NOT NULL,
    last   INTEGER NOT NULL,
    PRIMARY KEY (space, device)
);

-- Pairing hand-over: one body per rid, kept 10 minutes, deleted when fetched.
CREATE TABLE rendezvous (
    rid     TEXT PRIMARY KEY,
    body    TEXT NOT NULL,
    expires INTEGER NOT NULL
);
CREATE INDEX rendezvous_expires ON rendezvous (expires);

-- Rate-limit counters per IP address and time window ('space:<day>', 'rdv:<10-minute window>').
CREATE TABLE rate (
    ip     TEXT NOT NULL,
    bucket TEXT NOT NULL,
    count  INTEGER NOT NULL,
    until  INTEGER NOT NULL,               -- end of the window; the daily cron deletes old rows
    PRIMARY KEY (ip, bucket)
);
CREATE INDEX rate_until ON rate (until);

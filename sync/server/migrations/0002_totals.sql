-- Byte counts kept by the database itself, and a ceiling for the whole post box.
--
-- A stored batch adds its size to its space in the same statement that stores it, so a check
-- in that statement's WHERE ("would this go over the limit?") sees every earlier batch, even
-- when several arrive at once. Deletions recount the space (one UPDATE after a bulk delete).

-- One row: blob characters held by all spaces together.
CREATE TABLE totals (
    id    INTEGER PRIMARY KEY CHECK (id = 1),
    bytes INTEGER NOT NULL
);
INSERT INTO totals (id, bytes) SELECT 1, COALESCE(SUM(bytes), 0) FROM spaces;

CREATE TRIGGER batches_added AFTER INSERT ON batches
BEGIN
    UPDATE spaces SET bytes = bytes + NEW.size WHERE id = NEW.space;
END;

CREATE TRIGGER spaces_bytes AFTER UPDATE OF bytes ON spaces WHEN NEW.bytes != OLD.bytes
BEGIN
    UPDATE totals SET bytes = bytes + NEW.bytes - OLD.bytes WHERE id = 1;
END;

CREATE TRIGGER spaces_removed AFTER DELETE ON spaces
BEGIN
    UPDATE totals SET bytes = bytes - OLD.bytes WHERE id = 1;
END;

-- New spaces in the last 24 hours (the limit for the whole post box).
CREATE INDEX spaces_created ON spaces (created);

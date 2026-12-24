/**
 * Limits of the post box (sync/SPEC.md section 5). Shared with the tests.
 */

/** Longest sealed blob of one batch or snapshot part, in characters. */
export const MAX_BLOB = 1_500_000;
/** Longest request body for a batch: the blob plus room for the other fields. */
export const MAX_BATCH_BODY = MAX_BLOB + 1_000;
/** Blob characters a space may hold. */
export const MAX_SPACE_BYTES = 50_000_000;
/**
 * Blob characters the whole post box may hold, kept well under the free plan's 500 MB D1
 * database (rows, indexes and pairing bodies need room too). Reaching it is 507 space_full.
 */
export const MAX_TOTAL_BYTES = 400_000_000;
/**
 * Most parts a snapshot group may have (6 MB sealed). GET /snapshot sends every part in one
 * answer, which costs about 1.5 ms of CPU per part; the free plan allows 10 ms per request.
 */
export const MAX_PARTS = 4;

/** Batches per answer when `limit` is not given, and the most a client may ask for. */
export const PAGE_DEFAULT = 100;
export const PAGE_MAX = 200;
/** Blob characters per batches answer; a single larger batch is still sent alone. */
export const PAGE_BUDGET = 4_000_000;

/** Rendezvous: body size, how long it is kept, and calls per IP address per window. */
export const MAX_RENDEZVOUS_BODY = 4096;
export const RENDEZVOUS_TTL_MS = 10 * 60 * 1000;
export const RENDEZVOUS_LIMIT = 60;
export const RENDEZVOUS_WINDOW_MS = 10 * 60 * 1000;

/** New spaces per IP address (IPv6: per /64) per day (UTC). */
export const SPACE_LIMIT = 10;
/**
 * New spaces on the whole post box in any 24 hours, so that nobody can make spaces without
 * end from many addresses. `NEW_SPACES_PER_DAY` in wrangler.toml overrides it.
 */
export const GLOBAL_SPACE_LIMIT = 20;
export const DAY_MS = 86_400_000;

/** A snapshot group still missing parts after this long is dropped by the daily clean-up. */
export const STALE_GROUP_MS = DAY_MS;
/** A space no device has used for this long is deleted by the daily clean-up. */
export const INACTIVE_SPACE_MS = 180 * DAY_MS;
/** Spaces deleted per clean-up run. */
export const PURGE_SPACES = 20;

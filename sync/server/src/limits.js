/**
 * Limits of the post box (sync/SPEC.md section 5). Shared with the tests.
 */

/** Longest sealed blob of one batch or snapshot part, in characters. */
export const MAX_BLOB = 1_500_000;
/** Longest request body for a batch: the blob plus room for the other fields. */
export const MAX_BATCH_BODY = MAX_BLOB + 1_000;
/** Blob characters a space may hold. */
export const MAX_SPACE_BYTES = 50_000_000;
/** Most parts a snapshot group may have (keeps a snapshot download under D1's 50 queries). */
export const MAX_PARTS = 40;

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

/** New spaces per IP address per day (UTC). */
export const SPACE_LIMIT = 10;
export const DAY_MS = 86_400_000;

/** A snapshot group still missing parts after this long is dropped by the daily clean-up. */
export const STALE_GROUP_MS = DAY_MS;
/** Groups dropped per clean-up run (D1 allows 50 queries per invocation). */
export const PURGE_GROUPS = 10;

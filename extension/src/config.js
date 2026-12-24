// Build settings. scripts/build.mjs writes this file into dist/ from the SYNC_URL, BUILD_COMMIT
// and NOTICE_URL environment variables; the values here are its defaults.
//
// DEFAULT_SYNC_URL: empty = no post box built in (the published builds: StreamShield is used by
// more people than its owner, so each person enters their own post box on the Sync page).
// BUILD_COMMIT: the commit built, for "About this build" and "Copy diagnostics" on the Sync page.
// NOTICE_URL: the release notices (notice.json in the repository), read by the library page at
// most once a day. GitHub answers it with CORS for any origin, so it needs no host permission.
// Empty = no notices and no request (a build made with NOTICE_URL=none).
export const DEFAULT_SYNC_URL = '';
export const BUILD_COMMIT = 'unknown';
export const NOTICE_URL = 'https://raw.githubusercontent.com/somak135/StreamShieldv2/main/notice.json';

// Build settings. scripts/build.mjs writes this file into dist/ from the SYNC_URL environment
// variable. Empty = no post box built in (the published builds: StreamShield is used by more
// people than its owner, so each person enters their own post box on the Sync page).
export const DEFAULT_SYNC_URL = '';

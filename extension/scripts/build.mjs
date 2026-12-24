// Builds the extension for both browser families from src/:
//   dist/chrome   (Chrome, Brave, Edge, Opera, Vivaldi: background service worker)
//   dist/firefox  (Firefox 128+: background event page, gecko id)
// and a package of each: dist/streamshield-sync-<target>.zip. The name stays the same from build
// to build: Chrome, Edge and Brave give an unpacked extension an ID made from its folder's path,
// and unzipping puts the files in a folder named after the zip, so a name with the version in it
// gave each update a new folder: a second copy of the extension, with an empty library and not
// syncing. The version is in the manifest, on the Sync page and in the release notes.
//
//   node scripts/build.mjs                                   (no post box built in)
//   SYNC_URL=http://localhost:8787 node scripts/build.mjs    (tests with `wrangler dev`)
//
// SYNC_URL is the post box a build uses until the person picks another. The published builds
// have none (.github/workflows/extension.yml): StreamShield is used by more people than its
// owner, so each person enters their own post box on the Sync page. Only builds for one's own
// use or tests set it. The manifest asks for no access to a post box: it answers CORS
// (sync/SPEC.md section 5).
//
// BUILD_NUMBER (GitHub: the workflow's run number) makes the version 1.0.<BUILD_NUMBER>, so every
// published build has a higher one than the last, as browsers and add-on stores require; without
// it the version is package.json's. BUILD_COMMIT (GitHub: the commit built; else `git rev-parse
// HEAD`, else "unknown") goes into config.js for the Sync page's "About this build" and "Copy
// diagnostics". Not into the manifest's `version_name`: Firefox's manifest has no such key.
// NOTICE_URL replaces the release notices' address (notice.json; tests serve their own), and
// NOTICE_URL=none builds without notices, which then makes no request at all (forks, tests).

import { execFileSync } from 'node:child_process';
import { cpSync, mkdirSync, readFileSync, readdirSync, rmSync, statSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { NOTICE_URL as DEFAULT_NOTICE_URL } from '../src/config.js';
import { zip } from './zip.mjs';

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, '..');
const src = path.join(root, 'src');
const dist = path.join(root, 'dist');
const pkg = JSON.parse(readFileSync(path.join(root, 'package.json'), 'utf8'));

export const GECKO_ID = 'streamshield-sync@streamshield.app';
// Only YouTube. The post box needs no host permission: it answers CORS for any origin
// (sync/SPEC.md section 5), and the extension's pages and background call it like a web page.
export const HOSTS = ['https://www.youtube.com/*'];

function postBoxUrl(raw) {
    if (!raw) return '';
    let u;
    try {
        u = new URL(raw);
    } catch (e) {
        throw new Error('SYNC_URL is not a web address: ' + raw);
    }
    if (u.protocol !== 'https:' && u.protocol !== 'http:') throw new Error('SYNC_URL must be http(s): ' + raw);
    return (u.origin + u.pathname).replace(/\/+$/, '');
}

/**
 * The manifest version: package.json's major.minor and the build number (1.0.57), or
 * package.json's version when there is none (builds on a computer).
 */
export function extensionVersion(buildNumber = process.env.BUILD_NUMBER) {
    const n = buildNumber === undefined || buildNumber === null ? '' : String(buildNumber).trim();
    if (!n) return pkg.version;
    // Chrome and Firefox take whole numbers up to 65535 without leading zeros in each part.
    if (!/^(0|[1-9]\d{0,4})$/.test(n) || Number(n) > 65535) {
        throw new Error('BUILD_NUMBER must be a whole number from 0 to 65535: ' + buildNumber);
    }
    return pkg.version.split('.').slice(0, 2).join('.') + '.' + n;
}

const COMMIT = /^[0-9a-f]{7,64}$/i;

/** The commit built: `given` (BUILD_COMMIT), else the checkout's HEAD, else 'unknown'. */
export function buildCommit(given = process.env.BUILD_COMMIT) {
    const c = given === undefined || given === null ? '' : String(given).trim();
    if (c) {
        if (!COMMIT.test(c)) throw new Error('BUILD_COMMIT must be a commit hash: ' + given);
        return c.toLowerCase();
    }
    try {
        const head = execFileSync('git', ['rev-parse', 'HEAD'], {
            cwd: root, encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'], timeout: 10000
        }).trim();
        if (COMMIT.test(head)) return head.toLowerCase();
    } catch (e) {
        // No git, or not a checkout (a source archive): the commit is not known.
    }
    return 'unknown';
}

/** The release notices' address, or '' (no notices and no request) for '' or 'none'. */
export function noticeAddress(raw) {
    const given = raw === undefined || raw === null ? '' : String(raw).trim();
    if (!given || given.toLowerCase() === 'none') return '';
    let u;
    try {
        u = new URL(given);
    } catch (e) {
        throw new Error('NOTICE_URL is not a web address: ' + raw);
    }
    if (u.protocol !== 'https:' && u.protocol !== 'http:') throw new Error('NOTICE_URL must be http(s): ' + raw);
    return u.href;
}

export function manifest(target, version = pkg.version) {
    const icons = { 16: 'icons/icon-16.png', 32: 'icons/icon-32.png', 48: 'icons/icon-48.png', 128: 'icons/icon-128.png' };
    const m = {
        manifest_version: 3,
        name: 'StreamShield Sync',
        short_name: 'StreamShield',
        version,
        description: 'Your StreamShield library on desktop YouTube: history, resume points, subscriptions and likes, synced without an account.',
        icons,
        action: {
            default_title: 'StreamShield',
            default_popup: 'popup/popup.html',
            default_icon: { 16: icons[16], 32: icons[32] }
        },
        options_ui: { page: 'library/library.html', open_in_tab: true },
        permissions: ['storage', 'alarms'],
        host_permissions: HOSTS,
        content_scripts: [
            { matches: ['https://www.youtube.com/*'], js: ['content/page.js'], run_at: 'document_start', world: 'MAIN' },
            { matches: ['https://www.youtube.com/*'], js: ['content/content.js'], run_at: 'document_start' }
        ]
    };
    if (target === 'chrome') {
        m.background = { service_worker: 'background.js', type: 'module' };
        // world: MAIN content scripts (111) and 30-second alarms (120).
        m.minimum_chrome_version = '120';
    } else {
        m.background = { scripts: ['background.js'], type: 'module' };
        m.browser_specific_settings = {
            gecko: {
                id: GECKO_ID,
                // Manifest V3 with content scripts in the page's world (world: MAIN).
                strict_min_version: '128.0',
                // The library is sent, encrypted, to the post box chosen in Sync.
                data_collection_permissions: { required: ['browsingActivity', 'websiteActivity'] }
            }
        };
    }
    return m;
}

function filesUnder(dir, base = dir) {
    const out = [];
    for (const name of readdirSync(dir).sort()) {
        const full = path.join(dir, name);
        if (statSync(full).isDirectory()) out.push(...filesUnder(full, base));
        else out.push(path.relative(base, full).split(path.sep).join('/'));
    }
    return out;
}

/**
 * Builds into `outDir` (default dist/) with `url` as the default post box ('' = none), the
 * version from `buildNumber` ([extensionVersion]), `commit` ([buildCommit]) and the release
 * notices' address `noticeUrl` ([noticeAddress]). Each defaults to its environment variable; an
 * empty NOTICE_URL counts as not set (the repository's notice.json), 'none' as no notices.
 */
export function build({
    url: rawUrl = process.env.SYNC_URL || '', outDir = dist, buildNumber = process.env.BUILD_NUMBER,
    commit: rawCommit = process.env.BUILD_COMMIT, noticeUrl: rawNoticeUrl = process.env.NOTICE_URL || DEFAULT_NOTICE_URL
} = {}) {
    const url = postBoxUrl(rawUrl);
    const version = extensionVersion(buildNumber);
    const commit = buildCommit(rawCommit);
    const noticeUrl = noticeAddress(rawNoticeUrl);
    rmSync(outDir, { recursive: true, force: true });
    const results = [];
    for (const target of ['chrome', 'firefox']) {
        const out = path.join(outDir, target);
        mkdirSync(out, { recursive: true });
        cpSync(src, out, { recursive: true });
        writeFileSync(path.join(out, 'config.js'), '// Written by scripts/build.mjs.\n' +
            'export const DEFAULT_SYNC_URL = ' + JSON.stringify(url) + ';\n' +
            'export const BUILD_COMMIT = ' + JSON.stringify(commit) + ';\n' +
            'export const NOTICE_URL = ' + JSON.stringify(noticeUrl) + ';\n');
        writeFileSync(path.join(out, 'manifest.json'), JSON.stringify(manifest(target, version), null, 2) + '\n');
        const files = filesUnder(out).map((name) => ({ name, data: readFileSync(path.join(out, name)) }));
        const zipName = 'streamshield-sync-' + target + '.zip';
        writeFileSync(path.join(outDir, zipName), zip(files));
        results.push({ target, dir: out, zip: path.join(outDir, zipName), files: files.length });
    }
    return { url, version, commit, noticeUrl, results };
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
    const { url, version, commit, noticeUrl, results } = build();
    console.log('Version ' + version + ', commit ' + commit);
    console.log('Post box: ' + (url || 'none built in (people enter their own)'));
    console.log('Release notices: ' + (noticeUrl || 'none'));
    for (const r of results) console.log(r.target + ': ' + path.relative(root, r.dir) + ' (' + r.files + ' files), ' + path.relative(root, r.zip));
}

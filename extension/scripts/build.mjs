// Builds the extension for both browser families from src/:
//   dist/chrome   (Chrome, Brave, Edge, Opera, Vivaldi: background service worker)
//   dist/firefox  (Firefox 128+: background event page, gecko id)
// and a store package of each: dist/streamshield-sync-<target>-<version>.zip.
//
//   node scripts/build.mjs                                   (no post box built in)
//   SYNC_URL=http://localhost:8787 node scripts/build.mjs    (tests with `wrangler dev`)
//
// SYNC_URL is the post box a build uses until the person picks another. The published builds
// have none (.github/workflows/extension.yml): StreamShield is used by more people than its
// owner, so each person enters their own post box on the Sync page. Only builds for one's own
// use or tests set it. The manifest asks for no access to a post box: it answers CORS
// (sync/SPEC.md section 5).

import { cpSync, mkdirSync, readFileSync, readdirSync, rmSync, statSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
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

export function manifest(target) {
    const icons = { 16: 'icons/icon-16.png', 32: 'icons/icon-32.png', 48: 'icons/icon-48.png', 128: 'icons/icon-128.png' };
    const m = {
        manifest_version: 3,
        name: 'StreamShield Sync',
        short_name: 'StreamShield',
        version: pkg.version,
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

/** Builds into `outDir` (default dist/) with `url` as the default post box ('' = none). */
export function build({ url: rawUrl = process.env.SYNC_URL || '', outDir = dist } = {}) {
    const url = postBoxUrl(rawUrl);
    rmSync(outDir, { recursive: true, force: true });
    const results = [];
    for (const target of ['chrome', 'firefox']) {
        const out = path.join(outDir, target);
        mkdirSync(out, { recursive: true });
        cpSync(src, out, { recursive: true });
        writeFileSync(path.join(out, 'config.js'),
            '// Written by scripts/build.mjs.\nexport const DEFAULT_SYNC_URL = ' + JSON.stringify(url) + ';\n');
        writeFileSync(path.join(out, 'manifest.json'), JSON.stringify(manifest(target), null, 2) + '\n');
        const files = filesUnder(out).map((name) => ({ name, data: readFileSync(path.join(out, name)) }));
        const zipName = 'streamshield-sync-' + target + '-' + pkg.version + '.zip';
        writeFileSync(path.join(outDir, zipName), zip(files));
        results.push({ target, dir: out, zip: path.join(outDir, zipName), files: files.length });
    }
    return { url, results };
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
    const { url, results } = build();
    console.log('Post box: ' + (url || 'none built in (people enter their own)'));
    for (const r of results) console.log(r.target + ': ' + path.relative(root, r.dir) + ' (' + r.files + ' files), ' + path.relative(root, r.zip));
}

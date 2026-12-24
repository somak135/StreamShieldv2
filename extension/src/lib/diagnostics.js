// "Copy diagnostics" on the Sync page: plain text for a bug report with this build, the browser
// and how sync stands. Never the post box address, the sync secret or keys, the device id or any
// device's name: the address and the secret would let someone into the person's space, and the
// names can say whose devices these are. Only the fields named here are copied, whatever else
// the background's answer holds.

// Grease brands Chromium adds to client hints ("Not_A Brand", "Not)A;Brand").
const GREASE = /not.?a.?brand/i;
const KNOWN_BRANDS = ['Microsoft Edge', 'Opera', 'Brave', 'Vivaldi', 'Google Chrome', 'Chromium'];

/**
 * The browser's name and version: Firefox's own answer (`runtime.getBrowserInfo`), else
 * Chromium's client hints (`brands`, best with full versions), else the user agent.
 */
export function browserLabel({ firefox = null, brands = [], userAgent = '' } = {}) {
    if (firefox && firefox.name) return (firefox.name + ' ' + (firefox.version || '')).trim();
    const list = (Array.isArray(brands) ? brands : []).filter((b) => b && typeof b.brand === 'string' && !GREASE.test(b.brand));
    for (const name of KNOWN_BRANDS) {
        const b = list.find((x) => x.brand === name);
        if (b) return (name + ' ' + (b.version || '')).trim();
    }
    if (list.length) return (list[0].brand + ' ' + (list[0].version || '')).trim();
    const ua = String(userAgent || '');
    for (const [token, name] of [['Firefox', 'Firefox'], ['Edg', 'Microsoft Edge'], ['OPR', 'Opera'], ['Chrome', 'Chrome']]) {
        const m = new RegExp('\\b' + token + '/([\\d.]+)').exec(ua);
        if (m) return name + ' ' + m[1];
    }
    return 'Unknown browser';
}

const OS_NAMES = { win: 'Windows', mac: 'macOS', linux: 'Linux', cros: 'ChromeOS', android: 'Android', openbsd: 'OpenBSD', fuchsia: 'Fuchsia' };

/**
 * The operating system: `platform` is `runtime.getPlatformInfo()` (`{os, arch}`),
 * `platformVersion` Chromium's client hint (Windows 11 reports 13 or higher, Windows 10 1 to 10),
 * else the user agent.
 */
export function osLabel({ platform = null, platformVersion = '', userAgent = '' } = {}) {
    let name = platform && OS_NAMES[platform.os] ? OS_NAMES[platform.os] : '';
    if (!name) {
        const ua = String(userAgent || '');
        if (/Windows/.test(ua)) name = 'Windows';
        else if (/CrOS/.test(ua)) name = 'ChromeOS';
        else if (/Android/.test(ua)) name = 'Android';
        else if (/Macintosh|Mac OS X/.test(ua)) name = 'macOS';
        else if (/Linux/.test(ua)) name = 'Linux';
        else name = (platform && platform.os) || 'Unknown system';
    }
    const major = parseInt(String(platformVersion || ''), 10);
    if (name === 'Windows' && major >= 13) name = 'Windows 11';
    else if (name === 'Windows' && major >= 1) name = 'Windows 10';
    else if (name === 'macOS' && /^\d+(\.\d+)*$/.test(String(platformVersion || ''))) name += ' ' + platformVersion;
    return platform && platform.arch ? name + ' (' + platform.arch + ')' : name;
}

/**
 * Reads the browser and system from `api` (chrome / browser) and `nav` (navigator):
 * `{browser, os}`. Anything that fails is left out.
 */
export async function readEnvironment(api, nav = globalThis.navigator) {
    let firefox = null;
    let brands = [];
    let platformVersion = '';
    let platform = null;
    try {
        if (api && api.runtime && typeof api.runtime.getBrowserInfo === 'function') firefox = await api.runtime.getBrowserInfo();
    } catch (e) {}
    try {
        const hints = nav && nav.userAgentData;
        if (hints) {
            brands = hints.brands || [];
            const high = await hints.getHighEntropyValues(['fullVersionList', 'platformVersion']);
            if (high && Array.isArray(high.fullVersionList) && high.fullVersionList.length) brands = high.fullVersionList;
            platformVersion = (high && high.platformVersion) || '';
        }
    } catch (e) {}
    try {
        if (api && api.runtime && typeof api.runtime.getPlatformInfo === 'function') platform = await api.runtime.getPlatformInfo();
    } catch (e) {}
    const userAgent = (nav && nav.userAgent) || '';
    return { browser: browserLabel({ firefox, brands, userAgent }), os: osLabel({ platform, platformVersion, userAgent }) };
}

function when(ms) {
    return ms > 0 ? new Date(ms).toISOString().replace(/\.\d+Z$/, 'Z') : '';
}

/** "watch 120 (3 removed), sub 14" from `{type: {live, removed}}`, types in alphabetical order. */
export function countsLine(counts) {
    const types = Object.keys(counts || {}).sort();
    if (!types.length) return 'none';
    return types.map((t) => {
        const c = counts[t] || {};
        const live = Number(c.live) || 0;
        const removed = Number(c.removed) || 0;
        return t + ' ' + live + (removed ? ' (' + removed + ' removed)' : '');
    }).join(', ');
}

/**
 * The text "Copy diagnostics" copies. `info` is the background's answer to `diagnostics`
 * (`{error}` when it could not be read); only the fields below are taken from it.
 */
export function diagnosticsText({ version, commit, browser, os, info = {}, now = Date.now() }) {
    const d = info || {};
    const lines = [
        'StreamShield Sync diagnostics, ' + when(now),
        'Extension: ' + (version || 'unknown') + ', commit ' + (commit || 'unknown') +
            (d.syncFormat ? ', sync format ' + d.syncFormat : ''),
        'Browser: ' + (browser || 'unknown'),
        'OS: ' + (os || 'unknown')
    ];
    if (d.error) {
        lines.push('Sync: the state could not be read');
        return lines.join('\n');
    }
    lines.push('Post box address: ' + (d.postBox ? 'set' : 'not set'));
    lines.push('Sync: ' + (d.syncing ? 'on' : 'off') + (d.running ? ' (syncing now)' : ''));
    lines.push('Last sync: ' + (d.lastOk ? when(d.lastOk) : 'never'));
    lines.push('Last error: ' + (d.lastError ? d.lastError + (d.lastErrorAt ? ' (' + when(d.lastErrorAt) + ')' : '') : 'none'));
    if (d.syncing) lines.push('Changes waiting to be sent: ' + (Number(d.pending) || 0));
    if (d.newer) lines.push('A newer version is syncing: batches wait for an update');
    if (d.skipped) lines.push('Changes that could not be read: ' + d.skipped);
    if (d.snapshotTooLargeAt) lines.push('Snapshot too large: ' + when(d.snapshotTooLargeAt));
    lines.push('Records: ' + countsLine(d.counts));
    return lines.join('\n');
}

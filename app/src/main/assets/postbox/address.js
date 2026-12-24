/**
 * The key that rate limits count a caller under.
 *
 * An IPv4 address is one subscriber, so it is used as it is. An IPv6 subscriber is normally
 * given a whole /64 (2^64 addresses), so counting full IPv6 addresses would let one person
 * take as many tries as they like: IPv6 callers are counted by their /64. IPv4-mapped IPv6
 * addresses (::ffff:192.0.2.1) count as their IPv4 address.
 */
export function addressKey(raw) {
    const ip = String(raw || '').trim();
    if (!ip) return 'unknown';
    if (!ip.includes(':')) return ip.slice(0, 64);
    const g = ipv6Groups(ip);
    if (!g) return ip.slice(0, 64);
    if (g[0] === 0 && g[1] === 0 && g[2] === 0 && g[3] === 0 && g[4] === 0 && g[5] === 0xffff) {
        return `${g[6] >> 8}.${g[6] & 255}.${g[7] >> 8}.${g[7] & 255}`;
    }
    return `${g.slice(0, 4).map((x) => x.toString(16)).join(':')}::/64`;
}

/** The 8 groups of an IPv6 address as numbers, or null when it is not one. */
function ipv6Groups(ip) {
    let s = ip.split('%')[0]; // a zone (fe80::1%eth0) is not part of the address
    // A dotted IPv4 tail (::ffff:192.0.2.1) stands for the last two groups.
    const v4 = /(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/.exec(s);
    if (v4) {
        const b = v4.slice(1).map(Number);
        if (b.some((x) => x > 255)) return null;
        s = `${s.slice(0, v4.index)}${((b[0] << 8) | b[1]).toString(16)}:${((b[2] << 8) | b[3]).toString(16)}`;
    }
    const halves = s.split('::');
    if (halves.length > 2) return null;
    const groups = (h) => (h === '' ? [] : h.split(':'));
    const head = groups(halves[0]);
    const tail = halves.length === 2 ? groups(halves[1]) : [];
    const missing = 8 - head.length - tail.length;
    // "::" stands for one or more zero groups; without it there must be exactly 8.
    if (halves.length === 2 ? missing < 1 : missing !== 0) return null;
    const all = [...head, ...Array(halves.length === 2 ? missing : 0).fill('0'), ...tail];
    if (!all.every((x) => /^[0-9A-Fa-f]{1,4}$/.test(x))) return null;
    return all.map((x) => parseInt(x, 16));
}

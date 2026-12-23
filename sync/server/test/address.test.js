// The key rate limits count a caller under: an IPv4 address, or an IPv6 address's /64.
import { describe, expect, it } from 'vitest';
import { addressKey } from '../src/address.js';

describe('addressKey', () => {
    it('keeps an IPv4 address as it is', () => {
        expect(addressKey('192.0.2.1')).toBe('192.0.2.1');
        expect(addressKey(' 198.51.100.7 ')).toBe('198.51.100.7');
    });

    it('counts an IPv6 address by its /64, however it is written', () => {
        const key = '2001:db8:1234:5678::/64';
        for (const ip of [
            '2001:db8:1234:5678::1',
            '2001:db8:1234:5678::19',
            '2001:0db8:1234:5678:0000:0000:0000:0001',
            '2001:DB8:1234:5678:abcd:ef01:2345:6789',
            '2001:db8:1234:5678:ffff::',
            '2001:db8:1234:5678::1%eth0',
        ]) {
            expect(addressKey(ip)).toBe(key);
        }
        expect(addressKey('2001:db8:1234:5679::1')).toBe('2001:db8:1234:5679::/64');
        expect(addressKey('2001:db8::1')).toBe('2001:db8:0:0::/64');
        expect(addressKey('::1')).toBe('0:0:0:0::/64');
        expect(addressKey('::')).toBe('0:0:0:0::/64');
        expect(addressKey('2001:db8:1:2:3:4:5:6')).toBe('2001:db8:1:2::/64');
        expect(addressKey('2001:db8:1:2:3:4:5::')).toBe('2001:db8:1:2::/64');
    });

    it('counts an IPv4-mapped IPv6 address as its IPv4 address', () => {
        expect(addressKey('::ffff:192.0.2.1')).toBe('192.0.2.1');
        expect(addressKey('::ffff:c000:201')).toBe('192.0.2.1');
        expect(addressKey('0:0:0:0:0:ffff:198.51.100.7')).toBe('198.51.100.7');
        // Another IPv4 tail is still an IPv6 address.
        expect(addressKey('64:ff9b::192.0.2.1')).toBe('64:ff9b:0:0::/64');
    });

    it('keeps what is not an address as it is, shortened, and names a missing one "unknown"', () => {
        expect(addressKey(null)).toBe('unknown');
        expect(addressKey('')).toBe('unknown');
        expect(addressKey('   ')).toBe('unknown');
        for (const odd of ['1::2::3', '2001:db8:1:2:3:4:5:6:7', '2001:db8::g', '12345::1', '::ffff:300.1.1.1', 'a:b']) {
            expect(addressKey(odd)).toBe(odd);
        }
        expect(addressKey(`${'x'.repeat(100)}:`)).toHaveLength(64);
    });
});

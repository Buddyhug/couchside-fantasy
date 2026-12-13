import { describe, expect, it } from 'vitest';
import { hashToken, newToken, seal, SealError, unseal } from '../src/secrets.js';
import { TEST_KEY } from './helpers/bridge.js';

describe('tokens', () => {
  it('are 32 random bytes, base64url, and stored as a SHA-256', () => {
    const token = newToken();
    expect(token).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(newToken()).not.toBe(token);
    expect(hashToken(token)).toMatch(/^[0-9a-f]{64}$/);
    expect(hashToken(token)).toBe(hashToken(token));
    // FIPS 180-2's test vector for SHA-256.
    expect(hashToken('abc')).toBe('ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad');
  });
});

describe('seal', () => {
  it('encrypts a secret that opens again with the same key and context', () => {
    const sealed = seal(TEST_KEY, 'made-up-refresh-token', 'yahoo:tv-1:refresh');
    expect(sealed.startsWith('v1.')).toBe(true);
    expect(sealed).not.toContain('made-up-refresh-token');
    expect(seal(TEST_KEY, 'made-up-refresh-token', 'yahoo:tv-1:refresh')).not.toBe(sealed);
    expect(unseal(TEST_KEY, sealed, 'yahoo:tv-1:refresh')).toBe('made-up-refresh-token');
  });

  it("won't open with another key, in another place, or changed", () => {
    const sealed = seal(TEST_KEY, 'made-up-refresh-token', 'yahoo:tv-1:refresh');
    expect(() => unseal(Buffer.alloc(32, 8), sealed, 'yahoo:tv-1:refresh')).toThrow(SealError);
    expect(() => unseal(TEST_KEY, sealed, 'yahoo:tv-2:refresh')).toThrow(SealError);
    expect(() => unseal(TEST_KEY, sealed, 'yahoo:tv-1:access')).toThrow(SealError);
    const last = sealed.at(-1) === 'A' ? 'B' : 'A';
    expect(() => unseal(TEST_KEY, sealed.slice(0, -1) + last, 'yahoo:tv-1:refresh')).toThrow(SealError);
    expect(() => unseal(TEST_KEY, 'made-up-refresh-token', 'yahoo:tv-1:refresh')).toThrow(SealError);
    expect(() => unseal(TEST_KEY, 'v1.AAAA', 'yahoo:tv-1:refresh')).toThrow(SealError);
  });

  it('never puts the secret in an error', () => {
    const sealed = seal(TEST_KEY, 'made-up-refresh-token', 'yahoo:tv-1:refresh');
    try {
      unseal(Buffer.alloc(32, 8), sealed, 'yahoo:tv-1:refresh');
    } catch (err) {
      expect(String(err)).not.toContain('made-up-refresh-token');
      expect(String(err)).not.toContain(sealed);
    }
  });
});

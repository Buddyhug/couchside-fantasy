import { createCipheriv, createDecipheriv, createHash, randomBytes } from 'node:crypto';

/** A new random token, such as a device's or a pairing's: 32 bytes, base64url. */
export function newToken(): string {
  return randomBytes(32).toString('base64url');
}

/**
 * How a token is kept in the database: its SHA-256, so a copy of the database holds no
 * token that works. Tokens are 32 random bytes, so a plain hash is enough.
 */
export function hashToken(token: string): string {
  return createHash('sha256').update(token, 'utf8').digest('hex');
}

const SEALED_PREFIX = 'v1.';
const IV_BYTES = 12;
const TAG_BYTES = 16;

/**
 * Encrypts a secret the bridge has to use again, such as a Yahoo refresh token, with
 * AES-256-GCM under TOKEN_ENCRYPTION_KEY. `context` says where it's kept, such as
 * `yahoo:<deviceId>:refresh`: a sealed value copied anywhere else won't open.
 */
export function seal(key: Buffer, plaintext: string, context: string): string {
  const iv = randomBytes(IV_BYTES);
  const cipher = createCipheriv('aes-256-gcm', key, iv, { authTagLength: TAG_BYTES });
  cipher.setAAD(Buffer.from(context, 'utf8'));
  const body = Buffer.concat([cipher.update(plaintext, 'utf8'), cipher.final()]);
  return SEALED_PREFIX + Buffer.concat([iv, body, cipher.getAuthTag()]).toString('base64url');
}

export class SealError extends Error {
  override name = 'SealError';
}

/**
 * Opens what `seal` made. Throws SealError when the key or the context is wrong, or the
 * value was changed. The message never includes the value.
 */
export function unseal(key: Buffer, sealed: string, context: string): string {
  if (!sealed.startsWith(SEALED_PREFIX)) throw new SealError('Not a sealed value');
  const raw = Buffer.from(sealed.slice(SEALED_PREFIX.length), 'base64url');
  if (raw.length < IV_BYTES + TAG_BYTES) throw new SealError('Sealed value is too short');
  try {
    const decipher = createDecipheriv('aes-256-gcm', key, raw.subarray(0, IV_BYTES), { authTagLength: TAG_BYTES });
    decipher.setAAD(Buffer.from(context, 'utf8'));
    decipher.setAuthTag(raw.subarray(raw.length - TAG_BYTES));
    return Buffer.concat([decipher.update(raw.subarray(IV_BYTES, raw.length - TAG_BYTES)), decipher.final()]).toString('utf8');
  } catch {
    throw new SealError('Sealed value would not open: wrong key or context, or it was changed');
  }
}

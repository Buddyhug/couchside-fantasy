import { randomInt, randomUUID } from 'node:crypto';
import type { Db } from '../db/index.js';
import type { Devices } from '../devices.js';
import { hashToken, newToken, SealError, seal, unseal } from '../secrets.js';
import { authorizeUrl, exchangeCode, YahooAuthError, type Fetch, type YahooApp, type YahooTokens } from '../yahoo/oauth.js';
import type { YahooTokenStore } from '../yahoo/tokens.js';

/** How long a pairing code works. */
export const PAIRING_TTL_MS = 10 * 60_000;

/** Pairings open at once, at most: anyone who can reach the bridge can start one. */
export const MAX_OPEN_PAIRINGS = 20;

/** Letters and digits that can't be mistaken for each other: no 0 or O, no 1, I or L. */
export const CODE_ALPHABET = 'ABCDEFGHJKMNPQRSTUVWXYZ23456789';
export const CODE_LENGTH = 8;

/** What POST /pair gives the TV. */
export type PairingStarted = { code: string; url: string; expiresAt: string; pairingToken: string };

/** A pairing a paired TV is asked to allow: its code, as the new device shows it, and when it runs out. */
export type PairingRequest = { id: string; code: string; expiresAt: string };

/** How a finished sign-in left the pairing: the TV's token is ready, or waits for a yes on a paired TV. */
export type Finished = { pairingId: string; deviceId: string; deviceToken: string; pending: PairingRequest | null };

/** A pairing that's still open, as a TV's pairing token finds it. */
export type OpenPairing = { pairingId: string; expiresAt: number };

/**
 * Why a phone's sign-in didn't pair the TV: the link expired or was used already, or
 * Yahoo said no (the reasons of YahooAuthError).
 */
export class PairingError extends Error {
  override name = 'PairingError';

  constructor(
    message: string,
    readonly reason: 'expired' | 'reauth' | 'refused' | 'unavailable',
  ) {
    super(message);
  }
}

export type PairingsDeps = {
  db: Db;
  /** TOKEN_ENCRYPTION_KEY, or for the demo league without one, a key made for the run. */
  key: Buffer;
  /** PUBLIC_URL, where phones reach the bridge. Without it, each pairing's link uses the address the TV asked at. */
  publicUrl?: string;
  /**
   * The phone's sign-in. Left out only for replay's demo league, where the phone opening
   * the link pairs the TV with no sign-in at all (finishWithoutSignIn).
   */
  yahoo?: { app: YahooApp; tokens: YahooTokenStore; fetch: Fetch };
  devices: Devices;
  now: () => number;
  /** How long a code works. Tests shorten it. */
  ttlMs?: number;
  /** PAIRING_APPROVAL=false: no paired TV is asked about new pairings. */
  approval?: boolean;
};

/**
 * Pairing a TV through a phone (HANDOFF 4.1, docs/bridge-api.md): the TV starts a
 * pairing and shows its code; the phone opens the link and signs in to Yahoo; the
 * bridge keeps the Yahoo tokens against a new device and holds the device's token for
 * the TV until the TV connects with it.
 */
export class Pairings {
  constructor(private readonly deps: PairingsDeps) {}

  /** Whether a phone signs in to Yahoo to pair the TV: always, but for replay's demo league. */
  get signsIn(): boolean {
    return this.deps.yahoo !== undefined;
  }

  /**
   * A new pairing for a TV, or null when too many are open. Its link is under PUBLIC_URL,
   * or without one, under `askedAt`: the address the TV reached the bridge at.
   * `byPairedDevice`: a device that's paired already asked (a TV pairing again), so nobody
   * has to allow it.
   */
  start(askedAt?: string, byPairedDevice = false): PairingStarted | null {
    const { db, now } = this.deps;
    const publicUrl = this.deps.publicUrl ?? askedAt;
    if (publicUrl === undefined) throw new Error('A pairing link needs PUBLIC_URL, or the address the TV asked at');
    this.dropExpired();
    if ((db.prepare('SELECT count(*) FROM pairings').pluck().get() as number) >= MAX_OPEN_PAIRINGS) return null;

    const taken = db.prepare('SELECT 1 FROM pairings WHERE code = ?').pluck();
    let code = newCode();
    while (taken.get(code)) code = newCode();
    const pairingToken = newToken();
    const at = now();
    const expiresAt = new Date(at + (this.deps.ttlMs ?? PAIRING_TTL_MS)).toISOString();
    db.prepare('INSERT INTO pairings (id, code, token_hash, created_at, expires_at, approval) VALUES (?, ?, ?, ?, ?, ?)').run(
      randomUUID(),
      code,
      hashToken(pairingToken),
      new Date(at).toISOString(),
      expiresAt,
      byPairedDevice ? 'approved' : null,
    );
    return { code, url: `${publicUrl}/pair/${code}`, expiresAt, pairingToken };
  }

  /**
   * Where to send a phone that opened a pairing link: Yahoo's sign-in, with a new state
   * to come back with. Null when the code is unknown, expired or already used.
   */
  signInUrl(code: string): string | null {
    const { db, yahoo } = this.deps;
    const pairingId = yahoo ? this.openPairing(code) : null;
    if (!yahoo || !pairingId) return null;
    const state = newToken();
    db.prepare('UPDATE pairings SET state_hash = ? WHERE id = ?').run(hashToken(state), pairingId);
    return authorizeUrl(yahoo.app, state);
  }

  /**
   * Replay's demo league: the phone opened the link, and that pairs the TV, with no
   * sign-in. The new device has no Yahoo tokens, so outside the demo it reads nothing
   * and is asked to pair again. Its token waits, sealed, for the TV, as after a sign-in.
   * Null when the code is unknown, expired or already used.
   */
  finishWithoutSignIn(code: string): Finished | null {
    const { db, key, devices } = this.deps;
    if (this.signsIn) throw new Error('Only the demo league pairs without signing in');
    return db.transaction(() => {
      const pairingId = this.openPairing(code);
      if (!pairingId) return null;
      const { deviceId, deviceToken } = devices.add();
      db.prepare('UPDATE pairings SET device_id = ?, device_token = ?, state_hash = NULL WHERE id = ?').run(
        deviceId,
        seal(key, deviceToken, pairingContext(pairingId)),
        pairingId,
      );
      return { pairingId, deviceId, deviceToken, pending: this.askIfNeeded(pairingId) };
    })();
  }

  /**
   * Marks a pairing whose phone just finished as waiting for a yes, when one is needed: a
   * device that can approve has been here lately, and no paired device started this pairing.
   * Until the yes, the TV's token stays sealed here (waitingDeviceToken gives nothing).
   */
  private askIfNeeded(pairingId: string): PairingRequest | null {
    const { db, devices } = this.deps;
    if (this.deps.approval === false) return null;
    const row = db.prepare('SELECT code, expires_at, approval FROM pairings WHERE id = ?').get(pairingId) as
      | { code: string; expires_at: string; approval: string | null }
      | undefined;
    if (!row || row.approval === 'approved' || !devices.hasApprover()) return null;
    db.prepare("UPDATE pairings SET approval = 'pending' WHERE id = ?").run(pairingId);
    return { id: pairingId, code: row.code, expiresAt: row.expires_at };
  }

  /** The pairings waiting for a yes right now, oldest first. */
  requests(): PairingRequest[] {
    const rows = this.deps.db
      .prepare("SELECT id, code, expires_at FROM pairings WHERE approval = 'pending' AND expires_at > ? ORDER BY created_at")
      .all(this.nowIso()) as Array<{ id: string; code: string; expires_at: string }>;
    return rows.map((r) => ({ id: r.id, code: r.code, expiresAt: r.expires_at }));
  }

  /**
   * A paired TV answered "Let this device pair?". Yes: the new device's token, for its TV.
   * No: the pairing and its device are forgotten, with the Yahoo tokens kept for it.
   * Null when the pairing isn't waiting any more (answered on another TV, or expired).
   */
  decide(pairingId: string, allow: boolean): { deviceToken: string | null } | null {
    const { db, devices } = this.deps;
    return db.transaction(() => {
      const deviceId = db
        .prepare("SELECT device_id FROM pairings WHERE id = ? AND approval = 'pending' AND expires_at > ?")
        .pluck()
        .get(pairingId, this.nowIso()) as string | undefined;
      if (!deviceId) return null;
      if (!allow) {
        devices.remove(deviceId); // the pairing goes with it
        db.prepare('DELETE FROM pairings WHERE id = ?').run(pairingId);
        return { deviceToken: null };
      }
      db.prepare("UPDATE pairings SET approval = 'approved' WHERE id = ?").run(pairingId);
      return { deviceToken: this.waitingDeviceToken(pairingId) };
    })();
  }

  /** The open, unfinished pairing with this code, as typed, or null. */
  private openPairing(code: string): string | null {
    const normalized = normalizeCode(code);
    if (!normalized) return null;
    const pairingId = this.deps.db
      .prepare('SELECT id FROM pairings WHERE code = ? AND device_id IS NULL AND expires_at > ?')
      .pluck()
      .get(normalized, this.nowIso()) as string | undefined;
    return pairingId ?? null;
  }

  /** The open, unfinished pairing a phone's sign-in state belongs to, or null. */
  pairingForState(state: string): string | null {
    const pairingId = this.deps.db
      .prepare('SELECT id FROM pairings WHERE state_hash = ? AND device_id IS NULL AND expires_at > ?')
      .pluck()
      .get(hashToken(state), this.nowIso()) as string | undefined;
    return pairingId ?? null;
  }

  /**
   * Yahoo sent the phone back with a sign-in code: trades it for tokens, adds the device
   * with them, and keeps the device's token, sealed, for the TV. Throws PairingError.
   */
  async complete(state: string, code: string): Promise<Finished> {
    const { db, key, yahoo, devices, now } = this.deps;
    if (!yahoo || !this.pairingForState(state)) throw expired();

    let yahooTokens: YahooTokens;
    try {
      yahooTokens = await exchangeCode(yahoo.app, code, yahoo.fetch, now());
    } catch (err) {
      if (err instanceof YahooAuthError) throw new PairingError(err.message, err.reason);
      throw err;
    }

    return db.transaction(() => {
      // Again: it may have finished or expired while Yahoo answered.
      const pairingId = this.pairingForState(state);
      if (!pairingId) throw expired();
      const { deviceId, deviceToken } = devices.add();
      yahoo.tokens.save(deviceId, yahooTokens);
      db.prepare('UPDATE pairings SET device_id = ?, device_token = ?, state_hash = NULL WHERE id = ?').run(
        deviceId,
        seal(key, deviceToken, pairingContext(pairingId)),
        pairingId,
      );
      return { pairingId, deviceId, deviceToken, pending: this.askIfNeeded(pairingId) };
    })();
  }

  /** The open pairing a TV's pairing token belongs to, finished or not, or null. */
  verifyToken(token: string): OpenPairing | null {
    const row = this.deps.db
      .prepare('SELECT id, expires_at FROM pairings WHERE token_hash = ? AND expires_at > ?')
      .get(hashToken(token), this.nowIso()) as { id: string; expires_at: string } | undefined;
    return row ? { pairingId: row.id, expiresAt: Date.parse(row.expires_at) } : null;
  }

  /**
   * The device token waiting for a pairing's TV, once the phone has finished (and, when a
   * paired TV is asked, once it said yes), or null.
   * Also null for one sealed under another key, as by an earlier run of the demo league:
   * nobody can open it, so that TV waits for its code to run out and starts again.
   */
  waitingDeviceToken(pairingId: string): string | null {
    const sealed = this.deps.db
      .prepare("SELECT device_token FROM pairings WHERE id = ? AND expires_at > ? AND (approval IS NULL OR approval = 'approved')")
      .pluck()
      .get(pairingId, this.nowIso()) as string | null | undefined;
    if (!sealed) return null;
    try {
      return unseal(this.deps.key, sealed, pairingContext(pairingId));
    } catch (err) {
      if (err instanceof SealError) return null;
      throw err;
    }
  }

  /**
   * A device connected with its own token, so its TV has it: the pairing is done with,
   * pairing token and all. Returns the pairing's id, if it was still there.
   */
  deviceConnected(deviceId: string): string | null {
    const { db } = this.deps;
    const pairingId = db.prepare('SELECT id FROM pairings WHERE device_id = ?').pluck().get(deviceId) as string | undefined;
    if (!pairingId) return null;
    db.prepare('DELETE FROM pairings WHERE id = ?').run(pairingId);
    return pairingId;
  }

  /** Forgets expired pairings, and devices whose TV never connected with the token: nobody has it. */
  private dropExpired(): void {
    const { db } = this.deps;
    const at = this.nowIso();
    db.transaction(() => {
      db.prepare(
        `DELETE FROM devices WHERE last_seen_at IS NULL
           AND id IN (SELECT device_id FROM pairings WHERE expires_at <= ? AND device_id IS NOT NULL)`,
      ).run(at);
      db.prepare('DELETE FROM pairings WHERE expires_at <= ?').run(at);
    })();
  }

  private nowIso(): string {
    return new Date(this.deps.now()).toISOString();
  }
}

/** A code as typed: any case, with spaces or a dash. Null when it can't be a code. */
export function normalizeCode(typed: string): string | null {
  const code = typed.toUpperCase().replace(/[\s-]/g, '');
  return code.length === CODE_LENGTH && [...code].every((c) => CODE_ALPHABET.includes(c)) ? code : null;
}

function newCode(): string {
  return Array.from({ length: CODE_LENGTH }, () => CODE_ALPHABET[randomInt(CODE_ALPHABET.length)]).join('');
}

function expired(): PairingError {
  return new PairingError('This sign-in link has expired or was already used', 'expired');
}

/** What a waiting device token is sealed to: its pairing. */
function pairingContext(pairingId: string): string {
  return `pairing:${pairingId}:device-token`;
}

import { createPrivateKey, sign, type KeyObject } from 'node:crypto';
import http2 from 'node:http2';
import type { Matchup } from '../calc/types.js';
import type { Play } from '../chat/types.js';
import type { Db } from '../db/index.js';

export const APNS_SANDBOX_HOST = 'https://api.sandbox.push.apple.com';
export const APNS_PRODUCTION_HOST = 'https://api.push.apple.com';
/** Minimum interval between Live Activity pushes to the same device (docs/bridge-api.md). */
export const APNS_THROTTLE_MS = 5_000;
/** APNs provider tokens are valid for up to 60 minutes; rotate at 45 minutes. */
const JWT_TTL_MS = 45 * 60_000;
const APNS_HEX_TOKEN = /^[0-9a-fA-F]{32,512}$/;

export type ApnsConfig = {
  teamId: string;
  keyId: string;
  keyP8: string;
  bundleId: string;
  env: 'development' | 'production';
};

/** Live Activity content state defined in docs/bridge-api.md. */
export type LiveActivityContentState = {
  me: number;
  opp: number;
  winChance: number;
  need: number;
  yetToPlay: number;
  last?: { side: 'me' | 'opp'; text: string; points: number };
};

export type ApnsSendResult = { status: number; reason?: string };

/** Injectable transport so tests never touch Apple's live APNs servers. */
export type ApnsTransport = (req: {
  url: string;
  path: string;
  headers: Record<string, string>;
  body: string;
}) => Promise<ApnsSendResult>;

/** Persists iPhone companion ActivityKit push-to-update tokens per paired device. */
export class ApnsTokenStore {
  constructor(
    private readonly db: Db,
    private readonly now: () => number = Date.now,
  ) {}

  save(deviceId: string, pushToken: string): boolean {
    const clean = pushToken.trim();
    if (!APNS_HEX_TOKEN.test(clean)) return false;
    this.db
      .prepare(
        `INSERT INTO apns_tokens (device_id, push_token, updated_at)
         VALUES (?, ?, ?)
         ON CONFLICT(device_id) DO UPDATE SET push_token = excluded.push_token, updated_at = excluded.updated_at`,
      )
      .run(deviceId, clean, new Date(this.now()).toISOString());
    return true;
  }

  get(deviceId: string): string | null {
    const row = this.db.prepare('SELECT push_token FROM apns_tokens WHERE device_id = ?').get(deviceId) as
      | { push_token: string }
      | undefined;
    return row?.push_token ?? null;
  }

  remove(deviceId: string): boolean {
    return this.db.prepare('DELETE FROM apns_tokens WHERE device_id = ?').run(deviceId).changes > 0;
  }
}

/** Builds the exact Live Activity content state documented in docs/bridge-api.md. */
export function buildLiveActivityState(matchup: Matchup, lastPlay?: Play): LiveActivityContentState {
  const yetToPlay = matchup.me.roster.filter((p) => p.slot !== 'BN' && p.slot !== 'IR' && p.state === 'pre').length;
  const last =
    lastPlay && lastPlay.side && typeof lastPlay.fantasyPoints === 'number'
      ? {
          side: lastPlay.side,
          text: lastPlay.text,
          points: Math.round(lastPlay.fantasyPoints * 10) / 10,
        }
      : undefined;
  return {
    me: Math.round(matchup.me.points * 10) / 10,
    opp: Math.round(matchup.opp.points * 10) / 10,
    winChance: Math.round(matchup.winChance),
    need: Math.round(matchup.need * 10) / 10,
    yetToPlay,
    ...(last ? { last } : {}),
  };
}

/** Creates an ES256 APNs provider JWT (`alg: ES256`, IEEE P1363 signature format). */
export function signApnsJwt(key: KeyObject, teamId: string, keyId: string, nowMs: number): string {
  const header = base64url(JSON.stringify({ alg: 'ES256', kid: keyId }));
  const payload = base64url(JSON.stringify({ iss: teamId, iat: Math.floor(nowMs / 1000) }));
  const signingInput = `${header}.${payload}`;
  const signature = sign('sha256', Buffer.from(signingInput, 'utf8'), { key, dsaEncoding: 'ieee-p1363' });
  return `${signingInput}.${signature.toString('base64url')}`;
}

export type ApnsPusherOptions = {
  config: ApnsConfig;
  tokens: ApnsTokenStore;
  transport?: ApnsTransport;
  now?: () => number;
  throttleMs?: number;
  log?: { warn(details: object, message: string): void };
};

/**
 * Pushes Live Activity updates to paired iPhone companions via APNs HTTP/2
 * (HANDOFF §4.8, docs/bridge-api.md): throttled to at most once every 5s per device,
 * deduplicated per state, ends the activity when the matchup goes final, and cleans up
 * expired tokens on HTTP 410 Gone.
 */
export class ApnsPusher {
  readonly #config: ApnsConfig;
  readonly #tokens: ApnsTokenStore;
  readonly #transport: ApnsTransport;
  readonly #now: () => number;
  readonly #throttleMs: number;
  readonly #log: { warn(details: object, message: string): void } | undefined;
  readonly #key: KeyObject;
  readonly #lastSent = new Map<string, { at: number; body: string }>();
  readonly #pending = new Map<string, NodeJS.Timeout>();
  #cachedJwt: { token: string; issuedAt: number } | undefined;

  constructor(options: ApnsPusherOptions) {
    this.#config = options.config;
    this.#tokens = options.tokens;
    this.#transport = options.transport ?? defaultHttp2Transport;
    this.#now = options.now ?? Date.now;
    this.#throttleMs = options.throttleMs ?? APNS_THROTTLE_MS;
    this.#log = options.log;
    this.#key = createPrivateKey(options.config.keyP8);
  }

  /** Cancels any pending throttled or spoiler-delayed pushes on shutdown. */
  close(): void {
    for (const timer of this.#pending.values()) clearTimeout(timer);
    this.#pending.clear();
  }

  /** Schedules or immediately delivers a Live Activity push for [deviceId]. */
  async notifyMatchup(deviceId: string, matchup: Matchup, lastPlay?: Play, delaySec = 0): Promise<boolean> {
    const pushToken = this.#tokens.get(deviceId);
    if (!pushToken) return false;

    const event = matchup.status === 'final' ? 'end' : 'update';
    const contentState = buildLiveActivityState(matchup, lastPlay);
    const dedupeKey = JSON.stringify({ event, contentState });
    const prev = this.#lastSent.get(deviceId);
    if (prev && prev.body === dedupeKey) return false;

    const waitMs = Math.max(
      delaySec > 0 ? Math.min(180_000, Math.round(delaySec * 1000)) : 0,
      prev ? Math.max(0, this.#throttleMs - (this.#now() - prev.at)) : 0,
    );

    if (waitMs > 0) {
      const existingTimer = this.#pending.get(deviceId);
      if (existingTimer) clearTimeout(existingTimer);
      const timer = setTimeout(() => {
        this.#pending.delete(deviceId);
        void this.#deliver(deviceId, pushToken, event, contentState, dedupeKey);
      }, waitMs);
      timer.unref?.();
      this.#pending.set(deviceId, timer);
      return true;
    }

    return this.#deliver(deviceId, pushToken, event, contentState, dedupeKey);
  }

  async #deliver(
    deviceId: string,
    pushToken: string,
    event: 'update' | 'end',
    contentState: LiveActivityContentState,
    dedupeKey: string,
  ): Promise<boolean> {
    const nowMs = this.#now();
    const ts = Math.floor(nowMs / 1000);
    const aps: Record<string, unknown> = {
      timestamp: ts,
      event,
      'content-state': contentState,
    };
    if (event === 'end') {
      // Dismiss automatically 15 minutes after the matchup goes final.
      aps['dismissal-date'] = ts + 15 * 60;
    }

    const host = this.#config.env === 'production' ? APNS_PRODUCTION_HOST : APNS_SANDBOX_HOST;
    const body = JSON.stringify({ aps });
    try {
      const result = await this.#transport({
        url: host,
        path: `/3/device/${pushToken}`,
        headers: {
          ':method': 'POST',
          ':path': `/3/device/${pushToken}`,
          authorization: `bearer ${this.#jwt(nowMs)}`,
          'apns-topic': `${this.#config.bundleId}.push-type.liveactivity`,
          'apns-push-type': 'liveactivity',
          'apns-priority': '10',
          'content-type': 'application/json',
        },
        body,
      });
      if (result.status === 200) {
        this.#lastSent.set(deviceId, { at: nowMs, body: dedupeKey });
        return true;
      }
      if (result.status === 410 || result.reason === 'Unregistered' || result.reason === 'BadDeviceToken') {
        this.#tokens.remove(deviceId);
        this.#lastSent.delete(deviceId);
      }
      this.#log?.warn({ status: result.status, reason: result.reason }, 'APNs Live Activity push rejected');
      return false;
    } catch (err) {
      this.#log?.warn({ err: err instanceof Error ? err.name : String(err) }, 'APNs Live Activity push failed');
      return false;
    }
  }

  #jwt(nowMs: number): string {
    if (this.#cachedJwt && nowMs - this.#cachedJwt.issuedAt < JWT_TTL_MS) {
      return this.#cachedJwt.token;
    }
    const token = signApnsJwt(this.#key, this.#config.teamId, this.#config.keyId, nowMs);
    this.#cachedJwt = { token, issuedAt: nowMs };
    return token;
  }
}

/** Checks whether all four APNs environment settings are configured. */
export function apnsReady(apns?: {
  teamId?: string;
  keyId?: string;
  keyP8?: string;
  bundleId?: string;
  env?: 'development' | 'production';
}): ApnsConfig | null {
  if (!apns?.teamId || !apns.keyId || !apns.keyP8 || !apns.bundleId) return null;
  return {
    teamId: apns.teamId,
    keyId: apns.keyId,
    keyP8: apns.keyP8,
    bundleId: apns.bundleId,
    env: apns.env ?? 'development',
  };
}

function base64url(text: string): string {
  return Buffer.from(text, 'utf8').toString('base64url');
}

async function defaultHttp2Transport(req: {
  url: string;
  path: string;
  headers: Record<string, string>;
  body: string;
}): Promise<ApnsSendResult> {
  return new Promise<ApnsSendResult>((resolve, reject) => {
    const client = http2.connect(req.url);
    let settled = false;
    const finish = (fn: () => void) => {
      if (settled) return;
      settled = true;
      client.close();
      fn();
    };
    const timer = setTimeout(() => finish(() => reject(new Error('APNs timeout'))), 10_000);
    timer.unref?.();
    client.on('error', (err) => {
      clearTimeout(timer);
      finish(() => reject(err));
    });
    const stream = client.request(req.headers);
    let status = 0;
    const chunks: Buffer[] = [];
    stream.on('response', (headers) => {
      status = Number(headers[':status'] ?? 0);
    });
    stream.on('data', (chunk: Buffer) => chunks.push(chunk));
    stream.on('end', () => {
      clearTimeout(timer);
      let reason: string | undefined;
      try {
        const parsed = JSON.parse(Buffer.concat(chunks).toString('utf8')) as { reason?: unknown };
        if (typeof parsed.reason === 'string') reason = parsed.reason;
      } catch {
        // 200 responses have an empty body.
      }
      finish(() => resolve({ status, ...(reason ? { reason } : {}) }));
    });
    stream.on('error', (err) => {
      clearTimeout(timer);
      finish(() => reject(err));
    });
    stream.end(req.body);
  });
}

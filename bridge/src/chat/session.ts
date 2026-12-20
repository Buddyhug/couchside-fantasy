import { createHash, createHmac, timingSafeEqual } from 'node:crypto';
import { newToken } from '../secrets.js';
import { YAHOO_API_URL } from '../yahoo/api.js';
import { type Fetch, authorizeUrl, exchangeCode, type YahooApp } from '../yahoo/oauth.js';
import { isObject, members, resource, text, type Json, type JsonObject } from '../yahoo/json.js';
import { leagueKeyOf } from '../yahoo/leagues.js';

export const CHAT_COOKIE_NAME = 'couchside_chat';
export const CHAT_SESSION_TTL_MS = 7 * 24 * 60 * 60_000;
const LOGIN_STATE_TTL_MS = 10 * 60_000;
const MAX_PENDING_STATES = 100;

/** Verified leaguemate chat identity carried in the signed HttpOnly cookie. */
export type ChatSession = {
  leagueId: string;
  teamId: string;
  teamName: string;
  userId: string;
  exp: number;
};

export type YahooChatTeam = {
  leagueId: string;
  teamId: string;
  teamName: string;
};

/**
 * Signs and verifies HttpOnly chat session cookies using HMAC-SHA256 under
 * `SESSION_SECRET` (HANDOFF §4.8 & §4.9), and tracks short-lived Yahoo OAuth
 * login states for leaguemates joining `/chat`.
 */
export class ChatSessionManager {
  readonly #secret: Buffer;
  readonly #now: () => number;
  readonly #pendingStates = new Map<string, number>();

  constructor(secret: string | Buffer, now: () => number = Date.now) {
    this.#secret = typeof secret === 'string' ? createHash('sha256').update(secret, 'utf8').digest() : secret;
    this.#now = now;
  }

  /** Creates a signed cookie token for [session]. */
  sign(input: Omit<ChatSession, 'exp'>, ttlMs = CHAT_SESSION_TTL_MS): string {
    const payload: ChatSession = {
      leagueId: input.leagueId,
      teamId: input.teamId,
      teamName: input.teamName.trim().slice(0, 60) || input.teamId,
      userId: input.userId,
      exp: this.#now() + ttlMs,
    };
    const encoded = Buffer.from(JSON.stringify(payload), 'utf8').toString('base64url');
    const sig = this.#mac(encoded);
    return `${encoded}.${sig}`;
  }

  /** Verifies a signed cookie token, returning null if tampered, malformed, or expired. */
  verify(token: string | undefined): ChatSession | null {
    if (!token) return null;
    const dot = token.indexOf('.');
    if (dot <= 0 || dot === token.length - 1) return null;
    const encoded = token.slice(0, dot);
    const providedSig = token.slice(dot + 1);
    const expectedSig = this.#mac(encoded);
    const a = Buffer.from(providedSig, 'utf8');
    const b = Buffer.from(expectedSig, 'utf8');
    if (a.length !== b.length || !timingSafeEqual(a, b)) return null;
    try {
      const parsed = JSON.parse(Buffer.from(encoded, 'base64url').toString('utf8')) as Json;
      if (!isObject(parsed)) return null;
      const { leagueId, teamId, teamName, userId, exp } = parsed;
      if (
        typeof leagueId !== 'string' ||
        typeof teamId !== 'string' ||
        typeof teamName !== 'string' ||
        typeof userId !== 'string' ||
        typeof exp !== 'number' ||
        !leagueId ||
        !teamId ||
        exp <= this.#now()
      ) {
        return null;
      }
      return { leagueId, teamId, teamName, userId, exp };
    } catch {
      return null;
    }
  }

  /** Extracts and verifies the `couchside_chat` cookie from a `Cookie` HTTP header. */
  verifyCookieHeader(cookieHeader: string | undefined): ChatSession | null {
    return this.verify(readCookie(cookieHeader, CHAT_COOKIE_NAME));
  }

  /** Builds a Set-Cookie header value for a signed session. */
  cookieHeader(token: string, secure: boolean): string {
    const maxAge = Math.floor(CHAT_SESSION_TTL_MS / 1000);
    return `${CHAT_COOKIE_NAME}=${token}; HttpOnly; SameSite=Lax; Path=/; Max-Age=${maxAge}${secure ? '; Secure' : ''}`;
  }

  /** Builds a Set-Cookie header value that clears the chat session cookie. */
  clearCookieHeader(secure: boolean): string {
    return `${CHAT_COOKIE_NAME}=; HttpOnly; SameSite=Lax; Path=/; Max-Age=0${secure ? '; Secure' : ''}`;
  }

  /** Starts a Yahoo OAuth sign-in for `/chat`, returning the redirect URL (or null if saturated). */
  startYahooLogin(app: YahooApp): string | null {
    this.#pruneStates();
    if (this.#pendingStates.size >= MAX_PENDING_STATES) return null;
    const state = newToken();
    this.#pendingStates.set(stateHash(state), this.#now() + LOGIN_STATE_TTL_MS);
    return authorizeUrl(app, state);
  }

  /** Returns true if [state] belongs to a pending `/chat` Yahoo login, without consuming it. */
  hasLoginState(state: string): boolean {
    this.#pruneStates();
    const exp = this.#pendingStates.get(stateHash(state));
    return exp !== undefined && exp > this.#now();
  }

  /** Consumes a pending `/chat` Yahoo login state. Returns false if unknown or expired. */
  consumeLoginState(state: string): boolean {
    this.#pruneStates();
    const key = stateHash(state);
    const exp = this.#pendingStates.get(key);
    this.#pendingStates.delete(key);
    return exp !== undefined && exp > this.#now();
  }

  /** Exchanges a Yahoo OAuth code and reads the user's NFL teams for league membership check. */
  async fetchYahooTeams(app: YahooApp, code: string, fetchImpl: Fetch): Promise<YahooChatTeam[]> {
    const tokens = await exchangeCode(app, code, fetchImpl, this.#now());
    const res = await fetchImpl(`${YAHOO_API_URL}users;use_login=1/games;game_keys=nfl/teams?format=json`, {
      headers: { Authorization: `Bearer ${tokens.accessToken}`, Accept: 'application/json' },
      signal: AbortSignal.timeout(15_000),
    });
    if (!res.ok) throw new Error(`Yahoo teams lookup failed (HTTP ${res.status})`);
    const body = (await res.json()) as Json;
    if (!isObject(body) || !isObject(body.fantasy_content)) return [];
    return parseUserTeams(body.fantasy_content);
  }

  #mac(encoded: string): string {
    return createHmac('sha256', this.#secret).update(encoded, 'utf8').digest('base64url');
  }

  #pruneStates(): void {
    const now = this.#now();
    for (const [key, exp] of this.#pendingStates) {
      if (exp <= now) this.#pendingStates.delete(key);
    }
  }
}

/** Parses `users;use_login=1/games;game_keys=nfl/teams` into `(leagueId, teamId, teamName)` triples. */
export function parseUserTeams(content: JsonObject): YahooChatTeam[] {
  const out: YahooChatTeam[] = [];
  const games = members(content.users, 'user').flatMap((u) => members(u.games, 'game'));
  for (const game of games) {
    for (const team of members(game.teams, 'team')) {
      const info = resource(team);
      const teamId = text(info.team_key);
      if (!teamId) continue;
      const leagueId = leagueKeyOf(teamId);
      const teamName = text(info.name) ?? teamId;
      out.push({ leagueId, teamId, teamName });
    }
  }
  return out;
}

export function readCookie(header: string | undefined, name: string): string | undefined {
  if (!header) return undefined;
  for (const part of header.split(';')) {
    const eq = part.indexOf('=');
    if (eq <= 0) continue;
    const k = part.slice(0, eq).trim();
    if (k === name) return part.slice(eq + 1).trim() || undefined;
  }
  return undefined;
}

function stateHash(state: string): string {
  return createHash('sha256').update(state, 'utf8').digest('hex');
}

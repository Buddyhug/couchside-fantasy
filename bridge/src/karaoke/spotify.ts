import { createHash, randomBytes } from 'node:crypto';
import type { FastifyInstance, FastifyReply, FastifyRequest } from 'fastify';
import { z } from 'zod';
import type { Db } from '../db/index.js';
import { SealError, seal, unseal } from '../secrets.js';

/**
 * Song names from the owner's Spotify playlists, to look for in the songs folder or on YouTube. Nothing
 * plays from Spotify: its terms don't let its music be mixed, scored or shown with words. Each TV signs in
 * once from a phone (authorization code with PKCE, so there's no client secret), read-only.
 */

export type SpotifyPlaylist = { id: string; name: string; owner: string; songs: number };
export type SpotifySong = { title: string; artist: string };

export class SpotifyError extends Error {
  constructor(
    readonly code: 'spotify_off' | 'spotify_signed_out' | 'spotify_refused' | 'spotify_busy' | 'spotify_unavailable' | 'not_found',
    message: string,
  ) {
    super(message);
  }
}

const ACCOUNTS = 'https://accounts.spotify.com';
const API = 'https://api.spotify.com/v1';
const SCOPE = 'playlist-read-private playlist-read-collaborative';
const TICKET_MS = 10 * 60_000;
const MAX_TICKETS = 200;
/** Names are read again after this, so a changed playlist shows soon. */
const FRESH_MS = 5 * 60_000;
const MAX_PLAYLISTS = 200;
const MAX_SONGS = 500;
const PLAYLIST_ID = /^[A-Za-z0-9]{10,40}$/;

const OFF = "Spotify isn't set up yet (SPOTIFY_CLIENT_ID in the bridge's .env).";
const SIGNED_OUT = 'Sign in to Spotify again.';

const tokenAnswer = z.object({ access_token: z.string().min(1), expires_in: z.coerce.number().positive().catch(3600), refresh_token: z.string().min(1).optional() });
const count = z.object({ total: z.number() }).nullish().catch(null);
const playlistsPage = z.object({
  items: z.array(
    z.object({ id: z.string(), name: z.string().catch(''), owner: z.object({ display_name: z.string().nullish() }).nullish().catch(null), items: count, tracks: count }).nullable().catch(null),
  ),
  next: z.string().nullish(),
});
const track = z.object({ type: z.string().catch('track'), name: z.string().nullish(), artists: z.array(z.object({ name: z.string().nullish() })).catch([]) }).nullish().catch(null);
// `track` is the older name of `item`.
const songsPage = z.object({ items: z.array(z.object({ item: track, track }).catch({ item: null, track: null })), next: z.string().nullish() });

type Ticket = { deviceId: string; at: number; state?: string; verifier?: string };

export class SpotifyPlaylists {
  /** Sign-ins under way, by the one-time code in the link the phone opens. */
  private readonly tickets = new Map<string, Ticket>();
  private readonly access = new Map<string, { token: string; until: number }>();
  private readonly renewing = new Map<string, Promise<string>>();
  private readonly kept = new Map<string, { at: number; value: unknown }>();

  constructor(
    private readonly deps: { db: Db; key: Buffer | undefined; clientId: string | undefined; publicUrl: string | undefined; fetch?: typeof fetch; now?: () => number },
  ) {}

  private get now(): number {
    return (this.deps.now ?? Date.now)();
  }

  /** What's missing before anybody can sign in, or null when it's all there. */
  get problem(): string | null {
    if (!this.deps.clientId) return OFF;
    // Spotify sends the phone back only to an https address.
    if (!this.deps.publicUrl?.startsWith('https://')) return "Spotify sign-in needs PUBLIC_URL in the bridge's .env, starting with https.";
    if (!this.deps.key) return "Spotify sign-in needs TOKEN_ENCRYPTION_KEY in the bridge's .env.";
    return null;
  }

  get on(): boolean {
    return this.problem === null;
  }

  status(deviceId: string): { state: 'off' | 'signed_out' | 'ready'; problem?: string } {
    const problem = this.problem;
    if (problem) return { state: 'off', problem };
    return { state: this.refreshToken(deviceId) ? 'ready' : 'signed_out' };
  }

  /** A link for a phone that starts this TV's sign-in, good for ten minutes. */
  connect(deviceId: string): string {
    if (this.problem) throw new SpotifyError('spotify_off', this.problem);
    const at = this.now;
    for (const [id, t] of this.tickets) if (t.at <= at - TICKET_MS || t.deviceId === deviceId) this.tickets.delete(id);
    if (this.tickets.size >= MAX_TICKETS) throw new SpotifyError('spotify_busy', 'Too many sign-ins at once. Try again in a few minutes.');
    const ticket = randomBytes(18).toString('base64url');
    this.tickets.set(ticket, { deviceId, at });
    return `${this.deps.publicUrl}/karaoke/spotify/go/${ticket}`;
  }

  /** Spotify's sign-in page for a phone holding [ticket], or null when the link is too old. */
  authorizeUrl(ticket: string): string | null {
    const t = this.ticket(ticket);
    if (!t || this.problem) return null;
    t.state = randomBytes(18).toString('base64url');
    t.verifier = randomBytes(48).toString('base64url');
    return `${ACCOUNTS}/authorize?${new URLSearchParams({
      client_id: this.deps.clientId!,
      response_type: 'code',
      redirect_uri: this.redirectUri,
      scope: SCOPE,
      state: t.state,
      code_challenge_method: 'S256',
      code_challenge: createHash('sha256').update(t.verifier).digest('base64url'),
    })}`;
  }

  /** The phone is back from Spotify. False when the sign-in is too old or was already used. Throws [SpotifyError]. */
  async finish(state: string, code: string | undefined): Promise<boolean> {
    const found = [...this.tickets].find(([, t]) => t.state !== undefined && t.state === state);
    if (!found) return false;
    const [id, t] = found;
    this.tickets.delete(id);
    if (t.at <= this.now - TICKET_MS || !t.verifier) return false;
    if (!code) throw new SpotifyError('spotify_refused', "Spotify wasn't allowed. Scan the code on the TV to try again.");
    const answer = await this.tokens({ grant_type: 'authorization_code', code, redirect_uri: this.redirectUri, code_verifier: t.verifier });
    if (!answer.refresh_token) throw new SpotifyError('spotify_refused', 'Spotify gave no lasting sign-in. Try again.');
    this.forget(t.deviceId);
    this.keep(t.deviceId, answer);
    return true;
  }

  /** Forgets this TV's sign-in and everything read with it. */
  disconnect(deviceId: string): void {
    this.deps.db.prepare('DELETE FROM spotify_tokens WHERE device_id = ?').run(deviceId);
    this.forget(deviceId);
  }

  async playlists(deviceId: string): Promise<SpotifyPlaylist[]> {
    return this.fresh(`${deviceId}|playlists`, async () => {
      const out: SpotifyPlaylist[] = [];
      for (let offset = 0; offset < MAX_PLAYLISTS; offset += 50) {
        const page = playlistsPage.parse(await this.get(deviceId, `/me/playlists?limit=50&offset=${offset}`));
        for (const p of page.items) {
          if (p && PLAYLIST_ID.test(p.id)) out.push({ id: p.id, name: p.name || 'Untitled playlist', owner: p.owner?.display_name ?? '', songs: p.items?.total ?? p.tracks?.total ?? 0 });
        }
        if (!page.next) break;
      }
      return out;
    });
  }

  /** The songs on a playlist, without podcasts, gaps and repeats. */
  async songs(deviceId: string, playlistId: string): Promise<SpotifySong[]> {
    if (!PLAYLIST_ID.test(playlistId)) throw new SpotifyError('not_found', "Spotify doesn't have that playlist.");
    return this.fresh(`${deviceId}|${playlistId}`, async () => {
      const out = new Map<string, SpotifySong>();
      for (let offset = 0; offset < MAX_SONGS; offset += 100) {
        const page = songsPage.parse(await this.get(deviceId, `/playlists/${playlistId}/items?limit=100&offset=${offset}`));
        for (const row of page.items) {
          const t = row.item ?? row.track;
          if (!t?.name || t.type !== 'track') continue;
          const song = { title: t.name, artist: t.artists.map((a) => a.name ?? '').filter(Boolean).join(', ') };
          out.set(`${song.title}|${song.artist}`, song);
        }
        if (!page.next) break;
      }
      return [...out.values()];
    });
  }

  private get redirectUri(): string {
    return `${this.deps.publicUrl}/karaoke/spotify/callback`;
  }

  private ticket(id: string): Ticket | null {
    const t = this.tickets.get(id);
    return t && t.at > this.now - TICKET_MS ? t : null;
  }

  private forget(deviceId: string): void {
    this.access.delete(deviceId);
    for (const key of this.kept.keys()) if (key.startsWith(`${deviceId}|`)) this.kept.delete(key);
  }

  private async fresh<T>(key: string, load: () => Promise<T>): Promise<T> {
    const at = this.now;
    for (const [k, v] of this.kept) if (v.at <= at - FRESH_MS) this.kept.delete(k);
    const hit = this.kept.get(key);
    if (hit) return hit.value as T;
    const value = await load();
    this.kept.set(key, { at, value });
    return value;
  }

  private refreshToken(deviceId: string): string | null {
    const sealed = this.deps.db.prepare('SELECT refresh_token FROM spotify_tokens WHERE device_id = ?').pluck().get(deviceId) as string | undefined;
    if (!sealed || !this.deps.key) return null;
    try {
      return unseal(this.deps.key, sealed, context(deviceId));
    } catch (err) {
      // Sealed under an older TOKEN_ENCRYPTION_KEY: sign in again.
      if (err instanceof SealError) return null;
      throw err;
    }
  }

  private keep(deviceId: string, answer: z.infer<typeof tokenAnswer>): string {
    this.access.set(deviceId, { token: answer.access_token, until: this.now + answer.expires_in * 1000 - 60_000 });
    // Spotify may swap the refresh token each time; without a new one the old one stays good.
    if (answer.refresh_token) {
      this.deps.db
        .prepare('INSERT INTO spotify_tokens (device_id, refresh_token, updated_at) VALUES (?, ?, ?) ON CONFLICT (device_id) DO UPDATE SET refresh_token = excluded.refresh_token, updated_at = excluded.updated_at')
        .run(deviceId, seal(this.deps.key!, answer.refresh_token, context(deviceId)), new Date(this.now).toISOString());
    }
    return answer.access_token;
  }

  private async accessToken(deviceId: string): Promise<string> {
    if (this.problem) throw new SpotifyError('spotify_off', this.problem);
    const held = this.access.get(deviceId);
    if (held && held.until > this.now) return held.token;
    // One renewal at a time: a second would use a refresh token the first already swapped.
    const running = this.renewing.get(deviceId);
    if (running) return running;
    const refresh = this.refreshToken(deviceId);
    if (!refresh) throw new SpotifyError('spotify_signed_out', SIGNED_OUT);
    const job = this.tokens({ grant_type: 'refresh_token', refresh_token: refresh })
      .then((answer) => {
        // Signed out while Spotify was answering: don't bring the sign-in back.
        if (this.refreshToken(deviceId) !== refresh) throw new SpotifyError('spotify_signed_out', SIGNED_OUT);
        return this.keep(deviceId, answer);
      })
      .catch((err) => {
        if (err instanceof SpotifyError && err.code === 'spotify_signed_out' && this.refreshToken(deviceId) === refresh) this.disconnect(deviceId);
        throw err;
      })
      .finally(() => this.renewing.delete(deviceId));
    this.renewing.set(deviceId, job);
    return job;
  }

  private async tokens(form: Record<string, string>): Promise<z.infer<typeof tokenAnswer>> {
    const res = await this.ask(`${ACCOUNTS}/api/token`, { method: 'POST', body: new URLSearchParams({ ...form, client_id: this.deps.clientId! }) });
    const body: unknown = await res.json().catch(() => null);
    if (res.ok) {
      const parsed = tokenAnswer.safeParse(body);
      if (parsed.success) return parsed.data;
    }
    if ((body as { error?: unknown } | null)?.error === 'invalid_grant') throw new SpotifyError('spotify_signed_out', SIGNED_OUT);
    if (res.status === 400 || res.status === 401 || res.status === 403) {
      throw new SpotifyError('spotify_refused', "Spotify turned the sign-in down. Check SPOTIFY_CLIENT_ID in the bridge's .env and the redirect address in your Spotify app.");
    }
    throw unavailable();
  }

  private async get(deviceId: string, path: string, again = true): Promise<unknown> {
    const token = await this.accessToken(deviceId);
    const res = await this.ask(API + path, { headers: { Authorization: `Bearer ${token}` } });
    if (res.ok) return res.json();
    if (res.status === 401 && again) {
      this.access.delete(deviceId);
      return this.get(deviceId, path, false);
    }
    if (res.status === 401) throw new SpotifyError('spotify_signed_out', SIGNED_OUT);
    if (res.status === 429) throw new SpotifyError('spotify_busy', 'Spotify asked us to slow down. Try again in a minute.');
    if (path.startsWith('/playlists/') && (res.status === 403 || res.status === 404)) {
      throw new SpotifyError('not_found', "Spotify doesn't share the songs on this playlist. Copy them to a playlist of your own to use them here.");
    }
    if (res.status === 403) throw new SpotifyError('spotify_refused', "Spotify won't share your playlists. The Spotify app's owner needs Premium, and your account must be added to the app.");
    throw unavailable();
  }

  private async ask(url: string, init: RequestInit): Promise<Response> {
    try {
      return await (this.deps.fetch ?? fetch)(url, { ...init, signal: AbortSignal.timeout(10_000) });
    } catch {
      throw unavailable();
    }
  }
}

const unavailable = () => new SpotifyError('spotify_unavailable', "Spotify isn't answering. Try again in a minute.");
const context = (deviceId: string): string => `spotify:${deviceId}:refresh`;

const STATUS: Record<SpotifyError['code'], number> = { spotify_off: 409, spotify_signed_out: 409, spotify_refused: 502, spotify_busy: 429, spotify_unavailable: 502, not_found: 404 };

export function registerSpotifyRoutes(app: FastifyInstance, opts: { authenticate: (req: FastifyRequest) => string | null; spotify: SpotifyPlaylists }): void {
  const { spotify } = opts;

  const forTv = async (req: FastifyRequest, reply: FastifyReply, answer: (deviceId: string) => unknown) => {
    void reply.header('Cache-Control', 'no-store');
    const deviceId = opts.authenticate(req);
    if (!deviceId) return reply.code(401).send({ error: 'unauthorized', message: 'Pair this TV with the bridge first.' });
    try {
      return await reply.send(await answer(deviceId));
    } catch (err) {
      if (err instanceof SpotifyError) return reply.code(STATUS[err.code]).send({ error: err.code, message: err.message });
      if (err instanceof z.ZodError) return reply.code(502).send({ error: 'spotify_unavailable', message: "Spotify's answer didn't make sense. Try again in a minute." });
      throw err;
    }
  };

  app.get('/karaoke/spotify', (req, reply) => forTv(req, reply, (id) => spotify.status(id)));
  app.post('/karaoke/spotify/connect', (req, reply) => forTv(req, reply, (id) => ({ url: spotify.connect(id) })));
  app.delete('/karaoke/spotify', (req, reply) =>
    forTv(req, reply, (id) => {
      spotify.disconnect(id);
      return spotify.status(id);
    }),
  );
  app.get('/karaoke/spotify/playlists', (req, reply) => forTv(req, reply, async (id) => ({ playlists: await spotify.playlists(id) })));
  app.get('/karaoke/spotify/playlists/:id', (req, reply) =>
    forTv(req, reply, async (id) => ({ songs: await spotify.songs(id, (req.params as { id: string }).id) })),
  );

  // ---- The phone's part of the sign-in ----

  const page = (reply: FastifyReply, status: number, title: string, text: string) =>
    reply
      .code(status)
      .header('Cache-Control', 'no-store')
      .header('Content-Security-Policy', "default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'")
      .header('Referrer-Policy', 'no-referrer')
      .type('text/html; charset=utf-8')
      .send(phonePage(title, text));
  const OLD = 'This sign-in link is too old or was already used. Open Spotify on the TV again and scan the new code.';

  app.get('/karaoke/spotify/go/:ticket', async (req, reply) => {
    const url = spotify.authorizeUrl((req.params as { ticket: string }).ticket);
    if (!url) return page(reply, 410, 'Scan again', OLD);
    return reply.header('Cache-Control', 'no-store').header('Referrer-Policy', 'no-referrer').redirect(url);
  });

  app.get('/karaoke/spotify/callback', async (req, reply) => {
    const q = (req.query ?? {}) as Record<string, unknown>;
    try {
      const done = await spotify.finish(typeof q.state === 'string' ? q.state : '', typeof q.code === 'string' ? q.code : undefined);
      return done ? page(reply, 200, "You're signed in", 'Your playlists are on the TV now. You can close this page.') : page(reply, 410, 'Scan again', OLD);
    } catch (err) {
      if (err instanceof SpotifyError) return page(reply, 502, "That didn't work", err.code === 'spotify_signed_out' ? OLD : err.message);
      throw err;
    }
  });
}

/** Only fixed text goes in here, never anything from the address. */
function phonePage(title: string, text: string): string {
  return `<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>Couchside karaoke</title><style>
body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#1d2029;color:#fff;font:18px/1.45 Quicksand,system-ui,sans-serif}
main{max-width:24rem;padding:2rem 1.5rem}h1{font-size:1.6rem;margin:0 0 .75rem}p{margin:0;color:#cfccd6}</style></head><body><main><h1>${title}</h1><p>${text}</p></main></body></html>`;
}

import { createHash, randomBytes } from 'node:crypto';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import Fastify from 'fastify';
import { afterEach, describe, expect, it } from 'vitest';
import { openDb, type Db } from '../src/db/index.js';
import { registerSpotifyRoutes, SpotifyPlaylists } from '../src/karaoke/spotify.js';

const cleanup: (() => void)[] = [];
afterEach(() => {
  while (cleanup.length) cleanup.pop()!();
});

const LIST = 'pl00000000000000000001';
const HIDDEN = 'pl00000000000000000002';

/** Spotify's sign-in and playlist answers, in the shape its API reference gives. */
function fakeSpotify() {
  const seen = { tokens: [] as URLSearchParams[], reads: [] as string[], issued: 0, valid: '', revoked: false };
  const fetchFn = (async (address: string, init: RequestInit) => {
    const url = new URL(address);
    if (url.host === 'accounts.spotify.com') {
      const form = init.body as URLSearchParams;
      seen.tokens.push(form);
      if (seen.revoked) return Response.json({ error: 'invalid_grant' }, { status: 400 });
      seen.valid = `access-${++seen.issued}`;
      return Response.json({ access_token: seen.valid, token_type: 'Bearer', expires_in: 3600, refresh_token: `refresh-${seen.issued}` });
    }
    seen.reads.push(url.pathname + url.search);
    if ((init.headers as Record<string, string>).Authorization !== `Bearer ${seen.valid}`) return Response.json({ error: { status: 401 } }, { status: 401 });
    if (url.pathname === '/v1/me/playlists') {
      return Response.json({ items: [{ id: LIST, name: 'Road trip', owner: { display_name: 'David' }, items: { total: 3 } }, null, { id: HIDDEN, name: 'Top hits', owner: { display_name: 'Spotify' }, tracks: { total: 50 } }], next: null });
    }
    if (url.pathname === `/v1/playlists/${LIST}/items`) {
      const second = url.searchParams.get('offset') === '100';
      return Response.json(
        second
          ? { items: [{ item: { type: 'track', name: 'Paper Lanterns', artists: [{ name: 'Ivy Marlow' }] } }], next: null }
          : {
              items: [
                { item: { type: 'track', name: 'Neon Harbor', artists: [{ name: 'The Midnight Fleet' }, { name: 'Ivy Marlow' }] } },
                { item: { type: 'episode', name: 'A podcast' } },
                { item: null },
                { track: { type: 'track', name: 'Neon Harbor', artists: [{ name: 'The Midnight Fleet' }, { name: 'Ivy Marlow' }] } },
              ],
              next: 'https://api.spotify.com/v1/more',
            },
      );
    }
    return Response.json({ error: { status: 403 } }, { status: 403 });
  }) as unknown as typeof fetch;
  return { seen, fetchFn };
}

function setUp(over: { clientId?: string | undefined; publicUrl?: string } = {}) {
  const dir = mkdtempSync(join(tmpdir(), 'couchside-spotify-'));
  const db: Db = openDb(dir);
  cleanup.push(() => {
    db.close();
    rmSync(dir, { recursive: true, force: true });
  });
  for (const id of ['tv-1', 'tv-2']) db.prepare('INSERT INTO devices (id, token_hash, created_at) VALUES (?, ?, ?)').run(id, id, 'now');
  const clock = { t: 1_000_000 };
  const { seen, fetchFn } = fakeSpotify();
  const spotify = new SpotifyPlaylists({ db, key: randomBytes(32), clientId: 'client', publicUrl: 'https://tv.example', fetch: fetchFn, now: () => clock.t, ...over });
  const app = Fastify();
  registerSpotifyRoutes(app, { authenticate: (req) => (typeof req.headers.tv === 'string' ? req.headers.tv : null), spotify });
  const tv = (url: string, method: 'GET' | 'POST' | 'DELETE' = 'GET', device = 'tv-1') => app.inject({ method, url, headers: { tv: device } });
  const signIn = async (device = 'tv-1') => {
    const link = new URL((await tv('/karaoke/spotify/connect', 'POST', device)).json().url);
    const go = await app.inject({ url: link.pathname });
    const to = new URL(go.headers.location as string);
    return { link, to, back: await app.inject({ url: `/karaoke/spotify/callback?code=abc&state=${to.searchParams.get('state')}` }) };
  };
  return { app, db, seen, clock, tv, signIn };
}

describe('Spotify playlists', () => {
  it('signs a TV in from a phone, with PKCE, and keeps the sign-in sealed', async () => {
    const { app, db, seen, tv, signIn } = setUp();
    expect((await app.inject({ url: '/karaoke/spotify' })).statusCode).toBe(401);
    expect((await tv('/karaoke/spotify')).json()).toEqual({ state: 'signed_out' });
    expect((await tv('/karaoke/spotify/playlists')).json()).toMatchObject({ error: 'spotify_signed_out' });
    const { to, back } = await signIn();
    expect(to.origin + to.pathname).toBe('https://accounts.spotify.com/authorize');
    expect(to.searchParams.get('redirect_uri')).toBe('https://tv.example/karaoke/spotify/callback');
    expect(back.statusCode).toBe(200);
    const form = seen.tokens[0]!;
    expect(createHash('sha256').update(form.get('code_verifier')!).digest('base64url')).toBe(to.searchParams.get('code_challenge'));
    expect((await tv('/karaoke/spotify')).json()).toEqual({ state: 'ready' });
    // Another TV has its own sign-in.
    expect((await tv('/karaoke/spotify', 'GET', 'tv-2')).json()).toEqual({ state: 'signed_out' });
    expect(db.prepare('SELECT refresh_token FROM spotify_tokens').pluck().get()).not.toContain('refresh-1');
  });

  it('takes a sign-in link once, and only for ten minutes', async () => {
    const { app, clock, tv, signIn } = setUp();
    const { to, link } = await signIn();
    expect((await app.inject({ url: `/karaoke/spotify/callback?code=abc&state=${to.searchParams.get('state')}` })).statusCode).toBe(410);
    expect((await app.inject({ url: link.pathname })).statusCode).toBe(410);
    expect((await app.inject({ url: '/karaoke/spotify/callback?code=abc' })).statusCode).toBe(410);
    const late = new URL((await tv('/karaoke/spotify/connect', 'POST')).json().url);
    clock.t += 11 * 60_000;
    expect((await app.inject({ url: late.pathname })).statusCode).toBe(410);
  });

  it('says so when the person turns Spotify down', async () => {
    const { app, tv } = setUp();
    const link = new URL((await tv('/karaoke/spotify/connect', 'POST')).json().url);
    const to = new URL((await app.inject({ url: link.pathname })).headers.location as string);
    const back = await app.inject({ url: `/karaoke/spotify/callback?error=access_denied&state=${to.searchParams.get('state')}` });
    expect(back.statusCode).toBe(502);
    expect(back.body).not.toContain('access_denied');
    expect((await tv('/karaoke/spotify')).json().state).toBe('signed_out');
  });

  it('lists playlists and their songs, without podcasts, gaps or repeats', async () => {
    const { seen, clock, tv, signIn } = setUp();
    await signIn();
    expect((await tv('/karaoke/spotify/playlists')).json().playlists).toEqual([
      { id: LIST, name: 'Road trip', owner: 'David', songs: 3 },
      { id: HIDDEN, name: 'Top hits', owner: 'Spotify', songs: 50 },
    ]);
    const songs = [
      { title: 'Neon Harbor', artist: 'The Midnight Fleet, Ivy Marlow' },
      { title: 'Paper Lanterns', artist: 'Ivy Marlow' },
    ];
    expect((await tv(`/karaoke/spotify/playlists/${LIST}`)).json().songs).toEqual(songs);
    const reads = seen.reads.length;
    await tv(`/karaoke/spotify/playlists/${LIST}`);
    expect(seen.reads).toHaveLength(reads);
    expect((await tv(`/karaoke/spotify/playlists/${HIDDEN}`)).json().message).toContain("doesn't share");
    expect((await tv('/karaoke/spotify/playlists/..%2Fme')).statusCode).toBe(404);
    // An hour on, the access token is renewed with the newest refresh token.
    clock.t += 2 * 60 * 60_000;
    expect((await tv(`/karaoke/spotify/playlists/${LIST}`)).json().songs).toEqual(songs);
    expect(seen.tokens[1]!.get('refresh_token')).toBe('refresh-1');
  });

  it('asks to sign in again once Spotify takes the sign-in back, and forgets it on request', async () => {
    const { db, seen, clock, tv, signIn } = setUp();
    await signIn();
    seen.revoked = true;
    clock.t += 2 * 60 * 60_000;
    expect((await tv('/karaoke/spotify/playlists')).json().error).toBe('spotify_signed_out');
    expect((await tv('/karaoke/spotify')).json().state).toBe('signed_out');
    seen.revoked = false;
    await signIn();
    expect((await tv('/karaoke/spotify', 'DELETE')).json().state).toBe('signed_out');
    expect(db.prepare('SELECT COUNT(*) FROM spotify_tokens').pluck().get()).toBe(0);
  });

  it('says what is missing when it is off', async () => {
    expect((await setUp({ clientId: undefined }).tv('/karaoke/spotify')).json()).toMatchObject({ state: 'off', problem: expect.stringContaining('SPOTIFY_CLIENT_ID') });
    const plain = setUp({ publicUrl: 'http://192.168.1.2:8787' });
    expect((await plain.tv('/karaoke/spotify')).json()).toMatchObject({ state: 'off', problem: expect.stringContaining('PUBLIC_URL') });
    expect((await plain.tv('/karaoke/spotify/connect', 'POST')).statusCode).toBe(409);
  });
});

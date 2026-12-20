import { readFileSync } from 'node:fs';
import type { FastifyInstance } from 'fastify';
import { afterEach, describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
import type { Fetch } from '../src/yahoo/oauth.js';
import { memoryDb, PAIRING_CONFIG, yahooFixture } from './helpers/bridge.js';

/** The optional ESPN step on the phone's page after a Yahoo sign-in (docs/bridge-api.md, Pairing). */
let app: FastifyInstance | undefined;

afterEach(async () => {
  await app?.close();
  app = undefined;
});

/** Made-up ESPN cookies, in the shape of real ones. */
const ESPN_S2 = 'AEBmadeUpEspnS2Value%2Bnot%2Freal%3DAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA';
const SWID = '{0A1B2C3D-4E5F-4A6B-8C7D-9E0F1A2B3C4D}';

/** A real public league's answer, names made up (test/fixtures/README.md, espn/). */
const league = readFileSync(new URL('./fixtures/espn/league-2018.json', import.meta.url), 'utf8');

/**
 * Yahoo's token endpoint answers the sign-in; ESPN answers league 368876 with the fixture,
 * says league 222 doesn't exist, and that league 333 is private.
 */
function fakeSites(): { fetch: Fetch; espnCalls: string[]; espnCookies: (string | undefined)[] } {
  const espnCalls: string[] = [];
  const espnCookies: (string | undefined)[] = [];
  const fetch: Fetch = async (input, init) => {
    const url = String(input);
    if (!url.includes('espn.com')) return new Response(JSON.stringify(yahooFixture('oauth-token')), { status: 200, headers: { 'Content-Type': 'application/json' } });
    espnCalls.push(url);
    const cookie = (init?.headers as Record<string, string> | undefined)?.Cookie;
    espnCookies.push(cookie);
    if (url.includes('/leagues/222')) return new Response('{"messages":["not found"]}', { status: 404 });
    // League 333 is private: it answers only with the made-up SWID's cookies.
    if (url.includes('/leagues/333') && !cookie?.includes(`SWID=${SWID}`)) return new Response('{"messages":["private"]}', { status: 401 });
    return new Response(league, { status: 200, headers: { 'Content-Type': 'application/json' } });
  };
  return { fetch, espnCalls, espnCookies };
}

async function signedIn() {
  const db = memoryDb();
  const sites = fakeSites();
  app = await buildApp({ config: PAIRING_CONFIG, db, fetch: sites.fetch });
  const started = (await app.inject({ method: 'POST', url: '/pair' })).json<{ code: string }>();
  const phone = await app.inject({ method: 'GET', url: `/pair/${started.code}` });
  const state = new URL(String(phone.headers.location)).searchParams.get('state') ?? '';
  const page = await app.inject({ method: 'GET', url: `/oauth/yahoo/callback?code=made-up-auth-code&state=${state}` });
  const ticket = /name="ticket" value="([^"]+)"/.exec(page.body)?.[1] ?? '';
  return { db, page, ticket, espnCalls: sites.espnCalls, espnCookies: sites.espnCookies };
}

function send(fields: Record<string, string>) {
  return app!.inject({
    method: 'POST',
    url: '/pair/espn',
    headers: { 'content-type': 'application/x-www-form-urlencoded' },
    payload: new URLSearchParams(fields).toString(),
  });
}

describe('the ESPN step after pairing', () => {
  it('offers an ESPN league on the page after the sign-in, next to the Sleeper step', async () => {
    const { page, ticket } = await signedIn();
    expect(page.statusCode).toBe(200);
    expect(page.body).toContain('On ESPN too?');
    expect(page.body).toContain('action="../../pair/espn"');
    expect(page.body).toContain('action="../../pair/sleeper"');
    expect(ticket.length).toBeGreaterThan(20);
  });

  it("finds the league from its link, shows its teams escaped, and adds the one picked", async () => {
    const { db, ticket, espnCalls } = await signedIn();
    const link = 'https://fantasy.espn.com/football/league?leagueId=368876&seasonId=2026';
    const teams = await send({ ticket, league: link });
    expect(teams.statusCode).toBe(200);
    expect(teams.body).toContain('Couch &#38; Co. League');
    expect(teams.body).toContain('Which team is yours?');
    expect(teams.body).toContain('name="league" value="368876"');
    expect(teams.body).toContain('value="2"');
    // League, team and owner names are user-written.
    expect(teams.body).toContain('&#60;Draft&#62; Dodgers');
    expect(teams.body).not.toContain('<Draft>');
    expect(espnCalls.at(-1)).toContain('368876');

    const added = await send({ ticket, league: '368876', team: '2' });
    expect(added.statusCode).toBe(200);
    expect(added.body).toContain('Your TV can follow Sofa Kings in Couch &#38; Co. League too.');
    expect(added.body).toContain('Add another ESPN league');
    const row = db.prepare('SELECT league_id, team_id FROM espn_leagues').get();
    expect(row).toEqual({ league_id: '368876', team_id: 2 });

    // The same page can still add the Sleeper username.
    expect(added.body).toContain('On Sleeper too?');
  });

  it('says why when ESPN has no such league, it is private, the team is wrong or nothing was typed', async () => {
    const { db, ticket } = await signedIn();
    const unknown = await send({ ticket, league: '222' });
    expect(unknown.statusCode).toBe(400);
    expect(unknown.body).toContain('ESPN has no league with that ID this season.');
    expect(unknown.body).toContain('value="222"');

    const closed = await send({ ticket, league: '333' });
    expect(closed.statusCode).toBe(400);
    expect(closed.body).toContain('private');

    const garbage = await send({ ticket, league: '<script>' });
    expect(garbage.statusCode).toBe(400);
    expect(garbage.body).toContain('That isn&#39;t an ESPN league.');
    expect(garbage.body).not.toContain('<script>');

    const noTeam = await send({ ticket, league: '368876', team: '6' });
    expect(noTeam.statusCode).toBe(400);
    expect(noTeam.body).toContain('That ESPN league has no team with that number.');
    expect(noTeam.body).toContain('Which team is yours?');

    expect((await send({ ticket, league: '' })).statusCode).toBe(400);
    expect(db.prepare('SELECT COUNT(*) AS n FROM espn_leagues').get()).toEqual({ n: 0 });
  });

  it('keeps the cookies for a private league, reads it with them, and never puts them back in the page', async () => {
    const { db, page, ticket, espnCookies } = await signedIn();
    expect(page.body).toContain('Private league?');
    expect(page.body).toContain('name="espn_s2"');

    const half = await send({ ticket, league: '333', espn_s2: ESPN_S2 });
    expect(half.statusCode).toBe(400);
    expect(half.body).toContain('both espn_s2 and SWID');
    expect(db.prepare('SELECT COUNT(*) AS n FROM espn_cookies').get()).toEqual({ n: 0 });

    const teams = await send({ ticket, league: '333', espn_s2: ESPN_S2, swid: SWID.slice(1, -1).toLowerCase() });
    expect(teams.statusCode).toBe(200);
    expect(teams.body).toContain('Which team is yours?');
    expect(teams.body).not.toContain(ESPN_S2);
    expect(teams.body).not.toContain(SWID.slice(1, 9));
    expect(espnCookies.at(-1)).toBe(`espn_s2=${ESPN_S2}; SWID=${SWID}`);
    const row = JSON.stringify(db.prepare('SELECT * FROM espn_cookies').all());
    expect(row).not.toContain(ESPN_S2);

    // Picking the team needs no cookies on the form: the device's are kept.
    const added = await send({ ticket, league: '333', team: '2' });
    expect(added.statusCode).toBe(200);
    expect(added.body).toContain('Your ESPN sign-in is saved');
    expect(db.prepare('SELECT league_id, team_id FROM espn_leagues').get()).toEqual({ league_id: '333', team_id: 2 });

    const bad = await send({ ticket, league: '333', espn_s2: 'short', swid: SWID });
    expect(bad.statusCode).toBe(400);
    expect(bad.body).toContain('espn_s2 is too short');
  });

  it('turns away a missing or made-up ticket', async () => {
    await signedIn();
    expect((await send({ league: '368876', team: '2' })).statusCode).toBe(410);
    expect((await send({ ticket: 'made-up', league: '368876', team: '2' })).statusCode).toBe(410);
  });
});

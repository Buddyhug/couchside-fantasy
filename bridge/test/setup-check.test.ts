import { createServer } from 'node:net';
import type { AddressInfo } from 'node:net';
import type { FastifyInstance } from 'fastify';
import { afterEach, describe, expect, it } from 'vitest';
import { buildBridge } from '../src/app.js';
import { loadConfig } from '../src/config.js';
import { MADE_UP_CODE, runChecks, snapshotFindings, type Section } from '../src/setup/check.js';
import { VERSION } from '../src/version.js';
import { YAHOO_TOKEN_URL, type Fetch } from '../src/yahoo/oauth.js';
import {
  fakeYahooApi,
  leagueRoutes,
  memoryDb,
  pairedDevice,
  PAIRING_CONFIG,
  TEST_KEY,
  testClock,
  yahooFixture,
  type YahooAnswer,
} from './helpers/bridge.js';
import { week14Games } from './helpers/matchup.js';

const BY_HAND = { yahooLiveMs: 3_600_000, yahooQuietMs: 3_600_000, rostersMs: 3_600_000, feedLiveMs: 3_600_000, feedQuietMs: 3_600_000 };

/** The four Phase 1 values, made up, as .env holds them. */
const READY_ENV = {
  PUBLIC_URL: 'https://bridge.example.com',
  TOKEN_ENCRYPTION_KEY: TEST_KEY.toString('base64'),
  YAHOO_CLIENT_ID: 'made-up-client-id',
  YAHOO_CLIENT_SECRET: 'made-up-client-secret',
};

/** Yahoo's answer to a made-up sign-in code from an app it knows. */
const YAHOO_KNOWS_APP: YahooAnswer = { status: 400, body: yahooFixture('oauth-invalid-authorization-code') };
const PHONE_ADDRESS_HEALTH = 'https://bridge.example.com/health';
const BRIDGE_ANSWERS: YahooAnswer = { body: { ok: true, version: VERSION } };

let app: FastifyInstance | undefined;

afterEach(async () => {
  await app?.close();
  app = undefined;
});

/**
 * A bridge listening on this computer, Yahoo answering from the fixtures, with a paired
 * device that follows the made-up matchup unless told not to.
 */
async function bridge(options: { follow?: boolean; yahoo?: Record<string, YahooAnswer | YahooAnswer[]> } = {}) {
  const clock = testClock(Date.parse('2026-12-13T22:40:00.000Z'));
  const yahoo = fakeYahooApi(options.yahoo ?? leagueRoutes());
  const db = memoryDb();
  const { deviceToken } = pairedDevice(db, clock.now, yahoo.fetch);
  const built = await buildBridge({ config: PAIRING_CONFIG, db, fetch: yahoo.fetch, now: clock.now, cadence: BY_HAND });
  app = built.app;
  built.live.setGames(week14Games());
  if (options.follow !== false) {
    const res = await app.inject({
      method: 'PUT',
      url: '/device/settings',
      headers: { authorization: `Bearer ${deviceToken}` },
      payload: { leagueId: '470.l.10001', teamId: '470.l.10001.t.3' },
    });
    expect(res.statusCode).toBe(204);
  }
  await app.listen({ host: '127.0.0.1', port: 0 });
  const { port } = app.server.address() as AddressInfo;
  return { address: `http://127.0.0.1:${port}`, deviceToken };
}

/** An address on this computer where nothing listens. */
async function closedAddress(): Promise<string> {
  const server = createServer();
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address() as AddressInfo;
  await new Promise((resolve) => server.close(resolve));
  return `http://127.0.0.1:${port}`;
}

type Asked = { url: string; form: URLSearchParams; authorization: string | null };

/**
 * What the check reaches beyond this computer, Yahoo's sign-in and PUBLIC_URL, answered
 * by URL. Addresses on this computer go to the real bridge.
 */
function outside(answers: Record<string, YahooAnswer>): { fetch: Fetch; asked: Asked[] } {
  const asked: Asked[] = [];
  const fake: Fetch = async (input, init) => {
    const url = String(input);
    if (url.startsWith('http://127.0.0.1:')) return fetch(input, init);
    asked.push({ url, form: new URLSearchParams(String(init?.body ?? '')), authorization: new Headers(init?.headers).get('authorization') });
    const answer = answers[url];
    if (!answer) throw new Error(`the check asked for ${url}, which the test didn't expect`);
    if (answer instanceof Error) throw answer;
    return new Response(typeof answer.body === 'string' ? answer.body : JSON.stringify(answer.body), { status: answer.status ?? 200 });
  };
  return { fetch: fake, asked };
}

/** fetch's error for a name this computer can't find, or a certificate it doesn't trust. */
function fetchFailed(code: string): Error {
  return new TypeError('fetch failed', { cause: Object.assign(new Error(`made-up ${code}`), { code }) });
}

function lines(sections: Section[]): string[] {
  return sections.flatMap((section) => section.findings.map((f) => `${f.mark} ${f.text}`));
}

function problems(sections: Section[]): string[] {
  return sections.flatMap((section) => section.findings.filter((f) => f.mark === 'problem').map((f) => f.text));
}

async function check(env: Record<string, string>, bridgeAt: string, deviceToken: string | undefined, answers: Record<string, YahooAnswer>) {
  const world = outside(answers);
  const sections = await runChecks({ config: loadConfig(env), bridge: bridgeAt, deviceToken, fetch: world.fetch, timeoutMs: 5_000 });
  return { sections, asked: world.asked };
}

describe('npm run check', () => {
  it("says when ESPN's scoreboard isn't answering the bridge", async () => {
    const here = 'http://localhost:8787';
    const stale = { body: { ok: true, version: VERSION, games: { feed: 'stale', updatedAt: '2026-12-20T18:20:00.000Z' } } };
    const { sections } = await check(READY_ENV, here, undefined, { [YAHOO_TOKEN_URL]: YAHOO_KNOWS_APP, [`${here}/health`]: stale, [PHONE_ADDRESS_HEALTH]: stale });
    expect(problems(sections)).toContain(
      "ESPN's scoreboard isn't answering the bridge. Its games are from 2026-12-20T18:20:00.000Z. TVs are showing that scores are delayed. It keeps trying, up to once a minute.",
    );
    const fine = { body: { ok: true, version: VERSION, games: { feed: 'ok', updatedAt: '2026-12-20T18:20:00.000Z' } } };
    const again = await check(READY_ENV, here, undefined, { [YAHOO_TOKEN_URL]: YAHOO_KNOWS_APP, [`${here}/health`]: fine, [PHONE_ADDRESS_HEALTH]: fine });
    expect(problems(again.sections).filter((p) => p.includes('ESPN'))).toEqual([]);
  });

  it('finds nothing to fix when all is ready, and shows the matchup a TV would get', async () => {
    const { address, deviceToken } = await bridge();
    const { sections, asked } = await check(READY_ENV, address, deviceToken, {
      [YAHOO_TOKEN_URL]: YAHOO_KNOWS_APP,
      [PHONE_ADDRESS_HEALTH]: BRIDGE_ANSWERS,
    });

    expect(problems(sections)).toEqual([]);
    expect(lines(sections)).toEqual([
      'ok PUBLIC_URL is https://bridge.example.com.',
      'ok TOKEN_ENCRYPTION_KEY is set.',
      'ok YAHOO_CLIENT_ID and YAHOO_CLIENT_SECRET are set.',
      'note Its redirect URI must be exactly https://bridge.example.com/oauth/yahoo/callback, and it needs Fantasy Sports with Read.',
      'ok Yahoo knows this client ID: it turned down a made-up sign-in code, as it should. The secret gets tested when you sign in (npm run pair).',
      `ok Running at ${address}, version ${VERSION}.`,
      'ok https://bridge.example.com reaches the bridge from this computer.',
      'note On your phone, https://bridge.example.com/pair should open a page that asks for a code.',
      'ok Paired: the bridge knows this computer.',
      'ok Follows Made-up Main League (½-PPR Superflex), week 14.',
      'ok Couch Potatoes 85.9 (projected 97.9) against Taco <Tuesday> & Co 79.4 (projected 88.7). Win chance 71%.',
      'ok Couch Potatoes: 10 starters, 3 on the bench or IR.',
      'ok Taco <Tuesday> & Co: 10 starters, 1 on the bench or IR.',
      "note Compare these with Yahoo's app: the matchup, rosters, projections and points should match (HANDOFF §7, Phase 1).",
      'ok The game feed has 12 NFL games this week.',
    ]);

    const rosters = sections.flatMap((s) => s.findings).filter((f) => f.detail);
    expect(rosters.map((f) => f.detail!.length)).toEqual([13, 11]);
    expect(rosters[0]!.detail![0]).toBe('QB    Avery Stone (QB, PHI)  18.5');
    expect(rosters[1]!.detail![0]).toBe('QB    Blake Turner (QB, DAL)  15.2');

    // Yahoo was asked the way the bridge asks at a real sign-in, with a made-up code.
    const signIn = asked.filter((a) => a.url === YAHOO_TOKEN_URL);
    expect(signIn).toHaveLength(1);
    expect(Object.fromEntries(signIn[0]!.form)).toEqual({
      grant_type: 'authorization_code',
      code: MADE_UP_CODE,
      redirect_uri: 'https://bridge.example.com/oauth/yahoo/callback',
    });
    expect(signIn[0]!.authorization).toBe(`Basic ${Buffer.from('made-up-client-id:made-up-client-secret').toString('base64')}`);
  });

  it('names what .env still needs, and says the bridge is not running', async () => {
    const nowhere = await closedAddress();
    const { sections, asked } = await check({}, nowhere, undefined, {});

    expect(problems(sections)).toEqual([
      'PUBLIC_URL is missing: the https address your phone reaches the bridge at. README.md, under "An HTTPS address for phones", gets one with Tailscale.',
      'TOKEN_ENCRYPTION_KEY is missing. .env.example says how to make one.',
      "YAHOO_CLIENT_ID and YAHOO_CLIENT_SECRET are missing. Both are on your app's page at developer.yahoo.com/apps.",
      `Not running at ${nowhere}: nothing is listening there. Start it with npm run dev, then check again.`,
    ]);
    expect(lines(sections)).toContain('note Checked once .env has PUBLIC_URL, YAHOO_CLIENT_ID and YAHOO_CLIENT_SECRET.');
    expect(lines(sections)).toContain('note Not paired yet. When the rest is ready: npm run pair, then npm run follow.');
    expect(asked).toEqual([]);
  });

  it('names the one Yahoo value missing', async () => {
    const { address } = await bridge();
    const { sections } = await check({ ...READY_ENV, YAHOO_CLIENT_SECRET: '' }, address, undefined, { [PHONE_ADDRESS_HEALTH]: BRIDGE_ANSWERS });
    expect(problems(sections)).toEqual(["YAHOO_CLIENT_SECRET is missing. Both are on your app's page at developer.yahoo.com/apps."]);
  });

  it("says a phone can't open a localhost PUBLIC_URL, and doesn't try it", async () => {
    const { address } = await bridge();
    const { sections, asked } = await check({ ...READY_ENV, PUBLIC_URL: 'http://localhost:8787' }, address, undefined, {
      [YAHOO_TOKEN_URL]: YAHOO_KNOWS_APP,
    });
    expect(problems(sections)).toEqual([
      'PUBLIC_URL is http://localhost:8787, which a phone can\'t open. README.md, under "An HTTPS address for phones", gets one with Tailscale.',
    ]);
    expect(asked.map((a) => a.url)).toEqual([YAHOO_TOKEN_URL]);
  });

  it("tells a client ID Yahoo doesn't know from a secret it turns down", async () => {
    const { address } = await bridge();
    const answers = (signIn: YahooAnswer) => ({ [YAHOO_TOKEN_URL]: signIn, [PHONE_ADDRESS_HEALTH]: BRIDGE_ANSWERS });

    const unknownId = await check(READY_ENV, address, undefined, answers({ status: 400, body: yahooFixture('oauth-invalid-consumer-key') }));
    expect(problems(unknownId.sections)).toEqual(["Yahoo doesn't know this client ID. Copy YAHOO_CLIENT_ID again from your app's page."]);

    const badSecret = await check(READY_ENV, address, undefined, answers({ status: 401, body: { error: 'invalid_client' } }));
    expect(problems(badSecret.sections)).toEqual([
      "Yahoo turned down the client ID or secret (HTTP 401, invalid_client). Copy both again from your app's page.",
    ]);

    const other = await check(READY_ENV, address, undefined, answers({ status: 400, body: { error: 'MADE_UP_PROBLEM' } }));
    expect(problems(other.sections)).toEqual([
      "Yahoo turned the app down (HTTP 400, MADE_UP_PROBLEM). Check YAHOO_CLIENT_ID and YAHOO_CLIENT_SECRET against your app's page.",
    ]);
  });

  it("doesn't count Yahoo being out of reach as a problem with the app", async () => {
    const { address } = await bridge();
    const { sections } = await check(READY_ENV, address, undefined, {
      [YAHOO_TOKEN_URL]: new TypeError('fetch failed'),
      [PHONE_ADDRESS_HEALTH]: BRIDGE_ANSWERS,
    });
    expect(problems(sections)).toEqual([]);
    expect(lines(sections)).toContain("note Couldn't reach Yahoo's sign-in, so the app wasn't checked.");
  });

  it("says why PUBLIC_URL doesn't reach the bridge", async () => {
    const { address } = await bridge();
    const viaPhone = async (answer: YahooAnswer) =>
      problems((await check(READY_ENV, address, undefined, { [YAHOO_TOKEN_URL]: YAHOO_KNOWS_APP, [PHONE_ADDRESS_HEALTH]: answer })).sections);

    expect(await viaPhone(fetchFailed('ENOTFOUND'))).toEqual([
      "Your phone's address, https://bridge.example.com, doesn't reach the bridge: this computer can't find that name (if it's a Tailscale address, is Tailscale on here?).",
    ]);
    expect(await viaPhone(fetchFailed('DEPTH_ZERO_SELF_SIGNED_CERT'))).toEqual([
      "Your phone's address, https://bridge.example.com, doesn't reach the bridge: its https certificate isn't trusted (DEPTH_ZERO_SELF_SIGNED_CERT), and phones won't trust it either.",
    ]);
    expect(await viaPhone({ status: 404, body: '<html>Not Found</html>' })).toEqual([
      "https://bridge.example.com answers, but not as the bridge (HTTP 404). Check that it forwards to the bridge's port.",
    ]);
    expect(await viaPhone({ status: 503, body: { ok: false, version: VERSION } })).toEqual([
      "https://bridge.example.com reaches a bridge whose database isn't working (HTTP 503).",
    ]);

    // Nothing about Tailscale for an address that isn't Tailscale's.
    const refused = await check(READY_ENV, address, undefined, { [YAHOO_TOKEN_URL]: YAHOO_KNOWS_APP, [PHONE_ADDRESS_HEALTH]: fetchFailed('ECONNREFUSED') });
    expect(problems(refused.sections)).toEqual(["Your phone's address, https://bridge.example.com, doesn't reach the bridge: nothing is listening there."]);
    expect(lines(refused.sections).filter((l) => /tailscale/i.test(l))).toEqual([]);
  });

  it('says how to serve a Tailscale address with Tailscale Serve', async () => {
    const { address } = await bridge();
    const tailnet = 'https://couchside.made-up-tailnet.ts.net';
    /** What the Bridge section says about the phone's address, after the line about this computer. */
    const viaTailscale = async (answer: YahooAnswer, env: Record<string, string> = {}) => {
      const { sections } = await check({ ...READY_ENV, PUBLIC_URL: tailnet, ...env }, address, undefined, {
        [YAHOO_TOKEN_URL]: YAHOO_KNOWS_APP,
        [`${tailnet}/health`]: answer,
      });
      return lines(sections.filter((section) => section.title === 'Bridge')).slice(1);
    };

    // Tailscale is on, but nothing serves the name.
    expect(await viaTailscale(fetchFailed('ECONNREFUSED'))).toEqual([
      `problem Your phone's address, ${tailnet}, doesn't reach the bridge: nothing is listening there.`,
      "note It's a Tailscale address: on the computer it names, tailscale serve --bg 8787 serves the bridge there.",
    ]);
    // The port comes from .env.
    expect((await viaTailscale(fetchFailed('ECONNREFUSED'), { PORT: '8800' }))[1]).toBe(
      "note It's a Tailscale address: on the computer it names, tailscale serve --bg 8800 serves the bridge there.",
    );
    // Tailscale Serve answers, but forwards to a port where the bridge isn't.
    expect(await viaTailscale({ status: 502, body: '' })).toEqual([
      `problem ${tailnet} answers, but not as the bridge (HTTP 502). Check that it forwards to the bridge's port.`,
      "note It's a Tailscale address: tailscale serve status, on the computer it names, shows the port it forwards to. The bridge's is 8787.",
    ]);
    // A name this computer can't find has its own advice.
    expect(await viaTailscale(fetchFailed('ENOTFOUND'))).toEqual([
      `problem Your phone's address, ${tailnet}, doesn't reach the bridge: this computer can't find that name (if it's a Tailscale address, is Tailscale on here?).`,
    ]);
    // Served, and answering as the bridge: nothing to fix.
    expect(await viaTailscale(BRIDGE_ANSWERS)).toEqual([
      `ok ${tailnet} reaches the bridge from this computer.`,
      `note On your phone, ${tailnet}/pair should open a page that asks for a code.`,
    ]);
  });

  it('notes when PUBLIC_URL reaches a different bridge from the one here', async () => {
    const { address } = await bridge();
    const { sections } = await check(READY_ENV, address, undefined, {
      [YAHOO_TOKEN_URL]: YAHOO_KNOWS_APP,
      [PHONE_ADDRESS_HEALTH]: { body: { ok: true, version: '0.0.1-elsewhere' } },
    });
    expect(problems(sections)).toEqual([]);
    expect(lines(sections)).toContain(
      `note https://bridge.example.com reaches a bridge on version 0.0.1-elsewhere, and the one here is on ${VERSION}: PUBLIC_URL may point at another computer.`,
    );
  });

  it("says to pair again when the bridge doesn't know this computer's token", async () => {
    const { address } = await bridge();
    const { sections } = await check(READY_ENV, address, 'made-up-wrong-token', {
      [YAHOO_TOKEN_URL]: YAHOO_KNOWS_APP,
      [PHONE_ADDRESS_HEALTH]: BRIDGE_ANSWERS,
    });
    expect(problems(sections)).toEqual(["The bridge doesn't know this computer's device token (data/device-token). Pair again: npm run pair."]);
  });

  it('says to pick a team when this computer follows none', async () => {
    const { address, deviceToken } = await bridge({ follow: false });
    const { sections } = await check(READY_ENV, address, deviceToken, {
      [YAHOO_TOKEN_URL]: YAHOO_KNOWS_APP,
      [PHONE_ADDRESS_HEALTH]: BRIDGE_ANSWERS,
    });
    expect(problems(sections)).toEqual(['It follows no team yet. Pick yours: npm run follow.']);
  });

  it("passes on why there's no matchup, such as Yahoo signing the device out", async () => {
    const { address, deviceToken } = await bridge({
      yahoo: {
        ...leagueRoutes(),
        'league/470.l.10001/scoreboard': { status: 401, body: yahooFixture('api-token-expired') },
        [YAHOO_TOKEN_URL]: { status: 401, body: yahooFixture('oauth-invalid-grant') },
      },
    });
    const { sections } = await check(READY_ENV, address, deviceToken, {
      [YAHOO_TOKEN_URL]: YAHOO_KNOWS_APP,
      [PHONE_ADDRESS_HEALTH]: BRIDGE_ANSWERS,
    });
    expect(problems(sections)).toEqual(['No matchup: Yahoo signed this device out. Pair it again.']);
  });
});

describe('the matchup npm run check shows', () => {
  it('leaves control characters out of names people wrote', async () => {
    const snapshot = structuredClone(
      (await import('./fixtures/protocol/snapshot.json', { with: { type: 'json' } })).default,
    ) as unknown as Parameters<typeof snapshotFindings>[0];
    snapshot.matchup!.leagueName = 'Made-up\u001b[2J League‮';
    snapshot.matchup!.me.teamName = 'Couch\u0007 Potatoes';
    snapshot.matchup!.me.roster[0]!.name = 'Avery\u001b[31m Stone';

    const findings = snapshotFindings(snapshot);
    const printed = findings.flatMap((f) => [f.text, ...(f.detail ?? [])]).join('\n');
    expect(printed).not.toMatch(/[\u0000-\u0009\u000b-\u001f\u007f-\u009f‪-‮]/);
    expect(printed).toContain('Follows Made-up[2J League (½-PPR Superflex), week 14.');
    expect(printed).toContain('Couch Potatoes 85.9 (projected 97.9)');
    expect(printed).toContain('QB    Avery[31m Stone (QB, PHI)  18.5');
  });

  it("says a team with nobody to play this week isn't a problem", () => {
    const findings = snapshotFindings({ following: { leagueId: '470.l.10001', teamId: '470.l.10001.t.3' }, matchup: null, games: [] });
    expect(findings.map((f) => `${f.mark} ${f.text}`)).toEqual([
      'note The team it follows plays nobody this week.',
      "note The game feed has no NFL games yet. It's read from ESPN while a device is connected.",
    ]);
  });
});

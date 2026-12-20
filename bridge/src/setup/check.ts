/**
 * What `npm run check` looks at: whether .env, the Yahoo app, the bridge and this
 * computer's pairing are ready for Phase 1's checklist (HANDOFF §7), which needs a real
 * Yahoo sign-in. Findings name settings without showing their values, apart from
 * PUBLIC_URL, which is an address. Text from elsewhere, such as team names, goes
 * through printable().
 */
import WebSocket from 'ws';
import type { FantasyPlayer, Matchup, MatchupTeam } from '../calc/types.js';
import { count, points, printable } from '../cli/common.js';
import type { Config } from '../config.js';
import type { Game } from '../feed/types.js';
import { exchangeCode, YahooAuthError, type Fetch, type YahooApp } from '../yahoo/oauth.js';

export type Mark = 'ok' | 'problem' | 'note';
/** One thing the check found, with lines that go under it, such as a roster. */
export type Finding = { mark: Mark; text: string; detail?: string[] };
export type Section = { title: string; findings: Finding[] };

export type CheckDeps = {
  config: Config;
  /** How this computer reaches its bridge, such as http://localhost:8787. */
  bridge: string;
  /** This computer's device token from `npm run pair`, when it has one. */
  deviceToken: string | undefined;
  fetch?: Fetch;
  /** How long an address, or the bridge's snapshot, gets to arrive. */
  timeoutMs?: number;
};

/**
 * The sign-in code the check sends Yahoo. It's made up, so Yahoo turns it down. Yahoo
 * looks at the client ID first (it answers INVALID_CONSUMER_KEY for one it doesn't
 * know), so being turned down over the code shows that Yahoo knows the app.
 */
export const MADE_UP_CODE = 'couchside-setup-check';

/** How long to wait, after a snapshot without a matchup, for the error that says why. */
const WHY_WAIT_MS = 3_000;

const LOCAL_HOSTS = new Set(['localhost', '127.0.0.1', '[::1]']);
/** Where to read how to give the bridge an address phones trust. */
const HTTPS_HOW = 'README.md, under "An HTTPS address for phones", gets one with Tailscale.';
const BENCH_SLOTS = new Set(['BN', 'IR']);

const ok = (text: string, detail?: string[]): Finding => (detail ? { mark: 'ok', text, detail } : { mark: 'ok', text });
const problem = (text: string): Finding => ({ mark: 'problem', text });
const note = (text: string): Finding => ({ mark: 'note', text });

export async function runChecks(deps: CheckDeps): Promise<Section[]> {
  const { config } = deps;
  const fetchImpl = deps.fetch ?? fetch;
  const timeoutMs = deps.timeoutMs ?? 15_000;
  const bridge = deps.bridge.replace(/\/+$/, '');
  const { publicUrl } = config;
  const phoneAddress = publicUrl !== undefined && !LOCAL_HOSTS.has(new URL(publicUrl).hostname) ? publicUrl : undefined;

  const env = envSection(config, phoneAddress);
  const yahoo = await yahooSection(config, fetchImpl);

  const here = await health(`${bridge}/health`, fetchImpl, timeoutMs);
  const bridgeFindings = [hereFinding(bridge, here)];
  const feed = feedFinding(here);
  if (feed) bridgeFindings.push(feed);
  if (phoneAddress) {
    bridgeFindings.push(...phoneFindings(phoneAddress, await health(`${phoneAddress}/health`, fetchImpl, timeoutMs), here, config.port));
  }

  const pairing = await pairingSection(bridge, here.kind === 'bridge', deps.deviceToken, timeoutMs);
  return [env, yahoo, { title: 'Bridge', findings: bridgeFindings }, pairing];
}

function envSection(config: Config, phoneAddress: string | undefined): Section {
  const findings: Finding[] = [];
  const { publicUrl, tokenEncryptionKey, yahoo } = config;

  if (!publicUrl) {
    findings.push(problem(`PUBLIC_URL is missing: the https address your phone reaches the bridge at. ${HTTPS_HOW}`));
  } else if (!phoneAddress) {
    findings.push(problem(`PUBLIC_URL is ${publicUrl}, which a phone can't open. ${HTTPS_HOW}`));
  } else {
    findings.push(ok(`PUBLIC_URL is ${publicUrl}.`));
  }

  findings.push(tokenEncryptionKey ? ok('TOKEN_ENCRYPTION_KEY is set.') : problem('TOKEN_ENCRYPTION_KEY is missing. .env.example says how to make one.'));

  const missing = [yahoo.clientId ? null : 'YAHOO_CLIENT_ID', yahoo.clientSecret ? null : 'YAHOO_CLIENT_SECRET'].filter((name) => name !== null);
  findings.push(
    missing.length === 0
      ? ok('YAHOO_CLIENT_ID and YAHOO_CLIENT_SECRET are set.')
      : problem(`${missing.join(' and ')} ${missing.length === 1 ? 'is' : 'are'} missing. Both are on your app's page at developer.yahoo.com/apps.`),
  );
  return { title: '.env', findings };
}

async function yahooSection(config: Config, fetchImpl: Fetch): Promise<Section> {
  const title = 'Yahoo app';
  const { publicUrl, yahoo } = config;
  if (!publicUrl || !yahoo.clientId || !yahoo.clientSecret) {
    return { title, findings: [note('Checked once .env has PUBLIC_URL, YAHOO_CLIENT_ID and YAHOO_CLIENT_SECRET.')] };
  }
  const redirectUri = `${publicUrl}/oauth/yahoo/callback`;
  return {
    title,
    findings: [
      note(`Its redirect URI must be exactly ${redirectUri}, and it needs Fantasy Sports with Read.`),
      await appFinding({ clientId: yahoo.clientId, clientSecret: yahoo.clientSecret, redirectUri }, fetchImpl),
    ],
  };
}

/** Asks Yahoo for tokens with a made-up sign-in code, and reads its answer. */
async function appFinding(app: YahooApp, fetchImpl: Fetch): Promise<Finding> {
  try {
    await exchangeCode(app, MADE_UP_CODE, fetchImpl, Date.now());
    return note("Yahoo took a made-up sign-in code, which it shouldn't. Pairing will show whether the app works.");
  } catch (err) {
    if (!(err instanceof YahooAuthError)) throw err;
    const said = err.code ? `, ${err.code}` : '';
    switch (err.reason) {
      case 'reauth':
        return ok('Yahoo knows this client ID: it turned down a made-up sign-in code, as it should. The secret gets tested when you sign in (npm run pair).');
      case 'unavailable':
        return note("Couldn't reach Yahoo's sign-in, so the app wasn't checked.");
      case 'refused':
        if (err.code === 'INVALID_CONSUMER_KEY') return problem("Yahoo doesn't know this client ID. Copy YAHOO_CLIENT_ID again from your app's page.");
        if (err.status === 401 || /secret|invalid_client/i.test(err.code ?? '')) {
          return problem(`Yahoo turned down the client ID or secret (HTTP ${err.status}${said}). Copy both again from your app's page.`);
        }
        return problem(`Yahoo turned the app down (HTTP ${err.status ?? '?'}${said}). Check YAHOO_CLIENT_ID and YAHOO_CLIENT_SECRET against your app's page.`);
    }
  }
}

type Health =
  | { kind: 'bridge'; healthy: boolean; version: string; status: number; feed?: string; gamesAt?: string }
  | { kind: 'other'; status: number }
  | { kind: 'unreachable'; why: string; code: string | undefined };

/** GET /health at an address: the bridge's answer, something else's, or why there was none. */
async function health(url: string, fetchImpl: Fetch, timeoutMs: number): Promise<Health> {
  let res: Response;
  try {
    res = await fetchImpl(url, { redirect: 'manual', signal: AbortSignal.timeout(timeoutMs) });
  } catch (err) {
    return { kind: 'unreachable', why: unreachableWhy(err, timeoutMs), code: errorCode(err) };
  }
  const body = (await res.json().catch(() => undefined)) as { ok?: unknown; version?: unknown; games?: { feed?: unknown; updatedAt?: unknown } } | undefined;
  if (typeof body?.ok === 'boolean' && typeof body.version === 'string') {
    const found: Health = { kind: 'bridge', healthy: body.ok, version: printable(body.version), status: res.status };
    if (typeof body.games?.feed === 'string') found.feed = printable(body.games.feed);
    if (typeof body.games?.updatedAt === 'string') found.gamesAt = printable(body.games.updatedAt);
    return found;
  }
  return { kind: 'other', status: res.status };
}

const CERTIFICATE_CODES = /CERT|SSL|TLS|SELF_SIGNED|UNABLE_TO_(VERIFY|GET_ISSUER)/;

/** Why an address didn't answer, from the error fetch gave. */
export function unreachableWhy(err: unknown, timeoutMs: number): string {
  if (err instanceof Error && (err.name === 'TimeoutError' || err.name === 'AbortError')) {
    return `it didn't answer within ${Math.round(timeoutMs / 1000)} seconds`;
  }
  const code = errorCode(err);
  if (code === 'ENOTFOUND' || code === 'EAI_AGAIN') return "this computer can't find that name (if it's a Tailscale address, is Tailscale on here?)";
  if (code === 'ECONNREFUSED') return 'nothing is listening there';
  if (code && CERTIFICATE_CODES.test(code)) return `its https certificate isn't trusted (${code}), and phones won't trust it either`;
  return code ? `it couldn't be reached (${code})` : "it couldn't be reached";
}

/** The system error code behind a failed fetch, such as ENOTFOUND, which Node keeps in `cause`. */
function errorCode(err: unknown): string | undefined {
  for (let e: unknown = err, depth = 0; e && typeof e === 'object' && depth < 4; e = (e as { cause?: unknown }).cause, depth++) {
    const code = (e as { code?: unknown }).code;
    if (typeof code === 'string' && /^[A-Z0-9_]{2,64}$/.test(code)) return code;
  }
  return undefined;
}

function hereFinding(bridge: string, here: Health): Finding {
  switch (here.kind) {
    case 'bridge':
      return here.healthy
        ? ok(`Running at ${bridge}, version ${here.version}.`)
        : problem(`Running at ${bridge}, but its database isn't working (HTTP ${here.status}).`);
    case 'other':
      return problem(`Something answers at ${bridge}, but it isn't the bridge (HTTP ${here.status}).`);
    case 'unreachable':
      return problem(`Not running at ${bridge}: ${here.why}. Start it with npm run dev, then check again.`);
  }
}

/** Only when ESPN's scoreboard is failing: the bridge reports it on /health (docs/bridge-api.md). */
function feedFinding(here: Health): Finding | undefined {
  if (here.kind !== 'bridge' || (here.feed !== 'failing' && here.feed !== 'stale')) return undefined;
  const since = here.gamesAt ? `Its games are from ${here.gamesAt}.` : 'It has no games from ESPN yet.';
  const told = here.feed === 'stale' ? ' TVs are showing that scores are delayed.' : '';
  return problem(`ESPN's scoreboard isn't answering the bridge. ${since}${told} It keeps trying, up to once a minute.`);
}

function phoneFindings(address: string, there: Health, here: Health, port: number): Finding[] {
  const tailscale = new URL(address).hostname.endsWith('.ts.net');
  switch (there.kind) {
    case 'bridge':
      if (!there.healthy) return [problem(`${address} reaches a bridge whose database isn't working (HTTP ${there.status}).`)];
      if (here.kind !== 'bridge') return [note(`${address} reaches a bridge, but none runs here: PUBLIC_URL points at another computer.`)];
      if (here.version !== there.version) {
        return [note(`${address} reaches a bridge on version ${there.version}, and the one here is on ${here.version}: PUBLIC_URL may point at another computer.`)];
      }
      return [ok(`${address} reaches the bridge from this computer.`), note(`On your phone, ${address}/pair should open a page that asks for a code.`)];
    case 'other': {
      const found = [problem(`${address} answers, but not as the bridge (HTTP ${there.status}). Check that it forwards to the bridge's port.`)];
      if (tailscale) found.push(note(`It's a Tailscale address: tailscale serve status, on the computer it names, shows the port it forwards to. The bridge's is ${port}.`));
      return found;
    }
    case 'unreachable': {
      const found = [problem(`Your phone's address, ${address}, doesn't reach the bridge: ${there.why}.`)];
      if (tailscale && there.code === 'ECONNREFUSED') {
        found.push(note(`It's a Tailscale address: on the computer it names, tailscale serve --bg ${port} serves the bridge there.`));
      }
      return found;
    }
  }
}

type SnapshotMessage = { t: 'snapshot'; following: { leagueId: string; teamId: string } | null; matchup: Matchup | null; games: Game[] };
type ErrorMessage = { t: 'error'; code?: string; message?: string };

type Seen =
  | { kind: 'snapshot'; snapshot: SnapshotMessage; error: ErrorMessage | undefined }
  | { kind: 'refused'; status: number }
  | { kind: 'failed'; why: string }
  | { kind: 'silent' };

async function pairingSection(bridge: string, bridgeRuns: boolean, deviceToken: string | undefined, timeoutMs: number): Promise<Section> {
  const title = "This computer's pairing";
  if (!deviceToken) return { title, findings: [note('Not paired yet. When the rest is ready: npm run pair, then npm run follow.')] };
  if (!bridgeRuns) return { title, findings: [note('Checked once the bridge runs.')] };

  const seen = await snapshotOf(bridge, deviceToken, timeoutMs);
  switch (seen.kind) {
    case 'refused':
      return {
        title,
        findings: [
          seen.status === 401
            ? problem("The bridge doesn't know this computer's device token (data/device-token). Pair again: npm run pair.")
            : problem(`The bridge turned the connection down (HTTP ${seen.status}).`),
        ],
      };
    case 'failed':
      return { title, findings: [problem(`Couldn't connect to the bridge's WebSocket: ${printable(seen.why)}.`)] };
    case 'silent':
      return { title, findings: [problem(`The bridge sent no snapshot within ${Math.round(timeoutMs / 1000)} seconds.`)] };
    case 'snapshot':
      return { title, findings: [ok('Paired: the bridge knows this computer.'), ...snapshotFindings(seen.snapshot, seen.error)] };
  }
}

/** Connects as this computer's device and waits for its snapshot, and for the error that explains a missing matchup. */
function snapshotOf(bridge: string, token: string, timeoutMs: number): Promise<Seen> {
  return new Promise((resolve) => {
    const socket = new WebSocket(`${bridge.replace(/^http/, 'ws')}/ws`, { headers: { Authorization: `Bearer ${token}` } });
    let snapshot: SnapshotMessage | undefined;
    let error: ErrorMessage | undefined;
    let done = false;
    const finish = (seen: Seen) => {
      if (done) return;
      done = true;
      clearTimeout(timer);
      socket.terminate();
      resolve(seen);
    };
    const finishWithSnapshot = () => finish(snapshot ? { kind: 'snapshot', snapshot, error } : { kind: 'silent' });
    let timer = setTimeout(finishWithSnapshot, timeoutMs);

    socket.on('unexpected-response', (_req, res) => {
      res.resume();
      finish({ kind: 'refused', status: res.statusCode ?? 0 });
    });
    socket.on('error', (err) => finish({ kind: 'failed', why: err.message }));
    socket.on('close', finishWithSnapshot);
    socket.on('message', (data) => {
      const message = parse(String(data));
      if (message?.t === 'error') {
        error = message as ErrorMessage;
        if (snapshot) finishWithSnapshot();
      } else if (message?.t === 'snapshot') {
        snapshot = message as SnapshotMessage;
        if (snapshot.matchup || !snapshot.following || error) {
          finishWithSnapshot();
        } else {
          clearTimeout(timer);
          timer = setTimeout(finishWithSnapshot, WHY_WAIT_MS);
        }
      }
    });
  });
}

function parse(text: string): { t?: unknown } | undefined {
  try {
    const value: unknown = JSON.parse(text);
    return typeof value === 'object' && value !== null ? (value as { t?: unknown }) : undefined;
  } catch {
    return undefined;
  }
}

/** What a snapshot says, for comparing with Yahoo's app. */
export function snapshotFindings(snapshot: Pick<SnapshotMessage, 'following' | 'matchup' | 'games'>, error?: ErrorMessage): Finding[] {
  const findings: Finding[] = [];
  const m = snapshot.matchup;
  if (!snapshot.following) {
    findings.push(problem('It follows no team yet. Pick yours: npm run follow.'));
  } else if (!m) {
    findings.push(
      error
        ? problem(`No matchup: ${printable(error.message ?? error.code ?? 'the bridge gave no reason')}`)
        : note('The team it follows plays nobody this week.'),
    );
  } else {
    findings.push(ok(`Follows ${printable(m.leagueName)} (${printable(m.scoring)}), week ${m.week}${m.isPlayoffs ? ', in the playoffs' : ''}.`));
    findings.push(ok(`${score(m.me)} against ${score(m.opp)}. Win chance ${m.winChance}%.`));
    findings.push(ok(`${printable(m.me.teamName)}: ${lineup(m.me)}.`, m.me.roster.map(playerLine)));
    findings.push(ok(`${printable(m.opp.teamName)}: ${lineup(m.opp)}.`, m.opp.roster.map(playerLine)));
    findings.push(note("Compare these with Yahoo's app: the matchup, rosters, projections and points should match (HANDOFF §7, Phase 1)."));
  }
  findings.push(
    snapshot.games.length > 0
      ? ok(`The game feed has ${count(snapshot.games.length, 'NFL game')} this week.`)
      : note("The game feed has no NFL games yet. It's read from ESPN while a device is connected."),
  );
  return findings;
}

function score(team: MatchupTeam): string {
  return `${printable(team.teamName)} ${points(team.points)} (projected ${points(team.projectedFinal)})`;
}

function lineup(team: MatchupTeam): string {
  const starters = team.roster.filter((p) => !BENCH_SLOTS.has(p.slot)).length;
  return `${count(starters, 'starter')}, ${team.roster.length - starters} on the bench or IR`;
}

function playerLine(p: FantasyPlayer): string {
  return `${printable(p.slot).padEnd(5)} ${printable(p.name)} (${printable(p.pos)}, ${printable(p.nflTeam)})  ${points(p.points)}`;
}

/**
 * What `npm run follow` does: picks the league, and the team in it, that this computer's
 * device follows, through the bridge's own routes (docs/bridge-api.md), the way a TV's
 * league picker will. It changes the bridge's device settings, never anything in Yahoo.
 */
import { z } from 'zod';
import { printable } from '../cli/common.js';
import type { Fetch } from '../yahoo/oauth.js';

/** One of GET /leagues' answers. */
export type League = z.infer<typeof leagueSchema>;

const leagueSchema = z.object({
  leagueId: z.string(),
  name: z.string(),
  season: z.string(),
  scoring: z.string(),
  myTeamId: z.string(),
});

/** Why the bridge's leagues couldn't be read or followed, said for whoever runs the command. */
export class FollowError extends Error {
  override name = 'FollowError';
}

const TIMEOUT_MS = 30_000;

/** This season's leagues in which the device's Yahoo account has a team, from GET /leagues. */
export async function leaguesOf(bridge: string, deviceToken: string, fetchImpl: Fetch = fetch): Promise<League[]> {
  const res = await request(bridge, '/leagues', { headers: { Authorization: `Bearer ${deviceToken}` } }, fetchImpl);
  if (res.status !== 200) throw new FollowError(await problemIn(res));
  const leagues = z.array(leagueSchema).safeParse(await res.json().catch(() => undefined));
  if (!leagues.success) throw new FollowError("The bridge's list of leagues wasn't one this command knows.");
  return leagues.data;
}

/** Follows the device's own team in a league, with PUT /device/settings. */
export async function followLeague(bridge: string, deviceToken: string, league: League, fetchImpl: Fetch = fetch): Promise<void> {
  const res = await request(
    bridge,
    '/device/settings',
    {
      method: 'PUT',
      headers: { Authorization: `Bearer ${deviceToken}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({ leagueId: league.leagueId, teamId: league.myTeamId }),
    },
    fetchImpl,
  );
  if (res.status !== 204) throw new FollowError(await problemIn(res));
}

export type Choice = { follow: League } | { pick: string[] };

/**
 * Which league to follow: the one asked for by its number in the list, or the only
 * one. With several and none asked for, the numbered list to pick from.
 */
export function choose(leagues: readonly League[], asked: string | undefined): Choice {
  if (leagues.length === 0) throw new FollowError("Your Yahoo account has no team in a league this season.");
  if (asked === undefined) {
    if (leagues.length === 1) return { follow: leagues[0]! };
    return { pick: leagues.map((league, i) => `${i + 1}. ${describe(league)}`) };
  }
  const n = /^\d{1,3}$/.test(asked) ? Number(asked) : NaN;
  const league = leagues[n - 1];
  if (!league) throw new FollowError(`Pick a number from 1 to ${leagues.length}.`);
  return { follow: league };
}

/** "Couch League (½-PPR Superflex)", made safe to print: the name is the commissioner's. */
export function describe(league: League): string {
  return `${printable(league.name)} (${printable(league.scoring)})`;
}

async function request(bridge: string, path: string, init: RequestInit, fetchImpl: Fetch): Promise<Response> {
  try {
    return await fetchImpl(`${bridge.replace(/\/+$/, '')}${path}`, { ...init, signal: AbortSignal.timeout(TIMEOUT_MS) });
  } catch {
    throw new FollowError(`Couldn't reach the bridge at ${bridge}. Is it running? (npm run dev)`);
  }
}

/** What went wrong, from the bridge's answer: its own message when it gave one. */
async function problemIn(res: Response): Promise<string> {
  if (res.status === 401) return "The bridge doesn't know this computer's device token (data/device-token). Pair again: npm run pair.";
  const body = (await res.json().catch(() => undefined)) as { message?: unknown } | undefined;
  return typeof body?.message === 'string' ? printable(body.message) : `The bridge answered HTTP ${res.status}.`;
}

import type { MatchupReader } from '../live/hub.js';
import type { Following } from '../ws/messages.js';
import { YAHOO_API_URL, YahooApiError, type YahooReads } from '../yahoo/api.js';
import { isObject, type Json, type JsonObject } from '../yahoo/json.js';
import { parseLeagueOf, parseSettings, scoringLabel, type LeagueSummary } from '../yahoo/leagues.js';
import type { ScoreboardMatchup, YahooMatchup } from '../yahoo/matchup.js';
import { settingsPath, YahooLeagues, type LeagueInfo } from '../yahoo/reader.js';

/**
 * Yahoo in a recording (HANDOFF 4.1, replay mode): one entry per poll under this
 * source, holding every answer that changed since the last time it was recorded, keyed
 * by its path under YAHOO_API_URL. One entry per poll keeps a scoreboard and the rosters
 * read with it together, so a replay never shows one without the other.
 *
 * Only answers that are the same whoever asks are recorded: each league's settings,
 * its scoreboard, and rosters. Answers about the signed-in account (users;use_login=1)
 * are not, so devices signed in to different Yahoo accounts can share a recording.
 */
export const YAHOO_SOURCE = 'yahoo.api';

/** How the header lists it: paths in the entries are under this URL. */
export const YAHOO_SOURCE_INFO = { id: YAHOO_SOURCE, url: YAHOO_API_URL };

/** A recorded Yahoo entry's body: `fantasy_content` of each answer, by path. */
export type YahooAnswers = { answers: Record<string, JsonObject> };

/**
 * Keys left out of recorded answers, at any depth: who the managers are, their Yahoo
 * ids and email addresses. The bridge reads none of them, and leaving them out means
 * a recording holds no more about people than their team names.
 */
const PERSONAL_KEYS = new Set(['managers', 'guid', 'email']);

/** An answer less PERSONAL_KEYS. */
export function scrubYahoo<T extends Json>(value: T): T;
export function scrubYahoo(value: Json): Json {
  if (Array.isArray(value)) return value.map((item) => scrubYahoo(item));
  if (!isObject(value)) return value;
  const kept: JsonObject = {};
  for (const [key, item] of Object.entries(value)) if (!PERSONAL_KEYS.has(key)) kept[key] = scrubYahoo(item);
  return kept;
}

/**
 * A `fantasy_content` as it's recorded: scrubbed, and without the `time` Yahoo took to
 * answer, which would make every answer look new.
 */
export function recordable(content: JsonObject): JsonObject {
  const { time: _time, ...rest } = content;
  return scrubYahoo(rest);
}

/** The answers in a recorded entry's body, or undefined when it isn't one. */
export function readYahooAnswers(body: unknown): [path: string, answer: JsonObject][] | undefined {
  const answers = isObject(body as Json) ? (body as JsonObject)['answers'] : undefined;
  if (!isObject(answers)) return undefined;
  return Object.entries(answers).filter((entry): entry is [string, JsonObject] => isObject(entry[1]));
}

/** Where a replay keeps the latest answer for each path. */
export type RecordedAnswers = { yahooAnswer(path: string): JsonObject | undefined };

const NOT_YET = "The replay hasn't come to Yahoo's answer for this yet";

/** Serves a replay's recorded answers where the bridge would read Yahoo, whichever device asks. */
export class RecordedYahooApi implements YahooReads {
  constructor(private readonly recorded: RecordedAnswers) {}

  async get(_deviceId: string, path: string): Promise<JsonObject> {
    const answer = this.recorded.yahooAnswer(path);
    if (answer) return answer;
    throw new YahooApiError(NOT_YET, 'unavailable');
  }
}

/**
 * Yahoo as a replay has it, for the live hub and GET /leagues: the recording's matchups
 * and their leagues, the same for every device. Each league's own team is the first
 * recorded matchup's in it.
 */
export class RecordedLeagues implements MatchupReader {
  private readonly reader: YahooLeagues;

  constructor(
    private readonly recorded: RecordedAnswers,
    readonly matchups: readonly Following[],
  ) {
    this.reader = new YahooLeagues({ api: new RecordedYahooApi(recorded), now: () => 0, cacheMs: 0 });
  }

  async leagues(deviceId: string): Promise<LeagueSummary[]> {
    const ids = [...new Set(this.matchups.map((m) => m.leagueId))];
    const leagues = await Promise.all(ids.map((id) => this.league(deviceId, id)));
    return leagues.flatMap((info) => (info ? [{ leagueId: info.leagueId, name: info.name, season: info.season, scoring: info.scoring, myTeamId: info.myTeamId }] : []));
  }

  async league(_deviceId: string, leagueId: string): Promise<LeagueInfo | undefined> {
    const matchup = this.matchups.find((m) => m.leagueId === leagueId);
    if (!matchup) return undefined;
    const content = this.recorded.yahooAnswer(settingsPath(leagueId));
    if (!content) throw new YahooApiError(NOT_YET, 'unavailable');
    const league = parseLeagueOf(content);
    const settings = parseSettings(content);
    return { leagueId, name: league?.name ?? leagueId, season: league?.season ?? '', scoring: scoringLabel(settings), myTeamId: matchup.teamId, settings };
  }

  scoreboard(deviceId: string, leagueId: string, teamId: string): Promise<ScoreboardMatchup | null> {
    return this.reader.scoreboard(deviceId, leagueId, teamId);
  }

  rosters(deviceId: string, board: ScoreboardMatchup): Promise<YahooMatchup> {
    return this.reader.rosters(deviceId, board);
  }
}

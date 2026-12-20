import { z } from 'zod';

/**
 * One ID per NFL player across Yahoo, ESPN and Sleeper (HANDOFF 4.11), so one play can
 * count in every league it touches: the TV matches a player on two followed teams by it
 * (two-sided alerts, the Fantasy Guide). Sleeper's player list (`/players/nfl`) seeds it,
 * and the ID is Sleeper's own player ID (team abbreviations like "DET" for defenses),
 * which is stable and public.
 *
 * Sleeper lists ESPN and Yahoo IDs for only about a quarter of active players, so most
 * players are matched by name, NFL team and position, and only when exactly one player
 * fits (it did for all 894 active players checked on Dec 20, 2026). Anything still
 * unmatched is kept for `unmatched()`.
 */
export type Provider = 'yahoo' | 'espn' | 'sleeper';

export type PlayerIds = { espn?: string; yahoo?: string };

/** One entry of Sleeper's player list, cut down to what the crosswalk needs. */
export type SeedPlayer = { sleeperId: string; name: string; pos: string; nflTeam: string | null; ids: PlayerIds };

export type PlayerHint = { name: string; pos: string; nflTeam: string | null };

export type Unmatched = { provider: Provider; providerPlayerId: string } & PlayerHint;

type Entry = { id: string; pos: string; nflTeam: string | null };

// Sites disagree on a few team abbreviations. Sleeper's spelling wins.
const TEAM_ALIASES: Record<string, string> = { WSH: 'WAS', JAC: 'JAX', LA: 'LAR' };

// Positions that mean the same player on different sites.
const POS_ALIASES: Record<string, string> = { 'D/ST': 'DEF', DST: 'DEF', PK: 'K' };

// Unmatched players kept for the log; a bounded number, since each league read can add some.
const MAX_UNMATCHED = 500;

export class PlayerCrosswalk {
  readonly #byProvider: Record<Provider, Map<string, string>> = {
    yahoo: new Map(),
    espn: new Map(),
    sleeper: new Map(),
  };
  readonly #byName = new Map<string, Entry[]>();
  readonly #defenses = new Map<string, string>();
  readonly #unmatched = new Map<string, Unmatched>();

  static fromSeed(players: readonly SeedPlayer[]): PlayerCrosswalk {
    const crosswalk = new PlayerCrosswalk();
    for (const p of players) crosswalk.#add(p);
    return crosswalk;
  }

  /** The number of players the seed has. */
  get size(): number {
    return this.#byProvider.sleeper.size;
  }

  #add(p: SeedPlayer): void {
    const entry: Entry = { id: p.sleeperId, pos: position(p.pos), nflTeam: team(p.nflTeam) };
    this.#byProvider.sleeper.set(entry.id, entry.id);
    if (p.ids.espn) this.#byProvider.espn.set(p.ids.espn, entry.id);
    if (p.ids.yahoo) this.#byProvider.yahoo.set(p.ids.yahoo, entry.id);
    if (entry.pos === 'DEF' && entry.nflTeam) this.#defenses.set(entry.nflTeam, entry.id);
    const key = nameKey(p.name);
    if (key) this.#byName.set(key, [...(this.#byName.get(key) ?? []), entry]);
  }

  /**
   * The shared ID for a site's player. Give a hint (from the site's own roster entry) so a
   * player the seed doesn't link can still be matched by name; a match found that way is
   * remembered. Returns undefined, and records the player, when nothing fits.
   */
  canonical(provider: Provider, providerPlayerId: string, hint?: PlayerHint): string | undefined {
    const known = this.#byProvider[provider].get(providerPlayerId);
    if (known) return known;
    if (!hint) return undefined;

    const found = this.#byHint(hint);
    const unmatchedKey = `${provider}:${providerPlayerId}`;
    if (found) {
      this.#byProvider[provider].set(providerPlayerId, found);
      this.#unmatched.delete(unmatchedKey);
      return found;
    }
    if (this.#unmatched.size < MAX_UNMATCHED) this.#unmatched.set(unmatchedKey, { provider, providerPlayerId, ...hint });
    return undefined;
  }

  #byHint(hint: PlayerHint): string | undefined {
    const pos = position(hint.pos);
    const nflTeam = team(hint.nflTeam);
    if (pos === 'DEF') return nflTeam ? this.#defenses.get(nflTeam) : undefined;

    const candidates = this.#byName.get(nameKey(hint.name)) ?? [];
    const samePos = candidates.filter((c) => c.pos === pos);
    // Team first. A player traded since a site last updated still matches if he's the
    // only one by that name at that position.
    const sameTeam = samePos.filter((c) => c.nflTeam === nflTeam);
    if (sameTeam.length === 1) return sameTeam[0]!.id;
    if (sameTeam.length === 0 && samePos.length === 1) return samePos[0]!.id;
    return undefined;
  }

  /** Players no rule could match, for the log. */
  unmatched(): Unmatched[] {
    return [...this.#unmatched.values()];
  }

  /** Share of the given players that get an ID. Phase 1 asks for at least 0.99. */
  coverage(players: readonly ({ provider: Provider; providerPlayerId: string } & PlayerHint)[]): number {
    if (players.length === 0) return 1;
    const matched = players.filter((p) => this.canonical(p.provider, p.providerPlayerId, p) !== undefined).length;
    return matched / players.length;
  }

  /**
   * The shared ID for a player as the bridge's readers name it: Yahoo's `470.p.40001`
   * or the Sleeper adapter's `sleeper.p.9221`.
   */
  forPlayer(player: { id: string; name: string; pos: string; nflTeam: string }): string | undefined {
    const site = siteId(player.id);
    if (!site) return undefined;
    return this.canonical(site.provider, site.providerPlayerId, { name: player.name, pos: player.pos, nflTeam: player.nflTeam || null });
  }
}

/** Which site a bridge player id is from, and that site's own id. */
export function siteId(id: string): { provider: Provider; providerPlayerId: string } | undefined {
  const sleeper = /^sleeper\.p\.(.+)$/.exec(id);
  if (sleeper) return { provider: 'sleeper', providerPlayerId: sleeper[1]! };
  const espn = /^espn\.p\.(.+)$/.exec(id);
  if (espn) return { provider: 'espn', providerPlayerId: espn[1]! };
  const yahoo = /^\d+\.p\.(\d+)$/.exec(id);
  if (yahoo) return { provider: 'yahoo', providerPlayerId: yahoo[1]! };
  return undefined;
}

/** "Kenneth Walker III" and "Kenneth Walker" → "kenneth walker"; "A.J. Brown" → "aj brown". */
export function nameKey(name: string): string {
  return name
    .normalize('NFKD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .replace(/[.'’]/g, '')
    .replace(/[^a-z0-9]+/g, ' ')
    .replace(/\b(jr|sr|ii|iii|iv|v)\b/g, '')
    .trim()
    .replace(/\s+/g, ' ');
}

function team(abbr: string | null): string | null {
  if (!abbr) return null;
  const upper = abbr.toUpperCase();
  return TEAM_ALIASES[upper] ?? upper;
}

function position(pos: string): string {
  const upper = pos.toUpperCase();
  return POS_ALIASES[upper] ?? upper;
}

const id = z.union([z.string(), z.number()]).transform(String);
const text = z.string().nullish();

const playerEntry = z.object({
  player_id: id,
  full_name: text,
  first_name: text,
  last_name: text,
  position: text,
  team: text,
  active: z.boolean().nullish(),
  espn_id: id.nullish(),
  yahoo_id: id.nullish(),
});

/**
 * Sleeper's `/players/nfl` (an object keyed by player ID) as crosswalk seeds. Entries that
 * don't parse, and players Sleeper marks inactive, are dropped: a retired player sharing an
 * active one's name and position would make the name match ambiguous.
 */
export function seedFromSleeper(body: unknown): SeedPlayer[] {
  if (!body || typeof body !== 'object') return [];
  const out: SeedPlayer[] = [];
  for (const raw of Object.values(body as Record<string, unknown>)) {
    const parsed = playerEntry.safeParse(raw);
    if (!parsed.success) continue;
    const p = parsed.data;
    if (p.active === false) continue;
    const name = p.full_name || [p.first_name, p.last_name].filter(Boolean).join(' ') || p.player_id;
    const ids: PlayerIds = {};
    if (p.espn_id) ids.espn = p.espn_id;
    if (p.yahoo_id) ids.yahoo = p.yahoo_id;
    out.push({ sleeperId: p.player_id, name, pos: p.position ?? '', nflTeam: p.team ?? null, ids });
  }
  return out;
}

export type CrosswalkSourceDeps = {
  /** Sleeper's `/players/nfl` answer. */
  load: () => Promise<unknown>;
  now?: () => number;
  /** Sleeper asks callers to fetch the player list at most once a day. */
  refreshMs?: number;
  /** After a failure, wait this long before trying again. */
  retryMs?: number;
  log?: { info: (obj: object, msg: string) => void; warn: (obj: object, msg: string) => void };
};

/**
 * Keeps a crosswalk from Sleeper's player list, read in the background when first asked
 * for and again each day. Until the first read lands, `playerId` answers undefined, and the
 * TV falls back to matching by name and team.
 */
export class CrosswalkSource {
  #crosswalk: PlayerCrosswalk | undefined;
  #loadedAt = 0;
  #failedAt: number | undefined;
  #loading: Promise<void> | undefined;
  readonly #deps: CrosswalkSourceDeps;

  constructor(deps: CrosswalkSourceDeps) {
    this.#deps = deps;
  }

  get current(): PlayerCrosswalk | undefined {
    return this.#crosswalk;
  }

  /** The shared ID for a bridge player, from the crosswalk in hand; starts a read when due. */
  playerId(player: { id: string; name: string; pos: string; nflTeam: string }): string | undefined {
    this.#refreshIfDue();
    return this.#crosswalk?.forPlayer(player);
  }

  /** Reads the player list now (or waits for the read in progress). */
  async refresh(): Promise<void> {
    this.#loading ??= this.#read().finally(() => {
      this.#loading = undefined;
    });
    return this.#loading;
  }

  #refreshIfDue(): void {
    const now = (this.#deps.now ?? Date.now)();
    const fresh = this.#crosswalk && now - this.#loadedAt < (this.#deps.refreshMs ?? DAY_MS);
    const waiting = this.#failedAt !== undefined && now - this.#failedAt < (this.#deps.retryMs ?? RETRY_MS);
    if (!fresh && !waiting) void this.refresh();
  }

  async #read(): Promise<void> {
    const now = this.#deps.now ?? Date.now;
    try {
      const seed = seedFromSleeper(await this.#deps.load());
      if (seed.length === 0) throw new Error('Sleeper sent no players.');
      const next = PlayerCrosswalk.fromSeed(seed);
      // The day's players no rule matched, for a fix by hand (NFL players' names are public).
      const unmatched = this.#crosswalk?.unmatched() ?? [];
      this.#crosswalk = next;
      this.#loadedAt = now();
      this.#failedAt = undefined;
      this.#deps.log?.info(
        {
          players: next.size,
          unmatched: unmatched.length,
          examples: unmatched.slice(0, 20).map((u) => `${u.provider}:${u.providerPlayerId} ${u.name} ${u.pos} ${u.nflTeam ?? 'FA'}`),
        },
        'player crosswalk loaded',
      );
    } catch (err) {
      this.#failedAt = now();
      this.#deps.log?.warn({ err: err instanceof Error ? err.message : String(err) }, 'player crosswalk not loaded');
    }
  }
}

const DAY_MS = 24 * 60 * 60_000;
const RETRY_MS = 15 * 60_000;

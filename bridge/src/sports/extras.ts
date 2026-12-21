import { z } from 'zod';
import type { SportsLeader } from './types.js';

/**
 * What a game's page shows beyond the score (docs/bridge-api.md, Sports tab): where it's
 * played, each team's record and score by period, and the players ESPN lists as leaders.
 * Read from one event of any ESPN scoreboard, the NFL's too. All of it is a bonus, so
 * anything that doesn't fit is left out and never costs a game.
 */
export type SportsExtras = {
  venue?: string;
  note?: string;
  leaders?: SportsLeader[];
  home: SideExtras;
  away: SideExtras;
};
export type SideExtras = { record?: string; periods?: number[]; color?: string; logo?: string };

const LEADERS_PER_TEAM = 3;

const category = z.object({
  name: z.string().catch(''),
  shortDisplayName: z.string().optional(),
  displayName: z.string().optional(),
  leaders: z
    .array(
      z.object({
        displayValue: z.string(),
        athlete: z.object({ shortName: z.string().optional(), displayName: z.string().optional() }),
        team: z.object({ id: z.string() }).optional(),
      }),
    )
    .min(1),
});

/** A list whose entries are each read on their own: one odd entry doesn't lose the rest. */
const categories = z
  .array(z.unknown())
  .catch([])
  .transform((list) => list.flatMap((raw) => category.safeParse(raw).data ?? []));

const side = z.object({
  homeAway: z.enum(['home', 'away']),
  team: z.object({ id: z.string(), color: z.string().optional().catch(undefined), logo: z.string().optional().catch(undefined) }),
  records: z
    .array(z.object({ type: z.string().optional(), summary: z.string().optional() }))
    .optional()
    .catch(undefined),
  linescores: z.array(z.object({ value: z.number().int() })).optional().catch(undefined),
  leaders: categories.optional(),
});

const event = z.object({
  competitions: z
    .array(
      z.object({
        competitors: z.array(side),
        venue: z
          .object({ fullName: z.string(), address: z.object({ city: z.string().optional() }).optional() })
          .optional()
          .catch(undefined),
        notes: z.array(z.object({ headline: z.string().optional() })).optional().catch(undefined),
        leaders: categories.optional(),
      }),
    )
    .min(1),
});

/** ESPN's picture host. TVs load a logo straight from its link, so no other address is passed on. */
const LOGO_HOST = 'a.espncdn.com';

/** A team's color and logo, each only when it's in the shape TVs expect. */
export function teamLook(team: { color?: string | undefined; logo?: string | undefined }): { color?: string; logo?: string } {
  const out: { color?: string; logo?: string } = {};
  if (team.color && /^[0-9a-fA-F]{6}$/.test(team.color)) out.color = team.color.toLowerCase();
  if (team.logo && URL.canParse(team.logo)) {
    const url = new URL(team.logo);
    if (url.protocol === 'https:' && url.host === LOGO_HOST) out.logo = url.href;
  }
  return out;
}

export function sportsExtras(raw: unknown): SportsExtras {
  const out: SportsExtras = { home: {}, away: {} };
  const parsed = event.safeParse(raw);
  const c = parsed.success ? parsed.data.competitions[0] : undefined;
  if (!c) return out;
  if (c.venue) out.venue = [c.venue.fullName, c.venue.address?.city].filter(Boolean).join(', ');
  const note = c.notes?.find((n) => n.headline?.trim())?.headline?.trim();
  if (note) out.note = note;

  const leaders: SportsLeader[] = [];
  for (const s of c.competitors) {
    const record = s.records?.find((r) => r.type === 'total')?.summary ?? s.records?.[0]?.summary;
    if (record) out[s.homeAway].record = record;
    Object.assign(out[s.homeAway], teamLook(s.team));
    if (s.linescores?.length) out[s.homeAway].periods = s.linescores.map((l) => l.value);

    // A team's own leaders, else the game's leaders who play for it (football, once it's on).
    const own = s.leaders?.length ? s.leaders : (c.leaders ?? []).filter((l) => l.leaders[0]?.team?.id === s.team.id);
    const listed = own.filter((l) => !/rating/i.test(l.name));
    // With a game on, basketball lists tonight's points beside the season's points per game.
    const tonight = listed.filter((l) => !/PerGame$/.test(l.name));
    for (const l of (tonight.length > 0 ? tonight : listed).slice(0, LEADERS_PER_TEAM)) {
      const top = l.leaders[0]!;
      const name = top.athlete.shortName ?? top.athlete.displayName;
      if (name) leaders.push({ team: s.homeAway, label: l.shortDisplayName ?? l.displayName ?? l.name, name, stat: top.displayValue });
    }
  }
  if (leaders.length > 0) out.leaders = leaders;
  return out;
}

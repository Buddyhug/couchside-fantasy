/**
 * The Guides part of `npm run check` (Phase 3): whether the bridge can read each source's
 * channel list and guide, as .env sets them up, and what the guide lists about the NFL
 * for the week ahead. Sources are named by their server, never by a link, which can
 * carry a login. Names and titles come from the provider, so they go through printable().
 */
import { count, dateAndTime, dayAndTime, printable } from '../cli/common.js';
import type { Config } from '../config.js';
import { automapGuideIds } from '../epg/automap.js';
import { aboutTheNfl, onBetween } from '../epg/nfl.js';
import { guideSources, type GuideSource, type ReadOptions } from '../epg/sources.js';
import { whyItFailed as why, type GuideChannel, type GuideProgram } from '../epg/types.js';
import type { XmltvRead } from '../epg/xmltv.js';
import type { Fetch } from '../yahoo/oauth.js';
import type { Finding, Section } from './check.js';

const WEEK_MS = 7 * 24 * 3_600_000;
const EXAMPLES = 5;

const ok = (text: string, detail?: string[]): Finding => (detail?.length ? { mark: 'ok', text, detail } : { mark: 'ok', text });
const problem = (text: string): Finding => ({ mark: 'problem', text });
const note = (text: string): Finding => ({ mark: 'note', text });

export const NO_SOURCES =
  'No sources in .env: XTREAM_SERVER (with XTREAM_USERNAME and XTREAM_PASSWORD) or M3U_URL lets the bridge read your channels and guide.';

export async function guideSection(config: Config, deps: { fetch?: Fetch; now?: number } = {}): Promise<Section> {
  const { sources, problems } = guideSources(config);
  const findings = problems.map(problem);
  if (sources.length === 0 && problems.length === 0) findings.push(note(NO_SOURCES));
  const options: ReadOptions = { fetch: deps.fetch ?? fetch };
  const now = deps.now ?? Date.now();
  for (const source of sources) findings.push(...(await sourceFindings(source, options, now)));
  return { title: 'Guides', findings };
}

async function sourceFindings(source: GuideSource, options: ReadOptions, now: number): Promise<Finding[]> {
  const name = source.label;
  const findings: Finding[] = [];

  if (source.account) {
    try {
      const account = await source.account(options);
      if (!account.ok) return [problem(`${name}: ${account.why}.`)];
      const streams = account.maxConnections ? ` (${count(account.maxConnections, 'stream')} at a time)` : '';
      findings.push(ok(`${name}: the login works${streams}.`));
    } catch (err) {
      return [problem(`${name}: its account couldn't be checked: ${why(err)}.`)];
    }
  }

  let channels: GuideChannel[] | undefined;
  let playlistGuide: string | undefined;
  try {
    const read = await source.channels(options);
    channels = read.channels;
    playlistGuide = read.guideUrl;
    const groups = new Set(channels.flatMap((c) => (c.group ? [c.group] : []))).size;
    findings.push(
      channels.length > 0 ? ok(`${name}: ${count(channels.length, 'live channel')} in ${count(groups, 'group')}.`) : problem(`${name}: its channel list has no live channels.`),
    );
  } catch (err) {
    findings.push(problem(`${name}: its channel list couldn't be read: ${why(err)}.`));
    if (source.guideFromPlaylist) {
      findings.push(note(`${name}: its guide's address is in the playlist, so the guide wasn't read either.`));
      return findings;
    }
  }

  let guide: XmltvRead;
  try {
    guide = await source.guide((p) => aboutTheNfl(p) && onBetween(p, now, now + WEEK_MS), options, playlistGuide);
  } catch (err) {
    findings.push(problem(`${name}: its guide couldn't be read: ${why(err)}.`));
    return findings;
  }
  findings.push(...guideFindings(name, guide, channels, now));
  if (source.offsetMinutes !== 0) findings.push(note(`${name}: its guide's times are moved ${offsetText(source.offsetMinutes)} by its .env offset.`));
  return findings;
}

/** "1 hour later", "30 minutes earlier", "1 hour 15 minutes later". */
export function offsetText(minutes: number): string {
  const size = Math.abs(minutes);
  const hours = Math.floor(size / 60);
  const rest = size % 60;
  const parts = [hours ? count(hours, 'hour') : '', rest ? count(rest, 'minute') : ''].filter(Boolean);
  return `${parts.join(' ')} ${minutes > 0 ? 'later' : 'earlier'}`;
}

function guideFindings(name: string, guide: XmltvRead, channels: GuideChannel[] | undefined, now: number): Finding[] {
  if (guide.seen === 0) return [problem(`${name}: its guide has no programs in it.`)];
  const ends = guide.until === undefined ? undefined : Date.parse(guide.until);
  const listed = `${name}: its guide lists ${count(guide.seen, 'program')}${ends === undefined ? '' : `, to ${dateAndTime(ends)}`}`;
  if (ends !== undefined && ends <= now) return [problem(`${listed}, all over already: it may have stopped updating.`)];
  const findings: Finding[] = [];
  const nfl = guide.programs;
  if (nfl.length === 0) {
    findings.push(note(`${listed}, and none about the NFL in the next 7 days.`));
  } else {
    const channelName = namer(guide, channels ?? []);
    const examples = [...nfl]
      .sort((a, b) => a.start.localeCompare(b.start))
      .slice(0, EXAMPLES)
      .map((p) => `${dayAndTime(Date.parse(p.start))}  ${printable(channelName(p.channel))}  ${printable(showing(p))}`);
    findings.push(ok(`${listed}; ${nfl.length} about the NFL in the next 7 days, such as:`, examples));
  }

  if (channels && channels.length > 0 && nfl.length > 0) {
    const automap = automapGuideIds(channels, guide.channels);
    const byName = automap.tied.filter((t) => t.by !== 'id-case').length;
    if (byName > 0) findings.push(ok(`${name}: ${count(byName, 'channel')} without a matching tvg-id ${byName === 1 ? 'was' : 'were'} tied to its guide by name.`));
    const guideIds = new Set(automap.channels.flatMap((c) => (c.guideId ? [c.guideId] : [])));
    if (guideIds.size === 0) {
      findings.push(note(`${name}: none of its channels names its guide channel (tvg-id), and none could be tied to it by name, so programs can't be tied to channels.`));
    } else {
      const missing = nfl.filter((p) => !guideIds.has(p.channel)).length;
      if (missing > 0) {
        const where = count(missing, 'of those is on a guide channel', 'of those are on guide channels');
        findings.push(note(`${name}: ${where} missing from the channel list (no channel has its tvg-id or its name).`));
      }
    }
  }
  if (guide.unreadable > 0) findings.push(note(`${name}: ${count(guide.unreadable, 'program')} in its guide couldn't be read (no start time or title), and were left out.`));
  if (guide.xmlErrors > 0) findings.push(note(`${name}: ${count(guide.xmlErrors, 'mistake')} in its guide's XML, such as bare & signs, were read past.`));
  return findings;
}

/** A program's title, with its subtitle, as a listing shows it: "NFL Football: Bills at Jets". */
function showing(p: GuideProgram): string {
  return p.subTitle ? `${p.title}: ${p.subTitle}` : p.title;
}

/** A guide channel's name: from the channel list that points to it, or else the guide's own. */
function namer(guide: XmltvRead, channels: GuideChannel[]): (id: string) => string {
  const names = new Map<string, string>();
  for (const c of guide.channels) if (c.names[0]) names.set(c.id, c.names[0]);
  for (const c of channels) if (c.guideId) names.set(c.guideId, c.name);
  return (id) => names.get(id) ?? id;
}

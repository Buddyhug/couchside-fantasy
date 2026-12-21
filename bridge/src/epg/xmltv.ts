import { SaxesParser, type SaxesTagPlain } from 'saxes';
import type { GuideProgram } from './types.js';

/** What readXmltv kept of a guide, and how much there was. */
export type XmltvRead = {
  /** The guide's channels that the kept programs are on: their ids and display names. */
  channels: { id: string; names: string[] }[];
  programs: GuideProgram[];
  /** Every program in the guide, kept or not. */
  seen: number;
  /** Programs left out because their start time or title couldn't be read. */
  unreadable: number;
  /** When the guide's last program ends (or starts, without a stop time): how far ahead it runs. */
  until?: string;
  /** Mistakes in the XML that were read past, such as a bare & in a title. IPTV guides have plenty. */
  xmlErrors: number;
};

/** Longer descriptions are cut to this many characters: matching needs team names, not the whole blurb. */
const MAX_DESC = 400;
const MAX_CATEGORIES = 8;
const PROGRAM_FIELDS = new Set(['title', 'sub-title', 'desc', 'category']);

type Draft = {
  channel: string;
  start: string | undefined;
  stop: string | undefined;
  title?: string;
  subTitle?: string;
  desc?: string;
  categories: string[];
};

/**
 * Reads an XMLTV guide as it arrives, keeping only the programs `keep` wants, so a guide
 * of hundreds of megabytes never has to fit in memory. Bad XML, common in IPTV guides,
 * is read past rather than given up on. `offsetMinutes` moves every program by that much,
 * before `keep` sees it, for a provider whose listings run early or late.
 */
export async function readXmltv(chunks: AsyncIterable<string>, keep: (program: GuideProgram) => boolean, offsetMinutes = 0): Promise<XmltvRead> {
  const parser = new SaxesParser({ position: false });
  let xmlErrors = 0;
  parser.on('error', () => {
    xmlErrors++;
  });

  const stack: string[] = [];
  const names = new Map<string, string[]>();
  const programs: GuideProgram[] = [];
  let seen = 0;
  let unreadable = 0;
  let until: string | undefined;
  let draft: Draft | undefined;
  let channel: { id: string; names: string[] } | undefined;
  let field: string | undefined;
  let text = '';

  parser.on('opentag', (tag) => {
    const parent = stack.at(-1);
    stack.push(tag.name);
    const attributes = (tag as SaxesTagPlain).attributes;
    if (parent === 'tv' && tag.name === 'programme') {
      draft = { channel: attributes.channel ?? '', start: xmltvTime(attributes.start), stop: xmltvTime(attributes.stop), categories: [] };
    } else if (parent === 'tv' && tag.name === 'channel') {
      channel = { id: attributes.id ?? '', names: [] };
    } else if ((draft && parent === 'programme' && PROGRAM_FIELDS.has(tag.name)) || (channel && parent === 'channel' && tag.name === 'display-name')) {
      field = tag.name;
      text = '';
    }
  });
  parser.on('text', (piece) => {
    if (field) text += piece;
  });
  parser.on('cdata', (piece) => {
    if (field) text += piece;
  });
  parser.on('closetag', (tag) => {
    stack.pop();
    if (field && tag.name === field && stack.length >= 2) {
      const value = tidy(text);
      field = undefined;
      if (!value) return;
      if (channel && tag.name === 'display-name') {
        if (!channel.names.includes(value)) channel.names.push(value);
      } else if (draft) {
        if (tag.name === 'title') draft.title ??= value;
        else if (tag.name === 'sub-title') draft.subTitle ??= value;
        else if (tag.name === 'desc') draft.desc ??= value.length > MAX_DESC ? `${value.slice(0, MAX_DESC - 1)}…` : value;
        else if (tag.name === 'category' && draft.categories.length < MAX_CATEGORIES && !draft.categories.includes(value)) draft.categories.push(value);
      }
    } else if (tag.name === 'programme' && draft && stack.length === 1) {
      seen++;
      const program = finish(draft, offsetMinutes);
      draft = undefined;
      if (!program) unreadable++;
      else {
        const end = program.stop ?? program.start;
        if (until === undefined || end > until) until = end;
        if (keep(program)) programs.push(program);
      }
    } else if (tag.name === 'channel' && channel && stack.length === 1) {
      if (channel.id) names.set(channel.id, channel.names);
      channel = undefined;
    }
  });

  for await (const chunk of escapeAmpersands(chunks, () => xmlErrors++)) parser.write(chunk);
  parser.close();

  const onKept = [...new Set(programs.map((p) => p.channel))];
  const read: XmltvRead = { channels: onKept.map((id) => ({ id, names: names.get(id) ?? [] })), programs, seen, unreadable, xmlErrors };
  if (until !== undefined) read.until = until;
  return read;
}

/** An & that doesn't start an entity such as &amp; or &#233;. IPTV guides are full of them. */
const BARE_AMPERSAND = /&(?![A-Za-z_][\w.-]*;|#\d+;|#x[\dA-Fa-f]+;)/g;
/** An & this close to a chunk's end waits for the next chunk, which may finish its entity. */
const LONGEST_ENTITY = 40;

/**
 * Escapes bare ampersands before the parser sees them. saxes reads past one by taking
 * everything up to the next ; as text, tags and all, which can swallow thousands of
 * programs, and one inside an attribute loses the rest of the guide.
 */
async function* escapeAmpersands(chunks: AsyncIterable<string>, escaped: () => void): AsyncGenerator<string> {
  const escape = (text: string) =>
    text.replace(BARE_AMPERSAND, () => {
      escaped();
      return '&amp;';
    });
  let held = '';
  for await (const chunk of chunks) {
    let text = held + chunk;
    held = '';
    const last = text.lastIndexOf('&');
    if (last >= 0 && text.length - last < LONGEST_ENTITY && !/[;<\s]/.test(text.slice(last + 1))) {
      held = text.slice(last);
      text = text.slice(0, last);
    }
    if (text) yield escape(text);
  }
  if (held) yield escape(held);
}

function finish(draft: Draft, offsetMinutes: number): GuideProgram | undefined {
  const channel = tidy(draft.channel);
  if (!channel || !draft.start || !draft.title) return undefined;
  const program: GuideProgram = { channel, start: moved(draft.start, offsetMinutes), title: draft.title };
  if (draft.stop && draft.stop > draft.start) program.stop = moved(draft.stop, offsetMinutes);
  if (draft.subTitle) program.subTitle = draft.subTitle;
  if (draft.desc) program.desc = draft.desc;
  if (draft.categories.length > 0) program.categories = draft.categories;
  return program;
}

/** An ISO-8601 UTC time moved by some minutes (a source's guide offset). */
function moved(iso: string, minutes: number): string {
  return minutes === 0 ? iso : new Date(Date.parse(iso) + minutes * 60_000).toISOString();
}

const XMLTV_TIME = /^(\d{4})(\d{2})(\d{2})(\d{2})(\d{2})(\d{2})?\s*(?:([+-])(\d{2}):?(\d{2})|Z|UTC|GMT)?$/i;

/**
 * XMLTV's time, "20261220180000 -0500", as ISO-8601 UTC. Seconds and the offset may be
 * left out; without an offset the time is UTC, as XMLTV's DTD says.
 */
export function xmltvTime(value: string | undefined): string | undefined {
  const m = value === undefined ? null : XMLTV_TIME.exec(value.trim());
  if (!m) return undefined;
  const [year, month, day, hour, minute, second] = [m[1], m[2], m[3], m[4], m[5], m[6] ?? '00'].map(Number) as [number, number, number, number, number, number];
  if (month < 1 || month > 12 || day < 1 || day > 31 || hour > 23 || minute > 59 || second > 59) return undefined;
  const offsetMinutes = m[7] ? (m[7] === '-' ? -1 : 1) * (Number(m[8]) * 60 + Number(m[9])) : 0;
  const at = Date.UTC(year, month - 1, day, hour, minute, second) - offsetMinutes * 60_000;
  const date = new Date(at);
  // Date.UTC rolls 31 February over into March: refuse dates that don't exist.
  const local = new Date(at + offsetMinutes * 60_000);
  if (local.getUTCDate() !== day) return undefined;
  return date.toISOString();
}

const LEFTOVER_ENTITY = /&(amp|lt|gt|quot|apos);/g;
const ENTITIES: Record<string, string> = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'" };

/**
 * Text as people read it: whitespace runs made one space, and entities still in the
 * text decoded, as when a guide writes them inside CDATA or escapes them twice.
 */
function tidy(text: string): string {
  return text
    .replace(LEFTOVER_ENTITY, (_, name: string) => ENTITIES[name] ?? '')
    .replace(/\s+/g, ' ')
    .trim();
}

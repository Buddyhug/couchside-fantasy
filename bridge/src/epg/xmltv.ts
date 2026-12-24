import { SaxesParser, type SaxesTagPlain } from 'saxes';
import { onBetween, UNSTATED_LENGTH_MS } from './nfl.js';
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
  /** Mistakes in the XML that were read past, such as a bare & in a title. IPTV guides have plenty. Programs passed over (`during`) are only checked for a bare &. */
  xmlErrors: number;
};

/** Longer descriptions are cut to this many characters: matching needs team names, not the whole blurb. */
const MAX_DESC = 400;
const MAX_CATEGORIES = 8;
const PROGRAM_FIELDS = new Set(['title', 'sub-title', 'desc', 'category']);

/** The time a read is about, in ms: programs on at any point between the two are wanted. */
export type During = { from: number; to: number };

/** A program's start or stop: in ms, and as ISO-8601 UTC. */
type When = { at: number; iso: string };

type Draft = {
  channel: string;
  start: When | undefined;
  stop: When | undefined;
  title?: string;
  subTitle?: string;
  desc?: string;
  categories: string[];
};

/**
 * Reads an XMLTV guide as it arrives, keeping only the programs `keep` wants, so a guide
 * of hundreds of megabytes never has to fit in memory. Bad XML, common in IPTV guides,
 * is read past rather than given up on: an end tag too many or too few costs at most some
 * of its own program. `offsetMinutes` moves every program by that much, before `keep` sees
 * it, for a provider whose listings run early or late. With `during`, only programs on in
 * that time are wanted: the others are counted but hardly read, which for a guide that runs
 * days ahead is most of the work (`passOver`).
 */
export async function readXmltv(chunks: AsyncIterable<string>, keep: (program: GuideProgram) => boolean, offsetMinutes = 0, during?: During): Promise<XmltvRead> {
  // As a fragment, because in a document saxes makes an error of every element after a stray end tag (below): slow, and not a mistake each time.
  const parser = new SaxesParser({ position: false, fragment: true });
  const timeOf = timeReader(offsetMinutes);
  let xmlErrors = 0;
  /** The names of the elements that are open, from the guide itself down. */
  const stack: string[] = [];
  /** The first element's name: "tv" in a guide. */
  let root: string | undefined;
  parser.on('error', (err) => {
    // A guide may start with an XML declaration and a doctype. Only a fragment may not.
    if (!root) return;
    xmlErrors++;
    // At an end tag that nothing opened, such as </b> in a description, saxes closes everything, the guide too. The guide goes on.
    if (stack.length === 0 && err.message.startsWith('unmatched closing tag')) stack.push(root);
  });

  const names = new Map<string, string[]>();
  const programs: GuideProgram[] = [];
  let seen = 0;
  let unreadable = 0;
  let until: When | undefined;
  const endsAt = (end: When) => {
    if (!until || end.at > until.at) until = end;
  };
  let draft: Draft | undefined;
  let channel: { id: string; names: string[] } | undefined;
  let field: string | undefined;
  let text = '';
  /** Whether the parser has just closed one of the guide's channels or programs, and nothing's open but the guide itself. */
  let between = false;

  /** The channel or program that's open is over: at its end tag, or without one where the next starts. */
  const itemEnds = () => {
    field = undefined;
    if (channel?.id) names.set(channel.id, channel.names);
    channel = undefined;
    if (!draft) return;
    seen++;
    const { start, stop } = draft;
    const program = finish(draft);
    draft = undefined;
    if (!program || !start) unreadable++;
    else {
      endsAt(program.stop && stop ? stop : start);
      if ((!during || onBetween(program, during.from, during.to)) && keep(program)) programs.push(program);
    }
  };

  parser.on('opentag', (tag) => {
    between = false;
    root ??= tag.name;
    if (tag.name === root) {
      // The guide starts, or another one after it in the same file.
      itemEnds();
      stack.length = 0;
    } else if ((draft || channel) && (tag.name === 'programme' || tag.name === 'channel')) {
      itemEnds();
      stack.length = 1;
    }
    const parent = stack.at(-1);
    const inGuide = parent === 'tv' && stack.length === 1;
    stack.push(tag.name);
    const attributes = (tag as SaxesTagPlain).attributes;
    if (inGuide && tag.name === 'programme') {
      draft = { channel: attributes.channel ?? '', start: timeOf(attributes.start), stop: timeOf(attributes.stop), categories: [] };
    } else if (inGuide && tag.name === 'channel') {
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
    // One left open for want of an end tag closes with the guide, but it was over when the next one started.
    if (stack.at(-1) !== tag.name) return;
    stack.pop();
    between = stack.length === 1 && stack[0] === 'tv';
    if (between) itemEnds();
    else if (tag.name === field) {
      const value = tidy(text);
      field = undefined;
      if (!value) return;
      if (channel) {
        if (!channel.names.includes(value)) channel.names.push(value);
      } else if (draft) {
        if (tag.name === 'title') draft.title ??= value;
        else if (tag.name === 'sub-title') draft.subTitle ??= value;
        else if (tag.name === 'desc') draft.desc ??= value.length > MAX_DESC ? `${value.slice(0, MAX_DESC - 1)}…` : value;
        else if (tag.name === 'category' && draft.categories.length < MAX_CATEGORIES && !draft.categories.includes(value)) draft.categories.push(value);
      }
    }
  });

  const escaped = escapeAmpersands(chunks, () => xmlErrors++);
  if (during) {
    await passOver(escaped, during, timeOf, {
      parse(part, unsure) {
        parser.write(part);
        if (unsure) between = false;
      },
      between: () => between,
      passed(end) {
        seen++;
        endsAt(end);
      },
    });
  } else {
    for await (const chunk of escaped) parser.write(chunk);
  }
  parser.close();

  const onKept = [...new Set(programs.map((p) => p.channel))];
  const read: XmltvRead = { channels: onKept.map((id) => ({ id, names: names.get(id) ?? [] })), programs, seen, unreadable, xmlErrors };
  if (until) read.until = until.iso;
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

const PROGRAM = '<programme';
const PROGRAM_END = '</programme>';
/** A program's start tag, whole and well formed. */
const PROGRAM_TAG = /<programme(?:\s+[\w:.-]+\s*=\s*(?:"[^"<]*"|'[^'<]*'))*\s*>/y;
const START = /\sstart\s*=\s*["']([^"']*)/;
const STOP = /\sstop\s*=\s*["']([^"']*)/;
const CHANNEL = /\schannel\s*=\s*["']\s*[^\s"'&]/;
/** What a program starts with (XMLTV's DTD): a title, and here one with something to read in it. */
const TITLE = /\s*<title(?:\s[^<>/]*)?>\s*(?:<!\[CDATA\[\s*)?[^\s<&\]]/y;
/** The start of a comment, a CDATA section or anything else that isn't a tag. */
const MARKED = /<[!?]/;
/** A program longer than this without its end tag in sight isn't waited for. */
const LONGEST_PROGRAM = 262_144;

/** What passOver tells and asks the read it works for. */
type Passing = {
  /** Parses the next part of the text. `unsure` when a comment or a CDATA section may be open at its end, which the parser only tells once one closes. */
  parse: (part: string, unsure: boolean) => void;
  /** Whether the parser is between two programs, so that one left out there changes nothing else. */
  between: () => boolean;
  /** A program was passed over: when it ends. */
  passed: (end: When) => void;
};

/**
 * Hands a guide's text to the XML parser without the programs that are on outside the time
 * wanted: finding where one ends is far less work than parsing it. A program is only passed
 * over while the parser is between two, and when it's plainly whole, with a channel, a start
 * time and a title. The parser gets everything else, reads past the mistakes and counts them.
 */
async function passOver(chunks: AsyncIterable<string>, during: During, timeOf: TimeOf, { parse, between, passed }: Passing): Promise<void> {
  let held = '';
  for await (const chunk of chunks) {
    const text = held + chunk;
    /** Everything before this has been parsed or passed over. */
    let done = 0;
    /** Where the last whole program ended. */
    let ended = 0;
    let open = text.indexOf(PROGRAM);
    let close = open;
    while (open >= 0) {
      const next = text.indexOf(PROGRAM, open + PROGRAM.length);
      if (close >= 0 && close <= open) close = text.indexOf(PROGRAM_END, open);
      // Its end is still to come, unless another program starts first or it goes on and on: then it has none.
      if (close < 0 && next < 0 && text.length - open < LONGEST_PROGRAM) break;
      const whole = close >= 0 && (next < 0 || close < next);
      const end = whole ? endOutside(text, open, close, during, timeOf) : undefined;
      const unsure = MARKED.test(text.slice(ended, open));
      if ((end || unsure) && open > done) {
        parse(text.slice(done, open), unsure);
        done = open;
      }
      if (whole) ended = close + PROGRAM_END.length;
      if (end && between()) {
        passed(end);
        done = ended;
      }
      open = next;
    }
    // The rest waits for the next piece when it is, or could be, the start of a program.
    const wait = Math.max(done, open >= 0 ? open : partOf(text, PROGRAM));
    if (wait > done) parse(text.slice(done, wait), MARKED.test(text.slice(ended, wait)));
    held = text.slice(wait);
  }
  if (held) parse(held, true);
}

/** When the program written between `open` and `close` ends, if it's on outside the time wanted and there's nothing odd about it. */
function endOutside(text: string, open: number, close: number, during: During, timeOf: TimeOf): When | undefined {
  PROGRAM_TAG.lastIndex = open;
  const tag = PROGRAM_TAG.exec(text)?.[0];
  const start = timeOf(START.exec(tag ?? '')?.[1]);
  if (!tag || !start) return undefined;
  const stated = timeOf(STOP.exec(tag)?.[1]);
  const stop = stated && stated.at > start.at ? stated : undefined;
  if (start.at < during.to && (stop?.at ?? start.at + UNSTATED_LENGTH_MS) > during.from) return undefined;
  TITLE.lastIndex = open + tag.length;
  if (!CHANNEL.test(tag) || !TITLE.test(text)) return undefined;
  const body = text.slice(open + tag.length, close);
  // An end tag inside a comment or a CDATA section isn't the program's.
  if (body.includes('<!') && (body.includes('<!--') || body.lastIndexOf('<![CDATA[') > body.lastIndexOf(']]>'))) return undefined;
  return stop ?? start;
}

/** Where the text ends with the first few letters of `word`, or its length when it doesn't. */
function partOf(text: string, word: string): number {
  const at = text.lastIndexOf(word[0]!);
  return at >= 0 && text.length - at < word.length && word.startsWith(text.slice(at)) ? at : text.length;
}

function finish(draft: Draft): GuideProgram | undefined {
  const channel = tidy(draft.channel);
  if (!channel || !draft.start || !draft.title) return undefined;
  const program: GuideProgram = { channel, start: draft.start.iso, title: draft.title };
  if (draft.stop && draft.stop.at > draft.start.at) program.stop = draft.stop.iso;
  if (draft.subTitle) program.subTitle = draft.subTitle;
  if (draft.desc) program.desc = draft.desc;
  if (draft.categories.length > 0) program.categories = draft.categories;
  return program;
}

/** Most of a guide's programs start and stop at the same few hundred times, so each is worked out once. */
const TIMES_KEPT = 20_000;

type TimeOf = (value: string | undefined) => When | undefined;

/** Reads XMLTV times, moved by some minutes (a source's guide offset). */
function timeReader(offsetMinutes: number): TimeOf {
  const known = new Map<string, When | undefined>();
  return (value) => {
    if (value === undefined) return undefined;
    const before = known.get(value);
    if (before || known.has(value)) return before;
    const read = xmltvMs(value);
    const at = read === undefined ? undefined : read + offsetMinutes * 60_000;
    const when = at === undefined ? undefined : { at, iso: new Date(at).toISOString() };
    if (known.size >= TIMES_KEPT) known.clear();
    known.set(value, when);
    return when;
  };
}

const XMLTV_TIME = /^(\d{4})(\d{2})(\d{2})(\d{2})(\d{2})(\d{2})?\s*(?:([+-])(\d{2}):?(\d{2})|Z|UTC|GMT)?$/i;

/**
 * XMLTV's time, "20261220180000 -0500", as ISO-8601 UTC. Seconds and the offset may be
 * left out; without an offset the time is UTC, as XMLTV's DTD says.
 */
export function xmltvTime(value: string | undefined): string | undefined {
  const at = value === undefined ? undefined : xmltvMs(value);
  return at === undefined ? undefined : new Date(at).toISOString();
}

function xmltvMs(value: string): number | undefined {
  const m = XMLTV_TIME.exec(value.trim());
  if (!m) return undefined;
  const [year, month, day, hour, minute, second] = [m[1], m[2], m[3], m[4], m[5], m[6] ?? '00'].map(Number) as [number, number, number, number, number, number];
  if (month < 1 || month > 12 || day < 1 || day > 31 || hour > 23 || minute > 59 || second > 59) return undefined;
  const offsetMinutes = m[7] ? (m[7] === '-' ? -1 : 1) * (Number(m[8]) * 60 + Number(m[9])) : 0;
  const local = Date.UTC(year, month - 1, day, hour, minute, second);
  // Date.UTC rolls 31 February over into March: refuse dates that don't exist.
  if (new Date(local).getUTCDate() !== day) return undefined;
  return local - offsetMinutes * 60_000;
}

const LEFTOVER_ENTITY = /&(amp|lt|gt|quot|apos);/g;
/** Whitespace that isn't one plain space. */
const UNTIDY = /\s{2}|[^\S ]/;
const ENTITIES: Record<string, string> = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'" };

/**
 * Text as people read it: whitespace runs made one space, and entities still in the
 * text decoded, as when a guide writes them inside CDATA or escapes them twice.
 */
function tidy(text: string): string {
  // Nearly every text is tidy already, and a guide has a million of them.
  const read = (text.includes('&') ? text.replace(LEFTOVER_ENTITY, (_, name: string) => ENTITIES[name] ?? '') : text).trim();
  return UNTIDY.test(read) ? read.replace(/\s+/g, ' ') : read;
}

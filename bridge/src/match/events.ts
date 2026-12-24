/**
 * Event channels (port plan feature 2, after StreamForge's AED sports matcher). IPTV
 * providers carry many games on channels named for the game, such as
 * "NFL 03: Rams @ Cowboys 1:00 PM ET" or "USA | NFL Game Pass 7 - BUF vs NYJ (12/20)",
 * usually with nothing in the guide. These helpers read what such a name says about when
 * the game is, so the matcher (match/channels.ts) can tell today's game from a name the
 * provider left up from another week.
 */

/** Whether a channel name has the shape of a game: two sides around "vs", "v", "@" or "at". */
export const EVENT_SHAPE = /\S\s+(?:vs\.?|v\.?|@|at)\s+\S/i;

/** What a channel name says about a game's time, and whether the game's kickoff agrees. */
export type EventTiming = {
  /** The name gives a date (12/20, Dec 20, 20 Dec). */
  hasDate: boolean;
  /** The name gives a time (1:00 PM, 1PM, 13:00). */
  hasTime: boolean;
  /** Every date and time the name gives agrees with the kickoff. True when it gives none. */
  agrees: boolean;
};

/** A time given in a name is taken to be in this zone unless the name says another. */
const DEFAULT_ZONE = 'America/New_York';
const ZONES: Record<string, string> = {
  ET: 'America/New_York',
  EST: 'America/New_York',
  EDT: 'America/New_York',
  CT: 'America/Chicago',
  CST: 'America/Chicago',
  CDT: 'America/Chicago',
  MT: 'America/Denver',
  MST: 'America/Denver',
  MDT: 'America/Denver',
  PT: 'America/Los_Angeles',
  PST: 'America/Los_Angeles',
  PDT: 'America/Los_Angeles',
  GMT: 'Europe/London',
  BST: 'Europe/London',
  UK: 'Europe/London',
  UTC: 'UTC',
};
const MONTHS = ['jan', 'feb', 'mar', 'apr', 'may', 'jun', 'jul', 'aug', 'sep', 'oct', 'nov', 'dec'];

/** A name's time may be this far from the kickoff: providers round, and some give the show's start. */
export const TIME_SLACK_MINUTES = 60;

const TIME = /\b(\d{1,2})(?::(\d{2}))?\s*(am|pm|a\.m\.|p\.m\.)?\s*\(?(ET|EST|EDT|CT|CST|CDT|MT|MST|MDT|PT|PST|PDT|GMT|BST|UK|UTC)?\)?(?![\d/])/gi;
const NUMERIC_DATE = /\b(\d{1,2})\/(\d{1,2})(?:\/(\d{2,4}))?\b/;
const MONTH_DAY = /\b(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\.?\s+(\d{1,2})(?:st|nd|rd|th)?\b/i;
const DAY_MONTH = /\b(\d{1,2})(?:st|nd|rd|th)?\s+(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\b/i;

/** One calendar per zone: making one takes many times as long as reading a date with it. */
const calendars = new Map<string, Intl.DateTimeFormat>();
function calendarIn(zone: string): Intl.DateTimeFormat {
  let calendar = calendars.get(zone);
  if (!calendar) {
    calendar = new Intl.DateTimeFormat('en-US', { timeZone: zone, month: 'numeric', day: 'numeric', hour: 'numeric', minute: 'numeric', hourCycle: 'h23' });
    calendars.set(zone, calendar);
  }
  return calendar;
}

/** The month (1–12), day, hour and minute of an instant in a time zone. */
function partsIn(at: number, zone: string): { month: number; day: number; minutes: number } {
  const parts = calendarIn(zone).formatToParts(at);
  const get = (type: string) => Number(parts.find((p) => p.type === type)?.value);
  return { month: get('month'), day: get('day'), minutes: get('hour') * 60 + get('minute') };
}

/** The month and day a name gives, if it gives one. */
function dateIn(name: string): { month: number; day: number } | undefined {
  const numeric = NUMERIC_DATE.exec(name);
  if (numeric) return { month: Number(numeric[1]), day: Number(numeric[2]) };
  const monthDay = MONTH_DAY.exec(name);
  if (monthDay) return { month: MONTHS.indexOf(monthDay[1]!.slice(0, 3).toLowerCase()) + 1, day: Number(monthDay[2]) };
  const dayMonth = DAY_MONTH.exec(name);
  if (dayMonth) return { month: MONTHS.indexOf(dayMonth[2]!.slice(0, 3).toLowerCase()) + 1, day: Number(dayMonth[1]) };
  return undefined;
}

/** The times a name gives, in minutes after midnight, with their zones. Only times with am/pm, a zone or minutes count: "NFL 03" isn't 3 o'clock. */
function timesIn(name: string): { minutes: number; zone: string }[] {
  const found: { minutes: number; zone: string }[] = [];
  for (const m of name.matchAll(TIME)) {
    const [, h, min, meridiem, zone] = m;
    if (min === undefined && meridiem === undefined) continue;
    let hour = Number(h);
    const minute = min === undefined ? 0 : Number(min);
    if (hour > 23 || minute > 59) continue;
    if (meridiem) {
      if (hour < 1 || hour > 12) continue;
      const pm = meridiem.toLowerCase().startsWith('p');
      hour = (hour % 12) + (pm ? 12 : 0);
    }
    found.push({ minutes: hour * 60 + minute, zone: zone ? ZONES[zone.toUpperCase()]! : DEFAULT_ZONE });
  }
  return found;
}

/**
 * What an event channel's name says about when its game is, checked against a kickoff.
 * A date has to be the kickoff's day in Eastern time or in UTC; a time has to be within an
 * hour of the kickoff in the zone it names, or Eastern time.
 */
export function eventTiming(name: string, kickoff: number): EventTiming {
  // Dates are read with the times taken out, and times with the dates taken out, so "12/20" is never 12 o'clock.
  const date = dateIn(name);
  const times = timesIn(name.replace(NUMERIC_DATE, ' '));
  let agrees = true;
  if (date) {
    const days = [partsIn(kickoff, DEFAULT_ZONE), partsIn(kickoff, 'UTC')];
    if (!days.some((d) => d.month === date.month && d.day === date.day)) agrees = false;
  }
  for (const time of times) {
    const at = partsIn(kickoff, time.zone).minutes;
    const apart = Math.min(Math.abs(at - time.minutes), 1440 - Math.abs(at - time.minutes));
    if (apart > TIME_SLACK_MINUTES) agrees = false;
  }
  return { hasDate: date !== undefined, hasTime: times.length > 0, agrees };
}

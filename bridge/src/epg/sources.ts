import type { Config } from '../config.js';
import type { Fetch } from '../yahoo/oauth.js';
import { downloadAll, downloadText, linesOf } from './download.js';
import { readM3u } from './m3u.js';
import { GuideError, type GuideChannel, type GuideProgram } from './types.js';
import { readXmltv, type During, type XmltvRead } from './xmltv.js';
import {
  xtreamAccount,
  xtreamApiUrl,
  xtreamChannels,
  xtreamGuideUrl,
  xtreamLogin,
  xtreamPlace,
  type XtreamAccount,
  type XtreamLogin,
} from './xtream.js';

export type ReadOptions = { fetch: Fetch; signal?: AbortSignal };

/** For a guide, `during` leaves out the programs on outside that time, before `keep` sees them. */
export type GuideReadOptions = ReadOptions & { during?: During };

export type SourceChannels = {
  channels: GuideChannel[];
  /** Entries left out: films and series, or entries without an id or name. */
  skipped: number;
  /** The guide an M3U playlist names (url-tvg). It can carry a login: never log it. */
  guideUrl?: string;
};

/** A source whose channel list and guide the bridge reads, from .env (HANDOFF 4.2: "a shared config"). */
export type GuideSource = {
  /** One Xtream source and one M3U source at most, so the kind is the id. */
  id: 'xtream' | 'm3u';
  /** For people, without the login: "Xtream at iptv.example". */
  label: string;
  /**
   * Where the channels and guide come from, for a recording's header: addresses without
   * the login. An Xtream source's are its server and endpoint; a link from .env is cut to
   * its server, since its path or query can hold a login. A guide the playlist names is
   * given as the playlist's server.
   */
  places: { channels: string; guide: string };
  /** Minutes its guide's programs are moved by, from .env (XTREAM_GUIDE_OFFSET_HOURS, M3U_GUIDE_OFFSET_HOURS). Usually 0. */
  offsetMinutes: number;
  /** Whether the guide's address comes from the playlist (its url-tvg), so reading it needs the channel list first. */
  guideFromPlaylist: boolean;
  /** Whether the provider takes the login. Xtream only. */
  account?: (options: ReadOptions) => Promise<XtreamAccount>;
  channels: (options: ReadOptions) => Promise<SourceChannels>;
  /** Reads the guide, keeping the programs `keep` wants. An M3U source needs the guide its playlist named, when XMLTV_URL is empty. */
  guide: (keep: (program: GuideProgram) => boolean, options: GuideReadOptions, playlistGuide?: string) => Promise<XmltvRead>;
};

/** Channel lists: an IPTV provider's can run to 100 MB. */
const CHANNELS = { maxBytes: 256 * 1_048_576, timeoutMs: 5 * 60_000 };
/** Guides: a week of a big provider's listings can run past 500 MB, read as it arrives. */
const GUIDE = { maxBytes: 2048 * 1_048_576, timeoutMs: 15 * 60_000 };
const ACCOUNT = { maxBytes: 1_048_576, timeoutMs: 30_000 };

/** The guide sources .env sets up, and what's wrong with the settings, if anything. */
export function guideSources(config: Config): { sources: GuideSource[]; problems: string[] } {
  const { xtream, m3uUrl, xmltvUrl, offsetMinutes } = config.guides;
  const sources: GuideSource[] = [];
  const problems: string[] = [];

  if (xtream.server || xtream.username || xtream.password) {
    const login = xtreamLogin(xtream.server ?? '', xtream.username, xtream.password);
    if ('problem' in login) problems.push(login.problem);
    else sources.push(xtreamSource(login, offsetMinutes.xtream));
  }
  if (m3uUrl) sources.push(m3uSource(m3uUrl, xmltvUrl, offsetMinutes.m3u));
  else if (xmltvUrl) problems.push('XMLTV_URL is set without M3U_URL, the playlist it goes with.');
  return { sources, problems };
}

function xtreamSource(login: XtreamLogin, offsetMinutes: number): GuideSource {
  const json = async (action: string | undefined, options: ReadOptions, limits = CHANNELS) =>
    parseJson(await downloadAll(xtreamApiUrl(login, action), { ...limits, ...options }));
  return {
    id: 'xtream',
    label: `Xtream at ${login.host}`,
    places: { channels: xtreamPlace(login, 'player_api.php'), guide: xtreamPlace(login, 'xmltv.php') },
    offsetMinutes,
    guideFromPlaylist: false,
    account: async (options) => xtreamAccount(await json(undefined, options, ACCOUNT)),
    channels: async (options) => {
      const categories = await json('get_live_categories', options);
      const streams = await json('get_live_streams', options);
      if (!Array.isArray(streams)) throw new GuideError("its channel list wasn't a list, which happens when it turns the login down", 'login');
      return xtreamChannels(categories, streams);
    },
    guide: (keep, options) => readXmltv(downloadText(xtreamGuideUrl(login), { ...GUIDE, ...options }), keep, offsetMinutes, options.during),
  };
}

function m3uSource(m3uUrl: string, xmltvUrl: string | undefined, offsetMinutes: number): GuideSource {
  const host = new URL(m3uUrl).hostname;
  return {
    id: 'm3u',
    label: `M3U playlist at ${host}`,
    places: { channels: new URL(m3uUrl).origin, guide: new URL(xmltvUrl ?? m3uUrl).origin },
    offsetMinutes,
    guideFromPlaylist: xmltvUrl === undefined,
    channels: async (options) => readM3u(linesOf(downloadText(m3uUrl, { ...CHANNELS, ...options }))),
    guide: (keep, options, playlistGuide) => {
      if (xmltvUrl) return readXmltv(downloadText(xmltvUrl, { ...GUIDE, ...options }), keep, offsetMinutes, options.during);
      if (playlistGuide === undefined) return Promise.reject(new GuideError('it has no guide: the playlist names none, so set XMLTV_URL', 'format'));
      const url = webLink(playlistGuide, m3uUrl);
      if (!url) return Promise.reject(new GuideError("the guide its playlist names isn't an http or https link, so set XMLTV_URL", 'format'));
      return readXmltv(downloadText(url, { ...GUIDE, ...options }), keep, offsetMinutes, options.during);
    },
  };
}

/** A link the playlist gave, read against the playlist's own address; only http and https. */
function webLink(link: string, base: string): string | undefined {
  if (!URL.canParse(link, base)) return undefined;
  const url = new URL(link, base);
  return url.protocol === 'http:' || url.protocol === 'https:' ? url.href : undefined;
}

function parseJson(text: string): unknown {
  try {
    return JSON.parse(text);
  } catch {
    throw new GuideError("its answer wasn't JSON", 'format');
  }
}

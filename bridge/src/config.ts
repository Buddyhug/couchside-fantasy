import { z } from 'zod';
import { espnS2Schema, swidSchema, type EspnCookies } from './espn/cookies.js';
import { homeMarketProblem } from './match/market.js';
import { parseSportsLeagues, type SportsLeagueId } from './sports/leagues.js';

export const LOG_LEVELS = ['fatal', 'error', 'warn', 'info', 'debug', 'trace', 'silent'] as const;
export type LogLevel = (typeof LOG_LEVELS)[number];

const LOCAL_HOSTS = new Set(['localhost', '127.0.0.1', '[::1]']);

const publicUrl = z
  .string()
  .refine((value) => {
    if (!URL.canParse(value)) return false;
    const url = new URL(value);
    return url.protocol === 'https:' || (url.protocol === 'http:' && LOCAL_HOSTS.has(url.hostname));
  }, 'must be an https:// URL (http:// is allowed only for localhost)')
  .transform((value) => value.replace(/\/+$/, ''));

/** A playlist or guide link. It can carry a login, so error messages never repeat it. */
const sourceUrl = z.string().refine((value) => {
  if (!URL.canParse(value)) return false;
  const { protocol } = new URL(value);
  return protocol === 'http:' || protocol === 'https:';
}, 'must be an http:// or https:// link');

/** Hours to move a source's guide by, for providers whose listings run early or late: -12 to 12, in steps of 15 minutes. */
const guideOffset = z.coerce
  .number({ message: 'must be a number of hours, such as -1 or 0.5' })
  .min(-12, 'must be between -12 and 12 hours')
  .max(12, 'must be between -12 and 12 hours')
  .refine((hours) => Number.isInteger(hours * 4), 'must be in steps of 15 minutes (0.25 hours)')
  .default(0);

const encryptionKey = z
  .string()
  .refine(
    (value) => /^[A-Za-z0-9+/]+={0,2}$/.test(value) && Buffer.from(value, 'base64').length === 32,
    'must be 32 random bytes, base64-encoded',
  )
  .transform((value) => Buffer.from(value, 'base64'));

const apnsKey = z
  .string()
  .refine(
    (value) => Buffer.from(value, 'base64').toString('utf8').includes('-----BEGIN PRIVATE KEY-----'),
    'must be the .p8 file, base64-encoded onto one line',
  )
  .transform((value) => Buffer.from(value, 'base64').toString('utf8'));

/**
 * Every environment variable the bridge reads. Keep it in step with .env.example:
 * a test fails when the two disagree. Later-phase values are optional until their
 * module needs them, but they are still format-checked when set.
 */
export const envSchema = z.object({
  // Server (Phase 0)
  HOST: z.string().default('0.0.0.0'),
  PORT: z.coerce.number().int().min(1).max(65535).default(8787),
  LOG_LEVEL: z.enum(LOG_LEVELS).default('info'),
  DATA_DIR: z.string().default('./data'),
  // Public URL, token encryption and Yahoo (Phase 1)
  PUBLIC_URL: publicUrl.optional(),
  TOKEN_ENCRYPTION_KEY: encryptionKey.optional(),
  YAHOO_CLIENT_ID: z.string().optional(),
  YAHOO_CLIENT_SECRET: z.string().optional(),
  // Your own sources' guides, read and recorded on game days (Phase 3)
  XTREAM_SERVER: z.string().optional(),
  XTREAM_USERNAME: z.string().optional(),
  XTREAM_PASSWORD: z.string().optional(),
  M3U_URL: sourceUrl.optional(),
  XMLTV_URL: sourceUrl.optional(),
  XTREAM_GUIDE_OFFSET_HOURS: guideOffset,
  M3U_GUIDE_OFFSET_HOURS: guideOffset,
  HOME_MARKET: z
    .string()
    .superRefine((value, ctx) => {
      const problem = homeMarketProblem(value);
      if (problem) ctx.addIssue({ code: 'custom', message: problem });
    })
    .optional(),
  // Leagues besides the NFL on the Sports tab, read from ESPN's public scoreboards while a TV shows it
  SPORTS_LEAGUES: z
    .string()
    .superRefine((value, ctx) => {
      const parsed = parseSportsLeagues(value);
      if ('problem' in parsed) ctx.addIssue({ code: 'custom', message: parsed.problem });
    })
    .optional(),
  // TMDB's API Read Access Token (the long one), for trailers and ratings on movie and show pages
  TMDB_READ_TOKEN: z.string().min(20, 'must be the long API Read Access Token, not the short API key').optional(),
  // Search in plain words on the Shield: the owner's own Claude API key, billed to them
  ANTHROPIC_API_KEY: z.string().min(20, 'must be a whole Claude API key, starting sk-ant-').optional(),
  // Karaoke: where guests' phones open the song queue page, as your home network sees the bridge (http://192.168.x.x:8787). Defaults to PUBLIC_URL.
  // Karaoke: the folder of your own songs (audio or video, .lrc lyrics, UltraStar .txt notes). Default on Windows: Music\Karaoke in your user folder.
  KARAOKE_SONGS_DIR: z.string().optional(),
  // Karaoke: the python.exe that has Demucs installed, to split the singer from the music. Blank: no split.
  KARAOKE_DEMUCS_PYTHON: z.string().optional(),
  KARAOKE_WHISPER_MODEL: z.string().optional(),
  KARAOKE_LRCLIB_URL: z.union([z.literal(''), z.string().url()]).optional(),
  // Karaoke: a YouTube Data API v3 key, to search karaoke videos. Blank: no YouTube search.
  YOUTUBE_API_KEY: z.string().optional(),
  // Karaoke: your Spotify app's Client ID, to pick songs from your playlists. Blank: no Spotify.
  SPOTIFY_CLIENT_ID: z.string().optional(),
  KARAOKE_GUEST_URL: sourceUrl.transform((value) => value.replace(/\/+$/, '')).optional(),
  // MDBList's free API key, for Rotten Tomatoes, IMDb and Metacritic scores on the same pages
  MDBLIST_API_KEY: z.string().optional(),
  // Chat web page (Phase 4)
  SESSION_SECRET: z.string().min(32, 'must be at least 32 characters').optional(),
  // APNs for the iPhone Live Activity (Phase 5)
  APNS_TEAM_ID: z.string().optional(),
  APNS_KEY_ID: z.string().optional(),
  APNS_KEY_P8_BASE64: apnsKey.optional(),
  APNS_BUNDLE_ID: z.string().optional(),
  APNS_ENV: z.enum(['development', 'production']).default('development'),
  // Phase 5 extras: Sleeper public read-only league & smart-light TD webhook
  SLEEPER_USERNAME: z.string().optional(),
  // ESPN sign-in cookies for private ESPN leagues, used by devices that haven't set their own.
  ESPN_S2: espnS2Schema.optional(),
  ESPN_SWID: swidSchema.optional(),
  LIGHTS_WEBHOOK_URL: sourceUrl.optional(),
  LIGHTS_MIN_POINTS: z.coerce.number().min(0.1).max(50).default(4.0),
  // Optional GroupMe two-way chat bridge (webhook and/or LAN polling)
  GROUPME_BOT_ID: z.string().optional(),
  GROUPME_GROUP_ID: z.string().optional(),
  GROUPME_ACCESS_TOKEN: z.string().optional(),
  GROUPME_LEAGUE_ID: z.string().optional(),
  GROUPME_WEBHOOK_SECRET: z.string().optional(),
  // Optional Commissioner's Room PIN for posting/editing league updates
  COMMISSIONER_PIN: z.string().optional(),
  // Optional Admin Dashboard token for Cloud Management (/admin)
  ADMIN_TOKEN: z.string().optional(),
  // true once your own TVs and phones are paired: no new device can pair until it's false again
  PAIRING_LOCKED: z.enum(['true', 'false'], { message: 'must be true or false' }).optional(),
  // false: a paired TV is no longer asked "Let this device pair?" about new devices
  PAIRING_APPROVAL: z.enum(['true', 'false'], { message: 'must be true or false' }).optional(),
});

export type Config = {
  host: string;
  port: number;
  logLevel: LogLevel;
  dataDir: string;
  publicUrl: string | undefined;
  tokenEncryptionKey: Buffer | undefined;
  yahoo: { clientId: string | undefined; clientSecret: string | undefined };
  /** The sources whose guides the bridge reads (src/epg/). Their values can be logins: never log them. */
  guides: {
    xtream: { server: string | undefined; username: string | undefined; password: string | undefined };
    m3uUrl: string | undefined;
    xmltvUrl: string | undefined;
    /** Minutes to move each source's guide by (XTREAM_GUIDE_OFFSET_HOURS, M3U_GUIDE_OFFSET_HOURS): 0 leaves it as it is. */
    offsetMinutes: { xtream: number; m3u: number };
    /** HOME_MARKET as written: a preset ("new-york"), "none", or words and call signs. Unset means the default market (match/market.ts). */
    homeMarket: string | undefined;
  };
  /** SPORTS_LEAGUES: the leagues besides the NFL the Sports tab polls (src/sports/). */
  sportsLeagues: SportsLeagueId[];
  /** TMDB_READ_TOKEN: for GET /vod/extras. Secret. */
  tmdbToken: string | undefined;
  /** ANTHROPIC_API_KEY: for POST /vod/ask. Secret. */
  anthropicKey: string | undefined;
  /** MDBLIST_API_KEY: for the scores in GET /vod/extras. Secret. */
  mdblistKey: string | undefined;
  /** KARAOKE_GUEST_URL: the bridge's address for guests' phones on the home network. */
  karaokeGuestUrl: string | undefined;
  /** KARAOKE_SONGS_DIR, or Music\Karaoke in the user's folder on Windows; none elsewhere. */
  karaokeSongsDir: string | undefined;
  /** KARAOKE_DEMUCS_PYTHON: the Python that runs Demucs. */
  karaokeDemucsPython: string | undefined;
  /** KARAOKE_WHISPER_MODEL: which Whisper writes the words of songs without lyrics. */
  karaokeWhisperModel: string | undefined;
  /** KARAOKE_LRCLIB_URL: a copy of LRCLIB on this network, asked before the site. The mirror's usual address on this PC when unset. */
  karaokeLrclibUrl: string;
  /** YOUTUBE_API_KEY: for karaoke video searches. Secret. */
  youtubeApiKey: string | undefined;
  /** SPOTIFY_CLIENT_ID: for song names from the owner's playlists. */
  spotifyClientId: string | undefined;
  sessionSecret: string | undefined;
  apns: {
    teamId: string | undefined;
    keyId: string | undefined;
    keyP8: string | undefined;
    bundleId: string | undefined;
    env: 'development' | 'production';
  };
  sleeperUsername: string | undefined;
  /** ESPN_S2 + ESPN_SWID: private ESPN leagues for every device without its own cookies. Secret. */
  espnCookies: EspnCookies | undefined;
  lights: {
    webhookUrl: string | undefined;
    minPoints: number;
  };
  groupme: {
    botId: string | undefined;
    groupId: string | undefined;
    accessToken: string | undefined;
    leagueId: string | undefined;
    webhookSecret: string | undefined;
  };
  commissionerPin: string | undefined;
  adminToken: string | undefined;
  /** PAIRING_LOCKED: no new device can pair. */
  pairingLocked: boolean;
  /** PAIRING_APPROVAL: a paired TV that can ask is asked before a new device pairs. On unless it says false. */
  pairingApproval: boolean;
};

export class ConfigError extends Error {
  override name = 'ConfigError';
}

/**
 * Reads the bridge's settings from environment variables. Error messages name the
 * variable and the rule it broke, never the value, because values can be secrets.
 */
export function loadConfig(env: Record<string, string | undefined>): Config {
  // A copied .env.example leaves most values empty. Treat empty as unset.
  const input: Record<string, string> = {};
  for (const key of Object.keys(envSchema.shape)) {
    const value = env[key]?.trim();
    if (value) input[key] = value;
  }

  const result = envSchema.safeParse(input);
  if (!result.success) {
    const problems = result.error.issues.map((issue) => `  ${issue.path.join('.')}: ${issue.message}`);
    throw new ConfigError(`Invalid bridge configuration (check .env):\n${problems.join('\n')}`);
  }

  const e = result.data;
  if (Boolean(e.ESPN_S2) !== Boolean(e.ESPN_SWID)) {
    throw new ConfigError(`Invalid bridge configuration (check .env):\n  ${e.ESPN_S2 ? 'ESPN_SWID' : 'ESPN_S2'}: needed with ${e.ESPN_S2 ? 'ESPN_S2' : 'ESPN_SWID'}`);
  }
  return {
    host: e.HOST,
    port: e.PORT,
    logLevel: e.LOG_LEVEL,
    dataDir: e.DATA_DIR,
    publicUrl: e.PUBLIC_URL,
    tokenEncryptionKey: e.TOKEN_ENCRYPTION_KEY,
    yahoo: { clientId: e.YAHOO_CLIENT_ID, clientSecret: e.YAHOO_CLIENT_SECRET },
    guides: {
      xtream: { server: e.XTREAM_SERVER, username: e.XTREAM_USERNAME, password: e.XTREAM_PASSWORD },
      m3uUrl: e.M3U_URL,
      xmltvUrl: e.XMLTV_URL,
      offsetMinutes: { xtream: e.XTREAM_GUIDE_OFFSET_HOURS * 60, m3u: e.M3U_GUIDE_OFFSET_HOURS * 60 },
      homeMarket: e.HOME_MARKET,
    },
    sportsLeagues: (() => {
      const parsed = parseSportsLeagues(e.SPORTS_LEAGUES);
      return 'leagues' in parsed ? parsed.leagues : [];
    })(),
    tmdbToken: e.TMDB_READ_TOKEN,
    anthropicKey: e.ANTHROPIC_API_KEY,
    mdblistKey: e.MDBLIST_API_KEY,
    karaokeGuestUrl: e.KARAOKE_GUEST_URL,
    karaokeDemucsPython: e.KARAOKE_DEMUCS_PYTHON || undefined,
    karaokeWhisperModel: e.KARAOKE_WHISPER_MODEL || undefined,
    karaokeLrclibUrl: e.KARAOKE_LRCLIB_URL || 'http://127.0.0.1:3300',
    youtubeApiKey: e.YOUTUBE_API_KEY || undefined,
    spotifyClientId: e.SPOTIFY_CLIENT_ID || undefined,
    karaokeSongsDir: e.KARAOKE_SONGS_DIR || (process.platform === 'win32' && process.env.USERPROFILE ? `${process.env.USERPROFILE}\\Music\\Karaoke` : undefined),
    sessionSecret: e.SESSION_SECRET,
    apns: {
      teamId: e.APNS_TEAM_ID,
      keyId: e.APNS_KEY_ID,
      keyP8: e.APNS_KEY_P8_BASE64,
      bundleId: e.APNS_BUNDLE_ID,
      env: e.APNS_ENV,
    },
    sleeperUsername: e.SLEEPER_USERNAME,
    espnCookies: e.ESPN_S2 && e.ESPN_SWID ? { espnS2: e.ESPN_S2, swid: e.ESPN_SWID } : undefined,
    lights: {
      webhookUrl: e.LIGHTS_WEBHOOK_URL,
      minPoints: e.LIGHTS_MIN_POINTS,
    },
    groupme: {
      botId: e.GROUPME_BOT_ID,
      groupId: e.GROUPME_GROUP_ID,
      accessToken: e.GROUPME_ACCESS_TOKEN,
      leagueId: e.GROUPME_LEAGUE_ID,
      webhookSecret: e.GROUPME_WEBHOOK_SECRET,
    },
    commissionerPin: e.COMMISSIONER_PIN,
    adminToken: e.ADMIN_TOKEN,
    pairingLocked: e.PAIRING_LOCKED === 'true',
    pairingApproval: e.PAIRING_APPROVAL !== 'false',
  };
}

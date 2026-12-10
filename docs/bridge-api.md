# Fantasy Bridge: models and protocol (v1)

All times are ISO-8601 UTC. All points are numbers with one decimal place. IDs are strings. The bridge is the only writer; clients send intents.

## HTTP

| Method & path | Who | Purpose |
|---|---|---|
| `GET /health` | anyone | `{ok:true, version}` |
| `POST /pair` | TV | Start pairing → `{code, url, expiresAt}`. Show `url` as a QR code. |
| `GET /pair/:code` | phone | Redirects to Yahoo OAuth. |
| `GET /oauth/yahoo/callback` | Yahoo | Stores tokens, completes pairing, notifies the TV over the WebSocket. |
| `GET /leagues` | paired device | `[{leagueId, name, season, scoring, myTeamId}]` |
| `PUT /device/settings` | paired device | `{leagueId, teamId, sources:[Source]}` |
| `GET /chat` | browser | Mobile chat web page (Yahoo sign-in → league check). |
| `GET /ws` | TV, iPhone, chat page | WebSocket upgrade. Auth: `Authorization: Bearer <deviceToken>` or the chat session cookie. |

## Models

```ts
type Source = {
  id: string; label: string;
  kind: 'xtream' | 'm3u' | 'app';
  badge: 'iptv' | 'antenna' | 'tve' | 'app';
  m3uUrl?: string; xmltvUrl?: string;   // never logged; may contain credentials
  maxStreams: number; priority: number; // lower number wins
  defaultDelaySec: number;
};

type Game = {
  id: string; week: number; kickoff: string;
  home: TeamRef; away: TeamRef; offense?: 'home' | 'away';
  status: 'pre' | 'live' | 'half' | 'final';
  quarter?: number; clock?: string;
  down?: number; distance?: number; yardLine?: string; // "BAL 31"
  redZone: boolean;
  homeScore: number; awayScore: number;
};
type TeamRef = { abbr: string; name: string };

type ChannelMatch = {
  gameId: string; sourceId: string; channelId: string; channelNumber?: number;
  channelName: string; confidence: number; isManual: boolean; quality?: 'uhd' | 'hd' | 'sd';
};

type FantasyPlayer = {
  id: string; name: string; pos: string; slot: string; // slot: QB, RB, WR, TE, FLEX, SF, K, DEF, BN
  nflTeam: string; gameId?: string;
  points: number; projected: number; remaining: number;
  line?: string;               // "7 rec · 112 yd · 1 TD"
  state: 'pre' | 'live' | 'redzone' | 'final' | 'bye';
};

type Matchup = {
  week: number; leagueName: string; scoring: string; // "½-PPR Superflex"
  me:  { teamId: string; teamName: string; points: number; projectedFinal: number; roster: FantasyPlayer[] };
  opp: { teamId: string; teamName: string; points: number; projectedFinal: number; roster: FantasyPlayer[] };
  winChance: number;                 // 0..100
  need: number; myRemaining: number; // see HANDOFF 4.6
  countingOn: string[]; rootAgainst: string[]; // player ids, top 4
  winHistory: { at: string; value: number; reason: string }[];
};

type Play = {
  id: string; gameId: string; wallTime: string;
  kind: 'score' | 'redzone' | 'big' | 'turnover';
  playerId?: string; side?: 'me' | 'opp';
  text: string; fantasyPoints?: number;
};

type ChatMessage = {
  id: string; leagueId: string; userId: string; userName: string; teamName: string;
  text: string; wallTime: string;
  kind: 'text' | 'taunt' | 'gloat' | 'event'; refPlayId?: string;
  reactions: Record<string, number>;
};

type Presence = { userId: string; name: string; teamName: string; gameId?: string; channelLabel?: string; delaySec?: number; device: 'tv' | 'phone' | 'web' };
```

## WebSocket messages

Every message is `{ "t": <type>, "v": 1, ...payload }`.

### Server → client

| `t` | Payload | Notes |
|---|---|---|
| `snapshot` | `{matchup, games, matches, chat:{recent:ChatMessage[]}, presence:Presence[]}` | On connect and after reconnect. Replace all state. |
| `matchup` | `{matchup}` | Whole object; it's small. |
| `game` | `{game}` | Upsert one game. |
| `matches` | `{matches: ChannelMatch[]}` | After an EPG refresh or a manual override. |
| `play` | `{play}` | **Clients apply the spoiler shield:** show at `wallTime + streamDelaySec`. |
| `chat` | `{message}` | Same shield rule when `refPlayId` is set. |
| `react` | `{messageId, reactions}` | |
| `presence` | `{presence: Presence[]}` | Whole list; it's small. |
| `paired` | `{deviceToken}` | Pairing finished. |
| `error` | `{code, message}` | e.g. `yahoo_reauth_required`, `rate_limited`. |

### Client → server

| `t` | Payload | Notes |
|---|---|---|
| `hello` | `{device:'tv'|'phone'|'web', appVersion, delaySec?}` | First message. |
| `watching` | `{gameId?, channelLabel?, delaySec}` | On every channel change and multiview audio change. |
| `chat.send` | `{text, kind?, refPlayId?}` | Server checks length, rate limit and membership. |
| `chat.react` | `{messageId, emoji}` | |
| `match.override` | `{gameId, sourceId, channelId}` | Saved and always wins. |

## Live Activity (APNs) content state

```json
{ "me": 85.9, "opp": 79.4, "winChance": 90, "need": 48.0, "yetToPlay": 3,
  "last": { "side": "me", "text": "Chase · 34-yd TD", "points": 6.5 } }
```
Send on every score change, at most once every 5 seconds per device. End the activity when both teams are final.

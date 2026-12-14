# Fantasy Bridge

The home server between Couchside and the outside world: Yahoo, the NFL game feed, EPG matching, league chat and iPhone pushes. The plan is in [HANDOFF.md §4.1](../HANDOFF.md) and the protocol is in [docs/bridge-api.md](../docs/bridge-api.md).

**Status: Phase 1 under way.** `GET /health` works, and so does pairing a TV through a phone with Yahoo sign-in ([below](#pair-a-device)). A paired device can list its Yahoo leagues and pick the one to follow (`GET /leagues`, `PUT /device/settings`), and a device connected to `GET /ws` gets the snapshot, with the matchup and this week's games, then the changes as they happen ([below](#watch-it-live)). Projections come from Yahoo's team projections until a player-projection source is added (HANDOFF §10, question 7). Recording and replay (part of Phase 1's replay mode) came early, so this season's last Sundays get recorded.

## Run it locally

Needs Node 24 LTS.

```sh
cp .env.example .env
npm ci --ignore-scripts
npm test
npm run dev        # then open http://localhost:8787/health
```

Install with `--ignore-scripts`, as the Dockerfile and CI do. better-sqlite3 13 ships prebuilt binaries for macOS, Windows and Linux inside the package, and esbuild's comes in its platform package, so nothing needs compiling. Without the flag, npm 11.19 compiles better-sqlite3 anyway, which fails on a PC without Python and C++ build tools (seen on 11 Dec 2026).

## Run it with Docker (the server)

```sh
cp .env.example .env
docker compose up --build -d
curl http://localhost:8787/health      # {"ok":true,"version":"0.1.0"}
```

The database is in the `bridge-data` volume, mounted at `/data`.

GitHub Actions ([.github/workflows/bridge.yml](../.github/workflows/bridge.yml)) runs the type check, the tests and this same Docker Compose check on every push that changes `bridge/`.

## Pair a device

A TV pairs through a phone: it shows a QR code, the phone opens it and signs in to Yahoo, and the bridge gives the TV a device token. The steps and messages are in [docs/bridge-api.md](../docs/bridge-api.md#pairing).

**What .env needs:** `PUBLIC_URL`, `TOKEN_ENCRYPTION_KEY`, `YAHOO_CLIENT_ID` and `YAHOO_CLIENT_SECRET` ([.env.example](.env.example) says how to make each). Until all four are set, `POST /pair` answers 503 and names the ones missing, and the bridge says so when it starts.

- **The Yahoo app** at [developer.yahoo.com/apps](https://developer.yahoo.com/apps/) needs Fantasy Sports: Read, and its redirect URI must be exactly `<PUBLIC_URL>/oauth/yahoo/callback`.
- **PUBLIC_URL** is the bridge's HTTPS address as your phone reaches it. Yahoo sends the phone's browser there; Yahoo's servers never call it, so an address only your own devices reach, such as Tailscale's, works.

**Try it before the TV app can:** with the bridge running, `npm run pair` does what a TV does. It prints the link to open on your phone (or a code to type at `<PUBLIC_URL>/pair`) and waits while you sign in. Then it connects once with the device token it gets, which finishes the pairing, and keeps the token in `data/device-token` for trying the bridge by hand. Keep that file private: it's that computer's sign-in to the bridge. `npm run pair -- --bridge https://bridge.your-tailnet.ts.net` pairs with a bridge on another machine.

**Then try the league reads:** in PowerShell, from `bridge/`, with the bridge running:

```powershell
curl.exe -H "Authorization: Bearer $(Get-Content data\device-token)" http://localhost:8787/leagues
```

It lists this season's leagues your Yahoo account has a team in, with their scoring. The bridge reads them from Yahoo at most every 10 minutes. Yahoo's API projects each team's week, but no player's (HANDOFF §10, question 7).

**What the bridge keeps:** device and pairing tokens as SHA-256 hashes, never the tokens. Yahoo's tokens are sealed with AES-256-GCM under `TOKEN_ENCRYPTION_KEY`, each bound to its device, so changing the key means pairing every device again. Access tokens last an hour, and the bridge renews them a minute before they run out. When Yahoo takes a sign-in back, as when you change your Yahoo password, that device has to pair again. Codes, states and tokens never reach the logs: they show route patterns such as `/pair/:code`.

## Record a game day

Replay mode needs real game days to play back, and they can only be recorded live. On game day, on a PC with Node 24 and this folder:

```sh
cd bridge
npm ci --ignore-scripts   # the first time, and after pulling changes
npm run record
```

Start it in the morning, or the night before. It waits for the first kickoff, records every change to ESPN's NFL scoreboard (scores, clock, who has the ball, down and distance, red zone), and stops by itself after the day's last game. Leave the window open. Ctrl+C stops early, and everything recorded until then is kept.

- **How often it checks:** every 5 minutes while kickoff is more than 2 hours away, every minute after that, and every 10 seconds from 20 minutes before kickoff until the games end. Answers that haven't changed aren't kept.
- **When it stops:** once no game is on and the next kickoff is more than 16 hours away. So a recording started for Saturday games carries on into Sunday, and Sunday's stops after the night game instead of waiting for Monday's.
- **Sleep:** on Windows it keeps the PC awake while it records (the screen can still turn off), because a sleeping PC records nothing. `--no-keep-awake` turns that off.
- **Laptops:** keep it plugged in with the lid open. Closing the lid puts Windows to sleep anyway, and so can a long night on battery, when Windows decides standby has drained enough. To close the lid while it records, set closing the lid to Do nothing while plugged in (Control Panel > Power Options > Choose what closing the lid does). If the PC sleeps, the recorder notes each stretch it missed when it wakes, and the total at the end.
- **Where it goes:** `data/recordings/<date>_<time>.jsonl.br`, about 10 MB for a Sunday. `--out FILE` picks another place.

On the server instead: `docker compose run -d --rm --name recorder bridge node dist/cli/record.js`, then `docker logs -f recorder` to watch it. The recording lands in the `bridge-data` volume, under `/data/recordings`.

Only ESPN's scoreboard is recorded for now. Yahoo's matchup and points join the same recordings once the Yahoo app exists (Phase 1).

## Watch it live

A paired device that connects to `/ws` gets a `snapshot`: the matchup it follows and this week's games. After that it gets a `game` for every game that changes and the whole `matchup` whenever anything in it does (docs/bridge-api.md). The bridge reads ESPN's scoreboard and Yahoo only while a device is connected, at the pace HANDOFF 4.1 sets.

To try it on a weekday, serve a recorded game day instead of ESPN:

```sh
npm run dev -- --replay test/fixtures/sundays/2026-12-10.jsonl.br --speed 5
```

The games then come from the recording at 5 times the speed (`--speed 1` is real time, `--from 16:25` starts later in the day), and the matchup's players follow them. Yahoo is still read live, since recordings don't hold Yahoo's answers yet. The TV apps' tests check themselves against `test/fixtures/protocol/snapshot.json`, which is what the bridge sends for the made-up matchup.

## Replay a game day

```sh
npm run replay -- data/recordings/2026-12-13_08-05.jsonl.br --speed 5
npm run replay -- test/fixtures/sundays/2026-12-10.jsonl.br --speed 10    # a real game, to try it now
```

It prints each kickoff, score, new quarter, red-zone trip, halftime and final as it comes up. `--from 16:25` starts at that time on the recorded day. Stretches where no game is on, like the hours before kickoff, are skipped unless you add `--no-skip`. In code, `Replay` (`src/replay/player.ts`) serves the recorded games through the same `GameFeed` interface as the live ESPN adapter, on a clock that runs at the chosen speed.

A recording is JSON Lines: a header, then one line for each answer that differed from the one before, or for each check that failed. It's brotli-compressed with a 16 MB window and flushed after every entry. Answers a few seconds apart are nearly identical, so that shrinks them about 140 times, and a crash loses at most the entry being written. See `src/replay/recording.ts`.

## Layout

| Path | What it does |
|---|---|
| `src/index.ts` | Entry point: reads config, opens SQLite, starts the HTTP and WebSocket server, with ESPN's scoreboard or a replay (`--replay`) for the games |
| `src/live/` | The live hub: each device's snapshot, then the games and matchup as they change; polls Yahoo and the feed while devices are connected |
| `src/app.ts` | Fastify app: routes, logging rules and the `/ws` upgrade |
| `src/config.ts` | Environment variables, checked with zod. Mirrors `.env.example`; a test keeps the two in step |
| `src/db/` | SQLite connection and append-only migrations |
| `src/ws/` | WebSocket upgrade and the token check (device tokens, and pairing tokens while a TV pairs), and the messages sent |
| `src/pairing/` | Pairing: `POST /pair`, the phone's pages, the Yahoo callback, and the TVs waiting on each pairing |
| `src/yahoo/` | Yahoo sign-in (`oauth.ts`); each device's tokens, sealed and renewed (`tokens.ts`); the Fantasy API client (`api.ts`) and a reader for Yahoo's JSON (`json.ts`); leagues and their scoring (`leagues.ts`); the week's matchup and rosters (`matchup.ts`); and the reads put together, read only (`reader.ts`) |
| `src/calc/` | The matchup the TV shows: projected finals, what you need, win chance and its history (HANDOFF 4.6) |
| `src/match/` | Each player's game this week, by NFL team |
| `src/projections/` | Where player projections plug in. None yet, so the matchup works from Yahoo's team projections (HANDOFF §10, question 7) |
| `src/device-routes.ts` | `GET /leagues` and `PUT /device/settings`, for paired devices |
| `src/device-settings.ts` | What each device follows: its league, team and sources, the sources sealed |
| `src/devices.ts` | Paired devices and their token check |
| `src/secrets.ts` | Random tokens, their hashes, and sealing with `TOKEN_ENCRYPTION_KEY` |
| `src/feed/` | The `Game` model from docs/bridge-api.md, the `GameFeed` interface, and the ESPN scoreboard adapter |
| `src/replay/` | Recording format, the game-day recorder, and replay on a virtual clock |
| `src/cli/` | `npm run record`, `npm run replay` and `npm run pair` |
| `test/` | Vitest tests. `test/fixtures/` holds scrubbed real-world samples |

Later phases add `src/{epg,match,calc,chat,push}/`, one module per change.

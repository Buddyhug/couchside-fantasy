# Fantasy Bridge

The home server between Couchside and the outside world: Yahoo, the NFL game feed, EPG matching, league chat and iPhone pushes. The plan is in [HANDOFF.md §4.1](../HANDOFF.md) and the protocol is in [docs/bridge-api.md](../docs/bridge-api.md).

**Status: Phase 0 scaffold, plus the game-day recorder.** `GET /health` works. `GET /ws` refuses every client with 401 until pairing exists (Phase 1). Recording and replay (part of Phase 1's replay mode) came early, so this season's last Sundays get recorded.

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
| `src/index.ts` | Entry point: reads config, opens SQLite, starts the HTTP and WebSocket server |
| `src/app.ts` | Fastify app: routes, logging rules and the `/ws` upgrade |
| `src/config.ts` | Environment variables, checked with zod. Mirrors `.env.example`; a test keeps the two in step |
| `src/db/` | SQLite connection and append-only migrations |
| `src/ws/` | WebSocket upgrade and the device-token check |
| `src/feed/` | The `Game` model from docs/bridge-api.md, the `GameFeed` interface, and the ESPN scoreboard adapter |
| `src/replay/` | Recording format, the game-day recorder, and replay on a virtual clock |
| `src/cli/` | `npm run record` and `npm run replay` |
| `test/` | Vitest tests. `test/fixtures/` holds scrubbed real-world samples |

Later phases add `src/{yahoo,epg,match,calc,chat,push}/`, one module per change.

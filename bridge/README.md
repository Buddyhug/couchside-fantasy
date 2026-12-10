# Fantasy Bridge

The home server between Couchside and the outside world: Yahoo, the NFL game feed, EPG matching, league chat and iPhone pushes. The plan is in [HANDOFF.md §4.1](../HANDOFF.md) and the protocol is in [docs/bridge-api.md](../docs/bridge-api.md).

**Status: Phase 0 scaffold.** `GET /health` works. `GET /ws` refuses every client with 401 until pairing exists (Phase 1).

## Run it locally

Needs Node 24 LTS.

```sh
cp .env.example .env
npm install
npm test
npm run dev        # then open http://localhost:8787/health
```

npm 11 warns that the install scripts for `better-sqlite3` and `esbuild` aren't approved. Leave them that way: better-sqlite3 13 ships prebuilt binaries for macOS, Windows and Linux inside the package, and esbuild's comes in its platform package. The Dockerfile installs with `--ignore-scripts` for the same reason.

## Run it with Docker (the server)

```sh
cp .env.example .env
docker compose up --build -d
curl http://localhost:8787/health      # {"ok":true,"version":"0.1.0"}
```

The database is in the `bridge-data` volume, mounted at `/data`.

GitHub Actions ([.github/workflows/bridge.yml](../.github/workflows/bridge.yml)) runs the type check, the tests and this same Docker Compose check on every push that changes `bridge/`.

## Layout

| Path | What it does |
|---|---|
| `src/index.ts` | Entry point: reads config, opens SQLite, starts the HTTP and WebSocket server |
| `src/app.ts` | Fastify app: routes, logging rules and the `/ws` upgrade |
| `src/config.ts` | Environment variables, checked with zod. Mirrors `.env.example`; a test keeps the two in step |
| `src/db/` | SQLite connection and append-only migrations |
| `src/ws/` | WebSocket upgrade and the device-token check |
| `test/` | Vitest tests. `test/fixtures/` holds scrubbed real-world samples |

Later phases add `src/{yahoo,feed,epg,match,calc,chat,push,replay}/`, one module per change.

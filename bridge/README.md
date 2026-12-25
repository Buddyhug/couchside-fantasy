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

### Starting with Windows

`npm run dev` stops when its window closes or the PC restarts, and the TV then shows no matchup. To have the bridge start by itself, once, in PowerShell from `bridge/`:

```powershell
npm run autostart
```

It puts one shortcut in your own Startup folder (no administrator rights) and starts the bridge now, hidden. From then on it starts when you sign in to Windows, and starts again if it stops (`scripts/run-bridge.ps1`). What it prints goes to `data\autostart.log`. Close any `npm run dev` window: while one holds the port, the hidden one waits and takes over within a minute of it closing.

- After `git pull`, `npm ci` or a change to `.env`: `npm run autostart -- -Restart`. Stop it first if `npm ci` says a file is in use (`-Remove`, then `npm run autostart` again).
- `npm run autostart -- -Status` says whether it's on and running; `-- -Remove` turns it off and stops it.
- If npm doesn't pass the switch on, run the script itself: `powershell -ExecutionPolicy Bypass -File scripts\autostart.ps1 -Restart`.
- It runs only while you're signed in and the PC is awake. A PC that sleeps runs no bridge: set Sleep to Never while plugged in (Settings > System > Power) if the TV should always find it.

The scripts parse cleanly but haven't been run on a Windows PC yet (Dec 24, 2026).

## Run it with Docker (the server)

```sh
cp .env.example .env
docker compose up --build -d
curl http://localhost:8787/health      # {"ok":true,"version":"0.1.0"}
```

The database is in the `bridge-data` volume, mounted at `/data`.

GitHub Actions ([.github/workflows/bridge.yml](../.github/workflows/bridge.yml)) runs the type check, the tests and this same Docker Compose check on every push that changes `bridge/`.

## An HTTPS address for phones

Pairing sends your phone's browser to `PUBLIC_URL`, so the bridge needs an https address your phone trusts. [Tailscale Serve](https://tailscale.com/kb/1312/serve) gives it one with a real certificate, which only your own devices reach:

1. Install Tailscale on the computer that runs the bridge (for Docker, the Docker host) and on your phone, signed in to the same Tailscale account.
2. In Tailscale's admin console, on the DNS page, turn on MagicDNS, then select **Enable HTTPS** under HTTPS Certificates. That puts the computer's Tailscale name in public certificate logs, so give it a name you don't mind being seen ([Tailscale's HTTPS page](https://tailscale.com/kb/1153/enabling-https)).
3. On that computer, with the bridge running: `tailscale serve --bg 8787` (or the `PORT` in `.env`). It prints the address, such as `https://couchside.your-tailnet.ts.net`, and keeps serving it, after restarts too, until `tailscale serve --https=443 off`. `tailscale serve status` shows what it serves.
4. Put that address in `.env` as `PUBLIC_URL` and restart the bridge. The Yahoo app's redirect URI is the same address followed by `/oauth/yahoo/callback`.

`npm run check` then says whether the address reaches the bridge. Keep Tailscale connected on your phone while you pair. The address doesn't need to be public, since Yahoo's servers never call it, so leave Tailscale Funnel off.

## Pair a device

A TV pairs through a phone: it shows a QR code, the phone opens it and signs in to Yahoo, and the bridge gives the TV a device token. The steps and messages are in [docs/bridge-api.md](../docs/bridge-api.md#pairing).

**What .env needs:** `PUBLIC_URL`, `TOKEN_ENCRYPTION_KEY`, `YAHOO_CLIENT_ID` and `YAHOO_CLIENT_SECRET` ([.env.example](.env.example) says how to make each). Until all four are set, `POST /pair` answers 503 and names the ones missing, and the bridge says so when it starts. To try a TV before then, replay a game day with the [demo league](#the-demo-league-try-the-tv-with-no-yahoo-account).

- **The Yahoo app** at [developer.yahoo.com/apps](https://developer.yahoo.com/apps/) needs Fantasy Sports: Read, and its redirect URI must be exactly `<PUBLIC_URL>/oauth/yahoo/callback`.
- **PUBLIC_URL** is the bridge's HTTPS address as your phone reaches it. Yahoo sends the phone's browser there; Yahoo's servers never call it, so an address only your own devices reach, such as Tailscale's, works.

**Check the setup first:** with the bridge running, `npm run check` goes through `.env`, asks Yahoo whether it knows the app, and checks that PUBLIC_URL reaches the bridge from this computer. It marks each problem `!!` and says how to fix it, and it never prints a secret. To ask about the app it sends Yahoo a made-up sign-in code: Yahoo looks at the client ID first, so turning the code down shows it knows the app. The secret gets tested at the first real sign-in. `npm run check -- --bridge <address>` checks a bridge that isn't at `http://localhost:<PORT>`.

**Try it before the TV app can:** with the bridge running, `npm run pair` does what a TV does. It prints the link to open on your phone (or a code to type at `<PUBLIC_URL>/pair`) and waits while you sign in. Then it connects once with the device token it gets, which finishes the pairing, and keeps the token in `data/device-token` for trying the bridge by hand. Keep that file private: it's that computer's sign-in to the bridge. `npm run pair -- --bridge https://bridge.your-tailnet.ts.net` pairs with a bridge on another machine.

**Then pick the league to follow:** `npm run follow` does what a TV's league picker will. With one league it follows your team there; with several it lists them, and `npm run follow -- 2` follows the second. After that, `npm run check` also shows the matchup the bridge sends for it: both teams' points and projections, the win chance, and every player with their points. Compare them with Yahoo's app, which is Phase 1's second checklist item (HANDOFF §7).

**Or try the league reads by hand:** in PowerShell, from `bridge/`, with the bridge running:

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

Start it in the morning, or the night before. It waits for the first kickoff, records every change to ESPN's NFL scoreboard (scores, clock, who has the ball, down and distance, red zone), keeps your sources' channel lists and NFL listings ([below](#your-guides-in-the-recording)), and stops by itself after the day's last game. Leave the window open. Ctrl+C stops early, and everything recorded until then is kept.

- **How often it checks:** every 5 minutes while kickoff is more than 2 hours away, every minute after that, and every 10 seconds from 20 minutes before kickoff until the games end. Answers that haven't changed aren't kept.
- **When it stops:** once no game is on and the next kickoff is more than 16 hours away. So a recording started for Saturday games carries on into Sunday, and Sunday's stops after the night game instead of waiting for Monday's.
- **Sleep:** on Windows it keeps the PC awake while it records (the screen can still turn off), because a sleeping PC records nothing. `--no-keep-awake` turns that off.
- **Laptops:** keep it plugged in with the lid open. Closing the lid puts Windows to sleep anyway, and so can a long night on battery, when Windows decides standby has drained enough. To close the lid while it records, set closing the lid to Do nothing while plugged in (Control Panel > Power Options > Choose what closing the lid does). If the PC sleeps, the recorder notes each stretch it missed when it wakes, and the total at the end.
- **Where it goes:** `data/recordings/<date>_<time>.jsonl.br`, about 10 MB for a Sunday. `--out FILE` picks another place.

On the server instead: `docker compose run -d --rm --name recorder bridge node dist/cli/record.js`, then `docker logs -f recorder` to watch it. The recording lands in the `bridge-data` volume, under `/data/recordings`.

### Yahoo in the recording

Yahoo isn't recorded. The Yahoo Fantasy API Personal Use agreement says the bridge must not store, cache or index Yahoo Fantasy Information, and a recording is a copy on disk. `npm run record` takes ESPN's scoreboard and the guides only. The bridge keeps no Yahoo league, roster or matchup data on disk: only the sealed OAuth tokens and which league and team a device follows. Within a run it reuses the list of leagues in memory for 10 minutes (`LEAGUES_CACHE_MS`), to stay under Yahoo's rate limits. Recordings made before 23 Dec 2026 may still hold Yahoo answers, and replay still plays them: delete any that hold your league's data.

### Your guides in the recording

Phase 3 matches each game to the channel showing it, using your own sources' channel lists and TV guides. To build and check that on a weekday, the recorder keeps them too. Add your sources to `.env` yourself: they hold your login, so they never go in a message, a log or a commit.

```sh
# An Xtream Codes source: the server as your provider gives it (a whole link works),
# with its username and password.
XTREAM_SERVER=
XTREAM_USERNAME=
XTREAM_PASSWORD=
# And/or an M3U playlist, such as Channels DVR's, and its XMLTV guide.
# Leave XMLTV_URL empty when the playlist names its guide, as Channels DVR's does.
M3U_URL=
XMLTV_URL=
```

When a provider's listings run early or late, so a 1:00 PM game shows up at 2:00, set `XTREAM_GUIDE_OFFSET_HOURS` or `M3U_GUIDE_OFFSET_HOURS` (here `-1`; steps of 0.25). The bridge moves that source's programs before matching, recording and checking them, and `npm run check` says the offset is on.

When a game is on several cities' CBS or FOX stations, your own market's come first. `HOME_MARKET` picks it: `new-york` (the New York tri-state area, used when it's empty), `none`, or your own places and call signs, such as `Hartford, WFSB, WTNH`. `npm run matches -- <recording> --why` says "your home market" for those.

Then try them with `npm run check`. Its Guides section says whether the Xtream login works, how many live channels each source has, how far ahead its guide runs, and the first few NFL listings of the coming week. It also notes what would trip matching up, such as listings on guide channels that no channel in the list points to. A big guide can take a few minutes to read; `npm run check -- --no-guides` skips it.

On game day, `npm run record` reads each source when the day starts and again 30 minutes before each kickoff, at least an hour apart. Each time it keeps:

- each source's live channels: their names, numbers, groups and guide ids, never their links;
- the programs in its guide that could be about the NFL, on from an hour before the read to 16 hours after, and how many programs the guide had in all.

Each is kept only when it changed since the last read, and a read that fails is noted with what went wrong. The scoreboard carries on while a guide is read. It prints a line per source:

```
 8:00 AM  Guides, Xtream at your.provider.example: 3120 live channels; 41 NFL listings for the day, of 98000 programs in its guide.
```

The recording names each source by its server only, never a link or a login. `--no-guides` leaves the guides out. A guide sample from a recording has to be scrubbed before it becomes a fixture: made-up channel names and ids, and no links (test/fixtures/README.md).

### Check the matcher against a recorded day

Phase 3's checklist wants each game matched to the right channel for 90% of a Sunday's games. After a game day recorded with your guides:

```sh
npm run matches -- data/recordings/2026-12-20_08-00.jsonl.br
npm run matches -- data/recordings/2026-12-20_08-00.jsonl.br --why   # what each pick scored on
```

It lists each game the guides covered with its channels, best first (HANDOFF 4.3 has the rules), and for a game without one, the listings that came closest and why they fell short. Check each pick against what was really on. It reads only the recording.

Channels the playlist gives no usable `tvg-id` are tied to the guide by their names first, live and in `npm run matches` alike (`src/epg/automap.ts`); `--why` says "tied to the guide by its name" for those, and `npm run check` counts them.

### Save an ESPN league as a test fixture

```
npm run espn-sample -- 123456            # or the league's link from ESPN's site
npm run espn-sample -- 123456 --week 15  # another week; --season 2025 for another season
```

It reads one ESPN fantasy league the way the bridge does and saves the league and one week's boxscore in `data/espn-samples/`, which git ignores. Only the fields the bridge reads are kept, and every league, team and manager name and manager ID is made up; player names and points stay, as public NFL data. It then reads the saved files like the bridge would and prints the week, the matchups, whether each side's starters add up to ESPN's total, and the field names ESPN sent that the bridge leaves out (names only), so a change in ESPN's answers shows up. Public leagues need nothing; for a private one it sends `ESPN_S2` and `ESPN_SWID` from `.env` after ESPN turns the read down without them. Look the files over before copying them to `test/fixtures/espn/` (test/fixtures/README.md).

### Record the Sports tab's other leagues

Each league's games come with the channels that show them, from the same guide sources as the NFL's (docs/bridge-api.md, Sports tab): a listing naming both teams and the sport, a channel named for the game, or the network ESPN lists (your `HOME_MARKET`'s station for ABC, CBS, FOX and NBC). `npm run matches` still covers the NFL only.

The Sports tab's NBA, NHL, college and soccer games come from ESPN's public scoreboards (`SPORTS_LEAGUES` in `.env`, default `nba,nhl,ncaaf,epl,mls`; docs/bridge-api.md, Sports tab). A TV can also pick its own leagues in Settings (any of nba, nhl, mlb, ncaaf, ncaab, epl, mls, ucl): the bridge then reads those too, for as long as it runs. To record an evening of them for replay:

```
npm run record-sports                          # SPORTS_LEAGUES, until tonight's games are over (12 hours at most)
npm run record-sports -- --leagues nba,nhl,epl --hours 3
npm run record-sports -- --once                # each league's scoreboard once, as JSON, for test fixtures
```

It reads each league every 30 seconds while it has a game on or starting within 15 minutes and every 10 minutes otherwise, keeps only answers that changed, and stops once games have been on and none is left within two hours. Recordings go to `data/recordings/sports-<date>_<time>.jsonl.br` and play back with `npm run dev -- --replay FILE`. `--once` saves to `data/sports-samples/`, which git ignores; these are public scoreboards with nothing from your leagues or sources, so copying one into `test/fixtures/sports/` needs only trimming (test/fixtures/sports/README.md).

## Watch it live

A paired device that connects to `/ws` gets a `snapshot`: the matchup it follows and this week's games. After that it gets a `game` for every game that changes and the whole `matchup` whenever anything in it does (docs/bridge-api.md). The bridge reads ESPN's scoreboard and Yahoo only while a device is connected, at the pace HANDOFF 4.1 sets.

To try it on a weekday, serve a recorded game day instead of ESPN:

```sh
npm run dev -- --replay test/fixtures/sundays/2026-12-10.jsonl.br --speed 5
```

The games then come from the recording at 5 times the speed (`--speed 1` is real time), and the matchup's players follow them. `--from 16:25` starts later in the day: the bridge first reads the recording up to then, a few seconds for a whole Sunday, and lets devices connect once it's there, so the first thing a TV gets is the board as it stood at 4:25. If that's after the recording ends, the day as it ended. When the recording holds Yahoo's answers, it stands in for Yahoo too: no sign-in or `.env` is needed, `GET /leagues` lists the recorded leagues, and each device follows a recorded matchup (its own team if the recording has it, otherwise the first). With a recording of ESPN's scoreboard alone, Yahoo is read live. The TV apps' tests check themselves against `test/fixtures/protocol/snapshot.json`, which is what the bridge sends for the made-up matchup.

### The demo league: try the TV with no Yahoo account

Until there's a Yahoo app, or a recording with Yahoo in it, `--demo-league` has the replay play out a made-up league instead:

```sh
npm run dev -- --replay test/fixtures/sundays/2026-12-10.jsonl.br --demo-league
```

It needs no `.env`. On the TV, enter the bridge's address in the Fantasy tab and choose Pair this TV, then open the link under the QR code, on a phone or on the PC (`http://localhost:8787/pair/<code>`): that pairs the TV, with no sign-in. Every device then follows one matchup, `Couch Potatoes` against `Taco <Tuesday> & Co`. Their made-up players are dealt to the NFL teams playing on the recorded day, across the early, late and night games, each against the other team's player in the same slot and the same game. Their points follow those games as the replay goes:

- each touchdown, field goal, extra point and two-point try as a team's score moves, given to one of that team's players or to nobody of ours, with 4 more to its quarterback for a pass;
- yards for each red-zone trip, and for each quarter played;
- each defense by the points it has allowed, as Yahoo scores them.

So the snapshot, each `matchup` change, the win chance and its line play out as on a Sunday, at the replay's speed. A recording always plays out the same way, from the start or from `--from`. The projections are each team's own, split among its starters as with Yahoo's. `src/replay/demo-league.ts` has the rules.

Without `PUBLIC_URL`, the link under the QR code uses the address the TV reached the bridge at, such as `http://192.168.1.20:8787/pair/…`, so a phone on the same Wi-Fi can open it. The demo league never calls Yahoo, even with `.env` set up for it, and keeps no league pick, so a TV that follows a real team still follows it afterwards. A TV paired for the demo has no Yahoo sign-in, so a bridge that reads Yahoo asks it to pair again. Without `TOKEN_ENCRYPTION_KEY`, a TV still waiting for its token when the bridge restarts waits until its code runs out, then pairs again with a new one. A second TV waits for Allow on the first, as with Yahoo, and the devices stay in `data/bridge.db` between runs: to pair another with no TV around to answer, start the bridge with `PAIRING_APPROVAL=false`.

## Replay a game day

```sh
npm run replay -- data/recordings/2026-12-13_08-05.jsonl.br --speed 5
npm run replay -- test/fixtures/sundays/2026-12-10.jsonl.br --speed 10    # a real game, to try it now
```

It prints each kickoff, score, new quarter, red-zone trip, halftime and final as it comes up. `--from 16:25` starts at that time on the recorded day, with a summary of the games as they stood then. Stretches where no game is on, like the hours before kickoff, are skipped unless you add `--no-skip`. In code, `Replay` (`src/replay/player.ts`) serves the recorded games through the same `GameFeed` interface as the live ESPN adapter, on a clock that runs at the chosen speed.

A recording is JSON Lines: a header, then one line for each answer that differed from the one before, or for each check that failed. It's brotli-compressed with a 16 MB window and flushed after every entry. Answers a few seconds apart are nearly identical, so that shrinks them about 140 times, and a crash loses at most the entry being written. See `src/replay/recording.ts`.

Yahoo's answers come one line per poll, under the source `yahoo.api`: each answer that changed since it was last recorded, keyed by its path under Yahoo's API (`league/…/scoreboard`, `team/…/roster;week=15/…`). A scoreboard and the rosters read with it share a line, so a replay never shows one without the other. The header names the matchups (`matchups`). Only answers that are the same for every Yahoo account are recorded, so devices signed in to different accounts can share one recording. `npm run replay` prints each matchup's score as it changes.

## Layout

| Path | What it does |
|---|---|
| `src/index.ts` | Entry point: reads config, opens SQLite, starts the HTTP and WebSocket server, with ESPN's scoreboard or a replay (`--replay`) for the games, and the demo league (`--demo-league`) in place of Yahoo |
| `src/live/` | The live hub: each device's snapshot, then the games and matchup as they change; polls Yahoo and the feed while devices are connected |
| `src/app.ts` | Fastify app: routes, logging rules and the `/ws` upgrade |
| `src/config.ts` | Environment variables, checked with zod. Mirrors `.env.example`; a test keeps the two in step |
| `src/db/` | SQLite connection and append-only migrations |
| `src/ws/` | WebSocket upgrade and the token check (device tokens, and pairing tokens while a TV pairs), and the messages sent |
| `src/pairing/` | Pairing: `POST /pair`, the phone's pages, the Yahoo callback, and the TVs waiting on each pairing |
| `src/yahoo/` | Yahoo sign-in (`oauth.ts`); each device's tokens, sealed and renewed (`tokens.ts`); the Fantasy API client (`api.ts`) and a reader for Yahoo's JSON (`json.ts`); leagues and their scoring (`leagues.ts`); the week's matchup and rosters (`matchup.ts`); the reads put together, read only (`reader.ts`); and whether `.env` has what Yahoo needs (`setup.ts`) |
| `src/calc/` | The matchup the TV shows: projected finals, what you need, win chance and its history (HANDOFF 4.6) |
| `src/match/` | Each player's game this week, by NFL team |
| `src/projections/` | Where player projections plug in. None yet, so the matchup works from Yahoo's team projections (HANDOFF §10, question 7) |
| `src/device-routes.ts` | `GET /leagues` and `PUT /device/settings`, for paired devices |
| `src/device-settings.ts` | What each device follows: its league, team and sources, the sources sealed |
| `src/devices.ts` | Paired devices and their token check |
| `src/secrets.ts` | Random tokens, their hashes, and sealing with `TOKEN_ENCRYPTION_KEY` |
| `src/feed/` | The `Game` model from docs/bridge-api.md, the `GameFeed` interface, and the ESPN scoreboard adapter |
| `src/replay/` | Recording format, the game-day recorders (ESPN's scoreboard in `recorder.ts`, Yahoo in `yahoo-recorder.ts`), and replay on a virtual clock, with the recorded Yahoo answers served in place of Yahoo (`yahoo-answers.ts`), or a made-up league played out over the recording (`demo-league.ts`) |
| `src/setup/` | What `npm run check` looks at (`check.ts`), and the league picking behind `npm run follow` (`follow.ts`) |
| `src/cli/` | `npm run record`, `npm run replay`, `npm run pair`, `npm run follow` and `npm run check` |
| `test/` | Vitest tests. `test/fixtures/` holds scrubbed real-world samples |

Later phases add `src/{epg,match,calc,chat,push}/`, one module per change.

# Fantasy Bridge: models and protocol (v1)

All times are ISO-8601 UTC. All points are numbers with one decimal place. IDs are strings. The bridge is the only writer; clients send intents.

## HTTP

| Method & path | Who | Purpose |
|---|---|---|
| `GET /health` | anyone | `{ok, version, games:{feed, updatedAt}}`. `ok` is the database only; 503 when it fails. `games.feed` is `off` (a replay pushes games), `idle` (not polled yet: it polls only while a device is connected), `ok`, `failing` (the last poll failed) or `stale` (TVs were told scores may be behind, see `feed`). `updatedAt` is when ESPN last answered, or null. `npm run check` reports a failing feed. `sports`, on a bridge serving the [Sports tab](#sports-tab), is each league's scoreboard: `pushed` (the NFL, from the game feed, or a replay's), `idle` (not read yet), `ok`, `failing` or `stale`. |
| `GET /vod/extras?kind=movie\|tv&title=Heat&year=1995` | device token | A movie's or show's page extras from TMDB: `{found:true, kind, tmdbId, title, year?, rating?, votes?, certification?, tagline?, trailer?: {youtubeKey, name}, scores?: [{source, value, votes?}]}`, or `{found:false}` when TMDB has no such title. `rating` is TMDB's audience score out of 10 (left out under 5 votes); `certification` is the US rating ("PG-13", "TV-MA"); `trailer` is an official YouTube trailer, or a teaser when there is none. `scores` come from MDBList by TMDB id when the bridge has `MDBLIST_API_KEY`, in this order and only those there are: `rottenTomatoes` and `rottenTomatoesAudience` (percentages), `imdb` (out of 10), `metacritic` (out of 100); left out when MDBList can't be read, and a TV skips a `source` it doesn't know. The bridge holds the TMDB read token (`TMDB_READ_TOKEN`), never the TV. Kept 24 hours (a miss 1 hour, a failure 2 minutes). 401 `unauthorized` unpaired, 404 `not_found` without `TMDB_READ_TOKEN`, 400 `bad_request`, 502 `tmdb_unavailable`. |
| `GET /vod/spanish?kind=movie\|tv[&genre=reality]` | device token | The most popular Spanish-language movies or shows on TMDB (discover, original language `es`; for `tv` the Colombian ones, origin country CO, first): `{kind, titles: [{title, original, year?, colombian?}]}`, most popular first, up to about 100. `genre=reality` (with `kind=tv` only) lists reality and competition shows instead: Colombian, then Mexican, then the rest. The TV matches them by name against the provider's library. Kept 12 hours. 401 `unauthorized` unpaired, 404 `not_found` without `TMDB_READ_TOKEN`, 400 `bad_request`, 502 `tmdb_unavailable`. |
| `GET /vod/themes[?language=es]` | device token | The themed collections under the Shield's search bar (box office, the Oscars, on Netflix, spies, anime…): `{titles: [{kind: "movie"\|"tv", title, original?, year?, backdrop?}], collections: [{id, title, tint, justWatch?, titles: number[]}]}`. `titles` has every title once, the best known first; a collection's `titles` are places in that list, in the collection's order, at most 240. `backdrop` is the path of a wide picture (`https://image.tmdb.org/t/p/w780` + it), and `tint` a color to wash it in. The TV matches them by name and year against its sources' libraries and shows the collections it has enough of. `language=es` names titles as in Latin America, for a Spanish library. `justWatch`: the list comes from JustWatch, who must be named beside it. From TMDB (`src/vod/theme-list.ts`), a few hundred requests, so the first read after the bridge starts can take 15 seconds or more; kept 12 hours, and the old answer is sent while it's read again. `npm run themes` prints them. 401 `unauthorized` unpaired, 404 `not_found` without `TMDB_READ_TOKEN`, 400 `bad_request`, 502 `tmdb_unavailable`. |
| `GET /vod/collections` | device token | Movie series, best known first: `{building, collections: [{id, name, overview?, poster?, backdrop?, parts: [{title, names?, date?, poster?}]}]}`. `parts` are in release order; `names` are other names for a movie (original, US, UK, Spanish), and one without `date` has no release date yet. They're TMDB's collections, without "Collection" in the name, found through its 3,000 most voted-for movies, plus the Marvel Cinematic Universe and DC Extended Universe by keyword. The TV matches them by name and year against the provider's library. The first call starts the list, about 4,000 TMDB reads over a few minutes, and `building: true` means there's more soon: ask again in 20 seconds. Kept a week in `DATA_DIR/movie-collections.json`, and the old list is served while a new one is made. 401 `unauthorized` unpaired, 404 `not_found` without `TMDB_READ_TOKEN` (or on an older bridge), 502 `tmdb_unavailable`. |
| `POST /vod/ask` | device token | Movies and shows that fit a request in plain words: `{text}` (3 to 300 characters) → `{titles: [{kind: "movie"\|"tv", title, original, year?}]}`, best fits first, up to 30, or none. They come from Claude (`ANTHROPIC_API_KEY`, the owner's key, which the TV never sees); only `text` is sent to it. The TV matches them by name against the provider's library, so it shows only what's there. Can take half a minute. Billed per new request: the same words are kept 24 hours, and 100 requests a day go out at most. 401 `unauthorized` unpaired, 404 `no_ai_key` without the key (404 `not_found` on an older bridge), 400 `bad_request`, 429 `ask_limit`, 503 `ai_busy`, 502 `ai_key_refused`, `ai_no_credit` or `ai_unavailable`. |
| `GET /sports` | none (channels for a paired device) | `{leagues: SportsLeague[]}`: every league of the [Sports tab](#sports-tab), the NFL first, as the `sports` messages carry them. Scores are ESPN's public scoreboards, so a TV that isn't paired yet gets them, with every `matches` empty; a paired device's token gets each league's channels too. `?leagues=nba,mlb` answers those leagues and the NFL only, and has the bridge read any of them that `SPORTS_LEAGUES` leaves out (unknown ids are ignored). Reads the leagues not read lately first (a few seconds at most). 404 `not_found` on a bridge without the Sports tab. |
| `GET /sports/feed?about=colombia\|rios` | none | Spanish headlines and clips for the Colombia page, newest first, at most 20 (6 of them videos), none older than 45 days: `{about, items: [{kind: "news"\|"video", title, source, url, at, image?, summary?, videoId?}]}`. From Google News, El Tiempo, Semana and AS Colombia, and the YouTube channels of the Colombian federation, Gol Caracol and Al Ittihad (its match highlights). Each feed is read when asked and kept 15 minutes. All its text is other people's: show it as plain text. 400 `bad_request`, 404 `not_found` on a replay, 502 `news_unavailable`. |
| `GET /sports/teams[?league=col.1]` | none | What the TV's banner team picker offers: `{leagues: [{id, name}], league?, teams: [{id, name, logo?}]}`. `teams` is empty without a `league`; `national` gathers national teams from the World Cup, Copa América and South American qualifying. From ESPN, kept a day. 400 `bad_request`, 404 `not_found` on a replay, 502 `espn_unavailable`. |
| `GET /sports/team?team=Colombia&kind=national\|club\|league[&id=208]` | none (channels for a paired device) | One team's games, for the Colombia page's banners: `{team, kind, games: SportsGame[], recent?: SportsGame, matches: ChannelMatch[], updatedAt}`. `games` are on now, then coming up (at most 4, soonest first); `recent` is the latest game that finished in the last two days; `matches` are channels for those games, as in `GET /sports` (empty for an unpaired TV). Read from ESPN's public soccer scoreboards, a calendar month per request (ESPN refuses a date range), from two days ago to 75 days ahead: a `national` team in the World Cup, its qualifying, Copa América, friendlies and the Gold Cup (matched by exact name, so "Colombia" isn't "Colombia U20"); a `club` in the Liga BetPlay, Copa Colombia, Saudi Pro League, Saudi King's Cup, AFC Champions League, Primeira Liga, Taça de Portugal, Champions and Europa Leagues, Brasileirão, Libertadores, Copa Sudamericana, MLS, Premier League, La Liga, Serie A, Bundesliga, Ligue 1 and Liga MX (matched by part of the name). `id` is ESPN's for the team, and is matched instead of the name when given. `kind=league` takes a competition's path as `team` (`col.1`) and lists all its games. Each game's `id` is `<competition>:<ESPN id>`, its `league` is always `epl`, and its `note` names the competition. Kept 15 minutes, a minute while a game is on. 400 `bad_request`, 404 `not_found` on a replay, 502 `espn_unavailable` when none of the competitions answered. |
| `POST /pair` | TV | Start pairing → `{code, url, expiresAt, pairingToken}`. Show `url` as a QR code, with `code`. Then open `/ws` with the pairing token to hear how it goes ([Pairing](#pairing)). `url` is under PUBLIC_URL, or without it (only in the [demo league](#replays-demo-league)) under the address the TV asked at. 503 `pairing_unavailable` until the bridge's .env has the Yahoo settings, unless it's replaying with the demo league; 403 `pairing_locked` while the bridge's .env has `PAIRING_LOCKED=true` (devices already paired go on working, and one of them that sends its device token as a Bearer token here may still pair again); a pairing a paired device starts this way is never held for a yes ([Pairing](#pairing), step 4); 429 `rate_limited` while 20 pairings are open. |
| `POST /pair/requests/:id` | device | A paired TV's answer to "Let this device pair?": body `{allow: boolean}`, `id` from `pair.requests`. Yes: the waiting device gets `paired`. No: it gets the error `pairing_denied`, and the bridge forgets it with its Yahoo sign-in. Answers `{ok: true}`, then every asking TV gets `pair.requests` again. 400 `bad_request` without `allow`; 404 `not_found` when it was answered already or its code ran out. |
| `GET /pair` | phone | A page to type the code instead of scanning it. Goes on to `GET /pair/:code`. |
| `GET /pair/:code` | phone | Redirects to Yahoo OAuth. Takes the code in any case, with or without a dash. A page says so when the code is unknown, expired or used. In the [demo league](#replays-demo-league), pairs the TV itself, with no sign-in, and a page says so. |
| `GET /oauth/yahoo/callback` | Yahoo | Stores tokens, completes pairing, notifies the TV over the WebSocket. When the bridge reads Sleeper or ESPN, the page also offers the [Sleeper and ESPN steps](#pairing). |
| `POST /pair/sleeper` | phone | The Sleeper step's form (`application/x-www-form-urlencoded`: `ticket`, `username`). Sets the just-paired device's Sleeper username as `PUT /device/sleeper` does, and answers with a page: saved, or the form again with why not. 410 for a missing, used or expired ticket. |
| `POST /pair/espn` | phone | The ESPN step's form (`application/x-www-form-urlencoded`: `ticket`, `league`, `team` once picked, and optionally `espn_s2` + `swid` for a private league). Cookies sent with the league are checked and kept for the device as `PUT /device/espn/cookies` does, before the league is read; they're never put back into a page. Without `team`, finds the league (ESPN's ID or a link, as `GET /device/espn/teams` takes) and answers with a page listing its teams to pick from. With `team`, adds the league with that team for the just-paired device, as `PUT /device/espn` does, and answers with the page again, saying so. Errors show on the page (400) with ESPN's reason; 410 for a missing or expired ticket. |
| `GET /leagues` | paired device | `[{leagueId, name, season, scoring, myTeamId}]`: this season's leagues in which the device's Yahoo account, and its Sleeper username (its own from `PUT /device/sleeper`, else the bridge's `SLEEPER_USERNAME`), has a team, as owner or co-owner. Yahoo keys look like `470.l.10001` / `470.l.10001.t.3`; Sleeper keys look like `sleeper:<leagueId>` / `sleeper:<leagueId>.r.<rosterId>`; ESPN keys look like `espn:<leagueId>` / `espn:<leagueId>.t.<teamId>`, for the public ESPN leagues the device added (`PUT /device/espn`); `scoring` reads like `"½-PPR Superflex"`. Read from Yahoo at most every 10 minutes. In the [demo league](#replays-demo-league), that league alone, `0.l.1`, with `myTeamId` `0.l.1.t.1`. If one site fails (Sleeper out, say), the others' leagues are still listed, and an ESPN league ESPN won't show is left out while the device's other ESPN leagues are listed. The request fails only when no site lists any league, when Yahoo signed the device out (403 `yahoo_reauth_required`), or when an added ESPN league went private and no ESPN league answers. |
| `PUT /device/settings` | paired device | `{leagueId, teamId, sources?:[Source], teams?:[{leagueId, teamId}]}` → 204. `leagueId` and `teamId` are the **active team** ([Multiple teams](#multiple-teams)). Accepts Yahoo (`470.l.10001` / `470.l.10001.t.3`) and Sleeper (`sleeper:<id>` / `sleeper:<id>.r.<rosterId>`) keys from `GET /leagues`. Leave `sources` out to keep the ones stored. Leave `teams` out to keep the followed teams, with the active one added if it's new (400 `too_many_teams` when that would make 9); give it (1 to 8 teams, the active one among them) to replace them. The bridge keeps sources sealed, since their links can hold a login. In the [demo league](#replays-demo-league), 204 for the demo league, but nothing is kept. |
| `GET /device/sleeper` | paired device | `{username, source}`: the Sleeper username the device's Sleeper leagues come from. `source` is `device` (set with PUT), `bridge` (`SLEEPER_USERNAME` from `.env`) or `none` (`username: null`). |
| `PUT /device/sleeper` | paired device | `{username}` → 200 `{username, source: "device"}`, with the username as Sleeper spells it. Sleeper needs no sign-in, so nothing secret is kept. 400 `bad_request` for a malformed name, 400 `unknown_user` when Sleeper has no such user, 503 `sleeper_unavailable` when Sleeper can't be reached. The device's live data follows the new leagues at once. |
| `DELETE /device/sleeper` | paired device | → 204. Forgets the device's own username, so it goes back to `SLEEPER_USERNAME`. |
| `GET /device/espn` | paired device | `{leagues: [{leagueId, teamId, name, teamName, problem?}], max}`: the ESPN leagues the device added (up to `max`, 8), with its team in each. `name` and `teamName` are user-written and `null` when ESPN won't show the league now; `problem` then says why (`espn_private`, `espn_denied`, `unknown_league`, `espn_unavailable`, `espn_error`). |
| `GET /device/espn/teams?league=` | paired device | `league` is ESPN's league ID or a link with `leagueId=` in it (`fantasy.espn.com/football/league?leagueId=123456`). → `{leagueId, name, season, teams: [{teamId, team, name, owner, mine}]}`, to pick the device's team from (`owner` is the main manager's ESPN display name, or `null`; `mine` is true for teams the device's ESPN sign-in manages, known only with cookies). Read with the device's ESPN cookies when it has them. 403 `espn_private` for a private league read without cookies, 403 `espn_denied` when ESPN turned the cookies down (expired, or that account isn't in the league), 404 `unknown_league`, 503 `espn_unavailable` (with `Retry-After`), 502 `espn_error`. |
| `PUT /device/espn` | paired device | `{league, team}` (`team` is ESPN's team number from the list above) → 200, the `GET /device/espn` body. Adds the league, or changes the team in one already added. Same errors as `/device/espn/teams`, plus 400 `unknown_team` and 409 `too_many_leagues`. Public ESPN leagues need no sign-in; a private one needs the device's ESPN cookies first (`PUT /device/espn/cookies`, or the bridge's `ESPN_S2`/`ESPN_SWID`). The device's live data follows at once. |
| `DELETE /device/espn/:league` | paired device | → 204. `:league` is ESPN's ID or `espn:<id>`. |
| `GET /device/espn/cookies` | paired device | `{set, source, updatedAt}`: whose ESPN sign-in the device's ESPN reads carry, for private leagues. `source` is `device` (set with PUT; `updatedAt` says when), `bridge` (`ESPN_S2`/`ESPN_SWID` from `.env`) or `none`. Never the values. |
| `PUT /device/espn/cookies` | paired device | `{espnS2, swid}`: the `espn_s2` and `SWID` cookies from a browser signed in to espn.com (`SWID` with or without braces). → 200, the `GET` body. Kept sealed with `TOKEN_ENCRYPTION_KEY`, sent only to ESPN's API in the Cookie header of this device's reads, never logged or sent back. 400 `bad_request` names the field, never the value. The device's live data reads again at once. |
| `DELETE /device/espn/cookies` | paired device | → 204. Forgets the device's own cookies; its reads go back to the bridge's, if `.env` has them. |
| `GET /device/teams` | paired device | `{active, max:8, teams:[{teamKey, leagueId, teamId}]}`: the teams the device follows, in the order it added them, and the active one's `teamKey` (null before it picked one). Not in the demo league (503). |
| `POST /device/teams` | paired device | `{leagueId, teamId}` → 201 with the same body as `GET /device/teams` (200 when it already followed that team). The device's first team becomes its active one; after that, the active team stays (switch with `team.select`). 400 `too_many_teams` past 8, `unknown_league` or `unknown_team` as for `PUT /device/settings`. The device's sockets get a new snapshot. |
| `DELETE /device/teams/:teamKey` | paired device | → 204. Stops following that team; when it was the active one, the first team left takes over. 400 `last_team` for the only one, 404 `unknown_team` for one it doesn't follow. The device's sockets get a new snapshot. |
| `GET /device/preferences` | paired device | `?profileId=shield-tv` → `{profileId, preferences, updatedAt}` (or 404). Reads non-secret TV UI preferences synced by a paired device, independent of `ADMIN_TOKEN`. |
| `PUT /device/preferences` | paired device | `?profileId=shield-tv` with non-secret TV UI preferences (`nflTeamTheme`, `layout`, `leagueTheme`, `islandSpot`, `toastSpot`, `swearFilter`, `autoFollow`, `spoilerShield`) → `{profileId, preferences, updatedAt}`. |
| `POST /device/push-token` | paired iOS companion | `{pushToken}` (hex APNs ActivityKit push-to-update token) → 204. Registers the device for Live Activity score pushes via APNs HTTP/2 (`bridge/src/push/apns.ts`). |
| `DELETE /device/push-token` | paired iOS companion | Clears the stored APNs Live Activity push token → 204. |
| `GET /api/league/standings` | Paired device, or commissioner (`x-commissioner-pin`) | `?leagueId=...` → `{leagueId, leagueName, week, playoffTeams, isDemo, standings, matchups}`. Without `leagueId`, the device's followed league. A device reads Yahoo with its own sign-in; the commissioner with the TV that followed the league most recently. 401 for anyone else, 404 with no league, 502 when Yahoo or Sleeper fails. Demo standings (`isDemo: true`) only in demo mode, never in place of real ones. |
| `GET /api/league/money` | Paired device | `?leagueId=...` (else the device's followed league) → league money worked out from the league's rules: `{leagueId, leagueName, week, isDemo, rules, teamCount, fees, payouts, survivor, weeklyHigh, transactions, earned}`. `survivor` = `{status: notStarted|running|decided|ended, startWeek, endWeek, pot, rounds: [{week, final, eliminated?, lowest?, remaining}], alive: [{teamId, teamName, seasonPoints, thisWeek}], winner?}`; `weeklyHigh` = `{pay, weeks: [{week, final, winners: [{teamId, teamName, points}], each}]}`; `transactions` = `{count, fee, pot, splitPot, eachLeader, overflow, recordLeader?, pointsLeader?}`. Yahoo only (501 `money_unsupported` otherwise; demo league in demo mode). Scores and pickups are read from Yahoo on every request and never kept (Yahoo API terms); a request costs about one call per week played plus the pickups. 401 unpaired, 404 no league, 502 `money_unavailable`. |
| `PUT /api/league/money/rules` | Paired device | Body: any of `leagueFee, survivorFee, survivorStartWeek, survivorEndWeek, regularSeasonWeeks, transactionFee, transactionCap, weeklyHighPay, payout1, payout2, payout3` (numbers; weeks are whole numbers; other keys 400). Saved per league in `league_rules` (migration 15), merged over the defaults (David's league's 2026 commish notes: $350 fee, $50 survivor from week 3 to 14, $5 pickups with a $2,000 cap, $100 weekly high, $1,125/$725/$300). → `{leagueId, rules}`. |
| `GET /commissioner` | browser | Commissioner's Room web UI for publishing bulletins, pinning, auto-drafting Power Rankings, and creating/voting on polls. |
| `GET /api/commissioner/posts` | Paired device, signed-in leaguemate (chat cookie) or commissioner (`x-commissioner-pin`) | `?leagueId=...&limit=30` → `{posts, pinRequired}`. 401 for anyone else. |
| `POST /api/commissioner/posts` | Commissioner (`x-commissioner-pin`). With no `COMMISSIONER_PIN` set, this and the other commissioner-only calls answer 403 `commissioner_disabled` | Creates a bulletin (`{title, body, category?, pinned?, author?, leagueId?, broadcast?}`). |
| `PATCH /api/commissioner/posts/:id` | Commissioner | `{pinned}` → `{ok: true}`. |
| `DELETE /api/commissioner/posts/:id` | Commissioner | Deletes a bulletin → `{ok: true}`. |
| `GET /api/commissioner/polls` | Paired device, signed-in leaguemate (chat cookie) or commissioner (`x-commissioner-pin`) | `?leagueId=...` → `{polls}`. |
| `POST /api/commissioner/polls` | Commissioner | `{question, options, leagueId?}` → 201 `{poll}`. |
| `POST /api/commissioner/polls/:id/vote` | Paired device, signed-in leaguemate (chat cookie) or commissioner (`x-commissioner-pin`) | `{optionIdx}` → `{poll}`. One vote per caller (device, leaguemate or commissioner), changed by voting again; a `voterId` in the body is ignored. |
| `DELETE /api/commissioner/polls/:id` | Commissioner | Deletes a poll → `{ok: true}`. |
| `GET /api/commissioner/bets` | Paired device, signed-in leaguemate (chat cookie) or commissioner (`x-commissioner-pin`) | `?leagueId=...` → `{bets}` (friendly league side bets). |
| `POST /api/commissioner/bets` | Paired device, signed-in leaguemate (chat cookie) or commissioner (`x-commissioner-pin`) | `{title, stakes?, proposer?, opponent?, leagueId?, broadcast?}` → 201 `{bet}`. |
| `PATCH /api/commissioner/bets/:id` | Paired device, signed-in leaguemate (chat cookie) or commissioner (`x-commissioner-pin`) | `{status?: 'open'|'accepted'|'settled', opponent?, winner?}` → `{bet}` (broadcasts settled winners to chat). |
| `DELETE /api/commissioner/bets/:id` | Commissioner | Deletes a side bet → `{ok: true}`. |
| `GET /admin` | browser | Cloud Management Admin Console UI. |
| `GET /api/admin/overview` | Admin (`x-admin-token` or `Authorization: Bearer <ADMIN_TOKEN>`). With no `ADMIN_TOKEN` set, every `/api/admin/*` call answers 403 `admin_disabled` | Bridge health, uptime, integration status, exact table counts, paired devices, and saved backup profiles. |
| `DELETE /api/admin/devices/:id` | Admin | Revokes a paired device and immediately disconnects any open WebSocket for it → `{ok: true}`. |
| `GET /api/admin/backups/:profileId` | Admin | Reads a saved UI preference backup profile by ID. |
| `PUT /api/admin/backups/:profileId` | Admin | Writes a saved UI preference backup profile by ID. |
| `POST /webhooks/groupme` | GroupMe | Optional incoming GroupMe webhook. Off (403 `webhook_disabled`) unless `GROUPME_WEBHOOK_SECRET` is set; then the secret must come as `?secret=` or `x-groupme-secret`, or it answers 403 `forbidden`. Without a secret, use polling (`GROUPME_GROUP_ID` + `GROUPME_ACCESS_TOKEN`). |
| `GET /chat` | browser | Mobile companion web page. Leaguemates sign in via Yahoo (`GET /chat/login`) and get Trash Talk only (no TV Remote). Paired TV owners can connect with a device token to access both Trash Talk and TV Remote. |
| `GET /chat/login` | browser | Redirects a leaguemate to Yahoo OAuth (sharing `/oauth/yahoo/callback`) to verify league membership and issue a signed `HttpOnly` `couchside_chat` session cookie (signed with `SESSION_SECRET`). |
| `GET /chat/session` | browser | Returns `{authenticated: true, role: 'member', leagueId, teamId, teamName}` when a valid `couchside_chat` cookie is present, or `{authenticated: false}`. |
| `POST /chat/logout` | browser | Clears the `couchside_chat` session cookie → 204. |
| `GET /ws` | TV, iPhone, chat page | WebSocket upgrade. Auth: `Authorization: Bearer <deviceToken>` (or pairing token while pairing), a signed `couchside_chat` cookie (chat & presence only — `remote.command` and `match.override` return `forbidden`), or `?token=<deviceToken>` for the owner TV Remote web tab. Anything else gets a plain 401. |

**Commissioner PIN guesses:** each address gets 5 wrong PINs per 15 minutes, counted across the Commissioner's Room and standings. After that, every PIN from that address, the right one included, answers 429 `too_many_pin_attempts` with `Retry-After` until the window passes. Paired devices and signed-in leaguemates aren't affected. Behind a proxy that hides addresses (`tailscale serve`), everyone shares the limit.

## Pairing

1. The TV calls `POST /pair`. It shows `url` as a QR code, with `code` and `<bridge>/pair` beside it for typing the code instead. The code is 8 letters and digits, with no 0, O, 1, I or L, and works for 10 minutes.
2. The TV opens `/ws` with `Authorization: Bearer <pairingToken>`. On this socket it hears `paired`, `pair.waiting` (the phone finished and a paired TV still has to say yes; nothing to do but keep waiting), or an `error`: `pairing_denied` when a paired TV said no, and the socket closes; `pairing_failed` when the phone's sign-in didn't finish (the code still works, so the TV keeps showing it), or `pairing_expired` when the 10 minutes are up, and the socket closes.
3. The phone opens `url`, signs in to Yahoo and comes back to the callback. The bridge keeps the Yahoo tokens, encrypted, against a new device. When the bridge reads Sleeper, the page then offers an optional Sleeper username for the new device (`POST /pair/sleeper`). The form carries a random ticket that sets that one device's username, once, for 15 minutes. Tickets are kept only in memory and never logged. The TV can set or change the username later from its Teams menu or Fantasy settings (`PUT /device/sleeper`). When the bridge reads ESPN, the page also offers an optional ESPN league (`POST /pair/espn`): type its ID or paste its link, then pick the team. For a private league, a "Private league?" section takes the `espn_s2` and `SWID` cookies, with how to copy them from a desktop browser; with them, the device's own team is picked already. The same ticket adds up to 8 leagues within those 15 minutes. The TV's Teams menu (ESPN league…) adds, changes or removes them later (`/device/espn`).
4. When a paired device can ask (it sent `hello` with `approvals: true`, and was last seen within 30 days), the new device waits for a yes: the phone's page says to pick Allow on a paired TV and shows the code, the pairing socket gets `pair.waiting`, and every asking TV gets `pair.requests`. One of them answers with `POST /pair/requests/:id`. No answer before the code runs out means no. Nobody is asked when no device can ask (the first TV), when a paired device started the pairing (`POST /pair` with its device token), or when the bridge's .env has `PAIRING_APPROVAL=false`.
5. The bridge sends `paired {deviceToken}` and closes the pairing socket. A TV that wasn't connected at that moment gets `paired` as soon as it connects with the pairing token, until the 10 minutes are up.
6. The TV keeps the device token in its secure storage and connects to `/ws` with it from then on. That first connection, or the first request with the token, finishes the pairing, and the pairing token stops working. A device that never uses its token is dropped when the code expires.

The bridge keeps device tokens and pairing tokens only as SHA-256 hashes, and Yahoo tokens sealed with AES-256-GCM under `TOKEN_ENCRYPTION_KEY`. Access tokens are renewed a minute before they run out. When Yahoo takes a sign-in back, as when the person changes their Yahoo password, the device has to pair again.

### Replay's demo league

A bridge replaying a recording with `--demo-league` (bridge/README.md) plays a made-up league out over it, with no Yahoo account, and needs nothing in .env. In step 3 the phone only opens `url`: that pairs the TV, with no sign-in, and the page says so. Steps 4 and 5 are as above. The device it makes has no Yahoo sign-in, so a bridge that reads Yahoo answers it with `yahoo_reauth_required`: pair again. Without PUBLIC_URL, `url` is under the address the TV reached the bridge at, such as `http://192.168.1.20:8787/pair/…`, which a phone on the same network can open.

Every device follows the league's one matchup, `{leagueId:'0.l.1', teamId:'0.l.1.t.1'}`: `Couch Potatoes` against `Taco <Tuesday> & Co`, made-up players dealt to the recorded day's NFL teams, whose points move with those games. Keys under game key 0, which is no Yahoo season, can't be a real league's. Nothing is read from Yahoo or written there, even when .env is set up, and `PUT /device/settings` keeps nothing, so a device's real pick stays as it was.

## Requests from a paired device

Send `Authorization: Bearer <deviceToken>`. Answers are JSON, never cached. A request that fails answers `{error, message}`:

| Status | `error` | What the TV does |
|---|---|---|
| 401 | `unauthorized` | Pair. |
| 403 | `yahoo_reauth_required` | Yahoo took the sign-in back, as when the person changed their Yahoo password: pair again. |
| 503 | `yahoo_unavailable` | Yahoo isn't set up on the bridge, can't be reached, or asked the bridge to slow down. Try again, after `Retry-After` seconds when it's given. |
| 502 | `yahoo_error` | Yahoo refused, or answered in a way the bridge doesn't read. Show the message. |
| 400 | `bad_request`, `unknown_league`, `unknown_team`, `too_many_teams`, `last_team` | `PUT /device/settings` and `/device/teams` only. The message names the field that's wrong, never its value. |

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
  line?: string;      // before kickoff only: "KC -2.5" (favorite and spread), from ESPN's odds
  overUnder?: number; // before kickoff only: 46.5
};
type TeamRef = { abbr: string; name: string };

type ChannelMatch = {
  gameId: string; sourceId: string; channelId: string; channelNumber?: number;
  channelName: string; confidence: number; isManual: boolean; quality?: 'uhd' | 'hd' | 'sd';
};

type FantasyPlayer = {
  id: string; name: string; pos: string; slot: string; // slot: QB, RB, WR, TE, FLEX, SF, K, DEF, BN, IR
  nflTeam: string; gameId?: string;  // gameId: the player's game, when the feed has the week
  points: number;
  projected: number | null;          // null until player projections come from a source (below)
  remaining: number | null;          // HANDOFF 4.6; null likewise
  line?: string;                     // "7 rec · 112 yd · 1 TD"; not filled in yet
  injuryStatus?: string;             // "O", "D", "Q", "IR", "PUP", "SUSP", etc. for starter-out alerts: the more serious of the league's own status and Sleeper's public one, which comes with its projections (read every 10 minutes while a device is connected; none while replaying)
  pid?: string;                      // HANDOFF 4.11: the same player's ID in every league (Sleeper's player ID, from the bridge's crosswalk); match a player on two followed teams by it. Missing until the bridge has read Sleeper's player list, while replaying, or when no player fits: match by name and NFL team then
  state: 'pre' | 'live' | 'redzone' | 'final' | 'bye'; // redzone: the player's team driving inside the 20, never a DEF
};

type Matchup = {
  week: number; status: 'pre' | 'live' | 'final'; isPlayoffs: boolean;
  leagueName: string; scoring: string; // "½-PPR Superflex"
  me:  { teamId: string; teamName: string; points: number; projectedFinal: number; roster: FantasyPlayer[] };
  opp: { teamId: string; teamName: string; points: number; projectedFinal: number; roster: FantasyPlayer[] };
  winChance: number;                 // 0..100, whole
  need: number; myRemaining: number; // see HANDOFF 4.6
  playerProjections: boolean;        // false: the numbers come from Yahoo's team projections
  countingOn: string[]; rootAgainst: string[]; // player ids, top 4; empty without player projections
  winHistory: { at: string; value: number; reason: string }[]; // reason: "Stone +6.5"
};
```

Rosters come in Yahoo's order: starters by slot, then the bench and IR. Team, league and player names are user-written or Yahoo's: escape them wherever they're shown.

**Where the numbers come from.** Yahoo's API projects each team's week but no player's (HANDOFF §10, question 7). Its team projection is the pregame one, the sum of the starters' projections, and it doesn't move during games. So, until a source of player projections is added (`bridge/src/projections/`):
- `projectedFinal` is Yahoo's live projected final when Yahoo sends one. Otherwise the bridge splits the pregame projection among the starters by position and applies HANDOFF 4.6 to each share: whole before kickoff, nothing once the game is over, and in between what's left of it times the share of the game still to play. Once a side has no game left, its points.
- `winChance` is Yahoo's win probability, which Yahoo updates as games go on, or HANDOFF 4.6's formula when Yahoo gives none. Once nobody has a game left, 100, 0 or 50 by the score.
- `need = max(0, opp.projectedFinal − me.points)` and `myRemaining = max(0, me.projectedFinal − me.points)`.
- `projected`, `remaining`, `countingOn` and `rootAgainst` stay empty, and `playerProjections` is false.

With player projections for every starter still to play, everything follows HANDOFF 4.6 player by player, and `playerProjections` is true.

The player projections come from Sleeper's weekly projections (`bridge/src/projections/sleeper.ts`). In a Sleeper league each player's projected stats are scored by that league's own `scoring_settings` (6-point passing TDs, TE premium, bonuses…), which matches what Sleeper's app shows to within a tenth of a point. Yahoo leagues use Sleeper's preset totals for the league's points per reception.

```ts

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
  gameId?: string; // the NFL game it's about: a thread inside the league's chat, still league-only
  reactions: Record<string, number>;
};

type Presence = { userId: string; name: string; teamName: string; gameId?: string; channelLabel?: string; delaySec?: number; device: 'tv' | 'phone' | 'web' };
```

## Sports tab

The Shield's Sports tab shows every game today in the leagues the bridge serves: the NFL, from the same game feed as everything else (or a replay), and `SPORTS_LEAGUES` from `.env` (default `nba,nhl,ncaaf,epl,mls`; any of `nba`, `nhl`, `mlb`, `ncaaf`, `ncaab`, `epl`, `mls`, `ucl`, or `none`), from ESPN's public scoreboards. Not ESPN fantasy: no sign-in, nothing about anyone's league.

A league is read only while a TV that sent `hello` `{sports:true}` is connected (or for `GET /sports`): every 30 seconds while it has a game on or starting within 15 minutes, every 10 minutes otherwise. While ESPN fails, each wait doubles up to 5 minutes; after 90 seconds of failures with games on, the league's `staleSince` is set and its last games stay. An answer with no games while games are on counts as a failure.

```ts
type SportsLeague = {
  league: 'nfl' | 'nba' | 'nhl' | 'mlb' | 'ncaaf' | 'ncaab' | 'epl' | 'mls' | 'ucl';
  label: string;            // "NBA", "College Football"
  games: SportsGame[];      // ESPN's today, in ESPN's order
  updatedAt: string | null; // when last read or pushed
  staleSince: string | null; // scores may be behind since then: say so
  matches: ChannelMatch[];  // channels for this league's games, best first per game; [] for the NFL (its are in `matches`)
};

type SportsGame = {
  id: string;               // ESPN's event id: unique within a league only
  league: SportsLeague['league'];
  start: string;            // ISO-8601 UTC
  status: 'pre' | 'live' | 'half' | 'final' | 'postponed'; // half: halftime or a soccer break; postponed also covers suspended and canceled
  detail: string;           // ESPN's short status: "4:12 - 3rd", "Halftime", "FT", "3/31 - 10:00 PM EDT"
  period?: number;          // once started
  clock?: string;           // while live
  home: SportsTeam; away: SportsTeam;
  broadcasts: { name: string; market: 'national' | 'home' | 'away' }[]; // as ESPN names the networks ("NBA TV", "FanDuel SN FL")
  neutralSite?: true;
  possession?: 'home' | 'away'; redZone?: boolean; downDistance?: string; // football, while live ("3rd & 7 at KC 18")
  venue?: string;           // "Spectrum Center, Charlotte"
  note?: string;            // what the game is: "Myrtle Beach Bowl"
  leaders?: { team: 'home' | 'away'; label: string; name: string; stat: string }[]; // up to 3 a team: the season's before the start, the game's once ESPN has them
  line?: string; overUnder?: number; // "PHI -1.5" and 214.5, before the start only; shown only when the viewer turns lines on
};

type SportsTeam = { id: string; abbr: string; name: string; displayName: string; location?: string; score: number; rank?: number; record?: string; color?: string; logo?: string; periods?: number[] }; // color: six hex digits; logo: an https link on a.espncdn.com; periods: points in each one so far
```

`venue` to `periods` are for a game's page, and each is left out when ESPN doesn't send it or sends it in a shape the bridge doesn't know (bridge/src/sports/extras.ts). The NFL's games have them too, here only: `game` and `snapshot` messages don't.

NFL games carry the game feed's ids (the `Game` ids), no broadcasts and no ranks; their channels are in `matches`, as always.

Every other league's channels come in its own `matches`, the same `ChannelMatch` as the NFL's, `gameId` being the `SportsGame` id (unique within the league). They come from the same guides, worked out when a league's games, start times or networks change (not for a score) and whenever the guides change. A game that's final or postponed has none, and each game keeps at most 10. A channel is a match three ways (bridge/src/match/sports.ts):

1. A listing on between 30 minutes before the start and the sport's usual length after it (NBA and NHL 3 hours, MLB 4, college football 4½, college basketball and soccer 2½) that names both teams and says the sport somewhere. Scored as the NFL's: +3 both teams in the title (+2 when one is only in the description), +1 the sport's category, +1 a sports group, +1 UHD, −5 pregame, postgame, highlights, replay, classic and the like. Another level of the sport in the title or a category ("College Basketball" for an NBA game, "NFL" for college football) rules it out. A club name everyone shares ("United", "City") doesn't settle which team it is.
2. An event channel named for the game ("NBA 04: Knicks @ Cavaliers 7:00 PM ET"), with the sport in its name or group and any date or time in it agreeing with the start.
3. ESPN's networks for the game, by a channel's name with no country tag or quality words ("US: NHL Network HD" for "NHL Net", "MNMT" for a team's local channel). Streaming services (ESPN+, League Pass, DAZN, Peacock, any "+") are left out. For ABC, CBS, FOX and NBC only a channel named for the network alone, or your `HOME_MARKET`'s station ("FOX 5 New York"), counts. A network channel whose own listing at the start shows something else is skipped. These come after every listing and event match, with confidence 0.35.

A match needs 3, as for the NFL. Confidence for listings and event channels is the score over 6. The NFL's matcher now also turns down programs that say another sport (NHL, NBA, MLB, soccer and the like), so a hockey "Panthers at Jets" isn't taken for football. Live guides keep listings about any Sports tab league besides the NFL's (a day of sports listings, not the whole guide).

**Other days:** `GET /sports/day?date=2026-12-20&leagues=nba,nhl` answers any TV with that day's games, `{date, leagues: SportsLeague[], missing: string[]}`: the NFL and the leagues asked for (without `leagues`, the bridge's own), each like today's. `matches` are filled only for a paired TV and for games still to come, from what the guides already list; the NFL's are in `matches`, as always. `missing` names the leagues ESPN gave nothing for. `date` is within a week of today, else 400. A finished day is kept an hour, one with a game on a minute, any other 10 minutes. 404 on a replay, 502 `espn_unavailable` when no league answered.

**Drives:** `GET /sports/drives?league=nfl&game=<ESPN game id>` (`league` is `nfl` or `ncaaf`) answers any TV, paired or not, with the drives of a football game for the drive chart on its page: `{league, game, live, drives: Drive[], updatedAt}`. `drives` are oldest first; the last is on the field while `live`. A `Drive` is `{id, team, period, clock, start, end, plays, yards, time, result, label, scoring}`: `team` is the abbreviation as in the scoreboard, `start` and `end` are yards from that team's own goal line (0 to 100; a touchdown ends at 100), `clock` is the game clock when it began, `time` how long it took, `result` one of `td`, `fg`, `missed_fg`, `punt`, `turnover`, `downs`, `safety`, `end`, `other` or `active` (the drive on the field), and `label` ESPN's words for it. Read from ESPN's public game summary when asked and kept 15 seconds while the game is on, 10 minutes otherwise (an older answer stands in while ESPN fails). 400 for another sport or a game id that isn't digits, 404 on a replay, 502 `espn_unavailable` when ESPN has no drives yet (a game that hasn't started). The Shield reads it every 20 seconds while the page of a live game is open, and not at all when the viewer hides that game's score.

**Standings:** `GET /sports/standings?league=nba` answers any TV, paired or not, with ESPN's public standings, read when asked and kept 15 minutes (older ones stand in while ESPN fails; `updatedAt` says from when):

```ts
type SportsStandings = {
  league: SportsLeague['league']; label: string; season?: string; // "2026-27"
  groups: { name: string; columns: string[]; rows: { id: string; abbr: string; name: string; cells: string[] }[] }[];
  updatedAt: string;
};
```

Each group is a table to print as it is: `name` is "AFC East" or "Eastern Conference", `columns` are the headings for that sport ("W", "L", "PCT", "GB"…), and every row has a cell for each, "–" when ESPN gave none. Rows come best first. The NFL, NHL and MLB come by division, the NBA and colleges by conference. 400 for a league the tab doesn't have, 404 on a replay, 502 `espn_unavailable` when ESPN has given nothing yet.

`npm run record-sports` records these scoreboards for replay (`npm run dev -- --replay FILE` serves them, on the recording's clock), and `--once` saves each league's answer as a fixture.

## Multiple teams

A device follows up to 8 teams, from any mix of leagues (HANDOFF 4.10). One is **active**: the panel, island, chat and presence show it, and `following`, `matchup` and the Live Activity are about it. Each device has its own active team, kept on the bridge.

A team's **`teamKey`** is its team ID as `GET /leagues` gives it (`myTeamId`), which names its league and provider too: `470.l.10001.t.3` on Yahoo, `sleeper:<leagueId>.r.<rosterId>` on Sleeper. (HANDOFF 4.10 sketched `yahoo:`-prefixed keys; the IDs main already used are unique across providers, so they stayed.)

A client that reads `teamKey` says so with `hello` `{teams:true}`. From then on it gets every followed team's `matchup`, `play` and `error` messages, each with its `teamKey`, and `chat` from every followed league (each `ChatMessage` has its `leagueId`; count the others as unread on the switcher). A client that doesn't say so gets the active team's alone, as before. Either way the `snapshot` lists every followed team in `teams`.

To switch, the TV shows the new team's matchup from what it already has, and sends `team.select`. The bridge answers a client that reads `teamKey` with `team`; any other socket of the device gets a new `snapshot`.

## Karaoke

One room per paired TV, kept in memory only (a bridge restart empties it). Guests open `GET /sing` on their phones (the TV shows it as a QR code), join with the room's 4-digit code, and add songs. Singers take turns: a singer's k-th waiting song goes in round (songs they've sung + k), so whoever just sang waits for everyone else.

TV routes (device token): `GET /karaoke/room` opens or returns the room `{ code, joinUrl, current, queue, singers }`; `POST /karaoke/room/next` ends the current song and starts the next in turn; `POST /karaoke/room/stop`; `POST /karaoke/room/reset` (new code, empty queue); `DELETE /karaoke/room/queue/:id`; `POST /karaoke/room/queue/:id/next` (to the front); `POST /karaoke/room/queue/:id/song { source: 'library'|'youtube', ref }` says which song a typed request meant: the entry, waiting or being sung, keeps its singer and place and plays that song (404 when the entry or the song is gone). Each answers the room. A queue entry is `{ id, singerId, singerName, singerColor, song: { title, artist, source, ref? }, addedAt }`; `source` is `request` (a typed song name) or `library` (`ref` = a songs-folder id); `youtube` comes with the YouTube step and is kept as a `request` until then.

UltraStar note files: a `.txt` whose `#MP3`/`#AUDIO`/`#VIDEO` names a file beside it goes with that file. Any other, anywhere in the songs folder, is paired with the song of its file name beside it, else by artist and title (`src/karaoke/pairing.ts`): order, accents, punctuation, "the"/"and", track numbers, `Artist/Album/03 Title` folders and extras such as "(Remastered 2011)" or "feat. Someone" don't matter; a live, acoustic or remixed version only goes with notes for the same. A loose song with no artist in its name goes by title if one artist's notes have it. Nothing is renamed. A paired song takes the note file's names, and its words come before an `.lrc` the bridge wrote by ear. `npm run notes` lists what went where and which note files fit no song.

Songs folder (TV routes): the bridge reads `KARAOKE_SONGS_DIR` (default `%USERPROFILE%\Music\Karaoke` on Windows) every 10 minutes at most: audio (mp3, m4a, aac, ogg, opus, flac, wav) and video (mp4, mkv, webm, mov) files, names from "Artist - Title" or an UltraStar `.txt` header, a `.lrc` of the same name for timed words. `GET /karaoke/songs?q=` → `{ songs: [{ id, title, artist, kind, lyrics, notes }], total, folder, problem }`: the first 300 by name, with `total` saying how many match (guests get 30); a search takes no notice of accents, capitals or punctuation (`besame` finds "Bésame Mucho", `dont stop` finds "Don't Stop"); `POST /karaoke/songs/rescan`; `GET /karaoke/songs/:id/media` streams the file (Range requests work); `GET /karaoke/songs/:id/lyrics?durationMs=` and `GET /karaoke/lyrics?title=&artist=&durationMs=` answer `{ found: true, source: 'file'|'lrclib', synced, lines: [{ startMs, endMs, text, words? }] }` or `{ found: false }` (502 when LRCLIB doesn't answer). LRCLIB answers are kept in memory a day (misses an hour). `GET /karaoke/songs/:id/notes` → `{ found: true, duet, second?, lines: [{ startMs, endMs, notes: [{ startMs, durMs, pitch, text, kind }] }] }` from the song's UltraStar `.txt` (`pitch` is a MIDI number, 60 = middle C; `kind` normal|golden|freestyle|rap; in a duet file `lines` is the first singer's part (`P1`) and `second` the other's (`P2`), in the same shape, with `P3` lines in both), or `{ found: false }`. A song with no `.txt` whose vocals are split gets notes heard in the voice (`heard: true`), under its timed words. With no `.lrc`, the UltraStar syllables are also the song's timed lyrics. `POST /karaoke/room/queue { singerName, source: 'library', ref }` adds a folder song from the TV. Guests search the folder with `GET /sing/songs?code=&q=` and add with `POST /sing/queue { code, source: 'library', ref }`. On guest routes only a closed room is a 404; a song that's no longer waiting (it started, or the TV took it off) is 409 `song_gone`, so the page keeps the guest in the room. `.lrc` and UltraStar files that aren't UTF-8 are read as Windows-1252. LRCLIB is asked a second time without a name's extras ("(Remastered 2011)", "- Radio Edit", "feat. Someone") when it doesn't know the name as written.

Background videos (TV routes): `GET /karaoke/songs/:id/backdrop` → `{ own, startMs, loops }`. `own` is true when an audio song has a video of its own, in the same folder: the one its UltraStar `#VIDEO` names, else one with the song's file name; the picture is `GET /karaoke/songs/:id/backdrop/media`, and `startMs` (from `#VIDEOGAP`, can be negative) is where in the video the song starts. Otherwise `loops` holds the ids of up to 20 videos in the songs folder's `Backgrounds` folder, shuffled, each at `GET /karaoke/backgrounds/:id/media`. Both media routes take ranges. These videos aren't listed as songs. A song that is itself a video has neither.

Automatic words: when the Python in `KARAOKE_DEMUCS_PYTHON` also has [faster-whisper](https://github.com/SYSTRAN/faster-whisper) (`pip install faster-whisper`), a split song with no `.lrc`, no UltraStar file and no timed lyrics on LRCLIB gets an `.lrc` written from the singer's voice, with word times. It runs on the processor with the `large-v3-turbo` model (`KARAOKE_WHISPER_MODEL` picks another), after the split, never at the same time as one. Such a file starts with `[re:Couchside automatic]`; its lyrics have `source: 'auto'` and its song `auto: true`. While they're being written, `GET /karaoke/songs/:id/lyrics` answers `{ found: false, making: true }` and `GET /karaoke/songs/:id/vocals` has `words: 'waiting'|'working'|'failed'|'silent'`. Timed lyrics from LRCLIB are kept as an `.lrc` beside the song too (`[re:Couchside from LRCLIB]`), once its length is known. No file that's there is ever replaced by either.

LRCLIB copy: `KARAOKE_LRCLIB_URL` (default `http://127.0.0.1:3300`) names a server with LRCLIB's API that is asked first. [lrclib-mirror](https://github.com/nikarh/lrclib-mirror) is one: it keeps LRCLIB's public database dump (a 64 GB download in November 2026) as 9 to 14 GB. lrclib.net is still asked when the copy has no timed words for a song, isn't running, or is still importing.

Fixing words: the room's `wordsUrl` opens `GET /sing/words` on a phone, with a key after the `#` that only the TV shows (sent as `X-Words-Key`; it runs out with the room). `GET /sing/words/songs?q=`, `GET /sing/words/:id` → `{ song, version, source, synced, lines: [{ startMs, text }] }`, `PUT /sing/words/:id { version, lines: [{ from?, startMs, text }] }` (`from` is the line's old place; 409 when the lyrics changed since), `GET /sing/words/:id/media?key=` to hear the song. Saving writes the song's `.lrc` and keeps the first one as `.lrc.bak`.

Vocals (TV routes): with `KARAOKE_DEMUCS_PYTHON` set to a Python that has [Demucs](https://github.com/adefossez/demucs) 4.1 (`pip install demucs`; m4a and video songs also need `ffmpeg` on the PATH), the bridge splits each song into singer and music on this PC, one at a time and below normal priority, when somebody queues it. `GET /karaoke/songs/:id/vocals` → `{ state, problem? }` (`off`, `none`, `waiting`, `working`, `ready`, `failed`). `GET /karaoke/songs/:id/split` streams the result (Range works): one 16-bit WAV with four channels, music left and right then vocals left and right, so the TV can turn the singer up and down without the two drifting apart. `POST /karaoke/songs/split` puts every unsplit song in line (`{ waiting }`; 409 `demucs_off`). Results are kept in `.couchside-stems` in the songs folder, about 20 MB a minute of music, and made again when the song's file changes; deleting that folder is safe. With less than 10 GB left on that drive nothing more is split: the songs in line become `failed` with the reason as `problem`, and one asked for after room is made is split again.

Karaoke videos (YouTube): with `YOUTUBE_API_KEY` set (YouTube Data API v3), `GET /karaoke/youtube?q=` (TV) and `GET /sing/youtube?code=&q=` (guests, 10 an hour each) → `{ videos: [{ id, title, channel, durationMs }] }`, only videos that may play outside YouTube. YouTube allows a key 100 searches a day, so both ask only when somebody presses a button, and answers are kept a day in memory. Errors: 409 `youtube_off` (no key), 429 `youtube_limit`, 502 `youtube_key` or `youtube_unavailable`. `/karaoke/songs` and `/sing/songs` say `youtube: true` when it's on. A video is queued with `{ source: 'youtube', ref: <video id> }`; its title and channel come from YouTube. The TV plays it in YouTube's own player, ads included, with nothing drawn over it: YouTube's terms forbid blocking ads, drawing over the player, and downloading or splitting its sound. Official music videos: `GET /karaoke/youtube/official?q=` (TV) and `GET /sing/youtube?…&kind=official` (guests) give the same shape, without karaoke versions, and count as searches too. `GET /karaoke/youtube/:id/lyrics` (TV) → LRCLIB's timed words for the video's song (`{ found: true, synced: true, lines }`, as for a song), to show beside the player and never over it; `{ found: false, onVideo: true }` when the title says it's a karaoke, sing-along or lyric video; `{ found: false }` when there are none with times.

Spotify playlists (names only, nothing plays from Spotify): with `SPOTIFY_CLIENT_ID`, an https `PUBLIC_URL` and `TOKEN_ENCRYPTION_KEY` set, a TV signs in once from a phone. TV routes: `GET /karaoke/spotify` → `{ state: 'off'|'signed_out'|'ready', problem? }`; `POST /karaoke/spotify/connect` → `{ url }`, a link for the phone, good for ten minutes; `DELETE /karaoke/spotify` signs out; `GET /karaoke/spotify/playlists` → `{ playlists: [{ id, name, owner, songs }] }`; `GET /karaoke/spotify/playlists/:id` → `{ songs: [{ title, artist }] }`. The phone opens `/karaoke/spotify/go/:ticket`, signs in at Spotify, and comes back to `/karaoke/spotify/callback`, which must be the Spotify app's redirect address. Sign-in uses PKCE, so there is no client secret. The refresh token is kept sealed per TV; playlists are kept five minutes in memory. `/karaoke/songs` says `spotify: true` when it's on.

Guest routes: `POST /sing/join { code, name }` → `{ code, token, singer }`; then with header `X-Guest-Token`: `GET /sing/room?code=`, `POST /sing/queue { code, title, artist }`, `DELETE /sing/queue/:id?code=` (own songs only). A guest has at most 3 songs waiting. 15 wrong room codes from one address in 10 minutes answer 429.

`joinUrl` uses `KARAOKE_GUEST_URL` (the bridge as the home Wi-Fi sees it, e.g. `http://192.168.1.234:8787`), else `PUBLIC_URL`, else null.

## WebSocket messages

Every message is `{ "t": <type>, "v": 1, ...payload }`.

The bridge pings every socket each 30 seconds and closes one that has sent nothing since the last ping (no pong, ping or message), so a TV that lost power or Wi-Fi stops costing Yahoo reads. Standard WebSocket clients answer pings on their own; the Shield also pings every 20 seconds.

### Server → client

| `t` | Payload | Notes |
|---|---|---|
| `snapshot` | `{following, matchup, teams:[{teamKey, leagueId, teamId, matchup}], games, matches, chat:{recent:ChatMessage[]}, presence:Presence[]}` | On connect and after reconnect, once the first reads are in (at most 8 seconds). Again when the device's settings change, and when the feed moves on to another week. Replace all state. `following` is the active team, `{leagueId, teamId}` from `PUT /device/settings`, or null: show the league picker. `teams` is every followed team with its matchup, the active one among them, in the order they were added ([Multiple teams](#multiple-teams)). (A bridge replaying a recording with Yahoo in it sets `following` to a recorded matchup: the device's own team if the recording has it, otherwise the recording's first. One replaying with the [demo league](#replays-demo-league) sets it to the demo league's matchup.) `matchup` is null until the device follows a team, when its team plays nobody this week, or when Yahoo couldn't be read (an `error` follows). `matches` is every game's channels on the bridge's own sources, as below; empty until their guides are first read, or when .env has no sources. `chat.recent` holds up to 50 recent league messages (kept 7 days), and `presence` lists connected league members who have sent `hello` or `watching`. |
| `matchup` | `{teamKey, matchup}` | Whole object; it's small. `teamKey` says which followed team's it is: only the active team's unless the client sent `hello` `{teams:true}`. Sent whenever anything in it changes: points, a player's state, the game clock moving a projected final. Null once the team has no matchup. Clears any Yahoo `error` the TV is showing. |
| `game` | `{game}` | Upsert one game. Sent for each game that changed, before the `matchup` it changed. |
| `feed` | `{staleSince, message?}` | Whether the games are current. `staleSince` (ISO time) once ESPN's scoreboard has failed for 30 seconds while a game is on or kicks off within 15 minutes: clocks and scores may be behind, so say so (`message` is a sentence to show). `staleSince: null` when it answers again. Sent only when that changes, and after a `snapshot` while stale. A game ESPN leaves out of one answer keeps its last state rather than disappearing, and an answer with no games while games are unfinished counts as a failure. |
| `matches` | `{matches: ChannelMatch[]}` | Every game's channels, whole, whenever any of them change: after a guide read, a `match.override`, or when a game is added or moves. Each game's come best first: a pick by hand (`isManual`, confidence 1), then by source priority, the bridge's home market (`HOME_MARKET`: its stations first within a source), quality (4K, 1080/FHD, HD/720p, unsaid, SD, from the channel's name; spare copies such as "Backup" just behind their quality) and confidence; at most 10 a game, and none for a game no guide lists. The sources are the bridge's (.env's XTREAM_* and M3U_URL, or a replay's recorded ones), read when a device connects and hourly while one is, so every device gets the same matches. |
| `play` | `{play}` | **Clients apply the spoiler shield:** show at `wallTime + streamDelaySec`. `play.teamKey` is the followed team whose matchup it moved; label the alert with that team when it isn't the active one. |
| `team` | `{teamKey, following, chat:{recent:ChatMessage[]}, presence:Presence[]}` | The answer to `team.select`, to a client that sent `hello` `{teams:true}`: the new active team, with its league's recent chat and presence. The matchup is already in hand from the snapshot and later `matchup` messages. |
| `chat` | `{message}` | Same shield rule when `refPlayId` is set. |
| `react` | `{messageId, reactions}` | |
| `presence` | `{presence: Presence[]}` | Whole list; it's small. |
| `remote` | `{action, gameId?, delayDeltaSec?, delaySec?}` | Relayed from a paired phone/web companion (`remote.command`) to connected `tv` peers authenticated as the same device. |
| `sports` | `SportsLeague` (`{league, label, games, updatedAt, staleSince, matches}`) | Only to a client that sent `hello` `{sports:true}`, and only the NFL and the leagues it picked when it picked some (`sportsLeagues`, `sports.leagues`): each league once after the hello (or after the snapshot, if it comes first), then a league whole whenever any of its games, its `staleSince` or its channel `matches` change ([Sports tab](#sports-tab)). |
| `paired` | `{deviceToken}` | Pairing finished. Only on a pairing socket, which then closes. |
| `pair.waiting` | `{}` | The phone finished, and a paired TV has to say yes before this device pairs. Only on a pairing socket, which stays open. |
| `pair.requests` | `{requests: [{id, code, expiresAt}]}` | Every device waiting for a yes, whole, each time the list changes (and after `hello` when any wait). Only to clients whose `hello` has `approvals: true`. `code` is the code the new device shows; a request is gone at `expiresAt`. Answer with `POST /pair/requests/:id`. |
| `error` | `{code, message, teamKey?}` | `yahoo_reauth_required`: Yahoo signed this device out; it gets no more league data, so pair again. `yahoo_unavailable`: Yahoo can't be reached, isn't set up, or asked the bridge to slow down; the matchup catches up on its own. `yahoo_error`: Yahoo refused or answered strangely; show the message. For a Sleeper league: `sleeper_unavailable` when Sleeper can't be reached or asked the bridge to slow down (retried within a minute), and `sleeper_error` when the bridge couldn't read Sleeper's answer. Sleeper has no sign-in, so it never sends a reauth code. For an ESPN league: `espn_unavailable` when ESPN can't be reached or asked the bridge to slow down (retried within a minute), `espn_private` when the league is private and the device has no ESPN cookies, `espn_denied` when ESPN turned the cookies down (expired, or that account isn't in the league), and `espn_error` otherwise. New cookies read again at once. Each is sent once, not on every failed read. `bad_request`: a message from the device the bridge turned down, such as a `match.override` for a channel it doesn't have; the message names the field, never its value. `unknown_team`: a `team.select` for a team the device doesn't follow. `teamKey`, for a client that reads it, says which followed team a Yahoo problem is about. While pairing: `pairing_failed`, `pairing_expired`. |

**Pace:** while a device following a matchup is connected, the bridge reads it from Yahoo every 25 seconds while one of its starters is playing and every 5 minutes otherwise. It reads the rosters only when the score moved or 2 minutes have passed, and the game feed every 8 seconds while a game is on or within 15 minutes of kickoff. While the feed fails, each wait doubles (16, 32 seconds…) up to a minute. Devices following the same team share the reads. Every team a connected device follows is read at that pace, not just the active one. With nobody connected, nothing is polled. The [demo league](#replays-demo-league) reads nothing: its matchup is sent again as each of the replay's scoreboards moves it.

### Client → server

The bridge acts on `match.override`, `hello`, `watching`, `chat.send`, `chat.react`, `remote.command`, `team.select`, and `sports.leagues`.

| `t` | Payload | Notes |
|---|---|---|
| `hello` | `{device:'tv'|'phone'|'web', appVersion, delaySec?, teams?, sports?, sportsLeagues?, approvals?}` | First message. `approvals: true`: the client can show "Let this device pair?"; it gets `pair.requests`, and from then on new devices wait for a yes from a client like it ([Pairing](#pairing)). `teams: true`: the client reads `teamKey` and wants every followed team's messages ([Multiple teams](#multiple-teams)). `sports: true`: it shows the Sports tab and wants `sports` messages; the bridge reads the other leagues' scoreboards only while such a client is connected. `sportsLeagues` (league ids, such as `["nba","mlb","epl"]`): the leagues it shows; it gets `sports` for those and the NFL only, and the bridge reads any of them `SPORTS_LEAGUES` leaves out from then on, for as long as it runs. Left out: every league the bridge reads. |
| `sports.leagues` | `{leagues: string[]}` | Changes the leagues picked in `hello` `sportsLeagues`. The bridge sends the NFL and each picked league as it stands, then their changes. Unknown ids are ignored. |
| `team.select` | `{teamKey}` | Makes one of the device's followed teams the active one, kept on the bridge. Answered by `team` (or a `snapshot` on a socket that didn't send `teams: true`), and presence moves to the new league. `error` `unknown_team` for a team it doesn't follow. Never touches the stream. |
| `watching` | `{gameId?, channelLabel?, delaySec}` | On every channel change and multiview audio change. Also delays smart-light TD webhooks to match the TV's Spoiler Shield. |
| `chat.send` | `{text, kind?, refPlayId?, gameId?}` | Server checks length, rate limit and membership. |
| `chat.react` | `{messageId, emoji}` | |
| `remote.command` | `{action, gameId?, delayDeltaSec?, delaySec?}` | Phone/web companion remote control (`tune_game`, `tune_redzone`, `toggle_panel`, `toggle_chat`, `toggle_guide`, `toggle_multiview`, `toggle_layout`, `toggle_island`, `adjust_delay`, `set_delay`). Relayed only to `tv` sockets sharing the same paired device. |
| `match.override` | `{gameId, sourceId, channelId}` | Picks a game's channel by hand: kept in the bridge's database, shared by every device, and always first. `channelId: null` goes back to the matched channels. The game must be one of the week's, and the channel one in that source's channel list; otherwise `error` `bad_request`. Answered by `matches` when it changes them. A replay keeps picks for that run only. |

## Live Activity (APNs) content state

```json
{ "me": 85.9, "opp": 79.4, "winChance": 90, "need": 48.0, "yetToPlay": 3,
  "last": { "side": "me", "text": "Chase · 34-yd TD", "points": 6.5 } }
```
Send on every score change, at most once every 5 seconds per device. End the activity when both teams are final.

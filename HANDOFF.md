# Couchside Fantasy: Code Handoff

**Owner:** David · **Written:** Dec 10, 2026 · **Updated:** Dec 11, 2026, when the NVIDIA Shield became the main TV · **Status:** design approved as a mockup, no fantasy code written yet

This document is everything a developer (or a Claude Code session) needs to build the fantasy-first features into Couchside. Read it top to bottom once, then work phase by phase from [Build plan](#8-build-plan).

---

## 1. What we're building

Couchside is David's live-TV player: first a native Apple TV app (Swift/SwiftUI, built Oct 2026), and since Dec 11, 2026 also an Android TV app for the NVIDIA Shield, which is now the main TV. This project makes it **fantasy-football-first**: while you watch, it knows where your fantasy players are, what they're scoring, and which channel to be on.

| Feature | What the viewer gets |
|---|---|
| **Fantasy panel** | Your matchup score, projections, win chance and a lineup grouped by Playing now / Yet to play / Finished. Players in the game on screen are tagged ON SCREEN. Selecting a live player tunes to their game. |
| **Floating island** | A small score pill that floats over the video. The remote moves it between six snap spots, and it expands to show your live players. It shows an unread chat count. |
| **Two layouts** | **Overlay**: the widgets float over the full-screen video. **Side by side**: the widgets dock in a column on each side and the whole picture sits in the middle, with nothing over it. |
| **Fantasy Guide** | Every game from every source (IPTV, antenna, TV Everywhere, streaming apps), ranked by how many of your players are in it. It also shows which leaguemates are watching. |
| **Red zone alerts** | A pop-up when your player is about to score, with a **Watch** button. **Auto-follow** switches channels by itself. |
| **"What you need" tracker** | The points needed to pass the opponent's projection, whether you're on pace, *Counting on* / *Root against* lists, and a graph of today's win chance. |
| **Trash Talk / watch party** | League-only chat over the video with presence (who's watching what), quick taunts, a Gloat button after you score, and emoji bursts. **Spoiler shield** holds plays until your own stream shows them. |
| **Red Zone multiview** | A 2×2 grid of the games your players are in. Sound follows whichever game has your player closest to scoring, within your stream limit. |
| **iPhone Live Activity** | Your score on the lock screen and in the Dynamic Island, for when you leave the TV or the game is in an app Couchside can't play. |
| **Multiple teams** | Follow every team you manage, across leagues on **Yahoo, ESPN and Sleeper**, and switch between them from the panel or the island. One team is *active* (panel, island, chat); alerts, the Guide and multiview count players from all of them. See 4.10. |

**Visual source of truth:** `design/mockup.html`. Open it in a browser; it's laid out at 1920×1080 and scales to the window. The keys mirror the remote: `F` fantasy panel, `I` island, `E` expand island, `C` chat, `M` multiview, `P` iPhone preview, `G` guide, `A` auto-follow, `L` overlay or side by side, `T` the league theme, `←/→` move island, `↑/↓` switch team, `Y` cycle teams. `mockup.html#side` opens it in side by side, `#ddc` with the league theme on, and `#side,ddc` both; add `office` (the ESPN team) or `dyn` (the Sleeper team) to open on that team, e.g. `#side,office`. Static captures are in `design/screens/`.

Everything in the mockup is fake data driven by a small simulator in its `<script>`. Use it as a behavior reference too: alert timing, how the island bumps on a score, what the chat does after a TD.

---

## 2. What exists today

**Couchside (October 2026)** was a tvOS app in Swift/SwiftUI, about 5,700 lines across 25 files. It had:
- Xtream Codes login: live TV with now/next guide data, movies, series. It could also pull the login out of a pasted M3U link.
- ChillLink addon sources and TMDB discovery.
- Playback in Apple's player (AVPlayer) with automatic VLC fallback (VLCKit via Swift Package Manager). A setting could force either one.
- Xcode project plus `project.yml` (XcodeGen).
- Never compiled. It was written in a Linux workspace and only syntax-checked.

**That source is lost** (Dec 10, 2026). It isn't on David's PC, on his GitHub or in his Claude Code sessions. Couchside is being rebuilt lean in `apps/tvos/`, with only what the fantasy features need:
- Sources: Xtream login, plus M3U and XMLTV, which also covers Channels DVR. Several sources from the start (4.2) instead of one Xtream account.
- A channel list with what's on now and next.
- A channel editor: hide, rename, renumber, reorder and move folders and channels, favorites, and another guide when a match is wrong. Edits stay on the TV, per source ([apps/tvos/README.md](apps/tvos/README.md#editing-channels), [apps/androidtv/README.md](apps/androidtv/README.md#editing-channels)).
- Playback in AVPlayer. The VLC fallback comes back when a stream that AVPlayer can't play turns up.
- Left out for now: movies, series, ChillLink addons and TMDB discovery.

**Dec 11, 2026: the Shield becomes the main TV.** TestFlight is still waiting on the Apple Developer account, so no build can reach the Apple TV yet, while the Shield installs an app straight from the PC over USB. So Couchside is also built for Android TV in `apps/androidtv/` ([its README](apps/androidtv/README.md)): the same sources, the channel list with now and next, the channel editor, and a player (Media3 ExoPlayer, which plays MPEG-TS as well as HLS). Its logic is a Kotlin port of CouchsideKit, tested against the same fixtures. The Apple TV app is paused where it is, and the fantasy work (§4.4 onward) is built for the Shield first.

**Machines:** a Windows PC with Android Studio (no Mac since Dec 2026), an NVIDIA Shield (Android 11, the main TV, plugged into the PC by USB for installs), an Apple TV 4K, and a self-hosted Docker/Proxmox setup (where the bridge server should run). GitHub builds both TV apps on every push that touches them: the Android TV app on Linux (`.github/workflows/androidtv.yml`) and the tvOS app on a Mac (`.github/workflows/tvos.yml`). Builds reach the Apple TV through TestFlight, which needs the Apple Developer Program (question 4 in §10).

---

## 3. Architecture

```
                         ┌──────────────────────────── Home network ────────────────────────────┐
                         │                                                                       │
  ┌────────────┐  WS/HTTP │  ┌──────────────────────────┐        ┌─────────────────────────────┐  │
  │ Shield TV  │◄────────►│  │  Fantasy Bridge (Docker) │◄──────►│ Live TV sources             │  │
  │ Couchside  │          │  │  • Yahoo OAuth + polling │  EPG   │ • IPTV (Xtream / M3U)       │  │
  │  + overlay │◄─────────┼──┤  • NFL game feed adapter │ (XMLTV)│ • Channels DVR (antenna,    │  │
  └────────────┘  video   │  │  • Game↔channel matcher  │        │   TV Everywhere) → M3U/XMLTV│  │
        ▲        streams  │  │  • Chat relay + presence │        │ • HDHomeRun (via Channels)  │  │
        │                 │  │  • APNs pusher           │        └─────────────────────────────┘  │
        │                 │  │  • SQLite                │                                         │
        │                 │  └───────────▲──────────────┘                                         │
        │                 └──────────────┼────────────────────────────────────────────────────────┘
        │                                │ HTTPS (Tailscale or reverse proxy for away-from-home)
        │            ┌───────────────────┼──────────────────────┬──────────────────────────┐
        │            ▼                   ▼                      ▼                          ▼
        │     Yahoo Fantasy API   NFL live game feed     iPhone companion          Leaguemates' phones
        │     (OAuth 2.0)         (scores, down,         (Live Activity via APNs,  (chat web page,
        │                          yard line, clock)      QR sign-in)               Yahoo sign-in)
        └── The TV pulls video straight from the sources; the bridge never touches video.
```

**Why a bridge server at all?**
1. Yahoo's OAuth client secret must not ship inside the TV app.
2. Signing in on a TV is painful. The bridge lets you scan a QR code and sign in on your phone.
3. One process can poll Yahoo and the game feed, then fan updates out to the TV, the iPhone and the chat, instead of each client polling on its own.
4. Chat needs a server anyway.

---

## 4. Components

### 4.1 Fantasy Bridge (new)

**Stack (recommended):** TypeScript on Node 24 LTS (Node 22 reaches end of life in April 2027), Fastify (HTTP), `ws` (WebSocket), SQLite through `better-sqlite3`, and `zod` for schemas. Ship it as one Docker image with `docker-compose.yml` and `.env.example`. Any comparable stack is fine if the protocol in `docs/bridge-api.md` is kept.

**Modules:**

| Module | Responsibility |
|---|---|
| `yahoo/` | OAuth 2.0 authorization-code flow and token refresh, plus league, team, roster, matchup and player-points fetches. Normalize to the models in `docs/bridge-api.md`. *Built: sign-in and pairing, `GET /leagues`, and the week's matchup with both rosters and their points. Yahoo's API projects each team's week but not each player's (§10, question 7).* |
| `feed/` | A `GameFeed` interface plus one adapter. Each game exposes: id, teams, score, quarter, clock, status, possession, down, distance, yard line, red-zone flag, kickoff time. **Prototype adapter:** an unofficial public scoreboard JSON (ESPN's is the common choice). It's unofficial and can change without warning, so keep it behind the interface so a licensed feed can replace it. |
| `epg/` | Fetch and parse XMLTV and M3U from each configured source, refreshed hourly. *Built: reading each source in `.env` (an Xtream login, or an M3U playlist with its XMLTV guide), with `npm run check` showing what they list and `npm run record` keeping their channel lists and NFL listings on game days. The hourly refresh comes with live matching.* |
| `match/` | Map **player → game** (via the player's NFL team in that week's schedule) and **game → channels** (see 4.3). *Player → game built. Game → channels built (`bridge/src/match/channels.ts`), with `npm run matches` scoring a recorded day, and sent to devices in `snapshot` and `matches` from .env's sources, read hourly while a device is connected (`match/guides.ts`), or from a replay's recorded guides. `match.override` picks are kept in SQLite (`match/overrides.ts`).* |
| `calc/` | Remaining projection, "what you need", win chance and history (see 4.6). *Built, working from Yahoo's team projections until a player-projection source is added (§10, question 7).* |
| `chat/` | League-only chat, reactions, presence ("who's watching what") and spoiler-shield timestamps. |
| `push/` | APNs Live Activity updates to the iPhone companion. |
| `ws/` | Sends one snapshot on connect, then typed deltas (see `docs/bridge-api.md`). *Built for the matchup and games (`bridge/src/live/hub.ts`), at the pace below, polling only while a device is connected.* |
| `replay/` | **Replay mode:** record a real Sunday's raw responses, then replay them at 1×–10× speed so development works on weekdays. Build this early. *Built: recording a game day (`npm run record`) with ESPN's scoreboard, Yahoo's answers for each team a paired device follows, and your sources' channel lists and NFL listings, playing it back (`npm run replay`), and the bridge serving a replay over the WebSocket in place of ESPN and Yahoo (`npm run dev -- --replay FILE`). See bridge/README.* |

**Polling cadence** during games:
- Yahoo matchup and points every 20–30 seconds.
- Game feed every 5–10 seconds.
- EPG hourly.

Back off outside game windows. Yahoo's rate limits aren't published in detail, so stay conservative and cache.

**Yahoo setup (David does this):**
1. Create an app on the Yahoo Developer Network with **Fantasy Sports: Read** permission.
2. Sign the Fantasy Sports API access agreement and submit the confirmation form with the Client ID.
3. Set the redirect URI to the bridge's public HTTPS URL, then put the client ID and secret in `.env`.

**Pairing flow (TV sign-in):**
1. The TV calls `POST /pair` and gets `{code, url, pairingToken}`, then shows the URL as a QR code plus the code, and listens on the WebSocket with the pairing token.
2. The phone opens `url`, which redirects to Yahoo sign-in, then to the callback. The bridge stores the encrypted refresh token against that device.
3. The bridge pushes `paired` over the TV's WebSocket. The details are in `docs/bridge-api.md` (Pairing). *Built in the bridge, with `npm run pair` standing in for the TV until the TV app has it.*
4. The TV picks a league and team, defaulting to the only one if there's just one (`GET /leagues`, then `PUT /device/settings`; both built).

### 4.2 Sources in Couchside

The original Couchside assumed one Xtream account. The rebuild supports **multiple sources** from the start, each with:
- `kind`: `xtream`, `m3u`, or `app` (not playable, listed only)
- channel list URL, guide (XMLTV) URL
- display label and icon: 🌐 IPTV, 📡 Antenna, 📺 TV Everywhere, ↗ Streaming app
- `maxStreams`: the stream limit
- `priority`: which source wins when several carry the same game

Known setups:
- **Xtream IPTV:** `player_api.php` returns `user_info.max_connections`, which feeds `maxStreams`.
- **Channels DVR Server:** exposes the whole lineup at `http://<dvr-ip>:8089/devices/ANY/channels.m3u` and guide data at `http://<dvr-ip>:8089/devices/ANY/guide/xmltv`. That covers antenna (HDHomeRun) and TV Everywhere channels at once. Its stream limit is the tuner count, which the user sets. Couchside asks for the playlist with `?format=hls`: its streams are MPEG-TS otherwise, which AVPlayer can't play. Given only the playlist, Couchside finds the guide by itself.
- **Plain M3U + XMLTV:** any other lawful source.
- **App-only games:** YouTube TV, Fubo, Peacock, Prime Video, Sunday Ticket. Copy protection keeps these streams inside their own apps. List them in the Guide with the ↗ badge. If the target app publishes a deep link, open it; otherwise show "Open it in the streaming app" and point to the iPhone Live Activity.

The bridge needs read access to the same EPG URLs. The TV sends its configured source URLs to the bridge once, or both read them from a shared config.

### 4.3 Game ↔ channel matching (the hard part)

The input is each source's XMLTV programs. The output is `ChannelMatch {gameId, sourceId, channelId, confidence, isManual}`.

1. Keep candidate programs whose time window overlaps kickoff (−30 to +240 minutes).
2. Normalize titles. Build team aliases: `"Bengals" | "Cincinnati" | "CIN"`. Note the dataset in code.
3. Score each candidate:
   - **+3** both teams appear in the title or subtitle
   - **+1** a football or NFL category/genre
   - **+1** the channel group is a sports or NFL group
   - **+1** the channel name contains UHD/4K, used as a quality tiebreak
   - **−5** the title contains "pregame", "postgame", "highlights", "replay" or "classic"
4. Accept a match at a score of 3 or more. A per-game manual override (long-press a game in the Guide → "Pick channel") is stored and always wins.
5. When several matches exist, sort by source `priority`, then by quality. The Guide card shows the best match and the alternatives sit behind "More sources".

Unit-test this with real XMLTV samples, kept under `bridge/test/fixtures/epg/` and scrubbed of credentials.

*Built in `bridge/src/match/channels.ts`, with four additions, to be checked against a real Sunday's guides with `npm run matches`:*
- *Both teams must be named, whatever the rest adds up to: a football category, a sports group and UHD alone reach 3. The team table is `bridge/src/match/teams.ts`.*
- *A listing that names a team only in its description scores +2 instead of +3, so it needs one more sign to pass. A team named only by its place or abbreviation ("Los Angeles at Dallas") could be another sport's, so then the listing must also say football or NFL.*
- *The −5 also covers RedZone, whip-around, college and NCAA, and it reads categories as well as the title and subtitle. RedZone names teams without being their game, and college teams share NFL nicknames (Broncos, Panthers, Falcons, Bears).*
- *At most 10 channels per game, since an IPTV provider can list one game on dozens of local channels.*
- *Within a source, the home market's stations come before quality (`bridge/src/match/market.ts`, after StreamForge's region presets): `HOME_MARKET` in .env is a preset (`new-york`, the New York tri-state area, the default), `none`, or your own places and call signs. A station counts as home when its name or group names the market's places or call signs (WCBS, WNBC, WNYW, WABC, WPIX, SNY, YES…).*
- *Quality, in step 5, is what the channel's name promises (`streamRank`, after StreamForge's quality ranking): 4K, then 1080/FHD, then HD/720p, then a name that says nothing (most providers' are HD), then SD; a 50/60 fps tag a little ahead and a spare copy ("Backup", "ALT") a little behind. The Shield's Stream Guardian keeps that order and moves channels that buffered or failed to the back, so its backup is the next best stream.*
- *A channel whose playlist gives no guide id the guide knows gets one from the guide's channel names (`bridge/src/epg/automap.ts`, after StreamForge's auto-mapper): its id in other letter case, then its tidied name (country tags, HD/FHD/4K and brackets dropped), then a close name (0.85 of letter pairs shared, same numbers and east/west feed, clearly ahead of the next). Names two guide channels share tie to neither. Without this the matcher skips the channel entirely.*
- *Event channels named for a game ("NFL 03: Rams @ Cowboys 1:00 PM ET", "BUF vs NYJ (12/20)"), which usually have no listings, are scored as if the guide listed the game at kickoff (`bridge/src/match/events.ts`, after StreamForge's sports matcher): +3 both teams around vs/@/at, +1 when a date or time in the name agrees with the kickoff (Eastern time unless the name gives a zone, an hour's slack), plus the usual group and UHD points. A date or time that disagrees means another day's game, and the "not the game" words still take it out. A team named only by place or abbreviation needs NFL or football in the name or group.*

### 4.4 tvOS app: overlay layer (new)

**On the Shield, build this first, in Jetpack Compose in `apps/androidtv/`.** The types below keep their names and jobs: `BridgeClient` on OkHttp's WebSocket, `FantasyStore` as Compose state, and the overlay as composables stacked over the player. Where this section names SwiftUI or the Siri Remote, read the Compose or Shield-remote equivalent. The mockup is the source of truth for both apps.

Add a `Fantasy/` module to Couchside:

| Type | Notes |
|---|---|
| `BridgeClient` | `URLSessionWebSocketTask`, reconnect with backoff, decodes the protocol in `docs/bridge-api.md`. |
| `FantasyStore` (`@Observable`) | Matchup, roster, games, matches, chat, presence, alerts. A single source of truth for the overlay. |
| `PlayerOverlayView` | A `ZStack` above the existing player view holding `FantasyPanel`, `IslandView`, `ChatPanel`, `ToastView`, `ScoreBug`, `FantasyGuideStrip`. It has two layouts; see below. |
| `IslandView` | Six anchors (`tl tc tr bl bc br`), or in side by side the top of the left or right column. **Remote:** long-press the island to enter move mode, then swipe to jump between anchors, as the mockup's `←/→` keys do. Click to expand or collapse. tvOS has no free dragging. |
| `FantasyPanel` | My Lineup / Opponent / Live Feed tabs, the "What you need" box and the win-chance graph (Swift Charts). |
| `ChatPanel` | Quick taunt chips. The text field uses the standard tvOS keyboard, which also brings up the iPhone keyboard prompt and accepts Siri dictation. |
| `MultiviewView` | Up to `min(4, totalStreamsAvailable)` tiles. See 4.7. |
| `AlertCenter` | Red-zone and score toasts, plus auto-follow logic. |

**Layouts** (the mockup's `L` key). Remember the choice on the device.
- **Overlay**, the default: the widgets float over the full-screen picture.
- **Side by side**: Trash Talk docks in a column on the left and the Fantasy panel in a column on the right. The island sits at the top of either column, and the widget in that column moves down below it. In move mode, swipes move it between the two columns. The whole picture sits in a 16:9 frame in the middle with nothing drawn over it, and the scorebug, stream health and Guide strip sit under it.
  - At 1920×1080 the columns are 380 pt wide with the overlay's 36 pt margins and a 24 pt gap, so with both columns open the picture is 1040×585.
  - When a column is empty, the picture grows into the space, as far as the rows under it allow.
  - Score toasts drop into the top bar instead of over the picture, and emoji bursts rise in the chat column.
  - Multiview always uses the whole screen.
- **Switching must not restart the stream.** Keep the player at the same place in the view tree in both layouts (the first layer of one `ZStack`) and change only its frame. An `if`/`else` between two view trees would rebuild the player and re-buffer. A custom SwiftUI `Layout` that computes the same rectangles as the mockup's `applyLayout()` does this and animates with `withAnimation`. The video keeps its aspect ratio (`.resizeAspect`) in the smaller frame.

**Theme** (the mockup's `T`). An optional look for David's Yahoo league, Doo Doo & Chuckles. It's off by default, is turned on in Settings, and the choice is remembered on the device.
- Gold for you and your chuckles, brown for your opponent's doo doo, on dark chocolate glass. The red zone stays red and stream health stays green, so status reads the same in both looks.
- The league's name takes COUCHSIDE's place in the top bar as a two-line wordmark after 💩😂, and leads the Live Activity's header. The name comes from Yahoo, so it's plain text like all league text.
- 😂 marks your side and 💩 your opponent's in the panel and the island. The Gloat button reads Chuckle 😂, your touchdowns burst 😂🤣 instead of 🔥, and an opponent's touchdown floats up a single 💩.
- Nothing moves: every widget keeps its size and place. Keep the colors in one palette that every view reads (for example a theme value in the SwiftUI environment), rather than checks for the theme spread through the views.

**Platform limit (tell the user, don't fight it):** tvOS apps cannot draw over other apps. The island and overlays only exist inside Couchside, which is what the iPhone Live Activity is for. Android TV can: with the "Display over other apps" permission, the Shield could keep the island over another app, such as YouTube TV. That's a later option, not part of Phase 2.

**Remote mapping** (proposal; validate on device):

| Mockup key | Siri Remote |
|---|---|
| F (panel) | Swipe left from the right edge, or the menu in the info panel |
| C (chat) | Swipe right from the left edge |
| I / E (island) | Click the island to expand; long-press for move mode |
| M (multiview) | Play/Pause long-press, or the Guide strip action |
| G (guide) | Swipe up |
| L (layout) | A Layout item (Overlay / Side by side) in the info panel's menu |
| T (theme) | A Theme setting (Standard / Doo Doo & Chuckles) in Settings |
| Back | Closes the top-most overlay, and never leaves the player by accident |

The Shield remote has no touch surface: the D-pad stands in for swipes, long-press OK enters move mode, and the panels also open from the info panel's menu.

### 4.5 Spoiler shield (stream-delay alignment)

Every viewer's stream runs a different amount behind real time. IPTV is often 20–60 seconds behind, antenna about 1–5 seconds. The bridge stamps every play and chat message with `wallTime`. Each client keeps a `streamDelaySec` and **holds** plays, alerts and chat messages until `wallTime + streamDelaySec`, except messages the user sent themselves.

How each client estimates its delay, best first:
1. **HLS `#EXT-X-PROGRAM-DATE-TIME`** in the playlist: delay = now − the program date-time at the playhead. Exact when the source includes it.
2. **Per-source default** in Settings (for example "IPTV ≈ 35 s").
3. **Calibrate button:** "Press when the ball is snapped", compared against the feed's snap time for that game.

The client reports `delaySec` to the bridge in `hello` and `watching`, so presence can show "Mike · 12 s ahead of you".

### 4.6 Calculations

Use the same definitions as the mockup, then tune them:
- **Remaining projection per player:** not started → full projection. Finished → 0. In progress → `max(0, proj − pts) × fractionOfGameLeft`. The game clock gives the fraction left; the mockup used a flat 0.5.
- **Projected finals:**
  - `myFinal = myPts + Σ remaining(mine)`
  - `oppFinal = oppPts + Σ remaining(opp)`
- **What you need:** `need = max(0, oppFinal − myPts)`. On pace = `Σ remaining(mine) − need`.
- **Win chance (v1):** `Φ((myFinal − oppFinal) / σ)`, where `σ = sqrt(Σ σ_i²)` over all players with points remaining and `σ_i ≈ 0.75 × remaining_i`. Tune with real data later. Show it as a whole percent.
- **Win chance history:** append a point on every scoring play, with a short reason ("Chase 34-yd TD").
- **Counting on / Root against:** the top 4 remaining projections on each side.
- **Until player projections come from a source** (§10, question 7): Yahoo's team projection is its pregame one and doesn't move during games (seen in a real league on 13 Dec 2026). So the bridge splits it among the starters by position (QB 18, RB and WR 12, TE 9, K 8, DEF 7, nothing for a player Yahoo lists as out) and applies the remaining-projection rule above to each share. It uses Yahoo's live projected final instead when Yahoo sends one. Win chance is Yahoo's win probability, which does move during games, with the formula above as the fallback. Per-player projections, Counting on and Root against stay empty. *Built in `bridge/src/calc/`.*

### 4.7 Red Zone multiview

- **Tiles:** live games that include your players (or your opponent's), up to `min(4, streams available)`. Streams available is the sum over sources of `maxStreams` minus streams in use. Games that haven't kicked off show as placeholders that **don't use a stream**.
- **Audio:**
  - One tile has sound at a time.
  - On a red-zone event for a tile's game, move the sound there and flash the tile red.
  - Click a tile to move the sound manually; that holds for 30 seconds before auto-switching resumes.
- **Decoding:** four 4K HDR streams is too much. Request the lowest variant at or above 1080p per tile (HLS `preferredMaximumResolution` / `preferredPeakBitRate` on each `AVPlayerItem`). VLC tiles need a lower-resolution stream from the source. **Test the number of simultaneous players on a real Apple TV 4K early** (Phase 4 spike).

### 4.8 iPhone companion (new, Phase 5)

- A small iOS app: QR pairing (it scans the TV's code to join the same bridge account), chat, and a **Live Activity** (ActivityKit) with compact, expanded and lock-screen layouts matching the mockup's phone preview.
- Updates come from the bridge through **APNs push-to-update tokens**. This needs a paid Apple Developer Program membership and an APNs auth key in `.env`.
- Leaguemates without the app use the bridge's **chat web page** (a mobile PWA, Yahoo sign-in, league check).

### 4.9 Chat membership and safety

- Joining requires Yahoo sign-in. The bridge checks that the person manages a team in that league.
- Messages: 140 characters max, rate-limited (10 per 30 seconds per user), kept for 7 days.
- Mute/hide per user. No public rooms.
- League, team and owner names come from users: treat them as display text only and escape them everywhere.

### 4.10 Multiple teams

*Status, Dec 20, 2026: built on the bridge and the Shield. A device follows up to 8 teams (`device_teams`; `device_settings` holds the active one), managed with `GET/POST/DELETE /device/teams`. The snapshot lists every followed team in `teams`; `matchup`, `play` and `error` carry `teamKey`, and `team.select` switches (docs/bridge-api.md, Multiple teams). `teamKey` is the team ID main already used (`470.l.10001.t.3`, `sleeper:<league>.r.<roster>`), not the `yahoo:` form sketched below. On the Shield: a team strip on the panel, a Teams menu (switch, follow another, stop following), the remote's Y (yellow) button for the next team, other leagues' chat as unread counts, and alerts for the other teams' starters, all behind the spoiler shield. The Shield's stand-in for swiping on the focused island: Left focuses the island, then Up and Down switch teams (apps/androidtv/README.md, Keys). Cycle teams is in the player's menu (off by default; it rotates through the teams that are playing). Auto-follow and the red-zone alert prefer the active team's starters, then the other followed teams' (labeled with the team), then the active team's opponents (`AlertCenter.TIER_*`). The Fantasy Guide ranks games by the distinct starters of every followed team (yours ×3, opponents' ×1) and tags another team's players with its league's name; players are matched across teams by name and NFL team until the 4.11 crosswalk. A scoring alert for a player on more than one followed team shows each side by its own league's points, `+6.5 Saquon Dis · −6.0 Night Shift` (`Stakes.kt`: the leagues' matchups arrive seconds apart, so each team's change is kept 90 seconds; players matched by name and NFL team until the 4.11 crosswalk). Not built yet: the Apple TV app (it still gets the active team only, as before). The iPhone app switches too: a row of mini scoreboards on the Matchup tab, other leagues' chat as unread badges, and the Live Activity follows the active team (apps/ios/README.md); it compiles on GitHub's Mac but hasn't run on an iPhone.*

David may manage teams in more than one league. Couchside follows several and switches between them instead of assuming one. Build this in from Phase 1, not as a later add-on: every matchup, play and Live Activity update carries the team it belongs to.

**Terms**
- **Followed teams:** the teams a device has chosen (`PUT /device/settings`). Up to 8, from any mix of Yahoo, ESPN and Sleeper (4.11). One linked account covers every team on it, so adding a team in a league you're already linked to never means pairing again.
- **Active team:** the one the panel, island, "What you need", win-chance graph, chat and presence show. Each device has its own; the TV and the iPhone can differ. Remembered on the bridge, so it survives an app restart.
- **`teamKey`:** the bridge's ID for a team, unique across leagues and providers: the provider's name plus its own IDs, for example `yahoo:449.l.12345.t.3`, `espn:2026.123456.7` or `sleeper:1180000000000000000.4` (league ID and roster ID). Every protocol message that is about a team uses it.

**Switching**
- From the panel header (a list of followed teams, each with its live score, like a mini scoreboard), from the focused island (swipe up/down), or from a Team item in the info panel's menu.
- The TV already holds every followed matchup from the snapshot, so the panel and island switch at once, with no wait on the bridge. The app also sends `team.select`, and the bridge answers with that league's chat and presence.
- The island briefly shows the new team's name on a switch so it's clear what changed. Optional setting, off by default: **Cycle teams** on the island every 10 seconds while more than one is live.
- Switching never touches the stream.

**What counts across all followed teams**
- **Red-zone and score alerts** fire for players on any followed team, labeled with the team (league name if team names clash). A player can help one team and hurt another (yours in league A, your opponent's in league B); the alert shows both, for example `+6.5 Team A · −6.5 Team B`, each scored by its own league's rules.
- **Auto-follow** prefers the active team's players, then your other teams' players, then opponents'.
- **Fantasy Guide** ranks a game by the distinct players in it from all followed teams, yours above opponents', and shows a chip per team.
- **Multiview** draws from every followed team (4.7).
- **Chat:** messages from every followed league arrive; the chat panel shows the active league, and the others add to an unread count on the switcher. Presence is for the active league only.

**Not covered here**
- A screen showing every matchup at once is the backlog's **all-teams board** (Phase 5).

### 4.11 Fantasy providers: Yahoo, ESPN, Sleeper

*Status on main, Dec 20, 2026: designed on Dec 15 and carried over from David's PC. Built so far: Yahoo, and a Sleeper adapter (`bridge/src/sleeper/`) that reads each device's own Sleeper username (#69), or the bridge-wide `SLEEPER_USERNAME`. The player crosswalk is built (`bridge/src/match/crosswalk.ts`): Sleeper's `/players/nfl`, read daily, then Sleeper's ESPN/Yahoo IDs, then name + NFL team + position when exactly one player fits; every player the bridge sends carries it as `pid`, which the Shield's alerts and Guide match by. A device sets its own Sleeper username from the Shield (Teams menu, Fantasy settings) or on the phone's page right after the Yahoo sign-in (`POST /pair/sleeper`); `SLEEPER_USERNAME` stays the fallback. Public ESPN leagues are read too (`bridge/src/espn/`): a device adds one by ID or link from the Shield's Teams menu or on the phone's page after the Yahoo sign-in (`POST /pair/espn`), behind the shared `FantasyProvider` interface (`bridge/src/providers/`). Private ESPN leagues are read with the `espn_s2`/`SWID` cookies, sealed per device (on the phone's page after the Yahoo sign-in, or `PUT /device/espn/cookies`), or the bridge-wide `ESPN_S2`/`ESPN_SWID` in `.env` as the fallback; none of it has been tried against a real ESPN league yet. Not built: ESPN on the Apple TV and iPhone. Sleeper projections (`bridge/src/projections/sleeper.ts`) use Sleeper's PPR, half-PPR or standard totals, not each league's own scoring settings.*

*Decided Dec 15, 2026:* ESPN and Sleeper are built alongside Yahoo instead of waiting in the backlog. Neither is much work once the provider interface exists, because everything above it (calc, alerts, chat, the TV) already works on `teamKey`.

**The interface.** Each adapter implements `FantasyProvider`: `link(credentials)`, `listLeagues(account, season)`, `fetchMatchups(teamKeys, week)` (one call covering every followed team on that provider, batched where it can be), `fetchPlayers()` (the provider's player list, cached daily) and `scoringSettings(league)`. The poller groups followed teams by provider and calls each adapter once per tick. A provider that fails marks only its own teams "stale" in the snapshot; the others keep updating.

| | Yahoo | ESPN | Sleeper |
|---|---|---|---|
| **API** | Official Fantasy Sports API | Unofficial: the JSON the ESPN fantasy website itself uses (`lm-api-reads.fantasy.espn.com/apis/v3/games/ffl/…`, `view=mMatchupScore`, `mRoster`, `mLiveScoring`, `mSettings`) | Official, public, read-only (`api.sleeper.app/v1`, docs.sleeper.com) |
| **Linking on the phone page** | OAuth sign-in | Public league: league ID only. Private league: the `espn_s2` and `SWID` cookies, which the page explains how to copy from a desktop browser signed in to ESPN (ESPN's own login has a captcha, so the bridge can't sign in for you) | Username only, no password |
| **Finding your leagues** | The account's teams this season | With `SWID`, ESPN's fan API lists the account's leagues; otherwise you type the league ID | `/user/<id>/leagues/nfl/<season>` |
| **Live points** | Yes | Yes (`mLiveScoring`) | Yes: `matchups/<week>` has team `points` and per-player `players_points` |
| **Projections** | Yes | Yes (in the player data) | Not in the documented API. Use the undocumented projections endpoint the Sleeper app uses, behind the adapter; if it fails, the matchup comes with `projectionsAvailable: false` (below) |
| **Credentials to store** | Refresh token | `espn_s2` + `SWID`, encrypted like the Yahoo token. They last months, not forever: on a 401 the bridge sends `provider_reauth_required` and the TV asks for new ones | None (the username is public) |
| **Terms** | Read-only access agreement (4.1) | No public terms for this API; personal use, keep traffic low | Free for non-commercial use; a commercial launch needs a license from Sleeper |

**Player IDs across providers.** Yahoo, ESPN and Sleeper each number players differently, and the game feed has its own IDs. `match/` keeps one canonical player ID and a crosswalk to each provider's. Sleeper's player list (`/players/nfl`, about 15 MB, fetched at most once a day) seeds the crosswalk. *Checked Dec 20, 2026:* it carries ESPN and Yahoo IDs for only about a quarter of active players (227 and 236 of 894 QBs, RBs, WRs, TEs and kickers on a team), so name + NFL team + position does most of the matching. That key is unique for all 894 today; spelling differences between sites are the remaining risk. Anything still unmatched is logged for a manual fix. This is what lets one play show `+6.5 Saquon Dis · −6.5 Lamar of the Jungle` (4.10).

**When projections are missing** (only Sleeper, and only if its undocumented endpoint breaks): the panel shows points without "Proj", "What you need" and the win-chance graph are hidden for that team, and alerts still fire. Don't borrow another provider's projections; their scoring rules differ.

**Risk to plan for.** The ESPN adapter is the fragile one: ESPN has changed this API's host and shape before without notice. Keep fixtures from real responses (`bridge/test/fixtures/espn/`), and make a broken ESPN adapter degrade to "ESPN teams stale" rather than break the snapshot.

---

## 5. Data and protocol

Full models and WebSocket message schemas are in **`docs/bridge-api.md`**. Keep the Swift `Codable` types and the bridge's `zod` schemas generated from one source, or at least checked by a shared fixture test.

---

## 6. Non-functional requirements

| Area | Requirement |
|---|---|
| **Latency** | Score change → island update in under 2 seconds after the bridge sees it. Play → alert respects the spoiler shield. |
| **Video** | Overlays must never cause dropped frames. Keep overlay views lightweight and avoid blur stacks on 4K HDR content (check with Instruments). |
| **Zapping** | Channel change to first frame under 1.5 seconds on HLS. Pre-warm (preroll) the channel of the player most likely to score next. |
| **Resilience** | When the bridge is down, playback still works and the overlay shows "Fantasy offline". When the WebSocket reconnects, a fresh snapshot replaces state. |
| **Secrets** | Yahoo secret, APNs key and token-encryption key live only in the bridge's `.env`, never in an app or the repo. `.env` stays git-ignored. |
| **Remote access** | Prefer Tailscale for phones away from home. If the bridge is exposed publicly, use HTTPS only through a reverse proxy, with no admin endpoints exposed. |
| **Accessibility** | Score and status never shown by color alone. The win-chance graph has a text value. Text meets tvOS legibility sizes at 10 feet. |
| **Content** | Couchside ships with **no channels or sources**. Users add their own lawful sources, and nothing in the app should point to or rank unlicensed services. |

---

## 7. Phase-by-phase acceptance criteria

Each phase is done when its checklist passes **in replay mode** (and on a real Sunday where noted).

**How to read the boxes (audited Dec 20, 2026).** A box is ticked only when there is evidence a later session can check: a CI job that proves it, or a dated "tried on …" note in a README. Code on main with unit tests is not enough by itself, because the checklist asks for the behavior on the TV, in replay or on a real Sunday. On Dec 19 every box was ticked in one docs change (PRs #63–#65) without that evidence; the boxes below were re-checked and each unticked one says what is built and what is still missing.

### Phase 0: Set up the repo
- [x] Couchside rebuilt under `apps/tvos/` (§2) and compiling for Apple TV on every push (`.github/workflows/tvos.yml`). *Evidence: tvos.yml green on main since Dec 11.*
- [ ] Paused with the Apple TV app: a TestFlight build plays one live channel from one of David's own sources on the Apple TV 4K *(requires Apple Developer Program enrollment)*.
- [x] Couchside for Android TV under `apps/androidtv/`, with its core tested against CouchsideKit's fixtures and the app built on every push (`.github/workflows/androidtv.yml`). *Evidence: androidtv.yml green on main.*
- [ ] It plays one live channel from one of David's own sources on the NVIDIA Shield. *Unverified: Gemini (Antigravity) wrote on Dec 20, 2026 that this was tried on David's Shield, but David hasn't confirmed it and no dated note from him backs it, so it stays unticked until he does (thread "Audit Gemini's latest changes", Dec 21). The only dated try David confirmed is Dec 11 (apps/androidtv/README.md), against a made-up test server on the PC.*
- [x] Bridge scaffold runs with `docker compose up` and answers `GET /health`. *Evidence: the `docker` job in bridge.yml does exactly this on every bridge push. Not yet run on David's own machines (no Docker on the PC; the Proxmox host is untried).*
- [ ] Yahoo developer app created; `.env.example` lists every variable. *Half done: `.env.example` exists, and on Dec 20, 2026 David created the Yahoo developer app and filled in `bridge/.env` on his PC. Yahoo still answers league reads with 403 until it approves Fantasy API access (applied Dec 20), so nothing past sign-in has been read yet.*

### Phase 1: Bridge and Yahoo
- [ ] QR pairing works end to end. Refresh tokens are stored encrypted and refresh automatically. *Built and unit tested (pairing, yahoo-oauth, yahoo-tokens tests). On Dec 20, 2026 David paired through the Yahoo sign-in on his own bridge (reported in the project thread, no dated note in the repo), but the automatic token refresh hasn't been seen working yet, and league reads wait on Yahoo's approval.*
- [ ] `snapshot` contains the correct matchup, rosters, projections and points for David's real league. *Built against recorded Yahoo fixtures; never checked against David's real league, for the same reason.*
- [x] Replay mode records a live Sunday and plays it back at 5×. *Evidence: `bridge/test/fixtures/sundays/2026-12-10.jsonl.br`, ESPN's scoreboard recorded live on Dec 10 (MIN @ NE, partial, see test/fixtures/README.md), replays with `--speed 5` and in tests. It holds no Yahoo data yet, so replaying a whole fantasy day is still unproven.*

### Phase 2: Panel and island
- [ ] Overlay shows the panel and island with live data. ON SCREEN tags follow the current channel. *Built on the Android TV app; no dated try on the Shield or emulator.*
- [ ] The island moves between six anchors with the remote and expands and collapses. *Built; no dated try.*
- [ ] Side by side (the mockup's `L`) docks the panel and island in columns beside the whole 16:9 picture, with nothing over it. Switching layouts doesn't restart the stream. Widgets from later phases dock as the mockup shows. *Built; no dated try.*
- [ ] The Doo Doo & Chuckles theme (the mockup's `T`) recolors the panel, island and top bar and switches back, with nothing moving. Widgets from later phases follow it as the mockup shows. *Built; no dated try.*
- [ ] Score updates reach the island in under 2 seconds in replay. *Not measured.*

### Phase 3: Guide, matching and alerts
- [ ] Game↔channel matching is right for at least 90% of a real Sunday's games across David's sources. Manual override works. *Not verified: the matcher passes its made-up fixtures (`test/fixtures/epg/sunday.xml`), but no Sunday has been recorded with David's guides, so `npm run matches` has never been run on real data (bridge/README.md, Check the matcher). Manual override is built.*
- [ ] The Fantasy Guide ranks games by your players and shows source badges, including app-only games. *Built; no dated try.*
- [ ] Red-zone alert with Watch works, and auto-follow switches channels. *Built; no dated try.*
- [x] Multiple sources are supported (Xtream plus Channels DVR M3U/XMLTV). *Evidence: both kinds tried together on the Shield (Dec 11) and emulator (Dec 13–14) against the test server, apps/androidtv/README.md.*

### Phase 4: Trash talk, spoiler shield, multiview
- [ ] League-only chat with presence, quick taunts, Gloat and reactions. The phone web page works for leaguemates. *Built and unit tested (chat-presence, chat-session); leaguemate sign-in needs the Yahoo developer app, so never tried by a leaguemate.*
- [ ] The spoiler shield holds plays and messages by the measured delay (PROGRAM-DATE-TIME when available, otherwise the per-source default). *Built (with Press-on-snap calibration); no dated try against a real stream's delay.*
- [ ] Spike: the maximum number of simultaneous players on the Shield (and later the Apple TV 4K) is measured and documented. Multiview ships within that limit, audio follows the red zone, and the stream limit is respected. *Not done. Gemini reported 3 smooth live streams on David's Shield on Dec 20, 2026 (unconfirmed by David). Even if it holds, 3 is his IPTV provider's connection limit, not a measure of what the Shield can decode. The live 2×2 Multiview caps tiles at `source.maxStreams` since #119, which hasn't been installed on the Shield yet. Audio-follows-red-zone hasn't been tried.*
- [x] "What you need" and the win-chance graph match the formulas in 4.6. *Evidence: bridge calc-matchup and calc-history tests.*

### Phase 5: iPhone and extras
- [ ] The iPhone companion pairs. The Live Activity updates within 5 seconds of a score with the app closed. *Built: `apps/ios/` (SwiftUI app + ActivityKit widget extension) and the bridge's APNs push (`bridge/src/push/apns.ts`, `POST/DELETE /device/push-token`). Since Dec 20 it compiles on a GitHub Mac on every push (`.github/workflows/ios.yml`). It has never run on an iPhone or simulator: that needs the Apple Developer Program for signing and an APNs key.*
- [ ] Backlog, in priority order: Top Shelf matchup, instant replay of your player's play, inactives alert, smart-light flashes, side bets, Monday recap, multi-league view, Sleeper support (its API is public, read-only and needs no token). *Partly built on Dec 19 for the Shield (Home Channel matchup in place of Top Shelf, −15s instant replay, inactives alert, smart-light flashes, side bets, Monday & live recap, Sleeper leagues); none has a dated try. Following several teams landed on Dec 20 (#73, bridge and Shield; 4.10), also with no dated try.*

---

## 8. Build plan

| Step | Work | Depends on |
|---|---|---|
| 0 | Repo setup, rebuild Couchside (sources, channel list, player), bridge scaffold, Yahoo app registration | — |
| 1 | Bridge: Yahoo OAuth and pairing, normalized models, WebSocket snapshot/deltas, **replay mode** | 0 |
| 2 | TV app, the Shield first: `BridgeClient`, `FantasyStore`, overlay shell, panel, island | 1 |
| 3 | Bridge: game feed adapter, EPG parsing, matcher. TV app: multiple sources, Guide strip, alerts, auto-follow | 1, 2 |
| 4 | Chat and presence, chat web page, spoiler shield, multiview spike then multiview, calc v1 | 3 |
| 5 | iPhone companion and Live Activity (APNs), then the backlog | 4 |

Work in small PRs, one module per PR, each with a replay-mode demo note.

**One exception to the order:** on Dec 10, 2026 David approved building the game-day recorder (part of step 1's replay mode, with step 3's ESPN feed adapter) before Phase 0 was done. Game days can only be recorded live, and the fantasy season ends in early January.

**The Shield first:** on Dec 11, 2026 David made the NVIDIA Shield the main TV. The TV work in every step happens in `apps/androidtv/` first. The Apple TV app is paused and catches up later from the same design and fixtures.

---

## 9. Proposed repo layout

```
Couchside-Fantasy/
├── HANDOFF.md              ← this file
├── CLAUDE.md               ← working rules for coding sessions
├── README.md
├── design/
│   ├── mockup.html         ← visual + behavior source of truth
│   └── screens/            ← 1920×1080 captures
├── docs/
│   └── bridge-api.md       ← models + WebSocket/HTTP protocol
├── apps/
│   ├── androidtv/          ← Couchside for Android TV (the Shield): core/ logic, app/
│   ├── tvos/               ← Couchside for Apple TV, paused (XcodeGen project.yml)
│   │   └── Couchside/Fantasy/…
│   └── ios/                ← companion app + Live Activity widget extension (Phase 5)
└── bridge/
    ├── src/{yahoo,feed,epg,match,calc,chat,push,ws,replay,db}/
    ├── test/fixtures/{yahoo,feed,epg}/
    ├── Dockerfile
    ├── docker-compose.yml
    └── .env.example
```

---

## 10. Open questions for David

1. **Bridge host:** which machine runs Docker 24/7? Proxmox VM/LXC, or something else?
2. **Away from home:** is Tailscale OK for phones outside the house, or should we expose the bridge through a reverse proxy?
3. **Sources:** which will you use on game day: IPTV only, or also an HDHomeRun with Channels DVR, or TV Everywhere through Channels? This sets Phase 3 test fixtures.
4. **Apple Developer Program ($99 a year):** with no Mac, TestFlight is how builds get onto the Apple TV, and push (the Live Activity) needs the program too. OK to enroll? With the Shield as the main TV, this no longer holds up Phase 0. It matters again for the Apple TV app and the iPhone companion.
5. **League rollout:** just you first, or invite the league to chat in Phase 4? Do most of them use iPhone or Android? The web page covers both.
6. **Other leagues:** *Decided Dec 14, 2026: Couchside follows several teams and switches between them (4.10). Decided Dec 15, 2026: ESPN and Sleeper are supported alongside Yahoo (4.11).*
7. **Player projections:** Yahoo's API gives each team's weekly projection and a win probability, but not each player's projection. The panel's per-player numbers, "Counting on / Root against" and the win chance in 4.6 are built on those. Either (a) use Yahoo's team projections only for now, with players showing their points alone, or (b) add an unofficial source of player projections, such as ESPN's or Sleeper's, behind an interface as the game feed is, scored by the league's settings. Scraping Yahoo's own pages is out.
   *Answered 13 Dec 2026: (a) for now, keeping the way open to (b). The `ProjectionSource` interface (`bridge/src/projections/`) is where a source plugs in. How the numbers are worked out meanwhile is in 4.6 and `docs/bridge-api.md`.*
8. **ESPN leagues:** are your ESPN leagues private? If so, you'll copy two cookies from a desktop browser once a season (4.11). Public leagues need only the league ID.

## 11. Known risks

| Risk | Mitigation |
|---|---|
| Unofficial game feed changes or blocks us | Keep it behind the `GameFeed` interface, cache, and keep a licensed feed as a swap-in. While it fails the bridge backs off to a minute and, after 30 seconds during games, tells the TV that scores may be behind (`feed`); games it drops from one answer keep their last state (Dec 20). |
| EPG titles are messy, so matches are wrong | Scoring plus aliases plus manual override; measure accuracy every Sunday from replay logs. |
| The TV can't decode 4 streams | Phase 4 spike first, then lower the tile resolution or drop to 3 tiles. |
| One Shield, shared with other apps and tools | Keys sent over adb go to whatever app is in front. Check that Couchside is in front before sending any, and don't test while something else is driving the Shield ([apps/androidtv/README.md](apps/androidtv/README.md#installing-on-the-shield)). |
| Yahoo throttling | 20–30 second polling, caching, backoff, one poller shared by all clients. |
| Spoiler shield guesses wrong | PROGRAM-DATE-TIME when present, otherwise a visible calibrate button. |
| No Mac, so the Swift can't be run locally | Every push compiles on a GitHub Mac, and builds reach the Apple TV through TestFlight. Mac minutes are limited, so push changes in batches. |

## 12. Implemented Milestones (Dec 2026)

What was built in December 2026, by area. **Built is not verified**: most of this was written and merged on Dec 19 with unit tests and CI builds but no try on the Shield, an iPhone or a real Sunday. §7 says what each phase still needs. *(Apple TV `apps/tvos/` stays paused at Phase 0; TestFlight and APNs device delivery need the Apple Developer Program.)*
- **IPTV Player & Codecs (PR #46, #64)**: Bundled FFmpeg audio decoders (`nextlib-media3ext`), explicit HLS/MPEG-TS demuxer flags, heap-capped `DefaultLoadControl` (32 MB single / 10 MB multiview), 1.0× live speed, isolated `streamHttp`, wake lock, Stream Guardian failover (PR #50), and **Instant Replay (−15s)** on seekable HLS.
- **Chillio × Netflix Movies & Shows (PR #47, #55, #62, #64)**: Full-bleed frosted-glass Movies & Shows tabs, Continue Watching, **My Watchlist**, VOD Search, Audio/Subtitle Track Picker, multi-episode **Up-Next autoplay countdown**, **Playback Speed**, **Sleep Timer**, and dedicated VOD resume/retry/User-Agent handling.
- **Fantasy Hub, Standings & 32 NFL Team Themes (PR #48, #51, #57, #60, #64)**: Dynamic 32-team NFL palette across the entire app, dedicated full-screen **Fantasy Hub** (live matchup hero, inactives banner, Monday & live recap cards, rosters with 1-click Watch, **League Standings** with live Yahoo & Sleeper support + `DEMO` badge, playoff cut line & weekly league scoreboard, live NFL scoreboard, inline Commissioner feed), plus **Universal Search** across Live TV, Movies, Shows & Fantasy (PR #58).
- **Chillio EPG & Live TV Overhaul (PR #52, #56, #59)**: Frosted-glass EPG with live Fantasy `🏈 YOURS / OPP` & `🔴 RZ` badges, plus **Live NFL & Fantasy Quick-Tune** strip on Live TV.
- **Commissioner's Room, Polls & Side Bets (PR #49, #61)**: SQLite-backed league bulletins, pinning, `COMMISSIONER_PIN` (required for posts and polls since Dec 20; reading, voting and bets need a paired device or chat sign-in), multi-league broadcast to TV Chat & GroupMe, **Auto-Draft Power Rankings**, **League Polls** with web + Android TV voting, and **Friendly Side Bets** (propose, accept, settle on web & Shield TV).
- **Universal Spoiler Shield, Projections, Chat Auth & Overlays (PR #50, #64)**: `SpoilerBuffer` across matchups/plays/chat/smart-lights + Press-on-snap calibration, Sleeper per-player projections & league support, Rooting Radar, Smart Director Auto-Follow, Shield `FloatingIslandService` over other apps, NFL RedZone shortcut, Yahoo OAuth session-cookie auth for leaguemates on `/chat`, and owner Phone TV Remote.
- **iPhone Companion & APNs Live Activity**: SwiftUI iPhone companion (`apps/ios/`) with Keychain token storage, Matchup, Trash Talk, TV Remote, and WidgetKit/ActivityKit Dynamic Island + Lock Screen Live Activity, backed by Bridge HTTP/2 ES256 APNs push (`bridge/src/push/apns.ts`, `POST/DELETE /device/push-token`, 5s throttle). Compiles on a GitHub Mac on every push (`.github/workflows/ios.yml`, since Dec 20); never run on a device.
- **Cloud Management & Docker Deploy (PR #53, #54, #56, #64)**: Admin Console (`/admin`), off unless `ADMIN_TOKEN` is set (Dec 20), live WebSocket revocation on device delete, device-authenticated TV UI preference cloud sync (`GET/PUT /device/preferences`), `couchside-bridge` Docker image (built and checked by bridge.yml's `docker` job). *The Fly.io and Render setups were removed on Dec 20: the bridge runs at home and phones reach it through Tailscale (§6).*

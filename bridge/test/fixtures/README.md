# Test fixtures

Real-world samples that the bridge's tests run against. Scrub every file before adding it: no passwords, tokens, client secrets, or M3U and XMLTV URLs with credentials in them.

| Folder | What goes here | First needed |
|---|---|---|
| `yahoo/` | Yahoo Fantasy API responses: league, roster, matchup, player points | Phase 1 |
| `sundays/` | Game-day recordings from `npm run record`, one `<date>.jsonl.br` per day (see `src/replay/recording.ts`) | Phase 1, now |
| `feed/` | ESPN scoreboard answers, cut down to two games to stay small | Phase 1, now |
| `epg/` | XMLTV and M3U samples from each of your sources | Phase 3 |

Create each folder in the change that first uses it.

## What's here

- `sundays/2026-12-10.jsonl.br`: Thursday night's MIN @ NE, recorded live from 2:41 left in the second quarter to the final (298 updates, 47 KB). The laptop recording it slept from 10:17 to 11:23 PM ET, apart from moments at 10:45 and 11:11, so most of the fourth quarter is missing.
- `yahoo/oauth-*.json`: answers from Yahoo's token endpoint, made up in the shape of Yahoo's documented sample (no real tokens): a sign-in (`oauth-token`), a refresh with a new refresh token (`oauth-refresh`) and one without (`oauth-refresh-same-token`), and Yahoo turning a refresh token down (`oauth-invalid-grant`).
- `feed/espn-scoreboard-*.json`: single answers from the same night. Each keeps that game and the first Sunday game: `live` (a down in progress), `redzone` (MIN 1st & 10 at the NE 15), `kickoff` (ESPN's red-zone flag during a kickoff, which the adapter ignores), `half` and `final`.

# Test fixtures

Real-world samples that the bridge's tests run against. Scrub every file before adding it: no passwords, tokens, client secrets, or M3U and XMLTV URLs with credentials in them.

| Folder | What goes here | First needed |
|---|---|---|
| `yahoo/` | Yahoo Fantasy API responses: league, roster, matchup, player points | Phase 1 |
| `sundays/` | Game-day recordings from `npm run record`, one `<date>.jsonl.br` per day (see `src/replay/recording.ts`) | Phase 1, now |
| `feed/` | ESPN scoreboard answers, cut down to two games to stay small | Phase 1, now |
| `epg/` | XMLTV and M3U samples from each of your sources | Phase 3 |

Create each folder in the change that first uses it.

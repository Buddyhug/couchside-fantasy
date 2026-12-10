# Test fixtures

Real-world samples that the bridge's tests run against. Scrub every file before adding it: no passwords, tokens, client secrets, or M3U and XMLTV URLs with credentials in them.

| Folder | What goes here | First needed |
|---|---|---|
| `yahoo/` | Yahoo Fantasy API responses: league, roster, matchup, player points | Phase 1 |
| `sundays/` | Replay recordings of a whole game day, one `<date>.jsonl` per day | Phase 1 |
| `feed/` | Game feed scoreboard responses | Phase 3 |
| `epg/` | XMLTV and M3U samples from each of your sources | Phase 3 |

Create each folder in the change that first uses it.

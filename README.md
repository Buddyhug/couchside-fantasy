# Couchside Fantasy

A fantasy-football-first upgrade to **Couchside**, David's live-TV player for the NVIDIA Shield and Apple TV. While you watch, it shows your fantasy matchup, a floating score island, a Guide ranked by your players, red-zone alerts, league trash talk, Red Zone multiview and an iPhone Live Activity.

## Couchside 2.0

The [development overview](docs/couchside-2.0/README.md) links the TV prototype, playback work, Shield benchmark and test results. The physical Shield comparison is pending.

## What's in this folder

| Path | What it is |
|---|---|
| `HANDOFF.md` | **Start here.** The complete code handoff: scope, architecture, components, phases with checklists, open questions, risks. |
| `docs/bridge-api.md` | Data models and the WebSocket/HTTP protocol between the bridge server and the apps. |
| `bridge/` | The Fantasy Bridge server (TypeScript, Node 24). Phase 0 scaffold: `/health`, config, SQLite, Docker. See its README. |
| `apps/androidtv/` | Couchside for Android TV, for the NVIDIA Shield, the main TV since Dec 11, 2026. GitHub tests and builds it on every push. See its README. |
| `apps/tvos/` | Couchside for Apple TV, rebuilt after the original source was lost, and paused while the Shield comes first. GitHub's Macs compile it on every push. See its README. |
| `CLAUDE.md` | Working rules for coding sessions (Claude Code reads this automatically). |
| `design/mockup.html` | Interactive mockup. Open it in a browser and use the keys F, I, E, C, M, P, G, A, L and ←/→. |
| `design/screens/` | 1920×1080 captures: full overlay, island only, Red Zone multiview, side by side. |

## Starting a coding session

Open the repo in Claude Code and start with:

> Read HANDOFF.md and CLAUDE.md, then carry on from the first unchecked item in HANDOFF §7.

## About the game footage

The game in the mockup is a drawn stand-in so the overlay can be judged in context. In the app, the real video from your sources plays underneath.

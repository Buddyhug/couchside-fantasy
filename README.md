# Couchside Fantasy

A fantasy-football-first upgrade to **Couchside**, David's Apple TV live-TV player. While you watch, it shows your fantasy matchup, a floating score island, a Guide ranked by your players, red-zone alerts, league trash talk, Red Zone multiview and an iPhone Live Activity.

## What's in this folder

| Path | What it is |
|---|---|
| `HANDOFF.md` | **Start here.** The complete code handoff: scope, architecture, components, phases with checklists, open questions, risks. |
| `docs/bridge-api.md` | Data models and the WebSocket/HTTP protocol between the bridge server and the apps. |
| `bridge/` | The Fantasy Bridge server (TypeScript, Node 24). Phase 0 scaffold: `/health`, config, SQLite, Docker. See its README. |
| `CLAUDE.md` | Working rules for coding sessions (Claude Code reads this automatically). |
| `design/mockup.html` | Interactive mockup. Open it in a browser and use the keys F, I, E, C, M, P, G, A, L and ←/→. |
| `design/screens/` | 1920×1080 captures: full overlay, island only, Red Zone multiview, side by side. |

The existing Couchside Xcode project isn't included yet. Phase 0 adds it under `apps/tvos/`.

## Starting a coding session

Put this folder in a Git repo with the Couchside source under `apps/tvos/`, open it in Claude Code, and start with:

> Read HANDOFF.md and CLAUDE.md. Do Phase 0: scaffold `bridge/` (TypeScript, Fastify, ws, SQLite, Docker) with `/health`, `.env.example` and a test runner, and list anything in `apps/tvos/` that needs fixing before it builds. Stop at the Phase 0 checklist and report.

## About the game footage

The game in the mockup is a drawn stand-in so the overlay can be judged in context. In the app, the real video from your sources plays underneath.

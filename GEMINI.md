# Gemini: start here

This repo's working rules are in [CLAUDE.md](CLAUDE.md). They apply to every agent, Gemini included. Read these in order before changing anything:

1. [docs/NEXT-AGENT.md](docs/NEXT-AGENT.md): the current state, open PRs and next tasks.
2. [CLAUDE.md](CLAUDE.md): the rules and commands.
3. [HANDOFF.md](HANDOFF.md) and [docs/bridge-api.md](docs/bridge-api.md): the design and the protocol.

The short version:
- Never commit `.env`, `bridge/data/` or any secret.
- Merge only with green CI, one change per PR.
- The bridge only reads Yahoo, ESPN and Sleeper.
- Keep `docs/NEXT-AGENT.md` current in the same PR.

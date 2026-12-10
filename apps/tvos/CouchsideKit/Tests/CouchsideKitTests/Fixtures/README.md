# Test fixtures

Made-up responses shaped like real ones. Hosts are `example.com`, and logins are fake (`alice`, `not-a-real-password`).

Never put a real provider's address, login, M3U link or channel list here. If a real response shows a quirk worth testing, copy only its shape into a new fixture with made-up values.

| Folder | What's in it |
|---|---|
| `xtream/` | `player_api.php` answers: accounts (active, rejected, expired), live categories and live streams. They mix strings and numbers on purpose, the way real panels do. |

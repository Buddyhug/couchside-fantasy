# Test fixtures

Made-up responses shaped like real ones. Hosts are `example.com`, and logins are fake (`alice`, `not-a-real-password`).

Never put a real provider's address, login, M3U link or channel list here. If a real response shows a quirk worth testing, copy only its shape into a new fixture with made-up values.

| Folder | What's in it |
|---|---|
| `xtream/` | `player_api.php` answers: accounts (active, rejected, expired), live categories and live streams. They mix strings and numbers on purpose, the way real panels do. |
| `m3u/` | `channels-dvr.m3u`: a playlist shaped like Channels DVR's, on `dvr.example.com`. It has a guide address in its header, a group-title with a comma, a channel with no `tvg-id` and relative addresses, and an rtmp stream that has to be left out. |
| `xmltv/` | `channels-dvr.xml`: the guide for that playlist, set on Sunday 13 December 2026 like the Xtream guides. Ids differ in case from the playlist's, one channel only matches by name, and there's a time in -0500, a program with no stop time, a title in two languages, CDATA, and programs for a channel the guide doesn't list. |

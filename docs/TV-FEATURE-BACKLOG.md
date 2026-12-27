# Couchside 2.0 · Future TV features

Requested for a later feature milestone. Both items are deferred. Neither changes the Phase 1A reference or the measurements in progress.

## Return to live TV from any browsing screen

While a live feed is playing, double-tap Back or hold Back to return directly to the full-screen feed. This should work while browsing other screens, including the guide. Keep a single Back press for ordinary navigation.

- Reuse the active player and channel. Check that the shortcut causes no unnecessary prepare, extra provider connection or loss of the current feed.
- Reconcile the shortcut with the existing Play key in `Navigation.kt`, the full-screen Back behavior in `PlayerScreen.kt` and any open dialog, PIN prompt or text entry.
- Decide during feature design whether to preserve a paused or time-shifted position or jump to the live edge. Also decide the behavior while only on-demand content is playing.

## Filter by language

Let viewers filter the lineup by language, including English, Spanish and other available languages. Keep an easy way to show all languages.

- A language can span countries, and one channel can carry several audio languages. Keep this distinct from the existing country and folder filters in `ChannelFilter.kt`.
- During feature design, define the metadata priority and how to treat multilingual and unknown listings. Check the behavior in the guide, channel list and search. Decide separately whether the same filter should cover movies and series.

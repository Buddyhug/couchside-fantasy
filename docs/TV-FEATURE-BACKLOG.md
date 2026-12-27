# Couchside 2.0 · Future TV features

All eight requests are deferred until feature work resumes. The design questions below are open. The Phase 1A builds and measurements stay unchanged.

## Return to live TV from any browsing screen

While a live feed is playing, double-tap Back or hold Back to return directly to the full-screen feed. This should work while browsing other screens, including the guide. Keep a single Back press for ordinary navigation.

- Reuse the active player and channel. Check that the shortcut causes no unnecessary prepare, extra provider connection or loss of the current feed.
- Reconcile the shortcut with the existing Play key in `Navigation.kt`, the full-screen Back behavior in `PlayerScreen.kt` and any open dialog, PIN prompt or text entry.
- Decide during feature design whether to preserve a paused or time-shifted position or jump to the live edge. Also decide the behavior while only on-demand content is playing.

## Filter by language

Let viewers filter the lineup by language, including English, Spanish and other available languages. Keep an easy way to show all languages.

- A language can span countries, and one channel can carry several audio languages. Keep this distinct from the existing country and folder filters in `ChannelFilter.kt`.
- During feature design, define the metadata priority and how to treat multilingual and unknown listings. Check the behavior in the guide, channel list and search. Decide separately whether the same filter should cover movies and series.

## Collapse provider lists in Live TV

When more than one list is available, let viewers expand or collapse each provider’s lists under Live TV. Keep the single-list case simple. Decide whether to remember the expanded sections per profile and where focus returns when a section closes.

## Combine lists

Let viewers choose which lists appear together as one lineup. Keep the original lists available so the choice is reversible. Decide how to order categories, handle duplicates and preserve favorites when a provider refreshes or disappears.

## Hide lower-quality versions of the same channel

Offer an option to hide SD when HD is available, and hide both SD and HD when a 4K version is available. Consider intermediate quality levels such as Full HD.

- Check that the feeds carry the same programming, region, language and time delay before grouping them. Similar names alone are unreliable.
- Decide how to verify quality, reveal all versions and make a lower-quality feed accessible if the preferred one fails.

## Add custom feeds from services such as Trakt and TMDB

Let viewers add custom lists from supported services. Decide which list types to support, where they appear, how often to refresh them and how to match titles to the viewer’s own library. Handle missing titles and expired connections.

## Failure log

Give viewers a history of failures they can review after an incident. Decide whether to include playback, playlist imports, guide refreshes and other failures. Consider time, failure category and recovery outcome. Keep account details, stream addresses and raw error text out of the log.

## Cloud management

Explore managing Couchside remotely. Decide what viewers want to manage across devices, such as lineups, filters or settings. Define device authorization, revocation, offline behavior and conflict handling before choosing an architecture.

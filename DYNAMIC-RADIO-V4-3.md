# Dynamic Radio 4.3 — quality and continuation

Based on build #20 (Dynamic Radio 4.1). Retains native YouTube Music category endpoints, order, station reset, and first-page cache. Adds the planned 4.2 quality layer and 4.3 continuation improvements.

- Original: no MusicBrainz metadata checks; audio edition preferences still apply.
- Balanced (default): rejects metadata-supported incompatible genres; missing/ambiguous genre evidence is allowed and counted.
- Strict: requires matching genre evidence. Explicit native genre chips take precedence over the seed genre; mood/familiarity chips retain seed genre context.
- MusicBrainz is a metadata source, not a recommendation source. Bounded artist/recording searches, six-hour in-memory cache, 1.15 s request spacing, 30 s error cooldown. Only candidate and seed title/artist names are sent; no credentials or history. Artist and recording tags may be absent or wrong; this is not acoustic analysis, official-release verification, or proof that a recording is not a cover.
- Additional edition and generic-credit heuristics; preserves official remaster titles. A duplicate title with a different seed artist is treated as redundant in quality modes, not conclusive proof of a cover.
- Prefetch at most one continuation of the active category, with no cursor advance until consumed. Retry low queues up to twice per playback load. An exhausted cursor may refresh the same endpoint after a two-minute cooldown, at most two times without progress. Never fill from an unrelated filter. Reproduction cannot be guaranteed infinite if upstream results run out.
- Original queue, manual tracks, DJ, audio processing and other providers are unchanged. Real-device and live-service validation remain necessary.

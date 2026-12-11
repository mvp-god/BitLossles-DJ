# Smart Radio v2 experiment

An independent recommendation pipeline uses MusicBrainz recording search to identify the seed, ListenBrainz artist radio for candidates and listen-count popularity, and MusicBrainz release status plus genre/tag metadata for admission. BitChord song search is used for resolution, not recommendation. No credentials or paid AI API required. The current seed title and artist are sent to MusicBrainz; artist/recording identifiers are sent to ListenBrainz. Local history is used only to exclude heard songs in Discover.

External mode is enabled by default; users can explicitly switch back to the existing native engine in Smart Radio settings. No silent fallback to off-genre music. The external engine requires exact normalized title, artist credit, and matching album from an official release plus non-video catalogue metadata; this is not audio fingerprint verification or proof of original performance. Sparse genre or mood tags, ambiguous credits, and service limits can leave short or empty queues. External mode is experimental and requires real-device and live-provider validation. MusicBrainz calls are rate limited; candidate batches, lookups and request timeouts are bounded. Preserve manual queue and existing playback service behavior.

Audio Studio sliders preview locally and commit once on gesture completion, avoiding repeated playback parameter changes and preference writes. Full semitone range retained. Extreme pitch and device-specific behavior require verification; the crash cause is not established without Android logs.

Provider docs:
- https://listenbrainz.readthedocs.io/en/latest/users/api/core.html
- https://listenbrainz.readthedocs.io/en/latest/users/api/metadata.html
- https://musicbrainz.org/doc/MusicBrainz_API
- https://musicbrainz.org/doc/MusicBrainz_API/Rate_Limiting

# BitChord Adaptive Intelligence 7.1 experimental

Base: 7.0 commit 3a21bb0fd3ab5b25245ae66031dde40618b58c2e. The 7.0 branch and its ARM64 artifact remain intact.

- Calibrated ranking: subtract the model's neutral-input output and require exact hashed artist or track evidence before any personal boost. Unknown artists are not promoted by positive-only global bias. This is a conservative cold-start policy, not a claim of catalog-wide generalization.
- Confidence: no adjustment below three retained observations, gradual ramp to 30 and per-candidate support shrinkage. Hard cap +/-0.025; confidence is an evidence indicator, not accuracy.
- Context: train both context-free and contextual views, with exact-track and matching-seed evidence weighted more than artist-only evidence.
- Reversible local ratings: retain at most 256 qualified listens and 256 explicit labels per profile. A changed rating replaces the old label; neutral removes it; deterministic retraining uses current labels and retained listens. Disabling learning stops new evidence, while local rating changes can remove stale labels. Old evidence evicts at the bounds. Synced Drive ratings remain handled by existing preference filters; they are not imported into the neuronal ledger.
- New local preference namespace deliberately preserves v7.0 weights without pretending they can be reversed. 7.1 starts with zero neuronal observations; existing explicit musical preferences remain unchanged. Hashed IDs are local, not collision-proof or anonymization guarantees.
- Cache: ranked category previews are keyed by profile, rating snapshot and learning revision. Changed evidence invalidates old rankings; provider/page caches remain available. Freshly computed rows precede retained rows. An in-flight queue computation is not interrupted or retroactively reordered; it cannot store a preview with an outdated stamp.
- Existing genre/edition/category hard filters, native fallback, Soundalike, DJ playback and provider request behavior are unchanged.
- Seven regression tests cover positive-only bias, label replacement/removal, confidence, reconstruction, context, bounded evidence and cache isolation. Existing tests remain enabled.
- Device-side latency, battery use, real recommendations and end-to-end playback are not established by JVM tests. No pretrained audio embeddings or external model. Engine label 7.1; upstream Android app version metadata unchanged.

Build: devDebug ARM64 via GitHub Actions with unit tests before assembly, APK signature and archive checks.

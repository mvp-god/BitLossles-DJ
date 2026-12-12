# BitChord DJ 8.0 — Recovery Engine (experimental)

Base: verified 6.4 commit 55210e96e2b7c2a57cacbdce76a68c4e523b3815. All earlier branches are unchanged.

Quality-first ordering: reject known conflicts and covers; prioritize verified compatible genre, then corroborated unknowns, then provisional evidence. If the seed genre is known, a high position in only the native list does not by itself admit an unknown genre. Strict mode rejects all unknowns. Sparse metadata can reduce results; don't fill with incompatible music. Provider metadata is not an infallible genre classifier.

Within quality tier, category evidence precedes affinity band (0.025 width). Exposure penalty 0.004 per other category, capped at 0.012, and explicit like adjustment 0.003 operate only within a tier and affinity band. Known prioritizes history/likes, without misrepresenting provider familiarity as personal history. Discovery excludes local history and likes and prioritizes less familiar artists. Source generators are 6.4's YouTube Music/Main/Listeners; Best and neural training/inference are intentionally not ported yet. Existing explicit local/Drive preferences remain compatible. The 7.1/7.2 neural data is not erased, but not used by 8.0.

Cache: restore 4-track quick-hit threshold and 6.4 network time budgets; keep valid smaller previews when a fresh result is empty. Invalidate previews/tabs on changed profile or explicit ratings; recheck discovery history and dislikes on restoration. Category exposure stays session-local and bounded. Empty category preserves playback and identifies actual active category. Popularity chips hidden; mood categories still require native filter.

Performance: compute candidate deduplication and preliminary affinity once off the main thread, group contiguous automatic tail removal; retain durable 6.4 queue snapshot. Final metadata evidence read/rank and player operations remain on the existing dispatcher. No change to playback, DJ announcement pipeline or audio resolver.

Nine new deterministic regression tests: quality tier dominance, hard rejection, unknown evidence, bounded diversity, history/likes, four-track cache, one-pass scoring, safe grouped removal, popularity filtering. Existing 6.4 tests remain enabled. They do not establish real-device latency, category recall, or actual provider quality; verify with real Android replay of the Maná/Pedro Conga cases. No end-to-end device test was performed by CI.

# 6.4 category expansion and source provenance
- 6.3 screenshots: Todo restored 12, Similares 32 (substantial overlap), Conocidas 6, Populares 3. The 6.3 ordered category queues are unchanged.
- Similares and Por descubrir require specific Soundalike evidence or a true native filter. Main and Listeners neighbor evidence is stored separately.
- Request Soundalike k=50 (documented maximum) rather than 20, retain existing six-second request spacing and bounded resolution deadlines. Reuse exact audio catalogue rows already in cached native pages. Empty API answers are not cached globally.
- When a native filtered stream ends, expand using one compatible accepted anchor and its own same-label filter. New rows require root genre match or root artist-circle evidence; known genre conflict is never overridden. Never use the general radio as fake Popular results. Limited by available verified candidates.
- An empty manual append allows bounded automatic refill rather than latching the seed. No changes to ratings, Drive, playback provider or DJ.
- Added regression tests for category membership, expansion source provenance and genre constraints. Actual APK, latency, queue quantity and coherence need device validation. Provider benchmark is independent; no new unverified third-party provider added to APK.

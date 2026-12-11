# Smart Radio Infinite

Seven filters; Known removed. Fixed original seed and server-provided continuation; no arbitrary history seeds. Native category chip when recognized, otherwise mood uses intersection of radio with curated category playlists; popular uses intersection with artist landing shelves; discovery excludes available listening history. No claims of exact genre or endless results; if exhausted retains previous queue. 20 pending target, more button adds up to 60. Native category payload support experimental. No changes to FM module. Requires device verification.

## Stability patch
Indexed recording matching, background ranking, short mood request budget and visited pagination tokens. No off-category fallback. Device crash cause not confirmed without logcat.

## Studio Audio Priority
Independent persisted settings for studio preference, music videos, live editions and remixes. Applied to personal radio initial batches and subsequent recommendations across modes. Exact recording match required for video conversion; bounded requests; metadata classification is best-effort. No changes to the current track or manual queue; reselect filter to rebuild upcoming automatic suggestions. Party retains upstream behavior.

## Popular quality patch
Dedicated bounded Populares pipeline. Uses original-radio evidence, original artist's explicit genre hints and genre-hit playlist titles; validates playlist overlap before admission. If no genre evidence, conservatively uses seed artist's top songs only. Audio pairs requested up front; counts playable results, expands short batches and retains existing settings. Genre and popularity are metadata estimates, not verified acoustic labels or global charts.

## Simplified radio and FM recovery
Populares removed from UI, enum, engine and tests. Six modes remain. FM announcement eligibility is tracked by queue entry; failed or interrupted synthesis can retry, and separate automatic diagnostic reports blocking conditions including bit-perfect. No automatic change to bit-perfect settings.

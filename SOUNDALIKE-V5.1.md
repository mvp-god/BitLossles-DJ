# Soundalike 5.1 continuity regression
- Queue taps preserve the station and all other upcoming rows for Soundalike only.
- Automatic preload behind bounded context; quick initial Listeners batch (up to six), then full fusion.
- Explicit start cancels obsolete jobs. One bounded retry on empty initial response.
- Conocidas contains only Listeners-supported tracks, not a real popularity measurement. Discovery and similar require Main confidence >=70 or cross-list support, a heuristic (not verified genre).
- No changes to audio providers or DJ code. Actual on-device behavior and wider genres need validation.

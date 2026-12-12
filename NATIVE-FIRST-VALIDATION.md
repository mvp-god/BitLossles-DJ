# Native First validation – experimental, not an APK release

Base: 8.0 / 09cfcc757163e33dbeea8b664bffafdcb474e784. This branch isolates the first-batch hypothesis. Native results are returned in source order when the category is native and strict genre is off, with a four-second provider budget and cached eligibility checks. Empty results continue through the existing fallback; cancellation is preserved. This is not the final simplification of the entire radio pipeline.

The existing refill path, local Soundalike categories, strict genre, audio studio, DJ, and manual queue handling remain unchanged. CI runs the existing Android JVM unit suite, plus five first-batch tests, without packaging an APK. It cannot establish real-device latency or provider recommendation quality.

Release gates still pending: measure cold/warm first visible list P50/P95; per-provider timings and errors; compare top-10 genre relevance and category distinction against 6.4/8.0; verify rapid song/category change, manual queues, DJ announcements, Audio Studio and playback on Android. No credentials or user listening data are required for these synthetic unit cases.

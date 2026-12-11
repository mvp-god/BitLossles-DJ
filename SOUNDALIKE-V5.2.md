# Continuous radio 5.2
- AutoPlay initial target 30 pending, first fast batch then bounded refill waves. On each playback transition the existing queue refills; scroll and manual load retain the active category. Existing MAX_PENDING 60 is an in-memory window, not a lifetime limit.
- Root station persists. One extra accepted root-circle anchor per refill wave, current queued song prioritized. Novel artists need corroboration from two distinct root-circle artists; Main-only expansion requires match >=70. These are affinity heuristics, not verified genre or popularity.
- Root and expanded candidates deduplicate against live queue and bounded recent history. API cache, 6 second spacing, 429 cooldown retained; bounded attempts, no tight polling or silent unrelated fallback.
- When the catalog or service has no valid candidates the queue can still run out. No mathematical infinity or guarantee of uninterrupted playback.
- No changes to audio providers or DJ. Unit tests cover expansion eligibility; real device, sustained playback and larger catalog validation remain necessary.

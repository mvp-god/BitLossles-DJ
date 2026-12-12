# BitChord DJ 9.0 — native first candidate

Base: validated audit/native-first-v9 commit cc46d54e7dbc8102da3ae0380ec223ead43950d7. No changes to playback service, DJ, audio studio, DSP, or existing backup branches.

Native general/explicit categories (non-strict hybrid): cache partials are usable, native first applies to initial load and refill, valid playable rows do not wait for secondary providers or extra video conversion/continuation. Soundalike is a fallback; strict and local synthetic categories retain existing evidence pipeline. Reuses the existing recording index for duplicate filtering, hybrid source matching and category restoration. Studio tracks are preferred before audio/video deduplication. No new recommendation model or additional service.

Automated gates: full JVM unit suite, required regression cases verified in XML before packaging, ARM64 signature and archive checks. The APK is a debug candidate, not a certified stable release. No live-provider latency/quality comparison, authenticated Google test, device UI/ANR or DJ/audio playback verification is established by these tests. Popular stays disabled pending real native-category verification. Existing legacy classes remain where referenced or not proven unused.

# 6.3 ordered category queue restoration
- Preserve actual pending tail per active station/category/audio policy/profile, not just candidate previews. Restore order; recheck played, duplicates, dislikes, audio editions and known genre conflict. New seed clears tab state.
- Keep previously selected category while a cold request is pending; cancel obsolete switches. Return to a saved tab without new network work before publishing the tail. Unplayed recommendations no longer pollute hybrid session playback history.
- Conocidas requires Listeners evidence or genuine native familiarity-filter rows; Populares/moods require native category membership. If no eligible rows, retain prior queue/category, never silently relabel.
- Fast path uses resolved Soundalike candidates for native category requests and for sufficiently warm local categories; full AutoPlay replenishment retains both providers. Cold category budget 18s, no second synchronous attempt. Avoid scroll-triggered overfetch at >=30 queued tracks.
- Existing genre checks, rating storage and locutor unchanged. Actual timings and device queue behavior pending.

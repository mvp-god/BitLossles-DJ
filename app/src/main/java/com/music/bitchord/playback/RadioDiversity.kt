package com.music.bitchord.playback

/** Stable score computation and soft, bounded cross-category diversity. */
internal object RadioDiversity {
    const val MAX_EXPOSURES_PER_CATEGORY=60
    fun recordingKey(artist:String,title:String)=SoundalikeRules.key(artist)+"|"+SoundalikeRules.key(title)
    fun <T> rank(rows:List<T>,score:(T)->Double):List<T> =
        rows.map { it to score(it) }.sortedByDescending { it.second }.map { it.first }
    fun penalty(exposures:Int):Double = if(exposures<=0) 0.0 else 0.10+0.035*(exposures-1).coerceAtMost(3)
    fun familiarity(category:String,heard:Boolean,artistHeard:Boolean,liked:Boolean):Double = when(category) {
        "sa-known" -> (if(heard) 0.12 else 0.0)+(if(liked) 0.06 else 0.0)+(if(artistHeard) 0.025 else 0.0)
        "sa-discover" -> if(heard || liked) -0.20 else if(artistHeard) -0.04 else 0.02
        else -> 0.0
    }
    fun <T> preferUnexposed(rows:List<T>,exposures:(T)->Int):List<T> =
        rows.map { it to exposures(it) }.sortedBy { it.second }.map { it.first }
    // Descending contiguous ranges preserve indices while removing the old automatic tail.
    fun removalRanges(indices:List<Int>):List<IntRange> {
        val sorted=indices.distinct().sortedDescending()
        val ranges=ArrayList<IntRange>()
        var end=sorted.firstOrNull() ?: return emptyList()
        var start=end
        for(i in sorted.drop(1)) {
            if(i==start-1) start=i else { ranges.add(start..end); start=i; end=i }
        }
        ranges.add(start..end)
        return ranges
    }
    fun isPopular(label:String):Boolean = label in setOf("popular","populares","hits","popular songs","canciones populares","top hits","trending","tendencias")
}

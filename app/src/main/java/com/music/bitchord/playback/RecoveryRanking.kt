package com.music.bitchord.playback

/** Quality is lexicographic, not a penalty competing with provider evidence. */
internal object RecoveryRanking {
    const val MATCH=3
    const val CORROBORATED=2
    const val PROVISIONAL=1
    const val REJECT=0

    fun quality(verdict:RadioQualityRules.Verdict,strict:Boolean,seedKnown:Boolean,
        consensus:Boolean,sameArtist:Boolean,rootedNative:Boolean,sharedArtist:Boolean):Int =
        when(verdict) {
            RadioQualityRules.Verdict.MISMATCH -> REJECT
            RadioQualityRules.Verdict.MATCH -> MATCH
            RadioQualityRules.Verdict.UNKNOWN -> when {
                strict -> REJECT
                sameArtist || consensus -> CORROBORATED
                sharedArtist || (!seedKnown && rootedNative) -> PROVISIONAL
                else -> REJECT
            }
        }

    fun categoryPriority(category:String,heard:Boolean,liked:Boolean,artistHeard:Boolean):Int =
        when(category) {
            "sa-known" -> if(heard || liked) 1 else 0
            "sa-discover" -> if(!artistHeard) 1 else 0
            else -> 0
        }

    fun allowsDiscovery(heard:Boolean,liked:Boolean)=!heard && !liked
    fun cacheReady(size:Int,limit:Int)=limit>0 && size>=minOf(4,limit)
    fun isPopular(label:String)=label in setOf("popular","populares","hits","popular songs","canciones populares","top hits","trending","tendencias")
    fun key(artist:String,title:String)=SoundalikeRules.key(artist)+"|"+SoundalikeRules.key(title)

    internal data class Evidence(val quality:Int,val affinity:Double,val categoryPriority:Int=0,
        val exposures:Int=0,val liked:Boolean=false) {
        val band:Int get()=(affinity.coerceAtLeast(0.0)/0.025).toInt()
        val adjusted:Double get()=affinity+(if(liked) 0.003 else 0.0)-
            0.004*exposures.coerceIn(0,3)
    }

    /** Evaluate once; diversity cannot move a row across a quality or affinity tier. */
    fun <T> rank(rows:List<T>,evidence:(T)->Evidence):List<T> =
        rows.map { it to evidence(it) }.filter { it.second.quality>REJECT }
            .sortedWith(compareByDescending<Pair<T,Evidence>> { it.second.quality }
                .thenByDescending { it.second.categoryPriority }
                .thenByDescending { it.second.band }
                .thenByDescending { it.second.adjusted }).map { it.first }

    /** Batch removal preserves manual and current entries, and avoids index shifts. */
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
}

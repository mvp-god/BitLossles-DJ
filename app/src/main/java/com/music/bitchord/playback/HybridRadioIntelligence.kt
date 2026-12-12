package com.music.bitchord.playback

import com.music.bitchord.data.RadioPreferenceMemory
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive

internal object HybridRadioIntelligence {
    // Native radio is rooted at the station's seed, not a global search.
    // High-ranked native candidates are provisional affinity evidence, never
    // genre verification. Known conflicts and strict unknowns remain excluded.
    fun admits(verdict:RadioQualityRules.Verdict, strict:Boolean, consensus:Boolean, sameArtist:Boolean,
        rootedNative:Boolean=false, sharedArtist:Boolean=false):Boolean =
        when(verdict) {
            RadioQualityRules.Verdict.MISMATCH -> false
            RadioQualityRules.Verdict.MATCH -> true
            RadioQualityRules.Verdict.UNKNOWN -> !strict && (consensus || sameArtist || rootedNative || sharedArtist)
        }

    fun cachedStillEligible(seed:Song,song:Song,policy:SmartRadioAudioPolicy):Boolean {
        val evidence=NativeRadioMetadata.evidence(song)
        val verdict=RadioQualityRules.compare(NativeRadioMetadata.evidence(seed).genres,evidence.genres,RadioCoherence.STRICT)
        return !evidence.cover && verdict!=RadioQualityRules.Verdict.MISMATCH &&
            (!policy.strictGenre || verdict==RadioQualityRules.Verdict.MATCH)
    }

    fun categoryEligible(category:String,nativeCategory:Boolean,nativeFiltered:Boolean,
        nativeEvidence:Boolean,soundalikeEvidence:Boolean):Boolean = when {
        nativeCategory -> nativeFiltered && nativeEvidence
        category in setOf("sa-known","sa-similar","sa-discover") -> soundalikeEvidence || (nativeFiltered && nativeEvidence)
        else -> true
    }

    /** Expansion stays in the original station's artist circle unless genre evidence verifies a new artist. */
    fun expansionAllowed(verdict:RadioQualityRules.Verdict,inRootCircle:Boolean,strict:Boolean):Boolean =
        verdict==RadioQualityRules.Verdict.MATCH ||
            (verdict==RadioQualityRules.Verdict.UNKNOWN && inRootCircle && !strict)

    fun expansionAllowed(seed:Song,song:Song,rootArtists:Set<String>,policy:SmartRadioAudioPolicy):Boolean {
        val e=NativeRadioMetadata.evidence(song)
        val verdict=RadioQualityRules.compare(NativeRadioMetadata.evidence(seed).genres,e.genres,RadioCoherence.STRICT)
        return !e.cover && expansionAllowed(verdict,SoundalikeRules.key(song.artist) in rootArtists,policy.strictGenre)
    }

    suspend fun select(seed:Song,native:List<Song>,similar:List<Song>,existing:List<Song>,disliked:Set<String>,
        category:String,policy:SmartRadioAudioPolicy,limit:Int,nativeCategory:Boolean,quickStart:Boolean=false,
        nativeFiltered:Boolean=false, familiarTracks:List<Song> = emptyList(),
        exposure:Map<String,Int> = emptyMap()):List<Song> {
        if(limit<=0) return emptyList()
        data class Row(val song:Song,var n:Int?=null,var s:Int?=null)
        val candidates=withContext(Dispatchers.Default) {
        val workContext=coroutineContext
        val blocked=SmartRadioRanker.RecordingIndex(existing+seed)
        val rowIndex=SmartRadioRanker.RecordingIndex(emptyList())
        val rows=mutableListOf<Row>()
        fun insert(song:Song,index:Int,fromNative:Boolean) {
            workContext.ensureActive()
            if(song.videoId in disliked || RadioPreferenceMemory.blocked(song) ||
                !policy.acceptsEdition(song) || (!policy.allowVideos && policy.isVideo(song)) ||
                !SoundalikeRules.allowed(seed,SoundalikeTrack(song.title,song.artist),policy) ||
                blocked.contains(song)) return
            val row=rows.getOrNull(rowIndex.rank(song)) ?: Row(song).also { rows.add(it); rowIndex.add(song) }
            if(fromNative) { if(row.n==null) row.n=index } else { if(row.s==null) row.s=index }
        }
        native.forEachIndexed { i,t -> insert(t,i,true) }
        similar.forEachIndexed { i,t -> insert(t,i,false) }
        val familiarIds=familiarTracks.map { RecoveryRanking.key(it.artist,it.title) }.toHashSet()
        val ratings=HashMap<String,LikeStatus>()
        fun liked(r:Row)=ratings.getOrPut(r.song.videoId) { RadioPreferenceMemory.rating(r.song) }==LikeStatus.LIKE
        fun heard(r:Row)=RecoveryRanking.key(r.song.artist,r.song.title) in familiarIds
        rows.filter { r ->
            workContext.ensureActive()
            val known=category=="sa-known" && !nativeCategory && r.n!=null && (heard(r) || liked(r))
            (known || categoryEligible(category,nativeCategory,nativeFiltered,r.n!=null,r.s!=null)) &&
                (category!="sa-discover" || RecoveryRanking.allowsDiscovery(heard(r),liked(r)))
        }
        }
        val weights=when(category) {
            "sa-known" -> .75 to .25
            "sa-similar","sa-discover" -> .35 to .65
            else -> .60 to .40
        }
        fun affinity(r:Row):Double =
            (r.n?.let { weights.first/(8+it) }?:0.0)+(r.s?.let { weights.second/(8+it) }?:0.0)+
            (if(r.n!=null && r.s!=null) .12 else 0.0)
        val preliminary=withContext(Dispatchers.Default) {
            candidates.map { it to affinity(it) }.sortedByDescending { it.second }
        }
        val nativeArtists=native.map { SoundalikeRules.key(it.artist) }.filter { it.isNotBlank() }.toSet()
        val similarArtists=similar.map { SoundalikeRules.key(it.artist) }.filter { it.isNotBlank() }.toSet()
        val sharedArtists=nativeArtists.intersect(similarArtists)
        // Artist metadata covers more candidates per request. A slow lookup
        // never consumes the complete provider budget or discards its rows.
        withTimeoutOrNull(if(quickStart && !policy.strictGenre) 1800L else if(quickStart) 3500L else 6500L) {
            NativeRadioMetadata.artists(listOf(seed)+preliminary.map { it.first.song })
            if(!quickStart || policy.strictGenre) {
                NativeRadioMetadata.recordings(listOf(seed)+preliminary.take(5).map { it.first.song })
                NativeRadioMetadata.artists(preliminary.map { it.first.song })
            }
        }
        val root=NativeRadioMetadata.evidence(seed).genres
        val familiarIds=familiarTracks.map { RecoveryRanking.key(it.artist,it.title) }.toHashSet()
        val familiarArtists=familiarTracks.map { SoundalikeRules.key(it.artist) }.toHashSet()
        val seedArtist=SoundalikeRules.key(seed.artist)
        val ranked=RecoveryRanking.rank(preliminary) { (r,score) ->
            val song=r.song
            val e=NativeRadioMetadata.evidence(song)
            val verdict=RadioQualityRules.compare(root,e.genres,RadioCoherence.STRICT)
            val artist=SoundalikeRules.key(song.artist)
            val tier=if(e.cover) RecoveryRanking.REJECT else RecoveryRanking.quality(
                verdict,policy.strictGenre,root.isNotEmpty(),r.n!=null && r.s!=null,
                artist.isNotBlank() && artist==seedArtist,
                r.n?.let { it<24 || nativeFiltered }==true,artist in sharedArtists)
            val key=RecoveryRanking.key(song.artist,song.title)
            val liked=RadioPreferenceMemory.rating(song)==LikeStatus.LIKE
            RecoveryRanking.Evidence(tier,score,
                RecoveryRanking.categoryPriority(category,key in familiarIds,liked,artist in familiarArtists),
                exposure[key]?:0,liked)
        }
        val selected=mutableListOf<Song>()
        val count=hashMapOf<String,Int>()
        for((r,_) in ranked) {
            if(selected.size>=limit) break
            val song=r.song
            val artist=SoundalikeRules.key(song.artist)
            if((count[artist]?:0)>=4 || RadioPreferenceMemory.blocked(song)) continue
            if(category=="sa-discover" && !RecoveryRanking.allowsDiscovery(
                RecoveryRanking.key(song.artist,song.title) in familiarIds,
                RadioPreferenceMemory.rating(song)==LikeStatus.LIKE)) continue
            count[artist]=(count[artist]?:0)+1
            selected.add(song)
        }
        return selected
    }
}

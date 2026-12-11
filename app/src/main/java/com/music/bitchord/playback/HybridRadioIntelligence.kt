package com.music.bitchord.playback

import com.music.bitchord.data.RadioPreferenceMemory
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.withTimeoutOrNull

internal object HybridRadioIntelligence {
    // Unknown genre is never presented as verified. In balanced mode it
    // requires corroboration or the same artist; strict mode requires metadata.
    fun admits(verdict:RadioQualityRules.Verdict, strict:Boolean, consensus:Boolean, sameArtist:Boolean):Boolean =
        when(verdict) {
            RadioQualityRules.Verdict.MISMATCH -> false
            RadioQualityRules.Verdict.MATCH -> true
            RadioQualityRules.Verdict.UNKNOWN -> !strict && (consensus || sameArtist)
        }

    suspend fun select(seed:Song,native:List<Song>,similar:List<Song>,existing:List<Song>,disliked:Set<String>,
        category:String,policy:SmartRadioAudioPolicy,limit:Int,nativeCategory:Boolean):List<Song> {
        if(limit<=0) return emptyList()
        data class Row(val song:Song,var n:Int?=null,var s:Int?=null)
        val rows=mutableListOf<Row>()
        fun insert(song:Song,index:Int,fromNative:Boolean) {
            if(song.videoId in disliked || RadioPreferenceMemory.blocked(song) ||
                !policy.acceptsEdition(song) || (!policy.allowVideos && policy.isVideo(song)) ||
                !SoundalikeRules.allowed(seed,SoundalikeTrack(song.title,song.artist),policy) ||
                (existing+seed).any { QueueBuilder.isSameRecording(it,song) }) return
            val row=rows.firstOrNull { QueueBuilder.isSameRecording(it.song,song) } ?: Row(song).also { rows.add(it) }
            if(fromNative) { if(row.n==null) row.n=index } else { if(row.s==null) row.s=index }
        }
        native.forEachIndexed { i,t -> insert(t,i,true) }
        similar.forEachIndexed { i,t -> insert(t,i,false) }
        val weights=when(category) {
            "sa-known" -> .75 to .25
            "sa-similar","sa-discover" -> .35 to .65
            else -> .60 to .40
        }
        fun score(r:Row):Double =
            (r.n?.let { weights.first/(8+it) }?:0.0)+(r.s?.let { weights.second/(8+it) }?:0.0)+
            (if(r.n!=null && r.s!=null) .12 else 0.0)+
            (if(RadioPreferenceMemory.rating(r.song)==LikeStatus.LIKE) .025 else 0.0)
        val ordered=rows.filter { !nativeCategory || it.n!=null }.sortedByDescending(::score)
        // One bounded metadata wave, recording first. No user data or ratings
        // sent to this public metadata service; tags may be absent/ambiguous.
        withTimeoutOrNull(8500L) {
            NativeRadioMetadata.recordings(listOf(seed)+ordered.take(5).map { it.song })
            NativeRadioMetadata.artists(listOf(seed)+ordered.map { it.song })
            NativeRadioMetadata.artists(ordered.map { it.song })
        }
        val root=NativeRadioMetadata.evidence(seed).genres
        val selected=mutableListOf<Song>()
        val count=hashMapOf<String,Int>()
        for(r in ordered) {
            if(selected.size>=limit) break
            val song=r.song
            val e=NativeRadioMetadata.evidence(song)
            val verdict=RadioQualityRules.compare(root,e.genres,RadioCoherence.STRICT)
            val artist=SoundalikeRules.key(song.artist)
            if(e.cover || !admits(verdict,policy.strictGenre,r.n!=null && r.s!=null,
                artist.isNotBlank() && artist==SoundalikeRules.key(seed.artist))) continue
            if((count[artist]?:0)>=2 || RadioPreferenceMemory.blocked(song)) continue
            count[artist]=(count[artist]?:0)+1
            selected.add(song)
        }
        return selected
    }
}

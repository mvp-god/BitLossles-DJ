package com.music.bitchord.playback

/** Bounded local evidence, with replaceable explicit feedback. No raw titles or account data. */
internal data class AdaptiveEvidence(val artist:Int,val track:Int,val context:Int,val previous:Int,
    val target:Double,val explicit:Boolean)

internal class AdaptiveFeedbackLedger {
    companion object {
        const val MAX_LISTENS=256
        const val MAX_RATINGS=256
        const val MAX_ADJUSTMENT=0.025
    }
    private val listens=ArrayDeque<AdaptiveEvidence>()
    private val ratings=LinkedHashMap<Int,AdaptiveEvidence>()
    var recent:Int=0
        private set
    var previous:Int=0
        private set
    private var cached:Snapshot?=null
    val count:Int get()=listens.size+ratings.size
    fun events():List<AdaptiveEvidence> = listens.toList()+ratings.values
    fun restore(events:List<AdaptiveEvidence>,recent:Int,previous:Int) {
        listens.clear()
        ratings.clear()
        events.filter { it.target.isFinite() && it.target in 0.0..1.0 }.forEach {
            if(it.explicit) putRating(it) else append(it)
        }
        this.recent=recent
        this.previous=previous
        cached=null
    }
    private fun append(e:AdaptiveEvidence) {
        listens.addLast(e)
        while(listens.size>MAX_LISTENS) listens.removeFirst()
    }
    private fun putRating(e:AdaptiveEvidence) {
        ratings.remove(e.track)
        ratings[e.track]=e
        while(ratings.size>MAX_RATINGS) ratings.remove(ratings.keys.first())
    }
    fun listen(artist:Int,track:Int) {
        append(AdaptiveEvidence(artist,track,recent,previous,0.72,false))
        previous=recent
        recent=artist
        cached=null
    }
    /** Null removes the previous explicit label, without erasing genuine listens. */
    fun feedback(artist:Int,track:Int,target:Double?):Boolean {
        if(target==null) {
            if(ratings.remove(track)==null) return false
        } else {
            if(!target.isFinite() || target !in 0.0..1.0) return false
            val old=ratings[track]
            if(old!=null && old.target==target && old.artist==artist) return false
            putRating(AdaptiveEvidence(artist,track,recent,previous,target,true))
        }
        cached=null
        return true
    }
    fun detachedCopy():AdaptiveFeedbackLedger = AdaptiveFeedbackLedger().also { it.restore(events(),recent,previous) }
    fun snapshot():Snapshot {
        cached?.let { return it }
        val events=events()
        val model=AdaptiveRadioModel()
        // Train context-free and contextual views; explicit labels supersede older labels.
        for(e in events) {
            val weight=if(e.explicit) 1.0 else 0.45
            model.train(AdaptiveRadioModel.features(e.artist,e.track,0,0),e.target,weight)
            if(e.context!=0 || e.previous!=0)
                model.train(AdaptiveRadioModel.features(e.artist,e.track,e.context,e.previous),e.target,weight)
        }
        return Snapshot(model,events,recent,previous).also { cached=it }
    }
    internal class Snapshot(private val model:AdaptiveRadioModel,private val events:List<AdaptiveEvidence>,
        private val recent:Int,private val previous:Int) {
        private val byArtist=events.groupBy { it.artist }
        private val byTrack=events.groupBy { it.track }
        private val neutral=model.score(DoubleArray(AdaptiveRadioModel.INPUTS))
        val confidence:Double get()=(events.size/30.0).coerceIn(0.0,1.0)
        fun adjustment(seed:Int,artist:Int,track:Int):Double {
            if(events.size<3) return 0.0
            val matching=byArtist[artist].orEmpty()+byTrack[track].orEmpty().filter { it.artist!=artist }
            // No promotion for unobserved identities merely because the MLP bias rose.
            if(matching.isEmpty()) return 0.0
            val prior=if(seed==recent) previous else recent
            val contextFree=model.score(AdaptiveRadioModel.features(artist,track,0,0))
            val contextual=model.score(AdaptiveRadioModel.features(artist,track,seed,prior))
            val neural=((contextFree*0.6+contextual*0.4)-neutral).coerceIn(-0.5,0.5)*2
            var sum=0.0
            var mass=0.0
            for(e in matching) {
                val identity=if(e.track==track) 1.0 else 0.45
                val context=if(seed!=0 && e.context==seed) 1.4 else 1.0
                val weight=identity*context*(if(e.explicit) 3.0 else 0.4)
                sum+=(e.target-0.5)*2*weight
                mass+=weight
            }
            val direct=(sum/(mass+2.0)).coerceIn(-1.0,1.0)
            val support=(mass/5.0).coerceIn(0.0,1.0)
            return ((0.65*direct+0.35*neural)*confidence*support*MAX_ADJUSTMENT)
                .coerceIn(-MAX_ADJUSTMENT,MAX_ADJUSTMENT)
        }
    }
}

/** A preview must have the same profile, ratings and learning revision as its computation. */
internal data class AdaptiveCacheStamp(val profile:String,val revision:Long,val ratings:Map<*,*>)

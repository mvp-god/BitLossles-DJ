package com.music.bitchord.playback

import kotlin.math.exp
import kotlin.math.sqrt
import kotlin.math.tanh

/** Compact two-layer MLP trained with local feedback; no external model or training service. */
internal class AdaptiveRadioModel(initial:DoubleArray?=null, samples:Int=0) {
    companion object {
        const val INPUTS=96
        const val HIDDEN=8
        const val SIZE=INPUTS*HIDDEN+HIDDEN+HIDDEN+1
        private const val BIAS=INPUTS*HIDDEN
        private const val OUT=BIAS+HIDDEN
        private const val OUT_BIAS=OUT+HIDDEN
        fun features(artist:Int,track:Int,context:Int,previous:Int):DoubleArray {
            val v=DoubleArray(INPUTS)
            fun add(key:String,weight:Double) {
                val hash=key.hashCode()
                val index=(hash and Int.MAX_VALUE)%INPUTS
                v[index]+=if(hash<0) -weight else weight
            }
            add("artist:$artist",1.0)
            add("track:$track",0.8)
            if(context!=0) add("pair:$context:$artist",1.0)
            if(previous!=0) add("prev:$previous:$artist",0.5)
            val norm=sqrt(v.sumOf { it*it }).coerceAtLeast(1.0)
            return DoubleArray(INPUTS) { v[it]/norm }
        }
    }
    private val weights=initial?.takeIf { it.size==SIZE && it.all { x->x.isFinite() && x in -4.0..4.0 } }?.copyOf()
        ?: DoubleArray(SIZE) { i -> if(i>=BIAS && i<OUT || i==OUT_BIAS) 0.0 else (((i*73+19)%101)-50)/500.0 }
    var observations=samples.coerceIn(0,1_000_000)
        private set
    private fun hidden(x:DoubleArray)=DoubleArray(HIDDEN) { j ->
        var z=weights[BIAS+j]
        for(i in 0 until INPUTS) z+=weights[j*INPUTS+i]*x[i]
        tanh(z)
    }
    private fun probability(h:DoubleArray):Double {
        var z=weights[OUT_BIAS]
        for(j in 0 until HIDDEN) z+=weights[OUT+j]*h[j]
        return 1.0/(1.0+exp(-z.coerceIn(-20.0,20.0)))
    }
    fun score(x:DoubleArray)=probability(hidden(x))
    fun train(x:DoubleArray,target:Double,confidence:Double=1.0) {
        if(x.size!=INPUTS || x.any { !it.isFinite() } || !target.isFinite() || !confidence.isFinite()) return
        val h=hidden(x)
        val delta=(target.coerceIn(0.0,1.0)-probability(h))*confidence.coerceIn(0.0,1.0)
        val step=0.12
        fun update(i:Int,d:Double) { weights[i]=(weights[i]+step*d).coerceIn(-4.0,4.0) }
        for(j in 0 until HIDDEN) {
            val back=delta*weights[OUT+j]*(1-h[j]*h[j])
            for(i in 0 until INPUTS) if(x[i]!=0.0) update(j*INPUTS+i,back*x[i])
            update(BIAS+j,back)
            update(OUT+j,delta*h[j])
        }
        update(OUT_BIAS,delta)
        observations=(observations+1).coerceAtMost(1_000_000)
    }
    fun exportWeights()=weights.copyOf()
    fun copy()=AdaptiveRadioModel(exportWeights(),observations)
}

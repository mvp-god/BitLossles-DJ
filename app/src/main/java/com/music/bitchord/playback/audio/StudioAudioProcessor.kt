package com.music.bitchord.playback.audio
import com.music.bitchord.playback.AudioStudioConfig
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
/** Linked-channel compressor and bounded room ambience, before the existing peak limiter. */
class StudioAudioProcessor(var settings:()->AudioStudioConfig = { AudioStudioConfig.OFF }): FloatAudioProcessor {
    private var channels=0
    private var sampleRate=0
    private var envelope=0f
    private var gain=1f
    private var attack=1f
    private var release=1f
    private var smooth=1f
    private var room=FloatArray(0)
    private var roomIndex=0
    private var delayA=1
    private var delayB=1
    private var delayC=1
    private var wet=0f
    private var previous=AudioStudioConfig.OFF
    private var makeup=1f
    private var ratio=1f
    private var exponent=0f
    private var dynamics=false
    var active=false
        private set
    override fun configure(sampleRate:Int,channelCount:Int) {
        this.sampleRate=sampleRate; channels=channelCount
        fun coeff(seconds:Double) = if (sampleRate>0) (1.0-exp(-1.0/(seconds*sampleRate))).toFloat() else 1f
        attack=coeff(.008); release=coeff(.18); smooth=coeff(.025)
        delayA=(sampleRate*.029).toInt().coerceAtLeast(1)*channelCount
        delayB=(sampleRate*.043).toInt().coerceAtLeast(1)*channelCount
        delayC=(sampleRate*.067).toInt().coerceAtLeast(1)*channelCount
        room=if (sampleRate in 1..384000 && channels in 1..8) FloatArray(delayC+channels) else FloatArray(0)
        flush()
    }
    override fun process(block:AudioBlock) {
        val config=settings()
        if (block.frameCount==0 || sampleRate<=0 || channels!=block.channelCount) return
        if(config!=previous) {
            previous=config
            dynamics=config.loudness && (config.gainDb!=0f || config.compression!=0)
            ratio=1f+3f*config.compression/100f
            exponent=1f/ratio-1f
            makeup=10.0.pow((config.gainDb+config.compression*.025)/20.0).toFloat()
            if(!dynamics) { envelope=0f; gain=1f }
            if(config.reverb==0) { room.fill(0f); roomIndex=0; wet=0f }
        }
        val targetWet=if(room.isNotEmpty()) config.reverb*.0035f else 0f
        active=dynamics || targetWet>0f
        if(!active) return
        val data=block.samples
        var i=0
        repeat(block.frameCount) {
            if(dynamics) {
                var peak=0f
                for(c in 0 until channels) peak=maxOf(peak,abs(data[i+c]))
                envelope+=(peak-envelope)*if(peak>envelope) attack else release
                val reduction=if(envelope>THRESHOLD && ratio>1f) (envelope/THRESHOLD).pow(exponent) else 1f
                val target=makeup*reduction
                gain+=(target-gain)*if(target<gain) attack else smooth
            }
            wet+=(targetWet-wet)*smooth
            for(c in 0 until channels) {
                val input=data[i+c]*(if(dynamics) gain else 1f)
                if(targetWet>0f) {
                    val a=room[(roomIndex-delayA+room.size)%room.size]
                    val b=room[(roomIndex-delayB+room.size)%room.size]
                    val d=room[(roomIndex-delayC+room.size)%room.size]
                    val tail=a*.45f+b*.35f+d*.20f
                    room[roomIndex]=input+tail*.42f
                    data[i+c]=input*(1f-wet)+tail*wet
                    roomIndex++
                    if(roomIndex==room.size) roomIndex=0
                } else data[i+c]=input
            }
            i+=channels
        }
    }
    override fun flush() { room.fill(0f); roomIndex=0; envelope=0f; gain=1f; wet=0f; active=false }
    override fun reset() { room=FloatArray(0); channels=0; sampleRate=0; flush() }
    companion object { private const val THRESHOLD=.12589254f }
}

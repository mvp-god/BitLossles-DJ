package com.music.bitchord.playback

import android.content.Context
import android.content.SharedPreferences
import com.music.bitchord.data.RadioPreferenceMemory
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Opt-in, local, bounded learning. v2 ledger is deliberately separate from v7.0 weights. */
internal object NeuralRadioMemory {
    private var context:Context?=null
    private lateinit var prefs:SharedPreferences
    private var loadedProfile:String?=null
    private var loaded:AdaptiveFeedbackLedger?=null
    private var cachedModel:Pair<Pair<String,Long>,Snapshot>?=null
    val revision=MutableStateFlow(0L)
    @Synchronized fun install(c:Context) {
        context=c.applicationContext
        prefs=c.getSharedPreferences("radio_neural_local_v2",Context.MODE_PRIVATE)
        loadedProfile=null
        loaded=null
        revision.value=revision.value+1
    }
    private fun key(profile:String)="model_$profile"
    private fun state(profile:String):AdaptiveFeedbackLedger {
        if(loadedProfile==profile) loaded?.let { return it }
        val next=AdaptiveFeedbackLedger()
        try {
            val raw=prefs.getString(key(profile),null)
            if(raw!=null) {
                val json=JSONObject(raw)
                val a=json.getJSONArray("events")
                val events=ArrayList<AdaptiveEvidence>()
                val start=(a.length()-AdaptiveFeedbackLedger.MAX_LISTENS-AdaptiveFeedbackLedger.MAX_RATINGS).coerceAtLeast(0)
                for(i in start until a.length()) {
                    val e=a.getJSONObject(i)
                    val target=e.getDouble("target")
                    if(target.isFinite() && target in 0.0..1.0)
                        events.add(AdaptiveEvidence(e.getInt("artist"),e.getInt("track"),e.optInt("context"),
                            e.optInt("previous"),target,e.optBoolean("explicit")))
                }
                next.restore(events,json.optInt("recent"),json.optInt("previous"))
            }
        } catch(_:Exception) { next.restore(emptyList(),0,0) }
        loadedProfile=profile
        loaded=next
        return next
    }
    private fun artist(song:Song)=SoundalikeRules.key(song.artist).hashCode()
    private fun track(song:Song)=(SoundalikeRules.key(song.artist)+"|"+SoundalikeRules.key(song.title)).hashCode()
    private fun allowed():Boolean {
        val c=context ?: return false
        val policy=SmartRadioAudioPreferences.read(c)
        return policy.adaptiveLearning && policy.externalEngine
    }
    private fun save(profile:String,s:AdaptiveFeedbackLedger) {
        val array=JSONArray()
        s.events().forEach { e ->
            array.put(JSONObject().put("artist",e.artist).put("track",e.track).put("context",e.context)
                .put("previous",e.previous).put("target",e.target).put("explicit",e.explicit))
        }
        prefs.edit().putString(key(profile),JSONObject().put("events",array)
            .put("recent",s.recent).put("previous",s.previous).toString()).apply()
        revision.value=revision.value+1
    }
    @Synchronized fun qualifiedListen(song:Song,profile:String) {
        if(!allowed() || profile!=RadioPreferenceMemory.state.value.profile || song.artist.isBlank()) return
        val s=state(profile)
        s.listen(artist(song),track(song))
        save(profile,s)
    }
    @Synchronized fun feedback(song:Song,status:LikeStatus,profile:String) {
        if(context==null || profile!=RadioPreferenceMemory.state.value.profile || song.artist.isBlank()) return
        val s=state(profile)
        // When disabled, remove stale labels only; never learn new feedback.
        val target=if(!allowed() || status==LikeStatus.INDIFFERENT) null
            else if(status==LikeStatus.LIKE) 1.0 else 0.0
        if(s.feedback(artist(song),track(song),target)) save(profile,s)
    }
    internal class Snapshot(private val model:AdaptiveFeedbackLedger.Snapshot) {
        fun adjustment(seed:Song,song:Song):Double {
            val a=SoundalikeRules.key(seed.artist).hashCode()
            val b=SoundalikeRules.key(song.artist).hashCode()
            val t=(SoundalikeRules.key(song.artist)+"|"+SoundalikeRules.key(song.title)).hashCode()
            return model.adjustment(a,b,t)
        }
    }
    fun snapshot():Snapshot? {
        val capture=synchronized(this) {
            if(!allowed()) return null
            val id=RadioPreferenceMemory.state.value.profile to revision.value
            cachedModel?.takeIf { it.first==id }?.let { return it.second }
            id to state(id.first).detachedCopy()
        }
        // Rebuilding the model must never hold the monitor used by UI feedback.
        val result=Snapshot(capture.second.snapshot())
        return synchronized(this) {
            if(!allowed() || capture.first!=(RadioPreferenceMemory.state.value.profile to revision.value)) null
            else result.also { cachedModel=capture.first to it }
        }
    }
    fun cacheStamp():AdaptiveCacheStamp {
        val p=RadioPreferenceMemory.state.value
        return AdaptiveCacheStamp(p.profile,revision.value,p.entries)
    }
    @Synchronized fun count(profile:String)=if(context==null) 0 else state(profile).count
    @Synchronized fun reset(profile:String) {
        if(context==null || profile!=RadioPreferenceMemory.state.value.profile) return
        prefs.edit().remove(key(profile)).apply()
        if(loadedProfile==profile) { loaded=null;loadedProfile=null }
        revision.value=revision.value+1
    }
}

package com.music.bitchord.playback

import android.content.Context
import android.content.SharedPreferences
import com.music.bitchord.data.RadioPreferenceMemory
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Local opt-in only. Stores model parameters and two hashed artist-context IDs per profile.
 * No Google history import, tokens, network access, or implicit upload.
 */
internal object NeuralRadioMemory {
    private var context:Context?=null
    private lateinit var prefs:SharedPreferences
    private data class State(val model:AdaptiveRadioModel,var recent:Int=0,var previous:Int=0)
    private var loadedProfile:String?=null
    private var loaded:State?=null
    val revision=MutableStateFlow(0L)
    @Synchronized fun install(c:Context) {
        context=c.applicationContext
        prefs=c.getSharedPreferences("radio_neural_local_v1",Context.MODE_PRIVATE)
    }
    private fun key(profile:String)="model_$profile"
    private fun state(profile:String):State {
        if(loadedProfile==profile) loaded?.let { return it }
        val next=try {
            val raw=prefs.getString(key(profile),null)
            if(raw==null) State(AdaptiveRadioModel()) else {
                val json=JSONObject(raw)
                val a=json.getJSONArray("weights")
                val w=DoubleArray(a.length().coerceAtMost(AdaptiveRadioModel.SIZE)) { a.getDouble(it) }
                State(AdaptiveRadioModel(w,json.optInt("count")),json.optInt("recent"),json.optInt("previous"))
            }
        } catch(_:Exception) { State(AdaptiveRadioModel()) }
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
    private fun save(profile:String,s:State) {
        val array=JSONArray()
        s.model.exportWeights().forEach { array.put(it) }
        prefs.edit().putString(key(profile),JSONObject().put("weights",array).put("count",s.model.observations)
            .put("recent",s.recent).put("previous",s.previous).toString()).apply()
        revision.value=revision.value+1
    }
    @Synchronized fun qualifiedListen(song:Song,profile:String) {
        if(!allowed() || profile!=RadioPreferenceMemory.state.value.profile || song.artist.isBlank()) return
        val s=state(profile)
        val a=artist(song)
        // A qualified listen is weak positive feedback, not a guaranteed like.
        s.model.train(AdaptiveRadioModel.features(a,track(song),s.recent,s.previous),0.72,0.45)
        s.previous=s.recent
        s.recent=a
        save(profile,s)
    }
    @Synchronized fun feedback(song:Song,status:LikeStatus,profile:String) {
        if(!allowed() || profile!=RadioPreferenceMemory.state.value.profile || song.artist.isBlank() ||
            status==LikeStatus.INDIFFERENT) return
        val s=state(profile)
        s.model.train(AdaptiveRadioModel.features(artist(song),track(song),s.recent,s.previous),
            if(status==LikeStatus.LIKE) 1.0 else 0.0)
        save(profile,s)
    }
    internal class Snapshot(private val model:AdaptiveRadioModel,private val recent:Int,private val previous:Int) {
        fun adjustment(seed:Song,song:Song):Double {
            if(model.observations<3) return 0.0
            val a=SoundalikeRules.key(seed.artist).hashCode()
            val b=SoundalikeRules.key(song.artist).hashCode()
            val t=(SoundalikeRules.key(song.artist)+"|"+SoundalikeRules.key(song.title)).hashCode()
            // A bounded tie-breaker. Cannot confer category/genre eligibility.
            return (model.score(AdaptiveRadioModel.features(b,t,a,if(a==recent) previous else recent))-0.5)*0.05
        }
    }
    @Synchronized fun snapshot():Snapshot? {
        if(!allowed()) return null
        val s=state(RadioPreferenceMemory.state.value.profile)
        return Snapshot(s.model.copy(),s.recent,s.previous)
    }
    @Synchronized fun count(profile:String)=if(context==null) 0 else state(profile).model.observations
    @Synchronized fun reset(profile:String) {
        if(context==null || profile!=RadioPreferenceMemory.state.value.profile) return
        prefs.edit().remove(key(profile)).apply()
        if(loadedProfile==profile) { loaded=null;loadedProfile=null }
        revision.value=revision.value+1
    }
}

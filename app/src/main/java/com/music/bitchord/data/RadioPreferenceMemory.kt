package com.music.bitchord.data

import android.content.Context
import android.content.SharedPreferences
import com.music.bitchord.BitChordApplication
import com.music.bitchord.data.backup.DriveApi
import com.music.bitchord.data.backup.DriveAuth
import com.music.bitchord.data.backup.DriveBackup
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.SoundalikeRules
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

internal object RadioPreferenceMemory {
    data class Entry(val key:String,val videoId:String,val status:LikeStatus,val time:Long,val origin:String)
    data class Profile(val key:String,val email:String?,val stable:Boolean)
    data class Snapshot(val profile:String="guest",val entries:Map<String,Entry> = emptyMap(),
        val guestCount:Int=0,val cloud:Boolean=false,val eligible:Boolean=false)
    private val _state=MutableStateFlow(Snapshot())
    val state=_state.asStateFlow()
    private val _message=MutableStateFlow("")
    val message=_message.asStateFlow()
    private var app:Context?=null
    private lateinit var prefs:SharedPreferences
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val syncLock=Mutex()
    private var scheduled:Job?=null
    private fun hash(s:String)=MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
        .joinToString("") { "%02x".format(it) }
    private fun key(song:Song)=hash(SoundalikeRules.key(song.artist)+"|"+SoundalikeRules.key(song.title))
    private fun profile():Profile {
        val a=BitChordApplication.authStore
        val session=a.activeSession?.takeIf { a.isSignedIn } ?: return Profile("guest",null,false)
        val p=session.profiles.firstOrNull { it.profileId==(a.activeProfileId ?: session.activeProfileId) }
        val email=session.email.trim().lowercase(Locale.ROOT).takeIf { it.isNotBlank() }
        val stable=p?.pageId?.takeIf { it.isNotBlank() } ?: p?.dataSyncId?.takeIf { it.isNotBlank() }
        val id=stable ?: (a.activeProfileId ?: session.activeProfileId ?: session.accountId)
        return Profile(hash((email ?: session.accountId)+"|"+id),email,stable!=null && email!=null)
    }
    private fun device():String=prefs.getString("device",null) ?: UUID.randomUUID().toString().also {
        prefs.edit().putString("device",it).commit()
    }
    private fun read(id:String)=decode(prefs.getString("ratings_$id",null).orEmpty())
    private fun write(id:String,entries:Map<String,Entry>) {
        check(prefs.edit().putString("ratings_$id",encode(entries)).commit()) { "No se pudo guardar la memoria musical" }
    }
    private fun enabled(id:String)=prefs.getBoolean("cloud_$id",false)
    fun install(context:Context) {
        app=context.applicationContext
        prefs=context.getSharedPreferences("bitchord_radio_memory",Context.MODE_PRIVATE)
        refresh()
    }
    @Synchronized fun refresh() {
        if(app==null) return
        val p=profile()
        _state.value=Snapshot(p.key,read(p.key),read("guest").values.count { it.status!=LikeStatus.INDIFFERENT },
            enabled(p.key),p.stable)
    }
    fun rating(song:Song):LikeStatus {
        if(app==null) return LikeStatus.INDIFFERENT
        val current=state.value
        if(current.profile!=profile().key) return LikeStatus.INDIFFERENT
        val direct=current.entries[key(song)]
        val alias=current.entries.values.filter { it.videoId==song.videoId }.maxByOrNull { it.time }
        return listOfNotNull(direct,alias).maxWithOrNull(compareBy<Entry> { it.time }.thenBy { it.origin })?.status
            ?: LikeStatus.INDIFFERENT
    }
    fun blocked(song:Song)=rating(song)==LikeStatus.DISLIKE
    @Synchronized fun toggle(song:Song,status:LikeStatus) {
        if(app==null) return
        refresh()
        val p=profile()
        val previous=rating(song)
        val target=if(previous==status) LikeStatus.INDIFFERENT else status
        val entries=read(p.key).toMutableMap()
        val k=key(song)
        val now=maxOf(System.currentTimeMillis(),(entries.values.maxOfOrNull { it.time }?:0)+1)
        entries[k]=Entry(k,song.videoId,target,now,device())
        // Neutral records are tombstones: a stale peer cannot resurrect a dislike.
        write(p.key,entries)
        refresh()
        requestSync()
    }
    @Synchronized fun importGuest() {
        if(app==null) return
        val p=profile()
        if(p.key=="guest") return
        val guest=read("guest")
        val existing=read(p.key)
        // Existing explicit profile choices win over anonymous choices.
        write(p.key,guest.filterValues { it.status!=LikeStatus.INDIFFERENT }+existing)
        write("guest",emptyMap())
        refresh()
        requestSync()
    }
    @Synchronized fun setCloud(enabled:Boolean) {
        if(app==null) return
        val p=profile()
        if(!p.stable) return
        prefs.edit().putBoolean("cloud_"+p.key,enabled).apply()
        refresh()
        if(enabled) requestSync() else scheduled?.cancel()
    }
    fun requestSync() {
        val c=app ?: return
        val p=profile()
        if(!p.stable || !enabled(p.key)) return
        scheduled?.cancel()
        scheduled=scope.launch {
            delay(1200)
            try {
                syncLock.withLock {
                    if(profile()!=p || !enabled(p.key)) return@withLock
                    val account=DriveBackup.settings.value.account
                    if(account==null || !account.equals(p.email,true)) {
                        _message.value="Vincula la misma cuenta en Copia de seguridad de Google Drive."
                        return@withLock
                    }
                    val token=when(val result=DriveAuth.authorize(c,account)) {
                        is DriveAuth.Outcome.Granted -> result.accessToken
                        is DriveAuth.Outcome.NeedsConsent -> {
                            _message.value="Autoriza Google Drive en Copia de seguridad."
                            return@withLock
                        }
                    }
                    if(!DriveApi.profile(token).email.equals(p.email,true)) {
                        _message.value="La cuenta de Drive no coincide con el perfil."
                        return@withLock
                    }
                    if(profile()!=p || !enabled(p.key)) return@withLock
                    val files=DriveApi.listAll(token).filter {
                        it.properties["kind"]=="radio-memory-v1" && it.properties["profile"]==p.key
                    }
                    var remote=emptyMap<String,Entry>()
                    for(file in files) {
                        if(file.sizeBytes>4_000_000L) throw java.io.IOException("Archivo de preferencias demasiado grande")
                        val bytes=DriveApi.download(token,file.id,file.sizeBytes)
                        val raw=GZIPInputStream(ByteArrayInputStream(bytes)).use { stream ->
                            val out=ByteArrayOutputStream();val buffer=ByteArray(4096)
                            while(true) {
                                val n=stream.read(buffer)
                                if(n<0) break
                                if(out.size()+n>8_000_000) throw java.io.IOException("Preferencias demasiado grandes")
                                out.write(buffer,0,n)
                            }
                            out.toString("UTF-8")
                        }
                        remote=merge(remote,decode(raw))
                    }
                    if(profile()!=p || !enabled(p.key) || DriveBackup.settings.value.account!=account) return@withLock
                    val combined=merge(read(p.key),remote)
                    write(p.key,combined)
                    refresh()
                    val own=device()
                    val bytes=ByteArrayOutputStream().also { out ->
                        GZIPOutputStream(out).use { it.write(encode(combined).toByteArray(Charsets.UTF_8)) }
                    }.toByteArray()
                    if(bytes.size>4_000_000) throw java.io.IOException("Preferencias demasiado grandes")
                    val existing=files.firstOrNull { it.properties["device"]==own }
                    if(profile()!=p || !enabled(p.key) || DriveBackup.settings.value.account!=account) return@withLock
                    DriveApi.put(token,"radio-memory-"+p.key+"-"+own+".json.gz",bytes,
                        mapOf("kind" to "radio-memory-v1","profile" to p.key,"device" to own),existing?.id)
                    _message.value="Preferencias sincronizadas"
                }
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { _message.value="Sincronización pendiente; tus preferencias siguen guardadas en el dispositivo." }
        }
    }
    fun merge(a:Map<String,Entry>,b:Map<String,Entry>):Map<String,Entry> {
        val result=a.toMutableMap()
        for((key,value) in b) {
            val previous=result[key]
            if(previous==null || value.time>previous.time || (value.time==previous.time && value.origin>previous.origin))
                result[key]=value
        }
        return result
    }
    private fun encode(entries:Map<String,Entry>)=JSONArray().apply {
        for(e in entries.values) put(JSONObject().put("key",e.key).put("id",e.videoId)
            .put("status",e.status.name).put("time",e.time).put("origin",e.origin))
    }.toString()
    private fun decode(raw:String):Map<String,Entry> {
        if(raw.isBlank()) return emptyMap()
        val arr=JSONArray(raw)
        val result=linkedMapOf<String,Entry>()
        for(i in 0 until arr.length()) {
            val row=arr.getJSONObject(i)
            val k=row.getString("key")
            val status=LikeStatus.entries.firstOrNull { it.name==row.optString("status") } ?: continue
            if(k.length!=64) continue
            result[k]=Entry(k,row.optString("id"),status,row.getLong("time"),row.getString("origin"))
        }
        return result
    }
}

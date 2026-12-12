package com.music.bitchord.playback

import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.innertube.InnertubeParser
import com.music.bitchord.data.LikeState
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.SmartRadioMode
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.stats.ListeningStats
import com.music.bitchord.data.stats.ReplayPeriod
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.CancellationException
import com.music.bitchord.data.RadioPreferenceMemory
import kotlinx.coroutines.withContext
import android.os.SystemClock
import kotlinx.coroutines.withTimeoutOrNull

internal class NativeRadioException(val userMessage:String):java.io.IOException(userMessage)

internal object NativeRadioRules {
    // The native server order is the fast path, not input to a second network ranking.
    fun nativeFirst(strict:Boolean, category:String, hasNativeFilter:Boolean):Boolean =
        !strict && (category == "all" || hasNativeFilter)

    // Once a playable batch exists, defer further network work to the next refill.
    fun partialReady(partial:Boolean, accepted:Int):Boolean = partial && accepted > 0

    suspend fun <T> firstBatch(native:suspend ()->List<T>, fallback:suspend ()->List<T>):List<T> {
        val ready=native()
        return if(ready.isNotEmpty()) ready else fallback()
    }

    fun newAnchor(seed: Song, current: Song): Boolean =
        current.queueTier != com.music.bitchord.data.model.QueueTier.AUTOPLAY &&
            (seed.videoId != current.videoId ||
                (seed.queueEntryId != null && current.queueEntryId != null && seed.queueEntryId != current.queueEntryId))

    fun ordered(rows: List<Song>, protected: List<Song>, disliked: Set<String>, policy: SmartRadioAudioPolicy): List<Song> {
        val taken = SmartRadioRanker.RecordingIndex(protected)
        val out = ArrayList<Song>()
        // Prefer a playable studio edition before collapsing audio/video duplicates.
        val ranked = if (policy.preferStudio || !policy.allowVideos) rows.sortedBy(policy::isVideo) else rows
        for (row in ranked) {
            if (row.videoId in disliked || !policy.acceptsEdition(row) || taken.contains(row)) continue
            out.add(row)
            taken.add(row)
        }
        return out
    }
}

/** Session-only family cache; never shared across unrelated stations. */
internal class SmartRadioFamily(private val seed:Song) {
    val soundalike=SoundalikeRadioStation(seed)
    private val rootTracks=LinkedHashMap<String,Song>()
    private val exposed=LinkedHashMap<String,LinkedHashSet<String>>()
    private var exposureProfile=RadioPreferenceMemory.state.value.profile
    private fun checkProfile() {
        val profile=RadioPreferenceMemory.state.value.profile
        if(profile!=exposureProfile) { exposed.clear(); previews.clear(); exposureProfile=profile }
    }
    fun exposure(category:String):Map<String,Int> {
        checkProfile()
        val counts=HashMap<String,Int>()
        for((id,keys) in exposed) if(id!=category) for(key in keys) counts[key]=(counts[key]?:0)+1
        return counts
    }
    fun noteExposure(category:String,songs:List<Song>) {
        checkProfile()
        val keys=exposed.getOrPut(category) { linkedSetOf() }
        for(song in songs) { val key=RecoveryRanking.key(song.artist,song.title); keys.remove(key); keys.add(key) }
        while(keys.size>60) keys.remove(keys.first())
        while(exposed.size>12) exposed.remove(exposed.keys.first())
    }
    fun noteRoot(songs:List<Song>) {
        // Freeze the artist circle after the first 40 accepted general-radio rows.
        for(song in songs) {
            if(rootTracks.size>=40) break
            rootTracks.putIfAbsent(song.videoId,song)
        }
    }
    fun roots():List<Song> = rootTracks.values.toList()
    fun rootArtists():Set<String> = (listOf(seed)+roots()).map { SoundalikeRules.key(it.artist) }.toSet()
    fun catalog():List<Song> = pages.values.flatMap { it.page.songs }.distinctBy { it.videoId }.take(400)
    private data class PageKey(val seedId:String,val filter:InnertubeParser.RadioFilter?,val video:Boolean,val audio:Boolean)
    private data class TimedPage(val time:Long,val page:InnertubeParser.RadioPage)
    private val pages=LinkedHashMap<PageKey,TimedPage>()
    private data class PreviewKey(val mode:SmartRadioMode,val category:String,val policy:SmartRadioAudioPolicy,val profile:String,val ratings:Map<*,*>)
    private data class TimedPreview(val time:Long,val songs:List<Song>)
    private val previews=LinkedHashMap<PreviewKey,TimedPreview>()
    suspend fun page(seedId:String,filter:InnertubeParser.RadioFilter?,video:Boolean,audio:Boolean,
        load:suspend ()->InnertubeParser.RadioPage?):InnertubeParser.RadioPage? {
        val k=PageKey(seedId,filter,video,audio)
        val cached=pages[k]
        if(cached!=null && SystemClock.elapsedRealtime()-cached.time<300_000L) return cached.page
        val value=load() ?: return null
        // Empty results are transient and must be retried, not cached.
        if(value.songs.isNotEmpty()) {
            pages[k]=TimedPage(SystemClock.elapsedRealtime(),value)
            while(pages.size>20) pages.remove(pages.keys.first())
        }
        return value
    }
    private fun previewKey(mode:SmartRadioMode,category:String,policy:SmartRadioAudioPolicy):PreviewKey {
        checkProfile()
        val p=RadioPreferenceMemory.state.value
        return PreviewKey(mode,category,policy,p.profile,p.entries)
    }
    fun preview(mode:SmartRadioMode,category:String,policy:SmartRadioAudioPolicy):List<Song> =
        previews[previewKey(mode,category,policy)]?.takeIf {
            SystemClock.elapsedRealtime()-it.time<300_000L
        }?.songs.orEmpty()
    fun remember(mode:SmartRadioMode,category:String,policy:SmartRadioAudioPolicy,songs:List<Song>) {
        if(songs.isEmpty()) return
        val k=previewKey(mode,category,policy)
        val combined=ArrayList<Song>()
        for(song in songs+preview(mode,category,policy)) {
            if(combined.none { QueueBuilder.isSameRecording(it,song) }) combined.add(song)
            if(combined.size>=60) break
        }
        previews[k]=TimedPreview(SystemClock.elapsedRealtime(),combined)
        while(previews.size>12) previews.remove(previews.keys.first())
    }
}

/** A station has an immutable seed. Continuation belongs to this filter only. */
internal class SmartRadioStation(val seed: Song, val mode: SmartRadioMode,
    val categoryId: String = "all",
    private val nativeFilter: InnertubeParser.RadioFilter? = null,
    private val filterSeedId: String? = null,
    inheritedFilters: List<InnertubeParser.RadioFilter> = emptyList(),
    private val family: SmartRadioFamily = SmartRadioFamily(seed),
) {
    var nativeFilters = inheritedFilters
        private set
    var nativeSeedId: String? = filterSeedId
        private set
    val categoryLabel: String get() = SoundalikeCategories.labels[categoryId] ?: nativeFilter?.label ?: if(mode == SmartRadioMode.ALL) "Todo" else mode.label
    private val soundalike = family.soundalike
    fun fork(mode:SmartRadioMode,category:String,filter:InnertubeParser.RadioFilter?) =
        SmartRadioStation(seed,mode,category,filter,nativeSeedId,nativeFilters,family)
    var soundalikeActive = false
        private set
    private val candidates = LinkedHashMap<String, Song>()
    private val visited = HashSet<String>()
    private var continuation: String? = null
    private var continuationVideo=false
    private var expansionLabel:String?=null
    private val expandedNativeAnchors=HashSet<String>()
    private var initialized = false
    private var video = false
    private var relatedFallback = false
    private var hybridLabel = "BitChord Intelligence"
    fun sourceLabel() = if (soundalikeActive) hybridLabel else if (relatedFallback) "YouTube Music · radio relacionada" else "YouTube Music"
    private val used = LinkedHashMap<String, Song>()
    private val rejectedNative = HashSet<String>()

    fun markQueued(songs: List<Song>) {
        songs.forEach { used[it.videoId] = it }
        if(soundalikeActive) {
            soundalike.noteQueued(songs)
            family.noteExposure(categoryId,songs)
            if(categoryId=="all") family.noteRoot(songs)
        }
        // Keep a bounded recent record in addition to the live queue.
        while (used.size > 2000) used.remove(used.keys.first())
    }

    private fun add(songs: List<Song>) {
        songs.forEach { candidates[it.videoId] = it }
        while (candidates.size > 1000) candidates.remove(candidates.keys.first())
    }

    fun ownsSuggestion(song: Song): Boolean = song.queueEntryId != null &&
        used.values.any { it.queueEntryId == song.queueEntryId }

    suspend fun tracks(existing: List<Song>, limit: Int, audioPolicy: SmartRadioAudioPolicy,
        quickStart: Boolean = false, current: Song = seed): List<Song> {
        if (limit <= 0) return emptyList()
        soundalikeActive = audioPolicy.externalEngine
        if (!soundalikeActive) {
            if (SoundalikeCategories.isLocal(categoryId)) throw NativeRadioException("Cambia a Todo para usar la radio nativa.")
            return nativeTracks(existing,limit,audioPolicy).filterNot(RadioPreferenceMemory::blocked)
        }
        val discovery = categoryId == "sa-discover" || mode == SmartRadioMode.DISCOVER
        val snapshot=RadioPreferenceMemory.state.value
        val familiar = if(discovery || categoryId=="sa-known") ListeningStats.summary(ReplayPeriod.ALL_TIME).songs.map { it.song } else emptyList()
        val protected = existing + used.values + (if(discovery) familiar else emptyList())
        val nativeFirst = NativeRadioRules.nativeFirst(audioPolicy.strictGenre,categoryId,nativeFilter!=null)
        val disliked = LikeState.overrides.value.filterValues { it == LikeStatus.DISLIKE }.keys
        var cachedFallback=emptyList<Song>()
        if(quickStart) {
            val preview=family.preview(mode,categoryId,audioPolicy)
            val cached=withContext(Dispatchers.Default) {
                val taken=SmartRadioRanker.RecordingIndex(protected)
                preview.filter { song ->
                    song.videoId !in disliked && !RadioPreferenceMemory.blocked(song) &&
                        audioPolicy.acceptsEdition(song) && (audioPolicy.allowVideos || !audioPolicy.isVideo(song)) &&
                        !taken.contains(song) &&
                        HybridRadioIntelligence.cachedStillEligible(seed,song,audioPolicy) &&
                        (!discovery || RadioPreferenceMemory.rating(song)!=LikeStatus.LIKE)
                }.take(limit)
            }
            cachedFallback=cached
            if(snapshot.profile!=RadioPreferenceMemory.state.value.profile) return emptyList()
            if((nativeFirst && cached.isNotEmpty()) || RecoveryRanking.cacheReady(cached.size,limit)) {
                hybridLabel="BitChord · memoria de la estación"
                return cached
            }
        }
        suspend fun safe(block:suspend ()->List<Song>):List<Song> = try { block() }
            catch(e:CancellationException) { throw e } catch(_:Exception) { emptyList() }
        var nativeAttempt:List<Song>?=null
        suspend fun hybridBatch():List<Song> {
        if(snapshot.profile!=RadioPreferenceMemory.state.value.profile) return emptyList()
        val cachedCatalog=family.catalog()
        val exposure=family.exposure(categoryId)
        val (native,similar) = supervisorScope {
            // Deadlines live INSIDE the generators so an incomplete batch can
            // still return its accepted rows rather than being cancelled wholesale.
            val n=async { nativeAttempt ?: safe { nativeTracks(protected, if(quickStart) 18 else maxOf(32,limit),audioPolicy,
                if(quickStart) 9000L else 16000L,quickStart) } }
            val a=async { safe {
                val soundCategory=if(nativeFilter!=null) "all" else categoryId
                val cached=if(quickStart) soundalike.cachedTracks(soundCategory,protected,disliked,audioPolicy,24) else emptyList()
                // Explicit native categories require their own server rows.
                // Use cached Soundalike corroboration without waiting for a
                // redundant request; full refills still query both sources.
                if(quickStart && (nativeFilter!=null || cached.size>=6)) cached
                else soundalike.tracks(soundCategory,if(nativeFilter!=null) SmartRadioMode.ALL else mode,
                    protected,disliked,if(quickStart) 10 else maxOf(20,limit),audioPolicy,quickStart,current,cachedCatalog)
            } }
            n.await() to a.await()
        }
        hybridLabel = when {
            native.isNotEmpty() && similar.isNotEmpty() -> "BitChord · YouTube Music + Soundalike"
            native.isNotEmpty() -> "BitChord · YouTube Music (respaldo)"
            similar.isNotEmpty() -> "BitChord · Soundalike (respaldo)"
            else -> "BitChord · sin coincidencias"
        }
        val selected=HybridRadioIntelligence.select(seed, native, similar, protected, disliked, categoryId,
            audioPolicy,limit,nativeFilter!=null,quickStart,appliedNativeCategory,familiar,exposure)
        val latest=RadioPreferenceMemory.state.value
        if(snapshot.profile!=latest.profile) return emptyList()
        val result=if(selected.isEmpty() && snapshot.entries==latest.entries) cachedFallback else selected
        if(result.isNotEmpty() && selected.isEmpty()) hybridLabel="BitChord · reserva de la estación"
        if(snapshot.entries==latest.entries) family.remember(mode,categoryId,audioPolicy,result)
        android.util.Log.i("SmartRadio","category=$categoryId native=${native.size} soundalike=${similar.size} accepted=${selected.size} strict=${audioPolicy.strictGenre}")
        return result
        }

        if(!nativeFirst) return hybridBatch()
        return NativeRadioRules.firstBatch(native = {
            val started=SystemClock.elapsedRealtime()
            val batch=safe { nativeTracks(protected,if(quickStart) minOf(6,limit) else minOf(12,limit),
                audioPolicy,if(quickStart) 4000L else 8000L,quickStart,partial=true) }
            nativeAttempt=batch
            val currentMemory=RadioPreferenceMemory.state.value
            if(snapshot.profile!=currentMemory.profile) emptyList()
            else {
                val ready=withContext(Dispatchers.Default) {
                    batch.filter { song ->
                        !RadioPreferenceMemory.blocked(song) &&
                            HybridRadioIntelligence.cachedStillEligible(seed,song,audioPolicy) &&
                            (!discovery || RadioPreferenceMemory.rating(song)!=LikeStatus.LIKE)
                    }.take(limit)
                }
                if(ready.isNotEmpty()) {
                    hybridLabel="YouTube Music · radio nativa"
                    if(snapshot.entries==RadioPreferenceMemory.state.value.entries &&
                        snapshot.profile==RadioPreferenceMemory.state.value.profile)
                        family.remember(mode,categoryId,audioPolicy,ready)
                    android.util.Log.i("SmartRadio","native-batch category=$categoryId quick=$quickStart accepted=${ready.size} latencyMs=${SystemClock.elapsedRealtime()-started}")
                }
                if(snapshot.profile==RadioPreferenceMemory.state.value.profile) ready else emptyList()
            }
        }, fallback = { hybridBatch() })
    }

    private var appliedNativeCategory=false
    private fun categoryMatches(label:String):Boolean {
        val key=SmartRadioRanker.normalize(label)
        return when(categoryId) {
            "sa-known" -> key in setOf("familiar","known","conocidas","canciones conocidas","familiar music","familiar songs")
            "sa-similar" -> key in setOf("similar","similares","related","relacionadas","canciones similares")
            "sa-discover" -> key in setOf("discover","discovery","por descubrir","descubrir","discover new music","unfamiliar","new music")
            else -> false
        }
    }
    private suspend fun nativeTracks(existing: List<Song>,limit:Int,audioPolicy:SmartRadioAudioPolicy,budgetMs:Long=30000L,quickStart:Boolean=false,partial:Boolean=false):List<Song> {
        val deadline = SystemClock.elapsedRealtime() + budgetMs
        fun remaining() = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        suspend fun <T> request(maxMs: Long = 4000L, block: suspend () -> T): T? {
            val budget = minOf(maxMs, remaining())
            return if (budget > 0) withTimeoutOrNull(budget) { block() } else null
        }
        if (!initialized) {
            val id = filterSeedId ?: request { youtubeSeedFor(seed) } ?: return emptyList()
            nativeSeedId = id
            video = seed.isVideo && id == seed.videoId && !MusicOnlyPlayback.isActive() && !audioPolicy.preferStudio && audioPolicy.allowVideos
            val preferAudio = audioPolicy.preferStudio || !audioPolicy.allowVideos
            suspend fun pageFor(filter:InnertubeParser.RadioFilter?):InnertubeParser.RadioPage? =
                family.page(id,filter,video,preferAudio) {
                    request(if(filter==null) 10000L else 9000L) {
                        if(filter==null) YtMusicRepository.classicRadioPage(id,video,preferAudio).getOrThrow()
                        else YtMusicRepository.radioFilteredPage(id,filter,video,preferAudio).getOrThrow()
                    }
                }
            val initial = if (nativeFilter != null) {
                pageFor(nativeFilter)?.also { appliedNativeCategory=true; expansionLabel=nativeFilter.label }
                    ?: throw NativeRadioException("YouTube Music tardó demasiado en aplicar el filtro.")
            } else {
                val page = pageFor(null)
                    ?: throw NativeRadioException("YouTube Music tardó demasiado en iniciar la radio.")
                nativeFilters = page.filters
                val chip = page.filters.firstOrNull { categoryMatches(it.label) || SmartRadioRanker.matches(mode, it.label) }
                when {
                    chip != null -> pageFor(chip)
                        ?.also { appliedNativeCategory=true; expansionLabel=chip.label }
                        ?: if(mode == SmartRadioMode.ALL) page else throw NativeRadioException("YouTube Music tardó demasiado en aplicar el filtro.")
                    mode == SmartRadioMode.ALL -> page
                    mode == SmartRadioMode.SIMILAR -> { relatedFallback = true; page }
                    else -> throw NativeRadioException("YouTube Music no ofrece el filtro ${mode.label} para esta canción.")
                }
            }
            // The provider selects the candidates. Do not intersect mood playlists or import history.
            add(initial.songs)
            continuation = initial.continuation
            continuationVideo=video
            initialized = true
        }
        val ratings = LikeState.overrides.value
        val disliked = ratings.filterValues { it == LikeStatus.DISLIKE }.keys
        val protected = existing + used.values + seed
        val selected = ArrayList<Song>()
        val selectedIndex=withContext(Dispatchers.Default) { SmartRadioRanker.RecordingIndex(protected) }
        var conversions = 0
        var pages = 0
        var expandedThisBatch=false
        val rootArtists=family.rootArtists()
        val examined = HashSet<String>()
        while (selected.size < limit && remaining() > 0) {
            val snapshot = candidates.values.filter { it.videoId !in examined && it.videoId !in rejectedNative }
            val eligible = withContext(Dispatchers.Default) {
                NativeRadioRules.ordered(snapshot, protected + selected, disliked, audioPolicy)
            }
            for (original in eligible) {
                if (selected.size >= limit || remaining() <= 0) break
                examined.add(original.videoId)
                var song = original
                if (audioPolicy.isVideo(song) && (audioPolicy.preferStudio || !audioPolicy.allowVideos)) {
                    if(NativeRadioRules.partialReady(partial,selected.size) ||
                        (quickStart && selected.size>=minOf(4,limit))) break
                    val cached = YtMusicRepository.cachedAudioVersion(song.videoId)
                    val audio = cached ?: if (conversions < 4) {
                        conversions++
                        try { request(1600L) { YtMusicRepository.resolveAudio(song) } }
                        catch(e:CancellationException) { throw e } catch(_:Exception) { null }
                    } else null
                    if (audio != null && !audioPolicy.isVideo(audio) && audioPolicy.acceptsEdition(audio) &&
                        QueueBuilder.isSameRecording(song, audio)) song = audio
                    else if (!audioPolicy.allowVideos) {
                        // Do not permanently reject a row solely because this batch exhausted its lookup budget.
                        if (audio != null) rejectedNative.add(original.videoId)
                        continue
                    }
                }
                if (song.videoId in disliked || RadioPreferenceMemory.blocked(song) || !audioPolicy.acceptsEdition(song)) continue
                val added = withContext(Dispatchers.Default) {
                    if (selectedIndex.contains(song)) false else { selectedIndex.add(song); true }
                }
                if (added) selected.add(song)
            }
            if (selected.size >= limit || remaining() <= 0 ||
                NativeRadioRules.partialReady(partial,selected.size) ||
                (quickStart && selected.size>=minOf(4,limit))) break
            val token = continuation?.takeIf { it !in visited }
            if(token==null) {
                // Once the original filtered stream ends, start another radio
                // only from an accepted root-circle anchor, and request the
                // same named filter using that anchor's own endpoint token.
                val label=expansionLabel
                if(quickStart || expandedThisBatch || !appliedNativeCategory || label==null || remaining()<3500L) break
                expandedThisBatch=true
                val anchors=(used.values.toList()+family.roots()).distinctBy { it.videoId }
                val anchor=anchors.firstOrNull { it.videoId!=nativeSeedId && it.videoId !in expandedNativeAnchors &&
                    !audioPolicy.isVideo(it) && !RadioPreferenceMemory.blocked(it) &&
                    HybridRadioIntelligence.expansionAllowed(seed,it,rootArtists,audioPolicy) } ?: break
                val preferAudio=audioPolicy.preferStudio || !audioPolicy.allowVideos
                val base=try {
                    family.page(anchor.videoId,null,false,preferAudio) {
                        request(5000L) { YtMusicRepository.classicRadioPage(anchor.videoId,false,preferAudio).getOrNull() }
                    }
                } catch(e:CancellationException) { throw e } catch(_:Exception) { null } ?: break
                val chip=base.filters.firstOrNull { SmartRadioRanker.normalize(it.label)==SmartRadioRanker.normalize(label) }
                if(chip==null) { expandedNativeAnchors.add(anchor.videoId); break }
                val filtered=try {
                    family.page(anchor.videoId,chip,false,preferAudio) {
                        request(5000L) { YtMusicRepository.radioFilteredPage(anchor.videoId,chip,false,preferAudio).getOrNull() }
                    }
                } catch(e:CancellationException) { throw e } catch(_:Exception) { null } ?: break
                expandedNativeAnchors.add(anchor.videoId)
                add(filtered.songs.filter { HybridRadioIntelligence.expansionAllowed(seed,it,rootArtists,audioPolicy) })
                continuation=filtered.continuation
                continuationVideo=false
                continue
            }
            if (pages++ >= 5) break
            val page = try {
                request(6000L) {
                    YtMusicRepository.radioMore(token, continuationVideo, audioPolicy.preferStudio || !audioPolicy.allowVideos).getOrNull()
                }
            } catch(e:CancellationException) { throw e } catch(_:Exception) { null }
                ?: break
            visited.add(token)
            add(if(expandedNativeAnchors.isNotEmpty()) page.songs.filter {
                HybridRadioIntelligence.expansionAllowed(seed,it,rootArtists,audioPolicy)
            } else page.songs)
            continuation = page.continuation?.takeIf { it !in visited }
        }
        return selected
    }
}

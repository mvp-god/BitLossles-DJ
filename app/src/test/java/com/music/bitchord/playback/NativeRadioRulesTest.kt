package com.music.bitchord.playback

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.QueueTier
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException

class NativeRadioRulesTest {
    private val seed=Song("seed","Song","Artist",null,queueEntryId="1")
    @Test fun newExplicitTrackInvalidatesStation() {
        assertTrue(NativeRadioRules.newAnchor(seed,Song("new","Other","Different",null)))
        assertTrue(NativeRadioRules.newAnchor(seed,seed.copy(queueEntryId="2")))
        assertFalse(NativeRadioRules.newAnchor(seed,seed))
        assertFalse(NativeRadioRules.newAnchor(seed,Song("next","Next","Different",null,queueTier=QueueTier.AUTOPLAY)))
    }
    @Test fun preservesServerOrderWithoutPerArtistCap() {
        val songs=(1..5).map { Song("id$it","Song $it","Artist",null) }
        val cover=Song("cover","Other (Cover)","Other",null)
        assertEquals(songs,NativeRadioRules.ordered(listOf(seed)+songs+cover+songs,listOf(seed),emptySet(),SmartRadioAudioPolicy()))
        assertEquals(songs.drop(1),NativeRadioRules.ordered(songs,emptyList(),setOf("id1"),SmartRadioAudioPolicy()))
    }
    @Test fun initialNativeListDoesNotWaitForOtherProviders() = runBlocking {
        var fallbackCalls=0
        val initial=listOf("one","two","three")
        val result=NativeRadioRules.firstBatch(native={initial},fallback={fallbackCalls++; listOf("late")})
        assertEquals(initial,result)
        assertEquals(0,fallbackCalls)
    }
    @Test fun oneValidNativeRowIsPublishedWithoutWaiting() = runBlocking {
        var fallbackCalls=0
        val result=NativeRadioRules.firstBatch(native={listOf("one")},fallback={fallbackCalls++; listOf("late")})
        assertEquals(listOf("one"),result)
        assertEquals(0,fallbackCalls)
    }
    @Test fun emptyNativeBatchUsesFallbackOnce() = runBlocking {
        var fallbackCalls=0
        val result=NativeRadioRules.firstBatch(native={emptyList<String>()},fallback={fallbackCalls++; listOf("fallback")})
        assertEquals(listOf("fallback"),result)
        assertEquals(1,fallbackCalls)
    }
    @Test fun cancelledNativeRequestNeverStartsFallback() = runBlocking {
        var fallbackCalls=0
        try {
            NativeRadioRules.firstBatch<String>(native={throw CancellationException("station changed")},fallback={fallbackCalls++; emptyList()})
            fail("Cancellation must propagate")
        } catch (_:CancellationException) {
            assertEquals(0,fallbackCalls)
        }
    }
    @Test fun nativeFastPathKeepsStrictAndSyntheticCategoriesSeparate() {
        assertTrue(NativeRadioRules.nativeFirst(false,"all",false))
        assertTrue(NativeRadioRules.nativeFirst(false,"native-1-0",true))
        assertFalse(NativeRadioRules.nativeFirst(true,"all",false))
        assertFalse(NativeRadioRules.nativeFirst(false,"sa-discover",false))
        assertFalse(NativeRadioRules.nativeFirst(false,"sa-known",false))
    }
    @Test fun nativeRefillUsesSameProviderWithoutSecondaryWait() = runBlocking {
        assertTrue(NativeRadioRules.nativeFirst(false,"all",false))
        var fallbackCalls=0
        val rows=(1..12).map { "track$it" }
        assertEquals(rows,NativeRadioRules.firstBatch(native={rows},fallback={fallbackCalls++; emptyList()}))
        assertEquals(0,fallbackCalls)
    }
    @Test fun playablePartialBatchDefersExtraNetworkWork() {
        assertTrue(NativeRadioRules.partialReady(true,1))
        assertTrue(NativeRadioRules.partialReady(true,6))
        assertFalse(NativeRadioRules.partialReady(true,0))
        assertFalse(NativeRadioRules.partialReady(false,1))
    }
    @Test fun studioEditionWinsBeforeDuplicateVideo() {
        val video=Song("v","Tema (Official Video)","A & B",null)
        val audio=Song("a","Tema","B, A",null)
        val next=Song("n","Otro tema","C",null)
        assertEquals(listOf(audio,next),NativeRadioRules.ordered(listOf(video,audio,next),emptyList(),emptySet(),SmartRadioAudioPolicy()))
    }
    @Test fun mutableRecordingIndexMatchesOriginalComparison() {
        val rows=listOf(Song("a","Tema","A & B",null),Song("b","Tema","C",null),
            Song("c","Solo","",null),Song("d","Otro","D",null))
        val candidates=rows+listOf(Song("v","Tema (Official Video)","B, A",null),
            Song("u","Tema","",null),Song("x","Solo","X",null),Song("y","Tema","Z",null),
            Song("a","Different","Z",null),Song("z","Nuevo","Z",null))
        val index=SmartRadioRanker.RecordingIndex(emptyList())
        rows.forEach(index::add)
        candidates.forEach { candidate ->
            val expected=rows.indexOfFirst { QueueBuilder.isSameRecording(it,candidate) }
            assertEquals(if(expected<0) Int.MAX_VALUE else expected,index.rank(candidate))
        }
    }
    @Test fun largeQueuePreservesUnheardNativeOrderAndRestoredCategories() {
        val history=(0 until 2000).map { Song("h$it","Song $it","Artist $it",null) }
        val repeated=history.takeLast(50).map { it.copy(videoId="video-"+it.videoId) }
        val fresh=(2000 until 2030).map { Song("n$it","Song $it","Artist $it",null) }
        val candidates=repeated+fresh+fresh
        assertEquals(fresh,NativeRadioRules.ordered(candidates,history,emptySet(),SmartRadioAudioPolicy()))
        assertEquals(fresh.take(12),RadioCategoryQueue.restore(candidates,history,12){true})
    }
}

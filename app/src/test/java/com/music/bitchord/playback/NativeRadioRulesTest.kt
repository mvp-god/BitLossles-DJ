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
        assertTrue(NativeRadioRules.nativeFirst(true,false,"all",false))
        assertTrue(NativeRadioRules.nativeFirst(true,false,"native-1-0",true))
        assertFalse(NativeRadioRules.nativeFirst(true,true,"all",false))
        assertFalse(NativeRadioRules.nativeFirst(true,false,"sa-discover",false))
        assertFalse(NativeRadioRules.nativeFirst(false,false,"all",false))
    }
}

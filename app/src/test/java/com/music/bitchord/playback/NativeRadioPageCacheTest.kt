package com.music.bitchord.playback

import com.music.bitchord.data.innertube.InnertubeParser
import com.music.bitchord.data.model.Song
import org.junit.Assert.*
import org.junit.Test

class NativeRadioPageCacheTest {
    private val filter = InnertubeParser.RadioFilter("Populares","RD","a","token")
    private val key = NativeRadioPageCache.Key("a",filter,false,true)
    private val page = InnertubeParser.RadioPage(listOf(Song("b","Song","Artist",null)),"next",emptyList())
    @Test fun cacheIsScopedToExactFilterSeedAndAudioMode() {
        val cache = NativeRadioPageCache()
        cache.put(key,page,100)
        assertEquals(page,cache.get(key,101))
        assertNull(cache.get(key.copy(seedId="different"),101))
        assertNull(cache.get(key.copy(filter=filter.copy(params="other")),101))
        assertNull(cache.get(key.copy(audio=false),101))
    }
    @Test fun expiresAndBoundsEntries() {
        val cache = NativeRadioPageCache(1,100)
        cache.put(key,page,100)
        assertNull(cache.get(key,200))
        cache.put(key,page,200)
        val second=key.copy(seedId="second")
        cache.put(second,page,201)
        assertNull(cache.get(key,202))
        assertEquals(page,cache.get(second,202))
    }
    @Test fun emptyResponsesAreNotCached() {
        val cache=NativeRadioPageCache()
        cache.put(key,InnertubeParser.RadioPage(emptyList(),null,emptyList()),10)
        assertNull(cache.get(key,11))
    }
}

package com.music.bitchord.playback

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.QueueTier
import org.junit.Assert.*
import org.junit.Test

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
}

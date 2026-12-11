package com.music.bitchord.playback

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.SmartRadioMode
import org.junit.Assert.*
import org.junit.Test

class LastFmRadioRulesTest {
    private val song=Song("id","Eres Mía","Romeo Santos",null,artistId="artist",albumId="album",albumName="Fórmula Vol. 2")
    @Test fun genreTakesPriorityOverBroadTags() {
        assertEquals(setOf("bachata"),LastFmRadioRules.genreTags(listOf("latin","Bachata","pop")))
        assertFalse(LastFmRadioRules.compatible(setOf("bachata"),setOf("salsa"),setOf("bachata"),true))
        assertTrue(LastFmRadioRules.compatible(setOf("bachata"),emptySet(),setOf("bachata"),false))
        assertFalse(LastFmRadioRules.compatible(setOf("bachata"),emptySet(),emptySet(),false))
    }
    @Test fun rejectsWrongArtistVideoAndAlbum() {
        assertTrue(LastFmRadioRules.matches("Eres Mia","Romeo Santos","Formula Vol 2",song))
        assertFalse(LastFmRadioRules.matches("Eres Mia","Romeo Santos","Otro album",song))
        assertFalse(LastFmRadioRules.matches("Eres Mia","Romeo Santos",null,song.copy(artist="Cover artist")))
        assertFalse(LastFmRadioRules.matches("Eres Mia","Romeo Santos",null,song.copy(isVideo=true)))
        assertFalse(LastFmRadioRules.matches("Eres Mia","Romeo Santos",null,song.copy(albumId=null)))
    }
    @Test fun similarUsesPopularityButDiscoveryDoesNot() {
        assertFalse(LastFmRadioRules.recognized(SmartRadioMode.SIMILAR,100,200))
        assertTrue(LastFmRadioRules.recognized(SmartRadioMode.SIMILAR,1200,200))
        assertTrue(LastFmRadioRules.recognized(SmartRadioMode.DISCOVER,100,200))
    }
}

package com.music.bitchord

import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.SmartRadioPopularRules
import org.junit.Assert.*
import org.junit.Test

class SmartRadioPopularRulesTest {
    private fun s(id: String, artist: String) = Song(id,id,artist,null)
    private val seed = s("seed","Aventura")
    private val related = s("related","Prince Royce")
    private val second = s("second","Romeo Santos")
    private val outsider = s("outside","Rock band")
    @Test fun detectsPrimaryGenreNotInfluences() {
        assertEquals("bachata",SmartRadioPopularRules.genre("Aventura is a bachata group. They incorporate hip hop and pop."))
        assertEquals("bachata",SmartRadioPopularRules.genre("Grupo de bachata con influencias de salsa y pop."))
        assertNull(SmartRadioPopularRules.genre("Salsa and bachata music"))
    }
    @Test fun verifiesPlaylistTitle() {
        assertTrue(SmartRadioPopularRules.isHitsTitle("Éxitos de Bachata","bachata"))
        assertFalse(SmartRadioPopularRules.isHitsTitle("Bachata y Reggaetón Hits","bachata"))
        assertFalse(SmartRadioPopularRules.isHitsTitle("Relax Latino","bachata"))
    }
    @Test fun playlistMustHaveRadioEvidence() {
        assertTrue(SmartRadioPopularRules.playlistFits(seed,listOf(seed,related,second),listOf(seed,related,second)))
        assertFalse(SmartRadioPopularRules.playlistFits(seed,listOf(seed,related,second),listOf(seed,outsider)))
    }
    @Test fun excludesOutsideGenreEvenIfRelated() {
        assertEquals(listOf(related),SmartRadioPopularRules.eligible(seed,listOf(related,outsider),listOf(related)))
    }
    @Test fun unknownGenreDoesNotImportOtherArtists() {
        assertEquals(listOf(seed),SmartRadioPopularRules.eligible(seed,listOf(seed,related,outsider),emptyList()))
    }
}

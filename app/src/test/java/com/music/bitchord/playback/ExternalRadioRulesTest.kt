package com.music.bitchord.playback

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.SmartRadioMode
import org.junit.Assert.*
import org.junit.Test

class ExternalRadioRulesTest {
    private fun song(title:String="Canción", artist:String="Artista", album:String?="Álbum", video:Boolean=false) =
        Song("id",title,artist,null,artistId="artist-id",albumId="album-id",albumName=album,isVideo=video)
    @Test fun specificGenreBeatsGenericTag() {
        assertTrue(ExternalRadioRules.genreMatch(setOf("bachata","latin"),setOf("bachata")))
        assertFalse(ExternalRadioRules.genreMatch(setOf("bachata","latin"),setOf("salsa","latin")))
    }
    @Test fun exactCatalogMatchRejectsCoversAndUnverifiedAlbums() {
        val albums=setOf("album")
        assertTrue(ExternalRadioRules.sameIdentity("Cancion","Artista",albums,song()))
        assertFalse(ExternalRadioRules.sameIdentity("Cancion","Artista",albums,song(artist="Otro")))
        assertFalse(ExternalRadioRules.sameIdentity("Cancion","Artista",albums,song(title="Canción Cover")))
        assertFalse(ExternalRadioRules.sameIdentity("Cancion","Artista",albums,song(album=null)))
        assertFalse(ExternalRadioRules.sameIdentity("Cancion","Artista",albums,song(video=true)))
    }
    @Test fun moodsNeedEvidence() {
        assertTrue(ExternalRadioRules.moodMatch(SmartRadioMode.PARTY,setOf("dance")))
        assertFalse(ExternalRadioRules.moodMatch(SmartRadioMode.PARTY,setOf("sad")))
        assertFalse(ExternalRadioRules.moodMatch(SmartRadioMode.RELAX,emptySet()))
    }
}

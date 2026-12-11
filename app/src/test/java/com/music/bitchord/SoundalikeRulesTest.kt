package com.music.bitchord

import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.SoundalikeRules
import com.music.bitchord.playback.SoundalikeTrack
import com.music.bitchord.playback.SmartRadioAudioPolicy
import org.junit.Assert.*
import org.junit.Test

class SoundalikeRulesTest {
    private val seed=Song("seed","(I Just) Died In Your Arms","Cutting Crew",null)
    @Test fun blocksAlternateSeedAndRemixes() {
        assertFalse(SoundalikeRules.allowed(seed,SoundalikeTrack("I Just Died in Your Arms Tonight","Michael Williams"),SmartRadioAudioPolicy()))
        assertFalse(SoundalikeRules.allowed(seed,SoundalikeTrack("Tocarte Toa (2008 / Remix)","Big Yamo"),SmartRadioAudioPolicy()))
        assertTrue(SoundalikeRules.allowed(seed,SoundalikeTrack("Shattered Dreams (Remastered 2008)","Johnny Hates Jazz"),SmartRadioAudioPolicy()))
    }
    @Test fun fusionDeduplicatesIsrcAndRewardsConsensus() {
        val a=SoundalikeTrack("A","Artist","USAAA1234567")
        val b=SoundalikeTrack("B","Artist 2","USAAA1234568")
        val c=SoundalikeTrack("C","Artist 3","USAAA1234569")
        assertEquals(listOf(b,a,c),SoundalikeRules.rank(listOf(a,b),listOf(b,c),"all"))
        assertEquals(a,SoundalikeRules.rank(listOf(a),listOf(c),"sa-similar").first())
        assertEquals(c,SoundalikeRules.rank(listOf(a),listOf(c),"sa-known").first())
    }
    @Test fun requiresCatalogIdentityAndNeverVideo() {
        val t=SoundalikeTrack("Déjame Entrar","Makano")
        val s=Song("a","Dejame Entrar","Makano",null,artistId="artist",albumId="album")
        assertTrue(SoundalikeRules.matches(t,s))
        assertFalse(SoundalikeRules.matches(t,s.copy(isVideo=true)))
        assertFalse(SoundalikeRules.matches(t,s.copy(artist="Other")))
        assertFalse(SoundalikeRules.matches(t,s.copy(albumId=null)))
    }
}

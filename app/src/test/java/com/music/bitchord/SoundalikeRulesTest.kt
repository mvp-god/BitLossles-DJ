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
        val a=SoundalikeTrack("A","Artist","USAAA1234567",90)
        val b=SoundalikeTrack("B","Artist 2","USAAA1234568",90)
        val c=SoundalikeTrack("C","Artist 3","USAAA1234569",9)
        assertEquals(listOf(b,c,a),SoundalikeRules.rank(listOf(a,b),listOf(b,c),"all"))
        assertEquals(listOf(a),SoundalikeRules.rank(listOf(a),listOf(c),"sa-similar"))
        assertEquals(listOf(c),SoundalikeRules.rank(listOf(a),listOf(c),"sa-known"))
        assertEquals(listOf(b,a),SoundalikeRules.rank(listOf(a,b),listOf(b,c),"sa-discover"))
    }
    @Test fun lowConfidenceMainIsExcludedUnlessListenersCorroborates() {
        val weak=SoundalikeTrack("Weak","Artist","USAAA1234567",30)
        val strong=SoundalikeTrack("Strong","Other","USAAA1234568",90)
        assertEquals(listOf(strong),SoundalikeRules.rank(listOf(weak,strong),emptyList(),"sa-discover"))
        assertTrue(SoundalikeRules.rank(listOf(weak,strong),listOf(weak),"sa-discover").contains(weak))
    }
    @Test fun preservesAllUnplayedRowsWhenPickingSuggestion() {
        val tiers=listOf(com.music.bitchord.data.model.QueueTier.CONTEXT,
            com.music.bitchord.data.model.QueueTier.USER_QUEUE,
            com.music.bitchord.data.model.QueueTier.AUTOPLAY,
            com.music.bitchord.data.model.QueueTier.AUTOPLAY,
            com.music.bitchord.data.model.QueueTier.AUTOPLAY)
        val plan=com.music.bitchord.playback.QueueTimeline.computeJumpOrder(tiers,0,3,true)!!
        assertEquals(listOf(0,3,1,2,4),plan.newOrderIndices)
        assertFalse(plan.promoteTargetToContext)
        assertTrue(com.music.bitchord.playback.QueueTimeline.computeJumpOrder(tiers,0,3)!!.promoteTargetToContext)
    }
    @Test fun neighborExpansionRequiresRootAffinityOrIndependentCorroboration() {
        val artists=setOf("makano","tony dize")
        val known=SoundalikeTrack("Tema","Makano")
        val unknown=SoundalikeTrack("Tema","Another Artist")
        assertTrue(SoundalikeRules.expansionAllowed(known,artists,emptySet()))
        assertFalse(SoundalikeRules.expansionAllowed(unknown,artists,setOf("makano")))
        assertTrue(SoundalikeRules.expansionAllowed(unknown,artists,setOf("makano","tony dize")))
        assertFalse(SoundalikeRules.expansionAllowed(unknown,artists,setOf("makano","unrelated")))
    }
    @Test fun seedCollaborationCreditsCanBeNormalizedWithoutAcceptingUnrelatedArtist() {
        assertEquals("MIA",SoundalikeRules.titleForQuery("MIA (con Drake)"))
        assertTrue(SoundalikeRules.sameSeed("MIA (con Drake)","Bad Bunny","MIA","Bad Bunny, Drake"))
        assertTrue(SoundalikeRules.sameSeed("MIA (con Drake)","Bad Bunny","MIA","Bad Bunny"))
        assertFalse(SoundalikeRules.sameSeed("MIA (con Drake)","Bad Bunny","MIA","Different Artist"))
        assertFalse(SoundalikeRules.sameSeed("MIA (con Drake)","Bad Bunny","MIA","Bad Bunny, Other Artist"))
    }
    @Test fun categoryExpansionPreservesSourceKind() {
        assertEquals(setOf("listeners"),SoundalikeRules.expansionKinds("sa-known"))
        assertEquals(setOf("main"),SoundalikeRules.expansionKinds("sa-similar"))
        assertEquals(setOf("main"),SoundalikeRules.expansionKinds("sa-discover"))
        assertEquals(setOf("main","listeners"),SoundalikeRules.expansionKinds("all"))
    }
    @Test fun bestRequiresCorroborationAndCannotBecomeKnown() {
        val root=SoundalikeTrack("Root","Artist","USAAA1234567",90)
        val strong=SoundalikeTrack("Other","Artist","USAAA1234568",90)
        val weak=SoundalikeTrack("Weak","Artist","USAAA1234569",3)
        val unrelated=SoundalikeTrack("Wrong","Unrelated","USAAA1234570",99)
        assertEquals(listOf(strong),SoundalikeRules.bestEligible(listOf(root),emptyList(),listOf(strong,weak,unrelated)))
        assertTrue(SoundalikeRules.rank(listOf(root),emptyList(),"sa-similar",listOf(strong)).contains(strong))
        assertFalse(SoundalikeRules.rank(listOf(root),emptyList(),"sa-known",listOf(strong)).contains(strong))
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

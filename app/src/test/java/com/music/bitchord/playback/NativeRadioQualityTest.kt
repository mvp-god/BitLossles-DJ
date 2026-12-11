package com.music.bitchord.playback

import com.music.bitchord.data.innertube.InnertubeParser
import com.music.bitchord.data.model.Song
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class NativeRadioQualityTest {
    private val balanced = RadioCoherence.BALANCED
    private val strict = RadioCoherence.STRICT

    @Test fun bachataDoesNotBecomeSalsaOrReggaeton() {
        val seed = setOf("bachata")
        assertEquals(RadioQualityRules.Verdict.MISMATCH,RadioQualityRules.compare(seed,setOf("salsa"),balanced))
        assertEquals(RadioQualityRules.Verdict.MISMATCH,RadioQualityRules.compare(seed,setOf("reggaeton"),balanced))
        assertEquals(RadioQualityRules.Verdict.MATCH,RadioQualityRules.compare(seed,setOf("bachata moderna"),balanced))
    }
    @Test fun relatedRockGenresVersusUnrelatedPop() {
        assertEquals(RadioQualityRules.Verdict.MATCH,RadioQualityRules.compare(setOf("heavy metal"),setOf("hard rock"),balanced))
        assertEquals(RadioQualityRules.Verdict.MISMATCH,RadioQualityRules.compare(setOf("heavy metal"),setOf("latin pop"),balanced))
        assertEquals(RadioQualityRules.Verdict.MISMATCH,RadioQualityRules.compare(setOf("heavy metal"),setOf("hard rock"),strict))
    }
    @Test fun unknownIsNotAnInventedGenre() {
        val unknown=RadioQualityRules.compare(setOf("bachata"),emptySet(),balanced)
        assertEquals(RadioQualityRules.Verdict.UNKNOWN,unknown)
        assertTrue(RadioQualityRules.accepts(unknown,balanced))
        assertFalse(RadioQualityRules.accepts(unknown,strict))
        assertEquals(RadioQualityRules.Verdict.MATCH,RadioQualityRules.compare(emptySet(),emptySet(),RadioCoherence.ORIGINAL))
    }
    @Test fun explicitGenreChipOverridesSeedButMoodDoesNot() {
        assertEquals(setOf("bachata"),RadioQualityRules.explicitGenre("Bachata"))
        assertEquals(setOf("rock"),RadioQualityRules.explicitGenre("Rock"))
        assertTrue(RadioQualityRules.explicitGenre("Fiesta").isEmpty())
        assertTrue(RadioQualityRules.explicitGenre("Populares").isEmpty())
    }
    @Test fun strongGenreTagsIgnoreBroadPopWhenSpecificGenreIsKnown() {
        assertEquals(setOf("bachata"),RadioQualityRules.genres(listOf("pop" to 10,"Bachata" to 9,"salsa" to 1)))
        assertTrue(RadioQualityRules.genres(listOf("latin" to 10)).isEmpty())
    }
    @Test fun alternateSeedCreditAndCoverTagsAreDetected() {
        val seed=Song("a","Mujer Amante","Rata Blanca",null)
        assertTrue(RadioQualityRules.repeatedSeedTitle(seed,Song("b","Mujer Amante","Other Artist",null)))
        assertFalse(RadioQualityRules.repeatedSeedTitle(seed,seed.copy(videoId="c")))
        assertTrue(RadioQualityRules.coverTags(listOf("cover" to 2)))
        assertFalse(RadioQualityRules.coverTags(listOf("rock" to 10,"cover" to 0)))
    }
    @Test fun editionPolicyKeepsRemastersButRejectsMixesAndGenericCredits() {
        val policy=SmartRadioAudioPolicy()
        fun song(title:String,artist:String="Original Artist")=Song("x",title,artist,null)
        assertTrue(policy.acceptsEdition(song("Mil Horas (1994 Remastered Version)")))
        assertFalse(policy.acceptsEdition(song("Down Under (Extended Mix)")))
        assertFalse(policy.acceptsEdition(song("Out of Touch (Video Mix)")))
        assertFalse(policy.acceptsEdition(song("Héroe de leyenda (Nueva mezcla)")))
        assertFalse(policy.acceptsEdition(song("Maniac - Flashdance","The Band Musical Cast")))
        assertFalse(policy.acceptsEdition(song("Your Love","80's Greatest Hits")))
        assertTrue(policy.isVideo(song("U2 - With Or Without You | U2 At The BBC","BBC Music")))
        assertTrue(policy.copy(allowRemixes=true).acceptsEdition(song("Down Under (Extended Mix)")))
    }
    @Test fun acceptsNativeRadioContinuationVariant() {
        val json=Json.parseToJsonElement("""{"playlistPanelRenderer":{"contents":[],"continuations":[{"nextRadioContinuationData":{"continuation":"next-radio-page"}}]}}""")
        assertEquals("next-radio-page",InnertubeParser.parseRadioPage(json).continuation)
    }
}

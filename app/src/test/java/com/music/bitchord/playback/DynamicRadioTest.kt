package com.music.bitchord.playback

import com.music.bitchord.data.innertube.InnertubeParser
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.SmartRadioMode
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class DynamicRadioTest {
    private fun parse(json:String) = InnertubeParser.parseRadioPage(Json.parseToJsonElement(json))
    @Test fun nativeChipLabelsAndEndpointsKeepServerOrder() {
        val page = parse("""
            {"musicQueueRenderer":{"subHeader":{"chipCloudRenderer":{"chips":[
                {"chipCloudChipRenderer":{"text":{"runs":[{"text":"Todo"}]}}},
                {"chipCloudChipRenderer":{"text":{"simpleText":"Música conocida"},"navigationEndpoint":{"queueUpdateCommand":{"fetchContentsCommand":{"watchEndpoint":{"videoId":"seed","playlistId":"RDseed","params":"known-token","index":2}}}}}},
                {"chipCloudChipRenderer":{"text":{"runs":[{"text":"Populares"}]},"navigationEndpoint":{"watchEndpoint":{"playlistId":"RDpop","params":"popular-token"}}}},
                {"chipCloudChipRenderer":{"text":{"runs":[{"text":"Bachata"}]},"navigationEndpoint":{"watchEndpoint":{"playlistId":"RDgenre"}}}},
                {"chipCloudChipRenderer":{"text":{"runs":[{"text":"No endpoint"}]}}}
            ]}}},"content":{"playlistPanelRenderer":{"contents":[]}}}}
        """.trimIndent())
        assertEquals(listOf("Música conocida","Populares","Bachata"),page.filters.map{it.label})
        assertEquals("known-token",page.filters[0].params)
        assertEquals("seed",page.filters[0].videoId)
        assertEquals("2",page.filters[0].watch?.get("index").toString())
        assertEquals("RDgenre",page.filters[2].playlistId)
    }
    @Test fun absentChipsAreNotInvented() {
        assertTrue(parse("""{"musicQueueRenderer":{"content":{"playlistPanelRenderer":{"contents":[]}}}}""").filters.isEmpty())
    }
    @Test fun filterIdsAreInvalidatedOnStationReset() {
        val seed=Song("a","Song","Artist",null)
        val filters=listOf(InnertubeParser.RadioFilter("Fiesta","RDseed","a","party"))
        SmartRadioSession.resetCategories()
        try {
            val station=SmartRadioStation(seed,SmartRadioMode.ALL,inheritedFilters=filters)
            SmartRadioSession.publish(station)
            val id=SmartRadioSession.categories.value.last().first
            assertEquals("Fiesta",SmartRadioSession.endpoint(id)?.label)
            SmartRadioSession.publish(station)
            assertEquals(id,SmartRadioSession.categories.value.last().first)
            SmartRadioSession.resetCategories()
            assertNull(SmartRadioSession.endpoint(id))
            assertEquals(listOf("all" to "Todo"),SmartRadioSession.categories.value)
        } finally { SmartRadioSession.resetCategories() }
    }
}

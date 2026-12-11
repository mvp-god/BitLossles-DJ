package com.music.bitchord

import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.SmartRadioAudioPolicy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SmartRadioAudioPolicyTest {
    private fun song(id: String, title: String, video: Boolean = false, artist: String = "A") =
        Song(id, title, artist, null, isVideo = video)
    private val studio = song("audio", "Tema")
    private val video = song("video", "Tema (Official Video)", true)

    @Test fun studioDefault() = runBlocking {
        val policy = SmartRadioAudioPolicy()
        assertEquals(listOf(studio), policy.prepare(emptyList(), listOf(video), 20) { studio })
    }
    @Test fun noUnverifiedFallback() = runBlocking {
        assertTrue(SmartRadioAudioPolicy().prepare(emptyList(), listOf(video), 20) { it }.isEmpty())
        assertTrue(SmartRadioAudioPolicy().prepare(emptyList(), listOf(video), 20) { song("wrong", "Otra") }.isEmpty())
    }
    @Test fun videosCanBeAllowed() = runBlocking {
        assertEquals(listOf(video), SmartRadioAudioPolicy(allowVideos = true).prepare(emptyList(), listOf(video), 20) { null })
    }
    @Test fun noDuplicateAfterResolution() = runBlocking {
        assertTrue(SmartRadioAudioPolicy().prepare(listOf(studio), listOf(video), 20) { studio }.isEmpty())
    }
    @Test fun editionToggles() {
        val policy = SmartRadioAudioPolicy()
        val live = song("live", "Tema (En vivo)")
        val remix = song("remix", "Tema (Remix)")
        assertFalse(policy.acceptsEdition(live))
        assertFalse(policy.acceptsEdition(remix))
        assertTrue(policy.copy(allowLive = true).acceptsEdition(live))
        assertTrue(policy.copy(allowRemixes = true).acceptsEdition(remix))
        assertTrue(policy.acceptsEdition(song("ordinary", "Live Forever")))
    }
    @Test fun boundedLookups() = runBlocking {
        var attempts = 0
        val videos = (1..20).map { song("v$it", "Tema $it (Official Video)", true) }
        SmartRadioAudioPolicy().prepare(emptyList(), videos, 20) { attempts++; null }
        assertEquals(SmartRadioAudioPolicy.MAX_LOOKUPS, attempts)
    }
}

package com.music.bitchord.playback.dj

import org.junit.Assert.*
import org.junit.Test

class PhraseCycleTest {
    @Test fun allPhrasesBeforeRepeat() {
        val cycle = PhraseCycle(List(200) { "Frase " + it }) { 0 }
        var used = emptySet<Int>()
        var last = -1
        repeat(200) {
            val (id, next) = cycle.next(used, last)
            assertFalse(id in used)
            used = next
            last = id
        }
        assertEquals(200, used.size)
        val (next, reset) = cycle.next(used, last)
        assertNotEquals(last, next)
        assertEquals(setOf(next), reset)
    }
    @Test fun resumesPersistedRotation() {
        val cycle = PhraseCycle(listOf("Uno", "Dos", "Tres")) { 0 }
        assertEquals(2, cycle.next(setOf(0, 1), 1).first)
    }
    @Test fun formatsMetadata() {
        val cycle = PhraseCycle(listOf("Suena:"))
        assertEquals("Suena: Tema, de Artista.", cycle.message(0, "Tema", "Artista", null))
        assertEquals("Son las 12:00. Suena: Tema.", cycle.message(0, "Tema", "", "12:00"))
    }
}

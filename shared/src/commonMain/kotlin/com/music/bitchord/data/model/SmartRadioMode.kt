package com.music.bitchord.data.model

/** Experimental personal radio filters. Default preserves the upstream radio. */
enum class SmartRadioMode(val label: String) {
    ALL("Todas"),
    KNOWN("Conocidas"),
    POPULAR("Populares"),
    DISCOVER("Por descubrir"),
    SIMILAR("Similares")
}

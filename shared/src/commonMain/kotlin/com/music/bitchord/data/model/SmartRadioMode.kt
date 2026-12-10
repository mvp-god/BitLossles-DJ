package com.music.bitchord.data.model

enum class SmartRadioMode(val label: String, val sourceLabels: Set<String>) {
    ALL("Todas", emptySet()),
    POPULAR("Populares", setOf("popular", "populares", "popular music", "top songs", "exitos")),
    DISCOVER("Por descubrir", setOf("discover", "discovery", "por descubrir", "descubrir", "discover new music", "unfamiliar", "new music")),
    SIMILAR("Similares", setOf("similar", "similares", "related", "relacionadas")),
    PARTY("Fiesta", setOf("party", "fiesta", "fiestas", "party music", "para fiestas")),
    RELAX("Relax", setOf("relax", "chill", "relajacion", "relajarse", "relaxing", "chill out", "chillout")),
    SAD("Melancólicas", setOf("sad", "sad music", "triste", "tristes", "tristeza", "melancolia", "melancolicas", "melancholy", "heartbreak", "desamor"));
    val isMood: Boolean get() = this == PARTY || this == RELAX || this == SAD
}

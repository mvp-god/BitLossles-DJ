package com.music.bitchord.playback
import com.music.bitchord.data.model.SmartRadioMode
import com.music.bitchord.data.innertube.InnertubeParser
import kotlinx.coroutines.flow.MutableStateFlow

/** Filter tokens are session scoped and never travel through the UI. */
internal object SmartRadioSession {
    val mode = MutableStateFlow(SmartRadioMode.ALL)
    val busy = MutableStateFlow(false)
    val message = MutableStateFlow("")
    val categories = MutableStateFlow(listOf("all" to "Todo"))
    val selectedCategory = MutableStateFlow("all")
    private var epoch = 0L
    private var endpoints = emptyMap<String, InnertubeParser.RadioFilter>()
    fun resetCategories() {
        epoch++
        endpoints = emptyMap()
        categories.value = listOf("all" to "Todo")
        selectedCategory.value = "all"
    }
    fun showSoundalike(categoryId: String) {
        if (categories.value.none { SoundalikeCategories.isLocal(it.first) }) {
            endpoints = emptyMap()
            categories.value = SoundalikeCategories.labels.toList()
        }
        selectedCategory.value = categoryId.takeIf { id -> categories.value.any { it.first == id } } ?: "all"
    }
    fun publish(station: SmartRadioStation) {
        if (station.soundalikeActive) {
            val filters = station.nativeFilters.distinct().filterNot { RecoveryRanking.isPopular(SmartRadioRanker.normalize(it.label)) }
            if (filters != endpoints.values.toList()) {
                epoch++
                endpoints = filters.mapIndexed { i, filter -> "native-$epoch-$i" to filter }.toMap()
            }
            val base = SoundalikeCategories.labels.toList()
            val extra = endpoints.filterValues { filter ->
                val label = com.music.bitchord.playback.SmartRadioRanker.normalize(filter.label)
                label in setOf("fiesta","party","relax","chill","melancolicas","sad","tristes")
            }.map { it.key to it.value.label }
            categories.value = base + extra
            selectedCategory.value = station.categoryId.takeIf { id -> categories.value.any { it.first == id } } ?: "all"
            return
        }
        if(station.categoryId != "all") {
            selectedCategory.value = station.categoryId
            return
        }
        val filters = station.nativeFilters.distinct().filterNot { RecoveryRanking.isPopular(SmartRadioRanker.normalize(it.label)) }
        if(filters == endpoints.values.toList() && categories.value.none { SoundalikeCategories.isLocal(it.first) }) {
            selectedCategory.value = "all"
            return
        }
        epoch++
        endpoints = filters.mapIndexed { i, filter -> "native-$epoch-$i" to filter }.toMap()
        categories.value = listOf("all" to "Todo") + endpoints.map { it.key to it.value.label }
        selectedCategory.value = "all"
    }
    fun endpoint(id: String): InnertubeParser.RadioFilter? = endpoints[id]
}

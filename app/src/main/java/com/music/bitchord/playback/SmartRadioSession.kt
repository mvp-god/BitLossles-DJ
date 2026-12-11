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
        endpoints = emptyMap()
        categories.value = SoundalikeCategories.labels.toList()
        selectedCategory.value = categoryId.takeIf { it in SoundalikeCategories.labels } ?: "all"
    }
    fun publish(station: SmartRadioStation) {
        if (station.soundalikeActive) {
            showSoundalike(station.categoryId)
            return
        }
        if(station.categoryId != "all") {
            selectedCategory.value = station.categoryId
            return
        }
        val filters = station.nativeFilters.distinct()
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

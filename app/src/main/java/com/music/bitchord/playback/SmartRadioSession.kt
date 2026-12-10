package com.music.bitchord.playback

import com.music.bitchord.data.model.SmartRadioMode
import kotlinx.coroutines.flow.MutableStateFlow

/** UI and service run in the same process. Selection is session-scoped. */
internal object SmartRadioSession {
    val mode = MutableStateFlow(SmartRadioMode.ALL)
    val busy = MutableStateFlow(false)
    val message = MutableStateFlow("")
}

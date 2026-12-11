package com.music.bitchord.data

import com.music.bitchord.data.RadioPreferenceMemory.Entry

/** Pure conflict resolution; no Android, Google, storage or dispatcher initialization. */
internal object RadioPreferenceMerge {
    fun merge(a:Map<String,Entry>,b:Map<String,Entry>):Map<String,Entry> {
        val result=a.toMutableMap()
        for((key,value) in b) {
            val previous=result[key]
            if(previous==null || value.time>previous.time || (value.time==previous.time && value.origin>previous.origin))
                result[key]=value
        }
        return result
    }
}

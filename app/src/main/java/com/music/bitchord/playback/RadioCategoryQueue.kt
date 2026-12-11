package com.music.bitchord.playback

import com.music.bitchord.data.model.Song

internal object RadioCategoryQueue {
    fun restore(pending:List<Song>,protected:List<Song>,limit:Int,
        allowed:(Song)->Boolean):List<Song> {
        if(limit<=0) return emptyList()
        val out=ArrayList<Song>()
        for(song in pending) {
            if(!allowed(song) || protected.any { QueueBuilder.isSameRecording(it,song) } ||
                out.any { QueueBuilder.isSameRecording(it,song) }) continue
            out.add(song)
            if(out.size>=limit) break
        }
        return out
    }
}

package com.music.bitchord.playback

import com.music.bitchord.data.model.Song

internal object RadioCategoryQueue {
    fun restore(pending:List<Song>,protected:List<Song>,limit:Int,
        allowed:(Song)->Boolean):List<Song> {
        if(limit<=0) return emptyList()
        val out=ArrayList<Song>()
        val taken=SmartRadioRanker.RecordingIndex(protected)
        for(song in pending) {
            if(!allowed(song) || taken.contains(song)) continue
            out.add(song)
            taken.add(song)
            if(out.size>=limit) break
        }
        return out
    }
}

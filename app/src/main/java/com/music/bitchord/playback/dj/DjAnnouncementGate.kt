package com.music.bitchord.playback.dj

/** A canceled synthesis is not a played announcement. All calls on service main thread. */
internal class DjAnnouncementGate {
    private var key: String? = null
    private var announced = false
    private var attempts = 0
    private var retryAt = 0L
    private var lastAt: Long? = null

    fun observe(track: String?): Boolean {
        if (track == key) return false
        key = track
        announced = false
        attempts = 0
        retryAt = 0L
        return true
    }
    fun reset() { observe(null); lastAt = null }
    fun canStart(now: Long, intervalMs: Long): Boolean =
        key != null && !announced && attempts < 3 && now >= retryAt &&
            (lastAt?.let { now - it >= intervalMs } ?: true)
    fun started(now: Long) { announced = true; lastAt = now }
    fun failed(now: Long) { if (!announced) { attempts++; retryAt = now + 3000L * attempts } }
    fun interrupted(now: Long) { if (!announced) retryAt = now + 500L }
    fun wasAnnounced() = announced
    fun exhausted() = attempts >= 3
}

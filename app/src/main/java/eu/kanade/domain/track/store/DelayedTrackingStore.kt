package eu.kanade.domain.track.store

import android.content.Context
import androidx.core.content.edit
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat

class DelayedTrackingStore(context: Context) {

    /**
     * Preference file where queued tracking updates are stored.
     */
    private val preferences = context.getSharedPreferences("tracking_queue", Context.MODE_PRIVATE)

    fun add(trackId: Long, lastChapterRead: Double, readDate: Long) {
        val previousLastChapterRead = preferences.getFloat(trackId.toString(), 0f)
        if (lastChapterRead.toFloat() > previousLastChapterRead) {
            logcat(LogPriority.DEBUG) { "Queuing track item: $trackId, last chapter read: $lastChapterRead" }
            preferences.edit {
                putFloat(trackId.toString(), lastChapterRead.toFloat())
                if (!preferences.contains("${trackId}_first")) putLong("${trackId}_first", readDate)
                putLong("${trackId}_last", readDate)
            }
        }
    }

    fun remove(trackId: Long) {
        preferences.edit {
            remove(trackId.toString())
            remove("${trackId}_first")
            remove("${trackId}_last")
        }
    }

    fun getItems(): List<DelayedTrackingItem> = preferences.all.keys.mapNotNull { it.toLongOrNull()?.let(::get) }

    fun get(trackId: Long): DelayedTrackingItem? {
        val chapter = preferences.getFloat(trackId.toString(), 0f)
        if (chapter <= 0f) return null
        return DelayedTrackingItem(
            trackId = trackId,
            lastChapterRead = chapter,
            firstReadDate = preferences.getLong("${trackId}_first", 0L),
            lastReadDate = preferences.getLong("${trackId}_last", 0L),
        )
    }

    // Older queues contain only progress. Dates use the same units as the tracker in the database.
    data class DelayedTrackingItem(
        val trackId: Long,
        val lastChapterRead: Float,
        val firstReadDate: Long,
        val lastReadDate: Long,
    )
}

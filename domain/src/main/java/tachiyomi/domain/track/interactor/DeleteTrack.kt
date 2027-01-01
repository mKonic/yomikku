package tachiyomi.domain.track.interactor

import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.track.repository.TrackRepository

class DeleteTrack(
    private val trackRepository: TrackRepository,
) {

    /** @return false when the database fails, so the track is still there. */
    suspend fun await(mangaId: Long, trackerId: Long): Boolean {
        return try {
            trackRepository.delete(mangaId, trackerId)
            true
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            false
        }
    }
}

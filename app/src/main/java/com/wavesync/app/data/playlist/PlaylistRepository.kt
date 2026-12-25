package com.wavesync.app.data.playlist

import android.content.Context
import com.wavesync.app.data.library.AudioTrack
import kotlinx.coroutines.flow.Flow

class PlaylistRepository(context: Context) {
    private val dao = WaveSyncDatabase.getInstance(context).playlistDao()

    fun observePlaylists(): Flow<List<PlaylistSummary>> = dao.observePlaylistSummaries()

    fun observeTracks(playlistId: Long): Flow<List<PlaylistTrackEntity>> =
        dao.observeTracksForPlaylist(playlistId)

    suspend fun createPlaylist(name: String): Long {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return -1L
        return dao.insertPlaylist(PlaylistEntity(name = trimmed))
    }

    suspend fun renamePlaylist(playlistId: Long, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isNotEmpty()) {
            dao.renamePlaylist(playlistId, trimmed)
        }
    }

    suspend fun deletePlaylist(playlistId: Long) {
        dao.deletePlaylist(playlistId)
    }

    suspend fun addTrack(playlistId: Long, track: AudioTrack) {
        val nextPos = dao.getMaxPosition(playlistId) + 1
        dao.insertTrack(
            PlaylistTrackEntity(
                playlistId = playlistId,
                trackUri = track.uri.toString(),
                title = track.title,
                artist = track.artist,
                album = track.album,
                albumId = track.albumId,
                durationMs = track.durationMs,
                position = nextPos
            )
        )
    }

    suspend fun removeTrack(trackEntryId: Long) {
        dao.deleteTrack(trackEntryId)
    }

    suspend fun moveTrack(playlistId: Long, fromIndex: Int, toIndex: Int) {
        val current = dao.getTracksForPlaylist(playlistId).toMutableList()
        if (fromIndex !in current.indices || toIndex !in current.indices || fromIndex == toIndex) {
            return
        }
        val item = current.removeAt(fromIndex)
        current.add(toIndex, item)
        dao.reorderTracks(current.map { it.id })
    }
}

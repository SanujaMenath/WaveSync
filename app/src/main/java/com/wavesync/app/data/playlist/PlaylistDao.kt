package com.wavesync.app.data.playlist

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface PlaylistDao {

    @Query(
        """
        SELECT p.id, p.name, p.createdAt,
               COUNT(t.id) AS trackCount,
               COALESCE(SUM(t.durationMs), 0) AS totalDurationMs
        FROM playlists p
        LEFT JOIN playlist_tracks t ON p.id = t.playlistId
        GROUP BY p.id
        ORDER BY p.createdAt DESC
        """
    )
    fun observePlaylistSummaries(): Flow<List<PlaylistSummary>>

    @Query("SELECT * FROM playlist_tracks WHERE playlistId = :playlistId ORDER BY position ASC, id ASC")
    fun observeTracksForPlaylist(playlistId: Long): Flow<List<PlaylistTrackEntity>>

    @Query("SELECT * FROM playlist_tracks WHERE playlistId = :playlistId ORDER BY position ASC, id ASC")
    suspend fun getTracksForPlaylist(playlistId: Long): List<PlaylistTrackEntity>

    @Insert
    suspend fun insertPlaylist(playlist: PlaylistEntity): Long

    @Query("UPDATE playlists SET name = :newName WHERE id = :playlistId")
    suspend fun renamePlaylist(playlistId: Long, newName: String)

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun deletePlaylist(playlistId: Long)

    @Query("SELECT COALESCE(MAX(position), -1) FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun getMaxPosition(playlistId: Long): Int

    @Insert
    suspend fun insertTrack(track: PlaylistTrackEntity): Long

    @Query("DELETE FROM playlist_tracks WHERE id = :trackEntryId")
    suspend fun deleteTrack(trackEntryId: Long)

    @Query("UPDATE playlist_tracks SET position = :position WHERE id = :trackEntryId")
    suspend fun updateTrackPosition(trackEntryId: Long, position: Int)

    @Transaction
    suspend fun reorderTracks(orderedTrackIds: List<Long>) {
        orderedTrackIds.forEachIndexed { index, id ->
            updateTrackPosition(id, index)
        }
    }
}

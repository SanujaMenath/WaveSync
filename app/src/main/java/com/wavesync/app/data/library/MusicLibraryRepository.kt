package com.wavesync.app.data.library

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MusicLibraryRepository(private val context: Context) {

    suspend fun loadAudioTracks(): List<AudioTrack> = withContext(Dispatchers.IO) {
        val tracks = mutableListOf<AudioTrack>()
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI

        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.IS_MUSIC
        )

        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} > 0"
        val sortOrder = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"

        try {
            context.contentResolver.query(
                collection,
                projection,
                selection,
                null,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val dateAddedCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val uri = ContentUris.withAppendedId(collection, id)
                    val rawTitle = cursor.getString(titleCol)?.trim()
                    val rawArtist = cursor.getString(artistCol)?.trim()
                    val rawAlbum = cursor.getString(albumCol)?.trim()

                    val title = if (rawTitle.isNullOrEmpty() || rawTitle == "<unknown>") {
                        "Unknown Title"
                    } else rawTitle

                    val artist = if (rawArtist.isNullOrEmpty() || rawArtist == "<unknown>") {
                        "Unknown Artist"
                    } else rawArtist

                    val album = if (rawAlbum.isNullOrEmpty() || rawAlbum == "<unknown>") {
                        "Unknown Album"
                    } else rawAlbum

                    tracks.add(
                        AudioTrack(
                            id = id,
                            uri = uri,
                            title = title,
                            artist = artist,
                            album = album,
                            albumId = cursor.getLong(albumIdCol),
                            durationMs = cursor.getLong(durationCol).coerceAtLeast(0L),
                            dateAdded = cursor.getLong(dateAddedCol)
                        )
                    )
                }
            }
        } catch (_: SecurityException) {
            // Permission revoked or missing.
        } catch (_: Exception) {
            // Ignore malformed MediaStore rows.
        }

        tracks
    }

    fun filterAndSort(
        tracks: List<AudioTrack>,
        query: String,
        sortOrder: SortOrder
    ): List<AudioTrack> {
        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) {
            tracks
        } else {
            tracks.filter {
                it.title.lowercase().contains(q) ||
                    it.artist.lowercase().contains(q) ||
                    it.album.lowercase().contains(q)
            }
        }

        return when (sortOrder) {
            SortOrder.TITLE -> filtered.sortedBy { it.title.lowercase() }
            SortOrder.ARTIST -> filtered.sortedWith(
                compareBy({ it.artist.lowercase() }, { it.title.lowercase() })
            )
            SortOrder.DURATION -> filtered.sortedByDescending { it.durationMs }
            SortOrder.DATE_ADDED -> filtered.sortedByDescending { it.dateAdded }
        }
    }
}

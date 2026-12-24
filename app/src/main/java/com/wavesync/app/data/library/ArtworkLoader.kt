package com.wavesync.app.data.library

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object ArtworkLoader {
    private val cache = object : LruCache<Long, Bitmap>(64) {}

    suspend fun loadAlbumArt(context: Context, albumId: Long, trackUri: Uri? = null): Bitmap? {
        if (albumId <= 0L && trackUri == null) return null
        if (albumId > 0L) {
            cache.get(albumId)?.let { return it }
        }

        return withContext(Dispatchers.IO) {
            val bitmap = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && trackUri != null) {
                    context.contentResolver.loadThumbnail(trackUri, Size(128, 128), null)
                } else if (albumId > 0L) {
                    val albumArtUri = ContentUris.withAppendedId(
                        Uri.parse("content://media/external/audio/albumart"),
                        albumId
                    )
                    context.contentResolver.openInputStream(albumArtUri)?.use { stream ->
                        BitmapFactory.decodeStream(stream)
                    }
                } else {
                    null
                }
            } catch (_: Exception) {
                null
            }

            if (bitmap != null && albumId > 0L) {
                cache.put(albumId, bitmap)
            }
            bitmap
        }
    }
}

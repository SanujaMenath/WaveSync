package com.wavesync.app.data.library

import android.net.Uri

enum class SortOrder(val label: String) {
    TITLE("Title"),
    ARTIST("Artist"),
    DURATION("Duration"),
    DATE_ADDED("Recent")
}

data class AudioTrack(
    val id: Long,
    val uri: Uri,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: Long,
    val durationMs: Long,
    val dateAdded: Long
)

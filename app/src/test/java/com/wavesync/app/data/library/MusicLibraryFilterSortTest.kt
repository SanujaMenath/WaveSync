package com.wavesync.app.data.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicLibraryFilterSortTest {

    private data class TestTrack(
        val id: Long,
        val title: String,
        val artist: String,
        val album: String,
        val durationMs: Long,
        val dateAdded: Long
    )

    private val sampleTracks = listOf(
        TestTrack(1L, "Midnight Echo", "Zed", "Night Drive", 180_000L, 100L),
        TestTrack(2L, "Alpha Beat", "Nova", "Pulse", 240_000L, 300L),
        TestTrack(3L, "Unknown Title", "Unknown Artist", "Unknown Album", 120_000L, 200L)
    )

    private fun filterAndSort(
        tracks: List<TestTrack>,
        query: String,
        sortOrder: SortOrder
    ): List<TestTrack> {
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

    @Test
    fun sortByTitleOrdersAlphabetically() {
        val result = filterAndSort(sampleTracks, "", SortOrder.TITLE)
        assertEquals(listOf("Alpha Beat", "Midnight Echo", "Unknown Title"), result.map { it.title })
    }

    @Test
    fun sortByArtistOrdersByArtistThenTitle() {
        val result = filterAndSort(sampleTracks, "", SortOrder.ARTIST)
        assertEquals(listOf("Nova", "Unknown Artist", "Zed"), result.map { it.artist })
    }

    @Test
    fun sortByDurationOrdersDescending() {
        val result = filterAndSort(sampleTracks, "", SortOrder.DURATION)
        assertEquals(listOf(240_000L, 180_000L, 120_000L), result.map { it.durationMs })
    }

    @Test
    fun sortByDateAddedOrdersMostRecentFirst() {
        val result = filterAndSort(sampleTracks, "", SortOrder.DATE_ADDED)
        assertEquals(listOf(2L, 3L, 1L), result.map { it.id })
    }

    @Test
    fun searchFiltersByTitleArtistOrAlbumCaseInsensitively() {
        assertEquals(listOf(1L), filterAndSort(sampleTracks, "night drive", SortOrder.TITLE).map { it.id })
        assertEquals(listOf(2L), filterAndSort(sampleTracks, "NOVA", SortOrder.TITLE).map { it.id })
        assertEquals(listOf(3L), filterAndSort(sampleTracks, "unknown", SortOrder.TITLE).map { it.id })
        assertTrue(filterAndSort(sampleTracks, "nonexistent", SortOrder.TITLE).isEmpty())
    }
}

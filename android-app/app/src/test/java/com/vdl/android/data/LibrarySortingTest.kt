package com.vdl.android.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class LibrarySortingTest {

    private fun entry(title: String, timestamp: Long): LibraryEntry = LibraryEntry(
        VideoItem(
            file = File("$title.mp4"),
            title = title,
            timestamp = timestamp,
            sizeBytes = 1,
        ),
    )

    private val alpha = entry("Alpha clip", 3)
    private val beta = entry("beta clip", 1)
    private val gamma = entry("Gamma clip", 2)
    private val videos = listOf(alpha, beta, gamma)

    @Test
    fun newestIsTheDefaultDescendingOrder() {
        val sorted = LibrarySorting.sort(videos, LibrarySort.NEWEST)

        assertEquals(listOf(alpha, gamma, beta), sorted)
    }

    @Test
    fun oldestSortsAscending() {
        val sorted = LibrarySorting.sort(videos, LibrarySort.OLDEST)

        assertEquals(listOf(beta, gamma, alpha), sorted)
    }

    @Test
    fun titleSortIgnoresCase() {
        val sorted = LibrarySorting.sort(videos, LibrarySort.TITLE)

        assertEquals(listOf(alpha, beta, gamma), sorted)
    }

    @Test
    fun favoritesFilterKeepsOnlyFavoriteKeys() {
        val filtered = VideoFilter.filterEntries(
            videos = videos,
            filter = DateFilter.ALL,
            favoritesOnly = true,
            favoriteKeys = setOf(gamma.key),
        )

        assertEquals(listOf(gamma), filtered)
    }

    @Test
    fun favoritesFilterCanBeCombinedWithQuery() {
        val filtered = VideoFilter.filterEntries(
            videos = videos,
            filter = DateFilter.ALL,
            query = "clip",
            favoritesOnly = true,
            favoriteKeys = setOf(alpha.key, beta.key),
        )

        assertEquals(listOf(alpha, beta), filtered)
    }
}

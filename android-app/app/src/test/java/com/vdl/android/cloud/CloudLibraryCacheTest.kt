package com.vdl.android.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CloudLibraryCacheTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun clearingOneAccountDoesNotExposeItToAnother() {
        val cache = CloudLibraryCache(temporaryFolder.root)
        cache.save("alice", library("alice-video"))
        cache.save("bob", library("bob-video"))

        cache.clear("alice")

        assertNull(cache.load("alice"))
        assertEquals(
            listOf("bob-video"),
            cache.load("bob")?.videos?.map { it.id },
        )
    }

    @Test
    fun accountsWithoutACacheReceiveNothing() {
        val cache = CloudLibraryCache(temporaryFolder.root)
        cache.save("alice", library("alice-video"))
        assertNull(cache.load("bob"))
    }

    @Test
    fun corruptedCacheIsIgnoredInsteadOfThrowing() {
        val cache = CloudLibraryCache(temporaryFolder.root)
        temporaryFolder.root.resolve("library_bob.json").writeText("{ broken")
        assertNull(cache.load("bob"))
    }

    private fun library(videoId: String) = CloudLibrary(
        videos = listOf(
            CloudVideo(
                id = videoId,
                status = "available",
                fileName = "$videoId.mp4",
                title = videoId,
                creator = "",
                platform = "YouTube",
                durationSeconds = 0,
                webpageUrl = "",
                sourceId = "",
                sizeBytes = 1,
                contentType = "video/mp4",
                downloadedAt = 1,
            ),
        ),
        usage = CloudUsage(usedBytes = 1),
        limits = CloudLimits(userQuotaBytes = 10),
        syncedAt = 1,
    )
}

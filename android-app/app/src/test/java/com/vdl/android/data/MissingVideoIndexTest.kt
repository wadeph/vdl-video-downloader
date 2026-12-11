package com.vdl.android.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MissingVideoIndexTest {

    private val remoteId = "DgqD3EZP_eO"

    private fun metadata(
        title: String = "Clip",
        creator: String = "alice",
        platform: String = "Instagram",
        webpageUrl: String = "https://www.instagram.com/reel/$remoteId/",
        thumbnailUrl: String = "https://example.com/thumb.jpg",
    ) = VideoMetadata(
        title = title,
        creator = creator,
        platform = platform,
        durationSeconds = 12,
        likeCount = 34,
        webpageUrl = webpageUrl,
        thumbnailUrl = thumbnailUrl,
        remoteId = remoteId,
    )

    @Test
    fun missingMetadataIsRestoredAsAnUnavailableCard() {
        val name = "Clip [$remoteId].mp4"
        val items = MissingVideoIndex.from(mapOf(name to metadata()), emptyList())

        assertEquals(1, items.size)
        val item = items.single()
        assertFalse(item.hasSource)
        assertEquals(name, item.name)
        assertEquals("Clip", item.title)
        assertEquals("alice", item.creator)
        assertEquals("Instagram", item.platform)
        assertEquals("https://www.instagram.com/reel/$remoteId/", item.webpageUrl)
        assertEquals("https://example.com/thumb.jpg", item.thumbnailUrl)
        assertEquals("missing:$name", item.storageKey)
    }

    @Test
    fun existingFileIsNotDuplicated() {
        val name = "Clip [$remoteId].mp4"
        val present = listOf(
            VideoItem(file = File(name), title = "Clip", timestamp = 1, sizeBytes = 10),
        )

        assertTrue(MissingVideoIndex.from(mapOf(name to metadata()), present).isEmpty())
    }

    @Test
    fun renamedMediaFileIsMatchedByRemoteId() {
        val present = listOf(
            VideoItem(
                file = File("Renamed [$remoteId].mp4"),
                title = "Renamed",
                timestamp = 1,
                sizeBytes = 10,
                platform = "Instagram",
                remoteId = remoteId,
            ),
        )

        assertTrue(
            MissingVideoIndex.from(mapOf("Clip [$remoteId].mp4" to metadata()), present).isEmpty(),
        )
    }

    @Test
    fun sameRemoteIdOnAnotherPlatformIsNotTreatedAsTheSameVideo() {
        val present = listOf(
            VideoItem(
                file = File("YouTube clip [$remoteId].mp4"),
                title = "YouTube clip",
                timestamp = 1,
                sizeBytes = 10,
                platform = "YouTube",
                remoteId = remoteId,
            ),
        )

        val missing = MissingVideoIndex.from(
            mapOf("Clip [$remoteId].mp4" to metadata(platform = "Instagram")),
            present,
        )
        assertEquals(1, missing.size)
        assertEquals("Instagram", missing.single().platform)
    }

    @Test
    fun missingEntryWithoutOriginalLinkIsStillListed() {
        val name = "Old clip.mp4"
        val item = MissingVideoIndex.from(
            mapOf(name to metadata(title = "", webpageUrl = "")),
            emptyList(),
        ).single()

        assertFalse(item.hasSource)
        assertNull(item.webpageUrl)
    }
}

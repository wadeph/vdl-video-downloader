package com.vdl.android.data

import com.vdl.android.cloud.CloudSyncStatus
import com.vdl.android.cloud.CloudVideo
import com.vdl.android.cloud.UploadProgress
import com.vdl.android.cloud.UploadWorkState
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudLibraryMergeTest {

    private fun local(
        name: String = "clip.mp4",
        remoteId: String = "remote-1",
        cloudId: String? = "cloud-1",
        timestamp: Long = 1_000L,
        likeCount: Long = 0L,
    ) = VideoItem(
        file = File(name).apply {
            if (!exists()) writeText("test-video")
            deleteOnExit()
        },
        title = "Local video",
        timestamp = timestamp,
        sizeBytes = 2_048L,
        creator = "Creator",
        platform = "YouTube",
        likeCount = likeCount,
        remoteId = remoteId,
        cloudId = cloudId,
    )

    private fun cloud(
        id: String = "cloud-1",
        sourceId: String = "remote-1",
        status: String = "available",
        timestamp: Long = 1_000L,
        likeCount: Long = 0L,
    ) = CloudVideo(
        id = id,
        status = status,
        fileName = "clip.mp4",
        title = "Cloud video",
        creator = "Creator",
        platform = "YouTube",
        durationSeconds = 12,
        likeCount = likeCount,
        webpageUrl = "https://example.com",
        sourceId = sourceId,
        sizeBytes = 2_048L,
        contentType = "video/mp4",
        downloadedAt = timestamp,
        sha256 = "a".repeat(64),
        thumbnailUrl = "https://example.com/thumb.jpg",
    )

    @Test
    fun localAndCloudWithSameCloudIdMergeIntoOneSyncedCard() {
        val entries = LibraryMerger.merge(
            listOf(local()),
            listOf(cloud()),
        )
        assertEquals(1, entries.size)
        val entry = entries.single()
        assertEquals("Local video", entry.title)
        assertEquals(CloudSyncStatus.SYNCED, entry.syncStatus)
        assertTrue(entry.offlineAvailable)
        assertFalse(entry.cloudOnly)
        assertEquals("cloud-1", entry.cloud?.id)
    }

    @Test
    fun likeCountPrefersLocalValueAndFallsBackToCloudValue() {
        val merged = LibraryMerger.merge(
            listOf(local(likeCount = 1_200L)),
            listOf(cloud(likeCount = 900L)),
        )
        assertEquals(1_200L, merged.single().likeCount)

        val cloudOnly = LibraryMerger.merge(emptyList(), listOf(cloud(likeCount = 900L)))
        assertEquals(900L, cloudOnly.single().likeCount)

        val unknown = LibraryMerger.merge(listOf(local()), listOf(cloud()))
        assertEquals(0L, unknown.single().likeCount)
    }

    @Test
    fun remoteIdMatchesWhenCloudIdHasNotBeenWrittenYet() {
        val entries = LibraryMerger.merge(
            listOf(local(cloudId = null)),
            listOf(cloud()),
        )
        assertEquals(1, entries.size)
        assertEquals(CloudSyncStatus.SYNCED, entries.single().syncStatus)
    }

    @Test
    fun identicalSourceIdsOnDifferentPlatformsDoNotMerge() {
        val entries = LibraryMerger.merge(
            listOf(local(cloudId = null)),
            listOf(cloud().copy(platform = "Instagram")),
        )
        assertEquals(2, entries.size)
        assertEquals(1, entries.count { it.cloudOnly })
        assertEquals(CloudSyncStatus.LOCAL_ONLY, entries.first { it.local != null }.syncStatus)
    }

    @Test
    fun unknownPlatformDoesNotGuessACloudMatchFromSourceId() {
        val entries = LibraryMerger.merge(
            listOf(local(cloudId = null).copy(platform = "")),
            listOf(cloud()),
        )
        assertEquals(2, entries.size)
    }

    @Test
    fun cloudOnlyEntryIsDistinguishedFromOfflineVideo() {
        val entries = LibraryMerger.merge(emptyList(), listOf(cloud()))
        val entry = entries.single()
        assertEquals(CloudSyncStatus.SYNCED, entry.syncStatus)
        assertTrue(entry.cloudOnly)
        assertFalse(entry.offlineAvailable)
        assertNull(entry.file)
    }

    @Test
    fun staleFailedUploadWithoutCloudRecordShowsFailed() {
        val path = File("clip.mp4").absolutePath
        val entries = LibraryMerger.merge(
            listOf(local(cloudId = null, remoteId = "")),
            emptyList(),
            mapOf(
                path to UploadProgress(
                    localPath = path,
                    state = UploadWorkState.FAILED,
                    error = "network",
                ),
            ),
        )
        assertEquals(CloudSyncStatus.FAILED, entries.single().syncStatus)
        assertEquals("network", entries.single().uploadError)
    }

    @Test
    fun runningUploadReportsProgress() {
        val path = File("clip.mp4").absolutePath
        val entries = LibraryMerger.merge(
            listOf(local(cloudId = null, remoteId = "")),
            emptyList(),
            mapOf(
                path to UploadProgress(
                    localPath = path,
                    state = UploadWorkState.UPLOADING,
                    progress = 42,
                ),
            ),
        )
        assertEquals(CloudSyncStatus.UPLOADING, entries.single().syncStatus)
        assertEquals(42, entries.single().uploadProgress)
    }

    @Test
    fun localOnlyShowsLocalStatus() {
        val entries = LibraryMerger.merge(
            listOf(local(cloudId = null, remoteId = "")),
            emptyList(),
        )
        assertEquals(CloudSyncStatus.LOCAL_ONLY, entries.single().syncStatus)
        assertTrue(entries.single().offlineAvailable)
    }

    @Test
    fun succeededUploadWithoutCloudRecordFallsBackToLocalOnly() {
        val path = File("clip.mp4").apply {
            if (!exists()) writeText("test-video")
            deleteOnExit()
        }.absolutePath
        val entries = LibraryMerger.merge(
            listOf(local(cloudId = null, remoteId = "")),
            emptyList(),
            mapOf(
                path to UploadProgress(
                    localPath = path,
                    state = UploadWorkState.SUCCEEDED,
                    progress = 100,
                ),
            ),
        )
        assertEquals(CloudSyncStatus.LOCAL_ONLY, entries.single().syncStatus)
    }

    @Test
    fun pendingCloudRecordWithoutWorkShowsQueued() {
        val entries = LibraryMerger.merge(
            listOf(local()),
            listOf(cloud(status = "pending_upload")),
        )
        assertEquals(CloudSyncStatus.QUEUED, entries.single().syncStatus)
    }

    @Test
    fun filterEntriesWorksForCloudOnlyVideos() {
        val today = LocalDate.of(2026, 10, 28)
        val zone = ZoneId.of("Asia/Shanghai")
        val timestamp = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val entry = LibraryEntry(
            local = null,
            cloud = cloud(timestamp = timestamp),
            syncStatus = CloudSyncStatus.SYNCED,
        )
        val result = VideoFilter.filterEntries(
            listOf(entry),
            DateFilter.TODAY,
            query = "cloud",
            now = today,
            zone = zone,
        )
        assertEquals(1, result.size)
    }
}

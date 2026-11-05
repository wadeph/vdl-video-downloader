package com.vdl.android.data

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoRepositoryIdentityTest {

    private val remoteId = "aqz-KE-bpKQ"

    private fun video(platform: String = "", webpageUrl: String? = null) = VideoItem(
        file = File("Clip [$remoteId].mp4"),
        title = "Clip",
        timestamp = 0,
        sizeBytes = 1,
        platform = platform,
        remoteId = remoteId,
        webpageUrl = webpageUrl,
    )

    @Test
    fun matchingRemoteIdOnAnotherPlatformIsNotADuplicate() {
        assertFalse(VideoRepository.matchesRemoteId(video(platform = "Instagram"), remoteId, "YouTube"))
        assertTrue(VideoRepository.matchesRemoteId(video(platform = "YouTube"), remoteId, "youtube"))
    }

    @Test
    fun legacyMetadataCanUseItsOriginalUrlToIdentifyThePlatform() {
        val item = video(webpageUrl = "https://www.youtube.com/watch?v=$remoteId")
        assertTrue(VideoRepository.matchesRemoteId(item, remoteId, "YouTube"))
        assertFalse(VideoRepository.matchesRemoteId(item, remoteId, "Instagram"))
    }

    @Test
    fun unqualifiedLookupRemainsCompatibleWithOldFiles() {
        assertTrue(VideoRepository.matchesRemoteId(video().copy(remoteId = null), remoteId, null))
        assertFalse(VideoRepository.matchesRemoteId(video(), "", null))
        assertFalse(VideoRepository.matchesRemoteId(video(), remoteId, "YouTube"))
    }
}

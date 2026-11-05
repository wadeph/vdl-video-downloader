package com.vdl.android.cloud

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalCopyNamingTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun simultaneousDownloadsNeverReuseAnExistingTarget() {
        val directory = temporaryFolder.newFolder("videos")
        File(directory, "clip.mp4").writeText("first")

        val second = LocalCopyNaming.uniqueTarget(directory, "clip.mp4")
        assertEquals("clip (2).mp4", second.name)
        second.writeText("second")

        val third = LocalCopyNaming.uniqueTarget(directory, "clip.mp4")
        assertEquals("clip (3).mp4", third.name)
    }

    @Test
    fun unsafeRemoteFileNameStaysInsideTheDownloadDirectory() {
        val name = LocalCopyNaming.safeFileName(
            cloud(fileName = "../../evil:?.mp4"),
        )
        assertFalse(name.contains('/'))
        assertFalse(name.contains('\\'))
        assertFalse(name.contains(':'))
        assertTrue(name.endsWith(".mp4"))
    }

    @Test
    fun unknownExtensionsBecomeMp4() {
        assertEquals("clip.bin.mp4", LocalCopyNaming.safeFileName(cloud(fileName = "clip.bin")))
    }

    private fun cloud(fileName: String) = CloudVideo(
        id = "cloud-1",
        status = "available",
        fileName = fileName,
        title = "Clip",
        creator = "",
        platform = "YouTube",
        durationSeconds = 0,
        webpageUrl = "",
        sourceId = "",
        sizeBytes = 1,
        contentType = "video/mp4",
        downloadedAt = 1,
    )
}

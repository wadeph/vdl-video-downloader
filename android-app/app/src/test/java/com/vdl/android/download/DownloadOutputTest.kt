package com.vdl.android.download

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadOutputTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun selectsReportedOutputInsteadOfNewerUnrelatedFile() {
        val directory = temporary.newFolder("videos")
        val expected = File(directory, "clip [id].mp4").apply { writeText("video") }
        File(directory, "cloud-copy.mp4").writeText("newer unrelated video")
        val output = "[download] done\nVDL_FILE:${expected.absolutePath}\n"
        assertEquals(expected.canonicalFile, DownloadOutput.findFile(output, directory))
    }

    @Test fun missingOutputDoesNotFallBackToUnrelatedVideo() {
        val directory = temporary.newFolder("videos")
        File(directory, "old.mp4").writeText("old video")
        assertNull(DownloadOutput.findFile("[download] done", directory))
    }

    @Test fun rejectsPathsOutsideLibraryAndPartialFiles() {
        val directory = temporary.newFolder("videos")
        val outside = temporary.newFile("outside.mp4")
        val part = File(directory, "clip.mp4.part").apply { writeText("partial") }
        assertNull(DownloadOutput.findFile("VDL_FILE:${outside.absolutePath}", directory))
        assertNull(DownloadOutput.findFile("VDL_FILE:${part.absolutePath}", directory))
    }
}

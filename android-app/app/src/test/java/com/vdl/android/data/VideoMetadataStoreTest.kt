package com.vdl.android.data

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VideoMetadataStoreTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun storeFile() = File(temporaryFolder.root, "video_metadata.json")

    @Test
    fun metadataPersistsAcrossInstancesAndRemovalKeepsOtherVideos() {
        val first = VideoMetadata(
            title = "First",
            creator = "Alice",
            likeCount = 12_345L,
            cloudId = "cloud-1",
        )
        val second = VideoMetadata(title = "Second", platform = "YouTube", remoteId = "remote-2")
        VideoMetadataStore(storeFile()).put("first.mp4", first)
        VideoMetadataStore(storeFile()).put("second.mp4", second)

        assertEquals(mapOf("first.mp4" to first, "second.mp4" to second),
            VideoMetadataStore(storeFile()).readAll())
        VideoMetadataStore(storeFile()).remove("first.mp4")

        assertEquals(mapOf("second.mp4" to second), VideoMetadataStore(storeFile()).readAll())
        assertEquals(listOf("video_metadata.json"), temporaryFolder.root.listFiles()!!.map { it.name })
    }

    @Test
    fun concurrentStoreInstancesDoNotLoseOtherVideos() {
        runConcurrently(6) { worker ->
            val store = VideoMetadataStore(storeFile())
            repeat(12) { index ->
                val name = "$worker-$index.mp4"
                store.put(name, VideoMetadata(title = name))
            }
        }

        val saved = VideoMetadataStore(storeFile()).readAll()
        assertEquals(72, saved.size)
        repeat(6) { worker ->
            repeat(12) { index ->
                val name = "$worker-$index.mp4"
                assertEquals(name, saved[name]?.title)
            }
        }
    }

    @Test
    fun concurrentReadModifyWriteUpdatesPreserveMetadata() {
        VideoMetadataStore(storeFile()).put("clip.mp4", VideoMetadata(
            title = "Keep title", creator = "Keep creator", cloudId = "Keep cloud ID",
        ))
        runConcurrently(5) {
            val store = VideoMetadataStore(storeFile())
            repeat(10) {
                store.update("clip.mp4") { current ->
                    checkNotNull(current).copy(durationSeconds = current.durationSeconds + 1)
                }
            }
        }

        val saved = VideoMetadataStore(storeFile()).readAll().getValue("clip.mp4")
        assertEquals(50L, saved.durationSeconds)
        assertEquals("Keep title", saved.title)
        assertEquals("Keep creator", saved.creator)
        assertEquals("Keep cloud ID", saved.cloudId)
    }

    @Test
    fun malformedExistingIndexIsPreservedWhenMutationFails() {
        val original = "{ invalid index; preserve it for recovery"
        storeFile().writeText(original)
        val store = VideoMetadataStore(storeFile())

        assertTrue(store.readAll().isEmpty())
        assertThrows(Exception::class.java) { store.put("new.mp4", VideoMetadata(title = "New")) }

        assertEquals(original, storeFile().readText())
    }

    @Test
    fun writeFailureIsReportedWithoutDeletingExistingFiles() {
        val blockedParent = File(temporaryFolder.root, "not-a-directory").apply {
            writeText("existing data")
        }
        val store = VideoMetadataStore(File(blockedParent, "video_metadata.json"))

        assertThrows(IllegalStateException::class.java) {
            store.put("clip.mp4", VideoMetadata(title = "Clip"))
        }

        assertEquals("existing data", blockedParent.readText())
    }

    private fun runConcurrently(workers: Int, action: (Int) -> Unit) {
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(workers)
        try {
            val futures = (0 until workers).map { worker ->
                executor.submit {
                    check(start.await(10, TimeUnit.SECONDS))
                    action(worker)
                }
            }
            start.countDown()
            futures.forEach { it.get(45, TimeUnit.SECONDS) }
        } finally {
            executor.shutdownNow()
        }
    }
}

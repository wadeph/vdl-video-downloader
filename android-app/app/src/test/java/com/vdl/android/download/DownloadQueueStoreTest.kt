package com.vdl.android.download

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadQueueStoreTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun storeFile() = File(temporaryFolder.root, "download_queue.json")

    private fun item(
        id: String,
        videoId: String,
        state: QueuedDownloadState = QueuedDownloadState.PENDING,
    ) = QueuedDownload(
        id = id,
        url = "https://www.youtube.com/shorts/$videoId",
        videoId = videoId,
        platform = "YouTube",
        title = "Title $videoId",
        state = state,
        error = if (state == QueuedDownloadState.FAILED) "network" else "",
        autoShare = false,
        addedAt = 1L,
    )

    @Test
    fun queueSurvivesANewStoreInstance() {
        val items = listOf(
            item("1", "abcdefghijk"),
            item("2", "klmnopqrstu", QueuedDownloadState.FAILED),
            item("3", "uvwxyz12345", QueuedDownloadState.ACTIVE),
        )

        DownloadQueueStore(storeFile()).save(items)

        val restored = DownloadQueueStore(storeFile()).load()
        assertEquals(items.size, restored.size)
        assertEquals(items.map { it.id }, restored.map { it.id })
        assertEquals(
            QueuedDownloadState.ACTIVE,
            restored.first { it.id == "3" }.state,
        )
        assertEquals("network", restored.first { it.id == "2" }.error)
    }

    @Test
    fun corruptQueueIsIgnored() {
        storeFile().writeText("{ broken queue")

        assertTrue(DownloadQueueStore(storeFile()).load().isEmpty())
    }

    @Test
    fun entriesWithoutUrlOrVideoIdAreSkipped() {
        storeFile().writeText(
            """
            {"version":1,"items":[
              {"id":"1","url":" ","videoId":"abc","platform":"YouTube"},
              {"id":"2","url":"https://x.com/u/status/1","videoId":"","platform":"X"},
              {"id":"3","url":"https://youtu.be/abcdefghijk","videoId":"abcdefghijk","platform":"YouTube"}
            ]}
            """.trimIndent(),
        )

        val restored = DownloadQueueStore(storeFile()).load()
        assertEquals(1, restored.size)
        assertEquals("3", restored.first().id)
    }

    @Test
    fun duplicateKeysAreCollapsedOnLoad() {
        val first = item("1", "abcdefghijk")
        val duplicate = item("2", "abcdefghijk")
        DownloadQueueStore(storeFile()).save(listOf(first, duplicate))

        val restored = DownloadQueueStore(storeFile()).load()
        assertEquals(1, restored.size)
        assertEquals("1", restored.first().id)
    }

    @Test
    fun saveLeavesNoTemporaryFilesBehind() {
        val store = DownloadQueueStore(storeFile())
        store.save(listOf(item("1", "abcdefghijk")))
        store.save(listOf(item("1", "abcdefghijk"), item("2", "klmnopqrstu")))

        val leftovers = temporaryFolder.root.listFiles()
            ?.filter { it.name.endsWith(".tmp") }
            .orEmpty()
        assertTrue(leftovers.isEmpty())
        assertFalse(store.load().isEmpty())
    }
}

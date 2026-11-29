package com.vdl.android.download

import com.vdl.android.data.LinkParser
import com.vdl.android.data.LinkResult
import com.vdl.android.data.ParsedLink
import com.vdl.android.data.queueKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadQueueTest {

    private fun link(url: String): ParsedLink =
        (LinkParser.parse(url) as LinkResult.Valid).link

    private val first = link("https://www.youtube.com/shorts/abcdefghijk")
    private val second = link("https://www.instagram.com/reel/ABC123/")
    private val third = link("https://x.com/user/status/1234567890")

    @Test
    fun addKeepsOrderAndSkipsDuplicates() {
        val queue = DownloadQueue()

        val added = queue.add(listOf(first, second, first), autoShare = false, now = 1L)

        assertEquals(2, added)
        assertEquals(
            listOf(first.videoId, second.videoId),
            queue.snapshot().map { it.videoId },
        )
        assertEquals(0, queue.add(listOf(second), autoShare = false, now = 2L))
    }

    @Test
    fun restoreMarksActiveItemInterruptedAndRequestsResume() {
        val active = first.toQueuedDownload(autoShare = false, now = 1L)
            .copy(id = "active", state = QueuedDownloadState.ACTIVE)
        val pending = second.toQueuedDownload(autoShare = false, now = 2L)
            .copy(id = "pending")
        val queue = DownloadQueue(listOf(active, pending))

        assertTrue(queue.restoreAfterProcessDeath())

        val restored = queue.snapshot()
        assertEquals(QueuedDownloadState.INTERRUPTED, restored[0].state)
        assertTrue(restored[0].checkLibraryBeforeStart)
        assertEquals(QueuedDownloadState.PENDING, restored[1].state)
        assertTrue(queue.hasUnfinished())
    }

    @Test
    fun resumedInterruptedItemStartsBeforePendingItems() {
        val interrupted = first.toQueuedDownload(autoShare = false, now = 1L)
            .copy(id = "interrupted", state = QueuedDownloadState.INTERRUPTED)
        val pending = second.toQueuedDownload(autoShare = false, now = 2L)
            .copy(id = "pending")
        val queue = DownloadQueue(listOf(interrupted, pending))

        queue.resumeInterrupted()

        assertEquals("interrupted", queue.firstPending()?.id)
    }

    @Test
    fun failureKeepsItemAndNextPendingCanStart() {
        val queue = DownloadQueue()
        queue.add(listOf(first, second), autoShare = false, now = 0L)
        val active = queue.firstPending()!!
        queue.markActive(active.id)

        queue.markFailed(active.id, "network", needsLogin = false)

        assertEquals(second.videoId, queue.firstPending()?.videoId)
        assertEquals(2, queue.uiItems().size)
        assertEquals(
            QueuedDownloadState.FAILED,
            queue.snapshot().first { it.id == active.id }.state,
        )
    }

    @Test
    fun cancellingActiveItemMovesOnToTheNextOne() {
        val queue = DownloadQueue()
        queue.add(listOf(first, second, third), autoShare = false, now = 0L)
        val active = queue.firstPending()!!
        queue.markActive(active.id)

        queue.remove(active.id)

        assertEquals(second.videoId, queue.firstPending()?.videoId)
        assertEquals(listOf(second.videoId, third.videoId), queue.uiItems().map { it.videoId })
    }

    @Test
    fun retryMovesFailedItemToTheEndOfTheQueue() {
        val queue = DownloadQueue()
        queue.add(listOf(first, second, third), autoShare = false, now = 0L)
        val active = queue.firstPending()!!
        queue.markActive(active.id)
        queue.markFailed(active.id, "failed", needsLogin = false)

        assertTrue(queue.retry(active.id))

        assertEquals(
            listOf(second.videoId, third.videoId, first.videoId),
            queue.uiItems().map { it.videoId },
        )
        assertEquals(
            QueuedDownloadState.PENDING,
            queue.snapshot().first { it.id == active.id }.state,
        )
        assertFalse(queue.retry(active.id))
    }

    @Test
    fun existingKeysMatchPlatformAndVideoId() {
        val queue = DownloadQueue()
        queue.add(listOf(first), autoShare = false, now = 0L)
        val keys = queue.existingKeys()

        assertTrue(first.queueKey() in keys)
        assertFalse(second.queueKey() in keys)
    }
}

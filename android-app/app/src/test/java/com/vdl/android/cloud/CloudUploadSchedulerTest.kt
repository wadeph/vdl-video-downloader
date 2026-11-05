package com.vdl.android.cloud

import androidx.work.Data
import androidx.work.WorkInfo
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudUploadSchedulerTest {
    private val path = "/videos/clip.mp4"

    private fun work(
        uid: String?,
        state: WorkInfo.State = WorkInfo.State.RUNNING,
        createdAt: Long = 1L,
        id: String = "00000000-0000-0000-0000-000000000001",
    ) = WorkInfo(
        UUID.fromString(id),
        state,
        buildSet {
            add(CloudUploadScheduler.pathTag(path))
            add("vdl-created:$createdAt")
            uid?.let { add("vdl-user:$it") }
        },
        Data.EMPTY,
    )

    @Test
    fun anotherAccountsUploadNeverAppearsForTheSameLocalFile() {
        val states = CloudUploadScheduler.toProgress(
            listOf(work("alice"), work("bob", WorkInfo.State.FAILED)),
            "alice",
        )
        assertEquals(UploadWorkState.UPLOADING, states.getValue(path).state)
    }

    @Test
    fun signedOutUsersSeeNoUploadHistory() {
        assertTrue(CloudUploadScheduler.toProgress(listOf(work("alice")), null).isEmpty())
    }

    @Test
    fun legacyWorkWithoutOwnershipIsNotAssignedToTheCurrentAccount() {
        assertTrue(CloudUploadScheduler.toProgress(listOf(work(null)), "alice").isEmpty())
    }

    @Test
    fun replacementStatusUsesEnqueueTimeRatherThanRandomUuidOrder() {
        val old = work(
            "alice", WorkInfo.State.FAILED, 1L,
            "ffffffff-ffff-ffff-ffff-ffffffffffff",
        )
        val replacement = work("alice", WorkInfo.State.ENQUEUED, 2L)
        val states = CloudUploadScheduler.toProgress(listOf(replacement, old), "alice")
        assertEquals(UploadWorkState.QUEUED, states.getValue(path).state)
    }

    @Test
    fun anotherAccountCannotReplaceTheCurrentAccountsStatus() {
        val states = CloudUploadScheduler.toProgress(
            listOf(work("alice", createdAt = 1L), work("bob", createdAt = 100L)),
            "alice",
        )
        assertEquals(1, states.size)
        assertEquals(UploadWorkState.UPLOADING, states.getValue(path).state)
    }
}

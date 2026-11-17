package com.vdl.android.download

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadSessionPersistenceTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun store() = DownloadSessionStore(File(temporary.root, "session.json"))

    @Test fun delayedClearCannotEraseANewerDownload() {
        val store = store()
        val writer = DownloadSessionPersistence(store)
        val first = DownloadAttempt()
        writer.begin(first, DownloadSession("https://example.com/first"))
        first.retire()
        val next = DownloadSession("https://example.com/next")
        writer.begin(DownloadAttempt(), next)
        writer.clear(first)
        assertEquals(next, store.load())
    }

    @Test fun lateProgressCannotRestoreACancelledDownload() {
        val store = store()
        val writer = DownloadSessionPersistence(store)
        val attempt = DownloadAttempt()
        val session = DownloadSession("https://example.com/video")
        writer.begin(attempt, session)
        attempt.cancel()
        writer.clear(attempt)
        writer.save(attempt, session.copy(progress = 90f))
        assertNull(store.load())
    }

    @Test fun oldProgressCannotReplaceANewerDownload() {
        val store = store()
        val writer = DownloadSessionPersistence(store)
        val first = DownloadAttempt()
        val old = DownloadSession("https://example.com/first")
        writer.begin(first, old)
        val next = DownloadSession("https://example.com/next")
        writer.begin(DownloadAttempt(), next)
        writer.save(first, old.copy(progress = 99f))
        assertEquals(next, store.load())
    }

    @Test fun restoredSessionClearCannotEraseANewAttempt() {
        val store = store()
        val writer = DownloadSessionPersistence(store)
        store.save(DownloadSession("https://example.com/interrupted"))
        val next = DownloadSession("https://example.com/next")
        writer.begin(DownloadAttempt(), next)
        writer.clear(null)
        assertEquals(next, store.load())
    }

    @Test fun currentProgressAndCompletionPersistNormally() {
        val store = store()
        val writer = DownloadSessionPersistence(store)
        val attempt = DownloadAttempt()
        val session = DownloadSession("https://example.com/video")
        writer.begin(attempt, session)
        writer.save(attempt, session.copy(progress = 42f))
        assertEquals(42f, store.load()!!.progress, 0f)
        attempt.retire()
        writer.clear(attempt)
        assertNull(store.load())
    }
}

package com.vdl.android.download

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadSessionStoreTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun storeFile() = File(temporaryFolder.root, "download_session.json")

    @Test
    fun sessionSurvivesANewStoreInstance() {
        val session = DownloadSession(
            url = "https://www.youtube.com/shorts/abc",
            title = "Background video",
            progress = 42f,
        )
        DownloadSessionStore(storeFile()).save(session)

        assertEquals(session, DownloadSessionStore(storeFile()).load())
    }

    @Test
    fun clearingTheSessionPreventsInterruptedStateAfterRestart() {
        val store = DownloadSessionStore(storeFile())
        store.save(DownloadSession("https://example.com/video", "Clip", 10f))
        store.clear()

        assertNull(store.load())
        assertNull(DownloadSessionStore(storeFile()).load())
    }

    @Test
    fun corruptSessionIsIgnored() {
        storeFile().writeText("{ broken session")
        assertNull(DownloadSessionStore(storeFile()).load())
    }

    @Test
    fun blankUrlIsNotPersisted() {
        DownloadSessionStore(storeFile()).save(DownloadSession(url = "  "))
        assertNull(DownloadSessionStore(storeFile()).load())
    }
}

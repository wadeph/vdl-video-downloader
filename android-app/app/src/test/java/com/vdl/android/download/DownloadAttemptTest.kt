package com.vdl.android.download

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadAttemptTest {

    @Test
    fun cancelledAttemptIgnoresLateCallbacks() {
        val attempt = DownloadAttempt()
        assertTrue(attempt.isLive(attempt))
        attempt.cancel()
        assertFalse(attempt.isLive(attempt))
    }

    @Test
    fun supersededAttemptCannotPublishOverANewerAttempt() {
        val old = DownloadAttempt()
        val replacement = DownloadAttempt()
        assertFalse(old.isLive(replacement))
        assertTrue(replacement.isLive(replacement))
    }

    @Test
    fun noAttemptIsLiveAfterCleanup() {
        val attempt = DownloadAttempt()
        assertFalse(attempt.isLive(null))
    }
}

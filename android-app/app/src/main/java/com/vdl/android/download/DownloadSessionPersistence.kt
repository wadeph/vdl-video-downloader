package com.vdl.android.download

/**
 * Applies queued disk writes only to the attempt that owns the saved session.
 * Starting a new attempt is synchronous; old queued clears/progress must not
 * overwrite that newer session, even when the IO consumer runs much later.
 */
internal class DownloadSessionPersistence(private val store: DownloadSessionStore) {
    private val lock = Any()
    private var current: DownloadAttempt? = null

    fun begin(attempt: DownloadAttempt, session: DownloadSession) = synchronized(lock) {
        current = attempt
        store.save(session)
    }

    fun save(attempt: DownloadAttempt, session: DownloadSession) = synchronized(lock) {
        if (attempt.isLive(current)) store.save(session)
    }

    fun clear(attempt: DownloadAttempt?) = synchronized(lock) {
        if (current === attempt) store.clear()
    }
}

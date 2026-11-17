package com.vdl.android.auth

/** Keeps outcomes from an old account's pending request out of the current session. */
internal class AuthSessionPolicy(
    private val currentUid: () -> String?,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private var recentUid: String? = null
    private var recentAt = 0L

    @Synchronized
    fun clear() {
        recentUid = null
        recentAt = 0L
    }

    @Synchronized
    fun recordReauthentication(expectedUid: String): Boolean {
        if (currentUid() != expectedUid) return false
        recentUid = expectedUid
        recentAt = now()
        return true
    }

    @Synchronized
    fun invalidateIfCurrent(expectedUid: String, invalidate: () -> Unit) {
        if (currentUid() != expectedUid) return
        clear()
        invalidate()
    }

    @Synchronized
    fun requiresRecentLogin(uid: String, serverSignInAt: Long): Boolean {
        if (currentUid() != uid) return true
        val timestamp = now()
        // A clock moving backwards must not turn a future timestamp into an
        // indefinitely valid recent authentication.
        val local = if (recentUid == uid && recentAt in 1..timestamp) recentAt else 0L
        val server = serverSignInAt.takeIf { it in 1..timestamp } ?: 0L
        val lastAuth = maxOf(local, server)
        return lastAuth <= 0L || timestamp - lastAuth > RECENT_AUTH_WINDOW_MS
    }

    private companion object {
        const val RECENT_AUTH_WINDOW_MS = 5 * 60 * 1_000L
    }
}

package com.vdl.android.auth

import android.content.Context
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withTimeout

/**
 * Firebase Authentication 的唯一入口。
 *
 * 会话由 Firebase SDK 持久化：应用重启后保持登录，令牌自动刷新；
 * 会话失效时 [observeAuthState] 会收到 null，界面据此回到未登录状态。
 * 这里从不读取或保存明文密码，密码只作为方法参数传给 SDK。
 */
class AuthRepository private constructor(
    private val auth: FirebaseAuth?,
    private val profiles: ProfileRepository,
    private val store: AccountStore,
) {

    private val sessionPolicy = AuthSessionPolicy(currentUid = { auth?.currentUser?.uid })

    val isConfigured: Boolean
        get() = auth != null

    fun currentUser(): AuthUser? = auth?.currentUser?.toSnapshot()

    /** Check before deleting any cloud files, not only the authentication record. */
    fun requiresRecentLogin(): Boolean = auth?.currentUser?.let(::requiresRecentLogin) ?: true

    fun observeAuthState(): Flow<AuthUser?> = callbackFlow {
        val firebase = auth
        if (firebase == null) {
            trySend(null)
            awaitClose()
            return@callbackFlow
        }
        val listener = FirebaseAuth.AuthStateListener { current ->
            val snapshot = current.currentUser?.toSnapshot()
            store.onAuthStateChanged(snapshot)
            trySend(snapshot)
        }
        trySend(firebase.currentUser?.toSnapshot())
        firebase.addAuthStateListener(listener)
        awaitClose { firebase.removeAuthStateListener(listener) }
    }

    suspend fun register(email: String, password: String): AuthResult<AuthUser> {
        val firebase = auth ?: return AuthResult.Failure(AuthError.NotConfigured)
        val user = try {
            firebase.createUserWithEmailAndPassword(email.trim(), password).await().user
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (throwable: Throwable) {
            return AuthResult.Failure(AuthErrorMapper.fromException(throwable))
        } ?: return AuthResult.Failure(AuthError.Unknown)

        val snapshot = user.toSnapshot()
        sessionPolicy.clear()
        store.onAuthStateChanged(snapshot)
        sendVerificationBestEffort(user)
        syncProfileBestEffort(snapshot)
        return AuthResult.Success(snapshot)
    }

    suspend fun signIn(email: String, password: String): AuthResult<AuthUser> {
        val firebase = auth ?: return AuthResult.Failure(AuthError.NotConfigured)
        val user = try {
            firebase.signInWithEmailAndPassword(email.trim(), password).await().user
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (throwable: Throwable) {
            return AuthResult.Failure(AuthErrorMapper.fromException(throwable))
        } ?: return AuthResult.Failure(AuthError.Unknown)

        val snapshot = user.toSnapshot()
        sessionPolicy.clear()
        store.onAuthStateChanged(snapshot)
        syncProfileBestEffort(snapshot)
        return AuthResult.Success(snapshot)
    }

    suspend fun sendVerificationEmail(): AuthResult<Unit> {
        val firebase = auth ?: return AuthResult.Failure(AuthError.NotConfigured)
        val user = firebase.currentUser
            ?: return AuthResult.Failure(AuthError.SessionExpired)
        return try {
            user.sendEmailVerification().await()
            AuthResult.Success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (throwable: Throwable) {
            if (isSessionInvalid(throwable)) {
                signOutLocally(user.uid)
                AuthResult.Failure(AuthError.SessionExpired)
            } else {
                AuthResult.Failure(AuthErrorMapper.fromException(throwable))
            }
        }
    }

    /** 从认证服务刷新验证状态（user.reload），供“我已验证”按钮使用。 */
    suspend fun refreshEmailVerification(): AuthResult<AuthUser> {
        val firebase = auth ?: return AuthResult.Failure(AuthError.NotConfigured)
        val user = firebase.currentUser
            ?: return AuthResult.Failure(AuthError.SessionExpired)
        try {
            user.reload().await()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (throwable: Throwable) {
            if (isSessionInvalid(throwable)) {
                signOutLocally(user.uid)
                return AuthResult.Failure(AuthError.SessionExpired)
            }
            return AuthResult.Failure(AuthErrorMapper.fromException(throwable))
        }
        val refreshed = firebase.currentUser
            ?: return AuthResult.Failure(AuthError.SessionExpired)
        val snapshot = refreshed.toSnapshot()
        store.onAuthStateChanged(snapshot)
        if (snapshot.emailVerified) {
            syncProfileBestEffort(snapshot)
        }
        return AuthResult.Success(snapshot)
    }

    /**
     * 发送密码重置邮件。无论邮箱是否注册，界面都显示同样的中性提示：
     * 未注册时 Firebase 默认也返回成功；若返回 USER_NOT_FOUND 同样按成功处理。
     */
    suspend fun sendPasswordReset(email: String): AuthResult<Unit> {
        val firebase = auth ?: return AuthResult.Failure(AuthError.NotConfigured)
        return try {
            firebase.sendPasswordResetEmail(email.trim()).await()
            AuthResult.Success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (exception: FirebaseAuthException) {
            if (exception.errorCode == "ERROR_USER_NOT_FOUND") {
                AuthResult.Success(Unit)
            } else {
                AuthResult.Failure(AuthErrorCodes.map(exception.errorCode))
            }
        } catch (throwable: Throwable) {
            AuthResult.Failure(AuthErrorMapper.fromException(throwable))
        }
    }

    fun signOut() {
        sessionPolicy.clear()
        store.clear()
        auth?.signOut()
    }

    suspend fun reauthenticate(password: String): AuthResult<Unit> {
        val firebase = auth ?: return AuthResult.Failure(AuthError.NotConfigured)
        val user = firebase.currentUser
            ?: return AuthResult.Failure(AuthError.SessionExpired)
        val email = user.email
            ?: return AuthResult.Failure(AuthError.SessionExpired)
        return try {
            user.reauthenticate(EmailAuthProvider.getCredential(email, password)).await()
            if (!sessionPolicy.recordReauthentication(user.uid)) {
                return AuthResult.Failure(AuthError.SessionExpired)
            }
            AuthResult.Success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (throwable: Throwable) {
            if (isSessionInvalid(throwable)) {
                signOutLocally(user.uid)
                AuthResult.Failure(AuthError.SessionExpired)
            } else {
                AuthResult.Failure(AuthErrorMapper.fromException(throwable))
            }
        }
    }

    /**
     * 删除账号：必要时要求近期认证 → 删除服务端资料 → 删除认证记录。
     * 资料删除失败但认证删除成功、或反之，都通过 [DeleteResult] 明确表达。
     */
    suspend fun deleteAccount(): DeleteResult {
        val firebase = auth
            ?: return DeleteResult.Failed(AuthError.NotConfigured, profileDeleted = false)
        val user = firebase.currentUser
            ?: return DeleteResult.Failed(AuthError.SessionExpired, profileDeleted = false)

        if (requiresRecentLogin(user)) {
            return DeleteResult.NeedsRecentLogin(profileDeleted = false)
        }

        val profileError = try {
            withTimeout(PROFILE_TIMEOUT_MS) { profiles.delete(user.uid) }
        } catch (_: TimeoutCancellationException) {
            ProfileError.UNAVAILABLE
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            ProfileError.UNKNOWN
        }

        try {
            user.delete().await()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (throwable: Throwable) {
            val error = AuthErrorMapper.fromException(throwable)
            return if (error == AuthError.RequiresRecentLogin) {
                DeleteResult.NeedsRecentLogin(profileDeleted = profileError == null)
            } else {
                DeleteResult.Failed(error, profileDeleted = profileError == null)
            }
        }

        store.clear()
        return DeleteResult.Deleted(profileError)
    }

    private suspend fun sendVerificationBestEffort(user: FirebaseUser) {
        try {
            user.sendEmailVerification().await()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // 注册本身已成功；验证页可重新发送。
        }
    }

    private suspend fun syncProfileBestEffort(user: AuthUser) {
        try {
            withTimeoutOrNull(PROFILE_TIMEOUT_MS) { profiles.sync(user) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // 资料同步失败不影响认证流程。
        }
    }

    private fun requiresRecentLogin(user: FirebaseUser): Boolean {
        val serverSignIn = user.metadata?.lastSignInTimestamp ?: 0L
        return sessionPolicy.requiresRecentLogin(user.uid, serverSignIn)
    }

    /** 账号被删除/停用或令牌失效：本地退出，让界面回到未登录状态。 */
    private fun isSessionInvalid(throwable: Throwable): Boolean {
        val code = (throwable as? FirebaseAuthException)?.errorCode ?: return false
        return code == "ERROR_USER_NOT_FOUND" ||
            code == "ERROR_USER_DISABLED" ||
            code == "ERROR_USER_TOKEN_EXPIRED" ||
            code == "ERROR_INVALID_USER_TOKEN"
    }

    private fun signOutLocally(expectedUid: String) {
        sessionPolicy.invalidateIfCurrent(expectedUid) {
            store.clear()
            auth?.signOut()
        }
    }

    private fun FirebaseUser.toSnapshot(): AuthUser = AuthUser(
        uid = uid,
        email = email.orEmpty(),
        emailVerified = isEmailVerified,
    )

    companion object {
        private const val PROFILE_TIMEOUT_MS = 5_000L

        @Volatile
        private var instance: AuthRepository? = null

        fun get(context: Context): AuthRepository =
            instance ?: synchronized(this) {
                instance ?: create(context.applicationContext).also { instance = it }
            }

        private fun create(context: Context): AuthRepository {
            val auth = try {
                FirebaseAuth.getInstance()
            } catch (_: Throwable) {
                null
            }
            val firestore = if (auth == null) {
                null
            } else {
                try {
                    FirebaseFirestore.getInstance()
                } catch (_: Throwable) {
                    null
                }
            }
            return AuthRepository(
                auth = auth,
                profiles = ProfileRepository(firestore),
                store = AccountStore(context),
            )
        }
    }
}

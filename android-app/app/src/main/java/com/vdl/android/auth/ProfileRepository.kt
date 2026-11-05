package com.vdl.android.auth

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

/**
 * 账号相关的服务端资料（Firestore 文档 profiles/{uid}）。
 *
 * 归属由文档路径中的 uid 与服务端安全规则保证：
 *   allow read, write: if request.auth != null && request.auth.uid == uid;
 * 客户端写入的 uid 始终来自当前已认证用户。
 */
class ProfileRepository(private val firestore: FirebaseFirestore?) {

    /** 尽力同步资料；失败不影响注册/登录。 */
    suspend fun sync(user: AuthUser): ProfileError? {
        val db = firestore ?: return null
        val document = db.collection(COLLECTION).document(user.uid)
        return try {
            val existing = document.get().await()
            val values = mutableMapOf<String, Any>(
                "email" to user.email,
                "emailVerified" to user.emailVerified,
                "lastSeenAt" to FieldValue.serverTimestamp(),
            )
            if (!existing.exists()) {
                values["createdAt"] = FieldValue.serverTimestamp()
            }
            document.set(values, SetOptions.merge()).await()
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (throwable: Throwable) {
            mapError(throwable)
        }
    }

    /** 删除账号前移除资料；未创建 Firestore 数据库时视为无资料。 */
    suspend fun delete(uid: String): ProfileError? {
        val db = firestore ?: return null
        return try {
            db.collection(COLLECTION).document(uid).delete().await()
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (throwable: Throwable) {
            mapError(throwable)
        }
    }

    private fun mapError(throwable: Throwable): ProfileError? {
        val firestoreError = throwable as? FirebaseFirestoreException ?: return ProfileError.UNKNOWN
        return when (firestoreError.code) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED -> ProfileError.PERMISSION_DENIED
            FirebaseFirestoreException.Code.UNAVAILABLE -> ProfileError.UNAVAILABLE
            // 未创建数据库或规则未部署时，不把账号删除视为失败。
            FirebaseFirestoreException.Code.FAILED_PRECONDITION,
            FirebaseFirestoreException.Code.NOT_FOUND,
            -> null
            else -> ProfileError.UNKNOWN
        }
    }

    private companion object {
        const val COLLECTION = "profiles"
    }
}

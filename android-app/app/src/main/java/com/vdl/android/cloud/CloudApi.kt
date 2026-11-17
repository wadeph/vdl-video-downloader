package com.vdl.android.cloud

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageReference
import com.vdl.android.BuildConfig
import com.vdl.android.auth.FirebaseConfig
import com.vdl.android.auth.FirebaseInitializer
import com.vdl.android.data.FeedCursor
import com.vdl.android.data.FeedPage
import com.vdl.android.data.FeedPost
import com.vdl.android.data.FollowCursor
import com.vdl.android.data.FollowState
import com.vdl.android.data.SocialPage
import com.vdl.android.data.SocialProfile
import com.vdl.android.data.SocialUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 云端 API 的唯一客户端入口。
 *
 * 直接调用 Cloud Functions 的 Callable HTTPS 端点，而不经过 Firebase Functions
 * Android SDK 的 FCM instance-id 上下文（模拟器使用 fake API key 时该 SDK 会本地
 * 拒绝请求）。只使用 Firebase ID token 做 Bearer 认证，等价于 callable 协议。
 * 所有视频/视频库操作都经过后端鉴权，客户端不直接读写 Firestore 元数据，
 * 也不直接读取 Storage 对象。
 */
class CloudApi(context: Context) {

    private val config = FirebaseConfig.fromBuildConfig()

    private val auth: FirebaseAuth? =
        if (FirebaseInitializer.isReady()) {
            runCatching { FirebaseAuth.getInstance() }.getOrNull()
        } else {
            null
        }

    private val storage: FirebaseStorage? =
        if (FirebaseInitializer.isReady() && config.storageBucket.isNotBlank()) {
            runCatching { FirebaseStorage.getInstance() }.getOrNull()
        } else {
            null
        }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    // These functions may run for 540 seconds while verifying all video bytes or
    // deleting a whole library. Leave room for the response without extending
    // normal API requests. Coroutine cancellation still closes either call.
    private val longRunningHttpClient = httpClient.newBuilder()
        .readTimeout(570, TimeUnit.SECONDS)
        .callTimeout(570, TimeUnit.SECONDS)
        .build()

    val isConfigured: Boolean
        get() = auth != null &&
            storage != null &&
            config.projectId.isNotBlank()

    fun storageReference(path: String): StorageReference {
        val instance = storage ?: throw CloudException(CloudError.NOT_CONFIGURED)
        return instance.reference.child(path)
    }

    suspend fun beginUpload(request: CloudUploadRequest, expectedUid: String): CloudBegin {
        val data = call("beginUpload", expectedUid, request.toMap())
        return CloudBegin(
            videoId = data.string("videoId"),
            status = data.string("status"),
            alreadyAvailable = data.boolean("alreadyAvailable"),
            uploadPath = data.string("uploadPath"),
            thumbnailPath = data.stringOrNull("thumbnailPath"),
            usage = data.map("usage").toUsage(),
            limits = data.map("limits").toLimits(),
        )
    }

    suspend fun finalizeUpload(videoId: String, expectedUid: String): Boolean {
        val data = call("finalizeUpload", expectedUid, mapOf("videoId" to videoId))
        return data.string("status") == "available"
    }

    suspend fun getLibrary(expectedUid: String): CloudLibrary {
        val videos = LinkedHashMap<String, CloudVideo>()
        val seenCursors = mutableSetOf<Pair<Long, String>>()
        var cursor: Map<String, Any>? = null
        var data: Map<*, *>
        do {
            data = call("getLibrary", expectedUid, cursor?.let { mapOf("cursor" to it) } ?: emptyMap())
            data.list("videos").forEach { raw ->
                val video = raw as? Map<*, *> ?: throw CloudException(CloudError.INVALID_DATA)
                val parsed = CloudVideo(
                    id = video.string("id"),
                    status = video.string("status"),
                    fileName = video.string("fileName"),
                    title = video.string("title"),
                    creator = video.string("creator"),
                    platform = video.string("platform"),
                    durationSeconds = video.long("durationSeconds"),
                    likeCount = video.long("likeCount"),
                    webpageUrl = video.string("webpageUrl"),
                    sourceId = video.string("sourceId"),
                    sizeBytes = video.long("sizeBytes"),
                    contentType = video.string("contentType"),
                    downloadedAt = video.long("downloadedAt"),
                    sha256 = video.string("sha256"),
                    thumbnailUrl = rewriteUrl(video.stringOrNull("thumbnailUrl")),
                    hasPrivateThumbnail = video.boolean("hasPrivateThumbnail"),
                )
                if (parsed.id.isBlank()) throw CloudException(CloudError.INVALID_DATA)
                videos[parsed.id] = parsed
            }
            val next = data["nextCursor"] ?: break
            val nextMap = next as? Map<*, *> ?: throw CloudException(CloudError.INVALID_DATA)
            val timestamp = (nextMap["downloadedAt"] as? Number)?.toLong()
                ?: throw CloudException(CloudError.INVALID_DATA)
            val videoId = nextMap.string("videoId")
            if (videoId.isBlank() || !seenCursors.add(timestamp to videoId)) {
                throw CloudException(CloudError.INVALID_DATA)
            }
            cursor = mapOf("downloadedAt" to timestamp, "videoId" to videoId)
        } while (true)
        return CloudLibrary(
            videos = videos.values.toList(),
            usage = data.map("usage").toUsage(),
            limits = data.map("limits").toLimits(),
            syncedAt = data.long("syncedAt"),
        )
    }

    suspend fun getMediaUrl(videoId: String, expectedUid: String): CloudMediaUrl {
        val data = call("getMediaUrl", expectedUid, mapOf("videoId" to videoId))
        return CloudMediaUrl(
            videoId = data.string("videoId"),
            url = rewriteUrl(data.string("url")) ?: data.string("url"),
            thumbnailUrl = rewriteUrl(data.stringOrNull("thumbnailUrl")),
            fileName = data.string("fileName"),
            contentType = data.string("contentType"),
            sizeBytes = data.long("sizeBytes"),
            expiresAt = data.long("expiresAt"),
        )
    }

    suspend fun deleteVideo(videoId: String, expectedUid: String): Boolean {
        val data = call("deleteVideo", expectedUid, mapOf("videoId" to videoId))
        return data.boolean("deleted")
    }

    suspend fun deleteAccountCloudData(expectedUid: String): Int {
        // Account deletion is gated on the ID token's auth_time by the backend.
        // Reauthentication alone does not rewrite a cached token, so force a refresh.
        val data = call("deleteAccountCloudData", expectedUid, forceTokenRefresh = true)
        return data.long("deletedVideos").toInt()
    }

    // ---- 社交：公开资料、关注关系与关注动态 ----

    suspend fun setProfile(
        expectedUid: String,
        handle: String,
        displayName: String,
        bio: String,
        shareToFollowers: Boolean,
    ): SocialProfile {
        val data = call(
            "setProfile",
            expectedUid,
            mapOf(
                "handle" to handle,
                "displayName" to displayName,
                "bio" to bio,
                "shareToFollowers" to shareToFollowers,
            ),
        )
        return data.toSocialProfile(
            uid = expectedUid,
            isSelf = true,
            isFollowing = false,
        )
    }

    suspend fun getUserProfile(
        expectedUid: String,
        targetUid: String? = null,
        handle: String? = null,
    ): SocialProfile {
        val payload = buildMap<String, Any> {
            if (!targetUid.isNullOrBlank()) put("uid", targetUid)
            if (!handle.isNullOrBlank()) put("handle", handle)
        }
        val data = call("getUserProfile", expectedUid, payload)
        return data.toSocialProfile(
            uid = data.string("uid"),
            isSelf = data.boolean("isSelf"),
            isFollowing = data.boolean("isFollowing"),
        )
    }

    suspend fun searchUsers(query: String, expectedUid: String): List<SocialUser> {
        val data = call("searchUsers", expectedUid, mapOf("query" to query))
        return data.list("users").mapNotNull { raw ->
            (raw as? Map<*, *>)?.toSocialUser()
        }
    }

    suspend fun follow(targetUid: String, expectedUid: String): FollowState =
        call("follow", expectedUid, mapOf("uid" to targetUid)).toFollowState()

    suspend fun unfollow(targetUid: String, expectedUid: String): FollowState =
        call("unfollow", expectedUid, mapOf("uid" to targetUid)).toFollowState()

    suspend fun getFeed(expectedUid: String, cursor: FeedCursor?): FeedPage {
        val payload = cursor?.let {
            mapOf(
                "cursor" to mapOf(
                    "sharedAt" to it.sharedAt,
                    "postId" to it.postId,
                ),
            )
        } ?: emptyMap()
        val data = call("getFeed", expectedUid, payload)
        val posts = data.list("posts").mapNotNull { raw ->
            (raw as? Map<*, *>)?.toFeedPost()
        }
        val next = data["nextCursor"] as? Map<*, *>
        val nextCursor = next?.let {
            val sharedAt = it.long("sharedAt")
            val postId = it.string("postId")
            if (postId.isBlank()) null else FeedCursor(sharedAt, postId)
        }
        return FeedPage(posts = posts, nextCursor = nextCursor)
    }

    suspend fun getFollowList(
        expectedUid: String,
        mode: String,
        targetUid: String?,
        cursor: FollowCursor?,
    ): SocialPage {
        val payload = buildMap<String, Any> {
            put("mode", mode)
            if (!targetUid.isNullOrBlank()) put("uid", targetUid)
            cursor?.let {
                put(
                    "cursor",
                    mapOf("createdAt" to it.createdAt, "followId" to it.followId),
                )
            }
        }
        val data = call("getFollowList", expectedUid, payload)
        val users = data.list("users").mapNotNull { raw ->
            (raw as? Map<*, *>)?.toSocialUser()
        }
        val next = data["nextCursor"] as? Map<*, *>
        val nextCursor = next?.let {
            val createdAt = it.long("createdAt")
            val followId = it.string("followId")
            if (followId.isBlank()) null else FollowCursor(createdAt, followId)
        }
        return SocialPage(users = users, nextCursor = nextCursor)
    }

    suspend fun deletePost(postId: String, expectedUid: String): Boolean =
        call("deletePost", expectedUid, mapOf("postId" to postId)).boolean("deleted")

    suspend fun getMyPosts(expectedUid: String, cursor: FeedCursor?): FeedPage {
        val payload = cursor?.let {
            mapOf(
                "cursor" to mapOf(
                    "sharedAt" to it.sharedAt,
                    "postId" to it.postId,
                ),
            )
        } ?: emptyMap()
        val data = call("getMyPosts", expectedUid, payload)
        val posts = data.list("posts").mapNotNull { raw ->
            (raw as? Map<*, *>)?.toFeedPost()
        }
        val next = data["nextCursor"] as? Map<*, *>
        val nextCursor = next?.let {
            val sharedAt = it.long("sharedAt")
            val postId = it.string("postId")
            if (postId.isBlank()) null else FeedCursor(sharedAt, postId)
        }
        return FeedPage(posts = posts, nextCursor = nextCursor)
    }

    suspend fun shareToFeed(videoId: String, expectedUid: String): Boolean =
        call("shareToFeed", expectedUid, mapOf("videoId" to videoId)).boolean("shared")

    private suspend fun call(
        name: String,
        expectedUid: String,
        data: Map<String, Any?> = emptyMap(),
        forceTokenRefresh: Boolean = false,
    ): Map<*, *> = withContext(Dispatchers.IO) {
        val currentUser = auth?.currentUser ?: throw CloudException(CloudError.UNAUTHENTICATED)
        if (currentUser.uid != expectedUid) throw CloudException(CloudError.UNAUTHENTICATED)
        requireUser(expectedUid)
        val token = try {
            currentUser.getIdToken(forceTokenRefresh).await().token
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (offline: FirebaseNetworkException) {
            // A token refresh can need the network. Being offline is not a logout.
            throw CloudException(CloudError.OFFLINE, offline, offline.message)
        } catch (authError: FirebaseAuthException) {
            // Auth reports refresh failures as ERROR_NETWORK_REQUEST_FAILED rather
            // than FirebaseNetworkException; that must not sign the user out.
            if (tokenRefreshFailure(authError.errorCode) == CloudError.OFFLINE) {
                throw CloudException(CloudError.OFFLINE, authError, authError.message)
            }
            Log.e(TAG, "could not refresh ID token", authError)
            throw CloudException(CloudError.UNAUTHENTICATED, authError, authError.message)
        } catch (network: IOException) {
            throw CloudException(CloudError.OFFLINE, network, network.message)
        } catch (e: Exception) {
            Log.e(TAG, "could not refresh ID token", e)
            throw CloudException(CloudError.UNAUTHENTICATED, e, e.message)
        } ?: throw CloudException(CloudError.UNAUTHENTICATED)
        // Never let an operation created for account A silently use account B's session.
        requireUser(expectedUid)

        val payload = JSONObject().apply {
            put("data", JSONObject(data))
        }.toString()
        val request = Request.Builder()
            .url("${baseUrl()}/$name")
            .post(payload.toRequestBody(JSON))
            .header("Authorization", "Bearer $token")
            .build()
        Log.i(TAG, "cloud call $name -> ${request.url}")

        try {
            val client = when (name) {
                "finalizeUpload", "deleteAccountCloudData" -> longRunningHttpClient
                else -> httpClient
            }
            client.newCall(request).consumeCancellable { response ->
                val body = response.body?.string().orEmpty()
                requireUser(expectedUid)
                if (!response.isSuccessful) {
                    val error = runCatching {
                        JSONObject(body).optJSONObject("error")
                    }.getOrNull()
                    val status = error?.optString("status").orEmpty()
                    val message = error?.optString("message")
                    Log.e(TAG, "cloud call $name failed: HTTP ${response.code} $status $message")
                    throw CloudException(mapHttpError(response.code, status), null, message)
                }
                val result = runCatching {
                    JSONObject(body).optJSONObject("result")
                }.getOrNull() ?: throw CloudException(CloudError.INVALID_DATA)
                result.toPlainMap()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: CloudException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "cloud call $name failed", e)
            throw CloudException(CloudError.OFFLINE, e, e.message)
        }
    }

    private fun requireUser(expectedUid: String) {
        if (expectedUid.isBlank() || auth?.currentUser?.uid != expectedUid) {
            throw CloudException(CloudError.UNAUTHENTICATED)
        }
    }

    private fun baseUrl(): String =
        if (BuildConfig.CLOUD_EMULATOR_ENABLED) {
            "http://${config.emulatorHost}:${FirebaseConfig.FUNCTIONS_EMULATOR_PORT}" +
                "/${config.projectId}/us-central1"
        } else {
            "https://us-central1-${config.projectId}.cloudfunctions.net"
        }

    private fun mapHttpError(httpCode: Int, status: String): CloudError = when {
        status == "UNAUTHENTICATED" || httpCode == 401 -> CloudError.UNAUTHENTICATED
        status == "PERMISSION_DENIED" || httpCode == 403 -> CloudError.PERMISSION_DENIED
        status == "NOT_FOUND" || httpCode == 404 -> CloudError.NOT_FOUND
        status == "RESOURCE_EXHAUSTED" || httpCode == 429 -> CloudError.QUOTA_EXCEEDED
        status == "INVALID_ARGUMENT" ||
            status == "FAILED_PRECONDITION" ||
            httpCode == 400 -> CloudError.INVALID_DATA
        status == "ALREADY_EXISTS" -> CloudError.CONFLICT
        status == "UNAVAILABLE" || status == "DEADLINE_EXCEEDED" -> CloudError.OFFLINE
        httpCode >= 500 -> CloudError.SERVER
        else -> CloudError.UNKNOWN
    }

    /** 模拟器函数返回 127.0.0.1；Android 模拟器需改写成 10.0.2.2。 */
    private fun rewriteUrl(url: String?): String? {
        if (url.isNullOrBlank() || !BuildConfig.CLOUD_EMULATOR_ENABLED) return url
        val host = config.emulatorHost
        return url
            .replace("http://127.0.0.1:", "http://$host:")
            .replace("http://localhost:", "http://$host:")
            .replace("https://127.0.0.1:", "https://$host:")
            .replace("https://localhost:", "https://$host:")
    }

    private fun JSONObject.toPlainMap(): Map<*, *> =
        keys().asSequence().associateWith { key -> get(key).toPlainValue() }

    private fun Any?.toPlainValue(): Any? = when (this) {
        JSONObject.NULL -> null
        is JSONObject -> toPlainMap()
        is JSONArray -> buildList {
            for (index in 0 until length()) {
                add(opt(index).toPlainValue())
            }
        }
        null, is String, is Number, is Boolean -> this
        else -> toString()
    }

    private fun Map<*, *>.string(key: String): String = this[key] as? String ?: ""

    private fun Map<*, *>.stringOrNull(key: String): String? =
        (this[key] as? String)?.takeIf { it.isNotBlank() }

    private fun Map<*, *>.boolean(key: String): Boolean =
        this[key] as? Boolean ?: false

    private fun Map<*, *>.long(key: String): Long =
        (this[key] as? Number)?.toLong() ?: 0L

    private fun Map<*, *>.map(key: String): Map<*, *> =
        this[key] as? Map<*, *> ?: emptyMap<String, Any?>()

    private fun Map<*, *>.list(key: String): List<*> =
        this[key] as? List<*> ?: emptyList<Any?>()

    private fun Map<*, *>.toSocialProfile(
        uid: String,
        isSelf: Boolean,
        isFollowing: Boolean,
    ): SocialProfile = SocialProfile(
        uid = uid,
        handle = string("handle"),
        displayName = string("displayName"),
        bio = string("bio"),
        shareToFollowers = boolean("shareToFollowers"),
        followersCount = long("followersCount").toInt().coerceAtLeast(0),
        followingCount = long("followingCount").toInt().coerceAtLeast(0),
        postsCount = long("postsCount").toInt().coerceAtLeast(0),
        isSelf = isSelf,
        isFollowing = isFollowing,
    )

    private fun Map<*, *>.toSocialUser(): SocialUser? {
        val uid = string("uid")
        if (uid.isBlank()) return null
        return SocialUser(
            uid = uid,
            handle = string("handle"),
            displayName = string("displayName"),
            followersCount = long("followersCount").toInt().coerceAtLeast(0),
            postsCount = long("postsCount").toInt().coerceAtLeast(0),
            isSelf = boolean("isSelf"),
            isFollowing = boolean("isFollowing"),
        )
    }

    private fun Map<*, *>.toFeedPost(): FeedPost? {
        val id = string("id")
        if (id.isBlank()) return null
        return FeedPost(
            id = id,
            videoId = string("videoId"),
            ownerUid = string("ownerUid"),
            ownerHandle = string("ownerHandle"),
            ownerDisplayName = string("ownerDisplayName"),
            title = string("title"),
            creator = string("creator"),
            platform = string("platform"),
            durationSeconds = long("durationSeconds"),
            likeCount = long("likeCount"),
            webpageUrl = string("webpageUrl"),
            thumbnailUrl = rewriteUrl(stringOrNull("thumbnailUrl")).orEmpty(),
            sharedAt = long("sharedAt"),
        )
    }

    private fun Map<*, *>.toFollowState(): FollowState = FollowState(
        following = boolean("following"),
        followersCount = long("followersCount").toInt().coerceAtLeast(0),
        followingCount = long("followingCount").toInt().coerceAtLeast(0),
    )

    private fun Map<*, *>.toUsage(): CloudUsage = CloudUsage(
        usedBytes = long("usedBytes").coerceAtLeast(0L),
        reservedBytes = long("reservedBytes").coerceAtLeast(0L),
    )

    private fun Map<*, *>.toLimits(): CloudLimits = CloudLimits(
        maxFileBytes = long("maxFileBytes"),
        maxThumbnailBytes = long("maxThumbnailBytes"),
        userQuotaBytes = long("userQuotaBytes"),
        playbackUrlTtlMinutes = long("playbackUrlTtlMinutes").takeIf { it > 0 } ?: 60L,
    )

    private companion object {
        const val TAG = "VDL"
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}

/**
 * Firebase Auth reports a temporary inability to reach the token endpoint as
 * ERROR_NETWORK_REQUEST_FAILED. That is not a logout; keep the persisted session.
 * Explicit account-revocation errors still map to UNAUTHENTICATED.
 */
internal fun tokenRefreshFailure(errorCode: String?): CloudError? = when (errorCode) {
    "ERROR_NETWORK_REQUEST_FAILED", "ERROR_TIMEOUT" -> CloudError.OFFLINE
    "ERROR_USER_NOT_FOUND",
    "ERROR_USER_DISABLED",
    "ERROR_USER_TOKEN_EXPIRED",
    "ERROR_INVALID_USER_TOKEN",
    "ERROR_INVALID_CREDENTIAL",
    -> CloudError.UNAUTHENTICATED
    else -> null
}

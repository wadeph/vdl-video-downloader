package com.vdl.android.cloud

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.firestore.AggregateSource
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.vdl.android.auth.AuthRepository
import com.vdl.android.auth.AuthUser
import com.vdl.android.auth.FirebaseConfig
import com.vdl.android.data.FeedCursor
import com.vdl.android.data.FeedPage
import com.vdl.android.data.FeedPost
import com.vdl.android.data.FollowCursor
import com.vdl.android.data.FollowState
import com.vdl.android.data.HandleValidator
import com.vdl.android.data.LibraryEntry
import com.vdl.android.data.SocialPage
import com.vdl.android.data.SocialProfile
import com.vdl.android.data.SocialUser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.Locale

/**
 * 社交层仓库（Firebase Lite）：资料、关注关系与关注动态全部由客户端直接读写
 * Firestore，安全规则负责权限；不使用 Cloud Functions，也不需要 Blaze。
 *
 * 关注动态采用“拉模式”：读取自己关注的 uid，再逐个读取对方的 posts 合并排序，
 * 因而不需要服务端 fan-out。
 */
class SocialRepository private constructor(
    context: Context,
    private val auth: AuthRepository,
) {

    private val configured = FirebaseConfig.fromBuildConfig().isConfigured &&
        FirebaseApp.getApps(context).isNotEmpty()
    private val db: FirebaseFirestore? = if (configured) {
        runCatching { FirebaseFirestore.getInstance() }.getOrNull()
    } else {
        null
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var sessionUid: String? = null

    private val _account = MutableStateFlow<AuthUser?>(null)
    val account: StateFlow<AuthUser?> = _account.asStateFlow()

    private val _profile = MutableStateFlow<SocialProfile?>(null)
    val profile: StateFlow<SocialProfile?> = _profile.asStateFlow()

    private val _feed = MutableStateFlow<List<FeedPost>>(emptyList())
    val feed: StateFlow<List<FeedPost>> = _feed.asStateFlow()

    private val _feedLoading = MutableStateFlow(false)
    val feedLoading: StateFlow<Boolean> = _feedLoading.asStateFlow()

    private val _feedError = MutableStateFlow<CloudError?>(null)
    val feedError: StateFlow<CloudError?> = _feedError.asStateFlow()

    /** 拉模式一次取回全部关注者的最新动态，不做跨用户游标分页。 */
    private val _hasMoreFeed = MutableStateFlow(false)
    val hasMoreFeed: StateFlow<Boolean> = _hasMoreFeed.asStateFlow()

    val isConfigured: Boolean get() = configured && db != null

    init {
        scope.launch {
            auth.observeAuthState().collect(::onAuthChanged)
        }
    }

    private fun onAuthChanged(user: AuthUser?) {
        val active = auth.currentUser()
        synchronized(this) {
            if (sessionUid == active?.uid && _account.value?.uid == active?.uid) return
            sessionUid = active?.uid
            _account.value = active
            _profile.value = null
            _feed.value = emptyList()
            _feedError.value = null
            _feedLoading.value = false
            _hasMoreFeed.value = false
        }
        if (active != null) scope.launch { runCatching { refreshFeed() } }
    }

    // ---- 资料 ----

    suspend fun refreshProfile(): SocialProfile {
        val uid = requireUid()
        val database = requireDb()
        val snapshot = database.collection(PROFILES).document(uid).get().await()
        val profile = buildProfile(database, uid, snapshot, isSelf = true, isFollowing = false)
        _profile.value = profile
        return profile
    }

    /** 保存资料；账号名唯一性由 handles 文档的 create 规则保证。 */
    suspend fun saveProfile(
        handle: String,
        displayName: String,
        bio: String,
        shareToFollowers: Boolean,
    ): SocialProfile {
        val uid = requireUid()
        val database = requireDb()
        val handleLower = HandleValidator.normalize(handle)
        if (HandleValidator.validate(handleLower) != null) {
            throw CloudException(CloudError.INVALID_DATA)
        }
        val profileRef = database.collection(PROFILES).document(uid)
        val previous = profileRef.get().await().getString("handleLower").orEmpty()

        try {
            database.collection(HANDLES).document(handleLower).set(
                mapOf(
                    "uid" to uid,
                    "handle" to handleLower,
                    "displayName" to displayName,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            ).await()
        } catch (error: FirebaseFirestoreException) {
            if (error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                throw CloudException(CloudError.CONFLICT, error)
            }
            throw CloudException(mapError(error), error)
        }

        if (previous.isNotBlank() && previous != handleLower) {
            runCatching {
                database.collection(HANDLES).document(previous).delete().await()
            }
        }
        profileRef.set(
            mapOf(
                "handle" to handleLower,
                "handleLower" to handleLower,
                "displayName" to displayName,
                "bio" to bio,
                "shareToFollowers" to shareToFollowers,
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
            SetOptions.merge(),
        ).await()
        return refreshProfile()
    }

    suspend fun getUserProfile(uid: String): SocialProfile {
        val callerUid = requireUid()
        val database = requireDb()
        val snapshot = database.collection(PROFILES).document(uid).get().await()
        if (!snapshot.exists()) throw CloudException(CloudError.NOT_FOUND)
        val following = database.collection(FOLLOWS)
            .document(followDocumentId(callerUid, uid))
            .get()
            .await()
            .exists()
        return buildProfile(database, uid, snapshot, isSelf = uid == callerUid, isFollowing = following)
    }

    suspend fun getUserProfileByHandle(handle: String): SocialProfile {
        val database = requireDb()
        val handleLower = HandleValidator.normalize(handle)
        val owner = database.collection(HANDLES).document(handleLower).get().await()
            .getString("uid")
            .orEmpty()
        if (owner.isBlank()) throw CloudException(CloudError.NOT_FOUND)
        return getUserProfile(owner)
    }

    private suspend fun buildProfile(
        database: FirebaseFirestore,
        uid: String,
        snapshot: com.google.firebase.firestore.DocumentSnapshot,
        isSelf: Boolean,
        isFollowing: Boolean,
    ): SocialProfile = SocialProfile(
        uid = uid,
        handle = snapshot.getString("handle").orEmpty(),
        displayName = snapshot.getString("displayName").orEmpty(),
        bio = snapshot.getString("bio").orEmpty(),
        shareToFollowers = snapshot.getBoolean("shareToFollowers") ?: true,
        followersCount = count(
            database.collection(FOLLOWS).whereEqualTo("followeeUid", uid),
        ),
        followingCount = count(
            database.collection(FOLLOWS).whereEqualTo("followerUid", uid),
        ),
        postsCount = count(
            database.collection(USERS).document(uid).collection(POSTS),
        ),
        isSelf = isSelf,
        isFollowing = isFollowing,
    )

    // ---- 关注 ----

    suspend fun follow(targetUid: String): FollowState {
        val uid = requireUid()
        val database = requireDb()
        if (targetUid == uid) throw CloudException(CloudError.INVALID_DATA)
        val reference = database.collection(FOLLOWS).document(followDocumentId(uid, targetUid))
        if (!reference.get().await().exists()) {
            reference.set(
                mapOf(
                    "followerUid" to uid,
                    "followeeUid" to targetUid,
                    "createdAt" to System.currentTimeMillis(),
                ),
            ).await()
        }
        return followState(database, uid, targetUid, following = true)
    }

    suspend fun unfollow(targetUid: String): FollowState {
        val uid = requireUid()
        val database = requireDb()
        runCatching {
            database.collection(FOLLOWS).document(followDocumentId(uid, targetUid)).delete().await()
        }
        return followState(database, uid, targetUid, following = false)
    }

    private suspend fun followState(
        database: FirebaseFirestore,
        uid: String,
        targetUid: String,
        following: Boolean,
    ): FollowState = FollowState(
        following = following,
        followersCount = count(database.collection(FOLLOWS).whereEqualTo("followeeUid", targetUid)),
        followingCount = count(database.collection(FOLLOWS).whereEqualTo("followerUid", uid)),
    )

    suspend fun searchUsers(query: String): List<SocialUser> {
        val uid = requireUid()
        val database = requireDb()
        val normalized = query.trim().removePrefix("@").lowercase(Locale.ROOT)
        if (normalized.length < 2) return emptyList()

        val handles = database.collection(HANDLES)
            .orderBy(FieldPath.documentId())
            .startAt(normalized)
            .endAt("$normalized\uf8ff")
            .limit(SEARCH_LIMIT)
            .get()
            .await()
        val uids = handles.documents.mapNotNull { it.getString("uid")?.takeIf(String::isNotBlank) }
        return coroutineScope {
            uids.map { candidate ->
                async { buildUser(database, uid, candidate) }
            }.awaitAll().filterNotNull()
        }
    }

    suspend fun getFollowList(
        mode: String,
        targetUid: String?,
        cursor: FollowCursor?,
    ): SocialPage {
        val callerUid = requireUid()
        val database = requireDb()
        val target = targetUid?.takeIf { it.isNotBlank() } ?: callerUid
        val followingMode = mode == "following"
        val field = if (followingMode) "followerUid" else "followeeUid"
        val snapshot = database.collection(FOLLOWS)
            .whereEqualTo(field, target)
            .limit(FOLLOW_LIST_LIMIT)
            .get()
            .await()
        val uids = snapshot.documents.mapNotNull { document ->
            val key = if (followingMode) "followeeUid" else "followerUid"
            document.getString(key)?.takeIf(String::isNotBlank)
        }
        val users = coroutineScope {
            uids.map { candidate -> async { buildUser(database, callerUid, candidate) } }
                .awaitAll()
                .filterNotNull()
        }
        return SocialPage(users = users, nextCursor = null)
    }

    private suspend fun buildUser(
        database: FirebaseFirestore,
        callerUid: String,
        uid: String,
    ): SocialUser? {
        val profile = database.collection(PROFILES).document(uid).get().await()
        if (!profile.exists()) return null
        val handle = profile.getString("handle").orEmpty()
        if (handle.isBlank()) return null
        val isFollowing = if (uid == callerUid) {
            false
        } else {
            database.collection(FOLLOWS).document(followDocumentId(callerUid, uid))
                .get()
                .await()
                .exists()
        }
        return SocialUser(
            uid = uid,
            handle = handle,
            displayName = profile.getString("displayName").orEmpty(),
            followersCount = count(database.collection(FOLLOWS).whereEqualTo("followeeUid", uid)),
            postsCount = count(database.collection(USERS).document(uid).collection(POSTS)),
            isSelf = uid == callerUid,
            isFollowing = isFollowing,
        )
    }

    // ---- 动态 ----

    suspend fun refreshFeed() {
        val uid = requireUid()
        val database = requireDb()
        _feedLoading.value = true
        try {
            _feed.value = loadFeed(database, uid)
            _hasMoreFeed.value = false
            _feedError.value = null
        } catch (error: CloudException) {
            _feedError.value = error.error
        } finally {
            _feedLoading.value = false
        }
    }

    /** 拉模式没有游标，重复调用等同于刷新。 */
    suspend fun loadMoreFeed() {
        if (_feedLoading.value) return
        runCatching { refreshFeed() }
    }

    private suspend fun loadFeed(database: FirebaseFirestore, uid: String): List<FeedPost> {
        val follows = database.collection(FOLLOWS)
            .whereEqualTo("followerUid", uid)
            .limit(FEED_FOLLOW_LIMIT)
            .get()
            .await()
        val ownerUids = follows.documents.mapNotNull {
            it.getString("followeeUid")?.takeIf(String::isNotBlank)
        }
        if (ownerUids.isEmpty()) return emptyList()

        val posts = ArrayList<FeedPost>()
        ownerUids.chunked(FEED_QUERY_CONCURRENCY).forEach { chunk ->
            val batch = coroutineScope {
                chunk.map { ownerUid ->
                    async { loadPosts(database, ownerUid, FEED_POSTS_PER_OWNER) }
                }.awaitAll()
            }
            batch.forEach(posts::addAll)
        }
        return posts.sortedByDescending { it.sharedAt }
    }

    private suspend fun loadPosts(
        database: FirebaseFirestore,
        ownerUid: String,
        limit: Long,
    ): List<FeedPost> {
        val snapshot = database.collection(USERS).document(ownerUid).collection(POSTS)
            .orderBy("sharedAt", Query.Direction.DESCENDING)
            .limit(limit)
            .get()
            .await()
        return snapshot.documents.mapNotNull { document ->
            val id = document.id
            FeedPost(
                id = id,
                videoId = document.getString("videoId").orEmpty(),
                ownerUid = ownerUid,
                ownerHandle = document.getString("ownerHandle").orEmpty(),
                ownerDisplayName = document.getString("ownerDisplayName").orEmpty(),
                title = document.getString("title").orEmpty(),
                creator = document.getString("creator").orEmpty(),
                platform = document.getString("platform").orEmpty(),
                durationSeconds = document.getLong("durationSeconds") ?: 0L,
                likeCount = document.getLong("likeCount") ?: 0L,
                webpageUrl = document.getString("webpageUrl").orEmpty(),
                thumbnailUrl = document.getString("thumbnailUrl").orEmpty(),
                sharedAt = document.getLong("sharedAt") ?: 0L,
            )
        }
    }

    suspend fun getMyPosts(cursor: FeedCursor?): FeedPage {
        val uid = requireUid()
        val database = requireDb()
        val current = profile.value ?: runCatching { refreshProfile() }.getOrNull()
            ?: throw CloudException(CloudError.PERMISSION_DENIED)
        val posts = loadPosts(database, uid, MY_POSTS_LIMIT).map { post ->
            post.copy(ownerHandle = current.handle, ownerDisplayName = current.displayName)
        }
        return FeedPage(posts = posts, nextCursor = null)
    }

    /** 下载完成后立即发布到关注动态（Firebase Lite 没有云备份环节）。 */
    suspend fun publishDownload(entry: LibraryEntry, force: Boolean = false): Boolean {
        if (!isConfigured) return false
        val uid = auth.currentUser()?.uid ?: return false
        val database = db ?: return false
        val current = profile.value ?: runCatching { refreshProfile() }.getOrNull() ?: return false
        if (!force && !current.shareToFollowers) return false
        if (current.handle.isBlank()) return false
        val postId = postIdFor(entry) ?: return false

        val payload = mapOf(
            "videoId" to entry.remoteId.orEmpty(),
            "ownerUid" to uid,
            "ownerHandle" to current.handle,
            "ownerDisplayName" to current.displayName,
            "title" to entry.title,
            "creator" to entry.creator,
            "platform" to entry.platform,
            "durationSeconds" to entry.durationSeconds,
            "likeCount" to entry.likeCount,
            "webpageUrl" to entry.webpageUrl.orEmpty(),
            "thumbnailUrl" to entry.thumbnailUrl.orEmpty(),
            "sharedAt" to System.currentTimeMillis(),
        )
        return try {
            database.collection(USERS).document(uid).collection(POSTS)
                .document(postId)
                .set(payload, SetOptions.merge())
                .await()
            true
        } catch (error: FirebaseFirestoreException) {
            false
        }
    }

    suspend fun deletePost(postId: String): Boolean {
        val uid = requireUid()
        val database = requireDb()
        return try {
            database.collection(USERS).document(uid).collection(POSTS).document(postId)
                .delete()
                .await()
            true
        } catch (error: FirebaseFirestoreException) {
            throw CloudException(mapError(error), error)
        }
    }

    private fun postIdFor(entry: LibraryEntry): String? {
        val remoteId = entry.remoteId?.takeIf { it.isNotBlank() }
        val platform = entry.platform.lowercase(Locale.ROOT)
        val raw = if (remoteId != null && platform.isNotBlank()) {
            "${platform}_$remoteId"
        } else {
            entry.local?.storageKey ?: return null
        }
        return raw.replace(Regex("[^A-Za-z0-9_-]"), "_").take(120)
    }

    // ---- 账号清理 ----

    /**
     * 删除账号前的客户端清理：动态、关注关系、handle 与资料。
     * 单项失败不阻塞；Auth 账号随后由 [AuthRepository.deleteAccount] 删除。
     */
    suspend fun deleteAccountData(uid: String) {
        val database = db ?: return
        val handleLower = runCatching {
            database.collection(PROFILES).document(uid).get().await()
                .getString("handleLower")
                .orEmpty()
        }.getOrNull().orEmpty()

        runCatching { deleteOwnPosts(database, uid) }
        runCatching { deleteFollows(database, "followerUid", uid) }
        runCatching { deleteFollows(database, "followeeUid", uid) }
        if (handleLower.isNotBlank()) {
            runCatching {
                database.collection(HANDLES).document(handleLower).delete().await()
            }
        }
        runCatching { database.collection(PROFILES).document(uid).delete().await() }
    }

    private suspend fun deleteOwnPosts(database: FirebaseFirestore, uid: String) {
        val snapshot = database.collection(USERS).document(uid).collection(POSTS)
            .limit(DELETE_BATCH)
            .get()
            .await()
        snapshot.documents.forEach { document ->
            runCatching { document.reference.delete().await() }
        }
    }

    private suspend fun deleteFollows(
        database: FirebaseFirestore,
        field: String,
        uid: String,
    ) {
        val snapshot = database.collection(FOLLOWS)
            .whereEqualTo(field, uid)
            .limit(DELETE_BATCH)
            .get()
            .await()
        snapshot.documents.forEach { document ->
            runCatching { document.reference.delete().await() }
        }
    }

    // ---- 工具 ----

    private suspend fun count(query: Query): Int = runCatching {
        query.count().get(AggregateSource.SERVER).await().count.toInt()
    }.getOrDefault(0)

    private fun requireDb(): FirebaseFirestore =
        db ?: throw CloudException(CloudError.NOT_CONFIGURED)

    private fun requireUid(): String =
        auth.currentUser()?.uid ?: throw CloudException(CloudError.UNAUTHENTICATED)

    private fun followDocumentId(followerUid: String, followeeUid: String): String =
        "${followerUid}_$followeeUid"

    private fun mapError(error: FirebaseFirestoreException): CloudError = when (error.code) {
        FirebaseFirestoreException.Code.PERMISSION_DENIED -> CloudError.PERMISSION_DENIED
        FirebaseFirestoreException.Code.UNAVAILABLE -> CloudError.OFFLINE
        FirebaseFirestoreException.Code.NOT_FOUND -> CloudError.NOT_FOUND
        FirebaseFirestoreException.Code.ALREADY_EXISTS -> CloudError.CONFLICT
        else -> CloudError.UNKNOWN
    }

    companion object {
        private const val PROFILES = "profiles"
        private const val HANDLES = "handles"
        private const val FOLLOWS = "follows"
        private const val USERS = "users"
        private const val POSTS = "posts"

        private const val SEARCH_LIMIT = 20L
        private const val FOLLOW_LIST_LIMIT = 100L
        private const val FEED_FOLLOW_LIMIT = 500L
        private const val FEED_POSTS_PER_OWNER = 20L
        private const val FEED_QUERY_CONCURRENCY = 10
        private const val MY_POSTS_LIMIT = 100L
        private const val DELETE_BATCH = 200L

        @Volatile
        private var instance: SocialRepository? = null

        fun get(context: Context): SocialRepository =
            instance ?: synchronized(this) {
                instance ?: SocialRepository(
                    context.applicationContext,
                    AuthRepository.get(context),
                ).also { instance = it }
            }
    }
}

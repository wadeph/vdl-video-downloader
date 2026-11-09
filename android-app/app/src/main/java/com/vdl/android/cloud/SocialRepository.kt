package com.vdl.android.cloud

import android.content.Context
import com.vdl.android.auth.AuthRepository
import com.vdl.android.auth.AuthUser
import com.vdl.android.data.FeedCursor
import com.vdl.android.data.FeedPost
import com.vdl.android.data.FollowCursor
import com.vdl.android.data.FollowState
import com.vdl.android.data.SocialPage
import com.vdl.android.data.SocialProfile
import com.vdl.android.data.SocialUser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 社交层仓库：公开资料、关注动态与关注关系。
 *
 * 与 [CloudRepository] 一样按账号会话隔离：切换账号或退出登录会立即清空
 * 资料与动态，旧账号在途请求的结果不会写入新账号的界面。
 */
class SocialRepository private constructor(
    context: Context,
    private val auth: AuthRepository,
) {

    private val api = CloudApi(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionLock = Any()
    private val feedMutex = Mutex()

    @Volatile
    private var sessionUid: String? = null

    @Volatile
    private var feedCursor: FeedCursor? = null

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

    private val _hasMoreFeed = MutableStateFlow(false)
    val hasMoreFeed: StateFlow<Boolean> = _hasMoreFeed.asStateFlow()

    val isConfigured: Boolean get() = api.isConfigured

    init {
        scope.launch {
            auth.observeAuthState().collect(::onAuthChanged)
        }
    }

    private fun onAuthChanged(user: AuthUser?) {
        val changed = synchronized(sessionLock) {
            val active = auth.currentUser()
            if (sessionUid == active?.uid && _account.value?.uid == active?.uid) return
            sessionUid = active?.uid
            _account.value = active
            _profile.value = null
            _feed.value = emptyList()
            feedCursor = null
            _feedError.value = null
            _feedLoading.value = false
            _hasMoreFeed.value = false
            active != null
        }
        if (changed) scope.launch { refreshFeedQuietly() }
    }

    private suspend fun refreshFeedQuietly() {
        runCatching { refreshFeed() }
    }

    /** 读取自己的公开资料（含关注计数与分享开关）。 */
    suspend fun refreshProfile(): SocialProfile {
        val uid = requireSessionUid()
        val profile = api.getUserProfile(uid, targetUid = uid)
        requireCurrent(uid)
        _profile.value = profile
        return profile
    }

    /** 保存账号名、显示名称、简介与分享开关，返回服务端的最新资料。 */
    suspend fun saveProfile(
        handle: String,
        displayName: String,
        bio: String,
        shareToFollowers: Boolean,
    ): SocialProfile {
        val uid = requireSessionUid()
        api.setProfile(uid, handle, displayName, bio, shareToFollowers)
        requireCurrent(uid)
        val profile = api.getUserProfile(uid, targetUid = uid)
        requireCurrent(uid)
        _profile.value = profile
        return profile
    }

    /** 刷新关注动态第一页；错误写入 [feedError] 供界面展示。 */
    suspend fun refreshFeed() {
        val uid = requireSessionUid()
        feedMutex.withLock {
            _feedLoading.value = true
            try {
                val page = api.getFeed(uid, null)
                requireCurrent(uid)
                feedCursor = page.nextCursor
                _feed.value = page.posts
                _hasMoreFeed.value = page.nextCursor != null
                _feedError.value = null
            } catch (error: CloudException) {
                if (isCurrent(uid)) _feedError.value = error.error
            } finally {
                if (isCurrent(uid)) _feedLoading.value = false
            }
        }
    }

    /** 追加下一页；没有更多时直接返回。 */
    suspend fun loadMoreFeed() {
        val uid = requireSessionUid()
        val cursor = feedCursor ?: return
        feedMutex.withLock {
            if (_feedLoading.value) return
            _feedLoading.value = true
            try {
                val page = api.getFeed(uid, cursor)
                requireCurrent(uid)
                val existing = _feed.value.map { it.id }.toSet()
                feedCursor = page.nextCursor
                _feed.value = _feed.value + page.posts.filterNot { it.id in existing }
                _hasMoreFeed.value = page.nextCursor != null
                _feedError.value = null
            } catch (error: CloudException) {
                if (isCurrent(uid)) _feedError.value = error.error
            } finally {
                if (isCurrent(uid)) _feedLoading.value = false
            }
        }
    }

    suspend fun follow(targetUid: String): FollowState {
        val uid = requireSessionUid()
        val result = api.follow(targetUid, uid)
        requireCurrent(uid)
        refreshFeedQuietly()
        return result
    }

    suspend fun unfollow(targetUid: String): FollowState {
        val uid = requireSessionUid()
        val result = api.unfollow(targetUid, uid)
        requireCurrent(uid)
        refreshFeedQuietly()
        return result
    }

    suspend fun searchUsers(query: String): List<SocialUser> {
        val uid = requireSessionUid()
        val users = api.searchUsers(query, uid)
        requireCurrent(uid)
        return users
    }

    suspend fun getUserProfile(uid: String): SocialProfile {
        val currentUid = requireSessionUid()
        val profile = api.getUserProfile(currentUid, targetUid = uid)
        requireCurrent(currentUid)
        return profile
    }

    suspend fun getUserProfileByHandle(handle: String): SocialProfile {
        val uid = requireSessionUid()
        val profile = api.getUserProfile(uid, handle = handle)
        requireCurrent(uid)
        return profile
    }

    suspend fun getFollowList(
        mode: String,
        targetUid: String?,
        cursor: FollowCursor?,
    ): SocialPage {
        val uid = requireSessionUid()
        val page = api.getFollowList(uid, mode, targetUid, cursor)
        requireCurrent(uid)
        return page
    }

    suspend fun getMyPosts(cursor: FeedCursor?): com.vdl.android.data.FeedPage {
        val uid = requireSessionUid()
        val page = api.getMyPosts(uid, cursor)
        requireCurrent(uid)
        return page
    }

    suspend fun deletePost(postId: String): Boolean {
        val uid = requireSessionUid()
        val deleted = api.deletePost(postId, uid)
        requireCurrent(uid)
        refreshFeedQuietly()
        return deleted
    }

    suspend fun shareToFeed(videoId: String): Boolean {
        val uid = requireSessionUid()
        val shared = api.shareToFeed(videoId, uid)
        requireCurrent(uid)
        return shared
    }

    private fun requireSessionUid(): String =
        auth.currentUser()?.uid ?: throw CloudException(CloudError.UNAUTHENTICATED)

    private fun isCurrent(uid: String): Boolean = auth.currentUser()?.uid == uid

    private fun requireCurrent(uid: String) {
        if (!isCurrent(uid)) throw CloudException(CloudError.UNAUTHENTICATED)
    }

    companion object {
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

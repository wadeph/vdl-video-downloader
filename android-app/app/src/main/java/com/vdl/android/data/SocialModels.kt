package com.vdl.android.data

/** 公开资料；邮箱永不出现在社交接口中。 */
data class SocialProfile(
    val uid: String,
    val handle: String,
    val displayName: String,
    val bio: String,
    val shareToFollowers: Boolean,
    val followersCount: Int,
    val followingCount: Int,
    val postsCount: Int,
    val isSelf: Boolean,
    val isFollowing: Boolean,
)

/** 关注列表 / 搜索结果中的一行。 */
data class SocialUser(
    val uid: String,
    val handle: String,
    val displayName: String,
    val followersCount: Int,
    val postsCount: Int,
    val isSelf: Boolean,
    val isFollowing: Boolean,
)

/** 关注动态中的一条分享；只带原始作品信息，不含云端文件地址。 */
data class FeedPost(
    val id: String,
    val videoId: String,
    val ownerUid: String,
    val ownerHandle: String,
    val ownerDisplayName: String,
    val title: String,
    val creator: String,
    val platform: String,
    val durationSeconds: Long,
    val likeCount: Long,
    val webpageUrl: String,
    val thumbnailUrl: String,
    val sharedAt: Long,
)

data class FeedCursor(val sharedAt: Long, val postId: String)

data class FeedPage(
    val posts: List<FeedPost>,
    val nextCursor: FeedCursor?,
)

data class FollowCursor(val createdAt: Long, val followId: String)

data class SocialPage(
    val users: List<SocialUser>,
    val nextCursor: FollowCursor?,
)

/** 关注/取关后的计数，界面直接更新按钮与数字。 */
data class FollowState(
    val following: Boolean,
    val followersCount: Int,
    val followingCount: Int,
)

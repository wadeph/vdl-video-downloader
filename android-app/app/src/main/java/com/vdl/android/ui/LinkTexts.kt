package com.vdl.android.ui

import android.content.Context
import com.vdl.android.R
import com.vdl.android.data.LinkError
import com.vdl.android.data.LinkKind

/** 链接错误与视频类型的本地化文案。 */
object LinkTexts {

    fun error(context: Context, error: LinkError): String = context.getString(
        when (error) {
            LinkError.EMPTY_SHARE -> R.string.link_error_empty_share
            LinkError.NO_SHARED_LINK -> R.string.link_error_no_shared_link
            LinkError.EMPTY_INPUT -> R.string.link_error_empty_input
            LinkError.MULTIPLE_LINKS -> R.string.link_error_multiple_links
            LinkError.INVALID_URL -> R.string.link_error_invalid_url
            LinkError.SHORT_LINK -> R.string.link_error_short_link
            LinkError.UNSUPPORTED_PLATFORM -> R.string.link_error_unsupported_platform
            LinkError.PLAYLIST_UNSUPPORTED -> R.string.link_error_playlist
            LinkError.YOUTUBE_ID_MISSING -> R.string.link_error_youtube_id_missing
            LinkError.YOUTUBE_ID_INVALID -> R.string.link_error_youtube_id_invalid
            LinkError.INSTAGRAM_UNRECOGNIZED -> R.string.link_error_instagram_unrecognized
            LinkError.INSTAGRAM_SHARE_LINK -> R.string.link_error_instagram_share_link
            LinkError.INSTAGRAM_STORIES -> R.string.link_error_instagram_stories
            LinkError.INSTAGRAM_MISSING_CODE -> R.string.link_error_instagram_missing_code
            LinkError.INSTAGRAM_NOT_SINGLE_VIDEO -> R.string.link_error_instagram_not_single
            LinkError.INSTAGRAM_CODE_INVALID -> R.string.link_error_instagram_code_invalid
            LinkError.X_UNRECOGNIZED -> R.string.link_error_x_unrecognized
            LinkError.X_USERNAME_INVALID -> R.string.link_error_x_username
            LinkError.X_STATUS_ID_INVALID -> R.string.link_error_x_status_id
        },
    )

    fun kind(context: Context, kind: LinkKind): String = context.getString(
        when (kind) {
            LinkKind.YOUTUBE_SHORT -> R.string.link_kind_youtube_short
            LinkKind.YOUTUBE_VIDEO -> R.string.link_kind_youtube_video
            LinkKind.INSTAGRAM_REEL -> R.string.link_kind_instagram_reel
            LinkKind.INSTAGRAM_POST -> R.string.link_kind_instagram_post
            LinkKind.INSTAGRAM_IGTV -> R.string.link_kind_instagram_igtv
            LinkKind.X_VIDEO -> R.string.link_kind_x_video
        },
    )
}

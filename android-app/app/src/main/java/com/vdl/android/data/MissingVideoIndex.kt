package com.vdl.android.data

/**
 * 从元数据索引恢复“文件已被外部删除，但记录仍在”的视频。
 * 这些条目在视频库中显示为灰色缩略图，可重新下载或移除。
 */
internal object MissingVideoIndex {

    fun from(
        metadata: Map<String, VideoMetadata>,
        present: List<VideoItem>,
    ): List<VideoItem> {
        val presentNames = present.mapTo(mutableSetOf()) { it.name }
        return metadata.mapNotNull { (name, stored) ->
            if (name.isBlank() || name in presentNames) return@mapNotNull null
            val remoteId = stored.remoteId.trim()
            if (remoteId.isNotBlank() &&
                present.any { VideoRepository.matchesRemoteId(it, remoteId, stored.platform) }
            ) {
                // 文件在媒体库中被改名后，旧文件名不再匹配；按远端 ID 去重。
                return@mapNotNull null
            }
            of(name, stored)
        }
    }

    fun of(name: String, metadata: VideoMetadata): VideoItem {
        val fileTitle = VideoItem.titleFromFileName(name)
        val storedTitle = metadata.title.trim()
        val genericFromTitle = VideoItem.creatorFromGenericTitle(storedTitle)
            .ifBlank { VideoItem.creatorFromGenericTitle(fileTitle) }
        val creator = metadata.creator.trim().ifBlank { genericFromTitle }
        val title = when {
            storedTitle.isBlank() -> creator.ifBlank { fileTitle }
            genericFromTitle.isNotBlank() -> creator.ifBlank { genericFromTitle }
            else -> storedTitle
        }
        return VideoItem(
            file = null,
            title = title,
            // 缺失条目排在“全部”列表最前，方便用户立即重新下载或移除。
            timestamp = Long.MAX_VALUE,
            sizeBytes = 0L,
            creator = creator,
            platform = metadata.platform.trim(),
            durationSeconds = metadata.durationSeconds,
            likeCount = metadata.likeCount,
            webpageUrl = metadata.webpageUrl.takeIf { it.isNotBlank() },
            thumbnailUrl = metadata.thumbnailUrl.takeIf { it.isNotBlank() },
            remoteId = metadata.remoteId.takeIf { it.isNotBlank() },
            cloudId = metadata.cloudId.takeIf { it.isNotBlank() },
            uri = null,
            displayName = name,
        )
    }
}

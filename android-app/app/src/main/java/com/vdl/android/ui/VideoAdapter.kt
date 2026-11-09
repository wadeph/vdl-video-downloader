package com.vdl.android.ui

import android.content.res.ColorStateList
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import coil.request.videoFrameMillis
import com.vdl.android.R
import com.vdl.android.VdlApp
import com.vdl.android.cloud.CloudSyncStatus
import com.vdl.android.cloud.CloudTexts
import com.vdl.android.data.LibraryEntry
import com.vdl.android.databinding.ItemVideoBinding
import com.vdl.android.util.formatDate
import com.vdl.android.util.formatDuration
import com.vdl.android.util.formatFileSize
import com.vdl.android.util.formatLikeCount

class VideoAdapter(
    private val onPlay: (LibraryEntry) -> Unit,
    private val onMore: (LibraryEntry, View) -> Unit,
    private val onRetryUpload: (LibraryEntry) -> Unit,
) : ListAdapter<LibraryEntry, VideoAdapter.ViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemVideoBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false,
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(
        private val binding: ItemVideoBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: LibraryEntry) {
            val context = binding.root.context
            val secondary = listOf(item.creator, item.platform)
                .filter { it.isNotBlank() && it != item.title }
                .joinToString(" · ")
            val meta = context.getString(
                R.string.video_meta,
                formatDate(item.timestamp),
                formatFileSize(context, item.sizeBytes),
            )
            val likesText = item.likeCount
                .takeIf { it > 0L }
                ?.let { formatLikeCount(context, it) }
                .orEmpty()

            binding.title.text = item.title
            binding.secondary.text = secondary
            binding.secondary.visibility = if (secondary.isBlank()) View.GONE else View.VISIBLE
            binding.meta.text = meta
            binding.likeCount.visibility = if (likesText.isBlank()) View.GONE else View.VISIBLE
            binding.likeCount.text = likesText
            binding.likeCount.contentDescription = if (likesText.isBlank()) {
                null
            } else {
                context.getString(R.string.video_likes, likesText)
            }
            binding.cloudOnlyBadge.visibility = if (item.cloudOnly) View.VISIBLE else View.GONE
            binding.root.contentDescription = context.getString(
                R.string.content_video_item,
                item.title,
                listOf(
                    secondary,
                    meta,
                    if (likesText.isNotBlank()) {
                        context.getString(R.string.video_likes, likesText)
                    } else {
                        ""
                    },
                    CloudTexts.status(context, item),
                    if (item.cloudOnly) context.getString(R.string.cloud_only_badge) else "",
                ).filter { it.isNotBlank() }.joinToString("，"),
            )

            val duration = item.durationSeconds
            if (duration > 0) {
                binding.durationBadge.text = formatDuration(duration)
                binding.durationBadge.visibility = View.VISIBLE
                binding.durationBadge.contentDescription = context.getString(
                    R.string.duration_badge,
                    formatDuration(duration),
                )
            } else {
                binding.durationBadge.visibility = View.GONE
            }

            val imageLoader = (context.applicationContext as VdlApp).imageLoader
            val localItem = item.local?.takeIf { it.hasSource }
            if (localItem != null) {
                val cacheKey = "${localItem.storageKey}:${item.timestamp}"
                binding.thumbnail.load(
                    localItem.uri?.let(Uri::parse) ?: localItem.file,
                    imageLoader,
                ) {
                    memoryCacheKey(cacheKey)
                    diskCacheKey(cacheKey)
                    videoFrameMillis(1_000L)
                    crossfade(true)
                    placeholder(R.drawable.bg_video_placeholder)
                    error(R.drawable.bg_video_placeholder)
                }
            } else if (!item.thumbnailUrl.isNullOrBlank()) {
                binding.thumbnail.load(item.thumbnailUrl, imageLoader) {
                    crossfade(true)
                    placeholder(R.drawable.bg_video_placeholder)
                    error(R.drawable.bg_video_placeholder)
                }
            } else {
                binding.thumbnail.setImageResource(R.drawable.bg_video_placeholder)
            }

            renderSyncStatus(item)

            binding.moreButton.contentDescription = context.getString(
                R.string.video_more,
                item.title,
            )
            binding.moreButton.setOnClickListener { onMore(item, binding.moreButton) }

            binding.root.setOnClickListener { onPlay(item) }
        }

        private fun renderSyncStatus(item: LibraryEntry) {
            val context = binding.root.context
            val status = binding.syncStatus
            status.visibility = View.VISIBLE
            status.text = CloudTexts.status(context, item)

            val background = when (item.syncStatus) {
                CloudSyncStatus.SYNCED ->
                    ContextCompat.getColor(context, R.color.vdl_success)
                CloudSyncStatus.FAILED ->
                    ContextCompat.getColor(context, R.color.vdl_error)
                CloudSyncStatus.UPLOADING,
                CloudSyncStatus.QUEUED,
                -> ContextCompat.getColor(context, R.color.vdl_primary)
                CloudSyncStatus.LOCAL_ONLY ->
                    ContextCompat.getColor(context, R.color.vdl_on_surface_variant)
            }
            status.setTextColor(background)
            status.backgroundTintList = ColorStateList.valueOf(background.withAlpha(0x1F))

            val retry = item.syncStatus == CloudSyncStatus.FAILED &&
                !item.uploadError.isNullOrBlank()
            status.isClickable = retry
            status.isFocusable = retry
            status.contentDescription = if (retry) {
                context.getString(
                    R.string.cloud_status_failed_with_message,
                    item.uploadError,
                )
            } else {
                status.text
            }
            status.setOnClickListener(if (retry) {
                View.OnClickListener { onRetryUpload(item) }
            } else {
                null
            })
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<LibraryEntry>() {
        override fun areItemsTheSame(oldItem: LibraryEntry, newItem: LibraryEntry): Boolean =
            oldItem.key == newItem.key

        override fun areContentsTheSame(oldItem: LibraryEntry, newItem: LibraryEntry): Boolean =
            oldItem == newItem
    }
}

private fun Int.withAlpha(alpha: Int): Int =
    (this and 0x00FFFFFF) or ((alpha.coerceIn(0, 255) shl 24))

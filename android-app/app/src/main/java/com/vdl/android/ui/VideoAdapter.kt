package com.vdl.android.ui

import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import coil.request.videoFrameMillis
import com.vdl.android.R
import com.vdl.android.VdlApp
import com.vdl.android.data.LibraryEntry
import com.vdl.android.databinding.ItemVideoBinding
import com.vdl.android.util.formatDate
import com.vdl.android.util.formatDuration
import com.vdl.android.util.formatFileSize
import com.vdl.android.util.formatLikeCount

class VideoAdapter(
    private val onPlay: (LibraryEntry) -> Unit,
    private val onMore: (LibraryEntry, View) -> Unit,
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
            val missing = !item.offlineAvailable
            val secondary = listOf(item.creator, item.platform)
                .filter { it.isNotBlank() && it != item.title }
                .joinToString(" · ")
            val meta = if (missing) {
                context.getString(R.string.video_missing_meta)
            } else {
                context.getString(
                    R.string.video_meta,
                    formatDate(item.timestamp),
                    formatFileSize(context, item.sizeBytes),
                )
            }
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
                ).filter { it.isNotBlank() }.joinToString("，"),
            )

            binding.missingOverlay.visibility = if (missing) View.VISIBLE else View.GONE
            binding.playBadge.visibility = if (missing) View.GONE else View.VISIBLE

            val duration = item.durationSeconds
            if (!missing && duration > 0) {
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
            val localItem = item.local.takeIf { it.hasSource }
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

            binding.moreButton.contentDescription = context.getString(
                R.string.video_more,
                item.title,
            )
            binding.moreButton.setOnClickListener { onMore(item, binding.moreButton) }

            binding.root.setOnClickListener { onPlay(item) }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<LibraryEntry>() {
        override fun areItemsTheSame(oldItem: LibraryEntry, newItem: LibraryEntry): Boolean =
            oldItem.key == newItem.key

        override fun areContentsTheSame(oldItem: LibraryEntry, newItem: LibraryEntry): Boolean =
            oldItem == newItem
    }
}

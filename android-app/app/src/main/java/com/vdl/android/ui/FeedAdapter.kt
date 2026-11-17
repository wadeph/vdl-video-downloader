package com.vdl.android.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.vdl.android.R
import com.vdl.android.VdlApp
import com.vdl.android.data.FeedPost
import com.vdl.android.databinding.ItemFeedPostBinding
import com.vdl.android.util.formatDate
import com.vdl.android.util.formatLikeCount

/**
 * 关注动态 / 我分享的动态列表。
 * [showDelete] 为 true 时（个人主页）右侧显示删除按钮，否则显示“打开原帖”。
 */
class FeedAdapter(
    private val showDelete: Boolean,
    private val onOpen: (FeedPost) -> Unit,
    private val onDelete: ((FeedPost) -> Unit)? = null,
) : ListAdapter<FeedPost, FeedAdapter.ViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemFeedPostBinding.inflate(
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
        private val binding: ItemFeedPostBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(post: FeedPost) {
            val context = binding.root.context
            val secondary = listOf(post.creator, post.platform)
                .filter { it.isNotBlank() && it != post.title }
                .joinToString(" · ")
            val likes = post.likeCount.takeIf { it > 0L }
                ?.let { formatLikeCount(context, it) }
                .orEmpty()
            val owner = if (post.ownerHandle.isNotBlank()) {
                context.getString(R.string.feed_shared_by, post.ownerHandle)
            } else {
                post.ownerDisplayName
            }

            binding.title.text = post.title.ifBlank {
                context.getString(R.string.video_untitled)
            }
            binding.secondary.text = secondary
            binding.secondary.visibility = if (secondary.isBlank()) View.GONE else View.VISIBLE
            binding.likeCount.visibility = if (likes.isBlank()) View.GONE else View.VISIBLE
            binding.likeCount.text = likes
            binding.owner.text = if (showDelete) {
                context.getString(R.string.feed_shared_at, formatDate(post.sharedAt))
            } else {
                "$owner · ${formatDate(post.sharedAt)}"
            }

            binding.openButton.visibility = if (showDelete) View.GONE else View.VISIBLE
            binding.deleteButton.visibility = if (showDelete) View.VISIBLE else View.GONE
            binding.openButton.contentDescription =
                context.getString(R.string.feed_open_original, post.title)
            binding.deleteButton.contentDescription =
                context.getString(R.string.feed_delete_post, post.title)

            if (post.thumbnailUrl.isNotBlank()) {
                binding.thumbnail.load(post.thumbnailUrl) {
                    crossfade(true)
                    placeholder(R.drawable.bg_video_placeholder)
                    error(R.drawable.bg_video_placeholder)
                }
            } else {
                binding.thumbnail.setImageResource(R.drawable.bg_video_placeholder)
            }

            binding.root.setOnClickListener { onOpen(post) }
            binding.openButton.setOnClickListener { onOpen(post) }
            binding.deleteButton.setOnClickListener { onDelete?.invoke(post) }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<FeedPost>() {
        override fun areItemsTheSame(oldItem: FeedPost, newItem: FeedPost): Boolean =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: FeedPost, newItem: FeedPost): Boolean =
            oldItem == newItem
    }
}

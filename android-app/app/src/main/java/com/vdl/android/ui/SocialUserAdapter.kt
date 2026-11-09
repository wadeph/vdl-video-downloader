package com.vdl.android.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.vdl.android.R
import com.vdl.android.data.SocialUser
import com.vdl.android.databinding.ItemSocialUserBinding
import com.vdl.android.util.formatLikeCount

/** 关注者 / 关注中 / 搜索结果列表，右侧按钮直接关注或取消关注。 */
class SocialUserAdapter(
    private val onOpenProfile: (SocialUser) -> Unit,
    private val onToggleFollow: (SocialUser, Boolean) -> Unit,
) : ListAdapter<SocialUser, SocialUserAdapter.ViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemSocialUserBinding.inflate(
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
        private val binding: ItemSocialUserBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(user: SocialUser) {
            val context = binding.root.context
            val name = user.displayName.ifBlank { user.handle }
            binding.avatarInitial.text = name.firstOrNull()?.uppercaseChar()?.toString().orEmpty()
            binding.displayName.text = name
            binding.handleText.text = context.getString(
                R.string.social_user_meta,
                user.handle,
                formatLikeCount(context, user.followersCount.toLong()),
            )
            binding.followButton.isVisible = !user.isSelf
            binding.followButton.setText(
                if (user.isFollowing) R.string.following_action else R.string.follow_action,
            )
            binding.followButton.setTextColor(
                ContextCompat.getColor(
                    context,
                    if (user.isFollowing) R.color.vdl_on_surface_variant else R.color.vdl_on_primary_container,
                ),
            )
            binding.followButton.setOnClickListener {
                onToggleFollow(user, !user.isFollowing)
            }
            binding.root.setOnClickListener { onOpenProfile(user) }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<SocialUser>() {
        override fun areItemsTheSame(oldItem: SocialUser, newItem: SocialUser): Boolean =
            oldItem.uid == newItem.uid

        override fun areContentsTheSame(oldItem: SocialUser, newItem: SocialUser): Boolean =
            oldItem == newItem
    }
}

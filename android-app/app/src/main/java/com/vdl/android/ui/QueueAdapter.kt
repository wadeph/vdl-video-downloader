package com.vdl.android.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.vdl.android.R
import com.vdl.android.databinding.ItemQueueBinding
import com.vdl.android.download.QueuedDownload
import com.vdl.android.download.QueuedDownloadState

/** 下载页队列列表：等待/失败/中断的项；正在下载的项由状态卡展示。 */
class QueueAdapter(
    private val onRemove: (String) -> Unit,
    private val onRetry: (String) -> Unit,
) : ListAdapter<QueuedDownload, QueueAdapter.ViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder =
        ViewHolder(
            ItemQueueBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false,
            ),
        )

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(
        private val binding: ItemQueueBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: QueuedDownload) {
            val context = binding.root.context
            val displayTitle = item.title.takeIf { it.isNotBlank() } ?: item.url
            binding.queueItemTitle.text = displayTitle
            val meta = listOf(item.platform, item.url)
                .filter { it.isNotBlank() && it != displayTitle }
                .joinToString(" · ")
            binding.queueItemMeta.text = meta
            binding.queueItemMeta.isVisible = meta.isNotBlank()

            val stateText = when (item.state) {
                QueuedDownloadState.FAILED ->
                    item.error.ifBlank { context.getString(R.string.queue_state_failed) }

                QueuedDownloadState.INTERRUPTED ->
                    context.getString(R.string.queue_state_interrupted)

                else -> context.getString(R.string.queue_state_waiting)
            }
            val stateColor = if (item.state == QueuedDownloadState.FAILED) {
                R.color.vdl_error
            } else {
                R.color.vdl_on_surface_variant
            }
            binding.queueItemState.text = stateText
            binding.queueItemState.setTextColor(ContextCompat.getColor(context, stateColor))

            binding.queueRetry.isVisible = item.state == QueuedDownloadState.FAILED
            binding.queueRetry.setOnClickListener { onRetry(item.id) }

            binding.queueRemove.contentDescription = context.getString(R.string.queue_remove)
            binding.queueRemove.setOnClickListener { onRemove(item.id) }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<QueuedDownload>() {
        override fun areItemsTheSame(oldItem: QueuedDownload, newItem: QueuedDownload): Boolean =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: QueuedDownload, newItem: QueuedDownload): Boolean =
            oldItem == newItem
    }
}

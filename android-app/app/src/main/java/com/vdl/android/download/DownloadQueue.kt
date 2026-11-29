package com.vdl.android.download

import com.vdl.android.data.ParsedLink

/**
 * 下载队列的纯状态机，不依赖 Android，便于单元测试。
 * 列表顺序即添加顺序；同一时间最多一项为 ACTIVE（其余按 PENDING 顺序执行）。
 */
internal class DownloadQueue(initial: List<QueuedDownload> = emptyList()) {

    private val items = initial.toMutableList()

    fun snapshot(): List<QueuedDownload> = items.toList()

    /**
     * 进程被回收后的恢复：ACTIVE 项视为中断，并标记启动前需要查本机视频库。
     * 返回是否还有未完成（需要提示“继续队列”）的项。
     */
    fun restoreAfterProcessDeath(): Boolean {
        items.replaceAll { item ->
            if (item.state == QueuedDownloadState.ACTIVE) {
                item.copy(
                    state = QueuedDownloadState.INTERRUPTED,
                    checkLibraryBeforeStart = true,
                )
            } else {
                item
            }
        }
        return hasUnfinished()
    }

    /** 按添加顺序入队，返回实际加入的数量；重复项（按平台 + 视频 ID）会被跳过。 */
    fun add(links: List<ParsedLink>, autoShare: Boolean, now: Long): Int {
        if (links.isEmpty()) return 0
        val known = items.mapTo(mutableSetOf()) { it.key }
        var added = 0
        links.forEach { link ->
            val item = link.toQueuedDownload(autoShare, now)
            if (known.add(item.key)) {
                items += item
                added += 1
            }
        }
        return added
    }

    fun firstPending(): QueuedDownload? =
        items.firstOrNull { it.state == QueuedDownloadState.PENDING }

    fun markActive(id: String, title: String? = null): Boolean {
        val index = items.indexOfFirst { it.id == id }
        if (index < 0) return false
        val current = items[index]
        items[index] = current.copy(
            state = QueuedDownloadState.ACTIVE,
            title = title?.takeIf { it.isNotBlank() } ?: current.title,
            error = "",
            needsLogin = false,
        )
        return true
    }

    fun updateTitle(id: String, title: String): Boolean {
        if (title.isBlank()) return false
        val index = items.indexOfFirst { it.id == id }
        if (index < 0) return false
        val current = items[index]
        if (current.title == title) return false
        items[index] = current.copy(title = title)
        return true
    }

    fun markFailed(id: String, error: String, needsLogin: Boolean): Boolean {
        val index = items.indexOfFirst { it.id == id }
        if (index < 0) return false
        items[index] = items[index].copy(
            state = QueuedDownloadState.FAILED,
            error = error,
            needsLogin = needsLogin,
        )
        return true
    }

    /** 失败项重新排队：移到队尾，等待当前下载结束后再执行。 */
    fun retry(id: String): Boolean {
        val index = items.indexOfFirst {
            it.id == id && it.state == QueuedDownloadState.FAILED
        }
        if (index < 0) return false
        val item = items.removeAt(index).copy(
            state = QueuedDownloadState.PENDING,
            error = "",
            needsLogin = false,
            checkLibraryBeforeStart = false,
        )
        items += item
        return true
    }

    fun remove(id: String): Boolean {
        val index = items.indexOfFirst { it.id == id }
        if (index < 0) return false
        items.removeAt(index)
        return true
    }

    /** 用户点击“继续队列”后，把中断项变回等待项（仍保留启动前查库标记）。 */
    fun resumeInterrupted(): Boolean {
        var resumed = false
        items.replaceAll { item ->
            if (item.state == QueuedDownloadState.INTERRUPTED) {
                resumed = true
                item.copy(state = QueuedDownloadState.PENDING)
            } else {
                item
            }
        }
        return resumed
    }

    fun hasUnfinished(): Boolean = items.any {
        it.state == QueuedDownloadState.PENDING || it.state == QueuedDownloadState.INTERRUPTED
    }

    /** 正在下载的项由状态卡展示，不在队列列表中重复出现。 */
    fun uiItems(): List<QueuedDownload> =
        items.filter { it.state != QueuedDownloadState.ACTIVE }

    fun existingKeys(): Set<String> = items.mapTo(mutableSetOf()) { it.key }
}

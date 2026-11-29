package com.vdl.android.data

import java.util.Locale

enum class LibrarySort {
    NEWEST,
    OLDEST,
    TITLE,
}

/** 视频库排序（纯函数，便于单元测试）；最新下载为默认。 */
object LibrarySorting {

    fun sort(entries: List<LibraryEntry>, sort: LibrarySort): List<LibraryEntry> = when (sort) {
        LibrarySort.NEWEST -> entries.sortedWith(
            compareByDescending<LibraryEntry> { it.timestamp }
                .thenBy { it.title.lowercase(Locale.ROOT) },
        )

        LibrarySort.OLDEST -> entries.sortedWith(
            compareBy<LibraryEntry> { it.timestamp }
                .thenBy { it.title.lowercase(Locale.ROOT) },
        )

        LibrarySort.TITLE -> entries.sortedWith(
            compareBy<LibraryEntry> { it.title.lowercase(Locale.ROOT) }
                .thenByDescending { it.timestamp },
        )
    }
}

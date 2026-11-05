package com.vdl.android.data

import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoLibraryTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val today = LocalDate.of(2026, 10, 28)

    private fun video(daysAgo: Long): VideoItem {
        val timestamp = today.minusDays(daysAgo)
            .atTime(12, 0)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
        return VideoItem(
            file = File("video-$daysAgo.mp4"),
            title = "video-$daysAgo",
            timestamp = timestamp,
            sizeBytes = 1_000,
        )
    }

    private fun videos(): List<VideoItem> = (0L..40L).map(::video)

    @Test
    fun titleStripsIdSuffix() {
        assertEquals(
            "Video by downey.ai",
            VideoItem.titleFromFileName("Video by downey.ai [Deu6ooFsVJL].mp4"),
        )
        assertEquals(
            "Me at the zoo",
            VideoItem.titleFromFileName("Me at the zoo [jNQXAC9IVRw].mp4"),
        )
        assertEquals("No ID", VideoItem.titleFromFileName("No ID.mp4"))
        assertEquals("A.B", VideoItem.titleFromFileName("A.B [abcDEF12345].mp4"))
    }

    @Test
    fun allFilterReturnsEverything() {
        val result = VideoFilter.filter(videos(), DateFilter.ALL, now = today, zone = zone)
        assertEquals(41, result.size)
    }

    @Test
    fun todayFilterReturnsOnlyToday() {
        val result = VideoFilter.filter(videos(), DateFilter.TODAY, now = today, zone = zone)
        assertEquals(listOf("video-0"), result.map { it.title })
    }

    @Test
    fun lastSevenDaysIncludesTodayAndSixPreviousDays() {
        val result = VideoFilter.filter(
            videos(),
            DateFilter.LAST_7_DAYS,
            now = today,
            zone = zone,
        )
        assertEquals((0L..6L).map { "video-$it" }, result.map { it.title })
    }

    @Test
    fun lastThirtyDaysIncludesTodayAndTwentyNinePreviousDays() {
        val result = VideoFilter.filter(
            videos(),
            DateFilter.LAST_30_DAYS,
            now = today,
            zone = zone,
        )
        assertEquals((0L..29L).map { "video-$it" }, result.map { it.title })
    }

    @Test
    fun specificDateFiltersExactlyOneDay() {
        val target = today.minusDays(3)
        val result = VideoFilter.filter(
            videos(),
            DateFilter.SPECIFIC,
            specificDate = target,
            now = today,
            zone = zone,
        )
        assertEquals(listOf("video-3"), result.map { it.title })
    }

    @Test
    fun futureDatesAreExcludedFromRelativeRanges() {
        val future = VideoItem(
            file = File("future.mp4"),
            title = "future",
            timestamp = today.plusDays(1).atTime(12, 0).atZone(zone).toInstant().toEpochMilli(),
            sizeBytes = 1,
        )
        val result = VideoFilter.filter(
            videos() + future,
            DateFilter.LAST_7_DAYS,
            now = today,
            zone = zone,
        )
        assertEquals(false, result.any { it.title == "future" })
    }

    @Test
    fun queryMatchesTitleOrCreatorIgnoringCase() {
        val items = listOf(
            VideoItem(File("sunset.mp4"), "Sunset drive", 0, 1, creator = "alice"),
            VideoItem(File("cat.mp4"), "Cat nap", 0, 1, creator = "bob"),
        )
        val byCreator = VideoFilter.filter(items, DateFilter.ALL, query = "ALI")
        assertEquals(listOf("Sunset drive"), byCreator.map { it.title })

        val byTitle = VideoFilter.filter(items, DateFilter.ALL, query = "nap")
        assertEquals(listOf("Cat nap"), byTitle.map { it.title })
    }

    @Test
    fun platformFilterKeepsOnlySelectedPlatform() {
        val items = listOf(
            VideoItem(File("yt.mp4"), "YouTube clip", 0, 1, platform = "YouTube"),
            VideoItem(File("ig.mp4"), "Instagram clip", 0, 1, platform = "Instagram"),
            VideoItem(File("x.mp4"), "X clip", 0, 1, platform = "X"),
        )
        val result = VideoFilter.filter(items, DateFilter.ALL, platform = "YouTube")
        assertEquals(listOf("YouTube clip"), result.map { it.title })
    }

    @Test
    fun genericVideoByTitleFallsBackToCreator() {
        assertEquals("downey.ai", VideoItem.creatorFromGenericTitle("Video by downey.ai"))
        assertEquals("", VideoItem.creatorFromGenericTitle("Me at the zoo"))
    }
}

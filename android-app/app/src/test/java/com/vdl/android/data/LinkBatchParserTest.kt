package com.vdl.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkBatchParserTest {

    @Test
    fun mixedValidAndUnsupportedLinksAreSeparated() {
        val parsed = LinkParser.parseBatch(
            """
            https://www.youtube.com/shorts/abcdefghijk
            https://www.tiktok.com/@user/video/123
            https://x.com/user/status/1234567890
            """.trimIndent(),
        )

        assertEquals(2, parsed.links.size)
        assertEquals(1, parsed.errors.size)
        assertEquals(LinkError.UNSUPPORTED_PLATFORM, parsed.errors.first())
        assertEquals(0, parsed.duplicates)
    }

    @Test
    fun duplicateLinksAreCountedByPlatformAndVideoId() {
        val parsed = LinkParser.parseBatch(
            "https://www.instagram.com/reel/ABC123/ " +
                "https://instagram.com/reel/ABC123/?igsh=xyz",
        )

        assertEquals(1, parsed.links.size)
        assertEquals(1, parsed.duplicates)
        assertTrue(parsed.errors.isEmpty())
    }

    @Test
    fun commaSeparatedLinksAreParsed() {
        val parsed = LinkParser.parseBatch(
            "https://youtu.be/abcdefghijk,https://x.com/user/status/987654321",
        )

        assertEquals(2, parsed.links.size)
        assertTrue(parsed.errors.isEmpty())
    }

    @Test
    fun proseAroundLinksIsIgnored() {
        val parsed = LinkParser.parseBatch(
            "看这个视频 https://www.youtube.com/shorts/abcdefghijk 很不错",
        )

        assertEquals(1, parsed.links.size)
        assertTrue(parsed.errors.isEmpty())
        assertEquals(0, parsed.duplicates)
    }

    @Test
    fun plainWordsAreNotReportedAsUnsupportedLinks() {
        val parsed = LinkParser.parseBatch("hello world 3.5 版本说明，没有链接")

        assertTrue(parsed.links.isEmpty())
        assertTrue(parsed.errors.isEmpty())
        assertTrue(parsed.duplicates == 0)
    }

    @Test
    fun batchPreviewCountsDuplicatesAlreadyInQueue() {
        val parsed = LinkParser.parseBatch(
            "https://www.youtube.com/shorts/abcdefghijk " +
                "https://www.instagram.com/reel/ABC123/",
        )
        val queued = setOf(parsed.links.first().queueKey())

        val preview = buildBatchPreview(parsed, queued)

        assertEquals(1, preview.links.size)
        assertEquals(1, preview.duplicates)
        assertEquals(0, preview.unsupported)
    }

    @Test
    fun singleValidLinkHasNoNoise() {
        val parsed = LinkParser.parseBatch("https://youtu.be/abcdefghijk")

        assertEquals(1, parsed.links.size)
        assertEquals(0, parsed.duplicates)
        assertTrue(parsed.errors.isEmpty())
        assertEquals(0, buildBatchPreview(parsed, emptySet()).duplicates)
    }
}

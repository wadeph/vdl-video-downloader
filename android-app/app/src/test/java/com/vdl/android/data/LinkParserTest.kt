package com.vdl.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkParserTest {

    private val youtubeId = "aqz-KE-bpKQ"
    private val instagramCode = "C1xYzAbCdEf"

    private fun valid(raw: String): ParsedLink {
        val result = LinkParser.parse(raw)
        assertTrue("应解析成功，实际为 $result", result is LinkResult.Valid)
        return (result as LinkResult.Valid).link
    }

    private fun invalid(raw: String): LinkError {
        val result = LinkParser.parse(raw)
        assertTrue("应解析失败，实际为 $result", result is LinkResult.Invalid)
        return (result as LinkResult.Invalid).error
    }

    @Test
    fun youtubeShortsIsNormalized() {
        val link = valid("https://www.youtube.com/shorts/$youtubeId?feature=share&t=3")
        assertEquals("https://www.youtube.com/shorts/$youtubeId", link.url)
        assertEquals(youtubeId, link.videoId)
        assertEquals(LinkKind.YOUTUBE_SHORT, link.kind)
    }

    @Test
    fun youtubeShortDomainIsAccepted() {
        val link = valid("https://youtu.be/$youtubeId")
        assertEquals("https://www.youtube.com/watch?v=$youtubeId", link.url)
    }

    @Test
    fun youtubeWatchUrlIsAccepted() {
        val link = valid("https://m.youtube.com/watch?v=$youtubeId&list=abc")
        assertEquals(youtubeId, link.videoId)
        assertEquals("https://www.youtube.com/watch?v=$youtubeId", link.url)
    }

    @Test
    fun schemeLessYoutubeUrlIsAccepted() {
        val link = valid("m.youtube.com/shorts/$youtubeId")
        assertEquals("https://www.youtube.com/shorts/$youtubeId", link.url)
    }

    @Test
    fun invalidYoutubeIdIsRejected() {
        assertEquals(LinkError.YOUTUBE_ID_INVALID, invalid("https://www.youtube.com/shorts/abc"))
    }

    @Test
    fun youtubeChannelIsRejected() {
        assertEquals(
            LinkError.YOUTUBE_ID_MISSING,
            invalid("https://www.youtube.com/@somechannel"),
        )
    }

    @Test
    fun instagramReelIsNormalized() {
        val link = valid("https://www.instagram.com/reel/$instagramCode/?igsh=abc")
        assertEquals("https://www.instagram.com/reel/$instagramCode/", link.url)
        assertEquals(LinkKind.INSTAGRAM_REEL, link.kind)
        assertEquals(instagramCode, link.videoId)
    }

    @Test
    fun instagramReelsPluralIsNormalized() {
        val link = valid("instagram.com/reels/$instagramCode")
        assertEquals("https://www.instagram.com/reel/$instagramCode/", link.url)
    }

    @Test
    fun instagramPostIsAccepted() {
        val link = valid("https://www.instagram.com/p/$instagramCode/")
        assertEquals(LinkKind.INSTAGRAM_POST, link.kind)
    }

    @Test
    fun instagramShareLinkIsRejectedWithHint() {
        assertEquals(
            LinkError.INSTAGRAM_SHARE_LINK,
            invalid("https://www.instagram.com/share/reel/BAH123abc/"),
        )
    }

    @Test
    fun instagramStoriesAndAudioAreRejected() {
        assertEquals(
            LinkError.INSTAGRAM_STORIES,
            invalid("https://www.instagram.com/stories/user/123/"),
        )
        assertEquals(
            LinkError.INSTAGRAM_NOT_SINGLE_VIDEO,
            invalid("https://www.instagram.com/reels/audio/123456789/"),
        )
    }

    @Test
    fun unsupportedPlatformIsRejected() {
        assertEquals(
            LinkError.UNSUPPORTED_PLATFORM,
            invalid("https://vimeo.com/123456"),
        )
    }

    @Test
    fun xStatusIsNormalized() {
        val link = valid("https://x.com/NASA/status/1234567890123456789?s=20")
        assertEquals("https://x.com/NASA/status/1234567890123456789", link.url)
        assertEquals("1234567890123456789", link.videoId)
        assertEquals(LinkKind.X_VIDEO, link.kind)
    }

    @Test
    fun twitterStatusIsNormalizedToX() {
        val link = valid("https://twitter.com/NASA/status/1234567890123456789")
        assertEquals("https://x.com/NASA/status/1234567890123456789", link.url)
    }

    @Test
    fun mobileXWebStatusIsAccepted() {
        val link = valid("https://mobile.x.com/i/web/status/1234567890123456789")
        assertEquals("https://x.com/i/web/status/1234567890123456789", link.url)
    }

    @Test
    fun xShortLinkIsRejectedWithHint() {
        assertEquals(LinkError.SHORT_LINK, invalid("https://t.co/AbCdEf123"))
    }

    @Test
    fun xProfileAndInvalidIdAreRejected() {
        assertEquals(LinkError.X_UNRECOGNIZED, invalid("https://x.com/NASA"))
        assertEquals(
            LinkError.X_STATUS_ID_INVALID,
            invalid("https://x.com/NASA/status/abc"),
        )
    }

    @Test
    fun whitespaceAndBlankAreRejected() {
        assertEquals(LinkError.EMPTY_INPUT, invalid(""))
        assertEquals(
            LinkError.MULTIPLE_LINKS,
            invalid("https://youtu.be/$youtubeId https://youtu.be/$youtubeId"),
        )
    }

    private fun extracted(raw: String): ParsedLink {
        val result = LinkParser.extractShared(raw)
        assertTrue("应提取成功，实际为 $result", result is LinkResult.Valid)
        return (result as LinkResult.Valid).link
    }

    private fun extractError(raw: String): LinkError {
        val result = LinkParser.extractShared(raw)
        assertTrue("应提取失败，实际为 $result", result is LinkResult.Invalid)
        return (result as LinkResult.Invalid).error
    }

    @Test
    fun sharedInstagramCaptionExtractsReel() {
        val link = extracted(
            "Check out this reel 😍 https://www.instagram.com/reel/$instagramCode/?igsh=abc " +
                "Follow me for more!",
        )
        assertEquals("https://www.instagram.com/reel/$instagramCode/", link.url)
    }

    @Test
    fun sharedYoutubeCaptionExtractsShort() {
        val link = extracted(
            "This is wild https://youtube.com/shorts/$youtubeId?si=shareText and more",
        )
        assertEquals("https://www.youtube.com/shorts/$youtubeId", link.url)
    }

    @Test
    fun sharedXCaptionExtractsStatus() {
        val link = extracted(
            "Look at this https://x.com/NASA/status/1234567890123456789?s=20，太酷了",
        )
        assertEquals("https://x.com/NASA/status/1234567890123456789", link.url)
    }

    @Test
    fun sharedTextPicksFirstSupportedLink() {
        val link = extracted(
            "https://example.com/a https://www.instagram.com/reel/$instagramCode/ " +
                "https://youtu.be/$youtubeId",
        )
        assertEquals("https://www.instagram.com/reel/$instagramCode/", link.url)
    }

    @Test
    fun sharedTextWithoutSupportedLinkIsRejected() {
        assertEquals(LinkError.NO_SHARED_LINK, extractError("hello world, no links here"))
    }

    @Test
    fun sharedShortLinkKeepsSpecificHint() {
        assertEquals(LinkError.SHORT_LINK, extractError("https://t.co/AbCdEf123"))
    }

    @Test
    fun sharedTrailingBracketIsTrimmed() {
        val link = extracted("(https://www.instagram.com/reel/$instagramCode/)")
        assertEquals("https://www.instagram.com/reel/$instagramCode/", link.url)
    }
}

"""链接解析与平台识别的单元测试（无需联网、无需 yt-dlp）。"""

import unittest
from unittest.mock import patch

from vdl.errors import InvalidLinkError, UnsupportedPlatformError
from vdl.links import parse_arguments, parse_link

YOUTUBE_ID = "aqz-KE-bpKQ"
INSTAGRAM_CODE = "C1xYzAbCdEf"


class YouTubeLinkTests(unittest.TestCase):
    def test_shorts_url_is_normalized(self):
        link = parse_link(f"https://www.youtube.com/shorts/{YOUTUBE_ID}?feature=share")
        self.assertEqual(link.platform.name, "youtube")
        self.assertEqual(link.label, "YouTube Shorts")
        self.assertEqual(link.url, f"https://www.youtube.com/shorts/{YOUTUBE_ID}")
        self.assertEqual(link.video_id, YOUTUBE_ID)

    def test_short_share_url_is_accepted(self):
        link = parse_link(f"https://youtu.be/{YOUTUBE_ID}")
        self.assertEqual(link.url, f"https://www.youtube.com/watch?v={YOUTUBE_ID}")

    def test_watch_url_is_accepted(self):
        link = parse_link(
            f"https://www.youtube.com/watch?v={YOUTUBE_ID}&t=10s"
        )
        self.assertEqual(link.video_id, YOUTUBE_ID)
        self.assertEqual(link.label, "YouTube 视频")

    def test_mobile_and_scheme_less_urls(self):
        link = parse_link(f"m.youtube.com/shorts/{YOUTUBE_ID}")
        self.assertEqual(link.url, f"https://www.youtube.com/shorts/{YOUTUBE_ID}")

    def test_channel_url_is_rejected(self):
        with self.assertRaises(InvalidLinkError):
            parse_link("https://www.youtube.com/@somechannel")

    def test_invalid_video_id_is_rejected(self):
        with self.assertRaises(InvalidLinkError):
            parse_link("https://www.youtube.com/shorts/abc")


class InstagramLinkTests(unittest.TestCase):
    def test_reel_url_is_normalized(self):
        link = parse_link(
            f"https://www.instagram.com/reel/{INSTAGRAM_CODE}/?igsh=abc"
        )
        self.assertEqual(link.platform.name, "instagram")
        self.assertEqual(link.label, "Instagram Reel")
        self.assertEqual(
            link.url, f"https://www.instagram.com/reel/{INSTAGRAM_CODE}/"
        )

    def test_reels_plural_is_normalized(self):
        link = parse_link(f"instagram.com/reels/{INSTAGRAM_CODE}")
        self.assertEqual(
            link.url, f"https://www.instagram.com/reel/{INSTAGRAM_CODE}/"
        )

    def test_post_url_is_accepted(self):
        link = parse_link(f"https://www.instagram.com/p/{INSTAGRAM_CODE}/")
        self.assertEqual(link.label, "Instagram 帖子")

    def test_share_url_needs_resolution(self):
        link = parse_link("https://www.instagram.com/share/reel/BAH123abc/")
        self.assertTrue(link.needs_resolve)
        self.assertEqual(link.label, "Instagram 分享链接")

    def test_stories_and_profile_are_rejected(self):
        for url in (
            "https://www.instagram.com/stories/someone/123456/",
            "https://www.instagram.com/someuser/",
            "https://www.instagram.com/reels/audio/123456789/",
        ):
            with self.subTest(url=url), self.assertRaises(InvalidLinkError):
                parse_link(url)

    def test_short_domain_is_supported(self):
        link = parse_link(f"https://instagr.am/reel/{INSTAGRAM_CODE}/")
        self.assertEqual(link.platform.name, "instagram")

    def test_share_redirect_must_stay_on_instagram(self):
        link = parse_link("https://www.instagram.com/share/reel/BAH123abc/")
        with patch("vdl.platforms._follow_redirects", return_value=f"https://example.com/reel/{INSTAGRAM_CODE}/"):
            with self.assertRaises(InvalidLinkError):
                link.platform.prepare(link)

    def test_invalid_redirect_url_is_reported_as_a_link_error(self):
        link = parse_link("https://www.instagram.com/share/reel/BAH123abc/")
        with patch("vdl.platforms._follow_redirects", return_value="https://[invalid/reel/12345/"):
            with self.assertRaises(InvalidLinkError):
                link.platform.prepare(link)

    def test_share_redirect_to_an_instagram_video_is_normalized(self):
        link = parse_link("https://www.instagram.com/share/reel/BAH123abc/")
        with patch("vdl.platforms._follow_redirects", return_value=f"https://www.instagram.com/reel/{INSTAGRAM_CODE}/?igsh=abc"):
            result = link.platform.prepare(link)
        self.assertFalse(result.needs_resolve)
        self.assertEqual(f"https://www.instagram.com/reel/{INSTAGRAM_CODE}/", result.url)


class ArgumentParsingTests(unittest.TestCase):

    def test_malformed_hosts_are_reported_without_aborting_other_links(self):
        malformed = [
            f"https://[youtube.com/shorts/{YOUTUBE_ID}",
            f"https://[not-an-ip]/shorts/{YOUTUBE_ID}",
            f"https://www.youtube.com\uff0f@evil.example/shorts/{YOUTUBE_ID}",
        ]
        report = parse_arguments(malformed + [f"https://youtu.be/{YOUTUBE_ID}"])
        self.assertEqual(3, len(report.errors))
        self.assertEqual([YOUTUBE_ID], [link.video_id for link in report.links])

    def test_multiple_links_in_one_argument(self):
        report = parse_arguments(
            [
                f"https://youtu.be/{YOUTUBE_ID}, "
                f"https://www.instagram.com/reel/{INSTAGRAM_CODE}/ "
                f"https://www.youtube.com/shorts/{YOUTUBE_ID}"
            ]
        )
        self.assertEqual(len(report.links), 2)
        self.assertEqual(report.duplicates, 1)
        self.assertEqual(report.errors, [])

    def test_invalid_and_unsupported_links_are_reported(self):
        report = parse_arguments(
            [
                "not-a-link",
                "https://vimeo.com/123456",
            ]
        )
        self.assertEqual(report.links, [])
        self.assertEqual(len(report.errors), 2)
        self.assertIn("不支持", report.errors[1][1])

    def test_unsupported_platform_error_type(self):
        with self.assertRaises(UnsupportedPlatformError):
            parse_link("https://vimeo.com/123456")


if __name__ == "__main__":
    unittest.main()

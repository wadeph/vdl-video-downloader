"""Downloader result handling tests. Network extraction is mocked; files are real."""

import io
import os
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from vdl.downloader import VideoDownloader, _locate_file
from vdl.errors import DownloadFailedError
from vdl.links import parse_link


VIDEO_ID = "aqz-KE-bpKQ"


class DownloadResultTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name).resolve()
        self.output = self.root / "downloads"
        self.output.mkdir()
        self.link = parse_link(f"https://youtu.be/{VIDEO_ID}")

    def media(self, name, directory=None, content=b"video-bytes"):
        target = (directory or self.output) / name
        target.write_bytes(content)
        return target

    def downloader(self, output=None):
        return VideoDownloader(output or self.output, show_progress=False, stream=io.StringIO())

    def test_missing_output_is_failure_instead_of_false_success(self):
        with patch("vdl.downloader.yt_dlp.YoutubeDL") as ydl:
            ydl.return_value.__enter__.return_value.extract_info.return_value = {"title": "Missing video"}
            with self.assertRaises(DownloadFailedError):
                self.downloader().download(self.link)

    def test_missing_extractor_result_does_not_claim_an_old_file(self):
        self.media(f"Old video [{VIDEO_ID}].mp4")
        with patch("vdl.downloader.yt_dlp.YoutubeDL") as ydl:
            ydl.return_value.__enter__.return_value.extract_info.return_value = None
            with self.assertRaises(DownloadFailedError):
                self.downloader().download(self.link)

    def test_final_postprocessing_path_wins_over_intermediate_metadata(self):
        info_path = self.media(f"Source [{VIDEO_ID}].webm")
        final_path = self.output / f"Source [{VIDEO_ID}].mp4"

        with patch("vdl.downloader.yt_dlp.YoutubeDL") as ydl:
            def extract(_url, download):
                final_path.write_bytes(b"merged-video")
                ydl.call_args.args[0]["post_hooks"][0](str(final_path))
                return {"filepath": str(info_path), "title": "Source"}

            ydl.return_value.__enter__.return_value.extract_info.side_effect = extract
            result = self.downloader().download(self.link)

        self.assertEqual(final_path, result.filepath)
        self.assertEqual("ok", result.status)

    def test_partial_format_files_are_not_reported_as_finished_videos(self):
        component = self.media(f"Clip [{VIDEO_ID}].f137-drc.mp4")
        self.assertIsNone(_locate_file({"filepath": str(component)}, str(component), self.output, VIDEO_ID))

    def test_id_in_title_or_longer_id_does_not_match_another_video(self):
        self.media(f"Video mentioning {VIDEO_ID} [another-id].mp4")
        self.media(f"Other video [{VIDEO_ID}-extra].mp4")
        self.assertIsNone(_locate_file({}, "", self.output, VIDEO_ID))

    def test_fallback_uses_the_exact_output_template_id(self):
        target = self.media(f"Correct clip [{VIDEO_ID}].mp4")
        self.assertEqual(target, _locate_file({}, "", self.output, VIDEO_ID))

    def test_output_outside_destination_and_nonvideo_artifacts_are_rejected(self):
        outside = self.media("outside.mp4", directory=self.root)
        thumbnail = self.media(f"Clip [{VIDEO_ID}].jpg")
        empty = self.media(f"Clip [{VIDEO_ID}].mp4", content=b"")
        for target in (outside, thumbnail, empty):
            with self.subTest(target=target):
                self.assertIsNone(_locate_file({"filepath": str(target)}, "", self.output, VIDEO_ID))

    def test_basename_is_resolved_within_the_output_directory(self):
        target = self.media(f"Clip [{VIDEO_ID}].mp4")
        self.assertEqual(target, _locate_file({"filepath": target.name}, "", self.output, VIDEO_ID))

    def test_existing_file_is_skipped_for_relative_destination_paths(self):
        target = self.media(f"Clip [{VIDEO_ID}].mp4")
        original = Path.cwd()
        try:
            os.chdir(self.root)
            with patch("vdl.downloader.yt_dlp.YoutubeDL") as ydl:
                ydl.return_value.__enter__.return_value.extract_info.return_value = {
                    "filepath": str(Path("downloads") / target.name), "title": "Clip",
                }
                result = self.downloader(Path("downloads")).download(self.link)
        finally:
            os.chdir(original)
        self.assertEqual("skipped", result.status)
        self.assertEqual(target, result.filepath)

    def test_unreadable_fallback_directory_does_not_leak_os_error(self):
        with patch.object(Path, "iterdir", side_effect=PermissionError("not readable")):
            self.assertIsNone(_locate_file({}, "", self.output, VIDEO_ID))


if __name__ == "__main__":
    unittest.main()

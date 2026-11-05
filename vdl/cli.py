"""命令行入口：解析参数、调度下载并汇总结果。"""

from __future__ import annotations

import argparse
import os
import shutil
import sys
import time
from pathlib import Path
from typing import List, Optional, Sequence, Tuple

from . import __version__
from .downloader import (
    SUPPORTED_BROWSERS,
    DownloadResult,
    VideoDownloader,
    format_bytes,
)
from .errors import VdlError
from .links import parse_arguments

DEFAULT_DIR_NAME = "downloads"


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="vdl",
        description="下载 Instagram Reel/帖子和 YouTube Shorts 视频。",
        formatter_class=argparse.RawDescriptionHelpFormatter,
        epilog="""示例：
  python main.py https://www.youtube.com/shorts/VIDEO_ID
  python main.py https://www.instagram.com/reel/CODE/ -o D:\\Videos
  python main.py "链接1 链接2" --cookies-from-browser chrome
  python -m vdl 链接1 链接2 --no-progress

环境变量：
  VDL_OUTPUT_DIR  未指定 -o 时的默认保存目录（默认 ./downloads）
""",
    )
    parser.add_argument(
        "links",
        nargs="+",
        metavar="链接",
        help="一个或多个视频链接，可用空格、逗号或换行分隔",
    )
    parser.add_argument(
        "-o",
        "--output-dir",
        metavar="目录",
        help="保存目录；默认 ./downloads 或环境变量 VDL_OUTPUT_DIR",
    )
    parser.add_argument(
        "--cookies-from-browser",
        metavar="浏览器",
        choices=SUPPORTED_BROWSERS,
        help="从本机浏览器读取 Cookie，用于需要登录的内容",
    )
    parser.add_argument(
        "--cookies",
        metavar="文件",
        help="使用 Netscape 格式的 cookies.txt 文件",
    )
    parser.add_argument(
        "--no-progress",
        action="store_true",
        help="不显示实时下载进度",
    )
    parser.add_argument(
        "-v",
        "--verbose",
        action="store_true",
        help="输出 yt-dlp 的详细日志，便于排查问题",
    )
    parser.add_argument(
        "--version",
        action="version",
        version=f"%(prog)s {__version__}",
    )
    return parser


def _print_result(result: DownloadResult) -> None:
    if result.status == "skipped":
        target = result.filepath or result.title or "(未知文件)"
        print(f"      已存在，跳过：{target}")
        return

    target = str(result.filepath) if result.filepath else (result.title or "(文件已保存)")
    size_text = ""
    if result.filepath is not None:
        try:
            size_text = f"（{format_bytes(result.filepath.stat().st_size)}，{result.elapsed:.1f}s）"
        except OSError:
            size_text = f"（{result.elapsed:.1f}s）"
    print(f"      完成：{target}{size_text}")


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)

    report = parse_arguments(args.links)
    if report.duplicates:
        print(f"提示：已忽略 {report.duplicates} 个重复链接。")
    if report.errors:
        print(f"发现 {len(report.errors)} 个无效链接：")
        for token, message in report.errors:
            print(f"  - {token}")
            print(f"    原因：{message}")

    if not report.links:
        print("没有可下载的有效链接。")
        return 2

    raw_output = args.output_dir or os.environ.get("VDL_OUTPUT_DIR") or DEFAULT_DIR_NAME
    output_dir = Path(raw_output).expanduser()
    try:
        output_dir.mkdir(parents=True, exist_ok=True)
    except OSError as exc:
        print(f"无法使用保存目录 {output_dir}：{exc}", file=sys.stderr)
        return 2
    output_dir = output_dir.resolve()

    cookie_file: Optional[Path] = None
    if args.cookies:
        cookie_file = Path(args.cookies).expanduser()
        if not cookie_file.is_file():
            print(f"Cookie 文件不存在：{cookie_file}", file=sys.stderr)
            return 2

    print(f"保存目录：{output_dir}")
    print(f"待处理：{len(report.links)} 个链接")
    if shutil.which("ffmpeg") is None:
        print("提示：未检测到 ffmpeg，高画质音视频合并可能失败。")

    downloader = VideoDownloader(
        output_dir=output_dir,
        cookies_from_browser=args.cookies_from_browser,
        cookie_file=cookie_file,
        show_progress=not args.no_progress,
        verbose=args.verbose,
    )

    results: List[DownloadResult] = []
    failures: List[Tuple[str, str, str]] = []
    total = len(report.links)
    started_at = time.monotonic()
    interrupted = False

    try:
        for index, link in enumerate(report.links, start=1):
            print(f"\n[{index}/{total}] {link.label}")
            print(f"      链接：{link.url}")
            current = link
            try:
                current = link.platform.prepare(link)
                if current.url != link.url:
                    print(f"      已解析：{current.url}")
                result = downloader.download(current)
            except VdlError as exc:
                failures.append((current.url, str(exc), exc.detail))
                print(f"      失败：{exc}")
                if args.verbose and exc.detail:
                    print(f"      详情：{exc.detail}")
                continue
            results.append(result)
            _print_result(result)
    except KeyboardInterrupt:
        interrupted = True
        print("\n已中断。", file=sys.stderr)

    downloaded = sum(1 for result in results if result.status == "ok")
    skipped = len(results) - downloaded
    elapsed = time.monotonic() - started_at

    print("\n" + "-" * 50)
    suffix = "（已中断）" if interrupted else ""
    print(
        f"结果：成功 {downloaded} · 已存在 {skipped} · 失败 {len(failures)}{suffix}"
    )
    print(f"保存目录：{output_dir}")
    if failures:
        print("失败明细：")
        for url, message, _detail in failures:
            print(f"  - {url}")
            print(f"    {message}")
    if report.errors:
        print(f"另有 {len(report.errors)} 个无效链接未处理。")
    print(f"总耗时：{elapsed:.1f}s")
    print("-" * 50)

    if interrupted:
        return 130
    if failures or report.errors:
        return 1
    return 0

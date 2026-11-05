#!/usr/bin/env python3
"""从本机浏览器导出 Instagram / YouTube / X 的 Cookie 为 Netscape cookies.txt。

用法：
    python export_cookies.py --browser chrome -o cookies.txt

脚本只导出与上述平台相关的 Cookie，不会上传任何数据。
Chrome/Edge 正在运行时可能锁住 Cookie 数据库，请先退出浏览器。
"""

from __future__ import annotations

import argparse
import os
import sys
from pathlib import Path

from yt_dlp.cookies import YoutubeDLCookieJar, extract_cookies_from_browser

ALLOWED_DOMAINS = (
    "instagram.com",
    "youtube.com",
    "google.com",
    "x.com",
    "twitter.com",
)


def is_allowed_domain(domain: str) -> bool:
    domain = domain.lower().lstrip(".")
    return any(domain == item or domain.endswith("." + item) for item in ALLOWED_DOMAINS)


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="导出浏览器中 Instagram / YouTube / X 的登录 Cookie",
    )
    parser.add_argument(
        "--browser",
        default="chrome",
        choices=(
            "chrome", "edge", "firefox", "brave", "chromium",
            "opera", "vivaldi", "safari",
        ),
        help="Cookie 来源浏览器，默认 chrome",
    )
    parser.add_argument(
        "--profile",
        default=None,
        help="浏览器配置目录名，例如 Default / Profile 1（可选）",
    )
    parser.add_argument(
        "-o",
        "--output",
        default="cookies.txt",
        help="输出文件，默认 cookies.txt",
    )
    return parser


def main() -> int:
    args = build_parser().parse_args()
    output = Path(args.output).expanduser().resolve()

    print(f"正在从 {args.browser} 读取 Cookie；如果失败，请先完全退出浏览器。")
    try:
        source = extract_cookies_from_browser(args.browser, args.profile)
    except Exception as exc:
        print(f"读取浏览器 Cookie 失败：{exc}", file=sys.stderr)
        print("请先退出浏览器后重试，或改用 --browser edge / firefox。", file=sys.stderr)
        return 1

    exported = YoutubeDLCookieJar()
    for cookie in source:
        if is_allowed_domain(cookie.domain):
            exported.set_cookie(cookie)

    if not len(exported):
        print(
            "没有找到 Instagram / YouTube / X 的 Cookie。"
            "请先在浏览器登录对应网站，再关闭浏览器重试。",
            file=sys.stderr,
        )
        return 1

    exported.save(str(output), ignore_discard=True, ignore_expires=True)
    try:
        os.chmod(output, 0o600)
    except OSError:
        pass

    print(f"已导出 {len(exported)} 条 Cookie 到：{output}")
    print("cookies.txt 等同于登录凭证，请勿分享；用完后可删除。")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

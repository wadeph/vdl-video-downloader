#!/usr/bin/env python3
"""把 Chrome DevTools 的 Cookie 请求头或 Copy as cURL 文本转成 Netscape cookies.txt。

适用于 Chrome 127+ 出现 DPAPI/App-Bound Encryption 解密失败的情况：
不需要扩展，也不需要读取 Chrome 的 Cookie 数据库。

用法：
    python cookies_from_header.py curl.txt -o cookies.txt
    python cookies_from_header.py cookie_header.txt -o cookies.txt

默认按 youtube.com 生成；Instagram 用 --domain instagram.com，X 用 --domain x.com。
"""

from __future__ import annotations

import argparse
import os
import re
import sys
from pathlib import Path

SESSION_COOKIES = {
    "youtube.com": {"SID", "__Secure-1PSID", "__Secure-3PSID", "LOGIN_INFO"},
    "instagram.com": {"sessionid"},
    "x.com": {"auth_token"},
    "twitter.com": {"auth_token"},
}


def extract_cookie_header(text: str) -> str | None:
    text = re.sub(r"\\\r?\n", " ", text).strip()

    # Chrome "Copy as cURL" 的 -H 'cookie: ...' / --header "..."
    match = re.search(
        r"""(?:-H|--header)\s+(['"])cookie:\s*(.*?)\1""",
        text,
        re.IGNORECASE | re.DOTALL,
    )
    if match:
        return match.group(2)

    # cURL -b / --cookie
    match = re.search(
        r"""(?:-b|--cookie)\s+(['"])(.*?)\1""",
        text,
        re.IGNORECASE | re.DOTALL,
    )
    if match:
        return match.group(2)

    # 只复制了 "cookie: ..." 这一行
    match = re.search(r"(?im)^\s*cookie:\s*(.+)$", text)
    if match:
        return match.group(1).strip()

    # 直接复制的 Cookie 值（没有 cookie: 前缀）
    if "=" in text and "\n" not in text:
        return text.strip().strip("'\"")

    return None


def parse_cookies(header: str) -> dict[str, str]:
    cookies: dict[str, str] = {}
    for part in header.split(";"):
        part = part.strip()
        if not part or "=" not in part:
            continue
        name, value = part.split("=", 1)
        name = name.strip()
        value = value.strip()
        if not name:
            continue
        if any(ch in value for ch in "\t\r\n"):
            continue
        cookies[name] = value
    return cookies


def main() -> int:
    parser = argparse.ArgumentParser(
        description="把 DevTools Cookie 头 / cURL 转为 cookies.txt",
    )
    parser.add_argument("input", nargs="?", help="包含 cURL 或 Cookie 头的文本文件；省略则从标准输入读取")
    parser.add_argument(
        "--domain",
        default="youtube.com",
        help="Cookie 域名，默认 youtube.com；可选 instagram.com / x.com",
    )
    parser.add_argument("-o", "--output", default="cookies.txt", help="输出文件")
    args = parser.parse_args()

    try:
        text = (
            Path(args.input).read_text(encoding="utf-8")
            if args.input
            else sys.stdin.read()
        )
    except OSError as exc:
        print(f"读取输入失败：{exc}", file=sys.stderr)
        return 1

    header = extract_cookie_header(text)
    if not header:
        print(
            "没有找到 Cookie 头。请复制 DevTools 的 Cookie 请求头，"
            "或对 youtube.com 请求使用 Copy as cURL (bash)。",
            file=sys.stderr,
        )
        return 1

    cookies = parse_cookies(header)
    if not cookies:
        print("Cookie 头中没有解析到有效的 name=value。", file=sys.stderr)
        return 1

    domain = args.domain.lower().strip().lstrip(".")
    required = SESSION_COOKIES.get(domain)
    if required and not any(name in cookies for name in required):
        print(
            f"没有检测到 {domain} 的登录 Cookie（应有 {', '.join(sorted(required))} 之一）。",
            file=sys.stderr,
        )
        print("请确认浏览器已登录，并从对应网站的请求头复制 Cookie。", file=sys.stderr)
        return 2

    lines = ["# Netscape HTTP Cookie File"]
    for name, value in cookies.items():
        lines.append(f".{domain}\tTRUE\t/\tTRUE\t2147483647\t{name}\t{value}")

    output = Path(args.output).expanduser().resolve()
    output.write_text("\n".join(lines) + "\n", encoding="utf-8")
    try:
        os.chmod(output, 0o600)
    except OSError:
        pass

    print(f"已写入 {len(cookies)} 条 Cookie 到：{output}")
    print("包含的 Cookie 名：" + ", ".join(cookies.keys()))
    print("cookies.txt 等同于登录凭证，请勿分享；导入 App 后可删除。")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

"""把命令行参数整理成可下载的链接列表。"""

from __future__ import annotations

import re
from dataclasses import dataclass, field
from typing import List, Sequence, Tuple
from urllib.parse import urlparse

from .errors import InvalidLinkError
from .platforms import VideoLink, detect_platform

_SEPARATORS = re.compile(r"[\s,;，；]+")
_SCHEME_RE = re.compile(r"^[a-zA-Z][a-zA-Z0-9+.-]*://")
_TRAILING_PUNCTUATION = ".,;，。；、"


@dataclass
class ParseReport:
    """一次参数解析的完整结果。"""

    links: List[VideoLink] = field(default_factory=list)
    errors: List[Tuple[str, str]] = field(default_factory=list)
    duplicates: int = 0


def split_arguments(args: Sequence[str]) -> List[str]:
    """把多个参数以及参数内的空格/逗号分隔符拆成独立链接。"""
    tokens: List[str] = []
    for arg in args:
        for token in _SEPARATORS.split(arg):
            token = _clean_token(token)
            if token:
                tokens.append(token)
    return tokens


def _clean_token(token: str) -> str:
    token = token.strip().strip("<>\"'")
    return token.rstrip(_TRAILING_PUNCTUATION)


def normalize_url(token: str) -> str:
    """补全协议并做基础校验。"""
    candidate = token
    if not _SCHEME_RE.match(candidate):
        if candidate.startswith("//"):
            candidate = "https:" + candidate
        else:
            candidate = "https://" + candidate.lstrip("/")

    try:
        parsed = urlparse(candidate)
        host = parsed.hostname or ""
    except ValueError as exc:
        # Malformed IPv6 brackets and invalid Unicode hostnames can make
        # urlparse raise before normal validation. Keep other input links usable.
        raise InvalidLinkError("链接格式不正确，请提供完整的 http(s) 链接。") from exc
    if parsed.scheme not in {"http", "https"} or not parsed.netloc:
        raise InvalidLinkError("链接格式不正确，请提供完整的 http(s) 链接。")
    if "." not in host and host != "localhost":
        raise InvalidLinkError("链接格式不正确，请提供完整的 http(s) 链接。")
    return candidate


def parse_link(token: str) -> VideoLink:
    """解析单个链接，返回平台信息与规范化下载地址。"""
    parsed = urlparse(normalize_url(token))
    platform = detect_platform(parsed)
    return platform.parse(parsed, token)


def parse_arguments(args: Sequence[str]) -> ParseReport:
    """解析全部参数，保留顺序并自动去重。"""
    report = ParseReport()
    seen = set()

    for token in split_arguments(args):
        try:
            link = parse_link(token)
        except InvalidLinkError as exc:
            report.errors.append((token, str(exc)))
            continue
        # 同一视频可能有多种链接形式（如 youtu.be 与 /shorts/），按视频 ID 去重。
        key = (link.platform.name, link.video_id or link.url)
        if key in seen:
            report.duplicates += 1
            continue
        seen.add(key)
        report.links.append(link)

    return report

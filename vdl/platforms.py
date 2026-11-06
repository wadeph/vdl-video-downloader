"""平台适配层：识别链接、提取视频 ID、生成规范化下载地址。

新增平台时，只需继承 ``Platform`` 并加入 ``PLATFORMS`` 列表，
下载器与命令行无需改动。
"""

from __future__ import annotations

import re
import urllib.error
import urllib.request
from abc import ABC, abstractmethod
from dataclasses import dataclass
from typing import Tuple
from urllib.parse import ParseResult, parse_qs, urlparse

from .errors import InvalidLinkError, UnsupportedPlatformError

_YOUTUBE_ID_RE = re.compile(r"^[A-Za-z0-9_-]{11}$")
_INSTAGRAM_CODE_RE = re.compile(r"^[A-Za-z0-9_-]{5,}$")
_BROWSER_UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/124.0 Safari/537.36"
)


@dataclass(frozen=True)
class VideoLink:
    """一条解析完成的视频链接。"""

    raw: str
    url: str
    platform: "Platform"
    label: str
    video_id: str
    needs_resolve: bool = False


class Platform(ABC):
    """平台适配器基类。"""

    name: str
    display_name: str

    @abstractmethod
    def matches(self, url: ParseResult) -> bool:
        """判断 URL 是否属于该平台。"""

    @abstractmethod
    def parse(self, url: ParseResult, raw: str) -> VideoLink:
        """从 URL 中提取视频 ID，并生成可下载的规范化链接。"""

    def prepare(self, link: VideoLink) -> VideoLink:
        """下载前的可选处理，例如展开分享短链。"""
        return link

    def extractor_opts(self) -> dict:
        """返回传给 yt-dlp 的平台专用选项。"""
        return {}


def _hostname(url: ParseResult) -> str:
    return (url.hostname or "").lower().rstrip(".")


class YouTubePlatform(Platform):
    name = "youtube"
    display_name = "YouTube"

    def matches(self, url: ParseResult) -> bool:
        host = _hostname(url)
        return (
            host == "youtu.be"
            or host in {"youtube.com", "youtube-nocookie.com"}
            or host.endswith(".youtube.com")
            or host.endswith(".youtube-nocookie.com")
        )

    def parse(self, url: ParseResult, raw: str) -> VideoLink:
        host = _hostname(url)
        parts = [part for part in url.path.split("/") if part]
        video_id = ""
        is_short = False

        if host == "youtu.be":
            if parts:
                video_id = parts[0]
        elif parts:
            head = parts[0].lower()
            if head == "shorts" and len(parts) > 1:
                video_id, is_short = parts[1], True
            elif head == "watch":
                video_id = parse_qs(url.query).get("v", [""])[0]
            elif head in {"embed", "live", "v"} and len(parts) > 1:
                video_id = parts[1]
            elif head == "playlist":
                raise InvalidLinkError("暂不支持播放列表，请提供单个 Shorts 或视频链接。")

        if not video_id:
            raise InvalidLinkError(
                "无法从该 YouTube 链接中解析出视频 ID，"
                "请使用 /shorts/<id> 或 /watch?v=<id> 形式的链接。"
            )
        if not _YOUTUBE_ID_RE.match(video_id):
            raise InvalidLinkError(f"YouTube 视频 ID 格式不正确：{video_id!r}")

        canonical = (
            f"https://www.youtube.com/shorts/{video_id}"
            if is_short
            else f"https://www.youtube.com/watch?v={video_id}"
        )
        return VideoLink(
            raw=raw,
            url=canonical,
            platform=self,
            label="YouTube Shorts" if is_short else "YouTube 视频",
            video_id=video_id,
        )


class InstagramPlatform(Platform):
    name = "instagram"
    display_name = "Instagram"

    _KINDS = {"reel": "Reel", "reels": "Reel", "p": "帖子", "tv": "IGTV"}

    def matches(self, url: ParseResult) -> bool:
        host = _hostname(url)
        return (
            host in {"instagram.com", "instagr.am"}
            or host.endswith(".instagram.com")
            or host.endswith(".instagr.am")
        )

    def parse(self, url: ParseResult, raw: str) -> VideoLink:
        parts = [part for part in url.path.split("/") if part]
        if not parts:
            raise InvalidLinkError(
                "Instagram 链接缺少内容路径，请提供 /reel/<code>/ 形式的链接。"
            )

        head = parts[0].lower()
        if head == "share":
            query = f"?{url.query}" if url.query else ""
            return VideoLink(
                raw=raw,
                url=f"https://www.instagram.com{url.path}{query}",
                platform=self,
                label="Instagram 分享链接",
                video_id="",
                needs_resolve=True,
            )
        if head == "stories":
            raise InvalidLinkError("暂不支持 Instagram Stories（快拍），请提供 Reel 或帖子链接。")
        if head not in self._KINDS or len(parts) < 2:
            raise InvalidLinkError(
                "无法识别该 Instagram 链接，"
                "请使用 /reel/<code>/、/p/<code>/ 或 /tv/<code>/ 形式的链接。"
            )

        code = parts[1]
        if code.lower() in {"audio", "explore", "trending", "saved", "liked", "direct"}:
            raise InvalidLinkError(
                "该 Instagram 链接不是单条视频，请提供 /reel/<code>/ 或 /p/<code>/ 形式的链接。"
            )
        if not _INSTAGRAM_CODE_RE.match(code):
            raise InvalidLinkError(f"Instagram 短代码格式不正确：{code!r}")

        canonical_head = "reel" if head in {"reel", "reels"} else head
        return VideoLink(
            raw=raw,
            url=f"https://www.instagram.com/{canonical_head}/{code}/",
            platform=self,
            label=f"Instagram {self._KINDS[head]}",
            video_id=code,
        )

    def prepare(self, link: VideoLink) -> VideoLink:
        """展开 Instagram 的 /share/... 分享短链。"""
        if not link.needs_resolve:
            return link

        resolved = _follow_redirects(link.url)
        if resolved:
            try:
                parsed = urlparse(resolved)
                resolved_link = self.parse(parsed, link.raw) if self.matches(parsed) else None
            except (InvalidLinkError, ValueError):
                resolved_link = None
            if resolved_link is not None and not resolved_link.needs_resolve:
                return resolved_link

        raise InvalidLinkError(
            "Instagram 分享短链没有指向具体视频，可能已失效或需要登录。"
            "请在浏览器中打开该链接，复制地址栏里 /reel/ 或 /p/ 开头的链接后重试。"
        )


def _follow_redirects(url: str, timeout: float = 10.0) -> str:
    """跟随分享短链的跳转，返回最终 URL；失败时返回空字符串。"""
    request = urllib.request.Request(url, headers={"User-Agent": _BROWSER_UA})
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            return response.geturl()
    except (urllib.error.URLError, urllib.error.HTTPError, OSError, ValueError):
        return ""


PLATFORMS: Tuple[Platform, ...] = (YouTubePlatform(), InstagramPlatform())


def detect_platform(url: ParseResult) -> Platform:
    """按注册顺序匹配平台。"""
    for platform in PLATFORMS:
        if platform.matches(url):
            return platform
    host = _hostname(url) or "(未知)"
    raise UnsupportedPlatformError(
        f"不支持的平台：{host}。目前支持 YouTube Shorts 与 Instagram Reel/帖子。"
    )

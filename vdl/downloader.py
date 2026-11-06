"""基于 yt-dlp 的下载实现：进度展示、文件定位与错误分类。"""

from __future__ import annotations

import os
import re
import sys
import time
from dataclasses import dataclass
from pathlib import Path
from typing import Callable, Dict, List, Optional, TextIO

try:
    import yt_dlp
    from yt_dlp.utils import DownloadError, UnsupportedError
except ModuleNotFoundError as exc:  # pragma: no cover - 仅在缺少依赖时触发
    raise SystemExit(
        "缺少依赖 yt-dlp。请先运行：python -m pip install -r requirements.txt"
    ) from exc

from .errors import (
    ContentUnavailableError,
    DownloadFailedError,
    LoginRequiredError,
    NetworkError,
    VdlError,
)
from .platforms import VideoLink

SUPPORTED_BROWSERS = (
    "brave",
    "chrome",
    "chromium",
    "edge",
    "firefox",
    "opera",
    "safari",
    "vivaldi",
    "whale",
)

_MEDIA_SUFFIXES = {".mp4", ".mkv", ".webm", ".mov", ".m4v", ".avi", ".flv", ".ts"}
_ANSI_RE = re.compile(r"\x1b\[[0-9;]*m")
_FORMAT_ID_RE = re.compile(r"\.f[^.]+$")


@dataclass
class DownloadResult:
    """单个链接的下载结果。"""

    link: VideoLink
    status: str  # ok / skipped
    title: str = ""
    filepath: Optional[Path] = None
    elapsed: float = 0.0


def format_bytes(size: Optional[float]) -> str:
    if size is None:
        return "?"
    value = float(size)
    for unit in ("B", "KB", "MB", "GB", "TB"):
        if value < 1024 or unit == "TB":
            return f"{int(value)} B" if unit == "B" else f"{value:.1f} {unit}"
        value /= 1024
    return f"{value:.1f} TB"


def format_duration(seconds: Optional[float]) -> str:
    if seconds is None:
        return "?"
    total = max(0, int(seconds))
    hours, remainder = divmod(total, 3600)
    minutes, secs = divmod(remainder, 60)
    if hours:
        return f"{hours}:{minutes:02d}:{secs:02d}"
    return f"{minutes:02d}:{secs:02d}"


class _ProgressDisplay:
    """把 yt-dlp 的 progress_hooks 数据渲染成单行进度。"""

    def __init__(self, enabled: bool, stream: TextIO) -> None:
        self.enabled = enabled
        self.stream = stream
        self.is_tty = bool(getattr(stream, "isatty", lambda: False)())
        self.line_width = 0
        self.last_bucket = -1

    def __call__(self, data: Dict) -> None:
        if not self.enabled:
            return
        status = data.get("status")
        if status == "downloading":
            self._show_downloading(data)
        elif status in {"finished", "error"}:
            self._clear()

    def _show_downloading(self, data: Dict) -> None:
        downloaded = data.get("downloaded_bytes") or 0
        total = data.get("total_bytes") or data.get("total_bytes_estimate")
        percent = downloaded / total * 100 if total else None

        fields = []
        if percent is not None:
            fields.append(f"{percent:5.1f}%")
        fields.append(
            f"{format_bytes(downloaded)}/{format_bytes(total)}"
            if total
            else format_bytes(downloaded)
        )
        speed = data.get("speed")
        if speed:
            fields.append(f"{format_bytes(speed)}/s")
        eta = data.get("eta")
        if eta is not None:
            fields.append(f"剩余 {format_duration(eta)}")

        line = "      " + "  ".join(fields)
        if self.is_tty:
            padding = " " * max(0, self.line_width - len(line))
            self.stream.write("\r" + line + padding)
            self.stream.flush()
            self.line_width = len(line)
        else:
            # 重定向到文件时，每 10% 输出一行，避免刷屏。
            bucket = int(percent // 10) if percent is not None else 0
            if bucket != self.last_bucket:
                self.stream.write(line.rstrip() + "\n")
                self.stream.flush()
                self.last_bucket = bucket

    def _clear(self) -> None:
        if self.is_tty and self.line_width:
            self.stream.write("\r" + " " * self.line_width + "\r")
            self.stream.flush()
            self.line_width = 0


class _YdlLogger:
    """接管 yt-dlp 日志，默认静默，-v 时输出到 stderr。"""

    def __init__(self, verbose: bool, stream: TextIO) -> None:
        self.verbose = verbose
        self.stream = stream

    def _write(self, message: str) -> None:
        if self.verbose:
            self.stream.write(str(message).rstrip() + "\n")
            self.stream.flush()

    def debug(self, message: str) -> None:
        self._write(message)

    def info(self, message: str) -> None:
        self._write(message)

    def warning(self, message: str) -> None:
        self._write(message)

    def error(self, message: str) -> None:
        self._write(message)


class VideoDownloader:
    """封装 yt-dlp 的下载器，便于命令行与测试复用。"""

    def __init__(
        self,
        output_dir: Path,
        cookies_from_browser: Optional[str] = None,
        cookie_file: Optional[Path] = None,
        show_progress: bool = True,
        verbose: bool = False,
        stream: Optional[TextIO] = None,
    ) -> None:
        self.output_dir = Path(output_dir)
        self.cookies_from_browser = cookies_from_browser
        self.cookie_file = cookie_file
        self.show_progress = show_progress
        self.verbose = verbose
        self.stream = stream or sys.stdout

    def download(self, link: VideoLink) -> DownloadResult:
        if link.needs_resolve:
            raise DownloadFailedError("链接尚未解析为具体视频，无法下载。")

        started_at = time.monotonic()
        state = {"title": "", "filename": "", "final_filename": "", "downloaded": False}
        progress = _ProgressDisplay(self.show_progress, self.stream)
        pre_existing = _snapshot_media(self.output_dir)

        def progress_hook(data: Dict) -> None:
            if data.get("status") == "downloading":
                state["downloaded"] = True
            info = data.get("info_dict") or {}
            if info.get("title"):
                state["title"] = str(info["title"])
            if data.get("filename"):
                state["filename"] = str(data["filename"])
            progress(data)

        def post_hook(filename: str) -> None:
            # Progress hooks may identify an unmerged video/audio component.
            # This hook runs after postprocessing and moving the final file.
            state["final_filename"] = filename

        options = self._build_options(link, progress_hook, post_hook)

        try:
            with yt_dlp.YoutubeDL(options) as ydl:
                info = ydl.extract_info(link.url, download=True)
        except (DownloadError, UnsupportedError) as exc:
            detail = _clean_detail(exc)
            raise classify_download_error(detail, link) from exc
        except Exception as exc:  # 兜底，避免向用户抛裸 traceback
            detail = _clean_detail(exc)
            raise DownloadFailedError(
                f"下载时发生未预期的错误：{detail or exc}", detail
            ) from exc

        if not isinstance(info, dict):
            raise DownloadFailedError("未获取到可下载的视频信息，请确认链接后重试。")
        elapsed = time.monotonic() - started_at
        filepath = _locate_file(
            info, state["filename"], self.output_dir, link.video_id,
            final_filename=state["final_filename"],
        )
        if filepath is None:
            raise DownloadFailedError("下载结束但未找到完整的视频文件，请重试。")
        title = _extract_title(info) or state["title"] or link.video_id
        status = "ok"
        if filepath is not None and not state["downloaded"]:
            status = "skipped" if _is_unchanged(filepath, pre_existing) else "ok"

        return DownloadResult(
            link=link,
            status=status,
            title=title,
            filepath=filepath,
            elapsed=elapsed,
        )

    def _build_options(
        self, link: VideoLink, progress_hook: Callable[[Dict], None],
        post_hook: Callable[[str], None],
    ) -> Dict:
        options: Dict = {
            "paths": {"home": str(self.output_dir)},
            "outtmpl": {"default": "%(title).80s [%(id)s].%(ext)s"},
            "noplaylist": True,
            "quiet": not self.verbose,
            "no_warnings": not self.verbose,
            "noprogress": True,
            "logger": _YdlLogger(self.verbose, sys.stderr),
            "progress_hooks": [progress_hook],
            "post_hooks": [post_hook],
            "format": "bv*+ba/b",
            "merge_output_format": "mp4",
            "windowsfilenames": os.name == "nt",
            "trim_file_name": 120,
            "retries": 3,
            "fragment_retries": 3,
            "socket_timeout": 30,
            "overwrites": False,
            "continuedl": True,
            "ignoreerrors": False,
            "verbose": self.verbose,
        }
        if self.cookies_from_browser:
            options["cookiesfrombrowser"] = (self.cookies_from_browser, None, None, None)
        if self.cookie_file:
            options["cookiefile"] = str(self.cookie_file)
        options.update(link.platform.extractor_opts())
        return options


def _snapshot_media(directory: Path) -> Dict[Path, int]:
    """记录目录中已有视频文件的修改时间，用于判断本次是否真的写入了文件。"""
    snapshot: Dict[Path, int] = {}
    if not directory.is_dir():
        return snapshot
    try:
        for path in directory.iterdir():
            if path.is_file() and path.suffix.lower() in _MEDIA_SUFFIXES:
                try:
                    snapshot[path.resolve()] = path.stat().st_mtime_ns
                except (OSError, RuntimeError):
                    continue
    except (OSError, RuntimeError):
        pass
    return snapshot


def _is_unchanged(path: Path, snapshot: Dict[Path, int]) -> bool:
    try:
        return snapshot.get(path) == path.stat().st_mtime_ns
    except (OSError, RuntimeError):
        return False


def _locate_file(
    info: object, hook_filename: str, output_dir: Path, video_id: str,
    *, final_filename: str = "",
) -> Optional[Path]:
    """在 yt-dlp 返回值和进度回调中找出最终文件路径。"""
    candidates: List[Path] = []

    def add(value: object) -> None:
        if not value:
            return
        path = Path(str(value))
        if path not in candidates:
            candidates.append(path)

    # An explicit postprocessing result takes precedence over pre-merge metadata.
    add(final_filename)
    if isinstance(info, dict):
        add(info.get("filepath"))
        add(info.get("_filename"))
        for item in info.get("requested_downloads") or []:
            if isinstance(item, dict):
                add(item.get("filepath"))

    if hook_filename:
        hook_path = Path(hook_filename)
        stem = hook_path.with_suffix("")
        if _FORMAT_ID_RE.search(stem.name):
            merged = stem.with_name(_FORMAT_ID_RE.sub("", stem.name) + hook_path.suffix)
            add(merged)
        add(hook_path)

    try:
        root = output_dir.resolve()
    except (OSError, RuntimeError):
        return None

    def complete_media(path: Path) -> Optional[Path]:
        try:
            resolved = path.resolve()
            if resolved.parent != root or resolved.suffix.lower() not in _MEDIA_SUFFIXES:
                return None
            if _FORMAT_ID_RE.search(resolved.stem):
                return None
            if resolved.is_file() and resolved.stat().st_size > 0:
                return resolved
        except (OSError, ValueError, RuntimeError):
            pass
        return None

    for path in candidates:
        for candidate in (path,) if path.is_absolute() else (path, output_dir / path):
            completed = complete_media(candidate)
            if completed is not None:
                return completed

    # 兜底：合并后的文件名可能与回调中的临时文件名不同，按视频 ID 匹配。
    if video_id:
        matches = []
        try:
            for path in output_dir.iterdir():
                # IDs embedded in a title or a longer ID identify another video.
                if not path.stem.endswith(f"[{video_id}]"):
                    continue
                completed = complete_media(path)
                if completed is not None:
                    try:
                        matches.append((completed.stat().st_mtime_ns, completed))
                    except OSError:
                        continue
        except OSError:
            return None
        if matches:
            return max(matches, key=lambda item: item[0])[1]
    return None


def _extract_title(info: object) -> str:
    if not isinstance(info, dict):
        return ""
    if info.get("title"):
        return str(info["title"])
    for entry in info.get("entries") or []:
        if isinstance(entry, dict) and entry.get("title"):
            return str(entry["title"])
    return ""


def _clean_detail(exc: object) -> str:
    text = _ANSI_RE.sub("", str(exc)).strip()
    text = re.sub(r"^ERROR:\s*", "", text)
    text = re.sub(
        r"\s*;?\s*Please report this issue on.*$",
        "",
        text,
        flags=re.IGNORECASE | re.DOTALL,
    )
    text = re.sub(r"\s+", " ", text).strip()
    return text[:500]


def classify_download_error(message: str, link: VideoLink) -> VdlError:
    """把 yt-dlp 的英文错误映射成明确的中文提示。"""
    text = message.lower()

    if "ffmpeg" in text and any(
        word in text for word in ("not installed", "not found", "not available", "is required")
    ):
        return DownloadFailedError(
            "下载需要 ffmpeg 来合并音视频，但当前系统未找到 ffmpeg。"
            "请安装 ffmpeg 并确保它在 PATH 中（Windows 可运行 winget install Gyan.FFmpeg）。",
            message,
        )

    if "unsupported url" in text:
        return DownloadFailedError(
            "无法识别该链接对应的视频页面，请确认它是单条 Reel / Shorts 链接，而不是主页或播放列表。",
            message,
        )

    login_keywords = (
        "sign in",
        "log in",
        "login",
        "cookies",
        "authentication",
        "not a bot",
        "confirm you",
        "private account",
        "account is private",
        "age-restricted",
        "inappropriate",
    )
    if any(keyword in text for keyword in login_keywords):
        if link.platform.name == "instagram":
            hint = (
                "该 Instagram 内容需要登录才能访问（可能是私密账号、敏感内容或链接已失效）。"
                "请先在浏览器登录 Instagram，然后使用 --cookies-from-browser chrome"
                "（或 edge/firefox）重试。"
            )
        else:
            hint = (
                "YouTube 要求登录或人机验证（常见于网络被判定为异常的情况）。"
                "请先在浏览器登录 YouTube，然后使用 --cookies-from-browser chrome"
                "（或 edge/firefox）重试。"
            )
        return LoginRequiredError(hint, message)

    geo_keywords = (
        "not available in your country",
        "geo-restricted",
        "geo restricted",
        "not available in your region",
        "blocked in your country",
    )
    if any(keyword in text for keyword in geo_keywords):
        return ContentUnavailableError("该视频在当前地区不可用（地区限制）。", message)

    unavailable_keywords = (
        "video unavailable",
        "this video is unavailable",
        "private video",
        "video is private",
        "requested content is not available",
        "content is not available",
        "no video",
        "does not exist",
        "has been removed",
        "been deleted",
        "removed by",
        "no media found",
        "empty media",
        "no playable",
        "404",
        "not found",
    )
    if any(keyword in text for keyword in unavailable_keywords):
        return ContentUnavailableError(
            "视频不可用：可能已被删除、设为私密、需要登录，或链接指向的内容不是单个视频。",
            message,
        )

    if any(keyword in text for keyword in ("429", "rate limit", "too many requests")):
        return NetworkError(
            "请求过于频繁，已被平台限流。请稍后重试；如需登录的内容，请配置浏览器 Cookie。",
            message,
        )

    network_keywords = (
        "timed out",
        "timeout",
        "getaddrinfo",
        "failed to resolve",
        "name resolution",
        "connection",
        "network is unreachable",
        "urlopen error",
        "unable to download webpage",
        "ssl",
        "http error 5",
        "service unavailable",
    )
    if any(keyword in text for keyword in network_keywords):
        return NetworkError("网络连接失败或超时。请检查网络或代理设置后重试。", message)

    return DownloadFailedError(f"下载失败：{message or '未知错误'}", message)

"""面向用户的错误类型。

下载层与解析层只抛出这里的异常，命令行层负责把消息展示给用户，
从而避免把 yt-dlp 的内部错误直接泄露到终端。
"""


class VdlError(Exception):
    """所有用户可见错误的基类。

    ``detail`` 保存底层工具的原始信息，配合 ``-v/--verbose`` 输出，便于排查。
    """

    def __init__(self, message: str, detail: str = "") -> None:
        super().__init__(message)
        self.detail = detail


class InvalidLinkError(VdlError):
    """链接格式不正确、缺少视频 ID，或无法解析为具体视频。"""


class UnsupportedPlatformError(InvalidLinkError):
    """链接可以打开，但所属平台暂不支持。"""


class ContentUnavailableError(VdlError):
    """视频不存在、已删除、私密或受地区限制。"""


class LoginRequiredError(VdlError):
    """平台要求登录（或人机验证）后才能访问。"""


class NetworkError(VdlError):
    """网络连接失败、超时或被限流。"""


class DownloadFailedError(VdlError):
    """下载或后处理阶段的其它失败。"""

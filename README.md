# VDL：Instagram / YouTube Shorts 视频下载器

一个基于 [yt-dlp](https://github.com/yt-dlp/yt-dlp) 的命令行小工具：传入一个或多个
Instagram Reel（或帖子）与 YouTube Shorts 链接，自动识别平台并下载视频。

## Android 应用

同一套链接识别与下载能力已封装为原生 Android 应用（Kotlin + 内嵌 yt-dlp/FFmpeg）：
下载页聚焦单一操作，视频库支持搜索、平台与日期筛选、3:4 卡片与 ⋯ 菜单，
账号管理独立在设置页；也可从 Instagram、YouTube、X 的分享菜单直接发送到 VDL，
确认后立即下载。支持 YouTube、Instagram 与 X 视频。1.1.0 起新增可选的 VDL 邮箱账号
（注册、登录、邮箱验证、找回密码、删除账号，基于 Firebase Authentication），
与视频平台 Cookie 完全独立；下载不需要登录。1.2.0 起设置页可切换
**English / 中文（简体）/ 跟随系统**，语言选择持久保存。2.0.0 起改用 **Firebase Lite**：
账号、公开资料、关注/关注者与关注动态只依赖 Authentication + Firestore（免费档，
客户端直连 + 安全规则），不再需要 Cloud Functions、Cloud Storage 或 Blaze；
云端视频备份/云端视频库已移除，下载的视频只保存在本机。
安装包与构建说明见 [android-app/README.md](android-app/README.md)。

1.3.1 是本次源码审查后的修复版（下载取消竞态、离线令牌刷新、云端删除近期认证等）；
1.3.2 修复切到后台时下载被取消的问题：下载改由应用级前台服务承载，返回应用后状态仍在，
进程被系统回收时会显示“下载已中断”并可继续重试。1.3.3 让视频库页的云服务提示卡片
在向下浏览列表时自动收起、向上滚动时重新展开；1.3.4 在每个视频卡片下方显示该视频/帖子的
点赞数（下载时读取）。1.3.5 修复应用内登录 Instagram 后仍提示“需要登录或
验证”的问题：内置 yt-dlp 升级到 2026.10.26，登录完成会自动保存 Cookie。1.3.6 是
2026-11-06 代码审查后的修复版：下载恢复状态按下载尝试隔离、云端请求可随协程/任务取消、
账号请求不再影响其他账号、云端完成时校验实际存储字节的哈希，CLI 仅在确认视频文件完整时
判定成功；云端后端运行时改为 Node.js 22。1.3.7 修复 X（Twitter）视频下载失败被误报为
网络错误的问题：失效的 X Cookie 会自动退回匿名请求重试，网络类失败会改用 IPv4 再试一次，
401/403 现在明确提示登录或 Cookie 失效。1.3.8 起视频改为保存到系统媒体库
`Movies/VDL`：相册与文件管理器（如谷歌「文件极客」）可以直接查看，卸载应用也不会删除；
旧版本下载的视频会在首次启动时自动迁移（Android 10 及以上）。1.3.9 新增最左侧的
**时间轴** Tab：按下载日期（今天 / 昨天 / 具体日期）分组展示已下载的视频，每行右侧的
分享按钮可直接调用系统分享面板发送视频文件。1.4.0 新增社交功能：公开 @账号名、关注/关注者、
找人关注，以及“关注动态”；1.4.1 修复启动时页面与底部 Tab 选中状态不一致的问题：
冷启动固定显示并高亮“下载”，重建与后台恢复时沿用上一次的 Tab。1.4.2 起安装包内置 Firebase
配置（项目 `vdl-download`）。1.4.3 起 Instagram 与 X 均可在应用内登录并自动保存 Cookie，
YouTube 可在应用内粘贴 Cookie 头或 cURL（Google 禁止嵌入式登录）。2.0.0 移除云端视频
备份与 Cloud Functions 依赖：下载完成后按“分享到关注者”开关直接发布动态，社交功能只需
Authentication + Firestore。2.0.1 修复部分 X 视频解析成功但下载超时的问题：X 优先选择
带音轨的直链 MP4，避免 HLS 分片在移动网络下超时；网络失败会依次尝试 IPv4 与匿名请求。
2.1.0 将下载页右上角的设置齿轮移到底部第四个 Tab“我的 / My”，账号、平台登录、语言与
版本信息都集中在这里。2.1.1 进一步精简下载页：移除顶部的应用名文字和“登录与账号”入口，
只保留标题、链接输入与下载按钮。2.2.0 支持在主界面左右滑动切换 Tab，底部导航仍可直接点选。
2.2.1–2.2.3 为时间轴加入子页滑动并确定手势方向：在「关注动态」上向左滑进入「我的下载」，
向右滑无响应；在「我的下载」上向左滑直接回到「下载」Tab，向右滑返回「关注动态」；
停在时间轴时外层 Tab 不抢滑动手势。2.2.4 修复输入链接时底部 Tab 栏随键盘上移的问题：
键盘弹出时 Tab 栏留在原位（隐藏），只把页面内容抬到键盘上方。2.3.0 为下载失败加入引导恢复：
根据失败类型与链接平台直接打开 YouTube 会话设置或 Instagram/X 应用内登录；保存会话后回到
原视频并提供“重试这个视频”，期间换链接或重复点击不会下错或重复下载；「我的」页可按平台
分别添加、更新、移除会话，移除一个平台不影响其他平台。2.3.1–2.3.3 改进平台会话：
Instagram 的“仅特定受众可见”会识别为受众限制并引导登录，保存新会话时清理旧 sessionid；
X 的 Google/Apple 登录会被平台拦截在 WebView 之外，界面会说明原因并提供“改用粘贴 Cookie”。
2.4.0 为被文件管理器或相册删除的视频保留灰色渐变卡片：点击可选择从原链接重新下载、
从视频库移除或取消；重新下载会跳过缺失记录并清理旧元数据。2.4.1 在视频库向下滚动时
自动收起搜索栏，向上滚动或回到顶部时恢复，方便浏览更多视频。
以上版本与 1.3.0 使用同一调试签名，可直接覆盖安装。

- 推荐安装包：[VDL-2.4.1-arm64.apk](https://github.com/wadeph/vdl-video-downloader/releases/download/v2.4.1/VDL-2.4.1-arm64.apk)（arm64 手机，约 63 MB）
- 通用安装包：[VDL-2.4.1.apk](https://github.com/wadeph/vdl-video-downloader/releases/download/v2.4.1/VDL-2.4.1.apk)（含 armeabi-v7a / x86_64，约 156 MB）
- 需要登录或验证：Instagram / X 可在应用内登录并自动保存 Cookie；YouTube 请在设置页粘贴
  Cookie 头或 cURL（也可继续导入 cookies.txt）。
- VDL 账号与关注动态使用 Firebase Lite：在 Firebase 控制台启用邮箱登录、创建 Firestore，
  并把 [`firebase/firestore.rules`](firebase/firestore.rules) 粘贴到规则页即可；
  不需要 Blaze、CLI 或云函数。下载的视频只保存在本机，删除账号不会删除本机视频。
  配置步骤见 [android-app/README.md](android-app/README.md#配置-firebase-lite账号--关注动态)。

### YouTube 提示“需要登录或验证”

Google 会拦截应用内 WebView 登录 YouTube，需要在电脑浏览器导出 Cookie（无需安装扩展）：

1. 在 Chrome 或 Edge 登录 YouTube，确认该视频能正常播放，然后**完全退出浏览器**。
2. 在本项目根目录运行（PowerShell）：

```powershell
python export_cookies.py --browser chrome -o cookies.txt
```

Edge 用户把 `chrome` 换成 `edge`；Chrome 有多配置文件时可加 `--profile "Profile 1"`。

3. 把生成的 `cookies.txt` 传到手机。
4. 在 App 下载页点右上角齿轮（或“登录与账号”）进入设置，点击“导入 cookies.txt”，选中该文件。
5. 返回下载页重新下载。

脚本只导出 Instagram / YouTube / Google / X 相关 Cookie，不会上传数据。
`cookies.txt` 等同于登录凭证，请勿分享，导入后可删除。

如果出现 `Failed to decrypt with DPAPI`：这是 Chrome 127+ 的 App-Bound Encryption
限制，完全退出浏览器也无法解决。可以改用：

- **Firefox（推荐，无需扩展）**：安装并登录 YouTube，关闭 Firefox 后运行
  `python export_cookies.py --browser firefox -o cookies.txt`。
- **Chrome DevTools 转换（无需扩展/新浏览器）**：
  1. Chrome 打开该 YouTube 视频，按 F12 → Network，刷新页面；
  2. 右键一个 `youtube.com` 请求 → Copy → Copy as cURL (bash)，保存为 `curl.txt`；
  3. 运行 `python cookies_from_header.py curl.txt -o cookies.txt`。
     也可以只复制请求头里的 Cookie 值到 `cookie.txt`，再运行同一脚本。
- 或使用浏览器扩展 **Get cookies.txt LOCALLY** 导出。

如果 Chrome 本身能正常播放该视频，但换成上述方式后仍然失败，可先在电脑端直接用
Firefox 的 Cookie 下载并传到手机：

```powershell
python main.py "https://youtube.com/shorts/hOMYrhDgxFA" --cookies-from-browser firefox
```

## 特性

- 支持一次传入单个或多个链接：用空格、逗号、换行分隔均可；自动去重。
- 自动识别 YouTube / Instagram，并校验、规范化链接。
- 默认保存到 `./downloads`，可用 `-o/--output-dir` 或环境变量 `VDL_OUTPUT_DIR` 覆盖。
- 实时显示百分比、已下载大小、速度与剩余时间；结束后输出逐项结果与汇总。
- 无效链接、私密/已删除视频、登录验证、网络异常、缺少 ffmpeg 等都有明确提示。
- 平台适配器 + 错误类型分层，新增平台或调整错误文案时改动集中、易于扩展。

## 环境要求

| 依赖 | 说明 |
| --- | --- |
| Python 3.9+ | 已在 Python 3.13 上验证 |
| yt-dlp | 必需，负责实际解析与下载 |
| ffmpeg | 强烈建议安装；下载高清视频时需要它合并视频轨与音频轨 |

## 安装

```powershell
python -m pip install -r requirements.txt
```

安装 ffmpeg（Windows，任选一种）：

```powershell
winget install Gyan.FFmpeg
# 或从 https://www.gyan.dev/ffmpeg/builds/ 下载后将 bin 目录加入 PATH
```

安装后重新打开终端，运行 `ffmpeg -version` 确认可用。

## 运行

```powershell
# 单个 YouTube Shorts
python main.py https://www.youtube.com/shorts/VIDEO_ID

# 多个链接（混合平台）+ 自定义目录
python main.py "https://www.youtube.com/shorts/VIDEO_ID https://www.instagram.com/reel/CODE/" -o D:\Videos

# Instagram 需要登录的内容：读取本机 Chrome 的 Cookie
python main.py https://www.instagram.com/reel/CODE/ --cookies-from-browser chrome

# 等价写法
python -m vdl https://youtu.be/VIDEO_ID
```

> 链接中含 `&` 等特殊字符时，PowerShell 中请用引号包裹。

### 参数

| 参数 | 说明 |
| --- | --- |
| `链接...` | 一个或多个视频链接，必填 |
| `-o, --output-dir 目录` | 保存目录，默认 `./downloads` |
| `--cookies-from-browser 浏览器` | 从本机浏览器读取 Cookie：`chrome`、`edge`、`firefox`、`brave` 等 |
| `--cookies 文件` | 使用 Netscape 格式的 `cookies.txt` |
| `--no-progress` | 不显示实时进度，适合日志/定时任务 |
| `-v, --verbose` | 输出 yt-dlp 详细日志与原始错误信息 |
| `--version` | 查看版本 |

环境变量 `VDL_OUTPUT_DIR` 可在未传 `-o` 时指定默认目录。

## 输出示例

```text
保存目录：C:\Users\me\Downloads\videos
待处理：2 个链接

[1/2] YouTube Shorts
      链接：https://www.youtube.com/shorts/jNQXAC9IVRw
      100.0%  1.9 MB/1.9 MB  2.1 MB/s  剩余 00:00
      完成：C:\Users\me\Downloads\videos\Me at the zoo [jNQXAC9IVRw].mp4（1.9 MB，3.2s）

[2/2] Instagram Reel
      链接：https://www.instagram.com/reel/CODE/
      失败：该 Instagram 内容需要登录才能访问（可能是私密账号、敏感内容或链接已失效）。请先在浏览器登录 Instagram，然后使用 --cookies-from-browser chrome（或 edge/firefox）重试。

--------------------------------------------------
结果：成功 1 · 已存在 0 · 失败 1
保存目录：C:\Users\me\Downloads\videos
失败明细：
  - https://www.instagram.com/reel/CODE/
    该 Instagram 内容需要登录才能访问（可能是私密账号、敏感内容或链接已失效）。请先在浏览器登录 Instagram，然后使用 --cookies-from-browser chrome（或 edge/firefox）重试。
总耗时：8.4s
--------------------------------------------------
```

单个链接失败不会影响其余链接；已存在的文件默认跳过，不重复下载。

## 错误处理与退出码

| 情况 | 提示/行为 |
| --- | --- |
| 不是链接、平台不支持、缺少视频 ID | 在开始下载前列为“无效链接”，其余有效链接继续处理 |
| Instagram 分享短链无法展开 | 提示改为复制浏览器地址栏中的 `/reel/` 或 `/p/` 链接 |
| 需要登录、人机验证、私密内容 | 提示使用 `--cookies-from-browser` 或 `--cookies` |
| 视频已删除、不可用、地区限制 | 明确说明原因并继续下一个链接 |
| 网络超时、被限流（429） | 提示检查网络/代理或稍后重试 |
| 缺少 ffmpeg、后处理失败 | 提示安装 ffmpeg 并确保在 PATH 中 |
| `-v` | 额外打印 yt-dlp 原始日志和错误详情 |

退出码：

- `0`：全部成功（含“已存在，跳过”）
- `1`：至少一个链接失败，或存在无效链接
- `2`：没有有效链接、保存目录不可用、Cookie 文件不存在等配置问题
- `130`：用户中断（Ctrl+C）

## 项目结构

```text
main.py                 命令行入口
vdl/
  __init__.py           版本号
  __main__.py           python -m vdl 入口
  cli.py                参数解析、输出与结果汇总
  links.py              链接拆分、规范化、去重、无效链接收集
  platforms.py          平台适配器（YouTube / Instagram）与注册表
  downloader.py         yt-dlp 封装、进度回调、文件定位、错误分类
  errors.py             用户可见错误类型
tests/
  __init__.py
  test_links.py         链接解析单元测试
firebase/firestore.rules   Firebase Lite 安全规则（粘贴到 Firebase 控制台）
cloud-backend/             1.4.x 云端视频备份后端（2.0.0 不使用，保留备用）
android-app/               原生 Android 应用（时间轴 / 下载 / 视频库、账号、关注动态）
requirements.txt
```

## 扩展新平台

1. 在 `vdl/platforms.py` 中继承 `Platform`，实现 `matches()` 与 `parse()`；
   如需下载前处理（展开短链等）可覆写 `prepare()`，平台专用 yt-dlp 参数放在
   `extractor_opts()`。
2. 把新实例加入文件末尾的 `PLATFORMS` 元组。
3. 在 `tests/test_links.py` 补充该平台的链接样例。

解析、去重、下载、进度、错误提示与汇总逻辑均由通用代码完成，无需改动。

## 常见问题

- **Instagram 私密账号/敏感内容**：yt-dlp 无法匿名访问。先在本机浏览器登录
  Instagram，再用 `--cookies-from-browser chrome`。若提示 Cookie 数据库被占用，
  请先完全退出浏览器再重试。也可以导出 `cookies.txt` 后用 `--cookies` 指定。
- **YouTube 提示 “Sign in to confirm you're not a bot”**：通常是网络出口被判定异常。
  登录 YouTube 后同样可用 `--cookies-from-browser chrome`；也可更换网络或代理。
- **只有画面没有声音/下载报 ffmpeg 相关错误**：安装 ffmpeg 并确认 `ffmpeg -version`
  可用；程序启动时若未检测到 ffmpeg 也会给出提示。
- **某个链接一直失败**：加上 `-v` 查看 yt-dlp 原始错误；并先更新 yt-dlp：
  `python -m pip install -U yt-dlp`（平台改版后通常需要更新提取器）。

## 测试

```powershell
python -m unittest discover -s tests -t . -v
```

测试覆盖链接识别、参数处理与下载结果文件定位，不联网；下载器测试需要先安装
`requirements.txt` 中的 yt-dlp 依赖，实际网络提取过程由测试替身代替。

## 使用提醒

请仅下载你有权保存的内容，并遵守 Instagram、YouTube 的服务条款及当地法律。
本工具不绕过平台的访问控制；需要登录的内容请使用你自己的账号 Cookie。

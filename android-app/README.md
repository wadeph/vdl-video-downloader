# VDL Android

把 Python 版 VDL 的下载能力搬到手机上的原生 Android 应用：内嵌 yt-dlp、Python 与 FFmpeg，
无需电脑或服务器，直接在手机上解析并下载视频。1.1.0 起加入可选的 VDL 邮箱账号体系
（Firebase Authentication），与 Instagram / YouTube / X 的平台登录互不影响。
2.0.0 起改用 **Firebase Lite**：账号、公开资料、关注/关注者与关注动态只依赖
Authentication + Firestore，客户端直连并用安全规则约束权限；不再需要 Cloud Functions、
Cloud Storage、Blaze 或 `firebase deploy`。云端视频备份/云端视频库已移除，视频只保存在本机。

1.3.1 是本次源码审查后的修复版（下载取消竞态、离线令牌刷新、云端删除近期认证等）；
1.3.2 修复切到后台时下载被取消的问题：下载由应用级前台服务承载，返回应用后状态仍在；
若进程仍被系统回收，会恢复为“下载已中断”并保留 URL/进度供重试。
1.3.3 让视频库页的云服务提示卡片在向下浏览时自动收起、向上滚动时重新展开。
1.3.4 在每个视频卡片下方显示点赞数；点赞数在下载时由 yt-dlp 读取。
1.3.5 修复应用内登录 Instagram 后仍提示“需要登录或验证”的问题：内置 yt-dlp 升级到
2026.10.26，并在登录完成后自动保存 Cookie。1.3.6 修复下载恢复状态串扰、云请求无法随
任务取消、旧账号请求影响新账号、云端完成时未校验实际存储字节等问题；CLI 仅在确认视频
文件完整时判定成功，后端运行时改为 Node.js 22。1.3.7 修复 X 视频下载失败却提示网络错误的
问题：失效的 X Cookie 会先退回匿名请求重试，网络类失败会用 IPv4 再试一次，401/403 改为
明确提示登录或 Cookie 失效。1.3.8 起视频发布到系统媒体库 `Movies/VDL`，相册与文件管理器
可直接查看，卸载应用不再删除；旧版本下载的视频首次启动时自动迁移（Android 10 及以上）。
1.3.9 新增最左侧的“时间轴”Tab：按日期分组展示已下载的视频，每行右侧按钮直接分享文件。
1.4.0 新增社交：公开 @账号名、关注/关注者、找人关注，以及“关注动态”。
1.4.1 修复启动时页面内容与底部 Tab 高亮不一致：冷启动固定“下载”，重建/后台恢复沿用上次 Tab。
1.4.2 安装包内置 Firebase 配置（项目 `vdl-download`）。1.4.3 支持 Instagram 与 X 应用内登录
（自动保存 Cookie），YouTube 支持在应用内粘贴 Cookie 头或 cURL，不再需要传 cookies.txt 文件。
2.0.0 移除云端视频备份、WorkManager 上传与云函数依赖：下载完成后按开关直接发布到关注动态，
社交配置只需在 Firebase 控制台启用邮箱登录、创建 Firestore 并粘贴规则。
2.0.1 修复部分 X 视频“能显示简介和缩略图、但下载超时”的问题：X 优先下载带音轨的直链
MP4，不再走逐片 HLS；网络失败时依次尝试 IPv4 与匿名请求，并区分网络错误与其他下载错误。
2.1.0 把下载页右上角的设置齿轮移到下方第四个 Tab“我的 / My”：账号、视频平台登录、
语言与版本信息集中在该 Tab，下载页保留更简洁的单入口。
2.1.1 进一步精简下载页：移除顶部的应用名文字与“登录与账号”入口，只保留标题、链接输入、
下载按钮和下载状态卡；账号与平台登录统一从“我的”Tab 进入。
2.2.0 主界面改为 ViewPager2：在任意 Tab 上左右滑动即可切换页面，底部导航仍可直接点选，
滑动与高亮保持同步；四个页面常驻，切换后滚动位置与筛选状态不丢失。
2.2.1–2.2.3 为时间轴加入子页滑动并确定手势方向：在「关注动态」上向左滑进入「我的下载」，
向右滑无响应；在「我的下载」上向左滑直接回到「下载」Tab，向右滑返回「关注动态」；
停在时间轴时外层 Tab 翻页手势自动关闭，避免抢走子页滑动。
2.2.4 修复输入链接时底部 Tab 栏随键盘上移的问题：MainActivity 改为 `adjustNothing`，
键盘弹出时隐藏 Tab 栏并用根布局底部内边距把页面内容抬到键盘上方。
2.3.0 为下载失败加入引导恢复：按失败类型与链接平台打开 YouTube 会话设置或 Instagram/X
应用内登录，保存后回到原视频并提供“重试这个视频”；「我的」页可按平台添加、更新、移除会话。
2.3.1–2.3.3 改进平台会话：Instagram 的“仅特定受众可见”会识别为受众限制并引导登录，
保存新会话时清理旧 sessionid；X 的 Google/Apple 登录会被平台拦截在 WebView 之外，
界面会说明原因并提供“改用粘贴 Cookie”。
2.4.0 为被文件管理器或相册删除的视频保留灰色渐变卡片：点击可选择从原链接重新下载、
从视频库移除或取消；重新下载会跳过缺失记录并清理旧元数据。
2.4.1 在视频库向下滚动时自动收起搜索栏，向上滚动、回到顶部或回到页面时恢复。
以上版本与 1.3.0 使用同一调试签名，可直接覆盖安装。

## 安装包

| 文件 | 适用设备 | 大小 |
| --- | --- | --- |
| [`VDL-2.4.1-arm64.apk`](https://github.com/wadeph/vdl-video-downloader/releases/download/v2.4.1/VDL-2.4.1-arm64.apk) | 绝大多数现代 Android 手机（arm64-v8a，推荐） | 约 63 MB |
| [`VDL-2.4.1.apk`](https://github.com/wadeph/vdl-video-downloader/releases/download/v2.4.1/VDL-2.4.1.apk) | 通用包（arm64-v8a / armeabi-v7a / x86_64） | 约 156 MB |

系统要求：Android 8.0（API 26）及以上。

APK 为 debug 签名，可直接侧载安装：

1. 把 APK 传到手机（USB、网盘或聊天工具均可）。
2. 在文件管理器中打开 APK，按提示允许“安装未知应用”。
3. 安装完成后打开“VDL 短片下载”。

> 如果 arm64 包提示“应用未安装/不兼容”，改用通用包。

SHA-256：

- arm64：`B3D2AC0FDD9B5A458F3EBB46F59724478637A79FF60A90968128FBAD382C674A`
- 通用：`C62B2CE37147750B99BE77CC6357FB64AF7EE7A2D34292D5396CC273C3A27FC7`

> 这两个安装包**已内置 Firebase 配置**（项目 `vdl-download`）：注册/登录后即可设置账号名、
> 关注他人并查看关注动态。若要在自己的 Firebase 项目中使用，按下方 Lite 步骤配置后重新构建。
> 2.0.x 不再包含云端视频库，下载的视频只在本机。

## 功能

- **下载页**：只保留一个主操作。标题、支持说明、链接输入框与下载按钮作为一组，
  在可用区域内垂直居中；不再显示应用名头部和“登录与账号”入口。
  链接输入框配有明确的“粘贴”按钮，输入内容后右侧常驻清除按钮。
  设置与账号统一从下方第四个 **我的 / My** Tab 进入。
- **分享接收**：在 Instagram、YouTube 或 X 中点“分享”，选择“下载到 VDL”。
  应用会先显示平台与规范化链接的确认弹窗；点“下载”后自动切换到下载页并开始下载，
  点“取消”则直接返回原应用。分享文本中的标题、正文和多余参数都能自动提取链接。
- **下载状态**：先显示“正在获取视频信息…”；解析后展示视频标题、创作者/平台、缩略图、
  进度与剩余时间，可随时取消。完成后停留在下载页，可点“查看”进入视频库；
  失败时给出具体原因，并提供重试或“打开登录与账号”；已下载的视频提示“已下载此视频”。
- **视频库**：3:4 预览卡片，带时长角标、最多两行标题、创作者 · 平台、下载时间与文件大小；
  标题与创作者支持搜索；筛选弹窗同时提供平台与下载时间；副标题显示视频数量与总占用。
- **卡片操作**：点卡片直接播放；标题旁的“⋯”菜单提供分享、分享到关注者、查看原链接
  （没有原链接时自动隐藏）、删除视频。删除会二次确认，并一并移除源文件与本地索引。
- **我的 / My**：底部第四个 Tab，集中账号与设置：我的账号、视频平台登录
  （Instagram / X 应用内登录、YouTube Cookie 粘贴/导入）、语言切换与版本信息。
- **VDL 账号（可选）**：“我的”Tab 里的“我的账号”支持邮箱注册、登录、邮箱验证、密码找回、
  退出登录与删除账号。账号与视频平台 Cookie 完全独立；下载视频不需要注册。
  登录后可设置公开 @账号名、关注他人、查看关注者与关注动态；下载完成的视频会在
  “分享到关注者”开启时自动发布一条动态（只含作品信息与原链接，不含视频文件）。
  未登录或关闭分享时，视频只留在本机。
- **社交与隐私**：账号资料、关注关系与动态由客户端直接写入 Firestore，
  由 [`firebase/firestore.rules`](../firebase/firestore.rules) 保证只有本人可修改自己的数据、
  只有关注者能读动态。删除账号会同时删除自己的动态、关注关系、账号名与资料；
  本机已下载的视频不受影响。视频文件不会上传到云端，换机后需自行迁移。
- **语言切换**：“我的”Tab 的“语言”支持 **English / 中文（简体）/ 跟随系统**，切换后整个界面
  （包括下载错误、账号与提示文案）立即更新；选择会持久保存，重启应用后仍然生效。
  使用 AndroidX AppCompat 的 per-app locale，并在 Android 13+ 通过 `localeConfig`
  接入系统的“应用语言”设置。
- **视觉统一**：紫色主色，选中 Tab 与筛选使用淡紫色；底部导航为
  “时间轴 / 下载 / 视频库 / 我的”。在任意页面左右滑动即可切换 Tab，
  滑动过程中底部高亮实时跟随，也可以直接点选底部导航。

支持的链接形式：

```text
https://www.youtube.com/shorts/<id>
https://youtu.be/<id>
https://www.youtube.com/watch?v=<id>
https://www.instagram.com/reel/<code>/
https://www.instagram.com/p/<code>/
https://www.instagram.com/tv/<code>/
https://x.com/<user>/status/<id>
https://twitter.com/<user>/status/<id>
```

## 使用说明

- 首次下载会解压内置的 Python/FFmpeg 运行环境，可能需要十几秒；之后启动很快。
- 应用会每 7 天尽力检查一次 yt-dlp 更新（失败或超时会自动回退内置版本），以适配平台改版。
- 视频发布到系统媒体库 `Movies/VDL/`（Android 10 及以上），可直接在相册和文件管理器
  （如谷歌「文件极客」）中查看，卸载应用也不会删除；首次启动会把旧版应用目录中的视频
  自动迁移过去（迁移失败的文件仍保留在原处）。Android 8/9 继续保存在应用专属目录
  `Android/data/com.vdl.android/files/Movies/VDL/`，卸载时会一并删除。
  删除视频时媒体库条目会一起移除。
- Instagram 私密内容、需要登录或人机验证的内容，匿名请求会被平台拒绝；
  可在下载页点右上角齿轮或“登录与账号”进入设置，登录或导入 Cookie 后重试。
  YouTube / Instagram 的访问也可能受所在网络影响，必要时请使用系统级 VPN/代理。
- 本应用不绕过平台的访问控制，请只下载你有权保存的内容。

### 提示“需要登录或人脸验证”时

#### Instagram（推荐应用内登录）

1. 在下载页点右上角齿轮，或点“登录与账号”，进入设置页。
2. 点击“Instagram 应用内登录”，在打开的 Instagram 页面输入账号并登录，
   按平台提示完成短信/人脸验证。
3. 看到登录成功或主页后，点击右上角“保存”；设置页状态会变为“已连接”。
4. 返回下载页重新点击“下载视频”。

#### YouTube（Google 会拦截内嵌登录）

请在电脑浏览器导出 `cookies.txt`，不需要安装扩展：

1. 在 Chrome/Edge 登录 YouTube，确认该视频在浏览器里能正常播放，然后**完全退出浏览器**。
2. 在本项目根目录运行：

   ```powershell
   python export_cookies.py --browser chrome -o cookies.txt
   ```

   Edge 用 `--browser edge`；Chrome 有多个配置文件时用 `--profile "Profile 1"`。
3. 把 `cookies.txt` 传到手机，在设置页点击“导入 cookies.txt”，选中该文件。
4. 返回下载页重新点击“下载视频”。

如果脚本读取浏览器 Cookie 失败，先完全退出浏览器；也可改用 Edge/Firefox，
或使用浏览器扩展 **Get cookies.txt LOCALLY** 导出。

Chrome 提示 `Failed to decrypt with DPAPI` 是 Chrome 127+ 的 App-Bound Encryption
限制，关闭浏览器也无法解决，可以改用：

- Firefox（推荐，无需扩展）：登录 YouTube，关闭 Firefox 后运行
  `python export_cookies.py --browser firefox -o cookies.txt`。
- Chrome DevTools 转换（无需扩展）：
  1. Chrome 打开视频，F12 → Network，刷新；
  2. 右键一个 `youtube.com` 请求 → Copy → Copy as cURL (bash)，保存为 `curl.txt`；
  3. 运行 `python cookies_from_header.py curl.txt -o cookies.txt`。
  也可以只复制 Cookie 请求头的值到 `cookie.txt`，再运行同一脚本。

#### X

公开的 X 视频可以直接粘贴 `x.com/<用户>/status/<id>` 形式链接下载。
受保护或提示登录的帖子，同样按上面的 `cookies.txt` 方式导入
（导出脚本会一并包含 x.com 的 Cookie）。

说明：

- 应用内登录支持 Instagram 与 X；YouTube 受限内容请粘贴 Cookie 头/cURL 或导入 `cookies.txt`。
- Cookie 等同于登录凭证，请勿分享；应用只保存在本机内部存储，可在设置页随时“移除”。
- 保存时提示“未检测到登录会话”，说明登录或验证尚未完成；完成后再保存。
- 手机网络必须能访问对应平台；在受限网络中请先开启系统级 VPN/代理。

## VDL 账号（可选）

账号体系使用 [Firebase Authentication](https://firebase.google.com/docs/auth/android/manage-users)
的邮箱/密码登录；公开资料、账号名、关注关系与关注动态保存在 Firestore。
它与视频平台的登录状态、Cookie 完全分离：下载受限内容仍然通过设置页的
“视频平台登录（可选）”处理。

### 功能与行为

- 注册：邮箱、密码、确认密码；校验邮箱格式、密码强度（至少 8 位且含字母与数字）与两次输入一致。
  注册成功后发送验证邮件，并进入“验证邮箱”页，可重新发送或点“我已验证”刷新状态。
- 登录：显示加载状态并防止重复提交；错误凭据、网络失败、请求过多均有中文提示，
  失败后保留已输入的邮箱。
- 找回密码：输入邮箱后显示中性确认文案（不暴露邮箱是否注册），重置在邮件打开的页面完成。
- 我的账号：显示邮箱与验证状态，提供“重置密码”“退出登录”“删除账号”。
  删除需要二次确认；登录超过 5 分钟时会要求重新输入密码（近期认证），随后依次删除
  自己的动态、关注关系、账号名、Firestore 资料与认证记录。本机视频不会被删除。
- 会话：由 Firebase SDK 持久化，重启应用保持登录；账号被删除/停用或令牌失效时自动回到未登录状态。
- 数据边界：本机只缓存 `uid / 邮箱 / 验证状态`，从不保存密码或令牌；视频文件从不上传。
  退出登录或切换账号会清空本机账号缓存，但不删除本机视频。
- 数据归属：`profiles/{uid}`、`handles/{handleLower}`、`follows/{follower}_{followee}`、
  `users/{uid}/posts/{postId}` 均由安全规则约束：只有本人能写自己的数据，动态只对本人和
  关注者可见；关注动态采用客户端“拉模式”（先读关注列表，再读取对方最近 20 条动态）。

### 配置 Firebase Lite（账号 + 关注动态）

未配置时账号页会显示“Firebase 尚未配置”，**下载与本机视频库不受任何影响**。
Lite 模式只需要 Firebase 控制台，不需要 CLI、云函数或 Blaze：

1. 在 [Firebase 控制台](https://console.firebase.google.com/) 新建项目，
   添加 Android 应用，包名填 `com.vdl.android`。
2. Authentication → Sign-in method，启用“电子邮件/密码”。
3. Firestore Database → 创建数据库（生产模式，位置按需选择，例如 `asia-east1`）。
4. 打开 Firestore → 规则，把仓库中的
   [`firebase/firestore.rules`](../firebase/firestore.rules) 整段粘贴并发布。
5. 从 `google-services.json` 取 `api_key`、`mobilesdk_app_id`、`project_id`，
   写入 `android-app/local.properties`（该文件已被 .gitignore 忽略）：

   ```properties
   vdl.firebase.apiKey=AIza...
   vdl.firebase.appId=1:1234567890:android:abcd...
   vdl.firebase.projectId=your-project-id
   ```

   也可以改用环境变量 `VDL_FIREBASE_API_KEY` / `VDL_FIREBASE_APP_ID` /
   `VDL_FIREBASE_PROJECT_ID`。
6. 重新构建并安装 APK。邮箱/密码登录不需要配置 SHA-1；只有在加入 Google/手机号登录时才需要。
7. 可在 Authentication → Templates 把验证邮件与重置邮件模板改成中文。

> 应用使用显式的 `FirebaseOptions` 初始化，不依赖 google-services Gradle 插件，
> 因此缺少配置时也能正常构建；配置只影响账号与社交功能。
> `cloud-backend/` 目录保留在仓库中供以后恢复云端视频备份，但 2.0.0 不参与构建、
> 也不需要部署。

### 本地端到端验证（Firebase 模拟器）

```powershell
# 在 android-app 目录：只启动 Auth / Firestore
npx firebase-tools emulators:start --only auth,firestore --project demo-vdl
```

`local.properties` 使用模拟器配置后重新构建 debug 包：

```properties
vdl.firebase.apiKey=fake-api-key
vdl.firebase.appId=1:1234567890:android:abcdef123456
vdl.firebase.projectId=demo-vdl
vdl.authEmulator=true
vdl.authEmulatorHost=10.0.2.2
```

`demo-` 前缀的项目不会连接真实后端；Android 模拟器通过 `10.0.2.2` 访问宿主机的
Auth 9099 / Firestore 8080。验证邮件与重置链接可在 Auth 模拟器的 `oobCodes`
接口或模拟器日志中获取。**正式安装包不要保留 `vdl.authEmulator=true`**。

## 项目结构

```text
android-app/
  app/src/main/java/com/vdl/android/
    MainActivity.kt              ViewPager2 四 Tab 容器（可左右滑动，时间轴 / 下载 / 视频库 / 我的）
    ShareActivity.kt             分享目标：提取平台链接、确认后交给下载页
    AccountActivity.kt           我的账号：邮箱、验证状态、重置密码、退出、删除
    AuthActivity.kt              登录 / 注册 / 验证邮箱 / 找回密码容器
    CookieLoginActivity.kt       应用内 Instagram / X 登录、WebView Cookie 捕获
    ProfileActivity.kt           个人主页：账号名、简介、分享开关、我的动态
    UserProfileActivity.kt       他人主页：关注/取消关注、动态列表
    SocialListActivity.kt        关注者 / 关注中列表
    VdlApp.kt                    Coil 视频帧解码器 + Firebase 初始化
    auth/
      AuthRepository.kt          Firebase 认证入口、会话监听、错误映射、删除流程
      AuthModels.kt              AuthUser / AuthResult / DeleteResult
      AuthError.kt               错误码到中文错误类型的纯映射（可单测）
      AuthValidator.kt           邮箱、密码强度、确认密码校验（可单测）
      FirebaseConfig.kt          构建期 Firebase 配置与模拟器端口
      FirebaseInitializer.kt     显式 FirebaseOptions 初始化
      AccountStore.kt            本机账号展示缓存（不含密码/令牌）
      ProfileRepository.kt       Firestore profiles/{uid} 资料同步与删除
    data/
      LinkParser.kt              链接识别、ID 校验、规范化
      VideoItem.kt               视频条目与文件名标题解析
      VideoMetadata.kt           视频元数据（创作者/平台/时长/原链接）存取
      VideoRepository.kt         下载目录扫描、元数据合并、安全删除
      VideoFilter.kt             关键词 / 平台 / 日期筛选（纯函数）
      LibraryEntry.kt            本机视频卡片（只包装 VideoItem）
      SocialModels.kt            资料、关注、动态与分页模型
      HandleValidator.kt         账号名校验与规范化（可单测）
      TimelineGrouping.kt        时间轴按日期分组（可单测）
      CookieStore.kt             cookies.txt 存储、导入与移除
      CookieText.kt              Cookie 格式校验、平台状态识别、WebView Cookie 转 Netscape
    cloud/
      SocialRepository.kt        资料/关注/动态的 Firestore 直连实现与账号清理
      CloudModels.kt             CloudError / CloudException
      CloudTexts.kt              错误文案的中英文映射
    download/
      YtDlpEngine.kt             yt-dlp/FFmpeg 初始化、信息获取、下载、更新、错误映射
      DownloadController.kt      应用级下载会话与前台服务协作
      DownloadViewModel.kt       下载状态机、协程、本机视频列表 StateFlow
      DownloadUiState.kt         获取信息/下载/成功/已存在/取消/失败状态
    ui/
      DownloadFragment.kt        下载输入、粘贴/清除、信息与进度状态卡
      SettingsFragment.kt        “我的”Tab：账号卡、平台登录、语言与版本
      LibraryFragment.kt         搜索、平台+日期筛选、分享/播放/删除
      VideoAdapter.kt            3:4 卡片 + Coil 缩略图
      TimelineFragment.kt        按日期分组的时间轴与系统分享，支持左右滑动切换子页
      SwipeToggleLayout.kt       识别页面内的水平拖动，回调给时间轴切换子页
      TimelineAdapter.kt / FeedAdapter.kt / SocialUserAdapter.kt
      auth/
        LoginFragment.kt          登录表单、加载/错误处理
        RegisterFragment.kt       注册表单、行内校验
        VerifyEmailFragment.kt    验证邮箱、重发冷却、刷新验证状态
        PasswordResetFragment.kt  中性确认的密码找回
        AuthHost.kt / AuthTexts.kt 页面导航契约、错误/配置文案
    util/
      ShareUtils.kt              ACTION_SEND / ACTION_VIEW + FileProvider
      Formatters.kt              大小、日期、时长、剩余时间格式化
  app/src/main/res/              布局、图标、主题、菜单
                                 values/strings.xml 中文，values-en/strings.xml English
                                 xml/locales_config.xml 应用内语言（en / zh-CN）
  app/src/test/java/...          LinkParserTest / VideoLibraryTest / CookieTextTest /
                                 AuthValidatorTest / AuthErrorCodesTest / HandleValidatorTest /
                                 TimelineGroupingTest / DownloadFailureClassifierTest 等
  firebase.json                  Firebase 模拟器端口与规则入口
firebase/firestore.rules         Lite 模式安全规则（粘贴到 Firebase 控制台）
cloud-backend/                   1.4.x 云端视频备份后端（2.0.0 不使用，保留备用）
```

设计要点：

- 下载在 `Dispatchers.IO` 执行，`StateFlow` 驱动 UI；下载会话由应用级控制器与前台服务
  持有，切换 Tab、旋转屏幕或退出 Activity 都不会丢失下载状态。
- 下载前先用 yt-dlp 获取信息（可取消），再进入下载阶段；完成后把标题、创作者、平台、
  时长与原链接写入应用内部的 `video_metadata.json`，视频库据此展示更易识别的卡片。
- 下载完成后，若已登录、已设置账号名且“分享到关注者”开启，客户端直接写入
  `users/{uid}/posts/{postId}`；失败只记录日志，不影响下载结果。
- 关注动态采用拉模式：读取关注列表（上限 500），分批并发读取每位作者最近 20 条动态，
  合并后按时间倒序展示；不需要服务端 fan-out 或云函数。
- 下载页内容最大宽度 600dp 并居中；视频库列数根据 `screenWidthDp` 计算（2/3/4/5 列），
  小屏可滚动，大屏/平板不会拉伸。
- 深色/浅色主题均由 `values` 与 `values-night` 颜色资源提供。

## 构建

环境：

- JDK 17+（本机使用 Android Studio 的 JBR 21）
- Android SDK Platform 36、Build Tools 36
- Gradle 8.13（项目已包含 Gradle Wrapper）
- AGP 8.13.0、Kotlin 2.0.21

```powershell
cd android-app
.\gradlew.bat clean :app:assembleDebug
.\gradlew.bat :app:testDebugUnitTest
```

产物：`app/build/outputs/apk/debug/app-debug.apk`。

仓库配置在 `settings.gradle.kts` 中使用阿里云镜像 + Google/Maven Central，便于国内网络构建；
如在其它网络环境，可删除镜像仓库。`local.properties` 中的 SDK 路径需按本机情况调整。

账号与关注动态需要 Firebase Lite 配置（见“VDL 账号（可选）→ 配置 Firebase Lite”）。
若 `local.properties` 中没有 `vdl.firebase.*`，构建仍会成功，只是安装包内的账号页显示
“Firebase 尚未配置”。代码中没有任何明文密钥或服务账号文件，运行时也不会打印密码或 ID token。

当前 `app/build.gradle.kts` 默认打入 `arm64-v8a / armeabi-v7a / x86_64` 三种 ABI；
如需更小的 arm64 包，把 `abiFilters` 改为仅 `arm64-v8a` 后重新构建。

## 验证情况

- 149 项 JVM 单元测试通过（21 个测试类）：链接识别与分享文本提取、标题解析、
  关键词/平台/日期筛选、Cookie 格式校验与平台状态识别、账号名校验、时间轴分组、
  下载失败分类与重试策略、X 格式选择、邮箱/密码校验、认证错误码映射，以及
  下载失败恢复路由、平台会话选择性移除、过期回调与重复重试守卫、
  缺失视频卡片恢复与去重等。
- `:app:compileDebugKotlin`、`:app:assembleDebug` 与 `:app:testDebugUnitTest` 均通过；
  `aapt2 dump badging` 确认两个安装包为 `versionCode 41 / versionName 2.4.1`，
  arm64 包仅含 `arm64-v8a`，通用包含三种 ABI。
- X 下载修复已用同版本 yt-dlp（2026.10.26）在桌面复验：同一链接的
  `b[ext=mp4]/b/bv*+ba` 选中 `http-2176`（1080×608，含 H.264 视频与 AAC 音轨），
  直链下载约 7.4 MB 成功；旧选择 `bv*+ba/b` 会走 37 个 HLS 分片并明显更慢。
- dex 检查确认不再包含 `CloudRepository`、`CloudUploadWorker`、`CloudApi`、
  `CloudPlayerActivity` 等旧云端视频类。
- Android 模拟器（API 36）历史验证仍适用于下载与本地视频库：下载页、错误与取消状态、
  视频库网格、空状态、搜索、平台+日期筛选弹窗、⋯ 菜单、删除确认、分享面板、
  Cookie 导入与语言切换均通过 UI 层级与截图验证。
- 2.0.0 的改动（移除云卡片、云端菜单项与 WorkManager 上传，下载完成直接发布动态，
  账号删除改为客户端清理）已通过编译和单元测试，尚未在设备上复验；
  需要真机完成“注册 → 设置账号名 → 下载 → 另一账号关注 → 动态出现”的端到端验证。
- 2.1.0 的“我的”Tab 由原设置页迁移而来：四个 Tab 的高亮/内容同步沿用 1.4.1 的单一状态
  机制，账号、语言与 Cookie 逻辑原样保留；已通过编译与单元测试，尚未在设备上做切换与
  语言重建的点击验证。
- 2.2.0 改用 ViewPager2 承载四个页面：页码与底部导航双向同步，分享链接通过
  `DownloadViewModel.pendingSharedLink` 传递；已通过编译与单元测试，左右滑动与嵌套滚动的
  实际手感尚未在真机上验证。
- 2.2.1–2.2.3 的时间轴子页滑动由 `SwipeToggleLayout` 在页面根部识别水平拖动并按方向回调，
  只观察不消费事件，纵向滚动、下拉刷新与点击不受影响。2.2.3 采用标准翻页方向：关注动态页
  向左滑进入我的下载、向右滑无响应；我的下载页向左滑调用 `openDownloadTab()` 回到下载 Tab、
  向右滑返回关注动态。停在时间轴时关闭外层 `ViewPager2` 的用户输入（子页仍可正常滚动），
  避免手势被外层抢先拦截。已通过编译、单元测试与双包构建，真机手感尚未验证。
- 2.2.4 的键盘适配：`MainActivity` 从 `adjustResize` 改为 `adjustNothing`，避免窗口整体
  随键盘缩小；键盘可见时隐藏底部 Tab 栏与分隔线，并把 `ime.bottom` 作为根布局底部内边距，
  让下载页内容抬到键盘上方。已通过编译、单元测试与双包构建，键盘弹出/收起时的实际
  布局表现尚未在真机上验证。
- 未配置 Firebase 的安装包会显示“Firebase 尚未配置”，下载与本机视频库保持可用。
- 关注动态为拉模式：关注 N 人时首屏发出 N 次 posts 查询（单次 20 条，并发 10），
  适合个人/小规模使用；大规模关注时首屏会变慢。
- 真实 Firebase 控制台配置、邮件实际送达与规则发布需要你按上方步骤操作；
  本地开发可用 Auth / Firestore 官方模拟器（端口 9099 / 8080）验证。

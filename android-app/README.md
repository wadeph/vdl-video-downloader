# VDL Android

把 Python 版 VDL 的下载能力搬到手机上的原生 Android 应用：内嵌 yt-dlp、Python 与 FFmpeg，
无需电脑或服务器，直接在手机上解析并下载视频。1.1.0 起加入可选的 VDL 邮箱账号体系
（Firebase Authentication），与 Instagram / YouTube / X 的平台登录互不影响。1.3.0 起，
登录用户下载的视频可以自动备份到私有云端视频库，并在其他设备同步（Firebase Storage +
Firestore + Cloud Functions；后端代码见 [`cloud-backend`](../cloud-backend/README.md)）。

1.3.1 是本次源码审查后的修复版（下载取消竞态、离线令牌刷新、云端删除近期认证等）；
1.3.2 修复切到后台时下载被取消的问题：下载由应用级前台服务承载，返回应用后状态仍在；
若进程仍被系统回收，会恢复为“下载已中断”并保留 URL/进度供重试。
1.3.3 让视频库页的云服务提示卡片在向下浏览时自动收起、向上滚动时重新展开。
1.3.4 在每个视频卡片下方显示点赞数；点赞数在下载时由 yt-dlp 读取，并随云端备份同步。
1.3.5 修复应用内登录 Instagram 后仍提示“需要登录或验证”的问题：内置 yt-dlp 升级到
2026.10.26，并在登录完成后自动保存 Cookie。1.3.6 修复下载恢复状态串扰、云请求无法随
任务取消、旧账号请求影响新账号、云端完成时未校验实际存储字节等问题；CLI 仅在确认视频
文件完整时判定成功，后端运行时改为 Node.js 22。1.3.7 修复 X 视频下载失败却提示网络错误的
问题：失效的 X Cookie 会先退回匿名请求重试，网络类失败会用 IPv4 再试一次，401/403 改为
明确提示登录或 Cookie 失效。1.3.8 起视频发布到系统媒体库 `Movies/VDL`，相册与文件管理器
可直接查看，卸载应用不再删除；旧版本下载的视频首次启动时自动迁移（Android 10 及以上）。
1.3.9 新增最左侧的“时间轴”Tab：按日期分组展示已下载的视频，每行右侧按钮直接分享文件。
1.4.0 新增社交：公开 @账号名、关注/关注者、找人关注，以及“关注动态”；下载并备份到云端后
自动分享给关注者（默认开启，可在个人主页关闭，可逐条删除；动态只含作品信息与原链接）。
1.4.1 修复启动时页面内容与底部 Tab 高亮不一致：冷启动固定“下载”，重建/后台恢复沿用上次 Tab。
1.4.2 安装包内置 Firebase 配置（项目 `vdl-download`），账号与社交入口不再显示“未配置”；
云端函数与规则仍需按 `cloud-backend/README.md` 部署。1.4.3 支持 Instagram 与 X 应用内登录
（自动保存 Cookie），YouTube 支持在应用内粘贴 Cookie 头或 cURL，不再需要传 cookies.txt 文件。
以上版本与 1.3.0 使用同一调试签名，可直接覆盖安装。

## 安装包

| 文件 | 适用设备 | 大小 |
| --- | --- | --- |
| [`VDL-1.4.3-arm64.apk`](../VDL-1.4.3-arm64.apk) | 绝大多数现代 Android 手机（arm64-v8a，推荐） | 约 64 MB |
| [`VDL-1.4.3.apk`](../VDL-1.4.3.apk) | 通用包（arm64-v8a / armeabi-v7a / x86_64） | 约 156 MB |

系统要求：Android 8.0（API 26）及以上。

APK 为 debug 签名，可直接侧载安装：

1. 把 APK 传到手机（USB、网盘或聊天工具均可）。
2. 在文件管理器中打开 APK，按提示允许“安装未知应用”。
3. 安装完成后打开“VDL 短片下载”。

> 如果 arm64 包提示“应用未安装/不兼容”，改用通用包。

SHA-256：

- arm64：`A435786C2D422779D3D61979D63578F0C9E4065EC1F366E08DDE7D8DF038D408`
- 通用：`59AF0AF33895474643BA2F4B923A37A94184B96319F77A3C7A303AAC86A98587`

> 这两个安装包**已内置 Firebase 配置**（项目 `vdl-download`）：账号注册/登录、云备份与
> 关注动态会在云端函数与规则部署完成后可用。1.4.1 及更早的安装包未内置配置，账号页会
> 显示“认证服务未配置”。

## 功能

- **下载页**：只保留一个主操作。紧凑头部（应用名 + 设置图标）位于安全区域顶部下方约 8% 处；
  标题、支持说明、链接输入框、下载按钮与“登录与账号”作为一个整体，在头部与底部导航之间
  垂直居中。链接输入框配有明确的“粘贴”按钮，输入内容后右侧常驻清除按钮。
- **分享接收**：在 Instagram、YouTube 或 X 中点“分享”，选择“下载到 VDL”。
  应用会先显示平台与规范化链接的确认弹窗；点“下载”后自动切换到下载页并开始下载，
  点“取消”则直接返回原应用。分享文本中的标题、正文和多余参数都能自动提取链接。
- **下载状态**：先显示“正在获取视频信息…”；解析后展示视频标题、创作者/平台、缩略图、
  进度与剩余时间，可随时取消。完成后停留在下载页，可点“查看”进入视频库；
  失败时给出具体原因，并提供重试或“打开登录与账号”；已下载的视频提示“已下载此视频”。
- **视频库**：3:4 预览卡片，带时长角标、最多两行标题、创作者 · 平台、下载时间与文件大小；
  标题与创作者支持搜索；筛选弹窗同时提供平台与下载时间；副标题显示视频数量与总占用。
- **卡片操作**：点卡片直接播放；标题旁的“⋯”菜单提供分享、查看原链接（没有原链接时自动隐藏）、
  删除视频。删除会二次确认，并一并移除源文件与本地索引。
- **登录与账号**：账号管理独立在设置页，分别显示 Instagram / YouTube / X 的连接状态；
  支持应用内登录 Instagram、导入电脑导出的 `cookies.txt`、移除 Cookie。
  Cookie 仅保存在应用内部，不占用下载主流程。
- **VDL 账号（可选）**：设置页的“我的账号”支持邮箱注册、登录、邮箱验证、密码找回、
  退出登录与删除账号。账号与视频平台 Cookie 完全独立；下载视频不需要注册。
  登录后，新下载完成的视频会自动排队上传到你的私有云端视频库；访客或未登录时的
  下载只留在本机，登录后可在卡片菜单里手动“备份到云端”。
- **云端视频库**：登录后视频库会把本机文件与云端记录合并为一张卡片，显示
  “等待上传 / 正在上传 / 已保存到云端 / 上传失败 · 重试 / 仅保存在本机”等状态；
  只有云端的视频带“仅云端”角标，可在线播放或“下载到本机”。云卡片显示已用空间 /
  账号配额。上传使用 WorkManager 后台上传（带前台通知与指数退避），失败保留本机文件，
  可随时重试；上传目标由后端预约，重复请求不会重复计费或产生重复记录。
- **云端删除与隐私**：卡片菜单区分“删除本机副本”“删除云端视频”；删除云端会二次确认
  并说明影响所有设备，本机文件保留。退出登录会清除本机云端缓存并取消上传任务，
  但不删除本机视频，也不会显示上一个账号的云端库。删除账号前会先清理云端对象与元数据。
- **语言切换**：设置页的“语言”支持 **English / 中文（简体）/ 跟随系统**，切换后整个界面
  （包括下载错误、账号与提示文案）立即更新；选择会持久保存，重启应用后仍然生效。
  使用 AndroidX AppCompat 的 per-app locale，并在 Android 13+ 通过 `localeConfig`
  接入系统的“应用语言”设置。
- **视觉统一**：紫色主色，选中 Tab 与筛选使用淡紫色；底部导航为“下载 / 视频库”。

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

- 应用内登录目前只针对 Instagram；YouTube / X 受限内容请使用 `cookies.txt`。
- Cookie 等同于登录凭证，请勿分享；应用只保存在本机内部存储，可在设置页随时“移除”。
- 保存时提示“未检测到登录会话”，说明登录或验证尚未完成；完成后再保存。
- 手机网络必须能访问对应平台；在受限网络中请先开启系统级 VPN/代理。

## VDL 账号（可选）

账号体系使用 [Firebase Authentication](https://firebase.google.com/docs/auth/android/manage-users)
的邮箱/密码登录，个人资料保存在 Firestore 的 `profiles/{uid}`。它与视频平台的登录状态、
Cookie 完全分离：下载受限内容仍然通过设置页的“视频平台登录（可选）”处理。

### 功能与行为

- 注册：邮箱、密码、确认密码；校验邮箱格式、密码强度（至少 8 位且含字母与数字）与两次输入一致。
  注册成功后发送验证邮件，并进入“验证邮箱”页，可重新发送或点“我已验证”刷新状态。
- 登录：显示加载状态并防止重复提交；错误凭据、网络失败、请求过多均有中文提示，
  失败后保留已输入的邮箱。
- 找回密码：输入邮箱后显示中性确认文案（不暴露邮箱是否注册），重置在邮件打开的页面完成。
- 我的账号：显示邮箱与验证状态，提供“重置密码”“退出登录”“删除账号”。
  删除需要二次确认；登录超过 5 分钟时会要求重新输入密码（近期认证），再删除认证记录与
  Firestore 个人资料。删除前还会先清理云端视频、缩略图与云端元数据；云端清理失败会中止
  账号删除并明确提示，避免账号已删而文件残留。
- 会话：由 Firebase SDK 持久化，重启应用保持登录；账号被删除/停用或令牌失效时自动回到未登录状态。
- 数据边界：本机只缓存 `uid / 邮箱 / 验证状态` 与云端视频库元数据，从不保存密码或令牌；
  退出登录或切换账号会清空账号缓存与云端库缓存、取消上传任务，但不删除本机视频文件。
- 云端归属：每个视频记录都归属于当前登录 uid；列表、播放、下载、删除与配额都由后端按
  `request.auth.uid` 校验，客户端不直接读写云端元数据或对象。

### 配置真实后端（账号 + 云端视频库）

未配置时账号页会显示“认证服务未配置”，视频库云卡片会显示“云服务未配置”；
**下载与本机视频库不受任何影响**。要启用账号与云端视频库：

1. 在 [Firebase 控制台](https://console.firebase.google.com/) 新建项目，添加 Android 应用，
   包名填 `com.vdl.android`。
2. Authentication → Sign-in method，启用“电子邮件/密码”。
3. 创建 Firestore 数据库（标准版）与 Cloud Storage 存储桶；升级到 **Blaze 计划**
   （Cloud Functions 部署与定时清理需要）。完整后端代码、数据库结构、规则与部署步骤见
   [`cloud-backend/README.md`](../cloud-backend/README.md)。
4. 部署后端：

   ```powershell
   cd cloud-backend
   npm install
   firebase login
   firebase use --add          # 选择你的项目
   npm run deploy              # functions + firestore rules/indexes + storage rules
   ```

   首次调用 API 时会自动创建 `config/limits` 默认值（单文件 500 MB、每用户 5 GB，
   可在控制台修改）。
   同时在 Firebase 控制台确认 Storage 桶名；新项目可能是
   `<projectId>.firebasestorage.app`，旧项目通常是 `<projectId>.appspot.com`。
5. 打开项目的 `google-services.json`，把 `api_key`、`mobilesdk_app_id`、`project_id`、
   `storage_bucket` 写入 `android-app/local.properties`（该文件已被 .gitignore 忽略）：

   ```properties
   vdl.firebase.apiKey=AIza...
   vdl.firebase.appId=1:1234567890:android:abcd...
   vdl.firebase.projectId=your-project-id
   vdl.firebase.storageBucket=your-project-id.appspot.com
   ```

   也可以改用环境变量 `VDL_FIREBASE_API_KEY` / `VDL_FIREBASE_APP_ID` /
   `VDL_FIREBASE_PROJECT_ID` / `VDL_FIREBASE_STORAGE_BUCKET`。
6. 重新构建并安装 APK。邮箱/密码登录不需要配置 SHA-1；只有在加入 Google/手机号登录时才需要。
7. 可在 Authentication → Templates 把验证邮件与重置邮件模板改成中文。
8. 客户端通过 Cloud Functions 的 Callable HTTPS 端点（默认 `us-central1`）访问后端；
   APK 内只有 Firebase 客户端配置，没有服务账号私钥或管理员密钥。

> 应用使用显式的 `FirebaseOptions` 初始化，不依赖 google-services Gradle 插件，
> 因此缺少配置时也能正常构建；配置只影响账号与云端视频库。

### 本地端到端验证（Firebase 模拟器）

```powershell
# 在 cloud-backend 目录：启动 Auth / Firestore / Storage / Functions
npx firebase-tools emulators:start --only auth,firestore,storage,functions --project demo-vdl
```

`local.properties` 使用模拟器配置后重新构建 debug 包：

```properties
vdl.firebase.apiKey=fake-api-key
vdl.firebase.appId=1:1234567890:android:abcdef123456
vdl.firebase.projectId=demo-vdl
vdl.firebase.storageBucket=demo-vdl.appspot.com
vdl.authEmulator=true
vdl.authEmulatorHost=10.0.2.2
```

`demo-` 前缀的项目不会连接真实后端；Android 模拟器通过 `10.0.2.2` 访问宿主机的
Auth 9099 / Firestore 8080 / Storage 9199 / Functions 5001。debug 包已允许明文流量，
仅用于本地模拟器。`vdl.authEmulator=true` 会同时启用这四个模拟器。
验证邮件与重置链接可在 Auth 模拟器的 `oobCodes` 接口或模拟器日志中获取。
**正式安装包不要保留 `vdl.authEmulator=true`**。

## 项目结构

```text
android-app/
  app/src/main/java/com/vdl/android/
    MainActivity.kt              双 Tab 容器（Fragment show/hide）
    ShareActivity.kt             分享目标：提取平台链接、确认后交给下载页
    SettingsActivity.kt          设置页：我的账号、语言切换、平台连接状态、Cookie 登录/导入/移除
    AccountActivity.kt           我的账号：邮箱、验证状态、重置密码、退出、删除
    AuthActivity.kt              登录 / 注册 / 验证邮箱 / 找回密码容器
    CookieLoginActivity.kt       应用内 Instagram 登录、WebView Cookie 捕获
    CloudPlayerActivity.kt       云端视频播放（申请短期 URL + VideoView）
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
      VideoFilter.kt             关键词 / 平台 / 日期筛选（纯函数，含云端合并条目）
      LibraryEntry.kt            本机 + 云端合并卡片与上传状态（可单测）
      CookieStore.kt             cookies.txt 存储、导入与移除
      CookieText.kt              Cookie 格式校验、平台状态识别、WebView Cookie 转 Netscape
    cloud/
      CloudApi.kt                Callable HTTPS API 客户端（Bearer ID token）
      CloudRepository.kt         云端库同步、缓存清理、上传调度、播放/下载/删除
      CloudUploadScheduler.kt    WorkManager 任务、进度与状态映射
      CloudUploadWorker.kt       哈希/缩略图/后台上传/完整性确认/重试
      CloudLibraryCache.kt       离线元数据缓存（退出登录时删除）
      CloudModels.kt             云端 API 模型、错误与上传状态
      CloudTexts.kt              云端错误/状态的中英文文案映射
    download/
      YtDlpEngine.kt             yt-dlp/FFmpeg 初始化、信息获取、下载、更新、错误映射
      DownloadViewModel.kt       下载状态机、协程、视频列表 StateFlow
      DownloadUiState.kt         获取信息/下载/成功/已存在/取消/失败状态
    ui/
      DownloadFragment.kt        下载输入、粘贴/清除、信息与进度状态卡
      LibraryFragment.kt         搜索、平台+日期筛选、云卡片、合并菜单、分享/播放/删除
      VideoAdapter.kt            3:4 卡片、同步状态、仅云端角标 + Coil 缩略图
      auth/
        LoginFragment.kt          登录表单、加载/错误处理
        RegisterFragment.kt       注册表单、行内校验
        VerifyEmailFragment.kt    验证邮箱、重发冷却、刷新验证状态
        PasswordResetFragment.kt  中性确认的密码找回
        AuthHost.kt / AuthTexts.kt 页面导航契约、错误/配置文案
    util/
      ShareUtils.kt              ACTION_SEND / ACTION_VIEW + FileProvider
      Formatters.kt              大小、日期、时长、剩余时间格式化
  app/src/main/res/              布局（下载页/视频库/卡片/筛选弹窗/设置页/账号/登录注册）、图标、主题、菜单
                                 values/strings.xml 中文，values-en/strings.xml English
                                 xml/locales_config.xml 应用内语言（en / zh-CN）
  app/src/test/java/...          LinkParserTest / VideoLibraryTest / CookieTextTest /
                                 AuthValidatorTest / AuthErrorCodesTest / CloudLibraryMergeTest
  firebase.json                  Firebase 模拟器端口与规则入口
  firestore.rules                profiles/{uid} 的安全规则
cloud-backend/                   Cloud Functions、云端规则、部署配置与集成测试
```

设计要点：

- 下载在 `Dispatchers.IO` 执行，`StateFlow` 驱动 UI；`ViewModel` 为 Activity 作用域，
  切换 Tab 或旋转屏幕不会丢失下载状态。
- 下载前先用 yt-dlp 获取信息（可取消），再进入下载阶段；完成后把标题、创作者、平台、
  时长与原链接写入应用内部的 `video_metadata.json`，视频库据此展示更易识别的卡片。
- 下载页内容最大宽度 600dp 并居中；视频库列数根据 `screenWidthDp` 计算（2/3/4/5 列），
  小屏可滚动，大屏/平板不会拉伸。
- 云端上传使用 WorkManager：每个文件一个唯一任务，WorkManager 负责后台调度与指数退避；
  Worker 计算 SHA-256、预约配额、上传视频/缩略图，最后由后端校验大小与哈希后才标记完成。
- 视频库用 `LibraryMerger` 把本机 `cloudId` / `remoteId` 与云端记录合并；只有云端记录的
  卡片显示“仅云端”，本机文件存在时可直接离线播放。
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

账号与云端视频库需要 Firebase 配置（见“VDL 账号（可选）”“配置真实后端”）。
若 `local.properties` 中没有 `vdl.firebase.*`，构建仍会成功，只是安装包内的账号页显示
“认证服务未配置”、视频库云卡片显示“云服务未配置”。代码中没有任何明文密钥或服务账号
文件，运行时也不会打印密码、ID token 或签名 URL。

当前 `app/build.gradle.kts` 默认打入 `arm64-v8a / armeabi-v7a / x86_64` 三种 ABI；
如需更小的 arm64 包，把 `abiFilters` 改为仅 `arm64-v8a` 后重新构建。

## 验证情况

- 67 项 JVM 单元测试通过（YouTube / Instagram / X 链接识别、分享文本链接提取、
  标题解析与“Video by”回退、关键词/平台/日期筛选、Cookie 格式校验与平台状态识别、
  邮箱/密码校验 9 项、认证错误码映射 6 项，以及本机/云端合并与上传状态 9 项）。
- Android 模拟器（API 36）：下载页、错误与取消状态、视频库网格、空状态、搜索、
  平台+日期筛选弹窗、筛选空状态、⋯ 菜单、删除确认、分享面板均通过 UI 层级与截图验证。
- 下载页布局已验证：头部按可用高度 8% 下移；内容组上下留白分别约 556px / 557px；
  较短屏幕（1080×1800）下留白约 280px / 281px；键盘打开时底部导航保持在键盘上方，
  输入框与“下载视频”同时可见，内容仍可滚动。系统状态栏/导航栏通过 WindowInsets 适配。
- 分享流程已验证：系统分享面板显示“下载到 VDL”；Instagram Reel、YouTube Shorts 与
  X 链接均能提取并显示确认弹窗；确认后自动预填链接并进入下载状态；无链接文本会提示
  “无法识别分享内容”；应用停留在视频库时收到分享会自动切回下载页。
- 删除流程已验证：删除后源文件消失、`video_metadata.json` 对应条目移除、
  视频计数与占用统计更新、空状态显示正常。
- 设置页 Cookie 流程已验证：导入测试 `cookies.txt` 后 Instagram / YouTube / X 分别显示
  “已连接”，移除确认后状态回到“未连接”并删除文件。
- 应用内登录页已成功加载 Instagram 登录表单；WebView 捕获到 6 个匿名 Cookie，
  `sessionid` 检测与保存拦截正常。未使用真实账号完成最终登录，需用户自行登录验证。
- 视频信息获取阶段会在模拟器上等待网络；点击“取消”可立即回到“已取消下载”并显示“重试”。
  本机模拟器无可用外网，完整下载未在该环境跑完；手机网络可正常访问平台时即可完成。
- X 链接规范化（x.com / twitter.com / mobile 与短链拒绝）通过单元测试。
- VDL 账号流程已在 Firebase Auth / Firestore 官方模拟器上端到端验证：
  注册并发送验证邮件 → 打开验证链接 → “我已验证”刷新为已验证 → 退出 → 登录 →
  强制停止应用后仍保持登录 → 密码重置（通过邮件链接完成）→ 用新密码登录 →
  切换第二个账号（本机缓存只保留新 uid/邮箱/验证状态）→ 删除账号（认证记录与
  `profiles/{uid}` 同时消失）→ 服务端删除用户后回到应用自动变为未登录并清空缓存。
- 表单与错误提示已验证：空邮箱/密码/确认密码、密码少于 8 位、两次密码不一致、
  重复邮箱（“该邮箱已注册”）、错误密码（“邮箱或密码不正确”且保留已输入邮箱）。
- 登录/注册页在键盘弹出时仍可滚动，主要按钮位于键盘上方且不被遮挡；
  表单组在头部与底部之间垂直居中。
- 未配置 Firebase 的安装包会显示“认证服务未配置”与“云服务未配置”，下载与本机视频库保持可用。
- 语言切换已验证：设置页选择 English 后，下载页、设置页、错误提示与底部导航全部切换为英文；
  选择 中文（简体）后切回中文；强制停止应用再启动，所选语言仍然保留。
  中文与英文资源共 297 项，名称完全对齐；链接校验、下载组件与云端错误也已改为可本地化文案。
- 云后端集成测试已在 Auth / Firestore / Storage / Functions 官方模拟器上通过
  （`cloud-backend/test/integration.mjs`）：预约→上传→完整性确认→列表→播放 URL 拉取真实字节；
  错误大小被 Storage 规则拒绝；重复 begin/finalize 不重复计配额；两用户隔离；
  单文件与配额上限；删除对象/文档/用量；退出登录与非法 token；账号删除前的云端清理。
- Android 云端流程已在 API 36 模拟器验证：登录后云卡片显示 `0 B / 5.4 GB · 0 videos`；
  已有本机视频“备份到云端”依次显示“等待上传”→“已保存到云端”，云卡片用量更新；
  上传完成后本机与云端合并为一张卡片，无重复条目；删除本机副本后变为“仅云端”卡片，
  可在线播放（系统 MediaPlayer 通过后端签发的 URL 成功解码 1080×1920 视频）；
  “下载到本机”恢复文件并重新合并；删除云端视频后对象、Firestore 记录与用量归零，
  本机文件保留；第二个账号登录后云端库为 0、看不到第一个账号的云端视频；
  退出登录后云卡片恢复为“登录”状态、云端缓存与账号缓存被清空，本机视频仍在。
- 未完成真机弱网长时中断下载的复现；后端已验证重复预约/确认幂等，Android WorkManager
  在网络失败时返回 `retry` 并按指数退避重试，本机文件在失败时始终保留。
- 图标安全区已验证：自适应图标前景缩放到画布的 52%，在桌面/应用信息页渲染时
  白色图形完整居中，四周留白约 14–25px（以实测 122px 可见图标为基准），不再被图标遮罩裁切。
- 真实 Firebase 项目的部署、Blaze 计费、V4 签名 URL、邮件实际送达、控制台模板与配额
  无法在本机验证；上述流程已用官方模拟器覆盖同一套 SDK/HTTP 调用，生产环境签名 URL
  需要按 `cloud-backend/README.md` 部署后由真实项目签发。

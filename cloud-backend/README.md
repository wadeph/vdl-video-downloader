# VDL 云后端

> **2.0.0 起停用**：Android 应用已改为 Firebase Lite（仅 Authentication + Firestore，
> 客户端直连 + 安全规则），不再包含云端视频库，也不需要部署本目录的 Cloud Functions
> 或 Storage。本目录代码保留在仓库中，供以后恢复云端视频备份时参考/启用；
> 当前版本的配置步骤见 [`android-app/README.md`](../android-app/README.md#配置-firebase-lite账号--关注动态)。

VDL 的私有云端视频库后端，与现有 Android 应用的 Firebase 账号体系共用同一个项目：

- **Firebase Authentication**：沿用邮箱/密码账号、邮箱验证、密码重置与会话持久化。
- **Cloud Firestore**：保存视频元数据、归属（uid）、对象路径、用量与配额。
- **Cloud Storage for Firebase**：保存视频原文件与缩略图（私有对象，客户端不可直读）。
- **Cloud Functions v2 (Node.js 22 / TypeScript)**：提供预约、确认、列表、播放签名、删除、
  用量查询和账号云端数据清理 API；所有操作在服务端校验 `request.auth.uid`。
- **Android WorkManager**：客户端后台排队上传；Firebase Storage SDK 使用 resumable upload。

选择 Firebase 的原因：应用已经使用 Firebase Auth（显式 `FirebaseOptions` 初始化，无
`google-services` 插件），继续使用同一身份体系可以避免第二套账号、第二套会话和跨服务
令牌同步；Firestore 适合按 uid 隔离的元数据与事务配额，Cloud Storage 提供持久对象存储，
Cloud Functions 则把管理凭据完全留在服务端。

> 平台 Cookie（Instagram / YouTube / X）仍然只保存在手机上，不经过本后端。
> 下载仍在手机本地由 yt-dlp 完成，后端只接收下载完成的视频文件。

## 目录

```text
cloud-backend/
  src/
    index.ts                     Cloud Functions 导出与区域配置
    firebase.ts                  Admin SDK（仅服务端）
    config.ts                    config/limits 读取与默认值
    errors.ts / validation.ts    参数校验、路径与对象命名
    media.ts                     短期签名 URL / 模拟器 token / 按对象版本删除
    usage.ts                     用量与文档路径
    functions/
      beginUpload.ts             预约配额、创建 pending 元数据
      finalizeUpload.ts          校验对象大小/SHA-256、结算配额、标记 available
      getLibrary.ts              返回本人云端视频库与用量
      getMediaUrl.ts             校验归属后签发短期播放 URL
      deleteVideo.ts             删除对象 + 文档 + 释放配额（幂等）
      deleteAccountCloudData.ts  删除账号前清理全部云端数据
      cleanupStaleUploads.ts     定期清理超时预约
  firestore.rules                云端元数据拒绝客户端直读/直写
  storage.rules                  仅允许本人按预约写入视频/缩略图，拒绝直读
  firestore.indexes.json         清理任务所需索引
  firebase.json                  Functions / Firestore / Storage / Emulator 配置
  .env.example                   环境变量模板
  test/unit.test.mjs             参数与文件名单元测试
  test/integration.mjs           模拟器端到端测试
```

## 数据模型

### `users/{uid}/videos/{videoId}`

`videoId` 是视频文件 SHA-256 的前 32 位小写十六进制。同一文件重试上传会得到同一个
文档和对象路径，因此重试不会重复计费。

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `ownerUid` | string | 归属用户；服务端每次操作都与登录 uid 比对 |
| `videoId` | string | 32 位十六进制内容 ID |
| `sha256` | string | 完整文件哈希，`finalizeUpload` 校验 |
| `verifiedSha256`, `storageGeneration` | string | 后端实际流式计算通过的哈希与对应的不可变对象版本 |
| `status` | string | `pending_upload` / `available` / `deleting` |
| `fileName` | string | 原始下载文件名，用于本机副本命名 |
| `title`, `creator`, `platform` | string | 视频展示信息 |
| `durationSeconds` | number | 时长 |
| `webpageUrl`, `sourceId` | string | 平台原链接与平台内 ID |
| `sizeBytes` | number | 预约与对象大小，Storage 规则要求写入大小一致 |
| `contentType` | string | 与受支持扩展名匹配的规范视频 MIME 类型 |
| `storagePath` | string | `users/{uid}/videos/{videoId}/original.<ext>` |
| `thumbnailPath` | string? | `users/{uid}/thumbnails/{videoId}`（contentType `image/jpeg`） |
| `maxThumbnailBytes` | number | 预约时保存的缩略图大小上限，供 Storage 规则校验 |
| `thumbnailToken` | string? | 兼容旧记录；生产环境不再使用永久下载 token |
| `downloadedAt` | number | 客户端下载时间（毫秒） |
| `createdAt`, `updatedAt`, `completedAt` | timestamp | 服务端时间 |
| `deletionId`, `deletionPreviousStatus`, `deletionObjects` | optional | 删除墓碑、原配额状态与待删除对象的精确 generation，供安全重试 |

### `users/{uid}/meta/usage`

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `usedBytes` | number | 已确认视频总大小 |
| `reservedBytes` | number | 待上传预约总量，防止并发超额 |
| `updatedAt` | timestamp | 最近变更 |

### `users/{uid}/meta/accountDeletion`

删除账号前由后端写入的终态门禁，含 `status: "deleting"` 与 `startedAt`。
文档存在时，预约、Storage 视频/缩略图写入和上传确认均被拒绝，防止其他设备在清理期间新增云端数据。
门禁在超时重试及随后 Firebase Auth 删除期间保留；若身份账号删除失败，用户应重试完成账号删除。
此接口是账号删除流程的一部分，不是“清空云端后继续使用”的接口。客户端不能自行解除门禁。

### `config/limits`

仅 Admin SDK 可读写；首次调用 API 时自动创建默认值：

```json
{
  "maxFileBytes": 524288000,
  "maxThumbnailBytes": 5242880,
  "userQuotaBytes": 5368709120,
  "playbackUrlTtlMinutes": 60,
  "staleUploadMinutes": 1440,
  "libraryPageSize": 300,
  "feedPageSize": 30,
  "maxFollowing": 2000,
  "maxFeedFanout": 5000
}
```

### 社交（关注与动态）

| 路径 | 说明 |
| --- | --- |
| `profiles/{uid}` | 在原有邮箱字段基础上增加 `handle`、`handleLower`、`displayName`、`bio`、`shareToFollowers`（默认开启）、`followersCount`、`followingCount`、`postsCount` |
| `handles/{handleLower}` | 账号名唯一预约，文档 ID 即小写账号名，供前缀搜索 |
| `follows/{followerUid}_{followeeUid}` | 关注关系，文档 ID 由双方 uid 决定，天然去重 |
| `users/{uid}/posts/{postId}` | 自己分享过的动态，`postId` 等于云端 `videoId` |
| `users/{uid}/feed/{postId}` | 关注动态的 fan-out 副本，按 `sharedAt` 倒序分页 |

动态只保存作品信息（标题、创作者、平台、点赞数、原链接、封面原图 URL）与分享时间，
不包含 `storagePath`、签名 URL 或任何云端文件地址；关注者点开的是平台原帖。
`finalizeUpload` 在视频变为 `available` 后按 `shareToFollowers` 自动发布并 fan-out；
分享失败只记录日志，不影响上传结果（可用 `shareToFeed` 重试）。
`deleteVideo` 会同时删除对应动态与所有 feed 副本，`deleteAccountCloudData` 会清理动态、
feed、关注关系、账号名预约与资料文档。

可在 Firebase 控制台修改 `config/limits` 以调整单文件上限、每用户配额、播放 URL
有效期、超时预约清理时间和单次列表数量。修改后最多 60 秒生效。单文件上限与配额在
`beginUpload` 事务中校验；Storage 规则要求实际对象大小与预约的 `sizeBytes` 完全一致，
规则同时要求对象路径与预约的 `storagePath` 完全一致，不能用同一预约写入其他扩展名的副本。
缩略图上限在预约时保存为 `maxThumbnailBytes`（默认 5 MB），规则按该值校验；
视频确认完成后不再接受客户端覆盖视频或缩略图。

## API（Cloud Functions Callable）

除特别说明外，全部要求 Firebase ID token。客户端不直接读写 `users/**` Firestore 文档，
也不直接读取 Storage 对象。Android 端使用同一 Callable HTTPS 协议（`POST /{project}/{region}/{name}`，
Body `{"data": ...}`，Header `Authorization: Bearer <ID token>`），不依赖 Functions Android SDK
的 FCM instance-id 上下文，因此 fake API key 的本地模拟器也能测试。

### `beginUpload`

请求：`videoId, sha256, fileName, title, creator, platform, durationSeconds,
webpageUrl, sourceId, sizeBytes, contentType, downloadedAt`

- 校验 `videoId == sha256[0..32]`、文件类型、大小、URL 和配额。
- 数值参数必须是 JSON 安全整数；不接受字符串、布尔值、数组或小数。
  扩展名必须受支持，显式传入的 MIME 类型必须与扩展名匹配。
- 事务内 `reservedBytes += sizeBytes`，创建/复用 `pending_upload` 文档。
- 同一 `videoId` 且大小/哈希一致时直接复用预约；已 `available` 时返回
  `alreadyAvailable=true`。
- 已完成的记录也必须匹配完整 SHA-256 和大小；只匹配 ID 前缀不能误报备份成功。
- 返回 `uploadPath`、`thumbnailPath`、`usage`、`limits`。
- 配额不足返回 `resource-exhausted`；超过单文件限制返回 `invalid-argument`。

### `finalizeUpload`

请求：`videoId`

- Admin SDK 读取对象元数据，校验 `size == sizeBytes` 且 `customMetadata.sha256 == sha256`。
- 后端按对象 generation 流式读取实际文件并计算 SHA-256，不能依赖上传者提供的哈希元数据。
  内存只保留当前数据块，不会一次性加载整个视频；确认前再次检查对象版本和预约的创建身份。
  已验证的相同版本重试不会重复读取整个文件；旧记录在再次确认时会补充真实校验结果。
- 校验缩略图存在、类型为 `image/*`、大小不超过限制。
- 事务内把预约转为已用：`reservedBytes -= size; usedBytes += size`，状态改为 `available`。
- 重复调用幂等，不会重复计数。

### `getLibrary`

返回当前用户一页 `videos`（按 `downloadedAt` 与文档 ID 倒序）、`usage`、`limits` 与
`nextCursor`。第一页传入 `{}`；后续请求传入 `{"cursor": <上一页的 nextCursor>}`。
游标形如 `{"downloadedAt": 1700000000000, "videoId": "32位十六进制ID"}`；
`nextCursor: null` 表示没有更多结果。客户端应拉取全部页后再替换本地缓存，避免丢失旧视频。
生产环境的缩略图与视频均返回短期 V4 签名 URL；本地模拟器使用 token URL。
读取旧缩略图时会撤销其永久下载 token。平台公开缩略图仅作为没有上传缩略图时的回退。

### `getMediaUrl`

请求：`videoId`。校验归属与 `available` 后签发短期只读 URL（默认 60 分钟）。
新确认视频的生产播放 URL 绑定已验证的 generation，不能读到后来替换的同路径内容。
本地模拟器返回 Storage Emulator token URL；生产环境使用 V4 签名 URL。
用户传入别人的 `videoId` 时只会查询自己路径下的文档，返回 `not-found`。

### `deleteVideo`

请求：`videoId`。先在事务中把记录标记为 `deleting`，阻止继续上传/确认；
持久保存对象 generation 后按该版本删除文件，再在事务中删除文档并释放原先的
`usedBytes` 或 `reservedBytes`。重复请求不会重复释放配额，延迟请求不会删除同路径的新对象。
对象删除失败时保留删除墓碑，用户重试或定时清理均可继续处理。
超时预约清理在领取删除任务的同一事务中重新检查状态和时间，保护刚恢复或完成的上传。

### `deleteAccountCloudData`

先写入账号删除门禁，再分批调用安全的 `purgeVideo` 清理视频/缩略图和元数据。
每条记录只释放它自身的用量，不会按旧快照把共享配额计数强制清零。
失败会保留门禁及删除墓碑，重试可继续清理；清理成功后门禁仍然保留，直到账号删除完成。
应用应先要求用户重新验证身份，再调用此接口，最后删除 Firebase Auth 账号。
后端同时检查 ID token 的 `auth_time`：超过 5 分钟的会话会返回 `failed-precondition`，
因此旧设备上的长期会话不能直接删除云端数据。重新验证不会改写已缓存的 ID token，
Android 客户端在调用此接口前会强制刷新 token；重新验证失败或离线时不会写入门禁。

### 社交接口

| 函数 | 请求 | 说明 |
| --- | --- | --- |
| `setProfile` | `handle`, `displayName`, `bio?`, `shareToFollowers?` | 事务预约账号名，返回最新资料字段 |
| `getUserProfile` | `uid` 或 `handle` | 公开资料 + 关注状态，永远不含邮箱 |
| `searchUsers` | `query`（≥2 字符） | 按账号名前缀搜索，最多 20 条 |
| `follow` / `unfollow` | `uid` | 事务维护关系与双方计数；拒绝关注自己、超过 `maxFollowing` |
| `getFeed` | `cursor?` | 关注动态分页，按 `sharedAt` 倒序 |
| `getMyPosts` | `cursor?` | 自己分享过的动态分页 |
| `getFollowList` | `mode`(`followers`/`following`), `uid?`, `cursor?` | 关注者/关注中列表，附 `isFollowing` |
| `deletePost` | `postId` | 仅作者本人；同时清理所有关注者 feed 副本 |
| `shareToFeed` | `videoId` | 手动重试分享；关闭分享开关时不发布 |

## 安全模型

1. **Firestore**

```javascript
match /users/{uid}/{document=**} { allow read, write: if false; }
match /config/{document=**} { allow read, write: if false; }
```

客户端完全没有云端元数据直读/直写权限；列表、播放、删除全部经 Functions。

2. **Storage**

- 所有人 `read: false`；正式环境的视频与缩略图通过服务端返回的短期签名 URL 访问。
- 视频写入必须同时满足：登录 uid 与路径 uid 一致、`contentType` 为 `video/*`、
  对象路径与预约的 `storagePath` 完全一致、大小与 `beginUpload` 预约的 `sizeBytes` 完全一致、
  预约状态为 `pending_upload`。
- 缩略图写入必须属于本人、路径与预约一致、大小不超过预约的 `maxThumbnailBytes`、
  类型为 `image/*`，且对应视频仍为 `pending_upload`。
- 视频和缩略图写入还要求不存在账号删除门禁。Storage 规则仅访问预约和门禁两个 Firestore 文档。

3. **归属**

Functions 的每个查询路径都由 `request.auth.uid` 拼接，绝不接受客户端传入的 uid；
每次读写都再次比对 `ownerUid`。因此改 ID/URL 无法访问他人文件。

4. **凭据**

Admin SDK 只在 Cloud Functions 运行时使用默认服务账号。Android 包内只有 Firebase
客户端配置（项目 ID、API key 等公开标识），没有服务账号私钥、管理员 token 或
Storage 管理密钥。

## 本地开发与集成测试

前置：JDK 21、Node.js 22、Firebase CLI。

```powershell
cd cloud-backend
npm install
Copy-Item .env.example .env
# .env 中 VDL_STORAGE_BUCKET=demo-vdl.appspot.com，STORAGE_EMULATOR_HOST=127.0.0.1:9199

npm run build
npm run test:unit

# 启动 Auth 9099 / Firestore 8080 / Storage 9199 / Functions 5001 并执行端到端测试
npm run test:integration
```

`test/integration.mjs` 覆盖：

- 预约 → 上传 → 完整性确认 → 列表 → 播放 URL 拉取真实字节；
- 错误大小的上传被 Storage 规则拒绝；
- 重复 `beginUpload` / `finalizeUpload` 不重复计配额；
- 已完成 ID 的完整哈希/大小冲突被拒绝；伪造 SHA 元数据但字节不同的同大小文件不能确认；
- 两个用户隔离：B 的列表为空，B 调用 A 的播放/删除返回 `not-found`，
  B 无法写入 A 的 Storage 路径，双方都无法直读 Firestore；
- 超出单文件限制与配额；
- 删除云端视频后对象、文档、用量同步减少；
- 预约不能写入其他扩展名的副本；缩略图大小限制与确认后不可覆盖；
- 过期候选恢复/完成后不会被误清理，删除墓碑可恢复，旧对象版本/旧墓碑不影响新上传；
- 多页列表完整返回，下载时间相同的视频也不会重复或遗漏；
- 账号清理中其他设备无法预约、覆盖对象或确认上传；清理可恢复且不按旧快照重置配额；
- 退出登录后 API 返回 `unauthenticated`，非法 token 被 401/403 拒绝；
- 删除账号前清理全部云端数据。

Android 模拟器联调时，模拟器通过 `10.0.2.2` 访问宿主机；`local.properties` 中启用
`vdl.authEmulator=true` 会同时把 Auth / Firestore / Storage / Functions 指向模拟器。

## 部署

1. 创建 Firebase 项目并添加 Android 应用 `com.vdl.android`。
2. Authentication → Sign-in method → 启用“电子邮件/密码”。
3. 创建 Firestore 数据库（标准版）；创建 Storage 存储桶。
4. 升级到 **Blaze（按量付费）计划**：部署 Cloud Functions 与定时清理函数需要 Blaze；
   Storage 超出免费额度、Firestore 读写超出免费额度也会产生费用。
5. 安装并登录 CLI：

   ```powershell
   npm install -g firebase-tools
   firebase login
   ```

6. 在 `cloud-backend` 中绑定项目并部署：

   ```powershell
   firebase use --add           # 选择项目，别名例如 prod
   npm run build
   firebase deploy --only firestore:rules,firestore:indexes,storage,functions
   ```

   `firebase.json` 已配置 Functions（`nodejs22`，`us-central1`）、Firestore 规则/索引、
   Storage 规则；`predeploy` 会自动构建 TypeScript。

   Node.js 20 已于 2026-10-30 停止接受新部署，运行时与 `package.json` 的 engines 均使用 22。
   部署包显式排除本地 `.env*`、日志、依赖目录及测试文件；构建后的 `lib/` 保留用于运行。
   [Google Cloud 运行时支持时间表](https://docs.cloud.google.com/functions/docs/runtime-support)。

7. 确认 `config/limits` 已生成（第一次调用 API 会自动写入），或在控制台按上面的
   JSON 修改。若修改 `maxFileBytes` / `userQuotaBytes`，无需重新部署。
8. 在 `android-app/local.properties` 配置：

   ```properties
   vdl.firebase.apiKey=...
   vdl.firebase.appId=...
   vdl.firebase.projectId=...
   vdl.firebase.storageBucket=<bucket>
   ```

   `storageBucket` 必须与后端 `VDL_STORAGE_BUCKET` 一致。旧项目通常是
   `<projectId>.appspot.com`，新项目可能是 `<projectId>.firebasestorage.app`。
9. 重新构建 Android 包并安装。

### 环境变量

生产环境通常不需要额外环境变量；Cloud Functions 自动注入项目凭据。`VDL_STORAGE_BUCKET`
用于覆盖默认桶名；`STORAGE_EMULATOR_HOST` 仅用于本地模拟器，部署时不要配置。
最终以 `.env.example` 为准，不要把真实服务账号私钥写入仓库或 APK。

### 费用参考

- Cloud Functions：按调用次数、CPU/内存时长计费；Blaze 计划包含免费额度。
- Cloud Storage：按存储量、下载流量计费；免费额度较小，视频库容易超出。
- Firestore：按读写次数与存储计费；小文档元数据通常很低。
- Firebase Auth：邮箱/密码登录在免费额度内通常足够。
- 计费与配额以 Firebase 控制台/Google Cloud 账单为准。

## 已实现 / 已验证 / 仍需配置

**已实现（代码）**

- 上述全部 Functions、Firestore/Storage 规则、索引、部署配置、环境变量模板。
- Android 端 WorkManager 后台/前台上传、进度、指数退避、重复上传去重、
  完整性确认、失败保留本机文件、显式“备份到云端”、离线元数据缓存、
  云端播放、下载本机副本、分离删除本机/云端、退出登录清理缓存。

**已在本地模拟器验证**

- `npm run test:unit`：11 项流式完整性、数值/类型校验、分页游标、文件名及近期认证测试通过。
- `npm run test:integration` 在 Auth / Firestore / Storage / Functions 官方模拟器通过：
  预约→上传→完整性确认→列表→播放 URL 拉取真实字节；错误大小被 Storage 规则拒绝；
  重复 begin/finalize 不重复计配额；两个用户隔离（B 列表为空、B 调播放返回 not-found、
  B 删除不生效、B 无法写 A 的 Storage 路径、双方无法直读 Firestore）；单文件/配额上限；
  删除对象/文档/用量；退出登录与非法 token；账号删除前的云端清理。
- Android 模拟器（API 36）已验证：登录后云卡片显示用量；已有本机视频“备份到云端”；
  上传状态“等待上传”→“已保存到云端”；本机/云端合并为一张卡；删除本机副本后变“仅云端”；
  云端播放；下载到本机；删除云端后对象/文档/用量归零；第二个账号看不到第一个账号的云端库；
  退出登录后缓存清空、本机文件保留。

**仍需你的云账号配置**

- 创建真实 Firebase 项目、启用 Auth/Firestore/Storage、升级 Blaze 并执行部署；
- 真实项目下的 V4 签名 URL（模拟器使用 Storage Emulator token URL，生产使用
  `getSignedUrl`；请确认函数运行账号具备签名所需权限）；
- 邮箱验证/重置邮件的实际送达与配额；
- 生产级监控、备份、账单告警与日志保留（本仓库未配置）；
- 如需自定义域名或跨区域，调整 Cloud Functions region 与客户端 `baseUrl()`。

## 已知限制

- 上传在进程被杀后由 WorkManager 重试；Firebase Storage SDK 的 resumable upload
  在进程存活时支持断点续传，进程重启后会从同一对象路径重新上传，仍然幂等。
- 生产环境视频和缩略图均使用短期签名 URL；已有永久缩略图 token 会在访问时撤销，
  从未再访问的旧对象需由管理员单独迁移/撤销 token。
- `getLibrary` 单次最多返回 `libraryPageSize` 条（默认 300），客户端通过 `nextCursor` 继续拉取。
- 定时清理需要 Blaze 计划；未部署定时函数时，未完成预约会占用配额直到手动清理。
- 首次确认会在云端读取一遍视频以计算实际 SHA-256，会增加对象读取与函数运行时间。
  `finalizeUpload` 使用 256 MiB 内存、最长 540 秒；应与对象存储就近部署并验证最大文件的耗时。
- 安全删除使用对象 generation 与生产环境原子的 `ifGenerationMatch` 条件。
  Firebase Storage 模拟器的 DELETE 路由会忽略这些查询条件；测试通过显式 generation
  预检查验证已替换对象不被删除，但不能代替生产环境对原子前置条件竞态的验证。
- 平台 Cookie 仍只在手机本地；本后端不执行平台下载，也不接收 Cookie。

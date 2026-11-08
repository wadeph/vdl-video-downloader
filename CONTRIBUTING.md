# 协作规范

本仓库由人类维护者与多个 AI 助手共同开发。GitHub 是唯一协作点：所有改动都必须先进入
分支，再通过 Pull Request 合入 `main`。请勿直接向 `main` 推送，也不要让两个助手共用同一份
本地工作目录。

## 分支约定

| 用途 | 命名示例 |
| --- | --- |
| 日常功能 / 修复 | `ai/trae/<topic>`、`ai/chatgpt/<topic>` |
| 待发布整合 | `release/<version>`，如 `release/1.3.7` |
| 评审分支 | `fix/<topic>-<date>` |

- 一个任务一个分支，分支名用小写与连字符，带上日期更利于区分。
- 分支合入后删除；需要保留时在 PR 里说明。
- `main` 保持可发布状态：能构建、能通过测试。

## 每次改动的标准流程

开工前先同步，避免在过期代码上工作：

```powershell
git fetch origin
git switch main
git pull --ff-only
git switch -c ai/<agent>/<topic>
```

提交前：

```powershell
git fetch origin
git rebase origin/main        # 把自己的提交放到最新 main 之上
git diff --check
# 运行受影响的测试（见下）
```

交付时：

```powershell
git push -u origin ai/<agent>/<topic>
gh pr create --draft --base main
```

由人类维护者 review 后 squash merge。

## 多助手分工

- 每个助手使用**独立的克隆**，不要共用同一工作区：两个进程同时写同一目录会互相覆盖。
- 按目录分工最省冲突：例如一人负责 `android-app/`，另一人负责 `cloud-backend/` 与 CLI。
- 以下内容由**发布负责人**统一修改，其他助手不要动：
  - `android-app/app/build.gradle.kts` 中的 `versionCode` / `versionName`
  - `README.md`、`android-app/README.md` 的版本说明、安装包链接与 SHA-256
  - `cloud-backend` 的接口契约与部署配置
- 交接通过 PR 描述完成，不要在聊天里约定：写清改了什么、为什么、跑了哪些测试、
  还有哪些未验证、涉及哪些文件。

## 提交信息

- 首行为英文祈使句，不超过 72 字符，例如
  `Fix X download failures misreported as network errors`。
- 正文说明动机与影响；一个提交只做一件事，避免把格式化与逻辑修改混在一起。

## 构建与测试

Android：

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
cd android-app
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:assembleDebug
```

Python CLI：

```powershell
python -m pip install -r requirements.txt
python -m unittest discover -s tests -t . -v
```

云端后端：

```powershell
cd cloud-backend
npm ci
npm test
npx tsc --noEmit
```

## 禁止提交的内容

以下文件已在 `.gitignore` 中排除，不要强行加入仓库：

- `cookies.txt` 等平台登录凭证（等同账号密码）
- `local.properties`、`.env`、`google-services.json`
- `*.apk` / `*.aab`、`*.keystore` / `*.jks`
- 构建产物 `build/`、`.gradle/`、`node_modules/`、`downloads/`、日志与截图

安装包通过 GitHub Releases 发布，不入源码仓库。

## 网络问题

如果 `git fetch` / `git push` 报
`schannel: server closed abruptly (missing close_notify)` 或连接被重置，改用 OpenSSL
TLS 后端：

```powershell
git config http.sslBackend openssl
```

`gh` 走的是 api.github.com，通常不受影响。

## 发布

1. 确认 `main` 上的测试与构建通过。
2. 由发布负责人更新 `versionCode` / `versionName`，并同步两份 README 的版本说明、
   安装包链接与 SHA-256。
3. 构建 `VDL-<version>.apk`（通用）与 `VDL-<version>-arm64.apk`（arm64-only）。
4. 在 GitHub Releases 附上安装包与 SHA-256。

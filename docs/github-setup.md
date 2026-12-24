# GitHub Actions 环境配置

> 目标：手机上写代码 → `git push` → GitHub 云端出 APK → 手机下载安装。
> 本机没有 aapt2 的 aarch64 版本，**完整构建只能在云端/电脑做**，所以 CI 是主路径。

## 1. 先在 GitHub 建一个空仓库

- 名字建议 `gaokao-score`，**不要**勾选 "Add a README / .gitignore / license"（否则首推会冲突）。
- 公开 / 私有都行；私有仓库的 Actions 免费额度是每月 2000 分钟，debug 构建一次约 3~5 分钟，够用。

## 2. 授权方式（二选一）

### A. 你在电脑上推（最省心，不给我任何凭证）
在电脑上执行：

```bash
git clone <本地仓库导出的 bundle 或在手机上打包的 zip>
git remote add origin https://github.com/<你的用户名>/gaokao-score.git
git push -u origin main
```

### B. 给我一个临时 PAT，我在手机上直接推
- 类型：Fine-grained token，仓库权限只给 **Contents: Read and write**，有效期设 7 天。
- 我会用 `https://<token>@github.com/...` 的形式推送，**不会把 token 写进任何文件或 git remote 配置**（推完就把 remote 里的凭证清掉）。
- 用完你在 GitHub 上立刻 Revoke 即可。

## 3. CI 会做什么

`.github/workflows/android.yml` 在每次 push / PR / 手动触发时跑：

1. JDK 21 + Android SDK（platform 37.1 / build-tools 37.0.0）+ Gradle 缓存
2. `./gradlew :core:test` —— core 规则断言（目标线进阶、色阶阈值、双口径、统计、排序、日期）
3. `./gradlew :app:testDebugUnitTest` —— 录入状态机与数据层断言（草稿、迁移、导入校验、ScoreService）
4. `./gradlew :app:assembleDebug` / `:app:assembleRelease` —— 真正编译 Compose UI 与小组件
5. 上传 `gaokao-score-apk` artifact（含 debug/release APK，保留 30 天）

## 4. 手机怎么装

1. GitHub → Actions → 最新一次运行 → 底部 **Artifacts** → 下载 `gaokao-score-debug.zip`
2. 解压得到 `app-debug.apk`
3. 点击安装（首次需在系统里允许"安装未知来源应用"）

## 5. 首次推送可能遇到的坑

| 现象 | 原因 / 处理 |
|---|---|
| `SDK location not found` | CI 上不会出现（setup-android 会设 ANDROID_HOME）；本地构建才需要 `local.properties` |
| `Unsupported class file major version` | JDK 版本不对，必须是 21（AGP 9 的要求） |
| Compose 编译报 `@Composable invocations can only happen from...` | 少了 `compose.compiler` 插件（已在 build.gradle.kts 配好） |
| `R.id.xxx` unresolved | 布局里 id 拼错，看 `res/layout/widget_score.xml` |
| 构建卡在依赖下载 | 国内网络问题，CI 在 GitHub 机房，不受影响 |

## 6. 本地（电脑）构建

```bash
# 需要 JDK 21 + Android SDK Platform 37.1
./gradlew :core:test
./gradlew :app:assembleDebug
```

Android Studio 直接"Open"这个目录即可（Gradle 版本已用 wrapper 锁定在 9.9.3，
首次打开会自己下 SDK 37.1 与 build-tools 37.0.0）。

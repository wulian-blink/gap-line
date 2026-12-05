# AGENTS.md — gap-line（高考记分）

> 给接下来的 AI 会话：先读完这份，再动手。详细需求见 `docs/requirements.md`，架构决策见 `docs/architecture.md`。

## 这个项目是什么
Android 原生 APP（Kotlin + Compose M3）。录入高考六科成绩 → 换算总分 → 对照"目标分数线"看分科差距，用于督促学习。
内置数据是广东物理类 750 分制 15 档（720→440 每 20 分），用户可改可增可删。

## 动手前必须知道
1. **手机上不能完整构建 APK**（aapt2 没有 aarch64 版本）。改完代码用 `tools/typecheck/typecheck.sh` 验，再 push 让 GitHub Actions 编。
2. 提交后 `git push origin master:main`；发版 `git tag -a vX.Y.Z && git push origin refs/tags/vX.Y.Z`（CI 会建 Release 并挂 APK 直链）。
3. GitHub 网络抖动常见，push/下载失败就重试几轮。
4. `gh` 已登录 wulian-blink（token 在 `~/.config/gh/hosts.yml`，无 delete_repo 权限）。

## 结构
- `:core` 纯 Kotlin 零依赖 —— 目标线进阶、色阶阈值、双口径、统计。**改规则先改这里并补断言**
- `:app` Compose UI（目标/趋势/录入/设置）+ AppWidget（RemoteViews+Bitmap）+ DataStore
- 规则断言：`core/src/test/.../CoreSpec.kt`（JUnit 壳 + 离线 VerifyMain 双入口）

## 约定
- 提交信息用 `feat/fix/docs/ci/build` 前缀
- 新增 `R.xxx` 引用时同步 `tools/typecheck/R.kt` 的桩，否则本地类型检查会报未解析
- 改 `versionName` 要跟 git tag 对齐
- 不要改包名 `com.gaokao.score.app`（改名要动目录和 import，收益低）

# AGENTS.md — gap-line（高考记分）

> 给接下来的 AI 会话：先读完这份，再动手。详细需求见 `docs/requirements.md`，架构决策见 `docs/architecture.md`。

## 这个项目是什么
Android 原生 APP（Kotlin + Compose M3）。录入高考六科成绩 → 换算总分 → 对照"目标分数线"看分科差距，用于督促学习。
内置数据是广东物理类 750 分制 15 档（720→440 每 20 分），用户可改可增可删。

## 动手前必须知道
1. **手机上不能完整构建 APK**（aapt2 没有 aarch64 版本）。改完代码用 `tools/check.py` 验（资源/清单/R 桩自检 + core 断言 + 全量 app 类型检查（**0 error / 0 warning 强制**）+ entry/data 离线断言（含单测源码类型检查））。`tools/` 只有 `check.py`（全部逻辑）和 `R.kt`（资源 id 桩）。`check.py` 支持 `--only entry,data` 分阶段（自动补依赖阶段）、`--force` 忽略缓存、`--jobs N` 控并行（默认 3：core 完成后 app/entry/data 同时跑；前置失败则依赖阶段 skipped、独立阶段跑完汇总）、内容哈希命中时跳过重复编译；stdout 被管道/工具捕获时逐行输出 NDJSON（stage_start / stage / result），退出码 0 通过 / 1 参数 / 2 环境网络 / 3 检查失败。它用 flock 串行化，两个会话同时跑不会互相删缓存导致假失败。依赖版本由 `check.py` 从 `libs.versions.toml` + Compose BOM 解析，不要往脚本里手写版本号。然后 push 让 GitHub Actions 编。
2. **走 GitHub Flow**：`main` 是唯一长期分支，改动一律从 `main` 开短期分支 → 推分支 → 开 PR → 审查合并 → 合并即部署。不要直接往 `main` 推代码，细节见下文「Git 流程（GitHub Flow）」。发版 `git tag -a vX.Y.Z && git push origin refs/tags/vX.Y.Z`（tag 只在 `main` 上打，CI 会建 Release 并挂 APK 直链）。
3. GitHub 网络抖动常见，push/下载失败就重试几轮。
4. `gh` 已登录 wulian-blink（token 在 `~/.config/gh/hosts.yml`，无 delete_repo 权限）。
5. **日常装机用 release 包**（`assembleRelease`，debuggable=false 才有 AOT + Compose release 变体）。签名固定在 `keystore/gaokao-release.jks` + `keystore.properties`（故意进仓库，见文件内注释），debug 与 release 同签名，别再让 CI 现生成 debug keystore——那会让覆盖安装必然失败。
6. 动效参数只在 `ui/Motion.kt` 里定义：毫秒档（Fast/Normal/Slow/Slower）+ 曲线 + 弹簧，以及 M3 的 `spatial<T>()`（位移，弹簧）/ `effects<T>()`（颜色透明度，短 tween）。页面不要写裸 `tween(300)`；`transitionSpec` 这类 lambda 不是 @Composable 上下文，规范要在外面取好再传进去。
7. 颜色/圆角/间距走 `ui/theme/`（`Color.kt` 的 48 角色色板、`GapPalette.kt` 的红绿语义色 `gapColor(direction, level)`、`Shape.kt` 的 Shapes+Spacing）。页面里不要写 `Color(0xFF...)` 或 `RoundedCornerShape(12.dp)`；深浅色由主题决定，**不要往组件里传 dark 参数**。
8. 触觉走 `ui/Haptics.kt` 的 `tap/tick/confirm/reject`；自绘点击区（`pointerInput`）必须同时给 `Role.Button` + `onClick` 语义，否则 TalkBack 点不到。普通按钮一律用 IconButton / Surface(onClick) / Button，白拿涟漪与无障碍。

## 结构
- `:core` 纯 Kotlin 零依赖 —— 目标线进阶、色阶阈值、双口径、统计。**改规则先改这里并补断言**
- `:app` Compose UI（目标/趋势/录入/设置）+ AppWidget（RemoteViews+Bitmap）+ DataStore
- 录入写入唯一出口：进程级 `ui/entry/EntryRuntime.kt` 持有的 `DraftCoordinator`（`DraftCoordinator.kt`）。任何自动保存、切稿落库、删除、导入、设置/分数线写入都走 `DraftCoordinator` / `AppRepository` 的串行写锁，**不要**在页面里 `scope.launch` 直接写库或用 `collectLatest` 取消防抖任务。schema 变更改 `data/Models.kt` 的 `SCHEMA_VERSION` 并在 `DataMigrations` 写迁移、补 `DataSpec` 断言。
- 规则断言：`core/src/test/.../CoreSpec.kt`（JUnit 壳 + 离线 VerifyMain 双入口）
- 录入/数据断言：`app/src/test/.../EntryStateSpec.kt`、`app/src/test/.../DataSpec.kt`（离线 `tools/check.py --only entry`、`--only data`）

## Git 流程（GitHub Flow）

`main` 是唯一长期分支，永远处于可部署状态；其余都是短期分支，合并后即删。

`main` 已开分支保护（enforce_admins，对所有人都生效）：只能经 PR 合并、必须过 CI「单元测试 + 打包 APK」且分支要与 `main` 同步、禁止直推 / 强推 / 删除、只允许 squash（线性历史）、合并后远程分支自动删除。所以下面第 1～5 步不是建议而是唯一可行路径。

1. **从 main 切分支**：`git fetch origin && git switch -c feat/简短描述 origin/main`
   （本机长期分支就叫 `main`，跟踪 `origin/main`；新分支一律从 `origin/main` 拉，免得落后）
2. **在分支上开发**：改 `:core` 规则先改规则并补断言，跑 `tools/check.py` 验；提交信息带 `feat/fix/docs/ci/build` 前缀
3. **推分支**：`git push -u origin feat/简短描述`（GitHub 会抖，失败重试几轮）
4. **开 PR**：`gh pr create --fill`；PR 触发 CI（单测 + debug/release 打包），绿了再合
5. **审查通过后合并**：CI 绿了 `gh pr merge --squash --delete-branch`（远程分支也会自动删），然后 `git switch main && git pull --ff-only`
6. **合并即部署**：`main` 上每次合并都产出 APK artifact；要正式包再打 tag `vX.Y.Z` 发 Release

不要直接往 `main` 推，不要在 `main` 上直接 commit；只有一个例外：纯本地不改仓库的探查（log/diff）不算改动，不需要 PR。

## 发版流程（"要装机才知道修没修好"的改动）
1. `versionCode` +1、`versionName` 与将来的 tag 对齐（例：0.3.3 ↔ `v0.3.3`）。
2. 走正常 GitHub Flow 合并到 `main`（CI 绿）。
3. 在 `main` 上打 tag：`git tag -a vX.Y.Z -m "..." && git push origin refs/tags/vX.Y.Z`，
   CI 自动建 Release 并挂 `gaokao-score-release.apk` 直链。
4. 主动把 release APK 下到手机下载目录（用 `ghdl`，GitHub 单连接会被限速）：
   `ghdl -d /sdcard/Download/DSH-Go -o gaokao-score-vX.Y.Z.apk <Release 里 release.apk 的直链>`
5. Release 正文里的"改了什么"由自动生成的提交列表 + PR 说明承担，不要在 workflow 里写死当次清单
   （下次打 tag 会原样带出去，变成过期说明）。

### ⚠️ 下次做新功能发版时必须带上这批未单独发版的修复（2026-12-26 大重构）
2026-12-26 完成了一次大型 Bug 排查与代码重构（schema 升 v4、单写入 `DraftCoordinator`、原始分口径目标线自洽、分数线逐科编辑、本地严格校验工具链等）。
用户明确要求：**这次重构只合并到 `main`，不打 tag、不升 `versionCode`/`versionName`（保持 `0.5.4` / 14）**。
因此 **下一次做任何新功能并准备打 tag 发版时**，务必：
1. 先主动提醒用户一句：「本次发版将一并包含上次未单独发版的 Bug 修复与大型重构（schema v4 等），确认一起发布吗？」；
2. `versionCode` +1、`versionName` 与 tag 对齐；
3. 在 PR 说明 / Release 说明里点名带上这批重构修复（旧 zip 备份可无损导入升级，提醒用户备份后再覆盖安装）。

## 约定
- 提交信息用 `feat/fix/docs/ci/build` 前缀
- 新增 `R.xxx` 引用时同步 `tools/R.kt` 的桩，否则本地类型检查会报未解析
- 改 `versionName` 要跟 git tag 对齐
- 不要改包名 `com.gaokao.score.app`（改名要动目录和 import，收益低）

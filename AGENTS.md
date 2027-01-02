# AGENTS.md — gap-line（高考记分）

> 给接下来的 AI 会话：先读完这份，再动手。详细需求见 `docs/requirements.md`，架构决策见 `docs/architecture.md`。

## 这个项目是什么
Android 原生 APP（Kotlin + Compose M3）。录入高考六科成绩 → 换算总分 → 对照"目标分数线"看分科差距，用于督促学习。
内置数据是广东物理类 750 分制 15 档（720→440 每 20 分），用户可改可增可删。

## 动手前必须知道
1. **手机上不能完整构建 APK**（aapt2 没有 aarch64 版本）。改完代码用 `tools/check.py` 验（资源/清单/R 桩自检 + UI 源码规则自检 + core 断言 + 全量 app 类型检查（**0 error / 0 warning 强制**）+ entry/data 离线断言（含单测源码类型检查））。`tools/` 只有 `check.py`（全部逻辑）和 `R.kt`（资源 id 桩）。`check.py` 支持 `--only entry,data` 分阶段（自动补依赖阶段）、`--force` 忽略缓存、`--jobs N` 控并行（默认 3：core 完成后 app/entry/data 同时跑；前置失败则依赖阶段 skipped、独立阶段跑完汇总）、内容哈希命中时跳过重复编译；stdout 被管道/工具捕获时逐行输出 NDJSON（stage_start / stage / result），退出码 0 通过 / 1 参数 / 2 环境网络 / 3 检查失败。它用 flock 串行化，两个会话同时跑不会互相删缓存导致假失败。依赖版本由 `check.py` 从 `libs.versions.toml` + Compose BOM 解析，不要往脚本里手写版本号。然后 push 让 GitHub Actions 编。
2. **短分支 + 分支 CI，合 `main`，不开 PR**：`main` 是唯一长期分支；从 `main` 切短分支改动，push 后等分支 CI 绿，再 fast-forward 合入 `main`（`main` 已设 required status check「单元测试 + 打包 APK」，没在分支上绿过的 commit 直接推 `main` 会被拒）。用户明确要求：PR 是给其他提交者的，不要为他的改动开 PR；**不要主动 bump `versionCode` / `versionName`**；只有用户明确说「打 tag / 发新版本」时才发版（见下文「发版流程」）。
3. GitHub 网络抖动常见，push/下载失败就重试几轮。
4. `gh` 已登录 wulian-blink（token 在 `~/.config/gh/hosts.yml`，无 delete_repo 权限）。
5. **日常装机用 release 包**（`assembleRelease`，debuggable=false 才有 AOT + Compose release 变体）。签名固定，但密钥只存本地（`keystore/gaokao-release.jks` + `keystore.properties`，已 gitignore）和 GitHub Actions secrets，绝不进仓库；CI 构建时写入，缺失直接失败。debug 与 release 同签名，别再让 CI 现生成 debug keystore——那会让覆盖安装必然失败。2027-01-03 轮换过签名，旧版需卸载重装；若将来要把密钥放进仓库，必须先在本文件和 README 里强制说明风险。
6. 动效参数只在 `ui/Motion.kt` 里定义：毫秒档（Fast/Normal/Slow/Slower）+ 曲线 + 弹簧，以及 M3 的 `spatial<T>()`（位移，弹簧）/ `effects<T>()`（颜色透明度，短 tween）。页面不要写裸 `tween(300)`；`transitionSpec` 这类 lambda 不是 @Composable 上下文，规范要在外面取好再传进去。
7. 颜色/圆角/间距走 `ui/theme/`（`Color.kt` 的 48 角色色板、`GapPalette.kt` 的红绿语义色 `gapColor(direction, level)`、`Shape.kt` 的 Shapes+Spacing）。页面里不要写 `Color(0xFF...)` 或 `RoundedCornerShape(12.dp)`；深浅色由主题决定，**不要往组件里传 dark 参数**。
8. 触觉走 `ui/Haptics.kt` 的 `tap/tick/confirm/reject`；自绘点击区（`pointerInput`）必须同时给 `Role.Button` + `onClick` 语义，否则 TalkBack 点不到。普通按钮一律用 IconButton / Surface(onClick) / Button，白拿涟漪与无障碍。**卡片 padding 内的可点击行**统一用 `ui/components/Clickable.kt` 的 `clickableRow` / `combinedClickableRow`（先 `clip` 再 clickable）——裸 `Modifier.clickable` 的按压高亮是直角方块，Card 的 `clip(shape)` 裁不到 padding 内的行；`tools/check.py --only ui` 会拦（表格单元格等确需方形高亮的写 `// clickable-rect: 原因` 豁免）。

## 结构
- `:core` 纯 Kotlin 零依赖 —— 目标线进阶、色阶阈值、双口径、统计。**改规则先改这里并补断言**
- `:app` Compose UI（目标/趋势/录入/设置）+ AppWidget（RemoteViews+Bitmap）+ DataStore
- 录入写入唯一出口：进程级 `ui/entry/EntryRuntime.kt` 持有的 `DraftCoordinator`（`DraftCoordinator.kt`）。任何自动保存、切稿落库、删除、导入、设置/分数线写入都走 `DraftCoordinator` / `AppRepository` 的串行写锁，**不要**在页面里 `scope.launch` 直接写库或用 `collectLatest` 取消防抖任务。schema 变更改 `data/Models.kt` 的 `SCHEMA_VERSION` 并在 `DataMigrations` 写迁移、补 `DataSpec` 断言。
- 规则断言：`core/src/test/.../CoreSpec.kt`（JUnit 壳 + 离线 VerifyMain 双入口）
- 录入/数据断言：`app/src/test/.../EntryStateSpec.kt`、`app/src/test/.../DataSpec.kt`（离线 `tools/check.py --only entry`、`--only data`）

## Git 流程（用户规则：短分支，不开 PR）

`main` 是唯一长期分支。**不要开 PR**（用户：PR 是给其他提交者的，他的改动只需要提交/把分支合进主线）。

1. `git fetch origin && git switch -c <fix|feat|...>/<topic> origin/main`，从最新的 `origin/main` 切分支。
2. 改动 + 跑 `tools/check.py` 验；提交信息带 `feat/fix/docs/ci/build` 前缀。
3. `git push -u origin <branch>`；**任意分支 push 都会跑 GitHub Actions**，等分支 CI 绿
   （`gh run list --branch <branch>` / `gh run watch <id> --exit-status`）。
4. 若期间 `main` 有新提交，先 rebase 到最新 `origin/main` 并重跑分支 CI。
5. 用 fast-forward 合入 `main`：`git switch main && git pull --ff-only && git merge --ff-only <branch> && git push origin main`。
   `main` 的 required status check 要求该 commit 已有通过的「单元测试 + 打包 APK」；`enforce_admins` 开启，
   规则对管理员同样生效。不要用 merge commit / force push（线性历史）。
6. 普通改动**不要**动 `versionCode` / `versionName`，不要打 tag、不要发 Release。
7. 如果 required check 或保护规则拦截：先查分支 CI 是否真的跑过/通过，不要自行改走 PR。

## 发版流程（只在用户明确说「打 tag / 发新版本」时）
1. 先把 `versionCode` +1、`versionName` 与这次要打的 tag 对齐（例：0.3.3 ↔ `v0.3.3`），按上面的短分支流程过 CI 后合入并推送到 `main`。
2. 在 `main` 上打 tag：`git tag -a vX.Y.Z -m "..." && git push origin refs/tags/vX.Y.Z`，
   CI 自动建 Release 并挂 `gaokao-score-release.apk` 直链。
3. 把 release APK 下到手机下载目录（用 `ghdl`，GitHub 单连接会被限速）：
   `ghdl -d /sdcard/Download/DSH-Go -o gaokao-score-vX.Y.Z.apk <Release 里 release.apk 的直链>`
4. Release 正文里的"改了什么"由自动生成的提交列表承担，不要在 workflow 里写死当次清单
   （下次打 tag 会原样带出去，变成过期说明）。
5. 平时（用户没明确要求发版）**不要主动打 tag / 发 Release / bump 版本号**。

### 已随 v0.5.5 一起发布的历史修复（2026-12-26 大重构）
2026-12-26 完成了一次大型 Bug 排查与代码重构（schema 升 v4、单写入 `DraftCoordinator`、原始分口径目标线自洽、分数线逐科编辑、本地严格校验工具链等）。
这批改动当时只合入 `main`、未单独发版（保持 `0.5.4` / 14）。
已在 **v0.5.5（versionCode 15，2026-12-27）** 随「记录一级页 + 多选一致性」一起发布，之后发版不必再重复提醒。
（旧 zip 备份可无损导入升级。）

## 约定
- 提交信息用 `feat/fix/docs/ci/build` 前缀
- 新增 `R.xxx` 引用时同步 `tools/R.kt` 的桩，否则本地类型检查会报未解析
- 改 `versionName` 要跟 git tag 对齐
- 不要改包名 `com.gaokao.score.app`（改名要动目录和 import，收益低）

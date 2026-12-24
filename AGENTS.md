# AGENTS.md — gap-line（高考记分）

> 给接下来的 AI 会话：先读完这份，再动手。详细需求见 `docs/requirements.md`，架构决策见 `docs/architecture.md`。

## 这个项目是什么
Android 原生 APP（Kotlin + Compose M3）。录入高考六科成绩 → 换算总分 → 对照"目标分数线"看分科差距，用于督促学习。
内置数据是广东物理类 750 分制 15 档（720→440 每 20 分），用户可改可增可删。

## 动手前必须知道
1. **手机上不能完整构建 APK**（aapt2 没有 aarch64 版本）。改完代码用 `tools/typecheck/run.sh` 验（类型检查 + core/entry/data 断言 + 资源自检：重复声明/悬空引用，这两类只有 aapt2 才会发现）（不要直接调 `typecheck.sh`：`run.sh` 用 flock 串行化，两个会话同时跑会互相删缓存导致假失败），再 push 让 GitHub Actions 编。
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
- 规则断言：`core/src/test/.../CoreSpec.kt`（JUnit 壳 + 离线 VerifyMain 双入口）
- 录入/数据断言：`app/src/test/.../EntryStateSpec.kt`、`app/src/test/.../DataSpec.kt`（离线 `tools/entrycheck`、`tools/datacheck`）

## Git 流程（GitHub Flow）

`main` 是唯一长期分支，永远处于可部署状态；其余都是短期分支，合并后即删。

`main` 已开分支保护（enforce_admins，对所有人都生效）：只能经 PR 合并、必须过 CI「单元测试 + 打包 APK」且分支要与 `main` 同步、禁止直推 / 强推 / 删除、只允许 squash（线性历史）、合并后远程分支自动删除。所以下面第 1～5 步不是建议而是唯一可行路径。

1. **从 main 切分支**：`git fetch origin && git switch -c feat/简短描述 origin/main`
   （本机长期分支就叫 `main`，跟踪 `origin/main`；新分支一律从 `origin/main` 拉，免得落后）
2. **在分支上开发**：改 `:core` 规则先改规则并补断言，跑 `tools/typecheck/run.sh` 验；提交信息带 `feat/fix/docs/ci/build` 前缀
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

## 约定
- 提交信息用 `feat/fix/docs/ci/build` 前缀
- 新增 `R.xxx` 引用时同步 `tools/typecheck/R.kt` 的桩，否则本地类型检查会报未解析
- 改 `versionName` 要跟 git tag 对齐
- 不要改包名 `com.gaokao.score.app`（改名要动目录和 import，收益低）

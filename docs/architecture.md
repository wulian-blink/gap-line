# 技术架构（Architecture）

> 状态：决策记录。本机无 JDK/SDK，代码在手机写、电脑编译，因此架构的第一原则是
> **"任何不能在本机验证的东西，都必须减到最少"** —— 纯逻辑可单测、依赖少、版本敏感面小。

## ADR-1 · 语言与 UI 栈：Kotlin + Jetpack Compose(M3) + 原生 RemoteViews 小组件

结论：**不用 Flutter**，用原生 Kotlin。

理由：
1. **桌面小组件是硬约束**。RemoteViews 只允许 framework 原生 View 与有限操作，Flutter 的 Skia 渲染引擎无法在 RemoteViews 里绘制。
   任何 Flutter 方案（含 `home_widget` 插件）最终仍然是：Dart 写数据 → 传给 Kotlin → Kotlin 写 widget 布局。
   即"小组件本来就是 Kotlin 的活"，选 Flutter 等于**两套语言、两套工具链**，而收益只有"跨平台"。
2. 项目只有 Android 目标，跨平台收益为零。
3. 包体积：Flutter release 带引擎 ~15–20MB；Kotlin + Compose ~5–7MB。
4. 构建链：电脑上装 Android Studio 一套即可（JDK 21 + SDK 37.1）。Flutter 还要额外的 Dart/Flutter SDK 与版本对齐。
5. 小组件图表需要"把趋势图画成图片"——原生侧直接用 `android.graphics.Canvas` 画 Bitmap，一行 `RemoteViews.setImageViewBitmap` 搞定。

## ADR-2 · 小组件实现：原生 RemoteViews + 预渲染 Bitmap（不用 Glance）

- Glance（Compose for AppWidgets）仍在演进，API 面窄、版本耦合强，且底层仍是 RemoteViews。
- 直接写 `AppWidgetProvider` + XML 布局 + `RemoteViews`：最稳、最可控、零额外版本风险。
- 趋势图：用平台 `android.graphics.Canvas` 在一张 Bitmap 上绘制折线 + 目标线，
  同一份绘制代码 App 内也复用（`Image(bitmap)`），保证小组件与 App 内视觉一致。
- 该绘制器是**纯 Android API、无第三方依赖**，属于"低风险、可离线推演"的代码。

## ADR-3 · minSdk / targetSdk

- **minSdk 26（Android 8.0）**、**targetSdk 36**、**compileSdk 37.1**（37.1 是依赖逼出来的，见 ADR-11）。
- 提高 minSdk 对小组件**没有负面影响**，反而简化：
  - API 26 起：`java.time` 原生可用（不用 core library desugaring）、`requestPinAppWidget`（App 内"添加到桌面"按钮）、自适应图标、通知渠道。
  - API 31 起：`targetCellWidth/Height`、`description`、圆角小组件、系统小组件选择器改版。
  - 若只给自己一台 Android 14 用，`minSdk 31/34` 也可以，但会丢掉"以后给同学装"的可能，代码收益很小。
- **真正需要注意的不是 minSdk，而是小组件刷新频率限制**：
  - `updatePeriodMillis` 最小 30 分钟；`WorkManager` 周期任务最小 15 分钟。
  - 方案：**事件驱动为主**（每次保存记录 → 立刻 `updateAppWidget`），
    加一个**每日一次的 WorkManager 任务**刷新倒计时天数（跨零点）。
  - 不需要精确闹钟、不需要后台常驻服务 → 不触碰 Android 12+ 的后台启动/前台服务限制。

## ADR-4 · 数据层：DataStore + kotlinx.serialization（不用 Room）

- 历史记录体量小（几十~几百条），单文件 JSON + `DataStore` 足够，配合 `Flow` 做响应式。
- Room 需要 KSP（注解处理），是**再多一条版本敏感的编译环节**；在"本机不能编译"的前提下不值得。
- 小组件读数据：`goAsync()` + 协程读 DataStore，不阻塞广播主线程。

## ADR-5 · 模块划分（核心逻辑必须可单测）

```
:core      纯 Kotlin/JVM，无 Android 依赖 —— 分数模型、目标线选择、色阶、统计
:app       Compose UI（录入 / 主视图 / 趋势 / 设置）+ 小组件 Provider + 数据仓库
```

- `:core` 里放所有"规则"：总分合成、按口径取分（赋分/原始分）、目标线自动进阶、
  三档色阶阈值（满分占比 3%/8%）、趋势与连续记录统计。
- `:core` 用 JUnit 单测覆盖 → **在电脑上 `./gradlew test` 一键验证**，这是本机无法编译时唯一的质量保障。
- 默认分数线种子数据以 JSON 资源内置，首次启动写入 DataStore，之后以用户数据为准。

## ADR-6 · CI 与发布包

- GitHub Actions：`./gradlew test` + `:app:assembleDebug` + `:app:assembleRelease`，两个 APK 都进 artifact。
- 好处：电脑没配好环境也能先拿到能装的 APK；同时给本机"盲写"的代码提供第一道编译验证。
- **签名固定，但密钥不进仓库**：`keystore/gaokao-release.jks` + `keystore.properties` 只存本地
  （已 gitignore）和 GitHub Actions secrets（`SIGN_KEYSTORE_BASE64` / `KEYSTORE_PASSWORD` /
  `KEY_ALIAS` / `KEY_PASSWORD`），CI 构建时写入，缺失直接失败。debug 与 release 用同一签名，
  否则 CI runner 每次现生成的 debug keystore 签名都不同，新包覆盖安装必然
  `INSTALL_FAILED_UPDATE_INCOMPATIBLE`，只能卸载重装、丢数据。2027-01-03 轮换过一次签名，
  旧版必须先卸载再装新版。如果将来要把密钥放进仓库，必须在 README「签名密钥」里强制说明原因和风险。
- **可安装基线是 release 包**：`debuggable=false` 才会被 ART 按 profile 做 AOT，且依赖会解析到
  Compose 的 release 变体（去掉运行时断言）。debug 包只用来快速看日志，不该作为日常使用包。
## ADR-7 · 本机（手机）验证方案

本机没有 aarch64 的 `aapt2`，**无法完整构建 APK**。但不能因此闭眼写代码，所以做了两层验证：

1. **规则引擎真跑**：用 `kotlinc` 直接编译 `:core` 并执行 `VerifyMain`（75 条断言）。
2. **app 模块类型检查**：`classpath = android.jar + 从 AAR 抽出的 classes.jar + compose/serialization 编译器插件`，
   `R` 用 `tools/R.kt` 桩代替 aapt2 生成的版本。

```bash
tools/check.py           # 首次下载约 200MB 依赖到 ~/.cache/gaokao-typecheck
```

> `check.py` 用 `flock` 把整次检查串行化。
> 两个会话/成员同时跑会互相删掉 `$CACHE/out-*` 目录，得到假失败。

`tools/` 只有两个文件：`check.py`（编排 + 版本解析 + 资源自检 + kotlinc 调用）和 `R.kt`（资源 id 桩）。
任一阶段可单独跑：

```bash
tools/check.py --only entry,data   # 自动补齐 deps/core 等依赖阶段
tools/check.py --list              # 阶段与依赖关系：deps,res,ui,core,app,entry,data
tools/check.py --jobs 2            # 并行阶段数；默认自动（3，内存不足降到 1~2）
```

- **并行调度**：deps → core 之后，app / entry / data 互不依赖，同时开跑（最多 `--jobs` 个），
  所以全量重编墙钟时间从约 5 分钟降到约 2~3 分钟；单测源码类型检查已并入 entry/data 编译，
  不再有独立的 tests 阶段。
- **编译器真并行**：计划宽度为 1（单阶段串行，如 `--only app` 或 `--jobs 1`）时给 kotlinc 加
  `-Xbackend-threads=4`（只并行后端代码生成），实测 app 类型检查单跑 111.8s → 97.7s；
  三路并行时不加（实测并行全量 204s，加线程 210s，抢核无收益）。
- **失败语义**：前置阶段失败时依赖它的阶段标 skipped，独立阶段继续跑完并汇总（`failedStages`），
  不会第一个错就整体停；`--jobs 1` 可退回串行。
- **AI 契约**：stdout 非终端时逐行 NDJSON（`stage_start` / 每阶段 `stage` / 末尾 `result`），退出码 `0` 通过 /
  `1` 参数 / `2` 环境或网络 / `3` 检查不通过；失败行的 `errors[]` 是解析过的
  `file/line/col/message`，完整日志在 `log`。
- **内容哈希缓存**：`$CACHE/stamp-<stage>.json` 记录输入哈希，源文件没变就跳过编译
  （core/entry/data 仍重跑断言）；`--force` 强制重编；entry/data 在 out-app 最新时只编译 spec/driver
  复用 out-app，否则回退子集编译。
- **离线驱动**：entry/data 的 `EntryCheck`/`DataCheck` 入口由 `check.py` 运行时写到 `$CACHE/gen/`，
  不再占仓库文件。
- **UI 源码规则（`ui` 阶段，纯 Python）**：裸 `clickable` / `combinedClickable` 的修饰符链必须先
  `.clip(shape)`（或改用 `ui/components/Clickable.kt` 的 `clickableRow` / `combinedClickableRow`），
  否则涟漪/按压高亮会按节点矩形边界画成直角灰块；表格单元格等确需方形高亮的在链前写
  `// clickable-rect: 原因` 显式豁免。见 ADR-19。

当前结果：**core 断言全过，app 0 error / 0 warning**。

这套检查**覆盖不到**的部分（只能由 GitHub Actions 或电脑上的真实构建发现）：
- 资源引用是否正确（`@drawable/@string` 是否存在、XML 是否合法）—— aapt2 的活
- `AndroidManifest.xml` 合并与校验
- d8/dex、打包、签名
- Gradle DSL 本身（`build.gradle.kts` 只由 CI 验证）

## ADR-8 · 动效：分层、可关、不拖帧

背景：用户反馈"动画卡"。排查后**不是某一段动画写得慢**（这个 App 原本几乎没有动画），而是三层问题叠在一起：

1. **发布的只有 debug 包**（见 ADR-6）。`debuggable=true` 的进程不按 profile 做 AOT，
   依赖解析到 Compose 的 debug 变体（带大量运行时断言）——同样的代码能掉到 30~40fps。
   这是头号原因，也是为什么"只调动画参数"根本救不回来。
2. **页签切换是硬切 + 整页重建**：`when(tab)` 让旧页一次性销毁、新页一次性组装，
   掉一帧到两帧；滚动位置、录入草稿全部丢失，主观上就是"卡且跳"。
3. **录入页每个按键整页重组**：`rawText[subject]` 在父作用域读，一个字符 = 6 个输入框 + 全部 Card 重新组合。

决策：

- **动效参数集中**在 `ui/Motion.kt`：三档时长（Fast 120 / Normal 200 / Slow 320）+ 两条缓动。
  各页面只引用档位，不写魔法数字。
- **尊重系统设置**：`LocalMotionScale` 读 `ANIMATOR_DURATION_SCALE`，用户关掉动画时时长归零（`tween(0)` 等价瞬切）。
  Compose 自身不读这个系统开关，必须自己接。
- **只给"状态变化"做动画，不给"装饰"做动画**：
  页签 `AnimatedContent`（淡入 + 6% 横向位移，200ms）、进度条与总分差补间、差距色过渡、
  趋势折线从左到右"长"出来（`Animatable` + `clipRect`）、列表 `animateItem()`（删除/新增）。
  没有视差、没有无限循环动画——低端机上一旦有常驻动画，帧率就再也回不去。
- **状态不重建**：`rememberSaveableStateHolder` 按页签保存 `rememberSaveable`（滚动位置、录入草稿），
  切回来还是原样。
- **重组范围最小化**：录入页改成"字段自己读、自己写"（`EntryDraft` + 子 Composable 内读 `SnapshotStateMap`），
  打字只重组当前输入框；列表排序 `remember` 掉，不放进 `items()` 参数。
- **主线程禁区**：位图、RemoteViews 组装一律不留在主线程（`WidgetUpdater.refreshAll` 走 `Dispatchers.Default`）。

## ADR-9 · 录入草稿的状态机（半条记录 / 按科联动 / 换日期）

背景：取消"保存"按钮后，草稿承担了"这条记录写没写过、写的是哪一条、还差什么"的全部判断。
后来暴露出三个结构性缺陷（详见 requirements 决定 #8/#9）：联动是全局开关且一开就批量重算、
换日期只改 `dateIso` 而自动保存按 id 覆盖（整条记录被"搬"到新日期）、历史记录无法回到录入页。

决策：

- **草稿只描述"当前这一条"**：`id` + `dateIso` + 六科值 + 各科联动 + 主动方 + `persisted`。
  `persisted` 表示"这条 id 是否已在库里"，用来区分"新记录"和"载入的记录"，
  并决定"用户把值全清空"时要不要删掉库里的空壳。
- **换日期由 AppRoot 编排**（草稿自己不碰仓库）：
  `toSheet()` 取旧 id + 旧日期 → `switchDate(iso)` 换新 id 并清空 → 目标日期已有记录就 `loadSheet()` →
  显式 `persist(旧 sheet)`。走"先收尾再换稿"，因为换 id 会让 600ms 防抖的自动保存被
  `collectLatest` 取消，不显式收尾就丢数据（「+」原来就是这么处理的，现在三处共用 `closeDraft()`）。
- **联动按科存 `SnapshotStateMap<Subject, Boolean>`**，开关本身不碰任何数值；
  推导只发生在 `setValue()` 里，且只影响**被拨的那一科**的另一侧。
  持久化在 `SettingsDto.linked`（缺省=联动，老数据无需迁移）。
- **"半条"是一等数据**：`SubjectScore.raw` 与 `SheetDto.raw` 都可空（两者都空表示这科没填，
  不构造 `SubjectScore`），`ScoreSheet.isComplete` 判六科卷面是否齐全。
  过滤集中在两处：`core` 的 `Stats`（趋势/涨跌/连续天数）与 `ScoreService`（`latest`/`assessment`），
  界面只消费已经过滤好的 `Snapshot`，避免每个页面各写一遍"半条要不要算"。
- **Bundle 恢复带版本前缀**（`EntryDraftState.Saver` 的 `SAVER_VERSION`）：布局变了就放弃旧 Bundle，
  宁可给空草稿也不按新布局读旧数据（否则日期/分数会错位）。
- **历史页只有一个写入出口**：点击编辑、批量删除都回调给 AppRoot，由它统一 `persist`/`deleteSheets`
  并刷新小组件；删除正在编辑的那条会把草稿重置，避免下次自动保存把它"复活"。

## ADR-10 · 页签切换：录入页常驻，其余三页走 AnimatedContent

背景：用户反馈"从其它页签切到录入会卡一下，过渡动画也不播；反过来切出去正常，其它页签互相切也正常"。

原因：`AnimatedContent` 会把切走的页签销毁、切回来重新组装一次（`rememberSaveableStateHolder`
只保状态，不保组合）。录入页是四个页签里唯一的重页面——`HorizontalPager`（26dp peek 让左右邻页
也真的可见，于是同时组装 2~3 张卡）+ 每张卡两个 `ValueWheel`（每个又是一个 `BoxWithConstraints`
包着 `LazyColumn`，即测量期子组合）+ 每行一个带 `rotationX` 的 3D 图层。
Compose 的 `tween` 按帧时间戳推进，不是按帧数：点页签那一帧要同时完成这整棵树的组装、测量、布局，
耗时超过过渡的 200ms 后，第一张真正画出来的帧已经是终态——于是"卡一下"和"动画不播"是同一件事。
其余三页首帧只有几十个节点，1~2 帧就完成，所以看不出来。

决策：

- **录入页不参与销毁/重建**：`EntryHost` 把它常驻在树上，切页签只改 `graphicsLayer` 的
  `alpha` / `translationX`（按帧现算，不触发重组或重排），时长仍取 `Motion.Fast/Normal`。
- **它被放在 `AnimatedContent` 下面**，而不是压在上面：压在别的页签上会吃掉触摸
  （点击先落到最上层命中的节点）。放在下面时，三页铺满的可滚动容器自然挡住它；
  只有"卡缝"这类没人处理的位置会漏下来，由 `swallowPointerEvents` 在 Initial 阶段消费兜住。
- **切到录入时 `AnimatedContent` 里只留一个铺满的空占位**：过渡方向和 `SizeTransform`
  依赖内容尺寸，给 0x0 会让旧页在淡出时被挤到左上角。
- **首帧之后预热**（`EntryPrewarmDelayMs`）：数据到位、首帧画完再把它组装进树（此时不可见），
  这样第一次点「录入」也不卡；`switchTab` / `openRecord` 两条路径都会兜底置位。
- **滚轮初始档位交给 `rememberLazyListState(initialFirstVisibleItemIndex = …)`**：
  原来的"先停在 0 档、下一帧再 `scrollToItem(0)+scrollBy`"会在首帧后强制重排两次，
  而且第一帧看到的还是"—"、下一帧才跳成真分数。
- **档位表 `remember` 掉**：`rawSlots/assignedSlots` 每次组合都重建 150+ 个 `WheelSlot`，没必要。

不这么做时唯一可行的替代是砍掉录入页的成本（去掉 pager 的 peek、去掉滚轮的 3D 层、
把 `BoxWithConstraints` 换成常量行高）——那是改视觉与手感，不是修 bug，暂不做。

## ADR-11 · 依赖版本策略：只升稳定版，compileSdk 跟着依赖走

背景：要"版本尽可能新"，但不能因为上游改动把 App 弄坏。本机不能完整构建，
唯一验证是 CI 的完整打包，所以版本选择必须可解释、可复现。

当前基线（2026-12）：AGP 9.5.3 / Gradle 9.9.3 / Kotlin 2.5.0 / Compose BOM 2026.12.00 /
core-ktx 1.19.1 / lifecycle 2.11.1 / activity-compose 1.13.0 / datastore 1.3.0。

决策：

- **只取稳定版**：目录里不出现 alpha/beta/rc/dev；新特性先用不上，稳定优先。
- **compileSdk 是算出来的，不是挑的**：`compose-ui 1.13.x`、`core 1.19.x` 的 `aar-metadata` 写了
  `minCompileSdk=37` + `minCompileMinorSdk=1`，所以是 `compileSdk = 37` + `compileSdkMinor = 1`
  （对应 SDK 包 `platforms;android-37.1`）。升依赖后先看这个文件，再决定 compileSdk。
- **targetSdk 只到 36**：targetSdk 高于 compileSdk 才有问题，反过来只是 lint 提醒；
  37 的运行时行为变化还没经过验证，不为"数字好看"付代价。
- **Kotlin 版本是三处联动**：编译器 / `kotlin-compose-compiler-plugin` /
  `kotlin-serialization-compiler-plugin` 必须是同一个版本，否则 compose 编译插件对不上。
- **AGP 9 起 Kotlin 是内置的（built-in Kotlin）**：`:app` 里**不能再应用**
  `org.jetbrains.kotlin.android`（AGP 9.0 会直接报 "no longer required" 并失败）。
  KGP 版本改由已声明的 Kotlin 编译器插件（compose / serialization，都写同一个 `kotlin` 版本）
  带进来；AGP 9.0~9.5 的默认/最低 KGP 是 2.2.10，声明更高版本即生效。
  另外 `jvmTarget` 默认等于 `android.compileOptions.targetCompatibility`，不必再手写；
  `:core` 是纯 JVM 模块，继续用 `org.jetbrains.kotlin.jvm`，不受影响。
- **targetSdk 35+ 强制边到边**：`MainActivity` 显式 `enableEdgeToEdge()`，内容留白交给
  `Scaffold` 的 `contentWindowInsets`，底部 `NavigationBar` 自己吃 `navigationBars`；
  不再写 `window.statusBarColor` / `navigationBarColor`（API 35 起废弃且不生效），
  `Theme` 里只留"状态栏图标明暗跟随深浅色"。
- **本机类型检查跟着升**（`tools/check.py`）：AAR 清单与 `libs.versions.toml` 对齐，
  `android.jar` 文件名带平台版本、Kotlin 编译器/插件缓存名带 Kotlin 版本——
  复用旧 jar 会报"module was compiled with an incompatible version of Kotlin"这种假失败。
- **新增传递依赖要补进类型检查**：例如 `activity 1.13` 的 `ComponentActivity` 实现了
  `NavigationEventDispatcherOwner`，清单里缺 `navigationevent-android` 就会报
  "cannot access ... which is a supertype"。

代价：升级后 CI 只能证明"能编译能打包"，**边到边布局这类运行时效果仍要装机看一眼**。
## ADR-12 · 设计令牌与 M3 Expressive 动效（v0.4）

背景：功能都做完了，但界面一直停留在"material3 默认值 + 手工微调"：
色板只显式给了 9 个角色（其余 39 个落回 material3 的基线紫）、
数字是比例字宽（滚动时整行抖）、圆角散落在 6 个文件、动效是手调 tween。
对照 PiliPlus（Flutter/M3 Expressive）的做法后重做了这一层，细节见
[research/optimization-plan.md](research/optimization-plan.md)。

决策：

- **色板必须给全 48 个角色**（ui/theme/Color.kt）。只改 primary 会让
  outline / surfaceContainer* / tertiary 退回基线紫——这不是"没配全"，是配错了色相。
  色板由种子 #1F6F5C 经 material-color-utilities 的 CorePalette 按 M3 2021 tone 表生成，
  **结果是常量**，运行时不依赖取色库；换主色 = 换种子重新生成整份。
- **语义色走同一套 tonal palette**（ui/theme/GapPalette.kt）：红/绿不再是
  Material 2 调色板的写死值，而是 error/primary 色板的 tone，且保证对比度 ≥4.5:1。
  深浅色由主题一次性决定，**不再往组件里传 dark 参数**。
- **动效接 M3 Expressive motion scheme**（ui/Motion.kt + Theme.kt）：
  MaterialExpressiveTheme + MotionScheme.expressive()，页面用 spatial&lt;T&gt;(tier)（弹簧，允许过冲）
  与 effects&lt;T&gt;(tier)（短 tween，不许过冲）。毫秒档（Fast/Normal/Slow/Slower）只留给
  SizeTransform、animateScrollBy 这类必须给具体时长的 API。
  LocalMotionScale 仍在，关掉系统动画时一律 snap。
- **触觉有唯一入口**（ui/Haptics.kt）：HapticFeedback.tap()/tick()/confirm()/reject()。
  写成扩展函数而不是 @Composable，因为 onClick 这类非组合上下文也要能调。
- **形状与间距 token 化**（ui/theme/Shape.kt）：页面里不再出现 RoundedCornerShape(12.dp)。
- **层级靠色阶不靠阴影**：卡片 surfaceContainerLow + elevation 0；面板 tonalElevation 2。
  这条与 ADR-8「动效分层」同源：M3 Expressive 的"浮起"由颜色表达，阴影只用于真浮层。
- **自绘点击区必须给语义**：pointerInput + detectTapGestures 只用于"需要自定义手势判定"
  的地方（滚轮点按），且必须同时给 Role.Button + onClick 语义和触觉；
  普通按钮一律用 IconButton / Surface(onClick) / Button，白拿涟漪与无障碍。

代价：MaterialExpressiveTheme 会改变按钮/卡片的默认形态（胶囊化），
这类运行时效果本机验证不了，只能装机看。不想要就把 motionScheme 换 standard()。

## ADR-13 · v0.5 导航：首页/趋势共用 7 个二级页

背景：v0.4 的首页只有总分一页，趋势页在只有 3 条记录时显得很空；用户希望像录入页一样，
把总分和六科都做成可以左右滑的二级页，并把“一级页只点按钮切换”的层级固定下来。

决策：

- **7 个 scope**：0 = 总分，1..6 = 六科。首页和趋势都用同一组 `PageDots` + `HorizontalPager`；
  `AppRoot` 里 hoist 一个 `selectedScope`，两个一级页共享。
- **手势层级**：二级页左右滑/点圆点；一级页只由底部 `NavigationBar` 按钮切换，不提供整屏横向 pager，
  所以不会出现“滑到最后一科继续滑就换了一级页”。
- **点状组件通用化**（ui/components/PageDots.kt）：支持任意标签、可选填充点、当前页名称常显、
  每个点 Role.Button/onClick 语义、长按拖动预览。录入页仍保留“未填红点”；首页/趋势用中性点。
  第 7 个点（录入页“总分排名”）出现时用淡入 + 轻微缩放，点栏用 `animateContentSize` 平滑多出一格。
- **首页 = 现在，趋势 = 过去**：首页总分页只认完整考试，单科页看该科最近一条记录（含小测）；
  趋势总分页只认完整考试，单科页默认含小测并可切“只完整考试”。
- **性能边界**：二级页 pager 不设 peek、`beyondViewportPageCount = 0`，只组合当前页；
  首页小趋势静态，主图只在趋势页播生长动画。二级页内不放横向滚动表格——
  真正的全量表格放在“全部记录”全屏页，避免和 pager 抢手势。
- **一级页改名**：底部第一项从“目标”改为“首页”（图标换 Home），因为现在它放总分 + 六科。

代价：趋势页首帧比 v0.4 重（KPI + 图表 + 表格），必须装机看帧率；
如果卡，优先砍掉二级页预组合和动画，而不是砍数据。

## ADR-14 · v0.5 小测/单科：半条记录从“待补全”变成一等数据

背景：用户要把周测/小测也记进来，但平时不一定六科齐全；旧规则把没填满的记录归为“待补全”，
只保存、不参与任何分析，导致小测记了也没用。

决策：

- **一条记录只要填了至少一科就是合法记录**；六科齐全仍是完整考试。
- **完整记录**参与总分、目标线、目标进阶、总分趋势、总分排名、桌面小组件、总分涨跌。
- **未完整记录**参与单科趋势、平均/最高/最低/波动、单科排名、单科涨跌和单科记录列表；
  不显示总分，不参与目标线。`ScoreSheet.totalOrNull()` 是唯一安全入口。
- **连续记录天数**改为任意一条已保存记录都算：空草稿不会落库，小测是主动记的；
  这样“今天还没记录”的胶囊不会在记了周测后还亮着。
- **数据过滤集中在 core**：`Stats.subjectTrend()` 默认含小测，`completeOnly = true` 时只完整；
  `Insights.build()` 只用完整考试，避免周测和模考混在一起。
- **首页/趋势分工**：首页总分页只认完整，单科页含小测；趋势总分页只认完整，单科页可切。
- **UI 文案**：旧“待补全”改“未完整/单科”，录入页状态改“已保存 N/6 科”；
  只有小测没有完整考试时，首页空状态提示“左右滑动看单科”，不再说“还没有成绩记录”。

不改 schema：`SubjectScore.raw/assigned` 本来就可空，`SheetDto` 已支持缺科。

## ADR-15 · v0.5 排名与 schema v2

背景：用户要记录各科排名和总分排名，但不记总人数；排名通过胶囊输入，不占滚轮空间。

决策：

- **字段**：`SubjectScore.rank: Int?`（单科）与 `ScoreSheet.totalRank: Int?`（总分），都从 1 起；
  不存 `rankTotal`。schemaVersion 升到 2；旧备份导入时字段缺省为 null，新备份旧版 App 会拒绝。
- **录入**：各科排名用科目卡 footer 的“排名 —”胶囊，弹窗复用 `NumberPad`（`maxDigits` 随 range 推导）；
  总分排名只在六科齐全后出现的第 7 页，点栏从 6 变 7 时淡入，不自动跳页。
  没填分数不能单独存单科排名；总分排名在未完整时保留但不展示。
- **草稿**：`EntryDraftState` 增加 rank map + totalRank，`SAVER_VERSION` 升到 v3。
- **展示**：首页/趋势总分页显示总分排名，单科页显示单科排名；记录卡/统计表显示；
  没有总人数就不算百分比、不做归一化；排名趋势如果要画，必须标注“不同考试人数不同，仅参考”。
  名次颜色反转：名次变小 = 进步（绿色），不能沿用分数的 +绿/-红。
- **沿用上次**：只复制六科分数，不复制排名/日期/备注；点完立即自动保存并给几秒撤销。

## ADR-16 · 数据安全、记录顺序与写入路径收敛（v0.5.x 重构）

背景：功能稳定后回看数据层，发现几条“平时不出事、出事就是丢数据”的路径，
以及首页/趋势/录入里多份复制粘贴的状态机。这一轮不新增功能，只做结构性修复。

决策：

- **读取失败不再伪装成空数据**。`AppRepository.state` 现在返回 `AppDataState`：
  JSON 损坏、数据版本比应用新、DataStore 读盘失败都会进入 `Failed`；
  `update()` 遇到损坏数据直接抛 `DataCorruptionException`，绝不拿默认数据覆盖。
  界面进入恢复页（重新读取 / 导入 zip / 确认重置），原始内容在用户确认前保持不动。
- **导入先迁移再严格校验**。`DataMigrations` 负责 schemaVersion 推进；
  `AppDataValidator` 在整体覆盖前检查 id 唯一、日期、分数范围、目标范围、口径、联动科目。
  导入失败不会碰现有数据。`BackupManager` 的导入/导出都放行取消异常，不把协程取消当失败。
- **schema v3**：`SheetDto.createdAt` 记录创建时间（毫秒，旧数据为 0）；
  `SettingsDto.examDate` 改为可空，null = 自动取“下一个 6 月 7 日”（`ExamCalendar`）。
  旧数据里的显式日期原样保留（迁移不猜测用户有没有改过），设置页提供“恢复自动”。
- **记录顺序只有一个来源**：`SheetOrder` 按日期 + createdAt 排序，相同键稳定保留输入顺序。
  `Stats`、`Insights`、`ScoreService` 全部走它，不再各自 `sortedBy { it.date }`。
- **草稿自动保存按 revision 记账**：`EntryDraftState` 新增 `savedRevision` 与 `dirty`，
  保存期间用户又改了，`markPersisted(…, revisionAtSave)` 只推进到旧版本，剩余修改继续保存；
  从 Bundle 恢复的未保存草稿会在重启后补存。联动开关是设置偏好，不再触发记录自动保存。
- **写入串行化 + 数据代际**：`AppRoot` 的自动保存、收尾、删除、导入都过同一把 `Mutex`；
  导入会推进 `dataGeneration` 并重启自动保存 effect，旧草稿在途的写入看到代际变了就丢弃，
  不会把旧记录写回刚导入的数据。导入/设置/分数线变更统一触发小组件刷新。
- **日期不再只在数据变化时更新**：`rememberToday()` 在午夜和回到前台时更新，
  首页倒计时、连续记录、考试日期都会跟着走。
- **录入页派生状态**：完成/有值/已填科数/点栏/当前目标线改用 `derivedStateOf`，
  滚一格不再重组整个录入页；目标线按“正在编辑的草稿总分”取，而不是最近一次已保存记录。
- **UI 重复逻辑收敛**：首页/趋势共用 `rememberScopePager` + `ScopePagerScaffold`；
  两处多选态共用 `RecordSelectionState` + `RecordSelectionHost`；
  涨跌颜色共用 `scoreChangeColor` / `rankChangeColor`。
- **小组件线程路径统一**：读盘与 `ScoreService.build` 在 IO，RemoteViews 组装与推送回主线程，
  与 Provider 路径一致；设置/分数线/导入变化也会刷新小组件。

代价：schema 从 2 升到 3，旧版 App 读到新备份会拒绝（这是设计好的）；
`examDate` 从 String 变可空，旧版 App 解码新 JSON 可能失败，因此**不建议降级安装**。
旧安装里写死的 `2027-06-07` 不会自动变成“跟随日期”，需要在设置里点一次“恢复自动”。

## ADR-17 · 2026-12-26 结构性重构：写入单出口、口径自洽、严格校验（schema v4）

背景：v0.5.4 之后做系统缺陷审计，发现多条“平时看不出、特定时序必现”的数据丢失/竞态路径，以及 UI 状态机重复实现。
这一轮不改视觉外观、不发版（不升 versionCode，留待下次新功能一起发），只做根因重构。

决策：

- **草稿只持有状态，写入归 `DraftCoordinator`（纯 Kotlin、可注入假仓库/时钟离线测）**：
  - 进程级单例 `EntryRuntime` 持有唯一 `EntryDraftState` 与 `DraftCoordinator`，协程挂在进程级 `SupervisorJob` 上，旋屏不取消在途写库；`rememberSaveable` 的 `Saver.restore` 也返回 `EntryRuntime` 里的同一实例，避免 Bundle 快照回滚旋屏间隙的输入。
  - `revision` 单调递增永不归零；`dirty` = 有分数时 `revision != savedRevision`，无分数时 `persisted`（表示需删除库中记录）。空的新稿填了又清空立即回到干净态，不空转。
  - 自动保存通过草稿内部的 `MutableSharedFlow`（CONFLATED）`saveSignal` 触发，**不依赖 `snapshotFlow` 对主线程帧循环 `sendApplyNotifications()` 的依赖**（息屏/后台无帧时也能正常触发）。防抖循环只根据 `draft.dirty` 真实状态做判断，不依赖信号条数与编辑次数一一对应（避免合并信号被吞导致永久休眠）。
  - 自动保存的 IO 写库放在 `NonCancellable` 中执行：事务要么完整写完并回写 `savedRevision`，要么完整抛错保留脏状态重试，绝不半途取消导致写了 DataStore 却没更新进度、或反过来。
  - 所有切稿操作（换日期 / 「+」 / 历史打开）是 `suspend`：在同一把 `mutex` 内先 `flush` 当前稿成功，再切 id/日期，再从 `repo.current()` 重新读取目标记录载入。导入不 flush 旧稿而是直接 `replaceAll` 后重置草稿。
  - 删除先写库成功后改内存草稿（失败草稿不丢）；撤销沿用只在 `id` 与 `revision` 都没变时删库生效。
- **仓库层 `AppRepository` 收口所有写并发**：
  - `state` 改为进程内 `StateFlow<AppDataState>`（含 `Loading`/`Ready`/`Failed`），在 `Dispatchers.Default` 上解析 JSON，`distinctUntilChanged` 原始串去重，`SharingStarted.Eagerly` 单份共享（修掉 MainActivity 和 AppRoot 各在 Main 线程解一遍 JSON 的问题）。
  - 所有 `update` 共享仓库内部 `writeMutex`，写入前统一过 `DataMigrations` + `AppDataValidator` + 域映射零丢失 round-trip 校验。本地读盘同样严格校验：任何记录/分数线损坏都进入 `Failed` 恢复页，**绝不由 Mapper `mapNotNull` 悄悄丢行后当作正常数据继续写库**（也不再因 `lines` 空而悄悄换内置默认 15 档）。恢复页的“重新读取”调 `repository.reload()` 重触发流，不再 `activity.recreate()`。
- **schema v4 与纯 JVM 备份编解码 `BackupCodec`**：
  - v4 引入 `SettingsDto.examDateAuto`（nullable 以兼容 v3 缺字段解码；迁移后保证非 null）。`DataMigrations` 把 v1~v3 历史 `lines` 为空（旧含义=用内置默认）展开成真实的 15 档 DTO，保证此后删档位不会被“空即默认”复活。
  - zip 编解码、迁移、校验放进零 Android 依赖的 `BackupCodec`，`tools/check.py --only data` 在纯 JVM 上直接跑真 zip 往返与畸形包断言（同名多个 `data.json`、超大前缀 bomb、缺 `schemaVersion`、未来版本、重复科目等）。
  - SAF 导出优先 `openOutputStream(uri, "wt")` 截断写；不支持 `"wt"` 时回退 `ParcelFileDescriptor` + `channel.truncate(0)`。导出前协调器 `flush()` 落库草稿，保证导出的是刚输入的最新分数。
  - Manifest `android:allowBackup="false"`（避免系统云备份在用户不知情时恢复旧库，与隐私说明一致）。
- **原始分口径目标线自洽**：
  - `ScoreLine.targetOf(subject, RAW)`：非再选科取 `raw`；再选科取 `raw ?: AssignScore.rawFor(assigned)` 估算。`ScoreLine.basisTotal(basis)` 在六科目标齐全时取 `targetSum(basis)`（保证 `totalDelta == Σ subject.delta`），否则退回 `total`。
  - `ScoreEngine.pickTargetLine/ladder/assess` 增加 `basis` 参数按 `basisTotal(basis)` 选档，`Assessment` 显式携带 `targetTotal` / `achievedTotal`（UI 不再直接读 `targetLine.total` 画进度条）。`ScoreLine.target.assigned` 保留 `0..100`（兼容旧版缩放产生的 <30 目标），学生成绩赋分在录入层限定官方 `30..100` 且滚轮对历史越界值动态补档（`assignedSlotsWithCurrent`）。
  - 新建/按总分重算分数线用 `core/TargetAllocator`（最大余数法 + 满分上界约束），保证六科赋分目标之和精确等于目标总分。
- **UI 交互根因修复**：
  - `ValueWheel`：外部追赶 effect 由 `LaunchedEffect(selectedIndex, ...)` 取消重启实现，正在进行的追赶会立即从新位置追新目标（不再因 `isScrollInProgress` 永久丢帧）；等待用户手指抬起（`userTouching`）才追；用户拨动结算不依赖 `active`（拨完马上滑走卡片也能存上）；`ready` 等 `visibleItemsInfo` 非空后才开。
  - `PageDots`：轻点要求抬起时在 touchSlop 内（滑动手势蹭到点栏松手不跳页）；收缩任务 `shrinkJob` 在新按下时取消，`finally` 复位 `expanded`；不再传 `onPreview` 做途中切页（长按只在点栏高亮+浮标签，松手一次跳页，避免反复重组重型趋势页掉帧）。
  - `rememberScopePager` + `ScopePagerScaffold`：**单一滚动驱动源**——外部跳页只改 `scope`（`onScopeChange`），由 `LaunchedEffect(safeScope)` 统一滚 pager；用户手势停稳才回写 `scope`。消除旧版 `scopeFromPager` 握手竞态与两处协程抢 pager 互斥锁的问题。
  - `NumberPad` 改用 `Dialog`（自带遮罩/返回键/外部点击关闭/TalkBack 窗口隔离），越界输入给 `reject` 触觉反馈。
  - 动效规范统一走 `Motion.kt` 的 `motionTween` / `spatial` / `effects`（页面零裸 `tween`）；`LocalMotionScale` 改用 API 26+ `ValueAnimator.areAnimatorsEnabled()` 并在 `ON_RESUME` 重读。
- **小组件线程与广播安全**：
  - Bitmap 一律在 `Dispatchers.Default` 预渲染（`renderBitmaps`），主线程只组装 RemoteViews 与调 `updateAppWidget`（修掉旧版在主线程画 Bitmap 的自相矛盾）。
  - Provider/Receiver 使用 `goAsync` + `withTimeout(8_000)` + `finally { pendingResult.finish() }`，拿不到 `PendingResult` 直接放弃；Provider `onReceive` 只放行系统 widget 更新/尺寸变化广播。
- **本机验证工具链加固（`tools/`）**：
  - `tools/check.py` 从 `libs.versions.toml` + BOM POM 统一解析 Kotlin/coroutines/serialization/Compose AAR 坐标，不再在 3 个 shell 脚本里各写一份硬编码版本；
  - 所有 kotlinc 调用走严格模式（退出码非 0 立即失败，绝不 `|| true`；classpath 精确来自 `libs-classpath.txt`，`android.jar` 放末尾防止它内置的 coroutines 类桩顶掉真 coroutines）；
  - `tools/check.py` 依次跑：资源/清单/R 桩自检 → core 断言 → 全量 app 类型检查（0 warning 强制）→ 测试源码类型检查（`-Xfriend-paths`）→ 离线 entry 断言（含 DraftCoordinator 并发仿真）→ 离线 data 断言（含真 zip 测试）；
  - 资源自检增加对 `AndroidManifest.xml` 资源引用与类路径、`tools/R.kt` 桩与真实 `res/` 双向一致性、代码中 `R.*` 引用与桩一致性的检查。

## ADR-18 · v0.5.5：记录一级页、单科页多选与圆角按压区

背景：全部记录藏在趋势总分页底部按钮 + Dialog 里；长按多选只在总分页和记录页生效，单科页长按只出方形灰块；按压高亮不跟随卡片圆角。

决策：

- **底栏 5 项**：首页 / 趋势 / 记录 / 录入 / 设置。`AllRecordsScreen` 去掉关闭按钮和 Dialog 壳，直接作为 Records tab；趋势页删掉「全部记录」按钮、弹窗与空态入口（空态文案提示去底部「记录」页）。底栏项 `Tab.entries` 的顺序同时是 `tab` 下标和 NavigationBar 顺序。
- **单科页接入同一套多选**：`TrendSubjectPage` 复用 `RecordSelectionState` + `RecordSelectionHost`，`selectableSheets` 按列表显示顺序（最新在前）组装；`SubjectRecordRow` 支持长按进入多选、多选态显示 Checkbox 并点击切换；`retain` 清空后自动退出选择态，不留下“已选 0 条”。
- **按压区跟随圆角**：`RecordCard`、`PartialRecordCard`、`SubjectRecordRow` 的 `combinedClickable` 从 Card 外层移进 Card 内容（Surface 的 `clip(shape)` 之内），涟漪/按压高亮按 `shapes.medium` 圆角裁剪，不再出现直角灰块；同时补 `Role.Button` / `onClickLabel` / `onLongClickLabel` 语义。

## ADR-19 · 2026-12-30：卡片内可点击行的圆角高亮 + UI 源码规则自检

背景：v0.5.6 首页「分科差距」里点一行（如「语文」）时，整行出现一块**直角**灰色按压高亮，
和卡片/行的圆角不一致。根因不是阴影也不是 Card 的 `shadowElevation`，而是
`Modifier.clickable` 的涟漪/状态层只按节点矩形边界绘制：`SubjectGapRow` 位于 `HomeCard` 的
16dp padding 之内，Card 的 `clip(shape)` 只能裁到卡片外缘，裁不到内缩的行。ADR-18 只修了
「点击层铺满整张 Card」的记录卡片，行内点击（以及趋势页「目标差构成」「六科统计」的行）
同样会露出直角灰块。

决策：

- **新增 `ui/components/Clickable.kt`**：`Modifier.clickableRow(...)` 与 `combinedClickableRow(...)`
  先 `clip(shape)`（默认 `shapes.small`，整张卡片传 `shapes.medium`）再 `clickable/combinedClickable`，
  统一带 `Role.Button` 与 `onClickLabel`。`SubjectGapRow`、`ContributionRow`、`SubjectStatsTable`
  行和 `HistoryScreen` 的 4 处记录卡片/行改用这套修饰符；`AllRecordsScreen` 的表格单元格保留
  方形高亮并显式写 `// clickable-rect: 表格单元格`。
- **`tools/check.py` 新增 `ui` 阶段（纯 Python，无依赖）**：扫描 `app/src/main/kotlin`，
  发现裸 `clickable` / `combinedClickable` 且修饰符链（前 20 行）既无 `.clip(` 又无
  `clickable-rect:` 豁免标记就失败（退出码 3）。`--only ui` 可单独跑；不依赖编译，秒级完成。
- **文档同步**：AGENTS.md 第 8 条与 ADR-7 写明「卡片 padding 内的行统一用 `clickableRow`」。

避免再犯：形状相关的规则不再只靠 review——`clickableRow` 是默认正确写法，裸 clickable 被
本地检查与 CI 的 `tools/check.py` 一起拦下；新增表格类方形高亮时必须写豁免原因。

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
4. 构建链：电脑上装 Android Studio 一套即可（JDK 17 + SDK 34）。Flutter 还要额外的 Dart/Flutter SDK 与版本对齐。
5. 小组件图表需要"把趋势图画成图片"——原生侧直接用 `android.graphics.Canvas` 画 Bitmap，一行 `RemoteViews.setImageViewBitmap` 搞定。

## ADR-2 · 小组件实现：原生 RemoteViews + 预渲染 Bitmap（不用 Glance）

- Glance（Compose for AppWidgets）仍在演进，API 面窄、版本耦合强，且底层仍是 RemoteViews。
- 直接写 `AppWidgetProvider` + XML 布局 + `RemoteViews`：最稳、最可控、零额外版本风险。
- 趋势图：用平台 `android.graphics.Canvas` 在一张 Bitmap 上绘制折线 + 目标线，
  同一份绘制代码 App 内也复用（`Image(bitmap)`），保证小组件与 App 内视觉一致。
- 该绘制器是**纯 Android API、无第三方依赖**，属于"低风险、可离线推演"的代码。

## ADR-3 · minSdk / targetSdk

- **minSdk 26（Android 8.0）**、**targetSdk 34**、**compileSdk 34**。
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

## ADR-6 · CI

- GitHub Actions：`./gradlew test` + `assembleDebug`，产出 APK artifact。
- 好处：电脑没配好环境也能先拿到能装的 APK；同时给本机"盲写"的代码提供第一道编译验证。
## ADR-7 · 本机（手机）验证方案

本机没有 aarch64 的 `aapt2`，**无法完整构建 APK**。但不能因此闭眼写代码，所以做了两层验证：

1. **规则引擎真跑**：用 `kotlinc` 直接编译 `:core` 并执行 `VerifyMain`（75 条断言）。
2. **app 模块类型检查**：`classpath = android.jar + 从 AAR 抽出的 classes.jar + compose/serialization 编译器插件`，
   `R` 用 `tools/typecheck/R.kt` 桩代替 aapt2 生成的版本。

```bash
tools/typecheck/typecheck.sh     # 首次下载约 200MB 依赖到 ~/.cache/gaokao-typecheck
```

当前结果：**core 断言全过，app 0 error / 0 warning，产出 180 个 class**。

这套检查**覆盖不到**的部分（只能由 GitHub Actions 或电脑上的真实构建发现）：
- 资源引用是否正确（`@drawable/@string` 是否存在、XML 是否合法）—— aapt2 的活
- `AndroidManifest.xml` 合并与校验
- d8/dex、打包、签名

# MD3 设计升级：调研结论与优化清单

> 对照物：PiliPlus（Flutter / Material 3 Expressive，1388 个 dart 文件）。
> 两份逐条证据的调研报告在 [piliplus-design.md](piliplus-design.md) 与 [piliplus-motion.md](piliplus-motion.md)。
> 本文只讲一件事：**对照下来，gap-line 差在哪、改了什么、还剩什么**。

## 0. 一句话结论

gap-line 的功能实现是扎实的（滚轮、草稿状态机、页签常驻都做过针对性优化），
但**视觉与动效停留在"Material 3 的默认值 + 手工微调"**：
色板只填了 9 个角色、动效用 tween 而非 M3 Expressive 的 motion scheme、
自绘点击区没有涟漪/无障碍/触觉、卡片用阴影分层而不是色阶。
PiliPlus 恰恰相反——它几乎不写动画参数，全靠 M3 的规范值和色阶。

## 1. 现状盘点（v0.3.4）

| 维度 | gap-line 现状 | 评价 |
|---|---|---|
| 配色 | lightColorScheme/darkColorScheme 只显式给了 9 个角色，其余 39 个落回 material3 **基线紫** | 差：绿主色 + 紫调 outline / surfaceContainer* / tertiary |
| 排版 | 用 material3 默认 Typography | 一般：数字是比例字宽，animateIntAsState 滚动时整行在抖 |
| 形状 | RoundedCornerShape(26/24/12/6/50) 散落在 6 个文件 | 一般：没有 token，改一次要 grep |
| 层级 | Card elevation = 2.dp 阴影 + 纯白底 | 差：与 M3 Expressive「色阶分层、弱阴影」相反 |
| 动效 | Motion.kt 三档 tween + 两条 cubic-bezier + 四个 spring | 一般：手工调参，没用到 M3 的 spatial/effects 两套规范 |
| 页签切换 | 淡入 + 6% 横向位移 | 一般：不是 M3 的 fade-through；位移暗示了不存在的层级 |
| 触觉 | 只有滚轮过档有 | 一般：切页签、选科目、按键全无反馈 |
| 无障碍 | + 按钮、联动 chip、滚轮点按都是 pointerInput + detectTapGestures | 差：没有 Role.Button、TalkBack 点不到、无涟漪 |
| 日期选择 | 系统 DatePickerDialog | 差：不跟主题色，也没有 M3 进场动画 |
| 趋势图 | Canvas 手绘折线 + 三条横线 + 虚线目标线，clipRect 擦除动画 | 一般：无面积、无刻度、目标线无标注 |
| 外观设置 | 无 | 差：不能跟随壁纸取色，也没有 OLED 纯黑 |

## 2. PiliPlus 值得抄的六件事（附证据）

1. **完整色板，而不是几个角色**。它从系统壁纸的 5 条 TonalPalette 生成**全部**角色
   （main.dart:361-407、core_palettes_ext.dart:10-89），失败才降级到单种子。
   反观我们：只给 9 个角色，剩下的基线紫就漏出来了。
2. **层级靠色阶，不靠阴影**。全仓 elevation: 只有 11 处（0/1/2/3/20），
   卡片固定 elevation 1 + shadowColor 透明 + 5% surfaceTint（theme_utils.dart:95-100）。
3. **深色下把 surfaceTint 中性化**（theme_utils.dart:78-100），否则深色界面会"一屏品牌色"。
4. **动效只有两套曲线、七档时长**。54 处 Curves. 里真正有设计感的只有
   easeInOutCubicEmphasized 和 Cubic(0.2,0,0,1)（M3 emphasized）；
   时长 100/120/150/200/300/400/500，200 与 500 是主力（piliplus-motion.md 第 5 节）。
5. **指示器不滑动**：底部导航每个目的地各挂一个指示器，选中时只把 scaleX 从 0.5 变 1
   + 100ms 淡入，颜色只用 onSurface 8%/6%（floating_navigation_bar.dart:379-420, 708-709）。
6. **触觉有唯一入口**：feed_back.dart:4-9 一个 4 行函数 + 全局开关，8 处调用点都走它。

## 3. 本次改了什么

### 3.1 设计令牌层（新增）

- ui/theme/Color.kt：**48 个角色全给**。种子仍是品牌绿 #1F6F5C，
  用 material-color-utilities 的 CorePalette.of() 按 M3 2021 tonal spec 取 tone 生成，
  结果是常量、运行时不依赖取色库。想换主色就换种子重新生成，**不要只改 primary**。
- ui/theme/Type.kt：全部角色开 tnum（等宽数字）——这是"数字滚动不抖"的正解；
  labelSmall 11→12sp（M3 的 11sp 是按拉丁字母定的，中文会糊）。
- ui/theme/Shape.kt：Shapes(4/8/12/20/28) + Spacing 常量（页面外边距/卡片内边距/卡片间距）。
- ui/theme/GapPalette.kt：红/绿语义色改成**同一套 tonal palette 的 tone**
  （亮色 45/38/30、深色 80/70/58），对比度全部 ≥4.5:1；
  gapColor(direction, level) 去掉 dark 参数，深浅色由主题决定。

### 3.2 动效层（重写 ui/Motion.kt）

- 接入 **M3 Expressive motion scheme**：MaterialExpressiveTheme(motionScheme = MotionScheme.expressive())，
  并暴露 spatial<T>(tier) / effects<T>(tier)：
  位移/缩放用**弹簧**（允许过冲），颜色/透明度用**短 tween**（不许过冲），各三档。
- 保留 Fast/Normal/Slow 毫秒档给 SizeTransform、animateScrollBy 这类兜底场景，
  新增 Slower = 500（大面积移动）与 Accelerate 曲线。
- 新增 ui/Haptics.kt：HapticFeedback.tap()/tick()/confirm()/reject() 四个语义扩展函数
  （写成扩展函数而不是 @Composable，才能在 onClick 里调）。
- 页签切换改成 **fade-through**：退出快速淡出、进入淡入 + 92%→100% 缩放。
  不再用横向位移——底部页签是平级关系，位移会暗示层级，而且整屏位移更贵。

### 3.3 交互细节

- + 按钮 → IconButton；联动 chip → Surface(onClick)；滚轮点按补 Role.Button + onClick 语义。
  这三处原来都是 pointerInput + detectTapGestures：**没有涟漪、TalkBack 点不到、没有触觉**。
- 触觉补齐：切页签（tap）、选科目（tap/confirm）、点栏吸附（tick）、自绘键盘按键（tick）。
- 卡片改 surfaceContainerLow + elevation 0 + shapes.extraLarge；
  数字键盘面板改 surfaceContainerLow + tonalElevation 2 + shapes.extraLarge，
  按键按主次用 surfaceContainerHigh / surfaceContainer 分色。
- 日期选择换成 M3 DatePickerDialog（不再用系统日历）。
- 设置页新增「外观」：跟随壁纸取色（Android 12+）/ 纯黑背景（OLED）；
  版本号改成从 PackageManager 读（原来硬编码 0.1.0，比实际版本落后三个小版本）。

### 3.4 工具链修复（重要）

tools/typecheck/typecheck.sh 以前用 ls "$CACHE"/libs/*.jar 拼 classpath。
$CACHE 是跨版本复用的，里面留着旧版本 jar，而**字典序把 material3-android-1.3.0.jar
排在 1.5.0 前面**、core-1.13.1 排在 1.19.1 前面 —— 于是本机类型检查一直在
对着 **material3 1.3.0 / core 1.13.1** 做，1.5 的新 API（MotionScheme、
MaterialExpressiveTheme）"不存在"，而 1.3 的老 API 却"存在"。这是假红也是假绿。

同时发现 savedstate-1.5.0.aar（根坐标）里**根本没有 classes.jar**（KMP 工程，
class 在 -android 变体里），以前是靠着上一版残留的 savedstate-1.2.1.jar 才"看起来能过"。

修法：classpath 只由 AARS/JARS 清单拼，顺手删掉不在清单里的残留 jar；
savedstate 换成 savedstate-android-1.5.0.aar。

### 3.5 资源自检（新增，CI 第一次红换来的）

第一次跑 CI 时 `packageDebugResources` 直接失败：
新增的 `values/colors.xml` 又声明了一遍 `ic_launcher_background`，
而 `values/ic_launcher_background.xml` 早就声明过 —— **Duplicate resources**。

这正是本机检查的结构性盲区：类型检查看得见 Kotlin，看不见资源。
任何 `@drawable`/`@color` 拼错、同名资源写两遍，都只能等 CI 打包才炸，
一来一回十几分钟。所以补了 `tools/typecheck/rescheck.py`（纯文本、零依赖）：

- **重复声明**：同一 res 目录（同名 qualifier）里同一 (type, name) 出现两次；
  或同目录同名不同扩展名（icon.png + icon.jpg）。
- **悬空引用**：`@drawable/x`、`@color/x`、`@string/x`、`@layout/x`、`@mipmap/x`、`@xml/x`
  在本模块 res 里找不到声明（`@android:` 跳过）。

已接进 `tools/typecheck/run.sh`，作为第 1/3 步先跑（最便宜、报错也最好懂）。
它不替代 aapt2：样式属性、manifest 合并、真实打包仍归 CI。

## 4. 还没做的（按收益/风险排序）

| # | 事项 | 收益 | 风险 | 备注 |
|---|---|---|---|---|
| 1 | 主界面大标题折叠（MediumTopAppBar + exitUntilCollapsedScrollBehavior） | 高 | 中 | 要重排 HomeScreen 的滚动结构；PiliPlus 见 dynamic_sliver_app_bar.dart:103-166 |
| 2 | 底部导航条随滚动隐藏（跟手 + 补偿） | 中 | 高 | 必须配 nestedScroll 的 onPostScroll 返回 Offset(0f, -available.y)，否则列表会跳（common_page.dart:57-99） |
| 3 | 记录卡片 → 录入页的共享元素过渡 | 高 | 高 | 需要 SharedTransitionLayout（实验 API），盲写风险大 |
| 4 | 桌面小组件同步新色板 | 中 | 低 | widget/WidgetChartRenderer.kt 里是独立的 Color 常量，要跟 Color.kt 对齐 |
| 5 | 趋势图交互（点某一点看当天六科） | 中 | 中 | 需要给 Canvas 加 pointerInput + 命中测试 |
| 6 | 平板/横屏用 NavigationRail | 低 | 低 | 只有一台手机时可以不做 |
| 7 | 动态取色下的语义色（红/绿）是否跟随壁纸 | 低 | 低 | 目前固定用品牌绿/错误红，语义上更稳 |

## 5. 装机后要确认的三件事（本机无法验证）

1. **Expressive 形态**：MaterialExpressiveTheme 会把按钮变成全圆角胶囊、部分组件形态变化。
   如果不喜欢，把 MotionScheme.expressive() 换成 standard()、或退回 MaterialTheme。
2. **纯黑 + 品牌绿**：深色纯黑下 primary 压暗了 10%，确认深绿按钮上的文字仍然够亮。
3. **fade-through 页签**：缩放起点 0.92，如果觉得"缩得太明显"就调到 0.96。

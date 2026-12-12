# PiliPlus MD3 视觉设计系统研究报告

> 基线：Flutter 3.47.9 / Material 3 Expressive（`pubspec.yaml:2-4`），1388 个 dart 文件。所有结论标注 `文件:行号`。
> **一句话结论：PiliPlus 把 M3 的"阴影分层 + 品牌色染色"全关掉，只留 surface 色阶 + 5% surfaceTint 做层级；用 6/12 两个半径、12/13/14 三个字号撑起全部信息密度。**

## 1. 配色系统

### 1.1 结论
三段式降级取色：系统壁纸的 5 条 TonalPalette（最优）→ 系统强调色单种子 + variant（次优）→ 关闭动态取色。三条路径都产出**字段齐全**的 ColorScheme（surfaceContainer 五档、surfaceDim/Bright、全部 Fixed 角色），不留 null 角色。

### 1.2 主链路（`lib/main.dart:361-407`）

```dart
final colors = await DynamicColorPlugin.channel.invokeMethod(DynamicColorPlugin.methodName);
if (colors != null) {                                  // ① 65 个 tone = 5 palette × 13
  final corePalettes = CorePalettesExt.fromList(colors.toList());
  _light = corePalettes.toColorScheme();               // 默认 variant: tonalSpot
  _dark  = corePalettes.toColorScheme(brightness: Brightness.dark);
  return true;
}
final Color? accentColor = await DynamicColorPlugin.getAccentColor();   // ② 降级：单强调色
_light = accentColor.asColorSchemeSeed(variant, .light);
_dark  = accentColor.asColorSchemeSeed(variant, .dark);
GStorage.setting.put(SettingBoxKey.dynamicColor, false);                // ③ 再失败就关掉开关
```

①拿的是**系统给的全部调色板**而不是单种子重算，所以色相贴合壁纸；`variant` 默认 `FlexSchemeVariant.material3Legacy`（`storage_pref.dart:363-368`）。

### 1.3 CorePalettes → 完整 ColorScheme（`lib/utils/extension/core_palettes_ext.dart:10-89`）

```dart
static CorePalettes fromList(List<int> colors) => CorePalettes(
  TonalPalette.fromList(_getPartition(colors, 0, TonalPalette.commonSize)),  // ×5 条
);
ColorScheme toColorScheme({Variant variant = .tonalSpot, Brightness brightness = .light}) {
  final scheme = DynamicScheme(
    sourceColorHct: primary.keyColor, variant: variant, isDark: brightness == .dark,
    primaryPalette: primary, secondaryPalette: secondary, tertiaryPalette: tertiary,
    neutralPalette: neutral, neutralVariantPalette: neutralVariant,
    errorPalette: TonalPalette.of(25, 84),                       // M3 标准错误色，写死
  );
  return ColorScheme(
    surface: Color(MaterialLegacyDynamicColors.surface.getArgb(scheme)),
    surfaceDim: …, surfaceBright: …, surfaceContainerLowest…Highest: …, *Fixed: …,  // 全量补齐
  );
}
```
- **`surface` 刻意回退 M3 legacy 值**（`core_palettes_ext.dart:112-120`）：`tone: isDark ? 10 : 99`。新版 material_color_utilities 改成 4/98，这里手动改回，让白底更白、黑底更黑。
- 全量角色显式赋值，保证纯黑模式能安全读 `surfaceContainerHighest`。

### 1.4 种子色 / variant / container 饱和度（`lib/utils/extension/theme_ext.dart:36-44`）

```dart
ColorScheme asColorSchemeSeed([FlexSchemeVariant variant = .material, Brightness b = .light])
  => SeedColorScheme.fromSeeds(primaryKey: this, variant: variant, brightness: b,
       useExpressiveOnContainerColors: false);   // ← 关掉 expressive 高饱和 container
```
预设 19 色（`models/common/theme/theme_color_type.dart:3-23`），默认 `0xFF5CB67B` 绿。关掉 expressive container 是刻意的：动态取色 + expressive 叠加会出刺眼大色块。

### 1.5 Bili 品牌扩展色（`lib/utils/extension/theme_ext.dart:12-28`）

```dart
extension ColorSchemeExt on ColorScheme {
  Color get vipColor  => brightness.isLight ? BiliColors.pinkLight : BiliColors.pinkDark;
  Color get blue      => brightness.isLight ? BiliColors.blueLight : BiliColors.blueDark;
  Color get btnColor  => brightness.isLight ? BiliColors.pinkLight : const Color(0xFF8F0030);
  Color get freeColor => brightness.isLight ? const Color(0xFFFF7F24) : const Color(0xFFD66011);
}
```
挂在 `ColorScheme` 上的 4 个 extension getter（**不是 ThemeExtension**），值写死在 `utils/bili_colors.dart:3-16`（`pinkLight 0xFFFF6699 / pinkDark 0xFFD44E7D / blueLight 0xFF008AC5 / blueDark 0xFF2C9CC8`）。用途：大会员粉标签、链接蓝、主 CTA、免费橙。例外：`btnColor` 深色写死 `0xFF8F0030`（更深暗红保白字对比度）。

### 1.6 纯黑模式（OLED）`theme_utils.dart:168-223`

```dart
if (isDark && Pref.isPureBlackTheme) return darkenTheme(theme);
// darkenTheme：
final color = colorScheme.surfaceContainerHighest.darken(0.7);
return theme.copyWith(
  canvasColor: Colors.black, scaffoldBackgroundColor: Colors.black,
  appBarTheme: …copyWith(backgroundColor: Colors.black),
  cardTheme: …copyWith(color: colorScheme.surfaceContainer.darken(0.75)),
  dialogTheme / bottomSheetTheme / navigationBarTheme / popupMenuTheme: color,
  navigationRailTheme: …copyWith(backgroundColor: Colors.black),
  colorScheme: colorScheme.copyWith(
    primary: …darken(0.1), secondary: …darken(0.05), error: …darken(0.05),
    surface: Colors.black, onSurface: …darken(0.15),
    surfaceContainerHighest: …darken(0.4), surfaceTint: …darken()),
);
```
三层黑：**页面/顶栏 #000 → 卡片 lerp 75% 黑 → 浮层 lerp 70% 黑**；primary/secondary 各压暗 5-10%，否则纯黑上品牌色过亮。`darken` = `Color.lerp(this, Colors.black, amount)`（`theme_ext.dart:30-34`）。

## 2. 主题层级（ThemeData 逐项覆盖）

### 2.1 结论
只覆盖 17 处，每处都在做同一件事：**关掉 M3 的浮起和染色，让层级完全由色块承担**。

| 组件 | 决策（`theme_utils.dart`） | 为什么 |
|---|---|---|
| AppBar :65-77 | `elevation 0 / scrolledUnderElevation 0 / backgroundColor surface / titleSpacing 0 / centerTitle false / title 16sp` | 滚动不变色不投影；标题左对齐贴内容；顶栏与页面同平面 |
| NavigationBar / PopupMenu :78-80, 92-94 | `surfaceTintColor = isDark ? surfaceContainerHighest : null` | 深色下指示条/菜单中性化，不被 primary 染色 |
| SnackBar :81-91 | `elevation 20 / bg secondaryContainer / onSecondaryContainer / action primary` | **唯一的高 elevation 组件**，且用容器色而非 inverseSurface |
| Card :95-100 | `elevation 1 / margin 0 / shadowColor transparent / surfaceTint = isDark ? onSurfaceVariant : null` | 靠 5% tint + surfaceContainerLow 分层，不靠阴影 |
| ProgressIndicator / Slider :101-108, 126 | `year2023: false` | 强制 M3 **Expressive** 新形态（间隙/波浪），不要 2023 旧款 |
| Dialog :109-118 | `bg surface / title 18sp / constraints 280~420` | 底色用 surface，靠 scrim 分层，不叠第二层容器色 |
| BottomSheet :119-124 | `bg surface / 顶部圆角 18` | |
| Tooltip :127-138 | 白字 + `0xE6616161` 灰底 + 圆角 4 | 不跟随主题，任意背景可读 |
| Switch :142-151 | `padding 0 / shrinkWrap / 选中 thumb 内画 ✓` | 省空间 + 状态自解释 |
| ExpansionTile :152-155 | `shape = collapsedShape = Border()` | 去掉 M3 默认上下分割线 |
| ListTile :156 | `controlAffinity: leading` | **开关/复选框放左边**（M3 默认在右） |
| FilledButton / PageTransitions :157-166 | `shadowColor transparent` / `ZoomPageTransitionsBuilder` | |

### 2.2 三条可迁移原则
1. **层级不靠阴影**：全仓 `elevation:` 共 11 次、其中数字字面量仅 7 次（0/1/2/3/20），其余走主题；卡片 elevation 1 + 阴影透明 = "无阴影但有 5% 色调"。
2. **深色中性化 surfaceTint**：`isDark` 时把 `surfaceTintColor` 从 `primary` 换成 `onSurfaceVariant`（中性浅色），卡片/导航/菜单在深色下呈灰阶，避免"一屏粉绿"。
3. **避开 inverse 系列**：SnackBar 用 `secondaryContainer`，Tooltip 用固定灰，不依赖 `inverseSurface`。

## 3. 形状与间距 token

### 3.1 结论
`Style` 只有 7 个常量，真正统治全仓库的是半径直方图上的 5 个数：**6 / 12 / 8 / 4 / 20**。

`lib/common/style.dart:4-22`（全文 22 行就是全部 token）：

```dart
static const cardSpace = 8.0;                    // 卡片网格间距
static const safeSpace = 12.0;                   // 列表项左右留白
static const mdRadius = BorderRadius.all(imgRadius);
static const imgRadius = Radius.circular(10);    // 图片通用圆角
static const borderRadius6 = BorderRadius.all(.circular(6));
static const aspectRatio = 16 / 10;              // 视频封面比例
static const bottomSheetRadius = BorderRadius.vertical(top: .circular(18));
static const dialogFixedConstraints = BoxConstraints.tightFor(width: 420);
static const topBarHeight = 52.0;                // 自定义顶栏高度
static const buttonStyle = ButtonStyle(visualDensity: VisualDensity(horizontal: -2, vertical: -1.25), tapTargetSize: .shrinkWrap);
```

### 3.2 全仓 `circular(N)` 分布（`grep -rhoE "circular\([0-9.]+" lib`）

| 半径 | 次数 | 用途（证据） |
|---|---|---|
| **6** | 89 | 小缩略图/骨架块/正文内嵌卡（`style.dart:9`、`skeleton/space_opus.dart:13`、`opus_content.dart:352`） |
| **12** | 32 | 内容卡片（`video_card_v.dart:97,114`、`live_item_app.dart:40,54`、`live_item_follow.dart:29`） |
| **8** | 29 | 列表内小块、按钮、次级面板 |
| **4** | 22 | 角标 `PBadge`（`badge.dart:86-88`）、tooltip |
| **20** | 14 | Toast（`custom_toast.dart:21`）、大面板、收藏块（`fav/note/view.dart:61`） |
| 16 / 3 | 11 / 11 | 抽屉指示器（`main/view.dart:265`）/ `PBadge` small |
| 25 | 5 | 搜索框全胶囊（`home/view.dart:146`，高 44） |
| 64→32 | 3 | 浮动导航栏（高 64 取半）（`floating_navigation_bar.dart:15`） |
| 10 / 18 | — | `Style.imgRadius` 封面头像 / bottom sheet 顶部 |

规律：**内容块 12、图片 10、小标签 4/6、面板 20、胶囊取高度一半**；没有 28/32 的大圆角卡片。

### 3.3 间距
- 网格：`mainAxisSpacing 2`、`maxCrossAxisExtent = smallCardWidth*2 = 480`、`mainAxisExtent 110`（`utils/grid.dart:21-30`）。
- 列表项左右 `Style.safeSpace = 12`（`video_card_h.dart:51`、`history/widgets/item.dart:57` 等 20+ 处）；网格间距 `cardSpace = 8`（`live/view.dart:187-188`）。
- 页面 padding 高频值：`fromLTRB(14, 6, 14, 0)`（`home/view.dart:95` 顶栏）、`all(12)`×16、`only(left: 12/16)`、`all(8)`、`all(20)`。
- 自定义顶栏高度统一 `Style.topBarHeight = 52`（`home/view.dart:112,130,139`）。

## 4. 排版

### 4.1 结论
**不用 M3 字号阶梯**，只借两个东西：全局 `fontWeight` 通道 + 各角色的 `fontSize` 数值。实际字号是 12/13/14/15/16 的手工小阶梯。

### 4.2 全局字重可调（`theme_utils.dart:35-64`）

```dart
final fontWeight = Pref.appFontWeight;
if (fontWeight != .normal) {
  final textStyle = TextStyle(fontWeight: fontWeight);      // ← 只给字重，不给字号
  textTheme = TextTheme(displayLarge: textStyle, …, labelSmall: textStyle);  // 15 角色同一 style
}
final theme = ThemeData(useMaterial3: true, textTheme: textTheme, …);
```
依赖 `ThemeData` 的 `defaultTextTheme.merge(textTheme)` 语义：只覆盖 fontWeight，字号/行高保留 M3 默认。`fontWeight` 来自 `Pref.appFontWeight`（`storage_pref.dart:590-608`，带 v1→v2 键迁移）→ 一个滑条全局加粗，不破坏布局。

### 4.3 实际字号直方图（`grep -rhoE "fontSize: [0-9.]+" lib`）

| 字号 | 次数 | 角色 |
|---|---|---|
| **13** | 219 | 正文/描述/Toast（`custom_toast.dart:24`） |
| **14** | 211 | 列表标题、对话框正文、Tooltip（`theme_utils.dart:130`） |
| **12** | 110 | 元信息：UP 名、播放量（`stat.dart:36`、`video_card_v.dart:211`） |
| 15 / 16 | 42 / 36 | 小标题 / AppBar 标题（`theme_utils.dart:73`） |
| 11 / 18 | 21 / 4 | `PBadge` 默认（`badge.dart:33`）/ Dialog 标题（`theme_utils.dart:111`） |

### 4.4 借用角色字号（关键写法）

```dart
style: TextStyle(
  height: 1.5,
  fontSize: theme.textTheme.labelMedium!.fontSize,   // 12sp，只借尺寸不借样式
  color: theme.colorScheme.outline,
)   // lib/common/widgets/video_card/video_card_v.dart:209-213
```
`titleMedium` 44 处、`titleSmall` 38、`labelMedium` 37、`bodyMedium` 32，绝大多数是 `fontSize: textTheme.xxx!.fontSize` 这种"借尺寸"（`video_card_h.dart:160,179`、`dynamics/widgets/live_panel.dart:45,55`）。

### 4.5 没有自定义 display 数字
播放量/弹幕数走 `StatWidget`：图标 13 + 文字 **12** + `outline @0.8`（`stat/stat.dart:20-40`）。`displayLarge/Medium/Small` 全仓各 1 次（就是 4.2 那个字重覆盖）。等宽数字只 2 处：登录倒计时 `FontFeature.tabularFigures()`（`login/view.dart:61`）、播放器时间 `Monospace + tabularFigures`（`pl_player/view/widgets.dart:484-492`）。行高显式：卡片标题 `height 1.38`（`video_card_v.dart:165`）、UP 名 `1.5`。→ **信息密度优先**，无"大数字看板"。

## 5. 组件形态（10 个最能体现设计语言的）

### 5.1 `MultiSelectAppBarWidget` — 上下文操作栏
`common/widgets/appbar/appbar.dart:20-56`：多选态把 AppBar 换成 左 ✕ / 标题"已选: N" / 右 全选·自定义 actions·移除（`colorScheme.error` 红字），按钮 `TextButton.styleFrom(visualDensity: VisualDensity.compact)`。→ **M3**：`TopAppBar` + 状态切换，动作用 text button。

### 5.2 `DynamicSliverAppBar.medium` — 可折叠大标题（`dynamic_sliver_app_bar.dart:103-166, 205-347`）

```dart
final isScrolledUnder = overlapsContent || forceElevated || (shrinkOffset > maxExtent - minExtent);
final effectiveTitle = AnimatedOpacity(
  opacity: isScrolledUnder ? 1 : 0,                    // 展开时不显示标题
  duration: const Duration(milliseconds: 500),
  curve: const Cubic(0.2, 0.0, 0.0, 1.0), child: title);
… elevation: isScrolledUnder ? elevation : 0.0,
… flexibleSpace: IgnorePointer(ignoring: isScrolledUnder, child: DynamicFlexibleSpaceBar(background: …))
```
collapsed 高度 = `topPadding + kToolbarHeight + bottomHeight + 1`（:306-307）；背景层随折叠淡出（`fadeStart = 1 - kToolbarHeight/deltaExtent`，:401-411）；parallax 位移 `deltaExtent/4`（:371-374）。用例：个人主页 `member/view.dart:105-127`（flexibleSpace = 用户信息卡）、话题页 `dynamics_topic/view.dart:179-234`（头图）。→ **M3**：`MediumTopAppBar` + `exitUntilCollapsedScrollBehavior()`。

### 5.3 `FloatingNavigationBar` — 悬浮胶囊导航（`floating_navigation_bar.dart:8-18, 66-137`）

```dart
const _kNavigationHeight = 64.0;
const _kIndicatorWidth = 86.0;
const _kBorderRadius = BorderRadius.all(.circular(_kNavigationHeight / 2));   // 32
const _kNavigationShape = RoundedSuperellipseBorder(borderRadius: _kBorderRadius);
…
width: destinations.length * _kIndicatorWidth,          // 宽度随 tab 数变
decoration: ShapeDecoration(
  color: ElevationOverlay.applySurfaceTint(backgroundColor ?? surfaceContainer, …),
  shape: RoundedSuperellipseBorder(borderRadius: _kBorderRadius)),
child: Padding(padding: EdgeInsets.all(4), child: Row(…)),   // 内边距 4
```
外层 `Padding(bottom: 8 + viewPadding.bottom)` → **离底 8dp 悬浮**；默认色 `surfaceContainer`（:728）。三种导航并存：浮动胶囊 / `NavigationBar` / `BottomNavigationBar`（`main/view.dart:151-207`）。→ **M3**：`Surface(shape = RoundedCornerShape(32.dp), shadowElevation = 3.dp)` 包 `NavigationBar(containerColor = Transparent)`。

### 5.4 36dp tonal 图标按钮（全仓通用，`button/icon_button.dart:3-35`、`toolbar_icon_button.dart:17-39`）

```dart
SizedBox(width: 36, height: 36, child: IconButton(style: IconButton.styleFrom(
  padding: EdgeInsets.zero,
  iconSize: iconSize ?? size / 2,                        // 18
  backgroundColor: colorScheme.secondaryContainer,
  foregroundColor: colorScheme.onSecondaryContainer)));
// 工具条版：selected ? onSecondaryContainer : outline，选中底色 secondaryContainer
```
→ **M3**：`FilledTonalIconButton` + `Modifier.size(36.dp)`；未选中用 `IconButton(contentColor = outline)`。

### 5.5 `showConfirmDialog` — 对话框（`dialog/dialog.dart:4-35`）
`AlertDialog` + 两个 `TextButton`，**取消按钮文字 `colorScheme.outline`**，确认用默认 primary；宽度由主题 `BoxConstraints(minWidth: 280, maxWidth: 420)`（`theme_utils.dart:117`）限制。另一类"状态选择器"用 `SimpleDialog` + `ListTile(dense: true, title: Text(fontSize: 14))`（`dialog.dart:57-99`）。→ **M3**：`AlertDialog` + `DialogProperties(usePlatformDefaultWidth = false)` + `Modifier.widthIn(280.dp, 420.dp)`。

### 5.6 `DynDraggableScrollableSheet` — 可拖拽面板（`draggable_sheet/dyn.dart:54-80`）

```dart
bool _isAtTop = true;
@override bool get listShouldScroll => !_isAtTop || super.listShouldScroll;
@override void applyUserOffset(double delta) { if (_isAtTop && pixels > 0) _isAtTop = false; super.applyUserOffset(delta); }
@override Drag drag(DragStartDetails d, VoidCallback cancel) { _isAtTop = pixels == 0; return super.drag(d, cancel); }
```
即"列表在顶部时优先拖面板"。实际弹层：`showModalBottomSheet(useSafeArea: true, isScrollControlled: true, constraints: BoxConstraints(maxWidth: min(640, shortestSide)))`（`audio/view.dart:205-212`），顶部 32×3 拖拽条（:604-610）。→ **M3**：`ModalBottomSheet` + `BottomSheetDefaults.DragHandle(width = 32.dp)`。

### 5.7 `PBadge` — 角标/标签（8 种语义，`badge.dart:51-88`）

| type | 底 / 字 |
|---|---|
| primary | `primary` / `onPrimary` |
| secondary / shop | `secondaryContainer @0.5` / `onSecondaryContainer`·`onSurfaceVariant` |
| gray（时长） | `Colors.black45` / `Colors.white` |
| error | 深色 `errorContainer/onErrorContainer`；浅色 `error/onError` |
| line_primary / line_secondary | 透明 + 1px 描边 / `primary`·`secondary` |
| free | `freeColor` 橙 / 白 |

默认 `fontSize 11 / bold / height 1`，圆角 small=3、medium=4（:86-88），padding `(v2,h3)`。→ **M3**：`Badge`（数字）；描边版 `Surface(shape = RoundedCornerShape(4.dp), border = BorderStroke(1.dp, primary))`。

### 5.8 `ColorPalette` — 主题色板预览（`color_palette.dart:16-71`）
`ClipOval` 内上方 `primary`、下方左 `tertiary` 右 `primaryContainer` 三色拼块；选中叠 23×23 `surfaceContainer` 圆 + primary ✓；外框 50×50 `onInverseSurface` + `Style.mdRadius(10)`。→ 无直接 M3 组件。

### 5.9 `Arc` — 圆弧进度（`custom_arc.dart:5-40, 88-106`）

```dart
final paint = Paint()..color = color..strokeWidth = strokeWidth..style = PaintingStyle.stroke;
final rect = Rect.fromCircle(center: Offset(radius, radius), radius: radius);
context.canvas.drawArc(rect, -pi / 2, progress * 2 * pi, false, paint);   // 12 点起
```
用于头像上的粉丝牌/等级环，默认 `strokeWidth 2`。→ **M3**：`CircularProgressIndicator(progress = { p }, strokeWidth = 2.dp)` 或 `Canvas{ drawArc }`。

### 5.10 `VideoProgressIndicator` — 细进度条（`progress_bar/video_progress_indicator.dart:20-35, 115-155`）
默认 `radius 10 / height 4`，画"下圆角 RRect"后按 progress 裁左彩右灰；`<=0` 全灰、`>=1` 全彩。→ **M3**：`LinearProgressIndicator(trackColor = …, drawStopIndicator = {})`。

## 6. 深浅色与对比度

### 6.1 `surfaceContainer*` 分工
使用次数：`outline 539`、`onSurfaceVariant 136`、`onInverseSurface 88`、`surfaceContainerHighest 11`、`surfaceContainer 10`、`surfaceContainerHigh 8`、`Low 3`、`Lowest 2`。

| 用途 | 角色 | 证据 |
|---|---|---|
| 页面底 / 顶栏 | `surface` | `theme_utils.dart:70` |
| 卡片底 | M3 默认 `surfaceContainerLow` + 5% tint | 卡片主题只改 elevation/margin/shadow/tint（`theme_utils.dart:95-100`） |
| **输入框 / 骨架块 / 图片占位 / 小面板底** | **`onInverseSurface`** | `dynamics_mention/view.dart:122-123`（`filled: true, fillColor: onInverseSurface`）、`whisper_block/view.dart:206-207`、`skeleton/video_card_v.dart:12`、`network_img_layer.dart:106`、`color_palette.dart:64` |
| 浮层面板（表情/粉丝牌/下载） | `surface` 或 `surfaceContainerHigh` | `emote_tooltip.dart:26`、`fans_medal/view.dart:244-245`、`member_home/view.dart:150` |
| 导航栏底 | `surfaceContainer` | `floating_navigation_bar.dart:728` |
| 选中/按钮底 | `secondaryContainer` | `icon_button.dart:17-18`、`toolbar_icon_button.dart:27,34` |
| 次要文字/描边/图标 | `outline`（539）、`onSurfaceVariant` | `stat.dart:23`、`video_card_v.dart:212` |

**`onInverseSurface` 是 PiliPlus 的"中性填充色"**：M3 里 light ≈ tone 95、dark ≈ tone 20，双向可用 —— 绕过 `surfaceContainerHighest` 语义，拿到"比卡片更深一档的块"。

### 6.2 `onXxx` 配对例外（有意为之）
1. **Tooltip**：固定 `Colors.white` + `0xE6616161`，完全无视 scheme（`theme_utils.dart:127-138`）。
2. **PBadge.gray**：`black45` + `white`（`badge.dart:58-60`）—— 盖在封面上，与内容无关。
3. **PBadge.error**：深色 `errorContainer/onErrorContainer`，浅色 `error/onError`（`badge.dart:61-68`）。
4. **SnackBar**：`secondaryContainer + onSecondaryContainer`（`theme_utils.dart:85,89`），不是 `inverseSurface`。
5. **搜索框**：底 `onSecondaryContainer @0.05`、字 `outline`（`home/view.dart:152,179`）—— 底字不同角色，靠极低 alpha 保对比。
6. `btnColor` 深色写死 `0xFF8F0030`（`theme_ext.dart:20`）。

### 6.3 纯黑对 OLED
见 1.6：**不是 surface 一黑了之**，而是同步下调卡片/浮层/彩色亮度，维持"黑 → 深灰 → 稍深灰"三级差；`onSurface` 也 `darken(0.15)`，避免纯黑上纯白字的光晕。

## 7. 自适应

### 7.1 结论
三套机制：**宽度决定列数、平板换导航壳、全局 uiScale 缩放**；`horizontalScreen` 不是布局断点。

### 7.2 列数自适应（`utils/grid.dart:21-30`）

```dart
static final double smallCardWidth = Pref.smallCardWidth;          // 默认 240（storage_pref.dart:188-189）
static SliverGridDelegateWithMaxCrossAxisExtent videoCardHDelegate({double mainAxisExtent = 110}) =>
  SliverGridDelegateWithMaxCrossAxisExtent(
    mainAxisSpacing: 2, mainAxisExtent: mainAxisExtent,
    maxCrossAxisExtent: Grid.smallCardWidth * 2);                  // 480
```
列数 = `ceil(宽 / (480 + spacing))`；用户可改 240 这个基数（`style_settings.dart:175` 提示"宽度越小列数越多"）。

### 7.3 平板换导航壳（`main/view.dart:237-289`）
`isTabletOf && optTabletNav` → `NavigationDrawer`（宽 80 或 130 + padding，指示器圆角 12/16）或 `NavigationRail`（`labelType: none/selected`），背景均 `Colors.transparent`。弹层宽度上限 `maxWidth: min(640, MediaQuery.shortestSideOf(context))`（`audio/view.dart:205-212, 459, 591`）。平板放大内容区：`isTabletOf ? 300 : 170`（`dynamics_create/view.dart:585`）。

### 7.4 uiScale 全局缩放（两处叠加）
1. 渲染层：`ScaledWidgetsFlutterBinding` 覆写 `createViewConfiguration`，逻辑尺寸 ÷ scaleFactor、DPR × scaleFactor（`common/widgets/scale_app.dart:13-40`），启动时 `instance.scaleFactor = Pref.uiScale`（`main.dart:105`）。
2. Widget 层再复制一份 MediaQuery（`main.dart:326-359`）：

```dart
if (uiScale != 1.0) {
  child = MediaQuery(data: mediaQuery.copyWith(
    textScaler: textScaler,                            // 独立于 uiScale 的字号缩放
    size: mediaQuery.size / uiScale,
    padding: tmpPadding ?? mediaQuery.padding / uiScale,
    viewInsets: mediaQuery.viewInsets / uiScale,
    devicePixelRatio: mediaQuery.devicePixelRatio * uiScale), child: child!);
}
```
设置页 0.5~1.5 滑条（`style_settings.dart:470-551`）；`textScale` 是**独立开关**（`main.dart:329`），可只放大文字不动布局。

### 7.5 其他
- 折叠屏/窗口模式：`MaxScreenSize` 用 Android API 取物理最大尺寸，与当前尺寸不等即窗口模式（`utils/max_screen_size.dart:6-34`），配置变化时重取。
- `horizontalScreen` 真实含义：**视频全屏锁横屏还是跟随传感器**（`storage_pref.dart:641-646`，默认 = isTablet）。

## 8. 可迁移到 Compose 的清单

| # | PiliPlus 做法（证据） | Compose / M3 实现 |
|---|---|---|
| 1 | 系统壁纸 5 条 TonalPalette → 完整 ColorScheme（`main.dart:366-377`） | `dynamicLightColorScheme(context)` / `dynamicDarkColorScheme(context)`；要 5 条调色板自组则用 material-color-utilities `CorePalette` + `ColorScheme` |
| 2 | 单种子 + variant + 关掉 expressive container（`theme_ext.dart:36-44`） | `ColorScheme.fromSeed(seed, dynamicVariant = DynamicVariant.TonalSpot)`（material3Legacy ≈ TonalSpot）；别用 `Fidelity/Content` |
| 3 | surface 回退 tone 10/99（`core_palettes_ext.dart:112-120`） | Compose M3 的 `surface` 本就是 10/99 语义，直接用；需覆盖就 `copy(surface = …)` |
| 4 | 品牌扩展色 `vipColor/blue/btnColor/freeColor`（`theme_ext.dart:12-28`） | `staticCompositionLocalOf<BiliExtraColors>` + `CompositionLocalProvider`；或自定义 `ColorScheme` 子类加 role |
| 5 | 纯黑模式 `darkenTheme`（`theme_utils.dart:174-223`） | `darkScheme.copy(surface = Black, surfaceContainer = lerp(sc, Black, .75f), primary = lerp(primary, Black, .1f))`，用 `androidx.compose.ui.graphics.lerp` |
| 6 | AppBar `elevation 0 / scrolledUnder 0 / 标题 16sp 左对齐`（`theme_utils.dart:65-77`） | `TopAppBar(title = { Text(…, style = typography.titleMedium.copy(fontSize = 16.sp)) }, colors = topAppBarColors(containerColor = surface), scrollBehavior = pinnedScrollBehavior())` |
| 7 | 卡片 `elevation 1 + 阴影透明 + 5% tint`（`theme_utils.dart:95-100`） | `Card(colors = CardDefaults.cardColors(containerColor = surfaceContainerLow), elevation = CardDefaults.cardElevation(1.dp))`，不加 `Modifier.shadow`；Compose 无 surfaceTint 概念，用色阶代替 |
| 8 | 深色把 tint 换成 `onSurfaceVariant` | Compose 无此机制；直接给深色一套低饱和 `surfaceContainer*` |
| 9 | SnackBar `secondaryContainer + elevation 20`（`theme_utils.dart:81-91`） | `Snackbar(containerColor = secondaryContainer, contentColor = onSecondaryContainer, actionColor = primary)` + `Modifier.shadow(20.dp)` |
| 10 | Dialog `280~420`（`theme_utils.dart:117`） | `AlertDialog(properties = DialogProperties(usePlatformDefaultWidth = false), modifier = Modifier.widthIn(280.dp, 420.dp))` |
| 11 | Sheet 顶部圆角 18 + 宽度上限（`theme_utils.dart:119-124`、`audio/view.dart:210`） | `ModalBottomSheet(shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp), containerColor = surface, modifier = Modifier.widthIn(max = min(640.dp, cfg.smallestScreenWidthDp.dp)))` |
| 12 | Tooltip 固定灰白（`theme_utils.dart:127-138`） | `Tooltip(colors = TooltipDefaults.plainTooltipColors(containerColor = Color(0xE6616161), contentColor = Color.White))` |
| 13 | Switch 选中 thumb 画 ✓、padding 0（`theme_utils.dart:142-151`） | `Switch(checked, thumbContent = { if (checked) Icon(Icons.Done, null, Modifier.size(SwitchDefaults.IconSize)) })` |
| 14 | ExpansionTile 去分割线（`theme_utils.dart:152-155`） | `shape = RoundedCornerShape(0.dp)`，不画 `HorizontalDivider` |
| 15 | ListTile 控件在左（`theme_utils.dart:156`） | `Row { Switch(); ListItem(…) }` 手排（M3 `ListItem` 无 controlAffinity） |
| 16 | 全局字重可调（`theme_utils.dart:38-58`） | `fun Typography.withWeight(w)` 逐角色 `copy(fontWeight = w)`，传 `MaterialTheme(typography = …)` |
| 17 | 字号阶梯 13/14/12/15/16（§4.3） | 自定义 `Typography`（bodySmall 12 / bodyMedium 14 / titleSmall 14 / titleMedium 16 / labelMedium 12），或 `object AppType { val meta = 12.sp }` |
| 18 | 半径 6/12/8/4/20/10/18/25（§3.2） | `object RadiusTokens { Card = RoundedCornerShape(12.dp); Thumb = 10.dp; Badge = 4.dp; Small = 6.dp; Panel = 20.dp; Sheet = top 18.dp; Pill = 50% }` |
| 19 | 间距 `cardSpace 8 / safeSpace 12 / topBar 52`（`style.dart:5-16`） | `object Spacing { Card = 8.dp; Safe = 12.dp; TopBar = 52.dp }`，用于 `contentPadding` / `spacedBy` |
| 20 | 网格 `maxCrossAxisExtent 480 / mainAxisExtent 110 / spacing 2`（`grid.dart:21-30`） | `LazyVerticalGrid(columns = GridCells.Adaptive(240.dp), verticalArrangement = Arrangement.spacedBy(2.dp))` |
| 21 | 平板换导航（`main/view.dart:237-289`） | `NavigationSuiteScaffold`（adaptive），或按 `WindowSizeClass` 切 `NavigationRail`/`NavigationDrawer` |
| 22 | 悬浮胶囊导航（`floating_navigation_bar.dart:8-18`） | `Surface(shape = RoundedCornerShape(32.dp), color = surfaceContainer, shadowElevation = 3.dp) { NavigationBar(containerColor = Transparent, modifier = Modifier.height(64.dp)) }`，外层 `padding(bottom = 8.dp + navBarInsets)` |
| 23 | 折叠大标题 + 标题淡入（`dynamic_sliver_app_bar.dart:114-123`） | `MediumTopAppBar(scrollBehavior = exitUntilCollapsedScrollBehavior())`；淡入用 `graphicsLayer { alpha = fraction }` |
| 24 | 36dp tonal 图标按钮（`button/icon_button.dart:3-35`） | `FilledTonalIconButton(modifier = Modifier.size(36.dp), colors = filledTonalIconButtonColors(containerColor = secondaryContainer, contentColor = onSecondaryContainer))` |
| 25 | 搜索框 44 高 / 圆角 25 / `onSecondaryContainer @5%`（`home/view.dart:145-190`） | `Surface(onClick = …, shape = RoundedCornerShape(25.dp), color = onSecondaryContainer.copy(alpha = .05f), modifier = Modifier.fillMaxWidth().height(44.dp))` + `Row { Icon(Search, tint = onSecondaryContainer); Text(hint, color = outline) }` |
| 26 | 角标 8 语义（`badge.dart:51-88`） | `Badge(containerColor = primary, contentColor = onPrimary)`；描边版 `Surface(shape = RoundedCornerShape(4.dp), border = BorderStroke(1.dp, primary))` |
| 27 | 元信息 `StatWidget`（`stat.dart:20-40`） | `Row(spacedBy(2.dp)) { Icon(size = 13.dp, tint = outline.copy(alpha = .8f)); Text(12.sp, color = 同色) }` |
| 28 | 输入框/骨架底 `onInverseSurface`（§6.1） | 语义化改写为 `surfaceContainerHighest`；照抄则 `MaterialTheme.colorScheme.onInverseSurface` |
| 29 | Toast `primaryContainer @0.9` + 圆角 20（`custom_toast.dart:11-30`） | `Snackbar(containerColor = primaryContainer.copy(alpha = .9f), shape = RoundedCornerShape(20.dp), duration = Short)` |
| 30 | 等宽数字（`login/view.dart:61`） | `TextStyle(fontFeatureSettings = "tnum")` |
| 31 | 圆弧进度 `Arc`（`custom_arc.dart:88-106`） | `CircularProgressIndicator(progress = { p }, strokeWidth = 2.dp)` 或 `Canvas { drawArc(-90f, 360f * p, false, Stroke(2.dp.toPx())) }` |
| 32 | uiScale 全局缩放 + 文字缩放分离（`main.dart:326-359`） | `CompositionLocalProvider(LocalDensity provides Density(density = base * uiScale, fontScale = textScale))` 包根节点 |
| 33 | 骨架屏同色填充（`skeleton/video_card_v.dart:12`） | `Modifier.background(surfaceContainerHighest, RoundedCornerShape(10.dp))` + shimmer |
| 34 | 动效 500ms + `Cubic(0.2,0,0,1)`（`dynamic_sliver_app_bar.dart:120-121`）、`easeInOutCubicEmphasized`（`main/view.dart:224`） | `tween(500, easing = CubicBezierEasing(.2f, 0f, 0f, 1f))`；M3 1.4 可用 `MotionScheme.standard` |
| 35 | 顶栏/底栏随滚动隐藏（`common_page.dart:42-103`，offset 夹 `0..52`） | `TopAppBarDefaults.enterAlwaysScrollBehavior()` + `nestedScroll`，或 `Modifier.offset { IntOffset(0, -offset) }` |
| 36 | 页面切换 Zoom（`theme_utils.dart:162-166`） | Compose 默认 fade/scale 即可 |

### 只抄 5 件事的话
1. **卡片 = elevation 1 + 阴影透明 + 5% surfaceTint**（§2.1）：不做阴影体系，全靠色阶分层。
2. **深色把 surfaceTint 换成中性色**（§2.2）：一处设置解决"深色一屏品牌色"。
3. **半径收敛到 6/12/4/20 四档 + 胶囊取半高**（§3.2）：89 次 6、32 次 12 撑起全部界面。
4. **字号 12/13/14 三档 + 全局只调 fontWeight**（§4）：密度优先，字重是唯一全局排版开关。
5. **纯黑模式三层黑 + 彩色压暗 5-10%**（§1.6）：OLED 上不是简单 `#000`，而是维持三级明度差。

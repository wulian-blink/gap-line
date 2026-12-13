# PiliPlus 动效与交互反馈体系研究

> 源码 /root/workspace/PiliPlus（Flutter，Material 3，1388 个 dart 文件）。目标：逐条翻译成 Jetpack Compose 可执行实现。所有结论附 文件:行号。

## 0. 总览
**结论：手写 AnimationController 是主流，隐式动画是例外；全仓库只有 1 处无限循环动画。**

| 指标 | 数 | 指标 | 数 | 指标 | 数 |
|---|---|---|---|---|---|
| AnimationController | 86 | AnimatedSwitcher | 3 | AnimatedOpacity | 12 |
| TickerProvider/SingleTicker | 75 / 59 | AnimatedSize | 7 | AnimatedSlide | 6 |
| GestureDetector / InkWell | 344 / 133 | TweenAnimationBuilder | 2 | AnimatedList | 2 |
| RepaintBoundary（含 isRepaintBoundary） | 18 | .repeat( 无限循环 | **1** | 自定义贝塞尔曲线 | 1 |

## 1. 页面转场
**结论：没有转场体系。路由表零配置，全局被钉成 M3 Zoom；只有"发布页"和"图片查看器"两个自定义 Route；没有 Cupertino 返回手势。**
### 1.1 路由表零配置
`lib/router/app_pages.dart:75-82` —— 183 行里没有一处 transition/customTransition，全是 `GetPage(name: '/home', page: () => const HomePage())` 这类名字→页面映射。
### 1.2 全局转场 = Zoom，只覆盖 android
`lib/utils/theme_utils.dart:162-166`（全仓库唯一一处）：
~~~dart
pageTransitionsTheme: const PageTransitionsTheme(
  builders: { TargetPlatform.android: ZoomPageTransitionsBuilder() }),
~~~
**没有** SharedAxis / FadeThrough / ContainerTransform 的等价物。进入缩放+淡入、退出缩小淡出，时长走 MaterialPageRoute 默认 300ms。
### 1.3 自定义 Route ①：发布/输入页从底部整屏推上来
`pages/common/publish/publish_route.dart:4-17, 48-67` —— 桌面 400ms / 移动 500ms，纯位移、无 fade、无 CurvedAnimation，所以是匀速推上来：
~~~dart
class PublishRoute<T> extends PopupRoute<T> {
  Widget buildTransitions(...) => SlideTransition(
    position: animation.drive(Tween<Offset>(begin: const Offset(0.0, 1.0), end: Offset.zero)), child: child);
~~~
### 1.4 自定义 Route ②：图片查看器半透明 Hero 路由
`image_viewer/hero_dialog_route.dart:17-45` —— opaque=false + 300ms Curves.easeOut 纯淡入：
~~~dart
bool get opaque => false;
Duration get transitionDuration => const Duration(milliseconds: 300);
Widget buildTransitions(...) => FadeTransition(
  opacity: animation.drive(CurveTween(curve: Curves.easeOut)), child: child);
~~~
`image_viewer/hero.dart:3-26` —— createRectTween 把 begin 先"居中裁成 end 的宽高"再插值，避免小图放大变形：`Hero(tag: tag, createRectTween: createEndRectTween, child: child)`，其中 beginRect 用 `Rect.fromLTWH(left + (width-endWidth)/2, top + (height-endHeight)/2, endWidth, endHeight)`。
### 1.5 Hero 20 处，tag 必带作用域后缀
`gallery_viewer.dart:527` Hero(tag: item.url + widget.tag)；`image_grid_view.dart:252` Hero(tag: item.url + hashCode)。其余：`fav_detail/view.dart:383`、`fav/video/widgets/item.dart:45`、`subscription/widgets/item.dart:48`、`mine/widgets/fav_item.dart:49`、`dynamics/widgets/module_panel.dart:253`、`article/view.dart:653`。
### 1.6 Cupertino 返回手势：不存在
全仓库无 CupertinoPageRoute / CupertinoRouteTransitionMixin / popGestureEnabled（`lib/scripts/*.patch` 只是源码副本）。唯一"手势返回"是自研横向边缘滑动，只用在回复/发布页 —— `pages/common/slide/common_slide_page.dart:16, 110-135`：
~~~dart
static const double offset = 30.0;                       // 距边 30px 内才认
_animController.value = max(0, _isRTL ? from - to : to - from) / _maxWidth;   // 进度
if (_animController.value * _maxWidth + dx >= 100) { Get.back(); } else { _animController.reverse(); }
~~~
关闭表现是 Align(heightFactor: 1 - value) 高度塌陷而非位移（`:89-99`）—— 不建议照抄。

## 2. 底部导航 FloatingNavigationBar
**结论：它是 MD3 NavigationBar 的 fork。指示器不是"一颗药丸滑动"，而是每个目的地各自 scaleX 0.5→1 + 100ms 淡入；隐藏逻辑不在组件里，在 MainController + CommonPageState，有"跟手"和"二态滑出"两套。**
### 2.1 几何常量与指示器缩放
`common/widgets/floating_navigation_bar.dart:10-18, 379-397`：
~~~dart
const _kNavigationHeight = 64.0;  const _kIndicatorWidth = 86.0;  const _kIndicatorPaddingInt = 4.0;
const _kBorderRadius = BorderRadius.all(.circular(_kNavigationHeight / 2));  // 32，条宽 = n * 86
static final _anim = Tween<double>(begin: .5, end: 1.0)
    .chain(CurveTween(curve: Curves.easeInOutCubicEmphasized));
final double scale = animation.isDismissed ? 0.0 : _anim.evaluate(animation);
Transform(transform: Matrix4.diagonal3Values(scale, 1.0, 1.0), child: child);  // 只缩 X
~~~
底部外距 8.0（`:39`）。指示器淡入固定 100ms、alwaysDoFullAnimation 保证连点也从头播（`:400-420`）：`_SelectableAnimatedBuilder(duration: const Duration(milliseconds: 100), alwaysDoFullAnimation: true, builder: (c, fade) => FadeTransition(opacity: fade, ...))`。
颜色刻意极淡（暗 8% 白 / 亮 6% 黑），不是 secondaryContainer —— `:708-709, 750-755`：`_indicatorDark = Color(0x15FFFFFF); _indicatorLight = Color(0x10000000);`
### 2.2 图标硬切、标签淡入上移
`:205-212` 选中/未选中图标直接三目换，无过渡：`animation.isForwardOrCompleted ? selectedIconWidget : unselectedIconWidget;`
`:476-489` 正反曲线互为镜像（进出都是"慢起快收"）：
~~~dart
case NavigationDestinationLabelBehavior.onlyShowSelected:
  return _CurvedAnimationBuilder(animation: info.selectedAnimation, curve: Curves.easeInOutCubicEmphasized,
    reverseCurve: Curves.easeInOutCubicEmphasized.flipped, builder: builder);
~~~
位移在 **layout 阶段**插值（只重排不重绘）—— `:514-516, 532-537`：`_NavigationDestinationLayoutDelegate({required this.animation}) : super(relayout: animation)`，yPositionOffset 由 `Tween(begin: halfHeight(iconSize), end: halfHeight(iconSize)+halfHeight(labelSize))` 插值。但默认 alwaysShow（`:716`），线上实际只有"指示器缩放"在动。
### 2.3 驱动核心：每项一个 500ms 控制器
`:25, 600-637`：
~~~dart
_controller = AnimationController(vsync: this)..duration = widget.duration;  // 默认 500ms
_controller.value = widget.isSelected ? 1.0 : 0.0;
if (oldWidget.isSelected != widget.isSelected) {
  widget.isSelected ? _controller.forward(from: widget.alwaysDoFullAnimation ? 0 : null)
                    : _controller.reverse(from: widget.alwaysDoFullAnimation ? 1 : null); }
~~~
### 2.4 滚动隐藏：跟手版 + 二态版
`pages/main/view.dart:209-231`：
~~~dart
if (_mainController.barOffset case final barOffset?) {          // 跟手
  return Obx(() => FractionalTranslation(
    translation: Offset(0.0, barOffset.value / Style.topBarHeight), child: bottomNav)); }
if (_mainController.showBottomBar case final showBottomBar?) {   // 二态
  return Obx(() => AnimatedSlide(curve: Curves.easeInOutCubicEmphasized,
    duration: const Duration(milliseconds: 500),
    offset: Offset(0, showBottomBar.value ? 0 : 1), child: bottomNav)); }
~~~
跟手的核心是"抵消被吃掉的滚动" —— `pages/common/common_page.dart:57-63, 71-99`：
~~~dart
_barOffset!.value = clampDouble(_barOffset!.value + scrollDelta, 0.0, Style.topBarHeight);
if (notification is ScrollUpdateNotification) {
  if (notification.dragDetails == null) return false;      // 惯性滚动不跟手
  final offset = value - newValue;
  if (offset != 0) { _barOffset!.value = newValue;
    Scrollable.of(notification.context!).position.correctBy(offset); }  // 关键补偿
}
if (notification is OverscrollNotification) _updateOffset(notification.overscroll);
~~~
开关：`pages/main/controller.dart:89-98`（barHideType = instant 用二态，sync 用跟手）。
### 2.5 点按 tab 的反馈
`pages/main/controller.dart:291-314` —— 每次切 tab 震一下（feedBack() = HapticFeedback.lightImpact()）；同一 tab 500ms 内再点 = 下拉刷新，用 EasyThrottle 节流 500ms。

## 3. 列表与内容出现
**结论：没有逐项入场动画；内容出现只靠"图片 120ms 淡入 + 自研高度动画 + 骨架扫光"三件事。**
### 3.1 隐式动画只用于换值
AnimatedSwitcher 全仓库 3 处、TweenAnimationBuilder 2 处。`video/introduction/ugc/widgets/action_item.dart:102-109`（点赞数变化）：
~~~dart
AnimatedSwitcher(duration: const Duration(milliseconds: 300),
  transitionBuilder: (child, animation) => ScaleTransition(scale: animation, child: child), child: child);
~~~
其余：`dynamics/widgets/action_panel.dart:122`（400ms）、`live_room/view.dart:943`、`pl_player/view/view.dart:1928/1949`。
### 3.2 高度动画用自研 RenderAnimatedSize 子类
`common/widgets/animated_height.dart:75-100` —— 唯一改动是"完全收起时不 layout、不 paint"，曲线默认 Curves.linear（`:107`）：
~~~dart
bool get _isInvisible => !isAnimating && !expand;
void performLayout() { if (_isInvisible) { _heights = const (from: 0, to: 0);
    child!.layout(constraints); size = constraints.constrain(.zero); return; } super.performLayout(); }
void paint(...) { if (_isInvisible) { _clipRectLayer.layer = null; return; } ... }
~~~
### 3.3 展开/收起：AnimatedCrossFade fork + 300ms 线性
`common/widgets/expandable.dart:18-28`（唯一调用点 `video/introduction/ugc/view.dart:249`）：`_AnimatedCross(alignment: .topLeft, sizeCurve: Curves.linear, crossFadeState: expand ? .showSecond : .showFirst, duration: const Duration(milliseconds: 300))`。
### 3.4 列表无入场动画
AnimatedList 全仓库仅 2 处，用在"插入即提示"（跳过片段浮层）—— `pages/video/view.dart:1494-1510`、`sponsor_block/block_mixin.dart:47`：`AnimatedList(key: listKey, reverse: true, shrinkWrap: true, initialItemCount: listData.length, itemBuilder: (context, index, animation) => ...)`。
### 3.5 图片淡入统一 120ms
`common/widgets/image/network_img_layer.dart:17-18`（所有封面/头像/动态图共用），调用方大量显式写 120：`article/view.dart:667-668`、`article/widgets/html_render.dart:68-69`、`opus_content.dart:376-377`：
~~~dart
this.fadeOutDuration = const Duration(milliseconds: 120),
this.fadeInDuration = const Duration(milliseconds: 120),
~~~
### 3.6 骨架屏：ShaderMask 斜向扫光，1000ms 一轮
`common/skeleton/skeleton.dart:20-26, 44-63`：
~~~dart
_controller = AnimationController.unbounded(vsync: this)
  ..repeat(min: -0.5, max: 1.5, period: const Duration(milliseconds: 1000))
  ..addListener(_setState);                       // ← 每帧 setState，性能欠债
final colors = [Colors.transparent, color, color, Colors.transparent];  // color = surface.withAlpha(10)
return ShaderMask(blendMode: BlendMode.srcATop, shaderCallback: (Rect bounds) {
  matrix[12] = bounds.width * _controller.value;  // 平移渐变矩阵
  return ui.Gradient.linear(Offset(0, 0.35 * height), Offset(width, 0.95 * height),
    colors, const [0.1, 0.3, 0.5, 0.7], TileMode.clamp, matrix.storage); }, child: child);
~~~
骨架布局本身是纯静态 Container（`common/skeleton/video_card_h.dart:13-73`）。
### 3.7 长按菜单：原生 showMenu + 触觉 + 锚点夹屏
`common/widgets/image_grid/image_grid_view.dart:144-167` —— 弹出动画是 Flutter 内置 PopupMenu（300ms 从锚点缩放展开）：
~~~dart
void _showMenu(BuildContext context, int index, Offset offset) {
  HapticFeedback.mediumImpact();
  showMenu(context: context, position: PageUtils.menuPosition(offset), items: [
    PopupMenuItem(height: 42, onTap: () => ImageUtils.onShareImg(item.url), ...), ...
~~~
文本选择菜单同理用 AdaptiveTextSelectionToolbar.buttonItems（`context_menu/dyn_menu_helper.dart:30-33`）。
### 3.8 涟漪：默认 InkWell，只在 TabBar 关掉
`common/widgets/video_card/video_card_v.dart:92-97`：`Card(child: InkWell(onTap: onPushDetail, onLongPress: onLongPress, onSecondaryTap: ..., borderRadius: const .all(.circular(12)), child: ...))`。
全仓库 splashFactory 出现 31 次但**没有一处自定义 InteractiveInkFeatureFactory**；NoSplash 9 处只用在 TabBar：`fav/note/view.dart:48`、`fav/pgc/view.dart:51`、`search_result/view.dart:106`、`member_contribute/view.dart:64`、`pgc/view.dart:117`、`pgc_review/view.dart:60`、`dynamics_create/view.dart:153`。

## 4. 手势驱动动画
**结论：三套自研手势物理 —— 弹层拖拽、图片查看器下滑关闭、边缘滑动返回。全部"跟手 + 松手二选一"。**
### 4.1 底部弹层 = showModalBottomSheet 壳 + DraggableScrollableSheet(snap)
`utils/page_utils.dart:157-184`：
~~~dart
showModalBottomSheet(context: context, useSafeArea: true, isScrollControlled: true,
  constraints: BoxConstraints(maxWidth: min(640, MediaQuery.shortestSideOf(context))),
  builder: (context) { final maxChildSize = PlatformUtils.isMobile && !MediaQuery.isPortraitOf(context) ? 1.0 : 0.7;
    return DraggableScrollableSheet(minChildSize: 0, maxChildSize: 1, snap: true, expand: false,
      snapSizes: [maxChildSize], initialChildSize: maxChildSize, ...); });
~~~
圆角来自主题：`common/style.dart:14` bottomSheetRadius = vertical(top: 18) → `theme_utils.dart:119-124`。
### 4.2 DynDraggableScrollableSheet：列表在顶部时才拖弹层
`common/widgets/draggable_sheet/dyn.dart:63-80`（使用点：`dynamics_create/view.dart:79`、`dynamics_repost/view.dart:140`、`live_room/widgets/header_control.dart:313`）：
~~~dart
bool _isAtTop = true;
@override bool get listShouldScroll => !_isAtTop || super.listShouldScroll;
@override void applyUserOffset(double delta) { if (_isAtTop && pixels > 0) _isAtTop = false; super.applyUserOffset(delta); }
@override Drag drag(DragStartDetails d, VoidCallback cb) { _isAtTop = pixels == 0; return super.drag(d, cb); }
~~~
### 4.3 图片查看器下滑关闭：三合一变换
`image_viewer/gallery_viewer.dart:222-236`（缩小到 0.25 + 位移 + 背景透明共用一条 val）：
~~~dart
Matrix4 _onTransform(double val) { final scale = val.lerp(1.0, 0.25); final tmp = (1.0 - scale) / 2.0;
  return Matrix4.diagonal3Values(scale, scale, scale)..setTranslationRaw(
    _containerSize.width * (val * dx + tmp), _containerSize.height * (val * dy + tmp), 0); }
~~~
`:260-287`（进度 = 竖向位移占比，过 0.2 关）+ `:169-181`（750ms 回弹、背景黑→透明）：
~~~dart
_animateController.value = _offset.dy.abs() / _containerSize.height;
if (_animateController.value > 0.2) { Get.back(); } else { _animateController.reverse(); }
_animateController = AnimationController(duration: const Duration(milliseconds: 750), vsync: this);
_opacityAnimation = _animateController.drive(ColorTween(begin: Colors.black, end: Colors.transparent));
~~~
### 4.4 双击缩放：300ms easeOut，手动 lerp scale 与 position
`image_viewer/viewer.dart:118-123, 250-252` —— 不能用 Matrix4Tween，否则缩放+平移手感错：
~~~dart
final t = Curves.easeOut.transform(_animationController.value);
_scale = t.lerp(_scaleFrom, _scaleTo);   _position = Offset.lerp(_positionFrom, _positionTo, t)!;
_animationController..duration = const Duration(milliseconds: 300)..forward(from: 0);
~~~
### 4.5 长按三连：200ms 阈值 + 1200ms 环形进度 + 400ms 倒放
`pages/video/introduction/ugc/widgets/triple_mixin.dart:70-117`：
~~~dart
AnimationController get tripleAnimCtr => _tripleAnimCtr ??= AnimationController(vsync: this,
  duration: const Duration(milliseconds: 1200), reverseDuration: const Duration(milliseconds: 400));
static final _duration = PlatformUtils.isMobile
    ? const Duration(milliseconds: 200) : const Duration(milliseconds: 255);
_timer ??= Timer(_duration, () { HapticFeedback.lightImpact();
  tripleAnimCtr.forward().whenComplete(() { tripleAnimCtr.reset(); actionTriple(); }); });
if (tripleAnimCtr.status == .forward) tripleAnimCtr.reverse();
else if (_timer != null && _timer!.tick == 0) { _cancelTimer(); if (isTapUp) actionLikeVideo(); }
~~~
圆弧是纯 RenderObject、只 markNeedsPaint：`common/widgets/custom_arc.dart:88-109`；挂载 `action_item.dart:50-62`。
### 4.6 竖向滑块：75ms 位移 + 500ms 最短交互时间
`common/widgets/flutter/vertical_slider.dart:1245-1257, 1329-1338` —— 气泡至少停留半秒，不会一闪而过：
~~~dart
static const Duration _positionAnimationDuration = Duration(milliseconds: 75);
static const Duration _minimumInteractionTime = Duration(milliseconds: 500);
_state.positionController.animateTo(convertedValue, curve: Curves.easeInOut);
~~~

## 5. 时长 / 缓动常量表
**结论：没有统一动效常量文件。common/style.dart 全文 22 行只有尺寸和圆角（topBarHeight = 52.0、bottomSheetRadius、mdRadius、buttonStyle），零 Duration、零 Curve；414 处 Duration 全靠人肉对齐。真正起作用的曲线只有 2 条 M3 emphasized。**
### 5.1 Duration 统计（全 lib 414 处；动画上下文 62 处）

| 时长 | 次数 | 典型用途 |
|---|---|---|
| **200ms** | 13 | 默认隐式动画、选择遮罩、刷新指示器、播放器控制条 |
| **500ms** | 12 | 导航条指示器、顶/底栏滑出、发布页转场、Tab 高度变化 |
| **300ms** | 9 | HeroDialogRoute、双击缩放、展开折叠、点赞数切换 |
| **150ms** | 7 | 播放器控制条、笔记/收藏子页切换 |
| **120ms** | 5 | 图片淡入淡出（全局统一） |
| **100ms** | 5 | 导航条指示器淡入、FAB 显隐 |
| 50ms / 255ms / 400ms | 3 / 3 / 2 | 极小反馈 / 桌面端长按阈值 / 桌面端转场、三连倒放 |
| 1200ms / 750ms | 1 / 1 | 三连环形进度 / 查看器回弹 |

含非动画 Timer/节流的全量排序：500×38、200×26、300×19、120×17、150×11、400×10、100×9。
**档位 = 100 / 120 / 150 / 200 / 300 / 400 / 500 七档，200 与 500 是主力。**
### 5.2 Curve 统计（全 lib 54 处）

| 曲线 | 次数 | 用途 |
|---|---|---|
| Curves.easeInOut | 21 | 通用位移/缩放默认值 |
| Curves.linear | 10 | 高度动画默认值（animated_height / expandable / animated_multi_height） |
| Curves.easeInOutCubicEmphasized | 5 | **M3 主曲线**：导航条指示器、顶/底栏滑出 |
| Curves.ease | 5 | 淡入淡出、翻页 |
| Curves.fastOutSlowIn | 4 | 滑块、光标闪烁 |
| Curves.decelerate | 4 | 进场 |
| Curves.easeOut | 3 | Hero 淡入、双击缩放 |
| linearToEaseOut / easeIn | 1 / 1 | 弹幕 |

自定义贝塞尔只有 1 处 Cubic(0.2, 0.0, 0.0, 1.0)（= M3 emphasized decelerate），用于滚动后 AppBar 标题淡入 —— `common/widgets/dynamic_sliver_app_bar/dynamic_sliver_app_bar.dart:118-123`：
~~~dart
AnimatedOpacity(opacity: isScrolledUnder ? 1 : 0, duration: const Duration(milliseconds: 500),
  curve: const Cubic(0.2, 0.0, 0.0, 1.0), child: title);
~~~

## 6. 微交互细节
**结论：触觉集中在一个 4 行函数且可全局关；Switch 靠主题加 thumbIcon；加载指示器全局切 M3 新版；反馈主通道是单例刷新的 Toast 而非 SnackBar；卡片不做按压缩放。**
### 6.1 触觉：8 处，6 处走统一入口
`utils/feed_back.dart:4-9`（全文）：`bool enableFeedback = Pref.feedBackEnable; void feedBack() { if (enableFeedback) HapticFeedback.lightImpact(); }`
强度语义：lightImpact = 选中/切 tab/三连（`main/controller.dart:292`、`triple_mixin.dart:95`、`pl_player/controller.dart`）；mediumImpact = 出菜单/进多选（`image_grid_view.dart:145`、`gallery_viewer.dart`）；heavyImpact + vibrate = 超长按（`search_panel/all/widgets/user.dart`）。
### 6.2 Switch：主题级 thumbIcon + 静态缩小
`utils/theme_utils.dart:142-151`：
~~~dart
switchTheme: const SwitchThemeData(padding: .zero, materialTapTargetSize: .shrinkWrap,
  thumbIcon: WidgetStateProperty<Icon?>.fromMap(<WidgetStatesConstraint, Icon?>{
    WidgetState.selected: Icon(Icons.done), WidgetState.any: null })),
~~~
配合**静态**缩小：`setting/widgets/switch_item.dart:94-101` Transform.scale(scale: 0.8, alignment: .centerRight, child: Switch(...))；Checkbox 同理 `checkbox_num_list_tile.dart:173-176`。是"直接画小"，不是"动画放大"。
### 6.3 加载指示器：M3 新版（year2023: false）
`utils/theme_utils.dart:101-108, 126`：`progressIndicatorTheme: ProgressIndicatorThemeData(year2023: false, refreshBackgroundColor: colorScheme.onInverseSurface)`（深浅色都设）+ `sliderTheme: const SliderThemeData(year2023: false)`。
### 6.4 Toast / SnackBar
`main.dart:140` —— 连续 toast 只刷新同一条，不排队堆叠：`SmartDialog.config.toast = SmartConfigToast(displayType: .onlyRefresh);`
全仓库 showToast 483 处；SnackBar 只用于"带 action 按钮"（如 `setting/pages/logs.dart:82`）。自绘 toast 样式 `common/widgets/custom_toast.dart:14-31`：
~~~dart
Container(margin: .only(bottom: MediaQuery.viewPaddingOf(context).bottom + 30),
  padding: const .symmetric(horizontal: 17, vertical: 10),
  decoration: BoxDecoration(color: colorScheme.primaryContainer.withValues(alpha: toastOpacity),
    borderRadius: const .all(.circular(20))),
  child: Text(msg, style: TextStyle(fontSize: 13, color: colorScheme.onPrimaryContainer)));
~~~
### 6.5 卡片/按钮：无按压缩放，靠色块分层
`utils/theme_utils.dart:95-100, 157-161` —— cardTheme 与 filledButtonTheme 的 shadowColor 都是 transparent，elevation 只有 1：`cardTheme: CardThemeData(elevation: 1, margin: EdgeInsets.zero, shadowColor: Colors.transparent, surfaceTintColor: ...)`。
### 6.6 FAB 显隐：100ms，比导航条快 5 倍
`pages/common/fab_mixin.dart:8-22`：
~~~dart
AnimationController(vsync: this, duration: const Duration(milliseconds: 100));
return fabAnimationCtr.drive(Tween<Offset>(begin: Offset.zero, end: const Offset(0.0, 1.0))
  .chain(CurveTween(curve: Curves.easeInOut)));
~~~

## 7. 性能取向
**结论：只有 1 处无限循环（骨架屏，且它是最贵的一处）；隔离靠"在 RenderObject 层声明 isRepaintBoundary"；避免整页重建靠 InheritedWidget 下发 Animation 引用 + 布局阶段插值。**
### 7.1 唯一常驻动画是性能欠债
`common/skeleton/skeleton.dart:34-36` 每帧 setState(() {}) 重建整棵骨架子树 —— **不值得照抄**。
### 7.2 RepaintBoundary：18 处，多数在 RenderObject 层
`common/widgets/custom_arc.dart:108-109`（三连圆弧）、`image_viewer/loading_indicator.dart:133-134`、`marquee.dart:245`（bool get isRepaintBoundary => hasTicker，**只在真跑动画时隔离**）、`image_grid/image_grid_builder.dart:273`（// gif repaint）、`progress_bar/audio_video_progress_bar.dart:692`；显式 widget 版：`plugin/pl_player/view/view.dart:1575`（控制条）、`:2022`（视频画面）。
### 7.3 只重建叶子 / 布局阶段插值
`floating_navigation_bar.dart:352-359` —— 下发 Animation<double> 而非 selectedIndex，updateShouldNotify 只比引用：
~~~dart
bool updateShouldNotify(_NavigationDestinationInfo old) => index != old.index ||
    totalNumberOfDestinations != old.totalNumberOfDestinations ||
    selectedAnimation != old.selectedAnimation || labelBehavior != old.labelBehavior || onTap != old.onTap;
~~~
`:514-516` super(relayout: animation) —— 动画只触发 relayout，不触发 repaint。
### 7.4 常驻动画清单
`common/skeleton/skeleton.dart:24`（无限 repeat，1000ms/轮，**全仓库唯一**）、`marquee.dart`（裸 Ticker，按需隔离）、`flutter/text_field/editable_text.dart:66`（光标闪烁 500ms）、`plugin/pl_player`（播放器时间轴，播放时才 tick）。没有"背景呼吸光/常驻粒子"这类装饰性常驻动画。

## 8. 可迁移到 Compose 的清单
时长一律映射到本项目 `ui/Motion.kt` 三档：Fast=120 / Normal=200 / Slow=320。

**转场**
1. 全局 Zoom 转场（theme_utils.dart:162-166）→ NavHost 默认 enterTransition = fadeIn(tween(Motion.Normal)) + scaleIn(initialScale = 0.92f)，exitTransition = fadeOut + scaleOut(0.92f)；不要 slide。
2. 发布页底部推上来 500ms（publish_route.dart:58-66）→ 该 destination 覆盖 enterTransition = slideInVertically(tween(Motion.Slow)) { it }。
3. Hero 半透明路由（hero_dialog_route.dart:17-45）→ SharedTransitionLayout + Modifier.sharedElement(rememberSharedContentState("img/$url"), animatedVisibilityScope)，外层 fadeIn(tween(Motion.Slow))。
4. Hero 中心裁剪（hero.dart:12-26）→ Modifier.sharedBounds(..., resizeMode = ResizeMode.ScaleToBounds()) + ContentScale.Crop。
5. Hero tag 带作用域（gallery_viewer.dart:527）→ rememberSharedContentState("cover/$id")，key 必须含业务 id。
6. 边缘滑动返回 100px 阈值（common_slide_page.dart:110-135）→ detectHorizontalDragGestures，起手 offsetX < 30.dp 才接；松手 if (progress * width + offsetX >= 100.dp) onBack() else animate(0f, tween(500))。

**底部导航**
7. 胶囊条 64 高 / n×86 宽 / 32 圆角 / 4 内距（floating_navigation_bar.dart:10-18）→ Surface(shape = RoundedCornerShape(50), tonalElevation = 3.dp) + Row(Modifier.height(64.dp)) + 每项 Modifier.weight(1f)。
8. 指示器只缩 X（:379-397）→ Box(Modifier.graphicsLayer { scaleX = sx; scaleY = 1f }.alpha(a).background(color, CircleShape))，sx 用 animateFloatAsState(if (selected) 1f else 0.5f, tween(Motion.Slow, Motion.Standard))，a 用 tween(100)。
9. 真要"药丸滑动"（PiliPlus 没有）→ 单个指示器 Modifier.offset { IntOffset((index * itemWidth).roundToInt(), 0) } + animateIntOffsetAsState(tween(Motion.Slow, Motion.Standard))。
10. 指示器 8%/6% 极淡（:708-709）→ onSurface.copy(alpha = if (isDark) 0.08f else 0.06f)，不要 secondaryContainer。
11. 图标硬切（:205-212）→ Icon(if (selected) sel else unsel)，别包 Crossfade。
12. 连点重播（:618-624）→ updateTransition(selected) + animateFloat(transitionSpec = { tween(Motion.Slow, Motion.Standard) })，连点自动从当前值重跑。

**滚动隐藏**
13. 跟手 offset + clamp(0,52)（common_page.dart:57-63）→ NestedScrollConnection.onPreScroll/onPostScroll 累加 available.y + Modifier.offset { IntOffset(0, offset.roundToInt()) }；不要 AnimatedVisibility（那是二态）。
14. correctBy 补偿（common_page.dart:89）→ onPostScroll(consumed, available) 返回 Offset(0f, -available.y)，否则列表会跳。
15. 惯性不跟手（common_page.dart:72）→ onPreScroll 里 if (source != NestedScrollSource.UserInput) return Offset.Zero。
16. 二态滑出 500ms（main/view.dart:221-230）→ AnimatedVisibility(visible, enter = slideInVertically(tween(Motion.Slow, Motion.Standard)) { it }, exit = slideOutVertically(...) { it })。
17. 顶栏用塌陷高度而非位移（home/view.dart:110-117）→ Modifier.height((52.dp - offset).coerceAtLeast(0.dp)) + Modifier.clipToBounds()。
18. 滚动后 AppBar 标题淡入 500ms Cubic(0.2,0,0,1)（dynamic_sliver_app_bar.dart:118-123）→ AnimatedVisibility(scrollState.canScrollBackward, enter = fadeIn(tween(Motion.Slow, Motion.Standard)))。
19. FAB 100ms（fab_mixin.dart:8-22）→ AnimatedVisibility + slideInVertically(tween(Motion.Fast))，比导航条快一档。

**列表与内容**
20. 列表不加逐项入场（全仓库无 staggered）→ LazyColumn 直出；只有"插入即提示"用 Modifier.animateItem(fadeInSpec = tween(Motion.Normal), placementSpec = spring())。
21. 图片淡入 120ms（network_img_layer.dart:17-18）→ Coil crossfade(Motion.Fast)。
22. 展开/收起 300ms 线性（expandable.dart:18-28）→ AnimatedContent(targetState, transitionSpec = { (fadeIn(tween(Motion.Slow)) + expandVertically(tween(Motion.Slow, easing = LinearEasing))) togetherWith (fadeOut() + shrinkVertically()) })；高度必须线性。
23. 纯高度变化（animated_height.dart:81-90）→ Modifier.animateContentSize(tween(Motion.Slow, easing = LinearEasing)) 或 AnimatedVisibility(expandVertically/shrinkVertically)（后者收起后本来就不测量子项）。
24. 数字变化缩放切换（action_item.dart:102-109）→ AnimatedContent(targetState = count, transitionSpec = { (scaleIn(tween(Motion.Slow)) + fadeIn()) togetherWith (scaleOut() + fadeOut()) })。
25. 骨架扫光 1000ms（skeleton.dart:20-26）→ **改写**：rememberInfiniteTransition().animateFloat(0f, 1f, infiniteRepeatable(tween(1000, LinearEasing))) + Modifier.drawWithContent { drawContent(); drawRect(brush = Brush.linearGradient(c, start = Offset(x, 0f), end = Offset(x + w, h))) }；不要照抄 setState 每帧重建。
26. 选择遮罩双速（select_mask.dart:9-21）→ Modifier.alpha(animateFloatAsState(if (checked) 1f else 0f, tween(Motion.Normal))) 外套 Modifier.scale(animateFloatAsState(..., tween(250)))，两档时长不同。

**手势**
27. 弹层壳 + DraggableScrollableSheet(snap, 0.7)（page_utils.dart:157-184）→ ModalBottomSheet(sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)) + 内容 Modifier.fillMaxHeight(0.7f)；两态 = PartiallyExpanded/Expanded。
28. 列表顶部才拖弹层（draggable_sheet/dyn.dart:63-80）→ 弹层内 LazyColumn 用 Modifier.nestedScroll(connection)，onPreScroll 里 if (firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset == 0 && available.y > 0) Offset.Zero else available。
29. 下滑关闭（gallery_viewer.dart:222-287）→ detectVerticalDragGestures 累加 dy，progress = (dy / height).coerceIn(0f, 1f)，Modifier.graphicsLayer { scaleX = 1f - 0.75f * progress; scaleY = ...; translationX = dx * progress; translationY = dy }，背景 Color.Black.copy(alpha = 1f - progress)；松手 if (progress > 0.2f) onDismiss() else animate(0f, tween(750, LinearEasing))。
30. 双击缩放 300ms easeOut，scale/position 分开插值（viewer.dart:118-123）→ Animatable(1f) 与 Animatable(Offset.Zero, Offset.VectorConverter) 各自 animateTo，Modifier.graphicsLayer { scaleX = s; translationX = p.x }；不要用 graphicsLayer 的 transformOrigin 代替平移。
31. 长按蓄力 200ms + 1200ms 环形 + 400ms 倒放（triple_mixin.dart:70-117）→ detectTapGestures(onPress = { val job = launch { delay(200); onTrigger() }; tryAwaitRelease(); job.cancel() }) + CircularProgressIndicator(progress = { p })，p 用 animateFloatAsState(if (holding) 1f else 0f, tween(1200, LinearEasing))。

**微交互**
32. 触觉集中入口 + 可关（feed_back.dart:4-9）→ 在 Motion.kt 旁加 object Haptics，内部 LocalView.current.performHapticFeedback(...)；Compose 无 LightImpact 枚举，用 HapticFeedbackType.TextHandleMove（轻）/ LongPress（重）两档近似。
33. 切 tab 震一下（main/controller.dart:292）→ NavigationBarItem(onClick = { Haptics.light(); ... })。
34. Switch 拇指打勾（theme_utils.dart:142-151）→ Switch(thumbContent = if (checked) {{ Icon(Icons.Done, null, Modifier.size(SwitchDefaults.IconSize)) }} else null)；Compose 无全局 thumbIcon，封装 AppSwitch 统一给。
35. Switch/Checkbox 缩小占位（switch_item.dart:94-101）→ Modifier.scale(0.8f)（**静态**，不要 animateFloatAsState）。
36. M3 新进度指示器（theme_utils.dart:101-108）→ Compose 无 year2023 开关，用 CircularWavyProgressIndicator / LinearWavyProgressIndicator（material3 1.4+）。
37. Toast 单例刷新（main.dart:140）→ 单个 SnackbarHostState + suspend fun toast(msg) { currentSnackbarData?.dismiss(); showSnackbar(msg, duration = Short) }；或自绘 primaryContainer + 20dp 圆角 + Motion.Normal 淡入。
38. 卡片无阴影（theme_utils.dart:95-100）→ Card(elevation = 0.dp, colors = CardDefaults.cardColors(containerColor = colorScheme.surfaceContainerLow))，按压缩放**不要加**，保留 ripple。
39. TabBar 关涟漪（fav/note/view.dart:48 等 9 处）→ Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null)。
40. 长按菜单前震 + 锚点夹屏（image_grid_view.dart:144-149）→ DropdownMenu(offset = DpOffset(x, y)) 前 Haptics.medium()，x 用 PopupPositionProvider 夹到 [0, screenWidth - menuWidth]。

**性能**
41. isRepaintBoundary => true（custom_arc.dart:109 等）→ Modifier.graphicsLayer { }（有 layer 才独立绘制层）或 Modifier.drawWithCache 缓存 Brush/Path。
42. 只在动画运行时隔离（marquee.dart:245）→ Modifier.graphicsLayer { } 仅在 isAnimating 时加。
43. 只重建叶子（floating_navigation_bar.dart:352-359）→ 用 lambda 版 graphicsLayer { } / offset { }（deferred read），不要在 composable 里读 State 再传值。
44. 布局阶段插值（:514-516）→ 优先 Modifier.offset { IntOffset(...) }（placement）而非 Modifier.offset(x.dp, y.dp)（composition）。
45. 收起不 layout（animated_height.dart:81-90）→ AnimatedVisibility + animateContentSize 组合天然满足；不要自己算 Modifier.height(animatedHeight)。
46. 全仓库只 1 处无限循环 → 本项目也只在骨架屏用 rememberInfiniteTransition，不在背景/装饰加常驻动画。
47. 光标闪烁 500ms（editable_text.dart:66）→ 用 BasicTextField(cursorBrush = SolidColor(color)) 内置行为，别自己写。

## 9. 最值得直接抄的三条
1. **指示器不滑动**：每项各自 scaleX 0.5→1 + 100ms 淡入，颜色只用 8% onSurface。
2. **滚动隐藏两套并存**：跟手 offset 必须配 correctBy 补偿（否则列表跳），二态 AnimatedSlide 用 500ms emphasized；两者都只在 dragDetails != null 时跟手。
3. **时长 7 档、曲线 2 条**：easeInOutCubicEmphasized（导航/顶底栏）+ Cubic(0.2,0,0,1)（滚动后标题），其余是 Flutter 默认值。本项目沿用 Motion.kt 三档即可，但需补 500ms 档（导航条/顶底栏）与 Fast=120（图片淡入）。

package com.gaokao.score.app.ui

import android.provider.Settings
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

/**
 * 全局动效参数。
 *
 * 为什么集中放在一处：动效好不好看，一半取决于"时长一致、缓动一致"。
 * 各处写死 tween(300) 这类魔法数字，最后一定有的地方拖沓、有的地方生硬。
 *
 * 优先用 [spatial] / [effects] 拿规范里的动画：M3 Expressive 把动效分成两类——
 * - spatial（位移、缩放、尺寸变化）：弹簧，允许轻微过冲，负责"东西从哪来、到哪去"；
 * - effects（颜色、透明度、亮度）：短 tween，不许过冲，负责"状态变了"。
 * 这两类各三档（fast/default/slow），由 MaterialTheme.motionScheme 提供，
 * 是 Google 调好的参数，比自己写 cubic-bezier 更稳。
 *
 * 下面保留的 tween 时长与弹簧是兜底：SizeTransform、animateScrollBy 这类
 * 需要具体毫秒数或特定手感的场景仍然用它们。
 */
public object Motion {
    // ---------- 时长档（tween 兜底用） ----------
    // 档位与 PiliPlus 的实际分布对齐：100/120/150/200/300/400/500 七档里，
    // 真正需要的是 120（小反馈）/200（默认）/320（看得清）/500（导航条、顶底栏）。

    /** 小范围反馈：淡出、颜色切换。 */
    public const val Fast: Int = 120

    /** 默认：页面切换、卡片进出。 */
    public const val Normal: Int = 200

    /** 需要"看清楚"的变化：进度条、总分滚动、折线绘制。 */
    public const val Slow: Int = 320

    /** 大面积移动（导航条滑出、整屏推入）：M3 里这一档是 500ms。 */
    public const val Slower: Int = 500

    // ---------- 缓动（tween 兜底用） ----------

    /** 减速曲线：起步快、收尾稳，适合"进入"类动画（= M3 emphasized-decelerate）。 */
    public val Decelerate: Easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

    /** 标准曲线：M3 的 emphasized 曲线，适合位移（0.2, 0, 0, 1）。 */
    public val Standard: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** 加速曲线：适合"退出"类动画，收尾快，让人感觉不拖。 */
    public val Accelerate: Easing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    // ---------- 弹簧参数 ----------
    // 录入页的卡片换页、滚轮跟随、点栏展开都是"跟手 + 停稳"的动画，tween 做不出质感，
    // 统一用 spring。damping 越小越弹，stiffness 越大回得越快；这里的四组是按
    // "看得见回弹但不腻"调的初值，手感不对改这里，别在页面里写 spring(0.7f, 300f)。

    /** 卡片停页：松手后轻微回弹到正中，交代"到位了"。 */
    public val PageSettle: SpringSpec<Float> = spring(dampingRatio = 0.82f, stiffness = 520f)

    /** 滚轮被另一个滚轮带动时的追赶：稍软，能看出来"数字自己在滑"。 */
    public val WheelChase: SpringSpec<Float> = spring(dampingRatio = 0.9f, stiffness = 380f)

    /** 点栏长按展开 / 松手收缩。 */
    public val ScrubExpand: SpringSpec<Float> = spring(dampingRatio = 0.78f, stiffness = 420f)

    /** 单个点被选中时的弹跳：阻尼低一点，才有一点点"咔"的手感。 */
    public val DotPop: SpringSpec<Float> = spring(dampingRatio = 0.55f, stiffness = 700f)

    /** 顶部整块收起/展开的错峰：点栏先走、头部晚这么多；展开反过来（头部先出）。 */
    public const val CollapseStagger: Int = 90

    /** 抖动提醒（缺卡）的幅度与单次时长。 */
    public const val ShakeAmplitude: Float = 10f
    public const val ShakeStep: Int = 60

    /**
     * 按系统设置缩放时长。
     *
     * Android 的"移除动画"（ANIMATOR_DURATION_SCALE=0）对 Compose 动画不生效，
     * 如果不自己处理，关掉动画的用户依然会看到满屏位移。scale<=0 时直接返回 0，
     * tween(0) 会立刻结束，等价于"瞬切"。
     */
    public fun scaled(baseMs: Int, scale: Float): Int = if (scale <= 0f) 0 else baseMs
}

/** 动效的三档快慢，对应 MotionScheme 的 fast/default/slow。 */
public enum class MotionTier { Fast, Default, Slow }

/** 动效的两类：位移类（弹簧、可过冲）与状态类（短 tween、不过冲）。 */
public enum class MotionKind { Spatial, Effects }

/** 当前系统的动画缩放（1 = 正常，0 = 用户关闭了动画）。由 GaokaoTheme 提供。 */
public val LocalMotionScale = staticCompositionLocalOf<Float> { 1f }

/** 读一次系统动画缩放；不需要每帧读，进程内不变。 */
@Composable
internal fun rememberSystemMotionScale(): Float {
    val context = LocalContext.current
    return remember(context) {
        val value = runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
        }.getOrDefault(1f)
        if (value <= 0f) 0f else 1f
    }
}

/** 按当前系统设置缩放一段时长（在 @Composable 里用）。 */
@Composable
public fun motionDuration(baseMs: Int): Int = Motion.scaled(baseMs, LocalMotionScale.current)

/**
 * 取一条 M3 Expressive 动画规范。
 *
 * 用法：animateFloatAsState(target, animationSpec = spatial<Float>())。
 * 关掉系统动画时返回 snap，直接瞬变。
 */
@Composable
public fun <T> motionSpec(
    kind: MotionKind,
    tier: MotionTier = MotionTier.Default,
): FiniteAnimationSpec<T> {
    if (LocalMotionScale.current <= 0f) return snap()
    val scheme = MaterialTheme.motionScheme
    return when (kind) {
        MotionKind.Spatial -> when (tier) {
            MotionTier.Fast -> scheme.fastSpatialSpec()
            MotionTier.Default -> scheme.defaultSpatialSpec()
            MotionTier.Slow -> scheme.slowSpatialSpec()
        }
        MotionKind.Effects -> when (tier) {
            MotionTier.Fast -> scheme.fastEffectsSpec()
            MotionTier.Default -> scheme.defaultEffectsSpec()
            MotionTier.Slow -> scheme.slowEffectsSpec()
        }
    }
}

/** 位移类动画（弹簧）：位置、缩放、尺寸。 */
@Composable
public fun <T> spatial(tier: MotionTier = MotionTier.Default): FiniteAnimationSpec<T> =
    motionSpec(MotionKind.Spatial, tier)

/** 状态类动画（短 tween）：颜色、透明度。 */
@Composable
public fun <T> effects(tier: MotionTier = MotionTier.Default): FiniteAnimationSpec<T> =
    motionSpec(MotionKind.Effects, tier)

/**
 * 按系统"移除动画"设置挑弹簧：关掉动画的用户直接瞬变，不给他看位移。
 * 用法：val spec = motionSpring(Motion.PageSettle)。
 */
@Composable
public fun <T> motionSpring(spec: SpringSpec<T>): AnimationSpec<T> =
    if (LocalMotionScale.current <= 0f) snap() else spec

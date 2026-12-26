package com.gaokao.score.app.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

/**
 * 全局动效参数的唯一来源。
 *
 * 规则（AGENTS.md 第 6 条）：
 * - 位移 / 尺寸 / 缩放优先用 [spatial]（弹簧，允许过冲）；
 * - 颜色 / 透明度优先用 [effects]（短 tween，不过冲）；
 * - 只有必须给具体时长或位移方向的 API（`SizeTransform`、`expandVertically` / `shrinkVertically` 的像素展开、
 *   `slideInVertically`、错峰延迟 `delayMillis`、`Animatable` 生长动画）才用 [Motion.tween] / [motionTween]，
 *   毫秒数只从 [Motion.Fast]/[Motion.Normal]/[Motion.Slow]/[Motion.Slower] 里取，页面不写魔法毫秒。
 */
public object Motion {
    public const val Fast: Int = 120
    public const val Normal: Int = 200
    public const val Slow: Int = 320
    public const val Slower: Int = 500

    public val Decelerate: Easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    public val Standard: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    public val Accelerate: Easing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    /** 卡片停页弹簧。 */
    public val PageSettle: SpringSpec<Float> = spring(dampingRatio = 0.82f, stiffness = 520f)
    /** 滚轮被另一滚轮带动时的追赶弹簧。 */
    public val WheelChase: SpringSpec<Float> = spring(dampingRatio = 0.9f, stiffness = 380f)
    /** 点栏长按展开 / 松手收缩弹簧。 */
    public val ScrubExpand: SpringSpec<Float> = spring(dampingRatio = 0.78f, stiffness = 420f)
    /** 单个点选中弹跳弹簧。 */
    public val DotPop: SpringSpec<Float> = spring(dampingRatio = 0.55f, stiffness = 700f)

    /** 顶部整块收起/展开的错峰毫秒。 */
    public const val CollapseStagger: Int = 90
    /** 缺卡抖动提醒：总周期与幅度。 */
    public const val ShakeAmplitude: Float = 10f
    public const val ShakeStep: Int = 60

    public fun scaled(baseMs: Int, scale: Float): Int =
        if (scale <= 0f) 0 else (baseMs * scale).toInt().coerceAtLeast(0)

    /** 非 Composable 场景不通用；Composable 中请优先用 [motionTween]。 */
    public fun <T> tweenSpec(
        baseMs: Int,
        easing: Easing = Standard,
        delayMillis: Int = 0,
        scale: Float = 1f,
    ): FiniteAnimationSpec<T> = tween(
        durationMillis = scaled(baseMs, scale),
        delayMillis = if (scale <= 0f) 0 else scaled(delayMillis, scale),
        easing = easing,
    )
}

public enum class MotionTier { Fast, Default, Slow }

public enum class MotionKind { Spatial, Effects }

/** 当前系统的动画缩放（1 = 正常，0 = 用户关闭了动画）。由 GaokaoTheme 提供。 */
public val LocalMotionScale = staticCompositionLocalOf<Float> { 1f }

/**
 * 实时读取系统“动画时长缩放”（`ValueAnimator.areAnimatorsEnabled()`，API 26+）。
 * 以前只 `remember(context)` 读一次 `Settings.Global`，用户在系统设置里开关“移除动画”后必须杀进程才生效。
 * 这里在每次回到前台（ON_RESUME）时重新读取，跟随系统即时变化。
 */
@Composable
internal fun rememberSystemMotionScale(): Float {
    var scale by remember { mutableFloatStateOf(readSystemMotionScale()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        scale = readSystemMotionScale()
    }
    return scale
}

private fun readSystemMotionScale(): Float = runCatching {
    if (ValueAnimator.areAnimatorsEnabled()) 1f else 0f
}.getOrDefault(1f)

@Composable
public fun motionDuration(baseMs: Int): Int = Motion.scaled(baseMs, LocalMotionScale.current)

/** 需要具体毫秒/延迟/位移方向的 tween 规范统一入口（自带 LocalMotionScale 归零与 Fast/Default 曲线）。 */
@Composable
public fun <T> motionTween(
    baseMs: Int,
    easing: Easing = Motion.Standard,
    delayMs: Int = 0,
): FiniteAnimationSpec<T> = Motion.tweenSpec(baseMs, easing, delayMs, LocalMotionScale.current)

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

/** 按系统"移除动画"设置挑弹簧：关掉动画的用户直接瞬变。 */
@Composable
public fun <T> motionSpring(spec: SpringSpec<T>): AnimationSpec<T> =
    if (LocalMotionScale.current <= 0f) snap() else spec

package com.gaokao.score.app.ui

import android.provider.Settings
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

/**
 * 全局动效参数。
 *
 * 为什么集中放在一处：动效好不好看，一半取决于"时长一致、缓动一致"。
 * 各处写死 tween(300) 这类魔法数字，最后一定是有的地方拖沓、有的地方生硬。
 * 这里只保留三档时长（Fast/Normal/Slow），页面切换、进度条、数字滚动都从这里取。
 */
public object Motion {
    /** 小范围反馈：淡出、颜色切换。 */
    public const val Fast: Int = 120

    /** 默认：页面切换、卡片进出。 */
    public const val Normal: Int = 200

    /** 需要"看清楚"的变化：进度条、总分滚动。 */
    public const val Slow: Int = 320

    /** 减速曲线：起步快、收尾稳，适合"进入"类动画。 */
    public val Decelerate: Easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

    /** 标准曲线：Material 的 emphasized-decelerate 近似，适合位移。 */
    public val Standard: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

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

/** 当前系统的动画缩放（1 = 正常，0 = 用户关闭了动画）。 */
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
 * 按系统"移除动画"设置挑弹簧：关掉动画的用户直接瞬变，不给他看位移。
 * 用法：`val spec = motionSpring(Motion.PageSettle)`。
 */
@Composable
public fun <T> motionSpring(spec: SpringSpec<T>): AnimationSpec<T> =
    if (LocalMotionScale.current <= 0f) snap() else spec

package com.gaokao.score.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp

/**
 * 排版：M3 的角色阶梯 + 两处针对"分数"的调整。
 *
 * 1. **等宽数字（tnum）**：总分/差距是用 animateIntAsState 一帧帧滚上去的，
 *    默认比例数字每一帧宽度都不同，数字串会左右抖。tnum 让每个数字占同样宽度，
 *    滚动时只有数字在变、版式不动。CJK 不受影响，所以给全部角色都开。
 * 2. **labelSmall 11sp → 12sp**：M3 的 11sp 是按拉丁字母定的，中文在这个字号下
 *    笔画会糊（"卷面/赋分"这种小标签）。12sp 是中文的最小可读档。
 */
private fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

private val Base = Typography()

public val GaokaoTypography: Typography = Typography(
    displayLarge = Base.displayLarge.tabular(),
    displayMedium = Base.displayMedium.tabular(),
    displaySmall = Base.displaySmall.tabular(),
    headlineLarge = Base.headlineLarge.tabular(),
    headlineMedium = Base.headlineMedium.tabular(),
    headlineSmall = Base.headlineSmall.tabular(),
    titleLarge = Base.titleLarge.tabular(),
    titleMedium = Base.titleMedium.tabular(),
    titleSmall = Base.titleSmall.tabular(),
    bodyLarge = Base.bodyLarge.tabular(),
    bodyMedium = Base.bodyMedium.tabular(),
    bodySmall = Base.bodySmall.tabular(),
    labelLarge = Base.labelLarge.tabular(),
    labelMedium = Base.labelMedium.tabular(),
    labelSmall = Base.labelSmall.tabular().copy(fontSize = 12.sp, lineHeight = 16.sp),
)

package com.gaokao.score.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 形状阶梯。**页面里不要再写 RoundedCornerShape(12.dp)**——那会让"卡片圆角"
 * 这件事散落在十几个文件里，改一次要 grep 一遍。
 *
 * 取值参考 M3 规范与 PiliPlus 的实际分布（内容卡 12 最多、小标签 4~6、面板 20、
 * 大卡片 28、胶囊取高度一半）：卡片 12 / 大卡片 28 / 小标签 8 / 面板 20。
 */
public val GaokaoShapes: Shapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** 间距：页面外边距 / 卡片内边距 / 卡片之间 / 分区之间。 */
public object Spacing {
    /** 页面左右上下边距。 */
    public val Page: Dp = 16.dp

    /** 卡片内边距。 */
    public val CardInner: Dp = 16.dp

    /** 卡片之间。 */
    public val BetweenCards: Dp = 12.dp

    /** 两个"区块"之间（比卡片间距大一档）。 */
    public val BetweenSections: Dp = 24.dp
}

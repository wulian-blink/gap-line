package com.gaokao.score.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gaokao.score.app.ui.MotionTier
import com.gaokao.score.app.ui.effects
import com.gaokao.score.app.ui.spatial
import com.gaokao.score.app.ui.theme.LocalGapPalette
import com.gaokao.score.app.ui.theme.gapColor
import com.gaokao.score.core.Direction
import com.gaokao.score.core.Level
import com.gaokao.score.core.SubjectComparison
import kotlin.math.abs

/** 比例条高度。比总分进度条细一档，六科排下来才不会抢层级。 */
private val GapBarHeight = 8.dp

/** 科目名列宽。六行必须上下对齐，所以写死，不跟着字数走。 */
private val SubjectLabelWidth = 52.dp

/** 行与行之间的呼吸。 */
private val RowVerticalPadding = 6.dp

/** 一行里“文字”与“比例条”的间距。 */
private val RowInnerGap = 6.dp

/** 差值胶囊的内边距。 */
private val PillPaddingH = 8.dp
private val PillPaddingV = 2.dp

/** 六科共用的半幅刻度：最大缺口向上取整到 5%（最小 5%）。 */
public fun gapScalePercent(items: List<SubjectComparison>): Int {
    val maxPercent = items.filter { it.hasTarget && it.delta != null }.maxOfOrNull { item ->
        abs(item.delta ?: 0) * 100 / item.subject.fullScore
    } ?: 0
    return ((maxPercent + 4) / 5 * 5).coerceAtLeast(5)
}

/**
 * 单科一行：科目名 + 实际/目标 + 差距胶囊，下面一条双向差距条。
 *
 * 条的中心是目标分：左边红（低于目标）、右边绿（高于目标），长度 = |实际-目标| 占满分的比例。
 * 六科共用 [scalePercent] 半幅刻度，所以物理 21% 的条明显比英语 2% 长，一眼看出先补谁。
 * 没有目标（化/地原始分口径）时不画条，只给分数。
 */
@Composable
public fun SubjectGapRow(
    item: SubjectComparison,
    modifier: Modifier = Modifier,
    scalePercent: Int? = null,
    showLabel: Boolean = true,
    newerQuiz: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val target = item.target
    val targetColor = if (item.hasTarget) {
        gapColor(item.direction, item.level)
    } else {
        MaterialTheme.colorScheme.outline
    }
    val color by animateColorAsState(
        targetValue = targetColor,
        animationSpec = effects<Color>(MotionTier.Fast),
        label = "gapColor",
    )
    val halfScale = (scalePercent ?: gapScalePercent(listOf(item))).coerceAtLeast(1)
    val deltaValue = item.delta
    val fracTarget = if (target != null && deltaValue != null) {
        (abs(deltaValue).toFloat() / item.subject.fullScore / (halfScale / 100f)).coerceIn(0f, 1f)
    } else {
        0f
    }
    val frac by animateFloatAsState(
        targetValue = fracTarget,
        animationSpec = spatial<Float>(),
        label = "gapFraction",
    )
    val palette = LocalGapPalette.current

    val clickableModifier = if (onClick != null) {
        Modifier.clickable(
            onClickLabel = "查看${item.subject.label}",
            role = Role.Button,
            onClick = onClick,
        )
    } else {
        Modifier
    }

    Column(
        modifier = modifier
            .then(clickableModifier)
            .fillMaxWidth()
            .padding(vertical = RowVerticalPadding),
        verticalArrangement = Arrangement.spacedBy(RowInnerGap),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (showLabel) {
                Row(
                    modifier = Modifier.width(SubjectLabelWidth),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = item.subject.label,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    if (newerQuiz) {
                        Box(
                            modifier = Modifier
                                .padding(start = 4.dp)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                }
            }
            Text(
                text = "${item.actual} / ${target ?: "—"}",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .clip(MaterialTheme.shapes.small)
                    .background(
                        color.copy(alpha = if (item.level == Level.NONE) 0.15f else 0.22f),
                    )
                    .padding(horizontal = PillPaddingH, vertical = PillPaddingV),
            ) {
                Text(
                    text = formatDelta(item.delta),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = color,
                )
            }
        }

        if (item.hasTarget && target != null) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(GapBarHeight)
                    // 条是装饰：整行的文字已经把实际/目标/差值说清楚了，
                    // 不让 TalkBack 再读一个没有数值的 canvas。
                    .clearAndSetSemantics { },
            ) {
                val w = size.width
                val h = size.height
                val center = w / 2f
                val half = w / 2f
                val radius = CornerRadius(h / 2f, h / 2f)

                // 底轨：左红右绿的极淡渐变，提示方向，不抢填充段。
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            palette.gapLight.copy(alpha = 0.10f),
                            palette.neutral.copy(alpha = 0.06f),
                            palette.exceedLight.copy(alpha = 0.10f),
                        ),
                        startX = 0f,
                        endX = w,
                    ),
                    size = Size(w, h),
                    cornerRadius = radius,
                )

                // 中心刻度 = 目标分。
                drawLine(
                    color = palette.neutral.copy(alpha = 0.75f),
                    start = Offset(center, 0f),
                    end = Offset(center, h),
                    strokeWidth = 1.dp.toPx(),
                )

                val delta = item.delta ?: 0
                if (delta != 0 && frac > 0f) {
                    val length = half * frac
                    if (delta > 0) {
                        // 低于目标：从中心向左画红条，越靠左越深。
                        drawRoundRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(color, color.copy(alpha = 0.55f)),
                                startX = center - length,
                                endX = center,
                            ),
                            topLeft = Offset(center - length, 0f),
                            size = Size(length, h),
                            cornerRadius = radius,
                        )
                    } else {
                        // 高于目标：从中心向右画绿条，越靠右越深。
                        drawRoundRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(color.copy(alpha = 0.55f), color),
                                startX = center,
                                endX = center + length,
                            ),
                            topLeft = Offset(center, 0f),
                            size = Size(length, h),
                            cornerRadius = radius,
                        )
                    }
                }
            }
        }
    }
}

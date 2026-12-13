package com.gaokao.score.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gaokao.score.app.ui.MotionTier
import com.gaokao.score.app.ui.effects
import com.gaokao.score.app.ui.spatial
import com.gaokao.score.app.ui.theme.gapColor
import com.gaokao.score.core.Level
import com.gaokao.score.core.SubjectComparison

/**
 * 比例条高度。取 6dp：比总分进度条（8dp）细一档，
 * 六科排下来才不会和"总分走到哪了"抢同一个视觉层级。
 */
private val GapBarHeight = 6.dp

/** 科目名列宽。六行必须上下对齐，所以写死，不跟着字数走。 */
private val SubjectLabelWidth = 52.dp

/** 行与行之间的呼吸。这个值决定六科能不能"一条一条读下来"。 */
private val RowVerticalPadding = 6.dp

/** 一行里"文字"与"比例条"的间距。 */
private val RowInnerGap = 6.dp

/** 差值胶囊的内边距：横竖都比卡片内边距小一号，胶囊才不会显得空。 */
private val PillPaddingH = 8.dp
private val PillPaddingV = 2.dp

/**
 * 单科一行：科目名 + 实际/目标 + 差距胶囊，下面一条比例条。
 *
 * 为什么加比例条：光看"数学 120/135 还差 15"要在脑子里做除法，
 * 有了条就能一眼看出"这一科补到几分才算到位"，六科之间也能横向比谁欠得多。
 * 条长按 实际/目标 算（到线即满格），颜色仍由 gapColor 的色阶决定，
 * 所以"差得多"和"差得少"不只是长度不同，深浅也不同。
 */
@Composable
public fun SubjectGapRow(
    item: SubjectComparison,
    modifier: Modifier = Modifier,
) {
    val target = item.target
    val targetColor = if (item.hasTarget) {
        gapColor(item.direction, item.level)
    } else {
        MaterialTheme.colorScheme.outline
    }
    // 颜色缓过去而不是硬切：分数涨一点，色块从深红褪到浅红，用户能看出"在变好"。
    val color by animateColorAsState(
        targetValue = targetColor,
        animationSpec = effects<Color>(MotionTier.Fast),
        label = "gapColor",
    )
    // 填充比例 = min(实际/目标, 1)。用弹簧而不是 tween：这是"条长了多少"的位移类变化，
    // 允许一点点过冲，比匀速推进更像"在追上来"。
    val ratioTarget = if (target != null && target > 0) {
        (item.actual.toFloat() / target.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val ratio by animateFloatAsState(
        targetValue = ratioTarget,
        animationSpec = spatial<Float>(),
        label = "gapRatio",
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = RowVerticalPadding),
        verticalArrangement = Arrangement.spacedBy(RowInnerGap),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = item.subject.label,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.width(SubjectLabelWidth),
            )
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
                        color.copy(
                            alpha = if (item.level == Level.NONE) 0.15f else 0.22f,
                        ),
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

        // 没有目标线（化/地原始分口径）时画不出比例：只给分数，别摆一条永远空着的条。
        if (item.hasTarget) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(GapBarHeight)
                    .clip(CircleShape)
                    // 底轨用 surfaceContainerHighest：比卡片底深一档，空的部分也看得见"还差多少"。
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(ratio)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(color),
                )
            }
        }
    }
}

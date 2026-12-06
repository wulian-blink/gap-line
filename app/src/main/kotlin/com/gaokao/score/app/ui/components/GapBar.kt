package com.gaokao.score.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gaokao.score.app.ui.Motion
import com.gaokao.score.app.ui.motionDuration
import com.gaokao.score.core.SubjectComparison

/** 单科一行：科目名 + 实际/目标 + 差距（按色阶着色）。 */
@Composable
public fun SubjectGapRow(
    item: SubjectComparison,
    dark: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val targetColor = if (item.hasTarget) {
        gapColor(item.direction, item.level, dark)
    } else {
        MaterialTheme.colorScheme.outline
    }
    // 颜色缓过去而不是硬切：分数涨一点，色块从深红褪到浅红，用户能看出"在变好"。
    val color by animateColorAsState(
        targetValue = targetColor,
        animationSpec = tween(motionDuration(Motion.Fast)),
        label = "gapColor",
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = item.subject.label,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.width(52.dp),
        )
        Text(
            text = "${item.actual} / ${item.target ?: "—"}",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(color.copy(alpha = if (item.level == com.gaokao.score.core.Level.NONE) 0.15f else 0.22f))
                .padding(horizontal = 8.dp, vertical = 2.dp),
        ) {
            Text(
                text = formatDelta(item.delta),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = color,
            )
        }
    }
}

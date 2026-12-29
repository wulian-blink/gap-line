package com.gaokao.score.app.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role

/**
 * 卡片内整行/整块点击：涟漪与按压高亮按主题圆角裁剪。
 *
 * 为什么不直接用 `Modifier.clickable`：它只按节点矩形边界画状态层，不跟随任何圆角。
 * 行位于 Card 的 padding 之内，Card 的 `clip(shape)` 裁不到它，按下去就是一块直角灰块
 * （首页「分科差距」、趋势页「目标差构成 / 六科统计」都踩过）。
 * 卡片内的行级点击统一走这里：先 `clip` 再 `clickable`，涟漪就被裁成圆角。
 */
@Composable
public fun Modifier.clickableRow(
    onClick: () -> Unit,
    onClickLabel: String? = null,
    shape: Shape = MaterialTheme.shapes.small,
    role: Role = Role.Button,
): Modifier = this
    .clip(shape)
    .clickable(onClickLabel = onClickLabel, role = role, onClick = onClick)

/** 同 [clickableRow]，额外支持长按（多选）。整张卡片的点击区传 `shape = MaterialTheme.shapes.medium`。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
public fun Modifier.combinedClickableRow(
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    onLongClickLabel: String? = null,
    shape: Shape = MaterialTheme.shapes.small,
    role: Role = Role.Button,
): Modifier = this
    .clip(shape)
    .combinedClickable(
        onClick = onClick,
        onLongClick = onLongClick,
        onClickLabel = onClickLabel,
        onLongClickLabel = onLongClickLabel,
        role = role,
    )

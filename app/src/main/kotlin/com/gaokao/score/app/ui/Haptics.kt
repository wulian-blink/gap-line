package com.gaokao.score.app.ui

import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType

/**
 * 触觉反馈的语义层。
 *
 * 为什么要有这一层：Compose 只给 HapticFeedbackType 枚举，每个页面对"轻/中/确认"
 * 的理解不一样，直接散着调就会出现"切页签震、滚轮震、长按也震"的噪音。
 * 这里按意图分成四档，页面只表达意图，不用记枚举名：
 *
 * - [tap]：切换页签、选中一个点 —— 最轻；
 * - [tick]：滚轮过档 —— 连续反馈，必须轻（重了会变成嗡嗡声）；
 * - [confirm]：保存成功、确定；
 * - [reject]：越界、校验失败。
 *
 * 写成 HapticFeedback 的扩展函数而不是 @Composable 包装：这样在 onClick 这类
 * 非组合上下文里也能调（LocalHapticFeedback.current 取一次存下来即可）。
 * 全部走系统枚举，自动尊重用户的"触感反馈"系统开关。
 */
public fun HapticFeedback.tap() {
    performHapticFeedback(HapticFeedbackType.ContextClick)
}

public fun HapticFeedback.tick() {
    performHapticFeedback(HapticFeedbackType.SegmentTick)
}

public fun HapticFeedback.confirm() {
    performHapticFeedback(HapticFeedbackType.Confirm)
}

public fun HapticFeedback.reject() {
    performHapticFeedback(HapticFeedbackType.Reject)
}

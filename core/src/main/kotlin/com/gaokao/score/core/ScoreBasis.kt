package com.gaokao.score.core

/**
 * 查看/计算口径。
 *
 * [ASSIGNED] 为默认口径：化/地取赋分，其余科目取原始分。
 * [RAW] 为全原始分口径，用于看卷面真实水平。
 */
public enum class ScoreBasis(
    public val label: String,
) {
    ASSIGNED("赋分"),
    RAW("原始分"),
}

package com.gaokao.score.core

/** 相对目标的方向。 */
public enum class Direction(
    public val label: String,
) {
    GAP("差"),
    EVEN("持平"),
    EXCEED("超"),
}

/** 色阶深浅。三档 + 持平。 */
public enum class Level(
    public val label: String,
) {
    NONE("持平"),
    LIGHT("浅"),
    MEDIUM("中"),
    DEEP("深"),
}

/** 单科与目标分的对比结果。 */
public data class SubjectComparison(
    public val subject: Subject,
    public val actual: Int,
    public val target: Int?,
    public val delta: Int?,
    public val direction: Direction,
    public val level: Level,
    public val hasTarget: Boolean,
)

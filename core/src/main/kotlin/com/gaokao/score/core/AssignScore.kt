package com.gaokao.score.core

/**
 * 再选科目（化学 / 地理）赋分估算的**一档**。
 *
 * - [rawFrom]..[rawTo]：估算的卷面分区间（含两端）。
 * - [assignedFrom]..[assignedTo]：该档的赋分区间（含两端），来自省考试院的固定规则。
 *
 * 档内不是"一分换一分"，而是线性拉伸：卷面最低分换赋分下限、卷面最高分换赋分上限。
 */
public data class GradeBand(
    /** 等级，A..E。 */
    public val level: String,
    /** 卷面分下界（含）。 */
    public val rawFrom: Int,
    /** 卷面分上界（含）。 */
    public val rawTo: Int,
    /** 赋分下界（含）。 */
    public val assignedFrom: Int,
    /** 赋分上界（含）。 */
    public val assignedTo: Int,
)

/**
 * 广东 3+1+2 再选科目赋分估算（化学 / 地理，卷面 100 分制）。
 *
 * ## 真实规则
 * 再选科目不看卷面分，看**全省排名**。按排名比例切五档：
 *
 * | 等级 | 占比 | 赋分区间 |
 * |------|------|----------|
 * | A | 15% | 100~83 |
 * | B | 35% | 82~71 |
 * | C | 35% | 70~59 |
 * | D | 13% | 58~41 |
 * | E | 2%  | 40~30 |
 *
 * 真实档内原始分边界是"全省该等级考生的真实最高分 / 最低分"，高考后才存在，
 * 所以**离线只能估算**。真值永远拿不到，本对象只求"量级对、方向对、单调性对"。
 *
 * ## 估算模型
 * 假设全体考生的卷面分服从正态分布 N(中位数 55, 标准差 18)。用累计占比反查分位数
 * （Phi^-1 为标准正态分位数函数），得到各档的卷面分边界：
 *
 * - A/B 边界：上 15% 处，Phi^-1(0.85) ≈ 1.0364  → 55 + 18×1.0364  = 73.66 → **74**
 * - B/C 边界：上 50% 处，Phi^-1(0.50) = 0        → 55 + 18×0       = 55.00 → **55**
 * - C/D 边界：上 85% 处，Phi^-1(0.15) ≈ -1.0364 → 55 + 18×(-1.0364) = 36.34 → **36**
 * - D/E 边界：上 98% 处，Phi^-1(0.02) ≈ -2.0537 → 55 + 18×(-2.0537) = 18.03 → **18**
 *
 * （四舍五入到整数；0 与 100 为卷面满分范围的两端。）
 *
 * 由此得到五档卷面区间：A 74..100、B 55..73、C 36..54、D 18..35、E 0..17。
 * 这些边界是**常量**，不在运行时现算分位数——避免浮点库依赖，也让规则可审阅。
 *
 * ## 档内换算
 * 设档内卷面下界 S1、上界 S2，赋分下界 T1、上界 T2，则
 *
 *     T = (T2 - T1) / (S2 - S1) * (S - S1) + T1
 *
 * 即把 [S1, S2] 线性映射到 [T1, T2]，结果四舍五入（半进一）。
 * 端点严格对齐：TABLE[rawFrom] == assignedFrom、TABLE[rawTo] == assignedTo。
 *
 * 注意 D 档卷面跨度 17、赋分跨度 17，斜率恰为 1（赋分 = 卷面 + 23）；
 * 其余四档斜率都小于 1，所以会出现相邻卷面分赋分相同的"平台"——
 * 这正是赋分制的特点：中段考生挤在一起，一分卷面未必换一分赋分。
 *
 * 纯 Kotlin、零依赖；[TABLE] 与反查表都在 init 里一次生成，之后只读。
 */
public object AssignScore {

    /** 赋分下限（E 档最低）。 */
    public const val MIN_ASSIGNED: Int = 30

    /** 赋分上限（A 档最高）。 */
    public const val MAX_ASSIGNED: Int = 100

    /** 估算模型里假设的卷面分中位数。 */
    public const val MEDIAN_RAW: Int = 55

    /** 估算模型里假设的卷面分标准差。 */
    public const val SIGMA_RAW: Int = 18

    private const val RAW_MIN: Int = 0
    private const val RAW_MAX: Int = 100

    /**
     * 五档定义，按卷面分从高到低排列（A..E），首尾相接覆盖 0..100。
     * 卷面边界由正态模型估算而来，见类注释的推导。
     */
    public val GRADES: List<GradeBand> = listOf(
        GradeBand("A", 74, 100, 83, 100),
        GradeBand("B", 55, 73, 71, 82),
        GradeBand("C", 36, 54, 59, 70),
        GradeBand("D", 18, 35, 41, 58),
        GradeBand("E", 0, 17, 30, 40),
    )

    /**
     * 查表：下标 = 卷面分 0..100，值 = 赋分。长度 101。
     *
     * 由 [GRADES] 在 init 里逐档线性生成，保证单调不减、相邻跳变不超过 1，
     * 且 30..100 的每个赋分值都能被取到。
     */
    public val TABLE: List<Int>

    /** 反查表：下标 = 赋分 30..100，值 = 能产生该赋分的**最小**卷面分；未覆盖时为 -1。 */
    private val REVERSE: IntArray

    init {
        val table = IntArray(RAW_MAX + 1)
        for (band in GRADES) {
            for (raw in band.rawFrom..band.rawTo) {
                table[raw] = lerp(raw, band)
            }
        }
        TABLE = table.toList()

        val reverse = IntArray(MAX_ASSIGNED + 1) { -1 }
        for (raw in RAW_MIN..RAW_MAX) {
            val assigned = table[raw]
            // 只在第一次出现时写入 -> 留下的是最小卷面分（floor 反查）。
            if (reverse[assigned] < 0) reverse[assigned] = raw
        }
        REVERSE = reverse
    }

    /**
     * 卷面分 -> 估算赋分。
     *
     * 入参先 clamp 到 0..100：超范围按边界处理，**不抛异常**（录入时的校验是 SubjectScore 的事，
     * 这里只负责换算，不因手滑输错而炸）。
     */
    public fun assign(raw: Int): Int = TABLE[raw.coerceIn(RAW_MIN, RAW_MAX)]

    /**
     * 赋分 -> 能产生该赋分的**最小**卷面分（floor 反查），保证 assign(rawFor(a)) == a。
     *
     * 赋分是阶梯函数，同一赋分可能对应多个卷面分，反查取最小的那个，
     * 语义是"想拿到这个赋分，卷面至少得考这么多分"。入参 clamp 到 30..100。
     */
    public fun rawFor(assigned: Int): Int {
        val target = assigned.coerceIn(MIN_ASSIGNED, MAX_ASSIGNED)
        val hit = REVERSE[target]
        if (hit >= 0) return hit
        // 兜底：设计上 30..100 每个赋分都被覆盖（CoreSpec.assignment 有断言），
        // 万一以后表格改坏了，也退化成"能产出 >= 该赋分的最小卷面分"，绝不抛异常。
        val fallback = TABLE.indexOfFirst { it >= target }
        return if (fallback >= 0) fallback else RAW_MAX
    }

    /**
     * 单档内的线性换算，四舍五入（半进一）。
     *
     * 全程整数运算：T = T1 + round((T2-T1)*(S-S1) / (S2-S1))，
     * round 用 (2*num + den) / (2*den) 实现，避免浮点在边界上差 1 分
     * （赋分差 1 分会影响下游的"虚高"统计）。
     */
    private fun lerp(raw: Int, band: GradeBand): Int {
        val den = band.rawTo - band.rawFrom
        if (den <= 0) return band.assignedFrom
        val num = (band.assignedTo - band.assignedFrom) * (raw - band.rawFrom)
        return band.assignedFrom + (2 * num + den) / (2 * den)
    }
}

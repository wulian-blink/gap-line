package com.gaokao.score.core

/**
 * 记录的唯一时间顺序。
 *
 * 日期只到“天”，同一天可以记多次（右上角「+」）。因此所有“最近一次/涨跌/趋势末点”
 * 都必须用同一个比较器：日期优先，创建时间其次；两者都相同则保留输入顺序（稳定排序）。
 *
 * 以前 [Stats]、[Insights]、`ScoreService` 各自写 `sortedBy { it.date }`，看起来一样，
 * 但一旦列表顺序被导入或编辑改变，同一天的两条记录就可能互相颠倒。收敛到这里以后，
 * 只要调用方用 [sorted]，就不必再猜“谁更晚”。
 */
public object SheetOrder {

    /** 日期 + 创建时间。相同键保持输入顺序（Kotlin 的 sortedWith 是稳定排序）。 */
    public val comparator: Comparator<ScoreSheet> =
        compareBy<ScoreSheet> { it.date }.thenBy { it.createdAt }

    public fun sorted(sheets: List<ScoreSheet>): List<ScoreSheet> =
        sheets.sortedWith(comparator)
}

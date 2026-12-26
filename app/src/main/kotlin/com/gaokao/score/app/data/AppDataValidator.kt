package com.gaokao.score.app.data

import java.time.LocalDate

/**
 * 严格数据校验。
 *
 * 两个地方都会调用：
 * 1. **导入 zip / 替换整份数据之前**：任何一项不合法就拒绝覆盖（失败不碰现有数据）；
 * 2. **读取本地 DataStore / 每次本地 update 落库前**：保证库里的数据永远满足同一套不变量，
 *    所以读出来的时候绝不会再发生 Mapper 静默丢记录、静默把空分数线换成默认 15 档的事。
 *
 * 注意不做过强的主观限制（例如“各科目标之和必须等于总分”或“不允许两个档位总分相同”）：
 * 旧版 UI 允许总分相同和只填总分的目标线，如果把它们判成损坏，会让老用户升级后直接进恢复页。
 */
public object AppDataValidator {

    private const val MIN_YEAR = 1
    private const val MAX_YEAR = 9999

    public fun validate(data: AppData): List<String> {
        val errors = mutableListOf<String>()
        if (data.schemaVersion != SCHEMA_VERSION) {
            errors += "数据版本 ${data.schemaVersion} 不是当前版本 $SCHEMA_VERSION（需先迁移）"
        }
        validateSheets(data, errors)
        validateLines(data, errors)
        validateSettings(data, errors)
        return errors
    }

    private fun validateSheets(data: AppData, errors: MutableList<String>) {
        val ids = HashSet<String>()
        data.sheets.forEachIndexed { index, sheet ->
            val label = "第 ${index + 1} 条成绩"
            if (sheet.id.isBlank()) {
                errors += "$label 缺少 id"
            } else if (!ids.add(sheet.id)) {
                errors += "$label 的 id 重复：${sheet.id}"
            }
            val date = runCatching { LocalDate.parse(sheet.date) }.getOrNull()
            if (date == null || date.year !in MIN_YEAR..MAX_YEAR) {
                errors += "$label 的日期无效：${sheet.date}"
            }
            if (sheet.createdAt < 0L) {
                errors += "$label 的创建时间为负：${sheet.createdAt}"
            }
            sheet.totalRank?.let { rank ->
                if (rank < 1) errors += "$label 的总分排名必须从 1 开始"
            }
            val seen = HashSet<String>()
            sheet.scores.forEach { score ->
                val subject = subjectOrNull(score.subject)
                if (subject == null) {
                    errors += "$label 含未知科目：${score.subject}"
                    return@forEach
                }
                if (!seen.add(score.subject)) {
                    errors += "$label 的 ${subject.label} 重复"
                }
                if (score.raw == null && score.assigned == null) {
                    errors += "$label 的 ${subject.label} 没有任何分数"
                }
                score.raw?.let { raw ->
                    if (raw !in 0..subject.fullScore) {
                        errors += "$label 的 ${subject.label} 原始分越界：$raw"
                    }
                }
                score.assigned?.let { assigned ->
                    if (!subject.hasAssigned) {
                        errors += "$label 的 ${subject.label} 不支持赋分"
                    } else if (assigned !in 0..subject.fullScore) {
                        errors += "$label 的 ${subject.label} 赋分越界：$assigned"
                    }
                }
                score.rank?.let { rank ->
                    if (rank < 1) errors += "$label 的 ${subject.label} 排名必须从 1 开始"
                }
            }
        }
    }

    private fun validateLines(data: AppData, errors: MutableList<String>) {
        if (data.lines.isEmpty()) {
            errors += "分数线不能为空（至少需要 1 档，或恢复内置默认分数线）"
        }
        val ids = HashSet<String>()
        data.lines.forEachIndexed { index, line ->
            val label = "第 ${index + 1} 条分数线"
            if (line.id.isBlank()) {
                errors += "$label 缺少 id"
            } else if (!ids.add(line.id)) {
                errors += "$label 的 id 重复：${line.id}"
            }
            if (line.label.isBlank()) errors += "$label 缺少名称"
            // ScoreLine 允许 0..750；0 是旧版 UI 允许填入的历史值（迁移后照常保留可读），新 UI 编辑弹窗限制 1..750。
            if (line.total !in 0..750) {
                errors += "$label 的总分越界（需 0..750）：${line.total}"
            }
            val seen = HashSet<String>()
            line.targets.forEach { target ->
                val subject = subjectOrNull(target.subject)
                if (subject == null) {
                    errors += "$label 含未知科目：${target.subject}"
                    return@forEach
                }
                if (!seen.add(target.subject)) {
                    errors += "$label 的 ${subject.label} 目标重复"
                }
                if (target.raw == null && target.assigned == null) {
                    errors += "$label 的 ${subject.label} 目标为空"
                }
                target.raw?.let { raw ->
                    if (raw !in 0..subject.fullScore) {
                        errors += "$label 的 ${subject.label} 原始分目标越界：$raw"
                    }
                }
                target.assigned?.let { assigned ->
                    if (!subject.hasAssigned) {
                        errors += "$label 的 ${subject.label} 不支持赋分目标"
                    } else if (assigned !in 0..subject.fullScore) {
                        errors += "$label 的 ${subject.label} 赋分目标越界：$assigned"
                    }
                }
            }
        }
    }

    private fun validateSettings(data: AppData, errors: MutableList<String>) {
        if (!DataMigrations.isSupportedBasis(data.settings.basis)) {
            errors += "展示口径无效：${data.settings.basis}"
        }
        data.settings.examDate?.let { raw ->
            val parsed = runCatching { LocalDate.parse(raw) }.getOrNull()
            if (parsed == null || parsed.year !in MIN_YEAR..MAX_YEAR) {
                errors += "高考日期无效：$raw"
            }
        }
        data.settings.linked.keys.forEach { key ->
            if (subjectOrNull(key) == null) errors += "联动设置含未知科目：$key"
        }
    }

    public fun formatErrors(errors: List<String>, maxItems: Int = 5): String {
        if (errors.isEmpty()) return ""
        val head = errors.take(maxItems).joinToString("；")
        return if (errors.size > maxItems) "$head（还有 ${errors.size - maxItems} 项）" else head
    }
}

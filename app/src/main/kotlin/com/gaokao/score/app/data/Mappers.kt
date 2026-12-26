package com.gaokao.score.app.data

import com.gaokao.score.core.DefaultScoreLines
import com.gaokao.score.core.ScoreBasis
import com.gaokao.score.core.ScoreLine
import com.gaokao.score.core.ScoreSheet
import com.gaokao.score.core.Subject
import com.gaokao.score.core.SubjectScore
import com.gaokao.score.core.SubjectTarget
import java.time.LocalDate

internal fun subjectOrNull(key: String): Subject? =
    Subject.entries.firstOrNull { it.name == key }

public fun ScoreSheet.toDto(): SheetDto = SheetDto(
    id = id,
    date = date.toString(),
    scores = Subject.ORDER.mapNotNull { subject ->
        scores[subject]?.let { s ->
            SubjectScoreDto(
                subject = subject.name,
                raw = s.raw,
                assigned = if (subject.hasAssigned) s.assigned else null,
                rank = s.rank,
            )
        }
    },
    note = note,
    totalRank = totalRank,
    createdAt = createdAt,
)

/**
 * 把一条 DTO 转成域模型。前置条件：已通过 [AppDataValidator] 校验（或来自受信构造）。
 * 与旧版不同：这里**绝不吞掉异常悄悄丢弃科目或排名**，解析不了就直接返回 null 让上层进入失败态。
 */
public fun SheetDto.toDomain(): ScoreSheet? {
    val parsedDate = runCatching { LocalDate.parse(date) }.getOrNull() ?: return null
    val map = LinkedHashMap<Subject, SubjectScore>()
    for (dto in scores) {
        val subject = subjectOrNull(dto.subject) ?: return null
        if (dto.raw == null && dto.assigned == null) return null
        if (map.containsKey(subject)) return null
        val score = runCatching {
            SubjectScore(
                subject = subject,
                raw = dto.raw,
                assigned = dto.assigned.takeIf { subject.hasAssigned },
                rank = dto.rank,
            )
        }.getOrNull() ?: return null
        map[subject] = score
    }
    return runCatching {
        ScoreSheet(
            id = id,
            date = parsedDate,
            scores = map,
            note = note,
            totalRank = totalRank,
            createdAt = createdAt,
        )
    }.getOrNull()
}

public fun ScoreLine.toDto(): LineDto = LineDto(
    id = id,
    label = label,
    total = total,
    targets = Subject.ORDER.mapNotNull { subject ->
        targets[subject]?.let { target ->
            TargetDto(subject = subject.name, raw = target.raw, assigned = target.assigned)
        }
    },
)

public fun LineDto.toDomain(): ScoreLine? {
    if (id.isBlank() || label.isBlank()) return null
    val targetMap = LinkedHashMap<Subject, SubjectTarget>()
    for (dto in targets) {
        val subject = subjectOrNull(dto.subject) ?: return null
        if (targetMap.containsKey(subject)) return null
        targetMap[subject] = SubjectTarget(raw = dto.raw, assigned = dto.assigned)
    }
    return runCatching { ScoreLine(id = id, label = label, total = total, targets = targetMap) }.getOrNull()
}

/**
 * 把持久化分数线转成域模型。按总分降序（同分按 id 稳定排序，避免插入顺序改变“当前目标”判定）。
 * 空列表只应在迁移前出现（[DataMigrations] 会把空列表展开为内置 15 档），这里仍做兜底。
 */
public fun List<LineDto>.toLines(): List<ScoreLine> {
    val parsed = mapNotNull { it.toDomain() }.sortedWith(
        compareByDescending<ScoreLine> { it.total }.thenBy { it.id },
    )
    return if (parsed.isEmpty()) DefaultScoreLines.ALL else parsed
}

public fun ScoreBasis.toKey(): String = name

public fun basisFromKey(key: String): ScoreBasis =
    runCatching { ScoreBasis.valueOf(key) }.getOrDefault(ScoreBasis.ASSIGNED)

/** 设置里的联动开关：键是科目名，缺省视为联动（老数据没有这个字段）。 */
public fun Map<String, Boolean>.toLinked(): Map<Subject, Boolean> =
    Subject.ORDER.associateWith { subject -> this[subject.name] ?: true }

/** 写回设置时把六科都写全。 */
public fun Map<Subject, Boolean>.toLinkedDto(): Map<String, Boolean> =
    Subject.ORDER.associateWith { subject -> this[subject] ?: true }
        .mapKeys { (subject, _) -> subject.name }

public fun defaultData(): AppData = AppData(
    schemaVersion = SCHEMA_VERSION,
    sheets = emptyList(),
    lines = DefaultScoreLines.ALL.map { it.toDto() },
    settings = SettingsDto(examDateAuto = true),
)

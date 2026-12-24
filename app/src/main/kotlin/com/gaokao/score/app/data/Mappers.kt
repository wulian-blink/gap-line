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
    Subject.values().firstOrNull { it.name == key }

public fun ScoreSheet.toDto(): SheetDto = SheetDto(
    id = id,
    date = date.toString(),
    scores = Subject.values().mapNotNull { subject ->
        scores[subject]?.let { s ->
            SubjectScoreDto(
                subject = s.subject.name,
                raw = s.raw,
                assigned = s.assigned,
                rank = s.rank,
            )
        }
    },
    note = note,
    totalRank = totalRank,
    createdAt = createdAt,
)

public fun SheetDto.toDomain(): ScoreSheet? {
    val date = runCatching { LocalDate.parse(date) }.getOrNull() ?: return null
    val map = scores.mapNotNull { dto ->
        val subject = subjectOrNull(dto.subject) ?: return@mapNotNull null
        // 卷面、赋分都空 = 这一科没填，不是"0 分"，不要塞进记录里
        if (dto.raw == null && dto.assigned == null) return@mapNotNull null
        runCatching {
            SubjectScore(
                subject = subject,
                raw = dto.raw,
                assigned = dto.assigned,
                // 排名非法（<=0）时只丢弃排名，不丢这一科的分数。
                rank = dto.rank?.takeIf { it >= 1 },
            )
        }.getOrNull()
    }.associateBy { it.subject }
    return runCatching {
        ScoreSheet(
            id = id,
            date = date,
            scores = map,
            note = note,
            // 同理：总分排名非法时只丢排名，不让整条记录解析失败。
            totalRank = totalRank?.takeIf { it >= 1 },
            createdAt = createdAt.coerceAtLeast(0L),
        )
    }.getOrNull()
}

public fun ScoreLine.toDto(): LineDto = LineDto(
    id = id,
    label = label,
    total = total,
    targets = targets.map { (subject, target) ->
        TargetDto(subject = subject.name, raw = target.raw, assigned = target.assigned)
    },
)

public fun LineDto.toDomain(): ScoreLine? {
    if (label.isBlank()) return null
    val targetMap = targets.mapNotNull { dto ->
        val subject = subjectOrNull(dto.subject) ?: return@mapNotNull null
        subject to SubjectTarget(raw = dto.raw, assigned = dto.assigned)
    }.toMap()
    return runCatching { ScoreLine(id = id, label = label, total = total, targets = targetMap) }
        .getOrNull()
}

/** 用户自定义分数线；为空时回退到内置 15 档。 */
public fun List<LineDto>.toLines(): List<ScoreLine> {
    val parsed = mapNotNull { it.toDomain() }.sortedByDescending { it.total }
    return if (parsed.isEmpty()) DefaultScoreLines.ALL else parsed
}

public fun ScoreBasis.toKey(): String = name

public fun basisFromKey(key: String): ScoreBasis =
    runCatching { ScoreBasis.valueOf(key) }.getOrDefault(ScoreBasis.ASSIGNED)

/** 设置里的联动开关：键是科目名，缺省视为联动（老数据没有这个字段）。 */
public fun Map<String, Boolean>.toLinked(): Map<Subject, Boolean> =
    Subject.ORDER.associateWith { subject -> this[subject.name] ?: true }

/** 反向：写回设置时把六科都写全，读的时候不用再猜缺省值。 */
public fun Map<Subject, Boolean>.toLinkedDto(): Map<String, Boolean> =
    Subject.ORDER.associateWith { subject -> this[subject] ?: true }
        .mapKeys { (subject, _) -> subject.name }

public fun defaultData(): AppData = AppData(
    schemaVersion = SCHEMA_VERSION,
    sheets = emptyList(),
    lines = DefaultScoreLines.ALL.map { it.toDto() },
    settings = SettingsDto(),
)

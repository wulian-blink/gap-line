package com.gaokao.score.app.data

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 纯 JVM 的备份 zip 编解码与数据校验（不依赖 Android Context，因此能在本机和 CI JVM 单测里直接跑真 zip）。
 *
 * 安全与正确性约束：
 * - 解压后的总字节数有硬上限（包括跳过的非目标条目），防 zip bomb 撑爆内存/CPU；
 * - 压缩包里出现两个同名 `data.json` 直接拒绝（防止“查看器看一份、导入读另一份”的二义性）；
 * - 严格顺序：先 JSON 语法解析（缺 `schemaVersion` 字段按 0 处理而非默认当前版本）→ 版本范围检查 →
 *   [DataMigrations] 迁移 → [AppDataValidator] 校验 → 严格转域模型确认一条都不丢 → 才允许调用方覆盖。
 */
public object BackupCodec {

    public const val DATA_ENTRY: String = "data.json"
    public const val README_ENTRY: String = "README.txt"

    /** 单个条目 / 整包累计解压上限：32 MB（几百条记录正常不到 100 KB）。 */
    public const val MAX_TOTAL_BYTES: Long = 32L * 1024L * 1024L
    private const val MAX_DATA_BYTES: Int = 16 * 1024 * 1024

    public val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
        explicitNulls = false
    }

    private val compactJson: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
        explicitNulls = false
    }

    public sealed interface ImportResult {
        public data class Success(val data: AppData) : ImportResult
        public data class Failure(val reason: String) : ImportResult
    }

    /** 将整份数据编码为 zip 字节流写入 [output]（调用方负责关闭 [output]，这里 flush 到位）。 */
    public fun writeZip(data: AppData, output: OutputStream, now: LocalDateTime = LocalDateTime.now()) {
        requireValidCurrent(data)
        ZipOutputStream(output.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(DATA_ENTRY))
            zip.write(json.encodeToString(AppData.serializer(), data).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry(README_ENTRY))
            zip.write(readmeText(data, now).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.finish()
        }
    }

    public fun encodeZip(data: AppData, now: LocalDateTime = LocalDateTime.now()): ByteArray {
        val buffer = ByteArrayOutputStream()
        writeZip(data, buffer, now)
        return buffer.toByteArray()
    }

    /** 从 zip 输入流读取并完整校验。IO/格式/大小问题一律返回 [ImportResult.Failure]。 */
    public fun readZip(input: InputStream): ImportResult {
        val bytes = try {
            readDataEntry(input)
        } catch (e: BackupFormatException) {
            return ImportResult.Failure(e.message ?: "备份压缩包格式不正确")
        } catch (e: IOException) {
            return ImportResult.Failure("读取压缩包失败：${e.message ?: "IO 错误"}")
        }
        if (bytes == null) {
            return ImportResult.Failure("压缩包里没有 data.json，可能不是本应用导出的备份")
        }
        return parseDataJson(String(bytes, Charsets.UTF_8))
    }

    /** 解析并迁移 data.json（独立出来便于直接测试迁移/校验边界）。 */
    public fun parseDataJson(text: String): ImportResult {
        val rawVersion: Int = try {
            val element = json.parseToJsonElement(text)
            val obj = element as? kotlinx.serialization.json.JsonObject
                ?: return ImportResult.Failure("data.json 顶层不是 JSON 对象")
            val versionElement = obj["schemaVersion"]
            if (versionElement == null || versionElement is kotlinx.serialization.json.JsonNull) {
                0 // 没有 schemaVersion 字段的历史极早备份按 v0 迁移
            } else {
                versionElement.jsonPrimitiveIntOrNull()
                    ?: return ImportResult.Failure("data.json 的 schemaVersion 不是整数")
            }
        } catch (e: SerializationException) {
            return ImportResult.Failure("data.json 解析失败：${e.message ?: "JSON 格式错误"}")
        }

        if (rawVersion > SCHEMA_VERSION) {
            return ImportResult.Failure("备份版本（$rawVersion）比当前应用（$SCHEMA_VERSION）新，请先升级应用")
        }
        if (rawVersion < 0) {
            return ImportResult.Failure("备份版本无效：$rawVersion")
        }

        val parsed: AppData = try {
            json.decodeFromString(AppData.serializer(), text)
        } catch (e: SerializationException) {
            return ImportResult.Failure("data.json 字段解析失败：${e.message ?: "字段类型不匹配"}")
        }

        val migrated = try {
            DataMigrations.migrate(parsed.copy(schemaVersion = rawVersion))
        } catch (e: IllegalArgumentException) {
            return ImportResult.Failure("备份版本迁移失败：${e.message}")
        }
        val errors = AppDataValidator.validate(migrated)
        if (errors.isNotEmpty()) {
            return ImportResult.Failure("备份数据校验失败：" + AppDataValidator.formatErrors(errors))
        }
        val domainErrors = findDomainMappingLosses(migrated)
        if (domainErrors.isNotEmpty()) {
            return ImportResult.Failure("备份数据转换失败：" + AppDataValidator.formatErrors(domainErrors))
        }
        return ImportResult.Success(migrated)
    }

    /** 本地读写共用的紧凑 JSON 编码。 */
    public fun encodeCompact(data: AppData): String =
        compactJson.encodeToString(AppData.serializer(), data)

    /**
     * 本地读盘解析：同样执行迁移 + 校验 + 域映射零丢失检查，绝不静默丢弃坏掉的记录或分数线。
     * 抛 [DataCorruptionException] 时由 [AppRepository] 转成 [AppDataState.Failed]。
     */
    public fun decodeLocal(raw: String): AppData {
        val obj = try {
            compactJson.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonObject
        } catch (e: SerializationException) {
            throw DataCorruptionException("本地数据 JSON 损坏：${e.message ?: "格式错误"}")
        } ?: throw DataCorruptionException("本地数据顶层不是 JSON 对象")

        val version = obj["schemaVersion"]?.let { it.jsonPrimitiveIntOrNull() }
            ?: throw DataCorruptionException("本地数据缺少有效的 schemaVersion")

        val decoded = try {
            compactJson.decodeFromString(AppData.serializer(), raw)
        } catch (e: SerializationException) {
            throw DataCorruptionException("本地数据字段解析失败：${e.message ?: "字段类型不匹配"}")
        }
        if (version > SCHEMA_VERSION) {
            throw DataCorruptionException("本地数据版本（$version）比当前应用（$SCHEMA_VERSION）新，请先升级应用")
        }
        if (version < 0) {
            throw DataCorruptionException("本地数据版本无效：$version")
        }
        val migrated = try {
            DataMigrations.migrate(decoded.copy(schemaVersion = version))
        } catch (e: IllegalArgumentException) {
            throw DataCorruptionException("本地数据迁移失败：${e.message}")
        }
        val errors = AppDataValidator.validate(migrated)
        if (errors.isNotEmpty()) {
            throw DataCorruptionException("本地数据校验未通过：" + AppDataValidator.formatErrors(errors))
        }
        val domainErrors = findDomainMappingLosses(migrated)
        if (domainErrors.isNotEmpty()) {
            throw DataCorruptionException("本地数据模型不一致：" + AppDataValidator.formatErrors(domainErrors))
        }
        return migrated
    }

    /** 保存前（本地 update / replaceAll）兜底校验，抛 IllegalArgumentException 表示调用方产生了坏数据。 */
    public fun requireValidCurrent(data: AppData) {
        val errors = AppDataValidator.validate(data)
        if (errors.isNotEmpty()) {
            throw IllegalArgumentException("数据校验失败：" + AppDataValidator.formatErrors(errors))
        }
        val domainErrors = findDomainMappingLosses(data)
        if (domainErrors.isNotEmpty()) {
            throw IllegalArgumentException("数据模型不一致：" + AppDataValidator.formatErrors(domainErrors))
        }
    }

    private fun findDomainMappingLosses(data: AppData): List<String> {
        val problems = mutableListOf<String>()
        data.sheets.forEach { dto ->
            val domain = dto.toDomain()
            if (domain == null) {
                problems += "记录 ${dto.id} 无法构造为成绩模型"
            } else {
                val roundTrip = domain.toDto()
                // 字段级 round-trip 比对（Subject 顺序归一化后），确保没有任何字段在映射时被丢掉
                val expectedScores = dto.scores.sortedBy { it.subject }
                val actualScores = roundTrip.scores.sortedBy { it.subject }
                if (roundTrip.id != dto.id || roundTrip.date != dto.date ||
                    expectedScores != actualScores || roundTrip.note != dto.note ||
                    roundTrip.totalRank != dto.totalRank || roundTrip.createdAt != dto.createdAt
                ) {
                    problems += "记录 ${dto.id} 在模型转换中丢失了字段"
                }
            }
        }
        data.lines.forEach { dto ->
            val domain = dto.toDomain() ?: run {
                problems += "分数线 ${dto.label} 无法构造为模型"
                return@forEach
            }
            val roundTrip = domain.toDto()
            if (roundTrip.targets.sortedBy { it.subject } != dto.targets.sortedBy { it.subject }) {
                problems += "分数线 ${dto.label} 的目标分在模型转换中丢失"
            }
        }
        return problems
    }

    private class BackupFormatException(message: String) : IOException(message)

    private fun readDataEntry(input: InputStream): ByteArray? {
        ZipInputStream(input.buffered()).use { zip ->
            var entry: ZipEntry? = zip.nextEntry
            var totalAcrossAll: Long = 0
            var found: ByteArray? = null
            val skipBuffer = ByteArray(8 * 1024)
            while (entry != null) {
                val current = entry
                if (current.name == DATA_ENTRY) {
                    if (found != null) throw BackupFormatException("压缩包里存在多个 data.json，无法确认哪一份有效")
                    val out = ByteArrayOutputStream()
                    while (true) {
                        val n = zip.read(skipBuffer)
                        if (n == -1) break
                        if (n == 0) continue
                        totalAcrossAll += n
                        if (out.size() + n > MAX_DATA_BYTES || totalAcrossAll > MAX_TOTAL_BYTES) {
                            throw BackupFormatException("备份文件过大（超过大小上限）")
                        }
                        out.write(skipBuffer, 0, n)
                    }
                    found = out.toByteArray()
                } else {
                    // 跳过非目标条目时也必须计入解压字节预算：不能把 zip bomb 藏在 data.json 前面
                    while (true) {
                        val n = zip.read(skipBuffer)
                        if (n == -1) break
                        if (n == 0) continue
                        totalAcrossAll += n
                        if (totalAcrossAll > MAX_TOTAL_BYTES) {
                            throw BackupFormatException("备份压缩包解压体积过大")
                        }
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
            return found
        }
    }

    private fun kotlinx.serialization.json.JsonElement.jsonPrimitiveIntOrNull(): Int? {
        val primitive = this as? kotlinx.serialization.json.JsonPrimitive ?: return null
        return primitive.content.toIntOrNull()
    }

    private fun readmeText(data: AppData, now: LocalDateTime): String {
        val stamp = now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
        return buildString {
            appendLine("高考记分（Gaokao Score）数据备份")
            appendLine("导出时间：$stamp")
            appendLine("数据版本：schemaVersion=${data.schemaVersion}")
            appendLine("成绩记录：${data.sheets.size} 条")
            appendLine("分数线：${data.lines.size} 条")
            appendLine("展示口径：${data.settings.basis}")
            appendLine("高考日期：${if (data.settings.examDateAuto == true || data.settings.examDate == null) "自动（下一个 6 月 7 日）" else data.settings.examDate}")
            appendLine()
            appendLine("data.json 字段说明：")
            appendLine("- sheets[].scores[].raw      卷面原始分（可空：只填赋分时卷面为空）")
            appendLine("- sheets[].scores[].assigned 赋分（仅化学/地理有）")
            appendLine("- sheets[].rank / totalRank  单科排名 / 总分排名（从 1 起）")
            appendLine("- sheets[].createdAt         创建时间（毫秒，同一天多次记录排序用）")
            appendLine("- settings.basis             展示口径（ASSIGNED=赋分，RAW=原始分）")
            appendLine("- settings.examDateAuto      是否自动取下一个 6 月 7 日")
            appendLine("- settings.examDate          显式高考日期（examDateAuto 为 true 时忽略）")
            appendLine("- settings.linked            各科「卷面↔赋分」联动开关（缺省视为联动）")
            appendLine("- lines[].targets[]          该档位各科目标分（raw=原始分目标，assigned=赋分目标）")
            appendLine()
            appendLine("恢复方式：打开 App → 设置 → 数据备份 → 导入 zip → 选择本 zip 文件。")
        }
    }

    public fun suggestedFileName(now: LocalDateTime = LocalDateTime.now()): String =
        "gaokao-backup-" + now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd")) + ".zip"

    public fun openZipStream(bytes: ByteArray): InputStream = ByteArrayInputStream(bytes)
}

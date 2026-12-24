package com.gaokao.score.app.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 一键导出 / 导入：把全部数据打包成一个 zip（内含 data.json + README.txt）。
 *
 * 设计约束：**导入失败绝不能破坏现有数据**。所以这里只负责"读出来 + 校验"，
 * 真正写库由调用方在确认弹窗之后调 AppRepository.replaceAll。
 */
public object BackupManager {

    private const val DATA_ENTRY: String = "data.json"
    private const val README_ENTRY: String = "README.txt"

    /** 单个 zip 条目解压上限，防止恶意/损坏的压缩包把内存吃光。 */
    private const val MAX_ENTRY_BYTES: Int = 8 * 1024 * 1024

    private val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
        explicitNulls = false
    }

    public sealed interface ImportResult {
        public data class Success(val data: AppData) : ImportResult
        public data class Failure(val reason: String) : ImportResult
    }

    /** 导出为 zip 写入 [uri]（由系统文件选择器给出）。 */
    public suspend fun export(context: Context, data: AppData, uri: Uri): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val payload: String = json.encodeToString(AppData.serializer(), data)
                val readme: String = buildReadme(data)
                val stream = context.contentResolver.openOutputStream(uri)
                    ?: error("无法写入所选位置")
                stream.use { out ->
                    ZipOutputStream(out.buffered()).use { zip ->
                        zip.putNextEntry(ZipEntry(DATA_ENTRY))
                        zip.write(payload.toByteArray(Charsets.UTF_8))
                        zip.closeEntry()
                        zip.putNextEntry(ZipEntry(README_ENTRY))
                        zip.write(readme.toByteArray(Charsets.UTF_8))
                        zip.closeEntry()
                    }
                }
                Result.success(Unit)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                Result.failure(error)
            }
        }

    /** 从 zip 读取并校验，返回解析后的数据；任何异常都变成 Failure。 */
    public suspend fun import(context: Context, uri: Uri): ImportResult =
        withContext(Dispatchers.IO) {
            try {
                val bytes: ByteArray = readEntry(context, uri, DATA_ENTRY)
                    ?: return@withContext ImportResult.Failure("压缩包里没有 data.json，可能不是本应用导出的备份")
                val text = String(bytes, Charsets.UTF_8)
                val parsed: AppData = try {
                    json.decodeFromString(AppData.serializer(), text)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    return@withContext ImportResult.Failure("data.json 解析失败：${error.message ?: "格式不正确"}")
                }
                if (parsed.schemaVersion > SCHEMA_VERSION) {
                    return@withContext ImportResult.Failure(
                        "备份版本（${parsed.schemaVersion}）比当前应用（${SCHEMA_VERSION}）新，请先升级应用",
                    )
                }
                if (parsed.schemaVersion < 0) {
                    return@withContext ImportResult.Failure("备份版本无效：${parsed.schemaVersion}")
                }
                val migrated = DataMigrations.migrate(parsed)
                val errors = AppDataValidator.validate(migrated)
                if (errors.isNotEmpty()) {
                    return@withContext ImportResult.Failure(
                        "备份数据校验失败：" + errors.take(5).joinToString("；") +
                            if (errors.size > 5) "（还有 ${errors.size - 5} 项）" else "",
                    )
                }
                // 空备份（成绩和分数线都为空）是合法状态：用户可能就是清空后备份的。
                // 是否覆盖由界面的确认弹窗决定，这里只保证文件结构可信。
                // 旧版本备份（schemaVersion < 当前）已在 DataMigrations 中补齐默认字段，
                // 避免把旧版本号又写回存储。
                ImportResult.Success(migrated)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                ImportResult.Failure("读取压缩包失败：${error.message ?: "未知错误"}")
            }
        }

    private fun readEntry(context: Context, uri: Uri, name: String): ByteArray? {
        val input = context.contentResolver.openInputStream(uri) ?: return null
        input.use { raw ->
            ZipInputStream(raw.buffered()).use { zip ->
                var entry: ZipEntry? = zip.nextEntry
                while (entry != null) {
                    if (entry.name == name) {
                        return zip.readLimited(MAX_ENTRY_BYTES)
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        }
        return null
    }

    private fun ZipInputStream.readLimited(limit: Int): ByteArray {
        val buffer = ByteArray(8 * 1024)
        val out = java.io.ByteArrayOutputStream()
        var total = 0
        while (true) {
            val read = read(buffer)
            if (read <= 0) break
            total += read
            require(total <= limit) { "备份文件过大" }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun buildReadme(data: AppData): String {
        val now = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
        return buildString {
            appendLine("高考记分（Gaokao Score）数据备份")
            appendLine("导出时间：$now")
            appendLine("数据版本：schemaVersion=${data.schemaVersion}（当前应用支持 ${SCHEMA_VERSION}）")
            appendLine("成绩记录：${data.sheets.size} 条")
            appendLine("分数线：${data.lines.size} 条")
            appendLine("展示口径：${data.settings.basis}")
            appendLine("高考日期：${data.settings.examDate ?: "自动（下一个 6 月 7 日）"}")
            appendLine()
            appendLine("data.json 字段说明：")
            appendLine("- sheets[].scores[].raw      卷面原始分（可空：联动关掉时可能只填了赋分）")
            appendLine("- sheets[].scores[].assigned 赋分（仅化学/地理有）")
            appendLine("- sheets[].createdAt     创建时间（毫秒，同一天多次记录排序用）")
            appendLine("- settings.linked            各科「卷面↔赋分」联动开关（缺省视为联动）")
            appendLine("- lines[].targets[]          该档位各科目标分（raw=原始分目标，assigned=赋分目标）")
            appendLine()
            appendLine("恢复方式：打开 App → 设置 → 导入数据 → 选择本 zip 文件。")
        }
    }

    /** 导出时建议的文件名，如 gaokao-backup-2027-03-10.zip。 */
    public fun suggestedFileName(): String =
        "gaokao-backup-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd")) + ".zip"
}

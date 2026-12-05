package com.gaokao.score.app.data

import android.content.Context
import android.net.Uri
import com.gaokao.score.core.Subject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.coroutines.cancellation.CancellationException

/**
 * 导入结果。
 *
 * 只有 [Success] 才代表"读到了可信的数据"；[Failure] 时调用方**必须**保持现有数据不变。
 */
public sealed class ImportResult {

    /** 解析成功，[data] 是待写入的数据（schemaVersion 已对齐当前版本）。 */
    public data class Success(public val data: AppData) : ImportResult()

    /** 解析失败，[reason] 是可直接展示给用户的中文原因。 */
    public data class Failure(public val reason: String) : ImportResult()
}

/**
 * 备份文件的导出 / 导入。
 *
 * 备份是一个 zip：
 * - `data.json`：整个 [AppData]（成绩记录 + 分数线 + 设置 + schemaVersion）。
 * - `README.txt`：版本号、导出时间、字段说明，方便若干年后人工查看。
 *
 * 两个设计要点：
 * 1. 导入只负责"读出来 + 校验"，落库由调用方拿到 [ImportResult.Success] 后自己调
 *    [AppRepository.replaceAll]，这样**解析失败绝不会碰到现有数据**。
 * 2. 函数名用 importFrom 而不是 import，因为 `import` 是 Kotlin 硬关键字，写成 import 会让调用方也必须用反引号。
 * 3. 不申请任何存储权限：读写都走系统 SAF（CreateDocument / OpenDocument）给的 Uri + ContentResolver。
 */
public object BackupManager {

    /** zip 里数据文件的名字，导入时只认这个文件名（允许它在子目录里）。 */
    private const val ENTRY_DATA: String = "data.json"

    /** zip 里说明文件的名字。 */
    private const val ENTRY_README: String = "README.txt"

    /** data.json 的大小上限（8MB），防止误选一个超大文件把内存吃满。 */
    private const val MAX_JSON_BYTES: Int = 8 * 1024 * 1024

    private val ISO_DATE: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    private val READABLE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    /** 与 AppRepository 内部一致的序列化策略：写出默认值、忽略未知字段（向前兼容）。 */
    private val json: Json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    /**
     * 导出默认文件名，形如 `gaokao-backup-2027-03-10.zip`。
     * 文件名里的日期是"导出的那一天"，不是高考日期。
     */
    public fun defaultFileName(today: LocalDate = LocalDate.now()): String =
        "gaokao-backup-" + today.format(ISO_DATE) + ".zip"

    /**
     * 把 [data] 打包成 zip 写到 [uri]（通常是 CreateDocument 返回的 Uri）。
     *
     * 内部使用 ContentResolver 打开输出流，所以不需要读存储权限；
     * 出错会抛异常（IO 失败、用户中途取消等），调用方负责提示。
     */
    public suspend fun export(context: Context, data: AppData, uri: Uri): Unit =
        withContext(Dispatchers.IO) {
            // 备份里固化当前版本号，避免把旧结构当成新结构写出去。
            val payload = data.copy(schemaVersion = SCHEMA_VERSION)
            val jsonText = json.encodeToString(AppData.serializer(), payload)
            val readmeText = readme(payload)

            val output = context.contentResolver.openOutputStream(uri, "w")
                ?: throw IOException("系统没有返回可写入的文件流")

            output.use { raw ->
                ZipOutputStream(BufferedOutputStream(raw)).use { zip ->
                    zip.putNextEntry(ZipEntry(ENTRY_DATA))
                    zip.write(jsonText.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()

                    zip.putNextEntry(ZipEntry(ENTRY_README))
                    zip.write(readmeText.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()

                    zip.finish()
                }
            }
        }

    /**
     * 从 [uri] 指向的 zip 里读出 [AppData]。
     *
     * 校验顺序：能打开 → 有 data.json → 是合法 JSON 对象且带 schemaVersion → 能反序列化 → 版本不比当前新。
     * 任何一步失败都返回 [ImportResult.Failure]，**不写库**。
     */
    public suspend fun importFrom(context: Context, uri: Uri): ImportResult =
        withContext(Dispatchers.IO) {
            try {
                val input = context.contentResolver.openInputStream(uri)
                    ?: return@withContext ImportResult.Failure("系统没有返回可读取的文件，请换一个文件再试")

                val jsonText = input.use { readDataJson(it) }
                    ?: return@withContext ImportResult.Failure("压缩包里没有 data.json，可能不是本应用导出的备份")

                val element = runCatching { json.parseToJsonElement(jsonText) }.getOrNull()
                if (element !is JsonObject || !element.containsKey("schemaVersion")) {
                    return@withContext ImportResult.Failure("data.json 不是本应用的备份格式（缺少 schemaVersion 字段）")
                }

                val decoded = json.decodeFromJsonElement(AppData.serializer(), element)
                if (decoded.schemaVersion > SCHEMA_VERSION) {
                    return@withContext ImportResult.Failure(
                        "备份的数据版本是 " + decoded.schemaVersion + "，" +
                            "比当前应用支持的 " + SCHEMA_VERSION + " 新；请先把应用升级到最新版再导入。",
                    )
                }
                // 旧版本备份直接升级到当前版本号（缺失字段由默认值补齐）。
                ImportResult.Success(decoded.copy(schemaVersion = SCHEMA_VERSION))
            } catch (e: CancellationException) {
                throw e
            } catch (e: SerializationException) {
                ImportResult.Failure("data.json 内容不符合备份格式：" + (e.message ?: "解析失败"))
            } catch (e: Exception) {
                ImportResult.Failure("读取备份失败：" + (e.message ?: e.javaClass.simpleName))
            }
        }

    /** 在 zip 里找 data.json 并读成文本；找不到返回 null。 */
    private fun readDataJson(input: InputStream): String? {
        ZipInputStream(BufferedInputStream(input)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && entry.name.substringAfterLast('/') == ENTRY_DATA) {
                    return readLimited(zip)
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return null
    }

    /** 限制读取长度，避免坏文件把内存吃满。 */
    private fun readLimited(stream: InputStream): String {
        val buffer = ByteArrayOutputStream()
        val chunk = ByteArray(8 * 1024)
        while (true) {
            val read = stream.read(chunk)
            if (read < 0) break
            buffer.write(chunk, 0, read)
            if (buffer.size() > MAX_JSON_BYTES) {
                throw IOException("data.json 超过 8MB，不是正常的备份文件")
            }
        }
        return String(buffer.toByteArray(), Charsets.UTF_8)
    }

    /** 生成 README.txt：给人看的说明，不影响导入。 */
    private fun readme(data: AppData): String {
        val exportedAt = LocalDateTime.now().format(READABLE_TIME)
        val examDate = runCatching { LocalDate.parse(data.settings.examDate) }
            .getOrNull()
            ?.format(ISO_DATE)
            ?: data.settings.examDate
        val basisLabel = if (data.settings.basis == "RAW") "原始分" else "赋分"
        val subjectCodes = Subject.ORDER.joinToString("、") { it.name + "(" + it.label + ")" }

        return buildString {
            appendLine("高考记分 · 数据备份")
            appendLine("========================================")
            appendLine("数据版本号（schemaVersion）：" + data.schemaVersion)
            appendLine("导出时间：" + exportedAt)
            appendLine("导出内容：成绩记录 " + data.sheets.size + " 条 / 分数线 " + data.lines.size + " 条")
            appendLine("展示口径：" + basisLabel)
            appendLine("高考日期：" + examDate)
            appendLine()
            appendLine("【压缩包内容】")
            appendLine("  data.json    全部数据（导入时只认这个文件）")
            appendLine("  README.txt   本说明文件（不参与导入）")
            appendLine()
            appendLine("【data.json 结构】")
            appendLine("{")
            appendLine("  \"schemaVersion\": " + data.schemaVersion + ",             // 数据版本号，比 App 支持的版本新时会拒绝导入")
            appendLine("  \"sheets\": [                                 // 成绩记录，每次模考一条")
            appendLine("    {")
            appendLine("      \"id\": \"sheet-1\",                          // 唯一 id")
            appendLine("      \"date\": \"2027-03-10\",                    // 考试日期（yyyy-MM-dd）")
            appendLine("      \"scores\": [                              // 各科成绩")
            appendLine("        { \"subject\": \"CHINESE\", \"raw\": 108, \"assigned\": null }")
            appendLine("      ],")
            appendLine("      \"note\": \"一模\"                            // 备注，可为空")
            appendLine("    }")
            appendLine("  ],")
            appendLine("  \"lines\": [                                  // 分数线；为空数组表示使用内置默认 15 档")
            appendLine("    {")
            appendLine("      \"id\": \"line-600\",")
            appendLine("      \"label\": \"省属 211 / 双一流线\",          // 分数线名称")
            appendLine("      \"total\": 600,                             // 目标总分（0 ~ 750）")
            appendLine("      \"targets\": [                            // 各科目标分")
            appendLine("        { \"subject\": \"CHINESE\", \"raw\": 108, \"assigned\": null },")
            appendLine("        { \"subject\": \"CHEMISTRY\", \"raw\": null, \"assigned\": 84 }")
            appendLine("      ]")
            appendLine("    }")
            appendLine("  ],")
            appendLine("  \"settings\": {")
            appendLine("    \"basis\": \"" + data.settings.basis + "\",                // ASSIGNED = 赋分口径，RAW = 原始分口径")
            appendLine("    \"examDate\": \"" + data.settings.examDate + "\"     // 高考日期（yyyy-MM-dd）")
            appendLine("  }")
            appendLine("}")
            appendLine()
            appendLine("【字段说明】")
            appendLine("  科目代码：" + subjectCodes)
            appendLine("  raw      卷面原始分（语数英物化地都有）")
            appendLine("  assigned 赋分（只有化学、地理这类再选科目有，可为 null）")
            appendLine("  basis    ASSIGNED 按赋分算总分并比差距；RAW 按卷面原始分算")
            appendLine()
            appendLine("【怎么恢复】")
            appendLine("  打开 App → 设置 → 数据备份 → 导入备份 → 选择本 zip 文件。")
            appendLine("  导入会覆盖当前的全部数据，App 内还会再确认一次；")
            appendLine("  如果 zip 损坏或格式不对，导入会失败且不会改动现有数据。")
            appendLine()
            appendLine("【提醒】")
            appendLine("  这是纯文本备份，请勿手工大改后再导入；需要改数据请直接在 App 内编辑。")
        }
    }
}

package com.gaokao.score.app.data

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 系统文件选择器（SAF）与 [BackupCodec] 之间的桥。
 *
 * - 导入：只负责把 uri 的内容读出来交给 [BackupCodec.readZip]（纯 JVM 可测），
 *   真正覆盖数据由调用方在用户确认后调 `AppRepository.replaceAll`；
 * - 导出：用 `"wt"`（写并截断）打开输出流，避免覆盖更长的旧文件时残留旧 zip 尾巴，
 *   使标准解压工具读到旧 EOCD 导致备份损坏。不支持 `"wt"` 的 provider 回退到 ParcelFileDescriptor + truncate(0)。
 */
public object BackupManager {

    public suspend fun export(context: Context, data: AppData, uri: Uri): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val resolver = context.contentResolver
                val truncated = try {
                    resolver.openOutputStream(uri, "wt")
                } catch (_: Exception) {
                    null
                }
                if (truncated != null) {
                    truncated.use { BackupCodec.writeZip(data, it) }
                } else {
                    writeWithTruncateFallback(context, uri, data)
                }
                Result.success(Unit)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Result.failure(error)
            }
        }

    public suspend fun import(context: Context, uri: Uri): BackupCodec.ImportResult =
        withContext(Dispatchers.IO) {
            try {
                val input = context.contentResolver.openInputStream(uri)
                    ?: return@withContext BackupCodec.ImportResult.Failure("无法打开所选文件（可能是空文件或已被删除）")
                input.use { BackupCodec.readZip(it) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                BackupCodec.ImportResult.Failure("读取备份失败：${error.message ?: "未知错误"}")
            }
        }

    private fun writeWithTruncateFallback(context: Context, uri: Uri, data: AppData) {
        val pfd: ParcelFileDescriptor? = try {
            context.contentResolver.openFileDescriptor(uri, "rw")
        } catch (_: Exception) {
            null
        }
        if (pfd != null) {
            ParcelFileDescriptor.AutoCloseOutputStream(pfd).use { out ->
                out.channel.truncate(0L)
                out.channel.position(0L)
                BackupCodec.writeZip(data, FlushOnlyOutputStream(out))
            }
            return
        }
        throw IOException("无法以可截断方式打开所选位置进行导出")
    }

    private class FlushOnlyOutputStream(private val delegate: OutputStream) : OutputStream() {
        override fun write(b: Int) = delegate.write(b)
        override fun write(b: ByteArray, off: Int, len: Int) = delegate.write(b, off, len)
        override fun flush() = delegate.flush()
        override fun close() = delegate.flush() // 交由外层 AutoCloseOutputStream.use 关闭底层 fd，避免 ZipOutputStream 提前关流后 truncate 失效
    }

    public fun suggestedFileName(): String = BackupCodec.suggestedFileName()
}

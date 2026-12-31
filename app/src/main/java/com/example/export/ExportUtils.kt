package com.example.export

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import com.example.data.LogEntryEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ExportUtils {
    private const val SOURCE_ASSET_NAME = "AIO_OS_src.zip"

    suspend fun exportSourceZipToDownloads(context: Context): Result<String> =
        withContext(Dispatchers.IO) {
            return@withContext try {
                val inputStream = context.assets.open(SOURCE_ASSET_NAME)
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, SOURCE_ASSET_NAME)
                    put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return@withContext Result.failure(IllegalStateException("Could not create MediaStore Downloads entry."))

                inputStream.use { input ->
                    resolver.openOutputStream(uri)?.use { output ->
                        input.copyTo(output)
                    } ?: return@withContext Result.failure(IllegalStateException("Could not open Downloads output stream."))
                }

                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                Result.success("Downloads/$SOURCE_ASSET_NAME")
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }

    suspend fun exportLogsToDownloads(
        context: Context,
        logs: List<LogEntryEntity>
    ): Result<String> = withContext(Dispatchers.IO) {
        return@withContext try {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val fileName = "aio_os_logs_$stamp.txt"
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
            val content = buildString {
                appendLine("=== AIO OS QEMU & Diagnostic Log ===")
                appendLine("Entries: ${logs.size}")
                appendLine()
                logs.forEach { entry ->
                    val ts = fmt.format(Date(entry.timestamp))
                    val vmTag = entry.vmId?.let { " [vm:$it]" } ?: ""
                    appendLine("$ts [${entry.level}] [${entry.tag}]$vmTag ${entry.message}")
                }
            }

            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext Result.failure(IllegalStateException("Could not create Downloads log file."))

            resolver.openOutputStream(uri)?.use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
            } ?: return@withContext Result.failure(IllegalStateException("Could not write log output stream."))

            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            Result.success("Downloads/$fileName")
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }
}

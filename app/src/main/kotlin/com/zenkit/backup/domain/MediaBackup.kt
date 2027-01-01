package com.zenkit.backup.domain

import java.io.InputStream
import java.security.MessageDigest

/**
 * 设备上的一张照片 / 一段视频（来自 MediaStore 查询）。
 * [sourceUri] 只在本进程内用于打开原始字节流，绝不写入备份文件。
 */
data class DeviceMediaItem(
    val displayName: String,
    val mimeType: String = "",
    val sizeBytes: Long = 0L,
    val relativePath: String = "",
    val dateModifiedMillis: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val durationMillis: Long = 0L,
    val sourceUri: String = "",
) {
    val kind: String get() = MediaKind.fromMimeType(mimeType)
}

/**
 * 照片 / 视频二进制内容来源（纯接口，便于 JVM 单测用假实现覆盖）。
 * 读取阶段用 [list] + [openItem] 生成索引；打包阶段用 [openRecord] 按索引重新定位设备文件。
 */
interface MediaAssetSource {
    fun list(): List<DeviceMediaItem>

    fun openItem(item: DeviceMediaItem): InputStream

    /** 按索引条目重新打开设备文件；设备上已找不到对应文件时返回 null。 */
    fun openRecord(record: MediaRecord): InputStream?
}

/** 归档内照片 / 视频的路径规则与清洗（防目录穿越、防非法文件名）。 */
object MediaPaths {
    const val DIR = "media/"
    private const val MAX_NAME_LENGTH = 80
    private const val MAX_RELATIVE_PATH_LENGTH = 200
    private val ILLEGAL_NAME_CHARS = charArrayOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')

    /** 归档条目路径：`media/<序号>_<清洗后的文件名>`，序号保证同名文件不冲突。 */
    fun entryName(index: Int, displayName: String): String = DIR + index + "_" + sanitizeName(displayName)

    fun isAssetPath(path: String): Boolean = path.startsWith(DIR) && path.length > DIR.length

    fun sanitizeName(name: String): String {
        val cleaned = buildString {
            for (ch in name) {
                if (ch in ILLEGAL_NAME_CHARS || ch.code < 0x20 || ch.code == 0x7F) continue
                append(ch)
            }
        }.replace("..", "").trim().trimStart('.')
        val limited = if (cleaned.length > MAX_NAME_LENGTH) cleaned.take(MAX_NAME_LENGTH) else cleaned
        return limited.ifBlank { "asset" }
    }

    /**
     * 清洗 MediaStore 的 RELATIVE_PATH：只保留合法子目录，去掉 `.` / `..` / 空段与首尾斜杠，
     * 结果以 `/` 结尾（空串表示交给 MediaStore 按类型选择默认目录）。
     */
    fun sanitizeRelativePath(path: String): String {
        val segments = path.split('/', '\\')
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "." && it != ".." }
            .map { segment -> segment.filter { ch -> ch !in ILLEGAL_NAME_CHARS && ch.code >= 0x20 } }
            .filter { it.isNotEmpty() }
        if (segments.isEmpty()) return ""
        val joined = segments.joinToString("/") + "/"
        return if (joined.length > MAX_RELATIVE_PATH_LENGTH) "" else joined
    }
}

/** 照片 / 视频判重键：同名、同大小、同目录即视为本机已存在（重复执行恢复时跳过）。 */
object MediaDedupe {
    fun key(record: MediaRecord): String =
        "${record.displayName}|${record.sizeBytes}|${MediaPaths.sanitizeRelativePath(record.relativePath)}"

    fun key(displayName: String, sizeBytes: Long, relativePath: String): String =
        "$displayName|$sizeBytes|${MediaPaths.sanitizeRelativePath(relativePath)}"
}

/** 生成照片 / 视频索引的结果。 */
sealed interface MediaIndexOutcome {
    data class Success(val records: List<MediaRecord>) : MediaIndexOutcome

    /** 用户取消：已完成的条目保留，便于上层决定续传或放弃。 */
    data class Cancelled(val records: List<MediaRecord>) : MediaIndexOutcome

    data class Failure(val message: String) : MediaIndexOutcome
}

/**
 * 照片 / 视频索引构建：逐个文件流式读取设备原始字节，只计算大小与 SHA-256，
 * 不把任何照片 / 视频内容留在内存或临时文件里（单文件峰值内存为一个缓冲区）。
 */
object MediaBackup {
    /** 单个照片 / 视频的安全上限（防异常超大文件拖垮导出）。 */
    const val MAX_ASSET_BYTES = 4L * 1024 * 1024 * 1024

    /** 一次备份中全部照片 / 视频的总体积安全上限。 */
    const val MAX_TOTAL_BYTES = 64L * 1024 * 1024 * 1024

    /** 一次备份中照片 / 视频的最大条目数。 */
    const val MAX_ASSETS = 50000

    private const val BUFFER_SIZE = 64 * 1024
    private const val HEX = "0123456789abcdef"

    /** 把已经算好的摘要转成小写十六进制（注意不能再套一层 SHA-256）。 */
    private fun hex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

    fun buildIndex(
        items: List<DeviceMediaItem>,
        open: (DeviceMediaItem) -> InputStream,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false },
    ): MediaIndexOutcome {
        if (items.size > MAX_ASSETS) {
            return MediaIndexOutcome.Failure("照片 / 视频数量超过上限（$MAX_ASSETS 个），请分批备份")
        }
        val records = ArrayList<MediaRecord>(items.size)
        var totalBytes = 0L
        val buffer = ByteArray(BUFFER_SIZE)
        for ((index, item) in items.withIndex()) {
            if (isCancelled()) return MediaIndexOutcome.Cancelled(records)
            val digest = MessageDigest.getInstance("SHA-256")
            var measured = 0L
            try {
                open(item).use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        measured += read
                        if (measured > MAX_ASSET_BYTES) {
                            return MediaIndexOutcome.Failure("单个照片 / 视频超过上限：${item.displayName}")
                        }
                        totalBytes += read
                        if (totalBytes > MAX_TOTAL_BYTES) {
                            return MediaIndexOutcome.Failure("照片 / 视频总体积超过上限，请分批备份")
                        }
                        digest.update(buffer, 0, read)
                    }
                }
            } catch (_: SecurityException) {
                return MediaIndexOutcome.Failure("读取照片 / 视频时权限被拒绝，请重新完成授权后再试")
            } catch (e: Exception) {
                return MediaIndexOutcome.Failure("读取照片 / 视频失败（${item.displayName}）：${e.message ?: "未知错误"}")
            }
            records.add(
                MediaRecord(
                    path = MediaPaths.entryName(index, item.displayName),
                    displayName = item.displayName,
                    kind = item.kind,
                    mimeType = item.mimeType,
                    sizeBytes = measured,
                    sha256 = hex(digest.digest()),
                    relativePath = MediaPaths.sanitizeRelativePath(item.relativePath),
                    dateModifiedMillis = item.dateModifiedMillis,
                    width = item.width,
                    height = item.height,
                    durationMillis = item.durationMillis,
                ),
            )
            onProgress(index + 1, items.size)
        }
        return MediaIndexOutcome.Success(records)
    }
}

/**
 * 照片 / 视频写回目标（MediaStore）。[shouldRestore] 为 false 表示本机已存在、本次跳过；
 * [open] 返回一次写入会话，写完调用 [MediaWriteSession.commit] 公开文件，
 * 失败或取消调用 [MediaWriteSession.abort] 删除半成品。
 */
interface MediaRestoreSink {
    fun shouldRestore(record: MediaRecord): Boolean

    fun open(record: MediaRecord): MediaWriteSession
}

interface MediaWriteSession {
    val output: java.io.OutputStream

    fun commit()

    fun abort()
}

/** 日历事件判重键：同一日历下标题与起止时间、全天标记一致即视为已存在。 */
object CalendarDedupe {
    fun key(event: CalendarEventRecord): String =
        "${event.calendarName}|${event.title}|${event.startMillis}|${event.endMillis}|${event.allDay}"

    fun key(calendarName: String, title: String, startMillis: Long, endMillis: Long, allDay: Boolean): String =
        "$calendarName|$title|$startMillis|$endMillis|$allDay"
}

package com.zenkit.backup.domain

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

object BackupFiles {
    /** 用户可见的保存目录名（Documents/Backup）；旧版本曾使用 [LEGACY_DIR_NAME]，读取时需兼容。 */
    const val DIR_NAME = "Backup"
    const val LEGACY_DIR_NAME = "ZenKitBackup"
    const val FILE_PREFIX = "Backup"
    const val LEGACY_FILE_PREFIX = "ZenKitBackup"
    const val EXTENSION = ".zenkitbak"

    private val fileTimeFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").withZone(ZoneId.systemDefault())
    private val displayTimeFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())

    fun generateFileName(createdAt: Long): String =
        "${FILE_PREFIX}_${fileTimeFormatter.format(Instant.ofEpochMilli(createdAt))}$EXTENSION"

    /** 新旧命名的 .zenkitbak 都视为备份文件（旧版备份文件名为 ZenKitBackup_*.zenkitbak）。 */
    fun isBackupFileName(name: String): Boolean =
        name.endsWith(EXTENSION, ignoreCase = true) && !name.startsWith(".")

    fun formatSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val units = listOf("KB", "MB", "GB")
        var value = bytes.toDouble() / 1024.0
        var index = 0
        while (value >= 1024.0 && index < units.lastIndex) {
            value /= 1024.0
            index++
        }
        return if (value >= 100.0) {
            "${value.roundToInt()} ${units[index]}"
        } else {
            String.format(Locale.ROOT, "%.1f %s", value, units[index])
        }
    }

    fun formatDateTime(epochMillis: Long): String =
        displayTimeFormatter.format(Instant.ofEpochMilli(epochMillis))

    fun shortChecksum(checksum: String, length: Int = 16): String =
        if (checksum.length <= length) checksum else checksum.take(length) + "…"
}

package com.zenkit.backup.domain

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

object BackupFiles {
    private val fileTimeFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").withZone(ZoneId.systemDefault())
    private val displayTimeFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())

    fun generateFileName(createdAt: Long): String =
        "ZenKitBackup_${fileTimeFormatter.format(Instant.ofEpochMilli(createdAt))}.zenkitbak"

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

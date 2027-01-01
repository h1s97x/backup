package com.zenkit.backup.ui

import com.zenkit.backup.domain.BackupCounts
import com.zenkit.backup.domain.BackupPermissions
import com.zenkit.backup.domain.DataType
import com.zenkit.backup.domain.ExportStage
import com.zenkit.backup.domain.RestoreSummary
import com.zenkit.backup.domain.ThemeMode

fun DataType.label(): String = when (this) {
    DataType.CONTACTS -> "联系人"
    DataType.SMS -> "短信"
    DataType.CALL_LOGS -> "通话记录"
    DataType.CALENDAR -> "日历事件"
    DataType.MEDIA -> "照片 / 视频"
}

fun DataType.detail(): String = when (this) {
    DataType.CONTACTS -> "姓名、电话、邮箱、地址、备注（vCard 3.0）"
    DataType.SMS -> "收件箱与已发送短信正文、号码与时间"
    DataType.CALL_LOGS -> "通话号码、时间、时长与类型"
    DataType.CALENDAR -> "日历事件标题、起止时间、地点与备注"
    DataType.MEDIA -> "相册中的照片与视频原文件，含所在目录与修改时间"
}

/** 权限用途说明；照片 / 视频按系统版本区分（Android 13+ 为细分媒体权限）。 */
fun DataType.permissionHint(sdkInt: Int = 0): String = when (this) {
    DataType.CONTACTS -> "读取并写入通讯录（恢复联系人时需要写入）"
    DataType.SMS -> "读取短信"
    DataType.CALL_LOGS -> "读取通话记录"
    DataType.CALENDAR -> "读取日历事件（恢复日历时需要写入）"
    DataType.MEDIA ->
        if (sdkInt >= BackupPermissions.MEDIA_PERMISSION_SPLIT_SDK) {
            "读取照片与视频（恢复时写回相册，Android 10+ 无需存储写入权限）"
        } else if (sdkInt in 1..BackupPermissions.LEGACY_STORAGE_WRITE_SDK) {
            "读取照片与视频，并写入公共媒体目录（Android 9 及以下需要存储写入权限）"
        } else {
            "读取照片与视频（恢复时写回相册，无需存储写入权限）"
        }
}

fun DataType.permissionActionHint(): String = when (this) {
    DataType.CONTACTS -> "导出备份需要读取通讯录，导入恢复需要写入通讯录。"
    DataType.SMS -> "仅用于把本机短信写入备份文件，不会修改短信。"
    DataType.CALL_LOGS -> "仅用于把本机通话记录写入备份文件，不会修改记录。"
    DataType.CALENDAR -> "导出备份需要读取日历事件，导入恢复需要写入日历事件。"
    DataType.MEDIA -> "用于把相册照片 / 视频写入备份文件，以及把备份中的照片 / 视频写回相册；不会删除或覆盖本机原有文件。"
}

/** 该类数据在本版本能否写回系统，以及原因（短信与通话记录受系统权限限制，仅导出）。 */
fun DataType.restoreHint(): String = when (this) {
    DataType.CONTACTS -> "可恢复：支持跳过或覆盖已存在联系人，并可回滚本次写入"
    DataType.CALENDAR -> "可恢复：逐条写回日历，已存在的同一事件自动跳过"
    DataType.MEDIA -> "可恢复：逐个写回相册，同名同大小同目录的文件自动跳过"
    DataType.SMS, DataType.CALL_LOGS -> "仅导出，暂不支持恢复：${exportOnlyReason.orEmpty()}"
}

fun ExportStage.label(): String = when (this) {
    ExportStage.READING_CONTACTS -> "正在读取联系人…"
    ExportStage.READING_SMS -> "正在读取短信…"
    ExportStage.READING_CALL_LOGS -> "正在读取通话记录…"
    ExportStage.READING_CALENDAR -> "正在读取日历事件…"
    ExportStage.READING_MEDIA -> "正在读取照片 / 视频…"
    ExportStage.PACKING -> "正在生成清单与校验和…"
    ExportStage.SAVING -> "正在写入备份文件…"
}

fun ExportStage.progressFraction(): Float = when (this) {
    ExportStage.READING_CONTACTS -> 0.1f
    ExportStage.READING_SMS -> 0.22f
    ExportStage.READING_CALL_LOGS -> 0.34f
    ExportStage.READING_CALENDAR -> 0.46f
    ExportStage.READING_MEDIA -> 0.66f
    ExportStage.PACKING -> 0.82f
    ExportStage.SAVING -> 0.94f
}

fun ThemeMode.label(): String = when (this) {
    ThemeMode.SYSTEM -> "跟随系统"
    ThemeMode.LIGHT -> "浅色"
    ThemeMode.DARK -> "深色"
}

/** 例：`联系人 2 · 短信 1 · 通话记录 0 · 日历事件 0 · 照片 / 视频 0`。 */
fun BackupCounts.summary(): String = listOf(
    "联系人 $contacts",
    "短信 $sms",
    "通话记录 $callLogs",
    "日历事件 $calendarEvents",
    "照片 / 视频 $media",
).joinToString(" · ")

/** 导入页「本次恢复范围」说明：如实列出可写回、缺写回权限与仅导出的类型。 */
fun restoreScopeDescription(counts: BackupCounts, blocked: List<DataType>): String {
    val writable = DataType.entries.filter { it.restorable && counts.get(it) > 0 }
    val exportOnly = DataType.entries.filter { !it.restorable && counts.get(it) > 0 }
    return buildString {
        if (writable.isEmpty()) {
            append("该备份没有可写回本机的条目。")
        } else {
            append("可写回本机：")
            append(writable.joinToString("、") { "${it.label()} ${counts.get(it)} 条" })
            append("。")
        }
        if (blocked.isNotEmpty()) {
            append("\n")
            append(blocked.joinToString("、") { it.label() })
            append("缺少写回权限，请先到权限引导中授权。")
        }
        if (exportOnly.isNotEmpty()) {
            append("\n")
            append(exportOnly.joinToString("、") { it.label() })
            append("仅导出，暂不支持恢复：")
            append(exportOnly.mapNotNull { it.exportOnlyReason }.distinct().joinToString("；"))
            append("。")
        }
    }
}

/** 日历 / 照片视频写回结果的单行汇总，例：`日历事件：共 4 条，新增 3 条，跳过 1 条已存在`。 */
fun additionalChannelLine(label: String, summary: RestoreSummary): String = buildString {
    append("$label：共 ${summary.total} 条，新增 ${summary.succeeded} 条")
    if (summary.skipped > 0) append("，跳过 ${summary.skipped} 条已存在")
    if (summary.failed > 0) append("，失败 ${summary.failed} 条")
    if (summary.cancelled) append("（已取消，其余未处理）")
}

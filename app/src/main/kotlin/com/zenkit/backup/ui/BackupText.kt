package com.zenkit.backup.ui

import com.zenkit.backup.domain.BackupCounts
import com.zenkit.backup.domain.DataType
import com.zenkit.backup.domain.ExportStage
import com.zenkit.backup.domain.ThemeMode

fun DataType.label(): String = when (this) {
    DataType.CONTACTS -> "联系人"
    DataType.SMS -> "短信"
    DataType.CALL_LOGS -> "通话记录"
    DataType.CALENDAR -> "日历事件"
}

fun DataType.detail(): String = when (this) {
    DataType.CONTACTS -> "姓名、电话、邮箱、地址、备注（vCard 3.0）"
    DataType.SMS -> "收件箱与已发送短信正文、号码与时间"
    DataType.CALL_LOGS -> "通话号码、时间、时长与类型"
    DataType.CALENDAR -> "日历事件标题、起止时间、地点与备注"
}

fun DataType.permissionHint(): String = when (this) {
    DataType.CONTACTS -> "读取并写入通讯录（恢复联系人时需要写入）"
    DataType.SMS -> "读取短信"
    DataType.CALL_LOGS -> "读取通话记录"
    DataType.CALENDAR -> "读取日历事件"
}

fun DataType.permissionActionHint(): String = when (this) {
    DataType.CONTACTS -> "导出备份需要读取通讯录，导入恢复需要写入通讯录。"
    DataType.SMS -> "仅用于把本机短信写入备份文件，不会修改短信。"
    DataType.CALL_LOGS -> "仅用于把本机通话记录写入备份文件，不会修改记录。"
    DataType.CALENDAR -> "仅用于把本机日历事件写入备份文件，不会修改日历。"
}

fun ExportStage.label(): String = when (this) {
    ExportStage.READING_CONTACTS -> "正在读取联系人…"
    ExportStage.READING_SMS -> "正在读取短信…"
    ExportStage.READING_CALL_LOGS -> "正在读取通话记录…"
    ExportStage.READING_CALENDAR -> "正在读取日历事件…"
    ExportStage.PACKING -> "正在生成清单与校验和…"
    ExportStage.SAVING -> "正在写入备份文件…"
}

fun ExportStage.progressFraction(): Float = when (this) {
    ExportStage.READING_CONTACTS -> 0.12f
    ExportStage.READING_SMS -> 0.3f
    ExportStage.READING_CALL_LOGS -> 0.46f
    ExportStage.READING_CALENDAR -> 0.62f
    ExportStage.PACKING -> 0.8f
    ExportStage.SAVING -> 0.94f
}

fun ThemeMode.label(): String = when (this) {
    ThemeMode.SYSTEM -> "跟随系统"
    ThemeMode.LIGHT -> "浅色"
    ThemeMode.DARK -> "深色"
}

/** 例：`联系人 2 · 短信 1 · 通话记录 0 · 日历事件 0`；未选中的类型不展示。 */
fun BackupCounts.summary(): String = listOf(
    "联系人 $contacts",
    "短信 $sms",
    "通话记录 $callLogs",
    "日历事件 $calendarEvents",
).joinToString(" · ")

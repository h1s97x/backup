package com.zenkit.backup.ui

import com.zenkit.backup.domain.BackupCounts
import com.zenkit.backup.domain.DataType
import com.zenkit.backup.domain.ExportStage
import com.zenkit.backup.domain.RestoreSummary
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 界面文案：类型标签、权限与恢复能力说明、恢复范围与写回结果汇总。 */
class BackupTextTest {

    @Test
    fun everyTypeHasLabelDetailAndHints() {
        for (type in DataType.entries) {
            assertTrue(type.label().isNotBlank(), type.key)
            assertTrue(type.detail().isNotBlank(), type.key)
            assertTrue(type.permissionHint().isNotBlank(), type.key)
            assertTrue(type.permissionActionHint().isNotBlank(), type.key)
            assertTrue(type.restoreHint().isNotBlank(), type.key)
        }
        assertEquals("照片 / 视频", DataType.MEDIA.label())
        assertEquals("日历事件", DataType.CALENDAR.label())
    }

    @Test
    fun exportOnlyTypesStateReasonInRestoreHint() {
        for (type in listOf(DataType.SMS, DataType.CALL_LOGS)) {
            val hint = type.restoreHint()
            assertTrue(hint.startsWith("仅导出，暂不支持恢复："), hint)
            assertTrue(hint.contains(type.exportOnlyReason!!), hint)
        }
        assertTrue(DataType.SMS.restoreHint().contains("默认短信应用"))
        assertTrue(DataType.CALL_LOGS.restoreHint().contains("WRITE_CALL_LOG"))
        for (type in listOf(DataType.CONTACTS, DataType.CALENDAR, DataType.MEDIA)) {
            assertTrue(type.restoreHint().startsWith("可恢复："), type.restoreHint())
        }
    }

    @Test
    fun mediaPermissionHintFollowsSdkVersion() {
        val modern = DataType.MEDIA.permissionHint(33)
        assertTrue(modern.contains("Android 10+ 无需存储写入权限"), modern)
        val legacy = DataType.MEDIA.permissionHint(28)
        assertTrue(legacy.contains("Android 9 及以下需要存储写入权限"), legacy)
        val middle = DataType.MEDIA.permissionHint(30)
        assertTrue(middle.contains("无需存储写入权限"), middle)
        assertEquals(DataType.MEDIA.permissionHint(0), middle)
    }

    @Test
    fun exportStageLabelsAndFractionsAreOrdered() {
        val stages = ExportStage.entries
        for (stage in stages) {
            assertTrue(stage.label().isNotBlank(), stage.name)
        }
        assertEquals("正在读取照片 / 视频…", ExportStage.READING_MEDIA.label())
        val fractions = stages.map { it.progressFraction() }
        assertEquals(fractions.sorted(), fractions)
        assertTrue(fractions.all { it > 0f && it < 1f })
        assertEquals(0.66f, ExportStage.READING_MEDIA.progressFraction())
    }

    @Test
    fun countsSummaryIncludesMedia() {
        assertEquals(
            "联系人 2 · 短信 1 · 通话记录 0 · 日历事件 3 · 照片 / 视频 4",
            BackupCounts(contacts = 2, sms = 1, callLogs = 0, calendarEvents = 3, media = 4).summary(),
        )
        assertEquals("联系人 0 · 短信 0 · 通话记录 0 · 日历事件 0 · 照片 / 视频 0", BackupCounts().summary())
    }

    @Test
    fun restoreScopeDescriptionListsWritableBlockedAndExportOnly() {
        val counts = BackupCounts(contacts = 2, sms = 1, callLogs = 1, calendarEvents = 3, media = 4)
        val text = restoreScopeDescription(counts, listOf(DataType.CALENDAR))
        assertTrue(text.startsWith("可写回本机："), text)
        assertTrue(text.contains("联系人 2 条"), text)
        assertTrue(text.contains("照片 / 视频 4 条"), text)
        // 缺权限的日历仍列在可写回里，同时单独提示去授权。
        assertTrue(text.contains("日历事件 3 条"), text)
        assertTrue(text.contains("日历事件缺少写回权限，请先到权限引导中授权。"), text)
        assertTrue(text.contains("短信、通话记录仅导出，暂不支持恢复："), text)
        assertTrue(text.contains("默认短信应用"), text)
        assertTrue(text.contains("WRITE_CALL_LOG"), text)
    }

    @Test
    fun restoreScopeDescriptionWithoutWritableEntries() {
        val text = restoreScopeDescription(BackupCounts(sms = 2, callLogs = 1), emptyList())
        assertTrue(text.startsWith("该备份没有可写回本机的条目。"), text)
        assertTrue(text.contains("短信、通话记录仅导出"), text)
        assertEquals("该备份没有可写回本机的条目。", restoreScopeDescription(BackupCounts(), emptyList()))
    }

    @Test
    fun restoreScopeDescriptionWithoutBlockedOrExportOnly() {
        val text = restoreScopeDescription(BackupCounts(contacts = 1, media = 2), emptyList())
        assertEquals("可写回本机：联系人 1 条、照片 / 视频 2 条。", text)
    }

    @Test
    fun additionalChannelLineSummarizesEachOutcome() {
        assertEquals(
            "日历事件：共 4 条，新增 3 条，跳过 1 条已存在",
            additionalChannelLine("日历事件", RestoreSummary(total = 4, succeeded = 3, failed = 0, skipped = 1)),
        )
        assertEquals(
            "照片 / 视频：共 5 条，新增 2 条，跳过 1 条已存在，失败 2 条",
            additionalChannelLine("照片 / 视频", RestoreSummary(total = 5, succeeded = 2, failed = 2, skipped = 1)),
        )
        assertEquals(
            "照片 / 视频：共 3 条，新增 1 条（已取消，其余未处理）",
            additionalChannelLine("照片 / 视频", RestoreSummary(total = 3, succeeded = 1, failed = 0, cancelled = true)),
        )
        assertEquals("日历事件：共 0 条，新增 0 条", additionalChannelLine("日历事件", RestoreSummary(0, 0, 0)))
    }
}

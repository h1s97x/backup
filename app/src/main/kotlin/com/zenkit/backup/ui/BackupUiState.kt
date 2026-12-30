package com.zenkit.backup.ui

import com.zenkit.backup.domain.BackupSelection
import com.zenkit.backup.domain.BackupSettings
import com.zenkit.backup.domain.DataType
import com.zenkit.backup.domain.ExportResult
import com.zenkit.backup.domain.ExportStage
import com.zenkit.backup.domain.HistoryEntry
import com.zenkit.backup.domain.ImportPreview
import com.zenkit.backup.domain.RestoreStrategy
import com.zenkit.backup.domain.RestoreSummary
import com.zenkit.backup.domain.UiMessage

data class BackupUiState(
    val settings: BackupSettings = BackupSettings(),
    val selection: BackupSelection = BackupSelection(),
    val permissions: Map<DataType, Boolean> = DataType.entries.associateWith { false },
    val exporting: Boolean = false,
    val exportStage: ExportStage? = null,
    val exportResult: ExportResult? = null,
    val history: List<HistoryEntry> = emptyList(),
    val historyLoading: Boolean = false,
    val inspecting: Boolean = false,
    val importPreview: ImportPreview? = null,
    val importError: String? = null,
    /** 当前选中的备份已加密，等待用户输入密码解锁。 */
    val importNeedsPassword: Boolean = false,
    /** 导入密码校验错误提示（如密码错误或未输入）。 */
    val importPasswordError: String? = null,
    val restoring: Boolean = false,
    /** 恢复进行中的进度（已处理条数 / 总条数），未在恢复时为 null。 */
    val restoreProgress: RestoreProgress? = null,
    /** 用户已点击「取消恢复」，等待当前条目处理完即停止。 */
    val restoreCancelRequested: Boolean = false,
    val restoreSummary: RestoreSummary? = null,
    /** 本机已存在联系人的处理方式：跳过或覆盖更新。 */
    val restoreStrategy: RestoreStrategy = RestoreStrategy.SKIP_EXISTING,
    val message: UiMessage? = null,
) {
    val hasSelection: Boolean
        get() = selection.hasAny

    val missingSelected: List<DataType>
        get() = DataType.entries.filter { selection.isSelected(it) && permissions[it] != true }

    val grantedCount: Int
        get() = DataType.entries.count { permissions[it] == true }

    val totalPermissions: Int
        get() = DataType.entries.size

    val contactsReady: Boolean
        get() = permissions[DataType.CONTACTS] == true
}

data class RestoreProgress(val done: Int, val total: Int) {
    val fraction: Float
        get() = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
}

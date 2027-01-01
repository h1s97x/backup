package com.zenkit.backup.ui

import com.zenkit.backup.domain.AdditionalRestoreResult
import com.zenkit.backup.domain.BackupSelection
import com.zenkit.backup.domain.BackupSettings
import com.zenkit.backup.domain.BackupTask
import com.zenkit.backup.domain.BackupVerification
import com.zenkit.backup.domain.DataType
import com.zenkit.backup.domain.ExportCheckpoint
import com.zenkit.backup.domain.ExportResult
import com.zenkit.backup.domain.ExportStage
import com.zenkit.backup.domain.HistoryEntry
import com.zenkit.backup.domain.ImportPreview
import com.zenkit.backup.domain.RestorePlan
import com.zenkit.backup.domain.RestoreStrategy
import com.zenkit.backup.domain.RestoreSummary
import com.zenkit.backup.domain.RestoreTaskState
import com.zenkit.backup.domain.RollbackSummary
import com.zenkit.backup.domain.UiMessage

data class BackupUiState(
    val settings: BackupSettings = BackupSettings(),
    val selection: BackupSelection = BackupSelection(),
    /** 本机系统 API 级别：照片 / 视频权限按版本区分，0 表示未知。 */
    val sdkInt: Int = 0,
    val permissions: Map<DataType, Boolean> = DataType.entries.associateWith { false },
    /** 写回系统所需权限是否齐备（日历需 WRITE_CALENDAR，旧系统照片 / 视频需 WRITE_EXTERNAL_STORAGE）。 */
    val restorePermissions: Map<DataType, Boolean> = DataType.entries.associateWith { false },
    val exporting: Boolean = false,
    val exportStage: ExportStage? = null,
    val exportResult: ExportResult? = null,
    /** 当前导出任务（各阶段进度与已完成 / 失败 / 取消状态）；未开始时为 null。 */
    val exportTask: BackupTask? = null,
    /** 用户已点击「取消备份」，等待当前步骤结束后停止。 */
    val exportCancelRequested: Boolean = false,
    /** 上次未完成、可续传的导出检查点（启动时从网关读取）。 */
    val pendingExport: ExportCheckpoint? = null,
    val history: List<HistoryEntry> = emptyList(),
    val historyLoading: Boolean = false,
    /** 正在校验完整性的历史备份 id；未在历史校验时为 null。 */
    val verifyingBackupId: String? = null,
    /** 历史备份一键校验结果（按备份 id 保存，刷新历史或删除后清理）。 */
    val historyVerifications: Map<String, HistoryVerification> = emptyMap(),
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
    /** 恢复预演结果：逐条列出将新增 / 覆盖 / 跳过 / 冲突的条目，用户确认后才执行。 */
    val restorePlan: RestorePlan? = null,
    /** 正在生成恢复预演。 */
    val restorePlanLoading: Boolean = false,
    /** 当前恢复任务（阶段进度与状态）；未开始时为 null。 */
    val restoreTask: BackupTask? = null,
    /** 可单独重试的失败条数（不丢已完成部分）。 */
    val restoreRetryable: Int = 0,
    /** 是否可回滚本次恢复（存在回滚日志）。 */
    val restoreRollbackAvailable: Boolean = false,
    /** 正在回滚本次恢复。 */
    val rollingBack: Boolean = false,
    /** 用户已点击「取消回滚」。 */
    val rollbackCancelRequested: Boolean = false,
    /** 最近一次回滚结果。 */
    val rollbackSummary: RollbackSummary? = null,
    /** 上次恢复任务的持久化状态（用于续跑、重试失败项与回滚）。 */
    val pendingRestore: RestoreTaskState? = null,
    /** 本机已存在联系人的处理方式：跳过或覆盖更新。 */
    val restoreStrategy: RestoreStrategy = RestoreStrategy.SKIP_EXISTING,
    /** 正在写回日历事件 / 照片视频（联系人之外的独立通道）。 */
    val additionalRestoring: Boolean = false,
    /** 日历 / 照片视频写回进度；未在进行时为 null。 */
    val additionalProgress: RestoreProgress? = null,
    /** 用户已点击「取消写回」，等待当前条目处理完即停止。 */
    val additionalCancelRequested: Boolean = false,
    /** 最近一次日历 / 照片视频写回结果。 */
    val additionalRestore: AdditionalRestoreResult? = null,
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

    /** 恢复前的备份校验信息（条目清单、大小与校验和），由导入校验结果生成。 */
    val importVerification: BackupVerification?
        get() = importPreview?.let { BackupVerification.fromPreview(it) }

    /** 备份完成后的校验信息（条目清单、大小与校验和），可在恢复前核对。 */
    val exportVerification: BackupVerification?
        get() = (exportResult as? ExportResult.Success)?.info?.verification

    /** 未完成的导出检查点是否与当前勾选项一致（不一致时续传会重新读取）。 */
    val pendingExportMatchesSelection: Boolean
        get() = pendingExport?.matches(selection) == true

    /** 是否存在可回滚的恢复记录（当前会话或上次持久化状态）。 */
    val rollbackAvailable: Boolean
        get() = restoreRollbackAvailable || pendingRestore?.rollbackAvailable == true

    /** 是否存在可重试的失败项（当前会话或上次持久化状态）。 */
    val retryableCount: Int
        get() = maxOf(restoreRetryable, pendingRestore?.retryableCount ?: 0)

    /** 是否有任何恢复 / 写回 / 回滚正在进行（用于统一禁用重复操作）。 */
    val restoreInProgress: Boolean
        get() = restoring || additionalRestoring || rollingBack

    /** 已校验备份中可写回、且权限齐备的非联系人类型（日历事件、照片 / 视频）。 */
    val additionalReady: List<DataType>
        get() = DataType.entries.filter {
            it != DataType.CONTACTS && it.restorable &&
                (importPreview?.payload?.count(it) ?: 0) > 0 &&
                restorePermissions[it] == true
        }

    /** 已校验备份中可写回、但权限不足的非联系人类型。 */
    val additionalBlocked: List<DataType>
        get() = DataType.entries.filter {
            it != DataType.CONTACTS && it.restorable &&
                (importPreview?.payload?.count(it) ?: 0) > 0 &&
                restorePermissions[it] != true
        }

    /** 已校验备份中仅导出、本版本无法写回的类型（短信、通话记录）。 */
    val exportOnlyTypes: List<DataType>
        get() = DataType.entries.filter {
            !it.restorable && (importPreview?.payload?.count(it) ?: 0) > 0
        }

    /** 本次可写回的非联系人条目总数（日历事件 + 照片 / 视频）。 */
    val additionalTotal: Int
        get() = additionalReady.sumOf { importPreview?.payload?.count(it) ?: 0 }
}

data class RestoreProgress(val done: Int, val total: Int) {
    val fraction: Float
        get() = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
}

/** 历史备份一键校验的结果状态。 */
enum class HistoryVerificationStatus {
    /** 逐文件校验与清单交叉校验均通过。 */
    PASSED,

    /** 文件损坏、格式非法或无法读取。 */
    FAILED,

    /** 加密备份：无密码时无法校验，需要进入导入页输入密码。 */
    LOCKED,
}

/** 历史备份一键校验的结果：状态、短标签与说明文字。 */
data class HistoryVerification(
    val status: HistoryVerificationStatus,
    val label: String,
    val detail: String,
)

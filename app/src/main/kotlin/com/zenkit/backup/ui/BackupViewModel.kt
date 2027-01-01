package com.zenkit.backup.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.zenkit.backup.domain.AdditionalRestoreResult
import com.zenkit.backup.domain.BackupCrypto
import com.zenkit.backup.domain.BackupFiles
import com.zenkit.backup.domain.BackupGateway
import com.zenkit.backup.domain.BackupSelection
import com.zenkit.backup.domain.BackupSettings
import com.zenkit.backup.domain.DataType
import com.zenkit.backup.domain.ExportResult
import com.zenkit.backup.domain.HistoryEntry
import com.zenkit.backup.domain.InspectResult
import com.zenkit.backup.domain.RestoreOptions
import com.zenkit.backup.domain.RestorePlan
import com.zenkit.backup.domain.RestoreStrategy
import com.zenkit.backup.domain.RestoreSummary
import com.zenkit.backup.domain.RollbackSummary
import com.zenkit.backup.domain.SettingsStore
import com.zenkit.backup.domain.ThemeMode
import com.zenkit.backup.domain.UiMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

class BackupViewModel(
    private val gateway: BackupGateway,
    private val settingsStore: SettingsStore,
    scope: CoroutineScope? = null,
    private val savedState: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {

    private val workScope: CoroutineScope = scope ?: viewModelScope
    private var messageCounter = 0L

    @Volatile
    private var cancelRestoreRequested = false

    @Volatile
    private var cancelExportRequested = false

    @Volatile
    private var cancelRollbackRequested = false

    @Volatile
    private var cancelAdditionalRequested = false

    /**
     * 已校验加密备份的解锁密码：只在内存中透传给写回通道，绝不写入 SavedStateHandle。
     * 进程被回收后丢失，用户需重新输入密码校验（与「密码不持久化」的既有约定一致）。
     */
    @Volatile
    private var importPassword: String? = null

    private val historyRequestId = AtomicLong(0)
    private val inspectRequestId = AtomicLong(0)
    private val planRequestId = AtomicLong(0)

    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<BackupUiState> = _state.asStateFlow()

    init {
        refreshHistory()
        refreshPendingTasks()
        restoreInspectedBackup()
    }

    private fun initialState(): BackupUiState {
        val settings = settingsStore.load()
        val defaults = settings.defaultSelection()
        val selection = BackupSelection(
            contacts = savedState.get<Boolean>(KEY_SELECTION_CONTACTS) ?: defaults.contacts,
            sms = savedState.get<Boolean>(KEY_SELECTION_SMS) ?: defaults.sms,
            callLogs = savedState.get<Boolean>(KEY_SELECTION_CALL_LOGS) ?: defaults.callLogs,
            calendar = savedState.get<Boolean>(KEY_SELECTION_CALENDAR) ?: defaults.calendar,
            media = savedState.get<Boolean>(KEY_SELECTION_MEDIA) ?: defaults.media,
        )
        val strategy = savedState.get<String>(KEY_RESTORE_STRATEGY)
            ?.let { name -> RestoreStrategy.entries.firstOrNull { it.name == name } }
            ?: RestoreStrategy.SKIP_EXISTING
        val inspectedId = savedState.get<String>(KEY_INSPECTED_BACKUP_ID)
        return BackupUiState(
            settings = settings,
            selection = selection,
            sdkInt = gateway.deviceSdkInt(),
            permissions = readPermissions(),
            restorePermissions = readRestorePermissions(),
            restoreStrategy = strategy,
            restoreSummary = if (inspectedId.isNullOrBlank()) null else readPersistedSummary(),
        )
    }

    private fun persistSelection(selection: BackupSelection) {
        savedState[KEY_SELECTION_CONTACTS] = selection.contacts
        savedState[KEY_SELECTION_SMS] = selection.sms
        savedState[KEY_SELECTION_CALL_LOGS] = selection.callLogs
        savedState[KEY_SELECTION_CALENDAR] = selection.calendar
        savedState[KEY_SELECTION_MEDIA] = selection.media
    }

    private fun persistSummary(summary: RestoreSummary?) {
        if (summary == null) {
            savedState.remove<Boolean>(KEY_SUMMARY_PRESENT)
            savedState.remove<Int>(KEY_SUMMARY_TOTAL)
            savedState.remove<Int>(KEY_SUMMARY_SUCCEEDED)
            savedState.remove<Int>(KEY_SUMMARY_FAILED)
            savedState.remove<Int>(KEY_SUMMARY_SKIPPED)
            savedState.remove<Int>(KEY_SUMMARY_UPDATED)
            savedState.remove<Boolean>(KEY_SUMMARY_CANCELLED)
            savedState.remove<ArrayList<String>>(KEY_SUMMARY_FAILURES)
            return
        }
        savedState[KEY_SUMMARY_PRESENT] = true
        savedState[KEY_SUMMARY_TOTAL] = summary.total
        savedState[KEY_SUMMARY_SUCCEEDED] = summary.succeeded
        savedState[KEY_SUMMARY_FAILED] = summary.failed
        savedState[KEY_SUMMARY_SKIPPED] = summary.skipped
        savedState[KEY_SUMMARY_UPDATED] = summary.updated
        savedState[KEY_SUMMARY_CANCELLED] = summary.cancelled
        savedState[KEY_SUMMARY_FAILURES] = ArrayList(summary.failures)
    }

    private fun readPersistedSummary(): RestoreSummary? {
        if (savedState.get<Boolean>(KEY_SUMMARY_PRESENT) != true) return null
        val failures: List<String> = savedState.get<ArrayList<String>>(KEY_SUMMARY_FAILURES)?.toList() ?: emptyList()
        return RestoreSummary(
            total = savedState.get<Int>(KEY_SUMMARY_TOTAL) ?: 0,
            succeeded = savedState.get<Int>(KEY_SUMMARY_SUCCEEDED) ?: 0,
            failed = savedState.get<Int>(KEY_SUMMARY_FAILED) ?: 0,
            failures = failures,
            skipped = savedState.get<Int>(KEY_SUMMARY_SKIPPED) ?: 0,
            updated = savedState.get<Int>(KEY_SUMMARY_UPDATED) ?: 0,
            cancelled = savedState.get<Boolean>(KEY_SUMMARY_CANCELLED) ?: false,
        )
    }

    /** 进程被回收重建后恢复上次校验过的备份预览与恢复汇总（重新校验文件内容）。 */
    private fun restoreInspectedBackup() {
        val id = savedState.get<String>(KEY_INSPECTED_BACKUP_ID)
        if (!id.isNullOrBlank()) {
            beginInspect(id, preserveSummary = true)
        }
    }

    private fun readPermissions(): Map<DataType, Boolean> =
        DataType.entries.associateWith { gateway.isPermissionGranted(it) }

    private fun readRestorePermissions(): Map<DataType, Boolean> =
        DataType.entries.associateWith { gateway.isRestorePermissionGranted(it) }

    fun refreshPermissions() {
        _state.update {
            it.copy(
                sdkInt = gateway.deviceSdkInt(),
                permissions = readPermissions(),
                restorePermissions = readRestorePermissions(),
            )
        }
    }

    fun onResume() {
        refreshPermissions()
    }

    /** 读取可续传的导出检查点与上次恢复任务的持久化状态（启动时与每次任务结束后调用）。 */
    fun refreshPendingTasks() {
        workScope.launch {
            val pendingExport = try {
                gateway.pendingExportTask()
            } catch (_: Exception) {
                null
            }
            val pendingRestore = try {
                gateway.pendingRestoreTask()
            } catch (_: Exception) {
                null
            }
            _state.update { it.copy(pendingExport = pendingExport, pendingRestore = pendingRestore) }
        }
    }

    fun toggleType(type: DataType, enabled: Boolean) {
        val updated = _state.value.selection.with(type, enabled)
        persistSelection(updated)
        _state.update { it.copy(selection = updated) }
    }

    fun setThemeMode(mode: ThemeMode) {
        updateSettings { it.copy(themeMode = mode) }
    }

    /** 开关 Material You 动态取色（Android 12 以下由界面禁用，这里只负责持久化）。 */
    fun setDynamicColor(enabled: Boolean) {
        updateSettings { it.copy(dynamicColor = enabled) }
    }

    fun setDefaultExport(type: DataType, enabled: Boolean) {
        val updatedSelection = _state.value.selection.with(type, enabled)
        persistSelection(updatedSelection)
        updateSettings { settings ->
            when (type) {
                DataType.CONTACTS -> settings.copy(defaultContacts = enabled)
                DataType.SMS -> settings.copy(defaultSms = enabled)
                DataType.CALL_LOGS -> settings.copy(defaultCallLogs = enabled)
                DataType.CALENDAR -> settings.copy(defaultCalendar = enabled)
                DataType.MEDIA -> settings.copy(defaultMedia = enabled)
            }
        }
        _state.update { it.copy(selection = updatedSelection) }
    }

    private fun updateSettings(transform: (BackupSettings) -> BackupSettings) {
        val current = _state.value.settings
        val updated = transform(current)
        if (updated != current) {
            settingsStore.save(updated)
            _state.update { it.copy(settings = updated) }
        }
    }

    /**
     * 返回 true 表示已开始导出；权限未齐时只提示并返回 false（由界面引导到权限页）。
     * 导出走任务化通道：阶段进度实时上报，取消或失败后已完成的条目保留在检查点里，
     * 下次导出时校验通过即复用（不再重新读取设备数据）。
     */
    fun startExport(password: String? = null): Boolean {
        val snapshot = _state.value
        if (snapshot.exporting) return false
        if (!snapshot.hasSelection) {
            postMessage("请至少选择一项要备份的数据")
            return false
        }
        if (password != null) {
            val error = BackupCrypto.validatePassword(password)
            if (error != null) {
                postMessage(error)
                return false
            }
        }
        val missing = snapshot.missingSelected
        if (missing.isNotEmpty()) {
            postMessage("还有 ${missing.size} 项数据未授权（${missing.joinToString("、") { typeLabel(it) }}），请先在权限引导中完成授权")
            return false
        }
        cancelExportRequested = false
        _state.update {
            it.copy(
                exporting = true,
                exportStage = null,
                exportResult = null,
                exportTask = null,
                exportCancelRequested = false,
            )
        }
        workScope.launch {
            val result = try {
                gateway.exportTask(
                    selection = snapshot.selection,
                    password = password,
                    onProgress = { stage -> _state.update { it.copy(exportStage = stage) } },
                    onTaskUpdate = { task -> _state.update { it.copy(exportTask = task) } },
                    isCancelled = { cancelExportRequested },
                )
            } catch (e: Exception) {
                ExportResult.Failure("备份失败：${e.message ?: "未知错误"}")
            }
            cancelExportRequested = false
            _state.update {
                it.copy(
                    exporting = false,
                    exportStage = null,
                    exportResult = result,
                    exportCancelRequested = false,
                )
            }
            when (result) {
                is ExportResult.Success -> {
                    val suffix = if (result.info.encrypted) "（已加密）" else ""
                    postMessage("备份完成：${result.info.fileName}$suffix")
                    refreshHistory()
                }
                is ExportResult.Failure -> postMessage(result.message)
                is ExportResult.Cancelled -> postMessage(result.message)
            }
            refreshPendingTasks()
        }
        return true
    }

    /** 请求取消正在进行的备份：当前步骤结束后停止，已完成的条目保留在检查点里等待续传。 */
    fun cancelExport() {
        if (!_state.value.exporting || cancelExportRequested) return
        cancelExportRequested = true
        _state.update { it.copy(exportCancelRequested = true) }
    }

    /** 放弃未完成的导出检查点与续传暂存文件（不再续传）。 */
    fun discardExportTask() {
        if (_state.value.exporting) return
        workScope.launch {
            val ok = try {
                gateway.discardExportTask()
            } catch (_: Exception) {
                false
            }
            if (ok) {
                _state.update { it.copy(pendingExport = null) }
                postMessage("已放弃未完成的备份任务，暂存文件已清理")
            } else {
                postMessage("当前没有可放弃的备份任务")
            }
        }
    }

    /** 刷新备份历史；并发多次刷新时只采纳最后一次请求的结果，避免较早的慢请求覆盖新列表。 */
    fun refreshHistory() {
        val requestId = historyRequestId.incrementAndGet()
        _state.update { it.copy(historyLoading = true) }
        workScope.launch {
            val history = try {
                gateway.listHistory()
            } catch (_: Exception) {
                emptyList()
            }
            if (requestId != historyRequestId.get()) return@launch
            _state.update { state ->
                val ids = history.map { entry -> entry.id }.toSet()
                state.copy(
                    history = history,
                    historyLoading = false,
                    verifyingBackupId = state.verifyingBackupId?.takeIf { id -> id in ids },
                    historyVerifications = state.historyVerifications.filterKeys { id -> id in ids },
                )
            }
        }
    }

    /**
     * 一键校验历史备份的完整性（逐文件 SHA-256 与清单交叉校验，不进入导入流程，不改动导入状态）。
     * 恢复进行中、正在导入校验或已有历史校验在途时不发起；加密备份无密码时只能提示进入导入页解锁校验。
     * 返回 false 表示未发起。
     */
    fun verifyHistoryBackup(entry: HistoryEntry): Boolean {
        val snapshot = _state.value
        if (snapshot.restoreInProgress) {
            postMessage(restoreBusyMessage(snapshot))
            return false
        }
        if (snapshot.inspecting || snapshot.verifyingBackupId != null) {
            postMessage("正在校验备份，请稍候")
            return false
        }
        _state.update { it.copy(verifyingBackupId = entry.id) }
        workScope.launch {
            val result = try {
                gateway.inspect(entry.id, null)
            } catch (e: Exception) {
                InspectResult.Failure("无法读取备份文件：${e.message ?: "未知错误"}")
            }
            // 刷新历史移除了该备份（或已被新的校验取代）时丢弃结果
            if (_state.value.verifyingBackupId != entry.id) return@launch
            val verification = historyVerificationOf(result)
            _state.update { state ->
                state.copy(
                    verifyingBackupId = null,
                    historyVerifications = state.historyVerifications + (entry.id to verification),
                )
            }
            postMessage(
                when (verification.status) {
                    HistoryVerificationStatus.PASSED -> "备份校验通过：${entry.fileName}"
                    HistoryVerificationStatus.LOCKED -> "该备份已加密，请进入导入页输入密码后校验"
                    HistoryVerificationStatus.FAILED -> "备份校验失败：${verification.detail}"
                },
            )
        }
        return true
    }

    internal fun historyVerificationOf(result: InspectResult): HistoryVerification = when (result) {
        is InspectResult.Success -> {
            val preview = result.preview
            HistoryVerification(
                status = HistoryVerificationStatus.PASSED,
                label = "校验通过",
                detail = "共 ${preview.counts.total} 条 · ${BackupFiles.formatSize(preview.sizeBytes)}",
            )
        }
        InspectResult.NeedsPassword -> HistoryVerification(
            status = HistoryVerificationStatus.LOCKED,
            label = "已加密",
            detail = "需进入导入页输入密码后校验",
        )
        is InspectResult.Failure -> HistoryVerification(
            status = HistoryVerificationStatus.FAILED,
            label = "校验失败",
            detail = result.message,
        )
    }

    /** 重命名历史备份（仅改文件名）。返回 false 表示未提交（输入无效或名称未变化）。 */
    fun renameBackup(entry: HistoryEntry, input: String): Boolean {
        val normalized = BackupFiles.normalizeBackupFileName(input)
        if (normalized == null) {
            postMessage("文件名无效，请输入中文、字母或数字")
            return false
        }
        if (normalized == entry.fileName) {
            postMessage("文件名未变化")
            return false
        }
        workScope.launch {
            val ok = try {
                gateway.renameBackup(entry.id, normalized)
            } catch (_: Exception) {
                false
            }
            if (ok) {
                postMessage("已重命名为：$normalized")
                refreshHistory()
            } else {
                postMessage("重命名失败，请检查是否已有同名备份后重试")
            }
        }
        return true
    }

    /** 删除历史备份文件（不影响系统里的原始数据）。 */
    fun deleteBackup(entry: HistoryEntry) {
        workScope.launch {
            val ok = try {
                gateway.deleteBackup(entry.id)
            } catch (_: Exception) {
                false
            }
            if (ok) {
                postMessage("已删除：${entry.fileName}")
                refreshHistory()
            } else {
                postMessage("删除失败，请稍后重试")
            }
        }
    }

    /**
     * 读取并校验备份文件。恢复联系人进行中时忽略切换，避免清掉当前进度与结果；
     * 连续选择多个文件时只采纳最后一次校验结果。
     */
    fun inspectBackup(id: String) {
        if (id.isBlank()) return
        if (_state.value.restoreInProgress) {
            postMessage(restoreBusyMessage(_state.value))
            return
        }
        beginInspect(id, preserveSummary = false)
    }

    /** 恢复前再次校验当前备份（保留恢复策略与上次汇总）；返回 false 表示未发起校验。 */
    fun reverifyBackup(): Boolean {
        val id = savedState.get<String>(KEY_INSPECTED_BACKUP_ID)
        if (id.isNullOrBlank()) {
            postMessage("请先选择要导入的备份文件")
            return false
        }
        if (_state.value.restoreInProgress) {
            postMessage(restoreBusyMessage(_state.value))
            return false
        }
        if (_state.value.inspecting) return false
        beginInspect(id, preserveSummary = true)
        return true
    }

    /**
     * 提交加密备份的解锁密码：读取保存的待校验备份 id 并以密码重新校验；
     * 密码为空时仅提示，不发起网关调用。返回 false 表示未提交。
     */
    fun submitImportPassword(password: String): Boolean {
        val snapshot = _state.value
        if (snapshot.restoreInProgress) {
            postMessage(restoreBusyMessage(snapshot))
            return false
        }
        if (snapshot.inspecting) return false
        val id = savedState.get<String>(KEY_INSPECTED_BACKUP_ID)
        if (id.isNullOrBlank()) {
            postMessage("请先选择要导入的备份文件")
            return false
        }
        if (password.isEmpty()) {
            _state.update { it.copy(importNeedsPassword = true, importPasswordError = "请输入密码") }
            return false
        }
        beginInspect(id, preserveSummary = true, password = password)
        return true
    }

    private fun beginInspect(id: String, preserveSummary: Boolean, password: String? = null) {
        val requestId = inspectRequestId.incrementAndGet()
        // 备份内容可能已变化：旧预演与在途预演请求一并作废
        planRequestId.incrementAndGet()
        if (!preserveSummary) {
            // 重新选择备份：恢复策略回到默认，旧的恢复汇总作废
            savedState.remove<String>(KEY_RESTORE_STRATEGY)
            persistSummary(null)
        }
        // 换备份或重新校验时，上一次的写回结果与密码都不再适用
        importPassword = null
        cancelAdditionalRequested = false
        _state.update {
            it.copy(
                inspecting = true,
                importPreview = null,
                importError = null,
                importNeedsPassword = false,
                importPasswordError = null,
                restoreSummary = if (preserveSummary) it.restoreSummary else null,
                restoreProgress = null,
                restoreCancelRequested = false,
                restoreStrategy = if (preserveSummary) it.restoreStrategy else RestoreStrategy.SKIP_EXISTING,
                restorePlan = null,
                restorePlanLoading = false,
                restoreTask = null,
                rollbackSummary = null,
                additionalRestore = null,
                additionalProgress = null,
                additionalCancelRequested = false,
            )
        }
        cancelRestoreRequested = false
        workScope.launch {
            val result = try {
                gateway.inspect(id, password)
            } catch (e: Exception) {
                InspectResult.Failure("无法读取备份文件：${e.message ?: "未知错误"}")
            }
            if (requestId != inspectRequestId.get()) return@launch
            when (result) {
                is InspectResult.Success -> {
                    savedState[KEY_INSPECTED_BACKUP_ID] = id
                    // 校验通过的密码只留在内存，供后续写回照片 / 视频时解密使用
                    importPassword = password
                    _state.update { state ->
                        state.copy(
                            inspecting = false,
                            importPreview = result.preview,
                            importError = null,
                            importNeedsPassword = false,
                            importPasswordError = null,
                        )
                    }
                }
                InspectResult.NeedsPassword -> {
                    // 保留待校验备份 id，进程重建后可重新提示输入密码（密码本身不持久化）。
                    savedState[KEY_INSPECTED_BACKUP_ID] = id
                    _state.update { state ->
                        state.copy(
                            inspecting = false,
                            importPreview = null,
                            importError = null,
                            importNeedsPassword = true,
                            importPasswordError = null,
                        )
                    }
                }
                is InspectResult.Failure -> {
                    if (password != null && result.message == BackupCrypto.MESSAGE_WRONG_PASSWORD) {
                        savedState[KEY_INSPECTED_BACKUP_ID] = id
                        _state.update { state ->
                            state.copy(
                                inspecting = false,
                                importPreview = null,
                                importError = null,
                                importNeedsPassword = true,
                                importPasswordError = result.message,
                            )
                        }
                    } else {
                        savedState.remove<String>(KEY_INSPECTED_BACKUP_ID)
                        savedState.remove<String>(KEY_RESTORE_STRATEGY)
                        persistSummary(null)
                        _state.update { state ->
                            state.copy(
                                inspecting = false,
                                importPreview = null,
                                importError = result.message,
                                importNeedsPassword = false,
                                importPasswordError = null,
                                restoreSummary = null,
                                restoreStrategy = RestoreStrategy.SKIP_EXISTING,
                            )
                        }
                    }
                }
            }
        }
    }

    /** 清除当前导入选择与结果；恢复 / 写回进行中时忽略，避免协程把结果写回已清空的状态。 */
    fun clearImport() {
        if (_state.value.restoreInProgress) {
            postMessage(restoreBusyMessage(_state.value))
            return
        }
        inspectRequestId.incrementAndGet()
        planRequestId.incrementAndGet()
        cancelRestoreRequested = false
        cancelAdditionalRequested = false
        importPassword = null
        savedState.remove<String>(KEY_INSPECTED_BACKUP_ID)
        savedState.remove<String>(KEY_RESTORE_STRATEGY)
        persistSummary(null)
        _state.update {
            it.copy(
                inspecting = false,
                importPreview = null,
                importError = null,
                importNeedsPassword = false,
                importPasswordError = null,
                restoreSummary = null,
                restoring = false,
                restoreProgress = null,
                restoreCancelRequested = false,
                restoreStrategy = RestoreStrategy.SKIP_EXISTING,
                restorePlan = null,
                restorePlanLoading = false,
                restoreTask = null,
                restoreRetryable = 0,
                rollbackSummary = null,
                additionalRestoring = false,
                additionalProgress = null,
                additionalCancelRequested = false,
                additionalRestore = null,
            )
        }
    }

    /** 切换已存在联系人的处理方式：跳过或覆盖更新；恢复 / 写回进行中不允许切换。 */
    fun setRestoreStrategy(strategy: RestoreStrategy) {
        if (_state.value.restoreInProgress) return
        savedState[KEY_RESTORE_STRATEGY] = strategy.name
        // 策略变化后旧预演不再有效，需要重新预演
        planRequestId.incrementAndGet()
        _state.update {
            it.copy(restoreStrategy = strategy, restorePlan = null, restorePlanLoading = false)
        }
    }

    /**
     * 生成恢复预演：只读列出将新增 / 覆盖 / 跳过 / 冲突的条目与受影响应用与账户，不写入任何数据。
     * 返回 false 表示未发起预演（无预览、缺权限、备份无联系人或正在恢复）。
     */
    fun prepareRestore(): Boolean {
        val snapshot = _state.value
        val preview = snapshot.importPreview
        if (preview == null) {
            postMessage("请先选择并校验备份文件")
            return false
        }
        if (snapshot.restoreInProgress || snapshot.restorePlanLoading) return false
        if (!gateway.isPermissionGranted(DataType.CONTACTS)) {
            refreshPermissions()
            postMessage("恢复联系人需要通讯录读写权限，请先在权限引导中完成授权")
            return false
        }
        if (preview.payload.contacts.isEmpty()) {
            postMessage("备份中没有联系人，无需恢复")
            return false
        }
        val requestId = planRequestId.incrementAndGet()
        _state.update { it.copy(restorePlanLoading = true, restorePlan = null) }
        val options = RestoreOptions(snapshot.restoreStrategy)
        workScope.launch {
            val plan = try {
                gateway.planRestore(preview.payload, options)
            } catch (e: Exception) {
                RestorePlan.unavailable(preview.payload.contacts.size, "恢复预演失败：${e.message ?: "未知错误"}")
            }
            if (requestId != planRequestId.get()) return@launch
            _state.update { it.copy(restorePlanLoading = false, restorePlan = plan) }
            if (!plan.available) {
                postMessage(plan.unavailableReason.ifBlank { "当前环境无法预演恢复结果" })
            }
        }
        return true
    }

    /** 用户确认预演后执行恢复；返回 false 表示未开始（没有可用预演或正在恢复）。 */
    fun confirmRestorePlan(): Boolean {
        val plan = _state.value.restorePlan
        if (plan == null) {
            postMessage("请先生成恢复预演，确认后再恢复")
            return false
        }
        if (!plan.available) {
            postMessage("当前无法预演恢复结果，请先解决预演失败的原因后重试")
            return false
        }
        return startRestoreTask(retryFailedOnly = false)
    }

    /** 只重试上次失败的条目（已完成部分不重复处理）；返回 false 表示未开始。 */
    fun retryFailedRestore(): Boolean {
        val snapshot = _state.value
        if (snapshot.restoreInProgress) return false
        if (snapshot.retryableCount <= 0) {
            postMessage("没有需要重试的失败项")
            return false
        }
        val pending = snapshot.pendingRestore
        val backupId = savedState.get<String>(KEY_INSPECTED_BACKUP_ID).orEmpty()
        if (pending != null && pending.backupId.isNotBlank() && backupId.isNotBlank() && pending.backupId != backupId) {
            postMessage("上次恢复记录属于其他备份，请重新预演后再恢复")
            return false
        }
        if (pending != null && pending.strategy != snapshot.restoreStrategy) {
            postMessage("恢复策略已变化，无法只重试失败项，请重新预演后再恢复")
            return false
        }
        return startRestoreTask(retryFailedOnly = true)
    }

    /**
     * 直接恢复联系人（不经过预演确认）：保留给已有调用与兼容入口，
     * 界面统一走「预演 → 确认」流程。返回 false 表示未开始恢复。
     */
    fun restoreContacts(): Boolean = startRestoreTask(retryFailedOnly = false)

    private fun startRestoreTask(retryFailedOnly: Boolean): Boolean {
        val snapshot = _state.value
        val preview = snapshot.importPreview
        if (preview == null) {
            postMessage("请先选择并校验备份文件")
            return false
        }
        if (snapshot.restoreInProgress) return false
        if (!gateway.isPermissionGranted(DataType.CONTACTS)) {
            refreshPermissions()
            postMessage("恢复联系人需要通讯录读写权限，请先在权限引导中完成授权")
            return false
        }
        if (preview.payload.contacts.isEmpty()) {
            postMessage("备份中没有联系人，无需恢复")
            return false
        }
        cancelRestoreRequested = false
        val total = preview.payload.contacts.size
        val backupId = savedState.get<String>(KEY_INSPECTED_BACKUP_ID).orEmpty()
        val options = RestoreOptions(snapshot.restoreStrategy)
        persistSummary(null)
        _state.update {
            it.copy(
                restoring = true,
                restoreSummary = null,
                importError = null,
                restoreProgress = RestoreProgress(0, total),
                restoreCancelRequested = false,
                restorePlan = null,
                restorePlanLoading = false,
                restoreTask = null,
                restoreRetryable = 0,
                rollbackSummary = null,
            )
        }
        workScope.launch {
            val outcome = try {
                val result = gateway.restoreTask(
                    payload = preview.payload,
                    options = options,
                    backupId = backupId,
                    fileName = preview.fileName,
                    retryFailedOnly = retryFailedOnly,
                    onProgress = { done, count ->
                        _state.update { it.copy(restoreProgress = RestoreProgress(done, count)) }
                    },
                    onTaskUpdate = { task -> _state.update { it.copy(restoreTask = task) } },
                    isCancelled = { cancelRestoreRequested },
                )
                Triple(result.summary, result.retryableCount, result.rollbackAvailable)
            } catch (e: Exception) {
                Triple(
                    RestoreSummary(
                        total = total,
                        succeeded = 0,
                        failed = total,
                        failures = listOf("恢复失败：${e.message ?: "未知错误"}"),
                    ),
                    0,
                    false,
                )
            }
            val summary = outcome.first
            val retryable = outcome.second
            val rollbackAvailable = outcome.third
            cancelRestoreRequested = false
            persistSummary(summary)
            _state.update {
                it.copy(
                    restoring = false,
                    restoreProgress = null,
                    restoreCancelRequested = false,
                    restoreSummary = summary,
                    restoreRetryable = retryable,
                    restoreRollbackAvailable = rollbackAvailable,
                )
            }
            postMessage(formatRestoreMessage(summary))
            refreshPendingTasks()
        }
        return true
    }

    /** 回滚最近一次恢复：撤销本应用在本次恢复中写入的内容（删除新增联系人、还原被改写的行）。 */
    fun rollbackRestore(): Boolean {
        val snapshot = _state.value
        if (snapshot.restoreInProgress) return false
        if (!snapshot.rollbackAvailable) {
            postMessage("没有可回滚的恢复记录")
            return false
        }
        cancelRollbackRequested = false
        _state.update { it.copy(rollingBack = true, rollbackSummary = null, rollbackCancelRequested = false) }
        workScope.launch {
            val summary = try {
                gateway.rollbackRestore { cancelRollbackRequested }
            } catch (e: Exception) {
                RollbackSummary(
                    supported = true,
                    failed = 1,
                    failures = listOf("回滚失败：${e.message ?: "未知错误"}"),
                )
            }
            cancelRollbackRequested = false
            val cleared = summary.supported && summary.succeeded
            _state.update {
                it.copy(
                    rollingBack = false,
                    rollbackCancelRequested = false,
                    rollbackSummary = summary,
                    restoreRollbackAvailable = if (cleared) false else it.restoreRollbackAvailable,
                    restoreRetryable = if (cleared) 0 else it.restoreRetryable,
                )
            }
            postMessage(formatRollbackMessage(summary))
            refreshPendingTasks()
        }
        return true
    }

    /** 请求取消正在进行的回滚：当前操作完成后停止，剩余操作保留以便再次回滚。 */
    fun cancelRollback() {
        if (!_state.value.rollingBack || cancelRollbackRequested) return
        cancelRollbackRequested = true
        _state.update { it.copy(rollbackCancelRequested = true) }
    }

    /**
     * 把刚导出的备份另存到系统文件选择器选定的位置（如 SD 卡）；返回 false 表示无法提交。
     * 历史列表可能尚未刷新完成，此时主动向网关重新拉取一次再定位刚导出的文件。
     */
    fun saveExportCopy(targetUri: String): Boolean {
        if (targetUri.isBlank()) return false
        val info = (_state.value.exportResult as? ExportResult.Success)?.info
        if (info == null) {
            postMessage("请先完成一次备份")
            return false
        }
        workScope.launch {
            val cached = _state.value.history.firstOrNull { it.fileName == info.fileName }
            val entry = cached ?: try {
                gateway.listHistory().firstOrNull { it.fileName == info.fileName }
            } catch (_: Exception) {
                null
            }
            if (entry == null) {
                postMessage("未找到刚导出的备份文件，请在历史中确认后再试")
                return@launch
            }
            val ok = try {
                gateway.copyToUri(entry.id, targetUri)
            } catch (_: Exception) {
                false
            }
            postMessage(if (ok) "已另存到所选位置：${entry.fileName}" else "另存失败，请重新选择保存位置")
        }
        return true
    }

    /** 请求取消正在进行的联系人恢复：当前条目处理完后停止，未处理的条目不计入失败。 */
    fun cancelRestore() {
        if (!_state.value.restoring || cancelRestoreRequested) return
        cancelRestoreRequested = true
        _state.update { it.copy(restoreCancelRequested = true) }
    }

    /**
     * 写回联系人之外的可恢复数据（日历事件、照片 / 视频）：逐条写入、按内容判重跳过，有进度与取消。
     * 本版本不提供这两类的预演 / 失败重试 / 回滚；中断后重新执行会自动跳过已写入的条目。
     * 返回 false 表示未开始（无预览、无可写回内容、权限不足或正在恢复 / 写回 / 回滚）。
     */
    fun startAdditionalRestore(): Boolean {
        val snapshot = _state.value
        val preview = snapshot.importPreview
        if (preview == null) {
            postMessage("请先选择并校验备份文件")
            return false
        }
        if (snapshot.restoreInProgress) return false
        if (snapshot.additionalReady.isEmpty()) {
            val blocked = snapshot.additionalBlocked
            if (blocked.isNotEmpty()) {
                refreshPermissions()
                postMessage("写回「${blocked.joinToString("、") { typeLabel(it) }}」所需权限未齐，请先在权限引导中完成授权")
            } else {
                postMessage("备份中没有可写回的日历事件或照片 / 视频")
            }
            return false
        }
        val backupId = savedState.get<String>(KEY_INSPECTED_BACKUP_ID).orEmpty()
        if (preview.payload.media.isNotEmpty() && backupId.isBlank()) {
            postMessage("缺少备份文件位置，无法读取照片 / 视频内容")
            return false
        }
        cancelAdditionalRequested = false
        val total = snapshot.additionalTotal
        _state.update {
            it.copy(
                additionalRestoring = true,
                additionalRestore = null,
                additionalProgress = RestoreProgress(0, total),
                additionalCancelRequested = false,
                importError = null,
            )
        }
        workScope.launch {
            val result = try {
                gateway.restoreAdditional(
                    payload = preview.payload,
                    backupId = backupId,
                    password = importPassword,
                    onProgress = { done, count ->
                        _state.update { it.copy(additionalProgress = RestoreProgress(done, count)) }
                    },
                    isCancelled = { cancelAdditionalRequested },
                )
            } catch (e: Exception) {
                val message = "写回失败：${e.message ?: "未知错误"}"
                val events = preview.payload.calendarEvents.size
                val assets = preview.payload.media.size
                AdditionalRestoreResult(
                    calendar = if (events == 0) null else RestoreSummary(events, 0, events, listOf(message)),
                    media = if (assets == 0) null else RestoreSummary(assets, 0, assets, listOf(message)),
                )
            }
            cancelAdditionalRequested = false
            _state.update {
                it.copy(
                    additionalRestoring = false,
                    additionalProgress = null,
                    additionalCancelRequested = false,
                    additionalRestore = result,
                )
            }
            postMessage(formatAdditionalMessage(result))
        }
        return true
    }

    /** 请求取消正在进行的日历 / 照片视频写回：当前条目处理完后停止，未处理的不计入失败。 */
    fun cancelAdditionalRestore() {
        if (!_state.value.additionalRestoring || cancelAdditionalRequested) return
        cancelAdditionalRequested = true
        _state.update { it.copy(additionalCancelRequested = true) }
    }

    /** 恢复 / 写回 / 回滚进行中时的提示文案，按正在进行的通道给出准确说明。 */
    private fun restoreBusyMessage(snapshot: BackupUiState): String = when {
        snapshot.additionalRestoring -> ADDITIONAL_RESTORE_IN_PROGRESS_MESSAGE
        snapshot.rollingBack -> "正在回滚本次恢复，请稍候或先取消回滚"
        else -> RESTORE_IN_PROGRESS_MESSAGE
    }

    fun notifyMissingPermissions(types: List<DataType>) {
        if (types.isEmpty()) return
        val names = types.joinToString("、") { typeLabel(it) }
        postMessage("请先完成「$names」权限授权")
        refreshPermissions()
    }

    fun dismissMessage(id: Long) {
        _state.update { state ->
            if (state.message?.id == id) state.copy(message = null) else state
        }
    }

    private fun postMessage(text: String) {
        messageCounter += 1
        _state.update { it.copy(message = UiMessage(messageCounter, text)) }
    }

    private fun typeLabel(type: DataType): String = when (type) {
        DataType.CONTACTS -> "通讯录"
        DataType.SMS -> "短信"
        DataType.CALL_LOGS -> "通话记录"
        DataType.CALENDAR -> "日历事件"
        DataType.MEDIA -> "照片 / 视频"
    }

    internal fun formatRestoreMessage(summary: RestoreSummary): String {
        val parts = mutableListOf("新增 ${summary.succeeded} 条")
        if (summary.updated > 0) parts.add("更新 ${summary.updated} 条")
        if (summary.skipped > 0) parts.add("跳过 ${summary.skipped} 条已存在")
        if (summary.failed > 0) parts.add("失败 ${summary.failed} 条")
        if (summary.cancelled) {
            val remaining = (summary.total - summary.succeeded - summary.updated - summary.skipped - summary.failed)
                .coerceAtLeast(0)
            if (remaining > 0) parts.add("未处理 $remaining 条")
            return "已取消恢复：" + parts.joinToString("，")
        }
        return "恢复完成：" + parts.joinToString("，")
    }

    /** 日历 / 照片视频写回结果文案：分别给出新增、跳过、失败与未处理条数。 */
    internal fun formatAdditionalMessage(result: AdditionalRestoreResult): String {
        val parts = mutableListOf<String>()
        result.calendar?.let { parts.add("日历事件 ${formatCounts(it)}") }
        result.media?.let { parts.add("照片 / 视频 ${formatCounts(it)}") }
        if (parts.isEmpty()) return "没有可写回的日历事件或照片 / 视频"
        val prefix = if (result.cancelled) "已取消写回：" else "写回完成："
        return prefix + parts.joinToString("；")
    }

    private fun formatCounts(summary: RestoreSummary): String {
        val parts = mutableListOf("新增 ${summary.succeeded} 条")
        if (summary.skipped > 0) parts.add("跳过 ${summary.skipped} 条已存在")
        if (summary.failed > 0) parts.add("失败 ${summary.failed} 条")
        if (summary.cancelled) {
            val remaining = (summary.total - summary.succeeded - summary.skipped - summary.failed).coerceAtLeast(0)
            if (remaining > 0) parts.add("未处理 $remaining 条")
        }
        return parts.joinToString("，")
    }

    internal fun formatRollbackMessage(summary: RollbackSummary): String = when {
        !summary.supported -> summary.message.ifBlank { "当前环境不支持回滚" }
        summary.total == 0 && summary.failed == 0 -> summary.message.ifBlank { "没有可回滚的恢复记录" }
        summary.failed > 0 -> "回滚部分完成：已撤销 ${summary.total} 项，失败 ${summary.failed} 项，可再次回滚"
        else ->
            "已回滚本次恢复：删除新增联系人 ${summary.removedContacts} 条，" +
                "还原 ${summary.revertedRows} 行，删除新增数据行 ${summary.removedRows} 行"
    }

    companion object {
        private const val RESTORE_IN_PROGRESS_MESSAGE = "正在恢复联系人，请稍候或先取消恢复"
        private const val ADDITIONAL_RESTORE_IN_PROGRESS_MESSAGE = "正在写回日历 / 照片视频，请稍候或先取消写回"
        private const val KEY_SELECTION_CONTACTS = "selection_contacts"
        private const val KEY_SELECTION_SMS = "selection_sms"
        private const val KEY_SELECTION_CALL_LOGS = "selection_call_logs"
        private const val KEY_SELECTION_CALENDAR = "selection_calendar"
        private const val KEY_SELECTION_MEDIA = "selection_media"
        private const val KEY_RESTORE_STRATEGY = "restore_strategy"
        private const val KEY_INSPECTED_BACKUP_ID = "inspected_backup_id"
        private const val KEY_SUMMARY_PRESENT = "restore_summary_present"
        private const val KEY_SUMMARY_TOTAL = "restore_summary_total"
        private const val KEY_SUMMARY_SUCCEEDED = "restore_summary_succeeded"
        private const val KEY_SUMMARY_FAILED = "restore_summary_failed"
        private const val KEY_SUMMARY_SKIPPED = "restore_summary_skipped"
        private const val KEY_SUMMARY_UPDATED = "restore_summary_updated"
        private const val KEY_SUMMARY_CANCELLED = "restore_summary_cancelled"
        private const val KEY_SUMMARY_FAILURES = "restore_summary_failures"

        fun factory(gateway: BackupGateway, settingsStore: SettingsStore): ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    BackupViewModel(gateway, settingsStore, savedState = createSavedStateHandle())
                }
            }
    }
}

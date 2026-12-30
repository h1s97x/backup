package com.zenkit.backup.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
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
import com.zenkit.backup.domain.RestoreStrategy
import com.zenkit.backup.domain.RestoreSummary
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
    private val historyRequestId = AtomicLong(0)
    private val inspectRequestId = AtomicLong(0)

    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<BackupUiState> = _state.asStateFlow()

    init {
        refreshHistory()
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
        )
        val strategy = savedState.get<String>(KEY_RESTORE_STRATEGY)
            ?.let { name -> RestoreStrategy.entries.firstOrNull { it.name == name } }
            ?: RestoreStrategy.SKIP_EXISTING
        val inspectedId = savedState.get<String>(KEY_INSPECTED_BACKUP_ID)
        return BackupUiState(
            settings = settings,
            selection = selection,
            permissions = readPermissions(),
            restoreStrategy = strategy,
            restoreSummary = if (inspectedId.isNullOrBlank()) null else readPersistedSummary(),
        )
    }

    private fun persistSelection(selection: BackupSelection) {
        savedState[KEY_SELECTION_CONTACTS] = selection.contacts
        savedState[KEY_SELECTION_SMS] = selection.sms
        savedState[KEY_SELECTION_CALL_LOGS] = selection.callLogs
        savedState[KEY_SELECTION_CALENDAR] = selection.calendar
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

    fun refreshPermissions() {
        _state.update { it.copy(permissions = readPermissions()) }
    }

    fun onResume() {
        refreshPermissions()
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

    /** 返回 true 表示已开始导出；权限未齐时只提示并返回 false（由界面引导到权限页）。 */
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
        _state.update { it.copy(exporting = true, exportStage = null, exportResult = null) }
        workScope.launch {
            val result = try {
                gateway.export(snapshot.selection, password) { stage ->
                    _state.update { it.copy(exportStage = stage) }
                }
            } catch (e: Exception) {
                ExportResult.Failure("备份失败：${e.message ?: "未知错误"}")
            }
            _state.update { it.copy(exporting = false, exportStage = null, exportResult = result) }
            when (result) {
                is ExportResult.Success -> {
                    val suffix = if (result.info.encrypted) "（已加密）" else ""
                    postMessage("备份完成：${result.info.fileName}$suffix")
                    refreshHistory()
                }
                is ExportResult.Failure -> postMessage(result.message)
                is ExportResult.Cancelled -> postMessage(result.message)
            }
        }
        return true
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
            _state.update { it.copy(history = history, historyLoading = false) }
        }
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
        if (_state.value.restoring) {
            postMessage(RESTORE_IN_PROGRESS_MESSAGE)
            return
        }
        beginInspect(id, preserveSummary = false)
    }

    /**
     * 提交加密备份的解锁密码：读取保存的待校验备份 id 并以密码重新校验；
     * 密码为空时仅提示，不发起网关调用。返回 false 表示未提交。
     */
    fun submitImportPassword(password: String): Boolean {
        val snapshot = _state.value
        if (snapshot.restoring) {
            postMessage(RESTORE_IN_PROGRESS_MESSAGE)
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
        if (!preserveSummary) {
            // 重新选择备份：恢复策略回到默认，旧的恢复汇总作废
            savedState.remove<String>(KEY_RESTORE_STRATEGY)
            persistSummary(null)
        }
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

    /** 清除当前导入选择与结果；恢复联系人进行中时忽略，避免恢复协程把结果写回已清空的状态。 */
    fun clearImport() {
        if (_state.value.restoring) {
            postMessage(RESTORE_IN_PROGRESS_MESSAGE)
            return
        }
        inspectRequestId.incrementAndGet()
        cancelRestoreRequested = false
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
            )
        }
    }

    /** 切换已存在联系人的处理方式：跳过或覆盖更新；恢复进行中不允许切换。 */
    fun setRestoreStrategy(strategy: RestoreStrategy) {
        if (_state.value.restoring) return
        savedState[KEY_RESTORE_STRATEGY] = strategy.name
        _state.update { it.copy(restoreStrategy = strategy) }
    }

    /** 返回 false 表示未开始恢复（无可恢复预览、权限不足或预览无联系人）。 */
    fun restoreContacts(): Boolean {
        val snapshot = _state.value
        val preview = snapshot.importPreview
        if (preview == null) {
            postMessage("请先选择并校验备份文件")
            return false
        }
        if (snapshot.restoring) return false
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
        persistSummary(null)
        _state.update {
            it.copy(
                restoring = true,
                restoreSummary = null,
                importError = null,
                restoreProgress = RestoreProgress(0, total),
                restoreCancelRequested = false,
            )
        }
        val options = RestoreOptions(snapshot.restoreStrategy)
        workScope.launch {
            val summary = try {
                gateway.restoreContacts(
                    payload = preview.payload,
                    options = options,
                    onProgress = { done, count ->
                        _state.update { it.copy(restoreProgress = RestoreProgress(done, count)) }
                    },
                    isCancelled = { cancelRestoreRequested },
                )
            } catch (e: Exception) {
                RestoreSummary(
                    total = total,
                    succeeded = 0,
                    failed = total,
                    failures = listOf("恢复失败：${e.message ?: "未知错误"}"),
                )
            }
            cancelRestoreRequested = false
            persistSummary(summary)
            _state.update {
                it.copy(
                    restoring = false,
                    restoreProgress = null,
                    restoreCancelRequested = false,
                    restoreSummary = summary,
                )
            }
            postMessage(formatRestoreMessage(summary))
        }
        return true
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

    companion object {
        private const val RESTORE_IN_PROGRESS_MESSAGE = "正在恢复联系人，请稍候或先取消恢复"
        private const val KEY_SELECTION_CONTACTS = "selection_contacts"
        private const val KEY_SELECTION_SMS = "selection_sms"
        private const val KEY_SELECTION_CALL_LOGS = "selection_call_logs"
        private const val KEY_SELECTION_CALENDAR = "selection_calendar"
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

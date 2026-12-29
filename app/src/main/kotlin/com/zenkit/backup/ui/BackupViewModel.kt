package com.zenkit.backup.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.zenkit.backup.domain.BackupFiles
import com.zenkit.backup.domain.BackupGateway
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
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class BackupViewModel(
    private val gateway: BackupGateway,
    private val settingsStore: SettingsStore,
    scope: CoroutineScope? = null,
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
    }

    private fun initialState(): BackupUiState {
        val settings = settingsStore.load()
        return BackupUiState(
            settings = settings,
            selection = settings.defaultSelection(),
            permissions = readPermissions(),
        )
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
        if (type == DataType.CONTACTS) return
        _state.update { it.copy(selection = it.selection.with(type, enabled)) }
    }

    fun setThemeMode(mode: ThemeMode) {
        updateSettings { it.copy(themeMode = mode) }
    }

    /** 开关 Material You 动态取色（Android 12 以下由界面禁用，这里只负责持久化）。 */
    fun setDynamicColor(enabled: Boolean) {
        updateSettings { it.copy(dynamicColor = enabled) }
    }

    fun setDefaultExport(type: DataType, enabled: Boolean) {
        if (type == DataType.CONTACTS) return
        updateSettings { settings ->
            _state.update { state -> state.copy(selection = state.selection.with(type, enabled)) }
            when (type) {
                DataType.SMS -> settings.copy(defaultSms = enabled)
                DataType.CALL_LOGS -> settings.copy(defaultCallLogs = enabled)
                DataType.CALENDAR -> settings.copy(defaultCalendar = enabled)
                DataType.CONTACTS -> settings
            }
        }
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
    fun startExport(): Boolean {
        val snapshot = _state.value
        if (snapshot.exporting) return false
        val missing = snapshot.missingSelected
        if (missing.isNotEmpty()) {
            postMessage("还有 ${missing.size} 项数据未授权（${missing.joinToString("、") { typeLabel(it) }}），请先在权限引导中完成授权")
            return false
        }
        _state.update { it.copy(exporting = true, exportStage = null, exportResult = null) }
        workScope.launch {
            val result = try {
                gateway.export(snapshot.selection) { stage ->
                    _state.update { it.copy(exportStage = stage) }
                }
            } catch (e: Exception) {
                ExportResult.Failure("备份失败：${e.message ?: "未知错误"}")
            }
            _state.update { it.copy(exporting = false, exportStage = null, exportResult = result) }
            when (result) {
                is ExportResult.Success -> {
                    postMessage("备份完成：${result.info.fileName}")
                    refreshHistory()
                }
                is ExportResult.Failure -> postMessage(result.message)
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
        val requestId = inspectRequestId.incrementAndGet()
        _state.update {
            it.copy(
                inspecting = true,
                importPreview = null,
                importError = null,
                restoreSummary = null,
                restoreProgress = null,
                restoreCancelRequested = false,
                restoreStrategy = RestoreStrategy.SKIP_EXISTING,
            )
        }
        cancelRestoreRequested = false
        workScope.launch {
            val result = try {
                gateway.inspect(id)
            } catch (e: Exception) {
                InspectResult.Failure("无法读取备份文件：${e.message ?: "未知错误"}")
            }
            if (requestId != inspectRequestId.get()) return@launch
            _state.update { state ->
                when (result) {
                    is InspectResult.Success -> state.copy(inspecting = false, importPreview = result.preview, importError = null)
                    is InspectResult.Failure -> state.copy(inspecting = false, importPreview = null, importError = result.message)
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
        _state.update {
            it.copy(
                inspecting = false,
                importPreview = null,
                importError = null,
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

        fun factory(gateway: BackupGateway, settingsStore: SettingsStore): ViewModelProvider.Factory =
            viewModelFactory {
                initializer { BackupViewModel(gateway, settingsStore) }
            }
    }
}

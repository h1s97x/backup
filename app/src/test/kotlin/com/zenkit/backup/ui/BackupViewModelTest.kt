package com.zenkit.backup.ui

import androidx.lifecycle.SavedStateHandle
import com.zenkit.backup.domain.BackupCounts
import com.zenkit.backup.domain.BackupCrypto
import com.zenkit.backup.domain.BackupGateway
import com.zenkit.backup.domain.BackupManifest
import com.zenkit.backup.domain.BackupPayload
import com.zenkit.backup.domain.BackupSelection
import com.zenkit.backup.domain.BackupSettings
import com.zenkit.backup.domain.ContactRecord
import com.zenkit.backup.domain.DataType
import com.zenkit.backup.domain.DeviceInfo
import com.zenkit.backup.domain.ExportInfo
import com.zenkit.backup.domain.ExportResult
import com.zenkit.backup.domain.ExportStage
import com.zenkit.backup.domain.HistoryEntry
import com.zenkit.backup.domain.ImportPreview
import com.zenkit.backup.domain.InspectResult
import com.zenkit.backup.domain.LabeledValue
import com.zenkit.backup.domain.RestoreOptions
import com.zenkit.backup.domain.RestoreStrategy
import com.zenkit.backup.domain.RestoreSummary
import com.zenkit.backup.domain.SettingsStore
import com.zenkit.backup.domain.ThemeMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackupViewModelTest {

    private class FakeGateway : BackupGateway {
        val granted = mutableSetOf<DataType>()
        val exportCalls = mutableListOf<BackupSelection>()
        val exportPasswords = mutableListOf<String?>()
        var exportImpl: (suspend (BackupSelection, String?, (ExportStage) -> Unit) -> ExportResult)? = null
        var history: List<HistoryEntry> = emptyList()
        var listHistoryImpl: (suspend () -> List<HistoryEntry>)? = null
        val inspectCalls = mutableListOf<String>()
        val inspectPasswords = mutableListOf<String?>()
        var inspectResult: InspectResult = InspectResult.Failure("找不到备份文件")
        var inspectImpl: (suspend (String, String?) -> InspectResult)? = null
        val restoreCalls = mutableListOf<BackupPayload>()
        val restoreOptions = mutableListOf<RestoreOptions>()
        var restoreResult: RestoreSummary = RestoreSummary(1, 1, 0)
        var restoreImpl: (
            suspend (BackupPayload, RestoreOptions, (Int, Int) -> Unit, () -> Boolean) -> RestoreSummary
        )? = null
        val deleteCalls = mutableListOf<String>()
        var deleteResult: Boolean = true
        val renameCalls = mutableListOf<Pair<String, String>>()
        var renameResult: Boolean = true
        val copyCalls = mutableListOf<Pair<String, String>>()
        var copyResult: Boolean = true

        override fun isPermissionGranted(type: DataType): Boolean = type in granted

        override suspend fun export(
            selection: BackupSelection,
            password: String?,
            onProgress: (ExportStage) -> Unit,
        ): ExportResult {
            exportCalls.add(selection)
            exportPasswords.add(password)
            return exportImpl?.invoke(selection, password, onProgress)
                ?: ExportResult.Success(
                    ExportInfo(
                        fileName = "Backup_test.zenkitbak",
                        sizeBytes = 2048,
                        checksum = "a".repeat(64),
                        counts = BackupCounts(contacts = 1),
                        createdAt = 1_767_000_000_000,
                        location = "文档/Backup",
                        encrypted = password != null,
                    ),
                )
        }

        override suspend fun listHistory(): List<HistoryEntry> = listHistoryImpl?.invoke() ?: history

        override suspend fun inspect(id: String, password: String?): InspectResult {
            inspectCalls.add(id)
            inspectPasswords.add(password)
            return inspectImpl?.invoke(id, password) ?: inspectResult
        }

        override suspend fun restoreContacts(
            payload: BackupPayload,
            options: RestoreOptions,
            onProgress: (done: Int, total: Int) -> Unit,
            isCancelled: () -> Boolean,
        ): RestoreSummary {
            restoreCalls.add(payload)
            restoreOptions.add(options)
            restoreImpl?.let { return it(payload, options, onProgress, isCancelled) }
            return restoreResult
        }

        override suspend fun deleteBackup(id: String): Boolean {
            deleteCalls.add(id)
            return deleteResult
        }

        override suspend fun renameBackup(id: String, newFileName: String): Boolean {
            renameCalls.add(id to newFileName)
            return renameResult
        }

        override suspend fun copyToUri(id: String, targetUri: String): Boolean {
            copyCalls.add(id to targetUri)
            return copyResult
        }
    }

    private class FakeSettingsStore(var settings: BackupSettings = BackupSettings()) : SettingsStore {
        var saveCount = 0
        override fun load(): BackupSettings = settings
        override fun save(settings: BackupSettings) {
            saveCount++
            this.settings = settings
        }
    }

    private fun viewModel(
        gateway: FakeGateway = FakeGateway(),
        settingsStore: FakeSettingsStore = FakeSettingsStore(),
        savedState: SavedStateHandle = SavedStateHandle(),
    ) = BackupViewModel(gateway, settingsStore, CoroutineScope(Dispatchers.Unconfined), savedState)

    private fun preview(contacts: List<ContactRecord>, encrypted: Boolean = false): ImportPreview {
        val payload = BackupPayload(contacts = contacts)
        val counts = payload.counts()
        return ImportPreview(
            fileName = "Backup_demo.zenkitbak",
            createdAt = 1_767_000_000_000,
            sizeBytes = 1234,
            manifest = BackupManifest(
                format = "zenkitbak",
                formatVersion = 1,
                app = "com.zenkit.backup",
                appVersion = "0.1.0",
                createdAt = 1_767_000_000_000,
                device = DeviceInfo(),
                counts = counts,
                files = emptyList(),
                payloadSha256 = "0".repeat(64),
            ),
            payload = payload,
            encrypted = encrypted,
        )
    }

    @Test
    fun initialStateReadsSettingsPermissionsAndHistory() {
        val gateway = FakeGateway().apply {
            granted.add(DataType.CONTACTS)
            history = listOf(HistoryEntry("id-1", "a.zenkitbak", 1L, 10L, BackupCounts(contacts = 1), null))
        }
        val settings = BackupSettings(themeMode = ThemeMode.DARK, defaultContacts = false, defaultSms = false)
        val vm = viewModel(gateway, FakeSettingsStore(settings))
        val state = vm.state.value
        assertEquals(settings, state.settings)
        assertEquals(BackupSelection(contacts = false, sms = false), state.selection)
        assertEquals(true, state.permissions[DataType.CONTACTS])
        assertEquals(false, state.permissions[DataType.SMS])
        assertEquals(1, state.grantedCount)
        assertEquals(5, state.totalPermissions)
        assertEquals(listOf(DataType.CALL_LOGS, DataType.CALENDAR), state.missingSelected)
        assertEquals(1, state.history.size)
        assertFalse(state.historyLoading)
    }

    @Test
    fun toggleTypeUpdatesAllTypesIncludingContactsAndMissingList() {
        val vm = viewModel()
        vm.toggleType(DataType.CONTACTS, false)
        assertFalse(vm.state.value.selection.isSelected(DataType.CONTACTS))
        vm.toggleType(DataType.SMS, false)
        assertFalse(vm.state.value.selection.sms)
        vm.toggleType(DataType.CALENDAR, false)
        assertFalse(vm.state.value.selection.calendar)
        // 联系人取消勾选后未授权清单不再包含通讯录
        assertEquals(listOf(DataType.CALL_LOGS), vm.state.value.missingSelected)
        vm.toggleType(DataType.CALL_LOGS, false)
        assertFalse(vm.state.value.hasSelection)
        assertEquals(emptyList(), vm.state.value.missingSelected)
    }

    @Test
    fun settingsUpdatesPersistAndSyncSelection() {
        val store = FakeSettingsStore()
        val vm = viewModel(settingsStore = store)
        vm.setThemeMode(ThemeMode.LIGHT)
        assertEquals(ThemeMode.LIGHT, store.settings.themeMode)
        assertEquals(ThemeMode.LIGHT, vm.state.value.settings.themeMode)
        val savesAfterTheme = store.saveCount

        vm.setDefaultExport(DataType.SMS, false)
        vm.setDefaultExport(DataType.CONTACTS, false)
        assertFalse(store.settings.defaultSms)
        assertFalse(store.settings.defaultContacts)
        assertTrue(store.settings.defaultCallLogs)
        assertTrue(store.settings.defaultCalendar)
        assertFalse(vm.state.value.selection.sms)
        assertFalse(vm.state.value.selection.isSelected(DataType.CONTACTS))
        assertEquals(savesAfterTheme + 2, store.saveCount)

        vm.setDynamicColor(true)
        assertTrue(store.settings.dynamicColor)
        assertTrue(vm.state.value.settings.dynamicColor)
        assertEquals(savesAfterTheme + 3, store.saveCount)
    }

    @Test
    fun startExportBlockedWithoutSelection() {
        val gateway = FakeGateway().apply { granted.addAll(DataType.entries) }
        val vm = viewModel(gateway)
        for (type in DataType.entries) vm.toggleType(type, false)
        assertFalse(vm.state.value.hasSelection)
        assertFalse(vm.startExport())
        assertTrue(gateway.exportCalls.isEmpty())
        assertFalse(vm.state.value.exporting)
        assertEquals("请至少选择一项要备份的数据", vm.state.value.message?.text)
    }

    @Test
    fun startExportBlockedWithoutPermission() {
        val gateway = FakeGateway()
        val vm = viewModel(gateway)
        val started = vm.startExport()
        assertFalse(started)
        assertTrue(gateway.exportCalls.isEmpty())
        assertFalse(vm.state.value.exporting)
        val message = vm.state.value.message
        assertNotNull(message)
        assertTrue(message.text.contains("通讯录"), message.text)
    }

    @Test
    fun startExportSuccessRecordsStagesAndRefreshesHistory() {
        val gateway = FakeGateway().apply {
            granted.addAll(DataType.entries)
            exportImpl = { _, _, onProgress ->
                onProgress(ExportStage.READING_CONTACTS)
                onProgress(ExportStage.SAVING)
                ExportResult.Success(
                    ExportInfo("Backup_ok.zenkitbak", 4096, "b".repeat(64), BackupCounts(contacts = 2, sms = 1), 1_767_000_000_000, "文档/Backup"),
                )
            }
        }
        val vm = viewModel(gateway)
        gateway.history = listOf(HistoryEntry("id-ok", "Backup_ok.zenkitbak", 1_767_000_000_000, 4096, BackupCounts(contacts = 2, sms = 1), "b".repeat(64)))
        val started = vm.startExport()
        assertTrue(started)
        val state = vm.state.value
        assertFalse(state.exporting)
        assertNull(state.exportStage)
        val result = assertIs<ExportResult.Success>(state.exportResult)
        assertEquals("Backup_ok.zenkitbak", result.info.fileName)
        assertEquals(listOf(BackupSelection()), gateway.exportCalls)
        assertEquals(1, state.history.size)
        assertEquals("id-ok", state.history.single().id)
        assertEquals("备份完成：Backup_ok.zenkitbak", state.message?.text)
    }

    @Test
    fun startExportFailureSurfacesMessage() {
        val gateway = FakeGateway().apply {
            granted.addAll(DataType.entries)
            exportImpl = { _, _, _ -> ExportResult.Failure("备份失败：磁盘已满") }
        }
        val vm = viewModel(gateway)
        assertTrue(vm.startExport())
        val state = vm.state.value
        assertFalse(state.exporting)
        assertEquals("备份失败：磁盘已满", assertIs<ExportResult.Failure>(state.exportResult).message)
        assertEquals("备份失败：磁盘已满", state.message?.text)
    }

    @Test
    fun onResumeRefreshesPermissions() {
        val gateway = FakeGateway()
        val vm = viewModel(gateway)
        assertEquals(0, vm.state.value.grantedCount)
        gateway.granted.add(DataType.CONTACTS)
        gateway.granted.add(DataType.SMS)
        vm.onResume()
        assertEquals(2, vm.state.value.grantedCount)
        assertEquals(listOf(DataType.CALL_LOGS, DataType.CALENDAR), vm.state.value.missingSelected)
    }

    @Test
    fun inspectAndRestoreFlow() {
        val gateway = FakeGateway().apply {
            inspectResult = InspectResult.Success(preview(listOf(ContactRecord("测试甲", phones = listOf(LabeledValue("13800000001", "CELL"))))))
        }
        val vm = viewModel(gateway)
        vm.inspectBackup("content://demo")
        assertEquals(false, vm.state.value.inspecting)
        assertNotNull(vm.state.value.importPreview)
        assertNull(vm.state.value.importError)

        // 未授权通讯录时拒绝恢复
        assertFalse(vm.restoreContacts())
        assertTrue(gateway.restoreCalls.isEmpty())
        assertTrue(vm.state.value.message!!.text.contains("通讯录"))

        gateway.granted.add(DataType.CONTACTS)
        vm.onResume()
        assertTrue(vm.restoreContacts())
        assertEquals(1, gateway.restoreCalls.size)
        assertEquals("恢复完成：新增 1 条", vm.state.value.message?.text)
        assertEquals(1, vm.state.value.restoreSummary?.succeeded)

        gateway.restoreResult = RestoreSummary(1, 0, 1, listOf("测试甲: 写入失败"))
        vm.restoreContacts()
        assertEquals(1, vm.state.value.restoreSummary?.failed)
        assertEquals("恢复完成：新增 0 条，失败 1 条", vm.state.value.message?.text)

        // 已存在的联系人被跳过时，汇总与提示都应体现跳过条数
        gateway.restoreResult = RestoreSummary(total = 3, succeeded = 1, failed = 0, failures = emptyList(), skipped = 2)
        vm.restoreContacts()
        assertEquals(2, vm.state.value.restoreSummary?.skipped)
        assertEquals("恢复完成：新增 1 条，跳过 2 条已存在", vm.state.value.message?.text)

        // 覆盖更新策略：策略透传给网关，提示与汇总体现更新条数
        gateway.restoreResult = RestoreSummary(total = 4, succeeded = 1, failed = 0, updated = 2, skipped = 1)
        vm.setRestoreStrategy(RestoreStrategy.OVERWRITE_EXISTING)
        vm.restoreContacts()
        assertEquals(RestoreStrategy.OVERWRITE_EXISTING, gateway.restoreOptions.last().strategy)
        assertEquals(2, vm.state.value.restoreSummary?.updated)
        assertEquals("恢复完成：新增 1 条，更新 2 条，跳过 1 条已存在", vm.state.value.message?.text)

        vm.clearImport()
        assertNull(vm.state.value.importPreview)
        assertNull(vm.state.value.restoreSummary)
        assertEquals(RestoreStrategy.SKIP_EXISTING, vm.state.value.restoreStrategy)
    }

    @Test
    fun restoreStrategyResetsOnNewInspectAndIsIgnoredWhileRestoring() {
        val gateway = FakeGateway().apply {
            granted.add(DataType.CONTACTS)
            inspectResult = InspectResult.Success(preview(listOf(ContactRecord("测试甲"))))
        }
        val vm = viewModel(gateway)
        vm.onResume()
        vm.inspectBackup("content://demo")
        vm.setRestoreStrategy(RestoreStrategy.OVERWRITE_EXISTING)
        assertEquals(RestoreStrategy.OVERWRITE_EXISTING, vm.state.value.restoreStrategy)
        // 重新选择备份后回到默认的「跳过已存在」
        vm.inspectBackup("content://demo-2")
        assertEquals(RestoreStrategy.SKIP_EXISTING, vm.state.value.restoreStrategy)
        // 默认策略下恢复透传 SKIP_EXISTING
        vm.restoreContacts()
        assertEquals(RestoreStrategy.SKIP_EXISTING, gateway.restoreOptions.last().strategy)
    }

    @Test
    fun restoreReportsProgressAndSupportsCancel() {
        val gateway = FakeGateway().apply {
            granted.add(DataType.CONTACTS)
            inspectResult = InspectResult.Success(
                preview(
                    listOf(
                        ContactRecord("测试甲", phones = listOf(LabeledValue("13800000001", "CELL"))),
                        ContactRecord("测试乙"),
                    ),
                ),
            )
        }
        val vm = viewModel(gateway)
        vm.onResume()
        vm.inspectBackup("content://demo")
        assertNull(vm.state.value.restoreProgress)

        var progressSeen: RestoreProgress? = null
        var cancelSeen = false
        var cancelFlagBefore = false
        gateway.restoreImpl = { _, _, onProgress, isCancelled ->
            cancelFlagBefore = isCancelled()
            onProgress(1, 2)
            progressSeen = vm.state.value.restoreProgress
            vm.cancelRestore()
            cancelSeen = isCancelled() && vm.state.value.restoreCancelRequested
            RestoreSummary(total = 2, succeeded = 1, failed = 0, cancelled = true)
        }
        assertTrue(vm.restoreContacts())
        assertFalse(cancelFlagBefore)
        assertEquals(RestoreProgress(1, 2), progressSeen)
        assertEquals(0.5f, progressSeen!!.fraction)
        assertTrue(cancelSeen)
        val state = vm.state.value
        assertFalse(state.restoring)
        assertNull(state.restoreProgress)
        assertFalse(state.restoreCancelRequested)
        assertEquals(true, state.restoreSummary?.cancelled)
        assertEquals("已取消恢复：新增 1 条，未处理 1 条", state.message?.text)

        // 非恢复状态下取消请求不会改变状态
        vm.cancelRestore()
        assertFalse(vm.state.value.restoreCancelRequested)
        // 进度条占比在极端值下被钳制
        assertEquals(0f, RestoreProgress(0, 0).fraction)
        assertEquals(1f, RestoreProgress(5, 2).fraction)
    }

    @Test
    fun inspectFailureAndEmptyContactsAreHandled() {
        val gateway = FakeGateway()
        val vm = viewModel(gateway)
        vm.inspectBackup("content://broken")
        assertNull(vm.state.value.importPreview)
        assertEquals("找不到备份文件", vm.state.value.importError)

        gateway.inspectResult = InspectResult.Success(preview(emptyList()))
        gateway.granted.add(DataType.CONTACTS)
        vm.onResume()
        vm.inspectBackup("content://empty")
        assertNotNull(vm.state.value.importPreview)
        assertFalse(vm.restoreContacts())
        assertTrue(gateway.restoreCalls.isEmpty())
        assertTrue(vm.state.value.message!!.text.contains("没有联系人"))

        vm.inspectBackup("")
        assertNotNull(vm.state.value.importPreview)
    }

    @Test
    fun renameBackupValidatesInputAndRefreshesHistory() {
        val gateway = FakeGateway()
        val vm = viewModel(gateway)
        val entry = HistoryEntry("id-1", "Backup_a.zenkitbak", 1L, 10L, BackupCounts(contacts = 1), null)

        assertFalse(vm.renameBackup(entry, "   "))
        assertTrue(gateway.renameCalls.isEmpty())
        assertTrue(vm.state.value.message!!.text.contains("文件名无效"))

        assertFalse(vm.renameBackup(entry, "Backup_a.zenkitbak"))
        assertTrue(gateway.renameCalls.isEmpty())
        assertEquals("文件名未变化", vm.state.value.message?.text)

        gateway.history = listOf(HistoryEntry("id-1", "周末备份.zenkitbak", 1L, 10L, BackupCounts(contacts = 1), null))
        assertTrue(vm.renameBackup(entry, " 周末备份 "))
        assertEquals(listOf("id-1" to "周末备份.zenkitbak"), gateway.renameCalls)
        assertEquals("已重命名为：周末备份.zenkitbak", vm.state.value.message?.text)
        assertEquals("周末备份.zenkitbak", vm.state.value.history.single().fileName)

        gateway.renameResult = false
        assertTrue(vm.renameBackup(entry, "另一个名字"))
        assertTrue(vm.state.value.message!!.text.contains("重命名失败"))
    }

    @Test
    fun deleteBackupRefreshesHistoryAndReportsResult() {
        val gateway = FakeGateway()
        val vm = viewModel(gateway)
        val entry = HistoryEntry("id-2", "Backup_b.zenkitbak", 1L, 10L, BackupCounts(contacts = 1), null)
        gateway.history = listOf(entry)

        vm.deleteBackup(entry)
        assertEquals(listOf("id-2"), gateway.deleteCalls)
        assertEquals("已删除：Backup_b.zenkitbak", vm.state.value.message?.text)
        assertEquals(1, vm.state.value.history.size)
        assertFalse(vm.state.value.historyLoading)

        gateway.deleteResult = false
        vm.deleteBackup(entry)
        assertTrue(vm.state.value.message!!.text.contains("删除失败"))
    }

    @Test
    fun saveExportCopyFindsExportedEntryAndReportsResult() {
        val gateway = FakeGateway().apply { granted.addAll(DataType.entries) }
        gateway.history = listOf(
            HistoryEntry("id-copy", "Backup_test.zenkitbak", 1_767_000_000_000, 2048, BackupCounts(contacts = 1), null),
        )
        val vm = viewModel(gateway)

        // 尚未导出时不能另存
        assertFalse(vm.saveExportCopy("content://sdcard/Backup_test.zenkitbak"))
        assertTrue(gateway.copyCalls.isEmpty())
        assertEquals("请先完成一次备份", vm.state.value.message?.text)

        assertTrue(vm.startExport())
        assertFalse(vm.saveExportCopy("  "))
        assertTrue(gateway.copyCalls.isEmpty())

        val target = "content://com.android.externalstorage.documents/document/sdcard%3ABackup_test.zenkitbak"
        assertTrue(vm.saveExportCopy(target))
        assertEquals(listOf("id-copy" to target), gateway.copyCalls)
        assertEquals("已另存到所选位置：Backup_test.zenkitbak", vm.state.value.message?.text)

        gateway.copyResult = false
        assertTrue(vm.saveExportCopy(target))
        assertEquals("另存失败，请重新选择保存位置", vm.state.value.message?.text)
    }

    @Test
    fun notifyMissingPermissionsAndDismissMessage() {
        val vm = viewModel()
        vm.notifyMissingPermissions(listOf(DataType.CONTACTS, DataType.SMS))
        val message = vm.state.value.message!!
        assertEquals("请先完成「通讯录、短信」权限授权", message.text)
        vm.dismissMessage(message.id + 100)
        assertNotNull(vm.state.value.message)
        vm.dismissMessage(message.id)
        assertNull(vm.state.value.message)
        vm.notifyMissingPermissions(emptyList())
        assertNull(vm.state.value.message)
    }

    @Test
    fun inspectBackupAndClearImportAreBlockedWhileRestoring() {
        val release = CompletableDeferred<RestoreSummary>()
        val gateway = FakeGateway().apply {
            granted.add(DataType.CONTACTS)
            inspectResult = InspectResult.Success(preview(listOf(ContactRecord("测试甲"))))
            restoreImpl = { _, _, _, _ -> release.await() }
        }
        val vm = viewModel(gateway)
        vm.onResume()
        vm.inspectBackup("content://demo")
        assertNotNull(vm.state.value.importPreview)

        assertTrue(vm.restoreContacts())
        assertTrue(vm.state.value.restoring)

        // 恢复进行中：切换备份被忽略并提示，当前预览与进度保持不变
        vm.inspectBackup("content://other")
        assertEquals("正在恢复联系人，请稍候或先取消恢复", vm.state.value.message?.text)
        assertNotNull(vm.state.value.importPreview)
        assertTrue(vm.state.value.restoring)
        assertEquals(RestoreProgress(0, 1), vm.state.value.restoreProgress)

        // 恢复进行中：清除选择同样被忽略，恢复协程不会被悄悄丢弃
        vm.clearImport()
        assertEquals("正在恢复联系人，请稍候或先取消恢复", vm.state.value.message?.text)
        assertNotNull(vm.state.value.importPreview)
        assertTrue(vm.state.value.restoring)
        assertEquals(1, gateway.restoreCalls.size)

        release.complete(RestoreSummary(total = 1, succeeded = 1, failed = 0))
        val state = vm.state.value
        assertFalse(state.restoring)
        assertNull(state.restoreProgress)
        assertEquals(1, state.restoreSummary?.succeeded)
        assertEquals("恢复完成：新增 1 条", state.message?.text)

        // 恢复结束后可以正常切换与清除
        vm.inspectBackup("content://other")
        assertFalse(vm.state.value.inspecting)
        vm.clearImport()
        assertNull(vm.state.value.importPreview)
    }

    @Test
    fun inspectKeepsLatestSelectionWhenEarlierRequestFinishesLate() {
        val first = CompletableDeferred<InspectResult>()
        val second = CompletableDeferred<InspectResult>()
        val previewA = preview(listOf(ContactRecord("旧备份")))
        val previewB = preview(listOf(ContactRecord("新备份")))
        val gateway = FakeGateway().apply {
            inspectImpl = { id, _ -> if (id == "content://a") first.await() else second.await() }
        }
        val vm = viewModel(gateway)
        vm.inspectBackup("content://a")
        assertTrue(vm.state.value.inspecting)
        vm.inspectBackup("content://b")
        second.complete(InspectResult.Success(previewB))
        assertEquals(previewB, vm.state.value.importPreview)
        assertFalse(vm.state.value.inspecting)

        // 较早的请求随后才返回，不能覆盖新选择的结果
        first.complete(InspectResult.Success(previewA))
        assertEquals("新备份", vm.state.value.importPreview?.payload?.contacts?.single()?.displayName)
        assertFalse(vm.state.value.inspecting)

        // 清除选择后在途校验结果被丢弃，不会重新写回预览或错误
        val inFlight = CompletableDeferred<InspectResult>()
        gateway.inspectImpl = { _, _ -> inFlight.await() }
        vm.inspectBackup("content://c")
        assertTrue(vm.state.value.inspecting)
        vm.clearImport()
        assertFalse(vm.state.value.inspecting)
        inFlight.complete(InspectResult.Failure("无法读取"))
        assertNull(vm.state.value.importPreview)
        assertNull(vm.state.value.importError)
    }

    @Test
    fun refreshHistoryKeepsLatestRequestAndHandlesFailure() {
        val first = CompletableDeferred<List<HistoryEntry>>()
        val second = CompletableDeferred<List<HistoryEntry>>()
        var calls = 0
        val gateway = FakeGateway().apply {
            listHistoryImpl = {
                calls++
                if (calls == 1) first.await() else second.await()
            }
        }
        val vm = viewModel(gateway)
        assertTrue(vm.state.value.historyLoading)
        vm.refreshHistory()
        val fresh = listOf(HistoryEntry("new", "New.zenkitbak", 2L, 20L, BackupCounts(contacts = 1), null))
        second.complete(fresh)
        assertEquals(fresh, vm.state.value.history)
        assertFalse(vm.state.value.historyLoading)

        // 较早的慢请求返回后不应覆盖新列表，也不会把加载态重新置位
        first.complete(listOf(HistoryEntry("old", "Old.zenkitbak", 1L, 10L, BackupCounts(contacts = 1), null)))
        assertEquals(fresh, vm.state.value.history)
        assertFalse(vm.state.value.historyLoading)

        // 列表读取失败时回退为空列表并结束加载态
        gateway.listHistoryImpl = { throw IllegalStateException("io") }
        vm.refreshHistory()
        assertTrue(vm.state.value.history.isEmpty())
        assertFalse(vm.state.value.historyLoading)
    }

    @Test
    fun saveExportCopyFallsBackToFreshHistoryWhenCacheIsEmpty() {
        val gateway = FakeGateway().apply { granted.addAll(DataType.entries) }
        val vm = viewModel(gateway)
        assertTrue(vm.startExport())
        assertTrue(vm.state.value.history.isEmpty())

        // 导出后历史刷新尚未拿到新文件：另存时主动重新拉取历史定位刚导出的文件
        val exported = HistoryEntry("id-fresh", "Backup_test.zenkitbak", 1_767_000_000_000, 2048, BackupCounts(contacts = 1), null)
        gateway.history = listOf(exported)
        val target = "content://sdcard/Backup_test.zenkitbak"
        assertTrue(vm.saveExportCopy(target))
        assertEquals(listOf("id-fresh" to target), gateway.copyCalls)
        assertEquals("已另存到所选位置：Backup_test.zenkitbak", vm.state.value.message?.text)

        // 重新拉取后仍找不到时给出明确提示且不调用复制
        gateway.history = emptyList()
        assertTrue(vm.saveExportCopy(target))
        assertEquals(1, gateway.copyCalls.size)
        assertEquals("未找到刚导出的备份文件，请在历史中确认后再试", vm.state.value.message?.text)

        // 拉取历史抛异常时同样按找不到处理，不崩溃
        gateway.listHistoryImpl = { throw IllegalStateException("io") }
        assertTrue(vm.saveExportCopy(target))
        assertEquals(1, gateway.copyCalls.size)
        assertEquals("未找到刚导出的备份文件，请在历史中确认后再试", vm.state.value.message?.text)
    }

    @Test
    fun restoreExceptionIsReportedAsFailedSummaryAndKeepsPreview() {
        val gateway = FakeGateway().apply {
            granted.add(DataType.CONTACTS)
            inspectResult = InspectResult.Success(preview(listOf(ContactRecord("甲"), ContactRecord("乙"))))
            restoreImpl = { _, _, _, _ -> throw IllegalStateException("provider 异常") }
        }
        val vm = viewModel(gateway)
        vm.onResume()
        vm.inspectBackup("content://demo")
        assertTrue(vm.restoreContacts())
        val state = vm.state.value
        assertFalse(state.restoring)
        assertNotNull(state.importPreview)
        val summary = assertNotNull(state.restoreSummary)
        assertEquals(2, summary.total)
        assertEquals(0, summary.succeeded)
        assertEquals(2, summary.failed)
        assertEquals(listOf("恢复失败：provider 异常"), summary.failures)
        assertEquals("恢复完成：新增 0 条，失败 2 条", state.message?.text)
    }

    @Test
    fun startExportIgnoresSecondCallWhileAlreadyExporting() {
        val pending = CompletableDeferred<ExportResult>()
        val gateway = FakeGateway().apply {
            granted.addAll(DataType.entries)
            exportImpl = { _, _, _ -> pending.await() }
        }
        val vm = viewModel(gateway)
        assertTrue(vm.startExport())
        assertTrue(vm.state.value.exporting)
        assertFalse(vm.startExport())
        assertEquals(1, gateway.exportCalls.size)
        pending.complete(ExportResult.Failure("备份失败：io"))
        assertFalse(vm.state.value.exporting)
        assertEquals("备份失败：io", vm.state.value.message?.text)
    }

    @Test
    fun formatRestoreMessageClampsRemainingAndOmitsZeroParts() {
        val vm = viewModel()
        // 汇总数据异常时未处理条数不出现负数
        assertEquals(
            "已取消恢复：新增 2 条",
            vm.formatRestoreMessage(RestoreSummary(total = 1, succeeded = 2, failed = 0, cancelled = true)),
        )
        assertEquals(
            "已取消恢复：新增 1 条，更新 1 条，跳过 1 条已存在，失败 1 条，未处理 1 条",
            vm.formatRestoreMessage(
                RestoreSummary(total = 5, succeeded = 1, failed = 1, cancelled = true, skipped = 1, updated = 1),
            ),
        )
        assertEquals("恢复完成：新增 0 条", vm.formatRestoreMessage(RestoreSummary(total = 0, succeeded = 0, failed = 0)))
    }

    @Test
    fun restoresSelectionStrategyPreviewAndSummaryAfterRecreate() {
        val handle = SavedStateHandle()
        val preview = preview(listOf(ContactRecord("甲"), ContactRecord("乙")))
        val summary = RestoreSummary(
            total = 2,
            succeeded = 1,
            failed = 1,
            failures = listOf("乙: 写入失败"),
            updated = 1,
        )
        val gateway = FakeGateway().apply {
            granted.add(DataType.CONTACTS)
            inspectResult = InspectResult.Success(preview)
            restoreResult = summary
        }
        val first = viewModel(gateway = gateway, savedState = handle)
        first.toggleType(DataType.CONTACTS, false)
        first.toggleType(DataType.SMS, false)
        first.onResume()
        first.inspectBackup("content://demo")
        first.setRestoreStrategy(RestoreStrategy.OVERWRITE_EXISTING)
        assertTrue(first.restoreContacts())
        assertEquals(summary, first.state.value.restoreSummary)

        // 模拟进程被回收后重建：同一 SavedStateHandle 重新创建 ViewModel
        val gateway2 = FakeGateway().apply {
            granted.add(DataType.CONTACTS)
            inspectResult = InspectResult.Success(preview)
        }
        val second = viewModel(gateway = gateway2, savedState = handle)
        assertEquals(listOf("content://demo"), gateway2.inspectCalls)
        val state = second.state.value
        assertFalse(state.inspecting)
        assertEquals(preview, state.importPreview)
        assertNull(state.importError)
        assertEquals(BackupSelection(contacts = false, sms = false), state.selection)
        assertEquals(RestoreStrategy.OVERWRITE_EXISTING, state.restoreStrategy)
        assertEquals(summary, state.restoreSummary)
    }

    @Test
    fun clearImportClearsPersistedBackupStrategyAndSummaryButKeepsSelection() {
        val handle = SavedStateHandle()
        val gateway = FakeGateway().apply {
            granted.add(DataType.CONTACTS)
            inspectResult = InspectResult.Success(preview(listOf(ContactRecord("甲"))))
        }
        val first = viewModel(gateway = gateway, savedState = handle)
        first.toggleType(DataType.CALENDAR, false)
        first.onResume()
        first.inspectBackup("content://demo")
        first.setRestoreStrategy(RestoreStrategy.OVERWRITE_EXISTING)
        first.restoreContacts()
        first.clearImport()

        val gateway2 = FakeGateway()
        val second = viewModel(gateway = gateway2, savedState = handle)
        assertTrue(gateway2.inspectCalls.isEmpty())
        val state = second.state.value
        assertNull(state.importPreview)
        assertNull(state.restoreSummary)
        assertNull(state.importError)
        assertEquals(RestoreStrategy.SKIP_EXISTING, state.restoreStrategy)
        assertEquals(BackupSelection(sms = true, callLogs = true, calendar = false), state.selection)
    }

    @Test
    fun recreateWithMissingBackupClearsPersistedPreviewAndSummary() {
        val handle = SavedStateHandle()
        val gateway = FakeGateway().apply {
            granted.add(DataType.CONTACTS)
            inspectResult = InspectResult.Success(preview(listOf(ContactRecord("甲"))))
        }
        val first = viewModel(gateway = gateway, savedState = handle)
        first.onResume()
        first.inspectBackup("content://demo")
        first.setRestoreStrategy(RestoreStrategy.OVERWRITE_EXISTING)
        first.restoreContacts()

        // 重建时备份文件已被删除：校验失败并丢弃已保存的预览与汇总
        val gateway2 = FakeGateway().apply {
            inspectResult = InspectResult.Failure("找不到备份文件")
        }
        val second = viewModel(gateway = gateway2, savedState = handle)
        assertEquals(listOf("content://demo"), gateway2.inspectCalls)
        val state = second.state.value
        assertNull(state.importPreview)
        assertEquals("找不到备份文件", state.importError)
        assertNull(state.restoreSummary)
        assertEquals(RestoreStrategy.SKIP_EXISTING, state.restoreStrategy)

        // 校验失败后不再保留备份 id，再次重建不会重复校验
        val gateway3 = FakeGateway()
        val third = viewModel(gateway = gateway3, savedState = handle)
        assertTrue(gateway3.inspectCalls.isEmpty())
        assertNull(third.state.value.importPreview)
        assertNull(third.state.value.importError)
        assertNull(third.state.value.restoreSummary)
    }

    @Test
    fun inspectFailureAndNewInspectClearPersistedState() {
        val handle = SavedStateHandle()
        val gateway = FakeGateway().apply {
            granted.add(DataType.CONTACTS)
            inspectResult = InspectResult.Success(preview(listOf(ContactRecord("甲"))))
            restoreResult = RestoreSummary(1, 1, 0, listOf("x"))
        }
        val vm = viewModel(gateway = gateway, savedState = handle)
        vm.onResume()
        vm.inspectBackup("content://demo")
        vm.setRestoreStrategy(RestoreStrategy.OVERWRITE_EXISTING)
        vm.restoreContacts()
        assertEquals(true, handle.get<Boolean>("restore_summary_present"))

        // 主动选择新文件时清空旧的恢复汇总与策略
        gateway.inspectResult = InspectResult.Success(preview(listOf(ContactRecord("乙"))))
        vm.inspectBackup("content://next")
        assertNull(vm.state.value.restoreSummary)
        assertEquals(RestoreStrategy.SKIP_EXISTING, vm.state.value.restoreStrategy)
        assertNull(handle.get<Boolean>("restore_summary_present"))
        assertEquals("content://next", handle.get<String>("inspected_backup_id"))

        // 校验失败：备份 id、汇总与策略一并清除，重建后保持空态
        gateway.inspectResult = InspectResult.Failure("无法读取")
        vm.inspectBackup("content://broken")
        assertNull(handle.get<String>("inspected_backup_id"))
        assertNull(handle.get<String>("restore_strategy"))
        assertNull(handle.get<Boolean>("restore_summary_present"))
        assertNull(vm.state.value.restoreSummary)
        val rebuilt = viewModel(gateway = gateway, savedState = handle)
        assertNull(rebuilt.state.value.importPreview)
        assertNull(rebuilt.state.value.importError)
        assertEquals(RestoreStrategy.SKIP_EXISTING, rebuilt.state.value.restoreStrategy)
    }

    @Test
    fun restoreClearsPersistedSummaryUntilCompletion() {
        val handle = SavedStateHandle()
        val pending = CompletableDeferred<RestoreSummary>()
        val gateway = FakeGateway().apply {
            granted.add(DataType.CONTACTS)
            inspectResult = InspectResult.Success(preview(listOf(ContactRecord("甲"))))
            restoreResult = RestoreSummary(1, 1, 0, listOf("旧失败"))
        }
        val vm = viewModel(gateway = gateway, savedState = handle)
        vm.onResume()
        vm.inspectBackup("content://demo")
        vm.restoreContacts()
        assertEquals(true, handle.get<Boolean>("restore_summary_present"))

        gateway.restoreImpl = { _, _, _, _ -> pending.await() }
        assertTrue(vm.restoreContacts())
        // 恢复进行中：先清掉旧的持久化汇总，完成后写入新的汇总
        assertNull(handle.get<Boolean>("restore_summary_present"))
        assertNull(vm.state.value.restoreSummary)
        val completed = RestoreSummary(
            total = 2,
            succeeded = 1,
            failed = 1,
            failures = listOf("新失败"),
            updated = 1,
            cancelled = true,
        )
        pending.complete(completed)
        assertEquals(true, handle.get<Boolean>("restore_summary_present"))
        assertEquals(2, handle.get<Int>("restore_summary_total"))
        assertEquals(1, handle.get<Int>("restore_summary_updated"))
        assertEquals(true, handle.get<Boolean>("restore_summary_cancelled"))
        assertEquals(arrayListOf("新失败"), handle.get<ArrayList<String>>("restore_summary_failures"))
        assertEquals(completed, vm.state.value.restoreSummary)
    }

    @Test
    fun savedStateFallsBackForUnknownStrategyAndMissingFields() {
        val handle = SavedStateHandle(
            mapOf(
                "restore_strategy" to "UNKNOWN",
                "selection_contacts" to false,
                "selection_sms" to false,
                "inspected_backup_id" to null,
                "restore_summary_present" to true,
                "restore_summary_total" to 9,
                "restore_summary_failures" to arrayListOf("a", "b"),
            ),
        )
        val gateway = FakeGateway()
        val settings = BackupSettings(defaultSms = true, defaultCallLogs = false, defaultCalendar = true)
        val vm = viewModel(gateway = gateway, settingsStore = FakeSettingsStore(settings), savedState = handle)
        val state = vm.state.value
        assertEquals(BackupSelection(contacts = false, sms = false, callLogs = false, calendar = true), state.selection)
        assertEquals(RestoreStrategy.SKIP_EXISTING, state.restoreStrategy)
        assertNull(state.restoreSummary)
        assertTrue(gateway.inspectCalls.isEmpty())
        assertNull(state.importPreview)
        assertNull(state.importError)
    }

    @Test
    fun startExportWithPasswordForwardsPasswordAndMarksEncryptedMessage() {
        val handle = SavedStateHandle()
        val gateway = FakeGateway().apply { granted.addAll(DataType.entries) }
        val vm = viewModel(gateway, savedState = handle)
        assertTrue(vm.startExport("secret-pass"))
        val state = vm.state.value
        assertEquals(listOf<String?>("secret-pass"), gateway.exportPasswords)
        val result = assertIs<ExportResult.Success>(state.exportResult)
        assertTrue(result.info.encrypted)
        assertEquals("备份完成：Backup_test.zenkitbak（已加密）", state.message?.text)
        // 密码只透传给网关，不写入界面状态或持久化的 SavedStateHandle
        handle.keys().forEach { key ->
            assertFalse(handle.get<Any?>(key)?.toString()?.contains("secret-pass") == true, key)
        }
    }

    @Test
    fun startExportRejectsInvalidPasswordBeforeCallingGateway() {
        val gateway = FakeGateway().apply { granted.addAll(DataType.entries) }
        val vm = viewModel(gateway)
        assertFalse(vm.startExport(""))
        assertEquals("密码不能为空", vm.state.value.message?.text)
        assertFalse(vm.startExport("abc"))
        assertEquals("密码至少 4 位", vm.state.value.message?.text)
        assertTrue(gateway.exportCalls.isEmpty())
        assertTrue(gateway.exportPasswords.isEmpty())
        assertFalse(vm.state.value.exporting)
    }

    @Test
    fun inspectEncryptedBackupPromptsForPasswordAndUnlocksWithCorrectPassword() {
        val handle = SavedStateHandle()
        val unlockedPreview = preview(listOf(ContactRecord("测试甲")), encrypted = true)
        val gateway = FakeGateway().apply {
            inspectImpl = { _, password ->
                when (password) {
                    null -> InspectResult.NeedsPassword
                    "wrong-pass" -> InspectResult.Failure(BackupCrypto.MESSAGE_WRONG_PASSWORD)
                    else -> InspectResult.Success(unlockedPreview)
                }
            }
        }
        val vm = viewModel(gateway, savedState = handle)
        vm.inspectBackup("content://enc")
        var state = vm.state.value
        assertFalse(state.inspecting)
        assertTrue(state.importNeedsPassword)
        assertNull(state.importPreview)
        assertNull(state.importError)
        assertNull(state.importPasswordError)
        assertEquals(listOf<String?>(null), gateway.inspectPasswords)
        assertEquals("content://enc", handle.get<String>("inspected_backup_id"))

        // 空密码只提示，不发起新的校验请求
        assertFalse(vm.submitImportPassword(""))
        state = vm.state.value
        assertTrue(state.importNeedsPassword)
        assertEquals("请输入密码", state.importPasswordError)
        assertEquals(1, gateway.inspectCalls.size)

        // 密码错误：明确提示并保留待解锁状态，可以继续重试
        assertTrue(vm.submitImportPassword("wrong-pass"))
        state = vm.state.value
        assertTrue(state.importNeedsPassword)
        assertEquals(BackupCrypto.MESSAGE_WRONG_PASSWORD, state.importPasswordError)
        assertNull(state.importPreview)
        assertNull(state.importError)
        assertEquals("content://enc", handle.get<String>("inspected_backup_id"))

        // 正确密码：显示解密后的预览并清除解锁提示
        assertTrue(vm.submitImportPassword("secret-pass"))
        state = vm.state.value
        assertFalse(state.importNeedsPassword)
        assertNull(state.importPasswordError)
        assertEquals(unlockedPreview, state.importPreview)
        assertEquals(true, state.importPreview?.encrypted)
        assertEquals(listOf(null, "wrong-pass", "secret-pass"), gateway.inspectPasswords)
        handle.keys().forEach { key ->
            assertFalse(handle.get<Any?>(key)?.toString()?.contains("secret-pass") == true, key)
        }

        // 清除导入选择时一并清理解锁提示与持久化的备份 id
        vm.clearImport()
        state = vm.state.value
        assertFalse(state.importNeedsPassword)
        assertNull(state.importPasswordError)
        assertNull(handle.get<String>("inspected_backup_id"))
        assertFalse(vm.submitImportPassword("secret-pass"))
        assertEquals("请先选择要导入的备份文件", vm.state.value.message?.text)
        assertEquals(3, gateway.inspectCalls.size)
    }

    @Test
    fun encryptedBackupPromptsAgainAfterRecreateWithoutPersistingPassword() {
        val handle = SavedStateHandle()
        val gateway = FakeGateway().apply {
            inspectImpl = { _, password ->
                if (password == null) InspectResult.NeedsPassword else InspectResult.Success(preview(listOf(ContactRecord("甲")), encrypted = true))
            }
        }
        val first = viewModel(gateway, savedState = handle)
        first.inspectBackup("content://enc")
        assertTrue(first.submitImportPassword("secret-pass"))
        assertNotNull(first.state.value.importPreview)

        // 进程被回收后重建：只保留备份 id，不带密码重新校验并再次提示解锁
        val gateway2 = FakeGateway().apply {
            inspectImpl = { _, password ->
                if (password == null) InspectResult.NeedsPassword else InspectResult.Success(preview(listOf(ContactRecord("甲")), encrypted = true))
            }
        }
        val second = viewModel(gateway2, savedState = handle)
        assertEquals(listOf<String?>(null), gateway2.inspectPasswords)
        val state = second.state.value
        assertTrue(state.importNeedsPassword)
        assertNull(state.importPreview)
        assertNull(state.importError)
    }

    @Test
    fun genericInspectFailureAndNewSelectionClearPasswordPromptState() {
        val handle = SavedStateHandle()
        val gateway = FakeGateway().apply {
            inspectImpl = { id, password ->
                when {
                    id.endsWith("enc") && password == null -> InspectResult.NeedsPassword
                    else -> InspectResult.Failure("备份文件已损坏")
                }
            }
        }
        val vm = viewModel(gateway, savedState = handle)
        vm.inspectBackup("content://enc")
        assertTrue(vm.state.value.importNeedsPassword)

        // 改为选择损坏的普通备份：清掉旧的解锁提示与持久化 id
        vm.inspectBackup("content://broken")
        val state = vm.state.value
        assertFalse(state.importNeedsPassword)
        assertNull(state.importPasswordError)
        assertEquals("备份文件已损坏", state.importError)
        assertNull(handle.get<String>("inspected_backup_id"))
    }

    @Test
    fun submitImportPasswordBlockedWhileInspectingOrRestoring() {
        val slow = CompletableDeferred<InspectResult>()
        val gateway = FakeGateway().apply {
            granted.add(DataType.CONTACTS)
            inspectImpl = { id, _ ->
                if (id == "content://slow") slow.await() else InspectResult.Success(preview(listOf(ContactRecord("甲"))))
            }
        }
        val vm = viewModel(gateway)
        vm.onResume()
        vm.inspectBackup("content://slow")
        assertTrue(vm.state.value.inspecting)
        assertFalse(vm.submitImportPassword("secret-pass"))
        assertEquals(listOf<String?>(null), gateway.inspectPasswords)
        slow.complete(InspectResult.Success(preview(listOf(ContactRecord("甲")))))
        assertFalse(vm.state.value.inspecting)

        // 恢复进行中不能提交密码
        val release = CompletableDeferred<RestoreSummary>()
        gateway.restoreImpl = { _, _, _, _ -> release.await() }
        assertTrue(vm.restoreContacts())
        assertFalse(vm.submitImportPassword("secret-pass"))
        assertEquals("正在恢复联系人，请稍候或先取消恢复", vm.state.value.message?.text)
        release.complete(RestoreSummary(1, 1, 0))
    }
}

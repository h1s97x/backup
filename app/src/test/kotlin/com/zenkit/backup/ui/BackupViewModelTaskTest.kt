package com.zenkit.backup.ui

import androidx.lifecycle.SavedStateHandle
import com.zenkit.backup.domain.BackupCounts
import com.zenkit.backup.domain.BackupGateway
import com.zenkit.backup.domain.BackupManifest
import com.zenkit.backup.domain.BackupPayload
import com.zenkit.backup.domain.BackupSelection
import com.zenkit.backup.domain.BackupSettings
import com.zenkit.backup.domain.BackupTask
import com.zenkit.backup.domain.ContactRecord
import com.zenkit.backup.domain.DataType
import com.zenkit.backup.domain.DeviceInfo
import com.zenkit.backup.domain.ExportCheckpoint
import com.zenkit.backup.domain.ExportInfo
import com.zenkit.backup.domain.ExportResult
import com.zenkit.backup.domain.ExportStage
import com.zenkit.backup.domain.ExportStageEntry
import com.zenkit.backup.domain.HistoryEntry
import com.zenkit.backup.domain.ImportPreview
import com.zenkit.backup.domain.InspectResult
import com.zenkit.backup.domain.LabeledValue
import com.zenkit.backup.domain.ManifestFile
import com.zenkit.backup.domain.RestoreItemStatus
import com.zenkit.backup.domain.RestoreJournal
import com.zenkit.backup.domain.RestoreOptions
import com.zenkit.backup.domain.RestorePlan
import com.zenkit.backup.domain.RestorePlanner
import com.zenkit.backup.domain.RestoreStrategy
import com.zenkit.backup.domain.RestoreSummary
import com.zenkit.backup.domain.RestoreTaskResult
import com.zenkit.backup.domain.RestoreTaskState
import com.zenkit.backup.domain.RestoreUndoLog
import com.zenkit.backup.domain.RollbackSummary
import com.zenkit.backup.domain.SettingsStore
import com.zenkit.backup.domain.TaskStageStatus
import com.zenkit.backup.domain.TaskStatus
import com.zenkit.backup.domain.UndoEntry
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

/** 任务化备份 / 恢复预演 / 回滚在视图模型层的接线测试（网关为纯内存假实现）。 */
class BackupViewModelTaskTest {

    private data class RestoreTaskCall(
        val payload: BackupPayload,
        val options: RestoreOptions,
        val backupId: String,
        val fileName: String,
        val retryFailedOnly: Boolean,
    )

    private class TaskGateway : BackupGateway {
        val granted = mutableSetOf<DataType>()
        var history: List<HistoryEntry> = emptyList()
        var inspectResult: InspectResult = InspectResult.Failure("找不到备份文件")
        val inspectCalls = mutableListOf<Pair<String, String?>>()

        val legacyExportCalls = mutableListOf<BackupSelection>()
        val legacyRestoreCalls = mutableListOf<BackupPayload>()

        val exportTaskCalls = mutableListOf<BackupSelection>()
        val exportTaskPasswords = mutableListOf<String?>()
        var exportTaskImpl: (
            suspend (BackupSelection, String?, (ExportStage) -> Unit, (BackupTask) -> Unit, () -> Boolean) -> ExportResult
        )? = null
        var pendingExport: ExportCheckpoint? = null
        var pendingExportError: String? = null
        var discardResult: Boolean = false
        var discardCalls: Int = 0

        val planCalls = mutableListOf<RestoreOptions>()
        var planResult: RestorePlan? = null
        var planError: String? = null

        val restoreTaskCalls = mutableListOf<RestoreTaskCall>()
        var restoreTaskImpl: (
            suspend (BackupPayload, RestoreOptions, (Int, Int) -> Unit, (BackupTask) -> Unit, () -> Boolean) ->
            RestoreTaskResult
        )? = null
        var restoreTaskError: String? = null
        var restoreTaskResult: RestoreTaskResult = RestoreTaskResult(
            summary = RestoreSummary(total = 1, succeeded = 1, failed = 0),
            journal = RestoreJournal.fresh(1).record(0, RestoreItemStatus.ADDED),
            undoLog = RestoreUndoLog(listOf(UndoEntry.InsertedContact(11L, "测试甲"))),
        )

        var pendingRestore: RestoreTaskState? = null
        var rollbackResult: RollbackSummary = RollbackSummary(supported = false, message = "当前环境不支持回滚")
        var rollbackError: String? = null
        var rollbackImpl: (suspend (() -> Boolean) -> RollbackSummary)? = null
        var rollbackCalls: Int = 0

        override fun isPermissionGranted(type: DataType): Boolean = type in granted

        override suspend fun export(
            selection: BackupSelection,
            password: String?,
            onProgress: (ExportStage) -> Unit,
        ): ExportResult {
            legacyExportCalls.add(selection)
            return ExportResult.Failure("不应走一次性导出通道")
        }

        override suspend fun listHistory(): List<HistoryEntry> = history

        override suspend fun inspect(id: String, password: String?): InspectResult {
            inspectCalls.add(id to password)
            return inspectResult
        }

        override suspend fun restoreContacts(
            payload: BackupPayload,
            options: RestoreOptions,
            onProgress: (done: Int, total: Int) -> Unit,
            isCancelled: () -> Boolean,
        ): RestoreSummary {
            legacyRestoreCalls.add(payload)
            return RestoreSummary(total = payload.contacts.size, succeeded = 0, failed = payload.contacts.size)
        }

        override suspend fun deleteBackup(id: String): Boolean = true

        override suspend fun renameBackup(id: String, newFileName: String): Boolean = true

        override suspend fun copyToUri(id: String, targetUri: String): Boolean = true

        override suspend fun exportTask(
            selection: BackupSelection,
            password: String?,
            onProgress: (ExportStage) -> Unit,
            onTaskUpdate: (BackupTask) -> Unit,
            isCancelled: () -> Boolean,
        ): ExportResult {
            exportTaskCalls.add(selection)
            exportTaskPasswords.add(password)
            val impl = exportTaskImpl
            if (impl != null) return impl(selection, password, onProgress, onTaskUpdate, isCancelled)
            onTaskUpdate(BackupTask.export("export-default", selection, 0L))
            return ExportResult.Success(
                ExportInfo(
                    fileName = "Backup_task.zenkitbak",
                    sizeBytes = 2048,
                    checksum = "a".repeat(64),
                    counts = BackupCounts(contacts = 1),
                    createdAt = 1_767_000_000_000,
                    location = "文档/Backup",
                    encrypted = password != null,
                    files = listOf(
                        ManifestFile("contacts.vcf", DataType.CONTACTS, 1, 128L, "b".repeat(64)),
                    ),
                ),
            )
        }

        override suspend fun pendingExportTask(): ExportCheckpoint? {
            pendingExportError?.let { throw IllegalStateException(it) }
            return pendingExport
        }

        override suspend fun discardExportTask(): Boolean {
            discardCalls++
            if (!discardResult) return false
            pendingExport = null
            return true
        }

        override suspend fun planRestore(payload: BackupPayload, options: RestoreOptions): RestorePlan {
            planCalls.add(options)
            planError?.let { throw IllegalStateException(it) }
            return planResult ?: RestorePlanner.plan(payload.contacts, emptyList(), options)
        }

        override suspend fun restoreTask(
            payload: BackupPayload,
            options: RestoreOptions,
            backupId: String,
            fileName: String,
            retryFailedOnly: Boolean,
            onProgress: (done: Int, total: Int) -> Unit,
            onTaskUpdate: (BackupTask) -> Unit,
            isCancelled: () -> Boolean,
        ): RestoreTaskResult {
            restoreTaskCalls.add(RestoreTaskCall(payload, options, backupId, fileName, retryFailedOnly))
            restoreTaskError?.let { throw IllegalStateException(it) }
            val impl = restoreTaskImpl
            if (impl != null) return impl(payload, options, onProgress, onTaskUpdate, isCancelled)
            onProgress(payload.contacts.size, payload.contacts.size)
            onTaskUpdate(BackupTask.restore("restore-default", payload.contacts.size, 0L))
            return restoreTaskResult
        }

        override suspend fun pendingRestoreTask(): RestoreTaskState? = pendingRestore

        override suspend fun rollbackRestore(isCancelled: () -> Boolean): RollbackSummary {
            rollbackCalls++
            rollbackError?.let { throw IllegalStateException(it) }
            val impl = rollbackImpl
            if (impl != null) return impl(isCancelled)
            return rollbackResult
        }
    }

    private class FakeSettingsStore(var settings: BackupSettings = BackupSettings()) : SettingsStore {
        override fun load(): BackupSettings = settings

        override fun save(settings: BackupSettings) {
            this.settings = settings
        }
    }

    private fun viewModel(
        gateway: TaskGateway = TaskGateway(),
        savedState: SavedStateHandle = SavedStateHandle(),
    ) = BackupViewModel(gateway, FakeSettingsStore(), CoroutineScope(Dispatchers.Unconfined), savedState)

    private fun preview(
        contacts: List<ContactRecord>,
        files: List<ManifestFile> = emptyList(),
    ): ImportPreview {
        val payload = BackupPayload(contacts = contacts)
        return ImportPreview(
            fileName = "Backup_demo.zenkitbak",
            createdAt = 1_767_000_000_000,
            sizeBytes = 1234,
            manifest = BackupManifest(
                format = "zenkitbak",
                formatVersion = 1,
                app = "com.zenkit.backup",
                appVersion = "0.0.1",
                createdAt = 1_767_000_000_000,
                device = DeviceInfo(),
                counts = payload.counts(),
                files = files,
                payloadSha256 = "0".repeat(64),
            ),
            payload = payload,
        )
    }

    private fun contacts(count: Int): List<ContactRecord> = (1..count).map { index ->
        ContactRecord("测试$index", phones = listOf(LabeledValue("1380000000$index", "CELL")))
    }

    private fun checkpoint(selection: BackupSelection = BackupSelection()): ExportCheckpoint = ExportCheckpoint(
        taskId = "export-1",
        selection = selection,
        createdAt = 1_767_000_000_000,
        updatedAt = 1_767_000_100_000,
        entries = mapOf(
            DataType.CONTACTS to ExportStageEntry(
                type = DataType.CONTACTS,
                count = 12,
                bytes = 2048L,
                sha256 = "c".repeat(64),
                fileName = "resume-contacts.bin",
            ),
        ),
        status = TaskStatus.CANCELLED,
    )

    private fun pendingRestoreState(
        backupId: String = "content://demo",
        strategy: RestoreStrategy = RestoreStrategy.SKIP_EXISTING,
        failed: Int = 1,
    ): RestoreTaskState {
        val journal = RestoreJournal(total = 2)
            .record(0, RestoreItemStatus.ADDED)
            .record(1, if (failed > 0) RestoreItemStatus.FAILED else RestoreItemStatus.ADDED)
        return RestoreTaskState(
            backupId = backupId,
            fileName = "Backup_demo.zenkitbak",
            strategy = strategy,
            journal = journal,
            undoLog = RestoreUndoLog(listOf(UndoEntry.InsertedContact(11L, "测试1"))),
            updatedAt = 1_767_000_100_000,
        )
    }

    private fun inspectedViewModel(
        gateway: TaskGateway,
        contactCount: Int = 2,
        files: List<ManifestFile> = emptyList(),
    ): BackupViewModel {
        gateway.granted.add(DataType.CONTACTS)
        gateway.inspectResult = InspectResult.Success(preview(contacts(contactCount), files))
        val vm = viewModel(gateway)
        vm.inspectBackup("content://demo")
        return vm
    }

    @Test
    fun initLoadsPendingExportAndPendingRestore() {
        val gateway = TaskGateway().apply {
            pendingExport = checkpoint()
            pendingRestore = pendingRestoreState()
        }
        val vm = viewModel(gateway)
        val state = vm.state.value
        assertEquals("export-1", state.pendingExport?.taskId)
        assertTrue(state.pendingExportMatchesSelection)
        assertEquals(1, state.pendingExport?.entries?.size)
        assertEquals("content://demo", state.pendingRestore?.backupId)
        assertTrue(state.rollbackAvailable)
        assertEquals(1, state.retryableCount)
    }

    @Test
    fun pendingTasksFallBackToNullWhenGatewayThrows() {
        val gateway = TaskGateway().apply { pendingExportError = "检查点损坏" }
        val vm = viewModel(gateway)
        assertNull(vm.state.value.pendingExport)
        assertNull(vm.state.value.pendingRestore)
    }

    @Test
    fun startExportUsesTaskChannelAndReportsStageUpdates() {
        val gateway = TaskGateway().apply { granted.addAll(DataType.entries) }
        val vm = viewModel(gateway)
        var taskDuringExport: BackupTask? = null
        var stageDuringExport: ExportStage? = null
        gateway.exportTaskImpl = { selection, _, onProgress, onTaskUpdate, _ ->
            onTaskUpdate(BackupTask.export("export-1", selection, 0L))
            onProgress(ExportStage.PACKING)
            taskDuringExport = vm.state.value.exportTask
            stageDuringExport = vm.state.value.exportStage
            onTaskUpdate(
                BackupTask.export("export-1", selection, 0L).withStage(DataType.CONTACTS.key) {
                    it.copy(status = TaskStageStatus.DONE, count = 5, bytes = 512L)
                },
            )
            ExportResult.Success(
                ExportInfo(
                    fileName = "Backup_task.zenkitbak",
                    sizeBytes = 1024,
                    checksum = "a".repeat(64),
                    counts = BackupCounts(contacts = 5),
                    createdAt = 1_767_000_000_000,
                    location = "文档/Backup",
                    files = listOf(ManifestFile("contacts.vcf", DataType.CONTACTS, 5, 512L, "b".repeat(64))),
                ),
            )
        }
        assertTrue(vm.startExport())
        assertEquals(listOf(BackupSelection()), gateway.exportTaskCalls)
        assertTrue(gateway.legacyExportCalls.isEmpty())
        assertNotNull(taskDuringExport)
        assertEquals(ExportStage.PACKING, stageDuringExport)

        val state = vm.state.value
        assertFalse(state.exporting)
        assertNull(state.exportStage)
        assertIs<ExportResult.Success>(state.exportResult)
        assertEquals(1, state.exportTask?.finishedStages)
        assertEquals("备份完成：Backup_task.zenkitbak", state.message?.text)
        val verification = state.exportVerification
        assertNotNull(verification)
        assertEquals(1, verification.entries.size)
        assertEquals(5, verification.totalCount)
    }

    @Test
    fun cancelExportStopsTaskAndKeepsFinishedStagesForResume() {
        val gateway = TaskGateway().apply { granted.addAll(DataType.entries) }
        val vm = viewModel(gateway)
        var cancelFlagBefore = false
        var cancelFlagAfter = false
        gateway.exportTaskImpl = { selection, _, _, onTaskUpdate, isCancelled ->
            cancelFlagBefore = isCancelled()
            onTaskUpdate(
                BackupTask.export("export-1", selection, 0L).withStage(DataType.CONTACTS.key) {
                    it.copy(status = TaskStageStatus.DONE, count = 3, bytes = 256L)
                },
            )
            vm.cancelExport()
            cancelFlagAfter = isCancelled()
            gateway.pendingExport = checkpoint(selection)
            ExportResult.Cancelled("备份已取消，已完成 1 类数据，可继续备份")
        }
        assertTrue(vm.startExport())
        assertFalse(cancelFlagBefore)
        assertTrue(cancelFlagAfter)
        val state = vm.state.value
        assertFalse(state.exporting)
        assertFalse(state.exportCancelRequested)
        assertIs<ExportResult.Cancelled>(state.exportResult)
        assertEquals("备份已取消，已完成 1 类数据，可继续备份", state.message?.text)
        assertEquals(1, state.exportTask?.finishedStages)
        assertEquals("export-1", state.pendingExport?.taskId)

        // 非导出状态下再次取消不会改变状态
        vm.cancelExport()
        assertFalse(vm.state.value.exportCancelRequested)
    }

    @Test
    fun discardExportTaskClearsPendingExportAndReportsWhenNothingToDiscard() {
        val gateway = TaskGateway().apply {
            granted.addAll(DataType.entries)
            pendingExport = checkpoint()
            discardResult = true
        }
        val vm = viewModel(gateway)
        vm.discardExportTask()
        assertEquals(1, gateway.discardCalls)
        assertNull(vm.state.value.pendingExport)
        assertEquals("已放弃未完成的备份任务，暂存文件已清理", vm.state.value.message?.text)

        gateway.discardResult = false
        vm.discardExportTask()
        assertEquals(2, gateway.discardCalls)
        assertEquals("当前没有可放弃的备份任务", vm.state.value.message?.text)
    }

    @Test
    fun discardExportTaskIgnoredWhileExporting() {
        val pending = CompletableDeferred<ExportResult>()
        val gateway = TaskGateway().apply {
            granted.addAll(DataType.entries)
            pendingExport = checkpoint()
            discardResult = true
            exportTaskImpl = { _, _, _, _, _ -> pending.await() }
        }
        val vm = viewModel(gateway)
        assertTrue(vm.startExport())
        vm.discardExportTask()
        assertEquals(0, gateway.discardCalls)
        assertNotNull(vm.state.value.pendingExport)
        pending.complete(ExportResult.Cancelled("已取消"))
        assertFalse(vm.state.value.exporting)
    }

    @Test
    fun prepareRestoreListsPlanWithoutWritingAnything() {
        val gateway = TaskGateway()
        val vm = inspectedViewModel(gateway)
        assertTrue(vm.prepareRestore())
        val plan = assertNotNull(vm.state.value.restorePlan)
        assertTrue(plan.available)
        assertEquals(2, plan.toAdd.size)
        assertEquals(2, plan.writeCount)
        assertEquals(listOf(RestoreOptions(RestoreStrategy.SKIP_EXISTING)), gateway.planCalls)
        assertFalse(vm.state.value.restorePlanLoading)
        assertTrue(gateway.restoreTaskCalls.isEmpty())
        assertFalse(vm.state.value.restoring)
    }

    @Test
    fun prepareRestoreRequiresPreviewPermissionAndContacts() {
        val noPreview = viewModel(TaskGateway().apply { granted.add(DataType.CONTACTS) })
        assertFalse(noPreview.prepareRestore())
        assertEquals("请先选择并校验备份文件", noPreview.state.value.message?.text)

        val gateway = TaskGateway()
        gateway.inspectResult = InspectResult.Success(preview(contacts(1)))
        val noPermission = viewModel(gateway)
        noPermission.inspectBackup("content://demo")
        assertFalse(noPermission.prepareRestore())
        assertTrue(noPermission.state.value.message?.text?.contains("通讯录") == true)
        assertTrue(gateway.planCalls.isEmpty())

        val emptyGateway = TaskGateway().apply {
            granted.add(DataType.CONTACTS)
            inspectResult = InspectResult.Success(preview(emptyList()))
        }
        val empty = viewModel(emptyGateway)
        empty.inspectBackup("content://demo")
        assertFalse(empty.prepareRestore())
        assertEquals("备份中没有联系人，无需恢复", empty.state.value.message?.text)
    }

    @Test
    fun prepareRestoreFailureProducesUnavailablePlanAndBlocksRestore() {
        val gateway = TaskGateway()
        val vm = inspectedViewModel(gateway)
        gateway.planError = "读不到本机联系人"
        assertTrue(vm.prepareRestore())
        val plan = assertNotNull(vm.state.value.restorePlan)
        assertFalse(plan.available)
        assertTrue(plan.unavailableReason.contains("恢复预演失败"))
        assertFalse(vm.confirmRestorePlan())
        assertTrue(gateway.restoreTaskCalls.isEmpty())
        assertEquals("当前无法预演恢复结果，请先解决预演失败的原因后重试", vm.state.value.message?.text)
    }

    @Test
    fun confirmRestorePlanStartsTaskWithBackupIdAndFileName() {
        val gateway = TaskGateway()
        val vm = inspectedViewModel(gateway)
        assertTrue(vm.prepareRestore())
        assertTrue(vm.confirmRestorePlan())
        assertEquals(1, gateway.restoreTaskCalls.size)
        val call = gateway.restoreTaskCalls.single()
        assertEquals("content://demo", call.backupId)
        assertEquals("Backup_demo.zenkitbak", call.fileName)
        assertFalse(call.retryFailedOnly)
        assertEquals(RestoreStrategy.SKIP_EXISTING, call.options.strategy)
        assertTrue(gateway.legacyRestoreCalls.isEmpty())

        val state = vm.state.value
        assertFalse(state.restoring)
        assertNull(state.restorePlan)
        assertEquals(1, state.restoreSummary?.succeeded)
        assertTrue(state.restoreRollbackAvailable)
        assertTrue(state.rollbackAvailable)
        assertEquals("恢复完成：新增 1 条", state.message?.text)
    }

    @Test
    fun confirmRestorePlanBlockedWithoutPlan() {
        val gateway = TaskGateway()
        val vm = inspectedViewModel(gateway)
        assertFalse(vm.confirmRestorePlan())
        assertTrue(gateway.restoreTaskCalls.isEmpty())
        assertEquals("请先生成恢复预演，确认后再恢复", vm.state.value.message?.text)
    }

    @Test
    fun setRestoreStrategyAndNewInspectInvalidatePlan() {
        val gateway = TaskGateway()
        val vm = inspectedViewModel(gateway)
        assertTrue(vm.prepareRestore())
        assertNotNull(vm.state.value.restorePlan)
        vm.setRestoreStrategy(RestoreStrategy.OVERWRITE_EXISTING)
        assertNull(vm.state.value.restorePlan)
        assertEquals(RestoreStrategy.OVERWRITE_EXISTING, vm.state.value.restoreStrategy)

        assertTrue(vm.prepareRestore())
        assertEquals(RestoreOptions(RestoreStrategy.OVERWRITE_EXISTING), gateway.planCalls.last())
        assertNotNull(vm.state.value.restorePlan)

        // 重新选择备份后旧预演作废，策略回到默认
        vm.inspectBackup("content://other")
        assertNull(vm.state.value.restorePlan)
        assertEquals(RestoreStrategy.SKIP_EXISTING, vm.state.value.restoreStrategy)

        assertTrue(vm.prepareRestore())
        assertNotNull(vm.state.value.restorePlan)
        vm.clearImport()
        assertNull(vm.state.value.restorePlan)
        assertNull(vm.state.value.importPreview)
    }

    @Test
    fun retryFailedRestoreOnlyRetriesFailedItems() {
        val gateway = TaskGateway().apply { pendingRestore = pendingRestoreState() }
        val vm = inspectedViewModel(gateway)
        assertEquals(1, vm.state.value.retryableCount)
        gateway.restoreTaskImpl = { _, _, _, _, _ ->
            // 全部成功后网关清空持久化的恢复记录
            gateway.pendingRestore = null
            RestoreTaskResult(
                summary = RestoreSummary(total = 2, succeeded = 1, failed = 0),
                journal = RestoreJournal(total = 2)
                    .record(0, RestoreItemStatus.ADDED)
                    .record(1, RestoreItemStatus.ADDED),
                undoLog = RestoreUndoLog(listOf(UndoEntry.InsertedContact(11L, "测试1"))),
            )
        }
        assertTrue(vm.retryFailedRestore())
        val call = gateway.restoreTaskCalls.single()
        assertTrue(call.retryFailedOnly)
        assertEquals("content://demo", call.backupId)
        assertEquals(0, vm.state.value.restoreSummary?.failed)
        assertEquals(0, vm.state.value.retryableCount)
    }

    @Test
    fun retryFailedRestoreBlockedWithoutFailuresOrForOtherBackup() {
        val gateway = TaskGateway()
        val vm = inspectedViewModel(gateway)
        assertFalse(vm.retryFailedRestore())
        assertTrue(gateway.restoreTaskCalls.isEmpty())
        assertEquals("没有需要重试的失败项", vm.state.value.message?.text)

        gateway.pendingRestore = pendingRestoreState(backupId = "content://other")
        vm.refreshPendingTasks()
        assertFalse(vm.retryFailedRestore())
        assertEquals("上次恢复记录属于其他备份，请重新预演后再恢复", vm.state.value.message?.text)

        gateway.pendingRestore = pendingRestoreState(strategy = RestoreStrategy.OVERWRITE_EXISTING)
        vm.refreshPendingTasks()
        assertFalse(vm.retryFailedRestore())
        assertEquals("恢复策略已变化，无法只重试失败项，请重新预演后再恢复", vm.state.value.message?.text)
        assertTrue(gateway.restoreTaskCalls.isEmpty())
    }

    @Test
    fun rollbackRestoreClearsAvailabilityOnSuccess() {
        val gateway = TaskGateway().apply {
            pendingRestore = pendingRestoreState()
            rollbackResult = RollbackSummary(removedContacts = 1, revertedRows = 2, removedRows = 3)
        }
        val vm = inspectedViewModel(gateway)
        assertTrue(vm.state.value.rollbackAvailable)
        assertTrue(vm.rollbackRestore())
        assertEquals(1, gateway.rollbackCalls)
        val state = vm.state.value
        assertFalse(state.rollingBack)
        assertEquals(6, state.rollbackSummary?.total)
        assertFalse(state.restoreRollbackAvailable)
        assertEquals(0, state.restoreRetryable)
        assertTrue(state.message?.text?.contains("已回滚本次恢复") == true)
        // 回滚成功后网关已清空持久化记录，界面不再提供回滚入口
        gateway.pendingRestore = null
        vm.refreshPendingTasks()
        assertFalse(vm.state.value.rollbackAvailable)
    }

    @Test
    fun rollbackRestoreBlockedWithoutRecordAndKeepsRecordOnFailure() {
        val gateway = TaskGateway()
        val vm = inspectedViewModel(gateway)
        assertFalse(vm.rollbackRestore())
        assertEquals(0, gateway.rollbackCalls)
        assertEquals("没有可回滚的恢复记录", vm.state.value.message?.text)

        gateway.pendingRestore = pendingRestoreState()
        gateway.rollbackResult = RollbackSummary(
            removedContacts = 1,
            failed = 1,
            failures = listOf("测试2: 删除失败"),
        )
        vm.refreshPendingTasks()
        assertTrue(vm.rollbackRestore())
        val state = vm.state.value
        assertTrue(state.rollbackAvailable)
        assertEquals(1, state.rollbackSummary?.failed)
        assertTrue(state.message?.text?.contains("回滚部分完成") == true)

        gateway.rollbackError = "provider 异常"
        vm.refreshPendingTasks()
        assertTrue(vm.rollbackRestore())
        assertEquals(1, vm.state.value.rollbackSummary?.failed)
        assertEquals(listOf("回滚失败：provider 异常"), vm.state.value.rollbackSummary?.failures)
        assertTrue(vm.state.value.rollbackAvailable)
    }

    @Test
    fun cancelRollbackRequestsCancellationOnlyWhileRollingBack() {
        val gateway = TaskGateway().apply { pendingRestore = pendingRestoreState() }
        val vm = inspectedViewModel(gateway)
        vm.cancelRollback()
        assertFalse(vm.state.value.rollbackCancelRequested)

        var cancelBefore = false
        var cancelAfter = false
        gateway.rollbackImpl = { isCancelled ->
            cancelBefore = isCancelled()
            vm.cancelRollback()
            cancelAfter = isCancelled() && vm.state.value.rollbackCancelRequested
            RollbackSummary(removedContacts = 1)
        }
        assertTrue(vm.rollbackRestore())
        assertFalse(cancelBefore)
        assertTrue(cancelAfter)
        assertFalse(vm.state.value.rollbackCancelRequested)
        assertFalse(vm.state.value.rollingBack)
    }

    @Test
    fun restoreTaskFailureKeepsFailedSummaryWithoutRetryOrRollback() {
        val gateway = TaskGateway()
        val vm = inspectedViewModel(gateway)
        gateway.restoreTaskError = "provider 异常"
        assertTrue(vm.prepareRestore())
        assertTrue(vm.confirmRestorePlan())
        val state = vm.state.value
        assertEquals(2, state.restoreSummary?.total)
        assertEquals(2, state.restoreSummary?.failed)
        assertEquals(listOf("恢复失败：provider 异常"), state.restoreSummary?.failures)
        assertEquals(0, state.restoreRetryable)
        assertFalse(state.restoreRollbackAvailable)
        assertEquals("恢复完成：新增 0 条，失败 2 条", state.message?.text)
    }

    @Test
    fun reverifyBackupReinspectsKeepingStrategyAndSummary() {
        val gateway = TaskGateway()
        val vm = inspectedViewModel(gateway)
        vm.setRestoreStrategy(RestoreStrategy.OVERWRITE_EXISTING)
        assertTrue(vm.prepareRestore())
        assertTrue(vm.confirmRestorePlan())
        val summaryBefore = vm.state.value.restoreSummary
        assertNotNull(summaryBefore)

        assertTrue(vm.reverifyBackup())
        assertEquals(2, gateway.inspectCalls.size)
        assertEquals("content://demo", gateway.inspectCalls.last().first)
        assertEquals(RestoreStrategy.OVERWRITE_EXISTING, vm.state.value.restoreStrategy)
        assertEquals(summaryBefore, vm.state.value.restoreSummary)
        assertNull(vm.state.value.restorePlan)
    }

    @Test
    fun reverifyBackupBlockedWithoutSelectionOrWhileRestoring() {
        val vm = viewModel(TaskGateway())
        assertFalse(vm.reverifyBackup())
        assertEquals("请先选择要导入的备份文件", vm.state.value.message?.text)

        val pending = CompletableDeferred<RestoreTaskResult>()
        val gateway = TaskGateway()
        val restoring = inspectedViewModel(gateway)
        gateway.restoreTaskImpl = { _, _, _, _, _ -> pending.await() }
        assertTrue(restoring.prepareRestore())
        assertTrue(restoring.confirmRestorePlan())
        assertTrue(restoring.state.value.restoring)
        assertFalse(restoring.reverifyBackup())
        assertEquals("正在恢复联系人，请稍候或先取消恢复", restoring.state.value.message?.text)
        pending.complete(
            RestoreTaskResult(
                summary = RestoreSummary(total = 2, succeeded = 2, failed = 0),
                journal = RestoreJournal.fresh(2),
                undoLog = RestoreUndoLog(),
            ),
        )
        assertFalse(restoring.state.value.restoring)
    }

    @Test
    fun importVerificationListsEntriesFromPreview() {
        val gateway = TaskGateway()
        val vm = inspectedViewModel(
            gateway,
            contactCount = 2,
            files = listOf(
                ManifestFile("contacts.vcf", DataType.CONTACTS, 2, 256L, "d".repeat(64)),
                ManifestFile("sms.json", DataType.SMS, 5, 1024L, "e".repeat(64)),
            ),
        )
        val verification = assertNotNull(vm.state.value.importVerification)
        assertTrue(verification.verified)
        assertEquals(2, verification.entries.size)
        assertEquals(7, verification.totalCount)
        assertEquals(1280L, verification.totalBytes)
        assertEquals("Backup_demo.zenkitbak", verification.fileName)
    }
}

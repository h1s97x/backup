package com.zenkit.backup.ui

import androidx.lifecycle.SavedStateHandle
import com.zenkit.backup.domain.AdditionalRestoreResult
import com.zenkit.backup.domain.BackupCounts
import com.zenkit.backup.domain.BackupGateway
import com.zenkit.backup.domain.BackupManifest
import com.zenkit.backup.domain.BackupPayload
import com.zenkit.backup.domain.BackupSelection
import com.zenkit.backup.domain.BackupSettings
import com.zenkit.backup.domain.CalendarEventRecord
import com.zenkit.backup.domain.ContactRecord
import com.zenkit.backup.domain.DataType
import com.zenkit.backup.domain.DeviceInfo
import com.zenkit.backup.domain.ExportInfo
import com.zenkit.backup.domain.ExportResult
import com.zenkit.backup.domain.ExportStage
import com.zenkit.backup.domain.HistoryEntry
import com.zenkit.backup.domain.ImportPreview
import com.zenkit.backup.domain.InspectResult
import com.zenkit.backup.domain.MediaRecord
import com.zenkit.backup.domain.RestoreOptions
import com.zenkit.backup.domain.RestoreSummary
import com.zenkit.backup.domain.SettingsStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 日历 / 照片视频写回通道在 ViewModel 层的启动条件、进度、取消、互斥与结果文案。 */
class BackupViewModelAdditionalRestoreTest {

    private class FakeGateway : BackupGateway {
        val granted = mutableSetOf<DataType>()
        val restoreGranted = mutableSetOf<DataType>()
        var sdk = 36
        var inspectResult: InspectResult = InspectResult.Failure("找不到备份文件")
        val additionalCalls = mutableListOf<Call>()
        var additionalResult = AdditionalRestoreResult()
        var additionalImpl: (suspend (Call, (Int, Int) -> Unit, () -> Boolean) -> AdditionalRestoreResult)? = null
        var contactsImpl: (suspend () -> RestoreSummary)? = null

        data class Call(val payload: BackupPayload, val backupId: String, val password: String?)

        override fun isPermissionGranted(type: DataType): Boolean = type in granted

        override fun isRestorePermissionGranted(type: DataType): Boolean = type in restoreGranted

        override fun deviceSdkInt(): Int = sdk

        override suspend fun export(
            selection: BackupSelection,
            password: String?,
            onProgress: (ExportStage) -> Unit,
        ): ExportResult = ExportResult.Success(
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

        override suspend fun listHistory(): List<HistoryEntry> = emptyList()

        override suspend fun inspect(id: String, password: String?): InspectResult = inspectResult

        override suspend fun restoreContacts(
            payload: BackupPayload,
            options: RestoreOptions,
            onProgress: (done: Int, total: Int) -> Unit,
            isCancelled: () -> Boolean,
        ): RestoreSummary = contactsImpl?.invoke() ?: RestoreSummary(payload.contacts.size, payload.contacts.size, 0)

        override suspend fun deleteBackup(id: String): Boolean = true

        override suspend fun renameBackup(id: String, newFileName: String): Boolean = true

        override suspend fun copyToUri(id: String, targetUri: String): Boolean = true

        override suspend fun restoreAdditional(
            payload: BackupPayload,
            backupId: String,
            password: String?,
            onProgress: (done: Int, total: Int) -> Unit,
            isCancelled: () -> Boolean,
        ): AdditionalRestoreResult {
            val call = Call(payload, backupId, password)
            additionalCalls.add(call)
            return additionalImpl?.invoke(call, onProgress, isCancelled) ?: additionalResult
        }
    }

    private class FakeSettingsStore(var settings: BackupSettings = BackupSettings()) : SettingsStore {
        override fun load(): BackupSettings = settings
        override fun save(settings: BackupSettings) {
            this.settings = settings
        }
    }

    private fun viewModel(gateway: FakeGateway = FakeGateway()) =
        BackupViewModel(gateway, FakeSettingsStore(), CoroutineScope(Dispatchers.Unconfined), SavedStateHandle())

    private fun preview(
        events: Int = 2,
        assets: Int = 3,
        contacts: Int = 1,
        encrypted: Boolean = false,
    ): ImportPreview {
        val payload = BackupPayload(
            contacts = List(contacts) { ContactRecord(displayName = "联系人$it") },
            calendarEvents = List(events) {
                CalendarEventRecord(title = "事件$it", startMillis = it.toLong(), endMillis = it + 10L, calendarName = "个人")
            },
            media = List(assets) {
                MediaRecord(path = "media/${it}_a$it.jpg", displayName = "a$it.jpg", sizeBytes = 4L, relativePath = "DCIM/Camera/")
            },
        )
        return ImportPreview(
            fileName = "Backup_demo.zenkitbak",
            createdAt = 1_767_000_000_000,
            sizeBytes = 1234,
            manifest = BackupManifest(
                format = "zenkitbak",
                formatVersion = if (assets > 0) 2 else 1,
                app = "com.zenkit.backup",
                appVersion = "0.0.5",
                createdAt = 1_767_000_000_000,
                device = DeviceInfo(),
                counts = payload.counts(),
                files = emptyList(),
                payloadSha256 = "0".repeat(64),
            ),
            payload = payload,
            encrypted = encrypted,
        )
    }

    private fun readyGateway(preview: ImportPreview = preview()): FakeGateway = FakeGateway().apply {
        granted.addAll(listOf(DataType.CONTACTS, DataType.CALENDAR, DataType.MEDIA))
        restoreGranted.addAll(listOf(DataType.CONTACTS, DataType.CALENDAR, DataType.MEDIA))
        inspectResult = InspectResult.Success(preview)
    }

    @Test
    fun startWithoutPreviewAsksToInspectFirst() {
        val vm = viewModel()
        assertFalse(vm.startAdditionalRestore())
        assertEquals("请先选择并校验备份文件", vm.state.value.message?.text)
        assertNull(vm.state.value.additionalRestore)
    }

    @Test
    fun startWithoutWritableContentExplainsNothingToWrite() {
        val gateway = readyGateway(preview(events = 0, assets = 0))
        val vm = viewModel(gateway)
        vm.inspectBackup("content://demo")
        assertFalse(vm.startAdditionalRestore())
        assertEquals("备份中没有可写回的日历事件或照片 / 视频", vm.state.value.message?.text)
        assertTrue(gateway.additionalCalls.isEmpty())
    }

    @Test
    fun startWithMissingRestorePermissionsPromptsAndRefreshes() {
        val gateway = readyGateway().apply { restoreGranted.clear() }
        val vm = viewModel(gateway)
        vm.inspectBackup("content://demo")
        assertEquals(listOf(DataType.CALENDAR, DataType.MEDIA), vm.state.value.additionalBlocked)
        assertFalse(vm.startAdditionalRestore())
        val text = assertNotNull(vm.state.value.message?.text)
        assertTrue(text.contains("日历事件、照片 / 视频"), text)
        assertTrue(text.contains("权限未齐"), text)
        assertTrue(gateway.additionalCalls.isEmpty())
        // 提示后重新读权限：授权完成再点即可开始。
        gateway.restoreGranted.addAll(listOf(DataType.CALENDAR, DataType.MEDIA))
        vm.refreshPermissions()
        assertEquals(listOf(DataType.CALENDAR, DataType.MEDIA), vm.state.value.additionalReady)
        assertEquals(5, vm.state.value.additionalTotal)
        assertTrue(vm.startAdditionalRestore())
    }

    @Test
    fun startWritesBothChannelsAndReportsResult() {
        val gateway = readyGateway().apply {
            additionalResult = AdditionalRestoreResult(
                calendar = RestoreSummary(total = 2, succeeded = 2, failed = 0),
                media = RestoreSummary(total = 3, succeeded = 2, failed = 0, skipped = 1),
            )
        }
        val vm = viewModel(gateway)
        vm.inspectBackup("content://demo")
        assertTrue(vm.startAdditionalRestore())
        val state = vm.state.value
        assertFalse(state.additionalRestoring)
        assertNull(state.additionalProgress)
        assertEquals(gateway.additionalResult, state.additionalRestore)
        assertEquals("写回完成：日历事件 新增 2 条；照片 / 视频 新增 2 条，跳过 1 条已存在", state.message?.text)
        val call = gateway.additionalCalls.single()
        assertEquals("content://demo", call.backupId)
        assertNull(call.password)
        assertEquals(2, call.payload.calendarEvents.size)
        assertEquals(3, call.payload.media.size)
    }

    @Test
    fun progressIsReportedWhileWriting() {
        val gate = CompletableDeferred<AdditionalRestoreResult>()
        val gateway = readyGateway().apply {
            additionalImpl = { _, onProgress, _ ->
                onProgress(1, 5)
                onProgress(4, 5)
                gate.await()
            }
        }
        val vm = viewModel(gateway)
        vm.inspectBackup("content://demo")
        assertTrue(vm.startAdditionalRestore())
        val running = vm.state.value
        assertTrue(running.additionalRestoring)
        assertTrue(running.restoreInProgress)
        assertEquals(RestoreProgress(4, 5), running.additionalProgress)
        assertEquals(0.8f, running.additionalProgress?.fraction)
        gate.complete(AdditionalRestoreResult(calendar = RestoreSummary(2, 2, 0)))
        assertFalse(vm.state.value.additionalRestoring)
        assertNull(vm.state.value.additionalProgress)
    }

    @Test
    fun cancelStopsAfterCurrentItemAndKeepsWrittenPart() {
        val gate = CompletableDeferred<Unit>()
        val gateway = readyGateway().apply {
            additionalImpl = { _, _, isCancelled ->
                gate.await()
                // 当前条目写完后才看到取消标记：剩余条目不计入失败。
                AdditionalRestoreResult(
                    calendar = RestoreSummary(total = 2, succeeded = 1, failed = 0, cancelled = isCancelled()),
                )
            }
        }
        val vm = viewModel(gateway)
        vm.inspectBackup("content://demo")
        // 未在写回时取消是空操作。
        vm.cancelAdditionalRestore()
        assertFalse(vm.state.value.additionalCancelRequested)
        assertTrue(vm.startAdditionalRestore())
        vm.cancelAdditionalRestore()
        assertTrue(vm.state.value.additionalCancelRequested)
        gate.complete(Unit)
        val result = assertNotNull(vm.state.value.additionalRestore)
        assertTrue(result.cancelled)
        assertFalse(vm.state.value.additionalCancelRequested)
        val text = assertNotNull(vm.state.value.message?.text)
        assertTrue(text.startsWith("已取消写回："), text)
        assertTrue(text.contains("未处理 1 条"), text)
    }

    @Test
    fun otherOperationsAreBlockedWhileWriting() {
        val gate = CompletableDeferred<AdditionalRestoreResult>()
        val gateway = readyGateway().apply { additionalImpl = { _, _, _ -> gate.await() } }
        val vm = viewModel(gateway)
        vm.inspectBackup("content://demo")
        assertTrue(vm.startAdditionalRestore())
        assertFalse(vm.startAdditionalRestore())
        assertFalse(vm.reverifyBackup())
        assertFalse(vm.submitImportPassword("secret"))
        assertFalse(vm.restoreContacts())
        assertFalse(vm.rollbackRestore())
        vm.inspectBackup("content://other")
        assertEquals("正在写回日历 / 照片视频，请稍候或先取消写回", vm.state.value.message?.text)
        vm.clearImport()
        assertNotNull(vm.state.value.importPreview)
        gate.complete(AdditionalRestoreResult(media = RestoreSummary(3, 3, 0)))
        assertFalse(vm.state.value.additionalRestoring)
        // 写回结束后切换备份不再被拦。
        assertTrue(vm.reverifyBackup())
    }

    @Test
    fun gatewayExceptionBecomesPerChannelFailure() {
        val gateway = readyGateway().apply {
            additionalImpl = { _, _, _ -> throw IOException("存储空间不足") }
        }
        val vm = viewModel(gateway)
        vm.inspectBackup("content://demo")
        assertTrue(vm.startAdditionalRestore())
        val result = assertNotNull(vm.state.value.additionalRestore)
        assertEquals(2, result.calendar?.failed)
        assertEquals(3, result.media?.failed)
        assertEquals(listOf("写回失败：存储空间不足"), result.calendar?.failures)
        assertEquals(listOf("写回失败：存储空间不足"), result.media?.failures)
        assertFalse(vm.state.value.additionalRestoring)
        assertTrue(vm.state.value.message!!.text.contains("失败 2 条"))
    }

    @Test
    fun encryptedBackupPasswordIsPassedThroughWithoutPersisting() {
        val gateway = readyGateway(preview(encrypted = true)).apply {
            inspectResult = InspectResult.NeedsPassword
        }
        val savedState = SavedStateHandle()
        val vm = BackupViewModel(gateway, FakeSettingsStore(), CoroutineScope(Dispatchers.Unconfined), savedState)
        vm.inspectBackup("content://enc")
        assertTrue(vm.state.value.importNeedsPassword)
        gateway.inspectResult = InspectResult.Success(preview(encrypted = true))
        assertTrue(vm.submitImportPassword("correct horse"))
        assertTrue(vm.startAdditionalRestore())
        assertEquals("correct horse", gateway.additionalCalls.single().password)
        // 密码只留在内存：SavedStateHandle 里不出现密码。
        assertTrue(savedState.keys().none { it.contains("password", ignoreCase = true) })
    }

    @Test
    fun switchingBackupClearsPreviousAdditionalResult() {
        val gateway = readyGateway().apply {
            additionalResult = AdditionalRestoreResult(calendar = RestoreSummary(2, 2, 0))
        }
        val vm = viewModel(gateway)
        vm.inspectBackup("content://demo")
        assertTrue(vm.startAdditionalRestore())
        assertNotNull(vm.state.value.additionalRestore)
        vm.inspectBackup("content://demo-2")
        assertNull(vm.state.value.additionalRestore)
        assertNull(vm.state.value.additionalProgress)
    }

    @Test
    fun formatAdditionalMessageCoversEmptyCancelledAndFailed() {
        val vm = viewModel()
        assertEquals("没有可写回的日历事件或照片 / 视频", vm.formatAdditionalMessage(AdditionalRestoreResult()))
        assertEquals(
            "写回完成：日历事件 新增 1 条，跳过 1 条已存在",
            vm.formatAdditionalMessage(AdditionalRestoreResult(calendar = RestoreSummary(2, 1, 0, skipped = 1))),
        )
        assertEquals(
            "已取消写回：照片 / 视频 新增 1 条，未处理 2 条",
            vm.formatAdditionalMessage(
                AdditionalRestoreResult(media = RestoreSummary(3, 1, 0, cancelled = true)),
            ),
        )
        assertEquals(
            "写回完成：日历事件 新增 0 条，失败 2 条",
            vm.formatAdditionalMessage(AdditionalRestoreResult(calendar = RestoreSummary(2, 0, 2))),
        )
    }
}

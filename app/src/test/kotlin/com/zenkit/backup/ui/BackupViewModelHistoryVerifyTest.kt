package com.zenkit.backup.ui

import androidx.lifecycle.SavedStateHandle
import com.zenkit.backup.domain.BackupCounts
import com.zenkit.backup.domain.BackupGateway
import com.zenkit.backup.domain.BackupManifest
import com.zenkit.backup.domain.BackupPayload
import com.zenkit.backup.domain.BackupSelection
import com.zenkit.backup.domain.BackupSettings
import com.zenkit.backup.domain.ContactRecord
import com.zenkit.backup.domain.DataType
import com.zenkit.backup.domain.DeviceInfo
import com.zenkit.backup.domain.ExportResult
import com.zenkit.backup.domain.ExportStage
import com.zenkit.backup.domain.HistoryEntry
import com.zenkit.backup.domain.ImportPreview
import com.zenkit.backup.domain.InspectResult
import com.zenkit.backup.domain.LabeledValue
import com.zenkit.backup.domain.RestoreOptions
import com.zenkit.backup.domain.RestoreSummary
import com.zenkit.backup.domain.SettingsStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackupViewModelHistoryVerifyTest {

    private class FakeGateway : BackupGateway {
        var history: List<HistoryEntry> = emptyList()
        val inspectCalls = mutableListOf<String>()
        val inspectPasswords = mutableListOf<String?>()
        var inspectResult: InspectResult = InspectResult.Failure("找不到备份文件")
        var inspectImpl: (suspend (String, String?) -> InspectResult)? = null

        override fun isPermissionGranted(type: DataType): Boolean = false

        override suspend fun export(
            selection: BackupSelection,
            password: String?,
            onProgress: (ExportStage) -> Unit,
        ): ExportResult = error("未使用")

        override suspend fun listHistory(): List<HistoryEntry> = history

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
        ): RestoreSummary = error("未使用")

        override suspend fun deleteBackup(id: String): Boolean = false

        override suspend fun renameBackup(id: String, newFileName: String): Boolean = false

        override suspend fun copyToUri(id: String, targetUri: String): Boolean = false
    }

    private class FakeSettingsStore : SettingsStore {
        override fun load(): BackupSettings = BackupSettings()

        override fun save(settings: BackupSettings) = Unit
    }

    private fun viewModel(gateway: FakeGateway): BackupViewModel =
        BackupViewModel(gateway, FakeSettingsStore(), CoroutineScope(Dispatchers.Unconfined), SavedStateHandle())

    private fun entry(id: String, name: String): HistoryEntry =
        HistoryEntry(id, name, 1_767_000_000_000, 2048, BackupCounts(contacts = 2), "a".repeat(64))

    private fun preview(contactCount: Int): ImportPreview {
        val contacts = (1..contactCount).map { index ->
            ContactRecord("测试$index", phones = listOf(LabeledValue("1380000000$index", "CELL")))
        }
        val payload = BackupPayload(contacts = contacts)
        return ImportPreview(
            fileName = "Backup_demo.zenkitbak",
            createdAt = 1_767_000_000_000,
            sizeBytes = 1234,
            manifest = BackupManifest(
                format = "zenkitbak",
                formatVersion = 1,
                app = "com.zenkit.backup",
                appVersion = "0.0.2",
                createdAt = 1_767_000_000_000,
                device = DeviceInfo(),
                counts = payload.counts(),
                files = emptyList(),
                payloadSha256 = "0".repeat(64),
            ),
            payload = payload,
        )
    }

    @Test
    fun verifyMarksPassedWithCountsAndKeepsImportStateUntouched() {
        val target = entry("id-1", "Backup_a.zenkitbak")
        val gateway = FakeGateway().apply {
            history = listOf(target)
            inspectResult = InspectResult.Success(preview(contactCount = 2))
        }
        val vm = viewModel(gateway)

        val started = vm.verifyHistoryBackup(target)

        assertTrue(started)
        assertEquals(listOf("id-1"), gateway.inspectCalls)
        assertEquals(listOf<String?>(null), gateway.inspectPasswords)
        val state = vm.state.value
        assertNull(state.verifyingBackupId)
        val verification = assertNotNull(state.historyVerifications["id-1"])
        assertEquals(HistoryVerificationStatus.PASSED, verification.status)
        assertEquals("校验通过", verification.label)
        assertTrue(verification.detail.contains("共 2 条"))
        assertEquals("备份校验通过：Backup_a.zenkitbak", state.message?.text)
        assertNull(state.importPreview)
        assertFalse(state.inspecting)
    }

    @Test
    fun verifyReportsEncryptedBackupAsLocked() {
        val target = entry("id-1", "Backup_secret.zenkitbak")
        val gateway = FakeGateway().apply {
            history = listOf(target)
            inspectResult = InspectResult.NeedsPassword
        }
        val vm = viewModel(gateway)

        assertTrue(vm.verifyHistoryBackup(target))

        val verification = assertNotNull(vm.state.value.historyVerifications["id-1"])
        assertEquals(HistoryVerificationStatus.LOCKED, verification.status)
        assertEquals("已加密", verification.label)
        assertTrue(verification.detail.contains("密码"))
        assertEquals("该备份已加密，请进入导入页输入密码后校验", vm.state.value.message?.text)
        assertFalse(vm.state.value.importNeedsPassword)
    }

    @Test
    fun verifyReportsFailureReason() {
        val target = entry("id-1", "Backup_broken.zenkitbak")
        val gateway = FakeGateway().apply {
            history = listOf(target)
            inspectResult = InspectResult.Failure("归档文件已损坏：校验值不一致")
        }
        val vm = viewModel(gateway)

        assertTrue(vm.verifyHistoryBackup(target))

        val verification = assertNotNull(vm.state.value.historyVerifications["id-1"])
        assertEquals(HistoryVerificationStatus.FAILED, verification.status)
        assertEquals("校验失败", verification.label)
        assertEquals("归档文件已损坏：校验值不一致", verification.detail)
        assertEquals("备份校验失败：归档文件已损坏：校验值不一致", vm.state.value.message?.text)
        assertNull(vm.state.value.verifyingBackupId)
    }

    @Test
    fun verifyCatchesGatewayExceptionAsFailure() {
        val target = entry("id-1", "Backup_a.zenkitbak")
        val gateway = FakeGateway().apply {
            history = listOf(target)
            inspectImpl = { _, _ -> throw IllegalStateException("磁盘错误") }
        }
        val vm = viewModel(gateway)

        assertTrue(vm.verifyHistoryBackup(target))

        val verification = assertNotNull(vm.state.value.historyVerifications["id-1"])
        assertEquals(HistoryVerificationStatus.FAILED, verification.status)
        assertEquals("无法读取备份文件：磁盘错误", verification.detail)
        assertNull(vm.state.value.verifyingBackupId)
    }

    @Test
    fun verifyIgnoresSecondRequestWhileFirstIsInFlight() {
        val first = entry("id-1", "Backup_a.zenkitbak")
        val second = entry("id-2", "Backup_b.zenkitbak")
        val pending = CompletableDeferred<InspectResult>()
        val gateway = FakeGateway().apply {
            history = listOf(first, second)
            inspectImpl = { _, _ -> pending.await() }
        }
        val vm = viewModel(gateway)

        assertTrue(vm.verifyHistoryBackup(first))
        assertEquals("id-1", vm.state.value.verifyingBackupId)

        assertFalse(vm.verifyHistoryBackup(second))
        assertEquals("正在校验备份，请稍候", vm.state.value.message?.text)
        assertEquals(listOf("id-1"), gateway.inspectCalls)
        assertEquals("id-1", vm.state.value.verifyingBackupId)

        pending.complete(InspectResult.Success(preview(contactCount = 1)))

        val state = vm.state.value
        assertNull(state.verifyingBackupId)
        assertEquals(HistoryVerificationStatus.PASSED, state.historyVerifications["id-1"]?.status)
        assertNull(state.historyVerifications["id-2"])
    }

    @Test
    fun verifySkippedWhileImportInspectionIsRunning() {
        val target = entry("id-1", "Backup_a.zenkitbak")
        val pending = CompletableDeferred<InspectResult>()
        val gateway = FakeGateway().apply {
            history = listOf(target)
            inspectImpl = { _, _ -> pending.await() }
        }
        val vm = viewModel(gateway)
        vm.inspectBackup("id-1")
        assertTrue(vm.state.value.inspecting)

        assertFalse(vm.verifyHistoryBackup(target))

        assertEquals("正在校验备份，请稍候", vm.state.value.message?.text)
        assertNull(vm.state.value.verifyingBackupId)
        assertEquals(listOf("id-1"), gateway.inspectCalls)
    }

    @Test
    fun refreshHistoryPrunesVerificationResultsAndInFlightStateOfRemovedEntry() {
        val kept = entry("id-1", "Backup_a.zenkitbak")
        val removed = entry("id-2", "Backup_b.zenkitbak")
        val gateway = FakeGateway().apply {
            history = listOf(kept, removed)
            inspectResult = InspectResult.Success(preview(contactCount = 1))
        }
        val vm = viewModel(gateway)
        assertTrue(vm.verifyHistoryBackup(kept))
        assertTrue(vm.verifyHistoryBackup(removed))
        assertEquals(setOf("id-1", "id-2"), vm.state.value.historyVerifications.keys)

        gateway.history = listOf(kept)
        vm.refreshHistory()

        assertEquals(listOf(kept), vm.state.value.history)
        assertEquals(setOf("id-1"), vm.state.value.historyVerifications.keys)
    }

    @Test
    fun refreshHistoryDropsStaleResultWhenVerifiedEntryDisappearsInFlight() {
        val target = entry("id-1", "Backup_a.zenkitbak")
        val pending = CompletableDeferred<InspectResult>()
        val gateway = FakeGateway().apply {
            history = listOf(target)
            inspectImpl = { _, _ -> pending.await() }
        }
        val vm = viewModel(gateway)
        assertTrue(vm.verifyHistoryBackup(target))
        assertEquals("id-1", vm.state.value.verifyingBackupId)

        gateway.history = emptyList()
        vm.refreshHistory()
        assertNull(vm.state.value.verifyingBackupId)
        assertTrue(vm.state.value.history.isEmpty())

        pending.complete(InspectResult.Success(preview(contactCount = 1)))

        assertTrue(vm.state.value.historyVerifications.isEmpty())
        assertNull(vm.state.value.verifyingBackupId)
        assertNull(vm.state.value.message)
    }

    @Test
    fun reverifyReplacesEarlierFailureResult() {
        val target = entry("id-1", "Backup_a.zenkitbak")
        val gateway = FakeGateway().apply {
            history = listOf(target)
            inspectResult = InspectResult.Failure("归档文件已损坏")
        }
        val vm = viewModel(gateway)
        assertTrue(vm.verifyHistoryBackup(target))
        assertEquals(HistoryVerificationStatus.FAILED, vm.state.value.historyVerifications["id-1"]?.status)

        gateway.inspectResult = InspectResult.Success(preview(contactCount = 3))
        assertTrue(vm.verifyHistoryBackup(target))

        val verification = assertNotNull(vm.state.value.historyVerifications["id-1"])
        assertEquals(HistoryVerificationStatus.PASSED, verification.status)
        assertTrue(verification.detail.contains("共 3 条"))
        assertEquals(listOf("id-1", "id-1"), gateway.inspectCalls)
    }
}

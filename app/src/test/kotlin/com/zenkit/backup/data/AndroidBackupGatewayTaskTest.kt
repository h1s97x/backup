package com.zenkit.backup.data

import com.zenkit.backup.domain.BackupCounts
import com.zenkit.backup.domain.BackupFormat
import com.zenkit.backup.domain.BackupPayload
import com.zenkit.backup.domain.BackupPermissions
import com.zenkit.backup.domain.BackupSelection
import com.zenkit.backup.domain.BackupTask
import com.zenkit.backup.domain.CalendarEventRecord
import com.zenkit.backup.domain.CallLogRecord
import com.zenkit.backup.domain.ContactRecord
import com.zenkit.backup.domain.DataType
import com.zenkit.backup.domain.DeviceInfo
import com.zenkit.backup.domain.ExportResult
import com.zenkit.backup.domain.ExportStage
import com.zenkit.backup.domain.InspectOutcome
import com.zenkit.backup.domain.LabeledValue
import com.zenkit.backup.domain.RestoreAction
import com.zenkit.backup.domain.RestoreItemStatus
import com.zenkit.backup.domain.RestoreJournal
import com.zenkit.backup.domain.RestoreOptions
import com.zenkit.backup.domain.RestorePlan
import com.zenkit.backup.domain.RestorePlanItem
import com.zenkit.backup.domain.RestoreStrategy
import com.zenkit.backup.domain.RestoreSummary
import com.zenkit.backup.domain.RestoreTaskRequest
import com.zenkit.backup.domain.RestoreTaskResult
import com.zenkit.backup.domain.RestoreTaskState
import com.zenkit.backup.domain.RestoreUndoLog
import com.zenkit.backup.domain.RollbackOp
import com.zenkit.backup.domain.RollbackSummary
import com.zenkit.backup.domain.SmsRecord
import com.zenkit.backup.domain.TaskStageStatus
import com.zenkit.backup.domain.TaskStatus
import com.zenkit.backup.domain.UndoEntry
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.OutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 任务化导出 / 恢复的数据层行为：检查点续传、取消与失败后保留已完成部分、
 * 恢复预演、任务化恢复的续跑与失败项重试、回滚。
 */
class AndroidBackupGatewayTaskTest {

    private class FakePermissionChecker(val granted: MutableSet<String> = mutableSetOf()) : PermissionChecker {
        override fun isGranted(permission: String): Boolean = permission in granted
    }

    private class MemoryKeyValueStore : KeyValueStore {
        val map = mutableMapOf<String, String>()
        override fun getString(key: String): String? = map[key]
        override fun putString(key: String, value: String) {
            map[key] = value
        }
        override fun remove(key: String) {
            map.remove(key)
        }
    }

    private class FakeClock(private var current: Long = 1_767_000_000_000L) {
        fun next(): Long {
            val value = current
            current += 1_000L
            return value
        }
    }

    private class CountingSource : DeviceDataSource {
        var contacts = listOf(
            ContactRecord(displayName = "测试甲", phones = listOf(LabeledValue("13800000001", "CELL"))),
            ContactRecord(displayName = "测试乙", phones = listOf(LabeledValue("13800000002", "HOME"))),
        )
        var sms = listOf(SmsRecord("10086", 1_767_000_000_000, 1, "测试短信"))
        var calls = listOf(CallLogRecord("10086", 1_767_000_000_000, 12, 1, "客服"))
        var events = listOf(
            CalendarEventRecord(id = 1, title = "会议", startMillis = 1_767_000_000_000, endMillis = 1_767_003_600_000),
        )
        var contactReads = 0
        var smsReads = 0
        var callLogReads = 0
        var calendarReads = 0

        /** 读取该类数据时抛异常（模拟读取失败）。 */
        var failOn: DataType? = null

        /** 读取该类数据时抛异常（断言续传时不应重新读取）。 */
        var forbidden: Set<DataType> = emptySet()

        /** 每次成功读取后回调，用于在测试里安排取消时机。 */
        var onRead: (DataType) -> Unit = {}

        override fun readContacts(): List<ContactRecord> {
            contactReads++
            guard(DataType.CONTACTS)
            return contacts
        }

        override fun readSms(): List<SmsRecord> {
            smsReads++
            guard(DataType.SMS)
            return sms
        }

        override fun readCallLogs(): List<CallLogRecord> {
            callLogReads++
            guard(DataType.CALL_LOGS)
            return calls
        }

        override fun readCalendarEvents(): List<CalendarEventRecord> {
            calendarReads++
            guard(DataType.CALENDAR)
            return events
        }

        override fun deviceInfo(): DeviceInfo = DeviceInfo("Google", "sdk_gphone64_x86_64", 36)

        private fun guard(type: DataType) {
            if (type in forbidden) throw IllegalStateException("不应重新读取：${type.key}")
            if (failOn == type) throw IllegalStateException("读取失败：${type.key}")
            onRead(type)
        }
    }

    private class FakeFileStore : BackupFileStore {
        val files = LinkedHashMap<String, Pair<String, ByteArray>>()
        private var counter = 0
        override val locationLabel: String = "文档/Backup"

        override fun writeBackup(fileName: String, write: (OutputStream) -> Unit): String {
            counter++
            val id = "content://media/external/file/$counter"
            val out = ByteArrayOutputStream()
            write(out)
            files[id] = fileName to out.toByteArray()
            return id
        }

        override fun listBackups(): List<StoredBackupMeta> = files.map { (id, value) ->
            StoredBackupMeta(id, value.first, value.second.size.toLong(), 1_767_000_000_000)
        }

        override fun openBackup(id: String): OpenedBackup {
            val bytes = files[id]?.second ?: throw FileNotFoundException("not found")
            return OpenedBackup(bytes.inputStream(), bytes.size.toLong())
        }

        override fun readManifestBytes(id: String): ByteArray? =
            files[id]?.second?.let { BackupFormat.extractManifestBytes(it.inputStream()) }

        override fun resolveFileName(id: String): String = files[id]?.first ?: "undefined.zenkitbak"

        override fun deleteBackup(id: String): Boolean = files.remove(id) != null

        override fun renameBackup(id: String, newFileName: String): Boolean {
            val current = files[id] ?: return false
            files[id] = newFileName to current.second
            return true
        }

        override fun copyToUri(id: String, targetUri: String): Boolean = files.containsKey(id)
    }

    /** 记录预演、任务化恢复与回滚调用的假恢复器：按与真实实现一致的方式维护日志与回滚记录。 */
    private class RecordingRestorer : ContactRestorer {
        var planResult: RestorePlan? = null
        var planError: Throwable? = null
        val planCalls = mutableListOf<Pair<Int, RestoreOptions>>()
        val requests = mutableListOf<RestoreTaskRequest>()
        val processedIndices = mutableListOf<Int>()
        val rollbackOps = mutableListOf<RollbackOp>()
        var rollbackSummary: RollbackSummary? = null
        var failIndices: Set<Int> = emptySet()

        /** 本次最多处理多少条后停下（不标记取消，用于模拟暂停）。 */
        var limit: Int = Int.MAX_VALUE
        private var nextRawId = 100L

        override fun restore(
            contacts: List<ContactRecord>,
            options: RestoreOptions,
            onProgress: (done: Int, total: Int) -> Unit,
            isCancelled: () -> Boolean,
        ): RestoreSummary = RestoreSummary(contacts.size, contacts.size, 0)

        override fun plan(contacts: List<ContactRecord>, options: RestoreOptions): RestorePlan {
            planCalls.add(contacts.size to options)
            planError?.let { throw it }
            return planResult ?: RestorePlan(
                items = contacts.mapIndexed { index, contact ->
                    RestorePlanItem(index, contact.displayName, RestoreAction.ADD)
                },
            )
        }

        override fun restoreTask(request: RestoreTaskRequest): RestoreTaskResult {
            requests.add(request)
            val total = request.contacts.size
            var journal = request.journal?.takeIf { it.total == total } ?: RestoreJournal.fresh(total)
            var undo = request.undoLog
            val targets = if (request.retryFailedOnly) {
                journal.failedIndices
            } else {
                (journal.pendingIndices + journal.failedIndices).sorted()
            }
            var cancelled = false
            var handled = 0
            request.onProgress(journal.processedCount, total)
            for (index in targets) {
                if (request.isCancelled()) {
                    cancelled = true
                    break
                }
                if (handled >= limit) break
                handled++
                processedIndices.add(index)
                if (index in failIndices) {
                    journal = journal.record(index, RestoreItemStatus.FAILED, "联系人 #${index + 1}: 写入失败")
                } else {
                    nextRawId++
                    undo = undo.plus(UndoEntry.InsertedContact(nextRawId, "联系人 #${index + 1}"))
                    journal = journal.record(index, RestoreItemStatus.ADDED)
                }
                request.onProgress(journal.processedCount, total)
                request.onCheckpoint(journal, undo)
            }
            request.onCheckpoint(journal, undo)
            return RestoreTaskResult(journal.summary(cancelled), journal, undo)
        }

        override fun rollback(ops: List<RollbackOp>, isCancelled: () -> Boolean): RollbackSummary {
            rollbackOps.addAll(ops)
            return rollbackSummary ?: RollbackSummary(
                removedContacts = ops.count { it is RollbackOp.DeleteRawContact },
                revertedRows = ops.count { it is RollbackOp.UpdateRow },
                removedRows = ops.count { it is RollbackOp.DeleteRow },
                supported = true,
            )
        }
    }

    private fun allPermissions() = mutableSetOf(
        BackupPermissions.READ_CONTACTS,
        BackupPermissions.WRITE_CONTACTS,
        BackupPermissions.READ_SMS,
        BackupPermissions.READ_CALL_LOG,
        BackupPermissions.READ_CALENDAR,
    )

    private fun withSpool(block: (File) -> Unit) {
        val dir = File.createTempFile("zenkit-gw-task-", "")
        dir.delete()
        assertTrue(dir.mkdirs())
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun resumeFiles(dir: File): List<File> =
        dir.listFiles()?.filter { it.isFile && it.name.startsWith(FileExportCheckpointStore.PREFIX) }.orEmpty()

    private fun contacts(count: Int): List<ContactRecord> = (0 until count).map { index ->
        ContactRecord(
            displayName = "联系人${index + 1}",
            phones = listOf(LabeledValue("1380000000$index", "CELL")),
        )
    }

    private fun gateway(
        spoolDir: File,
        permissions: FakePermissionChecker = FakePermissionChecker(allPermissions()),
        source: CountingSource = CountingSource(),
        store: FakeFileStore = FakeFileStore(),
        restorer: RecordingRestorer = RecordingRestorer(),
        kv: MemoryKeyValueStore = MemoryKeyValueStore(),
        clock: FakeClock = FakeClock(),
        withStores: Boolean = true,
    ) = AndroidBackupGateway(
        appVersion = "0.0.2",
        permissionChecker = permissions,
        source = source,
        fileStore = store,
        contactRestorer = restorer,
        now = clock::next,
        spoolDir = spoolDir,
        checkpointStore = if (withStores) FileExportCheckpointStore(spoolDir, kv) else null,
        restoreTaskStore = if (withStores) PreferencesRestoreTaskStore(kv) else null,
    )

    @Test
    fun exportTaskReportsStagesAndClearsCheckpointOnSuccess() = withSpool { dir ->
        runBlocking {
            val source = CountingSource()
            val store = FakeFileStore()
            val gateway = gateway(spoolDir = dir, source = source, store = store)
            val stages = mutableListOf<ExportStage>()
            val tasks = mutableListOf<BackupTask>()
            val result = gateway.exportTask(
                selection = BackupSelection(),
                onProgress = { stages.add(it) },
                onTaskUpdate = { tasks.add(it) },
                isCancelled = { false },
            )
            assertTrue(result is ExportResult.Success, result.toString())
            val info = (result as ExportResult.Success).info
            assertEquals(BackupCounts(2, 1, 1, 1), info.counts)
            assertEquals(DataType.entries.filter { it != DataType.MEDIA }, info.files.map { it.type })
            assertTrue(info.files.all { it.sha256.length == 64 && it.bytes > 0L })
            assertEquals(4, info.verification.entries.size)
            assertEquals(info.sizeBytes, info.verification.sizeBytes)
            assertEquals(
                listOf(
                    ExportStage.READING_CONTACTS,
                    ExportStage.READING_SMS,
                    ExportStage.READING_CALL_LOGS,
                    ExportStage.READING_CALENDAR,
                    ExportStage.PACKING,
                    ExportStage.SAVING,
                ),
                stages,
            )
            val last = tasks.last()
            assertEquals(TaskStatus.COMPLETED, last.status)
            assertEquals(last.totalStages, last.finishedStages)
            assertEquals(0, last.reusedStages)
            assertTrue(last.resumable)
            assertEquals(1, store.files.size)
            assertNull(gateway.pendingExportTask())
            assertTrue(resumeFiles(dir).isEmpty())
        }
    }

    @Test
    fun exportTaskCancelKeepsCheckpointAndResumeReusesVerifiedEntries() = withSpool { dir ->
        runBlocking {
            val kv = MemoryKeyValueStore()
            val store = FakeFileStore()
            val first = CountingSource()
            var cancel = false
            first.onRead = { type -> if (type == DataType.SMS) cancel = true }
            val firstGateway = gateway(spoolDir = dir, source = first, store = store, kv = kv)
            val firstTasks = mutableListOf<BackupTask>()
            val cancelled = firstGateway.exportTask(
                selection = BackupSelection(),
                onProgress = {},
                onTaskUpdate = { firstTasks.add(it) },
                isCancelled = { cancel },
            )
            assertTrue(cancelled is ExportResult.Cancelled, cancelled.toString())
            val pending = assertNotNull(firstGateway.pendingExportTask())
            assertEquals(listOf(DataType.CONTACTS, DataType.SMS), pending.entries.keys.toList())
            assertEquals(TaskStatus.CANCELLED, pending.status)
            assertEquals(TaskStatus.CANCELLED, firstTasks.last().status)
            assertEquals(2, resumeFiles(dir).size)
            assertTrue(store.files.isEmpty())

            // 续传：已校验通过的条目不再重新读取设备数据
            val second = CountingSource()
            second.forbidden = setOf(DataType.CONTACTS, DataType.SMS)
            val secondGateway = gateway(
                spoolDir = dir,
                source = second,
                store = store,
                kv = kv,
                clock = FakeClock(1_767_000_100_000L),
            )
            val secondTasks = mutableListOf<BackupTask>()
            val stages = mutableListOf<ExportStage>()
            val resumed = secondGateway.exportTask(
                selection = BackupSelection(),
                onProgress = { stages.add(it) },
                onTaskUpdate = { secondTasks.add(it) },
                isCancelled = { false },
            )
            assertTrue(resumed is ExportResult.Success, resumed.toString())
            val info = (resumed as ExportResult.Success).info
            assertEquals(BackupCounts(2, 1, 1, 1), info.counts)
            assertEquals(0, second.contactReads)
            assertEquals(0, second.smsReads)
            assertEquals(1, second.callLogReads)
            assertEquals(1, second.calendarReads)
            assertEquals(
                listOf(
                    ExportStage.READING_CALL_LOGS,
                    ExportStage.READING_CALENDAR,
                    ExportStage.PACKING,
                    ExportStage.SAVING,
                ),
                stages,
            )
            val lastTask = secondTasks.last()
            assertEquals(TaskStatus.COMPLETED, lastTask.status)
            assertEquals(2, lastTask.reusedStages)
            assertEquals("已校验并复用", lastTask.stage(DataType.CONTACTS.key)?.detail)
            val stored = store.files.values.single()
            val outcome = BackupFormat.inspect(stored.second, stored.first)
            assertTrue(outcome is InspectOutcome.Success, outcome.toString())
            val payload = (outcome as InspectOutcome.Success).preview.payload
            assertEquals(2, payload.contacts.size)
            assertEquals(1, payload.sms.size)
            assertNull(secondGateway.pendingExportTask())
            assertTrue(resumeFiles(dir).isEmpty())
        }
    }

    @Test
    fun exportTaskFailureKeepsCheckpointAndResumeSkipsCompletedEntries() = withSpool { dir ->
        runBlocking {
            val kv = MemoryKeyValueStore()
            val store = FakeFileStore()
            val failing = CountingSource()
            failing.failOn = DataType.CALENDAR
            val firstGateway = gateway(spoolDir = dir, source = failing, store = store, kv = kv)
            val firstTasks = mutableListOf<BackupTask>()
            val failed = firstGateway.exportTask(
                selection = BackupSelection(),
                onProgress = {},
                onTaskUpdate = { firstTasks.add(it) },
                isCancelled = { false },
            )
            assertTrue(failed is ExportResult.Failure, failed.toString())
            assertTrue((failed as ExportResult.Failure).message.contains("calendar"), failed.message)
            val pending = assertNotNull(firstGateway.pendingExportTask())
            assertEquals(
                listOf(DataType.CONTACTS, DataType.SMS, DataType.CALL_LOGS),
                pending.entries.keys.toList(),
            )
            assertEquals(TaskStatus.FAILED, pending.status)
            assertEquals(TaskStatus.FAILED, firstTasks.last().status)
            assertEquals(3, resumeFiles(dir).size)
            assertTrue(store.files.isEmpty())

            val second = CountingSource()
            second.forbidden = setOf(DataType.CONTACTS, DataType.SMS, DataType.CALL_LOGS)
            val secondGateway = gateway(
                spoolDir = dir,
                source = second,
                store = store,
                kv = kv,
                clock = FakeClock(1_767_000_100_000L),
            )
            val secondTasks = mutableListOf<BackupTask>()
            val resumed = secondGateway.exportTask(
                selection = BackupSelection(),
                onProgress = {},
                onTaskUpdate = { secondTasks.add(it) },
                isCancelled = { false },
            )
            assertTrue(resumed is ExportResult.Success, resumed.toString())
            assertEquals(BackupCounts(2, 1, 1, 1), (resumed as ExportResult.Success).info.counts)
            assertEquals(3, secondTasks.last().reusedStages)
            assertEquals(1, second.calendarReads)
            assertNull(secondGateway.pendingExportTask())
            assertTrue(resumeFiles(dir).isEmpty())
        }
    }

    @Test
    fun exportTaskIgnoresCheckpointWhenSelectionDiffers() = withSpool { dir ->
        runBlocking {
            val kv = MemoryKeyValueStore()
            val store = FakeFileStore()
            val first = CountingSource()
            var cancel = false
            first.onRead = { type -> if (type == DataType.CONTACTS) cancel = true }
            val firstGateway = gateway(spoolDir = dir, source = first, store = store, kv = kv)
            val cancelled = firstGateway.exportTask(
                selection = BackupSelection(),
                onProgress = {},
                onTaskUpdate = {},
                isCancelled = { cancel },
            )
            assertTrue(cancelled is ExportResult.Cancelled, cancelled.toString())
            assertNotNull(firstGateway.pendingExportTask())

            val onlyContacts = BackupSelection(sms = false, callLogs = false, calendar = false)
            val second = CountingSource()
            val secondGateway = gateway(
                spoolDir = dir,
                source = second,
                store = store,
                kv = kv,
                clock = FakeClock(1_767_000_100_000L),
            )
            val tasks = mutableListOf<BackupTask>()
            val result = secondGateway.exportTask(
                selection = onlyContacts,
                onProgress = {},
                onTaskUpdate = { tasks.add(it) },
                isCancelled = { false },
            )
            assertTrue(result is ExportResult.Success, result.toString())
            assertEquals(BackupCounts(contacts = 2), (result as ExportResult.Success).info.counts)
            assertEquals(1, second.contactReads)
            assertEquals(0, tasks.last().reusedStages)
            assertNull(secondGateway.pendingExportTask())
            assertTrue(resumeFiles(dir).isEmpty())
        }
    }

    @Test
    fun exportTaskDropsStaleCheckpointWhenSelectionChanges() = withSpool { dir ->
        runBlocking {
            val kv = MemoryKeyValueStore()
            val store = FakeFileStore()
            val first = CountingSource()
            var cancel = false
            first.onRead = { type -> if (type == DataType.CONTACTS) cancel = true }
            val firstGateway = gateway(spoolDir = dir, source = first, store = store, kv = kv)
            val cancelled = firstGateway.exportTask(
                selection = BackupSelection(),
                onProgress = {},
                onTaskUpdate = {},
                isCancelled = { cancel },
            )
            assertTrue(cancelled is ExportResult.Cancelled, cancelled.toString())
            assertEquals(1, resumeFiles(dir).size)

            // 勾选项变化后重新开始：旧检查点与暂存文件必须先清掉，不能残留到下次成功才释放
            val onlyContacts = BackupSelection(sms = false, callLogs = false, calendar = false)
            val second = CountingSource()
            val secondGateway = gateway(
                spoolDir = dir,
                source = second,
                store = store,
                kv = kv,
                clock = FakeClock(1_767_000_100_000L),
            )
            val result = secondGateway.exportTask(
                selection = onlyContacts,
                onProgress = {},
                onTaskUpdate = {},
                isCancelled = { true },
            )
            assertTrue(result is ExportResult.Cancelled, result.toString())
            assertEquals(0, second.contactReads)
            assertTrue(resumeFiles(dir).isEmpty())
            assertNull(secondGateway.pendingExportTask())
        }
    }

    @Test
    fun exportTaskRejectsEmptySelectionAndMissingPermissionBeforeTouchingCheckpoint() = withSpool { dir ->
        runBlocking {
            val source = CountingSource()
            val store = FakeFileStore()
            val gateway = gateway(spoolDir = dir, source = source, store = store)
            val empty = gateway.exportTask(
                selection = BackupSelection(contacts = false, sms = false, callLogs = false, calendar = false),
                onProgress = {},
                onTaskUpdate = {},
                isCancelled = { false },
            )
            assertTrue(empty is ExportResult.Failure, empty.toString())
            assertEquals("请至少选择一项要备份的数据", (empty as ExportResult.Failure).message)

            val noSms = FakePermissionChecker(
                mutableSetOf(BackupPermissions.READ_CONTACTS, BackupPermissions.WRITE_CONTACTS),
            )
            val blocked = gateway(spoolDir = dir, permissions = noSms, source = source, store = store).exportTask(
                selection = BackupSelection(),
                onProgress = {},
                onTaskUpdate = {},
                isCancelled = { false },
            )
            assertTrue(blocked is ExportResult.Failure, blocked.toString())
            assertTrue((blocked as ExportResult.Failure).message.contains("短信"), blocked.message)
            assertEquals(0, source.contactReads)
            assertTrue(store.files.isEmpty())
            assertTrue(resumeFiles(dir).isEmpty())
            assertNull(gateway.pendingExportTask())
        }
    }

    @Test
    fun discardExportTaskRemovesCheckpointAndResumeFiles() = withSpool { dir ->
        runBlocking {
            val source = CountingSource()
            var cancel = false
            source.onRead = { type -> if (type == DataType.CONTACTS) cancel = true }
            val gateway = gateway(spoolDir = dir, source = source)
            val cancelled = gateway.exportTask(
                selection = BackupSelection(),
                onProgress = {},
                onTaskUpdate = {},
                isCancelled = { cancel },
            )
            assertTrue(cancelled is ExportResult.Cancelled, cancelled.toString())
            val keep = File(dir, "entry-keep.tmp")
            keep.writeText("keep")
            assertNotNull(gateway.pendingExportTask())
            assertEquals(1, resumeFiles(dir).size)
            assertTrue(gateway.discardExportTask())
            assertNull(gateway.pendingExportTask())
            assertTrue(resumeFiles(dir).isEmpty())
            assertTrue(keep.exists(), "非续传暂存文件不应被清理")
        }
    }

    @Test
    fun taskExportWithoutStoresSkipsCheckpoint() = withSpool { dir ->
        runBlocking {
            val source = CountingSource()
            val store = FakeFileStore()
            val gateway = gateway(spoolDir = dir, source = source, store = store, withStores = false)
            val result = gateway.exportTask(
                selection = BackupSelection(),
                onProgress = {},
                onTaskUpdate = {},
                isCancelled = { false },
            )
            assertTrue(result is ExportResult.Success, result.toString())
            assertEquals(1, source.contactReads)
            assertNull(gateway.pendingExportTask())
            assertFalse(gateway.discardExportTask())
            assertTrue(resumeFiles(dir).isEmpty())
        }
    }

    @Test
    fun planRestoreDelegatesToRestorerAndReportsUnavailableWithoutPermission() = withSpool { dir ->
        runBlocking {
            val restorer = RecordingRestorer()
            val payload = BackupPayload(contacts = contacts(3))
            val gateway = gateway(spoolDir = dir, restorer = restorer)
            val plan = gateway.planRestore(payload, RestoreOptions(RestoreStrategy.OVERWRITE_EXISTING))
            assertTrue(plan.available)
            assertEquals(3, plan.total)
            assertEquals(3, plan.toAdd.size)
            assertEquals(1, restorer.planCalls.size)
            assertEquals(RestoreStrategy.OVERWRITE_EXISTING, restorer.planCalls.single().second.strategy)

            assertEquals(0, gateway.planRestore(BackupPayload(), RestoreOptions()).total)
            assertEquals(1, restorer.planCalls.size)

            val denied = gateway(
                spoolDir = dir,
                permissions = FakePermissionChecker(mutableSetOf()),
                restorer = restorer,
            ).planRestore(payload, RestoreOptions())
            assertFalse(denied.available)
            assertTrue(denied.unavailableReason.contains("权限"), denied.unavailableReason)
            assertEquals(3, denied.total)
            assertEquals(1, restorer.planCalls.size)
        }
    }

    @Test
    fun planRestoreWrapsFailuresIntoUnavailablePlan() = withSpool { dir ->
        runBlocking {
            val payload = BackupPayload(contacts = contacts(2))
            val denied = RecordingRestorer()
            denied.planError = SecurityException("denied")
            val deniedPlan = gateway(spoolDir = dir, restorer = denied).planRestore(payload, RestoreOptions())
            assertFalse(deniedPlan.available)
            assertEquals("读取本机联系人时权限被拒绝", deniedPlan.unavailableReason)
            assertEquals(2, deniedPlan.total)
            assertTrue(deniedPlan.items.all { it.action == RestoreAction.SKIP })

            val broken = RecordingRestorer()
            broken.planError = IllegalStateException("查询失败")
            val brokenPlan = gateway(spoolDir = dir, restorer = broken).planRestore(payload, RestoreOptions())
            assertFalse(brokenPlan.available)
            assertTrue(brokenPlan.unavailableReason.contains("查询失败"), brokenPlan.unavailableReason)
        }
    }

    @Test
    fun restoreTaskPersistsJournalAndResumesPendingItems() = withSpool { dir ->
        runBlocking {
            val restorer = RecordingRestorer()
            val gateway = gateway(spoolDir = dir, restorer = restorer)
            val payload = BackupPayload(contacts = contacts(4))
            val progress = mutableListOf<Pair<Int, Int>>()
            val firstTasks = mutableListOf<BackupTask>()
            var cancelCalls = 0
            val first = gateway.restoreTask(
                payload = payload,
                options = RestoreOptions(),
                backupId = "backup-1",
                fileName = "备份.zenkitbak",
                onProgress = { done, total -> progress.add(done to total) },
                onTaskUpdate = { firstTasks.add(it) },
                isCancelled = { cancelCalls++ >= 2 },
            )
            assertTrue(first.summary.cancelled)
            assertEquals(2, first.journal.processedCount)
            assertEquals(2, first.journal.pendingIndices.size)
            assertEquals(listOf(0, 1), restorer.processedIndices)
            assertEquals(0 to 4, progress.first())
            assertEquals(2 to 4, progress.last())
            assertEquals(TaskStatus.CANCELLED, firstTasks.last().status)
            assertTrue(firstTasks.last().message.contains("剩余 2 项"), firstTasks.last().message)

            val state = assertNotNull(gateway.pendingRestoreTask())
            assertEquals("backup-1", state.backupId)
            assertEquals("备份.zenkitbak", state.fileName)
            assertEquals(RestoreStrategy.SKIP_EXISTING, state.strategy)
            assertEquals(2, state.journal.processedCount)
            assertEquals(2, state.undoLog.size)
            assertTrue(state.rollbackAvailable)

            restorer.processedIndices.clear()
            val secondTasks = mutableListOf<BackupTask>()
            val second = gateway.restoreTask(
                payload = payload,
                options = RestoreOptions(),
                backupId = "backup-1",
                fileName = "备份.zenkitbak",
                onProgress = { _, _ -> },
                onTaskUpdate = { secondTasks.add(it) },
                isCancelled = { false },
            )
            assertEquals(2, restorer.requests.last().journal?.processedCount)
            assertEquals(listOf(2, 3), restorer.processedIndices)
            assertFalse(second.summary.cancelled)
            assertTrue(second.journal.isComplete)
            assertEquals(4, second.undoLog.size)
            assertEquals(TaskStatus.COMPLETED, secondTasks.last().status)
            assertEquals("恢复完成", secondTasks.last().message)
            assertEquals(4, gateway.pendingRestoreTask()?.undoLog?.size)
        }
    }

    @Test
    fun restoreTaskRetriesOnlyFailedItems() = withSpool { dir ->
        runBlocking {
            val restorer = RecordingRestorer()
            restorer.failIndices = setOf(1)
            val gateway = gateway(spoolDir = dir, restorer = restorer)
            val payload = BackupPayload(contacts = contacts(3))
            val tasks = mutableListOf<BackupTask>()
            val first = gateway.restoreTask(
                payload = payload,
                options = RestoreOptions(),
                backupId = "backup-1",
                fileName = "a.zenkitbak",
                onProgress = { _, _ -> },
                onTaskUpdate = { tasks.add(it) },
                isCancelled = { false },
            )
            assertEquals(1, first.summary.failed)
            assertEquals(listOf("联系人 #2: 写入失败"), first.summary.failures)
            assertEquals(1, first.journal.retryableCount)
            assertEquals(2, first.undoLog.size)
            assertEquals(TaskStatus.COMPLETED, tasks.last().status)
            assertTrue(tasks.last().message.contains("1 项失败可单独重试"), tasks.last().message)

            restorer.failIndices = emptySet()
            restorer.processedIndices.clear()
            val retry = gateway.restoreTask(
                payload = payload,
                options = RestoreOptions(),
                backupId = "backup-1",
                fileName = "a.zenkitbak",
                retryFailedOnly = true,
                onProgress = { _, _ -> },
                onTaskUpdate = { tasks.add(it) },
                isCancelled = { false },
            )
            assertTrue(restorer.requests.last().retryFailedOnly)
            assertEquals(listOf(1), restorer.processedIndices)
            assertEquals(0, retry.summary.failed)
            assertTrue(retry.journal.isComplete)
            assertEquals(3, retry.undoLog.size)
            assertEquals("恢复完成", tasks.last().message)
        }
    }

    @Test
    fun restoreTaskIgnoresPersistedStateForDifferentBackupId() = withSpool { dir ->
        runBlocking {
            val restorer = RecordingRestorer()
            val gateway = gateway(spoolDir = dir, restorer = restorer)
            val payload = BackupPayload(contacts = contacts(2))
            var cancelCalls = 0
            gateway.restoreTask(
                payload = payload,
                options = RestoreOptions(),
                backupId = "backup-a",
                fileName = "a.zenkitbak",
                onProgress = { _, _ -> },
                onTaskUpdate = {},
                isCancelled = { cancelCalls++ >= 1 },
            )
            assertEquals(1, gateway.pendingRestoreTask()?.journal?.processedCount)

            restorer.processedIndices.clear()
            val other = gateway.restoreTask(
                payload = payload,
                options = RestoreOptions(),
                backupId = "backup-b",
                fileName = "b.zenkitbak",
                onProgress = { _, _ -> },
                onTaskUpdate = {},
                isCancelled = { false },
            )
            assertEquals(0, restorer.requests.last().journal?.processedCount)
            assertEquals(listOf(0, 1), restorer.processedIndices)
            assertTrue(other.journal.isComplete)
            assertEquals("backup-b", gateway.pendingRestoreTask()?.backupId)
        }
    }

    @Test
    fun restoreTaskIgnoresPersistedStateForDifferentStrategy() = withSpool { dir ->
        runBlocking {
            val restorer = RecordingRestorer()
            val gateway = gateway(spoolDir = dir, restorer = restorer)
            val payload = BackupPayload(contacts = contacts(2))
            var cancelCalls = 0
            gateway.restoreTask(
                payload = payload,
                options = RestoreOptions(RestoreStrategy.SKIP_EXISTING),
                backupId = "backup-a",
                fileName = "a.zenkitbak",
                onProgress = { _, _ -> },
                onTaskUpdate = {},
                isCancelled = { cancelCalls++ >= 1 },
            )
            restorer.processedIndices.clear()
            val overwrite = gateway.restoreTask(
                payload = payload,
                options = RestoreOptions(RestoreStrategy.OVERWRITE_EXISTING),
                backupId = "backup-a",
                fileName = "a.zenkitbak",
                onProgress = { _, _ -> },
                onTaskUpdate = {},
                isCancelled = { false },
            )
            assertEquals(0, restorer.requests.last().journal?.processedCount)
            assertEquals(listOf(0, 1), restorer.processedIndices)
            assertTrue(overwrite.journal.isComplete)
            assertEquals(RestoreStrategy.OVERWRITE_EXISTING, gateway.pendingRestoreTask()?.strategy)
        }
    }

    @Test
    fun restoreTaskReportsPausedWhenPendingItemsRemain() = withSpool { dir ->
        runBlocking {
            val restorer = RecordingRestorer()
            restorer.limit = 1
            val gateway = gateway(spoolDir = dir, restorer = restorer)
            val tasks = mutableListOf<BackupTask>()
            val result = gateway.restoreTask(
                payload = BackupPayload(contacts = contacts(3)),
                options = RestoreOptions(),
                backupId = "backup-1",
                fileName = "a.zenkitbak",
                onProgress = { _, _ -> },
                onTaskUpdate = { tasks.add(it) },
                isCancelled = { false },
            )
            assertFalse(result.summary.cancelled)
            assertEquals(2, result.journal.pendingIndices.size)
            assertEquals(TaskStatus.PAUSED, tasks.last().status)
            assertTrue(tasks.last().message.contains("剩余 2 项"), tasks.last().message)
            assertEquals(
                TaskStageStatus.PENDING,
                tasks.last().stage(BackupTask.STAGE_RESTORE_CONTACTS)?.status,
            )
            assertEquals(2, gateway.pendingRestoreTask()?.pendingCount)
        }
    }

    @Test
    fun restoreTaskDoesNotPersistWhenPermissionMissing() = withSpool { dir ->
        runBlocking {
            val restorer = RecordingRestorer()
            val gateway = gateway(
                spoolDir = dir,
                permissions = FakePermissionChecker(mutableSetOf()),
                restorer = restorer,
            )
            val result = gateway.restoreTask(
                payload = BackupPayload(contacts = contacts(2)),
                options = RestoreOptions(),
                backupId = "backup-1",
                fileName = "a.zenkitbak",
                onProgress = { _, _ -> },
                onTaskUpdate = {},
                isCancelled = { false },
            )
            assertEquals(2, result.summary.failed)
            assertEquals(listOf("缺少通讯录读写权限"), result.summary.failures)
            assertEquals(0, result.journal.processedCount)
            assertTrue(restorer.requests.isEmpty())
            assertNull(gateway.pendingRestoreTask())
        }
    }

    @Test
    fun restoreTaskWithEmptyPayloadDoesNothing() = withSpool { dir ->
        runBlocking {
            val restorer = RecordingRestorer()
            val gateway = gateway(spoolDir = dir, restorer = restorer)
            val result = gateway.restoreTask(
                payload = BackupPayload(),
                options = RestoreOptions(),
                backupId = "backup-1",
                fileName = "a.zenkitbak",
                onProgress = { _, _ -> },
                onTaskUpdate = {},
                isCancelled = { false },
            )
            assertEquals(0, result.summary.total)
            assertEquals(0, result.journal.total)
            assertTrue(restorer.requests.isEmpty())
            assertNull(gateway.pendingRestoreTask())
        }
    }

    @Test
    fun rollbackRestoreRevertsInReverseOrderAndClearsStateOnSuccess() = withSpool { dir ->
        runBlocking {
            val restorer = RecordingRestorer()
            val gateway = gateway(spoolDir = dir, restorer = restorer)
            gateway.restoreTask(
                payload = BackupPayload(contacts = contacts(3)),
                options = RestoreOptions(),
                backupId = "backup-1",
                fileName = "a.zenkitbak",
                onProgress = { _, _ -> },
                onTaskUpdate = {},
                isCancelled = { false },
            )
            assertEquals(3, gateway.pendingRestoreTask()?.undoLog?.size)
            val summary = gateway.rollbackRestore(isCancelled = { false })
            assertTrue(summary.succeeded)
            assertEquals(3, summary.removedContacts)
            assertEquals(
                listOf(103L, 102L, 101L),
                restorer.rollbackOps.map { (it as RollbackOp.DeleteRawContact).rawId },
            )
            assertNull(gateway.pendingRestoreTask())
        }
    }

    @Test
    fun rollbackRestoreKeepsStateWhenAnyOperationFails() = withSpool { dir ->
        runBlocking {
            val restorer = RecordingRestorer()
            val gateway = gateway(spoolDir = dir, restorer = restorer)
            gateway.restoreTask(
                payload = BackupPayload(contacts = contacts(3)),
                options = RestoreOptions(),
                backupId = "backup-1",
                fileName = "a.zenkitbak",
                onProgress = { _, _ -> },
                onTaskUpdate = {},
                isCancelled = { false },
            )
            restorer.rollbackSummary = RollbackSummary(
                removedContacts = 2,
                failed = 1,
                failures = listOf("联系人 #1: 联系人已不存在或无法删除"),
                supported = true,
            )
            val summary = gateway.rollbackRestore(isCancelled = { false })
            assertFalse(summary.succeeded)
            assertEquals(1, summary.failed)
            assertNotNull(gateway.pendingRestoreTask())
        }
    }

    @Test
    fun rollbackRestoreWithoutUndoLogReportsNothingToRollback() = withSpool { dir ->
        runBlocking {
            val kv = MemoryKeyValueStore()
            val restorer = RecordingRestorer()
            val gateway = gateway(spoolDir = dir, restorer = restorer, kv = kv)
            val empty = gateway.rollbackRestore(isCancelled = { false })
            assertEquals("没有可回滚的恢复记录", empty.message)
            assertTrue(restorer.rollbackOps.isEmpty())

            PreferencesRestoreTaskStore(kv).save(
                RestoreTaskState(
                    backupId = "backup-1",
                    fileName = "a.zenkitbak",
                    strategy = RestoreStrategy.SKIP_EXISTING,
                    journal = RestoreJournal.fresh(2),
                    undoLog = RestoreUndoLog(),
                    updatedAt = 1_767_000_000_000L,
                ),
            )
            val noUndo = gateway.rollbackRestore(isCancelled = { false })
            assertEquals("没有可回滚的恢复记录", noUndo.message)
            assertTrue(restorer.rollbackOps.isEmpty())
            assertNotNull(gateway.pendingRestoreTask())
        }
    }

    @Test
    fun rollbackRestoreWithoutStoreIsUnsupported() = withSpool { dir ->
        runBlocking {
            val restorer = RecordingRestorer()
            val gateway = gateway(spoolDir = dir, restorer = restorer, withStores = false)
            val summary = gateway.rollbackRestore(isCancelled = { false })
            assertFalse(summary.supported)
            assertEquals("当前环境不支持回滚", summary.message)
            assertTrue(restorer.rollbackOps.isEmpty())
            assertNull(gateway.pendingRestoreTask())
        }
    }
}

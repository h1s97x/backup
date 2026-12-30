package com.zenkit.backup.data

import com.zenkit.backup.domain.BackupCounts
import com.zenkit.backup.domain.BackupCrypto
import com.zenkit.backup.domain.BackupFiles
import com.zenkit.backup.domain.BackupFormat
import com.zenkit.backup.domain.BackupPayload
import com.zenkit.backup.domain.BackupPermissions
import com.zenkit.backup.domain.BackupSelection
import com.zenkit.backup.domain.CalendarEventRecord
import com.zenkit.backup.domain.CallLogRecord
import com.zenkit.backup.domain.ContactRecord
import com.zenkit.backup.domain.DataType
import com.zenkit.backup.domain.DeviceInfo
import com.zenkit.backup.domain.ExportResult
import com.zenkit.backup.domain.ExportStage
import com.zenkit.backup.domain.InspectResult
import com.zenkit.backup.domain.LabeledValue
import com.zenkit.backup.domain.RestoreOptions
import com.zenkit.backup.domain.RestoreStrategy
import com.zenkit.backup.domain.RestoreSummary
import com.zenkit.backup.domain.SmsRecord
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AndroidBackupGatewayTest {

    private class FakePermissionChecker(val granted: MutableSet<String> = mutableSetOf()) : PermissionChecker {
        override fun isGranted(permission: String): Boolean = permission in granted
    }

    private open class FakeSource : DeviceDataSource {
        var contacts = listOf(
            ContactRecord(displayName = "测试甲", phones = listOf(LabeledValue("13800000001", "CELL"))),
            ContactRecord(displayName = "测试乙", phones = listOf(LabeledValue("13800000002", "HOME"))),
        )
        var sms = listOf(SmsRecord("10086", 1_767_000_000_000, 1, "测试短信"))
        var calls = listOf(CallLogRecord("10086", 1_767_000_000_000, 12, 1, "客服"))
        var events = listOf(CalendarEventRecord(id = 1, title = "会议", startMillis = 1_767_000_000_000, endMillis = 1_767_003_600_000))
        override fun readContacts() = contacts
        override fun readSms() = sms
        override fun readCallLogs() = calls
        override fun readCalendarEvents() = events
        override fun deviceInfo() = DeviceInfo("Google", "sdk_gphone64_x86_64", 36)
    }

    private class FakeFileStore : BackupFileStore {
        val files = LinkedHashMap<String, Pair<String, ByteArray>>()
        var counter = 0
        override val locationLabel: String = "文档/Backup"
        override fun writeBackup(fileName: String, write: (java.io.OutputStream) -> Unit): String {
            counter++
            val id = "content://media/external/file/$counter"
            val out = java.io.ByteArrayOutputStream()
            write(out)
            files[id] = fileName to out.toByteArray()
            return id
        }
        override fun listBackups(): List<StoredBackupMeta> = files.map { (id, value) ->
            StoredBackupMeta(id, value.first, value.second.size.toLong(), 1_767_000_000_000)
        }.reversed()
        override fun openBackup(id: String): OpenedBackup {
            val bytes = files[id]?.second ?: throw java.io.FileNotFoundException("not found")
            return OpenedBackup(bytes.inputStream(), bytes.size.toLong())
        }
        override fun readManifestBytes(id: String): ByteArray? =
            files[id]?.second?.let { BackupFormat.extractManifestBytes(it.inputStream()) }
        override fun resolveFileName(id: String): String = files[id]?.first ?: "undefined.zenkitbak"
        override fun deleteBackup(id: String): Boolean = files.remove(id) != null
        override fun renameBackup(id: String, newFileName: String): Boolean {
            val current = files[id] ?: return false
            if (files.values.any { it.first == newFileName }) return false
            files[id] = newFileName to current.second
            return true
        }
        val copied = mutableListOf<Pair<String, String>>()
        var copyResult: Boolean = true
        override fun copyToUri(id: String, targetUri: String): Boolean {
            copied.add(id to targetUri)
            return copyResult && files.containsKey(id)
        }
    }

    private class FakeRestorer : ContactRestorer {
        var received: List<ContactRecord> = emptyList()
        var receivedOptions: RestoreOptions = RestoreOptions()
        var progressCallback: ((Int, Int) -> Unit)? = null
        var cancelProbe: () -> Boolean = { false }
        var summary: RestoreSummary? = null
        override fun restore(
            contacts: List<ContactRecord>,
            options: RestoreOptions,
            onProgress: (done: Int, total: Int) -> Unit,
            isCancelled: () -> Boolean,
        ): RestoreSummary {
            received = contacts
            receivedOptions = options
            progressCallback = onProgress
            cancelProbe = isCancelled
            return summary ?: RestoreSummary(contacts.size, contacts.size, 0)
        }
    }

    private fun allPermissions() = mutableSetOf(
        BackupPermissions.READ_CONTACTS,
        BackupPermissions.WRITE_CONTACTS,
        BackupPermissions.READ_SMS,
        BackupPermissions.READ_CALL_LOG,
        BackupPermissions.READ_CALENDAR,
    )

    private fun gateway(
        permissions: FakePermissionChecker = FakePermissionChecker(allPermissions()),
        source: FakeSource = FakeSource(),
        store: FakeFileStore = FakeFileStore(),
        restorer: FakeRestorer = FakeRestorer(),
    ) = AndroidBackupGateway(
        appVersion = "0.1.0",
        permissionChecker = permissions,
        source = source,
        fileStore = store,
        contactRestorer = restorer,
        now = { 1_767_000_000_000L },
    )

    @Test
    fun exportWritesVerifiableArchiveAndReportsProgress() = runBlocking {
        val store = FakeFileStore()
        val gateway = gateway(store = store)
        val stages = mutableListOf<ExportStage>()
        val result = gateway.export(BackupSelection()) { stages.add(it) }
        assertTrue(result is ExportResult.Success, result.toString())
        val info = (result as ExportResult.Success).info
        assertEquals(BackupFiles.generateFileName(1_767_000_000_000L), info.fileName)
        assertEquals(BackupCounts(2, 1, 1, 1), info.counts)
        assertEquals("文档/Backup", info.location)
        assertEquals(64, info.checksum.length)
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
        assertEquals(1, store.files.size)
        val stored = store.files.values.single()
        assertEquals(info.fileName, stored.first)
        assertEquals(stored.second.size.toLong(), info.sizeBytes)
        val inspected = BackupFormat.inspect(stored.second, stored.first)
        assertTrue(inspected is com.zenkit.backup.domain.InspectOutcome.Success)
    }

    @Test
    fun exportSkipsUnselectedTypesAndFailsClearlyWhenPermissionMissing() = runBlocking {
        val source = FakeSource()
        val gateway = gateway(source = source)
        val result = gateway.export(BackupSelection(sms = false, callLogs = false, calendar = false)) {}
        assertTrue(result is ExportResult.Success)
        assertEquals(BackupCounts(contacts = 2), (result as ExportResult.Success).info.counts)

        val noSms = FakePermissionChecker(mutableSetOf(BackupPermissions.READ_CONTACTS, BackupPermissions.WRITE_CONTACTS))
        val store = FakeFileStore()
        val blocked = gateway(permissions = noSms, store = store).export(BackupSelection()) {}
        assertTrue(blocked is ExportResult.Failure)
        assertTrue(blocked.message.contains("短信"), blocked.message)
        assertTrue(store.files.isEmpty())
        // 只选联系人时，未授权的可选类型不阻塞
        val onlyContacts = gateway(permissions = noSms, store = store).export(BackupSelection(sms = false, callLogs = false, calendar = false)) {}
        assertTrue(onlyContacts is ExportResult.Success)
        assertEquals(BackupCounts(contacts = 2), (onlyContacts as ExportResult.Success).info.counts)
    }

    @Test
    fun exportWrapsSecurityExceptionIntoFailure() = runBlocking {
        val throwingSource = object : FakeSource() {
            override fun readContacts(): List<ContactRecord> = throw SecurityException("denied")
        }
        val denied = gateway(source = throwingSource).export(BackupSelection(sms = false, callLogs = false, calendar = false)) {}
        assertTrue(denied is ExportResult.Failure)
        assertEquals("读取数据时权限被拒绝，请重新完成授权后再试", (denied as ExportResult.Failure).message)
    }

    @Test
    fun historyAndInspectUseStoredManifest() = runBlocking {
        val store = FakeFileStore()
        val gateway = gateway(store = store)
        val exported = (gateway.export(BackupSelection()) {} as ExportResult.Success).info
        val history = gateway.listHistory()
        assertEquals(1, history.size)
        assertEquals(exported.fileName, history.single().fileName)
        assertEquals(BackupCounts(2, 1, 1, 1), history.single().counts)
        assertEquals(1_767_000_000_000L, history.single().createdAt)
        assertEquals(64, history.single().checksum!!.length)

        val inspected = gateway.inspect(history.single().id)
        assertTrue(inspected is InspectResult.Success, inspected.toString())
        val preview = (inspected as InspectResult.Success).preview
        assertEquals(exported.fileName, preview.fileName)
        assertEquals(BackupCounts(2, 1, 1, 1), preview.counts)
        assertEquals("测试甲", preview.payload.contacts.first().displayName)

        val missing = gateway.inspect("content://media/external/file/999")
        assertTrue(missing is InspectResult.Failure)
    }

    @Test
    fun corruptFileInspectReturnsFailureNotCrash() = runBlocking {
        val store = FakeFileStore()
        store.files["content://broken"] = "broken.zenkitbak" to "not a zip".toByteArray()
        val result = gateway(store = store).inspect("content://broken")
        assertTrue(result is InspectResult.Failure)
        assertNotNull(result.message)
        Unit
    }

    @Test
    fun restoreDelegatesAndGuardsPermission() = runBlocking {
        val restorer = FakeRestorer()
        val permissions = FakePermissionChecker(allPermissions())
        val gateway = gateway(permissions = permissions, restorer = restorer)
        val payload = BackupPayload(contacts = FakeSource().contacts)
        val ok = gateway.restoreContacts(payload)
        assertEquals(RestoreSummary(2, 2, 0), ok)
        assertEquals(payload.contacts, restorer.received)

        restorer.summary = RestoreSummary(2, 1, 1, listOf("测试乙: 写入失败"))
        val partial = gateway.restoreContacts(payload)
        assertEquals(1, partial.succeeded)
        assertEquals(1, partial.failed)
        assertEquals(listOf("测试乙: 写入失败"), partial.failures)

        // 跳过条数原样透传，总条数 = 新增 + 跳过 + 失败
        restorer.summary = RestoreSummary(total = 2, succeeded = 0, failed = 0, failures = emptyList(), skipped = 2)
        val allSkipped = gateway.restoreContacts(payload)
        assertEquals(RestoreSummary(2, 0, 0, emptyList(), skipped = 2), allSkipped)

        // 覆盖更新策略与 updated 计数透传给恢复器与调用方
        restorer.summary = RestoreSummary(total = 2, succeeded = 1, failed = 0, updated = 1)
        val overwritten = gateway.restoreContacts(payload, RestoreOptions(RestoreStrategy.OVERWRITE_EXISTING))
        assertEquals(RestoreStrategy.OVERWRITE_EXISTING, restorer.receivedOptions.strategy)
        assertEquals(RestoreSummary(2, 1, 0, updated = 1), overwritten)

        permissions.granted.clear()
        val denied = gateway.restoreContacts(payload)
        assertEquals(0, denied.succeeded)
        assertEquals(2, denied.failed)
        assertEquals(0, gateway.restoreContacts(BackupPayload()).total)
    }

    @Test
    fun restoreForwardsProgressAndCancelSignal() = runBlocking {
        val restorer = FakeRestorer()
        val payload = BackupPayload(contacts = FakeSource().contacts)
        var cancelFlag = false
        val progress = mutableListOf<Pair<Int, Int>>()
        restorer.summary = RestoreSummary(total = 2, succeeded = 1, failed = 0, cancelled = true)
        val result = gateway(restorer = restorer).restoreContacts(
            payload = payload,
            options = RestoreOptions(RestoreStrategy.SKIP_EXISTING),
            onProgress = { done, total -> progress.add(done to total) },
            isCancelled = { cancelFlag },
        )
        assertEquals(RestoreSummary(total = 2, succeeded = 1, failed = 0, cancelled = true), result)
        restorer.progressCallback?.invoke(1, 2)
        assertEquals(listOf(1 to 2), progress)
        assertFalse(restorer.cancelProbe())
        cancelFlag = true
        assertTrue(restorer.cancelProbe())
    }

    @Test
    fun copyToUriDelegatesAndGuardsBlankArguments() = runBlocking {
        val store = FakeFileStore()
        val gateway = gateway(store = store)
        gateway.export(BackupSelection()) {}
        val id = store.files.keys.single()

        assertTrue(gateway.copyToUri(id, "content://com.android.externalstorage.documents/document/sdcard%3ABackup.zenkitbak"))
        assertEquals(
            listOf(id to "content://com.android.externalstorage.documents/document/sdcard%3ABackup.zenkitbak"),
            store.copied,
        )

        // 空 id / 空目标地址直接拒绝，不触碰底层存储
        assertFalse(gateway.copyToUri("", "content://target"))
        assertFalse(gateway.copyToUri(id, "   "))
        assertEquals(1, store.copied.size)

        // 目标不存在或系统拒绝时返回 false
        assertFalse(gateway.copyToUri("content://media/external/file/999", "content://target"))
        store.copyResult = false
        assertFalse(gateway.copyToUri(id, "content://target"))
    }

    @Test
    fun renameAndDeleteDelegateToFileStore() = runBlocking {
        val store = FakeFileStore()
        val gateway = gateway(store = store)
        val info = (gateway.export(BackupSelection()) {} as ExportResult.Success).info
        val id = store.files.keys.single()

        assertTrue(gateway.renameBackup(id, "我的备份"))
        assertEquals("我的备份.zenkitbak", store.files[id]!!.first)
        // 非法文件名被拒绝，不触碰底层文件
        assertTrue(!gateway.renameBackup(id, "   "))
        assertEquals("我的备份.zenkitbak", store.files[id]!!.first)
        assertEquals(info.fileName, BackupFiles.generateFileName(1_767_000_000_000L))

        // 重命名后的文件仍可通过清单读取并校验
        assertEquals("我的备份.zenkitbak", gateway.listHistory().single().fileName)

        assertTrue(gateway.deleteBackup(id))
        assertTrue(store.files.isEmpty())
        assertTrue(!gateway.deleteBackup(id))
        assertTrue(gateway.listHistory().isEmpty())
    }

    @Test
    fun exportWithPasswordWritesEncryptedArchiveAndHidesHistoryManifest() = runBlocking {
        val store = FakeFileStore()
        val gateway = gateway(store = store)
        val result = gateway.export(BackupSelection(), password = "backup-pass") {}
        assertTrue(result is ExportResult.Success, result.toString())
        val info = (result as ExportResult.Success).info
        assertTrue(info.encrypted)
        assertEquals(BackupCounts(2, 1, 1, 1), info.counts)
        val stored = store.files.values.single()
        assertEquals(info.fileName, stored.first)
        assertEquals(stored.second.size.toLong(), info.sizeBytes)
        assertEquals(64, info.checksum.length)
        val text = stored.second.toString(Charsets.ISO_8859_1)
        assertEquals(true, text.startsWith("${BackupCrypto.MAGIC}\n"))

        // 加密后无法直接读取清单，历史记录回退到文件元数据而不是报错
        val history = gateway.listHistory()
        assertEquals(1, history.size)
        assertEquals(info.fileName, history.single().fileName)
        assertEquals(null, history.single().counts)
        assertEquals(null, history.single().checksum)
    }

    @Test
    fun exportWithInvalidPasswordFailsBeforeReadingOrWriting() = runBlocking {
        val store = FakeFileStore()
        val source = object : FakeSource() {
            var touched = false
            override fun readContacts(): List<ContactRecord> {
                touched = true
                return super.readContacts()
            }
        }
        val gateway = gateway(source = source, store = store)
        val blank = gateway.export(BackupSelection(), password = "") {}
        assertTrue(blank is ExportResult.Failure)
        assertEquals("密码不能为空", (blank as ExportResult.Failure).message)
        val short = gateway.export(BackupSelection(), password = "abc") {}
        assertTrue(short is ExportResult.Failure)
        assertEquals("密码至少 4 位", (short as ExportResult.Failure).message)
        assertFalse(source.touched)
        assertTrue(store.files.isEmpty())
    }

    @Test
    fun inspectForwardsPasswordAndDistinguishesEncryptedFromLegacyBackups() = runBlocking {
        val store = FakeFileStore()
        val gateway = gateway(store = store)
        val plainInfo = (gateway.export(BackupSelection()) {} as ExportResult.Success).info
        val plainId = store.files.keys.first()
        assertFalse(plainInfo.encrypted)

        val encryptedInfo = (gateway.export(BackupSelection(), password = "backup-pass") {} as ExportResult.Success).info
        val encryptedId = store.files.keys.last()
        assertTrue(encryptedInfo.encrypted)

        val needsPassword = gateway.inspect(encryptedId)
        assertEquals(InspectResult.NeedsPassword, needsPassword)
        val wrong = gateway.inspect(encryptedId, "wrong-pass")
        assertEquals(InspectResult.Failure(BackupCrypto.MESSAGE_WRONG_PASSWORD), wrong)
        val unlocked = gateway.inspect(encryptedId, "backup-pass")
        assertTrue(unlocked is InspectResult.Success, unlocked.toString())
        assertEquals(true, (unlocked as InspectResult.Success).preview.encrypted)
        assertEquals("测试甲", unlocked.preview.payload.contacts.first().displayName)
        assertEquals(BackupCounts(2, 1, 1, 1), unlocked.preview.counts)

        // 旧版未加密备份无论是否携带密码都按明文读取，不误报密码错误
        val legacy = gateway.inspect(plainId, "any-pass")
        assertTrue(legacy is InspectResult.Success, legacy.toString())
        assertEquals(false, (legacy as InspectResult.Success).preview.encrypted)
        assertEquals(BackupCounts(2, 1, 1, 1), legacy.preview.counts)
    }

    @Test
    fun permissionStatusRequiresAllPermissionsOfType() {
        val checker = FakePermissionChecker(mutableSetOf(BackupPermissions.READ_CONTACTS))
        val gateway = gateway(permissions = checker)
        assertEquals(false, gateway.isPermissionGranted(DataType.CONTACTS))
        checker.granted.add(BackupPermissions.WRITE_CONTACTS)
        assertEquals(true, gateway.isPermissionGranted(DataType.CONTACTS))
        assertEquals(false, gateway.isPermissionGranted(DataType.SMS))
        checker.granted.add(BackupPermissions.READ_SMS)
        assertEquals(true, gateway.isPermissionGranted(DataType.SMS))
    }
}

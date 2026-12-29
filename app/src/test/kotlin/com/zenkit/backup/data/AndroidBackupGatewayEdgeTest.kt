package com.zenkit.backup.data

import com.zenkit.backup.domain.BackupCounts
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
import com.zenkit.backup.domain.ManifestFile
import com.zenkit.backup.domain.MiniJson
import com.zenkit.backup.domain.RestoreOptions
import com.zenkit.backup.domain.RestoreSummary
import com.zenkit.backup.domain.SmsRecord
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AndroidBackupGatewayEdgeTest {

    private fun allPermissions() = mutableSetOf(
        BackupPermissions.READ_CONTACTS,
        BackupPermissions.WRITE_CONTACTS,
        BackupPermissions.READ_SMS,
        BackupPermissions.READ_CALL_LOG,
        BackupPermissions.READ_CALENDAR,
    )

    private class Perms(private val granted: Set<String> = emptySet()) : PermissionChecker {
        override fun isGranted(permission: String): Boolean = permission in granted
    }

    private open class RecordingSource : DeviceDataSource {
        val reads = mutableListOf<String>()
        override fun readContacts(): List<ContactRecord> {
            reads.add("contacts")
            return listOf(ContactRecord("甲", phones = listOf(LabeledValue("13800000001", "CELL"))))
        }
        override fun readSms(): List<SmsRecord> {
            reads.add("sms")
            return listOf(SmsRecord("10086", 1_767_000_000_000, 1, "hi"))
        }
        override fun readCallLogs(): List<CallLogRecord> {
            reads.add("calls")
            return listOf(CallLogRecord("10086", 1_767_000_000_000, 5, 1, "客服"))
        }
        override fun readCalendarEvents(): List<CalendarEventRecord> {
            reads.add("calendar")
            return emptyList()
        }
        override fun deviceInfo(): DeviceInfo = DeviceInfo("Test", "Fake", 36)
    }

    private class EdgeFileStore : BackupFileStore {
        override val locationLabel: String = "测试目录"
        val written = mutableListOf<Pair<String, ByteArray>>()
        var metas: List<StoredBackupMeta> = emptyList()
        val manifests = mutableMapOf<String, ByteArray?>()
        val manifestErrors = mutableSetOf<String>()
        val bytesById = mutableMapOf<String, ByteArray>()
        val bytesErrors = mutableMapOf<String, Exception>()
        var fileNameError: Exception? = null
        val deleted = mutableListOf<String>()
        var deleteError: Exception? = null
        val renamed = mutableListOf<Pair<String, String>>()
        var renameError: Exception? = null
        var renameResult = true
        val copied = mutableListOf<Pair<String, String>>()
        var copyError: Exception? = null
        var copyResult = true
        var writeError: Exception? = null
        var listError: Exception? = null

        override fun writeBackup(fileName: String, bytes: ByteArray): String {
            writeError?.let { throw it }
            written.add(fileName to bytes)
            return "id-${written.size}"
        }

        override fun listBackups(): List<StoredBackupMeta> {
            listError?.let { throw it }
            return metas
        }

        override fun readBytes(id: String, maxBytes: Int): ByteArray {
            bytesErrors[id]?.let { throw it }
            return bytesById[id] ?: throw java.io.FileNotFoundException("missing $id")
        }

        override fun readManifestBytes(id: String): ByteArray? {
            if (id in manifestErrors) throw RuntimeException("manifest read failed")
            return manifests[id]
        }

        override fun resolveFileName(id: String): String {
            fileNameError?.let { throw it }
            return "$id.zenkitbak"
        }

        override fun deleteBackup(id: String): Boolean {
            deleteError?.let { throw it }
            deleted.add(id)
            return true
        }

        override fun renameBackup(id: String, newFileName: String): Boolean {
            renameError?.let { throw it }
            renamed.add(id to newFileName)
            return renameResult
        }

        override fun copyToUri(id: String, targetUri: String): Boolean {
            copyError?.let { throw it }
            copied.add(id to targetUri)
            return copyResult
        }
    }

    private class EdgeRestorer : ContactRestorer {
        var invocations = 0
        var error: Exception? = null
        var summary: RestoreSummary? = null
        override fun restore(
            contacts: List<ContactRecord>,
            options: RestoreOptions,
            onProgress: (done: Int, total: Int) -> Unit,
            isCancelled: () -> Boolean,
        ): RestoreSummary {
            invocations++
            error?.let { throw it }
            return summary ?: RestoreSummary(contacts.size, contacts.size, 0)
        }
    }

    private fun gateway(
        permissions: PermissionChecker = Perms(allPermissions()),
        source: DeviceDataSource = RecordingSource(),
        store: BackupFileStore = EdgeFileStore(),
        restorer: ContactRestorer = EdgeRestorer(),
    ) = AndroidBackupGateway(
        appVersion = "0.1.0",
        permissionChecker = permissions,
        source = source,
        fileStore = store,
        contactRestorer = restorer,
        now = { 1_767_000_000_000L },
    )

    private fun validManifestBytes(createdAt: Long = 1000L, contactsCount: Int = 2): ByteArray {
        val contacts = "BEGIN:VCARD\r\nVERSION:3.0\r\nFN:甲\r\nEND:VCARD\r\n".toByteArray(Charsets.UTF_8)
        val sha = BackupFormat.sha256Hex(contacts)
        val file = ManifestFile("contacts.vcf", DataType.CONTACTS, contactsCount, contacts.size.toLong(), sha)
        val root = linkedMapOf<String, Any?>(
            "format" to BackupFormat.FORMAT,
            "formatVersion" to 1,
            "app" to BackupFormat.APP_ID,
            "appVersion" to "0.1.0",
            "createdAt" to createdAt,
            "counts" to linkedMapOf(
                "contacts" to contactsCount,
                "sms" to 0,
                "callLogs" to 0,
                "calendarEvents" to 0,
                "total" to contactsCount,
            ),
            "files" to listOf(
                linkedMapOf(
                    "path" to file.path,
                    "type" to "contacts",
                    "count" to file.count,
                    "bytes" to file.bytes,
                    "sha256" to file.sha256,
                ),
            ),
            "payloadSha256" to BackupFormat.payloadDigest(listOf(file)),
        )
        return MiniJson.stringify(root, pretty = true).toByteArray(Charsets.UTF_8)
    }

    @Test
    fun exportReportsExactPermissionFailureAndSkipsDataAccess() = runBlocking {
        val cases = listOf(
            Triple(
                emptySet<String>(),
                BackupSelection(),
                "缺少「通讯录」所需权限，请先在权限引导中完成授权",
            ),
            Triple(
                setOf(BackupPermissions.READ_CONTACTS, BackupPermissions.WRITE_CONTACTS),
                BackupSelection(sms = true, callLogs = false, calendar = false),
                "缺少「短信」所需权限，请先在权限引导中完成授权",
            ),
            Triple(
                setOf(
                    BackupPermissions.READ_CONTACTS,
                    BackupPermissions.WRITE_CONTACTS,
                    BackupPermissions.READ_SMS,
                ),
                BackupSelection(sms = false, callLogs = true, calendar = false),
                "缺少「通话记录」所需权限，请先在权限引导中完成授权",
            ),
            Triple(
                setOf(
                    BackupPermissions.READ_CONTACTS,
                    BackupPermissions.WRITE_CONTACTS,
                    BackupPermissions.READ_SMS,
                    BackupPermissions.READ_CALL_LOG,
                ),
                BackupSelection(sms = false, callLogs = false, calendar = true),
                "缺少「日历事件」所需权限，请先在权限引导中完成授权",
            ),
        )
        for ((granted, selection, message) in cases) {
            val source = RecordingSource()
            val store = EdgeFileStore()
            val stages = mutableListOf<ExportStage>()
            val result = gateway(
                permissions = Perms(granted),
                source = source,
                store = store,
            ).export(selection) { stages.add(it) }
            assertTrue(result is ExportResult.Failure, result.toString())
            assertEquals(message, result.message)
            assertTrue(source.reads.isEmpty())
            assertTrue(stages.isEmpty())
            assertTrue(store.written.isEmpty())
        }
    }

    @Test
    fun exportReadsOnlySelectedTypesAndKeepsStageOrder() = runBlocking {
        val source = RecordingSource()
        val store = EdgeFileStore()
        val stages = mutableListOf<ExportStage>()
        val result = gateway(source = source, store = store)
            .export(BackupSelection(sms = false, callLogs = true, calendar = false)) { stages.add(it) }
        assertTrue(result is ExportResult.Success, result.toString())
        assertEquals(listOf("contacts", "calls"), source.reads)
        assertEquals(
            listOf(
                ExportStage.READING_CONTACTS,
                ExportStage.READING_CALL_LOGS,
                ExportStage.PACKING,
                ExportStage.SAVING,
            ),
            stages,
        )
        assertEquals(1, store.written.size)
        assertEquals(BackupCounts(contacts = 1, callLogs = 1), result.info.counts)
    }

    @Test
    fun exportMapsTooLargeAndUnknownWriteFailures() = runBlocking {
        val selection = BackupSelection(sms = false, callLogs = false, calendar = false)

        val tooLargeStore = EdgeFileStore().apply { writeError = BackupTooLargeException() }
        val tooLarge = gateway(store = tooLargeStore).export(selection) {}
        assertTrue(tooLarge is ExportResult.Failure, tooLarge.toString())
        assertEquals("备份文件超过 64 MB 上限，当前版本暂不支持", tooLarge.message)

        val fullStore = EdgeFileStore().apply { writeError = RuntimeException("磁盘已满") }
        val full = gateway(store = fullStore).export(selection) {}
        assertTrue(full is ExportResult.Failure)
        assertEquals("备份失败：磁盘已满", full.message)

        val blankStore = EdgeFileStore().apply { writeError = RuntimeException() }
        val blank = gateway(store = blankStore).export(selection) {}
        assertTrue(blank is ExportResult.Failure)
        assertEquals("备份失败：未知错误", blank.message)

        val readTooLarge = object : RecordingSource() {
            override fun readSms(): List<SmsRecord> = throw BackupTooLargeException()
        }
        val readResult = gateway(source = readTooLarge).export(BackupSelection(callLogs = false, calendar = false)) {}
        assertTrue(readResult is ExportResult.Failure)
        assertEquals("备份文件超过 64 MB 上限，当前版本暂不支持", readResult.message)
    }

    @Test
    fun listHistorySortsByManifestTimeAndFallsBackForMissingManifest() = runBlocking {
        val store = EdgeFileStore()
        store.metas = listOf(
            StoredBackupMeta("a", "a.zenkitbak", 100, 5000),
            StoredBackupMeta("b", "b.zenkitbak", 200, 3000),
            StoredBackupMeta("c", "c.zenkitbak", 300, 9000),
            StoredBackupMeta("d", "d.zenkitbak", 400, 4000),
        )
        store.manifests["a"] = null
        store.manifestErrors.add("b")
        store.manifests["c"] = validManifestBytes(createdAt = 1000L, contactsCount = 2)
        store.manifests["d"] = "garbage".toByteArray()

        val history = gateway(store = store).listHistory()
        assertEquals(listOf("a", "d", "b", "c"), history.map { it.id })
        val fallback = history[0]
        assertEquals(5000L, fallback.createdAt)
        assertEquals(100L, fallback.sizeBytes)
        assertEquals("a.zenkitbak", fallback.fileName)
        assertNull(fallback.counts)
        assertNull(fallback.checksum)
        assertEquals(4000L, history[1].createdAt)
        assertNull(history[1].counts)
        assertEquals(3000L, history[2].createdAt)
        assertNull(history[2].counts)
        val fromManifest = history[3]
        assertEquals(1000L, fromManifest.createdAt)
        assertEquals(BackupCounts(contacts = 2), fromManifest.counts)
        assertEquals(64, fromManifest.checksum!!.length)

        store.listError = RuntimeException("io")
        assertTrue(gateway(store = store).listHistory().isEmpty())
        store.listError = null
        store.metas = emptyList()
        assertTrue(gateway(store = store).listHistory().isEmpty())
    }

    @Test
    fun inspectMapsReadFailuresAndTooLarge() = runBlocking {
        val cases = listOf<Pair<Exception, String>>(
            BackupTooLargeException() to "备份文件超过 64 MB 上限，当前版本暂不支持",
            SecurityException("denied") to "没有读取该文件的权限，请重新选择备份文件",
            IllegalStateException("boom") to "无法读取备份文件：boom",
            IllegalStateException() to "无法读取备份文件：未知错误",
        )
        for ((error, message) in cases) {
            val store = EdgeFileStore().apply { bytesErrors["id"] = error }
            val result = gateway(store = store).inspect("id")
            assertTrue(result is InspectResult.Failure, result.toString())
            assertEquals(message, result.message)
        }

        val resolveDenied = EdgeFileStore().apply {
            bytesById["id"] = "anything".toByteArray()
            fileNameError = SecurityException()
        }
        val result = gateway(store = resolveDenied).inspect("id")
        assertTrue(result is InspectResult.Failure)
        assertEquals("没有读取该文件的权限，请重新选择备份文件", result.message)
    }

    @Test
    fun restoreMapsPermissionAndRestorerFailures() = runBlocking {
        val contacts = listOf(
            ContactRecord("甲", phones = listOf(LabeledValue("13800000001", "CELL"))),
            ContactRecord("乙"),
        )
        val payload = BackupPayload(contacts = contacts)

        val restorer = EdgeRestorer()
        val denied = gateway(permissions = Perms(), restorer = restorer).restoreContacts(payload)
        assertEquals(RestoreSummary(2, 0, 2, listOf("缺少通讯录读写权限")), denied)
        assertEquals(0, restorer.invocations)

        restorer.error = SecurityException("denied")
        val security = gateway(restorer = restorer).restoreContacts(payload)
        assertEquals(RestoreSummary(2, 0, 2, listOf("缺少通讯录读写权限")), security)
        assertEquals(1, restorer.invocations)

        restorer.error = RuntimeException("db")
        val db = gateway(restorer = restorer).restoreContacts(payload)
        assertEquals(RestoreSummary(2, 0, 2, listOf("恢复失败：db")), db)

        restorer.error = RuntimeException()
        val unknown = gateway(restorer = restorer).restoreContacts(payload)
        assertEquals(RestoreSummary(2, 0, 2, listOf("恢复失败：未知错误")), unknown)

        restorer.error = null
        restorer.invocations = 0
        val empty = gateway(permissions = Perms(), restorer = restorer).restoreContacts(BackupPayload())
        assertEquals(RestoreSummary(0, 0, 0), empty)
        assertEquals(0, restorer.invocations)
    }

    @Test
    fun deleteRenameCopyCatchExceptionsAndSanitizeRename() = runBlocking {
        val store = EdgeFileStore()
        val gateway = gateway(store = store)

        store.deleteError = RuntimeException("io")
        assertFalse(gateway.deleteBackup("id"))
        store.renameError = RuntimeException("io")
        assertFalse(gateway.renameBackup("id", "新名字"))
        store.copyError = RuntimeException("io")
        assertFalse(gateway.copyToUri("id", "content://target"))
        assertTrue(store.deleted.isEmpty())
        assertTrue(store.renamed.isEmpty())
        assertTrue(store.copied.isEmpty())

        store.deleteError = null
        store.renameError = null
        store.copyError = null
        assertTrue(gateway.renameBackup("id", " a/b "))
        assertEquals(listOf("id" to "a_b.zenkitbak"), store.renamed)
        store.renameResult = false
        assertFalse(gateway.renameBackup("id", "合法名字"))
        assertEquals(2, store.renamed.size)
        store.renameResult = true
        assertFalse(gateway.renameBackup("id", "   "))
        assertFalse(gateway.renameBackup("id", "..."))
        assertEquals(2, store.renamed.size)

        assertTrue(gateway.copyToUri("id", "content://target"))
        assertEquals(listOf("id" to "content://target"), store.copied)
        store.copyResult = false
        assertFalse(gateway.copyToUri("id", "content://target"))
        assertFalse(gateway.copyToUri(" ", "content://target"))
        assertFalse(gateway.copyToUri("id", " "))
        assertEquals(2, store.copied.size)

        assertTrue(gateway.deleteBackup("id"))
        assertEquals(listOf("id"), store.deleted)
    }

    @Test
    fun permissionStatusRequiresEveryPermissionForEachType() {
        val granted = mutableSetOf(
            BackupPermissions.READ_CONTACTS,
            BackupPermissions.WRITE_CONTACTS,
        )
        val gateway = gateway(permissions = Perms(granted))
        assertTrue(gateway.isPermissionGranted(DataType.CONTACTS))
        assertFalse(gateway.isPermissionGranted(DataType.SMS))
        assertFalse(gateway.isPermissionGranted(DataType.CALL_LOGS))
        assertFalse(gateway.isPermissionGranted(DataType.CALENDAR))

        granted.add(BackupPermissions.READ_SMS)
        assertTrue(gateway.isPermissionGranted(DataType.SMS))
        assertFalse(gateway.isPermissionGranted(DataType.CALL_LOGS))

        granted.add(BackupPermissions.READ_CALL_LOG)
        assertTrue(gateway.isPermissionGranted(DataType.CALL_LOGS))

        granted.remove(BackupPermissions.WRITE_CONTACTS)
        assertFalse(gateway.isPermissionGranted(DataType.CONTACTS))

        granted.add(BackupPermissions.READ_CALENDAR)
        assertTrue(gateway.isPermissionGranted(DataType.CALENDAR))
    }
}

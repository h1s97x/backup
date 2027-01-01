package com.zenkit.backup.data

import com.zenkit.backup.domain.BackupCrypto
import com.zenkit.backup.domain.BackupPayload
import com.zenkit.backup.domain.BackupPermissions
import com.zenkit.backup.domain.BackupSelection
import com.zenkit.backup.domain.BackupTask
import com.zenkit.backup.domain.CalendarDedupe
import com.zenkit.backup.domain.CalendarEventRecord
import com.zenkit.backup.domain.CalendarRestoreSink
import com.zenkit.backup.domain.CallLogRecord
import com.zenkit.backup.domain.ContactRecord
import com.zenkit.backup.domain.DataType
import com.zenkit.backup.domain.DeviceInfo
import com.zenkit.backup.domain.DeviceMediaItem
import com.zenkit.backup.domain.ExportResult
import com.zenkit.backup.domain.ExportStage
import com.zenkit.backup.domain.ExportStageEntry
import com.zenkit.backup.domain.InspectResult
import com.zenkit.backup.domain.MediaAssetSource
import com.zenkit.backup.domain.MediaRecord
import com.zenkit.backup.domain.MediaRestoreSink
import com.zenkit.backup.domain.MediaWriteSession
import com.zenkit.backup.domain.RestoreOptions
import com.zenkit.backup.domain.RestoreSummary
import com.zenkit.backup.domain.SmsRecord
import com.zenkit.backup.domain.TaskStageStatus
import com.zenkit.backup.domain.TaskStatus
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 照片 / 视频导出与日历、照片视频写回在数据层的行为（权限、续传、取消、失败提示）。 */
class AndroidBackupGatewayMediaTest {

    private class FakePermissions(granted: Set<String> = emptySet()) : PermissionChecker {
        val granted = granted.toMutableSet()
        override fun isGranted(permission: String): Boolean = permission in granted
    }

    private class FakeDevice(private val sdk: Int = 36) : DeviceDataSource {
        var events = listOf(
            CalendarEventRecord(id = 1, title = "会议", startMillis = 10L, endMillis = 20L, calendarName = "个人"),
        )

        override fun readContacts(): List<ContactRecord> = listOf(ContactRecord(displayName = "测试联系人"))

        override fun readSms(): List<SmsRecord> = emptyList()

        override fun readCallLogs(): List<CallLogRecord> = emptyList()

        override fun readCalendarEvents(): List<CalendarEventRecord> = events

        override fun deviceInfo(): DeviceInfo = DeviceInfo("Google", "sdk_gphone64_x86_64", sdk)
    }

    private class MemoryFileStore : BackupFileStore {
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

        override fun readManifestBytes(id: String): ByteArray? = null

        override fun resolveFileName(id: String): String = files[id]?.first ?: "undefined.zenkitbak"

        override fun deleteBackup(id: String): Boolean = files.remove(id) != null

        override fun renameBackup(id: String, newFileName: String): Boolean = files.containsKey(id)

        override fun copyToUri(id: String, targetUri: String): Boolean = files.containsKey(id)
    }

    private class NoopRestorer : ContactRestorer {
        override fun restore(
            contacts: List<ContactRecord>,
            options: RestoreOptions,
            onProgress: (done: Int, total: Int) -> Unit,
            isCancelled: () -> Boolean,
        ): RestoreSummary = RestoreSummary(contacts.size, contacts.size, 0)
    }

    private class FakeMediaSource(
        private val files: Map<String, ByteArray> = linkedMapOf(
            "a.jpg" to "photo-甲".toByteArray(),
            "b.mp4" to "video-乙".toByteArray(),
        ),
    ) : MediaAssetSource {
        var listCalls = 0
        var forbidList = false
        var failOpen: String? = null

        override fun list(): List<DeviceMediaItem> {
            listCalls++
            if (forbidList) throw IllegalStateException("不应重新读取照片 / 视频")
            return files.map { (name, bytes) ->
                DeviceMediaItem(
                    displayName = name,
                    mimeType = if (name.endsWith(".mp4")) "video/mp4" else "image/jpeg",
                    sizeBytes = bytes.size.toLong(),
                    relativePath = if (name.endsWith(".mp4")) "Movies/" else "DCIM/Camera/",
                    dateModifiedMillis = 1_767_000_000_000L,
                )
            }
        }

        override fun openItem(item: DeviceMediaItem): InputStream {
            if (item.displayName == failOpen) throw IOException("读取中断")
            return ByteArrayInputStream(files.getValue(item.displayName))
        }

        override fun openRecord(record: MediaRecord): InputStream? =
            files[record.displayName]?.let { ByteArrayInputStream(it) }
    }

    private class FakeCalendarSink(
        private val securityOn: Set<String> = emptySet(),
    ) : CalendarRestoreSink {
        val inserted = mutableListOf<CalendarEventRecord>()
        private val existing = mutableSetOf<String>()

        override fun exists(event: CalendarEventRecord): Boolean = CalendarDedupe.key(event) in existing

        override fun insert(event: CalendarEventRecord) {
            val key = CalendarDedupe.key(event)
            if (key in securityOn) throw SecurityException("denied")
            inserted.add(event)
            existing.add(key)
        }
    }

    private class FakeMediaSink : MediaRestoreSink {
        val written = linkedMapOf<String, ByteArray>()
        private val existing = mutableSetOf<String>()

        override fun shouldRestore(record: MediaRecord): Boolean = record.displayName !in existing

        override fun open(record: MediaRecord): MediaWriteSession = Session(record)

        private inner class Session(private val record: MediaRecord) : MediaWriteSession {
            private val buffer = ByteArrayOutputStream()
            override val output: OutputStream = buffer

            override fun commit() {
                written[record.displayName] = buffer.toByteArray()
                existing.add(record.displayName)
            }

            override fun abort() = Unit
        }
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

    private fun withSpool(block: (File) -> Unit) {
        val dir = File.createTempFile("zenkit-gw-media-", "")
        dir.delete()
        assertTrue(dir.mkdirs())
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun mediaPermissions(sdk: Int = 36) = mutableSetOf(
        BackupPermissions.READ_CONTACTS,
        BackupPermissions.WRITE_CONTACTS,
        BackupPermissions.READ_CALENDAR,
        BackupPermissions.WRITE_CALENDAR,
    ).apply {
        addAll(BackupPermissions.forRestore(DataType.MEDIA, sdk))
    }

    private fun gateway(
        spoolDir: File,
        permissions: FakePermissions = FakePermissions(mediaPermissions()),
        device: FakeDevice = FakeDevice(),
        store: MemoryFileStore = MemoryFileStore(),
        mediaSource: MediaAssetSource? = FakeMediaSource(),
        calendarSink: CalendarRestoreSink? = FakeCalendarSink(),
        mediaSink: MediaRestoreSink? = FakeMediaSink(),
        kv: MemoryKeyValueStore = MemoryKeyValueStore(),
        checkpointStore: FileExportCheckpointStore? = FileExportCheckpointStore(spoolDir, kv),
    ) = AndroidBackupGateway(
        appVersion = "0.0.5",
        permissionChecker = permissions,
        source = device,
        fileStore = store,
        contactRestorer = NoopRestorer(),
        now = { 1_767_000_000_000L },
        spoolDir = spoolDir,
        checkpointStore = checkpointStore,
        mediaSource = mediaSource,
        calendarSink = calendarSink,
        mediaRestoreSink = mediaSink,
    )

    private val mediaSelection = BackupSelection(
        contacts = false,
        sms = false,
        callLogs = false,
        calendar = false,
        media = true,
    )

    private suspend fun exportMedia(
        gateway: AndroidBackupGateway,
        selection: BackupSelection = mediaSelection,
        password: String? = null,
        stages: MutableList<ExportStage> = mutableListOf(),
        tasks: MutableList<BackupTask> = mutableListOf(),
        isCancelled: () -> Boolean = { false },
        cancelWhen: (BackupTask) -> Boolean = { false },
    ): ExportResult {
        var cancel = false
        return gateway.exportTask(
            selection = selection,
            password = password,
            onProgress = { stages.add(it) },
            onTaskUpdate = { task ->
                tasks.add(task)
                if (cancelWhen(task)) cancel = true
            },
            isCancelled = { cancel || isCancelled() },
        )
    }

    /** 照片 / 视频索引已写入检查点后立刻取消，用于构造可续传的中断现场。 */
    private fun afterMediaDone(task: BackupTask): Boolean =
        task.stages.any { it.key == DataType.MEDIA.key && it.status == TaskStageStatus.DONE }

    @Test
    fun exportWithMediaProducesVerifiableVersionTwoArchive() = withSpool { dir ->
        runBlocking {
            val store = MemoryFileStore()
            val gateway = gateway(dir, store = store)
            val stages = mutableListOf<ExportStage>()
            val tasks = mutableListOf<BackupTask>()
            val result = exportMedia(gateway, stages = stages, tasks = tasks)
            assertTrue(result is ExportResult.Success, result.toString())
            val info = (result as ExportResult.Success).info
            assertEquals(2, info.counts.media)
            assertEquals(listOf(DataType.MEDIA), info.files.map { it.type })
            assertEquals(listOf(ExportStage.READING_MEDIA, ExportStage.PACKING, ExportStage.SAVING), stages)
            assertEquals(TaskStatus.COMPLETED, tasks.last().status)

            val id = store.files.keys.single()
            val inspected = gateway.inspect(id)
            assertTrue(inspected is InspectResult.Success, inspected.toString())
            val preview = (inspected as InspectResult.Success).preview
            assertEquals(2, preview.counts.media)
            assertEquals(listOf("a.jpg", "b.mp4"), preview.payload.media.map { it.displayName })
            assertTrue(preview.payload.media.all { it.sha256.length == 64 })
            assertNull(gateway.pendingExportTask())
        }
    }

    @Test
    fun mediaStageReportsDeviceBytesNotIndexJsonBytes() = withSpool { dir ->
        runBlocking {
            val tasks = mutableListOf<BackupTask>()
            val result = exportMedia(gateway(dir), tasks = tasks)
            assertTrue(result is ExportResult.Success, result.toString())
            val stage = tasks.last().stages.single { it.key == DataType.MEDIA.key }
            val expected = "photo-甲".toByteArray().size + "video-乙".toByteArray().size
            assertEquals(expected.toLong(), stage.bytes)
            assertEquals(2, stage.count)
        }
    }

    @Test
    fun exportMediaWithoutSourceFails() = withSpool { dir ->
        runBlocking {
            val result = exportMedia(gateway(dir, mediaSource = null))
            assertTrue(result is ExportResult.Failure)
            assertEquals("当前环境不支持备份照片 / 视频", (result as ExportResult.Failure).message)
        }
    }

    @Test
    fun exportMediaWithoutReadPermissionFails() = withSpool { dir ->
        runBlocking {
            val permissions = FakePermissions(mediaPermissions() - BackupPermissions.READ_MEDIA_VIDEO)
            val result = exportMedia(gateway(dir, permissions = permissions))
            assertTrue(result is ExportResult.Failure)
            assertTrue((result as ExportResult.Failure).message.contains("照片 / 视频"), result.message)
        }
    }

    @Test
    fun mediaReadFailureBecomesExportFailure() = withSpool { dir ->
        runBlocking {
            val source = FakeMediaSource().apply { failOpen = "b.mp4" }
            val tasks = mutableListOf<BackupTask>()
            val result = exportMedia(gateway(dir, mediaSource = source), tasks = tasks)
            assertTrue(result is ExportResult.Failure)
            val message = (result as ExportResult.Failure).message
            assertTrue(message.contains("读取照片 / 视频失败"), message)
            assertTrue(message.contains("b.mp4"), message)
            assertEquals(TaskStatus.FAILED, tasks.last().status)
        }
    }

    @Test
    fun cancelDuringMediaIndexKeepsNoPartialCheckpoint() = withSpool { dir ->
        runBlocking {
            val store = MemoryFileStore()
            val gateway = gateway(dir, store = store)
            var cancel = false
            val result = gateway.exportTask(
                selection = mediaSelection,
                password = null,
                onProgress = { if (it == ExportStage.READING_MEDIA) cancel = true },
                onTaskUpdate = {},
                isCancelled = { cancel },
            )
            assertTrue(result is ExportResult.Cancelled, result.toString())
            assertTrue(store.files.isEmpty())
            // 索引未读完就取消时不保留半份索引，避免下次续传打出只含部分照片的备份。
            assertNull(gateway.pendingExportTask())
        }
    }

    @Test
    fun resumeReusesMediaIndexWithoutListingDeviceAgain() = withSpool { dir ->
        runBlocking {
            val kv = MemoryKeyValueStore()
            val checkpointStore = FileExportCheckpointStore(dir, kv)
            val source = FakeMediaSource()
            val store = MemoryFileStore()
            val gateway = gateway(dir, store = store, mediaSource = source, kv = kv, checkpointStore = checkpointStore)
            val first = exportMedia(gateway, cancelWhen = ::afterMediaDone)
            assertTrue(first is ExportResult.Cancelled, first.toString())
            val checkpoint = assertNotNull(gateway.pendingExportTask())
            assertEquals(1, checkpoint.entries.size)
            assertEquals(DataType.MEDIA, checkpoint.entries.keys.single())

            source.forbidList = true
            val tasks = mutableListOf<BackupTask>()
            val second = exportMedia(gateway, tasks = tasks)
            assertTrue(second is ExportResult.Success, second.toString())
            assertEquals(2, (second as ExportResult.Success).info.counts.media)
            assertEquals(1, source.listCalls)
            assertEquals(1, tasks.last().reusedStages)
            assertNull(gateway.pendingExportTask())
        }
    }

    @Test
    fun resumeRejectsMediaIndexThatNoLongerMatchesCount() = withSpool { dir ->
        runBlocking {
            val kv = MemoryKeyValueStore()
            val checkpointStore = FileExportCheckpointStore(dir, kv)
            val source = FakeMediaSource()
            val gateway = gateway(dir, mediaSource = source, kv = kv, checkpointStore = checkpointStore)
            val first = exportMedia(gateway, cancelWhen = ::afterMediaDone)
            assertTrue(first is ExportResult.Cancelled, first.toString())
            val checkpoint = assertNotNull(gateway.pendingExportTask())
            val entry = checkpoint.entries.getValue(DataType.MEDIA)
            val spool = assertNotNull(checkpointStore.resolve(entry))
            // 索引被清空但大小与校验和同步更新：续传校验通过，仍必须因条数不符而重新读取设备。
            spool.writeBytes("[]".toByteArray())
            val fixed = ExportStageEntry(
                type = entry.type,
                count = entry.count,
                bytes = spool.length(),
                sha256 = sha256Hex(spool.readBytes()),
                fileName = entry.fileName,
            )
            checkpointStore.save(checkpoint.copy(entries = mapOf(DataType.MEDIA to fixed)))
            source.forbidList = true
            val result = exportMedia(gateway)
            assertTrue(result is ExportResult.Failure)
            assertTrue((result as ExportResult.Failure).message.contains("不应重新读取"), result.message)
        }
    }

    @Test
    fun restoreAdditionalWritesCalendarAndMedia() = withSpool { dir ->
        runBlocking {
            val store = MemoryFileStore()
            val calendarSink = FakeCalendarSink()
            val mediaSink = FakeMediaSink()
            val gateway = gateway(dir, store = store, calendarSink = calendarSink, mediaSink = mediaSink)
            val selection = BackupSelection(contacts = false, sms = false, callLogs = false, calendar = true, media = true)
            val exported = exportMedia(gateway, selection = selection)
            assertTrue(exported is ExportResult.Success, exported.toString())
            val id = store.files.keys.single()
            val preview = (gateway.inspect(id) as InspectResult.Success).preview
            val progress = mutableListOf<Pair<Int, Int>>()
            val result = gateway.restoreAdditional(
                payload = preview.payload,
                backupId = id,
                password = null,
                onProgress = { done, total -> progress.add(done to total) },
                isCancelled = { false },
            )
            assertTrue(result.hasAny)
            assertFalse(result.cancelled)
            assertEquals(0, result.failed)
            assertEquals(1, result.calendar?.succeeded)
            assertEquals(2, result.media?.succeeded)
            assertEquals(listOf("会议"), calendarSink.inserted.map { it.title })
            assertEquals(setOf("a.jpg", "b.mp4"), mediaSink.written.keys)
            assertEquals("photo-甲".toByteArray().toList(), mediaSink.written.getValue("a.jpg").toList())
            assertTrue(progress.isNotEmpty())

            // 再写一次：全部按已存在跳过，不产生重复文件与重复事件。
            val again = gateway.restoreAdditional(preview.payload, id, null, { _, _ -> }, { false })
            assertEquals(1, again.calendar?.skipped)
            assertEquals(2, again.media?.skipped)
            assertEquals(1, calendarSink.inserted.size)
            assertEquals(2, mediaSink.written.size)
        }
    }

    @Test
    fun restoreAdditionalWithoutSinksReportsUnsupported() = withSpool { dir ->
        runBlocking {
            val gateway = gateway(dir, calendarSink = null, mediaSink = null)
            val payload = BackupPayload(
                calendarEvents = listOf(CalendarEventRecord(title = "会议", startMillis = 10L, endMillis = 20L)),
                media = listOf(MediaRecord(path = "media/0_a.jpg", displayName = "a.jpg", sizeBytes = 1L)),
            )
            val result = gateway.restoreAdditional(payload, "id", null, { _, _ -> }, { false })
            assertEquals(listOf("当前环境不支持写回日历事件"), result.calendar?.failures)
            assertEquals(listOf("当前环境不支持写回照片 / 视频"), result.media?.failures)
            assertTrue(result.failed > 0)
        }
    }

    @Test
    fun restoreAdditionalRequiresWritePermissions() = withSpool { dir ->
        runBlocking {
            // Android 9：日历缺 WRITE_CALENDAR，照片 / 视频缺 WRITE_EXTERNAL_STORAGE。
            val permissions = FakePermissions(
                setOf(BackupPermissions.READ_CALENDAR, BackupPermissions.READ_EXTERNAL_STORAGE),
            )
            val gateway = gateway(dir, permissions = permissions, device = FakeDevice(sdk = 28))
            val payload = BackupPayload(
                calendarEvents = listOf(CalendarEventRecord(title = "会议", startMillis = 10L, endMillis = 20L)),
                media = listOf(MediaRecord(path = "media/0_a.jpg", displayName = "a.jpg", sizeBytes = 1L)),
            )
            val result = gateway.restoreAdditional(payload, "id", null, { _, _ -> }, { false })
            assertEquals(listOf("缺少日历读写权限"), result.calendar?.failures)
            assertEquals(listOf("缺少照片 / 视频所需权限"), result.media?.failures)
            assertEquals(1, result.calendar?.failed)
            assertEquals(1, result.media?.failed)
        }
    }

    @Test
    fun restoreAdditionalWithEmptyPayloadIsNoop() = withSpool { dir ->
        runBlocking {
            val result = gateway(dir).restoreAdditional(BackupPayload(), "id", null, { _, _ -> }, { false })
            assertNull(result.calendar)
            assertNull(result.media)
            assertFalse(result.hasAny)
        }
    }

    @Test
    fun cancelInCalendarStopsBeforeMedia() = withSpool { dir ->
        runBlocking {
            val mediaSink = FakeMediaSink()
            val gateway = gateway(dir, mediaSink = mediaSink)
            val payload = BackupPayload(
                calendarEvents = listOf(CalendarEventRecord(title = "会议", startMillis = 10L, endMillis = 20L)),
                media = listOf(MediaRecord(path = "media/0_a.jpg", displayName = "a.jpg", sizeBytes = 1L)),
            )
            val result = gateway.restoreAdditional(payload, "id", null, { _, _ -> }, { true })
            assertTrue(result.cancelled)
            assertNull(result.media)
            assertTrue(mediaSink.written.isEmpty())
        }
    }

    @Test
    fun restoreMediaWithoutBackupIdOrFileFails() = withSpool { dir ->
        runBlocking {
            val gateway = gateway(dir)
            val payload = BackupPayload(media = listOf(MediaRecord(path = "media/0_a.jpg", displayName = "a.jpg", sizeBytes = 1L)))
            val blank = gateway.restoreAdditional(payload, "", null, { _, _ -> }, { false })
            assertEquals(listOf("缺少备份文件位置，无法读取照片 / 视频内容"), blank.media?.failures)
            val missing = gateway.restoreAdditional(payload, "content://missing", null, { _, _ -> }, { false })
            assertTrue(missing.media?.failures?.single()?.contains("无法读取备份文件") == true)
        }
    }

    @Test
    fun restoreEncryptedMediaWithoutPasswordAsksForPassword() = withSpool { dir ->
        runBlocking {
            val store = MemoryFileStore()
            val gateway = gateway(dir, store = store)
            val password = "correct horse battery"
            val exported = exportMedia(gateway, password = password)
            assertTrue(exported is ExportResult.Success, exported.toString())
            val id = store.files.keys.single()
            val preview = (gateway.inspect(id, password) as InspectResult.Success).preview
            val result = gateway.restoreAdditional(preview.payload, id, null, { _, _ -> }, { false })
            assertEquals(listOf(BackupCrypto.MESSAGE_WRONG_PASSWORD), result.media?.failures)
            val unlocked = gateway.restoreAdditional(preview.payload, id, password, { _, _ -> }, { false })
            assertEquals(2, unlocked.media?.succeeded)
        }
    }

    @Test
    fun calendarSecurityExceptionIsMappedToPermissionMessage() = withSpool { dir ->
        runBlocking {
            val event = CalendarEventRecord(title = "会议", startMillis = 10L, endMillis = 20L, calendarName = "个人")
            val sink = FakeCalendarSink(securityOn = setOf(CalendarDedupe.key(event)))
            val gateway = gateway(dir, calendarSink = sink)
            val result = gateway.restoreAdditional(BackupPayload(calendarEvents = listOf(event)), "id", null, { _, _ -> }, { false })
            assertEquals(listOf("缺少日历读写权限"), result.calendar?.failures)
        }
    }

    @Test
    fun mediaRestorePermissionFollowsSdkSplit() = withSpool { dir ->
        runBlocking {
            val legacy = FakePermissions(
                setOf(BackupPermissions.READ_EXTERNAL_STORAGE, BackupPermissions.WRITE_EXTERNAL_STORAGE),
            )
            val legacyGateway = gateway(dir, permissions = legacy, device = FakeDevice(sdk = 28))
            assertEquals(28, legacyGateway.deviceSdkInt())
            assertTrue(legacyGateway.isRestorePermissionGranted(DataType.MEDIA))
            assertFalse(legacyGateway.isPermissionGranted(DataType.CALENDAR))

            val modernGateway = gateway(dir, permissions = legacy, device = FakeDevice(sdk = 33))
            assertFalse(modernGateway.isRestorePermissionGranted(DataType.MEDIA))
            val modern = FakePermissions(setOf(BackupPermissions.READ_MEDIA_IMAGES, BackupPermissions.READ_MEDIA_VIDEO))
            val grantedGateway = gateway(dir, permissions = modern, device = FakeDevice(sdk = 33))
            assertTrue(grantedGateway.isRestorePermissionGranted(DataType.MEDIA))
            assertTrue(grantedGateway.isPermissionGranted(DataType.MEDIA))
        }
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            sb.append("0123456789abcdef"[v ushr 4]).append("0123456789abcdef"[v and 0x0F])
        }
        return sb.toString()
    }
}

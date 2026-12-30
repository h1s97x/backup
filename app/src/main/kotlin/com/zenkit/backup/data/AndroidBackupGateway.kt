package com.zenkit.backup.data

import com.zenkit.backup.domain.BackupArchiveBuildRequest
import com.zenkit.backup.domain.BackupCrypto
import com.zenkit.backup.domain.BackupFiles
import com.zenkit.backup.domain.BackupFormat
import com.zenkit.backup.domain.BackupGateway
import com.zenkit.backup.domain.BackupPayload
import com.zenkit.backup.domain.BackupPermissions
import com.zenkit.backup.domain.BackupSelection
import com.zenkit.backup.domain.CalendarEventRecord
import com.zenkit.backup.domain.CallLogRecord
import com.zenkit.backup.domain.ContactRecord
import com.zenkit.backup.domain.DataType
import com.zenkit.backup.domain.ExportInfo
import com.zenkit.backup.domain.ExportResult
import com.zenkit.backup.domain.ExportStage
import com.zenkit.backup.domain.HistoryEntry
import com.zenkit.backup.domain.InspectOutcome
import com.zenkit.backup.domain.InspectResult
import com.zenkit.backup.domain.RestoreOptions
import com.zenkit.backup.domain.RestoreSummary
import com.zenkit.backup.domain.SmsRecord
import com.zenkit.backup.domain.WrittenArchive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

class AndroidBackupGateway(
    private val appVersion: String,
    private val permissionChecker: PermissionChecker,
    private val source: DeviceDataSource,
    private val fileStore: BackupFileStore,
    private val contactRestorer: ContactRestorer,
    private val now: () -> Long = System::currentTimeMillis,
    private val spoolDir: File = File(System.getProperty("java.io.tmpdir") ?: "."),
) : BackupGateway {

    override fun isPermissionGranted(type: DataType): Boolean =
        BackupPermissions.forType(type).all(permissionChecker::isGranted)

    override suspend fun export(
        selection: BackupSelection,
        password: String?,
        onProgress: (ExportStage) -> Unit,
    ): ExportResult = withContext(Dispatchers.IO) {
        try {
            if (!selection.hasAny) {
                return@withContext ExportResult.Failure("请至少选择一项要备份的数据")
            }
            if (password != null) {
                val error = BackupCrypto.validatePassword(password)
                if (error != null) return@withContext ExportResult.Failure(error)
            }
            for (type in DataType.entries) {
                if (selection.isSelected(type) && !isPermissionGranted(type)) {
                    return@withContext ExportResult.Failure("缺少「${permissionLabel(type)}」所需权限，请先在权限引导中完成授权")
                }
            }
            val contacts: List<ContactRecord>
            if (selection.isSelected(DataType.CONTACTS)) {
                onProgress(ExportStage.READING_CONTACTS)
                contacts = source.readContacts()
            } else {
                contacts = emptyList()
            }
            val sms: List<SmsRecord>
            if (selection.isSelected(DataType.SMS)) {
                onProgress(ExportStage.READING_SMS)
                sms = source.readSms()
            } else {
                sms = emptyList()
            }
            val callLogs: List<CallLogRecord>
            if (selection.isSelected(DataType.CALL_LOGS)) {
                onProgress(ExportStage.READING_CALL_LOGS)
                callLogs = source.readCallLogs()
            } else {
                callLogs = emptyList()
            }
            val events: List<CalendarEventRecord>
            if (selection.isSelected(DataType.CALENDAR)) {
                onProgress(ExportStage.READING_CALENDAR)
                events = source.readCalendarEvents()
            } else {
                events = emptyList()
            }
            onProgress(ExportStage.PACKING)
            val createdAt = now()
            val payload = BackupPayload(contacts = contacts, sms = sms, callLogs = callLogs, calendarEvents = events)
            val request = BackupArchiveBuildRequest(
                payload = payload,
                selection = selection,
                appVersion = appVersion,
                createdAt = createdAt,
                device = source.deviceInfo(),
            )
            onProgress(ExportStage.SAVING)
            val fileName = BackupFiles.generateFileName(createdAt)
            var written: WrittenArchive? = null
            fileStore.writeBackup(fileName) { out ->
                written = BackupFormat.writeArchive(request, out, spoolDir, password)
            }
            val archive = written ?: throw IOException("备份写入未完成")
            ExportResult.Success(
                ExportInfo(
                    fileName = fileName,
                    sizeBytes = archive.sizeBytes,
                    checksum = archive.checksum,
                    counts = archive.manifest.counts,
                    createdAt = createdAt,
                    location = fileStore.locationLabel,
                    encrypted = password != null,
                ),
            )
        } catch (_: SecurityException) {
            ExportResult.Failure("读取数据时权限被拒绝，请重新完成授权后再试")
        } catch (e: Exception) {
            ExportResult.Failure("备份失败：${e.message ?: "未知错误"}")
        }
    }

    override suspend fun listHistory(): List<HistoryEntry> = withContext(Dispatchers.IO) {
        val metas = try {
            fileStore.listBackups()
        } catch (_: Exception) {
            emptyList()
        }
        metas.map { meta ->
            val manifest = try {
                fileStore.readManifestBytes(meta.id)?.let { BackupFormat.parseManifest(it) }
            } catch (_: Exception) {
                null
            }
            val createdAt = manifest?.createdAt ?: meta.dateAddedMillis
            HistoryEntry(
                id = meta.id,
                fileName = meta.fileName,
                createdAt = createdAt,
                sizeBytes = meta.sizeBytes,
                counts = manifest?.counts,
                checksum = manifest?.payloadSha256,
            )
        }.sortedByDescending { it.createdAt }
    }

    override suspend fun inspect(id: String, password: String?): InspectResult = withContext(Dispatchers.IO) {
        try {
            val fileName = fileStore.resolveFileName(id)
            val opened = fileStore.openBackup(id) ?: throw FileNotFoundException("无法读取备份文件")
            val outcome = opened.stream.use { stream ->
                BackupFormat.inspect(stream, opened.sizeBytes, fileName, spoolDir, password)
            }
            when (outcome) {
                is InspectOutcome.Success -> InspectResult.Success(outcome.preview)
                is InspectOutcome.Failure -> InspectResult.Failure(outcome.message)
                InspectOutcome.NeedsPassword -> InspectResult.NeedsPassword
            }
        } catch (_: SecurityException) {
            InspectResult.Failure("没有读取该文件的权限，请重新选择备份文件")
        } catch (e: Exception) {
            InspectResult.Failure("无法读取备份文件：${e.message ?: "未知错误"}")
        }
    }

    override suspend fun restoreContacts(
        payload: BackupPayload,
        options: RestoreOptions,
        onProgress: (done: Int, total: Int) -> Unit,
        isCancelled: () -> Boolean,
    ): RestoreSummary = withContext(Dispatchers.IO) {
        if (payload.contacts.isEmpty()) return@withContext RestoreSummary(0, 0, 0)
        if (!isPermissionGranted(DataType.CONTACTS)) {
            return@withContext RestoreSummary(payload.contacts.size, 0, payload.contacts.size, listOf("缺少通讯录读写权限"))
        }
        try {
            contactRestorer.restore(payload.contacts, options, onProgress, isCancelled)
        } catch (_: SecurityException) {
            RestoreSummary(payload.contacts.size, 0, payload.contacts.size, listOf("缺少通讯录读写权限"))
        } catch (e: Exception) {
            RestoreSummary(payload.contacts.size, 0, payload.contacts.size, listOf("恢复失败：${e.message ?: "未知错误"}"))
        }
    }

    override suspend fun deleteBackup(id: String): Boolean = withContext(Dispatchers.IO) {
        try {
            fileStore.deleteBackup(id)
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun renameBackup(id: String, newFileName: String): Boolean = withContext(Dispatchers.IO) {
        val normalized = BackupFiles.normalizeBackupFileName(newFileName) ?: return@withContext false
        try {
            fileStore.renameBackup(id, normalized)
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun copyToUri(id: String, targetUri: String): Boolean = withContext(Dispatchers.IO) {
        if (id.isBlank() || targetUri.isBlank()) return@withContext false
        try {
            fileStore.copyToUri(id, targetUri)
        } catch (_: Exception) {
            false
        }
    }

    private fun permissionLabel(type: DataType): String = when (type) {
        DataType.CONTACTS -> "通讯录"
        DataType.SMS -> "短信"
        DataType.CALL_LOGS -> "通话记录"
        DataType.CALENDAR -> "日历事件"
    }
}

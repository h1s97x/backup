package com.zenkit.backup.data

import com.zenkit.backup.domain.AdditionalRestoreResult
import com.zenkit.backup.domain.BackupArchiveBuildRequest
import com.zenkit.backup.domain.BackupCrypto
import com.zenkit.backup.domain.BackupFiles
import com.zenkit.backup.domain.BackupFormat
import com.zenkit.backup.domain.BackupGateway
import com.zenkit.backup.domain.BackupPayload
import com.zenkit.backup.domain.BackupPermissions
import com.zenkit.backup.domain.BackupSelection
import com.zenkit.backup.domain.BackupTask
import com.zenkit.backup.domain.CalendarEventRecord
import com.zenkit.backup.domain.CalendarRestore
import com.zenkit.backup.domain.CalendarRestoreSink
import com.zenkit.backup.domain.CallLogRecord
import com.zenkit.backup.domain.ContactRecord
import com.zenkit.backup.domain.DataType
import com.zenkit.backup.domain.ExportCheckpoint
import com.zenkit.backup.domain.ExportCheckpointStore
import com.zenkit.backup.domain.ExportInfo
import com.zenkit.backup.domain.ExportResult
import com.zenkit.backup.domain.ExportResume
import com.zenkit.backup.domain.ExportStage
import com.zenkit.backup.domain.ExportStageEntry
import com.zenkit.backup.domain.HistoryEntry
import com.zenkit.backup.domain.InspectOutcome
import com.zenkit.backup.domain.InspectResult
import com.zenkit.backup.domain.MediaAssetSource
import com.zenkit.backup.domain.MediaBackup
import com.zenkit.backup.domain.MediaIndexOutcome
import com.zenkit.backup.domain.MediaRecord
import com.zenkit.backup.domain.MediaRestoreSink
import com.zenkit.backup.domain.MediaStreamOutcome
import com.zenkit.backup.domain.PreparedEntry
import com.zenkit.backup.domain.RestoreJournal
import com.zenkit.backup.domain.RestoreOptions
import com.zenkit.backup.domain.RestorePlan
import com.zenkit.backup.domain.RestoreRollbackPlanner
import com.zenkit.backup.domain.RestoreSummary
import com.zenkit.backup.domain.RestoreTaskRequest
import com.zenkit.backup.domain.RestoreTaskResult
import com.zenkit.backup.domain.RestoreTaskState
import com.zenkit.backup.domain.RestoreTaskStore
import com.zenkit.backup.domain.RestoreUndoLog
import com.zenkit.backup.domain.RollbackSummary
import com.zenkit.backup.domain.SmsRecord
import com.zenkit.backup.domain.TaskStageStatus
import com.zenkit.backup.domain.TaskStatus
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
    private val checkpointStore: ExportCheckpointStore? = null,
    private val restoreTaskStore: RestoreTaskStore? = null,
    /** 照片 / 视频二进制来源；为 null 时不支持备份照片 / 视频。 */
    private val mediaSource: MediaAssetSource? = null,
    /** 日历事件写回目标；为 null 时不支持恢复日历事件。 */
    private val calendarSink: CalendarRestoreSink? = null,
    /** 照片 / 视频写回目标；为 null 时不支持恢复照片 / 视频。 */
    private val mediaRestoreSink: MediaRestoreSink? = null,
) : BackupGateway {

    /** 本机 API 级别只取一次：媒体权限按版本区分，避免每次判权都查询设备信息。 */
    private val sdkInt: Int by lazy { runCatching { source.deviceInfo().sdkInt }.getOrDefault(0) }

    override fun deviceSdkInt(): Int = sdkInt

    override fun isPermissionGranted(type: DataType): Boolean =
        BackupPermissions.forType(type, sdkInt).all(permissionChecker::isGranted)

    override fun isRestorePermissionGranted(type: DataType): Boolean =
        BackupPermissions.forRestore(type, sdkInt).all(permissionChecker::isGranted)

    override suspend fun export(
        selection: BackupSelection,
        password: String?,
        onProgress: (ExportStage) -> Unit,
    ): ExportResult = withContext(Dispatchers.IO) {
        runExport(
            selection = selection,
            password = password,
            onProgress = onProgress,
            onTaskUpdate = {},
            isCancelled = { false },
            resume = false,
        )
    }

    override suspend fun exportTask(
        selection: BackupSelection,
        password: String?,
        onProgress: (ExportStage) -> Unit,
        onTaskUpdate: (BackupTask) -> Unit,
        isCancelled: () -> Boolean,
    ): ExportResult = withContext(Dispatchers.IO) {
        runExport(
            selection = selection,
            password = password,
            onProgress = onProgress,
            onTaskUpdate = onTaskUpdate,
            isCancelled = isCancelled,
            resume = true,
        )
    }

    override suspend fun pendingExportTask(): ExportCheckpoint? = withContext(Dispatchers.IO) {
        val store = checkpointStore ?: return@withContext null
        try {
            store.load()?.takeIf { it.entries.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun discardExportTask(): Boolean = withContext(Dispatchers.IO) {
        val store = checkpointStore ?: return@withContext false
        try {
            store.clear()
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * 导出主流程。[resume] 为 true 时启用检查点：
     * 已校验通过的条目直接复用（不重新读取设备数据），每完成一类数据就把条目数、大小与
     * SHA-256 写入检查点；取消或失败时保留检查点与暂存文件，下次导出时续传。
     */
    private fun runExport(
        selection: BackupSelection,
        password: String?,
        onProgress: (ExportStage) -> Unit,
        onTaskUpdate: (BackupTask) -> Unit,
        isCancelled: () -> Boolean,
        resume: Boolean,
    ): ExportResult {
        if (!selection.hasAny) {
            return ExportResult.Failure("请至少选择一项要备份的数据")
        }
        if (password != null) {
            val error = BackupCrypto.validatePassword(password)
            if (error != null) return ExportResult.Failure(error)
        }
        if (selection.media && mediaSource == null) {
            return ExportResult.Failure("当前环境不支持备份照片 / 视频")
        }
        for (type in DataType.entries) {
            if (selection.isSelected(type) && !isPermissionGranted(type)) {
                return ExportResult.Failure("缺少「${permissionLabel(type)}」所需权限，请先在权限引导中完成授权")
            }
        }
        val store = if (resume) checkpointStore else null
        val startedAt = now()
        val loaded = store?.let { runCatching { it.load() }.getOrNull() }
        val existing = loaded?.takeIf { it.matches(selection) }
        if (store != null && existing == null) {
            // 勾选项已变化或检查点已失效：旧检查点与续传暂存文件不再可用，先清掉避免残留占用空间
            runCatching { store.clear() }
        }
        var checkpoint = existing ?: ExportCheckpoint(
            taskId = "export-$startedAt",
            selection = selection,
            createdAt = startedAt,
            updatedAt = startedAt,
        )
        var task = BackupTask.export(checkpoint.taskId, selection, checkpoint.createdAt)
            .copy(resumable = store != null)
        val reusable = if (store != null) {
            ExportResume.reusable(existing, selection) { entry -> store.verify(entry) }
        } else {
            emptyMap()
        }
        if (reusable.isNotEmpty()) {
            task = task.copy(
                stages = task.stages.map { stage ->
                    val entry = reusable[DataType.fromKey(stage.key)] ?: return@map stage
                    stage.copy(
                        status = TaskStageStatus.REUSED,
                        count = entry.count,
                        bytes = entry.bytes,
                        detail = "已校验并复用",
                    )
                },
            )
            onTaskUpdate(task.withStatus(TaskStatus.RUNNING, "正在续传：${reusable.size} 项已校验通过并复用"))
        } else {
            onTaskUpdate(task.withStatus(TaskStatus.RUNNING, "正在读取数据"))
        }
        val prepared = LinkedHashMap<DataType, PreparedEntry>()
        var contacts: List<ContactRecord> = emptyList()
        var sms: List<SmsRecord> = emptyList()
        var callLogs: List<CallLogRecord> = emptyList()
        var events: List<CalendarEventRecord> = emptyList()
        var media: List<MediaRecord> = emptyList()
        try {
            for (type in DataType.entries) {
                if (!selection.isSelected(type)) continue
                val reused = reusable[type]
                val reusedFile = if (reused != null && store != null) store.resolve(reused) else null
                if (reused != null && reusedFile != null && acceptReused(type, reusedFile, reused.count) { media = it }) {
                    prepared[type] = PreparedEntry(type, reusedFile, reused.bytes, reused.sha256, reused.count)
                    continue
                }
                if (isCancelled()) {
                    return cancelExport(store, checkpoint, task, onTaskUpdate)
                }
                onProgress(readingStage(type))
                task = task.withStage(type.key) { it.copy(status = TaskStageStatus.RUNNING) }
                onTaskUpdate(task)
                when (type) {
                    DataType.CONTACTS -> contacts = source.readContacts()
                    DataType.SMS -> sms = source.readSms()
                    DataType.CALL_LOGS -> callLogs = source.readCallLogs()
                    DataType.CALENDAR -> events = source.readCalendarEvents()
                    DataType.MEDIA -> {
                        val assetSource = mediaSource ?: throw IOException("当前环境不支持备份照片 / 视频")
                        val outcome = MediaBackup.buildIndex(
                            items = assetSource.list(),
                            open = assetSource::openItem,
                            onProgress = { done, total ->
                                // 照片 / 视频可能很多，按步长上报阶段内进度，避免逐条刷新任务。
                                if (done == total || done % MEDIA_PROGRESS_STEP == 0) {
                                    task = task.withStage(type.key) {
                                        it.copy(count = done, detail = "已读取 $done / $total")
                                    }
                                    onTaskUpdate(task)
                                }
                            },
                            isCancelled = isCancelled,
                        )
                        when (outcome) {
                            is MediaIndexOutcome.Success -> media = outcome.records
                            is MediaIndexOutcome.Cancelled -> return cancelExport(store, checkpoint, task, onTaskUpdate)
                            is MediaIndexOutcome.Failure -> return failExport(store, checkpoint, task, onTaskUpdate, outcome.message)
                        }
                    }
                }
                val payload = BackupPayload(contacts, sms, callLogs, events, media)
                var count = payload.count(type)
                var bytes = 0L
                if (store != null) {
                    val entry = BackupFormat.prepareEntry(
                        type = type,
                        payload = payload,
                        spoolDir = store.spoolDir(),
                        fileName = resumeFileName(checkpoint.createdAt, type),
                    )
                    prepared[type] = entry
                    count = entry.count
                    bytes = entry.sizeBytes
                    checkpoint = checkpoint.withEntry(
                        ExportStageEntry(type, entry.count, entry.sizeBytes, entry.sha256, entry.file.name),
                        now(),
                    )
                    store.save(checkpoint)
                }
                // 照片 / 视频阶段展示的是设备原始体积，而不是索引 JSON 的体积。
                if (type == DataType.MEDIA) bytes = media.sumOf { it.sizeBytes }
                task = task.withStage(type.key) {
                    it.copy(status = TaskStageStatus.DONE, count = count, bytes = bytes, detail = "")
                }
                onTaskUpdate(task)
            }
            if (isCancelled()) {
                return cancelExport(store, checkpoint, task, onTaskUpdate)
            }
            onProgress(ExportStage.PACKING)
            task = task.withStage(BackupTask.STAGE_PACKING) { it.copy(status = TaskStageStatus.RUNNING) }
            onTaskUpdate(task)
            val createdAt = now()
            val payload = BackupPayload(
                contacts = contacts,
                sms = sms,
                callLogs = callLogs,
                calendarEvents = events,
                media = media,
            )
            val request = BackupArchiveBuildRequest(
                payload = payload,
                selection = selection,
                appVersion = appVersion,
                createdAt = createdAt,
                device = source.deviceInfo(),
                mediaSource = mediaSource,
            )
            onProgress(ExportStage.SAVING)
            task = task.withStage(BackupTask.STAGE_SAVING) { it.copy(status = TaskStageStatus.RUNNING) }
            onTaskUpdate(task)
            val fileName = BackupFiles.generateFileName(createdAt)
            var written: WrittenArchive? = null
            fileStore.writeBackup(fileName) { out ->
                written = BackupFormat.writeArchive(
                    request = request,
                    output = out,
                    spoolDir = store?.spoolDir() ?: spoolDir,
                    password = password,
                    prepared = prepared,
                )
            }
            val archive = written ?: throw IOException("备份写入未完成")
            store?.clear()
            task = task
                .withStage(BackupTask.STAGE_PACKING) { it.copy(status = TaskStageStatus.DONE) }
                .withStage(BackupTask.STAGE_SAVING) {
                    it.copy(status = TaskStageStatus.DONE, bytes = archive.sizeBytes)
                }
            onTaskUpdate(task.withStatus(TaskStatus.COMPLETED, "备份完成", now()))
            return ExportResult.Success(
                ExportInfo(
                    fileName = fileName,
                    sizeBytes = archive.sizeBytes,
                    checksum = archive.checksum,
                    counts = archive.manifest.counts,
                    createdAt = createdAt,
                    location = fileStore.locationLabel,
                    encrypted = password != null,
                    files = archive.manifest.files,
                ),
            )
        } catch (_: SecurityException) {
            return failExport(store, checkpoint, task, onTaskUpdate, "读取数据时权限被拒绝，请重新完成授权后再试")
        } catch (e: Exception) {
            return failExport(store, checkpoint, task, onTaskUpdate, "备份失败：${e.message ?: "未知错误"}")
        }
    }

    private fun cancelExport(
        store: ExportCheckpointStore?,
        checkpoint: ExportCheckpoint,
        task: BackupTask,
        onTaskUpdate: (BackupTask) -> Unit,
    ): ExportResult {
        val message = "备份已取消，已完成的条目可在下次备份时校验复用"
        if (store != null) {
            runCatching { store.save(checkpoint.withStatus(TaskStatus.CANCELLED, now())) }
        }
        onTaskUpdate(task.withStatus(TaskStatus.CANCELLED, message, now()))
        return ExportResult.Cancelled(message)
    }

    private fun failExport(
        store: ExportCheckpointStore?,
        checkpoint: ExportCheckpoint,
        task: BackupTask,
        onTaskUpdate: (BackupTask) -> Unit,
        message: String,
    ): ExportResult {
        if (store != null) {
            runCatching { store.save(checkpoint.withStatus(TaskStatus.FAILED, now())) }
        }
        onTaskUpdate(task.withStatus(TaskStatus.FAILED, message, now()))
        return ExportResult.Failure(message)
    }

    private fun readingStage(type: DataType): ExportStage = when (type) {
        DataType.CONTACTS -> ExportStage.READING_CONTACTS
        DataType.SMS -> ExportStage.READING_SMS
        DataType.CALL_LOGS -> ExportStage.READING_CALL_LOGS
        DataType.CALENDAR -> ExportStage.READING_CALENDAR
        DataType.MEDIA -> ExportStage.READING_MEDIA
    }

    /** 续传暂存文件名：与检查点的创建时间绑定，保证同一次任务重跑时落到同一个文件。 */
    private fun resumeFileName(createdAt: Long, type: DataType): String = "resume-$createdAt-${type.key}.tmp"

    /**
     * 复用续传条目前的额外校验：照片 / 视频暂存的是索引 JSON，必须能解出与记录条数一致的索引，
     * 否则放弃复用、重新读取设备；设备内容是否变化由打包阶段的大小与 SHA-256 复核兜底。
     */
    private fun acceptReused(type: DataType, file: File, count: Int, onMedia: (List<MediaRecord>) -> Unit): Boolean {
        if (type != DataType.MEDIA) return true
        val decoded = runCatching { BackupFormat.decodeMediaIndex(file.readBytes()) }.getOrDefault(emptyList())
        onMedia(decoded)
        return decoded.size == count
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

    override suspend fun planRestore(
        payload: BackupPayload,
        options: RestoreOptions,
    ): RestorePlan = withContext(Dispatchers.IO) {
        if (payload.contacts.isEmpty()) return@withContext RestorePlan()
        if (!isPermissionGranted(DataType.CONTACTS)) {
            return@withContext RestorePlan.unavailable(payload.contacts.size, "缺少通讯录读写权限，无法预演")
        }
        try {
            contactRestorer.plan(payload.contacts, options)
        } catch (_: SecurityException) {
            RestorePlan.unavailable(payload.contacts.size, "读取本机联系人时权限被拒绝")
        } catch (e: Exception) {
            RestorePlan.unavailable(payload.contacts.size, "读取本机联系人失败：${e.message ?: "未知错误"}")
        }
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
    ): RestoreTaskResult = withContext(Dispatchers.IO) {
        val total = payload.contacts.size
        if (total == 0) {
            return@withContext RestoreTaskResult(RestoreSummary(0, 0, 0), RestoreJournal.fresh(0), RestoreUndoLog())
        }
        if (!isPermissionGranted(DataType.CONTACTS)) {
            return@withContext RestoreTaskResult(
                summary = RestoreSummary(total, 0, total, listOf("缺少通讯录读写权限")),
                journal = RestoreJournal.fresh(total),
                undoLog = RestoreUndoLog(),
            )
        }
        val store = if (backupId.isNotBlank()) restoreTaskStore else null
        val persisted = store?.let { runCatching { it.load() }.getOrNull() }?.takeIf {
            it.backupId == backupId && it.journal.total == total && it.strategy == options.strategy
        }
        val journal = persisted?.journal ?: RestoreJournal.fresh(total)
        val undo = persisted?.undoLog ?: RestoreUndoLog()
        val startedAt = now()
        var task = BackupTask.restore("restore-$startedAt", total, startedAt).copy(resumable = store != null)
        onTaskUpdate(task.withStatus(TaskStatus.RUNNING, "正在恢复联系人"))
        val result = try {
            contactRestorer.restoreTask(
                RestoreTaskRequest(
                    contacts = payload.contacts,
                    options = options,
                    journal = journal,
                    undoLog = undo,
                    retryFailedOnly = retryFailedOnly,
                    onProgress = onProgress,
                    onCheckpoint = { currentJournal, currentUndo ->
                        store?.save(
                            RestoreTaskState(
                                backupId = backupId,
                                fileName = fileName,
                                strategy = options.strategy,
                                journal = currentJournal,
                                undoLog = currentUndo,
                                updatedAt = now(),
                            ),
                        )
                    },
                    isCancelled = isCancelled,
                ),
            )
        } catch (_: SecurityException) {
            RestoreTaskResult(RestoreSummary(total, 0, total, listOf("缺少通讯录读写权限")), journal, undo)
        } catch (e: Exception) {
            RestoreTaskResult(
                RestoreSummary(total, 0, total, listOf("恢复失败：${e.message ?: "未知错误"}")),
                journal,
                undo,
            )
        }
        if (store != null) {
            runCatching {
                store.save(
                    RestoreTaskState(backupId, fileName, options.strategy, result.journal, result.undoLog, now()),
                )
            }
        }
        val pending = result.journal.pendingIndices.size
        val status = when {
            result.summary.cancelled -> TaskStatus.CANCELLED
            pending > 0 -> TaskStatus.PAUSED
            else -> TaskStatus.COMPLETED
        }
        val message = when (status) {
            TaskStatus.CANCELLED -> "已取消，剩余 $pending 项可在下次继续恢复"
            TaskStatus.PAUSED -> "已暂停，剩余 $pending 项待处理"
            else -> if (result.journal.failedCount > 0) {
                "恢复完成，${result.journal.failedCount} 项失败可单独重试"
            } else {
                "恢复完成"
            }
        }
        val stageStatus = when (status) {
            TaskStatus.CANCELLED -> TaskStageStatus.CANCELLED
            TaskStatus.PAUSED -> TaskStageStatus.PENDING
            else -> TaskStageStatus.DONE
        }
        task = task.withStage(BackupTask.STAGE_RESTORE_CONTACTS) {
            it.copy(status = stageStatus, count = result.journal.processedCount, detail = message)
        }
        onTaskUpdate(task.withStatus(status, message, now()))
        result
    }

    override suspend fun pendingRestoreTask(): RestoreTaskState? = withContext(Dispatchers.IO) {
        val store = restoreTaskStore ?: return@withContext null
        try {
            store.load()
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun rollbackRestore(isCancelled: () -> Boolean): RollbackSummary = withContext(Dispatchers.IO) {
        val store = restoreTaskStore
            ?: return@withContext RollbackSummary(supported = false, message = "当前环境不支持回滚")
        val state = try {
            store.load()
        } catch (_: Exception) {
            null
        } ?: return@withContext RollbackSummary(message = "没有可回滚的恢复记录")
        if (state.undoLog.isEmpty) return@withContext RollbackSummary(message = "没有可回滚的恢复记录")
        val ops = RestoreRollbackPlanner.plan(state.undoLog)
        val summary = try {
            contactRestorer.rollback(ops, isCancelled)
        } catch (_: SecurityException) {
            RollbackSummary(failed = ops.size, failures = listOf("回滚时权限被拒绝"), message = "回滚失败")
        } catch (e: Exception) {
            RollbackSummary(
                failed = ops.size,
                failures = listOf("回滚失败：${e.message ?: "未知错误"}"),
                message = "回滚失败",
            )
        }
        // 全部撤销成功才清除记录；存在失败项时保留日志，便于用户再次回滚。
        if (summary.succeeded) {
            runCatching { store.clear() }
        }
        summary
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

    override suspend fun restoreAdditional(
        payload: BackupPayload,
        backupId: String,
        password: String?,
        onProgress: (done: Int, total: Int) -> Unit,
        isCancelled: () -> Boolean,
    ): AdditionalRestoreResult = withContext(Dispatchers.IO) {
        val calendar = restoreCalendar(payload.calendarEvents, onProgress, isCancelled)
        // 日历写回被取消时不再继续写照片 / 视频，保持「取消即停」的语义。
        if (calendar?.cancelled == true) return@withContext AdditionalRestoreResult(calendar = calendar)
        val media = restoreMedia(payload.media, backupId, password, onProgress, isCancelled)
        AdditionalRestoreResult(calendar = calendar, media = media)
    }

    private fun restoreCalendar(
        events: List<CalendarEventRecord>,
        onProgress: (done: Int, total: Int) -> Unit,
        isCancelled: () -> Boolean,
    ): RestoreSummary? {
        if (events.isEmpty()) return null
        val total = events.size
        val sink = calendarSink
            ?: return RestoreSummary(total, 0, total, listOf("当前环境不支持写回日历事件"))
        if (!isRestorePermissionGranted(DataType.CALENDAR)) {
            return RestoreSummary(total, 0, total, listOf("缺少日历读写权限"))
        }
        return try {
            CalendarRestore.restore(events, sink, onProgress, isCancelled)
        } catch (_: SecurityException) {
            RestoreSummary(total, 0, total, listOf("缺少日历读写权限"))
        } catch (e: Exception) {
            RestoreSummary(total, 0, total, listOf("恢复日历事件失败：${e.message ?: "未知错误"}"))
        }
    }

    private fun restoreMedia(
        records: List<MediaRecord>,
        backupId: String,
        password: String?,
        onProgress: (done: Int, total: Int) -> Unit,
        isCancelled: () -> Boolean,
    ): RestoreSummary? {
        if (records.isEmpty()) return null
        val total = records.size
        val sink = mediaRestoreSink
            ?: return RestoreSummary(total, 0, total, listOf("当前环境不支持写回照片 / 视频"))
        if (!isRestorePermissionGranted(DataType.MEDIA)) {
            return RestoreSummary(total, 0, total, listOf("缺少照片 / 视频所需权限"))
        }
        if (backupId.isBlank()) {
            return RestoreSummary(total, 0, total, listOf("缺少备份文件位置，无法读取照片 / 视频内容"))
        }
        val opened = try {
            fileStore.openBackup(backupId)
        } catch (_: SecurityException) {
            return RestoreSummary(total, 0, total, listOf("没有读取该备份文件的权限"))
        } catch (e: Exception) {
            return RestoreSummary(total, 0, total, listOf("无法读取备份文件：${e.message ?: "未知错误"}"))
        } ?: return RestoreSummary(total, 0, total, listOf("备份文件已不存在，无法恢复照片 / 视频"))
        return opened.stream.use { stream ->
            val outcome = BackupFormat.streamMediaAssets(
                stream = stream,
                sizeBytes = opened.sizeBytes,
                password = password,
                expected = records,
                sink = sink,
                onProgress = onProgress,
                isCancelled = isCancelled,
            )
            when (outcome) {
                is MediaStreamOutcome.Done -> outcome.summary
                is MediaStreamOutcome.Failure -> RestoreSummary(total, 0, total, listOf(outcome.message))
                MediaStreamOutcome.NeedsPassword -> RestoreSummary(total, 0, total, listOf(BackupCrypto.MESSAGE_WRONG_PASSWORD))
            }
        }
    }

    private fun permissionLabel(type: DataType): String = when (type) {
        DataType.CONTACTS -> "通讯录"
        DataType.SMS -> "短信"
        DataType.CALL_LOGS -> "通话记录"
        DataType.CALENDAR -> "日历事件"
        DataType.MEDIA -> "照片 / 视频"
    }

    private companion object {
        /** 照片 / 视频读取阶段的任务刷新步长（条），避免逐条刷新界面。 */
        const val MEDIA_PROGRESS_STEP = 32
    }
}

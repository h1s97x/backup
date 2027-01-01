package com.zenkit.backup.domain

interface BackupGateway {
    fun isPermissionGranted(type: DataType): Boolean

    /** 本机系统 API 级别（用于按版本区分媒体权限）；未知时返回 0。 */
    fun deviceSdkInt(): Int = 0

    /** 写回系统所需的权限是否齐备（日历需 WRITE_CALENDAR，旧系统照片 / 视频需 WRITE_EXTERNAL_STORAGE）。 */
    fun isRestorePermissionGranted(type: DataType): Boolean = isPermissionGranted(type)

    /** 导出所选类别；[password] 非空时对归档整体加密。 */
    suspend fun export(
        selection: BackupSelection,
        password: String? = null,
        onProgress: (ExportStage) -> Unit,
    ): ExportResult

    suspend fun listHistory(): List<HistoryEntry>

    /** 读取并校验指定备份（历史条目 id 或系统文件选择器返回的 content:// URI）；加密备份需提供 [password]。 */
    suspend fun inspect(id: String, password: String? = null): InspectResult

    suspend fun restoreContacts(
        payload: BackupPayload,
        options: RestoreOptions = RestoreOptions(),
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false },
    ): RestoreSummary

    /** 删除历史中的备份文件；失败返回 false。 */
    suspend fun deleteBackup(id: String): Boolean

    /** 重命名历史中的备份文件（仅改文件名）；失败返回 false。 */
    suspend fun renameBackup(id: String, newFileName: String): Boolean

    /** 把指定备份另存到系统文件选择器返回的目标 URI（SD 卡 / 下载目录等）；失败返回 false。 */
    suspend fun copyToUri(id: String, targetUri: String): Boolean

    /**
     * 任务化导出：可上报阶段与任务状态、支持取消，并在中断后通过导出检查点续传
     * （已校验通过的条目直接复用，不再重新读取设备数据）。默认实现退化为一次性导出。
     */
    suspend fun exportTask(
        selection: BackupSelection,
        password: String? = null,
        onProgress: (ExportStage) -> Unit = {},
        onTaskUpdate: (BackupTask) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): ExportResult = export(selection, password, onProgress)

    /** 尚未完成、可续传的导出检查点（含已完成条目）；没有则返回 null。 */
    suspend fun pendingExportTask(): ExportCheckpoint? = null

    /** 丢弃导出检查点与续传暂存文件；当前环境不支持或没有检查点时返回 false。 */
    suspend fun discardExportTask(): Boolean = false

    /** 恢复预演：只读列出将新增 / 覆盖 / 跳过 / 冲突的条目与受影响应用，不写入任何数据。 */
    suspend fun planRestore(
        payload: BackupPayload,
        options: RestoreOptions = RestoreOptions(),
    ): RestorePlan = RestorePlan.unavailable(payload.contacts.size, "当前环境不支持恢复预演")

    /**
     * 任务化恢复：按预演计划执行，逐条记录结果并生成回滚日志；
     * [backupId] 非空时沿用同一次恢复的持久化状态（续跑或 [retryFailedOnly] 重试失败项）。
     */
    suspend fun restoreTask(
        payload: BackupPayload,
        options: RestoreOptions = RestoreOptions(),
        backupId: String = "",
        fileName: String = "",
        retryFailedOnly: Boolean = false,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        onTaskUpdate: (BackupTask) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): RestoreTaskResult = RestoreTaskResult(
        summary = restoreContacts(payload, options, onProgress, isCancelled),
        journal = RestoreJournal.fresh(payload.contacts.size),
        undoLog = RestoreUndoLog(),
    )

    /** 最近一次恢复任务的持久化状态（含逐条日志与回滚日志）；没有则返回 null。 */
    suspend fun pendingRestoreTask(): RestoreTaskState? = null

    /**
     * 写回联系人之外可恢复的数据：日历事件与照片 / 视频。
     * 逐条写入、按内容判重跳过，支持进度与取消；本版本不纳入联系人的预演 / 重试 / 回滚体系。
     * [backupId] 为已校验备份的 id（照片 / 视频需要重新打开归档流式读取），
     * [password] 为加密备份的解锁密码（只在内存中透传，不持久化）。
     */
    suspend fun restoreAdditional(
        payload: BackupPayload,
        backupId: String = "",
        password: String? = null,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false },
    ): AdditionalRestoreResult = AdditionalRestoreResult()

    /** 回滚最近一次恢复：撤销本应用在本次恢复中写入的内容。 */
    suspend fun rollbackRestore(isCancelled: () -> Boolean = { false }): RollbackSummary =
        RollbackSummary(supported = false, message = "当前环境不支持回滚")
}

interface SettingsStore {
    fun load(): BackupSettings

    fun save(settings: BackupSettings)
}

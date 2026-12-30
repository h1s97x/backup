package com.zenkit.backup.domain

interface BackupGateway {
    fun isPermissionGranted(type: DataType): Boolean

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
}

interface SettingsStore {
    fun load(): BackupSettings

    fun save(settings: BackupSettings)
}

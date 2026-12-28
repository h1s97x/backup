package com.zenkit.backup.domain

interface BackupGateway {
    fun isPermissionGranted(type: DataType): Boolean

    suspend fun export(selection: BackupSelection, onProgress: (ExportStage) -> Unit): ExportResult

    suspend fun listHistory(): List<HistoryEntry>

    /** 读取并校验指定备份（历史条目 id 或系统文件选择器返回的 content:// URI）。 */
    suspend fun inspect(id: String): InspectResult

    suspend fun restoreContacts(payload: BackupPayload): RestoreSummary
}

interface SettingsStore {
    fun load(): BackupSettings

    fun save(settings: BackupSettings)
}

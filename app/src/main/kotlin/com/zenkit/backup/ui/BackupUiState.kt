package com.zenkit.backup.ui

import com.zenkit.backup.domain.BackupCounts
import com.zenkit.backup.domain.BackupSelection
import com.zenkit.backup.domain.BackupSettings
import com.zenkit.backup.domain.DataType
import com.zenkit.backup.domain.ExportResult
import com.zenkit.backup.domain.ExportStage
import com.zenkit.backup.domain.HistoryEntry
import com.zenkit.backup.domain.ImportPreview
import com.zenkit.backup.domain.RestoreSummary
import com.zenkit.backup.domain.UiMessage

data class BackupUiState(
    val settings: BackupSettings = BackupSettings(),
    val selection: BackupSelection = BackupSelection(),
    val permissions: Map<DataType, Boolean> = DataType.entries.associateWith { false },
    val exporting: Boolean = false,
    val exportStage: ExportStage? = null,
    val exportResult: ExportResult? = null,
    val history: List<HistoryEntry> = emptyList(),
    val historyLoading: Boolean = false,
    val inspecting: Boolean = false,
    val importPreview: ImportPreview? = null,
    val importError: String? = null,
    val restoring: Boolean = false,
    val restoreSummary: RestoreSummary? = null,
    val message: UiMessage? = null,
) {
    val missingSelected: List<DataType>
        get() = DataType.entries.filter { selection.isSelected(it) && permissions[it] != true }

    val grantedCount: Int
        get() = DataType.entries.count { permissions[it] == true }

    val totalPermissions: Int
        get() = DataType.entries.size

    val contactsReady: Boolean
        get() = permissions[DataType.CONTACTS] == true
}

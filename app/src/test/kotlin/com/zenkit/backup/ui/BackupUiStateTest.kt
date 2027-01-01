package com.zenkit.backup.ui

import com.zenkit.backup.domain.BackupManifest
import com.zenkit.backup.domain.BackupPayload
import com.zenkit.backup.domain.BackupSelection
import com.zenkit.backup.domain.CalendarEventRecord
import com.zenkit.backup.domain.CallLogRecord
import com.zenkit.backup.domain.ContactRecord
import com.zenkit.backup.domain.DataType
import com.zenkit.backup.domain.DeviceInfo
import com.zenkit.backup.domain.ImportPreview
import com.zenkit.backup.domain.MediaRecord
import com.zenkit.backup.domain.SmsRecord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BackupUiStateTest {

    @Test
    fun defaultsHaveNoPermissionsAndContactsNotReady() {
        val state = BackupUiState()
        assertFalse(state.contactsReady)
        assertEquals(0, state.grantedCount)
        assertEquals(5, state.totalPermissions)
        // 照片 / 视频默认不勾选，因此默认缺失授权项不含 MEDIA。
        assertEquals(DataType.entries.filter { it != DataType.MEDIA }, state.missingSelected)
        assertEquals(DataType.CONTACTS, state.missingSelected.first())
    }

    @Test
    fun missingSelectedRespectsSelectionAndPermissions() {
        val state = BackupUiState(
            selection = BackupSelection(sms = false, callLogs = true, calendar = false),
            permissions = mapOf(
                DataType.CONTACTS to true,
                DataType.SMS to false,
                DataType.CALL_LOGS to false,
                DataType.CALENDAR to true,
            ),
        )
        assertEquals(listOf(DataType.CALL_LOGS), state.missingSelected)
        assertEquals(2, state.grantedCount)
        assertTrue(state.contactsReady)
    }

    @Test
    fun missingSelectedCountsContactsEvenWhenOptionalTypesDeselected() {
        val state = BackupUiState(
            selection = BackupSelection(sms = false, callLogs = false, calendar = false),
            permissions = DataType.entries.associateWith { false },
        )
        assertEquals(listOf(DataType.CONTACTS), state.missingSelected)
        assertFalse(state.contactsReady)

        val ready = state.copy(permissions = mapOf(DataType.CONTACTS to true))
        assertEquals(emptyList(), ready.missingSelected)
        assertTrue(ready.contactsReady)
    }

    @Test
    fun selectionCanExcludeContactsAndRequireAtLeastOneType() {
        val withoutContacts = BackupUiState(
            selection = BackupSelection(contacts = false, sms = true, callLogs = false, calendar = false),
            permissions = mapOf(DataType.SMS to true),
        )
        assertTrue(withoutContacts.hasSelection)
        assertEquals(emptyList(), withoutContacts.missingSelected)
        assertFalse(withoutContacts.contactsReady)

        val none = BackupUiState(
            selection = BackupSelection(contacts = false, sms = false, callLogs = false, calendar = false),
            permissions = DataType.entries.associateWith { false },
        )
        assertFalse(none.hasSelection)
        assertEquals(emptyList(), none.missingSelected)
        assertTrue(BackupUiState().hasSelection)
    }

    @Test
    fun grantedCountOnlyCountsTruePermissions() {
        val state = BackupUiState(
            permissions = mapOf(
                DataType.CONTACTS to true,
                DataType.SMS to true,
                DataType.CALL_LOGS to false,
            ),
        )
        // 缺失的键按未授权处理
        assertEquals(2, state.grantedCount)
        assertEquals(5, state.totalPermissions)
        assertTrue(DataType.CALENDAR in state.missingSelected)
    }

    @Test
    fun restoreProgressFractionHandlesZeroNegativeAndOverflow() {
        assertEquals(0f, RestoreProgress(0, 0).fraction)
        assertEquals(0f, RestoreProgress(3, -2).fraction)
        assertEquals(0f, RestoreProgress(0, 4).fraction)
        assertEquals(0.25f, RestoreProgress(1, 4).fraction)
        assertEquals(0.5f, RestoreProgress(2, 4).fraction)
        assertEquals(1f, RestoreProgress(4, 4).fraction)
        assertEquals(1f, RestoreProgress(9, 4).fraction)
        assertEquals(0f, RestoreProgress(-1, 0).fraction)
    }

    private fun preview(
        contacts: Int = 1,
        sms: Int = 2,
        callLogs: Int = 1,
        events: Int = 3,
        assets: Int = 4,
    ): ImportPreview {
        val payload = BackupPayload(
            contacts = List(contacts) { ContactRecord(displayName = "联系人$it") },
            sms = List(sms) { SmsRecord("10086", it.toLong(), 1, "短信$it") },
            callLogs = List(callLogs) { CallLogRecord("10086", it.toLong()) },
            calendarEvents = List(events) { CalendarEventRecord(title = "事件$it", startMillis = it.toLong()) },
            media = List(assets) { MediaRecord(path = "media/${it}_a.jpg", displayName = "a$it.jpg", sizeBytes = 4L) },
        )
        return ImportPreview(
            fileName = "Backup_demo.zenkitbak",
            createdAt = 1_767_000_000_000,
            sizeBytes = 1234,
            manifest = BackupManifest(
                format = "zenkitbak",
                formatVersion = if (assets > 0) 2 else 1,
                app = "com.zenkit.backup",
                appVersion = "0.0.5",
                createdAt = 1_767_000_000_000,
                device = DeviceInfo(),
                counts = payload.counts(),
                files = emptyList(),
                payloadSha256 = "0".repeat(64),
            ),
            payload = payload,
        )
    }

    @Test
    fun additionalChannelsSplitByRestorePermissionAndExcludeContacts() {
        val state = BackupUiState(
            importPreview = preview(),
            restorePermissions = mapOf(DataType.CONTACTS to true, DataType.CALENDAR to true, DataType.MEDIA to false),
        )
        assertEquals(listOf(DataType.CALENDAR), state.additionalReady)
        assertEquals(listOf(DataType.MEDIA), state.additionalBlocked)
        assertEquals(listOf(DataType.SMS, DataType.CALL_LOGS), state.exportOnlyTypes)
        assertEquals(3, state.additionalTotal)
        // 联系人走原有恢复通道，不出现在这里。
        assertFalse(DataType.CONTACTS in state.additionalReady)
        assertFalse(DataType.CONTACTS in state.additionalBlocked)
    }

    @Test
    fun additionalReadyNeedsBothContentAndPermission() {
        val granted = BackupUiState(
            importPreview = preview(),
            restorePermissions = DataType.entries.associateWith { true },
        )
        assertEquals(listOf(DataType.CALENDAR, DataType.MEDIA), granted.additionalReady)
        assertEquals(emptyList(), granted.additionalBlocked)
        assertEquals(7, granted.additionalTotal)

        val empty = BackupUiState(
            importPreview = preview(contacts = 2, sms = 1, callLogs = 0, events = 0, assets = 0),
            restorePermissions = DataType.entries.associateWith { true },
        )
        assertEquals(emptyList(), empty.additionalReady)
        assertEquals(emptyList(), empty.additionalBlocked)
        assertEquals(0, empty.additionalTotal)
        assertEquals(listOf(DataType.SMS), empty.exportOnlyTypes)
    }

    @Test
    fun withoutPreviewThereIsNothingToWriteBack() {
        val state = BackupUiState(restorePermissions = DataType.entries.associateWith { true })
        assertEquals(emptyList(), state.additionalReady)
        assertEquals(emptyList(), state.additionalBlocked)
        assertEquals(emptyList(), state.exportOnlyTypes)
        assertEquals(0, state.additionalTotal)
    }

    @Test
    fun restoreInProgressCoversContactsAdditionalAndRollback() {
        assertFalse(BackupUiState().restoreInProgress)
        assertTrue(BackupUiState(restoring = true).restoreInProgress)
        assertTrue(BackupUiState(additionalRestoring = true).restoreInProgress)
        assertTrue(BackupUiState(rollingBack = true).restoreInProgress)
        assertFalse(BackupUiState(inspecting = true).restoreInProgress)
        assertFalse(BackupUiState(exporting = true).restoreInProgress)
    }
}

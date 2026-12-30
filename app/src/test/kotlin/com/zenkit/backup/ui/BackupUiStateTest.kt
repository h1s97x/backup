package com.zenkit.backup.ui

import com.zenkit.backup.domain.BackupSelection
import com.zenkit.backup.domain.DataType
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
        assertEquals(4, state.totalPermissions)
        assertEquals(DataType.entries, state.missingSelected)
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
        assertEquals(4, state.totalPermissions)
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
}

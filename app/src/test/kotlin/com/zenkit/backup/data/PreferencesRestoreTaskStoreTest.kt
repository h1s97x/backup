package com.zenkit.backup.data

import com.zenkit.backup.domain.RestoreItemStatus
import com.zenkit.backup.domain.RestoreJournal
import com.zenkit.backup.domain.RestoreStrategy
import com.zenkit.backup.domain.RestoreTaskState
import com.zenkit.backup.domain.RestoreUndoLog
import com.zenkit.backup.domain.UndoEntry
import com.zenkit.backup.domain.UndoRowInsert
import com.zenkit.backup.domain.UndoRowUpdate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PreferencesRestoreTaskStoreTest {

    private class FakeKeyValueStore : KeyValueStore {
        val map = mutableMapOf<String, String>()
        override fun getString(key: String): String? = map[key]
        override fun putString(key: String, value: String) {
            map[key] = value
        }
        override fun remove(key: String) {
            map.remove(key)
        }
    }

    private val phoneMime = "vnd.android.cursor.item/phone_v2"
    private val nameMime = "vnd.android.cursor.item/name"

    private fun state(): RestoreTaskState = RestoreTaskState(
        backupId = "content://media/external/file/7",
        fileName = "备份.zenkitbak",
        strategy = RestoreStrategy.OVERWRITE_EXISTING,
        journal = RestoreJournal.fresh(3)
            .record(0, RestoreItemStatus.ADDED)
            .record(1, RestoreItemStatus.FAILED, "联系人 #2: 写入失败"),
        undoLog = RestoreUndoLog(
            entries = listOf(
                UndoEntry.InsertedContact(11L, "甲"),
                UndoEntry.UpdatedContact(
                    rawId = 12L,
                    label = "乙",
                    rowUpdates = listOf(
                        UndoRowUpdate(21L, nameMime, linkedMapOf("data1" to "旧姓名", "data2" to null)),
                    ),
                    rowInserts = listOf(UndoRowInsert(22L, phoneMime)),
                ),
            ),
            createdAt = 1_767_000_000_000L,
        ),
        updatedAt = 1_767_000_100_000L,
    )

    @Test
    fun loadReturnsNullWhenNothingStored() {
        val store = PreferencesRestoreTaskStore(FakeKeyValueStore())
        assertNull(store.load())
    }

    @Test
    fun saveAndLoadRoundTripKeepsJournalAndUndoLog() {
        val kv = FakeKeyValueStore()
        val store = PreferencesRestoreTaskStore(kv)
        val original = state()
        store.save(original)
        assertTrue(kv.map.containsKey(PreferencesRestoreTaskStore.KEY))
        assertEquals(original, store.load())
    }

    @Test
    fun savedStateExposesRollbackAndRetryCounts() {
        val store = PreferencesRestoreTaskStore(FakeKeyValueStore())
        store.save(state())
        val loaded = assertNotNull(store.load())
        assertTrue(loaded.rollbackAvailable)
        assertEquals(2, loaded.undoLog.size)
        assertEquals(1, loaded.undoLog.insertedContacts)
        assertEquals(1, loaded.undoLog.updatedContacts)
        assertEquals(1, loaded.retryableCount)
        assertEquals(1, loaded.pendingCount)
        assertEquals(RestoreItemStatus.ADDED, loaded.journal.statusOf(0))
        assertEquals(RestoreItemStatus.FAILED, loaded.journal.statusOf(1))
        assertEquals("联系人 #2: 写入失败", loaded.journal.messageOf(1))
    }

    @Test
    fun clearRemovesStoredState() {
        val kv = FakeKeyValueStore()
        val store = PreferencesRestoreTaskStore(kv)
        store.save(state())
        store.clear()
        assertNull(store.load())
        assertTrue(kv.map.isEmpty())
    }

    @Test
    fun savingAgainReplacesPreviousState() {
        val store = PreferencesRestoreTaskStore(FakeKeyValueStore())
        store.save(state())
        val latest = RestoreTaskState(
            backupId = "content://media/external/file/9",
            fileName = "新备份.zenkitbak",
            strategy = RestoreStrategy.SKIP_EXISTING,
            journal = RestoreJournal.fresh(1).record(0, RestoreItemStatus.SKIPPED, "本机已存在"),
            undoLog = RestoreUndoLog(),
            updatedAt = 1_767_000_200_000L,
        )
        store.save(latest)
        assertEquals(latest, store.load())
    }

    @Test
    fun loadReturnsNullForBrokenOrForeignContent() {
        val kv = FakeKeyValueStore()
        val store = PreferencesRestoreTaskStore(kv)
        kv.map[PreferencesRestoreTaskStore.KEY] = "not json"
        assertNull(store.load())
        kv.map[PreferencesRestoreTaskStore.KEY] = """{"version":2,"backupId":"x"}"""
        assertNull(store.load())
        kv.map[PreferencesRestoreTaskStore.KEY] = """{"version":1,"backupId":"x"}"""
        assertNull(store.load())
    }
}

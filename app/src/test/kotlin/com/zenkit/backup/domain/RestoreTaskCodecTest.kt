package com.zenkit.backup.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RestoreTaskCodecTest {

    private fun state(
        backupId: String = "backup-1",
        strategy: RestoreStrategy = RestoreStrategy.OVERWRITE_EXISTING,
    ) = RestoreTaskState(
        backupId = backupId,
        fileName = "Backup_20261231_101010.zenkitbak",
        strategy = strategy,
        journal = RestoreJournal.fresh(3)
            .record(0, RestoreItemStatus.ADDED)
            .record(1, RestoreItemStatus.FAILED, "李四: 写入失败"),
        undoLog = RestoreUndoLog(
            entries = listOf(
                UndoEntry.InsertedContact(1L, "张三"),
                UndoEntry.UpdatedContact(
                    rawId = 7L,
                    label = "王五",
                    rowUpdates = listOf(
                        UndoRowUpdate(101L, "vnd.android.cursor.item/name", linkedMapOf("data1" to "旧值")),
                    ),
                    rowInserts = listOf(UndoRowInsert(201L, "vnd.android.cursor.item/phone_v2")),
                ),
            ),
            createdAt = 42L,
        ),
        updatedAt = 1_767_000_000_000L,
    )

    @Test
    fun roundTripKeepsEverything() {
        val original = state()
        val decoded = RestoreTaskCodec.decode(RestoreTaskCodec.encode(original))
        assertEquals(original, decoded)
        assertTrue(decoded?.rollbackAvailable == true)
        assertEquals(1, decoded?.retryableCount)
        assertEquals(1, decoded?.pendingCount)
    }

    @Test
    fun rejectsBlankGarbageAndUnknownVersion() {
        assertNull(RestoreTaskCodec.decode(null))
        assertNull(RestoreTaskCodec.decode(""))
        assertNull(RestoreTaskCodec.decode("   "))
        assertNull(RestoreTaskCodec.decode("not json"))
        assertNull(RestoreTaskCodec.decode("[1,2]"))
        assertNull(RestoreTaskCodec.decode("{\"version\":99,\"journal\":{\"total\":1}}"))
    }

    @Test
    fun rejectsMissingJournal() {
        assertNull(RestoreTaskCodec.decode("{\"version\":1,\"backupId\":\"b\",\"undo\":{}}"))
        assertNull(RestoreTaskCodec.decode("{\"version\":1,\"backupId\":\"b\",\"journal\":{\"total\":-1}}"))
    }

    @Test
    fun unknownStrategyFallsBackToSkipExisting() {
        val raw = """
            {"version":1,"backupId":"b","fileName":"f","strategy":"WAT",
             "journal":{"total":1,"outcomes":[]},"undo":{"entries":[]},"updatedAt":7}
        """.trimIndent()
        val decoded = RestoreTaskCodec.decode(raw)
        assertEquals(RestoreStrategy.SKIP_EXISTING, decoded?.strategy)
        assertEquals("b", decoded?.backupId)
        assertEquals(7L, decoded?.updatedAt)
        assertFalse(decoded?.rollbackAvailable == true)
    }

    @Test
    fun toleratesBrokenUndoSection() {
        val raw = """
            {"version":1,"backupId":"b","fileName":"f","strategy":"SKIP_EXISTING",
             "journal":{"total":2,"outcomes":[{"index":0,"status":"ADDED","message":""}]},
             "undo":"broken","updatedAt":1}
        """.trimIndent()
        val decoded = RestoreTaskCodec.decode(raw)
        assertEquals(1, decoded?.journal?.addedCount)
        assertTrue(decoded?.undoLog?.isEmpty == true)
    }

    @Test
    fun skipsUnknownOutcomeStatus() {
        val raw = """
            {"version":1,"backupId":"b","fileName":"f","strategy":"SKIP_EXISTING",
             "journal":{"total":2,"outcomes":[{"index":0,"status":"NOPE"},{"index":1,"status":"SKIPPED"}]},
             "undo":{"entries":[]},"updatedAt":1}
        """.trimIndent()
        val decoded = RestoreTaskCodec.decode(raw)
        assertEquals(RestoreItemStatus.PENDING, decoded?.journal?.statusOf(0))
        assertEquals(RestoreItemStatus.SKIPPED, decoded?.journal?.statusOf(1))
    }

    @Test
    fun stateHelpersReflectJournalAndUndoLog() {
        val empty = RestoreTaskState(
            backupId = "b",
            fileName = "f",
            strategy = RestoreStrategy.SKIP_EXISTING,
            journal = RestoreJournal.fresh(2),
            undoLog = RestoreUndoLog(),
            updatedAt = 0L,
        )
        assertFalse(empty.rollbackAvailable)
        assertEquals(0, empty.retryableCount)
        assertEquals(2, empty.pendingCount)
    }

    @Test
    fun taskResultHelpersReflectJournalAndUndoLog() {
        val result = RestoreTaskResult(
            summary = RestoreSummary(total = 2, succeeded = 1, failed = 1),
            journal = RestoreJournal.fresh(2).record(0, RestoreItemStatus.FAILED, "失败"),
            undoLog = RestoreUndoLog(entries = listOf(UndoEntry.InsertedContact(1L, "张三"))),
        )
        assertTrue(result.rollbackAvailable)
        assertEquals(1, result.retryableCount)
        assertEquals(1, result.pendingCount)
    }
}

package com.zenkit.backup.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RestoreUndoLogTest {

    private val phoneMime = "vnd.android.cursor.item/phone_v2"
    private val nameMime = "vnd.android.cursor.item/name"

    private fun updatedContact(rawId: Long = 7L, label: String = "张三") = UndoEntry.UpdatedContact(
        rawId = rawId,
        label = label,
        rowUpdates = listOf(
            UndoRowUpdate(rowId = 101L, mimeType = nameMime, previous = linkedMapOf("data1" to "旧姓名", "data2" to null)),
        ),
        rowInserts = listOf(
            UndoRowInsert(rowId = 201L, mimeType = phoneMime),
            UndoRowInsert(rowId = 202L, mimeType = phoneMime),
        ),
    )

    @Test
    fun emptyLogPlansNothing() {
        val log = RestoreUndoLog()
        assertTrue(log.isEmpty)
        assertEquals(0, log.size)
        assertEquals(0, log.insertedContacts)
        assertEquals(0, log.updatedContacts)
        assertTrue(RestoreRollbackPlanner.plan(log).isEmpty())
    }

    @Test
    fun plusAppendsEntries() {
        val log = RestoreUndoLog(createdAt = 5L)
            .plus(UndoEntry.InsertedContact(1L, "张三"))
            .plus(updatedContact())
        assertEquals(2, log.size)
        assertFalse(log.isEmpty)
        assertEquals(1, log.insertedContacts)
        assertEquals(1, log.updatedContacts)
        assertEquals(5L, log.createdAt)
    }

    @Test
    fun planRevertsEntriesInReverseOrder() {
        val log = RestoreUndoLog()
            .plus(UndoEntry.InsertedContact(1L, "张三"))
            .plus(updatedContact())
        val ops = RestoreRollbackPlanner.plan(log)
        assertEquals(4, ops.size)
        // 先撤销后写入的更新联系人：新增行倒序删除，再还原被更新的行
        assertEquals(RollbackOp.DeleteRow(202L, phoneMime, "张三"), ops[0])
        assertEquals(RollbackOp.DeleteRow(201L, phoneMime, "张三"), ops[1])
        assertTrue(ops[2] is RollbackOp.UpdateRow)
        val update = ops[2] as RollbackOp.UpdateRow
        assertEquals(101L, update.rowId)
        assertEquals(nameMime, update.mimeType)
        assertEquals("旧姓名", update.values["data1"])
        assertEquals(null, update.values["data2"])
        assertEquals(RollbackOp.DeleteRawContact(1L, "张三"), ops[3])
    }

    @Test
    fun planDeletesInsertedContacts() {
        val log = RestoreUndoLog()
            .plus(UndoEntry.InsertedContact(11L, "甲"))
            .plus(UndoEntry.InsertedContact(12L, "乙"))
        val ops = RestoreRollbackPlanner.plan(log)
        assertEquals(
            listOf(
                RollbackOp.DeleteRawContact(12L, "乙"),
                RollbackOp.DeleteRawContact(11L, "甲"),
            ),
            ops,
        )
    }

    @Test
    fun codecRoundTrip() {
        val log = RestoreUndoLog(entries = listOf(UndoEntry.InsertedContact(1L, "张三"), updatedContact()), createdAt = 9L)
        val decoded = RestoreUndoCodec.decode(RestoreUndoCodec.encode(log))
        assertEquals(log, decoded)
    }

    @Test
    fun codecKeepsNullPreviousValues() {
        val log = RestoreUndoLog(entries = listOf(updatedContact()))
        val decoded = RestoreUndoCodec.decode(RestoreUndoCodec.encode(log))
        val entry = decoded.entries.single() as UndoEntry.UpdatedContact
        assertEquals(linkedMapOf("data1" to "旧姓名", "data2" to null), entry.rowUpdates.single().previous)
    }

    @Test
    fun codecDropsNonStringPreviousValues() {
        val decoded = RestoreUndoCodec.decode(
            linkedMapOf(
                "entries" to listOf(
                    linkedMapOf(
                        "kind" to "update",
                        "rawId" to 7L,
                        "label" to "张三",
                        "rowUpdates" to listOf(
                            linkedMapOf(
                                "rowId" to 101L,
                                "mimeType" to nameMime,
                                "previous" to linkedMapOf("data1" to "旧值", "data2" to 42, "data3" to null),
                            ),
                        ),
                        "rowInserts" to emptyList<Any?>(),
                    ),
                ),
            ),
        )
        val entry = decoded.entries.single() as UndoEntry.UpdatedContact
        assertEquals(linkedMapOf("data1" to "旧值", "data3" to null), entry.rowUpdates.single().previous)
    }

    @Test
    fun codecSkipsInvalidEntries() {
        val decoded = RestoreUndoCodec.decode(
            linkedMapOf(
                "entries" to listOf(
                    linkedMapOf("kind" to "insert", "rawId" to 0L, "label" to "无效"),
                    linkedMapOf("kind" to "insert", "rawId" to -3L, "label" to "无效"),
                    linkedMapOf("kind" to "unknown", "rawId" to 5L, "label" to "未知"),
                    linkedMapOf("kind" to "insert", "rawId" to 6L, "label" to "有效"),
                    linkedMapOf(
                        "kind" to "update",
                        "rawId" to 8L,
                        "label" to "部分有效",
                        "rowUpdates" to listOf(
                            linkedMapOf("rowId" to 0L, "mimeType" to nameMime, "previous" to emptyMap<String, Any?>()),
                            linkedMapOf("rowId" to 102L, "mimeType" to "", "previous" to emptyMap<String, Any?>()),
                            linkedMapOf("rowId" to 103L, "mimeType" to nameMime, "previous" to emptyMap<String, Any?>()),
                        ),
                        "rowInserts" to listOf(linkedMapOf("rowId" to 0L, "mimeType" to phoneMime)),
                    ),
                ),
            ),
        )
        assertEquals(2, decoded.entries.size)
        assertEquals(UndoEntry.InsertedContact(6L, "有效"), decoded.entries.first())
        val update = decoded.entries.last() as UndoEntry.UpdatedContact
        assertEquals(1, update.rowUpdates.size)
        assertEquals(103L, update.rowUpdates.single().rowId)
        assertTrue(update.rowInserts.isEmpty())
    }

    @Test
    fun codecDecodesMissingObjectAsEmptyLog() {
        assertEquals(RestoreUndoLog(), RestoreUndoCodec.decode(null))
        assertEquals(RestoreUndoLog(), RestoreUndoCodec.decode(linkedMapOf<String, Any?>()))
    }

    @Test
    fun rollbackSummaryTotalsAndSuccess() {
        val summary = RollbackSummary(removedContacts = 2, revertedRows = 3, removedRows = 4)
        assertEquals(9, summary.total)
        assertTrue(summary.succeeded)
        assertTrue(summary.supported)
        val failed = RollbackSummary(removedContacts = 1, failed = 2, failures = listOf("张三: 删除失败"))
        assertEquals(1, failed.total)
        assertFalse(failed.succeeded)
    }
}

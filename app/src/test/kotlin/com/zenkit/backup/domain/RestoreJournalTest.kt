package com.zenkit.backup.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RestoreJournalTest {

    @Test
    fun freshJournalIsAllPending() {
        val journal = RestoreJournal.fresh(3)
        assertEquals(3, journal.total)
        assertEquals(listOf(0, 1, 2), journal.pendingIndices)
        assertEquals(0, journal.processedCount)
        assertFalse(journal.isComplete)
        assertEquals(0, journal.retryableCount)
        assertEquals(RestoreItemStatus.PENDING, journal.statusOf(0))
        assertEquals("", journal.messageOf(0))
    }

    @Test
    fun negativeTotalIsCoercedToZero() {
        val journal = RestoreJournal.fresh(-5)
        assertEquals(0, journal.total)
        assertTrue(journal.isComplete)
        assertTrue(journal.pendingIndices.isEmpty())
    }

    @Test
    fun recordUpdatesStatusAndMessage() {
        val journal = RestoreJournal.fresh(2)
            .record(0, RestoreItemStatus.ADDED)
            .record(1, RestoreItemStatus.FAILED, "张三: 写入失败")
        assertEquals(RestoreItemStatus.ADDED, journal.statusOf(0))
        assertEquals(RestoreItemStatus.FAILED, journal.statusOf(1))
        assertEquals("张三: 写入失败", journal.messageOf(1))
        assertEquals(listOf(1), journal.failedIndices)
        assertTrue(journal.pendingIndices.isEmpty())
        assertTrue(journal.isComplete)
    }

    @Test
    fun recordIgnoresOutOfRangeIndex() {
        val journal = RestoreJournal.fresh(2)
        assertEquals(journal, journal.record(2, RestoreItemStatus.ADDED))
        assertEquals(journal, journal.record(-1, RestoreItemStatus.ADDED))
    }

    @Test
    fun recordReplacesPreviousOutcome() {
        val journal = RestoreJournal.fresh(1)
            .record(0, RestoreItemStatus.FAILED, "失败")
            .record(0, RestoreItemStatus.ADDED)
        assertEquals(RestoreItemStatus.ADDED, journal.statusOf(0))
        assertEquals("", journal.messageOf(0))
        assertEquals(1, journal.outcomes.size)
    }

    @Test
    fun resetReturnsItemToPending() {
        val journal = RestoreJournal.fresh(2)
            .record(0, RestoreItemStatus.FAILED, "失败")
            .record(1, RestoreItemStatus.ADDED)
            .reset(0)
        assertEquals(RestoreItemStatus.PENDING, journal.statusOf(0))
        assertEquals(listOf(0), journal.pendingIndices)
        assertEquals(1, journal.processedCount)
        assertFalse(journal.isComplete)
    }

    @Test
    fun countsCoverEveryStatus() {
        val journal = RestoreJournal.fresh(5)
            .record(0, RestoreItemStatus.ADDED)
            .record(1, RestoreItemStatus.UPDATED)
            .record(2, RestoreItemStatus.SKIPPED)
            .record(3, RestoreItemStatus.FAILED, "失败")
        assertEquals(1, journal.addedCount)
        assertEquals(1, journal.updatedCount)
        assertEquals(1, journal.skippedCount)
        assertEquals(1, journal.failedCount)
        assertEquals(4, journal.processedCount)
        assertEquals(listOf(3), journal.failedIndices)
        assertEquals(listOf(4), journal.pendingIndices)
    }

    @Test
    fun summaryMapsCountsAndFailures() {
        val journal = RestoreJournal.fresh(4)
            .record(0, RestoreItemStatus.ADDED)
            .record(1, RestoreItemStatus.UPDATED)
            .record(2, RestoreItemStatus.SKIPPED)
            .record(3, RestoreItemStatus.FAILED, "李四: 写入失败")
        val summary = journal.summary()
        assertEquals(4, summary.total)
        assertEquals(1, summary.succeeded)
        assertEquals(1, summary.updated)
        assertEquals(1, summary.skipped)
        assertEquals(1, summary.failed)
        assertEquals(listOf("李四: 写入失败"), summary.failures)
        assertFalse(summary.cancelled)
    }

    @Test
    fun summaryFallsBackToPlaceholderForBlankMessage() {
        val journal = RestoreJournal.fresh(2)
            .record(0, RestoreItemStatus.FAILED)
            .record(1, RestoreItemStatus.FAILED, "")
        val summary = journal.summary()
        assertEquals(2, summary.failed)
        assertEquals(
            listOf("联系人 #1: 恢复失败", "联系人 #2: 恢复失败"),
            summary.failures,
        )
    }

    @Test
    fun summaryCapsFailureDetails() {
        var journal = RestoreJournal.fresh(30)
        for (index in 0 until 30) journal = journal.record(index, RestoreItemStatus.FAILED, "失败 $index")
        val summary = journal.summary(maxFailures = 20)
        assertEquals(30, summary.failed)
        assertEquals(20, summary.failures.size)
        assertEquals("失败 0", summary.failures.first())
        assertEquals("失败 19", summary.failures.last())
    }

    @Test
    fun summaryKeepsCancelledFlagAndPendingItems() {
        val journal = RestoreJournal.fresh(3).record(0, RestoreItemStatus.ADDED)
        val summary = journal.summary(cancelled = true)
        assertTrue(summary.cancelled)
        assertEquals(3, summary.total)
        assertEquals(1, summary.succeeded)
        assertEquals(0, summary.failed)
    }

    @Test
    fun retryableCountMatchesFailedItems() {
        val journal = RestoreJournal.fresh(3)
            .record(0, RestoreItemStatus.FAILED, "失败")
            .record(1, RestoreItemStatus.ADDED)
        assertEquals(1, journal.retryableCount)
    }

    @Test
    fun codecRoundTrip() {
        val journal = RestoreJournal.fresh(3)
            .record(2, RestoreItemStatus.FAILED, "王五: 写入失败")
            .record(0, RestoreItemStatus.ADDED)
        val encoded = RestoreJournalCodec.encode(journal)
        assertEquals(journal, RestoreJournalCodec.decode(encoded))
    }

    @Test
    fun codecRejectsMissingOrNegativeTotal() {
        assertEquals(null, RestoreJournalCodec.decode(null))
        assertEquals(null, RestoreJournalCodec.decode(linkedMapOf<String, Any?>()))
        assertEquals(null, RestoreJournalCodec.decode(linkedMapOf<String, Any?>("total" to -1)))
    }

    @Test
    fun codecSkipsUnknownStatusAndOutOfRangeIndex() {
        val decoded = RestoreJournalCodec.decode(
            linkedMapOf(
                "total" to 2,
                "outcomes" to listOf(
                    linkedMapOf("index" to 0, "status" to "ADDED", "message" to ""),
                    linkedMapOf("index" to 1, "status" to "WAT", "message" to ""),
                    linkedMapOf("index" to 5, "status" to "ADDED", "message" to ""),
                    linkedMapOf("index" to -1, "status" to "ADDED", "message" to ""),
                ),
            ),
        )
        assertEquals(2, decoded?.total)
        assertEquals(1, decoded?.outcomes?.size)
        assertEquals(RestoreItemStatus.ADDED, decoded?.statusOf(0))
        assertEquals(RestoreItemStatus.PENDING, decoded?.statusOf(1))
    }
}

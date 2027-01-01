package com.zenkit.backup.domain

import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CalendarRestoreTest {

    private class FakeSink(
        private val existing: MutableSet<String> = mutableSetOf(),
        private val failOn: Set<String> = emptySet(),
        private val securityOn: Set<String> = emptySet(),
    ) : CalendarRestoreSink {
        val inserted = mutableListOf<CalendarEventRecord>()

        override fun exists(event: CalendarEventRecord): Boolean = CalendarDedupe.key(event) in existing

        override fun insert(event: CalendarEventRecord) {
            val key = CalendarDedupe.key(event)
            if (key in securityOn) throw SecurityException("没有写入日历的权限")
            if (key in failOn) throw IOException("日历不可写")
            inserted.add(event)
            existing.add(key)
        }
    }

    private fun event(title: String, start: Long = 10L) = CalendarEventRecord(
        title = title,
        startMillis = start,
        endMillis = start + 1000,
        calendarName = "个人",
    )

    @Test
    fun emptyListReturnsZeroSummary() {
        val summary = CalendarRestore.restore(emptyList(), FakeSink())
        assertEquals(RestoreSummary(0, 0, 0), summary)
    }

    @Test
    fun insertsAllNewEventsAndReportsProgress() {
        val events = listOf(event("甲"), event("乙", 20L))
        val sink = FakeSink()
        val progress = mutableListOf<Pair<Int, Int>>()
        val summary = CalendarRestore.restore(events, sink, onProgress = { done, total -> progress.add(done to total) })
        assertEquals(2, summary.total)
        assertEquals(2, summary.succeeded)
        assertEquals(0, summary.failed)
        assertEquals(0, summary.skipped)
        assertFalse(summary.cancelled)
        assertEquals(events, sink.inserted)
        assertEquals(listOf(1 to 2, 2 to 2), progress)
    }

    @Test
    fun existingEventsAreSkipped() {
        val first = event("甲")
        val sink = FakeSink(existing = mutableSetOf(CalendarDedupe.key(first)))
        val summary = CalendarRestore.restore(listOf(first, event("乙", 20L)), sink)
        assertEquals(1, summary.skipped)
        assertEquals(1, summary.succeeded)
        assertEquals(1, sink.inserted.size)
    }

    @Test
    fun secondRunSkipsEverythingAlreadyWritten() {
        val events = listOf(event("甲"), event("乙", 20L))
        val sink = FakeSink()
        CalendarRestore.restore(events, sink)
        val again = CalendarRestore.restore(events, sink)
        assertEquals(2, again.skipped)
        assertEquals(0, again.succeeded)
        assertEquals(2, sink.inserted.size)
    }

    @Test
    fun insertFailureIsRecordedWithTitleAndContinues() {
        val bad = event("坏事件")
        val sink = FakeSink(failOn = setOf(CalendarDedupe.key(bad)))
        val summary = CalendarRestore.restore(listOf(bad, event("好事件", 20L)), sink)
        assertEquals(1, summary.failed)
        assertEquals(1, summary.succeeded)
        assertEquals(1, summary.failures.size)
        assertTrue(summary.failures[0].contains("坏事件"), summary.failures[0])
        assertTrue(summary.failures[0].contains("日历不可写"), summary.failures[0])
    }

    @Test
    fun blankTitleFallsBackToPlaceholder() {
        val bad = event("")
        val sink = FakeSink(failOn = setOf(CalendarDedupe.key(bad)))
        val summary = CalendarRestore.restore(listOf(bad), sink)
        assertTrue(summary.failures[0].contains("未命名事件"), summary.failures[0])
    }

    @Test
    fun failureListIsCapped() {
        val events = (1..30).map { event("事件$it", it.toLong()) }
        val sink = FakeSink(failOn = events.map { CalendarDedupe.key(it) }.toSet())
        val summary = CalendarRestore.restore(events, sink)
        assertEquals(30, summary.failed)
        assertEquals(20, summary.failures.size)
    }

    @Test
    fun securityExceptionPropagatesToCaller() {
        val blocked = event("甲")
        val sink = FakeSink(securityOn = setOf(CalendarDedupe.key(blocked)))
        assertFailsWith<SecurityException> { CalendarRestore.restore(listOf(blocked), sink) }
    }

    @Test
    fun cancelStopsEarlyAndDoesNotCountRemainingAsFailed() {
        var calls = 0
        val events = listOf(event("甲"), event("乙", 20L), event("丙", 30L))
        val sink = FakeSink()
        val summary = CalendarRestore.restore(
            events = events,
            sink = sink,
            isCancelled = {
                calls++
                calls > 1
            },
        )
        assertTrue(summary.cancelled)
        assertEquals(3, summary.total)
        assertEquals(1, summary.succeeded)
        assertEquals(0, summary.failed)
        assertEquals(1, sink.inserted.size)
    }
}

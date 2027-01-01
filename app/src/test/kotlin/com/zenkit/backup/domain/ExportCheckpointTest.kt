package com.zenkit.backup.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExportCheckpointTest {

    private val sha = "a".repeat(64)

    private fun entry(type: DataType, fileName: String = "resume-1-${type.key}.tmp") =
        ExportStageEntry(type, count = 3, bytes = 120L, sha256 = sha, fileName = fileName)

    private fun checkpoint(
        selection: BackupSelection = BackupSelection(),
        entries: Map<DataType, ExportStageEntry> = emptyMap(),
    ) = ExportCheckpoint("export-1", selection, createdAt = 1L, updatedAt = 2L, entries = entries)

    @Test
    fun withEntryAddsAndReplaces() {
        val first = checkpoint().withEntry(entry(DataType.CONTACTS), 10L)
        assertEquals(1, first.entries.size)
        assertEquals(10L, first.updatedAt)
        val replaced = first.withEntry(entry(DataType.CONTACTS, "resume-2-contacts.tmp"), 11L)
        assertEquals(1, replaced.entries.size)
        assertEquals("resume-2-contacts.tmp", replaced.entry(DataType.CONTACTS)?.fileName)
        assertEquals(11L, replaced.updatedAt)
    }

    @Test
    fun withoutTypeRemoves() {
        val cp = checkpoint(entries = mapOf(DataType.CONTACTS to entry(DataType.CONTACTS)))
            .withEntry(entry(DataType.SMS), 3L)
        val removed = cp.withoutType(DataType.CONTACTS, 4L)
        assertNull(removed.entry(DataType.CONTACTS))
        assertEquals(1, removed.entries.size)
        assertEquals(4L, removed.updatedAt)
        assertEquals(setOf(DataType.SMS), removed.completedTypes)
    }

    @Test
    fun matchesRequiresIdenticalSelection() {
        val cp = checkpoint(selection = BackupSelection(contacts = true, sms = false, callLogs = false, calendar = false))
        assertTrue(cp.matches(BackupSelection(contacts = true, sms = false, callLogs = false, calendar = false)))
        assertFalse(cp.matches(BackupSelection()))
        assertFalse(cp.matches(BackupSelection(contacts = true, sms = true, callLogs = false, calendar = false)))
    }

    @Test
    fun withStatusKeepsEntries() {
        val cp = checkpoint(entries = mapOf(DataType.SMS to entry(DataType.SMS)))
            .withStatus(TaskStatus.CANCELLED, 9L)
        assertEquals(TaskStatus.CANCELLED, cp.status)
        assertEquals(9L, cp.updatedAt)
        assertEquals(1, cp.entries.size)
    }

    @Test
    fun reusableIsEmptyWithoutCheckpoint() {
        val result = ExportResume.reusable(null, BackupSelection()) { true }
        assertTrue(result.isEmpty())
    }

    @Test
    fun reusableIsEmptyWhenSelectionDiffers() {
        val cp = checkpoint(
            selection = BackupSelection(contacts = true, sms = false, callLogs = false, calendar = false),
            entries = mapOf(DataType.CONTACTS to entry(DataType.CONTACTS)),
        )
        assertTrue(ExportResume.reusable(cp, BackupSelection()) { true }.isEmpty())
    }

    @Test
    fun reusableKeepsOnlyVerifiedSelectedEntries() {
        val selection = BackupSelection(contacts = true, sms = true, callLogs = true, calendar = false)
        val cp = checkpoint(
            selection = selection,
            entries = mapOf(
                DataType.CONTACTS to entry(DataType.CONTACTS),
                DataType.SMS to entry(DataType.SMS),
                DataType.CALL_LOGS to entry(DataType.CALL_LOGS),
            ),
        )
        val result = ExportResume.reusable(cp, selection) { it.type != DataType.SMS }
        assertEquals(listOf(DataType.CONTACTS, DataType.CALL_LOGS), result.keys.toList())
        assertEquals(120L, result[DataType.CONTACTS]?.bytes)
    }

    @Test
    fun reusableIsEmptyWhenQueriedSelectionDiffersFromCheckpoint() {
        val cp = checkpoint(
            selection = BackupSelection(contacts = true, sms = true, callLogs = true, calendar = true),
            entries = mapOf(DataType.CONTACTS to entry(DataType.CONTACTS)),
        )
        val other = BackupSelection(contacts = true, sms = true, callLogs = true, calendar = false)
        assertTrue(ExportResume.reusable(cp, other) { true }.isEmpty())
    }

    @Test
    fun reusableIgnoresUnselectedTypes() {
        val cp = checkpoint(entries = mapOf(DataType.CALENDAR to entry(DataType.CALENDAR)))
        val selection = BackupSelection(contacts = true, sms = false, callLogs = false, calendar = false)
        assertTrue(ExportResume.reusable(cp, selection) { true }.isEmpty())
    }

    @Test
    fun mediaSelectionParticipatesInResumeMatching() {
        val withMedia = BackupSelection(contacts = true, sms = false, callLogs = false, calendar = false, media = true)
        val cp = checkpoint(selection = withMedia, entries = mapOf(DataType.MEDIA to entry(DataType.MEDIA)))
        assertTrue(cp.matches(withMedia))
        // 勾选照片 / 视频与否属于不同任务：旧检查点不能拿来续传。
        assertFalse(cp.matches(BackupSelection(contacts = true, sms = false, callLogs = false, calendar = false)))
        assertEquals(mapOf(DataType.MEDIA to entry(DataType.MEDIA)), ExportResume.reusable(cp, withMedia) { true })
        assertTrue(ExportResume.reusable(cp, BackupSelection()) { true }.isEmpty())

        val decoded = ExportCheckpointCodec.decode(ExportCheckpointCodec.encode(cp))
        assertEquals(cp, decoded)
        assertEquals("resume-1-media.tmp", decoded?.entry(DataType.MEDIA)?.fileName)
        // 旧版检查点 JSON 没有 media 字段，解出的勾选默认不含照片 / 视频。
        val legacy = ExportCheckpointCodec.decode(
            """{"version":1,"taskId":"export-1","createdAt":1,"updatedAt":2,"selection":{"contacts":true,"sms":false,"callLogs":false,"calendar":false},"entries":[]}""",
        )
        assertFalse(legacy!!.selection.media)
    }

    @Test
    fun codecRoundTripKeepsEntriesInTypeOrder() {
        val cp = checkpoint(
            selection = BackupSelection(contacts = true, sms = true, callLogs = false, calendar = true),
            entries = linkedMapOf(
                DataType.CALENDAR to entry(DataType.CALENDAR),
                DataType.CONTACTS to entry(DataType.CONTACTS),
            ),
        ).withStatus(TaskStatus.PAUSED, 7L)
        val raw = ExportCheckpointCodec.encode(cp)
        val decoded = ExportCheckpointCodec.decode(raw)
        assertEquals(cp, decoded)
        assertEquals(listOf(DataType.CONTACTS, DataType.CALENDAR), decoded?.entries?.keys?.toList())
    }

    @Test
    fun codecRejectsBlankAndInvalidPayloads() {
        assertNull(ExportCheckpointCodec.decode(null))
        assertNull(ExportCheckpointCodec.decode(""))
        assertNull(ExportCheckpointCodec.decode("   "))
        assertNull(ExportCheckpointCodec.decode("not json"))
        assertNull(ExportCheckpointCodec.decode("[1,2,3]"))
        assertNull(ExportCheckpointCodec.decode("{\"version\":99,\"taskId\":\"x\",\"selection\":{}}"))
        assertNull(ExportCheckpointCodec.decode("{\"version\":1,\"taskId\":\" \",\"selection\":{}}"))
        assertNull(ExportCheckpointCodec.decode("{\"version\":1,\"taskId\":\"x\"}"))
    }

    @Test
    fun codecSkipsUnsafeOrBrokenEntries() {
        val raw = """
            {"version":1,"taskId":"export-1","createdAt":1,"updatedAt":2,"status":"RUNNING",
             "selection":{"contacts":true,"sms":true,"callLogs":true,"calendar":true},
             "entries":[
               {"type":"contacts","count":3,"bytes":120,"sha256":"$sha","fileName":"../escape.tmp"},
               {"type":"sms","count":3,"bytes":120,"sha256":"$sha","fileName":"a/b.tmp"},
               {"type":"callLogs","count":-1,"bytes":120,"sha256":"$sha","fileName":"ok.tmp"},
               {"type":"calendar","count":3,"bytes":120,"sha256":"zz","fileName":"ok.tmp"},
               {"type":"unknown","count":3,"bytes":120,"sha256":"$sha","fileName":"ok.tmp"}
             ]}
        """.trimIndent()
        val decoded = ExportCheckpointCodec.decode(raw)
        assertEquals(0, decoded?.entries?.size)
        assertEquals("export-1", decoded?.taskId)
    }

    @Test
    fun codecDefaultsStatusWhenUnknown() {
        val raw = """
            {"version":1,"taskId":"export-1","selection":{},"status":"WAT","entries":[]}
        """.trimIndent()
        assertEquals(TaskStatus.RUNNING, ExportCheckpointCodec.decode(raw)?.status)
    }

    @Test
    fun codecKeepsValidEntriesWhenOthersAreBroken() {
        val raw = """
            {"version":1,"taskId":"export-1","selection":{},
             "entries":[{"type":"contacts","count":2,"bytes":10,"sha256":"$sha","fileName":"resume-1-contacts.tmp"}]}
        """.trimIndent()
        val decoded = ExportCheckpointCodec.decode(raw)
        assertEquals(1, decoded?.entries?.size)
        assertEquals(2, decoded?.entry(DataType.CONTACTS)?.count)
        assertEquals(10L, decoded?.entry(DataType.CONTACTS)?.bytes)
    }

    @Test
    fun isSafeFileNameRejectsTraversalAndSeparators() {
        assertTrue(ExportCheckpointCodec.isSafeFileName("resume-1-contacts.tmp"))
        assertFalse(ExportCheckpointCodec.isSafeFileName(""))
        assertFalse(ExportCheckpointCodec.isSafeFileName("  "))
        assertFalse(ExportCheckpointCodec.isSafeFileName("."))
        assertFalse(ExportCheckpointCodec.isSafeFileName(".."))
        assertFalse(ExportCheckpointCodec.isSafeFileName("../escape.tmp"))
        assertFalse(ExportCheckpointCodec.isSafeFileName("dir/file.tmp"))
        assertFalse(ExportCheckpointCodec.isSafeFileName("dir\\file.tmp"))
        assertFalse(ExportCheckpointCodec.isSafeFileName("a".repeat(129)))
    }
}

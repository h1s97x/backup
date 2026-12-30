package com.zenkit.backup.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackupTaskTest {

    private val createdAt = 1_767_000_000_000L

    private fun exportTask(selection: BackupSelection = BackupSelection()) =
        BackupTask.export("export-1", selection, createdAt)

    @Test
    fun exportTaskStagesFollowSelection() {
        val task = exportTask(BackupSelection(contacts = true, sms = false, callLogs = true, calendar = false))
        assertEquals(listOf("contacts", "callLogs", "packing", "saving"), task.stages.map { it.key })
        assertEquals(TaskKind.EXPORT, task.kind)
        assertEquals(TaskStatus.PENDING, task.status)
        assertEquals(createdAt, task.createdAt)
        assertEquals(createdAt, task.updatedAt)
        assertEquals(0f, task.fraction)
        assertEquals(0, task.finishedStages)
        assertFalse(task.isRunning)
        assertFalse(task.isFinished)
    }

    @Test
    fun fullSelectionHasSixStages() {
        val task = exportTask()
        assertEquals(6, task.totalStages)
        assertEquals("读取联系人", task.stage(DataType.CONTACTS.key)?.label)
        assertEquals("生成清单与校验和", task.stage(BackupTask.STAGE_PACKING)?.label)
        assertEquals("写入备份文件", task.stage(BackupTask.STAGE_SAVING)?.label)
    }

    @Test
    fun stageProgressAndFraction() {
        var task = exportTask()
        task = task.withStage(DataType.CONTACTS.key) {
            it.copy(status = TaskStageStatus.DONE, count = 3, bytes = 120L)
        }
        task = task.withStage(DataType.SMS.key) {
            it.copy(status = TaskStageStatus.REUSED, count = 2, bytes = 60L)
        }
        assertEquals(2, task.finishedStages)
        assertEquals(1, task.reusedStages)
        assertEquals(2f / 6f, task.fraction)
        val stage = task.stage(DataType.CONTACTS.key)
        assertEquals(3, stage?.count)
        assertEquals(120L, stage?.bytes)
        assertEquals(true, stage?.finished)
        assertNull(task.stage("missing"))
    }

    @Test
    fun withStageLeavesOtherStagesUntouched() {
        val task = exportTask().withStage(BackupTask.STAGE_SAVING) { it.copy(status = TaskStageStatus.RUNNING) }
        assertEquals(TaskStageStatus.RUNNING, task.stage(BackupTask.STAGE_SAVING)?.status)
        assertEquals(TaskStageStatus.PENDING, task.stage(DataType.CONTACTS.key)?.status)
        assertEquals(0, task.finishedStages)
    }

    @Test
    fun withStageIgnoresUnknownKey() {
        val before = exportTask()
        val after = before.withStage("nope") { it.copy(status = TaskStageStatus.DONE) }
        assertEquals(before, after)
    }

    @Test
    fun withStatusUpdatesMessageAndTime() {
        val task = exportTask().withStatus(TaskStatus.RUNNING, "进行中", createdAt + 5L)
        assertEquals(TaskStatus.RUNNING, task.status)
        assertEquals("进行中", task.message)
        assertEquals(createdAt + 5L, task.updatedAt)
        assertTrue(task.isRunning)
        assertFalse(task.isFinished)
    }

    @Test
    fun withStatusKeepsMessageWhenOmitted() {
        val task = exportTask().withStatus(TaskStatus.RUNNING, "进行中").withStatus(TaskStatus.FAILED)
        assertEquals(TaskStatus.FAILED, task.status)
        assertEquals("进行中", task.message)
    }

    @Test
    fun canResumeOnlyWhenResumableAndInterrupted() {
        val base = exportTask().copy(resumable = true)
        assertFalse(base.canResume)
        assertTrue(base.withStatus(TaskStatus.PAUSED).canResume)
        assertTrue(base.withStatus(TaskStatus.FAILED).canResume)
        assertTrue(base.withStatus(TaskStatus.CANCELLED).canResume)
        assertFalse(base.withStatus(TaskStatus.RUNNING).canResume)
        assertFalse(base.withStatus(TaskStatus.COMPLETED).canResume)
        assertFalse(base.copy(resumable = false).withStatus(TaskStatus.PAUSED).canResume)
    }

    @Test
    fun finishedStatesAreTerminal() {
        for (status in listOf(TaskStatus.COMPLETED, TaskStatus.FAILED, TaskStatus.CANCELLED)) {
            assertTrue(exportTask().withStatus(status).isFinished, status.name)
        }
        for (status in listOf(TaskStatus.PENDING, TaskStatus.RUNNING, TaskStatus.PAUSED)) {
            assertFalse(exportTask().withStatus(status).isFinished, status.name)
        }
    }

    @Test
    fun failedStagesAreListed() {
        val task = exportTask()
            .withStage(DataType.SMS.key) { it.copy(status = TaskStageStatus.FAILED, detail = "权限被拒绝") }
            .withStage(DataType.CALL_LOGS.key) { it.copy(status = TaskStageStatus.CANCELLED) }
        assertEquals(listOf(DataType.SMS.key), task.failedStages.map { it.key })
        assertEquals("权限被拒绝", task.failedStages.first().detail)
        assertEquals(0, task.finishedStages)
    }

    @Test
    fun emptyStageListHasZeroFraction() {
        val task = BackupTask(id = "empty", kind = TaskKind.EXPORT)
        assertEquals(0, task.totalStages)
        assertEquals(0f, task.fraction)
        assertFalse(task.canResume)
    }

    @Test
    fun restoreTaskHasSingleContactsStage() {
        val task = BackupTask.restore("restore-1", 12, createdAt)
        assertEquals(TaskKind.RESTORE, task.kind)
        assertEquals(1, task.totalStages)
        assertEquals(12, task.stage(BackupTask.STAGE_RESTORE_CONTACTS)?.count)
        assertEquals("写入联系人", task.stages.first().label)
        assertEquals("恢复任务", task.title)
    }

    @Test
    fun stageLabelsCoverAllTypes() {
        assertEquals("读取联系人", BackupTask.stageLabel(DataType.CONTACTS))
        assertEquals("读取短信", BackupTask.stageLabel(DataType.SMS))
        assertEquals("读取通话记录", BackupTask.stageLabel(DataType.CALL_LOGS))
        assertEquals("读取日历事件", BackupTask.stageLabel(DataType.CALENDAR))
    }
}

package com.zenkit.backup.domain

/** 任务类型：导出备份或恢复联系人。 */
enum class TaskKind {
    EXPORT,
    RESTORE,
}

/** 任务整体状态。 */
enum class TaskStatus {
    PENDING,
    RUNNING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED,
}

/** 任务内单个阶段的状态。 */
enum class TaskStageStatus {
    PENDING,
    RUNNING,
    DONE,

    /** 该阶段在续传时校验通过并直接复用，无需重新读取。 */
    REUSED,
    FAILED,
    CANCELLED,
}

/** 任务阶段：导出时对应一类数据的读取与打包步骤，恢复时对应联系人写入。 */
data class TaskStage(
    val key: String,
    val label: String,
    val status: TaskStageStatus = TaskStageStatus.PENDING,
    val count: Int = 0,
    val bytes: Long = 0L,
    val detail: String = "",
) {
    val finished: Boolean get() = status == TaskStageStatus.DONE || status == TaskStageStatus.REUSED
}

/**
 * 可管理的备份 / 恢复任务：记录整体状态与各阶段进度，供界面展示进度、
 * 已完成 / 失败 / 取消状态，并支持中断后续传。
 */
data class BackupTask(
    val id: String,
    val kind: TaskKind,
    val status: TaskStatus = TaskStatus.PENDING,
    val stages: List<TaskStage> = emptyList(),
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val title: String = "",
    val message: String = "",
    /** 是否保留可续传的状态（导出检查点、恢复日志）。 */
    val resumable: Boolean = false,
) {
    val totalStages: Int get() = stages.size

    val finishedStages: Int get() = stages.count { it.finished }

    val reusedStages: Int get() = stages.count { it.status == TaskStageStatus.REUSED }

    val failedStages: List<TaskStage> get() = stages.filter { it.status == TaskStageStatus.FAILED }

    val fraction: Float get() = if (stages.isEmpty()) 0f else finishedStages.toFloat() / stages.size.toFloat()

    val isRunning: Boolean get() = status == TaskStatus.RUNNING

    val isFinished: Boolean
        get() = status == TaskStatus.COMPLETED || status == TaskStatus.FAILED || status == TaskStatus.CANCELLED

    val canResume: Boolean
        get() = resumable &&
            (status == TaskStatus.PAUSED || status == TaskStatus.FAILED || status == TaskStatus.CANCELLED)

    fun stage(key: String): TaskStage? = stages.firstOrNull { it.key == key }

    fun withStage(key: String, transform: (TaskStage) -> TaskStage): BackupTask =
        copy(stages = stages.map { if (it.key == key) transform(it) else it })

    fun withStatus(status: TaskStatus, message: String = this.message, updatedAt: Long = this.updatedAt): BackupTask =
        copy(status = status, message = message, updatedAt = updatedAt)

    companion object {
        const val STAGE_PACKING = "packing"
        const val STAGE_SAVING = "saving"
        const val STAGE_RESTORE_CONTACTS = "restore-contacts"

        fun stageLabel(type: DataType): String = when (type) {
            DataType.CONTACTS -> "读取联系人"
            DataType.SMS -> "读取短信"
            DataType.CALL_LOGS -> "读取通话记录"
            DataType.CALENDAR -> "读取日历事件"
            DataType.MEDIA -> "读取照片 / 视频"
        }

        /** 按勾选项生成导出任务阶段：每类选中数据一个读取阶段，另有打包与保存。 */
        fun export(
            id: String,
            selection: BackupSelection,
            createdAt: Long,
            title: String = "备份任务",
        ): BackupTask {
            val stages = buildList {
                for (type in DataType.entries) {
                    if (selection.isSelected(type)) add(TaskStage(type.key, stageLabel(type)))
                }
                add(TaskStage(STAGE_PACKING, "生成清单与校验和"))
                add(TaskStage(STAGE_SAVING, "写入备份文件"))
            }
            return BackupTask(
                id = id,
                kind = TaskKind.EXPORT,
                status = TaskStatus.PENDING,
                stages = stages,
                createdAt = createdAt,
                updatedAt = createdAt,
                title = title,
            )
        }

        fun restore(id: String, total: Int, createdAt: Long, title: String = "恢复任务"): BackupTask = BackupTask(
            id = id,
            kind = TaskKind.RESTORE,
            status = TaskStatus.PENDING,
            stages = listOf(TaskStage(STAGE_RESTORE_CONTACTS, "写入联系人", count = total)),
            createdAt = createdAt,
            updatedAt = createdAt,
            title = title,
        )
    }
}

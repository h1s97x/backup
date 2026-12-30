package com.zenkit.backup.domain

/**
 * 任务化恢复请求：按预演计划执行，逐条记录结果并采集回滚日志。
 * [journal] 非空时表示续跑（未处理条目继续）或重试失败项（[retryFailedOnly] 为 true 时只处理失败项）。
 */
data class RestoreTaskRequest(
    val contacts: List<ContactRecord>,
    val options: RestoreOptions = RestoreOptions(),
    val journal: RestoreJournal? = null,
    val undoLog: RestoreUndoLog = RestoreUndoLog(),
    val retryFailedOnly: Boolean = false,
    val onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    val onCheckpoint: (RestoreJournal, RestoreUndoLog) -> Unit = { _, _ -> },
    val isCancelled: () -> Boolean = { false },
)

/** 任务化恢复结果：汇总、逐条日志与回滚日志。 */
data class RestoreTaskResult(
    val summary: RestoreSummary,
    val journal: RestoreJournal,
    val undoLog: RestoreUndoLog,
) {
    val rollbackAvailable: Boolean get() = undoLog.entries.isNotEmpty()

    val retryableCount: Int get() = journal.retryableCount

    val pendingCount: Int get() = journal.pendingIndices.size
}

/** 最近一次恢复任务的持久化状态（用于续跑、重试失败项与回滚）。 */
data class RestoreTaskState(
    val backupId: String,
    val fileName: String,
    val strategy: RestoreStrategy,
    val journal: RestoreJournal,
    val undoLog: RestoreUndoLog,
    val updatedAt: Long,
) {
    val rollbackAvailable: Boolean get() = undoLog.entries.isNotEmpty()

    val retryableCount: Int get() = journal.retryableCount

    val pendingCount: Int get() = journal.pendingIndices.size
}

/** 恢复任务状态持久化。 */
interface RestoreTaskStore {
    fun load(): RestoreTaskState?

    fun save(state: RestoreTaskState)

    fun clear()
}

/** 恢复任务状态 JSON 编解码（MiniJson），异常或被篡改的内容一律视为没有记录。 */
object RestoreTaskCodec {
    const val VERSION = 1

    fun encode(state: RestoreTaskState): String = MiniJson.stringify(
        linkedMapOf(
            "version" to VERSION,
            "backupId" to state.backupId,
            "fileName" to state.fileName,
            "strategy" to state.strategy.name,
            "journal" to RestoreJournalCodec.encode(state.journal),
            "undo" to RestoreUndoCodec.encode(state.undoLog),
            "updatedAt" to state.updatedAt,
        ),
    )

    fun decode(raw: String?): RestoreTaskState? {
        if (raw.isNullOrBlank()) return null
        val obj = MiniJson.parseObject(raw) ?: return null
        if (obj.int("version", 0) != VERSION) return null
        val journal = RestoreJournalCodec.decode(obj.obj("journal")) ?: return null
        val strategyName = obj.strOrNull("strategy")
        val strategy = RestoreStrategy.entries.firstOrNull { it.name == strategyName }
            ?: RestoreStrategy.SKIP_EXISTING
        return RestoreTaskState(
            backupId = obj.str("backupId"),
            fileName = obj.str("fileName"),
            strategy = strategy,
            journal = journal,
            undoLog = RestoreUndoCodec.decode(obj.obj("undo")),
            updatedAt = obj.long("updatedAt", 0L),
        )
    }
}

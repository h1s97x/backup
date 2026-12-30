package com.zenkit.backup.domain

/** 本次恢复新增的数据行（回滚时删除）。 */
data class UndoRowInsert(
    val rowId: Long,
    val mimeType: String,
)

/** 本次恢复更新过的数据行及其原值（回滚时还原）。 */
data class UndoRowUpdate(
    val rowId: Long,
    val mimeType: String,
    val previous: Map<String, String?>,
)

/** 单个联系人的回滚记录。 */
sealed interface UndoEntry {
    val rawId: Long
    val label: String

    /** 本次恢复新增的联系人：回滚时整条 RawContact 删除。 */
    data class InsertedContact(
        override val rawId: Long,
        override val label: String,
    ) : UndoEntry

    /** 本次恢复更新过的联系人：回滚时删除新增行并还原被更新的行。 */
    data class UpdatedContact(
        override val rawId: Long,
        override val label: String,
        val rowUpdates: List<UndoRowUpdate> = emptyList(),
        val rowInserts: List<UndoRowInsert> = emptyList(),
    ) : UndoEntry
}

/** 恢复回滚日志：只记录本应用本次写入的内容，回滚时按相反顺序撤销。 */
data class RestoreUndoLog(
    val entries: List<UndoEntry> = emptyList(),
    val createdAt: Long = 0L,
) {
    val isEmpty: Boolean get() = entries.isEmpty()

    val size: Int get() = entries.size

    val insertedContacts: Int get() = entries.count { it is UndoEntry.InsertedContact }

    val updatedContacts: Int get() = entries.count { it is UndoEntry.UpdatedContact }

    fun plus(entry: UndoEntry): RestoreUndoLog = copy(entries = entries + entry)
}

/** 回滚操作。 */
sealed interface RollbackOp {
    val label: String

    data class DeleteRawContact(val rawId: Long, override val label: String) : RollbackOp

    data class DeleteRow(val rowId: Long, val mimeType: String, override val label: String) : RollbackOp

    data class UpdateRow(
        val rowId: Long,
        val mimeType: String,
        val values: Map<String, String?>,
        override val label: String,
    ) : RollbackOp
}

/** 回滚计划：逆序回放，先撤销后写入的条目，避免依赖顺序出错。 */
object RestoreRollbackPlanner {

    fun plan(log: RestoreUndoLog): List<RollbackOp> = buildList {
        for (entry in log.entries.asReversed()) {
            when (entry) {
                is UndoEntry.InsertedContact -> add(RollbackOp.DeleteRawContact(entry.rawId, entry.label))
                is UndoEntry.UpdatedContact -> {
                    for (insert in entry.rowInserts.asReversed()) {
                        add(RollbackOp.DeleteRow(insert.rowId, insert.mimeType, entry.label))
                    }
                    for (update in entry.rowUpdates.asReversed()) {
                        add(RollbackOp.UpdateRow(update.rowId, update.mimeType, update.previous, entry.label))
                    }
                }
            }
        }
    }
}

/** 回滚执行结果。 */
data class RollbackSummary(
    val removedContacts: Int = 0,
    val revertedRows: Int = 0,
    val removedRows: Int = 0,
    val failed: Int = 0,
    val failures: List<String> = emptyList(),
    val supported: Boolean = true,
    val message: String = "",
) {
    val total: Int get() = removedContacts + revertedRows + removedRows

    val succeeded: Boolean get() = failed == 0
}

/** 回滚日志 JSON 编解码（MiniJson）。 */
object RestoreUndoCodec {

    fun encode(log: RestoreUndoLog): Map<String, Any?> = linkedMapOf(
        "createdAt" to log.createdAt,
        "entries" to log.entries.map { entry ->
            when (entry) {
                is UndoEntry.InsertedContact -> linkedMapOf(
                    "kind" to KIND_INSERT,
                    "rawId" to entry.rawId,
                    "label" to entry.label,
                )
                is UndoEntry.UpdatedContact -> linkedMapOf(
                    "kind" to KIND_UPDATE,
                    "rawId" to entry.rawId,
                    "label" to entry.label,
                    "rowUpdates" to entry.rowUpdates.map { update ->
                        linkedMapOf(
                            "rowId" to update.rowId,
                            "mimeType" to update.mimeType,
                            "previous" to update.previous,
                        )
                    },
                    "rowInserts" to entry.rowInserts.map { insert ->
                        linkedMapOf(
                            "rowId" to insert.rowId,
                            "mimeType" to insert.mimeType,
                        )
                    },
                )
            }
        },
    )

    fun decode(obj: Map<String, Any?>?): RestoreUndoLog {
        if (obj == null) return RestoreUndoLog()
        val entries = mutableListOf<UndoEntry>()
        for (item in obj.objects("entries")) {
            val rawId = item.long("rawId", -1L)
            if (rawId <= 0L) continue
            val label = item.str("label")
            when (item.str("kind")) {
                KIND_INSERT -> entries.add(UndoEntry.InsertedContact(rawId, label))
                KIND_UPDATE -> {
                    val rowUpdates = mutableListOf<UndoRowUpdate>()
                    for (update in item.objects("rowUpdates")) {
                        val rowId = update.long("rowId", -1L)
                        val mimeType = update.str("mimeType")
                        if (rowId <= 0L || mimeType.isBlank()) continue
                        val previous = LinkedHashMap<String, String?>()
                        val previousObj = update.obj("previous")
                        if (previousObj != null) {
                            for ((key, value) in previousObj) {
                                if (value == null || value is String) previous[key] = value as String?
                            }
                        }
                        rowUpdates.add(UndoRowUpdate(rowId, mimeType, previous))
                    }
                    val rowInserts = mutableListOf<UndoRowInsert>()
                    for (insert in item.objects("rowInserts")) {
                        val rowId = insert.long("rowId", -1L)
                        val mimeType = insert.str("mimeType")
                        if (rowId <= 0L || mimeType.isBlank()) continue
                        rowInserts.add(UndoRowInsert(rowId, mimeType))
                    }
                    entries.add(UndoEntry.UpdatedContact(rawId, label, rowUpdates, rowInserts))
                }
            }
        }
        return RestoreUndoLog(entries, obj.long("createdAt", 0L))
    }

    private const val KIND_INSERT = "insert"
    private const val KIND_UPDATE = "update"
}

package com.zenkit.backup.domain

import java.io.File

/** 已完成读取并暂存的单个数据类型条目，用于中断后续传时校验复用。 */
data class ExportStageEntry(
    val type: DataType,
    val count: Int,
    val bytes: Long,
    val sha256: String,
    val fileName: String,
)

/**
 * 导出检查点：记录某次导出任务已完成的条目（数量、大小、SHA-256 与暂存文件名）。
 * 中断（取消 / 失败 / 进程被回收）后再次导出时，校验通过的条目直接复用，其余重新读取。
 */
data class ExportCheckpoint(
    val taskId: String,
    val selection: BackupSelection,
    val createdAt: Long,
    val updatedAt: Long,
    val entries: Map<DataType, ExportStageEntry> = emptyMap(),
    val status: TaskStatus = TaskStatus.RUNNING,
) {
    fun entry(type: DataType): ExportStageEntry? = entries[type]

    fun withEntry(entry: ExportStageEntry, updatedAt: Long): ExportCheckpoint =
        copy(entries = entries + (entry.type to entry), updatedAt = updatedAt)

    fun withoutType(type: DataType, updatedAt: Long): ExportCheckpoint =
        copy(entries = entries - type, updatedAt = updatedAt)

    fun withStatus(status: TaskStatus, updatedAt: Long): ExportCheckpoint =
        copy(status = status, updatedAt = updatedAt)

    /** 勾选项必须与中断时完全一致，避免把旧勾选的数据混进新备份。 */
    fun matches(selection: BackupSelection): Boolean = this.selection == selection

    val completedTypes: Set<DataType> get() = entries.keys
}

/** 导出检查点持久化与暂存文件校验。 */
interface ExportCheckpointStore {
    fun load(): ExportCheckpoint?

    fun save(checkpoint: ExportCheckpoint)

    /** 清除检查点与全部续传暂存文件。 */
    fun clear()

    /** 暂存文件是否仍存在，且大小与 SHA-256 与记录一致。 */
    fun verify(entry: ExportStageEntry): Boolean

    /** 暂存文件路径，文件不存在时返回 null。 */
    fun resolve(entry: ExportStageEntry): File?

    /** 暂存目录。 */
    fun spoolDir(): File
}

/** 续传决策：仅当勾选项一致且暂存条目校验通过时才复用。 */
object ExportResume {

    fun reusable(
        checkpoint: ExportCheckpoint?,
        selection: BackupSelection,
        verified: (ExportStageEntry) -> Boolean,
    ): Map<DataType, ExportStageEntry> {
        if (checkpoint == null || !checkpoint.matches(selection)) return emptyMap()
        val result = LinkedHashMap<DataType, ExportStageEntry>()
        for (type in DataType.entries) {
            if (!selection.isSelected(type)) continue
            val entry = checkpoint.entry(type) ?: continue
            if (verified(entry)) result[type] = entry
        }
        return result
    }
}

/** 检查点 JSON 编解码（MiniJson），异常或被篡改的内容一律视为没有检查点。 */
object ExportCheckpointCodec {
    const val VERSION = 1

    private const val MAX_FILE_NAME_LENGTH = 128

    fun isSafeFileName(name: String): Boolean =
        name.isNotBlank() &&
            name.length <= MAX_FILE_NAME_LENGTH &&
            !name.contains('/') &&
            !name.contains('\\') &&
            name != "." &&
            name != ".."

    fun encode(checkpoint: ExportCheckpoint): String = MiniJson.stringify(
        linkedMapOf(
            "version" to VERSION,
            "taskId" to checkpoint.taskId,
            "createdAt" to checkpoint.createdAt,
            "updatedAt" to checkpoint.updatedAt,
            "status" to checkpoint.status.name,
            "selection" to linkedMapOf(
                "contacts" to checkpoint.selection.contacts,
                "sms" to checkpoint.selection.sms,
                "callLogs" to checkpoint.selection.callLogs,
                "calendar" to checkpoint.selection.calendar,
                "media" to checkpoint.selection.media,
            ),
            "entries" to DataType.entries.mapNotNull { checkpoint.entries[it] }.map { entry ->
                linkedMapOf(
                    "type" to entry.type.key,
                    "count" to entry.count,
                    "bytes" to entry.bytes,
                    "sha256" to entry.sha256,
                    "fileName" to entry.fileName,
                )
            },
        ),
    )

    fun decode(raw: String?): ExportCheckpoint? {
        if (raw.isNullOrBlank()) return null
        val obj = MiniJson.parseObject(raw) ?: return null
        if (obj.int("version", 0) != VERSION) return null
        val taskId = obj.strOrNull("taskId")?.takeIf { it.isNotBlank() } ?: return null
        val selectionObj = obj.obj("selection") ?: return null
        val selection = BackupSelection(
            contacts = selectionObj.bool("contacts", true),
            sms = selectionObj.bool("sms", true),
            callLogs = selectionObj.bool("callLogs", true),
            calendar = selectionObj.bool("calendar", true),
            // 旧检查点没有 media 键：按默认「不勾选照片 / 视频」解码，保持向后兼容。
            media = selectionObj.bool("media", false),
        )
        val entries = LinkedHashMap<DataType, ExportStageEntry>()
        for (item in obj.objects("entries")) {
            val type = DataType.fromKey(item.str("type")) ?: continue
            val fileName = item.str("fileName")
            val sha256 = item.str("sha256")
            if (!isSafeFileName(fileName) || !isSha256Hex(sha256)) continue
            val count = item.int("count", -1)
            val bytes = item.long("bytes", -1L)
            if (count < 0 || bytes < 0L) continue
            entries[type] = ExportStageEntry(type, count, bytes, sha256, fileName)
        }
        val statusName = obj.strOrNull("status")
        val status = TaskStatus.entries.firstOrNull { it.name == statusName } ?: TaskStatus.RUNNING
        return ExportCheckpoint(
            taskId = taskId,
            selection = selection,
            createdAt = obj.long("createdAt", 0L),
            updatedAt = obj.long("updatedAt", 0L),
            entries = entries,
            status = status,
        )
    }

    private fun isSha256Hex(value: String): Boolean =
        value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }
}

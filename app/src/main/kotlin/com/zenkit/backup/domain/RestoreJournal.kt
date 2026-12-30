package com.zenkit.backup.domain

/** 恢复任务中单个条目的处理结果。 */
enum class RestoreItemStatus {
    PENDING,
    ADDED,
    UPDATED,
    SKIPPED,
    FAILED,
}

data class RestoreItemOutcome(
    val status: RestoreItemStatus,
    val message: String = "",
)

/**
 * 恢复任务日志：逐条记录处理结果，支持中断后续跑（未处理条目继续）
 * 与失败项单独重试（不丢已完成部分）。
 */
data class RestoreJournal(
    val total: Int,
    val outcomes: Map<Int, RestoreItemOutcome> = emptyMap(),
) {
    fun statusOf(index: Int): RestoreItemStatus = outcomes[index]?.status ?: RestoreItemStatus.PENDING

    fun messageOf(index: Int): String = outcomes[index]?.message.orEmpty()

    fun record(index: Int, status: RestoreItemStatus, message: String = ""): RestoreJournal =
        if (index !in 0 until total) {
            this
        } else {
            copy(outcomes = outcomes + (index to RestoreItemOutcome(status, message)))
        }

    /** 把某个条体重置为未处理（重试失败项时使用）。 */
    fun reset(index: Int): RestoreJournal = copy(outcomes = outcomes - index)

    val pendingIndices: List<Int>
        get() = (0 until total).filter { statusOf(it) == RestoreItemStatus.PENDING }

    val failedIndices: List<Int>
        get() = (0 until total).filter { statusOf(it) == RestoreItemStatus.FAILED }

    val addedCount: Int get() = count(RestoreItemStatus.ADDED)

    val updatedCount: Int get() = count(RestoreItemStatus.UPDATED)

    val skippedCount: Int get() = count(RestoreItemStatus.SKIPPED)

    val failedCount: Int get() = count(RestoreItemStatus.FAILED)

    val processedCount: Int
        get() = (0 until total).count { statusOf(it) != RestoreItemStatus.PENDING }

    val isComplete: Boolean get() = processedCount == total

    val retryableCount: Int get() = failedIndices.size

    fun summary(cancelled: Boolean = false, maxFailures: Int = 20): RestoreSummary = RestoreSummary(
        total = total,
        succeeded = addedCount,
        failed = failedCount,
        failures = failedIndices.take(maxFailures).map { index ->
            messageOf(index).ifBlank { "联系人 #${index + 1}: 恢复失败" }
        },
        skipped = skippedCount,
        updated = updatedCount,
        cancelled = cancelled,
    )

    private fun count(status: RestoreItemStatus): Int = (0 until total).count { statusOf(it) == status }

    companion object {
        fun fresh(total: Int): RestoreJournal = RestoreJournal(total.coerceAtLeast(0))
    }
}

/** 恢复日志 JSON 编解码（MiniJson）。 */
object RestoreJournalCodec {

    fun encode(journal: RestoreJournal): Map<String, Any?> = linkedMapOf(
        "total" to journal.total,
        "outcomes" to journal.outcomes.entries.sortedBy { it.key }.map { (index, outcome) ->
            linkedMapOf(
                "index" to index,
                "status" to outcome.status.name,
                "message" to outcome.message,
            )
        },
    )

    fun decode(obj: Map<String, Any?>?): RestoreJournal? {
        if (obj == null) return null
        val total = obj.int("total", -1)
        if (total < 0) return null
        val outcomes = LinkedHashMap<Int, RestoreItemOutcome>()
        for (item in obj.objects("outcomes")) {
            val index = item.int("index", -1)
            if (index !in 0 until total) continue
            val statusName = item.strOrNull("status")
            val status = RestoreItemStatus.entries.firstOrNull { it.name == statusName } ?: continue
            outcomes[index] = RestoreItemOutcome(status, item.str("message"))
        }
        return RestoreJournal(total, outcomes)
    }
}

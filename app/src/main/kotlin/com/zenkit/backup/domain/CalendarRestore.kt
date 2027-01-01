package com.zenkit.backup.domain

/**
 * 日历事件写回目标（系统日历 Provider）。
 * [exists] 为 true 表示本机已存在同一事件，本次跳过；[insert] 失败时抛出异常，由上层记为失败项。
 */
interface CalendarRestoreSink {
    fun exists(event: CalendarEventRecord): Boolean

    fun insert(event: CalendarEventRecord)
}

/**
 * 日历事件恢复：逐条写入、按内容判重跳过，支持进度上报与取消。
 * 与照片 / 视频一样走独立通道，本版本不纳入联系人的预演 / 失败重试 / 回滚体系；
 * 中断后重新执行时，已写入的事件会被判重跳过，天然可续跑。
 */
object CalendarRestore {
    private const val MAX_FAILURES = 20

    fun restore(
        events: List<CalendarEventRecord>,
        sink: CalendarRestoreSink,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false },
    ): RestoreSummary {
        val total = events.size
        if (total == 0) return RestoreSummary(0, 0, 0)
        var succeeded = 0
        var skipped = 0
        var failed = 0
        var processed = 0
        val failures = mutableListOf<String>()
        for (event in events) {
            if (isCancelled()) {
                return RestoreSummary(total, succeeded, failed, failures, skipped, cancelled = true)
            }
            if (sink.exists(event)) {
                skipped++
            } else {
                try {
                    sink.insert(event)
                    succeeded++
                } catch (e: SecurityException) {
                    throw e
                } catch (e: Exception) {
                    failed++
                    if (failures.size < MAX_FAILURES) {
                        val title = event.title.ifBlank { "未命名事件" }
                        failures.add("写入日历事件失败（$title）：${e.message ?: "未知错误"}")
                    }
                }
            }
            processed++
            onProgress(processed, total)
        }
        return RestoreSummary(total, succeeded, failed, failures, skipped)
    }
}

package com.zenkit.backup.data

import com.zenkit.backup.domain.RestoreTaskCodec
import com.zenkit.backup.domain.RestoreTaskState
import com.zenkit.backup.domain.RestoreTaskStore

/**
 * 恢复任务状态的本机实现：逐条日志与回滚日志写入 [KeyValueStore]。
 * 只保留最近一次恢复的记录，用于续跑、失败项重试与回滚。
 */
class PreferencesRestoreTaskStore(private val state: KeyValueStore) : RestoreTaskStore {

    override fun load(): RestoreTaskState? = RestoreTaskCodec.decode(state.getString(KEY))

    override fun save(state: RestoreTaskState) {
        this.state.putString(KEY, RestoreTaskCodec.encode(state))
    }

    override fun clear() {
        state.remove(KEY)
    }

    companion object {
        const val KEY = "restore_task_v1"
    }
}

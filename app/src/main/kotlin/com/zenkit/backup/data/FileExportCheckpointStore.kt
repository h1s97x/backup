package com.zenkit.backup.data

import com.zenkit.backup.domain.ExportCheckpoint
import com.zenkit.backup.domain.ExportCheckpointCodec
import com.zenkit.backup.domain.ExportCheckpointStore
import com.zenkit.backup.domain.ExportStageEntry
import java.io.File
import java.security.MessageDigest

/**
 * 导出检查点的本机实现：元数据写入 [KeyValueStore]，暂存文件放在 [spoolDir]。
 * 续传前逐个校验暂存文件大小与 SHA-256，校验不通过的一律重新读取。
 */
class FileExportCheckpointStore(
    private val spoolDir: File,
    private val state: KeyValueStore,
) : ExportCheckpointStore {

    override fun load(): ExportCheckpoint? = ExportCheckpointCodec.decode(state.getString(KEY))

    override fun save(checkpoint: ExportCheckpoint) {
        state.putString(KEY, ExportCheckpointCodec.encode(checkpoint))
    }

    override fun clear() {
        state.remove(KEY)
        spoolDir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.startsWith(PREFIX)) file.delete()
        }
    }

    override fun resolve(entry: ExportStageEntry): File? = File(spoolDir, entry.fileName).takeIf { it.isFile }

    override fun verify(entry: ExportStageEntry): Boolean {
        val file = resolve(entry) ?: return false
        if (file.length() != entry.bytes) return false
        return sha256Of(file) == entry.sha256
    }

    override fun spoolDir(): File = spoolDir

    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        val bytes = digest.digest()
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

    companion object {
        const val KEY = "export_checkpoint_v1"
        const val PREFIX = "resume-"
        private const val BUFFER_SIZE = 64 * 1024
        private val HEX = "0123456789abcdef".toCharArray()
    }
}

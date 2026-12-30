package com.zenkit.backup.data

import java.io.InputStream
import java.io.OutputStream

data class StoredBackupMeta(
    val id: String,
    val fileName: String,
    val sizeBytes: Long,
    val dateAddedMillis: Long,
)

data class OpenedBackup(
    val stream: InputStream,
    val sizeBytes: Long,
)

interface BackupFileStore {
    val locationLabel: String

    /**
     * 流式写入备份文件：把输出流交给 [write] 写入内容，返回后续可读取的 id（content:// URI 或绝对路径）。
     * 写入失败时由实现负责清理未完成的文件。
     */
    fun writeBackup(fileName: String, write: (OutputStream) -> Unit): String

    fun listBackups(): List<StoredBackupMeta>

    /** 以流方式打开备份文件；无法打开时返回 null，[OpenedBackup.sizeBytes] 未知时为负数。 */
    fun openBackup(id: String): OpenedBackup?

    fun readManifestBytes(id: String): ByteArray?

    fun resolveFileName(id: String): String

    /** 删除指定备份文件；文件不存在或系统拒绝时返回 false。 */
    fun deleteBackup(id: String): Boolean

    /** 重命名备份文件（仅改文件名，不改内容）；[newFileName] 需为合法的 .zenkitbak 名称。 */
    fun renameBackup(id: String, newFileName: String): Boolean

    /** 把备份文件内容复制到系统文件选择器返回的 [targetUri]（如 SD 卡、下载目录）；失败返回 false。 */
    fun copyToUri(id: String, targetUri: String): Boolean
}

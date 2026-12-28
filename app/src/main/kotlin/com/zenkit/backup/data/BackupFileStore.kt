package com.zenkit.backup.data

data class StoredBackupMeta(
    val id: String,
    val fileName: String,
    val sizeBytes: Long,
    val dateAddedMillis: Long,
)

interface BackupFileStore {
    val locationLabel: String

    /** 写入备份文件，返回后续可读取的 id（content:// URI 或绝对路径）。 */
    fun writeBackup(fileName: String, bytes: ByteArray): String

    fun listBackups(): List<StoredBackupMeta>

    fun readBytes(id: String, maxBytes: Int): ByteArray

    fun readManifestBytes(id: String): ByteArray?

    fun resolveFileName(id: String): String
}

package com.zenkit.backup.data

import android.content.Context
import android.os.Build
import android.os.Environment
import com.zenkit.backup.domain.BackupFiles
import com.zenkit.backup.domain.BackupFormat
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

class BackupTooLargeException : Exception("备份文件超过 64 MB 上限，当前版本暂不支持")

/**
 * 本地设置、权限与历史读取辅助（Android 实现）。
 */
class AndroidBackupFileStore(context: Context) : BackupFileStore {
    private val appContext = context.applicationContext

    private val contentResolver get() = appContext.contentResolver
    private val relativeDir: String = Environment.DIRECTORY_DOCUMENTS + "/" + BackupFiles.DIR_NAME + "/"
    private val legacyRelativeDir: String = Environment.DIRECTORY_DOCUMENTS + "/" + BackupFiles.LEGACY_DIR_NAME + "/"

    override val locationLabel: String
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) "文档/${BackupFiles.DIR_NAME}" else "应用专属文档/${BackupFiles.DIR_NAME}"

    override fun writeBackup(fileName: String, bytes: ByteArray): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            writeToMediaStore(fileName, bytes)
        } else {
            writeToLegacyDir(fileName, bytes)
        }
    }

    private fun writeToMediaStore(fileName: String, bytes: ByteArray): String {
        val collection = android.provider.MediaStore.Files.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
            put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
            put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(collection, values)
            ?: throw IOException("无法在文档目录创建备份文件")
        try {
            contentResolver.openOutputStream(uri, "w")?.use { it.write(bytes) }
                ?: throw IOException("无法写入备份文件")
            val done = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0)
            }
            contentResolver.update(uri, done, null, null)
        } catch (e: Exception) {
            try {
                contentResolver.delete(uri, null, null)
            } catch (_: Exception) {
                // 清理失败不覆盖原始错误
            }
            throw e
        }
        return uri.toString()
    }

    private fun writeToLegacyDir(fileName: String, bytes: ByteArray): String {
        val dir = docsDir(BackupFiles.DIR_NAME).apply { mkdirs() }
        val file = File(dir, fileName)
        file.writeBytes(bytes)
        return file.absolutePath
    }

    private fun docsDir(name: String): File {
        val base = appContext.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)
            ?: File(appContext.filesDir, "documents")
        return File(base, name)
    }

    override fun listBackups(): List<StoredBackupMeta> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) listFromMediaStore() else listFromLegacyDir()
    }

    private fun listFromMediaStore(): List<StoredBackupMeta> {
        val collection = android.provider.MediaStore.Files.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val projection = arrayOf(
            android.provider.MediaStore.MediaColumns._ID,
            android.provider.MediaStore.MediaColumns.DISPLAY_NAME,
            android.provider.MediaStore.MediaColumns.SIZE,
            android.provider.MediaStore.MediaColumns.DATE_ADDED,
            android.provider.MediaStore.MediaColumns.DATE_MODIFIED,
        )
        val result = mutableListOf<StoredBackupMeta>()
        // 同时列出新目录与旧版 ZenKitBackup 目录，保证旧备份仍可被读取与恢复。
        val selection = "(${android.provider.MediaStore.MediaColumns.RELATIVE_PATH} = ? OR " +
            "${android.provider.MediaStore.MediaColumns.RELATIVE_PATH} = ?) AND " +
            "${android.provider.MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"
        contentResolver.query(
            collection,
            projection,
            selection,
            arrayOf(relativeDir, legacyRelativeDir, "%${BackupFiles.EXTENSION}"),
            "${android.provider.MediaStore.MediaColumns.DATE_ADDED} DESC",
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(android.provider.MediaStore.MediaColumns._ID)
            val nameIndex = cursor.getColumnIndexOrThrow(android.provider.MediaStore.MediaColumns.DISPLAY_NAME)
            val sizeIndex = cursor.getColumnIndexOrThrow(android.provider.MediaStore.MediaColumns.SIZE)
            val addedIndex = cursor.getColumnIndexOrThrow(android.provider.MediaStore.MediaColumns.DATE_ADDED)
            val modifiedIndex = cursor.getColumnIndexOrThrow(android.provider.MediaStore.MediaColumns.DATE_MODIFIED)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameIndex) ?: continue
                val id = android.content.ContentUris.withAppendedId(collection, cursor.getLong(idIndex)).toString()
                val added = if (cursor.isNull(addedIndex)) 0L else cursor.getLong(addedIndex) * 1000L
                val modified = if (cursor.isNull(modifiedIndex)) 0L else cursor.getLong(modifiedIndex) * 1000L
                val size = if (cursor.isNull(sizeIndex)) 0L else cursor.getLong(sizeIndex)
                result.add(StoredBackupMeta(id = id, fileName = name, sizeBytes = size, dateAddedMillis = if (added > 0L) added else modified))
            }
        }
        return result
    }

    private fun listFromLegacyDir(): List<StoredBackupMeta> {
        // 新目录不存在时无需创建：仅列出已存在的目录，同时兼容读取旧版 ZenKitBackup 目录。
        val dirs = listOf(docsDir(BackupFiles.DIR_NAME), docsDir(BackupFiles.LEGACY_DIR_NAME))
        val metas = mutableListOf<StoredBackupMeta>()
        for (dir in dirs) {
            val files = dir.listFiles { file -> file.isFile && BackupFiles.isBackupFileName(file.name) } ?: continue
            files.mapTo(metas) { file ->
                StoredBackupMeta(
                    id = file.absolutePath,
                    fileName = file.name,
                    sizeBytes = file.length(),
                    dateAddedMillis = file.lastModified(),
                )
            }
        }
        return metas.sortedByDescending { it.dateAddedMillis }
    }

    override fun readBytes(id: String, maxBytes: Int): ByteArray {
        val stream = openStream(id) ?: throw IOException("无法读取备份文件")
        return stream.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > maxBytes) throw BackupTooLargeException()
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        }
    }

    private fun openStream(id: String): InputStream? {
        return if (id.startsWith("content://")) {
            contentResolver.openInputStream(android.net.Uri.parse(id))
        } else {
            val file = File(id)
            if (file.exists()) file.inputStream() else null
        }
    }

    override fun readManifestBytes(id: String): ByteArray? {
        return try {
            openStream(id)?.use { BackupFormat.extractManifestBytes(it) }
        } catch (_: Exception) {
            null
        }
    }

    override fun resolveFileName(id: String): String {
        if (id.startsWith("content://")) {
            val uri = android.net.Uri.parse(id)
            try {
                val projection = arrayOf(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, android.provider.OpenableColumns.DISPLAY_NAME)
                for (column in projection) {
                    val name = contentResolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    }
                    if (!name.isNullOrBlank()) return name
                }
            } catch (_: Exception) {
                // 系统文件选择器 URI 可能不支持查询，回退到默认名称
            }
            return "备份文件.zenkitbak"
        }
        return File(id).name.ifBlank { "备份文件.zenkitbak" }
    }

    override fun deleteBackup(id: String): Boolean {
        return try {
            if (id.startsWith("content://")) {
                contentResolver.delete(android.net.Uri.parse(id), null, null) > 0
            } else {
                val file = File(id)
                file.exists() && file.delete()
            }
        } catch (_: Exception) {
            false
        }
    }

    override fun renameBackup(id: String, newFileName: String): Boolean {
        if (!BackupFiles.isBackupFileName(newFileName)) return false
        return try {
            if (id.startsWith("content://")) {
                if (resolveFileName(id) == newFileName) return true
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, newFileName)
                }
                contentResolver.update(android.net.Uri.parse(id), values, null, null) > 0
            } else {
                val file = File(id)
                if (!file.exists()) return false
                if (file.name == newFileName) return true
                val target = File(file.parentFile, newFileName)
                if (target.exists()) return false
                file.renameTo(target)
            }
        } catch (_: Exception) {
            false
        }
    }

    override fun copyToUri(id: String, targetUri: String): Boolean {
        return try {
            val bytes = readBytes(id, BackupFormat.MAX_ARCHIVE_BYTES)
            val out = contentResolver.openOutputStream(android.net.Uri.parse(targetUri), "wt")
                ?: return false
            out.use { stream ->
                stream.write(bytes)
                stream.flush()
            }
            true
        } catch (_: Exception) {
            false
        }
    }
}

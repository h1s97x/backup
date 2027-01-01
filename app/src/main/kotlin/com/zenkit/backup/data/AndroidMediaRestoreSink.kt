package com.zenkit.backup.data

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import com.zenkit.backup.domain.MediaDedupe
import com.zenkit.backup.domain.MediaKind
import com.zenkit.backup.domain.MediaPaths
import com.zenkit.backup.domain.MediaRecord
import com.zenkit.backup.domain.MediaRestoreSink
import com.zenkit.backup.domain.MediaWriteSession
import java.io.File
import java.io.IOException
import java.io.OutputStream

/**
 * 把照片 / 视频写回本机相册（Android 实现）。
 * Android 10+ 走 MediaStore 分区存储：先以 IS_PENDING=1 插入，流式写完再置 0 公开，
 * 失败或取消时删除半成品，不需要任何存储写入权限；
 * Android 8–9 写公共目录（ Pictures / Movies 或备份记录的相对目录），需要 WRITE_EXTERNAL_STORAGE，
 * 写完通知媒体扫描。同名同大小同目录的文件视为已存在并跳过，同名不同内容则另起文件名，绝不覆盖。
 */
class AndroidMediaRestoreSink(context: Context) : MediaRestoreSink {
    private val appContext = context.applicationContext
    private val resolver get() = appContext.contentResolver
    private val source = AndroidMediaAssetSource(appContext)
    private var existing: MutableSet<String>? = null

    override fun shouldRestore(record: MediaRecord): Boolean = MediaDedupe.key(record) !in existingKeys()

    override fun open(record: MediaRecord): MediaWriteSession =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStoreSession(record)
        } else {
            LegacyFileSession(record)
        }

    /** 本机已存在的媒体键集合：一次查询建好，写入成功后追加，避免逐条查询与重复写入。 */
    private fun existingKeys(): MutableSet<String> = existing ?: source.list()
        .map { MediaDedupe.key(it.displayName, it.sizeBytes, it.relativePath) }
        .toMutableSet()
        .also { existing = it }

    private fun deleteQuietly(uri: Uri) {
        try {
            resolver.delete(uri, null, null)
        } catch (_: Exception) {
            // 清理失败不覆盖原始错误
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private inner class MediaStoreSession(private val record: MediaRecord) : MediaWriteSession {
        private val collection: Uri = if (record.kind == MediaKind.VIDEO) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        private val uri: Uri
        override val output: OutputStream

        init {
            val name = MediaPaths.sanitizeName(record.displayName)
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeTypeOf(record))
                if (record.relativePath.isNotBlank()) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, record.relativePath)
                }
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val inserted = resolver.insert(collection, values)
                ?: throw IOException("无法在相册中创建 $name")
            uri = inserted
            val stream = try {
                resolver.openOutputStream(inserted, "w")
            } catch (e: Exception) {
                deleteQuietly(inserted)
                throw e
            }
            if (stream == null) {
                deleteQuietly(inserted)
                throw IOException("无法写入 $name")
            }
            output = stream
        }

        override fun commit() {
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            if (resolver.update(uri, done, null, null) <= 0) {
                throw IOException("无法公开 ${record.displayName}")
            }
            existingKeys().add(MediaDedupe.key(record))
        }

        override fun abort() {
            deleteQuietly(uri)
        }
    }

    private inner class LegacyFileSession(private val record: MediaRecord) : MediaWriteSession {
        private val target: File = run {
            val base = if (record.relativePath.isNotBlank()) {
                File(Environment.getExternalStorageDirectory(), record.relativePath)
            } else {
                Environment.getExternalStoragePublicDirectory(
                    if (record.kind == MediaKind.VIDEO) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES,
                )
            }
            if (!base.exists() && !base.mkdirs()) throw IOException("无法创建目录：${base.absolutePath}")
            uniqueFile(base, MediaPaths.sanitizeName(record.displayName))
        }
        override val output: OutputStream = target.outputStream()

        override fun commit() {
            MediaScannerConnection.scanFile(appContext, arrayOf(target.absolutePath), null, null)
            existingKeys().add(MediaDedupe.key(record))
        }

        override fun abort() {
            target.delete()
        }

        /** 同名文件已存在（内容不同）时另起名字，不覆盖本机照片。 */
        private fun uniqueFile(dir: File, name: String): File {
            val direct = File(dir, name)
            if (!direct.exists()) return direct
            val dot = name.lastIndexOf('.')
            val stem = if (dot > 0) name.substring(0, dot) else name
            val ext = if (dot > 0) name.substring(dot) else ""
            var index = 1
            while (index < MAX_SAME_NAME) {
                val candidate = File(dir, "$stem ($index)$ext")
                if (!candidate.exists()) return candidate
                index++
            }
            throw IOException("同名文件过多，无法写入 $name")
        }
    }

    private fun mimeTypeOf(record: MediaRecord): String =
        record.mimeType.ifBlank { if (record.kind == MediaKind.VIDEO) "video/mp4" else "image/jpeg" }

    private companion object {
        const val MAX_SAME_NAME = 1000
    }
}

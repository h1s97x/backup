package com.zenkit.backup.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.zenkit.backup.domain.DeviceMediaItem
import com.zenkit.backup.domain.MediaAssetSource
import com.zenkit.backup.domain.MediaDedupe
import com.zenkit.backup.domain.MediaKind
import com.zenkit.backup.domain.MediaPaths
import com.zenkit.backup.domain.MediaRecord
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

/**
 * 从 MediaStore 读取本机照片 / 视频（Android 实现）。
 * 分别查询图片与视频集合，兼容 Android 8–9（无 RELATIVE_PATH，用 _data 推导相对目录）
 * 与 Android 10+（分区存储，直接用 RELATIVE_PATH，并跳过其他应用尚未写完的 IS_PENDING 条目）。
 * 只读取元数据与原始字节流，不申请网络权限，也不修改设备上的任何媒体文件。
 */
class AndroidMediaAssetSource(context: Context) : MediaAssetSource {
    private val appContext = context.applicationContext
    private val resolver get() = appContext.contentResolver

    /** 一次导出内复用查询结果，避免逐个条目重新遍历 MediaStore。 */
    private var cached: List<DeviceMediaItem>? = null

    override fun list(): List<DeviceMediaItem> {
        val result = mutableListOf<DeviceMediaItem>()
        result += queryCollection(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, MediaKind.IMAGE)
        result += queryCollection(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, MediaKind.VIDEO)
        // 稳定排序：同一次备份重跑时条目顺序一致，归档内路径也一致。
        return result.sortedWith(
            compareBy({ it.relativePath }, { it.displayName }, { it.sizeBytes }),
        )
    }

    override fun openItem(item: DeviceMediaItem): InputStream =
        resolver.openInputStream(Uri.parse(item.sourceUri))
            ?: throw IOException("无法读取照片 / 视频：${item.displayName}")

    override fun openRecord(record: MediaRecord): InputStream? {
        val item = find(record) ?: run {
            // 缓存可能已过期（例如中断很久后续传）：重新查询一次再判定。
            cached = null
            find(record)
        } ?: return null
        return try {
            openItem(item)
        } catch (_: FileNotFoundException) {
            null
        }
    }

    /**
     * 按「同名 + 同大小 + 同目录」定位设备文件，修改时间一致者优先。
     * 内容是否真的发生变化由打包阶段的大小与 SHA-256 复核兜底，这里不额外拒绝。
     */
    private fun find(record: MediaRecord): DeviceMediaItem? {
        val key = MediaDedupe.key(record)
        val candidates = items().filter { MediaDedupe.key(it.displayName, it.sizeBytes, it.relativePath) == key }
        return candidates.firstOrNull { it.dateModifiedMillis == record.dateModifiedMillis }
            ?: candidates.firstOrNull()
    }

    private fun items(): List<DeviceMediaItem> = cached ?: list().also { cached = it }

    private fun queryCollection(collection: Uri, kind: String): List<DeviceMediaItem> {
        val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val projection = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.MIME_TYPE)
            add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.DATE_MODIFIED)
            if (modern) {
                add(MediaStore.MediaColumns.RELATIVE_PATH)
                add(MediaStore.MediaColumns.IS_PENDING)
            } else {
                add(MediaStore.MediaColumns.DATA)
            }
            if (kind == MediaKind.IMAGE) {
                add(MediaStore.MediaColumns.WIDTH)
                add(MediaStore.MediaColumns.HEIGHT)
            } else {
                add(MediaStore.Video.VideoColumns.DURATION)
            }
        }.toTypedArray()
        val sizeFilter = "${MediaStore.MediaColumns.SIZE} > 0"
        val selection = if (modern) "$sizeFilter AND ${MediaStore.MediaColumns.IS_PENDING} = 0" else sizeFilter
        val result = mutableListOf<DeviceMediaItem>()
        resolver.query(collection, projection, selection, null, "${MediaStore.MediaColumns._ID} ASC")?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val nameIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val mimeIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
            val sizeIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val modifiedIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
            val pathIndex = cursor.getColumnIndexOrThrow(
                if (modern) MediaStore.MediaColumns.RELATIVE_PATH else MediaStore.MediaColumns.DATA,
            )
            val widthIndex = if (kind == MediaKind.IMAGE) cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.WIDTH) else -1
            val heightIndex = if (kind == MediaKind.IMAGE) cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.HEIGHT) else -1
            val durationIndex = if (kind == MediaKind.IMAGE) -1 else cursor.getColumnIndexOrThrow(MediaStore.Video.VideoColumns.DURATION)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameIndex)?.takeIf { it.isNotBlank() } ?: continue
                val size = if (cursor.isNull(sizeIndex)) 0L else cursor.getLong(sizeIndex)
                if (size <= 0L) continue
                val rawPath = cursor.getString(pathIndex).orEmpty()
                result.add(
                    DeviceMediaItem(
                        displayName = name,
                        mimeType = cursor.getString(mimeIndex).orEmpty().ifEmpty { defaultMimeType(kind) },
                        sizeBytes = size,
                        relativePath = MediaPaths.sanitizeRelativePath(
                            if (modern) rawPath else legacyRelativePath(rawPath),
                        ),
                        dateModifiedMillis = if (cursor.isNull(modifiedIndex)) 0L else cursor.getLong(modifiedIndex) * 1000L,
                        width = if (widthIndex >= 0 && !cursor.isNull(widthIndex)) cursor.getInt(widthIndex) else 0,
                        height = if (heightIndex >= 0 && !cursor.isNull(heightIndex)) cursor.getInt(heightIndex) else 0,
                        durationMillis = if (durationIndex >= 0 && !cursor.isNull(durationIndex)) cursor.getLong(durationIndex) else 0L,
                        sourceUri = ContentUris.withAppendedId(collection, cursor.getLong(idIndex)).toString(),
                    ),
                )
            }
        }
        return result
    }

    private fun defaultMimeType(kind: String): String = if (kind == MediaKind.VIDEO) "video/mp4" else "image/jpeg"
}

/** Android 8–9 没有 RELATIVE_PATH：从 _data 绝对路径推导相对外部存储根目录的子目录。 */
internal fun legacyRelativePath(data: String): String {
    if (data.isBlank()) return ""
    val root = Environment.getExternalStorageDirectory().absolutePath.replace('\\', '/').trimEnd('/')
    val normalized = data.replace('\\', '/')
    val relative = if (normalized.startsWith("$root/")) normalized.substring(root.length + 1) else normalized.trimStart('/')
    val cut = relative.lastIndexOf('/')
    return if (cut <= 0) "" else relative.substring(0, cut)
}

package com.zenkit.backup.domain

import java.io.BufferedOutputStream
import java.io.BufferedWriter
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.Writer
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class BuiltArchive(
    val bytes: ByteArray,
    val manifest: BackupManifest,
    val checksumsText: String,
)

data class WrittenArchive(
    val manifest: BackupManifest,
    val checksumsText: String,
    val sizeBytes: Long,
    val checksum: String,
)

/**
 * 已提前生成并统计过的载荷条目（暂存文件 + 大小 + SHA-256 + 条目数）。
 * 用于中断后续传：校验通过的条目直接复用，不再重新读取设备数据。
 */
data class PreparedEntry(
    val type: DataType,
    val file: File,
    val sizeBytes: Long,
    val sha256: String,
    val count: Int,
)

sealed interface InspectOutcome {
    data class Success(val preview: ImportPreview) : InspectOutcome
    data class Failure(val message: String) : InspectOutcome

    /** 备份已加密，需要用户输入密码后重新校验。 */
    data object NeedsPassword : InspectOutcome
}

/** 照片 / 视频流式写回的结果。 */
sealed interface MediaStreamOutcome {
    data class Done(val summary: RestoreSummary) : MediaStreamOutcome
    data class Failure(val message: String) : MediaStreamOutcome

    /** 备份已加密，需要用户输入密码。 */
    data object NeedsPassword : MediaStreamOutcome
}

/**
 * .zenkitbak 归档格式（ZIP 容器）：
 * manifest.json（清单与统计）+ checksums.sha256（文件级校验）+ 可选载荷
 * contacts.vcf / sms.json / call_logs.json / calendar.json / media.json。
 *
 * v1 只含文本载荷；勾选照片 / 视频时写为 v2：额外包含 `media/` 目录下的二进制文件，
 * 由 media.json 索引声明每个文件的路径、大小与 SHA-256。v1 备份继续按原方式读写。
 *
 * 写入与读取均采用流式处理：写入时各载荷条目先流式生成到临时文件并计算大小 / SHA-256，
 * 再流式打包到目标输出；校验时文本条目逐条目流式展开到临时目录，照片 / 视频只流式计算
 * 校验值不落盘，不把整个归档读入内存。
 */
object BackupFormat {
    const val FORMAT = "zenkitbak"

    /** 纯文本载荷（联系人 / 短信 / 通话记录 / 日历）的格式版本。 */
    const val FORMAT_VERSION = 1

    /** 含照片 / 视频二进制载荷的格式版本。 */
    const val MEDIA_FORMAT_VERSION = 2

    /** 本版本可读取的最高格式版本。 */
    const val MAX_SUPPORTED_FORMAT_VERSION = MEDIA_FORMAT_VERSION

    const val APP_ID = "com.zenkit.backup"
    const val MANIFEST_ENTRY = "manifest.json"
    const val CHECKSUMS_ENTRY = "checksums.sha256"
    const val CONTACTS_ENTRY = "contacts.vcf"
    const val SMS_ENTRY = "sms.json"
    const val CALL_LOGS_ENTRY = "call_logs.json"
    const val CALENDAR_ENTRY = "calendar.json"
    const val MEDIA_ENTRY = "media.json"
    const val MEDIA_DIR = MediaPaths.DIR
    const val MAX_HISTORY_MANIFEST_BYTES = 512 * 1024
    const val MAX_CHECKSUMS_BYTES = 4 * 1024 * 1024

    /** 单个解压条目的安全上限（防压缩炸弹），不再沿用旧的 16 MB 限制。 */
    const val MAX_ENTRY_BYTES = 1L * 1024 * 1024 * 1024

    /** 一次校验中所有文本条目解压后的总体积安全上限。 */
    const val MAX_UNCOMPRESSED_BYTES = 4L * 1024 * 1024 * 1024

    /** media.json 索引的安全上限（只含元数据，不含二进制内容）。 */
    const val MAX_MEDIA_INDEX_BYTES = 16L * 1024 * 1024

    private const val HEX = "0123456789abcdef"
    private const val BUFFER_SIZE = 64 * 1024

    val payloadEntries: Map<String, DataType> = linkedMapOf(
        CONTACTS_ENTRY to DataType.CONTACTS,
        SMS_ENTRY to DataType.SMS,
        CALL_LOGS_ENTRY to DataType.CALL_LOGS,
        CALENDAR_ENTRY to DataType.CALENDAR,
        MEDIA_ENTRY to DataType.MEDIA,
    )

    fun entryName(type: DataType): String = when (type) {
        DataType.CONTACTS -> CONTACTS_ENTRY
        DataType.SMS -> SMS_ENTRY
        DataType.CALL_LOGS -> CALL_LOGS_ENTRY
        DataType.CALENDAR -> CALENDAR_ENTRY
        DataType.MEDIA -> MEDIA_ENTRY
    }

    fun sha256Hex(bytes: ByteArray): String =
        toHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    fun payloadDigest(files: List<ManifestFile>): String {
        val sb = StringBuilder()
        for (file in files) {
            sb.append(file.path).append(':').append(file.sha256).append('\n')
        }
        return sha256Hex(sb.toString().toByteArray(Charsets.UTF_8))
    }

    fun selectedCounts(payload: BackupPayload, selection: BackupSelection): BackupCounts = BackupCounts(
        contacts = if (selection.isSelected(DataType.CONTACTS)) payload.contacts.size else 0,
        sms = if (selection.isSelected(DataType.SMS)) payload.sms.size else 0,
        callLogs = if (selection.isSelected(DataType.CALL_LOGS)) payload.callLogs.size else 0,
        calendarEvents = if (selection.isSelected(DataType.CALENDAR)) payload.calendarEvents.size else 0,
        media = if (selection.isSelected(DataType.MEDIA)) payload.media.size else 0,
    )

    fun encodeContacts(contacts: List<ContactRecord>): ByteArray =
        VCardCodec.encode(contacts).toByteArray(Charsets.UTF_8)

    fun encodeSms(list: List<SmsRecord>): ByteArray =
        MiniJson.stringify(list.map(::smsRow)).toByteArray(Charsets.UTF_8)

    fun encodeCallLogs(list: List<CallLogRecord>): ByteArray =
        MiniJson.stringify(list.map(::callLogRow)).toByteArray(Charsets.UTF_8)

    fun encodeCalendarEvents(list: List<CalendarEventRecord>): ByteArray =
        MiniJson.stringify(list.map(::calendarRow)).toByteArray(Charsets.UTF_8)

    /** media.json：照片 / 视频索引（只含元数据，二进制内容在 `media/` 目录下）。 */
    fun encodeMediaIndex(list: List<MediaRecord>): ByteArray =
        MiniJson.stringify(list.map(::mediaRow)).toByteArray(Charsets.UTF_8)

    private fun mediaRow(it: MediaRecord): Map<String, Any?> = linkedMapOf(
        "path" to it.path,
        "name" to it.displayName,
        "kind" to it.kind,
        "mime" to it.mimeType,
        "bytes" to it.sizeBytes,
        "sha256" to it.sha256,
        "relativePath" to it.relativePath,
        "dateModified" to it.dateModifiedMillis,
        "width" to it.width,
        "height" to it.height,
        "duration" to it.durationMillis,
    )

    fun decodeMediaIndex(bytes: ByteArray): List<MediaRecord> {
        val array = MiniJson.parse(bytes.toString(Charsets.UTF_8)) as? List<*>
            ?: throw IllegalArgumentException("照片 / 视频索引不是数组")
        return array.map { row ->
            val map = row as? Map<*, *> ?: throw IllegalArgumentException("照片 / 视频索引条目格式无效")

            @Suppress("UNCHECKED_CAST")
            val obj = map as Map<String, Any?>
            val path = obj.str("path")
            val name = obj.str("name")
            val sha = obj.str("sha256").lowercase(Locale.ROOT)
            val size = obj.long("bytes", -1L)
            if (!MediaPaths.isAssetPath(path) || name.isBlank() || size < 0 || !isSha256Hex(sha)) {
                throw IllegalArgumentException("照片 / 视频索引条目无效：$path")
            }
            MediaRecord(
                path = path,
                displayName = name,
                kind = obj.str("kind").ifBlank { MediaKind.IMAGE },
                mimeType = obj.str("mime"),
                sizeBytes = size,
                sha256 = sha,
                relativePath = MediaPaths.sanitizeRelativePath(obj.str("relativePath")),
                dateModifiedMillis = obj.long("dateModified"),
                width = obj.int("width"),
                height = obj.int("height"),
                durationMillis = obj.long("duration"),
            )
        }
    }

    private fun smsRow(it: SmsRecord): Map<String, Any?> = linkedMapOf(
        "address" to it.address,
        "date" to it.date,
        "type" to it.type,
        "body" to it.body,
        "read" to it.read,
    )

    private fun callLogRow(it: CallLogRecord): Map<String, Any?> = linkedMapOf(
        "number" to it.number,
        "date" to it.date,
        "duration" to it.durationSeconds,
        "type" to it.type,
        "name" to it.name,
    )

    private fun calendarRow(it: CalendarEventRecord): Map<String, Any?> = linkedMapOf(
        "id" to it.id,
        "calendar" to it.calendarName,
        "title" to it.title,
        "start" to it.startMillis,
        "end" to it.endMillis,
        "allDay" to it.allDay,
        "timeZone" to it.timeZone,
        "rrule" to it.rrule,
        "location" to it.location,
        "description" to it.description,
        "organizer" to it.organizer,
    )

    fun decodeContacts(bytes: ByteArray): List<ContactRecord> =
        VCardCodec.parse(bytes.toString(Charsets.UTF_8))

    fun decodeSms(bytes: ByteArray): List<SmsRecord> {
        val array = MiniJson.parse(bytes.toString(Charsets.UTF_8)) as? List<*>
            ?: throw IllegalArgumentException("短信数据不是数组")
        return array.map { row ->
            val map = row as? Map<*, *> ?: throw IllegalArgumentException("短信条目格式无效")

            @Suppress("UNCHECKED_CAST")
            val obj = map as Map<String, Any?>
            SmsRecord(
                address = obj.str("address"),
                date = obj.long("date"),
                type = obj.int("type", 1),
                body = obj.str("body"),
                read = obj.bool("read", true),
            )
        }
    }

    fun decodeCallLogs(bytes: ByteArray): List<CallLogRecord> {
        val array = MiniJson.parse(bytes.toString(Charsets.UTF_8)) as? List<*>
            ?: throw IllegalArgumentException("通话记录数据不是数组")
        return array.map { row ->
            val map = row as? Map<*, *> ?: throw IllegalArgumentException("通话记录条目格式无效")

            @Suppress("UNCHECKED_CAST")
            val obj = map as Map<String, Any?>
            CallLogRecord(
                number = obj.str("number"),
                date = obj.long("date"),
                durationSeconds = obj.long("duration"),
                type = obj.int("type"),
                name = obj.str("name"),
            )
        }
    }

    fun decodeCalendarEvents(bytes: ByteArray): List<CalendarEventRecord> {
        val array = MiniJson.parse(bytes.toString(Charsets.UTF_8)) as? List<*>
            ?: throw IllegalArgumentException("日历数据不是数组")
        return array.map { row ->
            val map = row as? Map<*, *> ?: throw IllegalArgumentException("日历条目格式无效")

            @Suppress("UNCHECKED_CAST")
            val obj = map as Map<String, Any?>
            CalendarEventRecord(
                id = obj.long("id"),
                title = obj.str("title"),
                startMillis = obj.long("start"),
                endMillis = obj.long("end"),
                allDay = obj.bool("allDay"),
                timeZone = obj.str("timeZone"),
                rrule = obj.str("rrule"),
                location = obj.str("location"),
                description = obj.str("description"),
                organizer = obj.str("organizer"),
                calendarName = obj.str("calendar"),
            )
        }
    }

    fun encodeManifest(manifest: BackupManifest, pretty: Boolean = true): ByteArray {
        val root = linkedMapOf<String, Any?>(
            "format" to manifest.format,
            "formatVersion" to manifest.formatVersion,
            "app" to manifest.app,
            "appVersion" to manifest.appVersion,
            "createdAt" to manifest.createdAt,
            "device" to linkedMapOf(
                "manufacturer" to manifest.device.manufacturer,
                "model" to manifest.device.model,
                "sdkInt" to manifest.device.sdkInt,
            ),
            "counts" to linkedMapOf(
                "contacts" to manifest.counts.contacts,
                "sms" to manifest.counts.sms,
                "callLogs" to manifest.counts.callLogs,
                "calendarEvents" to manifest.counts.calendarEvents,
                "media" to manifest.counts.media,
                "total" to manifest.counts.total,
            ),
            "files" to manifest.files.map { file ->
                linkedMapOf(
                    "path" to file.path,
                    "type" to file.type.key,
                    "count" to file.count,
                    "bytes" to file.bytes,
                    "sha256" to file.sha256,
                )
            },
            "payloadSha256" to manifest.payloadSha256,
        )
        return MiniJson.stringify(root, pretty).toByteArray(Charsets.UTF_8)
    }

    fun parseManifest(bytes: ByteArray): BackupManifest? {
        if (bytes.size > MAX_HISTORY_MANIFEST_BYTES) return null
        val root = MiniJson.parseObject(bytes.toString(Charsets.UTF_8)) ?: return null
        val files = root.objects("files").map { file ->
            val type = DataType.fromKey(file.str("type")) ?: return null
            val path = file.str("path")
            val sha = file.str("sha256").lowercase(Locale.ROOT)
            val count = file.int("count", -1)
            val size = file.long("bytes", -1L)
            if (path.isBlank() || !isSha256Hex(sha) || count < 0 || size < 0) return null
            ManifestFile(path = path, type = type, count = count, bytes = size, sha256 = sha)
        }
        val countsObj = root.obj("counts") ?: return null
        val counts = BackupCounts(
            contacts = countsObj.int("contacts", 0).coerceAtLeast(0),
            sms = countsObj.int("sms", 0).coerceAtLeast(0),
            callLogs = countsObj.int("callLogs", 0).coerceAtLeast(0),
            calendarEvents = countsObj.int("calendarEvents", 0).coerceAtLeast(0),
            media = countsObj.int("media", 0).coerceAtLeast(0),
        )
        val deviceObj = root.obj("device") ?: emptyMap()
        val format = root.str("format")
        val version = root.int("formatVersion", 0)
        val createdAt = root.long("createdAt", 0L)
        val payloadSha = root.str("payloadSha256").lowercase(Locale.ROOT)
        if (format.isBlank() || createdAt <= 0L || !isSha256Hex(payloadSha)) return null
        return BackupManifest(
            format = format,
            formatVersion = version,
            app = root.str("app"),
            appVersion = root.str("appVersion"),
            createdAt = createdAt,
            device = DeviceInfo(
                manufacturer = deviceObj.str("manufacturer"),
                model = deviceObj.str("model"),
                sdkInt = deviceObj.int("sdkInt", 0),
            ),
            counts = counts,
            files = files,
            payloadSha256 = payloadSha,
        )
    }

    private fun isSha256Hex(value: String): Boolean =
        value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }

    /** 兼容旧调用：在内存中构建完整归档，内部同样走流式写入与临时文件暂存。 */
    fun buildArchive(request: BackupArchiveBuildRequest): BuiltArchive {
        val spoolDir = createTempSpoolDir()
        try {
            val out = ByteArrayOutputStream()
            val written = writeArchive(request, out, spoolDir)
            return BuiltArchive(out.toByteArray(), written.manifest, written.checksumsText)
        } finally {
            spoolDir.deleteRecursively()
        }
    }

    /**
     * 流式写入归档到 [output]（不会关闭 [output]）：
     * 1) 每个选中的载荷条目流式编码到 [spoolDir] 下的临时文件，同时统计字节数与 SHA-256；
     *    [prepared] 中校验可用的条目直接复用（不重新编码，也不删除调用方持有的暂存文件）；
     * 2) 由条目元数据生成 manifest.json 与 checksums.sha256；
     * 3) 按清单、校验、载荷顺序流式压缩写入 ZIP（[password] 非空时对整个 ZIP 流式加密并附 HMAC 标签），
     *    同步统计最终文件总大小与 SHA-256；
     * 4) 结束时删除本次新建的临时条目文件（复用的条目文件由调用方负责清理）。
     */
    fun writeArchive(
        request: BackupArchiveBuildRequest,
        output: OutputStream,
        spoolDir: File,
        password: String? = null,
        prepared: Map<DataType, PreparedEntry> = emptyMap(),
    ): WrittenArchive {
        if (password != null) {
            val error = BackupCrypto.validatePassword(password)
            if (error != null) throw IllegalArgumentException(error)
        }
        val payload = request.payload
        val mediaRecords = if (request.selection.isSelected(DataType.MEDIA)) payload.media else emptyList()
        val mediaSource = request.mediaSource
        if (mediaRecords.isNotEmpty() && mediaSource == null) {
            throw IllegalArgumentException("缺少照片 / 视频内容来源，无法写入备份")
        }
        for (record in mediaRecords) {
            if (!MediaPaths.isAssetPath(record.path)) {
                throw IllegalArgumentException("非法的照片 / 视频归档路径：${record.path}")
            }
        }
        val dir = preparedSpoolDir(spoolDir)
        val entries = LinkedHashMap<String, PreparedEntry>()
        val owned = mutableListOf<File>()
        val manifestFiles = mutableListOf<ManifestFile>()
        try {
            for (type in DataType.entries) {
                if (!request.selection.isSelected(type)) continue
                val reusable = prepared[type]?.takeIf {
                    it.type == type && it.file.isFile && it.file.length() == it.sizeBytes
                }
                val entry = reusable ?: prepareEntry(type, payload, dir).also { owned.add(it.file) }
                val path = entryName(type)
                entries[path] = entry
                manifestFiles.add(
                    ManifestFile(
                        path = path,
                        type = type,
                        count = entry.count,
                        bytes = entry.sizeBytes,
                        sha256 = entry.sha256,
                    ),
                )
            }
            val counts = BackupCounts(
                contacts = entries[CONTACTS_ENTRY]?.count ?: 0,
                sms = entries[SMS_ENTRY]?.count ?: 0,
                callLogs = entries[CALL_LOGS_ENTRY]?.count ?: 0,
                calendarEvents = entries[CALENDAR_ENTRY]?.count ?: 0,
                media = entries[MEDIA_ENTRY]?.count ?: 0,
            )
            val manifest = BackupManifest(
                format = FORMAT,
                formatVersion = if (mediaRecords.isEmpty()) FORMAT_VERSION else MEDIA_FORMAT_VERSION,
                app = APP_ID,
                appVersion = request.appVersion,
                createdAt = request.createdAt,
                device = request.device,
                counts = counts,
                files = manifestFiles,
                payloadSha256 = payloadDigest(manifestFiles),
            )
            val manifestBytes = encodeManifest(manifest, pretty = true)
            val checksums = buildString {
                for (file in manifestFiles) {
                    append(file.sha256).append("  ").append(file.path).append('\n')
                }
                for (record in mediaRecords) {
                    append(record.sha256).append("  ").append(record.path).append('\n')
                }
                append(sha256Hex(manifestBytes)).append("  ").append(MANIFEST_ENTRY).append('\n')
            }
            val archiveDigest = MessageDigest.getInstance("SHA-256")
            val archiveCounter = CountingDigestOutputStream(NonClosingOutputStream(output), archiveDigest)
            val sink: OutputStream = if (password != null) {
                BackupCrypto.beginSeal(archiveCounter, password)
            } else {
                archiveCounter
            }
            ZipOutputStream(BufferedOutputStream(sink, BUFFER_SIZE)).use { zip ->
                fun putBytes(name: String, data: ByteArray) {
                    val entry = ZipEntry(name)
                    entry.time = request.createdAt
                    zip.putNextEntry(entry)
                    zip.write(data)
                    zip.closeEntry()
                }
                putBytes(MANIFEST_ENTRY, manifestBytes)
                putBytes(CHECKSUMS_ENTRY, checksums.toByteArray(Charsets.UTF_8))
                for ((path, entry) in entries) {
                    val zipEntry = ZipEntry(path)
                    zipEntry.time = request.createdAt
                    zip.putNextEntry(zipEntry)
                    entry.file.inputStream().use { input ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            zip.write(buffer, 0, read)
                        }
                    }
                    zip.closeEntry()
                }
                // 照片 / 视频：按索引逐个流式写入，同时复核大小与 SHA-256 是否与读取阶段一致。
                for (record in mediaRecords) {
                    val source = mediaSource ?: throw IOException("缺少照片 / 视频内容来源")
                    val input = source.openRecord(record)
                        ?: throw IOException("设备上已找不到照片 / 视频：${record.displayName}，请放弃续传后重新备份")
                    val zipEntry = ZipEntry(record.path)
                    zipEntry.time = request.createdAt
                    zip.putNextEntry(zipEntry)
                    val digest = MessageDigest.getInstance("SHA-256")
                    var measured = 0L
                    input.use { stream ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            val read = stream.read(buffer)
                            if (read < 0) break
                            measured += read
                            digest.update(buffer, 0, read)
                            zip.write(buffer, 0, read)
                        }
                    }
                    zip.closeEntry()
                    if (measured != record.sizeBytes || toHex(digest.digest()) != record.sha256) {
                        throw IOException("照片 / 视频在备份过程中发生变化：${record.displayName}，请重新备份")
                    }
                }
            }
            archiveCounter.flush()
            return WrittenArchive(
                manifest = manifest,
                checksumsText = checksums,
                sizeBytes = archiveCounter.count,
                checksum = toHex(archiveDigest.digest()),
            )
        } finally {
            for (file in owned) file.delete()
        }
    }

    /**
     * 把某一类载荷流式编码到 [spoolDir] 下的暂存文件，并返回大小、SHA-256 与条目数。
     * [fileName] 非空时使用指定文件名（用于续传时定位旧暂存文件），否则创建随机临时文件。
     */
    fun prepareEntry(
        type: DataType,
        payload: BackupPayload,
        spoolDir: File,
        fileName: String? = null,
    ): PreparedEntry {
        val dir = preparedSpoolDir(spoolDir)
        val file = if (fileName == null) {
            File.createTempFile("entry-", ".tmp", dir)
        } else {
            require(ExportCheckpointCodec.isSafeFileName(fileName)) { "非法的暂存文件名：$fileName" }
            File(dir, fileName)
        }
        val digest = MessageDigest.getInstance("SHA-256")
        val counter = CountingDigestOutputStream(FileOutputStream(file), digest)
        try {
            BufferedOutputStream(counter, BUFFER_SIZE).use { buffered ->
                writeEntryPayload(type, payload, buffered)
            }
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        return PreparedEntry(
            type = type,
            file = file,
            sizeBytes = counter.count,
            sha256 = toHex(digest.digest()),
            count = payload.count(type),
        )
    }

    private fun writeEntryPayload(type: DataType, payload: BackupPayload, out: OutputStream) {
        val writer = BufferedWriter(OutputStreamWriter(out, Charsets.UTF_8), BUFFER_SIZE)
        when (type) {
            DataType.CONTACTS -> VCardCodec.write(payload.contacts, writer)
            DataType.SMS -> writeJsonRows(writer, payload.sms, ::smsRow)
            DataType.CALL_LOGS -> writeJsonRows(writer, payload.callLogs, ::callLogRow)
            DataType.CALENDAR -> writeJsonRows(writer, payload.calendarEvents, ::calendarRow)
            DataType.MEDIA -> writeJsonRows(writer, payload.media, ::mediaRow)
        }
        writer.flush()
    }

    private fun <T> writeJsonRows(writer: Writer, items: List<T>, toRow: (T) -> Map<String, Any?>) {
        writer.write('['.code)
        var first = true
        for (item in items) {
            if (!first) writer.write(','.code)
            first = false
            writer.write(MiniJson.stringify(toRow(item)))
        }
        writer.write(']'.code)
    }

    /** 从 ZIP 流中只读取 manifest.json，用于备份历史列表展示条目数。 */
    fun extractManifestBytes(stream: InputStream): ByteArray? {
        ZipInputStream(stream).use { zip ->
            val buffer = ByteArray(8192)
            while (true) {
                val entry = zip.nextEntry ?: return null
                if (entry.isDirectory) continue
                if (entry.name == MANIFEST_ENTRY) {
                    val out = ByteArrayOutputStream()
                    var total = 0
                    while (true) {
                        val read = zip.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_HISTORY_MANIFEST_BYTES) return null
                        out.write(buffer, 0, read)
                    }
                    return out.toByteArray()
                }
            }
        }
    }

    fun inspect(bytes: ByteArray, fileName: String, password: String? = null): InspectOutcome {
        if (bytes.isEmpty()) return InspectOutcome.Failure("备份文件为空")
        return inspect(ByteArrayInputStream(bytes), bytes.size.toLong(), fileName, null, password)
    }

    /**
     * 流式校验归档：逐条目解压到 [spoolDir]（为空时使用独立临时目录），同时计算大小与 SHA-256，
     * 流读取结束后再完成清单、校验文件与载荷解析；不把归档整体读入内存。
     * [sizeBytes] 为归档文件大小，未知时可传负数。
     * 兼容未加密的旧 ZIP 备份；检测到加密备份时需提供 [password]，缺少密码返回 [InspectOutcome.NeedsPassword]，
     * 密码错误或密文被篡改分别返回明确错误提示。
     */
    fun inspect(
        stream: InputStream,
        sizeBytes: Long,
        fileName: String,
        spoolDir: File? = null,
        password: String? = null,
    ): InspectOutcome {
        if (sizeBytes == 0L) return InspectOutcome.Failure("备份文件为空")
        val decrypting: BackupCrypto.DecryptingInputStream?
        val zipSource: InputStream
        when (val opened = BackupCrypto.open(stream, password)) {
            is BackupCrypto.OpenResult.NeedsPassword -> return InspectOutcome.NeedsPassword
            is BackupCrypto.OpenResult.Error -> return InspectOutcome.Failure(opened.message)
            is BackupCrypto.OpenResult.Plain -> {
                decrypting = null
                zipSource = opened.stream
            }
            is BackupCrypto.OpenResult.Decrypted -> {
                decrypting = opened.stream
                zipSource = NonClosingInputStream(opened.stream)
            }
        }
        val ownsDir = spoolDir == null
        val tempDir = spoolDir?.let { preparedSpoolDir(it) } ?: createTempSpoolDir()
        val counting = CountingInputStream(zipSource)
        var storedEntries: LinkedHashMap<String, StoredEntry>? = null
        try {
            val loaded = try {
                val entries = readZipEntriesStreaming(counting, tempDir)
                if (decrypting != null) decrypting.drainAndVerify()
                entries
            } catch (_: BackupCrypto.BackupCorruptedException) {
                return InspectOutcome.Failure(BackupCrypto.MESSAGE_CORRUPTED)
            } catch (e: InspectException) {
                if (decrypting != null && !drainQuietly(decrypting)) {
                    return InspectOutcome.Failure(BackupCrypto.MESSAGE_CORRUPTED)
                }
                return InspectOutcome.Failure(e.message ?: "备份文件损坏")
            } catch (_: Exception) {
                if (decrypting != null && !drainQuietly(decrypting)) {
                    return InspectOutcome.Failure(BackupCrypto.MESSAGE_CORRUPTED)
                }
                return InspectOutcome.Failure("备份文件不是有效的 ZIP 归档或已损坏")
            }
            storedEntries = loaded
            val entries = loaded
            if (counting.count == 0L && entries.isEmpty()) return InspectOutcome.Failure("备份文件为空")
            if (entries.isEmpty()) return InspectOutcome.Failure("备份文件不是有效的 ZIP 归档")
            val manifestEntry = entries[MANIFEST_ENTRY]
                ?: return InspectOutcome.Failure("备份文件缺少 manifest.json 清单")
            val manifestBytes = if (manifestEntry.sizeBytes <= MAX_HISTORY_MANIFEST_BYTES) {
                manifestEntry.readBytes()
            } else {
                null
            }
            val manifest = manifestBytes?.let { parseManifest(it) }
                ?: return InspectOutcome.Failure("清单 manifest.json 格式无效")
            if (manifest.format != FORMAT) {
                return InspectOutcome.Failure("不是「本地备份」生成的 .zenkitbak 文件")
            }
            if (manifest.formatVersion > MAX_SUPPORTED_FORMAT_VERSION) {
                return InspectOutcome.Failure("备份文件版本较新（v${manifest.formatVersion}），请升级应用后再导入")
            }
            if (manifest.formatVersion != FORMAT_VERSION && manifest.formatVersion != MEDIA_FORMAT_VERSION) {
                return InspectOutcome.Failure("不支持的备份格式版本：v${manifest.formatVersion}")
            }
            if (manifest.files.isEmpty()) {
                return InspectOutcome.Failure("备份清单未包含任何数据文件")
            }
            val seenPaths = mutableSetOf<String>()
            for (file in manifest.files) {
                if (entryName(file.type) != file.path) {
                    return InspectOutcome.Failure("清单中的文件类型与路径不匹配：${file.path}")
                }
                if (!seenPaths.add(file.path)) {
                    return InspectOutcome.Failure("清单中存在重复文件：${file.path}")
                }
                val stored = entries[file.path]
                    ?: return InspectOutcome.Failure("备份文件缺少数据文件：${file.path}")
                if (stored.sizeBytes != file.bytes) {
                    return InspectOutcome.Failure("数据文件大小与清单不一致：${file.path}")
                }
                if (stored.sha256 != file.sha256) {
                    return InspectOutcome.Failure("数据文件校验失败（SHA-256 不一致）：${file.path}")
                }
            }
            for (path in payloadEntries.keys) {
                if (entries.containsKey(path) && manifest.files.none { it.path == path }) {
                    return InspectOutcome.Failure("归档包含未在清单中声明的数据文件：$path")
                }
            }
            if (payloadDigest(manifest.files) != manifest.payloadSha256) {
                return InspectOutcome.Failure("清单校验值不一致（payloadSha256）")
            }
            // 照片 / 视频：先解析索引并核对每个二进制条目，再参与校验清单的交叉校验。
            val mediaIndex = if (manifest.files.any { it.type == DataType.MEDIA }) {
                val stored = entries[MEDIA_ENTRY]
                    ?: return InspectOutcome.Failure("备份文件缺少照片 / 视频索引：$MEDIA_ENTRY")
                if (stored.sizeBytes > MAX_MEDIA_INDEX_BYTES) {
                    return InspectOutcome.Failure("照片 / 视频索引过大：$MEDIA_ENTRY")
                }
                val parsed = try {
                    decodeMediaIndex(stored.readBytes())
                } catch (e: Exception) {
                    return InspectOutcome.Failure("照片 / 视频索引解析失败：${e.message ?: "内容损坏"}")
                }
                val assetError = verifyMediaAssets(parsed, entries)
                if (assetError != null) return InspectOutcome.Failure(assetError)
                parsed
            } else {
                emptyList()
            }
            val checksumsEntry = entries[CHECKSUMS_ENTRY]
                ?: return InspectOutcome.Failure("备份文件缺少 checksums.sha256 校验清单")
            val checksumError = if (checksumsEntry.sizeBytes <= MAX_CHECKSUMS_BYTES) {
                verifyChecksums(
                    checksumsEntry.readBytes().toString(Charsets.UTF_8),
                    entries,
                    manifest,
                    manifestBytes,
                    mediaIndex,
                )
            } else {
                "checksums.sha256 格式无效"
            }
            if (checksumError != null) return InspectOutcome.Failure(checksumError)
            val payload = try {
                decodePayload(manifest, entries, mediaIndex)
            } catch (e: Exception) {
                return InspectOutcome.Failure("备份数据解析失败：${e.message ?: "内容损坏"}")
            }
            for (file in manifest.files) {
                if (payload.count(file.type) != file.count) {
                    return InspectOutcome.Failure("清单条目数与实际数据不一致：${file.path}")
                }
            }
            val actualCounts = payload.counts()
            if (actualCounts != manifest.counts) {
                return InspectOutcome.Failure("清单统计数量与实际数据不一致")
            }
            val archiveSize = if (sizeBytes >= 0) sizeBytes else counting.count
            return InspectOutcome.Success(
                ImportPreview(
                    fileName = fileName,
                    createdAt = manifest.createdAt,
                    sizeBytes = archiveSize,
                    manifest = manifest,
                    payload = payload,
                    encrypted = decrypting != null,
                ),
            )
        } finally {
            storedEntries?.values?.forEach { it.file?.delete() }
            if (decrypting != null) {
                try {
                    decrypting.close()
                } catch (_: Exception) {
                    // 关闭失败不影响已完成的校验结果清理。
                }
            }
            if (ownsDir) tempDir.delete()
        }
    }

    /**
     * 流式把备份中的照片 / 视频写回 [sink]（MediaStore）：单次遍历 ZIP，
     * 先读清单与 media.json 索引并与校验时的 [expected] 逐项比对，再逐个文件流式写入，
     * 同时复核大小与 SHA-256；本机已存在的条目跳过，支持进度上报与取消
     * （取消时未处理的条目不计为失败）。要求归档按「清单 → 索引 → 二进制」顺序写入，
     * 本应用的写入顺序即如此；顺序异常时拒绝恢复而不是盲目写入。
     */
    fun streamMediaAssets(
        stream: InputStream,
        sizeBytes: Long,
        password: String?,
        expected: List<MediaRecord>,
        sink: MediaRestoreSink,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false },
    ): MediaStreamOutcome {
        val total = expected.size
        if (total == 0) return MediaStreamOutcome.Done(RestoreSummary(0, 0, 0))
        if (sizeBytes == 0L) return MediaStreamOutcome.Failure("备份文件为空")
        val decrypting: BackupCrypto.DecryptingInputStream?
        val zipSource: InputStream
        when (val opened = BackupCrypto.open(stream, password)) {
            is BackupCrypto.OpenResult.NeedsPassword -> return MediaStreamOutcome.NeedsPassword
            is BackupCrypto.OpenResult.Error -> return MediaStreamOutcome.Failure(opened.message)
            is BackupCrypto.OpenResult.Plain -> {
                decrypting = null
                zipSource = opened.stream
            }
            is BackupCrypto.OpenResult.Decrypted -> {
                decrypting = opened.stream
                zipSource = NonClosingInputStream(opened.stream)
            }
        }
        val byPath = expected.associateBy { it.path }
        val failures = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        var succeeded = 0
        var skipped = 0
        var failed = 0
        var processed = 0
        var cancelled = false
        var indexReady = false
        var manifestMediaSha: String? = null
        try {
            ZipInputStream(zipSource).use { zip ->
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val name = entry.name
                    if (name.contains("..") || name.startsWith("/") || name.startsWith("\\") || name.contains('\\')) {
                        return MediaStreamOutcome.Failure("备份归档包含非法路径：$name")
                    }
                    when {
                        name == MANIFEST_ENTRY -> {
                            val bytes = readEntryBounded(zip, buffer, MAX_HISTORY_MANIFEST_BYTES.toLong())
                                ?: return MediaStreamOutcome.Failure("清单 manifest.json 过大")
                            val manifest = parseManifest(bytes)
                                ?: return MediaStreamOutcome.Failure("清单 manifest.json 格式无效")
                            if (manifest.format != FORMAT) {
                                return MediaStreamOutcome.Failure("不是「本地备份」生成的 .zenkitbak 文件")
                            }
                            manifestMediaSha = manifest.files.firstOrNull { it.type == DataType.MEDIA }?.sha256
                        }
                        name == MEDIA_ENTRY -> {
                            val bytes = readEntryBounded(zip, buffer, MAX_MEDIA_INDEX_BYTES)
                                ?: return MediaStreamOutcome.Failure("照片 / 视频索引过大：$MEDIA_ENTRY")
                            val expectedSha = manifestMediaSha
                            if (expectedSha != null && expectedSha != sha256Hex(bytes)) {
                                return MediaStreamOutcome.Failure("照片 / 视频索引与清单校验值不一致，请重新校验后再恢复")
                            }
                            val index = try {
                                decodeMediaIndex(bytes)
                            } catch (e: Exception) {
                                return MediaStreamOutcome.Failure("照片 / 视频索引解析失败：${e.message ?: "内容损坏"}")
                            }
                            if (index != expected) {
                                return MediaStreamOutcome.Failure("备份内容与校验时不一致，请重新校验后再恢复")
                            }
                            indexReady = true
                        }
                        MediaPaths.isAssetPath(name) -> {
                            if (!indexReady) {
                                return MediaStreamOutcome.Failure("备份归档顺序异常：照片 / 视频先于索引，无法安全恢复")
                            }
                            val record = byPath[name]
                                ?: return MediaStreamOutcome.Failure("归档包含未在索引中声明的照片 / 视频：$name")
                            seen.add(name)
                            if (isCancelled()) {
                                cancelled = true
                                break
                            }
                            if (!sink.shouldRestore(record)) {
                                skipped++
                            } else {
                                val error = writeAsset(zip, buffer, record, sink)
                                if (error == null) {
                                    succeeded++
                                } else {
                                    failed++
                                    failures.add(error)
                                }
                            }
                            processed++
                            onProgress(processed, total)
                        }
                        else -> Unit
                    }
                }
            }
            if (decrypting != null) {
                try {
                    decrypting.drainAndVerify()
                } catch (_: Exception) {
                    return MediaStreamOutcome.Failure(BackupCrypto.MESSAGE_CORRUPTED)
                }
            }
            if (!cancelled) {
                val missing = expected.firstOrNull { it.path !in seen }
                if (missing != null) {
                    return MediaStreamOutcome.Failure("备份文件缺少照片 / 视频：${missing.displayName}")
                }
            }
            return MediaStreamOutcome.Done(
                RestoreSummary(
                    total = total,
                    succeeded = succeeded,
                    failed = failed,
                    failures = failures,
                    skipped = skipped,
                    cancelled = cancelled,
                ),
            )
        } catch (_: SecurityException) {
            return MediaStreamOutcome.Failure("写回照片 / 视频时权限被拒绝，请重新完成授权后再试")
        } catch (e: Exception) {
            return MediaStreamOutcome.Failure("恢复照片 / 视频失败：${e.message ?: "未知错误"}")
        } finally {
            if (decrypting != null) {
                try {
                    decrypting.close()
                } catch (_: Exception) {
                    // 关闭失败不影响已完成的写回结果。
                }
            }
        }
    }

    /** 写入单个照片 / 视频：流式复制并复核大小与 SHA-256，失败时删除半成品。返回 null 表示成功。 */
    private fun writeAsset(
        zip: ZipInputStream,
        buffer: ByteArray,
        record: MediaRecord,
        sink: MediaRestoreSink,
    ): String? {
        val session = try {
            sink.open(record)
        } catch (e: Exception) {
            return "无法写入 ${record.displayName}：${e.message ?: "未知错误"}"
        }
        val digest = MessageDigest.getInstance("SHA-256")
        var measured = 0L
        var error: String? = null
        try {
            session.output.use { out ->
                while (true) {
                    val read = zip.read(buffer)
                    if (read < 0) break
                    measured += read
                    if (measured > MediaBackup.MAX_ASSET_BYTES) {
                        error = "照片 / 视频超过上限：${record.displayName}"
                        break
                    }
                    digest.update(buffer, 0, read)
                    out.write(buffer, 0, read)
                }
                out.flush()
            }
            if (error == null && (measured != record.sizeBytes || toHex(digest.digest()) != record.sha256)) {
                error = "照片 / 视频校验失败（SHA-256 不一致）：${record.displayName}"
            }
        } catch (e: Exception) {
            error = "写入 ${record.displayName} 失败：${e.message ?: "未知错误"}"
        }
        if (error != null) {
            runCatching { session.abort() }
            return error
        }
        return try {
            session.commit()
            null
        } catch (e: Exception) {
            runCatching { session.abort() }
            "公开 ${record.displayName} 失败：${e.message ?: "未知错误"}"
        }
    }

    private fun readEntryBounded(zip: ZipInputStream, buffer: ByteArray, limit: Long): ByteArray? {
        val out = ByteArrayOutputStream()
        var total = 0L
        while (true) {
            val read = zip.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit) return null
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun drainQuietly(stream: BackupCrypto.DecryptingInputStream): Boolean =
        try {
            stream.drainAndVerify()
            true
        } catch (_: Exception) {
            false
        }

    private fun decodePayload(
        manifest: BackupManifest,
        entries: Map<String, StoredEntry>,
        mediaIndex: List<MediaRecord> = emptyList(),
    ): BackupPayload {
        var contacts: List<ContactRecord> = emptyList()
        var sms: List<SmsRecord> = emptyList()
        var callLogs: List<CallLogRecord> = emptyList()
        var calendar: List<CalendarEventRecord> = emptyList()
        var media: List<MediaRecord> = mediaIndex
        for (file in manifest.files) {
            val stored = entries[file.path] ?: throw IllegalArgumentException("缺少 ${file.path}")
            val data = stored.readBytes()
            when (file.type) {
                DataType.CONTACTS -> contacts = decodeContacts(data)
                DataType.SMS -> sms = decodeSms(data)
                DataType.CALL_LOGS -> callLogs = decodeCallLogs(data)
                DataType.CALENDAR -> calendar = decodeCalendarEvents(data)
                // 索引已在校验阶段解析并核对过二进制条目，这里直接复用，避免重复解码。
                DataType.MEDIA -> media = mediaIndex
            }
        }
        return BackupPayload(
            contacts = contacts,
            sms = sms,
            callLogs = callLogs,
            calendarEvents = calendar,
            media = media,
        )
    }

    /** 核对照片 / 视频索引与归档中的二进制条目：路径唯一、大小与 SHA-256 一致、无未声明文件。 */
    private fun verifyMediaAssets(index: List<MediaRecord>, entries: Map<String, StoredEntry>): String? {
        if (index.size > MediaBackup.MAX_ASSETS) return "照片 / 视频数量超过上限（${MediaBackup.MAX_ASSETS} 个）"
        val seen = mutableSetOf<String>()
        var total = 0L
        for (record in index) {
            if (!seen.add(record.path)) return "照片 / 视频索引存在重复路径：${record.path}"
            val stored = entries[record.path]
                ?: return "备份文件缺少照片 / 视频：${record.displayName}"
            if (stored.sizeBytes != record.sizeBytes) {
                return "照片 / 视频大小与索引不一致：${record.displayName}"
            }
            if (stored.sha256 != record.sha256) {
                return "照片 / 视频校验失败（SHA-256 不一致）：${record.displayName}"
            }
            total += stored.sizeBytes
            if (total > MediaBackup.MAX_TOTAL_BYTES) return "照片 / 视频总体积超过上限"
        }
        for (path in entries.keys) {
            if (MediaPaths.isAssetPath(path) && path !in seen) {
                return "归档包含未在索引中声明的照片 / 视频：$path"
            }
        }
        return null
    }

    /**
     * 独立交叉校验 checksums.sha256 与 manifest.json：
     * 1) 校验清单所列路径必须恰好是 manifest.json、清单声明的数据文件与索引声明的照片 / 视频；
     * 2) 清单中每个文件的 SHA-256 必须与 checksums.sha256 及实际内容一致，manifest.json 本身亦然；
     * 3) 归档内除 checksums.sha256 外的每个条目都必须出现在校验清单中。
     */
    private fun verifyChecksums(
        text: String,
        entries: Map<String, StoredEntry>,
        manifest: BackupManifest,
        manifestBytes: ByteArray,
        mediaIndex: List<MediaRecord> = emptyList(),
    ): String? {
        val pattern = Regex("^([0-9a-fA-F]{64})\\s+\\*?(.+)$")
        val listed = LinkedHashMap<String, String>()
        for (rawLine in text.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val match = pattern.find(line) ?: return "checksums.sha256 格式无效"
            val hash = match.groupValues[1].lowercase(Locale.ROOT)
            val path = match.groupValues[2].trim()
            if (path.isEmpty() || listed.put(path, hash) != null) {
                return "checksums.sha256 存在无效或重复条目"
            }
        }
        // checksums.sha256 无法包含自身校验值，因此期望集合为 manifest.json、清单声明的数据文件与索引声明的照片 / 视频。
        val expectedPaths = LinkedHashSet<String>()
        expectedPaths.add(MANIFEST_ENTRY)
        for (file in manifest.files) expectedPaths.add(file.path)
        for (record in mediaIndex) expectedPaths.add(record.path)
        for (path in listed.keys) {
            if (path !in expectedPaths) return "checksums.sha256 包含清单未声明的条目：$path"
        }
        for (path in expectedPaths) {
            if (path !in listed) return "checksums.sha256 缺少清单声明的条目：$path"
        }
        if (listed[MANIFEST_ENTRY] != sha256Hex(manifestBytes)) {
            return "清单校验失败（SHA-256 不一致）：manifest.json"
        }
        for (file in manifest.files) {
            val listedHash = listed[file.path] ?: return "checksums.sha256 缺少条目：${file.path}"
            if (listedHash != file.sha256) {
                return "checksums.sha256 与清单中的文件校验值不一致：${file.path}"
            }
            val stored = entries[file.path] ?: return "checksums.sha256 对应的归档条目缺失：${file.path}"
            if (stored.sha256 != listedHash) {
                return "文件校验失败（SHA-256 不一致）：${file.path}"
            }
        }
        for (record in mediaIndex) {
            val listedHash = listed[record.path] ?: return "checksums.sha256 缺少条目：${record.path}"
            if (listedHash != record.sha256) {
                return "checksums.sha256 与索引中的照片 / 视频校验值不一致：${record.path}"
            }
            val stored = entries[record.path] ?: return "checksums.sha256 对应的归档条目缺失：${record.path}"
            if (stored.sha256 != listedHash) {
                return "照片 / 视频校验失败（SHA-256 不一致）：${record.displayName}"
            }
        }
        for (path in entries.keys) {
            if (path != CHECKSUMS_ENTRY && path !in listed) {
                return "归档包含未在校验清单中声明的条目：$path"
            }
        }
        return null
    }

    /**
     * 逐条目流式读取 ZIP：文本载荷解压到 [spoolDir] 下的临时文件，
     * 照片 / 视频二进制只流式计算大小与 SHA-256（不落盘，避免几十 GB 的缓存占用）。
     */
    private fun readZipEntriesStreaming(
        stream: InputStream,
        spoolDir: File,
    ): LinkedHashMap<String, StoredEntry> {
        val result = LinkedHashMap<String, StoredEntry>()
        var currentFile: File? = null
        try {
            ZipInputStream(stream).use { zip ->
                val buffer = ByteArray(BUFFER_SIZE)
                var grandTotal = 0L
                var mediaTotal = 0L
                var mediaCount = 0
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val name = entry.name
                    if (name.contains("..") || name.startsWith("/") || name.startsWith("\\") || name.contains('\\')) {
                        throw InspectException("备份归档包含非法路径：$name")
                    }
                    if (result.containsKey(name)) {
                        throw InspectException("备份归档包含重复条目：$name")
                    }
                    val isAsset = MediaPaths.isAssetPath(name)
                    val spool = if (isAsset) null else File.createTempFile("inspect-", ".tmp", spoolDir)
                    currentFile = spool
                    val digest = MessageDigest.getInstance("SHA-256")
                    var entryTotal = 0L
                    val out: OutputStream? = spool?.let { BufferedOutputStream(FileOutputStream(it), BUFFER_SIZE) }
                    try {
                        while (true) {
                            val read = zip.read(buffer)
                            if (read < 0) break
                            entryTotal += read
                            if (isAsset) {
                                mediaTotal += read
                                if (entryTotal > MediaBackup.MAX_ASSET_BYTES) {
                                    throw InspectException("照片 / 视频条目过大：$name")
                                }
                                if (mediaTotal > MediaBackup.MAX_TOTAL_BYTES) {
                                    throw InspectException("照片 / 视频解压后体积超过上限")
                                }
                            } else {
                                grandTotal += read
                                if (entryTotal > MAX_ENTRY_BYTES) throw InspectException("备份条目过大：$name")
                                if (grandTotal > MAX_UNCOMPRESSED_BYTES) {
                                    throw InspectException("备份解压后体积超过上限")
                                }
                            }
                            digest.update(buffer, 0, read)
                            out?.write(buffer, 0, read)
                        }
                        out?.flush()
                    } finally {
                        out?.close()
                    }
                    if (isAsset) {
                        mediaCount++
                        if (mediaCount > MediaBackup.MAX_ASSETS) {
                            throw InspectException("照片 / 视频数量超过上限")
                        }
                    }
                    result[name] = StoredEntry(spool, entryTotal, toHex(digest.digest()))
                    currentFile = null
                }
            }
            return result
        } catch (e: Exception) {
            currentFile?.delete()
            for (entry in result.values) entry.file?.delete()
            throw e
        }
    }

    private fun toHex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

    private fun preparedSpoolDir(dir: File): File {
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) {
            throw IOException("无法创建临时目录：${dir.path}")
        }
        return dir
    }

    private fun createTempSpoolDir(): File {
        val base = File(System.getProperty("java.io.tmpdir") ?: ".")
        val dir = File.createTempFile("zenkit-backup-", "", base)
        if (!dir.delete() || !dir.mkdirs()) throw IOException("无法创建临时目录：${dir.path}")
        return dir
    }

    private data class StoredEntry(
        /** 文本载荷的暂存文件；照片 / 视频只计算校验值，不落盘，因此为 null。 */
        val file: File?,
        val sizeBytes: Long,
        val sha256: String,
    ) {
        fun readBytes(): ByteArray {
            val target = file ?: throw IllegalArgumentException("该条目未暂存到本地：$sizeBytes 字节")
            if (sizeBytes > Int.MAX_VALUE - 8) throw IllegalArgumentException("数据文件过大")
            return target.readBytes()
        }
    }

    private class CountingDigestOutputStream(
        private val out: OutputStream,
        private val digest: MessageDigest,
    ) : OutputStream() {
        var count: Long = 0L
            private set

        override fun write(b: Int) {
            out.write(b)
            digest.update(b.toByte())
            count++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            digest.update(b, off, len)
            count += len
        }

        override fun flush() = out.flush()

        override fun close() = out.close()
    }

    private class CountingInputStream(private val input: InputStream) : InputStream() {
        var count: Long = 0L
            private set

        override fun read(): Int {
            val value = input.read()
            if (value >= 0) count++
            return value
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val read = input.read(b, off, len)
            if (read > 0) count += read
            return read
        }

        override fun close() = input.close()
    }

    /** 不真正关闭底层流，便于外层显式控制解密流的校验与关闭时机。 */
    private class NonClosingInputStream(private val input: InputStream) : InputStream() {
        override fun read(): Int = input.read()

        override fun read(b: ByteArray, off: Int, len: Int): Int = input.read(b, off, len)

        override fun close() = Unit
    }

    /** 不真正关闭底层流，仅刷新，便于 writeArchive 在不接管调用方流生命周期的情况下完成 ZIP 收尾。 */
    private class NonClosingOutputStream(private val out: OutputStream) : OutputStream() {
        override fun write(b: Int) = out.write(b)

        override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)

        override fun flush() = out.flush()

        override fun close() {
            out.flush()
        }
    }

    private class InspectException(message: String) : Exception(message)
}

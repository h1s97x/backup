package com.zenkit.backup.domain

import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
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

sealed interface InspectOutcome {
    data class Success(val preview: ImportPreview) : InspectOutcome
    data class Failure(val message: String) : InspectOutcome
}

/**
 * .zenkitbak 归档格式（ZIP 容器）：
 * manifest.json（清单与统计）+ checksums.sha256（文件级校验）+ 可选载荷
 * contacts.vcf / sms.json / call_logs.json / calendar.json。
 */
object BackupFormat {
    const val FORMAT = "zenkitbak"
    const val FORMAT_VERSION = 1
    const val APP_ID = "com.zenkit.backup"
    const val MANIFEST_ENTRY = "manifest.json"
    const val CHECKSUMS_ENTRY = "checksums.sha256"
    const val CONTACTS_ENTRY = "contacts.vcf"
    const val SMS_ENTRY = "sms.json"
    const val CALL_LOGS_ENTRY = "call_logs.json"
    const val CALENDAR_ENTRY = "calendar.json"
    const val MAX_ARCHIVE_BYTES = 64 * 1024 * 1024
    const val MAX_ENTRY_BYTES = 16 * 1024 * 1024
    const val MAX_HISTORY_MANIFEST_BYTES = 512 * 1024

    private const val HEX = "0123456789abcdef"

    val payloadEntries: Map<String, DataType> = linkedMapOf(
        CONTACTS_ENTRY to DataType.CONTACTS,
        SMS_ENTRY to DataType.SMS,
        CALL_LOGS_ENTRY to DataType.CALL_LOGS,
        CALENDAR_ENTRY to DataType.CALENDAR,
    )

    fun entryName(type: DataType): String = when (type) {
        DataType.CONTACTS -> CONTACTS_ENTRY
        DataType.SMS -> SMS_ENTRY
        DataType.CALL_LOGS -> CALL_LOGS_ENTRY
        DataType.CALENDAR -> CALENDAR_ENTRY
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            sb.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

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
    )

    fun encodeContacts(contacts: List<ContactRecord>): ByteArray =
        VCardCodec.encode(contacts).toByteArray(Charsets.UTF_8)

    fun encodeSms(list: List<SmsRecord>): ByteArray = MiniJson.stringify(
        list.map {
            linkedMapOf(
                "address" to it.address,
                "date" to it.date,
                "type" to it.type,
                "body" to it.body,
                "read" to it.read,
            )
        },
    ).toByteArray(Charsets.UTF_8)

    fun encodeCallLogs(list: List<CallLogRecord>): ByteArray = MiniJson.stringify(
        list.map {
            linkedMapOf(
                "number" to it.number,
                "date" to it.date,
                "duration" to it.durationSeconds,
                "type" to it.type,
                "name" to it.name,
            )
        },
    ).toByteArray(Charsets.UTF_8)

    fun encodeCalendarEvents(list: List<CalendarEventRecord>): ByteArray = MiniJson.stringify(
        list.map {
            linkedMapOf(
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
        },
    ).toByteArray(Charsets.UTF_8)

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

    fun buildArchive(request: BackupArchiveBuildRequest): BuiltArchive {
        val payload = request.payload
        val entries = LinkedHashMap<String, ByteArray>()
        val manifestFiles = mutableListOf<ManifestFile>()
        for (type in DataType.entries) {
            if (!request.selection.isSelected(type)) continue
            val data = when (type) {
                DataType.CONTACTS -> encodeContacts(payload.contacts)
                DataType.SMS -> encodeSms(payload.sms)
                DataType.CALL_LOGS -> encodeCallLogs(payload.callLogs)
                DataType.CALENDAR -> encodeCalendarEvents(payload.calendarEvents)
            }
            val path = entryName(type)
            entries[path] = data
            manifestFiles.add(
                ManifestFile(
                    path = path,
                    type = type,
                    count = payload.count(type),
                    bytes = data.size.toLong(),
                    sha256 = sha256Hex(data),
                ),
            )
        }
        val counts = selectedCounts(payload, request.selection)
        val manifest = BackupManifest(
            format = FORMAT,
            formatVersion = FORMAT_VERSION,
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
            append(sha256Hex(manifestBytes)).append("  ").append(MANIFEST_ENTRY).append('\n')
        }
        val out = ByteArrayOutputStream()
        ZipOutputStream(BufferedOutputStream(out)).use { zip ->
            fun put(name: String, data: ByteArray) {
                val entry = ZipEntry(name)
                entry.time = request.createdAt
                zip.putNextEntry(entry)
                zip.write(data)
                zip.closeEntry()
            }
            put(MANIFEST_ENTRY, manifestBytes)
            put(CHECKSUMS_ENTRY, checksums.toByteArray(Charsets.UTF_8))
            for ((path, data) in entries) put(path, data)
        }
        return BuiltArchive(out.toByteArray(), manifest, checksums)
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

    fun inspect(bytes: ByteArray, fileName: String): InspectOutcome {
        if (bytes.isEmpty()) return InspectOutcome.Failure("备份文件为空")
        if (bytes.size > MAX_ARCHIVE_BYTES) return InspectOutcome.Failure("备份文件超过 64 MB 上限，当前版本暂不支持")
        val entries: Map<String, ByteArray> = try {
            readZipEntries(bytes)
        } catch (e: InspectException) {
            return InspectOutcome.Failure(e.message ?: "备份文件损坏")
        } catch (_: Exception) {
            return InspectOutcome.Failure("备份文件不是有效的 ZIP 归档或已损坏")
        }
        if (entries.isEmpty()) return InspectOutcome.Failure("备份文件不是有效的 ZIP 归档")
        val manifestBytes = entries[MANIFEST_ENTRY]
            ?: return InspectOutcome.Failure("备份文件缺少 manifest.json 清单")
        val manifest = parseManifest(manifestBytes)
            ?: return InspectOutcome.Failure("清单 manifest.json 格式无效")
        if (manifest.format != FORMAT) {
            return InspectOutcome.Failure("不是「备份换机」生成的 .zenkitbak 文件")
        }
        if (manifest.formatVersion > FORMAT_VERSION) {
            return InspectOutcome.Failure("备份文件版本较新（v${manifest.formatVersion}），请升级应用后再导入")
        }
        if (manifest.formatVersion != FORMAT_VERSION) {
            return InspectOutcome.Failure("不支持的备份格式版本：v${manifest.formatVersion}")
        }
        val seenPaths = mutableSetOf<String>()
        for (file in manifest.files) {
            if (entryName(file.type) != file.path) {
                return InspectOutcome.Failure("清单中的文件类型与路径不匹配：${file.path}")
            }
            if (!seenPaths.add(file.path)) {
                return InspectOutcome.Failure("清单中存在重复文件：${file.path}")
            }
            val data = entries[file.path]
                ?: return InspectOutcome.Failure("备份文件缺少数据文件：${file.path}")
            if (data.size.toLong() != file.bytes) {
                return InspectOutcome.Failure("数据文件大小与清单不一致：${file.path}")
            }
            if (sha256Hex(data) != file.sha256) {
                return InspectOutcome.Failure("数据文件校验失败（SHA-256 不一致）：${file.path}")
            }
        }
        for (path in payloadEntries.keys) {
            if (entries.containsKey(path) && manifest.files.none { it.path == path }) {
                return InspectOutcome.Failure("归档包含未在清单中声明的数据文件：$path")
            }
        }
        if (manifest.files.none { it.type == DataType.CONTACTS }) {
            return InspectOutcome.Failure("备份清单缺少联系人数据文件")
        }
        if (payloadDigest(manifest.files) != manifest.payloadSha256) {
            return InspectOutcome.Failure("清单校验值不一致（payloadSha256）")
        }
        val checksumsBytes = entries[CHECKSUMS_ENTRY]
            ?: return InspectOutcome.Failure("备份文件缺少 checksums.sha256 校验清单")
        val checksumError = verifyChecksums(checksumsBytes.toString(Charsets.UTF_8), entries, manifest, manifestBytes)
        if (checksumError != null) return InspectOutcome.Failure(checksumError)
        val payload = try {
            decodePayload(manifest, entries)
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
        return InspectOutcome.Success(
            ImportPreview(
                fileName = fileName,
                createdAt = manifest.createdAt,
                sizeBytes = bytes.size.toLong(),
                manifest = manifest,
                payload = payload,
            ),
        )
    }

    private fun decodePayload(manifest: BackupManifest, entries: Map<String, ByteArray>): BackupPayload {
        var contacts: List<ContactRecord> = emptyList()
        var sms: List<SmsRecord> = emptyList()
        var callLogs: List<CallLogRecord> = emptyList()
        var calendar: List<CalendarEventRecord> = emptyList()
        for (file in manifest.files) {
            val data = entries[file.path] ?: throw IllegalArgumentException("缺少 ${file.path}")
            when (file.type) {
                DataType.CONTACTS -> contacts = decodeContacts(data)
                DataType.SMS -> sms = decodeSms(data)
                DataType.CALL_LOGS -> callLogs = decodeCallLogs(data)
                DataType.CALENDAR -> calendar = decodeCalendarEvents(data)
            }
        }
        return BackupPayload(contacts = contacts, sms = sms, callLogs = callLogs, calendarEvents = calendar)
    }

    /**
     * 独立交叉校验 checksums.sha256 与 manifest.json：
     * 1) 校验清单所列路径必须恰好是 manifest.json 与清单声明的数据文件；
     * 2) 清单中每个文件的 SHA-256 必须与 checksums.sha256 及实际内容一致，manifest.json 本身亦然；
     * 3) 归档内除 checksums.sha256 外的每个条目都必须出现在校验清单中。
     */
    private fun verifyChecksums(
        text: String,
        entries: Map<String, ByteArray>,
        manifest: BackupManifest,
        manifestBytes: ByteArray,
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
        // checksums.sha256 无法包含自身校验值，因此期望集合为 manifest.json 与清单声明的数据文件。
        val expectedPaths = LinkedHashSet<String>()
        expectedPaths.add(MANIFEST_ENTRY)
        for (file in manifest.files) expectedPaths.add(file.path)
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
            val data = entries[file.path] ?: return "checksums.sha256 对应的归档条目缺失：${file.path}"
            if (sha256Hex(data) != listedHash) {
                return "文件校验失败（SHA-256 不一致）：${file.path}"
            }
        }
        for (path in entries.keys) {
            if (path != CHECKSUMS_ENTRY && path !in listed) {
                return "归档包含未在校验清单中声明的条目：$path"
            }
        }
        return null
    }

    private fun readZipEntries(bytes: ByteArray): Map<String, ByteArray> {
        val result = LinkedHashMap<String, ByteArray>()
        var grandTotal = 0
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            val buffer = ByteArray(8192)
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
                val out = ByteArrayOutputStream()
                var entryTotal = 0
                while (true) {
                    val read = zip.read(buffer)
                    if (read < 0) break
                    entryTotal += read
                    grandTotal += read
                    if (entryTotal > MAX_ENTRY_BYTES) throw InspectException("备份条目过大：$name")
                    if (grandTotal > MAX_ARCHIVE_BYTES) throw InspectException("备份解压后体积超过上限")
                    out.write(buffer, 0, read)
                }
                result[name] = out.toByteArray()
            }
        }
        return result
    }

    private class InspectException(message: String) : Exception(message)
}

package com.zenkit.backup.domain

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackupFormatTest {

    private val createdAt = 1_767_000_000_000L

    private fun samplePayload() = BackupPayload(
        contacts = listOf(
            ContactRecord(
                displayName = "测试联系人甲",
                givenName = "甲",
                familyName = "测试",
                phones = listOf(LabeledValue("13800000001", "CELL")),
                note = "包含,逗号;分号\n换行",
            ),
            ContactRecord(
                displayName = "测试联系人乙",
                phones = listOf(LabeledValue("13800000002", "HOME"), LabeledValue("13800000003", "WORK")),
                emails = listOf(LabeledValue("yi@example.com", "INTERNET")),
            ),
        ),
        sms = listOf(
            SmsRecord(address = "10086", date = createdAt - 60_000, type = 1, body = "测试短信：验证码 123456", read = true),
            SmsRecord(address = "13800000001", date = createdAt - 30_000, type = 2, body = "发出的短信 \"带引号\"", read = true),
        ),
        callLogs = listOf(
            CallLogRecord(number = "10086", date = createdAt - 120_000, durationSeconds = 65, type = 1, name = "客服"),
        ),
        calendarEvents = listOf(
            CalendarEventRecord(
                id = 9,
                title = "体检",
                startMillis = createdAt + 3_600_000,
                endMillis = createdAt + 7_200_000,
                timeZone = "Asia/Shanghai",
                location = "市医院",
                calendarName = "本地日历",
            ),
        ),
    )

    private fun build(payload: BackupPayload = samplePayload(), selection: BackupSelection = BackupSelection()) =
        BackupFormat.buildArchive(
            BackupArchiveBuildRequest(
                payload = payload,
                selection = selection,
                appVersion = "0.1.0",
                createdAt = createdAt,
                device = DeviceInfo("Google", "sdk_gphone64_x86_64", 36),
            ),
        )

    private fun readZip(bytes: ByteArray): LinkedHashMap<String, ByteArray> {
        val map = LinkedHashMap<String, ByteArray>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory) map[entry.name] = zip.readBytes()
            }
        }
        return map
    }

    private fun writeZip(entries: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun buildArchiveInspectSuccessRoundTripsAllData() {
        val built = build()
        assertEquals(BackupFormat.FORMAT, built.manifest.format)
        assertEquals(BackupFormat.FORMAT_VERSION, built.manifest.formatVersion)
        assertEquals(createdAt, built.manifest.createdAt)
        assertEquals(BackupCounts(2, 2, 1, 1), built.manifest.counts)
        assertEquals(4, built.manifest.files.size)
        assertEquals(64, built.manifest.payloadSha256.length)

        val entries = readZip(built.bytes)
        assertEquals(
            listOf("manifest.json", "checksums.sha256", "contacts.vcf", "sms.json", "call_logs.json", "calendar.json"),
            entries.keys.toList(),
        )
        assertEquals(built.consumesChecksums(), entries["checksums.sha256"]!!.toString(Charsets.UTF_8))
        assertTrue(entries["manifest.json"]!!.toString(Charsets.UTF_8).contains("\"format\": \"zenkitbak\""))

        val outcome = BackupFormat.inspect(built.bytes, "Backup_20260101_000000.zenkitbak")
        assertTrue(outcome is InspectOutcome.Success, "应校验通过：${(outcome as? InspectOutcome.Failure)?.message}")
        val preview = outcome.preview
        assertEquals("Backup_20260101_000000.zenkitbak", preview.fileName)
        assertEquals(createdAt, preview.createdAt)
        assertEquals(built.bytes.size.toLong(), preview.sizeBytes)
        assertEquals(BackupCounts(2, 2, 1, 1), preview.counts)
        assertEquals(samplePayload(), preview.payload)
    }

    private fun BuiltArchive.consumesChecksums(): String = checksumsText

    @Test
    fun manifestCanBeParsedForHistoryList() {
        val built = build()
        val manifest = BackupFormat.parseManifest(BackupFormat.encodeManifest(built.manifest))
        assertNotNull(manifest)
        assertEquals(built.manifest.counts, manifest.counts)
        assertEquals(built.manifest.files, manifest.files)
        assertEquals(built.manifest.payloadSha256, manifest.payloadSha256)
        assertNull(BackupFormat.parseManifest("不是 JSON".toByteArray()))
        assertNull(BackupFormat.parseManifest("{}".toByteArray()))

        val entries = readZip(built.bytes)
        val extracted = BackupFormat.extractManifestBytes(built.bytes.inputStream())
        assertEquals(entries["manifest.json"]!!.toString(Charsets.UTF_8), extracted!!.toString(Charsets.UTF_8))
    }

    @Test
    fun unselectedTypesAreOmittedAndCountsZero() {
        val built = build(selection = BackupSelection(sms = false, callLogs = false, calendar = false))
        val entries = readZip(built.bytes)
        assertEquals(listOf("manifest.json", "checksums.sha256", "contacts.vcf"), entries.keys.toList())
        assertEquals(BackupCounts(contacts = 2), built.manifest.counts)
        val outcome = BackupFormat.inspect(built.bytes, "only-contacts.zenkitbak")
        assertTrue(outcome is InspectOutcome.Success)
        val payload = outcome.preview.payload
        assertEquals(2, payload.contacts.size)
        assertTrue(payload.sms.isEmpty() && payload.callLogs.isEmpty() && payload.calendarEvents.isEmpty())
    }

    @Test
    fun tamperedPayloadIsRejected() {
        val built = build()
        val entries = readZip(built.bytes)
        entries["sms.json"] = "[]".toByteArray()
        val outcome = BackupFormat.inspect(writeZip(entries), "tampered.zenkitbak")
        assertTrue(outcome is InspectOutcome.Failure)
        assertTrue(outcome.message.contains("校验") || outcome.message.contains("不一致"), outcome.message)
    }

    @Test
    fun tamperedManifestIsRejected() {
        val built = build()
        val entries = readZip(built.bytes)
        val manifestText = entries["manifest.json"]!!.toString(Charsets.UTF_8)
        entries["manifest.json"] = manifestText.replace("\"contacts\": 2", "\"contacts\": 3").toByteArray()
        val outcome = BackupFormat.inspect(writeZip(entries), "tampered-manifest.zenkitbak")
        assertTrue(outcome is InspectOutcome.Failure)
        assertTrue(outcome.message.contains("校验") || outcome.message.contains("不一致"), outcome.message)
    }

    @Test
    fun missingOrCorruptManifestAndNonZipAreRejected() {
        val built = build()
        val entries = readZip(built.bytes)
        val noManifest = LinkedHashMap(entries)
        noManifest.remove("manifest.json")
        val r1 = BackupFormat.inspect(writeZip(noManifest), "no-manifest.zenkitbak")
        assertTrue(r1 is InspectOutcome.Failure && r1.message.contains("manifest.json"))

        entries["manifest.json"] = "{broken".toByteArray()
        val r2 = BackupFormat.inspect(writeZip(entries), "broken-manifest.zenkitbak")
        assertTrue(r2 is InspectOutcome.Failure && r2.message.contains("manifest.json"))

        val r3 = BackupFormat.inspect("not a zip".toByteArray(), "x.zenkitbak")
        assertTrue(r3 is InspectOutcome.Failure)
        val r4 = BackupFormat.inspect(ByteArray(0), "empty.zenkitbak")
        assertTrue(r4 is InspectOutcome.Failure)
    }

    @Test
    fun newerFormatVersionIsRejectedWithClearMessage() {
        val built = build()
        val entries = readZip(built.bytes)
        val manifestText = entries["manifest.json"]!!.toString(Charsets.UTF_8)
        entries["manifest.json"] = manifestText.replace("\"formatVersion\": 1", "\"formatVersion\": 3").toByteArray()
        val outcome = BackupFormat.inspect(writeZip(entries), "future.zenkitbak")
        assertTrue(outcome is InspectOutcome.Failure)
        assertTrue(outcome.message.contains("版本较新"), outcome.message)
    }

    @Test
    fun foreignZipAndZipSlipAndExtraEntryAreRejected() {
        val foreign = writeZip(linkedMapOf("manifest.json" to "{\"format\":\"other\"}".toByteArray()))
        val r1 = BackupFormat.inspect(foreign, "foreign.zenkitbak")
        assertTrue(r1 is InspectOutcome.Failure)

        val built = build()
        val entries = readZip(built.bytes)
        val withSlip = LinkedHashMap(entries)
        withSlip["../evil.txt"] = "x".toByteArray()
        val r2 = BackupFormat.inspect(writeZip(withSlip), "slip.zenkitbak")
        assertTrue(r2 is InspectOutcome.Failure && r2.message.contains("非法路径"), r2.toString())

        val withUndeclared = LinkedHashMap(entries)
        withUndeclared["extra.json"] = "[]".toByteArray()
        val r3 = BackupFormat.inspect(writeZip(withUndeclared), "extra.zenkitbak")
        assertTrue(r3 is InspectOutcome.Failure)
    }

    @Test
    fun manifestWithoutContactsIsRejected() {
        val built = build()
        val entries = readZip(built.bytes)
        entries.remove("contacts.vcf")
        val outcome = BackupFormat.inspect(writeZip(entries), "no-contacts.zenkitbak")
        assertTrue(outcome is InspectOutcome.Failure)
    }

    private fun modifyChecksums(entries: MutableMap<String, ByteArray>, transform: (List<String>) -> List<String>) {
        val lines = entries["checksums.sha256"]!!.toString(Charsets.UTF_8).lines().filter { it.isNotBlank() }
        entries["checksums.sha256"] = transform(lines).joinToString("\n").toByteArray(Charsets.UTF_8)
    }

    @Test
    fun checksumsAndManifestAreCrossChecked() {
        val built = build()

        // 校验清单出现清单未声明的路径（即使该条目确实在归档里且哈希正确）
        val withExtra = readZip(built.bytes)
        withExtra["extra.bin"] = "x".toByteArray()
        modifyChecksums(withExtra) { lines -> lines + "${BackupFormat.sha256Hex("x".toByteArray())}  extra.bin" }
        val r1 = BackupFormat.inspect(writeZip(withExtra), "extra-listed.zenkitbak")
        assertTrue(r1 is InspectOutcome.Failure && r1.message.contains("未声明"), r1.toString())

        // 清单声明的数据文件缺少校验行
        val missingLine = readZip(built.bytes)
        modifyChecksums(missingLine) { lines -> lines.filterNot { it.endsWith("  sms.json") } }
        val r2 = BackupFormat.inspect(writeZip(missingLine), "missing-line.zenkitbak")
        assertTrue(r2 is InspectOutcome.Failure && r2.message.contains("缺少清单声明"), r2.toString())

        // 交换两个数据文件的校验值：checksums 与 manifest 不一致
        val swapped = readZip(built.bytes)
        modifyChecksums(swapped) { lines ->
            val smsHash = lines.first { it.endsWith("  sms.json") }.substringBefore("  ")
            val callHash = lines.first { it.endsWith("  call_logs.json") }.substringBefore("  ")
            lines.map { line ->
                when {
                    line.endsWith("  sms.json") -> "$callHash  sms.json"
                    line.endsWith("  call_logs.json") -> "$smsHash  call_logs.json"
                    else -> line
                }
            }
        }
        val r3 = BackupFormat.inspect(writeZip(swapped), "swapped.zenkitbak")
        assertTrue(r3 is InspectOutcome.Failure && r3.message.contains("不一致"), r3.toString())

        // manifest.json 自身的校验值被篡改
        val badManifestHash = readZip(built.bytes)
        modifyChecksums(badManifestHash) { lines ->
            lines.map { line ->
                if (line.endsWith("  manifest.json")) "${"0".repeat(64)}  manifest.json" else line
            }
        }
        val r4 = BackupFormat.inspect(writeZip(badManifestHash), "bad-manifest-hash.zenkitbak")
        assertTrue(r4 is InspectOutcome.Failure && r4.message.contains("清单校验失败"), r4.toString())
    }

    @Test
    fun checksumsFormatVariantsAreAcceptedAndMalformedLinesRejected() {
        val built = build()
        // CRLF 换行、大写十六进制、GNU 二进制标记 * 均应被接受
        val variants = readZip(built.bytes)
        val text = variants["checksums.sha256"]!!.toString(Charsets.UTF_8)
        variants["checksums.sha256"] = text.lines().filter { it.isNotBlank() }.joinToString("\r\n") { line ->
            val hash = line.substringBefore("  ")
            val path = line.substringAfter("  ")
            "${hash.uppercase()} *$path"
        }.toByteArray(Charsets.UTF_8)
        val ok = BackupFormat.inspect(writeZip(variants), "crlf-upper.zenkitbak")
        assertTrue(ok is InspectOutcome.Success, "格式变体应校验通过：${(ok as? InspectOutcome.Failure)?.message}")

        val malformed = readZip(built.bytes)
        malformed["checksums.sha256"] = "not-a-checksum".toByteArray()
        val r1 = BackupFormat.inspect(writeZip(malformed), "malformed.zenkitbak")
        assertTrue(r1 is InspectOutcome.Failure && r1.message.contains("格式无效"), r1.toString())

        val duplicated = readZip(built.bytes)
        val lines = duplicated["checksums.sha256"]!!.toString(Charsets.UTF_8).lines().filter { it.isNotBlank() }
        duplicated["checksums.sha256"] = (lines + lines.first()).joinToString("\n").toByteArray(Charsets.UTF_8)
        val r2 = BackupFormat.inspect(writeZip(duplicated), "dup.zenkitbak")
        assertTrue(r2 is InspectOutcome.Failure && r2.message.contains("重复"), r2.toString())

        // formatVersion 0 明确提示不支持
        val zero = readZip(built.bytes)
        zero["manifest.json"] = zero["manifest.json"]!!.toString(Charsets.UTF_8)
            .replace("\"formatVersion\": 1", "\"formatVersion\": 0").toByteArray(Charsets.UTF_8)
        val r3 = BackupFormat.inspect(writeZip(zero), "v0.zenkitbak")
        assertTrue(r3 is InspectOutcome.Failure && r3.message.contains("v0"), r3.toString())
    }

    @Test
    fun missingDeclaredPayloadFileIsRejected() {
        val built = build()
        val entries = readZip(built.bytes)
        entries.remove("sms.json")
        val outcome = BackupFormat.inspect(writeZip(entries), "missing-sms.zenkitbak")
        assertTrue(outcome is InspectOutcome.Failure && outcome.message.contains("缺少数据文件"), outcome.toString())
    }

    @Test
    fun payloadJsonCodecsRoundTrip() {
        val payload = samplePayload()
        assertEquals(payload.sms, BackupFormat.decodeSms(BackupFormat.encodeSms(payload.sms)))
        assertEquals(payload.callLogs, BackupFormat.decodeCallLogs(BackupFormat.encodeCallLogs(payload.callLogs)))
        assertEquals(payload.calendarEvents, BackupFormat.decodeCalendarEvents(BackupFormat.encodeCalendarEvents(payload.calendarEvents)))
        assertTrue(BackupFormat.decodeSms("[]".toByteArray()).isEmpty())
        var threw = false
        try {
            BackupFormat.decodeSms("{}".toByteArray())
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun filesHelpersFormatNameSizeAndTime() {
        val name = BackupFiles.generateFileName(createdAt)
        assertTrue(Regex("Backup_\\d{8}_\\d{6}\\.zenkitbak").matches(name), name)
        assertEquals("512 B", BackupFiles.formatSize(512))
        assertEquals("1.0 KB", BackupFiles.formatSize(1024))
        assertEquals("1.5 KB", BackupFiles.formatSize(1536))
        assertEquals("5.0 MB", BackupFiles.formatSize(5L * 1024 * 1024))
        assertTrue(Regex("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}").matches(BackupFiles.formatDateTime(createdAt)))
        assertEquals("0123456789abcdef…", BackupFiles.shortChecksum("0123456789abcdef0123456789abcdef"))
        assertEquals("short", BackupFiles.shortChecksum("short"))
    }

    @Test
    fun newNamingDropsZenKitPrefixAndStillAcceptsLegacyBackups() {
        // 用户可见目录与文件名去掉 ZenKit 前缀
        assertEquals("Backup", BackupFiles.DIR_NAME)
        assertEquals("ZenKitBackup", BackupFiles.LEGACY_DIR_NAME)
        val name = BackupFiles.generateFileName(createdAt)
        assertTrue(name.startsWith("Backup_"), name)
        assertTrue(!name.contains("ZenKit"), name)
        // 新文件名与旧版 ZenKitBackup_*.zenkitbak 都视为备份文件，旧备份可继续读取
        assertTrue(BackupFiles.isBackupFileName(name))
        assertTrue(BackupFiles.isBackupFileName("ZenKitBackup_20261228_101010.zenkitbak"))
        assertTrue(BackupFiles.isBackupFileName("UPPER.ZENKITBAK"))
        assertTrue(!BackupFiles.isBackupFileName(".hidden.zenkitbak"))
        assertTrue(!BackupFiles.isBackupFileName("notes.txt"))
    }

    @Test
    fun normalizeRenameInputSanitizesAndAppendsExtension() {
        assertEquals("周末备份.zenkitbak", BackupFiles.normalizeBackupFileName(" 周末备份 "))
        assertEquals("已有后缀.zenkitbak", BackupFiles.normalizeBackupFileName("已有后缀.zenkitbak"))
        assertEquals("已有后缀.zenkitbak", BackupFiles.normalizeBackupFileName("已有后缀.ZENKITBAK"))
        assertEquals("a_b.zenkitbak", BackupFiles.normalizeBackupFileName("a/b"))
        assertEquals("a_b.zenkitbak", BackupFiles.normalizeBackupFileName("a\\b"))
        assertNull(BackupFiles.normalizeBackupFileName(""))
        assertNull(BackupFiles.normalizeBackupFileName("   "))
        assertNull(BackupFiles.normalizeBackupFileName("..."))
        assertEquals(80 + BackupFiles.EXTENSION.length, BackupFiles.normalizeBackupFileName("x".repeat(200))!!.length)
    }

    @Suppress("UNCHECKED_CAST")
    private fun filesOf(manifestMap: MutableMap<String, Any?>): MutableList<MutableMap<String, Any?>> =
        manifestMap["files"] as MutableList<MutableMap<String, Any?>>

    @Suppress("UNCHECKED_CAST")
    private fun countsOf(manifestMap: MutableMap<String, Any?>): MutableMap<String, Any?> =
        manifestMap["counts"] as MutableMap<String, Any?>

    private fun mutateManifest(built: BuiltArchive, transform: (MutableMap<String, Any?>) -> Unit): ByteArray {
        val entries = readZip(built.bytes)
        val manifestMap = LinkedHashMap<String, Any?>(
            MiniJson.parseObject(entries["manifest.json"]!!.toString(Charsets.UTF_8))!!,
        )
        transform(manifestMap)
        entries["manifest.json"] = MiniJson.stringify(manifestMap, pretty = true).toByteArray(Charsets.UTF_8)
        return writeZip(entries)
    }

    private fun resignManifestOnly(built: BuiltArchive, transform: (MutableMap<String, Any?>) -> Unit): ByteArray {
        val entries = readZip(built.bytes)
        val manifestMap = LinkedHashMap<String, Any?>(
            MiniJson.parseObject(entries["manifest.json"]!!.toString(Charsets.UTF_8))!!,
        )
        transform(manifestMap)
        val manifestBytes = MiniJson.stringify(manifestMap, pretty = true).toByteArray(Charsets.UTF_8)
        entries["manifest.json"] = manifestBytes
        val manifestHash = BackupFormat.sha256Hex(manifestBytes)
        entries["checksums.sha256"] = entries["checksums.sha256"]!!.toString(Charsets.UTF_8).lines()
            .filter { it.isNotBlank() }
            .joinToString("\n") { line ->
                if (line.endsWith("  manifest.json")) "$manifestHash  manifest.json" else line
            }
            .toByteArray(Charsets.UTF_8)
        return writeZip(entries)
    }

    private fun replaceEntryAndResign(built: BuiltArchive, name: String, data: ByteArray): ByteArray {
        val entries = readZip(built.bytes)
        entries[name] = data
        val manifestMap = LinkedHashMap<String, Any?>(
            MiniJson.parseObject(entries["manifest.json"]!!.toString(Charsets.UTF_8))!!,
        )
        val files = filesOf(manifestMap)
        val target = files.first { it["path"] == name }
        target["bytes"] = data.size.toLong()
        target["sha256"] = BackupFormat.sha256Hex(data)
        val digestInput = files.joinToString("") { "${it["path"]}:${it["sha256"]}\n" }
        manifestMap["payloadSha256"] = BackupFormat.sha256Hex(digestInput.toByteArray(Charsets.UTF_8))
        val manifestBytes = MiniJson.stringify(manifestMap, pretty = true).toByteArray(Charsets.UTF_8)
        entries["manifest.json"] = manifestBytes
        val dataHash = BackupFormat.sha256Hex(data)
        val manifestHash = BackupFormat.sha256Hex(manifestBytes)
        entries["checksums.sha256"] = entries["checksums.sha256"]!!.toString(Charsets.UTF_8).lines()
            .filter { it.isNotBlank() }
            .joinToString("\n") { line ->
                when {
                    line.endsWith("  $name") -> "$dataHash  $name"
                    line.endsWith("  manifest.json") -> "$manifestHash  manifest.json"
                    else -> line
                }
            }
            .toByteArray(Charsets.UTF_8)
        return writeZip(entries)
    }

    private fun manifestJson(
        format: String = BackupFormat.FORMAT,
        createdAt: Long = this.createdAt,
        payloadSha256: String = "a".repeat(64),
        counts: Map<String, Any?>? = mapOf(
            "contacts" to 1,
            "sms" to 0,
            "callLogs" to 0,
            "calendarEvents" to 0,
            "total" to 1,
        ),
        files: List<Map<String, Any?>>? = listOf(
            mapOf(
                "path" to "contacts.vcf",
                "type" to "contacts",
                "count" to 1,
                "bytes" to 10,
                "sha256" to "b".repeat(64),
            ),
        ),
        device: Map<String, Any?>? = mapOf("manufacturer" to "Google", "model" to "x", "sdkInt" to 36),
        includeFormatVersion: Boolean = true,
    ): ByteArray {
        val root = linkedMapOf<String, Any?>(
            "format" to format,
            "app" to BackupFormat.APP_ID,
            "appVersion" to "0.1.0",
            "createdAt" to createdAt,
            "counts" to counts,
            "files" to files,
            "payloadSha256" to payloadSha256,
        )
        if (includeFormatVersion) root["formatVersion"] = 1
        if (device != null) root["device"] = device
        return MiniJson.stringify(root).toByteArray(Charsets.UTF_8)
    }

    @Test
    fun parseManifestRejectsInvalidTopLevelFields() {
        assertNull(BackupFormat.parseManifest("not json".toByteArray()))
        assertNull(BackupFormat.parseManifest(ByteArray(BackupFormat.MAX_HISTORY_MANIFEST_BYTES + 1)))
        assertNull(BackupFormat.parseManifest(manifestJson(format = " ")))
        assertNull(BackupFormat.parseManifest(manifestJson(format = "")))
        assertNull(BackupFormat.parseManifest(manifestJson(createdAt = 0L)))
        assertNull(BackupFormat.parseManifest(manifestJson(createdAt = -5L)))
        assertNull(BackupFormat.parseManifest(manifestJson(payloadSha256 = "abc")))
        assertNull(BackupFormat.parseManifest(manifestJson(payloadSha256 = "g".repeat(64))))
        assertNull(BackupFormat.parseManifest(manifestJson(counts = null)))
    }

    @Test
    fun parseManifestRejectsInvalidFileEntries() {
        val good = mapOf(
            "path" to "contacts.vcf",
            "type" to "contacts",
            "count" to 1,
            "bytes" to 10,
            "sha256" to "b".repeat(64),
        )
        assertNull(BackupFormat.parseManifest(manifestJson(files = listOf(good + ("path" to "  ")))))
        assertNull(BackupFormat.parseManifest(manifestJson(files = listOf(good + ("sha256" to "1234")))))
        assertNull(BackupFormat.parseManifest(manifestJson(files = listOf(good + ("sha256" to "g".repeat(64))))))
        assertNull(BackupFormat.parseManifest(manifestJson(files = listOf(good + ("count" to -1)))))
        assertNull(BackupFormat.parseManifest(manifestJson(files = listOf(good + ("bytes" to -1)))))
        assertNull(BackupFormat.parseManifest(manifestJson(files = listOf(good + ("type" to "unknown")))))
        assertNull(BackupFormat.parseManifest(manifestJson(files = listOf(good - "count"))))
        assertNull(BackupFormat.parseManifest(manifestJson(files = listOf(good - "bytes"))))
    }

    @Test
    fun parseManifestNormalizesUppercaseHashesAndDefaultsOptionalFields() {
        val raw = manifestJson(
            payloadSha256 = "AB".repeat(32),
            counts = emptyMap(),
            files = listOf(
                mapOf(
                    "path" to "contacts.vcf",
                    "type" to "contacts",
                    "count" to 0,
                    "bytes" to 0,
                    "sha256" to "CD".repeat(32),
                ),
            ),
            device = null,
            includeFormatVersion = false,
        )
        val parsed = BackupFormat.parseManifest(raw)!!
        assertEquals("ab".repeat(32), parsed.payloadSha256)
        assertEquals("cd".repeat(32), parsed.files.single().sha256)
        assertEquals(BackupCounts(), parsed.counts)
        assertEquals(DeviceInfo(), parsed.device)
        assertEquals(0, parsed.formatVersion)
        assertEquals(BackupFormat.FORMAT, parsed.format)
        assertEquals(BackupFormat.APP_ID, parsed.app)
        assertEquals("0.1.0", parsed.appVersion)
    }

    @Test
    fun inspectRejectsForeignFormatName() {
        val built = build()
        val entries = readZip(built.bytes)
        entries["manifest.json"] = entries["manifest.json"]!!.toString(Charsets.UTF_8)
            .replace("\"format\": \"zenkitbak\"", "\"format\": \"other\"")
            .toByteArray(Charsets.UTF_8)
        val outcome = BackupFormat.inspect(writeZip(entries), "foreign-format.zenkitbak")
        assertTrue(outcome is InspectOutcome.Failure)
        assertEquals("不是「本地备份」生成的 .zenkitbak 文件", outcome.message)
    }

    @Test
    fun inspectRejectsSpecificFormatVersionMessages() {
        val built = build()
        val newerEntries = readZip(built.bytes)
        newerEntries["manifest.json"] = newerEntries["manifest.json"]!!.toString(Charsets.UTF_8)
            .replace("\"formatVersion\": 1", "\"formatVersion\": 3")
            .toByteArray(Charsets.UTF_8)
        val newer = BackupFormat.inspect(writeZip(newerEntries), "v3.zenkitbak")
        assertTrue(newer is InspectOutcome.Failure)
        assertEquals("备份文件版本较新（v3），请升级应用后再导入", newer.message)

        val zeroEntries = readZip(built.bytes)
        zeroEntries["manifest.json"] = zeroEntries["manifest.json"]!!.toString(Charsets.UTF_8)
            .replace("\"formatVersion\": 1", "\"formatVersion\": 0")
            .toByteArray(Charsets.UTF_8)
        val older = BackupFormat.inspect(writeZip(zeroEntries), "v0.zenkitbak")
        assertTrue(older is InspectOutcome.Failure)
        assertEquals("不支持的备份格式版本：v0", older.message)
    }

    @Test
    fun inspectRejectsTypePathMismatchAndDuplicateManifestFiles() {
        val built = build()
        val mismatch = mutateManifest(built) { m -> filesOf(m)[0]["path"] = "other.vcf" }
        val r1 = BackupFormat.inspect(mismatch, "mismatch.zenkitbak")
        assertTrue(r1 is InspectOutcome.Failure)
        assertEquals("清单中的文件类型与路径不匹配：other.vcf", r1.message)

        val dup = mutateManifest(built) { m -> filesOf(m).add(LinkedHashMap(filesOf(m)[0])) }
        val r2 = BackupFormat.inspect(dup, "dup-files.zenkitbak")
        assertTrue(r2 is InspectOutcome.Failure)
        assertEquals("清单中存在重复文件：contacts.vcf", r2.message)
    }

    @Test
    fun inspectRejectsManifestBytesAndShaMismatchesForPayloadFiles() {
        val built = build()
        val sizeBad = mutateManifest(built) { m -> filesOf(m)[0]["bytes"] = 1L }
        val r1 = BackupFormat.inspect(sizeBad, "size.zenkitbak")
        assertTrue(r1 is InspectOutcome.Failure)
        assertEquals("数据文件大小与清单不一致：contacts.vcf", r1.message)

        val shaBad = mutateManifest(built) { m -> filesOf(m)[0]["sha256"] = "0".repeat(64) }
        val r2 = BackupFormat.inspect(shaBad, "sha.zenkitbak")
        assertTrue(r2 is InspectOutcome.Failure)
        assertEquals("数据文件校验失败（SHA-256 不一致）：contacts.vcf", r2.message)
    }

    @Test
    fun inspectRejectsPayloadShaMismatch() {
        val built = build()
        val tampered = mutateManifest(built) { m -> m["payloadSha256"] = "0".repeat(64) }
        val outcome = BackupFormat.inspect(tampered, "payload-sha.zenkitbak")
        assertTrue(outcome is InspectOutcome.Failure)
        assertEquals("清单校验值不一致（payloadSha256）", outcome.message)
    }

    @Test
    fun inspectAcceptsSubsetWithoutContactsAndOnlyPacksSelectedTypes() {
        val payload = samplePayload()
        val smsOnly = build(
            payload = payload,
            selection = BackupSelection(contacts = false, sms = true, callLogs = false, calendar = false),
        )
        val entries = readZip(smsOnly.bytes)
        assertEquals(listOf("manifest.json", "checksums.sha256", "sms.json"), entries.keys.toList())
        assertFalse(entries.containsKey("contacts.vcf"))
        assertEquals(listOf(DataType.SMS), smsOnly.manifest.files.map { it.type })

        val outcome = BackupFormat.inspect(smsOnly.bytes, "sms-only.zenkitbak")
        assertTrue(outcome is InspectOutcome.Success)
        assertEquals(BackupCounts(sms = payload.sms.size), outcome.preview.counts)
        assertTrue(outcome.preview.payload.contacts.isEmpty())
        assertEquals(payload.sms, outcome.preview.payload.sms)

        val calendarOnly = build(
            payload = payload,
            selection = BackupSelection(contacts = false, sms = false, callLogs = false, calendar = true),
        )
        val calendarOutcome = BackupFormat.inspect(calendarOnly.bytes, "calendar-only.zenkitbak")
        assertTrue(calendarOutcome is InspectOutcome.Success)
        assertEquals(BackupCounts(calendarEvents = payload.calendarEvents.size), calendarOutcome.preview.counts)
    }

    @Test
    fun inspectRejectsUndeclaredPayloadFile() {
        val onlyContacts = build(selection = BackupSelection(sms = false, callLogs = false, calendar = false))
        val withExtra = readZip(onlyContacts.bytes)
        withExtra["sms.json"] = "[]".toByteArray()
        val r1 = BackupFormat.inspect(writeZip(withExtra), "undeclared-payload.zenkitbak")
        assertTrue(r1 is InspectOutcome.Failure)
        assertEquals("归档包含未在清单中声明的数据文件：sms.json", r1.message)
    }

    @Test
    fun inspectRejectsMissingChecksumsEntryAndOrphanArchiveEntry() {
        val built = build()
        val entries = readZip(built.bytes)
        val noChecksums = LinkedHashMap(entries)
        noChecksums.remove("checksums.sha256")
        val r1 = BackupFormat.inspect(writeZip(noChecksums), "no-checksums.zenkitbak")
        assertTrue(r1 is InspectOutcome.Failure)
        assertEquals("备份文件缺少 checksums.sha256 校验清单", r1.message)

        val orphan = LinkedHashMap(entries)
        orphan["extra.bin"] = "x".toByteArray()
        val r2 = BackupFormat.inspect(writeZip(orphan), "orphan.zenkitbak")
        assertTrue(r2 is InspectOutcome.Failure)
        assertEquals("归档包含未在校验清单中声明的条目：extra.bin", r2.message)
    }

    @Test
    fun inspectReportsDecodeFailuresForCorruptPayloads() {
        val built = build()
        val badCalls = replaceEntryAndResign(built, "call_logs.json", "{}".toByteArray())
        val r1 = BackupFormat.inspect(badCalls, "bad-calls.zenkitbak")
        assertTrue(r1 is InspectOutcome.Failure)
        assertEquals("备份数据解析失败：通话记录数据不是数组", r1.message)

        val badCalendar = replaceEntryAndResign(built, "calendar.json", "{}".toByteArray())
        val r2 = BackupFormat.inspect(badCalendar, "bad-calendar.zenkitbak")
        assertTrue(r2 is InspectOutcome.Failure)
        assertEquals("备份数据解析失败：日历数据不是数组", r2.message)

        val badSmsRow = replaceEntryAndResign(built, "sms.json", "[1]".toByteArray())
        val r3 = BackupFormat.inspect(badSmsRow, "bad-sms.zenkitbak")
        assertTrue(r3 is InspectOutcome.Failure)
        assertEquals("备份数据解析失败：短信条目格式无效", r3.message)

        val badCallRow = replaceEntryAndResign(built, "call_logs.json", "[1]".toByteArray())
        val r4 = BackupFormat.inspect(badCallRow, "bad-call-row.zenkitbak")
        assertTrue(r4 is InspectOutcome.Failure)
        assertEquals("备份数据解析失败：通话记录条目格式无效", r4.message)

        val badCalRow = replaceEntryAndResign(built, "calendar.json", "[1]".toByteArray())
        val r5 = BackupFormat.inspect(badCalRow, "bad-cal-row.zenkitbak")
        assertTrue(r5 is InspectOutcome.Failure)
        assertEquals("备份数据解析失败：日历条目格式无效", r5.message)
    }

    @Test
    fun inspectDetectsPerFileCountAndTotalCountsMismatch() {
        val built = build()
        val emptySms = replaceEntryAndResign(built, "sms.json", "[]".toByteArray())
        val r1 = BackupFormat.inspect(emptySms, "count-mismatch.zenkitbak")
        assertTrue(r1 is InspectOutcome.Failure)
        assertEquals("清单条目数与实际数据不一致：sms.json", r1.message)

        val wrongCounts = resignManifestOnly(built) { m -> countsOf(m)["contacts"] = 5 }
        val r2 = BackupFormat.inspect(wrongCounts, "counts-mismatch.zenkitbak")
        assertTrue(r2 is InspectOutcome.Failure)
        assertEquals("清单统计数量与实际数据不一致", r2.message)
    }

    @Test
    fun inspectRejectsEmptyAndNonZipWithClearMessages() {
        val empty = BackupFormat.inspect(ByteArray(0), "e.zenkitbak")
        assertTrue(empty is InspectOutcome.Failure)
        assertEquals("备份文件为空", empty.message)

        val notZip = BackupFormat.inspect("not a zip".toByteArray(), "x.zenkitbak")
        assertTrue(notZip is InspectOutcome.Failure)
        assertEquals("备份文件不是有效的 ZIP 归档", notZip.message)

        val emptyZip = BackupFormat.inspect(writeZip(emptyMap()), "empty-zip.zenkitbak")
        assertTrue(emptyZip is InspectOutcome.Failure)
        assertEquals("备份文件不是有效的 ZIP 归档", emptyZip.message)

        // 截断的 ZIP 归档在解压条目时出错，提示已损坏
        val payload = ByteArray(4096) { (it * 37 % 251).toByte() }
        val truncated = writeZip(mapOf("manifest.json" to payload)).let { it.copyOf(it.size / 2) }
        val corrupt = BackupFormat.inspect(truncated, "corrupt.zenkitbak")
        assertTrue(corrupt is InspectOutcome.Failure, corrupt.toString())
        assertEquals("备份文件不是有效的 ZIP 归档或已损坏", corrupt.message)
    }

    @Test
    fun extractManifestBytesSkipsDirectoriesAndReturnsNullWhenMissingOrOversized() {
        assertNull(BackupFormat.extractManifestBytes(writeZip(emptyMap()).inputStream()))
        assertNull(BackupFormat.extractManifestBytes(writeZip(mapOf("sms.json" to "[]".toByteArray())).inputStream()))
        val oversized = writeZip(
            mapOf(
                "manifest.json" to ByteArray(BackupFormat.MAX_HISTORY_MANIFEST_BYTES + 16) { 'a'.code.toByte() },
            ),
        )
        assertNull(BackupFormat.extractManifestBytes(oversized.inputStream()))

        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("dir/"))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write("{\"a\":1}".toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        assertEquals(
            "{\"a\":1}",
            BackupFormat.extractManifestBytes(out.toByteArray().inputStream())!!.toString(Charsets.UTF_8),
        )
    }

    @Test
    fun selectedCountsPayloadDigestAndSha256AreConsistent() {
        val payload = samplePayload()
        assertEquals(
            BackupCounts(2, 0, 0, 0),
            BackupFormat.selectedCounts(payload, BackupSelection(sms = false, callLogs = false, calendar = false)),
        )
        assertEquals(
            BackupCounts(2, 2, 0, 1),
            BackupFormat.selectedCounts(payload, BackupSelection(callLogs = false)),
        )
        assertEquals(
            BackupCounts(0, 2, 0, 0),
            BackupFormat.selectedCounts(
                payload,
                BackupSelection(contacts = false, sms = true, callLogs = false, calendar = false),
            ),
        )
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            BackupFormat.sha256Hex("abc".toByteArray(Charsets.UTF_8)),
        )
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            BackupFormat.sha256Hex(ByteArray(0)),
        )
        assertEquals(BackupFormat.sha256Hex(ByteArray(0)), BackupFormat.payloadDigest(emptyList()))
        val file = ManifestFile("sms.json", DataType.SMS, 1, 2, "a".repeat(64))
        assertEquals(
            BackupFormat.sha256Hex("sms.json:${"a".repeat(64)}\n".toByteArray(Charsets.UTF_8)),
            BackupFormat.payloadDigest(listOf(file)),
        )
        assertEquals("contacts.vcf", BackupFormat.entryName(DataType.CONTACTS))
        assertEquals("sms.json", BackupFormat.entryName(DataType.SMS))
        assertEquals("call_logs.json", BackupFormat.entryName(DataType.CALL_LOGS))
        assertEquals("calendar.json", BackupFormat.entryName(DataType.CALENDAR))
        assertEquals("media.json", BackupFormat.entryName(DataType.MEDIA))
        assertEquals(
            listOf("contacts.vcf", "sms.json", "call_logs.json", "calendar.json", "media.json"),
            BackupFormat.payloadEntries.keys.toList(),
        )
        assertEquals(DataType.CALENDAR, BackupFormat.payloadEntries["calendar.json"])
        assertEquals(DataType.MEDIA, BackupFormat.payloadEntries["media.json"])
    }
}

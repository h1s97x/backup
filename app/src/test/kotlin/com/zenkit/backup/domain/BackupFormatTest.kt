package com.zenkit.backup.domain

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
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
        val preview = (outcome as InspectOutcome.Success).preview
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
        val payload = (outcome as InspectOutcome.Success).preview.payload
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
        entries["manifest.json"] = manifestText.replace("\"formatVersion\": 1", "\"formatVersion\": 2").toByteArray()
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
}

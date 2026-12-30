package com.zenkit.backup.domain

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.SequenceInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BackupFormatStreamingTest {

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
        ),
        sms = listOf(SmsRecord(address = "10086", date = createdAt - 1000, type = 1, body = "验证码 123456")),
        callLogs = listOf(CallLogRecord(number = "10086", date = createdAt - 2000, durationSeconds = 12, type = 1, name = "客服")),
        calendarEvents = listOf(
            CalendarEventRecord(
                id = 1,
                title = "会议",
                startMillis = createdAt + 1000,
                endMillis = createdAt + 2000,
                timeZone = "Asia/Shanghai",
            ),
        ),
    )

    private fun sampleRequest() = BackupArchiveBuildRequest(
        payload = samplePayload(),
        selection = BackupSelection(),
        appVersion = "0.1.0",
        createdAt = createdAt,
        device = DeviceInfo("Google", "sdk_gphone64_x86_64", 36),
    )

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

    private fun tempDir(prefix: String): File {
        val dir = File.createTempFile(prefix, "")
        dir.delete()
        assertTrue(dir.mkdirs())
        return dir
    }

    private class ZeroStream(private var remaining: Long) : InputStream() {
        override fun read(): Int = if (remaining > 0) {
            remaining--
            0
        } else {
            -1
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0L) return -1
            val count = minOf(len.toLong(), remaining).toInt()
            b.fill(0, off, off + count)
            remaining -= count
            return count
        }
    }

    @Test
    fun writeArchiveStreamsToOutputMatchesBuildArchiveAndCleansSpool() {
        val spoolDir = tempDir("zenkit-writer-spool-")
        val archiveFile = File.createTempFile("zenkit-archive-", ".zenkitbak")
        try {
            val request = sampleRequest()
            val written = archiveFile.outputStream().use { out ->
                BackupFormat.writeArchive(request, out, spoolDir)
            }
            val built = BackupFormat.buildArchive(request)
            assertEquals(built.manifest, written.manifest)
            assertEquals(built.checksumsText, written.checksumsText)
            val bytes = archiveFile.readBytes()
            assertEquals(bytes.size.toLong(), written.sizeBytes)
            assertEquals(BackupFormat.sha256Hex(bytes), written.checksum)
            assertTrue(spoolDir.listFiles().orEmpty().isEmpty(), "写入后应删除全部临时条目文件")
            assertEquals(
                listOf("manifest.json", "checksums.sha256", "contacts.vcf", "sms.json", "call_logs.json", "calendar.json"),
                readZip(bytes).keys.toList(),
            )
            val outcome = BackupFormat.inspect(bytes, "streamed.zenkitbak")
            assertTrue(outcome is InspectOutcome.Success, outcome.toString())
            assertEquals(samplePayload(), outcome.preview.payload)
            assertEquals(bytes.size.toLong(), outcome.preview.sizeBytes)
        } finally {
            spoolDir.deleteRecursively()
            archiveFile.delete()
        }
    }

    @Test
    fun vCardWriteProducesSameTextAsEncodeAndJsonRowsStayCompatible() {
        val contacts = samplePayload().contacts + ContactRecord(
            displayName = "很长".repeat(40),
            phones = listOf(LabeledValue("13900000000", "WORK")),
        )
        val sb = StringBuilder()
        VCardCodec.write(contacts, sb)
        assertEquals(VCardCodec.encode(contacts), sb.toString())
        val payload = samplePayload()
        val built = BackupFormat.buildArchive(sampleRequest())
        val entries = readZip(built.bytes)
        assertEquals(BackupFormat.encodeContacts(payload.contacts).toString(Charsets.UTF_8), entries["contacts.vcf"]!!.toString(Charsets.UTF_8))
        assertEquals(BackupFormat.encodeSms(payload.sms).toString(Charsets.UTF_8), entries["sms.json"]!!.toString(Charsets.UTF_8))
    }

    @Test
    fun inspectStreamAcceptsArchiveBeyondOld64MbLimitAndCleansSpool() {
        val built = BackupFormat.buildArchive(sampleRequest())
        val trailingBytes = 64L * 1024 * 1024 + 4096L
        val totalSize = built.bytes.size.toLong() + trailingBytes
        val spoolDir = tempDir("zenkit-inspect-spool-")
        try {
            val stream = SequenceInputStream(built.bytes.inputStream(), ZeroStream(trailingBytes))
            val outcome = BackupFormat.inspect(stream, totalSize, "large.zenkitbak", spoolDir)
            assertTrue(outcome is InspectOutcome.Success, outcome.toString())
            assertEquals(totalSize, outcome.preview.sizeBytes)
            assertEquals(samplePayload(), outcome.preview.payload)
            assertTrue(spoolDir.listFiles().orEmpty().isEmpty(), "校验后应删除全部临时条目文件")
        } finally {
            spoolDir.deleteRecursively()
        }
    }

    @Test
    fun inspectStreamAcceptsEntryBeyondOld16MbLimit() {
        val contacts = BackupFormat.encodeContacts(samplePayload().contacts)
        val smsBytes = (ByteArray(16 * 1024 * 1024 + 64) { ' '.code.toByte() } + "{}".toByteArray())
        val files = listOf(
            ManifestFile("contacts.vcf", DataType.CONTACTS, 1, contacts.size.toLong(), BackupFormat.sha256Hex(contacts)),
            ManifestFile("sms.json", DataType.SMS, 1, smsBytes.size.toLong(), BackupFormat.sha256Hex(smsBytes)),
        )
        val manifest = BackupManifest(
            format = BackupFormat.FORMAT,
            formatVersion = BackupFormat.FORMAT_VERSION,
            app = BackupFormat.APP_ID,
            appVersion = "0.1.0",
            createdAt = createdAt,
            device = DeviceInfo("Google", "x", 36),
            counts = BackupCounts(contacts = 1, sms = 1),
            files = files,
            payloadSha256 = BackupFormat.payloadDigest(files),
        )
        val manifestBytes = BackupFormat.encodeManifest(manifest)
        val checksums = buildString {
            for (file in files) append(file.sha256).append("  ").append(file.path).append('\n')
            append(BackupFormat.sha256Hex(manifestBytes)).append("  manifest.json\n")
        }
        val archive = writeZip(
            linkedMapOf(
                "manifest.json" to manifestBytes,
                "checksums.sha256" to checksums.toByteArray(Charsets.UTF_8),
                "contacts.vcf" to contacts,
                "sms.json" to smsBytes,
            ),
        )
        val spoolDir = tempDir("zenkit-big-entry-spool-")
        try {
            val outcome = BackupFormat.inspect(archive.inputStream(), archive.size.toLong(), "big-entry.zenkitbak", spoolDir)
            assertTrue(outcome is InspectOutcome.Failure)
            // 超过旧 16 MB 条目限制后仍进入数据解析阶段，而不是报“条目过大”
            assertEquals("备份数据解析失败：短信数据不是数组", outcome.message)
            assertTrue(spoolDir.listFiles().orEmpty().isEmpty())
        } finally {
            spoolDir.deleteRecursively()
        }
    }

    @Test
    fun inspectStreamDetectsCorruptionAndCleansSpoolFiles() {
        val spoolDir = tempDir("zenkit-corrupt-spool-")
        try {
            val empty = BackupFormat.inspect(ByteArray(0).inputStream(), 0L, "empty.zenkitbak", spoolDir)
            assertTrue(empty is InspectOutcome.Failure)
            assertEquals("备份文件为空", empty.message)

            val notZip = "not a zip".toByteArray()
            val nonZip = BackupFormat.inspect(notZip.inputStream(), notZip.size.toLong(), "x.zenkitbak", spoolDir)
            assertTrue(nonZip is InspectOutcome.Failure)
            assertEquals("备份文件不是有效的 ZIP 归档", nonZip.message)

            val built = BackupFormat.buildArchive(sampleRequest())
            val truncated = built.bytes.copyOf(built.bytes.size / 2)
            val corrupt = BackupFormat.inspect(truncated.inputStream(), truncated.size.toLong(), "corrupt.zenkitbak", spoolDir)
            assertTrue(corrupt is InspectOutcome.Failure)
            assertEquals("备份文件不是有效的 ZIP 归档或已损坏", corrupt.message)

            val slip = writeZip(
                linkedMapOf(
                    "manifest.json" to "{}".toByteArray(),
                    "../evil.txt" to "x".toByteArray(),
                ),
            )
            val slipOutcome = BackupFormat.inspect(slip.inputStream(), slip.size.toLong(), "slip.zenkitbak", spoolDir)
            assertTrue(slipOutcome is InspectOutcome.Failure)
            assertEquals("备份归档包含非法路径：../evil.txt", slipOutcome.message)
            assertTrue(spoolDir.listFiles().orEmpty().isEmpty(), "失败路径也应清理临时条目文件")
        } finally {
            spoolDir.deleteRecursively()
        }
    }
}

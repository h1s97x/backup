package com.zenkit.backup.domain

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class BackupFormatEncryptionTest {

    private val createdAt = 1_767_000_000_000L

    private fun samplePayload() = BackupPayload(
        contacts = listOf(
            ContactRecord(
                displayName = "加密联系人",
                phones = listOf(LabeledValue("13800000001", "CELL")),
                note = "加密备份中的备注",
            ),
        ),
        sms = listOf(
            SmsRecord(address = "10086", date = createdAt - 60_000, type = 1, body = "加密短信内容", read = true),
        ),
        callLogs = listOf(
            CallLogRecord(number = "10086", date = createdAt - 120_000, durationSeconds = 30, type = 1, name = "客服"),
        ),
        calendarEvents = listOf(
            CalendarEventRecord(id = 3, title = "加密日程", startMillis = createdAt, endMillis = createdAt + 3_600_000),
        ),
    )

    private fun request(
        payload: BackupPayload = samplePayload(),
        selection: BackupSelection = BackupSelection(),
    ) = BackupArchiveBuildRequest(
        payload = payload,
        selection = selection,
        appVersion = "0.1.0",
        createdAt = createdAt,
        device = DeviceInfo("Google", "sdk_gphone64_x86_64", 36),
    )

    private fun buildEncrypted(
        password: String,
        payload: BackupPayload = samplePayload(),
        selection: BackupSelection = BackupSelection(),
    ): Pair<WrittenArchive, ByteArray> {
        val spool = File.createTempFile("backup-enc-write-", "")
        if (!spool.delete() || !spool.mkdirs()) error("无法创建临时目录")
        try {
            val out = ByteArrayOutputStream()
            val written = BackupFormat.writeArchive(request(payload, selection), out, spool, password)
            return written to out.toByteArray()
        } finally {
            spool.deleteRecursively()
        }
    }

    private fun buildPlain(): ByteArray = BackupFormat.buildArchive(request()).bytes

    @Test
    fun encryptedArchiveRoundTripsWithCorrectPasswordAndMarksPreview() {
        val (written, bytes) = buildEncrypted("backup-pass")
        val text = bytes.toString(Charsets.ISO_8859_1)
        assertTrue(text.startsWith("${BackupCrypto.MAGIC}\n"))
        assertFalse(text.startsWith("PK"))
        assertEquals(bytes.size.toLong(), written.sizeBytes)
        assertEquals(BackupFormat.sha256Hex(bytes), written.checksum)
        assertEquals(BackupCounts(1, 1, 1, 1), written.manifest.counts)

        assertEquals(
            InspectOutcome.NeedsPassword,
            BackupFormat.inspect(bytes, "Backup_enc.zenkitbak"),
        )
        val wrong = BackupFormat.inspect(bytes, "Backup_enc.zenkitbak", "wrong-pass")
        assertEquals(
            InspectOutcome.Failure(BackupCrypto.MESSAGE_WRONG_PASSWORD),
            wrong,
        )
        val outcome = BackupFormat.inspect(bytes, "Backup_enc.zenkitbak", "backup-pass")
        assertIs<InspectOutcome.Success>(outcome)
        val preview = outcome.preview
        assertTrue(preview.encrypted)
        assertEquals("Backup_enc.zenkitbak", preview.fileName)
        assertEquals(createdAt, preview.createdAt)
        assertEquals(bytes.size.toLong(), preview.sizeBytes)
        assertEquals(samplePayload(), preview.payload)
        assertEquals(BackupCounts(1, 1, 1, 1), preview.counts)
        assertEquals(written.manifest, preview.manifest)
    }

    @Test
    fun encryptedArchiveInspectsThroughStreamingApi() {
        val (written, bytes) = buildEncrypted("stream-pass")
        val outcome = BackupFormat.inspect(
            ByteArrayInputStream(bytes),
            bytes.size.toLong(),
            "Backup_stream.zenkitbak",
            null,
            "stream-pass",
        )
        assertIs<InspectOutcome.Success>(outcome)
        assertTrue(outcome.preview.encrypted)
        assertEquals(samplePayload(), outcome.preview.payload)
        assertEquals(written.manifest, outcome.preview.manifest)
    }

    @Test
    fun legacyUnencryptedArchiveRemainsCompatibleWithOrWithoutPassword() {
        val plain = buildPlain()
        val withoutPassword = BackupFormat.inspect(plain, "legacy.zenkitbak")
        assertIs<InspectOutcome.Success>(withoutPassword)
        assertFalse(withoutPassword.preview.encrypted)
        assertContentEquals(samplePayload().contacts, withoutPassword.preview.payload.contacts)

        val withPassword = BackupFormat.inspect(plain, "legacy.zenkitbak", "ignored-for-plain")
        assertIs<InspectOutcome.Success>(withPassword)
        assertFalse(withPassword.preview.encrypted)
        assertEquals(samplePayload(), withPassword.preview.payload)
    }

    @Test
    fun encryptedArchiveOnlyPacksSelectedTypes() {
        val selection = BackupSelection(contacts = false, sms = true, callLogs = false, calendar = false)
        val (written, bytes) = buildEncrypted("subset-pass", selection = selection)
        assertEquals(listOf("sms.json"), written.manifest.files.map { it.path })
        assertEquals(BackupCounts(sms = 1), written.manifest.counts)

        val outcome = BackupFormat.inspect(bytes, "Backup_sms_only.zenkitbak", "subset-pass")
        assertIs<InspectOutcome.Success>(outcome)
        assertTrue(outcome.preview.encrypted)
        assertEquals(BackupCounts(sms = 1), outcome.preview.counts)
        assertTrue(outcome.preview.payload.contacts.isEmpty())
        assertEquals(samplePayload().sms, outcome.preview.payload.sms)
    }

    @Test
    fun tamperedOrTruncatedEncryptedArchiveReturnsCorruptedFailure() {
        val (_, bytes) = buildEncrypted("tamper-pass")
        var headerEnd = 0
        var newlines = 0
        for (index in bytes.indices) {
            if (bytes[index] == '\n'.code.toByte()) {
                newlines++
                if (newlines == 2) {
                    headerEnd = index + 1
                    break
                }
            }
        }
        assertTrue(headerEnd > 0)
        val tamperedBody = bytes.copyOf()
        tamperedBody[headerEnd + 20] = (tamperedBody[headerEnd + 20].toInt() xor 0x5A).toByte()
        assertEquals(
            InspectOutcome.Failure(BackupCrypto.MESSAGE_CORRUPTED),
            BackupFormat.inspect(tamperedBody, "tampered.zenkitbak", "tamper-pass"),
        )

        val tamperedTag = bytes.copyOf()
        tamperedTag[tamperedTag.lastIndex] = (tamperedTag[tamperedTag.lastIndex].toInt() xor 0x01).toByte()
        assertEquals(
            InspectOutcome.Failure(BackupCrypto.MESSAGE_CORRUPTED),
            BackupFormat.inspect(tamperedTag, "tampered-tag.zenkitbak", "tamper-pass"),
        )

        val truncated = bytes.copyOfRange(0, bytes.size - 6)
        assertEquals(
            InspectOutcome.Failure(BackupCrypto.MESSAGE_CORRUPTED),
            BackupFormat.inspect(truncated, "truncated.zenkitbak", "tamper-pass"),
        )
    }

    @Test
    fun malformedEncryptedHeaderReturnsBadHeaderFailure() {
        val bytes = "${BackupCrypto.MAGIC}\n{\"format\":\"zenkitbak-enc\"}\nrest".toByteArray()
        assertEquals(
            InspectOutcome.Failure(BackupCrypto.MESSAGE_BAD_HEADER),
            BackupFormat.inspect(bytes, "bad-header.zenkitbak", "any-pass"),
        )
    }

    @Test
    fun writeArchiveRejectsInvalidPassword() {
        val spool = File.createTempFile("backup-enc-invalid-", "")
        if (!spool.delete() || !spool.mkdirs()) error("无法创建临时目录")
        try {
            assertFailsWith<IllegalArgumentException> {
                BackupFormat.writeArchive(request(), ByteArrayOutputStream(), spool, "abc")
            }
            assertFailsWith<IllegalArgumentException> {
                BackupFormat.writeArchive(request(), ByteArrayOutputStream(), spool, "   ")
            }
        } finally {
            spool.deleteRecursively()
        }
    }
}

package com.zenkit.backup.domain

import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BackupFormatPreparedEntryTest {

    private val createdAt = 1_767_000_000_000L

    private fun payload() = BackupPayload(
        contacts = listOf(
            ContactRecord(
                displayName = "测试联系人甲",
                givenName = "甲",
                familyName = "测试",
                phones = listOf(LabeledValue("13800000001", "CELL")),
                note = "备注",
            ),
        ),
        sms = listOf(SmsRecord(address = "10086", date = createdAt - 1000, type = 1, body = "验证码 123456")),
    )

    private fun request(
        selection: BackupSelection = BackupSelection(contacts = true, sms = true, callLogs = false, calendar = false),
    ) = BackupArchiveBuildRequest(
        payload = payload(),
        selection = selection,
        appVersion = "0.0.2",
        createdAt = createdAt,
        device = DeviceInfo("Google", "sdk_gphone64_x86_64", 36),
    )

    private fun tempDir(prefix: String): File {
        val dir = File.createTempFile(prefix, "")
        dir.delete()
        assertTrue(dir.mkdirs())
        return dir
    }

    private fun write(
        request: BackupArchiveBuildRequest,
        spoolDir: File,
        prepared: Map<DataType, PreparedEntry> = emptyMap(),
    ): Pair<WrittenArchive, ByteArray> {
        val out = ByteArrayOutputStream()
        val written = BackupFormat.writeArchive(request, out, spoolDir, prepared = prepared)
        return written to out.toByteArray()
    }

    @Test
    fun prepareEntryWritesFileWithSizeDigestAndCount() {
        val dir = tempDir("zenkit-prepared-")
        try {
            val entry = BackupFormat.prepareEntry(DataType.CONTACTS, payload(), dir)
            assertTrue(entry.file.isFile)
            assertEquals(DataType.CONTACTS, entry.type)
            assertEquals(1, entry.count)
            assertEquals(entry.file.length(), entry.sizeBytes)
            assertEquals(BackupFormat.sha256Hex(entry.file.readBytes()), entry.sha256)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun prepareEntryUsesGivenFileName() {
        val dir = tempDir("zenkit-prepared-name-")
        try {
            val entry = BackupFormat.prepareEntry(DataType.SMS, payload(), dir, fileName = "resume-1-sms.tmp")
            assertEquals("resume-1-sms.tmp", entry.file.name)
            assertEquals(dir, entry.file.parentFile)
            assertEquals(listOf("resume-1-sms.tmp"), dir.list()?.sorted())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun prepareEntryRejectsUnsafeFileName() {
        val dir = tempDir("zenkit-prepared-unsafe-")
        try {
            assertFailsWith<IllegalArgumentException> {
                BackupFormat.prepareEntry(DataType.SMS, payload(), dir, fileName = "../escape.tmp")
            }
            assertFailsWith<IllegalArgumentException> {
                BackupFormat.prepareEntry(DataType.SMS, payload(), dir, fileName = "sub/dir.tmp")
            }
            assertFailsWith<IllegalArgumentException> {
                BackupFormat.prepareEntry(DataType.SMS, payload(), dir, fileName = " ")
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun writeArchiveReusesPreparedEntriesAndKeepsFiles() {
        val dir = tempDir("zenkit-prepared-reuse-")
        try {
            val prepared = BackupFormat.prepareEntry(DataType.CONTACTS, payload(), dir, fileName = "resume-1-contacts.tmp")
            val (written, bytes) = write(request(), dir, mapOf(DataType.CONTACTS to prepared))
            assertTrue(prepared.file.isFile, "复用的暂存文件不应被写入流程删除")
            val contacts = written.manifest.files.first { it.type == DataType.CONTACTS }
            assertEquals(prepared.sha256, contacts.sha256)
            assertEquals(prepared.sizeBytes, contacts.bytes)
            assertEquals(prepared.count, contacts.count)
            val outcome = BackupFormat.inspect(bytes, "reused.zenkitbak")
            assertTrue(outcome is InspectOutcome.Success, outcome.toString())
            assertEquals(payload().contacts, outcome.preview.payload.contacts)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun reusedArchiveMatchesFreshArchiveManifest() {
        val freshDir = tempDir("zenkit-prepared-fresh-")
        val reuseDir = tempDir("zenkit-prepared-reuse2-")
        try {
            val (fresh, _) = write(request(), freshDir)
            val prepared = BackupFormat.prepareEntry(DataType.SMS, payload(), reuseDir, fileName = "resume-1-sms.tmp")
            val (reused, _) = write(request(), reuseDir, mapOf(DataType.SMS to prepared))
            assertEquals(fresh.manifest.files, reused.manifest.files)
            assertEquals(fresh.manifest.payloadSha256, reused.manifest.payloadSha256)
            assertEquals(fresh.manifest.counts, reused.manifest.counts)
            assertEquals(fresh.checksumsText, reused.checksumsText)
        } finally {
            freshDir.deleteRecursively()
            reuseDir.deleteRecursively()
        }
    }

    @Test
    fun writeArchiveFallsBackWhenPreparedFileIsMissing() {
        val dir = tempDir("zenkit-prepared-missing-")
        try {
            val prepared = BackupFormat.prepareEntry(DataType.CONTACTS, payload(), dir, fileName = "resume-1-contacts.tmp")
            prepared.file.delete()
            val (written, bytes) = write(request(), dir, mapOf(DataType.CONTACTS to prepared))
            val contacts = written.manifest.files.first { it.type == DataType.CONTACTS }
            assertEquals(1, contacts.count)
            assertTrue(contacts.bytes > 0L)
            assertTrue(BackupFormat.inspect(bytes, "fallback.zenkitbak") is InspectOutcome.Success)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun writeArchiveFallsBackWhenPreparedSizeDiffers() {
        val dir = tempDir("zenkit-prepared-size-")
        try {
            val real = BackupFormat.prepareEntry(DataType.CONTACTS, payload(), dir, fileName = "resume-1-contacts.tmp")
            val tampered = real.copy(sizeBytes = real.sizeBytes + 1L, sha256 = "0".repeat(64), count = 99)
            val (written, bytes) = write(request(), dir, mapOf(DataType.CONTACTS to tampered))
            val contacts = written.manifest.files.first { it.type == DataType.CONTACTS }
            assertEquals(real.sha256, contacts.sha256)
            assertEquals(1, contacts.count)
            assertTrue(BackupFormat.inspect(bytes, "fallback-size.zenkitbak") is InspectOutcome.Success)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun writeArchiveIgnoresPreparedEntriesForUnselectedTypes() {
        val dir = tempDir("zenkit-prepared-unselected-")
        try {
            val prepared = BackupFormat.prepareEntry(DataType.CONTACTS, payload(), dir, fileName = "resume-1-contacts.tmp")
            val smsOnly = request(BackupSelection(contacts = false, sms = true, callLogs = false, calendar = false))
            val (written, _) = write(smsOnly, dir, mapOf(DataType.CONTACTS to prepared))
            assertEquals(listOf(DataType.SMS), written.manifest.files.map { it.type })
            assertTrue(prepared.file.isFile)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun writeArchiveDeletesOnlyOwnedSpoolFiles() {
        val dir = tempDir("zenkit-prepared-owned-")
        try {
            val prepared = BackupFormat.prepareEntry(DataType.CONTACTS, payload(), dir, fileName = "resume-1-contacts.tmp")
            write(request(), dir, mapOf(DataType.CONTACTS to prepared))
            assertEquals(listOf("resume-1-contacts.tmp"), dir.list()?.sorted())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun writeArchiveWithoutPreparedLeavesNoSpoolFiles() {
        val dir = tempDir("zenkit-prepared-clean-")
        try {
            write(request(), dir)
            assertEquals(0, dir.list()?.size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun preparedEntryOfAnotherTypeIsNotReused() {
        val dir = tempDir("zenkit-prepared-type-")
        try {
            val sms = BackupFormat.prepareEntry(DataType.SMS, payload(), dir, fileName = "resume-1-sms.tmp")
            val (written, bytes) = write(request(), dir, mapOf(DataType.CONTACTS to sms))
            val contacts = written.manifest.files.first { it.type == DataType.CONTACTS }
            assertEquals(1, contacts.count)
            assertFalse(contacts.sha256 == sms.sha256)
            assertTrue(sms.file.isFile, "类型不匹配的暂存文件不应被复用或删除")
            assertTrue(BackupFormat.inspect(bytes, "mismatch.zenkitbak") is InspectOutcome.Success)
        } finally {
            dir.deleteRecursively()
        }
    }
}

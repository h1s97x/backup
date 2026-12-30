package com.zenkit.backup.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BackupVerificationTest {

    private val createdAt = 1_767_000_000_000L

    private val files = listOf(
        ManifestFile(
            path = BackupFormat.CONTACTS_ENTRY,
            type = DataType.CONTACTS,
            count = 2,
            bytes = 512L,
            sha256 = "a".repeat(64),
        ),
        ManifestFile(
            path = BackupFormat.SMS_ENTRY,
            type = DataType.SMS,
            count = 1,
            bytes = 128L,
            sha256 = "b".repeat(64),
        ),
    )

    private fun manifest() = BackupManifest(
        format = BackupFormat.FORMAT,
        formatVersion = BackupFormat.FORMAT_VERSION,
        app = BackupFormat.APP_ID,
        appVersion = "0.0.2",
        createdAt = createdAt,
        device = DeviceInfo("Google", "sdk_gphone64_x86_64", 36),
        counts = BackupCounts(contacts = 2, sms = 1),
        files = files,
        payloadSha256 = BackupFormat.payloadDigest(files),
    )

    private fun preview(encrypted: Boolean = false) = ImportPreview(
        fileName = "Backup_20261231_101010.zenkitbak",
        createdAt = createdAt,
        sizeBytes = 4096L,
        manifest = manifest(),
        payload = BackupPayload(),
        encrypted = encrypted,
    )

    private fun exportInfo(encrypted: Boolean = false) = ExportInfo(
        fileName = "Backup_20261231_101010.zenkitbak",
        sizeBytes = 4096L,
        checksum = "c".repeat(64),
        counts = BackupCounts(contacts = 2, sms = 1),
        createdAt = createdAt,
        location = "文档/Backup",
        encrypted = encrypted,
        files = files,
    )

    @Test
    fun fromPreviewListsEntriesAndTotals() {
        val verification = BackupVerification.fromPreview(preview())
        assertEquals(2, verification.entries.size)
        assertEquals(3, verification.totalCount)
        assertEquals(640L, verification.totalBytes)
        assertEquals(4096L, verification.sizeBytes)
        assertTrue(verification.verified)
        assertFalse(verification.encrypted)
        assertEquals("SHA-256 校验通过", verification.message)
        val first = verification.entries.first()
        assertEquals(BackupFormat.CONTACTS_ENTRY, first.path)
        assertEquals(DataType.CONTACTS, first.type)
        assertEquals(2, first.count)
        assertEquals(512L, first.bytes)
        assertEquals("a".repeat(64), first.sha256)
    }

    @Test
    fun fromPreviewMarksEncryptedBackups() {
        val verification = BackupVerification.fromPreview(preview(encrypted = true))
        assertTrue(verification.encrypted)
        assertEquals("已解密并通过 SHA-256 校验", verification.message)
    }

    @Test
    fun fromPreviewKeepsPayloadDigest() {
        assertEquals(manifest().payloadSha256, BackupVerification.fromPreview(preview()).payloadSha256)
    }

    @Test
    fun fromManifestPassesVerifiedAndMessage() {
        val verification = BackupVerification.fromManifest(
            fileName = "x.zenkitbak",
            sizeBytes = 10L,
            manifest = manifest(),
            encrypted = false,
            verified = false,
            message = "校验失败",
        )
        assertFalse(verification.verified)
        assertEquals("校验失败", verification.message)
        assertEquals("x.zenkitbak", verification.fileName)
    }

    @Test
    fun fromExportDerivesPayloadDigestFromFiles() {
        val verification = BackupVerification.fromExport(exportInfo())
        assertEquals(BackupFormat.payloadDigest(files), verification.payloadSha256)
        assertEquals(2, verification.entries.size)
        assertEquals("已写入校验信息", verification.message)
        assertFalse(verification.encrypted)
    }

    @Test
    fun fromExportMarksEncryptedBackups() {
        val verification = BackupVerification.fromExport(exportInfo(encrypted = true))
        assertTrue(verification.encrypted)
        assertEquals("已加密并写入校验信息", verification.message)
    }

    @Test
    fun exportInfoExposesVerification() {
        val info = exportInfo()
        assertEquals(BackupVerification.fromExport(info), info.verification)
        assertEquals(3, info.verification.totalCount)
    }

    @Test
    fun emptyEntryListHasZeroTotals() {
        val verification = BackupVerification(
            fileName = "empty.zenkitbak",
            sizeBytes = 0L,
            payloadSha256 = BackupFormat.sha256Hex(ByteArray(0)),
            entries = emptyList(),
        )
        assertEquals(0, verification.totalCount)
        assertEquals(0L, verification.totalBytes)
    }

    @Test
    fun defaultExportInfoHasNoFiles() {
        val info = ExportInfo(
            fileName = "old.zenkitbak",
            sizeBytes = 1L,
            checksum = "d".repeat(64),
            counts = BackupCounts(),
            createdAt = createdAt,
            location = "文档/Backup",
        )
        assertTrue(info.files.isEmpty())
        assertEquals(0, info.verification.totalCount)
    }
}

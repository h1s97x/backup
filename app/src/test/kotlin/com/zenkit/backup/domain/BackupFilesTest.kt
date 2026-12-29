package com.zenkit.backup.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackupFilesTest {

    @Test
    fun generateFileNameUsesBackupPrefixAndTimestampPattern() {
        val name = BackupFiles.generateFileName(1_767_000_000_000L)
        assertTrue(Regex("Backup_\\d{8}_\\d{6}\\.zenkitbak").matches(name), name)
        assertEquals(32, name.length)
        assertFalse(name.contains("ZenKit"))
        val other = BackupFiles.generateFileName(1_767_000_060_000L)
        assertTrue(name != other)
        assertTrue(Regex("Backup_\\d{8}_\\d{6}\\.zenkitbak").matches(other), other)
    }

    @Test
    fun isBackupFileNameAcceptsLegacyAndCaseInsensitiveNames() {
        assertTrue(BackupFiles.isBackupFileName("Backup_20261228_101010.zenkitbak"))
        assertTrue(BackupFiles.isBackupFileName("ZenKitBackup_20261228_101010.zenkitbak"))
        assertTrue(BackupFiles.isBackupFileName("UPPER.ZENKITBAK"))
        assertTrue(BackupFiles.isBackupFileName("备份.zenkitbak"))
        assertFalse(BackupFiles.isBackupFileName(".hidden.zenkitbak"))
        assertFalse(BackupFiles.isBackupFileName(""))
        assertFalse(BackupFiles.isBackupFileName("zenkitbak"))
        assertFalse(BackupFiles.isBackupFileName("backup.zenkitbak.bak"))
        assertFalse(BackupFiles.isBackupFileName("backup.zip"))
        assertFalse(BackupFiles.isBackupFileName("notes.txt"))
    }

    @Test
    fun normalizeKeepsSingleExtensionAndAppendsWhenMissing() {
        assertEquals("周末备份.zenkitbak", BackupFiles.normalizeBackupFileName(" 周末备份 "))
        assertEquals("周末备份.zenkitbak", BackupFiles.normalizeBackupFileName("周末备份.ZENKITBAK"))
        assertEquals("a.zenkitbak", BackupFiles.normalizeBackupFileName("a.zenkitbak"))
        assertEquals("a.txt.zenkitbak", BackupFiles.normalizeBackupFileName("a.txt"))
        assertEquals("备份 2027.zenkitbak", BackupFiles.normalizeBackupFileName("备份 2027"))
    }

    @Test
    fun normalizeReplacesIllegalAndControlCharactersWithUnderscore() {
        assertEquals(
            "a_b_c_d_e_f_g_h_i_j.zenkitbak",
            BackupFiles.normalizeBackupFileName("a/b\\c:d*e?f\"g<h>i|j"),
        )
        assertEquals("a_b_c.zenkitbak", BackupFiles.normalizeBackupFileName("a\u0001b\tc"))
        assertEquals("a_b.zenkitbak", BackupFiles.normalizeBackupFileName("a\nb"))
    }

    @Test
    fun normalizeRejectsBlankDotOnlyAndZeroMaxLength() {
        assertNull(BackupFiles.normalizeBackupFileName(""))
        assertNull(BackupFiles.normalizeBackupFileName("   "))
        assertNull(BackupFiles.normalizeBackupFileName("..."))
        assertNull(BackupFiles.normalizeBackupFileName("."))
        assertNull(BackupFiles.normalizeBackupFileName(".."))
        assertNull(BackupFiles.normalizeBackupFileName(" . . "))
        assertNull(BackupFiles.normalizeBackupFileName("abc", 0))
    }

    @Test
    fun normalizeTrimsTrailingDotsAndTruncatesBaseLength() {
        assertEquals("文件.zenkitbak", BackupFiles.normalizeBackupFileName("文件..."))
        assertEquals("文件.zenkitbak", BackupFiles.normalizeBackupFileName("文件 . "))
        assertEquals("abcde.zenkitbak", BackupFiles.normalizeBackupFileName("abcdefgh", 5))
        assertEquals("a.zenkitbak", BackupFiles.normalizeBackupFileName("abc", 1))
        assertEquals("x".repeat(80) + ".zenkitbak", BackupFiles.normalizeBackupFileName("x".repeat(200)))
        assertEquals(
            "a".repeat(80) + ".zenkitbak",
            BackupFiles.normalizeBackupFileName("a".repeat(100) + ".zenkitbak"),
        )
    }

    @Test
    fun formatSizeCoversByteKilobyteMegabyteGigabyteBoundaries() {
        assertEquals("0 B", BackupFiles.formatSize(0))
        assertEquals("512 B", BackupFiles.formatSize(512))
        assertEquals("1023 B", BackupFiles.formatSize(1023))
        assertEquals("1.0 KB", BackupFiles.formatSize(1024))
        assertEquals("1.5 KB", BackupFiles.formatSize(1536))
        assertEquals("99.0 KB", BackupFiles.formatSize(99L * 1024))
        assertEquals("100 KB", BackupFiles.formatSize(100L * 1024))
        assertEquals("101 KB", BackupFiles.formatSize(100L * 1024 + 512))
        assertEquals("1.0 MB", BackupFiles.formatSize(1024L * 1024))
        assertEquals("5.5 MB", BackupFiles.formatSize(5L * 1024 * 1024 + 512 * 1024))
        assertEquals("64.0 MB", BackupFiles.formatSize(64L * 1024 * 1024))
        assertEquals("1.0 GB", BackupFiles.formatSize(1024L * 1024 * 1024))
        assertEquals("3.5 GB", BackupFiles.formatSize(3L * 1024 * 1024 * 1024 + 512L * 1024 * 1024))
        assertEquals("200 GB", BackupFiles.formatSize(200L * 1024 * 1024 * 1024))
        assertEquals("1024 GB", BackupFiles.formatSize(1024L * 1024 * 1024 * 1024))
    }

    @Test
    fun formatDateTimeMatchesDisplayPattern() {
        val text = BackupFiles.formatDateTime(1_767_000_000_000L)
        assertTrue(Regex("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}").matches(text), text)
        assertEquals(16, text.length)
        val epoch = BackupFiles.formatDateTime(0L)
        assertTrue(epoch.startsWith("1970-01-01 "), epoch)
    }

    @Test
    fun shortChecksumTruncatesOnlyWhenLongerThanLimit() {
        assertEquals("0123456789abcdef", BackupFiles.shortChecksum("0123456789abcdef"))
        assertEquals("0123456789abcdef…", BackupFiles.shortChecksum("0123456789abcdef0"))
        assertEquals("a".repeat(16) + "…", BackupFiles.shortChecksum("a".repeat(64)))
        assertEquals("abcd…", BackupFiles.shortChecksum("abcdefgh", 4))
        assertEquals("short", BackupFiles.shortChecksum("short", 8))
        assertEquals("…", BackupFiles.shortChecksum("abc", 0))
        assertEquals("", BackupFiles.shortChecksum("", 0))
    }
}

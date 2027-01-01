package com.zenkit.backup.domain

import java.io.ByteArrayInputStream
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MediaBackupTest {

    private fun item(
        name: String,
        mime: String = "image/jpeg",
        bytes: ByteArray = "photo".toByteArray(),
        relativePath: String = "DCIM/Camera/",
    ) = DeviceMediaItem(
        displayName = name,
        mimeType = mime,
        sizeBytes = bytes.size.toLong(),
        relativePath = relativePath,
        dateModifiedMillis = 1_767_000_000_000L,
        width = 4000,
        height = 3000,
        sourceUri = "content://media/external/images/media/1",
    )

    @Test
    fun entryNameKeepsIndexPrefixAndSanitizesName() {
        assertEquals("media/0_a.jpg", MediaPaths.entryName(0, "a.jpg"))
        assertEquals("media/12_a.jpg", MediaPaths.entryName(12, "../a.jpg"))
        assertEquals("media/3_asset", MediaPaths.entryName(3, "///"))
        assertTrue(MediaPaths.isAssetPath(MediaPaths.entryName(1, "b.mp4")))
    }

    @Test
    fun isAssetPathRejectsDirectoryItselfAndOtherEntries() {
        assertTrue(MediaPaths.isAssetPath("media/0_a.jpg"))
        assertFalse(MediaPaths.isAssetPath("media/"))
        assertFalse(MediaPaths.isAssetPath("media"))
        assertFalse(MediaPaths.isAssetPath("contacts.vcf"))
        assertFalse(MediaPaths.isAssetPath("media.json"))
    }

    @Test
    fun sanitizeNameStripsIllegalControlAndTraversalCharacters() {
        assertEquals("abb.jpg", MediaPaths.sanitizeName("a/b\\b.jpg"))
        assertEquals("name", MediaPaths.sanitizeName("na:me*?\"<>|"))
        assertEquals("asset", MediaPaths.sanitizeName(""))
        assertEquals("asset", MediaPaths.sanitizeName("..."))
        assertEquals("abc", MediaPaths.sanitizeName(".abc"))
        assertEquals("ab", MediaPaths.sanitizeName("a\u0000b\u007F"))
        assertEquals("cd", MediaPaths.sanitizeName("..\\..\\cd"))
        assertEquals(80, MediaPaths.sanitizeName("x".repeat(200)).length)
    }

    @Test
    fun sanitizeRelativePathKeepsLegalSegmentsOnly() {
        assertEquals("DCIM/Camera/", MediaPaths.sanitizeRelativePath("DCIM/Camera/"))
        assertEquals("DCIM/Camera/", MediaPaths.sanitizeRelativePath("/DCIM//Camera/"))
        assertEquals("Pictures/", MediaPaths.sanitizeRelativePath("..\\..\\Pictures"))
        assertEquals("", MediaPaths.sanitizeRelativePath("../../"))
        assertEquals("", MediaPaths.sanitizeRelativePath(""))
        assertEquals("", MediaPaths.sanitizeRelativePath("a".repeat(201) + "/"))
        assertEquals("ab/", MediaPaths.sanitizeRelativePath("a*b/"))
    }

    @Test
    fun mediaDedupeKeyMatchesRecordAndFieldOverload() {
        val record = MediaRecord(
            path = "media/0_a.jpg",
            displayName = "a.jpg",
            sizeBytes = 5L,
            relativePath = "DCIM/Camera/",
        )
        assertEquals(MediaDedupe.key("a.jpg", 5L, "DCIM/Camera/"), MediaDedupe.key(record))
        // 目录写法不同但清洗后一致，仍判为同一文件。
        assertEquals(MediaDedupe.key(record), MediaDedupe.key("a.jpg", 5L, "/DCIM//Camera"))
        assertFalse(MediaDedupe.key(record) == MediaDedupe.key("a.jpg", 6L, "DCIM/Camera/"))
    }

    @Test
    fun calendarDedupeKeyMatchesRecordAndFieldOverload() {
        val event = CalendarEventRecord(
            title = "会议",
            startMillis = 10L,
            endMillis = 20L,
            allDay = false,
            calendarName = "个人",
        )
        assertEquals(CalendarDedupe.key("个人", "会议", 10L, 20L, false), CalendarDedupe.key(event))
        assertFalse(CalendarDedupe.key(event) == CalendarDedupe.key("个人", "会议", 10L, 21L, false))
        assertFalse(CalendarDedupe.key(event) == CalendarDedupe.key("个人", "会议", 10L, 20L, true))
    }

    @Test
    fun mediaKindFollowsMimeType() {
        assertEquals(MediaKind.VIDEO, MediaKind.fromMimeType("video/mp4"))
        assertEquals(MediaKind.IMAGE, MediaKind.fromMimeType("image/jpeg"))
        assertEquals(MediaKind.IMAGE, MediaKind.fromMimeType(""))
        assertEquals(MediaKind.VIDEO, item("a.mp4", "video/mp4").kind)
    }

    @Test
    fun buildIndexMeasuresBytesAndShaStreamingAndReportsProgress() {
        val first = "photo-a".toByteArray()
        val second = "video-b".toByteArray()
        val items = listOf(item("a.jpg", bytes = first), item("b.mp4", "video/mp4", second, "Movies/"))
        val progress = mutableListOf<Pair<Int, Int>>()
        val outcome = MediaBackup.buildIndex(
            items = items,
            open = { if (it.displayName == "a.jpg") ByteArrayInputStream(first) else ByteArrayInputStream(second) },
            onProgress = { done, total -> progress.add(done to total) },
        )
        assertTrue(outcome is MediaIndexOutcome.Success)
        val records = (outcome as MediaIndexOutcome.Success).records
        assertEquals(2, records.size)
        assertEquals("media/0_a.jpg", records[0].path)
        assertEquals("media/1_b.mp4", records[1].path)
        assertEquals(first.size.toLong(), records[0].sizeBytes)
        assertEquals(BackupFormat.sha256Hex(first), records[0].sha256)
        assertEquals(BackupFormat.sha256Hex(second), records[1].sha256)
        assertEquals(MediaKind.VIDEO, records[1].kind)
        assertEquals("Movies/", records[1].relativePath)
        assertEquals(4000, records[0].width)
        assertEquals(listOf(1 to 2, 2 to 2), progress)
    }

    @Test
    fun buildIndexUsesMeasuredSizeInsteadOfReportedSize() {
        val actual = "12345678".toByteArray()
        val stale = item("a.jpg").copy(sizeBytes = 999L)
        val outcome = MediaBackup.buildIndex(listOf(stale), { ByteArrayInputStream(actual) })
        val records = (outcome as MediaIndexOutcome.Success).records
        assertEquals(actual.size.toLong(), records[0].sizeBytes)
    }

    @Test
    fun buildIndexEmptyListSucceedsWithoutOpening() {
        val outcome = MediaBackup.buildIndex(emptyList(), { error("不应打开任何文件") })
        assertTrue(outcome is MediaIndexOutcome.Success)
        assertEquals(emptyList(), (outcome as MediaIndexOutcome.Success).records)
    }

    @Test
    fun buildIndexCancelKeepsCompletedRecords() {
        var calls = 0
        val outcome = MediaBackup.buildIndex(
            items = listOf(item("a.jpg"), item("b.jpg"), item("c.jpg")),
            open = { ByteArrayInputStream("x".toByteArray()) },
            isCancelled = {
                calls++
                calls > 1
            },
        )
        assertTrue(outcome is MediaIndexOutcome.Cancelled)
        assertEquals(1, (outcome as MediaIndexOutcome.Cancelled).records.size)
    }

    @Test
    fun buildIndexIoFailureNamesTheFile() {
        val outcome = MediaBackup.buildIndex(
            items = listOf(item("a.jpg"), item("broken.jpg")),
            open = {
                if (it.displayName == "broken.jpg") throw IOException("读取中断") else ByteArrayInputStream("x".toByteArray())
            },
        )
        assertTrue(outcome is MediaIndexOutcome.Failure)
        val message = (outcome as MediaIndexOutcome.Failure).message
        assertTrue(message.contains("broken.jpg"), message)
        assertTrue(message.contains("读取中断"), message)
    }

    @Test
    fun buildIndexSecurityExceptionAsksForReauthorization() {
        val outcome = MediaBackup.buildIndex(listOf(item("a.jpg")), { throw SecurityException("denied") })
        assertTrue(outcome is MediaIndexOutcome.Failure)
        assertTrue((outcome as MediaIndexOutcome.Failure).message.contains("权限被拒绝"))
    }

    @Test
    fun buildIndexRejectsTooManyAssetsBeforeReading() {
        val items = List(MediaBackup.MAX_ASSETS + 1) { item("a$it.jpg") }
        val outcome = MediaBackup.buildIndex(items, { error("超限时不应读取文件") })
        assertTrue(outcome is MediaIndexOutcome.Failure)
        assertTrue((outcome as MediaIndexOutcome.Failure).message.contains("数量超过上限"))
    }

    @Test
    fun assetCapsAreDocumentedConstants() {
        assertEquals(4L * 1024 * 1024 * 1024, MediaBackup.MAX_ASSET_BYTES)
        assertEquals(64L * 1024 * 1024 * 1024, MediaBackup.MAX_TOTAL_BYTES)
        assertEquals(50000, MediaBackup.MAX_ASSETS)
    }
}

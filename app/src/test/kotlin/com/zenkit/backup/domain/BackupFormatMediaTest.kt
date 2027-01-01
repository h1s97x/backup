package com.zenkit.backup.domain

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 照片 / 视频在 .zenkitbak 中的写入、校验、加密与流式写回。 */
class BackupFormatMediaTest {

    private val createdAt = 1_767_000_000_000L
    private val photoBytes = "photo-content-甲".toByteArray()
    private val videoBytes = "video-content-乙".toByteArray()

    private fun content() = linkedMapOf("a.jpg" to photoBytes, "b.mp4" to videoBytes)

    private inner class FakeSource(
        private val files: Map<String, ByteArray> = content(),
        private val missing: Set<String> = emptySet(),
        private val drift: Set<String> = emptySet(),
    ) : MediaAssetSource {
        override fun list(): List<DeviceMediaItem> = files.map { (name, bytes) ->
            DeviceMediaItem(
                displayName = name,
                mimeType = if (name.endsWith(".mp4")) "video/mp4" else "image/jpeg",
                sizeBytes = bytes.size.toLong(),
                relativePath = if (name.endsWith(".mp4")) "Movies/" else "DCIM/Camera/",
                dateModifiedMillis = createdAt,
            )
        }

        override fun openItem(item: DeviceMediaItem): InputStream =
            ByteArrayInputStream(files.getValue(item.displayName))

        override fun openRecord(record: MediaRecord): InputStream? {
            if (record.displayName in missing) return null
            val bytes = files[record.displayName] ?: return null
            return ByteArrayInputStream(if (record.displayName in drift) "tampered".toByteArray() else bytes)
        }
    }

    private inner class FakeSink(
        private val existing: Set<String> = emptySet(),
        private val failOpen: Set<String> = emptySet(),
        private val failCommit: Set<String> = emptySet(),
    ) : MediaRestoreSink {
        val written = linkedMapOf<String, ByteArray>()
        val aborted = mutableListOf<String>()

        override fun shouldRestore(record: MediaRecord): Boolean = record.displayName !in existing

        override fun open(record: MediaRecord): MediaWriteSession {
            if (record.displayName in failOpen) throw IOException("无法创建文件")
            return Session(record)
        }

        private inner class Session(private val record: MediaRecord) : MediaWriteSession {
            private val buffer = ByteArrayOutputStream()
            override val output: java.io.OutputStream = buffer

            override fun commit() {
                if (record.displayName in failCommit) throw IOException("公开失败")
                written[record.displayName] = buffer.toByteArray()
            }

            override fun abort() {
                aborted.add(record.displayName)
            }
        }
    }

    private fun records(source: MediaAssetSource = FakeSource()): List<MediaRecord> {
        val outcome = MediaBackup.buildIndex(source.list(), source::openItem)
        assertTrue(outcome is MediaIndexOutcome.Success, outcome.toString())
        return (outcome as MediaIndexOutcome.Success).records
    }

    private fun request(
        media: List<MediaRecord>,
        source: MediaAssetSource?,
        selection: BackupSelection = BackupSelection(contacts = false, sms = false, callLogs = false, calendar = false, media = true),
    ) = BackupArchiveBuildRequest(
        payload = BackupPayload(
            contacts = listOf(ContactRecord(displayName = "测试联系人")),
            media = media,
        ),
        selection = selection,
        appVersion = "0.0.5",
        createdAt = createdAt,
        device = DeviceInfo("Google", "sdk_gphone64_x86_64", 36),
        mediaSource = source,
    )

    private fun archive(
        media: List<MediaRecord> = records(),
        source: MediaAssetSource? = FakeSource(),
        password: String? = null,
        selection: BackupSelection = BackupSelection(contacts = false, sms = false, callLogs = false, calendar = false, media = true),
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val dir = tempDir()
        try {
            BackupFormat.writeArchive(request(media, source, selection), out, dir, password)
        } finally {
            dir.deleteRecursively()
        }
        return out.toByteArray()
    }

    private fun tempDir(): java.io.File {
        val dir = java.io.File.createTempFile("media-test", "")
        dir.delete()
        assertTrue(dir.mkdirs())
        return dir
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

    private fun stream(
        bytes: ByteArray,
        expected: List<MediaRecord>,
        sink: MediaRestoreSink,
        password: String? = null,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false },
    ): MediaStreamOutcome = BackupFormat.streamMediaAssets(
        stream = bytes.inputStream(),
        sizeBytes = bytes.size.toLong(),
        password = password,
        expected = expected,
        sink = sink,
        onProgress = onProgress,
        isCancelled = isCancelled,
    )

    @Test
    fun mediaIndexJsonRoundTrips() {
        val index = records()
        assertEquals(index, BackupFormat.decodeMediaIndex(BackupFormat.encodeMediaIndex(index)))
        assertEquals(emptyList(), BackupFormat.decodeMediaIndex(BackupFormat.encodeMediaIndex(emptyList())))
    }

    @Test
    fun mediaIndexRejectsInvalidRows() {
        assertFailsWith<IllegalArgumentException> { BackupFormat.decodeMediaIndex("{}".toByteArray()) }
        assertFailsWith<IllegalArgumentException> { BackupFormat.decodeMediaIndex("[1]".toByteArray()) }
        val valid = records()[0]
        fun row(record: MediaRecord) = BackupFormat.encodeMediaIndex(listOf(record)).toString(Charsets.UTF_8)
        assertFailsWith<IllegalArgumentException> {
            BackupFormat.decodeMediaIndex(row(valid.copy(path = "contacts.vcf")).toByteArray())
        }
        assertFailsWith<IllegalArgumentException> {
            BackupFormat.decodeMediaIndex(row(valid.copy(displayName = " ")).toByteArray())
        }
        assertFailsWith<IllegalArgumentException> {
            BackupFormat.decodeMediaIndex(row(valid.copy(sizeBytes = -1L)).toByteArray())
        }
        assertFailsWith<IllegalArgumentException> {
            BackupFormat.decodeMediaIndex(row(valid.copy(sha256 = "zz")).toByteArray())
        }
    }

    @Test
    fun mediaIndexSanitizesRelativePathOnDecode() {
        val json = """[{"path":"media/0_a.jpg","name":"a.jpg","bytes":1,"sha256":"${"a".repeat(64)}","relativePath":"../../DCIM"}]"""
        val decoded = BackupFormat.decodeMediaIndex(json.toByteArray())
        assertEquals("DCIM/", decoded[0].relativePath)
    }

    @Test
    fun archiveWithMediaIsVersionTwoAndCarriesBinaries() {
        val index = records()
        val bytes = archive(index)
        val entries = readZip(bytes)
        assertEquals(photoBytes.toList(), entries["media/0_a.jpg"]!!.toList())
        assertEquals(videoBytes.toList(), entries["media/1_b.mp4"]!!.toList())
        assertTrue(entries.containsKey("media.json"))
        val outcome = BackupFormat.inspect(bytes, "media.zenkitbak")
        assertTrue(outcome is InspectOutcome.Success, outcome.toString())
        val preview = (outcome as InspectOutcome.Success).preview
        assertEquals(BackupFormat.MEDIA_FORMAT_VERSION, preview.manifest.formatVersion)
        assertEquals(2, preview.counts.media)
        assertEquals(index, preview.payload.media)
        assertTrue(preview.manifest.files.any { it.type == DataType.MEDIA })
    }

    @Test
    fun textOnlyArchiveStaysVersionOneWithoutMediaEntries() {
        val bytes = archive(
            media = emptyList(),
            source = null,
            selection = BackupSelection(contacts = true, sms = false, callLogs = false, calendar = false, media = false),
        )
        val entries = readZip(bytes)
        assertFalse(entries.keys.any { MediaPaths.isAssetPath(it) })
        assertFalse(entries.containsKey("media.json"))
        val outcome = BackupFormat.inspect(bytes, "text.zenkitbak")
        val preview = (outcome as InspectOutcome.Success).preview
        assertEquals(BackupFormat.FORMAT_VERSION, preview.manifest.formatVersion)
        assertEquals(0, preview.counts.media)
    }

    @Test
    fun selectedMediaWithoutRecordsKeepsVersionOne() {
        val bytes = archive(media = emptyList(), source = null)
        val outcome = BackupFormat.inspect(bytes, "empty-media.zenkitbak")
        assertTrue(outcome is InspectOutcome.Success, outcome.toString())
        assertEquals(BackupFormat.FORMAT_VERSION, (outcome as InspectOutcome.Success).preview.manifest.formatVersion)
    }

    @Test
    fun writeArchiveRequiresMediaSourceWhenIndexIsNotEmpty() {
        val error = assertFailsWith<IllegalArgumentException> { archive(source = null) }
        assertTrue(error.message!!.contains("内容来源"), error.message!!)
    }

    @Test
    fun writeArchiveRejectsIllegalAssetPath() {
        val bad = records()[0].copy(path = "../evil.jpg")
        val error = assertFailsWith<IllegalArgumentException> { archive(media = listOf(bad)) }
        assertTrue(error.message!!.contains("非法"), error.message!!)
    }

    @Test
    fun writeArchiveDetectsDeviceFileMissing() {
        val error = assertFailsWith<IOException> { archive(source = FakeSource(missing = setOf("a.jpg"))) }
        assertTrue(error.message!!.contains("找不到"), error.message!!)
    }

    @Test
    fun writeArchiveDetectsContentDriftBetweenReadAndPack() {
        val error = assertFailsWith<IOException> { archive(source = FakeSource(drift = setOf("a.jpg"))) }
        assertTrue(error.message!!.contains("发生变化"), error.message!!)
    }

    @Test
    fun inspectRejectsTamperedMediaBytes() {
        val entries = readZip(archive())
        // 长度保持一致，才能走到 SHA-256 比对而不是先被大小检查拦下。
        entries["media/0_a.jpg"] = ByteArray(photoBytes.size) { 0x41 }
        val outcome = BackupFormat.inspect(writeZip(entries), "tampered.zenkitbak")
        assertTrue(outcome is InspectOutcome.Failure)
        assertTrue((outcome as InspectOutcome.Failure).message.contains("校验失败"), outcome.message)
    }

    @Test
    fun inspectRejectsMediaSizeDrift() {
        val entries = readZip(archive())
        entries["media/0_a.jpg"] = "short".toByteArray()
        val outcome = BackupFormat.inspect(writeZip(entries), "size.zenkitbak")
        assertTrue(outcome is InspectOutcome.Failure)
        assertTrue((outcome as InspectOutcome.Failure).message.contains("大小与索引不一致"), outcome.message)
    }

    @Test
    fun inspectRejectsMissingMediaBinary() {
        val entries = readZip(archive())
        entries.remove("media/1_b.mp4")
        val outcome = BackupFormat.inspect(writeZip(entries), "missing.zenkitbak")
        assertTrue(outcome is InspectOutcome.Failure)
        assertTrue((outcome as InspectOutcome.Failure).message.contains("缺少照片 / 视频"), outcome.message)
    }

    @Test
    fun inspectRejectsUndeclaredMediaBinary() {
        val entries = readZip(archive())
        entries["media/9_extra.jpg"] = "extra".toByteArray()
        val outcome = BackupFormat.inspect(writeZip(entries), "extra.zenkitbak")
        assertTrue(outcome is InspectOutcome.Failure)
        assertTrue((outcome as InspectOutcome.Failure).message.contains("未在索引中声明"), outcome.message)
    }

    @Test
    fun inspectRejectsTamperedMediaIndex() {
        val entries = readZip(archive())
        val index = entries.getValue("media.json")
        entries["media.json"] = ByteArray(index.size) { 0x20 }
        val outcome = BackupFormat.inspect(writeZip(entries), "index.zenkitbak")
        assertTrue(outcome is InspectOutcome.Failure)
        assertTrue((outcome as InspectOutcome.Failure).message.contains("校验失败"), outcome.message)
    }

    @Test
    fun inspectRejectsMediaIndexSizeDrift() {
        val entries = readZip(archive())
        entries["media.json"] = "[]".toByteArray()
        val outcome = BackupFormat.inspect(writeZip(entries), "index-size.zenkitbak")
        assertTrue(outcome is InspectOutcome.Failure)
        assertTrue((outcome as InspectOutcome.Failure).message.contains("不一致"), outcome.message)
    }

    @Test
    fun encryptedMediaArchiveNeedsPasswordThenRestores() {
        val password = "correct horse battery"
        val index = records()
        val bytes = archive(index, password = password)
        assertTrue(BackupFormat.inspect(bytes, "enc.zenkitbak") is InspectOutcome.NeedsPassword)
        val unlocked = BackupFormat.inspect(bytes, "enc.zenkitbak", password)
        assertTrue(unlocked is InspectOutcome.Success, unlocked.toString())
        assertEquals(index, (unlocked as InspectOutcome.Success).preview.payload.media)

        assertTrue(stream(bytes, index, FakeSink()) is MediaStreamOutcome.NeedsPassword)
        val wrong = stream(bytes, index, FakeSink(), password = "wrong password")
        assertTrue(wrong is MediaStreamOutcome.Failure)
        assertEquals(BackupCrypto.MESSAGE_WRONG_PASSWORD, (wrong as MediaStreamOutcome.Failure).message)

        val sink = FakeSink()
        val done = stream(bytes, index, sink, password = password)
        assertTrue(done is MediaStreamOutcome.Done, done.toString())
        assertEquals(2, (done as MediaStreamOutcome.Done).summary.succeeded)
        assertEquals(photoBytes.toList(), sink.written.getValue("a.jpg").toList())
    }

    @Test
    fun streamMediaAssetsWritesSkipsAndReportsProgress() {
        val index = records()
        val bytes = archive(index)
        val sink = FakeSink(existing = setOf("a.jpg"))
        val progress = mutableListOf<Pair<Int, Int>>()
        val outcome = stream(bytes, index, sink, onProgress = { done, total -> progress.add(done to total) })
        assertTrue(outcome is MediaStreamOutcome.Done, outcome.toString())
        val summary = (outcome as MediaStreamOutcome.Done).summary
        assertEquals(2, summary.total)
        assertEquals(1, summary.succeeded)
        assertEquals(1, summary.skipped)
        assertEquals(0, summary.failed)
        assertEquals(videoBytes.toList(), sink.written.getValue("b.mp4").toList())
        assertFalse(sink.written.containsKey("a.jpg"))
        assertEquals(listOf(1 to 2, 2 to 2), progress)
    }

    @Test
    fun streamMediaAssetsEmptyExpectedIsNoop() {
        val outcome = stream(archive(), emptyList(), FakeSink())
        assertTrue(outcome is MediaStreamOutcome.Done)
        assertEquals(RestoreSummary(0, 0, 0), (outcome as MediaStreamOutcome.Done).summary)
    }

    @Test
    fun streamMediaAssetsCancelKeepsWrittenPart() {
        val index = records()
        val bytes = archive(index)
        val sink = FakeSink()
        var calls = 0
        val outcome = stream(bytes, index, sink, isCancelled = {
            calls++
            calls > 1
        })
        assertTrue(outcome is MediaStreamOutcome.Done, outcome.toString())
        val summary = (outcome as MediaStreamOutcome.Done).summary
        assertTrue(summary.cancelled)
        assertEquals(1, summary.succeeded)
        assertEquals(0, summary.failed)
        assertEquals(1, sink.written.size)
    }

    @Test
    fun streamMediaAssetsRejectsBinaryBeforeIndex() {
        val entries = readZip(archive())
        val reordered = linkedMapOf<String, ByteArray>()
        reordered["manifest.json"] = entries.getValue("manifest.json")
        reordered["checksums.sha256"] = entries.getValue("checksums.sha256")
        reordered["media/0_a.jpg"] = entries.getValue("media/0_a.jpg")
        reordered["media.json"] = entries.getValue("media.json")
        reordered["media/1_b.mp4"] = entries.getValue("media/1_b.mp4")
        val outcome = stream(writeZip(reordered), records(), FakeSink())
        assertTrue(outcome is MediaStreamOutcome.Failure)
        assertTrue((outcome as MediaStreamOutcome.Failure).message.contains("顺序异常"), outcome.message)
    }

    @Test
    fun streamMediaAssetsRejectsUndeclaredAsset() {
        val entries = readZip(archive())
        entries["media/9_extra.jpg"] = "extra".toByteArray()
        val outcome = stream(writeZip(entries), records(), FakeSink())
        assertTrue(outcome is MediaStreamOutcome.Failure)
        assertTrue((outcome as MediaStreamOutcome.Failure).message.contains("未在索引中声明"), outcome.message)
    }

    @Test
    fun streamMediaAssetsRejectsExpectedIndexMismatch() {
        val index = records()
        val outcome = stream(archive(index), listOf(index[0].copy(sizeBytes = index[0].sizeBytes + 1)), FakeSink())
        assertTrue(outcome is MediaStreamOutcome.Failure)
        assertTrue((outcome as MediaStreamOutcome.Failure).message.contains("与校验时不一致"), outcome.message)
    }

    @Test
    fun streamMediaAssetsRecordsTamperedAssetAsFailure() {
        val index = records()
        val entries = readZip(archive(index))
        entries["media/0_a.jpg"] = ByteArray(photoBytes.size) { 0x41 }
        val sink = FakeSink()
        val outcome = stream(writeZip(entries), index, sink)
        assertTrue(outcome is MediaStreamOutcome.Done, outcome.toString())
        val summary = (outcome as MediaStreamOutcome.Done).summary
        assertEquals(1, summary.failed)
        assertEquals(1, summary.succeeded)
        assertTrue(summary.failures[0].contains("a.jpg"), summary.failures[0])
        assertTrue(summary.failures[0].contains("SHA-256"), summary.failures[0])
        assertEquals(listOf("a.jpg"), sink.aborted)
    }

    @Test
    fun streamMediaAssetsRecordsSizeDriftAsFailure() {
        val index = records()
        val entries = readZip(archive(index))
        entries["media/0_a.jpg"] = "short".toByteArray()
        val outcome = stream(writeZip(entries), index, FakeSink())
        assertTrue(outcome is MediaStreamOutcome.Done, outcome.toString())
        val summary = (outcome as MediaStreamOutcome.Done).summary
        assertEquals(1, summary.failed)
        // 写回阶段大小与 SHA-256 合并为一条校验失败提示。
        assertTrue(summary.failures[0].contains("校验失败"), summary.failures[0])
        assertTrue(summary.failures[0].contains("a.jpg"), summary.failures[0])
    }

    @Test
    fun streamMediaAssetsMissingBinaryIsFailure() {
        val index = records()
        val entries = readZip(archive(index))
        entries.remove("media/1_b.mp4")
        val outcome = stream(writeZip(entries), index, FakeSink())
        assertTrue(outcome is MediaStreamOutcome.Failure)
        assertTrue((outcome as MediaStreamOutcome.Failure).message.contains("缺少照片 / 视频"), outcome.message)
    }

    @Test
    fun streamMediaAssetsAbortsWhenOpenOrCommitFails() {
        val index = records()
        val bytes = archive(index)
        val openSink = FakeSink(failOpen = setOf("a.jpg"))
        val openResult = stream(bytes, index, openSink)
        assertTrue(openResult is MediaStreamOutcome.Done, openResult.toString())
        assertEquals(1, (openResult as MediaStreamOutcome.Done).summary.failed)
        assertTrue(openResult.summary.failures[0].contains("无法创建文件"), openResult.summary.failures[0])

        val commitSink = FakeSink(failCommit = setOf("b.mp4"))
        val commitResult = stream(bytes, index, commitSink)
        assertTrue(commitResult is MediaStreamOutcome.Done, commitResult.toString())
        assertEquals(1, (commitResult as MediaStreamOutcome.Done).summary.failed)
        assertEquals(listOf("b.mp4"), commitSink.aborted)
        assertTrue(commitSink.written.containsKey("a.jpg"))
    }

    @Test
    fun streamMediaAssetsRejectsEmptyArchive() {
        val outcome = BackupFormat.streamMediaAssets(
            stream = ByteArray(0).inputStream(),
            sizeBytes = 0L,
            password = null,
            expected = records(),
            sink = FakeSink(),
        )
        assertTrue(outcome is MediaStreamOutcome.Failure)
        assertEquals("备份文件为空", (outcome as MediaStreamOutcome.Failure).message)
    }
}

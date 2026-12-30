package com.zenkit.backup.data

import com.zenkit.backup.domain.BackupSelection
import com.zenkit.backup.domain.DataType
import com.zenkit.backup.domain.ExportCheckpoint
import com.zenkit.backup.domain.ExportStageEntry
import com.zenkit.backup.domain.TaskStatus
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExportCheckpointStoreTest {

    private class FakeKeyValueStore : KeyValueStore {
        val map = mutableMapOf<String, String>()
        override fun getString(key: String): String? = map[key]
        override fun putString(key: String, value: String) {
            map[key] = value
        }
        override fun remove(key: String) {
            map.remove(key)
        }
    }

    private fun tempDir(prefix: String): File {
        val dir = File.createTempFile(prefix, "")
        dir.delete()
        assertTrue(dir.mkdirs())
        return dir
    }

    private fun writeSpool(dir: File, name: String, content: String): File {
        val file = File(dir, name)
        file.writeText(content)
        return file
    }

    private fun entryFor(file: File, type: DataType = DataType.CONTACTS) = ExportStageEntry(
        type = type,
        count = 2,
        bytes = file.length(),
        sha256 = sha256Of(file),
        fileName = file.name,
    )

    private fun sha256Of(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        val bytes = digest.digest()
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append("0123456789abcdef"[v ushr 4]).append("0123456789abcdef"[v and 0x0F])
        }
        return sb.toString()
    }

    @Test
    fun loadReturnsNullWhenNothingStored() {
        val dir = tempDir("zenkit-cp-empty-")
        try {
            val store = FileExportCheckpointStore(dir, FakeKeyValueStore())
            assertNull(store.load())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun saveAndLoadRoundTrip() {
        val dir = tempDir("zenkit-cp-roundtrip-")
        try {
            val kv = FakeKeyValueStore()
            val store = FileExportCheckpointStore(dir, kv)
            val file = writeSpool(dir, "resume-1-contacts.tmp", "BEGIN:VCARD\nEND:VCARD\n")
            val checkpoint = ExportCheckpoint(
                taskId = "export-1",
                selection = BackupSelection(contacts = true, sms = false, callLogs = false, calendar = false),
                createdAt = 1L,
                updatedAt = 2L,
                entries = mapOf(DataType.CONTACTS to entryFor(file)),
                status = TaskStatus.PAUSED,
            )
            store.save(checkpoint)
            assertEquals(checkpoint, store.load())
            assertTrue(kv.map.containsKey(FileExportCheckpointStore.KEY))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun verifyAcceptsIntactSpoolFile() {
        val dir = tempDir("zenkit-cp-verify-")
        try {
            val store = FileExportCheckpointStore(dir, FakeKeyValueStore())
            val file = writeSpool(dir, "resume-1-contacts.tmp", "payload")
            assertTrue(store.verify(entryFor(file)))
            assertEquals(file, store.resolve(entryFor(file)))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun verifyRejectsMissingFile() {
        val dir = tempDir("zenkit-cp-missing-")
        try {
            val store = FileExportCheckpointStore(dir, FakeKeyValueStore())
            val file = writeSpool(dir, "resume-1-contacts.tmp", "payload")
            val entry = entryFor(file)
            file.delete()
            assertFalse(store.verify(entry))
            assertNull(store.resolve(entry))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun verifyRejectsSizeMismatch() {
        val dir = tempDir("zenkit-cp-size-")
        try {
            val store = FileExportCheckpointStore(dir, FakeKeyValueStore())
            val file = writeSpool(dir, "resume-1-contacts.tmp", "payload")
            val entry = entryFor(file).copy(bytes = file.length() + 1L)
            assertFalse(store.verify(entry))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun verifyRejectsTamperedContent() {
        val dir = tempDir("zenkit-cp-tampered-")
        try {
            val store = FileExportCheckpointStore(dir, FakeKeyValueStore())
            val file = writeSpool(dir, "resume-1-contacts.tmp", "payload")
            val entry = entryFor(file)
            file.writeText("payloaX")
            assertFalse(store.verify(entry))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun clearRemovesStateAndResumeFilesOnly() {
        val dir = tempDir("zenkit-cp-clear-")
        try {
            val kv = FakeKeyValueStore()
            val store = FileExportCheckpointStore(dir, kv)
            val resume = writeSpool(dir, "resume-1-contacts.tmp", "payload")
            val other = writeSpool(dir, "entry-123.tmp", "other")
            store.save(
                ExportCheckpoint(
                    taskId = "export-1",
                    selection = BackupSelection(),
                    createdAt = 1L,
                    updatedAt = 2L,
                    entries = mapOf(DataType.CONTACTS to entryFor(resume)),
                ),
            )
            store.clear()
            assertNull(store.load())
            assertFalse(resume.exists())
            assertTrue(other.exists(), "非续传暂存文件不应被清理")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun spoolDirIsExposed() {
        val dir = tempDir("zenkit-cp-dir-")
        try {
            assertEquals(dir, FileExportCheckpointStore(dir, FakeKeyValueStore()).spoolDir())
        } finally {
            dir.deleteRecursively()
        }
    }
}

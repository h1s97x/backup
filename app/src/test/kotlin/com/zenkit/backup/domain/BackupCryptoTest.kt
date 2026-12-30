package com.zenkit.backup.domain

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class BackupCryptoTest {

    @Test
    fun validatePasswordRejectsBlankAndShortPasswords() {
        assertEquals("密码不能为空", BackupCrypto.validatePassword(""))
        assertEquals("密码不能为空", BackupCrypto.validatePassword("   "))
        assertEquals("密码至少 4 位", BackupCrypto.validatePassword("abc"))
        assertEquals(null, BackupCrypto.validatePassword("abcd"))
        assertEquals(null, BackupCrypto.validatePassword("备份密码123"))
    }

    @Test
    fun sealAndOpenRoundTripStreamsLargePayloadInChunks() {
        val plain = ByteArray(200_000) { index -> (index * 31 + 7).toByte() }
        val sealed = seal(plain, "secret-pass")
        val text = sealed.toString(Charsets.ISO_8859_1)
        assertTrue(text.startsWith("${BackupCrypto.MAGIC}\n"))
        assertEquals(plain.size + BackupCrypto.TAG_BYTES + headerLength(sealed), sealed.size)

        val opened = BackupCrypto.open(ByteArrayInputStream(sealed), "secret-pass")
        val decrypted = assertIs<BackupCrypto.OpenResult.Decrypted>(opened)
        val readBack = decrypted.stream.use { readAll(it) }
        assertContentEquals(plain, readBack)
    }

    @Test
    fun sealRoundTripHandlesTinyReadsFromUnderlyingStream() {
        val plain = "备份内容 small payload for trickle reads".toByteArray(Charsets.UTF_8)
        val sealed = seal(plain, "trickle-pass")
        val opened = BackupCrypto.open(TrickleInputStream(sealed), "trickle-pass")
        val decrypted = assertIs<BackupCrypto.OpenResult.Decrypted>(opened)
        val readBack = decrypted.stream.use { readAll(it) }
        assertContentEquals(plain, readBack)
    }

    @Test
    fun openRequestsPasswordForEncryptedBackupWithoutPassword() {
        val sealed = seal("data".toByteArray(), "password")
        assertEquals(
            BackupCrypto.OpenResult.NeedsPassword,
            BackupCrypto.open(ByteArrayInputStream(sealed), null),
        )
        assertEquals(
            BackupCrypto.OpenResult.NeedsPassword,
            BackupCrypto.open(ByteArrayInputStream(sealed), ""),
        )
    }

    @Test
    fun openReturnsExplicitWrongPasswordError() {
        val sealed = seal("data".toByteArray(), "correct-pass")
        val opened = BackupCrypto.open(ByteArrayInputStream(sealed), "wrong-pass")
        assertEquals(
            BackupCrypto.OpenResult.Error(BackupCrypto.MESSAGE_WRONG_PASSWORD),
            opened,
        )
    }

    @Test
    fun sealUsesRandomSaltAndNonceEachTime() {
        val plain = "same content".toByteArray()
        val first = seal(plain, "same-password")
        val second = seal(plain, "same-password")
        assertNotEquals(first.toList(), second.toList())
        val firstPlain = assertIs<BackupCrypto.OpenResult.Decrypted>(
            BackupCrypto.open(ByteArrayInputStream(first), "same-password"),
        ).stream.use { readAll(it) }
        val secondPlain = assertIs<BackupCrypto.OpenResult.Decrypted>(
            BackupCrypto.open(ByteArrayInputStream(second), "same-password"),
        ).stream.use { readAll(it) }
        assertContentEquals(plain, firstPlain)
        assertContentEquals(plain, secondPlain)
    }

    @Test
    fun defaultIterationsRoundTripSetsExpectedHeaderValue() {
        val out = ByteArrayOutputStream()
        BackupCrypto.beginSeal(out, "default-pass").use { it.write("payload".toByteArray()) }
        val sealed = out.toByteArray()
        val headerText = sealed.toString(Charsets.UTF_8)
        assertTrue(headerText.contains("\"iterations\":${BackupCrypto.DEFAULT_ITERATIONS}"))
        val decrypted = assertIs<BackupCrypto.OpenResult.Decrypted>(
            BackupCrypto.open(ByteArrayInputStream(sealed), "default-pass"),
        )
        assertContentEquals("payload".toByteArray(), decrypted.stream.use { readAll(it) })
    }

    @Test
    fun tamperedCiphertextFailsTagVerification() {
        val plain = "sensitive content".repeat(100).toByteArray()
        val sealed = seal(plain, "tamper-pass")
        val headerEnd = headerLength(sealed)
        val tampered = sealed.copyOf()
        tampered[headerEnd + 10] = (tampered[headerEnd + 10].toInt() xor 0x01).toByte()
        val decrypted = assertIs<BackupCrypto.OpenResult.Decrypted>(
            BackupCrypto.open(ByteArrayInputStream(tampered), "tamper-pass"),
        )
        assertFailsWith<BackupCrypto.BackupCorruptedException> {
            decrypted.stream.drainAndVerify()
        }
    }

    @Test
    fun tamperedTagFailsVerification() {
        val sealed = seal("content".toByteArray(), "tag-pass")
        val tampered = sealed.copyOf()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0x01).toByte()
        val decrypted = assertIs<BackupCrypto.OpenResult.Decrypted>(
            BackupCrypto.open(ByteArrayInputStream(tampered), "tag-pass"),
        )
        assertFailsWith<BackupCrypto.BackupCorruptedException> {
            decrypted.stream.use { readAll(it) }
        }
    }

    @Test
    fun truncatedEncryptedFileFailsVerification() {
        val sealed = seal("content that will be truncated".toByteArray(), "truncate-pass")
        val truncated = sealed.copyOfRange(0, sealed.size - 5)
        val decrypted = assertIs<BackupCrypto.OpenResult.Decrypted>(
            BackupCrypto.open(ByteArrayInputStream(truncated), "truncate-pass"),
        )
        assertFailsWith<BackupCrypto.BackupCorruptedException> {
            decrypted.stream.drainAndVerify()
        }
    }

    @Test
    fun malformedHeadersAreRejected() {
        val validFields = "\"format\":\"zenkitbak-enc\",\"version\":1,\"cipher\":\"AES-256-CTR\"," +
            "\"mac\":\"HMAC-SHA256\",\"kdf\":\"PBKDF2WithHmacSHA256\",\"iterations\":1000," +
            "\"salt\":\"${"00".repeat(16)}\",\"nonce\":\"${"11".repeat(16)}\",\"verifier\":\"${"22".repeat(32)}\""
        val cases = listOf(
            "{\"format\":\"other\"}",
            "not-json",
            validFields.replace("\"version\":1", "\"version\":2"),
            validFields.replace("\"iterations\":1000", "\"iterations\":0"),
            validFields.replace("\"iterations\":1000", "\"iterations\":3000000"),
            validFields.replace("\"iterations\":1000", "\"iterations\":1000.5"),
            validFields.replace("\"cipher\":\"AES-256-CTR\"", "\"cipher\":\"AES-128-GCM\""),
            validFields.replace("\"salt\":\"${"00".repeat(16)}\"", "\"salt\":\"zz\""),
            validFields.replace("\"nonce\":\"${"11".repeat(16)}\"", "\"nonce\":\"${"11".repeat(8)}\""),
            validFields.replace("\"verifier\":\"${"22".repeat(32)}\"", "\"verifier\":\"${"22".repeat(16)}\""),
        )
        for (headerJson in cases) {
            val bytes = "${BackupCrypto.MAGIC}\n$headerJson\nxxxx".toByteArray()
            assertEquals(
                BackupCrypto.OpenResult.Error(BackupCrypto.MESSAGE_BAD_HEADER),
                BackupCrypto.open(ByteArrayInputStream(bytes), "password"),
                "header should be rejected: $headerJson",
            )
        }
        val noNewline = "${BackupCrypto.MAGIC}\n{\"format\":\"zenkitbak-enc\"}".toByteArray()
        assertEquals(
            BackupCrypto.OpenResult.Error(BackupCrypto.MESSAGE_BAD_HEADER),
            BackupCrypto.open(ByteArrayInputStream(noNewline), "password"),
        )
    }

    @Test
    fun plainUnencryptedStreamPassesThroughIgnoringPassword() {
        val plain = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 1, 2, 3)
        val opened = BackupCrypto.open(ByteArrayInputStream(plain), "unused-password")
        val passthrough = assertIs<BackupCrypto.OpenResult.Plain>(opened)
        assertContentEquals(plain, readAll(passthrough.stream))

        val openedWithoutPassword = BackupCrypto.open(ByteArrayInputStream(plain), null)
        val passthrough2 = assertIs<BackupCrypto.OpenResult.Plain>(openedWithoutPassword)
        assertContentEquals(plain, readAll(passthrough2.stream))
    }

    @Test
    fun beginSealRejectsInvalidPasswordAndIterations() {
        assertFailsWith<IllegalArgumentException> {
            BackupCrypto.beginSeal(ByteArrayOutputStream(), "abc")
        }
        assertFailsWith<IllegalArgumentException> {
            BackupCrypto.beginSeal(ByteArrayOutputStream(), "valid-pass", 0)
        }
        assertFailsWith<IllegalArgumentException> {
            BackupCrypto.beginSeal(ByteArrayOutputStream(), "valid-pass", BackupCrypto.MAX_ITERATIONS + 1)
        }
    }

    private fun seal(plain: ByteArray, password: String, iterations: Int = 2048): ByteArray {
        val out = ByteArrayOutputStream()
        BackupCrypto.beginSeal(out, password, iterations).use { stream ->
            stream.write(plain)
        }
        return out.toByteArray()
    }

    private fun headerLength(sealed: ByteArray): Int {
        var newlines = 0
        for (index in sealed.indices) {
            if (sealed[index] == '\n'.code.toByte()) {
                newlines++
                if (newlines == 2) return index + 1
            }
        }
        error("加密文件缺少完整头部")
    }

    private fun readAll(stream: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private class TrickleInputStream(private val bytes: ByteArray) : InputStream() {
        private var position = 0

        override fun read(): Int = if (position >= bytes.size) -1 else bytes[position++].toInt() and 0xFF

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (position >= bytes.size) return -1
            b[off] = bytes[position++]
            return 1
        }
    }
}

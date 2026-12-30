package com.zenkit.backup.domain

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 备份文件可选加密层：AES-256-CTR 流式加密 + HMAC-SHA256（先加密后认证），
 * 密钥由用户密码经 PBKDF2WithHmacSHA256 派生（64 字节拆分为加密密钥与认证密钥）。
 *
 * 加密文件结构（明文旧 ZIP 备份没有该头部，导入时自动识别并完全兼容）：
 * 1. 第一行 `ZENKITENC1\n`；
 * 2. 第二行紧凑 JSON 头部（格式、版本、算法、迭代次数、盐值、CTR 初始向量、密码校验值）；
 * 3. 密文字节（AES-256-CTR）；
 * 4. 32 字节 HMAC-SHA256 标签（覆盖完整头部与全部密文）。
 */
object BackupCrypto {
    const val MAGIC = "ZENKITENC1"
    const val VERSION = 1
    const val MIN_PASSWORD_LENGTH = 4
    const val DEFAULT_ITERATIONS = 120_000
    const val MAX_ITERATIONS = 2_000_000
    const val SALT_BYTES = 16
    const val NONCE_BYTES = 16
    const val TAG_BYTES = 32

    const val MESSAGE_PASSWORD_UNLOCK = "该备份已加密，请输入密码"
    const val MESSAGE_WRONG_PASSWORD = "密码错误，请重新输入"
    const val MESSAGE_CORRUPTED = "加密备份已损坏或校验失败"
    const val MESSAGE_BAD_HEADER = "加密备份文件头损坏或不受支持"

    private const val HEADER_FORMAT = "zenkitbak-enc"
    private const val HEADER_CIPHER = "AES-256-CTR"
    private const val HEADER_MAC = "HMAC-SHA256"
    private const val CIPHER_NAME = "AES/CTR/NoPadding"
    private const val MAC_NAME = "HmacSHA256"
    private const val KDF_NAME = "PBKDF2WithHmacSHA256"
    private const val VERIFIER_LABEL = "zenkitbak-enc:v1"
    private const val MAX_MAGIC_LINE_BYTES = 32
    private const val MAX_HEADER_LINE_BYTES = 4096
    private const val BUFFER_SIZE = 64 * 1024
    private const val KEY_MATERIAL_BYTES = 64
    private const val KEY_BYTES = 32
    private val MAGIC_BYTES = MAGIC.toByteArray(Charsets.UTF_8)
    private val random = SecureRandom()

    /** 返回密码不合规的原因；合规时返回 null。 */
    fun validatePassword(password: String): String? = when {
        password.isBlank() -> "密码不能为空"
        password.length < MIN_PASSWORD_LENGTH -> "密码至少 $MIN_PASSWORD_LENGTH 位"
        else -> null
    }

    /**
     * 以 [password] 对写入 [out] 的内容做流式加密：立即写出文件头，返回的流负责加密并追加 HMAC 标签。
     * 调用方负责关闭返回的流（会写入标签但不关闭 [out]）。
     */
    fun beginSeal(
        out: OutputStream,
        password: String,
        iterations: Int = DEFAULT_ITERATIONS,
    ): OutputStream {
        val error = validatePassword(password)
        if (error != null) throw IllegalArgumentException(error)
        require(iterations in 1..MAX_ITERATIONS) { "迭代次数超出范围" }
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val keys = deriveKeys(password, salt, iterations)
        val verifier = hmac(keys.macKey, VERIFIER_LABEL.toByteArray(Charsets.UTF_8))
        val headerJson = MiniJson.stringify(
            linkedMapOf(
                "format" to HEADER_FORMAT,
                "version" to VERSION,
                "cipher" to HEADER_CIPHER,
                "mac" to HEADER_MAC,
                "kdf" to KDF_NAME,
                "iterations" to iterations,
                "salt" to toHex(salt),
                "nonce" to toHex(nonce),
                "verifier" to toHex(verifier),
            ),
        )
        val headerBytes = "$MAGIC\n$headerJson\n".toByteArray(Charsets.UTF_8)
        out.write(headerBytes)
        val mac = Mac.getInstance(MAC_NAME).apply {
            init(SecretKeySpec(keys.macKey, MAC_NAME))
            update(headerBytes)
        }
        val cipher = Cipher.getInstance(CIPHER_NAME).apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(keys.encKey, "AES"), IvParameterSpec(nonce))
        }
        return SealingOutputStream(out, cipher, mac)
    }

    /**
     * 识别并打开备份流：明文旧备份返回 [OpenResult.Plain] 并保留原始字节可读；
     * 加密备份在缺少密码时返回 [OpenResult.NeedsPassword]，密码错误返回 [OpenResult.Error]，
     * 密码正确返回 [OpenResult.Decrypted] 流（读取完所有明文后校验 HMAC 标签，失败抛 [BackupCorruptedException]）。
     */
    fun open(stream: InputStream, password: String?): OpenResult {
        val buffered = if (stream is BufferedInputStream) {
            stream
        } else {
            BufferedInputStream(stream, BUFFER_SIZE)
        }
        if (!hasMagic(buffered)) return OpenResult.Plain(buffered)
        val magicLine = readLine(buffered, MAX_MAGIC_LINE_BYTES) ?: return OpenResult.Error(MESSAGE_BAD_HEADER)
        if (magicLine != MAGIC) return OpenResult.Error(MESSAGE_BAD_HEADER)
        val headerLine = readLine(buffered, MAX_HEADER_LINE_BYTES) ?: return OpenResult.Error(MESSAGE_BAD_HEADER)
        val headerBytes = "$magicLine\n$headerLine\n".toByteArray(Charsets.UTF_8)
        val header = parseHeader(headerLine) ?: return OpenResult.Error(MESSAGE_BAD_HEADER)
        if (password.isNullOrEmpty()) return OpenResult.NeedsPassword
        val keys = deriveKeys(password, header.salt, header.iterations)
        val actualVerifier = hmac(keys.macKey, VERIFIER_LABEL.toByteArray(Charsets.UTF_8))
        if (!MessageDigest.isEqual(actualVerifier, header.verifier)) {
            return OpenResult.Error(MESSAGE_WRONG_PASSWORD)
        }
        val mac = Mac.getInstance(MAC_NAME).apply {
            init(SecretKeySpec(keys.macKey, MAC_NAME))
            update(headerBytes)
        }
        val cipher = Cipher.getInstance(CIPHER_NAME).apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(keys.encKey, "AES"), IvParameterSpec(header.nonce))
        }
        return OpenResult.Decrypted(DecryptingInputStream(buffered, cipher, mac))
    }

    private fun hasMagic(input: BufferedInputStream): Boolean {
        input.mark(MAGIC_BYTES.size + 1)
        val probe = ByteArray(MAGIC_BYTES.size)
        var read = 0
        while (read < probe.size) {
            val n = input.read(probe, read, probe.size - read)
            if (n < 0) break
            read += n
        }
        val matched = read == probe.size && probe.contentEquals(MAGIC_BYTES)
        input.reset()
        return matched
    }

    private fun readLine(input: InputStream, maxBytes: Int): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return null
            if (b == '\n'.code) return out.toString(Charsets.UTF_8.name())
            if (out.size() >= maxBytes) return null
            out.write(b)
        }
    }

    private fun parseHeader(line: String): Header? {
        val obj = try {
            MiniJson.parseObject(line)
        } catch (_: Exception) {
            null
        } ?: return null
        if (obj.strOrNull("format") != HEADER_FORMAT) return null
        if (obj.strOrNull("cipher") != HEADER_CIPHER) return null
        if (obj.strOrNull("mac") != HEADER_MAC) return null
        if (obj.strOrNull("kdf") != KDF_NAME) return null
        if (integerValue(obj["version"]) != VERSION.toLong()) return null
        val iterations = integerValue(obj["iterations"]) ?: return null
        if (iterations !in 1L..MAX_ITERATIONS.toLong()) return null
        val salt = hexToBytes(obj.strOrNull("salt"), SALT_BYTES) ?: return null
        val nonce = hexToBytes(obj.strOrNull("nonce"), NONCE_BYTES) ?: return null
        val verifier = hexToBytes(obj.strOrNull("verifier"), TAG_BYTES) ?: return null
        return Header(iterations.toInt(), salt, nonce, verifier)
    }

    private fun integerValue(value: Any?): Long? = when (value) {
        is Int -> value.toLong()
        is Long -> value
        else -> null
    }

    private fun deriveKeys(password: String, salt: ByteArray, iterations: Int): Keys {
        val factory = SecretKeyFactory.getInstance(KDF_NAME)
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_MATERIAL_BYTES * 8)
        val material = try {
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        if (material.size < KEY_MATERIAL_BYTES) throw IllegalStateException("密钥派生失败")
        return Keys(
            encKey = material.copyOfRange(0, KEY_BYTES),
            macKey = material.copyOfRange(KEY_BYTES, KEY_MATERIAL_BYTES),
        )
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance(MAC_NAME).run {
            init(SecretKeySpec(key, MAC_NAME))
            doFinal(data)
        }

    private fun toHex(bytes: ByteArray): String {
        val digits = "0123456789abcdef"
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(digits[v ushr 4]).append(digits[v and 0x0F])
        }
        return sb.toString()
    }

    private fun hexToBytes(hex: String?, bytes: Int): ByteArray? {
        if (hex == null || hex.length != bytes * 2) return null
        val result = ByteArray(bytes)
        for (i in 0 until bytes) {
            val high = Character.digit(hex[i * 2], 16)
            val low = Character.digit(hex[i * 2 + 1], 16)
            if (high < 0 || low < 0) return null
            result[i] = ((high shl 4) or low).toByte()
        }
        return result
    }

    private data class Keys(val encKey: ByteArray, val macKey: ByteArray)

    private data class Header(
        val iterations: Int,
        val salt: ByteArray,
        val nonce: ByteArray,
        val verifier: ByteArray,
    )

    /** 打开备份流的结果。 */
    sealed interface OpenResult {
        data class Plain(val stream: InputStream) : OpenResult

        data class Decrypted(val stream: DecryptingInputStream) : OpenResult

        data object NeedsPassword : OpenResult

        data class Error(val message: String) : OpenResult
    }

    /** 加密备份内容被篡改、截断或 MAC 校验失败。 */
    class BackupCorruptedException : IOException(MESSAGE_CORRUPTED)

    /** 写入时流式加密并计算 HMAC，关闭时追加 32 字节标签（不关闭底层输出流）。 */
    private class SealingOutputStream(
        private val raw: OutputStream,
        private val cipher: Cipher,
        private val mac: Mac,
    ) : OutputStream() {
        private var closed = false

        override fun write(b: Int) {
            write(byteArrayOf(b.toByte()), 0, 1)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (closed) throw IOException("加密输出流已关闭")
            if (len == 0) return
            val encrypted = cipher.update(b, off, len) ?: return
            if (encrypted.isNotEmpty()) {
                mac.update(encrypted)
                raw.write(encrypted)
            }
        }

        override fun flush() {
            if (!closed) raw.flush()
        }

        override fun close() {
            if (closed) return
            closed = true
            val tail = cipher.doFinal()
            if (tail.isNotEmpty()) {
                mac.update(tail)
                raw.write(tail)
            }
            raw.write(mac.doFinal())
            raw.flush()
        }
    }

    /**
     * 流式解密读取：始终保留最后 32 字节作为 HMAC 标签，读取到流末尾时先校验标签再允许返回结束，
     * 内存占用与备份文件大小无关（固定 64 KB 缓冲）。
     */
    class DecryptingInputStream internal constructor(
        private val input: InputStream,
        private val cipher: Cipher,
        private val mac: Mac,
    ) : InputStream() {
        private val cipherBuf = ByteArray(BUFFER_SIZE)
        private val carry = ByteArray(TAG_BYTES)
        private var carryLen = 0
        private var plainBuf = ByteArray(0)
        private var plainPos = 0
        private var finished = false
        private var verified = false
        private var closed = false

        override fun read(): Int {
            if (!ensurePlain()) return -1
            return plainBuf[plainPos++].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (!ensurePlain()) return -1
            val available = plainBuf.size - plainPos
            val count = minOf(len, available)
            System.arraycopy(plainBuf, plainPos, b, off, count)
            plainPos += count
            return count
        }

        private fun ensurePlain(): Boolean {
            while (plainPos >= plainBuf.size) {
                if (finished) return false
                fillMore()
            }
            return true
        }

        private fun fillMore() {
            while (true) {
                val n = input.read(cipherBuf)
                if (n < 0) {
                    finish()
                    return
                }
                if (n == 0) continue
                val total = carryLen + n
                if (total <= TAG_BYTES) {
                    System.arraycopy(cipherBuf, 0, carry, carryLen, n)
                    carryLen += n
                    continue
                }
                val combined = ByteArray(total)
                System.arraycopy(carry, 0, combined, 0, carryLen)
                System.arraycopy(cipherBuf, 0, combined, carryLen, n)
                val processLen = total - TAG_BYTES
                System.arraycopy(combined, processLen, carry, 0, TAG_BYTES)
                carryLen = TAG_BYTES
                mac.update(combined, 0, processLen)
                val plain = cipher.update(combined, 0, processLen) ?: ByteArray(0)
                if (plain.isNotEmpty()) {
                    plainBuf = plain
                    plainPos = 0
                    return
                }
            }
        }

        private fun finish() {
            finished = true
            if (carryLen != TAG_BYTES) throw BackupCorruptedException()
            val computed = mac.doFinal()
            if (!MessageDigest.isEqual(computed, carry)) throw BackupCorruptedException()
            val tail = cipher.doFinal()
            verified = true
            plainBuf = tail
            plainPos = 0
        }

        /** 读完剩余明文并校验 HMAC；校验失败或文件被截断时抛 [BackupCorruptedException]。 */
        fun drainAndVerify() {
            val buffer = ByteArray(BUFFER_SIZE)
            while (read(buffer) >= 0) {
                // 丢弃剩余明文，仅完成解密与标签校验。
            }
            if (!verified) throw BackupCorruptedException()
        }

        override fun close() {
            if (closed) return
            closed = true
            input.close()
        }
    }
}

package com.zenkit.backup.domain

import java.util.Locale

/**
 * vCard 3.0 读写（RFC 2426 / 兼容 RFC 6350 4.0 的常见字段）：
 * UTF-8、CRLF、75 字节折行、TEL/EMAIL/ADR 类型、\, \; \\ \n 转义。
 */
object VCardCodec {
    private const val CRLF = "\r\n"
    private const val MAX_LINE_BYTES = 75
    const val UNNAMED_CONTACT = "未命名联系人"

    fun encode(contacts: List<ContactRecord>): String {
        if (contacts.isEmpty()) return ""
        val sb = StringBuilder()
        write(contacts, sb)
        return sb.toString()
    }

    /** 逐条写入 vCard 文本，避免为大批量联系人生成整块字符串副本。 */
    fun write(contacts: List<ContactRecord>, out: Appendable) {
        for (contact in contacts) {
            out.append("BEGIN:VCARD").append(CRLF)
            out.append("VERSION:3.0").append(CRLF)
            out.append(foldLine("N:${escape(contact.familyName)};${escape(contact.givenName)};;;")).append(CRLF)
            val composedName = listOf(contact.givenName, contact.familyName)
                .filter { it.isNotBlank() }
                .joinToString(" ")
                .trim()
            val fn = contact.displayName.trim().ifEmpty { composedName }.ifEmpty { UNNAMED_CONTACT }
            out.append(foldLine("FN:${escape(fn)}")).append(CRLF)
            if (contact.organization.isNotBlank()) {
                out.append(foldLine("ORG:${escape(contact.organization)}")).append(CRLF)
            }
            if (contact.jobTitle.isNotBlank()) {
                out.append(foldLine("TITLE:${escape(contact.jobTitle)}")).append(CRLF)
            }
            for (phone in contact.phones) {
                if (phone.value.isBlank()) continue
                out.append(foldLine("TEL;TYPE=${normalizePhoneType(phone.type)}:${escape(phone.value)}")).append(CRLF)
            }
            for (email in contact.emails) {
                if (email.value.isBlank()) continue
                out.append(foldLine("EMAIL;TYPE=${normalizeEmailType(email.type)}:${escape(email.value)}")).append(CRLF)
            }
            for (address in contact.addresses) {
                if (address.isBlank()) continue
                val components = listOf(
                    address.poBox,
                    address.extended,
                    address.street,
                    address.city,
                    address.region,
                    address.postalCode,
                    address.country,
                ).joinToString(";") { escape(it) }
                out.append(foldLine("ADR;TYPE=${normalizeAddressType(address.type)}:$components")).append(CRLF)
            }
            if (contact.note.isNotBlank()) {
                out.append(foldLine("NOTE:${escape(contact.note)}")).append(CRLF)
            }
            out.append("END:VCARD").append(CRLF)
        }
    }

    fun parse(text: String): List<ContactRecord> {
        val result = mutableListOf<ContactRecord>()
        var builder: ContactBuilder? = null
        for (rawLine in unfold(text)) {
            val line = rawLine.trimEnd('\r')
            if (line.isBlank()) continue
            val upper = line.uppercase(Locale.ROOT)
            when {
                upper == "BEGIN:VCARD" -> builder = ContactBuilder()
                upper == "END:VCARD" -> {
                    builder?.build()?.let(result::add)
                    builder = null
                }
                builder != null -> parseLine(line, builder)
            }
        }
        builder?.build()?.let(result::add)
        return result
    }

    fun count(text: String): Int = parse(text).size

    fun escape(value: String): String {
        if (value.isEmpty()) return ""
        val sb = StringBuilder(value.length + 8)
        for (ch in value) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                ';' -> sb.append("\\;")
                ',' -> sb.append("\\,")
                '\n' -> sb.append("\\n")
                '\r' -> Unit
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun unescape(value: String): String {
        if (!value.contains('\\')) return value
        val sb = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val ch = value[i]
            if (ch == '\\' && i + 1 < value.length) {
                when (val next = value[i + 1]) {
                    'n', 'N' -> sb.append('\n')
                    else -> sb.append(next)
                }
                i += 2
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }

    /** 按 UTF-8 字节折叠长行：首行 75 字节，续行以空格开头且整行不超过 75 字节。 */
    internal fun foldLine(line: String): String {
        if (line.toByteArray(Charsets.UTF_8).size <= MAX_LINE_BYTES) return line
        val sb = StringBuilder(line.length + 16)
        var currentBytes = 0
        var i = 0
        while (i < line.length) {
            val codePoint = line.codePointAt(i)
            val charCount = Character.charCount(codePoint)
            val piece = line.substring(i, i + charCount)
            val pieceBytes = piece.toByteArray(Charsets.UTF_8).size
            if (currentBytes + pieceBytes > MAX_LINE_BYTES) {
                sb.append(CRLF).append(' ')
                currentBytes = 1
            }
            sb.append(piece)
            currentBytes += pieceBytes
            i += charCount
        }
        return sb.toString()
    }

    private fun unfold(text: String): List<String> {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        val lines = mutableListOf<String>()
        for (line in normalized.split('\n')) {
            if ((line.startsWith(" ") || line.startsWith("\t")) && lines.isNotEmpty()) {
                lines[lines.size - 1] = lines.last() + line.substring(1)
            } else {
                lines.add(line)
            }
        }
        return lines
    }

    private fun findValueColon(line: String): Int {
        var inQuotes = false
        for (i in line.indices) {
            when (line[i]) {
                '"' -> inQuotes = !inQuotes
                ':' -> if (!inQuotes) return i
            }
        }
        return -1
    }

    private fun splitEscaped(value: String, separator: Char): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var i = 0
        while (i < value.length) {
            val ch = value[i]
            if (ch == '\\' && i + 1 < value.length) {
                current.append(ch).append(value[i + 1])
                i += 2
                continue
            }
            if (ch == separator) {
                result.add(current.toString())
                current.setLength(0)
            } else {
                current.append(ch)
            }
            i++
        }
        result.add(current.toString())
        return result
    }

    private fun parseLine(line: String, builder: ContactBuilder) {
        val colon = findValueColon(line)
        if (colon <= 0) return
        val header = line.substring(0, colon)
        val value = line.substring(colon + 1)
        val parts = header.split(';')
        val name = parts.first().substringAfterLast('.').uppercase(Locale.ROOT)
        val types = mutableListOf<String>()
        for (param in parts.drop(1)) {
            val eq = param.indexOf('=')
            if (eq > 0) {
                val key = param.substring(0, eq).uppercase(Locale.ROOT)
                val paramValue = param.substring(eq + 1)
                if (key == "TYPE") {
                    types.addAll(
                        paramValue.split(',')
                            .map { it.trim().trim('"').uppercase(Locale.ROOT) }
                            .filter { it.isNotEmpty() },
                    )
                }
            } else {
                // vCard 2.1 风格的无名类型参数，如 TEL;CELL:...
                param.trim().trim('"').uppercase(Locale.ROOT).takeIf { it.isNotEmpty() }?.let(types::add)
            }
        }
        when (name) {
            "FN" -> builder.displayName = unescape(value).trim()
            "N" -> {
                val comps = splitEscaped(value, ';')
                builder.familyName = unescape(comps.getOrElse(0) { "" }).trim()
                builder.givenName = unescape(comps.getOrElse(1) { "" }).trim()
                if (builder.displayName.isBlank()) {
                    builder.displayName = listOf(builder.givenName, builder.familyName)
                        .filter { it.isNotBlank() }
                        .joinToString(" ")
                }
            }
            "TEL" -> {
                val v = unescape(value).trim()
                if (v.isNotBlank()) builder.phones.add(LabeledValue(v, mapPhoneType(types)))
            }
            "EMAIL" -> {
                val v = unescape(value).trim()
                if (v.isNotBlank()) builder.emails.add(LabeledValue(v, mapEmailType(types)))
            }
            "ORG" -> {
                val comps = splitEscaped(value, ';')
                builder.organization = comps.joinToString(" ") { unescape(it).trim() }.trim()
            }
            "TITLE" -> builder.jobTitle = unescape(value).trim()
            "NOTE" -> builder.note = unescape(value).trim()
            "ADR" -> {
                val comps = splitEscaped(value, ';')
                val address = PostalAddress(
                    poBox = unescape(comps.getOrElse(0) { "" }).trim(),
                    extended = unescape(comps.getOrElse(1) { "" }).trim(),
                    street = unescape(comps.getOrElse(2) { "" }).trim(),
                    city = unescape(comps.getOrElse(3) { "" }).trim(),
                    region = unescape(comps.getOrElse(4) { "" }).trim(),
                    postalCode = unescape(comps.getOrElse(5) { "" }).trim(),
                    country = unescape(comps.getOrElse(6) { "" }).trim(),
                    type = mapAddressType(types),
                )
                if (!address.isBlank()) builder.addresses.add(address)
            }
        }
    }

    private fun normalizePhoneType(raw: String): String = when (raw.trim().uppercase(Locale.ROOT)) {
        "CELL", "MOBILE", "CELLPHONE" -> "CELL"
        "HOME" -> "HOME"
        "WORK" -> "WORK"
        "FAX" -> "FAX"
        "PAGER" -> "PAGER"
        else -> "VOICE"
    }

    private fun mapPhoneType(types: List<String>): String {
        for (type in types) {
            when (type) {
                "CELL", "MOBILE", "CELLPHONE" -> return "CELL"
                "HOME" -> return "HOME"
                "WORK" -> return "WORK"
                "FAX" -> return "FAX"
                "PAGER" -> return "PAGER"
                "VOICE" -> return "VOICE"
            }
        }
        return ""
    }

    private fun normalizeEmailType(raw: String): String = when (raw.trim().uppercase(Locale.ROOT)) {
        "WORK" -> "WORK"
        "HOME" -> "HOME"
        else -> "INTERNET"
    }

    private fun mapEmailType(types: List<String>): String = when {
        types.contains("WORK") -> "WORK"
        types.contains("HOME") -> "HOME"
        else -> "INTERNET"
    }

    private fun normalizeAddressType(raw: String): String = when (raw.trim().uppercase(Locale.ROOT)) {
        "HOME" -> "HOME"
        "WORK" -> "WORK"
        else -> "OTHER"
    }

    private fun mapAddressType(types: List<String>): String = when {
        types.contains("HOME") -> "HOME"
        types.contains("WORK") -> "WORK"
        else -> "OTHER"
    }

    private class ContactBuilder {
        var displayName: String = ""
        var givenName: String = ""
        var familyName: String = ""
        var note: String = ""
        var organization: String = ""
        var jobTitle: String = ""
        val phones = mutableListOf<LabeledValue>()
        val emails = mutableListOf<LabeledValue>()
        val addresses = mutableListOf<PostalAddress>()

        fun build(): ContactRecord? {
            val composed = listOf(givenName, familyName).filter { it.isNotBlank() }.joinToString(" ").trim()
            var name = displayName.trim().ifEmpty { composed }
            if (name.isBlank() && phones.isEmpty() && emails.isEmpty()) return null
            if (name.isBlank()) {
                name = phones.firstOrNull()?.value ?: emails.firstOrNull()?.value ?: UNNAMED_CONTACT
            }
            return ContactRecord(
                displayName = name,
                givenName = givenName,
                familyName = familyName,
                phones = phones.distinctBy { it.type to it.value },
                emails = emails.distinctBy { it.type to it.value },
                addresses = addresses.distinct(),
                note = note.trim(),
                organization = organization,
                jobTitle = jobTitle,
            )
        }
    }
}

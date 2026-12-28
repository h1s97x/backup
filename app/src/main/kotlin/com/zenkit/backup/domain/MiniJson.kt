package com.zenkit.backup.domain

import java.util.Locale

/**
 * 零依赖 JSON 读写器：清单与短信/通话/日历载荷共用，纯 JVM 可单测。
 */
object MiniJson {

    fun stringify(value: Any?, pretty: Boolean = false): String {
        val sb = StringBuilder()
        writeValue(sb, value, pretty, 0)
        return sb.toString()
    }

    fun parse(text: String): Any? {
        val parser = Parser(text)
        val value = parser.parseValue(0)
        parser.skipWhitespace()
        if (!parser.atEnd()) throw IllegalArgumentException("JSON 末尾存在多余内容")
        return value
    }

    fun parseOrNull(text: String): Any? = try {
        parse(text)
    } catch (_: Exception) {
        null
    }

    fun parseObject(text: String): Map<String, Any?>? {
        val value = parseOrNull(text) as? Map<*, *> ?: return null
        return toStringKeyMap(value)
    }

    private fun toStringKeyMap(map: Map<*, *>): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>(map.size)
        for ((k, v) in map) out[k.toString()] = v
        return out
    }

    private fun writeValue(sb: StringBuilder, value: Any?, pretty: Boolean, depth: Int) {
        when (value) {
            null -> sb.append("null")
            is String -> writeString(sb, value)
            is Boolean -> sb.append(if (value) "true" else "false")
            is Int, is Long, is Short, is Byte -> sb.append(value.toString())
            is Float -> if (value.isFinite()) sb.append(value.toString()) else sb.append("null")
            is Double -> if (value.isFinite()) sb.append(value.toString()) else sb.append("null")
            is Map<*, *> -> writeMap(sb, value, pretty, depth)
            is Iterable<*> -> writeArray(sb, value.toList(), pretty, depth)
            is Array<*> -> writeArray(sb, value.toList(), pretty, depth)
            is IntArray -> writeArray(sb, value.toList(), pretty, depth)
            is LongArray -> writeArray(sb, value.toList(), pretty, depth)
            else -> writeString(sb, value.toString())
        }
    }

    private fun writeMap(sb: StringBuilder, map: Map<*, *>, pretty: Boolean, depth: Int) {
        if (map.isEmpty()) {
            sb.append("{}")
            return
        }
        sb.append('{')
        var first = true
        for ((k, v) in map) {
            if (!first) sb.append(',')
            first = false
            if (pretty) {
                sb.append('\n')
                indent(sb, depth + 1)
            }
            writeString(sb, k.toString())
            sb.append(if (pretty) ": " else ":")
            writeValue(sb, v, pretty, depth + 1)
        }
        if (pretty) {
            sb.append('\n')
            indent(sb, depth)
        }
        sb.append('}')
    }

    private fun writeArray(sb: StringBuilder, items: List<*>, pretty: Boolean, depth: Int) {
        if (items.isEmpty()) {
            sb.append("[]")
            return
        }
        sb.append('[')
        var first = true
        for (item in items) {
            if (!first) sb.append(',')
            first = false
            if (pretty) {
                sb.append('\n')
                indent(sb, depth + 1)
            }
            writeValue(sb, item, pretty, depth + 1)
        }
        if (pretty) {
            sb.append('\n')
            indent(sb, depth)
        }
        sb.append(']')
    }

    private fun indent(sb: StringBuilder, depth: Int) {
        repeat(depth) { sb.append("  ") }
    }

    private fun writeString(sb: StringBuilder, value: String) {
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> {
                    if (ch < ' ') {
                        sb.append("\\u").append(String.format(Locale.ROOT, "%04x", ch.code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }

    private class Parser(private val text: String) {
        private var index = 0

        fun atEnd(): Boolean = index >= text.length

        fun skipWhitespace() {
            while (index < text.length) {
                when (text[index]) {
                    ' ', '\n', '\r', '\t' -> index++
                    else -> return
                }
            }
        }

        fun parseValue(depth: Int): Any? {
            if (depth > 64) throw IllegalArgumentException("JSON 嵌套层级过深")
            skipWhitespace()
            if (atEnd()) throw IllegalArgumentException("JSON 意外结束")
            return when (val ch = text[index]) {
                '{' -> parseObject(depth)
                '[' -> parseArray(depth)
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                else -> {
                    if (ch == '-' || ch in '0'..'9') parseNumber() else throw IllegalArgumentException("JSON 非法字符：$ch")
                }
            }
        }

        private fun parseLiteral(literal: String, value: Any?): Any? {
            if (text.regionMatches(index, literal, 0, literal.length)) {
                index += literal.length
                return value
            }
            throw IllegalArgumentException("JSON 字面量无效")
        }

        private fun parseObject(depth: Int): Map<String, Any?> {
            index++ // {
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (!atEnd() && text[index] == '}') {
                index++
                return map
            }
            while (true) {
                skipWhitespace()
                if (atEnd() || text[index] != '"') throw IllegalArgumentException("JSON 对象键必须是字符串")
                val key = parseString()
                skipWhitespace()
                if (atEnd() || text[index] != ':') throw IllegalArgumentException("JSON 对象缺少冒号")
                index++
                val value = parseValue(depth + 1)
                map[key] = value
                skipWhitespace()
                if (atEnd()) throw IllegalArgumentException("JSON 对象未闭合")
                when (text[index]) {
                    ',' -> index++
                    '}' -> {
                        index++
                        return map
                    }
                    else -> throw IllegalArgumentException("JSON 对象缺少分隔符")
                }
            }
        }

        private fun parseArray(depth: Int): List<Any?> {
            index++ // [
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (!atEnd() && text[index] == ']') {
                index++
                return list
            }
            while (true) {
                list.add(parseValue(depth + 1))
                skipWhitespace()
                if (atEnd()) throw IllegalArgumentException("JSON 数组未闭合")
                when (text[index]) {
                    ',' -> index++
                    ']' -> {
                        index++
                        return list
                    }
                    else -> throw IllegalArgumentException("JSON 数组缺少分隔符")
                }
            }
        }

        private fun parseString(): String {
            if (text[index] != '"') throw IllegalArgumentException("JSON 字符串缺少引号")
            index++
            val sb = StringBuilder()
            while (true) {
                if (atEnd()) throw IllegalArgumentException("JSON 字符串未闭合")
                val ch = text[index]
                when {
                    ch == '"' -> {
                        index++
                        return sb.toString()
                    }
                    ch == '\\' -> {
                        index++
                        if (atEnd()) throw IllegalArgumentException("JSON 转义不完整")
                        when (val esc = text[index]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (index + 4 >= text.length) throw IllegalArgumentException("JSON Unicode 转义不完整")
                                val hex = text.substring(index + 1, index + 5)
                                val code = hex.toIntOrNull(16) ?: throw IllegalArgumentException("JSON Unicode 转义无效")
                                sb.append(code.toChar())
                                index += 4
                            }
                            else -> throw IllegalArgumentException("JSON 未知转义：\\$esc")
                        }
                        index++
                    }
                    ch < ' ' -> throw IllegalArgumentException("JSON 字符串包含未转义控制字符")
                    else -> {
                        sb.append(ch)
                        index++
                    }
                }
            }
        }

        private fun parseNumber(): Any {
            val start = index
            if (text[index] == '-') index++
            while (index < text.length && text[index] in '0'..'9') index++
            var isFloat = false
            if (index < text.length && text[index] == '.') {
                isFloat = true
                index++
                while (index < text.length && text[index] in '0'..'9') index++
            }
            if (index < text.length && (text[index] == 'e' || text[index] == 'E')) {
                isFloat = true
                index++
                if (index < text.length && (text[index] == '+' || text[index] == '-')) index++
                while (index < text.length && text[index] in '0'..'9') index++
            }
            val raw = text.substring(start, index)
            if (raw.isEmpty() || raw == "-") throw IllegalArgumentException("JSON 数字无效")
            return if (isFloat) raw.toDoubleOrNull() ?: throw IllegalArgumentException("JSON 数字无效")
            else raw.toLongOrNull() ?: raw.toDoubleOrNull() ?: throw IllegalArgumentException("JSON 数字无效")
        }
    }
}

fun Map<String, Any?>.str(key: String, default: String = ""): String = (this[key] as? String) ?: default

fun Map<String, Any?>.strOrNull(key: String): String? = this[key] as? String

fun Map<String, Any?>.long(key: String, default: Long = 0L): Long = when (val v = this[key]) {
    is Number -> v.toLong()
    is String -> v.toLongOrNull() ?: default
    else -> default
}

fun Map<String, Any?>.int(key: String, default: Int = 0): Int = when (val v = this[key]) {
    is Number -> v.toInt()
    is String -> v.toIntOrNull() ?: default
    else -> default
}

fun Map<String, Any?>.bool(key: String, default: Boolean = false): Boolean = when (val v = this[key]) {
    is Boolean -> v
    is String -> v.equals("true", ignoreCase = true)
    is Number -> v.toInt() != 0
    else -> default
}

@Suppress("UNCHECKED_CAST")
fun Map<String, Any?>.obj(key: String): Map<String, Any?>? = this[key] as? Map<String, Any?>

fun Map<String, Any?>.list(key: String): List<Any?> = (this[key] as? List<Any?>) ?: emptyList()

@Suppress("UNCHECKED_CAST")
fun Map<String, Any?>.objects(key: String): List<Map<String, Any?>> =
    list(key).mapNotNull { it as? Map<String, Any?> }

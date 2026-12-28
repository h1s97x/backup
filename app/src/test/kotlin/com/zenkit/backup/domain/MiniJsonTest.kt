package com.zenkit.backup.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MiniJsonTest {

    @Test
    fun roundTripNestedStructureWithChineseAndEscapes() {
        val source = linkedMapOf<String, Any?>(
            "name" to "备份换机 · \"测试\"\n第二行\\反斜杠\t制表",
            "count" to 42L,
            "ratio" to 1.5,
            "enabled" to true,
            "missing" to null,
            "list" to listOf("甲", 2L, false),
            "nested" to linkedMapOf("键" to "值", "empty" to emptyList<String>()),
        )
        val compact = MiniJson.stringify(source)
        val pretty = MiniJson.stringify(source, pretty = true)
        assertEquals(source, MiniJson.parse(compact))
        assertEquals(source, MiniJson.parse(pretty))
        assertTrue(pretty.contains("\n"))
    }

    @Test
    fun parseUnicodeEscapeAndControlCharacters() {
        val parsed = MiniJson.parseObject("""{"text":"\u4e2d\u6587\uD83D\uDE00","ctrl":"a\u0001b"}""")
        assertEquals("中文😀", parsed!!["text"])
        assertEquals("a\u0001b", parsed["ctrl"])
        val encoded = MiniJson.stringify("a\u0001b")
        assertEquals("a\u0001b", (MiniJson.parse(encoded) as String))
        assertTrue(encoded.contains("\\u0001"))
    }

    @Test
    fun parseInvalidInputReturnsNull() {
        assertNull(MiniJson.parseOrNull("{"))
        assertNull(MiniJson.parseOrNull("{\"a\":1,}"))
        assertNull(MiniJson.parseOrNull("[1 2]"))
        assertNull(MiniJson.parseOrNull("true false"))
        assertNull(MiniJson.parseOrNull(""))
        assertNull(MiniJson.parseObject("[1,2,3]"))
    }

    @Test
    fun parseNumbersAndAccessors() {
        val obj = MiniJson.parseObject("""{"long":1767000000000,"int":3,"double":2.25,"str":"7","flag":"true","num":1}""")!!
        assertEquals(1767000000000L, obj.long("long"))
        assertEquals(3, obj.int("int"))
        assertEquals(7L, obj.long("str"))
        assertTrue(obj.bool("flag"))
        assertTrue(obj.bool("num"))
        assertEquals(9L, obj.long("missing", 9L))
        assertEquals(emptyList(), obj.objects("missing"))
    }
}

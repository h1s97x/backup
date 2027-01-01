package com.zenkit.backup.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MiniJsonTest {

    @Test
    fun roundTripNestedStructureWithChineseAndEscapes() {
        val source = linkedMapOf<String, Any?>(
            "name" to "本地备份 · \"测试\"\n第二行\\反斜杠\t制表",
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

    private class CustomToString {
        override fun toString(): String = "box"
    }

    @Test
    fun stringifyPrimitiveAndNonFiniteNumbers() {
        assertEquals("null", MiniJson.stringify(null))
        assertEquals("true", MiniJson.stringify(true))
        assertEquals("false", MiniJson.stringify(false))
        assertEquals("1", MiniJson.stringify(1))
        assertEquals("2", MiniJson.stringify(2L))
        assertEquals("3", MiniJson.stringify(3.toShort()))
        assertEquals("4", MiniJson.stringify(4.toByte()))
        assertEquals("1.5", MiniJson.stringify(1.5f))
        assertEquals("2.0", MiniJson.stringify(2.0))
        assertEquals("null", MiniJson.stringify(Float.NaN))
        assertEquals("null", MiniJson.stringify(Float.POSITIVE_INFINITY))
        assertEquals("null", MiniJson.stringify(Double.NEGATIVE_INFINITY))
        assertEquals("\"box\"", MiniJson.stringify(CustomToString()))
    }

    @Test
    fun stringifyEscapesControlCharactersAndLeavesSlashUnescaped() {
        val control = "a\"b\\c\n\r\t\b\u000C\u0000"
        val encoded = MiniJson.stringify(control)
        assertEquals("\"a\\\"b\\\\c\\n\\r\\t\\b\\f\\u0000\"", encoded)
        assertEquals(control, MiniJson.parse(encoded))
        assertEquals("\"a/b\"", MiniJson.stringify("a/b"))
    }

    @Test
    fun stringifyCollectionsArraysAndMapKeyCoercion() {
        assertEquals("{}", MiniJson.stringify(emptyMap<Any?, Any?>()))
        assertEquals("{}", MiniJson.stringify(emptyMap<Any?, Any?>(), pretty = true))
        assertEquals("[]", MiniJson.stringify(emptyList<Any>()))
        assertEquals("[]", MiniJson.stringify(emptyList<Any>(), pretty = true))
        assertEquals("[1,2]", MiniJson.stringify(intArrayOf(1, 2)))
        assertEquals("[3,4]", MiniJson.stringify(longArrayOf(3, 4)))
        assertEquals("[\"a\",null]", MiniJson.stringify(arrayOf("a", null)))
        assertEquals("[1,2]", MiniJson.stringify(linkedSetOf(1, 2)))
        assertEquals("{\"1\":\"a\"}", MiniJson.stringify(mapOf(1 to "a")))
        assertEquals(
            "{\n  \"a\": [\n    {\n      \"b\": 1\n    }\n  ]\n}",
            MiniJson.stringify(mapOf("a" to listOf(mapOf("b" to 1))), pretty = true),
        )
    }

    @Test
    fun parseRejectsTrailingContentAndMalformedStructures() {
        assertNull(MiniJson.parseOrNull("1 2"))
        assertNull(MiniJson.parseOrNull("{\"a\":1} x"))
        assertNull(MiniJson.parseOrNull("[1,]"))
        assertNull(MiniJson.parseOrNull("{\"a\":1,}"))
        assertNull(MiniJson.parseOrNull("{a:1}"))
        assertNull(MiniJson.parseOrNull("{\"a\" 1}"))
        assertNull(MiniJson.parseOrNull("{\"a\":1"))
        assertNull(MiniJson.parseOrNull("[1,2"))
        assertNull(MiniJson.parseOrNull("\"unterminated"))
        assertNull(MiniJson.parseOrNull("\"abc\\"))
        assertNull(MiniJson.parseOrNull("tru"))
        assertNull(MiniJson.parseOrNull("nul"))
        assertEquals(null, MiniJson.parse("null"))
        assertEquals(false, MiniJson.parse("false"))
    }

    @Test
    fun parseHandlesEscapesAndRejectsInvalidOnes() {
        assertEquals("/\b\u000C\n\r\t", MiniJson.parse("\"\\/\\b\\f\\n\\r\\t\""))
        assertNull(MiniJson.parseOrNull("\"\\x\""))
        assertNull(MiniJson.parseOrNull("\"\\u12\""))
        assertNull(MiniJson.parseOrNull("\"\\uZZZZ\""))
        assertNull(MiniJson.parseOrNull("\"a\u0001b\""))
    }

    @Test
    fun parseDepthLimitAllows64AndRejects65() {
        val ok64 = "[".repeat(64) + "1" + "]".repeat(64)
        assertTrue(MiniJson.parseOrNull(ok64) != null)
        val tooDeep65 = "[".repeat(65) + "1" + "]".repeat(65)
        assertNull(MiniJson.parseOrNull(tooDeep65))
    }

    @Test
    fun parseDuplicateKeysKeepFirstPositionAndLastValue() {
        val obj = MiniJson.parseObject("""{"a":1,"b":2,"a":3}""")!!
        assertEquals(listOf("a", "b"), obj.keys.toList())
        assertEquals(3L, obj["a"])
        assertEquals(2L, obj["b"])
        assertEquals(2, obj.size)
    }

    @Test
    fun parseNumberEdgeCases() {
        assertEquals(0L, MiniJson.parse("0"))
        assertEquals(0L, MiniJson.parse("-0"))
        assertEquals(-12L, MiniJson.parse("-12"))
        assertEquals(Long.MAX_VALUE, MiniJson.parse("9223372036854775807"))
        assertTrue(MiniJson.parse("9223372036854775808") is Double)
        assertEquals(150.0, MiniJson.parse("1.5e2"))
        assertEquals(-0.2, MiniJson.parse("-2E-1"))
        assertEquals(1.0, MiniJson.parse("1."))
        assertEquals(1L, MiniJson.parse("01"))
        assertNull(MiniJson.parseOrNull("-"))
        assertNull(MiniJson.parseOrNull("--1"))
        assertNull(MiniJson.parseOrNull(".5"))
        assertNull(MiniJson.parseOrNull("1e"))
    }

    @Test
    fun accessorsHandleWrongTypesAndDefaults() {
        val obj = MiniJson.parseObject(
            """{"s":5,"s2":"x","strnum":"12","b1":"TRUE","b2":"yes","b3":0,"b4":2,"b5":null,"dbl":3.9,"list":[{"a":1},"x",2,{"b":2}],"obj":"notmap"}""",
        )!!
        assertEquals("", obj.str("s"))
        assertEquals("x", obj.str("s2"))
        assertEquals("默认", obj.str("missing", "默认"))
        assertNull(obj.strOrNull("s"))
        assertEquals("x", obj.strOrNull("s2"))
        assertEquals(5L, obj.long("s"))
        assertEquals(3L, obj.long("dbl"))
        assertEquals(12L, obj.long("strnum"))
        assertEquals(7L, obj.long("missing", 7L))
        assertEquals(0L, obj.long("b1"))
        assertEquals(5L, obj.long("b2", 5L))
        assertEquals(3, obj.int("dbl"))
        assertEquals(0, obj.int("b2"))
        assertEquals(9, obj.int("missing", 9))
        assertTrue(obj.bool("b1"))
        assertTrue(!obj.bool("b2"))
        assertTrue(!obj.bool("b3"))
        assertTrue(obj.bool("b4"))
        assertTrue(!obj.bool("b5"))
        assertTrue(obj.bool("missing", true))
        assertNull(obj.obj("obj"))
        assertNull(obj.obj("missing"))
        assertEquals(emptyList(), obj.list("obj"))
        assertEquals(emptyList(), obj.list("missing"))
        assertEquals(4, obj.list("list").size)
        assertEquals(listOf(mapOf("a" to 1L), mapOf("b" to 2L)), obj.objects("list"))
    }

    @Test
    fun parseObjectCoercesOnlyJsonObjects() {
        assertEquals(mapOf("a" to 1L), MiniJson.parseObject("""{"a":1}"""))
        assertNull(MiniJson.parseObject("null"))
        assertNull(MiniJson.parseObject("\"text\""))
        assertNull(MiniJson.parseObject("{} trailing"))
        assertNull(MiniJson.parseObject(""))
    }
}

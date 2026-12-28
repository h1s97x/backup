package com.zenkit.backup.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VCardCodecTest {

    private fun sampleContact() = ContactRecord(
        displayName = "张三, 测试",
        givenName = "三",
        familyName = "张",
        phones = listOf(
            LabeledValue("13800000001", "CELL"),
            LabeledValue("010-12345678", "HOME"),
            LabeledValue("+86 138-0000-0002", "WORK"),
        ),
        emails = listOf(LabeledValue("zhangsan@example.com", "INTERNET"), LabeledValue("work@example.com", "WORK")),
        addresses = listOf(
            PostalAddress(street = "文港路;1号", city = "南昌", region = "江西", postalCode = "331700", country = "中国", type = "HOME"),
        ),
        note = "第一行\n第二行, 含逗号; 含分号\\反斜杠",
        organization = "ZenKit",
        jobTitle = "工程师",
    )

    @Test
    fun encodeUsesVCard30WithCrlfAndRoundTrips() {
        val contact = sampleContact()
        val text = VCardCodec.encode(listOf(contact))
        assertTrue(text.startsWith("BEGIN:VCARD\r\nVERSION:3.0\r\n"))
        assertTrue(text.endsWith("END:VCARD\r\n"))
        assertTrue(text.contains("FN:张三\\, 测试\r\n"))
        assertTrue(text.contains("TEL;TYPE=CELL:13800000001\r\n"))
        val parsed = VCardCodec.parse(text)
        assertEquals(1, parsed.size)
        val restored = parsed.single()
        assertEquals(contact.displayName, restored.displayName)
        assertEquals(contact.givenName, restored.givenName)
        assertEquals(contact.familyName, restored.familyName)
        assertEquals(contact.phones, restored.phones)
        assertEquals(contact.emails, restored.emails)
        assertEquals(contact.addresses, restored.addresses)
        assertEquals(contact.note, restored.note)
        assertEquals(contact.organization, restored.organization)
        assertEquals(contact.jobTitle, restored.jobTitle)
    }

    @Test
    fun multipleContactsKeepOrder() {
        val contacts = listOf(
            ContactRecord(displayName = "甲", phones = listOf(LabeledValue("10001", "CELL"))),
            ContactRecord(displayName = "乙", phones = listOf(LabeledValue("10002", "HOME"))),
            ContactRecord(displayName = "丙"),
        )
        val text = VCardCodec.encode(contacts)
        assertEquals(3, Regex("BEGIN:VCARD").findAll(text).count())
        val parsed = VCardCodec.parse(text)
        assertEquals(listOf("甲", "乙", "丙"), parsed.map { it.displayName })
        assertEquals("10002", parsed[1].phones.single().value)
        assertEquals("HOME", parsed[1].phones.single().type)
    }

    @Test
    fun longChineseNoteIsFoldedWithin75Utf8BytesAndParsesBack() {
        val note = "备份换机测试长文本：".repeat(12) + "😀中文结尾"
        val contact = ContactRecord(displayName = "长备注", note = note)
        val text = VCardCodec.encode(listOf(contact))
        val physicalLines = text.split("\r\n")
        for (line in physicalLines) {
            if (line.isEmpty()) continue
            assertTrue(line.toByteArray(Charsets.UTF_8).size <= 75, "行超过 75 字节：${line.toByteArray(Charsets.UTF_8).size}")
        }
        assertTrue(physicalLines.any { it.startsWith(" ") })
        val restored = VCardCodec.parse(text).single()
        assertEquals(note, restored.note)
    }

    @Test
    fun parseHandlesVCard40TypesFoldedLinesAndLowercase() {
        val raw = "BEGIN:VCARD\r\n" +
            "VERSION:4.0\r\n" +
            "N:李;四;;;\r\n" +
            "FN;CHARSET=UTF-8:李四\r\n" +
            "TEL;TYPE=cell,voice:+86 139 0000 0001\r\n" +
            "TEL;TYPE=\"work,fax\":010-8888\r\n" +
            "EMAIL;TYPE=INTERNET:lisi@example.com\r\n" +
            "NOTE:很长的备注第一段\r\n" +
            " 继续第二段\\, 带逗号\r\n" +
            "END:VCARD\r\n" +
            "begin:vcard\r\n" +
            "version:3.0\r\n" +
            "fn:王五\r\n" +
            "end:vcard\r\n"
        val parsed = VCardCodec.parse(raw)
        assertEquals(2, parsed.size)
        val lisi = parsed[0]
        assertEquals("李四", lisi.displayName)
        assertEquals("四", lisi.givenName)
        assertEquals("李", lisi.familyName)
        assertEquals(
            listOf(LabeledValue("+86 139 0000 0001", "CELL"), LabeledValue("010-8888", "WORK")),
            lisi.phones,
        )
        assertEquals("很长的备注第一段继续第二段, 带逗号", lisi.note)
        assertEquals("王五", parsed[1].displayName)
    }

    @Test
    fun parseToleratesBrokenBlocksAndMissingFn() {
        val raw = "BEGIN:VCARD\nTEL:12345\nEND:VCARD\nBEGIN:VCARD\nFN:孤立联系人\n"
        val parsed = VCardCodec.parse(raw)
        assertEquals(2, parsed.size)
        assertEquals("12345", parsed[0].displayName)
        assertEquals("孤立联系人", parsed[1].displayName)
        assertTrue(VCardCodec.parse("").isEmpty())
        assertTrue(VCardCodec.parse("不是 vCard 的文本").isEmpty())
    }

    @Test
    fun unnamedContactGetsFallbackName() {
        val text = VCardCodec.encode(listOf(ContactRecord(displayName = "   ", phones = listOf(LabeledValue("10086", "VOICE")))))
        assertTrue(text.contains("FN:${VCardCodec.UNNAMED_CONTACT}\r\n"))
        val restored = VCardCodec.parse(text).single()
        assertEquals(VCardCodec.UNNAMED_CONTACT, restored.displayName)
        assertEquals("VOICE", restored.phones.single().type)
    }

    @Test
    fun escapedSeparatorsRoundTrip() {
        val value = "a,b;c\\d\ne"
        val escaped = VCardCodec.escape(value)
        assertFalse(escaped.contains("\n"))
        assertEquals("a\\,b\\;c\\\\d\\ne", escaped)
        assertEquals(value, VCardCodec.unescape(escaped))
    }
}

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
        assertEquals("", VCardCodec.escape(""))
        assertEquals("ab", VCardCodec.escape("a\rb"))
        assertEquals("a\nbxc", VCardCodec.unescape("a\\Nb\\xc"))
        assertEquals("abc\\", VCardCodec.unescape("abc\\"))
        assertEquals("plain", VCardCodec.unescape("plain"))
    }

    @Test
    fun encodeEmptyListReturnsEmptyStringAndParseEmptyTextIsEmpty() {
        assertEquals("", VCardCodec.encode(emptyList()))
        assertTrue(VCardCodec.parse("").isEmpty())
        assertEquals(0, VCardCodec.count(""))
        assertEquals(0, VCardCodec.count("不是 vCard 的文本"))
    }

    @Test
    fun unfoldHandlesLfCrAndTabAndSpaceContinuations() {
        val lf = "BEGIN:VCARD\nFN:张\n 三\nTEL:123\nEND:VCARD\n"
        val parsedLf = VCardCodec.parse(lf).single()
        assertEquals("张三", parsedLf.displayName)
        assertEquals("123", parsedLf.phones.single().value)

        val cr = "BEGIN:VCARD\rFN:李\r\t四\rEND:VCARD\r"
        assertEquals("李四", VCardCodec.parse(cr).single().displayName)

        val crlfTab = "BEGIN:VCARD\r\nFN:王\r\n\t五\r\nEND:VCARD\r\n"
        assertEquals("王五", VCardCodec.parse(crlfTab).single().displayName)
    }

    @Test
    fun encodeSkipsBlankEntriesAndComposesNameWhenDisplayNameBlank() {
        val contact = ContactRecord(
            displayName = "   ",
            givenName = "三",
            familyName = "张",
            phones = listOf(LabeledValue(""), LabeledValue("   ")),
            emails = listOf(LabeledValue(" ")),
            addresses = listOf(PostalAddress()),
        )
        val text = VCardCodec.encode(listOf(contact))
        assertTrue(text.contains("FN:三 张\r\n"), text)
        assertFalse(text.contains("TEL"), text)
        assertFalse(text.contains("EMAIL"), text)
        assertFalse(text.contains("ADR"), text)
        val restored = VCardCodec.parse(text).single()
        assertEquals("三 张", restored.displayName)
        assertEquals("三", restored.givenName)
        assertEquals("张", restored.familyName)
        assertTrue(restored.phones.isEmpty() && restored.emails.isEmpty() && restored.addresses.isEmpty())
    }

    @Test
    fun encodeTrimsDisplayNameAndSkipsBlankOrganizationAndTitle() {
        val text = VCardCodec.encode(
            listOf(ContactRecord(displayName = " 名字 ", organization = "   ", jobTitle = "")),
        )
        assertTrue(text.contains("FN:名字\r\n"), text)
        assertFalse(text.contains("ORG"), text)
        assertFalse(text.contains("TITLE"), text)
        assertEquals("名字", VCardCodec.parse(text).single().displayName)
    }

    @Test
    fun foldLineKeepsExactBoundaryAndSplitsOverflowAtCodePointBoundaries() {
        assertEquals("", VCardCodec.foldLine(""))
        val exact = "A".repeat(75)
        assertEquals(exact, VCardCodec.foldLine(exact))

        val over = "A".repeat(76)
        val foldedOver = VCardCodec.foldLine(over)
        assertTrue(foldedOver.contains("\r\n "))
        assertEquals(over, foldedOver.replace("\r\n ", ""))

        val chinese = "中".repeat(30)
        val foldedChinese = VCardCodec.foldLine(chinese)
        assertEquals(chinese, foldedChinese.replace("\r\n ", ""))
        val physical = foldedChinese.split("\r\n")
        assertEquals(2, physical.size)
        assertEquals(75, physical[0].toByteArray(Charsets.UTF_8).size)
        assertTrue(physical[1].startsWith(" "))
        physical.forEach { assertTrue(it.toByteArray(Charsets.UTF_8).size <= 75, it) }

        val emoji = "😀".repeat(20)
        val foldedEmoji = VCardCodec.foldLine(emoji)
        assertEquals(emoji, foldedEmoji.replace("\r\n ", ""))
        foldedEmoji.split("\r\n").forEach { assertTrue(it.toByteArray(Charsets.UTF_8).size <= 75, it) }
    }

    @Test
    fun parseVCard21BareTypeParameters() {
        val raw = "BEGIN:VCARD\r\n" +
            "VERSION:2.1\r\n" +
            "FN:老号码\r\n" +
            "TEL;CELL:13800000001\r\n" +
            "TEL;WORK;VOICE:010-1\r\n" +
            "EMAIL;PREF;INTERNET:a@b.c\r\n" +
            "ADR;HOME:;;街1号;南昌;;;\r\n" +
            "END:VCARD\r\n"
        val contact = VCardCodec.parse(raw).single()
        assertEquals("老号码", contact.displayName)
        assertEquals(
            listOf(LabeledValue("13800000001", "CELL"), LabeledValue("010-1", "WORK")),
            contact.phones,
        )
        assertEquals(listOf(LabeledValue("a@b.c", "INTERNET")), contact.emails)
        assertEquals(
            listOf(PostalAddress(street = "街1号", city = "南昌", type = "HOME")),
            contact.addresses,
        )
    }

    @Test
    fun parseIgnoresUnknownPropertiesAndStripsGroupPrefix() {
        val raw = "BEGIN:VCARD\r\n" +
            "FN:分组\r\n" +
            "item1.TEL:12345\r\n" +
            "X-CUSTOM:abc\r\n" +
            "PHOTO:http://example.com/a.png\r\n" +
            "END:VCARD\r\n"
        val contact = VCardCodec.parse(raw).single()
        assertEquals("分组", contact.displayName)
        assertEquals(listOf(LabeledValue("12345", "")), contact.phones)
        assertTrue(contact.emails.isEmpty())
    }

    @Test
    fun parseDeduplicatesSameTypeAndValuePhonesAndEmails() {
        val raw = "BEGIN:VCARD\r\n" +
            "FN:重复\r\n" +
            "TEL;TYPE=CELL:123\r\n" +
            "TEL;TYPE=CELL:123\r\n" +
            "TEL;TYPE=HOME:123\r\n" +
            "EMAIL;TYPE=WORK:a@b.c\r\n" +
            "EMAIL;TYPE=WORK:a@b.c\r\n" +
            "EMAIL;TYPE=HOME:a@b.c\r\n" +
            "END:VCARD\r\n"
        val contact = VCardCodec.parse(raw).single()
        assertEquals(
            listOf(LabeledValue("123", "CELL"), LabeledValue("123", "HOME")),
            contact.phones,
        )
        assertEquals(
            listOf(LabeledValue("a@b.c", "WORK"), LabeledValue("a@b.c", "HOME")),
            contact.emails,
        )
    }

    @Test
    fun parseOrganizationAndAddressSplitEscapedSemicolonsAndSkipBlankAddress() {
        val raw = "BEGIN:VCARD\r\n" +
            "FN:组织\r\n" +
            "ORG:ZenKit\\;Lab;研发部\r\n" +
            "ADR:;;文港路\\;1号;南昌;;;中国\r\n" +
            "ADR:;;;;;;\r\n" +
            "END:VCARD\r\n"
        val contact = VCardCodec.parse(raw).single()
        assertEquals("ZenKit;Lab 研发部", contact.organization)
        assertEquals(
            listOf(
                PostalAddress(street = "文港路;1号", city = "南昌", country = "中国", type = "OTHER"),
            ),
            contact.addresses,
        )
    }

    @Test
    fun parseAddressTypeMappingAndTrimmedValues() {
        val raw = "BEGIN:VCARD\r\n" +
            "FN:  带空格  \r\n" +
            "TITLE:  工程师  \r\n" +
            "NOTE:  备注  \r\n" +
            "TEL:  13800000001  \r\n" +
            "ADR;TYPE=WORK:;;街;城;;;\r\n" +
            "ADR;TYPE=\"home\":;;街2;城2;;;\r\n" +
            "ADR;TYPE=INTL:;;街3;城3;;;\r\n" +
            "END:VCARD\r\n"
        val contact = VCardCodec.parse(raw).single()
        assertEquals("带空格", contact.displayName)
        assertEquals("工程师", contact.jobTitle)
        assertEquals("备注", contact.note)
        assertEquals(listOf(LabeledValue("13800000001", "")), contact.phones)
        assertEquals(listOf("WORK", "HOME", "OTHER"), contact.addresses.map { it.type })
        assertEquals("街2", contact.addresses[1].street)
    }

    @Test
    fun parseQuotedColonInParametersAndValue() {
        val raw = "BEGIN:VCARD\r\n" +
            "FN;LANGUAGE=en:Dr: Who\r\n" +
            "TEL;TYPE=\"a:b\":12345\r\n" +
            "END:VCARD\r\n"
        val contact = VCardCodec.parse(raw).single()
        assertEquals("Dr: Who", contact.displayName)
        assertEquals(listOf(LabeledValue("12345", "")), contact.phones)
    }

    @Test
    fun blocksWithoutNameOrContactDataAreSkippedAndEmailFallsBackToDisplayName() {
        val raw = "BEGIN:VCARD\r\nX-Y:1\r\nEND:VCARD\r\n" +
            "BEGIN:VCARD\r\nEMAIL:a@b.c\r\nEND:VCARD\r\n"
        val parsed = VCardCodec.parse(raw)
        assertEquals(1, parsed.size)
        assertEquals("a@b.c", parsed.single().displayName)
        assertEquals(1, VCardCodec.count(raw))
    }
}

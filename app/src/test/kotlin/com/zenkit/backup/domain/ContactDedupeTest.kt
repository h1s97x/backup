package com.zenkit.backup.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ContactDedupeTest {

    private fun contact(name: String, vararg phones: String) =
        ContactRecord(displayName = name, phones = phones.map { LabeledValue(it, "CELL") })

    @Test
    fun normalizePhoneStripsFormattingAndCountryCode() {
        assertEquals("13800000001", ContactIdentity.normalizePhone("138 0000 0001"))
        assertEquals("13800000001", ContactIdentity.normalizePhone("+86 138-0000-0001"))
        assertEquals("13800000001", ContactIdentity.normalizePhone("8613800000001"))
        assertEquals("13800000001", ContactIdentity.normalizePhone("0086 138 0000 0001"))
        assertEquals("01012345678", ContactIdentity.normalizePhone("(010) 1234-5678"))
        assertEquals("", ContactIdentity.normalizePhone("无号码"))
        // 长度不匹配国家码时不误删
        assertEquals("8612345", ContactIdentity.normalizePhone("8612345"))
    }

    @Test
    fun normalizeNameTrimsLowercasesAndRemovesWhitespace() {
        assertEquals("张三", ContactIdentity.normalizeName("  张 三 "))
        assertEquals("alicechen", ContactIdentity.normalizeName("Alice Chen"))
        assertEquals("", ContactIdentity.normalizeName("   "))
    }

    @Test
    fun identityFallsBackToFamilyAndGivenName() {
        val record = ContactRecord(displayName = " ", givenName = "San", familyName = "Zhang")
        val identity = ContactIdentity.from(record)
        assertEquals("zhang san".replace(" ", ""), identity.name)
        assertTrue(identity.phones.isEmpty())
    }

    @Test
    fun samePhoneWithDifferentFormattingOrNameIsDuplicate() {
        val dedupe = ContactDeduplicator(listOf(ContactIdentity.of("张三", listOf("+86 138-0000-0001"))))
        assertTrue(dedupe.isDuplicate(contact("张三", "13800000001")))
        assertTrue(dedupe.isDuplicate(contact("张叁", "138 0000 0001")))
        assertTrue(dedupe.isDuplicate(contact("Zhang San", "8613800000001")))
        assertFalse(dedupe.isDuplicate(contact("李四", "13900000000")))
    }

    @Test
    fun sameNameWithDifferentPhonesIsNotDuplicate() {
        val dedupe = ContactDeduplicator(listOf(ContactIdentity.of("王五", listOf("13800000001"))))
        assertFalse(dedupe.isDuplicate(contact("王五", "13800000002")))
    }

    @Test
    fun nameOnlyMatchesWhenAtLeastOneSideHasNoPhone() {
        val nameOnlyExisting = ContactDeduplicator(listOf(ContactIdentity.of("赵六", emptyList())))
        assertTrue(nameOnlyExisting.isDuplicate(contact("赵六")))
        assertTrue(nameOnlyExisting.isDuplicate(contact("赵 六", "13700000000")))

        val phoneExisting = ContactDeduplicator(listOf(ContactIdentity.of("钱七", listOf("13700000000"))))
        assertTrue(phoneExisting.isDuplicate(contact("钱七")))
        assertFalse(phoneExisting.isDuplicate(contact("钱七", "13700000001")))
    }

    @Test
    fun duplicateWithinPayloadIsDetectedAfterRemember() {
        val dedupe = ContactDeduplicator()
        val first = contact("孙八", "13600000001")
        assertFalse(dedupe.isDuplicate(first))
        dedupe.remember(first)
        assertTrue(dedupe.isDuplicate(contact("孙八", "13600000001")))
        assertTrue(dedupe.isDuplicate(contact("别名", "136 0000 0001")))
    }

    @Test
    fun emptyIdentityIsNeverTreatedAsDuplicate() {
        val dedupe = ContactDeduplicator(listOf(ContactIdentity.of("", emptyList())))
        val empty = contact(" ", "")
        assertFalse(dedupe.isDuplicate(empty))
        dedupe.remember(empty)
        assertFalse(dedupe.isDuplicate(empty))
        assertEquals(0, ContactIdentity.from(empty).phones.size)
        assertTrue(ContactIdentity.from(empty).isEmpty)
    }

    @Test
    fun phoneComparisonIgnoresBlankAndNonNumericEntries() {
        val identity = ContactIdentity.from(
            ContactRecord(
                displayName = "周九",
                phones = listOf(LabeledValue("", "CELL"), LabeledValue("—", "HOME"), LabeledValue("138-0000-0009", "CELL")),
            ),
        )
        assertEquals(setOf("13800000009"), identity.phones)
    }

    @Test
    fun rememberIgnoresEmptyIdentity() {
        val dedupe = ContactDeduplicator()
        dedupe.remember(contact(" ", ""))
        assertFalse(dedupe.isDuplicate(contact("", "")))
        dedupe.remember(contact("吴十"))
        assertTrue(dedupe.isDuplicate(contact("吴十")))
    }

    @Test
    fun findMatchIndexReturnsExistingIndexOrMinusOne() {
        val dedupe = ContactDeduplicator(
            listOf(
                ContactIdentity.of("张三", listOf("13800000001")),
                ContactIdentity.of("李四", emptyList()),
            ),
        )
        assertEquals(0, dedupe.findMatchIndex(contact("别名", "138 0000 0001")))
        assertEquals(1, dedupe.findMatchIndex(contact("李 四", "13900000000")))
        assertEquals(-1, dedupe.findMatchIndex(contact("王五", "13700000000")))
        assertEquals(-1, dedupe.findMatchIndex(contact(" ", "")))
        dedupe.remember(contact("赵六", "13600000001"))
        assertEquals(2, dedupe.findMatchIndex(contact("赵六", "13600000001")))
    }

    @Test
    fun replaceUpdatesEntryAndRebuildsPhoneIndex() {
        val dedupe = ContactDeduplicator(
            listOf(
                ContactIdentity.of("张三", listOf("13800000001")),
                ContactIdentity.of("李四", listOf("13900000001")),
            ),
        )
        dedupe.replace(0, ContactIdentity.of("张三新名", listOf("13800000009")))
        // 新身份可被匹配，旧号码不再与下标 0 绑定
        assertEquals(0, dedupe.findMatchIndex(contact("张三新名", "13800000009")))
        assertFalse(dedupe.isDuplicate(contact("张三", "13800000001")))
        // 其它条目不受影响
        assertEquals(1, dedupe.findMatchIndex(contact("李四", "13900000001")))
        // 越界或空身份被忽略
        dedupe.replace(5, ContactIdentity.of("越界", emptyList()))
        dedupe.replace(0, ContactIdentity.of("", emptyList()))
        assertEquals(0, dedupe.findMatchIndex(contact("张三新名", "13800000009")))
    }
}

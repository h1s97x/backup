package com.zenkit.backup.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ContactFieldMergerTest {

    @Test
    fun backupFieldsOverwriteExistingValuesPerField() {
        val existing = ContactSnapshot(
            hasNameRow = true,
            displayName = "旧名字",
            givenName = "旧",
            familyName = "名",
            phones = listOf(LabeledValue("13800000001", "CELL")),
            emails = listOf(LabeledValue("old@example.com", "WORK")),
            hasOrganizationRow = true,
            organization = "旧公司",
            jobTitle = "旧职位",
            hasNoteRow = true,
            note = "旧备注",
        )
        val backup = ContactRecord(
            displayName = "新名字",
            givenName = "新",
            familyName = "名",
            organization = "新公司",
            jobTitle = "新职位",
            note = "新备注",
        )
        val plan = ContactFieldMerger.merge(existing, backup)
        assertNotNull(plan.name)
        assertFalse(plan.name!!.insert)
        assertEquals("新名字", plan.name!!.displayName)
        assertEquals("新", plan.name!!.givenName)
        assertEquals("名", plan.name!!.familyName)
        assertEquals(ContactOrganizationMerge("新公司", "新职位", insert = false), plan.organization)
        assertEquals(ContactNoteMerge("新备注", insert = false), plan.note)
        assertTrue(plan.addedPhones.isEmpty())
        assertTrue(plan.addedEmails.isEmpty())
        assertFalse(plan.isEmpty)
    }

    @Test
    fun blankBackupFieldsPreserveExistingContactData() {
        val existing = ContactSnapshot(
            hasNameRow = true,
            displayName = "保留姓名",
            givenName = "保留",
            familyName = "姓名",
            phones = listOf(LabeledValue("13800000001", "CELL")),
            emails = listOf(LabeledValue("keep@example.com", "HOME")),
            hasOrganizationRow = true,
            organization = "保留公司",
            jobTitle = "保留职位",
            addresses = listOf(PostalAddress(street = "保留路 1 号", city = "上海", type = "HOME")),
            hasNoteRow = true,
            note = "保留备注",
        )
        val plan = ContactFieldMerger.merge(existing, ContactRecord(displayName = "  "))
        assertTrue(plan.isEmpty, plan.toString())
    }

    @Test
    fun nameMergeFallsBackToExistingAndComposedParts() {
        val existing = ContactSnapshot(
            hasNameRow = true,
            displayName = "本机姓名",
            givenName = "本机",
            familyName = "姓氏",
        )
        val onlyGiven = ContactFieldMerger.merge(existing, ContactRecord(displayName = "", givenName = "备份名"))
        assertNotNull(onlyGiven.name)
        assertFalse(onlyGiven.name!!.insert)
        assertEquals("本机姓名", onlyGiven.name!!.displayName)
        assertEquals("备份名", onlyGiven.name!!.givenName)
        assertEquals("姓氏", onlyGiven.name!!.familyName)

        val noExisting = ContactFieldMerger.merge(
            ContactSnapshot(),
            ContactRecord(displayName = "", givenName = "名", familyName = "姓"),
        )
        assertNotNull(noExisting.name)
        assertTrue(noExisting.name!!.insert)
        assertEquals("名 姓", noExisting.name!!.displayName)

        val empty = ContactFieldMerger.merge(ContactSnapshot(), ContactRecord(displayName = " "))
        assertNull(empty.name)
    }

    @Test
    fun phonesPreserveExistingAndAppendOnlyNewNormalizedNumbers() {
        val existing = ContactSnapshot(
            phones = listOf(
                LabeledValue("+86 138-0000-0001", "CELL"),
                LabeledValue("010-12345678", "HOME"),
                LabeledValue("  ", "OTHER"),
            ),
        )
        val backup = ContactRecord(
            displayName = "甲",
            phones = listOf(
                LabeledValue("13800000001", "WORK"),
                LabeledValue("13900000002", "CELL"),
                LabeledValue("8613900000002", "OTHER"),
                LabeledValue("0086 137 0000 0003", "CELL"),
                LabeledValue("", "CELL"),
            ),
        )
        val plan = ContactFieldMerger.merge(existing, backup)
        assertEquals(
            listOf(LabeledValue("13900000002", "CELL"), LabeledValue("0086 137 0000 0003", "CELL")),
            plan.addedPhones,
        )
        // 已有号码即使类型不同也保留本机条目，不重复追加
        assertTrue(plan.addedPhones.none { it.value.contains("138") })
    }

    @Test
    fun emailsPreserveExistingAndDeduplicateCaseInsensitively() {
        val existing = ContactSnapshot(
            emails = listOf(LabeledValue("Old@Example.com", "WORK"), LabeledValue(" ", "HOME")),
        )
        val backup = ContactRecord(
            displayName = "甲",
            emails = listOf(
                LabeledValue("old@example.com", "HOME"),
                LabeledValue("new@example.com", "WORK"),
                LabeledValue("NEW@example.com", "HOME"),
                LabeledValue(" second@example.com ", "INTERNET"),
            ),
        )
        val plan = ContactFieldMerger.merge(existing, backup)
        assertEquals(
            listOf(LabeledValue("new@example.com", "WORK"), LabeledValue("second@example.com", "INTERNET")),
            plan.addedEmails,
        )
    }

    @Test
    fun addressesPreserveExistingAndSkipBlankOrDuplicateEntries() {
        val existingAddress = PostalAddress(street = "长安街 1 号", city = "北京", country = "中国", type = "WORK")
        val existing = ContactSnapshot(addresses = listOf(existingAddress, PostalAddress()))
        val backup = ContactRecord(
            displayName = "甲",
            addresses = listOf(
                existingAddress.copy(type = "work"),
                PostalAddress(),
                PostalAddress(street = "南京路 2 号", city = "上海", type = "HOME"),
                PostalAddress(street = "南京路 2 号", city = "上海", type = "HOME"),
            ),
        )
        val plan = ContactFieldMerger.merge(existing, backup)
        assertEquals(
            listOf(PostalAddress(street = "南京路 2 号", city = "上海", type = "HOME")),
            plan.addedAddresses,
        )
    }

    @Test
    fun organizationAndNoteOnlyInsertOrUpdateWhenChanged() {
        val noRows = ContactFieldMerger.merge(
            ContactSnapshot(),
            ContactRecord(displayName = "甲", organization = "公司", note = "备注"),
        )
        assertEquals(ContactOrganizationMerge("公司", "", insert = true), noRows.organization)
        assertEquals(ContactNoteMerge("备注", insert = true), noRows.note)

        val same = ContactFieldMerger.merge(
            ContactSnapshot(
                hasOrganizationRow = true,
                organization = "公司",
                hasNoteRow = true,
                note = "备注",
            ),
            ContactRecord(displayName = "甲", organization = "公司", note = "备注"),
        )
        assertNull(same.organization)
        assertNull(same.note)

        val partial = ContactFieldMerger.merge(
            ContactSnapshot(
                hasOrganizationRow = true,
                organization = "旧公司",
                jobTitle = "职位",
                hasNoteRow = true,
                note = "旧备注",
            ),
            ContactRecord(displayName = "甲", organization = "", jobTitle = "新职位", note = "新备注"),
        )
        assertEquals(ContactOrganizationMerge("旧公司", "新职位", insert = false), partial.organization)
        assertEquals(ContactNoteMerge("新备注", insert = false), partial.note)
    }

    @Test
    fun emptySnapshotWithOnlyBlankBackupProducesEmptyPlan() {
        val plan = ContactFieldMerger.merge(
            ContactSnapshot(),
            ContactRecord(
                displayName = " ",
                phones = listOf(LabeledValue(" ", "CELL")),
                emails = listOf(LabeledValue("", "HOME")),
                addresses = listOf(PostalAddress()),
                organization = " ",
                jobTitle = " ",
                note = " ",
            ),
        )
        assertTrue(plan.isEmpty)
        assertNull(plan.name)
        assertNull(plan.organization)
        assertNull(plan.note)
    }

    @Test
    fun nameRowAbsentWithOnlyBackupNameCreatesInsertPlan() {
        val plan = ContactFieldMerger.merge(
            ContactSnapshot(phones = listOf(LabeledValue("13800000001"))),
            ContactRecord(displayName = "新联系人", phones = listOf(LabeledValue("13800000001"))),
        )
        assertNotNull(plan.name)
        assertTrue(plan.name!!.insert)
        assertEquals("新联系人", plan.name!!.displayName)
        assertTrue(plan.addedPhones.isEmpty())
        assertTrue(plan.isEmpty.not())
    }
}

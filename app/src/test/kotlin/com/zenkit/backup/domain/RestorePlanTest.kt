package com.zenkit.backup.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RestorePlanTest {

    private fun contact(name: String, phone: String = "", note: String = "") = ContactRecord(
        displayName = name,
        phones = if (phone.isBlank()) emptyList() else listOf(LabeledValue(phone, "CELL")),
        note = note,
    )

    private fun device(
        name: String,
        phone: String = "",
        rawId: Long? = 1L,
        account: String = "",
        snapshot: ContactSnapshot? = null,
    ) = DeviceContact(
        identity = ContactIdentity.of(name, listOfNotNull(phone.takeIf { it.isNotBlank() })),
        rawId = rawId,
        accountName = account,
        snapshot = snapshot,
    )

    private fun snapshotOf(name: String, phone: String = "", note: String = "") = ContactSnapshot(
        hasNameRow = true,
        displayName = name,
        phones = if (phone.isBlank()) emptyList() else listOf(LabeledValue(phone, "CELL")),
        hasNoteRow = note.isNotBlank(),
        note = note,
    )

    @Test
    fun newContactIsAdded() {
        val plan = RestorePlanner.plan(listOf(contact("张三", "13800000001")), emptyList())
        assertEquals(1, plan.total)
        val item = plan.items.single()
        assertEquals(RestoreAction.ADD, item.action)
        assertEquals(0, item.index)
        assertEquals("张三", item.label)
        assertEquals("本机通讯录", item.accountLabel)
        assertTrue(item.writes)
        assertNull(item.matchedRawId)
        assertEquals(listOf("系统联系人"), plan.affectedApps)
        assertEquals(listOf("本机通讯录"), plan.affectedAccounts)
        assertFalse(plan.requiresOverwriteConfirm)
        assertEquals(1, plan.writeCount)
    }

    @Test
    fun existingContactIsSkippedUnderSkipStrategy() {
        val existing = listOf(device("张三", "13800000001", rawId = 7L, account = "Gmail"))
        val plan = RestorePlanner.plan(listOf(contact("张三", "13800000001")), existing)
        val item = plan.items.single()
        assertEquals(RestoreAction.SKIP, item.action)
        assertEquals(7L, item.matchedRawId)
        assertEquals("Gmail", item.accountLabel)
        assertFalse(item.writes)
        assertTrue(plan.affectedApps.isEmpty())
        assertEquals(0, plan.writeCount)
    }

    @Test
    fun overwriteStrategyPlansFieldMerge() {
        val existing = listOf(
            device("张三", "13800000001", rawId = 7L, snapshot = snapshotOf("张三", "13800000001")),
        )
        val plan = RestorePlanner.plan(
            listOf(contact("张三", "13800000001", note = "新备注")),
            existing,
            RestoreOptions(RestoreStrategy.OVERWRITE_EXISTING),
        )
        val item = plan.items.single()
        assertEquals(RestoreAction.UPDATE, item.action)
        assertEquals(listOf("备注"), item.changedFields)
        assertEquals(7L, item.matchedRawId)
        assertTrue(plan.requiresOverwriteConfirm)
    }

    @Test
    fun overwriteStrategySkipsWhenFieldsAlreadyMatch() {
        val existing = listOf(
            device(
                "张三",
                "13800000001",
                rawId = 7L,
                snapshot = snapshotOf("张三", "13800000001", note = "备注"),
            ),
        )
        val plan = RestorePlanner.plan(
            listOf(contact("张三", "13800000001", note = "备注")),
            existing,
            RestoreOptions(RestoreStrategy.OVERWRITE_EXISTING),
        )
        val item = plan.items.single()
        assertEquals(RestoreAction.SKIP, item.action)
        assertEquals("本机字段已与备份一致", item.reason)
        assertFalse(plan.requiresOverwriteConfirm)
    }

    @Test
    fun addedPhonesEmailsAndAddressesAreListed() {
        val existing = listOf(
            device("张三", "13800000001", rawId = 7L, snapshot = snapshotOf("张三", "13800000001")),
        )
        val backup = ContactRecord(
            displayName = "张三",
            phones = listOf(LabeledValue("13800000001", "CELL"), LabeledValue("13900000002", "CELL")),
            emails = listOf(LabeledValue("a@example.com", "WORK")),
            addresses = listOf(PostalAddress(city = "北京", street = "长安街 1 号")),
            organization = "某某公司",
            jobTitle = "工程师",
        )
        val plan = RestorePlanner.plan(
            listOf(backup),
            existing,
            RestoreOptions(RestoreStrategy.OVERWRITE_EXISTING),
        )
        val item = plan.items.single()
        assertEquals(RestoreAction.UPDATE, item.action)
        assertEquals(listOf("号码", "邮箱", "单位/职位", "地址"), item.changedFields)
        assertEquals(listOf("13900000002"), item.addedPhones)
        assertEquals(listOf("a@example.com"), item.addedEmails)
        assertEquals(listOf("北京 长安街 1 号"), item.addedAddresses)
    }

    @Test
    fun missingRawIdIsConflict() {
        val existing = listOf(device("张三", "13800000001", rawId = null, snapshot = snapshotOf("张三")))
        val plan = RestorePlanner.plan(
            listOf(contact("张三", "13800000001")),
            existing,
            RestoreOptions(RestoreStrategy.OVERWRITE_EXISTING),
        )
        val item = plan.items.single()
        assertEquals(RestoreAction.CONFLICT, item.action)
        assertEquals("无法定位本机已有联系人，未更新", item.reason)
        assertEquals(1, plan.conflicts.size)
        assertFalse(plan.requiresOverwriteConfirm)
    }

    @Test
    fun unreadableSnapshotIsConflict() {
        val existing = listOf(device("张三", "13800000001", rawId = 7L, snapshot = null))
        val plan = RestorePlanner.plan(
            listOf(contact("张三", "13800000001")),
            existing,
            RestoreOptions(RestoreStrategy.OVERWRITE_EXISTING),
            snapshotOf = { null },
        )
        val item = plan.items.single()
        assertEquals(RestoreAction.CONFLICT, item.action)
        assertEquals("无法读取本机联系人字段，未更新", item.reason)
        assertEquals(7L, item.matchedRawId)
    }

    @Test
    fun duplicateInsideBackupIsSkipped() {
        val backup = listOf(contact("张三", "13800000001"), contact("张三", "13800000001"))
        val plan = RestorePlanner.plan(backup, emptyList())
        assertEquals(listOf(RestoreAction.ADD, RestoreAction.SKIP), plan.items.map { it.action })
        assertEquals("备份内重复条目，已由前面的条目处理", plan.items[1].reason)
        assertEquals(listOf(0, 1), plan.items.map { it.index })
    }

    @Test
    fun duplicateOfUpdatedContactIsSkipped() {
        val existing = listOf(
            device("张三", "13800000001", rawId = 7L, snapshot = snapshotOf("张三", "13800000001")),
        )
        val backup = listOf(
            contact("张三", "13800000001", note = "备注一"),
            contact("张三", "13800000001", note = "备注二"),
        )
        val plan = RestorePlanner.plan(backup, existing, RestoreOptions(RestoreStrategy.OVERWRITE_EXISTING))
        assertEquals(listOf(RestoreAction.UPDATE, RestoreAction.SKIP), plan.items.map { it.action })
        assertEquals("同一联系人已在本次恢复中更新过", plan.items[1].reason)
    }

    @Test
    fun snapshotIsNotLoadedUnderSkipStrategy() {
        val calls = mutableListOf<Long>()
        val existing = listOf(device("张三", "13800000001", rawId = 7L))
        RestorePlanner.plan(listOf(contact("张三", "13800000001")), existing) { device ->
            calls.add(device.rawId ?: -1L)
            snapshotOf("张三")
        }
        assertTrue(calls.isEmpty())
    }

    @Test
    fun snapshotIsLoadedForOverwriteCandidates() {
        val calls = mutableListOf<Long>()
        val existing = listOf(
            device("张三", "13800000001", rawId = 7L),
            device("李四", "13900000002", rawId = 8L),
        )
        val backup = listOf(contact("张三", "13800000001", note = "备注"), contact("李四", "13900000002"))
        RestorePlanner.plan(backup, existing, RestoreOptions(RestoreStrategy.OVERWRITE_EXISTING)) { device ->
            calls.add(device.rawId ?: -1L)
            snapshotOf(device.identity.name)
        }
        assertEquals(listOf(7L, 8L), calls)
    }

    @Test
    fun emptyBackupProducesEmptyPlan() {
        val plan = RestorePlanner.plan(emptyList(), listOf(device("张三", "13800000001")))
        assertEquals(0, plan.total)
        assertTrue(plan.available)
        assertEquals("新增 0 项 · 覆盖 0 项 · 跳过 0 项 · 冲突 0 项", plan.describe())
    }

    @Test
    fun unavailablePlanMarksEveryItemSkipped() {
        val plan = RestorePlan.unavailable(2, "无读取权限")
        assertFalse(plan.available)
        assertEquals("无读取权限", plan.unavailableReason)
        assertEquals(2, plan.total)
        assertTrue(plan.items.all { it.action == RestoreAction.SKIP })
        assertEquals(listOf("联系人 #1", "联系人 #2"), plan.items.map { it.label })
        assertTrue(plan.affectedApps.isEmpty())
    }

    @Test
    fun describeCountsAllActions() {
        val existing = listOf(
            device("张三", "13800000001", rawId = 7L, snapshot = snapshotOf("张三", "13800000001")),
            device("李四", "13900000002", rawId = 8L, snapshot = snapshotOf("李四", "13900000002")),
        )
        val backup = listOf(
            contact("张三", "13800000001", note = "备注"),
            contact("李四", "13900000002"),
            contact("王五", "13700000003"),
        )
        val plan = RestorePlanner.plan(backup, existing, RestoreOptions(RestoreStrategy.OVERWRITE_EXISTING))
        assertEquals(1, plan.toAdd.size)
        assertEquals(1, plan.toUpdate.size)
        assertEquals(1, plan.toSkip.size)
        assertEquals(0, plan.conflicts.size)
        assertEquals("新增 1 项 · 覆盖 1 项 · 跳过 1 项 · 冲突 0 项", plan.describe())
    }

    @Test
    fun labelsFallBackToPhoneAndPlaceholder() {
        assertEquals("张三", ContactLabels.displayLabel(contact(" 张三 ")))
        assertEquals("13800000001", ContactLabels.displayLabel(contact("", "13800000001")))
        assertEquals("未命名联系人", ContactLabels.displayLabel(contact("")))
        val plan = RestorePlanner.plan(listOf(contact("", "13800000001")), emptyList())
        assertEquals("13800000001", plan.items.single().label)
    }

    @Test
    fun nameOnlyMatchAppliesWhenOneSideHasNoPhones() {
        val existing = listOf(device("张三", rawId = 7L))
        val plan = RestorePlanner.plan(listOf(contact("张三")), existing)
        assertEquals(RestoreAction.SKIP, plan.items.single().action)
    }

    @Test
    fun sameNameDifferentPhonesIsTreatedAsNewContact() {
        val existing = listOf(device("张三", "13800000001", rawId = 7L))
        val plan = RestorePlanner.plan(listOf(contact("张三", "13900000009")), existing)
        assertEquals(RestoreAction.ADD, plan.items.single().action)
    }

    @Test
    fun phoneMatchWinsOverDifferentName() {
        val existing = listOf(device("张三", "13800000001", rawId = 7L))
        val plan = RestorePlanner.plan(listOf(contact("张三丰", "13800000001")), existing)
        assertEquals(RestoreAction.SKIP, plan.items.single().action)
        assertEquals(7L, plan.items.single().matchedRawId)
    }

    @Test
    fun accountLabelFallsBackToLocalStorage() {
        assertEquals("本机通讯录", device("张三").accountLabel)
        assertEquals("Gmail", device("张三", account = "Gmail").accountLabel)
    }
}

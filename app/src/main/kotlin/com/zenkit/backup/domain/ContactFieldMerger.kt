package com.zenkit.backup.domain

import java.util.Locale

/**
 * 本机第一条 RawContact 上已存在、且由本应用管理的字段快照。
 * 仅用于字段级合并计算，不包含头像、分组等未管理字段。
 */
data class ContactSnapshot(
    val hasNameRow: Boolean = false,
    val displayName: String = "",
    val givenName: String = "",
    val familyName: String = "",
    val phones: List<LabeledValue> = emptyList(),
    val emails: List<LabeledValue> = emptyList(),
    val hasOrganizationRow: Boolean = false,
    val organization: String = "",
    val jobTitle: String = "",
    val addresses: List<PostalAddress> = emptyList(),
    val hasNoteRow: Boolean = false,
    val note: String = "",
)

data class ContactNameMerge(
    val displayName: String,
    val givenName: String,
    val familyName: String,
    val insert: Boolean,
)

data class ContactOrganizationMerge(
    val organization: String,
    val jobTitle: String,
    val insert: Boolean,
)

data class ContactNoteMerge(
    val note: String,
    val insert: Boolean,
)

/**
 * 覆盖恢复时的字段级合并计划：
 * 只包含需要更新或新增的内容，不包含任何删除操作。
 */
data class ContactMergePlan(
    val name: ContactNameMerge? = null,
    val addedPhones: List<LabeledValue> = emptyList(),
    val addedEmails: List<LabeledValue> = emptyList(),
    val organization: ContactOrganizationMerge? = null,
    val addedAddresses: List<PostalAddress> = emptyList(),
    val note: ContactNoteMerge? = null,
) {
    val isEmpty: Boolean
        get() = name == null && addedPhones.isEmpty() && addedEmails.isEmpty() &&
            organization == null && addedAddresses.isEmpty() && note == null
}

/**
 * 联系人字段级合并（纯 Kotlin，便于 JVM 单测）：
 * - 姓名、单位、职位、备注：备份字段非空时采用备份值，备份为空时保留本机原值；
 * - 号码、邮箱、地址：保留本机全部已有条目，仅追加备份中未出现的新条目（按规范化值去重）；
 * - 不产生删除操作，头像、分组等未管理字段由调用方原样保留。
 */
object ContactFieldMerger {
    fun merge(existing: ContactSnapshot, backup: ContactRecord): ContactMergePlan {
        val name = mergeName(existing, backup)
        val addedPhones = mergePhones(existing.phones, backup.phones)
        val addedEmails = mergeEmails(existing.emails, backup.emails)
        val organization = mergeOrganization(existing, backup)
        val addedAddresses = mergeAddresses(existing.addresses, backup.addresses)
        val note = mergeNote(existing, backup)
        return ContactMergePlan(
            name = name,
            addedPhones = addedPhones,
            addedEmails = addedEmails,
            organization = organization,
            addedAddresses = addedAddresses,
            note = note,
        )
    }

    private fun mergeName(existing: ContactSnapshot, backup: ContactRecord): ContactNameMerge? {
        val existingDisplay = existing.displayName.trim()
        val existingGiven = existing.givenName.trim()
        val existingFamily = existing.familyName.trim()
        val given = backup.givenName.trim().ifBlank { existingGiven }
        val family = backup.familyName.trim().ifBlank { existingFamily }
        val display = backup.displayName.trim().ifBlank { existingDisplay }
            .ifBlank { listOf(given, family).filter { it.isNotBlank() }.joinToString(" ").trim() }
        if (display.isBlank() && given.isBlank() && family.isBlank()) return null
        if (!existing.hasNameRow) {
            return ContactNameMerge(display, given, family, insert = true)
        }
        if (display == existingDisplay && given == existingGiven && family == existingFamily) return null
        return ContactNameMerge(display, given, family, insert = false)
    }

    private fun mergePhones(existing: List<LabeledValue>, incoming: List<LabeledValue>): List<LabeledValue> {
        val seen = HashSet<String>()
        for (item in existing) {
            val value = item.value.trim()
            if (value.isNotEmpty()) seen.add(phoneKey(value))
        }
        val added = mutableListOf<LabeledValue>()
        for (item in incoming) {
            val value = item.value.trim()
            if (value.isEmpty()) continue
            if (seen.add(phoneKey(value))) added.add(LabeledValue(value, item.type))
        }
        return added
    }

    private fun mergeEmails(existing: List<LabeledValue>, incoming: List<LabeledValue>): List<LabeledValue> {
        val seen = HashSet<String>()
        for (item in existing) {
            val value = item.value.trim()
            if (value.isNotEmpty()) seen.add(value.lowercase(Locale.ROOT))
        }
        val added = mutableListOf<LabeledValue>()
        for (item in incoming) {
            val value = item.value.trim()
            if (value.isEmpty()) continue
            if (seen.add(value.lowercase(Locale.ROOT))) added.add(LabeledValue(value, item.type))
        }
        return added
    }

    private fun mergeOrganization(existing: ContactSnapshot, backup: ContactRecord): ContactOrganizationMerge? {
        val existingOrganization = existing.organization.trim()
        val existingTitle = existing.jobTitle.trim()
        val organization = backup.organization.trim().ifBlank { existingOrganization }
        val jobTitle = backup.jobTitle.trim().ifBlank { existingTitle }
        if (organization.isBlank() && jobTitle.isBlank()) return null
        if (!existing.hasOrganizationRow) {
            return ContactOrganizationMerge(organization, jobTitle, insert = true)
        }
        if (organization == existingOrganization && jobTitle == existingTitle) return null
        return ContactOrganizationMerge(organization, jobTitle, insert = false)
    }

    private fun mergeAddresses(existing: List<PostalAddress>, incoming: List<PostalAddress>): List<PostalAddress> {
        val seen = HashSet<String>()
        for (address in existing) {
            if (!address.isBlank()) seen.add(addressKey(address))
        }
        val added = mutableListOf<PostalAddress>()
        for (address in incoming) {
            if (address.isBlank()) continue
            if (seen.add(addressKey(address))) added.add(address)
        }
        return added
    }

    private fun mergeNote(existing: ContactSnapshot, backup: ContactRecord): ContactNoteMerge? {
        val incoming = backup.note.trim()
        if (incoming.isBlank() || incoming == existing.note.trim()) return null
        return ContactNoteMerge(incoming, insert = !existing.hasNoteRow)
    }

    private fun phoneKey(value: String): String {
        val normalized = ContactIdentity.normalizePhone(value)
        return normalized.ifEmpty { value.lowercase(Locale.ROOT) }
    }

    private fun addressKey(address: PostalAddress): String = listOf(
        address.poBox,
        address.extended,
        address.street,
        address.city,
        address.region,
        address.postalCode,
        address.country,
        address.type.lowercase(Locale.ROOT),
    ).joinToString("\u001F") { it.trim() }
}

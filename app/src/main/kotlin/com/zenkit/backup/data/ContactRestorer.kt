package com.zenkit.backup.data

import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Note
import android.provider.ContactsContract.CommonDataKinds.Organization
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import com.zenkit.backup.domain.ContactDeduplicator
import com.zenkit.backup.domain.ContactFieldMerger
import com.zenkit.backup.domain.ContactIdentity
import com.zenkit.backup.domain.ContactRecord
import com.zenkit.backup.domain.ContactSnapshot
import com.zenkit.backup.domain.LabeledValue
import com.zenkit.backup.domain.PostalAddress
import com.zenkit.backup.domain.RestoreOptions
import com.zenkit.backup.domain.RestoreStrategy
import com.zenkit.backup.domain.RestoreSummary
import java.io.IOException

interface ContactRestorer {
    fun restore(
        contacts: List<ContactRecord>,
        options: RestoreOptions = RestoreOptions(),
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false },
    ): RestoreSummary
}

class AndroidContactRestorer(context: Context) : ContactRestorer {
    private val resolver = context.applicationContext.contentResolver

    /** 本机已有的联系人身份与用于覆盖更新的 RawContacts 行号（取第一条未删除的 RawContact）。 */
    private class ExistingContact(val identity: ContactIdentity, val rawId: Long?)

    override fun restore(
        contacts: List<ContactRecord>,
        options: RestoreOptions,
        onProgress: (done: Int, total: Int) -> Unit,
        isCancelled: () -> Boolean,
    ): RestoreSummary {
        var succeeded = 0
        var updated = 0
        var skipped = 0
        var processed = 0
        var cancelled = false
        val failures = mutableListOf<String>()
        onProgress(0, contacts.size)
        // 先读取本机已有联系人构建判重器；读取失败时退化为不去重，不阻断恢复。
        val existing = loadExistingContacts()
        val dedupe = ContactDeduplicator(existing.map { it.identity })
        val overwrite = options.strategy == RestoreStrategy.OVERWRITE_EXISTING
        val updatedIndices = mutableSetOf<Int>()
        for (contact in contacts) {
            if (isCancelled()) {
                cancelled = true
                break
            }
            processed++
            try {
                val matchIndex = dedupe.findMatchIndex(contact)
                if (matchIndex >= 0) {
                    if (!overwrite) {
                        skipped++
                        continue
                    }
                    val target = existing.getOrNull(matchIndex)
                    if (target == null || matchIndex in updatedIndices) {
                        // 与本次批次前面新增或更新过的条目重复，跳过以免产生重复联系人。
                        skipped++
                        continue
                    }
                    val rawId = target.rawId
                    if (rawId == null) {
                        failures.add("${displayLabel(contact)}: 无法定位本机已有联系人，未更新")
                        continue
                    }
                    try {
                        updateContact(rawId, contact)
                        dedupe.replace(matchIndex, ContactIdentity.from(contact))
                        updatedIndices.add(matchIndex)
                        updated++
                    } catch (e: Exception) {
                        failures.add("${displayLabel(contact)}: ${e.message ?: "更新失败"}")
                    }
                    continue
                }
                try {
                    insertContact(contact)
                    dedupe.remember(contact)
                    succeeded++
                } catch (e: Exception) {
                    failures.add("${displayLabel(contact)}: ${e.message ?: "写入失败"}")
                }
            } finally {
                onProgress(processed, contacts.size)
            }
        }
        return RestoreSummary(
            total = contacts.size,
            succeeded = succeeded,
            failed = processed - succeeded - skipped - updated,
            failures = failures.take(20),
            skipped = skipped,
            updated = updated,
            cancelled = cancelled,
        )
    }

    /**
     * 读取本机联系人的姓名、号码（联系人表与电话表）以及 RawContacts 行号（覆盖更新用）。
     * 身份为空（无姓名无号码）的条目被过滤，保证返回顺序与判重器下标一一对应。
     */
    private fun loadExistingContacts(): List<ExistingContact> = try {
        val rawIds = try {
            queryRawIds()
        } catch (_: Exception) {
            emptyMap()
        }
        val names = mutableMapOf<Long, String>()
        val phoneNumbers = mutableMapOf<Long, MutableList<String>>()
        resolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(ContactsContract.Contacts._ID)
            val nameIndex = cursor.getColumnIndexOrThrow(ContactsContract.Contacts.DISPLAY_NAME)
            while (cursor.moveToNext()) {
                names[cursor.getLong(idIndex)] = cursor.getString(nameIndex) ?: ""
            }
        }
        resolver.query(
            Phone.CONTENT_URI,
            arrayOf(Phone.CONTACT_ID, Phone.NUMBER),
            null,
            null,
            null,
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(Phone.CONTACT_ID)
            val numberIndex = cursor.getColumnIndexOrThrow(Phone.NUMBER)
            while (cursor.moveToNext()) {
                val number = cursor.getString(numberIndex) ?: continue
                phoneNumbers.getOrPut(cursor.getLong(idIndex)) { mutableListOf() }.add(number)
            }
        }
        val result = mutableListOf<ExistingContact>()
        names.forEach { (id, name) ->
            val identity = ContactIdentity.of(name, phoneNumbers[id].orEmpty())
            if (!identity.isEmpty) {
                result.add(ExistingContact(identity, rawIds[id]))
            }
        }
        result
    } catch (_: Exception) {
        emptyList()
    }

    /** 查询未删除的 RawContacts：联系人 id -> 第一条 RawContact 行号。 */
    private fun queryRawIds(): Map<Long, Long> {
        val rawIds = mutableMapOf<Long, Long>()
        resolver.query(
            ContactsContract.RawContacts.CONTENT_URI,
            arrayOf(
                ContactsContract.RawContacts._ID,
                ContactsContract.RawContacts.CONTACT_ID,
            ),
            "${ContactsContract.RawContacts.DELETED}=0",
            null,
            "${ContactsContract.RawContacts._ID} ASC",
        )?.use { cursor ->
            val rawIndex = cursor.getColumnIndexOrThrow(ContactsContract.RawContacts._ID)
            val contactIndex = cursor.getColumnIndexOrThrow(ContactsContract.RawContacts.CONTACT_ID)
            while (cursor.moveToNext()) {
                val contactId = cursor.getLong(contactIndex)
                if (contactId !in rawIds) {
                    rawIds[contactId] = cursor.getLong(rawIndex)
                }
            }
        }
        return rawIds
    }

    private fun insertContact(contact: ContactRecord) {
        val rawValues = ContentValues().apply {
            put(ContactsContract.RawContacts.ACCOUNT_NAME, null as String?)
            put(ContactsContract.RawContacts.ACCOUNT_TYPE, null as String?)
        }
        val rawUri = resolver.insert(ContactsContract.RawContacts.CONTENT_URI, rawValues)
            ?: throw IOException("无法创建联系人")
        val rawId = ContentUris.parseId(rawUri)
        try {
            resolver.applyBatch(ContactsContract.AUTHORITY, ArrayList(buildDataOps(rawId, contact)))
        } catch (e: Exception) {
            try {
                resolver.delete(rawUri, null, null)
            } catch (_: Exception) {
                // 回滚失败不覆盖原始错误
            }
            throw e
        }
    }

    /**
     * 覆盖更新已存在联系人：读取第一条 RawContact 上由本应用管理的字段快照，
     * 通过 [ContactFieldMerger] 做字段级合并后只提交必要的更新与新增操作。
     * 备份中为空白的字段保留本机原值，号码 / 邮箱 / 地址只追加去重后的新条目，
     * 不删除任何原有数据行，头像、分组等未管理字段保持不动；仅修改第一条 RawContact。
     */
    private fun updateContact(rawId: Long, contact: ContactRecord) {
        val existing = loadRawContactSnapshot(rawId)
        val plan = ContactFieldMerger.merge(existing.snapshot, contact)
        if (plan.isEmpty) return
        val ops = ArrayList<ContentProviderOperation>()
        plan.name?.let { name ->
            val rowId = existing.nameRowId
            if (name.insert || rowId == null) {
                ops.add(buildNameInsert(rawId, name.displayName, name.givenName, name.familyName))
            } else {
                val builder = ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
                    .withSelection("${ContactsContract.Data._ID}=?", arrayOf(rowId.toString()))
                    .withValue(StructuredName.DISPLAY_NAME, name.displayName)
                if (name.givenName.isNotBlank()) builder.withValue(StructuredName.GIVEN_NAME, name.givenName)
                if (name.familyName.isNotBlank()) builder.withValue(StructuredName.FAMILY_NAME, name.familyName)
                ops.add(builder.build())
            }
        }
        for (phone in plan.addedPhones) ops.add(buildPhoneInsert(rawId, phone))
        for (email in plan.addedEmails) ops.add(buildEmailInsert(rawId, email))
        plan.organization?.let { org ->
            val rowId = existing.organizationRowId
            if (org.insert || rowId == null) {
                ops.add(buildOrganizationInsert(rawId, org.organization, org.jobTitle))
            } else {
                val builder = ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
                    .withSelection("${ContactsContract.Data._ID}=?", arrayOf(rowId.toString()))
                if (org.organization.isNotBlank()) builder.withValue(Organization.COMPANY, org.organization)
                if (org.jobTitle.isNotBlank()) builder.withValue(Organization.TITLE, org.jobTitle)
                ops.add(builder.build())
            }
        }
        for (address in plan.addedAddresses) ops.add(buildAddressInsert(rawId, address))
        plan.note?.let { note ->
            val rowId = existing.noteRowId
            if (note.insert || rowId == null) {
                ops.add(buildNoteInsert(rawId, note.note))
            } else {
                ops.add(
                    ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
                        .withSelection("${ContactsContract.Data._ID}=?", arrayOf(rowId.toString()))
                        .withValue(Note.NOTE, note.note)
                        .build(),
                )
            }
        }
        if (ops.isNotEmpty()) resolver.applyBatch(ContactsContract.AUTHORITY, ops)
    }

    private class RawContactSnapshot(
        val snapshot: ContactSnapshot,
        val nameRowId: Long? = null,
        val organizationRowId: Long? = null,
        val noteRowId: Long? = null,
    )

    /** 读取指定 RawContact 上本应用管理的字段行与行号（用于字段级合并与就地更新）。 */
    private fun loadRawContactSnapshot(rawId: Long): RawContactSnapshot {
        var nameRowId: Long? = null
        var displayName = ""
        var givenName = ""
        var familyName = ""
        val phones = mutableListOf<LabeledValue>()
        val emails = mutableListOf<LabeledValue>()
        var organizationRowId: Long? = null
        var organization = ""
        var jobTitle = ""
        val addresses = mutableListOf<PostalAddress>()
        var noteRowId: Long? = null
        var note = ""
        val projection = arrayOf(
            ContactsContract.Data._ID,
            ContactsContract.Data.MIMETYPE,
            ContactsContract.Data.DATA1,
            ContactsContract.Data.DATA2,
            ContactsContract.Data.DATA3,
            ContactsContract.Data.DATA4,
            ContactsContract.Data.DATA5,
            ContactsContract.Data.DATA6,
            ContactsContract.Data.DATA7,
            ContactsContract.Data.DATA8,
            ContactsContract.Data.DATA9,
            ContactsContract.Data.DATA10,
        )
        resolver.query(
            ContactsContract.Data.CONTENT_URI,
            projection,
            "${ContactsContract.Data.RAW_CONTACT_ID}=?",
            arrayOf(rawId.toString()),
            "${ContactsContract.Data._ID} ASC",
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val rowId = cursor.getLong(0)
                val mime = cursor.getString(1) ?: continue
                when (mime) {
                    StructuredName.CONTENT_ITEM_TYPE -> {
                        if (nameRowId == null) {
                            nameRowId = rowId
                            displayName = cursor.getString(2).orEmpty().trim()
                            givenName = cursor.getString(3).orEmpty().trim()
                            familyName = cursor.getString(4).orEmpty().trim()
                        }
                    }
                    Phone.CONTENT_ITEM_TYPE -> {
                        val number = cursor.getString(2).orEmpty().trim()
                        if (number.isNotEmpty()) {
                            val type = cursor.getString(3)?.toIntOrNull() ?: Phone.TYPE_OTHER
                            phones.add(LabeledValue(number, phoneTypeToVCard(type)))
                        }
                    }
                    Email.CONTENT_ITEM_TYPE -> {
                        val address = cursor.getString(2).orEmpty().trim()
                        if (address.isNotEmpty()) {
                            val type = cursor.getString(3)?.toIntOrNull() ?: Email.TYPE_OTHER
                            emails.add(LabeledValue(address, emailTypeToVCard(type)))
                        }
                    }
                    Organization.CONTENT_ITEM_TYPE -> {
                        if (organizationRowId == null) {
                            organizationRowId = rowId
                            organization = cursor.getString(2).orEmpty().trim()
                            jobTitle = cursor.getString(6).orEmpty().trim()
                        }
                    }
                    StructuredPostal.CONTENT_ITEM_TYPE -> {
                        val type = cursor.getString(3)?.toIntOrNull() ?: StructuredPostal.TYPE_OTHER
                        val postalType = addressTypeToVCard(type)
                        val address = PostalAddress(
                            poBox = cursor.getString(6).orEmpty().trim(),
                            street = cursor.getString(5).orEmpty().trim(),
                            city = cursor.getString(8).orEmpty().trim(),
                            region = cursor.getString(9).orEmpty().trim(),
                            postalCode = cursor.getString(10).orEmpty().trim(),
                            country = cursor.getString(11).orEmpty().trim(),
                            type = postalType,
                        )
                        if (address.isBlank()) {
                            val formatted = cursor.getString(2).orEmpty().trim()
                            if (formatted.isNotEmpty()) {
                                addresses.add(PostalAddress(street = formatted, type = postalType))
                            }
                        } else {
                            addresses.add(address)
                        }
                    }
                    Note.CONTENT_ITEM_TYPE -> {
                        if (noteRowId == null) {
                            noteRowId = rowId
                            note = cursor.getString(2).orEmpty()
                        }
                    }
                }
            }
        }
        val snapshot = ContactSnapshot(
            hasNameRow = nameRowId != null,
            displayName = displayName,
            givenName = givenName,
            familyName = familyName,
            phones = phones,
            emails = emails,
            hasOrganizationRow = organizationRowId != null,
            organization = organization,
            jobTitle = jobTitle,
            addresses = addresses,
            hasNoteRow = noteRowId != null,
            note = note,
        )
        return RawContactSnapshot(snapshot, nameRowId, organizationRowId, noteRowId)
    }

    private fun buildNameInsert(
        rawId: Long,
        displayName: String,
        givenName: String,
        familyName: String,
    ): ContentProviderOperation {
        val nameBuilder = ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
            .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawId)
            .withValue(ContactsContract.Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE)
            .withValue(StructuredName.DISPLAY_NAME, displayName)
        if (givenName.isNotBlank()) nameBuilder.withValue(StructuredName.GIVEN_NAME, givenName)
        if (familyName.isNotBlank()) nameBuilder.withValue(StructuredName.FAMILY_NAME, familyName)
        return nameBuilder.build()
    }

    private fun buildPhoneInsert(rawId: Long, phone: LabeledValue): ContentProviderOperation =
        ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
            .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawId)
            .withValue(ContactsContract.Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE)
            .withValue(Phone.NUMBER, phone.value)
            .withValue(Phone.TYPE, vCardToPhoneType(phone.type))
            .build()

    private fun buildEmailInsert(rawId: Long, email: LabeledValue): ContentProviderOperation =
        ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
            .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawId)
            .withValue(ContactsContract.Data.MIMETYPE, Email.CONTENT_ITEM_TYPE)
            .withValue(Email.ADDRESS, email.value)
            .withValue(Email.TYPE, vCardToEmailType(email.type))
            .build()

    private fun buildOrganizationInsert(rawId: Long, organization: String, jobTitle: String): ContentProviderOperation {
        val orgBuilder = ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
            .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawId)
            .withValue(ContactsContract.Data.MIMETYPE, Organization.CONTENT_ITEM_TYPE)
        if (organization.isNotBlank()) orgBuilder.withValue(Organization.COMPANY, organization)
        if (jobTitle.isNotBlank()) orgBuilder.withValue(Organization.TITLE, jobTitle)
        return orgBuilder.build()
    }

    private fun buildAddressInsert(rawId: Long, address: PostalAddress): ContentProviderOperation {
        val formatted = formatAddress(address)
        return ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
            .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawId)
            .withValue(ContactsContract.Data.MIMETYPE, StructuredPostal.CONTENT_ITEM_TYPE)
            .withValue(StructuredPostal.FORMATTED_ADDRESS, formatted)
            .withValue(StructuredPostal.STREET, address.street.takeIf { it.isNotBlank() })
            .withValue(StructuredPostal.POBOX, address.poBox.takeIf { it.isNotBlank() })
            .withValue(StructuredPostal.CITY, address.city.takeIf { it.isNotBlank() })
            .withValue(StructuredPostal.REGION, address.region.takeIf { it.isNotBlank() })
            .withValue(StructuredPostal.POSTCODE, address.postalCode.takeIf { it.isNotBlank() })
            .withValue(StructuredPostal.COUNTRY, address.country.takeIf { it.isNotBlank() })
            .withValue(StructuredPostal.TYPE, vCardToAddressType(address.type))
            .build()
    }

    private fun buildNoteInsert(rawId: Long, note: String): ContentProviderOperation =
        ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
            .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawId)
            .withValue(ContactsContract.Data.MIMETYPE, Note.CONTENT_ITEM_TYPE)
            .withValue(Note.NOTE, note)
            .build()

    private fun buildDataOps(rawId: Long, contact: ContactRecord): List<ContentProviderOperation> {
        val ops = ArrayList<ContentProviderOperation>()
        ops.add(buildNameInsert(rawId, contact.displayName, contact.givenName, contact.familyName))
        for (phone in contact.phones) {
            if (phone.value.isBlank()) continue
            ops.add(buildPhoneInsert(rawId, phone))
        }
        for (email in contact.emails) {
            if (email.value.isBlank()) continue
            ops.add(buildEmailInsert(rawId, email))
        }
        if (contact.organization.isNotBlank() || contact.jobTitle.isNotBlank()) {
            ops.add(buildOrganizationInsert(rawId, contact.organization, contact.jobTitle))
        }
        for (address in contact.addresses) {
            if (address.isBlank()) continue
            ops.add(buildAddressInsert(rawId, address))
        }
        if (contact.note.isNotBlank()) {
            ops.add(buildNoteInsert(rawId, contact.note))
        }
        return ops
    }

    private fun displayLabel(contact: ContactRecord): String =
        contact.displayName.trim().ifEmpty {
            contact.phones.firstOrNull { it.value.isNotBlank() }?.value ?: "未命名联系人"
        }

    private fun formatAddress(address: PostalAddress): String {
        val parts = listOf(address.country, address.region, address.city, address.street)
            .filter { it.isNotBlank() }
        return parts.joinToString(" ").ifBlank { address.postalCode }
    }
}

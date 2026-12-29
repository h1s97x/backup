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
import com.zenkit.backup.domain.ContactIdentity
import com.zenkit.backup.domain.ContactRecord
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
    private fun loadExistingContacts(): List<ExistingContact> {
        return try {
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
     * 覆盖更新已存在联系人：先删除该 RawContact 上由本应用管理的字段（姓名、号码、邮箱、单位、地址、备注），
     * 再按备份内容写入；头像、分组等其它字段保持不动。仅修改第一条 RawContact，其它账户下的同名数据不受影响。
     */
    private fun updateContact(rawId: Long, contact: ContactRecord) {
        val ops = ArrayList<ContentProviderOperation>()
        val placeholders = MANAGED_MIMETYPES.joinToString(",") { "?" }
        ops.add(
            ContentProviderOperation.newDelete(ContactsContract.Data.CONTENT_URI)
                .withSelection(
                    "${ContactsContract.Data.RAW_CONTACT_ID}=? AND ${ContactsContract.Data.MIMETYPE} IN ($placeholders)",
                    arrayOf(rawId.toString()) + MANAGED_MIMETYPES,
                )
                .build(),
        )
        ops.addAll(buildDataOps(rawId, contact))
        resolver.applyBatch(ContactsContract.AUTHORITY, ops)
    }

    private fun buildDataOps(rawId: Long, contact: ContactRecord): List<ContentProviderOperation> {
        val ops = ArrayList<ContentProviderOperation>()
        val nameBuilder = ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
            .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawId)
            .withValue(ContactsContract.Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE)
            .withValue(StructuredName.DISPLAY_NAME, contact.displayName)
        if (contact.givenName.isNotBlank()) {
            nameBuilder.withValue(StructuredName.GIVEN_NAME, contact.givenName)
        }
        if (contact.familyName.isNotBlank()) {
            nameBuilder.withValue(StructuredName.FAMILY_NAME, contact.familyName)
        }
        ops.add(nameBuilder.build())
        for (phone in contact.phones) {
            if (phone.value.isBlank()) continue
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawId)
                    .withValue(ContactsContract.Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE)
                    .withValue(Phone.NUMBER, phone.value)
                    .withValue(Phone.TYPE, vCardToPhoneType(phone.type))
                    .build(),
            )
        }
        for (email in contact.emails) {
            if (email.value.isBlank()) continue
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawId)
                    .withValue(ContactsContract.Data.MIMETYPE, Email.CONTENT_ITEM_TYPE)
                    .withValue(Email.ADDRESS, email.value)
                    .withValue(Email.TYPE, vCardToEmailType(email.type))
                    .build(),
            )
        }
        if (contact.organization.isNotBlank() || contact.jobTitle.isNotBlank()) {
            val orgBuilder = ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawId)
                .withValue(ContactsContract.Data.MIMETYPE, Organization.CONTENT_ITEM_TYPE)
            if (contact.organization.isNotBlank()) orgBuilder.withValue(Organization.COMPANY, contact.organization)
            if (contact.jobTitle.isNotBlank()) orgBuilder.withValue(Organization.TITLE, contact.jobTitle)
            ops.add(orgBuilder.build())
        }
        for (address in contact.addresses) {
            if (address.isBlank()) continue
            val formatted = formatAddress(address)
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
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
                    .build(),
            )
        }
        if (contact.note.isNotBlank()) {
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawId)
                    .withValue(ContactsContract.Data.MIMETYPE, Note.CONTENT_ITEM_TYPE)
                    .withValue(Note.NOTE, contact.note)
                    .build(),
            )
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

    private companion object {
        val MANAGED_MIMETYPES = arrayOf(
            StructuredName.CONTENT_ITEM_TYPE,
            Phone.CONTENT_ITEM_TYPE,
            Email.CONTENT_ITEM_TYPE,
            Organization.CONTENT_ITEM_TYPE,
            StructuredPostal.CONTENT_ITEM_TYPE,
            Note.CONTENT_ITEM_TYPE,
        )
    }
}

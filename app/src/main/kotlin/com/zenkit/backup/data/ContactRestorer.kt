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
import com.zenkit.backup.domain.ContactRecord
import com.zenkit.backup.domain.PostalAddress
import com.zenkit.backup.domain.RestoreSummary
import java.io.IOException

interface ContactRestorer {
    fun restore(contacts: List<ContactRecord>): RestoreSummary
}

class AndroidContactRestorer(context: Context) : ContactRestorer {
    private val resolver = context.applicationContext.contentResolver

    override fun restore(contacts: List<ContactRecord>): RestoreSummary {
        var succeeded = 0
        val failures = mutableListOf<String>()
        for (contact in contacts) {
            try {
                insertContact(contact)
                succeeded++
            } catch (e: Exception) {
                failures.add("${contact.displayName}: ${e.message ?: "写入失败"}")
            }
        }
        return RestoreSummary(
            total = contacts.size,
            succeeded = succeeded,
            failed = contacts.size - succeeded,
            failures = failures.take(20),
        )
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
            resolver.applyBatch(ContactsContract.AUTHORITY, ops)
        } catch (e: Exception) {
            try {
                resolver.delete(rawUri, null, null)
            } catch (_: Exception) {
                // 回滚失败不覆盖原始错误
            }
            throw e
        }
    }

    private fun formatAddress(address: PostalAddress): String {
        val parts = listOf(address.country, address.region, address.city, address.street)
            .filter { it.isNotBlank() }
        return parts.joinToString(" ").ifBlank { address.postalCode }
    }
}

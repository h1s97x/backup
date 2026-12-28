package com.zenkit.backup.data

import android.content.ContentResolver
import android.content.Context
import android.os.Build
import android.provider.CalendarContract
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Organization
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import android.provider.Telephony
import com.zenkit.backup.domain.CalendarEventRecord
import com.zenkit.backup.domain.CallLogRecord
import com.zenkit.backup.domain.ContactRecord
import com.zenkit.backup.domain.DeviceInfo
import com.zenkit.backup.domain.LabeledValue
import com.zenkit.backup.domain.PostalAddress
import com.zenkit.backup.domain.SmsRecord
import com.zenkit.backup.domain.VCardCodec
import java.util.Locale

interface DeviceDataSource {
    fun readContacts(): List<ContactRecord>
    fun readSms(): List<SmsRecord>
    fun readCallLogs(): List<CallLogRecord>
    fun readCalendarEvents(): List<CalendarEventRecord>
    fun deviceInfo(): DeviceInfo
}

internal fun phoneTypeToVCard(type: Int): String = when (type) {
    Phone.TYPE_MOBILE -> "CELL"
    Phone.TYPE_HOME -> "HOME"
    Phone.TYPE_WORK -> "WORK"
    Phone.TYPE_FAX_HOME, Phone.TYPE_FAX_WORK -> "FAX"
    Phone.TYPE_PAGER -> "PAGER"
    else -> "VOICE"
}

internal fun vCardToPhoneType(type: String): Int = when (type.uppercase(Locale.ROOT)) {
    "CELL" -> Phone.TYPE_MOBILE
    "HOME" -> Phone.TYPE_HOME
    "WORK" -> Phone.TYPE_WORK
    "FAX" -> Phone.TYPE_FAX_WORK
    "PAGER" -> Phone.TYPE_PAGER
    else -> Phone.TYPE_OTHER
}

internal fun emailTypeToVCard(type: Int): String = when (type) {
    Email.TYPE_WORK -> "WORK"
    Email.TYPE_HOME -> "HOME"
    else -> "INTERNET"
}

internal fun vCardToEmailType(type: String): Int = when (type.uppercase(Locale.ROOT)) {
    "WORK" -> Email.TYPE_WORK
    "HOME" -> Email.TYPE_HOME
    else -> Email.TYPE_OTHER
}

internal fun addressTypeToVCard(type: Int): String = when (type) {
    StructuredPostal.TYPE_WORK -> "WORK"
    StructuredPostal.TYPE_HOME -> "HOME"
    else -> "OTHER"
}

internal fun vCardToAddressType(type: String): Int = when (type.uppercase(Locale.ROOT)) {
    "WORK" -> StructuredPostal.TYPE_WORK
    "HOME" -> StructuredPostal.TYPE_HOME
    else -> StructuredPostal.TYPE_OTHER
}

class AndroidDeviceDataSource(context: Context) : DeviceDataSource {
    private val appContext = context.applicationContext
    private val resolver: ContentResolver get() = appContext.contentResolver

    override fun deviceInfo(): DeviceInfo = DeviceInfo(
        manufacturer = Build.MANUFACTURER.orEmpty(),
        model = Build.MODEL.orEmpty(),
        sdkInt = Build.VERSION.SDK_INT,
    )

    override fun readContacts(): List<ContactRecord> {
        val names = LinkedHashMap<Long, String>()
        resolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY),
            null,
            null,
            null,
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(ContactsContract.Contacts._ID)
            val nameIndex = cursor.getColumnIndexOrThrow(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY)
            while (cursor.moveToNext()) {
                names[cursor.getLong(idIndex)] = cursor.getString(nameIndex).orEmpty()
            }
        }
        val rowsByContact = LinkedHashMap<Long, MutableList<DataRow>>()
        val projection = arrayOf(
            ContactsContract.Data.CONTACT_ID,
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
        resolver.query(ContactsContract.Data.CONTENT_URI, projection, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val mime = cursor.getString(1) ?: continue
                val row = DataRow(
                    mime = mime,
                    data1 = cursor.getString(2),
                    data2 = cursor.getString(3),
                    data3 = cursor.getString(4),
                    data4 = cursor.getString(5),
                    data5 = cursor.getString(6),
                    data6 = cursor.getString(7),
                    data7 = cursor.getString(8),
                    data8 = cursor.getString(9),
                    data9 = cursor.getString(10),
                    data10 = cursor.getString(11),
                )
                rowsByContact.getOrPut(cursor.getLong(0)) { mutableListOf() }.add(row)
            }
        }
        val result = mutableListOf<ContactRecord>()
        for ((contactId, rawName) in names) {
            val rows = rowsByContact[contactId].orEmpty()
            var givenName = ""
            var familyName = ""
            var note = ""
            var organization = ""
            var jobTitle = ""
            val phones = mutableListOf<LabeledValue>()
            val emails = mutableListOf<LabeledValue>()
            val addresses = mutableListOf<PostalAddress>()
            for (row in rows) {
                when (row.mime) {
                    StructuredName.CONTENT_ITEM_TYPE -> {
                        if (givenName.isBlank()) givenName = row.data2.orEmpty().trim()
                        if (familyName.isBlank()) familyName = row.data3.orEmpty().trim()
                    }
                    Phone.CONTENT_ITEM_TYPE -> {
                        val number = row.data1.orEmpty().trim()
                        if (number.isNotEmpty()) {
                            phones.add(LabeledValue(number, phoneTypeToVCard(row.data2?.toIntOrNull() ?: Phone.TYPE_OTHER)))
                        }
                    }
                    Email.CONTENT_ITEM_TYPE -> {
                        val address = row.data1.orEmpty().trim()
                        if (address.isNotEmpty()) {
                            emails.add(LabeledValue(address, emailTypeToVCard(row.data2?.toIntOrNull() ?: Email.TYPE_OTHER)))
                        }
                    }
                    ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE -> {
                        if (note.isBlank()) note = row.data1.orEmpty().trim()
                    }
                    Organization.CONTENT_ITEM_TYPE -> {
                        if (organization.isBlank()) organization = row.data1.orEmpty().trim()
                        if (jobTitle.isBlank()) jobTitle = row.data5.orEmpty().trim()
                    }
                    StructuredPostal.CONTENT_ITEM_TYPE -> {
                        val type = addressTypeToVCard(row.data2?.toIntOrNull() ?: StructuredPostal.TYPE_OTHER)
                        val address = PostalAddress(
                            poBox = row.data5.orEmpty().trim(),
                            street = row.data4.orEmpty().trim(),
                            city = row.data7.orEmpty().trim(),
                            region = row.data8.orEmpty().trim(),
                            postalCode = row.data9.orEmpty().trim(),
                            country = row.data10.orEmpty().trim(),
                            type = type,
                        )
                        if (address.isBlank()) {
                            val formatted = row.data1.orEmpty().trim()
                            if (formatted.isNotEmpty()) {
                                addresses.add(PostalAddress(street = formatted, type = type))
                            }
                        } else {
                            addresses.add(address)
                        }
                    }
                }
            }
            val composed = listOf(givenName, familyName).filter { it.isNotBlank() }.joinToString(" ").trim()
            val displayName = rawName.trim()
                .ifEmpty { composed }
                .ifEmpty { phones.firstOrNull()?.value ?: emails.firstOrNull()?.value ?: VCardCodec.UNNAMED_CONTACT }
            result.add(
                ContactRecord(
                    displayName = displayName,
                    givenName = givenName,
                    familyName = familyName,
                    phones = phones.distinctBy { it.type to it.value },
                    emails = emails.distinctBy { it.type to it.value },
                    addresses = addresses.distinct(),
                    note = note,
                    organization = organization,
                    jobTitle = jobTitle,
                ),
            )
        }
        return result.sortedWith(
            compareBy<ContactRecord> { it.displayName.lowercase(Locale.getDefault()) }
                .thenBy { it.phones.firstOrNull()?.value.orEmpty() },
        )
    }

    override fun readSms(): List<SmsRecord> {
        val result = mutableListOf<SmsRecord>()
        val projection = arrayOf("_id", "address", "date", "type", "body", "read")
        resolver.query(Telephony.Sms.CONTENT_URI, projection, null, null, "date ASC")?.use { cursor ->
            val addressIndex = cursor.getColumnIndexOrThrow("address")
            val dateIndex = cursor.getColumnIndexOrThrow("date")
            val typeIndex = cursor.getColumnIndexOrThrow("type")
            val bodyIndex = cursor.getColumnIndexOrThrow("body")
            val readIndex = cursor.getColumnIndexOrThrow("read")
            while (cursor.moveToNext()) {
                result.add(
                    SmsRecord(
                        address = cursor.getString(addressIndex).orEmpty(),
                        date = cursor.getLong(dateIndex),
                        type = cursor.getInt(typeIndex),
                        body = cursor.getString(bodyIndex).orEmpty(),
                        read = if (cursor.isNull(readIndex)) true else cursor.getInt(readIndex) != 0,
                    ),
                )
            }
        }
        return result
    }

    override fun readCallLogs(): List<CallLogRecord> {
        val result = mutableListOf<CallLogRecord>()
        val projection = arrayOf(
            CallLog.Calls.NUMBER,
            CallLog.Calls.DATE,
            CallLog.Calls.DURATION,
            CallLog.Calls.TYPE,
            CallLog.Calls.CACHED_NAME,
        )
        resolver.query(CallLog.Calls.CONTENT_URI, projection, null, null, "${CallLog.Calls.DATE} ASC")?.use { cursor ->
            val numberIndex = cursor.getColumnIndexOrThrow(CallLog.Calls.NUMBER)
            val dateIndex = cursor.getColumnIndexOrThrow(CallLog.Calls.DATE)
            val durationIndex = cursor.getColumnIndexOrThrow(CallLog.Calls.DURATION)
            val typeIndex = cursor.getColumnIndexOrThrow(CallLog.Calls.TYPE)
            val nameIndex = cursor.getColumnIndexOrThrow(CallLog.Calls.CACHED_NAME)
            while (cursor.moveToNext()) {
                result.add(
                    CallLogRecord(
                        number = cursor.getString(numberIndex).orEmpty(),
                        date = cursor.getLong(dateIndex),
                        durationSeconds = cursor.getLong(durationIndex),
                        type = cursor.getInt(typeIndex),
                        name = cursor.getString(nameIndex).orEmpty(),
                    ),
                )
            }
        }
        return result
    }

    override fun readCalendarEvents(): List<CalendarEventRecord> {
        val calendarNames = mutableMapOf<Long, String>()
        resolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                calendarNames[cursor.getLong(0)] = cursor.getString(1).orEmpty()
            }
        }
        val result = mutableListOf<CalendarEventRecord>()
        val projection = arrayOf(
            CalendarContract.Events._ID,
            CalendarContract.Events.CALENDAR_ID,
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.DTEND,
            CalendarContract.Events.ALL_DAY,
            CalendarContract.Events.EVENT_TIMEZONE,
            CalendarContract.Events.RRULE,
            CalendarContract.Events.EVENT_LOCATION,
            CalendarContract.Events.DESCRIPTION,
            CalendarContract.Events.ORGANIZER,
        )
        resolver.query(CalendarContract.Events.CONTENT_URI, projection, null, null, "${CalendarContract.Events.DTSTART} ASC")?.use { cursor ->
            while (cursor.moveToNext()) {
                result.add(
                    CalendarEventRecord(
                        id = cursor.getLong(0),
                        calendarName = calendarNames[cursor.getLong(1)].orEmpty(),
                        title = cursor.getString(2).orEmpty(),
                        startMillis = if (cursor.isNull(3)) 0L else cursor.getLong(3),
                        endMillis = if (cursor.isNull(4)) 0L else cursor.getLong(4),
                        allDay = cursor.getInt(5) != 0,
                        timeZone = cursor.getString(6).orEmpty(),
                        rrule = cursor.getString(7).orEmpty(),
                        location = cursor.getString(8).orEmpty(),
                        description = cursor.getString(9).orEmpty(),
                        organizer = cursor.getString(10).orEmpty(),
                    ),
                )
            }
        }
        return result
    }

    private data class DataRow(
        val mime: String,
        val data1: String?,
        val data2: String?,
        val data3: String?,
        val data4: String?,
        val data5: String?,
        val data6: String?,
        val data7: String?,
        val data8: String?,
        val data9: String?,
        val data10: String?,
    )
}

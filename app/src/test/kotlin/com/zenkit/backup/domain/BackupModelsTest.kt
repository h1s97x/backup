package com.zenkit.backup.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackupModelsTest {

    @Test
    fun dataTypeKeysMapExactAndUnknownKeysReturnNull() {
        assertEquals("contacts", DataType.CONTACTS.key)
        assertEquals("sms", DataType.SMS.key)
        assertEquals("callLogs", DataType.CALL_LOGS.key)
        assertEquals("calendar", DataType.CALENDAR.key)
        DataType.entries.forEach { assertEquals(it, DataType.fromKey(it.key)) }
        assertNull(DataType.fromKey("CONTACTS"))
        assertNull(DataType.fromKey("call_logs"))
        assertNull(DataType.fromKey(""))
        assertNull(DataType.fromKey("unknown"))
    }

    @Test
    fun themeModeFromNameFallsBackToSystemForNullUnknownAndWrongCase() {
        for (mode in ThemeMode.entries) {
            assertEquals(mode, ThemeMode.fromName(mode.name))
        }
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromName(null))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromName(""))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromName("dark"))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromName("AUTO"))
    }

    @Test
    fun backupPermissionsForEveryTypeMatchManifestDeclarations() {
        assertEquals(
            listOf("android.permission.READ_CONTACTS", "android.permission.WRITE_CONTACTS"),
            BackupPermissions.forType(DataType.CONTACTS),
        )
        assertEquals(listOf("android.permission.READ_SMS"), BackupPermissions.forType(DataType.SMS))
        assertEquals(listOf("android.permission.READ_CALL_LOG"), BackupPermissions.forType(DataType.CALL_LOGS))
        assertEquals(listOf("android.permission.READ_CALENDAR"), BackupPermissions.forType(DataType.CALENDAR))
    }

    @Test
    fun postalAddressBlankCheckIgnoresTypeAndWhitespaceOnlyFields() {
        assertTrue(PostalAddress().isBlank())
        assertTrue(PostalAddress(type = "HOME").isBlank())
        assertTrue(PostalAddress(poBox = " ", street = "\t", city = " ", country = "  ").isBlank())
        assertFalse(PostalAddress(poBox = "1").isBlank())
        assertFalse(PostalAddress(extended = "2").isBlank())
        assertFalse(PostalAddress(street = "长安街").isBlank())
        assertFalse(PostalAddress(city = "北京").isBlank())
        assertFalse(PostalAddress(region = "北京").isBlank())
        assertFalse(PostalAddress(postalCode = "100000").isBlank())
        assertFalse(PostalAddress(country = "中国").isBlank())
    }

    @Test
    fun payloadCountsAndCountsByTypeCoverEveryList() {
        val payload = BackupPayload(
            contacts = listOf(ContactRecord("甲"), ContactRecord("乙")),
            sms = listOf(SmsRecord("10086", 1L, 1, "hi")),
            callLogs = listOf(
                CallLogRecord("10086", 2L),
                CallLogRecord("10010", 3L),
                CallLogRecord("10000", 4L),
            ),
            calendarEvents = listOf(CalendarEventRecord(id = 1L, title = "会议")),
        )
        assertEquals(BackupCounts(contacts = 2, sms = 1, callLogs = 3, calendarEvents = 1), payload.counts())
        assertEquals(2, payload.count(DataType.CONTACTS))
        assertEquals(1, payload.count(DataType.SMS))
        assertEquals(3, payload.count(DataType.CALL_LOGS))
        assertEquals(1, payload.count(DataType.CALENDAR))
        assertEquals(BackupCounts(), BackupPayload().counts())
    }

    @Test
    fun backupSelectionSupportsAllTypesIncludingContactsAndHasAny() {
        val selection = BackupSelection(contacts = false, sms = true, callLogs = false, calendar = true)
        assertFalse(selection.isSelected(DataType.CONTACTS))
        assertTrue(selection.isSelected(DataType.SMS))
        assertFalse(selection.isSelected(DataType.CALL_LOGS))
        assertTrue(selection.isSelected(DataType.CALENDAR))
        assertTrue(selection.hasAny)

        assertEquals(selection, selection.with(DataType.CONTACTS, false))
        assertEquals(
            BackupSelection(contacts = false, sms = false, callLogs = false, calendar = true),
            selection.with(DataType.SMS, false),
        )
        assertEquals(
            BackupSelection(contacts = false, sms = true, callLogs = true, calendar = true),
            selection.with(DataType.CALL_LOGS, true),
        )
        assertEquals(
            BackupSelection(contacts = false, sms = true, callLogs = false, calendar = false),
            selection.with(DataType.CALENDAR, false),
        )
        val contactsOnly = BackupSelection(true, false, false, false)
        assertEquals(contactsOnly, selection.with(DataType.CONTACTS, true).with(DataType.SMS, false).with(DataType.CALENDAR, false))
        assertTrue(contactsOnly.isSelected(DataType.CONTACTS))
        assertEquals(contactsOnly, contactsOnly.with(DataType.CONTACTS, true))

        val none = BackupSelection(contacts = false, sms = false, callLogs = false, calendar = false)
        assertFalse(none.hasAny)
        assertEquals(none, none.with(DataType.SMS, false))
        assertTrue(none.with(DataType.CALENDAR, true).hasAny)
    }

    @Test
    fun backupCountsTotalAndGetCoverAllTypes() {
        val counts = BackupCounts(contacts = 4, sms = 3, callLogs = 2, calendarEvents = 1)
        assertEquals(10, counts.total)
        assertEquals(4, counts.get(DataType.CONTACTS))
        assertEquals(3, counts.get(DataType.SMS))
        assertEquals(2, counts.get(DataType.CALL_LOGS))
        assertEquals(1, counts.get(DataType.CALENDAR))
        assertEquals(0, BackupCounts().total)
    }

    @Test
    fun backupSettingsDefaultSelectionReflectsFlags() {
        assertEquals(BackupSelection(), BackupSettings().defaultSelection())
        val custom = BackupSettings(
            defaultContacts = false,
            defaultSms = false,
            defaultCallLogs = true,
            defaultCalendar = false,
        )
        assertEquals(
            BackupSelection(contacts = false, sms = false, callLogs = true, calendar = false),
            custom.defaultSelection(),
        )
        // 主题与动态取色不影响备份勾选项默认值
        assertEquals(
            BackupSelection(),
            BackupSettings(themeMode = ThemeMode.DARK, dynamicColor = true).defaultSelection(),
        )
    }

    @Test
    fun importPreviewCountsDeriveFromPayload() {
        val payload = BackupPayload(
            contacts = listOf(ContactRecord("甲")),
            sms = listOf(SmsRecord("10086", 1L, 1, "hi"), SmsRecord("10010", 2L, 2, "yo")),
        )
        val preview = ImportPreview(
            fileName = "Backup_demo.zenkitbak",
            createdAt = 1000L,
            sizeBytes = 2048L,
            manifest = BackupManifest(
                format = "zenkitbak",
                formatVersion = 1,
                app = "com.zenkit.backup",
                appVersion = "0.1.0",
                createdAt = 1000L,
                device = DeviceInfo(),
                counts = BackupCounts(contacts = 99),
                files = emptyList(),
                payloadSha256 = "0".repeat(64),
            ),
            payload = payload,
        )
        // 预览统计以实际解析载荷为准，而不是信任清单里的统计
        assertEquals(BackupCounts(contacts = 1, sms = 2), preview.counts)
    }

    @Test
    fun restoreAndBuildRequestDefaultsAreStable() {
        assertEquals(RestoreStrategy.SKIP_EXISTING, RestoreOptions().strategy)
        assertEquals(RestoreStrategy.OVERWRITE_EXISTING, RestoreOptions(RestoreStrategy.OVERWRITE_EXISTING).strategy)

        val summary = RestoreSummary(total = 3, succeeded = 2, failed = 1)
        assertEquals(emptyList(), summary.failures)
        assertEquals(0, summary.skipped)
        assertEquals(0, summary.updated)
        assertFalse(summary.cancelled)

        val request = BackupArchiveBuildRequest(
            payload = BackupPayload(),
            selection = BackupSelection(),
            appVersion = "0.1.0",
            createdAt = 1000L,
        )
        assertEquals(DeviceInfo(), request.device)
        assertEquals(DeviceInfo("", "", 0), DeviceInfo())
    }
}

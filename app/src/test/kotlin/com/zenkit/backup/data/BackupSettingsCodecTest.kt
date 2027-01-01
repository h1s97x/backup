package com.zenkit.backup.data

import com.zenkit.backup.domain.BackupSettings
import com.zenkit.backup.domain.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BackupSettingsCodecTest {

    private class FakeKeyValueStore : KeyValueStore {
        val map = mutableMapOf<String, String>()
        override fun getString(key: String): String? = map[key]
        override fun putString(key: String, value: String) {
            map[key] = value
        }
        override fun remove(key: String) {
            map.remove(key)
        }
    }

    @Test
    fun defaultsWhenNothingStored() {
        val settings = BackupSettingsCodec.decode(null)
        assertEquals(BackupSettings(), settings)
        assertEquals(ThemeMode.SYSTEM, settings.themeMode)
        assertEquals(true, settings.defaultContacts)
        assertEquals(true, settings.defaultSelection().contacts)
        assertEquals(true, settings.defaultSelection().sms)
        assertEquals(true, settings.defaultSelection().callLogs)
        assertEquals(true, settings.defaultSelection().calendar)
        assertEquals(false, settings.dynamicColor)
    }

    @Test
    fun dynamicColorPersistsAndLegacyPayloadDefaultsToOff() {
        val kv = FakeKeyValueStore()
        val store = PreferencesSettingsStore(kv)
        val custom = BackupSettings(themeMode = ThemeMode.LIGHT, dynamicColor = true)
        store.save(custom)
        val loaded = store.load()
        assertEquals(true, loaded.dynamicColor)
        assertEquals(custom, loaded)

        // 不含 dynamicColor 字段的旧版设置按关闭处理
        val legacy = BackupSettingsCodec.decode(
            """{"version":1,"theme":"DARK","defaultSms":false,"defaultCallLogs":true,"defaultCalendar":false}""",
        )
        assertEquals(ThemeMode.DARK, legacy.themeMode)
        assertEquals(true, legacy.defaultContacts)
        assertEquals(false, legacy.dynamicColor)
        assertEquals(false, legacy.defaultSms)
        assertEquals(false, BackupSettingsCodec.decode("""{"version":1,"dynamicColor":"yes"}""").dynamicColor)
    }

    @Test
    fun defaultMediaIsOffAndLegacySettingsStayOff() {
        assertFalse(BackupSettings().defaultMedia)
        assertFalse(BackupSettings().defaultSelection().media)
        // 0.0.4 及更早写入的设置没有 defaultMedia 字段，升级后默认不勾选照片 / 视频。
        val legacy = BackupSettingsCodec.decode("""{"version":1,"theme":"DARK","defaultCalendar":true}""")
        assertFalse(legacy.defaultMedia)
        assertFalse(legacy.defaultSelection().media)
        assertTrue(BackupSettingsCodec.encode(legacy).contains("\"version\":1"))

        val kv = FakeKeyValueStore()
        val store = PreferencesSettingsStore(kv)
        val custom = BackupSettings(defaultMedia = true)
        store.save(custom)
        assertTrue(store.load().defaultMedia)
        assertTrue(store.load().defaultSelection().media)
        assertTrue(BackupSettingsCodec.encode(custom).contains("\"defaultMedia\":true"))
        assertEquals(custom, BackupSettingsCodec.decode(BackupSettingsCodec.encode(custom)))

        kv.map[PreferencesSettingsStore.KEY] = """{"version":1,"theme":"LIGHT","defaultMedia":"yes"}"""
        assertFalse(store.load().defaultMedia)
    }

    @Test
    fun roundTripThroughPreferencesStore() {
        val kv = FakeKeyValueStore()
        val store = PreferencesSettingsStore(kv)
        val custom = BackupSettings(
            themeMode = ThemeMode.DARK,
            defaultContacts = false,
            defaultSms = false,
            defaultCallLogs = true,
            defaultCalendar = false,
        )
        store.save(custom)
        assertEquals(custom, store.load())
        assertEquals(custom, BackupSettingsCodec.decode(kv.map[PreferencesSettingsStore.KEY]))
    }

    @Test
    fun corruptOrUnknownVersionFallsBackToDefaults() {
        assertEquals(BackupSettings(), BackupSettingsCodec.decode("{broken"))
        assertEquals(BackupSettings(), BackupSettingsCodec.decode("""{"version":99,"theme":"DARK"}"""))
        val parsed = BackupSettingsCodec.decode("""{"version":1,"theme":"UNKNOWN"}""")
        assertEquals(ThemeMode.SYSTEM, parsed.themeMode)
    }

    @Test
    fun decodeDefaultsMissingFieldsAndCoercesBooleanAndVersionTypes() {
        assertEquals(BackupSettings(), BackupSettingsCodec.decode(""))
        assertEquals(BackupSettings(), BackupSettingsCodec.decode("   "))
        assertEquals(BackupSettings(), BackupSettingsCodec.decode("[]"))
        assertEquals(BackupSettings(), BackupSettingsCodec.decode("""{"version":1}"""))
        assertEquals(BackupSettings(), BackupSettingsCodec.decode("""{"version":0,"theme":"DARK"}"""))
        assertEquals(BackupSettings(), BackupSettingsCodec.decode("""{"theme":"DARK"}"""))

        val mixed = BackupSettingsCodec.decode(
            """{"version":1,"theme":123,"defaultContacts":false,"defaultSms":"false","defaultCallLogs":0,"defaultCalendar":"TRUE","dynamicColor":1}""",
        )
        assertEquals(ThemeMode.SYSTEM, mixed.themeMode)
        assertFalse(mixed.defaultContacts)
        assertFalse(mixed.defaultSms)
        assertFalse(mixed.defaultCallLogs)
        assertTrue(mixed.defaultCalendar)
        assertTrue(mixed.dynamicColor)

        val doubleVersion = BackupSettingsCodec.decode("""{"version":1.0,"theme":"LIGHT"}""")
        assertEquals(ThemeMode.LIGHT, doubleVersion.themeMode)
        val stringVersion = BackupSettingsCodec.decode("""{"version":"1","theme":"DARK"}""")
        assertEquals(ThemeMode.DARK, stringVersion.themeMode)

        val stringBools = BackupSettingsCodec.decode(
            """{"version":1,"defaultSms":"yes","defaultCallLogs":"True","defaultCalendar":""}""",
        )
        assertFalse(stringBools.defaultSms)
        assertTrue(stringBools.defaultCallLogs)
        assertFalse(stringBools.defaultCalendar)
    }

    @Test
    fun encodeRoundTripsEveryThemeAndFlagCombination() {
        for (mode in ThemeMode.entries) {
            val settings = BackupSettings(
                themeMode = mode,
                defaultContacts = mode != ThemeMode.DARK,
                defaultSms = mode != ThemeMode.SYSTEM,
                defaultCallLogs = mode == ThemeMode.DARK,
                defaultCalendar = mode != ThemeMode.LIGHT,
                dynamicColor = mode == ThemeMode.DARK,
            )
            val encoded = BackupSettingsCodec.encode(settings)
            assertTrue(encoded.contains("\"version\":1"), encoded)
            assertTrue(encoded.contains("\"theme\":\"${mode.name}\""), encoded)
            assertEquals(settings, BackupSettingsCodec.decode(encoded))
        }
    }

    @Test
    fun preferencesStoreOverwritesSameKeyAndFallsBackWhenClearedOrCorrupt() {
        val kv = FakeKeyValueStore()
        val store = PreferencesSettingsStore(kv)
        assertEquals("backup_settings_v1", PreferencesSettingsStore.KEY)
        assertEquals(BackupSettings(), store.load())

        val first = BackupSettings(themeMode = ThemeMode.LIGHT, defaultSms = false)
        store.save(first)
        assertEquals(1, kv.map.size)
        assertEquals(first, store.load())
        assertTrue(store.load().defaultCallLogs)

        val second = BackupSettings(themeMode = ThemeMode.DARK, dynamicColor = true)
        store.save(second)
        assertEquals(1, kv.map.size)
        assertEquals(second, store.load())

        kv.map[PreferencesSettingsStore.KEY] = "not-json"
        assertEquals(BackupSettings(), store.load())
        kv.remove(PreferencesSettingsStore.KEY)
        assertEquals(BackupSettings(), store.load())
    }
}

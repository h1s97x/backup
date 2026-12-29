package com.zenkit.backup.data

import com.zenkit.backup.domain.BackupSettings
import com.zenkit.backup.domain.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals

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
        assertEquals(false, legacy.dynamicColor)
        assertEquals(false, legacy.defaultSms)
        assertEquals(false, BackupSettingsCodec.decode("""{"version":1,"dynamicColor":"yes"}""").dynamicColor)
    }

    @Test
    fun roundTripThroughPreferencesStore() {
        val kv = FakeKeyValueStore()
        val store = PreferencesSettingsStore(kv)
        val custom = BackupSettings(
            themeMode = ThemeMode.DARK,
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
}

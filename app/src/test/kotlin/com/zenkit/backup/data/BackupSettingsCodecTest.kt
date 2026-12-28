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

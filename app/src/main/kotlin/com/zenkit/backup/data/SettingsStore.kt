package com.zenkit.backup.data

import com.zenkit.backup.domain.BackupSettings
import com.zenkit.backup.domain.MiniJson
import com.zenkit.backup.domain.SettingsStore
import com.zenkit.backup.domain.ThemeMode
import com.zenkit.backup.domain.bool
import com.zenkit.backup.domain.int
import com.zenkit.backup.domain.strOrNull

object BackupSettingsCodec {
    private const val VERSION = 1

    fun encode(settings: BackupSettings): String = MiniJson.stringify(
        linkedMapOf(
            "version" to VERSION,
            "theme" to settings.themeMode.name,
            "defaultContacts" to settings.defaultContacts,
            "defaultSms" to settings.defaultSms,
            "defaultCallLogs" to settings.defaultCallLogs,
            "defaultCalendar" to settings.defaultCalendar,
            "defaultMedia" to settings.defaultMedia,
            "dynamicColor" to settings.dynamicColor,
        ),
    )

    fun decode(raw: String?): BackupSettings {
        if (raw.isNullOrBlank()) return BackupSettings()
        val obj = MiniJson.parseObject(raw) ?: return BackupSettings()
        if (obj.int("version", 0) != VERSION) return BackupSettings()
        return BackupSettings(
            themeMode = ThemeMode.fromName(obj.strOrNull("theme")),
            // 旧版本设置 JSON 没有联系人默认项字段，缺省勾选联系人
            defaultContacts = obj.bool("defaultContacts", true),
            defaultSms = obj.bool("defaultSms", true),
            defaultCallLogs = obj.bool("defaultCallLogs", true),
            defaultCalendar = obj.bool("defaultCalendar", true),
            // 旧版本设置 JSON 没有该字段，缺省不勾选照片 / 视频（体积可能很大）
            defaultMedia = obj.bool("defaultMedia", false),
            // 旧版本设置 JSON 没有该字段，缺省关闭动态取色
            dynamicColor = obj.bool("dynamicColor", false),
        )
    }
}

class PreferencesSettingsStore(private val store: KeyValueStore) : SettingsStore {
    override fun load(): BackupSettings = BackupSettingsCodec.decode(store.getString(KEY))

    override fun save(settings: BackupSettings) {
        store.putString(KEY, BackupSettingsCodec.encode(settings))
    }

    companion object {
        const val KEY = "backup_settings_v1"
    }
}

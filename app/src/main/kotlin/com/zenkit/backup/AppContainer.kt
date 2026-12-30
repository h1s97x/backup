package com.zenkit.backup

import android.content.Context
import com.zenkit.backup.data.AndroidBackupFileStore
import com.zenkit.backup.data.AndroidBackupGateway
import com.zenkit.backup.data.AndroidContactRestorer
import com.zenkit.backup.data.AndroidDeviceDataSource
import com.zenkit.backup.data.AndroidPermissionChecker
import com.zenkit.backup.data.PreferencesSettingsStore
import com.zenkit.backup.data.SharedPreferencesStore
import com.zenkit.backup.domain.BackupGateway
import com.zenkit.backup.domain.SettingsStore
import java.io.File

/** 手动依赖注入容器，沿用 ZenKit 现有应用的轻量做法。 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val settingsStore: SettingsStore by lazy {
        PreferencesSettingsStore(
            SharedPreferencesStore(appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)),
        )
    }

    val gateway: BackupGateway by lazy {
        AndroidBackupGateway(
            appVersion = BuildConfig.VERSION_NAME,
            permissionChecker = AndroidPermissionChecker(appContext),
            source = AndroidDeviceDataSource(appContext),
            fileStore = AndroidBackupFileStore(appContext),
            contactRestorer = AndroidContactRestorer(appContext),
            spoolDir = File(appContext.cacheDir, "backup-spool"),
        )
    }

    private companion object {
        const val PREFS_NAME = "zenkit_backup_prefs"
    }
}

package com.zenkit.backup

import android.app.Application

class BackupApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}

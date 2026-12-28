package com.zenkit.backup

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.zenkit.backup.ui.BackupApp
import com.zenkit.backup.ui.BackupViewModel

class MainActivity : ComponentActivity() {
    private val container get() = (application as BackupApplication).container

    private val viewModel: BackupViewModel by viewModels {
        BackupViewModel.factory(container.gateway, container.settingsStore)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            BackupApp(viewModel = viewModel)
        }
    }
}

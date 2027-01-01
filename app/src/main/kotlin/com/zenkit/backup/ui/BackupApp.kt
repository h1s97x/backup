package com.zenkit.backup.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.zenkit.backup.domain.BackupPermissions
import com.zenkit.backup.domain.DataType
import com.zenkit.backup.domain.ExportResult
import com.zenkit.backup.ui.components.BackupGlyph
import com.zenkit.backup.ui.components.BackupMotion
import com.zenkit.backup.ui.components.HistoryGlyph
import com.zenkit.backup.ui.components.RestoreGlyph
import com.zenkit.backup.ui.components.SlidersGlyph
import com.zenkit.backup.ui.components.overlayEnter
import com.zenkit.backup.ui.components.overlayExit
import com.zenkit.backup.ui.components.tabSwitchTransition
import com.zenkit.backup.ui.screen.HistoryScreen
import com.zenkit.backup.ui.screen.HomeScreen
import com.zenkit.backup.ui.screen.ImportScreen
import com.zenkit.backup.ui.screen.PermissionsScreen
import com.zenkit.backup.ui.screen.SettingsScreen
import com.zenkit.backup.ui.theme.BackupDesign
import com.zenkit.backup.ui.theme.BackupTheme
import com.zenkit.backup.ui.theme.resolveDarkTheme
import kotlin.math.roundToInt

private enum class MainTab(val label: String) {
    HOME("备份"),
    IMPORT("导入"),
    HISTORY("历史"),
    SETTINGS("设置"),
}

/** 应用根 Composable：主题解析、底部导航、权限引导覆盖层与全局提示。 */
@Composable
fun BackupApp(viewModel: BackupViewModel) {
    val state by viewModel.state.collectAsState()
    val systemDark = isSystemInDarkTheme()
    val darkTheme = resolveDarkTheme(state.settings.themeMode, systemDark)
    BackupTheme(darkTheme = darkTheme, dynamicColor = state.settings.dynamicColor) {
        BackupContent(viewModel = viewModel, state = state, darkTheme = darkTheme)
    }
}

@Composable
private fun BackupContent(
    viewModel: BackupViewModel,
    state: BackupUiState,
    darkTheme: Boolean,
) {
    var tab by rememberSaveable { mutableStateOf(MainTab.HOME) }
    var showPermissions by rememberSaveable { mutableStateOf(false) }
    val palette = BackupDesign.palette
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // 状态栏 / 导航栏图标随浅色或深色主题切换。
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !darkTheme
            isAppearanceLightNavigationBars = !darkTheme
        }
    }

    // 从系统设置页返回时刷新授权状态。
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onResume()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { viewModel.refreshPermissions() }

    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            tab = MainTab.IMPORT
            showPermissions = false
            viewModel.inspectBackup(uri.toString())
        }
    }

    // 「另存到其他位置 / SD 卡」：由系统文件选择器决定目标位置与文件名。
    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri != null) {
            viewModel.saveExportCopy(uri.toString())
        }
    }

    val launchPermissions: (List<DataType>) -> Unit = { types ->
        // 一次把读取与写回所需权限都申请齐（照片 / 视频按系统版本区分）。
        val permissions = types
            .flatMap { BackupPermissions.forRestore(it, state.sdkInt) }
            .distinct()
            .toTypedArray()
        if (permissions.isNotEmpty()) {
            permissionsLauncher.launch(permissions)
        }
    }

    // 一次性提示 -> 底部 Snackbar。
    val message = state.message
    LaunchedEffect(message?.id) {
        if (message == null) return@LaunchedEffect
        viewModel.dismissMessage(message.id)
        snackbarHostState.showSnackbar(
            message = message.text,
            duration = SnackbarDuration.Short,
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(palette.backgroundTop, palette.backgroundBottom))),
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            snackbarHost = {
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                ) { data ->
                    Snackbar(
                        snackbarData = data,
                        shape = RoundedCornerShape(18.dp),
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                        actionColor = MaterialTheme.colorScheme.inversePrimary,
                    )
                }
            },
            bottomBar = {
                if (!showPermissions) {
                    BackupBottomBar(
                        current = tab,
                        onSelect = { selected -> tab = selected },
                    )
                }
            },
        ) { innerPadding ->
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                // 宽屏（横屏 / 折叠屏展开 / 平板）下限制主内容列宽度并居中，避免单列控件被拉伸过宽。
                val columnWidth = contentColumnWidthDp(maxWidth.value.roundToInt()).dp
                Box(
                    modifier = Modifier
                        .width(columnWidth)
                        .fillMaxHeight()
                        .align(Alignment.TopCenter),
                ) {
                    AnimatedContent(
                        targetState = showPermissions,
                        transitionSpec = {
                            if (targetState) {
                                overlayEnter() togetherWith fadeOut(BackupMotion.fadeOut)
                            } else {
                                fadeIn(BackupMotion.fadeIn) togetherWith overlayExit()
                            }
                        },
                        label = "rootScreen",
                    ) { permissionsVisible ->
                        if (permissionsVisible) {
                            PermissionsScreen(
                                state = state,
                                onRequestPermissions = launchPermissions,
                                onOpenSystemSettings = { openAppSettings(context) },
                                onRefresh = viewModel::refreshPermissions,
                                onBack = {
                                    viewModel.refreshPermissions()
                                    showPermissions = false
                                },
                            )
                        } else {
                            AnimatedContent(
                                targetState = tab,
                                transitionSpec = {
                                    tabSwitchTransition(forward = targetState.ordinal > initialState.ordinal)
                                },
                                label = "tabContent",
                            ) { current ->
                                when (current) {
                                    MainTab.HOME -> HomeScreen(
                                        state = state,
                                        onToggleType = viewModel::toggleType,
                                        onStartExport = { password ->
                                            if (!viewModel.startExport(password) && state.missingSelected.isNotEmpty()) {
                                                showPermissions = true
                                            }
                                        },
                                        onOpenPermissions = { showPermissions = true },
                                        onSaveCopy = {
                                            val name = (state.exportResult as? ExportResult.Success)?.info?.fileName
                                                ?: "Backup.zenkitbak"
                                            createDocumentLauncher.launch(name)
                                        },
                                        onCancelExport = viewModel::cancelExport,
                                        onDiscardPendingExport = viewModel::discardExportTask,
                                    )

                                    MainTab.IMPORT -> ImportScreen(
                                        state = state,
                                        onPickFile = { openDocumentLauncher.launch(arrayOf("*/*")) },
                                        onPickLocal = { id -> viewModel.inspectBackup(id) },
                                        onOpenPermissions = { showPermissions = true },
                                        onClear = viewModel::clearImport,
                                        onStrategyChange = viewModel::setRestoreStrategy,
                                        onCancelRestore = viewModel::cancelRestore,
                                        onSubmitPassword = viewModel::submitImportPassword,
                                        onPrepareRestore = {
                                            if (!viewModel.prepareRestore() && !state.contactsReady) {
                                                showPermissions = true
                                            }
                                        },
                                        onConfirmRestore = { viewModel.confirmRestorePlan() },
                                        onRetryFailed = { viewModel.retryFailedRestore() },
                                        onRollback = { viewModel.rollbackRestore() },
                                        onCancelRollback = viewModel::cancelRollback,
                                        onReverify = { viewModel.reverifyBackup() },
                                        onStartAdditionalRestore = {
                                            if (!viewModel.startAdditionalRestore() && state.additionalBlocked.isNotEmpty()) {
                                                showPermissions = true
                                            }
                                        },
                                        onCancelAdditionalRestore = viewModel::cancelAdditionalRestore,
                                    )

                                    MainTab.HISTORY -> HistoryScreen(
                                        state = state,
                                        onRefresh = viewModel::refreshHistory,
                                        onOpenBackup = { id ->
                                            viewModel.inspectBackup(id)
                                            tab = MainTab.IMPORT
                                        },
                                        onRenameBackup = viewModel::renameBackup,
                                        onVerifyBackup = viewModel::verifyHistoryBackup,
                                        onDeleteBackup = viewModel::deleteBackup,
                                        onStartBackup = { tab = MainTab.HOME },
                                    )

                                    MainTab.SETTINGS -> SettingsScreen(
                                        state = state,
                                        onThemeModeChange = viewModel::setThemeMode,
                                        onDynamicColorChange = viewModel::setDynamicColor,
                                        onDefaultExportChange = viewModel::setDefaultExport,
                                        onOpenPermissions = { showPermissions = true },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BackupBottomBar(
    current: MainTab,
    onSelect: (MainTab) -> Unit,
) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    // 悬浮胶囊底栏：与页面背景之间留出呼吸感，浅色带轻投影，深色靠 tonal 描边分层。
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = CONTENT_MAX_WIDTH_DP.dp)
                .fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = palette.card,
            contentColor = colors.onSurface,
            border = BorderStroke(1.dp, palette.cardBorder),
            shadowElevation = if (palette.isDark) 0.dp else 6.dp,
        ) {
            NavigationBar(
                modifier = Modifier.height(64.dp),
                containerColor = Color.Transparent,
                tonalElevation = 0.dp,
                windowInsets = WindowInsets(0, 0, 0, 0),
            ) {
                MainTab.entries.forEach { item ->
                    val selected = item == current
                    val iconScale by animateFloatAsState(
                        targetValue = if (selected) 1.08f else 1f,
                        animationSpec = spring(dampingRatio = 0.5f, stiffness = 520f),
                        label = "navIconScale",
                    )
                    NavigationBarItem(
                        selected = selected,
                        onClick = {
                            if (!selected) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(item)
                            }
                        },
                        icon = {
                            val tint = if (selected) colors.primary else palette.mutedText
                            Box(
                                modifier = Modifier.graphicsLayer {
                                    scaleX = iconScale
                                    scaleY = iconScale
                                },
                            ) {
                                when (item) {
                                    MainTab.HOME -> BackupGlyph(modifier = Modifier.size(24.dp), tint = tint)
                                    MainTab.IMPORT -> RestoreGlyph(modifier = Modifier.size(24.dp), tint = tint)
                                    MainTab.HISTORY -> HistoryGlyph(modifier = Modifier.size(24.dp), tint = tint)
                                    MainTab.SETTINGS -> SlidersGlyph(modifier = Modifier.size(24.dp), tint = tint)
                                }
                            }
                        },
                        label = {
                            Text(
                                text = item.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = colors.primary,
                            selectedTextColor = colors.primary,
                            indicatorColor = colors.primaryContainer,
                            unselectedIconColor = palette.mutedText,
                            unselectedTextColor = palette.mutedText,
                        ),
                    )
                }
            }
        }
    }
}

private fun openAppSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

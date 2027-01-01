package com.zenkit.backup.ui.screen

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zenkit.backup.domain.BackupCounts
import com.zenkit.backup.domain.BackupCrypto
import com.zenkit.backup.domain.BackupFiles
import com.zenkit.backup.domain.DataType
import com.zenkit.backup.domain.ExportResult
import com.zenkit.backup.domain.ExportStage
import com.zenkit.backup.ui.BackupUiState
import com.zenkit.backup.ui.components.BackupCard
import com.zenkit.backup.ui.components.BackupGlyph
import com.zenkit.backup.ui.components.BackupMotion
import com.zenkit.backup.ui.components.BadgeChip
import com.zenkit.backup.ui.components.CalendarGlyph
import com.zenkit.backup.ui.components.CallGlyph
import com.zenkit.backup.ui.components.CheckCircleGlyph
import com.zenkit.backup.ui.components.ChevronRightGlyph
import com.zenkit.backup.ui.components.ContactsGlyph
import com.zenkit.backup.ui.components.MediaGlyph
import com.zenkit.backup.ui.components.PrimaryButton
import com.zenkit.backup.ui.components.SecondaryButton
import com.zenkit.backup.ui.components.SectionLabel
import com.zenkit.backup.ui.components.ShieldGlyph
import com.zenkit.backup.ui.components.ShieldPlainGlyph
import com.zenkit.backup.ui.components.SmsGlyph
import com.zenkit.backup.ui.components.StatusCard
import com.zenkit.backup.ui.components.StatusTone
import com.zenkit.backup.ui.components.TaskStageList
import com.zenkit.backup.ui.components.VerificationList
import com.zenkit.backup.ui.components.WarningGlyph
import com.zenkit.backup.ui.components.shimmerSweep
import com.zenkit.backup.ui.components.staggeredAppear
import com.zenkit.backup.ui.components.tappable
import com.zenkit.backup.ui.detail
import com.zenkit.backup.ui.label
import com.zenkit.backup.ui.progressFraction
import com.zenkit.backup.ui.theme.BackupCardShape
import com.zenkit.backup.ui.theme.BackupDesign
import com.zenkit.backup.ui.theme.BackupPillShape
import com.zenkit.backup.ui.theme.BackupSmallShape

@Composable
fun DataTypeIcon(type: DataType, size: Dp, tint: Color) {
    when (type) {
        DataType.CONTACTS -> ContactsGlyph(modifier = Modifier.size(size), tint = tint)
        DataType.SMS -> SmsGlyph(modifier = Modifier.size(size), tint = tint)
        DataType.CALL_LOGS -> CallGlyph(modifier = Modifier.size(size), tint = tint)
        DataType.CALENDAR -> CalendarGlyph(modifier = Modifier.size(size), tint = tint)
        DataType.MEDIA -> MediaGlyph(modifier = Modifier.size(size), tint = tint)
    }
}

/** 备份页：安全头部插画 + 权限进度 + 数据勾选 + 一键备份 + 进度 / 结果卡片。 */
@Composable
fun HomeScreen(
    state: BackupUiState,
    onToggleType: (DataType, Boolean) -> Unit,
    onStartExport: (String?) -> Unit,
    onOpenPermissions: () -> Unit,
    onSaveCopy: () -> Unit,
    onCancelExport: () -> Unit = {},
    onDiscardPendingExport: () -> Unit = {},
) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    var encryptEnabled by rememberSaveable { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var passwordError by remember { mutableStateOf<String?>(null) }
    val startExportValidated = {
        if (!encryptEnabled) {
            passwordError = null
            onStartExport(null)
        } else {
            val error = BackupCrypto.validatePassword(password)
                ?: if (password != confirmPassword) "两次输入的密码不一致" else null
            if (error != null) {
                passwordError = error
            } else {
                passwordError = null
                onStartExport(password)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .staggeredAppear(index = 0, key = "homeHeader"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "本地备份",
                    fontSize = 32.sp,
                    lineHeight = 38.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.4).sp,
                    color = colors.onBackground,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "把本机数据打包成可校验的本地备份文件",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.mutedText,
                )
            }
            com.zenkit.backup.ui.components.CircleIconButton(
                contentDescription = "权限引导",
                onClick = onOpenPermissions,
            ) { tint ->
                ShieldGlyph(modifier = Modifier.size(22.dp), tint = tint)
            }
        }

        Spacer(Modifier.height(14.dp))
        HeroBanner(modifier = Modifier.staggeredAppear(index = 1, key = "homeHero"))

        Spacer(Modifier.height(12.dp))
        PermissionSummaryCard(
            state = state,
            onClick = onOpenPermissions,
            modifier = Modifier.staggeredAppear(index = 2, key = "homePermissions"),
        )

        Spacer(Modifier.height(4.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .staggeredAppear(index = 3, key = "homeData"),
        ) {
            SectionLabel("选择要备份的数据")
            BackupCard(contentPadding = 0.dp) {
                DataType.entries.forEachIndexed { index, type ->
                    DataTypeRow(
                        type = type,
                        checked = state.selection.isSelected(type),
                        granted = state.permissions[type] == true,
                        onToggle = { enabled -> onToggleType(type, enabled) },
                    )
                    if (index != DataType.entries.lastIndex) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .height(1.dp)
                                .background(palette.divider),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .staggeredAppear(index = 4, key = "homeEncrypt"),
        ) {
            SectionLabel("备份加密")
            BackupCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "密码加密备份",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "使用 AES-256-CTR + HMAC-SHA256 加密，密码经 PBKDF2 派生；请牢记密码，忘记后无法恢复。",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.mutedText,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = encryptEnabled,
                        onCheckedChange = { enabled ->
                            encryptEnabled = enabled
                            passwordError = null
                            if (!enabled) {
                                password = ""
                                confirmPassword = ""
                            }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = colors.onPrimary,
                            checkedTrackColor = colors.primary,
                            uncheckedThumbColor = palette.mutedText,
                            uncheckedTrackColor = palette.innerTile,
                            uncheckedBorderColor = palette.cardBorder,
                        ),
                    )
                }
                AnimatedVisibility(
                    visible = encryptEnabled,
                    enter = fadeIn() + slideInVertically { it / 6 },
                    exit = fadeOut(),
                ) {
                    Column {
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = password,
                            onValueChange = {
                                password = it
                                passwordError = null
                            },
                            label = { Text("备份密码") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            isError = passwordError != null,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = confirmPassword,
                            onValueChange = {
                                confirmPassword = it
                                passwordError = null
                            },
                            label = { Text("确认密码") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            isError = passwordError != null,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (passwordError != null) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = passwordError ?: "",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.error,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "密码仅用于本次导出，不会保存在应用内；导入该备份时需要输入同一密码。",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.mutedText,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .staggeredAppear(index = 5, key = "homeAction"),
        ) {
            val missing = state.missingSelected
            if (!state.hasSelection) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WarningGlyph(
                        modifier = Modifier.size(16.dp),
                        tint = palette.warningContent,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "请至少选择一项要备份的数据",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.warningContent,
                    )
                }
                Spacer(Modifier.height(8.dp))
            } else if (missing.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WarningGlyph(
                        modifier = Modifier.size(16.dp),
                        tint = palette.warningContent,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "还有 ${missing.size} 项数据未授权，开始备份时会引导你完成授权",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.warningContent,
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
            PrimaryButton(
                text = if (state.exporting) "正在备份…" else "开始备份",
                onClick = startExportValidated,
                enabled = !state.exporting && state.hasSelection,
                loading = state.exporting,
            )
        }

        val pendingExport = state.pendingExport
        if (pendingExport != null && !state.exporting) {
            Spacer(Modifier.height(14.dp))
            PendingExportCard(
                state = state,
                onResume = startExportValidated,
                onDiscard = onDiscardPendingExport,
                modifier = Modifier.staggeredAppear(index = 6, key = "homePendingExport"),
            )
        }

        AnimatedVisibility(
            visible = state.exporting,
            enter = fadeIn() + slideInVertically { it / 6 },
            exit = fadeOut(),
        ) {
            Column {
                Spacer(Modifier.height(14.dp))
                val task = state.exportTask
                if (task != null) {
                    BackupCard {
                        TaskStageList(task = task)
                        Spacer(Modifier.height(12.dp))
                        SecondaryButton(
                            text = if (state.exportCancelRequested) "正在取消…" else "取消备份",
                            onClick = onCancelExport,
                            enabled = !state.exportCancelRequested,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "取消后已完成的条目会保留在检查点里，下次备份时校验通过即直接复用。",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.mutedText,
                        )
                    }
                } else {
                    ExportProgressCard(stage = state.exportStage)
                }
            }
        }

        AnimatedVisibility(
            visible = state.exportResult != null && !state.exporting,
            enter = fadeIn() + slideInVertically { it / 6 },
            exit = fadeOut(),
        ) {
            Column {
                Spacer(Modifier.height(14.dp))
                AnimatedContent(targetState = state.exportResult, label = "exportResult") { result ->
                    when (result) {
                        is ExportResult.Success -> ExportSuccessCard(result, onSaveCopy)
                        is ExportResult.Failure -> StatusCard(
                            title = "备份失败",
                            description = result.message,
                            tone = StatusTone.ERROR,
                        )
                        is ExportResult.Cancelled -> StatusCard(
                            title = "备份已取消",
                            description = result.message,
                            tone = StatusTone.WARNING,
                        )
                        null -> Spacer(Modifier.height(1.dp))
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Text(
            text = "备份文件保存在「文档/Backup」（Android 9 及以下为应用专属文档目录），不会上传到任何服务器。",
            style = MaterialTheme.typography.bodySmall,
            color = palette.mutedText,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun HeroBanner(modifier: Modifier = Modifier) {
    val palette = BackupDesign.palette
    val transition = rememberInfiniteTransition(label = "heroPulse")
    val pulse = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "heroPulseValue",
    )
    // 最小高度 152dp、随文字行数自适应，避免小屏或字体放大时底部标签被裁切。
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 152.dp)
            .clip(BackupCardShape)
            .background(Brush.linearGradient(listOf(palette.heroStart, palette.heroEnd))),
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 20.dp, end = 128.dp, top = 18.dp, bottom = 18.dp),
        ) {
            Text(
                text = "本地离线备份",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = palette.onHero,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "联系人 · 短信 · 通话记录 · 日历事件 · 照片 / 视频\n打包为带清单与 SHA-256 校验的 .zenkitbak",
                style = MaterialTheme.typography.bodySmall,
                color = palette.onHeroMuted,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = "纯本地 · 无网络权限",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = palette.onHero,
                modifier = Modifier
                    .clip(BackupPillShape)
                    .background(Color.White.copy(alpha = 0.2f))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 16.dp)
                .size(112.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val maxRadius = size.minDimension / 2f
                for (i in 0..2) {
                    val phase = (pulse.value + i / 3f) % 1f
                    val radius = maxRadius * (0.45f + phase * 0.5f)
                    drawCircle(
                        color = Color.White.copy(alpha = (1f - phase) * 0.35f),
                        radius = radius,
                        center = center,
                        style = Stroke(width = 1.6.dp.toPx()),
                    )
                }
                drawCircle(
                    color = Color.White.copy(alpha = 0.18f),
                    radius = maxRadius * 0.42f,
                    center = center,
                )
            }
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(BackupPillShape)
                    .background(Color.White.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center,
            ) {
                ShieldGlyph(modifier = Modifier.size(28.dp), tint = palette.onHero)
            }
            ShieldPlainGlyph(
                modifier = Modifier.size(96.dp),
                tint = Color.White.copy(alpha = 0.14f),
                strokeScale = 1.2f,
            )
        }
    }
}

@Composable
private fun PermissionSummaryCard(
    state: BackupUiState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    val fraction by animateFloatAsState(
        targetValue = state.grantedCount / state.totalPermissions.toFloat(),
        animationSpec = tween(420),
        label = "permissionProgress",
    )
    val allGranted = state.grantedCount == state.totalPermissions
    val tileContainer by animateColorAsState(
        targetValue = if (allGranted) palette.successContainer else colors.primaryContainer,
        animationSpec = tween(260),
        label = "permissionTileContainer",
    )
    val tileContent by animateColorAsState(
        targetValue = if (allGranted) palette.successContent else colors.onPrimaryContainer,
        animationSpec = tween(260),
        label = "permissionTileContent",
    )
    val barColor by animateColorAsState(
        targetValue = if (allGranted) palette.success else colors.primary,
        animationSpec = tween(260),
        label = "permissionBarColor",
    )

    BackupCard(
        onClick = onClick,
        modifier = modifier,
        contentPadding = 14.dp,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(BackupSmallShape)
                    .background(tileContainer),
                contentAlignment = Alignment.Center,
            ) {
                ShieldGlyph(
                    modifier = Modifier.size(22.dp),
                    tint = tileContent,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "权限准备",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                    )
                    Spacer(Modifier.width(8.dp))
                    if (allGranted) {
                        BadgeChip("已就绪", palette.successContainer, palette.successContent)
                    } else {
                        BadgeChip("${state.grantedCount} / ${state.totalPermissions}", colors.primaryContainer, colors.onPrimaryContainer)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(BackupPillShape)
                        .background(palette.track),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction.coerceIn(0f, 1f))
                            .height(6.dp)
                            .clip(BackupPillShape)
                            .background(barColor)
                            .then(Modifier.shimmerSweep(tint = Color.White, maxAlpha = 0.35f)),
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            ChevronRightGlyph(modifier = Modifier.size(18.dp), tint = palette.mutedText)
        }
    }
}

@Composable
private fun DataTypeRow(
    type: DataType,
    checked: Boolean,
    granted: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tappable(
                onClick = { onToggle(!checked) },
                pressedScale = 0.985f,
                role = Role.Switch,
                toggle = ToggleableState(checked),
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(BackupSmallShape)
                .background(palette.innerTile),
            contentAlignment = Alignment.Center,
        ) {
            DataTypeIcon(type = type, size = 22.dp, tint = colors.primary)
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = type.label(),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                )
                Spacer(Modifier.width(6.dp))
                if (!granted && checked) {
                    BadgeChip("未授权", palette.warningContainer, palette.warningContent)
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = type.detail(),
                style = MaterialTheme.typography.bodySmall,
                color = palette.mutedText,
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onToggle,
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.onPrimary,
                checkedTrackColor = colors.primary,
                uncheckedThumbColor = palette.mutedText,
                uncheckedTrackColor = palette.innerTile,
                uncheckedBorderColor = palette.cardBorder,
            ),
        )
    }
}

@Composable
private fun ExportProgressCard(stage: ExportStage?) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    val target = stage?.progressFraction() ?: 0.06f
    val progress by animateFloatAsState(
        targetValue = target,
        animationSpec = tween(360),
        label = "exportStageProgress",
    )
    BackupCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BackupGlyph(modifier = Modifier.size(20.dp), tint = colors.primary)
            Spacer(Modifier.width(10.dp))
            Text(
                text = stage?.label() ?: "正在准备备份…",
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
            )
        }
        Spacer(Modifier.height(12.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(BackupPillShape)
                .background(palette.track),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress.coerceIn(0f, 1f))
                    .height(8.dp)
                    .clip(BackupPillShape)
                    .background(Brush.horizontalGradient(listOf(palette.heroStart, palette.heroEnd)))
                    .then(Modifier.shimmerSweep(tint = Color.White, maxAlpha = 0.4f)),
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "请保持应用在前台，数据只在设备本地读写。",
            style = MaterialTheme.typography.bodySmall,
            color = palette.mutedText,
        )
    }
}

@Composable
private fun PendingExportCard(
    state: BackupUiState,
    onResume: () -> Unit,
    onDiscard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    val checkpoint = state.pendingExport ?: return
    val done = DataType.entries.mapNotNull { type -> checkpoint.entry(type) }
    BackupCard(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "上次备份未完成",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
                modifier = Modifier.weight(1f),
            )
            BadgeChip("已完成 ${done.size} 类", palette.warningContainer, palette.warningContent)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = if (done.isEmpty()) {
                "还没有完成任何一类数据，继续备份会从头读取。"
            } else {
                done.joinToString(" · ") { entry -> "${entry.type.label()} ${entry.count} 条" }
            },
            style = MaterialTheme.typography.bodySmall,
            color = palette.mutedText,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (state.pendingExportMatchesSelection) {
                "继续备份时先校验已完成的条目，通过则直接复用，不再重新读取设备数据。"
            } else {
                "当前勾选项与上次不同：继续备份会放弃旧进度并重新读取全部数据。"
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (state.pendingExportMatchesSelection) palette.mutedText else palette.warningContent,
        )
        Spacer(Modifier.height(12.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PrimaryButton(
                text = "继续备份",
                onClick = onResume,
                enabled = state.hasSelection,
                modifier = Modifier.weight(1f),
            )
            SecondaryButton(
                text = "放弃续传",
                onClick = onDiscard,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ExportSuccessCard(result: ExportResult.Success, onSaveCopy: () -> Unit) {
    val info = result.info
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    BackupCard {
        val checkScale = remember { Animatable(0.4f) }
        LaunchedEffect(Unit) {
            checkScale.animateTo(1f, BackupMotion.settleSpring)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            CheckCircleGlyph(
                modifier = Modifier
                    .size(24.dp)
                    .graphicsLayer {
                        scaleX = checkScale.value
                        scaleY = checkScale.value
                    },
                tint = palette.success,
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = "备份完成",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = info.fileName,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
            color = colors.onSurface,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "保存位置：${info.location}",
            style = MaterialTheme.typography.bodySmall,
            color = palette.mutedText,
        )
        Spacer(Modifier.height(12.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(BackupSmallShape)
                .background(palette.fieldBackground)
                .padding(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val rows = buildList {
                    add("条目数量" to countSummary(info.counts))
                    add("文件大小" to BackupFiles.formatSize(info.sizeBytes))
                    if (info.encrypted) {
                        add("加密保护" to "已开启（AES-256-CTR + HMAC-SHA256）")
                    }
                    add("清单校验值" to BackupFiles.shortChecksum(info.checksum))
                    add("创建时间" to BackupFiles.formatDateTime(info.createdAt))
                }
                rows.forEachIndexed { index, (label, value) ->
                    ResultValueRow(
                        label = label,
                        value = value,
                        modifier = Modifier.staggeredAppear(
                            index = index,
                            key = "exportResultRow-$index",
                            stepMillis = 40L,
                        ),
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        val verification = info.verification
        if (verification.entries.isNotEmpty()) {
            VerificationList(verification = verification)
            Spacer(Modifier.height(12.dp))
        }
        SecondaryButton(
            text = "另存到其他位置 / SD 卡",
            onClick = onSaveCopy,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
fun ResultValueRow(label: String, value: String, modifier: Modifier = Modifier) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            modifier = Modifier.width(84.dp),
            style = MaterialTheme.typography.bodySmall,
            color = palette.mutedText,
        )
        Text(
            text = value,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = colors.onSurface,
        )
    }
}

fun countSummary(counts: BackupCounts): String = listOf(
    "联系人 ${counts.contacts}",
    "短信 ${counts.sms}",
    "通话记录 ${counts.callLogs}",
    "日历事件 ${counts.calendarEvents}",
    "照片 / 视频 ${counts.media}",
).joinToString(" · ")

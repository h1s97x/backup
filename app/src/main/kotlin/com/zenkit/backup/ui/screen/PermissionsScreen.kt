package com.zenkit.backup.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.zenkit.backup.domain.BackupPermissions
import com.zenkit.backup.domain.DataType
import com.zenkit.backup.ui.BackupUiState
import com.zenkit.backup.ui.components.BackGlyph
import com.zenkit.backup.ui.components.BackupCard
import com.zenkit.backup.ui.components.BadgeChip
import com.zenkit.backup.ui.components.CheckCircleGlyph
import com.zenkit.backup.ui.components.CheckGlyph
import com.zenkit.backup.ui.components.CircleIconButton
import com.zenkit.backup.ui.components.PrimaryButton
import com.zenkit.backup.ui.components.SecondaryButton
import com.zenkit.backup.ui.components.ShieldGlyph
import com.zenkit.backup.ui.components.StatusCard
import com.zenkit.backup.ui.components.StatusTone
import com.zenkit.backup.ui.components.contentSwitchTransition
import com.zenkit.backup.ui.components.shimmerSweep
import com.zenkit.backup.ui.components.staggeredAppear
import com.zenkit.backup.ui.label
import com.zenkit.backup.ui.permissionActionHint
import com.zenkit.backup.ui.permissionHint
import com.zenkit.backup.ui.restoreHint
import com.zenkit.backup.ui.theme.BackupDesign
import com.zenkit.backup.ui.theme.BackupPillShape
import com.zenkit.backup.ui.theme.BackupSmallShape

/** 权限引导页：按步骤解释并授权 5 类数据所需的运行时权限，全部完成可直接返回备份。 */
@Composable
fun PermissionsScreen(
    state: BackupUiState,
    onRequestPermissions: (List<DataType>) -> Unit,
    onOpenSystemSettings: () -> Unit,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    var attemptedNames by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val allGranted = state.grantedCount == state.totalPermissions
    val fraction by animateFloatAsState(
        targetValue = state.grantedCount / state.totalPermissions.toFloat(),
        animationSpec = tween(420),
        label = "guideProgress",
    )

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = Color.Transparent,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircleIconButton(
                    contentDescription = "返回",
                    onClick = onBack,
                ) { tint ->
                    BackGlyph(modifier = Modifier.size(22.dp), tint = tint)
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    text = "权限引导",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onBackground,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
            ) {
                BackupCard(
                    modifier = Modifier.staggeredAppear(index = 0, key = "permissionsSummary"),
                ) {
                    val barColor by animateColorAsState(
                        targetValue = if (allGranted) palette.success else colors.primary,
                        animationSpec = tween(260),
                        label = "guideBarColor",
                    )
                    Row(verticalAlignment = Alignment.Top) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(BackupSmallShape)
                                .background(colors.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            ShieldGlyph(modifier = Modifier.size(24.dp), tint = colors.onPrimaryContainer)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "按需授权，数据只在本机使用",
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.onSurface,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "本地备份不申请网络权限，备份文件只留在本机。下面 5 步对应的权限用于读取本机数据（联系人、日历、照片 / 视频在恢复时还需要写入），你可以只授权实际需要备份的类型；联系人始终需要授权。",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.mutedText,
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "已完成 ${state.grantedCount} / ${state.totalPermissions} 步",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        if (allGranted) {
                            BadgeChip("全部就绪", palette.successContainer, palette.successContent)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(BackupPillShape)
                            .background(palette.track),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                                .height(8.dp)
                                .clip(BackupPillShape)
                                .background(barColor)
                                .then(Modifier.shimmerSweep(tint = Color.White, maxAlpha = 0.35f)),
                        )
                    }
                }

                Spacer(Modifier.height(4.dp))
                Text(
                    text = "授权步骤",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.mutedText,
                    modifier = Modifier.padding(start = 4.dp, top = 10.dp, bottom = 4.dp),
                )

                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.animateContentSize(),
                ) {
                    DataType.entries.forEachIndexed { index, type ->
                        val granted = state.permissions[type] == true
                        val attempted = type.name in attemptedNames
                        PermissionStepCard(
                            step = index + 1,
                            type = type,
                            sdkInt = state.sdkInt,
                            granted = granted,
                            restoreGranted = state.restorePermissions[type] == true,
                            attempted = attempted,
                            modifier = Modifier.staggeredAppear(
                                index = index + 1,
                                key = "permissionStep-${type.key}",
                                stepMillis = 40L,
                            ),
                            onRequest = {
                                attemptedNames = (attemptedNames + type.name).distinct()
                                onRequestPermissions(listOf(type))
                            },
                            onOpenSystemSettings = onOpenSystemSettings,
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                AnimatedContent(
                    targetState = allGranted,
                    transitionSpec = { contentSwitchTransition() },
                    label = "permissionsFooter",
                ) { grantedAll ->
                    Column {
                        if (grantedAll) {
                            StatusCard(
                                title = "全部权限已就绪",
                                description = "现在可以返回备份页开始备份，或到导入页恢复联系人、日历事件与照片 / 视频。",
                                tone = StatusTone.SUCCESS,
                            )
                            Spacer(Modifier.height(12.dp))
                            PrimaryButton(text = "返回开始备份", onClick = onBack)
                        } else {
                            Text(
                                text = "如果之前拒绝过授权，系统可能不再弹出授权框，此时请点击「前往系统设置」，在应用权限中手动开启对应权限，再返回本页查看状态。",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.mutedText,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                            Spacer(Modifier.height(10.dp))
                            SecondaryButton(
                                text = "刷新授权状态",
                                onClick = onRefresh,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun PermissionStepCard(
    step: Int,
    type: DataType,
    sdkInt: Int,
    granted: Boolean,
    restoreGranted: Boolean,
    attempted: Boolean,
    onRequest: () -> Unit,
    onOpenSystemSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    val readPermissions = BackupPermissions.forType(type, sdkInt)
    val permissionNames = readPermissions
        .joinToString("、") { it.substringAfterLast('.') }
    val restoreExtraNames = (BackupPermissions.forRestore(type, sdkInt) - readPermissions.toSet())
        .joinToString("、") { it.substringAfterLast('.') }
    val badgeContainer by animateColorAsState(
        targetValue = if (granted) palette.successContainer else colors.primaryContainer,
        animationSpec = tween(260),
        label = "stepBadgeContainer",
    )

    BackupCard(modifier = modifier, contentPadding = 14.dp) {
        Row(verticalAlignment = Alignment.Top) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(BackupPillShape)
                    .background(badgeContainer),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    targetState = granted,
                    transitionSpec = { contentSwitchTransition() },
                    label = "stepBadge",
                ) { isGranted ->
                    if (isGranted) {
                        CheckGlyph(modifier = Modifier.size(16.dp), tint = palette.successContent)
                    } else {
                        Text(
                            text = step.toString(),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.onPrimaryContainer,
                        )
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "第 $step 步 · ${type.label()}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    BadgeChip(
                        text = if (granted) "已授权" else "未授权",
                        container = if (granted) palette.successContainer else palette.warningContainer,
                        content = if (granted) palette.successContent else palette.warningContent,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = type.permissionHint(sdkInt),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = type.permissionActionHint(),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedText,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = type.restoreHint(),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (type.restorable) palette.mutedText else palette.warningContent,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "系统权限：$permissionNames",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.mutedText,
                )
                if (restoreExtraNames.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "写回还需：$restoreExtraNames（${if (restoreGranted) "已授权" else "未授权"}）",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (restoreGranted) palette.successContent else palette.warningContent,
                    )
                }
                Spacer(Modifier.height(10.dp))
                if (granted) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CheckCircleGlyph(modifier = Modifier.size(16.dp), tint = palette.success)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "已完成授权，无需操作",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.successContent,
                        )
                    }
                } else {
                    PrimaryButton(
                        text = if (attempted) "再次授权${type.label()}" else "授权${type.label()}",
                        onClick = onRequest,
                    )
                    if (attempted) {
                        Spacer(Modifier.height(8.dp))
                        SecondaryButton(
                            text = "前往系统设置",
                            onClick = onOpenSystemSettings,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

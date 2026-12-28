package com.zenkit.backup.ui.screen

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zenkit.backup.domain.BackupCounts
import com.zenkit.backup.domain.BackupFiles
import com.zenkit.backup.domain.DataType
import com.zenkit.backup.domain.HistoryEntry
import com.zenkit.backup.domain.ImportPreview
import com.zenkit.backup.domain.RestoreSummary
import com.zenkit.backup.ui.BackupUiState
import com.zenkit.backup.ui.components.BackupCard
import com.zenkit.backup.ui.components.BadgeChip
import com.zenkit.backup.ui.components.ChevronRightGlyph
import com.zenkit.backup.ui.components.CheckCircleGlyph
import com.zenkit.backup.ui.components.CheckGlyph
import com.zenkit.backup.ui.components.FileGlyph
import com.zenkit.backup.ui.components.PrimaryButton
import com.zenkit.backup.ui.components.RestoreGlyph
import com.zenkit.backup.ui.components.SecondaryButton
import com.zenkit.backup.ui.components.SectionLabel
import com.zenkit.backup.ui.components.StatusCard
import com.zenkit.backup.ui.components.StatusTone
import com.zenkit.backup.ui.components.WarningGlyph
import com.zenkit.backup.ui.label
import com.zenkit.backup.ui.theme.BackupDesign
import com.zenkit.backup.ui.theme.BackupSmallShape

/** 导入页：选择备份文件 → 校验并预览条目数量 → 恢复联系人 → 成功 / 失败汇总。 */
@Composable
fun ImportScreen(
    state: BackupUiState,
    onPickFile: () -> Unit,
    onPickLocal: (String) -> Unit,
    onRestore: () -> Unit,
    onOpenPermissions: () -> Unit,
    onClear: () -> Unit,
) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(10.dp))
        Text(
            text = "导入恢复",
            fontSize = 32.sp,
            lineHeight = 38.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.4).sp,
            color = colors.onBackground,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = "选择备份文件，校验通过后把联系人恢复到本机",
            style = MaterialTheme.typography.bodyMedium,
            color = palette.mutedText,
        )

        Spacer(Modifier.height(14.dp))
        BackupCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(BackupSmallShape)
                        .background(colors.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    FileGlyph(modifier = Modifier.size(22.dp), tint = colors.onPrimaryContainer)
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "选择备份文件",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "支持 .zenkitbak 备份文件，也可以从下方本机备份中直接选择。",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedText,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            PrimaryButton(
                text = "从文件选择",
                onClick = onPickFile,
                enabled = !state.inspecting && !state.restoring,
            )
            if (state.importPreview != null || state.importError != null) {
                Spacer(Modifier.height(8.dp))
                SecondaryButton(
                    text = "清除当前选择",
                    onClick = onClear,
                    enabled = !state.inspecting && !state.restoring,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        val localBackups = state.history.take(3)
        if (localBackups.isNotEmpty()) {
            SectionLabel("本机备份（最近 ${localBackups.size} 个）")
            BackupCard(contentPadding = 0.dp) {
                localBackups.forEachIndexed { index, entry ->
                    LocalBackupRow(
                        entry = entry,
                        onClick = { onPickLocal(entry.id) },
                        enabled = !state.inspecting && !state.restoring,
                    )
                    if (index != localBackups.lastIndex) {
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

        AnimatedVisibility(
            visible = state.inspecting,
            enter = fadeIn() + slideInVertically { it / 6 },
            exit = fadeOut(),
        ) {
            Column {
                Spacer(Modifier.height(12.dp))
                BackupCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            color = colors.primary,
                            strokeWidth = 2.5.dp,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "正在校验备份文件…",
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.onSurface,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "正在核对清单、条目数量与 SHA-256 校验和",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.mutedText,
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = state.importError != null && !state.inspecting,
            enter = fadeIn() + slideInVertically { it / 6 },
            exit = fadeOut(),
        ) {
            Column {
                Spacer(Modifier.height(12.dp))
                state.importError?.let { error ->
                    StatusCard(
                        title = "无法读取备份",
                        description = error,
                        tone = StatusTone.ERROR,
                    )
                }
            }
        }

        AnimatedContent(targetState = state.importPreview, label = "importPreview") { preview ->
            if (preview == null) {
                Spacer(Modifier.height(1.dp))
            } else {
                Column {
                    Spacer(Modifier.height(12.dp))
                    PreviewCard(preview)
                    Spacer(Modifier.height(12.dp))
                    RestoreActionCard(
                        preview = preview,
                        contactsReady = state.contactsReady,
                        restoring = state.restoring,
                        onRestore = onRestore,
                        onOpenPermissions = onOpenPermissions,
                    )
                    AnimatedVisibility(
                        visible = state.restoreSummary != null && !state.restoring,
                        enter = fadeIn() + slideInVertically { it / 6 },
                        exit = fadeOut(),
                    ) {
                        Column {
                            Spacer(Modifier.height(12.dp))
                            state.restoreSummary?.let { summary ->
                                RestoreSummaryCard(summary = summary, onClear = onClear)
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun LocalBackupRow(
    entry: HistoryEntry,
    onClick: () -> Unit,
    enabled: Boolean,
) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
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
            FileGlyph(modifier = Modifier.size(20.dp), tint = colors.primary)
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.fileName,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
                maxLines = 1,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "${BackupFiles.formatDateTime(entry.createdAt)} · ${BackupFiles.formatSize(entry.sizeBytes)}" +
                    (entry.counts?.let { " · 共 ${it.total} 条" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = palette.mutedText,
            )
        }
        Spacer(Modifier.width(8.dp))
        ChevronRightGlyph(modifier = Modifier.size(16.dp), tint = palette.mutedText)
    }
}

@Composable
private fun PreviewCard(preview: ImportPreview) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    BackupCard {
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = preview.fileName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "创建时间 ${BackupFiles.formatDateTime(preview.createdAt)} · ${BackupFiles.formatSize(preview.sizeBytes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedText,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            BadgeChip(
                text = "SHA-256 校验通过",
                container = palette.successContainer,
                content = palette.successContent,
            )
            Spacer(Modifier.width(8.dp))
            CheckGlyph(modifier = Modifier.size(14.dp), tint = palette.success)
        }
        Spacer(Modifier.height(14.dp))
        CountGrid(counts = preview.counts)
        Spacer(Modifier.height(12.dp))
        StatusCard(
            title = "本次恢复范围",
            description = "仅恢复联系人。短信、通话记录与日历事件会保留在备份文件中，当前版本暂不写回系统。",
            tone = StatusTone.INFO,
        )
    }
}

@Composable
private fun CountGrid(counts: BackupCounts) {
    val rows = listOf(
        listOf(DataType.CONTACTS, DataType.SMS),
        listOf(DataType.CALL_LOGS, DataType.CALENDAR),
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        rows.forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                pair.forEach { type ->
                    CountTile(
                        type = type,
                        count = counts.get(type),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun CountTile(
    type: DataType,
    count: Int,
    modifier: Modifier = Modifier,
) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .clip(BackupSmallShape)
            .background(palette.fieldBackground)
            .padding(horizontal = 12.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DataTypeIcon(type = type, size = 16.dp, tint = colors.primary)
            Spacer(Modifier.width(6.dp))
            Text(
                text = type.label(),
                style = MaterialTheme.typography.bodySmall,
                color = palette.mutedText,
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = count.toString(),
                fontSize = 24.sp,
                lineHeight = 28.sp,
                fontWeight = FontWeight.Bold,
                color = colors.onSurface,
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = "条",
                style = MaterialTheme.typography.bodySmall,
                color = palette.mutedText,
                modifier = Modifier.padding(bottom = 3.dp),
            )
        }
    }
}

@Composable
private fun RestoreActionCard(
    preview: ImportPreview,
    contactsReady: Boolean,
    restoring: Boolean,
    onRestore: () -> Unit,
    onOpenPermissions: () -> Unit,
) {
    val contactCount = preview.counts.contacts
    BackupCard {
        when {
            contactCount == 0 -> {
                StatusCard(
                    title = "备份中没有联系人",
                    description = "该备份文件校验正常，但没有可恢复的联系人条目。",
                    tone = StatusTone.WARNING,
                )
            }
            !contactsReady -> {
                StatusCard(
                    title = "需要通讯录读写权限",
                    description = "恢复联系人前，请先在权限引导中完成通讯录授权。",
                    tone = StatusTone.WARNING,
                )
                Spacer(Modifier.height(12.dp))
                SecondaryButton(
                    text = "去授权",
                    onClick = onOpenPermissions,
                    enabled = !restoring,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            else -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RestoreGlyph(modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "恢复联系人到本机通讯录",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Spacer(Modifier.height(10.dp))
                PrimaryButton(
                    text = if (restoring) "正在恢复联系人…" else "恢复联系人（$contactCount 条）",
                    onClick = onRestore,
                    enabled = !restoring,
                    loading = restoring,
                )
            }
        }
    }
}

@Composable
private fun RestoreSummaryCard(
    summary: RestoreSummary,
    onClear: () -> Unit,
) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    val allSucceeded = summary.failed == 0
    BackupCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (allSucceeded) {
                CheckCircleGlyph(modifier = Modifier.size(24.dp), tint = palette.success)
            } else {
                WarningGlyph(modifier = Modifier.size(24.dp), tint = palette.warningContent)
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = if (allSucceeded) "恢复完成" else "恢复部分完成",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SummaryStatTile(
                label = "成功",
                value = summary.succeeded,
                valueColor = palette.success,
                modifier = Modifier.weight(1f),
            )
            SummaryStatTile(
                label = "失败",
                value = summary.failed,
                valueColor = if (summary.failed == 0) palette.mutedText else colors.error,
                modifier = Modifier.weight(1f),
            )
        }
        if (summary.failures.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(BackupSmallShape)
                    .background(palette.dangerContainer)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "失败明细",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.dangerContent,
                )
                summary.failures.forEach { failure ->
                    Text(
                        text = "· $failure",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.dangerContent,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = if (allSucceeded) {
                "共 ${summary.total} 条联系人，已写入系统通讯录。短信、通话记录与日历事件本次未写回。"
            } else {
                "共 ${summary.total} 条联系人，成功 ${summary.succeeded} 条、失败 ${summary.failed} 条。可检查存储空间后重试。"
            },
            style = MaterialTheme.typography.bodySmall,
            color = palette.mutedText,
        )
        Spacer(Modifier.height(12.dp))
        SecondaryButton(
            text = "选择其他备份",
            onClick = onClear,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun SummaryStatTile(
    label: String,
    value: Int,
    valueColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    val palette = BackupDesign.palette
    Column(
        modifier = modifier
            .clip(BackupSmallShape)
            .background(palette.fieldBackground)
            .padding(horizontal = 12.dp, vertical = 12.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = palette.mutedText,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "$value 条",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = valueColor,
        )
    }
}

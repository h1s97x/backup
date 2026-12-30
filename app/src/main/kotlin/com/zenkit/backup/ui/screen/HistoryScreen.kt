package com.zenkit.backup.ui.screen

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zenkit.backup.domain.BackupCounts
import com.zenkit.backup.domain.BackupFiles
import com.zenkit.backup.domain.HistoryEntry
import com.zenkit.backup.ui.BackupUiState
import com.zenkit.backup.ui.HistoryVerification
import com.zenkit.backup.ui.HistoryVerificationStatus
import com.zenkit.backup.ui.components.BackupCard
import com.zenkit.backup.ui.components.BackupGlyph
import com.zenkit.backup.ui.components.BadgeChip
import com.zenkit.backup.ui.components.ChevronRightGlyph
import com.zenkit.backup.ui.components.CircleIconButton
import com.zenkit.backup.ui.components.FileGlyph
import com.zenkit.backup.ui.components.PrimaryButton
import com.zenkit.backup.ui.components.RefreshGlyph
import com.zenkit.backup.ui.components.SectionLabel
import com.zenkit.backup.ui.components.ShimmerBox
import com.zenkit.backup.ui.components.contentSwitchTransition
import com.zenkit.backup.ui.components.staggeredAppear
import com.zenkit.backup.ui.components.tappable
import com.zenkit.backup.ui.theme.BackupDesign
import com.zenkit.backup.ui.theme.BackupPillShape
import com.zenkit.backup.ui.theme.BackupSmallShape

/** 备份历史：列出 Documents/Backup（并兼容旧版 ZenKitBackup 目录）里的备份文件（名称、时间、大小、条目数）。 */
@Composable
fun HistoryScreen(
    state: BackupUiState,
    onRefresh: () -> Unit,
    onOpenBackup: (String) -> Unit,
    onVerifyBackup: (HistoryEntry) -> Unit,
    onRenameBackup: (HistoryEntry, String) -> Unit,
    onDeleteBackup: (HistoryEntry) -> Unit,
    onStartBackup: () -> Unit,
) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    var renameTarget by remember { mutableStateOf<HistoryEntry?>(null) }
    var deleteTarget by remember { mutableStateOf<HistoryEntry?>(null) }
    val spin by rememberInfiniteTransition(label = "refreshSpin").animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900),
            repeatMode = RepeatMode.Restart,
        ),
        label = "refreshSpinAngle",
    )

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
                .staggeredAppear(index = 0, key = "historyHeader"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "备份历史",
                    fontSize = 32.sp,
                    lineHeight = 38.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.4).sp,
                    color = colors.onBackground,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "保存在「文档/Backup」中的备份文件",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.mutedText,
                )
            }
            CircleIconButton(
                contentDescription = "刷新备份历史",
                onClick = onRefresh,
            ) { tint ->
                RefreshGlyph(
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer { rotationZ = if (state.historyLoading) spin else 0f },
                    tint = tint,
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        AnimatedContent(
            targetState = Triple(state.historyLoading, state.history.isEmpty(), state.history.size),
            transitionSpec = { contentSwitchTransition() },
            label = "historyContent",
        ) { (loading, empty, _) ->
            when {
                empty && loading -> HistoryLoadingCard()

                empty -> EmptyHistoryCard(onStartBackup = onStartBackup)

                else -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionLabel("共 ${state.history.size} 个备份 · 按时间倒序")
                    state.history.forEachIndexed { index, entry ->
                        HistoryCard(
                            entry = entry,
                            onClick = { onOpenBackup(entry.id) },
                            verifying = state.verifyingBackupId == entry.id,
                            verification = state.historyVerifications[entry.id],
                            onVerify = { onVerifyBackup(entry) },
                            onRename = { renameTarget = entry },
                            onDelete = { deleteTarget = entry },
                            modifier = Modifier.staggeredAppear(
                                index = index,
                                key = entry.id,
                                stepMillis = 30L,
                            ),
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "点击任一备份可进入导入页，重新校验并恢复联系人；也可以直接校验完整性、重命名或删除备份文件。",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedText,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(24.dp))
    }

    renameTarget?.let { target ->
        RenameBackupDialog(
            entry = target,
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                renameTarget = null
                onRenameBackup(target, newName)
            },
        )
    }
    deleteTarget?.let { target ->
        DeleteBackupDialog(
            entry = target,
            onDismiss = { deleteTarget = null },
            onConfirm = {
                deleteTarget = null
                onDeleteBackup(target)
            },
        )
    }
}

/** 重命名确认对话框：先确认新文件名，再真正修改备份文件名（不改动备份内容）。 */
@Composable
private fun RenameBackupDialog(
    entry: HistoryEntry,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val palette = BackupDesign.palette
    var input by remember(entry.id) { mutableStateOf(entry.fileName) }
    val normalized = BackupFiles.normalizeBackupFileName(input)
    val valid = normalized != null && normalized != entry.fileName
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.card,
        title = {
            Text(
                text = "重命名备份",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column {
                Text(
                    text = "原文件名：${entry.fileName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedText,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("新文件名") },
                    supportingText = {
                        Text(
                            text = when {
                                normalized == null -> "请输入有效的文件名"
                                normalized == entry.fileName -> "文件名未变化"
                                else -> "确认后保存为：$normalized"
                            },
                        )
                    },
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "确认后才会修改文件名，仅改名称，不会改动备份内容。",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedText,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { normalized?.let(onConfirm) },
                enabled = valid,
            ) {
                Text("确认重命名")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

/** 删除确认对话框：删除后无法恢复，提醒只删除本机备份文件。 */
@Composable
private fun DeleteBackupDialog(
    entry: HistoryEntry,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val palette = BackupDesign.palette
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.card,
        title = {
            Text(
                text = "删除这个备份？",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Text(
                text = "将删除「${entry.fileName}」。仅删除本机备份文件，不会影响手机里的联系人、短信等原始数据；删除后无法恢复。",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.mutedText,
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("删除", color = palette.dangerContent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

/** 读取历史时的骨架占位：保留状态文字，并用三行流光占位预演列表结构。 */
@Composable
private fun HistoryLoadingCard() {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    BackupCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                color = colors.primary,
                strokeWidth = 2.5.dp,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = "正在读取备份历史…",
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
            )
        }
        repeat(3) { index ->
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                ShimmerBox(
                    modifier = Modifier.size(42.dp),
                    shape = BackupSmallShape,
                )
                Spacer(Modifier.width(12.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ShimmerBox(
                        modifier = Modifier
                            .fillMaxWidth(if (index % 2 == 0) 0.72f else 0.58f)
                            .height(14.dp),
                    )
                    ShimmerBox(
                        modifier = Modifier
                            .fillMaxWidth(0.4f)
                            .height(11.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyHistoryCard(onStartBackup: () -> Unit) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    val drift by rememberInfiniteTransition(label = "emptyFloat").animateFloat(
        initialValue = -3f,
        targetValue = 3f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "emptyFloatOffset",
    )
    BackupCard(contentPadding = 20.dp) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(150.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.size(150.dp)) {
                val center = Offset(size.width / 2f, size.height / 2f)
                drawCircle(color = palette.glow.copy(alpha = 0.16f), radius = size.minDimension * 0.46f, center = center)
                drawCircle(
                    color = palette.glow.copy(alpha = 0.22f),
                    radius = size.minDimension * 0.34f,
                    center = center,
                    style = Stroke(width = 1.5.dp.toPx()),
                )
                val dotY = center.y + drift.dp.toPx()
                drawCircle(color = colors.primary.copy(alpha = 0.75f), radius = 5.dp.toPx(), center = Offset(center.x - 30.dp.toPx(), dotY - 22.dp.toPx()))
                drawCircle(color = colors.primary.copy(alpha = 0.45f), radius = 3.5.dp.toPx(), center = Offset(center.x + 32.dp.toPx(), dotY + 6.dp.toPx()))
            }
            Box(
                modifier = Modifier
                    .size(68.dp)
                    .clip(BackupSmallShape)
                    .background(colors.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                BackupGlyph(modifier = Modifier.size(32.dp), tint = colors.onPrimaryContainer)
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "还没有备份文件",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = colors.onSurface,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "完成一次备份后，文件名称、时间、大小与条目数会显示在这里。",
            style = MaterialTheme.typography.bodySmall,
            color = palette.mutedText,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Spacer(Modifier.height(16.dp))
        PrimaryButton(text = "开始备份", onClick = onStartBackup)
    }
}

@Composable
private fun HistoryCard(
    entry: HistoryEntry,
    onClick: () -> Unit,
    verifying: Boolean,
    verification: HistoryVerification?,
    onVerify: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    BackupCard(
        onClick = onClick,
        modifier = modifier,
        contentPadding = 14.dp,
    ) {
        Row(verticalAlignment = Alignment.Top) {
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
                    text = entry.fileName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = BackupFiles.formatDateTime(entry.createdAt),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedText,
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    InfoPill(BackupFiles.formatSize(entry.sizeBytes))
                    val counts = entry.counts
                    if (counts != null) {
                        InfoPill("共 ${counts.total} 条")
                    } else {
                        BadgeChip("清单不可读", palette.warningContainer, palette.warningContent)
                    }
                }
                val counts = entry.counts
                if (counts != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = breakdown(counts),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                val checksum = entry.checksum
                if (!checksum.isNullOrBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "清单校验值 ${BackupFiles.shortChecksum(checksum)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.mutedText,
                    )
                }
                if (verification != null) {
                    Spacer(Modifier.height(8.dp))
                    VerificationResultRow(verification = verification)
                }
            }
            Spacer(Modifier.width(6.dp))
            ChevronRightGlyph(
                modifier = Modifier
                    .padding(top = 12.dp)
                    .size(16.dp),
                tint = palette.mutedText,
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HistoryActionChip(
                text = if (verifying) "校验中…" else "校验",
                contentColor = colors.primary,
                containerColor = colors.primaryContainer,
                enabled = !verifying,
                onClick = onVerify,
            )
            HistoryActionChip(
                text = "重命名",
                contentColor = colors.onSurfaceVariant,
                containerColor = palette.chipBackground,
                onClick = onRename,
            )
            HistoryActionChip(
                text = "删除",
                contentColor = palette.dangerContent,
                containerColor = palette.dangerContainer,
                onClick = onDelete,
            )
        }
    }
}

/** 历史备份一键校验的结果行：状态徽标 + 说明（通过条目数 / 失败原因 / 加密提示）。 */
@Composable
private fun VerificationResultRow(verification: HistoryVerification) {
    val palette = BackupDesign.palette
    val (container, content) = when (verification.status) {
        HistoryVerificationStatus.PASSED -> palette.successContainer to palette.successContent
        HistoryVerificationStatus.FAILED -> palette.dangerContainer to palette.dangerContent
        HistoryVerificationStatus.LOCKED -> palette.warningContainer to palette.warningContent
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        BadgeChip(text = verification.label, container = container, content = content)
        Text(
            text = verification.detail,
            style = MaterialTheme.typography.bodySmall,
            color = palette.mutedText,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}

@Composable
private fun HistoryActionChip(
    text: String,
    contentColor: Color,
    containerColor: Color,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Medium,
        color = if (enabled) contentColor else contentColor.copy(alpha = 0.55f),
        modifier = Modifier
            .tappable(
                onClick = onClick,
                shape = BackupPillShape,
                backgroundColor = containerColor,
                enabled = enabled,
                pressedScale = 0.94f,
            )
            .padding(horizontal = 14.dp, vertical = 7.dp),
    )
}

@Composable
private fun InfoPill(text: String) {
    val palette = BackupDesign.palette
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Medium,
        color = palette.mutedText,
        modifier = Modifier
            .clip(BackupPillShape)
            .background(palette.chipBackground)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

private fun breakdown(counts: BackupCounts): String =
    "联系人 ${counts.contacts} · 短信 ${counts.sms} · 通话记录 ${counts.callLogs} · 日历事件 ${counts.calendarEvents}"

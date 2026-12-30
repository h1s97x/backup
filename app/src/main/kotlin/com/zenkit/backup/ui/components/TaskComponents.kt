package com.zenkit.backup.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.zenkit.backup.domain.BackupFiles
import com.zenkit.backup.domain.BackupTask
import com.zenkit.backup.domain.BackupVerification
import com.zenkit.backup.domain.TaskStage
import com.zenkit.backup.domain.TaskStageStatus
import com.zenkit.backup.domain.TaskStatus
import com.zenkit.backup.ui.label
import com.zenkit.backup.ui.theme.BackupDesign
import com.zenkit.backup.ui.theme.BackupPillShape
import com.zenkit.backup.ui.theme.BackupSmallShape

/** 任务整体状态的中文说明。 */
fun taskStatusLabel(status: TaskStatus): String = when (status) {
    TaskStatus.PENDING -> "待开始"
    TaskStatus.RUNNING -> "进行中"
    TaskStatus.PAUSED -> "已暂停"
    TaskStatus.COMPLETED -> "已完成"
    TaskStatus.FAILED -> "失败"
    TaskStatus.CANCELLED -> "已取消"
}

/** 任务阶段状态的中文说明。 */
fun stageStatusLabel(status: TaskStageStatus): String = when (status) {
    TaskStageStatus.PENDING -> "待处理"
    TaskStageStatus.RUNNING -> "进行中"
    TaskStageStatus.DONE -> "已完成"
    TaskStageStatus.REUSED -> "已复用"
    TaskStageStatus.FAILED -> "失败"
    TaskStageStatus.CANCELLED -> "已取消"
}

/** 任务卡片内容：整体状态、阶段进度与逐阶段明细（由调用方包在 BackupCard 里）。 */
@Composable
fun TaskStageList(task: BackupTask, modifier: Modifier = Modifier) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    val statusContainer: Color
    val statusContent: Color
    when (task.status) {
        TaskStatus.COMPLETED -> {
            statusContainer = palette.successContainer
            statusContent = palette.successContent
        }
        TaskStatus.FAILED -> {
            statusContainer = palette.dangerContainer
            statusContent = palette.dangerContent
        }
        TaskStatus.CANCELLED, TaskStatus.PAUSED -> {
            statusContainer = palette.warningContainer
            statusContent = palette.warningContent
        }
        TaskStatus.RUNNING, TaskStatus.PENDING -> {
            statusContainer = colors.primaryContainer
            statusContent = colors.onPrimaryContainer
        }
    }
    Column(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = task.title.ifBlank { "任务" },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
                modifier = Modifier.weight(1f),
            )
            BadgeChip(taskStatusLabel(task.status), statusContainer, statusContent)
        }
        Spacer(Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(BackupPillShape)
                .background(palette.track),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(task.fraction.coerceIn(0f, 1f))
                    .height(6.dp)
                    .clip(BackupPillShape)
                    .background(colors.primary),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = buildString {
                append("已完成 ${task.finishedStages} / ${task.totalStages} 个阶段")
                if (task.reusedStages > 0) append("，其中 ${task.reusedStages} 个校验后直接复用")
            },
            style = MaterialTheme.typography.bodySmall,
            color = palette.mutedText,
        )
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            task.stages.forEach { stage ->
                TaskStageRow(stage = stage)
            }
        }
        if (task.message.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = task.message,
                style = MaterialTheme.typography.bodySmall,
                color = palette.mutedText,
            )
        }
    }
}

/** 单个阶段：名称、状态徽标与已完成条数 / 大小。 */
@Composable
fun TaskStageRow(stage: TaskStage, modifier: Modifier = Modifier) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    val container: Color
    val content: Color
    when (stage.status) {
        TaskStageStatus.DONE, TaskStageStatus.REUSED -> {
            container = palette.successContainer
            content = palette.successContent
        }
        TaskStageStatus.FAILED -> {
            container = palette.dangerContainer
            content = palette.dangerContent
        }
        TaskStageStatus.CANCELLED -> {
            container = palette.warningContainer
            content = palette.warningContent
        }
        TaskStageStatus.RUNNING -> {
            container = colors.primaryContainer
            content = colors.onPrimaryContainer
        }
        TaskStageStatus.PENDING -> {
            container = palette.innerTile
            content = palette.mutedText
        }
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(BackupSmallShape)
            .background(palette.fieldBackground)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stage.label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = colors.onSurface,
            )
            val detail = stage.detail.ifBlank {
                if (stage.count > 0 || stage.bytes > 0L) {
                    "${stage.count} 条 · ${BackupFiles.formatSize(stage.bytes)}"
                } else {
                    ""
                }
            }
            if (detail.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedText,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        BadgeChip(stageStatusLabel(stage.status), container, content)
    }
}

/** 校验信息：条目清单、大小与校验和（备份完成后生成，恢复前可核对）。 */
@Composable
fun VerificationList(verification: BackupVerification, modifier: Modifier = Modifier) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    Column(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "校验信息",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (verification.verified) {
                BadgeChip("已校验", palette.successContainer, palette.successContent)
            } else {
                BadgeChip("未校验", palette.warningContainer, palette.warningContent)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "${verification.fileName} · ${BackupFiles.formatSize(verification.sizeBytes)}",
            style = MaterialTheme.typography.bodySmall,
            color = palette.mutedText,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = "整体校验值：${BackupFiles.shortChecksum(verification.payloadSha256)}",
            style = MaterialTheme.typography.bodySmall,
            color = palette.mutedText,
        )
        if (verification.message.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = verification.message,
                style = MaterialTheme.typography.bodySmall,
                color = palette.mutedText,
            )
        }
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            verification.entries.forEach { entry ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(BackupSmallShape)
                        .background(palette.fieldBackground)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = entry.type.label(),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = colors.onSurface,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "${entry.count} 条 · ${BackupFiles.formatSize(entry.bytes)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.mutedText,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = BackupFiles.shortChecksum(entry.sha256),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.mutedText,
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "共 ${verification.totalCount} 条 · ${BackupFiles.formatSize(verification.totalBytes)}",
            style = MaterialTheme.typography.bodySmall,
            color = palette.mutedText,
        )
    }
}

/** 二次确认对话框：删除 / 覆盖类操作必须经过确认后才执行。 */
@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissText: String = "取消",
    danger: Boolean = false,
) {
    val palette = BackupDesign.palette
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.card,
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.mutedText,
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = confirmText,
                    color = if (danger) palette.dangerContent else MaterialTheme.colorScheme.primary,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = dismissText)
            }
        },
    )
}

/** 小圆点（阶段状态指示、列表前的项目符号）。 */
@Composable
fun StatusDot(color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(8.dp)
            .clip(BackupPillShape)
            .background(color),
    )
}

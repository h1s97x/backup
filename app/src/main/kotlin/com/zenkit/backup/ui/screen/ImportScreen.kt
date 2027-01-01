package com.zenkit.backup.ui.screen

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zenkit.backup.domain.AdditionalRestoreResult
import com.zenkit.backup.domain.BackupCounts
import com.zenkit.backup.domain.BackupFiles
import com.zenkit.backup.domain.ContactRecord
import com.zenkit.backup.domain.DataType
import com.zenkit.backup.domain.HistoryEntry
import com.zenkit.backup.domain.ImportPreview
import com.zenkit.backup.domain.RestoreAction
import com.zenkit.backup.domain.RestorePlan
import com.zenkit.backup.domain.RestorePlanItem
import com.zenkit.backup.domain.RestoreStrategy
import com.zenkit.backup.domain.RestoreSummary
import com.zenkit.backup.domain.RollbackSummary
import com.zenkit.backup.ui.BackupUiState
import com.zenkit.backup.ui.additionalChannelLine
import com.zenkit.backup.ui.components.AnimatedCount
import com.zenkit.backup.ui.components.BackupCard
import com.zenkit.backup.ui.components.BadgeChip
import com.zenkit.backup.ui.components.CheckCircleGlyph
import com.zenkit.backup.ui.components.CheckGlyph
import com.zenkit.backup.ui.components.ChevronRightGlyph
import com.zenkit.backup.ui.components.ConfirmDialog
import com.zenkit.backup.ui.components.FileGlyph
import com.zenkit.backup.ui.components.PrimaryButton
import com.zenkit.backup.ui.components.RestoreGlyph
import com.zenkit.backup.ui.components.SecondaryButton
import com.zenkit.backup.ui.components.SectionLabel
import com.zenkit.backup.ui.components.SegmentedControl
import com.zenkit.backup.ui.components.ShimmerBox
import com.zenkit.backup.ui.components.StatusCard
import com.zenkit.backup.ui.components.StatusDot
import com.zenkit.backup.ui.components.StatusTone
import com.zenkit.backup.ui.components.TaskStageList
import com.zenkit.backup.ui.components.VerificationList
import com.zenkit.backup.ui.components.WarningGlyph
import com.zenkit.backup.ui.components.contentSwitchTransition
import com.zenkit.backup.ui.components.staggeredAppear
import com.zenkit.backup.ui.components.tappable
import com.zenkit.backup.ui.label
import com.zenkit.backup.ui.permissionHint
import com.zenkit.backup.ui.restoreHint
import com.zenkit.backup.ui.restoreScopeDescription
import com.zenkit.backup.ui.theme.BackupDesign
import com.zenkit.backup.ui.theme.BackupPillShape
import com.zenkit.backup.ui.theme.BackupSmallShape

/** 导入页：选择备份文件 → 校验并预览条目数量 → 预演 → 确认恢复 → 汇总 / 重试 / 回滚，另有日历 / 照片视频写回通道。 */
@Composable
fun ImportScreen(
    state: BackupUiState,
    onPickFile: () -> Unit,
    onPickLocal: (String) -> Unit,
    onOpenPermissions: () -> Unit,
    onClear: () -> Unit,
    onStrategyChange: (RestoreStrategy) -> Unit,
    onCancelRestore: () -> Unit,
    onSubmitPassword: (String) -> Unit,
    onPrepareRestore: () -> Unit = {},
    onConfirmRestore: () -> Unit = {},
    onRetryFailed: () -> Unit = {},
    onRollback: () -> Unit = {},
    onCancelRollback: () -> Unit = {},
    onReverify: () -> Unit = {},
    onStartAdditionalRestore: () -> Unit = {},
    onCancelAdditionalRestore: () -> Unit = {},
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
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .staggeredAppear(index = 0, key = "importHeader"),
        ) {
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
                text = "选择备份文件，校验通过后把联系人、日历事件与照片 / 视频写回本机",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.mutedText,
            )
        }

        Spacer(Modifier.height(14.dp))
        BackupCard(
            modifier = Modifier.staggeredAppear(index = 1, key = "importPick"),
        ) {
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
                enabled = !state.inspecting && !state.restoreInProgress,
            )
            if (state.importPreview != null || state.importError != null) {
                Spacer(Modifier.height(8.dp))
                SecondaryButton(
                    text = "清除当前选择",
                    onClick = onClear,
                    enabled = !state.inspecting && !state.restoreInProgress,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        val localBackups = state.history.take(3)
        if (localBackups.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .staggeredAppear(index = 2, key = "importLocal"),
            ) {
                SectionLabel("本机备份（最近 ${localBackups.size} 个）")
                BackupCard(contentPadding = 0.dp) {
                    localBackups.forEachIndexed { index, entry ->
                        LocalBackupRow(
                            entry = entry,
                            onClick = { onPickLocal(entry.id) },
                            enabled = !state.inspecting && !state.restoreInProgress,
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
        }

        AnimatedVisibility(
            visible = state.inspecting,
            enter = fadeIn(tween(220)) + slideInVertically(tween(260)) { it / 6 },
            exit = fadeOut(tween(150)),
        ) {
            Column {
                Spacer(Modifier.height(12.dp))
                InspectingCard()
            }
        }

        AnimatedVisibility(
            visible = state.importNeedsPassword && !state.inspecting,
            enter = fadeIn(tween(220)) + slideInVertically(tween(260)) { it / 6 },
            exit = fadeOut(tween(150)),
        ) {
            Column {
                Spacer(Modifier.height(12.dp))
                ImportPasswordCard(
                    error = state.importPasswordError,
                    onUnlock = onSubmitPassword,
                )
            }
        }

        AnimatedVisibility(
            visible = state.importError != null && !state.inspecting,
            enter = fadeIn(tween(220)) + slideInVertically(tween(260)) { it / 6 },
            exit = fadeOut(tween(150)),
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

        AnimatedContent(
            targetState = state.importPreview,
            transitionSpec = { contentSwitchTransition() },
            label = "importPreview",
        ) { preview ->
            if (preview == null) {
                Spacer(Modifier.height(1.dp))
            } else {
                Column {
                    Spacer(Modifier.height(12.dp))
                    PreviewCard(preview = preview, state = state)
                    Spacer(Modifier.height(12.dp))
                    val verification = state.importVerification
                    if (verification != null) {
                        BackupCard {
                            VerificationList(verification = verification)
                            Spacer(Modifier.height(12.dp))
                            SecondaryButton(
                                text = "恢复前重新校验",
                                onClick = onReverify,
                                enabled = !state.inspecting && !state.restoreInProgress,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                    RestoreActionCard(
                        preview = preview,
                        state = state,
                        onStrategyChange = onStrategyChange,
                        onPrepare = onPrepareRestore,
                        onConfirm = onConfirmRestore,
                        onOpenPermissions = onOpenPermissions,
                        onCancelRestore = onCancelRestore,
                    )
                    val task = state.restoreTask
                    if (state.restoring && task != null) {
                        Spacer(Modifier.height(12.dp))
                        BackupCard {
                            TaskStageList(task = task)
                        }
                    }
                    AnimatedVisibility(
                        visible = state.restoreSummary != null && !state.restoring,
                        enter = fadeIn(tween(220)) + slideInVertically(tween(260)) { it / 6 },
                        exit = fadeOut(tween(150)),
                    ) {
                        Column {
                            Spacer(Modifier.height(12.dp))
                            state.restoreSummary?.let { summary ->
                                RestoreSummaryCard(summary = summary, onClear = onClear)
                            }
                        }
                    }
                    RestoreFollowUpCard(
                        state = state,
                        onRetryFailed = onRetryFailed,
                        onRollback = onRollback,
                        onCancelRollback = onCancelRollback,
                    )
                    AdditionalRestoreCard(
                        state = state,
                        onStart = onStartAdditionalRestore,
                        onCancel = onCancelAdditionalRestore,
                        onOpenPermissions = onOpenPermissions,
                    )
                }
            }
        }

        val pendingRestore = state.pendingRestore
        if (pendingRestore != null && state.importPreview == null && !state.restoreInProgress) {
            Spacer(Modifier.height(12.dp))
            PendingRestoreCard(
                state = state,
                onRollback = onRollback,
            )
        }

        Spacer(Modifier.height(24.dp))
    }
}

/** 加密备份的密码解锁卡片：输入密码后重新校验并预览内容。 */
@Composable
private fun ImportPasswordCard(
    error: String?,
    onUnlock: (String) -> Unit,
) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    var password by remember { mutableStateOf("") }
    BackupCard {
        Text(
            text = "该备份已加密",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = colors.onSurface,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "请输入导出时设置的备份密码，校验通过后会显示备份内容预览；忘记密码将无法恢复该备份。",
            style = MaterialTheme.typography.bodySmall,
            color = palette.mutedText,
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("备份密码") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            isError = error != null,
            modifier = Modifier.fillMaxWidth(),
        )
        if (error != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = error,
                style = MaterialTheme.typography.bodySmall,
                color = colors.error,
            )
        }
        Spacer(Modifier.height(12.dp))
        PrimaryButton(
            text = "解锁备份",
            onClick = { onUnlock(password) },
        )
    }
}

/** 校验中的骨架占位：保留说明文字，其余用流光骨架块占位，避免加载时页面跳动。 */
@Composable
private fun InspectingCard() {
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
        Spacer(Modifier.height(16.dp))
        ShimmerBox(
            modifier = Modifier
                .fillMaxWidth(0.62f)
                .height(16.dp),
        )
        Spacer(Modifier.height(8.dp))
        ShimmerBox(
            modifier = Modifier
                .fillMaxWidth(0.44f)
                .height(12.dp),
        )
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ShimmerBox(modifier = Modifier.weight(1f).height(70.dp))
            ShimmerBox(modifier = Modifier.weight(1f).height(70.dp))
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ShimmerBox(modifier = Modifier.weight(1f).height(70.dp))
            ShimmerBox(modifier = Modifier.weight(1f).height(70.dp))
        }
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
            .tappable(
                onClick = onClick,
                enabled = enabled,
                pressedScale = 0.985f,
                role = Role.Button,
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
private fun PreviewCard(preview: ImportPreview, state: BackupUiState) {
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
                text = if (preview.encrypted) "已解密 · SHA-256 校验通过" else "SHA-256 校验通过",
                container = palette.successContainer,
                content = palette.successContent,
            )
            Spacer(Modifier.width(8.dp))
            CheckGlyph(modifier = Modifier.size(14.dp), tint = palette.success)
        }
        Spacer(Modifier.height(14.dp))
        CountGrid(counts = preview.counts)
        if (preview.payload.contacts.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            ContactDetailList(preview.payload.contacts)
        }
        Spacer(Modifier.height(12.dp))
        StatusCard(
            title = "本次恢复范围",
            description = restoreScopeDescription(preview.counts, state.additionalBlocked),
            tone = StatusTone.INFO,
        )
    }
}

/** 恢复前展示备份内的联系人明细，最多列出前 5 条，其余以提示说明会在恢复时一并处理。 */
@Composable
private fun ContactDetailList(contacts: List<ContactRecord>) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    val visible = contacts.take(5)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(BackupSmallShape)
            .background(palette.fieldBackground)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "联系人明细（共 ${contacts.size} 条）",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = palette.mutedText,
        )
        visible.forEach { contact ->
            Column {
                Text(
                    text = contactLabel(contact),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                )
                val detail = contactDetailLine(contact)
                if (detail.isNotEmpty()) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedText,
                        maxLines = 1,
                    )
                }
            }
        }
        if (contacts.size > visible.size) {
            Text(
                text = "…其余 ${contacts.size - visible.size} 条会在恢复时一并处理",
                style = MaterialTheme.typography.bodySmall,
                color = palette.mutedText,
            )
        }
    }
}

private fun contactLabel(contact: ContactRecord): String =
    contact.displayName.trim().ifEmpty {
        listOf(contact.familyName, contact.givenName)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
    }.ifEmpty { "未命名联系人" }

private fun contactDetailLine(contact: ContactRecord): String {
    val parts = mutableListOf<String>()
    val phones = contact.phones.filter { it.value.isNotBlank() }
    phones.firstOrNull()?.let { first ->
        parts.add(if (phones.size > 1) "${first.value} 等 ${phones.size} 个号码" else first.value)
    }
    contact.emails.firstOrNull { it.value.isNotBlank() }?.value?.let { parts.add(it) }
    if (contact.organization.isNotBlank()) parts.add(contact.organization)
    return parts.joinToString(" · ")
}

@Composable
private fun CountGrid(counts: BackupCounts) {
    val rows = DataType.entries.chunked(2)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        rows.forEachIndexed { rowIndex, pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                pair.forEachIndexed { columnIndex, type ->
                    CountTile(
                        type = type,
                        count = counts.get(type),
                        modifier = Modifier
                            .weight(1f)
                            .staggeredAppear(
                                index = rowIndex * 2 + columnIndex,
                                key = "countTile-${type.key}",
                            ),
                    )
                }
                // 奇数个类型时补一个等宽占位，保持两列网格对齐。
                if (pair.size == 1) {
                    Spacer(Modifier.weight(1f))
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
            AnimatedCount(
                value = count,
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontSize = 24.sp,
                    lineHeight = 28.sp,
                    fontWeight = FontWeight.Bold,
                ),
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
    state: BackupUiState,
    onStrategyChange: (RestoreStrategy) -> Unit,
    onPrepare: () -> Unit,
    onConfirm: () -> Unit,
    onOpenPermissions: () -> Unit,
    onCancelRestore: () -> Unit,
) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    val contactCount = preview.counts.contacts
    val restoring = state.restoring
    val strategy = state.restoreStrategy
    val plan = state.restorePlan
    val progress = state.restoreProgress
    var showConfirm by remember { mutableStateOf(false) }
    BackupCard {
        when {
            contactCount == 0 -> {
                StatusCard(
                    title = "备份中没有联系人",
                    description = "该备份文件校验正常，但没有可恢复的联系人条目。",
                    tone = StatusTone.WARNING,
                )
            }
            !state.contactsReady -> {
                StatusCard(
                    title = "需要通讯录读写权限",
                    description = "恢复联系人前，请先在权限引导中完成通讯录授权。",
                    tone = StatusTone.WARNING,
                )
                Spacer(Modifier.height(12.dp))
                SecondaryButton(
                    text = "去授权",
                    onClick = onOpenPermissions,
                    enabled = !state.restoreInProgress,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            else -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RestoreGlyph(modifier = Modifier.size(20.dp), tint = colors.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "恢复联系人到本机通讯录",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                    )
                }
                Spacer(Modifier.height(10.dp))
                SegmentedControl(
                    options = listOf("跳过已存在", "覆盖已存在"),
                    selectedIndex = if (strategy == RestoreStrategy.OVERWRITE_EXISTING) 1 else 0,
                    onSelect = { index ->
                        if (!restoring) {
                            onStrategyChange(
                                if (index == 0) RestoreStrategy.SKIP_EXISTING else RestoreStrategy.OVERWRITE_EXISTING,
                            )
                        }
                    },
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (strategy == RestoreStrategy.OVERWRITE_EXISTING) {
                        "本机已存在的联系人（同号码，或同名且缺号码）会用备份中的姓名、号码、邮箱、单位、地址与备注覆盖更新，本机其它字段（如头像）保留；备份内重复条目仍会跳过。"
                    } else {
                        "本机已存在的联系人（同号码，或同名且缺号码）会自动跳过，不会产生重复。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedText,
                )
                Spacer(Modifier.height(10.dp))
                if (restoring) {
                    ShimmerBox(
                        modifier = Modifier
                            .fillMaxWidth(progress?.fraction?.takeIf { it > 0.02f } ?: 1f)
                            .height(6.dp),
                        shape = BackupPillShape,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = progress?.let { "正在恢复联系人：${it.done.coerceAtMost(it.total)} / ${it.total}" }
                                ?: "正在恢复联系人…",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.mutedText,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(10.dp))
                        SecondaryButton(
                            text = if (state.restoreCancelRequested) "正在取消…" else "取消恢复",
                            onClick = onCancelRestore,
                            enabled = !state.restoreCancelRequested,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "已完成的条目会记录在恢复日志里：中断后重新选择同一备份继续，会跳过已完成的条目。",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedText,
                    )
                } else {
                    PrimaryButton(
                        text = when {
                            state.restorePlanLoading -> "正在预演…"
                            plan == null -> "预演恢复（$contactCount 条）"
                            else -> "重新预演"
                        },
                        onClick = onPrepare,
                        enabled = !state.restorePlanLoading && !state.restoreInProgress,
                        loading = state.restorePlanLoading,
                    )
                    Spacer(Modifier.height(8.dp))
                    if (plan == null) {
                        Text(
                            text = "恢复前先预演：列出将新增 / 覆盖 / 冲突的条目与受影响应用，确认后才写入本机。",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.mutedText,
                        )
                    } else {
                        RestorePlanBlock(plan = plan)
                        Spacer(Modifier.height(12.dp))
                        if (plan.available) {
                            PrimaryButton(
                                text = if (plan.writeCount > 0) {
                                    "确认恢复（写入 ${plan.writeCount} 条）"
                                } else {
                                    "确认恢复（不写入任何数据）"
                                },
                                onClick = {
                                    if (plan.requiresOverwriteConfirm || plan.conflicts.isNotEmpty()) {
                                        showConfirm = true
                                    } else {
                                        onConfirm()
                                    }
                                },
                                enabled = !state.restoreInProgress,
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "执行前会自动生成回滚日志；恢复失败或不满意时可回滚到操作前。",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.mutedText,
                            )
                        } else {
                            StatusCard(
                                title = "无法预演恢复结果",
                                description = plan.unavailableReason.ifBlank { "当前环境读不到本机联系人，已阻止恢复。" },
                                tone = StatusTone.WARNING,
                            )
                        }
                    }
                }
            }
        }
    }
    if (showConfirm && plan != null) {
        ConfirmDialog(
            title = "确认执行恢复？",
            text = buildString {
                if (plan.requiresOverwriteConfirm) {
                    append("将覆盖更新 ${plan.toUpdate.size} 个已存在的联系人（合并备份中的姓名、号码、邮箱、单位、地址与备注，本机其它字段保留）。")
                }
                if (plan.conflicts.isNotEmpty()) {
                    if (isNotEmpty()) append("\n")
                    append("有 ${plan.conflicts.size} 项无法安全处理，会被跳过并记入失败明细。")
                }
                append("\n执行前会生成回滚日志，可随时回滚到操作前。")
            },
            confirmText = if (plan.requiresOverwriteConfirm) "确认覆盖" else "确认恢复",
            danger = plan.requiresOverwriteConfirm,
            onConfirm = {
                showConfirm = false
                onConfirm()
            },
            onDismiss = { showConfirm = false },
        )
    }
}

/** 恢复预演明细：新增 / 覆盖 / 跳过 / 冲突数量、受影响应用与账户，以及会写入或需确认的条目。 */
@Composable
private fun RestorePlanBlock(plan: RestorePlan) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    val interesting = plan.items.filter { it.action != RestoreAction.SKIP }.take(8)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(BackupSmallShape)
            .background(palette.fieldBackground)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "预演结果",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = palette.mutedText,
                modifier = Modifier.weight(1f),
            )
            BadgeChip("只读预演", colors.primaryContainer, colors.onPrimaryContainer)
        }
        Text(
            text = plan.describe(),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = colors.onSurface,
        )
        if (plan.affectedApps.isNotEmpty()) {
            Text(
                text = "受影响应用：${plan.affectedApps.joinToString("、")}",
                style = MaterialTheme.typography.bodySmall,
                color = palette.mutedText,
            )
        }
        if (plan.affectedAccounts.isNotEmpty()) {
            Text(
                text = "受影响账户：${plan.affectedAccounts.joinToString("、")}",
                style = MaterialTheme.typography.bodySmall,
                color = palette.mutedText,
            )
        }
        interesting.forEach { item ->
            PlanItemRow(item = item)
        }
        val hidden = plan.items.count { it.action != RestoreAction.SKIP } - interesting.size
        if (hidden > 0) {
            Text(
                text = "…另有 $hidden 项会按同样规则处理",
                style = MaterialTheme.typography.bodySmall,
                color = palette.mutedText,
            )
        }
        if (plan.toSkip.isNotEmpty()) {
            Text(
                text = "${plan.toSkip.size} 项将被跳过（已存在、无需修改或备份内重复）",
                style = MaterialTheme.typography.bodySmall,
                color = palette.mutedText,
            )
        }
    }
}

@Composable
private fun PlanItemRow(item: RestorePlanItem) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    val label: String
    val container: Color
    val content: Color
    val dot: Color
    when (item.action) {
        RestoreAction.ADD -> {
            label = "新增"
            container = palette.successContainer
            content = palette.successContent
            dot = palette.success
        }
        RestoreAction.UPDATE -> {
            label = "覆盖"
            container = colors.primaryContainer
            content = colors.onPrimaryContainer
            dot = colors.primary
        }
        RestoreAction.SKIP -> {
            label = "跳过"
            container = palette.innerTile
            content = palette.mutedText
            dot = palette.mutedText
        }
        RestoreAction.CONFLICT -> {
            label = "冲突"
            container = palette.dangerContainer
            content = palette.dangerContent
            dot = colors.error
        }
    }
    Row(verticalAlignment = Alignment.Top) {
        StatusDot(
            color = dot,
            modifier = Modifier.padding(top = 6.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
            )
            if (item.reason.isNotBlank()) {
                Text(
                    text = item.reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedText,
                )
            }
            if (item.changedFields.isNotEmpty()) {
                Text(
                    text = "将更新：${item.changedFields.joinToString("、")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedText,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        BadgeChip(label, container, content)
    }
}

/** 恢复后的后续操作：单独重试失败项、回滚本次恢复（删除类操作需二次确认）。 */
@Composable
private fun RestoreFollowUpCard(
    state: BackupUiState,
    onRetryFailed: () -> Unit,
    onRollback: () -> Unit,
    onCancelRollback: () -> Unit,
) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    var showRollbackConfirm by remember { mutableStateOf(false) }
    val retryable = state.retryableCount
    val rollbackAvailable = state.rollbackAvailable
    val rollbackSummary = state.rollbackSummary
    if (retryable <= 0 && !rollbackAvailable && !state.rollingBack && rollbackSummary == null) return
    Column {
        Spacer(Modifier.height(12.dp))
        BackupCard {
            Text(
                text = "后续操作",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
            )
            if (retryable > 0) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "有 $retryable 条失败项可单独重试，已完成的条目不会重复处理。",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedText,
                )
                Spacer(Modifier.height(10.dp))
                PrimaryButton(
                    text = "重试失败项（$retryable 条）",
                    onClick = onRetryFailed,
                    enabled = !state.restoreInProgress && !state.restorePlanLoading,
                )
            }
            if (rollbackAvailable) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "回滚会删除本次恢复新增的联系人、还原被改写的字段，把通讯录恢复到操作前。",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedText,
                )
                Spacer(Modifier.height(10.dp))
                SecondaryButton(
                    text = "回滚本次恢复",
                    onClick = { showRollbackConfirm = true },
                    enabled = !state.restoreInProgress,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (state.rollingBack) {
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = colors.primary,
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "正在回滚…",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedText,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(10.dp))
                    SecondaryButton(
                        text = if (state.rollbackCancelRequested) "正在取消…" else "取消回滚",
                        onClick = onCancelRollback,
                        enabled = !state.rollbackCancelRequested,
                    )
                }
            }
            if (rollbackSummary != null) {
                Spacer(Modifier.height(12.dp))
                RollbackResultBlock(summary = rollbackSummary)
            }
        }
    }
    if (showRollbackConfirm) {
        ConfirmDialog(
            title = "确认回滚本次恢复？",
            text = "将删除本次恢复新增的联系人与数据行，并把被改写的字段还原到恢复前的值。" +
                "回滚按相反顺序执行，中途失败时剩余部分可再次回滚。该操作不可撤销。",
            confirmText = "确认回滚",
            danger = true,
            onConfirm = {
                showRollbackConfirm = false
                onRollback()
            },
            onDismiss = { showRollbackConfirm = false },
        )
    }
}

@Composable
private fun RollbackResultBlock(summary: RollbackSummary) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(BackupSmallShape)
            .background(if (summary.failed > 0) palette.warningContainer else palette.fieldBackground)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = when {
                !summary.supported -> "当前环境不支持回滚"
                summary.total == 0 && summary.failed == 0 -> "没有可回滚的内容"
                summary.failed > 0 -> "回滚部分完成"
                else -> "已回滚到操作前"
            },
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (summary.failed > 0) palette.warningContent else palette.mutedText,
        )
        if (summary.supported && summary.total > 0) {
            Text(
                text = "删除新增联系人 ${summary.removedContacts} 条 · 还原 ${summary.revertedRows} 行 · " +
                    "删除新增数据行 ${summary.removedRows} 行",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurface,
            )
        }
        if (summary.message.isNotBlank()) {
            Text(
                text = summary.message,
                style = MaterialTheme.typography.bodySmall,
                color = palette.mutedText,
            )
        }
        summary.failures.forEach { failure ->
            Text(
                text = "· $failure",
                style = MaterialTheme.typography.bodySmall,
                color = palette.dangerContent,
            )
        }
    }
}

/** 联系人之外的写回通道：日历事件与照片 / 视频，按去重跳过已存在项，可取消；本版本不支持回滚。 */
@Composable
private fun AdditionalRestoreCard(
    state: BackupUiState,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onOpenPermissions: () -> Unit,
) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    val preview = state.importPreview ?: return
    val ready = state.additionalReady
    val blocked = state.additionalBlocked
    val exportOnly = state.exportOnlyTypes
    val result = state.additionalRestore
    val busy = state.additionalRestoring
    if (ready.isEmpty() && blocked.isEmpty() && exportOnly.isEmpty() && result == null && !busy) return
    val progress = state.additionalProgress
    Column {
        Spacer(Modifier.height(12.dp))
        BackupCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RestoreGlyph(modifier = Modifier.size(20.dp), tint = colors.primary)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "写回日历事件与照片 / 视频",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (busy) {
                    BadgeChip("进行中", colors.primaryContainer, colors.onPrimaryContainer)
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "与联系人恢复相互独立：日历按标题与起止时间判重，照片 / 视频按文件名、大小与所在目录判重，" +
                    "已存在的自动跳过，不会覆盖或删除本机原有内容。",
                style = MaterialTheme.typography.bodySmall,
                color = palette.mutedText,
            )
            if (ready.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "可写回：" + ready.joinToString("、") { "${it.label()} ${preview.payload.count(it)} 条" },
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                )
            }
            if (blocked.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = blocked.joinToString("、") { "${it.label()}：${it.permissionHint(state.sdkInt)}" },
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.warningContent,
                )
                Spacer(Modifier.height(8.dp))
                SecondaryButton(
                    text = "去授权写回权限",
                    onClick = onOpenPermissions,
                    enabled = !state.restoreInProgress,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (exportOnly.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                exportOnly.forEach { type ->
                    Text(
                        text = type.restoreHint(),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.warningContent,
                    )
                }
            }
            if (busy) {
                Spacer(Modifier.height(12.dp))
                ShimmerBox(
                    modifier = Modifier
                        .fillMaxWidth(progress?.fraction?.takeIf { it > 0.02f } ?: 1f)
                        .height(6.dp),
                    shape = BackupPillShape,
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = progress?.let { "正在写回：${it.done.coerceAtMost(it.total)} / ${it.total}" }
                            ?: "正在写回…",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedText,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(10.dp))
                    SecondaryButton(
                        text = if (state.additionalCancelRequested) "正在取消…" else "取消写回",
                        onClick = onCancel,
                        enabled = !state.additionalCancelRequested,
                    )
                }
            } else if (state.additionalTotal > 0) {
                Spacer(Modifier.height(12.dp))
                PrimaryButton(
                    text = "写回日历 / 照片视频（${state.additionalTotal} 条）",
                    onClick = onStart,
                    enabled = !state.restoreInProgress,
                )
            }
            if (result != null && result.hasAny) {
                Spacer(Modifier.height(12.dp))
                AdditionalResultBlock(result = result)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "本通道暂不支持回滚与失败项单独重试；中断后重新写回会跳过已写入的条目。" +
                    "日历只写回标题、起止时间、地点、备注与重复规则，提醒、参与者和组织者不写回。",
                style = MaterialTheme.typography.bodySmall,
                color = palette.mutedText,
            )
        }
    }
}

/** 日历 / 照片视频写回结果：逐通道汇总与失败明细。 */
@Composable
private fun AdditionalResultBlock(result: AdditionalRestoreResult) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    val channels = listOfNotNull(
        result.calendar?.let { DataType.CALENDAR.label() to it },
        result.media?.let { DataType.MEDIA.label() to it },
    )
    val failures = channels.flatMap { it.second.failures }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(BackupSmallShape)
            .background(if (result.failed > 0) palette.warningContainer else palette.fieldBackground)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = when {
                result.cancelled -> "已取消写回"
                result.failed > 0 -> "写回部分完成"
                else -> "写回完成"
            },
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (result.failed > 0) palette.warningContent else palette.mutedText,
        )
        channels.forEach { (label, summary) ->
            Text(
                text = additionalChannelLine(label, summary),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurface,
            )
        }
        failures.forEach { failure ->
            Text(
                text = "· $failure",
                style = MaterialTheme.typography.bodySmall,
                color = palette.dangerContent,
            )
        }
    }
}

/** 没有选中备份时展示上次恢复任务的遗留状态：可回滚，或重新选择同一备份后继续。 */
@Composable
private fun PendingRestoreCard(
    state: BackupUiState,
    onRollback: () -> Unit,
) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    var showRollbackConfirm by remember { mutableStateOf(false) }
    val pending = state.pendingRestore
    if (pending == null) return
    BackupCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "上次恢复任务",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
                modifier = Modifier.weight(1f),
            )
            BadgeChip(
                text = if (pending.rollbackAvailable) "可回滚" else "已结束",
                container = if (pending.rollbackAvailable) palette.warningContainer else palette.innerTile,
                content = if (pending.rollbackAvailable) palette.warningContent else palette.mutedText,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "${pending.fileName.ifBlank { "备份文件" }} · " +
                (if (pending.strategy == RestoreStrategy.OVERWRITE_EXISTING) "覆盖已存在" else "跳过已存在"),
            style = MaterialTheme.typography.bodySmall,
            color = palette.mutedText,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = buildString {
                append("已处理 ${pending.journal.processedCount} / ${pending.journal.total} 条")
                if (pending.pendingCount > 0) append("，未处理 ${pending.pendingCount} 条")
                if (pending.retryableCount > 0) append("，失败 ${pending.retryableCount} 条")
            },
            style = MaterialTheme.typography.bodySmall,
            color = palette.mutedText,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "重新选择该备份并预演后继续，会跳过已完成的条目；也可以直接回滚上次恢复。",
            style = MaterialTheme.typography.bodySmall,
            color = palette.mutedText,
        )
        if (pending.rollbackAvailable) {
            Spacer(Modifier.height(12.dp))
            SecondaryButton(
                text = "回滚上次恢复",
                onClick = { showRollbackConfirm = true },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    if (showRollbackConfirm) {
        ConfirmDialog(
            title = "确认回滚上次恢复？",
            text = "将删除上次恢复新增的联系人与数据行，并把被改写的字段还原到恢复前的值。该操作不可撤销。",
            confirmText = "确认回滚",
            danger = true,
            onConfirm = {
                showRollbackConfirm = false
                onRollback()
            },
            onDismiss = { showRollbackConfirm = false },
        )
    }
}

@Composable
private fun RestoreSummaryCard(
    summary: RestoreSummary,
    onClear: () -> Unit,
) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    val hasFailure = summary.failed > 0
    val hasUpdated = summary.updated > 0
    val allSkipped = summary.succeeded == 0 && summary.updated == 0 && summary.failed == 0 && summary.skipped > 0
    BackupCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (hasFailure || summary.cancelled) {
                WarningGlyph(modifier = Modifier.size(24.dp), tint = palette.warningContent)
            } else {
                CheckCircleGlyph(modifier = Modifier.size(24.dp), tint = palette.success)
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = when {
                    summary.cancelled -> "已取消恢复"
                    hasFailure -> "恢复部分完成"
                    allSkipped -> "没有新增联系人"
                    else -> "恢复完成"
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
            )
        }
        Spacer(Modifier.height(12.dp))
        val tiles = buildList {
            add(RestoreStat("新增", summary.succeeded, if (summary.succeeded > 0) palette.success else palette.mutedText))
            if (hasUpdated) add(RestoreStat("更新", summary.updated, colors.primary))
            add(RestoreStat("跳过", summary.skipped, if (summary.skipped > 0) colors.primary else palette.mutedText))
            add(RestoreStat("失败", summary.failed, if (summary.failed == 0) palette.mutedText else colors.error))
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            tiles.chunked(if (tiles.size > 3) 2 else 3).forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    row.forEach { tile ->
                        SummaryStatTile(
                            label = tile.label,
                            value = tile.value,
                            valueColor = tile.valueColor,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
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
            text = when {
                summary.cancelled -> buildString {
                    val remaining = (summary.total - summary.succeeded - summary.updated - summary.skipped - summary.failed)
                        .coerceAtLeast(0)
                    append("恢复已取消：已处理 ${summary.total - remaining} / ${summary.total} 条，新增 ${summary.succeeded} 条")
                    if (hasUpdated) append("，更新 ${summary.updated} 条")
                    if (summary.skipped > 0) append("，跳过 ${summary.skipped} 条已存在")
                    if (summary.failed > 0) append("，失败 ${summary.failed} 条")
                    append("，未处理 $remaining 条。")
                }
                hasFailure -> buildString {
                    append("共 ${summary.total} 条联系人：新增 ${summary.succeeded} 条")
                    if (hasUpdated) append("，更新 ${summary.updated} 条")
                    if (summary.skipped > 0) append("，跳过 ${summary.skipped} 条已存在")
                    append("，失败 ${summary.failed} 条。可检查存储空间后重试。")
                }
                allSkipped -> "共 ${summary.total} 条联系人本机均已存在，已全部跳过，未新增重复联系人。日历事件与照片 / 视频可在下方单独写回。"
                else -> buildString {
                    append("共 ${summary.total} 条联系人：新增 ${summary.succeeded} 条")
                    if (hasUpdated) append("，更新 ${summary.updated} 条")
                    if (summary.skipped > 0) append("，跳过 ${summary.skipped} 条已存在")
                    append(
                        if (hasUpdated) "。已存在的联系人已按备份覆盖更新。"
                        else "。已存在的联系人保持原样，不会被覆盖。",
                    )
                    append("日历事件与照片 / 视频可在下方单独写回；短信与通话记录仅导出。")
                }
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

private class RestoreStat(val label: String, val value: Int, val valueColor: Color)

@Composable
private fun SummaryStatTile(
    label: String,
    value: Int,
    valueColor: Color,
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
        Row(verticalAlignment = Alignment.Bottom) {
            AnimatedCount(
                value = value,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = valueColor,
            )
            Spacer(Modifier.width(3.dp))
            Text(
                text = "条",
                style = MaterialTheme.typography.bodySmall,
                color = palette.mutedText,
                modifier = Modifier.padding(bottom = 2.dp),
            )
        }
    }
}

package com.zenkit.backup.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.zenkit.backup.ui.scaledHeightDp
import com.zenkit.backup.ui.theme.BackupCardShape
import com.zenkit.backup.ui.theme.BackupDesign
import com.zenkit.backup.ui.theme.BackupPillShape
import com.zenkit.backup.ui.theme.BackupSmallShape

/**
 * 白色 / 深色大圆角卡片，统一圆角、描边与内边距（去投影，靠 tonal 层次 + 1dp 发丝描边分层）。
 * 传入 [onClick] 时整卡可点：按压缩放覆盖背景与描边、带水波纹与触感反馈。
 */
@Composable
fun BackupCard(
    modifier: Modifier = Modifier,
    contentPadding: Dp = 16.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = BackupDesign.palette
    val border = BorderStroke(1.dp, palette.cardBorder)
    if (onClick != null) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .tappable(
                    onClick = onClick,
                    shape = BackupCardShape,
                    backgroundColor = palette.card,
                    pressedScale = 0.975f,
                    border = border,
                    shadowElevation = if (palette.isDark) 0.dp else 1.dp,
                )
                .padding(contentPadding),
            content = content,
        )
    } else {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = BackupCardShape,
            color = palette.card,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = border,
            shadowElevation = 0.dp,
        ) {
            Column(modifier = Modifier.padding(contentPadding), content = content)
        }
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = BackupDesign.palette.mutedText,
        modifier = modifier.padding(start = 4.dp, top = 10.dp, bottom = 2.dp),
    )
}

/** 圆底图标按钮（返回、刷新等）：48dp 触控热区 + 按压缩放回弹 + 触感反馈。 */
@Composable
fun CircleIconButton(
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable (Color) -> Unit,
) {
    val palette = BackupDesign.palette
    Box(
        modifier = modifier
            .size(48.dp)
            .tappable(
                onClick = onClick,
                shape = CircleShape,
                backgroundColor = palette.card,
                pressedScale = 0.9f,
                border = BorderStroke(1.dp, palette.cardBorder),
                role = Role.Button,
                onClickLabel = contentDescription,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        icon(MaterialTheme.colorScheme.onSurface)
    }
}

/** 分段选择器：内槽 + 弹性滑动的胶囊选中指示器（颜色过渡 + 触感反馈）。 */
@Composable
fun SegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    val fontScale = LocalDensity.current.fontScale
    val barHeight = scaledHeightDp(42, fontScale)
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(barHeight.dp)
            .clip(BackupPillShape)
            .background(palette.innerTile)
            .padding(3.dp),
    ) {
        val count = options.size.coerceAtLeast(1)
        val itemWidth = maxWidth / count
        val offset by androidx.compose.animation.core.animateDpAsState(
            targetValue = itemWidth * selectedIndex.coerceIn(0, count - 1),
            animationSpec = spring(dampingRatio = 0.82f, stiffness = 520f),
            label = "segmentIndicatorOffset",
        )
        Box(
            modifier = Modifier
                .offset(x = offset)
                .width(itemWidth)
                .fillMaxHeight()
                .clip(BackupPillShape)
                .background(colors.primary),
        )
        Row(modifier = Modifier.fillMaxSize()) {
            options.forEachIndexed { index, label ->
                val selected = index == selectedIndex
                val contentColor by animateColorAsState(
                    targetValue = if (selected) colors.onPrimary else palette.mutedText,
                    animationSpec = tween(200),
                    label = "segmentContent",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .tappable(
                            onClick = { if (!selected) onSelect(index) },
                            shape = BackupPillShape,
                            pressedScale = 0.95f,
                            role = Role.Tab,
                            selected = selected,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = contentColor,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** 开关行：整行可点，右侧 Switch 同步；带按压缩放、水波纹与触感反馈。 */
@Composable
fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .tappable(
                onClick = { onCheckedChange(!checked) },
                enabled = enabled,
                pressedScale = 0.99f,
                role = Role.Switch,
                toggle = androidx.compose.ui.state.ToggleableState(checked),
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = if (enabled) colors.onSurface else palette.mutedText,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = palette.mutedText,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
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

/** 键值信息行。 */
@Composable
fun InfoRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val palette = BackupDesign.palette
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            modifier = Modifier.width(84.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = palette.mutedText,
        )
        Text(
            text = value,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

enum class StatusTone {
    SUCCESS,
    WARNING,
    ERROR,
    INFO,
}

/** 状态提示条：成功 / 警告 / 失败 / 普通信息（换色时平滑过渡）。 */
@Composable
fun StatusCard(
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    tone: StatusTone = StatusTone.WARNING,
) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    val targetContainer: Color
    val targetContent: Color
    when (tone) {
        StatusTone.SUCCESS -> {
            targetContainer = palette.successContainer
            targetContent = palette.successContent
        }
        StatusTone.WARNING -> {
            targetContainer = palette.warningContainer
            targetContent = palette.warningContent
        }
        StatusTone.ERROR -> {
            targetContainer = palette.dangerContainer
            targetContent = palette.dangerContent
        }
        StatusTone.INFO -> {
            targetContainer = colors.primaryContainer
            targetContent = colors.onPrimaryContainer
        }
    }
    val container by animateColorAsState(targetContainer, tween(220), label = "statusContainer")
    val content by animateColorAsState(targetContent, tween(220), label = "statusContent")
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(BackupSmallShape)
            .background(container)
            .padding(14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        when (tone) {
            StatusTone.SUCCESS -> CheckCircleGlyph(
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(20.dp),
                tint = content,
            )
            StatusTone.INFO -> ShieldGlyph(
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(20.dp),
                tint = content,
            )
            else -> WarningGlyph(
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(20.dp),
                tint = content,
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = content,
            )
            if (description.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = content.copy(alpha = 0.88f),
                )
            }
        }
    }
}

/** 小胶囊状态标签。 */
@Composable
fun BadgeChip(
    text: String,
    container: Color,
    content: Color,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = content,
        modifier = modifier
            .clip(BackupPillShape)
            .background(container)
            .padding(horizontal = 9.dp, vertical = 4.dp),
    )
}

/** 主操作大按钮：橙色渐变胶囊 + 按压缩放回弹 + 触感反馈，高度随系统字体缩放。 */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    val palette = BackupDesign.palette
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = LocalHapticFeedback.current
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.96f else 1f,
        animationSpec = BackupMotion.pressSpring,
        label = "primaryButtonScale",
    )
    val fontScale = LocalDensity.current.fontScale
    val buttonHeight = scaledHeightDp(54, fontScale)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(buttonHeight.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.5f
            }
            .clip(BackupPillShape)
            .background(
                if (enabled) {
                    Brush.horizontalGradient(listOf(palette.heroStart, palette.heroEnd))
                } else {
                    Brush.horizontalGradient(listOf(palette.mutedText, palette.mutedText))
                },
            )
            .then(if (enabled) Modifier.shimmerSweep(tint = Color.White, maxAlpha = 0.14f) else Modifier)
            .clickable(
                enabled = enabled && !loading,
                interactionSource = interaction,
                indication = ripple(color = Color.White),
                role = Role.Button,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                },
            )
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = palette.onHero,
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(10.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = palette.onHero,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** 次级按钮：描边胶囊，适合“前往系统设置 / 再次授权”等辅助动作；48dp 触控高度 + 按压回弹。 */
@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = LocalHapticFeedback.current
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.96f else 1f,
        animationSpec = BackupMotion.pressSpring,
        label = "secondaryButtonScale",
    )
    val fontScale = LocalDensity.current.fontScale
    val buttonHeight = scaledHeightDp(48, fontScale)
    Box(
        modifier = modifier
            .height(buttonHeight.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.5f
            }
            .clip(BackupPillShape)
            .background(palette.card)
            .border(1.dp, colors.outline, BackupPillShape)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = ripple(),
                role = Role.Button,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                },
            )
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
            color = colors.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

/** 统计数字滚动：数值变化时从旧值平滑滚到新值，首次出现从 0 递增。 */
@Composable
fun AnimatedCount(
    value: Int,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    suffix: String = "",
) {
    val animated by animateIntAsState(
        targetValue = value,
        animationSpec = tween(durationMillis = 520, easing = BackupMotion.enterEasing),
        label = "animatedCount",
    )
    Text(
        text = "$animated$suffix",
        style = style,
        color = color,
        modifier = modifier,
    )
}

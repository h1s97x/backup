package com.zenkit.backup.ui.screen

import androidx.compose.foundation.background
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
import androidx.compose.material3.HorizontalDivider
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
import com.zenkit.backup.BuildConfig
import com.zenkit.backup.domain.BackupSettings
import com.zenkit.backup.domain.DataType
import com.zenkit.backup.domain.ThemeMode
import com.zenkit.backup.ui.BackupUiState
import com.zenkit.backup.ui.components.BackupCard
import com.zenkit.backup.ui.components.BadgeChip
import com.zenkit.backup.ui.components.ChevronRightGlyph
import com.zenkit.backup.ui.components.InfoRow
import com.zenkit.backup.ui.components.LockGlyph
import com.zenkit.backup.ui.components.SectionLabel
import com.zenkit.backup.ui.components.SegmentedControl
import com.zenkit.backup.ui.components.ShieldGlyph
import com.zenkit.backup.ui.components.ToggleRow
import com.zenkit.backup.ui.components.staggeredAppear
import com.zenkit.backup.ui.components.tappable
import com.zenkit.backup.ui.label
import com.zenkit.backup.ui.theme.BackupDesign
import com.zenkit.backup.ui.theme.BackupSmallShape
import com.zenkit.backup.ui.theme.isDynamicColorAvailable

/** 设置页：主题模式、动态取色、默认备份项、权限与存储说明、隐私与版本信息。 */
@Composable
fun SettingsScreen(
    state: BackupUiState,
    onThemeModeChange: (ThemeMode) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    onDefaultExportChange: (DataType, Boolean) -> Unit,
    onOpenPermissions: () -> Unit,
) {
    val palette = BackupDesign.palette
    val colors = MaterialTheme.colorScheme
    val themeModes = ThemeMode.entries
    val settings: BackupSettings = state.settings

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
                .staggeredAppear(index = 0, key = "settingsHeader"),
        ) {
            Text(
                text = "设置",
                fontSize = 32.sp,
                lineHeight = 38.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                color = colors.onBackground,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "外观、默认备份项与本地存储说明",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.mutedText,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .staggeredAppear(index = 1, key = "settingsTheme"),
        ) {
            SectionLabel("外观")
            BackupCard {
                Text(
                    text = "主题模式",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "默认跟随系统切换深浅色，也可以固定为浅色或深色。",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedText,
                )
                Spacer(Modifier.height(12.dp))
                SegmentedControl(
                    options = themeModes.map { it.label() },
                    selectedIndex = themeModes.indexOf(settings.themeMode),
                    onSelect = { onThemeModeChange(themeModes[it]) },
                )
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = palette.divider, thickness = 1.dp)
                ToggleRow(
                    title = "动态取色（Material You）",
                    subtitle = if (isDynamicColorAvailable) {
                        "跟随系统壁纸与配色方案生成主题色，关闭时使用暖橙主题"
                    } else {
                        "需要 Android 12 及以上系统，当前设备不支持"
                    },
                    checked = settings.dynamicColor && isDynamicColorAvailable,
                    onCheckedChange = onDynamicColorChange,
                    enabled = isDynamicColorAvailable,
                )
                Spacer(Modifier.height(4.dp))
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .staggeredAppear(index = 2, key = "settingsDefaults"),
        ) {
            SectionLabel("默认备份项")
            BackupCard(contentPadding = 0.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "联系人",
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.onSurface,
                            )
                            Spacer(Modifier.width(6.dp))
                            BadgeChip("必选", colors.primaryContainer, colors.onPrimaryContainer)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "始终包含在备份中（vCard 3.0）",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.mutedText,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    LockGlyph(modifier = Modifier.size(18.dp), tint = palette.mutedText)
                }
                HorizontalDivider(color = palette.divider, thickness = 1.dp)
                ToggleRow(
                    title = "默认备份短信",
                    subtitle = "新建备份时默认勾选短信（需短信读取权限）",
                    checked = settings.defaultSms,
                    onCheckedChange = { onDefaultExportChange(DataType.SMS, it) },
                )
                HorizontalDivider(color = palette.divider, thickness = 1.dp)
                ToggleRow(
                    title = "默认备份通话记录",
                    subtitle = "新建备份时默认勾选通话记录（需通话记录权限）",
                    checked = settings.defaultCallLogs,
                    onCheckedChange = { onDefaultExportChange(DataType.CALL_LOGS, it) },
                )
                HorizontalDivider(color = palette.divider, thickness = 1.dp)
                ToggleRow(
                    title = "默认备份日历事件",
                    subtitle = "新建备份时默认勾选日历事件（需日历读取权限）",
                    checked = settings.defaultCalendar,
                    onCheckedChange = { onDefaultExportChange(DataType.CALENDAR, it) },
                )
                HorizontalDivider(color = palette.divider, thickness = 1.dp)
                Text(
                    text = "修改后会同步到备份页的当前勾选状态；权限仍需在权限引导中单独授权。",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedText,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .staggeredAppear(index = 3, key = "settingsPermissions"),
        ) {
            SectionLabel("权限与存储")
            BackupCard(contentPadding = 0.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .tappable(
                            onClick = onOpenPermissions,
                            pressedScale = 0.985f,
                            role = Role.Button,
                        )
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(BackupSmallShape)
                            .background(colors.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        ShieldGlyph(modifier = Modifier.size(20.dp), tint = colors.onPrimaryContainer)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "权限引导",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "已完成 ${state.grantedCount} / ${state.totalPermissions} 项 · 查看分步授权说明",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.mutedText,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    ChevronRightGlyph(modifier = Modifier.size(16.dp), tint = palette.mutedText)
                }
                HorizontalDivider(color = palette.divider, thickness = 1.dp)
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    InfoRow(
                        label = "保存位置",
                        value = "文档/Backup（Android 9 及以下为应用专属文档目录）",
                    )
                    InfoRow(
                        label = "文件格式",
                        value = ".zenkitbak（ZIP 容器，含 manifest.json 与 checksums.sha256）",
                    )
                    InfoRow(
                        label = "完整性校验",
                        value = "SHA-256（逐文件 + 清单汇总）",
                    )
                    InfoRow(
                        label = "空间上限",
                        value = "流式 ZIP 写入，不设 64 MB 整文件上限（单条目解压上限 1 GB）",
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .staggeredAppear(index = 4, key = "settingsAbout"),
        ) {
            SectionLabel("隐私与关于")
            BackupCard(contentPadding = 16.dp) {
                Row(verticalAlignment = Alignment.Top) {
                    LockGlyph(
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(20.dp),
                        tint = palette.success,
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "纯本地离线",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "不申请 INTERNET 权限，不包含任何联网逻辑；备份文件只写入本机文档目录，不上传任何数据。",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.mutedText,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = palette.divider, thickness = 1.dp)
                Spacer(Modifier.height(4.dp))
                InfoRow(label = "应用名称", value = "备份换机")
                InfoRow(label = "版本", value = "${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）")
                InfoRow(label = "开源许可", value = "Apache License 2.0")
                InfoRow(
                    label = "应用图标",
                    value = "ZenKit v2 正式图标（backup）",
                )
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

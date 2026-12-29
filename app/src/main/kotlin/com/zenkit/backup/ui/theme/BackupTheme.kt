package com.zenkit.backup.ui.theme

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zenkit.backup.domain.ThemeMode
import com.zenkit.common.designsystem.ZenKitColors
import com.zenkit.common.designsystem.ZenKitShapes

/** 与 ZenKit 其他应用一致的圆角体系；卡片圆角直接复用 zenkit-common 的 ZenKitShapes。 */
val BackupCardShape = RoundedCornerShape(24.dp)
val BackupLargeShape = RoundedCornerShape(30.dp)
val BackupRowShape = RoundedCornerShape(20.dp)
val BackupSmallShape = ZenKitShapes.Card
val BackupChipShape = RoundedCornerShape(12.dp)
val BackupPillShape = ZenKitShapes.Pill

/** Material 3 色板之外的备份语义色：渐变、状态、提示容器、骨架屏。 */
@Immutable
data class BackupPalette(
    val isDark: Boolean,
    val backgroundTop: Color,
    val backgroundBottom: Color,
    val card: Color,
    val cardBorder: Color,
    val mutedText: Color,
    val divider: Color,
    val track: Color,
    val innerTile: Color,
    val heroStart: Color,
    val heroEnd: Color,
    val onHero: Color,
    val onHeroMuted: Color,
    val glow: Color,
    val success: Color,
    val successContainer: Color,
    val successContent: Color,
    val warningContainer: Color,
    val warningContent: Color,
    val dangerContainer: Color,
    val dangerContent: Color,
    val chipBackground: Color,
    val fieldBackground: Color,
    val shimmerBase: Color,
    val shimmerHighlight: Color,
)

private val LightColors = lightColorScheme(
    primary = Color(0xFFE0641A),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFE9D6),
    onPrimaryContainer = Color(0xFF5A2600),
    secondary = Color(0xFFB4531A),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFFE4D1),
    onSecondaryContainer = Color(0xFF4A2000),
    tertiary = Color(0xFF2F8D7C),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFD6F1EB),
    onTertiaryContainer = Color(0xFF0B433B),
    background = Color(0xFFF3F4F7),
    onBackground = Color(0xFF15171C),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF15171C),
    surfaceVariant = Color(0xFFF1F3F6),
    onSurfaceVariant = Color(0xFF6C7280),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF9FAFB),
    surfaceContainer = Color(0xFFF3F4F7),
    surfaceContainerHigh = Color(0xFFEDEFF3),
    surfaceContainerHighest = Color(0xFFE6E8EE),
    outline = Color(0xFFDADDE4),
    outlineVariant = Color(0xFFECEEF2),
    error = Color(0xFFD93F3F),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFDECEC),
    onErrorContainer = Color(0xFF7A1A1A),
    inverseSurface = Color(0xFF26282D),
    inverseOnSurface = Color(0xFFF5F6F8),
    inversePrimary = Color(0xFFFF9E5E),
    scrim = Color(0xFF000000),
    surfaceTint = Color.Transparent,
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFFF9E5E),
    onPrimary = Color(0xFF3A1800),
    primaryContainer = Color(0xFF4A2A12),
    onPrimaryContainer = Color(0xFFFFDCC4),
    secondary = Color(0xFFFFB380),
    onSecondary = Color(0xFF3A1800),
    secondaryContainer = Color(0xFF3E2A1C),
    onSecondaryContainer = Color(0xFFFFDCC4),
    tertiary = Color(0xFF74C9B8),
    onTertiary = Color(0xFF083B34),
    tertiaryContainer = Color(0xFF154C44),
    onTertiaryContainer = Color(0xFFC9F3EC),
    background = Color(0xFF0E1014),
    onBackground = Color(0xFFF3F4F7),
    surface = Color(0xFF181B21),
    onSurface = Color(0xFFF3F4F7),
    surfaceVariant = Color(0xFF232730),
    onSurfaceVariant = Color(0xFF9AA1AD),
    surfaceContainerLowest = Color(0xFF0B0D11),
    surfaceContainerLow = Color(0xFF14171C),
    surfaceContainer = Color(0xFF181B21),
    surfaceContainerHigh = Color(0xFF20242B),
    surfaceContainerHighest = Color(0xFF292E37),
    outline = Color(0xFF3A3F4B),
    outlineVariant = Color(0xFF262A33),
    error = Color(0xFFFF6B6F),
    onError = Color(0xFF2A0505),
    errorContainer = Color(0xFF3A1F21),
    onErrorContainer = Color(0xFFFFB4B4),
    inverseSurface = Color(0xFFE9EAED),
    inverseOnSurface = Color(0xFF1F2126),
    inversePrimary = Color(0xFFE0641A),
    scrim = Color(0xFF000000),
    surfaceTint = Color.Transparent,
)

private val LightPalette = BackupPalette(
    isDark = false,
    backgroundTop = Color(0xFFF8F8FA),
    backgroundBottom = Color(0xFFECEEF3),
    card = Color(0xFFFFFFFF),
    cardBorder = Color(0x0F15171C),
    mutedText = Color(0xFF6C7280),
    divider = Color(0xFFEDEFF3),
    track = Color(0x1415171C),
    innerTile = Color(0xFFF1F4F8),
    heroStart = ZenKitColors.Accent,
    heroEnd = Color(0xFFE35A12),
    onHero = Color(0xFFFFFFFF),
    onHeroMuted = Color(0xE6FFFFFF),
    glow = Color(0x55FE8B28),
    success = Color(0xFF1F8A4C),
    successContainer = Color(0xFFE3F6EB),
    successContent = Color(0xFF14663A),
    warningContainer = Color(0xFFFFF3E0),
    warningContent = Color(0xFF8A4B00),
    dangerContainer = Color(0xFFFDECEC),
    dangerContent = Color(0xFFA12626),
    chipBackground = Color(0xFFEEF1F5),
    fieldBackground = Color(0xFFF5F6F8),
    shimmerBase = Color(0xFFE7EAEF),
    shimmerHighlight = Color(0xFFF8F9FB),
)

private val DarkPalette = BackupPalette(
    isDark = true,
    backgroundTop = Color(0xFF12151B),
    backgroundBottom = Color(0xFF090B0E),
    card = Color(0xFF181B21),
    cardBorder = Color(0xFF262A33),
    mutedText = Color(0xFF9AA1AD),
    divider = Color(0xFF23262E),
    track = Color(0x1FFFFFFF),
    innerTile = Color(0xFF23262C),
    heroStart = Color(0xFFF58332),
    heroEnd = Color(0xFFC54A08),
    onHero = Color(0xFFFFFFFF),
    onHeroMuted = Color(0xE6FFFFFF),
    glow = Color(0x66FF9A45),
    success = Color(0xFF5BD68A),
    successContainer = Color(0xFF173225),
    successContent = Color(0xFF9BE7B8),
    warningContainer = Color(0xFF3A2D1A),
    warningContent = Color(0xFFFFD7A8),
    dangerContainer = Color(0xFF3A1F21),
    dangerContent = Color(0xFFFFB4B4),
    chipBackground = Color(0xFF242832),
    fieldBackground = Color(0xFF1E222A),
    shimmerBase = Color(0xFF232730),
    shimmerHighlight = Color(0xFF30353F),
)

private val BackupTypography = Typography(
    headlineMedium = TextStyle(fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
    titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal),
    bodySmall = TextStyle(fontSize = 12.5.sp, lineHeight = 17.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.5.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium),
)

private val BackupShapes = Shapes(
    small = BackupSmallShape,
    medium = RoundedCornerShape(20.dp),
    large = BackupCardShape,
    extraLarge = BackupLargeShape,
)

fun resolveDarkTheme(mode: ThemeMode, systemDark: Boolean): Boolean = when (mode) {
    ThemeMode.SYSTEM -> systemDark
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

/** 当前系统是否支持 Material You 动态取色（Android 12 / API 31 及以上）。 */
val isDynamicColorAvailable: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

@RequiresApi(Build.VERSION_CODES.S)
@Composable
private fun dynamicScheme(darkTheme: Boolean): ColorScheme {
    val context = LocalContext.current
    return if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
}

/** 应用主题：暖橙主色 + 柔和灰底大圆角卡片，深色模式同源切换；开启后可由系统壁纸动态取色。 */
@Composable
fun BackupTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val useDynamic = dynamicColor && isDynamicColorAvailable
    val scheme = if (useDynamic) dynamicScheme(darkTheme) else if (darkTheme) DarkColors else LightColors
    val basePalette = if (darkTheme) DarkPalette else LightPalette
    // 动态取色时，首页主视觉渐变与光晕跟随主色，其余语义色保持可读性不变。
    val palette = if (useDynamic) {
        basePalette.copy(
            heroStart = scheme.primary,
            heroEnd = scheme.secondary,
            glow = scheme.primary.copy(alpha = if (darkTheme) 0.40f else 0.33f),
        )
    } else {
        basePalette
    }
    CompositionLocalProvider(LocalBackupPalette provides palette) {
        MaterialTheme(
            colorScheme = scheme,
            shapes = BackupShapes,
            typography = BackupTypography,
            content = content,
        )
    }
}

val LocalBackupPalette = staticCompositionLocalOf { LightPalette }

/** 扩展色入口：`BackupDesign.palette.heroStart`。 */
object BackupDesign {
    val palette: BackupPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalBackupPalette.current
}

package com.zenkit.backup.ui.components

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.zenkit.backup.ui.theme.BackupDesign
import com.zenkit.backup.ui.theme.BackupSmallShape
import kotlinx.coroutines.delay

/** 全 App 统一的动效节奏：页面切换轻快、按压回弹紧致、大场景不过冲（对标 ZenKit v2 标准）。 */
object BackupMotion {
    const val PAGE_MILLIS = 300
    const val VIEW_MILLIS = 260
    const val SCREEN_MILLIS = 320
    const val STAGGER_STEP_MILLIS = 32L
    const val STAGGER_MAX_ANIMATED = 10
    val enterEasing: Easing = FastOutSlowInEasing
    val exitEasing: Easing = FastOutLinearInEasing
    val fadeIn: FiniteAnimationSpec<Float> = tween(durationMillis = 210, easing = LinearOutSlowInEasing)
    val fadeOut: FiniteAnimationSpec<Float> = tween(durationMillis = 150, easing = FastOutLinearInEasing)
    val pressSpring = spring<Float>(dampingRatio = 0.62f, stiffness = 1100f, visibilityThreshold = 0.001f)
    val settleSpring = spring<Float>(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = 420f)
    val indicatorSpring = spring<Float>(dampingRatio = 0.82f, stiffness = 520f)
}

/**
 * 统一的可点击容器：外圈按压缩放（覆盖背景与描边）+ 圆角裁剪 + 水波纹 + 触感反馈 + 无障碍语义。
 * `.graphicsLayer` 位于 `clip/background/border` 之前，让整块卡片表面一起回弹；调用方在末尾追加
 * `.padding(...)` 即可让点击热区覆盖整块。
 */
@Composable
fun Modifier.tappable(
    onClick: () -> Unit,
    shape: Shape = RectangleShape,
    backgroundColor: Color = Color.Transparent,
    enabled: Boolean = true,
    pressedScale: Float = 0.96f,
    haptic: HapticFeedbackType? = HapticFeedbackType.TextHandleMove,
    border: BorderStroke? = null,
    shadowElevation: Dp = 0.dp,
    role: Role? = Role.Button,
    selected: Boolean? = null,
    toggle: ToggleableState? = null,
    onClickLabel: String? = null,
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) pressedScale else 1f,
        animationSpec = BackupMotion.pressSpring,
        label = "pressScale",
    )
    val haptics = LocalHapticFeedback.current
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .then(if (shadowElevation > 0.dp) Modifier.shadow(shadowElevation, shape) else Modifier)
        .then(if (border != null) Modifier.border(border, shape) else Modifier)
        .clip(shape)
        .background(backgroundColor)
        .then(
            if (selected != null || toggle != null) {
                Modifier.semantics {
                    if (selected != null) this.selected = selected
                    if (toggle != null) toggleableState = toggle
                }
            } else {
                Modifier
            },
        )
        .clickable(
            interactionSource = interaction,
            indication = ripple(),
            enabled = enabled,
            onClickLabel = onClickLabel,
            role = role,
        ) {
            if (haptic != null) haptics.performHapticFeedback(haptic)
            onClick()
        }
}

/** 列表 / 卡片错峰入场：按 index 延迟上浮淡入，每个 key 只播放一次，超过上限的条目直接显示。 */
@Composable
fun Modifier.staggeredAppear(
    index: Int,
    key: Any? = index,
    maxAnimated: Int = BackupMotion.STAGGER_MAX_ANIMATED,
    stepMillis: Long = BackupMotion.STAGGER_STEP_MILLIS,
): Modifier {
    val progress = remember(key) { Animatable(if (index >= maxAnimated) 1f else 0f) }
    LaunchedEffect(key) {
        if (index >= 0 && index < maxAnimated && progress.value < 1f) {
            if (index > 0) delay(index * stepMillis)
            progress.animateTo(1f, tween(durationMillis = 300, easing = BackupMotion.enterEasing))
        }
    }
    return graphicsLayer {
        val value = progress.value
        alpha = value
        translationY = (1f - value) * 22.dp.toPx()
    }
}

/** 屏幕内整块内容的错峰入场容器（Box 包裹，宽度随内容自适应）。 */
@Composable
fun StaggeredItem(
    index: Int,
    modifier: Modifier = Modifier,
    key: Any? = index,
    content: @Composable () -> Unit,
) {
    Box(modifier = modifier.staggeredAppear(index = index, key = key)) {
        content()
    }
}

/** 视图切换：淡入 + 轻微放大，避免硬切。 */
fun contentSwitchTransition(): ContentTransform =
    (fadeIn(BackupMotion.fadeIn) + scaleIn(initialScale = 0.985f, animationSpec = tween(BackupMotion.VIEW_MILLIS, easing = BackupMotion.enterEasing))) togetherWith
        fadeOut(BackupMotion.fadeOut)

/** 底部标签切换：按方向轻移 + 淡入淡出，幅度克制不眩晕。 */
fun tabSwitchTransition(forward: Boolean): ContentTransform {
    val dir = if (forward) 1 else -1
    return (
        slideInHorizontally(
            animationSpec = tween(BackupMotion.PAGE_MILLIS, easing = BackupMotion.enterEasing),
        ) { width -> dir * width / 10 } + fadeIn(tween(200, easing = LinearOutSlowInEasing))
        ) togetherWith
        (
            slideOutHorizontally(
                animationSpec = tween(BackupMotion.PAGE_MILLIS - 60, easing = BackupMotion.exitEasing),
            ) { width -> -dir * width / 12 } + fadeOut(tween(140, easing = BackupMotion.exitEasing))
            )
}

/** 覆盖层进入：像底部弹层一样整块从底部升起。 */
fun overlayEnter(): EnterTransition =
    slideInVertically(animationSpec = tween(BackupMotion.SCREEN_MILLIS, easing = BackupMotion.enterEasing)) { height -> height / 6 } +
        fadeIn(tween(200, easing = LinearOutSlowInEasing))

/** 覆盖层退出：向下轻落并淡出。 */
fun overlayExit(): ExitTransition =
    slideOutVertically(animationSpec = tween(BackupMotion.VIEW_MILLIS, easing = BackupMotion.enterEasing)) { height -> height / 6 } +
        fadeOut(tween(160))

/** 斜向流光扫过：用于进度条与加载占位的动态高光。 */
@Composable
fun Modifier.shimmerSweep(
    tint: Color = Color.White,
    durationMillis: Int = 1200,
    maxAlpha: Float = 0.32f,
): Modifier {
    val transition = rememberInfiniteTransition(label = "shimmerSweep")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = durationMillis, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shimmerSweepProgress",
    )
    return drawBehind {
        val sweep = size.width * 0.7f
        val x = -sweep + (size.width + sweep * 2f) * progress
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(Color.Transparent, tint.copy(alpha = maxAlpha), Color.Transparent),
                start = Offset(x, 0f),
                end = Offset(x + sweep, 0f),
            ),
        )
    }
}

/** 骨架屏占位块：底色 + 流光扫过。 */
@Composable
fun ShimmerBox(
    modifier: Modifier = Modifier,
    shape: Shape = BackupSmallShape,
    baseColor: Color = BackupDesign.palette.shimmerBase,
    highlightColor: Color = BackupDesign.palette.shimmerHighlight,
) {
    Box(
        modifier = modifier
            .clip(shape)
            .background(baseColor)
            .then(Modifier.shimmerSweep(tint = highlightColor, maxAlpha = 0.9f)),
    )
}

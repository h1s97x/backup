package com.zenkit.backup.ui

import kotlin.math.ceil

/**
 * 固定高度控件（主按钮、分段控件等）随系统字体缩放适度增高，避免大字号下文字被裁切；
 * 缩放上限 1.5 倍，保持整体比例不过度膨胀。
 */
fun scaledHeightDp(baseDp: Int, fontScale: Float): Int {
    if (baseDp <= 0) return 0
    val scale = fontScale.coerceIn(1f, 1.5f)
    return ceil(baseDp * scale).toInt()
}

/** 宽屏（横屏 / 折叠屏展开 / 平板）下单列主内容与底部导航的最大宽度（dp），超过后居中留白。 */
const val CONTENT_MAX_WIDTH_DP = 600

/** 按可用宽度（dp）计算主内容列宽度：不超过 [CONTENT_MAX_WIDTH_DP]，非正数按 0 处理。 */
fun contentColumnWidthDp(availableWidthDp: Int): Int {
    if (availableWidthDp <= 0) return 0
    return minOf(availableWidthDp, CONTENT_MAX_WIDTH_DP)
}

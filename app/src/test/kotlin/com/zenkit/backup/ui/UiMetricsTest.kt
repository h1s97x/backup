package com.zenkit.backup.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class UiMetricsTest {

    @Test
    fun nonPositiveBaseReturnsZero() {
        assertEquals(0, scaledHeightDp(0, 1.3f))
        assertEquals(0, scaledHeightDp(-10, 1.3f))
    }

    @Test
    fun defaultFontScaleKeepsBaseHeight() {
        assertEquals(54, scaledHeightDp(54, 1f))
        assertEquals(42, scaledHeightDp(42, 1f))
    }

    @Test
    fun largerFontScaleCeilsScaledHeight() {
        // 42 * 1.25 = 52.5 -> 53
        assertEquals(53, scaledHeightDp(42, 1.25f))
        assertEquals(81, scaledHeightDp(54, 1.5f))
    }

    @Test
    fun scaleIsClampedBetweenOneAndOneAndHalf() {
        assertEquals(54, scaledHeightDp(54, 0.85f))
        assertEquals(81, scaledHeightDp(54, 2f))
    }

    @Test
    fun fractionalFontScaleRoundsUpToWholeDp() {
        assertEquals(53, scaledHeightDp(50, 1.05f))
        assertEquals(12, scaledHeightDp(10, 1.11f))
        assertEquals(47, scaledHeightDp(37, 1.25f))
        assertEquals(2, scaledHeightDp(1, 1.5f))
        assertEquals(1, scaledHeightDp(1, 1f))
        assertEquals(1, scaledHeightDp(1, 0.5f))
    }

    @Test
    fun nonPositiveAndInfiniteScaleBehavePredictably() {
        assertEquals(54, scaledHeightDp(54, 0f))
        assertEquals(54, scaledHeightDp(54, -1f))
        assertEquals(81, scaledHeightDp(54, Float.POSITIVE_INFINITY))
        assertEquals(2, scaledHeightDp(1, Float.POSITIVE_INFINITY))
    }
}

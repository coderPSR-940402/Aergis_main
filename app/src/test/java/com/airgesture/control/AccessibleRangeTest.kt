package com.airgesture.control

import android.view.accessibility.AccessibilityNodeInfo.RangeInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AccessibleRangeTest {
    @Test fun integerAndPercentControlsGetBoundedSteps() {
        assertEquals(4f, AccessibleRange.nextValue(RangeInfo.RANGE_TYPE_INT, 0f, 9f, 3f, true))
        assertEquals(0f, AccessibleRange.nextValue(RangeInfo.RANGE_TYPE_INT, 0f, 9f, 1f, false))
        assertEquals(2f, AccessibleRange.nextValue(RangeInfo.RANGE_TYPE_FLOAT, 0f, 2f, 1.96f, true))
        assertEquals(0f, AccessibleRange.nextValue(RangeInfo.RANGE_TYPE_PERCENT, 0f, 1f, .01f, false))
    }

    @Test fun unusableRangesAndEndpointsDoNotSubmitAnAction() {
        assertNull(AccessibleRange.nextValue(RangeInfo.RANGE_TYPE_INT, 0f, 9f, 9f, true))
        assertNull(AccessibleRange.nextValue(RangeInfo.RANGE_TYPE_FLOAT, 2f, 1f, 2f, true))
        assertNull(AccessibleRange.nextValue(RangeInfo.RANGE_TYPE_FLOAT, 0f, 1f, Float.NaN, true))
        assertNull(AccessibleRange.nextValue(RangeInfo.RANGE_TYPE_FLOAT, 0f, 1f, 1.1f, false))
        assertNull(AccessibleRange.nextValue(8, 0f, 1f, .5f, true))
    }
}

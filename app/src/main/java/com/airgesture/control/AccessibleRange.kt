package com.airgesture.control

import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.RangeInfo

/** A single increment on a control that exposes Android's set-progress action. */
internal object AccessibleRange {
    fun perform(node: AccessibilityNodeInfo, increase: Boolean): Boolean {
        val action = AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS
        if (!node.isEnabled || node.actionList.none { it.id == action.id }) return false
        val range = node.rangeInfo ?: return false
        val target = nextValue(range.type, range.min, range.max, range.current, increase) ?: return false
        val arguments = Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, target) }
        return node.performAction(action.id, arguments)
    }

    fun nextValue(type: Int, min: Float, max: Float, current: Float, increase: Boolean): Float? {
        if (!min.isFinite() || !max.isFinite() || !current.isFinite() || max <= min || current !in min..max) return null
        val step = when (type) {
            RangeInfo.RANGE_TYPE_INT -> 1.0
            RangeInfo.RANGE_TYPE_FLOAT, RangeInfo.RANGE_TYPE_PERCENT -> (max.toDouble() - min) / 20.0
            else -> return null
        }
        val next = (current + if (increase) step else -step).coerceIn(min.toDouble(), max.toDouble()).toFloat()
        return next.takeIf { it != current }
    }
}

package com.example.ttdpicker

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

data class DropdownOption(
    val label: String,
    val normalized: String,
    val bounds: Rect,
    val node: AccessibilityNodeInfo
)

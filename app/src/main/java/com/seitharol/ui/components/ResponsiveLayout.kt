package com.seitharol.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Shared window-size-class helpers so screens adapt smoothly to tablets and foldable displays
 * without stretching 16:9 video cards or single-column forms across ultra-wide viewports.
 */
@Composable
fun isTabletWindow(): Boolean {
    val cfg = LocalConfiguration.current
    return cfg.screenWidthDp >= 600
}

@Composable
fun isExpandedLandscapeTablet(): Boolean {
    val cfg = LocalConfiguration.current
    return cfg.screenWidthDp >= 840 && cfg.screenWidthDp > cfg.screenHeightDp
}

@Composable
fun adaptiveGridColumnCount(isVideo: Boolean = true): Int {
    val w = LocalConfiguration.current.screenWidthDp
    return when {
        w >= 960 -> if (isVideo) 3 else 4
        w >= 600 -> 2
        else -> 1
    }
}

@Composable
fun adaptiveContentHorizontalPadding(): Dp {
    val w = LocalConfiguration.current.screenWidthDp
    return when {
        w >= 960 -> 32.dp
        w >= 600 -> 24.dp
        else -> 16.dp
    }
}

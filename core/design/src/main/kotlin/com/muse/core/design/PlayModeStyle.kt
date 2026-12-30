package com.muse.core.design

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** 播放模式相关的语义色容器（避免硬编码，由主题统一提供；BA 里语义色只用于文字/图标/描边） */
object PlayModeStyle {
    val warning: Color @Composable get() = BaColors.WarningText
    val warningContainer: Color @Composable get() = BaColors.WarningBg
    val spectrum: List<Color> @Composable get() = PrismColors.Spectrum
}

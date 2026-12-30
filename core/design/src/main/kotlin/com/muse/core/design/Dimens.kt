package com.muse.core.design

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 间距（4dp 基准）。
 * 使用：MuseSpacing.lg 而非散落的 16.dp，保证全局一致。
 */
object MuseSpacing {
    val xs: Dp = 4.dp
    val sm: Dp = 8.dp
    val md: Dp = 12.dp
    val lg: Dp = 16.dp
    val xl: Dp = 24.dp
    val xxl: Dp = 32.dp
    val xxxl: Dp = 48.dp

    /** 页面左右边距 */
    val pageHorizontal: Dp = 16.dp
    /** 区块之间 */
    val section: Dp = 28.dp
    /** 顶栏高度 */
    val topBarHeight: Dp = 64.dp
    /** 底栏高度（不含系统导航栏） */
    val bottomBarHeight: Dp = 64.dp
    /** MiniPlayer 高度 */
    val miniPlayerHeight: Dp = 64.dp
}

/** 圆角（BA 纸片感：卡片 6~8dp、弹窗 12dp、按钮 4dp） */
object MuseRadius {
    val none = RoundedCornerShape(0.dp)
    val sm = RoundedCornerShape(4.dp)
    val md = RoundedCornerShape(8.dp)
    val lg = RoundedCornerShape(12.dp)
    val xl = RoundedCornerShape(16.dp)
    val full = RoundedCornerShape(50)
}

/** 固定尺寸 */
object MuseSizes {
    val songRowHeight: Dp = 64.dp
    val songRowCover: Dp = 46.dp
    val miniPlayerCover: Dp = 44.dp
    val playButton: Dp = 68.dp
    val iconButton: Dp = 48.dp     // 无障碍：触控目标 >= 48dp
    val iconSmall: Dp = 20.dp
    val iconMedium: Dp = 24.dp
    val iconLarge: Dp = 40.dp
    /** 底部导航图标容器 */
    val navIcon: Dp = 30.dp
}

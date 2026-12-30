package com.muse.core.design.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.muse.core.design.BaColors

/**
 * 半透明浅色面板（BA 的浮层面板）：白 90% + 青蓝细描边 + 12dp 圆角。
 * 仅用于浮层 / 播放控件区域。
 *
 * @param blurRadius 兼容旧参数（不再做真实模糊，保留签名）
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun GlassPanel(
    modifier: Modifier = Modifier,
    blurRadius: Dp = 24.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(Color.White.copy(alpha = 0.90f))
            .border(1.dp, BaColors.Cyan.copy(alpha = 0.55f), shape),
        content = content,
    )
}

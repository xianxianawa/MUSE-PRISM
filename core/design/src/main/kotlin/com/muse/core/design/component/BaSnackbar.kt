package com.muse.core.design.component

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.dp
import com.muse.core.design.BaColors
import com.muse.core.design.MuseSpacing

/**
 * BA 风格 Snackbar 宿主：把 Material3 的 [SnackbarHost] 内容换成 [BaNotice] 卡片
 * （白底 + 左侧细彩条 + 轻阴影），色调由 [tone] 决定。
 *
 * 原先 Search / Discover / OnlineLibrary / CollectionDetail 四个页面各有一份私有实现，
 * 提升为公共组件后根节点（全局播放错误）与各页面共用同一视觉。
 */
@Composable
fun BaSnackbarHost(
    hostState: SnackbarHostState,
    tone: BaNoticeTone,
    modifier: Modifier = Modifier,
) {
    SnackbarHost(hostState = hostState, modifier = modifier) { data ->
        BaNotice(
            text = data.visuals.message,
            tone = tone,
            modifier = Modifier
                .padding(horizontal = MuseSpacing.lg, vertical = MuseSpacing.sm)
                .shadow(8.dp, RoundedCornerShape(6.dp), ambientColor = BaColors.Shadow, spotColor = BaColors.Shadow),
        )
    }
}

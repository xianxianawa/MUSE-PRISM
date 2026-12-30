package com.muse.core.design.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.muse.core.design.BaColors
import com.muse.core.design.MuseSpacing

/** 底部导航项 */
data class MuseNavItem(
    val label: String,
    val icon: ImageVector,
    val route: String,
)

/**
 * 蔚蓝档案风格底部导航栏：浅色半透明白底板 + 顶部青色细线 + 藏青圆体标签 + 黄色选中下划线；
 * 选中项图标垫一块浅蓝圆角底。保持 5 项，热区不小于 44dp。
 */
@Composable
fun MuseBottomNav(
    items: List<MuseNavItem>,
    currentRoute: String,
    onSelect: (MuseNavItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.White.copy(alpha = 0.95f))
            .drawBehind {
                val w = size.width
                // 顶部青色细线 + 上方轻阴影
                drawRect(BaColors.Cyan.copy(alpha = 0.85f), topLeft = Offset(0f, 0f), size = Size(w, 2.dp.toPx()))
                drawRect(BaColors.Shadow.copy(alpha = 0.28f), topLeft = Offset(0f, 2.dp.toPx()), size = Size(w, 2.dp.toPx()))
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(MuseSpacing.bottomBarHeight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { item ->
                val selected = item.route == currentRoute
                val interaction = remember(item.route) { MutableInteractionSource() }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            onClick = { onSelect(item) },
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .background(
                                if (selected) BaColors.Pale else Color.Transparent,
                                RoundedCornerShape(10.dp),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = item.label,
                            tint = if (selected) BaColors.Blue else BaColors.Icon,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = item.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Bold,
                        color = if (selected) BaColors.Navy else BaColors.Muted,
                    )
                    Spacer(Modifier.height(3.dp))
                    Spacer(
                        Modifier
                            .width(22.dp)
                            .height(3.dp)
                            .background(
                                if (selected) BaColors.YellowFill else Color.Transparent,
                                RoundedCornerShape(2.dp),
                            ),
                    )
                }
            }
        }
        // 系统导航栏区域用白底延续（windowInsetsBottomHeight 单独占位，避免 0dp 高度把 padding 吃掉）
        Spacer(Modifier.fillMaxWidth().windowInsetsBottomHeight(WindowInsets.navigationBars))
    }
}

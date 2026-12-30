package com.muse.core.design.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.muse.core.design.BaColors
import com.muse.core.design.MuseSpacing

/**
 * 页面顶栏（蔚蓝档案风格）：白底 + 左侧渐淡三角拼片 + 粗体藏青标题 + 短黄线；
 * 返回键是浅蓝圆角方块里的藏青箭头。
 *
 * @param title 标题
 * @param onBack 非空时显示返回箭头
 * @param subtitle 标题旁的小字（副标题）
 * @param actions 右侧动作区
 */
@Composable
fun MuseTopBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(MuseSpacing.topBarHeight)
            .drawBehind {
                val h = size.height
                val w = size.width
                // 白底
                drawRect(Color.White)
                // 左侧半透明三角拼片（对应 Common_Top_Menu_Bg 的渐淡三角）
                val tri1 = Path().apply {
                    moveTo(0f, 0f); lineTo(118.dp.toPx(), 0f); lineTo(44.dp.toPx(), h); lineTo(0f, h); close()
                }
                drawPath(tri1, BaColors.Cyan.copy(alpha = 0.26f))
                val tri2 = Path().apply {
                    moveTo(104.dp.toPx(), 0f); lineTo(196.dp.toPx(), 0f); lineTo(122.dp.toPx(), h); lineTo(30.dp.toPx(), h); close()
                }
                drawPath(tri2, BaColors.Cyan.copy(alpha = 0.14f))
                // 下沿：青色细线 + 轻阴影
                drawRect(BaColors.Cyan.copy(alpha = 0.65f), topLeft = Offset(0f, h - 2.dp.toPx()), size = Size(w, 2.dp.toPx()))
                drawRect(BaColors.Shadow.copy(alpha = 0.30f), topLeft = Offset(0f, h), size = Size(w, 2.dp.toPx()))
            }
            .padding(horizontal = MuseSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            BaIconButton(
                onClick = onBack,
                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "返回",
            )
        } else {
            Spacer(Modifier.width(MuseSpacing.sm))
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = MuseSpacing.sm),
            verticalArrangement = Arrangement.Center,
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = BaColors.Navy,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (subtitle != null) {
                    Spacer(Modifier.width(MuseSpacing.sm))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = BaColors.Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 2.dp),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            // 标题下的短黄线（BA 的黄色强调线）
            Spacer(
                Modifier
                    .width(30.dp)
                    .height(3.dp)
                    .background(BaColors.YellowFill, RoundedCornerShape(2.dp)),
            )
        }
        actions()
    }
}

package com.muse.core.design.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.muse.core.design.BaColors

/**
 * 蔚蓝档案图标底座（ba-frontend-style navigation.md「图标学风格」）：
 * 蓝白分区亮面 + 藏青 / 灰蓝细描边 + 顶部高光 + 底部纸片厚度阴影。
 *
 * 所有图标按钮（顶栏圆钮、播放控制、底栏图标）统一挂这一层，
 * 让 Material 单色图标获得 BA 的「亮面 + 描边 + 高光 + 轻投影」层次。
 *
 * @param fill 主体填充（按钮只允许青蓝 / 浅蓝 / 白 / 黄）
 * @param shape 底座形状
 * @param active 选中态：描边换品牌蓝并加粗，亮面换青蓝
 * @param shadow 是否画底部纸片厚度阴影
 * @param highlight 顶部高光带强度（0 = 不画）
 */
fun Modifier.baIconChrome(
    fill: Color,
    shape: Shape,
    active: Boolean = false,
    enabled: Boolean = true,
    shadow: Boolean = true,
    highlight: Float = 0.22f,
): Modifier = drawBehind {
    val h = size.height
    val outline = shape.createOutline(size, layoutDirection, this)
    // 底部纸片厚度：藏青 20%，向下偏 2dp
    if (shadow && enabled) {
        translate(0f, 2.dp.toPx()) { drawOutline(outline, BaColors.Shadow) }
    }
    drawOutline(outline, fill)
    // 顶部渐变高光（上白下透明），对应 CSS 的亮面
    if (enabled && highlight > 0f) {
        clipPath(androidx.compose.ui.graphics.Path().apply { addOutline(outline) }) {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        (if (active) BaColors.Cyan else Color.White).copy(alpha = highlight),
                        Color.White.copy(alpha = highlight * 0.15f),
                        Color.Transparent,
                    ),
                    startY = 0f,
                    endY = h * 0.55f,
                ),
            )
        }
    }
    val strokeColor = when {
        !enabled -> BaColors.DisabledBg
        active -> BaColors.Blue
        else -> BaColors.LineStrong
    }
    drawOutline(
        outline,
        strokeColor,
        style = Stroke(width = if (active) 1.5.dp.toPx() else 1.dp.toPx()),
    )
}

/**
 * BA 图标字形：主图标下叠一层白色微偏移副本（只露上半），
 * 制造亮面浮起感；active 时图标换品牌蓝。
 */
@Composable
fun BaGlyph(
    icon: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    tint: Color = BaColors.Navy,
    enabled: Boolean = true,
    active: Boolean = false,
) {
    val painter = rememberVectorPainter(icon)
    val color = when {
        !enabled -> BaColors.DisabledText
        active -> BaColors.Blue
        else -> tint
    }
    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        if (enabled) {
            Icon(
                painter = painter,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.55f),
                modifier = Modifier
                    .fillMaxSize()
                    .offset(x = 0.5.dp, y = (-0.5).dp)
                    .drawWithContent {
                        // 只露上半 45%：用 clipRect 后再画原内容
                        val scope = this
                        clipRect(top = 0f, bottom = scope.size.height * 0.45f) {
                            scope.drawContent()
                        }
                    },
            )
        }
        Icon(
            painter = painter,
            contentDescription = contentDescription,
            tint = color,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

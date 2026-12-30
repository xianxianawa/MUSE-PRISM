package com.muse.core.design.component

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.muse.core.design.BaColors
import com.muse.core.design.BaMotion
import com.muse.core.design.LocalReduceMotion

/**
 * 蔚蓝档案风格页面底：浅蓝渐变 + 淡网格 + 交点十字 + 细点 + 宽斜向亮带；
 * 两层几何亮层以 1.25s 往返呼吸（0.2 ↔ 0.5 不透明度），只动背景、不带动正文。
 * 开启「减少动效」时停在静态状态。
 */
@Composable
fun BaBackground(
    modifier: Modifier = Modifier,
    /** false 时背景停在静态状态且不重绘（例如开屏动画覆盖在上面时，把帧预算让给开屏） */
    animate: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    Box(modifier.fillMaxSize()) {
        BaBackdrop(modifier = Modifier.matchParentSize(), animate = animate && !reduceMotion)
        content()
    }
}

/** 纯背景绘制（也可单独放在页面上当底纹） */
@Composable
fun BaBackdrop(
    modifier: Modifier = Modifier,
    animate: Boolean = true,
) {
    val transition = rememberInfiniteTransition(label = "ba-background")
    val breatheA = transition.animateFloat(
        initialValue = 0.2f,
        targetValue = 0.5f,
        animationSpec = infiniteRepeatable(
            animation = tween(BaMotion.BREATHE_PERIOD_MS, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "layerA",
    )
    val breatheB = transition.animateFloat(
        initialValue = 0.5f,
        targetValue = 0.2f,
        animationSpec = infiniteRepeatable(
            animation = tween(BaMotion.BREATHE_PERIOD_MS, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "layerB",
    )

    Canvas(modifier = modifier.fillMaxSize()) {
        // 动画值只在绘制阶段读取：不会触发重组；animate=false 时完全不读取 → 不会因呼吸而重绘
        val alphaA = if (animate) breatheA.value else 0.2f
        val alphaB = if (animate) breatheB.value else 0.5f
        drawSkyBase()
        drawGridAndMarks()
        drawLightLayers(alphaA, alphaB)
    }
}

private fun DrawScope.drawSkyBase() {
    val w = size.width
    val h = size.height
    // 浅蓝渐变：顶部天蓝 → 中部浅蓝 → 底部近白
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(
                Color(0xFFA9D9F2),
                Color(0xFFCDE9F9),
                BaColors.Sky,
                Color(0xFFF3FAFF),
            ),
            startY = 0f,
            endY = h,
        ),
        size = size,
    )
    // 底部一点粉白暖光（对应 Scenario_Bg 的粉白渐变）
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(Color.Transparent, Color(0x33FFF1F7)),
            startY = h * 0.68f,
            endY = h,
        ),
        topLeft = Offset(0f, h * 0.68f),
        size = Size(w, h * 0.32f),
    )
}

private fun DrawScope.drawGridAndMarks() {
    val w = size.width
    val h = size.height
    val cell = 46.dp.toPx()
    val gridColor = Color.White.copy(alpha = 0.42f)
    val lineW = 1.dp.toPx()
    var x = 0f
    while (x <= w + cell) {
        drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = lineW)
        x += cell
    }
    var y = 0f
    while (y <= h + cell) {
        drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = lineW)
        y += cell
    }
    // 交点十字 + 格子中心细点（与原背景的装饰一致，只做点缀）
    val cross = 4.dp.toPx()
    val crossColor = Color.White.copy(alpha = 0.78f)
    val crossW = 1.2.dp.toPx()
    var gy = 0f
    var row = 0
    while (gy <= h + cell) {
        var gx = 0f
        while (gx <= w + cell) {
            if ((row % 2 == 0)) {
                drawLine(crossColor, Offset(gx - cross, gy), Offset(gx + cross, gy), strokeWidth = crossW)
                drawLine(crossColor, Offset(gx, gy - cross), Offset(gx, gy + cross), strokeWidth = crossW)
            }
            drawCircle(
                color = Color.White.copy(alpha = 0.55f),
                radius = 1.3.dp.toPx(),
                center = Offset(gx + cell / 2f, gy + cell / 2f),
            )
            gx += cell
        }
        gy += cell
        row++
    }
}

private fun DrawScope.drawLightLayers(alphaA: Float, alphaB: Float) {
    val w = size.width
    val h = size.height
    // 层 A：宽斜向亮带（右下 → 左上倾斜的白色光带）
    val bandA = Path().apply {
        moveTo(w * 0.46f, 0f)
        lineTo(w * 0.68f, 0f)
        lineTo(w * 0.30f, h)
        lineTo(w * 0.08f, h)
        close()
    }
    drawPath(bandA, Color.White.copy(alpha = alphaA))

    val bandB = Path().apply {
        moveTo(w * 0.86f, 0f)
        lineTo(w * 0.97f, 0f)
        lineTo(w * 0.60f, h)
        lineTo(w * 0.49f, h)
        close()
    }
    drawPath(bandB, Color.White.copy(alpha = alphaA * 0.7f))

    // 层 B：大块几何亮面（反向呼吸的三角拼片）
    val shardTopRight = Path().apply {
        moveTo(w * 0.62f, 0f)
        lineTo(w, 0f)
        lineTo(w, h * 0.42f)
        close()
    }
    drawPath(shardTopRight, Color.White.copy(alpha = alphaB * 0.85f))

    val shardBottomLeft = Path().apply {
        moveTo(0f, h * 0.58f)
        lineTo(w * 0.34f, h)
        lineTo(0f, h)
        close()
    }
    drawPath(shardBottomLeft, Color.White.copy(alpha = alphaB * 0.7f))

    // 细描边三角：增加几何明暗纹理的层次
    val outlineTri = Path().apply {
        moveTo(w * 0.72f, h * 0.10f)
        lineTo(w * 0.94f, h * 0.10f)
        lineTo(w * 0.83f, h * 0.26f)
        close()
    }
    drawPath(
        outlineTri,
        Color.White.copy(alpha = alphaB * 0.9f),
        style = Stroke(width = 1.5.dp.toPx()),
    )
}

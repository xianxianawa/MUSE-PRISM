package com.muse.core.design.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import com.muse.core.design.BaColors
import com.muse.core.design.LocalReduceMotion
import com.muse.core.design.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 蔚蓝档案风格开屏动画（参考 SoraTune 演示的三段式开场，用 MUSE 自己的光环标题标志 + Arona 浅蓝配色）：
 *  1) 0–460ms 三角碎片从四周聚向中心，斜向蓝色幕布从 #EAF4FB 淡入（与系统启动底色无缝衔接）；
 *  2) 160–960ms 光环徽标 + MUSE 字标 + 黄钻 + 7 根均衡器小柱 + 副标 + 黄色加载条；
 *  3) 960–1400ms 整块幕布纵向压扁到中线（easeInOutQuart）露出 App，中线白色闪光。
 * 总时长 1.4s（参考演示 1.83s）：应用内容延迟到开屏动画背后挂载后，静态底色很短，动态部分要看得清。
 * 点击可跳过直接进入退场；开启「减少动效」时不播放。
 *
 * 注意：动画值（[elapsed]）只在绘制 / 图层阶段读取，不触发每帧重组；副标文本只测量一次。
 */
@Composable
fun BaSplashScreen(
    modifier: Modifier = Modifier,
    onFinished: () -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    val logo = ImageBitmap.imageResource(R.drawable.muse_logo)
    val textMeasurer = rememberTextMeasurer()
    val onFinishedState = rememberUpdatedState(onFinished)
    val subLayout: TextLayoutResult = remember(textMeasurer) {
        textMeasurer.measure(
            "YOUR MUSIC. YOUR SPACE.",
            TextStyle(
                color = BaColors.Ink,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.4.sp,
            ),
        )
    }

    val elapsed = remember { mutableFloatStateOf(0f) }
    var skipRequested by remember { mutableStateOf(false) }

    // 减少动效：不播开场，直接结束
    LaunchedEffect(reduceMotion) {
        if (reduceMotion) onFinishedState.value()
    }

    LaunchedEffect(Unit) {
        if (reduceMotion) return@LaunchedEffect
        var startNanos = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            var ms = (now - startNanos) / 1_000_000f
            if (skipRequested && ms < CURTAIN_END_MS) {
                // 跳过：把起点前移，使时间直接落到退场阶段
                startNanos -= ((CURTAIN_END_MS - ms) * 1_000_000f).toLong()
                ms = CURTAIN_END_MS
            }
            elapsed.floatValue = ms.coerceAtMost(TOTAL_MS)
            if (ms >= TOTAL_MS) {
                onFinishedState.value()
                break
            }
        }
    }

    if (reduceMotion) return

    Box(
        modifier = modifier
            .fillMaxSize()
            // 退场：以屏幕中线为轴纵向压扁（在图层阶段读 elapsed，不触发重组）
            .graphicsLayer {
                val ms = elapsed.floatValue
                val exit = easeInOutQuart(clamp01((ms - CURTAIN_END_MS) / EXIT_MS))
                scaleY = (1f - exit).coerceAtLeast(0.002f)
                transformOrigin = TransformOrigin(0.5f, 0.5f)
            }
            .pointerInput(Unit) {
                detectTapGestures(onTap = { skipRequested = true })
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawSplashFrame(elapsed.floatValue, logo, subLayout)
        }
    }
}

private const val TOTAL_MS = 1400f
private const val GATHER_MS = 460f
private const val CURTAIN_END_MS = 960f
private const val EXIT_MS = 440f

private fun clamp01(v: Float): Float = v.coerceIn(0f, 1f)

private fun easeOutCubic(t: Float): Float {
    val u = 1f - t
    return 1f - u * u * u
}

private fun easeInOutQuart(t: Float): Float =
    if (t < 0.5f) 8f * t * t * t * t else 1f - (-2f * t + 2f).let { it * it * it * it } / 2f

private fun DrawScope.drawSplashFrame(ms: Float, logo: ImageBitmap, subLayout: TextLayoutResult) {
    val w = size.width
    val h = size.height
    val cx = w / 2f
    val cy = h / 2f
    val px = density // 1dp 的像素数
    fun d(v: Float): Float = v * px

    val pGather = clamp01(ms / GATHER_MS)
    val pCurtain = clamp01((ms - GATHER_MS) / (CURTAIN_END_MS - GATHER_MS))
    val pExit = clamp01((ms - CURTAIN_END_MS) / EXIT_MS)

    // —— 0) 不透明起始底：与系统启动窗口 / 系统开屏背景同色（#EAF4FB），保证冷启动第一帧无缝 ——
    drawRect(BaColors.Sky)

    // —— 1) 幕布底：浅蓝 → 青蓝 → 品牌蓝斜向渐变 + 斜向网格线 ——
    val bgAlpha = if (pGather < 0.72f) clamp01(pGather / 0.72f) else 1f
    if (bgAlpha > 0.001f) {
        drawRect(
            brush = Brush.linearGradient(
                0f to Color(0xFFEAF4FF),
                0.55f to BaColors.Cyan,
                1f to BaColors.Blue,
                start = Offset(0f, 0f),
                end = Offset(w, h),
            ),
            alpha = bgAlpha,
        )
        val step = d(36f)
        val slope = 0.45f
        var x = -h
        while (x < w + h) {
            drawLine(
                color = Color.White.copy(alpha = 0.45f * bgAlpha),
                start = Offset(x, 0f),
                end = Offset(x + h * slope, h),
                strokeWidth = 1f * px,
            )
            x += step
        }
    }

    // —— 2) 24 枚三角碎片从四周聚向中心（确定性伪随机，逐次一致）——
    val maxR = hypot(w, h) * 0.58f
    for (i in 0 until 24) {
        val ang = (PI * 2.0 * i / 24.0).toFloat() + ((i * 37) % 13) * 0.04f
        val dist = 0.72f + ((i * 19) % 10) * 0.06f
        val sizeDp = 22f + ((i * 17) % 18) * 1.8f
        val rot0 = ((i * 53) % 360) * (PI.toFloat() / 180f)
        val delay = (i % 6) * 0.035f
        val local = clamp01((pGather - delay) / (1f - delay))
        if (local <= 0f) continue
        val e = easeOutCubic(local)
        val r = maxR * dist * (1f - e * 0.95f)
        val sx = cx + cos(ang) * r
        val sy = cy + sin(ang) * r
        val alpha = if (pGather < 0.88f) clamp01(local * 1.4f) else clamp01(1f - (pGather - 0.88f) / 0.12f)
        if (alpha <= 0.01f) continue
        val base = when (i % 3) {
            0 -> Color(0xE672DAFF) // 青蓝
            1 -> Color(0xD1128AFA) // 品牌蓝
            else -> Color(0xD9FFFFFF) // 白
        }
        val sz = d(sizeDp) * (1.25f - e * 0.35f)
        rotate(degrees = Math.toDegrees((rot0 + e * 1.3f).toDouble()).toFloat(), pivot = Offset(sx, sy)) {
            val path = Path().apply {
                moveTo(sx, sy - sz)
                lineTo(sx + sz * 0.9f, sy + sz * 0.72f)
                lineTo(sx - sz * 0.9f, sy + sz * 0.72f)
                close()
            }
            drawPath(path, base.copy(alpha = base.alpha * alpha))
        }
    }

    // —— 3) 徽标幕布：光环椭圆 + 旋转虚线环 + 斜向十字光 + MUSE 字标 + 黄钻 + 均衡器 + 副标 + 加载条 ——
    val emblemAlpha = when {
        ms < 160f -> 0f
        ms < 420f -> clamp01((ms - 160f) / 260f)
        else -> 1f
    }
    if (emblemAlpha > 0.01f) {
        val pop = 0.82f + 0.18f * easeOutCubic(clamp01((ms - 160f) / 440f))
        val haloW = min(w * 0.78f, d(250f))
        val ecy = cy - d(12f)
        val center = Offset(cx, ecy)
        scale(pop, pop, pivot = center) {
            // 背后光环椭圆（白 + 青蓝双层描边）
            rotate(degrees = -0.22f * 180f / PI.toFloat(), pivot = center) {
                val rx = haloW * 0.44f
                val ry = haloW * 0.15f
                val tl = Offset(cx - rx, ecy - ry)
                val os = Size(rx * 2f, ry * 2f)
                drawOval(Color.White.copy(alpha = emblemAlpha), tl, os, style = Stroke(d(7f)))
                drawOval(BaColors.Cyan.copy(alpha = emblemAlpha), tl, os, style = Stroke(d(4f)))
            }
            // 旋转虚线外环
            rotate(degrees = Math.toDegrees((pCurtain * 1.4f - 0.3f).toDouble()).toFloat(), pivot = center) {
                drawCircle(
                    color = BaColors.Ink.copy(alpha = 0.22f * emblemAlpha),
                    radius = haloW * 0.37f,
                    center = center,
                    style = Stroke(
                        width = d(2f),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(d(14f), d(8f)), 0f),
                    ),
                )
            }
            // 斜向十字光
            drawLine(
                color = BaColors.Blue.copy(alpha = emblemAlpha),
                start = Offset(cx - haloW * 0.56f, ecy + d(20f)),
                end = Offset(cx + haloW * 0.56f, ecy - d(24f)),
                strokeWidth = d(2.8f),
            )
            drawLine(
                color = Color.White.copy(alpha = emblemAlpha),
                start = Offset(cx + d(18f), ecy - haloW * 0.3f),
                end = Offset(cx - d(18f), ecy + haloW * 0.3f),
                strokeWidth = d(3f),
            )
            // MUSE 主标题标志（我们自己的光环 logo 图）
            val logoW = min(w * 0.66f, d(258f))
            val logoH = logoW * logo.height / logo.width
            drawImage(
                image = logo,
                dstOffset = IntOffset((cx - logoW / 2f).roundToInt(), (ecy - logoH / 2f).roundToInt()),
                dstSize = IntSize(logoW.roundToInt(), logoH.roundToInt()),
                alpha = emblemAlpha,
                filterQuality = FilterQuality.Medium,
            )
            // 黄色菱形点缀
            val dx = cx + haloW * 0.42f
            val dy = ecy - haloW * 0.18f
            rotate(45f, pivot = Offset(dx, dy)) {
                drawRect(
                    color = BaColors.YellowFill.copy(alpha = emblemAlpha),
                    topLeft = Offset(dx - d(5f), dy - d(5f)),
                    size = Size(d(10f), d(10f)),
                )
            }
            // 均衡器 7 根小柱（中间黄色、其余藏青，随 ms 起伏）——放在 MUSE 字标与副标下方，不压字
            for (i in 0 until 7) {
                val bx = cx + (i - 3f) * d(11f)
                val bh = (6f + abs(sin(ms * 0.012f + i * 0.9f)) * 14f) * px
                val color = if (i == 3) BaColors.YellowFill else BaColors.Ink
                drawRoundRect(
                    color = color.copy(alpha = emblemAlpha),
                    topLeft = Offset(bx - d(2.5f), ecy + d(100f) - bh / 2f),
                    size = Size(d(5f), bh),
                    cornerRadius = CornerRadius(d(2f), d(2f)),
                )
            }
        }
        // 副标（布局只测量一次，每帧只改 alpha）
        drawText(
            textLayoutResult = subLayout,
            topLeft = Offset(cx - subLayout.size.width / 2f, ecy + d(74f) - subLayout.size.height / 2f),
            alpha = emblemAlpha.coerceIn(0f, 1f),
        )
        // 黄色加载条
        val lbW = min(w * 0.56f, d(172f))
        val prog = clamp01(ms / CURTAIN_END_MS)
        drawRect(
            color = Color.White.copy(alpha = 0.65f * emblemAlpha),
            topLeft = Offset(cx - lbW / 2f, ecy + d(118f)),
            size = Size(lbW, d(5f)),
        )
        drawRect(
            color = BaColors.YellowFill.copy(alpha = emblemAlpha),
            topLeft = Offset(cx - lbW / 2f, ecy + d(118f)),
            size = Size(lbW * prog, d(5f)),
        )
    }

    // —— 4) 退场中线白色闪光 ——
    if (pExit > 0f) {
        drawRect(
            color = Color.White.copy(alpha = (sin(pExit * PI.toFloat()) * 0.9f).coerceIn(0f, 1f)),
            topLeft = Offset(0f, cy - d(6f)),
            size = Size(w, d(12f)),
        )
    }
}

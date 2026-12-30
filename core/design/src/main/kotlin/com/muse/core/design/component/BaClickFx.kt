package com.muse.core.design.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import com.muse.core.design.BaColors
import com.muse.core.design.LocalReduceMotion
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * BA 风格点击光效（参考 SoraTune 演示的 click FX / ba-click-fx 粒子的原创重实现）：
 * 任意位置按下 → 青蓝外环 + 白色内环扩散（带一层柔光）+ 6 枚三角 / 十字粒子向四周飞散（黄 / 青蓝 / 深蓝），
 * 约 0.4~0.6s 淡出。纯 Canvas 绘制，不消费触摸事件，不会挡住按钮点击。
 *
 * 用法：把页面内容包进 [BaClickFxBox]（或放在根壳层包住整个应用）；它作为父节点在 Initial 阶段观察
 * 所有按下事件，光效画在内容上层、位于所有子内容之上。
 * 开启「减少动效」时自动关闭。
 */
@Composable
fun BaClickFxBox(
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    val active = enabled && !reduceMotion
    val density = LocalDensity.current.density
    val state = remember { BaClickFxState() }

    // 帧循环：只在有粒子时推进；粒子清空后停在 withFrameNanos 等下一帧（不空转重绘）
    LaunchedEffect(active) {
        if (!active) {
            state.clear()
            return@LaunchedEffect
        }
        var last = 0L
        while (true) {
            val now = withFrameNanos { it }
            if (state.particles.isEmpty()) {
                last = 0L
                continue
            }
            val dtMs = if (last == 0L) 16.667f else ((now - last) / 1_000_000f).coerceIn(1f, 50f)
            last = now
            state.advance(dtMs, density)
        }
    }

    Box(
        modifier = modifier.then(
            if (active) {
                Modifier.pointerInput(density) {
                    // Initial 阶段观察：先于子节点收到事件，但完全不消费，按钮/列表照常响应
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            for (change in event.changes) {
                                if (change.pressed && !change.previousPressed) {
                                    state.spawn(change.position.x, change.position.y, density)
                                }
                            }
                        }
                    }
                }
            } else {
                Modifier
            },
        ),
    ) {
        content()
        if (active) {
            Canvas(Modifier.matchParentSize()) {
                val tick = state.tick // 订阅帧计数，触发重绘
                if (tick >= 0) state.draw(this)
            }
        }
    }
}

private enum class FxKind { Ring, Tri, Cross }

private class FxParticle(
    val kind: FxKind,
    var x: Float,
    var y: Float,
    var vx: Float = 0f,
    var vy: Float = 0f,
    var r: Float = 0f,
    val maxR: Float = 0f,
    var rot: Float = 0f,
    var vrot: Float = 0f,
    var size: Float = 0f,
    var alpha: Float = 1f,
    var life: Float = 0f,
    val maxLife: Float = 1f,
    val color: Color,
    val lineWidth: Float = 0f,
)

private class BaClickFxState {
    val particles = ArrayList<FxParticle>(48)
    var tick by mutableIntStateOf(0)
    private val random = Random(System.nanoTime())

    fun clear() {
        particles.clear()
        tick++
    }

    /** 一次按下：双环 + 柔光 + 6 枚飞散粒子；尺寸按像素（density）换算，逻辑对应演示里的 60fps 参数 */
    fun spawn(x: Float, y: Float, d: Float) {
        val main = BaColors.Cyan
        val deep = BaColors.Blue
        particles += FxParticle(
            kind = FxKind.Ring, x = x, y = y,
            r = 4f * d, maxR = 46f * d, alpha = 0.9f,
            color = main, lineWidth = 3f * d,
        )
        particles += FxParticle(
            kind = FxKind.Ring, x = x, y = y,
            r = 2f * d, maxR = 30f * d, alpha = 0.75f,
            color = Color.White, lineWidth = 2f * d,
        )
        for (i in 0 until 6) {
            val ang = (PI * 2.0 * i / 6.0).toFloat() + (random.nextFloat() - 0.5f) * 0.5f
            val spd = (2.0f + random.nextFloat() * 2.8f) * d
            particles += FxParticle(
                kind = if (i % 2 == 0) FxKind.Tri else FxKind.Cross,
                x = x, y = y,
                vx = cos(ang) * spd,
                vy = sin(ang) * spd,
                rot = random.nextFloat() * PI.toFloat(),
                vrot = (random.nextFloat() - 0.5f) * 0.25f,
                size = (5f + random.nextFloat() * 5f) * d,
                maxLife = 24f + random.nextFloat() * 14f,
                color = when {
                    i % 3 == 0 -> BaColors.YellowFill
                    i % 2 == 0 -> main
                    else -> deep
                },
                lineWidth = 3f * d,
            )
        }
        tick++
    }

    /** 按真实帧间隔推进（以 60fps 一帧为单位换算，慢帧/高刷屏速度一致） */
    fun advance(dtMs: Float, @Suppress("UNUSED_PARAMETER") d: Float) {
        val k = (dtMs / 16.667f).coerceIn(0.1f, 3f)
        val damp = 0.92f.pow(k)
        val it = particles.iterator()
        while (it.hasNext()) {
            val p = it.next()
            if (p.kind == FxKind.Ring) {
                p.r += (p.maxR - p.r) * (1f - 0.81f.pow(k))
                p.alpha -= 0.048f * k
                if (p.alpha <= 0.02f) it.remove()
            } else {
                p.life += k
                p.x += p.vx * k
                p.y += p.vy * k
                p.vx *= damp
                p.vy *= damp
                p.rot += p.vrot * k
                p.alpha = 1f - p.life / p.maxLife
                if (p.life >= p.maxLife) it.remove()
            }
        }
        tick++
    }

    fun draw(scope: DrawScope) = with(scope) {
        for (p in particles) {
            val a = p.alpha.coerceIn(0f, 1f)
            if (a <= 0.01f) continue
            when (p.kind) {
                FxKind.Ring -> {
                    // 青蓝外环带一层径向柔光（演示里是纯环，这里加一点「光效」氛围）
                    if (p.color == BaColors.Cyan) {
                        val glowR = p.maxR * 1.25f
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(p.color.copy(alpha = a * 0.32f), Color.Transparent),
                                center = Offset(p.x, p.y),
                                radius = glowR,
                            ),
                            radius = glowR,
                            center = Offset(p.x, p.y),
                        )
                    }
                    drawCircle(
                        color = p.color.copy(alpha = a),
                        radius = p.r.coerceAtLeast(0.5f),
                        center = Offset(p.x, p.y),
                        style = Stroke(width = p.lineWidth),
                    )
                }
                FxKind.Tri -> {
                    rotate(degrees = Math.toDegrees(p.rot.toDouble()).toFloat(), pivot = Offset(p.x, p.y)) {
                        val s = p.size
                        val path = Path().apply {
                            moveTo(p.x, p.y - s)
                            lineTo(p.x + s * 0.85f, p.y + s * 0.65f)
                            lineTo(p.x - s * 0.85f, p.y + s * 0.65f)
                            close()
                        }
                        drawPath(path, p.color.copy(alpha = a))
                    }
                }
                FxKind.Cross -> {
                    rotate(degrees = Math.toDegrees(p.rot.toDouble()).toFloat(), pivot = Offset(p.x, p.y)) {
                        val s = p.size
                        val t = p.lineWidth // 十字臂粗 3dp
                        drawRect(
                            color = p.color.copy(alpha = a),
                            topLeft = Offset(p.x - s, p.y - t / 2f),
                            size = Size(s * 2f, t),
                        )
                        drawRect(
                            color = p.color.copy(alpha = a),
                            topLeft = Offset(p.x - t / 2f, p.y - s),
                            size = Size(t, s * 2f),
                        )
                    }
                }
            }
        }
    }
}

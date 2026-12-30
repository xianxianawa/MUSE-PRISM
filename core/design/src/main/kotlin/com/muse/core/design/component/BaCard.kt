package com.muse.core.design.component

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.muse.core.design.BaColors
import com.muse.core.design.MuseSpacing
import com.muse.core.design.R

/**
 * BA 风格白卡（全 app 统一为播放页封面大方块同款）：左右斜切的白色平行四边形 +
 * 纸片投影 + 左侧青蓝粗斜边 + 左下浅蓝三角足部 + 右侧渐淡三角拼片。
 * 正文正立，装饰只在背景层。用于列表条目 / 普通面板 / 网格卡。
 * 强调型入口用 [BaSlantCard]（更大斜切角）。
 */
@Composable
fun BaCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    accent: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(start = 26.dp, end = 22.dp, top = 14.dp, bottom = 14.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .drawBehind {
                val sl = 14.dp.toPx()
                val w = size.width
                val h = size.height
                fun shape(dy: Float) = Path().apply {
                    moveTo(sl, dy); lineTo(w, dy); lineTo(w - sl, h + dy); lineTo(0f, h + dy); close()
                }
                // 纸片投影：向下偏 4dp
                drawPath(shape(4.dp.toPx()), BaColors.Shadow)
                // 白底
                val face = shape(0f)
                drawPath(face, BaColors.Paper)
                if (accent) {
                    clipPath(face) {
                        // 左下浅蓝三角足部
                        val foot = Path().apply {
                            moveTo(0f, h); lineTo(48.dp.toPx(), h); lineTo(0f, h - 36.dp.toPx()); close()
                        }
                        drawPath(foot, Color(0xFFA8E9FC))
                        // 右侧渐淡三角拼片
                        val t1 = Path().apply {
                            moveTo(w - 84.dp.toPx(), 0f); lineTo(w, 0f); lineTo(w, h); close()
                        }
                        drawPath(t1, BaColors.Cyan.copy(alpha = 0.10f))
                        val t2 = Path().apply {
                            moveTo(w - 40.dp.toPx(), h * 0.3f); lineTo(w - sl, h * 0.1f); lineTo(w - sl, h); close()
                        }
                        drawPath(t2, BaColors.Cyan.copy(alpha = 0.12f))
                    }
                    // 左侧青蓝粗斜边（沿斜边）
                    drawLine(
                        color = BaColors.Cyan,
                        start = Offset(sl - 2.dp.toPx(), 1.dp.toPx()),
                        end = Offset(1.dp.toPx(), h - 1.dp.toPx()),
                        strokeWidth = 6.dp.toPx(),
                    )
                }
                drawPath(face, BaColors.LineSoft, style = Stroke(width = 1.dp.toPx()))
            }
            .padding(contentPadding),
        content = content,
    )
}

/**
 * BA 强调卡：整体斜切的白色平行四边形（左右各斜 [slant]），左侧青蓝粗边 + 左下浅蓝三角 +
 * 右侧渐淡拼片 + 轻阴影。用于顶层入口、精选摘要、强调标题卡（少量使用）。
 */
@Composable
fun BaSlantCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    slant: Dp = 16.dp,
    contentPadding: PaddingValues = PaddingValues(start = 30.dp, end = 30.dp, top = 16.dp, bottom = 16.dp),
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .drawBehind {
                val sl = slant.toPx()
                val w = size.width
                val h = size.height
                fun shape(dy: Float) = Path().apply {
                    moveTo(sl, dy); lineTo(w, dy); lineTo(w - sl, h + dy); lineTo(0f, h + dy); close()
                }
                // 阴影
                drawPath(shape(4.dp.toPx()), BaColors.Navy.copy(alpha = 0.16f))
                // 白底
                drawPath(shape(0f), BaColors.Paper)
                clipPath(shape(0f)) {
                    // 左下浅蓝三角
                    val foot = Path().apply {
                        moveTo(0f, h); lineTo(52.dp.toPx(), h); lineTo(0f, h - 38.dp.toPx()); close()
                    }
                    drawPath(foot, Color(0xFFA8E9FC))
                    // 右侧渐淡三角拼片
                    val t1 = Path().apply {
                        moveTo(w - 84.dp.toPx(), 0f); lineTo(w, 0f); lineTo(w, h); close()
                    }
                    drawPath(t1, BaColors.Cyan.copy(alpha = 0.10f))
                    val t2 = Path().apply {
                        moveTo(w - 40.dp.toPx(), h * 0.3f); lineTo(w - sl, h * 0.1f); lineTo(w - sl, h); close()
                    }
                    drawPath(t2, BaColors.Cyan.copy(alpha = 0.12f))
                }
                // 左边青蓝粗边（沿斜边）
                drawLine(
                    color = BaColors.Cyan,
                    start = Offset(sl - 2.dp.toPx(), 1.dp.toPx()),
                    end = Offset(1.dp.toPx(), h - 1.dp.toPx()),
                    strokeWidth = 6.dp.toPx(),
                )
                drawPath(shape(0f), BaColors.LineSoft, style = Stroke(width = 1.dp.toPx()))
            }
            .padding(contentPadding),
        content = content,
    )
}

/**
 * 程序唯一主标题标志「MUSE」（按 ba-frontend-style 的 bluearchive-logo 生成器算法离线导出：
 * 蓝字 / 光环 / 深字 / 交叉图形，透明 PNG）。只在首页顶层品牌位用一次；页面/弹窗标题不重复套用。
 */
@Composable
fun BaBrandLogo(
    modifier: Modifier = Modifier,
    contentDescription: String = "MUSE",
) {
    Image(
        painter = painterResource(R.drawable.muse_logo),
        contentDescription = contentDescription,
        contentScale = ContentScale.Fit,
        modifier = modifier,
    )
}

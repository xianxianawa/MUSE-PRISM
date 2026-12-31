package com.muse.core.lyrics.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.muse.core.design.BaColors
import com.muse.core.design.LocalLyricsTextStyle
import com.muse.core.design.LocalReduceMotion
import com.muse.core.design.MuseSpacing
import com.muse.core.design.component.BaEmptyState
import com.muse.core.design.component.BaLoading
import com.muse.core.design.component.BaNotice
import com.muse.core.design.component.BaNoticeTone
import com.muse.core.lyrics.LyricsUiState
import com.muse.core.model.LyricLine
import kotlinx.coroutines.delay

/**
 * 歌词渲染器（规范 §九 LyricsRenderer · 蔚蓝档案风格）。
 *
 * - 当前行：白色圆角高亮卡 + 左侧青蓝竖条 + 右上浅蓝三角 + 藏青 ExtraBold 放大字（LocalLyricsTextStyle.current）
 * - 逐字卡拉 OK：当前行按播放进度自左向右扫亮；Enhanced LRC（带 `<mm:ss.xx>` 逐字标签）按词逐字点亮
 * - 其他行：蓝灰 Muted；翻译行：Muted 小字
 * - 当前行自动滚到列表 1/3 处，留出上文
 * - 跳播需要点行尾的 ▶ 按钮（按住该行时出现），整行点按不再直接跳播（用户反馈：误触太多）
 *   当前行不显示 ▶（重唱当前句的需求很少，且会和白卡高亮打架）
 *
 * [onAdjustOffset] / [onResetOffset] 保留在签名里以兼容调用方，但校准控件（−0.5s / +0.5s）已按
 * 用户反馈移除；已保存的偏移仍通过 `document.offsetMs` 生效。
 * 来源条 / 导入 .lrc 同样按用户反馈移除；[onImportLrc] 保留在签名里仅为兼容调用方。
 */
@Composable
@Suppress("UNUSED_PARAMETER")
fun LyricsRenderer(
    state: LyricsUiState,
    positionMs: Long,
    modifier: Modifier = Modifier,
    /** 播放中才做帧级平滑插值（PlayerController 每 500ms 才上报一次进度） */
    isPlaying: Boolean = false,
    onSeekTo: ((Long) -> Unit)? = null,
    onAdjustOffset: ((Long) -> Unit)? = null,
    onResetOffset: (() -> Unit)? = null,
    onImportLrc: (() -> Unit)? = null,
) {
    val doc = state.document
    val reduceMotion = LocalReduceMotion.current
    // 播放中按帧外推位置，让逐字扫光连续；暂停 / 减少动效时直接用上报位置
    val smoothPositionMs = rememberSmoothPosition(positionMs, isPlaying && !reduceMotion)
    val currentIndex = if (state.noLyrics) -1 else doc.currentIndexAt(smoothPositionMs)
    val listState = rememberLazyListState()
    val errorText = state.error
    val adjustedMs = smoothPositionMs - doc.offsetMs

    // 当前行变化时滚动到 1/3 处
    LaunchedEffect(currentIndex, doc.lines.size) {
        if (currentIndex >= 0 && doc.lines.isNotEmpty()) {
            val target = (currentIndex - 3).coerceAtLeast(0)
            if (reduceMotion) listState.scrollToItem(target) else listState.animateScrollToItem(target)
        }
    }

    when {
        state.loading -> CenterBox(modifier = modifier) {
            BaLoading(text = "正在加载歌词…")
        }
        state.noLyrics -> CenterBox(modifier = modifier) {
            EmptyLyricsState()
        }
        errorText != null -> CenterBox(modifier = modifier) {
            BaNotice(
                text = errorText,
                tone = BaNoticeTone.Error,
                modifier = Modifier.padding(horizontal = MuseSpacing.sm),
            )
        }
        else -> LazyColumn(
            state = listState,
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = MuseSpacing.xs,
                end = MuseSpacing.xs,
                top = 120.dp,
                bottom = 120.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(MuseSpacing.sm),
        ) {
            itemsIndexed(doc.lines, key = { i, _ -> i }) { index, line ->
                LyricRow(
                    line = line,
                    isCurrent = index == currentIndex,
                    positionMs = adjustedMs,
                    reduceMotion = reduceMotion,
                    onPlayFromHere = onSeekTo?.let { seek -> { seek(line.startMs + doc.offsetMs) } },
                )
            }
        }
    }
}

/** 空态：BaEmptyState（藏青标题） */
@Composable
private fun EmptyLyricsState() {
    BaEmptyState(
        title = "暂无歌词",
    )
}

/**
 * 歌词行：当前行是 BA 白卡（青蓝竖条 + 右上浅蓝三角），藏青 ExtraBold 放大；
 * 其他行蓝灰 Muted；翻译行统一 Muted 小字。
 * 非当前行按住时右侧淡入一个圆形 ▶，点它才从该句播放；整行点按本身不跳播。
 */
@Composable
private fun LyricRow(
    line: LyricLine,
    isCurrent: Boolean,
    positionMs: Long,
    reduceMotion: Boolean,
    onPlayFromHere: (() -> Unit)?,
) {
    val textStyles = LocalLyricsTextStyle.current
    val color by animateColorAsState(
        targetValue = if (isCurrent) BaColors.Navy else BaColors.Muted,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 180),
        label = "lyric-color",
    )
    val background by animateColorAsState(
        targetValue = if (isCurrent) BaColors.Paper.copy(alpha = 0.94f) else Color.Transparent,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 180),
        label = "lyric-background",
    )
    val rowInteraction = remember { MutableInteractionSource() }
    val rowPressed by rowInteraction.collectIsPressedAsState()
    // 松手后 ▶ 再停留一会儿，让手指抬起后还有机会点到它（否则「按下才出现、抬起就没了」永远点不到）
    var linger by remember { mutableStateOf(false) }
    LaunchedEffect(rowPressed) {
        if (rowPressed) {
            linger = true
        } else {
            delay(PLAY_BUTTON_LINGER_MS)
            linger = false
        }
    }
    // 按住这一行时显示 ▶；松手后停留 PLAY_BUTTON_LINGER_MS 再淡出。平时界面与原来一致。
    val playButtonAlpha by animateFloatAsState(
        targetValue = if ((rowPressed || linger) && !isCurrent && onPlayFromHere != null) 1f else 0f,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 140),
        label = "lyric-play-alpha",
    )
    val shape = RoundedCornerShape(10.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(background)
            .then(
                if (isCurrent) {
                    Modifier.drawBehind {
                        val w = size.width
                        // 左侧青蓝竖条
                        drawRect(
                            color = BaColors.Cyan,
                            topLeft = Offset.Zero,
                            size = Size(4.dp.toPx(), size.height),
                        )
                        // 右上浅蓝三角拼片
                        val tri = Path().apply {
                            moveTo(w - 34.dp.toPx(), 0f)
                            lineTo(w, 0f)
                            lineTo(w, 26.dp.toPx())
                            close()
                        }
                        drawPath(tri, BaColors.Cyan.copy(alpha = 0.16f))
                    }
                } else {
                    Modifier
                },
            )
            .then(
                if (onPlayFromHere != null && !isCurrent) {
                    // 整行 clickable 只为提供 pressed 态让 ▶ 出现；onClick 留空，跳播只走行尾 ▶
                    Modifier.clickable(
                        interactionSource = rowInteraction,
                        indication = null,
                        role = Role.Button,
                        onClick = {},
                    )
                } else {
                    Modifier
                },
            )
            .padding(start = 14.dp, end = 14.dp, top = if (isCurrent) 12.dp else 8.dp, bottom = if (isCurrent) 12.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            if (isCurrent && !reduceMotion) {
                KaraokeLine(
                    line = line,
                    positionMs = positionMs,
                    style = textStyles.current,
                )
            } else {
                Text(
                    text = line.text,
                    style = if (isCurrent) textStyles.current else textStyles.other,
                    color = color,
                    textAlign = TextAlign.Start,
                )
            }
            line.translation?.let { translation ->
                Spacer(Modifier.height(2.dp))
                Text(
                    text = translation,
                    style = textStyles.translation,
                    color = if (isCurrent) BaColors.Muted else BaColors.Muted.copy(alpha = 0.82f),
                    textAlign = TextAlign.Start,
                )
            }
        }
        // 行尾 ▶：按住时淡入；点击才跳播。当前行不显示。
        if (!isCurrent && onPlayFromHere != null) {
            val buttonInteraction = remember { MutableInteractionSource() }
            // 按钮可见时才参与点击（alpha 0 时不拦截触摸）
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .alpha(playButtonAlpha)
                    .clip(CircleShape)
                    .background(BaColors.Cyan.copy(alpha = 0.18f))
                    .clickable(
                        enabled = playButtonAlpha > 0.5f,
                        interactionSource = buttonInteraction,
                        indication = null,
                        role = Role.Button,
                        onClick = onPlayFromHere,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(38.dp)) {
                    val r = size.minDimension / 2f
                    val cx = r + 1.dp.toPx()
                    val cy = r
                    // 藏青实心三角，略向右偏一点视觉居中
                    val tri = Path().apply {
                        val s = r * 0.40f
                        moveTo(cx - s * 0.8f, cy - s)
                        lineTo(cx - s * 0.8f, cy + s)
                        lineTo(cx + s, cy)
                        close()
                    }
                    drawPath(tri, BaColors.Navy)
                }
            }
        }
    }
}

/** 松手后行尾 ▶ 的停留时长：给手指抬起后留出点按钮的时间 */
private const val PLAY_BUTTON_LINGER_MS = 1200L

/**
 * 当前行卡拉 OK：
 * - Enhanced LRC（有 words）：按每个词的 startMs 逐词点亮，未唱的词半透明
 * - 普通 LRC（只有行时间）：按本行持续时间自左向右扫亮（线性裁剪上层深色文字）
 *
 * 思路参考 LyricsX（逐字时间标签）/ Lyrimuse（逐词高亮）；本实现为 Kotlin / Compose 原创。
 */
@Composable
private fun KaraokeLine(
    line: LyricLine,
    positionMs: Long,
    style: TextStyle,
) {
    val words = line.words
    if (!words.isNullOrEmpty()) {
        val sung = BaColors.Navy
        val unsung = BaColors.Navy.copy(alpha = 0.28f)
        val annotated: AnnotatedString = buildAnnotatedString {
            words.forEach { word ->
                withStyle(SpanStyle(color = if (positionMs >= word.startMs) sung else unsung)) {
                    append(word.text)
                }
            }
        }
        Text(
            text = annotated,
            style = style,
            textAlign = TextAlign.Start,
        )
        return
    }

    // 最后一行没有下一行时间：按字数估一个扫光时长（1.5s–4.5s），避免长句永远扫不完
    val fallbackMs = (line.text.length * 160L).coerceIn(1500L, 4500L)
    val endMs = line.endMs?.takeIf { it > line.startMs } ?: (line.startMs + fallbackMs)
    val progress = ((positionMs - line.startMs).toFloat() / (endMs - line.startMs).toFloat())
        .coerceIn(0f, 1f)
    Box {
        Text(
            text = line.text,
            style = style,
            color = BaColors.Navy.copy(alpha = 0.28f),
            textAlign = TextAlign.Start,
        )
        var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
        Text(
            text = line.text,
            style = style,
            color = BaColors.Navy,
            textAlign = TextAlign.Start,
            onTextLayout = { layout = it },
            modifier = Modifier.drawWithContent {
                if (progress >= 1f) {
                    drawContent()
                    return@drawWithContent
                }
                val lr = layout ?: return@drawWithContent
                if (lr.lineCount <= 0) return@drawWithContent
                // 逐行裁剪：一行歌词折成两行时，按「先第一行从左到右、再第二行从左到右」的顺序扫光；
                // 旧实现用整块矩形裁剪，会把上下两行同时从左往右揭开（用户反馈的“上下一起扫”）。
                // 每行按显示宽度分配扫光时长，行内速度一致。
                val widths = (0 until lr.lineCount).map { i ->
                    (lr.getLineRight(i) - lr.getLineLeft(i)).coerceAtLeast(0f)
                }
                val total = widths.sum()
                if (total <= 0f) return@drawWithContent
                var remaining = total * progress
                val clip = Path()
                for (i in 0 until lr.lineCount) {
                    if (remaining <= 0f) break
                    val w = widths[i]
                    if (w > 0f) {
                        val left = lr.getLineLeft(i)
                        val top = lr.getLineTop(i)
                        val bottom = lr.getLineBottom(i)
                        val drawW = remaining.coerceAtMost(w)
                        if (drawW > 0f) clip.addRect(Rect(left, top, left + drawW, bottom))
                    }
                    remaining -= w
                }
                if (clip.isEmpty) return@drawWithContent
                clipPath(clip) { this@drawWithContent.drawContent() }
            },
        )
    }
}

/**
 * 歌词位置帧级平滑：PlayerController 每 500ms 才上报一次 positionMs，直接渲染会让逐字扫光
 * 一格一格跳。播放中用帧时钟在两次上报之间外推（最多 600ms，防止停更时跑飞）；
 * 暂停 / 收到新位置时立刻对齐真实进度。
 */
@Composable
private fun rememberSmoothPosition(positionMs: Long, playing: Boolean): Long {
    var smooth by remember { mutableLongStateOf(positionMs) }
    LaunchedEffect(positionMs, playing) {
        smooth = positionMs
        if (!playing) return@LaunchedEffect
        val base = positionMs
        var frameStart = 0L
        withFrameNanos { frameStart = it }
        while (true) {
            withFrameNanos { now ->
                val elapsedMs = (now - frameStart) / 1_000_000L
                smooth = base + elapsedMs.coerceAtMost(600L)
            }
        }
    }
    return smooth
}

/** 居中占满的容器：加载 / 空态 / 错误提示 */
@Composable
private fun CenterBox(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = MuseSpacing.sm),
        contentAlignment = Alignment.Center,
    ) { content() }
}

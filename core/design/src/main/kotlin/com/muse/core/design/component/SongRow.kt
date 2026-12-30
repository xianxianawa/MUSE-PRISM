package com.muse.core.design.component

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.muse.core.design.BaColors
import com.muse.core.design.LocalReduceMotion
import com.muse.core.design.MuseSizes
import com.muse.core.design.MuseSpacing

/**
 * 歌曲列表行（BA 平直内容条）：白底圆角 + 细描边，当前曲目浅蓝底 + 左侧细青边；
 * 封面 46dp 圆角 + 细描边；右侧可显示来源标签 / 时长 / 正在播放指示。
 *
 * @param isCurrent 是否为当前播放曲目
 * @param isPlaying 当前是否在播放
 * @param badge 来源/模式徽章文案，null 不显示
 * @param badgeKind 徽章类型
 * @param trailing 自定义右侧内容，非空时覆盖徽章/时长/正在播放指示
 * @param index 可选的列表序号（正立等宽数字）
 * @param durationText 可选的时长文本（如 "3:42"）
 * @param onAddToQueue 非空时在行尾显示「加入播放列表」图标按钮（只触发加入队列，不触发行点击）；
 *   为 null 时不显示，行布局与既有视觉完全不变
 */
@Composable
fun SongRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    coverUrl: String? = null,
    isCurrent: Boolean = false,
    isPlaying: Boolean = false,
    badge: String? = null,
    badgeKind: BadgeKind = BadgeKind.SOURCE,
    trailing: (@Composable () -> Unit)? = null,
    index: Int? = null,
    durationText: String? = null,
    onAddToQueue: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MuseSpacing.sm, vertical = 3.dp)
            .heightIn(min = MuseSizes.songRowHeight)
            .clip(shape)
            .background(if (isCurrent) BaColors.Pale else BaColors.Paper.copy(alpha = 0.88f))
            .then(
                if (isCurrent) {
                    Modifier
                        .border(1.dp, BaColors.Cyan.copy(alpha = 0.7f), shape)
                        .drawBehind {
                            drawRoundRect(
                                color = BaColors.Cyan,
                                topLeft = Offset(0f, 0f),
                                size = Size(4.dp.toPx(), size.height),
                                cornerRadius = androidx.compose.ui.geometry.CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                            )
                        }
                } else {
                    Modifier.border(1.dp, BaColors.LineSoft, shape)
                },
            )
            .clickable(onClick = onClick)
            .padding(horizontal = MuseSpacing.sm, vertical = MuseSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (index != null) {
            Text(
                text = index.toString(),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.ExtraBold,
                color = BaColors.Icon,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(26.dp),
            )
        }
        // 封面
        Box(
            modifier = Modifier
                .size(MuseSizes.songRowCover)
                .clip(RoundedCornerShape(6.dp))
                .background(BaColors.Pale)
                .border(1.dp, BaColors.Line, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (coverUrl != null) {
                AsyncImage(
                    model = coverUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = BaColors.Icon,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        // 文字
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = MuseSpacing.md),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = if (isCurrent) BaColors.Navy else BaColors.Ink,
                // 长标题允许换到第二行（BA 规范：高度随内容增长，不剪掉标题），不再一律单行截断
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = BaColors.Muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (badge != null) {
                    Spacer(Modifier.width(6.dp))
                    SourceBadge(text = badge, kind = badgeKind)
                }
            }
        }
        // 右侧：自定义 / 时长 + 正在播放指示
        when {
            trailing != null -> {
                Spacer(Modifier.width(MuseSpacing.xs))
                trailing()
            }
            else -> {
                if (durationText != null) {
                    Spacer(Modifier.width(MuseSpacing.xs))
                    Text(
                        text = durationText,
                        style = MaterialTheme.typography.labelSmall,
                        color = BaColors.Muted,
                    )
                }
                if (isCurrent) {
                    Spacer(Modifier.width(MuseSpacing.sm))
                    NowPlayingIndicator(isPlaying = isPlaying)
                }
            }
        }
        // 行尾轻量「加入播放列表」入口：Ghost 图标钮（无底座/无边框），只触发加入队列，不冒泡到整行点击
        if (onAddToQueue != null) {
            BaIconButton(
                onClick = onAddToQueue,
                icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                contentDescription = "加入播放列表",
                style = BaButtonStyle.Ghost,
                tint = BaColors.Icon,
            )
        }
    }
}

/**
 * 「正在播放」指示：三条青蓝竖线（BA 青蓝渐变点缀）；播放时跳动，暂停或减少动效时静态。
 */
@Composable
fun NowPlayingIndicator(
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = LocalReduceMotion.current
    val animate = isPlaying && !reduceMotion
    val colors = listOf(BaColors.Blue, BaColors.Cyan, BaColors.CyanDeep)

    val transition = rememberInfiniteTransition(label = "nowPlaying")
    val bar0 = transition.animateFloat(
        initialValue = 0.55f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(600, easing = LinearEasing), RepeatMode.Reverse),
        label = "bar0",
    )
    val bar1 = transition.animateFloat(
        initialValue = 1f, targetValue = 0.45f,
        animationSpec = infiniteRepeatable(tween(480, easing = LinearEasing), RepeatMode.Reverse),
        label = "bar1",
    )
    val bar2 = transition.animateFloat(
        initialValue = 0.7f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(720, easing = LinearEasing), RepeatMode.Reverse),
        label = "bar2",
    )
    val heights = if (animate) listOf(bar0.value, bar1.value, bar2.value) else listOf(0.55f, 1f, 0.7f)

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        heights.forEachIndexed { i, h ->
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height((18 * h).dp)
                    .clip(RoundedCornerShape(1.5.dp))
                    .background(colors[i % colors.size]),
            )
        }
    }
}

package com.muse.core.player.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.muse.core.design.BaColors
import com.muse.core.design.BaMotion
import com.muse.core.design.LocalReduceMotion
import com.muse.core.design.MuseSizes
import com.muse.core.design.MuseSpacing
import com.muse.core.design.component.BaButtonStyle
import com.muse.core.design.component.BaIconButton
import com.muse.core.player.PlayerUiState

/**
 * 底部迷你播放条（蔚蓝档案风格）。有曲目时显示；点击主体打开 FullPlayer。
 *
 * 视觉：白色圆角卡片 + 顶部青蓝进度线（自绘）+ 左侧细青边 + 浅色描边圆角封面 +
 * 藏青粗体标题 + 蓝灰副标题（来源平台 / 替代音源提示）+ 青蓝圆形播放钮 + 下一首图标按钮。
 * 总高 64dp（进度线叠在顶部 3dp，不额外占高）。
 *
 * @param providerName 当前曲目来源平台的显示名（ADR-019：在线内容必须可见来源，品牌规范 §5.5）。
 *                     null 时不显示徽章。
 */
@Composable
fun MiniPlayer(
    state: PlayerUiState,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onOpenFull: () -> Unit,
    modifier: Modifier = Modifier,
    providerName: String? = null,
) {
    if (!state.hasTrack) return

    val barShape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
    val barInteraction = remember { MutableInteractionSource() }
    // 副标题沿用原有逻辑：歌手 + 来源平台 / 替代音源提示
    val subtitle = buildString {
        append(state.artist ?: "")
        if (state.isAlternative) append(" · 替代音源")
        else if (providerName != null) append(" · $providerName")
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .shadow(10.dp, barShape, ambientColor = BaColors.Shadow, spotColor = BaColors.Shadow)
            .clip(barShape)
            .background(BaColors.Paper)
            .clickable(
                interactionSource = barInteraction,
                indication = null,
                onClick = onOpenFull,
            )
            .drawBehind {
                // 左侧细青边（BA 内容条）
                drawRect(
                    color = BaColors.Cyan,
                    topLeft = Offset.Zero,
                    size = Size(3.dp.toPx(), size.height),
                )
                // 顶部进度线：浅灰蓝轨道 + 青蓝渐变已播段
                val trackH = 3.dp.toPx()
                drawRect(
                    color = BaColors.SkyDeep,
                    topLeft = Offset.Zero,
                    size = Size(size.width, trackH),
                )
                val fraction = state.progress.coerceIn(0f, 1f)
                if (fraction > 0f) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(BaColors.Cyan, BaColors.CyanDeep),
                            startX = 0f,
                            endX = size.width,
                        ),
                        topLeft = Offset.Zero,
                        size = Size(size.width * fraction, trackH),
                    )
                }
            }
            .height(MuseSpacing.miniPlayerHeight)
            .padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MiniCover(coverUrl = state.coverUrl)

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 10.dp),
        ) {
            Text(
                text = state.title ?: "未知曲目",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                color = BaColors.Navy,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = if (state.isAlternative) BaColors.WarningText else BaColors.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        MiniPlayButton(isPlaying = state.isPlaying, onClick = onTogglePlay)
        BaIconButton(
            onClick = onNext,
            icon = Icons.Rounded.SkipNext,
            contentDescription = "下一首",
            enabled = state.hasNext,
            style = BaButtonStyle.Ghost,
        )
    }
}

/** 迷你条封面：白色 2dp 衬边 + 浅色描边 + 46dp 圆角封面（无封面时浅蓝底 + 音符图标） */
@Composable
private fun MiniCover(
    coverUrl: String?,
    modifier: Modifier = Modifier,
) {
    val outerShape = RoundedCornerShape(11.dp)
    Box(
        modifier = modifier
            .size(50.dp)
            .clip(outerShape)
            .background(BaColors.Paper)
            .border(1.dp, BaColors.Line, outerShape)
            .padding(2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(8.dp))
                .background(BaColors.Pale),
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
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

/** BA 青蓝圆形播放 / 暂停钮：青蓝渐变 + 白色描边 + 轻阴影，按下缩到 0.95（尊重减少动效） */
@Composable
private fun MiniPlayButton(
    isPlaying: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = LocalReduceMotion.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) BaMotion.PRESS_SCALE else 1f,
        animationSpec = tween(BaMotion.PRESS_DURATION_MS, easing = BaMotion.PressEase),
        label = "mini-play-press",
    )
    val shape = CircleShape
    Box(
        modifier = modifier
            .size(44.dp)
            .then(if (reduceMotion) Modifier else Modifier.scale(scale))
            .shadow(4.dp, shape, ambientColor = BaColors.Shadow, spotColor = BaColors.Shadow)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(BaColors.Cyan, BaColors.CyanDeep)))
            .border(2.dp, BaColors.Paper, shape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = if (isPlaying) "暂停" else "播放",
            tint = BaColors.Navy,
            modifier = Modifier
                .size(24.dp)
                .then(if (isPlaying) Modifier else Modifier.offset(x = 1.5.dp)),
        )
    }
}

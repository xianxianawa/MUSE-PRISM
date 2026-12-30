package com.muse.core.player.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.ShuffleOn
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalContext
import android.content.Context
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.media3.common.Player
import coil.compose.AsyncImage
import com.muse.core.design.BaColors
import com.muse.core.design.BaMotion
import com.muse.core.design.MuseSpacing
import com.muse.core.design.LocalReduceMotion
import com.muse.core.design.component.BaBackground
import com.muse.core.design.component.BaButton
import com.muse.core.design.component.BaButtonStyle
import com.muse.core.design.component.BaCard
import com.muse.core.design.component.BaDialog
import com.muse.core.design.component.BaGlyph
import com.muse.core.design.component.BaIconButton
import com.muse.core.design.component.BaNotice
import com.muse.core.design.component.BaNoticeTone
import com.muse.core.design.component.BaSlantCard
import com.muse.core.design.component.BaTag
import com.muse.core.design.component.BaTagStyle
import com.muse.core.design.component.baIconChrome
import com.muse.core.model.QualityOption
import com.muse.core.model.QualityTier
import com.muse.core.player.PlayerUiState
import kotlin.math.abs
import kotlinx.coroutines.delay

/** 进度条圆钮两端留白（= 圆钮最大半径，保证 0% / 100% 不被裁切） */
private val SeekThumbPadding = 11.dp

/** 进度条圆钮半径 */
private val SeekThumbRadius = 9.dp

/**
 * 全屏播放页（蔚蓝档案风格）：BaBackground 浅蓝底 + 斜切白卡大封面 + 藏青大标题 + BaTag 来源 +
 * 自绘 BA 进度条 + 青蓝圆形播放钮；顶栏为 ≡ 菜单（左）、中间留空、🔍 搜索 · ⚙ 设置（右）。
 * 歌词模式由 [lyricsContent] 占满剩余空间，底部仍保留进度与控制。
 *
 * @param lyricsContent 可选歌词内容；非空时顶栏显示封面/歌词切换按钮
 * @param qualityOptions 当前平台的音质档位（来自插件 manifest）；空 = 平台不暴露音质选择
 * @param currentQualityId 当前生效的档位 id；null = 插件默认档
 * @param onSelectQuality 用户选择档位；传 null 恢复默认
 */
@Composable
fun FullPlayer(
    state: PlayerUiState,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleShuffle: () -> Unit,
    /** 「播放器优先」（ADR-031）：顶栏三个入口——菜单 / 搜索 / 设置 */
    onOpenMenu: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    lyricsContent: (@Composable () -> Unit)? = null,
    providerName: String? = null,
    qualityOptions: List<QualityOption> = emptyList(),
    currentQualityId: String? = null,
    onSelectQuality: ((String?) -> Unit)? = null,
    /** 当前平台是否支持红心收藏（favoriteWrite / Rhine mutations.likeSong） */
    favoriteAvailable: Boolean = false,
    isFavorite: Boolean = false,
    favoriteBusy: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
) {
    var showLyrics by remember { mutableStateOf(false) }
    val lyrics = lyricsContent

    // 进度拖动状态：拖动中跟手；松手后短暂停在目标位置，等播放器状态追上，避免回弹闪烁。
    // 以当前曲目为 key，切歌时自动复位。
    var dragFraction by remember(state.currentKey) { mutableStateOf<Float?>(null) }
    var pendingFraction by remember(state.currentKey) { mutableStateOf<Float?>(null) }
    val shownFraction = dragFraction ?: pendingFraction ?: state.progress
    val scrubbing = dragFraction != null || pendingFraction != null
    val displayPositionMs = if (scrubbing && state.durationMs > 0) {
        (shownFraction.coerceIn(0f, 1f) * state.durationMs).toLong()
    } else {
        state.positionMs
    }
    // 播放器进度已追上目标位置 → 交还给 state
    LaunchedEffect(state.progress, pendingFraction) {
        val pending = pendingFraction
        if (pending != null && abs(state.progress - pending) < 0.015f) {
            pendingFraction = null
        }
    }
    // 兜底：播放中 seek 后若 state 迟迟未刷新，短暂保留后回落到真实状态。
    // 暂停时 state 不轮询进度，保留目标位置直到进度刷新 / 切歌 / 重新播放更准确。
    LaunchedEffect(pendingFraction, state.isPlaying) {
        if (pendingFraction != null && state.isPlaying) {
            delay(1000)
            pendingFraction = null
        }
    }
    // 切歌 / 时长未知时清掉拖动残留
    LaunchedEffect(state.durationMs) {
        if (state.durationMs <= 0) {
            dragFraction = null
            pendingFraction = null
        }
    }

    BaBackground(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(top = 6.dp, bottom = 8.dp),
        ) {
            // —— 顶栏：≡ 菜单 / 居中标题 / 🔍 搜索 · ⚙ 设置 ——
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BaIconButton(
                    onClick = onOpenMenu,
                    icon = Icons.Rounded.Menu,
                    contentDescription = "菜单",
                    style = BaButtonStyle.White,
                    tint = BaColors.Navy,
                )
                // 中间留空（按用户反馈不放品牌标志），撑开让左右按钮贴边
                Spacer(Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BaIconButton(
                        onClick = onOpenSearch,
                        icon = Icons.Rounded.Search,
                        contentDescription = "搜索",
                        style = BaButtonStyle.White,
                        tint = BaColors.Navy,
                    )
                    BaIconButton(
                        onClick = onOpenSettings,
                        icon = Icons.Rounded.Settings,
                        contentDescription = "设置",
                        style = BaButtonStyle.White,
                        tint = BaColors.Navy,
                    )
                }
            }

            if (showLyrics && lyrics != null) {
                // 歌词模式：占满剩余空间；点歌词切回封面
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { showLyrics = false },
                ) {
                    lyrics()
                }
            } else {
                // 封面区：BA 强调卡（自适应剩余高度，保证小屏不溢出）；有歌词时点封面切歌词
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val cardSide = minOf(maxWidth, maxHeight).coerceAtLeast(96.dp)
                    CoverCard(
                        coverUrl = state.coverUrl,
                        cardSide = cardSide,
                        onClick = if (lyrics != null) ({ showLyrics = true }) else null,
                    )
                }
                // 曲目信息
            TrackInfo(
                state = state,
                providerName = providerName,
                qualityOptions = qualityOptions,
                currentQualityId = currentQualityId,
                onSelectQuality = onSelectQuality,
                favoriteAvailable = favoriteAvailable,
                isFavorite = isFavorite,
                favoriteBusy = favoriteBusy,
                onToggleFavorite = onToggleFavorite,
            )
            }

            Spacer(Modifier.height(8.dp))

            // —— 底部控制坞：BA 白卡（青边 + 浅蓝三角脚）内放进度条、时间与控制行 ——
            BaCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(start = 22.dp, end = 18.dp, top = 4.dp, bottom = 10.dp),
            ) {
                BaSeekBar(
                    fraction = shownFraction,
                    enabled = state.durationMs > 0,
                    onScrub = { fraction ->
                        pendingFraction = null
                        dragFraction = fraction
                    },
                    onScrubFinished = { fraction ->
                        dragFraction = null
                        pendingFraction = fraction
                        if (state.durationMs > 0) onSeekTo((fraction * state.durationMs).toLong())
                    },
                    onScrubCancelled = { dragFraction = null },
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = formatTime(displayPositionMs),
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = BaColors.Navy,
                    )
                    Text(
                        text = formatTime(state.durationMs),
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = BaColors.Muted,
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlayerIconButton(
                        icon = if (state.shuffle) Icons.Rounded.ShuffleOn else Icons.Rounded.Shuffle,
                        contentDescription = "随机",
                        onClick = onToggleShuffle,
                        active = state.shuffle,
                    )
                    PlayerIconButton(
                        icon = Icons.Rounded.SkipPrevious,
                        contentDescription = "上一首",
                        onClick = onPrevious,
                        enabled = state.hasPrevious,
                        iconSize = 30.dp,
                    )
                    PlayPauseButton(isPlaying = state.isPlaying, onClick = onTogglePlay)
                    PlayerIconButton(
                        icon = Icons.Rounded.SkipNext,
                        contentDescription = "下一首",
                        onClick = onNext,
                        enabled = state.hasNext,
                        iconSize = 30.dp,
                    )
                    PlayerIconButton(
                        icon = when (state.repeatMode) {
                            Player.REPEAT_MODE_ONE -> Icons.Rounded.RepeatOne
                            else -> Icons.Rounded.Repeat
                        },
                        contentDescription = "循环",
                        onClick = onCycleRepeat,
                        active = state.repeatMode != Player.REPEAT_MODE_OFF,
                    )
                    VolumeButton()
                }
            }
        }
    }
}

/**
 * 音量按钮（控制行第 6 个钮）：点击在按钮上方弹出 BA 白卡，卡内是系统媒体音量滑动条；
 * 点卡片外任意处关闭。不再常驻占一行。
 */
@Composable
private fun VolumeButton(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val audioManager = remember {
        context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
    }
    val max = remember { audioManager.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var current by remember { mutableStateOf(audioManager.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)) }
    var open by remember { mutableStateOf(false) }
    // 系统音量可能被硬件键 / 其他 App 改了，回到前台时刷新
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                current = audioManager.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    var dragging by remember { mutableStateOf<Float?>(null) }
    val fraction = dragging ?: (current.toFloat() / max)
    val muted = current <= 0
    // 竖向音量卡固定在按钮上方 8dp：TopCenter 对齐后整体上移卡高 + 间距
    val popupOffset = with(LocalDensity.current) { IntOffset(0, -(VolumeCardHeight + 8.dp).roundToPx()) }
    Box(modifier = modifier) {
        PlayerIconButton(
            icon = if (muted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
            contentDescription = "音量",
            onClick = { open = !open },
            active = open,
        )
        if (open) {
            Popup(
                alignment = Alignment.TopCenter,
                offset = popupOffset,
                onDismissRequest = { open = false },
                properties = PopupProperties(focusable = true),
            ) {
                VolumeCard(
                    fraction = fraction.coerceIn(0f, 1f),
                    onScrub = { f -> dragging = f },
                    onScrubFinished = { f ->
                        dragging = null
                        val v = (f * max).toInt().coerceIn(0, max)
                        audioManager.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, v, 0)
                        current = v
                    },
                    onScrubCancelled = { dragging = null },
                )
            }
        }
    }
}

/** 竖向音量卡高度（与弹出偏移共用，保证卡片正好悬在按钮上方） */
private val VolumeCardHeight = 220.dp

/** 竖向音量卡：BA 斜切白卡，百分比在上、竖向滑动条居中、底部「音量」标签 */
@Composable
private fun VolumeCard(
    fraction: Float,
    onScrub: (Float) -> Unit,
    onScrubFinished: (Float) -> Unit,
    onScrubCancelled: () -> Unit,
) {
    BaCard(
        modifier = Modifier
            .width(104.dp)
            .height(VolumeCardHeight),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "${(fraction * 100).toInt()}%",
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = BaColors.Navy,
                fontWeight = FontWeight.ExtraBold,
            )
            Spacer(Modifier.height(4.dp))
            VerticalVolumeSlider(
                fraction = fraction,
                onScrub = onScrub,
                onScrubFinished = onScrubFinished,
                onScrubCancelled = onScrubCancelled,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "音量",
                style = MaterialTheme.typography.labelSmall,
                color = BaColors.Muted,
            )
        }
    }
}

/** 竖向音量圆钮半径（= 两端留白，保证 0% / 100% 不被裁切） */
private val VolumeThumbRadius = 9.dp
private val VolumeThumbPadding = 11.dp

/** 触摸 y（px）→ 0..1 音量；底部 0、顶部 1 */
private fun volumeFractionAt(y: Float, height: Float, pad: Float): Float {
    val usable = height - pad * 2f
    if (usable <= 0f) return 0f
    return (1f - (y - pad) / usable).coerceIn(0f, 1f)
}

/**
 * 竖向音量滑动条：浅灰蓝轨道 + 青蓝渐变已音量段（自下而上）+ 白色圆钮。
 * 点按 / 上下拖动立即跟手；抬手时经 [onScrubFinished] 回调最终值，由调用方写系统媒体音量。
 */
@Composable
private fun VerticalVolumeSlider(
    fraction: Float,
    onScrub: (Float) -> Unit,
    onScrubFinished: (Float) -> Unit,
    onScrubCancelled: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnScrub by rememberUpdatedState(onScrub)
    val currentOnScrubFinished by rememberUpdatedState(onScrubFinished)
    val currentOnScrubCancelled by rememberUpdatedState(onScrubCancelled)
    val reduceMotion = LocalReduceMotion.current
    var scrubbing by remember { mutableStateOf(false) }
    val thumbScale by animateFloatAsState(
        targetValue = if (scrubbing && !reduceMotion) 1.16f else 1f,
        animationSpec = tween(BaMotion.PRESS_DURATION_MS, easing = BaMotion.PressEase),
        label = "volume-thumb-press",
    )
    val shown = fraction.coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .width(44.dp)
            .fillMaxHeight()
            .semantics {
                contentDescription = "音量"
                progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f)
            }
            .pointerInput(Unit) {
                val pad = VolumeThumbPadding.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val height = size.height.toFloat()
                    var current = volumeFractionAt(down.position.y, height, pad)
                    var completed = false
                    scrubbing = true
                    try {
                        currentOnScrub(current)
                        completed = drag(down.id) { change ->
                            val next = volumeFractionAt(change.position.y, height, pad)
                            if (next != current) {
                                current = next
                                currentOnScrub(next)
                            }
                            change.consume()
                        }
                    } finally {
                        scrubbing = false
                        if (completed) currentOnScrubFinished(current) else currentOnScrubCancelled()
                    }
                }
            }
            .drawBehind {
                drawVerticalVolumeSlider(shown = shown, thumbScale = thumbScale)
            },
    )
}

private fun DrawScope.drawVerticalVolumeSlider(shown: Float, thumbScale: Float) {
    val cx = size.width / 2f
    val pad = VolumeThumbPadding.toPx()
    val usable = (size.height - pad * 2f).coerceAtLeast(0f)
    val top = pad
    val bottom = size.height - pad
    val trackW = 8.dp.toPx()
    val trackLeft = cx - trackW / 2f
    val trackRadius = CornerRadius(trackW / 2f, trackW / 2f)

    // 浅灰蓝轨道
    drawRoundRect(
        color = BaColors.SkyDeep.copy(alpha = 0.9f),
        topLeft = Offset(trackLeft, top),
        size = Size(trackW, usable),
        cornerRadius = trackRadius,
    )
    // 轨道白色细描边
    drawRoundRect(
        color = BaColors.Paper.copy(alpha = 0.9f),
        topLeft = Offset(trackLeft, top),
        size = Size(trackW, usable),
        cornerRadius = trackRadius,
        style = Stroke(width = 1.dp.toPx()),
    )
    // 已调音量段：自下而上青蓝渐变
    if (shown > 0f) {
        val fillH = usable * shown
        drawRoundRect(
            brush = Brush.verticalGradient(
                colors = listOf(BaColors.Cyan, BaColors.CyanDeep),
                startY = bottom - fillH,
                endY = bottom,
            ),
            topLeft = Offset(trackLeft, bottom - fillH),
            size = Size(trackW, fillH),
            cornerRadius = trackRadius,
        )
    }
    // 白色圆钮：轻阴影 + 白底 + 青蓝描边 + 中心青点
    val thumbY = bottom - usable * shown
    val radius = VolumeThumbRadius.toPx() * thumbScale
    drawCircle(color = BaColors.Shadow, radius = radius, center = Offset(cx, thumbY + 1.5.dp.toPx()))
    drawCircle(color = BaColors.Paper, radius = radius, center = Offset(cx, thumbY))
    drawCircle(
        color = BaColors.CyanDeep,
        radius = radius,
        center = Offset(cx, thumbY),
        style = Stroke(width = 2.5.dp.toPx()),
    )
    drawCircle(color = BaColors.CyanDeep, radius = 2.6.dp.toPx(), center = Offset(cx, thumbY))
}

/** 封面强调卡：BaSlantCard（白卡 + 左斜青边 + 浅蓝三角脚）+ 圆角封面 + 白色内衬边 */
@Composable
private fun CoverCard(
    coverUrl: String?,
    cardSide: Dp,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val coverShape = RoundedCornerShape(10.dp)
    BaSlantCard(
        modifier = modifier
            .width(cardSide)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        slant = 12.dp,
        contentPadding = PaddingValues(16.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .shadow(5.dp, coverShape, ambientColor = BaColors.Shadow, spotColor = BaColors.Shadow)
                .clip(coverShape)
                .background(BaColors.Pale)
                .border(2.dp, BaColors.Paper, coverShape),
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
                    modifier = Modifier.size(64.dp),
                )
            }
        }
    }
}

/** 曲目信息：青色竖条 + 藏青 ExtraBold 大标题、蓝灰歌手、来源 BaTag、音质选择、替代音源 Warning 提示 */
@Composable
private fun TrackInfo(
    state: PlayerUiState,
    providerName: String?,
    modifier: Modifier = Modifier,
    qualityOptions: List<QualityOption> = emptyList(),
    currentQualityId: String? = null,
    onSelectQuality: ((String?) -> Unit)? = null,
    favoriteAvailable: Boolean = false,
    isFavorite: Boolean = false,
    favoriteBusy: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
) {
    var qualityDialogOpen by remember { mutableStateOf(false) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Box(
                modifier = Modifier
                    .padding(top = 5.dp)
                    .width(4.dp)
                    .height(22.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(BaColors.Cyan),
            )
            Spacer(Modifier.width(10.dp))
              Text(
                  text = state.title ?: "未知曲目",
                  style = MaterialTheme.typography.headlineLarge,
                  fontWeight = FontWeight.ExtraBold,
                  color = BaColors.Navy,
                  // 长标题（如 B 站视频音轨）允许三行，避免在真机上只显示两行半
                  maxLines = 3,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f),
              )
              // 红心收藏（仅支持 favoriteWrite 的平台显示；未登录点击会提示先登录）
              if (favoriteAvailable && onToggleFavorite != null) {
                  Spacer(Modifier.width(6.dp))
                  BaIconButton(
                      onClick = onToggleFavorite,
                      icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                      contentDescription = if (isFavorite) "取消收藏" else "收藏",
                      enabled = !favoriteBusy,
                      style = BaButtonStyle.White,
                      tint = if (isFavorite) BaColors.Blue else BaColors.Icon,
                      active = isFavorite,
                  )
              }
          }
        val artist = state.artist
        if (!artist.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = artist,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = BaColors.Muted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 14.dp),
            )
        }
        if (providerName != null || qualityOptions.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.padding(start = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                providerName?.let {
                    BaTag(
                        text = it,
                        style = if (state.isAlternative) BaTagStyle.Cyan else BaTagStyle.Navy,
                    )
                }
                // 音质标签：点开选档位。只显示当前档位的 label；默认档时标「默认」
                if (qualityOptions.isNotEmpty()) {
                    val current = qualityOptions.firstOrNull { it.id == currentQualityId }
                    BaTag(
                        text = "音质 · ${current?.label ?: "默认"}",
                        style = BaTagStyle.Pale,
                        modifier = Modifier.clickable(
                            enabled = onSelectQuality != null,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { qualityDialogOpen = true },
                    )
                }
            }
        }
        if (state.isAlternative) {
            Spacer(Modifier.height(8.dp))
            BaNotice(
                text = "替代音源 · 原曲不可用，正在从其他平台播放",
                tone = BaNoticeTone.Warning,
            )
        }
        state.error?.let { msg ->
            Spacer(Modifier.height(8.dp))
            BaNotice(text = msg, tone = BaNoticeTone.Error)
        }

        if (qualityDialogOpen && onSelectQuality != null) {
            QualityPickerDialog(
                options = qualityOptions,
                currentId = currentQualityId,
                onSelect = { id ->
                    onSelectQuality(id)
                    qualityDialogOpen = false
                },
                onDismiss = { qualityDialogOpen = false },
            )
        }
    }
}

/**
 * 音质档位选择弹窗。档位来自插件 manifest（各平台 id 不同，不虚拟「无损 / Hi-Res」承诺），
 * 第一项固定是「默认（由音源决定）」。选择对下一首起生效；当前曲目不重新解析。
 */
@Composable
private fun QualityPickerDialog(
    options: List<QualityOption>,
    currentId: String?,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    BaDialog(
        onDismissRequest = onDismiss,
        title = "播放音质",
        dismissButton = {
            BaButton(text = "关闭", onClick = onDismiss, style = BaButtonStyle.Secondary)
        },
    ) {
        Text(
            text = "对之后播放的曲目生效；高码率档位可能需要对应平台的会员权限。",
            style = MaterialTheme.typography.bodySmall,
            color = BaColors.Muted,
            modifier = Modifier.padding(bottom = MuseSpacing.sm),
        )
        QualityRow(
            label = "默认",
            description = "由音源决定（通常是较高品质）",
            selected = currentId == null,
            onClick = { onSelect(null) },
        )
        options.forEach { opt ->
            QualityRow(
                label = opt.label,
                description = opt.tier.label,
                selected = currentId == opt.id,
                onClick = { onSelect(opt.id) },
            )
        }
    }
}

@Composable
private fun QualityRow(
    label: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) BaColors.Cyan.copy(alpha = 0.18f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = MuseSpacing.sm, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = BaColors.Navy,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = BaColors.Muted,
            )
        }
        if (selected) BaTag(text = "当前", style = BaTagStyle.Navy)
    }
}

/** 档位等级的中文标签；与插件 manifest 的 tier 字段对应 */
private val QualityTier.label: String
    get() = when (this) {
        QualityTier.STANDARD -> "标准"
        QualityTier.HQ -> "高品质"
        QualityTier.LOSSLESS -> "无损"
        QualityTier.HIRES -> "Hi-Res"
        QualityTier.MASTER -> "母带"
        QualityTier.ORIGINAL -> "原声"
    }

/**
 * BA 自绘进度条：浅灰蓝轨道 + 青蓝渐变已播段 + 白色圆钮（青蓝描边、中心青点）。
 * 点按 / 横向拖动都会立即跟手；抬手（或点按抬起）时通过 [onScrubFinished] 回调目标进度，
 * 由调用方换算成毫秒并调用 onSeekTo。
 */
@Composable
private fun BaSeekBar(
    fraction: Float,
    enabled: Boolean,
    onScrub: (Float) -> Unit,
    onScrubFinished: (Float) -> Unit,
    onScrubCancelled: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnScrub by rememberUpdatedState(onScrub)
    val currentOnScrubFinished by rememberUpdatedState(onScrubFinished)
    val currentOnScrubCancelled by rememberUpdatedState(onScrubCancelled)
    val reduceMotion = LocalReduceMotion.current
    var scrubbing by remember { mutableStateOf(false) }
    val thumbScale by animateFloatAsState(
        targetValue = if (scrubbing && !reduceMotion) 1.16f else 1f,
        animationSpec = tween(BaMotion.PRESS_DURATION_MS, easing = BaMotion.PressEase),
        label = "seek-thumb-press",
    )
    val shown = fraction.coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .semantics {
                contentDescription = "播放进度"
                progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f)
            }
            .then(
                if (enabled) {
                    Modifier.pointerInput(enabled) {
                        val pad = SeekThumbPadding.toPx()
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val width = size.width.toFloat()
                            var current = seekFractionAt(down.position.x, width, pad)
                            var completed = false
                            scrubbing = true
                            try {
                                currentOnScrub(current)
                                completed = drag(down.id) { change ->
                                    val next = seekFractionAt(change.position.x, width, pad)
                                    if (next != current) {
                                        current = next
                                        currentOnScrub(next)
                                    }
                                    change.consume()
                                }
                            } finally {
                                scrubbing = false
                                // 抬手 → seek；手势被取消（切歌 / 禁用 / 离开页面）→ 清掉拖动状态
                                if (completed) currentOnScrubFinished(current) else currentOnScrubCancelled()
                            }
                        }
                    }
                } else {
                    Modifier
                },
            )
            .drawBehind {
                drawBaSeekBar(shown = shown, enabled = enabled, thumbScale = thumbScale)
            },
    )
}

/** 触摸位置（px）→ 0..1 进度；与绘制时的圆钮留白保持一致 */
private fun seekFractionAt(x: Float, width: Float, pad: Float): Float {
    val usable = width - pad * 2f
    if (usable <= 0f) return 0f
    return ((x - pad) / usable).coerceIn(0f, 1f)
}

private fun DrawScope.drawBaSeekBar(
    shown: Float,
    enabled: Boolean,
    thumbScale: Float,
) {
    val centerY = size.height / 2f
    val pad = SeekThumbPadding.toPx()
    val usable = (size.width - pad * 2f).coerceAtLeast(0f)
    val thumbX = pad + usable * shown
    val trackH = 8.dp.toPx()
    val trackTop = centerY - trackH / 2f
    val trackRadius = CornerRadius(trackH / 2f, trackH / 2f)

    // 浅灰蓝轨道
    drawRoundRect(
        color = BaColors.SkyDeep.copy(alpha = if (enabled) 0.9f else 0.45f),
        topLeft = Offset(0f, trackTop),
        size = Size(size.width, trackH),
        cornerRadius = trackRadius,
    )
    // 轨道白色细描边：让浅色底上的边界更清晰
    drawRoundRect(
        color = BaColors.Paper.copy(alpha = 0.9f),
        topLeft = Offset(0f, trackTop),
        size = Size(size.width, trackH),
        cornerRadius = trackRadius,
        style = Stroke(width = 1.dp.toPx()),
    )
    // 已播段：青蓝渐变
    if (shown > 0f) {
        drawRoundRect(
            brush = Brush.horizontalGradient(
                colors = listOf(BaColors.Cyan, BaColors.CyanDeep),
                startX = 0f,
                endX = size.width,
            ),
            topLeft = Offset(0f, trackTop),
            size = Size(thumbX.coerceAtLeast(trackH), trackH),
            cornerRadius = trackRadius,
        )
        // 已播段顶部高光
        val highlightStart = 4.dp.toPx()
        val highlightEnd = (thumbX - 4.dp.toPx()).coerceAtLeast(highlightStart)
        if (highlightEnd > highlightStart) {
            drawLine(
                color = Color.White.copy(alpha = 0.55f),
                start = Offset(highlightStart, trackTop + 1.7.dp.toPx()),
                end = Offset(highlightEnd, trackTop + 1.7.dp.toPx()),
                strokeWidth = 1.2.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
    }
    // 白色圆钮：轻阴影 + 白底 + 青蓝描边 + 中心青点
    val radius = SeekThumbRadius.toPx() * thumbScale
    drawCircle(
        color = BaColors.Shadow,
        radius = radius,
        center = Offset(thumbX, centerY + 1.5.dp.toPx()),
    )
    drawCircle(
        color = if (enabled) BaColors.Paper else BaColors.DisabledBg,
        radius = radius,
        center = Offset(thumbX, centerY),
    )
    drawCircle(
        color = if (enabled) BaColors.CyanDeep else BaColors.DisabledText,
        radius = radius,
        center = Offset(thumbX, centerY),
        style = Stroke(width = 2.5.dp.toPx()),
    )
    if (enabled) {
        drawCircle(
            color = BaColors.CyanDeep,
            radius = 2.6.dp.toPx(),
            center = Offset(thumbX, centerY),
        )
    }
}

/** 次要控制钮（随机 / 上一首 / 下一首 / 循环）：44dp 热区；选中 = 浅蓝底 + 品牌蓝图标 + 黄点，禁用 = 蓝灰 */
@Composable
private fun PlayerIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = false,
    iconSize: Dp = 24.dp,
) {
    val reduceMotion = LocalReduceMotion.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reduceMotion) BaMotion.PRESS_SCALE else 1f,
        animationSpec = tween(BaMotion.PRESS_DURATION_MS, easing = BaMotion.PressEase),
        label = "player-icon-press",
    )
    val activeNow = active && enabled
    Box(
        modifier = modifier
            .size(44.dp)
            .then(if (reduceMotion) Modifier else Modifier.scale(scale))
            // BA 圆钮：白底亮面 + 细描边（播放控制行不加纸片阴影，保持轻）
            .baIconChrome(
                fill = if (activeNow) BaColors.Pale else BaColors.Paper,
                shape = RoundedCornerShape(12.dp),
                active = activeNow,
                enabled = enabled,
                shadow = false,
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        BaGlyph(
            icon = icon,
            contentDescription = contentDescription,
            size = iconSize,
            tint = BaColors.Icon,
            enabled = enabled,
            active = activeNow,
        )
        if (activeNow) {
            // BA 黄色选中点缀
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 7.dp, end = 7.dp)
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(BaColors.YellowFill),
            )
        }
    }
}

/** 大播放钮：青蓝渐变圆 + 白色描边 + 轻阴影 + 藏青图标；按下缩到 0.95（尊重减少动效） */
@Composable
private fun PlayPauseButton(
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
        label = "player-play-press",
    )
    val shape = CircleShape
    Box(
        modifier = modifier
            .size(64.dp)
            .then(if (reduceMotion) Modifier else Modifier.scale(scale))
            .shadow(8.dp, shape, ambientColor = BaColors.Shadow, spotColor = BaColors.Shadow)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(BaColors.Cyan, BaColors.CyanDeep)))
            .border(3.dp, BaColors.Paper, shape)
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
                .size(32.dp)
                .then(if (isPlaying) Modifier else Modifier.offset(x = 2.dp)),
        )
    }
}

internal fun formatTime(ms: Long): String {
    if (ms <= 0) return "0:00"
    val s = ms / 1000
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}

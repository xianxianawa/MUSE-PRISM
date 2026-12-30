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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FormatListNumbered
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
 * 自绘 BA 进度条 + 青蓝圆形播放钮；顶栏为 ≡ 菜单 · 音量（左）、中间留空、🔍 搜索 · ⚙ 设置（右）。
 * 底部控制栏左右各 2 个按钮围绕播放键对称：左「播放列表（带待播徽标）· 上一首」，右「下一首 · 播放模式」；
 * 随机 / 列表循环 / 单曲循环 / 顺序播放合并进「播放模式」弹出菜单，不再各占一个按钮。
 * 播放列表以自绘 BA 底部面板 [PlayQueueSheet] 展示，封面 / 歌词两种模式均可打开。
 * 歌词模式由 [lyricsContent] 占满剩余空间（顶部附一行轻量「下一首 / 播放列表」入口），底部仍保留进度与控制。
 *
 * @param lyricsContent 可选歌词内容；非空时顶栏显示封面/歌词切换按钮
 * @param qualityOptions 当前平台的音质档位（来自插件 manifest）；空 = 平台不暴露音质选择
 * @param currentQualityId 当前生效的档位 id；null = 插件默认档
 * @param onSelectQuality 用户选择档位；传 null 恢复默认
 * @param onPlayAt 播放列表：点选非当前曲目（索引对应面板展示的列表；当前曲点按只收起面板，不重置播放进度）
 * @param onRemoveFromQueue 播放列表：移除队列中非当前曲（索引对应面板展示的列表）
 */
@Composable
fun FullPlayer(
    state: PlayerUiState,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit,
    /** 播放模式弹窗选择：shuffle = 是否随机；repeatMode = Player.REPEAT_MODE_* */
    onSetPlayMode: (shuffle: Boolean, repeatMode: Int) -> Unit,
    /** 「播放器优先」（ADR-031）：顶栏入口——菜单 / 音量 / 搜索 / 设置 */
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
    /** 收藏到收藏夹（打开平台收藏夹列表 / 新建收藏夹）；null 时隐藏入口（当前音源不支持） */
    onOpenCollect: (() -> Unit)? = null,
    /** 播放列表：点选非当前曲目跳转播放；由 MuseApp 接到 AppViewModel.onQueuePlayAt */
    onPlayAt: (Int) -> Unit = {},
    /** 播放列表：移除队列中非当前曲；由 MuseApp 接到 AppViewModel.onQueueRemoveAt */
    onRemoveFromQueue: (Int) -> Unit = {},
) {
    var showLyrics by remember { mutableStateOf(false) }
    val lyrics = lyricsContent
    // 播放列表面板开关 + 底部入口/歌词入口所需的轻量派生信息。
    // 选中歌单时 state.plan 是整张歌单（含未解析曲目），优先展示它；否则展示播放器实际队列。
    var queueOpen by remember { mutableStateOf(false) }
    val usePlan = state.plan.isNotEmpty() && state.planIndex in state.plan.indices
    val queue = if (usePlan) state.plan else state.queue
    val currentQueueIndex = (if (usePlan) state.planIndex else state.queueIndex).takeIf { it in queue.indices }
    val pendingQueueCount = currentQueueIndex?.let { (queue.size - it - 1).coerceAtLeast(0) } ?: 0
    // 队列顺序只在非随机时等于实际播放顺序；随机播放时不给「下一首」标注，避免误导
    val nextQueueEntry = if (!state.shuffle && currentQueueIndex != null) {
        queue.getOrNull(currentQueueIndex + 1)
    } else {
        null
    }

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
            // —— 顶栏：≡ 菜单 / 居中留空 / 🔍 搜索 · ⚙ 设置 · 播放列表（带待播徽标）——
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
                Spacer(Modifier.width(8.dp))
                // 音量从底部控制栏挪到顶栏左侧：底部只留「播放列表 / 上一首 | 播放 | 下一首 / 播放模式」5 个按钮，
                // 左右各 2 个对称、不再紧凑；顶栏也变成左 2 右 2
                VolumeButton(openBelow = true)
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
                // 歌词模式：占满剩余空间。顶部一行轻量入口直接露出「下一首」曲名，点击打开播放列表；
                // 点歌词区域本身仍切回封面（原有交互不变）。
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                ) {
                    LyricsQueueEntry(
                        nextTitle = nextQueueEntry?.title,
                        pendingCount = pendingQueueCount,
                        totalCount = queue.size,
                        shuffle = state.shuffle,
                        onClick = { queueOpen = true },
                    )
                    Spacer(Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { showLyrics = false },
                    ) {
                        lyrics()
                    }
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
                onOpenCollect = onOpenCollect,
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
                    // 播放列表入口放在底部控制栏最左：左侧「播放列表 / 随机 / 上一首」与右侧「下一首 / 循环 / 音量」
                    // 各 3 个，围绕中间播放键左右对称（按用户反馈从右上角挪下来）
                    QueueIconButton(
                        pendingCount = pendingQueueCount,
                        active = queueOpen,
                        onClick = { queueOpen = true },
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
                    // 随机 / 列表循环 / 单曲循环 / 顺序播放 合并成一个「播放模式」按钮 + 弹出菜单
                    PlayModeButton(
                        shuffle = state.shuffle,
                        repeatMode = state.repeatMode,
                        onSelect = onSetPlayMode,
                    )
                }
            }
        }

        // —— 播放列表底部面板：点选非当前曲后由这里统一收起；移除不关闭，方便连续整理 ——
        PlayQueueSheet(
            visible = queueOpen,
            state = state,
            queue = queue,
            currentIndex = currentQueueIndex,
            resolvedKeys = if (usePlan) state.resolvedKeys else null,
            onDismiss = { queueOpen = false },
            onPlayAt = { index ->
                onPlayAt(index)
                queueOpen = false
            },
            onRemove = onRemoveFromQueue,
        )
    }
}

/**
 * 顶栏「播放列表」按钮：沿用 [BaIconButton] 的白色 BA 圆钮底座（44dp 热区 / 按下缩放 / 选中蓝边），
 * 右上角叠加克制的待播数量徽标（0 隐藏，>99 显示 99+）。徽标不单独进入无障碍树，
 * 按钮可访问名称保持「播放列表」（与现有顶栏按钮一致）。
 */
@Composable
private fun QueueIconButton(
    pendingCount: Int,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = LocalReduceMotion.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) BaMotion.PRESS_SCALE else 1f,
        animationSpec = tween(BaMotion.PRESS_DURATION_MS, easing = BaMotion.PressEase),
        label = "queue-icon-press",
    )
    Box(
        modifier = modifier
            .size(44.dp)
            .then(if (reduceMotion) Modifier else Modifier.scale(scale))
            .baIconChrome(
                fill = BaColors.Paper,
                shape = RoundedCornerShape(8.dp),
                active = active,
                enabled = true,
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        BaGlyph(
            icon = Icons.AutoMirrored.Rounded.QueueMusic,
            contentDescription = "播放列表",
            size = 22.dp,
            tint = BaColors.Navy,
            active = active,
        )
        if (pendingCount > 0) {
            // 待播数量徽标：藏青底白字，只做视觉提示
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 2.dp, end = 2.dp)
                    .heightIn(min = 16.dp)
                    .widthIn(min = 16.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(BaColors.Navy)
                    .padding(horizontal = 4.dp)
                    .clearAndSetSemantics { },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (pendingCount > 99) "99+" else pendingCount.toString(),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 9.sp,
                        lineHeight = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFeatureSettings = "tnum",
                    ),
                    color = BaColors.Paper,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * 歌词模式顶部的轻量「下一首」入口：非随机时直接露出下一首曲名，点击打开播放列表；
 * 随机播放（队列顺序 ≠ 实际播放顺序）或没有下一首时退化为「播放列表 · 待播 N 首」，不误导用户。
 * 仅占一行，不引入额外按钮；点歌词区域切回封面的原有交互保持不变。
 */
@Composable
private fun LyricsQueueEntry(
    nextTitle: String?,
    pendingCount: Int,
    totalCount: Int,
    shuffle: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    val showNext = !shuffle && !nextTitle.isNullOrBlank()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(BaColors.Paper.copy(alpha = 0.86f))
            .border(1.dp, BaColors.LineSoft, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(BaColors.Pale),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
                contentDescription = null,
                tint = BaColors.Blue,
                modifier = Modifier.size(17.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        if (showNext) {
            BaTag(text = "下一首", style = BaTagStyle.Cyan)
            Spacer(Modifier.width(6.dp))
            Text(
                text = nextTitle.orEmpty(),
                style = MaterialTheme.typography.titleSmall,
                color = BaColors.Navy,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        } else {
            Text(
                text = "播放列表",
                style = MaterialTheme.typography.titleSmall,
                color = BaColors.Navy,
                maxLines = 1,
            )
            Spacer(Modifier.width(6.dp))
            val hint = when {
                pendingCount > 0 -> "待播 $pendingCount 首"
                totalCount > 0 -> "共 $totalCount 首"
                else -> "暂无待播"
            }
            Text(
                text = "· $hint",
                style = MaterialTheme.typography.labelSmall,
                color = BaColors.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.width(4.dp))
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = BaColors.Icon,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** 四种播放模式（合并成一个入口）：顺序 / 列表循环 / 单曲循环 / 随机；随机模式同时开启列表循环，避免播完随机队列就停 */
private enum class PlayModeOption(
    val label: String,
    val icon: ImageVector,
    val shuffle: Boolean,
    val repeatMode: Int,
) {
    ORDER("顺序播放", Icons.Rounded.FormatListNumbered, false, Player.REPEAT_MODE_OFF),
    REPEAT_ALL("列表循环", Icons.Rounded.Repeat, false, Player.REPEAT_MODE_ALL),
    REPEAT_ONE("单曲循环", Icons.Rounded.RepeatOne, false, Player.REPEAT_MODE_ONE),
    SHUFFLE("随机播放", Icons.Rounded.Shuffle, true, Player.REPEAT_MODE_ALL),
}

private fun playModeOf(shuffle: Boolean, repeatMode: Int): PlayModeOption = when {
    shuffle -> PlayModeOption.SHUFFLE
    repeatMode == Player.REPEAT_MODE_ONE -> PlayModeOption.REPEAT_ONE
    repeatMode == Player.REPEAT_MODE_ALL -> PlayModeOption.REPEAT_ALL
    else -> PlayModeOption.ORDER
}

private val PlayModeCardHeight = 248.dp

/**
 * 底部控制栏最右的「播放模式」按钮：图标显示当前模式，点击在按钮上方弹出 BA 白卡菜单，
 * 把随机播放 / 列表循环 / 单曲循环 / 顺序播放放在一起直接选（不需要再分别点「随机」「循环」两个钮）。
 */
@Composable
private fun PlayModeButton(
    shuffle: Boolean,
    repeatMode: Int,
    onSelect: (Boolean, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    val current = playModeOf(shuffle, repeatMode)
    val popupOffset = with(LocalDensity.current) { IntOffset(0, -(PlayModeCardHeight + 8.dp).roundToPx()) }
    Box(modifier = modifier) {
        PlayerIconButton(
            icon = current.icon,
            contentDescription = "播放模式：${current.label}",
            onClick = { open = !open },
            active = open || current != PlayModeOption.ORDER,
        )
        if (open) {
            Popup(
                alignment = Alignment.TopCenter,
                offset = popupOffset,
                onDismissRequest = { open = false },
                properties = PopupProperties(focusable = true),
            ) {
                BaCard(
                    modifier = Modifier
                        .width(188.dp)
                        .height(PlayModeCardHeight),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
                ) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 8.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(14.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(BaColors.Cyan),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "播放模式",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.ExtraBold,
                                color = BaColors.Navy,
                            )
                        }
                        PlayModeOption.entries.forEach { option ->
                            val selected = option == current
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(44.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) BaColors.Pale else Color.Transparent)
                                    .clickable {
                                        onSelect(option.shuffle, option.repeatMode)
                                        open = false
                                    }
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = option.icon,
                                    contentDescription = null,
                                    tint = if (selected) BaColors.CyanDeep else BaColors.Navy,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = option.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium,
                                    color = BaColors.Navy,
                                    modifier = Modifier.weight(1f),
                                )
                                if (selected) BaTag("当前", style = BaTagStyle.Cyan)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 音量按钮（已挪到顶栏左侧）：点击在按钮下方弹出 BA 白卡，卡内是系统媒体音量滑动条；
 * 点卡片外任意处关闭。不再占据底部控制栏。
 */
@Composable
private fun VolumeButton(modifier: Modifier = Modifier, openBelow: Boolean = false) {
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
    val popupOffset = with(LocalDensity.current) {
        if (openBelow) IntOffset(0, (44.dp + 8.dp).roundToPx()) else IntOffset(0, -(VolumeCardHeight + 8.dp).roundToPx())
    }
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
      onOpenCollect: (() -> Unit)? = null,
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
                  text = state.title ?: if (state.restoring) "正在恢复上次播放…" else "未知曲目",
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
                // 收藏到收藏夹（B 站收藏夹 / 网易云等用户歌单）：与红心分开，点开可选收藏夹或新建
                if (onOpenCollect != null) {
                    Spacer(Modifier.width(6.dp))
                    BaIconButton(
                        onClick = onOpenCollect,
                        icon = Icons.Rounded.CreateNewFolder,
                        contentDescription = "收藏到收藏夹",
                        style = BaButtonStyle.White,
                        tint = BaColors.Icon,
                    )
                }
              }
        // 冷启动时在线插件要十几秒才加载完，期间显示恢复提示而不是「未知曲目」，避免以为记忆丢了
        val artist = state.artist?.takeIf { it.isNotBlank() }
            ?: if (state.restoring) "正在重新连接音源与上次歌单，请稍候…" else null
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

package com.muse.core.player.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.muse.core.design.BaColors
import com.muse.core.design.LocalReduceMotion
import com.muse.core.design.component.BaButtonStyle
import com.muse.core.design.component.BaEmptyState
import com.muse.core.design.component.BaIconButton
import com.muse.core.design.component.BaTag
import com.muse.core.design.component.BaTagStyle
import com.muse.core.design.component.NowPlayingIndicator
import com.muse.core.player.PlayerUiState
import com.muse.core.player.QueueEntry

/** 面板顶部圆角（底部贴屏幕边，由内容内的 navigationBarsPadding 避让手势条 / 三键导航） */
private val QueueSheetShape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)

/**
 * 「播放列表」底部面板（BA 风格；自绘遮罩 + 底部白卡，不引入 Material ModalBottomSheet，零新增依赖）。
 *
 * 设计取舍（用户要求：简洁、简洁、简洁）：
 * - 当前曲：浅蓝底 + 青边 + 「正在播放」标签 + 播放指示；不可移除。点它只收起面板，
 *   避免误触把正在听的歌从头播放（其余曲目点按 = 切歌并收起）。
 * - 其余曲目：点按即播；行尾轻量 ×（Ghost 图标钮，`contentDescription = "移除"`）只移除不切歌。
 * - 非随机模式下紧邻当前曲的一首标注「下一首」；随机播放时队列顺序不代表实际下一首，不标注。
 * - 打开时列表自动定位到当前曲前一首，进入即可看到当前曲与接下来的歌；队列为空显示简洁空态。
 * - 列表用 LazyColumn，可承载数百首；不做拖拽排序 / 清空 / 历史等额外功能。
 *
 * @param visible 是否展示；false 时不组合任何内容（关闭即卸载，再次打开会重新定位到当前曲）
 * @param onDismiss 点遮罩 / 关闭按钮 / 系统返回键时收起
 * @param queue 面板要展示的列表：来源歌单模式下是完整歌单（[PlayerUiState.plan]），否则是播放器实际队列
 * @param currentIndex 当前曲在 [queue] 里的下标
 * @param resolvedKeys 已经解析进播放器队列的 key；为 null 表示 [queue] 里全部可直接播放，
 *   否则不在集合里的条目显示「待加载」，点它会从该位置重新起播（由调用方处理），且不提供移除
 * @param onPlayAt 点选非当前曲（索引对应 [queue]）；调用方负责同时收起面板
 * @param onRemove 移除队列条目（索引对应 [queue]）
 */
@Composable
internal fun PlayQueueSheet(
    visible: Boolean,
    state: PlayerUiState,
    queue: List<QueueEntry> = state.queue,
    currentIndex: Int? = state.queueIndex.takeIf { it in state.queue.indices },
    resolvedKeys: Set<String>? = null,
    onDismiss: () -> Unit,
    onPlayAt: (Int) -> Unit,
    onRemove: (Int) -> Unit,
) {
    if (!visible) return

    val reduceMotion = LocalReduceMotion.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        // 入场：遮罩立即出现，面板自底部轻滑入；「减少动效」时只做瞬时显隐
        var entered by remember { mutableStateOf(reduceMotion) }
        LaunchedEffect(Unit) { entered = true }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(BaColors.Scrim)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
            contentAlignment = Alignment.BottomCenter,
        ) {
            // 手机约 0.82 屏高；平板封顶 640dp，避免列表一屏铺满
            val panelMaxHeight = minOf(maxHeight * 0.82f, 640.dp)
            AnimatedVisibility(
                visible = entered,
                enter = if (reduceMotion) {
                    EnterTransition.None
                } else {
                    slideInVertically(animationSpec = tween(220)) { height -> height } + fadeIn(tween(180))
                },
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                QueuePanel(
                    queue = queue,
                    currentIndex = currentIndex,
                    resolvedKeys = resolvedKeys,
                    isPlaying = state.isPlaying,
                    shuffle = state.shuffle,
                    onDismiss = onDismiss,
                    onPlayAt = onPlayAt,
                    onRemove = onRemove,
                    modifier = Modifier
                        .widthIn(max = 560.dp)
                        .fillMaxWidth()
                        .heightIn(max = panelMaxHeight)
                        .shadow(18.dp, QueueSheetShape, ambientColor = BaColors.Shadow, spotColor = BaColors.Shadow)
                        .clip(QueueSheetShape)
                        .background(BaColors.Paper)
                        // 吃掉面板空白处的点击，避免冒泡到遮罩把面板关掉
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        ),
                )
            }
        }
    }
}

/**
 * 面板主体：顶部小横条（纯视觉提示）+ 标题行（青边 + 播放列表 + 共 N 首 + 关闭）+ 分隔线 + 列表 / 空态。
 */
@Composable
private fun QueuePanel(
    queue: List<QueueEntry>,
    currentIndex: Int?,
    resolvedKeys: Set<String>?,
    isPlaying: Boolean,
    shuffle: Boolean,
    onDismiss: () -> Unit,
    onPlayAt: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    // 打开时把当前曲的前一首放在列表顶部：当前曲与接下来的曲目立刻可见；没有当前曲时从第一首开始
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = ((currentIndex ?: 0) - 1).coerceAtLeast(0),
    )
    Column(
        modifier = modifier.navigationBarsPadding(),
    ) {
        // 顶部小横条（纯视觉，提示这是底部面板；不提供拖拽手势，关闭走 × / 遮罩 / 返回键）
        Box(
            modifier = Modifier
                .padding(top = 8.dp)
                .size(width = 36.dp, height = 4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(BaColors.SkyDeep)
                .align(Alignment.CenterHorizontally),
        )
        // 标题行：青蓝竖条 + 藏青粗体标题 + 数量标签 + 关闭按钮（沿用 FullPlayer 曲目信息的视觉语言）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 18.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(20.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(BaColors.Cyan),
            )
            Spacer(Modifier.width(9.dp))
            Text(
                text = "播放列表",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold,
                color = BaColors.Navy,
                maxLines = 1,
            )
            Spacer(Modifier.width(8.dp))
            BaTag(text = "共 ${queue.size} 首", style = BaTagStyle.Pale)
            Spacer(Modifier.weight(1f))
            BaIconButton(
                onClick = onDismiss,
                icon = Icons.Rounded.Close,
                contentDescription = "关闭",
                style = BaButtonStyle.Ghost,
                tint = BaColors.Ink,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .height(1.dp)
                .background(BaColors.LineSoft),
        )
        if (queue.isEmpty()) {
            BaEmptyState(
                title = "播放列表是空的",
                message = "在曲库或发现页挑一首歌，播放队列会出现在这里",
                icon = Icons.AutoMirrored.Rounded.QueueMusic,
            )
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    // fill = false：曲目少时面板随内容收缩，不强行占满最大高度
                    .weight(1f, fill = false),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                itemsIndexed(queue) { index, entry ->
                    val isCurrent = index == currentIndex
                    val isNext = !shuffle && currentIndex != null && index == currentIndex + 1
                    val resolved = resolvedKeys == null || entry.key in resolvedKeys
                    QueueRow(
                        entry = entry,
                        isCurrent = isCurrent,
                        isNext = isNext,
                        pending = !resolved,
                        isPlaying = isPlaying,
                        onClick = { if (isCurrent) onDismiss() else onPlayAt(index) },
                        onRemove = if (isCurrent || !resolved) null else ({ onRemove(index) }),
                    )
                }
            }
        }
    }
}

/**
 * 队列行：紧凑 56dp 内容条。
 * - 当前曲：浅蓝底 + 青边 + 左侧青条 + 藏青 ExtraBold 标题 + 「正在播放」Navy 标签 + 跳动指示。
 * - 下一首（非随机）：Cyan 小标签提示。
 * - 其他：透明底，行尾 Ghost × 移除按钮（44dp 热区，可访问名称「移除」）。
 */
@Composable
private fun QueueRow(
    entry: QueueEntry,
    isCurrent: Boolean,
    isNext: Boolean,
    pending: Boolean = false,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onRemove: (() -> Unit)?,
) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(shape)
            .background(if (isCurrent) BaColors.Pale else Color.Transparent)
            .then(
                if (isCurrent) {
                    Modifier
                        .border(1.dp, BaColors.Cyan.copy(alpha = 0.7f), shape)
                        .drawBehind {
                            drawRoundRect(
                                color = BaColors.Cyan,
                                topLeft = Offset.Zero,
                                size = Size(4.dp.toPx(), size.height),
                                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                            )
                        }
                } else {
                    Modifier
                },
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        QueueCover(coverUrl = entry.coverUrl)
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.title.ifBlank { "未知曲目" },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (isCurrent) FontWeight.ExtraBold else FontWeight.SemiBold,
                color = if (isCurrent) BaColors.Navy else if (pending) BaColors.Muted else BaColors.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = entry.artist.ifBlank { "未知歌手" } + (if (entry.isAlternative) " · 替代音源" else ""),
                style = MaterialTheme.typography.bodySmall,
                color = if (entry.isAlternative) BaColors.WarningText else BaColors.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(6.dp))
        if (isCurrent) {
            // 当前曲只展示状态，不提供移除入口
            BaTag(text = "正在播放", style = BaTagStyle.Navy)
            Spacer(Modifier.width(6.dp))
            NowPlayingIndicator(
                isPlaying = isPlaying,
                modifier = Modifier.padding(end = 8.dp),
            )
        } else {
            if (isNext) {
                BaTag(text = "下一首", style = BaTagStyle.Cyan)
                Spacer(Modifier.width(2.dp))
            }
            if (pending) {
                BaTag(text = "待加载", style = BaTagStyle.Muted)
                Spacer(Modifier.width(2.dp))
            }
            if (onRemove != null) {
                BaIconButton(
                    onClick = onRemove,
                    icon = Icons.Rounded.Close,
                    contentDescription = "移除",
                    style = BaButtonStyle.Ghost,
                    tint = BaColors.Muted,
                )
            }
        }
    }
}

/** 队列封面：40dp 圆角 + 浅蓝底 + 细描边；无封面时显示音符占位 */
@Composable
private fun QueueCover(coverUrl: String?) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(shape)
            .background(BaColors.Pale)
            .border(1.dp, BaColors.Line, shape),
        contentAlignment = Alignment.Center,
    ) {
        if (!coverUrl.isNullOrBlank()) {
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
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

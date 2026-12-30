package com.muse.android.ui.collection

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Leaderboard
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.muse.core.design.BaColors
import com.muse.core.design.MuseSizes
import com.muse.core.design.MuseSpacing
import com.muse.core.design.component.BaButton
import com.muse.core.design.component.BaButtonStyle
import com.muse.core.design.component.BaEmptyState
import com.muse.core.design.component.BaIconButton
import com.muse.core.design.component.BaLoading
import com.muse.core.design.component.BaNotice
import com.muse.core.design.component.BaNoticeTone
import com.muse.core.design.component.BaSnackbarHost
import com.muse.core.design.component.BaSectionHeader
import com.muse.core.design.component.BaSlantCard
import com.muse.core.design.component.BaTag
import com.muse.core.design.component.BaTagStyle
import com.muse.core.design.component.BadgeKind
import com.muse.core.design.component.MuseTopBar
import com.muse.core.design.component.SongRow
import com.muse.core.model.EntityKind
import com.muse.core.model.EntityRef
import com.muse.core.model.Song
import com.muse.core.model.key

/** 简介折叠时最多显示几行 */
private const val DESCRIPTION_COLLAPSED_LINES = 3

/**
 * 合集类型（仅用于展示）：把榜单从歌单里细分出来 —— QQ 的 `top:<id>`、酷狗的 `rank:<id>`，
 * 以及网易云（榜单本身就是普通歌单 id，只能按标题以「榜」结尾识别）。不改 ViewModel 的加载逻辑。
 */
private enum class CollectionKind { ALBUM, PLAYLIST, RANK, OTHER }

private fun collectionKindOf(ref: EntityRef, title: String?): CollectionKind = when {
    ref.kind == EntityKind.ALBUM -> CollectionKind.ALBUM
    ref.kind == EntityKind.PLAYLIST && (
        ref.id.startsWith("top:") ||
            ref.id.startsWith("rank:") ||
            title?.trim()?.endsWith("榜") == true
        ) -> CollectionKind.RANK

    ref.kind == EntityKind.PLAYLIST -> CollectionKind.PLAYLIST
    else -> CollectionKind.OTHER
}

private val CollectionKind.label: String
    get() = when (this) {
        CollectionKind.ALBUM -> "专辑"
        CollectionKind.PLAYLIST -> "歌单"
        CollectionKind.RANK -> "榜单"
        CollectionKind.OTHER -> "合集"
    }

private val CollectionKind.eyebrow: String
    get() = when (this) {
        CollectionKind.ALBUM -> "ALBUM"
        CollectionKind.PLAYLIST -> "PLAYLIST"
        CollectionKind.RANK -> "RANKING"
        CollectionKind.OTHER -> "COLLECTION"
    }

/** 副标题的语义标签：专辑 = 歌手；歌单 = 创建者；榜单 = 榜单信息（QQ / 酷狗是前三首预览或更新频率） */
private val CollectionKind.subtitleLabel: String?
    get() = when (this) {
        CollectionKind.ALBUM -> "歌手"
        CollectionKind.PLAYLIST -> "创建者"
        CollectionKind.RANK -> "榜单信息"
        CollectionKind.OTHER -> null
    }

private val CollectionKind.tagStyle: BaTagStyle
    get() = when (this) {
        CollectionKind.ALBUM -> BaTagStyle.Navy
        CollectionKind.PLAYLIST -> BaTagStyle.Cyan
        CollectionKind.RANK -> BaTagStyle.Yellow
        CollectionKind.OTHER -> BaTagStyle.Pale
    }

private val CollectionKind.sectionTitle: String
    get() = when (this) {
        CollectionKind.ALBUM -> "曲目列表"
        CollectionKind.PLAYLIST -> "歌曲列表"
        CollectionKind.RANK -> "榜单曲目"
        CollectionKind.OTHER -> "曲目列表"
    }

private fun CollectionKind.placeholderIcon(): ImageVector = when (this) {
    CollectionKind.ALBUM -> Icons.Rounded.Album
    CollectionKind.PLAYLIST -> Icons.AutoMirrored.Rounded.QueueMusic
    CollectionKind.RANK -> Icons.Rounded.Leaderboard
    CollectionKind.OTHER -> Icons.Rounded.LibraryMusic
}

/** 仅用于展示的来源名（providerId → 平台显示名）；未知插件回退到原始 id */
private fun providerLabel(providerId: String): String = when (providerId) {
    "netease" -> "网易云音乐"
    "qq", "qqmusic" -> "QQ 音乐"
    "kugou" -> "酷狗音乐"
    "local" -> "本地音乐"
    else -> providerId
}

/**
 * 合集详情页（蔚蓝档案风格；M9.3）：专辑 / 歌单 / 榜单共用。
 * 固定顶栏 → 可滚动内容：BaSlantCard 头部信息卡（封面 + 类型 tag + 标题 / 副标题 / 元数据 / 简介 + 播放全部）
 * → BaSectionHeader 曲目分区 → SongRow 曲目列表（分页追加）。
 *
 * 保留 title / subtitle 路由占位、元数据、加载 / 错误 / 重试、onPlatformGone 自动关闭等全部语义；
 * 背景由根容器 `MuseApp` 统一绘制，本页不铺底色。
 *
 * @param onBack 返回发现页 / 搜索页
 * @param onPlatformGone 切平台后页面自动关闭（ADR-019）
 * @param onAddToQueue 曲目行「加入播放列表」（null 时不显示行尾入口，保持原样）
 */
@Composable
fun CollectionDetailScreen(
    onBack: () -> Unit,
    onPlatformGone: () -> Unit,
    viewModel: CollectionDetailViewModel = hiltViewModel(),
    onAddToQueue: ((Song) -> Unit)? = null,
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val playback = viewModel.playback
    val playbackState by playback.state.collectAsStateWithLifecycle()
    val playerState by viewModel.playerState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    var toastTone by remember { mutableStateOf(BaNoticeTone.Error) }

    val kind = collectionKindOf(ui.ref, ui.header?.title)

    LaunchedEffect(playbackState.error, playbackState.notice) {
        playbackState.error?.let {
            toastTone = BaNoticeTone.Error
            snackbar.showSnackbar(it)
            playback.clearError()
        }
        playbackState.notice?.let {
            toastTone = BaNoticeTone.Info
            snackbar.showSnackbar(it)
            playback.clearNotice()
        }
    }
    LaunchedEffect(ui.platformGone) { if (ui.platformGone) onPlatformGone() }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            MuseTopBar(
                title = kind.label,
                subtitle = providerLabel(ui.ref.providerId).takeIf { it.isNotBlank() },
                onBack = onBack,
                actions = {
                    BaIconButton(
                        onClick = viewModel::retry,
                        icon = Icons.Rounded.Refresh,
                        contentDescription = "刷新",
                        enabled = !ui.loading,
                    )
                },
            )

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(bottom = MuseSpacing.xxl),
            ) {
                // 头部信息卡（Route 里的 title / subtitle 先占位，元数据到达后替换）
                item(key = "header") {
                    CollectionHeaderBlock(
                        header = ui.header,
                        kind = kind,
                        songs = ui.songs,
                        total = ui.total,
                        loading = ui.loading,
                        onPlayAll = { viewModel.play(ui.songs, 0) },
                    )
                }

                item(key = "tracks-header") {
                    BaSectionHeader(
                        title = kind.sectionTitle,
                        index = "01",
                        tag = when {
                            ui.loading && ui.songs.isEmpty() -> "LOADING"
                            ui.total != null || ui.songs.isNotEmpty() -> "TRACKS · ${ui.total ?: ui.songs.size}"
                            else -> null
                        },
                    )
                }

                when {
                    // 第一页加载中：头部下面一个 BaLoading
                    ui.loading && ui.songs.isEmpty() -> item(key = "loading") {
                        BaLoading(text = "正在读取曲目…")
                    }

                    // 曲目失败且没有已加载内容：错误原文 + 重试
                    ui.failure != null && ui.songs.isEmpty() -> item(key = "failure") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = MuseSpacing.pageHorizontal),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            BaEmptyState(
                                title = "曲目读取失败",
                                message = ui.failure.orEmpty(),
                                icon = Icons.Rounded.ErrorOutline,
                                action = {
                                    BaButton(
                                        text = "重试",
                                        onClick = viewModel::retry,
                                        style = BaButtonStyle.Primary,
                                        icon = Icons.Rounded.Refresh,
                                    )
                                },
                            )
                        }
                    }

                    // 空专辑 / 空歌单 / 空榜单
                    !ui.loading && ui.songs.isEmpty() && ui.failure == null -> item(key = "empty") {
                        BaEmptyState(
                            title = "暂无曲目",
                            message = "这个合集里还没有歌曲，换一个看看吧。",
                            icon = Icons.Rounded.MusicNote,
                        )
                    }

                    else -> {
                        itemsIndexed(ui.songs, key = { _, s -> s.ref.key }) { index, song ->
                            val resolving = playbackState.resolving == song.ref.key
                            SongRow(
                                title = song.title,
                                subtitle = listOfNotNull(
                                    song.artist,
                                    song.album?.takeIf { it.isNotBlank() },
                                ).joinToString(" · "),
                                onClick = { viewModel.play(ui.songs, index) },
                                modifier = Modifier.padding(horizontal = MuseSpacing.sm),
                                coverUrl = song.coverUrl,
                                isCurrent = playerState.currentKey == song.ref.key,
                                isPlaying = playerState.isPlaying && playerState.currentKey == song.ref.key,
                                badge = if (song.isPreview) "试听" else providerLabel(song.ref.providerId).ifBlank { "在线" },
                                badgeKind = if (song.isPreview) BadgeKind.PREVIEW else BadgeKind.SOURCE,
                                index = index + 1,
                                durationText = formatDuration(song.durationMs),
                                trailing = if (resolving) {
                                    {
                                        CircularProgressIndicator(
                                            color = BaColors.CyanDeep,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(MuseSizes.iconSmall),
                                        )
                                    }
                                } else {
                                    null
                                },
                                onAddToQueue = onAddToQueue?.let { add -> { add(song) } },
                            )
                        }
                        // 追加页失败：在列表原地提示 + 重试（重试下一页，而不是整页重载）
                        if (ui.failure != null) {
                            item(key = "more-failure") {
                                BaNotice(
                                    text = ui.failure.orEmpty(),
                                    tone = BaNoticeTone.Error,
                                    modifier = Modifier.padding(
                                        horizontal = MuseSpacing.pageHorizontal,
                                        vertical = MuseSpacing.xs,
                                    ),
                                    action = {
                                        BaButton(
                                            text = "重试",
                                            onClick = if (ui.more) viewModel::loadMore else viewModel::retry,
                                            style = BaButtonStyle.White,
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                        )
                                    },
                                )
                            }
                        }
                        // 到底自动拉下一页（失败时暂停自动重试，交给上面的「重试」或「加载更多」）
                        item(key = "loadMore") {
                            LoadMoreRow(
                                more = ui.more,
                                loading = ui.loadingMore,
                                loaded = ui.songs.size,
                                autoLoad = ui.failure == null,
                                onLoadMore = viewModel::loadMore,
                            )
                        }
                    }
                }
            }
        }
        BaSnackbarHost(
            hostState = snackbar,
            tone = toastTone,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

/**
 * 头部信息卡：BaSlantCard 白色斜切强调卡 —— 封面 + 类型 tag（专辑 / 歌单 / 榜单）+ 标题 + 副标题
 * （歌手 / 创建者 / 榜单信息）+ 元数据（曲目数 + 发行 / 发布 / 更新时间）+ 可折叠简介 + 播放全部。
 */
@Composable
private fun CollectionHeaderBlock(
    header: CollectionHeader?,
    kind: CollectionKind,
    songs: List<Song>,
    total: Int?,
    loading: Boolean,
    onPlayAll: () -> Unit,
) {
    var descriptionExpanded by rememberSaveable { mutableStateOf(false) }
    val title = header?.title.orEmpty()
    val subtitle = header?.subtitle?.takeIf { it.isNotBlank() }
    val description = header?.description?.takeIf { it.isNotBlank() }
    val count = header?.trackCount ?: total
    val meta = listOfNotNull(
        count?.let { "$it 首" },
        header?.releaseDate?.takeIf { it.isNotBlank() }?.let { date ->
            when (kind) {
                CollectionKind.ALBUM -> "发行于 $date"
                CollectionKind.PLAYLIST -> "发布于 $date"
                CollectionKind.RANK -> "更新于 $date"
                CollectionKind.OTHER -> date
            }
        },
    ).joinToString(" · ")

    BaSlantCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MuseSpacing.pageHorizontal)
            .padding(top = MuseSpacing.md, bottom = MuseSpacing.xs),
        slant = 14.dp,
        contentPadding = PaddingValues(start = 26.dp, end = 24.dp, top = 16.dp, bottom = 18.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.Top) {
                // 封面头图：有图显示封面；加载中给 spinner；占位按类型用图标
                Box(
                    modifier = Modifier
                        .size(96.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(BaColors.Pale)
                        .border(1.dp, BaColors.Line, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (header?.coverUrl != null) {
                        AsyncImage(
                            model = header.coverUrl,
                            contentDescription = title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else if (loading) {
                        CircularProgressIndicator(
                            color = BaColors.CyanDeep,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(24.dp),
                        )
                    } else {
                        Icon(
                            imageVector = kind.placeholderIcon(),
                            contentDescription = null,
                            tint = BaColors.Icon,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                }
                Spacer(Modifier.width(MuseSpacing.md))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BaTag(text = kind.label, style = kind.tagStyle)
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = kind.eyebrow,
                            style = MaterialTheme.typography.labelSmall,
                            color = BaColors.Muted2,
                            letterSpacing = 1.2.sp,
                            maxLines = 1,
                        )
                    }
                    Spacer(Modifier.height(MuseSpacing.sm))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = BaColors.Navy,
                        // 长歌单 / 视频合集名允许三行，避免窄屏截断
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (subtitle != null) {
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val subLabel = kind.subtitleLabel
                            if (subLabel != null) {
                                BaTag(text = subLabel, style = BaTagStyle.Pale)
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.titleSmall,
                                color = BaColors.Blue,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                        }
                    }
                    if (meta.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelMedium,
                            color = BaColors.Muted,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // 简介：默认折叠 3 行，点开全部（保留「展开简介 / 收起简介」文案）
            if (description != null) {
                Spacer(Modifier.height(MuseSpacing.md))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = BaColors.Muted,
                    maxLines = if (descriptionExpanded) Int.MAX_VALUE else DESCRIPTION_COLLAPSED_LINES,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BaButton(
                        text = if (descriptionExpanded) "收起简介" else "展开简介",
                        onClick = { descriptionExpanded = !descriptionExpanded },
                        style = BaButtonStyle.Ghost,
                        icon = if (descriptionExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            Spacer(Modifier.height(MuseSpacing.sm))
            // 播放全部：黄色主操作（与首页「开始探索」同级）
            BaButton(
                text = "播放全部",
                onClick = onPlayAll,
                modifier = Modifier.fillMaxWidth(),
                style = BaButtonStyle.Accent,
                icon = Icons.Rounded.PlayArrow,
                enabled = songs.isNotEmpty() && !loading,
            )
        }
    }
}

/**
 * 列表底部：还有下一页时自动拉取（LaunchedEffect）+ BaButton「加载更多」兜底；
 * 到底后显示「已显示全部 N 首」的 BA 结束标记。
 */
@Composable
private fun LoadMoreRow(
    more: Boolean,
    loading: Boolean,
    loaded: Int,
    autoLoad: Boolean,
    onLoadMore: () -> Unit,
) {
    if (more) {
        LaunchedEffect(autoLoad) { if (autoLoad) onLoadMore() }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = MuseSpacing.sm),
            contentAlignment = Alignment.Center,
        ) {
            BaButton(
                text = if (loading) "正在加载更多…" else "加载更多",
                onClick = onLoadMore,
                style = BaButtonStyle.Secondary,
                icon = Icons.Rounded.ExpandMore,
                loading = loading,
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 9.dp),
            )
        }
    } else {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = MuseSpacing.lg),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MuseSpacing.sm),
            ) {
                Box(
                    modifier = Modifier
                        .width(18.dp)
                        .height(3.dp)
                        .background(BaColors.Cyan, RoundedCornerShape(2.dp)),
                )
                Text(
                    text = "已显示全部 $loaded 首",
                    style = MaterialTheme.typography.labelSmall,
                    color = BaColors.Muted,
                )
                Box(
                    modifier = Modifier
                        .width(18.dp)
                        .height(3.dp)
                        .background(BaColors.YellowFill, RoundedCornerShape(2.dp)),
                )
            }
        }
    }
}

/** 时长格式化：ms → "m:ss"；未知/无效时长返回 null（行内隐藏时长） */
private fun formatDuration(ms: Long?): String? {
    if (ms == null || ms <= 0) return null
    val s = ms / 1000
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}

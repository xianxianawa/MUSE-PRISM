package com.muse.android.ui.discover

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.muse.android.playback.OnlinePlaybackController
import com.muse.core.design.BaColors
import com.muse.core.design.MuseSizes
import com.muse.core.design.MuseSpacing
import com.muse.core.design.component.AlbumCard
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
import com.muse.core.design.component.MuseTopBar
import com.muse.core.design.component.SongRow
import com.muse.core.model.Album
import com.muse.core.model.EntityRef
import com.muse.core.model.Playlist
import com.muse.core.model.Song
import com.muse.core.model.key

/** 发现页横向封面卡宽度（1:1 封面 + 两行文字） */
private val CARD_WIDTH = 140.dp

/** 歌曲分区（每日推荐 / 新歌）首屏最多预览几首，其余已加载曲目由「更多」展开 */
private const val MAX_SONG_PREVIEW = 5

/**
 * 发现页（蔚蓝档案风格；ADR-019：按当前平台渲染，对齐 Rhine `MusicDiscover.loadSections` 的竖屏单页多区块）。
 *
 * 布局：固定顶栏（标题 + 当前平台 + 切换平台 / 刷新）→ 可滚动内容：
 * 发现概览强调卡（BaSlantCard，仅信息；刷新在顶栏 ↻）→ 各分区（BaSectionHeader + SongRow / AlbumCard）。
 * 背景由根容器 MuseApp 统一绘制，本页不铺底色。
 *
 * @param onOpenSettings 平台不支持时的「去我的切换平台」入口（切换入口只在设置里）
 * @param onOpenCollection 点击专辑/歌单 → 打开合集详情（M9.3）；带卡片的标题 / 副标题做头部占位
 * @param onAddToQueue 歌曲分区行尾的「加入播放列表」（null 时不显示入口，保持原样）
 */
@Composable
fun DiscoverScreen(
    onOpenSettings: () -> Unit,
    onOpenCollection: (ref: EntityRef, title: String, subtitle: String?) -> Unit,
    viewModel: DiscoverViewModel = hiltViewModel(),
    onBack: (() -> Unit)? = null,
    onAddToQueue: ((Song) -> Unit)? = null,
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val playback = viewModel.playback
    val playbackState by playback.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var toastTone by remember { mutableStateOf(BaNoticeTone.Error) }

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

    // 平台尚未就绪 / 正在拉分区列表时都按加载态处理
    val busy = ui.loadingSections || ui.platformName == null

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            MuseTopBar(
                title = "发现",
                subtitle = ui.platformName ?: "正在连接音源…",
                onBack = onBack,
                actions = {
                    BaIconButton(
                        onClick = viewModel::refresh,
                        icon = Icons.Rounded.Refresh,
                        contentDescription = "刷新",
                        enabled = ui.supported && !busy,
                    )
                },
            )

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(bottom = MuseSpacing.xxl),
            ) {
                when {
                    // 平台不支持发现（QQ / 酷狗 / 本地）：说明 + 引导切换
                    !ui.supported -> item(key = "unsupported") {
                        Box(Modifier.fillParentMaxHeight(), contentAlignment = Alignment.Center) {
            UnsupportedPlatform(ui.platformName, onOpenSettings)
                        }
                    }

                    busy -> {
                        item(key = "hero") {
                            DiscoverHero(
                                platformName = ui.platformName,
                                sectionCount = ui.sections.size,
                                loading = true,
                            )
                        }
                        item(key = "loading") { BaLoading(text = "正在读取发现内容…") }
                    }

                    ui.failure != null -> {
                        item(key = "hero") {
                            DiscoverHero(
                                platformName = ui.platformName,
                                sectionCount = ui.sections.size,
                                loading = false,
                            )
                        }
                        item(key = "failure") { DiscoverFailure(ui.failure.orEmpty(), viewModel::refresh) }
                    }

                    else -> {
                        item(key = "hero") {
                            DiscoverHero(
                                platformName = ui.platformName,
                                sectionCount = ui.sections.size,
                                loading = false,
                            )
                        }
                        if (ui.sections.isEmpty()) {
                            item(key = "empty") {
                                BaEmptyState(
                                    title = "暂无发现内容",
                                    message = "这个平台还没有可展示的栏目，去「搜索」找歌吧。",
                                    icon = Icons.Rounded.Explore,
                                )
                            }
                        } else {
                            itemsIndexed(ui.sections, key = { _, section -> section.id }) { index, section ->
                                SectionBlock(
                                    index = index,
                                    section = section,
                                    platformName = ui.platformName,
                                    playback = playback,
                                    resolvingKey = playbackState.resolving,
                                    onRetry = { viewModel.loadSection(section.id) },
                                    onOpenCollection = onOpenCollection,
                                    onAddToQueue = onAddToQueue,
                                    onLoadMore = viewModel::loadMore,
                                )
                            }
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

/** 发现概览强调卡：当前平台 + 栏目数 （刷新入口只在顶栏 ↻，卡内不再重复放按钮） */
@Composable
private fun DiscoverHero(
    platformName: String?,
    sectionCount: Int,
    loading: Boolean,
) {
    val name = platformName ?: "正在连接音源…"
    BaSlantCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MuseSpacing.pageHorizontal)
            .padding(top = MuseSpacing.md),
        contentPadding = PaddingValues(start = 30.dp, end = 30.dp, top = 18.dp, bottom = 18.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BaTag(text = "发现概览", style = BaTagStyle.Navy)
                Spacer(Modifier.width(MuseSpacing.sm))
                BaTag(
                    text = name,
                    style = BaTagStyle.Cyan,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            Spacer(Modifier.height(MuseSpacing.sm))
            Text(
                text = "今天，想听点什么？",
                style = MaterialTheme.typography.displaySmall,
                color = BaColors.Navy,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(MuseSpacing.xs))
            Text(
                text = when {
                    platformName == null -> "正在连接音源，加载发现栏目…"
                    loading -> "正在读取 $name 的发现栏目…"
                    sectionCount > 0 -> "当前平台：$name · $sectionCount 个栏目，歌曲点一下就能听"
                    else -> "当前平台：$name · 还没有发现栏目，稍后再来看看"
                },
                style = MaterialTheme.typography.bodySmall,
                color = BaColors.Muted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 平台不支持发现：引导去「我的」页切换平台（切换入口只在设置里） */
@Composable
private fun UnsupportedPlatform(name: String?, onOpenSettings: () -> Unit) {
    BaEmptyState(
        title = "${name ?: "当前平台"} 暂无发现页",
        message = "去「搜索」找歌，或在「曲库」里浏览收藏",
        icon = Icons.Rounded.Explore,
        action = {
            BaButton(
                text = "去音乐来源切换",
                onClick = onOpenSettings,
                style = BaButtonStyle.Primary,
                icon = Icons.Rounded.Tune,
            )
        },
        modifier = Modifier.padding(horizontal = MuseSpacing.sm),
    )
}

/** 分区列表整体加载失败：BaNotice(Error) + 重试主按钮 */
@Composable
private fun DiscoverFailure(message: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MuseSpacing.pageHorizontal)
            .padding(top = MuseSpacing.md),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BaNotice(text = message, tone = BaNoticeTone.Error)
        Spacer(Modifier.height(MuseSpacing.md))
        BaButton(
            text = "重试",
            onClick = onRetry,
            style = BaButtonStyle.Primary,
            icon = Icons.Rounded.Refresh,
        )
    }
}

/**
 * 一个分区：斜切章节牌（序号 + 标题 + 数量/还有更多 tag）→ 加载 / 错误 / 空态 / 内容。
 * 歌曲分区竖排 SongRow（预览 5 首，可「更多」展开）；专辑 / 歌单分区横向 AlbumCard。
 */
@Composable
private fun SectionBlock(
    index: Int,
    section: DiscoverSection,
    platformName: String?,
    playback: OnlinePlaybackController,
    resolvingKey: String?,
    onRetry: () -> Unit,
    onOpenCollection: (ref: EntityRef, title: String, subtitle: String?) -> Unit,
    onAddToQueue: ((Song) -> Unit)?,
    onLoadMore: (String) -> Unit,
) {
    val allSongs = section.items.isNotEmpty() && section.items.all { it is Song }
    val unit = when {
        allSongs -> "首"
        section.items.isNotEmpty() && section.items.all { it is Album } -> "张"
        else -> "个"
    }
    val tag = when {
        section.loading || section.failed || section.items.isEmpty() -> null
        else -> buildString {
            append("${section.items.size} $unit")
            if (section.more) append(" · 还有更多")
        }
    }
    // 歌曲分区首屏只预览 5 首；其余已加载曲目用「更多」展开（每个分区各自记忆，切换平台后重置）
    var expanded by rememberSaveable(section.id, platformName) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = MuseSpacing.md),
    ) {
        BaSectionHeader(
            title = section.name,
            index = (index + 1).toString().padStart(2, '0'),
            tag = tag,
        )
        when {
            section.loading -> SectionLoading(section.status)
            section.failed -> SectionFailure(section.status, onRetry)
            section.items.isEmpty() -> SectionEmpty(section.status)
            allSongs -> SongPreview(
                songs = section.items.filterIsInstance<Song>(),
                platformName = platformName,
                playback = playback,
                resolvingKey = resolvingKey,
                expanded = expanded,
                onToggleExpanded = { expanded = !expanded },
                onAddToQueue = onAddToQueue,
                more = section.more,
                loadingMore = section.loadingMore,
                loadMoreError = section.loadMoreError,
                onLoadMore = { onLoadMore(section.id) },
            )

            else -> CoverRow(
                items = section.items,
                platformName = platformName,
                onOpenCollection = onOpenCollection,
            )
        }
        if (!allSongs && (section.more || section.loadingMore || section.loadMoreError != null)) {
            LoadMoreRow(
                loadingMore = section.loadingMore,
                error = section.loadMoreError,
                onLoadMore = { onLoadMore(section.id) },
            )
        }
    }
}

/** 歌曲分区预览：SongRow（序号 + 来源 + 时长 / 解析中 spinner），超出预览数可展开 / 收起 */
@Composable
private fun SongPreview(
    songs: List<Song>,
    platformName: String?,
    playback: OnlinePlaybackController,
    resolvingKey: String?,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onAddToQueue: ((Song) -> Unit)?,
    more: Boolean,
    loadingMore: Boolean,
    loadMoreError: String?,
    onLoadMore: () -> Unit,
) {
    val visible = if (expanded) songs else songs.take(MAX_SONG_PREVIEW)
    // 行卡与首页「最近播放」一致：SongRow 自带 8dp 外边距，不额外缩进，保证列表卡略宽于章节牌
    Column(modifier = Modifier.fillMaxWidth()) {
        visible.forEachIndexed { position, song ->
            val resolving = resolvingKey == song.ref.key
            val rowTrailing: (@Composable () -> Unit)? = if (resolving) {
                {
                    CircularProgressIndicator(
                        color = BaColors.CyanDeep,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(MuseSizes.iconSmall),
                    )
                }
            } else {
                null
            }
            SongRow(
                title = song.title,
                subtitle = listOfNotNull(
                    song.artist.takeIf { it.isNotBlank() },
                    song.album?.takeIf { it.isNotBlank() },
                ).joinToString(" · "),
                onClick = { if (!resolving) playback.play(song) },
                coverUrl = song.coverUrl,
                badge = platformName,
                index = position + 1,
                durationText = formatDuration(song.durationMs),
                trailing = rowTrailing,
                onAddToQueue = onAddToQueue?.let { add -> { add(song) } },
            )
        }
        if (songs.size > MAX_SONG_PREVIEW) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MuseSpacing.pageHorizontal, vertical = MuseSpacing.xs),
                horizontalArrangement = Arrangement.End,
            ) {
                BaButton(
                    text = if (expanded) "收起" else "更多",
                    onClick = onToggleExpanded,
                    style = BaButtonStyle.Secondary,
                    icon = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
        if ((expanded || songs.size <= MAX_SONG_PREVIEW) && (more || loadingMore || loadMoreError != null)) {
            LoadMoreRow(loadingMore = loadingMore, error = loadMoreError, onLoadMore = onLoadMore)
        }
    }
}

/** 发现栏目底部「加载更多」：每次再取下一页（20 首/张），失败保留已加载内容可重试 */
@Composable
private fun LoadMoreRow(
    loadingMore: Boolean,
    error: String?,
    onLoadMore: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (!error.isNullOrBlank()) {
            Text(
                text = "加载更多失败：$error",
                style = MaterialTheme.typography.bodySmall,
                color = BaColors.ErrorText,
                modifier = Modifier.padding(horizontal = MuseSpacing.pageHorizontal, vertical = 4.dp),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MuseSpacing.pageHorizontal, vertical = MuseSpacing.xs),
            horizontalArrangement = Arrangement.End,
        ) {
            BaButton(
                text = when {
                    loadingMore -> "加载中…"
                    error != null -> "重试加载更多"
                    else -> "加载更多"
                },
                onClick = onLoadMore,
                style = BaButtonStyle.Secondary,
                enabled = !loadingMore,
                loading = loadingMore,
                icon = Icons.Rounded.ExpandMore,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}

/** 专辑 / 歌单分区：横向方形封面卡（来源徽章 + 点击进入合集详情） */
@Composable
private fun CoverRow(
    items: List<Any>,
    platformName: String?,
    onOpenCollection: (ref: EntityRef, title: String, subtitle: String?) -> Unit,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = MuseSpacing.pageHorizontal),
        horizontalArrangement = Arrangement.spacedBy(MuseSpacing.sm),
    ) {
        items(
            items = items,
            key = { item ->
                when (item) {
                    is Album -> item.ref.key
                    is Playlist -> item.ref.key
                    else -> item.hashCode()
                }
            },
        ) { item ->
            when (item) {
                is Album -> AlbumCard(
                    title = item.title,
                    subtitle = item.artist,
                    coverUrl = item.coverUrl,
                    badge = platformName,
                    onClick = { onOpenCollection(item.ref, item.title, item.artist) },
                    modifier = Modifier.width(CARD_WIDTH),
                )

                is Playlist -> AlbumCard(
                    title = item.title,
                    subtitle = playlistSubtitle(item),
                    coverUrl = item.coverUrl,
                    badge = platformName,
                    onClick = { onOpenCollection(item.ref, item.title, playlistSubtitle(item)) },
                    modifier = Modifier.width(CARD_WIDTH),
                )

                else -> {}
            }
        }
    }
}

/** 分区内加载：居中小 spinner（CyanDeep）+ 原状态文案（「正在读取…」） */
@Composable
private fun SectionLoading(status: String?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MuseSpacing.pageHorizontal, vertical = MuseSpacing.md),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(
            color = BaColors.CyanDeep,
            strokeWidth = 2.5.dp,
            modifier = Modifier.size(MuseSizes.iconSmall),
        )
        Spacer(Modifier.width(MuseSpacing.sm))
        Text(
            text = status ?: "正在读取…",
            style = MaterialTheme.typography.bodySmall,
            color = BaColors.Muted,
        )
    }
}

/** 分区加载失败：BaNotice(Error) + 内嵌「重试」按钮（原逻辑：loadSection(sectionId)） */
@Composable
private fun SectionFailure(status: String?, onRetry: () -> Unit) {
    BaNotice(
        text = status ?: "读取失败",
        tone = BaNoticeTone.Error,
        modifier = Modifier.padding(horizontal = MuseSpacing.pageHorizontal, vertical = MuseSpacing.xs),
        action = {
            BaButton(
                text = "重试",
                onClick = onRetry,
                style = BaButtonStyle.White,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            )
        },
    )
}

/** 分区空态：原 status 文案（「暂无内容」/「登录后查看每日推荐」…）作为标题 */
@Composable
private fun SectionEmpty(status: String?) {
    val title = status ?: "暂无内容"
    val needsLogin = title.contains("登录")
    BaEmptyState(
        title = title,
        message = when {
            needsLogin -> "在「音乐来源」完成登录后即可查看"
            title == "暂无内容" -> "稍后再来看看，或切换平台试试"
            else -> null
        },
        icon = if (needsLogin) Icons.AutoMirrored.Rounded.Login else Icons.Rounded.MusicNote,
    )
}

/** 歌单卡副标题：创建者 · 曲目数 */
private fun playlistSubtitle(p: Playlist): String =
    listOfNotNull(p.owner, p.trackCount?.let { "$it 首" }).joinToString(" · ").ifEmpty { "歌单" }

/** 时长格式化：ms → "m:ss"；未知/无效时长保留原 "--:--" 占位 */
private fun formatDuration(ms: Long?): String {
    if (ms == null || ms <= 0) return "--:--"
    val s = ms / 1000
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}

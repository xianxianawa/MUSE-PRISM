package com.muse.android.ui.library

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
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
import com.muse.core.design.component.AlbumCard
import com.muse.core.design.component.BaButton
import com.muse.core.design.component.BaButtonStyle
import com.muse.core.design.component.BaCard
import com.muse.core.design.component.BaEmptyState
import com.muse.core.design.component.BaGlyph
import com.muse.core.design.component.BaIconButton
import com.muse.core.design.component.BaLoading
import com.muse.core.design.component.BaNotice
import com.muse.core.design.component.BaNoticeTone
import com.muse.core.design.component.BaSnackbarHost
import com.muse.core.design.component.BaSectionHeader
import com.muse.core.design.component.BaSlantCard
import com.muse.core.design.component.BaTag
import com.muse.core.design.component.BaTagStyle
import com.muse.core.design.component.baIconChrome
import com.muse.core.design.component.BadgeKind
import com.muse.core.design.component.MuseTopBar
import com.muse.core.design.component.SongRow
import com.muse.android.prefs.FavoriteSong
import com.muse.core.model.EntityRef
import com.muse.core.model.Playlist
import com.muse.core.model.ProviderAccount
import com.muse.core.model.Song
import com.muse.core.model.key

/** 「我的歌单」横向卡宽度（和发现页一致） */
private val CARD_WIDTH = 140.dp

/**
 * 在线平台曲库（蔚蓝档案风格；ADR-019 第二步，对齐 Rhine `MusicLibrary`）：
 * 账号强调卡 → 我喜欢的音乐（数量 + 预览 + 播放全部）→ 我的歌单（AlbumCard，点开 → 合集详情）。
 *
 * 未登录给登录引导卡（去登录 → [onLogin]）；不支持 / 加载 / 错误状态保留并 BA 化。
 * 背景由根容器 `MuseApp` 统一绘制，本页不铺底色。
 *
 * @param onOpenSettings 平台不支持曲库时的「去我的切换平台」入口（切换入口只在设置里）
 * @param onLogin 未登录时「去登录」
 * @param onOpenCollection 点歌单卡 → 合集详情（M9.3）
 */
@Composable
fun OnlineLibraryScreen(
    onOpenSettings: () -> Unit,
    onLogin: () -> Unit,
    onOpenCollection: (ref: EntityRef, title: String, subtitle: String?) -> Unit,
    viewModel: OnlineLibraryViewModel = hiltViewModel(),
    onBack: (() -> Unit)? = null,
    /** 本机红心收藏（所有平台通用，显示在「我喜欢的音乐」之前） */
    favorites: List<FavoriteSong> = emptyList(),
    onPlayFavorite: ((List<FavoriteSong>, Int) -> Unit)? = null,
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val playback = viewModel.playback
    val playbackState by playback.state.collectAsStateWithLifecycle()
    val playerState by viewModel.playerState.collectAsStateWithLifecycle()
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

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            MuseTopBar(
                title = "我的歌单",
                subtitle = ui.platformName ?: "正在连接音源…",
                onBack = onBack,
                actions = {
                    BaIconButton(
                        onClick = viewModel::load,
                        icon = Icons.Rounded.Refresh,
                        contentDescription = "刷新",
                        enabled = ui.supported,
                    )
                },
            )

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(bottom = MuseSpacing.xxl),
            ) {
                // 本机红心收藏（塞壬唱片 / 本地音乐在 FavoritesPlaylistsScreen 展示；支持平台也在这里显示）
                if (favorites.isNotEmpty() && onPlayFavorite != null) {
                    item(key = "fav-header") {
                        BaSectionHeader(index = "00", title = "我的收藏", tag = "红心 · ${favorites.size} 首")
                    }
                    itemsIndexed(favorites, key = { _, f -> "fav:${f.key}" }) { index, fav ->
                        val favCurrent = playerState.currentKey == fav.key
                        SongRow(
                            title = fav.title,
                            subtitle = listOfNotNull(
                                fav.artist.takeIf { it.isNotBlank() },
                                fav.album?.takeIf { it.isNotBlank() },
                            ).joinToString(" · ").ifEmpty { "未知歌手" },
                            onClick = { onPlayFavorite(favorites, index) },
                            modifier = Modifier.padding(horizontal = MuseSpacing.sm),
                            coverUrl = fav.coverUrl,
                            isCurrent = favCurrent,
                            isPlaying = playerState.isPlaying && favCurrent,
                            badge = "收藏",
                            badgeKind = BadgeKind.SOURCE,
                            index = index + 1,
                            durationText = formatDuration(fav.durationMs),
                        )
                    }
                }
                when {
                    // 当前平台没有「我的歌单 / 喜欢的音乐」能力：说明 + 引导去「音乐来源」切换
                    !ui.supported -> item(key = "unsupported") {
                        Box(
                            modifier = Modifier.fillParentMaxHeight(),
                            contentAlignment = Alignment.Center,
                        ) {
                            BaEmptyState(
                                title = "${ui.platformName ?: "该平台"} 暂不支持我的歌单",
                                message = "当前音源没有提供「我的歌单 / 喜欢的音乐」能力，可到「音乐来源」切换平台。",
                                icon = Icons.AutoMirrored.Rounded.QueueMusic,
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
                    }

                    // 还没拿到账号信息：整页加载
                    ui.loading && ui.account == null -> item(key = "loading") {
                        Box(
                            modifier = Modifier.fillParentMaxHeight(),
                            contentAlignment = Alignment.Center,
                        ) {
                            BaLoading(text = "正在读取歌单…")
                        }
                    }

                    // 未登录：登录引导卡 + 功能说明
                    ui.account == null -> {
                        item(key = "login-hero") {
                            LoginHero(
                                platformName = ui.platformName,
                                failure = ui.failure,
                                onLogin = onLogin,
                                onRetry = viewModel::load,
                            )
                        }
                        item(key = "perks-header") {
                            BaSectionHeader(
                                title = "登录后可以",
                                index = "01",
                                tag = "WHAT YOU GET",
                            )
                        }
                        item(key = "perks") {
                            LoginPerks()
                        }
                    }

                    // 已登录但两块数据都失败且没有任何可展示内容：保留原文案错误 + 重试
                    ui.playlists.isEmpty() && ui.likedTotal == null && ui.failure != null -> {
                        item(key = "account") {
                            AccountHero(
                                account = ui.account,
                                platformName = ui.platformName,
                                loading = ui.loading,
                            )
                        }
                        item(key = "failure") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = MuseSpacing.pageHorizontal),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                BaEmptyState(
                                    title = "曲库读取失败",
                                    message = ui.failure.orEmpty(),
                                    icon = Icons.Rounded.ErrorOutline,
                                    action = {
                                        BaButton(
                                            text = "重试",
                                            onClick = viewModel::load,
                                            style = BaButtonStyle.Primary,
                                            icon = Icons.Rounded.Refresh,
                                        )
                                    },
                                )
                            }
                        }
                    }

                    else -> {
                        item(key = "account") {
                            AccountHero(
                                account = ui.account,
                                platformName = ui.platformName,
                                loading = ui.loading,
                            )
                        }
                        if (ui.failure != null) {
                            item(key = "failure-notice") {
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
                                            onClick = viewModel::load,
                                            style = BaButtonStyle.White,
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                        )
                                    },
                                )
                            }
                        }
                        // 1. 我喜欢的音乐（编号 01 的章节牌在 LikedMusicBlock 内）
                        item(key = "liked") {
                            LikedMusicBlock(
                                total = ui.likedTotal,
                                preview = ui.likedPreview,
                                platformName = ui.platformName,
                                resolvingKey = playbackState.resolving,
                                currentKey = playerState.currentKey,
                                isPlaying = playerState.isPlaying,
                                loading = ui.loading,
                                onPlay = viewModel::playLiked,
                                onPlaySong = { song, index ->
                                    // 点预览里的某一首：以预览列表为队列（VIP 曲跳过，见 playAllSkippingUnavailable）
                                    playback.playAllSkippingUnavailable(ui.likedPreview, startIndex = index)
                                },
                            )
                        }
                        // 2. 我的歌单
                        item(key = "playlists-title") {
                            BaSectionHeader(
                                title = "我的歌单",
                                index = "02",
                                tag = when {
                                    ui.playlists.isNotEmpty() -> "${ui.playlists.size} 个"
                                    ui.likedTotal != null || !ui.loading -> "0 个"
                                    else -> null
                                },
                            )
                        }
                        if (ui.playlists.isEmpty()) {
                            when {
                                ui.likedTotal != null -> item(key = "playlists-empty") {
                                    BaEmptyState(
                                        title = "还没有歌单",
                                        message = "去发现页收藏几个吧",
                                        icon = Icons.AutoMirrored.Rounded.QueueMusic,
                                    )
                                }

                                ui.loading -> item(key = "playlists-loading") {
                                    BaLoading(text = "正在读取我的歌单…")
                                }

                                ui.failure != null -> item(key = "playlists-err") {
                                    BaNotice(
                                        text = ui.failure.orEmpty(),
                                        tone = BaNoticeTone.Error,
                                        modifier = Modifier.padding(
                                            horizontal = MuseSpacing.pageHorizontal,
                                            vertical = MuseSpacing.xs,
                                        ),
                                    )
                                }
                            }
                        } else {
                            item(key = "playlists-row") {
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = MuseSpacing.pageHorizontal),
                                    horizontalArrangement = Arrangement.spacedBy(MuseSpacing.sm),
                                ) {
                                    items(ui.playlists, key = { it.ref.key }) { pl ->
                                        PlaylistCard(
                                            pl = pl,
                                            platformName = ui.platformName,
                                            onOpenCollection = onOpenCollection,
                                        )
                                    }
                                }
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

/** 已登录账号卡（BaSlantCard 强调卡）：头像 + 昵称 + 平台 / VIP 标签 + 刷新状态 */
@Composable
private fun AccountHero(
    account: ProviderAccount?,
    platformName: String?,
    loading: Boolean,
) {
    if (account == null) return
    BaSlantCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MuseSpacing.pageHorizontal)
            .padding(top = MuseSpacing.md, bottom = MuseSpacing.xs),
        slant = 14.dp,
        contentPadding = PaddingValues(start = 28.dp, end = 26.dp, top = 16.dp, bottom = 16.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BaTag(text = "在线曲库", style = BaTagStyle.Navy)
                Spacer(Modifier.width(MuseSpacing.sm))
                Text(
                    text = "ONLINE LIBRARY",
                    style = MaterialTheme.typography.labelSmall,
                    color = BaColors.Muted2,
                    letterSpacing = 1.2.sp,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(MuseSpacing.md))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(BaColors.Pale)
                        .border(1.dp, BaColors.Line, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (account.avatarUrl != null) {
                        AsyncImage(
                            model = account.avatarUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Person,
                            contentDescription = null,
                            tint = BaColors.Icon,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = MuseSpacing.md),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = account.nickname.ifBlank { "已登录用户" },
                            style = MaterialTheme.typography.titleLarge,
                            color = BaColors.Navy,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (account.isVip) {
                            Spacer(Modifier.width(6.dp))
                            BaTag(text = "VIP", style = BaTagStyle.Yellow)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (!platformName.isNullOrBlank()) {
                            BaTag(text = platformName, style = BaTagStyle.Cyan)
                        }
                        Text(
                            text = "已登录",
                            style = MaterialTheme.typography.labelSmall,
                            color = BaColors.SuccessText,
                        )
                        if (loading) {
                            Text(
                                text = "正在刷新…",
                                style = MaterialTheme.typography.labelSmall,
                                color = BaColors.Muted,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 未登录引导卡：保留「登录 xxx 后查看你的歌单和喜欢的音乐」原文案 + 黄色「去登录」主操作 */
@Composable
private fun LoginHero(
    platformName: String?,
    failure: String?,
    onLogin: () -> Unit,
    onRetry: () -> Unit,
) {
    val name = platformName ?: "音源"
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = MuseSpacing.md),
    ) {
        BaSlantCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MuseSpacing.pageHorizontal),
            slant = 14.dp,
            contentPadding = PaddingValues(start = 28.dp, end = 26.dp, top = 18.dp, bottom = 18.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BaTag(text = "在线曲库", style = BaTagStyle.Navy)
                    Spacer(Modifier.width(MuseSpacing.sm))
                    Text(
                        text = "ONLINE LIBRARY",
                        style = MaterialTheme.typography.labelSmall,
                        color = BaColors.Muted2,
                        letterSpacing = 1.2.sp,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.height(MuseSpacing.md))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .baIconChrome(fill = BaColors.Cyan, shape = RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        BaGlyph(
                            icon = Icons.AutoMirrored.Rounded.Login,
                            contentDescription = null,
                            size = 28.dp,
                            tint = BaColors.Navy,
                        )
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = MuseSpacing.md),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            BaTag(text = "未登录", style = BaTagStyle.Pale)
                            if (!platformName.isNullOrBlank()) {
                                BaTag(text = platformName, style = BaTagStyle.Cyan)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "登录 $name 后查看你的歌单和喜欢的音乐",
                            style = MaterialTheme.typography.titleMedium,
                            color = BaColors.Navy,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.height(MuseSpacing.md))
                BaButton(
                    text = "去登录",
                    onClick = onLogin,
                    modifier = Modifier.fillMaxWidth(),
                    style = BaButtonStyle.Accent,
                    icon = Icons.AutoMirrored.Rounded.Login,
                )
            }
        }
        if (failure != null) {
            BaNotice(
                text = failure,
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
    }
}

/** 未登录时的功能说明卡：告诉我喜欢与歌单两个区块登录后能做什么 */
@Composable
private fun LoginPerks() {
    Box(modifier = Modifier.padding(horizontal = MuseSpacing.pageHorizontal)) {
        BaCard {
            Column(verticalArrangement = Arrangement.spacedBy(MuseSpacing.md)) {
                PerkRow(
                    icon = Icons.Rounded.Favorite,
                    title = "我喜欢的音乐",
                    description = "同步你收藏的红心歌曲，点开就能播",
                )
                PerkRow(
                    icon = Icons.AutoMirrored.Rounded.QueueMusic,
                    title = "我的歌单",
                    description = "自建与收藏的歌单都在这里，支持整单播放",
                )
            }
        }
    }
}

/** 登录后功能说明的一行：浅蓝图标块 + 标题 + 一句说明 */
@Composable
private fun PerkRow(
    icon: ImageVector,
    title: String,
    description: String,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .baIconChrome(fill = BaColors.Cyan, shape = RoundedCornerShape(9.dp)),
            contentAlignment = Alignment.Center,
        ) {
            BaGlyph(
                icon = icon,
                contentDescription = null,
                size = 20.dp,
                tint = BaColors.Navy,
            )
        }
        Spacer(Modifier.width(MuseSpacing.md))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = BaColors.Ink,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = BaColors.Muted,
            )
        }
    }
}

/** 我喜欢的音乐：BaSectionHeader + 数量卡（BaCard + 青色「播放全部」）+ 前几首预览（SongRow） */
@Composable
private fun LikedMusicBlock(
    total: Int?,
    preview: List<Song>,
    platformName: String?,
    resolvingKey: String?,
    currentKey: String?,
    isPlaying: Boolean,
    loading: Boolean,
    onPlay: () -> Unit,
    onPlaySong: (Song, Int) -> Unit,
) {
    val countText = when {
        total == null -> "正在读取…"
        total == 0 -> "还没有喜欢的歌"
        else -> "$total 首"
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        BaSectionHeader(
            title = "我喜欢的音乐",
            index = "01",
            tag = total?.let { "共 $it 首" } ?: if (loading) "读取中…" else null,
        )
        Box(modifier = Modifier.padding(horizontal = MuseSpacing.pageHorizontal)) {
            BaCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // 封面：有预览取第一首的，没有就用爱心占位
                    val cover = preview.firstOrNull()?.coverUrl
                    Box(
                        modifier = Modifier
                            .size(60.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(BaColors.Pale)
                            .border(1.dp, BaColors.Line, RoundedCornerShape(8.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (cover != null) {
                            AsyncImage(
                                model = cover,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Favorite,
                                contentDescription = null,
                                tint = BaColors.Blue,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = MuseSpacing.md),
                    ) {
                        Text(
                            text = "我喜欢的音乐",
                            style = MaterialTheme.typography.labelMedium,
                            color = BaColors.Muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = countText,
                            style = MaterialTheme.typography.titleLarge,
                            color = BaColors.Navy,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (total != null && total > 0) {
                    Spacer(Modifier.height(MuseSpacing.md))
                    BaButton(
                        text = "播放全部",
                        onClick = onPlay,
                        modifier = Modifier.fillMaxWidth(),
                        style = BaButtonStyle.Primary,
                        icon = Icons.Rounded.PlayArrow,
                        loading = resolvingKey != null,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            }
        }
        // 预览：前几首
        if (preview.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MuseSpacing.sm, vertical = MuseSpacing.xs),
            ) {
                preview.forEachIndexed { index, song ->
                    val resolving = resolvingKey == song.ref.key
                    SongRow(
                        title = song.title,
                        subtitle = song.artist,
                        coverUrl = song.coverUrl,
                        onClick = { onPlaySong(song, index) },
                        isCurrent = currentKey == song.ref.key,
                        isPlaying = isPlaying && currentKey == song.ref.key,
                        badge = platformName,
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
                    )
                }
            }
        }
        if (total != null && total > preview.size) {
            BaNotice(
                text = "还有 ${total - preview.size} 首 · 在「喜欢的音乐」里查看全部",
                tone = BaNoticeTone.Info,
                modifier = Modifier.padding(horizontal = MuseSpacing.pageHorizontal, vertical = MuseSpacing.xs),
            )
        }
    }
}

/** 歌单卡：AlbumCard（来源徽章 = 当前平台）+ 点开进入合集详情 */
@Composable
private fun PlaylistCard(
    pl: Playlist,
    platformName: String?,
    onOpenCollection: (EntityRef, String, String?) -> Unit,
) {
    val subtitle = listOfNotNull(pl.owner, pl.trackCount?.let { "$it 首" }).joinToString(" · ").ifEmpty { "歌单" }
    AlbumCard(
        title = pl.title,
        subtitle = subtitle,
        coverUrl = pl.coverUrl,
        badge = platformName,
        onClick = { onOpenCollection(pl.ref, pl.title, subtitle) },
        modifier = Modifier.width(CARD_WIDTH),
    )
}

/** 时长格式化：ms → "m:ss"；未知/无效时长返回 null（行内隐藏时长） */
private fun formatDuration(ms: Long?): String? {
    if (ms == null || ms <= 0) return null
    val s = ms / 1000
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}

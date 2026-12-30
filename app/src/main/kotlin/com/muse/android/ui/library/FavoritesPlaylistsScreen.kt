package com.muse.android.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.muse.android.prefs.FavoriteSong
import com.muse.core.design.BaColors
import com.muse.core.design.MuseSpacing
import com.muse.core.design.component.BaButton
import com.muse.core.design.component.BaButtonStyle
import com.muse.core.design.component.BaCard
import com.muse.core.design.component.BaEmptyState
import com.muse.core.design.component.BaNotice
import com.muse.core.design.component.BaNoticeTone
import com.muse.core.design.component.BaSectionHeader
import com.muse.core.design.component.BaTag
import com.muse.core.design.component.BaTagStyle
import com.muse.core.design.component.BadgeKind
import com.muse.core.design.component.MuseTopBar
import com.muse.core.design.component.SongRow

/**
 * 「我的歌单」在无平台歌单能力的音源（塞壬唱片 / 本地音乐）下的优化版页面：
 * 这些平台没有账号、没有平台歌单，但红心收藏是本机通用的 —— 直接在这里展示「我的收藏」列表。
 *
 * @param hint 平台说明（例如「塞壬唱片无需登录，没有账号歌单；点红心收藏的歌曲会保存在这里」）
 */
@Composable
fun FavoritesPlaylistsScreen(
    platformName: String?,
    hint: String,
    favorites: List<FavoriteSong>,
    currentKey: String?,
    isPlaying: Boolean,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDiscover: (() -> Unit)? = null,
    onPlayFavorite: (List<FavoriteSong>, Int) -> Unit,
) {
    val context = LocalContext.current
    Column(modifier = Modifier.fillMaxSize()) {
        MuseTopBar(
            title = "我的歌单",
            subtitle = platformName,
            onBack = onBack,
        )
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(bottom = MuseSpacing.xxl),
        ) {
            item(key = "hint") {
                BaCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MuseSpacing.pageHorizontal)
                        .padding(top = MuseSpacing.md, bottom = MuseSpacing.xs),
                    contentPadding = PaddingValues(start = 26.dp, end = 20.dp, top = 14.dp, bottom = 14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BaTag(text = "免登录", style = BaTagStyle.Navy)
                        Spacer(Modifier.width(MuseSpacing.sm))
                        Text(
                            text = "红心收藏 · 本机保存",
                            style = MaterialTheme.typography.labelSmall,
                            color = BaColors.Muted2,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = BaColors.Muted,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    Row(
                        modifier = Modifier.padding(top = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(MuseSpacing.sm),
                    ) {
                        if (onOpenDiscover != null) {
                            BaButton(
                                text = "去发现页听歌",
                                onClick = onOpenDiscover,
                                style = BaButtonStyle.Primary,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            )
                        }
                        BaButton(
                            text = "切换平台",
                            onClick = onOpenSettings,
                            style = BaButtonStyle.Secondary,
                            icon = Icons.Rounded.Tune,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
            }

            if (favorites.isEmpty()) {
                item(key = "empty") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        BaEmptyState(
                            title = "还没有红心收藏",
                            message = "播放任意歌曲时点标题旁的 ♥，收藏会出现在这里（所有平台通用，不需要登录）",
                            icon = Icons.Rounded.FavoriteBorder,
                            action = if (onOpenDiscover != null) {
                                {
                                    BaButton(
                                        text = "去发现页听歌",
                                        onClick = onOpenDiscover,
                                        style = BaButtonStyle.Primary,
                                    )
                                }
                            } else null,
                            modifier = Modifier.padding(horizontal = MuseSpacing.sm),
                        )
                    }
                }
            } else {
                item(key = "section") {
                    BaSectionHeader(
                        index = "01",
                        title = "我的收藏",
                        tag = "红心 · ${favorites.size} 首",
                    )
                }
                item(key = "play-all") {
                    BaCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = MuseSpacing.pageHorizontal)
                            .padding(bottom = MuseSpacing.xs),
                        contentPadding = PaddingValues(start = 26.dp, end = 20.dp, top = 12.dp, bottom = 12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "已收藏 ${favorites.size} 首",
                                style = MaterialTheme.typography.titleSmall,
                                color = BaColors.Navy,
                                modifier = Modifier.weight(1f),
                            )
                            BaButton(
                                text = "播放全部",
                                onClick = { onPlayFavorite(favorites, 0) },
                                style = BaButtonStyle.Accent,
                                icon = Icons.Rounded.PlayArrow,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
                item(key = "tip") {
                    if (favorites.any { it.providerId != "local" }) {
                        BaNotice(
                            text = "点歌曲立即播放；在线歌曲播放时会重新解析音源，若已失效会自动跳过。",
                            tone = BaNoticeTone.Info,
                            modifier = Modifier.padding(
                                horizontal = MuseSpacing.pageHorizontal,
                                vertical = MuseSpacing.xs,
                            ),
                        )
                    }
                }
                itemsIndexed(favorites, key = { _, f -> "fav:${f.key}" }) { index, fav ->
                    val isCurrent = currentKey == fav.key
                    SongRow(
                        title = fav.title,
                        subtitle = listOfNotNull(
                            fav.artist.takeIf { it.isNotBlank() },
                            fav.album?.takeIf { it.isNotBlank() },
                        ).joinToString(" · ").ifEmpty { "未知歌手" },
                        onClick = { onPlayFavorite(favorites, index) },
                        modifier = Modifier.padding(horizontal = MuseSpacing.sm),
                        coverUrl = fav.coverUrl,
                        isCurrent = isCurrent,
                        isPlaying = isPlaying && isCurrent,
                        badge = "收藏",
                        badgeKind = BadgeKind.SOURCE,
                        index = index + 1,
                        durationText = formatDuration(fav.durationMs),
                    )
                }
            }
        }
    }
}

private fun formatDuration(ms: Long?): String {
    if (ms == null || ms <= 0) return "--:--"
    val s = ms / 1000
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}

package com.muse.android.ui.menu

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.muse.core.design.BaColors
import com.muse.core.design.MuseSpacing
import com.muse.core.design.component.BaBackground
import com.muse.core.design.component.BaCard
import com.muse.core.design.component.BaGlyph
import com.muse.core.design.component.BaSectionHeader
import com.muse.core.design.component.BaTag
import com.muse.core.design.component.BaTagStyle
import com.muse.core.design.component.MuseTopBar
import com.muse.core.design.component.baIconChrome

/**
 * 「播放器优先」重构（ADR-031）后的找歌入口页：播放页左上角 ≡ 进来。
 *
 * 只放「去哪找歌」：曲库 / 歌单 / 最近 / 发现，加上关于。
 * 平台切换、登录、插件管理统一走播放页 ⚙ →「音乐来源」页，这里**不再重复**。
 * （按用户反馈：偏好区「减少动效 / 桌面歌词」两个开关已移除，桌面歌词整套功能删除。）
 */
@Composable
fun MenuScreen(
    platformName: String?,
    onBack: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onOpenRecent: () -> Unit,
    onOpenDiscover: () -> Unit,
) {
    val context = LocalContext.current

    BaBackground(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            MuseTopBar(
                title = "菜单",
                subtitle = "MENU / $platformName",
                onBack = onBack,
            )
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = MuseSpacing.xl),
            ) {
                item { BaSectionHeader(index = "01", title = "找歌", tag = "BROWSE") }
                item {
                    MenuRow(
                        icon = Icons.Rounded.LibraryMusic,
                        title = "曲库",
                        subtitle = "本地歌曲 · 按专辑 / 歌手浏览",
                        onClick = onOpenLibrary,
                    )
                }
                item {
                    MenuRow(
                        icon = Icons.Rounded.PlaylistPlay,
                        title = "我的歌单",
                        subtitle = "当前平台的歌单 · 收藏 · 喜欢的音乐",
                        onClick = onOpenPlaylists,
                    )
                }
                item {
                    MenuRow(
                        icon = Icons.Rounded.History,
                        title = "最近播放",
                        subtitle = "按时间倒序，点一首直接续播",
                        onClick = onOpenRecent,
                    )
                }
                item {
                    MenuRow(
                        icon = Icons.Rounded.Explore,
                        title = "发现",
                        subtitle = "当前平台的推荐 · 榜单 · 新歌",
                        onClick = onOpenDiscover,
                    )
                }

                item { BaSectionHeader(index = "02", title = "关于", tag = "ABOUT") }
                item {
                    AboutCard(version = appVersion(context), platformName = platformName)
                }
                item {
                    Text(
                        text = "切换平台 · 账号登录 · 插件管理请点播放页右上角 ⚙",
                        style = MaterialTheme.typography.labelSmall,
                        color = BaColors.Muted2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = MuseSpacing.md),
                    )
                }
            }
        }
    }
}

@Composable
private fun MenuRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    BaCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MuseSpacing.pageHorizontal),
        onClick = onClick,
        contentPadding = PaddingValues(start = 26.dp, end = 18.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBlock(icon)
            Spacer(Modifier.width(MuseSpacing.md))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = BaColors.Navy,
                    maxLines = 1,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = BaColors.Muted,
                    maxLines = 2,
                )
            }
            Spacer(Modifier.width(MuseSpacing.sm))
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = null,
                tint = BaColors.Muted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** BA 图标块：青蓝底座 + 亮面描边 + 深色字形（对应 BA 列表卡左端的青色装饰） */
@Composable
private fun IconBlock(icon: ImageVector) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .baIconChrome(fill = BaColors.Cyan, shape = RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        BaGlyph(
            icon = icon,
            contentDescription = null,
            size = 22.dp,
            tint = BaColors.Navy,
        )
    }
}

/** 关于卡：版本 / 当前平台 / 一句声明。仓库地址定稿后可加链接 */
@Composable
private fun AboutCard(version: String, platformName: String?) {
    BaCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MuseSpacing.pageHorizontal),
        contentPadding = PaddingValues(start = 26.dp, end = 22.dp, top = 16.dp, bottom = 16.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BaTag("MUSE · PRISM", style = BaTagStyle.Navy)
                Spacer(Modifier.width(MuseSpacing.sm))
                BaTag("v$version", style = BaTagStyle.Cyan)
            }
            Spacer(Modifier.height(MuseSpacing.xs))
            Text(
                text = "Your Music. Your Space.",
                style = MaterialTheme.typography.titleLarge,
                color = BaColors.Navy,
            )
            Text(
                text = "个人项目 · 不分发不上架 · 部分音源通过非官方接口访问，使用前请阅读仓库 README 的声明。",
                style = MaterialTheme.typography.bodySmall,
                color = BaColors.Muted,
            )
            if (platformName != null) {
                Spacer(Modifier.height(MuseSpacing.xs))
                Text(
                    text = "当前平台：$platformName",
                    style = MaterialTheme.typography.labelSmall,
                    color = BaColors.Muted2,
                )
            }
        }
    }
}

private fun appVersion(context: android.content.Context): String = runCatching {
    context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
}.getOrDefault("?")

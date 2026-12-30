package com.muse.core.design.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.muse.core.design.BaColors
import com.muse.core.design.MuseSpacing

/**
 * 专辑 / 歌单卡片（BA 白卡）：白底圆角 + 细描边 + 轻阴影，1:1 封面 + 粗体标题 + 灰色副标题，
 * 左上可带来源标签。用于网格／横向列表。
 *
 * @param badge 来源徽章文案（在线内容必须可见来源），null 不显示
 * @param badgeKind 徽章类型
 */
@Composable
fun AlbumCard(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    coverUrl: String? = null,
    onLongClick: (() -> Unit)? = null,
    badge: String? = null,
    badgeKind: BadgeKind = BadgeKind.SOURCE,
) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(5.dp)
            .shadow(2.dp, shape, ambientColor = BaColors.Shadow, spotColor = BaColors.Shadow)
            .clip(shape)
            .background(BaColors.Paper)
            .border(1.dp, BaColors.LineSoft, shape)
            .clickable(onClick = onClick)
            .padding(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(7.dp))
                .background(BaColors.Pale)
                .border(1.dp, BaColors.Line, RoundedCornerShape(7.dp)),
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
                    imageVector = Icons.Rounded.Album,
                    contentDescription = null,
                    tint = BaColors.Icon,
                    modifier = Modifier.padding(MuseSpacing.xxl),
                )
            }
            if (badge != null) {
                SourceBadge(
                    text = badge,
                    kind = badgeKind,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(MuseSpacing.xs),
                )
            }
        }
        Spacer(Modifier.height(MuseSpacing.sm))
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = BaColors.Ink,
            // 歌单 / 专辑名允许两行，避免「2027抖音流行热…」这类硬截断
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = BaColors.Muted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        Spacer(Modifier.height(2.dp))
    }
}

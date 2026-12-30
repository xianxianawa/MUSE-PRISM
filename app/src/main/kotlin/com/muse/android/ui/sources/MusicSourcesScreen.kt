package com.muse.android.ui.sources

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.muse.android.platform.PlatformEntry
import com.muse.android.ui.AppViewModel
import com.muse.android.ui.plugins.PluginViewModel
import com.muse.android.ui.update.AppUpdateCard
import com.muse.android.update.UpdateViewModel
import com.muse.core.design.BaColors
import com.muse.core.design.MuseSizes
import com.muse.core.design.MuseSpacing
import com.muse.core.design.component.BaCard
import com.muse.core.design.component.BaLoading
import com.muse.core.design.component.BaSectionHeader
import com.muse.core.design.component.BaSlantCard
import com.muse.core.design.component.BaTag
import com.muse.core.design.component.BaTagStyle
import com.muse.core.design.component.MuseTopBar
import com.muse.core.model.ProviderAccount
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * 「音乐来源」页（蔚蓝档案风格，对齐 Rhine 设置里的「音乐平台」）：
 * 固定顶栏 + 2 列平台卡网格——当前平台用浅蓝底 / 青边 / BaTag「当前平台」高亮，卡片底部是登录态；
 * 末尾「+ 第三方平台插件」斜卡入口进插件管理；底部两行说明（切换会停播 / 谁支持歌单编辑）。
 *
 * 点卡片即切换（ADR-019：切换会停播，各平台账号独立）；点卡片底部登录态去登录。
 */
@Composable
fun MusicSourcesScreen(
    onBack: () -> Unit,
    onOpenPlugins: () -> Unit,
    onLogin: (providerId: String) -> Unit,
    appViewModel: AppViewModel = hiltViewModel(),
    pluginViewModel: PluginViewModel = hiltViewModel(),
    updateViewModel: UpdateViewModel = hiltViewModel(),
) {
    val platforms by appViewModel.platforms.collectAsStateWithLifecycle()
    val current by appViewModel.currentPlatform.collectAsStateWithLifecycle()
    val accounts by pluginViewModel.accounts.collectAsStateWithLifecycle()
    // 只统计「已安装且已启用」的插件：禁用 / 卸载的平台不该出现在登录能力与歌单编辑说明里
    val allPlugins by pluginViewModel.plugins.collectAsStateWithLifecycle()
    val loginCaps = remember(allPlugins) { allPlugins.filter { it.enabled } }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) pluginViewModel.refreshAccounts()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) { pluginViewModel.refreshAccounts() }

    // 哪些平台声明了 login 能力（没声明的卡片底部写「无需登录」）
    val loginCapable = remember(loginCaps) {
        loginCaps.filter { (it.manifest.capabilities?.get("login") as? JsonPrimitive)?.booleanOrNull == true }
            .map { it.manifest.id }.toSet()
    }
    // 哪些平台支持歌单编辑：MUSE 插件看 favoriteWrite / playlistWrite；
    // Rhine v2 插件把这些写在 capabilities.mutations.{likeSong,updatePlaylistTracks} 里
    val playlistEditors = remember(loginCaps) {
        loginCaps.filter { p ->
            val caps = p.manifest.capabilities
            fun cap(k: String) = (caps?.get(k) as? JsonPrimitive)?.booleanOrNull == true
            fun mut(k: String) = ((caps?.get("mutations") as? JsonObject)?.get(k) as? JsonPrimitive)?.booleanOrNull == true
            cap("playlistWrite") || cap("favoriteWrite") || mut("updatePlaylistTracks") || mut("likeSong")
        }.map { it.manifest.display?.name ?: it.manifest.id }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        MuseTopBar(
            title = "音乐来源",
            onBack = onBack,
            subtitle = "SETTINGS / 终端配置",
        )
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(top = MuseSpacing.xs, bottom = MuseSpacing.xl),
            horizontalArrangement = Arrangement.spacedBy(MuseSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(MuseSpacing.sm),
        ) {
            // 分区标题自带 16dp 左右内边距，与下方卡片的 pageHorizontal 对齐
            item(span = { GridItemSpan(2) }) {
                BaSectionHeader(
                    index = "01",
                    title = "音乐平台",
                    tag = "PLATFORMS / ${platforms.size}",
                )
            }
            if (platforms.isEmpty()) {
                item(span = { GridItemSpan(2) }) {
                    BaLoading(text = "正在读取音乐平台…")
                }
            }
            itemsIndexed(platforms, key = { _, entry -> entry.id }) { index, entry ->
                val isCurrent = entry.id == current?.id
                val acc = accounts[entry.id]
                PlatformCard(
                    entry = entry,
                    isCurrent = isCurrent,
                    needsLogin = entry.id in loginCapable,
                    account = acc,
                    onClick = { if (!isCurrent && entry.ready) appViewModel.switchPlatform(entry.id) },
                    onLogin = { onLogin(entry.id) },
                    // 网格本身无左右内边距：首列补左、次列补右，保证 16dp 页边距与 8dp 卡间距
                    modifier = Modifier.padding(
                        start = if (index % 2 == 0) MuseSpacing.pageHorizontal else 0.dp,
                        end = if (index % 2 == 1) MuseSpacing.pageHorizontal else 0.dp,
                    ),
                )
            }
            item(span = { GridItemSpan(2) }) {
                ThirdPartyEntry(
                    onOpenPlugins = onOpenPlugins,
                    modifier = Modifier.padding(
                        start = MuseSpacing.pageHorizontal,
                        end = MuseSpacing.pageHorizontal,
                        top = MuseSpacing.sm,
                    ),
                )
            }
            item(span = { GridItemSpan(2) }) {
                // LazyVerticalGrid 的 item 内容是 Box 语义：多个子元素直接平铺会叠在一起，
                // 必须用 Column 才能让说明文字依次向下排。
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = MuseSpacing.xs),
                ) {
                    GuideNote("切换平台会停止当前播放，各平台账号与个人音乐独立保存。")
                    if (playlistEditors.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        GuideNote("支持歌单编辑：${playlistEditors.joinToString("、")}")
                    }
                }
            }
            item(span = { GridItemSpan(2) }) {
                BaSectionHeader(index = "02", title = "应用更新", tag = "UPDATE")
            }
            item(span = { GridItemSpan(2) }) {
                AppUpdateCard(viewModel = updateViewModel)
            }
        }
    }
}

/**
 * 平台卡：publisher 小字（右上角「当前平台」tag 让位）→ 名称 → 描述 → 分隔线 → 登录态。
 * 当前平台用浅蓝底 + 深青边 + 左缘斜青边；未就绪（初始化中 / 出错）整卡降透明度并显示状态。
 */
@Composable
private fun PlatformCard(
    entry: PlatformEntry,
    isCurrent: Boolean,
    needsLogin: Boolean,
    account: ProviderAccount?,
    onClick: () -> Unit,
    onLogin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 未就绪（初始化中 / 出错）：整卡降透明度，底部显示状态而不是登录态
    val dim = !entry.ready && !entry.isLocal
    val status = entry.statusLabel
    val switchable = !isCurrent && entry.ready
    val cardModifier = modifier.alpha(if (dim) 0.6f else 1f)

    val content: @Composable ColumnScope.() -> Unit = {
        // publisher 左、「当前平台」tag 右；窄屏 / 大字体下 publisher 可换到第二行（如 QODER LOCAL），不硬截断
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = entry.publisher?.uppercase() ?: entry.id.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = if (isCurrent) BaColors.Navy else BaColors.Muted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (isCurrent) {
                Spacer(Modifier.width(6.dp))
                BaTag(text = "当前平台", style = BaTagStyle.Cyan)
            }
        }
        Spacer(Modifier.height(MuseSpacing.xs))
        Text(
            text = entry.name,
            style = MaterialTheme.typography.titleLarge,
            color = BaColors.Navy,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = entry.detail ?: "",
            style = MaterialTheme.typography.bodySmall,
            color = BaColors.Muted,
            // 允许 3 行：真机大字体下「搜索 · 歌词 · 播放 · 扫码/短信登录 · 替代音源」需要第三行才能完整显示
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            // 预留两行描述高度，让同排卡片底部登录态对齐
            modifier = Modifier.heightIn(min = 36.dp),
        )
        HorizontalDivider(
            color = if (isCurrent) BaColors.Line else BaColors.LineSoft,
            modifier = Modifier.padding(vertical = 6.dp),
        )
        if (dim && status != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusDot(color = BaColors.LineStrong)
                Spacer(Modifier.width(6.dp))
                Text(
                    text = status,
                    style = MaterialTheme.typography.bodySmall,
                    color = BaColors.Muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else if (needsLogin) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onLogin),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MuseSpacing.xs),
            ) {
                Text(
                    text = account?.let { "已登录 · ${it.nickname.ifBlank { it.uid }}" } ?: "未登录 / 可选择后扫码",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (account != null) BaColors.Blue else BaColors.Muted,
                    modifier = Modifier.weight(1f),
                    // 允许换到第二行：2 列卡很窄，长昵称单行会被截成「已登录 · 用户」
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (account == null) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = "登录",
                        modifier = Modifier.size(MuseSizes.iconSmall),
                        tint = BaColors.Blue,
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusDot(color = BaColors.CyanDeep)
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (entry.isLocal) "本机曲库 / 无需登录" else "无需登录",
                    style = MaterialTheme.typography.bodySmall,
                    color = BaColors.Muted,
                )
            }
        }
    }

    if (isCurrent) {
        // 当前平台：与 BaCard 同款斜切卡，选中态浅蓝底 + 深青粗边
        CurrentPlatformCard(
            modifier = cardModifier,
            onClick = if (switchable) onClick else null,
            content = content,
        )
    } else {
        BaCard(
            modifier = cardModifier,
            onClick = if (switchable) onClick else null,
            contentPadding = PaddingValues(start = 22.dp, end = 18.dp, top = 14.dp, bottom = 14.dp),
            content = content,
        )
    }
}

/** 选中态平台卡：与 [BaCard] 同款斜切平行四边形，浅蓝底 + 深青粗斜边 + 深青描边 */
@Composable
private fun CurrentPlatformCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .drawBehind {
                val sl = 14.dp.toPx()
                val h = size.height
                val w = size.width
                fun shape(dy: Float) = Path().apply {
                    moveTo(sl, dy); lineTo(w, dy); lineTo(w - sl, h + dy); lineTo(0f, h + dy); close()
                }
                drawPath(shape(4.dp.toPx()), BaColors.Shadow)
                val face = shape(0f)
                drawPath(face, BaColors.Pale)
                clipPath(face) {
                    val foot = Path().apply {
                        moveTo(0f, h); lineTo(48.dp.toPx(), h); lineTo(0f, h - 36.dp.toPx()); close()
                    }
                    drawPath(foot, BaColors.SkyDeep)
                    val t1 = Path().apply {
                        moveTo(w - 84.dp.toPx(), 0f); lineTo(w, 0f); lineTo(w, h); close()
                    }
                    drawPath(t1, BaColors.Cyan.copy(alpha = 0.18f))
                    val t2 = Path().apply {
                        moveTo(w - 40.dp.toPx(), h * 0.3f); lineTo(w - sl, h * 0.1f); lineTo(w - sl, h); close()
                    }
                    drawPath(t2, BaColors.Cyan.copy(alpha = 0.20f))
                }
                drawLine(
                    color = BaColors.CyanDeep,
                    start = Offset(sl - 2.dp.toPx(), 1.dp.toPx()),
                    end = Offset(1.dp.toPx(), h - 1.dp.toPx()),
                    strokeWidth = 6.dp.toPx(),
                )
                drawPath(face, BaColors.CyanDeep, style = Stroke(width = 1.5.dp.toPx()))
            }
            .padding(start = 22.dp, end = 18.dp, top = 14.dp, bottom = 14.dp),
        content = content,
    )
}

/** 卡片底部状态圆点（装饰） */
@Composable
private fun StatusDot(color: Color) {
    Box(
        modifier = Modifier
            .size(6.dp)
            .clip(RoundedCornerShape(50))
            .background(color),
    )
}

/** 「+ 第三方平台插件 →」斜切入口卡 */
@Composable
private fun ThirdPartyEntry(
    onOpenPlugins: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BaSlantCard(
        onClick = onOpenPlugins,
        modifier = modifier.fillMaxWidth(),
        slant = 14.dp,
        contentPadding = PaddingValues(start = 26.dp, end = 22.dp, top = 14.dp, bottom = 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(BaColors.Cyan),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    tint = BaColors.Navy,
                    modifier = Modifier.size(24.dp),
                )
            }
            Spacer(Modifier.width(MuseSpacing.md))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "第三方平台插件",
                    style = MaterialTheme.typography.titleMedium,
                    color = BaColors.Navy,
                )
                Text(
                    text = "插件市场 / 安装与管理",
                    style = MaterialTheme.typography.bodySmall,
                    color = BaColors.Muted,
                )
            }
            Spacer(Modifier.width(MuseSpacing.sm))
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = null,
                tint = BaColors.Navy,
                modifier = Modifier.size(MuseSizes.iconSmall),
            )
        }
    }
}

/** 底部说明的一行：左侧短青条 + 次要文字 */
@Composable
private fun GuideNote(text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Box(
            modifier = Modifier
                .padding(top = 3.dp)
                .width(3.dp)
                .height(12.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(BaColors.CyanDeep),
        )
        Spacer(Modifier.width(MuseSpacing.sm))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = BaColors.Muted,
            modifier = Modifier.weight(1f),
        )
    }
}

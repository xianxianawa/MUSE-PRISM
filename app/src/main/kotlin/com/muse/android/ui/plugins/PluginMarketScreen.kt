package com.muse.android.ui.plugins

import com.muse.android.BuildConfig
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Login
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.muse.core.design.BaColors
import com.muse.core.design.LocalReduceMotion
import com.muse.core.design.MuseSpacing
import com.muse.core.design.component.BaButton
import com.muse.core.design.component.BaButtonStyle
import com.muse.core.design.component.BaCard
import com.muse.core.design.component.BaDialog
import com.muse.core.design.component.BaEmptyState
import com.muse.core.design.component.BaLoading
import com.muse.core.design.component.BaNotice
import com.muse.core.design.component.BaNoticeTone
import com.muse.core.design.component.BaSectionHeader
import com.muse.core.design.component.BaTag
import com.muse.core.design.component.BaTagStyle
import com.muse.core.design.component.BaTextField
import com.muse.core.design.component.MuseTopBar
import com.muse.core.model.ProviderAccount
import com.muse.core.plugin.InstalledPlugin
import com.muse.core.plugin.MarketCompat
import com.muse.core.plugin.MarketEntry
import com.muse.core.plugin.MarketInstallState
import com.muse.core.plugin.PluginManifest
import com.muse.core.plugin.PluginMarket
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * 插件管理页（蔚蓝档案风格，对齐 Rhine「插件管理」）：固定顶栏 + 单页两段——
 * 「01 插件市场」导入插件包 / 刷新 → 市场地址卡 → 市场条目（安装 / 更新 / 重新安装 / 账号登录），
 * 「02 已安装」本地插件（详情 / 卸载 / 禁用·启用）。
 * 索引不可用时市场段显示读取失败，已安装段不受影响；Snackbar 消息逻辑保持不变。
 */
@Composable
fun PluginMarketScreen(
    onBack: () -> Unit,
    onLogin: (providerId: String) -> Unit,
    viewModel: PluginViewModel = hiltViewModel(),
) {
    val plugins by viewModel.plugins.collectAsStateWithLifecycle()
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val marketIndex by viewModel.marketIndex.collectAsStateWithLifecycle()
    val marketLoading by viewModel.marketLoading.collectAsStateWithLifecycle()
    val marketCompat by viewModel.marketCompat.collectAsStateWithLifecycle()
    val isCustomMarketUrl by viewModel.isCustomMarketUrl.collectAsStateWithLifecycle()
    val marketUrl by viewModel.marketUrl.collectAsStateWithLifecycle()
    val installing by viewModel.marketInstalling.collectAsStateWithLifecycle()
    val editingMarketUrl by viewModel.editingMarketUrl.collectAsStateWithLifecycle()
    val auditReports by viewModel.auditReports.collectAsStateWithLifecycle()
    val auditRunning by viewModel.auditRunning.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val entries = marketIndex?.getOrNull()

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshAccounts()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 进页面自动拉一次索引；之后手动刷新
    LaunchedEffect(Unit) { if (marketIndex == null) viewModel.refreshMarket() }
    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it.text); viewModel.clearMessage() }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) viewModel.installFrom(uri)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            MuseTopBar(
                title = "插件管理",
                onBack = onBack,
                subtitle = "PLUGINS / 扩展管理",
            )
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(bottom = MuseSpacing.xl),
            ) {
                // ---- 01 插件市场 ----
                item {
                    BaSectionHeader(index = "01", title = "插件市场", tag = "MARKETPLACE")
                }
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = MuseSpacing.pageHorizontal, vertical = MuseSpacing.sm),
                        horizontalArrangement = Arrangement.spacedBy(MuseSpacing.sm),
                    ) {
                        BaButton(
                            text = "导入插件包",
                            onClick = { importLauncher.launch("*/*") },
                            style = BaButtonStyle.Primary,
                            icon = Icons.Rounded.Add,
                            angle = 8f,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                            modifier = Modifier.weight(1f),
                        )
                        BaButton(
                            text = "刷新",
                            onClick = viewModel::refreshMarket,
                            enabled = !marketLoading,
                            loading = marketLoading,
                            style = BaButtonStyle.Secondary,
                            icon = Icons.Rounded.Refresh,
                            angle = 8f,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                item {
                    MarketAddressCard(
                        isCustom = isCustomMarketUrl,
                        url = marketUrl,
                        onEdit = { viewModel.setEditingMarketUrl(true) },
                    )
                }
                item {
                    MarketStatusLine(
                        loading = marketLoading,
                        entries = entries,
                        errorMessage = marketIndex?.exceptionOrNull()?.message,
                    )
                }
                if (entries != null) {
                    items(entries, key = { "m-" + it.id }) { entry ->
                        val installed = plugins.firstOrNull { it.manifest.id == entry.id }
                        val state = viewModel.marketState(entry, plugins)
                        MarketRow(
                            entry = entry,
                            state = state,
                            installedVersion = installed?.manifest?.version,
                            compat = marketCompat[entry.id] ?: MarketCompat.Unknown,
                            downloading = (installing as? MarketInstallState.Downloading)?.takeIf { it.progress.id == entry.id },
                            failed = (installing as? MarketInstallState.Failed)?.takeIf { it.id == entry.id },
                            hasLogin = (installed?.manifest?.capabilities?.get("login") as? JsonPrimitive)?.booleanOrNull == true,
                            enabled = installing !is MarketInstallState.Downloading &&
                                marketCompat[entry.id] !is MarketCompat.Incompatible,
                            onInstall = { viewModel.installFromMarket(entry) },
                            onLogin = { onLogin(entry.id) },
                        )
                    }
                }

                // ---- 02 已安装 ----
                item {
                    Spacer(Modifier.height(MuseSpacing.lg))
                    BaSectionHeader(index = "02", title = "已安装", tag = "INSTALLED / ${plugins.size}")
                }
                if (plugins.isEmpty()) {
                    item {
                        BaEmptyState(
                            title = "还没有安装任何插件",
                            message = "从上方市场安装，或「导入插件包」。",
                            icon = Icons.Rounded.Extension,
                        )
                    }
                }
                items(plugins, key = { "i-" + it.manifest.id }) { plugin ->
                    InstalledRow(
                        plugin = plugin,
                        account = accounts[plugin.manifest.id],
                        statusLabel = viewModel.statusLabel(plugin.manifest.id),
                        onToggle = { viewModel.setEnabled(plugin.manifest.id, it) },
                        onUninstall = { viewModel.uninstall(plugin.manifest.id) },
                    )
                }
                // ---- 03 音乐源验收（仅 debug 构建，ADR-029）----
                if (BuildConfig.DEBUG) {
                    item {
                        ProviderAuditPanel(
                            plugins = plugins,
                            statusLabel = viewModel::statusLabel,
                            reports = auditReports,
                            running = auditRunning,
                            onRun = viewModel::runAudit,
                            onRunAll = viewModel::runAuditAll,
                        )
                    }
                }
                item {
                    FooterNote(
                        text = "插件下载到应用数据目录；禁用后不会加载。",
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = MuseSpacing.md),
                    )
                }
            }
        }
        SnackbarHost(hostState = snackbar, modifier = Modifier.align(Alignment.BottomCenter))
    }

    if (editingMarketUrl) {
        var text by remember { mutableStateOf(marketUrl) }
        MarketUrlDialog(
            text = text,
            onTextChange = { text = it },
            onRestoreDefault = { text = PluginMarket.DEFAULT_INDEX_URL },
            onDismiss = { viewModel.setEditingMarketUrl(false) },
            onSave = {
                viewModel.setMarketUrl(text)
                viewModel.setEditingMarketUrl(false)
            },
        )
    }
}

/** 市场地址卡：默认 / 自定义 tag + 「点按修改」+ URL（超长 token 单独一行、可折两行） */
@Composable
private fun MarketAddressCard(
    isCustom: Boolean,
    url: String,
    onEdit: () -> Unit,
) {
    BaCard(
        onClick = onEdit,
        modifier = Modifier.padding(horizontal = MuseSpacing.pageHorizontal, vertical = MuseSpacing.xs),
            contentPadding = PaddingValues(start = 24.dp, end = 18.dp, top = 12.dp, bottom = 12.dp),
    ) {
        // 标签和 URL 分开两行：URL 是超长不可折行 token，放同一行会被整体挤到第二行再被 maxLines=1 裁掉
        Row(verticalAlignment = Alignment.CenterVertically) {
            BaTag(
                text = if (isCustom) "自定义" else "默认 Rhine 市场",
                style = if (isCustom) BaTagStyle.Yellow else BaTagStyle.Cyan,
            )
            Spacer(Modifier.width(MuseSpacing.sm))
            Text(
                text = "市场地址",
                style = MaterialTheme.typography.titleSmall,
                color = BaColors.Navy,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "点按修改",
                style = MaterialTheme.typography.labelSmall,
                color = BaColors.Blue,
            )
            Spacer(Modifier.width(2.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = null,
                tint = BaColors.Blue,
                modifier = Modifier.size(16.dp),
            )
        }
        Spacer(Modifier.height(MuseSpacing.xs))
        Text(
            text = url,
            style = MaterialTheme.typography.bodySmall,
            color = BaColors.Muted,
            // 自定义长地址 / 窄屏允许三行
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 市场状态行：正在读取（BaLoading）/ 读取失败（BaNotice Error）/ 已载 N 个插件（青点 + 小字） */
@Composable
private fun MarketStatusLine(
    loading: Boolean,
    entries: List<MarketEntry>?,
    errorMessage: String?,
) {
    val list = entries
    if (list == null) {
        if (loading) {
            BaLoading(
                text = "正在读取市场…",
                modifier = Modifier.padding(horizontal = MuseSpacing.pageHorizontal),
            )
        } else {
            BaNotice(
                text = "读取失败：${errorMessage ?: "点「刷新」重试"}",
                tone = BaNoticeTone.Error,
                modifier = Modifier.padding(horizontal = MuseSpacing.pageHorizontal, vertical = MuseSpacing.xs),
            )
        }
    } else {
        Row(
            modifier = Modifier.padding(horizontal = MuseSpacing.pageHorizontal, vertical = MuseSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(RoundedCornerShape(50))
                    .background(BaColors.CyanDeep),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "已载 ${list.size} 个插件",
                style = MaterialTheme.typography.labelMedium,
                color = BaColors.Muted,
            )
        }
    }
}

/** 市场条目：名称 / id / 市场版本·已安装版本 tags / 描述 / 进度 / 失败信息 / 安装·更新·重新安装 + 账号登录 */
@Composable
private fun MarketRow(
    entry: MarketEntry,
    state: MarketEntryState,
    installedVersion: String?,
    compat: MarketCompat,
    downloading: MarketInstallState.Downloading?,
    failed: MarketInstallState.Failed?,
    hasLogin: Boolean,
    enabled: Boolean,
    onInstall: () -> Unit,
    onLogin: () -> Unit,
) {
    val isUpdate = state is MarketEntryState.Update
    BaCard(
        modifier = Modifier.padding(horizontal = MuseSpacing.pageHorizontal, vertical = 5.dp),
        contentPadding = PaddingValues(start = 22.dp, end = 16.dp, top = 14.dp, bottom = 14.dp),
    ) {
        Text(
            text = entry.name,
            style = MaterialTheme.typography.titleMedium,
            color = BaColors.Navy,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = entry.id,
            style = MaterialTheme.typography.labelSmall,
            color = BaColors.Muted2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(bottom = MuseSpacing.sm),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BaTag(text = "市场版本 ${entry.version}", style = BaTagStyle.Pale)
            if (installedVersion != null) {
                BaTag(
                    text = if (isUpdate) "已安装 $installedVersion · 可更新" else "已安装 $installedVersion",
                    style = if (isUpdate) BaTagStyle.Yellow else BaTagStyle.Cyan,
                )
            }
        }
        if (entry.description.isNotBlank()) {
            Spacer(Modifier.height(MuseSpacing.sm))
            Text(
                text = entry.description,
                style = MaterialTheme.typography.bodySmall,
                color = BaColors.Muted,
            )
        }
        if (compat is MarketCompat.Incompatible) {
            Spacer(Modifier.height(MuseSpacing.sm))
            // 不兼容条目已由 PluginMarket 过滤；保留兜底提示，安装按钮此时也会禁用
            BaNotice(
                text = "本机不兼容：${compat.reason}",
                tone = BaNoticeTone.Error,
            )
        }
        if (downloading != null) {
            Spacer(Modifier.height(MuseSpacing.sm))
            BaProgressBar(
                progress = downloading.progress.fraction,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = formatBytes(downloading.progress.downloaded) +
                    (downloading.progress.total?.let { " / ${formatBytes(it)}" } ?: ""),
                style = MaterialTheme.typography.labelSmall,
                color = BaColors.Muted,
            )
        }
        if (failed != null) {
            Spacer(Modifier.height(MuseSpacing.sm))
            BaNotice(
                text = failed.message,
                tone = BaNoticeTone.Error,
            )
        }
        Spacer(Modifier.height(MuseSpacing.md))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(MuseSpacing.sm),
        ) {
            val label = when (state) {
                is MarketEntryState.NotInstalled -> "安装"
                is MarketEntryState.Update -> "更新"
                is MarketEntryState.Installed -> "重新安装"
            }
            val installStyle = when (state) {
                is MarketEntryState.NotInstalled -> BaButtonStyle.Accent
                is MarketEntryState.Update -> BaButtonStyle.Primary
                is MarketEntryState.Installed -> BaButtonStyle.Secondary
            }
            val installIcon = if (state is MarketEntryState.NotInstalled) Icons.Rounded.Add else Icons.Rounded.Refresh
            BaButton(
                text = label,
                onClick = onInstall,
                // 下载中允许 loading 态保留按钮填充色（点击仍被 loading 禁用），其余情况沿用业务 enabled
                enabled = enabled || downloading != null,
                loading = downloading != null,
                style = installStyle,
                icon = installIcon,
                angle = 8f,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                modifier = Modifier.weight(1f),
            )
            if (hasLogin) {
                BaButton(
                    text = "账号登录",
                    onClick = onLogin,
                    style = BaButtonStyle.White,
                    icon = Icons.Rounded.Login,
                    angle = 8f,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** 自绘 BA 进度条：浅蓝轨道 + 青蓝渐变已下载段；总大小未知时青蓝滑块扫过（减少动效时停中间） */
@Composable
private fun BaProgressBar(
    progress: Float?,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = LocalReduceMotion.current
    val transition = rememberInfiniteTransition(label = "market-progress")
    val sweep by transition.animateFloat(
        initialValue = -0.36f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "market-progress-sweep",
    )
    val shape = RoundedCornerShape(4.dp)
    Canvas(
        modifier = modifier
            .height(8.dp)
            .clip(shape)
            .background(BaColors.Pale)
            .border(1.dp, BaColors.Line, shape),
    ) {
        val h = size.height
        val w = size.width
        if (progress != null) {
            val fraction = progress.coerceIn(0f, 1f)
            if (fraction > 0f) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(listOf(BaColors.Cyan, BaColors.CyanDeep)),
                    size = Size(w * fraction, h),
                    cornerRadius = CornerRadius(h / 2f, h / 2f),
                )
            }
        } else {
            val segment = w * 0.36f
            val start = if (reduceMotion) (w - segment) / 2f else sweep * w
            drawRoundRect(
                color = BaColors.CyanDeep,
                topLeft = Offset(start, 0f),
                size = Size(segment, h),
                cornerRadius = CornerRadius(h / 2f, h / 2f),
            )
        }
    }
}

/** 已安装条目：名称 + 启停状态点 / 状态 pill，id·版本·发布者，横排「详情 / 卸载 / 禁用·启用」 */
@Composable
private fun InstalledRow(
    plugin: InstalledPlugin,
    account: ProviderAccount?,
    statusLabel: String,
    onToggle: (Boolean) -> Unit,
    onUninstall: () -> Unit,
) {
    var showDetail by remember { mutableStateOf(false) }
    val enabled = plugin.enabled
    BaCard(
        modifier = Modifier.padding(horizontal = MuseSpacing.pageHorizontal, vertical = 5.dp),
        contentPadding = PaddingValues(start = 22.dp, end = 16.dp, top = 14.dp, bottom = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = plugin.manifest.display?.name ?: plugin.manifest.id,
                    style = MaterialTheme.typography.titleMedium,
                    color = BaColors.Navy,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = listOfNotNull(plugin.manifest.id, plugin.manifest.version, plugin.manifest.publisher ?: plugin.manifest.license)
                        .joinToString(" / "),
                    style = MaterialTheme.typography.bodySmall,
                    color = BaColors.Muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(MuseSpacing.sm))
            PluginStatusPill(
                enabled = enabled,
                onToggle = { onToggle(!enabled) },
            )
        }
        Spacer(Modifier.height(MuseSpacing.md))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(MuseSpacing.sm),
        ) {
            BaButton(
                text = "详情",
                onClick = { showDetail = true },
                style = BaButtonStyle.Secondary,
                angle = 6f,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                modifier = Modifier.weight(1f),
            )
            BaButton(
                text = "卸载",
                onClick = onUninstall,
                style = BaButtonStyle.White,
                angle = 6f,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                modifier = Modifier.weight(1f),
            )
            BaButton(
                text = if (enabled) "禁用" else "启用",
                onClick = { onToggle(!enabled) },
                style = if (enabled) BaButtonStyle.Secondary else BaButtonStyle.Accent,
                angle = 6f,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                modifier = Modifier.weight(1f),
            )
        }
    }

    if (showDetail) {
        PluginDetailDialog(
            plugin = plugin,
            account = account,
            statusLabel = statusLabel,
            onDismiss = { showDetail = false },
        )
    }
}

/**
 * 启停状态 pill：绿点 + 已启用 / 灰点 + 已禁用。
 * 视觉 pill 约 27dp 高，外层保留 44dp 热区；点按切换（与下方「禁用 / 启用」按钮等价）。
 */
@Composable
private fun PluginStatusPill(
    enabled: Boolean,
    onToggle: () -> Unit,
) {
    Box(
        modifier = Modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onToggle)
            .padding(horizontal = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(if (enabled) BaColors.SuccessBg else BaColors.Pale)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (enabled) BaColors.SuccessText else BaColors.DisabledText),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = if (enabled) "已启用" else "已禁用",
                style = MaterialTheme.typography.labelSmall,
                color = if (enabled) BaColors.SuccessText else BaColors.Muted,
                maxLines = 1,
            )
        }
    }
}

/** 已安装插件的详情弹窗：白色字段卡内一行一个字段（Label 左、值右），字段与原实现完全一致 */
@Composable
private fun PluginDetailDialog(
    plugin: InstalledPlugin,
    account: ProviderAccount?,
    statusLabel: String,
    onDismiss: () -> Unit,
) {
    val m = plugin.manifest
    val caps = (m.capabilities as? JsonObject)?.keys?.sorted().orEmpty()
    BaDialog(
        onDismissRequest = onDismiss,
        title = m.display?.name ?: m.id,
        confirmButton = {
            BaButton(
                text = "关闭",
                onClick = onDismiss,
                style = BaButtonStyle.Secondary,
                angle = 8f,
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 9.dp),
            )
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(MuseSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BaTag(
                text = statusLabel,
                style = BaTagStyle.Pale,
                maxLines = 2,
                modifier = Modifier.weight(1f, fill = false),
            )
            BaTag(text = "v${m.version}", style = BaTagStyle.Cyan)
        }
        Spacer(Modifier.height(MuseSpacing.md))
        BaCard(
            accent = false,
            contentPadding = PaddingValues(start = 20.dp, end = 18.dp, top = 6.dp, bottom = 6.dp),
        ) {
            DetailRow("插件 ID", m.id)
            DetailRow("版本", m.version)
            DetailRow("状态", statusLabel)
            DetailRow("发布者", m.publisher ?: "—")
            m.license?.let { DetailRow("许可", it) }
            DetailRow("宿主要求", m.requiresHost)
            PluginManifest.runtimePlatforms(m)?.let { DetailRow("支持平台", it.joinToString(" / ")) }
            DetailRow("入口", m.entry.file)
            DetailRow("能力（${caps.size}）", if (caps.isEmpty()) "—" else caps.joinToString("、"))
            if (caps.contains("account")) {
                DetailRow("账号", account?.let { it.nickname.ifBlank { it.uid } } ?: "未登录")
            }
            DetailRow("目录", "files/plugins/${m.id}", last = true)
        }
    }
}

/** 详情字段行：Label 固定宽、值占满剩余宽度可换行；行间细分隔线 */
@Composable
private fun DetailRow(
    label: String,
    value: String,
    last: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 9.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = BaColors.Muted,
            modifier = Modifier.width(78.dp),
        )
        Spacer(Modifier.width(MuseSpacing.sm))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = BaColors.Ink,
            modifier = Modifier.weight(1f),
        )
    }
    if (!last) {
        HorizontalDivider(color = BaColors.LineSoft, thickness = 1.dp)
    }
}

/** 市场地址编辑弹窗：URL 输入 + 恢复默认地址 + 取消 / 保存并刷新 */
@Composable
private fun MarketUrlDialog(
    text: String,
    onTextChange: (String) -> Unit,
    onRestoreDefault: () -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    BaDialog(
        onDismissRequest = onDismiss,
        title = "市场索引地址",
        dismissButton = {
            BaButton(
                text = "取消",
                onClick = onDismiss,
                style = BaButtonStyle.White,
                angle = 8f,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
            )
        },
        confirmButton = {
            BaButton(
                text = "保存并刷新",
                onClick = onSave,
                style = BaButtonStyle.Accent,
                angle = 8f,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
            )
        },
    ) {
        BaNotice(
            text = "index.json 的 URL；本地联调可填 file:// 路径。",
            tone = BaNoticeTone.Info,
        )
        Spacer(Modifier.height(MuseSpacing.md))
        BaTextField(
            value = text,
            onValueChange = onTextChange,
            label = "URL",
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(MuseSpacing.xs))
        Row(modifier = Modifier.fillMaxWidth()) {
            BaButton(
                text = "恢复默认地址",
                onClick = onRestoreDefault,
                style = BaButtonStyle.Ghost,
                angle = 0f,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
            )
        }
    }
}

/** 底部提示的一行：左侧短青条 + 次要文字 */
@Composable
private fun FooterNote(
    text: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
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

private fun formatBytes(n: Long): String = when {
    n >= 1024 * 1024 -> "%.1f MB".format(n / 1024.0 / 1024.0)
    n >= 1024 -> "%.0f KB".format(n / 1024.0)
    else -> "$n B"
}

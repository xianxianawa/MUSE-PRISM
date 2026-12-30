package com.muse.android.ui.plugins

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Login
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.muse.core.design.BaColors
import com.muse.core.design.MuseSpacing
import com.muse.core.design.component.BaButton
import com.muse.core.design.component.BaButtonStyle
import com.muse.core.design.component.BaCard
import com.muse.core.design.component.BaEmptyState
import com.muse.core.design.component.BaNotice
import com.muse.core.design.component.BaNoticeTone
import com.muse.core.design.component.BaSectionHeader
import com.muse.core.design.component.BaSwitch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * 设置页「音源插件」区块（蔚蓝档案风格）：列表 / 启停 / 导入 / 测试搜索。
 * 逻辑与文案保持不变：空态、登录态、卸载、Snackbar 提示均沿用原实现，仅替换视觉层。
 */
@Composable
fun PluginSection(
    onLogin: (providerId: String) -> Unit = {},
    viewModel: PluginViewModel = hiltViewModel(),
) {
    val plugins by viewModel.plugins.collectAsStateWithLifecycle()
    val nodeInfo by viewModel.nodeInfo.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val searchResult by viewModel.searchResult.collectAsStateWithLifecycle()
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    // 从登录页返回时账号可能变了：页面每次回到前台都重查一次
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshAccounts()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) viewModel.installFrom(uri)
    }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it.text)
            viewModel.clearMessage()
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        BaSectionHeader(
            title = "音源插件",
            tag = "SOURCE PLUGINS / ${plugins.size}",
        )

        // Node 运行状态：小青点 + 文案
        Row(
            modifier = Modifier.padding(horizontal = MuseSpacing.pageHorizontal, vertical = MuseSpacing.xs),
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
                text = nodeInfo,
                style = MaterialTheme.typography.bodySmall,
                color = BaColors.Muted,
            )
        }

        if (plugins.isEmpty()) {
            BaEmptyState(
                title = "尚未安装音源插件",
                message = "导入 .museplugin 文件以添加网易云等在线音源。",
                icon = Icons.Rounded.Extension,
            )
        } else {
            Column(
                modifier = Modifier.padding(horizontal = MuseSpacing.pageHorizontal),
                verticalArrangement = Arrangement.spacedBy(MuseSpacing.sm),
            ) {
                plugins.forEach { plugin ->
                    val acc = accounts[plugin.manifest.id]
                    PluginSectionCard(
                        name = plugin.manifest.display?.name ?: plugin.manifest.id,
                        version = plugin.manifest.version,
                        statusLabel = viewModel.statusLabel(plugin.manifest.id),
                        detail = plugin.manifest.display?.detail,
                        enabled = plugin.enabled,
                        hasLogin = (plugin.manifest.capabilities?.get("login") as? JsonPrimitive)?.booleanOrNull == true,
                        accountLabel = acc?.let { "已登录 · ${it.nickname.ifBlank { it.uid }}" },
                        onToggle = { viewModel.setEnabled(plugin.manifest.id, it) },
                        onLogin = { onLogin(plugin.manifest.id) },
                        onUninstall = { viewModel.uninstall(plugin.manifest.id) },
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MuseSpacing.pageHorizontal, vertical = MuseSpacing.sm),
            horizontalArrangement = Arrangement.spacedBy(MuseSpacing.sm),
        ) {
            BaButton(
                text = "导入 .museplugin",
                onClick = { importLauncher.launch("*/*") },
                style = BaButtonStyle.Primary,
                icon = Icons.Rounded.Add,
                angle = 8f,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp),
                modifier = Modifier.weight(1.25f),
            )
            BaButton(
                text = "测试搜索",
                onClick = viewModel::testSearch,
                enabled = plugins.any { it.enabled },
                style = BaButtonStyle.Secondary,
                icon = Icons.Rounded.Search,
                angle = 8f,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp),
                modifier = Modifier.weight(1f),
            )
        }

        searchResult?.let {
            BaNotice(
                text = it,
                tone = BaNoticeTone.Info,
                modifier = Modifier.padding(horizontal = MuseSpacing.pageHorizontal, vertical = MuseSpacing.xs),
            )
        }

        SnackbarHost(hostState = snackbar)
        HorizontalDivider(
            color = BaColors.Line,
            modifier = Modifier.padding(vertical = MuseSpacing.sm),
        )
    }
}

/** 单个已安装音源插件：名称 / 版本·状态 / 说明 + 启停开关 + 登录 / 卸载 */
@Composable
private fun PluginSectionCard(
    name: String,
    version: String,
    statusLabel: String,
    detail: String?,
    enabled: Boolean,
    hasLogin: Boolean,
    accountLabel: String?,
    onToggle: (Boolean) -> Unit,
    onLogin: () -> Unit,
    onUninstall: () -> Unit,
) {
    BaCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 22.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.titleMedium,
                    color = BaColors.Navy,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "v$version · $statusLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = BaColors.Muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!detail.isNullOrBlank()) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = BaColors.Muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(MuseSpacing.sm))
            BaSwitch(checked = enabled, onCheckedChange = onToggle)
        }
        Spacer(Modifier.height(MuseSpacing.sm))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(MuseSpacing.sm),
        ) {
            if (hasLogin) {
                BaButton(
                    text = accountLabel ?: "登录",
                    onClick = onLogin,
                    style = if (accountLabel != null) BaButtonStyle.Secondary else BaButtonStyle.Primary,
                    icon = Icons.Rounded.Login,
                    angle = 8f,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f),
                )
            }
            BaButton(
                text = "卸载",
                onClick = onUninstall,
                style = BaButtonStyle.White,
                icon = Icons.Rounded.DeleteOutline,
                angle = 8f,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

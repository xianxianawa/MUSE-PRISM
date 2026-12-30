package com.muse.android.ui.plugins

import androidx.compose.foundation.clickable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.muse.core.design.BaColors
import com.muse.core.design.MuseSpacing
import com.muse.core.design.component.BaButton
import com.muse.core.design.component.BaButtonStyle
import com.muse.core.design.component.BaCard
import com.muse.core.design.component.BaSectionHeader
import com.muse.core.design.component.BaTag
import com.muse.core.design.component.BaTagStyle
import com.muse.core.plugin.InstalledPlugin

/**
 * 阶段二「五大音乐源验收」面板（ADR-029）。**仅 debug 构建**在插件页挂载；
 * 对每个已启用插件跑 12 项检查，逐项展示 ✓ / ✗ / — 和耗时。
 */
@Composable
fun ProviderAuditPanel(
    plugins: List<InstalledPlugin>,
    statusLabel: (String) -> String,
    reports: Map<String, ProviderAudit.Report>,
    running: Set<String>,
    onRun: (String) -> Unit,
    onRunAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Spacer(Modifier.height(MuseSpacing.lg))
        BaSectionHeader(index = "03", title = "音乐源验收", tag = "AUDIT / DEBUG")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MuseSpacing.pageHorizontal, vertical = MuseSpacing.sm),
            horizontalArrangement = Arrangement.spacedBy(MuseSpacing.sm),
        ) {
            BaButton(
                text = "全部验收",
                onClick = onRunAll,
                enabled = running.isEmpty(),
                loading = running.isNotEmpty(),
                style = BaButtonStyle.Primary,
                angle = 8f,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                modifier = Modifier.weight(1f),
            )
        }
        plugins.forEach { plugin ->
            val id = plugin.manifest.id
            AuditRow(
                title = plugin.manifest.display?.name ?: id,
                subtitle = "$id / v${plugin.manifest.version} / ${statusLabel(id)}",
                report = reports[id],
                running = id in running,
                enabled = plugin.enabled,
                onRun = { onRun(id) },
                modifier = Modifier.padding(horizontal = MuseSpacing.pageHorizontal, vertical = 6.dp),
            )
        }
        Text(
            text = "逐项调用 Provider 公开接口；✓ 通过 ✗ 失败 — 明确不支持。需登录的项在未登录时记为 ✗/—，不代表功能缺失。",
            style = MaterialTheme.typography.labelSmall,
            color = BaColors.Muted,
            modifier = Modifier.padding(horizontal = MuseSpacing.pageHorizontal + 4.dp, vertical = MuseSpacing.sm),
        )
    }
}

@Composable
private fun AuditRow(
    title: String,
    subtitle: String,
    report: ProviderAudit.Report?,
    running: Boolean,
    enabled: Boolean,
    onRun: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable(title) { mutableStateOf(false) }
    BaCard(
        modifier = modifier,
        accent = report?.let { it.failCount == 0 } ?: true,
            contentPadding = PaddingValues(start = 22.dp, end = 18.dp, top = 10.dp, bottom = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = BaColors.Ink)
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = BaColors.Muted)
                if (report != null) {
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        BaTag("✓ ${report.passCount}", style = BaTagStyle.Cyan)
                        if (report.failCount > 0) BaTag("✗ ${report.failCount}", style = BaTagStyle.Yellow)
                        if (report.unsupportedCount > 0) BaTag("— ${report.unsupportedCount}", style = BaTagStyle.Muted)
                        BaTag("${report.totalMs}ms", style = BaTagStyle.Outline)
                    }
                }
            }
            BaButton(
                text = if (running) "验收中" else if (report == null) "验收" else "重跑",
                onClick = onRun,
                enabled = enabled && !running,
                loading = running,
                style = BaButtonStyle.Secondary,
                icon = Icons.Rounded.PlayArrow,
                angle = 8f,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            )
        }
        if (report != null) {
            Text(
                text = if (expanded) "收起明细 ▲" else "查看明细 ▼",
                style = MaterialTheme.typography.labelSmall,
                color = BaColors.Navy,
                modifier = Modifier
                    .padding(top = 6.dp)
                    .clickable { expanded = !expanded }
                    .padding(vertical = 4.dp),
            )
        }
        AnimatedVisibility(
            visible = expanded && report != null,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
            ) {
                report?.checks?.forEach { c ->
                    val mark = when (c.status) { "PASS" -> "✓"; "FAIL" -> "✗"; else -> "—" }
                    val color = when (c.status) {
                        "PASS" -> BaColors.SuccessText
                        "FAIL" -> BaColors.ErrorText
                        else -> BaColors.Muted
                    }
                    Row(modifier = Modifier.padding(vertical = 3.dp)) {
                        Text(mark, color = color, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(c.name, style = MaterialTheme.typography.bodySmall, color = BaColors.Ink)
                            Text(
                                text = "${c.detail}  ·  ${c.ms}ms",
                                style = MaterialTheme.typography.labelSmall,
                                color = color,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }
            }
        }
    }
}

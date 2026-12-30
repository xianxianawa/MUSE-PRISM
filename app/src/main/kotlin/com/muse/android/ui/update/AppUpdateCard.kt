package com.muse.android.ui.update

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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.muse.android.update.UpdateViewModel
import com.muse.core.design.BaColors
import com.muse.core.design.MuseSpacing
import com.muse.core.design.component.BaButton
import com.muse.core.design.component.BaButtonStyle
import com.muse.core.design.component.BaCard
import com.muse.core.design.component.BaTag
import com.muse.core.design.component.BaTagStyle
import java.util.Locale

/**
 * 「应用更新」卡片（放在 ⚙ → 音乐来源 / 设置 页底部）：
 * 检查 GitHub 最新 Release → 下载 APK → 自动拉起系统安装。覆盖升级保留登录、插件与设置。
 * 未授予「安装未知应用」权限时先跳系统授权页，返回后自动继续安装。
 */
@Composable
fun AppUpdateCard(
    modifier: Modifier = Modifier,
    viewModel: UpdateViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var awaitingPermission by rememberSaveable { mutableStateOf(false) }

    fun startInstaller(apkPath: String) {
        runCatching { context.startActivity(viewModel.installIntent(apkPath)) }
            .onFailure { viewModel.noteInstallError(it.message ?: "未知错误") }
    }

    fun requestInstall() {
        val apk = state.apkPath ?: return
        if (viewModel.canInstallPackages()) {
            awaitingPermission = false
            startInstaller(apk)
        } else {
            awaitingPermission = true
            viewModel.notePermissionNeeded()
            runCatching { context.startActivity(viewModel.installPermissionIntent()) }
                .onFailure { viewModel.noteInstallError(it.message ?: "无法打开系统设置") }
        }
    }

    // 下载并校验完成后自动拉起安装；缺权限则先去授权
    LaunchedEffect(state.apkPath) {
        val apk = state.apkPath ?: return@LaunchedEffect
        if (viewModel.canInstallPackages()) {
            startInstaller(apk)
        } else {
            awaitingPermission = true
            viewModel.notePermissionNeeded()
            runCatching { context.startActivity(viewModel.installPermissionIntent()) }
                .onFailure { viewModel.noteInstallError(it.message ?: "无法打开系统设置") }
        }
    }

    // 从系统「安装未知应用」授权页返回后自动继续安装
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && awaitingPermission) {
                val apk = state.apkPath
                if (apk != null && viewModel.canInstallPackages()) {
                    awaitingPermission = false
                    startInstaller(apk)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BaCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MuseSpacing.pageHorizontal),
        contentPadding = PaddingValues(start = 26.dp, end = 22.dp, top = 16.dp, bottom = 16.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BaTag("应用更新", style = BaTagStyle.Cyan)
                Spacer(Modifier.width(MuseSpacing.sm))
                Text(
                    text = "当前 v${viewModel.currentVersion}",
                    style = MaterialTheme.typography.labelSmall,
                    color = BaColors.Muted2,
                )
            }
            Spacer(Modifier.height(MuseSpacing.xs))
            Text(
                text = "在 App 内检查最新版本并直接下载安装；覆盖升级，登录、插件与设置保留。",
                style = MaterialTheme.typography.bodySmall,
                color = BaColors.Muted,
            )
            Spacer(Modifier.height(MuseSpacing.sm))

            when {
                state.downloading -> {
                    val fraction = if (state.total > 0) {
                        (state.downloaded.toFloat() / state.total).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            color = BaColors.CyanDeep,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "正在下载 ${mb(state.downloaded)} / ${mb(state.total)}（${(fraction * 100).toInt()}%）",
                            style = MaterialTheme.typography.bodyMedium,
                            color = BaColors.Navy,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(BaColors.Pale),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction)
                                .height(8.dp)
                                .background(BaColors.CyanDeep),
                        )
                    }
                }

                state.apkPath != null -> {
                    Text(
                        text = "安装包已下载并通过 SHA-256 校验",
                        style = MaterialTheme.typography.bodyMedium,
                        color = BaColors.Navy,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(MuseSpacing.sm)) {
                        BaButton(
                            text = "安装更新",
                            onClick = { requestInstall() },
                            style = BaButtonStyle.Primary,
                            angle = 8f,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
                        )
                        BaButton(
                            text = "重新检查",
                            onClick = { viewModel.check() },
                            style = BaButtonStyle.Secondary,
                            angle = 8f,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
                        )
                    }
                }

                state.info != null -> {
                    val info = state.info!!
                    Text(
                        text = "发现新版本 v${info.version}" + if (info.tag != "v${info.version}") "（${info.tag}）" else "",
                        style = MaterialTheme.typography.titleMedium,
                        color = BaColors.Navy,
                    )
                    if (info.notes.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = info.notes.trim(),
                            style = MaterialTheme.typography.bodySmall,
                            color = BaColors.Muted,
                            maxLines = 8,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(MuseSpacing.sm)) {
                        BaButton(
                            text = "下载并安装",
                            onClick = { viewModel.download() },
                            style = BaButtonStyle.Accent,
                            angle = 8f,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
                        )
                        BaButton(
                            text = "重新检查",
                            onClick = { viewModel.check() },
                            style = BaButtonStyle.Secondary,
                            angle = 8f,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
                        )
                    }
                }

                state.checking -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            color = BaColors.CyanDeep,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "正在检查更新…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = BaColors.Navy,
                        )
                    }
                }

                state.upToDate -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BaTag("已是最新", style = BaTagStyle.Pale)
                        Spacer(Modifier.width(MuseSpacing.sm))
                        Text(
                            text = "当前已是最新版本 v${viewModel.currentVersion}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = BaColors.Navy,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    BaButton(
                        text = "重新检查",
                        onClick = { viewModel.check() },
                        style = BaButtonStyle.Secondary,
                        angle = 8f,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
                    )
                }

                else -> {
                    BaButton(
                        text = if (state.checked) "重新检查" else "检查更新",
                        onClick = { viewModel.check() },
                        style = BaButtonStyle.Primary,
                        angle = 8f,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
                    )
                }
            }

            state.error?.let { msg ->
                Spacer(Modifier.height(6.dp))
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = BaColors.ErrorText,
                )
            }
            state.message?.let { msg ->
                Spacer(Modifier.height(6.dp))
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = BaColors.Muted,
                )
            }
        }
    }
}

private fun mb(bytes: Long): String =
    if (bytes <= 0) "?" else String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)

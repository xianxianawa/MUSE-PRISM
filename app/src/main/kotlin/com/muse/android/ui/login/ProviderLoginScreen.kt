package com.muse.android.ui.login

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Login
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.muse.core.design.BaColors
import com.muse.core.design.MuseSpacing
import com.muse.core.design.component.BaButton
import com.muse.core.design.component.BaButtonStyle
import com.muse.core.design.component.BaCard
import com.muse.core.design.component.BaLoading
import com.muse.core.design.component.BaNotice
import com.muse.core.design.component.BaNoticeTone
import com.muse.core.design.component.BaSlantCard
import com.muse.core.design.component.BaTag
import com.muse.core.design.component.BaTagStyle
import com.muse.core.design.component.MuseTopBar
import com.muse.core.model.ProviderAccount

/**
 * 扫码登录页（蔚蓝档案风格）：获取二维码 → 白卡展示 → 轮询；成功后显示账号。
 * 固定顶栏提供返回 / 取消；错误统一用 BaNotice 展示在内容顶部。
 */
@Composable
fun ProviderLoginScreen(
    onBack: () -> Unit,
    viewModel: ProviderLoginViewModel = hiltViewModel(),
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val supportsQr by viewModel.supportsQr.collectAsStateWithLifecycle()

    Column(modifier = Modifier.fillMaxSize()) {
        MuseTopBar(
            title = ui.providerName.ifBlank { "登录音源" },
            onBack = onBack,
            subtitle = "LOGIN / 扫码登录",
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MuseSpacing.pageHorizontal, vertical = MuseSpacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ui.error?.let { error ->
                BaNotice(
                    text = error,
                    tone = BaNoticeTone.Error,
                    modifier = Modifier.padding(bottom = MuseSpacing.md),
                )
            }

            when (val phase = ui.phase) {
                is LoginPhase.Idle -> {
                    val account = ui.currentAccount
                    if (account != null) {
                        AccountCard(
                            account = account,
                            onLogout = viewModel::logout,
                            onBack = onBack,
                        )
                    } else if (supportsQr) {
                        IdlePrompt(
                            providerName = ui.providerName,
                            hint = "使用 ${ui.providerName} App 扫码登录。登录后可播放更高音质、访问收藏和每日推荐。",
                            onStart = viewModel::startQrLogin,
                            onBack = onBack,
                        )
                    } else {
                        UnsupportedCard(
                            hint = "该音源不支持登录。",
                            onBack = onBack,
                        )
                    }
                }

                is LoginPhase.Loading -> {
                    BaLoading(
                        text = "正在获取二维码…",
                        modifier = Modifier.padding(top = MuseSpacing.xxl, bottom = MuseSpacing.xxl),
                    )
                }

                is LoginPhase.QrReady -> QrPanel(
                    dataUrl = phase.session.qrImage,
                    hint = ui.pollHint,
                    expiresInMs = phase.session.expiresInMs,
                    onRefresh = viewModel::refresh,
                    onBack = onBack,
                )

                is LoginPhase.Done -> AccountCard(
                    account = phase.account,
                    onLogout = viewModel::logout,
                    onBack = onBack,
                )
            }
        }
    }
}

/** 未开始 / 未登录：斜切白卡 hero + 扫码提示 + 「获取二维码」黄按钮 + 取消 */
@Composable
private fun IdlePrompt(
    providerName: String,
    hint: String,
    onStart: () -> Unit,
    onBack: () -> Unit,
) {
    BaSlantCard(
        modifier = Modifier.fillMaxWidth(),
        slant = 14.dp,
        contentPadding = PaddingValues(start = 28.dp, end = 26.dp, top = 20.dp, bottom = 20.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BaTag("扫码登录 · QR LOGIN", style = BaTagStyle.Cyan)
            Spacer(Modifier.height(MuseSpacing.md))
            Text(
                text = "登录 ${providerName.ifBlank { "音源" }}",
                style = MaterialTheme.typography.headlineMedium,
                color = BaColors.Navy,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(MuseSpacing.sm))
            Text(
                text = hint,
                style = MaterialTheme.typography.bodyMedium,
                color = BaColors.Muted,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(MuseSpacing.lg))
            BaButton(
                text = "获取二维码",
                onClick = onStart,
                style = BaButtonStyle.Accent,
                icon = Icons.Rounded.Login,
                angle = 8f,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(MuseSpacing.sm))
            BaButton(
                text = "取消",
                onClick = onBack,
                style = BaButtonStyle.White,
                angle = 8f,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** 二维码卡：白卡 + 二维码 + 轮询状态 BaTag + 有效期 + 刷新二维码；底部取消 */
@Composable
private fun QrPanel(
    dataUrl: String,
    hint: String,
    expiresInMs: Long,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BaCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(start = 26.dp, end = 20.dp, top = 18.dp, bottom = 18.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "请使用手机 App 扫描二维码",
                    style = MaterialTheme.typography.bodySmall,
                    color = BaColors.Muted,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(MuseSpacing.md))
                // 不走 Coil：release 包 R8 后 AsyncImage 对 data: URL 解析不稳定（真机空白），
                // 这里直接解码 base64 画 Bitmap，零外部依赖
                Box(
                    modifier = Modifier
                        .size(248.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(BaColors.Paper)
                        .border(1.dp, BaColors.Line, RoundedCornerShape(8.dp))
                        .padding(6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val bitmap = remember(dataUrl) { decodeDataUrl(dataUrl) }
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = "登录二维码",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit,
                        )
                    } else {
                        Text(
                            text = "二维码解码失败",
                            color = BaColors.ErrorText,
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                Spacer(Modifier.height(MuseSpacing.md))
                // 轮询状态：「等待扫码…」浅蓝标签；「已扫码，请在手机上确认」黄色提醒
                BaTag(
                    text = hint.ifBlank { "等待扫码…" },
                    style = if (hint.contains("已扫码")) BaTagStyle.Yellow else BaTagStyle.Pale,
                    maxLines = 2,
                )
                Spacer(Modifier.height(MuseSpacing.xs))
                Text(
                    text = "二维码 ${expiresInMs / 60_000} 分钟内有效",
                    style = MaterialTheme.typography.bodySmall,
                    color = BaColors.Muted,
                )
                Spacer(Modifier.height(MuseSpacing.md))
                BaButton(
                    text = "刷新二维码",
                    onClick = onRefresh,
                    style = BaButtonStyle.Primary,
                    icon = Icons.Rounded.Refresh,
                    angle = 8f,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        Spacer(Modifier.height(MuseSpacing.sm))
        BaButton(
            text = "取消",
            onClick = onBack,
            style = BaButtonStyle.White,
            angle = 8f,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** 已登录 / 登录成功：账号卡（昵称、VIP、退出登录、返回） */
@Composable
private fun AccountCard(
    account: ProviderAccount,
    onLogout: () -> Unit,
    onBack: () -> Unit,
) {
    BaCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 26.dp, end = 20.dp, top = 20.dp, bottom = 18.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BaTag("已登录", style = BaTagStyle.Cyan)
            Spacer(Modifier.height(MuseSpacing.md))
            Text(
                text = account.nickname.ifBlank { account.uid },
                style = MaterialTheme.typography.headlineMedium,
                color = BaColors.Navy,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (account.isVip) {
                Spacer(Modifier.height(MuseSpacing.xs))
                BaTag(text = "VIP", style = BaTagStyle.Yellow)
            }
            Spacer(Modifier.height(MuseSpacing.lg))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(MuseSpacing.sm),
            ) {
                BaButton(
                    text = "退出登录",
                    onClick = onLogout,
                    style = BaButtonStyle.White,
                    icon = Icons.Rounded.Logout,
                    angle = 8f,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                    modifier = Modifier.weight(1f),
                )
                BaButton(
                    text = "返回",
                    onClick = onBack,
                    style = BaButtonStyle.Primary,
                    angle = 8f,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** 不支持登录的音源：提示 + 返回 */
@Composable
private fun UnsupportedCard(
    hint: String,
    onBack: () -> Unit,
) {
    BaCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 26.dp, end = 20.dp, top = 22.dp, bottom = 20.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = hint,
                style = MaterialTheme.typography.bodyMedium,
                color = BaColors.Muted,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(MuseSpacing.lg))
            BaButton(
                text = "返回",
                onClick = onBack,
                style = BaButtonStyle.Primary,
                angle = 8f,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** `data:image/png;base64,xxxx` → Bitmap；非 data URL 或解码失败返回 null */
private fun decodeDataUrl(dataUrl: String): android.graphics.Bitmap? {
    val comma = dataUrl.indexOf(',')
    if (comma <= 0 || !dataUrl.startsWith("data:")) return null
    return runCatching {
        Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT)
    }.map { bytes -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
}

package com.muse.android.ui.collect

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.muse.core.design.BaColors
import com.muse.core.design.MuseSpacing
import com.muse.core.design.component.BaButton
import com.muse.core.design.component.BaButtonStyle
import com.muse.core.design.component.BaCard
import com.muse.core.design.component.BaDialog
import com.muse.core.design.component.BaNotice
import com.muse.core.design.component.BaNoticeTone
import com.muse.core.design.component.BaTag
import com.muse.core.design.component.BaTagStyle
import com.muse.core.design.component.BaTextField
import com.muse.core.model.key

/**
 * 「收藏到收藏夹」弹层：
 * 1) 主弹层列出当前音源的用户歌单 / 收藏夹（B 站收藏夹、网易云 / QQ / 酷狗 / 波点自建歌单），
 *    点一个即把当前歌曲收藏进去；
 * 2) 点「新建收藏夹」切到一个短小的新建弹层（只含名称输入与按钮）——独立的短弹窗不会被软键盘挡住按钮；
 *    新建成功后立即把当前歌曲收藏进去。结果同步到平台账号，在「我的歌单」里可见。
 */
@Composable
fun CollectSheet(
    onDismiss: () -> Unit,
    viewModel: CollectViewModel = hiltViewModel(),
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var folderName by remember { mutableStateOf("") }
    var showCreate by remember { mutableStateOf(false) }
    // 上一次「已收藏」的状态会留在单例 ViewModel 里；必须等本次 open() 重置状态后再监听 done，
    // 否则再次打开弹层会被旧的 done=true 立刻关掉
    var opened by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.open()
        opened = true
    }
    LaunchedEffect(ui.done, opened) {
        if (opened && ui.done) {
            ui.message?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
            onDismiss()
        }
    }

    if (showCreate) {
        // —— 新建收藏夹：自绘短弹窗 + imePadding，保证软键盘弹出时按钮始终在键盘上方 ——
        CreateFolderDialog(
            ui = ui,
            folderName = folderName,
            onNameChange = {
                folderName = it
                viewModel.clearCreateError()
            },
            onCancel = { if (!ui.creating) showCreate = false },
            onConfirm = { viewModel.createFolderAndCollect(folderName) },
        )
        return
    }

    // —— 收藏夹列表 ——
    BaDialog(
        onDismissRequest = onDismiss,
        title = "收藏到收藏夹",
        dismissButton = {
            BaButton(
                text = "关闭",
                onClick = onDismiss,
                style = BaButtonStyle.White,
                angle = 8f,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
            )
        },
    ) {
        Text(
            text = "当前歌曲：${ui.songTitle ?: "—"}",
            style = MaterialTheme.typography.bodyMedium,
            color = BaColors.Navy,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = "${ui.platformName ?: "当前音源"} · 收藏会同步到平台账号" +
                if (ui.platformId == "bilibili") "（B 站即收藏夹）" else "（平台自建歌单）",
            style = MaterialTheme.typography.bodySmall,
            color = BaColors.Muted,
        )
        Spacer(Modifier.height(MuseSpacing.sm))

        when {
            ui.loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    color = BaColors.CyanDeep,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "正在读取收藏夹…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = BaColors.Navy,
                )
            }

            else -> {
                if (ui.playlists.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(ui.playlists, key = { it.ref.key }) { pl ->
                            val enabled = !ui.busy && !ui.creating
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(BaColors.Paper)
                                    .clickable(enabled = enabled) { viewModel.collectTo(pl) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = pl.title.ifBlank { "未命名收藏夹" },
                                        style = MaterialTheme.typography.titleSmall,
                                        color = BaColors.Navy,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val sub = listOfNotNull(
                                        pl.owner?.takeIf { it.isNotBlank() },
                                        pl.trackCount?.let { "$it 首" },
                                    ).joinToString(" · ")
                                    if (sub.isNotBlank()) {
                                        Text(
                                            text = sub,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = BaColors.Muted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                if (ui.busy) {
                                    CircularProgressIndicator(
                                        color = BaColors.CyanDeep,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(18.dp),
                                    )
                                } else {
                                    BaTag("收藏", style = BaTagStyle.Cyan)
                                }
                            }
                        }
                    }
                } else if (ui.error == null) {
                    Text(
                        text = "还没有收藏夹，点下面「新建收藏夹」创建一个。",
                        style = MaterialTheme.typography.bodySmall,
                        color = BaColors.Muted,
                    )
                }

                ui.error?.let {
                    Spacer(Modifier.height(MuseSpacing.xs))
                    BaNotice(text = it, tone = BaNoticeTone.Error)
                }

                Spacer(Modifier.height(MuseSpacing.sm))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(BaColors.LineSoft),
                )
                Spacer(Modifier.height(MuseSpacing.sm))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(MuseSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BaButton(
                        text = "新建收藏夹",
                        onClick = {
                            folderName = ""
                            viewModel.clearCreateError()
                            showCreate = true
                        },
                        style = BaButtonStyle.Secondary,
                        enabled = !ui.busy && !ui.creating,
                        angle = 8f,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
                    )
                    Text(
                        text = "新建并收藏当前歌曲",
                        style = MaterialTheme.typography.bodySmall,
                        color = BaColors.Muted,
                    )
                }
            }
        }
    }
}

/**
 * 新建收藏夹短弹窗：用 `decorFitsSystemWindows = false` + `imePadding()` 的 Dialog，
 * 让整张卡随软键盘上移；按钮就在输入框下方，输入时不会被键盘挡住（BaDialog 的固定位置在部分机型上会被键盘盖住）。
 * 键盘的「完成」键也会直接提交。
 */
@Composable
private fun CreateFolderDialog(
    ui: CollectUiState,
    folderName: String,
    onNameChange: (String) -> Unit,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            BaCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(start = 20.dp, end = 18.dp, top = 16.dp, bottom = 14.dp),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .width(4.dp)
                                .height(20.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(BaColors.Cyan),
                        )
                        Spacer(Modifier.width(9.dp))
                        Text(
                            text = "新建收藏夹",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold,
                            color = BaColors.Navy,
                        )
                    }
                    Spacer(Modifier.height(MuseSpacing.xs))
                    Text(
                        text = "当前歌曲：${ui.songTitle ?: "—"}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = BaColors.Navy,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(MuseSpacing.sm))
                    BaTextField(
                        value = folderName,
                        onValueChange = onNameChange,
                        placeholder = "收藏夹名称（如：通勤听）",
                        label = "收藏夹名称",
                        singleLine = true,
                        enabled = !ui.creating,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (folderName.isNotBlank() && !ui.creating) onConfirm()
                            },
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    ui.createError?.let {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = BaColors.ErrorText,
                        )
                    }
                    Spacer(Modifier.height(MuseSpacing.sm))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(MuseSpacing.sm, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BaButton(
                            text = "取消",
                            onClick = onCancel,
                            style = BaButtonStyle.White,
                            enabled = !ui.creating,
                            angle = 8f,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
                        )
                        BaButton(
                            text = "新建并收藏",
                            onClick = onConfirm,
                            style = BaButtonStyle.Accent,
                            loading = ui.creating,
                            enabled = folderName.isNotBlank() && !ui.busy,
                            angle = 8f,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "新建后会立即把当前歌曲收藏进去，并同步到 ${ui.platformName ?: "平台账号"}。",
                        style = MaterialTheme.typography.bodySmall,
                        color = BaColors.Muted,
                    )
                }
            }
        }
    }
}

package com.muse.android.ui.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.muse.core.database.entity.SongEntity
import com.muse.core.design.BaColors
import com.muse.core.design.MuseSpacing
import com.muse.core.design.component.BaButton
import com.muse.core.design.component.BaButtonStyle
import com.muse.core.design.component.BaEmptyState
import com.muse.core.design.component.BaLoading
import com.muse.core.design.component.BaNotice
import com.muse.core.design.component.BaNoticeTone
import com.muse.core.design.component.BaSectionHeader
import com.muse.core.design.component.BaSlantCard
import com.muse.core.design.component.BaTag
import com.muse.core.design.component.BaTagStyle
import com.muse.core.design.component.BadgeKind
import com.muse.core.design.component.MuseTopBar
import com.muse.core.design.component.SongRow
import com.muse.core.player.PlayerController
import com.muse.core.player.local.LocalLibraryScanner
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.delay

/**
 * 本地曲库页（蔚蓝档案风格）：固定顶栏（重新扫描）→ 概览强调卡（曲库总数 / 扫描结果 / 播放全部）→
 * 「本地歌曲」SongRow 列表（序号 / 来源 / 时长 / 当前曲目指示）。
 *
 * 背景由根容器 `MuseApp` 统一绘制，本页不铺底色；扫描与播放逻辑仍由 [LibraryViewModel] 负责。
 *
 * 行数据类型是 Room 的 [SongEntity]（不是 core:model 的 Song），所以 [onAddToQueue] 以 SongEntity 回调，
 * 接线方可直接按 `song.key` 交给队列逻辑（避免 `local:imported:` 键在转 Song 时丢失）。
 */
@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel = hiltViewModel(),
    onBack: (() -> Unit)? = null,
    onAddToQueue: ((SongEntity) -> Unit)? = null,
) {
    val songs by viewModel.songs.collectAsStateWithLifecycle()
    val ui by viewModel.ui.collectAsStateWithLifecycle()

    // SAF 多选音频：选定后复制进 app 自有目录（不需要存储权限），再重扫入库
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris -> viewModel.importSongs(uris) }
    val pickAudio = { importLauncher.launch(arrayOf("audio/*")) }

    // 导入结果提示 4 秒后自动消失
    LaunchedEffect(ui.importNotice) {
        if (ui.importNotice != null) {
            delay(4000)
            viewModel.clearImportNotice()
        }
    }

    // 当前播放状态只读：LibraryViewModel 没有暴露 playerState，而本任务只允许改三个页面文件；
    // 这里用 Hilt EntryPoint 读取应用内同一个 PlayerController 单例（不改 ViewModel 业务逻辑）。
    val appContext = LocalContext.current.applicationContext
    val playerController = remember(appContext) {
        EntryPointAccessors.fromApplication(appContext, LibraryPlayerEntryPoint::class.java).playerController()
    }
    val playerState by playerController.state.collectAsStateWithLifecycle()

    Column(modifier = Modifier.fillMaxSize()) {
        MuseTopBar(
            title = "曲库",
            subtitle = "本地音乐",
            onBack = onBack,
            actions = {
                BaButton(
                    text = "导入",
                    onClick = pickAudio,
                    modifier = Modifier.padding(end = MuseSpacing.xs),
                    style = BaButtonStyle.Primary,
                    enabled = !ui.importing && !ui.scanning,
                    loading = ui.importing,
                    icon = Icons.Rounded.FileOpen,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                )
                BaButton(
                    text = "重新扫描",
                    onClick = viewModel::scan,
                    modifier = Modifier.padding(end = MuseSpacing.xs),
                    style = BaButtonStyle.Secondary,
                    enabled = !ui.scanning,
                    loading = ui.scanning,
                    icon = Icons.Rounded.Refresh,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                )
            },
        )

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(bottom = MuseSpacing.xxl),
        ) {
            ui.importNotice?.let { notice ->
                item(key = "import-notice") {
                    BaNotice(
                        text = notice,
                        tone = BaNoticeTone.Success,
                        modifier = Modifier.padding(
                            horizontal = MuseSpacing.pageHorizontal,
                            vertical = MuseSpacing.xs,
                        ),
                    )
                }
            }
            when {
                // 首次扫描：还没有任何歌曲可显示
                songs.isEmpty() && ui.scanning -> item(key = "loading") {
                    Box(
                        modifier = Modifier.fillParentMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        BaLoading(text = "正在扫描本地音乐…")
                    }
                }

                // 扫描失败且曲库为空：错误 + 权限提示 + 重新扫描
                songs.isEmpty() && ui.error != null -> item(key = "error") {
                    LocalLibraryError(
                        message = ui.error.orEmpty(),
                        onRescan = viewModel::scan,
                    )
                }

                // 扫描已完成但 Room 列表还没推过来：短暂读取态，避免闪现「没有找到本地音乐」
                songs.isEmpty() && (ui.scanResult?.total ?: 0) > 0 -> item(key = "reading") {
                    Box(
                        modifier = Modifier.fillParentMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        BaLoading(text = "正在读取本地曲库…")
                    }
                }

                // 扫描完成但没有本地音乐
                songs.isEmpty() -> item(key = "empty") {
                    Box(
                        modifier = Modifier.fillParentMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        BaEmptyState(
                            title = "没有找到本地音乐",
                            message = "点「导入歌曲」从文件管理器选音频；或把音乐文件放进设备后点「重新扫描」。",
                            icon = Icons.Rounded.LibraryMusic,
                            action = {
                                Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(MuseSpacing.sm)) {
                                    BaButton(
                                        text = "导入歌曲",
                                        onClick = pickAudio,
                                        style = BaButtonStyle.Primary,
                                        icon = Icons.Rounded.FileOpen,
                                        enabled = !ui.importing,
                                        loading = ui.importing,
                                    )
                                    BaButton(
                                        text = "重新扫描",
                                        onClick = viewModel::scan,
                                        style = BaButtonStyle.Secondary,
                                        icon = Icons.Rounded.Refresh,
                                    )
                                }
                            },
                        )
                    }
                }

                else -> {
                    item(key = "hero") {
                        LocalLibraryHero(
                            songCount = songs.size,
                            scanResult = ui.scanResult,
                            scanning = ui.scanning,
                            onPlayAll = { viewModel.play(songs, 0) },
                        )
                    }
                    if (ui.scanning) {
                        item(key = "scanning-notice") {
                            BaNotice(
                                text = "正在扫描本地音乐…",
                                tone = BaNoticeTone.Info,
                                modifier = Modifier.padding(
                                    horizontal = MuseSpacing.pageHorizontal,
                                    vertical = MuseSpacing.xs,
                                ),
                            )
                        }
                    }
                    if (ui.error != null) {
                        item(key = "error-notice") {
                            BaNotice(
                                text = ui.error.orEmpty(),
                                tone = BaNoticeTone.Error,
                                modifier = Modifier.padding(
                                    horizontal = MuseSpacing.pageHorizontal,
                                    vertical = MuseSpacing.xs,
                                ),
                                action = {
                                    BaButton(
                                        text = "重试",
                                        onClick = viewModel::scan,
                                        style = BaButtonStyle.White,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    )
                                },
                            )
                        }
                    }
                    item(key = "section") {
                        BaSectionHeader(
                            title = "本地歌曲",
                            index = "01",
                            tag = "共 ${songs.size} 首",
                        )
                    }
                    itemsIndexed(songs, key = { _, song -> song.key }) { index, song ->
                        val isCurrent = playerState.currentKey == song.key
                        SongRow(
                            title = song.title,
                            subtitle = listOfNotNull(
                                song.artist.takeIf { it.isNotBlank() },
                                song.album?.takeIf { it.isNotBlank() },
                            ).joinToString(" · ").ifEmpty { "本地音乐" },
                            onClick = { viewModel.play(songs, index) },
                            modifier = Modifier.padding(horizontal = MuseSpacing.sm),
                            coverUrl = song.coverUrl,
                            isCurrent = isCurrent,
                            isPlaying = playerState.isPlaying && isCurrent,
                            badge = "本地",
                            badgeKind = BadgeKind.SOURCE,
                            index = index + 1,
                            durationText = formatDuration(song.durationMs),
                            onAddToQueue = onAddToQueue?.let { add -> { add(song) } },
                        )
                    }
                }
            }
        }
    }
}

/** 本地曲库概览强调卡：歌曲总数 + 上次扫描结果 + 「播放全部」（黄色主操作） */
@Composable
private fun LocalLibraryHero(
    songCount: Int,
    scanResult: LocalLibraryScanner.ScanResult?,
    scanning: Boolean,
    onPlayAll: () -> Unit,
) {
    val scanText = when {
        scanning -> "正在扫描本地音乐…"
        scanResult == null -> "尚未扫描"
        scanResult.added > 0 || scanResult.updated > 0 ->
            "新增 ${scanResult.added} 更新 ${scanResult.updated}" +
                if (scanResult.removed > 0) " · 移除 ${scanResult.removed}" else ""

        scanResult.removed > 0 -> "移除 ${scanResult.removed}"
        else -> "曲库已是最新"
    }
    BaSlantCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MuseSpacing.pageHorizontal)
            .padding(top = MuseSpacing.md, bottom = MuseSpacing.xs),
        slant = 14.dp,
        contentPadding = PaddingValues(start = 28.dp, end = 26.dp, top = 18.dp, bottom = 18.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BaTag(text = "本地曲库", style = BaTagStyle.Navy)
                Spacer(Modifier.width(MuseSpacing.sm))
                Text(
                    text = "LOCAL LIBRARY",
                    style = MaterialTheme.typography.labelSmall,
                    color = BaColors.Muted2,
                    letterSpacing = 1.2.sp,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(MuseSpacing.sm))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = songCount.toString(),
                    style = MaterialTheme.typography.displayLarge,
                    color = BaColors.Navy,
                )
                Spacer(Modifier.width(6.dp))
                Column(modifier = Modifier.padding(bottom = 5.dp)) {
                    Text(
                        text = "首歌曲",
                        style = MaterialTheme.typography.titleSmall,
                        color = BaColors.Ink,
                    )
                    Text(
                        text = scanText,
                        style = MaterialTheme.typography.labelSmall,
                        color = BaColors.Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(MuseSpacing.md))
            BaButton(
                text = "播放全部",
                onClick = onPlayAll,
                modifier = Modifier.fillMaxWidth(),
                style = BaButtonStyle.Accent,
                icon = Icons.Rounded.PlayArrow,
                enabled = songCount > 0,
            )
        }
    }
}

/**
 * 曲库为空且扫描失败：错误原文（BaNotice）+ 空态说明（权限错误给权限引导，其它错误给重试引导）。
 */
@Composable
private fun LocalLibraryError(
    message: String,
    onRescan: () -> Unit,
) {
    val permission = message.contains("权限")
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MuseSpacing.pageHorizontal)
            .padding(top = MuseSpacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BaNotice(
            text = message,
            tone = BaNoticeTone.Error,
        )
        BaEmptyState(
            title = "无法读取本地音乐",
            message = if (permission) {
                "请在系统设置中允许 PRISM 访问音频文件，然后重新扫描。"
            } else {
                "扫描时出了点问题，请稍后重试。"
            },
            icon = if (permission) Icons.Rounded.Lock else Icons.Rounded.ErrorOutline,
            action = {
                BaButton(
                    text = "重新扫描",
                    onClick = onRescan,
                    style = BaButtonStyle.Primary,
                    icon = Icons.Rounded.Refresh,
                )
            },
        )
    }
}

/** 时长格式化：ms → "m:ss"；未知/无效时长保留原 "--:--" 占位 */
private fun formatDuration(ms: Long?): String {
    if (ms == null || ms <= 0) return "--:--"
    val s = ms / 1000
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}

/**
 * 只读访问播放状态：本任务只允许修改三个页面文件、不碰 [LibraryViewModel]，
 * 因此通过 Hilt EntryPoint 拿到应用内同一个 [PlayerController] 单例。
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface LibraryPlayerEntryPoint {
    fun playerController(): PlayerController
}

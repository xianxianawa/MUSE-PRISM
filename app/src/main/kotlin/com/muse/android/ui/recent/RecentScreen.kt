package com.muse.android.ui.recent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.muse.core.database.entity.SongEntity
import com.muse.core.design.component.BaBackground
import com.muse.core.design.BaColors
import com.muse.core.design.MuseSpacing
import com.muse.core.design.component.BaEmptyState
import com.muse.core.design.component.BaNotice
import com.muse.core.design.component.BaNoticeTone
import com.muse.core.design.component.BaSectionHeader
import com.muse.core.design.component.MuseTopBar
import com.muse.core.design.component.SongRow

/**
 * 最近播放（ADR-031）：菜单 → 二级页面；点一首直接续播。
 *
 * 行的数据类型是 Room 的 [SongEntity]（不是 core:model 的 Song），所以 [onAddToQueue] 以 SongEntity 回调，
 * 接线方可直接按 `song.key` 交给队列逻辑（避免本地导入曲 `local:imported:` 键在转 Song 时丢失）。
 */
@Composable
fun RecentScreen(
    onBack: () -> Unit,
    viewModel: RecentViewModel = hiltViewModel(),
    onAddToQueue: ((SongEntity) -> Unit)? = null,
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val player by viewModel.playerState.collectAsStateWithLifecycle()
    val platform by viewModel.currentPlatform.collectAsStateWithLifecycle()
    val platformName = platform?.let { viewModel.platformName(it.id) }

    BaBackground(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            MuseTopBar(
                title = "最近播放",
                subtitle = "RECENT · ${platformName ?: "未选择音源"} · ${ui.recent.size}",
                onBack = onBack,
            )
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = MuseSpacing.xl),
            ) {
                ui.error?.let { msg ->
                    item(key = "error") {
                        BaNotice(
                            text = msg,
                            tone = BaNoticeTone.Error,
                            modifier = Modifier.padding(horizontal = MuseSpacing.pageHorizontal, vertical = MuseSpacing.sm),
                        )
                    }
                }
                ui.notice?.let { msg ->
                    item(key = "notice") {
                        BaNotice(
                            text = msg,
                            tone = BaNoticeTone.Info,
                            modifier = Modifier.padding(horizontal = MuseSpacing.pageHorizontal, vertical = MuseSpacing.sm),
                        )
                    }
                }
                if (ui.recent.isEmpty()) {
                    item {
                        BaEmptyState(
                            title = "还没有播放记录",
                            message = if (platformName != null) {
                                "在「$platformName」里播放歌曲后，会出现在这里；切换平台会显示对应平台的记录。"
                            } else {
                                "搜一首歌播放后，会出现在这里。"
                            },
                            icon = Icons.Rounded.MusicNote,
                        )
                    }
                } else {
                    itemsIndexed(ui.recent, key = { _, s -> s.key }) { idx, song ->
                        val busy = ui.busyKey == song.key
                        val trailing: (@Composable () -> Unit)? = if (busy) {
                            {
                                CircularProgressIndicator(
                                    color = BaColors.CyanDeep,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        } else {
                            null
                        }
                        SongRow(
                            title = song.title,
                            subtitle = listOfNotNull(song.artist.takeIf { it.isNotBlank() }, song.album?.takeIf { it.isNotBlank() })
                                .joinToString(" · "),
                            onClick = { viewModel.playRecent(song) },
                            coverUrl = song.coverUrl,
                            isCurrent = player.currentKey == song.key,
                            isPlaying = player.isPlaying,
                            badge = viewModel.platformName(song.providerId),
                            index = idx + 1,
                            durationText = formatDuration(song.durationMs),
                            trailing = trailing,
                            onAddToQueue = onAddToQueue?.let { add -> { add(song) } },
                        )
                    }
                }
            }
        }
    }
}

private fun formatDuration(ms: Long?): String {
    if (ms == null || ms <= 0) return "--:--"
    val s = ms / 1000
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}

package com.muse.android.ui.lyrics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.muse.core.lyrics.ui.LyricsRenderer
import com.muse.core.player.PlayerController

/**
 * FullPlayer 的歌词插槽内容：LyricsRenderer + 点行跳转。
 * 由 MuseApp 的 PLAYER 路由组装，core:player 不依赖 core:lyrics。
 */
@Composable
fun LyricsPane(
    playerController: PlayerController,
    viewModel: LyricsViewModel = hiltViewModel(),
) {
    val lyrics by viewModel.state.collectAsStateWithLifecycle()
    val player by playerController.state.collectAsStateWithLifecycle()

    LyricsRenderer(
        state = lyrics,
        positionMs = player.positionMs,
        isPlaying = player.isPlaying,
        onSeekTo = playerController::seekTo,
    )
}

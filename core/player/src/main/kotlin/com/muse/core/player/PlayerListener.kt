package com.muse.core.player

import androidx.media3.common.C
import androidx.media3.common.Player

/** 监听播放器事件：记录播放历史、持久化队列快照 */
class PlayerListener(
    private val player: Player,
    private val queueManager: QueueManager,
    private val historyRecorder: PlayHistoryRecorder,
) : Player.Listener {

    private var lastRecordedIndex = C.INDEX_UNSET
    private var lastRecordedAtMs = 0L

    override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
        // 每切到一首新歌就保存一次队列快照，重启后能恢复
        queueManager.persistSnapshot(player)
        // 切歌 = 上一首播放结束（completed 由时长判断）；记录历史
        if (lastRecordedIndex != C.INDEX_UNSET && lastRecordedIndex != player.currentMediaItemIndex) {
            historyRecorder.recordCompletedIfLongEnough(player, lastRecordedIndex, System.currentTimeMillis() - lastRecordedAtMs)
        }
        lastRecordedIndex = player.currentMediaItemIndex
        lastRecordedAtMs = System.currentTimeMillis()
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_ENDED) {
            queueManager.persistSnapshot(player)
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (!isPlaying && player.playbackState == Player.STATE_READY) {
            queueManager.persistSnapshot(player)
        }
    }
}

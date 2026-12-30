package com.muse.core.player

import androidx.media3.common.Player
import com.muse.core.database.dao.UserDataDao
import com.muse.core.database.entity.PlayHistoryEntity
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** 播放历史记录器。规则：实际播放超过 30% 或 10 秒才算"听过"。 */
@Singleton
class PlayHistoryRecorder @Inject constructor(
    private val userDataDao: UserDataDao,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * 达到「听过」阈值（≥30% 或 ≥10 秒）才写入历史；返回是否真的写入了。
     * [durationHintMs]：播放过程中记下的真实时长（有些插件不返回歌曲时长，metadata 里是 null，
     * 如塞壬唱片；切歌后 player.duration 已是新曲目，必须靠调用方在播放时记下来）。
     */
    fun recordCompletedIfLongEnough(player: Player, index: Int, playedMs: Long, durationHintMs: Long? = null): Boolean {
        if (index !in 0 until player.mediaItemCount) return false
        val item = player.getMediaItemAt(index)
        val duration = item.mediaMetadata.durationMs?.takeIf { it > 0 }
            ?: durationHintMs?.takeIf { it > 0 }
            ?: player.duration.takeIf { index == player.currentMediaItemIndex && it > 0 }
        // 时长未知时至少要求听满 MIN_PLAY_MS，避免一碰就进历史
        if (duration != null) {
            if (playedMs < MIN_PLAY_MS && playedMs < duration * MIN_RATIO) return false
        } else if (playedMs < MIN_PLAY_MS) {
            return false
        }

        // mediaId = "provider:song:id"，取 provider 段
        val providerId = item.mediaId.substringBefore(':', missingDelimiterValue = "unknown")
        scope.launch {
            runCatching {
                userDataDao.addHistory(
                    PlayHistoryEntity(
                        songKey = item.mediaId,
                        providerId = providerId,
                        playedAt = System.currentTimeMillis(),
                        playedMs = playedMs,
                        completed = duration != null && playedMs >= duration * 0.9,
                    ),
                )
            }
        }
        return true
    }

    companion object {
        private const val MIN_PLAY_MS = 10_000L
        private const val MIN_RATIO = 0.3
    }
}

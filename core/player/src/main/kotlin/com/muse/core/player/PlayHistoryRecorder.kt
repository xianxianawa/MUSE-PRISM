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

    fun recordCompletedIfLongEnough(player: Player, index: Int, playedMs: Long) {
        if (index !in 0 until player.mediaItemCount) return
        val item = player.getMediaItemAt(index)
        val duration = item.mediaMetadata.durationMs ?: return
        if (playedMs < MIN_PLAY_MS && playedMs < duration * MIN_RATIO) return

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
                        completed = playedMs >= duration * 0.9,
                    ),
                )
            }
        }
    }

    companion object {
        private const val MIN_PLAY_MS = 10_000L
        private const val MIN_RATIO = 0.3
    }
}

package com.muse.core.player

import android.content.Intent
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.MoreExecutors
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * 后台播放服务（Media3 MediaSessionService）。
 *
 * 通知栏和锁屏控制由 Media3 的 DefaultMediaNotificationProvider 自动提供。
 * 音频焦点由 ExoPlayer 的 handleAudioFocus=true 处理：
 * 短暂打断（导航提示音）自动压低音量，永久打断（来电）暂停。
 *
 * 播放错误恢复（ADR-026）：在线音源直链带时效签名，过期 / 403 / 网络抖动时 ExoPlayer 进 IDLE。
 * 这里在 Service 侧监听 onPlayerError 并自动跳到下一首（UI 不在前台也生效）；
 * 连续 [MAX_CONSECUTIVE_ERRORS] 首都失败才停止并保留错误，由 PlayerController 暴露给 UI。
 */
@AndroidEntryPoint
class PlaybackService : MediaSessionService() {

    @Inject lateinit var queueManager: QueueManager
    @Inject lateinit var historyRecorder: PlayHistoryRecorder

    private var mediaSession: MediaSession? = null
    /** 连续失败计数：成功出声（STATE_READY 且 playWhenReady）后归零 */
    private var consecutiveErrors = 0

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true) // 拔耳机自动暂停
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()

        // 播放结束写历史；切歌时把队列快照持久化
        player.addListener(PlayerListener(player, queueManager, historyRecorder))
        player.addListener(errorRecoveryListener)

        val sessionBuilder = MediaSession.Builder(this, player)
        pendingIntentForLaunch()?.let { sessionBuilder.setSessionActivity(it) }
        mediaSession = sessionBuilder.build()
    }

    private fun pendingIntentForLaunch() =
        packageManager.getLaunchIntentForPackage(packageName)?.let { intent ->
            android.app.PendingIntent.getActivity(
                this, 0, intent,
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }

    private val errorRecoveryListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) consecutiveErrors = 0
        }

        override fun onPlayerError(error: PlaybackException) {
            val player = mediaSession?.player ?: return
            consecutiveErrors++
            Log.w(TAG, "player error ${error.errorCodeName} at index ${player.currentMediaItemIndex}/$consecutiveErrors")
            // 不自动跳：用户主动暂停 / 后台无网络 / 已达上限 / 队列末尾 —— 交给 UI 提示
            val canSkip = consecutiveErrors < MAX_CONSECUTIVE_ERRORS && player.hasNextMediaItem()
            if (!canSkip) return
            // 同一帧内 seekToNext 在 IDLE 下可能被忽略，post 到主线程下一拍
            player.applicationLooper.let { looper ->
                android.os.Handler(looper).post {
                    runCatching { player.seekToNextMediaItem() }
                }
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        // 划掉最近任务 / 系统回收前先保存会话：暂停态会被 stopSelf，播放态也可能随后被系统杀掉
        if (player != null && player.mediaItemCount > 0) {
            queueManager.persistSnapshot(player)
            queueManager.flushSession()
        }
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        mediaSession?.player?.let { player ->
            if (player.mediaItemCount > 0) {
                queueManager.persistSnapshot(player)
                queueManager.flushSession()
            }
        }
        mediaSession?.player?.removeListener(errorRecoveryListener)
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }

    private companion object {
        private const val TAG = "MUSE-PLAYER"
        /** 连续失败这么多首就不再自动跳，避免整张 VIP 专辑把流量跑光 */
        private const val MAX_CONSECUTIVE_ERRORS = 3
    }
}

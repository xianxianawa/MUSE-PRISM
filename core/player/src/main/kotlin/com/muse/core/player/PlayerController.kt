package com.muse.core.player

import android.content.ComponentName
import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** MediaMetadata.extras 键：当前曲目是否来自替代音源（ADR-008 要求 UI 提示） */
const val EXTRA_ALTERNATIVE_SOURCE = "com.muse.core.player.ALTERNATIVE_SOURCE"

/** 播放队列里的一首（供「播放列表 / 待播」UI 展示） */
data class QueueEntry(
    val key: String,
    val title: String,
    val artist: String,
    val coverUrl: String? = null,
    val isAlternative: Boolean = false,
)

/** UI 层看到的播放状态 */
data class PlayerUiState(
    val isPlaying: Boolean = false,
    val isLoading: Boolean = false,
    val currentKey: String? = null,
    /** 当前曲目的来源平台 id（从 mediaId "provider:kind:id" 解析；本地歌曲为 "local"） */
    val providerId: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val coverUrl: String? = null,
    val durationMs: Long = 0,
    val positionMs: Long = 0,
    val queueSize: Int = 0,
    val queueIndex: Int = 0,
    /** 当前完整队列（含当前曲）；供播放页「播放列表」面板展示，通常不超过几百首 */
    val queue: List<QueueEntry> = emptyList(),
    val hasNext: Boolean = false,
    val hasPrevious: Boolean = false,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    /** 当前曲目走的是替代音源（如 UnblockNeteaseMusic），UI 需按 ADR-008 显示提示 */
    val isAlternative: Boolean = false,
    /**
     * 播放器报告的错误（CDN 403 / 网络断 / 解码失败）。UI 显示后调 [PlayerController.clearError]。
     * 由 [Player.Listener.onPlayerError] 产生；切歌或恢复播放时自动清空。
     */
    val error: String? = null,
) {
    val progress: Float get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val hasTrack: Boolean get() = currentKey != null
}

/**
 * app 进程内的播放控制器，通过 MediaController 连接到 [PlaybackService]。
 * 所有 UI 都观察 [state]，不直接碰 Player。
 */
@Singleton
class PlayerController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val queueManager: QueueManager,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var controller: MediaController? = null
    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    /** 用户主动点歌（playQueue）时发一次，用于让任意列表页自动跳回播放页；自动切歌 / 会话恢复不触发 */
    private val _playRequested = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val playRequested = _playRequested.asSharedFlow()

    /**
     * 队列代次：每次整体替换/清空队列（playQueue / restoreQueue / stopAndClearQueue）都会 +1，
     * 队列内切歌、追加、移除不算。后台「逐首补队列」的任务据此判断当前队列是否还属于自己，
     * 避免用户在补队列期间从本地曲库/最近播放直接起播新队列后，旧任务继续往新队列里塞歌。
     */
    private val _queueEpoch = MutableStateFlow(0L)
    val queueEpoch: StateFlow<Long> = _queueEpoch.asStateFlow()

    private var progressJob: kotlinx.coroutines.Job? = null
    /** 连上 Service 后要跑一次的回调（恢复上次会话等）；已连上时立即执行 */
    private val onConnected = mutableListOf<() -> Unit>()

    /** 连接到 Service（幂等，首次调用建立连接） */
    fun connect() {
        if (controller != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            runCatching { future.get() }.onSuccess { c ->
                controller = c
                c.addListener(controllerListener)
                syncFromPlayer(c)
                val callbacks = synchronized(onConnected) { onConnected.toList().also { onConnected.clear() } }
                callbacks.forEach { it() }
            }
        }, MoreExecutors.directExecutor())
    }

    /** 注册连接就绪回调：已连上则同步执行，否则等 [connect] 成功后执行（主线程） */
    fun whenConnected(action: () -> Unit) {
        if (controller != null) {
            action()
        } else {
            synchronized(onConnected) { onConnected += action }
            connect()
        }
    }

    private val controllerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) = syncFromPlayer()
        override fun onPlaybackStateChanged(playbackState: Int) = syncFromPlayer()
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            syncFromPlayer()
            restartProgressLoop()
        }
        override fun onPlayerError(error: PlaybackException) {
            // Service 侧已尝试自动跳过；走到这里说明没跳成（队列末尾 / 连续失败上限），把错误暴露给 UI
            _state.update { it.copy(error = describePlaybackError(error), isLoading = false) }
            syncFromPlayer()
        }
        override fun onIsLoadingChanged(isLoading: Boolean) = syncFromPlayer()
        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = syncFromPlayer()
        override fun onRepeatModeChanged(repeatMode: Int) = syncFromPlayer()
    }

    /** UI 已展示错误，清掉避免重组时重复弹出 */
    fun clearError() = _state.update { it.copy(error = null) }

    /** 把 Media3 的异常映射成用户看得懂的一句话；细节留在日志里 */
    private fun describePlaybackError(e: PlaybackException): String {
        val cause = e.cause
        return when {
            e.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
                "音源服务器拒绝了请求（${(cause as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)?.responseCode ?: "HTTP 错误"}），链接可能已过期"
            e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
                "网络连接失败，请检查网络后重试"
            e.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
                "找不到音源文件，链接可能已失效"
            e.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                e.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ->
                "当前设备无法解码该音源格式"
            e.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ->
                "读取音源失败，请稍后重试"
            else -> "播放失败：${e.errorCodeName.removePrefix("ERROR_CODE_").lowercase().replace('_', ' ')}"
        }
    }

    private fun syncFromPlayer() {
        controller?.let { syncFromPlayer(it) }
    }

    private fun syncFromPlayer(p: Player) {
        val md = p.currentMediaItem?.mediaMetadata
        val queueEntries = (0 until p.mediaItemCount).map { idx ->
            val item = p.getMediaItemAt(idx)
            val m = item.mediaMetadata
            QueueEntry(
                key = item.mediaId ?: "",
                title = m.title?.toString()?.takeIf { it.isNotBlank() } ?: "未知曲目",
                artist = m.artist?.toString().orEmpty(),
                coverUrl = m.artworkUri?.toString(),
                isAlternative = m.extras?.getBoolean(EXTRA_ALTERNATIVE_SOURCE) == true,
            )
        }
        _state.update {
            PlayerUiState(
                isPlaying = p.isPlaying,
                isLoading = p.isLoading,
                currentKey = p.currentMediaItem?.mediaId,
                providerId = p.currentMediaItem?.mediaId?.substringBefore(':'),
                title = md?.title?.toString(),
                artist = md?.artist?.toString(),
                album = md?.albumTitle?.toString(),
                coverUrl = md?.artworkUri?.toString(),
                durationMs = md?.durationMs ?: p.duration.coerceAtLeast(0),
                positionMs = p.currentPosition.coerceAtLeast(0),
                queueSize = p.mediaItemCount,
                queueIndex = p.currentMediaItemIndex.coerceAtLeast(0),
                queue = queueEntries,
                hasNext = p.hasNextMediaItem(),
                hasPrevious = p.hasPreviousMediaItem(),
                shuffle = p.shuffleModeEnabled,
                repeatMode = p.repeatMode,
                isAlternative = md?.extras?.getBoolean(EXTRA_ALTERNATIVE_SOURCE) == true,
                // 处于 STATE_IDLE 且刚报过错时保留错误；正常切歌 / 恢复播放时清掉
                error = if (p.playbackState == Player.STATE_IDLE && it.error != null) it.error else null,
            )
        }
    }

    /** 每 500ms 刷新进度（只在播放时跑） */
    private fun restartProgressLoop() {
        progressJob?.cancel()
        progressJob = scope.launch {
            var ticks = 0
            while (isActive) {
                val p = controller ?: break
                if (p.isPlaying) {
                    _state.update { it.copy(positionMs = p.currentPosition.coerceAtLeast(0), durationMs = p.duration.coerceAtLeast(0).takeIf { d -> d > 0 } ?: it.durationMs) }
                    // 每 10 秒把进度落到会话存储：force-stop / 系统杀进程不会走暂停流程，重启恢复时才有正确的位置
                    if (++ticks % 20 == 0) queueManager.persistPosition(p)
                }
                delay(500)
            }
        }
    }

    // ---- 对外操作 ----

    fun playQueue(items: List<MediaItem>, startIndex: Int = 0) {
        val p = controller ?: return
        queueManager.setQueue(p, items, startIndex, play = true)
        _queueEpoch.update { it + 1 }
        _playRequested.tryEmit(Unit)
    }

    /** 懒解析队列：后台解析完一首后追加到队尾（不打断当前播放） */
    fun appendToQueue(item: MediaItem) {
        val p = controller ?: return
        queueManager.enqueue(p, item)
    }

    /**
     * 懒解析队列：当前曲之前的曲目解析完插入队首，这样「上一首」仍能按原列表顺序工作。
     * ExoPlayer 在插入当前位置之前的条目时会自动平移 currentMediaItemIndex，不影响正在播放的歌。
     */
    fun prependToQueue(item: MediaItem) {
        val p = controller ?: return
        p.addMediaItem(0, item)
        queueManager.persistSnapshot(p)
    }

    /**
     * 恢复上次会话：装入队列、定位到 [index] 的 [positionMs]，**暂停态**（用户决策：启动后不出声，
     * 点播放才续播）。调用方已把 key 解析成 MediaItem（在线歌要重新 resolvePlayback），这里只负责摆好。
     */
    fun restoreQueue(items: List<MediaItem>, index: Int, positionMs: Long) {
        val p = controller ?: return
        if (items.isEmpty()) return
        val safe = index.coerceIn(0, items.lastIndex)
        p.setMediaItems(items, safe, positionMs)
        p.prepare()
        p.playWhenReady = false
        _queueEpoch.update { it + 1 }
        syncFromPlayer(p)
        restartProgressLoop()
    }

    /**
     * 停止播放并清空队列（切换平台时调用，对齐 Rhine switchProvider 的 player.stop()）。
     * 和 pause 不同：释放当前音源、重置进度、队列快照也从 Room 清掉。
     */
    fun stopAndClearQueue() {
        val p = controller ?: return
        p.stop()
        p.clearMediaItems()
        _queueEpoch.update { it + 1 }
        // 不 cancel 进度轮询：它按 isPlaying 判断，不播就空转；cancel 了下次 setQueue 播放时进度条不走
        queueManager.clearQueue()
        _state.value = PlayerUiState()
    }

    fun togglePlayPause() {
        val p = controller ?: return
        if (p.isPlaying) p.pause() else p.play()
    }

    fun next() { controller?.seekToNextMediaItem() }
    fun previous() { controller?.seekToPreviousMediaItem() }
    fun seekTo(ms: Long) { controller?.seekTo(ms) }

    /** 播放列表：跳到队列中第 [index] 首并播放 */
    fun playAt(index: Int) {
        val p = controller ?: return
        if (index !in 0 until p.mediaItemCount) return
        p.seekTo(index, 0L)
        p.play()
    }

    /** 播放列表：移除队列中非当前曲的一首 */
    fun removeQueueItem(index: Int) {
        val p = controller ?: return
        if (index !in 0 until p.mediaItemCount) return
        if (index == p.currentMediaItemIndex) return
        p.removeMediaItem(index)
        queueManager.persistSnapshot(p)
        syncFromPlayer(p)
    }

    fun cycleRepeat() {
        val p = controller ?: return
        p.repeatMode = when (p.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    fun toggleShuffle() {
        controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled }
    }

    fun release() {
        controller?.release()
        controller = null
    }
}

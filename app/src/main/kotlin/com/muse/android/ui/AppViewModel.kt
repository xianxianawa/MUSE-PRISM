package com.muse.android.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import com.muse.android.playback.OnlinePlaybackController
import com.muse.android.platform.Platform
import com.muse.android.platform.PlatformEntry
import com.muse.android.platform.PlatformSession
import com.muse.android.prefs.FavoriteSong
import com.muse.android.prefs.FavoritesRepository
import com.muse.android.prefs.SettingsRepository
import com.muse.core.database.dao.SongDao
import com.muse.core.database.entity.SongEntity
import com.muse.core.database.entity.toEntity
import com.muse.core.design.ThemeMode
import com.muse.core.model.EntityKind
import com.muse.core.model.EntityRef
import com.muse.core.model.ProviderError
import com.muse.core.model.QualityOption
import com.muse.core.model.Song
import com.muse.core.model.key
import com.muse.core.player.PlayerController
import com.muse.core.player.QueueManager
import com.muse.core.player.QueueEntry
import com.muse.core.player.local.LocalLibraryScanner
import com.muse.core.provider.ProviderRegistry
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModel @Inject constructor(
    private val settings: SettingsRepository,
    private val platformSession: PlatformSession,
    private val providerRegistry: ProviderRegistry,
    private val playerController: PlayerController,
    private val favoritesRepository: FavoritesRepository,
      private val songDao: SongDao,
      private val localScanner: LocalLibraryScanner,
      private val onlinePlayback: OnlinePlaybackController,
      private val queueManager: QueueManager,
  ) : ViewModel() {

    init {
        // 切换平台时停掉「我的收藏」的后台补队列任务（队列已被 PlatformSession 清空）
        viewModelScope.launch {
            platformSession.generation.drop(1).collect { favoritesPlayJob?.cancel() }
        }
        // 当前曲目变化时查询平台侧「是否已喜欢 / 已收藏」，让红心与平台状态对齐
        // （在平台 App 里点过喜欢的歌，回到这里播放时红心也会亮）
        viewModelScope.launch {
            playerController.state
                .map { it.currentKey to it.providerId }
                .distinctUntilChanged()
                .collect { refreshPlatformLiked() }
        }
        // 播放页「上一首 / 下一首」在懒解析窗口边缘、来源歌单同侧还有曲目时：从 plan 位置重新起播
        playerController.setPlanJumpHandler { index -> playFromPlan(index) }
    }

    val themeMode: StateFlow<ThemeMode> = settings.themeMode
        .stateIn(viewModelScope, SharingStarted.Eagerly, ThemeMode.FOLLOW_SYSTEM)

    val reduceMotion: StateFlow<Boolean> = settings.reduceMotion
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch { settings.setThemeMode(mode) }
    fun setReduceMotion(enabled: Boolean) = viewModelScope.launch { settings.setReduceMotion(enabled) }

    // ---- 平台切换（ADR-019）----

    val currentPlatform: StateFlow<Platform?> = platformSession.current
    val platforms: StateFlow<List<PlatformEntry>> = platformSession.platforms

    /** 切换平台。「我的」→「音乐来源」页是唯一入口，其他页面不再提供切换 */
    fun switchPlatform(id: String) = viewModelScope.launch { platformSession.switchTo(id) }

    // ---- 播放音质（ADR-026）----

    /** 正在播放（或最近一次播放）的平台所声明的音质档位；本地音乐 / 平台未声明时为空 */
    val qualityOptions: StateFlow<List<QualityOption>> = playerController.state
        .map { it.providerId }
        .distinctUntilChanged()
        .map { pid -> pid?.let { providerRegistry.get(it)?.descriptor?.qualityOptions } ?: emptyList() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** 该平台当前选中的档位；null = 默认。切换平台时自动切到对应平台的偏好 */
    val selectedQuality: StateFlow<String?> = playerController.state
        .map { it.providerId }
        .distinctUntilChanged()
        .flatMapLatest { pid ->
            if (pid == null) kotlinx.coroutines.flow.flowOf(null) else settings.playbackQuality(pid)
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun selectQuality(qualityId: String?) = viewModelScope.launch {
        val pid = playerController.state.value.providerId ?: return@launch
        settings.setPlaybackQuality(pid, qualityId)
    }

    // ---- 红心收藏（本机通用 + 平台同步）----

    val favorites: StateFlow<List<FavoriteSong>> = favoritesRepository.favorites
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _favoriteMessage = MutableStateFlow<String?>(null)
    val favoriteMessage: StateFlow<String?> = _favoriteMessage.asStateFlow()

    /** 平台侧已喜欢 / 已收藏的歌曲（key → true/false）；仅当前音源查询，用于红心点亮 */
    private val _platformLiked = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val platformLiked: StateFlow<Map<String, Boolean>> = _platformLiked.asStateFlow()
    private var likedQueryJob: Job? = null

    private val _queueMessage = MutableStateFlow<String?>(null)
    val queueMessage: StateFlow<String?> = _queueMessage.asStateFlow()

    private var favoritesPlayJob: Job? = null

    fun clearQueueMessage() {
        _queueMessage.value = null
    }

    fun clearFavoriteMessage() {
        _favoriteMessage.value = null
    }

    /** 重新查询当前歌曲在平台侧是否已喜欢 / 已收藏（切歌、回到前台、收藏夹操作后调用） */
    fun refreshPlatformLiked() {
        val st = playerController.state.value
        val key = st.currentKey ?: return
        val pid = st.providerId ?: key.substringBefore(':')
        val provider = providerRegistry.get(pid) ?: return
        if (!provider.capabilities.favoriteWrite) return
        likedQueryJob?.cancel()
        likedQueryJob = viewModelScope.launch {
            val liked = runCatching {
                provider.likedState(EntityRef(pid, EntityKind.SONG, key.substringAfterLast(':')))
            }.getOrNull() ?: return@launch
            _platformLiked.update { current ->
                // 只保留最近 200 首，避免长期使用无限增长
                val updated = current + (key to liked)
                if (updated.size > 200) updated.entries.toList().takeLast(160).associate { it.key to it.value } else updated
            }
        }
    }

    /** 该平台是否有平台级「我的歌单 / 我喜欢的音乐」（塞壬唱片、本地音乐为 false） */
    fun supportsPersonalPlaylists(platformId: String?): Boolean {
        val caps = platformId?.let { providerRegistry.get(it)?.capabilities } ?: return false
        return caps.userPlaylists || caps.likedSongs
    }

    /**
     * 播放页红心：
     * - 永远写入本机收藏（塞壬唱片 / 本地音乐也能收藏，并在「我的歌单」的「我的收藏」里显示）
     * - 平台声明 favoriteWrite（网易云 / QQ / 酷狗 / 波点 / 哔哩哔哩）时尽力同步平台「我喜欢的音乐」；
     *   未登录或同步失败不影响本机收藏
     */
    fun toggleFavorite() {
        val st = playerController.state.value
        val key = st.currentKey
        if (key == null) {
            _favoriteMessage.value = "还没有播放歌曲"
            return
        }
        // 本机红心 或 平台已喜欢（在平台 App 里点过红心 / 收藏到任一收藏夹）都算已喜欢
        val wasFavorite = favorites.value.any { it.key == key } || _platformLiked.value[key] == true
        val target = !wasFavorite
        val pid = st.providerId ?: key.substringBefore(':')
        val remoteId = key.substringAfterLast(':')
        val favorite = FavoriteSong(
            key = key,
            providerId = pid,
            title = st.title ?: "未知曲目",
            artist = st.artist ?: "未知歌手",
            album = st.album,
            coverUrl = st.coverUrl,
            durationMs = st.durationMs.takeIf { it > 0 },
            addedAt = System.currentTimeMillis(),
        )
        viewModelScope.launch {
            favoritesRepository.setFavorite(favorite, target)
            val provider = providerRegistry.get(pid)
            if (provider == null || !provider.capabilities.favoriteWrite) {
                _favoriteMessage.value = if (target) "已在本机收藏（当前音源不支持同步平台喜欢）" else "已取消收藏"
                return@launch
            }
            val result = runCatching { provider.likeSong(EntityRef(pid, EntityKind.SONG, remoteId), target) }
            if (result.isSuccess) {
                _platformLiked.update { it + (key to target) }
                val name = provider.descriptor.displayName
                _favoriteMessage.value = if (target) "已收藏（红心）并同步到「$name」" else "已取消收藏并同步到「$name」"
            } else {
                val reason = result.exceptionOrNull()?.message ?: "请检查登录状态"
                _favoriteMessage.value = if (target) {
                    "已在本机收藏；平台同步失败：$reason"
                } else {
                    "已取消本机收藏；平台同步失败：$reason"
                }
            }
        }
    }

    /**
     * 播放「我的收藏」：先只解析点的那一首并立即起播，其余收藏在后台逐首补进队列（先之后、再之前）。
     * 收藏可能很多（最多 500 首且混合本地/在线），旧实现一次解析全部，会并发发出大量在线请求。
     * 抓不到的跳过；限流/登录失效则停止补队列并提示，当前播放不受影响。
     */
    fun playFavorites(list: List<FavoriteSong>, index: Int) {
        if (list.isEmpty()) return
        val safeIndex = index.coerceIn(0, list.lastIndex)
        favoritesPlayJob?.cancel()
        val generation = onlinePlayback.beginExternalPlay()
        favoritesPlayJob = viewModelScope.launch {
            // 把整份收藏的在线曲目元数据入库：重启恢复时队列快照只有前瞻窗口，需要按 key 反查完整收藏
            runCatching {
                songDao.upsertAll(list.filter { it.providerId != LocalLibraryScanner.PROVIDER_ID }.map { songOf(it).toEntity() })
            }
            val first = try {
                resolveFavorite(list[safeIndex])
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _favoriteMessage.value = "《${list[safeIndex].title}》暂时无法播放：${e.message ?: "解析失败"}"
                return@launch
            }
            if (first == null) {
                _favoriteMessage.value = "《${list[safeIndex].title}》暂时无法播放"
                return@launch
            }
            if (!onlinePlayback.isCurrentPlay(generation)) return@launch
            playerController.playQueue(listOf(first), startIndex = 0)
            val epoch = playerController.queueEpoch.value
            // 记住完整收藏列表：播放器里只有前瞻窗口，重启恢复时靠它重建整份收藏的上下文
            queueManager.setSource(list.map { it.key }, safeIndex, QueueManager.SOURCE_FAVORITES)
            playerController.setQueuePlan(
                list.map { QueueEntry(key = it.key, title = it.title, artist = it.artist, coverUrl = it.coverUrl) },
            )
            val skipped = mutableListOf<String>()
            var stopMessage: String? = null
            var after = safeIndex + 1
            var before = safeIndex - 1

            fun stillCurrent(): Boolean =
                onlinePlayback.isCurrentPlay(generation) && playerController.queueEpoch.value == epoch

            suspend fun appendAhead(limit: Int): Boolean {
                var count = 0
                while (count < limit && after < list.size) {
                    if (!stillCurrent()) return false
                    when (val r = appendFavorite(list[after], prepend = false)) {
                        AppendOutcome.Ok -> { after += 1; count += 1 }
                        is AppendOutcome.Skip -> { skipped += r.title; after += 1; count += 1 }
                        is AppendOutcome.Stop -> { stopMessage = r.message; return false }
                    }
                }
                return stillCurrent()
            }

            suspend fun prependBehind(limit: Int): Boolean {
                var count = 0
                while (count < limit && before >= 0) {
                    if (!stillCurrent()) return false
                    when (val r = appendFavorite(list[before], prepend = true)) {
                        AppendOutcome.Ok -> { before -= 1; count += 1 }
                        is AppendOutcome.Skip -> { skipped += r.title; before -= 1; count += 1 }
                        is AppendOutcome.Stop -> { stopMessage = r.message; return false }
                    }
                }
                return stillCurrent()
            }

            // 与在线合集一致的前瞻窗口：先只解析点的那首附近少量收藏（后 4、前 2），
            // 其余随播放推进逐批补；本地收藏零请求，在线收藏也不会一次发几十个请求。
            if (!appendAhead(LOOKAHEAD_AHEAD)) {
                stopMessage?.let { _favoriteMessage.value = it }
                return@launch
            }
            if (!prependBehind(LOOKAHEAD_BEFORE)) {
                stopMessage?.let { _favoriteMessage.value = it }
                return@launch
            }
            while (true) {
                if (!stillCurrent()) return@launch
                val st = playerController.state.value
                if (after >= list.size && before < 0) break
                if (after < list.size && st.queueIndex >= st.queueSize - REFILL_WHEN_LEFT) {
                    if (!appendAhead(LOOKAHEAD_AHEAD)) {
                        stopMessage?.let { _favoriteMessage.value = it }
                        return@launch
                    }
                } else if (before >= 0 && st.queueIndex <= BACKFILL_WHEN_INDEX) {
                    if (!prependBehind(LOOKAHEAD_BEFORE)) {
                        stopMessage?.let { _favoriteMessage.value = it }
                        return@launch
                    }
                }
                if (skipped.isNotEmpty()) {
                    val names = skipped.take(3).joinToString("、")
                    val more = if (skipped.size > 3) " 等 ${skipped.size} 首" else ""
                    _favoriteMessage.value = "已跳过 ${names}${more}（暂时无法播放）"
                }
                kotlinx.coroutines.delay(QUEUE_POLL_MS)
            }
            if (!stillCurrent()) return@launch
            _favoriteMessage.value = stopMessage ?: if (skipped.isNotEmpty()) {
                val names = skipped.take(3).joinToString("、")
                val more = if (skipped.size > 3) " 等 ${skipped.size} 首" else ""
                "已跳过 ${names}${more}（暂时无法播放）"
            } else null
        }
    }

    /** 列表行上的「加入播放列表」：本地歌曲直接入队，在线歌曲解析后入队；空队列时直接开始播放 */
    fun addToQueue(song: Song) {
        if (song.ref.providerId == LocalLibraryScanner.PROVIDER_ID) {
            viewModelScope.launch {
                val entity = songDao.getByKey(song.ref.key)
                if (entity == null) {
                    _queueMessage.value = "加入播放列表失败：本地文件不存在"
                    return@launch
                }
                enqueueLocalEntity(entity, song.title)
            }
        } else {
            onlinePlayback.addToQueue(song) { message -> _queueMessage.value = message }
        }
    }

    /** 当前音源是否支持「收藏到收藏夹」（用户歌单能力 + 可写歌单；B 站 / 网易云 / QQ / 酷狗 / 波点 均支持） */
    fun supportsFolderCollect(providerId: String?): Boolean {
        val p = providerId?.let { providerRegistry.get(it) } ?: return false
        return p.capabilities.userPlaylists && p.capabilities.playlistWrite
    }

    /** 最近播放 / 本地曲库的行是 Room 的 SongEntity（保留 local:imported: 等原始 key） */
    fun addToQueue(entity: SongEntity) {
        if (entity.isLocal) {
            enqueueLocalEntity(entity, entity.title)
        } else {
            addToQueue(songOf(entity))
        }
    }

    fun addFavoriteToQueue(fav: FavoriteSong) {
        if (fav.providerId == LocalLibraryScanner.PROVIDER_ID) {
            // 本地收藏必须按原始 key 查（导入曲是 local:imported:<file>，不能重拼成 local:song:<id>）
            viewModelScope.launch {
                val entity = songDao.getByKey(fav.key)
                if (entity == null) {
                    _queueMessage.value = "加入播放列表失败：本地文件不存在"
                    return@launch
                }
                enqueueLocalEntity(entity, fav.title)
            }
        } else {
            addToQueue(songOf(fav))
        }
    }

    private fun enqueueLocalEntity(entity: SongEntity, title: String) {
        viewModelScope.launch {
            val epoch = playerController.queueEpoch.value
            val item = runCatching { localScanner.toMediaItem(entity) }.getOrNull()
            if (item == null) {
                _queueMessage.value = "加入播放列表失败：无法读取本地文件"
                return@launch
            }
            if (playerController.queueEpoch.value != epoch) {
                _queueMessage.value = "播放列表已切换，未加入，请重试"
                return@launch
            }
            if (playerController.state.value.queueSize == 0) {
                playerController.playQueue(listOf(item), startIndex = 0)
                queueManager.setSource(listOf(entity.key), 0, QueueManager.SOURCE_QUEUE)
                _queueMessage.value = "已开始播放：$title"
            } else {
                playerController.appendToQueue(item)
                queueManager.appendSourceKey(entity.key)
                playerController.appendPlanEntry(
                    QueueEntry(key = entity.key, title = entity.title, artist = entity.artist, coverUrl = entity.coverUrl),
                )
                _queueMessage.value = "已加入播放列表：$title"
            }
        }
    }

    /**
     * 播放列表面板点选一首歌（索引对应面板当前展示的列表）：
     * - 已在播放器的前瞻窗口里：直接跳转播放；
     * - 属于来源歌单但尚未解析：按来源类型（在线歌单 / 我的收藏）从该位置重新起播并继续懒解析，
     *   这样整张歌单在面板里都可见、可点，同时不违背「点一首只预解析附近几首」的限流策略。
     */
    fun onQueuePlayAt(index: Int) {
        playFromPlan(index)
    }

    /**
     * 从来源歌单（plan）第 [index] 首起播：已解析的直接跳；未解析的按 key 反查元数据后 [OnlinePlaybackController.playProgressive]
     * （只解析这一首即出声，其余继续懒解析；并继承补页回调，plan 不会退回已加载的那几页）。
     * 播放列表面板点选与播放页「上/下一首」共用这条路径。
     */
    private fun playFromPlan(index: Int) {
        if (!playerController.hasPlan()) {
            playerController.playAt(index)
            return
        }
        val key = playerController.planKeyAt(index) ?: return
        val queueIndex = playerController.findQueueIndexByKey(key)
        if (queueIndex != null) {
            playerController.playAt(queueIndex)
            return
        }
        val keys = queueManager.sourceKeys()
        val kind = queueManager.sourceKind()
        viewModelScope.launch {
            val byKey = HashMap<String, SongEntity>()
            runCatching {
                keys.chunked(300).forEach { chunk ->
                    songDao.getByKeys(chunk).forEach { byKey[it.key] = it }
                }
            }
            if (byKey[key] == null) {
                _queueMessage.value = "无法播放：歌曲信息缺失，请重新选择歌单"
                return@launch
            }
            when (kind) {
                QueueManager.SOURCE_FAVORITES -> {
                    val favs = keys.mapNotNull { k ->
                        byKey[k]?.let { e ->
                            FavoriteSong(
                                key = e.key,
                                providerId = e.providerId,
                                title = e.title,
                                artist = e.artist,
                                album = e.album,
                                coverUrl = e.coverUrl,
                                durationMs = e.durationMs,
                            )
                        }
                    }
                    val target = favs.indexOfFirst { it.key == key }
                    if (target >= 0) playFavorites(favs, target)
                }
                else -> {
                    val songs = keys.mapNotNull { k -> byKey[k]?.let { e -> songOf(e) } }
                    val target = songs.indexOfFirst { it.ref.key == key }
                    if (target >= 0) {
                        onlinePlayback.playProgressive(
                            songs,
                            startIndex = target,
                            resolvingKey = key,
                            loadRemaining = onlinePlayback.loadRemainingForPlan(),
                        )
                    } else {
                        _queueMessage.value = "无法播放：歌曲信息缺失，请重新选择歌单"
                    }
                }
            }
        }
    }

    /** 播放列表面板移除一首歌：已解析的直接从播放器队列移除；未加载的暂不允许移除 */
    fun onQueueRemoveAt(index: Int) {
        if (!playerController.hasPlan()) {
            playerController.removeQueueItem(index)
            return
        }
        val key = playerController.planKeyAt(index) ?: return
        val queueIndex = playerController.findQueueIndexByKey(key)
        if (queueIndex != null) {
            playerController.removeQueueItem(queueIndex)
        } else {
            _queueMessage.value = "这首歌还未加载，暂时不能移除"
        }
    }

    private fun songOf(entity: SongEntity): Song = Song(
        ref = EntityRef(entity.providerId, EntityKind.SONG, entity.remoteId),
        title = entity.title,
        translatedTitle = entity.translatedTitle,
        artist = entity.artist,
        album = entity.album,
        coverUrl = entity.coverUrl,
        durationMs = entity.durationMs,
        releaseDate = entity.releaseDate,
        wiki = entity.wiki,
        isPreview = entity.isPreview,
    )

    private fun songOf(fav: FavoriteSong): Song = Song(
        ref = EntityRef(fav.providerId, EntityKind.SONG, fav.key.substringAfterLast(':')),
        title = fav.title,
        artist = fav.artist,
        album = fav.album,
        coverUrl = fav.coverUrl,
        durationMs = fav.durationMs,
    )

    private suspend fun resolveFavorite(fav: FavoriteSong): MediaItem? =
        if (fav.providerId == LocalLibraryScanner.PROVIDER_ID) {
            songDao.getByKey(fav.key)?.let { localScanner.toMediaItem(it) }
        } else {
            onlinePlayback.buildMediaItem(songOf(fav))
        }

    private sealed interface AppendOutcome {
        data object Ok : AppendOutcome
        data class Skip(val title: String) : AppendOutcome
        data class Stop(val message: String) : AppendOutcome
    }

    private suspend fun appendFavorite(fav: FavoriteSong, prepend: Boolean): AppendOutcome =
        try {
            val item = resolveFavorite(fav) ?: return AppendOutcome.Skip(fav.title)
            if (prepend) playerController.prependToQueue(item) else playerController.appendToQueue(item)
            AppendOutcome.Ok
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            when (e) {
                is ProviderError.RateLimited -> AppendOutcome.Stop("后续曲目暂未加入队列：音源限流，请稍后再试（当前播放不受影响）")
                is ProviderError.AuthExpired -> AppendOutcome.Stop("后续曲目暂未加入队列：${e.message}，请到「音乐来源」重新登录")
                else -> AppendOutcome.Skip(fav.title)
            }
        }

    private companion object {
        /** 与 OnlinePlaybackController 一致：点歌后只预解析附近少量曲目，其余随播放推进补队列 */
        const val LOOKAHEAD_AHEAD = 4
        const val LOOKAHEAD_BEFORE = 2
        const val REFILL_WHEN_LEFT = 2
        const val BACKFILL_WHEN_INDEX = 1
        const val QUEUE_POLL_MS = 800L
    }
}

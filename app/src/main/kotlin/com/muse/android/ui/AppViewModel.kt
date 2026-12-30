package com.muse.android.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.muse.android.platform.Platform
import com.muse.android.platform.PlatformEntry
import com.muse.android.platform.PlatformSession
import com.muse.android.prefs.SettingsRepository
import com.muse.core.design.ThemeMode
import com.muse.core.model.QualityOption
import com.muse.core.player.PlayerController
import com.muse.core.provider.ProviderRegistry
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModel @Inject constructor(
    private val settings: SettingsRepository,
    private val platformSession: PlatformSession,
    private val providerRegistry: ProviderRegistry,
    private val playerController: PlayerController,
) : ViewModel() {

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
}

package com.muse.android.ui.login

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.muse.core.model.LoginMethodType
import com.muse.core.model.LoginMethod
import com.muse.core.model.ProviderAccount
import com.muse.core.model.ProviderError
import com.muse.core.model.QrLoginSession
import com.muse.core.model.QrPollResult
import com.muse.core.provider.ProviderRegistry
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 登录页阶段 */
sealed class LoginPhase {
    /** 尚未开始，显示登录方式 */
    data object Idle : LoginPhase()

    /** 正在获取二维码 */
    data object Loading : LoginPhase()

    /** 二维码已显示，轮询中 */
    data class QrReady(val session: QrLoginSession) : LoginPhase()

    /** 登录成功 */
    data class Done(val account: ProviderAccount) : LoginPhase()
}

data class ProviderLoginUiState(
    val providerId: String,
    val providerName: String = "",
    val phase: LoginPhase = LoginPhase.Idle,
    /** 轮询状态文案（"等待扫码" / "已扫码，请在手机上确认"） */
    val pollHint: String = "",
    val error: String? = null,
    /** 已登录的账号（进入页面时查询） */
    val currentAccount: ProviderAccount? = null,
)

@HiltViewModel
class ProviderLoginViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val providerRegistry: ProviderRegistry,
) : ViewModel() {

    private val providerId: String = savedStateHandle["providerId"] ?: ""

    private val _ui = MutableStateFlow(ProviderLoginUiState(providerId = providerId))
    val ui: StateFlow<ProviderLoginUiState> = _ui.asStateFlow()

    private val _supportsQr = MutableStateFlow(false)
    /** 是否提供二维码登录 */
    val supportsQr: StateFlow<Boolean> = _supportsQr.asStateFlow()

    private var pollJob: Job? = null

    init {
        viewModelScope.launch {
            val p = providerRegistry.get(providerId)
            if (p != null) {
                _supportsQr.value = runCatching { p.loginMethods() }.getOrDefault(emptyList<LoginMethod>())
                    .any { it.type == LoginMethodType.QR }
            }
            _ui.value = _ui.value.copy(
                providerName = p?.descriptor?.displayName ?: providerId,
                currentAccount = runCatching { p?.currentAccount() }.getOrNull(),
            )
        }
    }

    fun startQrLogin() {
        val p = providerRegistry.get(providerId) ?: run {
            _ui.value = _ui.value.copy(error = "音源未就绪")
            return
        }
        pollJob?.cancel()
        _ui.value = _ui.value.copy(phase = LoginPhase.Loading, error = null, pollHint = "")
        viewModelScope.launch {
            try {
                val session = p.beginQrLogin()
                _ui.value = _ui.value.copy(phase = LoginPhase.QrReady(session), pollHint = "等待扫码…")
                poll(p, session.key)
            } catch (e: ProviderError) {
                _ui.value = _ui.value.copy(phase = LoginPhase.Idle, error = e.message)
            }
        }
    }

    /** 每 2 秒轮询一次，直到成功 / 过期 / 页面离开 */
    private suspend fun poll(p: com.muse.core.provider.MusicProvider, key: String) {
        pollJob = viewModelScope.launch {
            while (isActive) {
                delay(POLL_INTERVAL_MS)
                val result = runCatching { p.pollQrLogin(key) }
                    .getOrElse { e ->
                        _ui.value = _ui.value.copy(error = (e as? ProviderError)?.message ?: e.message)
                        return@launch
                    }
                when (result) {
                    is QrPollResult.Waiting -> _ui.value = _ui.value.copy(pollHint = "等待扫码…", error = null)
                    is QrPollResult.Scanned -> _ui.value = _ui.value.copy(pollHint = "已扫码，请在手机上确认")
                    is QrPollResult.Expired -> {
                        _ui.value = _ui.value.copy(phase = LoginPhase.Idle, error = "二维码已过期，请重新获取")
                        return@launch
                    }
                    is QrPollResult.Success -> {
                        _ui.value = _ui.value.copy(
                            phase = LoginPhase.Done(result.account),
                            currentAccount = result.account,
                            pollHint = "",
                        )
                        return@launch
                    }
                }
            }
        }
    }

    fun logout() {
        viewModelScope.launch {
            providerRegistry.get(providerId)?.logout()
            _ui.value = _ui.value.copy(
                phase = LoginPhase.Idle,
                currentAccount = null,
                pollHint = "",
                error = null,
            )
        }
    }

    /** 重新获取二维码（过期或用户手动刷新） */
    fun refresh() {
        _ui.value = _ui.value.copy(error = null, pollHint = "")
        startQrLogin()
    }

    fun dismissError() {
        _ui.value = _ui.value.copy(error = null)
    }

    override fun onCleared() {
        pollJob?.cancel()
        super.onCleared()
    }

    private companion object {
        const val POLL_INTERVAL_MS = 2_000L
    }
}

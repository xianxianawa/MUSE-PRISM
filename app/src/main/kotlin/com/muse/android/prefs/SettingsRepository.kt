package com.muse.android.prefs

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.muse.core.design.ThemeMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.settingsDataStore by preferencesDataStore(name = "muse_settings")

/** 当前平台（providerId）。[PlatformSession.LOCAL_ID] 表示本地音乐。 */
private val KEY_CURRENT_PLATFORM = stringPreferencesKey("current_platform")

/** 用户自定义的插件市场索引地址；空 = 默认（Rhine 市场 + 镜像回退） */
private val KEY_MARKET_INDEX_URL = stringPreferencesKey("market_index_url")

/**
 * 在线播放音质档位（插件 `quality.options[].id`，如 netease 的 `exhigh` / `lossless` / `hires`）。
 * 各平台档位 id 不同，所以按 providerId 分开存：`quality_<providerId>`。空 = 不指定，由插件取默认档。
 */
private fun qualityKey(providerId: String) = stringPreferencesKey("quality_$providerId")

/** 所有用户偏好的统一入口（M3：主题模式、减少动效） */
@Singleton
class SettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val REDUCE_MOTION = booleanPreferencesKey("reduce_motion")
    }

    val themeMode: Flow<ThemeMode> = context.settingsDataStore.data.map { prefs ->
        prefs[Keys.THEME_MODE]?.let { name -> ThemeMode.entries.firstOrNull { it.name == name } }
            ?: ThemeMode.FOLLOW_SYSTEM
    }

    val reduceMotion: Flow<Boolean> = context.settingsDataStore.data.map { prefs ->
        prefs[Keys.REDUCE_MOTION] ?: false
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.settingsDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setReduceMotion(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.REDUCE_MOTION] = enabled }
    }

    /** 上次选中的平台；null = 还没选过，由 PlatformSession 挑默认 */
    val currentPlatform: Flow<String?> = context.settingsDataStore.data.map { prefs ->
        prefs[KEY_CURRENT_PLATFORM]?.takeIf { it.isNotBlank() }
    }

    suspend fun setCurrentPlatform(id: String) {
        context.settingsDataStore.edit { it[KEY_CURRENT_PLATFORM] = id }
    }

    /** 用户自定义的插件市场地址；null = 默认 */
    val marketIndexUrl: Flow<String?> = context.settingsDataStore.data.map { prefs ->
        prefs[KEY_MARKET_INDEX_URL]?.takeIf { it.isNotBlank() }
    }

    suspend fun setMarketIndexUrl(url: String?) {
        context.settingsDataStore.edit { prefs ->
            if (url.isNullOrBlank()) prefs.remove(KEY_MARKET_INDEX_URL) else prefs[KEY_MARKET_INDEX_URL] = url
        }
    }

    /** 某平台用户选的音质档位；null = 未设置（走插件默认档） */
    fun playbackQuality(providerId: String): Flow<String?> = context.settingsDataStore.data.map { prefs ->
        prefs[qualityKey(providerId)]?.takeIf { it.isNotBlank() }
    }

    /** 读一次当前值（解析播放时用，避免为一个 key 订阅整条 Flow） */
    suspend fun playbackQualityNow(providerId: String): String? =
        runCatching { context.settingsDataStore.data.firstOrNull()?.get(qualityKey(providerId))?.takeIf { it.isNotBlank() } }
            .getOrNull()

    suspend fun setPlaybackQuality(providerId: String, qualityId: String?) {
        context.settingsDataStore.edit { prefs ->
            if (qualityId.isNullOrBlank()) prefs.remove(qualityKey(providerId)) else prefs[qualityKey(providerId)] = qualityId
        }
    }
}
